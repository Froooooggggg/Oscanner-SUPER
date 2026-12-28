package dev.olaf.oscanner.core.data

import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RunLogsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun keepsTenAndAppendsPagesToSameRun() {
        val dir = temp.newFolder()
        for (i in 1L..12L) {
            val id = UUID(0L, i)
            RunLogs.write(dir, id, "started")
            RunLogs.write(dir, id, " completed")
            assertTrue(File(dir, "$id.txt").setLastModified(i * 10000))
        }
        assertEquals(10, RunLogs.entries(dir).size)
        assertFalse(File(dir, "${UUID(0L, 2L)}.txt").exists())
        assertEquals("started completed", RunLogs.entries(dir).first().readText())
    }

    @Test fun procParsingHandlesThreadNamesAndUnavailableData() {
        val fields = MutableList(37) { "0" }
        fields[11] = "20"
        fields[12] = "7"
        fields[36] = "5"
        assertEquals(5 to 27L, CpuProbe.parse("20 (worker ) io) " + fields.joinToString(" ")))
        assertNull(CpuProbe.parse("unavailable"))
    }
}
