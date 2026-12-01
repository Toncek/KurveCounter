package com.motogeek.telemetry.service

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.PI
import kotlin.math.sin

class RideSimulatorEngine {
    private val _simState = MutableStateFlow(LiveTelemetryState(isRiding = true))
    val simState: StateFlow<LiveTelemetryState> = _simState.asStateFlow()

    private var isRunning = false

    suspend fun startSimulation() {
        isRunning = true
        _simState.value = LiveTelemetryState(isRiding = true)
        var t = 0.0
        var accumulatedDistance = 0.0

        while (isRunning) {
            // Synthetic mountain-pass logic (10Hz for simplicity, but representing high freq)
            val dt = 0.1
            t += dt

            // Simulated track sections using sine waves
            val trackPhase = (t % 60) / 60.0 * 2 * PI // 60-second lap

            // Lean angle: Deep left and right corners up to 49 degrees
            val leanTarget = sin(trackPhase * 3) * 50.0
            // Add some noise
            val leanAngle = leanTarget + (Math.random() - 0.5) * 2.0

            // Speed: Speeds up on straights, slows in corners
            val speedTarget = 100.0 + cos(trackPhase * 3) * 50.0
            val speed = speedTarget.coerceAtLeast(30.0)

            // G-Forces
            // Lateral G is roughly proportional to lean angle
            val lateralG = (leanAngle / 45.0) * 1.0 + (Math.random() - 0.5) * 0.1

            // Longitudinal G: braking entering corners (lean increasing), accelerating exiting
            // Roughly derivative of speed
            val speedDerivative = -sin(trackPhase * 3) * 50.0 * 3
            val longitudinalG = (speedDerivative / 50.0).coerceIn(-1.2, 0.8)

            // Roll rate (deg/s): derivative of leanTarget wrt time
            val rollRateDegPerSec = cos(trackPhase * 3) * 50.0 * 3.0 * (2.0 * PI / 60.0)

            accumulatedDistance += (speed / 3.6) * dt / 1000.0 // km
            val avgSpeedKmh = if (t > 0.0) {
                (accumulatedDistance / (t / 3600.0)).takeIf { it.isFinite() } ?: 0.0
            } else 0.0
            // Simulate winding coordinates around central Slovakia mountain pass (48.85, 19.12)
            val simLat = 48.8500 + (t * 0.00022) + sin(trackPhase * 2) * 0.0025
            val simLon = 19.1200 + (t * 0.00018) + cos(trackPhase * 3) * 0.0030
            val simAlt = 650.0 + sin(trackPhase) * 180.0
            val simBearing = (((Math.toDegrees(kotlin.math.atan2(cos(trackPhase * 3), sin(trackPhase * 2))) % 360.0) + 360.0) % 360.0)
            val simPitch = (cos(trackPhase) * 8.0)

            _simState.update { current ->
                val newMaxLeft = if (leanAngle < 0) maxOf(current.peakLeanLeftDeg, kotlin.math.abs(leanAngle)) else current.peakLeanLeftDeg
                val newMaxRight = if (leanAngle > 0) maxOf(current.peakLeanRightDeg, leanAngle) else current.peakLeanRightDeg
                val newPeakRollRate = maxOf(current.peakRollRateDegPerSec, kotlin.math.abs(rollRateDegPerSec))

                // Simplified corner counting logic for demo
                val triggeredLeft = leanAngle < -40 && current.leanAngleDeg >= -40
                val triggeredRight = leanAngle > 40 && current.leanAngleDeg <= 40
                val leftCorners = current.leftCorners + if (triggeredLeft) 1 else 0
                val rightCorners = current.rightCorners + if (triggeredRight) 1 else 0
                val cornerScore = if (triggeredLeft || triggeredRight) {
                    kotlin.math.min(100.0, kotlin.math.max(0.0, (kotlin.math.abs(leanAngle) / 50.0) * 100.0))
                } else {
                    current.lastCornerScore
                }

                current.copy(
                    leanAngleDeg = leanAngle,
                    currentSpeedKmh = speed,
                    averageSpeedKmh = avgSpeedKmh,
                    longitudinalG = longitudinalG,
                    lateralG = lateralG,
                    distanceKm = accumulatedDistance,
                    durationSeconds = t.toLong(),
                    peakLeanLeftDeg = newMaxLeft,
                    peakLeanRightDeg = newMaxRight,
                    leftCorners = leftCorners,
                    rightCorners = rightCorners,
                    currentRollRateDegPerSec = rollRateDegPerSec,
                    peakRollRateDegPerSec = newPeakRollRate,
                    lastCornerScore = cornerScore,
                    calibrationStatus = "SIMULATOR",
                    isRiding = true,
                    latitude = simLat,
                    longitude = simLon,
                    altitudeMeters = simAlt,
                    bearingDeg = simBearing,
                    pitchDeg = simPitch
                )
            }

            delay(100) // 10Hz update rate
        }
    }

    fun stopSimulation() {
        isRunning = false
        _simState.update { it.copy(isRiding = false) }
    }

    // Quick helper for cosine since it's not imported above
    private fun cos(x: Double) = kotlin.math.cos(x)
}
