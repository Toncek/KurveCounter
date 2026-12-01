package com.motogeek.telemetry.domain.maps

import android.content.Context
import com.motogeek.telemetry.service.TelemetryPreferences
import java.io.File
import java.io.FileOutputStream

/**
 * Resolves persistent, non-cache storage roots for offline maps, BRouter segments,
 * and cached POI tiles, honoring the user's SD card preference and preventing
 * Android media scanning via `.nomedia`.
 */
object PersistentStorageManager {

    fun resolvePersistentRoot(context: Context): File {
        val useSd = TelemetryPreferences(context).useSdCardForMaps
        return if (useSd) {
            context.getExternalFilesDirs(null)
                .drop(1)
                .firstOrNull { it != null && (it.exists() || it.mkdirs()) }
                ?: context.filesDir
        } else {
            context.filesDir
        }
    }

    fun mapsRootDir(context: Context): File =
        File(resolvePersistentRoot(context), "maps").apply {
            mkdirs()
            ensureNoMedia(this)
        }

    fun brouterRootDir(context: Context): File =
        File(resolvePersistentRoot(context), "brouter").apply {
            mkdirs()
            ensureNoMedia(this)
        }

    fun poiCacheDir(context: Context): File =
        File(resolvePersistentRoot(context), "poi_cache_tiles").apply {
            mkdirs()
            ensureNoMedia(this)
        }

    internal fun ensureNoMedia(dir: File) {
        try {
            if (!dir.exists()) {
                dir.mkdirs()
            }
            val noMedia = File(dir, ".nomedia")
            if (!noMedia.exists()) {
                noMedia.createNewFile()
            }
        } catch (_: Exception) {
        }
    }

    internal fun migrateDirectoryContentsIfNeeded(legacyDir: File, targetDir: File): Int {
        val legacyPath = try {
            legacyDir.canonicalPath
        } catch (_: Exception) {
            legacyDir.absolutePath
        }
        val targetPath = try {
            targetDir.canonicalPath
        } catch (_: Exception) {
            targetDir.absolutePath
        }
        if (legacyPath == targetPath) return 0
        if (!legacyDir.exists() || !legacyDir.isDirectory) return 0

        val children = legacyDir.listFiles() ?: return 0
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }
        if (!targetDir.isDirectory) return 0

        var migratedCount = 0
        for (entry in children) {
            if (entry.name == ".nomedia") continue
            val dest = File(targetDir, entry.name)
            if (entry.isDirectory) {
                if (dest.exists() && !dest.isDirectory) continue
                migratedCount += migrateDirectoryContentsIfNeeded(entry, dest)
                try {
                    if (entry.listFiles()?.isEmpty() == true) {
                        entry.delete()
                    }
                } catch (_: Exception) {
                }
            } else if (entry.isFile) {
                if (dest.exists()) continue
                if (moveFileWithFallback(entry, dest)) {
                    migratedCount++
                }
            }
        }
        return migratedCount
    }

    private fun moveFileWithFallback(source: File, dest: File): Boolean {
        try {
            if (source.renameTo(dest)) {
                return true
            }
        } catch (_: Exception) {
        }

        return try {
            dest.parentFile?.mkdirs()
            source.inputStream().use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output)
                }
            }
            source.delete()
            true
        } catch (_: Exception) {
            try {
                dest.delete()
            } catch (_: Exception) {
            }
            false
        }
    }
}
