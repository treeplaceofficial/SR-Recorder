package com.zenkai.recorder

import com.zenkai.recorder.core.Prefs
import com.zenkai.recorder.core.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefsTest {
    @Test fun savingSpaceIsSmallAndSlow() {
        val p = Settings.profile(Prefs(bitrate = 90_000), 4)
        assertEquals(4, p.profile); assertEquals(720, p.resolution); assertEquals(30, p.fps); assertEquals(0, p.bitrate); assertTrue(p.codecAuto)
    }

    /** 1.4.1 lowered the bitrate by itself; 1.2 wrote "off" for everybody. The switch starts as 1.4.1 worked, then the person's word counts. */
    @Test fun heatSwitchStartsOnThenStaysAsChosen() {
        assertTrue(Settings.migrated(Prefs(version = 3, heatSave = false), light = false).heatSave)
        assertTrue(Settings.migrated(Prefs(version = 4, heatSave = false), light = false).heatSave)
        assertFalse(Settings.migrated(Prefs(version = 5, heatSave = false), light = false).heatSave)
    }

    @Test fun updateKeepsWhatWasChosen() {
        val p = Settings.migrated(Prefs(version = 3, fps = 90, micDevice = "15:bottom", favs = setOf("a.mp4"), libSort = 2), light = true)
        assertEquals(90, p.fps); assertEquals("15:bottom", p.micDevice); assertEquals(setOf("a.mp4"), p.favs); assertEquals(2, p.libSort)
    }

    @Test fun aSmallPhoneStartsLighter() {
        val p = Settings.migrated(Prefs(), light = true)
        assertEquals(720, p.resolution); assertEquals(30, p.fps)
    }
}
