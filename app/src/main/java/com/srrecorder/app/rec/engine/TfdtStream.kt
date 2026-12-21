package com.srrecorder.app.rec.engine

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * Sits between the fragmented MP4 writer and the file. That writer does not say where each piece of
 * the video starts in time; players then add up the length of the pieces, and a small error in the last
 * frame of every piece grows into picture and sound drifting apart over a long recording. Here each
 * piece gets a start time box (tfdt) with the real time of its first sample, so every piece is in sync.
 * The file stays a standard fragmented MP4; offsets that point at the samples are moved to match.
 */
class TfdtStream(private val out: OutputStream) : OutputStream() {
    /** Times (µs) of the samples given to the writer, per track index, in order. */
    val times = HashMap<Int, ArrayDeque<Long>>()
    private val scale = HashMap<Int, Long>()       // track ID -> timescale
    private val index = HashMap<Int, Int>()        // track ID in the file -> track index given to the writer
    /** Which writer track indexes carry sound, in the order they were added. */
    val audioTracks = ArrayList<Int>()
    val videoTracks = ArrayList<Int>()
    private var shift = 0L                         // bytes inserted so far

    private val head = ByteArray(16)
    private var headLen = 0
    private var boxType = ""
    private var boxLeft = 0L                       // bytes of the current box still to come
    private var buffering: ByteArrayOutputStream? = null

    @Synchronized
    fun sample(track: Int, ptsUs: Long) { times.getOrPut(track) { ArrayDeque() }.addLast(ptsUs) }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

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
                } else out.write(head, 0, headLen)
                headLen = 0
                if (boxLeft <= 0L) finishBox()
                continue
            }
            val take = minOf(boxLeft, n.toLong()).toInt()
            val buf = buffering
            if (buf != null) buf.write(b, o, take) else out.write(b, o, take)
            o += take; n -= take; boxLeft -= take
            if (boxLeft == 0L) finishBox()
        }
    }

    private fun finishBox() {
        val buf = buffering ?: return
        buffering = null
        val box = buf.toByteArray()
        when (boxType) {
            "moov" -> { readTracks(box); out.write(box) }
            "moof" -> out.write(patchMoof(box))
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

    private fun patchMoof(moof: ByteArray): ByteArray {
        val trafs = ArrayList<IntArray>() // start, end of each traf
        children(moof, 8, moof.size) { t, s, e -> if (t == "traf") trafs += intArrayOf(s - 8, e) }
        if (trafs.isEmpty()) return moof
        val add = 20 * trafs.size
        shift += add
        val outB = ByteArrayOutputStream(moof.size + add)
        // moof header with the new size
        outB.write(int32(moof.size + add)); outB.write(moof, 4, 4)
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
            var first = -1L
            if (q != null) synchronized(this) { repeat(count) { val v = q.removeFirstOrNull() ?: return@repeat; if (first < 0) first = v } }
            val ts = scale[trackId] ?: 0L
            val base = if (first >= 0 && ts > 0) first * ts / 1_000_000 else 0L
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
        return outB.toByteArray()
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
    private fun int32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
}
