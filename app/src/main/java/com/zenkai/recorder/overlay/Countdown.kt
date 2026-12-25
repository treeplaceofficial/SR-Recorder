package com.zenkai.recorder.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * The count before the recording begins: a small dark disc with the number and a blue ring that runs
 * out each second. It cannot be touched and is taken away before the first frame is recorded.
 */
class Countdown(private val ctx: Context) {
    private val wm = Overlay.wm(ctx)
    private val size = Overlay.dp(ctx, 76f)
    private val view = Disc()
    private val lp = Overlay.params(size, size, touch = false).apply { gravity = Gravity.CENTER }
    private var shown = false

    fun show() {
        shown = Overlay.add(wm, view, lp)
        if (shown) { view.alpha = 0f; view.animate().alpha(1f).setDuration(160).start() }
    }

    fun number(n: Int) {
        if (!shown) return
        view.text = n.toString()
        // Timed by the clock, not by the system animations, so the ring runs even when those are off.
        view.began = android.os.SystemClock.uptimeMillis()
        view.invalidate()
    }

    fun hide() {
        if (!shown) return
        shown = false
        // At once, not faded: nothing of it may reach the video.
        Overlay.remove(wm, view)
    }

    private inner class Disc : View(ctx) {
        var text = ""
        var began = 0L
        private val fade = DecelerateInterpolator()
        private val stroke = Overlay.dp(ctx, 3f).toFloat()
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6141820.toInt() }
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; color = 0x2EFFFFFF
        }
        private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; color = 0xFF2F8CFF.toInt()
        }
        private val digits = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            textSize = Overlay.dp(ctx, 30f).toFloat()
            fontFeatureSettings = "tnum"
        }
        private val box = RectF()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val r = w / 2
            c.drawCircle(r, r, r, bg)
            val inset = stroke / 2 + Overlay.dp(ctx, 5f)
            box.set(inset, inset, w - inset, w - inset)
            val t = (android.os.SystemClock.uptimeMillis() - began).coerceAtLeast(0)
            // The ring empties over the second; the number settles in softly.
            val sweep = (1f - t / 950f).coerceIn(0f, 1f)
            val v = fade.getInterpolation((t / 240f).coerceIn(0f, 1f))
            c.drawArc(box, 0f, 360f, false, track)
            if (sweep > 0f) c.drawArc(box, -90f, 360f * sweep, false, arc)
            c.save()
            val sc = 0.82f + 0.18f * v
            c.scale(sc, sc, r, r)
            digits.alpha = (255 * v).toInt()
            c.drawText(text, r, r - (digits.descent() + digits.ascent()) / 2, digits)
            c.restore()
            if (sweep > 0f) postInvalidateOnAnimation()
        }
    }
}
