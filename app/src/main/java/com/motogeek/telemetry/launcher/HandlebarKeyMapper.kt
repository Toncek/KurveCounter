package com.motogeek.telemetry.launcher

import android.view.KeyEvent

enum class HandlebarSlot {
    BTN_1,
    BTN_2,
    BTN_3,
    CAM_BTN,
    FOCUS_BTN
}

enum class HandlebarAction {
    VOLUME_UP,
    VOLUME_DOWN,
    LOCK_VIDEO,
    MEDIA_NEXT,
    MEDIA_PREV,
    MEDIA_PLAY_PAUSE,
    TOGGLE_CAM_PREVIEW,
    MAP_RECENTER,
    DROP_WAYPOINT
}

/**
 * Pure-JVM handlebar GPIO scanCode and Android keyCode mapping policy.
 */
object HandlebarKeyMapper {
    const val SCAN_GPIO_F1 = 59
    const val SCAN_GPIO_F2 = 60
    const val SCAN_GPIO_F3 = 61
    const val SCAN_GPIO_VOL_UP = 115
    const val SCAN_GPIO_POWER = 116

    fun resolveSlot(keyCode: Int, scanCode: Int, isHardwareDevice: Boolean): HandlebarSlot? {
        if (keyCode == KeyEvent.KEYCODE_POWER ||
            keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            scanCode == SCAN_GPIO_POWER ||
            scanCode == SCAN_GPIO_VOL_UP
        ) {
            return null
        }

        if (isHardwareDevice) {
            when (scanCode) {
                SCAN_GPIO_F1 -> return HandlebarSlot.BTN_1
                SCAN_GPIO_F2 -> return HandlebarSlot.BTN_2
                SCAN_GPIO_F3 -> return HandlebarSlot.BTN_3
            }
        }

        return when (keyCode) {
            KeyEvent.KEYCODE_F1 -> HandlebarSlot.BTN_1
            KeyEvent.KEYCODE_F2 -> HandlebarSlot.BTN_2
            KeyEvent.KEYCODE_F3 -> HandlebarSlot.BTN_3
            KeyEvent.KEYCODE_CAMERA -> HandlebarSlot.CAM_BTN
            KeyEvent.KEYCODE_FOCUS -> HandlebarSlot.FOCUS_BTN
            else -> null
        }
    }

    fun resolveAction(slot: HandlebarSlot, longPress: Boolean): HandlebarAction {
        return when (slot) {
            HandlebarSlot.BTN_1 -> if (longPress) HandlebarAction.MEDIA_NEXT else HandlebarAction.VOLUME_UP
            HandlebarSlot.BTN_2 -> if (longPress) HandlebarAction.MEDIA_PREV else HandlebarAction.VOLUME_DOWN
            HandlebarSlot.BTN_3 -> if (longPress) HandlebarAction.MEDIA_PLAY_PAUSE else HandlebarAction.LOCK_VIDEO
            HandlebarSlot.CAM_BTN -> if (longPress) HandlebarAction.TOGGLE_CAM_PREVIEW else HandlebarAction.LOCK_VIDEO
            HandlebarSlot.FOCUS_BTN -> if (longPress) HandlebarAction.DROP_WAYPOINT else HandlebarAction.MAP_RECENTER
        }
    }
}
