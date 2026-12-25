package com.zenkai.recorder.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import com.zenkai.recorder.core.Prefs
import java.nio.ByteBuffer

/**
 * Lossless audio extraction from an MP4 recording into an M4A container (no re-encoding).
 * Preserves all audio tracks without modifying the original video file.
 */
object AudioExtractor {
    class NoAudio : Exception("no audio track")
    class NoSpace : Exception("not enough storage space")
    class Cancelled : Exception("cancelled")

    private const val SPACE_MARGIN_BYTES = 50L * 1024 * 1024 // 50 MiB

    /** Selects all audio track indices from a list of track MIME types. */
    internal fun selectAudioTrackIndices(mimes: List<String>): List<Int> =
        mimes.mapIndexedNotNull { idx, mime -> idx.takeIf { mime.startsWith("audio/") } }

    fun extract(
        ctx: Context,
        p: Prefs,
        src: Item,
        cancelled: () -> Boolean = { false },
        progress: (Float) -> Unit = {},
    ): Uri {
        val free = Storage.free()
        if (free > 0 && free < SPACE_MARGIN_BYTES) throw NoSpace()
        val readers = ArrayList<MediaExtractor>()
        val probe = MediaExtractor().also { readers += it; it.setDataSource(ctx, src.uri, null) }
        val mimes = (0 until probe.trackCount).map { probe.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty() }
        val audioIndices = selectAudioTrackIndices(mimes)
        if (audioIndices.isEmpty()) {
            readers.forEach { runCatching { it.release() } }
            throw NoAudio()
        }

        val out = Storage.newAudio(ctx, p, src.name)
        var muxer: MediaMuxer? = null
        var started = false
        try {
            val m = MediaMuxer(out.pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            class Track(val ex: MediaExtractor, val id: Int) { var last = -1L; var done = false }
            val tracks = ArrayList<Track>()
            var maxSize = 256 shl 10
            var durationUs = 0L
            for (idx in audioIndices) {
                val f = probe.getTrackFormat(idx)
                if (f.containsKey(MediaFormat.KEY_DURATION)) durationUs = maxOf(durationUs, f.getLong(MediaFormat.KEY_DURATION))
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxSize = maxOf(maxSize, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                val ex = if (tracks.isEmpty()) probe else MediaExtractor().also { readers += it; it.setDataSource(ctx, src.uri, null) }
                ex.selectTrack(idx)
                tracks += Track(ex, m.addTrack(f))
            }
            var buf = ByteBuffer.allocateDirect(maxOf(maxSize, 512 shl 10))
            val info = MediaCodec.BufferInfo()
            m.start()
            started = true
            var written = 0
            while (true) {
                if (cancelled()) throw Cancelled()
                val t = tracks.filter { !it.done }.minByOrNull { it.ex.sampleTime.let { s -> if (s < 0) Long.MAX_VALUE else s } } ?: break
                val time = t.ex.sampleTime
                if (time < 0) { t.done = true; continue }
                val need = if (Build.VERSION.SDK_INT >= 28) t.ex.sampleSize else -1L
                if (need > buf.capacity()) buf = ByteBuffer.allocateDirect((need + (128 shl 10)).toInt())
                buf.clear()
                val size = t.ex.readSampleData(buf, 0)
                if (size < 0) { t.done = true; continue }
                var pts = time.coerceAtLeast(0L)
                if (pts <= t.last) pts = t.last + 1
                t.last = pts
                val flags = if (t.ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, size, pts, flags)
                m.writeSampleData(t.id, buf, info)
                written++
                if (durationUs > 0) progress((pts.toFloat() / durationUs).coerceIn(0f, 1f))
                t.ex.advance()
            }
            if (written == 0) throw NoAudio()
            m.stop()
            started = false
            m.release()
            muxer = null
            progress(1f)
            return out.commit()
        } catch (e: Exception) {
            runCatching { if (started) muxer?.stop() }
            runCatching { muxer?.release() }
            out.discard()
            throw e
        } finally {
            readers.forEach { runCatching { it.release() } }
        }
    }
}
