package com.motogeek.telemetry.domain.routing

import android.content.Context
import com.motogeek.telemetry.domain.poi.CachedPoiDto
import com.motogeek.telemetry.domain.poi.PoiResultItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

@Serializable
data class EnrichedRoutePoiCachePayload(
    val routeId: String? = null,
    val updatedAtMs: Long = 0L,
    val items: List<CachedPoiDto> = emptyList()
)

/**
 * Atomic file-backed cache for enriched corridor POIs along the active previewed route.
 * Persisted to `enriched_route_pois.json` so inspecting POIs or resuming preview restores
 * discovered corridor spots instantly.
 */
class EnrichedRoutePoiCache(
    private val cacheDir: File
) {
    constructor(context: Context) : this(context.applicationContext.filesDir)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val ioLock = Any()
    private val targetFile: File
        get() = File(cacheDir, CACHE_FILE_NAME)

    fun save(routeId: String?, pois: List<PoiResultItem>) {
        synchronized(ioLock) {
            val tmp = File(cacheDir, "${CACHE_FILE_NAME}.tmp")
            try {
                if (!cacheDir.exists()) {
                    cacheDir.mkdirs()
                }
                val dtos = pois
                    .asSequence()
                    .filter { it.canPlotOnOsmMap && it.latitude.isFinite() && it.longitude.isFinite() }
                    .map { CachedPoiDto.from(it) }
                    .toList()
                val payload = EnrichedRoutePoiCachePayload(
                    routeId = routeId,
                    updatedAtMs = System.currentTimeMillis(),
                    items = dtos
                )
                val encoded = json.encodeToString(payload)
                if (tmp.exists()) {
                    tmp.delete()
                }
                FileOutputStream(tmp).use { fos ->
                    fos.write(encoded.toByteArray(Charsets.UTF_8))
                    fos.flush()
                    fos.fd.sync()
                }
                val dest = targetFile
                if (!tmp.renameTo(dest)) {
                    if (dest.exists()) {
                        dest.delete()
                    }
                    tmp.renameTo(dest)
                }
                Unit
            } catch (_: Throwable) {
                runCatching { tmp.delete() }
                Unit
            } finally {
                if (tmp.exists()) {
                    runCatching { tmp.delete() }
                }
            }
        }
    }

    fun load(): List<PoiResultItem> {
        synchronized(ioLock) {
            val file = targetFile
            if (!file.exists() || !file.isFile || file.length() <= 0L) {
                return emptyList()
            }
            return try {
                val raw = file.readText(Charsets.UTF_8)
                if (raw.isBlank()) return emptyList()
                val payload = json.decodeFromString<EnrichedRoutePoiCachePayload>(raw)
                payload.items
                    .asSequence()
                    .map { it.toPoiResultItem() }
                    .filter { it.canPlotOnOsmMap && it.latitude.isFinite() && it.longitude.isFinite() }
                    .toList()
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }

    fun clear() {
        synchronized(ioLock) {
            runCatching {
                val dest = targetFile
                if (dest.exists()) {
                    dest.delete()
                }
                val tmp = File(cacheDir, "${CACHE_FILE_NAME}.tmp")
                if (tmp.exists()) {
                    tmp.delete()
                }
            }
        }
    }

    companion object {
        private const val CACHE_FILE_NAME = "enriched_route_pois.json"
    }
}
