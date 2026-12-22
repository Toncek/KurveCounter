package com.motogeek.telemetry.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VStromWallpaperRotationTest {

    @Test
    fun hasSixDistinctThemes() {
        val entries = VStromWallpaperTheme.entries
        assertEquals(6, entries.size)
        assertEquals(
            listOf(
                VStromWallpaperTheme.YELLOW_CARBON,
                VStromWallpaperTheme.DAKAR_TOPO,
                VStromWallpaperTheme.NIGHT_RADAR,
                VStromWallpaperTheme.ALPINE_BLUEPRINT,
                VStromWallpaperTheme.STEALTH_AMBER,
                VStromWallpaperTheme.SUNSET_HORIZON
            ),
            entries
        )
        assertEquals(6, entries.map { it.displayName }.distinct().size)
    }

    @Test
    fun nextThemeIndexWrapsCyclicallyAcrossAllSixThemes() {
        assertEquals(1, VStromSystemWallpaperHelper.nextThemeIndex(0))
        assertEquals(2, VStromSystemWallpaperHelper.nextThemeIndex(1))
        assertEquals(3, VStromSystemWallpaperHelper.nextThemeIndex(2))
        assertEquals(4, VStromSystemWallpaperHelper.nextThemeIndex(3))
        assertEquals(5, VStromSystemWallpaperHelper.nextThemeIndex(4))
        assertEquals(0, VStromSystemWallpaperHelper.nextThemeIndex(5))
        assertEquals(0, VStromSystemWallpaperHelper.nextThemeIndex(-1))
        assertEquals(1, VStromSystemWallpaperHelper.nextThemeIndex(6))
    }

    @Test
    fun thermalGuardAllowsCoolOrUnknownAndSkipsAtOrAbove68UnlessForced() {
        assertTrue(VStromSystemWallpaperHelper.shouldAllowRotation(socTempC = null, force = false))
        assertTrue(VStromSystemWallpaperHelper.shouldAllowRotation(socTempC = 45, force = false))
        assertTrue(VStromSystemWallpaperHelper.shouldAllowRotation(socTempC = 67, force = false))

        assertFalse(VStromSystemWallpaperHelper.shouldAllowRotation(socTempC = 68, force = false))
        assertFalse(VStromSystemWallpaperHelper.shouldAllowRotation(socTempC = 75, force = false))

        assertTrue(VStromSystemWallpaperHelper.shouldAllowRotation(socTempC = 68, force = true))
        assertTrue(VStromSystemWallpaperHelper.shouldAllowRotation(socTempC = 82, force = true))
    }

    @Test
    fun timeGuardPreventsRapidBootloopRotationUnlessForced() {
        val t0 = 1_700_000_000_000L
        assertTrue(VStromSystemWallpaperHelper.shouldAllowRotationByTime(0L, t0, force = false))
        assertFalse(
            VStromSystemWallpaperHelper.shouldAllowRotationByTime(
                lastRotatedMs = t0,
                nowMs = t0 + 15_000L,
                force = false
            )
        )
        assertTrue(
            VStromSystemWallpaperHelper.shouldAllowRotationByTime(
                lastRotatedMs = t0,
                nowMs = t0 + VStromSystemWallpaperHelper.MIN_ROTATION_INTERVAL_MS,
                force = false
            )
        )
        assertTrue(
            VStromSystemWallpaperHelper.shouldAllowRotationByTime(
                lastRotatedMs = t0,
                nowMs = t0 + 5_000L,
                force = true
            )
        )
    }
}
