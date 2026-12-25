package com.zenkai.recorder.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.zenkai.recorder.App
import com.zenkai.recorder.R
import com.zenkai.recorder.core.Prefs
import kotlinx.coroutines.launch

/** Lines and shapes drawn with the finger; kept as paths so undo and redo are exact. */
class DrawView(ctx: Context) : View(ctx) {
    private class Stroke(val path: Path, val paint: Paint)

    /** Free line, straight line, arrow, rectangle, oval. */
    enum class Tool { PEN, LINE, ARROW, RECT, OVAL }

    private val strokes = ArrayList<Stroke>()
    private val undone = ArrayList<Stroke>()
    private var current: Stroke? = null
    private var lx = 0f
    private var ly = 0f
    private var sx = 0f
    private var sy = 0f
    var color = Color.RED
    var width = 8f
    var tool = Tool.PEN

    private fun paint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = this@DrawView.color
        strokeWidth = this@DrawView.width
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                undone.clear()
                val path = if (tool == Tool.PEN) Path().apply { moveTo(e.x, e.y); lineTo(e.x + 0.1f, e.y) } else Path()
                val s = Stroke(path, paint())
                current = s; strokes += s; lx = e.x; ly = e.y; sx = e.x; sy = e.y
            }
            MotionEvent.ACTION_MOVE -> {
                val s = current ?: return true
                if (tool == Tool.PEN) {
                    for (i in 0 until e.historySize) { quad(s.path, e.getHistoricalX(i), e.getHistoricalY(i)) }
                    quad(s.path, e.x, e.y)
                } else shape(s.path, e.x, e.y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                current?.let { if (tool == Tool.PEN) it.path.lineTo(e.x, e.y) else shape(it.path, e.x, e.y) }
                current = null
            }
        }
        invalidate()
        return true
    }

    private fun quad(p: Path, x: Float, y: Float) {
        p.quadTo(lx, ly, (x + lx) / 2, (y + ly) / 2)
        lx = x; ly = y
    }

    /** The shape from where the finger went down to where it is now. */
    private fun shape(p: Path, x: Float, y: Float) {
        p.reset()
        when (tool) {
            Tool.LINE -> { p.moveTo(sx, sy); p.lineTo(x, y) }
            Tool.ARROW -> {
                p.moveTo(sx, sy); p.lineTo(x, y)
                val a = kotlin.math.atan2((y - sy).toDouble(), (x - sx).toDouble())
                val len = maxOf(width * 3.5f, 28f)
                for (side in listOf(-1, 1)) {
                    val b = a + Math.PI - side * Math.toRadians(28.0)
                    p.moveTo(x, y); p.lineTo(x + (len * kotlin.math.cos(b)).toFloat(), y + (len * kotlin.math.sin(b)).toFloat())
                }
            }
            Tool.RECT -> p.addRect(minOf(sx, x), minOf(sy, y), maxOf(sx, x), maxOf(sy, y), Path.Direction.CW)
            Tool.OVAL -> p.addOval(android.graphics.RectF(minOf(sx, x), minOf(sy, y), maxOf(sx, x), maxOf(sy, y)), Path.Direction.CW)
            Tool.PEN -> Unit
        }
    }

    fun undo() { if (strokes.isNotEmpty()) { undone += strokes.removeAt(strokes.size - 1); invalidate() } }
    fun redo() { if (undone.isNotEmpty()) { strokes += undone.removeAt(undone.size - 1); invalidate() } }
    fun clear() { strokes.clear(); undone.clear(); invalidate() }

    override fun onDraw(c: Canvas) {
        for (s in strokes) c.drawPath(s.path, s.paint)
    }
}

