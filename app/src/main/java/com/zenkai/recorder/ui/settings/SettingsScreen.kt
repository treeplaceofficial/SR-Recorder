package com.zenkai.recorder.ui.settings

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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.SettingsVoice
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.foundation.clickable
import kotlinx.coroutines.launch
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.RadioButtonChecked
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
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.zenkai.recorder.R
import com.zenkai.recorder.core.Prefs
import com.zenkai.recorder.core.Settings as Store
import com.zenkai.recorder.media.Storage
import com.zenkai.recorder.rec.Watermark
import com.zenkai.recorder.overlay.Overlay
import com.zenkai.recorder.rec.BubbleService
import com.zenkai.recorder.rec.engine.Quality
import com.zenkai.recorder.rec.engine.Rates
import com.zenkai.recorder.rec.engine.Verified
import com.zenkai.recorder.rec.Rec
import com.zenkai.recorder.rec.engine.AudioCapture
import com.zenkai.recorder.rec.engine.Encoders
import com.zenkai.recorder.ui.ChoiceRow
import com.zenkai.recorder.ui.ColorDialog
import com.zenkai.recorder.ui.Chrome
import com.zenkai.recorder.ui.Group
import com.zenkai.recorder.ui.Header
import com.zenkai.recorder.ui.ItemRow
import com.zenkai.recorder.ui.Lib
import com.zenkai.recorder.ui.MenuRow
import com.zenkai.recorder.ui.Note
import com.zenkai.recorder.ui.Viewfinder
import com.zenkai.recorder.ui.rowColor
import com.zenkai.recorder.ui.SliderRow
import com.zenkai.recorder.ui.SwitchRow
import com.zenkai.recorder.ui.TextDialog
import com.zenkai.recorder.ui.TopBar
import com.zenkai.recorder.ui.openIntent
import com.zenkai.recorder.ui.openOverlaySettings
import com.zenkai.recorder.ui.plan
import com.zenkai.recorder.ui.fmtSize
import com.zenkai.recorder.ui.prefs
import com.zenkai.recorder.ui.save
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class FpsMenu(val values: List<Int>, val names: List<String>, val off: Set<Int>, val heads: Map<Int, String>)
private const val CUSTOM_BR = -2
private val BITRATE = listOf(-1, 0, 1000, 2000, 4000, 6000, 8000, 10000, 12000, 16000, 20000, 25000, 30000, 40000, 50000, 60000, 80000, 100000, 120000, 150000, 200000, CUSTOM_BR)
private val KEYS = listOf(1, 2, 3, 5)
private val RATES = listOf(22050, 32000, 44100, 48000)
private val ABR = listOf(64, 96, 128, 160, 192, 256, 320)
private val RES_NAMES = mapOf(2160 to "2160p (4K)", 1440 to "1440p (2K)", 1080 to "1080p (Full HD)", 900 to "900p", 720 to "720p (HD)", 540 to "540p", 480 to "480p", 360 to "360p", 240 to "240p")
private val ASPECT_NOTES = mapOf(1 to R.string.asp_vertical, 2 to R.string.asp_horizontal, 5 to R.string.asp_square, 6 to R.string.asp_insta, 10 to R.string.asp_cinema)
private val COUNT = listOf(0, 3, 5, 10)
private val LIMIT = listOf(0, 1, 5, 10, 15, 30, 60)
private val SIZES = listOf(0, 500, 1000, 2000, 4000)
private val PATTERNS = listOf("yyyy_MM_dd_HH_mm_ss", "yyyyMMdd_HHmmss", "yyyy-MM-dd_HH-mm-ss", "dd.MM.yyyy_HH.mm.ss")

private const val MAIN = 0
private const val MAGIC = 1
private const val LOGO = 3
private const val BANNER = 4
private const val VIDEO = 5
private const val SOUND = 6
private const val CONTROL = 7
private const val CAMERA = 8
private const val FILES = 9
private const val ISLAND = 10
private const val LOOK = 11

/** Changes a video value by hand: the profile becomes "own". */
private fun own(change: (Prefs) -> Prefs) = save { change(it).copy(profile = 0) }

@Composable
fun SettingsScreen() {
    var page by rememberSaveable { mutableIntStateOf(MAIN) }
    BackHandler(page != MAIN) { page = MAIN }
    val title = when (page) {
        VIDEO -> R.string.h_video
        SOUND -> R.string.h_audio
        CONTROL -> R.string.h_control
        MAGIC -> R.string.magic
        CAMERA -> R.string.h_camera
        LOGO -> R.string.logo
        BANNER -> R.string.banner
        FILES -> R.string.h_files
        ISLAND -> R.string.h_island
        LOOK -> R.string.h_look
        else -> R.string.tab_settings
    }
    // Inside a section the round button would lie on the switches; the menu and every other tab keep it.
    DisposableEffect(page) {
        Chrome.fab.value = page == MAIN
        onDispose { Chrome.fab.value = true }
    }
    val busy = Rec.state.collectAsState().value.busy
    Column(Modifier.fillMaxSize()) {
        TopBar(stringResource(title), nav = if (page == MAIN) null else ({
            IconButton(onClick = { page = MAIN }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
        }))
        AnimatedContent(page, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "page") { pg ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
                if (busy) Note(stringResource(R.string.settings_busy))
                when (pg) {
                    VIDEO -> Video()
                    SOUND -> Sound()
                    CONTROL -> Control()
                    MAGIC -> Magic()
                    CAMERA -> Camera()
                    LOGO -> Logo()
                    BANNER -> Banner()
                    FILES -> Files()
                    ISLAND -> Group { Island(prefs()) }
                    LOOK -> Look()
                    else -> Main { page = it }
                }
            }
        }
    }
}

/** The menu: each section with what is chosen in it now. */
@Composable
private fun Main(go: (Int) -> Unit) {
    val ctx = LocalContext.current
    val p = prefs()
    val plan = remember(p) { plan(ctx, p) }
    val off = stringResource(R.string.off)
    val sound = stringResource(listOf(R.string.audio_none, R.string.audio_mic, R.string.audio_inner, R.string.audio_both)[p.audio.coerceIn(0, 3)])
    val over = Overlay.possible(ctx)
    val tree = if (Storage.treeUsable(ctx, p.folder)) Storage.treeName(ctx, p.folder) else null
    Header(stringResource(R.string.m_record))
    Group {
        MenuRow(Icons.Outlined.HighQuality, stringResource(R.string.h_video), "${plan.w}×${plan.h}, ${plan.fps} FPS, ${com.zenkai.recorder.ui.codecName(plan.q.mime)}") { go(VIDEO) }
        MenuRow(Icons.Outlined.GraphicEq, stringResource(R.string.h_audio), sound) { go(SOUND) }
        MenuRow(Icons.Outlined.Timer, stringResource(R.string.h_control), stringResource(R.string.m_control)) { go(CONTROL) }
        MenuRow(Icons.Outlined.RadioButtonChecked, stringResource(R.string.magic), stringResource(R.string.magic_sub)) { go(MAGIC) }
    }
    Header(stringResource(R.string.m_frame))
    Group {
        MenuRow(Icons.Outlined.Videocam, stringResource(R.string.h_camera), if (p.cam && over) stringResource(R.string.shown) else off) { go(CAMERA) }
        MenuRow(Icons.Outlined.BrandingWatermark, stringResource(R.string.logo), if (p.logoOn && Watermark.logoFile(ctx).exists()) stringResource(R.string.shown) else off) { go(LOGO) }
        MenuRow(Icons.Outlined.Title, stringResource(R.string.banner), if (p.textOn && p.text.isNotBlank()) p.text else off) { go(BANNER) }
    }
    Header(stringResource(R.string.m_app))
    Group {
        MenuRow(Icons.Outlined.Folder, stringResource(R.string.h_files), tree ?: stringResource(R.string.folder_default)) { go(FILES) }
        MenuRow(Icons.Outlined.Notifications, stringResource(R.string.h_island), stringResource(if (p.island) R.string.shown else R.string.off)) { go(ISLAND) }
        MenuRow(Icons.Outlined.Palette, stringResource(R.string.h_look), stringResource(R.string.m_look)) { go(LOOK) }
    }
}

