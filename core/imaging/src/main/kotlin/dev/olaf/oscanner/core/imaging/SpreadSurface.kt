package dev.olaf.oscanner.core.imaging

import kotlin.math.*

/** Follow a bright spread against a dark background, in upright preview coordinates. */
object SpreadSurface {
    data class Surface(val grid: FloatArray, val width: Float, val height: Float)
    private data class Edge(val x: Int,val dx: Int) {
        fun at(t: Float) = x+dx*t
    }

    // A frame qualifies only if both halves can be reconstructed from its shared spine.
    fun pair(gray: IntArray, w: Int, h: Int, guess: Float): Pair<Surface, Surface>? {
        val left = find(gray, w, h, guess, true) ?: return null
        val right = find(gray, w, h, guess, false) ?: return null
        if (min(left.width, right.width) < max(left.width, right.width) * .70f) return null
        return left to right
    }

    fun find(gray: IntArray,w: Int,h: Int,guess: Float,left: Boolean): Surface? {
        if (h < 220 || w < h || guess !in .2f.. .8f) return null
        fun pixel(x: Int,y: Int) = gray[y*w+x.coerceIn(0,w-1)]
        val raw = IntArray(w) { x ->
            (0 until h/4).firstOrNull { y -> pixel(x,y)>96 && pixel(x,y+1)>86 } ?: h/4
        }
        val top = IntArray(w) { x -> (x-3..x+3).map { raw[it.coerceIn(0,w-1)] }.sorted()[3] }
        val mid = (guess*w).roundToInt()
        val peak = (mid-h/10..mid+h/10).filter { it in 0 until w }.maxBy { top[it] }
        if (top[peak] !in h/22..h/5) return null
        fun side(sign: Int): Int? {
            val range = (h/4..h*9/10).map { peak+sign*it }.takeWhile { it in 0 until w }
            val low = range.minOfOrNull { top[it] } ?: return null
            if (top[peak]-low < h/23) return null
            val start = range.indexOfFirst { top[it] <= low+h/80 }
            val end = range.drop(start).firstOrNull { top[it]>low+h/40 } ?: return null
            if (abs(end-peak)<h*0.4) return null
            return end-sign*h/40
        }
        val l = side(-1) ?: return null
        val r = side(1) ?: return null
        if (abs((peak-l)-(r-peak))>h/5) return null
        // Score long, nearly vertical edges. A bounded vote keeps isolated artwork from dominating.
        fun line(center: Int,sign: Int): Edge? {
            var best = 24f
            var result: Edge? = null
            for (x in center-h/28..center+h/28) for (d in -h/7..h/7) {
                if (sign*d < -h/18) continue
                var score = 0
                for (k in 0 until 96) {
                    val y = h*(20+k)/128
                    val p = x+(d*y.toFloat()/h).roundToInt()
                    val a = abs(pixel(p-1,y)-pixel(p+1,y))
                    val b = abs(pixel(p-2,y)-pixel(p+2,y))
                    score += min(60,max(a,b))
                }
                val value = score/96f - abs(x-center)*140f/h
                if (value>best) { best=value; result=Edge(x,d) }
            }
            return result
        }
        val spine = line(peak,0) ?: return null
        if (abs(spine.at(.14f)-peak)>h/35f) return null
        val outer = if (left) line(l,-1) else line(r,1)
        outer ?: return null
        val direction = if (left) -1 else 1
        val width = abs(outer.at(.5f)-spine.at(.5f))
        if (width/h !in .40f.. .88f) return null
        val grid = FloatArray(2790)
        val depths = FloatArray(31)
        val floors = FloatArray(31)
        for (i in 0..30) {
            val u = i/30f
            val x = (spine.at(.08f)*(1-u)+outer.at(.08f)*u).roundToInt()
            val inner = u.coerceIn(.03f,.97f)
            val base = (spine.at(1f)*(1-inner)+outer.at(1f)*inner).roundToInt()
            if (x !in 0 until w || base !in 0 until w) return null
            depths[i] = min(top[x],top[peak])+1f
            floors[i] = ((h-1 downTo h*4/5).firstOrNull { pixel(base,it)>100 } ?: return null).toFloat()
        }
        if ((1..30).any { abs(depths[it]-depths[it-1])>h*.05f }) return null
        for (i in 0..30) {
            val u = i/30f
            val roof = (depths[max(0,i-1)]+2*depths[i]+depths[min(30,i+1)])/4
            val floor = (i-3..i+3).map { floors[it.coerceIn(0,30)] }.sorted()[3]
            for (j in 0..44) {
                val t = j/44f
                // At mid-page the printed rows bend less than the free top edge.
                val bend = (roof-depths[30]).coerceAtLeast(0f)
                val y = roof*(1-t)+floor*t-bend*t*(1-t)*1.10f
                val x = (spine.at(y/h)+direction*h*.005f)*(1-u)+(outer.at(y/h)+direction*h*.008f)*u
                val index = j*31+if (left) 30-i else i
                grid[index] = x/(w-1)
                grid[index+1395] = y/(h-1)
            }
        }
        return Surface(grid,width/w,(floors.average()-depths.average()).toFloat()/h)
    }
}
