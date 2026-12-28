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
        dir.mkdirs()
        val temp = java.nio.file.Files.createTempDirectory(dir.toPath(), "pending-").toFile()
        try {
            IgnoreMask.save(temp, strokes)
            java.nio.file.Files.move(
                File(temp, "ink").toPath(), File(dir, "ink").toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
        } finally {
            File(temp, "ink").delete()
            temp.delete()
        }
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

    fun load(dir: File): List<IgnoreInk> {
        val file = File(dir, "ink")
        val length = file.length()
        return java.io.DataInputStream(file.inputStream().buffered()).use { input ->
            val count = input.readInt()
            // Each record has a page, UTF length, diameter, point count and at least one (x,y).
            require(count >= 0 && count <= (length - 4) / 26)
            val strokes = List(count) {
                val page = input.readLong()
                val render = input.readUTF()
                val diameter = input.readFloat()
                val size = input.readInt()
                require(page > 0 && render.isNotBlank() && diameter != 0f && diameter in -1f..1f)
                require(size >= 2 && size % 2 == 0 && size <= length / 4)
                val points = FloatArray(size) { input.readFloat().also { require(it in 0f..1f) } }
                IgnoreInk(page, render, diameter, points)
            }
            require(input.read() == -1)
            strokes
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
