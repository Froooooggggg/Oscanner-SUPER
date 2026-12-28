package dev.olaf.oscanner.core.imaging

import org.junit.Assert.*
import org.junit.Test

class RepairBoundsTest {
    @Test fun tiltIsNotBending() {
        assertEquals(0f, RepairBounds.bow { 0.7f-0.2f*it }, 1e-6f)
        assertEquals(0.01f, RepairBounds.bow { 0.04f*it*(1-it) }, 1e-6f)
    }

    @Test fun affineCropRestoresEntirePage() {
        for (cropped in listOf(true,false)) {
            val expected = FloatArray(2790) { if (it<1395) it%31/30f else (it/31%45)/44f }
            val grid = FloatArray(2790) { expected[it]*1.5f-0.6f }
            assertTrue(RepairBounds.anchor(grid,cropped))
            assertArrayEquals(expected,grid,1e-6f)
        }
    }
}
