package com.motogeek.telemetry.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DvrVideoRemuxerTest {

    @Test
    fun buildMp4FileNameExtractsBasenameAndStripsTsCaseInsensitively() {
        assertEquals("20261217_100000_F.mp4", DvrRemuxPolicy.buildMp4FileName("20261217_100000_F.ts"))
        assertEquals("20261217_100000_R.mp4", DvrRemuxPolicy.buildMp4FileName("20261217_100000_R.TS"))
        assertEquals("clip_01.mp4", DvrRemuxPolicy.buildMp4FileName("clip_01.Ts"))
        assertEquals("clip_02.mp4", DvrRemuxPolicy.buildMp4FileName("/storage/sd/DCIM/LockVideo/clip_02.TS"))
        assertEquals("clip_03.mp4", DvrRemuxPolicy.buildMp4FileName("LockVideo\\clip_03.ts"))
        assertEquals("already_no_ext.mp4", DvrRemuxPolicy.buildMp4FileName("already_no_ext"))
    }

    @Test
    fun clampMonotonicPtsUsEnforcesNonNegativeAndStrictlyIncreasingPts() {
        assertEquals(0L, DvrRemuxPolicy.clampMonotonicPtsUs(-500L, -1L))
        assertEquals(0L, DvrRemuxPolicy.clampMonotonicPtsUs(0L, -1L))
        assertEquals(33_333L, DvrRemuxPolicy.clampMonotonicPtsUs(33_333L, -1L))

        assertEquals(66_666L, DvrRemuxPolicy.clampMonotonicPtsUs(66_666L, 33_333L))
        assertEquals(33_334L, DvrRemuxPolicy.clampMonotonicPtsUs(33_333L, 33_333L))
        assertEquals(33_334L, DvrRemuxPolicy.clampMonotonicPtsUs(10_000L, 33_333L))
        assertEquals(1L, DvrRemuxPolicy.clampMonotonicPtsUs(0L, 0L))
    }

    @Test
    fun isEligibleForMp4RemuxEnforcesPrefixExtensionSizeAgeAndExistingMp4() {
        val nowMs = 1_000_000L
        val existingMp4s = setOf("already_done.mp4")

        val eligible = DvrClipMeta(
            name = "20261217_100000_F.ts",
            sizeBytes = 4_096L,
            lastModifiedMs = nowMs - DvrRemuxPolicy.MIN_REMUX_AGE_MS
        )
        assertTrue(DvrRemuxPolicy.isEligibleForMp4Remux(eligible, nowMs, existingMp4s))

        val eligibleUpper = eligible.copy(name = "20261217_100000_R.TS")
        assertTrue(DvrRemuxPolicy.isEligibleForMp4Remux(eligibleUpper, nowMs, existingMp4s))

        // Reject pre_*.ts
        assertFalse(
            DvrRemuxPolicy.isEligibleForMp4Remux(
                eligible.copy(name = "pre_20261217_100000_F.ts"),
                nowMs,
                existingMp4s
            )
        )
        assertFalse(
            DvrRemuxPolicy.isEligibleForMp4Remux(
                eligible.copy(name = "PRE_buffer.TS"),
                nowMs,
                existingMp4s
            )
        )

        // Reject non-.ts
        assertFalse(
            DvrRemuxPolicy.isEligibleForMp4Remux(
                eligible.copy(name = "clip.mp4"),
                nowMs,
                existingMp4s
            )
        )
        assertFalse(
            DvrRemuxPolicy.isEligibleForMp4Remux(
                eligible.copy(name = "clip.ts.tmp"),
                nowMs,
                existingMp4s
            )
        )

        // Reject sizeBytes <= 0
        assertFalse(
            DvrRemuxPolicy.isEligibleForMp4Remux(
                eligible.copy(sizeBytes = 0L),
                nowMs,
                existingMp4s
            )
        )
        assertFalse(
            DvrRemuxPolicy.isEligibleForMp4Remux(
                eligible.copy(sizeBytes = -1L),
                nowMs,
                existingMp4s
            )
        )

        // Reject age < MIN_REMUX_AGE_MS
        assertFalse(
            DvrRemuxPolicy.isEligibleForMp4Remux(
                eligible.copy(lastModifiedMs = nowMs - DvrRemuxPolicy.MIN_REMUX_AGE_MS + 1L),
                nowMs,
                existingMp4s
            )
        )

        // Reject already remuxed
        assertFalse(
            DvrRemuxPolicy.isEligibleForMp4Remux(
                eligible.copy(name = "already_done.ts"),
                nowMs,
                existingMp4s
            )
        )
        assertFalse(
            DvrRemuxPolicy.isEligibleForMp4Remux(
                eligible.copy(name = "ALREADY_DONE.TS"),
                nowMs,
                existingMp4s
            )
        )
    }
}
