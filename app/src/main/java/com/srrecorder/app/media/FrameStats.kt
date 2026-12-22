package com.srrecorder.app.media

import kotlin.math.abs

/** How evenly the frames of a video follow each other, from the time stamps in the file. Free of Android, so it is tested on the computer. */
object FrameStats {
    /** An interval further than this from the usual one counts as deviating. */
    private const val OFF = 0.10
    /** "Steady" allows one interval in a hundred to deviate. */
    private const val STEADY = 0.01

    class Result(
        val frames: Int, val avgFps: Double, val peak: Int,
        val minMs: Double, val maxMs: Double,
        /** Share of intervals that differ from the usual one by more than 10%. */
        val offShare: Double,
        /** From the first frame to the end of the last one. */
        val durationUs: Long,
    ) {
        val steady get() = offShare <= STEADY
    }

    /** [pts] in microseconds, in any order (a file keeps them in decoding order). */
    fun of(pts: LongArray): Result? {
        if (pts.size < 2) return null
        val t = pts.copyOf().also { it.sort() }
        val gaps = LongArray(t.size - 1) { t[it + 1] - t[it] }
        val usual = gaps.copyOf().also { it.sort() }[gaps.size / 2]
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
        return Result(t.size, gaps.size * 1_000_000.0 / span, peak, gaps.min() / 1000.0, gaps.max() / 1000.0, off.toDouble() / gaps.size, span + usual)
    }
}
