package dev.olaf.oscanner.core.imaging

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtProvider
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log

/** Process-lifetime sessions for the handwriting network. Keep tile processing serialized. */
internal class HandInference(private val context: Context, private val chance: (Float) -> Byte) {
    private var tried = false
    private var loaded: OrtSession? = null

    /** Load the CPU reference once, on first use. */
    val session: OrtSession?
        @Synchronized get() {
            if (tried) return loaded
            tried = true
            loaded = runCatching { open(context, htp = false) }
                .onFailure { Log.w(TAG, "Handwriting network failed to load", it) }.getOrNull()
            return loaded
        }

    private fun open(app: Context, htp: Boolean): OrtSession {
        val env = OrtEnvironment.getEnvironment()
        return OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(4)
            // Release working memory between tiles on mobile.
            options.setCPUArenaAllocator(false)
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            if (htp) {
                options.addConfigEntry("session.disable_cpu_ep_fallback", "1")
                options.addQnn(mapOf("backend_path" to "libQnnHtp.so"))
            }
            env.createSession(app.assets.open(MODEL).use { it.readBytes() }, options)
        }
    }

    private var accelerator: OrtSession? = null
    private var probed = false
    private val validatedShapes = mutableSetOf<Pair<Int, Int>>()

    // Only the installed runtime can tell us whether this build includes QNN. An HTP
    // failure must not disable the CPU model or fall through to colour-only cleanup.
    @Synchronized
    fun infer(cpu: OrtSession, input: OnnxTensor, width: Int, height: Int): FloatArray {
        if (!probed) {
            probed = true
            val providers = runCatching { OrtEnvironment.getAvailableProviders() }.getOrNull()
            Log.i(TAG, "ONNX providers: $providers")
            if (providers != null && OrtProvider.QNN in providers) {
                accelerator = runCatching { open(context, htp = true) }
                    .onFailure { Log.w(TAG, "HTP unavailable, using CPU", it) }.getOrNull()
            }
        }
        val htp = accelerator ?: return logits(cpu, input)
        val shape = width to height
        val reference = if (shape in validatedShapes) null else logits(cpu, input)
        return try {
            val output = logits(htp, input)
            check(output.size == width * height && output.all { it.isFinite() })
            if (reference != null) {
                // A difference crossing a hand/print threshold can change an entire stroke.
                check(output.size == reference.size && output.indices.all { chance(output[it]) == chance(reference[it]) })
                validatedShapes.add(shape)
                Log.i(TAG, "HTP mask verified at ${width}x$height")
            }
            output
        } catch (failure: Exception) {
            accelerator = null
            runCatching { htp.close() }
            Log.w(TAG, "HTP inference or validation failed, using CPU", failure)
            reference ?: logits(cpu, input)
        }
    }

    private fun logits(net: OrtSession, input: OnnxTensor): FloatArray =
        net.run(mapOf(net.inputNames.first() to input)).use { result ->
            val buffer = (result[0] as OnnxTensor).floatBuffer
            FloatArray(buffer.remaining()).also { buffer.get(it) }
        }

    private companion object {
        const val TAG = "HandInference"
        const val MODEL = "clean/hand.onnx"
    }
}
