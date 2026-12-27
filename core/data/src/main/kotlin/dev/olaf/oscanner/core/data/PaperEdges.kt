package dev.olaf.oscanner.core.data

import android.graphics.Bitmap
import dev.olaf.oscanner.core.imaging.QuadGeometry
import dev.olaf.oscanner.core.model.Corner
import dev.olaf.oscanner.core.model.Quad
import kotlin.math.abs

/** Find the physical sheet on a darker or more saturated surface, before any enhancement. */
internal object PaperEdges {
    private data class Line(val k: Float, val b: Float) {
        fun at(t: Float) = k*t+b
    }

    fun find(image: Bitmap): Quad? {
        val w = image.width
        val h = image.height
        if (minOf(w,h) < 100) return null
        val row = IntArray(w)
        val paper = BooleanArray(w*h)
        for (y in 0 until h) {
            image.getPixels(row,0,w,0,y,w,1)
            for (x in row.indices) {
                val c = row[x]
                val r = c shr 16 and 255
                val g = c shr 8 and 255
                val b = c and 255
                val low = minOf(r,g,b)
                paper[y*w+x] = low >= 115 && maxOf(r,g,b)-low <= 65
            }
        }
        fun edge(vertical: Boolean, reverse: Boolean): Line? {
            val n = if (vertical) w else h
            val step = if (vertical) 1 else w
            val samples = (10..90 step 2).mapNotNull { percent ->
                val t = percent/100f
                val offset = if (vertical) (h*t).toInt()*w else (w*t).toInt()
                val run = maxOf(5,n/60)
                fun white(i: Int) = paper[offset + (if (reverse) n-1-i else i)*step]
                var count = 0
                for (i in 0 until n/2) {
                    if (white(i)) count++
                    if (i >= run && white(i-run)) count--
                    if (count >= run*.78f) {
                        val d = (i-run+1).coerceAtLeast(0).toFloat()/n
                        return@mapNotNull t to if (reverse) 1f-d else d
                    }
                }
                null
            }
            if (samples.size < 13) return null
            val slopes = samples.flatMap { a -> samples.mapNotNull { b ->
                if (b.first-a.first < .16f) null else (b.second-a.second)/(b.first-a.first)
            } }.sorted()
            val k = slopes.getOrNull(slopes.size/2) ?: return null
            val intercepts = samples.map { it.second-k*it.first }.sorted()
            val b = intercepts[intercepts.size/2]
            if (abs(k) > .32f || intercepts.count { abs(it-b) < .022f } < samples.size*.68f) return null
            return Line(k,b + if (reverse) .006f else -.006f)
        }
        val l = edge(true,false) ?: return null
        val r = edge(true,true) ?: return null
        val t = edge(false,false) ?: return null
        val b = edge(false,true) ?: return null
        fun corner(x: Line,y: Line): Corner {
            val u = (x.b+x.k*y.b)/(1-x.k*y.k)
            return Corner(u.coerceIn(0f,1f),y.at(u).coerceIn(0f,1f))
        }
        val q = Quad(corner(l,t),corner(r,t),corner(r,b),corner(l,b))
        val area = QuadGeometry.area(q.corners)
        if (!QuadGeometry.isConvex(q) || area !in .24.. .975) return null
        var outside = 0
        var dark = 0
        var inside = 0
        var bright = 0
        for (i in 1..49) for (j in 1..49) {
            val x = i/50f
            val y = j/50f
            val white = paper[(y*h).toInt()*w + (x*w).toInt()]
            if (x < l.at(y) || x > r.at(y) || y < t.at(x) || y > b.at(x)) {
                outside++
                if (!white) dark++
            } else {
                inside++
                if (white) bright++
            }
        }
        return q.takeIf { outside > 50 && dark > outside*.78 && bright > inside*.61 }
    }
}
