package com.motogeek.telemetry.launcher

import android.accounts.Account
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.googleapis.extensions.android.gms.auth.UserRecoverableAuthIOException
import com.google.api.client.http.FileContent
import com.google.api.client.http.HttpResponseException
import com.google.api.services.drive.Drive
import com.google.api.services.drive.DriveScopes
import com.google.api.services.drive.model.File as DriveFile
import com.motogeek.telemetry.data.local.DvrDriveUploadSessionEntity
import com.motogeek.telemetry.data.local.MotoGeekDao
import com.motogeek.telemetry.data.local.MotoGeekDatabase
import com.motogeek.telemetry.domain.backup.GoogleAuthManager
import com.motogeek.telemetry.domain.backup.GoogleDriveClient
import com.motogeek.telemetry.service.TelemetryForegroundService
import com.motogeek.telemetry.service.TelemetryPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetAddress
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

typealias DvrClipCandidate = DvrClipMeta

/**
 * Pure policy, digest, resumable chunking, and Google Drive v3 error-state-machine helpers.
 */
object DvrDriveVideoOffloadPolicy {
    const val MAX_STATIONARY_SPEED_KMH = 2.0
    const val MAX_OFFLOAD_SPEED_KMH = 1.0
    const val RESUMABLE_CHUNK_GRANULARITY_BYTES = 256 * 1024
    const val RESUMABLE_CHUNK_SIZE_BYTES = 8 * 1024 * 1024 // 32 * 256 KiB = 8 MiB
    const val STREAM_COPY_BUFFER_BYTES = 64 * 1024
    const val SESSION_TTL_MS: Long = (6.5 * 24.0 * 3600.0 * 1000.0).toLong()
    const val DRIVE_UPLOAD_FIELDS = "id,size,md5Checksum,sha256Checksum"
    const val RESUMABLE_UPLOAD_INIT_URL =
        "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=$DRIVE_UPLOAD_FIELDS"
    const val UNKNOWN_SSID_SENTINEL = "<unknown ssid>"

