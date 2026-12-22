package com.srrecorder.app.rec.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.util.Log
import com.srrecorder.app.core.Prefs

/**
 * Microphone, the phone's own sound (Android 10+, only from apps that allow it), or both —
 * mixed into one track or kept as two — encoded to AAC with times on the same clock as the picture.
 */
class AudioCapture(
    private val ctx: Context,
    private val projection: MediaProjection?,
    private val p: Prefs,
    private val mux: MuxRef,
    private val clock: PauseClock,
    private val baseUs: Long,
) {
    companion object {
        private const val TAG = "AudioCapture"
        const val NOTE_NONE = 0
        const val NOTE_NO_MIC = 1
        const val NOTE_NO_INNER = 2
        const val NOTE_NO_PERMISSION = 3

        /** Whether this phone offers a microphone without its processing (noise cancelling, gain). */
        fun hasRaw(ctx: Context): Boolean =
            ctx.getSystemService(AudioManager::class.java).getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"

        /** A microphone the person can pick: the key kept in the settings and its kind. */
        class Input(val key: String, val type: Int, val address: String, val product: String)

        private val PICKABLE = setOf(
            android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC, android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
            android.media.AudioDeviceInfo.TYPE_USB_DEVICE, android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
        )

        /**
         * The microphones the phone reports now. Bluetooth headsets are left out: their microphone needs a call-style
         * connection that a recorder cannot hold open honestly.
         */
        fun inputs(ctx: Context): List<Input> = runCatching {
            ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
                .filter { it.type in PICKABLE }
                .map { Input("${it.type}:${it.address}", it.type, it.address.orEmpty(), it.productName?.toString().orEmpty()) }
                .distinctBy { it.key }
        }.getOrDefault(emptyList())

        private fun device(ctx: Context, key: String): android.media.AudioDeviceInfo? {
            if (key.isEmpty()) return null
            return runCatching {
                ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
                    .firstOrNull { "${it.type}:${it.address}" == key }
            }.getOrNull()
        }
    }

    private val rate = p.sampleRate
    private val channels = if (p.stereo) 2 else 1
    @Volatile private var mic: AudioRecord? = null
    @Volatile private var inner: AudioRecord? = null
    /** The main sound track: the microphone, the phone, or both mixed. */
    private var enc: MediaCodec? = null
    /** The phone's sound on its own track (split mode). */
    private var enc2: MediaCodec? = null
    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile var failed: Throwable? = null
        private set
    var note = NOTE_NONE
        private set
    /** How long the phone's own sound has been fully silent (an app may forbid recording it). */
    @Volatile var innerSilentMs = 0L
        private set
    private var suppressor: android.media.audiofx.NoiseSuppressor? = null

    /** How many sound tracks the file gets. */
    val tracks get() = (if (enc != null) 1 else 0) + (if (enc2 != null) 1 else 0)
    private val split get() = enc2 != null

    private fun format() = AudioFormat.Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setSampleRate(rate)
        .setChannelMask(if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO)
        .build()

    private fun bufSize(): Int {
        val min = AudioRecord.getMinBufferSize(rate, if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // Half a second of room: a busy phone may be late to read without losing sound.
        return maxOf(if (min > 0) min * 2 else 8192, rate * channels * 2 / 2)
    }

    /** AAC-LC, or HE-AAC when chosen (smaller files at low bitrates); LC is the fallback. */
    private fun encoder(): MediaCodec? = (if (p.audioCodec == 1) aac(MediaCodecInfo.CodecProfileLevel.AACObjectHE, p.audioBitrate.coerceIn(32, 128)) else null)
        ?: aac(MediaCodecInfo.CodecProfileLevel.AACObjectLC, p.audioBitrate.coerceIn(64, 320))

    private fun aac(profile: Int, kbps: Int): MediaCodec? = runCatching {
        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, profile)
            setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply { configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }
    }.onFailure { Log.e(TAG, "aac $profile", it) }.getOrNull()

    /** Opens what can be opened. False when there is no sound at all. */
    fun prepare(): Boolean {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            note = NOTE_NO_PERMISSION
            return false
        }
        if (p.needsMic) {
            mic = openMic()
            if (mic == null) note = NOTE_NO_MIC
        }
        if (p.needsInner) {
            inner = openInner()
            if (inner == null) note = NOTE_NO_INNER
        }
        if (mic == null && inner == null) return false
        enc = encoder()
        if (enc == null) { releaseRecords(); return false }
        if (p.split && mic != null && inner != null) enc2 = encoder()
        return true
    }

    fun start() {
        val e = enc ?: return
        e.start()
        enc2?.start()
        mic?.startRecording()
        inner?.startRecording()
        running = true
        thread = Thread({ loop(e, enc2) }, "rec-audio").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    private fun loop(e: MediaCodec, e2: MediaCodec?) {
        val frames = 1024
        val n = frames * channels
        val a = ShortArray(n)
        val b = ShortArray(n)
        val fifo = ShortArray(rate * channels) // up to a second of inner sound waiting to be mixed
        var fifoLen = 0
        val micGain = p.micBoost / 100f
        val innerGain = p.innerVolume / 100f
        var anchor = -1L
        var since = 0L
        var framesRead = 0L
        var lastPts = -1L
        val stamp = AudioTimestamp()
        val info = MediaCodec.BufferInfo()
        val info2 = MediaCodec.BufferInfo()
        try {
            while (running) {
                val got: Int
                val m = mic
                val i = inner
                var withInner = false
                if (m != null) {
                    got = m.read(a, 0, n)
                    if (got <= 0) { if (got < 0) broken(got, true); continue }
                    Mix.gain(a, got, micGain)
                    if (i != null) {
                        // The inner sound may come in bursts or not at all when nothing plays: never wait for it.
                        val room = fifo.size - fifoLen
                        if (room < n) { System.arraycopy(fifo, n - room, fifo, 0, fifoLen - (n - room)); fifoLen -= n - room }
                        val r = i.read(fifo, fifoLen, n, AudioRecord.READ_NON_BLOCKING)
                        if (r > 0) fifoLen += r
                        val take = minOf(got, fifoLen)
                        java.util.Arrays.fill(b, 0, got, 0)
                        System.arraycopy(fifo, 0, b, 0, take)
                        System.arraycopy(fifo, take, fifo, 0, fifoLen - take)
                        fifoLen -= take
                        withInner = true
                        silence(b, got)
                        Mix.gain(b, got, innerGain)
                        if (e2 == null) Mix.into(a, b, got, 1f)
                    }
                } else if (i != null) {
                    got = i.read(a, 0, n)
                    if (got <= 0) { if (got < 0) broken(got, false); continue }
                    silence(a, got)
                    Mix.gain(a, got, innerGain)
                } else break
                val count = got / channels
                if (restarted) { restarted = false; framesRead = 0; anchor = -1 }
                val first = framesRead
                framesRead += count
                if (clock.paused) { anchor = -1; drain(e, info, false, Mux.AUDIO); if (e2 != null) drain(e2, info2, false, Mux.AUDIO2); continue }
                val nowUs = System.nanoTime() / 1000
                // The system says when a frame was heard; that time is on the same clock as the picture.
                val src = m ?: i
                val heard = if (src != null && src.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS && stamp.nanoTime > 0) {
                    (stamp.nanoTime + (first - stamp.framePosition) * 1_000_000_000L / rate) / 1000
                } else -1L
                // A sound read now was heard a moment ago, never in the future and never seconds back:
                // a time outside that comes from a broken driver, so count from the clock instead.
                var pts = if (heard > 0 && heard <= nowUs + 200_000 && heard >= nowUs - 3_000_000) {
                    anchor = -1
                    heard
                } else {
                    if (anchor < 0) { anchor = nowUs - count * 1_000_000L / rate; since = 0 }
                    anchor + since * 1_000_000L / rate
                }
                since += count
                if (pts <= lastPts) pts = lastPts + 1
                lastPts = pts
                feed(e, a, got, pts)
                drain(e, info, false, Mux.AUDIO)
                if (e2 != null && withInner) {
                    feed(e2, b, got, pts)
                    drain(e2, info2, false, Mux.AUDIO2)
                }
            }
            end(e, info, Mux.AUDIO)
            if (e2 != null) end(e2, info2, Mux.AUDIO2)
        } catch (t: Throwable) {
            Log.e(TAG, "loop", t)
            failed = t
            mux.m.abandon(Mux.AUDIO)
            mux.m.abandon(Mux.AUDIO2)
        }
    }

    private fun silence(pcm: ShortArray, n: Int) {
        var loud = false
        for (k in 0 until n) if (pcm[k].toInt() != 0) { loud = true; break }
        innerSilentMs = if (loud) 0 else innerSilentMs + n / channels * 1000L / rate
    }

    private fun end(e: MediaCodec, info: MediaCodec.BufferInfo, kind: Int) {
        val idx = e.dequeueInputBuffer(10_000)
        if (idx >= 0) e.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(e, info, true, kind)
    }

    private var errors = 0
    private var restarted = false

    /** A read failed: wait, and when the sound service has restarted (dead object), open the source again. */
    private fun broken(code: Int, isMic: Boolean) {
        if (errors++ % 50 == 0) Log.w(TAG, "read error $code (mic=$isMic), $errors so far")
        Thread.sleep(20)
        if (code != AudioRecord.ERROR_DEAD_OBJECT || errors % 25 != 0) return
        runCatching {
            val old = if (isMic) mic else inner
            runCatching { old?.stop() }; runCatching { old?.release() }
            val fresh = if (isMic) openMic() else openInner()
            fresh?.startRecording()
            if (isMic) mic = fresh else inner = fresh
            restarted = true
            Log.i(TAG, "reopened ${if (isMic) "mic" else "inner"}: ${fresh != null}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun openMic(): AudioRecord? {
        val sources = buildList {
            if (p.micRaw && hasRaw(ctx)) add(MediaRecorder.AudioSource.UNPROCESSED)
            add(MediaRecorder.AudioSource.MIC)
        }
        for (src in sources) {
            val r = runCatching {
                AudioRecord.Builder().setAudioSource(src).setAudioFormat(format()).setBufferSizeInBytes(bufSize()).build()
                    .takeIf { it.state == AudioRecord.STATE_INITIALIZED } ?: error("mic not initialized")
            }.onFailure { Log.w(TAG, "mic $src", it) }.getOrNull()
            if (r != null) {
                // The microphone the person picked; when it is gone (a headset unplugged), the phone's own choice.
                device(ctx, p.micDevice)?.let { d -> runCatching { r.setPreferredDevice(d) } }
                // The phone's own noise suppression, when asked for and when the phone has it.
                if (p.micClean && android.media.audiofx.NoiseSuppressor.isAvailable()) {
                    suppressor = runCatching { android.media.audiofx.NoiseSuppressor.create(r.audioSessionId)?.apply { enabled = true } }.getOrNull()
                }
                return r
            }
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private fun openInner(): AudioRecord? {
        val mp = projection
        if (Build.VERSION.SDK_INT < 29 || mp == null) return null
        return runCatching {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(mp)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            AudioRecord.Builder().setAudioFormat(format()).setBufferSizeInBytes(bufSize()).setAudioPlaybackCaptureConfig(cfg).build()
                .takeIf { it.state == AudioRecord.STATE_INITIALIZED } ?: error("inner not initialized")
        }.onFailure { Log.w(TAG, "inner", it) }.getOrNull()
    }

    private fun feed(e: MediaCodec, pcm: ShortArray, count: Int, ptsUs: Long) {
        var off = 0
        var pts = ptsUs
        var tries = 0
        while (off < count) {
            val idx = e.dequeueInputBuffer(25_000)
            if (idx < 0) {
                // The encoder is behind: wait a little (the recorder holds half a second), then let this piece go.
                if (++tries < 8) continue else return
            }
            val buf = e.getInputBuffer(idx) ?: return
            buf.clear()
            val shorts = minOf(count - off, buf.capacity() / 2)
            buf.asShortBuffer().put(pcm, off, shorts)
            e.queueInputBuffer(idx, 0, shorts * 2, pts, 0)
            off += shorts
            pts += (shorts / channels) * 1_000_000L / rate
        }
    }

    private fun drain(e: MediaCodec, info: MediaCodec.BufferInfo, toEnd: Boolean, kind: Int) {
        val until = System.currentTimeMillis() + 1500
        while (true) {
            val idx = e.dequeueOutputBuffer(info, if (toEnd) 10_000 else 0)
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> mux.m.add(kind, e.outputFormat)
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!toEnd || System.currentTimeMillis() > until) return
                idx >= 0 -> {
                    val buf = e.getOutputBuffer(idx)
                    if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val t = clock.map(info.presentationTimeUs)
                        if (t >= 0 && t >= baseUs) {
                            info.presentationTimeUs = t - baseUs
                            mux.m.write(kind, buf, info)
                        }
                    }
                    e.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    /** The microphone session, to tell whether the system silenced it for another app. */
    val micSession get() = mic?.audioSessionId ?: 0

    fun stop() {
        running = false
        thread?.join(2500)
        thread = null
        release()
    }

    private fun releaseRecords() {
        runCatching { suppressor?.release() }; suppressor = null
        runCatching { mic?.stop() }; runCatching { mic?.release() }; mic = null
        runCatching { inner?.stop() }; runCatching { inner?.release() }; inner = null
    }

    fun release() {
        releaseRecords()
        runCatching { enc?.stop() }; runCatching { enc?.release() }; enc = null
        runCatching { enc2?.stop() }; runCatching { enc2?.release() }; enc2 = null
    }
}
