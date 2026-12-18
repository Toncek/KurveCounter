package com.motogeek.telemetry.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Locale

class DvrRecordHighlightPolicyTest {

    @Test
    fun buildTaggedFilename_singleAndCombinedAndIdempotentAndSanitized() {
        val single = DvrRecordHighlightPolicy.buildTaggedFilename(
            "20261218134500_camera_0.ts",
            listOf("NEW_LEAN_38L")
        )
        assertEquals("20261218134500_NEW_LEAN_38L_camera_0.ts", single)

        val combined = DvrRecordHighlightPolicy.buildTaggedFilename(
            "20261218134500_camera_0.ts",
            listOf("NEW_LEAN_38L", "NEW_TOP_SPEED_142kmh")
        )
        assertEquals("20261218134500_NEW_LEAN_38L_TOP_SPEED_142kmh_camera_0.ts", combined)

        // Idempotent when exact tag(s) already present
        assertEquals(single, DvrRecordHighlightPolicy.buildTaggedFilename(single, listOf("NEW_LEAN_38L")))
        assertEquals(
            combined,
            DvrRecordHighlightPolicy.buildTaggedFilename(
                combined,
                listOf("NEW_LEAN_38L", "NEW_TOP_SPEED_142kmh")
            )
        )

        // Adding a second tag to an already-tagged clip preserves both without duplicate NEW_
        assertEquals(
            combined,
            DvrRecordHighlightPolicy.buildTaggedFilename(single, listOf("NEW_TOP_SPEED_142kmh"))
        )

        // Special characters are sanitized to [A-Za-z0-9_.-] and capped <= 96 chars
        val dirty = DvrRecordHighlightPolicy.buildTaggedFilename(
            "20261218134500_camera_0.ts",
            listOf("NEW_LEAN 38°L!/@#", "NEW_TOP_SPEED_142kmh_EXTRA_SUPER_LONG_SUFFIX_THAT_SHOULD_BE_CAPPED_SAFELY_WITHOUT_ERROR")
        )
        assertTrue("Expected sanitized filename: $dirty", dirty.matches(Regex("^[A-Za-z0-9_.-]+$")))
        assertTrue("Expected length <= 96 but was ${dirty.length}", dirty.length <= 96)
        assertTrue(dirty.endsWith(".ts"))
    }

    @Test
    fun extractHighlightBadgeFromFilename_parsesLeanSpeedCombinedAndNormal() {
        assertEquals(
            "★ NEW LEAN 38°L",
            DvrRecordHighlightPolicy.extractHighlightBadgeFromFilename("20261218134500_NEW_LEAN_38L_camera_0.ts")
        )
        assertEquals(
            "★ NEW TOP SPEED 142 km/h",
            DvrRecordHighlightPolicy.extractHighlightBadgeFromFilename("20261218134500_NEW_TOP_SPEED_142kmh_camera_0.ts")
        )
        assertEquals(
            "★ NEW LEAN 38°L • TOP SPEED 142 km/h",
            DvrRecordHighlightPolicy.extractHighlightBadgeFromFilename(
                "20261218134500_NEW_LEAN_38L_TOP_SPEED_142kmh_camera_0.mp4"
            )
        )
        assertNull(
            DvrRecordHighlightPolicy.extractHighlightBadgeFromFilename("20261218134500_camera_0.ts")
        )
        assertNull(
            DvrRecordHighlightPolicy.extractHighlightBadgeFromFilename("20261218134500_new_video.ts")
        )
    }

