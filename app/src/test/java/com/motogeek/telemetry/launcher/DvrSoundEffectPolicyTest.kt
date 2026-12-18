package com.motogeek.telemetry.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DvrSoundEffectPolicyTest {

    @Test
    fun policyConstantsMatchExpectedDefaults() {
        assertEquals(15_000L, DvrSoundEffectPolicy.DEBOUNCE_MS)
        assertEquals("MotoDVR/sounds", DvrSoundEffectPolicy.CUSTOM_DIR_RELATIVE)
        assertEquals(0.30f, DvrSoundEffectPolicy.SPEAKER_GAIN, 0.0001f)
        assertEquals(0.75f, DvrSoundEffectPolicy.BT_A2DP_GAIN, 0.0001f)
    }

    @Test
    fun resolvePlayerGainLimitsSpeakerAndBoostsBluetoothA2dp() {
        assertEquals(0.30f, DvrSoundEffectPolicy.resolvePlayerGain(false), 0.0001f)
        assertEquals(0.75f, DvrSoundEffectPolicy.resolvePlayerGain(true), 0.0001f)
    }

    @Test
    fun shouldPlayRespectsEnabledFlagAndDebounceWindow() {
        assertFalse(DvrSoundEffectPolicy.shouldPlay(enabled = false, lastPlayedMs = -1L, nowMs = 0L))
        assertFalse(DvrSoundEffectPolicy.shouldPlay(enabled = false, lastPlayedMs = 1_000L, nowMs = 100_000L))

        // First playback always allowed when enabled
        assertTrue(DvrSoundEffectPolicy.shouldPlay(enabled = true, lastPlayedMs = -1L, nowMs = 0L))
        assertTrue(DvrSoundEffectPolicy.shouldPlay(enabled = true, lastPlayedMs = -1L, nowMs = 5_000L))

        // Inside debounce window
        assertFalse(DvrSoundEffectPolicy.shouldPlay(enabled = true, lastPlayedMs = 10_000L, nowMs = 10_000L))
        assertFalse(
            DvrSoundEffectPolicy.shouldPlay(
                enabled = true,
                lastPlayedMs = 10_000L,
                nowMs = 10_000L + DvrSoundEffectPolicy.DEBOUNCE_MS - 1L
            )
        )

        // Exact boundary and past debounce window
        assertTrue(
            DvrSoundEffectPolicy.shouldPlay(
                enabled = true,
                lastPlayedMs = 10_000L,
                nowMs = 10_000L + DvrSoundEffectPolicy.DEBOUNCE_MS
            )
        )
        assertTrue(
            DvrSoundEffectPolicy.shouldPlay(
                enabled = true,
                lastPlayedMs = 10_000L,
                nowMs = 10_000L + DvrSoundEffectPolicy.DEBOUNCE_MS + 1L
            )
        )

        // Custom debounce override
        assertFalse(DvrSoundEffectPolicy.shouldPlay(enabled = true, lastPlayedMs = 1_000L, nowMs = 1_499L, debounceMs = 500L))
        assertTrue(DvrSoundEffectPolicy.shouldPlay(enabled = true, lastPlayedMs = 1_000L, nowMs = 1_500L, debounceMs = 500L))
    }

    @Test
    fun resolveCustomFileReturnsNullWhenDirectoryMissingOrInvalid() {
        val tempRoot = Files.createTempDirectory("dvr_sound_missing_test").toFile()
        try {
            val missingDir = File(tempRoot, "does_not_exist")
            assertNull(DvrSoundEffectPolicy.resolveCustomFile(missingDir, DvrSoundEffectPolicy.SoundEvent.BOOT))
            assertNull(DvrSoundEffectPolicy.resolveCustomFile(missingDir, DvrSoundEffectPolicy.SoundEvent.SHUTDOWN))

            val regularFile = File(tempRoot, "not_a_dir").apply { writeText("abc") }
            assertNull(DvrSoundEffectPolicy.resolveCustomFile(regularFile, DvrSoundEffectPolicy.SoundEvent.BOOT))

            val emptyDir = File(tempRoot, "empty").apply { mkdirs() }
            File(emptyDir, "other.ogg").writeBytes(byteArrayOf(1, 2, 3))
            assertNull(DvrSoundEffectPolicy.resolveCustomFile(emptyDir, DvrSoundEffectPolicy.SoundEvent.BOOT))
            assertNull(DvrSoundEffectPolicy.resolveCustomFile(emptyDir, DvrSoundEffectPolicy.SoundEvent.SHUTDOWN))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun resolveCustomFilePrefersOggOverMp3OverWavAndIgnoresZeroByteFiles() {
        val tempRoot = Files.createTempDirectory("dvr_sound_priority_test").toFile()
        try {
            val bootWav = File(tempRoot, "boot.wav").apply { writeBytes(byteArrayOf(1, 2)) }
            assertEquals(bootWav, DvrSoundEffectPolicy.resolveCustomFile(tempRoot, DvrSoundEffectPolicy.SoundEvent.BOOT))
            assertNull(DvrSoundEffectPolicy.resolveCustomFile(tempRoot, DvrSoundEffectPolicy.SoundEvent.SHUTDOWN))

            // Zero-byte boot.ogg should be skipped in favor of valid boot.mp3
            File(tempRoot, "boot.ogg").writeBytes(ByteArray(0))
            val bootMp3 = File(tempRoot, "boot.mp3").apply { writeBytes(byteArrayOf(3, 4)) }
            assertEquals(bootMp3, DvrSoundEffectPolicy.resolveCustomFile(tempRoot, DvrSoundEffectPolicy.SoundEvent.BOOT))

            // Non-empty boot.ogg wins over mp3 and wav
            val bootOgg = File(tempRoot, "boot.ogg").apply { writeBytes(byteArrayOf(5, 6)) }
            assertEquals(bootOgg, DvrSoundEffectPolicy.resolveCustomFile(tempRoot, DvrSoundEffectPolicy.SoundEvent.BOOT))

            // Directory named shutdown.ogg should not match; valid shutdown.wav should match
            File(tempRoot, "shutdown.ogg").mkdirs()
            val shutdownWav = File(tempRoot, "shutdown.wav").apply { writeBytes(byteArrayOf(7, 8)) }
            assertEquals(shutdownWav, DvrSoundEffectPolicy.resolveCustomFile(tempRoot, DvrSoundEffectPolicy.SoundEvent.SHUTDOWN))

            val shutdownMp3 = File(tempRoot, "shutdown.mp3").apply { writeBytes(byteArrayOf(9, 10)) }
            assertEquals(shutdownMp3, DvrSoundEffectPolicy.resolveCustomFile(tempRoot, DvrSoundEffectPolicy.SoundEvent.SHUTDOWN))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
