package com.motogeek.telemetry.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings

enum class TileVisualState {
    UNAVAILABLE,
    INACTIVE,
    ACTIVE
}

/**
 * Pure-logic state resolver and CarLetter Settings.System controller for the
 * dvrLauncher Android Auto / PhoneLink Quick Settings tile.
 */
object PhoneLinkController {
    const val PACKAGE_CARLETTER = "com.carletter.car"
    const val ACTIVITY_CARLETTER = "com.carletter.car.ui.CarletterActivity"
    const val EXTRA_FRAGMENT_TYPE_TAG = "FragmentTypeTag"
    const val MODE_ANDROID_AUTO = 3

    const val SETTING_CONNECT_STATE = "carletter_connect_state"
    const val SETTING_ALLOW_AUTO_BOOT_AA = "allowAutoBootAndroidAuto"
    const val SETTING_ALLOW_AUTO_BOOT_CP = "allowAutoBootCarplay"
    const val SETTING_ALLOW_AUTO_START_BT = "allowAutoStartCarplayByBT"
    const val SETTING_STOP_PHONE_CONNECTION = "stopPhoneConnection"

    fun resolveVisualState(
        isInstalled: Boolean,
        connectState: Int,
        manuallyArmed: Boolean
    ): TileVisualState {
        if (!isInstalled) return TileVisualState.UNAVAILABLE
        return if (connectState == 1 || manuallyArmed) {
            TileVisualState.ACTIVE
        } else {
            TileVisualState.INACTIVE
        }
    }

    fun nextStopNonce(currentValue: Int): Int =
        if (currentValue < 1 || currentValue >= 9999) 1 else currentValue + 1

    fun buildAndroidAutoLaunchIntent(): Intent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
        component = ComponentName(PACKAGE_CARLETTER, ACTIVITY_CARLETTER)
        putExtra(EXTRA_FRAGMENT_TYPE_TAG, MODE_ANDROID_AUTO)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun enforceNoAutoStartGuards(context: Context): Boolean {
        return runCatching {
            if (!Settings.System.canWrite(context)) return false
            val cr = context.contentResolver
            Settings.System.putInt(cr, SETTING_ALLOW_AUTO_BOOT_AA, 1)
            Settings.System.putInt(cr, SETTING_ALLOW_AUTO_BOOT_CP, 1)
            Settings.System.putInt(cr, SETTING_ALLOW_AUTO_START_BT, 1)
            true
        }.getOrDefault(false)
    }

    fun requestDisconnect(context: Context): Boolean {
        if (!enforceNoAutoStartGuards(context)) return false
        return runCatching {
            if (!Settings.System.canWrite(context)) return false
            val cr = context.contentResolver
            val current = Settings.System.getInt(cr, SETTING_STOP_PHONE_CONNECTION, 0)
            Settings.System.putInt(cr, SETTING_STOP_PHONE_CONNECTION, nextStopNonce(current))
            true
        }.getOrDefault(false)
    }

    fun isCarLetterInstalled(context: Context): Boolean {
        return runCatching {
            context.packageManager.getApplicationInfo(PACKAGE_CARLETTER, 0).enabled
        }.getOrDefault(false)
    }
}
