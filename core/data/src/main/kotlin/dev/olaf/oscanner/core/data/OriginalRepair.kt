package dev.olaf.oscanner.core.data

import android.content.Context
import android.graphics.Bitmap
import dev.olaf.oscanner.core.data.db.PageEntity
import dev.olaf.oscanner.core.imaging.*
import dev.olaf.oscanner.core.model.*
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import java.io.File

internal enum class RepairOutcome { SPREAD, WARPED, UNCHANGED }

/** Crop in original coordinates before any nonlinear warp. Only the selected, safe page pixels leave this stage. */
internal class OriginalRepair(
    private val context: Context, pages: List<PageEntity>, private val dir: File,
    private val masked: Set<Long>, private val force: Boolean, private val repair: Boolean,
) {
    private val edits = pages.associate { it.id to EditsJson.read(it.editsJson) }
    private fun protected(id: Long): Boolean {
        val e = edits.getValue(id)
        return id in masked || e.redactions.isNotEmpty() || e.cleaned || e.marks.isNotEmpty() ||
            e.texts.isNotEmpty() || e.keep.isNotEmpty()
    }

    private fun spread(raw: Bitmap, e: PageEdits): Bitmap? {
        val key = e.autoSpread ?: return null
        val pair = edits.filterValues { it.autoSpread == key }
        if (!repair || pair.size != 2 || pair.keys.any { protected(it) } ||
            pair.values.any { it.rotation != e.rotation }) return null
        val turns = ((e.rotation%360)+360)%360
        val sides = pair.values.associateBy { (it.spineEdge-1+turns/90)%4+1 }
        val a = sides[2] ?: return null
        val b = sides[4] ?: return null
        val l = QuadGeometry.rotate(a.quad,turns)
        val r = QuadGeometry.rotate(b.quad,turns)
        val guess = (l.topRight.x+l.bottomRight.x+r.topLeft.x+r.bottomLeft.x)/4
        val upright = if (turns==0) raw else Bitmap.createBitmap(raw,0,0,raw.width,raw.height,
            android.graphics.Matrix().apply { postRotate(turns.toFloat()) },true)
        return try { UvDoc.bookPage(upright,guess,e==a) }
        finally { if (upright !== raw) upright.recycle() }
    }

    private fun status(id: Long) = File(dir,"uv-$id.status")

    fun outcome(id: Long) = RepairOutcome.valueOf(status(id).readText())

    private fun publish(id: Long, outcome: RepairOutcome) {
        File(dir,"uv-$id.status.tmp").apply {
            writeText(outcome.name)
            check(renameTo(status(id)))
        }
    }

    suspend fun prepare(page: PageEntity): File {
        val dest = File(dir,"uv-${page.id}.jpg")
        val report = File(dir,"uv-${page.id}.txt")
        if (dest.isFile && report.isFile && status(page.id).isFile) return dest
        status(page.id).delete()
        val e = edits.getValue(page.id)
        val side = if (Runtime.getRuntime().maxMemory() >= 384L*1024*1024) 3200 else 2200
        val protected = protected(page.id)
        val raw = PageRenderer.loadUpright(if (protected) checkNotNull(page.renderPath) else page.originalPath,side)
        val book = if (protected) null else spread(raw,e)
        if (book != null) {
            raw.recycle()
            try {
                val tmp = File(dir,"uv-${page.id}.tmp")
                tmp.outputStream().use { check(book.compress(Bitmap.CompressFormat.JPEG,97,it)) }
                check(tmp.renameTo(dest))
                report.writeText("已应用 · 双页轮廓展平")
                publish(page.id, RepairOutcome.SPREAD)
            } finally { book.recycle() }
            return dest
        }
        // A selected half or custom crop must never pull pixels from its neighbour.
        val input = if (!protected && (e.quad != Quad.Full || e.rotation != 0)) {
            try { PageRenderer.straighten(raw,PageEdits(quad=e.quad,rotation=e.rotation),side) }
            finally { raw.recycle() }
        } else raw
        val fixed = try {
            modelQueue.withLock {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                UvDoc.restore(context,input, protected || e.quad != Quad.Full,force)
            }
        } finally { input.recycle() }
        try {
            val tmp = File(dir,"uv-${page.id}.tmp")
            tmp.outputStream().use { check(fixed.bitmap.compress(Bitmap.CompressFormat.JPEG,97,it)) }
            check(tmp.renameTo(dest))
            val action = if (fixed.applied) "已应用" else "保留原页"
            report.writeText("$action · ${fixed.reason} · 推理 ${fixed.millis} 毫秒")
            publish(page.id, if (fixed.applied) RepairOutcome.WARPED else RepairOutcome.UNCHANGED)
        } finally { fixed.bitmap.recycle() }
        return dest
    }
}
