package com.motogeek.telemetry.domain.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class StagedOfflineImportTest {

    @Test
    fun laosCountrySpec_containsAllFiveBrouterSegments() {
        val laos = OfflineMapManager.COUNTRY_CATALOG.firstOrNull { it.code == "LA" }
        assertTrue("Laos CountryMapSpec must exist", laos != null)
        assertEquals(
            setOf("E100_N15.rd5", "E100_N20.rd5", "E105_N10.rd5", "E105_N15.rd5", "E105_N20.rd5"),
            laos!!.brouterSegments.toSet()
        )
    }

    @Test
    fun importStagedOfflineFilesFromDir_importsValidAndRejectsCorruptMap() {
        val root = createTempDirectory("kurve_staged_import_").toFile()
        try {
            val staged = File(root, "staged").apply { mkdirs() }
            val mapsforge = File(root, "mapsforge")
            val segments = File(root, "segments4")
            val profiles = File(root, "profiles2")

            val validMap = File(staged, "laos.map").apply {
                writeBytes("mapsforge binary OSM\u0000\u0001\u0002".toByteArray(Charsets.US_ASCII))
            }
            val badMap = File(staged, "corrupt.map").apply {
                writeBytes("not a valid map file".toByteArray(Charsets.US_ASCII))
            }
            val rd5 = File(staged, "E105_N15.rd5").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val lookups = File(staged, "lookups.dat").apply { writeText("lookups") }
            val ignored = File(staged, "readme.txt").apply { writeText("ignore") }

            val count = PersistentStorageManager.importStagedOfflineFilesFromDir(
                stagedDir = staged,
                mapsforgeDir = mapsforge,
                brouterSegmentsDir = segments,
                brouterProfilesDir = profiles
            )

            assertEquals(3, count)
            assertTrue(File(mapsforge, "laos.map").exists())
            assertFalse(validMap.exists())
            assertFalse(File(mapsforge, "corrupt.map").exists())
            assertTrue(badMap.exists())
            assertTrue(File(segments, "E105_N15.rd5").exists())
            assertFalse(rd5.exists())
            assertTrue(File(profiles, "lookups.dat").exists())
            assertFalse(lookups.exists())
            assertTrue(ignored.exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
