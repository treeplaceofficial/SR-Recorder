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
 * Samsung One UI / Xiaomi built-in style floating recording bar:
 * - Single sleek horizontal frosted-glass capsule: [ 🔴 00:12 | ⏸ ⏹ | 🔊 🎤 | ⋯ ]
 * - Tapping the timer folds it back to the compact edge pill.
 * - Tapping ⋯ reveals a compact secondary tools capsule (Screenshot, Mark, Draw, Camera + live FPS).
 */
@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class Panel(private val ctx: Context, private val svc: Context, private val closed: () -> Unit) {
    private companion object {
        const val BG_TOP = 0xE812141A.toInt()
        const val BG_BOTTOM = 0xF00B0C10.toInt()
        const val BG_SOLID_TOP = 0xF512141A.toInt()
        const val BG_SOLID_BOTTOM = 0xFA0B0C10.toInt()
        const val RIM = 0x30FFFFFF
        const val SEP = 0x24FFFFFF
        const val ON = 0xFFFFFFFF.toInt()
        const val INK = 0xFF0A0B0E.toInt()
        const val GLASS = 0x2CFFFFFF
        const val GLASS_RIM = 0x22FFFFFF
        const val DEAD = 0xFF7B8290.toInt()
        const val DEAD_BG = 0x16FFFFFF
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
    private val blurSupported = Build.VERSION.SDK_INT >= 31

    private val dot = View(ctx).apply { background = Overlay.oval(DOT_RED) }
    private val time = TextView(ctx).apply {
        setTextColor(Color.WHITE)
        textSize = 14f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        fontFeatureSettings = "tnum"
        isSingleLine = true
    }
    private val timerChip = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(d(4f), d(6f), d(8f), d(6f))
        addView(dot, LinearLayout.LayoutParams(d(8f), d(8f)).apply { marginEnd = d(7f) })
        addView(time)
        contentDescription = ctx.getString(R.string.panel_close)
        setOnClickListener { this@Panel.close() }
    }
    private val controlsRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val mainCapsule = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Overlay.glassCard(
            if (blurSupported) BG_TOP else BG_SOLID_TOP,
            if (blurSupported) BG_BOTTOM else BG_SOLID_BOTTOM,
            d(26f).toFloat(),
            d(1f),
            RIM,
        )
        elevation = d(10f).toFloat()
        setPadding(d(12f), d(6f), d(8f), d(6f))
        addView(timerChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(sep())
        addView(controlsRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private val fpsBadge = TextView(ctx).apply {
        setTextColor(0xFFA8B0BC.toInt())
        textSize = 12f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        fontFeatureSettings = "tnum"
        isSingleLine = true
    }
    private val toolsRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val toolsDrawer = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Overlay.glassCard(
            if (blurSupported) BG_TOP else BG_SOLID_TOP,
            if (blurSupported) BG_BOTTOM else BG_SOLID_BOTTOM,
            d(22f).toFloat(),
            d(1f),
            RIM,
        )
        elevation = d(8f).toFloat()
        setPadding(d(12f), d(5f), d(8f), d(5f))
        addView(fpsBadge, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = d(10f) })
        addView(toolsRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        visibility = View.GONE
    }

    private val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(mainCapsule, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(toolsDrawer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(6f) })
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) { close(); true } else false }
    }
    private val lp = Overlay.params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
        flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        if (Build.VERSION.SDK_INT >= 31) {
            flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            blurBehindRadius = d(20f)
        }
    }
    var open = false
        private set
    private var showTools = false
    private var drawn = ""
    private var blink = false

    private fun sep() = View(ctx).apply {
        setBackgroundColor(SEP)
        layoutParams = LinearLayout.LayoutParams(d(1f).coerceAtLeast(1), d(20f)).apply {
            marginStart = d(4f)
            marginEnd = d(8f)
        }
    }

    private fun send(a: String) = CaptureService.send(svc, a)
    private fun say(text: Int) = Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()

    private fun source(has: Boolean, off: Boolean, on: Int, no: Int, onDesc: Int, offDesc: Int, none: Int, act: String) = when {
        !has -> B(no, none, DEAD, DEAD_BG, GLASS_RIM) { say(none) }
        off -> B(no, offDesc, Color.WHITE, GLASS, GLASS_RIM) { send(act) }
        else -> B(on, onDesc, INK, ON, 0) { send(act) }
    }

    private fun fill() {
        val s = Rec.state.value
        val transport = listOf(
            if (s.phase == Phase.PAUSED) B(R.drawable.ic_play, R.string.resume, INK, ON, 0) { send(CaptureService.ACTION_RESUME) }
            else B(R.drawable.ic_pause, R.string.pause, Color.WHITE, GLASS, GLASS_RIM) { send(CaptureService.ACTION_PAUSE) },
            B(R.drawable.ic_stop, R.string.stop, Color.WHITE, STOP_RED, 0) { close(); send(CaptureService.ACTION_STOP) },
        )
        val audio = listOf(
            source(s.hasInner, s.innerOff, R.drawable.ic_sound, R.drawable.ic_sound_off, R.string.d_inner_on, R.string.d_inner_off, R.string.no_inner_track, CaptureService.ACTION_INNER),
            source(s.hasMic, s.micOff, R.drawable.ic_mic, R.drawable.ic_mic_off, R.string.d_mic_on, R.string.d_mic_off, R.string.no_mic_track, CaptureService.ACTION_MIC),
        )
        val moreBtn = B(
            R.drawable.ic_more,
            R.string.more,
            if (showTools) INK else Color.WHITE,
            if (showTools) ON else GLASS,
            if (showTools) 0 else GLASS_RIM,
        ) {
            showTools = !showTools
            toolsDrawer.visibility = if (showTools) View.VISIBLE else View.GONE
            if (showTools) {
                toolsDrawer.alpha = 0f
                toolsDrawer.translationY = -d(6f).toFloat()
                toolsDrawer.animate().alpha(1f).translationY(0f).setDuration(150).setInterpolator(DecelerateInterpolator()).start()
            }
            drawn = ""
            fill()
            recenter()
        }
        val tools = listOf(
            B(R.drawable.ic_shot, R.string.screenshot, Color.WHITE, GLASS, GLASS_RIM) { send(CaptureService.ACTION_SHOT) },
            B(R.drawable.ic_flag, R.string.mark, Color.WHITE, GLASS, GLASS_RIM) { send(CaptureService.ACTION_MARK) },
            B(R.drawable.ic_brush, R.string.draw, if (s.drawOn) INK else Color.WHITE, if (s.drawOn) ON else GLASS, if (s.drawOn) 0 else GLASS_RIM) { close(); send(CaptureService.ACTION_DRAW) },
            B(R.drawable.ic_cam, R.string.facecam, if (s.camOn) INK else Color.WHITE, if (s.camOn) ON else GLASS, if (s.camOn) 0 else GLASS_RIM) { send(CaptureService.ACTION_CAM) },
        )
        val now = "${showTools}:" + (transport + audio + moreBtn + tools).joinToString { "${it.icon}:${it.bg}" }
        if (now == drawn) return
        drawn = now

        val btnSize = d(38f)
        controlsRow.removeAllViews()
        transport.forEachIndexed { idx, b ->
            controlsRow.addView(button(b, btnSize, startMargin = if (idx == 0) 0 else d(6f)))
        }
        controlsRow.addView(sep())
        audio.forEachIndexed { idx, b ->
            controlsRow.addView(button(b, d(36f), startMargin = if (idx == 0) 0 else d(6f)))
        }
        controlsRow.addView(button(moreBtn, d(34f), startMargin = d(8f)))

        toolsRow.removeAllViews()
        tools.forEachIndexed { idx, b ->
            toolsRow.addView(button(b, d(34f), startMargin = if (idx == 0) 0 else d(6f)))
        }
    }

    private fun button(b: B, size: Int, startMargin: Int) =
        Overlay.icon(ctx, b.icon, size, b.tint, b.bg, if (b.rim != 0) d(1f) else 0, b.rim, b.action).apply {
            contentDescription = ctx.getString(b.desc)
            (layoutParams as LinearLayout.LayoutParams).setMargins(startMargin, 0, 0, 0)
        }

    private fun recenter() {
        if (!open) return
        val (sw, _) = Overlay.screen(ctx)
        root.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        lp.x = ((sw - root.measuredWidth) / 2).coerceAtLeast(d(8f))
        runCatching { wm.updateViewLayout(root, lp) }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!open) return
            val s = Rec.state.value
            if (!s.recording) { close(); return }
            val paused = s.phase == Phase.PAUSED
            time.text = Rec.clock(s.elapsed())
            fpsBadge.text = if (s.fps >= 0 && !paused) "${s.fps}/${s.fpsChosen} FPS · ${s.codec}" else s.codec
            blink = !blink
            dot.alpha = if (paused) 0.35f else if (blink) 1f else 0.45f
            fill()
            main.postDelayed(this, 350)
        }
    }

    /** Opens the horizontal floating control capsule near the pill's vertical position [y]. */
    fun open(y: Int, @Suppress("UNUSED_PARAMETER") fromTop: Boolean = false): Boolean {
        if (open) return true
        showTools = false
        toolsDrawer.visibility = View.GONE
        drawn = ""
        val (sw, sh) = Overlay.screen(ctx)
        val (_, _, sbH) = Overlay.cutout(ctx)
        fill()
        root.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        lp.x = ((sw - root.measuredWidth) / 2).coerceAtLeast(d(8f))
        val topSafe = (sbH + d(8f)).coerceAtLeast(d(36f))
        lp.y = y.coerceIn(topSafe, (sh - root.measuredHeight - d(64f)).coerceAtLeast(topSafe))
        open = Overlay.add(wm, root, lp)
        if (open) {
            root.alpha = 0f
            root.scaleX = 0.90f
            root.scaleY = 0.90f
            root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(170).setInterpolator(DecelerateInterpolator()).start()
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
