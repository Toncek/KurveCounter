package com.motogeek.telemetry.domain.dsp

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 100 Hz Fall / Impact Detector:
 * Detects a severe acceleration spike (>= 4.5 G) followed by prolonged stillness
 * (speed < 3 km/h and accel magnitude within 1G +/- 0.25G for >= 15 seconds).
 */
class CrashDetector(
    private val impactThresholdG: Double = 4.5,
    private val stillnessDurationMs: Long = 15_000L,
    private val stillnessToleranceG: Double = 0.25
) {
    private var impactDetectedAtMs: Long? = null
    private var stillnessStartedAtMs: Long? = null
    var isCrashTriggered: Boolean = false
        private set

    fun processSample(
        timestampMs: Long,
        accelX: Double,
        accelY: Double,
        accelZ: Double,
        speedKmh: Double
    ): Boolean {
        if (isCrashTriggered) return true
        val ax = accelX.takeIf { it.isFinite() } ?: 0.0
        val ay = accelY.takeIf { it.isFinite() } ?: 0.0
        val az = accelZ.takeIf { it.isFinite() } ?: 9.80665
        val safeSpeed = speedKmh.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

        val totalG = (sqrt(ax * ax + ay * ay + az * az) / 9.80665)
            .takeIf { it.isFinite() } ?: 1.0

        val impactTime = impactDetectedAtMs
        if (impactTime == null) {
            if (totalG >= impactThresholdG) {
                impactDetectedAtMs = timestampMs
                stillnessStartedAtMs = null
            }
            return false
        }

        // Unconditionally expire stale impact after 60s regardless of speed so a past pothole
        // spike never triggers a false crash when stopping at a traffic light later.
        if (timestampMs < impactTime || timestampMs - impactTime > IMPACT_EXPIRY_MS) {
            reset()
            return false
        }

        val isStill = safeSpeed < 3.0 && abs(totalG - 1.0) <= stillnessToleranceG
        if (isStill) {
            val stillStart = stillnessStartedAtMs ?: timestampMs.also { stillnessStartedAtMs = it }
            if (timestampMs - stillStart >= stillnessDurationMs) {
                isCrashTriggered = true
                return true
            }
        } else {
            stillnessStartedAtMs = null
        }
        return false
    }

    fun reset() {
        impactDetectedAtMs = null
        stillnessStartedAtMs = null
        isCrashTriggered = false
    }

    companion object {
        const val IMPACT_EXPIRY_MS = 60_000L
    }
}
