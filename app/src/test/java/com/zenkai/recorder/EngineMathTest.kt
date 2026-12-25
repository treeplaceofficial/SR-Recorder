package com.zenkai.recorder

import com.zenkai.recorder.rec.RecState
import com.zenkai.recorder.rec.Rec
import com.zenkai.recorder.rec.Phase
import com.zenkai.recorder.rec.engine.Geometry
import com.zenkai.recorder.rec.engine.Mix
import com.zenkai.recorder.rec.engine.PauseClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineMathTest {
    @Test fun sizeKeepsTheScreenWhenAsked() {
        assertEquals(Geometry.Size(1080, 2400), Geometry.target(1080, 2400, 0, 0))
    }

    @Test fun sizeScalesTheShortSide() {
        val s = Geometry.target(1440, 3200, 0, 1080)
        assertEquals(1080, s.w)
        assertEquals(2400, s.h)
    }

    @Test fun sizeNeverGrows() {
        assertEquals(Geometry.Size(720, 1600), Geometry.target(720, 1600, 0, 1080))
    }

    @Test fun sizeTurnsForLandscapeAndPortrait() {
        assertEquals(Geometry.Size(2400, 1080), Geometry.target(1080, 2400, 2, 0))
        assertEquals(Geometry.Size(1080, 2400), Geometry.target(2400, 1080, 1, 0))
        assertEquals(Geometry.Size(1080, 2400), Geometry.target(1080, 2400, 1, 0))
    }

    @Test fun sidesAreEven() {
        val s = Geometry.target(1081, 2401, 0, 0)
        assertEquals(0, s.w % 2); assertEquals(0, s.h % 2)
        val t = Geometry.target(1200, 2670, 0, 721)
        assertEquals(0, t.w % 2); assertEquals(0, t.h % 2)
    }

    @Test fun alignRoundsDown() {
        assertEquals(1072, Geometry.align(1080, 16))
        assertEquals(1080, Geometry.align(1080, 2))
        assertEquals(16, Geometry.align(3, 16))
    }

    @Test fun bitrateIsSensible() {
        val b = Geometry.autoBitrate(1080, 2400, 30, false)
        assertTrue(b in 6_000_000..12_000_000)
        assertTrue(Geometry.autoBitrate(1080, 2400, 30, true) < b)
        assertTrue(Geometry.autoBitrate(100, 100, 30, false) >= 1_500_000)
    }

    @Test fun pauseCutsTheTimeLine() {
        val c = PauseClock()
        assertEquals(1_000L, c.map(1_000))
        c.pause(2_000)
        assertEquals(-1L, c.map(2_500))
        assertEquals(1_900L, c.map(1_900))
        c.resume(5_000)
        assertEquals(-1L, c.map(3_000))
        assertEquals(2_000L, c.map(5_000))
        assertEquals(3_000L, c.map(6_000))
        c.pause(7_000); c.resume(8_000)
        assertEquals(4_500L, c.map(8_500))
        assertEquals(3_500L, c.map(6_500))
    }

    @Test fun mixingClipsInsteadOfWrapping() {
        val a = shortArrayOf(30000, -30000, 100)
        val b = shortArrayOf(10000, -10000, 50)
        Mix.into(a, b, 3, 1f)
        assertEquals(32767.toShort(), a[0])
        assertEquals((-32768).toShort(), a[1])
        assertEquals(150.toShort(), a[2])
    }

    @Test fun elapsedLeavesOutPauses() {
        val s = RecState(phase = Phase.PAUSED, startedAt = 1_000, pausedTotal = 500, pausedAt = 4_000)
        assertEquals(2_500L, s.elapsed(10_000))
        val r = RecState(phase = Phase.RECORDING, startedAt = 1_000, pausedTotal = 500)
        assertEquals(8_500L, r.elapsed(10_000))
    }

    @Test fun clockFormat() {
        assertEquals("00:05", Rec.clock(5_400))
        assertEquals("1:02:03", Rec.clock(3_723_000))
    }
}
