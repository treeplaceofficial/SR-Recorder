package com.recora.app.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import com.recora.app.core.Prefs
import java.nio.ByteBuffer

/**
 * Cuts a piece out of an MP4 without encoding it again: fast and without loss.
 * The start moves back to the nearest whole picture (recordings have one every second).
 */
object Trimmer {
    fun cut(ctx: Context, p: Prefs, src: Item, fromMs: Long, toMs: Long, progress: (Float) -> Unit): Uri {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, src.uri, null)
        val out = Storage.newCopy(ctx, p, src.name)
        try {
            val muxer = MediaMuxer(out.pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val map = HashMap<Int, Int>()
            var videoTrack = -1
            var maxSize = 1 shl 20
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                ex.selectTrack(i)
                map[i] = muxer.addTrack(f)
                if (mime.startsWith("video/") && videoTrack < 0) videoTrack = i
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxSize = maxOf(maxSize, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
            }
            if (map.isEmpty()) error("no tracks")
            rotation(ctx, src.uri)?.let { muxer.setOrientationHint(it) }
            val fromUs = fromMs * 1000
            val toUs = toMs * 1000
            ex.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            // The time of the first whole picture becomes zero.
            var zero = -1L
            val buf = ByteBuffer.allocateDirect(maxSize)
            val info = MediaCodec.BufferInfo()
            val last = HashMap<Int, Long>()
            muxer.start()
            var written = 0
            while (true) {
                val track = ex.sampleTrackIndex
                if (track < 0) break
                val t = ex.sampleTime
                if (t > toUs) {
                    // other tracks may still have samples before the end
                    ex.unselectTrack(track)
                    if (ex.sampleTrackIndex < 0) break
                    continue
                }
                if (zero < 0) {
                    if (track == videoTrack || videoTrack < 0) zero = t else { ex.advance(); continue }
                }
                if (t < zero) { ex.advance(); continue }
                buf.clear()
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                var pts = t - zero
                val prev = last[track] ?: -1L
                if (pts <= prev) pts = prev + 1
                last[track] = pts
                val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, size, pts, flags)
                muxer.writeSampleData(map[track]!!, buf, info)
                written++
                if (toUs > fromUs) progress(((t - fromUs).toFloat() / (toUs - fromUs)).coerceIn(0f, 1f))
                ex.advance()
            }
            if (written == 0) error("nothing in this piece")
            muxer.stop()
            muxer.release()
            return out.commit()
        } catch (e: Exception) {
            out.discard()
            throw e
        } finally {
            ex.release()
        }
    }

    private fun rotation(ctx: Context, uri: Uri): Int? = runCatching {
        MediaMetadataRetriever().run {
            try { setDataSource(ctx, uri); extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() } finally { release() }
        }
    }.getOrNull()?.takeIf { it != 0 }
}
