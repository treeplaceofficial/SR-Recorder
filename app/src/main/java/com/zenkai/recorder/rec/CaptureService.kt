package com.zenkai.recorder.rec

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.zenkai.recorder.App
import com.zenkai.recorder.App.Companion.prefs
import com.zenkai.recorder.R
import com.zenkai.recorder.core.Crash
import com.zenkai.recorder.core.MarkLog
import com.zenkai.recorder.core.Prefs
import com.zenkai.recorder.media.Shots
import com.zenkai.recorder.media.Storage
import com.zenkai.recorder.overlay.Bubble
import com.zenkai.recorder.overlay.Countdown
import com.zenkai.recorder.overlay.DrawLayer
import com.zenkai.recorder.overlay.FaceCam
import com.zenkai.recorder.overlay.Overlay
import com.zenkai.recorder.rec.engine.AudioCapture
import com.zenkai.recorder.rec.engine.CodecEngine
import com.zenkai.recorder.rec.engine.Compositor
import com.zenkai.recorder.rec.engine.Encoders
import com.zenkai.recorder.rec.engine.Quality
import com.zenkai.recorder.rec.engine.Engine
import com.zenkai.recorder.rec.engine.Geometry
import com.zenkai.recorder.rec.engine.Heat
import com.zenkai.recorder.rec.engine.Ladder
import com.zenkai.recorder.rec.engine.Pick
import com.zenkai.recorder.rec.engine.RecorderEngine
import com.zenkai.recorder.ui.MainActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.sqrt

/**
 * Holds the screen capture for one session: a recording or a screenshot.
 * The screen of the app may close at any time; this service keeps the recording alive and owns its state.
 */
class CaptureService : LifecycleService() {
    companion object {
        private const val TAG = "CaptureService"
        /** The colour of the mark that tells whether windows get into the video: nothing on a screen has it by chance. */
        private val MARK = 0xFFE61BD7.toInt()
        const val ACTION_START = "com.zenkai.recorder.START"
        const val ACTION_PAUSE = "com.zenkai.recorder.PAUSE"
        const val ACTION_RESUME = "com.zenkai.recorder.RESUME"
        const val ACTION_STOP = "com.zenkai.recorder.STOP"
        const val ACTION_SHOT = "com.zenkai.recorder.SHOT"
        const val ACTION_DRAW = "com.zenkai.recorder.DRAW"
        const val ACTION_CAM = "com.zenkai.recorder.CAM"
        const val ACTION_MIC = "com.zenkai.recorder.MIC"
        const val ACTION_INNER = "com.zenkai.recorder.INNER"
        const val ACTION_MARK = "com.zenkai.recorder.MARK"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_MODE = "mode"
        const val MODE_RECORD = 0
        const val MODE_SHOT = 1
        const val NID = 7
        const val NID_DONE = 8
        private const val NID_FROZEN = 9
        private const val FIRST_FRAME_MS = 3000L

        fun send(ctx: Context, action: String) {
            runCatching { ctx.startService(Intent(ctx, CaptureService::class.java).setAction(action)) }
                .onFailure { Log.w(TAG, "send $action", it) }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.zenkai.recorder.core.LocaleHelper.wrap(newBase))
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var p: Prefs
    private var mode = MODE_RECORD
    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var vdW = 0
    private var vdH = 0
    private var engine: Engine? = null
    private var out: Storage.Out? = null
    private var stopping = false
    private var startJob: Job? = null
    private var limitJob: Job? = null
    private var bubble: Bubble? = null
    private var draw: DrawLayer? = null
    private var cam: FaceCam? = null
    private var countdown: Countdown? = null
    /** Draws the screen into the encoder when the shape differs or a watermark is on. */
    private var comp: Compositor? = null
    /** What the virtual display draws into while recording: the compositor or the encoder itself. */
    private var recSurface: android.view.Surface? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var shake: SensorEventListener? = null
    private var shooting = false
    private var parts = 1
    private var sessionId = ""
    private var stopAsked = false
    /** What happens during the recording, for its report. */
    private lateinit var log: Reports.Live

    // What the short report and the moment marks need.
    private var marks = MarkLog()
    private var heatMax = 0
    private var lowered = false
    private var startWall = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            main.post { if (mode == MODE_RECORD) stopRecording(whoStopped()) else finishShot() }
        }

