package com.srrecorder.app.rec.engine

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
 */
class Compositor(
    private val target: Surface,
    private val outW: Int, private val outH: Int,
    val srcW: Int, val srcH: Int,
    private val crop: Boolean,
    private val marks: List<Mark>,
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
        st.setOnFrameAvailableListener({ draw() }, handler)
        input = Surface(st)
        Log.i(TAG, "compose ${srcW}x$srcH -> ${outW}x$outH crop=$crop marks=${marks.size}")
    }

    private fun draw() {
        if (released) return
        try {
            st.updateTexImage()
            st.getTransformMatrix(m)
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
            EGLExt.eglPresentationTimeANDROID(dpy, surf, st.timestamp)
            EGL14.eglSwapBuffers(dpy, surf)
            frames++
        } catch (e: Exception) {
            Log.w(TAG, "draw", e)
        }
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
        if (released && !thread.isAlive) return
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
        private const val FS_TEX = """
            precision mediump float;
            varying vec2 vTex;
            uniform sampler2D sTex;
            uniform float uAlpha;
            void main() { gl_FragColor = texture2D(sTex, vTex) * uAlpha; }
        """
    }
}
