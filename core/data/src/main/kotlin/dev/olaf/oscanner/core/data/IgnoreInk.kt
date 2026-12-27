package dev.olaf.oscanner.core.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.io.File

/** Coordinates and brush diameter are fractions of the visible page (diameter uses width). */
data class IgnoreInk(val page: Long, val render: String, val diameter: Float, val points: FloatArray)

object InkDraft {
    fun read(dir: File) = if (File(dir,"ink").exists()) IgnoreMask.load(dir) else emptyList()
    fun write(dir: File, strokes: List<IgnoreInk>) {
        val temp = File(dir,"pending")
        IgnoreMask.save(temp,strokes)
        check(File(temp,"ink").renameTo(File(dir,"ink")))
    }
}

internal object IgnoreMask {
    fun save(dir: File, strokes: List<IgnoreInk>) {
        dir.mkdirs()
        java.io.DataOutputStream(File(dir,"ink").outputStream().buffered()).use { out ->
            out.writeInt(strokes.size)
            strokes.forEach {
                out.writeLong(it.page)
                out.writeUTF(it.render)
                out.writeFloat(it.diameter)
                out.writeInt(it.points.size)
                it.points.forEach(out::writeFloat)
            }
        }
    }

    fun load(dir: File) = java.io.DataInputStream(File(dir,"ink").inputStream().buffered()).use { input ->
        List(input.readInt()) {
            IgnoreInk(input.readLong(),input.readUTF(),input.readFloat(),FloatArray(input.readInt()) { input.readFloat() })
        }
    }

    fun apply(image: Bitmap, strokes: List<IgnoreInk>): Bitmap {
        if (strokes.isEmpty()) return image
        val copy = image.copy(Bitmap.Config.ARGB_8888,true)
        val canvas = Canvas(copy)
        val paint = Paint().apply { color = Color.WHITE; strokeCap = Paint.Cap.ROUND }
        // Negative diameters restore source pixels.
        val source = android.graphics.BitmapShader(image,android.graphics.Shader.TileMode.CLAMP,android.graphics.Shader.TileMode.CLAMP)
        for (stroke in strokes) {
            paint.shader = if (stroke.diameter < 0) source else null
            paint.strokeWidth = kotlin.math.abs(stroke.diameter) * copy.width
            val p = stroke.points
            var x = p[0]*copy.width
            var y = p[1]*copy.height
            canvas.drawCircle(x,y,paint.strokeWidth/2,paint)
            for (i in 2 until p.size step 2) {
                val nextX = p[i]*copy.width
                val nextY = p[i+1]*copy.height
                canvas.drawLine(x,y,nextX,nextY,paint)
                canvas.drawCircle(nextX,nextY,paint.strokeWidth/2,paint)
                x = nextX
                y = nextY
            }
        }
        image.recycle()
        return copy
    }
}
