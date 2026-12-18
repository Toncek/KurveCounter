package com.motogeek.telemetry.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MediaDeckUiState(
    val packageName: String = "",
    val sourceLabel: String = "Media",
    val title: String = "Tap ▶ to resume",
    val isPlaying: Boolean = false,
    val isAudiobook: Boolean = false
)

class MotoMediaNotificationListener : NotificationListenerService() {

    companion object {
        const val SPOTIFY_PACKAGE = "com.spotify.music"
        val AUDIOBOOK_PACKAGES = setOf(
            "ak.alizandro.smartaudiobookplayer",
            "com.audioteka"
        )
        val SUPPORTED_PACKAGES = setOf(SPOTIFY_PACKAGE) + AUDIOBOOK_PACKAGES

        private val _deckState = MutableStateFlow(MediaDeckUiState())
        val deckState: StateFlow<MediaDeckUiState> = _deckState.asStateFlow()

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        @Volatile
        private var instance: MotoMediaNotificationListener? = null

        fun playPause() = instance?.togglePlayPause()
        fun nextOrSkipForward() = instance?.stepForward()
        fun prevOrRewind() = instance?.stepBackward()
        fun cycleSession() = instance?.selectNextSession()
        fun isAudiobookPlaying(): Boolean = _deckState.value.let { it.isPlaying && it.isAudiobook }

        fun openPlayerApp(context: Context) {
            val pkg = instance?.activeController?.packageName
                ?: _deckState.value.packageName.ifBlank { null }
                ?: SPOTIFY_PACKAGE
            val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
                ?: context.packageManager.getLaunchIntentForPackage(SPOTIFY_PACKAGE)
                ?: return
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(launchIntent) }
        }
    }

    private lateinit var sessionManager: MediaSessionManager
    private lateinit var audioManager: AudioManager
    private val controllers = mutableListOf<MediaController>()
    private var activeController: MediaController? = null
    private var lastKnownPackage: String = SPOTIFY_PACKAGE

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        rebuildControllers(list.orEmpty())
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = refreshUiState()
        override fun onMetadataChanged(metadata: MediaMetadata?) = refreshUiState()
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        _isConnected.value = true
        sessionManager = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val component = ComponentName(this, MotoMediaNotificationListener::class.java)
        runCatching {
            sessionManager.addOnActiveSessionsChangedListener(sessionsListener, component)
            rebuildControllers(sessionManager.getActiveSessions(component))
        }
    }

    override fun onListenerDisconnected() {
        controllers.forEach { it.unregisterCallback(controllerCallback) }
        controllers.clear()
        if (::sessionManager.isInitialized) {
            runCatching { sessionManager.removeOnActiveSessionsChangedListener(sessionsListener) }
        }
        activeController = null
        _isConnected.value = false
        instance = null
        super.onListenerDisconnected()
    }

    private fun rebuildControllers(list: List<MediaController>) {
        controllers.forEach { it.unregisterCallback(controllerCallback) }
        controllers.clear()
        val sorted = list.sortedByDescending { it.packageName in SUPPORTED_PACKAGES }
        sorted.forEach { c ->
            c.registerCallback(controllerCallback)
            controllers.add(c)
        }
        activeController = controllers.firstOrNull {
            it.playbackState?.state in setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING)
        } ?: controllers.firstOrNull { it.packageName == lastKnownPackage }
            ?: controllers.firstOrNull()
        activeController?.packageName?.let { lastKnownPackage = it }
        refreshUiState()
    }

    private fun refreshUiState() {
        controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        }?.let {
            activeController = it
            lastKnownPackage = it.packageName
        }
        val c = activeController
        if (c == null) {
            _deckState.value = MediaDeckUiState()
            return
        }
        val pkg = c.packageName
        val meta = c.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: pkg.substringAfterLast('.')
        val durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val isBook = (pkg in AUDIOBOOK_PACKAGES) || durationMs > 15L * 60_000L
        val label = when (pkg) {
            SPOTIFY_PACKAGE -> "Spotify"
            "ak.alizandro.smartaudiobookplayer" -> "AudioBook"
            "com.audioteka" -> "Audioteka"
            else -> pkg.substringAfterLast('.')
        }
        _deckState.value = MediaDeckUiState(
            packageName = pkg,
            sourceLabel = label,
            title = title,
            isPlaying = c.playbackState?.state == PlaybackState.STATE_PLAYING,
            isAudiobook = isBook
        )
    }

    private fun togglePlayPause() {
        val c = activeController
        if (c != null) {
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) {
                c.transportControls.pause()
            } else {
                c.transportControls.play()
            }
        } else if (::audioManager.isInitialized) {
            val now = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(
                KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY, 0)
            )
            audioManager.dispatchMediaKeyEvent(
                KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY, 0)
            )
        }
    }

    private fun stepForward() {
        val c = activeController ?: return
        if (_deckState.value.isAudiobook) seekRelative(c, +30_000L) else c.transportControls.skipToNext()
    }

    private fun stepBackward() {
        val c = activeController ?: return
        if (_deckState.value.isAudiobook) seekRelative(c, -15_000L) else c.transportControls.skipToPrevious()
    }

    private fun seekRelative(c: MediaController, deltaMs: Long) {
        val st = c.playbackState ?: return
        val actions = st.actions
        if ((actions and PlaybackState.ACTION_SEEK_TO) != 0L && st.position != PlaybackState.PLAYBACK_POSITION_UNKNOWN) {
            val elapsed = if (st.state == PlaybackState.STATE_PLAYING) {
                ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
            } else {
                0L
            }
            val rawDuration = c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            val maxDuration = if (rawDuration > 0L) rawDuration else Long.MAX_VALUE
            val target = (st.position + elapsed + deltaMs).coerceIn(0L, maxDuration)
            c.transportControls.seekTo(target)
        } else if (deltaMs < 0 && (actions and PlaybackState.ACTION_REWIND) != 0L) {
            c.transportControls.rewind()
        } else if (deltaMs > 0 && (actions and PlaybackState.ACTION_FAST_FORWARD) != 0L) {
            c.transportControls.fastForward()
        }
    }

    private fun selectNextSession() {
        if (controllers.size <= 1) return
        val idx = controllers.indexOf(activeController)
        activeController = controllers[(idx + 1) % controllers.size]
        activeController?.packageName?.let { lastKnownPackage = it }
        refreshUiState()
    }
}

/** Ducks Spotify under nav TTS, cleanly pauses Audiobooks over VIMOTO V8S A2DP. */
fun AudioManager.buildNavTtsFocusRequest(
    listener: AudioManager.OnAudioFocusChangeListener
): AudioFocusRequest {
    val focusGain = if (MotoMediaNotificationListener.isAudiobookPlaying()) {
        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
    } else {
        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
    }
    return AudioFocusRequest.Builder(focusGain)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .setOnAudioFocusChangeListener(listener)
        .build()
}
