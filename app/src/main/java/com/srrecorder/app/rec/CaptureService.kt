package com.srrecorder.app.rec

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
import com.srrecorder.app.App
import com.srrecorder.app.App.Companion.prefs
import com.srrecorder.app.R
import com.srrecorder.app.core.Crash
import com.srrecorder.app.core.Prefs
import com.srrecorder.app.media.Shots
import com.srrecorder.app.media.Storage
import com.srrecorder.app.overlay.Bubble
import com.srrecorder.app.overlay.Countdown
import com.srrecorder.app.overlay.DrawLayer
import com.srrecorder.app.overlay.FaceCam
import com.srrecorder.app.overlay.Overlay
import com.srrecorder.app.rec.engine.AudioCapture
import com.srrecorder.app.rec.engine.CodecEngine
import com.srrecorder.app.rec.engine.Compositor
import com.srrecorder.app.rec.engine.Encoders
import com.srrecorder.app.rec.engine.Quality
import com.srrecorder.app.rec.engine.Engine
import com.srrecorder.app.rec.engine.Geometry
import com.srrecorder.app.rec.engine.RecorderEngine
import com.srrecorder.app.ui.MainActivity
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
        const val ACTION_START = "com.srrecorder.app.START"
        const val ACTION_PAUSE = "com.srrecorder.app.PAUSE"
        const val ACTION_RESUME = "com.srrecorder.app.RESUME"
        const val ACTION_STOP = "com.srrecorder.app.STOP"
        const val ACTION_SHOT = "com.srrecorder.app.SHOT"
        const val ACTION_DRAW = "com.srrecorder.app.DRAW"
        const val ACTION_CAM = "com.srrecorder.app.CAM"
        const val ACTION_MARK = "com.srrecorder.app.MARK"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_MODE = "mode"
        const val MODE_RECORD = 0
        const val MODE_SHOT = 1
        const val NID = 7
        const val NID_DONE = 8

        fun send(ctx: Context, action: String) {
            runCatching { ctx.startService(Intent(ctx, CaptureService::class.java).setAction(action)) }
                .onFailure { Log.w(TAG, "send $action", it) }
        }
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
    private var stopAsked = false

    // What the session report and the moment marks need.
    private val marks = ArrayList<Long>()
    /** Recording time when the current file began (a new file starts at the size limit). */
    private var partStart = 0L
    private var fpsSum = 0L
    private var fpsN = 0
    private var fpsLow = Int.MAX_VALUE
    private var heatMax = 0
    private var lowered = false
    private var endWhy = "user"
    private var encName = ""
    private var startWall = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // The system ended the capture (another app took it, the screen locked on Android 15+): the file is kept.
            main.post { if (mode == MODE_RECORD) stopRecording("system") else finishShot() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> if (mode == MODE_RECORD) stopRecording() else finishShot()
            ACTION_SHOT -> shotDuringRecording()
            ACTION_DRAW -> toggleDraw()
            ACTION_CAM -> toggleCam()
            ACTION_MARK -> mark()
            else -> if (projection == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    // ---------------- start ----------------

    private fun start(intent: Intent) {
        if (projection != null || Rec.state.value.phase == Phase.STOPPING) return
        stopping = false
        stopAsked = false
        marks.clear(); partStart = 0; fpsSum = 0; fpsN = 0; fpsLow = Int.MAX_VALUE; heatMax = 0; lowered = false; endWhy = "user"; encName = ""
        startWall = System.currentTimeMillis()
        p = prefs.now()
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
            if (granted(Manifest.permission.CAMERA)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }
        return runCatching { ServiceCompat.startForeground(this, NID, n, types) }.recoverCatching {
            Log.w(TAG, "startForeground with $types", it)
            ServiceCompat.startForeground(this, NID, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
        }.onFailure { Crash.note(this, "startForeground", it) }.isSuccess
    }

    @Suppress("DEPRECATION")
    private fun screen(): Triple<Int, Int, Int> {
        val d = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val size = Point()
        d.getRealSize(size)
        val m = DisplayMetrics()
        d.getRealMetrics(m)
        return Triple(size.x, size.y, m.densityDpi)
    }

    private fun record() {
        startJob = lifecycleScope.launch {
            if (p.countdown > 0) {
                Rec.set(this@CaptureService) { it.copy(phase = Phase.COUNTDOWN, countdown = p.countdown) }
                if (Overlay.can(this@CaptureService)) countdown = Countdown(Overlay.context(this@CaptureService)).also { it.show() }
                for (i in p.countdown downTo 1) {
                    Rec.set(null) { it.copy(countdown = i) }
                    countdown?.number(i)
                    notify(notification(getString(R.string.n_countdown, i), null))
                    delay(1000)
                }
                countdown?.hide(); countdown = null
                delay(120) // let the number leave the screen before the first frame
            }
            Rec.set(this@CaptureService) { it.copy(phase = Phase.STARTING, countdown = 0) }
            try {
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

    private suspend fun begin() {
        val (sw, sh, dpi) = screen()
        val wm = Watermark.wanted(this, p)
        val plan = withContext(Dispatchers.IO) { Quality.plan(this@CaptureService, p, sw, sh, wm) }
        val encName = withContext(Dispatchers.IO) { runCatching { Encoders.caps(plan.mime, plan.outW, plan.outH)?.name }.getOrNull() }
        val wantFps = Quality.fps(p, plan.screenHz, plan, encName)
        val bitrate = if (p.bitrate > 0) p.bitrate * 1000 else p.bitrate
        val pick = withContext(Dispatchers.IO) { Encoders.pick(plan.mime, plan.outW, plan.outH, wantFps, bitrate, p.bitrateMode, p.keySec, plan.screenHz) }
            ?: throw IllegalStateException(getString(R.string.err_codec))
        // The encoder may have made the video a little smaller: the screen picture follows it.
        val k = minOf(1.0, pick.w.toDouble() / plan.outW)
        if (plan.compose) { vdW = Geometry.even((plan.srcW * k).toInt()); vdH = Geometry.even((plan.srcH * k).toInt()) } else { vdW = pick.w; vdH = pick.h }
        val density = Geometry.density(dpi, minOf(sw, sh), minOf(vdW, vdH))
        // MediaRecorder cannot take the phone's own sound: the advanced engine is used for it.
        val useRecorder = p.engine == 1 && !p.needsInner
        var o = withContext(Dispatchers.IO) { Storage.newVideo(this@CaptureService, p) }
        out = o
        var e: Engine = if (useRecorder) RecorderEngine(this, o, pick, p) else CodecEngine(this, o, pick, p, projection)
        setup(e)
        try {
            withContext(Dispatchers.IO) { e.prepare() }
        } catch (first: Exception) {
            Log.w(TAG, "engine prepare failed, trying the other one", first)
            Crash.note(this, "engine prepare", first)
            e.release()
            o.discard()
            o = withContext(Dispatchers.IO) { Storage.newVideo(this@CaptureService, p) }
            out = o
            e = if (useRecorder) CodecEngine(this, o, pick, p, projection) else RecorderEngine(this, o, pick, p)
            setup(e)
            withContext(Dispatchers.IO) { e.prepare() }
        }
        engine = e
        this.encName = pick.codec
        e.onError = { err -> main.post { Crash.note(this, "engine", err); toast(getString(R.string.err_engine)); stopRecording("error") } }
        val note = (e as? CodecEngine)?.audioNote ?: if (p.hasAudio && !e.hasAudio) AudioCapture.NOTE_NO_PERMISSION else 0
        var target = e.surface
        if (plan.compose) {
            // Drawn again with OpenGL: another shape, or the watermark only the video gets.
            val c = runCatching {
                Compositor(e.surface, pick.w, pick.h, vdW, vdH, plan.crop, Watermark.marks(this, p, pick.w, pick.h)).also { it.start() }
            }.onFailure { Log.w(TAG, "compositor", it); Crash.note(this, "compositor", it) }.getOrNull()
            if (c != null) { comp = c; target = c.input } else { vdW = pick.w; vdH = pick.h }
        }
        recSurface = target
        vd = projection!!.createVirtualDisplay("SR Recorder", vdW, vdH, density, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, target, null, main)
        e.start()
        val sound = if (e.hasAudio) p.audio else 0
        Rec.set(this) {
            it.copy(phase = Phase.RECORDING, startedAt = SystemClock.elapsedRealtime(), pausedAt = 0, pausedTotal = 0, countdown = 0, audioNote = note,
                w = pick.w, h = pick.h, fpsChosen = pick.fps, fps = -1, codec = com.srrecorder.app.ui.codecName(pick.mime),
                sound = sound, engineName = if (e is CodecEngine) 0 else 1, micBusy = false, hot = false, parts = 0, bytes = 0)
        }
        if (p.fps > 0 && pick.fps < p.fps) toast(getString(R.string.fps_cut, p.fps, pick.fps))
        if (note != 0) toast(getString(when (note) {
            AudioCapture.NOTE_NO_INNER -> R.string.note_no_inner
            AudioCapture.NOTE_NO_MIC -> R.string.note_no_mic
            else -> R.string.note_no_audio_perm
        }))
        notify(recNotification())
        extras()
    }

    /** The bubble, the camera, the sensors and the time limit. */
    private fun extras() {
        if (Overlay.can(this)) {
            val oc = Overlay.context(this)
            if (p.bubble) bubble = Bubble.recording(oc, p, this).also { it.show() }
            if (p.cam) toggleCam()
        }
        if (p.screenOff != 0) {
            screenReceiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) { if (p.screenOff == 1) pause() else stopRecording("screen") }
            }.also { registerReceiver(it, IntentFilter(Intent.ACTION_SCREEN_OFF)) }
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
        var lastFrames = 0L
        var lastNote = ""
        var warnedHot = false
        var warnedQuiet = false
        var warnedMic = false
        val am = getSystemService(android.media.AudioManager::class.java)
        val pm = getSystemService(android.os.PowerManager::class.java)
        while (true) {
            delay(1000)
            val s = Rec.state.value
            if (!s.recording) continue
            val e = engine ?: break
            if (p.maxMinutes > 0 && s.elapsed() >= p.maxMinutes * 60_000L) { stopRecording("limit"); break }
            var fps = -1
            if (e is CodecEngine) {
                val f = e.frames
                fps = if (s.phase == Phase.PAUSED) 0 else (f - lastFrames).toInt()
                lastFrames = f
                // For the report: real frames a second, after the first two seconds and not while paused.
                if (s.phase == Phase.RECORDING && s.elapsed() > 2000) { fpsSum += fps; fpsN++; if (fps in 1 until fpsLow) fpsLow = fps }
                if (p.sizeLimitMb > 0 && e.fileBytes > p.sizeLimitMb * 1_000_000L) rotate(e)
            }
            val free = Storage.free().let { if (it <= 0) Long.MAX_VALUE else it }
            // Keep room for the end of the file: at 160 Mbit/s that is 20 MB a second.
            val perSec = ((e as? CodecEngine)?.bitrate ?: 16_000_000) / 8L
            if (free < maxOf(300L * 1024 * 1024, perSec * 30)) { toast(getString(R.string.low_space)); stopRecording("space"); break }
            val heat = if (Build.VERSION.SDK_INT >= 29) runCatching { pm.currentThermalStatus }.getOrDefault(0) else 0
            heatMax = maxOf(heatMax, heat)
            val hot = heat >= android.os.PowerManager.THERMAL_STATUS_SEVERE
            if (hot && !warnedHot) {
                warnedHot = true
                // The quality is never lowered in secret: only when the person turned it on, and it is said.
                if (p.heatSave && e is CodecEngine && e.bitrate > 20_000_000) {
                    e.setBitrate((e.bitrate * 0.6).toInt())
                    lowered = true
                    toast(getString(R.string.hot_lowered, e.bitrate / 1_000_000))
                } else toast(getString(if (p.heatSave) R.string.hot else R.string.hot_can_lower))
            }
            // Past this the phone itself starts cutting: the file is closed while it still can be.
            if (heat >= android.os.PowerManager.THERMAL_STATUS_CRITICAL) { toast(getString(R.string.hot_stop)); stopRecording("heat"); break }
            // The phone's own sound has been silent for long: an app may forbid recording it. Said once.
            val quiet = (e as? CodecEngine)?.innerSilentMs ?: -1L
            if (quiet > 20_000 && !warnedQuiet) { warnedQuiet = true; toast(getString(R.string.inner_silent)) }
            var micBusy = false
            if (Build.VERSION.SDK_INT >= 29 && p.needsMic && e.hasAudio) {
                val session = (e as? CodecEngine)?.micSession ?: 0
                micBusy = runCatching { am.activeRecordingConfigurations.any { c -> c.isClientSilenced && (session == 0 || c.clientAudioSessionId == session) } }.getOrDefault(false)
                if (micBusy && !warnedMic) { warnedMic = true; toast(getString(R.string.mic_busy)) }
            }
            Rec.set(null) { it.copy(fps = fps, hot = hot, micBusy = micBusy, bytes = (e as? CodecEngine)?.fileBytes ?: it.bytes) }
            val note = "$fps|$hot|$micBusy|${s.phase}"
            if (note != lastNote && (fps < 0 || System.currentTimeMillis() / 1000 % 2 == 0L || hot || micBusy || p.islandShow >= 2)) { lastNote = note; notify(recNotification()) }
        }
    }

    /** The current file reached the size limit: the next one takes over without a pause. */
    private fun rotate(e: CodecEngine) {
        val old = out ?: return
        val next = runCatching { Storage.newVideo(this, p) }.getOrNull() ?: return
        out = next
        // The marks so far belong to the file that ends here.
        val now = Rec.state.value.elapsed()
        val done = marks.map { it - partStart }.filter { it >= 0 }
        marks.clear(); partStart = now
        if (done.isNotEmpty()) com.srrecorder.app.core.Marks.put(this, old.name, done)
        e.rotate(next) { ok -> partDone(old, ok) }
    }

    private fun partDone(o: Storage.Out, ok: Boolean) {
        val good = ok && o.playable()
        val uri = if (good) runCatching { Storage.classic(this, p, o).commit() }.getOrNull() else { o.discard(); null }
        if (uri != null) main.post {
            Rec.set(null) { it.copy(parts = it.parts + 1, lastSaved = uri) }
            toast(getString(R.string.part_saved, Rec.state.value.parts))
        }
    }

    private fun setup(e: Engine) {
        if (e is RecorderEngine && p.sizeLimitMb > 0) {
            e.limit = p.sizeLimitMb * 1_000_000L
            e.nextFile = { runCatching { Storage.newVideo(this, p) }.getOrNull() }
            e.fileDone = { o, ok -> Thread { partDone(o, ok) }.start() }
        }
    }

    // ---------------- control ----------------

    private fun pause() {
        val s = Rec.state.value
        if (s.phase != Phase.RECORDING) return
        engine?.pause()
        Rec.set(this) { it.copy(phase = Phase.PAUSED, pausedAt = SystemClock.elapsedRealtime()) }
        notify(recNotification())
    }

    private fun resume() {
        val s = Rec.state.value
        if (s.phase != Phase.PAUSED) return
        engine?.resume()
        Rec.set(this) { it.copy(phase = Phase.RECORDING, pausedTotal = it.pausedTotal + (SystemClock.elapsedRealtime() - it.pausedAt), pausedAt = 0) }
        notify(recNotification())
    }

    private fun toggleDraw() {
        if (!Rec.state.value.recording) return
        if (!Overlay.can(this)) { toast(getString(R.string.need_overlay)); return }
        val d = draw
        if (d != null) { d.hide(); draw = null; Rec.set(null) { it.copy(drawOn = false) }; return }
        draw = DrawLayer(Overlay.context(this), p, onClose = { draw?.hide(); draw = null; Rec.set(null) { it.copy(drawOn = false) } }).also { it.show() }
        Rec.set(null) { it.copy(drawOn = true) }
        bubble?.raise()
    }

    private fun toggleCam() {
        if (!Rec.state.value.recording) return
        if (!Overlay.can(this)) { toast(getString(R.string.need_overlay)); return }
        val c = cam
        if (c != null) { c.hide(); cam = null; Rec.set(null) { it.copy(camOn = false) }; return }
        if (!granted(Manifest.permission.CAMERA)) { toast(getString(R.string.need_camera)); return }
        cam = FaceCam(Overlay.context(this), this, p, onFail = { msg ->
            toast(msg); cam?.hide(); cam = null; Rec.set(null) { it.copy(camOn = false) }
        }).also { it.show() }
        Rec.set(null) { it.copy(camOn = true) }
        bubble?.raise()
    }

    private fun shotDuringRecording() {
        val v = vd ?: return
        val e = engine ?: return
        if (shooting || !Rec.state.value.recording || mode != MODE_RECORD) return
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
        if (marks.lastOrNull()?.let { t - it < 1500 } == true) return
        marks += t
        Rec.set(null) { it.copy(marks = it.marks + 1) }
        if (say) toast(getString(R.string.mark_done, Rec.clock(t - partStart)))
    }

    // ---------------- stop ----------------

    private fun stopRecording(why: String = "user") {
        if (stopping) return
        if (endWhy == "user") endWhy = why
        // The engine is being opened: stopping now would race it, so the stop waits until it is up.
        if (Rec.state.value.phase == Phase.STARTING && startJob?.isActive == true) { stopAsked = true; return }
        stopping = true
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
                runCatching { v?.release() }
                runCatching { c?.release() }
                // The encoder is closed on its own thread: a media service that hangs must not keep the session forever.
                val done = CompletableDeferred<Boolean>()
                Thread({
                    done.complete(runCatching { e?.stop() ?: false }.onFailure { Crash.note(this@CaptureService, "engine stop", it) }.getOrDefault(false))
                }, "rec-stop").start()
                val ok = withTimeoutOrNull(25_000) { done.await() } ?: false.also { Log.w(TAG, "the encoder did not stop in time") }
                runCatching { mp?.unregisterCallback(projectionCallback) }
                runCatching { mp?.stop() }
                if (o != null) {
                    val good = ok && o.playable()
                    if (ok && !good) Log.w(TAG, "the file does not open as a video: dropped")
                    if (good) {
                        // The crash-safe journal becomes an ordinary MP4 that every app opens and seeks in.
                        val shown = java.util.concurrent.atomic.AtomicInteger(-1)
                        // The copy never waits for the notification: it only posts a new percent.
                        val f = Storage.classic(this@CaptureService, p, o) { part ->
                            val pct = (part * 100).toInt()
                            if (shown.getAndSet(pct) != pct) main.post { notify(savingNotification(part)) }
                        }
                        saved = runCatching { f.commit() }.getOrNull()
                    } else o.discard()
                }
            }
            val error = when {
                saved != null -> null
                e == null -> Rec.state.value.error
                else -> getString(R.string.err_empty)
            }
            val fileName = if (saved != null) o?.name.orEmpty() else ""
            if (fileName.isNotEmpty()) com.srrecorder.app.core.Marks.put(this@CaptureService, fileName, marks.map { it - partStart }.filter { it >= 0 })
            report(st, e, fileName, elapsed, error)
            Rec.set(this@CaptureService) { RecState(lastSaved = saved ?: it.lastSaved, lastShot = it.lastShot, error = error) }
            saved?.let { Done.video(this@CaptureService, it, elapsed) }
            if (saved == null && error != null && e != null) toast(error)
            ServiceCompat.stopForeground(this@CaptureService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** The session's short report for «Диагностика»: kept on the phone only. */
    private fun report(st: RecState, e: Engine?, file: String, ms: Long, error: String?) {
        runCatching {
            com.srrecorder.app.core.Sessions.add(this, com.srrecorder.app.core.Session(
                at = startWall, file = file, w = st.w, h = st.h, fpsWanted = st.fpsChosen,
                fpsAvg = if (fpsN > 0) fpsSum.toFloat() / fpsN else -1f, fpsLow = if (fpsLow == Int.MAX_VALUE) -1 else fpsLow,
                codec = st.codec, encoder = encName, bitrate = (e as? CodecEngine)?.bitrate ?: 0, ms = ms, bytes = st.bytes,
                sound = st.sound, tracks = (e as? CodecEngine)?.audioTracks ?: if (st.sound != 0) 1 else 0, engine = st.engineName,
                end = if (error != null && endWhy == "user") "error" else endWhy, error = error.orEmpty(), heatMax = heatMax, lowered = lowered,
                marks = marks.size, parts = st.parts,
            ))
        }
    }

    private fun removeExtras() {
        countdown?.hide(); countdown = null
        bubble?.hide(); bubble = null
        draw?.hide(); draw = null
        cam?.hide(); cam = null
        screenReceiver?.let { runCatching { unregisterReceiver(it) } }; screenReceiver = null
        shake?.let { getSystemService(SensorManager::class.java).unregisterListener(it) }; shake = null
    }

    private fun fail(msg: String) {
        Log.w(TAG, "fail: $msg")
        val mp = projection
        projection = null
        runCatching { vd?.release() }; vd = null
        runCatching { comp?.release() }; comp = null; recSurface = null
        runCatching { engine?.release() }; engine = null
        out?.discard(); out = null
        removeExtras()
        runCatching { mp?.unregisterCallback(projectionCallback) }
        runCatching { mp?.stop() }
        if (mode == MODE_RECORD) { endWhy = "error"; report(Rec.state.value, null, "", 0, msg) }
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
        vd = runCatching { projection!!.createVirtualDisplay("SR Recorder shot", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, main) }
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

    private fun recNotification(): Notification {
        val s = Rec.state.value
        val paused = s.phase == Phase.PAUSED
        val b = NotificationCompat.Builder(this, App.CH_REC)
            .setSmallIcon(R.drawable.ic_stat_rec)
            .setContentTitle(getString(if (paused) R.string.n_paused else R.string.n_recording))
            .setContentText(when {
                paused -> getString(R.string.n_paused_text, Rec.clock(s.elapsed()))
                s.micBusy -> getString(R.string.mic_busy_short)
                s.hot -> getString(R.string.hot_short)
                s.w > 0 -> "${s.w}×${s.h} · " + (if (s.fps >= 0) getString(R.string.fps_real, s.fps, s.fpsChosen) else "${s.fpsChosen} FPS") + " · ${s.codec}"
                else -> getString(R.string.n_recording_text)
            })
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open())
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis() - s.elapsed())
            .setUsesChronometer(!paused)
            .setColor(0xFFFF3B30.toInt())
        if (p.island) {
            // A Live Update: a chip by the clock, the island on Xiaomi, Fluid Cloud on OPPO, Now Bar on Samsung.
            b.setRequestPromotedOngoing(true)
            val chip = when {
                paused -> getString(R.string.chip_pause)
                p.islandShow == 1 -> "REC"
                p.islandShow == 2 && s.fps >= 0 -> "${s.fps} FPS"
                p.islandShow == 3 -> com.srrecorder.app.ui.fmtSize(this, s.bytes).replace(" ", "")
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
            out?.discard()
            runCatching { projection?.stop() }
            Rec.set(this) { RecState(lastSaved = it.lastSaved, lastShot = it.lastShot) }
        }
        super.onDestroy()
    }
}
