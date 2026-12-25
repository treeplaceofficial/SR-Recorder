package com.zenkai.recorder.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.sin

/**
 * Lightweight animated micro-waveform indicator for Zenkai Dynamic Island (Variant C).
 * Runs at ~14 fps only while active, attached, and visible; zero allocations in [onDraw].
 */
class WaveView(
    ctx: Context,
    private val bars: Int = 6,
) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()
    private val dp = ctx.resources.displayMetrics.density
    private val barW = 2.5f * dp
    private val gapW = 2.5f * dp
    private val maxH = 15f * dp
    private val minH = 4f * dp
    private val phases = FloatArray(bars) { it * 0.85f }
    private var tick = 0f
    private var active = true
    private var running = false

    var barColor: Int = 0xFFE5484D.toInt()
        set(value) {
            if (field != value) {
                field = value
                paint.color = value
                invalidate()
            }
        }

    init {
        paint.color = barColor
    }

    private val step = object : Runnable {
        override fun run() {
            if (!running || !isAttachedToWindow || visibility != VISIBLE) {
                running = false
                return
            }
            tick += 0.34f
            invalidate()
            postDelayed(this, 70L)
        }
    }

    fun setActive(isRecording: Boolean) {
        if (active == isRecording) return
        active = isRecording
        if (active) startAnim() else {
            stopAnim()
            invalidate()
        }
    }

    private fun startAnim() {
        if (!active || running || !isAttachedToWindow || visibility != VISIBLE) return
        running = true
        post(step)
    }

    private fun stopAnim() {
        running = false
        removeCallbacks(step)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnim()
    }

    override fun onDetachedFromWindow() {
        stopAnim()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) startAnim() else stopAnim()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = (bars * barW + (bars - 1) * gapW).toInt().coerceAtLeast(1)
        val h = (maxH + 2f * dp).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        val r = barW / 2f
        paint.alpha = if (active) 235 else 145
        for (i in 0 until bars) {
            val h = if (active) {
                val s = (sin((tick + phases[i]).toDouble()).toFloat() + 1f) * 0.5f
                minH + (maxH - minH) * (0.25f + 0.75f * s)
            } else {
                minH
            }
            val left = i * (barW + gapW)
            rect.set(left, cy - h / 2f, left + barW, cy + h / 2f)
            canvas.drawRoundRect(rect, r, r, paint)
        }
    }
}
