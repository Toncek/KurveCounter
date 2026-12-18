package com.motogeek.telemetry.launcher

/**
 * Pure JVM brightness preset and thermal-clamping policy for `dvrLauncher`.
 */
enum class DvrBrightnessPreset(
    val code: String,
    val label: String,
    val targetBrightness: Float
) {
    AUTO("AUTO", "Screen: AUTO", -1f),
    SUN("SUN", "Screen: SUN", 1.0f),
    NIGHT("NIGHT", "Screen: NIGHT", 0.35f)
}

object DvrBrightnessPolicy {
    const val THERMAL_CLAMP_BRIGHTNESS = 0.55f
    const val THERMAL_CLAMP_SOC_C = 80

    fun fromCode(code: String?): DvrBrightnessPreset {
        val norm = code?.trim()?.uppercase()
        return DvrBrightnessPreset.entries.firstOrNull { it.code == norm } ?: DvrBrightnessPreset.AUTO
    }

    fun next(current: DvrBrightnessPreset): DvrBrightnessPreset = when (current) {
        DvrBrightnessPreset.AUTO -> DvrBrightnessPreset.SUN
        DvrBrightnessPreset.SUN -> DvrBrightnessPreset.NIGHT
        DvrBrightnessPreset.NIGHT -> DvrBrightnessPreset.AUTO
    }

    fun resolveLuxTargetBrightness(lux: Float?): Float {
        if (lux == null || !lux.isFinite()) return -1f
        return when {
            lux < 30f -> 0.42f
            lux < 300f -> 0.68f
            lux < 1500f -> 0.85f
            else -> 1.0f
        }
    }

    fun resolveWindowBrightness(
        preset: DvrBrightnessPreset,
        cpuTempStatus: Int,
        socTempC: Int?
    ): Float = applyThermalClamp(preset.targetBrightness, cpuTempStatus, socTempC)

    internal fun applyThermalClamp(
        targetBrightness: Float,
        cpuTempStatus: Int,
        socTempC: Int?
    ): Float {
        val isHot = cpuTempStatus > 0 || (socTempC != null && socTempC >= THERMAL_CLAMP_SOC_C)
        if (!isHot) return targetBrightness
        return if (targetBrightness > 0f) {
            minOf(targetBrightness, THERMAL_CLAMP_BRIGHTNESS)
        } else {
            THERMAL_CLAMP_BRIGHTNESS
        }
    }
}

enum class AmbientLightBand {
    NIGHT,
    DAY
}

/**
 * Hysteresis controller for `Sensor.TYPE_LIGHT` preventing tunnel/overpass flicker via a
 * 40..120 lux deadband and a configurable dwell duration before band transitions.
 */
class AmbientLightHysteresis(
    private val dwellMs: Long = 30_000L
) {
    var currentBand: AmbientLightBand? = null
        private set
    private var pendingBand: AmbientLightBand? = null
    private var pendingSinceMs: Long = 0L

    fun updateBand(lux: Float, nowMs: Long = System.currentTimeMillis()): AmbientLightBand? {
        if (!lux.isFinite()) return currentBand
        val readingBand = when {
            lux < NIGHT_THRESHOLD_LUX -> AmbientLightBand.NIGHT
            lux >= DAY_THRESHOLD_LUX -> AmbientLightBand.DAY
            else -> null
        }
        val active = currentBand
        if (active == null) {
            if (readingBand != null) {
                currentBand = readingBand
            }
            pendingBand = null
            pendingSinceMs = 0L
            return currentBand
        }
        if (readingBand == null || readingBand == active) {
            pendingBand = null
            pendingSinceMs = 0L
            return active
        }
        if (pendingBand != readingBand) {
            pendingBand = readingBand
            pendingSinceMs = nowMs
        }
        if (nowMs - pendingSinceMs >= dwellMs.coerceAtLeast(0L)) {
            currentBand = readingBand
            pendingBand = null
            pendingSinceMs = 0L
        }
        return currentBand
    }

    fun remainingDwellMs(nowMs: Long = System.currentTimeMillis()): Long? {
        if (pendingBand == null) return null
        return (dwellMs.coerceAtLeast(0L) - (nowMs - pendingSinceMs)).coerceAtLeast(1L)
    }

    fun resolveWindowBrightness(
        preset: DvrBrightnessPreset,
        lux: Float?,
        cpuTempStatus: Int,
        socTempC: Int?,
        nowMs: Long = System.currentTimeMillis()
    ): Float {
        if (preset != DvrBrightnessPreset.AUTO) {
            return DvrBrightnessPolicy.resolveWindowBrightness(preset, cpuTempStatus, socTempC)
        }
        if (lux == null || !lux.isFinite()) {
            return DvrBrightnessPolicy.resolveWindowBrightness(DvrBrightnessPreset.AUTO, cpuTempStatus, socTempC)
        }
        val band = updateBand(lux, nowMs)
        val rawLuxBrightness = DvrBrightnessPolicy.resolveLuxTargetBrightness(lux)
        val stabilizedBrightness = when (band) {
            AmbientLightBand.NIGHT -> 0.42f
            AmbientLightBand.DAY -> maxOf(rawLuxBrightness, 0.68f)
            null -> rawLuxBrightness
        }
        return DvrBrightnessPolicy.applyThermalClamp(stabilizedBrightness, cpuTempStatus, socTempC)
    }

    companion object {
        const val NIGHT_THRESHOLD_LUX = 40f
        const val DAY_THRESHOLD_LUX = 120f
    }
}

