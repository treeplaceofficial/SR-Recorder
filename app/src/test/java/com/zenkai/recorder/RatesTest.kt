package com.zenkai.recorder

import com.zenkai.recorder.rec.engine.FpsMeter
import com.zenkai.recorder.rec.engine.Pacer
import com.zenkai.recorder.rec.engine.Rates
import com.zenkai.recorder.rec.engine.TimeGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The list of frame rates on made-up screens. */
class RatesListTest {
    private fun open(modes: List<Float>, measured: Int = 0, enc: Int = 1000) = Rates.list(modes, measured, enc).filter { it.why == Rates.Why.OK }.map { it.fps }
    private fun beyond(modes: List<Float>, measured: Int = 0) = Rates.list(modes, measured, 1000).filter { it.why == Rates.Why.SCREEN }.map { it.fps }

    @Test fun screen60() {
        assertEquals(listOf(60, 50, 48, 30, 25, 24, 15), open(listOf(60f)))
        assertEquals(listOf(72, 90, 96, 100, 120, 144, 160, 165, 180, 240), beyond(listOf(60f)))
    }
    @Test fun screen60And75() = assertEquals(listOf(75, 72, 60, 50), open(listOf(60f, 75f)).take(4))
    @Test fun screen90() = assertEquals(listOf(90, 72, 60), open(listOf(60f, 90f)).take(3))
    @Test fun screen120() {
        assertEquals(listOf(120, 100, 96, 90), open(listOf(60f, 90f, 120.00001f)).take(4))
        assertEquals(listOf(144, 160, 165, 180, 240), beyond(listOf(60f, 120f)))
    }
    @Test fun screen120And125() = assertEquals(listOf(125, 120, 100), open(listOf(120f, 125f)).take(3))
    @Test fun screen144() = assertEquals(listOf(144, 120), open(listOf(60f, 144f)).take(2))
    @Test fun screen165() = assertEquals(listOf(165, 160, 144), open(listOf(60f, 165f)).take(3))
    @Test fun screen240() { assertEquals(240, open(listOf(240f)).first()); assertTrue(beyond(listOf(240f)).isEmpty()) }
    @Test fun aRateNobodyPlannedForGetsItsOwnLine() = assertTrue(123 in open(listOf(60f, 123.2f, 144f)))
    @Test fun aFasterMeasurementIsTheCeiling() {
        assertEquals(75, Rates.ceiling(listOf(60f), 75))
        assertEquals(listOf(75, 72, 60), open(listOf(60f), 75).take(3))
    }
    @Test fun aMeasurementWithinAHertzChangesNothing() = assertEquals(60, Rates.ceiling(listOf(60f), 61))
    @Test fun fractionalRatesAreRounded() = assertEquals(listOf(60, 50), open(listOf(59.94f)).take(2))
    @Test fun whatTheEncoderCannotHoldSaysEncoderNotScreen() {
        val l = Rates.list(listOf(120f), 0, 60)
        assertEquals(60, l.first().fps)
        assertEquals(setOf(72, 90, 96, 100, 120), l.filter { it.why == Rates.Why.ENCODER }.map { it.fps }.toSet())
        assertEquals(setOf(144, 160, 165, 180, 240), l.filter { it.why == Rates.Why.SCREEN }.map { it.fps }.toSet())
    }
}

class TimeGridTest {
    @Test fun noTwoFramesAreCloserThanTheRateAllows() {
        val g = TimeGrid(120)
        val r = Random(1)
        val out = LongArray(5000) { g.place(it * 8333L + it / 3 + r.nextLong(-4000, 4000) + 10_000) }
        assertTrue(out.toList().zipWithNext().all { (a, b) -> b - a >= 8333 })
        assertTrue("no lag", out.last() - (4999 * 8333L + 1666 + 10_000) < 20_000)
    }
    @Test fun aSlowerGameKeepsItsOwnRate() {
        val g = TimeGrid(120)
        val out = List(600) { g.place(it * 16_667L) }
        assertTrue(out.zipWithNext().all { (a, b) -> b - a in 16_600..16_700 })
    }
    @Test fun aBusySlotMovesTheFrameToTheNext() {
        val g = TimeGrid(100)
        assertEquals(listOf(0L, 10_000L, 20_000L), listOf(g.place(0), g.place(3_000), g.place(20_000)))
    }
    @Test fun framesFasterThanTheRateAreRefusedBeforeTheyPileUp() {
        val g = TimeGrid(60)
        val kept = (0 until 1200).count { g.admit(it * 8333L) }
        assertEquals(600, kept, 2)
    }
    private fun assertEquals(want: Int, got: Int, by: Int) = assertTrue("$got", kotlin.math.abs(want - got) <= by)
}

