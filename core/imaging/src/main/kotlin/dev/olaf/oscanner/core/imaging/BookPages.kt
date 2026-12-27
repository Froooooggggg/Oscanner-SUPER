package dev.olaf.oscanner.core.imaging

import dev.olaf.oscanner.core.model.Quad

/** The pages of an open book, as they're read. */
object BookPages {
    /** Judge paired leaves in rectified physical coordinates, before adding binding overlap. */
    fun checked(spread: Quad, halves: Pair<Quad,Quad>, width: Int, height: Int): Pair<Quad,Quad> {
        val (w,h) = QuadGeometry.warpSize(spread,width,height)
        val across = h > w
        val middle = dev.olaf.oscanner.core.model.BookSeam(across).split(spread)
        if (!QuadGeometry.isConvex(halves.first) || !QuadGeometry.isConvex(halves.second)) return middle
        fun ratio(q: Quad): Double {
            val (x,y) = QuadGeometry.warpSize(q,width,height)
            return if (across) y.toDouble()/x.coerceAtLeast(1) else x.toDouble()/y.coerceAtLeast(1)
        }
        val a = ratio(halves.first)
        val b = ratio(halves.second)
        val ends = if (across) listOf(halves.first.bottomLeft, halves.first.bottomRight)
                   else listOf(halves.first.topRight, halves.first.bottomRight)
        val offsets = ends.map {
            val p = QuadGeometry.sourceToPage(spread,0,it)
            if (across) p.y else p.x
        }
        if (maxOf(a,b) > 1.25*minOf(a,b) || offsets.any { it !in .41f.. .59f } ||
            kotlin.math.abs(offsets.first()-offsets.last()) > .09f) return middle
        return halves
    }


    /**
     * The two halves of a split spread, the page on the left first once the photo is turned
     * [turn] degrees clockwise to read upright: a book photographed turned has its pages one
     * above the other, and which of them is read first depends on which way it was turned.
     */
    fun inReadingOrder(halves: Pair<Quad, Quad>, turn: Int): Pair<Quad, Quad> {
        // How far across each half's middle is, left to right, once turned.
        fun across(q: Quad): Double {
            val x = q.corners.sumOf { it.x.toDouble() } / 4
            val y = q.corners.sumOf { it.y.toDouble() } / 4
            return when (((turn % 360) + 360) % 360) {
                90 -> 1 - y
                180 -> 1 - x
                270 -> y
                else -> x
            }
        }
        return if (across(halves.second) < across(halves.first)) halves.second to halves.first else halves
    }
}