        // Android 14+: the size of what is recorded (one app, or the screen) and whether it can be seen.
        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width <= 0 || height <= 0) return
            content = width to height
            turned()
        }

        override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
            if (Rec.state.value.hidden == !isVisible || mode != MODE_RECORD) return
            Rec.set(null) { it.copy(hidden = !isVisible) }
            log.event(if (isVisible) "shown" else "hidden")
            if (Rec.state.value.recording) notify(recNotification())
        }
    }

    private val displayCallback = object : VirtualDisplay.Callback() {
        override fun onStopped() { main.post { if (vd != null && mode == MODE_RECORD) stopRecording(whoStopped()) } }
    }

    /** Android does not say why it ended the capture; a locked or dark screen tells one of the reasons. */
    private fun whoStopped(): String {
        val locked = runCatching { getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked }.getOrDefault(false)
        val dark = runCatching { !getSystemService(android.os.PowerManager::class.java).isInteractive }.getOrDefault(false)
        return if (locked || dark) "lock" else "system"
    }

    /** The size of the app being recorded, when Android tells it (Android 14+). */
    private var content: Pair<Int, Int>? = null
    private var dpi = 420
    /** What is recorded now: the plan, the rung of the ladder and the encoder. */
    private var plan: Quality.Plan? = null
    private var rungs: List<Pick> = emptyList()
    private var rung = 0
    private var strict = false
    private val restarts = Ladder.Restarts()
    private var renewing = false
    private var partFrom = 0L
    /** Whether windows over other apps get into the video; null when it was not checked. */
    private var seen: Boolean? = null
    private var hz = 60
    private var displayListener: DisplayManager.DisplayListener? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        // A button of an old notification, after the recording's process has gone: there is nothing to act on.
        if (intent?.action != ACTION_START && !::log.isInitialized) {
            runCatching { getSystemService(NotificationManager::class.java).cancel(NID_FROZEN) }
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> if (mode == MODE_RECORD) stopRecording() else finishShot()
            ACTION_SHOT -> shotDuringRecording()
            ACTION_DRAW -> toggleDraw()
            ACTION_CAM -> toggleCam()
            ACTION_MIC -> mute(true)
            ACTION_INNER -> mute(false)
            ACTION_MARK -> mark()
            else -> if (projection == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    // ---------------- start ----------------

    private fun start(intent: Intent) {
        if (projection != null || !Rec.state.value.canStart) return
        stopping = false
        stopAsked = false
        parts = 1; sessionId = java.util.UUID.randomUUID().toString(); content = null; plan = null; rung = 0; seen = null; renewing = false
        marks = MarkLog(); heatMax = 0; lowered = false; startWall = System.currentTimeMillis()
        p = prefs.now()
        log = Reports.Live(this)
        mode = intent.getIntExtra(EXTRA_MODE, MODE_RECORD)
        val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
        Rec.set(this) { it.copy(phase = if (mode == MODE_SHOT) Phase.SHOOTING else Phase.STARTING, error = null, countdown = 0, startedAt = 0, pausedAt = 0, pausedTotal = 0, audioNote = 0) }
        if (!goForeground()) { fail(getString(R.string.err_start)); return }
        if (data == null || code != Activity.RESULT_OK) { fail(getString(R.string.err_consent)); return }
        val mp = runCatching { getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data) }
            .onFailure { Crash.note(this, "getMediaProjection", it) }.getOrNull()
        if (mp == null) { fail(getString(R.string.err_consent)); return }
        projection = mp
        mp.registerCallback(projectionCallback, main)
        if (mode == MODE_SHOT) shoot() else record()
    }

    private fun granted(perm: String) = checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    private fun goForeground(): Boolean {
        val n = notification(getString(R.string.n_preparing), null)
        var types = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        if (Build.VERSION.SDK_INT >= 30 && mode == MODE_RECORD) {
            if (p.hasAudio && granted(Manifest.permission.RECORD_AUDIO)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (p.cam && granted(Manifest.permission.CAMERA)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }
        return runCatching { ServiceCompat.startForeground(this, NID, n, types) }.recoverCatching {
            Log.w(TAG, "startForeground with $types", it)
            ServiceCompat.startForeground(this, NID, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
            // Without its type the microphone would give silence without a word: record without it and say so.
            if (p.hasAudio && p.needsMic) {
                p = p.copy(audio = if (p.audio == Prefs.AUDIO_BOTH) Prefs.AUDIO_INNER else Prefs.AUDIO_NONE)
                log.event("mic_refused"); toast(getString(R.string.mic_refused))
            }
        }.onFailure { Crash.note(this, "startForeground", it) }.isSuccess
    }

    @Suppress("DEPRECATION")
    private fun screen(): Triple<Int, Int, Int> {
        val d = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val size = Point()
        d.getRealSize(size)
        val m = DisplayMetrics()
        d.getRealMetrics(m)
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            // The whole screen as windows see it: right on folding phones and with a changed resolution too.
            val b = Overlay.wm(createDisplayContext(d).createWindowContext(android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)).maximumWindowMetrics.bounds
            if (b.width() > 0 && b.height() > 0) return Triple(b.width(), b.height(), m.densityDpi)
        }.onFailure { Log.w(TAG, "metrics", it) }
        return Triple(size.x, size.y, m.densityDpi)
    }

    private fun record() {
        startJob = lifecycleScope.launch {
            try {
                val (sw, sh, d) = screen()
                dpi = d
                if (p.countdown > 0) {
                    Rec.set(this@CaptureService) { it.copy(phase = Phase.COUNTDOWN, countdown = p.countdown) }
                    if (Overlay.can(this@CaptureService)) countdown = Countdown(Overlay.context(this@CaptureService)).also { it.show() }
                }
                val check = if (Overlay.can(this@CaptureService)) launch { seen = overlaysSeen(sw, sh) } else null
                for (i in p.countdown downTo 1) {
                    Rec.set(null) { it.copy(countdown = i) }
                    countdown?.number(i)
                    notify(notification(getString(R.string.n_countdown, i), null))
                    delay(1000)
                }
                check?.join()
                countdown?.hide(); countdown = null
                if (p.countdown > 0) delay(120) // let the number leave the screen before the first frame
                Rec.set(this@CaptureService) { it.copy(phase = Phase.STARTING, countdown = 0) }
                begin()
                if (stopAsked) stopRecording()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "begin", e)
                Crash.note(this@CaptureService, "begin recording", e)
                fail(getString(R.string.err_begin, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    /**
     * Android allows one virtual display for one consent: it is made once, and then only
     * its size and the surface it draws into are changed.
     */
    private fun show(w: Int, h: Int, target: android.view.Surface?) {
        val s = source()
        val density = Geometry.density(dpi, minOf(s.first, s.second), minOf(w, h))
        val v = vd
        if (v == null) {
            vd = projection!!.createVirtualDisplay("Zenkai", w, h, density, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, target, displayCallback, main)
                ?: throw IllegalStateException("no virtual display")
        } else {
            if (w != vdW || h != vdH) { v.surface = null; v.resize(w, h, density) }
            v.surface = target
        }
        vdW = w; vdH = h
    }

    /**
     * Before the first recorded frame: shows a small mark in a window like the button's and looks for it in the capture.
     * Recording the whole screen takes such windows in, recording one app does not. Undecided counts as "takes them in".
     */
    private suspend fun overlaysSeen(sw: Int, sh: Int): Boolean {
        val oc = Overlay.context(this)
        val side = Overlay.dp(oc, 8f)
        val mark = android.view.View(oc).apply { setBackgroundColor(MARK) }
        val reader = ImageReader.newInstance(sw, sh, PixelFormat.RGBA_8888, 3)
        var frames = 0
        val found = CompletableDeferred<Boolean>()
        try {
            show(sw, sh, reader.surface)
            val lp = Overlay.params(side, side).apply { gravity = android.view.Gravity.BOTTOM or android.view.Gravity.END }
            if (!Overlay.add(Overlay.wm(oc), mark, lp)) return true
            delay(60)
            reader.setOnImageAvailableListener({ r ->
                val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                try {
                    if (found.isCompleted) return@setOnImageAvailableListener
                    frames++
                    if (Shots.count(img, MARK) >= side * side / 12) found.complete(true)
                } finally { img.close() }
            }, main)
            // Moving the mark makes the screen give new frames.
            val move = lifecycleScope.launch { while (true) { delay(60); mark.translationX = if (mark.translationX == 0f) -1f else 0f } }
            val yes = withTimeoutOrNull(500) { found.await() }
            move.cancel()
            // Several frames without the mark: windows stay out. No frames at all: nobody knows.
            return yes ?: (frames < 3)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "overlay check", e)
            return true
        } finally {
            Overlay.remove(Overlay.wm(oc), mark)
            runCatching { vd?.surface = null }
            reader.close()
        }
    }

    private fun source(): Pair<Int, Int> = content ?: screen().let { it.first to it.second }

    private fun planFor(sw: Int, sh: Int) = Quality.plan(this, p, sw, sh, Watermark.wanted(this, p) || camInside())

    /** The camera's window does not get into the video, so its picture is drawn into it. */
    private fun camInside() = seen == false && (p.cam || cam != null) && granted(Manifest.permission.CAMERA)

    private fun rungsFor(pl: Quality.Plan): List<Pick> {
        val name = runCatching { Encoders.caps(pl.mime, pl.outW, pl.outH)?.name }.getOrNull()
        val fps = Quality.fps(p, pl.screenHz, pl, name)
        return Encoders.ladder(pl.mime, pl.outW, pl.outH, fps, if (p.bitrate > 0) p.bitrate * 1000 else p.bitrate, p.bitrateMode, p.keySec, pl.screenHz)
    }

    private suspend fun begin() {
        val (sw, sh) = source()
        val pl = withContext(Dispatchers.IO) { planFor(sw, sh) }
        plan = pl
        hz = pl.screenHz
        rungs = withContext(Dispatchers.IO) { rungsFor(pl) }
        if (rungs.isEmpty()) throw IllegalStateException(getString(R.string.err_codec))
        // MediaRecorder cannot take the phone's own sound nor keep the strict grid: the advanced engine does both.
        val useRecorder = p.engine == 1 && !p.needsInner && !p.cfr
        strict = p.cfr
        // Always start from the user's chosen rung 0: a transient encoder failure in an earlier session
        // must never silently downgrade future recordings.
        var started: Engine? = null
        if (useRecorder) started = open(rungs[0], recorder = true)
        if (started == null) for (i in 0..rungs.lastIndex) {
            if (stopping) return
            rung = i
            started = open(rungs[i], recorder = false)
            if (started != null) break
        }
        if (started == null && !useRecorder) { rung = 0; strict = false; started = open(rungs.last(), recorder = true) }
        val e = started ?: throw IllegalStateException(getString(R.string.err_codec))
        val pick = rungs[rung]
        val o = out!!
        val note = (e as? CodecEngine)?.audioNote ?: if (p.hasAudio && !e.hasAudio) AudioCapture.NOTE_NO_PERMISSION else 0
        val sound = if (e.hasAudio) p.audio else 0
        Rec.set(this) {
            it.copy(phase = Phase.RECORDING, startedAt = partFrom, pausedAt = 0, pausedTotal = 0, countdown = 0, audioNote = note,
                w = pick.w, h = pick.h, fpsChosen = pick.fps, fps = -1, repeats = -1, codec = com.zenkai.recorder.ui.codecName(pick.mime),
                sound = sound, engineName = if (e is CodecEngine) 0 else 1, micBusy = false, hot = false, parts = 0, bytes = 0,
                hasMic = (e as? CodecEngine)?.sound?.hasMic == true, hasInner = (e as? CodecEngine)?.sound?.hasInner == true, micOff = false, innerOff = false)
        }
        when (note) {
            AudioCapture.NOTE_NO_INNER -> log.event("no_inner")
            AudioCapture.NOTE_NO_MIC -> log.event("no_mic")
            AudioCapture.NOTE_NO_PERMISSION -> log.event("no_audio")
        }
        log.event("start")
        seen?.let { log.event("overlays", if (it) "1" else "0") }
        log.open(o.uri, facts(pick, e, pl.screenHz))
        com.zenkai.recorder.core.Phone.Running.set(this, o.uri)
        trackOutput(o)
        if (e is CodecEngine && rung > 0) {
            val was = rungs[0]
            val now = "${Quality.label(pick.w, pick.h)} ${pick.fps}"
            val before = "${Quality.label(was.w, was.h)} ${was.fps}"
            if (Ladder.isQualityDowngrade(was, pick)) lowered = true
            log.event("rung", rung, "$now ${com.zenkai.recorder.ui.codecName(pick.mime)}")
            toast(getString(if (was.w == pick.w && was.fps == pick.fps) R.string.rung_plain else R.string.rung_text, now, before))
        } else {
            if (p.rungAt != 0) App.app.scope.launch { App.app.settings.update { it.copy(rungSig = "", rungAt = 0, rungText = "") } }
            if (p.fps > 0 && pick.fps < minOf(p.fps, hz)) toast(getString(R.string.fps_cut, p.fps, pick.fps))
        }
        if (note != 0) toast(getString(when (note) {
            AudioCapture.NOTE_NO_INNER -> R.string.note_no_inner
            AudioCapture.NOTE_NO_MIC -> R.string.note_no_mic
            else -> R.string.note_no_audio_perm
        }))
        notify(recNotification())
        extras()
        // The size may have changed while the encoder was starting (one app is often smaller than the screen).
        turned()
    }

    /** Starts one rung: a new file, an encoder and the screen on it. Null when it does not give a picture; then all is put away. */
    private suspend fun open(pick: Pick, recorder: Boolean): Engine? {
        val pl = plan!!
        val o = withContext(Dispatchers.IO) { Storage.newVideo(this@CaptureService, p) }
        if (o.fellBack) { log.event("folder"); toast(getString(R.string.folder_gone)) }
        // Register in RecoveryJournal BEFORE preparing/starting encoders so a crash never leaves an untracked file.
        withContext(Dispatchers.IO) { trackOutput(o) }
        out = o
        val e: Engine = if (recorder) RecorderEngine(this, o, pick, p) else CodecEngine(this, o, pick, p, projection, strict)
        setup(e)
        try {
            if (!recorder && Trial.failRungs > 0) { Trial.failRungs--; throw IllegalStateException("trial") }
            withContext(Dispatchers.IO) { e.prepare() }
            attach(e, pick, pl, e.surface)
            partFrom = SystemClock.elapsedRealtime()
            e.start()
            if (e is CodecEngine && !withContext(Dispatchers.IO) { e.awaitFirst(FIRST_FRAME_MS) }) throw IllegalStateException("no picture in ${FIRST_FRAME_MS / 1000} s")
            engine = e
            if (e is CodecEngine) partFrom = SystemClock.elapsedRealtime() // the video begins with its first picture
            return e
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (x: NoCompositor) {
            // Without OpenGL there is no strict grid: record what the screen gives, and say so.
            Log.w(TAG, "strict without compositor", x)
            putAway(e, o)
            strict = false
            toast(getString(R.string.cfr_failed))
            return open(pick, recorder)
        } catch (x: Exception) {
            Log.w(TAG, "rung ${pick.codec} ${pick.w}x${pick.h}@${pick.fps} failed", x)
            Crash.note(this, "start ${pick.codec} ${pick.w}x${pick.h}@${pick.fps}", x)
            log.event("refused", "${pick.codec} ${pick.w}×${pick.h} ${pick.fps} FPS", why(x))
            putAway(e, o)
            return null
        }
    }

    private class NoCompositor(e: Throwable) : Exception(e)

    private suspend fun putAway(e: Engine, o: Storage.Out) = withContext(Dispatchers.IO) {
        runCatching { vd?.surface = null }
        comp?.release(); comp = null; recSurface = null
        runCatching { e.release() }
        o.discard()
        com.zenkai.recorder.media.RecoveryJournal.complete(this@CaptureService, o.uri.toString())
        out = null
    }

    /** Puts the screen onto the encoder: straight, or through OpenGL when something must be drawn or kept in time. */
    private fun attach(e: Engine, pick: Pick, pl: Quality.Plan, surface: android.view.Surface, bare: Boolean = false) {
        // The encoder may have made the video a little smaller: the screen picture follows it.
        val k = minOf(1.0, pick.w.toDouble() / pl.outW)
        val pace = (e as? CodecEngine)?.pacing
        // Android 8 and 9 have no limiter in the encoder: frames above the chosen rate are dropped here.
        val limit = pace != null && Build.VERSION.SDK_INT < 29 && pick.fps < pl.screenHz
        val old = comp
        var w = pick.w
        var h = pick.h
        var target = surface
        if (!bare && (pl.compose || pace?.strict == true || limit)) {
            if (pl.compose && (pl.outW != pl.srcW || pl.outH != pl.srcH)) { w = Geometry.even((pl.srcW * k).toInt()); h = Geometry.even((pl.srcH * k).toInt()) }
            val c = runCatching { compositor(surface, pick, w, h, pl.crop, pace) }.onFailure {
                Log.w(TAG, "compositor", it); Crash.note(this, "compositor", it); log.event("compositor", why(it))
                if (pace?.strict == true) throw NoCompositor(it)
            }.getOrNull()
            if (c != null) { comp = c; target = c.input } else { comp = null; w = pick.w; h = pick.h }
        } else comp = null
        recSurface = target
        show(w, h, target)
        if (old != null && old !== comp) { old.finish(); old.release() }
        cam?.into(comp?.takeIf { camInside() })
    }

    private fun compositor(surface: android.view.Surface, pick: Pick, w: Int, h: Int, crop: Boolean, pace: CodecEngine.Pacing?) =
        Compositor(surface, pick.w, pick.h, w, h, crop, Watermark.marks(this, p, pick.w, pick.h), pace).also { it.start() }

    /** Puts OpenGL between the screen and a running encoder: it ignores its limit, or the camera has come on. */
    private fun insertCompositor(because: String) {
        val e = engine as? CodecEngine ?: return
        if (comp != null || renewing || stopping) return
        val pick = rungs.getOrNull(rung) ?: return
        val v = vd ?: return
        log.event(because)
        runCatching {
            v.surface = null
            val c = compositor(e.surface, e.current, vdW, vdH, true, e.pacing)
            comp = c; recSurface = c.input
            v.surface = c.input
            cam?.into(c.takeIf { camInside() })
        }.onFailure { Log.w(TAG, "insert compositor ${pick.codec}", it); Crash.note(this, "compositor", it); comp = null; recSurface = e.surface; runCatching { v.surface = e.surface } }
        e.key()
    }

    // ---------------- the size changes, the encoder fails ----------------

    private val turn = Runnable { settle() }

    /** The screen has turned, folded or changed its resolution, or the recorded app its size: wait until it stays so. */
    private fun turned() {
        main.removeCallbacks(turn)
        if (mode == MODE_RECORD) main.postDelayed(turn, if (SystemClock.elapsedRealtime() - partFrom < 1500 && parts == 1) 250 else 1000)
    }

    private fun settle() {
        val now = plan ?: return
        if (stopping || !Rec.state.value.recording || engine !is CodecEngine) return
        if (Rec.state.value.phase == Phase.PAUSED) return // looked at again when the recording goes on
        if (renewing) { turned(); return }
        lifecycleScope.launch {
            val (w, h) = source()
            val next = withContext(Dispatchers.IO) { planFor(w, h) }
            // A fixed shape keeps its picture; the screen is fitted into it as before.
            if (next.outW == now.outW && next.outH == now.outH) return@launch
            renew(next, "turn")
        }
    }

    /** Goes on in a new file with a new encoder; the sound is not interrupted. */
    private suspend fun renew(pl: Quality.Plan, because: String) {
        val e = engine as? CodecEngine ?: return
        if (renewing || stopping) return
        renewing = true
        try {
            val old = out ?: return
            val list = withContext(Dispatchers.IO) { rungsFor(pl) }
            var i = if (because == "turn") rung else rung + 1
            var oldFirst = because != "turn"
            while (i <= list.lastIndex) {
                val pick = list[i]
                val next = withContext(Dispatchers.IO) { Storage.newVideo(this@CaptureService, p) }
                withContext(Dispatchers.IO) { trackOutput(next, parts + 1) }
                val went = withContext(Dispatchers.IO) {
                    runCatching {
                        e.next(next, pick, oldFirst, detach = { runCatching { vd?.surface = null }; comp?.release(); comp = null },
                            attach = { s -> attach(e, pick, pl, s) },
                            done = { ok, timedOut -> partDone(old, ok, timedOut) })
                    }
                }
                if (went.isSuccess) {
                    out = next; plan = pl; rungs = list; rung = i
                    parts++
                    keepMarks(old.name)
                    val size = "${pick.w}×${pick.h}"
                    val code = if (because == "turn") "turn" else "restart"
                    log.event(code, size)
                    log.open(next.uri, facts(pick, e, pl.screenHz))
                    com.zenkai.recorder.core.Phone.Running.set(this, next.uri)
                    trackOutput(next)
                    log.event(code, size)
                    partFrom = SystemClock.elapsedRealtime()
                    Rec.set(null) { it.copy(w = pick.w, h = pick.h, fpsChosen = pick.fps, codec = com.zenkai.recorder.ui.codecName(pick.mime)) }
                    notify(recNotification())
                    return
                }
                Log.w(TAG, "next ${pick.codec} ${pick.w}x${pick.h}", went.exceptionOrNull())
                next.discard()
                withContext(Dispatchers.IO) { com.zenkai.recorder.media.RecoveryJournal.complete(this@CaptureService, next.uri.toString()) }
                // The phone may hold only one encoder of this size at a time: close the old one first, then a rung lower.
                if (!oldFirst) oldFirst = true else i++
            }
            Crash.note(this, "no encoder for the next part", IllegalStateException(because))
            renewing = false
            stopRecording("error")
        } finally { renewing = false }
    }

    private fun encoderFailed(err: Throwable) {
        if (stopping || engine !is CodecEngine) return
        Crash.note(this, "encoder", err)
        log.event("failure", why(err))
        val pl = plan
        if (pl == null || !Rec.state.value.recording) return // still starting: the ladder goes on by itself
        if (!restarts.allow(SystemClock.elapsedRealtime())) { toast(getString(R.string.err_engine)); stopRecording("error"); return }
        lifecycleScope.launch { renew(pl, "failure") }
    }

    /** Switches the microphone or the phone's own sound off and on while recording; the track goes on with silence. */
    private fun mute(mic: Boolean) {
        val a = (engine as? CodecEngine)?.sound ?: return
        if (!Rec.state.value.recording || (if (mic) !a.hasMic else !a.hasInner)) return
        val off = if (mic) !a.micOff else !a.innerOff
        if (mic) a.micOff = off else a.innerOff = off
        log.event(if (mic) (if (off) "mic_off" else "mic_on") else if (off) "inner_off" else "inner_on")
        Rec.set(null) { if (mic) it.copy(micOff = off) else it.copy(innerOff = off) }
    }

    private fun why(t: Throwable) = (t.message ?: t.javaClass.simpleName).lines().first().take(160)

    /** What the recording was made with, for its report: no paths, no names. */
    private fun facts(pick: Pick, e: Engine, hz: Int): Map<String, String> = linkedMapOf(
        "app" to com.zenkai.recorder.BuildConfig.VERSION_NAME,
        "android" to Build.VERSION.RELEASE,
        "size" to "${pick.w}×${pick.h}",
        "fps" to pick.fps.toString(),
        "codec" to com.zenkai.recorder.ui.codecName(pick.mime),
        "encoder" to pick.codec,
        "bitrate" to pick.bitrate.toString(),
        "mode" to when (pick.mode) {
            android.media.MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR -> "CBR"
            android.media.MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ -> "CQ"
            else -> "VBR"
        },
        "engine" to if (e is CodecEngine) "0" else "1",
        "rung" to rung.toString(),
        "audio" to (if (e.hasAudio) p.audio else 0).toString(),
        "cfr" to if (strict && e is CodecEngine) "1" else "0",
        "safe" to if (p.safeFile && e is CodecEngine) "1" else "0",
        "hz" to hz.toString(),
    )

    /** The bubble, the camera, the sensors and the time limit. */
    private fun extras() {
        if (Overlay.can(this)) {
            val oc = Overlay.context(this)
            if (p.bubbleShow == 2 || (p.bubbleShow == 1 && seen == false)) bubble = Bubble.recording(oc, p, this).also { it.show() }
            else if (p.bubbleShow == 1 && !p.saidWhole) {
                Toast.makeText(this, R.string.magic_whole_tip, Toast.LENGTH_LONG).show()
                App.app.scope.launch { App.app.settings.update { it.copy(saidWhole = true) } }
            }
            if (p.cam) toggleCam()
        } else if (p.bubbleShow == 2) {
            Toast.makeText(this, R.string.need_overlay, Toast.LENGTH_LONG).show()
        }
        if (p.screenOff != 0) {
            screenReceiver = object : BroadcastReceiver() {
                val rule = ScreenRule(p.screenOff)
                override fun onReceive(c: Context, i: Intent) {
                    val act = if (i.action == Intent.ACTION_SCREEN_ON) rule.light() else rule.dark(Rec.state.value.phase == Phase.RECORDING)
                    when (act) {
                        ScreenRule.Act.PAUSE -> pause()
                        ScreenRule.Act.RESUME -> resume()
                        ScreenRule.Act.STOP -> stopRecording("screen")
                        ScreenRule.Act.NOTHING -> {}
                    }
                }
            }.also { registerReceiver(it, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }) }
        }
        if (p.shakeStop) {
            val sm = getSystemService(SensorManager::class.java)
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { acc ->
                val began = SystemClock.elapsedRealtime()
                var hits = 0
                var lastHit = 0L
                shake = object : SensorEventListener {
                    override fun onSensorChanged(ev: SensorEvent) {
                        val g = sqrt(ev.values[0] * ev.values[0] + ev.values[1] * ev.values[1] + ev.values[2] * ev.values[2]) / SensorManager.GRAVITY_EARTH
                        val now = SystemClock.elapsedRealtime()
                        if (now - began < 2000 || g < 2.6f) return
                        if (now - lastHit > 1200) hits = 0
                        if (now - lastHit > 120) { hits++; lastHit = now }
                        if (hits >= 3) { hits = 0; stopRecording("shake") }
                    }
                    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
                }.also { sm.registerListener(it, acc, SensorManager.SENSOR_DELAY_GAME) }
            }
        }
        val dm = getSystemService(DisplayManager::class.java)
        var rate = dm.getDisplay(Display.DEFAULT_DISPLAY).mode.refreshRate
        log.event("screen_hz", Math.round(rate))
        displayListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) {}
            override fun onDisplayRemoved(id: Int) {}
            override fun onDisplayChanged(id: Int) {
                if (id != Display.DEFAULT_DISPLAY) return
                val r = dm.getDisplay(id)?.mode?.refreshRate ?: return
                if (Math.round(r) != Math.round(rate)) { rate = r; log.event("screen_hz", Math.round(r)) }
                turned()
            }
        }.also { dm.registerDisplayListener(it, main) }
        limitJob = lifecycleScope.launch {
            // The watch only reports and protects: a failing system service must never end the recording.
            try { watch() } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (t: Throwable) { Crash.note(this@CaptureService, "watch", t) }
        }
    }

    /**
     * Once a second: the frame rate really written, the time and size limits, free space,
     * the phone's heat and whether another app took the microphone.
     */
    private suspend fun watch() {
        var lastNote = ""
        var warnedHot = false
        var warnedQuiet = false
        var micSaid = false
        var frozenSaid = false
        var overloadSaid = false
        var room = Float.NaN
        var ticks = 0
        val heat = Heat()
        var full = 0
        var bitrateOf: Pick? = null
        val pm = getSystemService(android.os.PowerManager::class.java)
        while (true) {
            delay(1000)
            val s = Rec.state.value
            if (!s.recording) continue
            val e = engine ?: break
            ticks++
            if (Trial.run(ticks, onEncoder = { encoderFailed(IllegalStateException("trial")) }, onSystem = { runCatching { projection?.stop() } })) continue
            if (p.maxMinutes > 0 && s.elapsed() >= p.maxMinutes * 60_000L) { stopRecording("limit"); break }
            var fps = -1
            var repeats = -1
            if (e is CodecEngine) {
                fps = if (s.phase == Phase.PAUSED) 0 else e.liveFps()
                if (strict) repeats = Math.round(e.meter.repeats).toInt()
                if (p.sizeLimitMb > 0 && e.fileBytes > p.sizeLimitMb * 1_000_000L && !renewing) rotate(e)
                if (!overloadSaid && (comp?.missed ?: 0) > 0) { overloadSaid = true; log.event("overload") }
            }
            val free = Storage.free().let { if (it <= 0) Long.MAX_VALUE else it }
            // Keep room for the end of the file: at 160 Mbit/s that is 20 MB a second.
            val perSec = ((e as? CodecEngine)?.bitrate ?: 16_000_000) / 8L
            if (free < maxOf(300L * 1024 * 1024, perSec * 30)) { toast(getString(R.string.low_space)); stopRecording("space"); break }
            val status = if (Build.VERSION.SDK_INT >= 29) runCatching { pm.currentThermalStatus }.getOrDefault(0) else 0
            // The forecast may be asked for only now and then; Android gives nothing when asked too often.
            if (Build.VERSION.SDK_INT >= 30 && ticks % 10 == 1) room = runCatching { pm.getThermalHeadroom(10) }.getOrDefault(Float.NaN)
            if (e is CodecEngine) {
                if (bitrateOf != e.current) { bitrateOf = e.current; full = e.current.bitrate; if (heat.share < 1) e.setBitrate((full * heat.share).toInt()) }
                val was = heat.share
                if (p.heatSave && heat.look(SystemClock.elapsedRealtime(), status, room)) {
                    lowered = true
                    e.setBitrate(maxOf(minOf(full, 2_000_000), (full * heat.share).toInt()))
                    val mb = Math.round(e.bitrate / 1e6)
                    log.event(if (heat.share < was) "heat_down" else "heat_up", mb)
                    if (!warnedHot) { warnedHot = true; toast(getString(R.string.hot_lowered, mb)) }
                }
            }
            heatMax = maxOf(heatMax, status)
            val hot = status >= android.os.PowerManager.THERMAL_STATUS_SEVERE || heat.share < 1
            // The person keeps the quality as it is: the heat is only told of.
            if (hot && !warnedHot && !(p.heatSave && e is CodecEngine)) { warnedHot = true; log.event("heat"); toast(getString(if (p.heatSave) R.string.hot else R.string.hot_can_lower)) }
            // Past this the phone itself starts cutting: the file is closed while it still can be.
            if (status >= android.os.PowerManager.THERMAL_STATUS_CRITICAL) { toast(getString(R.string.hot_stop)); stopRecording("hot"); break }
            // The phone's own sound has been silent for long: an app may forbid recording it. Said once.
            val quiet = (e as? CodecEngine)?.innerSilentMs ?: -1L
            if (quiet > 20_000 && !warnedQuiet) { warnedQuiet = true; toast(getString(R.string.inner_silent)); log.event("inner_silent") }
            val busy = micSilent(e)
            if (busy != 0 && !s.micBusy) { log.event("mic_silent", busy); if (!micSaid) { micSaid = true; toast(getString(micText(busy))) } }
            if (busy == 0 && s.micBusy) log.event("mic_heard")
            // No pictures for a minute: a still screen, or a capture that Android ended without a word. Nobody can tell, so the person is asked.
            val still = Trial.noFrames || (e is CodecEngine && s.phase == Phase.RECORDING && e.freshAt > 0 && SystemClock.elapsedRealtime() - maxOf(e.freshAt, s.startedAt) > 60_000)
            if (still && !frozenSaid && pm.isInteractive && (!Trial.noFrames || ticks > 60)) { frozenSaid = true; askFrozen(); log.event("no_frames") }
            if (!still && frozenSaid) { frozenSaid = false; getSystemService(NotificationManager::class.java).cancel(NID_FROZEN) }
            Rec.set(null) { it.copy(fps = fps, repeats = repeats, hot = hot, micBusy = busy != 0, micWhy = busy, bytes = (e as? CodecEngine)?.fileBytes ?: it.bytes) }
            val note = "$fps|$repeats|$hot|$busy|${s.phase}"
            if (note != lastNote && (fps < 0 || System.currentTimeMillis() / 1000 % 2 == 0L || hot || busy != 0 || p.islandShow >= 2)) { lastNote = note; notify(recNotification()) }
        }
    }

    /** Why the microphone gives silence: 0 it does not, 1 another app has it, 2 a call, 3 it is switched off in Android. */
    private fun micSilent(e: Engine): Int {
        val a = (e as? CodecEngine)?.sound ?: return 0
        if (!a.hasMic) return 0
        val am = getSystemService(android.media.AudioManager::class.java)
        if (Trial.micSilent) return 1
        val muted = Build.VERSION.SDK_INT >= 31 && runCatching { getSystemService(android.hardware.SensorPrivacyManager::class.java).supportsSensorToggle(android.hardware.SensorPrivacyManager.Sensors.MICROPHONE) }.getOrDefault(false) && am.isMicrophoneMute
        if (!a.micSilenced && !muted) return 0
        return when {
            am.mode == android.media.AudioManager.MODE_IN_CALL || am.mode == android.media.AudioManager.MODE_IN_COMMUNICATION -> 2
            muted -> 3
            else -> 1
        }
    }

    private fun micText(why: Int) = when (why) { 2 -> R.string.mic_call; 3 -> R.string.mic_switched; else -> R.string.mic_busy }

    private fun askFrozen() {
        val n = NotificationCompat.Builder(this, App.CH_DONE)
            .setSmallIcon(R.drawable.ic_stat_rec)
            .setContentTitle(getString(R.string.frozen_title))
            .setContentText(getString(R.string.frozen_text))
            .setAutoCancel(true)
            .setContentIntent(open())
            .addAction(R.drawable.ic_stop, getString(R.string.frozen_stop), act(ACTION_STOP, 1))
            .build()
        runCatching { getSystemService(NotificationManager::class.java).notify(NID_FROZEN, n) }
    }

    private fun trackOutput(o: Storage.Out, partIndex: Int = parts) {
        com.zenkai.recorder.media.RecoveryJournal.track(
            this,
            com.zenkai.recorder.media.RecoveryJournal.Entry(
                sessionId = sessionId,
                uri = o.uri.toString(),
                name = o.name,
                where = o.where,
                filePath = o.filePath,
                startedAtSec = System.currentTimeMillis() / 1000,
                state = com.zenkai.recorder.media.RecoveryJournal.State.RECORDING,
                partIndex = partIndex,
            )
        )
    }

    /**
     * Finalizes a recording output without ever silently deleting non-empty user data:
     * - If playable (even if encoder stop timed out), patches duration if needed, remuxes to classic MP4, and commits.
     * - If non-empty and unplayable, leaves the file intact on disk and marks it QUARANTINED in RecoveryJournal.
     * - Only truly empty (0-byte) files are discarded.
     */
    private fun finalizeOutput(o: Storage.Out, ok: Boolean, writerAlive: Boolean = false, progress: (Float) -> Unit = {}): Uri? {
        val origUri = o.uri.toString()
        if (writerAlive) {
            // mux-writer or encoder stop timed out and may still hold/write o.pfd:
            // NEVER run MediaExtractor, Mp4Duration.patch, Storage.classic, commit, or discard concurrently.
            Log.e(TAG, "skipping finalizeOutput while writer thread is still alive; leaving file quarantined for next-start recovery")
            com.zenkai.recorder.media.RecoveryJournal.markState(this, origUri, com.zenkai.recorder.media.RecoveryJournal.State.QUARANTINED)
            return null
        }
        com.zenkai.recorder.media.RecoveryJournal.markState(this, origUri, com.zenkai.recorder.media.RecoveryJournal.State.FINALIZING)
        val playable = o.playable()
        if (playable) {
            if (!ok && com.zenkai.recorder.media.Remux.fragmented(o.pfd.fileDescriptor)) {
                runCatching {
                    val dur = com.zenkai.recorder.rec.engine.Mp4Duration.measure(o.pfd.fileDescriptor) + 33_000
                    com.zenkai.recorder.rec.engine.Mp4Duration.patch(o.pfd.fileDescriptor, dur)
                }
            }
            val finalOut = Storage.classic(this, p, o, progress)
            val committed = runCatching { finalOut.commit() }.getOrNull()
            if (committed != null) {
                com.zenkai.recorder.media.RecoveryJournal.complete(this, origUri)
                com.zenkai.recorder.media.RecoveryJournal.complete(this, finalOut.uri.toString())
                return committed
            }
            // commit() failed: preserve file intact for recovery (abandonForRecovery works because done stays false on commit failure).
            finalOut.abandonForRecovery()
            com.zenkai.recorder.media.RecoveryJournal.markState(this, finalOut.uri.toString(), com.zenkai.recorder.media.RecoveryJournal.State.QUARANTINED)
            return null
        }
        if (o.hasData()) {
            Log.w(TAG, "unfinished recording has data (${o.statSize()} B) but is not playable: quarantined for recovery")
            o.abandonForRecovery()
            com.zenkai.recorder.media.RecoveryJournal.markState(this, origUri, com.zenkai.recorder.media.RecoveryJournal.State.QUARANTINED)
            return null
        }
        o.discard()
        com.zenkai.recorder.media.RecoveryJournal.complete(this, origUri)
        return null
    }

    /** The current file reached the size limit: the next one takes over without a pause. */
    private fun rotate(e: CodecEngine) {
        if (renewing) return
        val old = out ?: return
        val next = runCatching { Storage.newVideo(this, p) }.getOrNull() ?: return
        out = next
        keepMarks(old.name)
        parts++
        log.event("part", parts)
        log.open(next.uri)
        com.zenkai.recorder.core.Phone.Running.set(this, next.uri)
        trackOutput(next)
        log.event("part", parts)
        e.rotate(next) { ok, timedOut -> partDone(old, ok, timedOut) }
    }

    private fun partDone(o: Storage.Out, ok: Boolean, writerAlive: Boolean = false) {
        val uri = finalizeOutput(o, ok, writerAlive)
        if (uri != null) main.post {
            Rec.set(null) { it.copy(parts = it.parts + 1, lastSaved = uri) }
            toast(getString(R.string.part_saved, Rec.state.value.parts))
        }
    }

    private fun setup(e: Engine) {
        e.onError = { err -> main.post {
            if (!stopping && engine === e) { Crash.note(this, "engine", err); log.event("failure", why(err)); toast(getString(R.string.err_engine)); stopRecording("error") }
        } }
        if (e is CodecEngine) {
            e.onVideoError = { err -> main.post { if (engine === e) encoderFailed(err) } }
            e.onBroken = { err -> main.post { if (!stopping && engine === e) { Crash.note(this, "writing the file", err); log.event("write", why(err)); toast(getString(R.string.err_write)); stopRecording("write") } } }
            e.onOverflow = { bps -> log.event("slow_storage", "%.0f".format(java.util.Locale.US, bps / 1e6)) }
            e.onFlood = { main.post { if (engine === e) insertCompositor("flood") } }
            e.onSound = { code -> main.post { log.event(code) } }
        }
        if (e is RecorderEngine && p.sizeLimitMb > 0) {
            e.limit = p.sizeLimitMb * 1_000_000L
            e.nextFile = { runCatching { Storage.newVideo(this, p).also { trackOutput(it, parts + 1) } }.getOrNull() }
            e.fileDone = { o, ok ->
                keepMarks(o.name)
                parts++
                log.event("part", parts)
                log.open(e.current.uri)
                trackOutput(e.current)
                log.event("part", parts)
                Thread { partDone(o, ok) }.start()
            }
        }
    }

    // ---------------- control ----------------

    private fun pause() {
        val s = Rec.state.value
        if (s.phase != Phase.RECORDING) return
        engine?.pause()
        log.event("pause")
        Rec.set(this) { it.copy(phase = Phase.PAUSED, pausedAt = SystemClock.elapsedRealtime()) }
        notify(recNotification())
    }

    private fun resume() {
        val s = Rec.state.value
        if (s.phase != Phase.PAUSED) return
        engine?.resume()
        log.event("resume")
        nudge()
        turned()
        Rec.set(this) { it.copy(phase = Phase.RECORDING, pausedTotal = it.pausedTotal + (SystemClock.elapsedRealtime() - it.pausedAt), pausedAt = 0) }
        notify(recNotification())
    }

    /** After a pause a still screen would give no picture until something moves: ask for the present one. */
    private fun nudge() {
        val v = vd ?: return
        if (comp != null || renewing) return
        runCatching { v.surface = null; v.surface = recSurface }
    }

    private fun toggleDraw() {
        if (!Rec.state.value.recording) return
        if (!Overlay.can(this)) { toast(getString(R.string.need_overlay)); return }
        val d = draw
        if (d != null) { d.hide(); draw = null; Rec.set(null) { it.copy(drawOn = false) }; return }
        if (seen == false) toast(getString(R.string.draw_outside))
        draw = DrawLayer(Overlay.context(this), p, onClose = { draw?.hide(); draw = null; Rec.set(null) { it.copy(drawOn = false) } }).also { it.show() }
        Rec.set(null) { it.copy(drawOn = true) }
        bubble?.raise()
    }

    private fun toggleCam() {
        if (!Rec.state.value.recording) return
        if (!Overlay.can(this)) { toast(getString(R.string.need_overlay)); return }
        val c = cam
        if (c != null) { c.into(null); comp?.noCamera(); c.hide(); cam = null; Rec.set(null) { it.copy(camOn = false) }; return }
        if (!granted(Manifest.permission.CAMERA)) { toast(getString(R.string.need_camera)); return }
        // The service takes the camera's type only now, when the camera is wanted.
        if (Build.VERSION.SDK_INT >= 30 && foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA == 0)
            runCatching { ServiceCompat.startForeground(this, NID, recNotification(), foregroundServiceType or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA) }
                .onFailure { Log.w(TAG, "camera type", it); Crash.note(this, "camera type", it); toast(getString(R.string.cam_refused)); return }
        cam = FaceCam(Overlay.context(this), this, p, onFail = { msg ->
            toast(msg); cam?.hide(); cam = null; Rec.set(null) { it.copy(camOn = false) }
        }).also { it.show() }
        Rec.set(null) { it.copy(camOn = true) }
        if (seen == false) {
            // Recording one app leaves the camera's window out: its picture is drawn into the video instead.
            if (comp == null) insertCompositor("cam_inside") else cam?.into(comp)
        }
        bubble?.raise()
    }

    private fun shotDuringRecording() {
        val v = vd ?: return
        val e = engine ?: return
        if (shooting || renewing || !Rec.state.value.recording || mode != MODE_RECORD) return
        shooting = true
        // A screenshot is also a moment worth finding again in the video.
        addMark(false)
        lifecycleScope.launch {
            val reader = ImageReader.newInstance(vdW, vdH, PixelFormat.RGBA_8888, 2)
            val got = CompletableDeferred<Bitmap?>()
            reader.setOnImageAvailableListener({ r ->
                val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                if (!got.isCompleted) got.complete(runCatching { Shots.toBitmap(img) }.getOrNull())
                img.close()
            }, main)
            bubble?.hideForShot(true)
            delay(90)
            try {
                v.surface = reader.surface
                withTimeoutOrNull(2500) { got.await() }
            } finally {
                runCatching { v.surface = recSurface ?: e.surface }
                e.key()
                bubble?.hideForShot(false)
            }
            val bmp = if (got.isCompleted) got.await() else null
            reader.close()
            shooting = false
            if (bmp == null) { Log.w(TAG, "no frame for the screenshot"); toast(getString(R.string.err_shot)); return@launch }
            val uri = withContext(Dispatchers.IO) { runCatching { Storage.saveBitmap(this@CaptureService, p, bmp) }.getOrNull() }
            bmp.recycle()
            if (uri != null) {
                Rec.set(null) { it.copy(lastShot = uri) }
                toast(getString(R.string.shot_saved))
            } else toast(getString(R.string.err_shot))
        }
    }

    /** «Отметка»: the moment is kept with the file, to jump to it or cut a clip around it later. */
    private fun mark() = addMark(true)

    private fun addMark(say: Boolean) {
        val s = Rec.state.value
        if (!s.recording) return
        val t = s.elapsed()
        if (!marks.add(t)) return
        log.event("mark")
        Rec.set(null) { it.copy(marks = marks.total) }
        if (say) toast(getString(R.string.mark_done, Rec.clock(marks.inFile(t))))
    }

    /** The marks so far belong to the file that ends here. */
    private fun keepMarks(name: String) {
        com.zenkai.recorder.core.Marks.put(this, name, marks.part(Rec.state.value.elapsed()))
    }

    // ---------------- stop ----------------

    private fun stopRecording(reason: String = "user") {
        if (stopping) return
        // The engine is being opened: stopping now would race it, so the stop waits until it is up.
        if (Rec.state.value.phase == Phase.STARTING && startJob?.isActive == true) { stopAsked = true; return }
        // A new part is being opened: the stop waits for it.
        if (renewing) { main.postDelayed({ stopRecording(reason) }, 100); return }
        stopping = true
        main.removeCallbacks(turn)
        summary()
        Trial.clear()
        log.event("stop", reason)
        log.close()
        startJob?.cancel()
        limitJob?.cancel()
        val st = Rec.state.value
        Rec.set(this) { it.copy(phase = Phase.STOPPING) }
        removeExtras()
        val e = engine
        val o = (e as? RecorderEngine)?.current ?: out
        val v = vd
        val mp = projection
        val c = comp
        vd = null; engine = null; out = null; projection = null; comp = null; recSurface = null
        lifecycleScope.launch {
            var saved: Uri? = null
            val elapsed = Rec.state.value.elapsed()
            withContext(Dispatchers.IO) {
                runCatching { c?.finish() }
                runCatching { v?.release() }
                runCatching { c?.release() }
                // The encoder is closed on its own thread: a media service that hangs must not keep the session forever.
                val done = CompletableDeferred<Boolean>()
                Thread({
                    done.complete(runCatching { e?.stop() ?: false }.onFailure { Crash.note(this@CaptureService, "engine stop", it) }.getOrDefault(false))
                }, "rec-stop").start()
                val stopResult = withTimeoutOrNull(25_000) { done.await() }
                if (stopResult == null) Log.w(TAG, "the encoder did not stop in time")
                val ok = stopResult == true
                val writerAlive = (stopResult == null) || ((e as? CodecEngine)?.writerTimedOut == true)
                runCatching { mp?.unregisterCallback(projectionCallback) }
                runCatching { mp?.stop() }
                if (o != null) {
                    Rec.set(this@CaptureService) { it.copy(phase = Phase.FINALIZING) }
                    // The crash-safe journal becomes an ordinary MP4 that every app opens and seeks in.
                    val shown = java.util.concurrent.atomic.AtomicInteger(-1)
                    // The copy never waits for the notification: it only posts a new percent.
                    saved = finalizeOutput(o, ok, writerAlive) { part ->
                        val pct = (part * 100).toInt()
                        if (shown.getAndSet(pct) != pct) main.post { notify(savingNotification(part)) }
                    }
                }
            }
            val error = when {
                saved != null -> null
                e == null -> Rec.state.value.error
                else -> getString(R.string.err_empty)
            }
            val fileName = if (saved != null) o?.name.orEmpty() else ""
            if (fileName.isNotEmpty()) com.zenkai.recorder.core.Marks.put(this@CaptureService, fileName, marks.part(elapsed))
            report(st, e, fileName, elapsed, reason, error)
            Rec.set(this@CaptureService) { RecState(lastSaved = saved ?: it.lastSaved, lastShot = it.lastShot, error = error) }
            saved?.let { Done.video(this@CaptureService, it, elapsed, when (reason) {
                "lock" -> R.string.stopped_lock
                "system" -> R.string.stopped_system
                "write" -> R.string.err_write
                "space" -> R.string.low_space
                "hot" -> R.string.hot_stop
                "error" -> R.string.err_engine
                else -> 0
            }) }
            if (saved == null && error != null && e != null) toast(error)
            com.zenkai.recorder.core.Phone.Running.clear(this@CaptureService)
            ServiceCompat.stopForeground(this@CaptureService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** What the screen really gave, for the report. */
    private fun summary() {
        val e = engine as? CodecEngine ?: return
        if (Rec.state.value.elapsed() < 2000) return
        val r = e.meter.summary(Rec.state.value.elapsed() * 1000)
        log.event("rates", "%.1f".format(java.util.Locale.US, r.avg), r.min, r.usual, r.near30, r.near60, r.near90, r.near120, r.above)
        if (strict) log.event("repeats", "%.1f".format(java.util.Locale.US, r.repeats), comp?.missed ?: 0)
        if (e.droppedVideoSamples > 0) log.event("queue_drop", e.droppedVideoSamples.toInt())
        if (e.droppedAudioSamples > 0) log.event("audio_drop", e.droppedAudioSamples.toInt())
        if (e.nonMonotonicPts > 0) log.event("pts_fix", e.nonMonotonicPts.toInt())
    }

    /** The recording's short report for «Диагностика»: kept on the phone only. */
    private fun report(st: RecState, e: Engine?, file: String, ms: Long, why: String, error: String?) {
        val r = (e as? CodecEngine)?.takeIf { ms >= 2000 }?.meter?.summary(ms * 1000)
        runCatching {
            com.zenkai.recorder.core.Sessions.add(this, com.zenkai.recorder.core.Session(
                at = startWall, file = file, w = st.w, h = st.h, fpsWanted = st.fpsChosen,
                fpsAvg = r?.avg?.toFloat() ?: -1f, fpsLow = r?.min ?: -1,
                codec = st.codec, encoder = rungs.getOrNull(rung)?.codec.orEmpty(), bitrate = (e as? CodecEngine)?.bitrate ?: 0, ms = ms, bytes = st.bytes,
                sound = st.sound, tracks = (e as? CodecEngine)?.audioTracks ?: if (st.sound != 0) 1 else 0, engine = st.engineName,
                end = if (error != null && why == "user") "error" else why, error = error.orEmpty(), heatMax = heatMax, lowered = lowered,
                marks = marks.total, parts = st.parts,
            ))
        }
    }

    private fun removeExtras() {
        displayListener?.let { getSystemService(DisplayManager::class.java).unregisterDisplayListener(it) }; displayListener = null
        runCatching { getSystemService(NotificationManager::class.java).cancel(NID_FROZEN) }
        countdown?.hide(); countdown = null
        bubble?.hide(); bubble = null
        draw?.hide(); draw = null
        cam?.hide(); cam = null
        screenReceiver?.let { runCatching { unregisterReceiver(it) } }; screenReceiver = null
        shake?.let { getSystemService(SensorManager::class.java).unregisterListener(it) }; shake = null
    }

    private fun fail(msg: String) {
        stopping = true
        main.removeCallbacks(turn)
        Log.w(TAG, "fail: $msg")
        val mp = projection
        projection = null
        runCatching { vd?.release() }; vd = null
        runCatching { comp?.release() }; comp = null; recSurface = null
        runCatching { engine?.release() }; engine = null
        out?.let { o ->
            if (o.hasData()) o.abandonForRecovery()
            else { o.discard(); com.zenkai.recorder.media.RecoveryJournal.complete(this, o.uri.toString()) }
        }
        out = null
        removeExtras()
        runCatching { mp?.unregisterCallback(projectionCallback) }
        runCatching { mp?.stop() }
        if (mode == MODE_RECORD) report(Rec.state.value, null, "", 0, "error", msg)
        Rec.set(this) { RecState(lastSaved = it.lastSaved, lastShot = it.lastShot, error = msg) }
        toast(msg)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------------- screenshot ----------------

    private var shotReader: ImageReader? = null

    private fun shoot() {
        val (w, h, dpi) = screen()
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        shotReader = reader
        val latest = arrayOfNulls<android.media.Image>(1)
        reader.setOnImageAvailableListener({ r ->
            val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            latest[0]?.close()
            latest[0] = img
        }, main)
        vd = runCatching { projection!!.createVirtualDisplay("Zenkai shot", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, main) }
            .onFailure { Crash.note(this, "shot display", it) }.getOrNull()
        if (vd == null) { fail(getString(R.string.err_shot)); return }
        lifecycleScope.launch {
            // The system's question slides away first; then the latest frame is the screen as the person sees it.
            delay(650)
            var waited = 0
            while (latest[0] == null && waited < 2000) { delay(100); waited += 100 }
            val img = latest[0]
            latest[0] = null
            val bmp = img?.let { runCatching { Shots.toBitmap(it) }.getOrNull() }
            img?.close()
            val uri = if (bmp != null) withContext(Dispatchers.IO) { runCatching { Storage.saveBitmap(this@CaptureService, p, bmp) }.onFailure { Crash.note(this@CaptureService, "save shot", it) }.getOrNull() } else null
            if (uri != null) {
                Rec.set(null) { it.copy(lastShot = uri) }
                Done.shot(this@CaptureService, uri, bmp)
            } else toast(getString(R.string.err_shot))
            bmp?.recycle()
            finishShot()
        }
    }

    private fun finishShot() {
        if (stopping) return
        stopping = true
        val mp = projection
        projection = null
        runCatching { vd?.release() }; vd = null
        runCatching { shotReader?.close() }; shotReader = null
        runCatching { mp?.unregisterCallback(projectionCallback) }
        runCatching { mp?.stop() }
        Rec.set(this) { RecState(lastSaved = it.lastSaved, lastShot = it.lastShot) }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------------- notification ----------------

    private fun open(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun act(action: String, req: Int): PendingIntent =
        PendingIntent.getService(this, req, Intent(this, CaptureService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun notification(title: String, text: String?): Notification =
        NotificationCompat.Builder(this, App.CH_REC)
            .setSmallIcon(R.drawable.ic_stat_rec)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open())
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_stop, getString(R.string.stop), act(ACTION_STOP, 1))
            .build()

    private fun islandBadge(paused: Boolean): android.graphics.Bitmap {
        val sz = 96
        val bmp = android.graphics.Bitmap.createBitmap(sz, sz, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        // Sleek obsidian circular badge matching HyperOS / ColorOS dark-glass island aesthetic.
        paint.color = 0xFF141519.toInt()
        c.drawCircle(sz / 2f, sz / 2f, sz / 2f - 2f, paint)
        paint.style = android.graphics.Paint.Style.STROKE
        paint.strokeWidth = 2.5f
        paint.color = 0x33FFFFFF
        c.drawCircle(sz / 2f, sz / 2f, sz / 2f - 3f, paint)
        paint.style = android.graphics.Paint.Style.FILL
        if (paused) {
            paint.color = 0xFFFFFFFF.toInt()
            val barW = 10f
            val barH = 32f
            val top = (sz - barH) / 2f
            c.drawRoundRect(sz / 2f - 14f, top, sz / 2f - 14f + barW, top + barH, 4f, 4f, paint)
            c.drawRoundRect(sz / 2f + 4f, top, sz / 2f + 4f + barW, top + barH, 4f, 4f, paint)
        } else {
            paint.color = 0x38FF5A52
            c.drawCircle(sz / 2f, sz / 2f, 24f, paint)
            paint.color = 0xFFFF5A52.toInt()
            c.drawCircle(sz / 2f, sz / 2f, 15f, paint)
        }
        return bmp
    }

    private fun recNotification(): Notification {
        val s = Rec.state.value
        val paused = s.phase == Phase.PAUSED
        val b = NotificationCompat.Builder(this, App.CH_REC)
            .setSmallIcon(if (paused) R.drawable.ic_pause else R.drawable.ic_dot)
            .setLargeIcon(islandBadge(paused))
            .setContentTitle(getString(if (paused) R.string.n_paused else R.string.n_recording))
            .setContentText(when {
                paused -> getString(R.string.n_paused_text, Rec.clock(s.elapsed()))
                s.hidden -> getString(R.string.app_hidden)
                s.micBusy -> getString(when (s.micWhy) { 2 -> R.string.mic_call; 3 -> R.string.mic_switched; else -> R.string.mic_busy_short })
                s.hot -> getString(R.string.hot_short)
                s.w > 0 -> "${s.w}×${s.h} · " + (if (s.fps >= 0) "${s.fps}/${s.fpsChosen} FPS" else "${s.fpsChosen} FPS") + " · ${s.codec}"
                else -> getString(R.string.n_recording_text)
            })
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open())
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setShowWhen(!paused) // on pause the time stands: it is in the text
            .setWhen(System.currentTimeMillis() - s.elapsed())
            .setUsesChronometer(!paused)
            .setColor(0xFFE53935.toInt())
        if (p.island) {
            // A Live Update: a chip by the clock, the island on Xiaomi, Fluid Cloud on OPPO, Now Bar on Samsung.
            b.setRequestPromotedOngoing(true)
            val chip = when {
                paused -> getString(R.string.chip_pause)
                p.islandShow == 1 -> "REC"
                p.islandShow == 2 && s.fps >= 0 -> "${s.fps} FPS"
                p.islandShow == 3 -> com.zenkai.recorder.ui.fmtSize(this, s.bytes).replace(" ", "")
                else -> null
            }
            if (chip != null) b.setShortCriticalText(chip.take(7))
        }
        if (engine !is RecorderEngine || Build.VERSION.SDK_INT >= 24) {
            if (paused) b.addAction(R.drawable.ic_play, getString(R.string.resume), act(ACTION_RESUME, 2))
            else b.addAction(R.drawable.ic_pause, getString(R.string.pause), act(ACTION_PAUSE, 3))
        }
        b.addAction(R.drawable.ic_shot, getString(R.string.screenshot), act(ACTION_SHOT, 4))
        b.addAction(R.drawable.ic_stop, getString(R.string.stop), act(ACTION_STOP, 1))
        return b.build()
    }

    private var savingShown = -1

    private fun savingNotification(part: Float): Notification {
        val pct = (part * 100).toInt().coerceIn(0, 100)
        savingShown = pct
        return NotificationCompat.Builder(this, App.CH_REC)
            .setSmallIcon(R.drawable.ic_stat_rec)
            .setContentTitle(getString(R.string.saving_title))
            .setContentText(getString(R.string.saving_pct, pct))
            .setProgress(100, pct, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun notify(n: Notification) {
        runCatching { getSystemService(NotificationManager::class.java).notify(NID, n) }
    }

    private fun toast(msg: String) = main.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }

    override fun onDestroy() {
        removeExtras()
        if (projection != null) {
            runCatching { vd?.release() }
            runCatching { comp?.release() }
            runCatching { engine?.release() }
            out?.let { o ->
                if (o.hasData()) o.abandonForRecovery()
                else { o.discard(); com.zenkai.recorder.media.RecoveryJournal.complete(this, o.uri.toString()) }
            }
            out = null
            runCatching { projection?.stop() }
            Rec.set(this) { RecState(lastSaved = it.lastSaved, lastShot = it.lastShot) }
        }
        super.onDestroy()
    }
}
