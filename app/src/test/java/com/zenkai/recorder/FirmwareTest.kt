package com.zenkai.recorder

import com.zenkai.recorder.core.Firmware
import com.zenkai.recorder.core.Firmware.Kind
import com.zenkai.recorder.core.Firmware.Signs
import com.zenkai.recorder.core.Firmware.Sure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirmwareTest {
    private fun signs(vararg pkg: String, props: Map<String, String> = emptyMap(), maker: String = "x", brand: String = maker) = Signs(pkg.toSet(), props, maker, brand)

    private fun check(s: Signs, id: String, version: String, sure: Sure = Sure.YES, label: String? = null) {
        val f = Firmware.detect(s)
        assertEquals(id, f.entry.id)
        assertEquals(version, f.version)
        assertEquals(sure, f.sure)
        if (label != null) assertEquals(label, f.label)
    }

    @Test fun hyperOs() = check(signs("com.miui.securitycenter", props = mapOf("ro.mi.os.version.name" to "OS3.0", "ro.miui.ui.version.name" to "V816"), maker = "Xiaomi"), "xiaomi", "3", label = "HyperOS 3")
    @Test fun miui() = check(signs(props = mapOf("ro.miui.ui.version.name" to "V140"), maker = "Xiaomi"), "xiaomi", "14", label = "MIUI 14")
    @Test fun xiaomiByItsAppAlone() = check(signs("com.miui.securitycenter", maker = "Xiaomi"), "xiaomi", "")
    @Test fun colorOs() = check(signs("com.oplus.battery", props = mapOf("ro.build.version.oplusrom" to "V15.0.1"), maker = "OPPO"), "oplus", "15.0.1", label = "ColorOS 15.0.1")
    @Test fun oxygenOs() = check(signs(props = mapOf("ro.build.version.oplusrom" to "V15.0.0"), maker = "OnePlus"), "oplus", "15.0.0", label = "OxygenOS 15.0.0")
    @Test fun realmeUi() = check(signs("com.coloros.safecenter", maker = "realme"), "oplus", "", label = "realme UI")
    @Test fun oneUi() = check(signs("com.samsung.android.lool", props = mapOf("ro.build.version.oneui" to "80500"), maker = "samsung"), "samsung", "8.5", label = "One UI 8.5")
    @Test fun vivo() = check(signs("com.iqoo.secure", props = mapOf("ro.vivo.os.version" to "16.0"), maker = "vivo"), "vivo", "16.0")
    @Test fun magicOs() = check(signs("com.hihonor.systemmanager", props = mapOf("ro.build.version.magic" to "9.0"), maker = "HONOR"), "huawei", "9.0", label = "MagicOS 9.0")
    @Test fun emui() = check(signs("com.huawei.systemmanager", props = mapOf("ro.build.version.emui" to "EmotionUI_12.0.0"), maker = "HUAWEI"), "huawei", "12.0.0", label = "EMUI 12.0.0")
    @Test fun harmony() = check(signs(props = mapOf("hw_sc.build.platform.version" to "4.2.0", "ro.build.version.emui" to "EmotionUI_14.2.0"), maker = "HUAWEI"), "huawei", "4.2.0", label = "HarmonyOS 4.2.0")
    @Test fun transsionIsOnlyLikely() = check(signs(maker = "TECNO"), "transsion", "", Sure.LIKELY)
    @Test fun pixel() = check(signs(maker = "Google"), "stock", "", Sure.LIKELY)

    @Test fun lineageOnAXiaomiIsPlainAndroid() = check(signs(maker = "Xiaomi"), "stock", "", Sure.LIKELY)
    @Test fun aPortOfHyperOsIsHyperOs() = check(signs("com.miui.securitycenter", props = mapOf("ro.mi.os.version.name" to "OS2.0"), maker = "OnePlus"), "xiaomi", "2")
    @Test fun unknownFirmwareGetsGeneralAdvice() = check(signs(maker = "asus"), "other", "", Sure.UNKNOWN)
    @Test fun signsThatArgueMeanUnknown() = check(signs("com.miui.securitycenter", "com.samsung.android.lool", maker = "Xiaomi"), "other", "", Sure.UNKNOWN)
    @Test fun emptyPropertiesAreNoSign() = check(signs(props = mapOf("ro.miui.ui.version.name" to ""), maker = "Google"), "stock", "", Sure.LIKELY)

    @Test fun everyEntryHasNoEmptyPlaces() {
        for (e in Firmware.TABLE) {
            assertTrue(e.id, e.names.isNotEmpty() && e.rows.isNotEmpty())
            for (r in e.rows) assertTrue(e.id + r.kind, r.path.isNotBlank() && r.search.isNotBlank())
            assertEquals(e.id, e.rows.size, e.rows.map { it.kind }.distinct().size)
        }
    }

    @Test fun onlyAggressiveOnesWarnBeforeTheFirstRecording() =
        assertEquals(setOf("xiaomi", "oplus", "vivo", "huawei", "transsion"), Firmware.TABLE.filter { it.hard }.map { it.id }.toSet())

    @Test fun samsungNeverPromisesThatALockProtects() = assertNull(Firmware.TABLE.first { it.id == "samsung" }.rows.firstOrNull { it.kind == Kind.RECENTS })

    @Test fun onlyTheListedPackagesAreAsked() {
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        for (p in Firmware.packages) assertTrue(p, manifest.contains("<package android:name=\"$p\" />"))
        assertFalse(manifest.contains("QUERY_ALL_PACKAGES"))
    }

    @Test fun eachReasonHasItsOwnAdvice() {
        assertEquals(Firmware.Tip.RECENTS, Firmware.tip(10)); assertEquals(Firmware.Tip.RECENTS, Firmware.tip(11))
        assertEquals(Firmware.Tip.MEMORY, Firmware.tip(3))
        assertEquals(Firmware.Tip.LIMITS, Firmware.tip(9)); assertEquals(Firmware.Tip.LIMITS, Firmware.tip(13)); assertEquals(Firmware.Tip.LIMITS, Firmware.tip(14)); assertEquals(Firmware.Tip.LIMITS, Firmware.tip(2))
        assertEquals(Firmware.Tip.CRASH, Firmware.tip(4)); assertEquals(Firmware.Tip.CRASH, Firmware.tip(5)); assertEquals(Firmware.Tip.CRASH, Firmware.tip(6))
        assertEquals(Firmware.Tip.GENERAL, Firmware.tip(-1))
        assertEquals(Firmware.Tip.NONE, Firmware.tip(16))
    }
}
