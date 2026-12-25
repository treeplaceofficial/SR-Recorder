package com.zenkai.recorder.media

import kotlin.math.abs

/** How evenly the frames of a video follow each other, from the time stamps in the file. Free of Android, so it is tested on the computer. */
object FrameStats {
    /** An interval further than this from the usual one counts as deviating. */
    private const val OFF = 0.10
    /** "Steady" allows one interval in a hundred to deviate. */
    private const val STEADY = 0.01
    /** Gaps >= 250 ms represent a static/paused screen rather than a dropped frame. */
    private const val STILL_PAUSE_US = 250_000L

    class Result(
        val frames: Int, val avgFps: Double, val peak: Int,
        val minMs: Double, val maxMs: Double,
        /** Share of intervals that differ from the usual one by more than 10%. */
        val offShare: Double,
        /** From the first frame to the end of the last one. */
        val durationUs: Long,
        /** Frame interval percentiles in milliseconds. */
        val p50Ms: Double = minMs,
        val p95Ms: Double = maxMs,
        val p99Ms: Double = maxMs,
        /** Estimated skipped frames during active motion (excluding static-screen pauses >= 250 ms). */
        val droppedEstimate: Int = 0,
        /** Number of static-screen pauses (>= 250 ms gap). */
        val stillPauses: Int = 0,
        /** Average FPS during active motion (excluding static-screen pauses >= 250 ms). */
        val activeAvgFps: Double = avgFps,
    ) {
        val steady get() = offShare <= STEADY
        val jitterMs get() = (p95Ms - p50Ms).coerceAtLeast(0.0)
        /** 1% low FPS derived from p99 frame interval. */
        val p1Fps get() = if (p99Ms > 0.0) 1000.0 / p99Ms else 0.0
    }

    private fun percentile(sorted: LongArray, p: Double): Long {
        if (sorted.isEmpty()) return 0L
        val idx = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    /** [pts] in microseconds, in any order (a file keeps them in decoding order). */
    fun of(pts: LongArray): Result? {
        if (pts.size < 2) return null
        val t = pts.copyOf().also { it.sort() }
        val gaps = LongArray(t.size - 1) { t[it + 1] - t[it] }
        val sortedGaps = gaps.copyOf().also { it.sort() }
        val usual = sortedGaps[sortedGaps.size / 2]
        val span = t.last() - t[0]
        if (span <= 0) return null
        // Times are whole microseconds, so a frame due exactly on a second may be stamped just before it.
        var peak = 0
        var second = -1L
        var n = 0
        for (v in t) {
            val s = (v - t[0] + 500) / 1_000_000
            if (s != second) { second = s; n = 0 }
            if (++n > peak) peak = n
        }
        val off = gaps.count { abs(it - usual) > usual * OFF }
        val p50Ms = percentile(sortedGaps, 0.50) / 1000.0
        val p95Ms = percentile(sortedGaps, 0.95) / 1000.0
        val p99Ms = percentile(sortedGaps, 0.99) / 1000.0

        var stillPauses = 0
        var dropped = 0
        var activeSpan = 0L
        var activeGaps = 0
        for (g in gaps) {
            if (g >= STILL_PAUSE_US) {
                stillPauses++
            } else {
                activeSpan += g
                activeGaps++
                if (usual > 0 && g > usual * 1.5) {
                    dropped += ((g.toDouble() / usual) - 1.0).toInt().coerceAtLeast(1)
                }
            }
        }
        val avgFps = gaps.size * 1_000_000.0 / span
        val activeAvgFps = if (activeSpan > 0 && activeGaps > 0) activeGaps * 1_000_000.0 / activeSpan else avgFps
        return Result(
            frames = t.size,
            avgFps = avgFps,
            peak = peak,
            minMs = sortedGaps.first() / 1000.0,
            maxMs = sortedGaps.last() / 1000.0,
            offShare = off.toDouble() / gaps.size,
            durationUs = span + usual,
            p50Ms = p50Ms,
            p95Ms = p95Ms,
            p99Ms = p99Ms,
            droppedEstimate = dropped,
            stillPauses = stillPauses,
            activeAvgFps = activeAvgFps,
        )
    }
}
