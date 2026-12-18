package com.motogeek.telemetry.domain.dsp

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Motorcycle lean-angle physics tiers (deviation from 90° upright vertical, a_lat / g = tan(theta)).
 */
enum class LeanAnglePhysicsTier(
    val label: String,
    val minDeg: Double,
    val maxDeg: Double,
    val minLateralG: Double,
    val maxLateralG: Double
) {
    COMMUTER("Commuter", 10.0, 20.0, 0.18, 0.36),
    STREET("Street", 25.0, 35.0, 0.47, 0.70),
    FAST_ROAD("Fast Road", 35.0, 50.0, 0.70, 1.19),
    CLUB_RACER("Club Racer", 50.0, 60.0, 1.19, 1.73),
    MOTOGP("MotoGP", 60.0, 65.0, 1.73, 2.14)
}

/**
 * Physics-based lean-angle plausibility policy, historical spike sanitizer, and consistent formatting.
 *
 * All lean angles represent deviation from 90° upright vertical:
 * - Negative values denote left lean (formatted as `36°L`)
 * - Positive values denote right lean (formatted as `20°R`)
 */
object LeanAngleFilterPolicy {
    /** ~1.28 g — allows full fast-road/track-day street tires up to 50° + margin while rejecting 54°–70° glitches. */
    const val MAX_PLAUSIBLE_STREET_LEAN_DEG = 52.0

    /** ~1.73 g — club racer on slicks. */
    const val MAX_PLAUSIBLE_TRACK_LEAN_DEG = 60.0

    /** ~2.14 g — MotoGP physical limit; anything above is physically impossible spike/drop. */
    const val ABSOLUTE_HARD_CEILING_DEG = 65.0

    /** Ignore parking, kickstand, and walking-speed tilt. */
    const val MIN_PEAK_SPEED_KMH = 15.0

    /** Lean peak must be sustained across this window so single-frame spikes never latch. */
    const val PEAK_SUSTAIN_WINDOW_MS = 400L

    /** Minimum lean magnitude above which grade-compensated vertical-G consistency gating applies. */
    const val VERTICAL_G_GATE_MIN_LEAN_DEG = 18.0

    /** Vertical jerk threshold (m/s^3) above which pothole transients bypass vertical-G gating. */
    const val VERTICAL_G_MAX_JERK_MPS3 = 8.0

    /** Allowed excess of expected tan(theta_kin) over vertical-G lateral equivalent before clamping/rejection. */
    const val VERTICAL_G_TOLERANCE = 0.35

    /** Approximate DL650 Cossalter ratio (lean_deg / phi_kin_deg) for vertical-G consistency checks. */
    const val COSSALTER_APPROX_DIVISOR = 1.124

    /** Body-frame lateral acceleration anomaly threshold (g) for mounting/crash metadata flagging only. */
    const val LATERAL_ANOMALY_THRESHOLD_G = 0.35

    fun maxPlausibleLeanDeg(profileCode: String? = null): Double {
        val normalized = profileCode?.trim()?.uppercase().orEmpty()
        return if (normalized.contains("TRACK") || normalized.contains("RACE")) {
            MAX_PLAUSIBLE_TRACK_LEAN_DEG
        } else {
            MAX_PLAUSIBLE_STREET_LEAN_DEG
        }
    }

    /** Grade-compensated vertical-G lateral equivalent: sqrt(max(0, (azFilt / gEff)^2 - 1)). */
    fun computeVerticalLateralG(azFilt: Double, gEff: Double = 9.80665): Double {
        if (!azFilt.isFinite() || !gEff.isFinite() || gEff <= 0.0) return 0.0
        val ratio = azFilt / gEff
        return sqrt(max(0.0, ratio * ratio - 1.0))
    }