class PacerTest {
    /** Runs the strict grid: [frames] are the screen's frame times; the timer looks every 4 ms. */
    private fun run(fps: Int, seconds: Int, frames: List<Long>): List<Pair<Long, Boolean>> {
        val p = Pacer(fps)
        val out = ArrayList<Pair<Long, Boolean>>()
        val it = frames.iterator()
        var next = if (it.hasNext()) it.next() else Long.MAX_VALUE
        var now = 0L
        while (now <= seconds * 1_000_000L) {
            while (next <= now - 2000) {
                p.before(now) { s -> out += s to false }
                p.frame(next, { s -> out += s to false }) { s -> out += s to true }
                next = if (it.hasNext()) it.next() else Long.MAX_VALUE
            }
            p.tick(now) { s -> out += s to false }
            now += 1000
        }
        p.finish(seconds * 1_000_000L) { s -> out += s to false }
        return out
    }

    @Test fun aStillScreenGetsEveryFrame() {
        val out = run(120, 60, listOf(0L))
        assertTrue("${out.size}", out.size in 7198..7202)
        assertEquals(1, out.count { it.second })
        assertTrue(out.map { it.first }.zipWithNext().all { (a, b) -> b == a + 1 })
    }
    @Test fun aGameWithAJitterFillsEachSlotOnce() {
        val r = Random(3)
        for (fps in listOf(60, 120, 144)) {
            val out = run(fps, 20, List(20 * 120) { it * 8333L + r.nextLong(0, 5000) })
            assertTrue(out.map { it.first }.zipWithNext().all { (a, b) -> b == a + 1 })
            assertTrue("$fps ${out.size}", kotlin.math.abs(out.size - 20 * fps) <= 2)
        }
    }
    @Test fun aLateFrameIsStillPlacedAndNotLost() {
        val p = Pacer(240)
        val out = ArrayList<Pair<Long, Boolean>>()
        // Every frame reaches us 30 ms after it was shown.
        for (i in 0 until 240) { val t = i * 8333L; p.tick(t + 30_000) { s -> out += s to false }; p.frame(t, { s -> out += s to false }) { s -> out += s to true } }
        assertEquals(240, out.count { it.second })
    }
    @Test fun aPhoneThatCannotKeepUpSkipsInsteadOfFallingBehindForever() {
        val p = Pacer(120)
        p.frame(0, {}) {}
        var n = 0
        p.tick(60_000_000) { n++ }
        assertTrue("$n", n in 1..120)
        assertTrue(p.missed > 6000)
    }
    @Test fun slotTimesDoNotDrift() = assertEquals(60_000_000L, Pacer(144).time(144L * 60))
}

class FpsMeterTest {
    @Test fun neverShowsMoreThanTheGridHolds() {
        val m = FpsMeter(120)
        for (i in 0 until 1200) { m.frame(i * 1_000_000L / 120, true); if (i > 120) assertTrue(m.live(i * 1_000_000L / 120) <= 120) }
        assertEquals(120, m.live(10_000_000))
    }
    @Test fun aStillScreenShowsZeroNotTheLastNumber() {
        val m = FpsMeter(60)
        for (i in 0 until 180) m.frame(i * 1_000_000L / 60, true)
        assertEquals(0, m.live(9_000_000))
    }
    @Test fun tellsWhatTheScreenGave() {
        val m = FpsMeter(120)
        for (s in 0 until 10) for (i in 0 until (if (s < 7) 60 else 30)) m.frame(s * 1_000_000L + i * (if (s < 7) 16_666L else 33_333L), true)
        val r = m.summary(10_000_000)
        assertEquals(60, r.usual)
        assertEquals(30, r.min)
        assertEquals(70, r.near60)
        assertEquals(30, r.near30)
        assertEquals(51.0, r.avg, 0.5)
    }
    @Test fun repeatsAreCountedApart() {
        val m = FpsMeter(100)
        for (i in 0 until 1000) m.frame(i * 10_000L, i % 4 != 0)
        assertEquals(25.0, m.summary(10_000_000).repeats, 0.1)
        assertEquals(75, m.live(10_000_000))
    }
    @Test fun nothingRecordedGivesNoNonsense() { val r = FpsMeter(60).summary(0); assertEquals(0, r.usual); assertFalse(r.avg.isNaN()) }
}

class MeasuredRateTest {
    private fun ticks(hz: Double, n: Int) = List(n) { (it * 1e9 / hz).toLong() }
    @Test fun evenTicksGiveTheirRate() { org.junit.Assert.assertEquals(120, com.zenkai.recorder.rec.engine.Rates.measured(ticks(120.0, 121))) }
    @Test fun aFewLateFramesDoNotLowerIt() {
        val t = ticks(120.0, 121).filterIndexed { i, _ -> i % 9 != 4 }
        org.junit.Assert.assertEquals(120, com.zenkai.recorder.rec.engine.Rates.measured(t))
    }
    @Test fun tooFewTicksGiveNothing() { org.junit.Assert.assertEquals(0, com.zenkai.recorder.rec.engine.Rates.measured(ticks(60.0, 10))) }
}
