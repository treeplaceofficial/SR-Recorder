package com.srrecorder.app

import com.srrecorder.app.media.FrameStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameStatsTest {
    private fun grid(n: Int, fps: Int) = LongArray(n) { it * 1_000_000L / fps }

    @Test fun anEvenFileIsSteadyAndItsPeakIsItsRate() {
        for (fps in listOf(24, 60, 75, 120, 144)) {
            val r = FrameStats.of(grid(fps * 10, fps))!!
            assertTrue("$fps", r.steady)
            assertEquals("$fps", fps, r.peak)
            assertEquals(fps.toDouble(), r.avgFps, 0.01)
            assertEquals(1000.0 / fps, r.minMs, 0.01)
            assertEquals(1000.0 / fps, r.maxMs, 0.01)
            assertEquals(10_000_000.0, r.durationUs.toDouble(), 20_000.0)
        }
    }

    @Test fun startingInTheMiddleOfTheGridDoesNotRaiseThePeak() {
        val t = LongArray(1440) { (it + 7) * 1_000_000L / 144 - 7 * 1_000_000L / 144 }
        assertEquals(144, FrameStats.of(t)!!.peak)
    }

    @Test fun framesThatComeTooCloseAreCountedAsDeviating() {
        val t = LongArray(1000) { it * 8333L }
        for (i in 10 until 1000 step 10) t[i] += 4000
        val r = FrameStats.of(t)!!
        assertFalse(r.steady)
        assertEquals(0.2, r.offShare, 0.01)
        assertEquals(4.333, r.minMs, 0.01)
        assertEquals(12.333, r.maxMs, 0.01)
    }

    @Test fun decodeOrderIsPutIntoShowingOrder() {
        val t = longArrayOf(0, 50_000, 16_667, 33_333, 100_000, 66_667, 83_333)
        val r = FrameStats.of(t)!!
        assertTrue(r.steady)
        assertEquals(16.67, r.maxMs, 0.02)
    }

    @Test fun oneFrameHasNoIntervals() = assertNull(FrameStats.of(longArrayOf(0)))
}
