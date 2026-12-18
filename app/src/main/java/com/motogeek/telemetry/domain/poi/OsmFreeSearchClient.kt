package com.motogeek.telemetry.domain.poi

import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.PreferredRoadHelper
import com.motogeek.telemetry.domain.routing.PreferredRoadSegment
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToLong

enum class OsmPoiCategory(
    val code: String,
    val labelEn: String,
    val labelSk: String,
    val labelTh: String,
    val overpassTagKey: String,
    val overpassTagValue: String,
    val fallbackQuery: String
) {
    FUEL("FUEL", "Fuel", "Palivo", "ปั๊มน้ำมัน", "amenity", "fuel", "fuel"),
    CAFE("CAFE", "Coffee / Cafe", "Káva", "กาแฟ / คาเฟ่", "amenity", "cafe", "cafe"),
    RESTAURANT("RESTAURANT", "Food", "Jedlo", "อาหาร", "amenity", "restaurant", "restaurant"),
    HOTEL("HOTEL", "Hotel", "Hotel", "โรงแรม", "tourism", "hotel", "hotel"),
    VIEWPOINT("VIEWPOINT", "Viewpoint", "Vyhliadka", "จุดชมวิว", "tourism", "viewpoint", "viewpoint"),
    SIGHTS("SIGHTS", "Sights & Monuments", "Pamiatky", "สถานที่ท่องเที่ยว", "tourism", "attraction", "attraction"),
    MOTO_SHOP("MOTO_SHOP", "Shop", "Moto/Servis", "ร้านมอเตอร์ไซค์", "shop", "motorcycle", "motorcycle"),
    PARKING("PARKING", "Parking", "Parkovanie", "ที่จอดรถ", "amenity", "parking", "parking"),
    HOSPITAL("HOSPITAL", "Medical", "Nemocnica", "โรงพยาบาล", "amenity", "hospital", "hospital");

    fun label(appLang: AppLang): String = appLang.pick(labelEn, labelSk, labelTh)

    fun label(isSk: Boolean): String = label(if (isSk) AppLang.SK else AppLang.EN)

    /**
     * Broad, accurate Overpass tag selectors for each category (covers cafe + coffee shop + cuisine,
     * hotel/motel/guest_house/resort/hostel, restaurant/fast_food/food_court, etc.).
     */
    fun overpassTagFilters(): List<String> = when (this) {
        FUEL -> listOf("""["amenity"="fuel"]""")
        CAFE -> listOf(
            """["amenity"="cafe"]""",
            """["shop"="coffee"]""",
            """["cuisine"~"coffee",i]"""
        )
        RESTAURANT -> listOf("""["amenity"~"^(restaurant|fast_food|food_court)$"]""")
        HOTEL -> listOf("""["tourism"~"^(hotel|motel|guest_house|resort|hostel)$"]""")
        VIEWPOINT -> listOf("""["tourism"="viewpoint"]""")
        SIGHTS -> listOf(
            """["tourism"~"^(attraction|museum|gallery|artwork|theme_park)$"]""",
            """["historic"~"^(monument|memorial|castle|ruins|archaeological_site|fort|palace|tower|heritage)$"]""",
            """["amenity"="place_of_worship"]""",
            """["natural"~"^(waterfall|cave_entrance|hot_spring)$"]"""
        )
        MOTO_SHOP -> listOf(
            """["shop"~"^(motorcycle|motorcycle_repair)$"]""",
            """["craft"="motorcycle_repair"]"""
        )
        PARKING -> listOf("""["amenity"="parking"]""")
        HOSPITAL -> listOf("""["amenity"~"^(hospital|clinic|pharmacy)$"]""")
    }

    internal fun matchesOverpassTags(tags: JsonObject): Boolean {
        fun tag(key: String): String? =
            runCatching { tags[key]?.jsonPrimitive?.content?.trim()?.lowercase(Locale.ROOT) }.getOrNull()

        val amenity = tag("amenity")
        val shop = tag("shop")
        val tourism = tag("tourism")
        val cuisine = tag("cuisine")
        val craft = tag("craft")
        val historic = tag("historic")
        val natural = tag("natural")
        return when (this) {
            FUEL -> amenity == "fuel"
            CAFE -> amenity == "cafe" || shop == "coffee" || (cuisine?.contains("coffee") == true)
            RESTAURANT -> amenity == "restaurant" || amenity == "fast_food" || amenity == "food_court"
            HOTEL -> tourism == "hotel" || tourism == "motel" || tourism == "guest_house" ||
                tourism == "resort" || tourism == "hostel"
            VIEWPOINT -> tourism == "viewpoint"
            SIGHTS -> tourism in SIGHTS_TOURISM_TAGS ||
                historic in SIGHTS_HISTORIC_TAGS ||
                amenity == "place_of_worship" ||
                natural in SIGHTS_NATURAL_TAGS
            MOTO_SHOP -> shop == "motorcycle" || shop == "motorcycle_repair" || craft == "motorcycle_repair"
            PARKING -> amenity == "parking"
            HOSPITAL -> amenity == "hospital" || amenity == "clinic" || amenity == "pharmacy"
        }
    }

    private companion object {
        val SIGHTS_TOURISM_TAGS = setOf("attraction", "museum", "gallery", "artwork", "theme_park")
        val SIGHTS_HISTORIC_TAGS = setOf(
            "monument", "memorial", "castle", "ruins", "archaeological_site", "fort", "palace", "tower", "heritage"
        )
        val SIGHTS_NATURAL_TAGS = setOf("waterfall", "cave_entrance", "hot_spring")
    }
}

@Serializable
data class CachedPoiDto(
    val id: String,
    val name: String,
    val category: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
    val sourceName: String = PoiLayerSource.OSM_FREE_SEARCH.name,
    val localName: String = name,
    val englishName: String? = null,
    val openingHours: String? = null,
    val phone: String? = null,
    val website: String? = null,
    val cuisine: String? = null,
    val description: String? = null,
    val photoUrl: String? = null,
    val wikipediaTag: String? = null,
    val rating: Double? = null,
    val userRatingCount: Int? = null
) {
    fun toPoiResultItem(): PoiResultItem {
        val source = runCatching { PoiLayerSource.valueOf(sourceName) }
            .getOrDefault(PoiLayerSource.OSM_FREE_SEARCH)
        return PoiResultItem(
            id = id,
            name = name,
            category = category,
            address = address,
            latitude = latitude,
            longitude = longitude,
            source = source,
            rating = rating,
            userRatingCount = userRatingCount,
            localName = localName,
            englishName = englishName,
            openingHours = openingHours,
            phone = phone,
            website = website,
            cuisine = cuisine,
            description = description,
            photoUrl = photoUrl,
            wikipediaTag = wikipediaTag
        )
    }

    companion object {
        fun from(item: PoiResultItem): CachedPoiDto = CachedPoiDto(
            id = item.id,
            name = item.name,
            category = item.category,
            address = item.address,
            latitude = item.latitude,
            longitude = item.longitude,
            sourceName = item.source.name,
            localName = item.localName,
            englishName = item.englishName,
            openingHours = item.openingHours,
            phone = item.phone,
            website = item.website,
            cuisine = item.cuisine,
            description = item.description,
            photoUrl = item.photoUrl,
            wikipediaTag = item.wikipediaTag,
            rating = item.rating,
            userRatingCount = item.userRatingCount
        )
    }
}

@Serializable
data class CachedCategoryBucketDto(
    val key: String,
    val categoryCode: String,
    val centerLat: Double,
    val centerLon: Double,
    val radiusMeters: Int,
    val timestampMs: Long,
    val items: List<CachedPoiDto>,
    val isDownloadedArea: Boolean = false
)

@Serializable
data class PoiDiskCacheEnvelopeDto(
    val version: Int = 1,
    val buckets: List<CachedCategoryBucketDto> = emptyList()
)

data class PoiDiskCacheStats(
    val usedBytes: Long,
    val maxBytes: Long,
    val tileCount: Int,
    val cachedPoiCount: Int
)

data class PoiCategoryCacheStat(
    val category: OsmPoiCategory,
    val poiCount: Int,
    val approxBytes: Long
)

data class PoiAreaDownloadSummary(
    val totalPoisCached: Int,
    val categoriesFetched: Int,
    val diskUsedBytes: Long,
    val rawCollectedCount: Int = totalPoisCached,
    val duplicatesRemovedCount: Int = 0,
    val sourcesUsed: List<String> = emptyList()
)

/**
 * Injectable offline POI provider implemented by Mapsforge `.map` reader so nearby and along-route
 * POIs are extracted instantly from local offline maps without network calls.
 */
interface OfflineMapPoiProvider {
    suspend fun searchNearby(
        category: OsmPoiCategory?,
        query: String?,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int = 5_000,
        limit: Int = 25
    ): List<PoiResultItem>

    suspend fun searchAlongRoute(
        category: OsmPoiCategory?,
        query: String?,
        routePolyline: List<RoutePoint>,
        userLat: Double,
        userLon: Double,
        corridorMeters: Int = 1_200,
        maxAheadKm: Double = 35.0,
        limit: Int = 25
    ): List<PoiResultItem>

    suspend fun extractAllLocalMapsInRadius(
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        categories: Set<OsmPoiCategory>
    ): Map<OsmPoiCategory, List<PoiResultItem>> {
        if (categories.isEmpty()) return emptyMap()
        val out = LinkedHashMap<OsmPoiCategory, List<PoiResultItem>>(categories.size)
        for (cat in categories) {
            val items = searchNearby(
                category = cat,
                query = null,
                centerLat = centerLat,
                centerLon = centerLon,
                radiusMeters = radiusMeters,
                limit = 200
            )
            if (items.isNotEmpty()) {
                out[cat] = items
            }
        }
        return out
    }
}

/**
 * Zero-API-key global OSM place search, reverse geocoding, and multi-source POI engine:
 * - Offline Mapsforge `.map` extraction first via [offlinePoiProvider] (instant, zero network).
 * - Multi-mirror progressive-radius Overpass API (`2.5 km -> 8 km -> 20 km`) so close POIs are never
 *   buried behind distant arbitrary OSM IDs.
 * - Bounded Nominatim (`namedetails=1&bounded=1&viewbox=...`) + Photon fallback.
 * - Active-navigation corridor search (`searchAlongRouteCorridor`) sampling ahead along the current road.
 * - Extracts BOTH local name and English name (`name:en` / `int_name` / `name:latin`) + exact distance/detour.
 * All results are OSM/ODbL (`OSM_FREE_SEARCH` / `OFFLINE_MAPSFORGE_POI`) and legal to plot on MapLibre.
 */
class OsmFreeSearchClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build(),
    @Volatile var offlinePoiProvider: OfflineMapPoiProvider? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val cacheFile: File? = null,
    private val cacheDir: File? = null
) {
    private val effectiveCacheDir: File? =
        cacheDir ?: cacheFile?.absoluteFile?.parentFile?.let { File(it, "poi_cache_tiles") }

    @Volatile
    var isOnlineAllowedProvider: () -> Boolean = { true }

    @Volatile
    var countryCodeResolver: ((Double, Double) -> String?)? = null

    @Volatile
    private var maxCacheBytes: Long = DEFAULT_DISK_CACHE_MB.toLong() * 1024L * 1024L

    private sealed class PoiCacheEntry {
        abstract val timestampMs: Long
        abstract val ttlMs: Long
        fun isExpired(nowMs: Long): Boolean = (nowMs - timestampMs) >= ttlMs
    }

    private data class CategoryCacheEntry(
        val category: OsmPoiCategory,
        val centerLat: Double,
        val centerLon: Double,
        val radiusMeters: Int,
        val items: List<PoiResultItem>,
        override val timestampMs: Long,
        val isDownloadedArea: Boolean = false,
        override val ttlMs: Long = ttlForCategory(category, isDownloadedArea)
    ) : PoiCacheEntry()

    private data class PlacesCacheEntry(
        val normalizedQuery: String,
        val nearLat: Double?,
        val nearLon: Double?,
        val radiusMeters: Int,
        val items: List<PoiResultItem>,
        override val timestampMs: Long,
        override val ttlMs: Long = DEFAULT_CACHE_TTL_MS
    ) : PoiCacheEntry()

    private data class CorridorCacheEntry(
        val items: List<PoiResultItem>,
        override val timestampMs: Long,
        override val ttlMs: Long = CORRIDOR_CACHE_TTL_MS
    ) : PoiCacheEntry()

    private data class ReverseCacheEntry(
        val label: String,
        override val timestampMs: Long,
        override val ttlMs: Long = REVERSE_CACHE_TTL_MS
    ) : PoiCacheEntry()

    private val cacheLock = Any()
    private val diskWriteLock = Any()
    private val prefetchLock = Any()
    private val inFlightPrefetchCoords = mutableListOf<Pair<Double, Double>>()

    private suspend fun <T> withNominatimThrottle(block: () -> T): T = nominatimMutex.withLock {
        val last = lastNominatimCallMs
        if (last != Long.MIN_VALUE) {
            val elapsed = monotonicNowMs() - last
            if (elapsed in 0 until NOMINATIM_MIN_INTERVAL_MS) {
                delay(NOMINATIM_MIN_INTERVAL_MS - elapsed)
            }
        }
        try {
            block()
        } finally {
            lastNominatimCallMs = monotonicNowMs()
        }
    }

    private suspend fun <T> withPhotonThrottle(block: () -> T): T = photonSemaphore.withPermit {
        photonPaceMutex.withLock {
            val last = lastPhotonCallMs
            if (last != Long.MIN_VALUE) {
                val elapsed = monotonicNowMs() - last
                if (elapsed in 0 until PHOTON_MIN_INTERVAL_MS) {
                    delay(PHOTON_MIN_INTERVAL_MS - elapsed)
                }
            }
            lastPhotonCallMs = monotonicNowMs()
        }
        block()
    }
    private val cache = object : LinkedHashMap<String, PoiCacheEntry>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PoiCacheEntry>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    init {
        loadDiskCache()
    }

    fun setMaxCacheSizeMb(maxMb: Int) {
        val clamped = maxMb.coerceIn(MIN_DISK_CACHE_MB, MAX_DISK_CACHE_MB)
        maxCacheBytes = clamped.toLong() * 1024L * 1024L
        evictDiskCacheIfNeeded()
    }

    fun getDiskCacheStats(): PoiDiskCacheStats {
        val dir = effectiveCacheDir ?: return PoiDiskCacheStats(
            usedBytes = 0L,
            maxBytes = maxCacheBytes,
            tileCount = 0,
            cachedPoiCount = 0
        )
        return synchronized(diskWriteLock) {
            val files = listTileFiles(dir)
            var totalBytes = 0L
            var totalPois = 0
            for (file in files) {
                totalBytes += file.length()
                totalPois += parseTileMeta(file.name)?.itemCount ?: 0
            }
            PoiDiskCacheStats(
                usedBytes = totalBytes,
                maxBytes = maxCacheBytes,
                tileCount = files.size,
                cachedPoiCount = totalPois
            )
        }
    }

    fun clearDiskCache() {
        clearCache()
    }

    /**
     * Scans disk tile files in `cacheDir` (or the in-memory cache when no disk directory is configured)
     * and returns per-category unique POI counts and approximate byte sizes for categories with cached POIs.
     */
    fun getPerCategoryCacheStats(): List<PoiCategoryCacheStat> {
        val idsByCategory = LinkedHashMap<OsmPoiCategory, MutableSet<String>>()
        val bytesByCategory = LinkedHashMap<OsmPoiCategory, Long>()

        fun recordBucket(category: OsmPoiCategory, items: List<CachedPoiDto>, approxBytes: Long) {
            if (items.isEmpty()) return
            val idSet = idsByCategory.getOrPut(category) { LinkedHashSet() }
            for (item in items) {
                idSet.add(item.id.ifBlank { "${item.latitude}_${item.longitude}" })
            }
            bytesByCategory[category] = (bytesByCategory[category] ?: 0L) + approxBytes.coerceAtLeast(0L)
        }

        val dir = effectiveCacheDir
        if (dir != null) {
            synchronized(diskWriteLock) {
                if (dir.exists() && dir.isDirectory) {
                    for (file in listTileFiles(dir)) {
                        val raw = runCatching { file.readText() }.getOrNull()?.takeIf { it.isNotBlank() } ?: continue
                        val singleBucket = runCatching { diskJson.decodeFromString<CachedCategoryBucketDto>(raw) }.getOrNull()
                        if (singleBucket != null && singleBucket.categoryCode.isNotBlank()) {
                            val cat = OsmPoiCategory.entries.firstOrNull { it.code == singleBucket.categoryCode }
                            if (cat != null) {
                                recordBucket(cat, singleBucket.items, file.length())
                            }
                            continue
                        }
                        val envelope = runCatching { diskJson.decodeFromString<PoiDiskCacheEnvelopeDto>(raw) }.getOrNull()
                        if (envelope != null && envelope.buckets.isNotEmpty()) {
                            for (bucket in envelope.buckets) {
                                val cat = OsmPoiCategory.entries.firstOrNull { it.code == bucket.categoryCode } ?: continue
                                val bucketBytes = runCatching { diskJson.encodeToString(bucket).length.toLong() }
                                    .getOrDefault(0L)
                                recordBucket(cat, bucket.items, bucketBytes)
                            }
                        }
                    }
                }
            }
        } else {
            val now = clockMs()
            synchronized(cacheLock) {
                for (entry in cache.values) {
                    if (entry is CategoryCacheEntry && !entry.isExpired(now) && entry.items.isNotEmpty()) {
                        val idSet = idsByCategory.getOrPut(entry.category) { LinkedHashSet() }
                        var estBytes = 0L
                        for (item in entry.items) {
                            idSet.add(item.id.ifBlank { "${item.latitude}_${item.longitude}" })
                            estBytes += (item.id.length + item.name.length + item.address.length + item.category.length + 80).toLong()
                        }
                        bytesByCategory[entry.category] = (bytesByCategory[entry.category] ?: 0L) + estBytes
                    }
                }
            }
        }

        return OsmPoiCategory.entries.mapNotNull { cat ->
            val count = idsByCategory[cat]?.size ?: 0
            if (count > 0) {
                PoiCategoryCacheStat(
                    category = cat,
                    poiCount = count,
                    approxBytes = bytesByCategory[cat] ?: 0L
                )
            } else {
                null
            }
        }
    }

    /**
     * Removes all memory cache entries for [category] and deletes or rewrites matching buckets
     * from tile JSON files in `cacheDir` (deleting empty tile files).
     */
    fun clearCategoryFromDiskCache(category: OsmPoiCategory) {
        synchronized(cacheLock) {
            val keysToRemove = cache.entries.mapNotNull { (key, entry) ->
                when {
                    entry is CategoryCacheEntry && entry.category == category -> key
                    entry is CorridorCacheEntry && key.startsWith("corridor:${category.code}:") -> key
                    entry is PlacesCacheEntry && inferCategoryFromQuery(entry.normalizedQuery) == category -> key
                    else -> null
                }
            }
            keysToRemove.forEach { cache.remove(it) }
        }
        val dir = effectiveCacheDir ?: return
        synchronized(diskWriteLock) {
            if (!dir.exists() || !dir.isDirectory) return
            for (file in listTileFiles(dir)) {
                val raw = runCatching { file.readText() }.getOrNull()
                if (raw.isNullOrBlank()) {
                    if (parseTileMeta(file.name)?.category == category) {
                        runCatching { file.delete() }
                    }
                    continue
                }
                val singleBucket = runCatching { diskJson.decodeFromString<CachedCategoryBucketDto>(raw) }.getOrNull()
                if (singleBucket != null && singleBucket.categoryCode.isNotBlank()) {
                    if (singleBucket.categoryCode == category.code) {
                        runCatching { file.delete() }
                    }
                    continue
                }
                val envelope = runCatching { diskJson.decodeFromString<PoiDiskCacheEnvelopeDto>(raw) }.getOrNull()
                if (envelope != null) {
                    val remaining = envelope.buckets.filter { it.categoryCode != category.code }
                    if (remaining.size != envelope.buckets.size) {
                        if (remaining.isEmpty()) {
                            runCatching { file.delete() }
                        } else {
                            runCatching {
                                val updated = envelope.copy(buckets = remaining)
                                val tmp = File(dir, "${file.name}.tmp")
                                tmp.writeText(diskJson.encodeToString(updated))
                                if (!tmp.renameTo(file)) {
                                    file.writeText(tmp.readText())
                                    tmp.delete()
                                }
                            }
                        }
                    }
                } else if (parseTileMeta(file.name)?.category == category) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    fun clearCache() {
        synchronized(cacheLock) {
            cache.clear()
        }
        synchronized(diskWriteLock) {
            runCatching {
                cacheFile?.let { f ->
                    if (f.exists()) f.delete()
                    File(f.parentFile, "${f.name}.tmp").takeIf { it.exists() }?.delete()
                }
                effectiveCacheDir?.let { dir ->
                    if (dir.exists()) {
                        dir.listFiles()?.forEach { it.delete() }
                    }
                }
            }
        }
    }

    internal fun cacheEntryCount(): Int = synchronized(cacheLock) { cache.size }

    internal fun putCategoryCacheForTest(
        category: OsmPoiCategory,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        items: List<PoiResultItem>
    ) {
        if (items.isEmpty()) return
        val key = categoryCacheKey(category, centerLat, centerLon, radiusMeters)
        synchronized(cacheLock) {
            cache[key] = CategoryCacheEntry(
                category = category,
                centerLat = centerLat,
                centerLon = centerLon,
                radiusMeters = radiusMeters,
                items = items,
                timestampMs = clockMs(),
                isDownloadedArea = false,
                ttlMs = ttlForCategory(category, isDownloadedArea = false)
            )
        }
    }

    fun reloadDiskCache() {
        loadDiskCache()
    }

    private fun loadDiskCache() {
        val dir = effectiveCacheDir ?: return
        try {
            if (!dir.exists() || !dir.isDirectory) return
            val recentFiles = synchronized(diskWriteLock) {
                listTileFiles(dir)
                    .sortedByDescending { it.lastModified() }
                    .take(MAX_WARM_LOAD_TILES)
            }
            val now = clockMs()
            for (file in recentFiles) {
                readTileFromDisk(file, now)?.let { (key, entry) ->
                    synchronized(cacheLock) {
                        cache[key] = entry
                    }
                }
            }
        } catch (_: Exception) {
            // Ignore unreadable disk cache directory
        }
    }

    private fun isDiskBucketReadable(
        timestampMs: Long,
        ttl: Long,
        isDownloadedArea: Boolean,
        nowMs: Long,
        onlineAllowed: Boolean
    ): Boolean {
        val ageMs = nowMs - timestampMs
        return ageMs < ttl ||
            (isDownloadedArea && ageMs < DOWNLOADED_AREA_CACHE_TTL_MS) ||
            (!onlineAllowed && ageMs < PERSISTENT_OFFLINE_DISK_TTL_MS)
    }

    private fun readTileFromDisk(
        file: File,
        nowMs: Long,
        onlineAllowed: Boolean = isOnlineAllowedProvider()
    ): Pair<String, CategoryCacheEntry>? {
        return try {
            if (!file.exists() || file.length() <= 0L) return null
            val raw = file.readText()
            if (raw.isBlank()) return null
            val bucket = diskJson.decodeFromString<CachedCategoryBucketDto>(raw)
            val category = OsmPoiCategory.entries.firstOrNull { it.code == bucket.categoryCode } ?: return null
            val ttl = ttlForCategory(category, bucket.isDownloadedArea)
            if (!isDiskBucketReadable(bucket.timestampMs, ttl, bucket.isDownloadedArea, nowMs, onlineAllowed)) {
                if ((nowMs - bucket.timestampMs) >= PERSISTENT_OFFLINE_DISK_TTL_MS) {
                    runCatching { file.delete() }
                }
                return null
            }
            val items = bucket.items.map { it.toPoiResultItem() }
            if (items.isEmpty()) return null
            val entry = CategoryCacheEntry(
                category = category,
                centerLat = bucket.centerLat,
                centerLon = bucket.centerLon,
                radiusMeters = bucket.radiusMeters,
                items = items,
                timestampMs = bucket.timestampMs,
                isDownloadedArea = bucket.isDownloadedArea,
                ttlMs = ttl
            )
            bucket.key to entry
        } catch (_: Exception) {
            null
        }
    }

    private fun saveTileToDisk(key: String, entry: CategoryCacheEntry) {
        val dir = effectiveCacheDir ?: return
        if (entry.items.isEmpty()) return
        val latBucket = (entry.centerLat / SPATIAL_GRID_DEG).roundToLong()
        val lonBucket = (entry.centerLon / SPATIAL_GRID_DEG).roundToLong()
        val radBucket = radiusBucket(entry.radiusMeters)
        val bucketPrefix = "tile_${entry.category.code}_${latBucket}_${lonBucket}_${radBucket}_"
        val targetName = "${bucketPrefix}n${entry.items.size}.json"
        val bucketDto = CachedCategoryBucketDto(
            key = key,
            categoryCode = entry.category.code,
            centerLat = entry.centerLat,
            centerLon = entry.centerLon,
            radiusMeters = entry.radiusMeters,
            timestampMs = entry.timestampMs,
            items = entry.items.map { CachedPoiDto.from(it) },
            isDownloadedArea = entry.isDownloadedArea
        )
        synchronized(diskWriteLock) {
            try {
                dir.mkdirs()
                dir.listFiles { f -> f.isFile && f.name.startsWith(bucketPrefix) && f.name.endsWith(".json") }
                    ?.forEach { if (it.name != targetName) it.delete() }
                val target = File(dir, targetName)
                val tmp = File(dir, "$targetName.tmp")
                tmp.writeText(diskJson.encodeToString(bucketDto))
                if (!tmp.renameTo(target)) {
                    target.writeText(tmp.readText())
                    tmp.delete()
                }
                target.setLastModified(clockMs().coerceAtLeast(1L))
                evictDiskCacheLocked(dir)
            } catch (_: Exception) {
                // Ignore disk write errors
            }
        }
    }

    private fun evictDiskCacheIfNeeded() {
        val dir = effectiveCacheDir ?: return
        synchronized(diskWriteLock) {
            evictDiskCacheLocked(dir)
        }
    }

    private fun evictDiskCacheLocked(dir: File) {
        if (!dir.exists() || !dir.isDirectory) return
        val files = listTileFiles(dir)
        var totalBytes = files.sumOf { it.length() }
        if (totalBytes <= maxCacheBytes) return
        val oldestFirst = files.sortedBy { it.lastModified() }
        for (file in oldestFirst) {
            if (totalBytes <= maxCacheBytes) break
            val len = file.length()
            if (file.delete()) {
                totalBytes -= len
            }
        }
    }

    private fun listTileFiles(dir: File): List<File> =
        dir.listFiles { f -> f.isFile && f.name.startsWith("tile_") && f.name.endsWith(".json") }
            ?.toList()
            .orEmpty()

    private fun storeCategoryCache(
        category: OsmPoiCategory,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        items: List<PoiResultItem>,
        isDownloadedArea: Boolean = false,
        persistDisk: Boolean = true
    ) {
        if (items.isEmpty()) return
        val key = categoryCacheKey(category, centerLat, centerLon, radiusMeters)
        val entry = CategoryCacheEntry(
            category = category,
            centerLat = centerLat,
            centerLon = centerLon,
            radiusMeters = radiusMeters,
            items = items,
            timestampMs = clockMs(),
            isDownloadedArea = isDownloadedArea,
            ttlMs = ttlForCategory(category, isDownloadedArea)
        )
        synchronized(cacheLock) {
            val existing = cache[key] as? CategoryCacheEntry
            // Don't let a non-downloaded search downgrade a 30-day downloaded area entry's TTL if still fresh
            val finalEntry = if (!isDownloadedArea && existing != null && existing.isDownloadedArea && !existing.isExpired(entry.timestampMs)) {
                entry.copy(isDownloadedArea = true, ttlMs = DOWNLOADED_AREA_CACHE_TTL_MS)
            } else {
                entry
            }
            cache[key] = finalEntry
            if (persistDisk && (isDownloadedArea || category in CORE_PREFETCH_CATEGORIES || effectiveCacheDir != null)) {
                saveTileToDisk(key, finalEntry)
            }
        }
    }

    private fun findDiskCachedCategoryEntry(
        category: OsmPoiCategory,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        maxOffsetMeters: Double,
        nowMs: Long
    ): CategoryCacheEntry? {
        val dir = effectiveCacheDir ?: return null
        if (!dir.exists() || !dir.isDirectory) return null
        val prefix = "tile_${category.code}_"
        val candidates = synchronized(diskWriteLock) {
            dir.listFiles { f -> f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".json") }
                ?.toList()
                .orEmpty()
        }
        if (candidates.isEmpty()) return null

        val matchingFiles = candidates.mapNotNull { file ->
            val meta = parseTileMeta(file.name) ?: return@mapNotNull null
            if (meta.category != category || meta.radiusMeters < radiusMeters) return@mapNotNull null
            val approxLat = meta.latBucket * SPATIAL_GRID_DEG
            val approxLon = meta.lonBucket * SPATIAL_GRID_DEG
            val d = GeoUtils.distanceMeters(approxLat, approxLon, centerLat, centerLon)
            if (!d.isFinite() || d > maxOffsetMeters + TILE_BUCKET_SLACK_METERS) return@mapNotNull null
            file to d
        }.sortedBy { it.second }

        for ((file, _) in matchingFiles) {
            val loaded = synchronized(diskWriteLock) { readTileFromDisk(file, nowMs) } ?: continue
            val (key, entry) = loaded
            val exactDist = GeoUtils.distanceMeters(entry.centerLat, entry.centerLon, centerLat, centerLon)
            if (exactDist.isFinite() && exactDist <= maxOffsetMeters) {
                runCatching { file.setLastModified(nowMs.coerceAtLeast(1L)) }
                synchronized(cacheLock) {
                    cache[key] = entry
                }
                return entry
            }
        }
        return null
    }

    private fun hasFreshCachedCategoryWithin(
        category: OsmPoiCategory,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        maxOffsetMeters: Double
    ): Boolean {
        val now = clockMs()
        val inMemory = synchronized(cacheLock) {
            cache.values.any { entry ->
                entry is CategoryCacheEntry &&
                    !entry.isExpired(now) &&
                    entry.category == category &&
                    entry.radiusMeters >= radiusMeters &&
                    GeoUtils.distanceMeters(entry.centerLat, entry.centerLon, centerLat, centerLon)
                        .let { it.isFinite() && it <= maxOffsetMeters }
            }
        }
        if (inMemory) return true
        return findDiskCachedCategoryEntry(
            category = category,
            centerLat = centerLat,
            centerLon = centerLon,
            radiusMeters = radiusMeters,
            maxOffsetMeters = maxOffsetMeters,
            nowMs = now
        ) != null
    }

    private fun getCachedCategoryPois(
        category: OsmPoiCategory,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int
    ): List<PoiResultItem>? {
        val now = clockMs()
        val exactKey = categoryCacheKey(category, centerLat, centerLon, radiusMeters)
        val maxMatchOffset = min(radiusMeters * 0.35, 1_500.0)
        val memHit = synchronized(cacheLock) {
            val exact = cache[exactKey] as? CategoryCacheEntry
            if (exact != null) {
                if (!exact.isExpired(now)) {
                    exact
                } else {
                    cache.remove(exactKey)
                    null
                }
            } else {
                var bestEntry: CategoryCacheEntry? = null
                var bestDist = Double.MAX_VALUE
                val expiredKeys = mutableListOf<String>()
                for ((k, v) in cache) {
                    if (v.isExpired(now)) {
                        expiredKeys.add(k)
                        continue
                    }
                    if (v is CategoryCacheEntry && v.category == category && v.radiusMeters >= radiusMeters) {
                        val d = GeoUtils.distanceMeters(v.centerLat, v.centerLon, centerLat, centerLon)
                        if (d.isFinite() && d <= maxMatchOffset && d < bestDist) {
                            bestDist = d
                            bestEntry = v
                        }
                    }
                }
                expiredKeys.forEach { cache.remove(it) }
                bestEntry
            }
        }
        val hit = memHit ?: findDiskCachedCategoryEntry(
            category = category,
            centerLat = centerLat,
            centerLon = centerLon,
            radiusMeters = radiusMeters,
            maxOffsetMeters = maxMatchOffset,
            nowMs = now
        ) ?: return null

        return recomputeDistancesAndSort(hit.items, centerLat, centerLon, sortByDetour = false)
    }

    private fun getCachedPlaces(
        normalizedQuery: String,
        nearLat: Double?,
        nearLon: Double?,
        radiusMeters: Int
    ): List<PoiResultItem>? {
        val now = clockMs()
        val key = placesCacheKey(normalizedQuery, nearLat, nearLon, radiusMeters)
        val entry = synchronized(cacheLock) {
            val found = cache[key] as? PlacesCacheEntry
            if (found != null && found.isExpired(now)) {
                cache.remove(key)
                null
            } else {
                found
            }
        } ?: return null

        return if (nearLat != null && nearLon != null) {
            recomputeDistancesAndSort(entry.items, nearLat, nearLon, sortByDetour = false)
        } else {
            entry.items
        }
    }

    private fun getCachedCorridor(key: String, userLat: Double, userLon: Double, sortByDetour: Boolean): List<PoiResultItem>? {
        val now = clockMs()
        val entry = synchronized(cacheLock) {
            val found = cache[key] as? CorridorCacheEntry
            if (found != null && found.isExpired(now)) {
                cache.remove(key)
                null
            } else {
                found
            }
        } ?: return null
        return recomputeDistancesAndSort(entry.items, userLat, userLon, sortByDetour = sortByDetour)
    }

    private fun getCachedReverse(key: String): String? {
        val now = clockMs()
        return synchronized(cacheLock) {
            val found = cache[key] as? ReverseCacheEntry
            if (found != null && found.isExpired(now)) {
                cache.remove(key)
                null
            } else {
                found?.label
            }
        }
    }

    private fun putCache(key: String, entry: PoiCacheEntry) {
        synchronized(cacheLock) {
            cache[key] = entry
        }
    }

    /**
     * Scans BOTH in-memory category cache entries AND persisted spatial-tile disk files matching
     * [categories] within [radiusMeters], computes exact distances, deduplicates, and returns up
     * to [limit] items 100% offline.
     */
    fun getCachedPoisInRadius(
        categories: Set<OsmPoiCategory>,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        limit: Int = 80
    ): List<PoiResultItem> {
        if (!isValidCoord(centerLat, centerLon) || categories.isEmpty() || limit <= 0) return emptyList()
        val safeRadius = radiusMeters.coerceIn(500, 250_000)
        val now = clockMs()
        val onlineAllowed = isOnlineAllowedProvider()
        val collected = ArrayList<PoiResultItem>()

        fun consider(item: PoiResultItem) {
            if (!item.latitude.isFinite() || !item.longitude.isFinite()) return
            val dist = GeoUtils.distanceMeters(centerLat, centerLon, item.latitude, item.longitude)
            if (!dist.isFinite() || dist > safeRadius.toDouble()) return
            collected.add(
                item.copy(
                    distanceMeters = dist,
                    detourDistanceMeters = item.detourMeters ?: dist
                )
            )
        }

        synchronized(cacheLock) {
            for (entry in cache.values) {
                val isDownloaded = (entry as? CategoryCacheEntry)?.isDownloadedArea == true
                if (!isDiskBucketReadable(entry.timestampMs, entry.ttlMs, isDownloaded, now, onlineAllowed)) continue
                if (entry is CategoryCacheEntry && entry.category in categories) {
                    val centerDist = GeoUtils.distanceMeters(entry.centerLat, entry.centerLon, centerLat, centerLon)
                    if (centerDist.isFinite() && centerDist > safeRadius + entry.radiusMeters + TILE_BUCKET_SLACK_METERS) {
                        continue
                    }
                    for (item in entry.items) {
                        consider(item)
                    }
                }
            }
        }

        val dir = effectiveCacheDir
        if (dir != null && dir.exists() && dir.isDirectory) {
            val files = synchronized(diskWriteLock) { listTileFiles(dir) }
            for (file in files) {
                val meta = parseTileMeta(file.name)
                if (meta != null) {
                    if (meta.category !in categories) continue
                    val approxLat = meta.latBucket * SPATIAL_GRID_DEG
                    val approxLon = meta.lonBucket * SPATIAL_GRID_DEG
                    val d = GeoUtils.distanceMeters(approxLat, approxLon, centerLat, centerLon)
                    if (d.isFinite() && d > safeRadius + meta.radiusMeters + TILE_BUCKET_SLACK_METERS) {
                        continue
                    }
                }
                val loaded = synchronized(diskWriteLock) { readTileFromDisk(file, now, onlineAllowed) } ?: continue
                val (_, entry) = loaded
                if (entry.category !in categories) continue
                for (item in entry.items) {
                    consider(item)
                }
            }
        }

        return mergeAndDeduplicatePois(collected, sortByDetour = false)
            .sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
            .take(limit.coerceAtLeast(1))
    }

    private fun scanCachedPoisWildcard(
        rawQuery: String,
        centerLat: Double,
        centerLon: Double,
        maxRadiusMeters: Double = REGIONAL_SEARCH_RADIUS_METERS.toDouble()
    ): List<PoiResultItem> {
        if (rawQuery.trim().isEmpty()) return emptyList()
        val now = clockMs()
        val onlineAllowed = isOnlineAllowedProvider()
        val results = mutableListOf<PoiResultItem>()
        val seenIds = mutableSetOf<String>()

        fun considerItem(item: PoiResultItem) {
            if (!matchesWildcardQuery(item, rawQuery)) return
            val dist = GeoUtils.distanceMeters(centerLat, centerLon, item.latitude, item.longitude)
            if (!dist.isFinite() || dist > maxRadiusMeters) return
            val key = item.id.ifBlank { "${item.name}:${item.latitude}:${item.longitude}" }
            if (seenIds.add(key)) {
                results += item.copy(
                    distanceMeters = dist,
                    detourDistanceMeters = item.detourMeters ?: dist
                )
            }
        }

        synchronized(cacheLock) {
            for (entry in cache.values) {
                val isDownloaded = (entry as? CategoryCacheEntry)?.isDownloadedArea == true
                if (!isDiskBucketReadable(entry.timestampMs, entry.ttlMs, isDownloaded, now, onlineAllowed)) continue
                val items = when (entry) {
                    is CategoryCacheEntry -> entry.items
                    is PlacesCacheEntry -> entry.items
                    is CorridorCacheEntry -> entry.items
                    is ReverseCacheEntry -> emptyList()
                }
                for (item in items) {
                    considerItem(item)
                }
            }
        }

        val dir = effectiveCacheDir
        if (dir != null && dir.exists() && dir.isDirectory) {
            val files = synchronized(diskWriteLock) { listTileFiles(dir) }
            for (file in files) {
                val meta = parseTileMeta(file.name)
                if (meta != null) {
                    val approxLat = meta.latBucket * SPATIAL_GRID_DEG
                    val approxLon = meta.lonBucket * SPATIAL_GRID_DEG
                    val d = GeoUtils.distanceMeters(approxLat, approxLon, centerLat, centerLon)
                    if (d.isFinite() && d > maxRadiusMeters + meta.radiusMeters + TILE_BUCKET_SLACK_METERS) {
                        continue
                    }
                }
                val raw = synchronized(diskWriteLock) {
                    runCatching { file.takeIf { it.exists() && it.length() > 0L }?.readText() }.getOrNull()
                } ?: continue
                if (raw.isBlank()) continue

                val singleBucket = runCatching { diskJson.decodeFromString<CachedCategoryBucketDto>(raw) }.getOrNull()
                if (singleBucket != null && singleBucket.categoryCode.isNotBlank()) {
                    val cat = OsmPoiCategory.entries.firstOrNull { it.code == singleBucket.categoryCode }
                    val ttl = if (cat != null) ttlForCategory(cat, singleBucket.isDownloadedArea) else DEFAULT_CACHE_TTL_MS
                    if (isDiskBucketReadable(singleBucket.timestampMs, ttl, singleBucket.isDownloadedArea, now, onlineAllowed)) {
                        for (dto in singleBucket.items) {
                            considerItem(dto.toPoiResultItem())
                        }
                    }
                    continue
                }

                val envelope = runCatching { diskJson.decodeFromString<PoiDiskCacheEnvelopeDto>(raw) }.getOrNull()
                if (envelope != null && envelope.buckets.isNotEmpty()) {
                    for (bucket in envelope.buckets) {
                        val cat = OsmPoiCategory.entries.firstOrNull { it.code == bucket.categoryCode }
                        val ttl = if (cat != null) ttlForCategory(cat, bucket.isDownloadedArea) else DEFAULT_CACHE_TTL_MS
                        if (isDiskBucketReadable(bucket.timestampMs, ttl, bucket.isDownloadedArea, now, onlineAllowed)) {
                            for (dto in bucket.items) {
                                considerItem(dto.toPoiResultItem())
                            }
                        }
                    }
                }
            }
        }

        return results
    }

    suspend fun searchPlaces(
        query: String,
        nearLat: Double? = null,
        nearLon: Double? = null,
        limit: Int = 12,
        radiusMeters: Int = 15_000,
        onPartialResults: (suspend (List<PoiResultItem>) -> Unit)? = null
    ): Result<List<PoiResultItem>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext Result.success(emptyList())
        val safeLimit = limit.coerceIn(1, 100)
        val safeRadius = radiusMeters.coerceIn(500, 120_000)
        val hasValidBias = isValidCoord(nearLat, nearLon)
        val normQuery = trimmed.lowercase(Locale.ROOT)
        val biasLat = if (hasValidBias) nearLat else null
        val biasLon = if (hasValidBias) nearLon else null
        val inferredCat = inferCategoryFromQuery(trimmed)

        getCachedPlaces(normQuery, biasLat, biasLon, safeRadius)?.let { cached ->
            val ranked = if (inferredCat == null) {
                rankAndFilterRegionalWildcardResults(
                    items = cached,
                    rawQuery = trimmed,
                    biasLat = biasLat,
                    biasLon = biasLon
                )
            } else {
                cached
            }
            val result = ranked.take(safeLimit)
            onPartialResults?.invoke(result)
            return@withContext Result.success(result)
        }

        val collected = mutableListOf<PoiResultItem>()
        val emitMutex = Mutex()
        var lastError: Exception? = null
        val errorLock = Any()
        val countryCode = if (hasValidBias) countryCodeResolver?.invoke(nearLat!!, nearLon!!) else null
        val resolvedQueries = resolveSearchQueriesForLocation(trimmed, inferredCat, countryCode)
        val effectivePrimaryQuery = resolvedQueries.firstOrNull()?.takeIf { it.isNotBlank() } ?: trimmed
        val localKeyword = if (inferredCat != null) resolvedQueries.drop(1).firstOrNull() else null

        suspend fun addAndEmit(items: List<PoiResultItem>) {
            if (items.isEmpty()) return
            emitMutex.withLock {
                collected += items
                val merged = mergeAndDeduplicatePois(collected, sortByDetour = false)
                val ranked = if (inferredCat == null) {
                    rankAndFilterRegionalWildcardResults(
                        items = merged,
                        rawQuery = trimmed,
                        biasLat = biasLat,
                        biasLon = biasLon
                    )
                } else {
                    merged
                }
                val toEmit = ranked.take(safeLimit)
                if (toEmit.isNotEmpty()) {
                    onPartialResults?.invoke(toEmit)
                }
            }
        }

        // 0. Instant local offline Mapsforge `.map` + Vector Pack + cached POI wildcard scan when near map center
        if (hasValidBias && inferredCat == null) {
            val offlineItems = runCatching {
                offlinePoiProvider?.searchNearby(
                    category = null,
                    query = trimmed,
                    centerLat = nearLat!!,
                    centerLon = nearLon!!,
                    radiusMeters = safeRadius.coerceAtMost(120_000),
                    limit = safeLimit
                ).orEmpty()
            }.getOrDefault(emptyList())
            if (offlineItems.isNotEmpty()) {
                val grouped = offlineItems.mapNotNull { item ->
                    val cat = inferCategoryFromQuery(item.category) ?: return@mapNotNull null
                    cat to item
                }.groupBy({ it.first }, { it.second })
                if (grouped.isNotEmpty()) {
                    importPoisToCache(
                        poisByCategory = grouped,
                        centerLat = nearLat!!,
                        centerLon = nearLon!!,
                        radiusMeters = safeRadius
                    )
                }
            }
            val cachedWildcardItems = scanCachedPoisWildcard(
                rawQuery = trimmed,
                centerLat = nearLat!!,
                centerLon = nearLon!!,
                maxRadiusMeters = REGIONAL_SEARCH_RADIUS_METERS.toDouble()
            )
            addAndEmit(offlineItems + cachedWildcardItems)
        }

        val onlineAllowed = isOnlineAllowedProvider()

        // 1. Run Photon + Open-Meteo city geocoding + regional bounded Nominatim + wildcard Overpass (+ category search if inferred) in parallel and stream partials
        coroutineScope {
            if (hasValidBias && inferredCat != null) {
                launch(Dispatchers.IO) {
                    val catRes = searchCategoryNoKey(
                        category = inferredCat,
                        centerLat = nearLat!!,
                        centerLon = nearLon!!,
                        radiusMeters = safeRadius,
                        limit = safeLimit,
                        onPartialResults = { partial -> addAndEmit(partial) }
                    )
                    catRes.getOrNull()?.let { addAndEmit(it) }
                }
            }
            if (onlineAllowed) {
                launch(Dispatchers.IO) {
                    val (photonItems, photonErr) = executePhotonSearch(
                        query = effectivePrimaryQuery,
                        nearLat = biasLat,
                        nearLon = biasLon,
                        limit = safeLimit
                    )
                    if (photonErr != null) {
                        synchronized(errorLock) { lastError = photonErr }
                    }
                    addAndEmit(photonItems)
                }
                if (inferredCat == null) {
                    launch(Dispatchers.IO) {
                        val openMeteoItems = executeOpenMeteoCitySearch(
                            query = effectivePrimaryQuery,
                            nearLat = biasLat,
                            nearLon = biasLon,
                            limit = safeLimit
                        )
                        addAndEmit(openMeteoItems)
                    }
                }
                if (hasValidBias && inferredCat == null) {
                    launch(Dispatchers.IO) {
                        val nom = executeBoundedNominatim(
                            query = effectivePrimaryQuery,
                            centerLat = nearLat!!,
                            centerLon = nearLon!!,
                            radiusMeters = maxOf(safeRadius, REGIONAL_SEARCH_RADIUS_METERS),
                            limit = safeLimit,
                            routePolyline = emptyList()
                        )
                        addAndEmit(nom)
                    }
                    val wildcardOverpassQuery = buildOverpassWildcardRegexQuery(
                        rawQuery = trimmed,
                        centerLat = nearLat!!,
                        centerLon = nearLon!!,
                        radiusMeters = 200_000
                    )
                    if (wildcardOverpassQuery.isNotEmpty()) {
                        launch(Dispatchers.IO) {
                            val raw = executeOverpassSequentialFailover(wildcardOverpassQuery)
                            if (!raw.isNullOrBlank()) {
                                val parsed = parseOverpassWildcardResponse(
                                    rawJson = raw,
                                    centerLat = nearLat,
                                    centerLon = nearLon
                                )
                                addAndEmit(parsed)
                            }
                        }
                    }
                }
                if (hasValidBias && inferredCat != null && localKeyword != null) {
                    launch(Dispatchers.IO) {
                        val localNom = executeBoundedNominatim(
                            query = localKeyword,
                            centerLat = nearLat!!,
                            centerLon = nearLon!!,
                            radiusMeters = safeRadius,
                            limit = safeLimit,
                            routePolyline = emptyList(),
                            categoryLabelOverride = inferredCat.labelEn
                        )
                        addAndEmit(localNom)
                    }
                }
            }
        }

        // 2. Fallback / bilingual enrichment: unbounded Nominatim (`namedetails=1`, worldwide)
        // Skip unbounded worldwide Nominatim for pure category searches with known location bias, or when
        // >= 2 regional matches within 500 km were already found.
        val regionalCount = emitMutex.withLock {
            collected.count { (it.distanceMeters ?: Double.MAX_VALUE) <= REGIONAL_SEARCH_RADIUS_METERS.toDouble() }
        }
        val shouldRunUnboundedNominatim = if (hasValidBias) {
            inferredCat == null && regionalCount < 2
        } else {
            collected.size < 3
        }
        if (onlineAllowed && shouldRunUnboundedNominatim) {
            try {
                val encodedQuery = URLEncoder.encode(effectivePrimaryQuery, "UTF-8")
                val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&namedetails=1&extratags=1&limit=$safeLimit&q=$encodedQuery"
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .header("Accept-Language", acceptLanguageHeader(countryCode))
                    .build()
                val (parsed, nomErr) = withNominatimThrottle {
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val body = resp.body?.string().orEmpty()
                            parseNominatimSearchResponse(
                                rawJson = body,
                                nearLat = biasLat,
                                nearLon = biasLon
                            ) to null
                        } else {
                            emptyList<PoiResultItem>() to IllegalStateException("Nominatim HTTP ${resp.code}")
                        }
                    }
                }
                if (nomErr != null) {
                    synchronized(errorLock) { lastError = nomErr }
                }
                addAndEmit(parsed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                synchronized(errorLock) { lastError = e }
            }
        }

        if (collected.isNotEmpty()) {
            val merged = mergeAndDeduplicatePois(
                items = collected,
                sortByDetour = false
            )
            val fullMerged = if (inferredCat == null) {
                rankAndFilterRegionalWildcardResults(
                    items = merged,
                    rawQuery = trimmed,
                    biasLat = biasLat,
                    biasLon = biasLon
                )
            } else {
                merged
            }
            if (onlineAllowed && fullMerged.isNotEmpty()) {
                putCache(
                    placesCacheKey(normQuery, biasLat, biasLon, safeRadius),
                    PlacesCacheEntry(
                        normalizedQuery = normQuery,
                        nearLat = biasLat,
                        nearLon = biasLon,
                        radiusMeters = safeRadius,
                        items = fullMerged,
                        timestampMs = clockMs()
                    )
                )
            }
            return@withContext Result.success(fullMerged.take(safeLimit))
        }
        val finalError = synchronized(errorLock) { lastError }
        if (finalError != null) Result.failure(finalError) else Result.success(emptyList())
    }

    suspend fun reverseGeocode(lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
        if (!isValidCoord(lat, lon)) return@withContext null
        val revKey = "rev:${spatialBucket(lat, lon, REVERSE_GRID_DEG)}"
        getCachedReverse(revKey)?.let { return@withContext it }
        if (!isOnlineAllowedProvider()) return@withContext null

        val countryCode = countryCodeResolver?.invoke(lat, lon)
        val acceptLang = acceptLanguageHeader(countryCode)

        // 1. Primary: Nominatim reverse with namedetails=1 (gives both local & English names!)
        try {
            val url = String.format(
                Locale.US,
                "https://nominatim.openstreetmap.org/reverse?format=jsonv2&namedetails=1&lat=%.6f&lon=%.6f",
                lat,
                lon
            )
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Accept-Language", acceptLang)
                .build()
            val label = withNominatimThrottle {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        parseNominatimReverseResponse(resp.body?.string().orEmpty())
                    } else {
                        null
                    }
                }
            }
            if (!label.isNullOrBlank()) {
                putCache(revKey, ReverseCacheEntry(label = label, timestampMs = clockMs()))
                return@withContext label
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }

        // 2. Fallback: Photon reverse
        try {
            val url = String.format(Locale.US, "https://photon.komoot.io/reverse?lat=%.6f&lon=%.6f&limit=1", lat, lon)
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Accept-Language", acceptLang)
                .build()
            val label = withPhotonThrottle {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        parsePhotonReverseResponse(resp.body?.string().orEmpty())
                    } else {
                        null
                    }
                }
            }
            if (!label.isNullOrBlank()) {
                putCache(revKey, ReverseCacheEntry(label = label, timestampMs = clockMs()))
                return@withContext label
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }

        null
    }

    /**
     * Lazy on-select metadata enrichment for a POI (zero API keys):
     * - Fetches Wikipedia REST summary thumbnail/extract when `wikipediaTag` is set and `photoUrl` is missing.
     * - Falls back to a single Nominatim reverse lookup (`extratags=1`) within 80 m when key metadata is still absent.
     * Never throws; always returns the best available [PoiResultItem].
     */
    suspend fun enrichPoiDetailsOnSelect(poi: PoiResultItem): PoiResultItem = withContext(Dispatchers.IO) {
        if (!isOnlineAllowedProvider() || (poi.photoUrl != null && poi.openingHours != null)) {
            return@withContext poi
        }

        var current = poi
        val quickClient by lazy {
            httpClient.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .callTimeout(4, TimeUnit.SECONDS)
                .build()
        }

        val wikiRaw = current.wikipediaTag?.trim().orEmpty()
        if (current.photoUrl == null && wikiRaw.isNotEmpty()) {
            try {
                val colonIdx = wikiRaw.indexOf(':')
                val (lang, rawTitle) = when {
                    wikiRaw.startsWith("http://", ignoreCase = true) ||
                        wikiRaw.startsWith("https://", ignoreCase = true) -> {
                        val hostLang = wikiRaw.substringAfter("://")
                            .substringBefore('.')
                            .lowercase(Locale.US)
                            .takeIf { it.length in 2..12 } ?: "en"
                        hostLang to wikiRaw.substringAfter("/wiki/", "").trim()
                    }
                    colonIdx in 1..12 -> {
                        wikiRaw.substring(0, colonIdx).lowercase(Locale.US) to
                            wikiRaw.substring(colonIdx + 1).trim()
                    }
                    else -> "en" to wikiRaw
                }
                val safeLang = lang.filter { it.isLetterOrDigit() || it == '-' }.ifBlank { "en" }
                if (rawTitle.isNotEmpty()) {
                    val encodedTitle = URLEncoder.encode(rawTitle.replace(' ', '_'), "UTF-8")
                    val wikiUrl = "https://$safeLang.wikipedia.org/api/rest_v1/page/summary/$encodedTitle"
                    val req = Request.Builder()
                        .url(wikiUrl)
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", "application/json")
                        .build()
                    quickClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val obj = runCatching {
                                json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                            }.getOrNull()
                            if (obj != null) {
                                val thumb = obj["thumbnail"]?.jsonObject?.get("source")
                                    ?.jsonPrimitive?.content?.trim()
                                    ?.let { normalizeHttpUrl(it) }
                                val extract = obj["extract"]?.jsonPrimitive?.content
                                    ?.trim()?.takeIf { it.isNotBlank() }
                                current = current.copy(
                                    photoUrl = current.photoUrl ?: thumb,
                                    description = current.description?.takeIf { it.isNotBlank() } ?: extract
                                )
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }

        if (current.openingHours == null &&
            current.phone == null &&
            current.photoUrl == null &&
            isValidCoord(current.latitude, current.longitude)
        ) {
            try {
                val revUrl = String.format(
                    Locale.US,
                    "https://nominatim.openstreetmap.org/reverse?format=jsonv2&extratags=1&lat=%.6f&lon=%.6f",
                    current.latitude,
                    current.longitude
                )
                val countryCode = countryCodeResolver?.invoke(current.latitude, current.longitude)
                val req = Request.Builder()
                    .url(revUrl)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .header("Accept-Language", acceptLanguageHeader(countryCode))
                    .build()
                val obj = withNominatimThrottle {
                    quickClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            runCatching {
                                json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                            }.getOrNull()
                        } else {
                            null
                        }
                    }
                }
                if (obj != null) {
                    val rLat = obj["lat"]?.jsonPrimitive?.doubleOrNull
                    val rLon = obj["lon"]?.jsonPrimitive?.doubleOrNull
                    if (rLat != null && rLon != null && rLat.isFinite() && rLon.isFinite()) {
                        val dist = GeoUtils.distanceMeters(
                            current.latitude, current.longitude, rLat, rLon
                        )
                        if (dist.isFinite() && dist <= 80.0) {
                            val meta = extractRichOsmMetadata(obj["extratags"]?.jsonObject)
                            current = current.copy(
                                openingHours = current.openingHours?.takeIf { it.isNotBlank() } ?: meta.openingHours,
                                phone = current.phone?.takeIf { it.isNotBlank() } ?: meta.phone,
                                website = current.website?.takeIf { it.isNotBlank() } ?: meta.website,
                                cuisine = current.cuisine?.takeIf { it.isNotBlank() } ?: meta.cuisine,
                                description = current.description?.takeIf { it.isNotBlank() } ?: meta.description,
                                photoUrl = current.photoUrl?.takeIf { it.isNotBlank() } ?: meta.photoUrl,
                                wikipediaTag = current.wikipediaTag?.takeIf { it.isNotBlank() } ?: meta.wikipediaTag,
                                rating = current.rating ?: meta.rating
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }

        current
    }

    /**
     * Multi-source, streaming nearby category search (zero API key):
     * 0. Memory + disk spatial cache hit -> emit immediately & return.
     * 1. Offline Mapsforge `.map` extraction -> emit immediately.
     * 2. Parallel Photon + bounded Nominatim + parallel-raced Overpass mirrors -> stream each as it completes.
     * 3. Wider Overpass mirror race if `< 4` results and `maxRadius > 15_000`.
     */
    suspend fun searchCategoryNoKey(
        category: OsmPoiCategory,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int = 20_000,
        routePolyline: List<RoutePoint> = emptyList(),
        limit: Int = 25,
        onPartialResults: (suspend (List<PoiResultItem>) -> Unit)? = null
    ): Result<List<PoiResultItem>> = withContext(Dispatchers.IO) {
        if (!isValidCoord(centerLat, centerLon)) return@withContext Result.success(emptyList())
        if (routePolyline.size >= 2) {
            return@withContext searchAlongRouteCorridor(
                category = category,
                query = null,
                routePolyline = routePolyline,
                userLat = centerLat,
                userLon = centerLon,
                corridorMeters = 1_200,
                maxAheadKm = 35.0,
                limit = limit,
                onPartialResults = onPartialResults
            )
        }

        val safeLimit = limit.coerceIn(1, 200)
        val maxRadius = radiusMeters.coerceIn(500, 120_000)

        // Step 0: Memory + disk spatial cache
        getCachedCategoryPois(category, centerLat, centerLon, maxRadius)?.let { cached ->
            val result = cached.take(safeLimit)
            onPartialResults?.invoke(result)
            return@withContext Result.success(result)
        }

        val collected = mutableListOf<PoiResultItem>()
        val emitMutex = Mutex()

        suspend fun addAndEmit(items: List<PoiResultItem>) {
            if (items.isEmpty()) return
            emitMutex.withLock {
                collected += items
                val merged = mergeAndDeduplicatePois(collected, sortByDetour = false).take(safeLimit)
                if (merged.isNotEmpty()) {
                    onPartialResults?.invoke(merged)
                }
            }
        }

        val radiusCached = getCachedPoisInRadius(
            categories = setOf(category),
            centerLat = centerLat,
            centerLon = centerLon,
            radiusMeters = maxRadius,
            limit = safeLimit
        )
        addAndEmit(radiusCached)

        // Step 1: Offline Mapsforge `.map` + Vector Pack POI extraction (instant, works offline!)
        val offlineItems = runCatching {
            offlinePoiProvider?.searchNearby(
                category = category,
                query = null,
                centerLat = centerLat,
                centerLon = centerLon,
                radiusMeters = maxRadius.coerceAtMost(120_000),
                limit = safeLimit
            ).orEmpty()
        }.getOrDefault(emptyList())
        addAndEmit(offlineItems)

        // Step 2: Parallel Photon + bounded Nominatim + parallel-raced Overpass
        val onlineAllowed = isOnlineAllowedProvider()
        val primaryOverpassRadius = maxRadius.coerceIn(2_500, 45_000)
        if (onlineAllowed) {
            coroutineScope {
                launch(Dispatchers.IO) {
                    val withinRadius = executePhotonCategorySearch(
                        category = category,
                        centerLat = centerLat,
                        centerLon = centerLon,
                        maxRadiusMeters = maxRadius,
                        limit = safeLimit.coerceAtMost(40)
                    )
                    addAndEmit(withinRadius)
                }
                launch(Dispatchers.IO) {
                    val nom = executeBoundedNominatim(
                        query = category.fallbackQuery,
                        centerLat = centerLat,
                        centerLon = centerLon,
                        radiusMeters = maxRadius.coerceAtMost(50_000),
                        limit = safeLimit.coerceAtMost(40),
                        routePolyline = emptyList(),
                        categoryLabelOverride = category.labelEn
                    )
                    addAndEmit(nom)
                }
                launch(Dispatchers.IO) {
                    val query = buildOverpassNearbyQuery(category, centerLat, centerLon, primaryOverpassRadius)
                    val raw = executeOverpassSequentialFailover(query)
                    if (!raw.isNullOrBlank()) {
                        val parsed = parseOverpassResponse(
                            rawJson = raw,
                            category = category,
                            centerLat = centerLat,
                            centerLon = centerLon,
                            routePolyline = emptyList()
                        )
                        addAndEmit(parsed)
                    }
                }
            }

            // Step 3: Local-language Nominatim + wider Overpass failover when close sources yielded < 4 POIs
            if (collected.size < 4) {
                val countryCode = countryCodeResolver?.invoke(centerLat, centerLon)
                val localKeyword = resolveSearchQueriesForLocation(
                    rawQuery = category.fallbackQuery,
                    inferredCategory = category,
                    countryCode = countryCode
                ).drop(1).firstOrNull()
                if (localKeyword != null) {
                    val localNom = executeBoundedNominatim(
                        query = localKeyword,
                        centerLat = centerLat,
                        centerLon = centerLon,
                        radiusMeters = maxRadius.coerceAtMost(50_000),
                        limit = safeLimit.coerceAtMost(40),
                        routePolyline = emptyList(),
                        categoryLabelOverride = category.labelEn
                    )
                    addAndEmit(localNom)
                }
            }
            if (collected.size < (safeLimit / 2).coerceAtLeast(25) && maxRadius > 45_000) {
                val widerQuery = buildOverpassNearbyQuery(category, centerLat, centerLon, maxRadius)
                val widerRaw = executeOverpassSequentialFailover(widerQuery)
                if (!widerRaw.isNullOrBlank()) {
                    val parsed = parseOverpassResponse(
                        rawJson = widerRaw,
                        category = category,
                        centerLat = centerLat,
                        centerLon = centerLon,
                        routePolyline = emptyList()
                    )
                    addAndEmit(parsed)
                }
            }
        }

        val fullMerged = mergeAndDeduplicatePois(collected, sortByDetour = false)
        if (fullMerged.isNotEmpty()) {
            storeCategoryCache(
                category = category,
                centerLat = centerLat,
                centerLon = centerLon,
                radiusMeters = maxRadius,
                items = fullMerged,
                persistDisk = true
            )
        }
        Result.success(fullMerged.take(safeLimit))
    }

    /**
     * Prefetches the core POI categories (`FUEL`, `RESTAURANT`, `CAFE`, `VIEWPOINT`, `SIGHTS`, `HOTEL`)
     * around `(centerLat, centerLon)` from local offline `.map` / Vector Packs (even in Full Offline Mode)
     * and, when online, ONE combined Overpass parallel-mirror race call, populating memory and disk caches.
     */
    suspend fun prefetchCoreCategories(
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int = 20_000
    ) = withContext(Dispatchers.IO) {
        if (!isValidCoord(centerLat, centerLon)) return@withContext
        val safeRadius = radiusMeters.coerceIn(2_500, 30_000)

        val missingCategories = CORE_PREFETCH_CATEGORIES.filter { cat ->
            !hasFreshCachedCategoryWithin(
                category = cat,
                centerLat = centerLat,
                centerLon = centerLon,
                radiusMeters = safeRadius,
                maxOffsetMeters = PREFETCH_DEDUP_DISTANCE_METERS
            )
        }
        if (missingCategories.isEmpty()) return@withContext

        val coordPair = centerLat to centerLon
        val shouldProceed = synchronized(prefetchLock) {
            val alreadyInFlight = inFlightPrefetchCoords.any { (lat, lon) ->
                GeoUtils.distanceMeters(lat, lon, centerLat, centerLon)
                    .let { it.isFinite() && it <= PREFETCH_DEDUP_DISTANCE_METERS }
            }
            if (alreadyInFlight) {
                false
            } else {
                inFlightPrefetchCoords.add(coordPair)
                true
            }
        }
        if (!shouldProceed) return@withContext

        try {
            // Stage 1: Offline local `.map` + Vector Pack extraction (always works even offline)
            val localByCategory = try {
                offlinePoiProvider?.extractAllLocalMapsInRadius(
                    centerLat = centerLat,
                    centerLon = centerLon,
                    radiusMeters = safeRadius,
                    categories = missingCategories.toSet()
                ).orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyMap()
            }

            for ((cat, localItems) in localByCategory) {
                if (localItems.isNotEmpty()) {
                    storeCategoryCache(
                        category = cat,
                        centerLat = centerLat,
                        centerLon = centerLon,
                        radiusMeters = safeRadius,
                        items = localItems,
                        isDownloadedArea = false,
                        persistDisk = true
                    )
                }
            }

            // Stage 2: Combined Overpass sequential mirror failover when online, merged with Stage 1 local items
            if (isOnlineAllowedProvider()) {
                val query = buildCombinedCategoriesOverpassQuery(
                    categories = missingCategories,
                    centerLat = centerLat,
                    centerLon = centerLon,
                    radiusMeters = safeRadius
                )
                if (query.isNotBlank()) {
                    val raw = executeOverpassSequentialFailover(query)
                    if (!raw.isNullOrBlank()) {
                        val resolvedByCategory = parseCombinedOverpassResponse(
                            rawJson = raw,
                            categories = missingCategories,
                            centerLat = centerLat,
                            centerLon = centerLon
                        )
                        for (cat in missingCategories) {
                            val localItems = localByCategory[cat].orEmpty()
                            val onlineItems = resolvedByCategory[cat].orEmpty()
                            val merged = mergeAndDeduplicatePois(localItems + onlineItems, sortByDetour = false)
                            if (merged.isNotEmpty()) {
                                storeCategoryCache(
                                    category = cat,
                                    centerLat = centerLat,
                                    centerLon = centerLon,
                                    radiusMeters = safeRadius,
                                    items = merged,
                                    isDownloadedArea = false,
                                    persistDisk = true
                                )
                            }
                        }
                    }
                }
            }
        } finally {
            synchronized(prefetchLock) {
                inFlightPrefetchCoords.remove(coordPair)
            }
        }
    }

    /**
     * Explicitly harvests POIs across ALL available sources (local offline `.map` files + Overpass
     * mirrors + Bounded Nominatim + Photon) up to 250 km, deduplicates across sources, and stores
     * them into memory + persistent tile disk cache with a 30-day TTL (`DOWNLOADED_AREA_CACHE_TTL_MS`).
     */
    suspend fun downloadPoisForMapArea(
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        categories: List<OsmPoiCategory> = OsmPoiCategory.entries,
        onProgress: (suspend (downloadedCount: Int, statusText: String) -> Unit)? = null
    ): Result<PoiAreaDownloadSummary> = withContext(Dispatchers.IO) {
        if (!isValidCoord(centerLat, centerLon)) {
            return@withContext Result.success(
                PoiAreaDownloadSummary(
                    totalPoisCached = 0,
                    categoriesFetched = 0,
                    diskUsedBytes = getDiskCacheStats().usedBytes
                )
            )
        }
        val safeRadius = radiusMeters.coerceIn(2_000, 250_000)
        val targetCategories = categories.distinct().ifEmpty { OsmPoiCategory.entries }
        val rawByCategory = targetCategories.associateWith { mutableListOf<PoiResultItem>() }
        val sourcesUsed = LinkedHashSet<String>()

        fun filterToRadius(items: List<PoiResultItem>): List<PoiResultItem> =
            items.mapNotNull { item ->
                if (!item.latitude.isFinite() || !item.longitude.isFinite()) return@mapNotNull null
                val dist = GeoUtils.distanceMeters(centerLat, centerLon, item.latitude, item.longitude)
                if (!dist.isFinite() || dist > safeRadius.toDouble()) return@mapNotNull null
                item.copy(
                    distanceMeters = dist,
                    detourDistanceMeters = item.detourMeters ?: dist
                )
            }

        fun persistIncrementalCategories(cats: Collection<OsmPoiCategory>) {
            for (cat in cats) {
                val rawItems = rawByCategory[cat].orEmpty()
                if (rawItems.isEmpty()) continue
                val deduped = mergeAndDeduplicatePois(rawItems, sortByDetour = false)
                if (deduped.isNotEmpty()) {
                    storeCategoryCache(
                        category = cat,
                        centerLat = centerLat,
                        centerLon = centerLon,
                        radiusMeters = safeRadius,
                        items = deduped,
                        isDownloadedArea = true,
                        persistDisk = true
                    )
                }
            }
        }

        for (cat in targetCategories) {
            val existingCached = getCachedPoisInRadius(
                categories = setOf(cat),
                centerLat = centerLat,
                centerLon = centerLon,
                radiusMeters = safeRadius,
                limit = 500
            )
            if (existingCached.isNotEmpty()) {
                rawByCategory.getValue(cat) += existingCached
            }
        }

        // Stage 1: All local offline `.map` files (works even in Full Offline Mode)
        val localByCategory = try {
            offlinePoiProvider?.extractAllLocalMapsInRadius(
                centerLat = centerLat,
                centerLon = centerLon,
                radiusMeters = safeRadius,
                categories = targetCategories.toSet()
            ).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyMap()
        }

        var localCount = 0
        for ((cat, items) in localByCategory) {
            val bucket = rawByCategory[cat] ?: continue
            val within = filterToRadius(items)
            if (within.isNotEmpty()) {
                bucket += within
                localCount += within.size
            }
        }
        if (localCount > 0) {
            sourcesUsed.add("Local offline maps")
            persistIncrementalCategories(targetCategories)
        }
        onProgress?.invoke(localCount, "Local maps: $localCount POIs")

        // Stage 2: Free Online OSM Databases (Overpass + Bounded Nominatim + Photon)
        val onlineAllowed = isOnlineAllowedProvider()
        if (!onlineAllowed) {
            if (localCount == 0) {
                return@withContext Result.failure(IllegalStateException("Full Offline Mode enabled"))
            }
        } else {
            val samplePoints: List<Pair<Double, Double>>
            val subRadius: Int
            if (safeRadius <= 35_000) {
                samplePoints = listOf(centerLat to centerLon)
                subRadius = safeRadius
            } else {
                val offsetMeters = safeRadius * 0.55
                subRadius = minOf(35_000, offsetMeters.toInt()).coerceAtLeast(2_000)
                val dLat = offsetMeters / 111_320.0
                val cosLat = cos(Math.toRadians(centerLat)).coerceAtLeast(0.15)
                val dLon = offsetMeters / (111_320.0 * cosLat)
                fun wrapLon(lon: Double): Double = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
                samplePoints = listOf(
                    centerLat to centerLon,
                    (centerLat + dLat).coerceIn(-85.0, 85.0) to centerLon,
                    (centerLat - dLat).coerceIn(-85.0, 85.0) to centerLon,
                    centerLat to wrapLon(centerLon + dLon),
                    centerLat to wrapLon(centerLon - dLon)
                )
            }

            val collectMutex = Mutex()
            var anyOnlineSourceSucceeded = false

            coroutineScope {
                // Source 2a: Overpass sequential mirror failover (rate-limited, one batch at a time)
                launch(Dispatchers.IO) {
                    val batches = targetCategories.chunked(4)
                    var overpassSucceeded = false
                    var overpassCount = 0
                    for ((ptLat, ptLon) in samplePoints) {
                        for (batch in batches) {
                            val query = buildCombinedCategoriesOverpassQuery(batch, ptLat, ptLon, subRadius)
                            if (query.isBlank()) continue
                            val raw = executeOverpassSequentialFailover(query)
                            if (!raw.isNullOrBlank()) {
                                val parsed = parseCombinedOverpassResponse(raw, batch, ptLat, ptLon)
                                val newlyAppendedCats = LinkedHashSet<OsmPoiCategory>()
                                val batchItemsByCat = mutableMapOf<OsmPoiCategory, List<PoiResultItem>>()
                                for ((cat, items) in parsed) {
                                    val within = filterToRadius(items)
                                    if (within.isNotEmpty()) {
                                        batchItemsByCat[cat] = within
                                        newlyAppendedCats += cat
                                    }
                                }
                                collectMutex.withLock {
                                    overpassSucceeded = true
                                    anyOnlineSourceSucceeded = true
                                    for ((cat, within) in batchItemsByCat) {
                                        rawByCategory.getValue(cat) += within
                                        overpassCount += within.size
                                    }
                                    if (newlyAppendedCats.isNotEmpty()) {
                                        sourcesUsed.add("Overpass")
                                        persistIncrementalCategories(newlyAppendedCats)
                                    }
                                }
                            }
                        }
                    }
                    collectMutex.withLock {
                        if (overpassCount > 0) {
                            sourcesUsed.add("Overpass")
                            persistIncrementalCategories(targetCategories)
                        }
                        if (overpassSucceeded) anyOnlineSourceSucceeded = true
                        val totalSoFar = rawByCategory.values.sumOf { it.size }
                        onProgress?.invoke(totalSoFar, "Overpass + Nominatim + Photon: Overpass $totalSoFar POIs")
                    }
                }

                // Source 2b: Bounded Nominatim (sequentially throttled via companion mutex)
                launch(Dispatchers.IO) {
                    val perCat = targetCategories.associateWith { mutableListOf<PoiResultItem>() }
                    var nomCount = 0
                    for ((ptLat, ptLon) in samplePoints) {
                        for (cat in targetCategories) {
                            val nomItems = executeBoundedNominatim(
                                query = cat.fallbackQuery,
                                centerLat = ptLat,
                                centerLon = ptLon,
                                radiusMeters = subRadius,
                                limit = 25,
                                routePolyline = emptyList(),
                                categoryLabelOverride = cat.labelEn
                            )
                            val within = filterToRadius(nomItems)
                            if (within.isNotEmpty()) {
                                perCat.getValue(cat) += within
                                nomCount += within.size
                            }
                        }
                    }
                    collectMutex.withLock {
                        val mergedCats = LinkedHashSet<OsmPoiCategory>()
                        for ((cat, items) in perCat) {
                            if (items.isNotEmpty()) {
                                rawByCategory.getValue(cat) += items
                                mergedCats += cat
                            }
                        }
                        if (nomCount > 0) {
                            sourcesUsed.add("Nominatim")
                            anyOnlineSourceSucceeded = true
                        }
                        if (mergedCats.isNotEmpty()) {
                            persistIncrementalCategories(mergedCats)
                        }
                        val totalSoFar = rawByCategory.values.sumOf { it.size }
                        onProgress?.invoke(totalSoFar, "Overpass + Nominatim + Photon: Nominatim $totalSoFar POIs")
                    }
                }

                // Source 2c: Photon (&osm_tag=..., bounded concurrency)
                launch(Dispatchers.IO) {
                    val perCat = targetCategories.associateWith { mutableListOf<PoiResultItem>() }
                    var photonSucceeded = false
                    var photonCount = 0
                    val perPointLock = Mutex()
                    for ((ptLat, ptLon) in samplePoints) {
                        for (catChunk in targetCategories.chunked(2)) {
                            coroutineScope {
                                for (cat in catChunk) {
                                    launch(Dispatchers.IO) {
                                        val (photonItems, err) = executePhotonSearch(
                                            query = cat.fallbackQuery,
                                            nearLat = ptLat,
                                            nearLon = ptLon,
                                            limit = 25,
                                            osmTag = "${cat.overpassTagKey}:${cat.overpassTagValue}",
                                            categoryLabelOverride = cat.labelEn
                                        )
                                        val within = filterToRadius(photonItems)
                                        if (err == null || within.isNotEmpty()) {
                                            perPointLock.withLock {
                                                if (err == null) photonSucceeded = true
                                                if (within.isNotEmpty()) {
                                                    perCat.getValue(cat) += within
                                                    photonCount += within.size
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    collectMutex.withLock {
                        val mergedCats = LinkedHashSet<OsmPoiCategory>()
                        for ((cat, items) in perCat) {
                            if (items.isNotEmpty()) {
                                rawByCategory.getValue(cat) += items
                                mergedCats += cat
                            }
                        }
                        if (photonCount > 0) sourcesUsed.add("Photon")
                        if (photonSucceeded) anyOnlineSourceSucceeded = true
                        if (mergedCats.isNotEmpty()) {
                            persistIncrementalCategories(mergedCats)
                        }
                        val totalSoFar = rawByCategory.values.sumOf { it.size }
                        onProgress?.invoke(totalSoFar, "Overpass + Nominatim + Photon: Photon $totalSoFar POIs")
                    }
                }
            }

            if (localCount == 0 && !anyOnlineSourceSucceeded) {
                return@withContext Result.failure(IllegalStateException("Overpass mirrors unavailable"))
            }
        }

        // Stage 3: Cross-source deduplication + memory/disk cache save
        var totalRaw = 0
        var totalDeduped = 0
        var categoriesFetched = 0

        for (cat in targetCategories) {
            val rawItems = rawByCategory[cat].orEmpty()
            if (rawItems.isEmpty()) continue
            totalRaw += rawItems.size
            val deduped = mergeAndDeduplicatePois(rawItems, sortByDetour = false)
            if (deduped.isNotEmpty()) {
                storeCategoryCache(
                    category = cat,
                    centerLat = centerLat,
                    centerLon = centerLon,
                    radiusMeters = safeRadius,
                    items = deduped,
                    isDownloadedArea = true,
                    persistDisk = true
                )
                totalDeduped += deduped.size
                categoriesFetched += 1
            }
        }

        val duplicatesRemovedCount = (totalRaw - totalDeduped).coerceAtLeast(0)
        evictDiskCacheIfNeeded()
        val stats = getDiskCacheStats()
        onProgress?.invoke(
            totalDeduped,
            "Saved $totalDeduped unique POIs ($duplicatesRemovedCount duplicates merged)"
        )
        Result.success(
            PoiAreaDownloadSummary(
                totalPoisCached = totalDeduped,
                categoriesFetched = categoriesFetched,
                diskUsedBytes = stats.usedBytes,
                rawCollectedCount = totalRaw,
                duplicatesRemovedCount = duplicatesRemovedCount,
                sourcesUsed = sourcesUsed.toList()
            )
        )
    }

    /**
     * Imports pre-extracted POIs (e.g. from offline Mapsforge `.map` analysis) directly into both
     * the in-memory category cache and persistent spatial-tile disk cache (`isDownloadedArea = true`,
     * 30-day TTL), enforcing [maxCacheBytes] LRU eviction.
     */
    fun importPoisToCache(
        poisByCategory: Map<OsmPoiCategory, List<PoiResultItem>>,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int
    ): PoiAreaDownloadSummary {
        if (!isValidCoord(centerLat, centerLon) || poisByCategory.isEmpty()) {
            return PoiAreaDownloadSummary(
                totalPoisCached = 0,
                categoriesFetched = 0,
                diskUsedBytes = getDiskCacheStats().usedBytes
            )
        }
        val safeRadius = radiusMeters.coerceAtLeast(500)
        var totalPoisCached = 0
        var categoriesFetched = 0

        for ((category, items) in poisByCategory) {
            if (items.isEmpty()) continue
            val validItems = items.filter { it.latitude.isFinite() && it.longitude.isFinite() }
            if (validItems.isEmpty()) continue
            storeCategoryCache(
                category = category,
                centerLat = centerLat,
                centerLon = centerLon,
                radiusMeters = safeRadius,
                items = validItems,
                isDownloadedArea = true,
                persistDisk = true
            )
            totalPoisCached += validItems.size
            categoriesFetched += 1
        }

        evictDiskCacheIfNeeded()
        val stats = getDiskCacheStats()
        return PoiAreaDownloadSummary(
            totalPoisCached = totalPoisCached,
            categoriesFetched = categoriesFetched,
            diskUsedBytes = stats.usedBytes
        )
    }

    /**
     * Active-navigation near-road corridor POI search (zero API key):
     * Finds POIs near the upcoming road/route ahead of the rider by combining:
     * 1. Offline Mapsforge `.map` corridor extraction (instant).
     * 2. Parallel-raced Overpass mirrors `(around:$corridorMeters, lat1,lon1, ...)` along sampled route points ahead.
     * 3. Bounded Nominatim (`namedetails=1&bounded=1&viewbox=...`) along the forward corridor bbox.
     * Returns bilingual (local + English) results with exact distance AND detour, sorted by smallest detour.
     */
    suspend fun searchAlongRouteCorridor(
        category: OsmPoiCategory?,
        query: String?,
        routePolyline: List<RoutePoint>,
        userLat: Double,
        userLon: Double,
        corridorMeters: Int = 1_200,
        maxAheadKm: Double = 35.0,
        limit: Int = 25,
        onPartialResults: (suspend (List<PoiResultItem>) -> Unit)? = null
    ): Result<List<PoiResultItem>> = withContext(Dispatchers.IO) {
        if (!isValidCoord(userLat, userLon)) return@withContext Result.success(emptyList())
        val safeCorridor = corridorMeters.coerceIn(250, 10_000)
        val safeAheadKm = maxAheadKm.coerceIn(5.0, 80.0)
        val safeLimit = limit.coerceIn(1, 100)
        val resolvedCategory = category ?: inferCategoryFromQuery(query)

        val forwardSlice = if (routePolyline.size >= 2) {
            PolylineCodec.trimPolylineForwardKm(routePolyline, userLat, userLon, safeAheadKm)
                .ifEmpty { listOf(RoutePoint(userLat, userLon)) }
        } else {
            listOf(RoutePoint(userLat, userLon))
        }
        val sortByDetour = forwardSlice.size >= 2
        val corridorKey = corridorCacheKey(
            category = resolvedCategory,
            query = query,
            start = forwardSlice.first(),
            end = forwardSlice.last(),
            corridorMeters = safeCorridor,
            maxAheadKm = safeAheadKm
        )
        getCachedCorridor(corridorKey, userLat, userLon, sortByDetour)?.let { cached ->
            val result = cached.take(safeLimit)
            onPartialResults?.invoke(result)
            return@withContext Result.success(result)
        }

        val collected = mutableListOf<PoiResultItem>()
        val emitMutex = Mutex()

        suspend fun addAndEmit(items: List<PoiResultItem>) {
            if (items.isEmpty()) return
            emitMutex.withLock {
                collected += items
                val merged = mergeAndDeduplicatePois(collected, sortByDetour = sortByDetour).take(safeLimit)
                if (merged.isNotEmpty()) {
                    onPartialResults?.invoke(merged)
                }
            }
        }

        // 1. Instant cached surrounding POIs + Offline Mapsforge `.map` / Vector Pack corridor extraction
        val cacheSearchCats = if (resolvedCategory != null) setOf(resolvedCategory) else OsmPoiCategory.entries.toSet()
        val cachedRadiusM = (safeAheadKm * 1000.0 + safeCorridor).toInt().coerceIn(5_000, 100_000)
        val trimmedFreeQuery = query?.trim().orEmpty()
        val cachedCorridorItems = getCachedPoisInRadius(
            categories = cacheSearchCats,
            centerLat = userLat,
            centerLon = userLon,
            radiusMeters = cachedRadiusM,
            limit = safeLimit * 3
        ).mapNotNull { item ->
            if (resolvedCategory == null && trimmedFreeQuery.isNotEmpty() && !matchesWildcardQuery(item, trimmedFreeQuery)) {
                return@mapNotNull null
            }
            val crossTrackM = GeoUtils.minDistanceToPolylineMeters(item.latitude, item.longitude, forwardSlice).first
            if (!crossTrackM.isFinite() || crossTrackM > safeCorridor) return@mapNotNull null
            val distM = GeoUtils.distanceMeters(userLat, userLon, item.latitude, item.longitude)
            val detourM = crossTrackM * 2.0
            item.copy(
                distanceMeters = if (distM.isFinite()) distM else item.distanceMeters,
                detourDistanceMeters = detourM,
                detourMeters = detourM
            )
        }
        addAndEmit(cachedCorridorItems)

        val offlineItems = runCatching {
            offlinePoiProvider?.searchAlongRoute(
                category = resolvedCategory,
                query = query?.trim()?.takeIf { it.isNotEmpty() },
                routePolyline = forwardSlice,
                userLat = userLat,
                userLon = userLon,
                corridorMeters = safeCorridor,
                maxAheadKm = safeAheadKm,
                limit = safeLimit
            ).orEmpty()
        }.getOrDefault(emptyList())
        addAndEmit(offlineItems)

        // 2. Parallel-raced Overpass corridor query around sampled points along the upcoming route
        val onlineAllowed = isOnlineAllowedProvider()
        if (onlineAllowed) {
            val sampledPoints = sampleRoutePoints(forwardSlice, maxPoints = 16)
            if (sampledPoints.isNotEmpty() && (resolvedCategory != null || !query.isNullOrBlank())) {
                val overpassQl = buildOverpassCorridorQuery(
                    category = resolvedCategory,
                    freeTextQuery = query?.trim()?.takeIf { it.isNotEmpty() && resolvedCategory == null },
                    sampledPoints = sampledPoints,
                    corridorMeters = safeCorridor
                )
                if (overpassQl != null) {
                    val raw = executeOverpassSequentialFailover(overpassQl)
                    if (!raw.isNullOrBlank()) {
                        val parsed = parseOverpassResponse(
                            rawJson = raw,
                            category = resolvedCategory ?: OsmPoiCategory.CAFE,
                            centerLat = userLat,
                            centerLon = userLon,
                            routePolyline = forwardSlice,
                            categoryLabelOverride = if (resolvedCategory == null) query?.trim() else null
                        )
                        addAndEmit(parsed)
                    }
                }
            }

            // 3. Bounded Nominatim search within forward corridor bbox (supports arbitrary text queries too!)
            val countryCode = countryCodeResolver?.invoke(userLat, userLon)
            val resolvedQueries = when {
                !query.isNullOrBlank() -> resolveSearchQueriesForLocation(query, resolvedCategory, countryCode)
                resolvedCategory != null -> resolveSearchQueriesForLocation(
                    resolvedCategory.fallbackQuery,
                    resolvedCategory,
                    countryCode
                )
                else -> emptyList()
            }
            val textForNominatim = resolvedQueries.firstOrNull()?.takeIf { it.isNotBlank() }
            if (!textForNominatim.isNullOrBlank() && collected.size < 6) {
                val nom = executeBoundedNominatimAlongSlice(
                    query = textForNominatim,
                    userLat = userLat,
                    userLon = userLon,
                    forwardSlice = forwardSlice,
                    corridorMeters = safeCorridor,
                    limit = safeLimit.coerceAtMost(15),
                    categoryLabelOverride = resolvedCategory?.labelEn
                )
                addAndEmit(nom)
            }
        }

        val fullMerged = mergeAndDeduplicatePois(collected, sortByDetour = sortByDetour)
        if (onlineAllowed && fullMerged.isNotEmpty()) {
            putCache(
                corridorKey,
                CorridorCacheEntry(items = fullMerged, timestampMs = clockMs())
            )
        }
        Result.success(fullMerged.take(safeLimit))
    }

    suspend fun fetchRoadSegmentBetweenCrossings(lat: Double, lon: Double): PreferredRoadSegment? =
        withContext(Dispatchers.IO) {
            if (!lat.isFinite() || !lon.isFinite()) return@withContext null
            if (!isOnlineAllowedProvider()) return@withContext null
            val latStr = String.format(Locale.US, "%.6f", lat)
            val lonStr = String.format(Locale.US, "%.6f", lon)
            val query = "[out:json][timeout:10];way(around:450,$latStr,$lonStr)[\"highway\"];(._;>;);out body;"
            val raw = executeOverpassSequentialFailover(query) ?: return@withContext null
            PreferredRoadHelper.extractRoadBetweenCrossingsFromOverpassJson(
                overpassJson = raw,
                tapLat = lat,
                tapLon = lon
            )
        }

    private suspend fun executeOverpassSequentialFailover(overpassQuery: String): String? {
        if (!isOnlineAllowedProvider() || OVERPASS_MIRRORS.isEmpty()) return null
        return overpassSemaphore.withPermit {
            for (mirrorUrl in OVERPASS_MIRRORS) {
                val last = lastOverpassCallMs
                if (last != Long.MIN_VALUE) {
                    val elapsed = monotonicNowMs() - last
                    if (elapsed in 0 until OVERPASS_MIN_INTERVAL_MS) {
                        delay(OVERPASS_MIN_INTERVAL_MS - elapsed)
                    }
                }
                try {
                    val body = FormBody.Builder()
                        .add("data", overpassQuery)
                        .build()
                    val req = Request.Builder()
                        .url(mirrorUrl)
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", "*/*")
                        .post(body)
                        .build()
                    val payload = httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            resp.body?.string().orEmpty().takeIf { it.contains("\"elements\"") }
                        } else {
                            null
                        }
                    }
                    if (payload != null) return@withPermit payload
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Fail over sequentially to the next Overpass mirror
                } finally {
                    lastOverpassCallMs = monotonicNowMs()
                }
            }
            null
        }
    }

    private suspend fun executePhotonCategorySearch(
        category: OsmPoiCategory,
        centerLat: Double,
        centerLon: Double,
        maxRadiusMeters: Int,
        limit: Int
    ): List<PoiResultItem> {
        val (items, _) = executePhotonSearch(
            query = category.fallbackQuery,
            nearLat = centerLat,
            nearLon = centerLon,
            limit = limit,
            osmTag = "${category.overpassTagKey}:${category.overpassTagValue}",
            categoryLabelOverride = category.labelEn
        )
        val maxPhotonDist = maxRadiusMeters * 1.35
        return items.filter { (it.distanceMeters ?: Double.MAX_VALUE) <= maxPhotonDist }
    }

    private suspend fun executePhotonSearch(
        query: String,
        nearLat: Double?,
        nearLon: Double?,
        limit: Int,
        osmTag: String? = null,
        categoryLabelOverride: String? = null
    ): Pair<List<PoiResultItem>, Exception?> {
        if (!isOnlineAllowedProvider()) return emptyList<PoiResultItem>() to null
        return try {
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val biasParams = if (nearLat != null && nearLon != null) {
                String.format(Locale.US, "&lat=%.5f&lon=%.5f", nearLat, nearLon)
            } else {
                ""
            }
            val countryCode = if (nearLat != null && nearLon != null) countryCodeResolver?.invoke(nearLat, nearLon) else null
            val osmTagParam = if (!osmTag.isNullOrBlank()) "&osm_tag=$osmTag" else ""
            val url = "https://photon.komoot.io/api/?q=$encodedQuery&limit=$limit$biasParams$osmTagParam"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Accept-Language", acceptLanguageHeader(countryCode))
                .build()
            withPhotonThrottle {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        parsePhotonSearchResponse(
                            rawJson = body,
                            nearLat = nearLat,
                            nearLon = nearLon,
                            categoryLabelOverride = categoryLabelOverride
                        ) to null
                    } else {
                        emptyList<PoiResultItem>() to IllegalStateException("Photon HTTP ${resp.code}")
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList<PoiResultItem>() to e
        }
    }

    private fun executeOpenMeteoCitySearch(
        query: String,
        nearLat: Double?,
        nearLon: Double?,
        limit: Int
    ): List<PoiResultItem> {
        if (!isOnlineAllowedProvider()) return emptyList()
        return try {
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val safeLimit = limit.coerceIn(1, 25)
            val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encodedQuery&count=$safeLimit&language=en&format=json"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    parseOpenMeteoGeocodingResponse(
                        rawJson = resp.body?.string().orEmpty(),
                        nearLat = nearLat,
                        nearLon = nearLon
                    )
                } else {
                    emptyList()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun executeBoundedNominatim(
        query: String,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        limit: Int,
        routePolyline: List<RoutePoint>,
        categoryLabelOverride: String? = null
    ): List<PoiResultItem> {
        if (!isOnlineAllowedProvider()) return emptyList()
        return try {
            val dLat = (radiusMeters / 111_320.0).coerceIn(0.01, 5.0)
            val cosLat = cos(Math.toRadians(centerLat)).coerceAtLeast(0.15)
            val dLon = (radiusMeters / (111_320.0 * cosLat)).coerceIn(0.01, 10.0)
            val westLon = (centerLon - dLon).coerceAtLeast(-180.0)
            val northLat = (centerLat + dLat).coerceAtMost(90.0)
            val eastLon = (centerLon + dLon).coerceAtMost(180.0)
            val southLat = (centerLat - dLat).coerceAtLeast(-90.0)
            val viewbox = String.format(
                Locale.US,
                "%.5f,%.5f,%.5f,%.5f",
                westLon,
                northLat,
                eastLon,
                southLat
            )
            val countryCode = countryCodeResolver?.invoke(centerLat, centerLon)
            val encodedQ = URLEncoder.encode(query, "UTF-8")
            val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&namedetails=1&extratags=1&bounded=1&viewbox=$viewbox&limit=$limit&q=$encodedQ"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Accept-Language", acceptLanguageHeader(countryCode))
                .build()
            withNominatimThrottle {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        parseNominatimSearchResponse(
                            rawJson = resp.body?.string().orEmpty(),
                            nearLat = centerLat,
                            nearLon = centerLon,
                            routePolyline = routePolyline,
                            categoryLabelOverride = categoryLabelOverride
                        )
                    } else {
                        emptyList()
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun executeBoundedNominatimAlongSlice(
        query: String,
        userLat: Double,
        userLon: Double,
        forwardSlice: List<RoutePoint>,
        corridorMeters: Int,
        limit: Int,
        categoryLabelOverride: String? = null
    ): List<PoiResultItem> {
        if (!isOnlineAllowedProvider() || forwardSlice.isEmpty()) return emptyList()
        val padDeg = (corridorMeters / 111_320.0).coerceIn(0.015, 0.25)
        val minLat = forwardSlice.minOf { it.latitude } - padDeg
        val maxLat = forwardSlice.maxOf { it.latitude } + padDeg
        val minLon = forwardSlice.minOf { it.longitude } - padDeg
        val maxLon = forwardSlice.maxOf { it.longitude } + padDeg
        return try {
            val viewbox = String.format(Locale.US, "%.5f,%.5f,%.5f,%.5f", minLon, maxLat, maxLon, minLat)
            val countryCode = countryCodeResolver?.invoke(userLat, userLon)
            val encodedQ = URLEncoder.encode(query, "UTF-8")
            val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&namedetails=1&extratags=1&bounded=1&viewbox=$viewbox&limit=$limit&q=$encodedQ"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Accept-Language", acceptLanguageHeader(countryCode))
                .build()
            withNominatimThrottle {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        parseNominatimSearchResponse(
                            rawJson = resp.body?.string().orEmpty(),
                            nearLat = userLat,
                            nearLon = userLon,
                            routePolyline = forwardSlice,
                            categoryLabelOverride = categoryLabelOverride
                        ).filter { poi ->
                            val perp = (poi.detourMeters ?: Double.MAX_VALUE) / 2.0
                            perp <= corridorMeters * 1.5
                        }
                    } else {
                        emptyList()
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        const val USER_AGENT = "KurveCounter/1.0 (Android)"
        const val MAX_CACHE_ENTRIES = 120
        const val DEFAULT_CACHE_TTL_MS = 900_000L
        const val CORE_CACHE_TTL_MS = 21_600_000L
        const val DOWNLOADED_AREA_CACHE_TTL_MS = 31_536_000_000L
        const val PERSISTENT_OFFLINE_DISK_TTL_MS = 31_536_000_000L
        const val CORRIDOR_CACHE_TTL_MS = 300_000L
        const val REVERSE_CACHE_TTL_MS = 1_800_000L
        const val MIN_DISK_CACHE_MB = 16
        const val MAX_DISK_CACHE_MB = 4096
        const val DEFAULT_DISK_CACHE_MB = 256
        const val REGIONAL_SEARCH_RADIUS_METERS = 500_000
        private const val NOMINATIM_MIN_INTERVAL_MS = 1_150L
        private const val OVERPASS_MIN_INTERVAL_MS = 400L
        private const val PHOTON_MIN_INTERVAL_MS = 200L
        private val nominatimMutex = Mutex()
        @Volatile
        private var lastNominatimCallMs: Long = Long.MIN_VALUE
        private val overpassSemaphore = Semaphore(1)
        @Volatile
        private var lastOverpassCallMs: Long = Long.MIN_VALUE
        private val photonSemaphore = Semaphore(2)
        private val photonPaceMutex = Mutex()
        @Volatile
        private var lastPhotonCallMs: Long = Long.MIN_VALUE

        private fun monotonicNowMs(): Long = try {
            val rt = android.os.SystemClock.elapsedRealtime()
            if (rt > 0L) rt else System.nanoTime() / 1_000_000L
        } catch (_: Throwable) {
            System.nanoTime() / 1_000_000L
        }
        private const val MAX_WARM_LOAD_TILES = 60
        private const val TILE_BUCKET_SLACK_METERS = 600.0
        private const val PREFETCH_DEDUP_DISTANCE_METERS = 3_000.0
        private const val SPATIAL_GRID_DEG = 0.005
        private const val REVERSE_GRID_DEG = 0.0005
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val OVERPASS_REGEX_SPECIAL_CHARS = Regex("""([\\.\^\$\*\+\?\(\)\[\]\{\}\|"])""")

        private fun tokenizeWildcardQuery(rawQuery: String): List<String> =
            rawQuery.trim()
                .lowercase(Locale.ROOT)
                .split(WHITESPACE_REGEX)
                .filter { it.isNotEmpty() }

        fun matchesWildcardQuery(poi: PoiResultItem, rawQuery: String): Boolean {
            val tokens = tokenizeWildcardQuery(rawQuery)
            if (tokens.isEmpty()) return false
            val nameLower = poi.name.lowercase(Locale.ROOT)
            val localLower = poi.localName.lowercase(Locale.ROOT)
            val englishLower = poi.englishName?.lowercase(Locale.ROOT).orEmpty()
            val addressLower = poi.address.lowercase(Locale.ROOT)
            return tokens.all { token ->
                nameLower.contains(token) ||
                    localLower.contains(token) ||
                    englishLower.contains(token) ||
                    addressLower.contains(token)
            }
        }

        fun buildOverpassWildcardRegexQuery(
            rawQuery: String,
            centerLat: Double,
            centerLon: Double,
            radiusMeters: Int = 200_000,
            limit: Int = 25
        ): String {
            val trimmed = rawQuery.trim()
            if (trimmed.length < 2) return ""
            val escaped = trimmed
                .replace("\r", " ")
                .replace("\n", " ")
                .replace(OVERPASS_REGEX_SPECIAL_CHARS) { "\\${it.value}" }
            val safeRadius = radiusMeters.coerceAtLeast(1)
            val safeLimit = limit.coerceAtLeast(1)
            return String.format(
                Locale.US,
                "[out:json][timeout:8];(\n nwr[\"name\"~\"%s\",i](around:%d,%.5f,%.5f);\n nwr[\"name:en\"~\"%s\",i](around:%d,%.5f,%.5f);\n);out center tags %d;",
                escaped, safeRadius, centerLat, centerLon,
                escaped, safeRadius, centerLat, centerLon,
                safeLimit
            )
        }

        fun rankAndFilterRegionalWildcardResults(
            items: List<PoiResultItem>,
            rawQuery: String,
            biasLat: Double?,
            biasLon: Double?,
            regionalRadiusMeters: Double = 500_000.0
        ): List<PoiResultItem> {
            if (items.isEmpty()) return emptyList()
            val hasBias = isValidCoord(biasLat, biasLon)
            val withDistances = if (hasBias) {
                items.map { item ->
                    val existing = item.distanceMeters?.takeIf { it.isFinite() && it >= 0.0 }
                    if (existing != null) {
                        item
                    } else {
                        val dist = GeoUtils.distanceMeters(biasLat!!, biasLon!!, item.latitude, item.longitude)
                            .takeIf { it.isFinite() && it >= 0.0 }
                        item.copy(
                            distanceMeters = dist,
                            detourDistanceMeters = item.detourDistanceMeters ?: dist
                        )
                    }
                }
            } else {
                items
            }

            val tokens = tokenizeWildcardQuery(rawQuery)
            val normQuery = tokens.joinToString(" ")

            fun isWordBoundaryMatch(text: String, token: String): Boolean {
                if (text.isEmpty() || token.isEmpty()) return false
                var idx = text.indexOf(token)
                while (idx >= 0) {
                    if (idx == 0) return true
                    val prev = text[idx - 1]
                    if (!prev.isLetterOrDigit()) return true
                    idx = text.indexOf(token, idx + 1)
                }
                return false
            }

            fun matchRankKey(item: PoiResultItem): Triple<Int, Int, Double> {
                val dist = item.distanceMeters?.takeIf { it.isFinite() && it >= 0.0 } ?: Double.MAX_VALUE
                if (tokens.isEmpty()) return Triple(1, 3, dist)

                val nameFields = listOfNotNull(item.name, item.localName, item.englishName)
                    .map { it.trim().lowercase(Locale.ROOT) }
                    .filter { it.isNotEmpty() }

                val allInName = tokens.all { tok -> nameFields.any { it.contains(tok) } }
                val nameTier = if (allInName) 0 else 1

                val boundaryBonus = if (allInName) {
                    when {
                        nameFields.any { it == normQuery } -> 0
                        nameFields.any { it.startsWith(normQuery) } -> 1
                        tokens.all { tok -> nameFields.any { isWordBoundaryMatch(it, tok) } } -> 2
                        nameFields.any { it.startsWith(tokens.first()) } -> 2
                        else -> 3
                    }
                } else {
                    val addr = item.address.trim().lowercase(Locale.ROOT)
                    val allFields = nameFields + addr
                    when {
                        addr.startsWith(normQuery) -> 2
                        tokens.all { tok -> allFields.any { isWordBoundaryMatch(it, tok) } } -> 2
                        else -> 3
                    }
                }
                return Triple(nameTier, boundaryBonus, dist)
            }

            val matchComparator = compareBy<PoiResultItem>(
                { matchRankKey(it).first },
                { matchRankKey(it).second },
                { matchRankKey(it).third },
                { it.formattedBilingualName().lowercase(Locale.ROOT) }
            )
            val distanceComparator = compareBy<PoiResultItem>(
                { it.distanceMeters?.takeIf { d -> d.isFinite() && d >= 0.0 } ?: Double.MAX_VALUE },
                { it.formattedBilingualName().lowercase(Locale.ROOT) }
            )

            if (!hasBias) {
                val (matches, others) = withDistances.partition { matchesWildcardQuery(it, rawQuery) }
                return matches.sortedWith(matchComparator) + others.sortedWith(distanceComparator)
            }

            val regionalMatches = mutableListOf<PoiResultItem>()
            val regionalOthers = mutableListOf<PoiResultItem>()
            val distantMatches = mutableListOf<PoiResultItem>()
            val distantOthers = mutableListOf<PoiResultItem>()

            for (item in withDistances) {
                val dist = item.distanceMeters?.takeIf { it.isFinite() && it >= 0.0 } ?: Double.MAX_VALUE
                val isRegional = dist <= regionalRadiusMeters
                val isMatch = matchesWildcardQuery(item, rawQuery)
                when {
                    isRegional && isMatch -> regionalMatches += item
                    isRegional -> regionalOthers += item
                    isMatch -> distantMatches += item
                    else -> distantOthers += item
                }
            }

            val sortedRegionalMatches = regionalMatches.sortedWith(matchComparator)
            val sortedRegionalOthers = regionalOthers.sortedWith(distanceComparator)
            val sortedDistantMatches = distantMatches.sortedWith(matchComparator)
            val sortedDistantOthers = distantOthers.sortedWith(distanceComparator)

            return when {
                sortedRegionalMatches.size >= 2 -> sortedRegionalMatches + sortedRegionalOthers
                sortedRegionalMatches.size == 1 ->
                    sortedRegionalMatches + sortedRegionalOthers + sortedDistantMatches + sortedDistantOthers
                else -> sortedDistantMatches + sortedRegionalOthers + sortedDistantOthers
            }
        }

        val CORE_PREFETCH_CATEGORIES = listOf(
            OsmPoiCategory.FUEL,
            OsmPoiCategory.RESTAURANT,
            OsmPoiCategory.CAFE,
            OsmPoiCategory.VIEWPOINT,
            OsmPoiCategory.SIGHTS,
            OsmPoiCategory.HOTEL
        )

        val OVERPASS_MIRRORS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://lz4.overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter"
        )
        val PROGRESSIVE_RADII_METERS = listOf(2_500, 8_000, 20_000)
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val diskJson = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }

        internal data class TileMeta(
            val category: OsmPoiCategory,
            val latBucket: Long,
            val lonBucket: Long,
            val radiusMeters: Int,
            val itemCount: Int
        )

        internal fun parseTileMeta(fileName: String): TileMeta? {
            if (!fileName.startsWith("tile_") || !fileName.endsWith(".json")) return null
            val body = fileName.removePrefix("tile_").removeSuffix(".json")
            val category = OsmPoiCategory.entries.firstOrNull { body.startsWith("${it.code}_") } ?: return null
            val parts = body.removePrefix("${category.code}_").split("_")
            if (parts.size < 4) return null
            val latB = parts[0].toLongOrNull() ?: return null
            val lonB = parts[1].toLongOrNull() ?: return null
            val radB = parts[2].toIntOrNull() ?: return null
            val count = parts[3].removePrefix("n").toIntOrNull() ?: return null
            return TileMeta(category, latB, lonB, radB, count)
        }

        internal fun ttlForCategory(category: OsmPoiCategory, isDownloadedArea: Boolean = false): Long = when {
            isDownloadedArea -> DOWNLOADED_AREA_CACHE_TTL_MS
            category in CORE_PREFETCH_CATEGORIES -> CORE_CACHE_TTL_MS
            else -> DEFAULT_CACHE_TTL_MS
        }

        internal fun spatialBucket(lat: Double, lon: Double, gridDeg: Double = SPATIAL_GRID_DEG): String {
            val latBucket = (lat / gridDeg).roundToLong()
            val lonBucket = (lon / gridDeg).roundToLong()
            return "$latBucket,$lonBucket"
        }

        internal fun radiusBucket(radiusMeters: Int): Int = ((radiusMeters + 499) / 500) * 500

        internal fun categoryCacheKey(
            category: OsmPoiCategory,
            lat: Double,
            lon: Double,
            radiusMeters: Int
        ): String = "cat:${category.code}:${spatialBucket(lat, lon)}:${radiusBucket(radiusMeters)}"

        internal fun placesCacheKey(
            normalizedQuery: String,
            nearLat: Double?,
            nearLon: Double?,
            radiusMeters: Int
        ): String {
            val spatialPart = if (nearLat != null && nearLon != null) spatialBucket(nearLat, nearLon) else "global"
            val radiusPart = if (nearLat != null && nearLon != null) radiusBucket(radiusMeters) else 0
            return "places:$normalizedQuery:$spatialPart:$radiusPart"
        }

        internal fun corridorCacheKey(
            category: OsmPoiCategory?,
            query: String?,
            start: RoutePoint,
            end: RoutePoint,
            corridorMeters: Int,
            maxAheadKm: Double
        ): String {
            val catPart = category?.code.orEmpty()
            val qPart = query?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val startPart = spatialBucket(start.latitude, start.longitude)
            val endPart = spatialBucket(end.latitude, end.longitude)
            return "corridor:$catPart:$qPart:$startPart:$endPart:$corridorMeters:${maxAheadKm.toInt()}"
        }

        internal fun recomputeDistancesAndSort(
            items: List<PoiResultItem>,
            centerLat: Double,
            centerLon: Double,
            sortByDetour: Boolean = false
        ): List<PoiResultItem> {
            val updated = items.map { item ->
                val newDist = GeoUtils.distanceMeters(centerLat, centerLon, item.latitude, item.longitude)
                    .takeIf { it.isFinite() }
                item.copy(
                    distanceMeters = newDist,
                    detourDistanceMeters = item.detourMeters ?: newDist
                )
            }
            return if (sortByDetour) {
                updated.sortedWith(
                    compareBy<PoiResultItem> {
                        (it.detourMeters ?: it.detourDistanceMeters)?.takeIf { d -> d.isFinite() } ?: Double.MAX_VALUE
                    }.thenBy {
                        it.distanceMeters?.takeIf { d -> d.isFinite() } ?: Double.MAX_VALUE
                    }
                )
            } else {
                updated.sortedWith(
                    compareBy<PoiResultItem> {
                        (it.distanceMeters ?: it.detourDistanceMeters)?.takeIf { d -> d.isFinite() } ?: Double.MAX_VALUE
                    }.thenBy { it.formattedBilingualName().lowercase() }
                )
            }
        }

        private fun isValidCoord(lat: Double?, lon: Double?): Boolean =
            lat != null && lon != null &&
                lat.isFinite() && lon.isFinite() &&
                lat in -90.0..90.0 && lon in -180.0..180.0 &&
                !(kotlin.math.abs(lat) < 0.0001 && kotlin.math.abs(lon) < 0.0001)

        fun buildProgressiveRadii(maxRadiusMeters: Int): List<Int> {
            val capped = maxRadiusMeters.coerceIn(500, 50_000)
            val steps = PROGRESSIVE_RADII_METERS.filter { it < capped } + capped
            return steps.distinct()
        }

        private val WAT_WORD_REGEX = Regex("""\bwat\b""")

        fun inferCategoryFromQuery(query: String?): OsmPoiCategory? {
            val q = query?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (q.isEmpty()) return null
            return when {
                q.contains("coffee") || q.contains("cafe") || q.contains("káva") || q.contains("kava") ||
                    q.contains("espresso") || q.contains("กาแฟ") || q.contains("คาเฟ่") -> OsmPoiCategory.CAFE
                q.contains("fuel") || q.contains("gas") || q.contains("petrol") || q.contains("benz") ||
                    q.contains("palivo") || q.contains("ปั๊ม") || q.contains("น้ำมัน") -> OsmPoiCategory.FUEL
                q.contains("hotel") || q.contains("motel") || q.contains("hostel") || q.contains("resort") ||
                    q.contains("ubytov") || q.contains("โรงแรม") || q.contains("ที่พัก") -> OsmPoiCategory.HOTEL
                q.contains("restaurant") || q.contains("food") || q.contains("jedlo") || q.contains("reštaur") ||
                    q.contains("eat") || q.contains("ร้านอาหาร") || q.contains("อาหาร") -> OsmPoiCategory.RESTAURANT
                q.contains("viewpoint") || q.contains("vyhliad") || q.contains("scenic") ||
                    q.contains("จุดชมวิว") || q.contains("มุมมอง") -> OsmPoiCategory.VIEWPOINT
                q.contains("moto") || q.contains("repair") || q.contains("servis") ||
                    q.contains("ซ่อมมอเตอร์ไซค์") -> OsmPoiCategory.MOTO_SHOP
                q.contains("parking") || q.contains("parkov") || q.contains("ที่จอดรถ") -> OsmPoiCategory.PARKING
                q.contains("hospital") || q.contains("clinic") || q.contains("pharmacy") || q.contains("nemocn") ||
                    q.contains("โรงพยาบาล") || q.contains("คลินิก") -> OsmPoiCategory.HOSPITAL
                q.contains("monument") || q.contains("memorial") || q.contains("temple") ||
                    WAT_WORD_REGEX.containsMatchIn(q) || q.contains("castle") || q.contains("ruins") ||
                    q.contains("museum") || q.contains("waterfall") || q.contains("sight") ||
                    q.contains("attraction") || q.contains("pamiatk") || q.contains("hrad") ||
                    q.contains("vodopad") || q.contains("vodopád") ||
                    q.contains("วัด") || q.contains("น้ำตก") || q.contains("อนุสาวรีย์") ||
                    q.contains("สถานที่ท่องเที่ยว") -> OsmPoiCategory.SIGHTS
                else -> null
            }
        }

        fun localPoiKeywordForCountry(category: OsmPoiCategory, countryCode: String?): String? {
            val code = countryCode?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
            return when (code) {
                "TH" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "จุดชมวิว"
                    OsmPoiCategory.CAFE -> "กาแฟ"
                    OsmPoiCategory.FUEL -> "ปั๊มน้ำมัน"
                    OsmPoiCategory.RESTAURANT -> "ร้านอาหาร"
                    OsmPoiCategory.HOTEL -> "โรงแรม"
                    OsmPoiCategory.SIGHTS -> "วัด"
                    OsmPoiCategory.MOTO_SHOP -> "ร้านซ่อมมอเตอร์ไซค์"
                    OsmPoiCategory.PARKING -> "ที่จอดรถ"
                    OsmPoiCategory.HOSPITAL -> "โรงพยาบาล"
                }
                "VN" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "điểm ngắm cảnh"
                    OsmPoiCategory.CAFE -> "cà phê"
                    OsmPoiCategory.FUEL -> "trạm xăng"
                    OsmPoiCategory.RESTAURANT -> "nhà hàng"
                    OsmPoiCategory.HOTEL -> "khách sạn"
                    OsmPoiCategory.SIGHTS -> "chùa"
                    OsmPoiCategory.MOTO_SHOP -> "sửa xe máy"
                    OsmPoiCategory.PARKING -> "bãi đỗ xe"
                    OsmPoiCategory.HOSPITAL -> "bệnh viện"
                }
                "LA" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "ຈຸດຊົມວິວ"
                    OsmPoiCategory.CAFE -> "ກາເຟ"
                    OsmPoiCategory.FUEL -> "ປ້ຳນ້ຳມັນ"
                    OsmPoiCategory.RESTAURANT -> "ຮ້ານອາຫານ"
                    OsmPoiCategory.HOTEL -> "ໂຮງແຮມ"
                    OsmPoiCategory.SIGHTS -> "ວັດ"
                    OsmPoiCategory.MOTO_SHOP -> "ສ້ອມແປງລົດຈັກ"
                    OsmPoiCategory.PARKING -> "ບ່ອນຈອດລົດ"
                    OsmPoiCategory.HOSPITAL -> "ໂຮງໝໍ"
                }
                "ID" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "gardu pandang"
                    OsmPoiCategory.CAFE -> "kopi"
                    OsmPoiCategory.FUEL -> "pom bensin"
                    OsmPoiCategory.RESTAURANT -> "restoran"
                    OsmPoiCategory.HOTEL -> "hotel"
                    OsmPoiCategory.SIGHTS -> "wisata"
                    OsmPoiCategory.MOTO_SHOP -> "bengkel motor"
                    OsmPoiCategory.PARKING -> "parkir"
                    OsmPoiCategory.HOSPITAL -> "rumah sakit"
                }
                "MY" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "menara tinjau"
                    OsmPoiCategory.CAFE -> "kopi"
                    OsmPoiCategory.FUEL -> "stesen minyak"
                    OsmPoiCategory.RESTAURANT -> "restoran"
                    OsmPoiCategory.HOTEL -> "hotel"
                    OsmPoiCategory.SIGHTS -> "tarikan pelancong"
                    OsmPoiCategory.MOTO_SHOP -> "kedai motosikal"
                    OsmPoiCategory.PARKING -> "tempat letak kereta"
                    OsmPoiCategory.HOSPITAL -> "hospital"
                }
                "SK" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "vyhliadka"
                    OsmPoiCategory.CAFE -> "kaviareň"
                    OsmPoiCategory.FUEL -> "čerpacia stanica"
                    OsmPoiCategory.RESTAURANT -> "reštaurácia"
                    OsmPoiCategory.HOTEL -> "hotel"
                    OsmPoiCategory.SIGHTS -> "pamiatka"
                    OsmPoiCategory.MOTO_SHOP -> "motoservis"
                    OsmPoiCategory.PARKING -> "parkovisko"
                    OsmPoiCategory.HOSPITAL -> "nemocnica"
                }
                "CZ" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "vyhlídka"
                    OsmPoiCategory.CAFE -> "kavárna"
                    OsmPoiCategory.FUEL -> "čerpací stanice"
                    OsmPoiCategory.RESTAURANT -> "restaurace"
                    OsmPoiCategory.HOTEL -> "hotel"
                    OsmPoiCategory.SIGHTS -> "památka"
                    OsmPoiCategory.MOTO_SHOP -> "motoservis"
                    OsmPoiCategory.PARKING -> "parkoviště"
                    OsmPoiCategory.HOSPITAL -> "nemocnice"
                }
                "DE", "AT", "CH" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "Aussichtspunkt"
                    OsmPoiCategory.CAFE -> "Café"
                    OsmPoiCategory.FUEL -> "Tankstelle"
                    OsmPoiCategory.RESTAURANT -> "Restaurant"
                    OsmPoiCategory.HOTEL -> "Hotel"
                    OsmPoiCategory.SIGHTS -> "Sehenswürdigkeit"
                    OsmPoiCategory.MOTO_SHOP -> "Motorradwerkstatt"
                    OsmPoiCategory.PARKING -> "Parkplatz"
                    OsmPoiCategory.HOSPITAL -> "Krankenhaus"
                }
                "FR" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "belvédère"
                    OsmPoiCategory.CAFE -> "café"
                    OsmPoiCategory.FUEL -> "station-service"
                    OsmPoiCategory.RESTAURANT -> "restaurant"
                    OsmPoiCategory.HOTEL -> "hôtel"
                    OsmPoiCategory.SIGHTS -> "monument"
                    OsmPoiCategory.MOTO_SHOP -> "atelier moto"
                    OsmPoiCategory.PARKING -> "parking"
                    OsmPoiCategory.HOSPITAL -> "hôpital"
                }
                "IT" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "belvedere"
                    OsmPoiCategory.CAFE -> "bar"
                    OsmPoiCategory.FUEL -> "benzinaio"
                    OsmPoiCategory.RESTAURANT -> "ristorante"
                    OsmPoiCategory.HOTEL -> "albergo"
                    OsmPoiCategory.SIGHTS -> "monumento"
                    OsmPoiCategory.MOTO_SHOP -> "officina moto"
                    OsmPoiCategory.PARKING -> "parcheggio"
                    OsmPoiCategory.HOSPITAL -> "ospedale"
                }
                "ES" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "mirador"
                    OsmPoiCategory.CAFE -> "cafetería"
                    OsmPoiCategory.FUEL -> "gasolinera"
                    OsmPoiCategory.RESTAURANT -> "restaurante"
                    OsmPoiCategory.HOTEL -> "hotel"
                    OsmPoiCategory.SIGHTS -> "monumento"
                    OsmPoiCategory.MOTO_SHOP -> "taller de motos"
                    OsmPoiCategory.PARKING -> "aparcamiento"
                    OsmPoiCategory.HOSPITAL -> "hospital"
                }
                "PL" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "punkt widokowy"
                    OsmPoiCategory.CAFE -> "kawiarnia"
                    OsmPoiCategory.FUEL -> "stacja paliw"
                    OsmPoiCategory.RESTAURANT -> "restauracja"
                    OsmPoiCategory.HOTEL -> "hotel"
                    OsmPoiCategory.SIGHTS -> "zabytek"
                    OsmPoiCategory.MOTO_SHOP -> "serwis motocyklowy"
                    OsmPoiCategory.PARKING -> "parking"
                    OsmPoiCategory.HOSPITAL -> "szpital"
                }
                "HU" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "kilátó"
                    OsmPoiCategory.CAFE -> "kávézó"
                    OsmPoiCategory.FUEL -> "benzinkút"
                    OsmPoiCategory.RESTAURANT -> "étterem"
                    OsmPoiCategory.HOTEL -> "szálloda"
                    OsmPoiCategory.SIGHTS -> "látnivaló"
                    OsmPoiCategory.MOTO_SHOP -> "motorszerviz"
                    OsmPoiCategory.PARKING -> "parkoló"
                    OsmPoiCategory.HOSPITAL -> "kórház"
                }
                "JP" -> when (category) {
                    OsmPoiCategory.VIEWPOINT -> "展望台"
                    OsmPoiCategory.CAFE -> "カフェ"
                    OsmPoiCategory.FUEL -> "ガソリンスタンド"
                    OsmPoiCategory.RESTAURANT -> "レストラン"
                    OsmPoiCategory.HOTEL -> "ホテル"
                    OsmPoiCategory.SIGHTS -> "観光"
                    OsmPoiCategory.MOTO_SHOP -> "バイクショップ"
                    OsmPoiCategory.PARKING -> "駐車場"
                    OsmPoiCategory.HOSPITAL -> "病院"
                }
                else -> null
            }
        }

        fun resolveSearchQueriesForLocation(
            rawQuery: String,
            inferredCategory: OsmPoiCategory?,
            countryCode: String?
        ): List<String> {
            if (inferredCategory != null) {
                return listOfNotNull(
                    inferredCategory.fallbackQuery,
                    localPoiKeywordForCountry(inferredCategory, countryCode)
                ).distinctBy { it.lowercase(Locale.ROOT) }
            }
            return listOf(rawQuery.trim())
        }

        internal fun acceptLanguageHeader(countryCode: String?): String {
            val localLang = when (countryCode?.trim()?.uppercase(Locale.ROOT)) {
                "TH" -> "th"
                "VN" -> "vi"
                "LA" -> "lo"
                "ID" -> "id"
                "MY" -> "ms"
                "SK" -> "sk"
                "CZ" -> "cs"
                "DE", "AT", "CH" -> "de"
                "FR" -> "fr"
                "IT" -> "it"
                "ES" -> "es"
                "PL" -> "pl"
                "HU" -> "hu"
                "JP" -> "ja"
                else -> null
            }
            return if (localLang != null) "en,$localLang;q=0.9" else "en"
        }

        fun sampleRoutePoints(routePolyline: List<RoutePoint>, maxPoints: Int = 16): List<RoutePoint> {
            if (routePolyline.size <= maxPoints) return routePolyline
            val safeMax = maxPoints.coerceAtLeast(2)
            val result = ArrayList<RoutePoint>(safeMax)
            val lastIdx = routePolyline.lastIndex
            for (i in 0 until safeMax) {
                val idx = ((i.toDouble() / (safeMax - 1)) * lastIdx).toInt().coerceIn(0, lastIdx)
                result.add(routePolyline[idx])
            }
            return result
        }

        fun buildOverpassNearbyQuery(
            category: OsmPoiCategory,
            centerLat: Double,
            centerLon: Double,
            radiusMeters: Int
        ): String {
            val filters = category.overpassTagFilters()
            val clauses = filters.joinToString("\n") { tagFilter ->
                String.format(
                    Locale.US,
                    "  node%s(around:%d,%.5f,%.5f);\n  way%s(around:%d,%.5f,%.5f);",
                    tagFilter, radiusMeters, centerLat, centerLon,
                    tagFilter, radiusMeters, centerLat, centerLon
                )
            }
            return "[out:json][timeout:10];\n(\n$clauses\n);\nout center tags 200;"
        }

        fun buildOverpassCorridorQuery(
            category: OsmPoiCategory?,
            freeTextQuery: String?,
            sampledPoints: List<RoutePoint>,
            corridorMeters: Int
        ): String? {
            if (sampledPoints.isEmpty()) return null
            val coordsList = sampledPoints.joinToString(",") { pt ->
                String.format(Locale.US, "%.5f,%.5f", pt.latitude, pt.longitude)
            }
            val filters = when {
                category != null -> category.overpassTagFilters()
                !freeTextQuery.isNullOrBlank() -> {
                    val escaped = freeTextQuery.replace("\\", "").replace("\"", "").replace("'", "")
                    if (escaped.isBlank()) return null
                    listOf("""["name"~"$escaped",i]""", """["name:en"~"$escaped",i]""")
                }
                else -> return null
            }
            val clauses = filters.joinToString("\n") { tagFilter ->
                "  node$tagFilter(around:$corridorMeters,$coordsList);\n  way$tagFilter(around:$corridorMeters,$coordsList);"
            }
            return "[out:json][timeout:12];\n(\n$clauses\n);\nout center tags 150;"
        }

        fun mergeAndDeduplicatePois(
            items: List<PoiResultItem>,
            sortByDetour: Boolean = false
        ): List<PoiResultItem> {
            fun pickText(a: String?, b: String?): String? =
                a?.takeIf { it.isNotBlank() } ?: b?.takeIf { it.isNotBlank() }

            val deduped = mutableListOf<PoiResultItem>()
            for (candidate in items) {
                if (!candidate.latitude.isFinite() || !candidate.longitude.isFinite()) continue
                val existingIdx = deduped.indexOfFirst { existing ->
                    val dist = GeoUtils.distanceMeters(
                        existing.latitude, existing.longitude,
                        candidate.latitude, candidate.longitude
                    )
                    if (!dist.isFinite() || dist > 60.0) return@indexOfFirst false
                    val sameName = existing.localName.equals(candidate.localName, ignoreCase = true) ||
                        (!existing.englishName.isNullOrBlank() && existing.englishName.equals(candidate.englishName, ignoreCase = true)) ||
                        existing.name.equals(candidate.name, ignoreCase = true)
                    sameName || dist <= 25.0
                }
                if (existingIdx < 0) {
                    deduped.add(candidate)
                } else {
                    val prev = deduped[existingIdx]
                    val mergedLocal = prev.localName.ifBlank { candidate.localName }
                    val mergedEnglish = pickText(prev.englishName, candidate.englishName)
                    val mergedAddress = if (candidate.address.length > prev.address.length) candidate.address else prev.address
                    val mergedDist = listOfNotNull(prev.distanceMeters, candidate.distanceMeters).minOrNull()
                    val mergedDetour = listOfNotNull(prev.detourMeters ?: prev.detourDistanceMeters, candidate.detourMeters ?: candidate.detourDistanceMeters).minOrNull()
                    val mergedReviews = if (prev.reviews.isNotEmpty()) prev.reviews else candidate.reviews
                    deduped[existingIdx] = prev.copy(
                        name = PoiResultItem.formatBilingualPair(mergedLocal, mergedEnglish, prev.name),
                        localName = mergedLocal,
                        englishName = mergedEnglish,
                        address = mergedAddress,
                        distanceMeters = mergedDist,
                        detourDistanceMeters = mergedDetour,
                        detourMeters = mergedDetour,
                        openingHours = pickText(prev.openingHours, candidate.openingHours),
                        phone = pickText(prev.phone, candidate.phone),
                        website = pickText(prev.website, candidate.website),
                        cuisine = pickText(prev.cuisine, candidate.cuisine),
                        description = pickText(prev.description, candidate.description),
                        photoUrl = pickText(prev.photoUrl, candidate.photoUrl),
                        wikipediaTag = pickText(prev.wikipediaTag, candidate.wikipediaTag),
                        rating = prev.rating ?: candidate.rating,
                        userRatingCount = prev.userRatingCount ?: candidate.userRatingCount,
                        reviews = mergedReviews
                    )
                }
            }
            return if (sortByDetour) {
                deduped.sortedWith(
                    compareBy<PoiResultItem> {
                        (it.detourMeters ?: it.detourDistanceMeters)?.takeIf { d -> d.isFinite() } ?: Double.MAX_VALUE
                    }.thenBy {
                        it.distanceMeters?.takeIf { d -> d.isFinite() } ?: Double.MAX_VALUE
                    }
                )
            } else {
                deduped.sortedWith(
                    compareBy<PoiResultItem> {
                        (it.distanceMeters ?: it.detourDistanceMeters)?.takeIf { d -> d.isFinite() } ?: Double.MAX_VALUE
                    }.thenBy { it.formattedBilingualName().lowercase() }
                )
            }
        }

        fun parsePhotonSearchResponse(
            rawJson: String,
            nearLat: Double? = null,
            nearLon: Double? = null,
            categoryLabelOverride: String? = null
        ): List<PoiResultItem> {
            if (rawJson.isBlank()) return emptyList()
            val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
            val features = root["features"]?.jsonArray.orEmpty()
            val seen = mutableSetOf<String>()
            return features.mapNotNull { el ->
                val obj = el.jsonObject
                val props = obj["properties"]?.jsonObject ?: return@mapNotNull null
                val coords = obj["geometry"]?.jsonObject?.get("coordinates")?.jsonArray ?: return@mapNotNull null
                val lon = coords.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                val lat = coords.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                if (!lat.isFinite() || !lon.isFinite()) return@mapNotNull null

                val localName = props["name"]?.jsonPrimitive?.content?.trim().orEmpty()
                    .ifBlank { props["street"]?.jsonPrimitive?.content?.trim().orEmpty() }
                    .ifBlank { props["city"]?.jsonPrimitive?.content?.trim().orEmpty() }
                    .ifBlank { return@mapNotNull null }
                val englishName = props["name:en"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
                    ?: props["int_name"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
                val bilingual = PoiResultItem.formatBilingualPair(localName, englishName, localName)

                val addressParts = listOfNotNull(
                    props["street"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() && !it.equals(localName, true) },
                    props["housenumber"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() },
                    props["city"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() && !it.equals(localName, true) },
                    props["state"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() && !it.equals(localName, true) },
                    props["country"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() && !it.equals(localName, true) }
                ).distinct()

                val osmType = props["osm_type"]?.jsonPrimitive?.content.orEmpty()
                val osmId = props["osm_id"]?.jsonPrimitive?.content.orEmpty()
                val id = if (osmId.isNotBlank()) "photon_${osmType}_$osmId" else "photon_${lat}_$lon"
                if (!seen.add(id)) return@mapNotNull null

                val category = categoryLabelOverride?.takeIf { it.isNotBlank() }
                    ?: props["osm_value"]?.jsonPrimitive?.content?.replace('_', ' ')
                    ?: props["type"]?.jsonPrimitive?.content
                    ?: "Place"

                val distM = if (nearLat != null && nearLon != null && nearLat.isFinite() && nearLon.isFinite()) {
                    GeoUtils.distanceMeters(nearLat, nearLon, lat, lon).takeIf { it.isFinite() }
                } else {
                    null
                }

                PoiResultItem(
                    id = id,
                    name = bilingual,
                    category = category,
                    address = addressParts.joinToString(", "),
                    latitude = lat,
                    longitude = lon,
                    source = PoiLayerSource.OSM_FREE_SEARCH,
                    detourDistanceMeters = distM,
                    localName = localName,
                    englishName = englishName,
                    distanceMeters = distM,
                    detourMeters = null
                )
            }
        }

        fun parsePhotonReverseResponse(rawJson: String): String? {
            val first = parsePhotonSearchResponse(rawJson).firstOrNull() ?: return null
            val display = first.formattedBilingualName()
            return if (first.address.isNotBlank()) "$display, ${first.address}" else display
        }

        fun parseOpenMeteoGeocodingResponse(
            rawJson: String,
            nearLat: Double? = null,
            nearLon: Double? = null
        ): List<PoiResultItem> {
            if (rawJson.isBlank()) return emptyList()
            val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
            val results = root["results"]?.jsonArray.orEmpty()
            val seen = mutableSetOf<String>()
            return results.mapNotNull { el ->
                val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
                val name = runCatching { obj["name"]?.jsonPrimitive?.contentOrNull?.trim() }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val lat = obj["latitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                val lon = obj["longitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                if (!lat.isFinite() || !lon.isFinite()) return@mapNotNull null

                val rawId = runCatching { obj["id"]?.jsonPrimitive?.contentOrNull?.trim() }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                val id = if (rawId != null) "openmeteo_$rawId" else "openmeteo_${lat}_$lon"
                if (!seen.add(id)) return@mapNotNull null

                val country = runCatching { obj["country"]?.jsonPrimitive?.contentOrNull?.trim() }.getOrNull()
                val admin1 = runCatching { obj["admin1"]?.jsonPrimitive?.contentOrNull?.trim() }.getOrNull()
                val admin2 = runCatching { obj["admin2"]?.jsonPrimitive?.contentOrNull?.trim() }.getOrNull()
                val featureCode = runCatching { obj["feature_code"]?.jsonPrimitive?.contentOrNull?.trim() }.getOrNull().orEmpty()

                val address = listOfNotNull(admin2, admin1, country)
                    .filter { it.isNotBlank() && !it.equals(name, true) }
                    .distinct()
                    .joinToString(", ")

                val category = if (featureCode.startsWith("PPL")) "City" else "Place"
                val distM = if (nearLat != null && nearLon != null && nearLat.isFinite() && nearLon.isFinite()) {
                    GeoUtils.distanceMeters(nearLat, nearLon, lat, lon).takeIf { it.isFinite() }
                } else {
                    null
                }

                PoiResultItem(
                    id = id,
                    name = name,
                    category = category,
                    address = address,
                    latitude = lat,
                    longitude = lon,
                    source = PoiLayerSource.OSM_FREE_SEARCH,
                    detourDistanceMeters = distM,
                    localName = name,
                    englishName = null,
                    distanceMeters = distM,
                    detourMeters = null
                )
            }
        }

        fun parseNominatimSearchResponse(
            rawJson: String,
            nearLat: Double? = null,
            nearLon: Double? = null,
            routePolyline: List<RoutePoint> = emptyList(),
            categoryLabelOverride: String? = null
        ): List<PoiResultItem> {
            if (rawJson.isBlank()) return emptyList()
            val arr = runCatching { json.parseToJsonElement(rawJson).jsonArray }.getOrNull() ?: return emptyList()
            val seen = mutableSetOf<String>()
            return arr.mapNotNull { el ->
                val obj = el.jsonObject
                val lat = obj["lat"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@mapNotNull null
                val lon = obj["lon"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@mapNotNull null
                if (!lat.isFinite() || !lon.isFinite()) return@mapNotNull null

                val displayName = obj["display_name"]?.jsonPrimitive?.content?.trim().orEmpty()
                val nameDetails = obj["namedetails"]?.jsonObject
                val rawName = nameDetails?.get("name")?.jsonPrimitive?.content?.trim().orEmpty()
                    .ifBlank { obj["name"]?.jsonPrimitive?.content?.trim().orEmpty() }
                val localName = rawName.ifBlank { displayName.substringBefore(",").trim() }
                    .ifBlank { return@mapNotNull null }
                val englishName = nameDetails?.get("name:en")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
                    ?: nameDetails?.get("int_name")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
                    ?: nameDetails?.get("name:latin")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
                val bilingual = PoiResultItem.formatBilingualPair(localName, englishName, localName)

                val address = if (displayName.contains(",")) {
                    displayName.substringAfter(",").trim()
                } else {
                    ""
                }
                val placeId = obj["place_id"]?.jsonPrimitive?.content ?: "${lat}_$lon"
                val id = "nom_$placeId"
                if (!seen.add(id)) return@mapNotNull null

                val category = categoryLabelOverride?.takeIf { it.isNotBlank() }
                    ?: obj["type"]?.jsonPrimitive?.content?.replace('_', ' ')
                    ?: obj["category"]?.jsonPrimitive?.content
                    ?: "Place"
                val distM = if (nearLat != null && nearLon != null && nearLat.isFinite() && nearLon.isFinite()) {
                    GeoUtils.distanceMeters(nearLat, nearLon, lat, lon).takeIf { it.isFinite() }
                } else {
                    null
                }
                val detourM = if (routePolyline.size >= 2) {
                    (GeoUtils.minDistanceToPolylineMeters(lat, lon, routePolyline).first * 2.0).takeIf { it.isFinite() }
                } else {
                    null
                }
                val meta = extractRichOsmMetadata(obj["extratags"]?.jsonObject)

                PoiResultItem(
                    id = id,
                    name = bilingual,
                    category = category,
                    address = address,
                    latitude = lat,
                    longitude = lon,
                    source = PoiLayerSource.OSM_FREE_SEARCH,
                    detourDistanceMeters = detourM ?: distM,
                    rating = meta.rating,
                    localName = localName,
                    englishName = englishName,
                    distanceMeters = distM,
                    detourMeters = detourM,
                    openingHours = meta.openingHours,
                    phone = meta.phone,
                    website = meta.website,
                    cuisine = meta.cuisine,
                    description = meta.description,
                    photoUrl = meta.photoUrl,
                    wikipediaTag = meta.wikipediaTag
                )
            }
        }

        fun parseNominatimReverseResponse(rawJson: String): String? {
            if (rawJson.isBlank()) return null
            val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
            val nameDetails = obj["namedetails"]?.jsonObject
            val local = nameDetails?.get("name")?.jsonPrimitive?.content?.trim().orEmpty()
                .ifBlank { obj["name"]?.jsonPrimitive?.content?.trim().orEmpty() }
            val english = nameDetails?.get("name:en")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
                ?: nameDetails?.get("int_name")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
                ?: nameDetails?.get("name:latin")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
            val display = obj["display_name"]?.jsonPrimitive?.content?.trim().orEmpty()
            val primary = PoiResultItem.formatBilingualPair(local, english)
            return when {
                primary.isNotBlank() && display.isNotBlank() -> {
                    val rest = display.split(",").drop(1).take(2).joinToString(",").trim()
                    if (rest.isNotBlank() && !primary.contains(rest, ignoreCase = true)) "$primary, $rest" else primary
                }
                primary.isNotBlank() -> primary
                display.isNotBlank() -> display.split(",").take(3).joinToString(",").trim()
                else -> null
            }
        }

        fun buildCombinedCategoriesOverpassQuery(
            categories: List<OsmPoiCategory>,
            centerLat: Double,
            centerLon: Double,
            radiusMeters: Int
        ): String {
            if (categories.isEmpty()) return ""
            val clauses = categories.distinct().flatMap { it.overpassTagFilters() }.joinToString("\n") { tagFilter ->
                String.format(
                    Locale.US,
                    "  node%s(around:%d,%.5f,%.5f);\n  way%s(around:%d,%.5f,%.5f);",
                    tagFilter, radiusMeters, centerLat, centerLon,
                    tagFilter, radiusMeters, centerLat, centerLon
                )
            }
            return "[out:json][timeout:15];\n(\n$clauses\n);\nout center tags 350;"
        }

        fun parseCombinedOverpassResponse(
            rawJson: String,
            categories: List<OsmPoiCategory>,
            centerLat: Double,
            centerLon: Double
        ): Map<OsmPoiCategory, List<PoiResultItem>> {
            if (rawJson.isBlank() || categories.isEmpty()) return emptyMap()
            val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyMap()
            val elements = root["elements"]?.jsonArray.orEmpty()
            val uniqueCats = categories.distinct()
            val buckets = uniqueCats.associateWith { mutableListOf<PoiResultItem>() }
            val seenPerCat = uniqueCats.associateWith { mutableSetOf<String>() }

            for (el in elements) {
                val obj = runCatching { el.jsonObject }.getOrNull() ?: continue
                val tags = obj["tags"]?.jsonObject ?: continue
                for (cat in uniqueCats) {
                    if (!cat.matchesOverpassTags(tags)) continue
                    val item = parseOverpassElement(
                        obj = obj,
                        category = cat,
                        centerLat = centerLat,
                        centerLon = centerLon,
                        routePolyline = emptyList(),
                        categoryLabelOverride = null
                    ) ?: continue
                    if (seenPerCat.getValue(cat).add(item.id)) {
                        buckets.getValue(cat).add(item)
                    }
                }
            }
            return buckets.mapValues { (_, list) ->
                mergeAndDeduplicatePois(list, sortByDetour = false)
            }
        }

        private fun inferWildcardOverpassCategoryLabel(tags: JsonObject?): String {
            if (tags == null) return "Place"
            val keys = listOf("natural", "tourism", "historic", "place", "amenity", "shop", "leisure", "highway")
            for (k in keys) {
                val v = runCatching { tags[k]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() } }.getOrNull()
                if (v != null) {
                    return v.replace('_', ' ').replaceFirstChar { it.uppercase(Locale.ROOT) }
                }
            }
            return "Place"
        }

        private fun parseOverpassElement(
            obj: JsonObject,
            category: OsmPoiCategory?,
            centerLat: Double,
            centerLon: Double,
            routePolyline: List<RoutePoint>,
            categoryLabelOverride: String?
        ): PoiResultItem? {
            val center = obj["center"]?.jsonObject
            val lat = obj["lat"]?.jsonPrimitive?.doubleOrNull
                ?: center?.get("lat")?.jsonPrimitive?.doubleOrNull
                ?: return null
            val lon = obj["lon"]?.jsonPrimitive?.doubleOrNull
                ?: center?.get("lon")?.jsonPrimitive?.doubleOrNull
                ?: return null
            if (!lat.isFinite() || !lon.isFinite()) return null

            val tags = obj["tags"]?.jsonObject
            val englishName = tags?.get("name:en")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
                ?: tags?.get("int_name")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
                ?: tags?.get("name:latin")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
                ?: tags?.get("brand:en")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
            val localName = tags?.get("name")?.jsonPrimitive?.content?.trim().orEmpty()
                .ifBlank { tags?.get("brand")?.jsonPrimitive?.content?.trim().orEmpty() }
                .ifBlank { tags?.get("operator")?.jsonPrimitive?.content?.trim().orEmpty() }
                .ifBlank {
                    categoryLabelOverride?.ifBlank { null }
                        ?: category?.labelEn
                        ?: englishName
                        ?: return null
                }
            val bilingual = PoiResultItem.formatBilingualPair(localName, englishName, localName)

            val addrParts = listOfNotNull(
                tags?.get("addr:street")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() },
                tags?.get("addr:housenumber")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() },
                tags?.get("addr:city")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() },
                tags?.get("opening_hours")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() }
            )

            val elemType = obj["type"]?.jsonPrimitive?.content ?: "node"
            val elemId = obj["id"]?.jsonPrimitive?.content ?: "${lat}_$lon"
            val id = "osm_${elemType}_$elemId"

            val distM = GeoUtils.distanceMeters(centerLat, centerLon, lat, lon).takeIf { it.isFinite() }
            val detourM = if (routePolyline.size >= 2) {
                (GeoUtils.minDistanceToPolylineMeters(lat, lon, routePolyline).first * 2.0)
                    .takeIf { it.isFinite() }
            } else {
                null
            }
            val meta = extractRichOsmMetadata(tags)

            return PoiResultItem(
                id = id,
                name = bilingual,
                category = categoryLabelOverride ?: category?.labelEn ?: inferWildcardOverpassCategoryLabel(tags),
                address = addrParts.joinToString(", "),
                latitude = lat,
                longitude = lon,
                source = PoiLayerSource.OSM_FREE_SEARCH,
                detourDistanceMeters = detourM ?: distM,
                rating = meta.rating,
                localName = localName,
                englishName = englishName,
                distanceMeters = distM,
                detourMeters = detourM,
                openingHours = meta.openingHours,
                phone = meta.phone,
                website = meta.website,
                cuisine = meta.cuisine,
                description = meta.description,
                photoUrl = meta.photoUrl,
                wikipediaTag = meta.wikipediaTag
            )
        }

        internal data class RichOsmMetadata(
            val openingHours: String? = null,
            val phone: String? = null,
            val website: String? = null,
            val cuisine: String? = null,
            val description: String? = null,
            val rating: Double? = null,
            val photoUrl: String? = null,
            val wikipediaTag: String? = null
        )

        internal fun normalizeHttpUrl(rawUrl: String?): String? {
            val trimmed = rawUrl?.trim().orEmpty()
            return when {
                trimmed.startsWith("https://", ignoreCase = true) -> "https://" + trimmed.substring(8)
                trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.substring(7)
                else -> null
            }
        }

        fun resolvePhotoUrlFromTags(imageTag: String?, wikimediaCommonsTag: String?): String? {
            normalizeHttpUrl(imageTag)?.let { return it }
            val rawCommons = wikimediaCommonsTag?.trim().orEmpty()
            if (rawCommons.isNotEmpty()) {
                normalizeHttpUrl(rawCommons)?.let { return it }
                val stripped = when {
                    rawCommons.startsWith("File:", ignoreCase = true) -> rawCommons.substring(5)
                    rawCommons.startsWith("Image:", ignoreCase = true) -> rawCommons.substring(6)
                    else -> rawCommons
                }.trim()
                if (stripped.isNotEmpty()) {
                    val encoded = URLEncoder.encode(stripped.replace(' ', '_'), "UTF-8")
                    return "https://commons.wikimedia.org/wiki/Special:FilePath/$encoded?width=480"
                }
            }
            return null
        }

        internal fun parseStarsRating(starsRaw: String?): Double? {
            val num = starsRaw?.trim()?.toDoubleOrNull() ?: return null
            return if (num.isFinite() && num in 1.0..5.0) num else null
        }

        internal fun extractRichOsmMetadata(tags: JsonObject?): RichOsmMetadata {
            if (tags == null) return RichOsmMetadata()
            fun tag(key: String): String? =
                runCatching { tags[key]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotBlank() } }.getOrNull()

            return RichOsmMetadata(
                openingHours = tag("opening_hours"),
                phone = tag("phone") ?: tag("contact:phone"),
                website = tag("website") ?: tag("contact:website"),
                cuisine = tag("cuisine"),
                description = tag("description"),
                rating = parseStarsRating(tag("stars")),
                photoUrl = resolvePhotoUrlFromTags(tag("image"), tag("wikimedia_commons")),
                wikipediaTag = tag("wikipedia")
            )
        }

        private fun parseOverpassResponseInternal(
            rawJson: String,
            category: OsmPoiCategory?,
            centerLat: Double,
            centerLon: Double,
            routePolyline: List<RoutePoint>,
            categoryLabelOverride: String?
        ): List<PoiResultItem> {
            if (rawJson.isBlank()) return emptyList()
            val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
            val elements = root["elements"]?.jsonArray.orEmpty()
            val seen = mutableSetOf<String>()
            val items = elements.mapNotNull { el ->
                val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
                val item = parseOverpassElement(
                    obj = obj,
                    category = category,
                    centerLat = centerLat,
                    centerLon = centerLon,
                    routePolyline = routePolyline,
                    categoryLabelOverride = categoryLabelOverride
                ) ?: return@mapNotNull null
                if (!seen.add(item.id)) return@mapNotNull null
                item
            }
            return mergeAndDeduplicatePois(items, sortByDetour = routePolyline.size >= 2)
        }

        fun parseOverpassWildcardResponse(
            rawJson: String,
            centerLat: Double,
            centerLon: Double
        ): List<PoiResultItem> = parseOverpassResponseInternal(
            rawJson = rawJson,
            category = null,
            centerLat = centerLat,
            centerLon = centerLon,
            routePolyline = emptyList(),
            categoryLabelOverride = null
        )

        fun parseOverpassResponse(
            rawJson: String,
            category: OsmPoiCategory,
            centerLat: Double,
            centerLon: Double,
            routePolyline: List<RoutePoint> = emptyList(),
            categoryLabelOverride: String? = null
        ): List<PoiResultItem> = parseOverpassResponseInternal(
            rawJson = rawJson,
            category = category,
            centerLat = centerLat,
            centerLon = centerLon,
            routePolyline = routePolyline,
            categoryLabelOverride = categoryLabelOverride
        )
    }
}
