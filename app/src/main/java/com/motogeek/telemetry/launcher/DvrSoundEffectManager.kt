package com.motogeek.telemetry.launcher

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import com.motogeek.telemetry.BuildConfig
import com.motogeek.telemetry.service.TelemetryPreferences
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure JVM policy for DVR boot/wake/shutdown sound resolution and debouncing.
 */
object DvrSoundEffectPolicy {
    enum class SoundEvent {
        BOOT,
        SHUTDOWN
    }

    const val DEBOUNCE_MS = 15_000L
    const val CUSTOM_DIR_RELATIVE = "MotoDVR/sounds"
    const val SPEAKER_GAIN = 0.30f
    const val BT_A2DP_GAIN = 0.75f

    fun resolvePlayerGain(isBluetoothA2dpActive: Boolean): Float =
        if (isBluetoothA2dpActive) BT_A2DP_GAIN else SPEAKER_GAIN

    private val BOOT_CUSTOM_NAMES = listOf("boot.ogg", "boot.mp3", "boot.wav")
    private val SHUTDOWN_CUSTOM_NAMES = listOf("shutdown.ogg", "shutdown.mp3", "shutdown.wav")

    fun resolveCustomFile(soundsDir: File, event: SoundEvent): File? {
        if (!soundsDir.exists() || !soundsDir.isDirectory) return null
        val candidates = when (event) {
            SoundEvent.BOOT -> BOOT_CUSTOM_NAMES
            SoundEvent.SHUTDOWN -> SHUTDOWN_CUSTOM_NAMES
        }
        for (name in candidates) {
            val file = File(soundsDir, name)
            if (file.isFile && file.canRead() && file.length() > 0L) {
                return file
            }
        }
        return null
    }

    fun shouldPlay(
        enabled: Boolean,
        lastPlayedMs: Long,
        nowMs: Long,
        debounceMs: Long = DEBOUNCE_MS
    ): Boolean {
        if (!enabled) return false
        return lastPlayedMs < 0L || (nowMs - lastPlayedMs) >= debounceMs
    }
}

/**
 * Plays reversible TARDIS-inspired boot/wake and ACC shutdown chimes on `dvrLauncher` builds.
 * Supports non-root custom drop-in overrides under `/sdcard/MotoDVR/sounds/`.
 */
object DvrSoundEffectManager {
    private const val TAG = "DvrSoundEffectManager"
    private const val RAW_BOOT_NAME = "dvr_tardis_boot"
    private const val RAW_SHUTDOWN_NAME = "dvr_tardis_shutdown"

    private val lastBootPlayedMs = AtomicLong(-1L)
    private val lastShutdownPlayedMs = AtomicLong(-1L)
    private val playLock = Any()

    fun defaultCustomDir(): File =
        File(Environment.getExternalStorageDirectory(), DvrSoundEffectPolicy.CUSTOM_DIR_RELATIVE)

    fun playBootSound(context: Context) {
        // No-op: DVR head unit has no integrated speaker.
    }

    fun playTestBootSound(context: Context) {
        triggerSound(context.applicationContext, DvrSoundEffectPolicy.SoundEvent.BOOT, bypassGates = true)
    }

    fun playShutdownSound(context: Context) {
        // No-op: DVR head unit has no integrated speaker.
    }

    private fun triggerSound(
        appContext: Context,
        event: DvrSoundEffectPolicy.SoundEvent,
        bypassGates: Boolean = false
    ) {
        if (!BuildConfig.IS_DVR_LAUNCHER) return
        if (!bypassGates) {
            val enabled = runCatching { TelemetryPreferences(appContext).dvrBootSoundsEnabled }.getOrDefault(false)
            val nowMs = SystemClock.elapsedRealtime()
            val tracker = when (event) {
                DvrSoundEffectPolicy.SoundEvent.BOOT -> lastBootPlayedMs
                DvrSoundEffectPolicy.SoundEvent.SHUTDOWN -> lastShutdownPlayedMs
            }
            synchronized(playLock) {
                if (!DvrSoundEffectPolicy.shouldPlay(enabled, tracker.get(), nowMs)) {
                    return
                }
                tracker.set(nowMs)
            }
        }

        val customFile = runCatching {
            DvrSoundEffectPolicy.resolveCustomFile(defaultCustomDir(), event)
        }.getOrNull()

        val rawName = when (event) {
            DvrSoundEffectPolicy.SoundEvent.BOOT -> RAW_BOOT_NAME
            DvrSoundEffectPolicy.SoundEvent.SHUTDOWN -> RAW_SHUTDOWN_NAME
        }
        val rawResId = if (customFile == null) {
            appContext.resources.getIdentifier(rawName, "raw", appContext.packageName)
        } else {
            0
        }
        if (customFile == null && rawResId == 0) {
            Log.w(TAG, "No sound asset found for $event")
            return
        }

        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val btActive = runCatching {
            audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                ?.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP } == true
        }.getOrDefault(false)
        val gain = DvrSoundEffectPolicy.resolvePlayerGain(btActive)

        var player: MediaPlayer? = null
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setOnCompletionListener { mp -> runCatching { mp.release() } }
                setOnErrorListener { mp, what, extra ->
                    Log.w(TAG, "MediaPlayer error for $event what=$what extra=$extra")
                    runCatching { mp.release() }
                    true
                }
                setOnPreparedListener { mp ->
                    runCatching { mp.start() }.onFailure { err ->
                        Log.w(TAG, "MediaPlayer start failed for $event", err)
                        runCatching { mp.release() }
                    }
                }
            }

            if (customFile != null) {
                player.setDataSource(customFile.absolutePath)
                Log.i(TAG, "Playing custom $event chime: ${customFile.name} gain=$gain")
            } else {
                val afd = appContext.resources.openRawResourceFd(rawResId)
                    ?: throw IllegalStateException("Missing raw fd for $rawName")
                try {
                    player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                } finally {
                    runCatching { afd.close() }
                }
                Log.i(TAG, "Playing bundled $event chime: $rawName gain=$gain")
            }
            player.setVolume(gain, gain)
            player.prepareAsync()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to play $event sound", t)
            runCatching { player?.release() }
        }
    }
}
