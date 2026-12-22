package com.srrecorder.app.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.srrecorder.app.App
import com.srrecorder.app.R
import com.srrecorder.app.core.Prefs
import com.srrecorder.app.rec.CaptureService
import com.srrecorder.app.rec.Phase
import com.srrecorder.app.rec.Rec
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The floating button: a small pill that shows the time, moves with the finger, sticks to an edge,
 * and opens a row of controls on a tap.
 */
class Bubble private constructor(
    private val ctx: Context,
    private val p: Prefs,
    private val buttons: () -> List<Btn>,
    private val label: (() -> String?)?,
    /** The simple magic button: a dot that answers gestures instead of opening a row. */
    private val gestures: Gestures? = null,
) {
    class Gestures(val tap: () -> Unit, val double: () -> Unit, val long: () -> Unit)
    class Btn(val icon: Int, val desc: Int, val bg: Int, val action: () -> Unit)

    companion object {
        private const val BG = 0xE61F2023.toInt()
        private const val KEY = 0x2EFFFFFF
        private const val RED = 0xFFFF3B30.toInt()

        fun recording(ctx: Context, p: Prefs, svc: Context): Bubble {
            fun send(a: String) = CaptureService.send(svc, a)
            if (p.simpleBubble) return Bubble(ctx, p, buttons = { emptyList() }, label = null, gestures = Gestures(
                tap = { send(if (Rec.state.value.phase == Phase.PAUSED) CaptureService.ACTION_RESUME else CaptureService.ACTION_PAUSE) },
                double = { send(CaptureService.ACTION_STOP) },
                long = { send(CaptureService.ACTION_SHOT) },
            ))
            return Bubble(ctx, p, buttons = {
                val s = Rec.state.value
                listOf(
                    if (s.phase == Phase.PAUSED) Btn(R.drawable.ic_play, R.string.resume, KEY) { send(CaptureService.ACTION_RESUME) }
                    else Btn(R.drawable.ic_pause, R.string.pause, KEY) { send(CaptureService.ACTION_PAUSE) },
                    Btn(R.drawable.ic_shot, R.string.screenshot, KEY) { send(CaptureService.ACTION_SHOT) },
                    Btn(R.drawable.ic_flag, R.string.mark, KEY) { send(CaptureService.ACTION_MARK) },
                    Btn(R.drawable.ic_brush, R.string.draw, if (s.drawOn) 0x66FFFFFF else KEY) { send(CaptureService.ACTION_DRAW) },
                    Btn(R.drawable.ic_cam, R.string.facecam, if (s.camOn) 0x66FFFFFF else KEY) { send(CaptureService.ACTION_CAM) },
                    Btn(R.drawable.ic_stop, R.string.stop, RED) { send(CaptureService.ACTION_STOP) },
                )
            }, label = {
                val s = Rec.state.value
                if (s.phase == Phase.STOPPING) "…" else Rec.clock(s.elapsed())
            })
        }

        fun quick(ctx: Context, p: Prefs, record: () -> Unit, shot: () -> Unit, close: () -> Unit): Bubble =
            Bubble(ctx, p, buttons = {
                listOf(
                    Btn(R.drawable.ic_rec, R.string.record, RED, record),
                    Btn(R.drawable.ic_shot, R.string.screenshot, KEY, shot),
                    Btn(R.drawable.ic_close, R.string.close, KEY, close),
                )
            }, label = null)
    }

    private val wm = Overlay.wm(ctx)
    private val main = Handler(Looper.getMainLooper())
    private val k = when (p.bubbleSize) { 0 -> 0.85f; 2 -> 1.2f; else -> 1f }
    private val d = { v: Float -> Overlay.dp(ctx, v * k) }
    private val root = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val pill = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        background = Overlay.round(BG, d(24f).toFloat(), d(1f), 0x33FFFFFF)
        minimumHeight = d(44f)
        minimumWidth = d(44f)
    }
    private val dot = View(ctx).apply { background = Overlay.oval(RED) }
    private val text = TextView(ctx).apply {
        setTextColor(Color.WHITE)
        textSize = 14f * k
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        fontFeatureSettings = "tnum"
        isSingleLine = true
        maxLines = 1
    }
    private val panel = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Overlay.round(BG, d(28f).toFloat(), d(1f), 0x33FFFFFF)
        setPadding(d(4f), d(2f), d(4f), d(2f))
        visibility = View.GONE
    }
    private val lp = Overlay.params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
    private var expanded = false
    private var shown = false
    private var lastTouch = System.currentTimeMillis()
    private var blink = false
    private var panelLeft = false
    /** Where the pill itself stands (left edge, px); the window moves around it when the row opens. */
    private var pillX = 0

    init {
        if (label != null) {
            pill.setPadding(d(14f), 0, d(16f), 0)
            pill.addView(dot, LinearLayout.LayoutParams(d(10f), d(10f)).apply { marginEnd = d(8f) })
            pill.addView(text)
        } else if (gestures != null) {
            pill.addView(dot, LinearLayout.LayoutParams(d(16f), d(16f)))
            pill.minimumWidth = d(48f); pill.minimumHeight = d(48f)
        } else {
            val icon = android.widget.ImageView(ctx).apply { setImageResource(R.drawable.ic_rec); setColorFilter(RED) }
            pill.addView(icon, LinearLayout.LayoutParams(d(26f), d(26f)))
            pill.minimumWidth = d(48f); pill.minimumHeight = d(48f)
        }
        root.addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, d(if (label != null) 44f else 48f)))
        if (gestures != null) dot.background = Overlay.oval(RED)
        root.addView(panel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = d(6f) })
        touch()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!shown) return
            val s = Rec.state.value
            label?.let { text.text = it() }
            if (label != null || gestures != null) {
                blink = !blink
                dot.alpha = when (s.phase) {
                    Phase.RECORDING -> if (blink) 1f else 0.35f
                    else -> 0.35f
                }
            }
            if (expanded && sign() != filled) fill()
            val idle = p.bubbleAlpha.coerceIn(0.05f, 1f)
            if (!expanded && System.currentTimeMillis() - lastTouch > 3000 && root.alpha > idle + 0.05f) root.animate().alpha(idle).setDuration(400).start()
            main.postDelayed(this, 500)
        }
    }

    fun show() {
        if (shown) return
        label?.let { text.text = it() }
        root.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val (sw, sh) = Overlay.screen(ctx)
        // Portrait and landscape keep their own place: a game in landscape does not move the portrait one.
        val land = sw > sh
        val fx = if (land) p.bubbleXL else p.bubbleX
        val fy = if (land) p.bubbleYL else p.bubbleY
        lp.x = (fx * (sw - root.measuredWidth)).toInt().coerceIn(0, (sw - root.measuredWidth).coerceAtLeast(0))
        pillX = lp.x
        lp.y = (fy * (sh - root.measuredHeight)).toInt().coerceIn(0, (sh - root.measuredHeight).coerceAtLeast(0))
        shown = Overlay.add(wm, root, lp)
        if (shown) {
            root.alpha = 0f; root.scaleX = 0.7f; root.scaleY = 0.7f
            root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
            main.post(tick)
        }
    }

    fun hide() {
        if (!shown) return
        shown = false
        main.removeCallbacks(tick)
        Overlay.remove(wm, root)
    }

    /** Back on top of the other windows (after drawing or the camera opened). */
    fun raise() {
        if (!shown) return
        Overlay.remove(wm, root)
        Overlay.add(wm, root, lp)
    }

    fun hideForShot(hide: Boolean) {
        root.visibility = if (hide) View.INVISIBLE else View.VISIBLE
    }

    private var filled = ""
    private var size = 0

    private fun sign() = buttons().joinToString { "${it.icon}:${it.bg}" }

    /** Buttons as large as fit next to the pill on this screen (never smaller than a finger needs). */
    private fun fit(): Int {
        val (sw, _) = Overlay.screen(ctx)
        val pillW = pill.measuredWidth
        val room = sw - pillW - d(6f) - d(8f)
        val n = buttons().size.coerceAtLeast(1)
        return (room / (n * 1.2f)).toInt().coerceIn(d(34f), d(44f))
    }

    private fun fill() {
        panel.removeAllViews()
        if (size == 0) size = fit()
        val list = buttons()
        filled = list.joinToString { "${it.icon}:${it.bg}" }
        for (b in list) {
            panel.addView(Overlay.icon(ctx, b.icon, size, Color.WHITE, b.bg) {
                wake()
                b.action()
                if (b.icon == R.drawable.ic_stop || label == null) collapse()
            }.apply { contentDescription = ctx.getString(b.desc) })
        }
    }

    private fun expand() {
        if (expanded) return
        expanded = true
        val pillW0 = pill.width.takeIf { it > 0 } ?: pill.measuredWidth
        // Open, the pill folds to its dot: the controls get the room, the time stays in the notification.
        if (label != null) { text.visibility = View.GONE; (dot.layoutParams as LinearLayout.LayoutParams).marginEnd = 0; pill.setPadding(0, 0, 0, 0) }
        pill.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        size = fit()
        fill()
        // Shrink the buttons until the row and the pill fit on this screen together.
        val (sw0, _) = Overlay.screen(ctx)
        val pillOpen = pill.measuredWidth
        while (size > d(30f)) {
            panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            if (panel.measuredWidth + d(6f) + pillOpen <= sw0 - d(4f)) break
            size -= d(2f)
            fill()
        }
        val (sw, _) = Overlay.screen(ctx)
        val pillW = pill.measuredWidth
        panelLeft = pillX + pillW0 / 2 > sw / 2
        root.removeView(panel)
        val plp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            if (panelLeft) marginEnd = d(6f) else marginStart = d(6f)
        }
        if (panelLeft) root.addView(panel, 0, plp) else root.addView(panel, plp)
        panel.visibility = View.VISIBLE
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val total = panel.measuredWidth + d(6f) + pillW
        lp.x = (if (panelLeft) pillX + pillW0 - total else pillX).coerceIn(0, (sw - total).coerceAtLeast(0))
        runCatching { wm.updateViewLayout(root, lp) }
        panel.alpha = 0f
        panel.translationX = if (panelLeft) d(16f).toFloat() else -d(16f).toFloat()
        panel.animate().alpha(1f).translationX(0f).setDuration(180).start()
    }

    private fun collapse() {
        if (!expanded) return
        expanded = false
        panel.visibility = View.GONE
        if (label != null) { text.visibility = View.VISIBLE; (dot.layoutParams as LinearLayout.LayoutParams).marginEnd = d(8f); pill.setPadding(d(14f), 0, d(16f), 0) }
        lp.x = pillX
        runCatching { wm.updateViewLayout(root, lp) }
    }

    private fun wake() {
        lastTouch = System.currentTimeMillis()
        root.animate().cancel()
        root.alpha = 1f
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun touch() {
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        var dx = 0f
        var dy = 0f
        var sx = 0
        var sy = 0
        var drag = false
        val g = gestures?.let { gs ->
            android.view.GestureDetector(ctx, object : android.view.GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean { gs.tap(); return true }
                override fun onDoubleTap(e: MotionEvent): Boolean { gs.double(); return true }
                override fun onLongPress(e: MotionEvent) { if (!drag) gs.long() }
            })
        }
        pill.setOnTouchListener { _, e ->
            g?.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y; drag = false; wake()
                    pill.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    val mx = e.rawX - dx
                    val my = e.rawY - dy
                    if (!drag && !p.bubbleLock && hypot(mx, my) > slop) {
                        drag = true
                        if (expanded) { collapse(); sx = pillX }
                    }
                    if (drag) {
                        lp.x = (sx + mx).toInt()
                        lp.y = (sy + my).toInt()
                        runCatching { wm.updateViewLayout(root, lp) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pill.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    if (!drag && e.actionMasked == MotionEvent.ACTION_UP) { if (g == null) { if (expanded) collapse() else expand() } }
                    else if (drag) snap()
                }
            }
            true
        }
    }

    private fun snap() {
        val (sw, sh) = Overlay.screen(ctx)
        val w = root.width
        val h = root.height
        val toX = if (lp.x + w / 2 < sw / 2) 0 else sw - w
        val fromX = lp.x
        pillX = toX
        lp.y = lp.y.coerceIn(0, (sh - h).coerceAtLeast(0))
        ValueAnimator.ofInt(fromX, toX).apply {
            duration = (120 + abs(toX - fromX) / 6).toLong().coerceAtMost(320)
            interpolator = DecelerateInterpolator()
            addUpdateListener { lp.x = it.animatedValue as Int; if (shown) runCatching { wm.updateViewLayout(root, lp) } }
            start()
        }
        val fx = if (toX == 0) 0f else 1f
        val fy = if (sh - h > 0) lp.y.toFloat() / (sh - h) else 0.3f
        val land = sw > sh
        App.app.scope.launch { App.app.settings.update { if (land) it.copy(bubbleXL = fx, bubbleYL = fy) else it.copy(bubbleX = fx, bubbleY = fy) } }
    }
}
