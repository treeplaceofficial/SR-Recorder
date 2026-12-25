package com.zenkai.recorder.media

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.util.Log
import java.io.FileDescriptor
import java.nio.ByteBuffer

/**
 * The crash-safe recording (fragmented MP4) is only a journal: when the recording ends well, its samples
 * are copied, unchanged, into an ordinary MP4. Galleries, Telegram, WhatsApp and editors then show its
 * length, its preview and seek in it. No picture or sound is encoded again, so nothing is lost.
 */
object Remux {
    private const val TAG = "Remux"

    /** A fragmented MP4 has an "mvex" box in its header. */
    fun fragmented(fd: FileDescriptor): Boolean = runCatching {
        val head = ByteArray(256 * 1024)
        val n = android.system.Os.pread(fd, head, 0, head.size, 0L)
        n > 0 && String(head, 0, n, Charsets.ISO_8859_1).contains("mvex")
    }.getOrDefault(false)

    /**
     * The real start (µs) of each track of a fragmented file, in the reader's track order (the order of
     * the tracks in its header): the start time box (tfdt) of the first piece of each track.
     * Null when the file has none of them.
     */
    internal fun startTimes(fd: FileDescriptor): List<Long?>? = runCatching {
        val ids = ArrayList<Int>()
        val scale = HashMap<Int, Long>()
        val first = HashMap<Int, Long>()
        var pos = 0L
        val hdr = ByteArray(16)
        var guard = 0
        while (guard++ < 100_000) {
            if (android.system.Os.pread(fd, hdr, 0, 16, pos) < 8) break
            var size = be32(hdr, 0)
            val type = String(hdr, 4, 4, Charsets.US_ASCII)
            if (size == 1L) size = (be32(hdr, 8) shl 32) or be32(hdr, 12)
            if (size < 8) break
            if (type == "moov" || type == "moof") {
                if (size > 64L shl 20) break
                val box = ByteArray(size.toInt())
                if (android.system.Os.pread(fd, box, 0, box.size, pos) < box.size) break
                if (type == "moov") Mp4Boxes.tracks(box, ids, scale) else Mp4Boxes.firstTimes(box, scale, first)
                if (ids.isNotEmpty() && first.keys.containsAll(ids)) break
            }
            pos += size
        }
        if (first.isEmpty()) null else ids.map { id -> first[id]?.let { t -> scale[id]?.takeIf { it > 0 }?.let { t * 1_000_000 / it } } }
    }.getOrNull()

    private fun be32(b: ByteArray, at: Int): Long =
        ((b[at].toLong() and 0xFF) shl 24) or ((b[at + 1].toLong() and 0xFF) shl 16) or ((b[at + 2].toLong() and 0xFF) shl 8) or (b[at + 3].toLong() and 0xFF)

    /** Copies every track of [src] into a classic MP4 at [dst]. [progress] gets 0..1. */
    fun copy(src: FileDescriptor, dst: FileDescriptor, progress: (Float) -> Unit = {}): Boolean {
        val ex = MediaExtractor()
        var mux: MediaMuxer? = null
        var started = false
        try {
            ex.setDataSource(src)
            mux = MediaMuxer(dst, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val map = HashMap<Int, Int>()
            var videoTrack = -1
            // Android's reader starts every track of a fragmented file at zero and ignores the start
            // time each piece carries. When the sound began later than the picture (or the other way
            // round), that would shift it: put every track back at its real start.
            val starts = startTimes(src)
            val delta = HashMap<Int, Long>()
            var duration = 0L
            var maxSample = 1 shl 20
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                runCatching { duration = maxOf(duration, f.getLong(MediaFormat.KEY_DURATION)) }
                runCatching { maxSample = maxOf(maxSample, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)) }
                map[i] = mux.addTrack(f)
                if (mime.startsWith("video/")) videoTrack = i
                ex.selectTrack(i)
            }
            if (map.isEmpty()) return false
            mux.start()
            started = true
            var buf = ByteBuffer.allocateDirect(maxOf(maxSample, 4 shl 20))
            val info = MediaCodec.BufferInfo()
            var videoSamples = 0
            var end = 0L
            var lastReport = 0L
            while (true) {
                val track = ex.sampleTrackIndex
                if (track < 0) break
                val need = if (Build.VERSION.SDK_INT >= 28) ex.sampleSize else -1L
                if (need > buf.capacity()) buf = ByteBuffer.allocateDirect((need + (1 shl 20)).toInt())
                buf.clear()
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                val out = map[track]
                if (out != null) {
                    val d = delta.getOrPut(track) { starts?.getOrNull(track)?.let { it - ex.sampleTime } ?: 0L }
                    info.set(0, size, maxOf(0L, ex.sampleTime + d), if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    mux.writeSampleData(out, buf, info)
                    if (track == videoTrack) videoSamples++
                    end = maxOf(end, info.presentationTimeUs + 1000)
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (duration > 0 && now - lastReport > 1000) { lastReport = now; progress((ex.sampleTime.toFloat() / duration).coerceIn(0f, 1f)) }
                }
                if (!ex.advance()) break
            }
            // The last picture stays on the screen until the sound ends, however long ago it came.
            map[videoTrack]?.let { v -> runCatching { mux.writeSampleData(v, ByteBuffer.allocateDirect(0), info.apply { set(0, 0, end, MediaCodec.BUFFER_FLAG_END_OF_STREAM) }) } }
            mux.stop()
            started = false
            progress(1f)
            return videoSamples > 0
        } catch (e: Exception) {
            Log.w(TAG, "copy", e)
            return false
        } finally {
            runCatching { if (started) mux?.stop() }
            runCatching { mux?.release() }
            runCatching { ex.release() }
        }
    }
}

/** Small readers for MP4 boxes held in memory. */
internal object Mp4Boxes {
    /** Track IDs in header order, and each track's timescale. */
    fun tracks(moov: ByteArray, ids: MutableList<Int>, scale: MutableMap<Int, Long>) {
        children(moov, 8, moov.size) { t, s, e ->
            if (t != "trak") return@children
            var id = -1
            var ts = 0L
            children(moov, s, e) { t2, s2, e2 ->
                if (t2 == "tkhd") id = be32(moov, s2 + if (moov[s2].toInt() == 1) 20 else 12).toInt()
                if (t2 == "mdia") children(moov, s2, e2) { t3, s3, _ -> if (t3 == "mdhd") ts = be32(moov, s3 + if (moov[s3].toInt() == 1) 20 else 12) }
            }
            if (id >= 0) { ids += id; scale[id] = ts }
        }
    }

    /** For each track in this piece not seen yet, its start time box value (ticks). */
    fun firstTimes(moof: ByteArray, scale: Map<Int, Long>, first: MutableMap<Int, Long>) {
        children(moof, 8, moof.size) { t, s, e ->
            if (t != "traf") return@children
            var id = -1
            var time = -1L
            children(moof, s, e) { t2, s2, _ ->
                if (t2 == "tfhd") id = be32(moof, s2 + 4).toInt()
                if (t2 == "tfdt") time = if (moof[s2].toInt() == 1) (be32(moof, s2 + 4) shl 32) or be32(moof, s2 + 8) else be32(moof, s2 + 4)
            }
            if (id >= 0 && time >= 0 && id !in first && scale.containsKey(id)) first[id] = time
        }
    }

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
}
