package com.motogeek.telemetry.launcher

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.google.api.client.googleapis.extensions.android.gms.auth.UserRecoverableAuthIOException
import com.google.api.client.googleapis.media.MediaHttpUploader
import com.google.api.client.http.FileContent
import com.google.api.client.http.HttpResponseException
import com.google.api.services.drive.Drive
import com.google.api.services.drive.model.File as DriveFile
import com.motogeek.telemetry.domain.backup.GoogleAuthManager
import com.motogeek.telemetry.domain.backup.GoogleDriveClient
import com.motogeek.telemetry.service.TelemetryForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale

typealias DvrClipCandidate = DvrClipMeta

/**
 * Pure policy and digest helpers for safe, Wi-Fi-only Google Drive locked-video offloading.
 */
object DvrDriveVideoOffloadPolicy {
    const val MAX_STATIONARY_SPEED_KMH = 2.0
    private const val DIGEST_BUFFER_BYTES = 64 * 1024

    data class LocalClipDigest(
        val sizeBytes: Long,
        val md5Hex: String,
        val sha256Hex: String
    )

    data class RemoteDriveUploadMeta(
        val fileId: String?,
        val sizeBytes: Long?,
        val md5Checksum: String?,
        val sha256Checksum: String?
    )

    fun isVerifiedSafeToDelete(local: LocalClipDigest, remote: RemoteDriveUploadMeta): Boolean {
        if (remote.fileId.isNullOrBlank()) return false
        if (local.sizeBytes <= 0L) return false
        if (remote.sizeBytes != local.sizeBytes) return false

        val sha256Matches = !remote.sha256Checksum.isNullOrBlank() &&
            local.sha256Hex.isNotBlank() &&
            remote.sha256Checksum.equals(local.sha256Hex, ignoreCase = true)
        val md5Matches = !remote.md5Checksum.isNullOrBlank() &&
            local.md5Hex.isNotBlank() &&
            remote.md5Checksum.equals(local.md5Hex, ignoreCase = true)

        return sha256Matches || md5Matches
    }

    fun shouldAllowOffloadNow(
        isOnUnmeteredWifi: Boolean,
        isRiding: Boolean,
        speedKmh: Double,
        hardwareAllowed: Boolean
    ): Boolean {
        return isOnUnmeteredWifi &&
            !isRiding &&
            speedKmh.isFinite() &&
            speedKmh <= MAX_STATIONARY_SPEED_KMH &&
            hardwareAllowed
    }

    fun selectOldestEligibleClips(
        files: List<DvrClipCandidate>,
        nowMs: Long,
        maxCount: Int
    ): List<DvrClipCandidate> {
        if (maxCount <= 0) return emptyList()
        return DvrStoragePolicy.filterEligibleOffloadClips(files, nowMs).take(maxCount)
    }

    fun computeLocalClipDigest(file: File): LocalClipDigest {
        val md5 = MessageDigest.getInstance("MD5")
        val sha256 = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DIGEST_BUFFER_BYTES)
        var totalBytes = 0L

        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                md5.update(buffer, 0, read)
                sha256.update(buffer, 0, read)
                totalBytes += read
            }
        }

        return LocalClipDigest(
            sizeBytes = totalBytes,
            md5Hex = md5.digest().toLowerHex(),
            sha256Hex = sha256.digest().toLowerHex()
        )
    }

    private fun ByteArray.toLowerHex(): String {
        val chars = CharArray(size * 2)
        val hexDigits = "0123456789abcdef"
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            chars[i * 2] = hexDigits[v ushr 4]
            chars[i * 2 + 1] = hexDigits[v and 0x0F]
        }
        return String(chars)
    }
}

data class DvrDriveOffloadStatus(
    val running: Boolean = false,
    val uploadedCount: Int = 0,
    val failedCount: Int = 0,
    val lastMessage: String = "Idle (Wi-Fi only)",
    val currentFileName: String? = null,
    val needsConsentIntent: Intent? = null,
    val lastRunAtMs: Long = 0L
)

data class DvrDriveOffloadResult(
    val uploadedCount: Int = 0,
    val failedCount: Int = 0,
    val message: String = "",
    val needsConsentIntent: Intent? = null
)

/**
 * Streams eligible `DCIM/LockVideo` clips to visible Google Drive `MotoDVR/LockVideo`
 * using 256 KiB resumable chunks, strictly on unmetered Wi-Fi while stationary, and
 * deletes local SD clips only after exact remote size + SHA-256/MD5 verification.
 */
