package dev.olaf.oscanner.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConfirmedPagesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun onlyTheConfirmedVersionsCanStart() {
        val dir = temp.newFolder()
        val pages = mapOf(10L to 1L, 20L to 0L)
        assertTrue(runCatching { ConfirmedPages.verify(dir, pages) }.isFailure)
        ConfirmedPages.save(dir, pages)
        ConfirmedPages.verify(dir, pages)
        for (changed in listOf(pages - 10L, pages + (10L to 2L), pages + (30L to 0L))) {
            assertTrue(runCatching { ConfirmedPages.verify(dir, changed) }.isFailure)
        }
    }

    @Test fun aDamagedDraftDoesNotBecomeAnEmptyMask() {
        val dir = temp.newFolder()
        val ink = IgnoreInk(1L, "render", -0.1f, floatArrayOf(0f, 1f))
        InkDraft.write(dir, listOf(ink))
        assertEquals(ink.render, InkDraft.read(dir).single().render)
        val file = java.io.File(dir, "ink")
        val bytes = file.readBytes()
        for (broken in listOf(bytes.copyOf(4), bytes + 1.toByte(), ByteArray(4) { 127 })) {
            file.writeBytes(broken)
            assertTrue(runCatching { InkDraft.read(dir) }.isFailure)
        }
        InkDraft.write(dir, listOf(ink.copy(points = floatArrayOf(Float.NaN, 0f))))
        assertTrue(runCatching { InkDraft.read(dir) }.isFailure)
    }
}
