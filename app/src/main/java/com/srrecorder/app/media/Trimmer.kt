package com.srrecorder.app.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import com.srrecorder.app.core.Prefs
import java.nio.ByteBuffer

/**
 * Cuts a piece out of an MP4 without encoding it again: fast and without loss.
 * The start moves back to the nearest whole picture (recordings have one every second).
 */
object Trimmer {
    fun cut(ctx: Context, p: Prefs, src: Item, fromMs: Long, toMs: Long, progress: (Float) -> Unit): Uri {
        // One reader per track: the picture must start at a whole frame, and the sound must start at that same moment.
        val readers = ArrayList<MediaExtractor>()
        val out = Storage.newCopy(ctx, p, src.name)
        try {
            val probe = MediaExtractor().also { readers += it; it.setDataSource(ctx, src.uri, null) }
            val muxer = MediaMuxer(out.pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            class T(val ex: MediaExtractor, val id: Int, val video: Boolean) { var last = -1L; var done = false }
            val tracks = ArrayList<T>()
            var maxSize = 1 shl 20
            for (i in 0 until probe.trackCount) {
                val f = probe.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                val video = mime.startsWith("video/")
                if (!video && !mime.startsWith("audio/")) continue
                if (tracks.any { it.video == video }) continue
                val ex = if (tracks.isEmpty()) probe else MediaExtractor().also { readers += it; it.setDataSource(ctx, src.uri, null) }
                ex.selectTrack(i)
                tracks += T(ex, muxer.addTrack(f), video)
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxSize = maxOf(maxSize, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
            }
            if (tracks.isEmpty()) error("no tracks")
            rotation(ctx, src.uri)?.let { muxer.setOrientationHint(it) }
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
            val buf = ByteBuffer.allocateDirect(maxSize)
            val info = MediaCodec.BufferInfo()
            muxer.start()
            var written = 0
            while (true) {
                // Interleave: always the track whose next sample comes first.
                val t = tracks.filter { !it.done }.minByOrNull { it.ex.sampleTime.let { s -> if (s < 0) Long.MAX_VALUE else s } } ?: break
                val time = t.ex.sampleTime
                if (time < 0 || time > toUs) { t.done = true; continue }
                buf.clear()
                val size = t.ex.readSampleData(buf, 0)
                if (size < 0) { t.done = true; continue }
                var pts = time - zero
                if (pts < 0) { t.ex.advance(); continue }
                if (pts <= t.last) pts = t.last + 1
                t.last = pts
                val flags = if (t.ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, size, pts, flags)
                muxer.writeSampleData(t.id, buf, info)
                written++
                if (toUs > zero) progress(((time - zero).toFloat() / (toUs - zero)).coerceIn(0f, 1f))
                t.ex.advance()
            }
            if (written == 0) error("nothing in this piece")
            muxer.stop()
            muxer.release()
            return out.commit()
        } catch (e: Exception) {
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
