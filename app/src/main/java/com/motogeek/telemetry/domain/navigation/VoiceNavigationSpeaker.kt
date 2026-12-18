package com.motogeek.telemetry.domain.navigation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.motogeek.telemetry.car.CarNavigationBridge
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.theme.AppLang
import java.util.Locale

object NavAudioFocusPolicy {
    @Volatile
    var isAudiobookPlayingProvider: () -> Boolean = { false }
}

/**
 * Computes Bluetooth / Car Audio pre-roll and post-roll silence durations so Android's
 * audio pipeline and Bluetooth HFP/A2DP intercoms or Android Auto head units wake up
 * before the first spoken syllable (preventing clipped instructions like "rn right").
 */
object VoiceSpeechTimingPolicy {
    const val BLUETOOTH_OR_CAR_PREROLL_MS = 450L
    const val FRESH_FOCUS_PREROLL_MS = 280L
    const val WARM_FOCUS_PREROLL_MS = 120L
    const val TAIL_HOLD_MS = 180L

    fun computePrerollMs(
        wasAudioFocused: Boolean,
        isExternalAudioOutput: Boolean,
        isCarSessionActive: Boolean
    ): Long {
        if (isCarSessionActive || isExternalAudioOutput) {
            return if (wasAudioFocused) FRESH_FOCUS_PREROLL_MS else BLUETOOTH_OR_CAR_PREROLL_MS
        }
        return if (wasAudioFocused) WARM_FOCUS_PREROLL_MS else FRESH_FOCUS_PREROLL_MS
    }
}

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
    private var activeFocusRequest: AudioFocusRequest? = null
    @Volatile
    private var activeTailUtteranceId: String? = null
    @Volatile
    private var lastAppliedLanguageCode: String? = null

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

    private fun buildAudioFocusRequest(focusGain: Int): AudioFocusRequest? {
        return try {
            val builder = AudioFocusRequest.Builder(focusGain)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { }
            navAudioAttributes?.let { builder.setAudioAttributes(it) }
            builder.build()
        } catch (_: Throwable) {
            null
        }
    }

    private val duckFocusRequest: AudioFocusRequest? by lazy {
        buildAudioFocusRequest(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
    }

    private val pauseFocusRequest: AudioFocusRequest? by lazy {
        buildAudioFocusRequest(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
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
                    updateLanguage(force = true)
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
                    if (!queued.isNullOrBlank() && !prefs.voiceGuidanceMuted) {
                        speakNow(queued)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    fun updateLanguage(force: Boolean = false) {
        val code = prefs.appLanguageCode
        if (!force && code.equals(lastAppliedLanguageCode, ignoreCase = true)) {
            return
        }
        val locale = Locale.forLanguageTag(AppLang.fromCode(code).ttsLocaleTag)
        try {
            tts?.language = locale
            lastAppliedLanguageCode = code
        } catch (_: Exception) {
        }
    }

    fun speak(message: String) {
        val trimmed = message.trim()
        if (trimmed.isEmpty()) return
        if (prefs.voiceGuidanceMuted) {
            synchronized(initLock) { pendingMessage = null }
            return
        }
        synchronized(initLock) {
            if (!isReady) {
                pendingMessage = trimmed
                return
            }
        }
        speakNow(trimmed)
    }

    fun stopImmediately() {
        synchronized(initLock) {
            pendingMessage = null
        }
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
        abandonAudioFocus()
    }

    private fun isExternalAudioOutputActive(): Boolean {
        val am = audioManager ?: return false
        return try {
            val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            devices.any { device ->
                when (device.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    AudioDeviceInfo.TYPE_USB_ACCESSORY,
                    AudioDeviceInfo.TYPE_USB_DEVICE,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_AUX_LINE -> true
                    else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (
                        device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                        )
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun speakNow(message: String) {
        if (prefs.voiceGuidanceMuted) return
        updateLanguage(force = false)
        val wasFocused = synchronized(focusLock) { hasAudioFocus }
        requestAudioFocus()
        val now = System.currentTimeMillis()
        val prerollId = "kurve_preroll_$now"
        val speechId = "kurve_nav_$now"
        val tailId = "kurve_tail_$now"
        val prerollMs = VoiceSpeechTimingPolicy.computePrerollMs(
            wasAudioFocused = wasFocused,
            isExternalAudioOutput = isExternalAudioOutputActive(),
            isCarSessionActive = CarNavigationBridge.isCarSessionActive
        )
        synchronized(focusLock) {
            activeTailUtteranceId = tailId
        }
        try {
            val engine = tts
            if (engine == null) {
                abandonAudioFocus(tailId)
                return
            }
            // Prime Bluetooth/Car audio sink & music ducking with silence before the first spoken syllable.
            val prerollRes = engine.playSilentUtterance(prerollMs, TextToSpeech.QUEUE_FLUSH, prerollId)
            val queueMode = if (prerollRes == TextToSpeech.SUCCESS) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH
            val speakRes = engine.speak(message, queueMode, null, speechId)
            if (speakRes != TextToSpeech.SUCCESS) {
                abandonAudioFocus(tailId)
                return
            }
            val tailRes = engine.playSilentUtterance(
                VoiceSpeechTimingPolicy.TAIL_HOLD_MS,
                TextToSpeech.QUEUE_ADD,
                tailId
            )
            if (tailRes != TextToSpeech.SUCCESS) {
                synchronized(focusLock) {
                    activeTailUtteranceId = speechId
                }
            }
        } catch (_: Exception) {
            abandonAudioFocus(tailId)
        }
    }

    private fun selectAudioFocusRequest(): AudioFocusRequest? {
        val isAudiobook = try {
            NavAudioFocusPolicy.isAudiobookPlayingProvider()
        } catch (_: Throwable) {
            false
        }
        return if (isAudiobook) pauseFocusRequest else duckFocusRequest
    }

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        val desiredReq = selectAudioFocusRequest() ?: return true
        synchronized(focusLock) {
            if (hasAudioFocus) {
                if (activeFocusRequest === desiredReq) return true
                activeFocusRequest?.let { oldReq ->
                    try {
                        am.abandonAudioFocusRequest(oldReq)
                    } catch (_: Exception) {
                    }
                }
                hasAudioFocus = false
                activeFocusRequest = null
            }
            val res = try {
                am.requestAudioFocus(desiredReq)
            } catch (_: Exception) {
                AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
            hasAudioFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            activeFocusRequest = if (hasAudioFocus) desiredReq else null
            return hasAudioFocus
        }
    }

    private fun abandonAudioFocus(utteranceId: String? = null) {
        val am = audioManager ?: return
        synchronized(focusLock) {
            if (utteranceId != null && activeTailUtteranceId != null && utteranceId != activeTailUtteranceId) {
                return
            }
            activeTailUtteranceId = null
            if (hasAudioFocus) {
                activeFocusRequest?.let { reqToAbandon ->
                    try {
                        am.abandonAudioFocusRequest(reqToAbandon)
                    } catch (_: Exception) {
                    }
                }
                hasAudioFocus = false
                activeFocusRequest = null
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
