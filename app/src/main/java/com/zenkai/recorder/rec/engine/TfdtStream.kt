package com.zenkai.recorder.rec.engine

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * Sits between the fragmented MP4 writer and the file, and makes every piece of the video keep exact time.
 *
 * The writer guesses how long the last frame of each piece lasts, and it writes no start time for a piece.
 * Players that add up the frame lengths (Android's own reader among them, and so the conversion to an
 * ordinary MP4) then drift: a still screen gives a long last frame, and its guess can be off by seconds.
 *
 * Here, from the real time of every sample (given by [sample]):
 * - each piece gets a start time box (tfdt) with the real time of its first sample;
 * - every frame length inside the piece is rewritten to the real gap to the next frame;
 * - the last frame gets a short provisional length, and when the next piece comes its true length
 *   is written back into the file through [patch].
 * The file stays a standard fragmented MP4; offsets that point at the samples are moved to match.
 */
class TfdtStream(private val out: OutputStream, private val patch: ((Long, ByteArray) -> Unit)? = null) : OutputStream() {
    /** Times (µs) of the samples given to the writer, per track index, in order. */
    val times = HashMap<Int, ArrayDeque<Long>>()
    private val scale = HashMap<Int, Long>()       // track ID -> timescale
    private val index = HashMap<Int, Int>()        // track ID in the file -> track index given to the writer
    /** Which writer track indexes carry sound, in the order they were added. */
    val audioTracks = ArrayList<Int>()
    val videoTracks = ArrayList<Int>()
    private var shift = 0L                         // bytes inserted so far
    private var written = 0L                       // bytes passed on to the file

    /** Per track ID: where the last frame length of the previous piece is in the file, and that frame's time (ticks). */
    private val open = HashMap<Int, Pair<Long, Long>>()
    /** Per track ID: a typical frame length (ticks), for the provisional last one. */
    private val typical = HashMap<Int, Long>()

    private val head = ByteArray(16)
    private var headLen = 0
    private var boxType = ""
    private var boxLeft = 0L                       // bytes of the current box still to come
    private var buffering: ByteArrayOutputStream? = null

