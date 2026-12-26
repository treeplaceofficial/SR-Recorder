package com.zenkai.recorder.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import com.zenkai.recorder.core.Prefs
import java.nio.ByteBuffer

/**
 * Joins recordings one after another without encoding again. They must have the same picture
 * (codec and size) and the same sound layout, as parts of one recording have.
 */
object Merger {
    class Mismatch : Exception("different formats")
    class NoSpace : Exception("not enough storage space")
    class Cancelled : Exception("cancelled")

    private const val SPACE_MARGIN_BYTES = 100L * 1024 * 1024 // 100 MiB

    private data class Shape(val video: String?, val w: Int, val h: Int, val audio: List<String>)

    private fun shape(ex: MediaExtractor): Shape {
        var v: String? = null; var w = 0; var h = 0
        val a = ArrayList<String>()
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            val m = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (m.startsWith("video/") && v == null) { v = m; w = f.getInteger(MediaFormat.KEY_WIDTH); h = f.getInteger(MediaFormat.KEY_HEIGHT) }
            else if (m.startsWith("audio/")) a += m + "/" + f.getInteger(MediaFormat.KEY_SAMPLE_RATE) + "/" + f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        }
        return Shape(v, w, h, a)
    }

    /**
     * Maps extractor track indices to muxer track IDs by track kind (video -> videoOutId,
     * audio[k] -> audioOutIds[k]) so clips with different internal track ordering still merge cleanly.
     */
    internal fun mapTracksByKind(mimes: List<String>, videoOutId: Int, audioOutIds: List<Int>): Map<Int, Int> {
        val map = HashMap<Int, Int>()
        var videoMapped = false
        var audioIdx = 0
        mimes.forEachIndexed { idx, mime ->
            when {
                mime.startsWith("video/") && !videoMapped && videoOutId >= 0 -> {
                    videoMapped = true
                    map[idx] = videoOutId
                }
                mime.startsWith("audio/") && audioIdx < audioOutIds.size -> {
                    map[idx] = audioOutIds[audioIdx++]
                }
            }
        }
        return map
    }

    /**
     * Estimates the inter-frame duration in microseconds from observed positive video PTS deltas
     * (median of sampled deltas) with a format frame-rate fallback. Clamped to 10–250 FPS bounds.
     */
    internal fun estimateFrameStepUs(videoDeltasUs: List<Long>, formatFps: Int = 0): Long {
        val valid = videoDeltasUs.filter { it in 4_000L..100_000L }.sorted()
        if (valid.isNotEmpty()) return valid[valid.size / 2]
        if (formatFps in 10..250) return (1_000_000L / formatFps).coerceIn(4_000L, 100_000L)
        return 33_333L
    }

    fun merge(
        ctx: Context,
        p: Prefs,
        items: List<Item>,
        cancelled: () -> Boolean = { false },
        progress: (Float) -> Unit,
    ): Uri {
        require(items.size >= 2)
        val totalBytes = items.sumOf { it.size.coerceAtLeast(0L) }
        val free = Storage.free()
        if (free > 0 && totalBytes > 0 && free < totalBytes + SPACE_MARGIN_BYTES) throw NoSpace()
        val first = MediaExtractor().apply { setDataSource(ctx, items[0].uri, null) }
        val want = try { shape(first) } finally { first.release() }
        for (it in items.drop(1)) {
            if (cancelled()) throw Cancelled()
            val ex = MediaExtractor().apply { setDataSource(ctx, it.uri, null) }
            val s = try { shape(ex) } finally { ex.release() }
            if (s != want) throw Mismatch()
        }
        val out = Storage.newCopy(ctx, p, items[0].name, "joined")
        var muxer: MediaMuxer? = null
        var started = false
        try {
            val m = MediaMuxer(out.pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            rotation(ctx, items[0].uri)?.let { m.setOrientationHint(it) }
            var videoOutId = -1
            val audioOutIds = ArrayList<Int>()
            var buf = ByteBuffer.allocateDirect(4 shl 20)
            val info = MediaCodec.BufferInfo()
            var offset = 0L
            items.forEachIndexed { n, item ->
                if (cancelled()) throw Cancelled()
                val ex = MediaExtractor().apply { setDataSource(ctx, item.uri, null) }
                try {
                    val mimes = (0 until ex.trackCount).map { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty() }
                    var clipFps = 0
                    mimes.forEachIndexed { i, mime ->
                        if (mime.startsWith("video/") && clipFps == 0) {
                            val vf = ex.getTrackFormat(i)
                            if (vf.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                                clipFps = runCatching { vf.getInteger(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(0)
                            }
                        }
                    }
                    if (!started) {
                        mimes.forEachIndexed { i, mime ->
                            when {
                                mime.startsWith("video/") && videoOutId < 0 -> videoOutId = m.addTrack(ex.getTrackFormat(i))
                                mime.startsWith("audio/") -> audioOutIds += m.addTrack(ex.getTrackFormat(i))
                            }
                        }
                        m.start()
                        started = true
                    }
                    val trackMap = mapTracksByKind(mimes, videoOutId, audioOutIds)
                    for (srcTrack in trackMap.keys) ex.selectTrack(srcTrack)
                    var end = offset
                    val last = HashMap<Int, Long>()
                    val videoDeltas = ArrayList<Long>(128)
                    while (true) {
                        if (cancelled()) throw Cancelled()
                        val track = ex.sampleTrackIndex
                        if (track < 0) break
                        val need = if (android.os.Build.VERSION.SDK_INT >= 28) ex.sampleSize else -1L
                        if (need > buf.capacity()) buf = ByteBuffer.allocateDirect((need + (1 shl 20)).toInt())
                        buf.clear()
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0) break
                        val outId = trackMap[track]
                        if (outId != null) {
                            var pts = offset + ex.sampleTime
                            val prev = last[outId] ?: -1L
                            if (pts <= prev) pts = prev + 1
                            if (outId == videoOutId && prev >= 0L && videoDeltas.size < 128) {
                                videoDeltas.add(pts - prev)
                            }
                            last[outId] = pts
                            end = maxOf(end, pts)
                            val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                            info.set(0, size, pts, flags)
                            m.writeSampleData(outId, buf, info)
                        }
                        ex.advance()
                    }
                    // Advance timeline by actual clip frame step (30/60/120 FPS aware).
                    offset = end + estimateFrameStepUs(videoDeltas, clipFps)
                } finally { ex.release() }
                progress((n + 1f) / items.size)
            }
            m.stop()
            started = false
            m.release()
            muxer = null
            if (!out.playable()) error("merged video is invalid")
            return out.commit()
        } catch (e: Exception) {
            runCatching { if (started) muxer?.stop() }
            runCatching { muxer?.release() }
            // Only the unfinished merged copy is discarded; original clips are never touched.
            out.discard()
            throw e
        }
    }

    private fun rotation(ctx: Context, uri: Uri): Int? = runCatching {
        android.media.MediaMetadataRetriever().run {
            try { setDataSource(ctx, uri); extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() } finally { release() }
        }
    }.getOrNull()?.takeIf { it != 0 }
}