/** A clear sheet over the whole screen with a small bar of colors, sizes, undo, clear and close. */
class DrawLayer(private val ctx: Context, p: Prefs, private val onClose: () -> Unit) {
    private val wm = Overlay.wm(ctx)
    private val d = { v: Float -> Overlay.dp(ctx, v) }
    private val canvas = DrawView(ctx).apply { color = p.penColor; width = d(p.penWidth / 2f).toFloat().coerceAtLeast(2f) }
    private val root = FrameLayout(ctx)
    private val lp = Overlay.params(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
    private var shown = false
    private val colors = intArrayOf(0xFFFF3B30.toInt(), 0xFFFFCC00.toInt(), 0xFF34C759.toInt(), 0xFF0A84FF.toInt(), Color.WHITE, Color.BLACK)
    private val widths = intArrayOf(4, 8, 16)
    private var penWidth = p.penWidth
    private val swatches = ArrayList<View>()

    init {
        root.addView(canvas, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // One row on wide screens; on a narrow phone the colors and the tools take a row each.
        val (screenW, _) = Overlay.screen(ctx)
        val narrow = screenW < d(470f)
        val bar = LinearLayout(ctx).apply {
            orientation = if (narrow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = Overlay.round(0xE61F2023.toInt(), d(26f).toFloat(), d(1f), 0x33FFFFFF)
            setPadding(d(6f), d(4f), d(6f), d(4f))
        }
        val row1 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val row2 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(row1)
        bar.addView(row2)
        for (c in colors) {
            val sw = View(ctx).apply {
                background = Overlay.round(c, d(14f).toFloat(), d(2f), if (c == canvas.color) Color.WHITE else 0x55FFFFFF)
                setOnClickListener { canvas.color = c; mark(); save() }
                contentDescription = ctx.getString(R.string.color)
            }
            swatches += sw
            row1.addView(sw, LinearLayout.LayoutParams(d(30f), d(30f)).apply { setMargins(d(5f), d(5f), d(5f), d(5f)) })
        }
        val size = Overlay.icon(ctx, R.drawable.ic_line, d(40f), Color.WHITE, 0x2EFFFFFF) {}
        size.setOnClickListener {
            penWidth = widths[(widths.indexOf(penWidth).takeIf { it >= 0 } ?: 0).plus(1) % widths.size]
            canvas.width = d(penWidth / 2f).toFloat().coerceAtLeast(2f)
            size.scaleX = 0.7f + widths.indexOf(penWidth) * 0.15f; size.scaleY = size.scaleX
            save()
        }
        size.contentDescription = ctx.getString(R.string.pen_size)
        size.scaleX = 0.7f + widths.indexOf(penWidth).coerceAtLeast(0) * 0.15f; size.scaleY = size.scaleX
        row2.addView(size)
        // The tool: a tap moves to the next one (free line, straight line, arrow, rectangle, oval).
        val toolIcons = intArrayOf(R.drawable.ic_tool_pen, R.drawable.ic_tool_line, R.drawable.ic_tool_arrow, R.drawable.ic_tool_rect, R.drawable.ic_tool_oval)
        lateinit var toolBtn: android.widget.ImageView
        toolBtn = Overlay.icon(ctx, toolIcons[0], d(40f), Color.WHITE, 0x2EFFFFFF) {
            val next = DrawView.Tool.entries[(canvas.tool.ordinal + 1) % DrawView.Tool.entries.size]
            canvas.tool = next
            toolBtn.setImageResource(toolIcons[next.ordinal])
        }.apply { contentDescription = ctx.getString(R.string.draw_tool) }
        row2.addView(toolBtn)
        row2.addView(Overlay.icon(ctx, R.drawable.ic_undo, d(40f), Color.WHITE, 0x2EFFFFFF) { canvas.undo() }.apply { contentDescription = ctx.getString(R.string.undo) })
        row2.addView(Overlay.icon(ctx, R.drawable.ic_redo, d(40f), Color.WHITE, 0x2EFFFFFF) { canvas.redo() }.apply { contentDescription = ctx.getString(R.string.redo) })
        row2.addView(Overlay.icon(ctx, R.drawable.ic_delete, d(40f), Color.WHITE, 0x2EFFFFFF) { canvas.clear() }.apply { contentDescription = ctx.getString(R.string.clear) })
        row2.addView(Overlay.icon(ctx, R.drawable.ic_close, d(40f), Color.WHITE, 0xFFFF3B30.toInt()) { onClose() }.apply { contentDescription = ctx.getString(R.string.close) })
        root.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = d(40f)
        })
    }

    private fun mark() {
        swatches.forEachIndexed { i, v -> v.background = Overlay.round(colors[i], d(14f).toFloat(), d(2f), if (colors[i] == canvas.color) Color.WHITE else 0x55FFFFFF) }
    }

    private fun save() {
        val c = canvas.color
        val w = penWidth
        App.app.scope.launch { App.app.settings.update { it.copy(penColor = c, penWidth = w) } }
    }

    fun show() { if (!shown) shown = Overlay.add(wm, root, lp) }

    fun hide() {
        if (!shown) return
        shown = false
        Overlay.remove(wm, root)
    }
}
