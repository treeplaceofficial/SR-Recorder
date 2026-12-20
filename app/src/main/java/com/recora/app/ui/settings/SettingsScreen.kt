package com.recora.app.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CameraFront
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoSizeSelectLarge
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SpeakerPhone
import androidx.compose.material.icons.rounded.StayCurrentPortrait
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.VideoSettings
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.recora.app.BuildConfig
import com.recora.app.R
import com.recora.app.core.Crash
import com.recora.app.core.Prefs
import com.recora.app.media.Storage
import com.recora.app.overlay.Overlay
import com.recora.app.rec.BubbleService
import com.recora.app.rec.Rec
import com.recora.app.rec.engine.Encoders
import com.recora.app.ui.ChoiceRow
import com.recora.app.ui.ItemRow
import com.recora.app.ui.Lib
import com.recora.app.ui.Line
import com.recora.app.ui.Section
import com.recora.app.ui.SliderRow
import com.recora.app.ui.SwitchRow
import com.recora.app.ui.prefs
import com.recora.app.ui.save
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val RES = listOf(0, 1440, 1080, 720, 480)
private val FPS = listOf(24, 30, 60, 90, 120)
private val BITRATE = listOf(0, 4000, 8000, 12000, 16000, 24000, 40000)
private val RATES = listOf(44100, 48000)
private val ABR = listOf(96, 128, 192, 256, 320)
private val COUNT = listOf(0, 3, 5, 10)
private val LIMIT = listOf(0, 1, 5, 10, 15, 30, 60)
private val PATTERNS = listOf("yyyyMMdd_HHmmss", "yyyy-MM-dd_HH-mm-ss", "dd.MM.yyyy_HH.mm.ss", "yyyyMMdd_HHmmss_SSS")

