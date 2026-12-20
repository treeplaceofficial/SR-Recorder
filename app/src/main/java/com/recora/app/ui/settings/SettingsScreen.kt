package com.recora.app.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.BrandingWatermark
import androidx.compose.material.icons.outlined.CallSplit
import androidx.compose.material.icons.outlined.CameraFront
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Equalizer
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FormatColorFill
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicExternalOn
import androidx.compose.material.icons.outlined.MobileOff
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Opacity
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoSizeSelectLarge
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.SaveAs
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.ScreenshotMonitor
import androidx.compose.material.icons.outlined.SpeakerGroup
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material.icons.outlined.VideoSettings
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.recora.app.R
import com.recora.app.core.Prefs
import com.recora.app.core.Settings as Store
import com.recora.app.media.Storage
import com.recora.app.overlay.Badge
import com.recora.app.overlay.Overlay
import com.recora.app.rec.BubbleService
import com.recora.app.rec.Rec
import com.recora.app.rec.engine.AudioCapture
import com.recora.app.rec.engine.Encoders
import com.recora.app.ui.ChoiceRow
import com.recora.app.ui.ColorDialog
import com.recora.app.ui.Gap
import com.recora.app.ui.Header
import com.recora.app.ui.ItemRow
import com.recora.app.ui.Lib
import com.recora.app.ui.SliderRow
import com.recora.app.ui.SwitchRow
import com.recora.app.ui.TextDialog
import com.recora.app.ui.TopBar
import com.recora.app.ui.openIntent
import com.recora.app.ui.openOverlaySettings
import com.recora.app.ui.plan
import com.recora.app.ui.prefs
import com.recora.app.ui.save
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val RES = listOf(0, 2160, 1440, 1080, 720, 480)
private val FPS = listOf(24, 30, 60, 90, 120, 144, 165, 240)
private val BITRATE = listOf(0, 4000, 8000, 12000, 16000, 24000, 40000, 60000, 80000)
private val RATES = listOf(44100, 48000)
private val ABR = listOf(96, 128, 192, 256, 320)
private val COUNT = listOf(0, 3, 5, 10)
private val LIMIT = listOf(0, 1, 5, 10, 15, 30, 60)
private val SIZES = listOf(0, 500, 1000, 2000, 4000)
private val PATTERNS = listOf("yyyy_MM_dd_HH_mm_ss", "yyyyMMdd_HHmmss", "yyyy-MM-dd_HH-mm-ss", "dd.MM.yyyy_HH.mm.ss")

private const val MAIN = 0
private const val MAGIC = 1
private const val STOPPING = 2
private const val LOGO = 3
private const val BANNER = 4

/** Changes a video value by hand: the profile becomes "own". */
private fun own(change: (Prefs) -> Prefs) = save { change(it).copy(profile = 0) }

@Composable
fun SettingsScreen() {
    var page by rememberSaveable { mutableIntStateOf(MAIN) }
    BackHandler(page != MAIN) { page = MAIN }
    val title = when (page) {
        MAGIC -> R.string.magic
        STOPPING -> R.string.stop_options
        LOGO -> R.string.logo
        BANNER -> R.string.banner
        else -> R.string.tab_settings
    }
    Column(Modifier.fillMaxSize()) {
        TopBar(stringResource(title), nav = if (page == MAIN) null else ({
            IconButton(onClick = { page = MAIN }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
        }))
        AnimatedContent(page, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "page") { pg ->
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer).verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
                when (pg) {
                    MAGIC -> Magic()
                    STOPPING -> Stopping()
                    LOGO -> Logo()
                    BANNER -> Banner()
                    else -> Main { page = it }
                }
            }
        }
    }
}

