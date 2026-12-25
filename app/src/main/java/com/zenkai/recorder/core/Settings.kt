package com.zenkai.recorder.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking

/** What the person chose. Every screen and the recording service read the same values. */
data class Prefs(
    // video
    val resolution: Int = 0,          // short side in px; 0 = as the screen, -1 = own width and height
    val fps: Int = 0,                 // 0 = the most the screen and the encoder give
    val bitrate: Int = -1,            // kbps; 0 = optimal for size and fps, -1 = the most worth having
    val hevc: Boolean = false,        // with codecAuto off: H.265 instead of H.264
    val av1: Boolean = false,         // with codecAuto off: AV1 (only with a hardware AV1 encoder)
    val codecAuto: Boolean = true,    // the better codec this phone encodes in hardware
    val orientation: Int = 0,         // 0 as now, 1 portrait, 2 landscape
    val engine: Int = 0,              // 0 advanced (MediaCodec), 1 compatible (MediaRecorder)
    val wholeScreen: Boolean = false, // Android 14+: do not offer one app only
    // sound
    val audio: Int = AUDIO_MIC,
    val sampleRate: Int = 48000,
    val stereo: Boolean = true,
    val audioBitrate: Int = 320,
    val micBoost: Int = 100,          // % of the microphone when mixed with the inner sound
    val innerVolume: Int = 100,       // % of the phone's own sound
    val micClean: Boolean = false,    // the phone's noise suppression on the microphone
    val cfr: Boolean = false,
    val tipXiaomi: Boolean = false,   // the HyperOS background tip was shown         // constant frame rate: a still screen still gets every frame
    // control
    val countdown: Int = 3,
    val bubble: Boolean = false,      // before 1.1.6: the magic button shows while recording; now bubbleShow
    val quickBubble: Boolean = false,
    val shakeStop: Boolean = false,
    val screenOff: Int = 0,           // 0 nothing, 1 pause, 2 stop
    val maxMinutes: Int = 0,
    // camera
    val cam: Boolean = false,
    val camFront: Boolean = true,
    val camRound: Boolean = true,
    val camSize: Int = 1,             // 0 small, 1 middle, 2 big
    val camAlpha: Float = 1f,
    // screenshots
    val shotFormat: Int = 0,          // 0 png, 1 jpeg, 2 webp
    val shotQuality: Int = 95,
    // files
    val folder: String = "",          // SAF tree uri; empty = Movies/Zenkai and Pictures/Zenkai
    val namePattern: String = "yyyy_MM_dd_HH_mm_ss",
    // look
    val theme: Int = 0,               // 0 system, 1 light, 2 dark
    val dynamic: Boolean = false,
    val black: Boolean = false,
    // drawing
    val penColor: Int = 0xFFFF3B30.toInt(),
    val penWidth: Int = 8,
    // floating control capsule place (fractions of the screen; clean side-edge docking)
    val bubbleX: Float = 1f,
    val bubbleY: Float = 0.28f,
    val camX: Float = 0.05f,
    val camY: Float = 0.6f,
    // first run
    val welcomed: Boolean = false,
    // 1.1: as in the original app
    val profile: Int = 3,             // 0 own, 1 stability, 2 balance, 3 maximum for this phone, 4 space saving
    val prefix: String = "Zenkai",
    val micRaw: Boolean = false,      // unprocessed microphone where the phone has it
    val split: Boolean = false,       // microphone and phone sound as two tracks
    val sizeLimitMb: Int = 0,         // a new file starts when one reaches this size; 0 = off
    val simpleBubble: Boolean = false,// a dot controlled by gestures instead of the row of buttons
    val bubbleSize: Int = 1,
    val bubbleAlpha: Float = 0.55f,
    val bubbleLock: Boolean = false,
    val textOn: Boolean = false,
    val text: String = "",
    val textSize: Int = 18,
    val textColor: Int = 0xFFFFFFFF.toInt(),
    val textBg: Int = 0x99000000.toInt(),
    val textLock: Boolean = false,
    val textX: Float = 0.5f,
    val textY: Float = 0.08f,
    val logoOn: Boolean = false,
    val logoSize: Int = 96,
    val logoAlpha: Float = 1f,
    val logoLock: Boolean = false,
    val logoX: Float = 0.95f,
    val logoY: Float = 0.08f,
    val version: Int = 0,
    // 1.2: picture shape, encoder, sound codec, camera and watermark in the video
    val aspect: Int = 0,              // index in Quality.ASPECTS; 0 = as the screen
    val fit: Int = 0,                 // other shape than the screen: 0 crop the edges, 1 black bars
    val customW: Int = 1080,
    val customH: Int = 1920,
    val bitrateMode: Int = 0,         // 0 VBR, 1 CBR, 2 CQ
    val keySec: Int = 1,              // seconds between key frames
    val audioCodec: Int = 0,          // 0 AAC-LC, 1 HE-AAC
    val camPct: Int = 30,             // camera window, % of the screen's short side
    val camShape: Int = 0,            // 0 circle, 1 rounded square, 2 square
    val logoPct: Int = 18,            // logo, % of the video's short side
    val logoAnchor: Int = 2,          // 0..8, rows from the top left
    val textPct: Int = 45,            // text height, tenths of % of the video's short side
    val textAnchor: Int = 7,
    val textBold: Boolean = true,
    // 1.3: crash-safe files, the island, the app icon, the encoder test
    val safeFile: Boolean = true,     // fragmented MP4: a sudden stop loses at most ~2 seconds
    val island: Boolean = true,       // the recording notification as a Live Update (status bar chip, Xiaomi island)
    val islandShow: Int = 0,          // 0 time, 1 REC, 2 frame rate, 3 file size
    val icon: Int = 2,                // the app icon: 0 classic, 1 tonal, 2 AMOLED, 3 neon, 4 mint
    val testSig: String = "",         // what the encoder test measured: device, encoder, size, rate
    val testFps: Int = 0,             // frames a second the encoder kept up with (0 = not tested)
    val bubbleShow: Int = 2,  // the floating island while recording: 0 never, 1 only when it does not get into the video, 2 always
    val hzSeen: Int = 0,  // the screen's rate measured on this phone, when it is more than Android tells; 0 = not
    val rungSig: String = "",  // for which settings and system the encoder needed a lower rung
    val rungAt: Int = 0,  // that rung (Ladder)
    val rungText: String = "",  // what was recorded instead, to mark the setting
    val saidFps: Boolean = false,  // told that the saved rate is above what the screen gives
    val saidWhole: Boolean = false,  // told how to have the button on the screen but not in the video
    val phoneSig: String = "",  // which phone, system and screen rate the phone check belongs to
    val phoneRuns: String = "",  // what it found (Verified)
    val askedTest: String = "",  // the system on which the phone check was offered
    val killed: Int = 0,  // a recording was cut off last time: Android's reason + 100, 0 = nothing to say
    // Heat, microphone, the button in landscape, the list of videos
    val heatSave: Boolean = true,     // lower the bitrate step by step before the phone overheats
    val micDevice: String = "",       // microphone: "" automatic, else "type:address" of the input
    val bubbleXL: Float = 1f,         // the floating button's place in landscape
    val bubbleYL: Float = 0.3f,
    val libSort: Int = 0,             // videos: 0 newest, 1 oldest, 2 biggest, 3 longest, 4 name
    val favs: Set<String> = emptySet(),      // favourite recordings, by file name
    val recovered: Set<String> = emptySet(), // recordings saved after a crash, by file name
    val tipApp: Boolean = false,      // the «one app keeps the panel out of the video» tip was shown
) {
    val hasAudio get() = audio != AUDIO_NONE
    val needsMic get() = audio == AUDIO_MIC || audio == AUDIO_BOTH
    val needsInner get() = audio == AUDIO_INNER || audio == AUDIO_BOTH

    companion object {
        const val AUDIO_NONE = 0
        const val AUDIO_MIC = 1
        const val AUDIO_INNER = 2
        const val AUDIO_BOTH = 3
    }
}

