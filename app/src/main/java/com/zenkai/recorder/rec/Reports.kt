package com.zenkai.recorder.rec

import android.content.Context
import android.net.Uri
import android.os.Build
import com.zenkai.recorder.BuildConfig
import com.zenkai.recorder.R
import com.zenkai.recorder.core.Phone
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The journals of the recordings, kept in the app's own files, one per recording. */
object Reports {
    private const val KEEP = 300

    private fun dir(ctx: Context) = File(ctx.filesDir, "reports").apply { mkdirs() }
    private fun file(ctx: Context, uri: Uri) = File(dir(ctx), Journal.key(uri.toString()) + ".txt")

    /** The journal of the recording at [uri]; [name] finds the report that 1.2.1 and 1.2.2 kept by the file's name. */
    fun of(ctx: Context, uri: Uri, name: String): Journal? = runCatching { file(ctx, uri).takeIf { it.exists() }?.readText()?.let(Journal::parse) }.getOrNull()
        ?: runCatching { oldFile(ctx, name).takeIf { it.exists() }?.let { old(JSONObject(it.readText())) } }.getOrNull()

    private fun oldFile(ctx: Context, name: String) = File(dir(ctx), name.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(150) + ".json")

    private fun old(o: JSONObject): Journal {
        val s = o.optJSONObject("settings") ?: JSONObject()
        val a = o.optJSONArray("events") ?: JSONArray()
        val events = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { e ->
            val args = e.optJSONArray("a") ?: JSONArray()
            Journal.Event(e.optLong("t"), e.optString("k"), (0 until args.length()).map { args.get(it).toString() })
        }
        return Journal.old(s.keys().asSequence().associateWith { s.get(it).toString() }, events, o.optString("end"))
    }

    fun renamed(ctx: Context, from: String, to: String) { runCatching { oldFile(ctx, from).let { if (it.exists()) it.renameTo(oldFile(ctx, to)) } } }
    fun forgetOld(ctx: Context, name: String) { runCatching { oldFile(ctx, name).delete() } }

    /** This version's own journals; the old reports are only read. */
    private fun all(ctx: Context) = dir(ctx).listFiles { f -> f.name.endsWith(".txt") }.orEmpty().sortedByDescending { it.lastModified() }

    /** The recording got another address (made into an ordinary MP4, renamed, listed by the media store). */
    fun move(ctx: Context, from: Uri, to: Uri) {
        val a = file(ctx, from)
        val b = file(ctx, to)
        if (a != b && a.exists()) runCatching { b.delete(); a.renameTo(b) }
    }

    fun forget(ctx: Context, uri: Uri) { runCatching { file(ctx, uri).delete() } }

    /** Old journals go; a recording without one still shows its own figures. */
    fun prune(ctx: Context) {
        runCatching { all(ctx).drop(KEEP).forEach { it.delete() } }
    }

