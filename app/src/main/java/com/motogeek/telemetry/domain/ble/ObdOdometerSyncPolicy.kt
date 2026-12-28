package com.motogeek.telemetry.domain.ble

/**
 * Pure-Kotlin monotonic policy for synchronizing OBD-II PID 0xA6 total odometer
 * readings to the active motorcycle profile without regression or log spam.
 */
object ObdOdometerSyncPolicy {
    const val MAX_VALID_ODOMETER_KM = 1_000_000.0
    const val MIN_INITIAL_ADVANCE_KM = 0.5
    const val MIN_REPEAT_ADVANCE_KM = 1.0
    const val MIN_REPEAT_INTERVAL_MS = 60_000L

    fun isValidOdometerKm(km: Double?): Boolean =
        km != null && km.isFinite() && km > 0.0 && km <= MAX_VALID_ODOMETER_KM

    fun shouldSyncToBike(
        obdOdometerKm: Double?,
        currentBikeOdometerKm: Double,
        lastSyncedBikeId: String?,
        bikeId: String,
        lastSyncedOdoKm: Double?,
        lastSyncedAtMs: Long,
        nowMs: Long
    ): Boolean {
        if (!isValidOdometerKm(obdOdometerKm) || obdOdometerKm == null) return false
        if (!currentBikeOdometerKm.isFinite()) return false
        if (obdOdometerKm <= currentBikeOdometerKm + MIN_INITIAL_ADVANCE_KM) return false
        return if (lastSyncedBikeId == bikeId && lastSyncedOdoKm != null) {
            (obdOdometerKm - lastSyncedOdoKm) >= MIN_REPEAT_ADVANCE_KM &&
                (nowMs - lastSyncedAtMs) >= MIN_REPEAT_INTERVAL_MS
        } else {
            true
        }
    }

    fun shouldLogActivity(
        previousBikeOdometerKm: Double,
        newOdometerKm: Double,
        lastLoggedBikeId: String?,
        bikeId: String
    ): Boolean = lastLoggedBikeId != bikeId || (newOdometerKm - previousBikeOdometerKm) >= 50.0
}
