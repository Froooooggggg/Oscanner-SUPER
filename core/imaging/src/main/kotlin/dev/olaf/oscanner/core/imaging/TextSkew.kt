package dev.olaf.oscanner.core.imaging

import dev.olaf.oscanner.core.model.CurveLine
import dev.olaf.oscanner.core.model.PageCurve
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tan

/** A straight but tilted line has no curvature. Measure the slope that concentrates
 * ink into horizontal rows, excluding page borders and requiring agreement across bands. */
object TextSkew {
    private fun slope(degrees: Double) = tan(Math.toRadians(degrees))
    private fun line(level: Float, gradient: Float) =
        CurveLine(listOf(level - gradient / 2, gradient, 0f, 0f), 0f, 1f)

    internal fun detect(gray: Mat): PageCurve {
        val empty = PageCurve(emptyList())
        val w = gray.cols()
        val h = gray.rows()
        if (h < 300 || h > 4 * w) return empty
        val binary = Mat()
        val ink = ByteArray(w * h)
        try {
            Imgproc.adaptiveThreshold(gray, binary, 255.0, Imgproc.ADAPTIVE_THRESH_MEAN_C,
                Imgproc.THRESH_BINARY_INV, 35, 15.0)
            binary.get(0, 0, ink)
        } finally {
            binary.release()
        }
        val bands = (0..2).mapNotNull { band ->
            val top = h * (5 + band * 30) / 100
            val bottom = h * (35 + band * 30) / 100
            val points = IntArray((bottom - top) * w / 2)
            var count = 0
            for (y in top until bottom) {
                for (x in w / 16 until w - w / 16 step 2) {
                    if (ink[y * w + x].toInt() != 0) points[count++] = (y - top) * w + x
                }
            }
            if (count < 700) return@mapNotNull null
            val bins = IntArray(bottom - top + w / 2)
            val shift = IntArray(w)
            fun score(angle: Int): Double {
                bins.fill(0)
                val k = slope(angle / 10.0)
                for (x in shift.indices) shift[x] = w / 4 - ((x - w / 2) * k).roundToInt()
                for (i in 0 until count step (count / 40000).coerceAtLeast(1)) {
                    val p = points[i]
                    bins[p / w + shift[p % w]]++
                }
                return bins.sumOf { it.toDouble() * it }
            }
            val coarse = (-80..80 step 5).maxBy { score(it) }
            val best = (coarse - 4..coarse + 4).maxBy { score(it) }
            if (abs(best) >= 80 || score(best) < score(0) * 1.04) return@mapNotNull null
            band to best
        }
        if (bands.size < 2) return empty
        val median = bands.map { it.second }.sorted()[bands.size / 2]
        val consistent = bands.filter { abs(it.second - median) <= 15 && it.second * median > 0 }
        if (consistent.size < 2 || abs(median) < 3) return empty
        return PageCurve(consistent.map { (band, angle) ->
            line(0.2f + 0.3f * band, (slope(angle / 10.0) * w / h).toFloat())
        })
    }

    /** Positive adjustment moves the right end down. Keep existing curvature and width. */
    fun adjust(base: PageCurve?, degrees: Float, aspect: Float): PageCurve {
        val k = -slope(degrees.toDouble()).toFloat() * aspect
        if (base == null || base.lines.isEmpty()) return PageCurve(listOf(line(0.5f, k)))
        return base.copy(lines = base.lines.map {
            val c = it.coefficients
            it.copy(coefficients = listOf(c[0] - k / 2, c[1] + k, c[2], c[3]))
        })
    }
}
