package com.zenkai.recorder.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.zenkai.recorder.R
import com.zenkai.recorder.rec.CaptureService
import com.zenkai.recorder.rec.Phase
import com.zenkai.recorder.rec.Rec

/**
 * HyperOS / ColorOS style expanded Dynamic Island panel:
 * - Smoked obsidian glass card with subtle specular rim (real background blur on Android 12+).
 * - Clean header: pulsing coral dot + status on the left, tabular timer on the right.
 * - Primary row: 4 hero circular buttons (System Sound + Mic on the left; Pause/Resume + Stop on the right).
 * - Compact footer: live FPS badge + 4 sleek tool buttons (Screenshot, Mark, Draw, Camera).
 */
@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class Panel(private val ctx: Context, private val svc: Context, private val closed: () -> Unit) {
    private companion object {
        const val BG_TOP = 0xE60B0C10.toInt()
        const val BG_BOTTOM = 0xEE07080B.toInt()
        const val BG_SOLID_TOP = 0xF50B0C10.toInt()
        const val BG_SOLID_BOTTOM = 0xFA07080B.toInt()
        const val RIM = 0x33FFFFFF
        const val DIVIDER = 0x1AFFFFFF
        const val ON = 0xFFFFFFFF.toInt()
        const val INK = 0xFF0A0B0E.toInt()
        const val GLASS = 0x3AFFFFFF
        const val GLASS_RIM = 0x26FFFFFF
        const val TOOL_GLASS = 0x24FFFFFF
        const val TOOL_RIM = 0x1EFFFFFF
        const val DEAD = 0xFF7B8290.toInt()
        const val DEAD_BG = 0x18FFFFFF
        const val DOT_RED = 0xFFFF5A52.toInt()
        const val STOP_RED = 0xFFE53935.toInt()
    }

    private class B(
        val icon: Int,
        val desc: Int,
        val tint: Int,
        val bg: Int,
        val rim: Int = 0,
        val action: () -> Unit,
    )

    private val wm = Overlay.wm(ctx)
    private val main = Handler(Looper.getMainLooper())
    private fun d(v: Float) = Overlay.dp(ctx, v)
    private val dot = View(ctx).apply { background = Overlay.oval(DOT_RED) }
    private val title = line(16f, Typeface.BOLD)
    private val time = line(16f, Typeface.NORMAL).apply { fontFeatureSettings = "tnum" }
    private val fpsBadge = line(12f, Typeface.NORMAL).apply {
        setTextColor(0xFFA8B0BC.toInt())
        fontFeatureSettings = "tnum"
    }
    private val head: LinearLayout = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = d(36f)
        addView(dot, LinearLayout.LayoutParams(d(10f), d(10f)).apply { marginEnd = d(10f) })
        addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(time)
        contentDescription = ctx.getString(R.string.panel_close)
        setOnClickListener { this@Panel.close() }
    }
    private val first = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
    private val divider = View(ctx).apply { setBackgroundColor(DIVIDER) }
    private val toolsRow = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
    private val footer = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(fpsBadge, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(toolsRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }
    private val blurSupported = Build.VERSION.SDK_INT >= 31
    private val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = Overlay.glassCard(
            if (blurSupported) BG_TOP else BG_SOLID_TOP,
            if (blurSupported) BG_BOTTOM else BG_SOLID_BOTTOM,
            d(30f).toFloat(),
            d(1f),
            RIM,
        )
        elevation = d(12f).toFloat()
        setPadding(d(20f), d(14f), d(20f), d(14f))
        addView(head, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(first, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(14f) })
        addView(divider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d(1f).coerceAtLeast(1)).apply { topMargin = d(14f) })
        addView(footer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(10f) })
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) { close(); true } else false }
    }
    private val lp = Overlay.params(0, WindowManager.LayoutParams.WRAP_CONTENT, inStatusBar = true).apply {
        flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        if (Build.VERSION.SDK_INT >= 31) {
            flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            blurBehindRadius = d(24f)
        }
    }
    var open = false
        private set
    private var drawn = ""

    private fun line(size: Float, style: Int) = TextView(ctx).apply {
        setTextColor(Color.WHITE)
        textSize = size
        typeface = Typeface.create(Typeface.DEFAULT, style)
        isSingleLine = true
    }

    private fun send(a: String) = CaptureService.send(svc, a)
    private fun say(text: Int) = Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()

    private fun source(has: Boolean, off: Boolean, on: Int, no: Int, onDesc: Int, offDesc: Int, none: Int, act: String) = when {
        !has -> B(no, none, DEAD, DEAD_BG, TOOL_RIM) { say(none) }
        off -> B(no, offDesc, Color.WHITE, GLASS, GLASS_RIM) { send(act) }
        else -> B(on, onDesc, INK, ON, 0) { send(act) }
    }

    private fun fill() {
        val s = Rec.state.value
        val left = listOf(
            source(s.hasInner, s.innerOff, R.drawable.ic_sound, R.drawable.ic_sound_off, R.string.d_inner_on, R.string.d_inner_off, R.string.no_inner_track, CaptureService.ACTION_INNER),
            source(s.hasMic, s.micOff, R.drawable.ic_mic, R.drawable.ic_mic_off, R.string.d_mic_on, R.string.d_mic_off, R.string.no_mic_track, CaptureService.ACTION_MIC),
        )
        val right = listOf(
            if (s.phase == Phase.PAUSED) B(R.drawable.ic_play, R.string.resume, INK, ON, 0) { send(CaptureService.ACTION_RESUME) }
            else B(R.drawable.ic_pause, R.string.pause, Color.WHITE, GLASS, GLASS_RIM) { send(CaptureService.ACTION_PAUSE) },
            B(R.drawable.ic_stop, R.string.stop, Color.WHITE, STOP_RED, 0) { close(); send(CaptureService.ACTION_STOP) },
        )
        val tools = listOf(
            B(R.drawable.ic_shot, R.string.screenshot, Color.WHITE, TOOL_GLASS, TOOL_RIM) { send(CaptureService.ACTION_SHOT) },
            B(R.drawable.ic_flag, R.string.mark, Color.WHITE, TOOL_GLASS, TOOL_RIM) { send(CaptureService.ACTION_MARK) },
            B(R.drawable.ic_brush, R.string.draw, if (s.drawOn) INK else Color.WHITE, if (s.drawOn) ON else TOOL_GLASS, if (s.drawOn) 0 else TOOL_RIM) { close(); send(CaptureService.ACTION_DRAW) },
            B(R.drawable.ic_cam, R.string.facecam, if (s.camOn) INK else Color.WHITE, if (s.camOn) ON else TOOL_GLASS, if (s.camOn) 0 else TOOL_RIM) { send(CaptureService.ACTION_CAM) },
        )
        val now = (left + right + tools).joinToString { "${it.icon}:${it.bg}" }
        if (now == drawn) return
        drawn = now
        val heroSize = ((lp.width - d(40f)) / 4 - d(14f)).coerceIn(d(52f), d(58f))
        first.removeAllViews()
        left.forEachIndexed { idx, b ->
            first.addView(button(b, heroSize, startMargin = if (idx == 0) 0 else d(12f), endMargin = 0))
        }
        first.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        right.forEachIndexed { idx, b ->
            first.addView(button(b, heroSize, startMargin = if (idx == 0) 0 else d(12f), endMargin = 0))
        }
        toolsRow.removeAllViews()
        tools.forEachIndexed { idx, b ->
            toolsRow.addView(button(b, d(36f), startMargin = if (idx == 0) 0 else d(8f), endMargin = 0))
        }
    }

    private fun button(b: B, size: Int, startMargin: Int, endMargin: Int) =
        Overlay.icon(ctx, b.icon, size, b.tint, b.bg, if (b.rim != 0) d(1f) else 0, b.rim, b.action).apply {
            contentDescription = ctx.getString(b.desc)
            (layoutParams as LinearLayout.LayoutParams).setMargins(startMargin, 0, endMargin, 0)
        }

    private val tick = object : Runnable {
        override fun run() {
            if (!open) return
            val s = Rec.state.value
            if (!s.recording) { close(); return }
            val paused = s.phase == Phase.PAUSED
            title.text = ctx.getString(if (paused) R.string.n_paused else R.string.n_recording)
            time.text = Rec.clock(s.elapsed())
            fpsBadge.text = if (s.fps >= 0 && !paused) "${s.fps}/${s.fpsChosen} FPS · ${s.codec}" else s.codec
            dot.alpha = if (paused) 0.35f else 1f
            fill()
            main.postDelayed(this, 250)
        }
    }

    /** Opens as a HyperOS/ColorOS Dynamic Island card near [y] (or right below the status bar when docked top). */
    fun open(y: Int, fromTop: Boolean = false): Boolean {
        if (open) return true
        val (sw, sh) = Overlay.screen(ctx)
        val (_, _, sbH) = Overlay.cutout(ctx)
        lp.width = minOf(sw - d(24f), d(384f))
        lp.x = (sw - lp.width) / 2
        fill()
        root.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val topSafe = (sbH + d(6f)).coerceAtLeast(d(36f))
        lp.y = if (fromTop) topSafe else y.coerceIn(topSafe, (sh - root.measuredHeight - d(56f)).coerceAtLeast(topSafe))
        open = Overlay.add(wm, root, lp)
        if (open) {
            root.pivotX = lp.width / 2f
            root.pivotY = if (fromTop) 0f else root.measuredHeight / 2f
            root.alpha = 0f
            root.scaleX = 0.86f
            root.scaleY = 0.84f
            root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(DecelerateInterpolator()).start()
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
