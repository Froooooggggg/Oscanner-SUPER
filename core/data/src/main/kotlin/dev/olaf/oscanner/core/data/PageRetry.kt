package dev.olaf.oscanner.core.data

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import dev.olaf.oscanner.core.ocr.PaddleReader
import dev.olaf.oscanner.core.ocr.VisionReader
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.math.abs

/** Pick a gutter near the middle. Prefer a vertical split only for a clear column gap. */
private fun halves(page: Bitmap): List<android.graphics.Rect> {
    val w = page.width
    val h = page.height
    fun best(vertical: Boolean): Pair<Int, Double> {
        val length = if (vertical) w else h
        val span = if (vertical) h else w
        return (length*4/10..length*6/10).map { cut ->
            var dark = 0
            for (i in 0 until span step 3) for (j in -1..1) {
                val pixel = if (vertical) page.getPixel(cut+j,i) else page.getPixel(i,cut+j)
                if ((pixel shr 8 and 255) < 160) dark++
            }
            cut to (dark.toDouble()/span + .02*abs(cut.toDouble()/length-.5))
        }.minBy { it.second }
    }
    val (x, ink) = best(true)
    val (y, line) = best(false)
    return if (ink < .012 && ink <= line+.002) listOf(
        android.graphics.Rect(0,0,x,h), android.graphics.Rect(x,0,w,h))
    else listOf(android.graphics.Rect(0,0,w,y), android.graphics.Rect(0,y,w,h))
}

/** null means the caller should read the two regions in order. */
internal inline fun wholePageFirst(direct: Boolean, shortest: Int, read: () -> String?): String? {
    if (direct && shortest >= 8) return null
    val result = read()
    require(result != null || shortest >= 8)
    return result
}

internal fun VisionReader.readRebuild(context: Context, page: Bitmap, job: Job, detail: (String) -> Unit, directRegions: Boolean): String {
    fun attempt(image: Bitmap): String? {
        job.ensureActive()
        return try { read(image).text } catch (e: IllegalStateException) {
            if (e.message != "Incomplete page: output limit reached" &&
                e.message != "Incomplete page: repeated output") throw e
            null
        }
    }
    wholePageFirst(directRegions, minOf(page.width, page.height)) { attempt(page) }?.let { return it }
    detail(if (directRegions) "direct_regions skip_full_page" else "retry_regions")
    val parts = mutableListOf<String>()
    for ((index, r) in halves(page).withIndex()) {
        detail("region=${index + 1}/2 axis=" + if (r.width() == page.width) "horizontal" else "vertical")
        job.ensureActive()
        val crop = Bitmap.createBitmap(page,r.left,r.top,r.width(),r.height())
        try {
            val text = attempt(crop) ?: PaddleReader(context,bilingual=true).use { reader ->
                detail("fallback_pp_ocr")
                Log.w("ScannerRebuild","Region incomplete, using PP-OCR")
                reader.read(crop) { job.ensureActive() }.text.also { check(it.isNotBlank()) }
            }
            parts.add(text)
        } finally { crop.recycle() }
    }
    return parts.joinToString("\n")
}
