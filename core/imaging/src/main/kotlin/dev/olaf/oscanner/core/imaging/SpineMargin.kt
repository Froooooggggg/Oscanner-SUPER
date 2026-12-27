package dev.olaf.oscanner.core.imaging

import dev.olaf.oscanner.core.model.Corner
import dev.olaf.oscanner.core.model.PageEdits
import dev.olaf.oscanner.core.model.Quad
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/** Edge numbers follow the original quad in clockwise order, before display rotation. */
object SpineMargin {
    fun include(half: Quad, other: Quad): Pair<Quad, Int> {
        val shared = half.corners.indices.filter { half.corners[it] in other.corners }
        val edge = shared.firstOrNull { (it+1)%4 in shared } ?: return half to 0
        val corners = half.corners.mapIndexed { i, c ->
            if (i !in shared) c else {
                val away = other.corners.filterNot { it in half.corners }.minByOrNull {
                    kotlin.math.hypot(it.x-c.x,it.y-c.y)
                } ?: return half to 0
                Corner(c.x + .026f*(away.x-c.x), c.y + .026f*(away.y-c.y))
            }
        }
        val expanded = Quad.of(corners)
        return if (QuadGeometry.isConvex(expanded)) expanded to (edge+1) else half to 0
    }

    private const val BAND = .30f
    private fun edge(e: PageEdits): Int {
        if (!e.flatten) return 0
        return e.spineEdge
    }

    private fun sample(d: Float): Float {
        if (d !in 0f..BAND) return d
        val t = 1f-d/BAND
        return d*(1f-.45f*t*t)
    }

    private fun translate(d: Float, inverse: Boolean): Float {
        if (!inverse || d !in 0f..BAND) return sample(d)
        var lo = 0f
        var hi = BAND
        repeat(18) {
            val mid = (lo+hi)/2
            if (sample(mid) < d) lo = mid else hi = mid
        }
        return (lo+hi)/2
    }

    internal fun map(e: PageEdits, p: Corner, inverse: Boolean): Corner = when (edge(e)) {
        1 -> Corner(p.x,translate(p.y,inverse))
        2 -> Corner(1f-translate(1f-p.x,inverse),p.y)
        3 -> Corner(p.x,1f-translate(1f-p.y,inverse))
        4 -> Corner(translate(p.x,inverse),p.y)
        else -> p
    }

    internal fun apply(page: Mat, edits: PageEdits) {
        val side = edge(edits)
        if (side !in 1..4) return
        val horizontal = side == 2 || side == 4
        val reverse = side == 2 || side == 3
        val size = if (horizontal) page.cols() else page.rows()
        val band = kotlin.math.ceil(size*BAND).toInt()
        val start = if (reverse) size-band else 0
        val roi = if (horizontal) page.colRange(start,start+band) else page.rowRange(start,start+band)
        val mx = Mat(roi.rows(),roi.cols(),CvType.CV_32FC1)
        val my = Mat(roi.rows(),roi.cols(),CvType.CV_32FC1)
        val dst = Mat()
        try {
            val coords = FloatArray(band) { i ->
                val d = if (reverse) band-1-i else i
                val v = sample((d+.5f)/size)*size-.5f
                if (reverse) band-1-v else v
            }
            val x = FloatArray(roi.cols()) { if (horizontal) coords[it] else it.toFloat() }
            val y = FloatArray(roi.cols())
            for (j in 0 until roi.rows()) {
                y.fill(if (horizontal) j.toFloat() else coords[j])
                mx.put(j,0,x)
                my.put(j,0,y)
            }
            Imgproc.remap(roi,dst,mx,my,Imgproc.INTER_CUBIC,Core.BORDER_REPLICATE)
            dst.copyTo(roi)
        } finally {
            roi.release()
            mx.release()
            my.release()
            dst.release()
        }
    }
}
