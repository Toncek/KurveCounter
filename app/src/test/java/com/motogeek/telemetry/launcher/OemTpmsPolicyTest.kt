package com.motogeek.telemetry.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OemTpmsPolicyTest {

    @Test
    fun convertPressureConvertsBarAndPsiCaseInsensitively() {
        assertEquals(14.50377f, OemTpmsPolicy.convertPressure(1.0f, "Bar", "PSI"), 0.0001f)
        assertEquals(29.00754f, OemTpmsPolicy.convertPressure(2.0f, "bar", "psi"), 0.0001f)
        assertEquals(2.0f, OemTpmsPolicy.convertPressure(29.00754f, "PSI", "Bar"), 0.0001f)
        assertEquals(4.005855f, OemTpmsPolicy.convertPressure(58.1f, "psi", "BAR"), 0.0002f)
    }

    @Test
    fun convertPressurePassesThroughSameNullBlankOrUnknownUnits() {
        assertEquals(32.5f, OemTpmsPolicy.convertPressure(32.5f, "PSI", "psi"), 0.0001f)
        assertEquals(2.2f, OemTpmsPolicy.convertPressure(2.2f, "Bar", "BAR"), 0.0001f)
        assertEquals(25.0f, OemTpmsPolicy.convertPressure(25.0f, null, "Bar"), 0.0001f)
        assertEquals(25.0f, OemTpmsPolicy.convertPressure(25.0f, "PSI", null), 0.0001f)
        assertEquals(25.0f, OemTpmsPolicy.convertPressure(25.0f, "", "Bar"), 0.0001f)
        assertEquals(25.0f, OemTpmsPolicy.convertPressure(25.0f, "KPA", "PSI"), 0.0001f)
        assertTrue(OemTpmsPolicy.convertPressure(Float.NaN, "Bar", "PSI").isNaN())
    }

    @Test
    fun isPressureOutOfRangeEnforcesLowAndHighBounds() {
        assertFalse(OemTpmsPolicy.isPressureOutOfRange(null, 25.0f, 58.1f))
        assertFalse(OemTpmsPolicy.isPressureOutOfRange(Float.NaN, 25.0f, 58.1f))
        assertFalse(OemTpmsPolicy.isPressureOutOfRange(25.0f, 25.0f, 58.1f))
        assertFalse(OemTpmsPolicy.isPressureOutOfRange(36.0f, 25.0f, 58.1f))
        assertFalse(OemTpmsPolicy.isPressureOutOfRange(58.1f, 25.0f, 58.1f))

        assertTrue(OemTpmsPolicy.isPressureOutOfRange(24.99f, 25.0f, 58.1f))
        assertTrue(OemTpmsPolicy.isPressureOutOfRange(58.11f, 25.0f, 58.1f))

        // Disabled/inverted highWarn (highWarn <= lowWarn) only checks lowWarn
        assertFalse(OemTpmsPolicy.isPressureOutOfRange(65.0f, 25.0f, 25.0f))
        assertTrue(OemTpmsPolicy.isPressureOutOfRange(24.0f, 25.0f, 20.0f))
    }

    @Test
    fun listLockedClipsInDirFiltersTsAndSortsDescending() {
        val tempRoot = Files.createTempDirectory("oem_lock_clips_test").toFile()
        try {
            val older = File(tempRoot, "20261217_100000_F.ts").apply {
                writeBytes(ByteArray(128))
                setLastModified(1_000_000L)
            }
            val newer = File(tempRoot, "20261217_100500_F.ts").apply {
                writeBytes(ByteArray(256))
                setLastModified(2_000_000L)
            }
            File(tempRoot, "ignored.jpg").writeBytes(ByteArray(64))
            File(tempRoot, ".hidden.ts").writeBytes(ByteArray(64))

            val clips = OemSystemBridge.listLockedClipsInDir(tempRoot)
            assertEquals(listOf(newer.name, older.name), clips.map { it.name })
            assertEquals(256L, clips.first().sizeBytes)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun deleteLockedClipInDirRespectsPreBufferAgeAndPathSafety() {
        val tempRoot = Files.createTempDirectory("oem_delete_clip_test").toFile()
        try {
            val nowMs = 5_000_000L
            val eligible = File(tempRoot, "20261217_100000_F.ts").apply {
                writeBytes(ByteArray(512))
                setLastModified(nowMs - DvrStoragePolicy.MIN_CLIP_AGE_MS)
            }
            val tooYoung = File(tempRoot, "20261217_100400_F.ts").apply {
                writeBytes(ByteArray(512))
                setLastModified(nowMs - DvrStoragePolicy.MIN_CLIP_AGE_MS + 1_000L)
            }
            val preBuffer = File(tempRoot, "pre_20261217_100000_F.ts").apply {
                writeBytes(ByteArray(512))
                setLastModified(nowMs - 600_000L)
            }

            assertFalse(OemSystemBridge.deleteLockedClipInDir(tempRoot, "../escape.ts", nowMs))
            assertFalse(OemSystemBridge.deleteLockedClipInDir(tempRoot, preBuffer.name, nowMs))
            assertFalse(OemSystemBridge.deleteLockedClipInDir(tempRoot, tooYoung.name, nowMs))
            assertTrue(OemSystemBridge.deleteLockedClipInDir(tempRoot, eligible.name, nowMs))
            assertFalse(eligible.exists())
            assertTrue(tooYoung.exists())
            assertTrue(preBuffer.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun parseThermalMillidegreesHandlesMillidegreesDegreesAndInvalidValues() {
        assertEquals(66, OemSystemBridge.parseThermalMillidegrees("66332\n"))
        assertEquals(72, OemSystemBridge.parseThermalMillidegrees("72"))
        assertNull(OemSystemBridge.parseThermalMillidegrees(""))
        assertNull(OemSystemBridge.parseThermalMillidegrees("-5000"))
        assertNull(OemSystemBridge.parseThermalMillidegrees("999999"))
        assertNull(OemSystemBridge.parseThermalMillidegrees(null))
    }
}
