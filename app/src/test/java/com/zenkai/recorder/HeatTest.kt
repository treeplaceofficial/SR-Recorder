package com.zenkai.recorder

import com.zenkai.recorder.rec.engine.Heat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeatTest {
    private fun run(h: Heat, from: Int, to: Int, status: Int, room: Float) { for (s in from until to) h.look(s * 1000L, status, room) }

    @Test fun aCoolPhoneKeepsTheWholeBitrate() { val h = Heat(); run(h, 0, 600, 0, 0.6f); assertEquals(1.0, h.share, 0.0) }
    @Test fun aForecastOfHeatLowersInStepsOf20Percent() {
        val h = Heat()
        assertTrue(h.look(0, 1, 0.97f)); assertEquals(0.8, h.share, 1e-9)
        assertTrue(!h.look(5_000, 1, 0.97f))
        assertTrue(h.look(20_000, 1, 0.97f)); assertEquals(0.64, h.share, 1e-9)
    }
    @Test fun itNeverGoesBelowAThird() { val h = Heat(); run(h, 0, 3600, 3, 1.5f); assertTrue(h.share > 0.32) }
    @Test fun whenThePhoneCoolsTheBitrateComesBackStepByStep() {
        val h = Heat()
        run(h, 0, 40, 3, 1f)
        val low = h.share
        run(h, 40, 90, 0, 0.7f); assertEquals(low, h.share, 1e-9)
        run(h, 90, 600, 0, 0.7f); assertEquals(1.0, h.share, 1e-9)
    }
    @Test fun aPhoneWithoutAForecastIsJudgedByItsStatus() {
        val h = Heat()
        run(h, 0, 5, 3, Float.NaN); assertEquals(0.8, h.share, 1e-9)
        run(h, 5, 200, 0, Float.NaN); assertEquals(1.0, h.share, 1e-9)
    }
    @Test fun aRestlessForecastDoesNotSwingTheBitrate() {
        val h = Heat()
        var changes = 0
        for (s in 0 until 300) if (h.look(s * 1000L, 1, if (s % 10 < 5) 0.93f else 0.86f)) changes++
        assertEquals(0, changes)
    }
}