@Composable
private fun Main(go: (Int) -> Unit) {
    val ctx = LocalContext.current
    val p = prefs()
    val busy = Rec.state.collectAsState().value.busy
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            save { it.copy(folder = uri.toString()) }
            Lib.refresh(ctx)
        }.onFailure { Toast.makeText(ctx, R.string.err_folder, Toast.LENGTH_SHORT).show() }
    }
    val hevcOk = remember { Encoders.has(MediaFormat.MIMETYPE_VIDEO_HEVC) }
    val plan = remember(p.resolution, p.orientation) { plan(ctx, p) }
    val rates = remember(p.hevc, plan.w, plan.h) { runCatching { Encoders.rates(p.hevc, plan.w, plan.h, FPS) }.getOrDefault(emptyMap()) }
    var prefixEdit by remember { mutableStateOf(false) }

    if (busy) Text(stringResource(R.string.settings_busy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))

    Header(stringResource(R.string.h_control))
    ChoiceRow(Icons.Outlined.Timer, stringResource(R.string.countdown), COUNT.map { if (it == 0) ctx.getString(R.string.off) else ctx.getString(R.string.seconds, it) }, COUNT.indexOf(p.countdown).coerceAtLeast(0),
        sub = if (p.countdown == 0) ctx.getString(R.string.off) else ctx.getString(R.string.current, ctx.getString(R.string.seconds, p.countdown))) { i -> save { it.copy(countdown = COUNT[i]) } }
    ChoiceRow(Icons.Outlined.Memory, stringResource(R.string.engine), listOf(ctx.getString(R.string.engine_codec), ctx.getString(R.string.engine_recorder)), p.engine,
        sub = ctx.getString(if (p.engine == 0) R.string.engine_codec else R.string.engine_recorder) + if (p.engine == 1 && p.needsInner) "\n" + ctx.getString(R.string.engine_inner) else "") { i -> own { it.copy(engine = i) } }
    ItemRow(Icons.Outlined.AutoFixHigh, stringResource(R.string.magic), stringResource(R.string.magic_sub), onClick = { go(MAGIC) })
    ItemRow(Icons.Outlined.StopCircle, stringResource(R.string.stop_options), stringResource(R.string.stop_options_sub), onClick = { go(STOPPING) })
    SwitchRow(Icons.Outlined.MobileOff, stringResource(R.string.pause_screen_off), null, p.screenOff == 1) { v -> save { it.copy(screenOff = if (v) 1 else 0) } }
    SwitchRow(Icons.Outlined.TouchApp, stringResource(R.string.quick_btn), stringResource(R.string.quick_hint), p.quickBubble) { v ->
        if (v && !Overlay.can(ctx)) { openOverlaySettings(ctx); return@SwitchRow }
        save { it.copy(quickBubble = v) }
        if (v) BubbleService.start(ctx) else BubbleService.stop(ctx)
    }
    ItemRow(Icons.Outlined.Gesture, stringResource(R.string.touches), stringResource(R.string.touches_hint), onClick = {
        if (!openIntent(ctx, Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))) Toast.makeText(ctx, R.string.touches_off, Toast.LENGTH_LONG).show()
    })

    Gap()
    Header(stringResource(R.string.h_video))
    val profiles = listOf(R.string.prof_own, R.string.prof_stable, R.string.prof_balance, R.string.prof_max).map { ctx.getString(it) }
    ChoiceRow(Icons.Outlined.HighQuality, stringResource(R.string.profile), profiles, p.profile, sub = profiles[p.profile] + "\n" + ctx.getString(listOf(R.string.prof_own_sub, R.string.prof_stable_sub, R.string.prof_balance_sub, R.string.prof_max_sub)[p.profile])) { i ->
        save { Store.profile(it, i).let { n -> if (n.hevc && !hevcOk) n.copy(hevc = false) else n } }
    }
    val short = remember { screenShort(ctx) }
    val resNames = RES.map { if (it == 0) ctx.getString(R.string.res_native_n, short) else "${it}p" }
    // Larger than the screen gives no more detail, only a bigger file.
    val bigger = RES.filter { it > short }.map { RES.indexOf(it) }.toSet()
    ChoiceRow(Icons.Outlined.AspectRatio, stringResource(R.string.resolution), resNames, RES.indexOf(p.resolution).coerceAtLeast(0), disabled = bigger,
        sub = (if (p.resolution == 0) ctx.getString(R.string.res_native) else "${p.resolution}p") + " · ${plan.w}×${plan.h}") { i -> own { it.copy(resolution = RES[i]) } }
    ChoiceRow(Icons.Outlined.ScreenRotation, stringResource(R.string.orientation), listOf(ctx.getString(R.string.or_auto), ctx.getString(R.string.or_portrait), ctx.getString(R.string.or_landscape)), p.orientation) { i ->
        save { it.copy(orientation = i) }
    }
    val brNames = BITRATE.map { if (it == 0) ctx.getString(R.string.auto) else ctx.getString(R.string.mbps, it / 1000) }
    val brNow = if (p.bitrate == 0) ctx.getString(R.string.auto_value, String.format(Locale.US, "%.0f", plan.videoBps / 1e6)) else ctx.getString(R.string.mbps, p.bitrate / 1000)
    ChoiceRow(Icons.Outlined.Tune, stringResource(R.string.bitrate_t, brNow), brNames, BITRATE.indexOf(p.bitrate).coerceAtLeast(0), sub = ctx.getString(R.string.bitrate_sub)) { i -> own { it.copy(bitrate = BITRATE[i]) } }
    val hz = remember { com.recora.app.ui.displayHz(ctx) }
    val fpsNames = FPS.map { f ->
        when {
            f > hz + 1 -> ctx.getString(R.string.fps_screen, f, hz)
            else -> when (rates[f]) {
            0 -> ctx.getString(R.string.fps_no, f)
            1 -> ctx.getString(R.string.fps_maybe, f)
            else -> "$f FPS"
        } }
    }
    val fpsSub = if (p.fps > hz + 1) ctx.getString(R.string.fps_sub_screen, hz) else when (rates[p.fps]) {
        0 -> ctx.getString(R.string.fps_sub_no)
        1 -> ctx.getString(R.string.fps_sub_maybe)
        else -> ctx.getString(R.string.fps_sub_ok)
    }
    // Every rate can be chosen; the line says honestly what this phone will give.
    ChoiceRow(Icons.Outlined.Speed, stringResource(R.string.fps_t, p.fps), fpsNames, FPS.indexOf(p.fps).coerceAtLeast(2), sub = fpsSub) { i -> own { it.copy(fps = FPS[i]) } }
    ChoiceRow(Icons.Outlined.VideoSettings, stringResource(R.string.codec), listOf(ctx.getString(R.string.codec_avc), ctx.getString(if (hevcOk) R.string.codec_hevc else R.string.codec_hevc_no)), if (p.hevc && hevcOk) 1 else 0,
        disabled = if (hevcOk) emptySet() else setOf(1)) { i -> own { it.copy(hevc = i == 1 && hevcOk) } }
    if (Build.VERSION.SDK_INT >= 34) SwitchRow(Icons.Outlined.Fullscreen, stringResource(R.string.whole_screen), stringResource(R.string.whole_screen_hint), p.wholeScreen) { v -> save { it.copy(wholeScreen = v) } }

    Gap()
    Header(stringResource(R.string.h_files))
    val now = remember { Date() }
    val stamp = { pat: String -> SimpleDateFormat(pat, Locale.US).format(now) }
    ChoiceRow(Icons.Outlined.VideoFile, stringResource(R.string.name_format), PATTERNS.map { stamp(it) }, PATTERNS.indexOf(p.namePattern).coerceAtLeast(0), sub = p.namePattern) { i -> save { it.copy(namePattern = PATTERNS[i]) } }
    ItemRow(Icons.Outlined.TextFields, stringResource(R.string.prefix), (p.prefix.ifBlank { "—" }) + " → " + (if (p.prefix.isBlank()) "" else p.prefix.trim() + "_") + stamp(p.namePattern) + ".mp4", onClick = { prefixEdit = true })
    val tree = if (Storage.treeUsable(ctx, p.folder)) Storage.treeName(ctx, p.folder) else null
    ItemRow(Icons.Outlined.Folder, stringResource(R.string.folder), tree ?: stringResource(R.string.folder_default), onClick = { runCatching { folder.launch(null) } })
    if (tree != null) ItemRow(Icons.Outlined.Restore, stringResource(R.string.folder_reset), stringResource(R.string.folder_default), onClick = { save { it.copy(folder = "") }; Lib.refresh(ctx) })

    Gap()
    Header(stringResource(R.string.h_audio))
    SwitchRow(Icons.Outlined.Mic, stringResource(R.string.record_audio), stringResource(R.string.record_audio_sub), p.hasAudio) { v ->
        save { it.copy(audio = if (v) Prefs.AUDIO_MIC else Prefs.AUDIO_NONE) }
        if (v && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
    }
    val src = listOf(R.string.audio_mic_long, R.string.audio_inner_long, R.string.audio_both_long).map { ctx.getString(it) }
    ChoiceRow(Icons.Outlined.SpeakerGroup, stringResource(R.string.source), src, (p.audio - 1).coerceAtLeast(0), enabled = p.hasAudio,
        disabled = if (Build.VERSION.SDK_INT < 29) setOf(1, 2) else emptySet(),
        sub = if (p.hasAudio) src[(p.audio - 1).coerceAtLeast(0)] + if (p.needsInner) "\n" + ctx.getString(R.string.inner_hint) else "" else null) { i ->
        save { it.copy(audio = i + 1) }
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
    }
    val raw = remember { AudioCapture.hasRaw(ctx) }
    if (p.needsMic) SwitchRow(Icons.Outlined.MicExternalOn, stringResource(R.string.raw), stringResource(if (raw) R.string.raw_sub else R.string.raw_no), p.micRaw && raw, enabled = raw) { v -> save { it.copy(micRaw = v) } }
    if (p.audio == Prefs.AUDIO_BOTH) SwitchRow(Icons.Outlined.CallSplit, stringResource(R.string.split), stringResource(R.string.split_sub), p.split) { v -> save { it.copy(split = v) } }
    if (p.needsMic) SliderRow(Icons.Outlined.Equalizer, stringResource(R.string.mic_volume), p.micBoost.toFloat(), 25f..300f, 10, { "${it.toInt()}%" }) { v -> save { it.copy(micBoost = v.toInt()) } }
    ChoiceRow(Icons.Outlined.AudioFile, stringResource(R.string.audio_bitrate_t, p.audioBitrate), ABR.map { "$it Kbps" }, ABR.indexOf(p.audioBitrate).coerceAtLeast(1), enabled = p.hasAudio, sub = stringResource(R.string.audio_bitrate_sub)) { i -> save { it.copy(audioBitrate = ABR[i]) } }
    ChoiceRow(Icons.Outlined.GraphicEq, stringResource(R.string.sample_rate), RATES.map { "$it Hz" }, RATES.indexOf(p.sampleRate).coerceAtLeast(0), enabled = p.hasAudio) { i -> save { it.copy(sampleRate = RATES[i]) } }
    ChoiceRow(Icons.Outlined.SpeakerGroup, stringResource(R.string.channel), listOf(ctx.getString(R.string.mono), ctx.getString(R.string.stereo)), if (p.stereo) 1 else 0, enabled = p.hasAudio) { i -> save { it.copy(stereo = i == 1) } }

    Gap()
    Header(stringResource(R.string.h_camera))
    SwitchRow(Icons.Outlined.Videocam, stringResource(R.string.cam_on), stringResource(R.string.cam_hint), p.cam) { v ->
        save { it.copy(cam = v) }
        if (v && ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) perms.launch(arrayOf(Manifest.permission.CAMERA))
        if (v && !Overlay.can(ctx)) openOverlaySettings(ctx)
    }
    ChoiceRow(Icons.Outlined.CameraFront, stringResource(R.string.cam_which), listOf(ctx.getString(R.string.cam_front), ctx.getString(R.string.cam_back)), if (p.camFront) 0 else 1) { i -> save { it.copy(camFront = i == 0) } }
    ChoiceRow(Icons.Outlined.CropSquare, stringResource(R.string.cam_shape), listOf(ctx.getString(R.string.cam_circle), ctx.getString(R.string.cam_rounded)), if (p.camRound) 0 else 1) { i -> save { it.copy(camRound = i == 0) } }
    ChoiceRow(Icons.Outlined.PhotoSizeSelectLarge, stringResource(R.string.cam_size), listOf(R.string.small, R.string.middle, R.string.big).map { ctx.getString(it) }, p.camSize) { i -> save { it.copy(camSize = i) } }
    SliderRow(Icons.Outlined.Opacity, stringResource(R.string.cam_alpha), p.camAlpha, 0.3f..1f, 6, { "${(it * 100).toInt()}%" }) { v -> save { it.copy(camAlpha = v) } }

    Gap()
    Header(stringResource(R.string.h_overlay))
    ItemRow(Icons.Outlined.BrandingWatermark, stringResource(R.string.logo), stringResource(if (p.logoOn) R.string.shown else R.string.logo_sub), onClick = { go(LOGO) })
    ItemRow(Icons.Outlined.Title, stringResource(R.string.banner), if (p.textOn && p.text.isNotBlank()) p.text else stringResource(R.string.banner_sub), onClick = { go(BANNER) })

    Gap()
    Header(stringResource(R.string.h_shots))
    ChoiceRow(Icons.Outlined.Image, stringResource(R.string.shot_format), listOf("PNG", "JPEG", "WebP"), p.shotFormat) { i -> save { it.copy(shotFormat = i) } }
    if (p.shotFormat != 0) SliderRow(Icons.Outlined.ScreenshotMonitor, stringResource(R.string.shot_quality), p.shotQuality.toFloat(), 50f..100f, 9, { "${it.toInt()}" }) { v -> save { it.copy(shotQuality = v.toInt()) } }

    Gap()
    Header(stringResource(R.string.h_other))
    val night = listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark, R.string.theme_amoled).map { ctx.getString(it) }
    val nightNow = if (p.black && p.theme != 1) 3 else p.theme
    ChoiceRow(Icons.Outlined.DarkMode, stringResource(R.string.night), night, nightNow) { i ->
        save { it.copy(theme = if (i == 3) 2 else i, black = i == 3) }
    }
    if (Build.VERSION.SDK_INT >= 31) SwitchRow(Icons.Outlined.Palette, stringResource(R.string.dynamic), stringResource(R.string.dynamic_hint), p.dynamic) { v -> save { it.copy(dynamic = v) } }
    if (Build.VERSION.SDK_INT >= 33) ItemRow(Icons.Outlined.Language, stringResource(R.string.language), stringResource(R.string.language_hint), onClick = {
        openIntent(ctx, Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:" + ctx.packageName)))
    })
    Spacer(Modifier.height(8.dp))

    if (prefixEdit) TextDialog(stringResource(R.string.prefix), p.prefix, hint = stringResource(R.string.prefix_hint), onDismiss = { prefixEdit = false }) { v ->
        prefixEdit = false
        save { it.copy(prefix = v.trim().take(40)) }
    }
}

