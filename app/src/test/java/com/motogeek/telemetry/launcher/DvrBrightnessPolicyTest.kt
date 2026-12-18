package com.motogeek.telemetry.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DvrBrightnessPolicyTest {
    @Test
    fun fromCodeAndNextCycleCorrectly() {
        assertEquals(DvrBrightnessPreset.AUTO, DvrBrightnessPolicy.fromCode(null))
        assertEquals(DvrBrightnessPreset.AUTO, DvrBrightnessPolicy.fromCode("unknown"))
        assertEquals(DvrBrightnessPreset.SUN, DvrBrightnessPolicy.fromCode("sun"))
        assertEquals(DvrBrightnessPreset.NIGHT, DvrBrightnessPolicy.fromCode("NIGHT"))

        assertEquals(DvrBrightnessPreset.SUN, DvrBrightnessPolicy.next(DvrBrightnessPreset.AUTO))
        assertEquals(DvrBrightnessPreset.NIGHT, DvrBrightnessPolicy.next(DvrBrightnessPreset.SUN))
        assertEquals(DvrBrightnessPreset.AUTO, DvrBrightnessPolicy.next(DvrBrightnessPreset.NIGHT))
    }

    @Test
    fun resolvesNormalAndThermalClampedBrightness() {
        assertEquals(-1f, DvrBrightnessPolicy.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 0, 68), 0.001f)
        assertEquals(1.0f, DvrBrightnessPolicy.resolveWindowBrightness(DvrBrightnessPreset.SUN, 0, 72), 0.001f)
        assertEquals(0.35f, DvrBrightnessPolicy.resolveWindowBrightness(DvrBrightnessPreset.NIGHT, 0, 65), 0.001f)

        // Thermal clamp via cpuTempStatus > 0
        assertEquals(0.55f, DvrBrightnessPolicy.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 1, 75), 0.001f)
        assertEquals(0.55f, DvrBrightnessPolicy.resolveWindowBrightness(DvrBrightnessPreset.SUN, 1, 75), 0.001f)
        assertEquals(0.35f, DvrBrightnessPolicy.resolveWindowBrightness(DvrBrightnessPreset.NIGHT, 1, 75), 0.001f)

        // Thermal clamp via socTempC >= 80
        assertEquals(0.55f, DvrBrightnessPolicy.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 0, 80), 0.001f)
        assertEquals(0.55f, DvrBrightnessPolicy.resolveWindowBrightness(DvrBrightnessPreset.SUN, 0, 84), 0.001f)
        assertEquals(0.35f, DvrBrightnessPolicy.resolveWindowBrightness(DvrBrightnessPreset.NIGHT, 0, 84), 0.001f)
    }

    @Test
    fun resolvesLuxTargetBrightnessBands() {
        assertEquals(-1f, DvrBrightnessPolicy.resolveLuxTargetBrightness(null), 0.001f)
        assertEquals(-1f, DvrBrightnessPolicy.resolveLuxTargetBrightness(Float.NaN), 0.001f)
        assertEquals(0.42f, DvrBrightnessPolicy.resolveLuxTargetBrightness(0f), 0.001f)
        assertEquals(0.42f, DvrBrightnessPolicy.resolveLuxTargetBrightness(29.9f), 0.001f)
        assertEquals(0.68f, DvrBrightnessPolicy.resolveLuxTargetBrightness(30f), 0.001f)
        assertEquals(0.68f, DvrBrightnessPolicy.resolveLuxTargetBrightness(299.9f), 0.001f)
        assertEquals(0.85f, DvrBrightnessPolicy.resolveLuxTargetBrightness(300f), 0.001f)
        assertEquals(0.85f, DvrBrightnessPolicy.resolveLuxTargetBrightness(1499.9f), 0.001f)
        assertEquals(1.0f, DvrBrightnessPolicy.resolveLuxTargetBrightness(1500f), 0.001f)
        assertEquals(1.0f, DvrBrightnessPolicy.resolveLuxTargetBrightness(10_000f), 0.001f)
    }

    @Test
    fun ambientLightHysteresisPreventsTunnelFlickerAndRespectsDeadband() {
        val hysteresis = AmbientLightHysteresis(dwellMs = 30_000L)

        // Start in daylight -> immediately adopts DAY band
        assertEquals(
            0.85f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 800f, 0, 65, nowMs = 1_000L),
            0.001f
        )
        assertEquals(AmbientLightBand.DAY, hysteresis.currentBand)

        // Brief tunnel (< 40 lux) does not drop to NIGHT before 30s dwell
        assertEquals(
            0.68f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 15f, 0, 65, nowMs = 5_000L),
            0.001f
        )
        assertEquals(AmbientLightBand.DAY, hysteresis.currentBand)

        // Exiting into deadband (40..120 lux) cancels pending transition and stays in DAY
        assertEquals(
            0.68f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 80f, 0, 65, nowMs = 20_000L),
            0.001f
        )
        assertEquals(AmbientLightBand.DAY, hysteresis.currentBand)

        // Sustained night (< 40 lux) for full 30s dwell switches to NIGHT
        assertEquals(
            0.68f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 10f, 0, 65, nowMs = 25_000L),
            0.001f
        )
        assertEquals(
            0.68f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 10f, 0, 65, nowMs = 54_999L),
            0.001f
        )
        assertEquals(
            0.42f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 10f, 0, 65, nowMs = 55_000L),
            0.001f
        )
        assertEquals(AmbientLightBand.NIGHT, hysteresis.currentBand)

        // Deadband (40..120 lux) keeps NIGHT locked until >= 120 lux
        assertEquals(
            0.42f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 95f, 0, 65, nowMs = 100_000L),
            0.001f
        )
        assertEquals(AmbientLightBand.NIGHT, hysteresis.currentBand)

        // Sustained >= 120 lux for 30s switches back to DAY
        assertEquals(
            0.42f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 2000f, 0, 65, nowMs = 105_000L),
            0.001f
        )
        assertEquals(
            1.0f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 2000f, 0, 65, nowMs = 135_000L),
            0.001f
        )
        assertEquals(AmbientLightBand.DAY, hysteresis.currentBand)
    }

    @Test
    fun ambientLightHysteresisAppliesThermalClampAndManualPresetOverride() {
        val hysteresis = AmbientLightHysteresis(dwellMs = 30_000L)

        // Bright sun clamped to 0.55f when cpuTempStatus > 0 or socTempC >= 80
        assertEquals(
            0.55f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 5000f, 1, 70, nowMs = 1_000L),
            0.001f
        )
        assertEquals(
            0.55f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 5000f, 0, 80, nowMs = 2_000L),
            0.001f
        )

        // Night stays 0.42f (already below 0.55f clamp)
        val nightHysteresis = AmbientLightHysteresis(dwellMs = 30_000L)
        assertEquals(
            0.42f,
            nightHysteresis.resolveWindowBrightness(DvrBrightnessPreset.AUTO, 5f, 1, 85, nowMs = 1_000L),
            0.001f
        )

        // Manual presets bypass lux and still respect thermal clamp
        assertEquals(
            1.0f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.SUN, 5f, 0, 60, nowMs = 3_000L),
            0.001f
        )
        assertEquals(
            0.55f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.SUN, 5f, 0, 82, nowMs = 4_000L),
            0.001f
        )
        assertEquals(
            0.35f,
            hysteresis.resolveWindowBrightness(DvrBrightnessPreset.NIGHT, 5000f, 0, 60, nowMs = 5_000L),
            0.001f
        )
    }

    @Test
    fun dvrMapThemeModeParsesStorageValuesSafely() {
        assertEquals(DvrMapThemeMode.AUTO, DvrMapThemeMode.fromStorage(null))
        assertEquals(DvrMapThemeMode.AUTO, DvrMapThemeMode.fromStorage("unknown"))
        assertEquals(DvrMapThemeMode.AUTO, DvrMapThemeMode.fromStorage("auto"))
        assertEquals(DvrMapThemeMode.DAY, DvrMapThemeMode.fromStorage(" day "))
        assertEquals(DvrMapThemeMode.NIGHT, DvrMapThemeMode.fromStorage("NIGHT"))
    }

    @Test
    fun mapDayNightSchmittTrigger120SecondSimulatedRideHasThreeCleanTransitionsAndZeroFalseSwitches() {
        val trigger = MapDayNightSchmittTrigger(initialNight = false)
        val transitions = mutableListOf<Pair<Int, Boolean>>()
        var prevNight = trigger.isNightMap

        // 120-second ride sampled at 1 Hz (t = 0..119s)
        val rideLux = FloatArray(120) { sec ->
            when (sec) {
                in 0..19 -> 35_000f // Midday sun
                in 20..29 -> when (sec % 5) { // Tree canopy flicker
                    0 -> 600f
                    1 -> 180f
                    2 -> 900f
                    3 -> 110f
                    else -> 750f
                }
                in 30..31 -> 55f // 2s overpass shadow
                in 32..35 -> 25_000f // Back in midday sun before tunnel
                in 36..49 -> 8f // 14s tunnel
                in 50..69 -> 2_500f // Overcast daylight after tunnel exit
                in 70..74 -> 300f // Early dusk (within 120..450 deadband)
                in 75..89 -> 80f // Sustained dusk (< 120 lux)
                in 90..104 -> if (sec % 2 == 0) 320f else 15f // Oncoming 320 lux headlights at night
                in 105..106 -> 550f // 2s fuel/charging station burst
                else -> 12f // Night road
            }
        }

        for (sec in rideLux.indices) {
            val isNight = trigger.update(rideLux[sec], nowMs = sec * 1_000L)
            if (isNight != prevNight) {
                transitions += sec to isNight
                prevNight = isNight
            }
        }

        assertEquals(3, transitions.size)
        // 1) Tunnel entry -> Night after 5s dwell (plus 2s median lag)
        assertEquals(43 to true, transitions[0])
        // 2) Tunnel exit to overcast -> Day after 3s dwell (plus 2s median lag)
        assertEquals(55 to false, transitions[1])
        // 3) Dusk -> Night after 5s dwell (plus 2s median lag)
        assertEquals(82 to true, transitions[2])
        assertTrue(trigger.isNightMap)
    }

    @Test
    fun mapDayNightSchmittTriggerRespectsExactThresholdsAndIgnoresInvalidLux() {
        val trigger = MapDayNightSchmittTrigger(initialNight = false)

        // NaN and negative readings do not corrupt median or state
        assertFalse(trigger.update(Float.NaN, 0L))
        assertFalse(trigger.update(-10f, 1_000L))

        // Exactly 120f does not enter night (must be < 120f)
        for (i in 0..10) {
            assertFalse(trigger.update(120f, 2_000L + i * 1_000L))
        }

        // Below 120f: first 2 samples keep 5-sample median at 120f; 3rd flips median < 120f and starts 5_000ms dwell
        assertFalse(trigger.update(119.9f, 18_000L))
        assertFalse(trigger.update(119.9f, 19_000L))
        assertFalse(trigger.update(119.9f, 20_000L))
        assertFalse(trigger.update(119.9f, 24_999L))
        assertTrue(trigger.update(119.9f, 25_000L))

        // Exactly 450f does not exit night (must be > 450f)
        for (i in 0..10) {
            assertTrue(trigger.update(450f, 30_000L + i * 1_000L))
        }

        // Above 450f: 3rd sample flips 5-sample median > 450f and starts 3_000ms dwell
        assertTrue(trigger.update(450.1f, 48_000L))
        assertTrue(trigger.update(450.1f, 49_000L))
        assertTrue(trigger.update(450.1f, 50_000L))
        assertTrue(trigger.update(450.1f, 52_999L))
        assertFalse(trigger.update(450.1f, 53_000L))
    }
}
