package dev.olaf.oscanner.core.imaging

import dev.olaf.oscanner.core.model.Quad
import org.junit.Assert.*
import org.junit.Test

class RepairCropTest {
    private fun page(ink: (Int,Int)->Boolean) = RepairCrop.detect(
        IntArray(640*900) { if (ink(it%640,it/640)) 0 else 0xffffff },640,900)

    @Test fun neighbourAndDesk() {
        val q = page { x,y -> (x<32 && y%20<4) || (x>=66 && y%20<6) || (y<18 && x<300) }
        assertTrue(q.topLeft.x in 0.05f..0.09f)
        assertEquals(1f,q.bottomRight.x,0f)
    }

    @Test fun preserveDetachedMarginalLabel() {
        val q = page { x,y -> (x in 14..30 && y in 80..105) || (x in 70..580 && y%22<7) }
        assertEquals(0f, q.topLeft.x, 0f)
    }

    @Test fun strongModeStillProtectsStraightPages() {
        for (strong in listOf(false,true)) {
            assertFalse(RepairBounds.improves(.001f,.0001f,strong))
            assertFalse(RepairBounds.improves(.01f,.02f,strong))
            assertFalse(RepairBounds.improves(.01f,Float.NaN,strong))
            assertTrue(RepairBounds.improves(.01f,.007f,strong))
        }
        assertFalse(RepairBounds.improves(.01f,.0095f,false))
        assertTrue(RepairBounds.improves(.01f,.0095f,true))
    }

    @Test fun protectHeaderAndFooter() {
        assertEquals(Quad.Full,page { x,y -> x in 50..590 && (y in 20..26 || y in 865..872 || y in 90..800) })
    }

    @Test fun trimDeskAboveHeader() {
        val q = page { x,y -> (y<20 && x<310) || (y in 50..850 && y%20<5) }
        assertTrue(q.topLeft.y in 0.022f..0.04f)
    }
}