private fun screenShort(ctx: Context): Int = com.recora.app.ui.screenSize(ctx).let { minOf(it.w, it.h) }

/** The magic button: the floating button while recording. */
@Composable
private fun Magic() {
    val ctx = LocalContext.current
    val p = prefs()
    Header(stringResource(R.string.magic))
    SwitchRow(Icons.Outlined.Layers, stringResource(R.string.magic_show), stringResource(R.string.floating_hint), p.bubble) { v ->
        save { it.copy(bubble = v) }
        if (v && !Overlay.can(ctx)) openOverlaySettings(ctx)
    }
    SwitchRow(Icons.Outlined.Gesture, stringResource(R.string.magic_simple), stringResource(R.string.magic_simple_sub), p.simpleBubble, enabled = p.bubble) { v -> save { it.copy(simpleBubble = v) } }
    ChoiceRow(Icons.Outlined.FormatSize, stringResource(R.string.magic_size), listOf(R.string.small, R.string.middle, R.string.big).map { ctx.getString(it) }, p.bubbleSize, enabled = p.bubble) { i -> save { it.copy(bubbleSize = i) } }
    SliderRow(Icons.Outlined.Opacity, stringResource(R.string.magic_alpha), p.bubbleAlpha, 0.2f..1f, 7, { "${(it * 100).toInt()}%" }) { v -> save { it.copy(bubbleAlpha = v) } }
    SwitchRow(Icons.Outlined.Lock, stringResource(R.string.lock), stringResource(R.string.lock_sub), p.bubbleLock, enabled = p.bubble) { v -> save { it.copy(bubbleLock = v) } }
    Gap()
    Header(stringResource(R.string.h_between))
    SwitchRow(Icons.Outlined.TouchApp, stringResource(R.string.quick_btn), stringResource(R.string.quick_hint), p.quickBubble) { v ->
        if (v && !Overlay.can(ctx)) { openOverlaySettings(ctx); return@SwitchRow }
        save { it.copy(quickBubble = v) }
        if (v) BubbleService.start(ctx) else BubbleService.stop(ctx)
    }
}

