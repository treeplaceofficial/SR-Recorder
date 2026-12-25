package com.zenkai.recorder.ui.support

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.zenkai.recorder.App
import com.zenkai.recorder.BuildConfig
import com.zenkai.recorder.R
import com.zenkai.recorder.core.Prefs
import com.zenkai.recorder.core.Scrub
import com.zenkai.recorder.core.Session
import com.zenkai.recorder.core.Sessions
import com.zenkai.recorder.media.Storage
import com.zenkai.recorder.overlay.Overlay
import com.zenkai.recorder.rec.Reports
import com.zenkai.recorder.rec.engine.AudioCapture
import com.zenkai.recorder.rec.engine.PhoneTest
import com.zenkai.recorder.rec.engine.Quality
import com.zenkai.recorder.ui.codecName
import com.zenkai.recorder.ui.Header
import com.zenkai.recorder.ui.TopBar
import com.zenkai.recorder.ui.fmtDate
import com.zenkai.recorder.ui.fmtDur
import com.zenkai.recorder.ui.fmtSize
import com.zenkai.recorder.ui.openIntent
import java.util.Locale

/**
 * «Диагностика»: what this phone really offers a recorder, what is allowed, and short reports of the last
 * recordings. Everything is read on the phone; it leaves only when the person taps «Поделиться».
 */
object Diagnostics {
    class Part(val title: String, val lines: List<String>)

    private fun mbps(bps: Int) = String.format(Locale.US, "%.0f", bps / 1e6)

