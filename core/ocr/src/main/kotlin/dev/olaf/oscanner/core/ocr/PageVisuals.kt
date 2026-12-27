package dev.olaf.oscanner.core.ocr

import ai.onnxruntime.*
import android.content.Context
import android.graphics.*
import java.io.File
import java.nio.FloatBuffer

/** Same 800px RGB input, class IDs and reading order as pc/layout.py. */
object PageVisuals {
    data class Region(val rect: Rect, val table: Boolean, val fraction: Float)
    private data class Block(val tag: Int, val rect: Rect, val order: Float)
    fun detect(context: Context, image: Bitmap, split: (Float) -> Unit): List<Region> {
        val path = File(context.noBackupFilesDir, "layout.onnx")
        if (!path.isFile) return emptyList()
        val env = OrtEnvironment.getEnvironment()
        val n = 800 * 800
        val scaled = Bitmap.createScaledBitmap(image,800,800,true)
        val pixels = IntArray(n)
        scaled.getPixels(pixels,0,800,0,0,800,800)
        if (scaled !== image) scaled.recycle()
        val rgb = FloatArray(n*3) { ((pixels[it%n] ushr (16-8*(it/n))) and 255)/255f }
        val w = image.width
        val h = image.height
        fun tensor(data: FloatArray, vararg shape: Long) =
            OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape)
        val blocks = mutableListOf<Block>()
        OrtSession.SessionOptions().use { opts ->
            opts.setIntraOpNumThreads(3)
            env.createSession(path.path,opts).use { net ->
                tensor(rgb,1,3,800,800).use { input ->
                    tensor(floatArrayOf(800f,800f),1,2).use { size ->
                        tensor(floatArrayOf(800f/h,800f/w),1,2).use { scale ->
                            net.run(mapOf("image" to input,"im_shape" to size,"scale_factor" to scale)).use { result ->
                                val data = (result[0] as OnnxTensor).floatBuffer
                                while (data.remaining() >= 7) {
                                    val row = FloatArray(7)
                                    data.get(row)
                                    if (row[1] < .5f) continue
                                    val rect = Rect(row[2].toInt(),row[3].toInt(),row[4].toInt()+1,row[5].toInt()+1)
                                    if (rect.intersect(0,0,w,h)) blocks.add(Block(row[0].toInt(),rect,row[6]))
                                }
                            }
                        }
                    }
                }
            }
        }
        val ordered = blocks.sortedBy { it.order }
        val text = ordered.filter { it.tag in setOf(4,5,6,17,22) }
        fun weight(b: Block) = b.rect.width().toDouble()*b.rect.height()
        val total = text.sumOf(::weight)
        // Require substantial, vertically overlapping text on both sides of a gutter.
        val left = text.filter { it.rect.right <= .54*w && it.rect.centerX() < .39*w }
        val right = text.filter { it.rect.left >= .46*w && it.rect.centerX() > .61*w }
        if (left.size >= 2 && right.size >= 2 && minOf(left.sumOf(::weight),right.sumOf(::weight)) > total*.22 &&
            left.sumOf(::weight)+right.sumOf(::weight) > total*.76 &&
            minOf(left.maxOf { it.rect.bottom },right.maxOf { it.rect.bottom }) -
            maxOf(left.minOf { it.rect.top },right.minOf { it.rect.top }) > h*.32) {
            split((left.sumOf(::weight)/(left.sumOf(::weight)+right.sumOf(::weight))).toFloat())
        }
        return ordered.filter { it.tag in setOf(1,3,14,20,21) && (it.tag==21 || weight(it)<.65*w*h) }
            .map { block ->
                val fraction = if (total>0) text.filter { it.order<block.order }.sumOf(::weight)/total else 1.0
                Region(block.rect,block.tag==21,fraction.toFloat())
            }
    }
}
