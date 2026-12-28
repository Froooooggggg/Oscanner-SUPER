package dev.olaf.oscanner.core.imaging

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class SpreadSurfaceTest {
    @Test fun splitAtValleyWithoutCrossing() {
        val gray = IntArray(900*405) {
            val x = abs(it%900-450)
            val y = it/900
            if (x in 2..230 && y in (12+(230-x)/5)..390) 192 else 20
        }
        assertNotNull(SpreadSurface.pair(gray,900,405,.49f))
        for (left in listOf(true,false)) {
            val result = checkNotNull(SpreadSurface.find(gray,900,405,.49f,left))
            assertTrue(result.grid.all { it in 0f..1f })
            assertTrue(result.grid.take(1395).all { if (left) it < .51f else it > .49f })
        }
    }

    @Test fun noSpineNoWarp() {
        assertNull(SpreadSurface.pair(IntArray(900*405){200},900,405,.5f))
        assertNull(SpreadSurface.find(IntArray(900*405){200},900,405,.5f,true))
    }
}