enum class DvrMapThemeMode(val storageValue: String, val label: String) {
    AUTO("AUTO", "AUTO"),
    DAY("DAY", "DAY"),
    NIGHT("NIGHT", "NIGHT");

    companion object {
        fun fromStorage(value: String?): DvrMapThemeMode {
            val trimmed = value?.trim()
            return entries.firstOrNull { it.storageValue.equals(trimmed, ignoreCase = true) } ?: AUTO
        }
    }
}

/**
 * 5-sample rolling median + asymmetric Schmitt trigger for map day/night switching:
 * - Enter Night (`true`) when median lux < 120f for >= 5,000 ms
 * - Exit to Day (`false`) when median lux > 450f for >= 3,000 ms
 */
class MapDayNightSchmittTrigger(initialNight: Boolean = false) {
    var isNightMap: Boolean = initialNight
        private set

    private val samples = ArrayDeque<Float>(MEDIAN_WINDOW_SIZE)
    private var pendingTargetNight: Boolean? = null
    private var pendingSinceMs: Long = 0L

    fun update(lux: Float, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!lux.isFinite() || lux < 0f) return isNightMap
        if (samples.size >= MEDIAN_WINDOW_SIZE) {
            samples.removeFirst()
        }
        samples.addLast(lux)

        val sorted = samples.sorted()
        val mid = sorted.size / 2
        val medianLux = if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) * 0.5f
        }

        if (!isNightMap) {
            if (medianLux < NIGHT_ENTER_LUX) {
                if (pendingTargetNight != true || nowMs < pendingSinceMs) {
                    pendingTargetNight = true
                    pendingSinceMs = nowMs
                } else if (nowMs - pendingSinceMs >= NIGHT_DWELL_MS) {
                    isNightMap = true
                    pendingTargetNight = null
                    pendingSinceMs = 0L
                }
            } else {
                pendingTargetNight = null
                pendingSinceMs = 0L
            }
        } else {
            if (medianLux > DAY_ENTER_LUX) {
                if (pendingTargetNight != false || nowMs < pendingSinceMs) {
                    pendingTargetNight = false
                    pendingSinceMs = nowMs
                } else if (nowMs - pendingSinceMs >= DAY_DWELL_MS) {
                    isNightMap = false
                    pendingTargetNight = null
                    pendingSinceMs = 0L
                }
            } else {
                pendingTargetNight = null
                pendingSinceMs = 0L
            }
        }

        return isNightMap
    }

    companion object {
        const val MEDIAN_WINDOW_SIZE = 5
        const val NIGHT_ENTER_LUX = 120f
        const val DAY_ENTER_LUX = 450f
        const val NIGHT_DWELL_MS = 5_000L
        const val DAY_DWELL_MS = 3_000L
    }
}
