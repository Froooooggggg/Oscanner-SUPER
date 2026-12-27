package dev.olaf.oscanner.core.data

/** All timestamps are elapsedRealtime milliseconds, independent of wall-clock changes. */
internal class VisionWatch(private val start: Long) {
    private var activeAt = start
    private var lastCpu = 0L
    private var lastStep = -1
    private var lastTokens = -1

    /** UI timers and IPC heartbeats alone do not count as model activity. */
    fun stalled(now: Long, cpu: Long, stage: Int, tokens: Int): Boolean {
        if (now - start >= PAGE_LIMIT || (stage != 5 && now - activeAt >= NO_ACTIVITY)) return true
        if (stage > lastStep || tokens > lastTokens || cpu - lastCpu >= MIN_CPU) {
            lastCpu = cpu
            lastStep = stage
            lastTokens = tokens
            activeAt = now
        }
        return false
    }

    companion object {
        const val NO_ACTIVITY = 35_000L
        const val PAGE_LIMIT = 300_000L
        private const val MIN_CPU = 500L
    }
}
