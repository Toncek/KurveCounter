package com.motogeek.telemetry.domain.ble

import java.util.Locale
import java.util.UUID
import kotlin.math.abs

enum class Obd2ConnectionState {
    DISCONNECTED,
    CONNECTING,
    INITIALIZING,
    CONNECTED,
    PAUSED,
    ERROR
}

enum class Obd2TransportMode(val code: String, val label: String) {
    AUTO("AUTO", "AUTO (BLE 1st)"),
    BLE_ONLY("BLE_ONLY", "BLE ONLY"),
    SPP_ONLY("SPP_ONLY", "CLASSIC SPP");

    companion object {
        fun fromCode(code: String?): Obd2TransportMode =
            entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: AUTO
    }
}

enum class Obd2BatteryHealth {
    UNKNOWN,
    CHARGING_OK,
    KEY_ON_OK,
    KEY_ON_LOW,
    KEY_ON_CRITICAL,
    CHARGING_LOW,
    OVERCHARGE
}

enum class Obd2EngineThermalState {
    UNKNOWN,
    COLD,
    WARMING,
    OPTIMAL,
    HOT,
    OVERHEAT
}

enum class Obd2ShiftLightLevel {
    OFF,
    PRE_SHIFT,
    SHIFT,
    REDLINE
}

data class Obd2DtcCode(
    val code: String,
    val isPending: Boolean = false,
    val description: String
)

data class Obd2MilStatus(
    val milOn: Boolean,
    val dtcCount: Int
)

/**
 * Pure Kotlin ELM327 / Vgate vLinker OBD-II protocol parsers, adapter classification,
 * DTC dictionary, and V-Strom 650 gear/battery intelligence.
 */
object Obd2Protocol {
    val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    const val VLINKER_BLE_SERVICE_PREFIX = "e7810a71"

    val INIT_COMMANDS: List<String> = listOf(
        "ATZ",
        "ATE0",
        "ATL0",
        "ATS0",
        "ATH0",
        "ATAT1",
        "ATST64"
    )

    val SUZUKI_SDS_INIT_COMMANDS: List<String> = listOf(
        "ATSP5",
        "ATSH8112F1",
        "ATWM8112F13E",
        "ATFI"
    )

    private val OBD_ADAPTER_KEYWORDS = listOf(
        "vlink",
        "v-link",
        "vlinker",
        "vgate",
        "obd",
        "elm327",
        "veepeak",
        "icar",
        "konnwei",
        "carista",
        "obdlink",
        "bafx"
    )

    private val NOISE_REGEX = Regex(
        pattern = "(?:SEARCHING\\.{0,3}|BUS\\s*INIT(?:\\s*[:.]*\\s*(?:OK|ERROR))?\\.{0,3}|UNABLE\\s+TO\\s+CONNECT|NO\\s+DATA|STOPPED|\\bERROR\\b|\\?)",
        option = RegexOption.IGNORE_CASE
    )
    private val ISOTP_PREFIX_REGEX = Regex("^\\s*(?:[0-9A-Fa-f]{2,8}\\s+)?([0-9A-Fa-f]{1,2}):\\s*(.*)$")
    private val HEX_TOKEN_SHORT_REGEX = Regex("^[0-9A-Fa-f]{1,2}$")
    private val HEX_TOKEN_EVEN_REGEX = Regex("^[0-9A-Fa-f]+$")
    private val VOLTAGE_REGEX = Regex("(\\d{1,2}(?:[.,]\\d{1,2})?)\\s*V", RegexOption.IGNORE_CASE)
    private val ISOTP_LENGTH_LINE_REGEX = Regex("^[0-9A-Fa-f]{3}$")

    private val DL650_GEAR_RATIOS: List<Pair<String, Double>> = listOf(
        "1" to 133.0,
        "2" to 96.0,
        "3" to 75.0,
        "4" to 61.0,
        "5" to 52.0,
        "6" to 46.0
    )
    private const val DL650_GEAR_TOLERANCE = 0.13

