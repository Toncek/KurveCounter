package com.motogeek.telemetry.domain.navigation

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.theme.AppLang
import java.util.Locale

class VoiceNavigationSpeaker(context: Context) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    @Volatile
    private var isReady = false

    init {
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    isReady = true
                    updateLanguage()
                    tts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                }
            }
        } catch (_: Exception) {
        }
    }

    fun updateLanguage() {
        val code = TelemetryPreferences(appContext).appLanguageCode
        val locale = Locale.forLanguageTag(AppLang.fromCode(code).ttsLocaleTag)
        try {
            tts?.language = locale
        } catch (_: Exception) {
        }
    }

    fun speak(message: String) {
        if (!isReady || message.isBlank()) return
        updateLanguage()
        try {
            tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "kurve_nav_${System.currentTimeMillis()}")
        } catch (_: Exception) {
        }
    }

    fun shutdown() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        isReady = false
    }
}
