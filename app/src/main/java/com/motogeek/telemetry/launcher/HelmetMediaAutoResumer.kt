package com.motogeek.telemetry.launcher

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Waits for Bluetooth A2DP helmet audio routing to stabilize after ACC power-on,
 * then dispatches a single KEYCODE_MEDIA_PLAY event and cleans up its receiver.
 */
class HelmetMediaAutoResumer(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()

    @Volatile
    private var dispatched = false

    @Volatile
    private var receiverRegistered = false

    private var dispatchJob: Job? = null
    private var timeoutJob: Job? = null

    private val a2dpReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) return
            val state = try {
                intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
            } catch (_: SecurityException) {
                return
            }
            if (state == BluetoothProfile.STATE_CONNECTED) {
                scheduleMediaPlayDispatch()
            }
        }
    }

    fun start(timeoutMs: Long = DEFAULT_WAIT_TIMEOUT_MS) {
        synchronized(lock) {
            if (dispatched) return
            if (isA2dpOutputConnected()) {
                scheduleMediaPlayDispatch()
                return
            }
            registerReceiverSafely()
            timeoutJob?.cancel()
            timeoutJob = scope.launch {
                delay(timeoutMs.coerceAtLeast(AUDIO_ROUTING_SETTLE_DELAY_MS))
                cancel()
            }
        }
    }

    fun cancel() {
        synchronized(lock) {
            dispatchJob?.cancel()
            dispatchJob = null
            timeoutJob?.cancel()
            timeoutJob = null
            unregisterReceiverSafely()
        }
    }

    fun destroy() {
        cancel()
        scope.cancel()
    }

    private fun isA2dpOutputConnected(): Boolean {
        return try {
            val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            }
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun registerReceiverSafely() {
        if (receiverRegistered || !hasBluetoothConnectPermission()) return
        try {
            val filter = IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            ContextCompat.registerReceiver(
                appContext,
                a2dpReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            receiverRegistered = true
        } catch (_: SecurityException) {
            receiverRegistered = false
        } catch (_: Exception) {
            receiverRegistered = false
        }
    }

    private fun unregisterReceiverSafely() {
        if (!receiverRegistered) return
        receiverRegistered = false
        runCatching { appContext.unregisterReceiver(a2dpReceiver) }
    }

    private fun scheduleMediaPlayDispatch() {
        synchronized(lock) {
            if (dispatched || dispatchJob?.isActive == true) return
            unregisterReceiverSafely()
            timeoutJob?.cancel()
            timeoutJob = null
            dispatchJob = scope.launch {
                delay(AUDIO_ROUTING_SETTLE_DELAY_MS)
                dispatchPlayKeyOnce()
            }
        }
    }

    private fun dispatchPlayKeyOnce() {
        synchronized(lock) {
            if (dispatched) return
            dispatched = true
        }
        try {
            val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val eventTime = SystemClock.uptimeMillis()
            val down = KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY, 0)
            val up = KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY, 0)
            audioManager.dispatchMediaKeyEvent(down)
            audioManager.dispatchMediaKeyEvent(up)
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }
    }

    companion object {
        const val AUDIO_ROUTING_SETTLE_DELAY_MS = 1_500L
        const val DEFAULT_WAIT_TIMEOUT_MS = 120_000L
    }
}
