package com.motogeek.telemetry.domain.maps

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.motogeek.telemetry.service.TelemetryPreferences
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Arrays
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Resolves persistent, non-cache storage roots for offline maps, BRouter segments,
 * cached POI tiles, and the protected MapLibre vector map vault (`mbgl-offline.db`),
 * honoring the user's SD card preference and preventing Android media scanning via `.nomedia`.
 */
object PersistentStorageManager {

    private const val PREFS_NAME = "kurve_persistent_storage_prefs"
    private const val KEY_PERMANENT_BACKUP_TREE_URI = "permanent_backup_tree_uri"
    private const val VECTOR_DB_FILENAME = "mbgl-offline.db"
    const val POI_CACHE_ARCHIVE_FILENAME = "kurve_poi_cache.zip"
    private const val MEDIASTORE_RELATIVE_PATH = "Download/KurveCounter/OfflineMaps"
    private const val MIN_VALID_SQLITE_BYTES = 4096L
    private val SQLITE_HEADER_BYTES = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    private val MAPSFORGE_HEADER_BYTES = "mapsforge binary OSM".toByteArray(Charsets.US_ASCII)
    private const val STAGED_OFFLINE_RELATIVE_DIR = "KurveCounter/OfflineMaps/staged"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getPermanentBackupTreeUri(context: Context): String? =
        prefs(context).getString(KEY_PERMANENT_BACKUP_TREE_URI, null)?.takeIf { it.isNotBlank() }

    fun setPermanentBackupTreeUri(context: Context, uri: String?) {
        val editor = prefs(context).edit()
        if (uri.isNullOrBlank()) {
            editor.remove(KEY_PERMANENT_BACKUP_TREE_URI)
        } else {
            editor.putString(KEY_PERMANENT_BACKUP_TREE_URI, uri.trim())
        }
        editor.apply()
    }

    private fun resolveRootForSetting(context: Context, useSd: Boolean): File {
        return if (useSd) {
            context.getExternalFilesDirs(null)
                .drop(1)
                .firstOrNull { it != null && (it.exists() || it.mkdirs()) }
                ?: context.filesDir
        } else {
            context.filesDir
        }
    }

    fun resolvePersistentRoot(context: Context): File =
        resolveRootForSetting(context, TelemetryPreferences(context).useSdCardForMaps)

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

    fun vectorVaultDir(context: Context): File =
        File(mapsRootDir(context), "vector_vault").apply {
            mkdirs()
            ensureNoMedia(this)
        }

    fun vectorVaultDbFile(context: Context): File =
        File(vectorVaultDir(context), VECTOR_DB_FILENAME)

    fun isValidSqliteHeader(file: File): Boolean =
        isValidSqliteHeader(file, MIN_VALID_SQLITE_BYTES)