/** Picture: what will come out, then the choices from the simple to the special. */
@Composable
private fun Video() {
    val ctx = LocalContext.current
    val p = prefs()
    val plan = remember(p) { plan(ctx, p) }
    var sizeEdit by remember { mutableStateOf(false) }
    var brEdit by remember { mutableStateOf(false) }
    Summary(plan, p)
    Group {
        val known = com.zenkai.recorder.rec.engine.PhoneTest.of(p, plan.hz)
        val profiles = listOf(R.string.prof_own, R.string.prof_stable, R.string.prof_balance, R.string.prof_max, R.string.prof_save).map { ctx.getString(it) }
        val profNow = p.profile.coerceIn(0, 4)
        ChoiceRow(Icons.Outlined.HighQuality, stringResource(R.string.profile), profiles, profNow, sub = ctx.getString(listOf(R.string.prof_own_sub, R.string.prof_stable_sub, R.string.prof_balance_sub, R.string.prof_max_sub, R.string.prof_save_sub)[profNow])) { i ->
            save { Store.profile(it, i, known.steady()) }
        }
        TestRow(p, plan)
    }
    Header(stringResource(R.string.v_frame))
    Group {
        // Shape of the picture: the screen's own, a common format, or the person's own size.
        val aspectNames = Quality.ASPECTS.mapIndexed { i, a ->
            when {
                i == 0 -> ctx.getString(R.string.aspect_screen)
                i == Quality.CUSTOM -> ctx.getString(R.string.aspect_custom)
                else -> "${a.first}:${a.second}" + (ASPECT_NOTES[i]?.let { " — " + ctx.getString(it) } ?: "")
            }
        }
        ChoiceRow(Icons.Outlined.Crop, stringResource(R.string.aspect), aspectNames, p.aspect.coerceIn(0, Quality.CUSTOM),
            value = aspectNames[p.aspect.coerceIn(0, Quality.CUSTOM)].substringBefore(" — ") + ", ${plan.w}×${plan.h}", hint = stringResource(R.string.h2_aspect)) { i ->
            save { it.copy(aspect = i) }
            if (i == Quality.CUSTOM) sizeEdit = true
        }
        if (p.aspect != 0) ChoiceRow(Icons.Outlined.FitScreen, stringResource(R.string.fit_mode), listOf(ctx.getString(R.string.fit_crop), ctx.getString(R.string.fit_bars)), p.fit.coerceIn(0, 1),
            sub = ctx.getString(if (p.fit == 0) R.string.fit_crop_sub else R.string.fit_bars_sub)) { i -> save { it.copy(fit = i) } }
        if (p.aspect == Quality.CUSTOM) ItemRow(Icons.Outlined.AspectRatio, stringResource(R.string.custom_size), stringResource(R.string.custom_size_sub), value = "${p.customW}×${p.customH}", onClick = { sizeEdit = true })
        else {
            val screen = remember { com.zenkai.recorder.ui.screenSize(ctx) }
            // The screen first, then smaller sizes, and sizes above the screen last under their own caption.
            val res = remember(p, screen) {
                val short = minOf(screen.w, screen.h)
                val sized = Quality.SHORT_SIDES.map { r -> r to Quality.size(p.copy(resolution = r), screen.w, screen.h) }
                val up = sized.filter { (r, wh) -> r != 0 && minOf(wh.first, wh.second) > short + 2 }.sortedBy { (r, _) -> r }
                val down = sized.filter { it !in up }
                val order = down + up
                // How much a minute takes, when that differs between sizes (at a fixed bitrate it does not).
                val perMin = order.map { (r, _) -> plan(ctx, p.copy(resolution = r)).bytesPerSecond * 60 }
                val showSize = perMin.distinct().size > 1
                val names = order.mapIndexed { i, (r, wh) ->
                    val name = if (r == 0) ctx.getString(R.string.res_native) else RES_NAMES[r] ?: "${r}p"
                    "$name — ${wh.first}×${wh.second}" + if (showSize) " · " + ctx.getString(R.string.per_min, fmtSize(ctx, perMin[i])) else ""
                }
                Triple(order.map { it.first }, names, if (up.isEmpty()) emptyMap() else mapOf(down.size to ctx.getString(R.string.res_up_header)))
            }
            val (resOrder, resNames, resHeaders) = res
            val resNow = resOrder.indexOf(p.resolution).coerceAtLeast(0)
            val upNow = plan.q.upscaled || minOf(plan.w, plan.h) > minOf(screen.w, screen.h) + 2
            ChoiceRow(Icons.Outlined.AspectRatio, stringResource(R.string.resolution), resNames, resNow, headers = resHeaders,
                sub = if (upNow) ctx.getString(R.string.res_up_sub) else null, hint = stringResource(R.string.h2_resolution)) { i ->
                own { it.copy(resolution = resOrder[i]) }
            }
        }
        if (p.aspect == 0) ChoiceRow(Icons.Outlined.ScreenRotation, stringResource(R.string.orientation), listOf(ctx.getString(R.string.or_auto), ctx.getString(R.string.or_portrait), ctx.getString(R.string.or_landscape)), p.orientation, hint = stringResource(R.string.h2_orientation)) { i ->
            save { it.copy(orientation = i) }
        }
        if (Build.VERSION.SDK_INT >= 34) SwitchRow(Icons.Outlined.Fullscreen, stringResource(R.string.whole_screen), stringResource(R.string.whole_screen_hint), p.wholeScreen) { v -> save { it.copy(wholeScreen = v) } }
    }
    Header(stringResource(R.string.v_motion))
    Group {
        // Every menu reads the same way: what this phone does, best first; what goes beyond it, below under a caption.
        val hz = plan.hz
        val encMax = plan.caps?.maxFps ?: hz
        // Every rate the screen has at this resolution, the usual ones up to it, and above it the rest in grey with the reason.
        val fpsMenu = remember(hz, encMax, plan.w, plan.h, p.hzSeen) {
            val rows = Rates.list(Quality.rates(ctx), p.hzSeen, encMax)
            val inside = rows.filter { it.why != Rates.Why.SCREEN }.sortedByDescending { it.fps }
            val above = rows.filter { it.why == Rates.Why.SCREEN }.sortedBy { it.fps }
            // Where the encoder is the limit, the way out is a smaller picture: name the first one that works.
            fun wayOut(f: Int): String {
                val short = minOf(plan.w, plan.h)
                val size = listOf(1440, 1080, 720, 540).firstOrNull { s ->
                    s < short && (com.zenkai.recorder.rec.engine.Encoders.caps(plan.q.mime, plan.w * s / short and 1.inv(), plan.h * s / short and 1.inv())?.maxFps ?: 0) >= f
                }
                return if (size != null) ctx.getString(R.string.fps_at, f, "${size}p") else ctx.getString(R.string.fps_no, f)
            }
            val names = inside.map { r -> if (r.why == Rates.Why.ENCODER) wayOut(r.fps) else if (r.fps == hz) ctx.getString(R.string.fps_top, r.fps) else "${r.fps} FPS" } +
                above.map { r -> ctx.getString(R.string.fps_screen, r.fps, hz) }
            val off = (inside + above).withIndex().filter { it.value.why != Rates.Why.OK }.map { it.index }.toSet()
            FpsMenu((inside + above).map { if (it.fps == hz && it.why == Rates.Why.OK) 0 else it.fps }, names, off, if (above.isEmpty()) emptyMap() else mapOf(inside.size to ctx.getString(R.string.fps_up_header)))
        }
        val fpsNow = fpsMenu.values.indexOf(if (p.fps >= hz) 0 else p.fps)
        val fpsSub = when {
            p.fps > hz -> ctx.getString(R.string.fps_sub_screen, hz)
            p.fps == 0 || p.fps == hz -> ctx.getString(R.string.fps_sub_max)
            encMax < p.fps -> ctx.getString(R.string.fps_sub_no)
            else -> ctx.getString(R.string.fps_sub_ok)
        } + if (p.rungText.isNotEmpty() && p.rungSig == Quality.rungSig(plan.q, p)) "\n" + ctx.getString(R.string.rung_mark, p.rungText) else ""
        ChoiceRow(Icons.Outlined.Speed, stringResource(R.string.fps_t2), fpsMenu.names, fpsNow, headers = fpsMenu.heads, disabled = fpsMenu.off, value = "${if (p.fps == 0) plan.fps else minOf(p.fps, hz)} FPS", sub = fpsSub, hint = stringResource(R.string.h2_fps_t2)) { i -> own { it.copy(fps = fpsMenu.values[i]) } }
        SwitchRow(Icons.Outlined.Timer, stringResource(R.string.cfr), stringResource(if (p.cfr) R.string.cfr_on else R.string.cfr_off) + if (p.cfr && p.engine == 1) "\n" + stringResource(R.string.cfr_engine) else "", p.cfr) { v -> save { it.copy(cfr = v) } }

        val maxBr = plan.caps?.maxBitrate ?: Int.MAX_VALUE
        val mb = { bps: Long -> String.format(Locale.US, if (bps < 10_000_000) "%.1f" else "%.0f", bps / 1e6) }
        val autoBr = com.zenkai.recorder.rec.engine.Geometry.autoBitrate(plan.w, plan.h, plan.fps, plan.hevc).toLong().coerceAtMost(maxBr.toLong())
        val brMenu = run {
            val known = maxBr < Int.MAX_VALUE
            // A fixed amount equal to the maximum would only repeat the first line.
            val presets = BITRATE.filter { it > 0 && it * 1000L != maxBr.toLong() }
            val inside = presets.filter { !known || it * 1000L < maxBr }.sortedDescending()
            val above = presets.filter { known && it * 1000L > maxBr }
            val vals = listOf(-1, 0) + inside + CUSTOM_BR + above
            val names = listOf(
                if (known) ctx.getString(R.string.br_max, mb(maxBr.toLong())) else ctx.getString(R.string.br_max_unknown),
                ctx.getString(R.string.br_auto, mb(autoBr)),
            ) + inside.map { ctx.getString(R.string.mbps, it / 1000) } + ctx.getString(R.string.br_custom) +
                above.map { ctx.getString(R.string.mbps, it / 1000) }
            val heads = if (above.isEmpty()) emptyMap() else mapOf(vals.indexOf(above.first()) to ctx.getString(R.string.br_up_header, mb(maxBr.toLong())))
            val off = above.map { vals.indexOf(it) }.toSet()
            listOf(vals, names, heads, off)
        }
        @Suppress("UNCHECKED_CAST") val brVals = brMenu[0] as List<Int>
        @Suppress("UNCHECKED_CAST") val brNames = brMenu[1] as List<String>
        @Suppress("UNCHECKED_CAST") val brHeads = brMenu[2] as Map<Int, String>
        @Suppress("UNCHECKED_CAST") val brOff = brMenu[3] as Set<Int>
        val brIndex = when {
            p.bitrate > 0 && p.bitrate * 1000L == maxBr.toLong() -> 0
            else -> brVals.indexOf(p.bitrate).let { if (it < 0) brVals.indexOf(CUSTOM_BR) else it }
        }
        ChoiceRow(Icons.Outlined.Tune, stringResource(R.string.bitrate_t), brNames, brIndex, value = ctx.getString(R.string.mbps_s, mb(plan.videoBps)),
            disabled = brOff, headers = brHeads,
            sub = ctx.getString(R.string.bitrate_sub) + (if (maxBr < Int.MAX_VALUE) "\n" + ctx.getString(R.string.br_limit, mb(maxBr.toLong())) else "") +
                (if (plan.bytesPerSecond > 0) "\n" + ctx.getString(R.string.per_hour, com.zenkai.recorder.ui.fmtSize(ctx, plan.bytesPerSecond * 3600)) else "")) { i ->
            if (brVals[i] == CUSTOM_BR) brEdit = true else own { it.copy(bitrate = brVals[i]) }
        }
        // Lowering the quality is the person's choice, never done in secret.
        SwitchRow(Icons.Outlined.Thermostat, stringResource(R.string.heat_save), stringResource(R.string.heat_save_sub), p.heatSave) { v -> save { it.copy(heatSave = v) } }

    }
    Header(stringResource(R.string.v_codec))
    Group {
        // Video types: the ones this phone encodes, then the ones it lacks, greyed.
        val hevcOk = remember { Encoders.has(MediaFormat.MIMETYPE_VIDEO_HEVC) }
        val av1Ok = remember { Encoders.av1() }
        val autoHevc = remember(plan.q.outW, plan.q.outH) { Encoders.bestHevc(plan.q.outW, plan.q.outH) }
        val codecMenu = run {
            data class C(val key: Int, val name: String, val ok: Boolean)
            val all = listOf(
                C(0, ctx.getString(R.string.codec_auto, if (autoHevc) "H.265" else "H.264"), true),
                C(2, ctx.getString(if (hevcOk) R.string.codec_hevc else R.string.codec_hevc_no), hevcOk),
                C(1, ctx.getString(R.string.codec_avc), true),
                C(3, ctx.getString(if (av1Ok) R.string.codec_av1 else R.string.codec_av1_no), av1Ok),
            )
            val inside = all.filter { it.ok }
            val outside = all.filter { !it.ok }
            val list = inside + outside
            Triple(list, if (outside.isEmpty()) emptyMap() else mapOf(inside.size to ctx.getString(R.string.codec_no_header)), outside.map { list.indexOf(it) }.toSet())
        }
        val (codecList, codecHeads, codecOff) = codecMenu
        val codecKey = when { p.codecAuto -> 0; p.av1 && av1Ok -> 3; p.hevc && hevcOk -> 2; else -> 1 }
        val codecIndex = codecList.indexOfFirst { it.key == codecKey }.coerceAtLeast(0)
        ChoiceRow(Icons.Outlined.VideoSettings, stringResource(R.string.codec), codecList.map { it.name }, codecIndex, disabled = codecOff, headers = codecHeads,
            sub = plan.caps?.let { ctx.getString(if (it.hardware) R.string.enc_hw else R.string.enc_sw, it.name) }, hint = stringResource(R.string.h2_codec)) { i ->
            val k = codecList[i].key
            own { it.copy(codecAuto = k == 0, hevc = k == 2, av1 = k == 3) }
        }
        val modeAll = listOf(0 to ctx.getString(R.string.mode_vbr), 1 to ctx.getString(R.string.mode_cbr), 2 to ctx.getString(R.string.mode_cq))
        val modeNo = buildSet { if (plan.caps?.cbr == false) add(1); if (plan.caps?.cq != true) add(2) }
        val modeList = modeAll.filter { it.first !in modeNo } + modeAll.filter { it.first in modeNo }
        val modeHeads = if (modeNo.isEmpty()) emptyMap() else mapOf(modeAll.size - modeNo.size to ctx.getString(R.string.mode_no_header))
        val modeIndex = modeList.indexOfFirst { it.first == p.bitrateMode.coerceIn(0, 2) }.coerceAtLeast(0)
        ChoiceRow(Icons.Outlined.Equalizer, stringResource(R.string.bitrate_mode), modeList.map { it.second }, modeIndex,
            disabled = modeList.indices.filter { modeList[it].first in modeNo }.toSet(), headers = modeHeads,
            sub = if (p.bitrateMode in modeNo) ctx.getString(R.string.mode_fallback) else null, hint = stringResource(R.string.h2_bitrate_mode)) { i -> own { it.copy(bitrateMode = modeList[i].first) } }
        ChoiceRow(Icons.Outlined.Key, stringResource(R.string.key_interval), KEYS.map { ctx.getString(R.string.key_every, it) }, KEYS.indexOf(p.keySec).coerceAtLeast(0),
            sub = ctx.getString(R.string.key_sub)) { i -> save { it.copy(keySec = KEYS[i]) } }
        ChoiceRow(Icons.Outlined.Memory, stringResource(R.string.engine), listOf(ctx.getString(R.string.engine_codec), ctx.getString(R.string.engine_recorder)), p.engine,
            sub = if (p.engine == 1 && p.needsInner) ctx.getString(R.string.engine_inner) else null, hint = stringResource(R.string.h2_engine)) { i -> own { it.copy(engine = i) } }
    }
    if (sizeEdit) TextDialog(stringResource(R.string.custom_size), "${p.customW}x${p.customH}", hint = stringResource(R.string.custom_size_hint), onDismiss = { sizeEdit = false }) { v ->
        sizeEdit = false
        val m = Regex("(\\d{2,5})\\s*[x×*хХ:]\\s*(\\d{2,5})").find(v)
        if (m != null) {
            val w = m.groupValues[1].toInt().coerceIn(128, 8192) and 1.inv()
            val h = m.groupValues[2].toInt().coerceIn(128, 8192) and 1.inv()
            save { it.copy(customW = w, customH = h, aspect = Quality.CUSTOM) }
        } else Toast.makeText(ctx, R.string.custom_size_bad, Toast.LENGTH_SHORT).show()
    }
    if (brEdit) TextDialog(stringResource(R.string.br_custom), if (p.bitrate > 0) (p.bitrate / 1000).toString() else "", number = true, hint = stringResource(R.string.br_custom_hint), onDismiss = { brEdit = false }) { v ->
        brEdit = false
        v.trim().replace(',', '.').toDoubleOrNull()?.let { m -> own { it.copy(bitrate = (m * 1000).toInt().coerceIn(500, 400_000)) } }
    }
}

