package com.srrecorder.app

import com.srrecorder.app.rec.engine.TfdtStream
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

    private fun traf(id: Int, base: Long, count: Int) = box("traf",
        box("tfhd", full(0, 1, i32(id) + i64(base))),
        box("trun", full(1, 0x701, i32(count) + i32(100))),
    )

    @Test
    fun insertsStartTimesAndMovesOffsets() {
        val sink = ByteArrayOutputStream()
        val s = TfdtStream(sink)
        s.videoTracks += 0; s.audioTracks += 1
        // track index 0 = video (90 kHz), 1 = audio (48 kHz)
        listOf(0L, 33_333L, 66_666L).forEach { s.sample(0, it) }
        listOf(0L, 21_333L).forEach { s.sample(1, it) }
        listOf(100_000L).forEach { s.sample(0, it) }
        val ftyp = box("ftyp", "isom".toByteArray())
        val moov = box("moov", trak(1, 48_000, "soun"), trak(2, 90_000, "vide"))
        val moof1 = box("moof", box("mfhd", full(0, 0, i32(1))), traf(2, 1000, 3), traf(1, 1000, 2))
        val mdat = box("mdat", ByteArray(50))
        val moof2 = box("moof", box("mfhd", full(0, 0, i32(2))), traf(2, 2000, 1))
        val all = ftyp + moov + moof1 + mdat + moof2 + mdat
        // Written in odd pieces, as a writer may do.
        var p = 0
        val cuts = intArrayOf(3, 11, 40, 7, 200, 1, 999)
        var k = 0
        while (p < all.size) { val n = minOf(cuts[k++ % cuts.size], all.size - p); s.write(all, p, n); p += n }
        s.flush()
        val out = sink.toByteArray()
        assertEquals(all.size + 20 * 3, out.size)
        val b = ByteBuffer.wrap(out)
        // first moof follows ftyp and moov
        val m1 = ftyp.size + moov.size
        assertEquals(moof1.size + 40, b.getInt(m1))
        // first traf: mfhd (16) then traf; inside: tfhd (24), tfdt (20)
        val t1 = m1 + 8 + 16
        assertEquals("tfdt", String(out, t1 + 8 + 24 + 4, 4))
        assertEquals(0L, b.getLong(t1 + 8 + 24 + 12))
        // base offset moved by what was inserted so far (40)
        assertEquals(1040L, b.getLong(t1 + 8 + 8 + 4 + 4))
        // second traf (audio) also starts at 0
        val t2 = t1 + b.getInt(t1)
        assertEquals("tfdt", String(out, t2 + 8 + 24 + 4, 4))
        // second moof: video at 100 ms = 9000 in 90 kHz, base moved by 60
        val m2 = m1 + moof1.size + 40 + mdat.size
        val t3 = m2 + 8 + 16
        assertEquals(9000L, b.getLong(t3 + 8 + 24 + 12))
        assertEquals(2060L, b.getLong(t3 + 8 + 8 + 4 + 4))
    }
}
