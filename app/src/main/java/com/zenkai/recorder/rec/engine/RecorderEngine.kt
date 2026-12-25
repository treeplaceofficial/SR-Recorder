package com.zenkai.recorder.rec.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import android.view.Surface
import com.zenkai.recorder.core.Prefs
import com.zenkai.recorder.media.Storage

/** The compatible way: MediaRecorder does it all. Microphone only, no inner sound. */
class RecorderEngine(
    private val ctx: Context,
    private val out: Storage.Out,
    private val pick: Pick,
    private val prefs: Prefs,
) : Engine {
    private val r: MediaRecorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
    private var mic = false
    private var started = false
    private var pending: Storage.Out? = null
    /** A size limit in bytes; the recorder starts the next file itself when it nears it. */
    var limit = 0L
    var nextFile: (() -> Storage.Out?)? = null
    /** A file before the current one is finished: (its output, complete). */
    var fileDone: ((Storage.Out, Boolean) -> Unit)? = null
    var current: Storage.Out = out
        private set
    override var onError: ((Throwable) -> Unit)? = null
    override val surface: Surface get() = r.surface
    override val hasAudio get() = mic

    override fun prepare() {
        mic = prefs.hasAudio && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (mic) r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setOutputFile(out.pfd.fileDescriptor)
        // This engine is the fallback: H.265 or H.264, which every MediaRecorder takes.
        r.setVideoEncoder(if (pick.mime != MediaFormat.MIMETYPE_VIDEO_AVC && Encoders.hardware(MediaFormat.MIMETYPE_VIDEO_HEVC)) MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
        r.setVideoSize(pick.w, pick.h)
        r.setVideoFrameRate(pick.fps)
        r.setVideoEncodingBitRate(pick.bitrate)
        if (mic) {
            val he = prefs.audioCodec == 1
            r.setAudioEncoder(if (he) MediaRecorder.AudioEncoder.HE_AAC else MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(prefs.sampleRate)
            r.setAudioEncodingBitRate((if (he) prefs.audioBitrate.coerceIn(32, 128) else prefs.audioBitrate.coerceIn(64, 320)) * 1000)
            r.setAudioChannels(if (prefs.stereo) 2 else 1)
        }
        r.setOnErrorListener { _, what, extra -> onError?.invoke(IllegalStateException("MediaRecorder error $what/$extra")) }
        if (limit > 0) {
            r.setMaxFileSize(limit)
            r.setOnInfoListener { _, what, _ ->
                when (what) {
                    MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING -> runCatching {
                        nextFile?.invoke()?.let { n -> r.setNextOutputFile(n.pfd.fileDescriptor); pending = n }
                    }
                    MediaRecorder.MEDIA_RECORDER_INFO_NEXT_OUTPUT_FILE_STARTED -> {
                        val done = current
                        pending?.let { current = it }
                        pending = null
                        fileDone?.invoke(done, true)
                    }
                    MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED -> onError?.invoke(IllegalStateException("size limit"))
                }
            }
        }
        r.prepare()
    }

    override fun start() { r.start(); started = true }
    override fun pause() { runCatching { r.pause() } }
    override fun resume() { runCatching { r.resume() } }

    override fun stop(): Boolean {
        val ok = started && runCatching { r.stop() }.isSuccess
        runCatching { r.reset() }
        runCatching { r.release() }
        return ok
    }

    override fun release() { runCatching { r.reset() }; runCatching { r.release() } }
}
