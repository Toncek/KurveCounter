package com.motogeek.telemetry.domain.maps

import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

data class ResumableDownloadResult(
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val resumedFromBytes: Long
)

/**
 * Streams large archives into a `.part` file with HTTP Range/If-Range resume support
 * and a `.meta` JSON sidecar, preserving partial downloads across transient network
 * errors or cancellations.
 */
object ResumableFileDownloader {

    private const val BUFFER_SIZE_BYTES = 64 * 1024
    private const val PROGRESS_THROTTLE_NS = 180_000_000L
    private const val DEFAULT_CONNECT_TIMEOUT_MS = 30_000L
    private const val DEFAULT_READ_TIMEOUT_MS = 180_000L
    private const val MAX_CALL_TIMEOUT_MS = 6L * 60L * 60L * 1000L
    private val metaJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    private data class DownloadMeta(
        val url: String = "",
        val etag: String = "",
        val lastModified: String = "",
        val totalBytes: Long = -1L
    )

    fun metaFileFor(partFile: File): File = File("${partFile.absolutePath}.meta")

    internal fun parseContentRangeTotal(contentRange: String?): Long {
        val raw = contentRange?.trim() ?: return -1L
        if (!raw.startsWith("bytes", ignoreCase = true)) return -1L
        val slashIdx = raw.lastIndexOf('/')
        if (slashIdx < 0 || slashIdx == raw.lastIndex) return -1L
        val totalPart = raw.substring(slashIdx + 1).trim()
        return totalPart.toLongOrNull()?.takeIf { it > 0L } ?: -1L
    }

    fun deletePartialAndMeta(partFile: File) {
        try {
            if (partFile.exists()) {
                partFile.delete()
            }
        } catch (_: Exception) {
        }
        try {
            val metaFile = metaFileFor(partFile)
            if (metaFile.exists()) {
                metaFile.delete()
            }
        } catch (_: Exception) {
        }
    }

