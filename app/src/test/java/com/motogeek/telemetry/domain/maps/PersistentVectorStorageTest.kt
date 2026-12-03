package com.motogeek.telemetry.domain.maps

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PersistentVectorStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createSqliteBytes(tag: String, totalBytes: Int = 8192): ByteArray {
        val header = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
        val out = ByteArray(totalBytes)
        System.arraycopy(header, 0, out, 0, header.size)
        val tagBytes = tag.toByteArray(Charsets.UTF_8)
        System.arraycopy(tagBytes, 0, out, header.size, minOf(tagBytes.size, totalBytes - header.size))
        return out
    }

    @Test
    fun isValidSqliteHeader_validatesMagicAndMinimumSize() {
        val missing = File(tempFolder.root, "missing.db")
        assertFalse(PersistentStorageManager.isValidSqliteHeader(missing))

        val dir = tempFolder.newFolder("some_dir")
        assertFalse(PersistentStorageManager.isValidSqliteHeader(dir))

        val tooSmall = tempFolder.newFile("small.db")
        tooSmall.writeBytes(createSqliteBytes("SMALL", totalBytes = 1024))
        assertFalse(PersistentStorageManager.isValidSqliteHeader(tooSmall))

        val badMagic = tempFolder.newFile("bad_magic.db")
        badMagic.writeBytes(ByteArray(8192) { 0x41 })
        assertFalse(PersistentStorageManager.isValidSqliteHeader(badMagic))

        val valid = tempFolder.newFile("valid.db")
        valid.writeBytes(createSqliteBytes("VALID_DB", totalBytes = 4096))
        assertTrue(PersistentStorageManager.isValidSqliteHeader(valid))
    }

    @Test
    fun backupDbFileSafely_neverOverwritesValidVaultWithMissingOrInvalidLiveDb() {
        val vaultBytes = createSqliteBytes("VAULT_GOOD", totalBytes = 8192)
        val vaultDb = File(tempFolder.root, "vault/mbgl-offline.db").apply {
            parentFile?.mkdirs()
            writeBytes(vaultBytes)
        }

        val missingLive = File(tempFolder.root, "missing_live.db")
        assertFalse(PersistentStorageManager.backupDbFileSafely(missingLive, vaultDb, forceOverwriteEvenIfEmpty = false))
        assertArrayEquals(vaultBytes, vaultDb.readBytes())

        val invalidLive = tempFolder.newFile("invalid_live.db")
        invalidLive.writeBytes(ByteArray(8192) { 0x55 })
        assertFalse(PersistentStorageManager.backupDbFileSafely(invalidLive, vaultDb, forceOverwriteEvenIfEmpty = false))
        assertArrayEquals(vaultBytes, vaultDb.readBytes())

        val tinyLive = tempFolder.newFile("tiny_live.db")
        tinyLive.writeBytes(createSqliteBytes("TINY", totalBytes = 512))
        assertFalse(PersistentStorageManager.backupDbFileSafely(tinyLive, vaultDb, forceOverwriteEvenIfEmpty = false))
        assertArrayEquals(vaultBytes, vaultDb.readBytes())
    }

    @Test
    fun backupDbFileSafely_copiesValidLiveDbAndHonorsForceOverwrite() {
        val liveV1 = tempFolder.newFile("live_v1.db")
        val v1Bytes = createSqliteBytes("LIVE_V1", totalBytes = 8192)
        liveV1.writeBytes(v1Bytes)

        val vaultDb = File(tempFolder.root, "vault/mbgl-offline.db")
        assertTrue(PersistentStorageManager.backupDbFileSafely(liveV1, vaultDb))
        assertTrue(vaultDb.exists())
        assertArrayEquals(v1Bytes, vaultDb.readBytes())

        val liveV2 = tempFolder.newFile("live_v2.db")
        val v2Bytes = createSqliteBytes("LIVE_V2", totalBytes = 8192)
        liveV2.writeBytes(v2Bytes)

        assertTrue(PersistentStorageManager.backupDbFileSafely(liveV2, vaultDb, forceOverwriteEvenIfEmpty = true))
        assertArrayEquals(v2Bytes, vaultDb.readBytes())
        assertFalse(File(vaultDb.parentFile, "${vaultDb.name}.tmp").exists())
    }

    @Test
    fun restoreDbFileIfMissingOrEmpty_restoresValidCandidateAndCleansSidecarFiles() {
        val liveDir = tempFolder.newFolder("files")
        val liveDb = File(liveDir, "mbgl-offline.db")
        val wal = File(liveDir, "mbgl-offline.db-wal").apply { writeText("stale wal") }
        val shm = File(liveDir, "mbgl-offline.db-shm").apply { writeText("stale shm") }
        val journal = File(liveDir, "mbgl-offline.db-journal").apply { writeText("stale journal") }

        val badCandidate = tempFolder.newFile("bad_candidate.db").apply {
            writeBytes(ByteArray(8192) { 0x01 })
        }
        val goodBytes = createSqliteBytes("RESTORED_PACKS", totalBytes = 8192)
        val goodCandidate = tempFolder.newFile("good_candidate.db").apply {
            writeBytes(goodBytes)
        }

        val restored = PersistentStorageManager.restoreDbFileIfMissingOrEmpty(
            liveDb = liveDb,
            candidates = listOf(badCandidate, goodCandidate)
        )

        assertTrue(restored)
        assertTrue(liveDb.exists())
        assertArrayEquals(goodBytes, liveDb.readBytes())
        assertFalse(wal.exists())
        assertFalse(shm.exists())
        assertFalse(journal.exists())
        assertFalse(File(liveDir, "mbgl-offline.db.tmp").exists())
    }

    @Test
    fun restoreDbFileIfMissingOrEmpty_preservesIntactValidLiveDb() {
        val liveBytes = createSqliteBytes("LIVE_INTACT", totalBytes = 8192)
        val liveDb = tempFolder.newFile("intact_live.db").apply {
            writeBytes(liveBytes)
        }
        val backupBytes = createSqliteBytes("VAULT_BACKUP", totalBytes = 8192)
        val backupDb = tempFolder.newFile("vault_backup.db").apply {
            writeBytes(backupBytes)
        }

        val restored = PersistentStorageManager.restoreDbFileIfMissingOrEmpty(
            liveDb = liveDb,
            candidates = listOf(backupDb)
        )

        assertFalse(restored)
        assertArrayEquals(liveBytes, liveDb.readBytes())
    }

    @Test
    fun migrateDirectoryContentsIfNeeded_movesNestedFilesAcrossStorageRoots() {
        val internalRoot = tempFolder.newFolder("internal_root")
        val sdRoot = tempFolder.newFolder("sd_root")

        val legacyMaps = File(internalRoot, "maps").apply { mkdirs() }
        File(legacyMaps, ".nomedia").writeText("")
        val vaultDb = File(File(legacyMaps, "vector_vault").apply { mkdirs() }, "mbgl-offline.db").apply {
            writeBytes(createSqliteBytes("VAULT_MOVE", totalBytes = 4096))
        }
        val regionMap = File(File(legacyMaps, "mapsforge").apply { mkdirs() }, "thailand.map").apply {
            writeText("map-data")
        }

        val targetMaps = File(sdRoot, "maps")
        val movedCount = PersistentStorageManager.migrateDirectoryContentsIfNeeded(legacyMaps, targetMaps)

        assertEquals(2, movedCount)
        assertFalse(vaultDb.exists())
        assertFalse(regionMap.exists())
        assertTrue(File(targetMaps, "vector_vault/mbgl-offline.db").exists())
        assertTrue(File(targetMaps, "mapsforge/thailand.map").exists())
        assertFalse(File(targetMaps, ".nomedia").exists())
    }
}
