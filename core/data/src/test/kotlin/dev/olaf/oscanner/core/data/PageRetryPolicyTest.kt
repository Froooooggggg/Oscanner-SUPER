package dev.olaf.oscanner.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageRetryPolicyTest {
    @Test fun directModeSkipsTheWholeInference() {
        assertNull(wholePageFirst(true, 1230) { error("unexpected full page") })
    }

    @Test fun ordinaryModeKeepsSuccessfulOutputAndRetriesOnlyOnLimit() {
        assertEquals("page", wholePageFirst(false, 1230) { "page" })
        assertNull(wholePageFirst(false, 1230) { null })
        assertEquals("tiny", wholePageFirst(true, 7) { "tiny" })
    }
}