    private val DTC_DICTIONARY: Map<String, String> = mapOf(
        "P0105" to "Manifold Absolute Pressure (MAP) / Barometric Circuit",
        "P0106" to "MAP / Barometric Circuit Range/Performance",
        "P0107" to "MAP / Barometric Circuit Low Input",
        "P0108" to "MAP / Barometric Circuit High Input",
        "P0109" to "MAP / Barometric Circuit Intermittent",
        "P0110" to "Intake Air Temperature (IAT) Sensor 1 Circuit",
        "P0111" to "Intake Air Temperature (IAT) Sensor 1 Range/Performance",
        "P0112" to "Intake Air Temperature (IAT) Sensor 1 Low Input",
        "P0113" to "Intake Air Temperature (IAT) Sensor 1 High Input",
        "P0114" to "Intake Air Temperature (IAT) Sensor 1 Intermittent",
        "P0115" to "Engine Coolant Temperature (ECT) Sensor 1 Circuit",
        "P0116" to "Engine Coolant Temperature (ECT) Sensor 1 Range/Performance",
        "P0117" to "Engine Coolant Temperature (ECT) Sensor 1 Low Input",
        "P0118" to "Engine Coolant Temperature (ECT) Sensor 1 High Input",
        "P0119" to "Engine Coolant Temperature (ECT) Sensor 1 Intermittent",
        "P0120" to "Throttle Position Sensor (TPS) A Circuit",
        "P0121" to "Throttle Position Sensor (TPS) A Range/Performance",
        "P0122" to "Throttle Position Sensor (TPS) A Low Input",
        "P0123" to "Throttle Position Sensor (TPS) A High Input",
        "P0130" to "O2 Sensor Circuit (Bank 1 Sensor 1)",
        "P0131" to "O2 Sensor Circuit Low Voltage (Bank 1 Sensor 1)",
        "P0132" to "O2 Sensor Circuit High Voltage (Bank 1 Sensor 1)",
        "P0133" to "O2 Sensor Circuit Slow Response (Bank 1 Sensor 1)",
        "P0134" to "O2 Sensor Circuit No Activity Detected (Bank 1 Sensor 1)",
        "P0135" to "O2 Sensor Heater Circuit (Bank 1 Sensor 1)",
        "P0136" to "O2 Sensor Circuit (Bank 1 Sensor 2)",
        "P0137" to "O2 Sensor Circuit Low Voltage (Bank 1 Sensor 2)",
        "P0138" to "O2 Sensor Circuit High Voltage (Bank 1 Sensor 2)",
        "P0139" to "O2 Sensor Circuit Slow Response (Bank 1 Sensor 2)",
        "P0140" to "O2 Sensor Circuit No Activity Detected (Bank 1 Sensor 2)",
        "P0141" to "O2 Sensor Heater Circuit (Bank 1 Sensor 2)",
        "P0171" to "System Too Lean (Bank 1)",
        "P0172" to "System Too Rich (Bank 1)",
        "P0201" to "Injector Circuit / Open - Cylinder 1",
        "P0202" to "Injector Circuit / Open - Cylinder 2",
        "P0300" to "Random / Multiple Cylinder Misfire Detected",
        "P0301" to "Cylinder 1 Misfire Detected",
        "P0302" to "Cylinder 2 Misfire Detected",
        "P0335" to "Crankshaft Position (CKP) Sensor A Circuit",
        "P0340" to "Camshaft Position (CMP) Sensor A Circuit",
        "P0351" to "Ignition Coil A Primary/Secondary Circuit",
        "P0352" to "Ignition Coil B Primary/Secondary Circuit",
        "P0500" to "Vehicle Speed Sensor (VSS) A",
        "P0505" to "Idle Air Control (IAC) System",
        "P0560" to "System Voltage Malfunction",
        "P0561" to "System Voltage Unstable",
        "P0562" to "System Voltage Low",
        "P0563" to "System Voltage High",
        "P1650" to "Suzuki ECM / Immobilizer / Ignition Signal Fault",
        "P1654" to "Suzuki Secondary Throttle Valve Actuator (STVA) Circuit",
        "P1655" to "Suzuki Secondary Throttle Valve Position Sensor (STPS) Circuit",
        "C0035" to "Front Wheel Speed Sensor (ABS) Circuit",
        "C0040" to "Rear Wheel Speed Sensor (ABS) / Brake Switch Circuit",
        "U0100" to "Lost Communication With ECM / PCM"
    )

