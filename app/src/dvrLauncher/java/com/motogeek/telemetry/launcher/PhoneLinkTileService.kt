package com.motogeek.telemetry.launcher

import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile for manually arming/launching Android Auto (CarLetter) or
 * cleanly disconnecting while keeping OEM auto-boot/auto-connect guards disabled.
 */
class PhoneLinkTileService : TileService() {

    private val prefs by lazy {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    override fun onStartListening() {
        super.onStartListening()
        val isInstalled = PhoneLinkController.isCarLetterInstalled(this)
        val connectState = readConnectState()
        var manuallyArmed = prefs.getBoolean(KEY_MANUALLY_ARMED, false)
        val armedAtMs = prefs.getLong(KEY_MANUALLY_ARMED_AT_MS, 0L)

        if (manuallyArmed && connectState == 0) {
            val ageMs = System.currentTimeMillis() - armedAtMs
            if (armedAtMs <= 0L || ageMs > ARMED_TIMEOUT_MS) {
                manuallyArmed = false
                setManuallyArmed(false)
            }
        }

        val visualState = PhoneLinkController.resolveVisualState(
            isInstalled = isInstalled,
            connectState = connectState,
            manuallyArmed = manuallyArmed
        )
        val subtitle = when (visualState) {
            TileVisualState.UNAVAILABLE -> SUBTITLE_DISABLED
            TileVisualState.ACTIVE -> if (connectState == 1) SUBTITLE_CONNECTED else SUBTITLE_READY
            TileVisualState.INACTIVE -> SUBTITLE_MANUAL_OFF
        }
        applyTileState(visualState, subtitle)
    }

    override fun onClick() {
        super.onClick()
        val isInstalled = PhoneLinkController.isCarLetterInstalled(this)
        val connectState = readConnectState()
        val manuallyArmed = prefs.getBoolean(KEY_MANUALLY_ARMED, false)
        val visualState = PhoneLinkController.resolveVisualState(
            isInstalled = isInstalled,
            connectState = connectState,
            manuallyArmed = manuallyArmed
        )

        when (visualState) {
            TileVisualState.UNAVAILABLE -> {
                applyTileState(TileVisualState.UNAVAILABLE, SUBTITLE_DISABLED)
            }

            TileVisualState.ACTIVE -> {
                setManuallyArmed(false)
                PhoneLinkController.requestDisconnect(this)
                applyTileState(TileVisualState.INACTIVE, SUBTITLE_MANUAL_OFF)
            }

            TileVisualState.INACTIVE -> {
                PhoneLinkController.enforceNoAutoStartGuards(this)
                setManuallyArmed(true)
                applyTileState(TileVisualState.ACTIVE, SUBTITLE_LAUNCHING)
                try {
                    val intent = PhoneLinkController.buildAndroidAutoLaunchIntent()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val pendingIntent = PendingIntent.getActivity(
                            this,
                            0,
                            intent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                        startActivityAndCollapse(pendingIntent)
                    } else {
                        @Suppress("DEPRECATION")
                        startActivityAndCollapse(intent)
                    }
                } catch (_: Throwable) {
                    setManuallyArmed(false)
                    applyTileState(TileVisualState.INACTIVE, SUBTITLE_MANUAL_OFF)
                }
            }
        }
    }

    private fun readConnectState(): Int = runCatching {
        Settings.System.getInt(contentResolver, PhoneLinkController.SETTING_CONNECT_STATE, 0)
    }.getOrDefault(0)

    private fun setManuallyArmed(armed: Boolean) {
        prefs.edit()
            .putBoolean(KEY_MANUALLY_ARMED, armed)
            .putLong(KEY_MANUALLY_ARMED_AT_MS, if (armed) System.currentTimeMillis() else 0L)
            .apply()
    }

    private fun applyTileState(visualState: TileVisualState, subtitle: String) {
        val tile = qsTile ?: return
        tile.label = TILE_LABEL
        tile.state = when (visualState) {
            TileVisualState.UNAVAILABLE -> Tile.STATE_UNAVAILABLE
            TileVisualState.INACTIVE -> Tile.STATE_INACTIVE
            TileVisualState.ACTIVE -> Tile.STATE_ACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.updateTile()
    }

    private companion object {
        const val PREFS_NAME = "phone_link_tile_prefs"
        const val KEY_MANUALLY_ARMED = "manually_armed"
        const val KEY_MANUALLY_ARMED_AT_MS = "manually_armed_at_ms"
        const val ARMED_TIMEOUT_MS = 10L * 60L * 1000L

        const val TILE_LABEL = "Android Auto"
        const val SUBTITLE_CONNECTED = "Connected"
        const val SUBTITLE_READY = "Ready"
        const val SUBTITLE_LAUNCHING = "Launching"
        const val SUBTITLE_MANUAL_OFF = "Manual OFF"
        const val SUBTITLE_DISABLED = "Disabled"
    }
}
