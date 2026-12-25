package com.zenkai.recorder.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A short report of each recording, kept on the phone only: what was asked, what the file really got,
 * and why it ended. Shown in «Диагностика»; nothing of the picture or the sound is kept.
 */
data class Session(
    val at: Long,               // wall clock, ms
    val file: String,           // display name, empty when nothing was saved
    val w: Int, val h: Int,
    val fpsWanted: Int,
    val fpsAvg: Float,          // frames really written per second (still screens give fewer)
    val fpsLow: Int,            // the lowest second while the picture moved, -1 unknown
    val codec: String,
    val encoder: String,
    val bitrate: Int,           // bit/s asked of the encoder
    val ms: Long,               // length without pauses
    val bytes: Long,
    val sound: Int,             // Prefs.AUDIO_*
    val tracks: Int,            // sound tracks in the file
    val engine: Int,            // 0 MediaCodec, 1 MediaRecorder
    val end: String,            // why it ended: user, limit, size, space, heat, screen, shake, system, error
    val error: String,
    val heatMax: Int,           // the highest PowerManager thermal status seen
    val lowered: Boolean,       // the bitrate was lowered because of heat
    val marks: Int,
    val parts: Int,
) {
    fun json(): JSONObject = JSONObject().apply {
        put("at", at); put("file", file); put("w", w); put("h", h); put("fpsWanted", fpsWanted); put("fpsAvg", fpsAvg.toDouble())
        put("fpsLow", fpsLow); put("codec", codec); put("encoder", encoder); put("bitrate", bitrate); put("ms", ms); put("bytes", bytes)
        put("sound", sound); put("tracks", tracks); put("engine", engine); put("end", end); put("error", error); put("heatMax", heatMax)
        put("lowered", lowered); put("marks", marks); put("parts", parts)
    }

    companion object {
        fun of(o: JSONObject) = Session(
            o.optLong("at"), o.optString("file"), o.optInt("w"), o.optInt("h"), o.optInt("fpsWanted"), o.optDouble("fpsAvg", 0.0).toFloat(),
            o.optInt("fpsLow", -1), o.optString("codec"), o.optString("encoder"), o.optInt("bitrate"), o.optLong("ms"), o.optLong("bytes"),
            o.optInt("sound"), o.optInt("tracks"), o.optInt("engine"), o.optString("end"), o.optString("error"), o.optInt("heatMax"),
            o.optBoolean("lowered"), o.optInt("marks"), o.optInt("parts"),
        )
    }
}

object Sessions {
    private const val KEEP = 20
    private fun file(ctx: Context) = File(ctx.filesDir, "sessions.json")

    @Synchronized
    fun add(ctx: Context, s: Session) {
        val a = runCatching { JSONArray(file(ctx).readText()) }.getOrDefault(JSONArray())
        val list = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.toMutableList()
        list.add(0, s.json())
        runCatching { File(ctx.filesDir, "sessions.tmp").apply { writeText(JSONArray(list.take(KEEP)).toString()) }.renameTo(file(ctx)) }
    }

    @Synchronized
    fun list(ctx: Context): List<Session> {
        val a = runCatching { JSONArray(file(ctx).readText()) }.getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Session::of) }
    }
}
