package com.zenkai.recorder

import com.zenkai.recorder.rec.engine.TfdtStream
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class TfdtStreamTest {
    private fun box(type: String, vararg parts: ByteArray): ByteArray {
        val body = parts.fold(ByteArray(0)) { a, b -> a + b }
        return ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray()).put(body).array()
    }
    private fun full(ver: Int, flags: Int, rest: ByteArray) = ByteBuffer.allocate(4 + rest.size).putInt((ver shl 24) or flags).put(rest).array()
    private fun i32(v: Int) = ByteBuffer.allocate(4).putInt(v).array()
    private fun i64(v: Long) = ByteBuffer.allocate(8).putLong(v).array()

    private fun trak(id: Int, scale: Int, kind: String) = box("trak",
        box("tkhd", full(0, 0, i32(0) + i32(0) + i32(id) + i32(0) + i32(0))),
        box("mdia", box("mdhd", full(0, 0, i32(0) + i32(0) + i32(scale) + i32(0))), box("hdlr", full(0, 0, i32(0) + kind.toByteArray() + ByteArray(12)))),
    )

    /** A traf whose trun has per-sample length, size and flags (as the Media3 writer writes), each length [guess]. */
    private fun traf(id: Int, base: Long, count: Int, guess: Int) = box("traf",
        box("tfhd", full(0, 1, i32(id) + i64(base))),
        box("trun", full(1, 0x701, i32(count) + i32(100) + (0 until count).fold(ByteArray(0)) { a, _ -> a + i32(guess) + i32(10) + i32(0) })),
    )

    private fun be32(b: ByteArray, at: Int) = ByteBuffer.wrap(b, at, 4).int
    private fun be64(b: ByteArray, at: Int) = ByteBuffer.wrap(b, at, 8).long

    @Test
    fun exactTimesAndLengths() {
        val sink = ByteArrayOutputStream()
        val patches = ArrayList<Pair<Long, Int>>()
        val s = TfdtStream(sink) { pos, b -> patches += pos to ByteBuffer.wrap(b).int }
        // writer index 0 = video (90 kHz), 1 = audio (48 kHz); the file lists audio first (ID 1) as Media3 does
        s.videoTracks += 0; s.audioTracks += 1
        listOf(0L, 100_000L, 2_100_000L).forEach { s.sample(0, it) }   // a still screen: a long gap
        listOf(0L, 21_333L).forEach { s.sample(1, it) }
        listOf(10_000_000L, 10_100_000L).forEach { s.sample(0, it) }   // next piece starts at 10 s
        val ftyp = box("ftyp", "isom".toByteArray())
        val moov = box("moov", trak(1, 48_000, "soun"), trak(2, 90_000, "vide"))
        val moof1 = box("moof", box("mfhd", full(0, 0, i32(1))), traf(2, 1000, 3, 777), traf(1, 1000, 2, 1024))
        val mdat = box("mdat", ByteArray(50))
        val moof2 = box("moof", box("mfhd", full(0, 0, i32(2))), traf(2, 2000, 2, 777))
        val all = ftyp + moov + moof1 + mdat + moof2 + mdat
        // Written in odd pieces, as a writer may do.
        var p = 0
        val cuts = intArrayOf(3, 11, 40, 7, 200, 1, 999)
        var k = 0
        while (p < all.size) { val n = minOf(cuts[k++ % cuts.size], all.size - p); s.write(all, p, n); p += n }
        s.flush()
        val out = sink.toByteArray()
        assertEquals(all.size + 20 * 3, out.size)
        val m1 = ftyp.size + moov.size
        assertEquals(moof1.size + 40, be32(out, m1))
        // first traf (video): mfhd (16) then traf; inside: tfhd (24), tfdt (20), trun
        val t1 = m1 + 8 + 16
        assertEquals("tfdt", String(out, t1 + 8 + 24 + 4, 4))
        assertEquals(0L, be64(out, t1 + 8 + 24 + 12))
        // base offset moved by what was inserted so far (40)
        assertEquals(1040L, be64(out, t1 + 8 + 8 + 4 + 4))
        // trun: header 8 + flags 4 + count 4 + data offset 4, then entries of 12
        val run1 = t1 + 8 + 24 + 20 + 8 + 4 + 4 + 4
        assertEquals(9000, be32(out, run1))            // 0.1 s at 90 kHz
        assertEquals(180000, be32(out, run1 + 12))     // 2 s: the real gap, not the writer's guess
        val lastPos = (run1 + 24).toLong()
        // second moof: video starts at 10 s = 900000 ticks, base moved by 60
        val m2 = m1 + moof1.size + 40 + mdat.size
        val t3 = m2 + 8 + 16
        assertEquals(900000L, be64(out, t3 + 8 + 24 + 12))
        assertEquals(2060L, be64(out, t3 + 8 + 8 + 4 + 4))
        // The first piece's last video frame (at 2.1 s) truly lasts until 10 s: 7.9 s = 711000 ticks, written back.
        assertEquals(listOf(lastPos to 711000), patches)
    }
}