/** Ways to stop: notification, shake, screen off, time and size limits. */
@Composable
private fun Stopping() {
    val ctx = LocalContext.current
    val p = prefs()
    Header(stringResource(R.string.stop_options))
    ItemRow(Icons.Outlined.Notifications, stringResource(R.string.stop_notif), stringResource(R.string.stop_notif_sub), onClick = null)
    SwitchRow(Icons.Outlined.Vibration, stringResource(R.string.shake), stringResource(R.string.shake_hint), p.shakeStop) { v -> save { it.copy(shakeStop = v) } }
    SwitchRow(Icons.Outlined.MobileOff, stringResource(R.string.stop_screen_off), stringResource(R.string.stop_screen_off_sub), p.screenOff == 2) { v -> save { it.copy(screenOff = if (v) 2 else 0) } }
    ChoiceRow(Icons.Outlined.Schedule, stringResource(R.string.limit), LIMIT.map { if (it == 0) ctx.getString(R.string.off) else ctx.getString(R.string.minutes, it) }, LIMIT.indexOf(p.maxMinutes).coerceAtLeast(0)) { i -> save { it.copy(maxMinutes = LIMIT[i]) } }
    val sizeNames = SIZES.map { if (it == 0) ctx.getString(R.string.off) else if (it >= 1000) ctx.getString(R.string.gb, it / 1000) else ctx.getString(R.string.mb, it) }
    ChoiceRow(Icons.Outlined.SaveAs, stringResource(R.string.auto_file), sizeNames, SIZES.indexOf(p.sizeLimitMb).coerceAtLeast(0),
        sub = (if (p.sizeLimitMb == 0) ctx.getString(R.string.off) else ctx.getString(R.string.auto_file_on, sizeNames[SIZES.indexOf(p.sizeLimitMb).coerceAtLeast(0)])) + "\n" + ctx.getString(R.string.auto_file_sub)) { i ->
        save { it.copy(sizeLimitMb = SIZES[i]) }
    }
}

