package com.zenkai.recorder.rec.engine

import android.media.MediaCodec
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES20
import android.os.SystemClock
import android.util.Log
import kotlin.random.Random

/**
 * Feeds the real encoder, at the real size and bitrate, with changing pictures as fast as it takes them,
 * and counts how many frames a second come out. This tells what "maximum" this phone really holds,
 * which the encoder's own list of abilities does not always tell honestly. No screen capture, no file.
 */
object EncoderTest {
    /** Frames a second from [out] frames in [span] seconds. A few frames are a slow encoder, 0 is one that gave nothing. */
    fun rate(out: Int, span: Double): Int = if (out > 1 && span > 0.05) ((out - 1) / span).toInt().coerceAtLeast(1) else 0

    data class Result(val ok: Boolean, val fps: Int, val encoder: String, val w: Int, val h: Int, val bitrate: Int, val error: String? = null)

    private const val TAG = "EncoderTest"
    private const val EGL_RECORDABLE_ANDROID = 0x3142

    fun run(pick: Pick, seconds: Double = 2.5): Result {
        var codec: MediaCodec? = null
        var surface: android.view.Surface? = null
        val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        var ctx = EGL14.EGL_NO_CONTEXT
        var surf = EGL14.EGL_NO_SURFACE
        try {
            codec = MediaCodec.createByCodecName(pick.codec)
            val f = Encoders.videoFormat(pick).apply {
                // As fast as it can: here the limit of the encoder is what is measured.
                setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    removeKey(MediaFormat.KEY_MAX_FPS_TO_ENCODER)
                    removeKey(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER)
                }
            }
            try {
                codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (e: Exception) {
                codec.reset()
                codec.configure(Encoders.plainFormat(pick), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            surface = codec.createInputSurface()
            codec.start()

            val v = IntArray(2)
            check(EGL14.eglInitialize(dpy, v, 0, v, 1))
            val cfgs = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            EGL14.eglChooseConfig(dpy, intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE,
            ), 0, cfgs, 0, 1, n, 0)
            check(n[0] > 0) { "no EGL config" }
            ctx = EGL14.eglCreateContext(dpy, cfgs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            surf = EGL14.eglCreateWindowSurface(dpy, cfgs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(dpy, surf, surf, ctx))

            val info = MediaCodec.BufferInfo()
            val rnd = Random(7)
            var out = 0
            var firstOut = 0L
            var lastOut = 0L
            var frame = 0L
            val step = 1_000_000_000L / pick.fps
            val began = SystemClock.elapsedRealtime()
            val limit = (seconds * 1000).toLong()
            fun drain() {
                while (true) {
                    val i = codec.dequeueOutputBuffer(info, 0)
                    if (i < 0) break
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val t = SystemClock.elapsedRealtimeNanos()
                        if (out == 0) firstOut = t
                        lastOut = t
                        out++
                    }
                    codec.releaseOutputBuffer(i, false)
                }
            }
            while (SystemClock.elapsedRealtime() - began < limit) {
                // Busy pictures: many coloured blocks moving each frame, like a game or fast scrolling.
                GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
                GLES20.glClearColor(rnd.nextFloat(), rnd.nextFloat(), rnd.nextFloat(), 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
                repeat(24) {
                    val bw = 16 + rnd.nextInt(pick.w / 3)
                    val bh = 16 + rnd.nextInt(pick.h / 3)
                    GLES20.glScissor(rnd.nextInt(pick.w), rnd.nextInt(pick.h), bw, bh)
                    GLES20.glClearColor(rnd.nextFloat(), rnd.nextFloat(), rnd.nextFloat(), 1f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                }
                EGLExt.eglPresentationTimeANDROID(dpy, surf, frame * step)
                EGL14.eglSwapBuffers(dpy, surf)
                frame++
                drain()
            }
            codec.signalEndOfInputStream()
            val end = SystemClock.elapsedRealtime() + 1500
            while (SystemClock.elapsedRealtime() < end) {
                val i = codec.dequeueOutputBuffer(info, 20_000)
                if (i >= 0) {
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (info.size > 0 && !eos && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val t = SystemClock.elapsedRealtimeNanos()
                        if (out == 0) firstOut = t
                        lastOut = t
                        out++
                    }
                    codec.releaseOutputBuffer(i, false)
                    if (eos) break
                }
            }
            val span = (lastOut - firstOut) / 1e9
            val fps = rate(out, span)
            Log.i(TAG, "${pick.codec} ${pick.w}x${pick.h} ${pick.bitrate / 1_000_000}M: fed $frame, got $out in ${"%.2f".format(span)} s = $fps fps")
            return Result(fps >= pick.fps * 0.95, fps, pick.codec, pick.w, pick.h, pick.bitrate)
        } catch (e: Throwable) {
            Log.w(TAG, "test failed", e)
            return Result(false, 0, pick.codec, pick.w, pick.h, pick.bitrate, e.message ?: e.javaClass.simpleName)
        } finally {
            runCatching {
                EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf)
                if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx)
                EGL14.eglReleaseThread()
            }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { surface?.release() }
        }
    }
}

/** Runs the encoder test for the settings as they are, once per phone, encoder and size (or when asked). */
object DeviceTest {
    @Volatile var running = false
        private set

    suspend fun run(ctx: android.content.Context, force: Boolean): EncoderTest.Result? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val app = com.zenkai.recorder.App.app
        if (running || com.zenkai.recorder.rec.Rec.state.value.busy) return@withContext null
        // The screen first: its real rate decides what is asked of the encoder. Only this app's window can be measured.
        if (com.zenkai.recorder.App.visible) {
            val seen = ScreenTest.hz()
            val told = Rates.ceiling(Quality.rates(ctx), 0)
            app.settings.update { it.copy(hzSeen = if (seen >= told + 2) seen else 0) }
        }
        val p = app.settings.now()
        val screen = com.zenkai.recorder.ui.screenSize(ctx)
        val plan = Quality.plan(ctx, p, screen.w, screen.h, com.zenkai.recorder.rec.Watermark.wanted(ctx, p))
        val target = if (p.fps > 0) p.fps else plan.screenHz
        val bitrate = if (p.bitrate > 0) p.bitrate * 1000 else p.bitrate
        val pick = Encoders.pick(plan.mime, plan.outW, plan.outH, target, bitrate, p.bitrateMode, p.keySec, plan.screenHz) ?: return@withContext null
        val sig = Quality.sig(pick.codec, plan.outW, plan.outH, plan.screenHz)
        if (!force && p.testSig == sig) return@withContext null
        running = true
        try {
            val r = EncoderTest.run(pick)
            if (com.zenkai.recorder.rec.Rec.state.value.busy) return@withContext r
            // A failed test changes nothing; a measured rate is kept for this phone and these settings.
            if (r.error == null && r.fps > 0) app.settings.update { it.copy(testSig = sig, testFps = r.fps) }
            r
        } finally { running = false }
    }
}
