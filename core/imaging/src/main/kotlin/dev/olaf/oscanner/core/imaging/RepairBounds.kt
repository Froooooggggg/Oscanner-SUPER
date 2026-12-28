package dev.olaf.oscanner.core.imaging

import kotlin.math.abs

internal object RepairBounds {
    // Even the more permissive setting must show measurable improvement.
    fun improves(before: Float, after: Float, strong: Boolean): Boolean =
        before.isFinite() && before >= .002f && after.isFinite() && after >= 0f &&
            after <= before * (if (strong) .97f else .90f)

    // Measure deviation from the chord, ignoring camera tilt and baseline height.
    fun bow(y: (Float) -> Float): Float {
        val start = y(0f)
        val slope = y(1f)-start
        return (1..15).maxOf { i ->
            val t = i/16f
            abs(y(t)-start-t*slope)
        }
    }

    // Remove the model's crop along each scan line, keeping only nonlinear displacement.
    fun anchor(grid: FloatArray, cropped: Boolean): Boolean {
        if (grid.any { !it.isFinite() }) return false
        val limit = if (cropped) 0.035f else 0.08f
        fun pin(start: Int, step: Int, last: Int) {
            val a = grid[start]
            val b = grid[start+step*last]
            for (i in 1 until last) {
                val t = i.toFloat()/last
                val index = start+i*step
                val delta = (grid[index] - (a+(b-a)*t))*0.5f
                grid[index] = t+delta.coerceIn(-limit,limit)
            }
            grid[start] = 0f
            grid[start+step*last] = 1f
        }
        repeat(45) { pin(it*31,1,30) }
        repeat(31) { pin(45*31+it,31,44) }
        return true
    }
}
