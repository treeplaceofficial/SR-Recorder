package com.zenkai.recorder.rec

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.zenkai.recorder.R
import com.zenkai.recorder.core.Phone
import com.zenkai.recorder.core.Prefs
import com.zenkai.recorder.media.Storage
import com.zenkai.recorder.overlay.Overlay

/** What a recording needs from the phone, and whether it is there. */
object Ready {
    class Row(val name: String, val state: String, val ok: Boolean)

    fun rows(ctx: Context, p: Prefs): List<Row> {
        fun s(id: Int) = ctx.getString(id)
        fun has(perm: String) = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
        fun row(name: Int, ok: Boolean, yes: Int = R.string.granted, no: Int = R.string.not_granted) = Row(s(name), s(if (ok) yes else no), ok)
        val folder = runCatching { val o = Storage.newVideo(ctx, p); val ok = android.system.Os.write(o.pfd.fileDescriptor, ByteArray(4096), 0, 4096) == 4096; o.discard(); ok }.getOrDefault(false)
        val rows = ArrayList<Row>()
        rows += row(R.string.rd_inner, Build.VERSION.SDK_INT >= 29, R.string.rd_yes, R.string.rd_inner_no)
        rows += row(R.string.p_mic, has(Manifest.permission.RECORD_AUDIO))
        rows += row(R.string.p_overlay, Overlay.can(ctx))
        rows += row(R.string.p_notif, Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS))
        rows += row(R.string.rd_file, folder, R.string.rd_yes, R.string.rd_file_no)
        rows += row(R.string.st_bg, !Phone.restricted(ctx), R.string.st_bg_ok, R.string.st_bg_no)
        rows += row(R.string.st_save, !Phone.powerSave(ctx), R.string.st_save_off, R.string.st_save_on)
        rows += Row(s(R.string.rd_exit), Reports.exit(ctx, Phone.lastExit(ctx)), true)
        rows += Row(s(R.string.rd_fw), Phone.found.label + " (" + Phone.sure(ctx) + ")", true)
        return rows
    }
}
