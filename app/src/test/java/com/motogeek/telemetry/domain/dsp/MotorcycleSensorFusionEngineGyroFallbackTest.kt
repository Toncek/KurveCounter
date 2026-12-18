package com.motogeek.telemetry.domain.dsp

import com.motogeek.telemetry.data.local.CornerEventEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import java.util.Random

class MotorcycleSensorFusionEngineGyroFallbackTest {

    private companion object {
        const val G = 9.80665
    }

    private fun calibrateGravity(
        engine: MotorcycleSensorFusionEngine,
        startNanos: Long = 1_000_000_000L,
        startWallMs: Long = 1_700_000_000_000L
    ): Pair<Long, Long> {
        var tsNanos = startNanos
        var wallMs = startWallMs
        for (i in 0..160) {
            engine.processImu(tsNanos, 0.0, 0.0, G, 0.0, 0.0, 0.0, wallClockMs = wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        assertTrue(engine.calibrator.isCalibrated)
        return tsNanos to wallMs
    }

    private fun runSegment(
        engine: MotorcycleSensorFusionEngine,
        startNanos: Long,
        startWallMs: Long,
        startBearingDeg: Double,
        durationSamples: Int,
        speedMs: Double,
        yawRateDegPerSec: Double,
        axBody: Double,
        azBody: Double,
        gpsEverySamples: Int = 20,
        bearingAccuracyDeg: Double? = 1.5
    ): Triple<Long, Long, Double> {
        var tsNanos = startNanos
        var wallMs = startWallMs
        var bearingDeg = startBearingDeg
        val dtSec = 0.01

        for (i in 1..durationSamples) {
            bearingDeg = ((bearingDeg + yawRateDegPerSec * dtSec) % 360.0 + 360.0) % 360.0
            if (i % gpsEverySamples == 0) {
                engine.processGps(
                    timestampMs = wallMs,
                    speedMs = speedMs,
                    hasSpeed = true,
                    bearingDeg = bearingDeg,
                    hasBearing = true,
                    latitude = 48.15 + i * 0.0001,
                    longitude = 17.11,
                    bearingAccuracyDeg = bearingAccuracyDeg
                )
            }
            engine.processImu(tsNanos, 0.0, axBody, azBody, 0.0, 0.0, 0.0, wallClockMs = wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        return Triple(tsNanos, wallMs, bearingDeg)
    }

    @Test
    fun gyroLessFallback_producesNonZeroLeanAndDetectsCornerFromGpsYawRate() {
        val detectedCorners = mutableListOf<CornerEventEntity>()
        val engine = MotorcycleSensorFusionEngine { corner -> detectedCorners.add(corner) }
        assertTrue(engine.hasHardwareGyroscope)
        engine.hasHardwareGyroscope = false
        assertFalse(engine.hasHardwareGyroscope)

        var (tsNanos, wallMs) = calibrateGravity(engine)

        // Establish initial GPS fix and steady 20 m/s (72 km/h) speed
        var bearingDeg = 10.0
        engine.processGps(wallMs, 20.0, true, bearingDeg, true, 48.15, 17.11)

        var maxObservedLean = 0.0
        // Sustain a right turn: +4 deg every 200 ms => +20 deg/s GPS yaw rate, zero hardware gyro
        for (i in 1..200) {
            if (i % 20 == 0) {
                bearingDeg = (bearingDeg + 4.0) % 360.0
                engine.processGps(wallMs, 20.0, true, bearingDeg, true, 48.15 + i * 0.0001, 17.11)
            }
            engine.processImu(tsNanos, 0.0, 0.0, G, 0.0, 0.0, 0.0, wallClockMs = wallMs)
            if (abs(engine.currentLeanAngleDeg) > abs(maxObservedLean)) {
                maxObservedLean = engine.currentLeanAngleDeg
            }
            tsNanos += 10_000_000L
            wallMs += 10L
        }

        assertTrue("Expected non-zero lean angle during GPS-only turn, was $maxObservedLean", maxObservedLean > 15.0)
        assertTrue("Expected non-zero peak roll rate", engine.peakRollRateDegPerSec > 0.0)

        // Straighten out (constant bearing -> 0 deg/s GPS yaw rate) so lean decays below 6 deg and emits corner
        for (i in 1..200) {
            if (i % 20 == 0) {
                engine.processGps(wallMs, 20.0, true, bearingDeg, true, 48.17 + i * 0.0001, 17.12)
            }
            engine.processImu(tsNanos, 0.0, 0.0, G, 0.0, 0.0, 0.0, wallClockMs = wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }

        assertTrue("Expected totalCorners >= 1 in gyro-less fallback, was ${engine.totalCorners}", engine.totalCorners >= 1)
        assertEquals(engine.totalCorners, detectedCorners.size)
        assertEquals("RIGHT", detectedCorners.first().direction)
        assertTrue(detectedCorners.first().apexLeanDeg > 15.0)
    }

    @Test
    fun gyroLessFallback_steadyCorner32Deg_achievesFullLeanWithoutHalving() {
        val detectedCorners = mutableListOf<CornerEventEntity>()
        val engine = MotorcycleSensorFusionEngine { corner -> detectedCorners.add(corner) }
        engine.hasHardwareGyroscope = false

        var (tsNanos, wallMs) = calibrateGravity(engine)
        val speedMs = 20.0
        var bearingDeg = 45.0
        engine.processGps(wallMs, speedMs, true, bearingDeg, true, 48.15, 17.11, bearingAccuracyDeg = 1.5)

        // phi_kin = 27.5 deg -> Cossalter tire-width correction ~ 32.0 deg
        val phiKinRad = Math.toRadians(27.5)
        val yawRateDegSec = Math.toDegrees(G * tan(phiKinRad) / speedMs)
        val azCorner = G / cos(phiKinRad)

        var peakLean = 0.0
        for (i in 1..300) {
            bearingDeg = (bearingDeg + yawRateDegSec * 0.01) % 360.0
            if (i % 100 == 0) { // 1 Hz GNSS updates
                engine.processGps(wallMs, speedMs, true, bearingDeg, true, 48.15 + i * 0.0001, 17.11, bearingAccuracyDeg = 1.5)
            }
            engine.processImu(tsNanos, 0.0, 0.0, azCorner, 0.0, 0.0, 0.0, wallClockMs = wallMs)
            if (engine.currentLeanAngleDeg > peakLean) {
                peakLean = engine.currentLeanAngleDeg
            }
            tsNanos += 10_000_000L
            wallMs += 10L
        }

        assertTrue("Expected steady 32 deg corner peak lean > 22 deg (not halved), was $peakLean", peakLean > 22.0)
        assertTrue("Expected steady 32 deg corner peak lean <= 38 deg, was $peakLean", peakLean <= 38.0)

        runSegment(engine, tsNanos, wallMs, bearingDeg, 200, speedMs, 0.0, 0.0, G, gpsEverySamples = 20)
        assertTrue("Expected corner emission after straightening", engine.totalCorners >= 1)
        assertTrue("Expected apexLeanDeg > 22 deg, was ${detectedCorners.first().apexLeanDeg}", detectedCorners.first().apexLeanDeg > 22.0)
    }

    @Test
    fun gyroLessFallback_chicane32RightTo36Left_detectsBothCorners() {
        val detectedCorners = mutableListOf<CornerEventEntity>()
        val engine = MotorcycleSensorFusionEngine { corner -> detectedCorners.add(corner) }
        engine.hasHardwareGyroscope = false

        var (tsNanos, wallMs) = calibrateGravity(engine)
        val speedMs = 20.0
        var bearingDeg = 0.0
        engine.processGps(wallMs, speedMs, true, bearingDeg, true, 48.15, 17.11, bearingAccuracyDeg = 1.2)

        // +32 deg right turn
        val phiRightRad = Math.toRadians(27.5)
        val yawRightDegSec = Math.toDegrees(G * tan(phiRightRad) / speedMs)
        val azRight = G / cos(phiRightRad)
        val r1 = runSegment(engine, tsNanos, wallMs, bearingDeg, 250, speedMs, yawRightDegSec, 0.0, azRight)
        tsNanos = r1.first; wallMs = r1.second; bearingDeg = r1.third

        // Brief straight transition between chicane apexes
        val s1 = runSegment(engine, tsNanos, wallMs, bearingDeg, 120, speedMs, 0.0, 0.0, G)
        tsNanos = s1.first; wallMs = s1.second; bearingDeg = s1.third

        // -36 deg left turn
        val phiLeftRad = Math.toRadians(30.9)
        val yawLeftDegSec = -Math.toDegrees(G * tan(phiLeftRad) / speedMs)
        val azLeft = G / cos(phiLeftRad)
        val r2 = runSegment(engine, tsNanos, wallMs, bearingDeg, 250, speedMs, yawLeftDegSec, 0.0, azLeft)
        tsNanos = r2.first; wallMs = r2.second; bearingDeg = r2.third

        // Straighten out
        runSegment(engine, tsNanos, wallMs, bearingDeg, 150, speedMs, 0.0, 0.0, G)

        assertTrue("Expected totalCorners >= 2 in chicane, was ${engine.totalCorners}", engine.totalCorners >= 2)
        assertTrue("Expected rightCorners >= 1, was ${engine.rightCorners}", engine.rightCorners >= 1)
        assertTrue("Expected leftCorners >= 1, was ${engine.leftCorners}", engine.leftCorners >= 1)
        assertEquals("RIGHT", detectedCorners[0].direction)
        assertEquals("LEFT", detectedCorners[1].direction)
        assertTrue("Expected right apex > 22 deg, was ${detectedCorners[0].apexLeanDeg}", detectedCorners[0].apexLeanDeg > 22.0)
        assertTrue("Expected left apex > 25 deg, was ${detectedCorners[1].apexLeanDeg}", detectedCorners[1].apexLeanDeg > 25.0)
    }

    @Test
    fun gyroLessFallback_eightPercentGradeCompensation_tracksGradeAndAccurateLean() {
        val engine = MotorcycleSensorFusionEngine { }
        engine.hasHardwareGyroscope = false

        var (tsNanos, wallMs) = calibrateGravity(engine)
        val speedMs = 20.0
        var bearingDeg = 90.0
        engine.processGps(wallMs, speedMs, true, bearingDeg, true, 48.15, 17.11, bearingAccuracyDeg = 1.5)

        val thetaRad = atan(0.08) // 8% uphill grade
        val axGrade = G * sin(thetaRad)
        val azGradeStraight = G * cos(thetaRad)

        // Straight uphill climb to let grade estimator converge
        val climb = runSegment(engine, tsNanos, wallMs, bearingDeg, 350, speedMs, 0.0, axGrade, azGradeStraight)
        tsNanos = climb.first; wallMs = climb.second; bearingDeg = climb.third

        val estGrade = engine.decoupledObserver.estimatedGradePct
        assertTrue("Expected estimatedGradePct near 8.0%, was $estGrade", estGrade in 6.5..9.5)

        // Now take a ~28 deg turn (phi_kin = 24.1 deg) on the 8% uphill grade
        val phiKinRad = Math.toRadians(24.1)
        val yawRateDegSec = Math.toDegrees(G * tan(phiKinRad) / speedMs)
        val azGradeTurn = (G * cos(thetaRad)) / cos(phiKinRad)

        var maxLeanOnGrade = 0.0
        for (i in 1..250) {
            bearingDeg = (bearingDeg + yawRateDegSec * 0.01) % 360.0
            if (i % 20 == 0) {
                engine.processGps(wallMs, speedMs, true, bearingDeg, true, 48.16 + i * 0.0001, 17.11, bearingAccuracyDeg = 1.5)
            }
            engine.processImu(tsNanos, 0.0, axGrade, azGradeTurn, 0.0, 0.0, 0.0, wallClockMs = wallMs)
            if (engine.currentLeanAngleDeg > maxLeanOnGrade) {
                maxLeanOnGrade = engine.currentLeanAngleDeg
            }
            tsNanos += 10_000_000L
            wallMs += 10L
        }

        assertTrue("Expected grade-compensated lean in 22..33 deg, was $maxLeanOnGrade", maxLeanOnGrade in 22.0..33.0)
    }

    @Test
    fun gyroLessFallback_potholePlus6Spike_isRejectedWithoutFalseLeanOrCorner() {
        val detectedCorners = mutableListOf<CornerEventEntity>()
        val engine = MotorcycleSensorFusionEngine { corner -> detectedCorners.add(corner) }
        engine.hasHardwareGyroscope = false

        var (tsNanos, wallMs) = calibrateGravity(engine)
        val speedMs = 20.0
        val bearingDeg = 180.0
        engine.processGps(wallMs, speedMs, true, bearingDeg, true, 48.15, 17.11, bearingAccuracyDeg = 1.5)

        // Straight ride with a +6 m/s^2 vertical pothole spike
        val s1 = runSegment(engine, tsNanos, wallMs, bearingDeg, 50, speedMs, 0.0, 0.0, G)
        tsNanos = s1.first; wallMs = s1.second

        var maxSpikeLean = 0.0
        for (i in 1..15) {
            engine.processImu(tsNanos, 0.0, 0.0, G + 6.0, 0.0, 0.0, 0.0, wallClockMs = wallMs)
            if (abs(engine.currentLeanAngleDeg) > maxSpikeLean) {
                maxSpikeLean = abs(engine.currentLeanAngleDeg)
            }
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        runSegment(engine, tsNanos, wallMs, bearingDeg, 100, speedMs, 0.0, 0.0, G)

        assertTrue("Expected straight pothole spike lean < 3 deg, was $maxSpikeLean", maxSpikeLean < 3.0)
        assertEquals(0, engine.totalCorners)

        // Also verify bump rejection inside a steady 22 deg turn on DecoupledGyroLessObserver directly
        val observer = DecoupledGyroLessObserver()
        var tNs = 1_000_000_000L
        val phiKinRad = Math.toRadians(19.0)
        val yawRateDegSec = Math.toDegrees(G * tan(phiKinRad) / speedMs)
        val azTurn = G / cos(phiKinRad)
        var brg = 0.0
        observer.onGnssSample(speedMs, brg, 1.5, tNs)
        for (i in 1..200) {
            brg = (brg + yawRateDegSec * 0.01) % 360.0
            tNs += 10_000_000L
            if (i % 20 == 0) observer.onGnssSample(speedMs, brg, 1.5, tNs)
            observer.onAccelerometerSample(0.0, azTurn, 0.01)
        }
        var maxCornerSpikeLean = 0.0
        for (i in 1..10) {
            brg = (brg + yawRateDegSec * 0.01) % 360.0
            tNs += 10_000_000L
            observer.onAccelerometerSample(0.0, azTurn + 6.0, 0.01)
            if (abs(observer.leanAngleDeg) > maxCornerSpikeLean) {
                maxCornerSpikeLean = abs(observer.leanAngleDeg)
            }
        }
        // Unrejected acos(G / (azTurn + 6.0)) would be > 50 deg; bump rejection keeps it near phiGps (~22 deg)
        assertTrue("Expected pothole spike in corner rejected (< 28 deg), was $maxCornerSpikeLean", maxCornerSpikeLean < 28.0)
    }

    @Test
    fun hardwareGyroEnabled_preservesGyroPathAndIgnoresGpsFallbackWhenGyroIsZero() {
        val detectedCorners = mutableListOf<CornerEventEntity>()
        val engine = MotorcycleSensorFusionEngine { corner -> detectedCorners.add(corner) }
        assertTrue(engine.hasHardwareGyroscope)

        var (tsNanos, wallMs) = calibrateGravity(engine)

        // With hasHardwareGyroscope = true and zero gyro rates, GPS bearing turn alone does not drive motorcycle lean
        var bearingDeg = 0.0
        engine.processGps(wallMs, 20.0, true, bearingDeg, true, 48.15, 17.11)
        for (i in 1..60) {
            if (i % 20 == 0) {
                bearingDeg = (bearingDeg + 4.0) % 360.0
                engine.processGps(wallMs, 20.0, true, bearingDeg, true, 48.15 + i * 0.0001, 17.11)
            }
            engine.processImu(tsNanos, 0.0, 0.0, G, 0.0, 0.0, 0.0, wallClockMs = wallMs)
            assertEquals(0.0, engine.currentLeanAngleDeg, 0.001)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        assertEquals(0, engine.totalCorners)

        // With actual hardware gyro input, corner detection works via the hardware gyro branch
        engine.processGps(wallMs, 22.0, true, bearingDeg, true, 48.16, 17.11)
        for (i in 0..200) {
            val rollRateRad = if (i < 35) 1.0 else 0.0
            engine.processImu(tsNanos, 0.0, 0.0, G, 0.0, rollRateRad, -0.35, wallClockMs = wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        for (i in 0..150) {
            val rollRateRad = if (i < 35) -1.0 else 0.0
            engine.processImu(tsNanos, 0.0, 0.0, G, 0.0, rollRateRad, 0.0, wallClockMs = wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }

        assertTrue("Expected totalCorners >= 1 with hardware gyro, was ${engine.totalCorners}", engine.totalCorners >= 1)
        assertEquals(engine.totalCorners, detectedCorners.size)
        assertTrue(detectedCorners.first().apexLeanDeg >= 12.0)
    }

    @Test
    fun gyroLessFallback_lowSpeedBelow2_5Ms_decaysLeanTowardZeroWithin2s() {
        val engine = MotorcycleSensorFusionEngine { }
        engine.hasHardwareGyroscope = false

        var (tsNanos, wallMs) = calibrateGravity(engine)
        val speedMs = 20.0
        var bearingDeg = 0.0
        engine.processGps(wallMs, speedMs, true, bearingDeg, true, 48.15, 17.11, bearingAccuracyDeg = 1.5)

        val phiKinRad = Math.toRadians(25.0)
        val yawRateDegSec = Math.toDegrees(G * tan(phiKinRad) / speedMs)
        val azCorner = G / cos(phiKinRad)
        val turn = runSegment(engine, tsNanos, wallMs, bearingDeg, 200, speedMs, yawRateDegSec, 0.0, azCorner)
        tsNanos = turn.first; wallMs = turn.second; bearingDeg = turn.third

        assertTrue("Expected non-trivial lean before low-speed drop, was ${engine.currentLeanAngleDeg}", abs(engine.currentLeanAngleDeg) > 15.0)

        // Drop speed below 2.5 m/s for 2.0 s (200 samples @ 100 Hz)
        runSegment(engine, tsNanos, wallMs, bearingDeg, 200, speedMs = 1.5, yawRateDegPerSec = yawRateDegSec, axBody = 0.0, azBody = G)

        assertTrue("Expected lean to decay toward 0.0 deg within 2s below 2.5 m/s, was ${engine.currentLeanAngleDeg}", abs(engine.currentLeanAngleDeg) < 0.5)
    }

    @Test
    fun gyroLessObserver_effectiveSigmaA_scalesInverselyWithGnssCadence() {
        val observer1Hz = DecoupledGyroLessObserver()
        var t1Ns = 1_000_000_000L
        for (i in 0..10) {
            observer1Hz.onGnssSample(18.0, 45.0, 1.5, t1Ns)
            t1Ns += 1_000_000_000L
        }

        val observer2_5Hz = DecoupledGyroLessObserver()
        var t25Ns = 1_000_000_000L
        for (i in 0..20) {
            observer2_5Hz.onGnssSample(18.0, 45.0, 1.5, t25Ns)
            t25Ns += 400_000_000L
        }

        val observer5Hz = DecoupledGyroLessObserver()
        var t5Ns = 1_000_000_000L
        for (i in 0..20) {
            observer5Hz.onGnssSample(18.0, 45.0, 1.5, t5Ns)
            t5Ns += 200_000_000L
        }

        assertEquals(1.30, observer1Hz.currentEffectiveSigmaA, 0.01)
        assertEquals(1.05, observer2_5Hz.currentEffectiveSigmaA, 0.01)
        assertEquals(0.85, observer5Hz.currentEffectiveSigmaA, 0.01)
        assertTrue(observer5Hz.currentEffectiveSigmaA < observer2_5Hz.currentEffectiveSigmaA)
        assertTrue(observer2_5Hz.currentEffectiveSigmaA < observer1Hz.currentEffectiveSigmaA)
    }

    @Test
    fun gyroLessObserver_dl650CossalterGeometry_matchesExpectedAngles() {
        val observer = DecoupledGyroLessObserver()
        assertEquals(33.55, observer.applyCossalterDeg(30.0), 0.1)
        assertEquals(50.03, observer.applyCossalterDeg(45.0), 0.1)
    }

    @Test
    fun gyroLessFallback_5HzStraightLineWithBearingNoise_suppressesPhantomLean() {
        val engine = MotorcycleSensorFusionEngine { }
        engine.hasHardwareGyroscope = false

        var (tsNanos, wallMs) = calibrateGravity(engine)
        val speedMs = 20.0
        val rng = Random(42L)
        engine.processGps(wallMs, speedMs, true, 90.0, true, 48.15, 17.11, bearingAccuracyDeg = 0.7)

        var maxSpikeDeg = 0.0
        var sumSq = 0.0
        val totalSamples = 1000
        for (i in 1..totalSamples) {
            if (i % 20 == 0) { // 5 Hz GNSS
                val noisyBearing = 90.0 + rng.nextGaussian() * 0.7
                engine.processGps(
                    timestampMs = wallMs,
                    speedMs = speedMs,
                    hasSpeed = true,
                    bearingDeg = noisyBearing,
                    hasBearing = true,
                    latitude = 48.15 + i * 0.0001,
                    longitude = 17.11,
                    bearingAccuracyDeg = 0.7
                )
            }
            engine.processImu(tsNanos, 0.0, 0.0, G, 0.0, 0.0, 0.0, wallClockMs = wallMs)
            val lean = abs(engine.currentLeanAngleDeg)
            if (lean > maxSpikeDeg) maxSpikeDeg = lean
            sumSq += lean * lean
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        val rmsDeg = sqrt(sumSq / totalSamples)

        assertTrue("Expected 5 Hz straight max spike < 9.0 deg, was $maxSpikeDeg", maxSpikeDeg < 9.0)
        assertTrue("Expected 5 Hz straight RMS < 4.0 deg, was $rmsDeg", rmsDeg < 4.0)
    }

    @Test
    fun gyroLessFallback_5HzSteady32DegTurn_tracksAccurateSteadyLean() {
        val engine = MotorcycleSensorFusionEngine { }
        engine.hasHardwareGyroscope = false

        var (tsNanos, wallMs) = calibrateGravity(engine)
        val speedMs = 20.0
        var bearingDeg = 0.0
        engine.processGps(wallMs, speedMs, true, bearingDeg, true, 48.15, 17.11, bearingAccuracyDeg = 1.0)

        // DL650 Cossalter: phi_kin = 28.60 deg -> 32.00 deg true lean
        val phiKinRad = Math.toRadians(28.60)
        val expectedLeanDeg = engine.decoupledObserver.applyCossalterDeg(28.60)
        val yawRateDegSec = Math.toDegrees(G * tan(phiKinRad) / speedMs)
        val azTurn = G / cos(phiKinRad)

        var peakLean = 0.0
        var sumSqErr = 0.0
        var steadyCount = 0
        for (i in 1..500) {
            bearingDeg = (bearingDeg + yawRateDegSec * 0.01) % 360.0
            if (i % 20 == 0) { // 5 Hz GNSS
                engine.processGps(
                    timestampMs = wallMs,
                    speedMs = speedMs,
                    hasSpeed = true,
                    bearingDeg = bearingDeg,
                    hasBearing = true,
                    latitude = 48.15 + i * 0.0001,
                    longitude = 17.11,
                    bearingAccuracyDeg = 1.0
                )
            }
            engine.processImu(tsNanos, 0.0, 0.0, azTurn, 0.0, 0.0, 0.0, wallClockMs = wallMs)
            val lean = engine.currentLeanAngleDeg
            if (lean > peakLean) peakLean = lean
            if (i >= 150) { // steady-state window after 1.5s entry
                val err = lean - expectedLeanDeg
                sumSqErr += err * err
                steadyCount++
            }
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        val steadyRmse = sqrt(sumSqErr / steadyCount)

        assertTrue("Expected 5 Hz 32 deg turn steady RMSE < 2.5 deg, was $steadyRmse", steadyRmse < 2.5)
        assertTrue("Expected 5 Hz 32 deg turn peak < 39.0 deg, was $peakLean", peakLean < 39.0)
    }
}
