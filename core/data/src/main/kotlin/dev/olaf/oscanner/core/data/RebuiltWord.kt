package dev.olaf.oscanner.core.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.olaf.oscanner.core.pdf.*
import java.io.ByteArrayOutputStream
import java.io.File
import org.json.JSONObject

/** Use the snapshot only for an unchanged page. Never read through later edits. */
internal fun rebuiltWord(original: File, transcript: String): List<LayoutBlock>? {
    val file = File(original.parentFile,"rebuild.json")
    if (!file.isFile) return null
    val data = JSONObject(file.readText())
    val figures = data.optJSONArray("figures") ?: return null
    if (data.getString("text") != transcript) return null
    val rows = data.getJSONArray("rows")
    val lines = Formula.paragraphs(transcript)
    val blocks = mutableListOf<LayoutBlock>()
    val aligned = lines.count { it.isNotBlank() } == rows.length()
    val columns = aligned && data.optBoolean("twoColumns")
    fun column(x: Double) = if (!columns) 0 else if (x < .5) 1 else 2
    var rowIndex = 0
    lines.forEachIndexed { index, line ->
        val top = if (aligned && rowIndex < rows.length()) rows.getJSONArray(rowIndex).getDouble(2).toFloat()
            else index.toFloat()/lines.size
        val col = if (columns && rows.length()>0) column(rows.getJSONArray(minOf(rowIndex,rows.length()-1)).getDouble(1)) else 0
        if (line.isNotBlank()) rowIndex++
        blocks.add(LayoutParagraph(line, ParagraphStyle.Body, false, 1f, top, column = col))
    }
    if (figures.length() == 0) return blocks
    val image = checkNotNull(BitmapFactory.decodeFile(original.path))
    try {
        for (i in 0 until figures.length()) {
            val box = figures.getJSONObject(i).getJSONArray("box")
            fun x(n: Int) = (box.getDouble(n)*image.width).toInt().coerceIn(0,image.width)
            fun y(n: Int) = (box.getDouble(n)*image.height).toInt().coerceIn(0,image.height)
            val w = x(2)-x(0)
            val h = y(3)-y(1)
            if (w<=0 || h<=0) continue
            val crop = Bitmap.createBitmap(image,x(0),y(1),w,h)
            try {
                val bytes = ByteArrayOutputStream()
                check(crop.compress(Bitmap.CompressFormat.JPEG,95,bytes))
                // Body is 11pt and the usable page width is 170mm (482pt).
                val isTable = figures.getJSONObject(i).optBoolean("table")
                val share = if (isTable) tableWidthInChars(crop)?.let {
                    (it * 9.8f / 482f).coerceAtMost(w.toFloat()/image.width)
                } ?: w.toFloat()/image.width else w.toFloat()/image.width
                val beside = figures.getJSONObject(i).optBoolean("beside",
                    if (isTable) share <= .26f && share*h/w <= .31f else share < .54f)
                blocks.add(LayoutPicture(bytes.toByteArray(),w,h,share,box.getDouble(1).toFloat(),
                    column = column(box.getDouble(0)), besideQuestion = !columns && beside))
            } finally {
                if (crop !== image) crop.recycle()
            }
        }
    } finally {
        image.recycle()
    }
    return blocks.sortedWith(compareBy({ it.column }, { it.top }))
}
