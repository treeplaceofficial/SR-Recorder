package com.srrecorder.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * Xiaomi, Redmi and POCO phones (MIUI, HyperOS) stop background work of apps that are not allowed
 * to start by themselves or that are under battery saving: a long recording may then end alone.
 * These open the two system pages where the person allows it.
 */
object Xiaomi {
    val here: Boolean get() = Build.MANUFACTURER.lowercase().let { it == "xiaomi" || it == "redmi" || it == "poco" }

    private fun details(ctx: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))

    fun autostart(ctx: Context) {
        val i = Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
        if (!openIntent(ctx, i)) openIntent(ctx, details(ctx))
    }

    fun battery(ctx: Context) {
        val i = Intent().setComponent(ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"))
            .putExtra("package_name", ctx.packageName)
            .putExtra("package_label", ctx.applicationInfo.loadLabel(ctx.packageManager).toString())
        if (!openIntent(ctx, i)) openIntent(ctx, details(ctx))
    }
}
