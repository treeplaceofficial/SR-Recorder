package com.srrecorder.app.rec.engine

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
data class Pick(
    val codec: String, val mime: String, val w: Int, val h: Int, val fps: Int, val bitrate: Int,
    /** MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_*; only modes the encoder takes. */
    val mode: Int = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR,
    /** H.264 High or HEVC Main when the encoder offers it; 0 = the encoder's own choice. */
    val profile: Int = 0,
    val keySec: Int = 1,
)

/** What the best encoder of one type can do at one size: for honest choices in the settings. */
data class Caps(val name: String, val hardware: Boolean, val maxBitrate: Int, val maxFps: Int, val vbr: Boolean, val cbr: Boolean, val cq: Boolean)

object Encoders {
    private const val TAG = "Encoders"

    private fun hardware(i: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 29) i.isHardwareAccelerated
        else !(i.name.startsWith("OMX.google.") || i.name.startsWith("c2.android.") || i.name.contains("sw", true))

    fun has(mime: String): Boolean = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { i ->
        i.isEncoder && i.supportedTypes.any { it.equals(mime, true) }
    }

    /**
     * The encoder to record with. [fps] 0 means [maxFps]; [bitrate] 0 is the optimal amount for the size,
     * -1 the most worth having. [mode] 0 VBR, 1 CBR, 2 CQ (each falls back to VBR when the encoder lacks it).
     */
    fun pick(hevc: Boolean, w: Int, h: Int, fps: Int, bitrate: Int, mode: Int = 0, keySec: Int = 1, maxFps: Int = 60): Pick? {
        val want = if (fps <= 0) maxFps else fps
        val mimes = if (hevc) listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC) else listOf(MediaFormat.MIMETYPE_VIDEO_AVC)
        val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        for (mime in mimes) {
            val infos = all.filter { i -> i.isEncoder && i.supportedTypes.any { it.equals(mime, true) } }
                .sortedByDescending { hardware(it) }
            for (info in infos) {
                val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: continue
                if (caps.colorFormats.none { it == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface }) continue
                val vc = caps.videoCapabilities ?: continue
                val fit = fit(vc, w, h, want) ?: continue
                val isHevc = mime == MediaFormat.MIMETYPE_VIDEO_HEVC
                val br = (when {
                    bitrate > 0 -> bitrate
                    bitrate < 0 -> Geometry.autoBitrate(fit.first, fit.second, fit.third, isHevc, max = true)
                    else -> Geometry.autoBitrate(fit.first, fit.second, fit.third, isHevc)
                }).coerceIn(vc.bitrateRange.lower, vc.bitrateRange.upper)
                val ec = caps.encoderCapabilities
                val m = when (mode) {
                    1 -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                    2 -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ
                    else -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
                }.let { if (runCatching { ec?.isBitrateModeSupported(it) == true }.getOrDefault(false)) it else MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR }
                val want = if (isHevc) MediaCodecInfo.CodecProfileLevel.HEVCProfileMain else MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                val prof = if (caps.profileLevels.any { it.profile == want }) want else 0
                return Pick(info.name, mime, fit.first, fit.second, fit.third, br, m, prof, keySec.coerceIn(1, 10))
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

    /** The best encoder of a type (hardware first) and what it can do at this size. */
    fun caps(hevc: Boolean, w: Int, h: Int): Caps? {
        val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val info = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { i -> i.isEncoder && i.supportedTypes.any { it.equals(mime, true) } }
            .sortedByDescending { hardware(it) }.firstOrNull() ?: return null
        val c = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: return null
        val vc = c.videoCapabilities ?: return null
        val aw = Geometry.align(w, vc.widthAlignment)
        val ah = Geometry.align(h, vc.heightAlignment)
        val top = runCatching { vc.getSupportedFrameRatesFor(aw, ah).upper.toInt() }.getOrDefault(vc.supportedFrameRates.upper)
        val ec = c.encoderCapabilities
        fun has(m: Int) = runCatching { ec?.isBitrateModeSupported(m) == true }.getOrDefault(false)
        return Caps(info.name, hardware(info), vc.bitrateRange.upper, top,
            has(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR), has(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR),
            has(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ) && runCatching { vc.isSizeSupported(aw, ah) }.getOrDefault(false) && cqFits(c, aw, ah))
    }

    /** Some phones offer CQ only for tiny pictures (a separate encoder); it must take the whole size. */
    private fun cqFits(c: MediaCodecInfo.CodecCapabilities, w: Int, h: Int): Boolean =
        runCatching { (c.encoderCapabilities?.qualityRange?.upper ?: 0) > 0 && c.videoCapabilities?.isSizeSupported(w, h) == true }.getOrDefault(false)

    /** H.265 when the phone encodes it in hardware at this size, otherwise H.264. */
    fun bestHevc(w: Int, h: Int): Boolean = caps(true, w, h)?.let { it.hardware } ?: false

    /** A hardware encoder exists for this type (software ones only as a fallback). */
    fun hardware(mime: String): Boolean = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { i ->
        i.isEncoder && i.supportedTypes.any { it.equals(mime, true) } && hardware(i)
    }

    /**
     * For each frame rate: 2 when the encoder holds it at this size, 1 when it lists it only as possible,
     * 0 when it cannot. The list of rates in the settings comes from this.
     */
    fun rates(hevc: Boolean, w: Int, h: Int, rates: List<Int>): Map<Int, Int> {
        val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { i -> i.isEncoder && i.supportedTypes.any { it.equals(mime, true) } }.sortedByDescending { hardware(it) }
        val vc = infos.firstNotNullOfOrNull { runCatching { it.getCapabilitiesForType(mime).videoCapabilities }.getOrNull() } ?: return rates.associateWith { 1 }
        val aw = Geometry.align(w, vc.widthAlignment)
        val ah = Geometry.align(h, vc.heightAlignment)
        return rates.associateWith { r ->
            when {
                !vc.isSizeSupported(aw, ah) -> 1
                runCatching { vc.areSizeAndRateSupported(aw, ah, r.toDouble()) }.getOrDefault(false) -> 2
                runCatching { vc.getSupportedFrameRatesFor(aw, ah).upper >= r }.getOrDefault(false) -> 1
                else -> 0
            }
        }
    }

    /** The same format without the profile: for encoders that refuse one they list. */
    fun plainFormat(p: Pick): MediaFormat = videoFormat(p.copy(profile = 0))

    fun videoFormat(p: Pick): MediaFormat = MediaFormat.createVideoFormat(p.mime, p.w, p.h).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, p.bitrate)
        setInteger(MediaFormat.KEY_FRAME_RATE, p.fps)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, p.keySec)
        setInteger(MediaFormat.KEY_BITRATE_MODE, p.mode)
        if (p.mode == MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ) setInteger(MediaFormat.KEY_QUALITY, 100)
        if (p.profile != 0) setInteger(MediaFormat.KEY_PROFILE, p.profile)
        // A still screen gives no new frames: the encoder repeats the last one so the video keeps time.
        // Not sooner than 100 ms: a repeat close before a real frame would only add a doubled frame.
        setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
        if (Build.VERSION.SDK_INT >= 29) setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, p.fps.toFloat())
    }
}

