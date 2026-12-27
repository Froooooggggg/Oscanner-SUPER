#include <jni.h>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

namespace {
template<auto release, class T>
auto owned(T * value) {
    if (!value) throw std::runtime_error("PaddleOCR-VL initialization failed");
    return std::unique_ptr<T, decltype(release)>(value, release);
}

struct Weights {
    std::string path;
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model{nullptr, llama_model_free};
    std::unique_ptr<mtmd_context, decltype(&mtmd_free)> projector{nullptr, mtmd_free};
    explicit Weights(const std::string & path) : path(path) {
        static const bool initialized = [] { llama_backend_init(); return true; }();
        (void) initialized;
        auto params = llama_model_default_params();
        params.n_gpu_layers = 0;
        model = owned<llama_model_free>(
            llama_model_load_from_file((path + "/model.gguf").c_str(), params));
        auto vision = mtmd_context_params_default();
        vision.use_gpu = false;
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
    if (!cache || cache->path != path) {
        cache.reset();
        cache = std::make_unique<Weights>(path);
    }
    auto & model = cache->model;
    auto & projector = cache->projector;
    auto options = llama_context_default_params();
    options.n_ctx = 4096;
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
    const auto active = env->GetMethodID(env->GetObjectClass(reader), "active", "(I)Z");
    if (!active || !env->CallBooleanMethod(reader, active, -1)) return {};
    llama_pos pos = 0;
    // Preserve mtmd's chunk order and final logits, exposing the boundary between
    // the vision transformer and language-model prefill to the Android worker.
    const size_t count = mtmd_input_chunks_size(chunks.get());
    for (size_t i = 0; i < count; ++i) {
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

    const auto * vocab = llama_model_get_vocab(model.get());
    auto sampler = owned<llama_sampler_free>(llama_sampler_init_greedy());
    auto batch = owned<llama_batch_ext_free>(llama_batch_ext_init(ctx.get()));
    std::string output;
    for (int i = 0; i < 2048; ++i) {
        if (i % 8 == 0 && !env->CallBooleanMethod(reader, active, i)) return {};
        const auto token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) return output;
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
    throw std::runtime_error("Incomplete page: output limit reached");
}
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_olaf_oscanner_core_ocr_VisionReader_recognize(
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
Java_dev_olaf_oscanner_core_ocr_VisionReader_unload(JNIEnv *, jobject) {
    cache.reset();
}