    internal fun isValidSqliteHeader(file: File, minBytes: Long): Boolean {
        return try {
            if (!file.exists() || !file.isFile || file.length() < minBytes) return false
            val buf = ByteArray(SQLITE_HEADER_BYTES.size)
            FileInputStream(file).use { input ->
                var readTotal = 0
                while (readTotal < buf.size) {
                    val read = input.read(buf, readTotal, buf.size - readTotal)
                    if (read <= 0) break
                    readTotal += read
                }
                readTotal == buf.size && Arrays.equals(buf, SQLITE_HEADER_BYTES)
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun countRegionsInSqliteFile(file: File): Int {
        if (!isValidSqliteHeader(file)) return -1
        var db: SQLiteDatabase? = null
        return try {
            db = SQLiteDatabase.openDatabase(
                file.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
            )
            db.rawQuery("SELECT COUNT(*) FROM regions", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 0
            }
        } catch (_: Throwable) {
            -1
        } finally {
            try {
                db?.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun canonicalOrAbsolute(file: File): String = try {
        file.canonicalPath
    } catch (_: Exception) {
        file.absolutePath
    }

    private fun deleteSqliteSidecarFiles(dbFile: File) {
        for (suffix in listOf("-wal", "-shm", "-journal")) {
            try {
                val sidecar = File("${dbFile.absolutePath}$suffix")
                if (sidecar.exists()) {
                    sidecar.delete()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun atomicCopyFile(source: File, target: File, minBytes: Long): Boolean {
        val parent = target.parentFile ?: return false
        if (!parent.exists()) {
            parent.mkdirs()
        }
        val tmp = File(parent, "${target.name}.tmp")
        return try {
            if (tmp.exists()) tmp.delete()
            source.inputStream().use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            if (!isValidSqliteHeader(tmp, minBytes)) {
                tmp.delete()
                return false
            }
            deleteSqliteSidecarFiles(target)
            if (tmp.renameTo(target)) {
                true
            } else {
                if (target.exists()) target.delete()
                tmp.renameTo(target)
            }
        } catch (_: Throwable) {
            try {
                tmp.delete()
            } catch (_: Throwable) {
            }
            false
        } finally {
            try {
                if (tmp.exists()) tmp.delete()
            } catch (_: Throwable) {
            }
        }
    }

    fun restoreDbFileIfMissingOrEmpty(
        liveDb: File,
        candidates: List<File>,
        minBytes: Long = MIN_VALID_SQLITE_BYTES
    ): Boolean {
        val liveValid = isValidSqliteHeader(liveDb, minBytes)
        val liveRegions = if (liveValid) countRegionsInSqliteFile(liveDb) else -1
        val needsRestore = !liveValid || liveRegions == 0
        if (!needsRestore) return false

        val livePath = canonicalOrAbsolute(liveDb)
        val chosen = candidates.firstOrNull { candidate ->
            canonicalOrAbsolute(candidate) != livePath &&
                isValidSqliteHeader(candidate, minBytes) &&
                countRegionsInSqliteFile(candidate) != 0
        } ?: return false

        return atomicCopyFile(chosen, liveDb, minBytes)
    }

    fun backupDbFileSafely(
        liveDb: File,
        vaultDb: File,
        forceOverwriteEvenIfEmpty: Boolean = false
    ): Boolean {
        if (canonicalOrAbsolute(liveDb) == canonicalOrAbsolute(vaultDb)) return false
        if (!isValidSqliteHeader(liveDb, MIN_VALID_SQLITE_BYTES)) {
            return false
        }
        val liveRegions = countRegionsInSqliteFile(liveDb)
        if (liveRegions == 0 && !forceOverwriteEvenIfEmpty) {
            return false
        }
        return atomicCopyFile(liveDb, vaultDb, MIN_VALID_SQLITE_BYTES)
    }

    fun backupVectorDatabaseToVault(
        context: Context,
        forceOverwriteEvenIfEmpty: Boolean = false
    ): Boolean {
        val appCtx = context.applicationContext
        val liveDb = File(appCtx.filesDir, VECTOR_DB_FILENAME)
        val vaultDb = vectorVaultDbFile(appCtx)
        val backedUpToVault = backupDbFileSafely(liveDb, vaultDb, forceOverwriteEvenIfEmpty)
        if (!isValidSqliteHeader(vaultDb)) return backedUpToVault
        val vaultRegions = countRegionsInSqliteFile(vaultDb)
        if (vaultRegions == 0 && !forceOverwriteEvenIfEmpty) return backedUpToVault

        if (Build.VERSION.SDK_INT >= 29) {
            mirrorVaultToMediaStore(appCtx, vaultDb)
        }
        getPermanentBackupTreeUri(appCtx)?.let { rawUri ->
            runCatching { exportVaultToTreeUri(appCtx, Uri.parse(rawUri)) }
        }
        runCatching { backupPoiCacheToVault(appCtx) }
        return backedUpToVault || isValidSqliteHeader(vaultDb)
    }

    fun poiCacheVaultZipFile(context: Context): File =
        File(vectorVaultDir(context), POI_CACHE_ARCHIVE_FILENAME)

    /**
     * Archives cached/downloaded POI `.json` tiles into `kurve_poi_cache.zip`,
     * mirrors to MediaStore `Download/KurveCounter/OfflineMaps` and any linked SAF Permanent Folder.
     */
    fun backupPoiCacheToVault(context: Context): Int {
        val appCtx = context.applicationContext
        val cacheDir = poiCacheDir(appCtx)
        val tileFiles = cacheDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json", ignoreCase = true) && it.length() > 0L }
            .orEmpty()
        if (tileFiles.isEmpty()) return 0

        val vaultZip = poiCacheVaultZipFile(appCtx)
        val tmpZip = File(vaultZip.parentFile, "${vaultZip.name}.tmp")
        var packed = 0
        try {
            vaultZip.parentFile?.mkdirs()
            if (tmpZip.exists()) tmpZip.delete()
            ZipOutputStream(FileOutputStream(tmpZip)).use { zos ->
                for (f in tileFiles) {
                    zos.putNextEntry(ZipEntry(f.name))
                    FileInputStream(f).use { input -> input.copyTo(zos) }
                    zos.closeEntry()
                    packed++
                }
            }
            if (packed == 0 || tmpZip.length() <= 22L) {
                tmpZip.delete()
                return 0
            }
            if (vaultZip.exists()) vaultZip.delete()
            if (!tmpZip.renameTo(vaultZip)) {
                tmpZip.copyTo(vaultZip, overwrite = true)
                tmpZip.delete()
            }
        } catch (_: Throwable) {
            runCatching { tmpZip.delete() }
            return 0
        }

        if (Build.VERSION.SDK_INT >= 29) {
            mirrorFileToMediaStore(appCtx, vaultZip, POI_CACHE_ARCHIVE_FILENAME, "application/zip")
        }
        getPermanentBackupTreeUri(appCtx)?.let { rawUri ->
            runCatching { exportFileToTreeUri(appCtx, Uri.parse(rawUri), vaultZip, POI_CACHE_ARCHIVE_FILENAME, "application/zip") }
        }
        return packed
    }

    /**
     * Restores cached POI `.json` tiles from linked SAF Permanent Folder, internal vault, or MediaStore.
     */
    fun restorePoiCacheFromVaultOrUri(context: Context, explicitTreeUri: Uri? = null): Int {
        val appCtx = context.applicationContext
        val cacheDir = poiCacheDir(appCtx)
        cacheDir.mkdirs()

        val treeCandidates = listOfNotNull(
            explicitTreeUri,
            getPermanentBackupTreeUri(appCtx)?.let { runCatching { Uri.parse(it) }.getOrNull() }
        ).distinct()

        for (tree in treeCandidates) {
            val docUri = findChildDocumentInTree(appCtx, tree, POI_CACHE_ARCHIVE_FILENAME) ?: continue
            val restored = runCatching {
                appCtx.contentResolver.openInputStream(docUri)?.use { extractPoiZipStream(it, cacheDir) } ?: 0
            }.getOrDefault(0)
            if (restored > 0) {
                runCatching { backupPoiCacheToVault(appCtx) }
                return restored
            }
        }

        val vaultZip = poiCacheVaultZipFile(appCtx)
        if (vaultZip.exists() && vaultZip.isFile && vaultZip.length() > 22L) {
            val restored = runCatching {
                FileInputStream(vaultZip).use { extractPoiZipStream(it, cacheDir) }
            }.getOrDefault(0)
            if (restored > 0) return restored
        }

        if (Build.VERSION.SDK_INT >= 29) {
            val msUri = findMediaStoreFileUri(appCtx, POI_CACHE_ARCHIVE_FILENAME)
            if (msUri != null) {
                val restored = runCatching {
                    appCtx.contentResolver.openInputStream(msUri)?.use { extractPoiZipStream(it, cacheDir) } ?: 0
                }.getOrDefault(0)
                if (restored > 0) {
                    runCatching { backupPoiCacheToVault(appCtx) }
                    return restored
                }
            }
        }
        return 0
    }

    private fun extractPoiZipStream(input: java.io.InputStream, destDir: File): Int {
        var restored = 0
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val safeName = File(entry.name).name
                    if (safeName.isNotBlank() && safeName.endsWith(".json", ignoreCase = true) && !safeName.contains("..")) {
                        val outFile = File(destDir, safeName)
                        val tmpFile = File(destDir, "$safeName.tmp")
                        FileOutputStream(tmpFile).use { out -> zis.copyTo(out) }
                        if (tmpFile.length() > 0L) {
                            if (outFile.exists()) outFile.delete()
                            if (!tmpFile.renameTo(outFile)) {
                                tmpFile.copyTo(outFile, overwrite = true)
                                tmpFile.delete()
                            }
                            restored++
                        } else {
                            tmpFile.delete()
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return restored
    }

    private fun findMediaStoreFileUri(context: Context, displayName: String): Uri? {
        if (Build.VERSION.SDK_INT < 29) return null
        val resolver = context.contentResolver
        val projection = arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.RELATIVE_PATH)
        val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
        val args = arrayOf(displayName, "$MEDIASTORE_RELATIVE_PATH%")
        return try {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                "${MediaStore.Downloads.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Downloads._ID)
                if (idIdx >= 0 && cursor.moveToFirst()) {
                    Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cursor.getLong(idIdx).toString())
                } else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun mirrorFileToMediaStore(context: Context, file: File, displayName: String, mimeType: String): Boolean {
        if (Build.VERSION.SDK_INT < 29 || !file.exists() || !file.isFile || file.length() == 0L) return false
        val resolver = context.contentResolver
        val existingUri = findMediaStoreFileUri(context, displayName)
        if (existingUri != null) {
            try {
                val stream = resolver.openOutputStream(existingUri, "wt")
                    ?: resolver.openOutputStream(existingUri, "w")
                if (stream != null) {
                    stream.use { out -> file.inputStream().use { input -> input.copyTo(out) } }
                    return true
                }
            } catch (_: Throwable) {
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, MEDIASTORE_RELATIVE_PATH)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val insertedUri = try {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } catch (_: Throwable) {
            null
        } ?: return false
        return try {
            val out = resolver.openOutputStream(insertedUri, "w") ?: return false
            out.use { stream -> file.inputStream().use { input -> input.copyTo(stream) } }
            resolver.update(insertedUri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            true
        } catch (_: Throwable) {
            runCatching { resolver.delete(insertedUri, null, null) }
            false
        }
    }

    private fun findChildDocumentInTree(context: Context, treeUri: Uri, fileName: String): Uri? {
        val resolver = context.contentResolver
        val treeDocId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: Throwable) {
            return null
        }
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        try {
            resolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    if (name == fileName && idIdx >= 0) {
                        return DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(idIdx))
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return null
    }

    private fun exportFileToTreeUri(context: Context, treeUri: Uri, file: File, fileName: String, mimeType: String): Boolean {
        if (!file.exists() || !file.isFile || file.length() == 0L) return false
        val resolver = context.contentResolver
        val treeDocId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: Throwable) {
            return false
        }
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val targetDocUri = findChildDocumentInTree(context, treeUri, fileName) ?: try {
            DocumentsContract.createDocument(resolver, parentDocUri, mimeType, fileName)
        } catch (_: Throwable) {
            null
        } ?: return false
        return try {
            val out = resolver.openOutputStream(targetDocUri, "wt")
                ?: resolver.openOutputStream(targetDocUri, "w")
                ?: return false
            out.use { stream -> file.inputStream().use { input -> input.copyTo(stream) } }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun findMediaStoreBackupUri(context: Context): Uri? {
        if (Build.VERSION.SDK_INT < 29) return null
        val resolver = context.contentResolver
        val projection = arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.RELATIVE_PATH)
        val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
        val args = arrayOf(VECTOR_DB_FILENAME, "$MEDIASTORE_RELATIVE_PATH%")
        return try {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                "${MediaStore.Downloads.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Downloads._ID)
                if (idIdx >= 0 && cursor.moveToFirst()) {
                    val id = cursor.getLong(idIdx)
                    Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id.toString())
                } else {
                    null
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun mirrorVaultToMediaStore(context: Context, vaultDb: File): Boolean {
        if (Build.VERSION.SDK_INT < 29 || !isValidSqliteHeader(vaultDb)) return false
        val resolver = context.contentResolver
        val existingUri = findMediaStoreBackupUri(context)
        if (existingUri != null) {
            try {
                val stream = resolver.openOutputStream(existingUri, "wt")
                    ?: resolver.openOutputStream(existingUri, "w")
                if (stream != null) {
                    stream.use { out ->
                        vaultDb.inputStream().use { input -> input.copyTo(out) }
                    }
                    return true
                }
            } catch (_: Throwable) {
            }
        }

        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, VECTOR_DB_FILENAME)
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, MEDIASTORE_RELATIVE_PATH)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val insertedUri = try {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } catch (_: Throwable) {
            null
        } ?: return false

        return try {
            val out = resolver.openOutputStream(insertedUri, "w") ?: return false
            out.use { stream ->
                vaultDb.inputStream().use { input -> input.copyTo(stream) }
            }
            val clearPending = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(insertedUri, clearPending, null, null)
            true
        } catch (_: Throwable) {
            try {
                resolver.delete(insertedUri, null, null)
            } catch (_: Throwable) {
            }
            false
        }
    }

    private fun stageDbFromMediaStore(context: Context): File? {
        if (Build.VERSION.SDK_INT < 29) return null
        val uri = findMediaStoreBackupUri(context) ?: return null
        val staged = File(vectorVaultDir(context), "staged_mediastore_$VECTOR_DB_FILENAME")
        val tmp = File(vectorVaultDir(context), "staged_mediastore_$VECTOR_DB_FILENAME.tmp")
        return try {
            if (tmp.exists()) tmp.delete()
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { output -> input.copyTo(output) }
            } ?: return null
            if (!isValidSqliteHeader(tmp) || countRegionsInSqliteFile(tmp) == 0) {
                tmp.delete()
                return null
            }
            if (staged.exists()) staged.delete()
            if (tmp.renameTo(staged)) staged else null
        } catch (_: Throwable) {
            try {
                tmp.delete()
            } catch (_: Throwable) {
            }
            null
        }
    }

    fun exportVaultToTreeUri(context: Context, treeUri: Uri): Int {
        var exportedCount = 0
        val vaultDb = vectorVaultDbFile(context)
        if (isValidSqliteHeader(vaultDb) &&
            exportFileToTreeUri(context, treeUri, vaultDb, VECTOR_DB_FILENAME, "application/octet-stream")
        ) {
            exportedCount++
        }
        val poiZip = poiCacheVaultZipFile(context)
        if (poiZip.exists() && poiZip.isFile && poiZip.length() > 22L &&
            exportFileToTreeUri(context, treeUri, poiZip, POI_CACHE_ARCHIVE_FILENAME, "application/zip")
        ) {
            exportedCount++
        }
        return exportedCount
    }

    fun stageDbFromTreeUri(context: Context, treeUri: Uri): File? {
        val resolver = context.contentResolver
        val treeDocId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: Throwable) {
            return null
        }
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        var sourceDocUri: Uri? = null
        try {
            resolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    if (name == VECTOR_DB_FILENAME && idIdx >= 0) {
                        val docId = cursor.getString(idIdx)
                        sourceDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        break
                    }
                }
            }
        } catch (_: Throwable) {
        }
        val targetUri = sourceDocUri ?: return null
        val vaultDir = vectorVaultDir(context)
        val staged = File(vaultDir, "staged_saf_$VECTOR_DB_FILENAME")
        val tmp = File(vaultDir, "staged_saf_$VECTOR_DB_FILENAME.tmp")
        return try {
            if (tmp.exists()) tmp.delete()
            resolver.openInputStream(targetUri)?.use { input ->
                FileOutputStream(tmp).use { output -> input.copyTo(output) }
            } ?: return null
            if (!isValidSqliteHeader(tmp) || countRegionsInSqliteFile(tmp) == 0) {
                tmp.delete()
                return null
            }
            if (staged.exists()) staged.delete()
            if (tmp.renameTo(staged)) staged else null
        } catch (_: Throwable) {
            try {
                tmp.delete()
            } catch (_: Throwable) {
            }
            null
        }
    }

    internal fun resolveBestRestoreCandidateFile(context: Context, explicitTreeUri: Uri? = null): Pair<File, Boolean>? {
        val appCtx = context.applicationContext
        if (explicitTreeUri != null) {
            stageDbFromTreeUri(appCtx, explicitTreeUri)?.let { return it to true }
        }
        val vaultDb = vectorVaultDbFile(appCtx)
        if (isValidSqliteHeader(vaultDb) && countRegionsInSqliteFile(vaultDb) != 0) {
            return vaultDb to false
        }
        val altRoots = listOf(appCtx.filesDir) + appCtx.getExternalFilesDirs(null).filterNotNull()
        for (root in altRoots) {
            val candidate = File(File(File(root, "maps"), "vector_vault"), VECTOR_DB_FILENAME)
            if (isValidSqliteHeader(candidate) && countRegionsInSqliteFile(candidate) != 0) {
                return candidate to false
            }
        }
        getPermanentBackupTreeUri(appCtx)?.let { raw ->
            runCatching { Uri.parse(raw) }.getOrNull()?.let { uri ->
                if (uri != explicitTreeUri) {
                    stageDbFromTreeUri(appCtx, uri)?.let { return it to true }
                }
            }
        }
        stageDbFromMediaStore(appCtx)?.let { return it to true }
        return null
    }

    fun restoreVectorDatabaseBeforeMapLibreInit(context: Context): Boolean {
        val appCtx = context.applicationContext
        val liveDb = File(appCtx.filesDir, VECTOR_DB_FILENAME)
        if (isValidSqliteHeader(liveDb) && countRegionsInSqliteFile(liveDb) != 0) {
            return false
        }

        val stagedFiles = mutableListOf<File>()
        return try {
            val candidates = mutableListOf<File>()
            candidates.add(vectorVaultDbFile(appCtx))
            candidates.add(File(File(File(appCtx.filesDir, "maps"), "vector_vault"), VECTOR_DB_FILENAME))
            for (extRoot in appCtx.getExternalFilesDirs(null).filterNotNull()) {
                candidates.add(File(File(File(extRoot, "maps"), "vector_vault"), VECTOR_DB_FILENAME))
            }
            getPermanentBackupTreeUri(appCtx)?.let { raw ->
                runCatching { Uri.parse(raw) }.getOrNull()?.let { uri ->
                    stageDbFromTreeUri(appCtx, uri)?.let {
                        stagedFiles.add(it)
                        candidates.add(it)
                    }
                }
            }
            stageDbFromMediaStore(appCtx)?.let {
                stagedFiles.add(it)
                candidates.add(it)
            }

            val distinct = candidates.distinctBy { canonicalOrAbsolute(it) }
            val restored = restoreDbFileIfMissingOrEmpty(liveDb, distinct)
            if (restored) {
                backupDbFileSafely(liveDb, vectorVaultDbFile(appCtx))
            }
            restored
        } finally {
            for (staged in stagedFiles) {
                try {
                    if (staged.exists()) staged.delete()
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun migrateAllPersistentData(context: Context, fromSdCard: Boolean, toSdCard: Boolean): Int {
        if (fromSdCard == toSdCard) return 0
        val appCtx = context.applicationContext
        val fromRoot = resolveRootForSetting(appCtx, fromSdCard)
        val toRoot = resolveRootForSetting(appCtx, toSdCard)
        var migrated = 0
        for (dirName in listOf("maps", "brouter", "poi_cache_tiles")) {
            val src = File(fromRoot, dirName)
            val dst = File(toRoot, dirName)
            migrated += migrateDirectoryContentsIfNeeded(src, dst)
            if (dst.exists()) {
                ensureNoMedia(dst)
            }
        }
        return migrated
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

    internal fun hasValidMapsforgeHeader(file: File): Boolean {
        return try {
            if (!file.exists() || !file.isFile || file.length() < MAPSFORGE_HEADER_BYTES.size) return false
            val buf = ByteArray(MAPSFORGE_HEADER_BYTES.size)
            FileInputStream(file).use { input ->
                var readTotal = 0
                while (readTotal < buf.size) {
                    val read = input.read(buf, readTotal, buf.size - readTotal)
                    if (read <= 0) break
                    readTotal += read
                }
                readTotal == buf.size && Arrays.equals(buf, MAPSFORGE_HEADER_BYTES)
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Atomically imports staged offline `.map` (header-validated), `.rd5`, and `lookups.dat`
     * files into the app's persistent map/routing directories and removes each imported source file.
     */
    fun importStagedOfflineFilesFromDir(
        stagedDir: File,
        mapsforgeDir: File,
        brouterSegmentsDir: File,
        brouterProfilesDir: File
    ): Int {
        if (!stagedDir.exists() || !stagedDir.isDirectory) return 0
        val files = stagedDir.listFiles()?.filter { it.isFile && it.length() > 0L }.orEmpty()
        var importedCount = 0
        for (src in files) {
            val lower = src.name.lowercase()
            val targetDir = when {
                lower.endsWith(".map") -> {
                    if (!hasValidMapsforgeHeader(src)) continue
                    mapsforgeDir
                }
                lower.endsWith(".rd5") -> brouterSegmentsDir
                lower == "lookups.dat" -> brouterProfilesDir
                else -> continue
            }
            targetDir.mkdirs()
            val dest = File(targetDir, if (lower == "lookups.dat") "lookups.dat" else src.name)
            val tmp = File(targetDir, "${dest.name}.part")
            val copied = runCatching {
                src.inputStream().use { input ->
                    FileOutputStream(tmp).use { output ->
                        input.copyTo(output)
                        output.fd.sync()
                    }
                }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                src.delete()
                true
            }.getOrElse {
                runCatching { tmp.delete() }
                false
            }
            if (copied) importedCount++
        }
        return importedCount
    }

    fun importStagedOfflineFilesFromPublicDownloads(context: Context): Int = runCatching {
        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val stagedDir = File(downloads, STAGED_OFFLINE_RELATIVE_DIR)
        val mapsforgeDir = File(mapsRootDir(context), "mapsforge")
        val brouterDir = brouterRootDir(context)
        val brouterSegmentsDir = File(brouterDir, "segments4")
        val brouterProfilesDir = File(brouterDir, "profiles2")
        importStagedOfflineFilesFromDir(stagedDir, mapsforgeDir, brouterSegmentsDir, brouterProfilesDir)
    }.getOrDefault(0)
}
