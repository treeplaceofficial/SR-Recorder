package com.zenkai.recorder

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** The names of the menus are the app's own. */
class NamesTest {
    private fun found(dir: String, words: Regex): List<String> {
        val f = listOf("src/main/res/$dir/strings.xml", "app/src/main/res/$dir/strings.xml").map(::File).first { it.exists() }
        return f.readLines().filter { words.containsMatchIn(it.substringAfter('>')) }.map { it.trim() }
    }

    @Test fun russian() = assertEquals(emptyList<String>(), found("values-ru", Regex("магическ|движок|движк|настройки (управления|видео|аудио|звука|остановки)", RegexOption.IGNORE_CASE)))

    @Test fun english() = assertEquals(emptyList<String>(), found("values", Regex("magic|\\bengine|stop options|(control|video|audio|sound) settings", RegexOption.IGNORE_CASE)))
}
