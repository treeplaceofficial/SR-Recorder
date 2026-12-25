package com.zenkai.recorder

import com.zenkai.recorder.rec.Journal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reports that 1.2.1 and 1.2.2 kept in their own form are read as the present ones. */
class OldReportTest {
    private fun ev(code: String, vararg a: Any, ms: Long = 0) = Journal.Event(ms, code, a.map { it.toString() })
    private val set = mapOf("app" to "1.2.2", "w" to "1200", "h" to "2670", "fps" to "120", "codec" to "H.265", "encoder" to "c2.qti.hevc.encoder",
        "bitrate" to "60000000", "mode" to "2", "engine" to "0", "sound" to "3", "cfr" to "true", "safe" to "false", "ceiling" to "120")

    @Test fun settingsKeepTheirMeaning() {
        val s = Journal.old(set, emptyList(), "user").settings
        assertEquals("1200×2670", s["size"])
        assertEquals("CBR", s["mode"])
        assertEquals("3", s["audio"])
        assertEquals("1", s["cfr"])
        assertEquals("0", s["safe"])
        assertEquals("120", s["hz"])
    }

    @Test fun eventsGetThePresentNames() {
        val j = Journal.old(set, listOf(ev("pause", ms = 5_000), ev("heat_low", 60, 36), ev("mic_busy"), ev("part_end", 2), ev("part_start", 2)), "heat")
        assertEquals(listOf("pause", "heat_down", "mic_silent", "part", "stop"), j.events.map { it.code })
        assertEquals(5_000L, j.events[0].ms)
        assertEquals(36.0, j.lowered()!!, 0.0)
        assertEquals(listOf("hot"), j.events.last().args)
    }

    @Test fun frameStatisticsBecomeShares() {
        // 59.4 on average, lowest 41; seconds: 0 still, 1 near 30, 9 near 60; 25.0 % repeats.
        val j = Journal.old(set, listOf(ev("fps_stats", 594, 41, 0, 1, 9, 0, 0, 0, 250)), "user")
        assertEquals(listOf("59.4", "41", "60", "10", "90", "0", "0", "0"), j.events.first { it.code == "rates" }.args)
        assertEquals("25.0", j.repeats())
    }

    @Test fun aRecordingCutOffHasNoEnd() {
        assertTrue(Journal.old(set, emptyList(), "").events.isEmpty())
    }
}
