package com.motogeek.telemetry.launcher

import com.motogeek.telemetry.launcher.ui.BootProgressEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootProgressHeaderTest {

    @Test
    fun initialBootStartsAtSysStageAndVisible() {
        val state = BootProgressEvaluator.evaluate(
            mapReady = false,
            dvrRecording = false,
            gpsLocked = false,
            elapsedMs = 0L,
            bootIndex = 0
        )
        assertEquals(0.20f, state.progress, 0.001f)
        assertEquals("SYS", state.activeStageLabel)
        assertEquals("V-STROM 650 • OFFLINE NAV READY", state.motto)
        assertTrue(state.visible)
    }

    @Test
    fun milestonesAdvanceThroughMapDvrGpsReady() {
        val mapStage = BootProgressEvaluator.evaluate(
            mapReady = true,
            dvrRecording = false,
            gpsLocked = false,
            elapsedMs = 400L,
            bootIndex = 1
        )
        assertEquals(0.50f, mapStage.progress, 0.001f)
        assertEquals("MAP", mapStage.activeStageLabel)
        assertTrue(mapStage.visible)

        val dvrStage = BootProgressEvaluator.evaluate(
            mapReady = true,
            dvrRecording = true,
            gpsLocked = false,
            elapsedMs = 1_500L,
            bootIndex = 1
        )
        assertEquals(0.72f, dvrStage.progress, 0.001f)
        assertEquals("DVR", dvrStage.activeStageLabel)
        assertTrue(dvrStage.visible)

        val gpsStage = BootProgressEvaluator.evaluate(
            mapReady = true,
            dvrRecording = false,
            gpsLocked = true,
            elapsedMs = 2_500L,
            bootIndex = 1
        )
        assertEquals(0.88f, gpsStage.progress, 0.001f)
        assertEquals("GPS", gpsStage.activeStageLabel)
        assertTrue(gpsStage.visible)

        val readyStage = BootProgressEvaluator.evaluate(
            mapReady = true,
            dvrRecording = true,
            gpsLocked = true,
            elapsedMs = 3_000L,
            bootIndex = 1
        )
        assertEquals(1.00f, readyStage.progress, 0.001f)
        assertEquals("READY", readyStage.activeStageLabel)
        assertTrue(readyStage.visible)
    }

    @Test
    fun reachesReadyAtTwelveSecondsEvenIfSubsystemsIncomplete() {
        val timeoutReady = BootProgressEvaluator.evaluate(
            mapReady = false,
            dvrRecording = false,
            gpsLocked = false,
            elapsedMs = 12_000L,
            bootIndex = 2
        )
        assertEquals(1.00f, timeoutReady.progress, 0.001f)
        assertEquals("READY", timeoutReady.activeStageLabel)
        assertTrue(timeoutReady.visible)
    }

    @Test
    fun autoHidesAfterDelayFollowingReadyAndAtFourteenSeconds() {
        val beforeHide = BootProgressEvaluator.evaluate(
            mapReady = true,
            dvrRecording = true,
            gpsLocked = true,
            elapsedMs = 4_499L,
            bootIndex = 0,
            readyAtElapsedMs = 3_000L
        )
        assertTrue(beforeHide.visible)

        val afterEarlyReadyHide = BootProgressEvaluator.evaluate(
            mapReady = true,
            dvrRecording = true,
            gpsLocked = true,
            elapsedMs = 4_500L,
            bootIndex = 0,
            readyAtElapsedMs = 3_000L
        )
        assertFalse(afterEarlyReadyHide.visible)

        val afterTimeoutHide = BootProgressEvaluator.evaluate(
            mapReady = false,
            dvrRecording = false,
            gpsLocked = false,
            elapsedMs = 13_500L,
            bootIndex = 0
        )
        assertFalse(afterTimeoutHide.visible)

        val hardCapHide = BootProgressEvaluator.evaluate(
            mapReady = false,
            dvrRecording = false,
            gpsLocked = false,
            elapsedMs = 14_000L,
            bootIndex = 0
        )
        assertFalse(hardCapHide.visible)
    }

    @Test
    fun mottosRotateAcrossAllSixVariantsSafely() {
        val expected = listOf(
            "V-STROM 650 • OFFLINE NAV READY",
            "DL650 • ZERO-DATA COCKPIT",
            "ADVENTURE TELEMETRY • ARMED",
            "TWISTIES MODE • SENSORS LIVE",
            "DUAL-CAM DVR • GUARDING RIDE",
            "SUZUKI V-TWIN • READY TO ROLL"
        )
        expected.forEachIndexed { idx, motto ->
            val state = BootProgressEvaluator.evaluate(false, false, false, 0L, idx)
            assertEquals(motto, state.motto)
        }
        assertEquals(expected[0], BootProgressEvaluator.evaluate(false, false, false, 0L, 6).motto)
        assertEquals(expected[5], BootProgressEvaluator.evaluate(false, false, false, 0L, -1).motto)
    }
}
