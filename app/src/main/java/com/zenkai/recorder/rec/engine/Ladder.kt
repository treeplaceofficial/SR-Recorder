package com.zenkai.recorder.rec.engine

/**
 * What to try, in order, until the phone's encoder really gives a picture. What an encoder says about itself is
 * only a first sieve: the service starts each rung and goes on to the next when it fails. Free of Android,
 * so it is tested on made-up phones.
 */
object Ladder {
    const val CQ = 0
    const val VBR = 1
    const val CBR = 2
    private const val AVC = "video/avc"
    private const val HEVC = "video/hevc"
    private const val AV1 = "video/av01"

    /** One encoder of the phone, as it describes itself. */
    interface Coder {
        val name: String
        val mime: String
        val hardware: Boolean
        val align: Pair<Int, Int>
        val bitrates: IntRange
        /** Bitrate modes, as Android numbers them. */
        val modes: Set<Int>
        /** The better profile, when the encoder lists it; 0 when not. */
        val profile: Int
        fun size(w: Int, h: Int): Boolean
        /** The highest rate at this size. */
        fun topRate(w: Int, h: Int): Int
        /** The phone can also play such a video. */
        fun decodes(w: Int, h: Int): Boolean
    }

    /** [bitrate] 0 is the optimal amount for the size, -1 the most the encoder takes. [mode] 0 VBR, 1 CBR, 2 CQ. */
    data class Want(val mime: String, val w: Int, val h: Int, val fps: Int, val bitrate: Int, val mode: Int, val keySec: Int)

    private fun even(v: Int) = maxOf(2, v and 1.inv())

    /** The largest size of the same shape, not above [w]×[h], that the encoder takes; and the rate it says it holds there. */
    private fun fit(c: Coder, w: Int, h: Int, fps: Int): Triple<Int, Int, Int>? {
        var slow: Triple<Int, Int, Int>? = null
        for (step in 0..18) {
            val k = 1 - step * 0.05
            val a = Geometry.align(even((w * k).toInt()), c.align.first)
            val b = Geometry.align(even((h * k).toInt()), c.align.second)
            if (a % 2 != 0 || b % 2 != 0 || !c.size(a, b) || !c.decodes(a, b)) continue
            val top = c.topRate(a, b)
            if (top >= fps) return Triple(a, b, fps)
            // Better a somewhat lower rate than a much smaller picture.
            if (top >= 24 && top >= fps / 2) return Triple(a, b, top)
            if (slow == null && top >= 15) slow = Triple(a, b, top)
        }
        return slow
    }

    private fun make(c: Coder, q: Want): Pick? {
        val (w, h, fps) = fit(c, q.w, q.h, q.fps) ?: return null
        val br = (when {
            q.bitrate > 0 -> q.bitrate
            q.bitrate < 0 -> c.bitrates.last
            else -> Geometry.autoBitrate(w, h, fps, c.mime != AVC)
        }).coerceIn(c.bitrates.first, c.bitrates.last)
        val mode = (when (q.mode) { 1 -> CBR; 2 -> CQ; else -> VBR }).let { if (it in c.modes) it else VBR }
        return Pick(c.name, c.mime, w, h, fps, br, mode, c.profile, q.keySec.coerceIn(1, 10))
    }

    fun rungs(q: Want, coders: List<Coder>): List<Pick> {
        // AV1 only from a hardware encoder: a software one cannot keep up with a screen.
        val all = coders.filter { it.mime != AV1 || it.hardware }.sortedByDescending { it.hardware }
        fun of(mime: String) = all.filter { it.mime == mime }
        val out = ArrayList<Pick>()
        fun add(p: Pick?) { if (p != null && p !in out) out += p }

        val order = when (q.mime) { AV1 -> listOf(AV1, HEVC, AVC); HEVC -> listOf(HEVC, AVC); else -> listOf(AVC) }
        // 1. As chosen.
        val top = order.firstNotNullOfOrNull { m -> of(m).firstNotNullOfOrNull { make(it, q) } } ?: return out
        out += top
        val calm = q.copy(fps = minOf(30, q.fps))
        // 2. The same encoder without extras, at 30.
        add(all.first { it.name == top.codec && it.mime == top.mime }.let { make(it, calm) }?.copy(profile = 0, mode = if (VBR in all.first { c -> c.name == top.codec }.modes) VBR else top.mode))
        // 3. H.264, which every phone has.
        val avc = of(AVC)
        val best = avc.firstOrNull { it.hardware } ?: avc.firstOrNull()
        if (best != null) {
            if (top.mime != AVC) add(make(best, calm)?.copy(profile = 0))
            // 4. Smaller and smaller, the same shape.
            val long = maxOf(q.w, q.h)
            fun side(s: Int): Pair<Int, Int> { val k = s.toDouble() / long; return even((q.w * k).toInt()) to even((q.h * k).toInt()) }
            for (s in listOf(1920, 1600, 1280, 1024, 800)) if (s < long) {
                val (w, h) = side(s)
                add(make(best, calm.copy(w = w, h = h, bitrate = if (q.bitrate > 0) q.bitrate else 0))?.copy(profile = 0))
            }
            // 5 and 6. What nothing refuses: small, slow, few bits; then the software encoder.
            val (w, h) = side(minOf(720, long))
            val least = calm.copy(w = w, h = h, bitrate = 2_000_000, mode = 0)
            add(make(best, least)?.copy(profile = 0))
            avc.firstOrNull { !it.hardware }?.let { add(make(it, least)?.copy(profile = 0)) }
        }
        return out
    }

    /** True when the codec name identifies a software encoder rather than hardware acceleration. */
    fun isSoftwareCodec(name: String): Boolean =
        name.startsWith("OMX.google.") || name.startsWith("c2.android.") || name.contains("sw", ignoreCase = true)

    /** True when [actual] lowers resolution, FPS, or drops to software encoding compared to [wanted]. */
    fun isQualityDowngrade(wanted: Pick, actual: Pick): Boolean =
        actual.w < wanted.w || actual.h < wanted.h || actual.fps < wanted.fps || (!isSoftwareCodec(wanted.codec) && isSoftwareCodec(actual.codec))

    /**
     * Filters [rungs] according to user policy: when [allowQualityDowngrade] is false, keeps only
     * rung 0 and same-quality fallbacks (e.g. dropping profile or switching bitrate mode) without
     * silently lowering resolution, FPS, or falling back to a software encoder.
     */
    fun safeRungs(q: Want, coders: List<Coder>, allowQualityDowngrade: Boolean): List<Pick> {
        val all = rungs(q, coders)
        if (allowQualityDowngrade || all.size <= 1) return all
        val top = all.first()
        return all.filterIndexed { idx, pick -> idx == 0 || !isQualityDowngrade(top, pick) }
    }

    /** Not more than three restarts in half a minute: then the phone cannot go on. */
    class Restarts {
        private val at = ArrayDeque<Long>()
        fun allow(nowMs: Long): Boolean {
            while (at.isNotEmpty() && nowMs - at.first() > 30_000) at.removeFirst()
            if (at.size >= 3) return false
            at.addLast(nowMs)
            return true
        }
    }
}
