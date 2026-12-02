package com.motogeek.telemetry.domain.dsp

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Pure-Kotlin circular angle and rotation-matrix heading math for the map direction arrow.
 */
object DeviceHeadingMath {

    fun normalizeDegrees(deg: Double): Double {
        if (!deg.isFinite()) return Double.NaN
        val normalized = ((deg % 360.0) + 360.0) % 360.0
        return if (normalized >= 360.0) 0.0 else normalized
    }

    fun shortestAngleDeltaDeg(fromDeg: Double, toDeg: Double): Double {
        if (!fromDeg.isFinite() || !toDeg.isFinite()) return Double.NaN
        val from = normalizeDegrees(fromDeg)
        val to = normalizeDegrees(toDeg)
        return ((to - from + 540.0) % 360.0) - 180.0
    }

    /**
     * Computes device compass azimuth in degrees `[0, 360)` from a display-remapped 3x3 rotation
     * matrix. Falls back from screen-Y projection (flat/tilted) to screen-Z projection (upright
     * handlebar mount) so heading stays stable across phone mounting angles.
     */
    fun computeAzimuthFromRotationMatrix(remappedMatrix: FloatArray): Double? {
        if (remappedMatrix.size < 9) return null
        for (i in 0 until 9) {
            if (!remappedMatrix[i].isFinite()) return null
        }
        val yLen = hypot(remappedMatrix[1].toDouble(), remappedMatrix[4].toDouble())
        val zLen = hypot(remappedMatrix[2].toDouble(), remappedMatrix[5].toDouble())
        val rad = when {
            yLen >= 0.45 -> atan2(remappedMatrix[1].toDouble(), remappedMatrix[4].toDouble())
            zLen >= 0.25 -> if (remappedMatrix[7] >= 0f) {
                atan2((-remappedMatrix[2]).toDouble(), (-remappedMatrix[5]).toDouble())
            } else {
                atan2(remappedMatrix[2].toDouble(), remappedMatrix[5].toDouble())
            }
            else -> return null
        }
        return normalizeDegrees(Math.toDegrees(rad))
    }

    fun applyDeclination(magneticHeadingDeg: Double, declinationDeg: Float): Double {
        if (!magneticHeadingDeg.isFinite()) return Double.NaN
        val offset = if (declinationDeg.isFinite()) declinationDeg.toDouble() else 0.0
        return normalizeDegrees(magneticHeadingDeg + offset)
    }

    fun smoothHeading(previousDeg: Double?, targetDeg: Double, alpha: Double = 0.22): Double {
        if (!targetDeg.isFinite()) {
            return if (previousDeg != null && previousDeg.isFinite()) {
                normalizeDegrees(previousDeg)
            } else {
                Double.NaN
            }
        }
        val normalizedTarget = normalizeDegrees(targetDeg)
        if (previousDeg == null || !previousDeg.isFinite()) {
            return normalizedTarget
        }
        val effectiveAlpha = if (alpha.isFinite()) alpha.coerceIn(0.0, 1.0) else 0.22
        val delta = shortestAngleDeltaDeg(previousDeg, normalizedTarget)
        return normalizeDegrees(previousDeg + effectiveAlpha * delta)
    }

    fun shouldPublishHeading(
        lastPublishedDeg: Double?,
        candidateDeg: Double,
        minDeltaDeg: Double = 1.5
    ): Boolean {
        if (!candidateDeg.isFinite()) return false
        if (lastPublishedDeg == null || !lastPublishedDeg.isFinite()) return true
        val threshold = if (minDeltaDeg.isFinite() && minDeltaDeg >= 0.0) minDeltaDeg else 0.0
        return abs(shortestAngleDeltaDeg(lastPublishedDeg, candidateDeg)) >= threshold
    }

    fun resolveDisplayHeading(
        deviceCompassDeg: Double?,
        gpsBearingDeg: Double?,
        hasGpsBearing: Boolean,
        isSimulated: Boolean,
        simulatedBearingDeg: Double?
    ): Double? {
        return when {
            isSimulated && simulatedBearingDeg != null && simulatedBearingDeg.isFinite() ->
                normalizeDegrees(simulatedBearingDeg)
            deviceCompassDeg != null && deviceCompassDeg.isFinite() ->
                normalizeDegrees(deviceCompassDeg)
            hasGpsBearing && gpsBearingDeg != null && gpsBearingDeg.isFinite() ->
                normalizeDegrees(gpsBearingDeg)
            else -> null
        }
    }

    fun computeScreenHeadingDeg(userHeadingDeg: Double, mapBearingDeg: Double): Double {
        if (!userHeadingDeg.isFinite()) return Double.NaN
        val bearing = if (mapBearingDeg.isFinite()) mapBearingDeg else 0.0
        return normalizeDegrees(userHeadingDeg - bearing)
    }
}
