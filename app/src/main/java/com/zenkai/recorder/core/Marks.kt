package com.zenkai.recorder.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Moments marked during a recording (a tap on «Отметка» or a screenshot), as times in the video, ms.
 * Kept by the file's name in the app's own storage: the video itself is not touched.
 */
object Marks {
    private const val MAX_FILES = 300
    private fun file(ctx: Context) = File(ctx.filesDir, "marks.json")

    @Synchronized
    private fun load(ctx: Context): JSONObject = runCatching { JSONObject(file(ctx).readText()) }.getOrDefault(JSONObject())

    @Synchronized
    private fun save(ctx: Context, o: JSONObject) {
        // Keep the newest files only: the list never grows without end.
        while (o.length() > MAX_FILES) o.remove(o.keys().next())
        runCatching { File(ctx.filesDir, "marks.tmp").apply { writeText(o.toString()) }.renameTo(file(ctx)) }
    }

    fun put(ctx: Context, name: String, ms: List<Long>) {
        if (ms.isEmpty()) return
        val o = load(ctx)
        o.put(name, JSONArray(ms.sorted()))
        save(ctx, o)
    }

    fun get(ctx: Context, name: String): List<Long> {
        val a = load(ctx).optJSONArray(name) ?: return emptyList()
        return (0 until a.length()).map { a.optLong(it) }
    }

    fun rename(ctx: Context, from: String, to: String) {
        val o = load(ctx)
        val a = o.optJSONArray(from) ?: return
        o.remove(from); o.put(to, a)
        save(ctx, o)
    }

    fun drop(ctx: Context, name: String) {
        val o = load(ctx)
        if (o.has(name)) { o.remove(name); save(ctx, o) }
    }
}
