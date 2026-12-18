package com.motogeek.telemetry.domain.dsp

import android.location.Location
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 2nd-Order Butterworth Low-Pass Biquad (Direct Form II Transposed).
 * At fs = 100 Hz, fc = 3.5 Hz: ~65 ms group delay, -32.6 dB @ 20 Hz, -70 dB @ 45 Hz.
 */
class BiquadLowPass(fcHz: Double = 3.5, fsHz: Double = 100.0) {
    private val b0: Double
    private val b1: Double
    private val b2: Double
    private val a1: Double
    private val a2: Double
    private var z1 = 0.0
    private var z2 = 0.0
    private var initialized = false

    init {
        val k = tan(PI * fcHz / fsHz)
        val norm = 1.0 / (1.0 + sqrt(2.0) * k + k * k)
        b0 = k * k * norm
        b1 = 2.0 * b0
        b2 = b0
        a1 = 2.0 * (k * k - 1.0) * norm
        a2 = (1.0 - sqrt(2.0) * k + k * k) * norm
    }

    fun filter(x: Double): Double {
        val safeX = if (x.isFinite()) x else 0.0
        if (!initialized) {
            z1 = safeX * (1.0 - b0)
            z2 = safeX * (b2 - a2)
            initialized = true
            return safeX
        }
        val y = b0 * safeX + z1
        z1 = b1 * safeX - a1 * y + z2
        z2 = b2 * safeX - a2 * y
        return y
    }

    fun reset() {
        initialized = false
        z1 = 0.0
        z2 = 0.0
    }
}

/**
 * Decoupled Dual-Channel Gyro-Less Lean Observer.
 * Channel 1: 2-state Constant-Turn-Rate KF on [psi, psiDot] from GNSS bearing.
 * Channel 2: 100 Hz grade-compensated |phi_az| = acos(gEff / azF), output blend ONLY above 12.0 deg.
 */
