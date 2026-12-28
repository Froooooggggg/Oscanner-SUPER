package dev.olaf.oscanner.core.data

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val READ = 1
private const val SAMPLE = 2
private const val COMPLETE = 3
private const val ERROR = 4
private const val DETAIL = 5

/** Bound only by the serial worker. Never put text or source paths in WorkManager's database. */
class VisionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var running = false
    private val requests = Messenger(Handler(Looper.getMainLooper()) { request ->
        val client = request.replyTo ?: return@Handler true
        val page = request.data.getLong("page", -1L)
        val engine = OcrEngine.entries.firstOrNull { it.name == request.data.getString("engine") }
        if (engine == null || running || request.what != READ || page < 0) {
            runCatching { client.send(Message.obtain(null, ERROR)) }
        } else {
            running = true
            val pcPin = request.data.getString("pcPin")
            val image = request.data.getString("maskedImage")
            dev.olaf.oscanner.core.ocr.VisionReader.idleMinutes = request.data.getInt("idle",5).coerceIn(1,30)
            val profile = request.data.getString("profile")
            val regions = request.data.getBoolean("regions", false)
            val npu = request.data.getBoolean("hexagon")
            scope.launch { read(page, engine, pcPin, client, image, profile, regions, npu) }
        }
        true
    })

    override fun onBind(intent: Intent): IBinder = requests.binder

    @Volatile private var stage = 0
    @Volatile private var tokens = 0

    private suspend fun read(page: Long, engine: OcrEngine, pcPin: String?, client: Messenger, image: String?, profile: String?, regions: Boolean, npu: Boolean) {
        val baseline = Process.getElapsedCpuTime()
        stage = 1
        tokens = 0
        var backend: String? = null
        val guard = Any()
        fun sample() = synchronized(guard) {
            val message = Message.obtain(null, SAMPLE, stage, tokens)
            message.data.putLong("cpu", Process.getElapsedCpuTime() - baseline)
            message.data.putString("backend", backend)
            client.send(message)
        }
        fun detail(value: String) {
            val message = Message.obtain(null, DETAIL)
            message.data.putString("detail", value)
            runCatching { client.send(message) }
        }
        val pulse = scope.launch(Dispatchers.IO) {
            val probe = CpuProbe(applicationContext)
            while (true) {
                if (runCatching { sample() }.isFailure) break
                if (engine == OcrEngine.Vision) detail(probe.sample())
                delay(2500)
            }
        }
        try {
            val reader = (application as DataContainerOwner).container.text
            val step: (Int) -> Unit = callback@ { n ->
                if (n == -3 || n == -4) {
                    detail(if (n == -3) "weights_load" else "weights_reused")
                    synchronized(guard) { stage = 1; tokens = 0; sample() }
                    return@callback
                }
                if (n in -7..-5) {
                    sample()
                    detail(when (n) {
                        -5 -> "decode_finished"
                        -6 -> "output_limit tokens=$tokens"
                        else -> "repeated_output tokens=$tokens"
                    })
                    return@callback
                }
                // JNI reports the image and prefill boundaries before token generation.
                val next = when (n) {
                    -1 -> 2
                    -2 -> 3
                    else -> 4
                }
                synchronized(guard) {
                    if (n >= 0) tokens = n
                    if (stage != next) {
                        if (next == 2) backend = if (npu) "hexagon_requested" else dev.olaf.oscanner.core.ocr.VisionReader.backend
                        stage = next
                        sample()
                    }
                }
            }
            if (image != null) {
                require(engine == OcrEngine.Vision && java.io.File(image).name == image)
                val text = kotlinx.coroutines.withContext(Dispatchers.Default) {
                    val bitmap = checkNotNull(android.graphics.BitmapFactory.decodeFile(java.io.File(cacheDir,image).path))
                    try {
                        val pack = dev.olaf.oscanner.core.ocr.VisionPack(applicationContext, profile)
                        check(pack.quantized)
                        dev.olaf.oscanner.core.ocr.VisionReader(pack, coroutineContext[kotlinx.coroutines.Job], step, ::detail, npu)
                            .use { it.readRebuild(applicationContext, bitmap, checkNotNull(coroutineContext[kotlinx.coroutines.Job]), ::detail, regions) }
                    } finally { bitmap.recycle() }
                }
                val response = Message.obtain(null, COMPLETE)
                response.data.putString("preview",text)
                client.send(response)
                return
            }
            val result = reader.preview(page, engine, pcPin = pcPin, profile = profile, visionStep = step, diagnostics = ::detail, preferNpu = npu) { fraction ->
                if (engine == OcrEngine.Pc) {
                    val next = if (fraction >= 0.55f) 6 else 5
                    synchronized(guard) {
                        if (stage != next) {
                            stage = next
                            sample()
                        }
                    }
                } else if (engine != OcrEngine.Vision) stage = 2
            }
            sample()
            pulse.cancel()
            val response = Message.obtain(null, COMPLETE)
            response.data.putString("preview", reader.vision.encode(result))
            client.send(response)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            detail("inference_failure type=${e.javaClass.simpleName} cause=${e.cause?.javaClass?.simpleName}")
            android.util.Log.w("ScannerRebuild","Inference failed",e)
            runCatching { client.send(Message.obtain(null, ERROR)) }
        } finally {
            pulse.cancel()
            running = false
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
        // Native image encoding cannot be interrupted by coroutine cancellation. Only the
        // dedicated, now unbound inference process can be stopped here, never the UI process.
        if (running && isVisionProcess(this)) Process.killProcess(Process.myPid())
    }
}

