package com.zenkai.recorder.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView

/** Windows above other apps (needs "display over other apps"). */
object Overlay {
    fun can(ctx: Context) = Settings.canDrawOverlays(ctx)

    /** Android Go (10 and later) lets no app draw over others. */
    fun possible(ctx: Context) = can(ctx) || Build.VERSION.SDK_INT < 29 || !ctx.getSystemService(android.app.ActivityManager::class.java).isLowRamDevice

    /** A context made for overlay windows, so sizes and densities follow the screen. */
    fun context(ctx: Context): Context =
        if (Build.VERSION.SDK_INT >= 30) {
            val d = ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            ctx.createDisplayContext(d).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else ctx

    fun wm(ctx: Context): WindowManager = ctx.getSystemService(WindowManager::class.java)

    fun params(w: Int, h: Int, touch: Boolean = true, focus: Boolean = false, inStatusBar: Boolean = false): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            (if (focus) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or
                (if (touch) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) or
                (if (inStatusBar) WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN else 0) or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // Android 12+ gives no touches to the app below a denser window that lets them through.
            if (!touch) alpha = 0.8f
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

    fun dp(ctx: Context, v: Float): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics).toInt()

    fun round(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        if (stroke > 0) setStroke(stroke, strokeColor)
    }

    /** Subtle top-to-bottom smoked-glass gradient matching HyperOS / ColorOS Dynamic Island cards. */
    fun glassCard(topColor: Int, bottomColor: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0) =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(topColor, bottomColor)).apply {
            cornerRadius = radius
            if (stroke > 0) setStroke(stroke, strokeColor)
        }

    fun oval(color: Int, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        if (stroke > 0) setStroke(stroke, strokeColor)
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun icon(
        ctx: Context,
        res: Int,
        size: Int,
        tint: Int,
        bg: Int,
        stroke: Int = 0,
        strokeColor: Int = 0,
        onClick: () -> Unit,
    ): ImageView = ImageView(ctx).apply {
        setImageResource(res)
        setColorFilter(tint)
        val pad = (size * 0.27f).toInt()
        setPadding(pad, pad, pad, pad)
        background = oval(bg, stroke, strokeColor)
        isClickable = true
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.91f).scaleY(0.91f).setDuration(80).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
        setOnClickListener { onClick() }
        layoutParams = android.widget.LinearLayout.LayoutParams(size, size).apply {
            val m = size / 10
            setMargins(m, m, m, m)
        }
    }

    /** Returns (cutoutTopPx, cutoutWidthPx, statusBarHeightPx) for top-center Dynamic Island alignment. */
    fun cutout(ctx: Context): Triple<Int, Int, Int> {
        val resId = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        val sbH = if (resId > 0) ctx.resources.getDimensionPixelSize(resId) else dp(ctx, 32f)
        if (Build.VERSION.SDK_INT >= 30) {
            val c = runCatching { wm(ctx).currentWindowMetrics.windowInsets.displayCutout }.getOrNull()
            val topRect = c?.boundingRectTop
            if (topRect != null && !topRect.isEmpty) {
                return Triple(topRect.top.coerceAtLeast(dp(ctx, 6f)), topRect.width(), sbH)
            }
        }
        return Triple(dp(ctx, 8f), dp(ctx, 28f), sbH)
    }

    fun add(wm: WindowManager, v: View, lp: WindowManager.LayoutParams): Boolean = runCatching { wm.addView(v, lp) }.isSuccess

    fun remove(wm: WindowManager, v: View?) {
        if (v == null) return
        runCatching { if (v.isAttachedToWindow) wm.removeViewImmediate(v) }
    }

    /** Screen size in px for the overlay context. */
    @Suppress("DEPRECATION")
    fun screen(ctx: Context): Pair<Int, Int> {
        val wm = wm(ctx)
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val p = android.graphics.Point()
            wm.defaultDisplay.getRealSize(p)
            p.x to p.y
        }
    }
}
