package com.motogeek.telemetry.domain.dsp

/**
 * Filters out stationary/zero-average-speed rides so they are neither saved nor kept across devices.
 */
object RideQualityFilter {
    const val MIN_VALID_AVG_SPEED_KMH = 5.0

    fun isZeroAvgSpeedRide(avgSpeedKmh: Double): Boolean =
        !avgSpeedKmh.isFinite() || avgSpeedKmh < MIN_VALID_AVG_SPEED_KMH

    fun shouldDiscardCompletedRide(avgSpeedKmh: Double, distanceKm: Double): Boolean =
        isZeroAvgSpeedRide(avgSpeedKmh) || !distanceKm.isFinite() || distanceKm <= 0.0
}
