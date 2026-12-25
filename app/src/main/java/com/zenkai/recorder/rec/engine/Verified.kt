package com.zenkai.recorder.rec.engine

/** What the phone check found: how many frames a second each encoder really made at each size. Free of Android. */
class Verified(val runs: List<Run>) {
    /** [fps] 0: it did not start. */
    data class Run(val mime: String, val w: Int, val h: Int, val fps: Int)
    data class Step(val mime: String, val short: Int, val fps: Int)
    enum class Mark { OK, NO, UNKNOWN }

    fun text() = runs.joinToString(";") { "${it.mime}:${it.w}:${it.h}:${it.fps}" }

    /** The tested run that says something about this size: the same one, or the nearest larger one. */
    private fun about(mime: String, w: Int, h: Int): Run? = runs.filter { it.mime == mime && it.w.toLong() * it.h >= w.toLong() * h * 98 / 100 }.minByOrNull { it.w.toLong() * it.h }

    private fun holds(r: Run, fps: Int) = r.fps >= fps * 0.95

    fun mark(mime: String, w: Int, h: Int, fps: Int): Mark {
        val r = about(mime, w, h) ?: return Mark.UNKNOWN
        return if (holds(r, fps)) Mark.OK else Mark.NO
    }

    /** The highest of [rates] that holds at this size; null when nothing is known. */
    fun top(mime: String, w: Int, h: Int, rates: List<Int>): Int? {
        val r = about(mime, w, h) ?: return null
        return rates.sortedDescending().firstOrNull { holds(r, it) }
    }

    /** The step that is sure to hold: H.264 (it opens everywhere), with a good reserve of speed, the largest such size. */
    fun steady(): Step? {
        val avc = runs.filter { it.mime == "video/avc" && it.fps > 0 }.ifEmpty { runs.filter { it.fps > 0 } }.sortedByDescending { it.w.toLong() * it.h }
        for (fps in listOf(60, 30)) avc.firstOrNull { it.fps >= fps * 1.5 }?.let { return Step(it.mime, minOf(it.w, it.h), fps) }
        return avc.lastOrNull()?.let { Step(it.mime, minOf(it.w, it.h), 30) }
    }

    companion object {
        fun parse(s: String) = Verified(s.split(';').mapNotNull { r ->
            val p = r.split(':')
            if (p.size != 4) null else Run(p[0], p[1].toIntOrNull() ?: return@mapNotNull null, p[2].toIntOrNull() ?: return@mapNotNull null, p[3].toIntOrNull() ?: return@mapNotNull null)
        })
    }
}
