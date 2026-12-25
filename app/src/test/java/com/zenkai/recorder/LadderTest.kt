package com.zenkai.recorder

import com.zenkai.recorder.rec.engine.Ladder
import com.zenkai.recorder.rec.engine.Pick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val AVC = "video/avc"
private const val HEVC = "video/hevc"

/** An encoder of a made-up phone. */
private class Fake(
    override val name: String, override val mime: String, override val hardware: Boolean = true,
    val maxLong: Int = 4096, val maxShort: Int = 4096, val maxFps: Int = 120, override val align: Pair<Int, Int> = 2 to 2,
    override val bitrates: IntRange = 1..160_000_000, override val modes: Set<Int> = setOf(Ladder.VBR, Ladder.CBR, Ladder.CQ),
    val refuses: Set<Pair<Int, Int>> = emptySet(), val decodesUpTo: Int = 4096, override val profile: Int = 8,
) : Ladder.Coder {
    override fun size(w: Int, h: Int) = maxOf(w, h) <= maxLong && minOf(w, h) <= maxShort && w % align.first == 0 && h % align.second == 0 && (w to h) !in refuses
    override fun topRate(w: Int, h: Int) = maxFps
    override fun decodes(w: Int, h: Int) = maxOf(w, h) <= decodesUpTo
}

class LadderTest {
    private fun want(mime: String = HEVC, w: Int = 1200, h: Int = 2670, fps: Int = 60, mode: Int = 0) = Ladder.Want(mime, w, h, fps, -1, mode, 1)
    private fun first(works: (Pick) -> Boolean, l: List<Pick>) = l.firstOrNull(works)

    @Test fun aGoodPhoneGetsExactlyWhatWasChosen() {
        val p = Ladder.rungs(want(), listOf(Fake("hevc", HEVC), Fake("avc", AVC))).first()
        assertEquals(listOf<Any>("hevc", 1200, 2670, 60, 160_000_000), listOf<Any>(p.codec, p.w, p.h, p.fps, p.bitrate))
    }

    @Test fun onlyH264At720x480And30() {
        val l = Ladder.rungs(want(), listOf(Fake("avc", AVC, maxLong = 720, maxShort = 480, maxFps = 30)))
        assertTrue(l.isNotEmpty())
        assertTrue(l.all { it.mime == AVC && maxOf(it.w, it.h) <= 720 && minOf(it.w, it.h) <= 480 && it.fps <= 30 })
    }

    @Test fun anEncoderThatRefuses1080x2520GetsASmallerPictureOfTheSameShape() {
        val p = Ladder.rungs(want(w = 1080, h = 2520), listOf(Fake("hevc", HEVC, refuses = setOf(1080 to 2520)))).first()
        assertTrue(p.w < 1080 && p.h < 2520)
        assertEquals(1080.0 / 2520, p.w.toDouble() / p.h, 0.01)
    }

    @Test fun anEncoderThatLiesAboutItsAbilitiesIsPassedBy() {
        val l = Ladder.rungs(want(), listOf(Fake("hevc", HEVC), Fake("avc", AVC)))
        // It lists the size and refuses it when started; H.264 above 1920 fails as well.
        val p = first({ it.mime == AVC && maxOf(it.w, it.h) <= 1600 }, l)
        assertNotNull(p)
        assertEquals(1600, maxOf(p!!.w, p.h))
        assertEquals(30, p.fps)
    }

    @Test fun theOrderOfTheRungs() {
        val l = Ladder.rungs(want(), listOf(Fake("hevc", HEVC), Fake("avc", AVC), Fake("soft", AVC, hardware = false)))
        assertEquals(listOf("hevc", "hevc", "avc"), l.take(3).map { it.codec })
        assertEquals(listOf(60, 30, 30), l.take(3).map { it.fps })
        assertEquals(0, l[1].profile)
        assertEquals(listOf(1920, 1600, 1280, 1024, 800, 720, 720), l.drop(3).map { maxOf(it.w, it.h) })
        assertEquals("soft", l.last().codec)
        assertEquals(2_000_000, l.last().bitrate)
    }

    @Test fun alignmentOf16() {
        val l = Ladder.rungs(want(), listOf(Fake("hevc", HEVC, align = 16 to 16), Fake("avc", AVC, align = 16 to 16)))
        assertTrue(l.isNotEmpty() && l.all { it.w % 16 == 0 && it.h % 16 == 0 })
    }

    @Test fun oddAlignmentStillGivesEvenSides() = assertTrue(Ladder.rungs(want(w = 1081, h = 2401), listOf(Fake("avc", AVC, align = 1 to 1))).all { it.w % 2 == 0 && it.h % 2 == 0 })

    @Test fun withoutConstantQualityTheModeIsVariable() = assertEquals(Ladder.VBR, Ladder.rungs(want(mode = 2), listOf(Fake("hevc", HEVC, modes = setOf(Ladder.VBR)))).first().mode)

    @Test fun without60FramesThereAre30() = assertEquals(30, Ladder.rungs(want(), listOf(Fake("hevc", HEVC, maxFps = 30))).first().fps)

    @Test fun onlyASoftwareEncoder() {
        val l = Ladder.rungs(want(), listOf(Fake("soft", AVC, hardware = false, maxLong = 2048, maxShort = 2048)))
        assertTrue(l.isNotEmpty() && l.all { it.codec == "soft" })
    }

    @Test fun aSizeThePhoneCannotPlayIsNotRecorded() = assertTrue(Ladder.rungs(want(), listOf(Fake("hevc", HEVC, decodesUpTo = 1920), Fake("avc", AVC, decodesUpTo = 1920))).all { maxOf(it.w, it.h) <= 1920 })

    @Test fun noRungIsTriedTwice() {
        val l = Ladder.rungs(want(AVC, 720, 1280, 30), listOf(Fake("avc", AVC)))
        assertEquals(l.size, l.distinct().size)
        assertFalse(l.drop(1).any { maxOf(it.w, it.h) > 1280 })
    }

    @Test fun landscapeStaysLandscape() = assertTrue(Ladder.rungs(want(w = 2670, h = 1200), listOf(Fake("avc", AVC))).all { it.w > it.h })

    @Test fun restartsAreLimited() {
        val r = Ladder.Restarts()
        assertTrue(r.allow(0) && r.allow(1000) && r.allow(2000))
        assertFalse(r.allow(3000))
        assertTrue(r.allow(40_000))
    }

    @Test fun safeRungsBlocksSilentDowngradesWhenDisallowed() {
        val coders = listOf(Fake("hevc", HEVC), Fake("avc", AVC), Fake("c2.android.avc.encoder", AVC, hardware = false))
        val restricted = Ladder.safeRungs(want(fps = 60), coders, allowQualityDowngrade = false)
        assertEquals(1, restricted.size)
        assertEquals("hevc", restricted.first().codec)
        assertEquals(60, restricted.first().fps)
        assertTrue(Ladder.isQualityDowngrade(restricted.first(), restricted.first().copy(fps = 30)))
        assertTrue(Ladder.isQualityDowngrade(restricted.first(), restricted.first().copy(w = 720)))
        assertTrue(Ladder.isQualityDowngrade(restricted.first(), restricted.first().copy(codec = "c2.android.avc.encoder")))
        assertFalse(Ladder.isQualityDowngrade(restricted.first(), restricted.first().copy(profile = 0)))
    }
}
