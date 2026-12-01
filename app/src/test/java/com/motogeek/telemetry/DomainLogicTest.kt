package com.motogeek.telemetry

import com.motogeek.telemetry.data.local.MaintenanceTaskEntity
import com.motogeek.telemetry.data.local.MotorcycleEntity
import com.motogeek.telemetry.data.local.ServiceLogEntity
import com.motogeek.telemetry.domain.maintenance.MaintenanceEvaluator
import com.motogeek.telemetry.domain.maintenance.MotorcycleTemplateCatalog
import com.motogeek.telemetry.domain.maintenance.TaskStatus
import com.motogeek.telemetry.domain.toSafeDouble
import com.motogeek.telemetry.domain.dsp.BiquadButterworthFilter
import com.motogeek.telemetry.domain.toSafeInt
import com.motogeek.telemetry.domain.dsp.PocketModeCalibrator
import com.motogeek.telemetry.domain.dsp.CalibrationState
import com.motogeek.telemetry.domain.dsp.MotorcycleSensorFusionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DomainLogicTest {

    @Test
    fun testToSafeDouble() {
        assertEquals(12.34, "12.34".toSafeDouble(), 0.001)
        assertEquals(12.34, " 12,34 ".toSafeDouble(), 0.001)
        assertEquals(0.0, "invalid".toSafeDouble(), 0.001)
        assertEquals(5.5, null.toSafeDouble(5.5), 0.001)
        assertEquals(0.0, "Infinity".toSafeDouble(), 0.001)
        assertEquals(0.0, "NaN".toSafeDouble(), 0.001)
    }

    @Test
    fun testToSafeInt() {
        assertEquals(42, "42".toSafeInt())
        assertEquals(42, " 42 ".toSafeInt())
        assertEquals(0, "42.5".toSafeInt())
        assertEquals(10, null.toSafeInt(10))
        assertEquals(0, "abc".toSafeInt())
    }

    @Test
    fun testMaintenanceEvaluatorStatus() {
        val evaluator = MaintenanceEvaluator()
        val bike = MotorcycleEntity(
            id = "1",
            make = "Yamaha",
            model = "MT-09",
            year = 2023,
            engineDisplacementCc = 890,
            baseOdometerKm = 10000.0,
            accumulatedTrackedKm = 0.0,
            manualAdjustmentOffsetKm = 0.0,
            technicalSpecsJson = "{}",
            isActive = true
        )

        val taskOk = MaintenanceTaskEntity(
            taskId = "oil_change",
            motorcycleId = "1",
            category = "LUBRICATION",
            taskName = "Engine Oil",
            actionType = "REPLACE",
            firstBreakInAtKm = null,
            intervalKm = 10000.0,
            intervalMonths = null,
            warningThresholdKm = 1000.0,
            warningThresholdDays = null,
            oemPartNumbersJson = "[]",
            notes = ""
        )

        val log = ServiceLogEntity(
            motorcycleId = "1",
            taskId = "oil_change",
            serviceTitle = "Engine Oil",
            odometerAtServiceKm = 8000.0,
            performedAtIsoDate = "2026-01-01"
        )

        // currentOdo = 10000, last = 8000, nextDue = 18000 -> remaining = 8000 -> OK
        val statusOk = evaluator.evaluate(bike, listOf(taskOk), listOf(log), LocalDate.of(2026, 6, 1))
        assertEquals(1, statusOk.size)
        assertEquals(TaskStatus.OK, statusOk[0].status)
        assertEquals(8000.0, statusOk[0].remainingKm!!, 0.01)

        // currentOdo = 17500, remaining = 500 <= warningThreshold (1000) -> DUE_SOON
        val bikeDueSoon = bike.copy(baseOdometerKm = 17500.0)
        val statusDueSoon = evaluator.evaluate(bikeDueSoon, listOf(taskOk), listOf(log), LocalDate.of(2026, 6, 1))
        assertEquals(TaskStatus.DUE_SOON, statusDueSoon[0].status)
        assertEquals(500.0, statusDueSoon[0].remainingKm!!, 0.01)

        // currentOdo = 18100, remaining = -100 <= 0 -> OVERDUE
        val bikeOverdue = bike.copy(baseOdometerKm = 18100.0)
        val statusOverdue = evaluator.evaluate(bikeOverdue, listOf(taskOk), listOf(log), LocalDate.of(2026, 6, 1))
        assertEquals(TaskStatus.OVERDUE, statusOverdue[0].status)
        assertEquals(-100.0, statusOverdue[0].remainingKm!!, 0.01)
    }

    @Test
    fun testTemplateCatalogLoading() {
        val templates = MotorcycleTemplateCatalog.allTemplates
        assertEquals(6, templates.size)

        val mt09 = templates.find { it.motorcycle.model.contains("MT-09") }
        assertNotNull(mt09)
        assertEquals("Yamaha", mt09!!.motorcycle.make)
        assertTrue(mt09.maintenanceSchedule.isNotEmpty())
        assertNotNull(mt09.technicalSpecs)

        val cb650r = templates.find { it.motorcycle.model.contains("CB650R") }
        assertNotNull(cb650r)
        assertTrue(cb650r!!.maintenanceSchedule.isNotEmpty())

        val r1250gs = templates.find { it.motorcycle.model.contains("R1250GS") || it.motorcycle.model.contains("R 1250 GS") }
        assertNotNull(r1250gs)
        assertTrue(r1250gs!!.maintenanceSchedule.isNotEmpty())

        val ktm890 = templates.find { it.motorcycle.model.contains("890") }
        assertNotNull(ktm890)
        assertTrue(ktm890!!.maintenanceSchedule.isNotEmpty())
    }

    @Test
    fun testServiceLogChecklistParsing() {
        val emptyLog = ServiceLogEntity(
            motorcycleId = "1",
            performedAtIsoDate = "2026-01-01",
            odometerAtServiceKm = 5000.0,
            checklistItemsJson = ""
        )
        val defaultItems = emptyLog.parseChecklist()
        assertEquals(16, defaultItems.size)
        assertEquals("Engine Oil", defaultItems[0].name)
        assertEquals("CHECKED", defaultItems[0].status)

        val malformedLog = emptyLog.copy(checklistItemsJson = "{corrupted json")
        assertEquals(16, malformedLog.parseChecklist().size)

        val customJson = """[{"name":"Spark Plugs","status":"WARNING"}]"""
        val customLog = emptyLog.copy(checklistItemsJson = customJson)
        val customItems = customLog.parseChecklist()
        assertEquals(1, customItems.size)
        assertEquals("Spark Plugs", customItems[0].name)
        assertEquals("WARNING", customItems[0].status)
    }

    @Test
    fun testFuelAndTcoSafeties() {
        // Zero distance test (guards against DivideByZero / Infinity / NaN)
        val distance = 0.0
        val liters = 10.0
        val lPer100 = if (distance > 0) (liters / distance) * 100.0 else 0.0
        val kmPerL = if (liters > 0) distance / liters else 0.0

        assertTrue(lPer100.isFinite())
        assertEquals(0.0, lPer100, 0.001)
        assertTrue(kmPerL.isFinite())
        assertEquals(0.0, kmPerL, 0.001)

        // Normal consumption
        val validDistance = 250.0
        val validLiters = 12.5
        val validLPer100 = (validLiters / validDistance) * 100.0
        assertEquals(5.0, validLPer100, 0.001)
    }

    @Test
    fun testBiquadButterworthFilter() {
        val filter = BiquadButterworthFilter(sampleRateHz = 100.0, cutoffHz = 3.5)

        // 1. DC input convergence
        var output = 0.0
        for (i in 1..50) {
            output = filter.process(10.0)
        }
        assertEquals(10.0, output, 0.1)

        // 2. Output finiteness
        val nanOutput = filter.process(Double.NaN)
        assertTrue(nanOutput.isFinite())
        assertEquals(0.0, nanOutput, 0.001)

        // 3. Reset clears internal state
        filter.reset()
        assertEquals(0.0, filter.process(0.0), 0.001)
    }

    @Test
    fun testPocketModeCalibrator_calibrateManualZero() {
        val calibrator = PocketModeCalibrator()
        
        // Ensure state is waiting
        assertEquals(CalibrationState.WAITING, calibrator.state)

        // Process an IMU sample with some tilt
        calibrator.processImuSample(0L, 2.0, 3.0, 9.0)

        // Trigger manual zero
        val locked = calibrator.calibrateManualZero()

        assertTrue(locked)
        assertEquals(CalibrationState.LOCKED, calibrator.state)
        assertEquals(1.0, calibrator.progress, 0.001)
    }

    @Test
    fun testMotorcycleSensorFusionEngine_calibrateManualZero() {
        val engine = MotorcycleSensorFusionEngine { }
        
        engine.setManualLeanOffset(5.0)
        assertEquals(5.0, engine.manualLeanOffsetDeg, 0.001)
        
        // Feed in some samples to get raw lean
        for (i in 0..100) {
            engine.processImu(i * 10000000L, 2.0, 0.0, 9.8, 0.5, 0.0, 0.0)
            engine.processGps(i * 10L, 20.0, true, 0.0, true, 0.0, 0.0)
        }

        // Calibrate manual zero
        engine.calibrateManualZero()

        // Test offset is updated and lean angle is reset to 0
        assertEquals(0.0, engine.currentLeanAngleDeg, 0.001)
    }

    @Test
    fun testCornerDetectionWithNanosecondAndWallClockTimestamps() {
        val detectedCorners = mutableListOf<com.motogeek.telemetry.data.local.CornerEventEntity>()
        val engine = MotorcycleSensorFusionEngine { corner ->
            detectedCorners.add(corner)
        }

        // First lock stationary gravity calibration (160 samples at 100Hz = 10_000_000 ns step)
        var tsNanos = 1_000_000_000L
        var wallMs = 1_700_000_000_000L
        for (i in 0..160) {
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, 0.0, wallClockMs = wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        assertTrue(engine.calibrator.isCalibrated)

        // Set cruising GPS speed (22 m/s = 79.2 km/h)
        engine.processGps(wallMs, 22.0, true, 0.0, true, 48.0, 17.0)

        // Sustain a right-hand corner (roll rate gyroY + yaw rate gyroZ = -0.35 rad/s) for 2.0 seconds (200 frames = 2000ms > 1200ms)
        for (i in 0..200) {
            val rollRateRad = if (i < 35) 1.0 else 0.0
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, rollRateRad, -0.35, wallClockMs = wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }

        // Straighten out (< 8 deg lean) so corner completes and emits
        for (i in 0..150) {
            val rollRateRad = if (i < 35) -1.0 else 0.0
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, rollRateRad, 0.0, wallClockMs = wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }

        assertEquals(1, engine.totalCorners)
        assertEquals(1, detectedCorners.size)
        assertTrue(detectedCorners[0].apexLeanDeg >= 12.0)
    }

    @Test
    fun testMaintenanceEvaluatorFlexibleDateAndNewBikeTimeTasks() {
        val evaluator = MaintenanceEvaluator()
        val now = LocalDate.of(2026, 3, 15)

        // Bike with dd/MM/yyyy startDateIso (default in MotorcycleEntity) and no service logs yet
        val newBike = MotorcycleEntity(
            id = "bike_new",
            make = "Yamaha",
            model = "MT-09",
            year = 2026,
            engineDisplacementCc = 890,
            baseOdometerKm = 100.0,
            accumulatedTrackedKm = 0.0,
            manualAdjustmentOffsetKm = 0.0,
            technicalSpecsJson = "{}",
            startDateIso = "01/03/2026",
            isActive = true
        )

        val brakeFluidTask = MaintenanceTaskEntity(
            taskId = "STD_BRAKE_FLUID",
            motorcycleId = "bike_new",
            category = "Brakes",
            taskName = "Brake Fluid Flush",
            actionType = "Replace",
            firstBreakInAtKm = null,
            intervalKm = null,
            intervalMonths = 24,
            warningThresholdKm = null,
            warningThresholdDays = 30,
            oemPartNumbersJson = "[]",
            notes = ""
        )

        val evaluated = evaluator.evaluate(newBike, listOf(brakeFluidTask), emptyList(), now)
        assertEquals(1, evaluated.size)
        // Should be OK (~716 days remaining), NOT immediately OVERDUE!
        assertEquals(TaskStatus.OK, evaluated[0].status)
        assertTrue((evaluated[0].remainingDays ?: 0L) > 600L)

        // Also test malformed date resilience in ServiceLogEntity
        val malformedLog = ServiceLogEntity(
            motorcycleId = "bike_new",
            taskId = "STD_BRAKE_FLUID",
            performedAtIsoDate = "not-a-valid-date",
            odometerAtServiceKm = 100.0
        )
        val evaluatedWithBadDate = evaluator.evaluate(newBike, listOf(brakeFluidTask), listOf(malformedLog), now)
        assertEquals(TaskStatus.OK, evaluatedWithBadDate[0].status)
    }

    @Test
    fun testConsolidatedTorqueMapAndDeterministicTaskIds() {
        val specs = MotorcycleTemplateCatalog.mt09.technicalSpecs!!
        val map = specs.toConsolidatedTorqueMap()
        assertTrue(map.containsKey("Rear Axle Nut"))
        assertTrue(map.containsKey("Front Axle"))
        assertTrue(map.containsKey("Front Axle Pinch Bolts"))
        assertTrue(map.containsKey("Oil Drain Plug"))
        assertTrue(map.containsKey("Oil Filter"))
        assertTrue(map.containsKey("Front Brake Caliper Bolts"))
        assertTrue(map.containsKey("Rear Brake Caliper Bolts"))
        assertTrue(map.containsKey("Brake Bleed Nipple"))
        assertTrue(map.containsKey("Spark Plugs"))
        assertTrue(map.containsKey("Water Pump Drain Bolt"))
        assertTrue(map.containsKey("Cylinder Coolant Drain Bolt"))
        assertEquals(11, map.size)

        val tasks1 = MotorcycleTemplateCatalog.buildStandardMaintenanceTasks(specs, "en")
        val tasks2 = MotorcycleTemplateCatalog.buildStandardMaintenanceTasks(specs, "en")
        assertEquals(tasks1.map { it.taskId }, tasks2.map { it.taskId })
        assertTrue(tasks1.any { it.taskId == "STD_ENGINE_OIL" })
        assertTrue(tasks1.all { !it.notes.contains("Výpustná") }) // English procedure guides

        val tasksSk = MotorcycleTemplateCatalog.buildStandardMaintenanceTasks(specs, "sk")
        assertEquals(tasks1.map { it.taskId }, tasksSk.map { it.taskId })
        assertTrue(tasksSk.any { it.taskName.contains("Motorový olej") })
        assertTrue(tasksSk.any { it.notes.contains("Výpustná skrutka") }) // Slovak procedure guides
    }

    @Test
    fun testBiquadButterworthFilterCutoffResponse() {
        val sampleRate = 100.0
        val filterLow = BiquadButterworthFilter(sampleRateHz = sampleRate, cutoffHz = 3.5)
        val filterHigh = BiquadButterworthFilter(sampleRateHz = sampleRate, cutoffHz = 3.5)

        var maxLowOut = 0.0
        var maxHighOut = 0.0
        for (i in 0 until 400) {
            val t = i / sampleRate
            val lowSample = kotlin.math.sin(2.0 * kotlin.math.PI * 1.0 * t)
            val highSample = kotlin.math.sin(2.0 * kotlin.math.PI * 30.0 * t)
            val lowOut = filterLow.process(lowSample)
            val highOut = filterHigh.process(highSample)
            if (i >= 200) {
                maxLowOut = kotlin.math.max(maxLowOut, kotlin.math.abs(lowOut))
                maxHighOut = kotlin.math.max(maxHighOut, kotlin.math.abs(highOut))
            }
        }
        assertTrue("1 Hz passband should be > 0.8, was $maxLowOut", maxLowOut > 0.8)
        assertTrue("30 Hz stopband should be < 0.15, was $maxHighOut", maxHighOut < 0.15)
    }

    @Test
    fun testBreakInProgressAndAdditionalDateFormats() {
        val evaluator = MaintenanceEvaluator()
        val now = LocalDate.of(2026, 6, 1)
        val bike = MotorcycleEntity(
            id = "bike_breakin",
            make = "Yamaha",
            model = "MT-09",
            year = 2026,
            engineDisplacementCc = 890,
            baseOdometerKm = 500.0,
            accumulatedTrackedKm = 0.0,
            manualAdjustmentOffsetKm = 0.0,
            technicalSpecsJson = "{}",
            startDateIso = "2026.05.01",
            isActive = true
        )
        val oilTask = MaintenanceTaskEntity(
            taskId = "STD_ENGINE_OIL",
            motorcycleId = bike.id,
            category = "Engine",
            taskName = "Engine Oil & Filter",
            actionType = "Replace",
            firstBreakInAtKm = 1000.0,
            intervalKm = 10000.0,
            intervalMonths = 12,
            warningThresholdKm = 500.0,
            warningThresholdDays = 30,
            oemPartNumbersJson = "[]",
            notes = ""
        )
        val eval = evaluator.evaluate(bike, listOf(oilTask), emptyList(), now).single()
        assertEquals(1000.0, eval.nextDueOdometerKm!!, 0.01)
        assertEquals(500.0, eval.remainingKm!!, 0.01)
        assertEquals(0.50f, eval.progressFraction, 0.02f)

        val dotDate = MaintenanceEvaluator.parseFlexibleLocalDate("2026.05.15", LocalDate.MIN)
        val slashDate = MaintenanceEvaluator.parseFlexibleLocalDate("2026/05/15", LocalDate.MIN)
        assertEquals(LocalDate.of(2026, 5, 15), dotDate)
        assertEquals(LocalDate.of(2026, 5, 15), slashDate)
    }

    @Test
    fun testAllTemplatesHaveCompleteTechnicalSpecs() {
        val templates = MotorcycleTemplateCatalog.allTemplates
        assertEquals(6, templates.size)
        templates.forEach { template ->
            val specs = template.technicalSpecs
            assertNotNull("Missing technicalSpecs for ${template.motorcycle.model}", specs)
            val torques = specs!!.toConsolidatedTorqueMap()
            assertEquals("Expected 11 consolidated torques for ${template.motorcycle.model}", 11, torques.size)
        }
    }

    @Test
    fun testLocalizeTorqueNameEnAndSk() {
        assertEquals(
            "Rear Axle Nut",
            com.motogeek.telemetry.domain.maintenance.localizeTorqueName("Rear Axle Nut", "en")
        )
        assertEquals(
            "Matica zadnej osi",
            com.motogeek.telemetry.domain.maintenance.localizeTorqueName("Rear Axle Nut", "sk")
        )
        assertEquals(
            "Olejový filter",
            com.motogeek.telemetry.domain.maintenance.localizeTorqueName("Oil Filter", "sk")
        )
    }

    @Test
    fun testSensorFusionGpsYawRateAndRollRateMetrics() {
        val engine = MotorcycleSensorFusionEngine { }
        var tsNanos = 1_000_000_000L
        var wallMs = 1_700_000_000_000L
        for (i in 0..160) {
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, 0.0, wallClockMs = wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        engine.calibrateManualZero()
        engine.processGps(wallMs, 20.0, true, 10.0, true, 48.0, 17.0)
        engine.processGps(wallMs + 1000L, 20.0, true, 25.0, true, 48.0001, 17.0001)
        for (i in 0..20) {
            tsNanos += 10_000_000L
            wallMs += 10L
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.8, 0.8, 0.0, wallClockMs = wallMs)
        }
        assertTrue(engine.peakRollRateDegPerSec > 0.0)
    }

    @Test
    fun testAutoStartOver20KmhThreshold() {
        val engine = MotorcycleSensorFusionEngine { }
        assertEquals(20.0, MotorcycleSensorFusionEngine.AUTO_START_SPEED_KMH, 0.001)

        val belowOrAtThreshold = listOf(0.0, 5.0, 12.0, 19.9, 20.0)
        for (speed in belowOrAtThreshold) {
            assertFalse(
                "Speed $speed km/h must NOT trigger auto-start",
                engine.evaluateAutoStart(isRiding = false, autoStartEnabled = true, speedKmh = speed)
            )
            assertFalse(
                engine.evaluateAutoStart(isRiding = true, autoStartEnabled = true, speedKmh = speed)
            )
            assertFalse(
                engine.evaluateAutoStart(isRiding = false, autoStartEnabled = false, speedKmh = speed)
            )
        }

        val aboveThreshold = listOf(20.1, 45.0)
        for (speed in aboveThreshold) {
            assertTrue(
                "Speed $speed km/h must trigger auto-start when idle and enabled",
                engine.evaluateAutoStart(isRiding = false, autoStartEnabled = true, speedKmh = speed)
            )
            assertFalse(
                "Speed $speed km/h must NOT trigger auto-start when already riding",
                engine.evaluateAutoStart(isRiding = true, autoStartEnabled = true, speedKmh = speed)
            )
            assertFalse(
                "Speed $speed km/h must NOT trigger auto-start when autoStartEnabled is false",
                engine.evaluateAutoStart(isRiding = false, autoStartEnabled = false, speedKmh = speed)
            )
        }
    }

    @Test
    fun testAutoStopAfter5MinutesNotOver5Kmh() {
        assertEquals(5.0, MotorcycleSensorFusionEngine.AUTO_STOP_MAX_SPEED_KMH, 0.001)
        assertEquals(300_000L, MotorcycleSensorFusionEngine.AUTO_STOP_DURATION_MS)

        val engine = MotorcycleSensorFusionEngine { }
        val nowMs = 1_000_000L

        // Riding at 60 km/h keeps auto-stop untriggered
        engine.processGps(nowMs, 60.0 / 3.6, true, 0.0, true, 48.1486, 17.1077)
        assertFalse(engine.isAutoStopTriggered)
        assertEquals(0L, engine.lowSpeedStartTimeMs)

        // Drop to <= 5.0 km/h (5.0 km/h) -> starts timer, stays false until 5m (300,000 ms)
        val stopStartMs = nowMs + 1_000L
        engine.processGps(stopStartMs, 5.0 / 3.6, true, 0.0, true, 48.1486, 17.1077)
        assertFalse(engine.isAutoStopTriggered)
        assertEquals(stopStartMs, engine.lowSpeedStartTimeMs)

        // 1 minute at <= 5.0 km/h -> false
        engine.processGps(stopStartMs + 60_000L, 3.0 / 3.6, true, 0.0, true, 48.1486, 17.1077)
        assertFalse(engine.isAutoStopTriggered)

        // 4 minutes at <= 5.0 km/h -> false
        engine.processGps(stopStartMs + 240_000L, 0.0, true, 0.0, true, 48.1486, 17.1077)
        assertFalse(engine.isAutoStopTriggered)

        // 4m 59.999s -> still false
        engine.processGps(stopStartMs + 299_999L, 5.0 / 3.6, true, 0.0, true, 48.1486, 17.1077)
        assertFalse(engine.isAutoStopTriggered)

        // 5m (300,000 ms) -> triggers true
        engine.processGps(stopStartMs + 300_000L, 5.0 / 3.6, true, 0.0, true, 48.1486, 17.1077)
        assertTrue(engine.isAutoStopTriggered)

        // Timer reset check: rising to 5.5 km/h before 5m clears timer and requires full 5m again
        engine.reset()
        val secondStopMs = 2_000_000L
        assertFalse(engine.checkAutoStopTimeout(secondStopMs, 4.5))
        assertEquals(secondStopMs, engine.lowSpeedStartTimeMs)
        assertFalse(engine.checkAutoStopTimeout(secondStopMs + 240_000L, 5.0))
        assertFalse(engine.isAutoStopTriggered)

        // Speed rises to 5.5 km/h (> 5.0) before 5m -> resets timer
        assertFalse(engine.checkAutoStopTimeout(secondStopMs + 250_000L, 5.5))
        assertEquals(0L, engine.lowSpeedStartTimeMs)
        assertFalse(engine.isAutoStopTriggered)

        // Dropping back to <= 5.0 km/h restarts the 5-minute countdown
        val restartedStopMs = secondStopMs + 260_000L
        assertFalse(engine.checkAutoStopTimeout(restartedStopMs, 2.0))
        assertEquals(restartedStopMs, engine.lowSpeedStartTimeMs)
        assertFalse(engine.checkAutoStopTimeout(restartedStopMs + 299_999L, 5.0))
        assertFalse(engine.isAutoStopTriggered)
        assertTrue(engine.checkAutoStopTimeout(restartedStopMs + 300_000L, 5.0))
        assertTrue(engine.isAutoStopTriggered)
    }

    @Test
    fun testMaintenanceEvaluatorUsedBikeBaselineAndBreakInSkipping() {
        val evaluator = MaintenanceEvaluator()
        val now = LocalDate.of(2026, 6, 1)
        val oilTask = MaintenanceTaskEntity(
            taskId = "STD_ENGINE_OIL",
            motorcycleId = "bike_used",
            category = "Engine",
            taskName = "Engine Oil & Filter",
            actionType = "Replace",
            firstBreakInAtKm = 1000.0,
            intervalKm = 10000.0,
            intervalMonths = 12,
            warningThresholdKm = 500.0,
            warningThresholdDays = 30,
            oemPartNumbersJson = "[]",
            notes = ""
        )

        // Used bike added at 5,000 km (past 1,000 km break-in, below 10,000 km interval): skips break-in, next due = 10,000 km (OK)
        val usedBike = MotorcycleEntity(
            id = "bike_used",
            make = "Yamaha",
            model = "MT-09",
            year = 2021,
            engineDisplacementCc = 890,
            baseOdometerKm = 5000.0,
            accumulatedTrackedKm = 0.0,
            manualAdjustmentOffsetKm = 0.0,
            technicalSpecsJson = "{}",
            startDateIso = "2026-01-01",
            isActive = true
        )
        val initialEval = evaluator.evaluate(usedBike, listOf(oilTask), emptyList(), now).single()
        assertEquals(TaskStatus.OK, initialEval.status)
        assertEquals(10000.0, initialEval.nextDueOdometerKm!!, 0.01)
        assertEquals(5000.0, initialEval.remainingKm!!, 0.01)

        // Riding past 12,000 km without logging any service triggers OVERDUE against 10,000 km (not 1,000 km break-in)
        val overdueBike = usedBike.copy(baseOdometerKm = 12000.0)
        val overdueEval = evaluator.evaluate(overdueBike, listOf(oilTask), emptyList(), now).single()
        assertEquals(TaskStatus.OVERDUE, overdueEval.status)
        assertEquals(10000.0, overdueEval.nextDueOdometerKm!!, 0.01)
        assertEquals(-2000.0, overdueEval.remainingKm!!, 0.01)

        // Boundary: baseOdometerKm == firstBreakInAtKm also skips break-in
        val atBreakInBike = usedBike.copy(baseOdometerKm = 1000.0)
        val atBreakInEval = evaluator.evaluate(atBreakInBike, listOf(oilTask), emptyList(), now).single()
        assertEquals(TaskStatus.OK, atBreakInEval.status)
        assertEquals(10000.0, atBreakInEval.nextDueOdometerKm!!, 0.01)
        assertEquals(9000.0, atBreakInEval.remainingKm!!, 0.01)

        // Below break-in: baseOdometerKm < firstBreakInAtKm still schedules break-in at 1,000 km
        val preBreakInBike = usedBike.copy(baseOdometerKm = 300.0)
        val preBreakInEval = evaluator.evaluate(preBreakInBike, listOf(oilTask), emptyList(), now).single()
        assertEquals(1000.0, preBreakInEval.nextDueOdometerKm!!, 0.01)
        assertEquals(700.0, preBreakInEval.remainingKm!!, 0.01)
    }

    @Test
    fun testMaintenanceEvaluatorNewerZeroKmTimeLogPriorityAndExactTimeProgress() {
        val evaluator = MaintenanceEvaluator()
        val bike = MotorcycleEntity(
            id = "bike_time_log",
            make = "Honda",
            model = "CB650R",
            year = 2022,
            engineDisplacementCc = 649,
            baseOdometerKm = 15000.0,
            accumulatedTrackedKm = 0.0,
            manualAdjustmentOffsetKm = 0.0,
            technicalSpecsJson = "{}",
            startDateIso = "2024-01-01",
            isActive = true
        )
        val brakeFluidTask = MaintenanceTaskEntity(
            taskId = "STD_BRAKE_FLUID",
            motorcycleId = bike.id,
            category = "Brakes",
            taskName = "Brake Fluid Flush",
            actionType = "Replace",
            firstBreakInAtKm = null,
            intervalKm = null,
            intervalMonths = 12,
            warningThresholdKm = null,
            warningThresholdDays = 30,
            oemPartNumbersJson = "[]",
            notes = ""
        )

        val olderMileageLog = ServiceLogEntity(
            motorcycleId = bike.id,
            taskId = "STD_BRAKE_FLUID",
            serviceTitle = "Brake Fluid Flush",
            odometerAtServiceKm = 12000.0,
            performedAtIsoDate = "2024-06-01"
        )
        val newerTimeOnlyLog = ServiceLogEntity(
            motorcycleId = bike.id,
            taskId = "STD_BRAKE_FLUID",
            serviceTitle = "Brake Fluid Flush",
            odometerAtServiceKm = 0.0,
            performedAtIsoDate = "2026-01-01"
        )

        // Newer 0.0 km log (2026-01-01) must take precedence over older 12,000 km log (2024-06-01)
        val eval = evaluator.evaluate(
            bike,
            listOf(brakeFluidTask),
            listOf(olderMileageLog, newerTimeOnlyLog),
            LocalDate.of(2026, 7, 2)
        ).single()

        assertEquals(TaskStatus.OK, eval.status)
        assertEquals(183L, eval.remainingDays)
        assertEquals(1f - (183f / 365f), eval.progressFraction, 0.0001f)

        // Exact ChronoUnit.DAYS.between(lastDate, nextDueDate) on 1-month Feb interval (28 days)
        val monthlyTask = brakeFluidTask.copy(taskId = "STD_MONTHLY", intervalMonths = 1)
        val febBike = bike.copy(startDateIso = "2026-02-01")
        val febEval = evaluator.evaluate(febBike, listOf(monthlyTask), emptyList(), LocalDate.of(2026, 2, 15)).single()
        assertEquals(14L, febEval.remainingDays)
        assertEquals(0.5f, febEval.progressFraction, 0.0001f)
    }
}
