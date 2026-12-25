package com.zenkai.recorder

import com.zenkai.recorder.rec.engine.AudioLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Sound from one source laid onto the common time line. */
class AudioLineTest {
    private val rate = 48000
    private fun tone(from: Long, n: Int) = ShortArray(n) { (12000 * sin(2 * PI * 440 * (from + it) / rate)).toInt().toShort() }
    private fun maxStep(a: ShortArray) = (1 until a.size).maxOf { abs(a[it] - a[it - 1]) }

    @Test fun soundLandsAtTheTimeItWasHeard() {
        val l = AudioLine(rate, 1)
        l.push(ShortArray(1000) { 7 }, 1000, 5000)
        val out = ShortArray(2000)
        l.take(4500, 2000, out)
        assertEquals(0, out[499].toInt()); assertEquals(7, out[500].toInt()); assertEquals(7, out[1499].toInt()); assertEquals(0, out[1500].toInt())
    }

    @Test fun smallJitterOfTimeStampsMakesNoClicks() {
        val l = AudioLine(rate, 1)
        val out = ShortArray(48000)
        var pos = 0L
        for (i in 0 until 60) { l.push(tone(pos, 1024), 1024, pos + (if (i % 2 == 0) 90 else -90)); pos += 1024 }
        l.take(2000, 48000, out)
        assertTrue("${maxStep(out)}", maxStep(out) < 12000 * 2 * PI * 440 / rate * 1.1)
    }

    /** A source whose clock is 200 parts in a million off drifts 360 ms in half an hour if nobody corrects it. */
    @Test fun aDriftingClockStaysInPlaceWithoutClicks() {
        for (ppm in listOf(200, -200)) {
            val l = AudioLine(rate, 1)
            var src = 0L
            val out = ShortArray(1024)
            var worst = 0
            var last: Short? = null
            var step = 0
            while (src < rate * 1800L) {
                val at = src + src * ppm / 1_000_000
                l.push(tone(src, 1024), 1024, at)
                src += 1024
                worst = maxOf(worst, abs(l.end - (src + src * ppm / 1_000_000)).toInt())
                val from = l.end - 1024 * 3 - (l.end % 1024)
                if (from >= 4096 && src % (1024 * 50) == 0L) { l.take(from, 1024, out); step = maxOf(step, maxStep(out)) }
            }
            assertTrue("off by $worst frames", worst < rate / 100)
            assertTrue("$step", step < 12000 * 2 * PI * 440 / rate * 1.1)
        }
    }

    @Test fun aGapLongerThan40msIsSilenceOfTheSameLength() {
        val l = AudioLine(rate, 2)
        l.push(ShortArray(2048) { 5 }, 1024, 0)
        l.push(ShortArray(2048) { 5 }, 1024, 1024 + 4800)
        val out = ShortArray(2 * 8000)
        l.take(0, 8000, out)
        assertEquals(5, out[2047].toInt()); assertEquals(0, out[2048].toInt()); assertEquals(0, out[2 * (1024 + 4799)].toInt()); assertEquals(5, out[2 * (1024 + 4800)].toInt())
        assertEquals(1024L + 4800 + 1024, l.end)
    }

    @Test fun aLateReadDoesNotPushLaterSoundBack() {
        val l = AudioLine(rate, 1)
        l.push(ShortArray(9600) { 1 }, 9600, 0)
        l.push(ShortArray(4800) { 2 }, 4800, 4800)
        assertEquals(9600L, l.end)
    }

    @Test fun aSourceGoneForMinutesComesBackAtItsTime() {
        val l = AudioLine(rate, 1)
        l.push(ShortArray(1024) { 1 }, 1024, 0)
        l.push(ShortArray(1024) { 2 }, 1024, rate * 300L)
        val out = ShortArray(1024)
        l.take(rate * 300L, 1024, out)
        assertEquals(2, out[0].toInt())
    }
}