    suspend fun downloadWithResume(
        httpClient: OkHttpClient,
        url: String,
        partFile: File,
        userAgent: String = "KurveCounter-Android/1.0",
        forceRedownload: Boolean = false,
        maxBytes: Long = Long.MAX_VALUE,
        expectedHeaderMagic: String? = null,
        registerCall: ((Call) -> Unit)? = null,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): ResumableDownloadResult {
        partFile.parentFile?.mkdirs()

        if (forceRedownload) {
            deletePartialAndMeta(partFile)
        }

        val metaFile = metaFileFor(partFile)
        var meta = readMeta(metaFile)

        if (partFile.exists() && partFile.length() > 0L) {
            val urlMismatch = meta != null && meta.url != url
            val magicMismatch = expectedHeaderMagic != null && !hasExpectedMagic(partFile, expectedHeaderMagic)
            if (urlMismatch || magicMismatch) {
                deletePartialAndMeta(partFile)
                meta = null
            }
        }

        val existingBytes = if (partFile.exists() && partFile.length() > 0L) partFile.length() else 0L
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)

        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
            val ifRange = meta?.etag?.takeIf { it.isNotBlank() }
                ?: meta?.lastModified?.takeIf { it.isNotBlank() }
            if (ifRange != null) {
                reqBuilder.header("If-Range", ifRange)
            }
        }

        val effectiveClient = if (
            httpClient.callTimeoutMillis <= 0 ||
            httpClient.connectTimeoutMillis <= 0 ||
            httpClient.readTimeoutMillis <= 0
        ) {
            httpClient.newBuilder().apply {
                if (httpClient.connectTimeoutMillis <= 0) {
                    connectTimeout(DEFAULT_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                }
                if (httpClient.readTimeoutMillis <= 0) {
                    readTimeout(DEFAULT_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                }
                if (httpClient.callTimeoutMillis <= 0) {
                    callTimeout(MAX_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                }
            }.build()
        } else {
            httpClient
        }

        val call = effectiveClient.newCall(reqBuilder.build())
        registerCall?.invoke(call)

        var retryFromScratch = false
        var completedResult: ResumableDownloadResult? = null
        val completionHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                call.cancel()
            }
        }

        try {
            currentCoroutineContext().ensureActive()
            call.execute().use { resp ->
                if (resp.code == 416) {
                    val total = parseContentRangeTotal(resp.header("Content-Range"))
                    if (total > 0L && existingBytes == total) {
                        try {
                            metaFile.delete()
                        } catch (_: Exception) {
                        }
                        onProgress(existingBytes, total)
                        completedResult = ResumableDownloadResult(
                            bytesDownloaded = existingBytes,
                            totalBytes = total,
                            resumedFromBytes = existingBytes
                        )
                        return@use
                    }
                    deletePartialAndMeta(partFile)
                    if (!forceRedownload) {
                        retryFromScratch = true
                        return@use
                    }
                    throw IllegalStateException("HTTP 416 (${resp.message.ifBlank { "Range Not Satisfiable" }})")
                }

                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code} (${resp.message.ifBlank { "download failed" }})")
                }

                if (resp.code == 206) {
                    val contentRange = resp.header("Content-Range")?.trim()
                    if (contentRange == null || !contentRange.startsWith("bytes $existingBytes-", ignoreCase = true)) {
                        deletePartialAndMeta(partFile)
                        if (!forceRedownload) {
                            retryFromScratch = true
                            return@use
                        }
                        throw IllegalStateException("Invalid Content-Range '$contentRange' for offset $existingBytes")
                    }
                }

                val body = resp.body ?: throw IllegalStateException("Empty HTTP response body")
                val isAppend = resp.code == 206 && existingBytes > 0L
                val bodyLen = body.contentLength()
                val totalBytes = if (isAppend) {
                    val rangeTotal = parseContentRangeTotal(resp.header("Content-Range"))
                    if (rangeTotal > 0L) {
                        rangeTotal
                    } else if (bodyLen > 0L) {
                        existingBytes + bodyLen
                    } else {
                        -1L
                    }
                } else {
                    bodyLen
                }

                if (totalBytes > maxBytes) {
                    throw IllegalStateException("Archive too large (${totalBytes / (1024 * 1024)} MB)")
                }

                writeMeta(
                    metaFile = metaFile,
                    meta = DownloadMeta(
                        url = url,
                        etag = resp.header("ETag").orEmpty(),
                        lastModified = resp.header("Last-Modified").orEmpty(),
                        totalBytes = totalBytes
                    )
                )

                val expectedMagicBytes = expectedHeaderMagic
                    ?.takeIf { it.isNotEmpty() }
                    ?.toByteArray(Charsets.US_ASCII)
                var magicVerified = isAppend || expectedMagicBytes == null
                val pendingMagicBuffer = if (!magicVerified) ByteArrayOutputStream(expectedMagicBytes!!.size) else null

                var downloaded = if (isAppend) existingBytes else 0L
                var lastProgressNs = 0L

                body.byteStream().use { input ->
                    val buffer = ByteArray(BUFFER_SIZE_BYTES)
                    FileOutputStream(partFile, isAppend).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            if (read == 0) continue

                            if (!magicVerified && expectedMagicBytes != null && pendingMagicBuffer != null) {
                                pendingMagicBuffer.write(buffer, 0, read)
                                if (pendingMagicBuffer.size() >= expectedMagicBytes.size) {
                                    val headerBytes = pendingMagicBuffer.toByteArray()
                                    val matches = headerBytes.copyOfRange(0, expectedMagicBytes.size)
                                        .contentEquals(expectedMagicBytes)
                                    if (!matches) {
                                        output.close()
                                        deletePartialAndMeta(partFile)
                                        throw IllegalStateException("Remote file is not a valid $expectedHeaderMagic archive")
                                    }
                                    magicVerified = true
                                    output.write(headerBytes)
                                    downloaded += headerBytes.size
                                }
                            } else {
                                output.write(buffer, 0, read)
                                downloaded += read
                            }

                            val nowNs = System.nanoTime()
                            if (lastProgressNs == 0L || nowNs - lastProgressNs >= PROGRESS_THROTTLE_NS) {
                                lastProgressNs = nowNs
                                onProgress(downloaded, totalBytes)
                            }
                        }

                        if (!magicVerified) {
                            output.close()
                            deletePartialAndMeta(partFile)
                            throw IllegalStateException("Remote file is not a valid $expectedHeaderMagic archive")
                        }
                        output.flush()
                    }
                }

                onProgress(downloaded, totalBytes)
                try {
                    metaFile.delete()
                } catch (_: Exception) {
                }

                completedResult = ResumableDownloadResult(
                    bytesDownloaded = downloaded,
                    totalBytes = if (totalBytes > 0L) totalBytes else downloaded,
                    resumedFromBytes = if (isAppend) existingBytes else 0L
                )
            }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            completionHandle?.dispose()
        }

        if (retryFromScratch) {
            return downloadWithResume(
                httpClient = effectiveClient,
                url = url,
                partFile = partFile,
                userAgent = userAgent,
                forceRedownload = true,
                maxBytes = maxBytes,
                expectedHeaderMagic = expectedHeaderMagic,
                registerCall = registerCall,
                onProgress = onProgress
            )
        }

        return completedResult ?: throw IllegalStateException("Download failed without result")
    }

    private fun readMeta(metaFile: File): DownloadMeta? {
        if (!metaFile.exists()) return null
        return try {
            metaJson.decodeFromString<DownloadMeta>(metaFile.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    private fun writeMeta(metaFile: File, meta: DownloadMeta) {
        try {
            metaFile.writeText(metaJson.encodeToString(meta), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    private fun hasExpectedMagic(file: File, expectedMagic: String): Boolean {
        val expected = expectedMagic.toByteArray(Charsets.US_ASCII)
        if (expected.isEmpty()) return true
        if (!file.exists() || file.length() < expected.size) return false
        return try {
            FileInputStream(file).use { fis ->
                val buf = ByteArray(expected.size)
                var offset = 0
                while (offset < buf.size) {
                    val read = fis.read(buf, offset, buf.size - offset)
                    if (read <= 0) break
                    offset += read
                }
                offset == expected.size && buf.contentEquals(expected)
            }
        } catch (_: Exception) {
            false
        }
    }
}
