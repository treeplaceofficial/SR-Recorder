package com.zenkai.recorder.rec.engine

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
import com.zenkai.recorder.core.Prefs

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
                .map { Input("${it.type}:${addressOf(it)}", it.type, addressOf(it), it.productName?.toString().orEmpty()) }
                .distinctBy { it.key }
        }.getOrDefault(emptyList())

        /** The device address exists only from Android 9 (API 28); older phones get an empty one instead of a crash. */
        private fun addressOf(d: android.media.AudioDeviceInfo): String =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) d.address.orEmpty() else ""

        private fun device(ctx: Context, key: String): android.media.AudioDeviceInfo? {
            if (key.isEmpty()) return null
            return runCatching {
                ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
                    .firstOrNull { "${it.type}:${addressOf(it)}" == key }
            }.getOrNull()
        }
    }

    private val rate = p.sampleRate
    private val channels = if (p.stereo) 2 else 1
    private var micSrc: Source? = null
    private var innerSrc: Source? = null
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
            micSrc = openMic()?.let { Source(true, it) }
            if (micSrc == null) note = NOTE_NO_MIC
        }
        if (p.needsInner) {
            innerSrc = openInner()?.let { Source(false, it) }
            if (innerSrc == null) note = NOTE_NO_INNER
        }
        if (micSrc == null && innerSrc == null) return false
        enc = encoder()
        if (enc == null) { releaseRecords(); return false }
        if (p.split && micSrc != null && innerSrc != null) enc2 = encoder()
        return true
    }

    fun start() {
        val e = enc ?: return
        e.start()
        enc2?.start()
        listOfNotNull(micSrc, innerSrc).forEach { s -> runCatching { s.rec?.startRecording() }.onFailure { Log.w(TAG, "start", it) } }
        running = true
        thread = Thread({ loop(e, enc2) }, "rec-audio").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    /** Something worth a line in the report: "mic_lost", "mic_back", "inner_lost", "inner_back". */
    var onEvent: ((String) -> Unit)? = null
    /** Switched off by the person while recording: the track goes on with silence. */
    @Volatile var micOff = false
    @Volatile var innerOff = false
    /** The system gives this app silence instead of the microphone (another app or a call has it). */
    @Volatile var micSilenced = false
        private set

    /** One source: its recorder, its place on the time line, and how late its sound reaches us. */
    private inner class Source(val isMic: Boolean, var rec: AudioRecord?) {
        val at = AudioLine(rate, channels)
        var read = 0L
        var base = -1L
        var since = 0L
        var late = rate / 5.0
        var level = 1f
        var bad = 0
        var retry = 0L
        val stamp = AudioTimestamp()
        val pcm = ShortArray(1024 * channels)

        /** Takes what has come since the last look. False when there was nothing. */
        fun pull(): Boolean {
            val r = rec
            if (r == null) { reopen(); return false }
            val got = r.read(pcm, 0, pcm.size, AudioRecord.READ_NON_BLOCKING)
            if (got == 0) return false
            if (got < 0) { broken(got); return false }
            bad = 0
            val n = got / channels
            val now = System.nanoTime()
            val nowF = frame(now)
            val first = read
            read += n
            // The system says when a frame was heard; that time is on the same clock as the picture.
            var f = -1L
            if (r.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS && stamp.nanoTime > 0) f = frame(stamp.nanoTime) + first - stamp.framePosition
            // A sound read now was heard a moment ago, never in the future and never seconds back:
            // a time outside that comes from a broken driver, so count from the clock instead.
            if (f < nowF - 3L * rate || f + n > nowF + rate / 5) {
                if (base < 0) { base = nowF - n; since = 0 }
                f = base + since
            } else base = -1
            since += n
            late += ((nowF - f - n).coerceAtLeast(0) - late) * 0.05
            val gain = when { if (isMic) micOff else innerOff -> 0f; isMic -> p.micBoost / 100f; else -> p.innerVolume / 100f }
            if (!isMic) silence(pcm, got)
            fade(pcm, n, level, gain)
            level = gain
            at.push(pcm, n, f)
            return true
        }

        /** A read failed: when it goes on, or the sound service has restarted, the source is opened again. */
        private fun broken(code: Int) {
            if (bad++ == 0) Log.w(TAG, "read error $code (mic=$isMic)")
            if (code != AudioRecord.ERROR_DEAD_OBJECT && bad < 50) return
            bad = 0
            drop()
            onEvent?.invoke(if (isMic) "mic_lost" else "inner_lost")
        }

        fun drop() {
            val r = rec ?: return
            rec = null
            if (isMic) unwatch(r)
            runCatching { r.stop() }; runCatching { r.release() }
            retry = System.nanoTime() + 300_000_000L
        }

        private fun reopen() {
            if (System.nanoTime() < retry) return
            retry = System.nanoTime() + 1_000_000_000L
            val r = (if (isMic) openMic() else openInner()) ?: return
            if (runCatching { r.startRecording() }.isFailure || r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { runCatching { r.release() }; return }
            read = 0; base = -1
            rec = r
            onEvent?.invoke(if (isMic) "mic_back" else "inner_back")
        }
    }

    private fun frame(ns: Long) = ns / 1_000_000_000L * rate + ns % 1_000_000_000L * rate / 1_000_000_000L
    private fun micros(f: Long) = f / rate * 1_000_000L + f % rate * 1_000_000L / rate

    /** From one loudness to another within a few milliseconds, so switching a source makes no click. */
    private fun fade(a: ShortArray, n: Int, from: Float, to: Float) {
        if (from == 1f && to == 1f) return
        val ramp = minOf(n, rate / 100)
        for (i in 0 until n) {
            val g = if (i < ramp) from + (to - from) * i / ramp else to
            for (c in 0 until channels) a[i * channels + c] = (a[i * channels + c] * g).coerceIn(-32768f, 32767f).toInt().toShort()
        }
    }

    /** Until when (raw system time, µs) the sound is wanted; set when the recording stops. */
    @Volatile private var until = Long.MAX_VALUE

    private var behind = false

    private fun loop(e: MediaCodec, e2: MediaCodec?) {
        val block = 1024
        val a = ShortArray(block * channels)
        val b = ShortArray(block * channels)
        val info = MediaCodec.BufferInfo()
        val info2 = MediaCodec.BufferInfo()
        val sources = listOfNotNull(micSrc, innerSrc)
        val began = System.nanoTime()
        var out = frame(began)
        try {
            while (running) {
                var any = false
                for (s in sources) while (s.pull()) any = true
                val now = frame(System.nanoTime())
                // A piece is ready when every source has it, or is more than 40 ms later than it usually is.
                while (running && sources.all { s -> s.at.end >= out + block || now > out + block + s.late + rate / 25 }) {
                    val main = sources[0]
                    main.at.take(out, block, a)
                    if (sources.size > 1) {
                        sources[1].at.take(out, block, b)
                        if (e2 == null) Mix.softInto(a, b, a.size, 1f)
                    }
                    val pts = micros(out)
                    feed(e, a, a.size, pts)
                    drain(e, info, false, Mux.AUDIO)
                    if (e2 != null) { feed(e2, b, b.size, pts); drain(e2, info2, false, Mux.AUDIO2) }
                    out += block
                    val to = AudioLine.catchUp(out, frame(System.nanoTime()), rate)
                    if (to != out) { out = to; if (!behind) { behind = true; onEvent?.invoke("sound_behind") } }
                    if (pts > until) running = false
                }
                if (!any && running) Thread.sleep(5)
            }
            end(e, info, Mux.AUDIO)
            if (e2 != null) end(e2, info2, Mux.AUDIO2)
        } catch (t: Throwable) {
            Log.e(TAG, "loop", t)
            failed = t
            onEvent?.invoke("sound_failed")
            mux.m.abandon(Mux.AUDIO)
            mux.m.abandon(Mux.AUDIO2)
        }
    }

    private fun silence(pcm: ShortArray, n: Int) {
        var loud = false
        for (k in 0 until n) if (pcm[k].toInt() != 0) { loud = true; break }
        if (innerOff) return
        innerSilentMs = if (loud) 0 else innerSilentMs + n / channels * 1000L / rate
    }

    private fun end(e: MediaCodec, info: MediaCodec.BufferInfo, kind: Int) {
        val idx = e.dequeueInputBuffer(10_000)
        if (idx >= 0) e.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(e, info, true, kind)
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
                    .also { if (it.state != AudioRecord.STATE_INITIALIZED) { it.release(); error("mic not initialized") } }
            }.onFailure { Log.w(TAG, "mic $src", it) }.recoverCatching {
                // Some phones refuse the builder but take the older way.
                val mask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
                AudioRecord(src, rate, mask, AudioFormat.ENCODING_PCM_16BIT, bufSize())
                    .also { if (it.state != AudioRecord.STATE_INITIALIZED) { it.release(); error("mic not initialized") } }
            }.onFailure { Log.w(TAG, "mic $src, older way", it) }.getOrNull()
            if (r != null) {
                watch(r)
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
    val micSession get() = micSrc?.rec?.audioSessionId ?: 0

    val hasMic get() = micSrc != null
    val hasInner get() = innerSrc != null

    /** Ends the sound at [endUs] (raw system time): what was heard before it still gets into the file. */
    fun stop(endUs: Long) {
        until = endUs
        thread?.join(1500)
        running = false
        thread?.join(2500)
        thread = null
        release()
    }

    private fun releaseRecords() {
        runCatching { suppressor?.release() }; suppressor = null
        micSrc?.drop(); innerSrc?.drop()
    }

    private var watcher: Any? = null
    private var routingWatcher: android.media.AudioRouting.OnRoutingChangedListener? = null
    private var lastRouteId = -1

    /** Android tells here when another app or a call takes the microphone, and when the input route changes. */
    private fun watch(r: AudioRecord) {
        val route = android.media.AudioRouting.OnRoutingChangedListener { routing ->
            val id = runCatching { routing.routedDevice?.id ?: -1 }.getOrDefault(-1)
            if (id != -1 && lastRouteId != -1 && id != lastRouteId) onEvent?.invoke("mic_route")
            if (id != -1) lastRouteId = id
        }
        runCatching { r.addOnRoutingChangedListener(route, null); routingWatcher = route }.onFailure { Log.w(TAG, "route", it) }
        if (Build.VERSION.SDK_INT < 29) return
        val w = object : android.media.AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<android.media.AudioRecordingConfiguration>) {
                configs.firstOrNull { it.clientAudioSessionId == r.audioSessionId }?.let { micSilenced = it.isClientSilenced }
            }
        }
        runCatching { r.registerAudioRecordingCallback({ it.run() }, w); watcher = w }.onFailure { Log.w(TAG, "watch", it) }
    }

    private fun unwatch(r: AudioRecord) {
        routingWatcher?.let { rw -> runCatching { r.removeOnRoutingChangedListener(rw) } }
        routingWatcher = null
        lastRouteId = -1
        if (Build.VERSION.SDK_INT < 29) return
        (watcher as? android.media.AudioManager.AudioRecordingCallback)?.let { w -> runCatching { r.unregisterAudioRecordingCallback(w) } }
        watcher = null
    }

    fun release() {
        // Dropped before it was stopped (another rung is tried): the thread must be out of the encoder first.
        onEvent = null
        running = false
        thread?.join(1500)
        thread = null
        releaseRecords()
        runCatching { enc?.stop() }; runCatching { enc?.release() }; enc = null
        runCatching { enc2?.stop() }; runCatching { enc2?.release() }; enc2 = null
    }
}
