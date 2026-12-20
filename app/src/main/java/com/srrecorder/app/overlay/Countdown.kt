package com.srrecorder.app.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.animation.OvershootInterpolator
import android.widget.TextView

/** The big number before the recording begins. It cannot be touched and leaves before the first frame. */
class Countdown(private val ctx: Context) {
    private val wm = Overlay.wm(ctx)
    private val size = Overlay.dp(ctx, 150f)
    private val view = TextView(ctx).apply {
        setTextColor(Color.WHITE)
        textSize = 72f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        gravity = Gravity.CENTER
        background = Overlay.oval(0xCC1F2023.toInt())
        includeFontPadding = false
    }
    private val lp = Overlay.params(size, size, touch = false).apply { gravity = Gravity.CENTER }
    private var shown = false

    fun show() { shown = Overlay.add(wm, view, lp) }

    fun number(n: Int) {
        if (!shown) return
        view.text = n.toString()
        view.scaleX = 0.6f; view.scaleY = 0.6f; view.alpha = 0.2f
        view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(320).setInterpolator(OvershootInterpolator()).start()
    }

    fun hide() {
        if (!shown) return
        shown = false
        Overlay.remove(wm, view)
    }

}
