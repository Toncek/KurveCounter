package com.motogeek.telemetry.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneLinkControllerTest {

    @Test
    fun resolveVisualStateHandlesAllCombinations() {
        assertEquals(
            TileVisualState.UNAVAILABLE,
            PhoneLinkController.resolveVisualState(
                isInstalled = false,
                connectState = 0,
                manuallyArmed = false
            )
        )
        assertEquals(
            TileVisualState.UNAVAILABLE,
            PhoneLinkController.resolveVisualState(
                isInstalled = false,
                connectState = 1,
                manuallyArmed = true
            )
        )
        assertEquals(
            TileVisualState.ACTIVE,
            PhoneLinkController.resolveVisualState(
                isInstalled = true,
                connectState = 1,
                manuallyArmed = false
            )
        )
        assertEquals(
            TileVisualState.ACTIVE,
            PhoneLinkController.resolveVisualState(
                isInstalled = true,
                connectState = 0,
                manuallyArmed = true
            )
        )
        assertEquals(
            TileVisualState.INACTIVE,
            PhoneLinkController.resolveVisualState(
                isInstalled = true,
                connectState = 0,
                manuallyArmed = false
            )
        )
    }

    @Test
    fun nextStopNonceIncrementsAndWrapsSafely() {
        assertEquals(1, PhoneLinkController.nextStopNonce(0))
        assertEquals(2, PhoneLinkController.nextStopNonce(1))
        assertEquals(43, PhoneLinkController.nextStopNonce(42))
        assertEquals(9999, PhoneLinkController.nextStopNonce(9998))
        assertEquals(1, PhoneLinkController.nextStopNonce(9999))
        assertEquals(1, PhoneLinkController.nextStopNonce(10000))
        assertEquals(1, PhoneLinkController.nextStopNonce(-5))
    }
}
