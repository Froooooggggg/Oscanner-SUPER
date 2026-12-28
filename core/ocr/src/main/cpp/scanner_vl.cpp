#include <jni.h>
#include <algorithm>
#include "output_policy.h"
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#ifdef SCANNER_HEXAGON
#define SCANNER_READ Java_dev_olaf_oscanner_core_ocr_VisionReader_recognizeHexagon
#define SCANNER_FREE Java_dev_olaf_oscanner_core_ocr_VisionReader_unloadHexagon
#else
#define SCANNER_READ Java_dev_olaf_oscanner_core_ocr_VisionReader_recognize
#define SCANNER_FREE Java_dev_olaf_oscanner_core_ocr_VisionReader_unload
#endif

namespace {
#ifdef SCANNER_HEXAGON
// Observe placement without asking the scheduler to split or synchronize the graph.
bool observe(ggml_tensor * node, bool ask, void * data) {
    if (ask && node->op == GGML_OP_MUL_MAT && node->buffer) {
        auto dev = ggml_backend_buft_get_device(ggml_backend_buffer_get_type(node->buffer));
        if (dev && std::string(ggml_backend_dev_name(dev)).find("HTP") == 0) {
            ++*static_cast<int *>(data);
        }
    }
    return false;
}
#endif
template<auto release, class T>
auto owned(T * value) {
    if (!value) throw std::runtime_error("PaddleOCR-VL initialization failed");
    return std::unique_ptr<T, decltype(release)>(value, release);
}

struct Weights {
    std::string path;
#ifdef SCANNER_HEXAGON
    int visual_ops = 0;
    ggml_backend_dev_t devices[2] = {};
#endif
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model{nullptr, llama_model_free};
    std::unique_ptr<mtmd_context, decltype(&mtmd_free)> projector{nullptr, mtmd_free};
    explicit Weights(const std::string & path) : path(path) {
        static const bool initialized = [] { llama_backend_init(); return true; }();
        (void) initialized;
        auto params = llama_model_default_params();
#ifdef SCANNER_HEXAGON
        devices[0] = ggml_backend_dev_by_name("HTP0");
        if (!devices[0]) throw std::runtime_error("HTP0 unavailable");
        params.devices = devices;
        params.n_gpu_layers = 999;
#else
        params.n_gpu_layers = 0;
#endif
        model = owned<llama_model_free>(
            llama_model_load_from_file((path + "/model.gguf").c_str(), params));
        auto vision = mtmd_context_params_default();
#ifdef SCANNER_HEXAGON
        vision.use_gpu = true; // mtmd requires this even for an explicit non-GPU device
        vision.device = devices[0];
        vision.cb_eval = observe;
        vision.cb_eval_user_data = &visual_ops;
#else
        vision.use_gpu = false;
#endif
        vision.warmup = false;
        vision.n_threads = 4;
        vision.image_max_tokens = 1280;
        projector = owned<mtmd_free>(
            mtmd_init_from_file((path + "/mmproj.gguf").c_str(), model.get(), vision));
    }
};
// Both JNI calls run under the VisionReader lock. Never retain page data or KV state.
std::unique_ptr<Weights> cache;

std::string recognize(JNIEnv * env, jobject reader, const std::string & path,
                      const unsigned char * rgb, int width, int height) {
    const auto active = env->GetMethodID(env->GetObjectClass(reader), "active", "(I)Z");
    const bool cold = !cache || cache->path != path;
    if (!active || !env->CallBooleanMethod(reader, active, cold ? -3 : -4)) return {};
    if (cold) {
        cache.reset();
        cache = std::make_unique<Weights>(path);
    }
    auto & model = cache->model;
    auto & projector = cache->projector;
    auto options = llama_context_default_params();
#ifdef SCANNER_HEXAGON
    cache->visual_ops = 0;
    int language_ops = 0;
    options.cb_eval = observe;
    options.cb_eval_user_data = &language_ops;
#endif
    options.n_ctx = std::min<uint32_t>(8192, llama_model_n_ctx_train(model.get()));
    options.n_batch = 512;
    options.n_ubatch = 512;
    options.n_threads = options.n_threads_batch = 4;
    auto ctx = owned<llama_free>(llama_init_from_model(model.get(), options));
    auto bitmap = owned<mtmd_bitmap_free>(mtmd_bitmap_init(width, height, rgb));
    const mtmd_bitmap * images[] = { bitmap.get() };
    const std::string prompt = std::string("<|begin_of_sentence|>User: ") +
        mtmd_default_marker() + "OCR:\nAssistant:\n";
    mtmd_input_text input{prompt.c_str(), prompt.size(), false, true};
    auto chunks = owned<mtmd_input_chunks_free>(mtmd_input_chunks_init());
    if (mtmd_tokenize(projector.get(), chunks.get(), &input, images, 1)) {
        throw std::runtime_error("Cannot tokenize image");
    }
    if (!env->CallBooleanMethod(reader, active, -1)) return {};
    llama_pos pos = 0;
    // Preserve mtmd's chunk order and final logits, exposing the boundary between
    // the vision transformer and language-model prefill to the Android worker.
    const size_t count = mtmd_input_chunks_size(chunks.get());
    size_t input_tokens = 0;
    for (size_t i = 0; i < count; ++i) {
        input_tokens += mtmd_input_chunk_get_n_tokens(mtmd_input_chunks_get(chunks.get(), i));
    }
    const int capacity = llama_n_ctx_seq(ctx.get());
    const int budget = scanner::output_budget(capacity, input_tokens);
    const auto report = env->GetMethodID(env->GetObjectClass(reader), "budget", "(III)V");
    if (!report) return {};
    env->CallVoidMethod(reader, report, capacity, static_cast<jint>(input_tokens), budget);
    if (env->ExceptionCheck()) return {};
    for (size_t i = 0; budget > 0 && i < count; ++i) {
        const auto * chunk = mtmd_input_chunks_get(chunks.get(), i);
        if (mtmd_input_chunk_get_type(chunk) == MTMD_INPUT_CHUNK_TYPE_IMAGE) {
            auto image = owned<mtmd_batch_free>(mtmd_batch_init(projector.get()));
            if (mtmd_batch_add_chunk(image.get(), chunk) || mtmd_batch_encode(image.get())) {
                throw std::runtime_error("Image encoding failed");
            }
            if (!env->CallBooleanMethod(reader, active, -2)) return {};
            if (mtmd_helper_decode_batch_chunk(projector.get(), ctx.get(), chunk, image.get(),
                                               pos, 0, options.n_batch, &pos, nullptr, nullptr)) {
                throw std::runtime_error("Image prefill failed");
            }
        } else if (mtmd_helper_eval_chunk_single(projector.get(), ctx.get(), chunk, pos, 0,
                                                  options.n_batch, i + 1 == count, &pos)) {
            throw std::runtime_error("Prompt processing failed");
        }
    }

#ifdef SCANNER_HEXAGON
    const auto placement = env->GetMethodID(env->GetObjectClass(reader), "placement", "(II)V");
    if (!placement) return {};
    env->CallVoidMethod(reader, placement, cache->visual_ops, language_ops);
    if (env->ExceptionCheck()) return {};
    if (budget > 0 && !cache->visual_ops && !language_ops) {
        throw std::runtime_error("No HTP matrix operations");
    }
#endif
    const auto * vocab = llama_model_get_vocab(model.get());
    auto sampler = owned<llama_sampler_free>(llama_sampler_init_greedy());
    auto batch = owned<llama_batch_ext_free>(llama_batch_ext_init(ctx.get()));
    std::string output;
    std::vector<llama_token> emitted;
    emitted.reserve(budget);
    for (int i = 0; budget > 0 && i <= budget; ++i) {
        if (i % 8 == 0 && !env->CallBooleanMethod(reader, active, i)) return {};
        const auto token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) {
            if (!env->CallBooleanMethod(reader, active, i)) return {};
            if (!env->CallBooleanMethod(reader, active, -5)) return {};
            return output;
        }
        if (i == budget) break;
        emitted.push_back(token);
        if (scanner::repeated_period(emitted.data(), i + 1)) {
            if (!env->CallBooleanMethod(reader, active, i + 1)) return {};
            if (!env->CallBooleanMethod(reader, active, -7)) return {};
            throw std::runtime_error("Incomplete page: repeated output");
        }
        char piece[1024];
        const int size = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
        if (size < 0) throw std::runtime_error("Invalid token");
        output.append(piece, size);
        llama_batch_ext_clear(batch.get());
        const int index = llama_batch_ext_add_token(batch.get(), 0, token);
        if (index < 0) throw std::runtime_error("Token batch full");
        llama_batch_ext_set_pos(batch.get(), index, &pos);
        llama_batch_ext_set_output_logits(batch.get(), index, true);
        if (llama_process(ctx.get(), LLAMA_PROCESS_TYPE_DECODE, batch.get())) {
            throw std::runtime_error("Text decoding failed");
        }
        ++pos;
    }
    if (!env->CallBooleanMethod(reader, active, budget)) return {};
    if (!env->CallBooleanMethod(reader, active, -6)) return {};
    throw std::runtime_error("Incomplete page: output limit reached");
}
}

extern "C" JNIEXPORT jbyteArray JNICALL
SCANNER_READ(
    JNIEnv * env, jobject reader, jstring directory, jbyteArray pixels, jint width, jint height) {
    try {
        if (width <= 0 || height <= 0 || width > 2048 || height > 2048 ||
            env->GetArrayLength(pixels) != width * height * 3) {
            throw std::runtime_error("Invalid image size");
        }
        const char * chars = env->GetStringUTFChars(directory, nullptr);
        if (!chars) return nullptr;
        std::string path(chars);
        env->ReleaseStringUTFChars(directory, chars);
        std::vector<unsigned char> rgb(width * height * 3);
        env->GetByteArrayRegion(pixels, 0, rgb.size(), reinterpret_cast<jbyte *>(rgb.data()));
        auto text = recognize(env, reader, path, rgb.data(), width, height);
        if (env->ExceptionCheck()) return nullptr;
        auto result = env->NewByteArray(text.size());
        if (result) env->SetByteArrayRegion(result, 0, text.size(), reinterpret_cast<const jbyte *>(text.data()));
        return result;
    } catch (const std::exception & e) {
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), e.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
SCANNER_FREE(JNIEnv *, jobject) {
    cache.reset();
}
