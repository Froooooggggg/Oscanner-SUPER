package dev.olaf.oscanner.core.ocr

import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.imgproc.Imgproc

/** Detect regular, two-column ruled notebooks. Reject incomplete grids rather than
 * inventing entries or discarding a heading outside the grid. */
internal object RuledGrid {
    fun cells(bgr: Mat): List<List<Point>>? {
        val w = bgr.cols()
        val h = bgr.rows()
        if (w < 240 || h < 320) return null
        val gray = Mat()
        Imgproc.cvtColor(bgr, gray, Imgproc.COLOR_BGR2GRAY)
        val pixels = ByteArray(w * h)
        gray.get(0, 0, pixels)
        gray.release()
        val rows = IntArray(h)
        val columns = IntArray(w)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val value = pixels[y * w + x].toInt() and 255
                if (value < 195) rows[y]++
                if (value < 120) columns[x]++
            }
        }
        val divider = (w / 5..w * 4 / 5).maxBy { columns[it] }
        if (columns[divider] < h * 0.42) return null
        val rules = regularRules(rows, w) ?: return null
        val pitch = (rules.last() - rules.first()).toDouble() / (rules.size - 1)
        val inset = maxOf(1, (pitch * 0.055).toInt())
        fun cell(left: Int, top: Int, right: Int, bottom: Int): List<Point> {
            val x1 = (left + inset).toDouble()
            val x2 = (right - inset).toDouble()
            val y1 = (top + inset).toDouble()
            val y2 = (bottom - inset).toDouble()
            return listOf(Point(x1, y1), Point(x2, y1), Point(x2, y2), Point(x1, y2))
        }
        return rules.zipWithNext().flatMap { (top, bottom) ->
            listOf(cell(0, top, divider, bottom), cell(divider, top, w, bottom))
        }
    }

    /** Horizontal projection peaks, filtered independently of OpenCV for regression tests. */
    internal fun regularRules(rows: IntArray, w: Int): List<Int>? {
        val h = rows.size
        val radius = maxOf(2, h / 300)
        val rules = mutableListOf<Int>()
        for (y in radius until h - radius) {
            if (rows[y] < w * 0.27 || rows[y] - minOf(rows[y - radius], rows[y + radius]) < w * 0.13) continue
            if (rules.isNotEmpty() && y - rules.last() < 3 * radius) {
                if (rows[y] > rows[rules.last()]) rules[rules.lastIndex] = y
            } else {
                rules.add(y)
            }
        }
        if (rules.size < 8 || rules.first() > h * 0.15 || rules.last() < h * 0.85) return null
        // A dense handwritten phrase may look like an extra rule. Drop a peak only if
        // its two shorter intervals together match one normal interval.
        val gaps = rules.zipWithNext { a, b -> b - a }.sorted()
        val typical = gaps[gaps.size / 2].toDouble()
        for (i in rules.lastIndex - 1 downTo 1) {
            val before = rules[i] - rules[i - 1]
            val after = rules[i + 1] - rules[i]
            if (maxOf(before, after) < typical * 0.8 &&
                (before + after).toDouble() in typical * 0.8..typical * 1.2
            ) rules.removeAt(i)
        }
        if (rules.size < 8) return null
        val pitch = (rules.last() - rules.first()).toDouble() / (rules.size - 1)
        if (rules.zipWithNext().any { (a, b) -> (b - a).toDouble() !in pitch * 0.75..pitch * 1.25 }) return null
        return rules
    }
}