/** Sound: where it comes from, the microphone and loudness, the quality. */
@Composable
private fun Sound() {
    val ctx = LocalContext.current
    val p = prefs()
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    Group {
        SwitchRow(Icons.Outlined.Mic, stringResource(R.string.record_audio), stringResource(R.string.record_audio_sub), p.hasAudio) { v ->
            save { it.copy(audio = if (v) Prefs.AUDIO_MIC else Prefs.AUDIO_NONE) }
            if (v && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
        val src = listOf(R.string.audio_mic_long, R.string.audio_inner_long, R.string.audio_both_long).map { ctx.getString(it) }
        ChoiceRow(Icons.Outlined.SpeakerGroup, stringResource(R.string.source), src, (p.audio - 1).coerceAtLeast(0), enabled = p.hasAudio,
            disabled = if (Build.VERSION.SDK_INT < 29) setOf(1, 2) else emptySet(), headers = if (Build.VERSION.SDK_INT < 29) mapOf(1 to ctx.getString(R.string.rd_inner_no)) else emptyMap(),
            sub = if (p.needsInner) ctx.getString(R.string.inner_hint) else null, hint = stringResource(R.string.h2_source)) { i ->
            save { it.copy(audio = i + 1) }
            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
        if (p.audio == Prefs.AUDIO_BOTH) SwitchRow(Icons.Outlined.CallSplit, stringResource(R.string.split), stringResource(R.string.split_sub), p.split) { v -> save { it.copy(split = v) } }
    }
    if (p.needsMic || p.needsInner) {
        Header(stringResource(R.string.a_level))
        Group {
            val raw = remember { AudioCapture.hasRaw(ctx) }
            if (p.needsMic) SwitchRow(Icons.Outlined.MicExternalOn, stringResource(R.string.raw), stringResource(if (raw) R.string.raw_sub else R.string.raw_no), p.micRaw && raw, enabled = raw) { v -> save { it.copy(micRaw = v) } }
            if (p.needsMic) {
                // Which microphone: the phone's choice, or one the person picks (built-in, wired, USB).
                val inputs = remember(p.audio) { AudioCapture.inputs(ctx) }
                if (inputs.isNotEmpty()) {
                    val names = listOf(ctx.getString(R.string.mic_auto)) + inputs.map { micName(ctx, it) }
                    val now = (inputs.indexOfFirst { it.key == p.micDevice } + 1).coerceAtLeast(0)
                    ChoiceRow(Icons.Outlined.SettingsVoice, stringResource(R.string.mic_device), names, now,
                        sub = if (p.micDevice.isNotEmpty() && now == 0) ctx.getString(R.string.mic_gone) else null, hint = stringResource(R.string.h2_mic_device)) { i ->
                        save { it.copy(micDevice = if (i == 0) "" else inputs[i - 1].key) }
                    }
                }
            }
            if (p.needsMic) SliderRow(Icons.Outlined.Equalizer, stringResource(R.string.mic_volume), p.micBoost.toFloat(), 25f..300f, 10, { "${it.toInt()}%" }, hint = stringResource(R.string.h2_mic_volume)) { v -> save { it.copy(micBoost = v.toInt()) } }
            if (p.needsInner && Build.VERSION.SDK_INT >= 29) SliderRow(Icons.Outlined.Equalizer, stringResource(R.string.inner_volume), p.innerVolume.toFloat(), 0f..200f, 7, { "${it.toInt()}%" }, hint = stringResource(R.string.h2_inner_volume)) { v -> save { it.copy(innerVolume = v.toInt()) } }
            if (p.needsMic && remember { android.media.audiofx.NoiseSuppressor.isAvailable() }) SwitchRow(Icons.Outlined.Mic, stringResource(R.string.mic_clean), stringResource(R.string.mic_clean_sub), p.micClean) { v -> save { it.copy(micClean = v) } }
            if (p.needsMic) MicTestRow(p) {
                if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                }
            }
        }
    }
    Header(stringResource(R.string.a_quality))
    Group {
        val acNames = listOf(ctx.getString(R.string.ac_lc), ctx.getString(R.string.ac_he))
        ChoiceRow(Icons.Outlined.AudioFile, stringResource(R.string.audio_codec), acNames, p.audioCodec.coerceIn(0, 1), enabled = p.hasAudio, hint = stringResource(R.string.h2_audio_codec)) { i -> save { it.copy(audioCodec = i) } }
        val abrNow = if (p.audioCodec == 1) p.audioBitrate.coerceIn(32, 128) else p.audioBitrate
        val he = p.audioCodec == 1
        val abrIn = ABR.filter { !he || it <= 128 }.sortedDescending()
        val abrOut = ABR.filter { he && it > 128 }
        val abrList = abrIn + abrOut
        val abrNames = abrList.map { k -> ctx.getString(R.string.kbps, k) + if (k == abrIn.first()) " — " + ctx.getString(R.string.rate_best) else "" }
        ChoiceRow(Icons.Outlined.GraphicEq, stringResource(R.string.audio_bitrate_t), abrNames, abrList.indexOf(abrNow).coerceAtLeast(0), enabled = p.hasAudio,
            disabled = abrOut.map { abrList.indexOf(it) }.toSet(), headers = if (abrOut.isEmpty()) emptyMap() else mapOf(abrIn.size to ctx.getString(R.string.ac_he_header)),
            sub = stringResource(R.string.audio_bitrate_sub)) { i -> save { it.copy(audioBitrate = abrList[i]) } }
        val rates = RATES.sortedDescending()
        ChoiceRow(Icons.Outlined.GraphicEq, stringResource(R.string.sample_rate), rates.map { ctx.getString(R.string.hz_f, it) + if (it == 48000) " — " + ctx.getString(R.string.rate_best) else "" }, rates.indexOf(p.sampleRate).coerceAtLeast(0), enabled = p.hasAudio, hint = stringResource(R.string.h2_sample_rate)) { i -> save { it.copy(sampleRate = rates[i]) } }
        ChoiceRow(Icons.Outlined.SpeakerGroup, stringResource(R.string.channel), listOf(ctx.getString(R.string.mono), ctx.getString(R.string.stereo)), if (p.stereo) 1 else 0, enabled = p.hasAudio, hint = stringResource(R.string.h2_channel)) { i -> save { it.copy(stereo = i == 1) } }

    }
}

/** Live microphone VU meter and silence/clipping check inside Sound settings. */
@Composable
private fun MicTestRow(p: Prefs, onNeedPerm: () -> Unit) {
    val ctx = LocalContext.current
    var running by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf<com.zenkai.recorder.rec.engine.MicMeter.Level?>(null) }
    var failed by remember { mutableStateOf(false) }
    val handle = remember { mutableStateOf<AutoCloseable?>(null) }
    fun stop() {
        runCatching { handle.value?.close() }
        handle.value = null
        running = false
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { stop() } }
    val statusText = when {
        failed -> stringResource(R.string.mic_test_err)
        !running -> stringResource(R.string.mic_test_sub)
        level == null -> stringResource(R.string.mic_test_sub)
        level!!.clipping -> stringResource(R.string.mic_test_clip, Math.round(level!!.db))
        level!!.silent -> stringResource(R.string.mic_test_silent)
        else -> stringResource(R.string.mic_test_ok, Math.round(level!!.db))
    }
    val barColor = when {
        level?.clipping == true -> MaterialTheme.colorScheme.error
        level?.silent == false -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    Column(Modifier.fillMaxWidth().background(rowColor()).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.GraphicEq, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.mic_test), style = MaterialTheme.typography.bodyLarge)
                Text(statusText, style = MaterialTheme.typography.bodySmall, color = if (failed || level?.clipping == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = {
                if (running) {
                    stop()
                } else if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    onNeedPerm()
                } else {
                    failed = false
                    level = null
                    running = true
                    val h = com.zenkai.recorder.rec.engine.MicMeter.start(
                        ctx = ctx,
                        p = p,
                        onLevel = { lvl -> level = lvl },
                        onError = { failed = true; running = false },
                    )
                    if (h == null) {
                        failed = true
                        running = false
                    } else {
                        handle.value = h
                    }
                }
            }) {
                Text(stringResource(if (running) R.string.mic_test_stop else R.string.mic_test_start))
            }
        }
        if (running) {
            Spacer(Modifier.height(10.dp))
            val frac = (level?.normalized ?: 0f).coerceIn(0.02f, 1f)
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                Box(Modifier.fillMaxWidth(frac).height(6.dp).clip(RoundedCornerShape(3.dp)).background(barColor))
            }
        }
    }
}

