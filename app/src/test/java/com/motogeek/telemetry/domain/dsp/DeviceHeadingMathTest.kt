package com.motogeek.telemetry.domain.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceHeadingMathTest {

    @Test
    fun normalizeDegrees_wrapsAndHandlesNonFinite() {
        assertEquals(0.0, DeviceHeadingMath.normalizeDegrees(0.0), 1e-9)
        assertEquals(0.0, DeviceHeadingMath.normalizeDegrees(-0.0), 1e-9)
        assertEquals(0.0, DeviceHeadingMath.normalizeDegrees(360.0), 1e-9)
        assertEquals(45.5, DeviceHeadingMath.normalizeDegrees(405.5), 1e-9)
        assertEquals(350.0, DeviceHeadingMath.normalizeDegrees(-10.0), 1e-9)
        assertEquals(180.0, DeviceHeadingMath.normalizeDegrees(-540.0), 1e-9)
        assertTrue(DeviceHeadingMath.normalizeDegrees(Double.NaN).isNaN())
        assertTrue(DeviceHeadingMath.normalizeDegrees(Double.POSITIVE_INFINITY).isNaN())
        assertTrue(DeviceHeadingMath.normalizeDegrees(Double.NEGATIVE_INFINITY).isNaN())
    }

    @Test
    fun shortestAngleDeltaDeg_wrapsAcrossZeroAndHandlesNonFinite() {
        assertEquals(20.0, DeviceHeadingMath.shortestAngleDeltaDeg(350.0, 10.0), 1e-9)
        assertEquals(-20.0, DeviceHeadingMath.shortestAngleDeltaDeg(10.0, 350.0), 1e-9)
        assertEquals(0.0, DeviceHeadingMath.shortestAngleDeltaDeg(123.4, 123.4), 1e-9)
        assertEquals(20.0, DeviceHeadingMath.shortestAngleDeltaDeg(-10.0, 370.0), 1e-9)
        assertEquals(180.0, kotlin.math.abs(DeviceHeadingMath.shortestAngleDeltaDeg(0.0, 180.0)), 1e-9)
        assertTrue(DeviceHeadingMath.shortestAngleDeltaDeg(Double.NaN, 10.0).isNaN())
        assertTrue(DeviceHeadingMath.shortestAngleDeltaDeg(10.0, Double.POSITIVE_INFINITY).isNaN())
    }

    @Test
    fun computeAzimuthFromRotationMatrix_flatAndUprightAndInvalidCases() {
        // Identity matrix -> flat device pointing North (0 deg)
        val northFlat = floatArrayOf(
            1f, 0f, 0f,
            0f, 1f, 0f,
            0f, 0f, 1f
        )
        assertEquals(0.0, DeviceHeadingMath.computeAzimuthFromRotationMatrix(northFlat)!!, 1e-6)

        // Flat device pointing East (90 deg): R[1] = 1, R[4] = 0
        val eastFlat = floatArrayOf(
            0f, 1f, 0f,
            -1f, 0f, 0f,
            0f, 0f, 1f
        )
        assertEquals(90.0, DeviceHeadingMath.computeAzimuthFromRotationMatrix(eastFlat)!!, 1e-6)

        // Flat device pointing West (270 deg): R[1] = -1, R[4] = 0
        val westFlat = floatArrayOf(
            0f, -1f, 0f,
            1f, 0f, 0f,
            0f, 0f, 1f
        )
        assertEquals(270.0, DeviceHeadingMath.computeAzimuthFromRotationMatrix(westFlat)!!, 1e-6)

        // Upright handlebar mount (yLen < 0.45, zLen >= 0.25, R[7] >= 0) pointing East (90 deg)
        val eastUpright = floatArrayOf(
            0f, 0f, -1f,
            0f, 0f, 0f,
            0f, 1f, 0f
        )
        assertEquals(90.0, DeviceHeadingMath.computeAzimuthFromRotationMatrix(eastUpright)!!, 1e-6)

        // Tilted past vertical (yLen < 0.45, zLen >= 0.25, R[7] < 0) pointing East (90 deg)
        val eastInvertedTilt = floatArrayOf(
            0f, 0f, 1f,
            0f, 0f, 0f,
            0f, -1f, 0f
        )
        assertEquals(90.0, DeviceHeadingMath.computeAzimuthFromRotationMatrix(eastInvertedTilt)!!, 1e-6)

        // Too small projection on both Y and Z -> null
        val degenerate = floatArrayOf(
            0f, 0.2f, 0.1f,
            0f, 0.2f, 0.1f,
            0f, 0f, 1f
        )
        assertNull(DeviceHeadingMath.computeAzimuthFromRotationMatrix(degenerate))

        // Short array -> null
        assertNull(DeviceHeadingMath.computeAzimuthFromRotationMatrix(FloatArray(8)))

        // Non-finite entry -> null
        val nanMatrix = northFlat.copyOf().apply { this[4] = Float.NaN }
        assertNull(DeviceHeadingMath.computeAzimuthFromRotationMatrix(nanMatrix))

        // Longer array (16-element matrix) with valid 3x3 top-left works
        val matrix16 = FloatArray(16).apply {
            northFlat.copyInto(this, 0, 0, 9)
        }
        assertNotNull(DeviceHeadingMath.computeAzimuthFromRotationMatrix(matrix16))
    }

    @Test
    fun applyDeclination_wrapsAndHandlesInvalidDeclination() {
        assertEquals(5.5, DeviceHeadingMath.applyDeclination(358.0, 7.5f), 1e-5)
        assertEquals(356.0, DeviceHeadingMath.applyDeclination(2.0, -6.0f), 1e-5)
        assertEquals(90.0, DeviceHeadingMath.applyDeclination(90.0, Float.NaN), 1e-5)
        assertTrue(DeviceHeadingMath.applyDeclination(Double.NaN, 5.0f).isNaN())
    }

    @Test
    fun smoothHeading_interpolatesShortestArcAcrossZero() {
        // Initial sample with no previous heading returns normalized target
        assertEquals(15.0, DeviceHeadingMath.smoothHeading(null, 375.0), 1e-9)
        assertEquals(350.0, DeviceHeadingMath.smoothHeading(Double.NaN, -10.0), 1e-9)

        // 355 -> 5 is +10 deg; with alpha=0.22 => 355 + 2.2 = 357.2
        assertEquals(357.2, DeviceHeadingMath.smoothHeading(355.0, 5.0, alpha = 0.22), 1e-6)

        // 5 -> 355 is -10 deg; with alpha=0.22 => 5 - 2.2 = 2.8
        assertEquals(2.8, DeviceHeadingMath.smoothHeading(5.0, 355.0, alpha = 0.22), 1e-6)

        // 350 -> 10 is +20 deg; with alpha=0.5 => 360 -> 0.0
        assertEquals(0.0, DeviceHeadingMath.smoothHeading(350.0, 10.0, alpha = 0.5), 1e-6)

        // Non-finite target keeps normalized previous
        assertEquals(120.0, DeviceHeadingMath.smoothHeading(480.0, Double.NaN), 1e-9)
    }

    @Test
    fun shouldPublishHeading_enforcesMinimumDeltaAcrossWrap() {
        assertTrue(DeviceHeadingMath.shouldPublishHeading(null, 10.0))
        assertFalse(DeviceHeadingMath.shouldPublishHeading(10.0, Double.NaN))
        assertFalse(DeviceHeadingMath.shouldPublishHeading(359.5, 0.5, minDeltaDeg = 1.5))
        assertTrue(DeviceHeadingMath.shouldPublishHeading(359.0, 0.5, minDeltaDeg = 1.5))
        assertTrue(DeviceHeadingMath.shouldPublishHeading(1.0, 359.5, minDeltaDeg = 1.5))
    }

    @Test
    fun resolveDisplayHeading_respectsPriorityOrder() {
        // 1. Simulated heading takes highest priority when isSimulated=true and finite
        assertEquals(
            270.0,
            DeviceHeadingMath.resolveDisplayHeading(
                deviceCompassDeg = 45.0,
                gpsBearingDeg = 90.0,
                hasGpsBearing = true,
                isSimulated = true,
                simulatedBearingDeg = -90.0
            )!!,
            1e-9
        )

        // 2. Device compass overrides GPS bearing when not simulated
        assertEquals(
            45.0,
            DeviceHeadingMath.resolveDisplayHeading(
                deviceCompassDeg = 405.0,
                gpsBearingDeg = 90.0,
                hasGpsBearing = true,
                isSimulated = false,
                simulatedBearingDeg = 270.0
            )!!,
            1e-9
        )

        // 3. Falls back to GPS bearing when compass is unavailable and hasGpsBearing=true
        assertEquals(
            90.0,
            DeviceHeadingMath.resolveDisplayHeading(
                deviceCompassDeg = null,
                gpsBearingDeg = 90.0,
                hasGpsBearing = true,
                isSimulated = false,
                simulatedBearingDeg = null
            )!!,
            1e-9
        )

        // 4. Returns null when hasGpsBearing=false and compass is unavailable
        assertNull(
            DeviceHeadingMath.resolveDisplayHeading(
                deviceCompassDeg = Double.NaN,
                gpsBearingDeg = 90.0,
                hasGpsBearing = false,
                isSimulated = false,
                simulatedBearingDeg = null
            )
        )
    }

    @Test
    fun computeScreenHeadingDeg_compensatesForMapBearingAndNonFiniteValues() {
        assertEquals(45.0, DeviceHeadingMath.computeScreenHeadingDeg(45.0, 0.0), 1e-9)
        assertEquals(0.0, DeviceHeadingMath.computeScreenHeadingDeg(90.0, 90.0), 1e-9)
        assertEquals(20.0, DeviceHeadingMath.computeScreenHeadingDeg(10.0, 350.0), 1e-9)
        assertEquals(350.0, DeviceHeadingMath.computeScreenHeadingDeg(350.0, Double.NaN), 1e-9)
        assertTrue(DeviceHeadingMath.computeScreenHeadingDeg(Double.NaN, 30.0).isNaN())
    }
}
