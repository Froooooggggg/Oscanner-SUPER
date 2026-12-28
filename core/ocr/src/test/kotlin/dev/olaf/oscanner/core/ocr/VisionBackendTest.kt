package dev.olaf.oscanner.core.ocr

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class VisionBackendTest {
    private val cpu = byteArrayOf(1)
    private val npu = byteArrayOf(2)
    private val events = mutableListOf<String>()
    private fun attempt(run: () -> ByteArray) =
        runVisionBackend(true, { true }, { events.add(it) }, run, { cpu })

    @Test fun cpuDoesNotLoadAccelerator() {
        assertSame(cpu, runVisionBackend(false, { error("unexpected load") }, {}, { error("NPU") }, { cpu }))
    }

    @Test fun successAndMissingLibrary() {
        assertSame(npu, attempt { npu })
        assertTrue(events.single().contains("backend=Hexagon"))
        assertSame(cpu, runVisionBackend(true, { false }, {}, { error("NPU") }, { cpu }))
    }

    @Test fun fallbackDoesNotLogPaths() {
        assertSame(cpu, attempt { error("private path") })
        assertFalse(events.single().contains("private"))
        assertSame(cpu, attempt { byteArrayOf() })
        assertSame(cpu, attempt { error("HTP0 unavailable") })
        assertTrue(events.last().contains("device_unavailable"))
    }

    @Test fun preservePageFailuresAndCancellation() {
        for (failure in listOf(CancellationException(), IllegalStateException("Incomplete page: repeated output"),
            IllegalStateException("Incomplete page: output limit reached"))) {
            assertSame(failure, runCatching { attempt { throw failure } }.exceptionOrNull())
        }
        assertTrue(events.isEmpty())
    }
}
