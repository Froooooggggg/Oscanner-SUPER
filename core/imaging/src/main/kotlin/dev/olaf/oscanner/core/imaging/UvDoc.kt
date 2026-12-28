package dev.olaf.oscanner.core.imaging

import ai.onnxruntime.*
import android.content.Context
import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc

/** PaddleX UVDoc uses normalized BGR planes, and returns the inverse sampling grid. */
object UvDoc {
    private val timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
    private var release: java.util.concurrent.ScheduledFuture<*>? = null
    private var cached: OrtSession? = null
    private var generation = 0L

    data class Result(val bitmap: Bitmap, val applied: Boolean, val millis: Long, val reason: String)

    @Synchronized
    fun restore(context: Context, source: Bitmap, cropped: Boolean, force: Boolean): Result {
        PageRenderer.ensureLoaded()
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
            val (grid,ms) = predict(env,session,source)
            fun keep(reason: String) = Result(source.copy(Bitmap.Config.ARGB_8888,false),false,ms,reason)
            val candidate = remap(source,grid,cropped) ?: return keep("坐标异常或局部折叠")
            val before = curvature(source)
            val after = curvature(candidate)
            val reason = when {
                before == null || after == null -> "缺少可对比的文字行"
                before < 0.002f -> "原页较直"
                !RepairBounds.improves(before, after, force) -> "未测得明显改善"
                else -> return Result(candidate,true,ms,"文字行弯曲度降低")
            }
            candidate.recycle()
            return keep(reason)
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

    private fun curvature(image: Bitmap): Float? {
        val pixels = Mat()
        try {
            Utils.bitmapToMat(image,pixels)
            val lines = CurveDetector.measuredCurve(pixels)?.lines ?: return null
            return lines.map { line ->
                RepairBounds.bow { t -> Bend.lineY(line,line.from+(line.to-line.from)*t) }
            }.average().toFloat().takeIf { it.isFinite() } ?: 0f
        } finally { pixels.release() }
    }

    private fun predict(env: OrtEnvironment, session: OrtSession, source: Bitmap): Pair<FloatArray,Long> {
        val w = 488
        val h = 712
        val preview = Bitmap.createScaledBitmap(source,w,h,true)
        val plane = w*h
        val row = IntArray(w)
        val data = ByteBuffer.allocateDirect(plane*12).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (y in 0 until h) {
            preview.getPixels(row,0,w,0,y,w,1)
            for (x in row.indices) {
                val i = y*w+x
                val c = row[x]
                data.put(i,(c and 255)/255f)
                data.put(i+plane,((c ushr 8) and 255)/255f)
                data.put(i+2*plane,((c ushr 16) and 255)/255f)
            }
        }
        if (preview !== source) preview.recycle()
        OnnxTensor.createTensor(env,data,longArrayOf(1,3,h.toLong(),w.toLong())).use { input ->
            val start = System.nanoTime()
            session.run(mapOf("image" to input)).use { result ->
                val ms = (System.nanoTime()-start)/1_000_000L
                val tensor = result[0] as OnnxTensor
                check(tensor.info.shape.contentEquals(longArrayOf(1,2,45,31)))
                val grid = FloatArray(2*45*31)
                tensor.floatBuffer.get(grid)
                return grid to ms
            }
        }
    }

    fun bookPage(source: Bitmap, guess: Float, left: Boolean): Bitmap? {
        val h = (900f*source.height/source.width).toInt().coerceAtLeast(1)
        if (h !in 220..900) return null
        PageRenderer.ensureLoaded()
        val rgba = Mat()
        val small = Mat()
        val mono = Mat()
        val bytes = ByteArray(900*h)
        try {
            Utils.bitmapToMat(source,rgba)
            Imgproc.resize(rgba,small,Size(900.0,h.toDouble()),0.0,0.0,Imgproc.INTER_AREA)
            Imgproc.cvtColor(small,mono,Imgproc.COLOR_RGBA2GRAY)
            mono.get(0,0,bytes)
        } finally {
            rgba.release()
            small.release()
            mono.release()
        }
        val gray = IntArray(bytes.size) { bytes[it].toInt() and 255 }
        val pair = SpreadSurface.pair(gray,900,h,guess) ?: return null
        val s = if (left) pair.first else pair.second
        return sample(source,s.grid,(source.width*s.width).toInt(),(source.height*s.height).toInt())
    }

    private fun remap(source: Bitmap, grid: FloatArray, cropped: Boolean): Bitmap? {
        PageRenderer.ensureLoaded()
        val w = source.width
        val h = source.height
        if (!RepairBounds.anchor(grid,cropped)) return null
        return sample(source,grid,w,h)
    }

    internal fun sample(source: Bitmap,grid: FloatArray,w: Int,h: Int): Bitmap? {
        PageRenderer.ensureLoaded()
        // A bilinear cell must preserve orientation at all four corners.
        for (y in 0 until 44) for (x in 0 until 30) {
            val start = y*31+x
            for (r in 0..1) for (c in 0..1) {
                val a = start+r*31
                val b = start+c
                val det = (grid[a+1]-grid[a])*(grid[b+1426]-grid[b+1395]) -
                    (grid[a+1396]-grid[a+1395])*(grid[b+31]-grid[b])
                if (!det.isFinite() || det <= 0f) return null
            }
        }
        val src = Mat()
        val dst = Mat()
        val map = Mat()
        val empty = Mat()
        try {
            Utils.bitmapToMat(source,src)
            dst.create(h,w,src.type())
            val row = FloatArray(62)
            val coords = FloatArray(2*w)
            // Bilinear grid interpolation with aligned corners, in strips to bound peak memory.
            for (start in 0 until h step 128) {
                val count = minOf(128,h-start)
                map.create(count,w,CvType.CV_32FC2)
                for (y in 0 until count) {
                    val v = (start+y)*44f/maxOf(1,h-1)
                    val j = minOf(43,v.toInt())
                    for (k in row.indices) {
                        val i = j*31 + k%31 + (k/31)*1395
                        row[k] = grid[i]+(grid[i+31]-grid[i])*(v-j)
                    }
                    for (x in 0 until w) {
                        val u = x*30f/maxOf(1,w-1)
                        val i = minOf(29,u.toInt())
                        coords[2*x] = (row[i]+(row[i+1]-row[i])*(u-i))*(source.width-1)
                        coords[2*x+1] = (row[i+31]+(row[i+32]-row[i+31])*(u-i))*(source.height-1)
                    }
                    map.put(y,0,coords)
                }
                val strip = dst.rowRange(start,start+count)
                try { Imgproc.remap(src,strip,map,empty,Imgproc.INTER_CUBIC,Core.BORDER_REPLICATE) }
                finally { strip.release() }
            }
            return Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).also { Utils.matToBitmap(dst,it) }
        } finally {
            src.release()
            dst.release()
            map.release()
            empty.release()
        }
    }
}
