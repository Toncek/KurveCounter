package com.motogeek.telemetry.domain.dsp

import android.location.Location
import com.motogeek.telemetry.data.local.CornerEventEntity
import com.motogeek.telemetry.data.local.VehicleProfileType
import kotlin.math.*

class MotorcycleSensorFusionEngine(
    private val cornerEventCallback: (CornerEventEntity) -> Unit
) {
    private val accelFilter = ThreeAxisButterworthFilter(100.0, 3.5)
    private val gyroFilter = ThreeAxisButterworthFilter(100.0, 3.5)
    val calibrator = PocketModeCalibrator()
    internal val decoupledObserver = DecoupledGyroLessObserver()

    var profileType: VehicleProfileType = VehicleProfileType.MOTO_ROAD
        private set

    var hasHardwareGyroscope: Boolean = true

    var currentLeanAngleDeg = 0.0
        private set
    var currentLongitudinalG = 0.0
        private set
    var currentLateralG = 0.0
        private set
    var currentSpeedKmh = 0.0
        private set
    var currentRollRateDegPerSec = 0.0
        private set
    var peakRollRateDegPerSec = 0.0
        private set
    var lastCornerScore = 0.0
        private set
    var currentGpsYawRateDegSec = 0.0
        private set
    var currentBearingDeg = 0.0
        private set
    var currentPitchDeg = 0.0
        private set
    var isLateralAnomaly = false
        private set

    val isTrailBraking: Boolean
        get() = profileType != VehicleProfileType.CAR &&
            currentLongitudinalG.isFinite() &&
            currentLeanAngleDeg.isFinite() &&
            currentLongitudinalG < TRAIL_BRAKING_MAX_LONG_G &&
            abs(currentLeanAngleDeg) > TRAIL_BRAKING_MIN_LEAN_DEG

    val tireUtilizationPct: Double
        get() = if (profileType == VehicleProfileType.CAR) {
            ((abs(currentLateralG) / 0.85) * 100.0).takeIf { it.isFinite() }?.coerceIn(0.0, 100.0) ?: 0.0
        } else {
            ((abs(currentLeanAngleDeg) / 50.0) * 100.0).takeIf { it.isFinite() }?.coerceIn(0.0, 100.0) ?: 0.0
        }

    private var lastFilteredAx = 0.0
    private var lastFilteredAy = 0.0
    private var lastFilteredAz = 9.80665
    private var prevBikeAz = 9.80665

    private var rawEstimatedLeanDeg = 0.0
    var manualLeanOffsetDeg: Double = 0.0
        private set

    var totalCorners = 0
        private set
    var leftCorners = 0
        private set
    var rightCorners = 0
        private set

    private enum class CornerState { STRAIGHT, CORNER_CANDIDATE, CONFIRMED_CORNER }
    private var cornerState = CornerState.STRAIGHT

    private var lastStopStartTimeMs: Long = 0
    var isAutoPaused = false
        private set
    var lowSpeedStartTimeMs: Long = 0L
        private set
    var isAutoStopTriggered: Boolean = false
        private set
    private var cornerStartTimeMs = 0L
    private var lowLeanSinceMs = 0L
    private var cornerMaxLean = 0.0
    private var cornerEntrySpeed = 0.0
    private var cornerMaxBrakingG = 0.0
    private var cornerMaxLateralG = 0.0
    private var cornerExitAccelG = 0.0
    private var cornerMaxRollRate = 0.0
    private var cornerAccumulatedBearingChangeDeg = 0.0
    private var lastLat = 0.0
    private var lastLon = 0.0
    private var cornerApexLat = 0.0
    private var cornerApexLon = 0.0

    private var lastGpsTimeMs: Long = 0L
    private var lastGpsUpdateMs: Long = 0L
    private var lastGpsLat = 0.0
    private var lastGpsLon = 0.0
    private var lastGpsSpeedMs = 0.0
    private var lastGpsBearingDeg: Double? = null

    private var lastImuTimestampNanos: Long = 0L

    fun setVehicleProfile(profileCode: String?, legacyType: String? = null) {
        val resolved = VehicleProfileType.fromCode(profileCode, legacyType)
        if (resolved != profileType) {
            profileType = resolved
            cornerState = CornerState.STRAIGHT
            cornerAccumulatedBearingChangeDeg = 0.0
            if (resolved == VehicleProfileType.CAR) {
                currentLeanAngleDeg = 0.0
                rawEstimatedLeanDeg = 0.0
                currentRollRateDegPerSec = 0.0
            }
        }
    }

    fun processImu(
        timestampNanos: Long,
        accelX: Double, accelY: Double, accelZ: Double,
        gyroX: Double, gyroY: Double, gyroZ: Double,
        wallClockMs: Long = timestampNanos / 1_000_000L
    ) {
        val safeAx = accelX.takeIf { it.isFinite() } ?: 0.0
        val safeAy = accelY.takeIf { it.isFinite() } ?: 0.0
        val safeAz = accelZ.takeIf { it.isFinite() } ?: 9.80665
        val safeGx = gyroX.takeIf { it.isFinite() } ?: 0.0
        val safeGy = gyroY.takeIf { it.isFinite() } ?: 0.0
        val safeGz = gyroZ.takeIf { it.isFinite() } ?: 0.0

        val dtSec = if (lastImuTimestampNanos > 0) {
            ((timestampNanos - lastImuTimestampNanos) / 1_000_000_000.0).coerceIn(0.001, 0.05)
        } else {
            0.01
        }
        lastImuTimestampNanos = timestampNanos

        val (fAx, fAy, fAz) = accelFilter.process(safeAx, safeAy, safeAz)
        val (fGx, fGy, fGz) = gyroFilter.process(safeGx, safeGy, safeGz)

        lastFilteredAx = fAx
        lastFilteredAy = fAy
        lastFilteredAz = fAz

        val safeWallClockMs = if (wallClockMs > 0L) wallClockMs else (timestampNanos / 1_000_000L)
        if (lastGpsUpdateMs > 0L && safeWallClockMs - lastGpsUpdateMs > GPS_STALE_TIMEOUT_MS) {
            lastGpsSpeedMs = 0.0
            currentSpeedKmh = 0.0
            currentGpsYawRateDegSec = 0.0
        }

        calibrator.processImuSample(timestampNanos, fAx, fAy, fAz)

        if (!calibrator.isCalibrated) {
            return
        }

        val (bikeAx, bikeAy, bikeAz) = calibrator.transform(fAx, fAy, fAz)
        val (bikeGx, _, bikeGz) = calibrator.transform(fGx, fGy, fGz)

        currentPitchDeg = Math.toDegrees(atan2(bikeAx, bikeAz.coerceAtLeast(0.1)))
            .takeIf { it.isFinite() }?.coerceIn(-45.0, 45.0) ?: 0.0

        val yawRateRight = -bikeGz
        val speedMs = lastGpsSpeedMs
        val kinematicLateralG = (speedMs * yawRateRight / 9.80665).takeIf { it.isFinite() } ?: 0.0

        if (calibrator.state == CalibrationState.LOCKED) {
            currentLongitudinalG = (bikeAx / 9.80665).takeIf { it.isFinite() }?.coerceIn(-3.0, 3.0) ?: 0.0
        }

        if (profileType == VehicleProfileType.CAR) {
            // Automobile branch: no motorcycle lean calculation; use lateral G + longitudinal G + GPS yaw rate
            val measuredLatG = if (calibrator.state == CalibrationState.LOCKED) {
                (-bikeAy / 9.80665).takeIf { it.isFinite() } ?: 0.0
            } else {
                kinematicLateralG
            }
            val gpsKinematicLatG = (speedMs * Math.toRadians(currentGpsYawRateDegSec) / 9.80665)
                .takeIf { it.isFinite() } ?: 0.0
            val fusedLatG = if (abs(kinematicLateralG) > 0.05) {
                (0.6 * measuredLatG + 0.4 * kinematicLateralG)
            } else if (abs(gpsKinematicLatG) > 0.05) {
                (0.5 * measuredLatG + 0.5 * gpsKinematicLatG)
            } else {
                measuredLatG
            }
            currentLateralG = fusedLatG.takeIf { it.isFinite() }?.coerceIn(-3.0, 3.0) ?: 0.0
            currentLeanAngleDeg = 0.0
            rawEstimatedLeanDeg = 0.0
            currentRollRateDegPerSec = 0.0
            isLateralAnomaly = false
            updateCarCornerStateMachine(safeWallClockMs)
            return
        }

        val bikeVerticalJerk = abs(bikeAz - prevBikeAz) / dtSec
        prevBikeAz = bikeAz
        val ayBodyG = (bikeAy / 9.80665).takeIf { it.isFinite() } ?: 0.0
        isLateralAnomaly = LeanAngleFilterPolicy.isLateralAnomaly(ayBodyG)

        // Motorcycle Road / Offroad branch (decoupled dual-channel gyro-less observer when no hardware gyro)
        if (!hasHardwareGyroscope) {
            decoupledObserver.onAccelerometerSample(bikeAx, bikeAz, dtSec, skipInternalLpf = true)
            val safeNewLean = decoupledObserver.leanAngleDeg.takeIf { it.isFinite() } ?: 0.0
            val rollRateDeg = ((safeNewLean - rawEstimatedLeanDeg) / dtSec)
                .takeIf { it.isFinite() }?.coerceIn(-180.0, 180.0) ?: 0.0

            currentLateralG = decoupledObserver.lateralG.takeIf { it.isFinite() }?.coerceIn(-3.0, 3.0) ?: 0.0
            rawEstimatedLeanDeg = safeNewLean
            currentLeanAngleDeg = LeanAngleFilterPolicy.clampLiveLeanDeg(
                rawDeg = rawEstimatedLeanDeg - manualLeanOffsetDeg,
                profileCode = profileType.code,
                azFilt = decoupledObserver.currentAzFilt,
                gEff = decoupledObserver.currentGEff,
                verticalJerk = decoupledObserver.currentVerticalJerk
            )
            currentRollRateDegPerSec = rollRateDeg
            peakRollRateDegPerSec = max(peakRollRateDegPerSec, abs(rollRateDeg))

            updateCornerStateMachine(safeWallClockMs, rollRateDeg)
            return
        }

        val rollRateDeg = Math.toDegrees(bikeGx).takeIf { it.isFinite() } ?: 0.0
        currentRollRateDegPerSec = rollRateDeg
        peakRollRateDegPerSec = max(peakRollRateDegPerSec, abs(rollRateDeg))

        currentLateralG = kinematicLateralG.coerceIn(-3.0, 3.0)

        val kinematicLeanRad = atan2(kinematicLateralG, 1.0)
        val kinematicLeanDeg = (Math.toDegrees(kinematicLeanRad) * MOTO_LEAN_COMPENSATION_FACTOR)
            .takeIf { it.isFinite() } ?: 0.0

        val alpha = 1.0 / (1.0 + dtSec)
        val delta = (rollRateDeg * dtSec).takeIf { it.isFinite() } ?: 0.0

        var newLean = alpha * (rawEstimatedLeanDeg + delta) + (1 - alpha) * kinematicLeanDeg
        if (speedMs < 2.0) {
            newLean *= 0.95
        }
        rawEstimatedLeanDeg = newLean.takeIf { it.isFinite() } ?: 0.0
        currentLeanAngleDeg = LeanAngleFilterPolicy.clampLiveLeanDeg(
            rawDeg = rawEstimatedLeanDeg - manualLeanOffsetDeg,
            profileCode = profileType.code,
            azFilt = bikeAz,
            gEff = 9.80665,
            verticalJerk = bikeVerticalJerk
        )

        updateCornerStateMachine(safeWallClockMs, rollRateDeg)
    }

    fun calibrateManualZero() {
        calibrator.calibrateManualZero(lastFilteredAx, lastFilteredAy, lastFilteredAz)
        manualLeanOffsetDeg = rawEstimatedLeanDeg
        currentLeanAngleDeg = 0.0
    }

    fun setManualLeanOffset(offsetDeg: Double) {
        manualLeanOffsetDeg = offsetDeg.takeIf { it.isFinite() } ?: 0.0
    }

    fun processGps(
        timestampMs: Long,
        speedMs: Double,
        hasSpeed: Boolean,
        bearingDeg: Double,
        hasBearing: Boolean,
        latitude: Double,
        longitude: Double,
        bearingAccuracyDeg: Double? = null
    ) {
        val isValidGps = latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
            !(abs(latitude) < 0.0001 && abs(longitude) < 0.0001)

        var finalSpeedMs = speedMs.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

        val dtSec = if (lastGpsTimeMs > 0) (timestampMs - lastGpsTimeMs) / 1000.0 else 0.0

        if (!hasSpeed && dtSec > 0 && isValidGps && (lastGpsLat != 0.0 || lastGpsLon != 0.0)) {
            val dist = haversineDistance(lastGpsLat, lastGpsLon, latitude, longitude)
            finalSpeedMs = (dist / dtSec).takeIf { it.isFinite() } ?: 0.0
        }

        currentSpeedKmh = (finalSpeedMs * 3.6).takeIf { it.isFinite() } ?: 0.0

        if (currentSpeedKmh < 1.5) {
            if (lastStopStartTimeMs == 0L) {
                lastStopStartTimeMs = timestampMs
            } else if (timestampMs - lastStopStartTimeMs > 10000) {
                isAutoPaused = true
            }
        } else if (currentSpeedKmh > 5.0) {
            lastStopStartTimeMs = 0L
            isAutoPaused = false
        }
        checkAutoStopTimeout(timestampMs, currentSpeedKmh)

        var finalYawRateDegSec = 0.0
        if (hasBearing && bearingDeg.isFinite()) {
            currentBearingDeg = ((bearingDeg % 360.0) + 360.0) % 360.0
            val prevBearing = lastGpsBearingDeg
            if (prevBearing != null && dtSec > 0) {
                val rawDiff = (bearingDeg - prevBearing) % 360.0
                val deltaBearing = when {
                    rawDiff > 180.0 -> rawDiff - 360.0
                    rawDiff < -180.0 -> rawDiff + 360.0
                    else -> rawDiff
                }
                if (cornerState != CornerState.STRAIGHT) {
                    cornerAccumulatedBearingChangeDeg = (cornerAccumulatedBearingChangeDeg + deltaBearing)
                        .takeIf { it.isFinite() } ?: cornerAccumulatedBearingChangeDeg
                }
                finalYawRateDegSec = (deltaBearing / dtSec).takeIf { it.isFinite() } ?: 0.0
            }
            lastGpsBearingDeg = bearingDeg
        } else {
            lastGpsBearingDeg = null
        }
        currentGpsYawRateDegSec = finalYawRateDegSec

        var finalLongAccelMs2 = 0.0

        if (dtSec > 0) {
            val speedChange = finalSpeedMs - lastGpsSpeedMs
            finalLongAccelMs2 = (speedChange / dtSec).takeIf { it.isFinite() } ?: 0.0

            if (calibrator.state != CalibrationState.LOCKED) {
                currentLongitudinalG = (finalLongAccelMs2 / 9.80665).takeIf { it.isFinite() } ?: 0.0
            }
        }

        calibrator.processGpsSample(timestampMs, finalSpeedMs, finalLongAccelMs2, finalYawRateDegSec)
        if (!hasHardwareGyroscope) {
            val validBearing = if (hasBearing && bearingDeg.isFinite()) bearingDeg else null
            decoupledObserver.onGnssSample(
                speedMs = finalSpeedMs,
                bearingDeg = validBearing,
                bearingAccuracyDeg = bearingAccuracyDeg,
                elapsedRealtimeNanos = timestampMs * 1_000_000L
            )
        }

        lastGpsSpeedMs = finalSpeedMs
        lastGpsTimeMs = timestampMs
        lastGpsUpdateMs = timestampMs
        if (isValidGps) {
            lastGpsLat = latitude
            lastGpsLon = longitude
            lastLat = latitude
            lastLon = longitude
        }
    }

    fun processLocation(location: Location) {
        processGps(
            timestampMs = location.time,
            speedMs = location.speed.toDouble(),
            hasSpeed = location.hasSpeed(),
            bearingDeg = location.bearing.toDouble(),
            hasBearing = location.hasBearing(),
            latitude = location.latitude,
            longitude = location.longitude,
            bearingAccuracyDeg = location.takeIf { it.hasBearingAccuracy() }?.bearingAccuracyDegrees?.toDouble()
        )
    }

    private fun haversineDistance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val deltaPhi = Math.toRadians(lat2 - lat1)
        val deltaLambda = Math.toRadians(lon2 - lon1)

        val a = sin(deltaPhi / 2) * sin(deltaPhi / 2) +
            cos(phi1) * cos(phi2) *
            sin(deltaLambda / 2) * sin(deltaLambda / 2)
        val c = 2 * atan2(sqrt(a.coerceIn(0.0, 1.0)), sqrt((1.0 - a).coerceIn(0.0, 1.0)))
        return (r * c).takeIf { it.isFinite() } ?: 0.0
    }

    private fun updateCornerStateMachine(timestampMs: Long, rollRateDeg: Double) {
        val absLean = abs(currentLeanAngleDeg)

        when (cornerState) {
            CornerState.STRAIGHT -> {
                lowLeanSinceMs = 0L
                if (absLean >= 10.0) {
                    cornerState = CornerState.CORNER_CANDIDATE
                    cornerStartTimeMs = timestampMs
                    cornerMaxLean = currentLeanAngleDeg
                    cornerEntrySpeed = currentSpeedKmh
                    cornerMaxBrakingG = min(currentLongitudinalG, 0.0)
                    cornerMaxLateralG = currentLateralG
                    cornerExitAccelG = max(currentLongitudinalG, 0.0)
                    cornerMaxRollRate = abs(rollRateDeg)
                    cornerAccumulatedBearingChangeDeg = 0.0
                    cornerApexLat = lastLat
                    cornerApexLon = lastLon
                }
            }
            CornerState.CORNER_CANDIDATE -> {
                updateCornerStats(rollRateDeg)
                val minHoldMs = if (!hasHardwareGyroscope) GYROLESS_CORNER_MIN_HOLD_MS else CORNER_MIN_HOLD_MS
                if (absLean < 6.0) {
                    if (lowLeanSinceMs == 0L) lowLeanSinceMs = timestampMs
                    if (timestampMs - lowLeanSinceMs >= CORNER_DIP_GRACE_MS) {
                        cornerState = CornerState.STRAIGHT
                        cornerAccumulatedBearingChangeDeg = 0.0
                        lowLeanSinceMs = 0L
                    }
                } else {
                    lowLeanSinceMs = 0L
                    if (timestampMs - cornerStartTimeMs >= minHoldMs) {
                        val hasConsistentAzimuthChange = profileType != VehicleProfileType.MOTO_OFFROAD ||
                            abs(cornerAccumulatedBearingChangeDeg) >= OFFROAD_MIN_BEARING_CHANGE_DEG ||
                            abs(currentGpsYawRateDegSec) >= OFFROAD_MIN_YAW_RATE_DEG_SEC
                        if (hasConsistentAzimuthChange) {
                            cornerState = CornerState.CONFIRMED_CORNER
                        }
                    }
                }
            }
            CornerState.CONFIRMED_CORNER -> {
                updateCornerStats(rollRateDeg)
                if (absLean < 6.0) {
                    if (lowLeanSinceMs == 0L) lowLeanSinceMs = timestampMs
                    if (timestampMs - lowLeanSinceMs >= CORNER_EXIT_GRACE_MS) {
                        val direction = if (cornerMaxLean > 0) "RIGHT" else "LEFT"
                        totalCorners++
                        if (direction == "LEFT") leftCorners++ else rightCorners++

                        val cornerScore = min(100.0, max(0.0, (abs(cornerMaxLean) / 50.0) * 100.0))
                            .takeIf { it.isFinite() } ?: 0.0
                        lastCornerScore = cornerScore
                        val apexLat = if (cornerApexLat != 0.0 || cornerApexLon != 0.0) cornerApexLat else lastLat
                        val apexLon = if (cornerApexLat != 0.0 || cornerApexLon != 0.0) cornerApexLon else lastLon

                        val event = CornerEventEntity(
                            rideId = 0L,
                            sequenceNumber = totalCorners,
                            timestampMs = cornerStartTimeMs,
                            direction = direction,
                            entrySpeedKmh = cornerEntrySpeed.takeIf { it.isFinite() } ?: 0.0,
                            apexLeanDeg = abs(cornerMaxLean).takeIf { it.isFinite() } ?: 0.0,
                            peakLateralG = abs(cornerMaxLateralG).takeIf { it.isFinite() } ?: 0.0,
                            peakBrakingG = cornerMaxBrakingG.takeIf { it.isFinite() } ?: 0.0,
                            exitAccelG = cornerExitAccelG.takeIf { it.isFinite() } ?: 0.0,
                            maxRollRateDegPerSec = cornerMaxRollRate.takeIf { it.isFinite() } ?: 0.0,
                            cornerScore = cornerScore,
                            latitude = apexLat,
                            longitude = apexLon
                        )
                        cornerEventCallback(event)

                        cornerState = CornerState.STRAIGHT
                        cornerAccumulatedBearingChangeDeg = 0.0
                        lowLeanSinceMs = 0L
                    }
                } else {
                    lowLeanSinceMs = 0L
                }
            }
        }
    }

    private fun updateCarCornerStateMachine(timestampMs: Long) {
        val absLatG = abs(currentLateralG)
        when (cornerState) {
            CornerState.STRAIGHT -> {
                if (absLatG >= CAR_CORNER_ENTRY_LATERAL_G) {
                    cornerState = CornerState.CORNER_CANDIDATE
                    cornerStartTimeMs = timestampMs
                    cornerMaxLean = 0.0
                    cornerEntrySpeed = currentSpeedKmh
                    cornerMaxBrakingG = min(currentLongitudinalG, 0.0)
                    cornerMaxLateralG = currentLateralG
                    cornerExitAccelG = max(currentLongitudinalG, 0.0)
                    cornerMaxRollRate = abs(currentGpsYawRateDegSec)
                    cornerAccumulatedBearingChangeDeg = 0.0
                    cornerApexLat = lastLat
                    cornerApexLon = lastLon
                }
            }
            CornerState.CORNER_CANDIDATE -> {
                updateCarCornerStats()
                if (absLatG < CAR_CORNER_EXIT_LATERAL_G) {
                    cornerState = CornerState.STRAIGHT
                    cornerAccumulatedBearingChangeDeg = 0.0
                } else if (timestampMs - cornerStartTimeMs >= 1000L) {
                    val hasGpsTurnConfirmation = abs(cornerAccumulatedBearingChangeDeg) >= CAR_MIN_BEARING_CHANGE_DEG ||
                        abs(currentGpsYawRateDegSec) >= CAR_MIN_YAW_RATE_DEG_SEC
                    if (hasGpsTurnConfirmation) {
                        cornerState = CornerState.CONFIRMED_CORNER
                    }
                }
            }
            CornerState.CONFIRMED_CORNER -> {
                updateCarCornerStats()
                if (absLatG < CAR_CORNER_EXIT_LATERAL_G) {
                    val turnSign = when {
                        abs(cornerAccumulatedBearingChangeDeg) >= 2.0 -> cornerAccumulatedBearingChangeDeg
                        else -> cornerMaxLateralG
                    }
                    val direction = if (turnSign >= 0.0) "RIGHT" else "LEFT"
                    totalCorners++
                    if (direction == "LEFT") leftCorners++ else rightCorners++

                    val cornerScore = ((abs(cornerMaxLateralG) / 0.85) * 100.0)
                        .takeIf { it.isFinite() }?.coerceIn(0.0, 100.0) ?: 0.0
                    lastCornerScore = cornerScore
                    val apexLat = if (cornerApexLat != 0.0 || cornerApexLon != 0.0) cornerApexLat else lastLat
                    val apexLon = if (cornerApexLat != 0.0 || cornerApexLon != 0.0) cornerApexLon else lastLon

                    val event = CornerEventEntity(
                        rideId = 0L,
                        sequenceNumber = totalCorners,
                        timestampMs = cornerStartTimeMs,
                        direction = direction,
                        entrySpeedKmh = cornerEntrySpeed.takeIf { it.isFinite() } ?: 0.0,
                        apexLeanDeg = 0.0,
                        peakLateralG = abs(cornerMaxLateralG).takeIf { it.isFinite() } ?: 0.0,
                        peakBrakingG = cornerMaxBrakingG.takeIf { it.isFinite() } ?: 0.0,
                        exitAccelG = cornerExitAccelG.takeIf { it.isFinite() } ?: 0.0,
                        maxRollRateDegPerSec = cornerMaxRollRate.takeIf { it.isFinite() } ?: 0.0,
                        cornerScore = cornerScore,
                        latitude = apexLat,
                        longitude = apexLon
                    )
                    cornerEventCallback(event)

                    cornerState = CornerState.STRAIGHT
                    cornerAccumulatedBearingChangeDeg = 0.0
                }
            }
        }
    }

    private fun updateCarCornerStats() {
        if (abs(currentLateralG) > abs(cornerMaxLateralG)) {
            cornerMaxLateralG = currentLateralG
            if (lastLat != 0.0 || lastLon != 0.0) {
                cornerApexLat = lastLat
                cornerApexLon = lastLon
            }
        }
        cornerMaxBrakingG = min(cornerMaxBrakingG, currentLongitudinalG)
        cornerExitAccelG = max(cornerExitAccelG, currentLongitudinalG)
        cornerMaxRollRate = max(cornerMaxRollRate, abs(currentGpsYawRateDegSec))
    }

    private fun updateCornerStats(rollRateDeg: Double) {
        if (abs(currentLeanAngleDeg) > abs(cornerMaxLean)) {
            cornerMaxLean = currentLeanAngleDeg
            if (lastLat != 0.0 || lastLon != 0.0) {
                cornerApexLat = lastLat
                cornerApexLon = lastLon
            }
        }
        cornerMaxBrakingG = min(cornerMaxBrakingG, currentLongitudinalG)
        cornerMaxLateralG = if (abs(currentLateralG) > abs(cornerMaxLateralG)) currentLateralG else cornerMaxLateralG
        cornerExitAccelG = max(cornerExitAccelG, currentLongitudinalG)
        cornerMaxRollRate = max(cornerMaxRollRate, abs(rollRateDeg))
    }

    fun classifyRidingStyle(avgG: Double, maxLean: Double): String {
        val safeG = avgG.takeIf { it.isFinite() } ?: 0.0
        val safeLean = maxLean.takeIf { it.isFinite() } ?: 0.0
        if (profileType == VehicleProfileType.CAR) {
            return when {
                safeG > 0.55 -> "RACER"
                safeG < 0.25 -> "TOURER"
                else -> "TECHNICIAN"
            }
        }
        return when {
            safeLean > 45.0 && safeG > 0.8 -> "RACER"
            safeLean < 35.0 && safeG < 0.4 -> "TOURER"
            else -> "TECHNICIAN"
        }
    }

    fun evaluateAutoStart(
        isRiding: Boolean,
        autoStartEnabled: Boolean,
        speedKmh: Double = currentSpeedKmh
    ): Boolean = !isRiding && autoStartEnabled && speedKmh.isFinite() && speedKmh > AUTO_START_SPEED_KMH

    fun checkAutoStopTimeout(
        nowMs: Long,
        speedKmh: Double = currentSpeedKmh,
        timeoutMs: Long = AUTO_STOP_DURATION_MS
    ): Boolean {
        if (!speedKmh.isFinite() || speedKmh > AUTO_STOP_MAX_SPEED_KMH) {
            lowSpeedStartTimeMs = 0L
            isAutoStopTriggered = false
            return false
        }
        if (lowSpeedStartTimeMs <= 0L) {
            lowSpeedStartTimeMs = nowMs
        }
        if (nowMs - lowSpeedStartTimeMs >= timeoutMs) {
            isAutoStopTriggered = true
            return true
        }
        return false
    }

    fun seedCornerCounts(total: Int, left: Int, right: Int) {
        totalCorners = total.coerceAtLeast(0)
        leftCorners = left.coerceAtLeast(0)
        rightCorners = right.coerceAtLeast(0)
    }

    fun reset(preserveCalibration: Boolean = false) {
        val keepCalibrated = preserveCalibration && calibrator.isCalibrated
        val savedManualOffset = if (preserveCalibration) manualLeanOffsetDeg else 0.0
        accelFilter.reset()
        gyroFilter.reset()
        if (!keepCalibrated) {
            calibrator.reset()
        }
        decoupledObserver.reset()

        currentLeanAngleDeg = 0.0
        currentLongitudinalG = 0.0
        currentLateralG = 0.0
        currentSpeedKmh = 0.0
        currentRollRateDegPerSec = 0.0
        peakRollRateDegPerSec = 0.0
        lastCornerScore = 0.0
        currentGpsYawRateDegSec = 0.0
        currentBearingDeg = 0.0
        currentPitchDeg = 0.0
        isLateralAnomaly = false
        lastFilteredAx = 0.0
        lastFilteredAy = 0.0
        lastFilteredAz = 9.80665
        prevBikeAz = 9.80665
        rawEstimatedLeanDeg = 0.0
        manualLeanOffsetDeg = savedManualOffset

        totalCorners = 0
        leftCorners = 0
        rightCorners = 0

        cornerState = CornerState.STRAIGHT
        lowLeanSinceMs = 0L
        cornerAccumulatedBearingChangeDeg = 0.0
        isAutoPaused = false
        lastStopStartTimeMs = 0L
        lowSpeedStartTimeMs = 0L
        isAutoStopTriggered = false
        cornerApexLat = 0.0
        cornerApexLon = 0.0

        lastGpsTimeMs = 0L
        lastGpsUpdateMs = 0L
        lastGpsSpeedMs = 0.0
        lastGpsBearingDeg = null
        lastImuTimestampNanos = 0L
    }

    companion object {
        const val GPS_STALE_TIMEOUT_MS = 10_000L
        const val AUTO_START_SPEED_KMH = 20.0
        const val AUTO_STOP_MAX_SPEED_KMH = 5.0
        const val AUTO_STOP_DURATION_MS = 5 * 60 * 1000L
        const val MOTO_LEAN_COMPENSATION_FACTOR = 1.15
        const val TRAIL_BRAKING_MAX_LONG_G = -0.15
        const val TRAIL_BRAKING_MIN_LEAN_DEG = 15.0
        const val OFFROAD_MIN_BEARING_CHANGE_DEG = 10.0
        const val OFFROAD_MIN_YAW_RATE_DEG_SEC = 4.0
        const val CORNER_MIN_HOLD_MS = 1000L
        const val GYROLESS_CORNER_MIN_HOLD_MS = 800L
        const val CORNER_DIP_GRACE_MS = 250L
        const val CORNER_EXIT_GRACE_MS = 200L
        const val CAR_CORNER_ENTRY_LATERAL_G = 0.25
        const val CAR_CORNER_EXIT_LATERAL_G = 0.12
        const val CAR_MIN_BEARING_CHANGE_DEG = 8.0
        const val CAR_MIN_YAW_RATE_DEG_SEC = 4.0
    }
}