object DvrDriveVideoOffloader {
    private const val TAG = "DvrDriveVideoOffloader"
    private const val PREFS_NAME = "dvr_drive_offload_prefs"
    private const val LOCK_VIDEO_SUBDIR = "DCIM/LockVideo"
    private const val ROOT_FOLDER_NAME = "MotoDVR"
    private const val SUB_FOLDER_NAME = "LockVideo"
    private const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
    private const val INTER_CLIP_COOLDOWN_MS = 3_000L

    private val offloadMutex = Mutex()
    private val _status = MutableStateFlow(DvrDriveOffloadStatus())
    val status: StateFlow<DvrDriveOffloadStatus> = _status.asStateFlow()

    fun computeLocalClipDigest(file: File): DvrDriveVideoOffloadPolicy.LocalClipDigest =
        DvrDriveVideoOffloadPolicy.computeLocalClipDigest(file)

    fun isOnUnmeteredWifi(context: Context): Boolean {
        return runCatching {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(false)
    }

    suspend fun offloadLockedVideosToDrive(
        context: Context,
        maxClips: Int = 2,
        force: Boolean = false
    ): DvrDriveOffloadResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        if (!offloadMutex.tryLock()) {
            val msg = "Drive video offload already running"
            return@withContext DvrDriveOffloadResult(message = msg)
        }

        var uploadedCount = 0
        var failedCount = 0
        var consentIntent: Intent? = null
        var finalMessage = _status.value.lastMessage

        try {
            val gateBlock = checkEnvironmentGate(appCtx, force)
            if (gateBlock != null) {
                finalMessage = gateBlock
                return@withContext DvrDriveOffloadResult(message = finalMessage)
            }

            val email = GoogleAuthManager(appCtx).getSignedInAccount()?.email
            if (email.isNullOrBlank()) {
                finalMessage = "Sign in to Google Drive first"
                return@withContext DvrDriveOffloadResult(uploadedCount = 0, message = finalMessage)
            }

            runCatching { DvrRecordHighlightManager.applyPendingRenames(appCtx) }

            val sdRoot = OemSystemBridge.resolveExternalSdRoot(appCtx)
                ?: OemSystemBridge.resolveExternalSdRoot()
            val lockDir = sdRoot?.let { File(it, LOCK_VIDEO_SUBDIR) }
            if (lockDir == null || !lockDir.exists() || !lockDir.isDirectory) {
                finalMessage = "No DCIM/LockVideo folder on SD"
                return@withContext DvrDriveOffloadResult(uploadedCount = 0, message = finalMessage)
            }

            val candidates = lockDir.listFiles()
                ?.asSequence()
                ?.filter { it.isFile }
                ?.map { file ->
                    DvrClipCandidate(
                        name = file.name,
                        sizeBytes = file.length().coerceAtLeast(0L),
                        lastModifiedMs = file.lastModified()
                    )
                }
                ?.toList()
                .orEmpty()

            val nowMs = System.currentTimeMillis()
            val eligibleClips = DvrDriveVideoOffloadPolicy.selectOldestEligibleClips(
                files = candidates,
                nowMs = nowMs,
                maxCount = maxClips
            )
            if (eligibleClips.isEmpty()) {
                finalMessage = "No eligible locked clips (>= 4 min)"
                return@withContext DvrDriveOffloadResult(uploadedCount = 0, message = finalMessage)
            }

            _status.value = DvrDriveOffloadStatus(
                running = true,
                uploadedCount = 0,
                failedCount = 0,
                lastMessage = "Connecting to Google Drive...",
                currentFileName = null,
                needsConsentIntent = null,
                lastRunAtMs = _status.value.lastRunAtMs
            )

            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val drive = GoogleDriveClient.createVisibleFileClient(appCtx, email)
            val motoDvrFolderId = findOrCreateFolder(
                drive = drive,
                prefs = prefs,
                cacheKey = "motodvr_folder_${email.lowercase(Locale.ROOT)}",
                folderName = ROOT_FOLDER_NAME,
                parentId = "root"
            )
            val lockVideoFolderId = findOrCreateFolder(
                drive = drive,
                prefs = prefs,
                cacheKey = "lockvideo_folder_${email.lowercase(Locale.ROOT)}",
                folderName = SUB_FOLDER_NAME,
                parentId = motoDvrFolderId
            )

            var pausedReason: String? = null
            for ((index, clip) in eligibleClips.withIndex()) {
                val loopGateBlock = checkEnvironmentGate(appCtx, force)
                if (loopGateBlock != null) {
                    pausedReason = loopGateBlock
                    break
                }

                val localFile = File(lockDir, clip.name)
                if (!localFile.exists() || !localFile.isFile || localFile.length() <= 0L) {
                    continue
                }

                updateRunningProgress(
                    uploadedCount = uploadedCount,
                    failedCount = failedCount,
                    currentFileName = clip.name,
                    message = "Hashing ${clip.name}..."
                )

                val localDigest = computeLocalClipDigest(localFile)
                val existingVerified = findMatchingRemoteClip(
                    drive = drive,
                    folderId = lockVideoFolderId,
                    fileName = clip.name,
                    localDigest = localDigest
                )

                val remoteMeta = if (existingVerified != null) {
                    Log.i(TAG, "Verified existing remote clip in MotoDVR/LockVideo: ${clip.name}")
                    existingVerified
                } else {
                    updateRunningProgress(
                        uploadedCount = uploadedCount,
                        failedCount = failedCount,
                        currentFileName = clip.name,
                        message = "Uploading ${clip.name}..."
                    )
                    uploadClipResumable(
                        drive = drive,
                        folderId = lockVideoFolderId,
                        localFile = localFile
                    )
                }

                if (DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(localDigest, remoteMeta)) {
                    bestEffortUploadTelemetrySidecar(
                        context = appCtx,
                        drive = drive,
                        folderId = lockVideoFolderId,
                        localClipFile = localFile
                    )
                    val deleted = runCatching { localFile.delete() }.getOrDefault(false)
                    if (deleted) {
                        uploadedCount++
                        Log.i(TAG, "Verified & deleted local clip: ${clip.name} (${localDigest.sizeBytes} bytes)")
                    } else {
                        failedCount++
                        Log.w(TAG, "Remote verified but failed to delete local clip: ${clip.name}")
                    }
                } else {
                    failedCount++
                    Log.w(
                        TAG,
                        "Verification mismatch for ${clip.name}: localSize=${localDigest.sizeBytes} remoteSize=${remoteMeta.sizeBytes} fileId=${remoteMeta.fileId}"
                    )
                }

                if (index < eligibleClips.lastIndex) {
                    delay(INTER_CLIP_COOLDOWN_MS)
                }
            }

            finalMessage = when {
                pausedReason != null ->
                    if (uploadedCount > 0) "Uploaded $uploadedCount clip(s); $pausedReason" else pausedReason
                uploadedCount > 0 && failedCount > 0 ->
                    "Uploaded $uploadedCount, $failedCount failed"
                uploadedCount > 0 ->
                    "Uploaded $uploadedCount clip(s) to Drive"
                failedCount > 0 ->
                    "Offload failed ($failedCount kept on SD)"
                else ->
                    "No eligible locked clips offloaded"
            }

            DvrDriveOffloadResult(
                uploadedCount = uploadedCount,
                failedCount = failedCount,
                message = finalMessage,
                needsConsentIntent = null
            )
        } catch (e: UserRecoverableAuthIOException) {
            consentIntent = e.intent
            finalMessage = "Authorize Google Drive folder access"
            Log.w(TAG, "Google Drive folder consent required", e)
            DvrDriveOffloadResult(
                uploadedCount = uploadedCount,
                failedCount = failedCount,
                message = finalMessage,
                needsConsentIntent = consentIntent
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failedCount++
            val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            finalMessage = "Drive offload error: $detail"
            Log.w(TAG, "Drive video offload failed", e)
            DvrDriveOffloadResult(
                uploadedCount = uploadedCount,
                failedCount = failedCount,
                message = finalMessage
            )
        } finally {
            _status.value = DvrDriveOffloadStatus(
                running = false,
                uploadedCount = uploadedCount,
                failedCount = failedCount,
                lastMessage = finalMessage,
                currentFileName = null,
                needsConsentIntent = consentIntent,
                lastRunAtMs = System.currentTimeMillis()
            )
            offloadMutex.unlock()
        }
    }

    private fun checkEnvironmentGate(context: Context, force: Boolean): String? {
        val unmeteredWifi = isOnUnmeteredWifi(context)
        val telemetry = TelemetryForegroundService.state.value
        val hwDecision = DvrHardwareGuard.evaluate(DvrHardwareGuard.readSnapshot(context), force = force)
        if (DvrDriveVideoOffloadPolicy.shouldAllowOffloadNow(
                isOnUnmeteredWifi = unmeteredWifi,
                isRiding = telemetry.isRiding,
                speedKmh = telemetry.currentSpeedKmh,
                hardwareAllowed = hwDecision.allowed
            )
        ) {
            return null
        }
        return when {
            !unmeteredWifi -> "Waiting for unmetered Wi-Fi"
            telemetry.isRiding || !telemetry.currentSpeedKmh.isFinite() || telemetry.currentSpeedKmh > DvrDriveVideoOffloadPolicy.MAX_STATIONARY_SPEED_KMH ->
                "Deferred while riding"
            else -> "Deferred (${hwDecision.reason})"
        }
    }

    private fun updateRunningProgress(
        uploadedCount: Int,
        failedCount: Int,
        currentFileName: String?,
        message: String
    ) {
        _status.value = DvrDriveOffloadStatus(
            running = true,
            uploadedCount = uploadedCount,
            failedCount = failedCount,
            lastMessage = message,
            currentFileName = currentFileName,
            needsConsentIntent = null,
            lastRunAtMs = _status.value.lastRunAtMs
        )
    }

    private fun findOrCreateFolder(
        drive: Drive,
        prefs: SharedPreferences,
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

        val escapedName = escapeDriveQuery(folderName)
        val escapedParent = escapeDriveQuery(parentId)
        val query = "name = '$escapedName' and mimeType = '$FOLDER_MIME_TYPE' and '$escapedParent' in parents and trashed = false"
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
            drive.files().create(meta)
                .setFields("id")
                .execute()
                .id
        }

        prefs.edit().putString(cacheKey, folderId).apply()
        return folderId
    }

