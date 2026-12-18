package com.motogeek.telemetry.domain.dsp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RideQualityFilterTest {

    @Test
    fun isZeroAvgSpeedRideRejectsSubOneKmhAndNonFiniteSpeeds() {
        assertTrue(RideQualityFilter.isZeroAvgSpeedRide(0.0))
        assertTrue(RideQualityFilter.isZeroAvgSpeedRide(0.99))
        assertTrue(RideQualityFilter.isZeroAvgSpeedRide(Double.NaN))
        assertTrue(RideQualityFilter.isZeroAvgSpeedRide(Double.POSITIVE_INFINITY))

        assertFalse(RideQualityFilter.isZeroAvgSpeedRide(1.0))
        assertFalse(RideQualityFilter.isZeroAvgSpeedRide(42.5))
    }

    @Test
    fun shouldDiscardCompletedRideRequiresValidSpeedAndPositiveDistance() {
        assertTrue(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = 0.0, distanceKm = 0.0))
        assertTrue(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = 0.4, distanceKm = 0.1))
        assertTrue(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = 15.0, distanceKm = 0.0))
        assertTrue(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = Double.NaN, distanceKm = 5.0))
        assertTrue(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = 20.0, distanceKm = Double.NaN))

        assertFalse(RideQualityFilter.shouldDiscardCompletedRide(avgSpeedKmh = 28.5, distanceKm = 12.4))
    }
}
