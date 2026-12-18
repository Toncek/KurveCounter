package com.motogeek.telemetry.launcher

import org.junit.Assert.assertEquals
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
}
