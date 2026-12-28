package com.motogeek.telemetry.domain.dsp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RideQualityFilterTest {

    @Test
    fun isZeroAvgSpeedRideRejectsTenKmhOrLessAndNonFiniteSpeeds() {
        assertTrue(RideQualityFilter.isZeroAvgSpeedRide(0.0))
        assertTrue(RideQualityFilter.isZeroAvgSpeedRide(5.0))
        assertTrue(RideQualityFilter.isZeroAvgSpeedRide(10.0))
        assertTrue(RideQualityFilter.isZeroAvgSpeedRide(Double.NaN))
        assertTrue(RideQualityFilter.isZeroAvgSpeedRide(Double.POSITIVE_INFINITY))

        assertFalse(RideQualityFilter.isZeroAvgSpeedRide(10.1))
        assertFalse(RideQualityFilter.isZeroAvgSpeedRide(42.5))
    }

    @Test
    fun isTooShortRideRejectsOneMinuteOrLess() {
        assertTrue(RideQualityFilter.isTooShortRide(-1L))
        assertTrue(RideQualityFilter.isTooShortRide(0L))
        assertTrue(RideQualityFilter.isTooShortRide(30_000L))
        assertTrue(RideQualityFilter.isTooShortRide(60_000L))

        assertFalse(RideQualityFilter.isTooShortRide(61_000L))
    }

    @Test
    fun shouldDiscardCompletedRideRequiresValidSpeedDurationAndPositiveDistance() {
        assertTrue(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = 0.0, distanceKm = 0.0, durationMs = 120_000L))
        assertTrue(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = 5.0, distanceKm = 0.5, durationMs = 120_000L))
        assertTrue(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = 10.0, distanceKm = 0.5, durationMs = 120_000L))
        assertTrue(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = 15.0, distanceKm = 0.0, durationMs = 120_000L))
        assertTrue(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = Double.NaN, distanceKm = 5.0, durationMs = 120_000L))
        assertTrue(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = Double.POSITIVE_INFINITY, distanceKm = 5.0, durationMs = 120_000L))
        assertTrue(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = 20.0, distanceKm = Double.NaN, durationMs = 120_000L))
        assertTrue(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = 10.1, distanceKm = 0.5, durationMs = 60_000L))

        assertFalse(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = 10.1, distanceKm = 0.5, durationMs = 61_000L))
        assertFalse(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = 28.5, distanceKm = 12.4))
    }
}