    private fun findMatchingRemoteClip(
        drive: Drive,
        folderId: String,
        fileName: String,
        localDigest: DvrDriveVideoOffloadPolicy.LocalClipDigest
    ): DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta? {
        val query = "name = '${escapeDriveQuery(fileName)}' and '${escapeDriveQuery(folderId)}' in parents and trashed = false"
        val files = drive.files().list()
            .setSpaces("drive")
            .setQ(query)
            .setFields("files(id,name,size,md5Checksum,sha256Checksum)")
            .setPageSize(5)
            .execute()
            .files
            .orEmpty()

        for (candidate in files) {
            val meta = candidate.toRemoteMeta()
            if (DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(localDigest, meta)) {
                return meta
            }
        }
        return null
    }

    private fun uploadClipResumable(
        drive: Drive,
        folderId: String,
        localFile: File
    ): DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta {
        val mimeType = if (localFile.name.endsWith(".mp4", ignoreCase = true)) {
            "video/mp4"
        } else {
            "video/mp2t"
        }
        val driveMeta = DriveFile().apply {
            name = localFile.name
            parents = listOf(folderId)
            this.mimeType = mimeType
        }
        val request = drive.files()
            .create(driveMeta, FileContent(mimeType, localFile))
            .setFields("id,name,size,md5Checksum,sha256Checksum")

        request.mediaHttpUploader.apply {
            isDirectUploadEnabled = false
            chunkSize = MediaHttpUploader.MINIMUM_CHUNK_SIZE
        }

        return request.execute().toRemoteMeta()
    }

