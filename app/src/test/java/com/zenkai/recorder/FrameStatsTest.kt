package com.zenkai.recorder

import com.zenkai.recorder.media.FrameStats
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

    @Test fun percentilesAndP1FpsReflectStutterSpikes() {
        // 100 intervals at 120 FPS (~8.33 ms), with 2 stutter spikes of 25 ms (~2 dropped frames each).
        val pts = ArrayList<Long>(101)
        var t = 0L
        pts += t
        for (i in 0 until 100) {
            t += if (i == 50 || i == 90) 25_000L else 8_333L
            pts += t
        }
        val r = FrameStats.of(pts.toLongArray())!!
        assertEquals(8.333, r.p50Ms, 0.05)
        assertEquals(8.333, r.p95Ms, 0.05)
        assertEquals(25.0, r.p99Ms, 0.05)
        assertEquals(40.0, r.p1Fps, 0.5)
        assertTrue("Expected droppedEstimate >= 2, got ${r.droppedEstimate}", r.droppedEstimate >= 2)
        assertEquals(0, r.stillPauses)
    }

    @Test fun staticScreenPauseDoesNotInflateDroppedCountAndActiveFpsStaysHonest() {
        // 60 frames at 60 FPS, then a 2-second static screen pause, then 60 more frames at 60 FPS.
        val pts = ArrayList<Long>(122)
        var t = 0L
        for (i in 0 until 60) { pts += t; t += 16_667L }
        t += 2_000_000L // 2s still screen
        for (i in 0 until 60) { pts += t; t += 16_667L }
        val r = FrameStats.of(pts.toLongArray())!!
        assertEquals(1, r.stillPauses)
        assertEquals(0, r.droppedEstimate)
        assertTrue("Overall avgFps drops due to pause", r.avgFps < 40.0)
        assertEquals(60.0, r.activeAvgFps, 0.5)
    }
}
