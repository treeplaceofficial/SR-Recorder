package com.recora.app.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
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
    val resolution: Int = 0,          // short side in px; 0 = as the screen
    val fps: Int = 30,
    val bitrate: Int = 0,             // kbps; 0 = chosen from size and fps
    val hevc: Boolean = false,
    val orientation: Int = 0,         // 0 as now, 1 portrait, 2 landscape
    val engine: Int = 0,              // 0 advanced (MediaCodec), 1 compatible (MediaRecorder)
    val wholeScreen: Boolean = false, // Android 14+: do not offer one app only
    // sound
    val audio: Int = AUDIO_MIC,
    val sampleRate: Int = 44100,
    val stereo: Boolean = true,
    val audioBitrate: Int = 128,
    val micBoost: Int = 100,          // % of the microphone when mixed with the inner sound
    // control
    val countdown: Int = 3,
    val bubble: Boolean = true,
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
    val folder: String = "",          // SAF tree uri; empty = Movies/Recora and Pictures/Recora
    val namePattern: String = "yyyyMMdd_HHmmss",
    // look
    val theme: Int = 0,               // 0 system, 1 light, 2 dark
    val dynamic: Boolean = true,
    val black: Boolean = false,
    // drawing
    val penColor: Int = 0xFFFF3B30.toInt(),
    val penWidth: Int = 8,
    // floating button place (fractions of the screen)
    val bubbleX: Float = 1f,
    val bubbleY: Float = 0.3f,
    val camX: Float = 0.05f,
    val camY: Float = 0.6f,
    // first run
    val welcomed: Boolean = false,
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

private val Context.store: DataStore<Preferences> by preferencesDataStore(name = "recora")

class Settings(private val context: Context, scope: CoroutineScope) {
    private object K {
        val resolution = intPreferencesKey("resolution")
        val fps = intPreferencesKey("fps")
        val bitrate = intPreferencesKey("bitrate")
        val hevc = booleanPreferencesKey("hevc")
        val orientation = intPreferencesKey("orientation")
        val engine = intPreferencesKey("engine")
        val wholeScreen = booleanPreferencesKey("whole_screen")
        val audio = intPreferencesKey("audio")
        val sampleRate = intPreferencesKey("sample_rate")
        val stereo = booleanPreferencesKey("stereo")
        val audioBitrate = intPreferencesKey("audio_bitrate")
        val micBoost = intPreferencesKey("mic_boost")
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
    }

    private fun read(p: Preferences): Prefs {
        val d = Prefs()
        return Prefs(
            resolution = p[K.resolution] ?: d.resolution,
            fps = p[K.fps] ?: d.fps,
            bitrate = p[K.bitrate] ?: d.bitrate,
            hevc = p[K.hevc] ?: d.hevc,
            orientation = p[K.orientation] ?: d.orientation,
            engine = p[K.engine] ?: d.engine,
            wholeScreen = p[K.wholeScreen] ?: d.wholeScreen,
            audio = p[K.audio] ?: d.audio,
            sampleRate = p[K.sampleRate] ?: d.sampleRate,
            stereo = p[K.stereo] ?: d.stereo,
            audioBitrate = p[K.audioBitrate] ?: d.audioBitrate,
            micBoost = p[K.micBoost] ?: d.micBoost,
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
        )
    }

    val flow: Flow<Prefs> = context.store.data.map { read(it) }
    val state: StateFlow<Prefs> = flow.stateIn(scope, SharingStarted.Eagerly, Prefs())

    /** The values now, read from disk when the cache has not caught up yet (service start). */
    fun now(): Prefs = runBlocking { flow.first() }

    suspend fun update(change: (Prefs) -> Prefs) {
        context.store.edit { p ->
            val n = change(read(p))
            p[K.resolution] = n.resolution; p[K.fps] = n.fps; p[K.bitrate] = n.bitrate; p[K.hevc] = n.hevc
            p[K.orientation] = n.orientation; p[K.engine] = n.engine; p[K.wholeScreen] = n.wholeScreen
            p[K.audio] = n.audio; p[K.sampleRate] = n.sampleRate; p[K.stereo] = n.stereo
            p[K.audioBitrate] = n.audioBitrate; p[K.micBoost] = n.micBoost
            p[K.countdown] = n.countdown; p[K.bubble] = n.bubble; p[K.quickBubble] = n.quickBubble
            p[K.shakeStop] = n.shakeStop; p[K.screenOff] = n.screenOff; p[K.maxMinutes] = n.maxMinutes
            p[K.cam] = n.cam; p[K.camFront] = n.camFront; p[K.camRound] = n.camRound; p[K.camSize] = n.camSize
            p[K.camAlpha] = n.camAlpha; p[K.shotFormat] = n.shotFormat; p[K.shotQuality] = n.shotQuality
            p[K.folder] = n.folder; p[K.namePattern] = n.namePattern; p[K.theme] = n.theme
            p[K.dynamic] = n.dynamic; p[K.black] = n.black; p[K.penColor] = n.penColor; p[K.penWidth] = n.penWidth
            p[K.bubbleX] = n.bubbleX; p[K.bubbleY] = n.bubbleY; p[K.camX] = n.camX; p[K.camY] = n.camY
            p[K.welcomed] = n.welcomed
        }
    }
}
