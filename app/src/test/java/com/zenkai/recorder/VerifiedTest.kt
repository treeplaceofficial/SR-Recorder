package com.zenkai.recorder

import com.zenkai.recorder.core.Scrub
import com.zenkai.recorder.rec.engine.Verified
import com.zenkai.recorder.rec.engine.Verified.Mark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VerifiedTest {
    private val v = Verified(listOf(
        Verified.Run("video/hevc", 1200, 2670, 92), Verified.Run("video/hevc", 1080, 2402, 118), Verified.Run("video/hevc", 720, 1602, 240),
        Verified.Run("video/avc", 1200, 2670, 40), Verified.Run("video/avc", 1080, 2402, 58), Verified.Run("video/avc", 720, 1602, 130),
        Verified.Run("video/av01", 1200, 2670, 0),
    ))

    @Test fun survivesBeingStored() = assertEquals(v.runs, Verified.parse(v.text()).runs)
    @Test fun rubbishGivesAnEmptyResult() = assertTrue(Verified.parse("a;b:c;1:2").runs.isEmpty())

    @Test fun marks() {
        assertEquals(Mark.OK, v.mark("video/hevc", 1200, 2670, 60))
        assertEquals(Mark.NO, v.mark("video/hevc", 1200, 2670, 120))
        assertEquals(Mark.UNKNOWN, v.mark("video/hevc", 2160, 4800, 30))
        assertEquals(Mark.UNKNOWN, Verified(emptyList()).mark("video/avc", 720, 1280, 30))
        assertEquals("what did not start does not work", Mark.NO, v.mark("video/av01", 1200, 2670, 30))
    }

    @Test fun aSmallerPictureIsAtLeastAsEasyAsATestedLargerOne() = assertEquals(Mark.OK, v.mark("video/hevc", 900, 2002, 60))
    @Test fun turnedSidewaysIsTheSame() = assertEquals(Mark.OK, v.mark("video/hevc", 2670, 1200, 60))
    @Test fun justUnderTheRateStillHolds() = assertEquals(Mark.OK, v.mark("video/avc", 1080, 2402, 60))

    @Test fun theSteadiestStepHasRoomToSpare() {
        val s = v.steady()!!
        // H.264 opens everywhere; 720p has twice the needed speed, 1080p has none.
        assertEquals(listOf<Any>("video/avc", 720, 60), listOf<Any>(s.mime, s.short, s.fps))
    }
    @Test fun aSlowPhoneGets30() = assertEquals(30, Verified(listOf(Verified.Run("video/avc", 720, 1600, 48))).steady()!!.fps)
    @Test fun nothingTestedNothingPromised() = assertNull(Verified(emptyList()).steady())

    @Test fun theBestRateForMaximum() {
        assertEquals(90, v.top("video/hevc", 1200, 2670, listOf(120, 90, 60, 30)))
        assertNull(v.top("video/hevc", 2160, 4800, listOf(120, 60)))
    }
}

class ScrubTest {
    @Test fun noFileNamesNoPathsNoAddresses() {
        val t = Scrub.text("open failed: /storage/emulated/0/Movies/Zenkai/Моя запись.mp4: EACCES (content://media/external/video/12) user@mail.ru /data/user/0/x.txt")
        for (bad in listOf("Movies", "Моя", "запись", "content://media", "user@", "x.txt")) assertFalse(bad + " in " + t, t.contains(bad))
        assertTrue(t.contains("EACCES") && t.startsWith("open failed"))
    }
    @Test fun codeLinesStay() {
        val s = "at com.zenkai.recorder.rec.engine.CodecEngine.prepare(CodecEngine.kt:120)"
        assertEquals(s, Scrub.text(s))
    }
}

class ManifestTest {
    private val xml = java.io.File("src/main/AndroidManifest.xml").readText()
    private val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(java.io.File("src/main/AndroidManifest.xml"))
    private fun all(tag: String) = doc.getElementsByTagName(tag).let { l -> List(l.length) { l.item(it) as org.w3c.dom.Element } }

    @Test fun noBackgroundNetworkStateOrForbiddenPermissions() {
        val asked = all("uses-permission").filter { it.getAttribute("tools:node") != "remove" }.map { it.getAttribute("android:name") }
        assertFalse(asked.any { it.endsWith(".ACCESS_NETWORK_STATE") || it.endsWith(".ACCESS_WIFI_STATE") || it.endsWith(".QUERY_ALL_PACKAGES") })
        assertTrue("the libraries' own one is taken out", all("uses-permission").any { it.getAttribute("android:name").endsWith(".ACCESS_NETWORK_STATE") && it.getAttribute("tools:node") == "remove" })
    }

    @Test fun onlyLauncherIconsAndTilesAreOpenToOthers() {
        for (tag in listOf("activity", "activity-alias", "service", "receiver", "provider")) for (e in all(tag)) {
            if (e.getAttribute("android:exported") != "true") continue
            val name = e.getAttribute("android:name")
            val launcher = tag == "activity-alias" && e.textContent != null && e.getElementsByTagName("category").length > 0
            val tile = e.getAttribute("android:permission") == "android.permission.BIND_QUICK_SETTINGS_TILE"
            assertTrue(name, launcher || tile || name == ".ui.MainActivity")
        }
    }

    @Test fun theBackupHoldsOnlySettings() {
        for (f in listOf("backup_rules", "data_rules")) {
            val d = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(java.io.File("src/main/res/xml/$f.xml"))
            val l = d.getElementsByTagName("include")
            assertTrue(l.length > 0)
            for (i in 0 until l.length) assertEquals("datastore/", (l.item(i) as org.w3c.dom.Element).getAttribute("path"))
        }
    }
}

class HintsTest {
    /** Every setting says in a line what it gives and what it costs. */
    @Test fun everySettingHasItsLine() {
        val src = java.io.File("src/main/java/com/zenkai/recorder/ui/settings/SettingsScreen.kt").readText()
        val starts = Regex("(ChoiceRow|SliderRow|SwitchRow|ItemRow)\\(Icons").findAll(src).map { it.range.first }.toList()
        assertTrue(starts.size > 45)
        val bare = starts.mapIndexedNotNull { i, s ->
            val call = src.substring(s, (starts.getOrNull(i + 1) ?: src.length))
            val title = Regex("R\\.string\\.(\\w+)").find(call)!!.groupValues[1]
            val told = Regex("hint = |R\\.string\\.\\w+_(sub|hint|note|none|tip|on|off|honest|only_video)\\b").containsMatchIn(call.lines().take(6).joinToString("\n"))
            if (told) null else title
        }
        assertEquals(emptyList<String>(), bare)
    }
}

class NoticeTest {
    private fun j(vararg e: com.zenkai.recorder.rec.Journal.Event) = com.zenkai.recorder.rec.Journal(emptyMap(), e.toList())
    private fun e(code: String, vararg a: String) = com.zenkai.recorder.rec.Journal.Event(0, code, a.toList())

    @Test fun repeatsAreWorthALineOnlyAboveTwoPercent() {
        assertNull(j(e("repeats", "2.0", "0")).repeats())
        assertEquals("3.4", j(e("repeats", "3.4", "1")).repeats())
    }
    @Test fun theLowestBitrateIsTold() {
        assertNull(j(e("start")).lowered())
        assertEquals(40.0, j(e("heat_down", "64"), e("heat_down", "40"), e("heat_up", "64")).lowered()!!, 0.0)
    }
}