private fun open(ctx: Context, i: Intent) = runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    val p = prefs()
    val busy = Rec.state.collectAsState().value.busy
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed++ }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { resumed++ }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                save { it.copy(folder = uri.toString()) }
                Lib.refresh(ctx)
            }.onFailure { Toast.makeText(ctx, R.string.err_folder, Toast.LENGTH_SHORT).show() }
        }
    }
    val hevcOk = remember { Encoders.has(MediaFormat.MIMETYPE_VIDEO_HEVC) }
    var reset by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.verticalScroll(rememberScrollState()).statusBarsPadding().padding(bottom = 24.dp)) {
        Text(stringResource(R.string.tab_settings), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 24.dp, top = 18.dp, bottom = 6.dp))
        if (busy) Text(stringResource(R.string.settings_busy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp))

        Section(stringResource(R.string.s_video)) {
            ChoiceRow(Icons.Rounded.AspectRatio, stringResource(R.string.resolution), RES.map { if (it == 0) ctx.getString(R.string.res_native) else "${it}p" }, RES.indexOf(p.resolution).coerceAtLeast(0)) { i ->
                save { it.copy(resolution = RES[i]) }
            }
            Line()
            ChoiceRow(Icons.Rounded.Speed, stringResource(R.string.fps), FPS.map { "$it FPS" }, FPS.indexOf(p.fps).coerceAtLeast(1), sub = if (p.fps > 60) ctx.getString(R.string.fps_hint) else null) { i ->
                save { it.copy(fps = FPS[i]) }
            }
            Line()
            ChoiceRow(Icons.Rounded.Tune, stringResource(R.string.bitrate), BITRATE.map { if (it == 0) ctx.getString(R.string.auto) else ctx.getString(R.string.mbps, it / 1000) }, BITRATE.indexOf(p.bitrate).coerceAtLeast(0)) { i ->
                save { it.copy(bitrate = BITRATE[i]) }
            }
            Line()
            ChoiceRow(Icons.Rounded.VideoSettings, stringResource(R.string.codec), listOf(ctx.getString(R.string.codec_avc), ctx.getString(if (hevcOk) R.string.codec_hevc else R.string.codec_hevc_no)), if (p.hevc && hevcOk) 1 else 0) { i ->
                save { it.copy(hevc = i == 1 && hevcOk) }
            }
            Line()
            ChoiceRow(Icons.Rounded.ScreenRotation, stringResource(R.string.orientation), listOf(ctx.getString(R.string.or_auto), ctx.getString(R.string.or_portrait), ctx.getString(R.string.or_landscape)), p.orientation) { i ->
                save { it.copy(orientation = i) }
            }
            Line()
            ChoiceRow(Icons.Rounded.Memory, stringResource(R.string.engine), listOf(ctx.getString(R.string.engine_codec), ctx.getString(R.string.engine_recorder)), p.engine, sub = ctx.getString(R.string.engine_hint)) { i ->
                save { it.copy(engine = i) }
            }
            if (Build.VERSION.SDK_INT >= 34) {
                Line()
                SwitchRow(Icons.Rounded.StayCurrentPortrait, stringResource(R.string.whole_screen), stringResource(R.string.whole_screen_hint), p.wholeScreen) { v -> save { it.copy(wholeScreen = v) } }
            }
        }

        Section(stringResource(R.string.s_sound)) {
            val src = listOf(R.string.audio_none, R.string.audio_mic_long, R.string.audio_inner_long, R.string.audio_both_long).map { ctx.getString(it) }
            ChoiceRow(Icons.Rounded.VolumeUp, stringResource(R.string.source), src, p.audio, sub = if (p.needsInner) ctx.getString(R.string.inner_hint) else null) { i ->
                if (i >= 2 && Build.VERSION.SDK_INT < 29) { Toast.makeText(ctx, R.string.inner_old, Toast.LENGTH_LONG).show(); return@ChoiceRow }
                save { it.copy(audio = i) }
                if (i != 0 && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            }
            Line()
            ChoiceRow(Icons.Rounded.GraphicEq, stringResource(R.string.sample_rate), RATES.map { "${it / 1000.0} kHz".replace(".0 ", " ") }, RATES.indexOf(p.sampleRate).coerceAtLeast(0), enabled = p.hasAudio) { i ->
                save { it.copy(sampleRate = RATES[i]) }
            }
            Line()
            ChoiceRow(Icons.Rounded.Tune, stringResource(R.string.audio_bitrate), ABR.map { "$it kbps" }, ABR.indexOf(p.audioBitrate).coerceAtLeast(1), enabled = p.hasAudio) { i ->
                save { it.copy(audioBitrate = ABR[i]) }
            }
            Line()
            SwitchRow(Icons.Rounded.SpeakerPhone, stringResource(R.string.stereo), null, p.stereo, enabled = p.hasAudio) { v -> save { it.copy(stereo = v) } }
            Line()
            SliderRow(Icons.Rounded.Mic, stringResource(R.string.mic_volume), p.micBoost.toFloat(), 25f..300f, 10, { "${it.toInt()}%" }) { v -> save { it.copy(micBoost = v.toInt()) } }
        }

        Section(stringResource(R.string.s_control)) {
            ChoiceRow(Icons.Rounded.Timer, stringResource(R.string.countdown), COUNT.map { if (it == 0) ctx.getString(R.string.off) else ctx.getString(R.string.seconds, it) }, COUNT.indexOf(p.countdown).coerceAtLeast(0)) { i ->
                save { it.copy(countdown = COUNT[i]) }
            }
            Line()
            SwitchRow(Icons.Rounded.Layers, stringResource(R.string.floating), stringResource(R.string.floating_hint), p.bubble) { v ->
                save { it.copy(bubble = v) }
                if (v && !Overlay.can(ctx)) open(ctx, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
            }
            Line()
            SwitchRow(Icons.Rounded.TouchApp, stringResource(R.string.quick_btn), stringResource(R.string.quick_hint), p.quickBubble) { v ->
                if (v && !Overlay.can(ctx)) { open(ctx, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName))); return@SwitchRow }
                save { it.copy(quickBubble = v) }
                if (v) BubbleService.start(ctx) else BubbleService.stop(ctx)
            }
            Line()
            SwitchRow(Icons.Rounded.Vibration, stringResource(R.string.shake), stringResource(R.string.shake_hint), p.shakeStop) { v -> save { it.copy(shakeStop = v) } }
            Line()
            ChoiceRow(Icons.Rounded.DarkMode, stringResource(R.string.screen_off), listOf(R.string.so_nothing, R.string.so_pause, R.string.so_stop).map { ctx.getString(it) }, p.screenOff) { i ->
                save { it.copy(screenOff = i) }
            }
            Line()
            ChoiceRow(Icons.Rounded.AccessTime, stringResource(R.string.limit), LIMIT.map { if (it == 0) ctx.getString(R.string.off) else ctx.getString(R.string.minutes, it) }, LIMIT.indexOf(p.maxMinutes).coerceAtLeast(0)) { i ->
                save { it.copy(maxMinutes = LIMIT[i]) }
            }
            Line()
            ItemRow(Icons.Rounded.TouchApp, stringResource(R.string.touches), stringResource(R.string.touches_hint), onClick = {
                if (!open(ctx, Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))) Toast.makeText(ctx, R.string.touches_off, Toast.LENGTH_LONG).show()
            })
        }

        Section(stringResource(R.string.s_camera)) {
            SwitchRow(Icons.Rounded.Videocam, stringResource(R.string.cam_on), stringResource(R.string.cam_hint), p.cam) { v ->
                save { it.copy(cam = v) }
                if (v && ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) perms.launch(arrayOf(Manifest.permission.CAMERA))
            }
            Line()
            ChoiceRow(Icons.Rounded.CameraFront, stringResource(R.string.cam_which), listOf(ctx.getString(R.string.cam_front), ctx.getString(R.string.cam_back)), if (p.camFront) 0 else 1) { i -> save { it.copy(camFront = i == 0) } }
            Line()
            ChoiceRow(Icons.Rounded.CropSquare, stringResource(R.string.cam_shape), listOf(ctx.getString(R.string.cam_circle), ctx.getString(R.string.cam_rounded)), if (p.camRound) 0 else 1) { i -> save { it.copy(camRound = i == 0) } }
            Line()
            ChoiceRow(Icons.Rounded.PhotoSizeSelectLarge, stringResource(R.string.cam_size), listOf(R.string.small, R.string.middle, R.string.big).map { ctx.getString(it) }, p.camSize) { i -> save { it.copy(camSize = i) } }
            Line()
            SliderRow(Icons.Rounded.Opacity, stringResource(R.string.cam_alpha), p.camAlpha, 0.3f..1f, 6, { "${(it * 100).toInt()}%" }) { v -> save { it.copy(camAlpha = v) } }
        }

        Section(stringResource(R.string.s_shots)) {
            ChoiceRow(Icons.Rounded.Image, stringResource(R.string.shot_format), listOf("PNG", "JPEG", "WebP"), p.shotFormat) { i -> save { it.copy(shotFormat = i) } }
            if (p.shotFormat != 0) {
                Line()
                SliderRow(Icons.Rounded.ScreenshotMonitor, stringResource(R.string.shot_quality), p.shotQuality.toFloat(), 50f..100f, 9, { "${it.toInt()}" }) { v -> save { it.copy(shotQuality = v.toInt()) } }
            }
        }

        Section(stringResource(R.string.s_files)) {
            val tree = if (Storage.treeUsable(ctx, p.folder)) Storage.treeName(ctx, p.folder) else null
            ItemRow(Icons.Rounded.Folder, stringResource(R.string.folder), tree ?: stringResource(R.string.folder_default), onClick = { runCatching { folder.launch(null) } })
            if (tree != null) {
                Line()
                ItemRow(Icons.Rounded.Restore, stringResource(R.string.folder_reset), stringResource(R.string.folder_default), onClick = { save { it.copy(folder = "") }; Lib.refresh(ctx) })
            }
            Line()
            val now = Date()
            ChoiceRow(Icons.Rounded.TextFields, stringResource(R.string.name_format), PATTERNS.map { "Recora_" + SimpleDateFormat(it, Locale.US).format(now) + ".mp4" }, PATTERNS.indexOf(p.namePattern).coerceAtLeast(0)) { i ->
                save { it.copy(namePattern = PATTERNS[i]) }
            }
        }

        Section(stringResource(R.string.s_look)) {
            ChoiceRow(Icons.Rounded.Contrast, stringResource(R.string.theme), listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark).map { ctx.getString(it) }, p.theme) { i -> save { it.copy(theme = i) } }
            if (Build.VERSION.SDK_INT >= 31) {
                Line()
                SwitchRow(Icons.Rounded.Palette, stringResource(R.string.dynamic), stringResource(R.string.dynamic_hint), p.dynamic) { v -> save { it.copy(dynamic = v) } }
            }
            Line()
            SwitchRow(Icons.Rounded.DarkMode, stringResource(R.string.black), stringResource(R.string.black_hint), p.black) { v -> save { it.copy(black = v) } }
            if (Build.VERSION.SDK_INT >= 33) {
                Line()
                ItemRow(Icons.Rounded.Language, stringResource(R.string.language), stringResource(R.string.language_hint), onClick = {
                    open(ctx, Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:" + ctx.packageName)))
                })
            }
        }

        Section(stringResource(R.string.s_access)) {
            fun has(perm: String) = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
            @Suppress("UNUSED_EXPRESSION") resumed
            val yes = stringResource(R.string.granted)
            val no = stringResource(R.string.not_granted)
            if (Build.VERSION.SDK_INT >= 33) {
                ItemRow(Icons.Rounded.Notifications, stringResource(R.string.p_notif), if (has(Manifest.permission.POST_NOTIFICATIONS)) yes else no, onClick = { perms.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) })
                Line()
            }
            ItemRow(Icons.Rounded.Mic, stringResource(R.string.p_mic), if (has(Manifest.permission.RECORD_AUDIO)) yes else no, onClick = { perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) })
            Line()
            ItemRow(Icons.Rounded.PhotoCamera, stringResource(R.string.p_cam), if (has(Manifest.permission.CAMERA)) yes else no, onClick = { perms.launch(arrayOf(Manifest.permission.CAMERA)) })
            Line()
            ItemRow(Icons.Rounded.Layers, stringResource(R.string.p_overlay), if (Overlay.can(ctx)) yes else no, onClick = {
                open(ctx, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
            })
            Line()
            ItemRow(Icons.Rounded.BatterySaver, stringResource(R.string.p_battery), stringResource(R.string.p_battery_hint), onClick = {
                open(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
            })
        }

        Section(stringResource(R.string.s_about)) {
            ItemRow(Icons.Rounded.Info, stringResource(R.string.version), "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · Android ${Build.VERSION.RELEASE}", onClick = null)
            val last = remember(resumed) { Crash.lastError(ctx) }
            if (last != null) {
                Line()
                ItemRow(Icons.Rounded.BugReport, stringResource(R.string.last_error), stringResource(R.string.last_error_hint), onClick = { error = last })
            }
            Line()
            ItemRow(Icons.Rounded.Restore, stringResource(R.string.reset), null, onClick = { reset = true })
        }
        Spacer(Modifier.height(8.dp))
    }

    if (reset) AlertDialog(
        onDismissRequest = { reset = false },
        title = { Text(stringResource(R.string.reset)) },
        text = { Text(stringResource(R.string.reset_text)) },
        confirmButton = { TextButton(onClick = { reset = false; save { Prefs(welcomed = true) } }) { Text(stringResource(R.string.reset)) } },
        dismissButton = { TextButton(onClick = { reset = false }) { Text(stringResource(R.string.cancel)) } },
    )
    error?.let { text ->
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text(stringResource(R.string.last_error)) },
            text = { Text(text.take(1500), style = MaterialTheme.typography.bodySmall) },
            confirmButton = {
                TextButton(onClick = {
                    open(ctx, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                    error = null
                }) { Text(stringResource(R.string.crash_send)) }
            },
            dismissButton = { TextButton(onClick = { error = null }) { Text(stringResource(R.string.close)) } },
        )
    }
}
