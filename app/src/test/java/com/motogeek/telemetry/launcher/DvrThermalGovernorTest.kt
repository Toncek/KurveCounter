package com.motogeek.telemetry.launcher

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DvrThermalGovernorTest {

    @After
    fun tearDown() {
        DvrThermalGovernor.currentDecision = ThermalGovernorDecision()
        DvrThermalGovernor.resetHeadroomCacheForTest()
    }

    @Test
    fun normalToWarmAndRecoveryFollows72And67Hysteresis() {
        val belowWarm = DvrThermalGovernor.evaluate(71, null, 0, ThermalTier.NORMAL)
        assertEquals(ThermalTier.NORMAL, belowWarm.tier)
        assertEquals(20, belowWarm.targetMapFps)
        assertEquals(1.0f, belowWarm.dimMultiplier, 0.001f)
        assertFalse(belowWarm.pauseDriveOffload)

        val enterWarm = DvrThermalGovernor.evaluate(72, null, 0, ThermalTier.NORMAL)
        assertEquals(ThermalTier.WARM, enterWarm.tier)
        assertEquals(10, enterWarm.targetMapFps)
        assertEquals(1.0f, enterWarm.dimMultiplier, 0.001f)
        assertFalse(enterWarm.pauseDriveOffload)

        val stayWarmAt71 = DvrThermalGovernor.evaluate(71, null, 0, ThermalTier.WARM)
        assertEquals(ThermalTier.WARM, stayWarmAt71.tier)

        val stayWarmAt67 = DvrThermalGovernor.evaluate(67, null, 0, ThermalTier.WARM)
        assertEquals(ThermalTier.WARM, stayWarmAt67.tier)

        val exitWarmAt66 = DvrThermalGovernor.evaluate(66, null, 0, ThermalTier.WARM)
        assertEquals(ThermalTier.NORMAL, exitWarmAt66.tier)
        assertEquals(20, exitWarmAt66.targetMapFps)
    }

    @Test
    fun warmToHotAndRecoveryFollows78And73Hysteresis() {
        val stayWarmAt77 = DvrThermalGovernor.evaluate(77, null, 0, ThermalTier.WARM)
        assertEquals(ThermalTier.WARM, stayWarmAt77.tier)
        assertFalse(stayWarmAt77.pauseDriveOffload)

        val enterHotAt78 = DvrThermalGovernor.evaluate(78, null, 0, ThermalTier.WARM)
        assertEquals(ThermalTier.HOT, enterHotAt78.tier)
        assertEquals(5, enterHotAt78.targetMapFps)
        assertEquals(0.80f, enterHotAt78.dimMultiplier, 0.001f)
        assertTrue(enterHotAt78.pauseDriveOffload)

        val stayHotAt77 = DvrThermalGovernor.evaluate(77, null, 0, ThermalTier.HOT)
        assertEquals(ThermalTier.HOT, stayHotAt77.tier)
        assertTrue(stayHotAt77.pauseDriveOffload)

        val stayHotAt73 = DvrThermalGovernor.evaluate(73, null, 0, ThermalTier.HOT)
        assertEquals(ThermalTier.HOT, stayHotAt73.tier)
        assertTrue(stayHotAt73.pauseDriveOffload)

        val stepDownToWarmAt72 = DvrThermalGovernor.evaluate(72, null, 0, ThermalTier.HOT)
        assertEquals(ThermalTier.WARM, stepDownToWarmAt72.tier)
        assertEquals(10, stepDownToWarmAt72.targetMapFps)
        assertEquals(1.0f, stepDownToWarmAt72.dimMultiplier, 0.001f)
        assertFalse(stepDownToWarmAt72.pauseDriveOffload)

        val recoverNormalAt66 = DvrThermalGovernor.evaluate(66, null, 0, stepDownToWarmAt72.tier)
        assertEquals(ThermalTier.NORMAL, recoverNormalAt66.tier)
    }

    @Test
    fun headroomThresholdsTriggerWarmAt085AndHotAt095WithHysteresis() {
        val normalAt084 = DvrThermalGovernor.evaluate(55, 0.84f, 0, ThermalTier.NORMAL)
        assertEquals(ThermalTier.NORMAL, normalAt084.tier)

        val warmAt085 = DvrThermalGovernor.evaluate(55, 0.85f, 0, ThermalTier.NORMAL)
        assertEquals(ThermalTier.WARM, warmAt085.tier)
        assertEquals(10, warmAt085.targetMapFps)
        assertFalse(warmAt085.pauseDriveOffload)

        val stayWarmAt078 = DvrThermalGovernor.evaluate(55, 0.78f, 0, ThermalTier.WARM)
        assertEquals(ThermalTier.WARM, stayWarmAt078.tier)

        val exitWarmAt077 = DvrThermalGovernor.evaluate(55, 0.77f, 0, ThermalTier.WARM)
        assertEquals(ThermalTier.NORMAL, exitWarmAt077.tier)

        val hotAt095 = DvrThermalGovernor.evaluate(55, 0.95f, 0, ThermalTier.NORMAL)
        assertEquals(ThermalTier.HOT, hotAt095.tier)
        assertEquals(5, hotAt095.targetMapFps)
        assertEquals(0.80f, hotAt095.dimMultiplier, 0.001f)
        assertTrue(hotAt095.pauseDriveOffload)

        val stayHotAt088 = DvrThermalGovernor.evaluate(55, 0.88f, 0, ThermalTier.HOT)
        assertEquals(ThermalTier.HOT, stayHotAt088.tier)

        val exitHotToWarmAt087 = DvrThermalGovernor.evaluate(55, 0.87f, 0, ThermalTier.HOT)
        assertEquals(ThermalTier.WARM, exitHotToWarmAt087.tier)

        val exitHotToNormalAt077 = DvrThermalGovernor.evaluate(55, 0.77f, 0, ThermalTier.HOT)
        assertEquals(ThermalTier.NORMAL, exitHotToNormalAt077.tier)

        val nanIgnored = DvrThermalGovernor.evaluate(55, Float.NaN, 0, ThermalTier.NORMAL)
        assertEquals(ThermalTier.NORMAL, nanIgnored.tier)
        assertNull(nanIgnored.headroom)
    }

    @Test
    fun thermalStatusAndPauseDriveOffloadHelperReflectGovernorDecision() {
        assertFalse(DvrThermalGovernor.shouldPauseDriveOffload())

        val statusWarm = DvrThermalGovernor.evaluate(null, null, 3, ThermalTier.NORMAL)
        assertEquals(ThermalTier.WARM, statusWarm.tier)
        DvrThermalGovernor.currentDecision = statusWarm
        assertFalse(DvrThermalGovernor.shouldPauseDriveOffload())

        val statusHot = DvrThermalGovernor.evaluate(null, null, 4, ThermalTier.WARM)
        assertEquals(ThermalTier.HOT, statusHot.tier)
        assertTrue(statusHot.pauseDriveOffload)
        DvrThermalGovernor.currentDecision = statusHot
        assertTrue(DvrThermalGovernor.shouldPauseDriveOffload())

        val recovered = DvrThermalGovernor.evaluate(null, null, 2, ThermalTier.HOT)
        assertEquals(ThermalTier.NORMAL, recovered.tier)
        DvrThermalGovernor.currentDecision = recovered
        assertFalse(DvrThermalGovernor.shouldPauseDriveOffload())
    }

    @Test
    fun headroomHelperThrottlesTenSecondsAndCachesLastValidNonNaNValue() {
        DvrThermalGovernor.resetHeadroomCacheForTest()
        var calls = 0

        val first = DvrThermalGovernor.readThermalHeadroomWith(1_000L) {
            calls++
            0.62f
        }
        assertEquals(0.62f, first!!, 0.001f)
        assertEquals(1, calls)

        // Throttled within 10_000 ms
        val throttled = DvrThermalGovernor.readThermalHeadroomWith(6_000L) {
            calls++
            0.99f
        }
        assertEquals(0.62f, throttled!!, 0.001f)
        assertEquals(1, calls)

        // At 10_000 ms boundary: NaN response keeps cached valid value
        val nanFallback = DvrThermalGovernor.readThermalHeadroomWith(11_000L) {
            calls++
            Float.NaN
        }
        assertEquals(0.62f, nanFallback!!, 0.001f)
        assertEquals(2, calls)

        // Another 10_000 ms later: valid value updates cache
        val updated = DvrThermalGovernor.readThermalHeadroomWith(21_000L) {
            calls++
            0.96f
        }
        assertEquals(0.96f, updated!!, 0.001f)
        assertEquals(3, calls)
    }
}
