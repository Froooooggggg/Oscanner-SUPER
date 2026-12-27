package dev.olaf.oscanner.core.imaging

import android.graphics.Bitmap
import kotlin.math.abs
import dev.olaf.oscanner.core.model.Corner
import dev.olaf.oscanner.core.model.Quad
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * Splits a photographed two-page spread into its left and right pages (PLAN.md §5.6).
 *
 * Track the shadow across horizontal strips of a straightened spread. Map its ends back
 * through the inverse transform before either page is flattened.
 */
object BookSplitter {

    private const val WORK_SIDE = 900.0
    /** The spine is searched for between these fractions of the spread's width. */
    private const val BAND_START = 0.35
    private const val BAND_END = 0.65
    /** A valley must be at least this much darker than the band's median, or we cut in the middle. */
    private const val MIN_DEPTH = 6.0

    fun split(source: Bitmap, spread: Quad): Pair<Quad, Quad> {
        PageRenderer.ensureLoaded()
        val w = source.width.toDouble()
        val h = source.height.toDouble()
        val (mw, mh) = QuadGeometry.warpSize(spread, source.width, source.height)
        val scale = WORK_SIDE / maxOf(mw, mh)
        val outW = (mw * scale).coerceAtLeast(16.0)
        val outH = (mh * scale).coerceAtLeast(16.0)

        val src = MatOfPoint2f(*spread.corners.map { Point(it.x * w, it.y * h) }.toTypedArray())
        val dst = MatOfPoint2f(Point(0.0, 0.0), Point(outW, 0.0), Point(outW, outH), Point(0.0, outH))
        val forward = Imgproc.getPerspectiveTransform(src, dst)
        val rgba = Mat()
        Utils.bitmapToMat(source, rgba)
        val gray = Mat()
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        rgba.release()
        val flat = Mat()
        Imgproc.warpPerspective(gray, flat, forward, Size(outW, outH))
        gray.release()

        // A spread is wider than tall along its spine's axis: two pages side by side. Taller
        // than wide, the book was photographed turned, its pages one above the other, and the
        // spine runs across.
        val across = outH > outW
        val (start, end) = if (across) {
            val t = Mat()
            Core.transpose(flat, t)
            spineEnds(t).also { t.release() }
        } else {
            spineEnds(flat)
        }
        flat.release()

        // Where the spine meets the spread's edges, back in the photo.
        val inverse = forward.inv()
        val warpedEnds = if (across) {
            MatOfPoint2f(Point(0.0, start * outH), Point(outW, end * outH))
        } else {
            MatOfPoint2f(Point(start * outW, 0.0), Point(end * outW, outH))
        }
        val photoEnds = MatOfPoint2f()
        Core.perspectiveTransform(warpedEnds, photoEnds, inverse)
        val (a, b) = photoEnds.toArray().map { Corner((it.x / w).toFloat(), (it.y / h).toFloat()) }
        listOf(src, dst, forward, inverse, warpedEnds, photoEnds).forEach(Mat::release)

        return if (across) {
            // The upper page first.
            Quad(spread.topLeft, spread.topRight, b, a) to Quad(a, b, spread.bottomRight, spread.bottomLeft)
        } else {
            Quad(spread.topLeft, a, b, spread.bottomLeft) to Quad(a, spread.topRight, spread.bottomRight, b)
        }
    }

    private fun profile(gray: Mat): DoubleArray {
        val columns = Mat()
        Core.reduce(gray, columns, 0, Core.REDUCE_AVG, org.opencv.core.CvType.CV_64F)
        val values = DoubleArray(columns.cols())
        columns.get(0, 0, values)
        columns.release()
        return values
    }

    internal fun spineEnds(flat: Mat): Pair<Double, Double> {
        val line = tiltedSpine(flat)
        if (line != null) return line
        val middle = valley(profile(flat))
        return middle to middle
    }

    // Ignore top and bottom borders. Look for a continuous shadow with a steep lip
    // and lighter paper on both sides, so a fold can be distinguished from a desk edge.
    internal fun tiltedSpine(gray: Mat): Pair<Double, Double>? {
        val width = gray.cols()
        if (width < 160 || gray.rows() < 100) return null
        val near = width / 120
        val far = width / 16
        val band = (width * BAND_START).toInt()..(width * BAND_END).toInt()
        val points = (2..8).mapNotNull { index ->
            val y = index * gray.rows() / 10
            val strip = gray.rowRange(y - gray.rows() / 25, y + gray.rows() / 25)
            val values = profile(strip)
            strip.release()
            val prefix = DoubleArray(width + 1)
            for (x in values.indices) prefix[x + 1] = prefix[x] + values[x]
            fun mean(x: Int) = (prefix[x + near] - prefix[x - near]) / (2 * near)
            fun contrast(x: Int): Double {
                val dark = minOf(mean(x - near), mean(x + near))
                val depth = minOf(mean(x - far), mean(x + far)) - dark
                return if (depth < MIN_DEPTH) 0.0 else abs(mean(x - near) - mean(x + near))
            }
            val edge = band.maxBy(::contrast)
            val peak = contrast(edge)
            if (peak < 18.0) return@mapNotNull null
            // A symmetric crease has two equally strong lips. Use their midpoint.
            val x = (edge - 4 * near..edge + 4 * near).filter { contrast(it) >= peak * 0.90 }.average()
            index / 10.0 to x / width
        }
        // A single illustration or heading can dominate one strip. Fit by consensus.
        val candidates = points.flatMap { (y, x) ->
            points.mapNotNull { (otherY, otherX) ->
                if (otherY - y < 0.29) return@mapNotNull null
                val slope = (otherX - x) / (otherY - y)
                val start = x - slope * y
                val end = start + slope
                if (start !in 0.30..0.70 || end !in 0.30..0.70 || abs(slope) > 0.25) null
                else start to end
            }
        }
        fun support(line: Pair<Double, Double>) = points.count { (y, x) ->
            abs(line.first * (1 - y) + line.second * y - x) < 0.012
        }
        return candidates.maxByOrNull(::support)?.takeIf { support(it) >= 5 && abs(it.first - it.second) > 0.035 }
    }

    /** Pure-Kotlin part, so it can be unit tested: darkest smoothed column in the middle band. */
    internal fun valley(profile: DoubleArray): Double {
        val n = profile.size
        if (n < 8) return 0.5
        val radius = (n / 60).coerceAtLeast(2)
        val smooth = DoubleArray(n) { i ->
            val from = (i - radius).coerceAtLeast(0)
            val to = (i + radius).coerceAtMost(n - 1)
            (from..to).sumOf { profile[it] } / (to - from + 1)
        }
        val start = (n * BAND_START).toInt()
        val end = (n * BAND_END).toInt().coerceAtMost(n - 1)
        val band = (start..end)
        val darkest = band.minBy { smooth[it] }
        val median = band.map { smooth[it] }.sorted()[band.count() / 2]
        return if (median - smooth[darkest] >= MIN_DEPTH) darkest.toDouble() / (n - 1) else 0.5
    }
}
