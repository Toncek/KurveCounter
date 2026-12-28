package com.motogeek.telemetry.domain.dsp

/**
 * Filters out stationary/short/low-average-speed rides so they are neither saved nor kept across devices.
 */
object RideQualityFilter {
    const val MIN_VALID_AVG_SPEED_KMH = 10.0
    const val MIN_VALID_DURATION_MS = 60_000L

    fun isZeroAvgSpeedRide(avgSpeedKmh: Double): Boolean =
        !avgSpeedKmh.isFinite() || avgSpeedKmh <= MIN_VALID_AVG_SPEED_KMH

    fun isTooShortRide(durationMs: Long): Boolean =
        durationMs <= MIN_VALID_DURATION_MS

    fun shouldDiscardCompletedRide(
        avgSpeedKmh: Double,
        distanceKm: Double,
        durationMs: Long = Long.MAX_VALUE
    ): Boolean =
        isZeroAvgSpeedRide(avgSpeedKmh) ||
            isTooShortRide(durationMs) ||
            !distanceKm.isFinite() ||
            distanceKm <= 0.0
}