/** The muxer that is written now; a new file (size limit) swaps it while recording goes on. */
class MuxRef {
    @Volatile lateinit var m: Mux
}

/**
 * MediaMuxer that waits until every track has its format, keeps samples that came early,
 * starts its file at the first whole picture, and never writes a time that goes back.
 */
class Mux(fd: FileDescriptor, tracks: Int) {
    companion object { const val VIDEO = 0; const val AUDIO = 1; const val AUDIO2 = 2 }

    private val muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var expected = tracks
    private val ids = IntArray(3) { -1 }
    private val formats = arrayOfNulls<MediaFormat>(3)
    private val last = LongArray(3) { -1 }
    private var started = false
    private var stopped = false
    private var zero = -1L
    private val early = ArrayList<Triple<Int, ByteBuffer, MediaCodec.BufferInfo>>()
    private var earlyVideo = 0
    @Volatile var videoSamples = 0
        private set
    @Volatile var bytes = 0L
        private set

    @Synchronized
    fun add(kind: Int, format: MediaFormat) {
        if (stopped || ids[kind] >= 0) return
        formats[kind] = format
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

    /** The next file of the same recording, already knowing every format. */
    @Synchronized
    fun successor(fd: FileDescriptor): Mux {
        val n = Mux(fd, ids.count { it >= 0 })
        for (k in 0..2) formats[k]?.let { if (ids[k] >= 0) n.add(k, it) }
        return n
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
            if (kind == VIDEO && ++earlyVideo > 150 && expected > 1) {
                for (k in 1..2) if (ids[k] < 0) abandon(k)
                if (started) { put(kind, buf, info); return }
            }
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
        if (zero < 0) {
            // The file begins with a whole picture; sound before it belongs to the file before.
            if (kind != VIDEO || info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME == 0) return
            zero = info.presentationTimeUs
        }
        val t = info.presentationTimeUs - zero
        if (t < 0) return
        val pts = if (t <= last[kind]) last[kind] + 1 else t
        last[kind] = pts
        val i = MediaCodec.BufferInfo().apply { set(info.offset, info.size, pts, info.flags) }
        buf.position(info.offset); buf.limit(info.offset + info.size)
        muxer.writeSampleData(id, buf, i)
        bytes += info.size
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
