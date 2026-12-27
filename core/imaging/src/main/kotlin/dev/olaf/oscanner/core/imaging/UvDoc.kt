package dev.olaf.oscanner.core.imaging

import ai.onnxruntime.*
import android.content.Context
import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** PaddleX UVDoc uses normalized BGR planes, and returns the resampled image. */
object UvDoc {
    private val timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
    private var release: java.util.concurrent.ScheduledFuture<*>? = null
    private var cached: OrtSession? = null
    private var generation = 0L

    @Synchronized
    fun restore(context: Context, source: Bitmap): Bitmap {
        val current = ++generation
        release?.cancel(false)
        try {
            val env = OrtEnvironment.getEnvironment()
            val session = cached ?: OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(3)
                options.setInterOpNumThreads(1)
                options.setCPUArenaAllocator(false)
                val model = context.assets.open("uvdoc.onnx").use { it.readBytes() }
                env.createSession(model,options).also { cached = it }
            }
            return run(env,session,source)
        } finally {
            val minutes = context.getSharedPreferences("vl",0).getInt("minutes",5).coerceIn(1,30)
            release = timer.schedule({
                synchronized(this) {
                    if (generation == current) {
                        val old = cached
                        cached = null
                        old?.close()
                    }
                }
            },minutes.toLong(),java.util.concurrent.TimeUnit.MINUTES)
        }
    }

    private fun run(env: OrtEnvironment, session: OrtSession, source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val plane = w*h
        val row = IntArray(w)
        val data = ByteBuffer.allocateDirect(plane*12).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (y in 0 until h) {
            source.getPixels(row,0,w,0,y,w,1)
            for (x in row.indices) {
                val i = y*w+x
                val c = row[x]
                data.put(i,(c and 255)/255f)
                data.put(i+plane,((c ushr 8) and 255)/255f)
                data.put(i+2*plane,((c ushr 16) and 255)/255f)
            }
        }
        OnnxTensor.createTensor(env,data,longArrayOf(1,3,h.toLong(),w.toLong())).use { input ->
            session.run(mapOf("image" to input)).use { result ->
                val tensor = result[0] as OnnxTensor
                check(tensor.info.shape.contentEquals(input.info.shape))
                val pixels = tensor.floatBuffer
                val out = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                fun channel(i: Int) = (pixels.get(i)*255f).roundToInt().coerceIn(0,255)
                for (y in 0 until h) {
                    for (x in row.indices) {
                        val i = y*w+x
                        row[x] = (255 shl 24) or (channel(i+2*plane) shl 16) or
                            (channel(i+plane) shl 8) or channel(i)
                    }
                    out.setPixels(row,0,w,0,y,w,1)
                }
                return out
            }
        }
    }
}
