package com.motogeek.telemetry.domain.sync

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.room.withTransaction
import com.google.api.client.http.FileContent
import com.google.api.client.http.HttpResponseException
import com.google.api.services.drive.Drive
import com.google.api.services.drive.model.File as DriveFile
import com.motogeek.telemetry.data.local.MotoGeekDao
import com.motogeek.telemetry.data.local.MotoGeekDatabase
import com.motogeek.telemetry.data.local.RideSessionEntity
import com.motogeek.telemetry.data.local.TelemetryTrackPointEntity
import com.motogeek.telemetry.domain.backup.GoogleAuthManager
import com.motogeek.telemetry.domain.backup.GoogleDriveClient
import com.motogeek.telemetry.domain.dsp.RideQualityFilter
import com.motogeek.telemetry.domain.telemetry.GpxTelemetryCodec
import com.motogeek.telemetry.domain.telemetry.RaceChronoTelemetryCsvCodec
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.service.TelemetryForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

@Serializable
private data class RideTrackArchivePayload(
    val schemaVersion: Int = 1,
    val motorcycleId: String,
    val startTimeEpochMs: Long,
    val trackPoints: List<TelemetryTrackPointEntity>
)

class RideTelemetryArchiveSync(private val context: Context) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    suspend fun syncAllRidesOnWifi(email: String, appDataDrive: Drive) {
        withContext(Dispatchers.IO) {
            if (!shouldContinueWifiSync()) return@withContext

            val db = MotoGeekDatabase.getDatabase(context)
            val dao = db.motoGeekDao()
            val finishedRides = dao.getAllRideSessions().first().filter { ride ->
                ride.endTimeEpochMs > 0L &&
                    ride.endTimeEpochMs >= ride.startTimeEpochMs &&
                    !RideQualityFilter.shouldDiscardCompletedRide(
                        avgSpeedKmh = ride.avgSpeedKmh,
                        distanceKm = ride.distanceKm,
                        durationMs = ride.endTimeEpochMs - ride.startTimeEpochMs
                    )
            }
            if (finishedRides.isEmpty()) return@withContext

            // A. Cross-device appDataFolder gzipped track-points sync
            syncAppDataTrackPoints(email, appDataDrive, db, dao, finishedRides)

            if (!shouldContinueWifiSync()) return@withContext

            // B. Visible PC-downloadable Google Drive folder (KurveCounter/Rides/)
            if (GoogleAuthManager(context).hasDriveFileAccess()) {
                syncVisibleRideExports(email, dao, finishedRides)
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun syncAppDataTrackPoints(
        email: String,
        appDataDrive: Drive,
        db: MotoGeekDatabase,
        dao: MotoGeekDao,
        finishedRides: List<RideSessionEntity>
    ) {
        val remoteByName = listAppDataTrackFiles(appDataDrive)
        val tempDir = File(context.noBackupFilesDir, "drive_sync_cache").apply { mkdirs() }

        for (ride in finishedRides) {
            currentCoroutineContext().ensureActive()
            if (!shouldContinueWifiSync()) return

            val fileName = buildTrackArchiveFileName(ride.motorcycleId, ride.startTimeEpochMs)
            val localPoints = dao.getTelemetryTrackPointsListForRide(ride.rideId)

            if (localPoints.isNotEmpty()) {
                val appDataKey = "appdata_${email}_${ride.motorcycleId}_${ride.startTimeEpochMs}_${localPoints.size}"
                if (prefs.getBoolean(appDataKey, false)) continue

                val payload = RideTrackArchivePayload(
                    motorcycleId = ride.motorcycleId,
                    startTimeEpochMs = ride.startTimeEpochMs,
                    trackPoints = localPoints
                )
                val existingRemote = remoteByName[fileName]
                uploadGzipTrackArchive(appDataDrive, tempDir, existingRemote, fileName, payload)
                prefs.edit().putBoolean(appDataKey, true).apply()
            } else {
                val remoteFile = remoteByName[fileName] ?: continue
                val remoteId = remoteFile.id?.takeIf { it.isNotBlank() } ?: continue
                val payload = downloadGzipTrackArchive(appDataDrive, remoteId)
                if (payload.trackPoints.isEmpty()) continue

                val remapped = payload.trackPoints.map { pt ->
                    pt.copy(pointId = 0L, rideId = ride.rideId)
                }
                db.withTransaction {
                    if (dao.getTelemetryTrackPointsListForRide(ride.rideId).isEmpty()) {
                        dao.insertTelemetryTrackPoints(remapped)
                    }
                }
                val appDataKey = "appdata_${email}_${ride.motorcycleId}_${ride.startTimeEpochMs}_${remapped.size}"
                prefs.edit().putBoolean(appDataKey, true).apply()
                Log.i(TAG, "Restored ${remapped.size} track points for rideId=${ride.rideId} from $fileName")
            }
        }
    }

    private suspend fun syncVisibleRideExports(
        email: String,
        dao: MotoGeekDao,
        finishedRides: List<RideSessionEntity>
    ) {
        val visibleDrive = GoogleDriveClient.createVisibleFileClient(context, email)
        val emailKey = email.lowercase(Locale.ROOT)
        val kurveFolderId = findOrCreateFolder(
            drive = visibleDrive,
            cacheKey = "folder_kurvecounter_$emailKey",
            folderName = ROOT_FOLDER_NAME,
            parentId = "root"
        )
        val ridesFolderId = findOrCreateFolder(
            drive = visibleDrive,
            cacheKey = "folder_rides_$emailKey",
            folderName = RIDES_FOLDER_NAME,
            parentId = kurveFolderId
        )

        val remoteFilesByName = listFolderFiles(visibleDrive, ridesFolderId).toMutableMap()
        val telemetryDir = File(context.filesDir, "telemetry").apply { mkdirs() }
        val gpxDir = File(context.filesDir, "gpx").apply { mkdirs() }
        val bikeNamesById = mutableMapOf<String, String?>()

        for (ride in finishedRides) {
            currentCoroutineContext().ensureActive()
            if (!shouldContinueWifiSync()) return

            val trackPoints = dao.getTelemetryTrackPointsListForRide(ride.rideId)
            if (trackPoints.isEmpty()) continue

            val visibleKey = "visible_${email}_${ride.rideId}_${trackPoints.size}"
            if (prefs.getBoolean(visibleKey, false)) continue

            val bikeName = bikeNamesById.getOrPut(ride.motorcycleId) {
                dao.getMotorcycleById(ride.motorcycleId)?.displayName
            }

            val csvFileName = RaceChronoTelemetryCsvCodec.buildExportFileName(ride, bikeName, "csv")
            val csvFile = File(telemetryDir, csvFileName)
            if (!csvFile.exists() || csvFile.length() <= 0L) {
                val csvContent = RaceChronoTelemetryCsvCodec.encodeRideToCsv(ride, trackPoints, bikeName)
                RaceChronoTelemetryCsvCodec.writeRideCsvAtomically(telemetryDir, csvFileName, csvContent)
            }

            val gpxFileName = RaceChronoTelemetryCsvCodec.buildExportFileName(ride, bikeName, "gpx")
            val gpxFile = File(gpxDir, gpxFileName)
            if (!gpxFile.exists() || gpxFile.length() <= 0L) {
                val corners = dao.getCornerEventsListForRide(ride.rideId)
                val gpxXml = GpxTelemetryCodec.encodeRideToGpx(
                    ride = ride,
                    trackPoints = trackPoints,
                    cornerEvents = corners,
                    bikeName = bikeName
                )
                RaceChronoTelemetryCsvCodec.writeRideCsvAtomically(gpxDir, gpxFileName, gpxXml)
            }

            val uploadedCsv = uploadVisibleFile(
                drive = visibleDrive,
                folderId = ridesFolderId,
                localFile = csvFile,
                mimeType = MIME_CSV,
                existingRemote = remoteFilesByName[csvFileName]
            )
            remoteFilesByName[csvFileName] = uploadedCsv

            val uploadedGpx = uploadVisibleFile(
                drive = visibleDrive,
                folderId = ridesFolderId,
                localFile = gpxFile,
                mimeType = MIME_GPX,
                existingRemote = remoteFilesByName[gpxFileName]
            )
            remoteFilesByName[gpxFileName] = uploadedGpx

            prefs.edit().putBoolean(visibleKey, true).apply()
            Log.i(TAG, "Synced visible ride exports for rideId=${ride.rideId}: $csvFileName, $gpxFileName")
        }
    }

    private fun shouldContinueWifiSync(): Boolean =
        NetworkPolicyGuard.isConnectedToWifi(context) &&
            !TelemetryForegroundService.state.value.isRiding

    private suspend fun listAppDataTrackFiles(drive: Drive): Map<String, DriveFile> {
        val result = mutableMapOf<String, DriveFile>()
        var pageToken: String? = null
        val query = "trashed = false and appProperties has { key='$TRACKS_APP_PROP_KEY' and value='v1' }"
        do {
            currentCoroutineContext().ensureActive()
            val response = drive.files().list()
                .setSpaces("appDataFolder")
                .setQ(query)
                .setFields("nextPageToken,files(id,name,md5Checksum)")
                .setPageSize(100)
                .setPageToken(pageToken)
                .execute()
            response.files.orEmpty().forEach { file ->
                val name = file.name
                if (!name.isNullOrBlank()) {
                    result[name] = file
                }
            }
            pageToken = response.nextPageToken
        } while (pageToken != null)
        return result
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun uploadGzipTrackArchive(
        drive: Drive,
        tempDir: File,
        existingFile: DriveFile?,
        fileName: String,
        payload: RideTrackArchivePayload
    ) {
        val uploadFile = File(tempDir, "track_upload_${UUID.randomUUID()}.json.gz")
        try {
            GZIPOutputStream(uploadFile.outputStream().buffered()).use { gzip ->
                json.encodeToStream(payload, gzip)
            }
            val content = FileContent("application/gzip", uploadFile)
            if (existingFile?.id.isNullOrBlank()) {
                val metadata = DriveFile()
                    .setName(fileName)
                    .setParents(listOf("appDataFolder"))
                    .setAppProperties(mapOf(TRACKS_APP_PROP_KEY to "v1"))
                drive.files().create(metadata, content).setFields("id,md5Checksum").execute()
            } else {
                drive.files().update(existingFile!!.id, null, content).setFields("id,md5Checksum").execute()
            }
            Log.i(TAG, "Uploaded $fileName (${uploadFile.length()} gzip bytes, points=${payload.trackPoints.size})")
        } finally {
            if (uploadFile.exists()) {
                runCatching { uploadFile.delete() }
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun downloadGzipTrackArchive(drive: Drive, fileId: String): RideTrackArchivePayload {
        drive.files().get(fileId).executeMediaAsInputStream().use { rawStream ->
            GZIPInputStream(rawStream.buffered()).use { gzip ->
                return json.decodeFromStream<RideTrackArchivePayload>(gzip)
            }
        }
    }

    private fun findOrCreateFolder(
        drive: Drive,
        cacheKey: String,
        folderName: String,
        parentId: String
    ): String {
        val cachedId = prefs.getString(cacheKey, null)?.takeIf { it.isNotBlank() }
        if (cachedId != null) {
            val verified = try {
                drive.files().get(cachedId)
                    .setFields("id,name,mimeType,trashed,parents")
                    .execute()
            } catch (e: HttpResponseException) {
                if (e.statusCode == 404) null else throw e
            }
            if (verified != null &&
                verified.trashed != true &&
                verified.name == folderName &&
                verified.mimeType == FOLDER_MIME_TYPE &&
                (parentId == "root" || verified.parents?.contains(parentId) == true)
            ) {
                return verified.id
            }
            prefs.edit().remove(cacheKey).apply()
        }

        val query = "name = '${escapeDriveQuery(folderName)}' and mimeType = '$FOLDER_MIME_TYPE' " +
            "and '${escapeDriveQuery(parentId)}' in parents and trashed = false"
        val existing = drive.files().list()
            .setSpaces("drive")
            .setQ(query)
            .setFields("files(id,name)")
            .setPageSize(1)
            .execute()
            .files
            ?.firstOrNull()

        val folderId = if (existing != null && !existing.id.isNullOrBlank()) {
            existing.id
        } else {
            val meta = DriveFile().apply {
                name = folderName
                mimeType = FOLDER_MIME_TYPE
                parents = listOf(parentId)
            }
            drive.files().create(meta).setFields("id").execute().id
        }

        prefs.edit().putString(cacheKey, folderId).apply()
        return folderId
    }

    private suspend fun listFolderFiles(drive: Drive, folderId: String): Map<String, DriveFile> {
        val files = mutableMapOf<String, DriveFile>()
        var pageToken: String? = null
        val query = "'${escapeDriveQuery(folderId)}' in parents and trashed = false"
        do {
            currentCoroutineContext().ensureActive()
            val response = drive.files().list()
                .setSpaces("drive")
                .setQ(query)
                .setFields("nextPageToken,files(id,name,md5Checksum)")
                .setPageSize(100)
                .setPageToken(pageToken)
                .execute()
            response.files.orEmpty().forEach { file ->
                val name = file.name
                if (!name.isNullOrBlank()) {
                    files[name] = file
                }
            }
            pageToken = response.nextPageToken
        } while (pageToken != null)
        return files
    }

    private fun uploadVisibleFile(
        drive: Drive,
        folderId: String,
        localFile: File,
        mimeType: String,
        existingRemote: DriveFile?
    ): DriveFile {
        val localMd5 = computeMd5Hex(localFile)
        if (existingRemote != null &&
            !existingRemote.id.isNullOrBlank() &&
            !existingRemote.md5Checksum.isNullOrBlank() &&
            existingRemote.md5Checksum.equals(localMd5, ignoreCase = true)
        ) {
            return existingRemote
        }

        val content = FileContent(mimeType, localFile)
        return if (existingRemote == null || existingRemote.id.isNullOrBlank()) {
            val meta = DriveFile().apply {
                name = localFile.name
                parents = listOf(folderId)
                this.mimeType = mimeType
            }
            drive.files().create(meta, content).setFields("id,name,md5Checksum").execute()
        } else {
            drive.files().update(existingRemote.id, null, content)
                .setFields("id,name,md5Checksum")
                .execute()
        }
    }

    private fun computeMd5Hex(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        val buffer = ByteArray(8192)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
    }

    private fun buildTrackArchiveFileName(bikeId: String, startTimeEpochMs: Long): String =
        "kurve_tracks_${bikeId}_${startTimeEpochMs}.json.gz"

    private fun escapeDriveQuery(raw: String): String =
        raw.replace("\\", "\\\\").replace("'", "\\'")

    companion object {
        private const val TAG = "RideTelemetryArchiveSync"
        private const val PREFS_NAME = "ride_telemetry_archive_sync"
        private const val TRACKS_APP_PROP_KEY = "kurveTracksArchive"
        private const val ROOT_FOLDER_NAME = "KurveCounter"
        private const val RIDES_FOLDER_NAME = "Rides"
        private const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
        private const val MIME_CSV = "text/csv"
        private const val MIME_GPX = "application/gpx+xml"

        fun resolveEffectiveSyncMode(requested: SyncMode, isOnWifi: Boolean): SyncMode =
            if (isOnWifi && requested == SyncMode.FULL_WIFI) SyncMode.FULL_WIFI else SyncMode.QUICK
    }
}
