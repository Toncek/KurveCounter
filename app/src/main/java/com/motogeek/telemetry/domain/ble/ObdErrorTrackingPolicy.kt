package com.motogeek.telemetry.domain.ble

import java.util.Locale
import kotlin.math.abs

data class TrackedObdError(
    val key: String,
    val title: String,
    val details: String,
    val iconKey: String
)

const val REPEAT_COOLDOWN_MS = 15L * 60L * 1000L

/**
 * Tracks active OBD-II faults per motorcycle so DTCs, MIL alerts, overheat, and battery
 * charging faults are logged once on appearance, suppressed while continuously active,
 * and logged again immediately if cleared and later re-triggered.
 */
class ObdErrorTracker(
    private val repeatCooldownMs: Long = REPEAT_COOLDOWN_MS
) {
    private val activeKeysByBike = mutableMapOf<String, MutableSet<String>>()
    private val lastLoggedAtByBike = mutableMapOf<String, MutableMap<String, Long>>()
    private val clearedKeysByBike = mutableMapOf<String, MutableSet<String>>()

    @Synchronized
    fun evaluate(
        bikeId: String,
        bikeOdometerKm: Double,
        obd: BleObd2Reading,
        liveLat: Double? = null,
        liveLon: Double? = null,
        nowMs: Long = System.currentTimeMillis()
    ): List<TrackedObdError> {
        val candidates = buildActiveFaults(
            bikeOdometerKm = bikeOdometerKm,
            obd = obd,
            liveLat = liveLat,
            liveLon = liveLon
        )
        val prevActive = activeKeysByBike[bikeId].orEmpty()
        val currentKeys = candidates.mapTo(linkedSetOf()) { it.key }
        val clearedKeys = clearedKeysByBike.getOrPut(bikeId) { mutableSetOf() }

        for (prevKey in prevActive) {
            if (prevKey !in currentKeys) {
                clearedKeys.add(prevKey)
            }
        }

        val lastLoggedMap = lastLoggedAtByBike.getOrPut(bikeId) { mutableMapOf() }
        val emitted = mutableListOf<TrackedObdError>()
        val seenKeys = mutableSetOf<String>()

        for (err in candidates) {
            if (!seenKeys.add(err.key)) continue
            val isNotPreviouslyActive = err.key !in prevActive
            val lastLoggedAt = lastLoggedMap[err.key]
            val wasCleared = err.key in clearedKeys
            val cooldownSatisfied = lastLoggedAt == null || (nowMs - lastLoggedAt) >= repeatCooldownMs

            if (isNotPreviouslyActive && (cooldownSatisfied || wasCleared)) {
                emitted.add(err)
                lastLoggedMap[err.key] = nowMs
                clearedKeys.remove(err.key)
            }
        }

        activeKeysByBike[bikeId] = currentKeys
        return emitted
    }

    private fun buildActiveFaults(
        bikeOdometerKm: Double,
        obd: BleObd2Reading,
        liveLat: Double?,
        liveLon: Double?
    ): List<TrackedObdError> {
        val faults = mutableListOf<TrackedObdError>()

        obd.storedDtcs.forEach { dtc ->
            faults.add(
                TrackedObdError(
                    key = "DTC:STORED:${dtc.code}",
                    title = "OBD Fault ${dtc.code} (STORED)",
                    details = formatForensicDetails(
                        dtcDescription = dtc.description,
                        bikeOdometerKm = bikeOdometerKm,
                        obd = obd,
                        liveLat = liveLat,
                        liveLon = liveLon
                    ),
                    iconKey = "OBD_ERROR"
                )
            )
        }

        obd.pendingDtcs.forEach { dtc ->
            faults.add(
                TrackedObdError(
                    key = "DTC:PENDING:${dtc.code}",
                    title = "OBD Fault ${dtc.code} (PENDING)",
                    details = formatForensicDetails(
                        dtcDescription = dtc.description,
                        bikeOdometerKm = bikeOdometerKm,
                        obd = obd,
                        liveLat = liveLat,
                        liveLon = liveLon
                    ),
                    iconKey = "OBD_WARN"
                )
            )
        }

        if ((obd.milOn || obd.dtcCount > 0) && obd.storedDtcs.isEmpty() && obd.pendingDtcs.isEmpty()) {
            faults.add(
                TrackedObdError(
                    key = "MIL:ACTIVE",
                    title = "OBD Check Engine MIL (${obd.dtcCount} fault${if (obd.dtcCount == 1) "" else "s"})",
                    details = formatForensicDetails(
                        dtcDescription = null,
                        bikeOdometerKm = bikeOdometerKm,
                        obd = obd,
                        liveLat = liveLat,
                        liveLon = liveLon
                    ),
                    iconKey = "OBD_ERROR"
                )
            )
        }

        if (obd.thermalState == Obd2EngineThermalState.OVERHEAT) {
            faults.add(
                TrackedObdError(
                    key = "THERMAL:OVERHEAT",
                    title = "OBD Engine Overheat (${obd.coolantTempC?.toInt() ?: "--"}°C)",
                    details = formatForensicDetails(
                        dtcDescription = null,
                        bikeOdometerKm = bikeOdometerKm,
                        obd = obd,
                        liveLat = liveLat,
                        liveLon = liveLon
                    ),
                    iconKey = "OBD_ERROR"
                )
            )
        }

        val voltage = obd.batteryVoltageV ?: obd.controlModuleVoltageV
        val fmtV = voltage?.let { String.format(Locale.US, "%.2fV", it) } ?: "--V"

        if (obd.batteryHealth == Obd2BatteryHealth.OVERCHARGE) {
            faults.add(
                TrackedObdError(
                    key = "BATTERY:OVERCHARGE",
                    title = "OBD Battery Overcharge ($fmtV)",
                    details = formatForensicDetails(
                        dtcDescription = null,
                        bikeOdometerKm = bikeOdometerKm,
                        obd = obd,
                        liveLat = liveLat,
                        liveLon = liveLon
                    ),
                    iconKey = "OBD_ERROR"
                )
            )
        }

        if (obd.batteryHealth == Obd2BatteryHealth.CHARGING_LOW ||
            obd.batteryHealth == Obd2BatteryHealth.KEY_ON_CRITICAL
        ) {
            faults.add(
                TrackedObdError(
                    key = "BATTERY:${obd.batteryHealth.name}",
                    title = "OBD Battery Fault ($fmtV, ${obd.batteryHealth.name})",
                    details = formatForensicDetails(
                        dtcDescription = null,
                        bikeOdometerKm = bikeOdometerKm,
                        obd = obd,
                        liveLat = liveLat,
                        liveLon = liveLon
                    ),
                    iconKey = "OBD_WARN"
                )
            )
        }

        return faults
    }

    private fun formatForensicDetails(
        dtcDescription: String?,
        bikeOdometerKm: Double,
        obd: BleObd2Reading,
        liveLat: Double?,
        liveLon: Double?
    ): String {
        val parts = mutableListOf<String>()

        dtcDescription?.takeIf { it.isNotBlank() }?.let { parts.add(it) }

        val odoKm = obd.odometerKm ?: bikeOdometerKm
        if (odoKm.isFinite()) {
            parts.add(String.format(Locale.US, "Odo: %.1f km", odoKm))
        }

        parts.add(obd.engineRpm?.let { "RPM: $it" } ?: "RPM: --")
        parts.add(
            obd.coolantTempC?.let { String.format(Locale.US, "Coolant: %d°C", it.toInt()) }
                ?: "Coolant: --"
        )

        val voltage = obd.batteryVoltageV ?: obd.controlModuleVoltageV
        parts.add(
            voltage?.let { String.format(Locale.US, "Batt: %.2fV", it) }
                ?: "Batt: --"
        )

        parts.add(
            obd.throttlePct?.let { String.format(Locale.US, "TPS: %.0f%%", it) }
                ?: "TPS: --"
        )

        parts.add(obd.ecuSpeedKmh?.let { "Speed: $it km/h" } ?: "Speed: --")

        val adapterProtocol = listOfNotNull(
            obd.adapterName?.takeIf { it.isNotBlank() },
            obd.protocolName?.takeIf { it.isNotBlank() }
        ).joinToString(" / ")
        if (adapterProtocol.isNotBlank()) {
            parts.add("Adapter: $adapterProtocol")
        }

        if (liveLat != null && liveLon != null &&
            liveLat.isFinite() && liveLon.isFinite() &&
            (liveLat != 0.0 || liveLon != 0.0) &&
            abs(liveLat) <= 90.0 && abs(liveLon) <= 180.0
        ) {
            parts.add(String.format(Locale.US, "GPS: %.5f, %.5f", liveLat, liveLon))
        }

        return parts.joinToString(" • ")
    }
}
