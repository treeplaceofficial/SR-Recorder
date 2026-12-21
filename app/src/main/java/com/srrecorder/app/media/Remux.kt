package com.srrecorder.app.media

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

    /** Copies every track of [src] into a classic MP4 at [dst]. [progress] gets 0..1. */
    fun copy(src: FileDescriptor, dst: FileDescriptor, progress: (Float) -> Unit = {}): Boolean {
        val ex = MediaExtractor()
        var mux: MediaMuxer? = null
        var started = false
        try {
            ex.setDataSource(src)
            mux = MediaMuxer(dst, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val map = HashMap<Int, Int>()
            var duration = 0L
            var maxSample = 1 shl 20
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                runCatching { duration = maxOf(duration, f.getLong(MediaFormat.KEY_DURATION)) }
                runCatching { maxSample = maxOf(maxSample, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)) }
                map[i] = mux.addTrack(f)
                ex.selectTrack(i)
            }
            if (map.isEmpty()) return false
            mux.start()
            started = true
            var buf = ByteBuffer.allocateDirect(maxOf(maxSample, 4 shl 20))
            val info = MediaCodec.BufferInfo()
            var videoSamples = 0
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
                    info.set(0, size, ex.sampleTime, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    mux.writeSampleData(out, buf, info)
                    if (ex.getTrackFormat(track).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) videoSamples++
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (duration > 0 && now - lastReport > 300) { lastReport = now; progress((ex.sampleTime.toFloat() / duration).coerceIn(0f, 1f)) }
                }
                if (!ex.advance()) break
            }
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