    fun isObdAdapterName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val lower = name.lowercase(Locale.US)
        return OBD_ADAPTER_KEYWORDS.any { lower.contains(it) }
    }

    val BLE_OBD_SERVICE_PREFIXES: List<String> = listOf(
        "000018f0",
        "0000fff0",
        "0000ffe0",
        VLINKER_BLE_SERVICE_PREFIX
    )

    fun isObdBleServiceUuid(uuidString: String?): Boolean {
        if (uuidString.isNullOrBlank()) return false
        val lower = uuidString.lowercase(Locale.US)
        return BLE_OBD_SERVICE_PREFIXES.any { lower.startsWith(it) }
    }

    fun isBleHintAdapterName(name: String?): Boolean {
        if (!isObdAdapterName(name)) return false
        val lower = name!!.lowercase(Locale.US)
        return lower.contains("ios-vlink") ||
            lower.contains("-ios") ||
            lower.contains("ble") ||
            lower.contains("ios")
    }

    fun isClassicHintAdapterName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val lower = name.lowercase(Locale.US)
        return lower.contains("android-vlink") || lower.contains("-android")
    }

    fun selectPreferredSppDeviceScore(
        name: String?,
        isBleOnlyDeviceType: Boolean,
        isPreferredAddress: Boolean
    ): Int? {
        if (isBleOnlyDeviceType || !isObdAdapterName(name)) return null
        return adapterPriority(name) +
            (if (isPreferredAddress) 1_000 else 0) +
            (if (isClassicHintAdapterName(name)) 50 else 0) -
            (if (isBleHintAdapterName(name)) 40 else 0)
    }

    fun selectPreferredBleDeviceScore(
        name: String?,
        serviceUuids: Collection<String>,
        isPreferredAddress: Boolean
    ): Int? {
        val matchesService = serviceUuids.any { isObdBleServiceUuid(it) }
        if (!isObdAdapterName(name) && !matchesService) return null
        return (if (isPreferredAddress) 1_000 else 0) +
            adapterPriority(name) +
            (if (matchesService) 80 else 0) +
            (if (isBleHintAdapterName(name)) 60 else 0) -
            (if (isClassicHintAdapterName(name)) 30 else 0)
    }

    fun resolveObdPollingIntervalsMs(
        isA2dpAudioActive: Boolean,
        isClassicSpp: Boolean
    ): Pair<Long, Long> {
        return if (isClassicSpp && isA2dpAudioActive) {
            450L to 45L
        } else {
            180L to 0L
        }
    }

    fun adapterPriority(name: String?): Int {
        if (name.isNullOrBlank()) return 0
        val lower = name.lowercase(Locale.US)
        return when {
            lower.contains("vlink") || lower.contains("v-link") ||
                lower.contains("vlinker") || lower.contains("vgate") -> 100
            lower.contains("obdlink") -> 80
            isObdAdapterName(lower) -> 50
            else -> 0
        }
    }

    fun normalizeHexPayload(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return raw.split('\r', '\n', '>')
            .asSequence()
            .map { line ->
                NOISE_REGEX.replace(line, " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
            }
            .filter { it.isNotEmpty() }
            .toList()
    }

    fun extractHexBytes(line: String): List<Int> {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return emptyList()
        val match = ISOTP_PREFIX_REGEX.matchEntire(trimmed)
        val payload = (match?.groupValues?.get(2) ?: trimmed).trim()
        if (payload.isEmpty()) return emptyList()

        val tokens = payload.split(Regex("\\s+"))
        return when {
            tokens.all { HEX_TOKEN_SHORT_REGEX.matches(it) } -> {
                tokens.map { it.toInt(16) }
            }
            tokens.all { HEX_TOKEN_EVEN_REGEX.matches(it) && it.length % 2 == 0 } -> {
                tokens.flatMap { token -> token.chunked(2).map { it.toInt(16) } }
            }
            else -> emptyList()
        }
    }

    fun parseSupportedPids(rawResponse: String, basePid: Int): Set<Int> {
        val expectedBase = basePid and 0xFF
        val supported = linkedSetOf<Int>()
        for (line in normalizeHexPayload(rawResponse)) {
            val bytes = extractHexBytes(line)
            if (bytes.size >= 6 && bytes[0] == 0x41 && bytes[1] == expectedBase) {
                for (byteIdx in 0..3) {
                    val value = bytes[2 + byteIdx]
                    for (bit in 7 downTo 0) {
                        if ((value and (1 shl bit)) != 0) {
                            val pid = expectedBase + (byteIdx * 8) + (8 - bit)
                            supported.add(pid)
                        }
                    }
                }
            }
        }
        return supported
    }

    fun parseMilStatus(rawResponse: String): Obd2MilStatus? {
        for (line in normalizeHexPayload(rawResponse)) {
            val bytes = extractHexBytes(line)
            if (bytes.size >= 3 && bytes[0] == 0x41 && bytes[1] == 0x01) {
                val byteA = bytes[2]
                return Obd2MilStatus(
                    milOn = (byteA and 0x80) != 0,
                    dtcCount = byteA and 0x7F
                )
            }
        }
        return null
    }

    fun parseMode01Reading(rawResponse: String): BleObd2Reading? {
        var coolantTempC: Double? = null
        var engineRpm: Int? = null
        var throttlePct: Double? = null
        var engineLoadPct: Double? = null
        var ecuSpeedKmh: Int? = null
        var intakeAirTempC: Double? = null
        var intakeMapKpa: Int? = null
        var timingAdvanceDeg: Double? = null
        var stftPct: Double? = null
        var ltftPct: Double? = null
        var fuelLevelPct: Double? = null
        var baroKpa: Int? = null
        var controlModuleVoltageV: Double? = null
        var engineRuntimeSec: Int? = null
        var distanceWithMilKm: Int? = null
        var distanceSinceClearKm: Int? = null
        var odometerKm: Double? = null
        var fuelSystemStatus: String? = null
        var o2SensorVoltageV: Double? = null
        var o2SensorStftPct: Double? = null
        var milOn = false
        var dtcCount = 0
        var hasRecognizedPid = false

        for (line in normalizeHexPayload(rawResponse)) {
            val bytes = extractHexBytes(line)
            if (bytes.size < 3 || bytes[0] != 0x41) continue
            val a = bytes[2]
            when (bytes[1]) {
                0x01 -> {
                    milOn = (a and 0x80) != 0
                    dtcCount = a and 0x7F
                    hasRecognizedPid = true
                }
                0x03 -> {
                    fuelSystemStatus = when (a) {
                        0x01 -> "OPEN"
                        0x02 -> "CLOSED"
                        0x04 -> "OPEN-LOAD"
                        0x08 -> "OPEN-FAULT"
                        0x10 -> "CLSD-FAULT"
                        else -> null
                    }
                    hasRecognizedPid = true
                }
                0x04 -> {
                    engineLoadPct = a * 100.0 / 255.0
                    hasRecognizedPid = true
                }
                0x05 -> {
                    coolantTempC = (a - 40).toDouble()
                    hasRecognizedPid = true
                }
                0x06 -> {
                    stftPct = (a - 128) * 100.0 / 128.0
                    hasRecognizedPid = true
                }
                0x07 -> {
                    ltftPct = (a - 128) * 100.0 / 128.0
                    hasRecognizedPid = true
                }
                0x0B -> {
                    intakeMapKpa = a
                    hasRecognizedPid = true
                }
                0x0C -> {
                    if (bytes.size >= 4) {
                        engineRpm = ((a * 256) + bytes[3]) / 4
                        hasRecognizedPid = true
                    }
                }
                0x0D -> {
                    ecuSpeedKmh = a
                    hasRecognizedPid = true
                }
                0x0E -> {
                    timingAdvanceDeg = (a / 2.0) - 64.0
                    hasRecognizedPid = true
                }
                0x0F -> {
                    intakeAirTempC = (a - 40).toDouble()
                    hasRecognizedPid = true
                }
                0x11 -> {
                    throttlePct = a * 100.0 / 255.0
                    hasRecognizedPid = true
                }
                0x14 -> {
                    if (bytes.size >= 4) {
                        val b = bytes[3]
                        o2SensorVoltageV = a / 200.0
                        o2SensorStftPct = if (b == 0xFF) null else (b - 128) * 100.0 / 128.0
                        hasRecognizedPid = true
                    }
                }
                0x1F -> {
                    if (bytes.size >= 4) {
                        engineRuntimeSec = (a * 256) + bytes[3]
                        hasRecognizedPid = true
                    }
                }
                0x21 -> {
                    if (bytes.size >= 4) {
                        distanceWithMilKm = (a * 256) + bytes[3]
                        hasRecognizedPid = true
                    }
                }
                0x2F -> {
                    fuelLevelPct = a * 100.0 / 255.0
                    hasRecognizedPid = true
                }
                0x31 -> {
                    if (bytes.size >= 4) {
                        distanceSinceClearKm = (a * 256) + bytes[3]
                        hasRecognizedPid = true
                    }
                }
                0x33 -> {
                    baroKpa = a
                    hasRecognizedPid = true
                }
                0x42 -> {
                    if (bytes.size >= 4) {
                        controlModuleVoltageV = ((a * 256) + bytes[3]) / 1000.0
                        hasRecognizedPid = true
                    }
                }
                0xA6 -> {
                    if (bytes.size >= 6) {
                        val raw = ((bytes[2].toLong() and 0xFF) shl 24) or
                            ((bytes[3].toLong() and 0xFF) shl 16) or
                            ((bytes[4].toLong() and 0xFF) shl 8) or
                            (bytes[5].toLong() and 0xFF)
                        if (raw > 0L && raw != 0xFFFFFFFFL) {
                            val km = raw / 10.0
                            if (km > 0.0 && km <= 1_000_000.0) {
                                odometerKm = km
                                hasRecognizedPid = true
                            }
                        }
                    }
                }
            }
        }

        if (!hasRecognizedPid) return null
        return BleObd2Reading(
            coolantTempC = coolantTempC,
            engineRpm = engineRpm,
            throttlePct = throttlePct,
            engineLoadPct = engineLoadPct,
            ecuSpeedKmh = ecuSpeedKmh,
            intakeAirTempC = intakeAirTempC,
            intakeMapKpa = intakeMapKpa,
            timingAdvanceDeg = timingAdvanceDeg,
            stftPct = stftPct,
            ltftPct = ltftPct,
            fuelLevelPct = fuelLevelPct,
            baroKpa = baroKpa,
            controlModuleVoltageV = controlModuleVoltageV,
            engineRuntimeSec = engineRuntimeSec,
            distanceWithMilKm = distanceWithMilKm,
            distanceSinceClearKm = distanceSinceClearKm,
            odometerKm = odometerKm,
            fuelSystemStatus = fuelSystemStatus,
            o2SensorVoltageV = o2SensorVoltageV,
            o2SensorStftPct = o2SensorStftPct,
            milOn = milOn,
            dtcCount = dtcCount
        )
    }

    fun parseSuzukiSds2108Frame(rawResponse: String): BleObd2Reading? {
        val allBytes = normalizeHexPayload(rawResponse).flatMap { extractHexBytes(it) }
        val startIdx = (0 until allBytes.size - 1).firstOrNull { idx ->
            allBytes[idx] == 0x61 && allBytes[idx + 1] == 0x08
        } ?: return null
        if (allBytes.size - startIdx < 27) return null

        val b = allBytes.subList(startIdx, allBytes.size)
        val speedKmh = (b[16] * 2).takeIf { it in 0..320 }
        val rpm = ((((b[17] shl 8) or b[18]) * 100) / 256).coerceIn(0, 16_000)
        val throttlePct = (((b[19] - 55).coerceAtLeast(0)) * 100.0 / 170.0).coerceIn(0.0, 100.0)
        val intakeMapKpa = (b[20] * 133.322 / 255.0).toInt()
        val coolantTempC = ((b[21] - 48) * 0.625).takeIf { it in -30.0..150.0 }
        val intakeAirTempC = ((b[22] - 48) * 0.625).takeIf { it in -30.0..120.0 }
        val baroKpa = (b[23] * 133.322 / 255.0).toInt().takeIf { it > 40 }
        val batteryVoltageV = (b[24] / 12.7).takeIf { it in 5.0..20.0 }
        val gear = if (b.size > 26) {
            when (val g = b[26] and 0x07) {
                0 -> "N"
                in 1..6 -> g.toString()
                else -> null
            }
        } else {
            null
        }

        return BleObd2Reading(
            coolantTempC = coolantTempC,
            batteryVoltageV = batteryVoltageV,
            engineRpm = rpm,
            throttlePct = throttlePct,
            ecuSpeedKmh = speedKmh,
            estimatedGear = gear,
            intakeAirTempC = intakeAirTempC,
            intakeMapKpa = intakeMapKpa,
            baroKpa = baroKpa
        )
    }

    fun parseBatteryVoltage(rawResponse: String): Double? {
        for (line in normalizeHexPayload(rawResponse)) {
            val match = VOLTAGE_REGEX.find(line) ?: continue
            val value = match.groupValues[1].replace(',', '.').toDoubleOrNull()
            if (value != null && value.isFinite() && value in 5.0..20.0) {
                return value
            }
        }
        return null
    }

    private data class AssembledFrame(
        val bytes: MutableList<Int> = mutableListOf(),
        var isIsoTp: Boolean = false
    )

    fun parseDtcResponse(rawResponse: String, isPending: Boolean): List<Obd2DtcCode> {
        val expectedMode = if (isPending) 0x47 else 0x43
        val frames = mutableListOf<AssembledFrame>()
        var pendingIsoTpFlag = false

        for (line in normalizeHexPayload(rawResponse)) {
            if (ISOTP_LENGTH_LINE_REGEX.matches(line)) {
                pendingIsoTpFlag = true
                continue
            }
            val isoMatch = ISOTP_PREFIX_REGEX.matchEntire(line)
            val bytes = extractHexBytes(line)
            if (bytes.isEmpty()) continue

            if (isoMatch != null) {
                val frameIndex = isoMatch.groupValues[1].toIntOrNull(16) ?: 0
                if (frameIndex == 0) {
                    if (bytes[0] == expectedMode) {
                        frames.add(AssembledFrame(bytes.toMutableList(), isIsoTp = true))
                    }
                    pendingIsoTpFlag = false
                } else if (frames.isNotEmpty()) {
                    frames.last().bytes.addAll(bytes)
                    frames.last().isIsoTp = true
                }
            } else if (bytes[0] == expectedMode) {
                frames.add(AssembledFrame(bytes.toMutableList(), isIsoTp = pendingIsoTpFlag))
                pendingIsoTpFlag = false
            }
        }

        val dtcByCode = linkedMapOf<String, Obd2DtcCode>()
        for (frame in frames) {
            if (frame.bytes.size < 2 || frame.bytes[0] != expectedMode) continue
            val payload = frame.bytes.subList(1, frame.bytes.size)
            val hasCountPrefix = frame.isIsoTp || (payload.size % 2 == 1)

            val startIdx: Int
            val maxPairs: Int
            if (hasCountPrefix) {
                val count = payload[0]
                if (count <= 0) continue
                startIdx = 1
                maxPairs = minOf(count, (payload.size - 1) / 2)
            } else {
                startIdx = 0
                maxPairs = payload.size / 2
            }

            for (pairIdx in 0 until maxPairs) {
                val hi = payload[startIdx + pairIdx * 2]
                val lo = payload[startIdx + pairIdx * 2 + 1]
                val code = decodeDtcPair(hi, lo) ?: continue
                if (!dtcByCode.containsKey(code)) {
                    dtcByCode[code] = Obd2DtcCode(
                        code = code,
                        isPending = isPending,
                        description = describeDtc(code)
                    )
                }
            }
        }
        return dtcByCode.values.toList()
    }

    fun parseKwpDtcResponse(rawResponse: String): Pair<Obd2MilStatus?, List<Obd2DtcCode>> {
        val allBytes = normalizeHexPayload(rawResponse).flatMap { extractHexBytes(it) }
        val startIdx = allBytes.indexOf(0x58)
        if (startIdx == -1 || startIdx + 1 >= allBytes.size) {
            return null to emptyList()
        }
        val count = allBytes[startIdx + 1]
        val milStatus = Obd2MilStatus(milOn = count > 0, dtcCount = count)
        if (count <= 0) {
            return milStatus to emptyList()
        }
        val payload = allBytes.subList(startIdx + 2, allBytes.size)
        val stride = if (payload.size >= count * 3) 3 else 2
        val maxPairs = minOf(count, payload.size / stride)
        val dtcByCode = linkedMapOf<String, Obd2DtcCode>()
        for (i in 0 until maxPairs) {
            val hi = payload[i * stride]
            val lo = payload[i * stride + 1]
            val code = decodeDtcPair(hi, lo) ?: continue
            if (!dtcByCode.containsKey(code)) {
                dtcByCode[code] = Obd2DtcCode(
                    code = code,
                    isPending = false,
                    description = describeDtc(code)
                )
            }
        }
        return milStatus to dtcByCode.values.toList()
    }

    private fun decodeDtcPair(hi: Int, lo: Int): String? {
        if (hi == 0 && lo == 0) return null
        val prefix = when ((hi shr 6) and 0x03) {
            0 -> 'P'
            1 -> 'C'
            2 -> 'B'
            else -> 'U'
        }
        val d1 = ((hi shr 4) and 0x03).toString(16).uppercase(Locale.US)
        val d2 = (hi and 0x0F).toString(16).uppercase(Locale.US)
        val d3 = ((lo shr 4) and 0x0F).toString(16).uppercase(Locale.US)
        val d4 = (lo and 0x0F).toString(16).uppercase(Locale.US)
        return "$prefix$d1$d2$d3$d4"
    }

    fun parseVinResponse(rawResponse: String): String? {
        val rawPayloadBytes = mutableListOf<Int>()
        var isIsoTp = false
        var multiLineNonCan = false
        val nonCanChunks = mutableListOf<List<Int>>()

        for (line in normalizeHexPayload(rawResponse)) {
            if (ISOTP_LENGTH_LINE_REGEX.matches(line)) {
                isIsoTp = true
                continue
            }
            val isoMatch = ISOTP_PREFIX_REGEX.matchEntire(line)
            val bytes = extractHexBytes(line)
            if (bytes.isEmpty()) continue

            if (isoMatch != null) {
                val frameIdx = isoMatch.groupValues[1].toIntOrNull(16) ?: 0
                isIsoTp = true
                if (frameIdx == 0) {
                    if (bytes.size >= 2 && bytes[0] == 0x49 && bytes[1] == 0x02) {
                        rawPayloadBytes.clear()
                        rawPayloadBytes.addAll(bytes.subList(2, bytes.size))
                    }
                } else if (rawPayloadBytes.isNotEmpty()) {
                    rawPayloadBytes.addAll(bytes)
                }
            } else if (bytes.size >= 3 && bytes[0] == 0x49 && bytes[1] == 0x02) {
                nonCanChunks.add(bytes.subList(2, bytes.size))
                if (nonCanChunks.size > 1) multiLineNonCan = true
            }
        }

        val asciiBytes: List<Int> = when {
            isIsoTp && rawPayloadBytes.isNotEmpty() -> {
                if (rawPayloadBytes[0] in 0x00..0x1F) rawPayloadBytes.drop(1) else rawPayloadBytes
            }
            multiLineNonCan -> {
                nonCanChunks.flatMap { chunk -> if (chunk.isNotEmpty()) chunk.drop(1) else emptyList() }
            }
            nonCanChunks.size == 1 -> {
                val chunk = nonCanChunks[0]
                if (chunk.isNotEmpty() && chunk[0] in 0x00..0x1F) chunk.drop(1) else chunk
            }
            else -> emptyList()
        }

        if (asciiBytes.isEmpty()) return null
        val vin = asciiBytes
            .filter { it in 0x20..0x7E }
            .map { it.toChar() }
            .joinToString("")
            .trim()
            .uppercase(Locale.US)

        return vin.takeIf { it.length == 17 && it.all { ch -> ch in 'A'..'Z' || ch in '0'..'9' } }
    }

    fun describeDtc(code: String): String {
        val normalized = code.trim().uppercase(Locale.US)
        DTC_DICTIONARY[normalized]?.let { return it }
        if (normalized.length < 2) return "Unknown Diagnostic Trouble Code"
        return when (normalized[0]) {
            'P' -> when {
                normalized.startsWith("P00") -> "Powertrain Fuel & Air Metering / Auxiliary Emission"
                normalized.startsWith("P01") -> "Powertrain Fuel & Air Metering Sensor"
                normalized.startsWith("P02") -> "Powertrain Fuel & Air Metering (Injector Circuit)"
                normalized.startsWith("P03") -> "Ignition System / Misfire"
                normalized.startsWith("P04") -> "Auxiliary Emission Controls"
                normalized.startsWith("P05") -> "Vehicle Speed, Idle Control & Auxiliary Inputs"
                normalized.startsWith("P06") -> "Computer Output & ECU Internal Circuit"
                normalized.startsWith("P1") -> "Manufacturer-Specific Powertrain Fault"
                else -> "Powertrain Subsystem Fault ($normalized)"
            }
            'C' -> "Chassis / ABS / Wheel Speed Subsystem Fault ($normalized)"
            'B' -> "Body / Instrument Cluster / Lighting Fault ($normalized)"
            'U' -> "Network / CAN Bus Communication Fault ($normalized)"
            else -> "Diagnostic Trouble Code ($normalized)"
        }
    }

    fun estimateVStrom650Gear(rpm: Int?, speedKmh: Int?): String? {
        if (rpm == null || rpm < 400) return null
        if (speedKmh == null || speedKmh <= 2) return "N"
        val ratio = rpm.toDouble() / speedKmh.toDouble()
        val best = DL650_GEAR_RATIOS.minByOrNull { abs(ratio - it.second) / it.second } ?: return null
        val relError = abs(ratio - best.second) / best.second
        return if (relError <= DL650_GEAR_TOLERANCE) best.first else null
    }

    fun classifyBatteryHealth(voltageV: Double?, rpm: Int?): Obd2BatteryHealth {
        if (voltageV == null || !voltageV.isFinite() || voltageV <= 0.1) {
            return Obd2BatteryHealth.UNKNOWN
        }
        val engineRunning = (rpm ?: 0) >= 600
        return if (engineRunning) {
            when {
                voltageV < 13.0 -> Obd2BatteryHealth.CHARGING_LOW
                voltageV > 15.0 -> Obd2BatteryHealth.OVERCHARGE
                else -> Obd2BatteryHealth.CHARGING_OK
            }
        } else {
            when {
                voltageV < 12.0 -> Obd2BatteryHealth.KEY_ON_CRITICAL
                voltageV < 12.3 -> Obd2BatteryHealth.KEY_ON_LOW
                else -> Obd2BatteryHealth.KEY_ON_OK
            }
        }
    }

    fun classifyEngineThermalState(coolantTempC: Double?): Obd2EngineThermalState {
        if (coolantTempC == null || !coolantTempC.isFinite()) {
            return Obd2EngineThermalState.UNKNOWN
        }
        return when {
            coolantTempC < 60.0 -> Obd2EngineThermalState.COLD
            coolantTempC < 75.0 -> Obd2EngineThermalState.WARMING
            coolantTempC < 104.0 -> Obd2EngineThermalState.OPTIMAL
            coolantTempC < 110.0 -> Obd2EngineThermalState.HOT
            else -> Obd2EngineThermalState.OVERHEAT
        }
    }

    fun classifyShiftLight(rpm: Int?): Obd2ShiftLightLevel {
        if (rpm == null || rpm < 7500) {
            return Obd2ShiftLightLevel.OFF
        }
        return when {
            rpm < 8500 -> Obd2ShiftLightLevel.PRE_SHIFT
            rpm < 9500 -> Obd2ShiftLightLevel.SHIFT
            else -> Obd2ShiftLightLevel.REDLINE
        }
    }
}