    @Synchronized
    fun sample(track: Int, ptsUs: Long) { times.getOrPut(track) { ArrayDeque() }.addLast(ptsUs) }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    private fun pass(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); written += len }

    @Synchronized
    override fun write(b: ByteArray, off: Int, len: Int) {
        var o = off
        var n = len
        while (n > 0) {
            if (boxLeft == 0L) {
                // Collect a box header.
                val need = (if (headLen >= 8 && be32(head, 0) == 1L) 16 else 8) - headLen
                val take = minOf(need, n)
                System.arraycopy(b, o, head, headLen, take)
                headLen += take; o += take; n -= take
                if (headLen < 8) continue
                if (be32(head, 0) == 1L && headLen < 16) continue
                val size = if (be32(head, 0) == 1L) be64(head, 8) else be32(head, 0)
                boxType = String(head, 4, 4, Charsets.US_ASCII)
                boxLeft = size - headLen
                if (boxType == "moov" || boxType == "moof") {
                    buffering = ByteArrayOutputStream(maxOf(64, size.toInt())).also { it.write(head, 0, headLen) }
                } else pass(head, 0, headLen)
                headLen = 0
                if (boxLeft <= 0L) finishBox()
                continue
            }
            val take = minOf(boxLeft, n.toLong()).toInt()
            val buf = buffering
            if (buf != null) buf.write(b, o, take) else pass(b, o, take)
            o += take; n -= take; boxLeft -= take
            if (boxLeft == 0L) finishBox()
        }
    }

    private fun finishBox() {
        val buf = buffering ?: return
        buffering = null
        val box = buf.toByteArray()
        when (boxType) {
            "moov" -> { readTracks(box); pass(box, 0, box.size) }
            "moof" -> { val m = patchMoof(box); pass(m, 0, m.size) }
        }
    }

    /** Which track ID has which timescale, and the order of the tracks. */
    private fun readTracks(moov: ByteArray) {
        // The writer may put the tracks in another order than they were added: match them by kind.
        var a = 0
        var v = 0
        children(moov, 8, moov.size) { t, s, e ->
            if (t == "trak") {
                var id = -1
                var ts = 0L
                var sound = false
                children(moov, s, e) { t2, s2, e2 ->
                    if (t2 == "tkhd") id = be32(moov, s2 + if (moov[s2].toInt() == 1) 20 else 12).toInt()
                    if (t2 == "mdia") children(moov, s2, e2) { t3, s3, _ ->
                        if (t3 == "mdhd") ts = be32(moov, s3 + if (moov[s3].toInt() == 1) 20 else 12)
                        if (t3 == "hdlr") sound = String(moov, s3 + 8, 4, Charsets.US_ASCII) == "soun"
                    }
                }
                if (id >= 0) {
                    scale[id] = ts
                    val mine = if (sound) audioTracks.getOrNull(a++) else videoTracks.getOrNull(v++)
                    if (mine != null) index[id] = mine
                }
            }
        }
    }

    private fun ticks(us: Long, ts: Long) = us * ts / 1_000_000

    private fun patchMoof(moof: ByteArray): ByteArray {
        val trafs = ArrayList<IntArray>() // start, end of each traf
        children(moof, 8, moof.size) { t, s, e -> if (t == "traf") trafs += intArrayOf(s - 8, e) }
        if (trafs.isEmpty()) return moof
        val add = 20 * trafs.size
        shift += add
        val outB = ByteArrayOutputStream(moof.size + add)
        // moof header with the new size
        outB.write(int32(moof.size + add)); outB.write(moof, 4, 4)
        // What each traf needs once its place in the new moof is known.
        data class Fix(val trackId: Int, val times: LongArray, val ts: Long)
        val fixes = ArrayList<Fix>()
        var p = 8
        for (tr in trafs) {
            outB.write(moof, p, tr[0] - p) // anything before the traf (mfhd)
            val s = tr[0]; val e = tr[1]
            var trackId = -1
            var count = 0
            var tfhdEnd = -1
            children(moof, s + 8, e) { t, cs, ce ->
                if (t == "tfhd") {
                    trackId = be32(moof, cs + 4).toInt()
                    tfhdEnd = ce
                    // base data offset (flag 0x1): absolute, so it moves with what was inserted.
                    if (be32(moof, cs) and 0x1L != 0L) putBe64(moof, cs + 8, be64(moof, cs + 8) + shift)
                }
                if (t == "trun") count = be32(moof, cs + 4).toInt()
            }
            val idx = index[trackId]
            val q = if (idx != null) times[idx] else null
            val got = ArrayList<Long>(count)
            if (q != null) synchronized(this) { repeat(count) { q.removeFirstOrNull()?.let(got::add) } }
            val ts = scale[trackId] ?: 0L
            val base = if (got.isNotEmpty() && ts > 0) ticks(got[0], ts) else 0L
            if (got.size == count && ts > 0) fixes += Fix(trackId, got.toLongArray(), ts)
            outB.write(int32(e - s + 20)); outB.write(moof, s + 4, 4)
            if (tfhdEnd > 0) {
                outB.write(moof, s + 8, tfhdEnd - (s + 8))
                outB.write(tfdt(base))
                outB.write(moof, tfhdEnd, e - tfhdEnd)
            } else {
                outB.write(tfdt(base)); outB.write(moof, s + 8, e - (s + 8))
            }
            p = e
        }
        outB.write(moof, p, moof.size - p)
        val res = outB.toByteArray()
        durations(res, fixes.associateBy { it.trackId }.mapValues { it.value.times to it.value.ts })
        return res
    }

    /**
     * Rewrites the frame lengths of each trun in the new [moof] from the real times, writes back the true
     * length of the previous piece's last frame, and notes where this piece's last length is.
     */
    private fun durations(moof: ByteArray, real: Map<Int, Pair<LongArray, Long>>) {
        children(moof, 8, moof.size) { t, s, e ->
            if (t != "traf") return@children
            var trackId = -1
            children(moof, s, e) { t2, s2, _ -> if (t2 == "tfhd") trackId = be32(moof, s2 + 4).toInt() }
            val (pts, ts) = real[trackId] ?: return@children
            children(moof, s, e) { t2, s2, _ ->
                if (t2 != "trun") return@children
                val flags = be32(moof, s2).toInt() and 0xFFFFFF
                if (flags and 0x100 == 0) return@children // no per-frame lengths: nothing to fix
                val count = be32(moof, s2 + 4).toInt()
                if (count != pts.size || count == 0) return@children
                var at = s2 + 8
                if (flags and 0x1 != 0) at += 4
                if (flags and 0x4 != 0) at += 4
                val entry = 4 * listOf(0x100, 0x200, 0x400, 0x800).count { flags and it != 0 }
                val tk = LongArray(count) { ticks(pts[it], ts) }
                // The previous piece's last frame lasts until this piece's first.
                open[trackId]?.let { (pos, lastTick) ->
                    val d = (tk[0] - lastTick).coerceIn(1, 0xFFFFFFFFL)
                    runCatching { out.flush(); patch?.invoke(pos, int32(d.toInt())) }
                }
                var sum = 0L
                for (k in 0 until count - 1) {
                    val d = (tk[k + 1] - tk[k]).coerceIn(1, 0xFFFFFFFFL)
                    putBe32(moof, at + k * entry, d)
                    sum += d
                }
                if (count > 1) typical[trackId] = (sum / (count - 1)).coerceAtLeast(1)
                // Until the next piece says otherwise: a typical length (a sudden stop leaves a sane end).
                val guess = typical[trackId] ?: (ts / 30).coerceAtLeast(1)
                val lastAt = at + (count - 1) * entry
                putBe32(moof, lastAt, guess)
                open[trackId] = (written + lastAt) to tk[count - 1]
            }
        }
    }

    private fun tfdt(t: Long): ByteArray = ByteBuffer.allocate(20).putInt(20).put("tfdt".toByteArray(Charsets.US_ASCII)).putInt(0x01000000).putLong(t).array()

    override fun flush() = synchronized(this) { out.flush() }
    override fun close() = synchronized(this) { out.close() }

    private fun children(b: ByteArray, from: Int, to: Int, f: (String, Int, Int) -> Unit) {
        var p = from
        while (p + 8 <= to) {
            val size = be32(b, p).toInt()
            if (size < 8 || p + size > to) return
            f(String(b, p + 4, 4, Charsets.US_ASCII), p + 8, p + size)
            p += size
        }
    }

    private fun be32(b: ByteArray, at: Int): Long =
        ((b[at].toLong() and 0xFF) shl 24) or ((b[at + 1].toLong() and 0xFF) shl 16) or ((b[at + 2].toLong() and 0xFF) shl 8) or (b[at + 3].toLong() and 0xFF)

    private fun be64(b: ByteArray, at: Int): Long = (be32(b, at) shl 32) or be32(b, at + 4)
    private fun putBe64(b: ByteArray, at: Int, v: Long) { for (i in 0 until 8) b[at + i] = (v ushr (56 - 8 * i)).toByte() }
    private fun putBe32(b: ByteArray, at: Int, v: Long) { for (i in 0 until 4) b[at + i] = (v ushr (24 - 8 * i)).toByte() }
    private fun int32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
}
