package dev.olaf.oscanner.feature.document

import dev.olaf.oscanner.core.data.PageCut

/** Drag in page coordinates, clamping to the bitmap without flipping the rectangle. */
internal fun adjustCut(box: PageCut, corner: Int, dx: Float, dy: Float): PageCut {
    val width = minOf(0.025f, box.right - box.left)
    val height = minOf(0.012f, box.bottom - box.top)
    return when (corner) {
        1 -> box.copy(
            left = (box.left + dx).coerceIn(0f, box.right - width),
            top = (box.top + dy).coerceIn(0f, box.bottom - height),
        )
        2 -> box.copy(
            right = (box.right + dx).coerceIn(box.left + width, 1f),
            bottom = (box.bottom + dy).coerceIn(box.top + height, 1f),
        )
        else -> {
            val x = dx.coerceIn(-box.left, 1f - box.right)
            val y = dy.coerceIn(-box.top, 1f - box.bottom)
            box.copy(left = box.left + x, right = box.right + x, top = box.top + y, bottom = box.bottom + y)
        }
    }
}
