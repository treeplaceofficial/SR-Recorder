package com.zenkai.recorder.media

import com.zenkai.recorder.rec.engine.MicMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZenkaiToolsTest {
    @Test
    fun `audio extractor selects all audio tracks and ignores video tracks`() {
        val indices = AudioExtractor.selectAudioTrackIndices(
            listOf("video/avc", "audio/mp4a-latm", "audio/mp4a-latm"),
        )
        assertEquals(listOf(1, 2), indices)
    }

    @Test
    fun `audio extractor returns empty list when recording has no audio`() {
        val indices = AudioExtractor.selectAudioTrackIndices(listOf("video/hevc"))
        assertTrue(indices.isEmpty())
    }

    @Test
    fun `mic meter reports silence on empty and zero buffers`() {
        val empty = MicMeter.measurePcm16(ShortArray(0))
        assertTrue(empty.silent)
        assertFalse(empty.clipping)
        assertEquals(0f, empty.normalized, 0.0001f)

        val zeros = MicMeter.measurePcm16(ShortArray(512))
        assertTrue(zeros.silent)
        assertFalse(zeros.clipping)
        assertEquals(MicMeter.MIN_DB, zeros.db, 0.01f)
    }

    @Test
    fun `mic meter reports healthy speech level without clipping`() {
        val samples = ShortArray(512) { if (it % 2 == 0) 4000 else -4000 }
        val level = MicMeter.measurePcm16(samples)
        assertFalse(level.silent)
        assertFalse(level.clipping)
        assertTrue(level.normalized in 0.5f..0.85f)
        assertTrue(level.db in -25f..-15f)
    }

    @Test
    fun `mic meter detects clipping near full scale`() {
        val samples = ShortArray(256) { if (it % 2 == 0) 32500 else -32500 }
        val level = MicMeter.measurePcm16(samples)
        assertFalse(level.silent)
        assertTrue(level.clipping)
        assertTrue(level.normalized > 0.95f)
    }
}
