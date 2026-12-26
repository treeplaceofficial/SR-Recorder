package com.zenkai.recorder

import com.zenkai.recorder.rec.engine.SampleQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SampleQueueTest {
    private fun video(pts: Long, size: Int, key: Boolean = false) =
        SampleQueue.Item(kind = 0, data = ByteArray(size), ptsUs = pts, flags = 0, isVideo = true, isKeyFrame = key)

    private fun audio(pts: Long, size: Int) =
        SampleQueue.Item(kind = 1, data = ByteArray(size), ptsUs = pts, flags = 0, isVideo = false, isKeyFrame = false)

    @Test
    fun fifoOrderAndDrainOnClose() {
        val q = SampleQueue(maxBytes = 1024, maxItems = 10)
        assertTrue(q.offer(video(100, 100, key = true)))
        assertTrue(q.offer(audio(110, 50)))
        assertTrue(q.offer(video(120, 100, key = false)))
        q.close()
        assertFalse(q.offer(video(130, 100, key = false)))

        assertEquals(100L, q.take()?.ptsUs)
        assertEquals(110L, q.take()?.ptsUs)
        assertEquals(120L, q.take()?.ptsUs)
        assertNull(q.take())
        assertEquals(0L, q.sizeBytes)
        assertEquals(0L, q.droppedVideoSamples)
    }

    @Test
    fun overflowDropsOldestNonKeyVideoAndPreservesAudioAndKeyFrames() {
        var nowMs = 0L
        val overflows = AtomicInteger(0)
        val q = SampleQueue(
            maxBytes = 300,
            maxItems = 10,
            overflowIntervalMs = 3_000L,
            clockMs = { nowMs },
            onOverflow = { overflows.incrementAndGet() },
        )
        assertTrue(q.offer(video(10, 100, key = true)))
        assertTrue(q.offer(video(20, 100, key = false)))
        assertTrue(q.offer(audio(25, 50)))
        // Adding 100B exceeds 300B -> must evict non-keyframe (pts=20), NOT audio (pts=25) or keyframe (pts=10).
        assertTrue(q.offer(video(30, 100, key = false)))
        // Second overflow within 3s window -> callback is rate-limited.
        nowMs = 1_000L
        assertTrue(q.offer(video(40, 100, key = false)))
        // Overflow after 3s window -> callback fires again.
        nowMs = 4_000L
        assertTrue(q.offer(video(50, 100, key = false)))

        assertEquals(2, overflows.get())
        assertEquals(3L, q.droppedVideoSamples)
        q.close()

        val drained = buildList {
            while (true) {
                val it = q.take() ?: break
                add(it)
            }
        }
        assertTrue("KeyFrame must survive", drained.any { it.ptsUs == 10L && it.isKeyFrame })
        assertTrue("Audio must never be dropped", drained.any { it.ptsUs == 25L && !it.isVideo })
        assertTrue("Latest video frame must be present", drained.any { it.ptsUs == 50L })
    }

    @Test
    fun hardMemoryAndItemCeilingEnforcedUnderAudioOnlyFlood() {
        val q = SampleQueue(maxBytes = 200, maxItems = 3)
        for (i in 1..20) {
            assertTrue(q.offer(audio(pts = i * 20L, size = 80)))
            assertTrue("sizeBytes ${q.sizeBytes} exceeded maxBytes 200", q.sizeBytes <= 200L)
            assertTrue("sizeItems ${q.sizeItems} exceeded maxItems 3", q.sizeItems <= 3)
        }
        assertTrue("Expected oldest audio eviction under hard cap", q.droppedAudioSamples > 0L)
        assertTrue("Peak bytes ${q.peakBytes} exceeded maxBytes 200", q.peakBytes <= 200L)
    }

    @Test
    fun hardMemoryCeilingEnforcedUnderKeyframeFloodAndOversizedSample() {
        val q = SampleQueue(maxBytes = 250, maxItems = 4)
        // Oversized single sample must be rejected without breaching maxBytes.
        assertFalse(q.offer(video(pts = 1L, size = 300, key = true)))
        assertEquals(0L, q.sizeBytes)
        assertEquals(1L, q.droppedVideoSamples)

        // Keyframe flood must evict oldest keyframes to stay strictly within maxBytes & maxItems.
        for (i in 1..15) {
            assertTrue(q.offer(video(pts = i * 100L, size = 100, key = true)))
            assertTrue("sizeBytes ${q.sizeBytes} exceeded 250", q.sizeBytes <= 250L)
            assertTrue("sizeItems ${q.sizeItems} exceeded 4", q.sizeItems <= 4)
        }
        assertTrue(q.peakBytes <= 250L)
    }
}
