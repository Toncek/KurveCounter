package com.motogeek.telemetry.domain.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdErrorTrackingPolicyTest {

    @Test
    fun testStoredAndPendingDtcTracking() {
        val tracker = ObdErrorTracker()
        val reading = BleObd2Reading(
            storedDtcs = listOf(
                Obd2DtcCode(code = "P0300", isPending = false, description = "Random/Multiple Cylinder Misfire")
            ),
            pendingDtcs = listOf(
                Obd2DtcCode(code = "P0171", isPending = true, description = "System Too Lean")
            ),
            milOn = true,
            dtcCount = 1
        )

        val errors = tracker.evaluate(
            bikeId = "bike-1",
            bikeOdometerKm = 18_420.5,
            obd = reading,
            nowMs = 1_000L
        )

        assertEquals(2, errors.size)
        assertEquals("DTC:STORED:P0300", errors[0].key)
        assertEquals("OBD Fault P0300 (STORED)", errors[0].title)
        assertEquals("OBD_ERROR", errors[0].iconKey)
        assertTrue(errors[0].details.contains("Random/Multiple Cylinder Misfire"))

        assertEquals("DTC:PENDING:P0171", errors[1].key)
        assertEquals("OBD Fault P0171 (PENDING)", errors[1].title)
        assertEquals("OBD_WARN", errors[1].iconKey)
        assertTrue(errors[1].details.contains("System Too Lean"))
    }

    @Test
    fun testMilWithoutCodeFallback() {
        val tracker = ObdErrorTracker()

        val singleMil = tracker.evaluate(
            bikeId = "bike-1",
            bikeOdometerKm = 10_000.0,
            obd = BleObd2Reading(milOn = true, dtcCount = 1),
            nowMs = 1_000L
        )
        assertEquals(1, singleMil.size)
        assertEquals("MIL:ACTIVE", singleMil[0].key)
        assertEquals("OBD Check Engine MIL (1 fault)", singleMil[0].title)
        assertEquals("OBD_ERROR", singleMil[0].iconKey)

        val pluralMil = tracker.evaluate(
            bikeId = "bike-2",
            bikeOdometerKm = 10_000.0,
            obd = BleObd2Reading(milOn = false, dtcCount = 3),
            nowMs = 1_000L
        )
        assertEquals(1, pluralMil.size)
        assertEquals("MIL:ACTIVE", pluralMil[0].key)
        assertEquals("OBD Check Engine MIL (3 faults)", pluralMil[0].title)
        assertEquals("OBD_ERROR", pluralMil[0].iconKey)
    }

    @Test
    fun testOverheatOverchargeAndBatteryFaults() {
        val tracker = ObdErrorTracker(transientPersistenceSamples = 1)

        val overheatAndOvercharge = tracker.evaluate(
            bikeId = "bike-1",
            bikeOdometerKm = 20_000.0,
            obd = BleObd2Reading(
                coolantTempC = 116.4,
                thermalState = Obd2EngineThermalState.OVERHEAT,
                batteryVoltageV = 15.42,
                batteryHealth = Obd2BatteryHealth.OVERCHARGE
            ),
            nowMs = 1_000L
        )
        assertEquals(2, overheatAndOvercharge.size)
        assertEquals("THERMAL:OVERHEAT", overheatAndOvercharge[0].key)
        assertEquals("OBD Engine Overheat (116°C)", overheatAndOvercharge[0].title)
        assertEquals("OBD_ERROR", overheatAndOvercharge[0].iconKey)

        assertEquals("BATTERY:OVERCHARGE", overheatAndOvercharge[1].key)
        assertEquals("OBD Battery Overcharge (15.42V)", overheatAndOvercharge[1].title)
        assertEquals("OBD_ERROR", overheatAndOvercharge[1].iconKey)

        val criticalBattery = tracker.evaluate(
            bikeId = "bike-2",
            bikeOdometerKm = 20_000.0,
            obd = BleObd2Reading(
                controlModuleVoltageV = 11.35,
                batteryHealth = Obd2BatteryHealth.KEY_ON_CRITICAL
            ),
            nowMs = 1_000L
        )
        assertEquals(1, criticalBattery.size)
        assertEquals("BATTERY:KEY_ON_CRITICAL", criticalBattery[0].key)
        assertEquals("OBD Battery Fault (11.35V, KEY_ON_CRITICAL)", criticalBattery[0].title)
        assertEquals("OBD_WARN", criticalBattery[0].iconKey)

        val chargingLow = tracker.evaluate(
            bikeId = "bike-3",
            bikeOdometerKm = 20_000.0,
            obd = BleObd2Reading(
                batteryVoltageV = 12.40,
                batteryHealth = Obd2BatteryHealth.CHARGING_LOW
            ),
            nowMs = 1_000L
        )
        assertEquals(1, chargingLow.size)
        assertEquals("BATTERY:CHARGING_LOW", chargingLow[0].key)
        assertEquals("OBD Battery Fault (12.40V, CHARGING_LOW)", chargingLow[0].title)
        assertEquals("OBD_WARN", chargingLow[0].iconKey)
    }

    @Test
    fun testDuplicateSuppressionWhileActiveAndImmediateRelogAfterClearAndReturn() {
        val tracker = ObdErrorTracker(repeatCooldownMs = REPEAT_COOLDOWN_MS)
        val faultReading = BleObd2Reading(
            storedDtcs = listOf(Obd2DtcCode("P0420", false, "Catalyst System Efficiency Below Threshold"))
        )

        // Initial fault -> emitted
        val first = tracker.evaluate("bike-1", 15_000.0, faultReading, nowMs = 10_000L)
        assertEquals(1, first.size)

        // Still active shortly after -> suppressed
        val second = tracker.evaluate("bike-1", 15_000.0, faultReading, nowMs = 20_000L)
        assertTrue(second.isEmpty())

        // Still continuously active even after cooldown -> suppressed while active
        val third = tracker.evaluate("bike-1", 15_000.0, faultReading, nowMs = 10_000L + REPEAT_COOLDOWN_MS + 1_000L)
        assertTrue(third.isEmpty())

        // Cleared -> no faults emitted
        val cleared = tracker.evaluate("bike-1", 15_000.0, BleObd2Reading(), nowMs = 10_000L + REPEAT_COOLDOWN_MS + 2_000L)
        assertTrue(cleared.isEmpty())

        // Immediately returns 1 second later (< cooldown) -> immediately re-logged
        val returned = tracker.evaluate("bike-1", 15_000.0, faultReading, nowMs = 10_000L + REPEAT_COOLDOWN_MS + 3_000L)
        assertEquals(1, returned.size)
        assertEquals("DTC:STORED:P0420", returned[0].key)
    }

    @Test
    fun testPerBikeIsolation() {
        val tracker = ObdErrorTracker()
        val faultReading = BleObd2Reading(
            storedDtcs = listOf(Obd2DtcCode("P0115", false, "Engine Coolant Temp Sensor Circuit"))
        )

        val bike1First = tracker.evaluate("bike-1", 5_000.0, faultReading, nowMs = 1_000L)
        assertEquals(1, bike1First.size)

        // Same fault on bike-2 must still log independently
        val bike2First = tracker.evaluate("bike-2", 8_000.0, faultReading, nowMs = 2_000L)
        assertEquals(1, bike2First.size)

        // Active on bike-1 remains suppressed
        val bike1Second = tracker.evaluate("bike-1", 5_000.0, faultReading, nowMs = 3_000L)
        assertTrue(bike1Second.isEmpty())
    }

    @Test
    fun testForensicContextFormatting() {
        val tracker = ObdErrorTracker()
        val readingWithObdOdo = BleObd2Reading(
            storedDtcs = listOf(Obd2DtcCode("P0351", false, "Ignition Coil A Primary/Secondary Circuit")),
            odometerKm = 32_145.8,
            engineRpm = 5_400,
            coolantTempC = 94.0,
            controlModuleVoltageV = 14.15,
            throttlePct = 38.0,
            ecuSpeedKmh = 87,
            adapterName = "Vgate vLinker MC+",
            protocolName = "ISO 15765-4 (CAN 11/500)"
        )

        val withGps = tracker.evaluate(
            bikeId = "bike-1",
            bikeOdometerKm = 31_000.0,
            obd = readingWithObdOdo,
            liveLat = 48.14860,
            liveLon = 17.10770,
            nowMs = 1_000L
        )
        assertEquals(1, withGps.size)
        val details = withGps[0].details
        assertTrue(details.contains("Ignition Coil A Primary/Secondary Circuit"))
        assertTrue(details.contains("Odo: 32145.8 km"))
        assertTrue(details.contains("RPM: 5400"))
        assertTrue(details.contains("Coolant: 94°C"))
        assertTrue(details.contains("Batt: 14.15V"))
        assertTrue(details.contains("TPS: 38%"))
        assertTrue(details.contains("Speed: 87 km/h"))
        assertTrue(details.contains("Vgate vLinker MC+"))
        assertTrue(details.contains("ISO 15765-4 (CAN 11/500)"))
        assertTrue(details.contains("GPS: 48.14860, 17.10770"))

        // Zero GPS coordinates should be omitted, and fallback to bikeOdometerKm when obd.odometerKm is null
        val fallbackReading = readingWithObdOdo.copy(
            odometerKm = null,
            batteryVoltageV = 13.90,
            controlModuleVoltageV = null
        )
        val withoutGps = tracker.evaluate(
            bikeId = "bike-2",
            bikeOdometerKm = 31_250.4,
            obd = fallbackReading,
            liveLat = 0.0,
            liveLon = 0.0,
            nowMs = 2_000L
        )
        assertEquals(1, withoutGps.size)
        assertTrue(withoutGps[0].details.contains("Odo: 31250.4 km"))
        assertTrue(withoutGps[0].details.contains("Batt: 13.90V"))
        assertFalse(withoutGps[0].details.contains("GPS:"))
    }

    @Test
    fun testTransientVoltagePersistenceHysteresisAndCooldown() {
        val tracker = ObdErrorTracker(repeatCooldownMs = REPEAT_COOLDOWN_MS, transientPersistenceSamples = 3)
        val overcharge = BleObd2Reading(batteryVoltageV = 15.3, batteryHealth = Obd2BatteryHealth.OVERCHARGE)

        // Samples 1 & 2 -> suppressed
        assertTrue(tracker.evaluate("dl650", 57_317.8, overcharge, nowMs = 1_000L).isEmpty())
        assertTrue(tracker.evaluate("dl650", 57_317.8, overcharge, nowMs = 2_000L).isEmpty())
        // Sample 3 -> emitted
        assertEquals(1, tracker.evaluate("dl650", 57_317.8, overcharge, nowMs = 3_000L).size)

        // Clears briefly and returns within 15 min -> still suppressed by strict transient cooldown
        val normal = BleObd2Reading(batteryVoltageV = 14.1, batteryHealth = Obd2BatteryHealth.CHARGING_OK)
        assertTrue(tracker.evaluate("dl650", 57_317.8, normal, nowMs = 4_000L).isEmpty())
        assertTrue(tracker.evaluate("dl650", 57_317.8, overcharge, nowMs = 5_000L).isEmpty())
        assertTrue(tracker.evaluate("dl650", 57_317.8, overcharge, nowMs = 6_000L).isEmpty())
        assertTrue(tracker.evaluate("dl650", 57_317.8, overcharge, nowMs = 7_000L).isEmpty())

        // After 15 min cooldown expires -> emitted again once 3 samples persist
        assertEquals(
            1,
            tracker.evaluate("dl650", 57_317.8, overcharge, nowMs = 3_000L + REPEAT_COOLDOWN_MS + 1_000L).size
        )
    }
}