/** The start of a recording and the ways it ends. */
@Composable
private fun Control() {
    val ctx = LocalContext.current
    val p = prefs()
    Header(stringResource(R.string.c_start))
    Group {
        ChoiceRow(Icons.Outlined.Timer, stringResource(R.string.countdown), COUNT.map { if (it == 0) ctx.getString(R.string.off) else ctx.getString(R.string.seconds, it) }, COUNT.indexOf(p.countdown).coerceAtLeast(0), hint = stringResource(R.string.h2_countdown)) { i -> save { it.copy(countdown = COUNT[i]) } }
        // The tiles: start and screenshot from the quick settings panel, the system asks once for each.
        ItemRow(Icons.Outlined.Dashboard, stringResource(R.string.tiles_add), stringResource(R.string.tiles_add_sub), onClick = {
            com.zenkai.recorder.tile.TileAsk.ask(ctx) { n ->
                Toast.makeText(ctx, if (n < 0) ctx.getString(R.string.tiles_manual) else ctx.getString(R.string.tiles_done, n), Toast.LENGTH_LONG).show()
            }
        })
        ItemRow(Icons.Outlined.Gesture, stringResource(R.string.touches), stringResource(R.string.touches_hint), onClick = {
            if (!openIntent(ctx, Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))) Toast.makeText(ctx, R.string.touches_off, Toast.LENGTH_LONG).show()
        })
    }
    Header(stringResource(R.string.stop_options))
    Group {
        ItemRow(Icons.Outlined.Notifications, stringResource(R.string.stop_notif), stringResource(R.string.stop_notif_sub), onClick = null)
        val moves = shakeWorks()
        SwitchRow(Icons.Outlined.Vibration, stringResource(R.string.shake), stringResource(if (moves) R.string.shake_hint else R.string.shake_none), p.shakeStop && moves, enabled = moves) { v -> save { it.copy(shakeStop = v) } }
        // One choice: a dark screen cannot both pause and end the recording.
        ChoiceRow(Icons.Outlined.MobileOff, stringResource(R.string.screen_off), listOf(R.string.dark_go, R.string.dark_pause, R.string.dark_stop).map { ctx.getString(it) }, p.screenOff.coerceIn(0, 2),
            sub = if (p.screenOff == 1 && Build.VERSION.SDK_INT >= 35) stringResource(R.string.lock_note) else null) { i -> save { it.copy(screenOff = i) } }
        ChoiceRow(Icons.Outlined.Schedule, stringResource(R.string.limit), LIMIT.map { if (it == 0) ctx.getString(R.string.off) else ctx.getString(R.string.minutes, it) }, LIMIT.indexOf(p.maxMinutes).coerceAtLeast(0), hint = stringResource(R.string.h2_limit)) { i -> save { it.copy(maxMinutes = LIMIT[i]) } }
        val sizeNames = SIZES.map { if (it == 0) ctx.getString(R.string.off) else if (it >= 1000) ctx.getString(R.string.gb, it / 1000) else ctx.getString(R.string.mb, it) }
        ChoiceRow(Icons.Outlined.SaveAs, stringResource(R.string.auto_file), sizeNames, SIZES.indexOf(p.sizeLimitMb).coerceAtLeast(0),
            value = if (p.sizeLimitMb == 0) null else ctx.getString(R.string.auto_file_on, sizeNames[SIZES.indexOf(p.sizeLimitMb).coerceAtLeast(0)]), sub = ctx.getString(R.string.auto_file_sub)) { i ->
            save { it.copy(sizeLimitMb = SIZES[i]) }
        }
    }
}

