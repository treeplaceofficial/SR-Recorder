package com.zenkai.recorder.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import com.zenkai.recorder.core.Prefs
import java.nio.ByteBuffer

/**
 * Cuts a piece out of an MP4 without encoding it again: fast and without loss.
 * The start moves back to the nearest whole picture (recordings have one every second).
 */
object Trimmer {
    class NoSpace : Exception("not enough storage space")
    class Cancelled : Exception("cancelled")

    private const val SPACE_MARGIN_BYTES = 100L * 1024 * 1024 // 100 MiB

    /** Selects all tracks to keep: at most one video track, and EVERY audio track (preserves split-track recordings). */
    internal fun selectTrackIndices(mimes: List<String>): List<Int> {
        val out = ArrayList<Int>()
        var hasVideo = false
        mimes.forEachIndexed { idx, mime ->
            when {
                mime.startsWith("video/") -> if (!hasVideo) { hasVideo = true; out += idx }
                mime.startsWith("audio/") -> out += idx
            }
        }
        return out
    }

    fun cut(
        ctx: Context,
        p: Prefs,
        src: Item,
        fromMs: Long,
        toMs: Long,
        cancelled: () -> Boolean = { false },
        progress: (Float) -> Unit,
    ): Uri {
        val free = Storage.free()
        if (free > 0 && src.size > 0 && free < src.size + SPACE_MARGIN_BYTES) throw NoSpace()
        // One reader per track: the picture must start at a whole frame, and every sound track must start at that same moment.
        val readers = ArrayList<MediaExtractor>()
        val out = Storage.newCopy(ctx, p, src.name)
        var muxer: MediaMuxer? = null
        var started = false
        try {
            val probe = MediaExtractor().also { readers += it; it.setDataSource(ctx, src.uri, null) }
            val m = MediaMuxer(out.pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            class T(val ex: MediaExtractor, val id: Int, val video: Boolean) { var last = -1L; var done = false }
            val tracks = ArrayList<T>()
            var maxSize = 1 shl 20
            val mimes = (0 until probe.trackCount).map { probe.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty() }
            for (i in selectTrackIndices(mimes)) {
                val f = probe.getTrackFormat(i)
                val video = mimes[i].startsWith("video/")
                val ex = if (tracks.isEmpty()) probe else MediaExtractor().also { readers += it; it.setDataSource(ctx, src.uri, null) }
                ex.selectTrack(i)
                tracks += T(ex, m.addTrack(f), video)
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxSize = maxOf(maxSize, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
            }
            if (tracks.isEmpty()) error("no tracks")
            rotation(ctx, src.uri)?.let { m.setOrientationHint(it) }
            val fromUs = fromMs * 1000
            val toUs = toMs * 1000
            // The time of the whole picture at or before the start becomes zero for every track.
            val v = tracks.firstOrNull { it.video }
            var zero = fromUs
            if (v != null) {
                v.ex.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                zero = v.ex.sampleTime.takeIf { it >= 0 } ?: fromUs
            }
            for (t in tracks) if (!t.video) {
                t.ex.seekTo(zero, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                while (t.ex.sampleTime in 0 until zero) t.ex.advance()
            }
            var buf = ByteBuffer.allocateDirect(maxOf(maxSize, 4 shl 20))
            val info = MediaCodec.BufferInfo()
            m.start()
            started = true
            var written = 0
            while (true) {
                if (cancelled()) throw Cancelled()
                // Interleave: always the track whose next sample comes first.
                val t = tracks.filter { !it.done }.minByOrNull { it.ex.sampleTime.let { s -> if (s < 0) Long.MAX_VALUE else s } } ?: break
                val time = t.ex.sampleTime
                if (time < 0 || time > toUs) { t.done = true; continue }
                val need = if (android.os.Build.VERSION.SDK_INT >= 28) t.ex.sampleSize else -1L
                if (need > buf.capacity()) buf = ByteBuffer.allocateDirect((need + (1 shl 20)).toInt())
                buf.clear()
                val size = t.ex.readSampleData(buf, 0)
                if (size < 0) { t.done = true; continue }
                var pts = time - zero
                if (pts < 0) { t.ex.advance(); continue }
                if (pts <= t.last) pts = t.last + 1
                t.last = pts
                val flags = if (t.ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, size, pts, flags)
                m.writeSampleData(t.id, buf, info)
                written++
                if (toUs > zero) progress(((time - zero).toFloat() / (toUs - zero)).coerceIn(0f, 1f))
                t.ex.advance()
            }
            if (written == 0) error("nothing in this piece")
            m.stop()
            started = false
            m.release()
            muxer = null
            if (!out.playable()) error("output video is invalid")
            return out.commit()
        } catch (e: Exception) {
            runCatching { if (started) muxer?.stop() }
            runCatching { muxer?.release() }
            // Only the derivative output copy is discarded; the original recording is never touched.
            out.discard()
            throw e
        } finally {
            readers.forEach { runCatching { it.release() } }
        }
    }

    private fun rotation(ctx: Context, uri: Uri): Int? = runCatching {
        MediaMetadataRetriever().run {
            try { setDataSource(ctx, uri); extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() } finally { release() }
        }
    }.getOrNull()?.takeIf { it != 0 }
}
