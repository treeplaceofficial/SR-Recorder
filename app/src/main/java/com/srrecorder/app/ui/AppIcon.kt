package com.srrecorder.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.srrecorder.app.R

/** The app's icons: each is a launcher entry, and only the chosen one is on. */
object AppIcon {
    val aliases = listOf("IconClassic", "IconTonal", "IconAmoled", "IconNeon", "IconMint")
    val names = listOf(R.string.icon_classic, R.string.icon_tonal, R.string.icon_amoled, R.string.icon_neon, R.string.icon_mint)
    val mipmaps = listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_1, R.mipmap.ic_launcher_2, R.mipmap.ic_launcher_3, R.mipmap.ic_launcher_4)

    fun set(ctx: Context, which: Int): Boolean = runCatching {
        val pm = ctx.packageManager
        // The new one first, so there is never a moment without an icon.
        pm.setComponentEnabledSetting(ComponentName(ctx, ctx.packageName + "." + aliases[which]), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        aliases.forEachIndexed { i, a ->
            if (i != which) pm.setComponentEnabledSetting(ComponentName(ctx, ctx.packageName + "." + a), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
    }.isSuccess

    /** The icon the launcher shows now (the manifest turns AMOLED on). */
    fun current(ctx: Context): Int {
        val pm = ctx.packageManager
        aliases.forEachIndexed { i, a ->
            val st = runCatching { pm.getComponentEnabledSetting(ComponentName(ctx, ctx.packageName + "." + a)) }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            if (st == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return i
        }
        return 2
    }

    /**
     * Switching the launcher entry closes the screen that was opened through the old one,
     * so the switch waits until the person leaves the app.
     */
    fun applyIfChanged(ctx: Context, wanted: Int) {
        if (wanted !in aliases.indices || wanted == current(ctx)) return
        set(ctx, wanted)
    }

    fun bitmap(ctx: Context, which: Int, px: Int) = runCatching {
        androidx.core.content.ContextCompat.getDrawable(ctx, mipmaps[which])?.let { d ->
            val b = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(b)
            d.setBounds(0, 0, px, px); d.draw(c)
            b
        }
    }.getOrNull()
}