    /** The journals written last, newest first. */
    fun latest(ctx: Context, n: Int): List<Journal> = runCatching {
        all(ctx).take(n).map { Journal.parse(it.readText()) }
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
            "failure" -> s(R.string.ev_failure, a(0))
            "killed" -> s(R.string.ev_killed, exit(ctx, a(0).toIntOrNull() ?: -1))
            "mic_refused" -> s(R.string.ev_mic_refused)
            "heat" -> s(R.string.hot)
            "fps_cut" -> s(R.string.fps_cut, a(0).toIntOrNull() ?: 0, a(1).toIntOrNull() ?: 0)
            "recovered" -> s(R.string.recovered_note)
            "mark" -> s(R.string.mark)
            "heat_up" -> s(R.string.ev_heat_up, a(0))
            "rung" -> s(R.string.ev_rung, a(0), a(1))
            "refused" -> s(R.string.ev_refused, a(0), a(1), a(2))
            "turn" -> s(R.string.ev_turn, a(0))
            "restart" -> s(R.string.ev_restart, a(0))
            "screen_hz" -> s(R.string.ev_screen_hz, a(0))
            "overlays" -> s(if (a(0) == "1") R.string.ev_overlays_yes else R.string.ev_overlays_no)
            "hidden" -> s(R.string.ev_hidden)
            "shown" -> s(R.string.ev_shown)
            "folder" -> s(R.string.ev_folder)
            "write" -> s(R.string.ev_write, a(0))
            "flood" -> s(R.string.ev_flood)
            "slow_storage" -> s(R.string.ev_slow_storage, a(0))
            "cam_inside" -> s(R.string.ev_cam_inside)
            "mic_lost" -> s(R.string.ev_mic_lost)
            "mic_back" -> s(R.string.ev_mic_back)
            "inner_lost" -> s(R.string.ev_inner_lost)
            "inner_back" -> s(R.string.ev_inner_back)
            "mic_silent" -> s(when (a(0)) { "2" -> R.string.ev_mic_silent_call; "3" -> R.string.ev_mic_silent_off; else -> R.string.ev_mic_silent_app })
            "mic_heard" -> s(R.string.ev_mic_heard)
            "mic_off" -> s(R.string.ev_mic_off)
            "mic_on" -> s(R.string.ev_mic_on)
            "inner_off" -> s(R.string.ev_inner_off)
            "inner_on" -> s(R.string.ev_inner_on)
            "inner_silent" -> s(R.string.ev_inner_silent)
            "sound_behind" -> s(R.string.ev_sound_behind)
            "sound_failed" -> s(R.string.ev_sound_failed)
            "no_frames" -> s(R.string.ev_no_frames)
            "overload" -> s(R.string.ev_overload)
            "rates" -> s(R.string.ev_rates, *Array(8) { a(it) })
            "repeats" -> s(R.string.ev_repeats, a(0), a(1))
            "stop" -> s(R.string.ev_stop, stop(ctx, a(0)))
            else -> (listOf(e.code) + e.args).joinToString(" ")
        }
        return time(e.ms) + " " + text
    }

    fun stop(ctx: Context, why: String): String = when (why) {
        "user" -> R.string.st_user
        "limit" -> R.string.st_limit
        "space" -> R.string.st_space
        "hot", "heat" -> R.string.st_hot
        "screen" -> R.string.st_screen
        "shake" -> R.string.st_shake
        "system" -> R.string.st_system
        "lock" -> R.string.st_lock
        "write" -> R.string.st_write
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

    fun device(ctx: Context): String = Phone.line + " (" + Phone.sure(ctx) + ")"

    /** The recording at [uri] was cut off with the app's process; [why] is Android's reason. */
    fun cut(ctx: Context, uri: Uri, why: Int) {
        val f = file(ctx, uri)
        if (f.exists()) runCatching { f.appendText(Journal.line(Journal.Event(Journal.parse(f.readText()).events.lastOrNull()?.ms ?: 0, "killed", listOf(why.toString())))) }
    }

    /** Android's names for why a process ended (ApplicationExitInfo). */
    private val EXIT = listOf("unknown", "exit self", "signaled", "low memory", "crash", "native crash", "not responding", "initialization failure", "permission change", "excessive resource usage", "user requested", "user stopped", "dependency died", "other", "freezer", "package state change", "package updated")

    fun exit(ctx: Context, why: Int): String = if (why < 0) ctx.getString(R.string.exit_unknown) else EXIT.getOrElse(why) { "?" } + " ($why)"

    /**
     * Everything a developer needs from a phone they have never seen. Without the names of files, apps and people:
     * the person sees the whole text before sending it, and the app itself sends nothing.
     */
    fun full(ctx: Context, p: com.zenkai.recorder.core.Prefs): String = buildString {
        appendLine("Zenkai ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine(device(ctx))
        val chip = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
        appendLine("$chip · API ${Build.VERSION.SDK_INT} · ${Build.SUPPORTED_ABIS.firstOrNull()}")
        val s = com.zenkai.recorder.ui.screenSize(ctx)
        appendLine("${s.w}×${s.h} · " + com.zenkai.recorder.rec.engine.Quality.rates(ctx).joinToString("/") { Math.round(it).toString() } + " Hz" + (if (p.hzSeen > 0) " (measured ${p.hzSeen})" else ""))
        appendLine()
        appendLine(ctx.getString(R.string.rp_ready))
        Ready.rows(ctx, p).forEach { appendLine((if (it.ok) "+ " else "− ") + it.name + ": " + it.state) }
        appendLine()
        appendLine(ctx.getString(R.string.rp_encoders))
        com.zenkai.recorder.rec.engine.Encoders.describe().forEach { appendLine(it) }
        appendLine()
        appendLine(ctx.getString(R.string.phone_table))
        val hz = com.zenkai.recorder.rec.engine.Quality.displayHz(ctx, p)
        val v = com.zenkai.recorder.rec.engine.PhoneTest.of(p, hz)
        if (v.runs.isEmpty()) appendLine(ctx.getString(R.string.phone_none))
        v.runs.forEach { appendLine("${com.zenkai.recorder.ui.codecName(it.mime)} ${it.w}×${it.h}: ${it.fps} FPS") }
        latest(ctx, 5).forEachIndexed { i, j ->
            appendLine()
            appendLine(ctx.getString(R.string.rp_nth, i + 1))
            appendLine(settings(ctx, j).joinToString("; "))
            j.events.forEach { appendLine(words(ctx, it)) }
        }
        com.zenkai.recorder.core.Crash.lastError(ctx)?.let { appendLine(); appendLine(ctx.getString(R.string.last_error)); appendLine(it.lines().take(12).joinToString("\n")) }
    }.trimEnd().let(com.zenkai.recorder.core.Scrub::text)

    /** The text for the clipboard: [facts] are the figures already read from the file. */
    fun text(ctx: Context, uri: Uri, name: String, facts: List<Pair<Int, String>>): String = buildString {
        appendLine("Zenkai ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine(device(ctx))
        appendLine()
        for ((k, v) in facts) appendLine(ctx.getString(k) + ": " + v.replace("\n", "; "))
        val j = of(ctx, uri, name)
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
