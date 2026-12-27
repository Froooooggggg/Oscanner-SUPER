package dev.olaf.oscanner.core.data

import android.graphics.Bitmap

/** Estimate the number of printed character heights across a table without recognizing its text. */
internal fun tableWidthInChars(image: Bitmap): Float? {
    val width = image.width
    val row = IntArray(width)
    val density = IntArray(image.height) { y ->
        image.getPixels(row, 0, width, 0, y, width, 1)
        row.count { (it shr 8 and 255) < 155 }
    }
    // Vertical dividers contribute a constant baseline. Horizontal rules and noise are outliers.
    val baseline = density.sorted()[density.size / 8]
    val floor = baseline + maxOf(3, width / 100)
    val bands = mutableListOf<Int>()
    var first = -1
    var last = -1
    for (y in 0..density.size) {
        if (y < density.size && density[y] in floor..(width / 2)) {
            if (first < 0) first = y
            last = y
        } else if (first >= 0 && (y == density.size || y - last > 1 || density[y] > width / 2)) {
            val h = last - first + 1
            if (h in maxOf(4,width/110)..(width/5)) bands.add(h)
            first = -1
        }
    }
    if (bands.size < 3) return null
    bands.sort()
    val height = bands[bands.size/2]
    return width.toFloat()/height
}
