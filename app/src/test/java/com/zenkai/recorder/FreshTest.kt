package com.zenkai.recorder

import com.zenkai.recorder.rec.engine.AudioLine
import com.zenkai.recorder.rec.engine.Repeats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FreshTest {
    private fun fresh(vararg ms: Double): List<Boolean> { val r = Repeats(); return ms.map { r.fresh((it * 1000).toLong()) } }

    @Test fun theEncodersOwnRepeatsAreNotNew() = assertEquals(listOf(true, false, false), fresh(0.0, 100.0, 200.0))
    @Test fun theFirstPictureAfterAStillScreenIsNew() = assertEquals(listOf(true, false, true, true), fresh(0.0, 100.0, 6533.0, 9000.0))
    @Test fun aSmoothPictureIsNew() = assertTrue(fresh(0.0, 16.7, 33.3, 50.0).all { it })

    /** The encoder repeats a picture ten times at most: what goes on after that every 100 ms is a slow game. */
    @Test fun aSteadyTenFramesASecondIsNotStill() {
        val r = Repeats()
        val f = List(100) { r.fresh(it * 100_000L) }
        assertTrue(f.drop(12).all { it })
    }
}

class CatchUpTest {
    private val rate = 48000
    @Test fun aLittleLateIsLeftAlone() = assertEquals(1000L, AudioLine.catchUp(1000, 1000L + rate, rate))
    /** What is older than the line keeps is lost anyway: the track goes on near the present and stays with the picture. */
    @Test fun farBehindJumpsNearThePresent() {
        val now = 60L * rate
        val to = AudioLine.catchUp(10L * rate, now, rate)
        assertTrue(now - to in rate / 4..rate)
    }
}

class EncoderRateTest {
    /** A few frames are a slow encoder, not one that did not start. */
    @Test fun aSlowEncoderIsNotADeadOne() = assertEquals(2, com.zenkai.recorder.rec.engine.EncoderTest.rate(5, 1.34))
    @Test fun lessThanOneFrameASecondStillCounts() = assertEquals(1, com.zenkai.recorder.rec.engine.EncoderTest.rate(2, 3.0))
    @Test fun oneFrameSaysNothing() = assertEquals(0, com.zenkai.recorder.rec.engine.EncoderTest.rate(1, 0.0))
    @Test fun aNormalRunIsMeasured() = assertEquals(60, com.zenkai.recorder.rec.engine.EncoderTest.rate(61, 1.0))
}