    @Test
    fun doesTagMatchClipWindow_handlesInWindowAndOutOfWindowAndFallback() {
        val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
        val clipStartMs = fmt.parse("20261218134500")!!.time
        val parsedStart = DvrRecordHighlightPolicy.parseClipStartEpochMs("20261218134500_camera_0.ts")
        assertEquals(clipStartMs, parsedStart)

        val clipLastModMs = clipStartMs + 180_000L

        // In window: 90s into the 3-min clip
        assertTrue(
            DvrRecordHighlightPolicy.doesTagMatchClipWindow(
                tagTriggeredAtMs = clipStartMs + 90_000L,
                clipStartMs = parsedStart,
                clipLastModifiedMs = clipLastModMs
            )
        )
        // In window: slightly before clip start (pre-buffer)
        assertTrue(
            DvrRecordHighlightPolicy.doesTagMatchClipWindow(
                tagTriggeredAtMs = clipStartMs - 10_000L,
                clipStartMs = parsedStart,
                clipLastModifiedMs = clipLastModMs
            )
        )
        // Out of window: 5 minutes after clip started
        assertFalse(
            DvrRecordHighlightPolicy.doesTagMatchClipWindow(
                tagTriggeredAtMs = clipStartMs + 300_000L,
                clipStartMs = parsedStart,
                clipLastModifiedMs = clipLastModMs
            )
        )
        // Out of window: 1 minute before clip start
        assertFalse(
            DvrRecordHighlightPolicy.doesTagMatchClipWindow(
                tagTriggeredAtMs = clipStartMs - 60_000L,
                clipStartMs = parsedStart,
                clipLastModifiedMs = clipLastModMs
            )
        )

        // Fallback when timestamp cannot be parsed
        assertTrue(
            DvrRecordHighlightPolicy.doesTagMatchClipWindow(
                tagTriggeredAtMs = 1_000_000L,
                clipStartMs = null,
                clipLastModifiedMs = 1_180_000L
            )
        )
        assertFalse(
            DvrRecordHighlightPolicy.doesTagMatchClipWindow(
                tagTriggeredAtMs = 1_000_000L,
                clipStartMs = null,
                clipLastModifiedMs = 1_300_000L
            )
        )
    }

    @Test
    fun recordHighlightDetector_enforcesThresholdsSustainCooldownAndSanitizesLegacyPoison() {
        val detector = RecordHighlightDetector()
        detector.reset(careerTopSpeedKmh = 130.0, careerPeakLeftDeg = 34.0, careerPeakRightDeg = 33.0)

        // 1. Ignores < 90 km/h (and below 130 + 5 = 135 km/h)
        assertNull(detector.evaluate(1_000L, speedKmh = 88.0, sustainedPeakLeftDeg = 20.0, sustainedPeakRightDeg = 20.0))
        assertNull(detector.evaluate(3_000L, speedKmh = 88.0, sustainedPeakLeftDeg = 20.0, sustainedPeakRightDeg = 20.0))

        // 2. Ignores < 1.5 s speed spike at 142 km/h
        assertNull(detector.evaluate(5_000L, speedKmh = 142.0, sustainedPeakLeftDeg = 0.0, sustainedPeakRightDeg = 0.0))
        assertNull(detector.evaluate(6_000L, speedKmh = 142.0, sustainedPeakLeftDeg = 0.0, sustainedPeakRightDeg = 0.0)) // 1.0s < 1.5s
        // Drop back below threshold resets sustain timer
        assertNull(detector.evaluate(6_200L, speedKmh = 120.0, sustainedPeakLeftDeg = 0.0, sustainedPeakRightDeg = 0.0))
        assertNull(detector.evaluate(7_000L, speedKmh = 142.0, sustainedPeakLeftDeg = 0.0, sustainedPeakRightDeg = 0.0))

        // 3. Fires on sustained 142 km/h (>= 1.5 s) > 130 + 5 baseline
        val speedTag = detector.evaluate(8_600L, speedKmh = 142.0, sustainedPeakLeftDeg = 0.0, sustainedPeakRightDeg = 0.0)
        assertNotNull(speedTag)
        assertEquals(RecordHighlightType.TOP_SPEED, speedTag!!.type)
        assertEquals("NEW_TOP_SPEED_142kmh", speedTag.reasonToken)

        // 4. Fires on 38°L > 34°L baseline (+2° margin) immediately (already sustained by SustainedPeakLeanTracker)
        val leanTag = detector.evaluate(9_000L, speedKmh = 100.0, sustainedPeakLeftDeg = 38.0, sustainedPeakRightDeg = 0.0)
        assertNotNull(leanTag)
        assertEquals(RecordHighlightType.LEAN_LEFT, leanTag!!.type)
        assertEquals("NEW_LEAN_38L", leanTag.reasonToken)

        // 5. Respects 60 s per-type cooldown even if 43°L occurs 20s later
        assertNull(detector.evaluate(29_000L, speedKmh = 100.0, sustainedPeakLeftDeg = 43.0, sustainedPeakRightDeg = 0.0))

        // After 60s cooldown elapses (9_000 + 60_000 = 69_000), 43°L fires
        val leanTagAfterCooldown = detector.evaluate(70_000L, speedKmh = 100.0, sustainedPeakLeftDeg = 43.0, sustainedPeakRightDeg = 0.0)
        assertNotNull(leanTagAfterCooldown)
        assertEquals("NEW_LEAN_43L", leanTagAfterCooldown!!.reasonToken)

        // 6. Ignores legacy 70° poisoned baseline so valid 38°L still fires!
        detector.reset(careerTopSpeedKmh = 80.0, careerPeakLeftDeg = 70.0, careerPeakRightDeg = 70.0)
        val unpoisonedLean = detector.evaluate(100_000L, speedKmh = 85.0, sustainedPeakLeftDeg = 38.0, sustainedPeakRightDeg = 0.0)
        assertNotNull(unpoisonedLean)
        assertEquals(RecordHighlightType.LEAN_LEFT, unpoisonedLean!!.type)
        assertEquals("NEW_LEAN_38L", unpoisonedLean.reasonToken)
    }

