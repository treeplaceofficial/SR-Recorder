package com.recora.app.rec.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.recora.app.core.Prefs
import com.recora.app.media.Storage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The advanced way: MediaCodec for the picture and the sound, MediaMuxer for the MP4.
 * Pause cuts the time line, so one file comes out without gaps.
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
    private lateinit var mux: Mux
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
    var audioNote = AudioCapture.NOTE_NONE
        private set

    override var onError: ((Throwable) -> Unit)? = null
    override val surface: Surface get() = input
    override val hasAudio get() = audio != null

    override fun prepare() {
        baseUs = System.nanoTime() / 1000
        var tracks = 1
        // The muxer waits for both tracks; when the sound cannot open, it is told not to wait.
        mux = Mux(out.pfd.fileDescriptor, if (prefs.hasAudio) 2 else 1)
        if (prefs.hasAudio) {
            val a = AudioCapture(ctx, projection, prefs, mux, clock, baseUs)
            if (a.prepare()) { audio = a; tracks = 2 } else { mux.abandon(Mux.AUDIO) }
            audioNote = a.note
        }
        codec = MediaCodec.createByCodecName(pick.codec)
        codec.setCallback(object : MediaCodec.Callback() {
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
                            mux.write(Mux.VIDEO, buf, info)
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
                runCatching { mux.add(Mux.VIDEO, format) }.onFailure { if (!stopping) onError?.invoke(it) }
            }
        }, handler)
        codec.configure(Encoders.videoFormat(pick), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        input = codec.createInputSurface()
        codec.start()
        Log.i(tag, "video ${pick.codec} ${pick.w}x${pick.h}@${pick.fps} ${pick.bitrate / 1000}k, tracks=$tracks")
    }

    override fun start() {
        audio?.start()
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

    override fun stop(): Boolean {
        stopping = true
        runCatching { audio?.stop() }
        runCatching { codec.signalEndOfInputStream() }
        eos.await(3, TimeUnit.SECONDS)
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { input.release() }
        thread.quitSafely()
        return mux.stop()
    }

    override fun release() {
        stopping = true
        runCatching { audio?.release() }
        runCatching { codec.release() }
        thread.quitSafely()
    }
}
