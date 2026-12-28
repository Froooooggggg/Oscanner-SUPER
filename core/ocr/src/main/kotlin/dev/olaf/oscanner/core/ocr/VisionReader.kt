package dev.olaf.oscanner.core.ocr

import android.graphics.Bitmap
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt

class VisionReader(
    private val pack: VisionPack,
    private val job: Job? = null,
    private val step: (Int) -> Unit = {},
    private val diagnostics: (String) -> Unit = {},
    private val preferNpu: Boolean = false,
) : PageReader {
    private external fun unloadHexagon()
    private external fun recognizeHexagon(path: String, pixels: ByteArray, width: Int, height: Int): ByteArray
    private external fun unload()
    fun placement(vision: Int, language: Int) {
        diagnostics("HTP0 scheduled_matmul vision=$vision language=$language")
    }

    private fun infer(rgb: ByteArray, width: Int, height: Int): ByteArray {
        val path = pack.directory.path
        return runVisionBackend(preferNpu, { hexagonLoaded }, diagnostics, {
            if (!usingHexagon) unload()
            usingHexagon = true
            recognizeHexagon(path, rgb, width, height).also { job?.ensureActive() }
        }, {
            job?.ensureActive()
            if (usingHexagon) {
                unloadHexagon()
                usingHexagon = false
            }
            diagnostics("backend=CPU kernel=$backend")
            recognize(path, rgb, width, height)
        })
    }

    private external fun recognize(path: String, pixels: ByteArray, width: Int, height: Int): ByteArray
    private var progress: (Float) -> Unit = {}
    private var outputBudget = 1

    fun budget(capacity: Int, input: Int, output: Int) {
        outputBudget = output.coerceAtLeast(1)
        diagnostics("context=$capacity inputTokens=$input outputBudget=$output")
    }

    fun active(tokens: Int): Boolean {
        if (job?.isActive == false) return false
        step(tokens)
        if (tokens >= 0) progress(0.4f + 0.59f * tokens / outputBudget)
        return job?.isActive != false
    }

    override fun read(image: Bitmap, onProgress: (Float) -> Unit): OcrResult = synchronized(lock) {
        check(supported && pack.installed)
        job?.ensureActive()
        // Bound visual token count for both portrait and landscape pages.
        val scale = if (pack.quantized) {
            minOf(1.0, 1200.0 / maxOf(image.width, image.height),
                kotlin.math.sqrt(560.0 * 784 / (image.width.toDouble() * image.height)))
        } else minOf(1.0, 1400.0 / maxOf(image.width, image.height))
        val width = (image.width * scale).roundToInt().coerceAtLeast(1)
        val height = (image.height * scale).roundToInt().coerceAtLeast(1)
        diagnostics("VL profile=${pack.active} threads=4 requested=${if (preferNpu) "Hexagon" else "CPU"} " +
            "input=${image.width}x${image.height} resized=${width}x$height")
        val small = Bitmap.createScaledBitmap(image, width, height, true)
        val pixels = IntArray(width * height)
        small.getPixels(pixels, 0, width, 0, 0, width, height)
        if (small !== image) small.recycle()
        val rgb = ByteArray(pixels.size * 3)
        pixels.forEachIndexed { i, pixel ->
            rgb[3 * i] = (pixel shr 16).toByte()
            rgb[3 * i + 1] = (pixel shr 8).toByte()
            rgb[3 * i + 2] = pixel.toByte()
        }
        onProgress(0.1f)
        progress = onProgress
        val text = try {
            android.util.Log.i("ScannerRebuild", "VL request generation=" + epoch)
            pending?.cancel(false)
            val generation = ++epoch
            try {
                infer(rgb, width, height).decodeToString().trim()
            } finally {
                val release = VisionReader(pack)
                pending = timer.schedule({
                    synchronized(lock) {
                        if (generation == epoch) {
                            if (usingHexagon) release.unloadHexagon() else release.unload()
                            usingHexagon = false
                            android.util.Log.i("ScannerRebuild", "Idle VL weights released")
                        }
                    }
                }, idleMinutes.toLong(), java.util.concurrent.TimeUnit.MINUTES)
            }
        } finally {
            progress = {}
        }
        job?.ensureActive()
        check(text.isNotBlank())
        val rows = locateRows(image, text.lines())
        onProgress(1f)
        OcrResult(text, rows, rowOrdered = rows.isNotEmpty())
    }

    /** VL returns text without coordinates. Use physical ruled rows only when counts agree.
     * Leave unstructured pages unpositioned instead of guessing where individual words go. */
    private fun locateRows(image: Bitmap, lines: List<String>): List<OcrWord> {
        if (lines.any { it.isBlank() } || !OpenCVLoader.initLocal()) return emptyList()
        val rgba = Mat()
        val bgr = Mat()
        try {
            Utils.bitmapToMat(image, rgba)
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
            val grid = RuledGrid.cells(bgr) ?: return emptyList()
            if (grid.size != lines.size * 2) return emptyList()
            return lines.mapIndexed { i, text ->
                val cell = grid[2 * i]
                OcrWord(text, 0f, cell[0].y.toFloat() / image.height,
                    1f, cell[2].y.toFloat() / image.height, 0f)
            }
        } finally {
            rgba.release()
            bgr.release()
        }
    }

    override fun close() = Unit

    companion object {
        private val lock = Any()
        @Volatile var idleMinutes = 5
        private val timer = java.util.concurrent.ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
        private var pending: java.util.concurrent.ScheduledFuture<*>? = null
        private var epoch = 0L
        private var usingHexagon = false
        private val hexagonLoaded by lazy {
            hasFastArm() && runCatching { System.loadLibrary("scanner_vl_htp") }.isSuccess
        }
        private fun hasFastArm(): Boolean = runCatching {
            android.os.Build.SUPPORTED_ABIS.first() == "arm64-v8a" &&
                java.io.File("/proc/cpuinfo").useLines { lines ->
                    val cores = lines.filter { it.startsWith("Features") }.toList()
                    cores.isNotEmpty() && cores.all { line ->
                        val flags = line.substringAfter(':').trim().split(Regex("\\s+"))
                        flags.containsAll(listOf("fphp", "asimdhp", "asimddp"))
                    }
                }
        }.getOrDefault(false)

        val backend by lazy {
            runCatching {
                if (System.getProperty("os.arch") == "x86_64") {
                    val flags = java.io.File("/proc/cpuinfo").useLines { lines ->
                        lines.first { it.startsWith("flags") }.split(' ')
                    }
                    check(flags.containsAll(listOf("avx2", "bmi2", "f16c", "fma")))
                }
                if (hasFastArm() && runCatching { System.loadLibrary("scanner_vl_fast") }.isSuccess) {
                    "arm_fp16_dotprod"
                } else {
                    System.loadLibrary("scanner_vl")
                    "base"
                }
            }.getOrNull()
        }
        val supported get() = backend != null
    }
}

/** Do not retry cancellation, output exhaustion or repetition as an accelerator failure. */
internal inline fun runVisionBackend(
    preferNpu: Boolean,
    available: () -> Boolean,
    log: (String) -> Unit,
    hexagon: () -> ByteArray,
    cpu: () -> ByteArray,
): ByteArray {
    if (!preferNpu) return cpu()
    if (!available()) {
        log("fallback_cpu reason=hexagon_library_unavailable")
        return cpu()
    }
    val result = try {
        hexagon()
    } catch (cancelled: java.util.concurrent.CancellationException) {
        throw cancelled
    } catch (failure: IllegalStateException) {
        if (failure.message?.startsWith("Incomplete page:") == true) throw failure
        // Never write native exception text or model paths to the exportable log.
        val reason = when (failure.message) {
            "HTP0 unavailable" -> "device_unavailable"
            "No HTP matrix operations" -> "no_htp_matmul"
            "PaddleOCR-VL initialization failed" -> "init_failed"
            else -> "inference_failed"
        }
        log("fallback_cpu reason=$reason")
        return cpu()
    }
    if (result.isEmpty()) {
        log("fallback_cpu reason=empty_result")
        return cpu()
    }
    log("backend=Hexagon mixed_CPU_allowed")
    return result
}