/** The camera's window over the screen. */
@Composable
private fun Camera() {
    val ctx = LocalContext.current
    val p = prefs()
    val over = Overlay.possible(ctx)
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    Group {
        SwitchRow(Icons.Outlined.Videocam, stringResource(R.string.cam_on), stringResource(if (over) R.string.cam_hint else R.string.no_overlays_sub), p.cam && over, enabled = over) { v ->
            save { it.copy(cam = v) }
            if (v && ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) perms.launch(arrayOf(Manifest.permission.CAMERA))
            if (v && !Overlay.can(ctx)) openOverlaySettings(ctx)
        }
        ChoiceRow(Icons.Outlined.CameraFront, stringResource(R.string.cam_which), listOf(ctx.getString(R.string.cam_front), ctx.getString(R.string.cam_back)), if (p.camFront) 0 else 1, hint = stringResource(R.string.h2_cam_which)) { i -> save { it.copy(camFront = i == 0) } }
        ChoiceRow(Icons.Outlined.CropSquare, stringResource(R.string.cam_shape), listOf(ctx.getString(R.string.cam_circle), ctx.getString(R.string.cam_rounded), ctx.getString(R.string.cam_square)), p.camShape.coerceIn(0, 2), hint = stringResource(R.string.h2_cam_shape)) { i -> save { it.copy(camShape = i) } }
        SliderRow(Icons.Outlined.PhotoSizeSelectLarge, stringResource(R.string.cam_size), p.camPct.toFloat(), 10f..70f, 11, { "${it.toInt()}%" }, hint = stringResource(R.string.h2_cam_size)) { v -> save { it.copy(camPct = v.toInt()) } }
        SliderRow(Icons.Outlined.Opacity, stringResource(R.string.cam_alpha), p.camAlpha, 0.3f..1f, 6, { "${(it * 100).toInt()}%" }, hint = stringResource(R.string.h2_cam_alpha)) { v -> save { it.copy(camAlpha = v) } }

    }
}