private val Context.store: DataStore<Preferences> by preferencesDataStore(name = "zenkai")

class Settings(private val context: Context, scope: CoroutineScope) {
    private object K {
        val resolution = intPreferencesKey("resolution")
        val fps = intPreferencesKey("fps")
        val bitrate = intPreferencesKey("bitrate")
        val hevc = booleanPreferencesKey("hevc")
        val av1 = booleanPreferencesKey("av1")
        val orientation = intPreferencesKey("orientation")
        val engine = intPreferencesKey("engine")
        val wholeScreen = booleanPreferencesKey("whole_screen")
        val audio = intPreferencesKey("audio")
        val sampleRate = intPreferencesKey("sample_rate")
        val stereo = booleanPreferencesKey("stereo")
        val audioBitrate = intPreferencesKey("audio_bitrate")
        val micBoost = intPreferencesKey("mic_boost")
        val innerVolume = intPreferencesKey("inner_volume")
        val micClean = booleanPreferencesKey("mic_clean")
        val cfr = booleanPreferencesKey("cfr")
        val tipXiaomi = booleanPreferencesKey("tip_xiaomi")
        val countdown = intPreferencesKey("countdown")
        val bubble = booleanPreferencesKey("bubble")
        val quickBubble = booleanPreferencesKey("quick_bubble")
        val shakeStop = booleanPreferencesKey("shake_stop")
        val screenOff = intPreferencesKey("screen_off")
        val maxMinutes = intPreferencesKey("max_minutes")
        val cam = booleanPreferencesKey("cam")
        val camFront = booleanPreferencesKey("cam_front")
        val camRound = booleanPreferencesKey("cam_round")
        val camSize = intPreferencesKey("cam_size")
        val camAlpha = floatPreferencesKey("cam_alpha")
        val shotFormat = intPreferencesKey("shot_format")
        val shotQuality = intPreferencesKey("shot_quality")
        val folder = stringPreferencesKey("folder")
        val namePattern = stringPreferencesKey("name_pattern")
        val theme = intPreferencesKey("theme")
        val dynamic = booleanPreferencesKey("dynamic")
        val black = booleanPreferencesKey("black")
        val penColor = intPreferencesKey("pen_color")
        val penWidth = intPreferencesKey("pen_width")
        val bubbleX = floatPreferencesKey("bubble_x")
        val bubbleY = floatPreferencesKey("bubble_y")
        val camX = floatPreferencesKey("cam_x")
        val camY = floatPreferencesKey("cam_y")
        val welcomed = booleanPreferencesKey("welcomed")
        val profile = intPreferencesKey("profile")
        val prefix = stringPreferencesKey("prefix")
        val micRaw = booleanPreferencesKey("mic_raw")
        val split = booleanPreferencesKey("split")
        val sizeLimitMb = intPreferencesKey("size_limit_mb")
        val simpleBubble = booleanPreferencesKey("simple_bubble")
        val bubbleSize = intPreferencesKey("bubble_size")
        val bubbleAlpha = floatPreferencesKey("bubble_alpha")
        val bubbleLock = booleanPreferencesKey("bubble_lock")
        val textOn = booleanPreferencesKey("text_on")
        val text = stringPreferencesKey("text")
        val textSize = intPreferencesKey("text_size")
        val textColor = intPreferencesKey("text_color")
        val textBg = intPreferencesKey("text_bg")
        val textLock = booleanPreferencesKey("text_lock")
        val textX = floatPreferencesKey("text_x")
        val textY = floatPreferencesKey("text_y")
        val logoOn = booleanPreferencesKey("logo_on")
        val logoSize = intPreferencesKey("logo_size")
        val logoAlpha = floatPreferencesKey("logo_alpha")
        val logoLock = booleanPreferencesKey("logo_lock")
        val logoX = floatPreferencesKey("logo_x")
        val logoY = floatPreferencesKey("logo_y")
        val aspect = intPreferencesKey("aspect")
        val fit = intPreferencesKey("fit")
        val customW = intPreferencesKey("custom_w")
        val customH = intPreferencesKey("custom_h")
        val bitrateMode = intPreferencesKey("bitrate_mode")
        val keySec = intPreferencesKey("key_sec")
        val audioCodec = intPreferencesKey("audio_codec")
        val camPct = intPreferencesKey("cam_pct")
        val camShape = intPreferencesKey("cam_shape")
        val logoPct = intPreferencesKey("logo_pct")
        val logoAnchor = intPreferencesKey("logo_anchor")
        val textPct = intPreferencesKey("text_pct")
        val textAnchor = intPreferencesKey("text_anchor")
        val textBold = booleanPreferencesKey("text_bold")
        val codecAuto = booleanPreferencesKey("codec_auto")
        val safeFile = booleanPreferencesKey("safe_file")
        val island = booleanPreferencesKey("island")
        val islandShow = intPreferencesKey("island_show")
        val icon = intPreferencesKey("icon")
        val testSig = stringPreferencesKey("test_sig")
        val testFps = intPreferencesKey("test_fps")
        val bubbleShow = intPreferencesKey("bubble_show")
        val hzSeen = intPreferencesKey("hz_seen")
        val rungSig = stringPreferencesKey("rung_sig")
        val rungAt = intPreferencesKey("rung_at")
        val rungText = stringPreferencesKey("rung_text")
        val saidFps = booleanPreferencesKey("said_fps")
        val saidWhole = booleanPreferencesKey("said_whole")
        val phoneSig = stringPreferencesKey("phone_sig")
        val phoneRuns = stringPreferencesKey("phone_runs")
        val askedTest = stringPreferencesKey("asked_test")
        val killed = intPreferencesKey("killed")
        val version = intPreferencesKey("version")
        val heatSave = booleanPreferencesKey("heat_save")
        val micDevice = stringPreferencesKey("mic_device")
        val bubbleXL = floatPreferencesKey("bubble_xl")
        val bubbleYL = floatPreferencesKey("bubble_yl")
        val libSort = intPreferencesKey("lib_sort")
        val favs = stringSetPreferencesKey("favs")
        val recovered = stringSetPreferencesKey("recovered")
        val tipApp = booleanPreferencesKey("tip_app")
    }

