package com.zenkai.recorder.core

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Built-in 20-language manager for Zenkai (Android 8–17, offline-only, zero network).
 * - Empty tag ("") follows the Android system locale (falling back to English if unsupported).
 * - Manual user choice is persisted in SharedPreferences for synchronous cold-start wrap(),
 *   and mirrored to Android 13+ LocaleManager for OS-level consistency.
 * - Automatically applies RTL layoutDirection for Arabic (ar) and Urdu (ur).
 */
object LocaleHelper {
    private const val PREFS = "zenkai_locale"
    private const val KEY_LANG = "lang"

    data class Lang(val tag: String, val nativeName: String)

    val SUPPORTED: List<Lang> = listOf(
        Lang("en", "English"),
        Lang("zh-CN", "中文 (简体)"),
        Lang("hi", "हिन्दी"),
        Lang("es", "Español"),
        Lang("ar", "العربية"),
        Lang("fr", "Français"),
        Lang("bn", "বাংলা"),
        Lang("pt-BR", "Português (Brasil)"),
        Lang("id", "Bahasa Indonesia"),
        Lang("ur", "اردو"),
        Lang("ru", "Русский"),
        Lang("de", "Deutsch"),
        Lang("ja", "日本語"),
        Lang("pa-IN", "ਪੰਜਾਬੀ"),
        Lang("mr", "मराठी"),
        Lang("it", "Italiano"),
        Lang("tr", "Türkçe"),
        Lang("ko", "한국어"),
        Lang("vi", "Tiếng Việt"),
        Lang("th", "ไทย"),
    )

    private val SUPPORTED_TAGS = SUPPORTED.map { it.tag }.toSet()

    fun savedTag(ctx: Context): String =
        runCatching { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LANG, "") ?: "" }
            .getOrDefault("")
            .takeIf { it.isEmpty() || it in SUPPORTED_TAGS } ?: ""

    fun setLanguage(ctx: Context, tag: String) {
        val clean = if (tag in SUPPORTED_TAGS) tag else ""
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LANG, clean).apply()
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching {
                val lm = ctx.getSystemService(LocaleManager::class.java)
                lm?.applicationLocales = if (clean.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(clean)
            }
        }
    }

    fun currentLabel(ctx: Context, systemLabel: String): String {
        val tag = savedTag(ctx)
        return SUPPORTED.firstOrNull { it.tag == tag }?.nativeName ?: systemLabel
    }

    fun toLocale(tag: String): Locale = when (tag) {
        "zh-CN" -> Locale.SIMPLIFIED_CHINESE
        else -> Locale.forLanguageTag(tag)
    }

    /** Wraps [base] with the user's chosen locale (and RTL layout direction when applicable). */
    fun wrap(base: Context): Context {
        val tag = savedTag(base)
        if (tag.isEmpty()) return base
        val locale = toLocale(tag)
        Locale.setDefault(locale)
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(locale)
        cfg.setLocales(LocaleList(locale))
        cfg.setLayoutDirection(locale)
        return base.createConfigurationContext(cfg)
    }
}
