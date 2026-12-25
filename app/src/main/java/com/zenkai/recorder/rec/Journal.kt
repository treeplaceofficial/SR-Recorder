package com.zenkai.recorder.rec

/**
 * What a recording was made with and what happened during it, as plain lines: one per setting, one per event.
 * Lines are only ever added, so a sudden stop loses at most the last one. No paths and no names go in.
 */
class Journal(val settings: Map<String, String>, val events: List<Event>) {
    /** [ms] is recorded time, pauses left out. */
    data class Event(val ms: Long, val code: String, val args: List<String> = emptyList())

    /** How many frames of the strict grid are repeats, %, when that is worth telling (above 2). */
    fun repeats(): String? = events.lastOrNull { it.code == "repeats" }?.args?.firstOrNull()?.takeIf { (it.toDoubleOrNull() ?: 0.0) > 2 }

    /** The lowest bitrate, Mbit/s, that heat brought the recording to; null when it did not. */
    fun lowered(): Double? = events.filter { it.code == "heat_down" }.mapNotNull { it.args.firstOrNull()?.toDoubleOrNull() }.minOrNull()

    companion object {
        private fun esc(s: String) = s.replace("%", "%25").replace("|", "%7C").replace("\n", "%0A").replace("\r", "")
        private fun un(s: String) = s.replace("%0A", "\n").replace("%7C", "|").replace("%25", "%")

        fun head(settings: Map<String, String>): String = settings.entries.joinToString("") { "set|${esc(it.key)}|${esc(it.value)}\n" }

        fun line(e: Event): String = (listOf("event", e.ms.toString(), e.code) + e.args).joinToString("|") { esc(it) } + "\n"

        fun parse(text: String): Journal {
            val set = LinkedHashMap<String, String>()
            val ev = ArrayList<Event>()
            // What follows the last line break was cut off while it was being written.
            for (l in text.substringBeforeLast('\n', "").lines()) {
                val f = l.split("|").map(::un)
                when {
                    f[0] == "set" && f.size == 3 -> set[f[1]] = f[2]
                    f[0] == "event" && f.size >= 3 -> f[1].toLongOrNull()?.let { ev += Event(it, f[2], f.drop(3)) }
                }
            }
            return Journal(set, ev)
        }

        /**
         * The report that 1.2.1 and 1.2.2 kept in another form ([settings] and [events] with their own names), as a journal.
         * An empty [end]: the recording was cut off, or went on in the next part.
         */
        fun old(settings: Map<String, String>, events: List<Event>, end: String): Journal {
            fun yes(v: String?) = v?.let { if (it == "true") "1" else "0" }
            val set = LinkedHashMap<String, String>()
            fun put(k: String, v: String?) { if (v != null) set[k] = v }
            put("app", settings["app"])
            if (settings["w"] != null) set["size"] = "${settings["w"]}×${settings["h"]}"
            put("fps", settings["fps"]); put("codec", settings["codec"]); put("encoder", settings["encoder"]); put("bitrate", settings["bitrate"])
            put("mode", when (settings["mode"]) { null -> null; "0" -> "CQ"; "2" -> "CBR"; else -> "VBR" })
            put("engine", settings["engine"]); put("audio", settings["sound"])
            put("cfr", yes(settings["cfr"])); put("safe", yes(settings["safe"])); put("hz", settings["ceiling"])
            val ev = events.flatMap { e ->
                fun a(i: Int) = e.args.getOrElse(i) { "?" }
                fun to(code: String, vararg args: String) = listOf(Event(e.ms, code, args.toList()))
                when (e.code) {
                    "part_start" -> to("part", a(0))
                    "heat_low" -> to("heat_down", a(1))
                    "mic_busy" -> to("mic_silent", "1")
                    "mic_back" -> to("mic_heard")
                    "engine_swap" -> to("engine", a(2))
                    "compose_fail", "strict_fail" -> to("compositor", a(0))
                    "audio_note" -> to(when (a(0)) { "1" -> "no_mic"; "2" -> "no_inner"; else -> "no_audio" })
                    "error" -> to("failure", a(0))
                    "fps_stats" -> stats(e)
                    // Told by the end itself, or by the line of the next part.
                    "part_end", "heat_stop", "space", "error_end" -> emptyList()
                    else -> listOf(e)
                }
            }
            val stop = if (end.isEmpty() || end == "part") emptyList() else listOf(Event(events.lastOrNull()?.ms ?: 0, "stop", listOf(if (end == "heat") "hot" else end)))
            return Journal(set, ev + stop)
        }

        /** Average ×10, lowest, seconds under 25 and near 30, 60, 90, 120 and above, repeats in thousandths (-1: none counted). */
        private fun stats(e: Event): List<Event> {
            val n = e.args.map { it.toIntOrNull() ?: 0 }
            if (n.size < 9) return emptyList()
            val s = n.subList(2, 8)
            val all = s.sum().coerceAtLeast(1)
            val usual = listOf(0, 30, 60, 90, 120, 144)[s.indices.maxByOrNull { s[it] }!!]
            fun tenth(v: Int) = "${v / 10}.${v % 10}"
            return listOf(Event(e.ms, "rates", listOf(tenth(n[0]), n[1].toString(), usual.toString()) + s.drop(1).map { (it * 100 / all).toString() })) +
                if (n[8] >= 0) listOf(Event(e.ms, "repeats", listOf(tenth(n[8]), "0"))) else emptyList()
        }

        /** The media store gives one file several addresses; its number is the same in all of them. */
        fun key(uri: String): String {
            val id = Regex("^content://media/.+/(\\d+)$").find(uri)?.groupValues?.get(1)
            val b = java.security.MessageDigest.getInstance("SHA-1").digest((if (id != null) "media:$id" else uri).toByteArray())
            return b.joinToString("") { "%02x".format(it) }
        }
    }
}
