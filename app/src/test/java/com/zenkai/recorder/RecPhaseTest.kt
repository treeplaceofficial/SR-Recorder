package com.zenkai.recorder

import com.zenkai.recorder.rec.Phase
import com.zenkai.recorder.rec.RecState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecPhaseTest {
    @Test
    fun onlyIdleCanStartNewSession() {
        for (p in Phase.entries) {
            val s = RecState(phase = p)
            if (p == Phase.IDLE) {
                assertTrue("IDLE should allow start", s.canStart)
                assertFalse("IDLE should not be busy", s.busy)
            } else {
                assertFalse("$p must block starting a second session", s.canStart)
                assertTrue("$p must be busy", s.busy)
            }
        }
    }

    @Test
    fun finalizingCoversStoppingAndFinalizingOnly() {
        assertTrue(RecState(phase = Phase.STOPPING).finalizing)
        assertTrue(RecState(phase = Phase.FINALIZING).finalizing)
        assertFalse(RecState(phase = Phase.RECORDING).finalizing)
        assertFalse(RecState(phase = Phase.RECOVERING).finalizing)
        assertFalse(RecState(phase = Phase.IDLE).finalizing)
    }

    @Test
    fun recordingCoversRecordingAndPausedOnly() {
        assertTrue(RecState(phase = Phase.RECORDING).recording)
        assertTrue(RecState(phase = Phase.PAUSED).recording)
        assertFalse(RecState(phase = Phase.FINALIZING).recording)
        assertFalse(RecState(phase = Phase.RECOVERING).recording)
        assertFalse(RecState(phase = Phase.IDLE).recording)
    }

    @Test
    fun elapsedExcludesPausedDuration() {
        val active = RecState(phase = Phase.RECORDING, startedAt = 1000L, pausedTotal = 500L, pausedAt = 0L)
        assertEquals(2500L, active.elapsed(now = 4000L))

        val paused = RecState(phase = Phase.PAUSED, startedAt = 1000L, pausedTotal = 500L, pausedAt = 3500L)
        assertEquals(2000L, paused.elapsed(now = 9000L))
    }
}
