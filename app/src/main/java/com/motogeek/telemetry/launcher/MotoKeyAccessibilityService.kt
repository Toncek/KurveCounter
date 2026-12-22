package com.motogeek.telemetry.launcher

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.motogeek.telemetry.service.TelemetryForegroundService

class MotoKeyAccessibilityService : AccessibilityService() {

    companion object {
        const val ACTION_HANDLEBAR_KEY = "com.motogeek.telemetry.ACTION_HANDLEBAR_KEY"
        const val EXTRA_CMD = "cmd"
        private const val TAG = "MotoKeyA11y"
        private const val LONG_PRESS_TIMEOUT_MS = 550L
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"

        @Volatile
        var lastForegroundPackage: String = ""
            internal set

        @Volatile
        var lastForegroundTimestampMs: Long = 0L
            internal set

        fun recentForegroundPackageWithin(nowMs: Long, windowMs: Long): String? {
            val pkg = lastForegroundPackage
            val ts = lastForegroundTimestampMs
            if (pkg.isBlank() || ts <= 0L) return null
            val ageMs = nowMs - ts
            return if (ageMs in 0L..windowMs) pkg else null
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var longPressFired = false
    private var activeDownSlot: HandlebarSlot? = null
    private var powerReceiverRegistered = false

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                "acc_disconnect", "com.zqc.action.system_sleep", Intent.ACTION_SHUTDOWN -> {
                    runCatching {
                        ctx.startService(
                            Intent(ctx, TelemetryForegroundService::class.java).apply {
                                action = TelemetryForegroundService.ACTION_EMERGENCY_FLUSH
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (!powerReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction("acc_connect")
                addAction("acc_disconnect")
                addAction("com.zqc.action.system_sleep")
                addAction("com.zqc.action.system_wakeup")
                addAction(Intent.ACTION_SHUTDOWN)
            }
            ContextCompat.registerReceiver(
                this,
                powerReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            powerReceiverRegistered = true
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()?.trim().orEmpty()
            if (pkg.isNotBlank() && pkg != SYSTEM_UI_PACKAGE) {
                lastForegroundPackage = pkg
                lastForegroundTimestampMs = System.currentTimeMillis()
            }
        }
    }

    override fun onInterrupt() {
        handler.removeCallbacksAndMessages(null)
        activeDownSlot = null
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        activeDownSlot = null
        if (powerReceiverRegistered) {
            runCatching { unregisterReceiver(powerReceiver) }
            powerReceiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val isHardwareDevice = event.deviceId > 0 && event.device?.isVirtual != true
        val slot = HandlebarKeyMapper.resolveSlot(
            keyCode = code,
            scanCode = event.scanCode,
            isHardwareDevice = isHardwareDevice
        )
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            Log.i(TAG, "hwKey action=${event.action} keyCode=$code scanCode=${event.scanCode} devId=${event.deviceId} dev=${event.device?.name} slot=$slot")
        }
        // Always pass POWER, HOME, VOLUME_UP, VOLUME_DOWN and any non-allowlisted key through natively.
        if (slot == null) return false

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    activeDownSlot = slot
                    longPressFired = false
                    handler.removeCallbacksAndMessages(null)
                    handler.postDelayed({
                        if (activeDownSlot == slot) {
                            longPressFired = true
                            dispatchAction(slot, longPress = true)
                        }
                    }, LONG_PRESS_TIMEOUT_MS)
                }
                return true
            }
            KeyEvent.ACTION_UP -> {
                handler.removeCallbacksAndMessages(null)
                if (!longPressFired && activeDownSlot == slot) {
                    dispatchAction(slot, longPress = false)
                }
                activeDownSlot = null
                return true
            }
        }
        return true
    }

    private fun dispatchAction(slot: HandlebarSlot, longPress: Boolean) {
        when (HandlebarKeyMapper.resolveAction(slot, longPress)) {
            HandlebarAction.VOLUME_UP -> adjustMusicVolume(AudioManager.ADJUST_RAISE)
            HandlebarAction.VOLUME_DOWN -> adjustMusicVolume(AudioManager.ADJUST_LOWER)
            HandlebarAction.LOCK_VIDEO -> lockVideoWithToast()
            HandlebarAction.MEDIA_NEXT -> MotoMediaNotificationListener.nextOrSkipForward()
            HandlebarAction.MEDIA_PREV -> MotoMediaNotificationListener.prevOrRewind()
            HandlebarAction.MEDIA_PLAY_PAUSE -> MotoMediaNotificationListener.playPause()
            HandlebarAction.TOGGLE_CAM_PREVIEW -> OemDvrBridge.toggleFullPreview(this)
            HandlebarAction.MAP_RECENTER -> sendCockpitEvent("MAP_RECENTER")
            HandlebarAction.DROP_WAYPOINT -> sendCockpitEvent("DROP_WAYPOINT")
        }
    }

    private fun adjustMusicVolume(direction: Int) {
        val audioManager = getSystemService(AudioManager::class.java) ?: return
        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            direction,
            AudioManager.FLAG_SHOW_UI
        )
    }

    private fun lockVideoWithToast() {
        if (OemDvrBridge.triggerLockVideo(this)) {
            handler.post {
                Toast.makeText(this, "Video locked ✓", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun sendCockpitEvent(action: String) {
        sendBroadcast(Intent(ACTION_HANDLEBAR_KEY).apply {
            setPackage(packageName)
            putExtra(EXTRA_CMD, action)
        })
    }
}