    private val RANGE_HEADER_REGEX = Regex("""bytes\s*=\s*0\s*-\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val MONTH_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM", Locale.US)
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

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

    data class ResumableChunkRange(
        val startByte: Long,
        val endByteInclusive: Long,
        val lengthBytes: Long,
        val totalSize: Long,
        val isFinalChunk: Boolean
    ) {
        fun toContentRangeHeader(): String = "bytes $startByte-$endByteInclusive/$totalSize"
    }

    enum class DriveUploadErrorAction {
        FATAL_STORAGE_QUOTA_EXCEEDED,
        RETRY_RATE_LIMIT_OR_TRANSIENT,
        RESTART_SESSION,
        REAUTH_REQUIRED,
        FATAL_ABORT
    }

    data class DriveApiErrorClassification(
        val statusCode: Int,
        val reasons: List<String>,
        val message: String?,
        val action: DriveUploadErrorAction
    )

    /**
     * Fail-closed dual-hash verification: requires non-blank remote fileId, exact byte size,
     * and hash match (`sha256Checksum` preferred, `md5Checksum` fallback when SHA-256 is absent).
     * Null/blank remote hashes always return `false`.
     */
    fun isVerifiedSafeToDelete(local: LocalClipDigest, remote: RemoteDriveUploadMeta): Boolean {
        if (remote.fileId.isNullOrBlank()) return false
        if (local.sizeBytes <= 0L) return false
        if (remote.sizeBytes != local.sizeBytes) return false

        val remoteSha256 = remote.sha256Checksum?.trim().orEmpty()
        if (remoteSha256.isNotEmpty()) {
            return local.sha256Hex.isNotBlank() &&
                remoteSha256.equals(local.sha256Hex, ignoreCase = true)
        }

        val remoteMd5 = remote.md5Checksum?.trim().orEmpty()
        if (remoteMd5.isNotEmpty()) {
            return local.md5Hex.isNotBlank() &&
                remoteMd5.equals(local.md5Hex, ignoreCase = true)
        }

        return false
    }

    fun isStationaryForOffload(speedKmh: Double): Boolean =
        speedKmh.isFinite() && speedKmh >= 0.0 && speedKmh <= MAX_OFFLOAD_SPEED_KMH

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

    /**
     * Computes both MD5 and SHA-256 in a single streaming pass using a 64 KiB buffer.
     */
    fun computeLocalClipDigest(file: File): LocalClipDigest {
        val md5 = MessageDigest.getInstance("MD5")
        val sha256 = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(STREAM_COPY_BUFFER_BYTES)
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

    fun computeResumableChunkRange(
        offset: Long,
        totalSize: Long,
        chunkSizeBytes: Long = RESUMABLE_CHUNK_SIZE_BYTES.toLong()
    ): ResumableChunkRange {
        require(totalSize > 0L) { "totalSize must be positive" }
        require(offset in 0L until totalSize) { "offset=$offset out of bounds for totalSize=$totalSize" }
        require(chunkSizeBytes > 0L) { "chunkSizeBytes must be positive" }

        val length = minOf(chunkSizeBytes, totalSize - offset)
        val endInclusive = offset + length - 1L
        return ResumableChunkRange(
            startByte = offset,
            endByteInclusive = endInclusive,
            lengthBytes = length,
            totalSize = totalSize,
            isFinalChunk = (offset + length) >= totalSize
        )
    }

    /**
     * Parses a Drive `308 Resume Incomplete` `Range: bytes=0-<last>` header into the next byte offset.
     */
    fun parseRangeHeaderNextOffset(rangeHeader: String?, totalSize: Long): Long {
        if (rangeHeader.isNullOrBlank() || totalSize <= 0L) return 0L
        val match = RANGE_HEADER_REGEX.find(rangeHeader.trim()) ?: return 0L
        val lastByte = match.groupValues[1].toLongOrNull() ?: return 0L
        return (lastByte + 1L).coerceIn(0L, totalSize)
    }

    fun isUploadSessionValid(
        sessionUri: String,
        sessionFileSize: Long,
        confirmedOffset: Long,
        createdAtMs: Long,
        currentFileSize: Long,
        nowMs: Long
    ): Boolean {
        if (sessionUri.isBlank()) return false
        if (currentFileSize <= 0L || sessionFileSize != currentFileSize) return false
        if (confirmedOffset !in 0L until currentFileSize) return false
        if (createdAtMs <= 0L) return false
        val ageMs = nowMs - createdAtMs
        return ageMs in 0L until SESSION_TTL_MS
    }

    fun isUploadSessionValid(
        session: DvrDriveUploadSessionEntity?,
        currentFileSize: Long,
        nowMs: Long
    ): Boolean {
        if (session == null) return false
        return isUploadSessionValid(
            sessionUri = session.sessionUri,
            sessionFileSize = session.fileSize,
            confirmedOffset = session.confirmedOffset,
            createdAtMs = session.createdAtMs,
            currentFileSize = currentFileSize,
            nowMs = nowMs
        )
    }

    /**
     * Parses Google Drive API JSON `error.errors[].reason` and HTTP status code into an action.
     */
    fun classifyDriveHttpError(statusCode: Int, errorJson: String?): DriveApiErrorClassification {
        val reasons = mutableListOf<String>()
        var message: String? = null

        if (!errorJson.isNullOrBlank()) {
            runCatching {
                val root = jsonParser.parseToJsonElement(errorJson).jsonObject
                val errorObj = root["error"]?.jsonObject ?: root
                message = errorObj["message"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val errorsArray = errorObj["errors"]?.jsonArray
                errorsArray?.forEach { entry ->
                    val reason = entry.jsonObject["reason"]?.jsonPrimitive?.contentOrNull?.trim()
                    if (!reason.isNullOrEmpty()) {
                        reasons += reason
                    }
                }
            }
        }

        val action = when {
            statusCode == 403 && reasons.any { it.equals("storageQuotaExceeded", ignoreCase = true) } ->
                DriveUploadErrorAction.FATAL_STORAGE_QUOTA_EXCEEDED
            statusCode == 429 || statusCode in 500..599 ->
                DriveUploadErrorAction.RETRY_RATE_LIMIT_OR_TRANSIENT
            statusCode == 403 && reasons.any {
                it.equals("userRateLimitExceeded", ignoreCase = true) ||
                    it.equals("rateLimitExceeded", ignoreCase = true) ||
                    it.equals("sharingRateLimitExceeded", ignoreCase = true)
            } -> DriveUploadErrorAction.RETRY_RATE_LIMIT_OR_TRANSIENT
            statusCode == 401 ->
                DriveUploadErrorAction.REAUTH_REQUIRED
            statusCode == 404 || statusCode == 410 ->
                DriveUploadErrorAction.RESTART_SESSION
            else ->
                DriveUploadErrorAction.FATAL_ABORT
        }

        return DriveApiErrorClassification(
            statusCode = statusCode,
            reasons = reasons,
            message = message,
            action = action
        )
    }

    fun parseRemoteDriveMetaJson(responseJson: String?): RemoteDriveUploadMeta? {
        if (responseJson.isNullOrBlank()) return null
        return runCatching {
            val obj = jsonParser.parseToJsonElement(responseJson).jsonObject
            RemoteDriveUploadMeta(
                fileId = obj["id"]?.jsonPrimitive?.contentOrNull,
                sizeBytes = obj["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull(),
                md5Checksum = obj["md5Checksum"]?.jsonPrimitive?.contentOrNull,
                sha256Checksum = obj["sha256Checksum"]?.jsonPrimitive?.contentOrNull
            )
        }.getOrNull()
    }

    fun computeBackoffWithJitterMs(
        attempt: Int,
        baseDelayMs: Long = 1_500L,
        maxDelayMs: Long = 60_000L,
        jitterFraction: Double = 0.25,
        randomUnit: Double = Random.nextDouble()
    ): Long {
        val safeAttempt = attempt.coerceIn(0, 10)
        val exponential = minOf(maxDelayMs, baseDelayMs * (1L shl safeAttempt))
        val clampedJitter = jitterFraction.coerceIn(0.0, 1.0)
        val clampedRand = randomUnit.coerceIn(0.0, 1.0)
        val extraJitter = (exponential * clampedJitter * clampedRand).toLong()
        return minOf(maxDelayMs, exponential + extraJitter)
    }

    fun resolveMonthFolderName(
        lastModifiedMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val effectiveMs = if (lastModifiedMs > 0L) lastModifiedMs else nowMs
        return Instant.ofEpochMilli(effectiveMs).atZone(zoneId).format(MONTH_FORMATTER)
    }

    fun sanitizeWifiSsid(raw: String?): String? {
        val cleaned = raw?.trim()?.removePrefix("\"")?.removeSuffix("\"")?.trim().orEmpty()
        if (cleaned.isEmpty() || cleaned.equals(UNKNOWN_SSID_SENTINEL, ignoreCase = true)) {
            return null
        }
        return cleaned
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
    val lastRunAtMs: Long = 0L,
    val storageQuotaExceeded: Boolean = false,
    val retryableFailure: Boolean = false,
    val storageQuotaAlert: String? = null
)

data class DvrDriveOffloadResult(
    val uploadedCount: Int = 0,
    val failedCount: Int = 0,
    val message: String = "",
    val needsConsentIntent: Intent? = null,
    val storageQuotaExceeded: Boolean = false,
    val retryableFailure: Boolean = false,
    val storageQuotaAlert: String? = null
)

private class DriveStorageQuotaExceededException(message: String) : IOException(message)

private class DriveRetryableOffloadException(message: String) : IOException(message)

private class DriveFatalOffloadException(message: String) : IOException(message)

private class RandomAccessFileChunkRequestBody(
    private val file: File,
    private val offset: Long,
    private val length: Long,
    private val mediaType: MediaType?,
    private val copyBufferBytes: Int = DvrDriveVideoOffloadPolicy.STREAM_COPY_BUFFER_BYTES
) : RequestBody() {
    override fun contentType(): MediaType? = mediaType
    override fun contentLength(): Long = length

    override fun writeTo(sink: BufferedSink) {
        val buffer = ByteArray(copyBufferBytes)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            var remaining = length
            while (remaining > 0L) {
                val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                val read = raf.read(buffer, 0, toRead)
                if (read < 0) {
                    throw IOException("Unexpected EOF streaming ${file.name} at offset=${offset + (length - remaining)}")
                }
                sink.write(buffer, 0, read)
                remaining -= read
            }
        }
    }
}

private data class WifiNetworkSnapshot(
    val networkHandle: Long,
    val isUnmeteredValidatedWifi: Boolean,
    val sanitizedSsid: String?,
    val gatewayHostAddress: String?,
    val observedAtMs: Long
)

/**
 * Streams eligible `DCIM/LockVideo` clips to Google Drive `MotoDVR/LockVideo/<YYYY-MM>`
 * using 8 MiB resumable chunks persisted in Room, strictly on unmetered validated Wi-Fi
 * while stationary (<= 1.0 km/h), and deletes local SD clips only after fail-closed
 * exact size + SHA-256/MD5 verification.
 */
object DvrDriveVideoOffloader {
    private const val TAG = "DvrDriveVideoOffloader"
    private const val PREFS_NAME = "dvr_drive_offload_prefs"
    private const val KEY_CACHED_VERIFIED_SSID = "cached_verified_wifi_ssid"
    private const val KEY_CACHED_VERIFIED_GATEWAY = "cached_verified_wifi_gateway"
    private const val LOCK_VIDEO_SUBDIR = "DCIM/LockVideo"
    private const val ROOT_FOLDER_NAME = "MotoDVR"
    private const val SUB_FOLDER_NAME = "LockVideo"
    private const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
    private const val INTER_CLIP_COOLDOWN_MS = 3_000L
    private const val MAX_TRANSIENT_RETRIES = 4
    private const val MAX_SESSION_RESTARTS = 1
    private const val GATEWAY_REACHABLE_TIMEOUT_MS = 1_200
    private const val QUOTA_ALERT_MESSAGE =
        "Google Drive storage quota exceeded — all local clips preserved on SD. Free Drive space before retrying."
    private const val THERMAL_PAUSE_MESSAGE =
        "Paused Drive offload (thermal HOT)"

    private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()
    private val EMPTY_BODY = ByteArray(0).toRequestBody(null)

    private val offloadMutex = Mutex()
    private val wifiCallbackRegistered = AtomicBoolean(false)
    @Volatile
    private var latestWifiSnapshot: WifiNetworkSnapshot? = null

    private val _status = MutableStateFlow(DvrDriveOffloadStatus())
    val status: StateFlow<DvrDriveOffloadStatus> = _status.asStateFlow()

    private val uploadHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun computeLocalClipDigest(file: File): DvrDriveVideoOffloadPolicy.LocalClipDigest =
        DvrDriveVideoOffloadPolicy.computeLocalClipDigest(file)

    @SuppressLint("MissingPermission")
    fun ensureWifiCallbackRegistered(context: Context) {
        if (!wifiCallbackRegistered.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        val registered = runCatching {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching false
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                .build()

            val callback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                        handleNetworkCapabilitiesUpdate(appCtx, cm, network, networkCapabilities)
                    }

                    override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                        handleLinkPropertiesUpdate(appCtx, cm, network, linkProperties)
                    }

                    override fun onLost(network: Network) {
                        if (latestWifiSnapshot?.networkHandle == network.networkHandle) {
                            latestWifiSnapshot = null
                        }
                    }
                }
            } else {
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                        handleNetworkCapabilitiesUpdate(appCtx, cm, network, networkCapabilities)
                    }

                    override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                        handleLinkPropertiesUpdate(appCtx, cm, network, linkProperties)
                    }

                    override fun onLost(network: Network) {
                        if (latestWifiSnapshot?.networkHandle == network.networkHandle) {
                            latestWifiSnapshot = null
                        }
                    }
                }
            }

            cm.registerNetworkCallback(request, callback)
            true
        }.getOrDefault(false)

        if (!registered) {
            wifiCallbackRegistered.set(false)
        }
    }

    private fun handleNetworkCapabilitiesUpdate(
        appCtx: Context,
        cm: ConnectivityManager,
        network: Network,
        caps: NetworkCapabilities
    ) {
        val isQualifiedWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val wifiInfo = extractWifiInfo(caps)
        val ssid = DvrDriveVideoOffloadPolicy.sanitizeWifiSsid(wifiInfo?.ssid)
        val gateway = extractGatewayHost(runCatching { cm.getLinkProperties(network) }.getOrNull())
            ?: latestWifiSnapshot?.takeIf { it.networkHandle == network.networkHandle }?.gatewayHostAddress

        latestWifiSnapshot = WifiNetworkSnapshot(
            networkHandle = network.networkHandle,
            isUnmeteredValidatedWifi = isQualifiedWifi,
            sanitizedSsid = ssid,
            gatewayHostAddress = gateway,
            observedAtMs = System.currentTimeMillis()
        )

        if (isQualifiedWifi && ssid != null) {
            cacheVerifiedWifi(appCtx, ssid, gateway)
        }
    }

    private fun handleLinkPropertiesUpdate(
        appCtx: Context,
        cm: ConnectivityManager,
        network: Network,
        linkProperties: LinkProperties
    ) {
        val gateway = extractGatewayHost(linkProperties) ?: return
        val current = latestWifiSnapshot
        if (current != null && current.networkHandle == network.networkHandle) {
            latestWifiSnapshot = current.copy(gatewayHostAddress = gateway)
            if (current.isUnmeteredValidatedWifi && current.sanitizedSsid != null) {
                cacheVerifiedWifi(appCtx, current.sanitizedSsid, gateway)
            }
        } else {
            val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
            if (caps != null) {
                handleNetworkCapabilitiesUpdate(appCtx, cm, network, caps)
            }
        }
    }

    private fun extractWifiInfo(caps: NetworkCapabilities?): WifiInfo? {
        if (caps == null) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            caps.transportInfo as? WifiInfo
        } else {
            null
        }
    }

    private fun extractGatewayHost(linkProperties: LinkProperties?): String? {
        if (linkProperties == null) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            linkProperties.dhcpServerAddress?.hostAddress?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return linkProperties.routes
            .firstOrNull { it.isDefaultRoute && it.gateway != null }
            ?.gateway
            ?.hostAddress
            ?.takeIf { it.isNotBlank() }
    }

    private fun cacheVerifiedWifi(context: Context, ssid: String, gateway: String?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().apply {
            putString(KEY_CACHED_VERIFIED_SSID, ssid)
            if (!gateway.isNullOrBlank()) {
                putString(KEY_CACHED_VERIFIED_GATEWAY, gateway)
            }
        }.apply()
    }

    fun currentObservedWifiSsid(context: Context): String? {
        ensureWifiCallbackRegistered(context.applicationContext ?: context)
        return latestWifiSnapshot?.sanitizedSsid
    }

    @SuppressLint("MissingPermission")
    fun isOnUnmeteredWifi(context: Context): Boolean {
        val appCtx = context.applicationContext
        ensureWifiCallbackRegistered(appCtx)
        return runCatching {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            val qualified = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            if (qualified) {
                val liveSsid = DvrDriveVideoOffloadPolicy.sanitizeWifiSsid(extractWifiInfo(caps)?.ssid)
                val gateway = extractGatewayHost(runCatching { cm.getLinkProperties(active) }.getOrNull())
                if (liveSsid != null) {
                    cacheVerifiedWifi(appCtx, liveSsid, gateway)
                }
            }
            qualified
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun resolveLiveWifiSsidAndGateway(context: Context): Pair<String?, String?> {
        val appCtx = context.applicationContext
        ensureWifiCallbackRegistered(appCtx)
        return runCatching {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching null to null
            val active = cm.activeNetwork ?: return@runCatching null to null
            val caps = cm.getNetworkCapabilities(active)
            val callbackSnap = latestWifiSnapshot?.takeIf { it.networkHandle == active.networkHandle }
            val wifiManager = appCtx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val liveSsid = DvrDriveVideoOffloadPolicy.sanitizeWifiSsid(callbackSnap?.sanitizedSsid)
                ?: DvrDriveVideoOffloadPolicy.sanitizeWifiSsid(extractWifiInfo(caps)?.ssid)
                ?: DvrDriveVideoOffloadPolicy.sanitizeWifiSsid(wifiManager?.connectionInfo?.ssid)
            val gateway = extractGatewayHost(runCatching { cm.getLinkProperties(active) }.getOrNull())
                ?: callbackSnap?.gatewayHostAddress
            liveSsid to gateway
        }.getOrDefault(null to null)
    }

    private fun isHomeGatewayReachable(context: Context, liveGateway: String?): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cachedGateway = prefs.getString(KEY_CACHED_VERIFIED_GATEWAY, null)?.takeIf { it.isNotBlank() }
        val targetGateway = liveGateway?.takeIf { it.isNotBlank() } ?: cachedGateway ?: return false
        if (cachedGateway != null && liveGateway != null && cachedGateway != liveGateway) {
            return false
        }
        return runCatching {
            InetAddress.getByName(targetGateway).isReachable(GATEWAY_REACHABLE_TIMEOUT_MS)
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
        var quotaExceeded = false
        var quotaAlert: String? = null
        var retryableFailure = false
        var finalMessage = _status.value.lastMessage

        try {
            if (DvrThermalGovernor.shouldPauseDriveOffload()) {
                retryableFailure = true
                finalMessage = THERMAL_PAUSE_MESSAGE
                Log.w(TAG, "Pausing Drive offload due to thermal governor HOT tier — preserving all local clips")
                return@withContext DvrDriveOffloadResult(
                    uploadedCount = 0,
                    failedCount = 0,
                    message = finalMessage,
                    retryableFailure = retryableFailure
                )
            }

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
                lastRunAtMs = _status.value.lastRunAtMs,
                storageQuotaExceeded = false,
                storageQuotaAlert = null
            )

            val dao = MotoGeekDatabase.getDatabase(appCtx).motoGeekDao()
            runCatching {
                dao.deleteExpiredDvrDriveUploadSessions(nowMs - DvrDriveVideoOffloadPolicy.SESSION_TTL_MS)
            }

            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val drive = GoogleDriveClient.createVisibleFileClient(appCtx, email)
            val credential = GoogleAccountCredential.usingOAuth2(appCtx, listOf(DriveScopes.DRIVE_FILE)).apply {
                selectedAccount = Account(email, "com.google")
            }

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
                    retryableFailure = true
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
                val monthFolderName = DvrDriveVideoOffloadPolicy.resolveMonthFolderName(
                    lastModifiedMs = localFile.lastModified(),
                    nowMs = System.currentTimeMillis()
                )
                val monthFolderId = findOrCreateFolder(
                    drive = drive,
                    prefs = prefs,
                    cacheKey = "lockvideo_month_${email.lowercase(Locale.ROOT)}_$monthFolderName",
                    folderName = monthFolderName,
                    parentId = lockVideoFolderId
                )

                val existingVerified = findMatchingRemoteClip(
                    drive = drive,
                    folderId = monthFolderId,
                    fileName = clip.name,
                    localDigest = localDigest
                )

                val remoteMeta = if (existingVerified != null) {
                    Log.i(TAG, "Verified existing remote clip in MotoDVR/LockVideo/$monthFolderName: ${clip.name}")
                    runCatching { dao.deleteDvrDriveUploadSession(localFile.absolutePath) }
                    existingVerified
                } else {
                    updateRunningProgress(
                        uploadedCount = uploadedCount,
                        failedCount = failedCount,
                        currentFileName = clip.name,
                        message = "Uploading ${clip.name} ($monthFolderName)..."
                    )
                    uploadClipResumableWithPersistence(
                        context = appCtx,
                        drive = drive,
                        credential = credential,
                        dao = dao,
                        folderId = monthFolderId,
                        localFile = localFile,
                        force = force
                    )
                }

                if (DvrDriveVideoOffloadPolicy.isVerifiedSafeToDelete(localDigest, remoteMeta)) {
                    bestEffortUploadTelemetrySidecar(
                        context = appCtx,
                        drive = drive,
                        folderId = monthFolderId,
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
                        "Fail-closed verification mismatch for ${clip.name}: localSize=${localDigest.sizeBytes} " +
                            "remoteSize=${remoteMeta.sizeBytes} remoteSha256=${remoteMeta.sha256Checksum} " +
                            "remoteMd5=${remoteMeta.md5Checksum} fileId=${remoteMeta.fileId}"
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
                needsConsentIntent = null,
                retryableFailure = retryableFailure
            )
        } catch (e: DriveStorageQuotaExceededException) {
            quotaExceeded = true
            quotaAlert = QUOTA_ALERT_MESSAGE
            failedCount++
            finalMessage = QUOTA_ALERT_MESSAGE
            Log.e(TAG, "Google Drive storageQuotaExceeded — preserving all local clips", e)
            DvrDriveOffloadResult(
                uploadedCount = uploadedCount,
                failedCount = failedCount,
                message = finalMessage,
                storageQuotaExceeded = true,
                storageQuotaAlert = quotaAlert
            )
        } catch (e: DriveRetryableOffloadException) {
            retryableFailure = true
            if (!DvrThermalGovernor.shouldPauseDriveOffload() && e.message != THERMAL_PAUSE_MESSAGE) {
                failedCount++
            }
            finalMessage = e.message?.takeIf { it.isNotBlank() } ?: "Drive rate-limited / transient error; will retry"
            Log.w(TAG, "Retryable Drive offload interruption", e)
            DvrDriveOffloadResult(
                uploadedCount = uploadedCount,
                failedCount = failedCount,
                message = finalMessage,
                retryableFailure = retryableFailure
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
        } catch (e: UserRecoverableAuthException) {
            consentIntent = e.intent
            finalMessage = "Authorize Google Drive folder access"
            Log.w(TAG, "Google Drive folder consent required", e)
            DvrDriveOffloadResult(
                uploadedCount = uploadedCount,
                failedCount = failedCount,
                message = finalMessage,
                needsConsentIntent = consentIntent
            )
        } catch (e: HttpResponseException) {
            val classified = DvrDriveVideoOffloadPolicy.classifyDriveHttpError(e.statusCode, e.content)
            when (classified.action) {
                DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.FATAL_STORAGE_QUOTA_EXCEEDED -> {
                    quotaExceeded = true
                    quotaAlert = QUOTA_ALERT_MESSAGE
                    failedCount++
                    finalMessage = QUOTA_ALERT_MESSAGE
                    Log.e(TAG, "Google Drive storageQuotaExceeded (${e.statusCode}) — preserving all local clips", e)
                    DvrDriveOffloadResult(
                        uploadedCount = uploadedCount,
                        failedCount = failedCount,
                        message = finalMessage,
                        storageQuotaExceeded = true,
                        storageQuotaAlert = quotaAlert
                    )
                }
                DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.RETRY_RATE_LIMIT_OR_TRANSIENT -> {
                    retryableFailure = true
                    failedCount++
                    finalMessage = "Drive rate-limited (${e.statusCode}); will retry"
                    Log.w(TAG, "Retryable Drive API error ${e.statusCode}", e)
                    DvrDriveOffloadResult(
                        uploadedCount = uploadedCount,
                        failedCount = failedCount,
                        message = finalMessage,
                        retryableFailure = retryableFailure
                    )
                }
                else -> {
                    failedCount++
                    val detail = classified.message ?: e.message?.takeIf { it.isNotBlank() } ?: "HTTP ${e.statusCode}"
                    finalMessage = "Drive offload error: $detail"
                    Log.w(TAG, "Drive video offload failed (${e.statusCode})", e)
                    DvrDriveOffloadResult(
                        uploadedCount = uploadedCount,
                        failedCount = failedCount,
                        message = finalMessage
                    )
                }
            }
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
                lastRunAtMs = System.currentTimeMillis(),
                storageQuotaExceeded = quotaExceeded,
                retryableFailure = retryableFailure,
                storageQuotaAlert = quotaAlert
            )
            offloadMutex.unlock()
        }
    }

    private fun checkEnvironmentGate(context: Context, force: Boolean): String? {
        if (DvrThermalGovernor.shouldPauseDriveOffload()) {
            return THERMAL_PAUSE_MESSAGE
        }

        val unmeteredWifi = isOnUnmeteredWifi(context)
        if (!unmeteredWifi) {
            return "Waiting for unmetered validated Wi-Fi"
        }

        if (!force) {
            val configuredHomeSsid = runCatching { TelemetryPreferences(context).dvrHomeWifiSsid }.getOrDefault("")
            if (configuredHomeSsid.isNotBlank()) {
                val (liveSsid, liveGateway) = resolveLiveWifiSsidAndGateway(context)
                if (liveSsid != null) {
                    if (!liveSsid.equals(configuredHomeSsid, ignoreCase = true)) {
                        return "Waiting for home Wi-Fi ($configuredHomeSsid)"
                    }
                    cacheVerifiedWifi(context, liveSsid, liveGateway)
                } else {
                    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val cachedSsid = prefs.getString(KEY_CACHED_VERIFIED_SSID, null)
                    val cachedMatches = cachedSsid != null && cachedSsid.equals(configuredHomeSsid, ignoreCase = true)
                    val lanReachable = isHomeGatewayReachable(context, liveGateway)
                    if (!cachedMatches && !lanReachable) {
                        return "Waiting for home Wi-Fi ($configuredHomeSsid)"
                    }
                }
            }
        }

        val telemetry = TelemetryForegroundService.state.value
        val hwDecision = DvrHardwareGuard.evaluate(DvrHardwareGuard.readSnapshot(context), force = force)
        val stationary = DvrDriveVideoOffloadPolicy.isStationaryForOffload(telemetry.currentSpeedKmh)
        if (DvrDriveVideoOffloadPolicy.shouldAllowOffloadNow(
                isOnUnmeteredWifi = true,
                isRiding = telemetry.isRiding,
                speedKmh = telemetry.currentSpeedKmh,
                hardwareAllowed = hwDecision.allowed
            ) && stationary
        ) {
            return null
        }
        return when {
            telemetry.isRiding || !stationary -> "Deferred while riding"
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
            lastRunAtMs = _status.value.lastRunAtMs,
            storageQuotaExceeded = false,
            storageQuotaAlert = null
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

    private suspend fun uploadClipResumableWithPersistence(
        context: Context,
        drive: Drive,
        credential: GoogleAccountCredential,
        dao: MotoGeekDao,
        folderId: String,
        localFile: File,
        force: Boolean
    ): DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta {
        val localPath = localFile.absolutePath
        val fileSize = localFile.length()
        val mimeType = if (localFile.name.endsWith(".mp4", ignoreCase = true)) "video/mp4" else "video/mp2t"
        val mediaType = mimeType.toMediaTypeOrNull()

        var token = fetchAccessToken(context, credential, forceRefresh = false)
        var sessionRestartCount = 0

        while (true) {
            val nowMs = System.currentTimeMillis()
            val persisted = dao.getDvrDriveUploadSession(localPath)
            val validSession = if (DvrDriveVideoOffloadPolicy.isUploadSessionValid(persisted, fileSize, nowMs)) {
                persisted!!
            } else {
                if (persisted != null) {
                    dao.deleteDvrDriveUploadSession(localPath)
                }
                val newUri = initiateResumableSession(
                    context = context,
                    credential = credential,
                    initialToken = token,
                    folderId = folderId,
                    fileName = localFile.name,
                    mimeType = mimeType,
                    fileSize = fileSize
                ) { refreshed -> token = refreshed }
                val created = DvrDriveUploadSessionEntity(
                    localPath = localPath,
                    sessionUri = newUri,
                    fileSize = fileSize,
                    confirmedOffset = 0L,
                    createdAtMs = System.currentTimeMillis()
                )
                dao.upsertDvrDriveUploadSession(created)
                created
            }

            var sessionUri = validSession.sessionUri
            var offset = 0L
            var needsFreshStatusQuery = persisted != null && persisted.sessionUri == sessionUri
            var transientAttempt = 0
            var restartRequested = false

            while (offset < fileSize) {
                val loopGate = checkEnvironmentGate(context, force)
                if (loopGate != null) {
                    throw DriveRetryableOffloadException(loopGate)
                }

                if (needsFreshStatusQuery) {
                    val statusResult = queryResumableUploadStatus(
                        context = context,
                        credential = credential,
                        initialToken = token,
                        sessionUri = sessionUri,
                        totalSize = fileSize
                    ) { refreshed -> token = refreshed }

                    when (statusResult) {
                        is UploadStepResult.Incomplete -> {
                            offset = statusResult.nextOffset
                            dao.updateDvrDriveUploadSessionOffset(localPath, offset)
                            needsFreshStatusQuery = false
                        }
                        is UploadStepResult.Completed -> {
                            dao.deleteDvrDriveUploadSession(localPath)
                            return verifyRemoteFileGet(drive, statusResult.meta)
                        }
                        is UploadStepResult.RestartSession -> {
                            dao.deleteDvrDriveUploadSession(localPath)
                            restartRequested = true
                            break
                        }
                        is UploadStepResult.Retryable -> {
                            transientAttempt++
                            if (transientAttempt > MAX_TRANSIENT_RETRIES) {
                                throw DriveRetryableOffloadException(statusResult.message)
                            }
                            val waitMs = maxOf(
                                DvrDriveVideoOffloadPolicy.computeBackoffWithJitterMs(transientAttempt - 1),
                                statusResult.retryAfterMs
                            ).coerceAtMost(120_000L)
                            delay(waitMs)
                            continue
                        }
                    }
                }

                if (offset >= fileSize) break

                val chunkRange = DvrDriveVideoOffloadPolicy.computeResumableChunkRange(
                    offset = offset,
                    totalSize = fileSize
                )
                val stepResult = uploadSingleChunk(
                    context = context,
                    credential = credential,
                    initialToken = token,
                    sessionUri = sessionUri,
                    localFile = localFile,
                    mediaType = mediaType,
                    chunkRange = chunkRange
                ) { refreshed -> token = refreshed }

                when (stepResult) {
                    is UploadStepResult.Incomplete -> {
                        val nextOffset = if (stepResult.hasRangeHeader) {
                            stepResult.nextOffset
                        } else {
                            // Strictly query server status if Drive omitted Range on 308
                            needsFreshStatusQuery = true
                            offset
                        }
                        if (!needsFreshStatusQuery) {
                            offset = nextOffset
                            dao.updateDvrDriveUploadSessionOffset(localPath, offset)
                            transientAttempt = 0
                        }
                    }
                    is UploadStepResult.Completed -> {
                        dao.deleteDvrDriveUploadSession(localPath)
                        return verifyRemoteFileGet(drive, stepResult.meta)
                    }
                    is UploadStepResult.RestartSession -> {
                        dao.deleteDvrDriveUploadSession(localPath)
                        restartRequested = true
                        break
                    }
                    is UploadStepResult.Retryable -> {
                        transientAttempt++
                        if (transientAttempt > MAX_TRANSIENT_RETRIES) {
                            throw DriveRetryableOffloadException(stepResult.message)
                        }
                        val waitMs = maxOf(
                            DvrDriveVideoOffloadPolicy.computeBackoffWithJitterMs(transientAttempt - 1),
                            stepResult.retryAfterMs
                        ).coerceAtMost(120_000L)
                        Log.w(TAG, "Transient upload error for ${localFile.name}: ${stepResult.message}; backoff ${waitMs}ms then querying offset")
                        delay(waitMs)
                        needsFreshStatusQuery = true
                    }
                }
            }

            if (restartRequested && sessionRestartCount < MAX_SESSION_RESTARTS) {
                sessionRestartCount++
                continue
            }
            throw DriveFatalOffloadException("Resumable upload did not complete for ${localFile.name}")
        }
    }

    private sealed class UploadStepResult {
        data class Incomplete(val nextOffset: Long, val hasRangeHeader: Boolean) : UploadStepResult()
        data class Completed(val meta: DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta) : UploadStepResult()
        data class Retryable(val message: String, val retryAfterMs: Long = 0L) : UploadStepResult()
        data object RestartSession : UploadStepResult()
    }

    private fun initiateResumableSession(
        context: Context,
        credential: GoogleAccountCredential,
        initialToken: String,
        folderId: String,
        fileName: String,
        mimeType: String,
        fileSize: Long,
        onTokenRefreshed: (String) -> Unit
    ): String {
        val metadataJson = buildJsonObject {
            put("name", fileName)
            put("mimeType", mimeType)
            put("parents", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(folderId)) })
        }.toString()

        var token = initialToken
        var attempt = 0
        var reauthed = false

        while (true) {
            val request = Request.Builder()
                .url(DvrDriveVideoOffloadPolicy.RESUMABLE_UPLOAD_INIT_URL)
                .header("Authorization", "Bearer $token")
                .header("X-Upload-Content-Type", mimeType)
                .header("X-Upload-Content-Length", fileSize.toString())
                .post(metadataJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            try {
                uploadHttpClient.newCall(request).execute().use { response ->
                    val code = response.code
                    val location = response.header("Location")
                    val bodyStr = response.body?.string()
                    if (code in 200..299 && !location.isNullOrBlank()) {
                        return location
                    }
                    val classified = DvrDriveVideoOffloadPolicy.classifyDriveHttpError(code, bodyStr)
                    when (classified.action) {
                        DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.FATAL_STORAGE_QUOTA_EXCEEDED ->
                            throw DriveStorageQuotaExceededException(classified.message ?: QUOTA_ALERT_MESSAGE)
                        DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.REAUTH_REQUIRED -> {
                            if (!reauthed) {
                                reauthed = true
                                token = fetchAccessToken(context, credential, forceRefresh = true, staleToken = token)
                                onTokenRefreshed(token)
                                return@use
                            }
                            throw DriveFatalOffloadException("Drive auth failed (401)")
                        }
                        DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.RETRY_RATE_LIMIT_OR_TRANSIENT -> {
                            attempt++
                            if (attempt > MAX_TRANSIENT_RETRIES) {
                                throw DriveRetryableOffloadException("Drive initiation rate-limited ($code)")
                            }
                            val retryAfterMs = parseRetryAfterMs(response.header("Retry-After"))
                            val waitMs = maxOf(
                                DvrDriveVideoOffloadPolicy.computeBackoffWithJitterMs(attempt - 1),
                                retryAfterMs
                            ).coerceAtMost(120_000L)
                            Thread.sleep(waitMs)
                        }
                        else -> {
                            val detail = classified.message ?: "HTTP $code initiating Drive upload"
                            throw DriveFatalOffloadException(detail)
                        }
                    }
                }
            } catch (e: IOException) {
                if (e is DriveStorageQuotaExceededException || e is DriveRetryableOffloadException || e is DriveFatalOffloadException) {
                    throw e
                }
                attempt++
                if (attempt > MAX_TRANSIENT_RETRIES) {
                    throw DriveRetryableOffloadException("Network error initiating upload: ${e.message}")
                }
                Thread.sleep(DvrDriveVideoOffloadPolicy.computeBackoffWithJitterMs(attempt - 1))
            }
        }
    }

    private fun queryResumableUploadStatus(
        context: Context,
        credential: GoogleAccountCredential,
        initialToken: String,
        sessionUri: String,
        totalSize: Long,
        onTokenRefreshed: (String) -> Unit
    ): UploadStepResult {
        var token = initialToken
        var reauthed = false

        while (true) {
            val request = Request.Builder()
                .url(sessionUri)
                .header("Authorization", "Bearer $token")
                .header("Content-Range", "bytes */$totalSize")
                .put(EMPTY_BODY)
                .build()

            return try {
                val step: UploadStepResult? = uploadHttpClient.newCall(request).execute().use { response ->
                    val code = response.code
                    val rangeHeader = response.header("Range")
                    val retryAfterMs = parseRetryAfterMs(response.header("Retry-After"))
                    val bodyStr = response.body?.string()

                    when {
                        code == 308 -> {
                            val nextOffset = DvrDriveVideoOffloadPolicy.parseRangeHeaderNextOffset(rangeHeader, totalSize)
                            UploadStepResult.Incomplete(nextOffset = nextOffset, hasRangeHeader = !rangeHeader.isNullOrBlank())
                        }
                        code == 200 || code == 201 -> {
                            val meta = DvrDriveVideoOffloadPolicy.parseRemoteDriveMetaJson(bodyStr)
                                ?: throw DriveFatalOffloadException("Missing Drive metadata on completed upload")
                            UploadStepResult.Completed(meta)
                        }
                        else -> {
                            val classified = DvrDriveVideoOffloadPolicy.classifyDriveHttpError(code, bodyStr)
                            when (classified.action) {
                                DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.FATAL_STORAGE_QUOTA_EXCEEDED ->
                                    throw DriveStorageQuotaExceededException(classified.message ?: QUOTA_ALERT_MESSAGE)
                                DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.RESTART_SESSION ->
                                    UploadStepResult.RestartSession
                                DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.REAUTH_REQUIRED -> {
                                    if (!reauthed) {
                                        reauthed = true
                                        token = fetchAccessToken(context, credential, forceRefresh = true, staleToken = token)
                                        onTokenRefreshed(token)
                                        null
                                    } else {
                                        throw DriveFatalOffloadException("Drive auth failed (401)")
                                    }
                                }
                                DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.RETRY_RATE_LIMIT_OR_TRANSIENT ->
                                    UploadStepResult.Retryable(
                                        message = "Drive status query throttled ($code)",
                                        retryAfterMs = retryAfterMs
                                    )
                                DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.FATAL_ABORT ->
                                    throw DriveFatalOffloadException(classified.message ?: "Drive status error ($code)")
                            }
                        }
                    }
                }
                step ?: continue
            } catch (e: IOException) {
                if (e is DriveStorageQuotaExceededException || e is DriveRetryableOffloadException || e is DriveFatalOffloadException) {
                    throw e
                }
                UploadStepResult.Retryable(message = "Network error querying upload status: ${e.message}")
            }
        }
    }

    private fun uploadSingleChunk(
        context: Context,
        credential: GoogleAccountCredential,
        initialToken: String,
        sessionUri: String,
        localFile: File,
        mediaType: MediaType?,
        chunkRange: DvrDriveVideoOffloadPolicy.ResumableChunkRange,
        onTokenRefreshed: (String) -> Unit
    ): UploadStepResult {
        var token = initialToken
        var reauthed = false

        while (true) {
            val body = RandomAccessFileChunkRequestBody(
                file = localFile,
                offset = chunkRange.startByte,
                length = chunkRange.lengthBytes,
                mediaType = mediaType
            )
            val request = Request.Builder()
                .url(sessionUri)
                .header("Authorization", "Bearer $token")
                .header("Content-Range", chunkRange.toContentRangeHeader())
                .put(body)
                .build()

            return try {
                val step: UploadStepResult? = uploadHttpClient.newCall(request).execute().use { response ->
                    val code = response.code
                    val rangeHeader = response.header("Range")
                    val retryAfterMs = parseRetryAfterMs(response.header("Retry-After"))
                    val bodyStr = response.body?.string()

                    when {
                        code == 308 -> {
                            val nextOffset = DvrDriveVideoOffloadPolicy.parseRangeHeaderNextOffset(
                                rangeHeader = rangeHeader,
                                totalSize = chunkRange.totalSize
                            )
                            UploadStepResult.Incomplete(nextOffset = nextOffset, hasRangeHeader = !rangeHeader.isNullOrBlank())
                        }
                        code == 200 || code == 201 -> {
                            val meta = DvrDriveVideoOffloadPolicy.parseRemoteDriveMetaJson(bodyStr)
                                ?: throw DriveFatalOffloadException("Missing Drive metadata on upload completion")
                            UploadStepResult.Completed(meta)
                        }
                        else -> {
                            val classified = DvrDriveVideoOffloadPolicy.classifyDriveHttpError(code, bodyStr)
                            when (classified.action) {
                                DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.FATAL_STORAGE_QUOTA_EXCEEDED ->
                                    throw DriveStorageQuotaExceededException(classified.message ?: QUOTA_ALERT_MESSAGE)
                                DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.RESTART_SESSION ->
                                    UploadStepResult.RestartSession
                                DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.REAUTH_REQUIRED -> {
                                    if (!reauthed) {
                                        reauthed = true
                                        token = fetchAccessToken(context, credential, forceRefresh = true, staleToken = token)
                                        onTokenRefreshed(token)
                                        null
                                    } else {
                                        throw DriveFatalOffloadException("Drive auth failed (401)")
                                    }
                                }
                                DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.RETRY_RATE_LIMIT_OR_TRANSIENT ->
                                    UploadStepResult.Retryable(
                                        message = "Drive upload throttled ($code)",
                                        retryAfterMs = retryAfterMs
                                    )
                                DvrDriveVideoOffloadPolicy.DriveUploadErrorAction.FATAL_ABORT ->
                                    throw DriveFatalOffloadException(classified.message ?: "Drive upload error ($code)")
                            }
                        }
                    }
                }
                step ?: continue
            } catch (e: IOException) {
                if (e is DriveStorageQuotaExceededException || e is DriveRetryableOffloadException || e is DriveFatalOffloadException) {
                    throw e
                }
                UploadStepResult.Retryable(message = "Chunk upload interrupted: ${e.message}")
            }
        }
    }

    private fun verifyRemoteFileGet(
        drive: Drive,
        initialMeta: DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta
    ): DvrDriveVideoOffloadPolicy.RemoteDriveUploadMeta {
        val fileId = initialMeta.fileId?.takeIf { it.isNotBlank() } ?: return initialMeta
        return runCatching {
            drive.files()
                .get(fileId)
                .setFields(DvrDriveVideoOffloadPolicy.DRIVE_UPLOAD_FIELDS)
                .execute()
                .toRemoteMeta()
        }.getOrElse { err ->
            Log.w(TAG, "files.get verification failed for $fileId; failing closed if hashes missing", err)
            initialMeta
        }
    }

    private fun fetchAccessToken(
        context: Context,
        credential: GoogleAccountCredential,
        forceRefresh: Boolean,
        staleToken: String? = null
    ): String {
        if (forceRefresh && !staleToken.isNullOrBlank()) {
            runCatching { GoogleAuthUtil.clearToken(context, staleToken) }
        }
        return credential.token
    }

    private fun parseRetryAfterMs(headerValue: String?): Long {
        val seconds = headerValue?.trim()?.toLongOrNull() ?: return 0L
        return (seconds.coerceAtLeast(0L) * 1_000L).coerceAtMost(120_000L)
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