    private fun read(p: Preferences): Prefs {
        val d = Prefs()
        return Prefs(
            resolution = p[K.resolution] ?: d.resolution,
            fps = p[K.fps] ?: d.fps,
            bitrate = p[K.bitrate] ?: d.bitrate,
            hevc = p[K.hevc] ?: d.hevc, av1 = p[K.av1] ?: d.av1,
            orientation = p[K.orientation] ?: d.orientation,
            engine = p[K.engine] ?: d.engine,
            wholeScreen = p[K.wholeScreen] ?: d.wholeScreen,
            audio = p[K.audio] ?: d.audio,
            sampleRate = p[K.sampleRate] ?: d.sampleRate,
            stereo = p[K.stereo] ?: d.stereo,
            audioBitrate = p[K.audioBitrate] ?: d.audioBitrate,
            micBoost = p[K.micBoost] ?: d.micBoost,
            innerVolume = p[K.innerVolume] ?: d.innerVolume, micClean = p[K.micClean] ?: d.micClean, cfr = p[K.cfr] ?: d.cfr, tipXiaomi = p[K.tipXiaomi] ?: d.tipXiaomi,
            countdown = p[K.countdown] ?: d.countdown,
            bubble = p[K.bubble] ?: d.bubble,
            quickBubble = p[K.quickBubble] ?: d.quickBubble,
            shakeStop = p[K.shakeStop] ?: d.shakeStop,
            screenOff = p[K.screenOff] ?: d.screenOff,
            maxMinutes = p[K.maxMinutes] ?: d.maxMinutes,
            cam = p[K.cam] ?: d.cam,
            camFront = p[K.camFront] ?: d.camFront,
            camRound = p[K.camRound] ?: d.camRound,
            camSize = p[K.camSize] ?: d.camSize,
            camAlpha = p[K.camAlpha] ?: d.camAlpha,
            shotFormat = p[K.shotFormat] ?: d.shotFormat,
            shotQuality = p[K.shotQuality] ?: d.shotQuality,
            folder = p[K.folder] ?: d.folder,
            namePattern = p[K.namePattern] ?: d.namePattern,
            theme = p[K.theme] ?: d.theme,
            dynamic = p[K.dynamic] ?: d.dynamic,
            black = p[K.black] ?: d.black,
            penColor = p[K.penColor] ?: d.penColor,
            penWidth = p[K.penWidth] ?: d.penWidth,
            bubbleX = p[K.bubbleX] ?: d.bubbleX,
            bubbleY = p[K.bubbleY] ?: d.bubbleY,
            camX = p[K.camX] ?: d.camX,
            camY = p[K.camY] ?: d.camY,
            welcomed = p[K.welcomed] ?: d.welcomed,
            profile = p[K.profile] ?: d.profile,
            prefix = p[K.prefix] ?: d.prefix,
            micRaw = p[K.micRaw] ?: d.micRaw,
            split = p[K.split] ?: d.split,
            sizeLimitMb = p[K.sizeLimitMb] ?: d.sizeLimitMb,
            simpleBubble = p[K.simpleBubble] ?: d.simpleBubble,
            bubbleSize = p[K.bubbleSize] ?: d.bubbleSize,
            bubbleAlpha = p[K.bubbleAlpha] ?: d.bubbleAlpha,
            bubbleLock = p[K.bubbleLock] ?: d.bubbleLock,
            textOn = p[K.textOn] ?: d.textOn,
            text = p[K.text] ?: d.text,
            textSize = p[K.textSize] ?: d.textSize,
            textColor = p[K.textColor] ?: d.textColor,
            textBg = p[K.textBg] ?: d.textBg,
            textLock = p[K.textLock] ?: d.textLock,
            textX = p[K.textX] ?: d.textX,
            textY = p[K.textY] ?: d.textY,
            logoOn = p[K.logoOn] ?: d.logoOn,
            logoSize = p[K.logoSize] ?: d.logoSize,
            logoAlpha = p[K.logoAlpha] ?: d.logoAlpha,
            logoLock = p[K.logoLock] ?: d.logoLock,
            logoX = p[K.logoX] ?: d.logoX,
            logoY = p[K.logoY] ?: d.logoY,
            version = p[K.version] ?: d.version,
            aspect = p[K.aspect] ?: d.aspect, fit = p[K.fit] ?: d.fit, customW = p[K.customW] ?: d.customW, customH = p[K.customH] ?: d.customH,
            bitrateMode = p[K.bitrateMode] ?: d.bitrateMode, keySec = p[K.keySec] ?: d.keySec, audioCodec = p[K.audioCodec] ?: d.audioCodec,
            camPct = p[K.camPct] ?: d.camPct, camShape = p[K.camShape] ?: d.camShape,
            logoPct = p[K.logoPct] ?: d.logoPct, logoAnchor = p[K.logoAnchor] ?: d.logoAnchor,
            textPct = p[K.textPct] ?: d.textPct, textAnchor = p[K.textAnchor] ?: d.textAnchor, textBold = p[K.textBold] ?: d.textBold,
            codecAuto = p[K.codecAuto] ?: d.codecAuto,
            safeFile = p[K.safeFile] ?: d.safeFile, island = p[K.island] ?: d.island, islandShow = p[K.islandShow] ?: d.islandShow,
            icon = p[K.icon] ?: d.icon,
            testSig = p[K.testSig] ?: d.testSig, testFps = p[K.testFps] ?: d.testFps,
            killed = p[K.killed] ?: d.killed,
            askedTest = p[K.askedTest] ?: d.askedTest,
            phoneRuns = p[K.phoneRuns] ?: d.phoneRuns,
            phoneSig = p[K.phoneSig] ?: d.phoneSig,
            saidWhole = p[K.saidWhole] ?: d.saidWhole,
            saidFps = p[K.saidFps] ?: d.saidFps,
            rungText = p[K.rungText] ?: d.rungText,
            rungAt = p[K.rungAt] ?: d.rungAt,
            rungSig = p[K.rungSig] ?: d.rungSig,
            hzSeen = p[K.hzSeen] ?: d.hzSeen,
            // Before 1.1.6 this was a switch: what was chosen stays chosen.
            bubbleShow = p[K.bubbleShow] ?: if ((p[K.version] ?: 0) in 1..3) (if (p[K.bubble] == true) 2 else 0) else d.bubbleShow,
            heatSave = p[K.heatSave] ?: d.heatSave, micDevice = p[K.micDevice] ?: d.micDevice,
            bubbleXL = p[K.bubbleXL] ?: d.bubbleXL, bubbleYL = p[K.bubbleYL] ?: d.bubbleYL,
            libSort = p[K.libSort] ?: d.libSort, favs = p[K.favs] ?: d.favs, recovered = p[K.recovered] ?: d.recovered,
            tipApp = p[K.tipApp] ?: d.tipApp,
        )
    }

