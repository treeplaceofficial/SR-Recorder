package com.zenkai.recorder.rec.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.zenkai.recorder.core.Prefs
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Live microphone level diagnostics (RMS -> dBFS, normalized VU meter, silence & clipping detection).
 * Helps users verify microphone routing and gain before starting a long recording (v3.0 Spec Section 7).
 */
object MicMeter {
    const val MIN_DB = -60f
    const val SILENCE_DB = -55f
    const val CLIP_THRESHOLD = 32000

    data class Level(
        val db: Float,
        val normalized: Float,
        val clipping: Boolean,
        val silent: Boolean,
    )

    /** Pure PCM-16 analysis helper for unit tests and live audio probing. */
    fun measurePcm16(samples: ShortArray, count: Int = samples.size): Level {
        val n = count.coerceIn(0, samples.size)
        if (n == 0) return Level(MIN_DB, 0f, clipping = false, silent = true)
        var sumSq = 0.0
        var peak = 0
        for (i in 0 until n) {
            val v = samples[i].toInt()
            val a = abs(v)
            if (a > peak) peak = a
            sumSq += v.toDouble() * v.toDouble()
        }
        val rms = sqrt(sumSq / n)
        val db = if (rms <= 1.0) MIN_DB else (20.0 * log10(rms / 32768.0)).toFloat().coerceIn(MIN_DB, 0f)
        val norm = ((db - MIN_DB) / -MIN_DB).coerceIn(0f, 1f)
        return Level(
            db = db,
            normalized = norm,
            clipping = peak >= CLIP_THRESHOLD,
            silent = db <= SILENCE_DB,
        )
    }

    /**
     * Streams live microphone levels on a background thread until the returned handle is closed.
     * Returns null when RECORD_AUDIO permission is missing or AudioRecord cannot initialize.
     */
    @SuppressLint("MissingPermission")
    fun start(
        ctx: Context,
        p: Prefs,
        onLevel: (Level) -> Unit,
        onError: () -> Unit,
    ): AutoCloseable? {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onError()
            return null
        }
        val rate = p.sampleRate.coerceIn(16000, 48000)
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) {
            onError()
            return null
        }
        val source = if (p.micRaw && AudioCapture.hasRaw(ctx)) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC
        val rec = runCatching {
            AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf * 2, 4096))
        }.getOrNull()
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec?.release() }
            onError()
            return null
        }
        val active = java.util.concurrent.atomic.AtomicBoolean(true)
        val thread = Thread({
            val buf = ShortArray(1024)
            try {
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    onError()
                    return@Thread
                }
                while (active.get()) {
                    val read = rec.read(buf, 0, buf.size)
                    if (read > 0) {
                        onLevel(measurePcm16(buf, read))
                    } else if (read < 0) {
                        onError()
                        break
                    }
                }
            } catch (_: Throwable) {
                if (active.get()) onError()
            } finally {
                runCatching { rec.stop() }
                runCatching { rec.release() }
            }
        }, "zenkai-mic-meter").apply { isDaemon = true; start() }

        return AutoCloseable {
            active.set(false)
            runCatching { rec.stop() }
            runCatching { thread.join(300) }
        }
    }
}
