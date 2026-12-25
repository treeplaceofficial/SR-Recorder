package com.zenkai.recorder.rec.engine

import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Which frame rates make sense on a screen. Free of Android, so it is tested on made-up screens. */
object Rates {
    /** The usual rates of video; the screen's own ones are added in their place. */
    val USUAL = listOf(15, 24, 25, 30, 48, 50, 60, 72, 90, 96, 100, 120, 144, 160, 165, 180, 240)

    enum class Why { OK, ENCODER, SCREEN }
    data class Row(val fps: Int, val why: Why)

    /**
     * The most new frames a second this screen gives: its fastest mode, or what was measured on it
     * when that is clearly more (a screen that was sped up without Android knowing).
     */
    fun ceiling(modes: List<Float>, measured: Int): Int {
        val told = modes.maxOfOrNull { it.roundToInt() }?.takeIf { it > 0 } ?: 60
        return if (measured >= told + 2) measured else told
    }

    /** The rate of a screen from the times of its frames, ns; the usual gap counts, so a late frame changes nothing. 0 = too few. */
    fun measured(times: List<Long>): Int {
        val gaps = times.zipWithNext { a, b -> b - a }.filter { it > 0 }.sorted()
        if (gaps.size < 20) return 0
        return (1e9 / gaps[gaps.size / 2]).roundToInt()
    }

    /** What can be chosen, best first; then what the encoder does not hold; then what the screen does not give. */
    fun list(modes: List<Float>, measured: Int, encoderMax: Int): List<Row> {
        val top = ceiling(modes, measured)
        val all = (USUAL + modes.map { it.roundToInt() } + top).filter { it > 0 }.distinct().sorted()
        val (inside, screen) = all.partition { it <= top }
        val (ok, enc) = inside.partition { it <= encoderMax }
        return ok.sortedDescending().map { Row(it, Why.OK) } + enc.map { Row(it, Why.ENCODER) } + screen.map { Row(it, Why.SCREEN) }
    }
}

/**
 * Puts frames onto an even time grid: each frame gets the time of its own slot, and no two frames share one,
 * so neighbours are never closer than one slot. Times in microseconds of recorded time.
 */
class TimeGrid(val fps: Int) {
    private var last = -1L

    fun slot(tUs: Long): Long = (tUs.toDouble() * fps / 1_000_000).roundToLong()
    fun time(slot: Long): Long = (slot * 1_000_000.0 / fps).roundToLong()

    /** How many slots the last frame was moved past its own: grows only if more frames come than the rate allows. */
    var lag = 0L
        private set

    /** The time this frame gets; a taken slot sends it to the next one. */
    fun place(tUs: Long): Long {
        val own = slot(tUs)
        val s = maxOf(own, last + 1)
        lag = s - own
        last = s
        return time(s)
    }

    /** Whether to let this frame in at all: the ones that would only pile up are refused. Takes the slot when it does. */
    fun admit(tUs: Long): Boolean {
        val own = slot(tUs)
        if (own < last) return false
        last = maxOf(own, last + 1)
        return true
    }

    /** The time of the slot the last frame took. */
    val now get() = time(last)
}

/**
 * The strict grid: every slot gets a picture. A new screen frame takes its own slot, a taken slot skips it,
 * an empty slot repeats the picture before. Slots are filled a little behind the clock, so a frame that is
 * on its way still finds its own.
 */
class Pacer(val fps: Int) {
    /** A frame reaches us a moment after it was shown: the timer leaves it this much room. */
    private val room = maxOf(2, Math.ceil(fps * 0.06).toInt())
    /** Slots left empty because the encoder was more than a second behind. */
    var missed = 0L
        private set

    private var last = -1L
    private var begun = false

    private fun slot(tUs: Long): Long = (tUs.toDouble() * fps / 1_000_000).roundToLong()
    fun time(slot: Long): Long = (slot * 1_000_000.0 / fps).roundToLong()

    private inline fun fill(to: Long, repeat: (Long) -> Unit) {
        if (to - last > fps) { missed += to - fps - last; last = to - fps }
        while (last < to) repeat(++last)
    }

    /** Before a new picture, expected to be of the time [aboutUs], replaces the old one: the slots before it get the old one. */
    fun before(aboutUs: Long, repeat: (Long) -> Unit) { if (begun) fill(slot(aboutUs) - 2, repeat) }

    /** A new picture of the time [tUs]. */
    fun frame(tUs: Long, repeat: (Long) -> Unit, fresh: (Long) -> Unit) {
        val s = maxOf(0, slot(tUs))
        if (!begun) { begun = true; last = s - 1 }
        if (s <= last) return
        fill(s - 1, repeat)
        last = s
        fresh(s)
    }

    /** By the clock, when no new picture comes. */
    fun tick(nowUs: Long, repeat: (Long) -> Unit) { if (begun) fill(slot(nowUs) - room, repeat) }

    /** At the end: up to the last moment recorded. */
    fun finish(endUs: Long, repeat: (Long) -> Unit) { if (begun) fill(slot(endUs) - 1, repeat) }
}

/** Tells the screen's new pictures from the ones the encoder repeats itself: 100 ms after the last, ten times at most. */
class Repeats {
    private var last = Long.MIN_VALUE
    private var row = 0

    fun fresh(tUs: Long): Boolean {
        val gap = if (last == Long.MIN_VALUE) 0 else tUs - last
        last = tUs
        row = if (gap in 95_000..106_000) row + 1 else 0
        return row == 0 || row > 10
    }
}

/**
 * Counts the new screen frames in each second of the recording by the frames' own times,
 * so the number shown is never above the chosen rate. It counts the whole screen, not one app.
 */
class FpsMeter(private val fps: Int) {
    class Summary(val avg: Double, val min: Int, val usual: Int, val near30: Int, val near60: Int, val near90: Int, val near120: Int, val above: Int, val repeats: Double)

    private val seconds = HashMap<Long, Int>()
    private var total = 0L
    private var repeated = 0L

    @Synchronized fun frame(tUs: Long, fresh: Boolean) {
        total++
        if (!fresh) { repeated++; return }
        val s = (tUs + 500) / 1_000_000
        seconds[s] = (seconds[s] ?: 0) + 1
    }

    /** New frames in the last whole second before [nowUs]. */
    @Synchronized fun live(nowUs: Long): Int {
        // The encoder hands frames out a moment late: the second just ended may still be filling.
        val s = (nowUs - 150_000) / 1_000_000 - 1
        return minOf(seconds[s] ?: 0, fps)
    }

    /** The share of repeated frames, %. */
    val repeats: Double @Synchronized get() = if (total == 0L) 0.0 else repeated * 100.0 / total

    @Synchronized fun summary(endUs: Long): Summary {
        // Only whole seconds tell a rate.
        val n = List((endUs / 1_000_000).toInt().coerceIn(0, 100_000)) { minOf(seconds[it.toLong()] ?: 0, fps) }
        if (n.isEmpty()) return Summary(0.0, 0, 0, 0, 0, 0, 0, 0, repeats)
        // While the screen stands still there is nothing to measure.
        val moving = n.filter { it > 12 }.ifEmpty { n }
        fun share(r: IntRange) = (moving.count { it in r } * 100.0 / moving.size).roundToInt()
        return Summary(n.average(), n.min(), moving.sorted()[moving.size / 2],
            share(0..44), share(45..74), share(75..104), share(105..134), share(135..10_000), repeats)
    }
}