/** Names, the folder and the format of screenshots. */
@Composable
private fun Files() {
    val ctx = LocalContext.current
    val p = prefs()
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            save { it.copy(folder = uri.toString()) }
            Lib.refresh(ctx)
        }.onFailure { Toast.makeText(ctx, R.string.err_folder, Toast.LENGTH_SHORT).show() }
    }
    var prefixEdit by remember { mutableStateOf(false) }
    Group {
        val now = remember { Date() }
        val stamp = { pat: String -> SimpleDateFormat(pat, Locale.US).format(now) }
        ChoiceRow(Icons.Outlined.VideoFile, stringResource(R.string.name_format), PATTERNS.map { stamp(it) }, PATTERNS.indexOf(p.namePattern).coerceAtLeast(0), hint = stringResource(R.string.h2_name_format)) { i -> save { it.copy(namePattern = PATTERNS[i]) } }
        ItemRow(Icons.Outlined.TextFields, stringResource(R.string.prefix), stringResource(R.string.prefix_sub), value = (if (p.prefix.isBlank()) "" else p.prefix.trim() + "_") + stamp(p.namePattern) + ".mp4", onClick = { prefixEdit = true })
        val tree = if (Storage.treeUsable(ctx, p.folder)) Storage.treeName(ctx, p.folder) else null
        ItemRow(Icons.Outlined.Folder, stringResource(R.string.folder), stringResource(R.string.folder_sub), value = tree ?: stringResource(R.string.folder_default), onClick = { runCatching { folder.launch(null) } })
        if (tree != null) ItemRow(Icons.Outlined.Restore, stringResource(R.string.folder_reset), stringResource(R.string.folder_reset_sub), onClick = { save { it.copy(folder = "") }; Lib.refresh(ctx) })
        SwitchRow(Icons.Outlined.Shield, stringResource(R.string.safe_file), stringResource(R.string.safe_file_sub), p.safeFile) { v -> save { it.copy(safeFile = v) } }

    }
    Header(stringResource(R.string.h_shots))
    Group {
        ChoiceRow(Icons.Outlined.Image, stringResource(R.string.shot_format), listOf("PNG", "JPEG", "WebP"), p.shotFormat, hint = stringResource(R.string.h2_shot_format)) { i -> save { it.copy(shotFormat = i) } }
        if (p.shotFormat != 0) SliderRow(Icons.Outlined.ScreenshotMonitor, stringResource(R.string.shot_quality), p.shotQuality.toFloat(), 50f..100f, 9, { "${it.toInt()}" }, hint = stringResource(R.string.h2_shot_quality)) { v -> save { it.copy(shotQuality = v.toInt()) } }

    }
    if (prefixEdit) TextDialog(stringResource(R.string.prefix), p.prefix, hint = stringResource(R.string.prefix_hint), onDismiss = { prefixEdit = false }) { v ->
        prefixEdit = false
        save { it.copy(prefix = v.trim().take(40)) }
    }
}

/** The app's own look. */
@Composable
private fun Look() {
    val ctx = LocalContext.current
    val p = prefs()
    Group {
        val night = listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark, R.string.theme_amoled).map { ctx.getString(it) }
        val nightNow = if (p.black && p.theme != 1) 3 else p.theme
        ChoiceRow(Icons.Outlined.DarkMode, stringResource(R.string.theme_t), night, nightNow, hint = stringResource(R.string.h2_theme_t)) { i ->
            save { it.copy(theme = if (i == 3) 2 else i, black = i == 3) }
        }
        if (Build.VERSION.SDK_INT >= 31) SwitchRow(Icons.Outlined.Palette, stringResource(R.string.dynamic), stringResource(R.string.dynamic_hint), p.dynamic) { v -> save { it.copy(dynamic = v) } }
        IconPicker(p)
        val sysLangLabel = stringResource(R.string.theme_system)
        val langOptions = remember(sysLangLabel) { listOf(sysLangLabel) + com.zenkai.recorder.core.LocaleHelper.SUPPORTED.map { it.nativeName } }
        val savedTag = remember { com.zenkai.recorder.core.LocaleHelper.savedTag(ctx) }
        val langIdx = remember(savedTag) {
            val i = com.zenkai.recorder.core.LocaleHelper.SUPPORTED.indexOfFirst { it.tag == savedTag }
            if (i >= 0) i + 1 else 0
        }
        ChoiceRow(
            icon = Icons.Outlined.Language,
            title = stringResource(R.string.language),
            options = langOptions,
            selected = langIdx,
            sub = stringResource(R.string.language_hint),
        ) { idx ->
            val newTag = if (idx == 0) "" else com.zenkai.recorder.core.LocaleHelper.SUPPORTED[idx - 1].tag
            if (newTag != savedTag) {
                com.zenkai.recorder.core.LocaleHelper.setLanguage(ctx, newTag)
                (ctx as? android.app.Activity)?.recreate()
            }
        }
    }
}

private fun screenShort(ctx: Context): Int = com.zenkai.recorder.ui.screenSize(ctx).let { minOf(it.w, it.h) }

