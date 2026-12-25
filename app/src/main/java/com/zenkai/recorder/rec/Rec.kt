package com.zenkai.recorder.rec

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.service.quicksettings.TileService
import com.zenkai.recorder.tile.RecordTile
import com.zenkai.recorder.tile.ShotTile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class Phase { IDLE, STARTING, COUNTDOWN, RECORDING, PAUSED, STOPPING, FINALIZING, RECOVERING, SHOOTING }

/** The one truth about the recording: the screens, tiles and bubble only read it. */
data class RecState(
    val phase: Phase = Phase.IDLE,
    /** elapsedRealtime when the recording started (after the countdown). */
    val startedAt: Long = 0,
    /** How long the recording stood paused before the current pause. */
    val pausedTotal: Long = 0,
    /** elapsedRealtime of the current pause, 0 when not paused. */
    val pausedAt: Long = 0,
    val countdown: Int = 0,
    val audioNote: Int = 0,
    val lastSaved: Uri? = null,
    val lastShot: Uri? = null,
    val error: String? = null,
    val camOn: Boolean = false,
    val drawOn: Boolean = false,
    /** What really goes into the file: size, chosen and measured frame rate, codec, sound. */
    val w: Int = 0,
    val h: Int = 0,
    val fpsChosen: Int = 0,
    /** Frames per second really written in the last second; -1 when the engine cannot tell. */
    val fps: Int = -1,
    val codec: String = "",
    val sound: Int = 0,
    val engineName: Int = 0,
    /** The system gave the microphone to another app (a voice chat): only silence comes from it. */
    val micBusy: Boolean = false,
    val hot: Boolean = false,
    /** Files saved during this recording because of the size limit. */
    val parts: Int = 0,
    /** Bytes in the current file. */
    val bytes: Long = 0,
    /** On the strict grid: how many of the frames are repeats, %; -1 otherwise. */
    val repeats: Int = -1,
    /** The recorded app is not on the screen: the video shows its last picture. */
    val hidden: Boolean = false,
    /** Why the microphone gives silence: 1 another app, 2 a call, 3 switched off in Android. */
    val micWhy: Int = 0,
    /** Which sources the file has, and which the person has switched off for now. */
    val hasMic: Boolean = false,
    val hasInner: Boolean = false,
    val micOff: Boolean = false,
    val innerOff: Boolean = false,
    /** Moments marked in this recording. */
    val marks: Int = 0,
) {
    val canStart get() = phase == Phase.IDLE
    val busy get() = phase != Phase.IDLE
    val recording get() = phase == Phase.RECORDING || phase == Phase.PAUSED
    val finalizing get() = phase == Phase.STOPPING || phase == Phase.FINALIZING

    /** Milliseconds of recorded time, without pauses. */
    fun elapsed(now: Long = SystemClock.elapsedRealtime()): Long {
        if (startedAt == 0L) return 0
        val end = if (pausedAt != 0L) pausedAt else now
        return (end - startedAt - pausedTotal).coerceAtLeast(0)
    }
}

object Rec {
    private val _state = MutableStateFlow(RecState())
    val state: StateFlow<RecState> = _state

    fun set(ctx: Context?, change: (RecState) -> RecState) {
        val before = _state.value
        _state.update(change)
        val after = _state.value
        if (ctx != null && (before.phase != after.phase)) tiles(ctx)
    }

    fun tiles(ctx: Context) {
        runCatching { TileService.requestListeningState(ctx, ComponentName(ctx, RecordTile::class.java)) }
        runCatching { TileService.requestListeningState(ctx, ComponentName(ctx, ShotTile::class.java)) }
    }

    fun clock(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
    }
}