fun isVisionProcess(context: Context): Boolean {
    val name = if (android.os.Build.VERSION.SDK_INT >= 28) {
        android.app.Application.getProcessName()
    } else {
        context.getSystemService(android.app.ActivityManager::class.java).runningAppProcesses
            ?.firstOrNull { it.pid == Process.myPid() }?.processName
    }
    return name == context.packageName + ":vision"
}

internal class VisionTimeout(val reason: String) : Exception()

/** Unbinding on timeout, cancellation or caller death releases the private service. */
internal suspend fun runVision(
    context: Context,
    page: Long,
    engine: OcrEngine,
    pcPin: String?,
    start: Long,
    trace: OcrTrace,
    sample: suspend (stage: Int, tokens: Int, cpu: Long) -> Unit,
    maskedImage: String? = null,
    profile: String? = null,
    directRegions: Boolean = false,
): String {
    val events = Channel<Message>(Channel.UNLIMITED)
    val replies = Messenger(Handler(Looper.getMainLooper()) {
        events.trySend(Message.obtain(it))
        true
    })
    val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val request = Message.obtain(null, READ)
            request.replyTo = replies
            request.data.putLong("page", page)
            request.data.putString("engine", engine.name)
            request.data.putString("pcPin", pcPin)
            request.data.putString("maskedImage",maskedImage)
            request.data.putString("profile",profile)
            request.data.putBoolean("regions",directRegions)
            request.data.putBoolean("hexagon", context.getSharedPreferences("vl",0).getBoolean("hexagon", false))
            request.data.putInt("idle",context.getSharedPreferences("vl",0).getInt("minutes",5))
            runCatching { Messenger(binder).send(request) }.onFailure { events.close() }
        }
        override fun onServiceDisconnected(name: ComponentName) { events.close() }
        override fun onBindingDied(name: ComponentName) { events.close() }
        override fun onNullBinding(name: ComponentName) { events.close() }
    }
    var reported = false
    val watch = VisionWatch(start)
    trace.event("bind_service engine=$engine")
    check(context.bindService(Intent(context, VisionService::class.java), connection, Context.BIND_AUTO_CREATE))
    try {
        while (true) {
            val event = withTimeoutOrNull(VisionWatch.NO_ACTIVITY) { events.receive() } ?: throw VisionTimeout("no_response")
            when (event.what) {
                DETAIL -> event.data.getString("detail")?.let { trace.event(it) }
                COMPLETE -> {
                    trace.event("service_complete")
                    return checkNotNull(event.data.getString("preview"))
                }
                SAMPLE -> {
                    if (!reported) event.data.getString("backend")?.let {
                        trace.event("backend_" + it)
                        reported = true
                    }
                    val cpu = event.data.getLong("cpu")
                    if (watch.stalled(SystemClock.elapsedRealtime(), cpu, event.arg1, event.arg2)) {
                        throw VisionTimeout(if (SystemClock.elapsedRealtime() - start >= VisionWatch.PAGE_LIMIT) "page_limit" else "no_activity")
                    }
                    sample(event.arg1, event.arg2, cpu)
                }
                else -> error("Vision service failed")
            }
        }
    } finally {
        events.close()
        context.unbindService(connection)
    }
}
