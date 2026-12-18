package com.motogeek.telemetry.ui.theme

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

enum class AppLang(
    val code: String,
    val shortLabel: String,
    val nativeName: String,
    val englishName: String,
    val displayName: String,
    val flagEmoji: String,
    val ttsLocaleTag: String,
    val llmLanguageDirectiveName: String
) {
    EN("en", "EN", "English", "English", "English", "🇬🇧", "en-US", "English"),
    SK("sk", "SK", "Slovenčina", "Slovak", "Slovenčina", "🇸🇰", "sk-SK", "Slovak (Slovenčina)"),
    TH("th", "TH", "ไทย", "Thai", "ไทย (Thai)", "🇹🇭", "th-TH", "Thai (ภาษาไทย)");

    @Deprecated(
        message = "Use 3-argument pick(en, sk, th) so Thai localization is not skipped.",
        replaceWith = ReplaceWith("pick(en, sk, th)")
    )
    fun pick(en: String, sk: String): String = if (this == SK) sk else en

    fun pick(en: String, sk: String, th: String): String = when (this) {
        SK -> sk
        TH -> th
        EN -> en
    }

    fun pickMap(defaultEn: String, translations: Map<AppLang, String>): String =
        translations[this] ?: defaultEn

    fun next(): AppLang = entries[(ordinal + 1) % entries.size]

    fun toLocale(): Locale = Locale.forLanguageTag(code)

    fun localizedContext(base: Context): Context {
        val config = Configuration(base.resources.configuration)
        config.setLocale(toLocale())
        return base.createConfigurationContext(config)
    }

    companion object {
        fun fromCode(code: String?): AppLang =
            entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: EN

        fun defaultForSystemLocale(locale: Locale = Locale.getDefault()): AppLang =
            fromCode(locale.language)
    }
}

val LocalAppLang = compositionLocalOf { AppLang.EN }

@Deprecated(
    message = "Use 3-argument tr(en, sk, th) so Thai localization is not skipped.",
    replaceWith = ReplaceWith("tr(en, sk, th)")
)
@Composable
fun tr(en: String, sk: String): String = LocalAppLang.current.pick(en, sk)

@Composable
fun tr(en: String, sk: String, th: String): String = LocalAppLang.current.pick(en, sk, th)

@Composable
fun trRes(@StringRes resId: Int, vararg formatArgs: Any): String {
    val lang = LocalAppLang.current
    val baseContext = LocalContext.current
    val localized = remember(baseContext, lang) { lang.localizedContext(baseContext) }
    return if (formatArgs.isEmpty()) {
        localized.getString(resId)
    } else {
        localized.getString(resId, *formatArgs)
    }
}