    private suspend fun bestEffortUploadTelemetrySidecar(
        context: Context,
        drive: Drive,
        folderId: String,
        localClipFile: File
    ) {
        val srtFileName = "${localClipFile.nameWithoutExtension}.srt"
        val tempSrtFile = File(context.cacheDir, srtFileName)
        try {
            val generated = DvrTelemetrySrtGenerator.generateSidecarForClip(
                context = context,
                videoFile = localClipFile,
                outputSrtFile = tempSrtFile
            ) ?: return

            if (!generated.exists() || generated.length() <= 0L) return

            val localSrtDigest = computeLocalClipDigest(generated)
            val existingRemote = findMatchingRemoteClip(
                drive = drive,
                folderId = folderId,
                fileName = srtFileName,
                localDigest = localSrtDigest
            )
            if (existingRemote != null) {
                Log.i(TAG, "Telemetry SRT sidecar already in MotoDVR/LockVideo: $srtFileName")
                return
            }

            val driveMeta = DriveFile().apply {
                name = srtFileName
                parents = listOf(folderId)
                mimeType = "text/plain"
            }
            drive.files()
                .create(driveMeta, FileContent("text/plain", generated))
                .setFields("id,name,size")
                .execute()
            Log.i(TAG, "Uploaded telemetry SRT sidecar to MotoDVR/LockVideo: $srtFileName (${generated.length()} bytes)")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Best-effort SRT sidecar upload failed for ${localClipFile.name}", e)
        } finally {
            runCatching { if (tempSrtFile.exists()) tempSrtFile.delete() }
        }
    }

    private fun DriveFile.toRemoteMeta(): DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta =
        DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta(
            fileId = id,
            sizeBytes = getSize(),
            md5Checksum = md5Checksum,
            sha256Checksum = sha256Checksum
        )

    private fun escapeDriveQuery(raw: String): String =
        raw.replace("\\", "\\\\").replace("'", "\\'")
}
