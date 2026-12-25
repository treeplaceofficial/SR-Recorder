package com.zenkai.recorder.rec

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.zenkai.recorder.core.Prefs
import com.zenkai.recorder.rec.engine.Compositor
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * The logo and the text drawn into the video (not onto the screen). Sizes are shares of the video's
 * short side, so they look the same at any resolution; places are one of nine anchors.
 */
object Watermark {
    fun logoFile(ctx: Context) = File(ctx.filesDir, "logo.png")

    fun wanted(ctx: Context, p: Prefs): Boolean = (p.logoOn && logoFile(ctx).exists()) || (p.textOn && p.text.isNotBlank())

    fun logo(ctx: Context, p: Prefs, short: Int): Bitmap? {
        if (!p.logoOn) return null
        val f = logoFile(ctx)
        if (!f.exists()) return null
        val src = runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull() ?: return null
        val side = max(8, short * p.logoPct.coerceIn(3, 60) / 100)
        val k = side.toFloat() / max(src.width, src.height)
        return Bitmap.createScaledBitmap(src, max(1, (src.width * k).toInt()), max(1, (src.height * k).toInt()), true).also { if (it !== src) src.recycle() }
    }

    fun text(p: Prefs, short: Int): Bitmap? {
        if (!p.textOn || p.text.isBlank()) return null
        val size = max(8f, short * p.textPct.coerceIn(10, 150) / 1000f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.textColor
            textSize = size
            typeface = Typeface.create(Typeface.DEFAULT, if (p.textBold) Typeface.BOLD else Typeface.NORMAL)
        }
        val lines = p.text.trim().lines().take(4)
        val fm = paint.fontMetrics
        val lineH = fm.descent - fm.ascent
        val pad = size * 0.45f
        val w = ceil(lines.maxOf { paint.measureText(it) } + pad * 2).toInt()
        val h = ceil(lineH * lines.size + pad * 2).toInt()
        val b = Bitmap.createBitmap(max(1, w), max(1, h), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        if (Color.alpha(p.textBg) > 0) {
            c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), size * 0.35f, size * 0.35f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.textBg })
        } else {
            // Without a background, a soft shadow keeps light text readable on light screens.
            paint.setShadowLayer(size * 0.12f, 0f, size * 0.05f, 0x99000000.toInt())
        }
        lines.forEachIndexed { i, s -> c.drawText(s, pad, pad - fm.ascent + i * lineH, paint) }
        return b
    }

    /** Where a box of [bw]×[bh] goes in a [w]×[h] picture for one of the nine anchors (rows from the top left). */
    fun place(anchor: Int, bw: Int, bh: Int, w: Int, h: Int, margin: Int): Pair<Int, Int> {
        val col = anchor.coerceIn(0, 8) % 3
        val row = anchor.coerceIn(0, 8) / 3
        val x = when (col) { 0 -> margin; 1 -> (w - bw) / 2; else -> w - bw - margin }
        val y = when (row) { 0 -> margin; 1 -> (h - bh) / 2; else -> h - bh - margin }
        return x.coerceIn(0, max(0, w - bw)) to y.coerceIn(0, max(0, h - bh))
    }

    /** Everything to draw over a [w]×[h] video. Text and logo in the same corner stand one above the other. */
    fun marks(ctx: Context, p: Prefs, w: Int, h: Int): List<Compositor.Mark> {
        val short = min(w, h)
        val margin = short * 3 / 100
        val out = ArrayList<Compositor.Mark>()
        val lg = logo(ctx, p, short)
        val tx = text(p, short)
        var logoBox: IntArray? = null
        lg?.let {
            val (x, y) = place(p.logoAnchor, it.width, it.height, w, h, margin)
            out += Compositor.Mark(it, x, y, p.logoAlpha)
            logoBox = intArrayOf(x, y, it.width, it.height)
        }
        tx?.let {
            var (x, y) = place(p.textAnchor, it.width, it.height, w, h, margin)
            val lb = logoBox
            if (lb != null && p.textAnchor == p.logoAnchor) {
                val gap = margin / 2
                y = if (p.textAnchor / 3 == 2) lb[1] - gap - it.height else lb[1] + lb[3] + gap
                y = y.coerceIn(0, max(0, h - it.height))
            }
            out += Compositor.Mark(it, x, y, 1f)
        }
        return out
    }

    /** A still picture of how the marks sit on a [w]×[h] video: for the settings. */
    fun preview(ctx: Context, p: Prefs, w: Int, h: Int, dark: Boolean): Bitmap {
        val b = Bitmap.createBitmap(max(2, w), max(2, h), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(if (dark) 0xFF2A2D33.toInt() else 0xFFE9EDF3.toInt())
        // A sketch of a screen: a bar and a few cards, so the place of the marks is easy to judge.
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (dark) 0xFF3A3F47.toInt() else 0xFFD3D9E2.toInt() }
        val u = min(w, h) / 20f
        c.drawRect(0f, 0f, w.toFloat(), u * 2.2f, ink)
        var y = u * 3.4f
        while (y < h - u * 3) {
            c.drawRoundRect(RectF(u, y, w - u, y + u * 3.2f), u * 0.6f, u * 0.6f, ink)
            y += u * 4.4f
        }
        val ap = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        for (m in marks(ctx, p, w, h)) {
            ap.alpha = (m.alpha.coerceIn(0f, 1f) * 255).toInt()
            c.drawBitmap(m.bitmap, m.x.toFloat(), m.y.toFloat(), ap)
            m.bitmap.recycle()
        }
        return b
    }

    private object Color {
        fun alpha(c: Int) = c ushr 24
    }
}
