package dev.olaf.oscanner.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import dev.olaf.oscanner.core.ocr.OcrResult
import dev.olaf.oscanner.core.ocr.PaddleReader
import dev.olaf.oscanner.core.ocr.PageReader
import dev.olaf.oscanner.core.pdf.PdfWord

/** Rotate the recognition input, then return boxes to the displayed page coordinate system. */
internal object OcrOrientation {
    fun read(context: Context, reader: PageReader, image: Bitmap, report: (Float) -> Unit): OcrResult {
        if (reader is dev.olaf.oscanner.core.ocr.PcReader) {
            val result = reader.read(image, report)
            return result.copy(words = result.words.map { word ->
                val box = PdfWord(word.text, word.left, word.top, word.right, word.bottom).turned(360 - result.turn)
                word.copy(left = box.left, top = box.top, right = box.right, bottom = box.bottom)
            })
        }
        val turn = runCatching {
            if (reader is PaddleReader) reader.upright(image)
            else PaddleReader(context).use { it.upright(image) }
        }.getOrNull() ?: 0
        report(0.08f)
        val flat = rotate(image, turn)
        try {
            val result = reader.read(flat) { report(0.08f + 0.92f * it) }
            if (turn == 0) return result
            return result.copy(turn = turn, rowOrdered = true, words = result.words.map { w ->
                val box = PdfWord(w.text, w.left, w.top, w.right, w.bottom).turned(360 - turn)
                w.copy(left = box.left, top = box.top, right = box.right, bottom = box.bottom)
            })
        } finally {
            if (flat !== image) flat.recycle()
        }
    }

    fun rotate(image: Bitmap, turn: Int): Bitmap = if (turn == 0) image else
        Bitmap.createBitmap(image, 0, 0, image.width, image.height, Matrix().apply { setRotate(turn.toFloat()) }, true)
}

internal fun PdfWord.turned(degrees: Int): PdfWord = when (degrees % 360) {
    90 -> PdfWord(text, 1 - bottom, left, 1 - top, right)
    180 -> PdfWord(text, 1 - right, 1 - bottom, 1 - left, 1 - top)
    270 -> PdfWord(text, top, 1 - right, bottom, 1 - left)
    else -> this
}
