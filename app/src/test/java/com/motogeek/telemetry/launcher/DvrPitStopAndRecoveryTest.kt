package com.motogeek.telemetry.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory

class DvrPitStopAndRecoveryTest {

    @Test
    fun activeAndPreBufferFilesAreRejected() {
        assertTrue(DvrStoragePolicy.isActiveOrPreBufferFile(""))
        assertTrue(DvrStoragePolicy.isActiveOrPreBufferFile(".pending_cam0.mp4"))
        assertTrue(DvrStoragePolicy.isActiveOrPreBufferFile("pre_buffer_001.mp4"))
        assertTrue(DvrStoragePolicy.isActiveOrPreBufferFile("PREBUF_01.ts"))
        assertTrue(DvrStoragePolicy.isActiveOrPreBufferFile("20261217_120000.mp4.tmp"))
        assertTrue(DvrStoragePolicy.isActiveOrPreBufferFile("clip_01.part"))
        assertTrue(DvrStoragePolicy.isActiveOrPreBufferFile("clip_01.writing"))
        assertTrue(DvrStoragePolicy.isActiveOrPreBufferFile("clip_01.lock"))

        assertFalse(DvrStoragePolicy.isActiveOrPreBufferFile("20261217_120000_F.mp4"))
        assertFalse(DvrStoragePolicy.isActiveOrPreBufferFile("20261217_120000_R.ts"))
    }

    @Test
    fun filterEligibleOffloadClipsEnforcesAgeTempAndSizeRules() {
        val nowMs = 1_000_000L
        val clips = listOf(
            DvrClipMeta("newer_eligible.mp4", 12_000_000L, nowMs - DvrStoragePolicy.MIN_CLIP_AGE_MS),
            DvrClipMeta("older_eligible.mp4", 8_000_000L, nowMs - DvrStoragePolicy.MIN_CLIP_AGE_MS - 60_000L),
            DvrClipMeta("too_fresh.mp4", 10_000_000L, nowMs - DvrStoragePolicy.MIN_CLIP_AGE_MS + 1L),
            DvrClipMeta("pre_buffer_01.mp4", 10_000_000L, nowMs - 600_000L),
            DvrClipMeta("empty_file.mp4", 0L, nowMs - 600_000L),
            DvrClipMeta("active.mp4.tmp", 5_000_000L, nowMs - 600_000L)
        )

        val eligible = DvrStoragePolicy.filterEligibleOffloadClips(clips, nowMs)
        assertEquals(listOf("older_eligible.mp4", "newer_eligible.mp4"), eligible.map { it.name })
    }

    @Test
    fun classifySdHealthMatchesThresholds() {
        assertEquals(SdHealthLevel.OK, DvrStoragePolicy.classifySdHealth(null))
        assertEquals(SdHealthLevel.OK, DvrStoragePolicy.classifySdHealth(Float.NaN))
        assertEquals(SdHealthLevel.OK, DvrStoragePolicy.classifySdHealth(4.0f))
        assertEquals(SdHealthLevel.OK, DvrStoragePolicy.classifySdHealth(24.5f))
        assertEquals(SdHealthLevel.LOW, DvrStoragePolicy.classifySdHealth(3.99f))
        assertEquals(SdHealthLevel.LOW, DvrStoragePolicy.classifySdHealth(2.0f))
        assertEquals(SdHealthLevel.CRITICAL, DvrStoragePolicy.classifySdHealth(1.99f))
        assertEquals(SdHealthLevel.CRITICAL, DvrStoragePolicy.classifySdHealth(0.0f))
    }

