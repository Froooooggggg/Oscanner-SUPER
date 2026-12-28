package dev.olaf.oscanner.core.imaging

import dev.olaf.oscanner.core.model.Corner
import dev.olaf.oscanner.core.model.Quad

/** A reversible rectangle in the flattened image. Never warp its text a second time. */
object RepairCrop {
    fun detect(pixels: IntArray, w: Int, h: Int): Quad {
        if (minOf(w,h) < 160) return Quad.Full
        val histogram = IntArray(256)
        fun gray(c: Int) = ((c shr 16 and 255) + 2*(c shr 8 and 255) + (c and 255))/4
        pixels.forEach { histogram[gray(it)]++ }
        var count = 0
        val paper = histogram.indices.first { count += histogram[it]; count >= pixels.size*0.80 }
        if (paper < 120) return Quad.Full
        val columns = IntArray(w)
        val rows = IntArray(h)
        for (y in 0 until h) for (x in 0 until w) {
            if (gray(pixels[y*w+x]) < paper*0.74) {
                if (y in h/20 until h-h/20) columns[x]++
                if (x in w/14 until w-w/14) rows[y]++
            }
        }
        fun edge(profile: IntArray, span: Int, reverse: Boolean, side: Boolean): Float {
            val n = profile.size
            fun ink(i: Int) = profile[if (reverse) n-1-i else i]
            val gap = if (side) n/40 else n/85
            val limit = if (side) n*7/100 else n*3/100
            // Top and bottom need background touching the edge, to protect running headers.
            if (!side && (0..n/150).none { ink(it) > span/14 }) return 0f
            // Detached page numbers, frames or marginal notes are not proof of a neighbouring page.
            if (side && (0..n/150).none { ink(it) > span/10 }) return 0f
            var occupied = 0
            var quiet = 0
            for (i in 0 until limit+gap) {
                val dark = ink(i)
                if (dark > span/100) occupied++
                quiet = if (dark <= span/400) quiet+1 else 0
                if (quiet >= gap && occupied >= maxOf(2,n/130)) {
                    if ((i+1 until n/4).count { ink(it) > span/40 } < n/40) return 0f
                    return (i+1-gap/2).toFloat()/n
                }
            }
            return 0f
        }
        val l = edge(columns,h,false,true)
        val r = 1f-edge(columns,h,true,true)
        val t = edge(rows,w,false,false)
        val b = 1f-edge(rows,w,true,false)
        return Quad(Corner(l,t),Corner(r,t),Corner(r,b),Corner(l,b))
    }
}
