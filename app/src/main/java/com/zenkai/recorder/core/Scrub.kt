package com.zenkai.recorder.core

/** Takes out of an error's text what tells about the person: paths, file names, addresses. */
object Scrub {
    private val rules = listOf(
        Regex("(content|file)://[^\\s)]+") to "<file>",
        // A path may hold spaces: up to the end of its extension, or to the next space.
        Regex("/(storage|sdcard|data|mnt)/[^\\n:]*?\\.[A-Za-z0-9]{2,5}(?![\\w/.])") to "<file>",
        Regex("/(storage|sdcard|data|mnt)/[^\\s:]*") to "<file>",
        Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+") to "<address>",
    )

    fun text(s: String): String = rules.fold(s) { t, (r, by) -> r.replace(t, by) }
}
