package com.srrecorder.app.rec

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

        /** The media store gives one file several addresses; its number is the same in all of them. */
        fun key(uri: String): String {
            val id = Regex("^content://media/.+/(\\d+)$").find(uri)?.groupValues?.get(1)
            val b = java.security.MessageDigest.getInstance("SHA-1").digest((if (id != null) "media:$id" else uri).toByteArray())
            return b.joinToString("") { "%02x".format(it) }
        }
    }
}
