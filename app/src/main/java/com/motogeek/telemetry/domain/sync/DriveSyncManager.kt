package com.motogeek.telemetry.domain.sync

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.google.api.client.http.FileContent
import com.google.api.client.http.HttpResponseException
import com.google.api.services.drive.Drive
import com.google.api.services.drive.model.File
import com.motogeek.telemetry.data.local.MotoGeekDatabase
import com.motogeek.telemetry.domain.backup.GoogleAuthManager
import com.motogeek.telemetry.domain.backup.GoogleDriveClient
import com.motogeek.telemetry.service.NetworkPolicyGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream
import java.io.Reader
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class SyncAccountChangedException : Exception("Google account changed; sync stopped")
class SyncAccountMismatchException : Exception("This garage is linked to another Google account. Sign back into that account to sync.")
class SyncRideInProgressException : java.io.IOException("Sync will resume after the current ride finishes.")

enum class SyncMode { QUICK, FULL_WIFI }

class DriveSyncManager(private val context: Context) {
    private val json = Json { encodeDefaults = true }
    private val settingsJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val prefs = context.getSharedPreferences("garage_sync", Context.MODE_PRIVATE)

    /** Called only after the user confirms sharing this device's garage with the newly selected account. */
    suspend fun confirmAccountChange(email: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            checkAccount(email)
            val db = MotoGeekDatabase.getDatabase(context)
            db.withTransaction {
                db.openHelper.writableDatabase.delete("cloud_sync_state", "accountEmail = ?", arrayOf(email))
                checkAccount(email)
            }
            check(
                prefs.edit()
                    .putString("bound_account", email)
                    .remove("settings_baseline_$email")
                    .commit()
            ) { "Could not save sync account" }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun sync(email: String, mode: SyncMode = SyncMode.QUICK) = mutex.withLock {
        withContext(Dispatchers.IO) {
            checkAccount(email)
            val bound = prefs.getString("bound_account", null)
            if (bound != null && bound != email) throw SyncAccountMismatchException()
            val drive = GoogleDriveClient.create(context, email)
            val device = deviceId(context)
            val ownName = "kurvecounter_sync_v1_$device.json.gz"
            val ownSettingsName = "kurvecounter_settings_v1_$device.json.gz"
            val files = listSyncFiles(drive)

            val settingsFiles = files.filter {
                it.appProperties?.get("kurveSettingsSync") == "v1" ||
                    it.name?.startsWith("kurvecounter_settings_v1_") == true
            }
            val garageFiles = files.filter {
                it.appProperties?.get("kurveSync") == "v1" ||
                    (it !in settingsFiles && it.name?.startsWith("kurvecounter_sync_v1_") == true)
            }
            Log.i(TAG, "Listed ${files.size} Drive files (garage=${garageFiles.size}, settings=${settingsFiles.size})")

            val cacheDir = java.io.File(context.noBackupFilesDir, "drive_sync_cache").apply { mkdirs() }
            val activeIds = files.map { it.id }.toSet()
            cacheDir.listFiles()?.forEach { cached ->
                val id = cached.name.removeSuffix(".json.gz")
                if (id !in activeIds) {
                    cached.delete()
                    prefs.edit().remove("md5_$id").apply()
                }
            }

            var remote = GarageSyncDocument()
            var own: GarageSyncDocument? = null
            val ownFile = garageFiles.firstOrNull { it.name == ownName }
            for (file in garageFiles) {
                checkAccount(email)
                val cacheFile = java.io.File(cacheDir, "${file.id}.json.gz")
                val document = loadOrDownload(drive, file, cacheFile, ::decodeDocument)
                remote = GarageSyncMerge.merge(remote, document)
                if (file.id == ownFile?.id) own = document
                currentCoroutineContext().ensureActive()
            }
            checkAccount(email)
            currentCoroutineContext().ensureActive()
            // Binding stops an account switch from silently publishing the previous account's garage.
            check(prefs.edit().putString("bound_account", email).commit()) { "Could not save sync account" }
            val merged = try {
                DriveSyncScheduler.setApplyingRemoteSync(true)
                GarageSyncStore(MotoGeekDatabase.getDatabase(context), includeTrackPoints = false)
                    .mergeAndApply(email, device, remote) {
                        checkAccount(email)
                        if (com.motogeek.telemetry.service.TelemetryForegroundService.state.value.isRiding) {
                            throw SyncRideInProgressException()
                        }
                    }
            } finally {
                DriveSyncScheduler.setApplyingRemoteSync(false)
            }
            checkAccount(email)
            currentCoroutineContext().ensureActive()
            if (merged != own) {
                uploadGzipFile(
                    drive = drive,
                    cacheDir = cacheDir,
                    existingFile = ownFile,
                    fileName = ownName,
                    appPropertyKey = "kurveSync"
                ) { output ->
                    json.encodeToStream(merged, output)
                }
            }

            var remoteSettings = SettingsSyncDocument()
            var ownSettings: SettingsSyncDocument? = null
            val ownSettingsFile = settingsFiles.firstOrNull { it.name == ownSettingsName }
            for (file in settingsFiles) {
                checkAccount(email)
                val cacheFile = java.io.File(cacheDir, "${file.id}.json.gz")
                val document = loadOrDownload(drive, file, cacheFile, ::decodeSettingsDocument)
                remoteSettings = SettingsSyncMerge.merge(remoteSettings, document)
                if (file.id == ownSettingsFile?.id) ownSettings = document
                currentCoroutineContext().ensureActive()
            }
            checkAccount(email)
            currentCoroutineContext().ensureActive()

            val baselineSettings = prefs.getString("settings_baseline_$email", null)?.let { raw ->
                try {
                    settingsJson.decodeFromString<SettingsSyncDocument>(raw)
                } catch (_: Exception) {
                    SettingsSyncDocument()
                }
            } ?: SettingsSyncDocument()
            val telemetryPrefs = com.motogeek.telemetry.service.TelemetryPreferences(context)
            val localSettings = telemetryPrefs.exportSyncedSettings()
            val mergedSettings = SettingsSyncMerge.capture(
                baseline = baselineSettings,
                current = localSettings,
                remote = remoteSettings,
                device = device,
                now = System.currentTimeMillis()
            )
            val mergedValues = mergedSettings.values()
            if (mergedValues != localSettings) {
                try {
                    DriveSyncScheduler.setApplyingRemoteSync(true)
                    telemetryPrefs.applySyncedSettings(mergedValues)
                } finally {
                    DriveSyncScheduler.setApplyingRemoteSync(false)
                }
            }
            check(prefs.edit().putString("settings_baseline_$email", settingsJson.encodeToString(mergedSettings)).commit()) {
                "Could not save settings sync baseline"
            }
            checkAccount(email)
            currentCoroutineContext().ensureActive()
            if (mergedSettings != ownSettings) {
                uploadGzipFile(
                    drive = drive,
                    cacheDir = cacheDir,
                    existingFile = ownSettingsFile,
                    fileName = ownSettingsName,
                    appPropertyKey = "kurveSettingsSync"
                ) { output ->
                    settingsJson.encodeToStream(mergedSettings, output)
                }
            }

            checkAccount(email)
            prefs.edit().putLong("last_sync_$email", System.currentTimeMillis()).apply()
            if (RideTelemetryArchiveSync.resolveEffectiveSyncMode(mode, NetworkPolicyGuard.isConnectedToWifi(context)) == SyncMode.FULL_WIFI) {
                runCatching {
                    RideTelemetryArchiveSync(context).syncAllRidesOnWifi(email, drive)
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    Log.w(TAG, "Full Wi-Fi ride telemetry archive sync failed (non-fatal)", err)
                }
            }
        }
    }

    private suspend fun listSyncFiles(drive: Drive): List<File> {
        val compoundQuery = "trashed = false and (appProperties has { key='kurveSync' and value='v1' } or appProperties has { key='kurveSettingsSync' and value='v1' })"
        return try {
            queryAppDataFiles(drive, compoundQuery)
        } catch (e: HttpResponseException) {
            if (e.statusCode != 400) throw e
            Log.w(TAG, "Compound Drive query returned HTTP 400; falling back to separate queries")
            val garageFiles = queryAppDataFiles(
                drive,
                "trashed = false and appProperties has { key='kurveSync' and value='v1' }"
            )
            val settingsFiles = queryAppDataFiles(
                drive,
                "trashed = false and appProperties has { key='kurveSettingsSync' and value='v1' }"
            )
            (garageFiles + settingsFiles).distinctBy { it.id }
        }
    }

    private suspend fun queryAppDataFiles(drive: Drive, query: String): List<File> {
        val files = mutableListOf<File>()
        var page: String? = null
        do {
            val result = drive.files().list().setSpaces("appDataFolder")
                .setQ(query)
                .setFields("nextPageToken,files(id,name,md5Checksum,modifiedTime,appProperties)")
                .setPageSize(100).setPageToken(page).execute()
            files += result.files.orEmpty()
            page = result.nextPageToken
            currentCoroutineContext().ensureActive()
        } while (page != null)
        return files
    }

    private fun <T> loadOrDownload(
        drive: Drive,
        file: File,
        cacheFile: java.io.File,
        decode: (Reader) -> T
    ): T {
        val cachedMd5 = prefs.getString("md5_${file.id}", null)
        if (!shouldDownloadRemoteFile(file.md5Checksum, cachedMd5, cacheFile.exists())) {
            try {
                val decoded = decodeGzipFile(cacheFile, decode)
                Log.i(TAG, "Cache hit for fileId=${file.id} (${cacheFile.length()} bytes)")
                return decoded
            } catch (_: Exception) {
            }
        }
        prefs.edit().remove("md5_${file.id}").apply()
        drive.files().get(file.id).executeMediaAsInputStream().use { input ->
            cacheFile.outputStream().buffered().use { output ->
                input.copyTo(output)
            }
        }
        val document = decodeGzipFile(cacheFile, decode)
        saveMd5(file.id, file.md5Checksum)
        Log.i(TAG, "Downloaded fileId=${file.id} (${cacheFile.length()} bytes)")
        return document
    }

    private fun uploadGzipFile(
        drive: Drive,
        cacheDir: java.io.File,
        existingFile: File?,
        fileName: String,
        appPropertyKey: String,
        writeJson: (java.io.OutputStream) -> Unit
    ) {
        val uploadFile = java.io.File(cacheDir, "upload_${UUID.randomUUID()}.json.gz")
        try {
            GZIPOutputStream(uploadFile.outputStream().buffered()).use { gzip ->
                writeJson(gzip)
            }
            val gzipBytes = uploadFile.length()
            val content = FileContent("application/gzip", uploadFile)
            val uploaded = if (existingFile == null) {
                val metadata = File().setName(fileName).setParents(listOf("appDataFolder"))
                    .setAppProperties(mapOf(appPropertyKey to "v1"))
                drive.files().create(metadata, content).setFields("id,md5Checksum").execute()
            } else {
                drive.files().update(existingFile.id, null, content).setFields("id,md5Checksum").execute()
            }
            if (!uploaded?.id.isNullOrBlank()) {
                val cacheFile = java.io.File(cacheDir, "${uploaded.id}.json.gz")
                if (cacheFile.exists()) cacheFile.delete()
                if (!uploadFile.renameTo(cacheFile)) {
                    uploadFile.inputStream().buffered().use { input ->
                        cacheFile.outputStream().buffered().use { output ->
                            input.copyTo(output)
                        }
                    }
                }
                saveMd5(uploaded.id, uploaded.md5Checksum)
            }
            Log.i(TAG, "Uploaded $appPropertyKey ($gzipBytes gzip bytes, created=${existingFile == null})")
        } finally {
            if (uploadFile.exists()) uploadFile.delete()
        }
    }

    private fun <T> decodeGzipFile(cacheFile: java.io.File, decode: (Reader) -> T): T =
        GZIPInputStream(cacheFile.inputStream().buffered()).bufferedReader(Charsets.UTF_8).use(decode)

    private fun decodeDocument(reader: Reader): GarageSyncDocument =
        GarageSyncStreamCodec.decodeGarageDocument(reader, includeTrackPoints = false)

    private fun decodeSettingsDocument(reader: Reader): SettingsSyncDocument =
        settingsJson.decodeFromString<SettingsSyncDocument>(reader.readText())

    private fun saveMd5(fileId: String, md5Checksum: String?) {
        val editor = prefs.edit()
        if (!md5Checksum.isNullOrBlank()) {
            editor.putString("md5_$fileId", md5Checksum)
        } else {
            editor.remove("md5_$fileId")
        }
        editor.apply()
    }

    private fun checkAccount(expected: String) {
        if (GoogleAuthManager(context).getSignedInAccount()?.email != expected) throw SyncAccountChangedException()
    }

    companion object {
        private const val TAG = "DriveSyncManager"
        private val mutex = Mutex()

        internal fun shouldDownloadRemoteFile(
            remoteMd5: String?,
            cachedMd5: String?,
            cacheExists: Boolean
        ): Boolean = remoteMd5.isNullOrBlank() || remoteMd5 != cachedMd5 || !cacheExists
        // Excluded from Android backup: a restored phone must publish its own replica.
        @Synchronized private fun deviceId(context: Context): String {
            val file = java.io.File(context.noBackupFilesDir, "garage_sync_device_id")
            if (file.exists()) return file.readText().trim().also { UUID.fromString(it) }
            return UUID.randomUUID().toString().also { file.writeText(it) }
        }
    }
}
