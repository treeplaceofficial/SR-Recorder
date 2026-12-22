package com.srrecorder.app.rec.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.srrecorder.app.core.Prefs
import com.srrecorder.app.media.Storage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The advanced way: MediaCodec for the picture and the sound, MediaMuxer for the MP4.
 * Pause cuts the time line, so one file comes out without gaps; a size limit starts the next file
 * without stopping the encoders.
 */
class CodecEngine(
    private val ctx: Context,
    private val out: Storage.Out,
    private val pick: Pick,
    private val prefs: Prefs,
    private val projection: MediaProjection?,
) : Engine {
    private val tag = "CodecEngine"
    private val clock = PauseClock()
    private lateinit var mux: MuxRef
    private lateinit var codec: MediaCodec
    private lateinit var input: Surface
    private val thread = HandlerThread("rec-video").apply { start() }
    private val handler = Handler(thread.looper)
    private var audio: AudioCapture? = null
    private val eos = CountDownLatch(1)
    private var baseUs = 0L
    @Volatile private var needKey = false
    private var shift = Long.MIN_VALUE
    @Volatile private var stopping = false
    @Volatile var frames = 0L
        private set
    var audioNote = AudioCapture.NOTE_NONE
        private set
    var audioTracks = 0
        private set

    override var onError: ((Throwable) -> Unit)? = null
    override val surface: Surface get() = input
    override val hasAudio get() = audio != null
    val micSession get() = audio?.micSession ?: 0
    /** Milliseconds the phone's own sound has been silent; -1 when it is not recorded. */
    val innerSilentMs get() = audio?.let { if (prefs.needsInner) it.innerSilentMs else -1L } ?: -1L
    /** Bytes written into the current file (for the size limit). */
    val fileBytes get() = mux.m.bytes

    override fun prepare() {
        baseUs = System.nanoTime() / 1000
        // The muxer must know how many tracks to wait for, so the sound opens first.
        mux = MuxRef()
        if (prefs.hasAudio) {
            val a = AudioCapture(ctx, projection, prefs, mux, clock, baseUs)
            if (a.prepare()) { audio = a; audioTracks = a.tracks }
            audioNote = a.note
        }
        mux.m = Mux(out.pfd.fileDescriptor, 1 + audioTracks, prefs.safeFile && pick.mime != Encoders.AV1)
        codec = MediaCodec.createByCodecName(pick.codec)
        val cb = object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(c: MediaCodec, index: Int) {}

            override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                try {
                    val buf = c.getOutputBuffer(index)
                    if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        // Frames carry the system clock; a phone that stamps them otherwise is moved onto it.
                        if (shift == Long.MIN_VALUE) shift = if (kotlin.math.abs(info.presentationTimeUs - baseUs) > 5_000_000L) baseUs - info.presentationTimeUs else 0L
                        val t = clock.map(info.presentationTimeUs + shift)
                        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        if (t >= baseUs && (!needKey || key)) {
                            needKey = false
                            info.presentationTimeUs = t - baseUs
                            mux.m.write(Mux.VIDEO, buf, info)
                            frames++
                        }
                    }
                    c.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) eos.countDown()
                } catch (e: Exception) {
                    if (!stopping) onError?.invoke(e)
                    eos.countDown()
                }
            }

            override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
                Log.e(tag, "codec", e)
                if (!stopping) onError?.invoke(e)
                eos.countDown()
            }

            override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
                runCatching { mux.m.add(Mux.VIDEO, format) }.onFailure { if (!stopping) onError?.invoke(it) }
            }
        }
        codec.setCallback(cb, handler)
        try {
            codec.configure(Encoders.videoFormat(pick).also(::steady), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (e: Exception) {
            // Some encoders list a profile or mode they then refuse: the plain format always works.
            Log.w(tag, "configure with profile ${pick.profile} mode ${pick.mode} failed, trying the plain format", e)
            codec.reset()
            codec.setCallback(cb, handler)
            codec.configure(Encoders.plainFormat(pick).apply { setInteger(MediaFormat.KEY_BITRATE_MODE, android.media.MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) }.also(::steady), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        input = codec.createInputSurface()
        codec.start()
        Log.i(tag, "video ${pick.codec} ${pick.w}x${pick.h}@${pick.fps} ${pick.bitrate / 1000}k, audio tracks=$audioTracks")
    }

    /**
     * A whole picture every few seconds by the clock, not by the frame count: a still screen sends few
     * frames, and the crash-safe file can only close a piece of the video at a whole picture.
     */
    private val keyTick = object : Runnable {
        override fun run() {
            if (stopping) return
            runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
            handler.postDelayed(this, pick.keySec.coerceIn(1, 10) * 1000L)
        }
    }

    override fun start() {
        audio?.start()
        handler.postDelayed(keyTick, pick.keySec.coerceIn(1, 10) * 1000L)
    }

    override fun pause() {
        clock.pause(System.nanoTime() / 1000)
    }

    override fun resume() {
        clock.resume(System.nanoTime() / 1000)
        key()
    }

    override fun key() {
        needKey = true
        runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
    }

    /**
     * Constant frame rate: when the screen stands still, the last frame is repeated at the frame rate,
     * so editors and sites that dislike a changing rate get an even one.
     */
    private fun steady(f: MediaFormat) {
        if (prefs.cfr) f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / pick.fps.coerceAtLeast(1))
    }

    /** The bitrate now asked of the encoder; it can change while recording (heat). */
    @Volatile var bitrate = pick.bitrate
        private set

    /** Changes the bitrate without stopping: used when the phone gets very hot. */
    fun setBitrate(bps: Int) {
        val v = bps.coerceAtLeast(1_000_000)
        if (runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, v) }) }.isSuccess) bitrate = v
    }

    /**
     * The next file takes over at once; the one before is finished on its own thread.
     * [done] gets whether the finished file is complete.
     */
    fun rotate(next: Storage.Out, done: (Boolean) -> Unit) {
        val old = mux.m
        mux.m = old.successor(next.pfd.fileDescriptor)
        key()
        Thread({
            Thread.sleep(400) // samples already on their way still land in the old file
            done(old.stop())
        }, "rec-rotate").start()
    }

    override fun stop(): Boolean {
        stopping = true
        handler.removeCallbacks(keyTick)
        runCatching { audio?.stop() }
        runCatching { codec.signalEndOfInputStream() }
        eos.await(3, TimeUnit.SECONDS)
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { input.release() }
        thread.quitSafely()
        return mux.m.stop()
    }

    override fun release() {
        stopping = true
        runCatching { audio?.release() }
        runCatching { codec.release() }
        thread.quitSafely()
    }
}
