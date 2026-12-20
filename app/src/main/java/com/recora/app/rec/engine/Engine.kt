package com.recora.app.rec.engine

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.util.Log
import android.view.Surface
import java.io.FileDescriptor
import java.nio.ByteBuffer

/** A way to turn the screen into a file. */
interface Engine {
    /** The surface the virtual display draws into; ready after [prepare]. */
    val surface: Surface
    val hasAudio: Boolean
    var onError: ((Throwable) -> Unit)?
    fun prepare()
    fun start()
    fun pause()
    fun resume()
    /** Finishes the file; false when nothing playable was written. */
    fun stop(): Boolean
    fun release()
    /** Asks for a whole picture next (after the screen was swapped away for a moment). */
    fun key() {}
}

/** The encoder chosen for this phone and the size and rate it really takes. */
data class Pick(val codec: String, val mime: String, val w: Int, val h: Int, val fps: Int, val bitrate: Int)

object Encoders {
    private const val TAG = "Encoders"

    private fun hardware(i: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 29) i.isHardwareAccelerated
        else !(i.name.startsWith("OMX.google.") || i.name.startsWith("c2.android.") || i.name.contains("sw", true))

    fun has(mime: String): Boolean = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { i ->
        i.isEncoder && i.supportedTypes.any { it.equals(mime, true) }
    }

    fun pick(hevc: Boolean, w: Int, h: Int, fps: Int, bitrate: Int): Pick? {
        val mimes = if (hevc) listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC) else listOf(MediaFormat.MIMETYPE_VIDEO_AVC)
        val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        for (mime in mimes) {
            val infos = all.filter { i -> i.isEncoder && i.supportedTypes.any { it.equals(mime, true) } }
                .sortedByDescending { hardware(it) }
            for (info in infos) {
                val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: continue
                if (caps.colorFormats.none { it == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface }) continue
                val vc = caps.videoCapabilities ?: continue
                val fit = fit(vc, w, h, fps) ?: continue
                val br = (if (bitrate > 0) bitrate else Geometry.autoBitrate(fit.first, fit.second, fit.third, mime == MediaFormat.MIMETYPE_VIDEO_HEVC))
                    .coerceIn(vc.bitrateRange.lower, vc.bitrateRange.upper)
                return Pick(info.name, mime, fit.first, fit.second, fit.third, br)
            }
        }
        return null
    }

    /** The largest size not above w×h, same shape, that the encoder takes, and the rate it can hold there. */
    private fun fit(vc: MediaCodecInfo.VideoCapabilities, w0: Int, h0: Int, fps: Int): Triple<Int, Int, Int>? {
        val wa = vc.widthAlignment
        val ha = vc.heightAlignment
        var k = 1.0
        while (k > 0.2) {
            val w = Geometry.align((w0 * k).toInt(), wa)
            val h = Geometry.align((h0 * k).toInt(), ha)
            if (vc.isSizeSupported(w, h)) {
                if (vc.areSizeAndRateSupported(w, h, fps.toDouble())) return Triple(w, h, fps)
                val top = runCatching { vc.getSupportedFrameRatesFor(w, h).upper.toInt() }.getOrDefault(30)
                if (top >= 24 && top >= fps / 2) return Triple(w, h, minOf(fps, top))
            }
            k -= 0.05
        }
        Log.w(TAG, "no size fits ${w0}x$h0")
        return null
    }

    fun videoFormat(p: Pick): MediaFormat = MediaFormat.createVideoFormat(p.mime, p.w, p.h).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, p.bitrate)
        setInteger(MediaFormat.KEY_FRAME_RATE, p.fps)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        // A still screen gives no new frames: the encoder repeats the last one so the video keeps time.
        setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / p.fps)
        if (Build.VERSION.SDK_INT >= 29) setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, p.fps.toFloat())
    }
}

/**
 * MediaMuxer that waits until every track has its format, keeps samples that came early,
 * and never writes a time that goes back.
 */
class Mux(fd: FileDescriptor, tracks: Int) {
    companion object { const val VIDEO = 0; const val AUDIO = 1 }

    private val muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var expected = tracks
    private val ids = IntArray(2) { -1 }
    private val last = LongArray(2) { -1 }
    private var started = false
    private var stopped = false
    private val early = ArrayList<Triple<Int, ByteBuffer, MediaCodec.BufferInfo>>()
    private var earlyVideo = 0
    @Volatile var videoSamples = 0
        private set

    @Synchronized
    fun add(kind: Int, format: MediaFormat) {
        if (stopped || ids[kind] >= 0) return
        ids[kind] = muxer.addTrack(format)
        maybeStart()
    }

    /** A track that will not come (the sound failed before it began). */
    @Synchronized
    fun abandon(kind: Int) {
        if (stopped || started || ids[kind] >= 0) return
        expected--
        maybeStart()
    }

    private fun maybeStart() {
        if (started || ids.count { it >= 0 } < expected || expected <= 0) return
        muxer.start()
        started = true
        for ((k, b, i) in early) put(k, b, i)
        early.clear()
    }

    @Synchronized
    fun write(kind: Int, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (stopped || info.size <= 0) return
        if (!started) {
            // The sound never gave its format (a silent or blocked source): go on with the picture alone.
            if (kind == VIDEO && ++earlyVideo > 150 && ids[AUDIO] < 0 && expected > 1) { abandon(AUDIO); if (started) { put(kind, buf, info); return } }
            if (early.size > 3000) early.removeAt(0)
            val copy = ByteBuffer.allocateDirect(info.size)
            buf.position(info.offset); buf.limit(info.offset + info.size)
            copy.put(buf); copy.flip()
            val i = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
            early += Triple(kind, copy, i)
            return
        }
        put(kind, buf, info)
    }

    private fun put(kind: Int, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        val id = ids[kind]
        if (id < 0) return
        if (info.presentationTimeUs <= last[kind]) info.presentationTimeUs = last[kind] + 1
        last[kind] = info.presentationTimeUs
        buf.position(info.offset); buf.limit(info.offset + info.size)
        muxer.writeSampleData(id, buf, info)
        if (kind == VIDEO) videoSamples++
    }

    /** True when the file is a complete MP4. */
    @Synchronized
    fun stop(): Boolean {
        if (stopped) return false
        stopped = true
        val ok = try {
            if (started && videoSamples > 0) { muxer.stop(); true } else false
        } catch (e: Exception) {
            Log.e("Mux", "stop", e); false
        }
        runCatching { muxer.release() }
        return ok
    }
}