/** Copies the chosen picture to the app's files, no larger than 512 px. */
private fun keepLogo(ctx: Context, uri: Uri): Boolean = runCatching {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
    var s = 1
    while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 512) s *= 2
    val b = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) } ?: return false
    val k = 512f / maxOf(b.width, b.height)
    val out = if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) else b
    val f: File = Badge.logoFile(ctx)
    f.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    true
}.getOrDefault(false)

@Composable
private fun Logo() {
    val ctx = LocalContext.current
    val p = prefs()
    var has by remember { mutableStateOf(Badge.logoFile(ctx).exists()) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            if (keepLogo(ctx, uri)) { has = true; save { it.copy(logoOn = true) } } else Toast.makeText(ctx, R.string.err_logo, Toast.LENGTH_SHORT).show()
        }
    }
    Header(stringResource(R.string.logo))
    SwitchRow(Icons.Outlined.BrandingWatermark, stringResource(R.string.logo_show), stringResource(if (has) R.string.drag_hint else R.string.logo_need), p.logoOn && has) { v ->
        if (v && !has) { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)); return@SwitchRow }
        save { it.copy(logoOn = v) }
        if (v && !Overlay.can(ctx)) openOverlaySettings(ctx)
    }
    ItemRow(Icons.Outlined.Image, stringResource(R.string.logo_pick), stringResource(if (has) R.string.logo_change else R.string.logo_none), onClick = {
        pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    })
    SliderRow(Icons.Outlined.PhotoSizeSelectLarge, stringResource(R.string.size), p.logoSize.toFloat(), 32f..256f, 13, { "${it.toInt()} dp" }) { v -> save { it.copy(logoSize = v.toInt()) } }
    SliderRow(Icons.Outlined.Opacity, stringResource(R.string.cam_alpha), p.logoAlpha, 0.2f..1f, 7, { "${(it * 100).toInt()}%" }) { v -> save { it.copy(logoAlpha = v) } }
    SwitchRow(Icons.Outlined.Lock, stringResource(R.string.lock), stringResource(R.string.lock_sub), p.logoLock) { v -> save { it.copy(logoLock = v) } }
}