/** The floating button: while recording and between recordings. */
@Composable
private fun Magic() {
    val ctx = LocalContext.current
    val p = prefs()
    val over = Overlay.possible(ctx)
    val shows = listOf(R.string.magic_v0, R.string.magic_v1, R.string.magic_v2).map { ctx.getString(it) }
    Header(stringResource(R.string.m_live))
    Group {
        ChoiceRow(Icons.Outlined.Layers, stringResource(R.string.magic_show), shows, p.bubbleShow, enabled = over, value = if (over) shows[p.bubbleShow.coerceIn(0, 2)].substringBefore(" — ") else "", sub = if (!over) stringResource(R.string.no_overlays_sub) else stringResource(R.string.magic_whole_tip) + (if (p.bubbleShow == 1 && p.wholeScreen) "\n" + stringResource(R.string.magic_only_whole) else "")) { i ->
            save { it.copy(bubbleShow = i) }
            if (i > 0 && !Overlay.can(ctx)) openOverlaySettings(ctx)
        }
        val shown = p.bubbleShow > 0 && over
        SwitchRow(Icons.Outlined.Gesture, stringResource(R.string.magic_simple), stringResource(R.string.magic_simple_sub), p.simpleBubble, enabled = shown) { v -> save { it.copy(simpleBubble = v) } }
        ChoiceRow(Icons.Outlined.FormatSize, stringResource(R.string.magic_size), listOf(R.string.small, R.string.middle, R.string.big).map { ctx.getString(it) }, p.bubbleSize, enabled = shown, hint = stringResource(R.string.h2_magic_size)) { i -> save { it.copy(bubbleSize = i) } }
        SliderRow(Icons.Outlined.Opacity, stringResource(R.string.magic_alpha), p.bubbleAlpha.coerceIn(0.05f, 1f), 0.05f..1f, 18, { "${(it * 100).toInt()}%" }, hint = stringResource(R.string.h2_magic_alpha)) { v -> save { it.copy(bubbleAlpha = v) } }
        SwitchRow(Icons.Outlined.Lock, stringResource(R.string.lock), stringResource(R.string.lock_sub), p.bubbleLock, enabled = shown) { v -> save { it.copy(bubbleLock = v) } }
    }
    Header(stringResource(R.string.h_between))
    Group {
        SwitchRow(Icons.Outlined.TouchApp, stringResource(R.string.quick_btn), stringResource(if (over) R.string.quick_hint else R.string.no_overlays_sub), p.quickBubble && over, enabled = over) { v ->
            if (v && !Overlay.can(ctx)) { openOverlaySettings(ctx); return@SwitchRow }
            save { it.copy(quickBubble = v) }
            if (v) BubbleService.start(ctx) else BubbleService.stop(ctx)
        }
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
    val f: File = Watermark.logoFile(ctx)
    f.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    true
}.getOrDefault(false)

/** How the watermark sits on the video: drawn the same way the recording draws it. */
@Composable
private fun Preview(p: Prefs) {
    val ctx = LocalContext.current
    val plan = remember(p.aspect, p.resolution, p.orientation, p.customW, p.customH) { plan(ctx, p) }
    val dark = com.zenkai.recorder.ui.theme.isDark(p)
    val ratio = plan.w.toFloat() / plan.h
    // Small, but the sizes are shares of the picture, so the look is the same as in the file.
    val pw = if (ratio < 1f) 360 else 560
    val ph = (pw / ratio).toInt().coerceIn(120, 900)
    val bmp = remember(p, pw, ph, dark) { Watermark.preview(ctx, p, pw, ph, dark).asImageBitmap() }
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
        androidx.compose.foundation.Image(
            bmp, stringResource(R.string.wm_preview),
            modifier = Modifier.height(if (ratio < 1f) 300.dp else 190.dp).aspectRatio(ratio).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, androidx.compose.foundation.shape.RoundedCornerShape(14.dp)),
        )
    }
    Text(stringResource(R.string.wm_preview_sub, plan.w, plan.h), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

private val ANCHORS = listOf(R.string.a_tl, R.string.a_t, R.string.a_tr, R.string.a_l, R.string.a_c, R.string.a_r, R.string.a_bl, R.string.a_b, R.string.a_br)

@Composable
private fun Logo() {
    val ctx = LocalContext.current
    val p = prefs()
    var has by remember { mutableStateOf(Watermark.logoFile(ctx).exists()) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            if (keepLogo(ctx, uri)) { has = true; save { it.copy(logoOn = true, logoAlpha = it.logoAlpha + 0f) } } else Toast.makeText(ctx, R.string.err_logo, Toast.LENGTH_SHORT).show()
        }
    }
    Preview(p)
    Group {
        SwitchRow(Icons.Outlined.BrandingWatermark, stringResource(R.string.logo_show), stringResource(if (has) R.string.wm_only_video else R.string.logo_need), p.logoOn && has) { v ->
            if (v && !has) { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)); return@SwitchRow }
            save { it.copy(logoOn = v) }
        }
        ItemRow(Icons.Outlined.Image, stringResource(R.string.logo_pick), stringResource(if (has) R.string.logo_change else R.string.logo_none), onClick = {
            pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        })
        ChoiceRow(Icons.Outlined.Place, stringResource(R.string.position), ANCHORS.map { ctx.getString(it) }, p.logoAnchor.coerceIn(0, 8), hint = stringResource(R.string.h2_position)) { i -> save { it.copy(logoAnchor = i) } }
        SliderRow(Icons.Outlined.PhotoSizeSelectLarge, stringResource(R.string.size), p.logoPct.toFloat(), 3f..60f, 56, { "${it.toInt()}%" }, hint = stringResource(R.string.h2_size)) { v -> save { it.copy(logoPct = v.toInt()) } }
        SliderRow(Icons.Outlined.Opacity, stringResource(R.string.cam_alpha), p.logoAlpha, 0.1f..1f, 8, { "${(it * 100).toInt()}%" }, hint = stringResource(R.string.h2_cam_alpha)) { v -> save { it.copy(logoAlpha = v) } }
    }
}

@Composable
private fun Banner() {
    val ctx = LocalContext.current
    val p = prefs()
    var editing by remember { mutableStateOf(false) }
    var color by remember { mutableIntStateOf(-1) }
    Preview(p)
    Group {
        SwitchRow(Icons.Outlined.Title, stringResource(R.string.banner_show), stringResource(R.string.wm_only_video), p.textOn) { v ->
            if (v && p.text.isBlank()) { editing = true; return@SwitchRow }
            save { it.copy(textOn = v) }
        }
        ItemRow(Icons.Outlined.TextFields, stringResource(R.string.banner_text), stringResource(R.string.banner_text_sub), value = p.text.ifBlank { stringResource(R.string.banner_empty) }, onClick = { editing = true })
        ChoiceRow(Icons.Outlined.Place, stringResource(R.string.position), ANCHORS.map { ctx.getString(it) }, p.textAnchor.coerceIn(0, 8), hint = stringResource(R.string.h2_position)) { i -> save { it.copy(textAnchor = i) } }
        SliderRow(Icons.Outlined.FormatSize, stringResource(R.string.text_size), p.textPct.toFloat(), 10f..150f, 27, { String.format(Locale.US, "%.1f%%", it / 10f) }, hint = stringResource(R.string.h2_text_size)) { v -> save { it.copy(textPct = v.toInt()) } }
        SwitchRow(Icons.Outlined.FormatBold, stringResource(R.string.text_bold), stringResource(R.string.text_bold_sub), p.textBold) { v -> save { it.copy(textBold = v) } }
        ItemRow(Icons.Outlined.Palette, stringResource(R.string.text_color), stringResource(R.string.text_color_sub), onClick = { color = 0 }) { Swatch(p.textColor) }
        ItemRow(Icons.Outlined.FormatColorFill, stringResource(R.string.text_bg), stringResource(R.string.text_bg_sub), onClick = { color = 1 }) { Swatch(p.textBg) }
    }

    if (editing) TextDialog(stringResource(R.string.banner_text), p.text, onDismiss = { editing = false }) { v ->
        editing = false
        save { it.copy(text = v.take(120), textOn = v.isNotBlank()) }
    }
    if (color >= 0) ColorDialog(stringResource(if (color == 0) R.string.text_color else R.string.text_bg), if (color == 0) p.textColor else p.textBg, onDismiss = { color = -1 }) { c ->
        val which = color
        color = -1
        save { if (which == 0) it.copy(textColor = c) else it.copy(textBg = c) }
    }
}

