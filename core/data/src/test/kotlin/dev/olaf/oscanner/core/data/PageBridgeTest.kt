package dev.olaf.oscanner.core.data

import dev.olaf.oscanner.core.pdf.PdfWord
import org.junit.Test
import org.junit.Assert.*

class PageBridgeTest {
    private val last = PageCut(1,"a",.5f,.76f,1f,.95f,number=4)
    private val next = PageCut(2,"b",0f,.19f,.49f,.40f,number=5)
    private val option = PdfWord("D. answer",.08f,.09f,.43f,.14f)
    @Test fun rightBottomToNextLeft() {
        val tail = checkNotNull(PageBridge.continuation(listOf(last),listOf(next),listOf(option)))
        assertTrue(tail.linked(last))
        assertFalse(tail.linked(next))
        assertEquals(next.left,tail.left)
        assertEquals(next.right,tail.right)
    }
    @Test fun rejectUnrelatedPages() {
        assertNull(PageBridge.continuation(listOf(last),listOf(next.copy(number=1)),listOf(option)))
        assertNull(PageBridge.continuation(listOf(last),listOf(next),listOf(option.copy(text="第 3 页"))))
        assertNull(PageBridge.continuation(listOf(last),listOf(next),listOf(option.copy(left=.6f,right=.9f))))
    }
}
