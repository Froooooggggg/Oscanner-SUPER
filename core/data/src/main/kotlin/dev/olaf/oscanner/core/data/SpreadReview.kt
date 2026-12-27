package dev.olaf.oscanner.core.data

import dev.olaf.oscanner.core.data.db.PageEntity
import dev.olaf.oscanner.core.imaging.BookPages
import dev.olaf.oscanner.core.imaging.PageRenderer
import dev.olaf.oscanner.core.imaging.QuadGeometry
import dev.olaf.oscanner.core.imaging.SpineMargin
import dev.olaf.oscanner.core.model.PageEdits
import dev.olaf.oscanner.core.model.Quad

/** Recheck only known automatic pairs. Never expand a masked or manually edited page. */
internal object SpreadReview {
    fun corrections(pages: List<PageEntity>): Map<Long,PageEdits> {
        val output = mutableMapOf<Long,PageEdits>()
        val pairs = pages.mapNotNull { p ->
            val edits = EditsJson.read(p.editsJson)
            edits.autoSpread?.let { Triple(it,p,edits) }
        }.groupBy { it.first }
        for (pair in pairs.values) {
            if (pair.size != 2 || pair.any { (_,_,e) ->
                e.redactions.isNotEmpty() || e.marks.isNotEmpty() || e.texts.isNotEmpty() ||
                    e.erase.isNotEmpty() || e.keep.isNotEmpty() || e.removePenInk || e.aspect != null
            }) continue
            val (first,second) = pair.sortedBy { it.third.spineEdge }
            val a = first.third.quad
            val b = second.third.quad
            val across = first.third.spineEdge == 1 && second.third.spineEdge == 3
            if (!across && !(first.third.spineEdge == 2 && second.third.spineEdge == 4)) continue
            val spread = if (across) Quad(b.topLeft,b.topRight,a.bottomRight,a.bottomLeft)
                else Quad(a.topLeft,b.topRight,b.bottomRight,a.bottomLeft)
            if (!QuadGeometry.isConvex(spread)) continue
            val image = PageRenderer.loadUpright(first.second.originalPath,800)
            try {
                val halves = if (across) b to a else a to b
                val (w,h) = QuadGeometry.warpSize(spread,image.width,image.height)
                if ((h>w) != across) continue
                val checked = BookPages.checked(spread,halves,image.width,image.height)
                if (checked == halves) continue
                val ordered = if (across) listOf(second,first) else listOf(first,second)
                for ((i,item) in ordered.withIndex()) {
                    val q = if (i==0) checked.first else checked.second
                    val other = if (i==0) checked.second else checked.first
                    val padded = SpineMargin.include(q,other).first
                    output[item.second.id] = item.third.copy(quad=padded,curve=null)
                }
            } finally { image.recycle() }
        }
        return output
    }
}
