package dev.olaf.oscanner.feature.document

import dev.olaf.oscanner.core.data.PageCut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdjustCutTest {
    private val box = PageCut(1, "page", 0.1f, 0.2f, 0.5f, 0.6f, 90, 3)

    @Test fun movingToEdgeKeepsSizeAndNumber() {
        val moved = adjustCut(box, 0, -1f, 2f)
        assertEquals(0f, moved.left, 0.0001f)
        assertEquals(1f, moved.bottom, 0.0001f)
        assertEquals(0.4f, moved.right - moved.left, 0.0001f)
        assertEquals(box.number, moved.number)
        assertEquals(box.turn, moved.turn)
    }

    @Test fun draggingEitherCornerCannotInvertOrLeavePage() {
        val a = adjustCut(box, 1, 1f, -1f)
        val b = adjustCut(box, 2, -1f, 1f)
        assertTrue(a.left < box.right && a.top == 0f)
        assertTrue(b.right > box.left && b.bottom == 1f)
    }
}
