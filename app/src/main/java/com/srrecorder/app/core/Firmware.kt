package com.srrecorder.app.core

/**
 * What is known about the phones' own versions of Android: how to recognise them, what their menus call things and
 * which screens to try. All of it is in [TABLE]: a new one is a new entry there. The settings of the app are the same
 * everywhere, only hints and buttons depend on this. Free of Android, so it is tested on made-up signs.
 *
 * The names are those of the English menus (docs/TZ-SR-Recorder.md, appendix A): names in other languages
 * are not known for sure, so the hints give the word to search for in the phone's settings.
 */
object Firmware {
    enum class Sure { YES, LIKELY, UNKNOWN }
    /** What the shell may limit; Android does not tell an app whether it is allowed. */
    enum class Kind { AUTOSTART, BACKGROUND, BATTERY, SLEEP, RECENTS, POPUP }
    enum class Tip { NONE, GENERAL, RECENTS, MEMORY, LIMITS, CRASH }

    /** What the phone shows of itself. */
    data class Signs(val packages: Set<String>, val props: Map<String, String>, val maker: String, val brand: String)

    /** [path] is where it is in the English menu, [search] the word to find it by, [screens] "package/class" to try in order. */
    class Row(val kind: Kind, val path: String, val search: String, val screens: List<String> = emptyList())

    class Entry(
        val id: String,
        /** The names of the shell: by its property or the phone's brand (see [detect]); the first is the usual one. */
        val names: List<String>,
        val packages: List<String> = emptyList(),
        val props: List<String> = emptyList(),
        /** Stops long work in the background: advice is given before the first recording. */
        val hard: Boolean = false,
        val rows: List<Row>,
        /** The game panel, which may hide notifications and has its own recording. */
        val game: String? = null,
        /** What the shell calls the island; null: simply an island. */
        val island: String? = null,
    )

    data class Found(val entry: Entry, val name: String, val version: String, val sure: Sure) {
        val label get() = if (version.isEmpty()) name else "$name $version"
    }

    private val STOCK_BATTERY = Row(Kind.BATTERY, "Settings → Apps → SR Recorder → App battery usage → Unrestricted", "Battery")

