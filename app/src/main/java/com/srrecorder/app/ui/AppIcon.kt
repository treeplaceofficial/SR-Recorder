package com.srrecorder.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.srrecorder.app.R

/**
 * The app's icons: each is a launcher entry, and only the chosen one is on.
 * Ids are kept from earlier versions: 2 dark (the default), 1 light, 5 adaptive (the wallpaper's colours).
 * Earlier icons (0 classic, 3 neon, 4 mint) are read as the nearest current one.
 */
object AppIcon {
    data class Choice(val id: Int, val alias: String, val name: Int, val mipmap: Int)

    val choices = listOf(
        Choice(2, "LauncherZenkaiDark", R.string.icon_amoled, R.mipmap.ic_launcher_2),
        Choice(1, "LauncherZenkaiLight", R.string.icon_tonal, R.mipmap.ic_launcher_1),
        Choice(5, "LauncherZenkaiAdaptive", R.string.icon_adaptive, R.mipmap.ic_launcher_5),
    )
    /** Entries of earlier versions: a launcher keeps their old picture, so they are always moved off. */
    private val legacy = listOf(
        "LauncherSrDark", "LauncherSrLight", "LauncherSrAdaptive",
        "IconAmoled", "IconTonal", "IconAdaptive", "IconClassic", "IconNeon", "IconMint",
    )
    private val all = choices.map { it.alias } + legacy

    fun normalize(id: Int): Int = when (id) {
        1, 2, 5 -> id
        0 -> 1
        3 -> 2
        4 -> 5
        else -> 2
    }

    fun choice(id: Int) = choices.first { it.id == normalize(id) }

    private fun cn(ctx: Context, alias: String) = ComponentName(ctx, "com.srrecorder.app.$alias")

    fun set(ctx: Context, id: Int): Boolean = runCatching {
        val pm = ctx.packageManager
        val want = choice(id).alias
        // The new one first, so there is never a moment without an icon.
        pm.setComponentEnabledSetting(cn(ctx, want), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        all.filter { it != want }.forEach {
            pm.setComponentEnabledSetting(cn(ctx, it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
    }.isSuccess

    /** The icon the launcher shows now (the manifest turns the dark one on); -1 when an earlier entry is still on. */
    fun current(ctx: Context): Int {
        val pm = ctx.packageManager
        fun on(a: String) = runCatching { pm.getComponentEnabledSetting(cn(ctx, a)) }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        if (legacy.any(::on)) return -1
        return choices.firstOrNull { on(it.alias) }?.id ?: 2
    }

    /**
     * Switching the launcher entry closes the screen that was opened through the old one,
     * so the switch waits until the person leaves the app.
     */
    fun applyIfChanged(ctx: Context, wanted: Int) {
        val id = normalize(wanted)
        if (id == current(ctx)) return
        set(ctx, id)
    }

    fun bitmap(ctx: Context, id: Int, px: Int) = runCatching {
        androidx.core.content.ContextCompat.getDrawable(ctx, choice(id).mipmap)?.let { d ->
            val b = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(b)
            d.setBounds(0, 0, px, px); d.draw(c)
            b
        }
    }.getOrNull()
}
