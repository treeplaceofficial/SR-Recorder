package com.srrecorder.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.View
import android.view.WindowManager
import com.srrecorder.app.core.Prefs
import com.srrecorder.app.rec.Phase
import com.srrecorder.app.rec.Rec

/**
 * A black pill around the front camera while recording: a red dot on one side, the time (and the real
 * frame rate) on the other. It moves with the cutout in every rotation. Being a window on the screen,
 * it is in the video too, which the settings say.
 */
class Pill(private val ctx: Context, private val p: Prefs) {
    private val wm = Overlay.wm(ctx)
    private val main = Handler(Looper.getMainLooper())
    private val d = { v: Float -> Overlay.dp(ctx, v) }
    private var shown = false
    private var blink = true
    private val view = PillView()
    private val lp = Overlay.params(1, 1, touch = false).apply {
        flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (Build.VERSION.SDK_INT >= 30) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }
    private val dm = ctx.getSystemService(DisplayManager::class.java)
    private val displays = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) { if (id == Display.DEFAULT_DISPLAY) main.postDelayed({ place() }, 120) }
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!shown) return
            blink = !blink
            val s = Rec.state.value
            view.right = buildString {
                append(Rec.clock(s.elapsed()))
                if (p.pillFps && s.fps >= 0 && s.phase != Phase.PAUSED) append("  ").append(s.fps).append(" FPS")
            }
            view.paused = s.phase == Phase.PAUSED
            view.dotOn = blink || view.paused
            if (view.measureWidth() != lp.width) place() else view.invalidate()
            main.postDelayed(this, 500)
        }
    }

    fun show() {
        if (shown || !Overlay.can(ctx)) return
        shown = true
        place(first = true)
        runCatching { dm.registerDisplayListener(displays, main) }
        main.post(tick)
    }

    fun hide() {
        if (!shown) return
        shown = false
        main.removeCallbacks(tick)
        runCatching { dm.unregisterDisplayListener(displays) }
        Overlay.remove(wm, view)
    }

    /** The cutout at the top edge as the screen is turned now, or null. */
    private fun topCutout(): Rect? {
        val rects = runCatching {
            if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.windowInsets.displayCutout?.boundingRects
            else if (Build.VERSION.SDK_INT >= 29) dm.getDisplay(Display.DEFAULT_DISPLAY).cutout?.boundingRects
            else null
        }.getOrNull() ?: return null
        return rects.filter { it.top < d(4f) && it.height() < d(80f) && it.width() < Overlay.screen(ctx).first / 2 }.minByOrNull { it.top }
    }

    private fun place(first: Boolean = false) {
        if (!shown) return
        val (sw, _) = Overlay.screen(ctx)
        val hole = topCutout()
        val h: Int
        val x: Int
        val y: Int
        if (hole != null) {
            // Around the camera hole, so the hole looks like part of the pill.
            h = maxOf(hole.height() + d(6f), d(30f))
            view.gap = hole.width() + d(10f)
            val w = view.measureWidth(h)
            // The hole sits between the two halves.
            x = (hole.left - d(5f) - view.side(h)).coerceIn(0, maxOf(0, sw - w))
            y = maxOf(0, hole.top + (hole.height() - h) / 2)
        } else {
            h = d(30f)
            view.gap = 0
            val w = view.measureWidth(h)
            x = (sw - w) / 2
            y = d(6f)
        }
        view.h = h
        lp.width = view.measureWidth(h); lp.height = h; lp.x = x; lp.y = y
        if (first) { if (!Overlay.add(wm, view, lp)) shown = false } else runCatching { wm.updateViewLayout(view, lp) }
        view.invalidate()
    }

    private inner class PillView : View(ctx) {
        var right = "0:00"
        var gap = 0
        var h = d(30f)
        var paused = false
        var dotOn = true
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() }
        private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF3B30.toInt() }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            fontFeatureSettings = "tnum"
        }

        fun side(height: Int): Int = (height * 0.5f).toInt() + (height * 0.36f).toInt()

        fun measureWidth(height: Int = h): Int {
            txt.textSize = height * 0.46f
            val pad = (height * 0.5f).toInt()
            return side(height) + gap + txt.measureText(right).toInt() + pad
        }

        override fun onDraw(c: Canvas) {
            val hh = height.toFloat()
            c.drawRoundRect(RectF(0f, 0f, width.toFloat(), hh), hh / 2, hh / 2, bg)
            val r = hh * 0.18f
            val cx = hh * 0.5f
            if (paused) {
                txt.textSize = hh * 0.36f
                c.drawText("❚❚", cx - txt.measureText("❚❚") / 2, hh / 2 - (txt.descent() + txt.ascent()) / 2, txt)
            } else if (dotOn) c.drawCircle(cx, hh / 2, r, red)
            txt.textSize = hh * 0.46f
            val tx = side(h) + gap.toFloat()
            c.drawText(right, tx, hh / 2 - (txt.descent() + txt.ascent()) / 2, txt)
        }
    }
}
