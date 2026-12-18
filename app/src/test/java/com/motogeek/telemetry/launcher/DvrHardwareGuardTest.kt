package com.motogeek.telemetry.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DvrHardwareGuardTest {

    @Test
    fun evaluateEnforcesBootSettleThresholdUnlessForced() {
        val early = DvrHardwareSnapshot(
            uptimeMs = DvrHardwareGuard.MIN_UPTIME_MS - 1L,
            socTempC = 50,
            cpuTempStatus = 0,
            memAvailableMb = 1024
        )
        val autoDecision = DvrHardwareGuard.evaluate(early, force = false)
        assertFalse(autoDecision.allowed)
        assertEquals("boot_settle", autoDecision.reason)

        val forcedDecision = DvrHardwareGuard.evaluate(early, force = true)
        assertTrue(forcedDecision.allowed)
        assertEquals("ok", forcedDecision.reason)

        val settled = early.copy(uptimeMs = DvrHardwareGuard.MIN_UPTIME_MS)
        assertTrue(DvrHardwareGuard.evaluate(settled, force = false).allowed)
    }

    @Test
    fun evaluateDeniesOnCpuTempStatusAboveZeroEvenWhenForced() {
        val snapshot = DvrHardwareSnapshot(
            uptimeMs = 300_000L,
            socTempC = 55,
            cpuTempStatus = 1,
            memAvailableMb = 1024
        )
        val autoDecision = DvrHardwareGuard.evaluate(snapshot, force = false)
        assertFalse(autoDecision.allowed)
        assertEquals("cpu_temp_status", autoDecision.reason)

        val forcedDecision = DvrHardwareGuard.evaluate(snapshot, force = true)
        assertFalse(forcedDecision.allowed)
        assertEquals("cpu_temp_status", forcedDecision.reason)
    }

    @Test
    fun evaluateEnforcesAutoVsForceThermalCeilings() {
        val atAutoCeiling = DvrHardwareSnapshot(
            uptimeMs = 300_000L,
            socTempC = DvrHardwareGuard.MAX_AUTO_SOC_TEMP_C,
            cpuTempStatus = 0,
            memAvailableMb = 1024
        )
        val autoBlocked = DvrHardwareGuard.evaluate(atAutoCeiling, force = false)
        assertFalse(autoBlocked.allowed)
        assertEquals("thermal_68C", autoBlocked.reason)

        val forcedAllowed = DvrHardwareGuard.evaluate(atAutoCeiling, force = true)
        assertTrue(forcedAllowed.allowed)
        assertEquals("ok", forcedAllowed.reason)

        val belowAutoCeiling = atAutoCeiling.copy(socTempC = DvrHardwareGuard.MAX_AUTO_SOC_TEMP_C - 1)
        assertTrue(DvrHardwareGuard.evaluate(belowAutoCeiling, force = false).allowed)

        val atForceCeiling = atAutoCeiling.copy(socTempC = DvrHardwareGuard.MAX_FORCE_SOC_TEMP_C)
        val forcedBlocked = DvrHardwareGuard.evaluate(atForceCeiling, force = true)
        assertFalse(forcedBlocked.allowed)
        assertEquals("thermal_74C", forcedBlocked.reason)

        val unknownTemp = atAutoCeiling.copy(socTempC = null)
        assertTrue(DvrHardwareGuard.evaluate(unknownTemp, force = false).allowed)
    }

    @Test
    fun evaluateEnforcesMinMemAvailableThreshold() {
        val lowRam = DvrHardwareSnapshot(
            uptimeMs = 300_000L,
            socTempC = 55,
            cpuTempStatus = 0,
            memAvailableMb = DvrHardwareGuard.MIN_MEM_AVAILABLE_MB - 1
        )
        val autoBlocked = DvrHardwareGuard.evaluate(lowRam, force = false)
        assertFalse(autoBlocked.allowed)
        assertEquals("low_ram_649MB", autoBlocked.reason)

        val forcedBlocked = DvrHardwareGuard.evaluate(lowRam, force = true)
        assertFalse(forcedBlocked.allowed)
        assertEquals("low_ram_649MB", forcedBlocked.reason)

        val okRam = lowRam.copy(memAvailableMb = DvrHardwareGuard.MIN_MEM_AVAILABLE_MB)
        assertTrue(DvrHardwareGuard.evaluate(okRam, force = false).allowed)

        val unknownRam = lowRam.copy(memAvailableMb = null)
        assertTrue(DvrHardwareGuard.evaluate(unknownRam, force = false).allowed)
    }

    @Test
    fun parseMemAvailableMbExtractsAndConvertsKbToMb() {
        val procMemInfo = """
            MemTotal:        2048000 kB
            MemFree:          120000 kB
            MemAvailable:     901120 kB
            Buffers:           32000 kB
        """.trimIndent()
        assertEquals(880, DvrHardwareGuard.parseMemAvailableMb(procMemInfo))
        assertNull(DvrHardwareGuard.parseMemAvailableMb("MemTotal: 2048000 kB"))
        assertNull(DvrHardwareGuard.parseMemAvailableMb(""))
        assertNull(DvrHardwareGuard.parseMemAvailableMb(null))
    }

    @Test
    fun companionRotationWrapsAroundAndHandlesOutOfRangeIndices() {
        assertEquals(0, DvrHardwareGuard.nextCompanionIndex(-3, 4))
        assertEquals(0, DvrHardwareGuard.nextCompanionIndex(0, 4))
        assertEquals(3, DvrHardwareGuard.nextCompanionIndex(3, 4))
        assertEquals(1, DvrHardwareGuard.nextCompanionIndex(5, 4))
        assertEquals(0, DvrHardwareGuard.nextCompanionIndex(2, 0))

        assertEquals(1, DvrHardwareGuard.advanceCompanionIndex(0, 4))
        assertEquals(2, DvrHardwareGuard.advanceCompanionIndex(1, 4))
        assertEquals(3, DvrHardwareGuard.advanceCompanionIndex(2, 4))
        assertEquals(0, DvrHardwareGuard.advanceCompanionIndex(3, 4))
        assertEquals(1, DvrHardwareGuard.advanceCompanionIndex(-1, 4))
        assertEquals(0, DvrHardwareGuard.advanceCompanionIndex(0, 0))
    }
}
