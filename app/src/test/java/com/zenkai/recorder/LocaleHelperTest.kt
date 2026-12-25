package com.zenkai.recorder

import com.zenkai.recorder.core.LocaleHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocaleHelperTest {
    @Test
    fun hasAllTwentySupportedLanguages() {
        val tags = LocaleHelper.SUPPORTED.map { it.tag }
        assertEquals(20, tags.size)
        assertEquals(20, tags.toSet().size)
        val required = listOf(
            "en", "zh-CN", "hi", "es", "ar", "fr", "bn", "pt-BR", "id", "ur",
            "ru", "de", "ja", "pa-IN", "mr", "it", "tr", "ko", "vi", "th",
        )
        assertTrue(tags.containsAll(required))
    }

    @Test
    fun parsesRegionalAndRtlLocales() {
        val zh = LocaleHelper.toLocale("zh-CN")
        assertEquals("zh", zh.language)
        assertEquals("CN", zh.country)

        val pt = LocaleHelper.toLocale("pt-BR")
        assertEquals("pt", pt.language)
        assertEquals("BR", pt.country)

        val pa = LocaleHelper.toLocale("pa-IN")
        assertEquals("pa", pa.language)
        assertEquals("IN", pa.country)

        assertEquals("ar", LocaleHelper.toLocale("ar").language)
        assertEquals("ur", LocaleHelper.toLocale("ur").language)
    }
}