    val TABLE = listOf(
        Entry(
            "xiaomi", listOf("HyperOS", "MIUI"),
            packages = listOf("com.miui.securitycenter"),
            props = listOf("ro.mi.os.version.name", "ro.miui.ui.version.name"),
            hard = true, game = "Game Turbo",
            rows = listOf(
                Row(Kind.AUTOSTART, "Settings → Apps → Background autostart", "Autostart",
                    listOf("com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity")),
                Row(Kind.BATTERY, "SR Recorder → Battery saver (Battery, Power) → No restrictions", "Battery saver",
                    listOf("com.miui.powerkeeper/com.miui.powerkeeper.ui.HiddenAppsConfigActivity")),
                Row(Kind.RECENTS, "Recents: hold the card → lock", "Recents"),
                Row(Kind.POPUP, "SR Recorder → Other permissions → Open new windows while running in the background", "Other permissions"),
            ),
        ),
        Entry(
            "oplus", listOf("ColorOS", "OxygenOS", "realme UI"),
            packages = listOf("com.coloros.safecenter", "com.oplus.battery"),
            props = listOf("ro.build.version.oplusrom", "ro.build.version.opporom"),
            hard = true, game = "Game Assistant", island = "Fluid Cloud",
            rows = listOf(
                Row(Kind.AUTOSTART, "Settings → Apps → Auto launch", "Auto launch", listOf(
                    "com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity",
                    "com.coloros.safecenter/com.coloros.safecenter.startupapp.StartupAppListActivity",
                    "com.oneplus.security/com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity")),
                Row(Kind.BACKGROUND, "Settings → Apps → App management → SR Recorder → Battery usage → Allow background activity", "Battery usage",
                    listOf("com.oplus.battery/com.oplus.powermanager.fuelgaue.PowerControlActivity")),
                Row(Kind.SLEEP, "Settings → Battery → Sleep standby optimization: off", "Sleep standby"),
                Row(Kind.RECENTS, "Recents: menu above the card → Lock", "Recents"),
            ),
        ),
        Entry(
            "samsung", listOf("One UI"),
            packages = listOf("com.samsung.android.lool"),
            props = listOf("ro.build.version.oneui"),
            game = "Game Booster", island = "Now Bar",
            rows = listOf(
                Row(Kind.BATTERY, "Settings → Apps → SR Recorder → Battery → Unrestricted", "Battery"),
                Row(Kind.SLEEP, "Settings → Battery → Background usage limits → Never auto sleeping apps", "Background usage limits", listOf(
                    "com.samsung.android.lool/com.samsung.android.sm.battery.ui.BatteryActivity",
                    "com.samsung.android.lool/com.samsung.android.sm.ui.battery.BatteryActivity")),
            ),
        ),
        Entry(
            "vivo", listOf("OriginOS / Funtouch OS"),
            packages = listOf("com.vivo.permissionmanager", "com.iqoo.secure"),
            props = listOf("ro.vivo.os.version"),
            hard = true,
            rows = listOf(
                Row(Kind.BACKGROUND, "Settings → Battery → Background power consumption management", "Background power consumption", listOf(
                    "com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")),
                Row(Kind.AUTOSTART, "Settings → Apps → Autostart", "Autostart", listOf(
                    "com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                    "com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.BgStartUpManager")),
                Row(Kind.BATTERY, "SR Recorder → Battery → Unrestricted", "Battery"),
                Row(Kind.RECENTS, "Recents: pull the card down → lock", "Recents"),
            ),
        ),
        Entry(
            "huawei", listOf("MagicOS", "EMUI", "HarmonyOS"),
            packages = listOf("com.hihonor.systemmanager", "com.huawei.systemmanager"),
            props = listOf("ro.build.version.magic", "ro.build.version.emui", "hw_sc.build.platform.version"),
            hard = true,
            rows = listOf(
                Row(Kind.AUTOSTART, "App launch → SR Recorder → Manage automatically: off; Auto-launch, Secondary launch, Run in background: on", "App launch", listOf(
                    "com.hihonor.systemmanager/com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                    "com.huawei.systemmanager/com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                    "com.huawei.systemmanager/com.huawei.systemmanager.optimize.process.ProtectActivity")),
                Row(Kind.BATTERY, "Battery optimization → All apps → SR Recorder → Don't allow", "Battery optimization"),
                Row(Kind.RECENTS, "Recents: pull the card down → lock", "Recents"),
            ),
        ),
        // No sure sign of its own, only the brand.
        Entry(
            "transsion", listOf("HiOS / XOS / itel OS"), hard = true,
            rows = listOf(
                Row(Kind.AUTOSTART, "Phone Master → Auto-start management", "Auto-start"),
                Row(Kind.BACKGROUND, "Settings → App management → SR Recorder → Battery → Allow background activity: on; Stop app when idle: off", "App management"),
                Row(Kind.BATTERY, "Settings → Battery Lab → Power Saving Management For Apps: off", "Battery Lab"),
                Row(Kind.RECENTS, "Recents: lock on the card", "Recents"),
            ),
        ),
        Entry("stock", listOf("Android"), rows = listOf(STOCK_BATTERY)),
        // Shells about which too little is known, and signs that argue: general advice and words to search for.
        Entry("other", listOf("Android"), rows = listOf(
            Row(Kind.AUTOSTART, "Settings → search: Autostart", "Autostart"),
            Row(Kind.BACKGROUND, "Settings → search: Background", "Background"),
            Row(Kind.BATTERY, "Settings → search: Battery", "Battery"),
            Row(Kind.RECENTS, "Recents: lock on the card, if there is one", "Recents"),
        )),
    )

    /** What the manifest must list, and what is looked for. */
    val packages = (TABLE.flatMap { e -> e.packages + e.rows.flatMap { r -> r.screens.map { it.substringBefore('/') } } }).distinct()
    val props = TABLE.flatMap { it.props }

    private val TRANSSION = setOf("tecno", "infinix", "itel")
    private val UNKNOWN = setOf("asus", "nubia", "redmagic", "zte", "meizu", "lenovo")

    private fun entry(id: String) = TABLE.first { it.id == id }

    /** The firmware, not the brand: HyperOS on another phone is HyperOS, LineageOS on a Xiaomi is plain Android. */
    fun detect(s: Signs): Found {
        val props = s.props.filterValues { it.isNotBlank() }
        val hits = TABLE.filter { e -> e.packages.any { it in s.packages } || e.props.any { it in props } }
        if (hits.size > 1) return Found(entry("other"), "Android", "", Sure.UNKNOWN)
        val e = hits.firstOrNull()
        val brands = setOf(s.brand.lowercase(), s.maker.lowercase())
        if (e == null) return when {
            brands.any { b -> TRANSSION.any { b.startsWith(it) } } -> entry("transsion").let { Found(it, it.names[0], "", Sure.LIKELY) }
            brands.any { it in UNKNOWN } -> Found(entry("other"), "Android", "", Sure.UNKNOWN)
            else -> Found(entry("stock"), "Android", "", Sure.LIKELY)
        }
        fun digits(v: String) = Regex("\\d+(\\.\\d+)*").find(v)?.value ?: ""
        val (name, version) = when (e.id) {
            "xiaomi" -> props["ro.mi.os.version.name"]?.let { "HyperOS" to digits(it).removeSuffix(".0") }
                ?: props["ro.miui.ui.version.name"]?.let { v -> "MIUI" to digits(v).let { if (it.length == 3 && '.' !in it) it.dropLast(1).removeSuffix(".0") else it } }
                ?: ("HyperOS / MIUI" to "")
            "oplus" -> (when { "oneplus" in brands -> "OxygenOS"; "realme" in brands -> "realme UI"; else -> "ColorOS" }) to
                digits(props["ro.build.version.oplusrom"] ?: props["ro.build.version.opporom"] ?: "")
            "samsung" -> "One UI" to (props["ro.build.version.oneui"]?.toIntOrNull()?.let { "${it / 10000}.${it / 100 % 100}" } ?: "")
            "huawei" -> when {
                "hw_sc.build.platform.version" in props -> "HarmonyOS" to digits(props.getValue("hw_sc.build.platform.version"))
                "ro.build.version.magic" in props -> "MagicOS" to digits(props.getValue("ro.build.version.magic"))
                "ro.build.version.emui" in props -> "EMUI" to digits(props.getValue("ro.build.version.emui"))
                else -> (if (e.packages[0] in s.packages) "MagicOS" else "EMUI") to ""
            }
            else -> e.names[0] to digits(e.props.firstNotNullOfOrNull { props[it] } ?: "")
        }
        return Found(e, name, version, Sure.YES)
    }

    /** Why the process ended (ApplicationExitInfo's numbers; -1 = Android 10 and older do not tell) — which advice fits. */
    fun tip(reason: Int): Tip = when (reason) {
        -1, 0 -> Tip.GENERAL
        10, 11 -> Tip.RECENTS
        3 -> Tip.MEMORY
        2, 9, 13, 14 -> Tip.LIMITS
        4, 5, 6, 7 -> Tip.CRASH
        else -> Tip.NONE
    }
}
