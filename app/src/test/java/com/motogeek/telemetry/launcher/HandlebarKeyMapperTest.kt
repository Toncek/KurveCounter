package com.motogeek.telemetry.launcher

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HandlebarKeyMapperTest {

    @Test
    fun gpioConstantsMatchObservedHardwareScanCodes() {
        assertEquals(59, HandlebarKeyMapper.SCAN_GPIO_F1)
        assertEquals(60, HandlebarKeyMapper.SCAN_GPIO_F2)
        assertEquals(61, HandlebarKeyMapper.SCAN_GPIO_F3)
        assertEquals(115, HandlebarKeyMapper.SCAN_GPIO_VOL_UP)
        assertEquals(116, HandlebarKeyMapper.SCAN_GPIO_POWER)
    }

    @Test
    fun resolveSlotPassesThroughPowerAndVolumeKeysAndScanCodes() {
        for (isHw in listOf(true, false)) {
            assertNull(HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_POWER, 0, isHw))
            assertNull(HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_VOLUME_UP, 0, isHw))
            assertNull(HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_VOLUME_DOWN, 0, isHw))
            assertNull(HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_POWER, HandlebarKeyMapper.SCAN_GPIO_F1, isHw))

            assertNull(HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_UNKNOWN, HandlebarKeyMapper.SCAN_GPIO_POWER, isHw))
            assertNull(HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_UNKNOWN, HandlebarKeyMapper.SCAN_GPIO_VOL_UP, isHw))
            assertNull(HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_F1, HandlebarKeyMapper.SCAN_GPIO_POWER, isHw))
            assertNull(HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_F2, HandlebarKeyMapper.SCAN_GPIO_VOL_UP, isHw))
        }
    }

    @Test
    fun resolveSlotMatchesHardwareGpioScanCodesBeforeKeyCodeFallback() {
        assertEquals(
            HandlebarSlot.BTN_1,
            HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_UNKNOWN, HandlebarKeyMapper.SCAN_GPIO_F1, isHardwareDevice = true)
        )
        assertEquals(
            HandlebarSlot.BTN_2,
            HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_UNKNOWN, HandlebarKeyMapper.SCAN_GPIO_F2, isHardwareDevice = true)
        )
        assertEquals(
            HandlebarSlot.BTN_3,
            HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_UNKNOWN, HandlebarKeyMapper.SCAN_GPIO_F3, isHardwareDevice = true)
        )

        // Scan code takes priority over remapped non-passthrough keyCodes on hardware devices
        assertEquals(
            HandlebarSlot.BTN_1,
            HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_CAMERA, HandlebarKeyMapper.SCAN_GPIO_F1, isHardwareDevice = true)
        )
        assertEquals(
            HandlebarSlot.BTN_2,
            HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_FOCUS, HandlebarKeyMapper.SCAN_GPIO_F2, isHardwareDevice = true)
        )
        assertEquals(
            HandlebarSlot.BTN_3,
            HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_F1, HandlebarKeyMapper.SCAN_GPIO_F3, isHardwareDevice = true)
        )
    }

    @Test
    fun resolveSlotIgnoresScanCodesForVirtualDevicesAndFallsBackToKeyCodes() {
        assertNull(
            HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_UNKNOWN, HandlebarKeyMapper.SCAN_GPIO_F1, isHardwareDevice = false)
        )
        assertNull(
            HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_UNKNOWN, HandlebarKeyMapper.SCAN_GPIO_F2, isHardwareDevice = false)
        )
        assertNull(
            HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_UNKNOWN, HandlebarKeyMapper.SCAN_GPIO_F3, isHardwareDevice = false)
        )

        for (isHw in listOf(true, false)) {
            assertEquals(HandlebarSlot.BTN_1, HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_F1, 0, isHw))
            assertEquals(HandlebarSlot.BTN_2, HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_F2, 0, isHw))
            assertEquals(HandlebarSlot.BTN_3, HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_F3, 0, isHw))
            assertEquals(HandlebarSlot.CAM_BTN, HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_CAMERA, 0, isHw))
            assertEquals(HandlebarSlot.FOCUS_BTN, HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_FOCUS, 0, isHw))
            assertNull(HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_HOME, 0, isHw))
            assertNull(HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_BACK, 0, isHw))
            assertNull(HandlebarKeyMapper.resolveSlot(KeyEvent.KEYCODE_DPAD_CENTER, 0, isHw))
        }
    }

    @Test
    fun resolveActionMapsAllSlotsForShortAndLongPress() {
        assertEquals(HandlebarAction.VOLUME_UP, HandlebarKeyMapper.resolveAction(HandlebarSlot.BTN_1, longPress = false))
        assertEquals(HandlebarAction.MEDIA_NEXT, HandlebarKeyMapper.resolveAction(HandlebarSlot.BTN_1, longPress = true))

        assertEquals(HandlebarAction.VOLUME_DOWN, HandlebarKeyMapper.resolveAction(HandlebarSlot.BTN_2, longPress = false))
        assertEquals(HandlebarAction.MEDIA_PREV, HandlebarKeyMapper.resolveAction(HandlebarSlot.BTN_2, longPress = true))

        assertEquals(HandlebarAction.LOCK_VIDEO, HandlebarKeyMapper.resolveAction(HandlebarSlot.BTN_3, longPress = false))
        assertEquals(HandlebarAction.MEDIA_PLAY_PAUSE, HandlebarKeyMapper.resolveAction(HandlebarSlot.BTN_3, longPress = true))

        assertEquals(HandlebarAction.LOCK_VIDEO, HandlebarKeyMapper.resolveAction(HandlebarSlot.CAM_BTN, longPress = false))
        assertEquals(HandlebarAction.TOGGLE_CAM_PREVIEW, HandlebarKeyMapper.resolveAction(HandlebarSlot.CAM_BTN, longPress = true))

        assertEquals(HandlebarAction.MAP_RECENTER, HandlebarKeyMapper.resolveAction(HandlebarSlot.FOCUS_BTN, longPress = false))
        assertEquals(HandlebarAction.DROP_WAYPOINT, HandlebarKeyMapper.resolveAction(HandlebarSlot.FOCUS_BTN, longPress = true))
    }
}
