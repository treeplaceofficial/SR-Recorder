package com.zenkai.recorder.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.zenkai.recorder.R
import com.zenkai.recorder.rec.CaptureService
import com.zenkai.recorder.rec.Phase
import com.zenkai.recorder.rec.Rec

/**
 * The recording's own panel, opened from the floating button: the time above, the sound sources on the left,
 * pause and stop on the right, and the other tools below. A touch outside or on the top line folds it back.
 */
@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class Panel(private val ctx: Context, private val svc: Context, private val closed: () -> Unit) {
    private companion object {
        const val BG = 0xEB090A0E.toInt()
        const val RIM = 0x33FFFFFF
        const val ON = 0xFFFFFFFF.toInt()
        const val INK = 0xFF0A0B0E.toInt()
        const val GLASS = 0x4AFFFFFF
        const val TOOL_GLASS = 0x2BFFFFFF
        const val DEAD = 0xFF6B7280.toInt()
        const val DOT_RED = 0xFFFF5247.toInt()
        const val STOP_RED = 0xFFE53935.toInt()
    }

    private class B(val icon: Int, val desc: Int, val tint: Int, val bg: Int, val action: () -> Unit)

    private val wm = Overlay.wm(ctx)
    private val main = Handler(Looper.getMainLooper())
    private fun d(v: Float) = Overlay.dp(ctx, v)
    private val dot = View(ctx).apply { background = Overlay.oval(DOT_RED) }
    private val title = line(15f, Typeface.BOLD)
    private val time = line(16f, Typeface.NORMAL).apply { fontFeatureSettings = "tnum" }
    private val more = line(12f, Typeface.NORMAL).apply { setTextColor(0xFFA7B0C0.toInt()); fontFeatureSettings = "tnum" }
    private val head: LinearLayout = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = d(40f)
        addView(dot, LinearLayout.LayoutParams(d(10f), d(10f)).apply { marginEnd = d(10f) })
        addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(more, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = d(10f) })
        addView(time)
        contentDescription = ctx.getString(R.string.panel_close)
        setOnClickListener { this@Panel.close() }
    }
    private val first = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
    private val second = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
    private val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = Overlay.round(BG, d(28f).toFloat(), d(1f), RIM)
        setPadding(d(18f), d(10f), d(18f), d(14f))
        addView(head, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(first, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(8f) })
        addView(second, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(12f) })
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) { close(); true } else false }
    }
    private val lp = Overlay.params(0, WindowManager.LayoutParams.WRAP_CONTENT).apply { flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH }
    var open = false
        private set
    private var drawn = ""

    private fun line(size: Float, style: Int) = TextView(ctx).apply {
        setTextColor(Color.WHITE); textSize = size; typeface = Typeface.create(Typeface.DEFAULT, style); isSingleLine = true
    }

    private fun send(a: String) = CaptureService.send(svc, a)
    private fun say(text: Int) = Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()

    private fun source(has: Boolean, off: Boolean, on: Int, no: Int, onDesc: Int, offDesc: Int, none: Int, act: String) = when {
        !has -> B(no, none, DEAD, 0x1AFFFFFF) { say(none) }
        off -> B(no, offDesc, Color.WHITE, GLASS) { send(act) }
        else -> B(on, onDesc, INK, ON) { send(act) }
    }

    private fun fill() {
        val s = Rec.state.value
        val left = listOf(
            source(s.hasInner, s.innerOff, R.drawable.ic_sound, R.drawable.ic_sound_off, R.string.d_inner_on, R.string.d_inner_off, R.string.no_inner_track, CaptureService.ACTION_INNER),
            source(s.hasMic, s.micOff, R.drawable.ic_mic, R.drawable.ic_mic_off, R.string.d_mic_on, R.string.d_mic_off, R.string.no_mic_track, CaptureService.ACTION_MIC),
        )
        val right = listOf(
            if (s.phase == Phase.PAUSED) B(R.drawable.ic_play, R.string.resume, INK, ON) { send(CaptureService.ACTION_RESUME) }
            else B(R.drawable.ic_pause, R.string.pause, Color.WHITE, GLASS) { send(CaptureService.ACTION_PAUSE) },
            B(R.drawable.ic_stop, R.string.stop, Color.WHITE, STOP_RED) { close(); send(CaptureService.ACTION_STOP) },
        )
        val tools = listOf(
            B(R.drawable.ic_shot, R.string.screenshot, Color.WHITE, TOOL_GLASS) { send(CaptureService.ACTION_SHOT) },
            B(R.drawable.ic_flag, R.string.mark, Color.WHITE, TOOL_GLASS) { send(CaptureService.ACTION_MARK) },
            // Drawing takes the touches of the whole screen: the panel makes room for it.
            B(R.drawable.ic_brush, R.string.draw, if (s.drawOn) INK else Color.WHITE, if (s.drawOn) ON else TOOL_GLASS) { close(); send(CaptureService.ACTION_DRAW) },
            B(R.drawable.ic_cam, R.string.facecam, if (s.camOn) INK else Color.WHITE, if (s.camOn) ON else TOOL_GLASS) { send(CaptureService.ACTION_CAM) },
        )
        val now = (left + right + tools).joinToString { "${it.icon}:${it.bg}" }
        if (now == drawn) return
        drawn = now
        // Four hero circular buttons in the primary row (audio left, pause/stop right).
        val size = ((lp.width - d(36f)) / 4 - d(12f)).coerceIn(d(50f), d(58f))
        first.removeAllViews()
        left.forEach { first.addView(button(it, size)) }
        first.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        right.forEach { first.addView(button(it, size)) }
        second.removeAllViews()
        tools.forEach { second.addView(button(it, d(40f))) }
    }

    private fun button(b: B, size: Int) = Overlay.icon(ctx, b.icon, size, b.tint, b.bg, b.action).apply {
        contentDescription = ctx.getString(b.desc)
        (layoutParams as LinearLayout.LayoutParams).setMargins(d(6f), 0, d(6f), 0)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!open) return
            val s = Rec.state.value
            if (!s.recording) { close(); return }
            val paused = s.phase == Phase.PAUSED
            title.text = ctx.getString(if (paused) R.string.n_paused else R.string.n_recording)
            time.text = Rec.clock(s.elapsed())
            more.text = if (s.fps >= 0 && !paused) ctx.getString(R.string.fps_real, s.fps, s.fpsChosen) else ""
            dot.alpha = if (paused) 0.35f else 1f
            fill()
            main.postDelayed(this, 250)
        }
    }

    /** Opens near the height [y] at which the button stands, clamped inside safe vertical zones. */
    fun open(y: Int): Boolean {
        if (open) return true
        val (sw, sh) = Overlay.screen(ctx)
        lp.width = minOf(sw - d(24f), d(400f))
        lp.x = (sw - lp.width) / 2
        fill()
        root.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        lp.y = y.coerceIn(d(36f), (sh - root.measuredHeight - d(56f)).coerceAtLeast(d(36f)))
        open = Overlay.add(wm, root, lp)
        if (open) {
            root.alpha = 0f
            root.scaleX = 0.94f
            root.scaleY = 0.90f
            root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()
            main.post(tick)
        }
        return open
    }

    fun close() {
        if (!open) return
        open = false
        main.removeCallbacks(tick)
        Overlay.remove(wm, root)
        closed()
    }

    fun raise() { if (open) { Overlay.remove(wm, root); Overlay.add(wm, root, lp) } }

    fun hideForShot(hide: Boolean) { root.visibility = if (hide) View.INVISIBLE else View.VISIBLE }
}