    @Test
    fun applyPendingRenamesInDir_tagsDualCamClipsAndSkipsActiveFiles() {
        val tempDir = Files.createTempDirectory("lock_video_test").toFile()
        try {
            val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
            val clipStartMs = fmt.parse("20261218134500")!!.time
            val nowMs = clipStartMs + 220_000L

            val cam0 = File(tempDir, "20261218134500_camera_0.ts").apply {
                writeBytes(byteArrayOf(1, 2, 3))
                setLastModified(clipStartMs + 180_000L)
            }
            val cam1 = File(tempDir, "20261218134500_camera_1.ts").apply {
                writeBytes(byteArrayOf(1, 2, 3))
                setLastModified(clipStartMs + 180_000L)
            }
            val activePre = File(tempDir, "pre_20261218134800_camera_0.ts").apply {
                writeBytes(byteArrayOf(1, 2, 3))
                setLastModified(nowMs - 30_000L)
            }
            val stillWriting = File(tempDir, "20261218134800_camera_0.ts").apply {
                writeBytes(byteArrayOf(1, 2, 3))
                setLastModified(nowMs - 5_000L) // < 15s idle
            }

            val tags = mutableListOf(
                PendingRecordTag(
                    triggeredAtMs = clipStartMs + 60_000L,
                    type = RecordHighlightType.LEAN_LEFT,
                    reasonToken = "NEW_LEAN_38L",
                    displayLabel = "NEW LEAN 38°L"
                )
            )

            val renamed = DvrRecordHighlightManager.applyPendingRenamesInDir(tempDir, tags, nowMs)
            assertEquals(2, renamed)
            assertFalse(cam0.exists())
            assertFalse(cam1.exists())
            assertTrue(File(tempDir, "20261218134500_NEW_LEAN_38L_camera_0.ts").exists())
            assertTrue(File(tempDir, "20261218134500_NEW_LEAN_38L_camera_1.ts").exists())
            assertTrue(activePre.exists())
            assertTrue(stillWriting.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
