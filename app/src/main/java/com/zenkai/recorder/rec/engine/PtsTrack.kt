package com.zenkai.recorder.rec.engine

/**
 * Normalizes per-track presentation timestamps (PTS, in microseconds), separating raw input timestamps
 * from strictly monotonic output timestamps and counting non-monotonic anomalies for diagnostics.
 */
internal class PtsTrack {
    var lastRawUs: Long = Long.MIN_VALUE
        private set
    var lastOutUs: Long = -1L
        private set
    var nonMonotonicCount: Long = 0L
        private set

    /**
     * Maps a raw track-relative timestamp [rawUs] (>= 0) to a strictly increasing output timestamp.
     * Never goes backward or repeats [lastOutUs].
     */
    fun normalize(rawUs: Long): Long {
        val clamped = if (rawUs < 0L) 0L else rawUs
        if (lastRawUs != Long.MIN_VALUE && clamped <= lastRawUs) {
            nonMonotonicCount++
        }
        lastRawUs = clamped
        val out = if (lastOutUs >= 0L && clamped <= lastOutUs) lastOutUs + 1L else clamped
        lastOutUs = out
        return out
    }
}
