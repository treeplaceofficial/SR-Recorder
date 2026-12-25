package com.zenkai.recorder

import com.zenkai.recorder.media.Mp4Boxes
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

/** The remux reads each track's real start from the journal file, so a late sound stays in its place. */
class StartTimesTest {
    private fun box(type: String, vararg parts: ByteArray): ByteArray {
        val body = parts.fold(ByteArray(0)) { a, b -> a + b }
        return ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray()).put(body).array()
    }
    private fun full(ver: Int, flags: Int, rest: ByteArray) = ByteBuffer.allocate(4 + rest.size).putInt((ver shl 24) or flags).put(rest).array()
    private fun i32(v: Int) = ByteBuffer.allocate(4).putInt(v).array()
    private fun i64(v: Long) = ByteBuffer.allocate(8).putLong(v).array()
    private fun trak(id: Int, scale: Int) = box("trak",
        box("tkhd", full(0, 0, i32(0) + i32(0) + i32(id) + i32(0) + i32(0))),
        box("mdia", box("mdhd", full(0, 0, i32(0) + i32(0) + i32(scale) + i32(0)))),
    )
    private fun traf(id: Int, t: Long) = box("traf", box("tfhd", full(0, 0, i32(id))), box("tfdt", full(1, 0, i64(t))))

    @Test
    fun tracksAndStarts() {
        val moov = box("moov", trak(2, 90000), trak(1, 48000))
        val ids = ArrayList<Int>()
        val scale = HashMap<Int, Long>()
        Mp4Boxes.tracks(moov, ids, scale)
        assertEquals(listOf(2, 1), ids)
        assertEquals(mapOf(2 to 90000L, 1 to 48000L), scale)
        val first = HashMap<Int, Long>()
        Mp4Boxes.firstTimes(box("moof", box("mfhd", full(0, 0, i32(1))), traf(2, 0)), scale, first)
        Mp4Boxes.firstTimes(box("moof", box("mfhd", full(0, 0, i32(2))), traf(2, 180000), traf(1, 918_768)), scale, first)
        // The first piece of each track counts; later ones do not change it.
        assertEquals(mapOf(2 to 0L, 1 to 918_768L), first)
        assertEquals(19_141_000L, first[1]!! * 1_000_000 / scale[1]!!)
    }
}
