package com.zenkai.recorder.rec.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.zenkai.recorder.core.Prefs
import com.zenkai.recorder.media.Storage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The advanced way: MediaCodec for the picture and the sound, MediaMuxer for the MP4.
 * Pause cuts the time line, so one file comes out without gaps; a size limit starts the next file
 * without stopping the encoders. When the screen turns or the encoder fails, [next] puts another video
 * encoder and another file in place while the sound goes on.
 */
class CodecEngine(
    private val ctx: Context,
    private val out: Storage.Out,
    private val pick: Pick,
    private val prefs: Prefs,
    private val projection: MediaProjection?,
    /** Every slot of the time grid gets a picture; the compositor puts the frames in their slots. */
    private val strict: Boolean = false,
) : Engine {
    private val tag = "CodecEngine"
    private val clock = PauseClock()
    private lateinit var mux: MuxRef
    private lateinit var video: Video
    private var audio: AudioCapture? = null
    private var baseUs = 0L
    @Volatile private var stopping = false

    /** New screen frames, second by second. */
    val meter = FpsMeter(pick.fps)
    val pacing = Pacing()
    var audioNote = AudioCapture.NOTE_NONE
        private set
    var audioTracks = 0
        private set
    /** When (elapsedRealtime) the last picture came out of the encoder; 0 before the first one. */
    @Volatile var lastFrameAt = 0L
        private set
    /** The same for a new picture of the screen, not a repeat. */
    @Volatile var freshAt = 0L
        private set

    override var onError: ((Throwable) -> Unit)? = null
    /** The video encoder failed: the recording can go on with another one ([next]). */
    var onVideoError: ((Throwable) -> Unit)? = null
    /** The file cannot be written any more. */
    var onBroken: ((Throwable) -> Unit)? = null
    /** More frames come than the encoder was told to let in: something must drop them before it. */
    var onFlood: (() -> Unit)? = null
    var onSound: ((String) -> Unit)? = null

    override val surface: Surface get() = video.input
    override val hasAudio get() = audio != null
    val sound get() = audio
    val micSession get() = audio?.micSession ?: 0
    /** Milliseconds the phone's own sound has been silent; -1 when it is not recorded. */
    val innerSilentMs get() = audio?.let { if (prefs.needsInner) it.innerSilentMs else -1L } ?: -1L
    /** Bytes written into the current file (for the size limit). */
    val fileBytes get() = mux.m.bytes
    /** The encoder in use now. */
    val current get() = video.pick
    val bitrate get() = video.bitrate

    /** Recorded time (µs from the start, pauses left out) of a moment of the system clock; -1 inside a pause. */
    fun recorded(rawUs: Long): Long { val t = clock.map(rawUs); return if (t < baseUs) -1 else t - baseUs }
    private fun nowUs() = System.nanoTime() / 1000

    /** New screen frames in the last second, never more than chosen. */
    fun liveFps(): Int { val t = recorded(nowUs()); return if (t < 0) 0 else meter.live(t) }

    /** What the compositor needs to put frames into the encoder at the right times. */
    inner class Pacing {
        val fps get() = pick.fps
        val strict get() = this@CodecEngine.strict
        fun recorded(rawUs: Long) = this@CodecEngine.recorded(rawUs)
        /** The encoder's time stamp (ns) for a moment of recorded time. */
        fun stamp(t: Long) = (baseUs + t) * 1000
        fun count(t: Long, fresh: Boolean) { if (fresh) freshAt = android.os.SystemClock.elapsedRealtime(); meter.frame(t, fresh) }
    }

    private inner class Video(val pick: Pick, @Volatile var m: Mux) {
        private val thread = HandlerThread("rec-video").apply { start() }
        val handler = Handler(thread.looper)
        private val codec = MediaCodec.createByCodecName(pick.codec)
        lateinit var input: Surface
        private val eos = CountDownLatch(1)
        private val grid = TimeGrid(pick.fps)
        @Volatile var needKey = false
        private var shift = Long.MIN_VALUE
        private val repeats = Repeats()
        private var flooded = false
        @Volatile private var closing = false
        /** The encoder has failed: there is nothing to wait for. */
        @Volatile var dead = false
            private set
        @Volatile var bitrate = pick.bitrate
            private set
        val first = CountDownLatch(1)
        /** Recorded time of the last picture written. */
        @Volatile var lastPts = -1L
            private set

        private fun failed(e: Throwable) {
            dead = true
            if (!stopping && !closing) (onVideoError ?: onError)?.invoke(e)
            eos.countDown()
        }

        private val cb = object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(c: MediaCodec, index: Int) {}

            override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                try {
                    val buf = c.getOutputBuffer(index)
                    if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) frame(buf, info)
                    c.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) eos.countDown()
                } catch (e: Exception) {
                    failed(e)
                }
            }

            override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
                Log.e(tag, "codec", e)
                failed(e)
            }

            override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
                runCatching { m.add(Mux.VIDEO, coloured(format)) }.onFailure { failed(it) }
            }
        }

        private fun frame(buf: java.nio.ByteBuffer, info: MediaCodec.BufferInfo) {
            first.countDown()
            lastFrameAt = android.os.SystemClock.elapsedRealtime()
            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
            val t: Long
            if (strict) t = info.presentationTimeUs - baseUs // already the time of its slot
            else {
                // Frames carry the system clock; a phone that stamps them otherwise is moved onto it.
                if (shift == Long.MIN_VALUE) shift = if (kotlin.math.abs(info.presentationTimeUs - nowUs()) > 5_000_000L) nowUs() - info.presentationTimeUs else 0L
                t = recorded(info.presentationTimeUs + shift)
            }
            if (t < 0 || (needKey && !key)) return
            needKey = false
            info.presentationTimeUs = if (strict) t else grid.place(t)
            if (!strict) {
                // The encoder itself repeats a still picture after 100 ms: that is not a new frame of the screen.
                pacing.count(t, repeats.fresh(t))
                if (grid.lag > maxOf(3, pick.fps / 8)) {
                    // The encoder lets more in than it was told: start again from a whole picture, and have the rest dropped before it.
                    ask()
                    if (!flooded) { flooded = true; onFlood?.invoke() }
                }
            }
            lastPts = info.presentationTimeUs
            m.write(Mux.VIDEO, buf, info)
        }

        fun open() {
            // As told; without a profile or an odd bitrate mode; without the colour marks: some encoders refuse what they list.
            val ways = listOf(
                { Encoders.videoFormat(pick) },
                { Encoders.plainFormat(pick).apply { setInteger(MediaFormat.KEY_BITRATE_MODE, android.media.MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) } },
                { Encoders.plainFormat(pick).apply {
                    setInteger(MediaFormat.KEY_BITRATE_MODE, android.media.MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                    setInteger(MediaFormat.KEY_COLOR_STANDARD, 0); setInteger(MediaFormat.KEY_COLOR_RANGE, 0); setInteger(MediaFormat.KEY_COLOR_TRANSFER, 0)
                } },
            )
            var err: Exception? = null
            for ((i, way) in ways.withIndex()) {
                try {
                    if (i > 0) codec.reset()
                    codec.setCallback(cb, handler)
                    codec.configure(way().also(::pace), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    err = null
                    break
                } catch (e: Exception) {
                    Log.w(tag, "configure, way $i, profile ${pick.profile} mode ${pick.mode}", e)
                    err = e
                }
            }
            err?.let { throw it }
            input = codec.createInputSurface()
            codec.start()
            Log.i(tag, "video ${pick.codec} ${pick.w}x${pick.h}@${pick.fps} ${pick.bitrate / 1000}k strict=$strict")
        }

        /** On the strict grid the compositor repeats and drops frames; the encoder must do neither. */
        private fun pace(f: MediaFormat) {
            if (!strict) return
            f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 0)
            if (android.os.Build.VERSION.SDK_INT >= 29) { f.removeKey(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER); f.removeKey(MediaFormat.KEY_MAX_FPS_TO_ENCODER) }
        }

        private fun coloured(f: MediaFormat): MediaFormat = f.apply {
            if (!containsKey(MediaFormat.KEY_COLOR_STANDARD)) setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            if (!containsKey(MediaFormat.KEY_COLOR_RANGE)) setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            if (!containsKey(MediaFormat.KEY_COLOR_TRANSFER)) setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }

        /**
         * A whole picture every few seconds by the clock, not by the frame count: a still screen sends few
         * frames, and the crash-safe file can only close a piece of the video at a whole picture.
         */
        private val keyTick = object : Runnable {
            override fun run() {
                if (stopping || closing || dead) return
                sync()
                handler.postDelayed(this, pick.keySec.coerceIn(1, 10) * 1000L)
            }
        }

        fun begin() { handler.postDelayed(keyTick, pick.keySec.coerceIn(1, 10) * 1000L) }
        private fun sync() { runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } }
        fun ask() { needKey = true; sync() }

        fun setBitrate(bps: Int) {
            val v = bps.coerceAtLeast(1_000_000)
            if (runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, v) }) }.isSuccess) bitrate = v
        }

        /** Lets the encoder finish what it has and closes it. */
        fun close() {
            closing = true
            handler.removeCallbacks(keyTick)
            if (!dead) { runCatching { codec.signalEndOfInputStream() }; eos.await(3, TimeUnit.SECONDS) }
            drop()
        }

        fun drop() {
            closing = true
            runCatching { codec.stop() }
            runCatching { codec.release() }
            if (::input.isInitialized) runCatching { input.release() }
            thread.quitSafely()
        }
    }

    private fun safe(p: Pick) = prefs.safeFile && p.mime != Encoders.AV1

    override fun prepare() {
        baseUs = nowUs()
        // The muxer must know how many tracks to wait for, so the sound opens first.
        mux = MuxRef()
        if (prefs.hasAudio) {
            val a = AudioCapture(ctx, projection, prefs, mux, clock, baseUs)
            a.onEvent = { onSound?.invoke(it) }
            if (a.prepare()) { audio = a; audioTracks = a.tracks }
            audioNote = a.note
        }
        mux.m = Mux(out.pfd.fileDescriptor, 1 + audioTracks, safe(pick)).also(::guard)
        val v = Video(pick, mux.m)
        video = v
        v.open()
    }

    /** The storage was too slow and the bitrate went down to this (or stayed unchanged if auto-adaptation is off). */
    var onOverflow: ((Int) -> Unit)? = null
    val droppedVideoSamples: Long get() = mux.m.droppedVideoSamples
    val droppedAudioSamples: Long get() = mux.m.droppedAudioSamples
    val nonMonotonicPts: Long get() = mux.m.nonMonotonicPts
    val writerTimedOut: Boolean get() = ::mux.isInitialized && mux.m.writerTimedOut

    private fun guard(m: Mux) {
        m.onBroken = { e -> if (!stopping) onBroken?.invoke(e) }
        m.onOverflow = {
            if (prefs.heatSave) setBitrate((bitrate * 0.8).toInt())
            onOverflow?.invoke(bitrate)
        }
    }

    override fun start() {
        audio?.start()
        video.begin()
    }

    /** Whether the encoder gave its first picture within [ms]. */
    fun awaitFirst(ms: Long): Boolean = video.first.await(ms, TimeUnit.MILLISECONDS)

    override fun pause() { clock.pause(nowUs()) }

    override fun resume() {
        clock.resume(nowUs())
        key()
    }

    // On the strict grid nothing may be left out; a file cut there still begins at a whole picture.
    override fun key() { if (!strict) video.ask() }

    /** Changes the bitrate without stopping: used when the phone gets hot. */
    fun setBitrate(bps: Int) = video.setBitrate(bps)

    /**
     * The next file takes over at once; the one before is finished on its own thread.
     * [done] gets (complete, writerTimedOut).
     */
    fun rotate(next: Storage.Out, done: (Boolean, Boolean) -> Unit) {
        val old = mux.m
        val m = old.successor(next.pfd.fileDescriptor)
        mux.m = m
        video.m = m
        video.ask()
        Thread({
            Thread.sleep(400) // samples already on their way still land in the old file
            val ok = old.stop()
            done(ok, old.writerTimedOut)
        }, "rec-rotate").start()
    }

    /**
     * Another video encoder with its own file: the picture's size has changed, or the encoder failed.
     * [detach] takes the screen away from the old encoder, [attach] gives it to the new one.
     * The old file is finished on its own thread. Throws when the new encoder does not start: then nothing has changed,
     * except that the old encoder is closed when [oldFirst] is set.
     */
    fun next(o: Storage.Out, p: Pick, oldFirst: Boolean, detach: () -> Unit, attach: (Surface) -> Unit, done: (Boolean, Boolean) -> Unit) {
        val old = video
        val oldMux = mux.m
        if (oldFirst || old.dead) { detach(); old.close() }
        val m = oldMux.soundSuccessor(o.pfd.fileDescriptor, safe(p))
        val v = Video(p, m)
        try { v.open() } catch (e: Exception) { v.drop(); m.stop(); throw e }
        try { attach(v.input) } catch (e: Exception) { v.drop(); m.stop(); throw e }
        video = v
        mux.m = m
        v.begin()
        Thread({
            if (!(oldFirst || old.dead)) old.close()
            Thread.sleep(150)
            val ok = oldMux.stop()
            done(ok, oldMux.writerTimedOut)
        }, "rec-next").start()
    }

    override fun stop(): Boolean {
        val end = nowUs()
        stopping = true
        val a = audio
        // The sound is read out to the moment of the stop while the encoder finishes the picture.
        val t = Thread { runCatching { a?.stop(end) } }.apply { start() }
        video.close()
        t.join(5000)
        return mux.m.stop()
    }

    override fun release() {
        stopping = true
        runCatching { audio?.release() }
        if (::video.isInitialized) runCatching { video.drop() }
    }
}
