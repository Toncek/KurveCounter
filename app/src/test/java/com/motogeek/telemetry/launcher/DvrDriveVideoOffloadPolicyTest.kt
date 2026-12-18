package com.motogeek.telemetry.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class DvrDriveVideoOffloadPolicyTest {

    @Test
    fun isVerifiedSafeToDeleteRequiresValidFileIdExactSizeAndMatchingHash() {
        val local = DvrDriveVideoOffloadPolicy.LocalClipDigest(
            sizeBytes = 1_048_576L,
            md5Hex = "0123456789abcdef0123456789abcdef",
            sha256Hex = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        )

        // Exact size + SHA-256 (case-insensitive) -> true
        assertTrue(
            DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(
                local,
                DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta(
                    fileId = "drive-file-1",
                    sizeBytes = 1_048_576L,
                    md5Checksum = null,
                    sha256Checksum = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
                )
            )
        )

        // Exact size + MD5 -> true
        assertTrue(
            DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(
                local,
                DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta(
                    fileId = "drive-file-2",
                    sizeBytes = 1_048_576L,
                    md5Checksum = "0123456789ABCDEF0123456789ABCDEF",
                    sha256Checksum = null
                )
            )
        )

        // Size mismatch -> false
        assertFalse(
            DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(
                local,
                DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta(
                    fileId = "drive-file-3",
                    sizeBytes = 1_048_575L,
                    md5Checksum = local.md5Hex,
                    sha256Checksum = local.sha256Hex
                )
            )
        )

        // Wrong hash -> false
        assertFalse(
            DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(
                local,
                DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta(
                    fileId = "drive-file-4",
                    sizeBytes = 1_048_576L,
                    md5Checksum = "ffffffffffffffffffffffffffffffff",
                    sha256Checksum = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
                )
            )
        )

        // Missing checksum -> false
        assertFalse(
            DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(
                local,
                DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta(
                    fileId = "drive-file-5",
                    sizeBytes = 1_048_576L,
                    md5Checksum = null,
                    sha256Checksum = null
                )
            )
        )

        // Blank fileId -> false
        assertFalse(
            DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(
                local,
                DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta(
                    fileId = "   ",
                    sizeBytes = 1_048_576L,
                    md5Checksum = local.md5Hex,
                    sha256Checksum = local.sha256Hex
                )
            )
        )
    }

    @Test
    fun shouldAllowOffloadNowEnforcesUnmeteredWifiStationaryAndHardwareGuard() {
        assertTrue(
            DvrDriveVideoOffloadPolicy.shouldAllowOffloadNow(
                isOnUnmeteredWifi = true,
                isRiding = false,
                speedKmh = 0.0,
                hardwareAllowed = true
            )
        )
        assertTrue(
            DvrDriveVideoOffloadPolicy.shouldAllowOffloadNow(
                isOnUnmeteredWifi = true,
                isRiding = false,
                speedKmh = 2.0,
                hardwareAllowed = true
            )
        )

        // Metered / cellular -> false
        assertFalse(
            DvrDriveVideoOffloadPolicy.shouldAllowOffloadNow(
                isOnUnmeteredWifi = false,
                isRiding = false,
                speedKmh = 0.0,
                hardwareAllowed = true
            )
        )

        // Riding -> false
        assertFalse(
            DvrDriveVideoOffloadPolicy.shouldAllowOffloadNow(
                isOnUnmeteredWifi = true,
                isRiding = true,
                speedKmh = 0.0,
                hardwareAllowed = true
            )
        )

        // Moving > 2 km/h or NaN -> false
        assertFalse(
            DvrDriveVideoOffloadPolicy.shouldAllowOffloadNow(
                isOnUnmeteredWifi = true,
                isRiding = false,
                speedKmh = 2.1,
                hardwareAllowed = true
            )
        )
        assertFalse(
            DvrDriveVideoOffloadPolicy.shouldAllowOffloadNow(
                isOnUnmeteredWifi = true,
                isRiding = false,
                speedKmh = Double.NaN,
                hardwareAllowed = true
            )
        )

        // Hot / low-RAM hardware guard -> false
        assertFalse(
            DvrDriveVideoOffloadPolicy.shouldAllowOffloadNow(
                isOnUnmeteredWifi = true,
                isRiding = false,
                speedKmh = 0.0,
                hardwareAllowed = false
            )
        )
    }

    @Test
    fun selectOldestEligibleClipsFiltersPreAndRecentAndSortsOldestFirst() {
        val nowMs = 2_000_000L
        val clips = listOf(
            DvrClipCandidate("clip_mid.ts", 20_000_000L, nowMs - 300_000L),
            DvrClipCandidate("pre_buffer.ts", 15_000_000L, nowMs - 900_000L),
            DvrClipCandidate("clip_too_fresh.ts", 18_000_000L, nowMs - 239_999L),
            DvrClipCandidate("clip_oldest.ts", 22_000_000L, nowMs - 600_000L),
            DvrClipCandidate("clip_newest_eligible.ts", 25_000_000L, nowMs - 240_000L),
            DvrClipCandidate("clip_partial.ts.part", 10_000_000L, nowMs - 700_000L),
            DvrClipCandidate("clip_temp.ts.tmp", 10_000_000L, nowMs - 700_000L)
        )

        val selected = DvrDriveVideoOffloadPolicy.selectOldestEligibleClips(
            files = clips,
            nowMs = nowMs,
            maxCount = 2
        )

        assertEquals(listOf("clip_oldest.ts", "clip_mid.ts"), selected.map { it.name })
        assertEquals(
            emptyList<DvrClipCandidate>(),
            DvrDriveVideoOffloadPolicy.selectOldestEligibleClips(clips, nowMs, maxCount = 0)
        )
    }

    @Test
    fun computeLocalClipDigestMatchesExactMd5AndSha256() {
        val tempDir = Files.createTempDirectory("drive_digest_test").toFile()
        try {
            val payload = ByteArray(150_000) { i -> ((i * 31) and 0xFF).toByte() }
            val clipFile = File(tempDir, "20261218_053000_F.ts").apply {
                writeBytes(payload)
            }

            val expectedMd5 = MessageDigest.getInstance("MD5")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }
            val expectedSha256 = MessageDigest.getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }

            val digest = DvrDriveVideoOffloadPolicy.computeLocalClipDigest(clipFile)
            assertEquals(payload.size.toLong(), digest.sizeBytes)
            assertEquals(expectedMd5, digest.md5Hex)
            assertEquals(expectedSha256, digest.sha256Hex)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
