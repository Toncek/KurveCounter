package com.motogeek.telemetry.launcher

import com.motogeek.telemetry.data.local.TelemetryTrackPointEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DvrTelemetrySrtGeneratorTest {

    private fun samplePoint(
        timestampMs: Long,
        speedKmh: Double = 94.4,
        leanAngleDeg: Double = -34.2,
        lateralG: Double = -0.68,
        engineRpm: Int? = null,
        throttlePct: Double? = null,
        coolantTempC: Double? = null,
        estimatedGear: String? = null,
        batteryVoltageV: Double? = null
    ) = TelemetryTrackPointEntity(
        rideId = 1L,
        timestampMs = timestampMs,
        latitude = 46.0569,
        longitude = 14.5058,
        speedKmh = speedKmh,
        leanAngleDeg = leanAngleDeg,
        longitudinalG = 0.12,
        lateralG = lateralG,
        altitudeMeters = 310.0,
        engineRpm = engineRpm,
        throttlePct = throttlePct,
        coolantTempC = coolantTempC,
        estimatedGear = estimatedGear,
        batteryVoltageV = batteryVoltageV
    )

    @Test
    fun formatSrtTimestamp_formatsAndClampsNegativeToZero() {
        assertEquals("00:00:00,000", DvrTelemetrySrtFormatter.formatSrtTimestamp(-500L))
        assertEquals("00:00:00,000", DvrTelemetrySrtFormatter.formatSrtTimestamp(0L))
        assertEquals("00:00:01,234", DvrTelemetrySrtFormatter.formatSrtTimestamp(1_234L))
        assertEquals("00:01:05,007", DvrTelemetrySrtFormatter.formatSrtTimestamp(65_007L))
        assertEquals("01:02:03,456", DvrTelemetrySrtFormatter.formatSrtTimestamp(3_723_456L))
    }

    @Test
    fun formatHudCueText_rendersWithAndWithoutObdFields() {
        val fullPoint = samplePoint(
            timestampMs = 1_000L,
            speedKmh = 118.6,
            leanAngleDeg = -38.4,
            lateralG = -0.82,
            engineRpm = 7_450,
            throttlePct = 64.2,
            coolantTempC = 86.7,
            estimatedGear = "4",
            batteryVoltageV = 14.18
        )
        val fullText = DvrTelemetrySrtFormatter.formatHudCueText(
            point = fullPoint,
            highlightBadge = "★ NEW LEAN 38°L"
        )
        assertEquals(
            "119 km/h  |  38°L  |  G4  |  7,450 RPM\n" +
                "TPS 64%  •  87°C  •  0.82G  •  14.2V  •  ★ NEW LEAN 38°L",
            fullText
        )

        val gpsOnlyPoint = samplePoint(
            timestampMs = 2_000L,
            speedKmh = 72.3,
            leanAngleDeg = 19.6,
            lateralG = 0.35
        )
        val gpsOnlyText = DvrTelemetrySrtFormatter.formatHudCueText(gpsOnlyPoint)
        assertEquals(
            "72 km/h  |  20°R\n0.35G",
            gpsOnlyText
        )
        assertFalse(gpsOnlyText.contains("RPM"))
        assertFalse(gpsOnlyText.contains("TPS"))
    }

    @Test
    fun buildSrtContent_returnsNullWhenEmptyOrNoPointsInRange() {
        val clipStart = 1_700_000_000_000L
        assertNull(
            DvrTelemetrySrtFormatter.buildSrtContent(
                clipStartEpochMs = clipStart,
                clipDurationMs = 5_000L,
                points = emptyList()
            )
        )

        val farPoints = listOf(
            samplePoint(timestampMs = clipStart - 5_000L),
            samplePoint(timestampMs = clipStart + 10_000L)
        )
        assertNull(
            DvrTelemetrySrtFormatter.buildSrtContent(
                clipStartEpochMs = clipStart,
                clipDurationMs = 3_000L,
                points = farPoints
            )
        )
    }

    @Test
    fun buildSrtContent_bucketsNearestPointPerSecondAndPreservesContiguousIndices() {
        val clipStart = 1_700_000_000_000L
        val points = listOf(
            // Nearest to 0s mark (delta 120ms) vs another at +450ms
            samplePoint(timestampMs = clipStart + 450L, speedKmh = 55.0, leanAngleDeg = 5.0, lateralG = 0.10),
            samplePoint(timestampMs = clipStart + 120L, speedKmh = 60.0, leanAngleDeg = 0.0, lateralG = 0.05),
            // Nearest to 1s mark (delta 80ms)
            samplePoint(timestampMs = clipStart + 1_080L, speedKmh = 82.0, leanAngleDeg = -22.0, lateralG = -0.41, estimatedGear = "3"),
            // 2s and 3s intentionally missing (>1500ms away? Wait: 1080 is 920ms from 2s! Use a longer clip to test gap!)
            samplePoint(timestampMs = clipStart + 5_900L, speedKmh = 104.0, leanAngleDeg = 31.0, lateralG = 0.62, engineRpm = 6_200)
        )

        val srt = DvrTelemetrySrtFormatter.buildSrtContent(
            clipStartEpochMs = clipStart,
            clipDurationMs = 7_000L,
            points = points,
            highlightBadge = "★ NEW TOP SPEED 104 km/h"
        )
        assertNotNull(srt)
        val content = srt!!

        // Sec 0 -> 00:00:00,000 --> 00:00:01,000 picks 60 km/h (nearest to +0ms)
        assertTrue(content.contains("1\n00:00:00,000 --> 00:00:01,000\n60 km/h  |  0°\n0.05G  •  ★ NEW TOP SPEED 104 km/h"))
        // Sec 1 -> picks 82 km/h
        assertTrue(content.contains("2\n00:00:01,000 --> 00:00:02,000\n82 km/h  |  22°L  |  G3\n0.41G  •  ★ NEW TOP SPEED 104 km/h"))
        // Sec 3 (3000ms) is 1920ms from 1080ms and 2900ms from 5900ms -> skipped!
        assertFalse(content.contains("00:00:03,000 --> 00:00:04,000"))
        // Sec 6 (6000ms) is 100ms from 5900ms -> included
        assertTrue(content.contains("00:00:06,000 --> 00:00:07,000\n104 km/h  |  31°R  |  6,200 RPM\n0.62G  •  ★ NEW TOP SPEED 104 km/h"))
    }
}
