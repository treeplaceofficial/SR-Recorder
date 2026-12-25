package com.zenkai.recorder.core

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.zenkai.recorder.R

/** This phone's firmware (see [Firmware]) and the system screens that go with it. Nothing here needs or looks for root. */
object Phone {
    @Volatile private var known: Firmware.Found? = null

    /** Looked for once, at the start of the app and away from the main thread; until then, plain Android. */
    fun look(ctx: Context) {
        val pkgs = Firmware.packages.filter { p -> runCatching { ctx.packageManager.getApplicationInfo(p, 0); true }.getOrDefault(false) }.toSet()
        val props = runCatching {
            val line = Regex("\\[(.+?)]: \\[(.*)]")
            Runtime.getRuntime().exec(arrayOf("getprop")).inputStream.bufferedReader().useLines { l ->
                l.mapNotNull { line.find(it)?.destructured?.let { (k, v) -> k to v } }.filter { it.first in Firmware.props }.toMap()
            }
        }.getOrDefault(emptyMap())
        known = Firmware.detect(Firmware.Signs(pkgs, props, Build.MANUFACTURER ?: "", Build.BRAND ?: ""))
    }

    val found: Firmware.Found get() = known ?: Firmware.detect(Firmware.Signs(emptySet(), emptyMap(), "", ""))

    /** "Android 17 · HyperOS 3 · Xiaomi 24129PN74G". */
    val line: String get() {
        val f = found
        val shell = if (f.entry.id == "stock" || f.entry.id == "other") "" else " · " + f.label
        return "Android ${Build.VERSION.RELEASE}$shell · ${Build.MANUFACTURER} ${Build.MODEL}"
    }

    fun sure(ctx: Context): String = ctx.getString(when (found.sure) {
        Firmware.Sure.YES -> R.string.fw_sure
        Firmware.Sure.LIKELY -> R.string.fw_likely
        Firmware.Sure.UNKNOWN -> R.string.fw_unknown
    })

