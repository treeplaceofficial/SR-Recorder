package com.zenkai.recorder.rec.engine

/**
 * Lowers the bitrate a little before the phone gets hot, and gives it back when it has cooled down.
 * The frame rate and the size stay as they are.
 */
class Heat {
    private var level = 0
    private var changed = Long.MIN_VALUE / 2
    private var coolSince = -1L

    /** The part of the chosen bitrate to use now. */
    val share get() = Math.pow(0.8, level.toDouble())

    /**
     * Once a second. [status] is Android's thermal status (3 = severe); [room] its forecast for the next seconds,
     * where 1.0 is severe heat, NaN when the phone gives none. True when [share] has changed.
     */
    fun look(nowMs: Long, status: Int, room: Float): Boolean {
        val hot = status >= 3 || (!room.isNaN() && room >= 0.95f)
        val cool = status <= 1 && (room.isNaN() || room < 0.85f)
        if (!cool) coolSince = -1 else if (coolSince < 0) coolSince = nowMs
        if (hot && level < 5 && nowMs - changed >= 15_000) { level++; changed = nowMs; return true }
        if (cool && level > 0 && nowMs - coolSince >= 60_000 && nowMs - changed >= 30_000) { level--; changed = nowMs; return true }
        return false
    }
}
