package com.motogeek.telemetry.domain.navigation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.theme.AppLang
import java.util.Locale

class VoiceNavigationSpeaker(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = TelemetryPreferences(appContext)
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val initLock = Any()
    private val focusLock = Any()
    private var tts: TextToSpeech? = null
    @Volatile
    private var isReady = false
    @Volatile
    private var pendingMessage: String? = null
    @Volatile
    private var hasAudioFocus = false
    @Volatile
    private var activeUtteranceId: String? = null

    private val navAudioAttributes: AudioAttributes? by lazy {
        try {
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        } catch (_: Throwable) {
            null
        }
    }

    private val audioFocusRequest: AudioFocusRequest? by lazy {
        try {
            val builder = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { }
            navAudioAttributes?.let { builder.setAudioAttributes(it) }
            builder.build()
        } catch (_: Throwable) {
            null
        }
    }

    init {
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val queued: String?
                    synchronized(initLock) {
                        isReady = true
                        queued = pendingMessage
                        pendingMessage = null
                    }
                    updateLanguage()
                    navAudioAttributes?.let { attrs ->
                        try {
                            tts?.setAudioAttributes(attrs)
                        } catch (_: Exception) {
                        }
                    }
                    try {
                        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) = Unit

                            override fun onDone(utteranceId: String?) {
                                abandonAudioFocus(utteranceId)
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                abandonAudioFocus(utteranceId)
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                abandonAudioFocus(utteranceId)
                            }

                            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                                abandonAudioFocus(utteranceId)
                            }
                        })
                    } catch (_: Exception) {
                    }
                    if (!queued.isNullOrBlank()) {
                        speakNow(queued)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    fun updateLanguage() {
        val code = prefs.appLanguageCode
        val locale = Locale.forLanguageTag(AppLang.fromCode(code).ttsLocaleTag)
        try {
            tts?.language = locale
        } catch (_: Exception) {
        }
    }

    fun speak(message: String) {
        if (message.isBlank()) return
        synchronized(initLock) {
            if (!isReady) {
                pendingMessage = message
                return
            }
        }
        speakNow(message)
    }

    private fun speakNow(message: String) {
        updateLanguage()
        requestAudioFocus()
        val utteranceId = "kurve_nav_${System.currentTimeMillis()}"
        synchronized(focusLock) {
            activeUtteranceId = utteranceId
        }
        try {
            val result = tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            if (result != TextToSpeech.SUCCESS) {
                abandonAudioFocus(utteranceId)
            }
        } catch (_: Exception) {
            abandonAudioFocus(utteranceId)
        }
    }

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        val req = audioFocusRequest ?: return true
        synchronized(focusLock) {
            if (hasAudioFocus) return true
            val res = try {
                am.requestAudioFocus(req)
            } catch (_: Exception) {
                AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
            hasAudioFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            return hasAudioFocus
        }
    }

    private fun abandonAudioFocus(utteranceId: String? = null) {
        val am = audioManager ?: return
        val req = audioFocusRequest ?: return
        synchronized(focusLock) {
            if (utteranceId != null && activeUtteranceId != null && utteranceId != activeUtteranceId) {
                return
            }
            activeUtteranceId = null
            if (hasAudioFocus) {
                try {
                    am.abandonAudioFocusRequest(req)
                } catch (_: Exception) {
                }
                hasAudioFocus = false
            }
        }
    }

    fun shutdown() {
        synchronized(initLock) {
            pendingMessage = null
            isReady = false
        }
        abandonAudioFocus()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
    }
}
