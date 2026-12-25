package com.zenkai.recorder.rec.engine

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Sizes and rates, kept free of Android so they can be tested on the computer. */
object Geometry {
    data class Size(val w: Int, val h: Int)

    /**
     * The picture size: the screen, turned as the person asked, scaled so the short side
     * is [shortSide] (never larger than the screen), with even sides.
     */
    fun target(screenW: Int, screenH: Int, orientation: Int, shortSide: Int): Size {
        var w = screenW
        var h = screenH
        if ((orientation == 1 && w > h) || (orientation == 2 && h > w)) { val t = w; w = h; h = t }
        val s = min(w, h)
        if (shortSide in 1 until s) {
            val k = shortSide.toDouble() / s
            w = (w * k).roundToInt()
            h = (h * k).roundToInt()
        }
        return Size(even(w), even(h))
    }

    fun even(v: Int) = max(2, v and 1.inv())

    fun align(v: Int, a: Int): Int {
        val step = max(2, a)
        return max(step, (v / step) * step)
    }

    /** Bits per second that keep screen text sharp without wasting space. */
    fun autoBitrate(w: Int, h: Int, fps: Int, hevc: Boolean, max: Boolean = false): Int {
        // "max": about twice the optimal amount, where screen video stops getting visibly better.
        val bpp = if (max) (if (hevc) 0.16 else 0.24) else (if (hevc) 0.10 else 0.15)
        val v = w.toDouble() * h * fps.coerceIn(10, 240) * bpp
        return v.toLong().coerceIn(2_000_000L, if (max) 200_000_000L else 80_000_000L).toInt()
    }

    /** The screen size an angle-free density should have when the picture is [w] wide instead of [screenW]. */
    fun density(screenDpi: Int, screenShort: Int, outShort: Int): Int =
        max(120, (screenDpi.toDouble() * outShort / max(1, screenShort)).roundToInt())
}

/** Pauses cut out of the time line; a sample inside a pause gives -1. Times in microseconds. */
class PauseClock {
    private val gaps = ArrayList<LongArray>()
    private var pausedAt = -1L

    @get:Synchronized
    val paused get() = pausedAt >= 0

    @Synchronized
    fun pause(nowUs: Long) {
        if (pausedAt < 0) pausedAt = nowUs
    }

    @Synchronized
    fun resume(nowUs: Long) {
        if (pausedAt >= 0) {
            gaps += longArrayOf(pausedAt, max(pausedAt, nowUs))
            pausedAt = -1
        }
    }

    @Synchronized
    fun map(rawUs: Long): Long {
        if (pausedAt in 0..rawUs) return -1
        var shift = 0L
        for (g in gaps) {
            if (rawUs >= g[1]) shift += g[1] - g[0]
            else if (rawUs >= g[0]) return -1
        }
        return rawUs - shift
    }
}

/** Sums the microphone and the inner sound, without wrapping around on loud parts. */
object Mix {
    private const val KNEE = 28_000f
    private const val HEADROOM = 32_767f - KNEE

    fun into(dst: ShortArray, src: ShortArray, n: Int, dstGain: Float) {
        for (i in 0 until n) {
            val v = dst[i] * dstGain + src[i]
            dst[i] = v.coerceIn(-32768f, 32767f).toInt().toShort()
        }
    }

    /**
     * Mixes [src] into [dst] with soft-knee limiting above ±28000 (~-1.36 dBFS).
     * Signals within ±28000 pass through linearly with zero distortion; loud peaks smoothly saturate
     * toward ±32767 instead of hard-clipping.
     */
    fun softInto(dst: ShortArray, src: ShortArray, n: Int, dstGain: Float = 1f) {
        for (i in 0 until n) {
            val v = dst[i] * dstGain + src[i]
            val out = softLimit(v)
            dst[i] = out.coerceIn(-32768f, 32767f).toInt().toShort()
        }
    }

    internal fun softLimit(v: Float): Float {
        val a = kotlin.math.abs(v)
        if (a <= KNEE) return v
        val over = (a - KNEE) / HEADROOM
        val limited = KNEE + HEADROOM * (over / (1f + over))
        return if (v < 0f) -limited else limited
    }

    fun gain(dst: ShortArray, n: Int, g: Float) {
        if (g == 1f) return
        for (i in 0 until n) dst[i] = (dst[i] * g).coerceIn(-32768f, 32767f).toInt().toShort()
    }
}