    val flow: Flow<Prefs> = context.store.data.map { read(it) }
    val state: StateFlow<Prefs> = flow.stateIn(scope, SharingStarted.Eagerly, Prefs())

    /** The values now, read from disk when the cache has not caught up yet (service start). */
    fun now(): Prefs = runBlocking { flow.first() }

    suspend fun update(change: (Prefs) -> Prefs) {
        context.store.edit { p ->
            val n = change(read(p))
            p[K.resolution] = n.resolution; p[K.fps] = n.fps; p[K.bitrate] = n.bitrate; p[K.hevc] = n.hevc; p[K.av1] = n.av1
            p[K.orientation] = n.orientation; p[K.engine] = n.engine; p[K.wholeScreen] = n.wholeScreen
            p[K.audio] = n.audio; p[K.sampleRate] = n.sampleRate; p[K.stereo] = n.stereo
            p[K.audioBitrate] = n.audioBitrate; p[K.micBoost] = n.micBoost
            p[K.innerVolume] = n.innerVolume; p[K.micClean] = n.micClean; p[K.cfr] = n.cfr; p[K.tipXiaomi] = n.tipXiaomi
            p[K.countdown] = n.countdown; p[K.bubble] = n.bubble; p[K.quickBubble] = n.quickBubble
            p[K.shakeStop] = n.shakeStop; p[K.screenOff] = n.screenOff; p[K.maxMinutes] = n.maxMinutes
            p[K.cam] = n.cam; p[K.camFront] = n.camFront; p[K.camRound] = n.camRound; p[K.camSize] = n.camSize
            p[K.camAlpha] = n.camAlpha; p[K.shotFormat] = n.shotFormat; p[K.shotQuality] = n.shotQuality
            p[K.folder] = n.folder; p[K.namePattern] = n.namePattern; p[K.theme] = n.theme
            p[K.dynamic] = n.dynamic; p[K.black] = n.black; p[K.penColor] = n.penColor; p[K.penWidth] = n.penWidth
            p[K.bubbleX] = n.bubbleX; p[K.bubbleY] = n.bubbleY; p[K.camX] = n.camX; p[K.camY] = n.camY
            p[K.welcomed] = n.welcomed
            p[K.profile] = n.profile; p[K.prefix] = n.prefix; p[K.micRaw] = n.micRaw; p[K.split] = n.split
            p[K.sizeLimitMb] = n.sizeLimitMb; p[K.simpleBubble] = n.simpleBubble; p[K.bubbleSize] = n.bubbleSize
            p[K.bubbleAlpha] = n.bubbleAlpha; p[K.bubbleLock] = n.bubbleLock
            p[K.textOn] = n.textOn; p[K.text] = n.text; p[K.textSize] = n.textSize; p[K.textColor] = n.textColor
            p[K.textBg] = n.textBg; p[K.textLock] = n.textLock; p[K.textX] = n.textX; p[K.textY] = n.textY
            p[K.logoOn] = n.logoOn; p[K.logoSize] = n.logoSize; p[K.logoAlpha] = n.logoAlpha; p[K.logoLock] = n.logoLock
            p[K.logoX] = n.logoX; p[K.logoY] = n.logoY; p[K.version] = n.version
            p[K.aspect] = n.aspect; p[K.fit] = n.fit; p[K.customW] = n.customW; p[K.customH] = n.customH
            p[K.bitrateMode] = n.bitrateMode; p[K.keySec] = n.keySec; p[K.audioCodec] = n.audioCodec
            p[K.camPct] = n.camPct; p[K.camShape] = n.camShape; p[K.logoPct] = n.logoPct; p[K.logoAnchor] = n.logoAnchor
            p[K.textPct] = n.textPct; p[K.textAnchor] = n.textAnchor; p[K.textBold] = n.textBold; p[K.codecAuto] = n.codecAuto
            p[K.safeFile] = n.safeFile; p[K.island] = n.island; p[K.islandShow] = n.islandShow
            p[K.icon] = n.icon; p[K.testSig] = n.testSig; p[K.testFps] = n.testFps
            p[K.killed] = n.killed
            p[K.askedTest] = n.askedTest
            p[K.phoneRuns] = n.phoneRuns
            p[K.phoneSig] = n.phoneSig
            p[K.saidWhole] = n.saidWhole
            p[K.saidFps] = n.saidFps
            p[K.rungText] = n.rungText
            p[K.rungAt] = n.rungAt
            p[K.rungSig] = n.rungSig
            p[K.hzSeen] = n.hzSeen
            p[K.bubbleShow] = n.bubbleShow
            p[K.heatSave] = n.heatSave; p[K.micDevice] = n.micDevice; p[K.bubbleXL] = n.bubbleXL; p[K.bubbleYL] = n.bubbleYL
            p[K.libSort] = n.libSort; p[K.favs] = n.favs; p[K.recovered] = n.recovered; p[K.tipApp] = n.tipApp
        }
    }

