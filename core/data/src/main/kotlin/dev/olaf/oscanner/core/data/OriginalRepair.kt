package dev.olaf.oscanner.core.data

import android.content.Context
import android.graphics.Bitmap
import dev.olaf.oscanner.core.data.db.PageEntity
import dev.olaf.oscanner.core.imaging.*
import dev.olaf.oscanner.core.model.*
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import java.io.File

/** One UVDoc call per original spread. Only the selected, safe page pixels leave this stage. */
internal class OriginalRepair(
    private val context: Context, pages: List<PageEntity>, private val dir: File,
    private val masked: Set<Long>,
) {
    private val edits = pages.associate { it.id to EditsJson.read(it.editsJson) }
    private val groups = pages.groupBy { edits.getValue(it.id).autoSpread }
    private fun protected(id: Long): Boolean {
        val e = edits.getValue(id)
        return id in masked || e.redactions.isNotEmpty() || e.cleaned || e.marks.isNotEmpty() ||
            e.texts.isNotEmpty() || e.keep.isNotEmpty()
    }

    suspend fun prepare(page: PageEntity): File {
        val dest = File(dir,"uv-${page.id}.jpg")
        if (dest.isFile) return dest
        val e = edits.getValue(page.id)
        val pair = e.autoSpread?.let { groups[it] }?.takeIf { list ->
            list.size == 2 && list.none { protected(it.id) } &&
                list.all { edits.getValue(it.id).rotation == e.rotation } &&
                list.map { edits.getValue(it.id).spineEdge }.toSet() in listOf(setOf(1,3),setOf(2,4))
        }
        val side = if (Runtime.getRuntime().maxMemory() >= 384L*1024*1024) 2400 else 1664
        val protected = protected(page.id)
        val raw = PageRenderer.loadUpright(if (protected) checkNotNull(page.renderPath) else page.originalPath,side)
        // A selected half or custom crop must never pull pixels from its neighbour.
        val input = if (!protected && pair == null && (e.quad != Quad.Full || e.rotation != 0)) {
            try { PageRenderer.straighten(raw,PageEdits(quad=e.quad,rotation=e.rotation),side) }
            finally { raw.recycle() }
        } else raw
        val fixed = try {
            modelQueue.withLock {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                UvDoc.restore(context,input)
            }
        } finally { input.recycle() }
        try {
            fun store(id: Long, image: Bitmap) {
                val tmp = File(dir,"uv-$id.tmp")
                tmp.outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG,97,it)) }
                check(tmp.renameTo(File(dir,"uv-$id.jpg")))
            }
            if (pair == null) {
                store(page.id,fixed)
            } else {
                val sorted = pair.sortedBy { edits.getValue(it.id).spineEdge }
                val a = edits.getValue(sorted[0].id)
                val b = edits.getValue(sorted[1].id)
                val across = a.spineEdge == 1
                val outline = if (across) Quad(b.quad.topLeft,b.quad.topRight,a.quad.bottomRight,a.quad.bottomLeft)
                    else Quad(a.quad.topLeft,b.quad.topRight,b.quad.bottomRight,a.quad.bottomLeft)
                val spread = outline.takeIf { QuadGeometry.isConvex(it) } ?: Quad.Full
                val halves = BookPages.checked(spread,BookSplitter.split(fixed,spread),fixed.width,fixed.height)
                val ordered = if (across) sorted.reversed() else sorted
                for ((p,q) in ordered.zip(listOf(halves.first,halves.second))) {
                    val half = PageRenderer.straighten(fixed,PageEdits(quad=q,rotation=e.rotation),side)
                    try { store(p.id,half) } finally { half.recycle() }
                }
            }
        } finally { fixed.recycle() }
        return dest
    }
}