    private fun encoders(ctx: Context, sw: Int, sh: Int): List<String> {
        val out = ArrayList<String>()
        val kinds = listOf("video/hevc" to "H.265", "video/avc" to "H.264", "video/av01" to "AV1", "video/x-vnd.on2.vp9" to "VP9")
        val list = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder } }.getOrDefault(emptyList())
        for ((mime, label) in kinds) {
            val found = list.filter { info -> info.supportedTypes.any { it.equals(mime, true) } }
            if (found.isEmpty()) { out += "$label — " + ctx.getString(R.string.d_none); continue }
            for (info in found) {
                val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: continue
                val v = caps.videoCapabilities ?: continue
                val hw = if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated else !info.name.startsWith("c2.android") && !info.name.startsWith("OMX.google")
                val maxW = v.supportedWidths.upper
                val maxH = v.supportedHeights.upper
                val w = minOf(sw, sh); val h = maxOf(sw, sh)
                val fps = runCatching { if (v.isSizeSupported(w, h)) v.getSupportedFrameRatesFor(w, h).upper.toInt() else v.supportedFrameRates.upper }.getOrDefault(0)
                val modes = buildList {
                    val e = caps.encoderCapabilities
                    if (e?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) == true) add("VBR")
                    if (e?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) == true) add("CBR")
                    if (e?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ) == true) add("CQ")
                }.joinToString("/")
                val tenBit = mime == "video/hevc" && caps.profileLevels.any { it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 }
                out += "$label · ${info.name} · " + ctx.getString(if (hw) R.string.d_hw else R.string.d_sw) +
                    "\n   " + ctx.getString(R.string.d_enc_line, maxW, maxH, fps, mbps(v.bitrateRange.upper), modes) +
                    if (tenBit) " · 10 bit" else ""
            }
        }
        return out
    }

    /** [names]: with the names of the files; they are shown to the person and never sent. */
    fun parts(ctx: Context, names: Boolean = true): List<Part> {
        val p = App.app.settings.now()
        val dm = ctx.getSystemService(DisplayManager::class.java)
        val d = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val (sw, sh) = com.zenkai.recorder.ui.screenSize(ctx).let { it.w to it.h }
        val rates = runCatching { d.supportedModes.map { it.refreshRate.toInt() }.distinct().sortedDescending() }.getOrDefault(emptyList())
        val res = mutableListOf<Part>()
        res += Part(ctx.getString(R.string.d_device), listOf(
            "Zenkai ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            Build.DISPLAY,
            ctx.getString(R.string.d_screen, sw, sh, ctx.resources.displayMetrics.densityDpi, rates.joinToString("/")),
        ))
        res += Part(ctx.getString(R.string.d_video), encoders(ctx, sw, sh) + ctx.getString(R.string.phone_table).let { title ->
            // The phone check's own figures, when it was run on this system.
            val runs = PhoneTest.of(p, Quality.displayHz(ctx, p)).runs
            title + ": " + if (runs.isEmpty()) ctx.getString(R.string.phone_none) else runs.joinToString("") { "\n   ${codecName(it.mime)} ${it.w}×${it.h}: ${it.fps} FPS" }
        })
        val inputs = AudioCapture.inputs(ctx)
        res += Part(ctx.getString(R.string.d_audio), listOf(
            ctx.getString(if (Build.VERSION.SDK_INT >= 29) R.string.d_inner_yes else R.string.d_inner_no),
            ctx.getString(R.string.d_mics, if (inputs.isEmpty()) "—" else inputs.joinToString { (it.product.ifBlank { it.address }).ifBlank { "#" + it.type } }),
            ctx.getString(if (AudioCapture.hasRaw(ctx)) R.string.d_raw_yes else R.string.d_raw_no),
        ))
        fun has(perm: String) = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
        val yes = ctx.getString(R.string.granted); val no = ctx.getString(R.string.not_granted)
        val pm = ctx.getSystemService(android.os.PowerManager::class.java)
        res += Part(ctx.getString(R.string.s_access), listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) ctx.getString(R.string.p_notif) + ": " + (if (has(Manifest.permission.POST_NOTIFICATIONS)) yes else no) else null,
            ctx.getString(R.string.p_mic) + ": " + (if (has(Manifest.permission.RECORD_AUDIO)) yes else no),
            ctx.getString(R.string.p_cam) + ": " + (if (has(Manifest.permission.CAMERA)) yes else no),
            ctx.getString(R.string.p_overlay) + ": " + (if (Overlay.can(ctx)) yes else no),
            ctx.getString(R.string.d_battery) + ": " + ctx.getString(if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) R.string.d_battery_free else R.string.d_battery_limited),
            ctx.getString(R.string.d_free, fmtSize(ctx, Storage.free())),
        ))
        val list = Sessions.list(ctx).take(10)
        res += Part(ctx.getString(R.string.d_sessions), if (list.isEmpty()) listOf(ctx.getString(R.string.d_no_sessions)) else list.map { session(ctx, it, names) })
        return res
    }

    private fun session(ctx: Context, s: Session, names: Boolean): String {
        val sound = when (s.sound) {
            Prefs.AUDIO_MIC -> ctx.getString(R.string.audio_mic)
            Prefs.AUDIO_INNER -> ctx.getString(R.string.audio_inner)
            Prefs.AUDIO_BOTH -> ctx.getString(R.string.audio_both)
            else -> ctx.getString(R.string.audio_none)
        }
        val why = ctx.getString(R.string.ev_stop, Reports.stop(ctx, s.end))
        val fps = if (s.fpsAvg >= 0) ctx.getString(R.string.d_fps, s.fpsAvg, s.fpsWanted, if (s.fpsLow >= 0) s.fpsLow.toString() else "—") else "${s.fpsWanted} FPS"
        return buildString {
            append(fmtDate(ctx, s.at)).append(" · ").append(fmtDur(s.ms)).append(" · ").append(why)
            if (names && s.file.isNotEmpty()) append("\n   ").append(s.file)
            if (s.w > 0) append("\n   ${s.w}×${s.h} · $fps · ${s.codec}")
            if (s.encoder.isNotEmpty()) append(" (${s.encoder})")
            if (s.bitrate > 0) append(" · ${mbps(s.bitrate)} Mbit/s")
            append("\n   ").append(sound)
            if (s.tracks > 1) append(" · ").append(ctx.getString(R.string.d_tracks, s.tracks))
            if (s.bytes > 0) append(" · ").append(fmtSize(ctx, s.bytes))
            if (s.parts > 0) append(" · ").append(ctx.getString(R.string.parts, s.parts))
            if (s.marks > 0) append(" · ").append(ctx.getString(R.string.marks_n, s.marks))
            if (s.lowered) append("\n   ").append(ctx.getString(R.string.d_lowered))
            if (s.heatMax >= android.os.PowerManager.THERMAL_STATUS_SEVERE) append("\n   ").append(ctx.getString(R.string.d_hot))
            if (s.error.isNotEmpty()) append("\n   ").append(Scrub.text(s.error).take(200))
        }
    }

    fun text(parts: List<Part>): String = parts.joinToString("\n\n") { part -> part.title.uppercase() + "\n" + part.lines.joinToString("\n") }
}

@Composable
fun DiagnosticsScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val parts = remember { Diagnostics.parts(ctx) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler(onBack = onClose)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                TopBar(stringResource(R.string.diag), nav = {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
                }) {
                    // Only on the person's tap, and only this text: no video, sound or files.
                    IconButton(onClick = {
                        openIntent(ctx, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Diagnostics.text(Diagnostics.parts(ctx, names = false))), null))
                    }) { Icon(Icons.Rounded.Share, stringResource(R.string.d_share)) }
                }
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
                    Text(stringResource(R.string.d_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp))
                    for (part in parts) {
                        Header(part.title)
                        for (line in part.lines) Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp))
                    }
                }
            }
        }
    }
}
