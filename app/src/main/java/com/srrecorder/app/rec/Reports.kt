package com.srrecorder.app.rec

import android.content.Context
import android.net.Uri
import android.os.Build
import com.srrecorder.app.BuildConfig
import com.srrecorder.app.R
import java.io.File

/** The journals of the recordings, kept in the app's own files, one per recording. */
object Reports {
    private const val KEEP = 300

    private fun dir(ctx: Context) = File(ctx.filesDir, "reports").apply { mkdirs() }
    private fun file(ctx: Context, uri: Uri) = File(dir(ctx), Journal.key(uri.toString()) + ".txt")

    fun of(ctx: Context, uri: Uri): Journal? = runCatching { file(ctx, uri).takeIf { it.exists() }?.readText()?.let(Journal::parse) }.getOrNull()

    /** The recording got another address (made into an ordinary MP4, renamed, listed by the media store). */
    fun move(ctx: Context, from: Uri, to: Uri) {
        val a = file(ctx, from)
        val b = file(ctx, to)
        if (a != b && a.exists()) runCatching { b.delete(); a.renameTo(b) }
    }

    fun forget(ctx: Context, uri: Uri) { runCatching { file(ctx, uri).delete() } }

    /** Old journals go; a recording without one still shows its own figures. */
    fun prune(ctx: Context) {
        runCatching { dir(ctx).listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEEP)?.forEach { it.delete() } }
    }

    /** The journals written last, newest first. */
    fun latest(ctx: Context, n: Int): List<Journal> = runCatching {
        dir(ctx).listFiles()!!.sortedByDescending { it.lastModified() }.take(n).map { Journal.parse(it.readText()) }
    }.getOrDefault(emptyList())

    /** The journal of the recording that runs now. Each line is on the storage as soon as it happens. */
    class Live(private val ctx: Context) {
        private var settings: Map<String, String> = emptyMap()
        private var out: File? = null
        private val waiting = ArrayList<Journal.Event>()

        /** The recording goes into the file at [uri] from now on. */
        @Synchronized fun open(uri: Uri, settings: Map<String, String> = this.settings) {
            this.settings = settings
            val f = file(ctx, uri)
            runCatching { f.writeText(Journal.head(settings) + waiting.joinToString("") { Journal.line(it) }) }
            waiting.clear()
            out = f
        }

        @Synchronized fun event(code: String, vararg args: Any) {
            val e = Journal.Event(Rec.state.value.elapsed(), code, args.map { it.toString() })
            val f = out
            if (f == null) waiting += e else runCatching { f.appendText(Journal.line(e)) }
        }

        @Synchronized fun close() { out = null }
    }

    // ---------- in words ----------

    private fun time(ms: Long) = Rec.clock(ms)

    /** One event as a line for a person; an event of a newer version stays readable by its code. */
    fun words(ctx: Context, e: Journal.Event): String {
        fun s(id: Int, vararg a: Any) = ctx.getString(id, *a)
        val a = { i: Int -> e.args.getOrElse(i) { "?" } }
        val text = when (e.code) {
            "start" -> s(R.string.ev_start)
            "pause" -> s(R.string.ev_pause)
            "resume" -> s(R.string.ev_resume)
            "part" -> s(R.string.ev_part, a(0))
            "heat_down" -> s(R.string.ev_heat_down, a(0))
            "engine" -> s(R.string.ev_engine, a(0))
            "compositor" -> s(R.string.ev_compositor, a(0))
            "no_inner" -> s(R.string.note_no_inner)
            "no_mic" -> s(R.string.note_no_mic)
            "no_audio" -> s(R.string.note_no_audio_perm)
            "mic_busy" -> s(R.string.mic_busy_short)
            "failure" -> s(R.string.ev_failure, a(0))
            "stop" -> s(R.string.ev_stop, stop(ctx, a(0)))
            else -> (listOf(e.code) + e.args).joinToString(" ")
        }
        return time(e.ms) + " " + text
    }

    private fun stop(ctx: Context, why: String): String = when (why) {
        "user" -> R.string.st_user
        "limit" -> R.string.st_limit
        "space" -> R.string.st_space
        "hot" -> R.string.st_hot
        "screen" -> R.string.st_screen
        "shake" -> R.string.st_shake
        "system" -> R.string.st_system
        "error" -> R.string.st_error
        else -> 0
    }.let { if (it == 0) why else ctx.getString(it) }

    private fun yes(ctx: Context, v: String?) = ctx.getString(if (v == "1") R.string.on else R.string.off)

    /** The settings the recording was made with, one per line. */
    fun settings(ctx: Context, j: Journal): List<String> {
        val v = j.settings
        fun row(label: Int, value: String?) = value?.let { ctx.getString(label) + ": " + it }
        return listOfNotNull(
            row(R.string.i_resolution, v["size"]),
            row(R.string.i_fps, v["fps"]?.let { "$it FPS" }),
            row(R.string.codec, v["codec"]),
            row(R.string.i_video_bitrate, v["bitrate"]?.toLongOrNull()?.let { ctx.getString(R.string.mbps_s, String.format(java.util.Locale.US, "%.1f", it / 1e6)) }),
            row(R.string.bitrate_mode, v["mode"]),
            row(R.string.engine, v["engine"]?.let { ctx.getString(if (it == "0") R.string.engine_codec else R.string.engine_recorder) }),
            row(R.string.source, v["audio"]?.toIntOrNull()?.let { ctx.getString(listOf(R.string.audio_none, R.string.audio_mic, R.string.audio_inner, R.string.audio_both).getOrElse(it) { R.string.audio_none }) }),
            row(R.string.cfr, v["cfr"]?.let { yes(ctx, it) }),
            row(R.string.safe_file, v["safe"]?.let { yes(ctx, it) }),
            row(R.string.rp_encoder, v["encoder"]),
            row(R.string.rp_screen, v["hz"]?.let { ctx.getString(R.string.hz_f, it.toIntOrNull() ?: 0) }),
        )
    }

    fun device(): String = "Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL}"

    /** The text for the clipboard: [facts] are the figures already read from the file. */
    fun text(ctx: Context, uri: Uri, facts: List<Pair<Int, String>>): String = buildString {
        appendLine("SR Recorder ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine(device())
        appendLine()
        for ((k, v) in facts) appendLine(ctx.getString(k) + ": " + v.replace("\n", "; "))
        val j = of(ctx, uri)
        appendLine()
        appendLine(ctx.getString(R.string.rp_settings))
        if (j == null) { appendLine(ctx.getString(R.string.rp_none)); return@buildString }
        j.settings["app"]?.let { appendLine(ctx.getString(R.string.rp_made, it, j.settings["android"] ?: "?")) }
        settings(ctx, j).forEach { appendLine(it) }
        appendLine()
        appendLine(ctx.getString(R.string.rp_events))
        j.events.forEach { appendLine(words(ctx, it)) }
    }.trimEnd()
}
