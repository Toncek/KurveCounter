package com.motogeek.telemetry.launcher

import com.motogeek.telemetry.data.local.DvrDriveUploadSessionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.time.ZoneOffset

class DvrDriveVideoOffloaderTest {

    @Test
    fun chunkSizeIs8MiBMultipleOf256KiBAndProducesAlignedRanges() {
        val eightMiB = 8L * 1024L * 1024L
        assertEquals(eightMiB, DvrDriveVideoOffloadPolicy.RESUMABLE_CHUNK_SIZE_BYTES.toLong())
        assertEquals(0L, eightMiB % DvrDriveVideoOffloadPolicy.RESUMABLE_CHUNK_GRANULARITY_BYTES)
        assertEquals(32L, eightMiB / DvrDriveVideoOffloadPolicy.RESUMABLE_CHUNK_GRANULARITY_BYTES)

        val totalSize = 20L * 1024L * 1024L // 20 MiB
        val chunk1 = DvrDriveVideoOffloadPolicy.computeResumableChunkRange(0L, totalSize)
        assertEquals(0L, chunk1.startByte)
        assertEquals(8_388_607L, chunk1.endByteInclusive)
        assertEquals(eightMiB, chunk1.lengthBytes)
        assertFalse(chunk1.isFinalChunk)
        assertEquals("bytes 0-8388607/20971520", chunk1.toContentRangeHeader())

        val nextOffset1 = DvrDriveVideoOffloadPolicy.parseRangeHeaderNextOffset("bytes=0-8388607", totalSize)
        assertEquals(8_388_608L, nextOffset1)

        val chunk2 = DvrDriveVideoOffloadPolicy.computeResumableChunkRange(nextOffset1, totalSize)
        assertEquals(8_388_608L, chunk2.startByte)
        assertEquals(16_777_215L, chunk2.endByteInclusive)
        assertEquals(eightMiB, chunk2.lengthBytes)
        assertFalse(chunk2.isFinalChunk)

        val nextOffset2 = DvrDriveVideoOffloadPolicy.parseRangeHeaderNextOffset("BYTES=0-16777215", totalSize)
        val chunk3 = DvrDriveVideoOffloadPolicy.computeResumableChunkRange(nextOffset2, totalSize)
        assertEquals(16_777_216L, chunk3.startByte)
        assertEquals(20_971_519L, chunk3.endByteInclusive)
        assertEquals(4L * 1024L * 1024L, chunk3.lengthBytes)
        assertTrue(chunk3.isFinalChunk)

        // Missing or invalid Range header falls back safely to 0L; oversized range clamps to totalSize
        assertEquals(0L, DvrDriveVideoOffloadPolicy.parseRangeHeaderNextOffset(null, totalSize))
        assertEquals(0L, DvrDriveVideoOffloadPolicy.parseRangeHeaderNextOffset("invalid", totalSize))
        assertEquals(totalSize, DvrDriveVideoOffloadPolicy.parseRangeHeaderNextOffset("bytes=0-99999999", totalSize))
    }

    @Test
    fun singlePassDualHashVerificationPrefersSha256FallsBackToMd5AndFailsClosed() {
        val tempDir = Files.createTempDirectory("drive_dual_hash_test").toFile()
        try {
            val payload = ByteArray(300_000) { i -> ((i * 73 + 11) and 0xFF).toByte() }
            val clipFile = File(tempDir, "20261218_093000_F.ts").apply { writeBytes(payload) }

            val expectedMd5 = MessageDigest.getInstance("MD5")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }
            val expectedSha256 = MessageDigest.getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }

            val local = DvrDriveVideoOffloadPolicy.computeLocalClipDigest(clipFile)
            assertEquals(payload.size.toLong(), local.sizeBytes)
            assertEquals(expectedMd5, local.md5Hex)
            assertEquals(expectedSha256, local.sha256Hex)

            // Null remote hashes -> fail closed (never delete local clip)
            assertFalse(
                DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(
                    local,
                    DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta(
                        fileId = "file-1",
                        sizeBytes = local.sizeBytes,
                        md5Checksum = null,
                        sha256Checksum = null
                    )
                )
            )

            // Blank remote hashes -> fail closed
            assertFalse(
                DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(
                    local,
                    DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta(
                        fileId = "file-1",
                        sizeBytes = local.sizeBytes,
                        md5Checksum = "   ",
                        sha256Checksum = ""
                    )
                )
            )