    @Test
    fun estimateLoopRetentionHoursScalesAndGuardsInvalidInputs() {
        assertEquals(0f, DvrStoragePolicy.estimateLoopRetentionHours(0f), 0.0001f)
        assertEquals(0f, DvrStoragePolicy.estimateLoopRetentionHours(-5f), 0.0001f)
        assertEquals(0f, DvrStoragePolicy.estimateLoopRetentionHours(10f, bitrateMbpsPerCam = 0f), 0.0001f)
        assertEquals(0f, DvrStoragePolicy.estimateLoopRetentionHours(10f, activeCameras = 0), 0.0001f)

        val dualCamHours = DvrStoragePolicy.estimateLoopRetentionHours(
            freeGb = 16f,
            bitrateMbpsPerCam = 8f,
            activeCameras = 2
        )
        val singleCamHours = DvrStoragePolicy.estimateLoopRetentionHours(
            freeGb = 16f,
            bitrateMbpsPerCam = 8f,
            activeCameras = 1
        )
        assertTrue(dualCamHours > 2.0f && dualCamHours < 3.0f)
        assertEquals(singleCamHours, dualCamHours * 2f, 0.001f)
    }

    @Test
    fun scanLockVideoFolderCountsOnlyLockedClips() {
        val tempRoot = Files.createTempDirectory("dvr_sd_test").toFile()
        try {
            val lockDir = File(tempRoot, "LockVideo").apply { mkdirs() }
            val normalDir = File(tempRoot, "NormalVideo").apply { mkdirs() }
            File(lockDir, "lock_01.mp4").writeBytes(ByteArray(1024))
            File(lockDir, "lock_02.mp4").writeBytes(ByteArray(2048))
            File(lockDir, ".hidden").writeBytes(ByteArray(512))
            File(normalDir, "normal_01.mp4").writeBytes(ByteArray(4096))

            val summary = DvrStorageInspector.scanLockVideoFolder(tempRoot)
            assertEquals(2, summary.count)
            assertTrue(summary.totalGb > 0f)
            assertEquals(DvrLockVideoSummary(), DvrStorageInspector.scanLockVideoFolder(null))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun pitStopPolicyRespectsWifiRidingSpeedCooldownAndForce() {
        val sixHours = 6L * 3600_000L
        val lastWake = 1_000_000L

        assertFalse(DvrPitStopPolicy.shouldWakeCompanionApps(false, false, 0.0, lastWake, lastWake + sixHours, true))
        assertFalse(DvrPitStopPolicy.shouldWakeCompanionApps(true, true, 0.0, lastWake, lastWake + sixHours, true))
        assertFalse(DvrPitStopPolicy.shouldWakeCompanionApps(true, false, 2.1, lastWake, lastWake + sixHours, true))
        assertFalse(DvrPitStopPolicy.shouldWakeCompanionApps(true, false, Double.NaN, lastWake, lastWake + sixHours, true))

        assertFalse(DvrPitStopPolicy.shouldWakeCompanionApps(true, false, 0.5, lastWake, lastWake + sixHours - 1L, false))
        assertTrue(DvrPitStopPolicy.shouldWakeCompanionApps(true, false, 2.0, lastWake, lastWake + sixHours, false))
        assertTrue(DvrPitStopPolicy.shouldWakeCompanionApps(true, false, 0.0, lastWake, lastWake + 1000L, true))
    }

    @Test
    fun repairTruncatedGpxXmlClosesOpenTagsAndDropsPartialTrackPoint() {
        val truncated = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="KurveCounter MotoGeek Telemetry" xmlns="http://www.topografix.com/GPX/1/1">
              <metadata>
                <name>Test Ride</name>
                <time>2026-12-17T10:00:00Z</time>
              </metadata>
              <trk>
                <name>Test Ride</name>
                <trkseg>
                  <trkpt lat="48.148600" lon="17.107700">
                    <ele>150.00</ele>
                    <time>2026-12-17T10:00:01Z</time>
                  </trkpt>
                  <trkpt lat="48.149000" lon="17.108000">
                    <ele>15
        """.trimIndent() + "\u0000\u0000"

        val repaired = PowerLossRecoveryManager.repairTruncatedGpxXml(truncated)
        assertTrue(repaired.trimEnd().endsWith("</gpx>"))
        assertTrue(repaired.contains("</trkseg>"))
        assertTrue(repaired.contains("</trk>"))

        val doc = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(ByteArrayInputStream(repaired.toByteArray(Charsets.UTF_8)))
        assertEquals(1, doc.getElementsByTagName("trkpt").length)
    }

    @Test
    fun repairTruncatedGpxXmlPreservesCompleteGpxAndHandlesBlankInput() {
        val valid = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
              <trk><trkseg><trkpt lat="48.1" lon="17.1"><ele>100</ele></trkpt></trkseg></trk>
            </gpx>
        """.trimIndent()

        val preserved = PowerLossRecoveryManager.repairTruncatedGpxXml(valid)
        assertEquals(valid + "\n", preserved)
        assertEquals("", PowerLossRecoveryManager.repairTruncatedGpxXml(""))
        assertEquals("not xml", PowerLossRecoveryManager.repairTruncatedGpxXml("not xml"))
    }

    @Test
    fun writeTextDurablyWritesExpectedContent() {
        val tempDir = Files.createTempDirectory("gpx_durable_test").toFile()
        try {
            val target = File(tempDir, "nested/ride_42.gpx")
            PowerLossRecoveryManager.writeTextDurably(target, "<gpx/>")
            assertTrue(target.exists())
            assertEquals("<gpx/>", target.readText(Charsets.UTF_8))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun selectClipsOverQuotaPicksOldestEligibleClipsUntilWithinQuota() {
        val nowMs = 10_000_000L
        val gib = 1024L * 1024L * 1024L
        assertEquals(8L * gib, DvrStoragePolicy.DEFAULT_LOCK_VIDEO_QUOTA_BYTES)

        val clips = listOf(
            DvrClipCandidate("pre_buffer.ts", 2L * gib, nowMs - 900_000L),
            DvrClipCandidate("too_fresh.ts", 2L * gib, nowMs - DvrStoragePolicy.MIN_CLIP_AGE_MS + 1L),
            DvrClipCandidate("oldest_eligible.ts", 3L * gib, nowMs - 600_000L),
            DvrClipCandidate("mid_eligible.ts", 2L * gib, nowMs - 400_000L),
            DvrClipCandidate("newest_eligible.ts", 1L * gib, nowMs - 240_000L)
        )

        assertEquals(
            emptyList<DvrClipCandidate>(),
            DvrStoragePolicy.selectClipsOverQuota(clips, quotaBytes = 10L * gib, nowMs = nowMs)
        )

        // Total is 10 GiB; 6 GiB quota requires freeing 4 GiB -> oldest (3 GiB) + mid (2 GiB) = 5 GiB freed -> 5 GiB left
        val selected = DvrStoragePolicy.selectClipsOverQuota(clips, quotaBytes = 6L * gib, nowMs = nowMs)
        assertEquals(listOf("oldest_eligible.ts", "mid_eligible.ts"), selected.map { it.name })
    }

    @Test
    fun selectClipsOverQuotaNeverSelectsIneligibleClipsAndHandlesNegativeQuota() {
        val nowMs = 10_000_000L
        val mib = 1024L * 1024L
        val clips = listOf(
            DvrClipCandidate("pre_locked.ts", 500L * mib, nowMs - 1_000_000L),
            DvrClipCandidate("active.ts.tmp", 500L * mib, nowMs - 1_000_000L),
            DvrClipCandidate("fresh.ts", 500L * mib, nowMs - 60_000L),
            DvrClipCandidate("eligible.ts", 200L * mib, nowMs - 300_000L)
        )

        assertEquals(
            listOf("eligible.ts"),
            DvrStoragePolicy.selectClipsOverQuota(clips, quotaBytes = 100L * mib, nowMs = nowMs).map { it.name }
        )
        assertEquals(
            emptyList<DvrClipCandidate>(),
            DvrStoragePolicy.selectClipsOverQuota(clips, quotaBytes = -1L, nowMs = nowMs)
        )
    }
}
