package com.recora.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import com.recora.app.App
import com.recora.app.core.Prefs
import kotlinx.coroutines.launch
import java.io.File

/**
 * A text banner or a logo that stays on the screen and goes into the recording.
 * It moves with the finger unless its place is locked.
 */
class Badge private constructor(
    private val ctx: Context,
    private val view: View,
    private val fx: Float,
    private val fy: Float,
    private val lock: Boolean,
    private val save: (Float, Float) -> Unit,
) {
    companion object {
        fun logoFile(ctx: Context) = File(ctx.filesDir, "logo.png")

        fun text(ctx: Context, p: Prefs): Badge? {
            if (p.text.isBlank()) return null
            val d = Overlay.dp(ctx, 1f)
            val tv = TextView(ctx).apply {
                text = p.text
                textSize = p.textSize.toFloat()
                setTextColor(p.textColor)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                background = Overlay.round(p.textBg, 10f * d)
                setPadding(12 * d, 6 * d, 12 * d, 6 * d)
            }
            return Badge(ctx, tv, p.textX, p.textY, p.textLock) { x, y -> App.app.scope.launch { App.app.settings.update { it.copy(textX = x, textY = y) } } }
        }

        fun logo(ctx: Context, p: Prefs): Badge? {
            val f = logoFile(ctx)
            if (!f.exists()) return null
            val bmp = runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull() ?: return null
            val side = Overlay.dp(ctx, p.logoSize.toFloat())
            val iv = ImageView(ctx).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.FIT_CENTER
                alpha = p.logoAlpha.coerceIn(0.1f, 1f)
                layoutParams = android.view.ViewGroup.LayoutParams(side, side)
                minimumWidth = side; minimumHeight = side
            }
            return Badge(ctx, iv, p.logoX, p.logoY, p.logoLock) { x, y -> App.app.scope.launch { App.app.settings.update { it.copy(logoX = x, logoY = y) } } }.also { it.size = side }
        }
    }

    private val wm = Overlay.wm(ctx)
    private var size = WindowManager.LayoutParams.WRAP_CONTENT
    private val lp by lazy {
        Overlay.params(size, size, touch = !lock).apply { }
    }
    private var shown = false

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (shown) return
        view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val w = if (size > 0) size else view.measuredWidth
        val h = if (size > 0) size else view.measuredHeight
        val (sw, sh) = Overlay.screen(ctx)
        lp.x = (fx * (sw - w)).toInt().coerceIn(0, (sw - w).coerceAtLeast(0))
        lp.y = (fy * (sh - h)).toInt().coerceIn(0, (sh - h).coerceAtLeast(0))
        shown = Overlay.add(wm, view, lp)
        if (!lock) {
            var dx = 0f; var dy = 0f; var sx = 0; var sy = 0
            view.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = (sx + e.rawX - dx).toInt(); lp.y = (sy + e.rawY - dy).toInt()
                        runCatching { wm.updateViewLayout(view, lp) }
                    }
                    MotionEvent.ACTION_UP -> {
                        val vw = view.width; val vh = view.height
                        lp.x = lp.x.coerceIn(0, (sw - vw).coerceAtLeast(0)); lp.y = lp.y.coerceIn(0, (sh - vh).coerceAtLeast(0))
                        runCatching { wm.updateViewLayout(view, lp) }
                        save(if (sw > vw) lp.x.toFloat() / (sw - vw) else 0f, if (sh > vh) lp.y.toFloat() / (sh - vh) else 0f)
                    }
                }
                true
            }
        }
    }

    fun hide() {
        if (!shown) return
        shown = false
        Overlay.remove(wm, view)
    }
}
