package com.motogeek.telemetry.domain.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LeanAngleFilterPolicyTest {

    @Test
    fun historicalSanitizer_rejects54And70DegStreetSpikes() {
        assertNull(LeanAngleFilterPolicy.sanitizeHistoricalPeakDeg(54.0))
        assertNull(LeanAngleFilterPolicy.sanitizeHistoricalPeakDeg(70.0))
        assertNull(LeanAngleFilterPolicy.sanitizeHistoricalPeakDeg(Double.NaN))
        assertNull(LeanAngleFilterPolicy.sanitizeHistoricalPeakDeg(-5.0))
        assertEquals(36.0, LeanAngleFilterPolicy.sanitizeHistoricalPeakDeg(36.0)!!, 0.001)
        assertEquals(52.0, LeanAngleFilterPolicy.sanitizeHistoricalPeakDeg(52.0)!!, 0.001)

        // Track/race profile allows up to 60 deg while still rejecting 65-70 deg spikes
        assertEquals(54.0, LeanAngleFilterPolicy.sanitizeHistoricalPeakDeg(54.0, "MOTO_TRACK")!!, 0.001)
        assertNull(LeanAngleFilterPolicy.sanitizeHistoricalPeakDeg(70.0, "MOTO_TRACK"))

        val selected = LeanAngleFilterPolicy.selectPlausibleHistoricalPeak(listOf(20.0, 36.0, 54.0, 70.0))
        assertEquals(36.0, selected, 0.001)

        val onlySpikes = LeanAngleFilterPolicy.selectPlausibleHistoricalPeak(listOf(54.0, 70.0, Double.POSITIVE_INFINITY))
        assertEquals(0.0, onlySpikes, 0.001)
    }

    @Test
    fun liveClamping_respectsProfileLimitsAndNonFiniteValues() {
        assertEquals(0.0, LeanAngleFilterPolicy.clampLiveLeanDeg(Double.NaN), 0.001)
        assertEquals(0.0, LeanAngleFilterPolicy.clampLiveLeanDeg(Double.POSITIVE_INFINITY), 0.001)
        assertEquals(-52.0, LeanAngleFilterPolicy.clampLiveLeanDeg(-70.0, "MOTO_ROAD"), 0.001)
        assertEquals(52.0, LeanAngleFilterPolicy.clampLiveLeanDeg(54.0, "MOTO_ADV"), 0.001)
        assertEquals(-60.0, LeanAngleFilterPolicy.clampLiveLeanDeg(-70.0, "MOTO_TRACK"), 0.001)
        assertEquals(60.0, LeanAngleFilterPolicy.clampLiveLeanDeg(65.0, "RACE_PRO"), 0.001)
    }

    @Test
    fun sustainedPeakTracker_rejectsBumpKickstandAndLowGDrift_acceptsSustainedCorner() {
        val tracker = SustainedPeakLeanTracker()

        // 1. Single-frame bump spike (42 deg for 1 frame) must never latch
        tracker.recordSample(1_000L, -42.0, 60.0, 0.90, "MOTO_ROAD")
        assertEquals(0.0, tracker.peakLeftDeg, 0.001)
        assertEquals(0.0, tracker.peakRightDeg, 0.001)

        // 2. Low-speed kickstand / walking lean (< 15 km/h) sustained 500 ms must be rejected
        for (t in 2_000L..2_500L step 100L) {
            tracker.recordSample(t, -22.0, 10.0, 0.05, "MOTO_ROAD")
        }
        assertEquals(0.0, tracker.peakLeftDeg, 0.001)

        // 3. Upright-Z gyro-drift spike (38 deg while az_filt = 1.0 g, vertLatG = 0.0) sustained 500 ms must be rejected
        assertFalse(
            LeanAngleFilterPolicy.isPlausiblePeakSample(
                absLeanDeg = 38.0,
                speedKmh = 70.0,
                absLateralG = 0.10,
                profileCode = "MOTO_ROAD",
                azFilt = 9.80665,
                gEff = 9.80665,
                verticalJerk = 0.0
            )
        )
        for (t in 3_000L..3_500L step 100L) {
            tracker.recordSample(t, 38.0, 70.0, 0.10, "MOTO_ROAD", azFilt = 9.80665, gEff = 9.80665)
        }
        assertEquals(0.0, tracker.peakRightDeg, 0.001)

        // 4. Genuine 36 deg left corner at 1.24 g vertical-G sustained 450 ms must latch as 36.0 deg left
        assertTrue(
            LeanAngleFilterPolicy.isPlausiblePeakSample(
                absLeanDeg = 36.0,
                speedKmh = 75.0,
                absLateralG = 0.02,
                profileCode = "MOTO_ROAD",
                azFilt = 1.24 * 9.80665,
                gEff = 9.80665,
                verticalJerk = 0.0
            )
        )
        for (t in 4_000L..4_450L step 50L) {
            tracker.recordSample(t, -36.0, 75.0, 0.02, "MOTO_ROAD", azFilt = 1.24 * 9.80665, gEff = 9.80665)
        }
        assertEquals(36.0, tracker.peakLeftDeg, 0.001)
        assertEquals(0.0, tracker.peakRightDeg, 0.001)

        // 5. Outlier spike mid-streak breaks the buffer so transient 48 deg never latches
        tracker.recordSample(5_000L, 48.0, 80.0, 1.11, "MOTO_ROAD")
        tracker.recordSample(5_150L, 48.0, 80.0, 1.11, "MOTO_ROAD")
        tracker.recordSample(5_250L, 70.0, 80.0, 0.20, "MOTO_ROAD") // implausible spike clears buffer
        tracker.recordSample(5_350L, 48.0, 80.0, 1.11, "MOTO_ROAD")
        assertEquals(0.0, tracker.peakRightDeg, 0.001)

        // 6. Genuine 20 deg right corner sustained 400 ms latches 20.0 deg right
        for (t in 6_000L..6_400L step 100L) {
            tracker.recordSample(t, 20.0, 55.0, 0.36, "MOTO_ROAD")
        }
        assertEquals(20.0, tracker.peakRightDeg, 0.001)

        tracker.reset()
        assertEquals(0.0, tracker.peakLeftDeg, 0.001)
        assertEquals(0.0, tracker.peakRightDeg, 0.001)
    }

    @Test
    fun formatting_usesConsistentDeviationFromVertical() {
        assertEquals("0°", LeanAngleFilterPolicy.formatSignedLean(0.0))
        assertEquals("0°", LeanAngleFilterPolicy.formatSignedLean(-0.3))
        assertEquals("0°", LeanAngleFilterPolicy.formatSignedLean(Double.NaN))
        assertEquals("36°L", LeanAngleFilterPolicy.formatSignedLean(-36.2))
        assertEquals("20°R", LeanAngleFilterPolicy.formatSignedLean(20.1))
        assertEquals("36°L", LeanAngleFilterPolicy.formatPeakLeft(36.0))
        assertEquals("20°R", LeanAngleFilterPolicy.formatPeakRight(20.0))
        assertEquals("36°L / 20°R", LeanAngleFilterPolicy.formatPeakPair(36.0, 20.0))
    }

    @Test
    fun tierClassification_coversAllFivePhysicsBandsAndUpright() {
        assertEquals("Upright", LeanAngleFilterPolicy.classifyLeanTierLabel(4.0))
        assertEquals("Commuter", LeanAngleFilterPolicy.classifyLeanTierLabel(15.0))
        assertEquals("Street", LeanAngleFilterPolicy.classifyLeanTierLabel(30.0))
        assertEquals("Fast Road", LeanAngleFilterPolicy.classifyLeanTierLabel(42.0))
        assertEquals("Club Racer", LeanAngleFilterPolicy.classifyLeanTierLabel(55.0))
        assertEquals("MotoGP", LeanAngleFilterPolicy.classifyLeanTierLabel(62.0))
    }

    @Test
    fun coordinatedTurn_nearZeroBodyAyWithVerticalG_isNotRejectedAndFlagsOnlyAnomaly() {
        val g = 9.80665
        // Coordinated 30 deg turn: a_y_body = 0.02 g, a_z_body = 1.155 g
        assertTrue(
            LeanAngleFilterPolicy.isPlausiblePeakSample(
                absLeanDeg = 30.0,
                speedKmh = 72.0,
                absLateralG = 0.02,
                profileCode = "MOTO_ROAD",
                azFilt = 1.155 * g,
                gEff = g,
                verticalJerk = 0.5
            )
        )
        assertEquals(
            30.0,
            LeanAngleFilterPolicy.clampLiveLeanDeg(
                rawDeg = 30.0,
                profileCode = "MOTO_ROAD",
                azFilt = 1.155 * g,
                gEff = g,
                verticalJerk = 0.5
            ),
            0.001
        )

        // Mounting/crash anomaly flag triggers at |a_y_body| > 0.35 g without rejecting coordinated turns
        assertFalse(LeanAngleFilterPolicy.isLateralAnomaly(0.02))
        assertFalse(LeanAngleFilterPolicy.isLateralAnomaly(0.35))
        assertTrue(LeanAngleFilterPolicy.isLateralAnomaly(0.40))
        assertTrue(LeanAngleFilterPolicy.isLateralAnomaly(-0.45))
        assertTrue(
            LeanAngleFilterPolicy.isPlausiblePeakSample(
                absLeanDeg = 30.0,
                speedKmh = 72.0,
                absLateralG = 0.45,
                profileCode = "MOTO_ROAD",
                azFilt = 1.155 * g,
                gEff = g,
                verticalJerk = 0.5
            )
        )

        // Pothole transient (verticalJerk >= 8.0 m/s^3) bypasses vertical-G rejection
        assertTrue(
            LeanAngleFilterPolicy.isPlausiblePeakSample(
                absLeanDeg = 38.0,
                speedKmh = 72.0,
                absLateralG = 0.02,
                profileCode = "MOTO_ROAD",
                azFilt = 1.0 * g,
                gEff = g,
                verticalJerk = 9.0
            )
        )
    }
}