@Composable
private fun Banner() {
    val ctx = LocalContext.current
    val p = prefs()
    var editing by remember { mutableStateOf(false) }
    var color by remember { mutableIntStateOf(-1) }
    Header(stringResource(R.string.banner))
    SwitchRow(Icons.Outlined.Title, stringResource(R.string.banner_show), stringResource(R.string.drag_hint), p.textOn) { v ->
        if (v && p.text.isBlank()) { editing = true; return@SwitchRow }
        save { it.copy(textOn = v) }
        if (v && !Overlay.can(ctx)) openOverlaySettings(ctx)
    }
    ItemRow(Icons.Outlined.TextFields, stringResource(R.string.banner_text), p.text.ifBlank { stringResource(R.string.banner_empty) }, onClick = { editing = true })
    SliderRow(Icons.Outlined.FormatSize, stringResource(R.string.text_size), p.textSize.toFloat(), 10f..48f, 18, { "${it.toInt()} sp" }) { v -> save { it.copy(textSize = v.toInt()) } }
    ItemRow(Icons.Outlined.Palette, stringResource(R.string.text_color), null, onClick = { color = 0 }) { Swatch(p.textColor) }
    ItemRow(Icons.Outlined.FormatColorFill, stringResource(R.string.text_bg), null, onClick = { color = 1 }) { Swatch(p.textBg) }
    SwitchRow(Icons.Outlined.Lock, stringResource(R.string.lock), stringResource(R.string.lock_sub), p.textLock) { v -> save { it.copy(textLock = v) } }

    if (editing) TextDialog(stringResource(R.string.banner_text), p.text, onDismiss = { editing = false }) { v ->
        editing = false
        save { it.copy(text = v.take(120), textOn = v.isNotBlank()) }
        if (v.isNotBlank() && !Overlay.can(ctx)) openOverlaySettings(ctx)
    }
    if (color >= 0) ColorDialog(stringResource(if (color == 0) R.string.text_color else R.string.text_bg), if (color == 0) p.textColor else p.textBg, onDismiss = { color = -1 }) { c ->
        val which = color
        color = -1
        save { if (which == 0) it.copy(textColor = c) else it.copy(textBg = c) }
    }
}

@Composable
private fun Swatch(c: Int) {
    androidx.compose.foundation.layout.Box(
        Modifier.padding(end = 8.dp).size(28.dp).clip(CircleShape)
            .background(if (c == 0) MaterialTheme.colorScheme.surfaceVariant else Color(c))
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
    )
}
