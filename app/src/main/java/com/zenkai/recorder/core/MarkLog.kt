package com.zenkai.recorder.core

/**
 * The moments marked during a recording that may go into several files (a turn, a size limit, an encoder that failed).
 * Times are recorded time, ms, pauses left out; each file gets its marks counted from its own beginning.
 */
class MarkLog {
    private val open = ArrayList<Long>()
    private var last = Long.MIN_VALUE / 2
    private var from = 0L

    /** All marks of the recording. */
    var total = 0
        private set

    /** False when the mark is the same moment as the one before. */
    fun add(t: Long): Boolean {
        if (t - last < 1500) return false
        last = t; open += t; total++
        return true
    }

    fun inFile(t: Long): Long = t - from

    /** The file ends at [now]: its marks. The next one begins here. */
    fun part(now: Long): List<Long> = open.map { it - from }.filter { it >= 0 }.also { open.clear(); from = now }
}