    private fun details(ctx: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The shell's own screen when the phone has it, else the app's page in Android's settings, which every phone has. */
    fun open(ctx: Context, row: Firmware.Row) {
        for (s in row.screens) {
            val i = Intent().setComponent(ComponentName(s.substringBefore('/'), s.substringAfter('/'))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("package_name", ctx.packageName)
                .putExtra("package_label", ctx.applicationInfo.loadLabel(ctx.packageManager).toString())
            if (ctx.packageManager.resolveActivity(i, 0) != null && runCatching { ctx.startActivity(i) }.isSuccess) return
        }
        runCatching { ctx.startActivity(details(ctx)) }
    }

    fun openApp(ctx: Context) { runCatching { ctx.startActivity(details(ctx)) } }

    fun title(ctx: Context, k: Firmware.Kind): String = ctx.getString(when (k) {
        Firmware.Kind.AUTOSTART -> R.string.fw_autostart
        Firmware.Kind.BACKGROUND -> R.string.fw_background
        Firmware.Kind.BATTERY -> R.string.fw_battery
        Firmware.Kind.SLEEP -> R.string.fw_sleep
        Firmware.Kind.RECENTS -> R.string.fw_recents
        Firmware.Kind.POPUP -> R.string.fw_popup
    })

    fun where(ctx: Context, r: Firmware.Row): String =
        if (r.kind == Firmware.Kind.RECENTS) ctx.getString(R.string.fw_recents_sub, r.path) else ctx.getString(R.string.fw_where, r.path, r.search)

    /** Concise settings path without the "cannot detect" boilerplate when the OS actually reports state. */
    fun pathHint(ctx: Context, r: Firmware.Row): String =
        if (r.kind == Firmware.Kind.RECENTS) ctx.getString(R.string.fw_recents_sub, r.path)
        else ctx.getString(R.string.fw_path_only, r.path, r.search)

    /** What this firmware calls the island. */
    fun island(ctx: Context, e: Firmware.Entry = found.entry): String = e.island ?: ctx.getString(R.string.island_word)

    fun powerSave(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isPowerSaveMode
    fun freed(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    fun restricted(ctx: Context) = Build.VERSION.SDK_INT >= 28 && ctx.getSystemService(ActivityManager::class.java).isBackgroundRestricted

    private fun isXiaomiFamily(): Boolean {
        val id = found.entry.id
        if (id == "hyperos" || id == "miui") return true
        val m = (Build.MANUFACTURER ?: "").lowercase()
        val b = (Build.BRAND ?: "").lowercase()
        return "xiaomi" in m || "redmi" in m || "poco" in m || "xiaomi" in b || "redmi" in b || "poco" in b
    }

    /** Reads MIUI/HyperOS custom AppOps (10008 = Autostart, 10021 = Background Start Activity). Returns null if unavailable. */
    private fun checkMiuiOp(ctx: Context, op: Int): Boolean? = runCatching {
        val mgr = ctx.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
        val method = android.app.AppOpsManager::class.java.getMethod(
            "checkOpNoThrow",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            String::class.java,
        )
        val mode = method.invoke(mgr, op, android.os.Process.myUid(), ctx.packageName) as Int
        mode == android.app.AppOpsManager.MODE_ALLOWED
    }.getOrNull()

    /**
     * Real status of an OEM background setting:
     * - `true`: verified ON / unrestricted
     * - `false`: verified OFF / restricted
     * - `null`: the OS does not expose this state (e.g. Recents lock)
     */
    fun oemStatus(ctx: Context, kind: Firmware.Kind): Boolean? = when (kind) {
        Firmware.Kind.BATTERY, Firmware.Kind.BACKGROUND, Firmware.Kind.SLEEP -> freed(ctx) && !restricted(ctx)
        Firmware.Kind.AUTOSTART -> if (isXiaomiFamily()) checkMiuiOp(ctx, 10008) else null
        Firmware.Kind.POPUP -> if (isXiaomiFamily()) checkMiuiOp(ctx, 10021) else null
        Firmware.Kind.RECENTS -> null
    }

    /** Why the app's process ended last time: Android's number, -1 when it does not tell. */
    fun lastExit(ctx: Context): Int = if (Build.VERSION.SDK_INT < 30) -1 else runCatching {
        ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(ctx.packageName, 0, 1).firstOrNull()?.reason ?: -1
    }.getOrDefault(-1)

    /** One piece of advice for a recording that was cut off, in this firmware's words. */
    fun tip(ctx: Context, reason: Int, e: Firmware.Entry = found.entry): String? {
        val lock = e.rows.firstOrNull { it.kind == Firmware.Kind.RECENTS }
        return when (Firmware.tip(reason)) {
            Firmware.Tip.NONE -> null
            Firmware.Tip.RECENTS -> ctx.getString(R.string.tip_recents) + if (lock != null) "\n" + ctx.getString(R.string.fw_recents_sub, lock.path) else ""
            Firmware.Tip.MEMORY -> ctx.getString(R.string.tip_memory)
            Firmware.Tip.CRASH -> ctx.getString(R.string.tip_crash)
            Firmware.Tip.LIMITS, Firmware.Tip.GENERAL -> ctx.getString(R.string.tip_limits) + "\n" +
                e.rows.filter { it.kind != Firmware.Kind.RECENTS && it.kind != Firmware.Kind.POPUP }.joinToString("\n") { "• " + title(ctx, it.kind) + ": " + it.path }
        }
    }

    /** The mark that a recording is running: when it is still there at the next start, the recording was cut off. */
    object Running {
        private fun file(ctx: Context) = java.io.File(ctx.filesDir, "running")
        fun set(ctx: Context, uri: Uri) { runCatching { file(ctx).writeText(uri.toString()) } }
        fun clear(ctx: Context) { runCatching { file(ctx).delete() } }
        fun take(ctx: Context): Uri? = runCatching { file(ctx).takeIf { it.exists() }?.readText()?.also { clear(ctx) }?.let(Uri::parse) }.getOrNull()
    }
}
