package com.zenkai.recorder.overlay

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
import com.zenkai.recorder.App
import com.zenkai.recorder.R
import com.zenkai.recorder.core.Prefs
import com.zenkai.recorder.rec.CaptureService
import com.zenkai.recorder.rec.Phase
import com.zenkai.recorder.rec.Rec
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
    /** While recording the button opens the panel (through this service) instead of a row. */
    card: Context? = null,
) {
    class Gestures(val tap: () -> Unit, val double: () -> Unit, val long: () -> Unit)
    class Btn(val icon: Int, val desc: Int, val bg: Int, val action: () -> Unit)

    companion object {
        private const val BG = 0xFA040507.toInt()
        private const val RIM = 0x2EFFFFFF
        private const val KEY = 0x33FFFFFF
        private const val RED = 0xFFFF5A52.toInt()

        fun recording(ctx: Context, p: Prefs, svc: Context): Bubble {
            fun send(a: String) = CaptureService.send(svc, a)
            if (p.simpleBubble) return Bubble(ctx, p, buttons = { emptyList() }, label = null, gestures = Gestures(
                tap = { send(if (Rec.state.value.phase == Phase.PAUSED) CaptureService.ACTION_RESUME else CaptureService.ACTION_PAUSE) },
                double = { send(CaptureService.ACTION_STOP) },
                long = { send(CaptureService.ACTION_SHOT) },
            ))
            return Bubble(ctx, p, buttons = { emptyList() }, card = svc, label = {
                val s = Rec.state.value
                when {
                    s.finalizing -> "…"
                    p.islandShow == 1 -> "REC"
                    p.islandShow == 2 && s.fps >= 0 -> "${s.fps} FPS"
                    p.islandShow == 3 -> com.zenkai.recorder.ui.fmtSize(ctx, s.bytes).replace(" ", "")
                    else -> Rec.clock(s.elapsed())
                }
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
    private val isIsland = label != null
    private val root = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val pill = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        background = Overlay.round(BG, d(18f).toFloat(), d(1f), RIM)
        minimumHeight = d(36f)
        minimumWidth = d(36f)
    }
    private val dot = View(ctx).apply { background = Overlay.oval(RED) }
    private val dotGap = View(ctx)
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
        background = Overlay.round(BG, d(22f).toFloat(), d(1f), RIM)
        setPadding(d(4f), d(2f), d(4f), d(2f))
        visibility = View.GONE
    }
    private val lp = Overlay.params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, inStatusBar = isIsland)
    private var expanded = false
    private var dockedTop = false
    private val card: Panel? = card?.let { Panel(ctx, it) { expanded = false; root.visibility = View.VISIBLE; wake() } }
    private var shown = false
    private var lastTouch = System.currentTimeMillis()
    private var blink = false
    private var panelLeft = false
    /** Where the pill itself stands (left edge, px); the window moves around it when the row opens. */
    private var pillX = 0

    init {
        if (label != null) {
            pill.setPadding(d(13f), 0, d(14f), 0)
            pill.addView(dot, LinearLayout.LayoutParams(d(10f), d(10f)))
            pill.addView(dotGap, LinearLayout.LayoutParams(d(12f), 1))
            pill.addView(text)
        } else if (gestures != null) {
            pill.addView(dot, LinearLayout.LayoutParams(d(13f), d(13f)))
            pill.minimumWidth = d(40f); pill.minimumHeight = d(40f)
        } else {
            val icon = android.widget.ImageView(ctx).apply { setImageResource(R.drawable.ic_rec); setColorFilter(RED) }
            pill.addView(icon, LinearLayout.LayoutParams(d(22f), d(22f)))
            pill.minimumWidth = d(40f); pill.minimumHeight = d(40f)
        }
        root.addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, d(36f)))
        if (gestures != null) dot.background = Overlay.oval(RED)
        root.addView(panel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = d(6f) })
        touch()
    }

    private fun applyDockStyle(top: Boolean) {
        dockedTop = top
        if (!isIsland) return
        val (_, cutoutW, _) = Overlay.cutout(ctx)
        val gapPx = if (top) (cutoutW + d(12f)).coerceIn(d(26f), d(64f)) else d(11f)
        val glp = dotGap.layoutParams as LinearLayout.LayoutParams
        if (glp.width != gapPx) {
            glp.width = gapPx
            dotGap.layoutParams = glp
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!shown) return
            val s = Rec.state.value
            label?.let { text.text = it() }
            if (label != null || gestures != null) {
                blink = !blink
                dot.alpha = when (s.phase) {
                    Phase.RECORDING -> if (blink) 1f else 0.42f
                    else -> 0.35f
                }
            }
            if (card == null && expanded && sign() != filled) fill()
            val idle = if (dockedTop) p.bubbleAlpha.coerceIn(0.85f, 1f) else p.bubbleAlpha.coerceIn(0.05f, 1f)
            if (!expanded && System.currentTimeMillis() - lastTouch > 3000 && root.alpha > idle + 0.05f) root.animate().alpha(idle).setDuration(400).start()
            main.postDelayed(this, 500)
        }
    }

    fun show() {
        if (shown) return
        label?.let { text.text = it() }
        val (sw, sh) = Overlay.screen(ctx)
        val land = sw > sh
        val fx = if (land) p.bubbleXL else p.bubbleX
        val fy = if (land) p.bubbleYL else p.bubbleY
        val wantTop = isIsland && !land && fy <= 0.05f && fx in 0.3f..0.7f
        applyDockStyle(wantTop)
        root.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        if (wantTop) {
            val (cutTop, _, sbH) = Overlay.cutout(ctx)
            lp.x = ((sw - root.measuredWidth) / 2).coerceAtLeast(0)
            lp.y = ((sbH - root.measuredHeight) / 2).coerceAtLeast(cutTop.coerceAtMost(d(10f)))
        } else {
            lp.x = (fx * (sw - root.measuredWidth)).toInt().coerceIn(0, (sw - root.measuredWidth).coerceAtLeast(0))
            lp.y = (fy * (sh - root.measuredHeight)).toInt().coerceIn(0, (sh - root.measuredHeight).coerceAtLeast(0))
        }
        pillX = lp.x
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
        card?.close()
        main.removeCallbacks(tick)
        Overlay.remove(wm, root)
    }

    /** Back on top of the other windows (after drawing or the camera opened). */
    fun raise() {
        if (!shown) return
        Overlay.remove(wm, root)
        Overlay.add(wm, root, lp)
        card?.raise()
    }

    fun hideForShot(hide: Boolean) {
        root.visibility = if (hide || card?.open == true) View.INVISIBLE else View.VISIBLE
        card?.hideForShot(hide)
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
        if (card != null) {
            if (card.open(lp.y, fromTop = dockedTop)) root.visibility = View.INVISIBLE else expanded = false
            return
        }
        val pillW0 = pill.width.takeIf { it > 0 } ?: pill.measuredWidth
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
        if (card != null) { card.close(); return }
        expanded = false
        panel.visibility = View.GONE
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
        val land = sw > sh
        val (cutTop, _, sbH) = Overlay.cutout(ctx)
        val curW = root.width.takeIf { it > 0 } ?: root.measuredWidth
        val snapTop = isIsland && !land && lp.y < sbH + d(60f) && abs((lp.x + curW / 2) - sw / 2) < sw * 0.28f
        applyDockStyle(snapTop)
        root.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val w = root.measuredWidth
        val h = root.measuredHeight
        val fromX = lp.x
        val fromY = lp.y
        val toX = if (snapTop) ((sw - w) / 2).coerceAtLeast(0) else if (lp.x + w / 2 < sw / 2) 0 else (sw - w).coerceAtLeast(0)
        val toY = if (snapTop) ((sbH - h) / 2).coerceAtLeast(cutTop.coerceAtMost(d(10f))) else lp.y.coerceIn(sbH, (sh - h).coerceAtLeast(sbH))
        pillX = toX
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = (140 + abs(toX - fromX) / 6).toLong().coerceAtMost(300)
            interpolator = DecelerateInterpolator()
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                lp.x = (fromX + (toX - fromX) * t).toInt()
                lp.y = (fromY + (toY - fromY) * t).toInt()
                if (shown) runCatching { wm.updateViewLayout(root, lp) }
            }
            start()
        }
        val fx = if (snapTop) 0.5f else if (toX == 0) 0f else 1f
        val fy = if (snapTop) 0f else if (sh - h > 0) toY.toFloat() / (sh - h) else 0.3f
        App.app.scope.launch { App.app.settings.update { if (land) it.copy(bubbleXL = fx, bubbleYL = fy) else it.copy(bubbleX = fx, bubbleY = fy) } }
    }
}
