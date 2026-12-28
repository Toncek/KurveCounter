package com.motogeek.telemetry.domain.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdOdometerSyncPolicyTest {

    @Test
    fun testIsValidOdometerKm() {
        assertTrue(ObdOdometerSyncPolicy.isValidOdometerKm(0.1))
        assertTrue(ObdOdometerSyncPolicy.isValidOdometerKm(24_500.5))
        assertTrue(ObdOdometerSyncPolicy.isValidOdometerKm(1_000_000.0))

        assertFalse(ObdOdometerSyncPolicy.isValidOdometerKm(null))
        assertFalse(ObdOdometerSyncPolicy.isValidOdometerKm(0.0))
        assertFalse(ObdOdometerSyncPolicy.isValidOdometerKm(-10.0))
        assertFalse(ObdOdometerSyncPolicy.isValidOdometerKm(1_000_000.1))
        assertFalse(ObdOdometerSyncPolicy.isValidOdometerKm(Double.NaN))
        assertFalse(ObdOdometerSyncPolicy.isValidOdometerKm(Double.POSITIVE_INFINITY))
        assertFalse(ObdOdometerSyncPolicy.isValidOdometerKm(Double.NEGATIVE_INFINITY))
    }

    @Test
    fun testShouldSyncValidAdvanceAndMonotonicRejection() {
        // First sync with > 0.5 km advance
        assertTrue(
            ObdOdometerSyncPolicy.shouldSyncToBike(
                obdOdometerKm = 12_000.6,
                currentBikeOdometerKm = 12_000.0,
                lastSyncedBikeId = null,
                bikeId = "bike-1",
                lastSyncedOdoKm = null,
                lastSyncedAtMs = 0L,
                nowMs = 1_000L
            )
        )

        // Monotonic rejection: lower, equal, or within <= 0.5 km threshold
        assertFalse(
            ObdOdometerSyncPolicy.shouldSyncToBike(
                obdOdometerKm = 11_950.0,
                currentBikeOdometerKm = 12_000.0,
                lastSyncedBikeId = null,
                bikeId = "bike-1",
                lastSyncedOdoKm = null,
                lastSyncedAtMs = 0L,
                nowMs = 1_000L
            )
        )
        assertFalse(
            ObdOdometerSyncPolicy.shouldSyncToBike(
                obdOdometerKm = 12_000.0,
                currentBikeOdometerKm = 12_000.0,
                lastSyncedBikeId = null,
                bikeId = "bike-1",
                lastSyncedOdoKm = null,
                lastSyncedAtMs = 0L,
                nowMs = 1_000L
            )
        )
        assertFalse(
            ObdOdometerSyncPolicy.shouldSyncToBike(
                obdOdometerKm = 12_000.5,
                currentBikeOdometerKm = 12_000.0,
                lastSyncedBikeId = null,
                bikeId = "bike-1",
                lastSyncedOdoKm = null,
                lastSyncedAtMs = 0L,
                nowMs = 1_000L
            )
        )

        // Reject invalid readings (NaN, 0, > 1,000,000)
        assertFalse(
            ObdOdometerSyncPolicy.shouldSyncToBike(
                obdOdometerKm = Double.NaN,
                currentBikeOdometerKm = 12_000.0,
                lastSyncedBikeId = null,
                bikeId = "bike-1",
                lastSyncedOdoKm = null,
                lastSyncedAtMs = 0L,
                nowMs = 1_000L
            )
        )
        assertFalse(
            ObdOdometerSyncPolicy.shouldSyncToBike(
                obdOdometerKm = 0.0,
                currentBikeOdometerKm = 0.0,
                lastSyncedBikeId = null,
                bikeId = "bike-1",
                lastSyncedOdoKm = null,
                lastSyncedAtMs = 0L,
                nowMs = 1_000L
            )
        )
        assertFalse(
            ObdOdometerSyncPolicy.shouldSyncToBike(
                obdOdometerKm = 1_000_000.5,
                currentBikeOdometerKm = 12_000.0,
                lastSyncedBikeId = null,
                bikeId = "bike-1",
                lastSyncedOdoKm = null,
                lastSyncedAtMs = 0L,
                nowMs = 1_000L
            )
        )
    }

    @Test
    fun testRepeatThrottlingAndImmediateSyncOnBikeSwitch() {
        val t0 = 100_000L
        // Same bike, >= 1km advance but < 60s elapsed -> throttled
        assertFalse(
            ObdOdometerSyncPolicy.shouldSyncToBike(
                obdOdometerKm = 12_005.0,
                currentBikeOdometerKm = 12_001.0,
                lastSyncedBikeId = "bike-1",
                bikeId = "bike-1",
                lastSyncedOdoKm = 12_001.0,
                lastSyncedAtMs = t0,
                nowMs = t0 + 59_999L
            )
        )

        // Same bike, >= 60s elapsed but < 1km advance -> throttled
        assertFalse(
            ObdOdometerSyncPolicy.shouldSyncToBike(
                obdOdometerKm = 12_001.9,
                currentBikeOdometerKm = 12_001.0,
                lastSyncedBikeId = "bike-1",
                bikeId = "bike-1",
                lastSyncedOdoKm = 12_001.0,
                lastSyncedAtMs = t0,
                nowMs = t0 + 60_000L
            )
        )

        // Same bike, both >= 1km advance and >= 60s elapsed -> allowed
        assertTrue(
            ObdOdometerSyncPolicy.shouldSyncToBike(
                obdOdometerKm = 12_002.0,
                currentBikeOdometerKm = 12_001.0,
                lastSyncedBikeId = "bike-1",
                bikeId = "bike-1",
                lastSyncedOdoKm = 12_001.0,
                lastSyncedAtMs = t0,
                nowMs = t0 + 60_000L
            )
        )

        // Bike switch: immediate sync allowed even within 60s and even if obd < lastSyncedOdoKm of previous bike
        assertTrue(
            ObdOdometerSyncPolicy.shouldSyncToBike(
                obdOdometerKm = 5_001.0,
                currentBikeOdometerKm = 5_000.0,
                lastSyncedBikeId = "bike-1",
                bikeId = "bike-2",
                lastSyncedOdoKm = 12_002.0,
                lastSyncedAtMs = t0,
                nowMs = t0 + 1_000L
            )
        )
    }

    @Test
    fun testActivityLogAntiSpam() {
        // First log or bike switch logs immediately
        assertTrue(ObdOdometerSyncPolicy.shouldLogActivity(10_000.0, 10_005.0, null, "bike-1"))
        assertTrue(ObdOdometerSyncPolicy.shouldLogActivity(5_000.0, 5_002.0, "bike-1", "bike-2"))

        // Same bike with < 50 km jump does not spam activity log
        assertFalse(ObdOdometerSyncPolicy.shouldLogActivity(10_000.0, 10_049.9, "bike-1", "bike-1"))

        // Same bike with >= 50 km jump logs again
        assertTrue(ObdOdometerSyncPolicy.shouldLogActivity(10_000.0, 10_050.0, "bike-1", "bike-1"))
    }
}