            // SHA-256 preferred: mismatching SHA-256 MUST fail closed even if MD5 matches
            assertFalse(
                DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(
                    local,
                    DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta(
                        fileId = "file-2",
                        sizeBytes = local.sizeBytes,
                        md5Checksum = expectedMd5,
                        sha256Checksum = "0".repeat(64)
                    )
                )
            )

            // SHA-256 null -> fallback to MD5 succeeds when exact size & MD5 match
            assertTrue(
                DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(
                    local,
                    DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta(
                        fileId = "file-3",
                        sizeBytes = local.sizeBytes,
                        md5Checksum = expectedMd5.uppercase(),
                        sha256Checksum = null
                    )
                )
            )

            // SHA-256 matches + exact size -> true
            assertTrue(
                DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(
                    local,
                    DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta(
                        fileId = "file-4",
                        sizeBytes = local.sizeBytes,
                        md5Checksum = null,
                        sha256Checksum = expectedSha256
                    )
                )
            )

            // Size mismatch -> fail closed even if hashes match
            assertFalse(
                DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(
                    local,
                    DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta(
                        fileId = "file-5",
                        sizeBytes = local.sizeBytes - 1L,
                        md5Checksum = expectedMd5,
                        sha256Checksum = expectedSha256
                    )
                )
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun driveErrorClassifierDistinguishesQuotaExceededFromRateLimitsAndTransientFailures() {
        val quotaJson = """
            {
              "error": {
                "code": 403,
                "message": "The user's Drive storage quota has been exceeded.",
                "errors": [
                  {
                    "domain": "usageLimits",
                    "reason": "storageQuotaExceeded",
                    "message": "The user's Drive storage quota has been exceeded."
                  }
                ]
              }
            }
        """.trimIndent()
        val quotaClass = DvrDriveVideoOffloadPolicy.classifyDriveHttpError(403, quotaJson)
        assertEquals(
            DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.FATAL_STORAGE_QUOTA_EXCEEDED,
            quotaClass.action
        )
        assertEquals(listOf("storageQuotaExceeded"), quotaClass.reasons)

        val userRateLimitJson = """
            {
              "error": {
                "code": 403,
                "message": "User rate limit exceeded.",
                "errors": [
                  {
                    "domain": "usageLimits",
                    "reason": "userRateLimitExceeded",
                    "message": "User rate limit exceeded."
                  }
                ]
              }
            }
        """.trimIndent()
        assertEquals(
            DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.RETRY_RATE_LIMIT_OR_TRANSIENT,
            DvrDriveVideoOffloadPolicy.classifyDriveHttpError(403, userRateLimitJson).action
        )

        val rateLimitJson = """
            {
              "error": {
                "code": 403,
                "errors": [{"reason": "rateLimitExceeded"}]
              }
            }
        """.trimIndent()
        assertEquals(
            DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.RETRY_RATE_LIMIT_OR_TRANSIENT,
            DvrDriveVideoOffloadPolicy.classifyDriveHttpError(403, rateLimitJson).action
        )

        assertEquals(
            DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.RETRY_RATE_LIMIT_OR_TRANSIENT,
            DvrDriveVideoOffloadPolicy.classifyDriveHttpError(429, null).action
        )
        assertEquals(
            DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.RETRY_RATE_LIMIT_OR_TRANSIENT,
            DvrDriveVideoOffloadPolicy.classifyDriveHttpError(503, "{}").action
        )
        assertEquals(
            DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.RESTART_SESSION,
            DvrDriveVideoOffloadPolicy.classifyDriveHttpError(410, null).action
        )
        assertEquals(
            DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.REAUTH_REQUIRED,
            DvrDriveVideoOffloadPolicy.classifyDriveHttpError(401, null).action
        )
        assertEquals(
            DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.FATAL_ABORT,
            DvrDriveVideoOffloadPolicy.classifyDriveHttpError(400, """{"error":{"message":"Bad request"}}""").action
        )
    }

    @Test
    fun resumableSessionExpiresStrictlyAtSixAndAHalfDays() {
        val expectedTtlMs = (6.5 * 24.0 * 3600.0 * 1000.0).toLong()
        assertEquals(expectedTtlMs, DvrDriveVideoOffloadPolicy.SESSION_TTL_MS)

        val createdAtMs = 1_700_000_000_000L
        val fileSize = 64L * 1024L * 1024L
        val session = DvrDriveUploadSessionEntity(
            localPath = "/storage/SD/DCIM/LockVideo/clip_01.ts",
            sessionUri = "https://www.googleapis.com/upload/drive/v3/files?upload_id=abc123",
            fileSize = fileSize,
            confirmedOffset = 16L * 1024L * 1024L,
            createdAtMs = createdAtMs
        )

        // Valid just before 6.5 days
        assertTrue(
            DvrDriveVideoOffloadPolicy.isUploadSessionValid(
                session = session,
                currentFileSize = fileSize,
                nowMs = createdAtMs + expectedTtlMs - 1L
            )
        )

        // Expired at exactly 6.5 days and after
        assertFalse(
            DvrDriveVideoOffloadPolicy.isUploadSessionValid(
                session = session,
                currentFileSize = fileSize,
                nowMs = createdAtMs + expectedTtlMs
            )
        )
        assertFalse(
            DvrDriveVideoOffloadPolicy.isUploadSessionValid(
                session = session,
                currentFileSize = fileSize,
                nowMs = createdAtMs + expectedTtlMs + 60_000L
            )
        )

        // Invalid if file size changed, URI is blank, or confirmedOffset >= fileSize
        assertFalse(
            DvrDriveVideoOffloadPolicy.isUploadSessionValid(
                session = session,
                currentFileSize = fileSize + 1L,
                nowMs = createdAtMs + 1_000L
            )
        )
        assertFalse(
            DvrDriveVideoOffloadPolicy.isUploadSessionValid(
                session = session.copy(sessionUri = "  "),
                currentFileSize = fileSize,
                nowMs = createdAtMs + 1_000L
            )
        )
        assertFalse(
            DvrDriveVideoOffloadPolicy.isUploadSessionValid(
                session = session.copy(confirmedOffset = fileSize),
                currentFileSize = fileSize,
                nowMs = createdAtMs + 1_000L
            )
        )
    }

    @Test
    fun helperPoliciesEnforceFieldsQueryMonthFolderSsidSanitizationAndSpeedGuard() {
        assertTrue(
            DvrDriveVideoOffloadPolicy.RESUMABLE_UPLOAD_INIT_URL
                .contains("uploadType=resumable&fields=id,size,md5Checksum,sha256Checksum")
        )

        val parsedMeta = DvrDriveVideoOffloadPolicy.parseRemoteDriveMetaJson(
            """{"id":"drv-99","size":"123456","md5Checksum":"abc","sha256Checksum":"def"}"""
        )
        assertEquals("drv-99", parsedMeta?.fileId)
        assertEquals(123456L, parsedMeta?.sizeBytes)
        assertEquals("abc", parsedMeta?.md5Checksum)
        assertEquals("def", parsedMeta?.sha256Checksum)

        // Exponential backoff with jitter grows smoothly and caps cleanly
        val b0 = DvrDriveVideoOffloadPolicy.computeBackoffWithJitterMs(0, baseDelayMs = 1_000L, maxDelayMs = 10_000L, jitterFraction = 0.25, randomUnit = 0.0)
        val b1 = DvrDriveVideoOffloadPolicy.computeBackoffWithJitterMs(1, baseDelayMs = 1_000L, maxDelayMs = 10_000L, jitterFraction = 0.25, randomUnit = 1.0)
        val bCap = DvrDriveVideoOffloadPolicy.computeBackoffWithJitterMs(8, baseDelayMs = 1_000L, maxDelayMs = 10_000L, jitterFraction = 0.25, randomUnit = 1.0)
        assertEquals(1_000L, b0)
        assertEquals(2_500L, b1)
        assertEquals(10_000L, bCap)

        // YYYY-MM folder formatting
        assertEquals(
            "2026-12",
            DvrDriveVideoOffloadPolicy.resolveMonthFolderName(
                lastModifiedMs = 1_797_590_400_000L, // 2026-12-18T10:40:00Z
                zoneId = ZoneOffset.UTC
            )
        )

        // SSID sanitization rejects <unknown ssid>
        assertNull(DvrDriveVideoOffloadPolicy.sanitizeWifiSsid(null))
        assertNull(DvrDriveVideoOffloadPolicy.sanitizeWifiSsid("<unknown ssid>"))
        assertNull(DvrDriveVideoOffloadPolicy.sanitizeWifiSsid("\"<UNKNOWN SSID>\""))
        assertEquals("GarageWifi", DvrDriveVideoOffloadPolicy.sanitizeWifiSsid("\"GarageWifi\""))

        // Stationary offload speed guard <= 1.0 km/h
        assertTrue(DvrDriveVideoOffloadPolicy.isStationaryForOffload(0.0))
        assertTrue(DvrDriveVideoOffloadPolicy.isStationaryForOffload(1.0))
        assertFalse(DvrDriveVideoOffloadPolicy.isStationaryForOffload(1.1))
        assertFalse(DvrDriveVideoOffloadPolicy.isStationaryForOffload(Double.NaN))
    }
}
