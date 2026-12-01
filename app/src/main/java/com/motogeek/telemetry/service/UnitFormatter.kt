package com.motogeek.telemetry.service

import java.util.Locale

enum class DistanceUnit(val code: String, val label: String) {
    KM("KM", "km"),
    MI("MI", "mi");

    companion object {
        fun fromCode(code: String?): DistanceUnit =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: KM
    }
}

enum class SpeedUnit(val code: String, val label: String) {
    KMH("KMH", "km/h"),
    MPH("MPH", "mph");

    companion object {
        fun fromCode(code: String?): SpeedUnit =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: KMH
    }
}

enum class ConsumptionUnit(val code: String, val label: String) {
    L_100KM("L_100KM", "L/100km"),
    KM_L("KM_L", "km/L"),
    MPG("MPG", "MPG");

    companion object {
        fun fromCode(code: String?): ConsumptionUnit =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: L_100KM
    }
}

enum class PressureUnit(val code: String, val label: String) {
    BAR("BAR", "bar"),
    PSI("PSI", "PSI");

    companion object {
        fun fromCode(code: String?): PressureUnit =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: BAR
    }
}

enum class AltitudeUnit(val code: String, val label: String) {
    M("M", "m"),
    FT("FT", "ft");

    companion object {
        fun fromCode(code: String?): AltitudeUnit =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: M
    }
}

enum class TemperatureUnit(val code: String, val label: String) {
    C("C", "°C"),
    F("F", "°F");

    companion object {
        fun fromCode(code: String?): TemperatureUnit =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: C
    }
}

enum class OrientationLockMode(val code: String) {
    AUTO("AUTO"),
    PORTRAIT("PORTRAIT"),
    LANDSCAPE("LANDSCAPE");

    companion object {
        fun fromCode(code: String?): OrientationLockMode =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: AUTO
    }
}

enum class ThemeMode(val code: String) {
    AUTO("AUTO"),
    DAY("DAY"),
    NIGHT("NIGHT");

    companion object {
        fun fromCode(code: String?): ThemeMode =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: NIGHT
    }
}

/**
 * Central UI formatting & unit conversion layer.
 * Database always persists canonical SI / metric values (km, km/h, L, m, °C, PSI/bar).
 */
object UnitFormatter {
    private const val KM_TO_MI = 0.621371
    private const val M_TO_FT = 3.28084
    private const val PSI_PER_BAR = 14.50377
    private const val L100_TO_MPG_US = 235.21458

    fun convertDistanceFromKm(km: Double, unit: DistanceUnit): Double {
        val safe = km.takeIf { it.isFinite() } ?: 0.0
        return if (unit == DistanceUnit.MI) safe * KM_TO_MI else safe
    }

    fun formatDistance(km: Double, unit: DistanceUnit, decimals: Int = 1): String {
        val v = convertDistanceFromKm(km, unit)
        return String.format(Locale.US, "%.${decimals}f %s", v, unit.label)
    }

    fun convertSpeedFromKmh(kmh: Double, unit: SpeedUnit): Double {
        val safe = kmh.takeIf { it.isFinite() } ?: 0.0
        return if (unit == SpeedUnit.MPH) safe * KM_TO_MI else safe
    }

    fun formatSpeed(kmh: Double, unit: SpeedUnit): String {
        val v = convertSpeedFromKmh(kmh, unit)
        return "${v.toInt()} ${unit.label}"
    }

    fun convertConsumptionFromLPer100Km(lPer100Km: Double, unit: ConsumptionUnit): Double {
        val safe = lPer100Km.takeIf { it.isFinite() && it > 0.0 } ?: return 0.0
        return when (unit) {
            ConsumptionUnit.L_100KM -> safe
            ConsumptionUnit.KM_L -> (100.0 / safe).takeIf { it.isFinite() } ?: 0.0
            ConsumptionUnit.MPG -> (L100_TO_MPG_US / safe).takeIf { it.isFinite() } ?: 0.0
        }
    }

    fun formatConsumption(lPer100Km: Double, unit: ConsumptionUnit): String {
        val v = convertConsumptionFromLPer100Km(lPer100Km, unit)
        if (v <= 0.0) return "— ${unit.label}"
        return String.format(Locale.US, "%.1f %s", v, unit.label)
    }

    fun convertPressureFromPsi(psi: Double, unit: PressureUnit): Double {
        val safe = psi.takeIf { it.isFinite() } ?: 0.0
        return if (unit == PressureUnit.BAR) (safe / PSI_PER_BAR).takeIf { it.isFinite() } ?: 0.0 else safe
    }

    fun formatPressureFromPsi(psi: Double, unit: PressureUnit): String {
        val v = convertPressureFromPsi(psi, unit)
        val dec = if (unit == PressureUnit.BAR) 2 else 1
        return String.format(Locale.US, "%.${dec}f %s", v, unit.label)
    }

    fun convertAltitudeFromMeters(meters: Double, unit: AltitudeUnit): Double {
        val safe = meters.takeIf { it.isFinite() } ?: 0.0
        return if (unit == AltitudeUnit.FT) safe * M_TO_FT else safe
    }

    fun formatAltitude(meters: Double, unit: AltitudeUnit): String {
        val v = convertAltitudeFromMeters(meters, unit)
        return "${v.toInt()} ${unit.label}"
    }

    fun convertTempFromCelsius(celsius: Double, unit: TemperatureUnit): Double {
        val safe = celsius.takeIf { it.isFinite() } ?: 0.0
        return if (unit == TemperatureUnit.F) safe * 9.0 / 5.0 + 32.0 else safe
    }

    fun formatTemperature(celsius: Double, unit: TemperatureUnit): String {
        val v = convertTempFromCelsius(celsius, unit)
        return "${v.toInt()}${unit.label}"
    }
}
