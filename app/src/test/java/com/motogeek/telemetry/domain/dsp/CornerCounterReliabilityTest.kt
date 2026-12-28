package com.motogeek.telemetry.domain.dsp

import com.motogeek.telemetry.data.local.CornerEventEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CornerCounterReliabilityTest {

    @Test
    fun seedCornerCounts_restoresTotals() {
        val engine = MotorcycleSensorFusionEngine {}
        engine.seedCornerCounts(total = 42, left = 19, right = 23)
        assertEquals(42, engine.totalCorners)
        assertEquals(19, engine.leftCorners)
        assertEquals(23, engine.rightCorners)
    }

    @Test
    fun resetPreserveCalibration_keepsLockedCalibratorAndManualOffset() {
        val engine = MotorcycleSensorFusionEngine {}
        engine.calibrateManualZero()
        engine.setManualLeanOffset(4.5)
        assertTrue(engine.calibrator.isCalibrated)

        engine.reset(preserveCalibration = true)
        assertTrue(engine.calibrator.isCalibrated)
        assertEquals(4.5, engine.manualLeanOffsetDeg, 0.001)

        engine.reset(preserveCalibration = false)
        assertFalse(engine.calibrator.isCalibrated)
        assertEquals(0.0, engine.manualLeanOffsetDeg, 0.001)
    }

    @Test
    fun cornerStateMachine_handlesBriefDipAndCountsWithGyrolessHold() {
        val events = mutableListOf<CornerEventEntity>()
        val engine = MotorcycleSensorFusionEngine { events.add(it) }
        engine.hasHardwareGyroscope = false
        engine.calibrateManualZero()

        val field = MotorcycleSensorFusionEngine::class.java.getDeclaredField("currentLeanAngleDeg")
        field.isAccessible = true
        val method = MotorcycleSensorFusionEngine::class.java.getDeclaredMethod(
            "updateCornerStateMachine",
            Long::class.javaPrimitiveType,
            Double::class.javaPrimitiveType
        )
        method.isAccessible = true

        // Enter right turn (> 10 deg)
        field.setDouble(engine, 18.0)
        method.invoke(engine, 0L, 12.0)

        // Brief 100 ms bump dip below 6 deg (< 250 ms grace) -> should NOT abort
        field.setDouble(engine, 2.0)
        method.invoke(engine, 300L, -10.0)
        field.setDouble(engine, 22.0)
        method.invoke(engine, 400L, 10.0)

        // Hold past 800 ms gyro-less confirmation threshold
        method.invoke(engine, 900L, 0.0)

        // Exit straight past 200 ms exit grace
        field.setDouble(engine, 1.0)
        method.invoke(engine, 1_100L, -10.0)
        method.invoke(engine, 1_350L, 0.0)

        assertEquals(1, engine.totalCorners)
        assertEquals(0, engine.leftCorners)
        assertEquals(1, engine.rightCorners)
        assertEquals(1, events.size)
        assertEquals("RIGHT", events.first().direction)
    }
}
