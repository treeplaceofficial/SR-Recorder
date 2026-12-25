package com.zenkai.recorder.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.zenkai.recorder.R
import com.zenkai.recorder.rec.CaptureService
import com.zenkai.recorder.rec.Phase
import com.zenkai.recorder.rec.Rec

/**
 * Zenkai Dynamic Island — Variant C (Dynamic Recording):
 * - Deep obsidian card (#0B0C10) with thin 1dp rim, zero heavy shadows or glow.
 * - Header: 9-bar animated micro-waveform + live state label on left; coral-red tabular timer on right.
 * - Lightweight timeline progress strip + live FPS/codec telemetry.
 * - Controls: Pause/Resume, Screenshot, More tools (Sound, Mic, Mark, Draw, Camera, Hide),
 *   resolution readout, and signature white-ring red-square Stop button with accidental-stop confirmation.
 * - Full state support: Active, Paused, Finalizing/Processing, and Warning/Error.
 */
@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class Panel(
    private val ctx: Context,
    private val svc: Context,
    private val onHideIsland: () -> Unit,
    private val closed: () -> Unit,
) {
    private companion object {
        const val BG = 0xF50B0C10.toInt()
        const val RIM = 0x24FFFFFF
        const val RIM_ERR = 0x70E5484D
        const val ON = 0xFFFFFFFF.toInt()
        const val INK = 0xFF0A0B0E.toInt()
        const val GLASS = 0x1EFFFFFF
        const val GLASS_RIM = 0x18FFFFFF
        const val DEAD = 0xFF7B8290.toInt()
        const val DEAD_BG = 0x12FFFFFF
        const val RED = 0xFFE5484D.toInt()
        const val RED_TEXT = 0xFFFF6B6B.toInt()
        const val AMBER = 0xFFE0A84B.toInt()
        const val TRACK_BG = 0x1AFFFFFF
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

    private val wave = WaveView(ctx, bars = 9)
    private val statusText = TextView(ctx).apply {
        setTextColor(0xC0FFFFFF.toInt())
        textSize = 13f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        isSingleLine = true
    }
    private val time = TextView(ctx).apply {
        setTextColor(RED_TEXT)
        textSize = 17f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        fontFeatureSettings = "tnum"
        isSingleLine = true
    }
    private val head = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = d(32f)
        addView(wave, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = d(10f) })
        addView(statusText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(time)
        contentDescription = ctx.getString(R.string.panel_close)
        setOnClickListener { this@Panel.close() }
    }

    // Lightweight animated timeline strip
    private val timelineFill = View(ctx).apply {
        background = Overlay.round(RED, d(2f).toFloat())
    }
    private val timelineTrack = FrameLayout(ctx).apply {
        background = Overlay.round(TRACK_BG, d(2f).toFloat())
        addView(timelineFill, FrameLayout.LayoutParams(d(32f), FrameLayout.LayoutParams.MATCH_PARENT))
    }
    private val metaText = TextView(ctx).apply {
        setTextColor(0x8CFFFFFF.toInt())
        textSize = 12f
        fontFeatureSettings = "tnum"
        isSingleLine = true
    }
    private val timelineRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(timelineTrack, LinearLayout.LayoutParams(0, d(4f), 1f).apply { marginEnd = d(10f) })
        addView(metaText)
    }

    // Optional warning / error strip (shown only on real alert)
    private val alertBanner = TextView(ctx).apply {
        setTextColor(0xFFFCA5A5.toInt())
        textSize = 12f
        background = Overlay.round(0x22E5484D, d(10f).toFloat(), d(1f), 0x44E5484D)
        setPadding(d(10f), d(6f), d(10f), d(6f))
        visibility = View.GONE
    }

    // Main controls row: [Pause] [Shot] [More]   1200x2670   [ (■) Stop ]
    private val leftActions = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val resText = TextView(ctx).apply {
        setTextColor(0x73FFFFFF)
        textSize = 12f
        fontFeatureSettings = "tnum"
        isSingleLine = true
        gravity = Gravity.CENTER
    }
    private val stopSquare = View(ctx).apply {
        background = Overlay.round(RED, d(4f).toFloat())
    }
    private val stopRing = FrameLayout(ctx).apply {
        background = Overlay.oval(0x00000000, d(2f), 0xDDFFFFFF.toInt())
        addView(stopSquare, FrameLayout.LayoutParams(d(16f), d(16f), Gravity.CENTER))
    }
    private val stopConfirmPill = TextView(ctx).apply {
        text = ctx.getString(R.string.island_stop_confirm)
        setTextColor(Color.WHITE)
        textSize = 12f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        gravity = Gravity.CENTER
        background = Overlay.round(RED, d(20f).toFloat())
        setPadding(d(12f), 0, d(12f), 0)
        visibility = View.GONE
    }
    private val stopHolder = FrameLayout(ctx).apply {
        isClickable = true
        contentDescription = ctx.getString(R.string.stop)
        addView(stopRing, FrameLayout.LayoutParams(d(42f), d(42f), Gravity.CENTER))
        addView(stopConfirmPill, FrameLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, d(38f), Gravity.CENTER))
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
        setOnClickListener { handleStopTap() }
    }
    private val controlsRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(leftActions, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(resText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = d(6f); marginEnd = d(6f) })
        addView(stopHolder, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, d(42f)))
    }

    // Secondary tools drawer (Audio, Mic, Mark, Draw, Camera, Hide)
    private val toolsRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(0, d(10f), 0, 0)
        visibility = View.GONE
    }

    private val cardBg: GradientDrawable = Overlay.round(BG, d(26f).toFloat(), d(1f), RIM)
    private val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = cardBg
        setPadding(d(16f), d(13f), d(16f), d(13f))
        addView(head, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(timelineRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(9f) })
        addView(alertBanner, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(8f) })
        addView(controlsRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(12f) })
        addView(toolsRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) { close(); true } else false }
    }

    private val lp = Overlay.params(0, WindowManager.LayoutParams.WRAP_CONTENT).apply {
        flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
    }

    var open = false
        private set
    private var showTools = false
    private var drawn = ""
    private var armedStop = false
    private val resetStopArm = Runnable { setStopArmed(false) }

    private fun setStopArmed(armed: Boolean) {
        armedStop = armed
        main.removeCallbacks(resetStopArm)
        stopRing.visibility = if (armed) View.GONE else View.VISIBLE
        stopConfirmPill.visibility = if (armed) View.VISIBLE else View.GONE
        if (armed) main.postDelayed(resetStopArm, 2500L)
    }

    private fun handleStopTap() {
        if (!armedStop) {
            setStopArmed(true)
        } else {
            setStopArmed(false)
            close()
            send(CaptureService.ACTION_STOP)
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
        val paused = s.phase == Phase.PAUSED
        val primary = listOf(
            if (paused) B(R.drawable.ic_play, R.string.resume, INK, AMBER, 0) { send(CaptureService.ACTION_RESUME) }
            else B(R.drawable.ic_pause, R.string.pause, Color.WHITE, GLASS, GLASS_RIM) { send(CaptureService.ACTION_PAUSE) },
            B(R.drawable.ic_shot, R.string.screenshot, Color.WHITE, GLASS, GLASS_RIM) { send(CaptureService.ACTION_SHOT) },
            B(R.drawable.ic_more, R.string.more, if (showTools) INK else Color.WHITE, if (showTools) ON else GLASS, if (showTools) 0 else GLASS_RIM) {
                showTools = !showTools
                toolsRow.visibility = if (showTools) View.VISIBLE else View.GONE
                if (showTools) {
                    toolsRow.alpha = 0f
                    toolsRow.animate().alpha(1f).setDuration(150).start()
                }
                drawn = ""
                fill()
            },
        )
        val tools = listOf(
            source(s.hasInner, s.innerOff, R.drawable.ic_sound, R.drawable.ic_sound_off, R.string.d_inner_on, R.string.d_inner_off, R.string.no_inner_track, CaptureService.ACTION_INNER),
            source(s.hasMic, s.micOff, R.drawable.ic_mic, R.drawable.ic_mic_off, R.string.d_mic_on, R.string.d_mic_off, R.string.no_mic_track, CaptureService.ACTION_MIC),
            B(R.drawable.ic_flag, R.string.mark, Color.WHITE, GLASS, GLASS_RIM) { send(CaptureService.ACTION_MARK) },
            B(R.drawable.ic_brush, R.string.draw, if (s.drawOn) INK else Color.WHITE, if (s.drawOn) ON else GLASS, if (s.drawOn) 0 else GLASS_RIM) { close(); send(CaptureService.ACTION_DRAW) },
            B(R.drawable.ic_cam, R.string.facecam, if (s.camOn) INK else Color.WHITE, if (s.camOn) ON else GLASS, if (s.camOn) 0 else GLASS_RIM) { send(CaptureService.ACTION_CAM) },
            B(R.drawable.ic_hide, R.string.island_hide, Color.WHITE, GLASS, GLASS_RIM) {
                close()
                onHideIsland()
                Toast.makeText(ctx, R.string.island_hidden_toast, Toast.LENGTH_SHORT).show()
            },
        )
        val now = "${showTools}:" + (primary + tools).joinToString { "${it.icon}:${it.bg}" }
        if (now == drawn) return
        drawn = now

        leftActions.removeAllViews()
        primary.forEachIndexed { idx, b ->
            val sz = if (idx == 2) d(36f) else d(40f)
            leftActions.addView(button(b, sz, startMargin = if (idx == 0) 0 else d(8f)))
        }
        toolsRow.removeAllViews()
        tools.forEachIndexed { idx, b ->
            toolsRow.addView(button(b, d(36f), startMargin = if (idx == 0) 0 else d(8f)))
        }
    }

    private fun button(b: B, size: Int, startMargin: Int) =
        Overlay.icon(ctx, b.icon, size, b.tint, b.bg, if (b.rim != 0) d(1f) else 0, b.rim, b.action).apply {
            contentDescription = ctx.getString(b.desc)
            (layoutParams as LinearLayout.LayoutParams).setMargins(startMargin, 0, 0, 0)
        }

    private val tick = object : Runnable {
        override fun run() {
            if (!open) return
            val s = Rec.state.value
            if (!s.recording && !s.finalizing) { close(); return }
            val paused = s.phase == Phase.PAUSED
            val fin = s.finalizing

            wave.barColor = when {
                fin -> Color.WHITE
                paused -> AMBER
                else -> RED
            }
            wave.setActive(!paused && !fin)

            statusText.text = when {
                fin -> ctx.getString(R.string.saving)
                paused -> ctx.getString(R.string.n_paused)
                else -> ctx.getString(R.string.island_active)
            }
            statusText.setTextColor(if (paused) AMBER else 0xC4FFFFFF.toInt())

            time.text = Rec.clock(s.elapsed())
            time.setTextColor(when {
                fin -> Color.WHITE
                paused -> AMBER
                else -> RED_TEXT
            })

            // Timeline progress bar: smooth breathing cycle while active, steady while paused
            val trackW = timelineTrack.width
            if (trackW > 0) {
                val frac = when {
                    fin -> 0.85f
                    paused -> 0.55f
                    else -> {
                        val sec = ((s.elapsed() / 1000L) % 60L).toFloat()
                        0.15f + 0.85f * (sec / 60f)
                    }
                }
                val flp = timelineFill.layoutParams
                val targetW = (trackW * frac).toInt().coerceAtLeast(d(12f))
                if (flp.width != targetW) {
                    flp.width = targetW
                    timelineFill.layoutParams = flp
                }
                (timelineFill.background as? GradientDrawable)?.setColor(if (paused) AMBER else RED)
            }

            metaText.text = when {
                fin -> ctx.getString(R.string.saving_text)
                s.fps >= 0 && !paused -> "${s.fps} FPS · ${s.codec}"
                s.codec.isNotEmpty() -> s.codec
                else -> ""
            }
            resText.text = if (s.w > 0 && s.h > 0) "${s.w}×${s.h}" else ""

            val alertMsg = when {
                s.error != null -> s.error
                s.hot -> ctx.getString(R.string.hot_short)
                s.micBusy -> ctx.getString(when (s.micWhy) { 2 -> R.string.mic_call; 3 -> R.string.mic_switched; else -> R.string.mic_busy_short })
                else -> null
            }
            if (alertMsg != null) {
                alertBanner.text = alertMsg
                alertBanner.visibility = View.VISIBLE
                cardBg.setStroke(d(1f), RIM_ERR)
            } else {
                alertBanner.visibility = View.GONE
                cardBg.setStroke(d(1f), RIM)
            }

            controlsRow.visibility = if (fin) View.GONE else View.VISIBLE
            if (fin) toolsRow.visibility = View.GONE

            fill()
            main.postDelayed(this, 300)
        }
    }

    /** Opens Variant C Dynamic Recording card near [y], clamped inside safe vertical zones. */
    fun open(y: Int): Boolean {
        if (open) return true
        showTools = false
        toolsRow.visibility = View.GONE
        setStopArmed(false)
        drawn = ""
        val (sw, sh) = Overlay.screen(ctx)
        val (_, _, sbH) = Overlay.cutout(ctx)
        lp.width = minOf(sw - d(24f), d(336f))
        lp.x = (sw - lp.width) / 2
        fill()
        root.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val topSafe = (sbH + d(8f)).coerceAtLeast(d(36f))
        lp.y = y.coerceIn(topSafe, (sh - root.measuredHeight - d(64f)).coerceAtLeast(topSafe))
        open = Overlay.add(wm, root, lp)
        if (open) {
            root.alpha = 0f
            root.scaleX = 0.88f
            root.scaleY = 0.88f
            root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(DecelerateInterpolator()).start()
            main.post(tick)
        }
        return open
    }

    fun close() {
        if (!open) return
        open = false
        setStopArmed(false)
        main.removeCallbacks(tick)
        Overlay.remove(wm, root)
        closed()
    }

    fun raise() { if (open) { Overlay.remove(wm, root); Overlay.add(wm, root, lp) } }

    fun hideForShot(hide: Boolean) { root.visibility = if (hide) View.INVISIBLE else View.VISIBLE }
}