/** What the next recording will be: the frame in its real proportions, and the numbers beside it. */
@Composable
private fun Summary(plan: com.zenkai.recorder.ui.Plan, p: Prefs) {
    val ctx = LocalContext.current
    val mb = String.format(Locale.US, if (plan.videoBps < 10_000_000) "%.1f" else "%.0f", plan.videoBps / 1e6)
    val perMin = fmtSize(ctx, plan.bytesPerSecond * 60)
    Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 8.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Viewfinder(plan.w, plan.h, 104.dp)
        Column(Modifier.padding(start = 24.dp)) {
            Text(stringResource(R.string.sum_title), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${plan.w}×${plan.h}", style = MaterialTheme.typography.headlineSmall)
            Text("${plan.fps} FPS, ${com.zenkai.recorder.ui.codecName(plan.q.mime)}, ${ctx.getString(R.string.mbps_s, mb)}", style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.sum_size, perMin), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (plan.q.compose && p.aspect != 0) Text(stringResource(if (plan.q.crop) R.string.sum_crop else R.string.sum_bars), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (Watermark.wanted(ctx, p)) Text(stringResource(R.string.sum_wm), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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


/** The motion sensor is there and sends data: some systems let the person switch the sensors off for an app. */
@Composable
private fun shakeWorks(): Boolean {
    val ctx = LocalContext.current
    var works by remember { mutableStateOf(true) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val sm = ctx.getSystemService(android.hardware.SensorManager::class.java)
        val s = sm.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)
        if (s == null) { works = false; return@LaunchedEffect }
        var got = false
        val l = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) { if (e.values.any { it != 0f }) got = true }
            override fun onAccuracyChanged(s: android.hardware.Sensor, a: Int) {}
        }
        try { sm.registerListener(l, s, android.hardware.SensorManager.SENSOR_DELAY_UI); kotlinx.coroutines.delay(1500); works = got } finally { sm.unregisterListener(l) }
    }
    return works
}

/** The phone check: what each encoder of this phone really holds, as a table; under 30 seconds and can be stopped. */
@Composable
private fun TestRow(p: Prefs, plan: com.zenkai.recorder.ui.Plan) {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var part by remember { mutableStateOf(0f) }
    var table by remember { mutableStateOf(false) }
    val known = com.zenkai.recorder.rec.engine.PhoneTest.of(p, plan.hz)
    fun run() {
        part = 0f; table = true
        job = scope.launch {
            val r = runCatching { com.zenkai.recorder.rec.engine.PhoneTest.run(ctx.applicationContext) { part = it } }.getOrNull()
            job = null
            if (r == null) { table = false; Toast.makeText(ctx, R.string.test_busy, Toast.LENGTH_SHORT).show() }
        }
    }
    val mark = known.mark(plan.q.mime, plan.w, plan.h, plan.fps)
    ItemRow(Icons.Outlined.Speed, stringResource(R.string.test_title), when {
        job != null -> stringResource(R.string.test_running)
        known.runs.isEmpty() -> stringResource(R.string.test_sub)
        mark == Verified.Mark.OK -> stringResource(R.string.mark_ok) + "\n" + stringResource(R.string.test_honest)
        mark == Verified.Mark.NO -> stringResource(R.string.mark_no) + "\n" + stringResource(R.string.test_honest)
        else -> stringResource(R.string.mark_unknown) + "\n" + stringResource(R.string.test_honest)
    }, onClick = { if (job == null && known.runs.isEmpty()) run() else table = true })
    // Offered once on this system, never insisted on.
    if (known.runs.isEmpty() && p.askedTest != Build.FINGERPRINT && job == null && !table) androidx.compose.material3.AlertDialog(
        onDismissRequest = { save { it.copy(askedTest = Build.FINGERPRINT) } },
        title = { Text(stringResource(R.string.test_title)) },
        text = { Text(stringResource(R.string.test_offer)) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { save { it.copy(askedTest = Build.FINGERPRINT) }; run() }) { Text(stringResource(R.string.test_go)) } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { save { it.copy(askedTest = Build.FINGERPRINT) } }) { Text(stringResource(R.string.later)) } },
    )
    if (table) androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (job == null) table = false },
        title = { Text(stringResource(R.string.phone_table)) },
        text = {
            if (job != null) Column {
                Text(stringResource(R.string.test_running))
                androidx.compose.material3.LinearProgressIndicator(progress = { part }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
            } else Column(Modifier.verticalScroll(rememberScrollState())) {
                val rates = listOf(30, 60, plan.hz).distinct().filter { it <= plan.hz }
                for (r in known.runs) {
                    Text("${com.zenkai.recorder.ui.codecName(r.mime)} · ${r.w}×${r.h}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    Text(if (r.fps == 0) stringResource(R.string.phone_no) else stringResource(R.string.phone_got, r.fps) + "\n" + rates.joinToString("   ") { f -> "$f " + if (known.mark(r.mime, r.w, r.h, f) == Verified.Mark.OK) "✓" else "✗" }, style = MaterialTheme.typography.bodySmall)
                }
                Text(stringResource(R.string.phone_screen, plan.hz) + "\n" + stringResource(R.string.test_honest), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                val rows by androidx.compose.runtime.produceState(emptyList<com.zenkai.recorder.rec.Ready.Row>()) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.zenkai.recorder.rec.Ready.rows(ctx, p) } }
                Text(stringResource(R.string.rp_ready), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                for (r in rows) Text((if (r.ok) "✓ " else "✗ ") + r.name + ": " + r.state, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            if (job != null) androidx.compose.material3.TextButton(onClick = { job?.cancel(); job = null; table = false }) { Text(stringResource(R.string.cancel)) }
            else androidx.compose.material3.TextButton(onClick = { table = false }) { Text(stringResource(R.string.close)) }
        },
        dismissButton = { if (job == null) androidx.compose.material3.TextButton(onClick = { run() }) { Text(stringResource(R.string.test_again)) } },
    )
}


/** The recording in the status bar chip and the island. */
@Composable
private fun Island(p: Prefs) {
    val ctx = LocalContext.current
    var resumed by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { resumed++ }
    SwitchRow(Icons.Outlined.Notifications, stringResource(R.string.island), stringResource(R.string.island_sub, com.zenkai.recorder.core.Phone.island(ctx)) + if (Build.VERSION.SDK_INT >= 35) "\n" + stringResource(R.string.island_system) else "", p.island) { v -> save { it.copy(island = v) } }
    if (p.island) {
        val shows = listOf(R.string.is_time, R.string.is_rec, R.string.is_fps, R.string.is_size).map { ctx.getString(it) }
        ChoiceRow(Icons.Outlined.Title, stringResource(R.string.island_show), shows, p.islandShow.coerceIn(0, 3), hint = stringResource(R.string.h2_island_show)) { i -> save { it.copy(islandShow = i) } }
        val allowed = remember(resumed) {
            Build.VERSION.SDK_INT < 36 || runCatching { androidx.core.app.NotificationManagerCompat.from(ctx).canPostPromotedNotifications() }.getOrDefault(true)
        }
        if (Build.VERSION.SDK_INT >= 36 && !allowed) ItemRow(Icons.Outlined.Lock, stringResource(R.string.island_allow), stringResource(R.string.island_allow_sub), onClick = {
            if (!openIntent(ctx, Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)))
                openIntent(ctx, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
        })
        if (Build.VERSION.SDK_INT < 36) Note(stringResource(R.string.island_old))
    }
}

/** The app icons to tap, each with its name; the launcher shows the chosen one when the app is left. */
@Composable
private fun IconPicker(p: Prefs) {
    val ctx = LocalContext.current
    val now = com.zenkai.recorder.ui.AppIcon.normalize(p.icon)
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { 64.dp.roundToPx() }
    val choices = com.zenkai.recorder.ui.AppIcon.choices
    val icons = remember(px) { choices.map { com.zenkai.recorder.ui.AppIcon.bitmap(ctx, it.id, px)?.asImageBitmap() } }
    ItemRow(Icons.Outlined.Apps, stringResource(R.string.app_icon), stringResource(R.string.app_icon_sub), onClick = null)
    Column(Modifier.fillMaxWidth().background(rowColor()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        // One even row across the whole width: every icon the same size and place, the chosen one in a ring.
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth()) {
            choices.forEachIndexed { i, c ->
                val on = c.id == now
                val shape = androidx.compose.foundation.shape.RoundedCornerShape(26)
                Column(
                    Modifier.weight(1f).clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                        .clickable {
                            if (!on) { save { it.copy(icon = c.id) }; Toast.makeText(ctx, R.string.icon_changed, Toast.LENGTH_SHORT).show() }
                        }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                ) {
                    androidx.compose.foundation.layout.Box(
                        Modifier.size(74.dp)
                            .border(2.5.dp, if (on) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
                            .padding(5.dp),
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) { icons[i]?.let { androidx.compose.foundation.Image(it, null, Modifier.size(64.dp)) } }
                    Text(
                        stringResource(c.name), style = MaterialTheme.typography.labelLarge, maxLines = 1,
                        fontWeight = if (on) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal,
                        color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
        Text(
            stringResource(R.string.icon_adaptive_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        )
    }
}

/** A microphone's name as people know it. */
private fun micName(ctx: Context, i: AudioCapture.Companion.Input): String = when (i.type) {
    android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC -> ctx.getString(R.string.mic_builtin) + when (i.address.lowercase()) {
        "bottom" -> " — " + ctx.getString(R.string.mic_bottom)
        "top", "back" -> " — " + ctx.getString(if (i.address.lowercase() == "top") R.string.mic_top else R.string.mic_back)
        else -> ""
    }
    android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET -> ctx.getString(R.string.mic_wired)
    else -> ctx.getString(R.string.mic_usb) + if (i.product.isNotBlank()) " — ${i.product}" else ""
}
