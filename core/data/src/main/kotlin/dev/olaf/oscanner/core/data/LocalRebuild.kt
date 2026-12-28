package dev.olaf.oscanner.core.data

import android.content.Context
import android.graphics.*
import dev.olaf.oscanner.core.ocr.PageVisuals
import android.util.Base64
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.File
import org.json.JSONObject

internal data class Illustration(val jpeg: String, val table: Boolean, val fraction: Float, val chars: Float?,
    val originalWidth: Float, val originalHeight: Float, val aspect: Float, val rightSide: Boolean = false,
) {
    private val sourceWidth = (originalWidth * 704).toInt().coerceIn(1, 704)
    val displayWidth = if (table) minOf(sourceWidth, chars?.times(16f)?.toInt() ?: 478)
        else sourceWidth
    val beside = if (table) displayWidth <= 202 && displayWidth/aspect <= 240
        else originalWidth < .52f && originalWidth*originalHeight < .105f &&
            !(aspect > 2.25f && originalWidth > .36f)
}

private fun hasInk(bitmap: Bitmap): Boolean {
    val row = IntArray(bitmap.width)
    var ink = 0
    for (y in 0 until bitmap.height step 3) {
        bitmap.getPixels(row,0,row.size,0,y,row.size,1)
        for (pixel in row) {
            if (Color.green(pixel) < 155 && ++ink > 80) return true
        }
    }
    return false
}

private fun extract(context: Context, image: Bitmap, target: File, split: (Float) -> Unit): List<Illustration> {
    val regions = PageVisuals.detect(context,image,split)
    val pictures = regions.map { region ->
        val r = region.rect
        val crop = Bitmap.createBitmap(image,r.left,r.top,r.width(),r.height())
        val bytes = ByteArrayOutputStream()
        val chars = if (region.table) tableWidthInChars(crop) else null
        try { check(crop.compress(Bitmap.CompressFormat.JPEG,96,bytes)) }
        finally { if (crop !== image) crop.recycle() }
        Illustration(Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP),region.table,region.fraction,chars,
            r.width().toFloat()/image.width, r.height().toFloat()/image.height, r.width().toFloat()/r.height(), r.centerX() > image.width/2)
    }
    val clean = if (regions.isEmpty()) image else image.copy(Bitmap.Config.ARGB_8888,true)
    try {
        if (regions.isNotEmpty()) {
            val canvas = Canvas(clean)
            val white = Paint().apply { color = Color.WHITE }
            regions.forEach { canvas.drawRect(it.rect,white) }
        }
        // Pure figure/table pages need no generative pass over an empty white sheet.
        val onlyVisuals = regions.isNotEmpty() && !hasInk(clean)
        if (!onlyVisuals) target.outputStream().use { check(clean.compress(Bitmap.CompressFormat.JPEG,97,it)) }
    } finally { if (clean !== image) clean.recycle() }
    android.util.Log.i("ScannerRebuild","layout visuals=${pictures.size} tables=${pictures.count { it.table }}")
    return pictures
}

// Transfer one masked page through private storage, keeping Binder messages small.
internal suspend fun localRebuild(context: Context, image: Bitmap, output: ByteArrayOutputStream, profile: String?, trace: OcrTrace, directRegions: Boolean): JSONObject {
    trace.event("extract_layout")
    val input = File.createTempFile("masked-vl-", ".jpg", context.cacheDir)
    val pictures: List<Illustration>
    var split: Float? = null
    val text = try {
        pictures = extract(context,image,input) { split = it }
        image.recycle()
        if (input.length() == 0L) return localLayout(context, "", output, pictures, split)
        trace.event("layout_ready figures=${pictures.size} split=${split != null}")
        runVision(context, 0, OcrEngine.Vision, null, SystemClock.elapsedRealtime(), trace,
            { stage, tokens, cpu -> trace.sample(stage, cpu, tokens) }, input.name, profile, directRegions)
    } finally { input.delete() }
    val lines = mutableListOf<String>()
    for (line in text.lines()) {
        val key = line.filterNot { it.isWhitespace() }
        if (pictures.any { it.table } && key.matches(Regex("选项[ⅠⅡIABCD陈述选项]+"))) continue
        if (key.length >= 5 && lines.lastOrNull()?.filterNot { it.isWhitespace() } == key) continue
        lines.add(line)
    }
    trace.event("typesetting")
    return localLayout(context, lines.joinToString("\n"), output, pictures, split).also { trace.event("page_ready") }
}
