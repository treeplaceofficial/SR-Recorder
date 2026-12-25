package com.zenkai.recorder.rec.engine

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * One sound source laid onto the common time line, counted in frames. Each piece carries the time it was heard:
 * - a small steady difference (the source's clock runs a little fast or slow) is evened out by stretching the
 *   sound by at most two parts in a thousand, which nobody hears;
 * - more than 40 ms means the source stood still or skipped: then there is silence, or the double part goes.
 */
class AudioLine(rate: Int, private val ch: Int) {
    companion object {
        /**
         * Where to go on from when the sound encoder has fallen behind: the place itself, or, when more than a second
         * and a half is missing (the line soon forgets it), half a second before [now]. The rest is a gap, and the sound
         * stays with the picture.
         */
        fun catchUp(out: Long, now: Long, rate: Int): Long = if (now - out > rate * 3L / 2) now - rate / 2 else out
    }

    private val cap = rate * 2
    private val ring = ShortArray(cap * ch)
    private val far = rate / 25
    private val begin = rate / 200.0
    private val enough = rate / 1000.0

    /** The frames kept: from [start] up to [end]. */
    private var start = 0L
    var end = -1L
        private set
    private var off = 0.0
    private var correcting = false

    /** [n] frames of [pcm], the first one heard at frame [at] of the time line. */
    fun push(pcm: ShortArray, n: Int, at: Long) {
        if (n <= 0) return
        if (end < 0) { start = at; end = at }
        val e = at - end
        if (abs(e) > far) {
            off = 0.0; correcting = false
            if (e > 0) {
                if (e >= cap) { start = at; end = at } else silence(e.toInt())
                add(pcm, 0, n)
            } else {
                val skip = -e
                if (skip < n) add(pcm, skip.toInt(), n - skip.toInt())
            }
            return
        }
        // One time stamp jumps about; what matters is where they lie on average.
        off += (e - off) * 0.05
        if (abs(off) > begin) correcting = true else if (abs(off) < enough) correcting = false
        val fix = if (correcting) (off * 0.1).coerceIn(-n / 500.0, n / 500.0).let { if (abs(it) < 1) (if (it > 0) 1 else -1) else it.roundToInt() } else 0
        if (fix == 0 || n < 128) add(pcm, 0, n) else { stretch(pcm, n, n + fix); off -= fix }
    }

    private fun room(n: Int) { if (end + n - start > cap) start = end + n - cap }

    private fun silence(n: Int) {
        room(n)
        for (i in 0 until n) { val p = ((end + i) % cap).toInt() * ch; for (c in 0 until ch) ring[p + c] = 0 }
        end += n
    }

    private fun add(pcm: ShortArray, from: Int, n: Int) {
        room(n)
        var i = 0
        while (i < n) {
            val p = ((end + i) % cap).toInt()
            val k = minOf(n - i, cap - p)
            System.arraycopy(pcm, (from + i) * ch, ring, p * ch, k * ch)
            i += k
        }
        end += n
    }

    /** The same sound in [m] frames instead of [n]; both edges stay where they are, so pieces join without a click. */
    private fun stretch(pcm: ShortArray, n: Int, m: Int) {
        room(m)
        val k = n.toDouble() / m
        for (i in 0 until m) {
            val x = i * k
            val a = x.toInt().coerceAtMost(n - 1)
            val b = minOf(a + 1, n - 1)
            val f = x - a
            val p = ((end + i) % cap).toInt() * ch
            for (c in 0 until ch) ring[p + c] = (pcm[a * ch + c] * (1 - f) + pcm[b * ch + c] * f).roundToInt().toShort()
        }
        end += m
    }

    /** Copies [n] frames from frame [from] of the time line into [out]; what is not there is silence. */
    fun take(from: Long, n: Int, out: ShortArray) {
        java.util.Arrays.fill(out, 0, n * ch, 0)
        var i = maxOf(from, start)
        val to = minOf(from + n, end)
        while (i < to) {
            val p = (i % cap).toInt()
            val k = minOf(to - i, (cap - p).toLong()).toInt()
            System.arraycopy(ring, p * ch, out, ((i - from) * ch).toInt(), k * ch)
            i += k
        }
    }
}
