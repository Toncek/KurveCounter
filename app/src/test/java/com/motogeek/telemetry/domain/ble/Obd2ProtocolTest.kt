package com.motogeek.telemetry.domain.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Obd2ProtocolTest {

    @Test
    fun testIsObdAdapterNameAndPriority() {
        assertTrue(Obd2Protocol.isObdAdapterName("Android-Vlink"))
        assertTrue(Obd2Protocol.isObdAdapterName("vLinker MC+"))
        assertTrue(Obd2Protocol.isObdAdapterName("Vgate iCar Pro"))
        assertTrue(Obd2Protocol.isObdAdapterName("OBDLink MX+"))
        assertTrue(Obd2Protocol.isObdAdapterName("Veepeak OBDCheck BLE"))
        assertTrue(Obd2Protocol.isObdAdapterName("ELM327 v1.5"))
        assertTrue(Obd2Protocol.isObdAdapterName("KONNWEI KW902"))
        assertTrue(Obd2Protocol.isObdAdapterName("Carista"))
        assertTrue(Obd2Protocol.isObdAdapterName("BAFX Products"))

        assertFalse(Obd2Protocol.isObdAdapterName(null))
        assertFalse(Obd2Protocol.isObdAdapterName(""))
        assertFalse(Obd2Protocol.isObdAdapterName("Cardo Packtalk Edge"))
        assertFalse(Obd2Protocol.isObdAdapterName("Pixel Buds Pro"))

        assertEquals(100, Obd2Protocol.adapterPriority("Android-Vlink"))
        assertEquals(100, Obd2Protocol.adapterPriority("vLinker MC+"))
        assertEquals(100, Obd2Protocol.adapterPriority("Vgate iCar Pro"))
        assertEquals(80, Obd2Protocol.adapterPriority("OBDLink LX"))
        assertEquals(50, Obd2Protocol.adapterPriority("Veepeak"))
        assertEquals(0, Obd2Protocol.adapterPriority("Cardo Packtalk"))
    }

    @Test
    fun testNormalizeAndExtractHexBytes() {
        val raw = "SEARCHING...\r\nBUS INIT...OK\r\n41 0C 1A F8\r\nNO DATA\r\n>"
        val lines = Obd2Protocol.normalizeHexPayload(raw)
        assertEquals(listOf("41 0C 1A F8"), lines)
        assertEquals(listOf(0x41, 0x0C, 0x1A, 0xF8), Obd2Protocol.extractHexBytes(lines.first()))

        // Spaceless hex
        assertEquals(listOf(0x41, 0x0C, 0x1A, 0xF8), Obd2Protocol.extractHexBytes("410C1AF8"))

        // ISO-TP frame prefix stripping
        assertEquals(
            listOf(0x43, 0x03, 0x01, 0x05, 0x03, 0x00),
            Obd2Protocol.extractHexBytes("0: 43 03 01 05 03 00")
        )
        assertEquals(
            listOf(0x05, 0x60, 0x00, 0x00),
            Obd2Protocol.extractHexBytes("1:05600000")
        )
    }

    @Test
    fun testParseSupportedPidsSpacedAndSpaceless() {
        // 41 00 BE 1F A8 13 -> bits: 1,3,4,5,6,7, 12,13,14,15,16, 17,19,21, 28,31,32
        val p00Spaced = Obd2Protocol.parseSupportedPids("SEARCHING...\r41 00 BE 1F A8 13\r>", 0x00)
        assertTrue(0x01 in p00Spaced)
        assertFalse(0x02 in p00Spaced)
        assertTrue(0x04 in p00Spaced)
        assertTrue(0x05 in p00Spaced)
        assertTrue(0x0C in p00Spaced)
        assertTrue(0x0D in p00Spaced)
        assertTrue(0x11 in p00Spaced)
        assertTrue(0x20 in p00Spaced)

        val p00Spaceless = Obd2Protocol.parseSupportedPids("4100BE1FA813>", 0x00)
        assertEquals(p00Spaced, p00Spaceless)

        // 0120: 41 20 80 01 00 01 -> PIDs 0x21, 0x30, 0x40
        val p20 = Obd2Protocol.parseSupportedPids("41 20 80 01 00 01", 0x20)
        assertEquals(setOf(0x21, 0x30, 0x40), p20)

        // 0140: 414040000000 -> PID 0x42
        val p40 = Obd2Protocol.parseSupportedPids("414040000000", 0x40)
        assertEquals(setOf(0x42), p40)

        // 01A0: 41 A0 04 00 00 00 -> PID 0xA6 (byte 0 bit 2 => 0xA0 + 6 = 0xA6)
        val pA0 = Obd2Protocol.parseSupportedPids("41 A0 04 00 00 00", 0xA0)
        assertEquals(setOf(0xA6), pA0)
    }

    @Test
    fun testParseMode01ReadingAllPids() {
        // 0x01 MIL ON + 3 DTCs (0x83)
        val mil = Obd2Protocol.parseMode01Reading("41 01 83 07 65 00")
        assertNotNull(mil)
        assertTrue(mil!!.milOn)
        assertEquals(3, mil.dtcCount)

        // 0x04 Engine load 50.2% (0x80 = 128 -> 128*100/255)
        val load = Obd2Protocol.parseMode01Reading("41 04 80")
        assertEquals(50.196, load!!.engineLoadPct!!, 0.05)

        // 0x05 Coolant temp 92°C (92 + 40 = 132 = 0x84)
        val coolant = Obd2Protocol.parseMode01Reading("41 05 84")
        assertEquals(92.0, coolant!!.coolantTempC!!, 0.01)

        // 0x06 STFT +3.125% (132 -> (132-128)*100/128)
        val stft = Obd2Protocol.parseMode01Reading("41 06 84")
        assertEquals(3.125, stft!!.stftPct!!, 0.01)

        // 0x07 LTFT -6.25% (120 -> (120-128)*100/128)
        val ltft = Obd2Protocol.parseMode01Reading("41 07 78")
        assertEquals(-6.25, ltft!!.ltftPct!!, 0.01)

        // 0x0B MAP 65 kPa (0x41)
        val map = Obd2Protocol.parseMode01Reading("41 0B 41")
        assertEquals(65, map!!.intakeMapKpa)

        // 0x0C RPM ((0x1A * 256) + 0xF8) / 4 = 6904 / 4 = 1726
        val rpm = Obd2Protocol.parseMode01Reading("410C1AF8")
        assertEquals(1726, rpm!!.engineRpm)

        // 0x0D ECU Speed 88 km/h (0x58)
        val speed = Obd2Protocol.parseMode01Reading("41 0D 58")
        assertEquals(88, speed!!.ecuSpeedKmh)

        // 0x0E Timing advance +12.5 deg ((12.5 + 64)*2 = 153 = 0x99)
        val timing = Obd2Protocol.parseMode01Reading("41 0E 99")
        assertEquals(12.5, timing!!.timingAdvanceDeg!!, 0.01)

        // 0x0F Intake Air Temp 25°C (65 = 0x41)
        val iat = Obd2Protocol.parseMode01Reading("41 0F 41")
        assertEquals(25.0, iat!!.intakeAirTempC!!, 0.01)

        // 0x11 Throttle 20% (51 = 0x33 -> 51*100/255 = 20.0)
        val tps = Obd2Protocol.parseMode01Reading("41 11 33")
        assertEquals(20.0, tps!!.throttlePct!!, 0.01)

        // 0x1F Runtime 600s (0x0258)
        val runtime = Obd2Protocol.parseMode01Reading("41 1F 02 58")
        assertEquals(600, runtime!!.engineRuntimeSec)

        // 0x21 Distance with MIL 120 km (0x0078)
        val distMil = Obd2Protocol.parseMode01Reading("41 21 00 78")
        assertEquals(120, distMil!!.distanceWithMilKm)

        // 0x2F Fuel level 80% (204 = 0xCC)
        val fuel = Obd2Protocol.parseMode01Reading("41 2F CC")
        assertEquals(80.0, fuel!!.fuelLevelPct!!, 0.01)

        // 0x31 Distance since clear 350 km (0x015E)
        val distClr = Obd2Protocol.parseMode01Reading("41 31 01 5E")
        assertEquals(350, distClr!!.distanceSinceClearKm)

        // 0x33 Baro 100 kPa (0x64)
        val baro = Obd2Protocol.parseMode01Reading("41 33 64")
        assertEquals(100, baro!!.baroKpa)

        // 0x42 ECU voltage 14.125V (14125 = 0x372D)
        val ecuV = Obd2Protocol.parseMode01Reading("41 42 37 2D")
        assertEquals(14.125, ecuV!!.controlModuleVoltageV!!, 0.001)

        // 0x03 Fuel System Status (OPEN, CLOSED, OPEN-LOAD, OPEN-FAULT, CLSD-FAULT, else null)
        assertEquals("OPEN", Obd2Protocol.parseMode01Reading("41 03 01 00")!!.fuelSystemStatus)
        assertEquals("CLOSED", Obd2Protocol.parseMode01Reading("41 03 02 00")!!.fuelSystemStatus)
        assertEquals("OPEN-LOAD", Obd2Protocol.parseMode01Reading("41 03 04 00")!!.fuelSystemStatus)
        assertEquals("OPEN-FAULT", Obd2Protocol.parseMode01Reading("41 03 08 00")!!.fuelSystemStatus)
        assertEquals("CLSD-FAULT", Obd2Protocol.parseMode01Reading("41 03 10 00")!!.fuelSystemStatus)
        assertNull(Obd2Protocol.parseMode01Reading("41 03 00 00")!!.fuelSystemStatus)

        // 0x14 O2 Sensor Voltage + STFT (0x5A = 90 -> 0.45V, 0x84 = 132 -> +3.125%; 0xFF -> null STFT)
        val o2Active = Obd2Protocol.parseMode01Reading("41 14 5A 84")
        assertNotNull(o2Active)
        assertEquals(0.45, o2Active!!.o2SensorVoltageV!!, 0.001)
        assertEquals(3.125, o2Active.o2SensorStftPct!!, 0.01)

        val o2UnusedStft = Obd2Protocol.parseMode01Reading("41 14 8C FF")
        assertNotNull(o2UnusedStft)
        assertEquals(0.70, o2UnusedStft!!.o2SensorVoltageV!!, 0.001)
        assertNull(o2UnusedStft.o2SensorStftPct)

        assertNull(Obd2Protocol.parseMode01Reading("NO DATA"))
    }

    @Test
    fun testParseBatteryVoltage() {
        assertEquals(12.4, Obd2Protocol.parseBatteryVoltage("12.4V")!!, 0.001)
        assertEquals(14.3, Obd2Protocol.parseBatteryVoltage("ATRV\r14.3 V\r>")!!, 0.001)
        assertEquals(12.6, Obd2Protocol.parseBatteryVoltage("12,6V")!!, 0.001)

        assertNull(Obd2Protocol.parseBatteryVoltage("0.0V"))
        assertNull(Obd2Protocol.parseBatteryVoltage("24.5V"))
        assertNull(Obd2Protocol.parseBatteryVoltage("NO DATA"))
        assertNull(Obd2Protocol.parseBatteryVoltage("41 0C 1A F8"))
    }

    @Test
    fun testParseDtcResponse() {
        // Single-frame non-prefixed: 43 01 33 00 00 -> P0133
        val single = Obd2Protocol.parseDtcResponse("43 01 33 00 00", isPending = false)
        assertEquals(1, single.size)
        assertEquals("P0133", single[0].code)
        assertFalse(single[0].isPending)
        assertTrue(single[0].description.contains("O2 Sensor", ignoreCase = true))

        // CAN multi-frame with count prefix and 0000 padding
        val multiFrame = """
            00A
            0: 43 03 01 05 03 00
            1: 05 60 00 00 00 00 00
        """.trimIndent()
        val multi = Obd2Protocol.parseDtcResponse(multiFrame, isPending = false)
        assertEquals(listOf("P0105", "P0300", "P0560"), multi.map { it.code })

        // Pending Mode 07 (47) including Suzuki-specific & chassis/network codes
        val pending = Obd2Protocol.parseDtcResponse("47 03 16 54 40 35 C1 00", isPending = true)
        assertEquals(listOf("P1654", "C0035", "U0100"), pending.map { it.code })
        assertTrue(pending.all { it.isPending })
        assertTrue(pending[0].description.contains("Secondary Throttle", ignoreCase = true))
        assertTrue(pending[1].description.contains("Front Wheel Speed", ignoreCase = true))

        // Empty responses
        assertTrue(Obd2Protocol.parseDtcResponse("43 00", isPending = false).isEmpty())
        assertTrue(Obd2Protocol.parseDtcResponse("47 00 00 00", isPending = true).isEmpty())
        assertTrue(Obd2Protocol.parseDtcResponse("NO DATA", isPending = false).isEmpty())
    }

    @Test
    fun testParseVinResponse() {
        // "JS1VP56A000100001" in ASCII hex
        val vin = "JS1VP56A000100001"
        val hexBytes = vin.toByteArray(Charsets.US_ASCII).joinToString(" ") { "%02X".format(it) }
        val tokens = hexBytes.split(" ")
        val isoTp = """
            014
            0: 49 02 01 ${tokens.subList(0, 3).joinToString(" ")}
            1: ${tokens.subList(3, 10).joinToString(" ")}
            2: ${tokens.subList(10, 17).joinToString(" ")}
        """.trimIndent()
        assertEquals(vin, Obd2Protocol.parseVinResponse(isoTp))
        assertNull(Obd2Protocol.parseVinResponse("49 02 01 41 42 43"))
    }

    @Test
    fun testEstimateVStrom650Gear() {
        assertNull(Obd2Protocol.estimateVStrom650Gear(null, 50))
        assertNull(Obd2Protocol.estimateVStrom650Gear(0, 0))
        assertNull(Obd2Protocol.estimateVStrom650Gear(350, 0))

        assertEquals("N", Obd2Protocol.estimateVStrom650Gear(1300, 0))
        assertEquals("N", Obd2Protocol.estimateVStrom650Gear(1300, 2))
        assertEquals("N", Obd2Protocol.estimateVStrom650Gear(1300, null))

        // Realistic DL650 RPM / km/h pairs
        assertEquals("1", Obd2Protocol.estimateVStrom650Gear(4000, 30))  // ratio 133.3
        assertEquals("2", Obd2Protocol.estimateVStrom650Gear(4800, 50))  // ratio 96.0
        assertEquals("3", Obd2Protocol.estimateVStrom650Gear(4500, 60))  // ratio 75.0
        assertEquals("4", Obd2Protocol.estimateVStrom650Gear(4880, 80))  // ratio 61.0
        assertEquals("5", Obd2Protocol.estimateVStrom650Gear(5200, 100)) // ratio 52.0
        assertEquals("6", Obd2Protocol.estimateVStrom650Gear(4600, 100)) // ratio 46.0

        // Clutch pulled at speed (idle RPM at 80 km/h -> ratio 16.25 -> outside all bands)
        assertNull(Obd2Protocol.estimateVStrom650Gear(1300, 80))
    }

    @Test
    fun testClassifyBatteryHealth() {
        assertEquals(Obd2BatteryHealth.UNKNOWN, Obd2Protocol.classifyBatteryHealth(null, 0))
        assertEquals(Obd2BatteryHealth.UNKNOWN, Obd2Protocol.classifyBatteryHealth(0.0, 1300))

        // Engine off (RPM < 600)
        assertEquals(Obd2BatteryHealth.KEY_ON_OK, Obd2Protocol.classifyBatteryHealth(12.6, 0))
        assertEquals(Obd2BatteryHealth.KEY_ON_LOW, Obd2Protocol.classifyBatteryHealth(12.1, 0))
        assertEquals(Obd2BatteryHealth.KEY_ON_CRITICAL, Obd2Protocol.classifyBatteryHealth(11.7, 0))

        // Engine running (RPM >= 600)
        assertEquals(Obd2BatteryHealth.CHARGING_OK, Obd2Protocol.classifyBatteryHealth(14.2, 1300))
        assertEquals(Obd2BatteryHealth.CHARGING_LOW, Obd2Protocol.classifyBatteryHealth(12.5, 3000))
        assertEquals(Obd2BatteryHealth.OVERCHARGE, Obd2Protocol.classifyBatteryHealth(15.4, 5000))
    }

    @Test
    fun testParseSuzukiSds2108Frame() {
        val baseFrame = IntArray(52) { 0x00 }.apply {
            this[0] = 0x61
            this[1] = 0x08
            this[16] = 0x2C // speed: 44 * 2 = 88 km/h
            this[17] = 0x2D // RPM hi: ((0x2D00) * 100) / 256 = 4500
            this[18] = 0x00 // RPM lo
            this[19] = 0x8C // TPS: (140 - 55) * 100 / 170 = 50.0%
            this[20] = 0x7C // IAP: ~64 kPa
            this[21] = 0xC0 // ECT: (192 - 48) * 0.625 = 90.0 C
            this[22] = 0x58 // IAT: (88 - 48) * 0.625 = 25.0 C
            this[23] = 0xBF // Baro: ~99 kPa
            this[24] = 0xB2 // Battery: 178 / 12.7 = 14.016 V
            this[26] = 0x20 // Gear N (0x20 and 0x07 == 0)
        }

        val neutralHex = baseFrame.joinToString(" ") { "%02X".format(it) }
        val neutralReading = Obd2Protocol.parseSuzukiSds2108Frame("BUS INIT: OK\r\n$neutralHex\r\n>")
        assertNotNull(neutralReading)
        assertEquals(4500, neutralReading!!.engineRpm)
        assertEquals(90.0, neutralReading.coolantTempC!!, 0.01)
        assertEquals(25.0, neutralReading.intakeAirTempC!!, 0.01)
        assertEquals(50.0, neutralReading.throttlePct!!, 0.01)
        assertEquals(178 / 12.7, neutralReading.batteryVoltageV!!, 0.01)
        assertEquals(88, neutralReading.ecuSpeedKmh)
        assertEquals(64, neutralReading.intakeMapKpa)
        assertEquals(99, neutralReading.baroKpa)
        assertEquals("N", neutralReading.estimatedGear)

        // Multi-line spaceless response with native gear 3 (0x23 & 0x07 == 3)
        val gear3Frame = baseFrame.copyOf().apply { this[26] = 0x23 }
        val gear3Hex = gear3Frame.joinToString("") { "%02X".format(it) }
        val multiLineGear3 = "${gear3Hex.substring(0, 40)}\r\n${gear3Hex.substring(40)}>"
        val gear3Reading = Obd2Protocol.parseSuzukiSds2108Frame(multiLineGear3)
        assertNotNull(gear3Reading)
        assertEquals("3", gear3Reading!!.estimatedGear)
        assertEquals(4500, gear3Reading.engineRpm)

        // Short (< 27 bytes from 61 08) and invalid frames must return null
        assertNull(Obd2Protocol.parseSuzukiSds2108Frame("61 08 00 01 02 03"))
        assertNull(Obd2Protocol.parseSuzukiSds2108Frame("41 0C 1A F8"))
        assertNull(Obd2Protocol.parseSuzukiSds2108Frame("NO DATA"))
    }

    @Test
    fun testInitCommandsAndKwpDtcResponse() {
        assertTrue("ATST64" in Obd2Protocol.INIT_COMMANDS)
        assertFalse("ATSP0" in Obd2Protocol.INIT_COMMANDS)
        assertEquals(
            listOf("ATSP5", "ATSH8112F1", "ATWM8112F13E", "ATFI"),
            Obd2Protocol.SUZUKI_SDS_INIT_COMMANDS
        )

        val (emptyMil, emptyDtcs) = Obd2Protocol.parseKwpDtcResponse("58 00")
        assertNotNull(emptyMil)
        assertFalse(emptyMil!!.milOn)
        assertEquals(0, emptyMil.dtcCount)
        assertTrue(emptyDtcs.isEmpty())

        val (mil, dtcs) = Obd2Protocol.parseKwpDtcResponse("58 01 03 35 60")
        assertTrue(mil!!.milOn)
        assertEquals(1, mil.dtcCount)
        assertEquals(listOf("P0335"), dtcs.map { it.code })
    }

    @Test
    fun testClassifyEngineThermalState() {
        assertEquals(Obd2EngineThermalState.UNKNOWN, Obd2Protocol.classifyEngineThermalState(null))
        assertEquals(Obd2EngineThermalState.UNKNOWN, Obd2Protocol.classifyEngineThermalState(Double.NaN))
        assertEquals(Obd2EngineThermalState.COLD, Obd2Protocol.classifyEngineThermalState(25.0))
        assertEquals(Obd2EngineThermalState.COLD, Obd2Protocol.classifyEngineThermalState(59.9))
        assertEquals(Obd2EngineThermalState.WARMING, Obd2Protocol.classifyEngineThermalState(60.0))
        assertEquals(Obd2EngineThermalState.WARMING, Obd2Protocol.classifyEngineThermalState(74.9))
        assertEquals(Obd2EngineThermalState.OPTIMAL, Obd2Protocol.classifyEngineThermalState(75.0))
        assertEquals(Obd2EngineThermalState.OPTIMAL, Obd2Protocol.classifyEngineThermalState(92.0))
        assertEquals(Obd2EngineThermalState.OPTIMAL, Obd2Protocol.classifyEngineThermalState(103.9))
        assertEquals(Obd2EngineThermalState.HOT, Obd2Protocol.classifyEngineThermalState(104.0))
        assertEquals(Obd2EngineThermalState.HOT, Obd2Protocol.classifyEngineThermalState(109.9))
        assertEquals(Obd2EngineThermalState.OVERHEAT, Obd2Protocol.classifyEngineThermalState(110.0))
        assertEquals(Obd2EngineThermalState.OVERHEAT, Obd2Protocol.classifyEngineThermalState(118.0))
    }

    @Test
    fun testClassifyShiftLight() {
        assertEquals(Obd2ShiftLightLevel.OFF, Obd2Protocol.classifyShiftLight(null))
        assertEquals(Obd2ShiftLightLevel.OFF, Obd2Protocol.classifyShiftLight(1300))
        assertEquals(Obd2ShiftLightLevel.OFF, Obd2Protocol.classifyShiftLight(7499))
        assertEquals(Obd2ShiftLightLevel.PRE_SHIFT, Obd2Protocol.classifyShiftLight(7500))
        assertEquals(Obd2ShiftLightLevel.PRE_SHIFT, Obd2Protocol.classifyShiftLight(8499))
        assertEquals(Obd2ShiftLightLevel.SHIFT, Obd2Protocol.classifyShiftLight(8500))
        assertEquals(Obd2ShiftLightLevel.SHIFT, Obd2Protocol.classifyShiftLight(9499))
        assertEquals(Obd2ShiftLightLevel.REDLINE, Obd2Protocol.classifyShiftLight(9500))
        assertEquals(Obd2ShiftLightLevel.REDLINE, Obd2Protocol.classifyShiftLight(10500))
    }

    @Test
    fun testParseMode01OdometerPidA6() {
        // Normal 4-byte km: 0x0003A980 = 240000 -> 24000.0 km
        val normal = Obd2Protocol.parseMode01Reading("41 A6 00 03 A9 80")
        assertNotNull(normal)
        assertEquals(24_000.0, normal!!.odometerKm!!, 0.001)

        // Spaceless hex with high unsigned byte values (>= 0x80) in lower bytes:
        // 0x0098967F = 9,999,999 -> 999,999.9 km (bytes[3]=0x98, bytes[4]=0x96, bytes[5]=0x7F; plus test 0x80+)
        val highBytes = Obd2Protocol.parseMode01Reading("41A60080FFFE")
        assertNotNull(highBytes)
        // 0x0080FFFE = 8,454,142 -> 845,414.2 km
        assertEquals(845_414.2, highBytes!!.odometerKm!!, 0.001)

        // Boundary 1,000,000.0 km = 10,000,000 = 0x00989680
        val maxBoundary = Obd2Protocol.parseMode01Reading("41 A6 00 98 96 80")
        assertNotNull(maxBoundary)
        assertEquals(1_000_000.0, maxBoundary!!.odometerKm!!, 0.001)

        // Reject 0x00000000, 0xFFFFFFFF, and > 1,000,000.0 km
        assertNull(Obd2Protocol.parseMode01Reading("41 A6 00 00 00 00"))
        assertNull(Obd2Protocol.parseMode01Reading("41 A6 FF FF FF FF"))
        assertNull(Obd2Protocol.parseMode01Reading("41 A6 00 98 96 81")) // 1,000,000.1 km
        assertNull(Obd2Protocol.parseMode01Reading("41 A6 80 00 00 00")) // MSB high > 1,000,000 km
        assertNull(Obd2Protocol.parseMode01Reading("41 A6 00 03 A9"))    // truncated < 6 bytes
    }

    @Test
    fun testTransportModeParsing() {
        assertEquals(Obd2TransportMode.AUTO, Obd2TransportMode.fromCode(null))
        assertEquals(Obd2TransportMode.AUTO, Obd2TransportMode.fromCode("unknown"))
        assertEquals(Obd2TransportMode.AUTO, Obd2TransportMode.fromCode("auto"))
        assertEquals(Obd2TransportMode.BLE_ONLY, Obd2TransportMode.fromCode("BLE_ONLY"))
        assertEquals(Obd2TransportMode.BLE_ONLY, Obd2TransportMode.fromCode(" ble_only "))
        assertEquals(Obd2TransportMode.SPP_ONLY, Obd2TransportMode.fromCode("SPP_ONLY"))
    }

    @Test
    fun testBleAndSppCoexistenceScoring() {
        // BLE-only device must never be chosen for Classic SPP
        assertNull(
            Obd2Protocol.selectPreferredSppDeviceScore(
                name = "IOS-Vlink",
                isBleOnlyDeviceType = true,
                isPreferredAddress = true
            )
        )
        // Non-OBD device excluded from both
        assertNull(
            Obd2Protocol.selectPreferredSppDeviceScore(
                name = "VIMOTO V8S",
                isBleOnlyDeviceType = false,
                isPreferredAddress = true
            )
        )
        assertNull(
            Obd2Protocol.selectPreferredBleDeviceScore(
                name = "VIMOTO V8S",
                serviceUuids = emptyList(),
                isPreferredAddress = false
            )
        )

        // SPP prefers Android-Vlink over IOS-Vlink (when dual-mode)
        val androidSpp = Obd2Protocol.selectPreferredSppDeviceScore("Android-Vlink", isBleOnlyDeviceType = false, isPreferredAddress = false)!!
        val iosSpp = Obd2Protocol.selectPreferredSppDeviceScore("IOS-Vlink", isBleOnlyDeviceType = false, isPreferredAddress = false)!!
        assertTrue(androidSpp > iosSpp)

        // BLE prefers IOS-Vlink and BLE OBD UUIDs (000018f0 / e7810a71), and strongly boosts preferred MAC
        val iosBle = Obd2Protocol.selectPreferredBleDeviceScore(
            name = "IOS-Vlink",
            serviceUuids = listOf("000018f0-0000-1000-8000-00805f9b34fb"),
            isPreferredAddress = false
        )!!
        val androidBle = Obd2Protocol.selectPreferredBleDeviceScore(
            name = "Android-Vlink",
            serviceUuids = emptyList(),
            isPreferredAddress = false
        )!!
        val unnamedVlinkerUuid = Obd2Protocol.selectPreferredBleDeviceScore(
            name = "",
            serviceUuids = listOf("e7810a71-73ae-499d-8c15-faa9aef0c3f2"),
            isPreferredAddress = false
        )
        val rememberedBle = Obd2Protocol.selectPreferredBleDeviceScore(
            name = "IOS-Vlink",
            serviceUuids = listOf("000018f0-0000-1000-8000-00805f9b34fb"),
            isPreferredAddress = true
        )!!
        assertTrue(iosBle > androidBle)
        assertNotNull(unnamedVlinkerUuid)
        assertTrue(rememberedBle > iosBle + 500)

        assertTrue(Obd2Protocol.isObdBleServiceUuid("000018F0-0000-1000-8000-00805F9B34FB"))
        assertTrue(Obd2Protocol.isObdBleServiceUuid("E7810A71-73AE-499D-8C15-FAA9AEF0C3F2"))
        assertFalse(Obd2Protocol.isObdBleServiceUuid("0000110B-0000-1000-8000-00805F9B34FB"))
    }

    @Test
    fun testA2dpAwarePollingIntervals() {
        assertEquals(450L to 45L, Obd2Protocol.resolveObdPollingIntervalsMs(isA2dpAudioActive = true, isClassicSpp = true))
        assertEquals(180L to 0L, Obd2Protocol.resolveObdPollingIntervalsMs(isA2dpAudioActive = false, isClassicSpp = true))
        assertEquals(180L to 0L, Obd2Protocol.resolveObdPollingIntervalsMs(isA2dpAudioActive = true, isClassicSpp = false))
        assertEquals(180L to 0L, Obd2Protocol.resolveObdPollingIntervalsMs(isA2dpAudioActive = false, isClassicSpp = false))
    }
}
