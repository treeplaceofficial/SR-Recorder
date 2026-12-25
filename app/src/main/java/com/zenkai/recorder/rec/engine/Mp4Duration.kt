package com.zenkai.recorder.rec.engine

import android.system.Os
import android.util.Log
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A fragmented MP4 says "length 0" at its start, so galleries showed 0:00 although it plays in full.
 * When the length is known (a clean stop, or a recovered file), it is written into the movie header,
 * the track headers and the media headers, in place: the size of the file does not change.
 */
object Mp4Duration {
    private const val TAG = "Mp4Duration"

    fun patch(fd: FileDescriptor, durationUs: Long): Boolean = runCatching {
        if (durationUs <= 0) return false
        val size = Os.fstat(fd).st_size
        val head = ByteArray(minOf(size, 4L shl 20).toInt())
        var got = 0
        while (got < head.size) {
            val n = Os.pread(fd, head, got, head.size - got, got.toLong())
            if (n <= 0) break
            got += n
        }
        val b = ByteBuffer.wrap(head, 0, got).order(ByteOrder.BIG_ENDIAN)
        val moov = find(b, 0, got, "moov") ?: return false
        var movieScale = 0L
        var changed = false
        // mvhd first: it gives the scale that the track headers use.
        find(b, moov.first, moov.second, "mvhd")?.let { (s, _) ->
            val v = b.get(s).toInt()
            movieScale = u32(b, s + if (v == 1) 20 else 12)
            if (movieScale > 0) { put(b, s + if (v == 1) 24 else 16, v == 1, durationUs * movieScale / 1_000_000); changed = true }
        }
        each(b, moov.first, moov.second, "trak") { ts, te ->
            find(b, ts, te, "tkhd")?.let { (s, _) ->
                val v = b.get(s).toInt()
                if (movieScale > 0) put(b, s + if (v == 1) 28 else 20, v == 1, durationUs * movieScale / 1_000_000)
            }
            find(b, ts, te, "mdia")?.let { (ms, me) ->
                find(b, ms, me, "mdhd")?.let { (s, _) ->
                    val v = b.get(s).toInt()
                    val scale = u32(b, s + if (v == 1) 20 else 12)
                    if (scale > 0) put(b, s + if (v == 1) 24 else 16, v == 1, durationUs * scale / 1_000_000)
                }
            }
        }
        find(b, moov.first, moov.second, "mvex")?.let { (xs, xe) ->
            find(b, xs, xe, "mehd")?.let { (s, _) ->
                val v = b.get(s).toInt()
                if (movieScale > 0) put(b, s + 4, v == 1, durationUs * movieScale / 1_000_000)
            }
        }
        if (!changed) return false
        // Only the header is written back, at its own place.
        val from = moov.first - 8
        val len = moov.second - from
        var done = 0
        while (done < len) {
            val n = Os.pwrite(fd, head, from + done, len - done, (from + done).toLong())
            if (n <= 0) break
            done += n
        }
        runCatching { Os.fsync(fd) }
        done == len
    }.onFailure { Log.w(TAG, "patch", it) }.getOrDefault(false)

    private fun u32(b: ByteBuffer, at: Int) = b.getInt(at).toLong() and 0xFFFFFFFFL

    private fun put(b: ByteBuffer, at: Int, wide: Boolean, v: Long) {
        if (wide) b.putLong(at, v) else b.putInt(at, v.coerceAtMost(0xFFFFFFFFL).toInt())
    }

    /** The content (after the box header) of the first box [type] between [from] and [to]. */
    private fun find(b: ByteBuffer, from: Int, to: Int, type: String): Pair<Int, Int>? {
        var p = from
        while (p + 8 <= to) {
            var size = u32(b, p)
            var head = 8
            if (size == 1L && p + 16 <= to) { size = b.getLong(p + 8); head = 16 }
            if (size == 0L) size = (to - p).toLong()
            if (size < head || p + size > to) return null
            val t = String(byteArrayOf(b.get(p + 4), b.get(p + 5), b.get(p + 6), b.get(p + 7)), Charsets.US_ASCII)
            if (t == type) return (p + head) to (p + size.toInt())
            p += size.toInt()
        }
        return null
    }

    private fun each(b: ByteBuffer, from: Int, to: Int, type: String, f: (Int, Int) -> Unit) {
        var p = from
        while (p + 8 <= to) {
            val size = u32(b, p).toInt()
            if (size < 8 || p + size > to) return
            val t = String(byteArrayOf(b.get(p + 4), b.get(p + 5), b.get(p + 6), b.get(p + 7)), Charsets.US_ASCII)
            if (t == type) f(p + 8, p + size)
            p += size
        }
    }

    /** The length of a file by reading its samples (for a recording that a sudden stop left behind). */
    fun measure(fd: FileDescriptor): Long = runCatching {
        val ex = android.media.MediaExtractor()
        try {
            ex.setDataSource(fd)
            var end = 0L
            for (t in 0 until ex.trackCount) {
                ex.unselectAll()
                ex.selectTrack(t)
                var last = 0L
                while (true) {
                    val st = ex.sampleTime
                    if (st < 0) break
                    last = st
                    if (!ex.advance()) break
                }
                end = maxOf(end, last)
            }
            end
        } finally { ex.release() }
    }.getOrDefault(0L)

    private fun android.media.MediaExtractor.unselectAll() {
        for (t in 0 until trackCount) runCatching { unselectTrack(t) }
    }
}
