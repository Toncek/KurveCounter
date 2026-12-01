package com.motogeek.telemetry.service

import com.motogeek.telemetry.data.local.VehicleProfileType

data class LiveTelemetryState(
    val isRiding: Boolean = false,
    val isMonitoringStandby: Boolean = false,
    val isPaused: Boolean = false,
    val vehicleProfileType: String = VehicleProfileType.MOTO_ROAD.code,
    val leanAngleDeg: Double = 0.0,
    val manualLeanOffsetDeg: Double = 0.0,
    val peakLeanLeftDeg: Double = 0.0,
    val peakLeanRightDeg: Double = 0.0,
    val currentSpeedKmh: Double = 0.0,
    val averageSpeedKmh: Double = 0.0,
    val longitudinalG: Double = 0.0,
    val lateralG: Double = 0.0,
    val leftCorners: Int = 0,
    val rightCorners: Int = 0,
    val calibrationStatus: String = "CALIBRATING POCKET MODE",
    val distanceKm: Double = 0.0,
    val durationSeconds: Long = 0L,
    val autoStartAbove5Kmh: Boolean = true,
    val startOnBoot: Boolean = false,
    val currentRollRateDegPerSec: Double = 0.0,
    val peakRollRateDegPerSec: Double = 0.0,
    val lastCornerScore: Double = 0.0,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitudeMeters: Double = 0.0,
    val bearingDeg: Double = 0.0,
    val pitchDeg: Double = 0.0,
    val crashDetectedEpochMs: Long? = null,
    val crashCountdownSec: Int? = null
)
