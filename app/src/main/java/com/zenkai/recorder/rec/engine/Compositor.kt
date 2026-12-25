package com.zenkai.recorder.rec.engine

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Draws the screen picture into the encoder's surface with OpenGL: cut or fitted to another shape,
 * with the watermark drawn on top. Only the video gets the watermark; the screen stays clean.
 * It also keeps time: on the strict grid it gives every slot a picture, otherwise it drops frames above the chosen rate.
 */
class Compositor(
    private val target: Surface,
    private val outW: Int, private val outH: Int,
    val srcW: Int, val srcH: Int,
    private val crop: Boolean,
    private val marks: List<Mark>,
    private val pace: CodecEngine.Pacing? = null,
) {
    /** A picture drawn over the video at [x],[y] (pixels from the top left of the video). */
    class Mark(val bitmap: Bitmap, val x: Int, val y: Int, val alpha: Float)

    private val thread = HandlerThread("sr-gl").apply { start() }
    private val handler = Handler(thread.looper)
    private var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surf: EGLSurface = EGL14.EGL_NO_SURFACE
    private var oesProg = 0
    private var texProg = 0
    private var oesTex = 0
    private var markTex = IntArray(0)
    private lateinit var st: SurfaceTexture
    /** The surface the virtual display draws into. */
    lateinit var input: Surface
        private set
    private val m = FloatArray(16)
    private val pos: FloatBuffer = buf(8)
    private val tex: FloatBuffer = buf(8)
    @Volatile private var released = false
    @Volatile var frames = 0L
        private set

    fun start() {
        val ready = CountDownLatch(1)
        var err: Throwable? = null
        handler.post {
            try { setup() } catch (t: Throwable) { err = t } finally { ready.countDown() }
        }
        if (!ready.await(5, TimeUnit.SECONDS)) throw IllegalStateException("OpenGL did not start")
        err?.let { release(); throw it }
    }

    private fun setup() {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        check(EGL14.eglInitialize(dpy, v, 0, v, 1)) { "eglInitialize" }
        val attrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val cfgs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        check(EGL14.eglChooseConfig(dpy, attrs, 0, cfgs, 0, 1, n, 0) && n[0] > 0) { "eglChooseConfig" }
        val cfg = cfgs[0]!!
        ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(ctx != EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
        surf = EGL14.eglCreateWindowSurface(dpy, cfg, target, intArrayOf(EGL14.EGL_NONE), 0)
        check(surf != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface" }
        check(EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) { "eglMakeCurrent" }

        oesProg = program(VS_OES, FS_OES)
        texProg = program(VS_TEX, FS_TEX)
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        oesTex = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        params(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        markTex = IntArray(marks.size)
        if (marks.isNotEmpty()) {
            GLES20.glGenTextures(marks.size, markTex, 0)
            marks.forEachIndexed { i, mk ->
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, markTex[i])
                params(GLES20.GL_TEXTURE_2D)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, mk.bitmap, 0)
            }
        }
        st = SurfaceTexture(oesTex)
        st.setDefaultBufferSize(srcW, srcH)
        st.setOnFrameAvailableListener({ arrived() }, handler)
        input = Surface(st)
        if (pace?.strict == true) handler.postDelayed(tick, step)
        Log.i(TAG, "compose ${srcW}x$srcH -> ${outW}x$outH crop=$crop marks=${marks.size}")
    }

    // ---------- time ----------

    private val pacer = pace?.takeIf { it.strict }?.let { Pacer(it.fps) }
    private val grid = pace?.takeIf { !it.strict }?.let { TimeGrid(it.fps) }
    private val step = (1000L / (pace?.fps ?: 60)).coerceAtLeast(4)
    /** How long after being shown a frame reaches us (µs), and what a phone with another clock is off by. */
    private var late = 8000.0
    private var shift = Long.MIN_VALUE
    private var waiting = false

    /** Slots the strict grid had to leave empty: the encoder is too slow for this rate. */
    val missed get() = pacer?.missed ?: 0L

    private fun nowUs() = System.nanoTime() / 1000

    /** Takes the newest screen picture; gives the time it was shown (µs of the system clock). */
    private fun pull(): Long {
        st.updateTexImage()
        st.getTransformMatrix(m)
        val ts = st.timestamp / 1000
        val now = nowUs()
        if (shift == Long.MIN_VALUE) shift = if (kotlin.math.abs(ts - now) > 5_000_000L) now - ts else 0L
        return (ts + shift).coerceAtMost(now)
    }

    private fun repeat(slot: Long) { val t = pacer!!.time(slot); paint(pace!!.stamp(t)); pace.count(t, false) }

    private fun arrived() {
        if (released) return
        try {
            if (pacer != null && pace != null) {
                val about = pace.recorded(nowUs() - late.toLong())
                if (about >= 0) pacer.before(about, ::repeat)
                val shown = pull()
                late += (nowUs() - shown - late) * 0.1
                val t = pace.recorded(shown)
                // In a pause the picture is kept for the moment the recording goes on.
                if (t >= 0) pacer.frame(t, ::repeat) { s -> val at = pacer!!.time(s); paint(pace.stamp(at)); pace.count(at, true) }
                return
            }
            val shown = pull()
            val t = pace?.recorded(shown) ?: -1
            if (grid != null && t >= 0 && !grid.admit(t)) {
                // One frame too many for this slot. If the screen now stands still, it is still the one to show.
                if (!waiting) { waiting = true; handler.postDelayed(last, step) }
                return
            }
            waiting = false
            handler.removeCallbacks(last)
            paint((shown - shift) * 1000)
        } catch (e: Exception) {
            Log.w(TAG, "frame", e)
        }
    }

    private val last = Runnable {
        if (released || !waiting) return@Runnable
        waiting = false
        val now = nowUs()
        val t = pace?.recorded(now) ?: -1
        if (t >= 0) grid?.admit(t)
        runCatching { paint((now - shift) * 1000) }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (released) return
            val t = pace!!.recorded(nowUs())
            if (t >= 0) runCatching { pacer!!.tick(t, ::repeat) }.onFailure { Log.w(TAG, "tick", it) }
            handler.postDelayed(this, step)
        }
    }

    /** Fills the grid up to this moment; called before the encoder is told that the picture ends. */
    fun finish() {
        if (pacer == null || released) return
        val done = CountDownLatch(1)
        handler.post {
            val t = pace!!.recorded(nowUs())
            if (t >= 0) runCatching { pacer!!.finish(t, ::repeat) }
            released = true
            done.countDown()
        }
        done.await(1, TimeUnit.SECONDS)
    }

    // ---------- picture ----------

    private var lastNs = 0L

    private fun paint(at: Long) {
        val ns = maxOf(at, lastNs + 1)
        lastNs = ns
        try {
            GLES20.glViewport(0, 0, outW, outH)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            val As = srcW.toFloat() / srcH
            val Ao = outW.toFloat() / outH
            var u0 = 0f; var u1 = 1f; var v0 = 0f; var v1 = 1f
            var x0 = -1f; var x1 = 1f; var y0 = -1f; var y1 = 1f
            if (crop) {
                if (As > Ao) { val f = Ao / As; u0 = (1 - f) / 2; u1 = u0 + f } else { val f = As / Ao; v0 = (1 - f) / 2; v1 = v0 + f }
            } else {
                if (As > Ao) { val h = Ao / As; y0 = -h; y1 = h } else { val w = As / Ao; x0 = -w; x1 = w }
            }
            GLES20.glUseProgram(oesProg)
            quad(oesProg, x0, y0, x1, y1, floatArrayOf(u0, v0, u1, v0, u0, v1, u1, v1))
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(oesProg, "uTex"), 1, false, m, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            if (marks.isNotEmpty()) {
                GLES20.glEnable(GLES20.GL_BLEND)
                // Android bitmaps carry premultiplied alpha.
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glUseProgram(texProg)
                marks.forEachIndexed { i, mk ->
                    val l = mk.x.toFloat() / outW * 2 - 1
                    val r = (mk.x + mk.bitmap.width).toFloat() / outW * 2 - 1
                    val top = 1 - mk.y.toFloat() / outH * 2
                    val bottom = 1 - (mk.y + mk.bitmap.height).toFloat() / outH * 2
                    quad(texProg, l, bottom, r, top, floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f))
                    GLES20.glUniform1f(GLES20.glGetUniformLocation(texProg, "uAlpha"), mk.alpha.coerceIn(0f, 1f))
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, markTex[i])
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                }
                GLES20.glDisable(GLES20.GL_BLEND)
            }
            face()
            EGLExt.eglPresentationTimeANDROID(dpy, surf, ns)
            EGL14.eglSwapBuffers(dpy, surf)
            frames++
        } catch (e: Exception) {
            Log.w(TAG, "paint", e)
        }
    }

    // ---------- the camera, when its window does not get into the video ----------

    /** Where the camera's window stands: its left and top as parts of the screen, its side as a part of the short side. */
    class Place(val x: Float, val y: Float, val side: Float, val alpha: Float, val shape: Int, val mirror: Boolean)

    private var camProg = 0
    private var camTex = 0
    private var camW = 0
    private var camH = 0
    private var camPixels: ByteBuffer? = null
    @Volatile private var camPlace: Place? = null
    @Volatile private var camBusy = false

    /** A picture of the camera, upright, RGBA; [stride] is the length of a row in bytes. */
    fun camera(pixels: ByteBuffer, w: Int, h: Int, stride: Int, place: Place) {
        if (released || camBusy) return
        val need = w * h * 4
        val b = camPixels?.takeIf { it.capacity() == need } ?: ByteBuffer.allocateDirect(need).also { camPixels = it }
        b.clear()
        if (stride == w * 4) { pixels.position(0); pixels.limit(minOf(need, pixels.capacity())); b.put(pixels) }
        else for (y in 0 until h) { pixels.limit(y * stride + w * 4); pixels.position(y * stride); b.put(pixels) }
        b.clear()
        camBusy = true
        handler.post {
            camBusy = false
            if (released) return@post
            runCatching {
                if (camTex == 0) { val t = IntArray(1); GLES20.glGenTextures(1, t, 0); camTex = t[0]; camProg = program(VS_TEX, FS_CAM) }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, camTex)
                if (w != camW || h != camH) {
                    camW = w; camH = h
                    params(GLES20.GL_TEXTURE_2D)
                    GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, b)
                } else GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, b)
                camPlace = place
                // The face moves while the screen stands still.
                if (pacer == null) { val now = nowUs(); val t = pace?.recorded(now) ?: -1; if (t >= 0 && grid?.admit(t) != false) paint((now - (if (shift == Long.MIN_VALUE) 0 else shift)) * 1000) }
            }.onFailure { Log.w(TAG, "camera", it) }
        }
    }

    fun noCamera() { camPlace = null }

    private fun face() {
        val c = camPlace ?: return
        if (camTex == 0) return
        val side = c.side * minOf(outW, outH)
        val x = c.x * (outW - side)
        val y = c.y * (outH - side)
        // The middle square of the camera's picture.
        val a = camW.toFloat() / camH
        var u0 = 0f; var u1 = 1f; var v0 = 0f; var v1 = 1f
        if (a > 1) { u0 = (1 - 1 / a) / 2; u1 = 1 - u0 } else { v0 = (1 - a) / 2; v1 = 1 - v0 }
        if (c.mirror) { val t = u0; u0 = u1; u1 = t }
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glUseProgram(camProg)
        quad(camProg, x / outW * 2 - 1, 1 - (y + side) / outH * 2, (x + side) / outW * 2 - 1, 1 - y / outH * 2, floatArrayOf(u0, v1, u1, v1, u0, v0, u1, v0))
        GLES20.glUniform1f(GLES20.glGetUniformLocation(camProg, "uAlpha"), c.alpha)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(camProg, "uRound"), when (c.shape) { 0 -> 1f; 1 -> 0.36f; else -> 0f })
        GLES20.glUniform4f(GLES20.glGetUniformLocation(camProg, "uBox"), (u0 + u1) / 2, (v0 + v1) / 2, kotlin.math.abs(u1 - u0) / 2, kotlin.math.abs(v1 - v0) / 2)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, camTex)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    /** Corners in this order: bottom left, bottom right, top left, top right. */
    private fun quad(prog: Int, x0: Float, y0: Float, x1: Float, y1: Float, t: FloatArray) {
        pos.clear(); pos.put(floatArrayOf(x0, y0, x1, y0, x0, y1, x1, y1)).position(0)
        tex.clear(); tex.put(t).position(0)
        val aPos = GLES20.glGetAttribLocation(prog, "aPos")
        val aTex = GLES20.glGetAttribLocation(prog, "aTex")
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, pos)
        GLES20.glEnableVertexAttribArray(aTex)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, tex)
    }

    fun release() {
        if (!thread.isAlive) return
        released = true
        val done = CountDownLatch(1)
        handler.post {
            runCatching { st.setOnFrameAvailableListener(null) }
            runCatching { input.release() }
            runCatching { st.release() }
            if (dpy != EGL14.EGL_NO_DISPLAY) {
                runCatching {
                    EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf)
                    if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx)
                    EGL14.eglReleaseThread()
                    EGL14.eglTerminate(dpy)
                }
            }
            dpy = EGL14.EGL_NO_DISPLAY
            done.countDown()
        }
        done.await(2, TimeUnit.SECONDS)
        thread.quitSafely()
        marks.forEach { runCatching { it.bitmap.recycle() } }
    }

    private fun params(target: Int) {
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun program(vs: String, fs: String): Int {
        fun shader(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: " + GLES20.glGetShaderInfoLog(s) }
            return s
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vs))
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs))
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "link: " + GLES20.glGetProgramInfoLog(p) }
        return p
    }

    companion object {
        private const val TAG = "Compositor"
        private const val EGL_RECORDABLE_ANDROID = 0x3142
        private fun buf(n: Int): FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

        private const val VS_OES = """
            attribute vec4 aPos;
            attribute vec4 aTex;
            uniform mat4 uTex;
            varying vec2 vTex;
            void main() { gl_Position = aPos; vTex = (uTex * aTex).xy; }
        """
        private const val FS_OES = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTex;
            uniform samplerExternalOES sTex;
            void main() { gl_FragColor = texture2D(sTex, vTex); }
        """
        private const val VS_TEX = """
            attribute vec4 aPos;
            attribute vec4 aTex;
            varying vec2 vTex;
            void main() { gl_Position = aPos; vTex = aTex.xy; }
        """
        /** A square with corners rounded by uRound (1 = a circle). */
        private const val FS_CAM = """
            precision mediump float;
            varying vec2 vTex;
            uniform sampler2D sTex;
            uniform float uAlpha;
            uniform float uRound;
            uniform vec4 uBox;
            void main() {
                vec2 p = abs((vTex - uBox.xy) / uBox.zw);
                float d = length(max(p - (1.0 - uRound), 0.0)) - uRound;
                gl_FragColor = vec4(texture2D(sTex, vTex).rgb, uAlpha * (1.0 - smoothstep(-0.02, 0.01, uRound > 0.0 ? d : -1.0)));
            }
        """
        private const val FS_TEX = """
            precision mediump float;
            varying vec2 vTex;
            uniform sampler2D sTex;
            uniform float uAlpha;
            void main() { gl_FragColor = texture2D(sTex, vTex) * uAlpha; }
        """
    }
}