class DecoupledGyroLessObserver(
    private val tireHalfWidthM: Double = 0.090, // 180/55 rear = 0.090m; 150/70 ADV = 0.075m
    private val cogHeightM: Double = 0.62,
    private val sigmaABase: Double = 1.6,
    fsHz: Double = 100.0
) {
    private companion object {
        const val G = 9.80665
        const val MIN_SPEED_MS = 2.5
    }

    private val azFilter = BiquadLowPass(fcHz = 3.5, fsHz = fsHz)
    private val axFilter = BiquadLowPass(fcHz = 3.5, fsHz = fsHz)

    private var psi = 0.0
    private var psiDot = 0.0
    private var p00 = 0.05
    private var p01 = 0.0
    private var p11 = 0.20
    private var kfInitialized = false

    private var lastSpeedMs = 0.0
    private var lastGnssTimeNs = 0L
    private var smoothedGnssDtSec = 1.0
    private var dvDtGps = 0.0
    private var gradeSinEst = 0.0
    private var prevAzFilt = G

    val currentEffectiveSigmaA: Double
        get() = effectiveSigmaA()

    @Volatile var leanAngleDeg: Double = 0.0
        private set
    @Volatile var lateralG: Double = 0.0
        private set
    @Volatile var estimatedGradePct: Double = 0.0
        private set

    fun onGnssLocation(loc: Location) {
        val speed = if (loc.hasSpeed()) loc.speed.toDouble() else 0.0
        val bearing = if (loc.hasBearing()) loc.bearing.toDouble() else null
        val bearingAcc = if (loc.hasBearingAccuracy()) loc.bearingAccuracyDegrees.toDouble() else null
        onGnssSample(
            speedMs = speed,
            bearingDeg = bearing,
            bearingAccuracyDeg = bearingAcc,
            elapsedRealtimeNanos = loc.elapsedRealtimeNanos
        )
    }

    /** Pure-JVM GNSS update entry point for tests and non-Location callers. */
    fun onGnssSample(
        speedMs: Double,
        bearingDeg: Double?,
        bearingAccuracyDeg: Double?,
        elapsedRealtimeNanos: Long
    ) {
        val speed = speedMs.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val nowNs = elapsedRealtimeNanos

        if (lastGnssTimeNs > 0L && nowNs > lastGnssTimeNs) {
            val dtG = ((nowNs - lastGnssTimeNs) * 1e-9).coerceIn(0.05, 3.0)
            if (dtG in 0.08..2.0) {
                smoothedGnssDtSec = 0.7 * smoothedGnssDtSec + 0.3 * dtG
            }
            dvDtGps = 0.5 * dvDtGps + 0.5 * ((speed - lastSpeedMs) / dtG)
        }
        lastGnssTimeNs = nowNs
        lastSpeedMs = speed

        if (speed < MIN_SPEED_MS || bearingDeg == null || !bearingDeg.isFinite()) {
            psiDot *= 0.70
            return
        }

        val bearingAccDeg = if (bearingAccuracyDeg != null && bearingAccuracyDeg.isFinite()) {
            bearingAccuracyDeg.coerceIn(0.4, 30.0)
        } else {
            (18.0 / speed.coerceAtLeast(3.0)).coerceIn(0.8, 12.0)
        }
        if (bearingAccDeg > 15.0) return

        val psiMeas = Math.toRadians(bearingDeg)
        if (!kfInitialized) {
            psi = psiMeas
            psiDot = 0.0
            kfInitialized = true
            return
        }

        val innov = atan2(sin(psiMeas - psi), cos(psiMeas - psi))
        val rPsi = Math.toRadians(bearingAccDeg).let { it * it }
        val s = p00 + rPsi
        val k0 = p00 / s
        val k1 = p01 / s

        psi = atan2(sin(psi + k0 * innov), cos(psi + k0 * innov))
        psiDot += k1 * innov

        val newP00 = (1.0 - k0) * p00
        val newP01 = (1.0 - k0) * p01
        val newP11 = (p11 - k1 * p01).coerceAtLeast(1e-5)
        p00 = newP00
        p01 = newP01
        p11 = newP11
    }

    /** Call at ~100 Hz with mount-calibrated body accel: axBody forward (+), azBody upward (+g). */
    fun onAccelerometerSample(
        axBody: Double,
        azBody: Double,
        dtSec: Double,
        skipInternalLpf: Boolean = false
    ) {
        val safeAx = axBody.takeIf { it.isFinite() } ?: 0.0
        val safeAz = azBody.takeIf { it.isFinite() } ?: G
        val dt = (dtSec.takeIf { it.isFinite() } ?: 0.01).coerceIn(0.002, 0.05)

        val azF = if (skipInternalLpf) safeAz else azFilter.filter(safeAz)
        val axF = if (skipInternalLpf) safeAx else axFilter.filter(safeAx)

        if (lastSpeedMs > MIN_SPEED_MS) {
            val rawSinTheta = ((axF - dvDtGps) / G).coerceIn(-0.35, 0.35)
            gradeSinEst = 0.985 * gradeSinEst + 0.015 * rawSinTheta
            estimatedGradePct = tan(asin(gradeSinEst)) * 100.0
        }
        val gEff = G * sqrt(1.0 - gradeSinEst * gradeSinEst)

        val dazDt = abs(azF - prevAzFilt) / dt
        prevAzFilt = azF
        val bumpActive = (dazDt > 8.0) || (azF > 2.2 * G)
        val qMult = if (dazDt in 1.5..8.0) 2.5 else 1.0

        if (kfInitialized) {
            psi = atan2(sin(psi + psiDot * dt), cos(psi + psiDot * dt))
            val qScale = (effectiveSigmaA() * qMult).let { it * it }
            val dt2 = dt * dt
            val dt3 = dt2 * dt
            val dt4 = dt2 * dt2
            val newP00 = p00 + 2.0 * dt * p01 + dt2 * p11 + 0.25 * dt4 * qScale
            val newP01 = p01 + dt * p11 + 0.5 * dt3 * qScale
            val newP11 = p11 + dt2 * qScale
            p00 = newP00
            p01 = newP01
            p11 = newP11
        }

        if (lastSpeedMs < MIN_SPEED_MS) {
            leanAngleDeg *= 0.95
            lateralG *= 0.95
            return
        }

        val latG = ((lastSpeedMs * psiDot) / G).takeIf { it.isFinite() } ?: 0.0
        lateralG = latG.coerceIn(-3.0, 3.0)

        val phiKinGps = atan(latG)
        val phiGpsDeg = Math.toDegrees(applyCossalter(phiKinGps))

        if (bumpActive || lastSpeedMs < 4.0) {
            leanAngleDeg = phiGpsDeg
            return
        }

        val phiMagAzDeg = if (azF > gEff * 1.015) {
            val phiKinAz = acos((gEff / azF).coerceIn(0.35, 1.0))
            Math.toDegrees(applyCossalter(phiKinAz))
        } else {
            0.0
        }

        val absGps = abs(phiGpsDeg)
        val sgn = sign(phiGpsDeg)

        leanAngleDeg = when {
            absGps < 12.0 -> phiGpsDeg
            phiMagAzDeg < 8.0 && absGps > 14.0 ->
                sgn * (0.40 * absGps + 0.60 * phiMagAzDeg)
            abs(phiMagAzDeg - absGps) < 15.0 -> {
                val wAz = ((absGps - 12.0) / 14.0).coerceIn(0.0, 0.50)
                sgn * ((1.0 - wAz) * absGps + wAz * phiMagAzDeg)
            }
            else -> phiGpsDeg
        }
    }

    fun reset() {
        azFilter.reset()
        axFilter.reset()
        psi = 0.0
        psiDot = 0.0
        p00 = 0.05
        p01 = 0.0
        p11 = 0.20
        kfInitialized = false
        lastSpeedMs = 0.0
        lastGnssTimeNs = 0L
        smoothedGnssDtSec = 1.0
        dvDtGps = 0.0
        gradeSinEst = 0.0
        prevAzFilt = G
        leanAngleDeg = 0.0
        lateralG = 0.0
        estimatedGradePct = 0.0
    }

    private fun effectiveSigmaA(): Double {
        val hz = 1.0 / smoothedGnssDtSec.coerceIn(0.1, 2.0)
        val scale = 1.0 + ((hz - 1.0) / 4.0).coerceIn(0.0, 1.0)
        return sigmaABase * scale
    }

    private fun applyCossalter(phiKinRad: Double): Double {
        val k = (tireHalfWidthM / (cogHeightM - tireHalfWidthM)).coerceIn(0.0, 0.45)
        return phiKinRad + asin((k * sin(phiKinRad)).coerceIn(-0.99, 0.99))
    }
}
