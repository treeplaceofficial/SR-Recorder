package com.zenkai.recorder

import com.zenkai.recorder.media.Merger
import com.zenkai.recorder.media.Trimmer
import com.zenkai.recorder.rec.engine.Mix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioEditorSafetyTest {
    @Test
    fun trimmerPreservesSecondAudioTrack() {
        val mimes = listOf("video/hevc", "audio/mp4a-latm", "audio/mp4a-latm")
        assertEquals(listOf(0, 1, 2), Trimmer.selectTrackIndices(mimes))
    }

    @Test
    fun trimmerKeepsSingleVideoAndAllAudioSkippingUnknownTracks() {
        val mimes = listOf("application/octet-stream", "audio/mp4a-latm", "video/avc", "video/avc", "audio/mp4a-latm")
        assertEquals(listOf(1, 2, 4), Trimmer.selectTrackIndices(mimes))
    }

    @Test
    fun mergerMapsSwappedTrackOrderByKind() {
        // First clip had video=0, audio0=1, audio1=2; second clip has audio0, audio1, video.
        val mimesClip2 = listOf("audio/mp4a-latm", "audio/mp4a-latm", "video/hevc")
        val mapped = Merger.mapTracksByKind(mimesClip2, videoOutId = 0, audioOutIds = listOf(1, 2))
        assertEquals(mapOf(0 to 1, 1 to 2, 2 to 0), mapped)
    }

    @Test
    fun softMixPassesThroughBelowKneeAndSoftLimitsPeaks() {
        val a = shortArrayOf(1000, -1000, 28000, 30000, -30000)
        val b = shortArrayOf(500, -500, 0, 20000, -20000)
        Mix.softInto(a, b, a.size, 1f)
        // Below knee (±28000): exact linear sum.
        assertEquals(1500.toShort(), a[0])
        assertEquals((-1500).toShort(), a[1])
        assertEquals(28000.toShort(), a[2])
        // Above knee (sum = ±50000): smoothly limited strictly between knee and full scale (no hard flat clip at 32767).
        assertTrue("Expected soft-limited peak between 28000 and 32767, got ${a[3]}", a[3] in 28001..32766)
        assertTrue("Expected symmetric negative soft-limited peak, got ${a[4]}", a[4] in -32766..-28001)
        assertEquals((-a[3]).toShort(), a[4])
    }

    @Test
    fun mergerFrameStepAdaptsTo30_60_120FpsAndFallbacks() {
        // 30 FPS observed deltas
        assertEquals(33_333L, Merger.estimateFrameStepUs(listOf(33_330L, 33_333L, 33_340L)))
        // 60 FPS observed deltas
        assertEquals(16_667L, Merger.estimateFrameStepUs(listOf(16_660L, 16_667L, 16_670L, 50_000L, 16_666L)))
        // 120 FPS observed deltas
        assertEquals(8_333L, Merger.estimateFrameStepUs(listOf(8_330L, 8_333L, 8_340L)))
        // Empty deltas fall back to format FPS
        assertEquals(16_666L, Merger.estimateFrameStepUs(emptyList(), formatFps = 60))
        assertEquals(8_333L, Merger.estimateFrameStepUs(emptyList(), formatFps = 120))
        // Outliers filtered out; fallback to 30 FPS default when both empty and formatFps=0
        assertEquals(33_333L, Merger.estimateFrameStepUs(listOf(100L, 500_000L), formatFps = 0))
    }
}