    /** Marks the settings as of this version. A phone with little memory starts with a lighter recording. */
    suspend fun migrate() {
        val light = context.getSystemService(android.app.ActivityManager::class.java).isLowRamDevice
        update { migrated(it, light) }
    }

    companion object {
        /** The settings of an older version as this one takes them. */
        fun migrated(p: Prefs, light: Boolean): Prefs = when {
            p.version >= 6 -> p
            p.version == 5 -> p.copy(version = 6, bubbleShow = if (p.bubbleShow == 1) 2 else p.bubbleShow)
            p.version == 0 && light -> p.copy(version = 6, profile = 0, resolution = 720, fps = 30, bitrate = 0, bubbleShow = 2)
            // The switch for the heat came to this line in 1.5.0: it starts as 1.4.1 worked, not from what 1.2 wrote for everybody.
            else -> p.copy(version = 6, heatSave = true, bubbleShow = if (p.bubbleShow == 1) 2 else p.bubbleShow)
        }

        /** Quality profiles: what each one sets. Max fps is cut to what the encoder holds when recording starts. */
        /** "Stability" is the surest step the phone check found ([steady]); before the check, 1080p at 60 in H.264. */
        fun profile(p: Prefs, which: Int, steady: com.zenkai.recorder.rec.engine.Verified.Step? = null): Prefs = when (which) {
            1 -> p.copy(profile = 1, resolution = steady?.short ?: 1080, fps = steady?.fps ?: 60, bitrate = 0, codecAuto = false, hevc = steady?.mime == "video/hevc", av1 = false, engine = 0, bitrateMode = 0)
            2 -> p.copy(profile = 2, resolution = 0, fps = 60, bitrate = 0, codecAuto = true, engine = 0, bitrateMode = 0)
            3 -> p.copy(profile = 3, resolution = 0, fps = 0, bitrate = -1, codecAuto = true, engine = 0, bitrateMode = 0)
            // Long recordings: a modest size and rate, the smaller codec, the file grows slowly.
            4 -> p.copy(profile = 4, resolution = 720, fps = 30, bitrate = 0, codecAuto = true, engine = 0, bitrateMode = 0)
            else -> p.copy(profile = 0)
        }
    }
}
