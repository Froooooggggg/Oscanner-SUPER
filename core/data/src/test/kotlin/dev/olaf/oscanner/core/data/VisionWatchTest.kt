package dev.olaf.oscanner.core.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionWatchTest {
    @Test fun timerMessagesAndSmallBackgroundCpuDoNotKeepAStalledPageAlive() {
        val watch = VisionWatch(0)
        for (n in 0..13) assertFalse(watch.stalled(n * 2500L, n * 9L, 2, 0))
        assertTrue(watch.stalled(35000, 126, 2, 0))
    }

    @Test fun longEncodingWithRealActivityIsAllowed() {
        val watch = VisionWatch(0)
        for (n in 0..100) assertFalse(watch.stalled(n * 2500L, n * 9000L, 2, 0))
        assertTrue(watch.stalled(300000, 1100000, 2, 0))
    }

    @Test fun activityCanComeFromAStageOrTokens() {
        val watch = VisionWatch(500)
        assertFalse(watch.stalled(500, 0, 1, 0))
        assertFalse(watch.stalled(30500, 0, 2, 0))
        assertFalse(watch.stalled(60500, 0, 3, 8))
        assertFalse(watch.stalled(90500, 0, 3, 16))
        assertTrue(watch.stalled(125500, 0, 3, 16))
    }
}
