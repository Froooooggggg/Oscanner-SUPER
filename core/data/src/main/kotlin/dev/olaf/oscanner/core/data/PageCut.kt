package dev.olaf.oscanner.core.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.olaf.oscanner.core.data.db.PageEntity
import dev.olaf.oscanner.core.imaging.PageRenderer
import java.io.File
import java.util.UUID

/** Normalized coordinates on one immutable rendered revision, never the unredacted original. */
data class PageCut(
    val pageId: Long, val render: String,
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val turn: Int = 0,
    val number: Int? = null,
    val continuation: Boolean = false,
    val parentPage: Long = pageId,
) {
    init {
        require(left >= 0 && top >= 0 && right <= 1 && bottom <= 1 && left < right && top < bottom)
    }

    fun linked(other: PageCut) = parentPage == other.parentPage && (pageId != other.pageId || render == other.render) &&
        number != null && number == other.number && continuation != other.continuation

    internal companion object {
        fun extract(page: PageEntity, cuts: List<PageCut>, dir: File): List<CapturedImage> {
            val path = checkNotNull(page.renderPath)
            check(cuts.all { it.render == path || it.continuation && it.parentPage == page.id && it.pageId != page.id })
            val image = checkNotNull(BitmapFactory.decodeFile(path))
            try {
                fun order(c: PageCut) = dev.olaf.oscanner.core.pdf.PdfWord("", c.left, c.top, c.right, c.bottom).turned(c.turn)
                fun crop(cut: PageCut, image: Bitmap): Bitmap {
                    val x = (cut.left * image.width).toInt().coerceAtMost(image.width - 1)
                    val y = (cut.top * image.height).toInt().coerceAtMost(image.height - 1)
                    val w = ((cut.right * image.width).toInt() - x).coerceAtLeast(1)
                    val h = ((cut.bottom * image.height).toInt() - y).coerceAtLeast(1)
                    val part = Bitmap.createBitmap(image, x, y, w, h)
                    val upright = OcrOrientation.rotate(part, cut.turn)
                    if (part !== image && part !== upright) part.recycle()
                    return upright
                }
                val heads = cuts.filterNot { tail -> tail.continuation && cuts.any(tail::linked) }
                return heads.sortedWith(compareBy<PageCut> { it.number != null && order(it).left > .30f }
                    .thenBy { order(it).top }.thenBy { order(it).left }).map { cut ->
                    val first = crop(cut,image)
                    val file = File(dir, "${UUID.randomUUID()}.jpg")
                    try {
                        val tail = cuts.firstOrNull { it.continuation && cut.linked(it) }
                        if (tail == null) PageRenderer.saveJpeg(first, file, 95)
                        else {
                            val second = if (tail.pageId == page.id) crop(tail,image) else {
                                val other = checkNotNull(BitmapFactory.decodeFile(tail.render))
                                val piece = crop(tail,other)
                                if (piece !== other && !other.isRecycled) other.recycle()
                                piece
                            }
                            try {
                                val gap = maxOf(4, first.width / 72)
                                val joined = Bitmap.createBitmap(maxOf(first.width, second.width),
                                    first.height + gap + second.height, Bitmap.Config.ARGB_8888)
                                try {
                                    android.graphics.Canvas(joined).apply {
                                        drawColor(android.graphics.Color.WHITE)
                                        drawBitmap(first, 0f, 0f, null)
                                        drawBitmap(second, 0f, (first.height + gap).toFloat(), null)
                                    }
                                    PageRenderer.saveJpeg(joined, file, 95)
                                } finally { joined.recycle() }
                            } finally { if (second !== image) second.recycle() }
                        }
                    } finally { if (first !== image) first.recycle() }
                    CapturedImage(file, null, flat = true)
                }
            } finally {
                image.recycle()
            }
        }
    }
}