    /** Mounting/crash metadata flag only: |a_y_body| > 0.35 g; never rejects coordinated turns. */
    fun isLateralAnomaly(ayBodyG: Double): Boolean =
        ayBodyG.isFinite() && abs(ayBodyG) > LATERAL_ANOMALY_THRESHOLD_G

    fun clampLiveLeanDeg(
        rawDeg: Double,
        profileCode: String? = null,
        azFilt: Double? = null,
        gEff: Double = 9.80665,
        verticalJerk: Double = 0.0
    ): Double {
        if (!rawDeg.isFinite()) return 0.0
        val maxPlausible = maxPlausibleLeanDeg(profileCode)
        var clamped = rawDeg.coerceIn(-maxPlausible, maxPlausible)
        if (azFilt != null && azFilt.isFinite() && gEff.isFinite() && gEff > 0.0 &&
            verticalJerk.isFinite() && verticalJerk < VERTICAL_G_MAX_JERK_MPS3 &&
            abs(clamped) > VERTICAL_G_GATE_MIN_LEAN_DEG
        ) {
            val vertLatG = computeVerticalLateralG(azFilt, gEff)
            val expectedTan = tan(Math.toRadians(abs(clamped) / COSSALTER_APPROX_DIVISOR))
            if (expectedTan - vertLatG > VERTICAL_G_TOLERANCE) {
                val maxConsistentDeg = Math.toDegrees(atan(vertLatG + VERTICAL_G_TOLERANCE)) * COSSALTER_APPROX_DIVISOR
                clamped = clamped.coerceIn(-maxConsistentDeg, maxConsistentDeg)
            }
        }
        return clamped
    }

    fun isPlausiblePeakSample(
        absLeanDeg: Double,
        speedKmh: Double,
        absLateralG: Double = 0.0,
        profileCode: String? = null,
        azFilt: Double? = null,
        gEff: Double = 9.80665,
        verticalJerk: Double = 0.0
    ): Boolean {
        if (!absLeanDeg.isFinite() || !speedKmh.isFinite() || !absLateralG.isFinite()) return false
        if (speedKmh < MIN_PEAK_SPEED_KMH) return false
        if (absLateralG < 0.0) return false
        if (absLeanDeg !in 0.5..maxPlausibleLeanDeg(profileCode)) return false

        // Grade-compensated vertical-G consistency gate (coordinated turns preserve az_filt / g_eff = 1 / cos(phi_kin)).
        if (azFilt != null && azFilt.isFinite() && gEff.isFinite() && gEff > 0.0 &&
            verticalJerk.isFinite() && verticalJerk < VERTICAL_G_MAX_JERK_MPS3 &&
            absLeanDeg > VERTICAL_G_GATE_MIN_LEAN_DEG
        ) {
            val vertLatG = computeVerticalLateralG(azFilt, gEff)
            val expectedTan = tan(Math.toRadians(absLeanDeg / COSSALTER_APPROX_DIVISOR))
            if (expectedTan - vertLatG > VERTICAL_G_TOLERANCE) return false
        }
        return true
    }

    fun sanitizeHistoricalPeakDeg(rawPeakDeg: Double, profileCode: String? = null): Double? {
        if (!rawPeakDeg.isFinite()) return null
        val maxPlausible = maxPlausibleLeanDeg(profileCode)
        return if (rawPeakDeg in 0.0..maxPlausible) rawPeakDeg else null
    }

    fun selectPlausibleHistoricalPeak(values: Iterable<Double>, profileCode: String? = null): Double {
        return values.mapNotNull { sanitizeHistoricalPeakDeg(it, profileCode) }.maxOrNull() ?: 0.0
    }

    fun formatSignedLean(signedDeg: Double): String {
        if (!signedDeg.isFinite()) return "0°"
        val rounded = abs(signedDeg).roundToInt()
        return when {
            rounded == 0 -> "0°"
            signedDeg < 0.0 -> "${rounded}°L"
            else -> "${rounded}°R"
        }
    }

