package dev.olaf.oscanner.core.data

import android.graphics.Bitmap
import dev.olaf.oscanner.core.imaging.PageRenderer
import dev.olaf.oscanner.core.pdf.PdfWord

/** Refine album boxes in reading orientation. Use visible pixels even where OCR missed short formula lines. */
internal object ColumnTails {
    fun refine(parts: List<Questions.Part>, words: List<PdfWord>, path: String, turn: Int): List<Questions.Part> {
        val source = runCatching { PageRenderer.loadUpright(path, 1300) }.getOrNull() ?: return parts
        try {
            val image = OcrOrientation.rotate(source, turn)
            try {
                return refine(parts, words, image)
            } finally {
                if (image !== source) image.recycle()
            }
        } finally { source.recycle() }
    }

    private fun refine(parts: List<Questions.Part>, words: List<PdfWord>, image: Bitmap): List<Questions.Part> {
        val result = parts.toMutableList()
        val i = parts.indexOfLast { it.left == 0f }
        if (i < 0 || i >= parts.lastIndex) return parts
        val left = parts[i]
        val right = parts[i + 1]
        val h = image.height
        val w = image.width
        val row = IntArray(w)
        fun ink(box: Questions.Part, from: Float, until: Float): List<Int> {
            val start = ((box.left + .024f) * w).toInt()
            val end = ((box.right - .022f) * w).toInt()
            return ((from*h).toInt().coerceAtLeast(0) until (until*h).toInt().coerceAtMost(h)).filter { y ->
                image.getPixels(row, 0, w, 0, y, w, 1)
                var count = 0
                for (x in start until end) {
                    val c = row[x]
                    if (((c shr 8) and 255) < 150 && ++count >= maxOf(3, w/190)) return@filter true
                }
                false
            }
        }
        for (index in listOf(i, parts.lastIndex)) {
            val box = parts[index]
            if (box.bottom !in .68f.. .985f) continue
            val rows = ink(box, box.bottom, minOf(.986f, box.bottom + .11f))
            var last = box.bottom*h
            var count = 0
            for (y in rows) {
                if (y-last > h * (if (y > h*.95f) .016f else .026f)) break
                last = y.toFloat()
                count++
            }
            if (count >= 3) result[index] = box.copy(bottom = maxOf(box.bottom, last/h + .005f))
        }
        val top = parts.first().top
        if (right.number != left.number + 1 || result[i].bottom < .76f ||
            right.top - top !in .018f.. .32f || right.top > .43f) return result
        val lead = words.filter { (it.left + it.right)/2 > right.left && (it.top + it.bottom)/2 in top..right.top }
        if (lead.any { Regex("""^\s*\d{1,3}[.、．]""").containsMatchIn(it.text) && it.top < right.top - .012f }) return result
        val rows = ink(right, top, right.top)
        if (rows.size < 4 || right.top - rows.last().toFloat()/h > .045f) return result
        val start = maxOf(top, rows.first().toFloat()/h - .005f)
        val end = minOf(right.top + .004f, rows.last().toFloat()/h + .006f)
        result.add(i + 1, right.copy(number = left.number, top = start, bottom = end, continuation = true))
        return result
    }
}
