package com.zenkai.recorder

import com.zenkai.recorder.rec.engine.PtsTrack
import org.junit.Assert.assertEquals
import org.junit.Test

class PtsTrackTest {
    @Test
    fun monotonicInputPassesThroughUnchanged() {
        val t = PtsTrack()
        assertEquals(0L, t.normalize(0L))
        assertEquals(16_666L, t.normalize(16_666L))
        assertEquals(33_333L, t.normalize(33_333L))
        assertEquals(0L, t.nonMonotonicCount)
        assertEquals(33_333L, t.lastRawUs)
        assertEquals(33_333L, t.lastOutUs)
    }

    @Test
    fun duplicateAndBackwardsPtsAreCorrectedAndCounted() {
        val t = PtsTrack()
        assertEquals(1000L, t.normalize(1000L))
        // Duplicate timestamp -> bumped by 1 us and counted.
        assertEquals(1001L, t.normalize(1000L))
        // Backwards jump -> bumped by 1 us and counted.
        assertEquals(1002L, t.normalize(500L))
        // Subsequent normal timestamp ahead of lastOutUs resumes cleanly.
        assertEquals(2000L, t.normalize(2000L))
        assertEquals(2L, t.nonMonotonicCount)
        assertEquals(2000L, t.lastOutUs)
    }

    @Test
    fun negativeRawTimestampIsClampedToZero() {
        val t = PtsTrack()
        assertEquals(0L, t.normalize(-50L))
        assertEquals(1L, t.normalize(-10L))
        assertEquals(1L, t.lastOutUs)
    }
}