    fun formatPeakLeft(leftDeg: Double): String {
        val rounded = if (leftDeg.isFinite()) leftDeg.roundToInt().coerceAtLeast(0) else 0
        return "${rounded}°L"
    }

    fun formatPeakRight(rightDeg: Double): String {
        val rounded = if (rightDeg.isFinite()) rightDeg.roundToInt().coerceAtLeast(0) else 0
        return "${rounded}°R"
    }

    fun formatPeakPair(leftDeg: Double, rightDeg: Double): String {
        return "${formatPeakLeft(leftDeg)} / ${formatPeakRight(rightDeg)}"
    }

    fun classifyLeanTierLabel(absDeg: Double): String {
        if (!absDeg.isFinite() || absDeg < LeanAnglePhysicsTier.COMMUTER.minDeg) return "Upright"
        return when {
            absDeg < LeanAnglePhysicsTier.STREET.minDeg -> LeanAnglePhysicsTier.COMMUTER.label
            absDeg < LeanAnglePhysicsTier.FAST_ROAD.minDeg -> LeanAnglePhysicsTier.STREET.label
            absDeg < LeanAnglePhysicsTier.CLUB_RACER.minDeg -> LeanAnglePhysicsTier.FAST_ROAD.label
            absDeg < LeanAnglePhysicsTier.MOTOGP.minDeg -> LeanAnglePhysicsTier.CLUB_RACER.label
            else -> LeanAnglePhysicsTier.MOTOGP.label
        }
    }
}

/**
 * Tracks left/right peak lean angles while requiring sustained lean across [windowMs]
 * so single-frame bumps, drops, or gyro-drift spikes cannot latch permanent ride peaks.
 */
class SustainedPeakLeanTracker(
    private val windowMs: Long = LeanAngleFilterPolicy.PEAK_SUSTAIN_WINDOW_MS
) {
    private val buffer = ArrayDeque<Pair<Long, Double>>()

    var peakLeftDeg: Double = 0.0
        private set

    var peakRightDeg: Double = 0.0
        private set

    fun recordSample(
        timestampMs: Long,
        signedLeanDeg: Double,
        speedKmh: Double,
        absLateralG: Double = 0.0,
        profileCode: String? = null,
        azFilt: Double? = null,
        gEff: Double = 9.80665,
        verticalJerk: Double = 0.0
    ): Pair<Double, Double> {
        if (!LeanAngleFilterPolicy.isPlausiblePeakSample(
                absLeanDeg = abs(signedLeanDeg),
                speedKmh = speedKmh,
                absLateralG = absLateralG,
                profileCode = profileCode,
                azFilt = azFilt,
                gEff = gEff,
                verticalJerk = verticalJerk
            )
        ) {
            buffer.clear()
            return peakLeftDeg to peakRightDeg
        }

        if (buffer.isNotEmpty() && timestampMs < buffer.last().first) {
            buffer.clear()
        }

        buffer.addLast(timestampMs to signedLeanDeg)
        val cutoffMs = timestampMs - windowMs
        while (buffer.isNotEmpty() && buffer.first().first < cutoffMs) {
            buffer.removeFirst()
        }

        val minSpanMs = (windowMs * 0.75).toLong()
        if (buffer.size >= 2 && (buffer.last().first - buffer.first().first) >= minSpanMs) {
            val allLeft = buffer.all { it.second < 0.0 }
            val allRight = buffer.all { it.second > 0.0 }
            if (allLeft || allRight) {
                val sustainedMag = buffer.minOf { abs(it.second) }
                if (allLeft) {
                    peakLeftDeg = max(peakLeftDeg, sustainedMag)
                } else {
                    peakRightDeg = max(peakRightDeg, sustainedMag)
                }
            }
        }

        return peakLeftDeg to peakRightDeg
    }

    fun reset() {
        buffer.clear()
        peakLeftDeg = 0.0
        peakRightDeg = 0.0
    }
}
