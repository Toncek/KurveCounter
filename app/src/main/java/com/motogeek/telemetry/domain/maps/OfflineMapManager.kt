package com.motogeek.telemetry.domain.maps

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.motogeek.telemetry.BuildConfig
import com.motogeek.telemetry.data.local.TelemetryTrackPointEntity
import com.motogeek.telemetry.domain.poi.OfflineMapPoiProvider
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.domain.telemetry.GpxTelemetryCodec
import com.motogeek.telemetry.service.NetworkCheckResult
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.tan

class UnsupportedMbtilesException : IllegalArgumentException(
    ".mbtiles is not directly supported by MapLibre native PMTiles loader"
)

enum class MapDownloadVersion(
    val code: String,
    val labelEn: String,
    val labelSk: String,
    val subtitleEn: String,
    val subtitleSk: String,
    val labelTh: String = labelEn,
    val subtitleTh: String = subtitleEn
) {
    MAPSFORGE_V5(
        "MAPSFORGE_V5",
        "Mapsforge v5 (.map)",
        "Mapsforge v5 (.map)",
        "Fast official OSM offline vector .map",
        "Oficiálna rýchla offline OSM .map",
        "Mapsforge v5 (.map)",
        "แผนที่เวกเตอร์ออฟไลน์ OSM อย่างเป็นทางการและรวดเร็ว (.map)"
    ),
    OPENANDROMAPS_V5(
        "OPENANDROMAPS_V5",
        "OpenAndroMaps v5 (.map + SRTM)",
        "OpenAndroMaps v5 (.map + SRTM)",
        "Offroad trails + SRTM elevation contours",
        "Offroad trasy + SRTM vrstevnice",
        "OpenAndroMaps v5 (.map + SRTM)",
        "เส้นทางออฟโรด + เส้นชั้นความสูง SRTM"
    ),
    OPENANDROMAPS_V4(
        "OPENANDROMAPS_V4",
        "OpenAndroMaps v4 Legacy (.map)",
        "OpenAndroMaps v4 staršia (.map)",
        "Legacy v4 format with SRTM contours",
        "Staršia v4 verzia s vrstevnicami",
        "OpenAndroMaps v4 รุ่นเก่า (.map)",
        "รูปแบบ v4 รุ่นเก่าพร้อมเส้นชั้นความสูง SRTM"
    ),
    OUTDOOR_TOURING(
        "OUTDOOR_TOURING",
        "Outdoor Touring (Mapy-Style)",
        "Outdoor Touring (Mapy štýl)",
        "Native MapLibre TilePyramid (Outdoor Touring)",
        "Natívny MapLibre TilePyramid (Outdoor Touring)",
        "Outdoor Touring (สไตล์ Mapy)",
        "MapLibre TilePyramid แบบเนทีฟ (Outdoor Touring)"
    ),
    OPENFREEMAP_VECTOR(
        "OPENFREEMAP_VECTOR",
        "OpenFreeMap Vector Pack",
        "OpenFreeMap vektorový balík",
        "Native MapLibre TilePyramid (Liberty)",
        "Natívny MapLibre TilePyramid (Liberty)",
        "ชุดเวกเตอร์ OpenFreeMap",
        "MapLibre TilePyramid แบบเนทีฟ (Liberty)"
    ),
    OPENFREEMAP_BRIGHT(
        "OPENFREEMAP_BRIGHT",
        "OpenFreeMap Bright Pack",
        "OpenFreeMap Bright balík",
        "Native MapLibre TilePyramid (Bright)",
        "Natívny MapLibre TilePyramid (Bright)",
        "ชุด OpenFreeMap Bright",
        "MapLibre TilePyramid แบบเนทีฟ (Bright)"
    ),
    OPENFREEMAP_POSITRON(
        "OPENFREEMAP_POSITRON",
        "OpenFreeMap Positron Pack",
        "OpenFreeMap Positron balík",
        "Native MapLibre TilePyramid (Positron)",
        "Natívny MapLibre TilePyramid (Positron)",
        "ชุด OpenFreeMap Positron",
        "MapLibre TilePyramid แบบเนทีฟ (Positron)"
    ),
    OSM_STANDARD_RASTER(
        "OSM_STANDARD_RASTER",
        "OpenStreetMap Standard Pack",
        "OpenStreetMap Štandard balík",
        "Offline OSM Standard Raster TilePack",
        "Offline OSM Štandard rastrový balík",
        "ชุดแผนที่ OpenStreetMap มาตรฐาน",
        "ชุดแผนที่ Raster OSM มาตรฐานออฟไลน์"
    ),
    OPENTOPOMAP_TOPO(
        "OPENTOPOMAP_TOPO",
        "OpenTopoMap SRTM Pack",
        "OpenTopoMap SRTM balík",
        "Offline SRTM Topo Raster TilePack",
        "Offline SRTM Topo rastrový balík",
        "ชุดแผนที่ภูมิประเทศ OpenTopoMap SRTM",
        "ชุดแผนที่ Raster ภูมิประเทศ SRTM ออฟไลน์"
    );

    fun label(lang: AppLang): String = lang.pick(labelEn, labelSk, labelTh)

    fun label(langCode: String): String = label(AppLang.fromCode(langCode))

    fun label(isSk: Boolean): String = label(if (isSk) AppLang.SK else AppLang.EN)

    fun subtitle(lang: AppLang): String = lang.pick(subtitleEn, subtitleSk, subtitleTh)

    fun subtitle(langCode: String): String = subtitle(AppLang.fromCode(langCode))

    fun subtitle(isSk: Boolean): String = subtitle(if (isSk) AppLang.SK else AppLang.EN)
}

data class CountryMapSpec(
    val code: String,
    val nameEn: String,
    val nameSk: String,
    val region: String,
    val mapsforgeV5Url: String,
    val openAndroMapsV5Url: String? = null,
    val openAndroMapsV4Url: String? = null,
    val north: Double,
    val south: Double,
    val east: Double,
    val west: Double,
    val brouterSegments: List<String> = emptyList(),
    val nameTh: String = nameEn
) {
    fun name(lang: AppLang): String = lang.pick(nameEn, nameSk, nameTh)

    fun name(langCode: String): String = name(AppLang.fromCode(langCode))

    fun name(isSk: Boolean): String = name(if (isSk) AppLang.SK else AppLang.EN)
}

data class RemoteMapVersionInfo(
    val url: String,
    val lastModified: String?,
    val contentLengthBytes: Long,
    val isAvailable: Boolean
)

data class ProtomapsRegionPreset(
    val id: String,
    val titleEn: String,
    val titleSk: String,
    val subtitle: String,
    val url: String,
    val isSrtmLayer: Boolean = false,
    val supportsDirectPmtilesDownload: Boolean = false,
    val tilePyramidStyleUrl: String? = null,
    val north: Double = 49.65,
    val south: Double = 47.70,
    val east: Double = 22.60,
    val west: Double = 16.80,
    val titleTh: String = titleEn,
    val subtitleSk: String = subtitle,
    val subtitleTh: String = subtitle
) {
    fun title(lang: AppLang): String = lang.pick(titleEn, titleSk, titleTh)

    fun title(langCode: String): String = title(AppLang.fromCode(langCode))

    fun title(isSk: Boolean): String = title(if (isSk) AppLang.SK else AppLang.EN)

    fun subtitle(lang: AppLang): String = lang.pick(subtitle, subtitleSk, subtitleTh)

    fun subtitle(langCode: String): String = subtitle(AppLang.fromCode(langCode))

    fun subtitle(isSk: Boolean): String = subtitle(if (isSk) AppLang.SK else AppLang.EN)
}

data class OfflineMapFileEntry(
    val file: File,
    val name: String,
    val kind: String, // "PMTILES", "SRTM_PMTILES", "STYLE_JSON", "GPX", "KML"
    val sizeBytes: Long,
    val pmtilesUri: String? = null
)

data class PmtilesDownloadState(
    val id: String,
    val filename: String,
    val isDownloading: Boolean = false,
    val progressFraction: Float = 0f,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String? = null
)

data class NativeOfflinePackUi(
    val regionId: Long,
    val name: String,
    val completedResources: Long,
    val requiredResources: Long,
    val completedBytes: Long,
    val isComplete: Boolean,
    val isActive: Boolean
) {
    val progressFraction: Float
        get() = if (requiredResources > 0L) {
            (completedResources.toFloat() / requiredResources.toFloat()).coerceIn(0f, 1f)
        } else if (isComplete) 1f else 0f
}

data class PassiveGpxOverlay(
    val id: String,
    val name: String,
    val colorHex: String,
    val points: List<RoutePoint>,
    val isVisible: Boolean = true
)

object MapLibreInitializer {
    @Volatile
    private var initialized = false

    fun ensureInitialized(context: Context) {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    val appCtx = context.applicationContext
                    runCatching {
                        PersistentStorageManager.restoreVectorDatabaseBeforeMapLibreInit(appCtx)
                    }
                    MapLibre.getInstance(appCtx)
                    runCatching {
                        val offlineManager = OfflineManager.getInstance(appCtx)
                        val ambientCacheBytes = if (BuildConfig.IS_DVR_LAUNCHER) {
                            64L * 1024L * 1024L
                        } else {
                            256L * 1024L * 1024L
                        }
                        offlineManager.setMaximumAmbientCacheSize(ambientCacheBytes, null)
                        offlineManager.setOfflineMapboxTileCountLimit(500_000L)
                    }
                    initialized = true
                }
            }
        }
    }
}

class OfflineMapManager(private val context: Context) {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    private val activeDownloadCalls = ConcurrentHashMap<String, Call>()
    private val activeDownloadJobs = ConcurrentHashMap<String, Job>()
    private val pendingNativeDownloadKeys = ConcurrentHashMap.newKeySet<String>()
    private val inFlightFileTargets = ConcurrentHashMap.newKeySet<String>()

    private fun currentLang(): AppLang =
        AppLang.fromCode(TelemetryPreferences(context).appLanguageCode)

    fun cancelDownload(id: String) {
        activeDownloadCalls.remove(id)?.cancel()
        activeDownloadJobs.remove(id)?.cancel()
        _pmtilesDownloads.value = _pmtilesDownloads.value - id
    }

    /**
     * Dynamically fetches the live worldwide Mapsforge v5 + OpenAndroMaps v5 continent directory
     * indexes and merges them with the built-in curated worldwide catalog so ANY country on Earth
     * (e.g. Thailand, Egypt, Japan, Morocco, Brazil, Australia, etc.) is searchable and downloadable.
     */
    suspend fun refreshWorldwideCatalog(): List<CountryMapSpec> = withContext(Dispatchers.IO) {
        if (!NetworkPolicyGuard.checkOnlineAllowed(context)) {
            return@withContext _worldwideCatalog.value
        }
        val mergedBySlug = LinkedHashMap<String, CountryMapSpec>()
        COUNTRY_CATALOG.forEach { spec ->
            val slug = spec.mapsforgeV5Url.substringAfterLast('/').removeSuffix(".map").lowercase(Locale.US)
            mergedBySlug[slug] = spec
        }

        val mfContinents = listOf(
            "europe" to "Europe",
            "asia" to "Asia",
            "africa" to "Africa",
            "north-america" to "Americas",
            "central-america" to "Americas",
            "south-america" to "Americas",
            "australia-oceania" to "Oceania",
            "russia" to "Europe"
        )
        val oamContinents = listOf("europe", "asia", "africa", "oceania", "southamerica", "canada", "usa")

        val oamByNormName = ConcurrentHashMap<String, Pair<String, String>>() // norm -> (v5Url, v4Url)
        coroutineScope {
            val oamJobs = oamContinents.map { dir ->
                async {
                    val baseV5 = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/$dir/"
                    val baseV4 = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/$dir/"
                    val html = fetchTextOrNull(baseV5).orEmpty()
                    Regex("""href="([A-Za-z0-9_-]+\.zip)"""").findAll(html).forEach { m ->
                        val fname = m.groupValues[1]
                        val norm = fname.removeSuffix(".zip").lowercase(Locale.US).replace('_', '-')
                        oamByNormName.putIfAbsent(norm, (baseV5 + fname) to (baseV4 + fname))
                    }
                }
            }
            val mfJobs = mfContinents.map { (dir, regionLabel) ->
                async {
                    val baseUrl = "https://download.mapsforge.org/maps/v5/$dir/"
                    val html = fetchTextOrNull(baseUrl).orEmpty()
                    val found = mutableListOf<Triple<String, String, String>>()
                    Regex("""href="([a-z0-9-]+)\.map"""").findAll(html).forEach { m ->
                        val slug = m.groupValues[1]
                        found.add(Triple(slug, regionLabel, baseUrl + "$slug.map"))
                    }
                    found
                }
            }
            oamJobs.awaitAll()
            val allMf = mfJobs.awaitAll().flatten()
            for ((slug, regionLabel, mfUrl) in allMf) {
                val existing = mergedBySlug[slug]
                val oamMatch = oamByNormName[slug]
                if (existing != null) {
                    if (existing.openAndroMapsV5Url == null && oamMatch != null) {
                        mergedBySlug[slug] = existing.copy(
                            openAndroMapsV5Url = oamMatch.first,
                            openAndroMapsV4Url = oamMatch.second
                        )
                    }
                } else {
                    val displayName = slug.split('-').joinToString(" ") { part ->
                        part.replaceFirstChar { ch -> ch.uppercase(Locale.US) }
                    }
                    val code = slug.uppercase(Locale.US).replace('-', '_').take(12)
                    mergedBySlug[slug] = CountryMapSpec(
                        code = code,
                        nameEn = displayName,
                        nameSk = displayName,
                        region = regionLabel,
                        mapsforgeV5Url = mfUrl,
                        openAndroMapsV5Url = oamMatch?.first,
                        openAndroMapsV4Url = oamMatch?.second,
                        north = 55.0,
                        south = -35.0,
                        east = 150.0,
                        west = -120.0,
                        brouterSegments = emptyList(),
                        nameTh = displayName
                    )
                }
            }
        }

        val sorted = mergedBySlug.values.sortedWith(
            compareBy<CountryMapSpec> { countrySortBucket(it) }.thenBy { it.nameEn.lowercase(Locale.US) }
        )
        _worldwideCatalog.value = sorted
        sorted
    }

    private fun countrySortBucket(spec: CountryMapSpec): Int {
        val featured = setOf("SK", "CZ", "AT", "PL", "HU", "DE", "TH", "EG")
        return if (spec.code in featured) 0 else 1
    }

    private fun fetchTextOrNull(url: String): String? {
        return try {
            val req = Request.Builder().url(url).header("User-Agent", "KurveCounter-Android/1.0").build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private val mapsforgeTileServerLazy = lazy {
        MapsforgeTileServer(context.applicationContext)
    }

    private val mapsforgeTileServer: MapsforgeTileServer by mapsforgeTileServerLazy

    fun shutdown() {
        if (mapsforgeTileServerLazy.isInitialized()) {
            mapsforgeTileServer.shutdown()
        }
    }

    val poiExtractor: MapsforgePoiExtractor by lazy {
        MapsforgePoiExtractor(this)
    }

    val vectorPoiExtractor: VectorPackPoiExtractor by lazy {
        VectorPackPoiExtractor(context.applicationContext, this)
    }

    val offlinePoiProvider: OfflineMapPoiProvider by lazy {
        CompositeOfflinePoiProvider(poiExtractor, vectorPoiExtractor)
    }

    fun resolveActiveMapsforgeTileUrl(
        theme: MapVisualTheme,
        colorPresetCode: String? = null,
        options: MapRenderOptions = MapRenderOptions()
    ): String? {
        val activeFile = getActiveMapsforgeFile() ?: return null
        return mapsforgeTileServer.tileUrlTemplate(activeFile, theme, colorPresetCode, options, mapsforgeThemesDir())
    }

    fun resolveMapsforgeTileUrl(
        file: File,
        theme: MapVisualTheme,
        colorPresetCode: String? = null,
        options: MapRenderOptions = MapRenderOptions()
    ): String? {
        return mapsforgeTileServer.tileUrlTemplate(file, theme, colorPresetCode, options, mapsforgeThemesDir())
    }

    fun resolveActiveMapsforgeCenter(): Pair<Double, Double>? {
        val activeFile = getActiveMapsforgeFile() ?: return null
        return mapsforgeTileServer.readMapCenter(activeFile)
    }

    fun resolveMapCenterForSource(sourceId: String): Pair<Double, Double>? {
        if (sourceId.startsWith("OFFLINE_MAPSFORGE:")) {
            val fname = sourceId.removePrefix("OFFLINE_MAPSFORGE:")
            val f = File(mapsforgeDir(), fname)
            if (f.exists()) return mapsforgeTileServer.readMapCenter(f)
        }
        if (sourceId.startsWith("OFFLINE_TILEPACK:")) {
            val packId = sourceId.removePrefix("OFFLINE_TILEPACK:")
            val m = readTilePackManifest(File(tilePacksDir(), packId))
            if (m != null) {
                return ((m.north + m.south) / 2.0) to ((m.east + m.west) / 2.0)
            }
        }
        if (sourceId.startsWith("OFFLINE_NATIVE_PACK:")) {
            val regionId = sourceId.removePrefix("OFFLINE_NATIVE_PACK:").toLongOrNull()
            val m = regionId?.let { readNativePackManifest(it) }
            if (m != null) {
                return ((m.north + m.south) / 2.0) to ((m.east + m.west) / 2.0)
            }
        }
        return if (sourceId.isBlank()) resolveActiveMapsforgeCenter() else null
    }

    fun listAllMapSources(): List<MapSourceOption> {
        val offlineSources = listLocalMapEntries().mapNotNull { entry ->
            val sizeLabel = if (entry.sizeBytes >= 1024L * 1024L) {
                String.format(Locale.US, "%.1f MB", entry.sizeBytes / (1024.0 * 1024.0))
            } else {
                "${entry.sizeBytes / 1024} KB"
            }
            when (entry.kind) {
                "MAPSFORGE_MAP" -> MapSourceOption(
                    id = "OFFLINE_MAPSFORGE:${entry.name}",
                    titleEn = entry.name,
                    titleSk = entry.name,
                    subtitleEn = "Offline Mapsforge .map • $sizeLabel",
                    subtitleSk = "Offline Mapsforge .map • $sizeLabel",
                    isOffline = true,
                    kind = "MAPSFORGE_MAP",
                    attributionText = "© OpenStreetMap contributors • Offline Mapsforge / OpenAndroMaps (.map)",
                    attributionUrl = "https://www.openstreetmap.org/copyright",
                    titleTh = entry.name,
                    subtitleTh = "แผนที่ออฟไลน์ Mapsforge .map • $sizeLabel"
                )
                "TILEPACK" -> {
                    val manifest = readTilePackManifest(entry.file)
                    val title = manifest?.title?.takeIf { it.isNotBlank() } ?: entry.name
                    val minZ = manifest?.minZoom ?: 6
                    val maxZ = manifest?.maxZoom ?: 12
                    MapSourceOption(
                        id = "OFFLINE_TILEPACK:${entry.name}",
                        titleEn = title,
                        titleSk = title,
                        subtitleEn = "Offline Raster Pack (z$minZ–z$maxZ) • $sizeLabel",
                        subtitleSk = "Offline rastrový balík (z$minZ–z$maxZ) • $sizeLabel",
                        isOffline = true,
                        kind = "TILEPACK",
                        attributionText = "© OpenStreetMap contributors • Offline Raster TilePack",
                        attributionUrl = "https://www.openstreetmap.org/copyright",
                        titleTh = title,
                        subtitleTh = "ชุดแผนที่ Raster ออฟไลน์ (z$minZ–z$maxZ) • $sizeLabel"
                    )
                }
                "PMTILES", "SRTM_PMTILES" -> MapSourceOption(
                    id = "OFFLINE_PMTILES:${entry.name}",
                    titleEn = entry.name,
                    titleSk = entry.name,
                    subtitleEn = "Offline PMTiles • $sizeLabel",
                    subtitleSk = "Offline PMTiles • $sizeLabel",
                    isOffline = true,
                    kind = "PMTILES",
                    attributionText = "© OpenStreetMap contributors • Protomaps PMTiles",
                    attributionUrl = "https://www.openstreetmap.org/copyright",
                    titleTh = entry.name,
                    subtitleTh = "แผนที่ออฟไลน์ PMTiles • $sizeLabel"
                )
                "STYLE_JSON" -> MapSourceOption(
                    id = "CUSTOM_STYLE:${entry.name}",
                    titleEn = entry.name,
                    titleSk = entry.name,
                    subtitleEn = "Custom MapLibre JSON style • $sizeLabel",
                    subtitleSk = "Vlastný MapLibre JSON štýl • $sizeLabel",
                    isOffline = true,
                    kind = "STYLE_JSON",
                    attributionText = "Custom MapLibre JSON style • Attribution per style source",
                    attributionUrl = "https://maplibre.org",
                    titleTh = entry.name,
                    subtitleTh = "สไตล์ MapLibre JSON กำหนดเอง • $sizeLabel"
                )
                else -> null
            }
        }

        val nativeSourcesMap = LinkedHashMap<Long, MapSourceOption>()
        listNativePackManifests().forEach { manifest ->
            if (manifest.isComplete || manifest.completedBytes > 0L) {
                nativeSourcesMap[manifest.regionId] = MapSourceOption(
                    id = "OFFLINE_NATIVE_PACK:${manifest.regionId}",
                    titleEn = "${manifest.name} (Offline)",
                    titleSk = "${manifest.name} (Offline)",
                    subtitleEn = "Offline OpenFreeMap Vector Pack",
                    subtitleSk = "Offline OpenFreeMap vektorový balík",
                    isOffline = true,
                    kind = "NATIVE_PACK",
                    attributionText = "© OpenStreetMap contributors • OpenFreeMap • OpenMapTiles (Offline Pack)",
                    attributionUrl = "https://openfreemap.org",
                    titleTh = "${manifest.name} (ออฟไลน์)",
                    subtitleTh = "ชุดแผนที่เวกเตอร์ออฟไลน์ OpenFreeMap"
                )
            }
        }
        _nativePacks.value.forEach { pack ->
            if (pack.isComplete || pack.completedResources > 0L) {
                nativeSourcesMap[pack.regionId] = MapSourceOption(
                    id = "OFFLINE_NATIVE_PACK:${pack.regionId}",
                    titleEn = "${pack.name} (Offline)",
                    titleSk = "${pack.name} (Offline)",
                    subtitleEn = "Offline OpenFreeMap Vector Pack",
                    subtitleSk = "Offline OpenFreeMap vektorový balík",
                    isOffline = true,
                    kind = "NATIVE_PACK",
                    attributionText = "© OpenStreetMap contributors • OpenFreeMap • OpenMapTiles (Offline Pack)",
                    attributionUrl = "https://openfreemap.org",
                    titleTh = "${pack.name} (ออฟไลน์)",
                    subtitleTh = "ชุดแผนที่เวกเตอร์ออฟไลน์ OpenFreeMap"
                )
            }
        }

        return offlineSources + nativeSourcesMap.values + MapStyleBuilder.ONLINE_MAP_SOURCES
    }

    private fun findBestLocalOfflineSourceId(): String? {
        getActiveMapsforgeFile()?.let { return "OFFLINE_MAPSFORGE:${it.name}" }
        val localEntries = listLocalMapEntries()
        localEntries.firstOrNull { it.kind == "MAPSFORGE_MAP" }?.let { return "OFFLINE_MAPSFORGE:${it.name}" }
        localEntries.firstOrNull { it.kind == "TILEPACK" }?.let { return "OFFLINE_TILEPACK:${it.name}" }
        listNativePackManifests().firstOrNull { it.isComplete || it.completedBytes > 0L }?.let {
            return "OFFLINE_NATIVE_PACK:${it.regionId}"
        }
        _nativePacks.value.firstOrNull { it.isComplete || it.completedResources > 0L }?.let {
            return "OFFLINE_NATIVE_PACK:${it.regionId}"
        }
        localEntries.firstOrNull { it.kind == "PMTILES" }?.let { return "OFFLINE_PMTILES:${it.name}" }
        getActiveCustomStyleName()?.takeIf { File(stylesDir(), it).exists() }?.let { return "CUSTOM_STYLE:$it" }
        return null
    }

    fun resolveMapStyle(
        selectedSourceId: String,
        fallbackTheme: MapVisualTheme,
        colorConfig: MapColorConfig,
        options: MapRenderOptions = MapRenderOptions()
    ): ResolvedMapStyle {
        val isFullOffline = NetworkPolicyGuard.isFullOfflineMode(context)
        val bestLocal = findBestLocalOfflineSourceId()
        val isConnectedToWifi = NetworkPolicyGuard.isConnectedToWifi(context)
        val preferLocalOffline = OfflineMapFirstPolicy.shouldPreferLocalOfflineSource(
            isDvrLauncher = BuildConfig.IS_DVR_LAUNCHER,
            isFullOfflineMode = isFullOffline,
            isConnectedToUnmeteredWifi = isConnectedToWifi,
            hasLocalOfflineSource = bestLocal != null
        )
        val effectiveId = if (
            preferLocalOffline &&
            bestLocal != null &&
            (selectedSourceId.isBlank() ||
                selectedSourceId.startsWith("ONLINE_") ||
                selectedSourceId == MapStyleBuilder.SOURCE_OUTDOOR_TOURING)
        ) {
            bestLocal
        } else {
            selectedSourceId.ifBlank {
                getActiveMapsforgeFile()?.let { "OFFLINE_MAPSFORGE:${it.name}" }
                    ?: getActiveCustomStyleName()?.takeIf { File(stylesDir(), it).exists() }?.let { "CUSTOM_STYLE:$it" }
                    ?: listLocalMapEntries().firstOrNull { it.kind == "PMTILES" }?.let { "OFFLINE_PMTILES:${it.name}" }
                    ?: listLocalMapEntries().firstOrNull { it.kind == "TILEPACK" }?.let { "OFFLINE_TILEPACK:${it.name}" }
                    ?: MapStyleBuilder.SOURCE_OUTDOOR_TOURING
            }
        }
        val srtmFile = listLocalMapEntries().firstOrNull { it.kind == "SRTM_PMTILES" }?.file
        val preset = colorConfig.preset
        val rasterTileSize = (256f * options.safeTextScale).toInt().coerceIn(192, 448)

        return when {
            effectiveId == MapStyleBuilder.SOURCE_OUTDOOR_TOURING -> ResolvedMapStyle(
                sourceId = MapStyleBuilder.SOURCE_OUTDOOR_TOURING,
                styleUrl = "https://tiles.openfreemap.org/styles/liberty"
            )
            effectiveId == MapStyleBuilder.SOURCE_OPENFREEMAP_LIBERTY -> ResolvedMapStyle(
                sourceId = effectiveId,
                styleUrl = "https://tiles.openfreemap.org/styles/liberty"
            )
            effectiveId == MapStyleBuilder.SOURCE_OPENFREEMAP_BRIGHT -> ResolvedMapStyle(
                sourceId = effectiveId,
                styleUrl = "https://tiles.openfreemap.org/styles/bright"
            )
            effectiveId == MapStyleBuilder.SOURCE_OPENFREEMAP_POSITRON -> ResolvedMapStyle(
                sourceId = effectiveId,
                styleUrl = "https://tiles.openfreemap.org/styles/positron"
            )
            effectiveId == MapStyleBuilder.SOURCE_OSM_STANDARD -> ResolvedMapStyle(
                sourceId = effectiveId,
                styleJson = MapStyleBuilder.buildRasterStyleJson(
                    name = "OSM Standard",
                    tileUrl = "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
                    attribution = "© OpenStreetMap contributors",
                    bgColor = preset.bgHex,
                    colorConfig = colorConfig,
                    tileSize = rasterTileSize
                )
            )
            effectiveId == MapStyleBuilder.SOURCE_OPENTOPOMAP -> ResolvedMapStyle(
                sourceId = effectiveId,
                styleJson = MapStyleBuilder.buildRasterStyleJson(
                    name = "OpenTopoMap",
                    tileUrl = "https://tile.opentopomap.org/{z}/{x}/{y}.png",
                    attribution = "© OpenStreetMap contributors, SRTM | OpenTopoMap",
                    bgColor = preset.bgHex,
                    colorConfig = colorConfig,
                    maxZoom = 17,
                    tileSize = rasterTileSize
                )
            )
            effectiveId.startsWith("OFFLINE_MAPSFORGE:") -> {
                val file = File(mapsforgeDir(), effectiveId.removePrefix("OFFLINE_MAPSFORGE:"))
                val tileUrl = if (file.exists()) {
                    resolveMapsforgeTileUrl(file, fallbackTheme, colorConfig.presetCode, options)
                } else null
                if (tileUrl != null) {
                    ResolvedMapStyle(
                        sourceId = effectiveId,
                        styleJson = MapStyleBuilder.buildRasterStyleJson(
                            name = "Mapsforge ${file.name}",
                            tileUrl = tileUrl,
                            attribution = "© OpenStreetMap contributors | Offline Mapsforge",
                            bgColor = preset.bgHex,
                            colorConfig = colorConfig,
                            maxZoom = 19,
                            tileSize = 256
                        )
                    )
                } else {
                    ResolvedMapStyle(
                        sourceId = MapStyleBuilder.SOURCE_OPENFREEMAP_LIBERTY,
                        styleUrl = "https://tiles.openfreemap.org/styles/liberty"
                    )
                }
            }
            effectiveId.startsWith("OFFLINE_TILEPACK:") -> {
                val packId = effectiveId.removePrefix("OFFLINE_TILEPACK:")
                val packDir = File(tilePacksDir(), packId)
                val manifest = readTilePackManifest(packDir)
                val tileUrl = if (packDir.isDirectory && File(packDir, "pack.json").exists()) {
                    mapsforgeTileServer.registerTilePackUrl(packId, packDir, manifest?.fallbackUrlTemplate)
                } else null
                if (tileUrl != null) {
                    val maxZ = if (!manifest?.fallbackUrlTemplate.isNullOrBlank()) 17 else (manifest?.maxZoom ?: 12)
                    ResolvedMapStyle(
                        sourceId = effectiveId,
                        styleJson = MapStyleBuilder.buildRasterStyleJson(
                            name = manifest?.title ?: packId,
                            tileUrl = tileUrl,
                            attribution = "© OpenStreetMap contributors | Offline TilePack",
                            bgColor = preset.bgHex,
                            colorConfig = colorConfig,
                            maxZoom = maxZ,
                            tileSize = rasterTileSize
                        )
                    )
                } else {
                    ResolvedMapStyle(
                        sourceId = MapStyleBuilder.SOURCE_OPENFREEMAP_LIBERTY,
                        styleUrl = "https://tiles.openfreemap.org/styles/liberty"
                    )
                }
            }
            effectiveId.startsWith("OFFLINE_NATIVE_PACK:") -> {
                val regionId = effectiveId.removePrefix("OFFLINE_NATIVE_PACK:").toLongOrNull()
                val manifest = regionId?.let { readNativePackManifest(it) }
                val styleUrl = manifest?.styleUrl?.takeIf { it.isNotBlank() }
                    ?: "https://tiles.openfreemap.org/styles/liberty"
                ResolvedMapStyle(
                    sourceId = effectiveId,
                    styleUrl = styleUrl
                )
            }
            effectiveId.startsWith("OFFLINE_PMTILES:") -> {
                val file = File(pmtilesDir(), effectiveId.removePrefix("OFFLINE_PMTILES:"))
                if (file.exists()) {
                    ResolvedMapStyle(
                        sourceId = effectiveId,
                        styleJson = MapStyleBuilder.buildStyleJson(
                            theme = if (preset == MapColorPreset.DARK_NIGHT || preset == MapColorPreset.MOTO_AMBER) MapVisualTheme.NIGHT else fallbackTheme,
                            localVectorPmtiles = file,
                            localSrtmPmtiles = srtmFile
                        )
                    )
                } else {
                    ResolvedMapStyle(
                        sourceId = MapStyleBuilder.SOURCE_OPENFREEMAP_LIBERTY,
                        styleUrl = "https://tiles.openfreemap.org/styles/liberty"
                    )
                }
            }
            effectiveId.startsWith("CUSTOM_STYLE:") -> {
                val file = File(stylesDir(), effectiveId.removePrefix("CUSTOM_STYLE:"))
                val raw = try { if (file.exists()) file.readText(Charsets.UTF_8) else null } catch (_: Exception) { null }
                if (!raw.isNullOrBlank()) {
                    ResolvedMapStyle(sourceId = effectiveId, styleJson = raw)
                } else {
                    ResolvedMapStyle(
                        sourceId = MapStyleBuilder.SOURCE_OPENFREEMAP_LIBERTY,
                        styleUrl = "https://tiles.openfreemap.org/styles/liberty"
                    )
                }
            }
            else -> ResolvedMapStyle(
                sourceId = MapStyleBuilder.SOURCE_OUTDOOR_TOURING,
                styleUrl = "https://tiles.openfreemap.org/styles/liberty"
            )
        }
    }

    fun mapsRootDir(): File = PersistentStorageManager.mapsRootDir(context)

    fun pmtilesDir(): File = File(mapsRootDir(), "pmtiles").apply { mkdirs() }
    fun mapsforgeDir(): File = File(mapsRootDir(), "mapsforge").apply { mkdirs() }
    fun mapsforgeThemesDir(): File = File(mapsRootDir(), "themes").apply { mkdirs() }
    fun stylesDir(): File = File(mapsRootDir(), "styles").apply { mkdirs() }
    fun passiveLayersDir(): File = File(mapsRootDir(), "layers").apply { mkdirs() }
    fun tilePacksDir(): File = File(mapsRootDir(), "tilepacks").apply { mkdirs() }
    fun nativePacksMetaDir(): File = File(mapsRootDir(), "native_packs").apply { mkdirs() }

    private data class TilePackManifest(
        val packId: String,
        val title: String,
        val north: Double,
        val south: Double,
        val east: Double,
        val west: Double,
        val minZoom: Int,
        val maxZoom: Int,
        val fallbackUrlTemplate: String?,
        val tileCount: Int,
        val sizeBytes: Long
    )

    internal data class NativePackManifest(
        val regionId: Long,
        val name: String,
        val styleUrl: String,
        val north: Double,
        val south: Double,
        val east: Double,
        val west: Double,
        val minZoom: Double = 6.0,
        val maxZoom: Double = 12.0,
        val completedBytes: Long,
        val isComplete: Boolean
    )

    internal fun getNativePackManifest(regionId: Long): NativePackManifest? = readNativePackManifest(regionId)

    internal fun getAllNativePackManifests(): List<NativePackManifest> = listNativePackManifests()

    private fun readTilePackManifest(packDir: File): TilePackManifest? {
        val f = File(packDir, "pack.json")
        if (!f.exists() || !f.isFile) return null
        return try {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            TilePackManifest(
                packId = obj.optString("packId", packDir.name).ifBlank { packDir.name },
                title = obj.optString("title", packDir.name).ifBlank { packDir.name },
                north = obj.optDouble("north", 49.62),
                south = obj.optDouble("south", 47.73),
                east = obj.optDouble("east", 22.57),
                west = obj.optDouble("west", 16.83),
                minZoom = obj.optInt("minZoom", 6),
                maxZoom = obj.optInt("maxZoom", 12),
                fallbackUrlTemplate = obj.optString("fallbackUrlTemplate", "").takeIf { it.isNotBlank() },
                tileCount = obj.optInt("tileCount", 0),
                sizeBytes = obj.optLong("sizeBytes", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun writeTilePackManifest(packDir: File, manifest: TilePackManifest) {
        try {
            val obj = JSONObject().apply {
                put("packId", manifest.packId)
                put("title", manifest.title)
                put("north", manifest.north)
                put("south", manifest.south)
                put("east", manifest.east)
                put("west", manifest.west)
                put("minZoom", manifest.minZoom)
                put("maxZoom", manifest.maxZoom)
                put("fallbackUrlTemplate", manifest.fallbackUrlTemplate ?: "")
                put("tileCount", manifest.tileCount)
                put("sizeBytes", manifest.sizeBytes)
            }
            File(packDir, "pack.json").writeText(obj.toString(2), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    private fun readNativePackManifest(regionId: Long): NativePackManifest? {
        val f = File(nativePacksMetaDir(), "$regionId.json")
        if (!f.exists() || !f.isFile) return null
        return try {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            NativePackManifest(
                regionId = obj.optLong("regionId", regionId),
                name = obj.optString("name", "Region #$regionId").ifBlank { "Region #$regionId" },
                styleUrl = obj.optString("styleUrl", "https://tiles.openfreemap.org/styles/liberty"),
                north = obj.optDouble("north", 49.62),
                south = obj.optDouble("south", 47.73),
                east = obj.optDouble("east", 22.57),
                west = obj.optDouble("west", 16.83),
                minZoom = obj.optDouble("minZoom", 6.0),
                maxZoom = obj.optDouble("maxZoom", 12.0),
                completedBytes = obj.optLong("completedBytes", 0L),
                isComplete = obj.optBoolean("isComplete", false)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun writeNativePackManifest(manifest: NativePackManifest) {
        try {
            val obj = JSONObject().apply {
                put("regionId", manifest.regionId)
                put("name", manifest.name)
                put("styleUrl", manifest.styleUrl)
                put("north", manifest.north)
                put("south", manifest.south)
                put("east", manifest.east)
                put("west", manifest.west)
                put("minZoom", manifest.minZoom)
                put("maxZoom", manifest.maxZoom)
                put("completedBytes", manifest.completedBytes)
                put("isComplete", manifest.isComplete)
            }
            File(nativePacksMetaDir(), "${manifest.regionId}.json").writeText(obj.toString(2), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    private fun listNativePackManifests(): List<NativePackManifest> {
        return nativePacksMetaDir().listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json", true) }
            ?.mapNotNull { file ->
                file.nameWithoutExtension.toLongOrNull()?.let { readNativePackManifest(it) }
            }
            ?.sortedBy { it.regionId }
            .orEmpty()
    }

    val activeThemeStyleMenu: StateFlow<MapsforgeStyleMenuSnapshot?>
        get() = mapsforgeTileServer.activeStyleMenu

    fun listCustomMapsforgeThemes(): List<File> =
        mapsforgeThemesDir().listFiles()?.filter { it.isFile && it.name.endsWith(".xml", true) }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()

    fun readActiveMapsforgeMetadata(selectedSourceId: String): MapsforgeMapMetadata? {
        val file = if (selectedSourceId.startsWith("OFFLINE_MAPSFORGE:")) {
            File(mapsforgeDir(), selectedSourceId.removePrefix("OFFLINE_MAPSFORGE:")).takeIf { it.exists() }
        } else if (selectedSourceId.isBlank()) {
            getActiveMapsforgeFile()
        } else null
        return file?.let { mapsforgeTileServer.readMapMetadata(it) }
    }

    internal fun cleanupStalePartFiles(maxAgeMs: Long = 7L * 24L * 60L * 60L * 1000L): Int {
        val inFlight = inFlightFileTargets.toSet()
        return cleanupStalePartFilesInDir(mapsforgeDir(), "mapsforge", inFlight, maxAgeMs) +
            cleanupStalePartFilesInDir(pmtilesDir(), "pmtiles", inFlight, maxAgeMs)
    }

    fun listLocalMapEntries(): List<OfflineMapFileEntry> {
        try {
            cleanupStalePartFiles()
        } catch (_: Exception) {
        }
        val entries = mutableListOf<OfflineMapFileEntry>()
        mapsforgeDir().listFiles()?.filter { it.isFile && it.name.endsWith(".map", true) && it.length() > 0L }?.forEach { f ->
            entries.add(
                OfflineMapFileEntry(
                    file = f,
                    name = f.name,
                    kind = "MAPSFORGE_MAP",
                    sizeBytes = f.length()
                )
            )
        }
        pmtilesDir().listFiles()?.filter { it.isFile && it.name.endsWith(".pmtiles", true) }?.forEach { f ->
            val isSrtm = f.name.contains("srtm", true) || f.name.contains("contour", true)
            entries.add(
                OfflineMapFileEntry(
                    file = f,
                    name = f.name,
                    kind = if (isSrtm) "SRTM_PMTILES" else "PMTILES",
                    sizeBytes = f.length(),
                    pmtilesUri = "pmtiles://file://${f.absolutePath}"
                )
            )
        }
        stylesDir().listFiles()?.filter { it.isFile && it.name.endsWith(".json", true) }?.forEach { f ->
            entries.add(OfflineMapFileEntry(f, f.name, "STYLE_JSON", f.length()))
        }
        passiveLayersDir().listFiles()?.filter {
            it.isFile && (it.name.endsWith(".gpx", true) || it.name.endsWith(".kml", true))
        }?.forEach { f ->
            val kind = if (f.name.endsWith(".kml", true)) "KML" else "GPX"
            entries.add(OfflineMapFileEntry(f, f.name, kind, f.length()))
        }
        tilePacksDir().listFiles()?.filter { it.isDirectory && File(it, "pack.json").exists() }?.forEach { dir ->
            val manifest = readTilePackManifest(dir)
            val packId = manifest?.packId ?: dir.name
            val dirSizeBytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            entries.add(OfflineMapFileEntry(dir, packId, "TILEPACK", dirSizeBytes))
        }
        return entries.sortedBy { it.name.lowercase() }
    }

    fun loadPassiveOverlays(): List<PassiveGpxOverlay> {
        val files = passiveLayersDir().listFiles()?.filter {
            it.isFile && (it.name.endsWith(".gpx", true) || it.name.endsWith(".kml", true))
        }?.sortedBy { it.name.lowercase() }.orEmpty()

        return files.mapIndexedNotNull { idx, file ->
            val pts = try {
                val raw = file.readText(Charsets.UTF_8)
                if (file.name.endsWith(".kml", true)) {
                    parseKmlCoordinates(raw)
                } else {
                    GpxTelemetryCodec.parseGpxToRide(raw, "passive", file.nameWithoutExtension)
                        .trackPoints
                        .map { RoutePoint(it.latitude, it.longitude, it.altitudeMeters) }
                }
            } catch (_: Exception) {
                emptyList()
            }
            if (pts.isEmpty()) null
            else PassiveGpxOverlay(
                id = file.name,
                name = file.nameWithoutExtension,
                colorHex = OVERLAY_PALETTE[idx % OVERLAY_PALETTE.size],
                points = pts
            )
        }
    }

    suspend fun importDocumentUri(uri: Uri): Result<OfflineMapFileEntry> = withContext(Dispatchers.IO) {
        try {
            val fileName = resolveDisplayName(uri)?.substringAfterLast('/')?.ifBlank { null }
                ?: "imported_${System.currentTimeMillis()}"
            val lower = fileName.lowercase()
            if (lower.endsWith(".mbtiles")) {
                return@withContext Result.failure(UnsupportedMbtilesException())
            }

            // Inspect first 24 bytes to identify .mbtiles (SQLite), Mapsforge .map, ZIP, or PMTiles
            val rawHeader = context.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(24)
                val read = stream.read(buf)
                if (read > 0) buf.copyOf(read) else ByteArray(0)
            } ?: ByteArray(0)
            val headerAscii = String(rawHeader, Charsets.US_ASCII)

            if (headerAscii.startsWith("SQLite format 3")) {
                return@withContext Result.failure(UnsupportedMbtilesException())
            }

            val isMapsforgeMagic = headerAscii.startsWith("mapsforge binary OSM")
            val isPmtilesMagic = headerAscii.startsWith("PMTiles")
            val isZipMagic = rawHeader.size >= 4 &&
                rawHeader[0] == 0x50.toByte() && rawHeader[1] == 0x4B.toByte() &&
                rawHeader[2] == 0x03.toByte() && rawHeader[3] == 0x04.toByte()

            // Support importing zipped Mapsforge / OpenAndroMaps archives (.zip containing .map)
            if (lower.endsWith(".zip") || isZipMagic) {
                val extracted = extractMapsforgeFromZipStream(uri, fileName)
                if (extracted != null) {
                    setActiveMapsforgeMapName(extracted.name)
                    return@withContext Result.success(
                        OfflineMapFileEntry(
                            file = extracted,
                            name = extracted.name,
                            kind = "MAPSFORGE_MAP",
                            sizeBytes = extracted.length()
                        )
                    )
                }
                return@withContext Result.failure(IllegalArgumentException("ZIP archive does not contain a valid Mapsforge .map file"))
            }

            val isMapsforge = isMapsforgeMagic || lower.endsWith(".map")
            val (destDir, kind, finalName) = when {
                isMapsforge -> {
                    val ensured = if (lower.endsWith(".map")) fileName else "$fileName.map"
                    Triple(mapsforgeDir(), "MAPSFORGE_MAP", ensured)
                }
                isPmtilesMagic || lower.endsWith(".pmtiles") -> {
                    val ensured = if (lower.endsWith(".pmtiles")) fileName else "$fileName.pmtiles"
                    val k = if (lower.contains("srtm") || lower.contains("contour")) "SRTM_PMTILES" else "PMTILES"
                    Triple(pmtilesDir(), k, ensured)
                }
                lower.endsWith(".json") -> Triple(stylesDir(), "STYLE_JSON", fileName)
                lower.endsWith(".xml") -> Triple(mapsforgeThemesDir(), "MAPSFORGE_THEME_XML", fileName)
                lower.endsWith(".gpx") -> Triple(passiveLayersDir(), "GPX", fileName)
                lower.endsWith(".kml") -> Triple(passiveLayersDir(), "KML", fileName)
                else -> return@withContext Result.failure(
                    IllegalArgumentException("Unsupported map file '$fileName'. Supported: .map (Mapsforge OSM), .zip (OpenAndroMaps), .xml (Mapsforge theme), .pmtiles, .json, .gpx, .kml")
                )
            }

            val safeName = finalName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val destFile = File(destDir, safeName)
            val tmpFile = File(destDir, "$safeName.part")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                    }
                }
            } ?: return@withContext Result.failure(IllegalStateException("Cannot open selected document"))

            if (kind == "MAPSFORGE_MAP" && !isValidMapsforgeFile(tmpFile)) {
                tmpFile.delete()
                return@withContext Result.failure(
                    IllegalArgumentException("'$fileName' is not a valid Mapsforge binary OSM .map file (expected 'mapsforge binary OSM' header).")
                )
            }
            if ((kind == "PMTILES" || kind == "SRTM_PMTILES") && !isValidPmtilesFile(tmpFile)) {
                tmpFile.delete()
                return@withContext Result.failure(
                    IllegalArgumentException("'$fileName' is not a valid PMTiles archive (expected 'PMTiles' magic header).")
                )
            }
            if (destFile.exists()) destFile.delete()
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }

            if (kind == "MAPSFORGE_MAP") {
                setActiveMapsforgeMapName(destFile.name)
            }

            val pmtilesUri = if (kind == "PMTILES" || kind == "SRTM_PMTILES") {
                "pmtiles://file://${destFile.absolutePath}"
            } else null

            Result.success(
                OfflineMapFileEntry(
                    file = destFile,
                    name = destFile.name,
                    kind = kind,
                    sizeBytes = destFile.length(),
                    pmtilesUri = pmtilesUri
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun extractMapsforgeFromZipStream(uri: Uri, fallbackName: String): File? {
        context.contentResolver.openInputStream(uri)?.use { rawIn ->
            ZipInputStream(rawIn).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name.endsWith(".map", ignoreCase = true)) {
                        val base = entry.name.substringAfterLast('/').ifBlank {
                            fallbackName.removeSuffix(".zip") + ".map"
                        }.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                        val dest = File(mapsforgeDir(), base)
                        val tmp = File(mapsforgeDir(), "$base.part")
                        FileOutputStream(tmp).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val read = zis.read(buf)
                                if (read <= 0) break
                                out.write(buf, 0, read)
                            }
                        }
                        if (isValidMapsforgeFile(tmp)) {
                            if (dest.exists()) dest.delete()
                            if (!tmp.renameTo(dest)) {
                                tmp.copyTo(dest, overwrite = true)
                                tmp.delete()
                            }
                            return dest
                        } else {
                            tmp.delete()
                        }
                    }
                    entry = zis.nextEntry
                }
            }
        }
        return null
    }

    private fun isValidMapsforgeFile(file: File): Boolean {
        if (!file.exists() || file.length() < 32L) return false
        return try {
            file.inputStream().use { input ->
                val buf = ByteArray(20)
                val read = input.read(buf)
                read >= 20 && String(buf, 0, 20, Charsets.US_ASCII) == "mapsforge binary OSM"
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun isValidPmtilesFile(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 7L) return false
        return try {
            file.inputStream().use { input ->
                val buf = ByteArray(7)
                val read = input.read(buf)
                read >= 7 && String(buf, 0, 7, Charsets.US_ASCII) == "PMTiles"
            }
        } catch (_: Exception) {
            false
        }
    }

    fun getActiveMapsforgeMapName(): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_MAPSFORGE_MAP, null)

    fun setActiveMapsforgeMapName(name: String?) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_MAPSFORGE_MAP, name ?: DISABLED_SENTINEL)
            .apply()
        val prefs = TelemetryPreferences(context)
        if (!name.isNullOrBlank()) {
            prefs.selectedMapSourceId = "OFFLINE_MAPSFORGE:$name"
        } else if (prefs.selectedMapSourceId.startsWith("OFFLINE_MAPSFORGE:")) {
            prefs.selectedMapSourceId = ""
        }
    }

    private val mapBoundsCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, LocalMapBounds?>>()

    private fun resolveMapsforgeBounds(file: File): LocalMapBounds? {
        val stamp = file.lastModified() xor (file.length() shl 1)
        val cached = mapBoundsCache[file.absolutePath]
        if (cached != null && cached.first == stamp) return cached.second

        val parsed = runCatching {
            val mf = org.mapsforge.map.reader.MapFile(file)
            try {
                val bb = mf.boundingBox()
                LocalMapBounds(
                    name = file.name,
                    south = bb.minLatitude,
                    west = bb.minLongitude,
                    north = bb.maxLatitude,
                    east = bb.maxLongitude
                )
            } finally {
                mf.close()
            }
        }.getOrNull() ?: run {
            val slug = file.nameWithoutExtension.lowercase(Locale.US)
            COUNTRY_CATALOG.firstOrNull {
                it.mapsforgeV5Url.substringAfterLast('/').removeSuffix(".map").equals(slug, ignoreCase = true)
            }?.let { spec ->
                LocalMapBounds(
                    name = file.name,
                    south = spec.south,
                    west = spec.west,
                    north = spec.north,
                    east = spec.east
                )
            }
        }
        mapBoundsCache[file.absolutePath] = stamp to parsed
        return parsed
    }

    /**
     * Automatically selects the best local Mapsforge `.map` covering `(lat, lon)` with border hysteresis.
     * Respects explicit DISABLED state and returns the newly switched map name, or `null` if unchanged.
     */
    fun autoSelectMapsforgeMapForLocation(lat: Double, lon: Double): String? {
        if (!lat.isFinite() || !lon.isFinite()) return null
        val current = getActiveMapsforgeMapName()
        if (current == DISABLED_SENTINEL) return null
        val localMaps = mapsforgeDir().listFiles()
            ?.filter { it.isFile && it.name.endsWith(".map", true) && it.length() > 0L }
            ?.mapNotNull { resolveMapsforgeBounds(it) }
            .orEmpty()
        if (localMaps.isEmpty()) return null
        val best = OfflineMapGeoSelector.selectBestMapForLocation(
            lat = lat,
            lon = lon,
            maps = localMaps,
            currentMapName = current
        ) ?: return null
        if (best == current) return null
        setActiveMapsforgeMapName(best)
        return best
    }

    fun getActiveMapsforgeFile(): File? {
        val selected = getActiveMapsforgeMapName()
        if (selected == DISABLED_SENTINEL) return null
        if (!selected.isNullOrBlank()) {
            val f = File(mapsforgeDir(), selected)
            if (f.exists() && f.length() > 0L) return f
        }
        return mapsforgeDir().listFiles()
            ?.firstOrNull { it.isFile && it.name.endsWith(".map", true) && it.length() > 0L }
    }

    fun loadActiveCustomStyleJson(): String? {
        val selectedName = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_STYLE_JSON, null)
        val file = if (!selectedName.isNullOrBlank()) {
            File(stylesDir(), selectedName).takeIf { it.exists() && it.isFile }
        } else {
            null
        }
        return try {
            file?.readText(Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun getActiveCustomStyleName(): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_STYLE_JSON, null)

    fun setActiveCustomStyleName(name: String?) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_STYLE_JSON, name)
            .apply()
        val prefs = TelemetryPreferences(context)
        if (!name.isNullOrBlank()) {
            prefs.selectedMapSourceId = "CUSTOM_STYLE:$name"
        } else if (prefs.selectedMapSourceId.startsWith("CUSTOM_STYLE:")) {
            prefs.selectedMapSourceId = ""
        }
    }

    fun deleteLocalMapEntry(entry: OfflineMapFileEntry): Boolean {
        if (entry.kind == "STYLE_JSON" && getActiveCustomStyleName() == entry.name) {
            setActiveCustomStyleName(null)
        }
        if (entry.kind == "MAPSFORGE_MAP" && getActiveMapsforgeMapName() == entry.name) {
            setActiveMapsforgeMapName(null)
        }
        if (entry.kind == "TILEPACK") {
            val prefs = TelemetryPreferences(context)
            if (prefs.selectedMapSourceId == "OFFLINE_TILEPACK:${entry.name}") {
                prefs.selectedMapSourceId = ""
            }
        }
        return if (entry.file.isDirectory) {
            entry.file.deleteRecursively()
        } else {
            entry.file.delete()
        }
    }

    suspend fun fetchRemoteVersionInfo(url: String): RemoteMapVersionInfo = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", "KurveCounter-Android/1.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext RemoteMapVersionInfo(url, null, -1L, false)
                }
                val lastMod = resp.header("Last-Modified")
                val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                RemoteMapVersionInfo(url, lastMod, len, true)
            }
        } catch (_: Exception) {
            RemoteMapVersionInfo(url, null, -1L, false)
        }
    }

    fun resolveDownloadUrl(country: CountryMapSpec, version: MapDownloadVersion): String? = when (version) {
        MapDownloadVersion.MAPSFORGE_V5 -> country.mapsforgeV5Url
        MapDownloadVersion.OPENANDROMAPS_V5 -> country.openAndroMapsV5Url
        MapDownloadVersion.OPENANDROMAPS_V4 -> country.openAndroMapsV4Url
        MapDownloadVersion.OUTDOOR_TOURING -> "https://tiles.openfreemap.org/styles/liberty"
        MapDownloadVersion.OPENFREEMAP_VECTOR -> "https://tiles.openfreemap.org/styles/liberty"
        MapDownloadVersion.OPENFREEMAP_BRIGHT -> "https://tiles.openfreemap.org/styles/bright"
        MapDownloadVersion.OPENFREEMAP_POSITRON -> "https://tiles.openfreemap.org/styles/positron"
        MapDownloadVersion.OSM_STANDARD_RASTER -> null
        MapDownloadVersion.OPENTOPOMAP_TOPO -> "https://tile.opentopomap.org/{z}/{x}/{y}.png"
    }

    fun nativeRegionNameFor(country: CountryMapSpec, version: MapDownloadVersion): String? = when (version) {
        MapDownloadVersion.OUTDOOR_TOURING -> "${country.nameEn} (Outdoor Touring)"
        MapDownloadVersion.OPENFREEMAP_VECTOR -> "${country.nameEn} (OpenFreeMap Liberty)"
        MapDownloadVersion.OPENFREEMAP_BRIGHT -> "${country.nameEn} (OpenFreeMap Bright)"
        MapDownloadVersion.OPENFREEMAP_POSITRON -> "${country.nameEn} (OpenFreeMap Positron)"
        else -> null
    }

    fun nativeAreaRegionNameFor(sourceId: String, regionName: String): String? = when (sourceId) {
        MapStyleBuilder.SOURCE_OPENFREEMAP_BRIGHT -> "$regionName (OpenFreeMap Bright)"
        MapStyleBuilder.SOURCE_OPENFREEMAP_POSITRON -> "$regionName (OpenFreeMap Positron)"
        MapStyleBuilder.SOURCE_OUTDOOR_TOURING, "" -> "$regionName (Outdoor Touring)"
        MapStyleBuilder.SOURCE_OPENFREEMAP_LIBERTY -> "$regionName (OpenFreeMap Liberty)"
        else -> null
    }

    fun isCountryVersionInstalled(
        country: CountryMapSpec,
        version: MapDownloadVersion,
        localEntries: List<OfflineMapFileEntry>,
        nativePacks: List<NativeOfflinePackUi>
    ): Boolean {
        val codeLower = country.code.lowercase(Locale.US)
        return when (version) {
            MapDownloadVersion.MAPSFORGE_V5 -> {
                val targetName = "${codeLower}_v5.map"
                localEntries.any { it.kind == "MAPSFORGE_MAP" && it.name.equals(targetName, ignoreCase = true) && it.sizeBytes > 0L }
            }
            MapDownloadVersion.OPENANDROMAPS_V5 -> {
                val targetName = "${codeLower}_oam_v5.map"
                localEntries.any { it.kind == "MAPSFORGE_MAP" && it.name.equals(targetName, ignoreCase = true) && it.sizeBytes > 0L }
            }
            MapDownloadVersion.OPENANDROMAPS_V4 -> {
                val targetName = "${codeLower}_oam_v4.map"
                localEntries.any { it.kind == "MAPSFORGE_MAP" && it.name.equals(targetName, ignoreCase = true) && it.sizeBytes > 0L }
            }
            MapDownloadVersion.OSM_STANDARD_RASTER,
            MapDownloadVersion.OPENTOPOMAP_TOPO -> {
                val expectedPackId = if (version == MapDownloadVersion.OSM_STANDARD_RASTER) {
                    "${codeLower}_osm_standard"
                } else {
                    "${codeLower}_opentopomap"
                }
                val expectedProviderKey = if (version == MapDownloadVersion.OSM_STANDARD_RASTER) {
                    normalizeRasterProviderKey("https://tile.openstreetmap.org/{z}/{x}/{y}.png")
                } else {
                    normalizeRasterProviderKey("https://a.tile.opentopomap.org/{z}/{x}/{y}.png")
                }
                localEntries.any { entry ->
                    if (entry.kind != "TILEPACK" || entry.sizeBytes <= 0L) return@any false
                    if (entry.name.equals(expectedPackId, ignoreCase = true)) return@any true
                    val manifest = readTilePackManifest(entry.file) ?: return@any false
                    normalizeRasterProviderKey(manifest.fallbackUrlTemplate) == expectedProviderKey &&
                        boundsContain(
                            outerNorth = manifest.north,
                            outerSouth = manifest.south,
                            outerEast = manifest.east,
                            outerWest = manifest.west,
                            innerNorth = country.north,
                            innerSouth = country.south,
                            innerEast = country.east,
                            innerWest = country.west
                        )
                }
            }
            MapDownloadVersion.OUTDOOR_TOURING,
            MapDownloadVersion.OPENFREEMAP_VECTOR,
            MapDownloadVersion.OPENFREEMAP_BRIGHT,
            MapDownloadVersion.OPENFREEMAP_POSITRON -> {
                val expectedName = nativeRegionNameFor(country, version) ?: return false
                val expectedStyleUrl = resolveDownloadUrl(country, version)
                nativePacks.any { pack ->
                    if (!pack.isComplete) return@any false
                    if (pack.name.equals(expectedName, ignoreCase = true)) return@any true
                    val manifest = readNativePackManifest(pack.regionId)
                    manifest != null &&
                        manifest.styleUrl == expectedStyleUrl &&
                        boundsContain(
                            outerNorth = manifest.north,
                            outerSouth = manifest.south,
                            outerEast = manifest.east,
                            outerWest = manifest.west,
                            innerNorth = country.north,
                            innerSouth = country.south,
                            innerEast = country.east,
                            innerWest = country.west
                        )
                }
            }
        }
    }

    fun isCountryVersionDownloading(
        country: CountryMapSpec,
        version: MapDownloadVersion,
        fileDownloads: Map<String, PmtilesDownloadState>,
        nativePacks: List<NativeOfflinePackUi>
    ): Boolean {
        val dlKey = "${country.code}_${version.code}"
        if (fileDownloads[dlKey]?.isDownloading == true) return true
        val expectedName = nativeRegionNameFor(country, version) ?: return false
        return nativePacks.any { it.isActive && !it.isComplete && it.name.equals(expectedName, ignoreCase = true) }
    }

    suspend fun downloadCountryMap(
        country: CountryMapSpec,
        version: MapDownloadVersion,
        forceRedownload: Boolean = false
    ): Result<OfflineMapFileEntry?> {
        val policy = NetworkPolicyGuard.checkDownloadAllowed(context)
        if (policy != NetworkCheckResult.ALLOWED) {
            val msg = NetworkPolicyGuard.blockMessage(policy, currentLang())
            _nativePackError.value = msg
            return Result.failure(IllegalStateException(msg))
        }
        return when (version) {
            MapDownloadVersion.OUTDOOR_TOURING -> {
                startNativeTilePyramidDownload(
                    regionName = "${country.nameEn} (Outdoor Touring)",
                    north = country.north,
                    south = country.south,
                    east = country.east,
                    west = country.west,
                    minZoom = 5.0,
                    maxZoom = 13.0,
                    theme = MapVisualTheme.DAY,
                    styleUrlOverride = "https://tiles.openfreemap.org/styles/liberty",
                    forceRedownload = forceRedownload
                )
                Result.success(null)
            }
            MapDownloadVersion.OPENFREEMAP_VECTOR -> {
                startNativeTilePyramidDownload(
                    regionName = "${country.nameEn} (OpenFreeMap Liberty)",
                    north = country.north,
                    south = country.south,
                    east = country.east,
                    west = country.west,
                    minZoom = 5.0,
                    maxZoom = 13.0,
                    theme = MapVisualTheme.DAY,
                    styleUrlOverride = "https://tiles.openfreemap.org/styles/liberty",
                    forceRedownload = forceRedownload
                )
                Result.success(null)
            }
            MapDownloadVersion.OPENFREEMAP_BRIGHT -> {
                startNativeTilePyramidDownload(
                    regionName = "${country.nameEn} (OpenFreeMap Bright)",
                    north = country.north,
                    south = country.south,
                    east = country.east,
                    west = country.west,
                    minZoom = 5.0,
                    maxZoom = 13.0,
                    theme = MapVisualTheme.DAY,
                    styleUrlOverride = "https://tiles.openfreemap.org/styles/bright",
                    forceRedownload = forceRedownload
                )
                Result.success(null)
            }
            MapDownloadVersion.OPENFREEMAP_POSITRON -> {
                startNativeTilePyramidDownload(
                    regionName = "${country.nameEn} (OpenFreeMap Positron)",
                    north = country.north,
                    south = country.south,
                    east = country.east,
                    west = country.west,
                    minZoom = 5.0,
                    maxZoom = 13.0,
                    theme = MapVisualTheme.DAY,
                    styleUrlOverride = "https://tiles.openfreemap.org/styles/positron",
                    forceRedownload = forceRedownload
                )
                Result.success(null)
            }
            MapDownloadVersion.OSM_STANDARD_RASTER -> {
                val id = "${country.code}_${version.code}"
                val packId = "${country.code.lowercase(Locale.US)}_osm_standard"
                downloadRasterTilePack(
                    id = id,
                    packId = packId,
                    title = "${country.nameEn} (OSM Standard)",
                    north = country.north,
                    south = country.south,
                    east = country.east,
                    west = country.west,
                    tileUrlTemplates = listOf("https://tile.openstreetmap.org/{z}/{x}/{y}.png"),
                    minZoom = 6,
                    maxZoom = 12,
                    maxTilesCap = 1_800,
                    forceRedownload = forceRedownload
                ).map { it }
            }
            MapDownloadVersion.OPENTOPOMAP_TOPO -> {
                val id = "${country.code}_${version.code}"
                val packId = "${country.code.lowercase(Locale.US)}_opentopomap"
                downloadRasterTilePack(
                    id = id,
                    packId = packId,
                    title = "${country.nameEn} (OpenTopoMap SRTM)",
                    north = country.north,
                    south = country.south,
                    east = country.east,
                    west = country.west,
                    tileUrlTemplates = listOf(
                        "https://a.tile.opentopomap.org/{z}/{x}/{y}.png",
                        "https://b.tile.opentopomap.org/{z}/{x}/{y}.png",
                        "https://c.tile.opentopomap.org/{z}/{x}/{y}.png"
                    ),
                    minZoom = 6,
                    maxZoom = 12,
                    maxTilesCap = 1_800,
                    forceRedownload = forceRedownload
                ).map { it }
            }
            MapDownloadVersion.MAPSFORGE_V5 -> {
                val id = "${country.code}_${version.code}"
                val fileName = "${country.code.lowercase()}_v5.map"
                downloadMapsforgeFromUrl(id, fileName, country.mapsforgeV5Url, isZip = false, forceRedownload = forceRedownload)
            }
            MapDownloadVersion.OPENANDROMAPS_V5 -> {
                val url = country.openAndroMapsV5Url
                    ?: return Result.failure(IllegalStateException("OpenAndroMaps v5 not available for ${country.nameEn}; select Mapsforge v5 instead."))
                val id = "${country.code}_${version.code}"
                val fileName = "${country.code.lowercase()}_oam_v5.map"
                downloadMapsforgeFromUrl(id, fileName, url, isZip = true, forceRedownload = forceRedownload)
            }
            MapDownloadVersion.OPENANDROMAPS_V4 -> {
                val url = country.openAndroMapsV4Url
                    ?: return Result.failure(IllegalStateException("OpenAndroMaps v4 not available for ${country.nameEn}; select Mapsforge v5 instead."))
                val id = "${country.code}_${version.code}"
                val fileName = "${country.code.lowercase()}_oam_v4.map"
                downloadMapsforgeFromUrl(id, fileName, url, isZip = true, forceRedownload = forceRedownload)
            }
        }
    }

    /**
     * One-call helper to download the currently active online map source for a bounding box.
     */
    suspend fun downloadActiveOnlineMapArea(
        sourceId: String,
        regionName: String,
        north: Double,
        south: Double,
        east: Double,
        west: Double,
        forceRedownload: Boolean = false
    ): Result<OfflineMapFileEntry?> {
        val slug = regionName.trim().lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "area_${System.currentTimeMillis()}" }
        return when (sourceId) {
            MapStyleBuilder.SOURCE_OPENTOPOMAP -> {
                val packId = "${slug}_opentopomap"
                downloadRasterTilePack(
                    id = "AREA_$packId",
                    packId = packId,
                    title = "$regionName (OpenTopoMap SRTM)",
                    north = north,
                    south = south,
                    east = east,
                    west = west,
                    tileUrlTemplates = listOf(
                        "https://a.tile.opentopomap.org/{z}/{x}/{y}.png",
                        "https://b.tile.opentopomap.org/{z}/{x}/{y}.png",
                        "https://c.tile.opentopomap.org/{z}/{x}/{y}.png"
                    ),
                    forceRedownload = forceRedownload
                ).map { it }
            }
            MapStyleBuilder.SOURCE_OSM_STANDARD -> {
                Result.failure(
                    IllegalArgumentException(
                        "Bulk offline tile downloads from tile.openstreetmap.org are not permitted under the OSM Tile Usage Policy. Use OpenFreeMap vector packs or a Mapsforge .map file instead."
                    )
                )
            }
            MapStyleBuilder.SOURCE_OPENFREEMAP_BRIGHT,
            MapStyleBuilder.SOURCE_OPENFREEMAP_POSITRON,
            MapStyleBuilder.SOURCE_OUTDOOR_TOURING,
            "",
            MapStyleBuilder.SOURCE_OPENFREEMAP_LIBERTY -> {
                val maxSpan = maxOf(abs(north - south), abs(east - west))
                val areaMaxZoom = if (maxSpan <= 1.2) 14.0 else 13.0
                val styleUrl = when (sourceId) {
                    MapStyleBuilder.SOURCE_OPENFREEMAP_BRIGHT -> "https://tiles.openfreemap.org/styles/bright"
                    MapStyleBuilder.SOURCE_OPENFREEMAP_POSITRON -> "https://tiles.openfreemap.org/styles/positron"
                    else -> "https://tiles.openfreemap.org/styles/liberty"
                }
                startNativeTilePyramidDownload(
                    regionName = nativeAreaRegionNameFor(sourceId, regionName) ?: "$regionName (Outdoor Touring)",
                    north = north,
                    south = south,
                    east = east,
                    west = west,
                    minZoom = 5.0,
                    maxZoom = areaMaxZoom,
                    theme = MapVisualTheme.DAY,
                    styleUrlOverride = styleUrl,
                    forceRedownload = forceRedownload
                )
                Result.success(null)
            }
            else -> Result.failure(IllegalArgumentException("Unsupported or already-offline map source: $sourceId"))
        }
    }

    /**
     * Universal concurrent raster tile-pack downloader with Mercator auto-zoom trimming,
     * mirror round-robin + retry, instant disk resume, and live progress publishing.
     */
    suspend fun downloadRasterTilePack(
        id: String,
        packId: String,
        title: String,
        north: Double,
        south: Double,
        east: Double,
        west: Double,
        tileUrlTemplates: List<String>,
        minZoom: Int = 6,
        maxZoom: Int = 12,
        maxTilesCap: Int = 1_800,
        forceRedownload: Boolean = false
    ): Result<OfflineMapFileEntry> = withContext(Dispatchers.IO) {
        require(tileUrlTemplates.isNotEmpty()) { "tileUrlTemplates must not be empty" }
        val safePackId = packId.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank {
            "pack_${System.currentTimeMillis()}"
        }
        val packDir = File(tilePacksDir(), safePackId)

        val nLat = maxOf(north, south).coerceIn(-85.0511, 85.0511)
        val sLat = minOf(north, south).coerceIn(-85.0511, 85.0511)
        val wLon = minOf(west, east).coerceIn(-180.0, 180.0)
        val eLon = maxOf(west, east).coerceIn(-180.0, 180.0)

        val safeMinZoom = minZoom.coerceIn(0, 18)
        var effectiveMaxZoom = maxZoom.coerceIn(safeMinZoom, 18)

        fun countTilesForRange(zMin: Int, zMax: Int): Long {
            var count = 0L
            for (z in zMin..zMax) {
                val xMin = lonToTileX(wLon, z)
                val xMax = lonToTileX(eLon, z)
                val yMin = latToTileY(nLat, z)
                val yMax = latToTileY(sLat, z)
                count += (xMax - xMin + 1).toLong() * (yMax - yMin + 1).toLong()
            }
            return count
        }

        val cap = maxTilesCap.coerceAtLeast(1)
        while (effectiveMaxZoom > safeMinZoom && countTilesForRange(safeMinZoom, effectiveMaxZoom) > cap.toLong()) {
            effectiveMaxZoom--
        }

        val tiles = ArrayList<Triple<Int, Int, Int>>(cap.coerceAtMost(4096))
        for (z in safeMinZoom..effectiveMaxZoom) {
            val xMin = lonToTileX(wLon, z)
            val xMax = lonToTileX(eLon, z)
            val yMin = latToTileY(nLat, z)
            val yMax = latToTileY(sLat, z)
            val cx = (xMin + xMax) / 2.0
            val cy = (yMin + yMax) / 2.0
            val zoomTiles = ArrayList<Triple<Int, Int, Int>>()
            for (x in xMin..xMax) {
                for (y in yMin..yMax) {
                    zoomTiles.add(Triple(z, x, y))
                }
            }
            zoomTiles.sortBy { (_, x, y) -> hypot(x - cx, y - cy) }
            val remaining = cap - tiles.size
            if (remaining <= 0) break
            if (zoomTiles.size <= remaining) {
                tiles.addAll(zoomTiles)
            } else {
                tiles.addAll(zoomTiles.take(remaining))
                break
            }
        }

        val providerKey = normalizeRasterProviderKey(tileUrlTemplates.first())
        val siblingPackDirs: List<Pair<File, TilePackManifest>> = if (providerKey.isNotBlank()) {
            tilePacksDir().listFiles()
                ?.filter { it.isDirectory && it.absolutePath != packDir.absolutePath }
                ?.mapNotNull { dir ->
                    val m = readTilePackManifest(dir) ?: return@mapNotNull null
                    if (normalizeRasterProviderKey(m.fallbackUrlTemplate) == providerKey) dir to m else null
                }
                .orEmpty()
        } else {
            emptyList()
        }

        if (!forceRedownload && tiles.isNotEmpty()) {
            fun packCoversAndHasAllTiles(dir: File, manifest: TilePackManifest?): Boolean {
                if (manifest == null) return false
                if (!boundsContain(manifest.north, manifest.south, manifest.east, manifest.west, nLat, sLat, eLon, wLon)) {
                    return false
                }
                if (manifest.minZoom > safeMinZoom || manifest.maxZoom < effectiveMaxZoom) {
                    return false
                }
                return tiles.all { (z, x, y) ->
                    val f = File(dir, "$z/$x/$y.png")
                    f.exists() && f.isFile && f.length() > 0L
                }
            }

            val ownManifest = if (packDir.isDirectory) readTilePackManifest(packDir) else null
            val existingDir: File? = when {
                packCoversAndHasAllTiles(packDir, ownManifest) -> packDir
                else -> siblingPackDirs.firstOrNull { (dir, manifest) -> packCoversAndHasAllTiles(dir, manifest) }?.first
            }

            if (existingDir != null) {
                val existingSize = existingDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                val existingName = readTilePackManifest(existingDir)?.packId ?: existingDir.name
                _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(
                    id = id,
                    filename = title,
                    isDownloading = false,
                    progressFraction = 1f,
                    bytesDownloaded = existingSize,
                    totalBytes = existingSize
                ))
                return@withContext Result.success(
                    OfflineMapFileEntry(
                        file = existingDir,
                        name = existingName,
                        kind = "TILEPACK",
                        sizeBytes = existingSize
                    )
                )
            }
        }

        val policy = NetworkPolicyGuard.checkDownloadAllowed(context)
        if (policy != NetworkCheckResult.ALLOWED) {
            val msg = NetworkPolicyGuard.blockMessage(policy, currentLang())
            _nativePackError.value = msg
            return@withContext Result.failure(IllegalStateException(msg))
        }
        packDir.mkdirs()

        val totalTiles = tiles.size.coerceAtLeast(1)
        val completedTiles = AtomicInteger(0)
        val succeededTiles = AtomicInteger(0)
        val newlySavedTiles = AtomicInteger(0)
        val bytesOnDisk = AtomicLong(0L)
        val lastEmitMs = AtomicLong(0L)
        val progressLock = Any()
        val manifestWriteLock = Any()

        fun persistManifestSnapshot(useDiskWalk: Boolean = false) {
            synchronized(manifestWriteLock) {
                val sizeBytes = if (useDiskWalk) {
                    packDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                } else {
                    bytesOnDisk.get().coerceAtLeast(0L)
                }
                writeTilePackManifest(
                    packDir,
                    TilePackManifest(
                        packId = safePackId,
                        title = title,
                        north = nLat,
                        south = sLat,
                        east = eLon,
                        west = wLon,
                        minZoom = safeMinZoom,
                        maxZoom = effectiveMaxZoom,
                        fallbackUrlTemplate = tileUrlTemplates.firstOrNull(),
                        tileCount = succeededTiles.get(),
                        sizeBytes = sizeBytes
                    )
                )
            }
        }

        _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(
            id = id,
            filename = title,
            isDownloading = true,
            progressFraction = 0f,
            bytesDownloaded = 0L,
            totalBytes = 0L
        ))

        val currentJob = coroutineContext[Job]
        if (currentJob != null) {
            activeDownloadJobs[id] = currentJob
        }

        try {
            val semaphore = Semaphore(4)
            coroutineScope {
                tiles.forEachIndexed { idx, (z, x, y) ->
                    launch {
                        semaphore.withPermit {
                            if (!isActive) throw CancellationException("TilePack download cancelled")
                            val tileFile = File(packDir, "$z/$x/$y.png")
                            if (!forceRedownload && tileFile.exists() && tileFile.isFile && tileFile.length() > 0L) {
                                bytesOnDisk.addAndGet(tileFile.length())
                                succeededTiles.incrementAndGet()
                            } else {
                                var copiedFromSibling = false
                                if (!forceRedownload) {
                                    for ((sibDir, _) in siblingPackDirs) {
                                        val sibTile = File(sibDir, "$z/$x/$y.png")
                                        if (sibTile.exists() && sibTile.isFile && sibTile.length() > 0L) {
                                            try {
                                                tileFile.parentFile?.mkdirs()
                                                sibTile.copyTo(tileFile, overwrite = true)
                                                bytesOnDisk.addAndGet(tileFile.length())
                                                succeededTiles.incrementAndGet()
                                                if (newlySavedTiles.incrementAndGet() % 50 == 0) {
                                                    persistManifestSnapshot()
                                                }
                                                copiedFromSibling = true
                                                break
                                            } catch (_: Exception) {
                                            }
                                        }
                                    }
                                }
                                if (!copiedFromSibling) {
                                    var saved = false
                                    for (attempt in 0..1) {
                                        if (!isActive) throw CancellationException("TilePack download cancelled")
                                        val template = tileUrlTemplates[(idx + attempt) % tileUrlTemplates.size]
                                        val url = template
                                            .replace("{z}", z.toString())
                                            .replace("{x}", x.toString())
                                            .replace("{y}", y.toString())
                                        var retryAfterBackoff = false
                                        try {
                                            val req = Request.Builder()
                                                .url(url)
                                                .header("User-Agent", "KurveCounter-Android/1.0 (https://github.com/motogeek)")
                                                .build()
                                            httpClient.newCall(req).execute().use { resp ->
                                                if ((resp.code == 429 || resp.code == 503) && attempt == 0) {
                                                    retryAfterBackoff = true
                                                } else if (resp.isSuccessful) {
                                                    val bytes = resp.body?.bytes()
                                                    if (bytes != null && bytes.isNotEmpty()) {
                                                        tileFile.parentFile?.mkdirs()
                                                        val tmp = File(tileFile.parentFile, "$y.png.part")
                                                        FileOutputStream(tmp).use { it.write(bytes) }
                                                        if (tileFile.exists()) tileFile.delete()
                                                        if (!tmp.renameTo(tileFile)) {
                                                            tmp.copyTo(tileFile, overwrite = true)
                                                            tmp.delete()
                                                        }
                                                        bytesOnDisk.addAndGet(bytes.size.toLong())
                                                        succeededTiles.incrementAndGet()
                                                        if (newlySavedTiles.incrementAndGet() % 50 == 0) {
                                                            persistManifestSnapshot()
                                                        }
                                                        saved = true
                                                    }
                                                }
                                            }
                                        } catch (ce: CancellationException) {
                                            throw ce
                                        } catch (_: Exception) {
                                        }
                                        if (saved) break
                                        if (retryAfterBackoff) {
                                            delay(400L)
                                        }
                                    }
                                }
                            }

                            val done = completedTiles.incrementAndGet()
                            val now = System.currentTimeMillis()
                            val prevEmit = lastEmitMs.get()
                            if (done >= totalTiles || now - prevEmit >= 160L) {
                                synchronized(progressLock) {
                                    if (done >= totalTiles || now - lastEmitMs.get() >= 160L) {
                                        lastEmitMs.set(now)
                                        val dlBytes = bytesOnDisk.get()
                                        val estTotal = if (done > 0 && dlBytes > 0L) {
                                            ((dlBytes.toDouble() / done) * totalTiles).toLong().coerceAtLeast(dlBytes)
                                        } else 0L
                                        val frac = (done.toFloat() / totalTiles.toFloat()).coerceIn(0f, 1f)
                                        _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(
                                            id = id,
                                            filename = title,
                                            isDownloading = true,
                                            progressFraction = frac,
                                            bytesDownloaded = dlBytes,
                                            totalBytes = estTotal
                                        ))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (succeededTiles.get() < 1) {
                val err = "No raster tiles could be downloaded for $title"
                _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(
                    id = id,
                    filename = title,
                    isDownloading = false,
                    error = err
                ))
                return@withContext Result.failure(IllegalStateException(err))
            }

            persistManifestSnapshot(useDiskWalk = true)
            val totalSizeBytes = packDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(
                id = id,
                filename = title,
                isDownloading = false,
                progressFraction = 1f,
                bytesDownloaded = totalSizeBytes,
                totalBytes = totalSizeBytes
            ))
            Result.success(
                OfflineMapFileEntry(
                    file = packDir,
                    name = safePackId,
                    kind = "TILEPACK",
                    sizeBytes = totalSizeBytes
                )
            )
        } catch (ce: CancellationException) {
            _pmtilesDownloads.value = _pmtilesDownloads.value - id
            throw ce
        } catch (e: Exception) {
            _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(
                id = id,
                filename = title,
                isDownloading = false,
                error = e.message
            ))
            Result.failure(e)
        } finally {
            if (succeededTiles.get() > 0) {
                persistManifestSnapshot(useDiskWalk = true)
            }
            activeDownloadJobs.remove(id)
        }
    }

    private fun lonToTileX(lon: Double, zoom: Int): Int {
        val n = 1 shl zoom
        return floor((lon + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
    }

    private fun latToTileY(lat: Double, zoom: Int): Int {
        val n = 1 shl zoom
        val latRad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
        return floor(y).toInt().coerceIn(0, n - 1)
    }

    suspend fun downloadMapsforgeFromUrl(
        id: String,
        targetMapFilename: String,
        url: String,
        isZip: Boolean = url.endsWith(".zip", ignoreCase = true),
        forceRedownload: Boolean = false
    ): Result<OfflineMapFileEntry> = withContext(Dispatchers.IO) {
        val safeName = targetMapFilename.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .let { if (it.endsWith(".map", true)) it else "$it.map" }
        val target = File(mapsforgeDir(), safeName)
        if (!forceRedownload && isValidMapsforgeFile(target)) {
            setActiveMapsforgeMapName(target.name)
            _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(
                id = id,
                filename = safeName,
                isDownloading = false,
                progressFraction = 1f,
                bytesDownloaded = target.length(),
                totalBytes = target.length()
            ))
            return@withContext Result.success(
                OfflineMapFileEntry(
                    file = target,
                    name = target.name,
                    kind = "MAPSFORGE_MAP",
                    sizeBytes = target.length()
                )
            )
        }
        val targetKey = "mapsforge:${safeName.lowercase(Locale.US)}"
        if (!inFlightFileTargets.add(targetKey)) {
            return@withContext Result.failure(IllegalStateException("$safeName is already downloading"))
        }
        val tmpDownload = File(mapsforgeDir(), if (isZip) "$safeName.zip.part" else "$safeName.part")
        try {
            val policy = NetworkPolicyGuard.checkDownloadAllowed(context)
            if (policy != NetworkCheckResult.ALLOWED) {
                val msg = NetworkPolicyGuard.blockMessage(policy, currentLang())
                _nativePackError.value = msg
                return@withContext Result.failure(IllegalStateException(msg))
            }
            _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(id, safeName, isDownloading = true))
            ResumableFileDownloader.downloadWithResume(
                httpClient = httpClient,
                url = url,
                partFile = tmpDownload,
                forceRedownload = forceRedownload,
                registerCall = { activeDownloadCalls[id] = it },
                onProgress = { downloaded, total ->
                    val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(
                        id = id,
                        filename = safeName,
                        isDownloading = true,
                        progressFraction = frac,
                        bytesDownloaded = downloaded,
                        totalBytes = total
                    ))
                }
            )

            if (isZip) {
                val extractedTmp = File(mapsforgeDir(), "$safeName.unzip.part")
                var foundMap = false
                try {
                    tmpDownload.inputStream().use { fis ->
                        ZipInputStream(fis).use { zis ->
                            var entry = zis.nextEntry
                            while (entry != null) {
                                if (!entry.isDirectory && entry.name.endsWith(".map", ignoreCase = true)) {
                                    FileOutputStream(extractedTmp).use { out ->
                                        val buf = ByteArray(64 * 1024)
                                        while (true) {
                                            val r = zis.read(buf)
                                            if (r <= 0) break
                                            out.write(buf, 0, r)
                                        }
                                    }
                                    foundMap = true
                                    break
                                }
                                entry = zis.nextEntry
                            }
                        }
                    }
                } catch (ze: ZipException) {
                    ResumableFileDownloader.deletePartialAndMeta(tmpDownload)
                    extractedTmp.delete()
                    throw IllegalStateException("Downloaded ZIP did not contain a valid Mapsforge .map file", ze)
                }
                ResumableFileDownloader.deletePartialAndMeta(tmpDownload)
                if (!foundMap || !isValidMapsforgeFile(extractedTmp)) {
                    extractedTmp.delete()
                    throw IllegalStateException("Downloaded ZIP did not contain a valid Mapsforge .map file")
                }
                if (target.exists()) target.delete()
                if (!extractedTmp.renameTo(target)) {
                    extractedTmp.copyTo(target, overwrite = true)
                    extractedTmp.delete()
                }
            } else {
                if (!isValidMapsforgeFile(tmpDownload)) {
                    ResumableFileDownloader.deletePartialAndMeta(tmpDownload)
                    throw IllegalStateException("Downloaded file is not a valid Mapsforge binary OSM .map archive")
                }
                if (target.exists()) target.delete()
                if (!tmpDownload.renameTo(target)) {
                    tmpDownload.copyTo(target, overwrite = true)
                    ResumableFileDownloader.deletePartialAndMeta(tmpDownload)
                } else {
                    ResumableFileDownloader.metaFileFor(tmpDownload).delete()
                }
            }

            setActiveMapsforgeMapName(target.name)
            _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(
                id = id,
                filename = safeName,
                isDownloading = false,
                progressFraction = 1f,
                bytesDownloaded = target.length(),
                totalBytes = target.length()
            ))
            Result.success(
                OfflineMapFileEntry(
                    file = target,
                    name = target.name,
                    kind = "MAPSFORGE_MAP",
                    sizeBytes = target.length()
                )
            )
        } catch (ce: CancellationException) {
            _pmtilesDownloads.value = _pmtilesDownloads.value - id
            throw ce
        } catch (e: IOException) {
            _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(id, safeName, error = e.message))
            Result.failure(e)
        } catch (e: Exception) {
            ResumableFileDownloader.deletePartialAndMeta(tmpDownload)
            _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(id, safeName, error = e.message))
            Result.failure(e)
        } finally {
            activeDownloadCalls.remove(id)
            inFlightFileTargets.remove(targetKey)
        }
    }

    suspend fun downloadPmtilesFromUrl(
        id: String,
        filename: String,
        url: String,
        forceRedownload: Boolean = false
    ): Result<OfflineMapFileEntry> = withContext(Dispatchers.IO) {
        val safeName = filename.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .let { if (it.endsWith(".pmtiles", true)) it else "$it.pmtiles" }
        val target = File(pmtilesDir(), safeName)
        val kind = if (safeName.contains("srtm", true) || safeName.contains("contour", true)) "SRTM_PMTILES" else "PMTILES"
        if (!forceRedownload && isValidPmtilesFile(target)) {
            _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(
                id = id,
                filename = safeName,
                isDownloading = false,
                progressFraction = 1f,
                bytesDownloaded = target.length(),
                totalBytes = target.length()
            ))
            return@withContext Result.success(
                OfflineMapFileEntry(
                    file = target,
                    name = target.name,
                    kind = kind,
                    sizeBytes = target.length(),
                    pmtilesUri = "pmtiles://file://${target.absolutePath}"
                )
            )
        }
        val targetKey = "pmtiles:${safeName.lowercase(Locale.US)}"
        if (!inFlightFileTargets.add(targetKey)) {
            return@withContext Result.failure(IllegalStateException("$safeName is already downloading"))
        }
        val tmp = File(pmtilesDir(), "$safeName.part")
        _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(id, safeName, isDownloading = true))
        try {
            ResumableFileDownloader.downloadWithResume(
                httpClient = httpClient,
                url = url,
                partFile = tmp,
                forceRedownload = forceRedownload,
                maxBytes = 4_000_000_000L,
                expectedHeaderMagic = "PMTiles",
                registerCall = { activeDownloadCalls[id] = it },
                onProgress = { downloaded, total ->
                    val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(
                        id = id,
                        filename = safeName,
                        isDownloading = true,
                        progressFraction = frac,
                        bytesDownloaded = downloaded,
                        totalBytes = total
                    ))
                }
            )
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                ResumableFileDownloader.deletePartialAndMeta(tmp)
            } else {
                ResumableFileDownloader.metaFileFor(tmp).delete()
            }
            _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(
                id = id,
                filename = safeName,
                isDownloading = false,
                progressFraction = 1f,
                bytesDownloaded = target.length(),
                totalBytes = target.length()
            ))
            Result.success(
                OfflineMapFileEntry(
                    file = target,
                    name = target.name,
                    kind = kind,
                    sizeBytes = target.length(),
                    pmtilesUri = "pmtiles://file://${target.absolutePath}"
                )
            )
        } catch (ce: CancellationException) {
            _pmtilesDownloads.value = _pmtilesDownloads.value - id
            throw ce
        } catch (e: IOException) {
            _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(id, safeName, error = e.message))
            Result.failure(e)
        } catch (e: Exception) {
            ResumableFileDownloader.deletePartialAndMeta(tmp)
            _pmtilesDownloads.value = _pmtilesDownloads.value + (id to PmtilesDownloadState(id, safeName, error = e.message))
            Result.failure(e)
        } finally {
            activeDownloadCalls.remove(id)
            inFlightFileTargets.remove(targetKey)
        }
    }

    // --- Native MapLibre OfflineManager TilePyramid Downloads ---
    private fun isStatusCompleted(status: OfflineRegionStatus?): Boolean {
        if (status == null) return false
        return status.isComplete || (
            status.requiredResourceCount > 0L &&
                status.completedResourceCount >= status.requiredResourceCount &&
                (status.isRequiredResourceCountPrecise || status.completedResourceSize > 0L)
            )
    }

    fun refreshNativeOfflinePacks() {
        MapLibreInitializer.ensureInitialized(context)
        val offlineManager = OfflineManager.getInstance(context)
        offlineManager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                val regions = offlineRegions.orEmpty()
                val liveIds = regions.map { it.id }.toSet()
                if (liveIds.isNotEmpty()) {
                    pruneOrphanedManifestFiles(nativePacksMetaDir(), liveIds)
                }
                val vaultFile = PersistentStorageManager.vectorVaultDbFile(context)
                val shouldAutoRestore = regions.isEmpty() &&
                    PersistentStorageManager.isValidSqliteHeader(vaultFile) &&
                    vaultFile.length() > 4096L &&
                    autoVaultRestoreAttempted.compareAndSet(false, true)
                val prefs = TelemetryPreferences(context)
                if (!shouldAutoRestore && prefs.selectedMapSourceId.startsWith("OFFLINE_NATIVE_PACK:")) {
                    val selectedRegionId = prefs.selectedMapSourceId.removePrefix("OFFLINE_NATIVE_PACK:").toLongOrNull()
                    if (selectedRegionId == null || selectedRegionId !in liveIds) {
                        prefs.selectedMapSourceId = ""
                    }
                }
                if (regions.isEmpty()) {
                    _nativePacks.value = emptyList()
                    if (shouldAutoRestore) {
                        restoreVectorPacksFromVaultOrUri(treeUri = null) { _, _ -> }
                    }
                    return
                }
                ioScope.launch {
                    PersistentStorageManager.backupVectorDatabaseToVault(context)
                }
                val collected = mutableListOf<NativeOfflinePackUi>()
                var remaining = regions.size
                for (region in regions) {
                    val name = try {
                        String(region.metadata, Charsets.UTF_8).ifBlank { "Region #${region.id}" }
                    } catch (_: Exception) {
                        "Region #${region.id}"
                    }
                    region.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                        override fun onStatus(status: OfflineRegionStatus?) {
                            val reqCount = status?.requiredResourceCount ?: 0L
                            val compCount = status?.completedResourceCount ?: 0L
                            val compBytes = status?.completedResourceSize ?: 0L
                            val isDone = (status?.isComplete == true) || (reqCount > 0L && compCount >= reqCount)
                            if (isDone && status?.downloadState == OfflineRegion.STATE_ACTIVE) {
                                try {
                                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                } catch (_: Exception) {
                                }
                            }
                            val existingManifest = readNativePackManifest(region.id)
                            val def = region.definition as? OfflineTilePyramidRegionDefinition
                            val styleUrl = existingManifest?.styleUrl?.takeIf { it.isNotBlank() }
                                ?: def?.styleURL?.takeIf { it.isNotBlank() }
                                ?: "https://tiles.openfreemap.org/styles/liberty"
                            val bounds = def?.bounds
                            writeNativePackManifest(
                                NativePackManifest(
                                    regionId = region.id,
                                    name = name,
                                    styleUrl = styleUrl,
                                    north = existingManifest?.north ?: bounds?.latitudeNorth ?: 49.62,
                                    south = existingManifest?.south ?: bounds?.latitudeSouth ?: 47.73,
                                    east = existingManifest?.east ?: bounds?.longitudeEast ?: 22.57,
                                    west = existingManifest?.west ?: bounds?.longitudeWest ?: 16.83,
                                    minZoom = existingManifest?.minZoom ?: def?.minZoom ?: 6.0,
                                    maxZoom = existingManifest?.maxZoom ?: def?.maxZoom ?: 12.0,
                                    completedBytes = compBytes,
                                    isComplete = isDone
                                )
                            )
                            collected.add(
                                NativeOfflinePackUi(
                                    regionId = region.id,
                                    name = name,
                                    completedResources = compCount,
                                    requiredResources = reqCount,
                                    completedBytes = compBytes,
                                    isComplete = isDone,
                                    isActive = if (isDone) false else status?.downloadState == OfflineRegion.STATE_ACTIVE
                                )
                            )
                            remaining--
                            if (remaining <= 0) {
                                _nativePacks.value = collected.sortedBy { it.regionId }
                            }
                        }

                        override fun onError(error: String?) {
                            remaining--
                            if (remaining <= 0) {
                                _nativePacks.value = collected.sortedBy { it.regionId }
                            }
                        }
                    })
                }
            }

            override fun onError(error: String) {}
        })
    }

    fun startNativeTilePyramidDownload(
        regionName: String,
        north: Double,
        south: Double,
        east: Double,
        west: Double,
        minZoom: Double = 6.0,
        maxZoom: Double = 13.0,
        theme: MapVisualTheme = MapVisualTheme.DAY,
        styleUrlOverride: String? = null,
        forceRedownload: Boolean = false
    ) {
        val policy = NetworkPolicyGuard.checkDownloadAllowed(context)
        if (policy != NetworkCheckResult.ALLOWED) {
            _nativePackError.value = NetworkPolicyGuard.blockMessage(policy, currentLang())
            return
        }
        MapLibreInitializer.ensureInitialized(context)
        val offlineManager = OfflineManager.getInstance(context)
        offlineManager.setOfflineMapboxTileCountLimit(500_000L)

        val resolvedStyleUrl = if (!styleUrlOverride.isNullOrBlank()) {
            styleUrlOverride
        } else {
            val styleJson = MapStyleBuilder.buildStyleJson(theme)
            val key = "pyramid_${theme.code.lowercase(Locale.US)}"
            mapsforgeTileServer.registerStyleJsonUrl(key, styleJson) ?: run {
                val styleFile = File(stylesDir(), "offline_pyramid_style_${theme.code.lowercase(Locale.US)}.json")
                styleFile.writeText(styleJson)
                "file://${styleFile.absolutePath}"
            }
        }

        val nLat = maxOf(north, south).coerceIn(-85.0, 85.0)
        val sLat = minOf(north, south).coerceIn(-85.0, 85.0).let { if (it >= nLat) (nLat - 0.05).coerceAtLeast(-85.0) else it }
        val eLon = maxOf(east, west).coerceIn(-180.0, 180.0)
        val wLon = minOf(east, west).coerceIn(-180.0, 180.0).let { if (it >= eLon) (eLon - 0.05).coerceAtLeast(-180.0) else it }

        val safeMinZoom = minZoom.coerceIn(0.0, 18.0)
        val cappedMax = resolveVectorPackMaxZoom(
            north = nLat,
            south = sLat,
            east = eLon,
            west = wLon,
            minZoom = safeMinZoom,
            requestedMaxZoom = maxZoom
        ).coerceIn(safeMinZoom, 18.0)

        val pendingKey = "${regionName.trim().lowercase(Locale.US)}|${resolvedStyleUrl.lowercase(Locale.US)}"
        if (!pendingNativeDownloadKeys.add(pendingKey)) return

        val bounds = LatLngBounds.Builder()
            .include(LatLng(nLat, eLon))
            .include(LatLng(sLat, wLon))
            .build()
        val definition = OfflineTilePyramidRegionDefinition(
            resolvedStyleUrl,
            bounds,
            safeMinZoom,
            cappedMax,
            context.resources.displayMetrics.density
        )
        val metadata = regionName.toByteArray(Charsets.UTF_8)

        fun createNewRegion() {
            try {
                offlineManager.createOfflineRegion(definition, metadata, object : OfflineManager.CreateOfflineRegionCallback {
                    override fun onCreate(offlineRegion: OfflineRegion) {
                        pendingNativeDownloadKeys.remove(pendingKey)
                        _nativePackError.value = null
                        writeNativePackManifest(
                            NativePackManifest(
                                regionId = offlineRegion.id,
                                name = regionName,
                                styleUrl = resolvedStyleUrl,
                                north = nLat,
                                south = sLat,
                                east = eLon,
                                west = wLon,
                                minZoom = safeMinZoom,
                                maxZoom = cappedMax,
                                completedBytes = 0L,
                                isComplete = false
                            )
                        )
                        attachObserverAndStart(
                            region = offlineRegion,
                            name = regionName,
                            styleUrl = resolvedStyleUrl,
                            north = nLat,
                            south = sLat,
                            east = eLon,
                            west = wLon,
                            minZoom = safeMinZoom,
                            maxZoom = cappedMax
                        )
                    }

                    override fun onError(error: String) {
                        pendingNativeDownloadKeys.remove(pendingKey)
                        _nativePackError.value = error
                    }
                })
            } catch (e: Exception) {
                pendingNativeDownloadKeys.remove(pendingKey)
                _nativePackError.value = e.message
            }
        }

        if (forceRedownload) {
            createNewRegion()
            return
        }

        try {
            offlineManager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
                override fun onList(offlineRegions: Array<OfflineRegion>?) {
                    val existingRegion = offlineRegions.orEmpty().firstOrNull { region ->
                        val def = region.definition as? OfflineTilePyramidRegionDefinition ?: return@firstOrNull false
                        if (def.styleURL != resolvedStyleUrl) return@firstOrNull false
                        val existingName = try {
                            String(region.metadata, Charsets.UTF_8).trim()
                        } catch (_: Exception) {
                            ""
                        }
                        val nameMatches = existingName.isNotBlank() &&
                            existingName.equals(regionName.trim(), ignoreCase = true)
                        val existingBounds = def.bounds
                        val boundsAndZoomCover = existingBounds != null && boundsContain(
                            outerNorth = existingBounds.latitudeNorth,
                            outerSouth = existingBounds.latitudeSouth,
                            outerEast = existingBounds.longitudeEast,
                            outerWest = existingBounds.longitudeWest,
                            innerNorth = nLat,
                            innerSouth = sLat,
                            innerEast = eLon,
                            innerWest = wLon
                        ) && def.minZoom <= safeMinZoom + 0.01 && def.maxZoom >= cappedMax - 0.01
                        nameMatches || boundsAndZoomCover
                    }

                    if (existingRegion == null) {
                        createNewRegion()
                        return
                    }

                    existingRegion.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                        override fun onStatus(status: OfflineRegionStatus?) {
                            pendingNativeDownloadKeys.remove(pendingKey)
                            _nativePackError.value = null
                            if (isStatusCompleted(status)) {
                                refreshNativeOfflinePacks()
                                return
                            }
                            val existingName = try {
                                String(existingRegion.metadata, Charsets.UTF_8).ifBlank { regionName }
                            } catch (_: Exception) {
                                regionName
                            }
                            val def = existingRegion.definition as? OfflineTilePyramidRegionDefinition
                            val b = def?.bounds
                            val isActive = status?.downloadState == OfflineRegion.STATE_ACTIVE
                            attachObserverAndStart(
                                region = existingRegion,
                                name = existingName,
                                styleUrl = def?.styleURL ?: resolvedStyleUrl,
                                north = b?.latitudeNorth ?: nLat,
                                south = b?.latitudeSouth ?: sLat,
                                east = b?.longitudeEast ?: eLon,
                                west = b?.longitudeWest ?: wLon,
                                minZoom = def?.minZoom ?: safeMinZoom,
                                maxZoom = def?.maxZoom ?: cappedMax,
                                startDownload = !isActive
                            )
                        }

                        override fun onError(error: String?) {
                            pendingNativeDownloadKeys.remove(pendingKey)
                            _nativePackError.value = error
                        }
                    })
                }

                override fun onError(error: String) {
                    createNewRegion()
                }
            })
        } catch (e: Exception) {
            pendingNativeDownloadKeys.remove(pendingKey)
            _nativePackError.value = e.message
        }
    }

    private fun attachObserverAndStart(
        region: OfflineRegion,
        name: String,
        styleUrl: String = "https://tiles.openfreemap.org/styles/liberty",
        north: Double = 49.62,
        south: Double = 47.73,
        east: Double = 22.57,
        west: Double = 16.83,
        minZoom: Double = 6.0,
        maxZoom: Double = 12.0,
        startDownload: Boolean = true
    ) {
        region.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) {
                val isDone = isStatusCompleted(status)
                val updated = NativeOfflinePackUi(
                    regionId = region.id,
                    name = name,
                    completedResources = status.completedResourceCount,
                    requiredResources = status.requiredResourceCount,
                    completedBytes = status.completedResourceSize,
                    isComplete = isDone,
                    isActive = if (isDone) false else status.downloadState == OfflineRegion.STATE_ACTIVE
                )
                val list = _nativePacks.value.filterNot { it.regionId == region.id } + updated
                _nativePacks.value = list.sortedBy { it.regionId }

                if (isDone || (status.requiredResourceCount > 0L && status.completedResourceCount >= status.requiredResourceCount)) {
                    writeNativePackManifest(
                        NativePackManifest(
                            regionId = region.id,
                            name = name,
                            styleUrl = styleUrl,
                            north = north,
                            south = south,
                            east = east,
                            west = west,
                            minZoom = minZoom,
                            maxZoom = maxZoom,
                            completedBytes = status.completedResourceSize,
                            isComplete = isDone
                        )
                    )
                }
                if (isDone) {
                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                    ioScope.launch {
                        PersistentStorageManager.backupVectorDatabaseToVault(context)
                    }
                }
            }

            override fun onError(error: OfflineRegionError) {
                _nativePackError.value = error.message
            }
            override fun mapboxTileCountLimitExceeded(limit: Long) {
                _nativePackError.value = "Tile count limit exceeded ($limit)"
            }
        })
        if (startDownload) {
            region.setDownloadState(OfflineRegion.STATE_ACTIVE)
        }
    }

    fun setNativePackPaused(regionId: Long, paused: Boolean) {
        MapLibreInitializer.ensureInitialized(context)
        OfflineManager.getInstance(context).getOfflineRegion(regionId, object : OfflineManager.GetOfflineRegionCallback {
            override fun onRegion(offlineRegion: OfflineRegion) {
                if (paused) {
                    offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                    ioScope.launch {
                        PersistentStorageManager.backupVectorDatabaseToVault(context)
                    }
                    refreshNativeOfflinePacks()
                } else {
                    val name = try {
                        String(offlineRegion.metadata, Charsets.UTF_8).ifBlank { "Region #${offlineRegion.id}" }
                    } catch (_: Exception) {
                        "Region #${offlineRegion.id}"
                    }
                    val manifest = readNativePackManifest(offlineRegion.id)
                    val def = offlineRegion.definition as? OfflineTilePyramidRegionDefinition
                    attachObserverAndStart(
                        region = offlineRegion,
                        name = name,
                        styleUrl = manifest?.styleUrl ?: def?.styleURL ?: "https://tiles.openfreemap.org/styles/liberty",
                        north = manifest?.north ?: def?.bounds?.latitudeNorth ?: 49.62,
                        south = manifest?.south ?: def?.bounds?.latitudeSouth ?: 47.73,
                        east = manifest?.east ?: def?.bounds?.longitudeEast ?: 22.57,
                        west = manifest?.west ?: def?.bounds?.longitudeWest ?: 16.83,
                        minZoom = manifest?.minZoom ?: def?.minZoom ?: 6.0,
                        maxZoom = manifest?.maxZoom ?: def?.maxZoom ?: 12.0
                    )
                }
            }

            override fun onRegionNotFound() {}
            override fun onError(error: String) {
                _nativePackError.value = error
            }
        })
    }

    /**
     * Polls MapLibre offline pack state until [regionName] completes, pauses, errors, or is cancelled.
     * On cancellation, pauses any active matching pack so downloaded tiles remain incremental in `mbgl-offline.db`.
     */
    suspend fun awaitNativePackDownload(
        regionName: String,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result<Unit> {
        val targetName = regionName.trim()
        _nativePackError.value = null
        var seenPack = false
        var seenActive = false
        val appearDeadlineMs = System.currentTimeMillis() + 15_000L

        try {
            while (true) {
                val err = _nativePackError.value
                if (err != null) {
                    return Result.failure(IllegalStateException(err))
                }

                val pack = _nativePacks.value.firstOrNull {
                    it.name.trim().equals(targetName, ignoreCase = true)
                }

                if (pack != null) {
                    seenPack = true
                    if (pack.isActive) {
                        seenActive = true
                    }
                    val frac = if (pack.requiredResources > 0L) {
                        (pack.completedResources.toFloat() / pack.requiredResources.toFloat()).coerceIn(0f, 1f)
                    } else if (pack.isComplete) {
                        1f
                    } else {
                        0f
                    }
                    val pct = (frac * 100f).toInt()
                    val mb = String.format(Locale.US, "%.1f", pack.completedBytes / (1024.0 * 1024.0))
                    onProgress(frac, "$regionName: $pct% ($mb MB)")

                    if (pack.isComplete) {
                        return Result.success(Unit)
                    }
                    if (seenActive && !pack.isActive) {
                        return Result.failure(
                            IllegalStateException("Offline region $regionName paused or stopped before completion")
                        )
                    }
                } else {
                    if (seenPack) {
                        return Result.failure(IllegalStateException("Offline region $regionName was removed"))
                    }
                    if (System.currentTimeMillis() >= appearDeadlineMs) {
                        return Result.failure(IllegalStateException("Timed out waiting for offline region $regionName"))
                    }
                }

                delay(400L)
            }
        } catch (ce: CancellationException) {
            val activePack = _nativePacks.value.firstOrNull {
                it.name.trim().equals(targetName, ignoreCase = true) && it.isActive && !it.isComplete
            }
            if (activePack != null) {
                setNativePackPaused(activePack.regionId, paused = true)
            }
            throw ce
        }
    }

    fun deleteNativePack(regionId: Long) {
        MapLibreInitializer.ensureInitialized(context)
        File(nativePacksMetaDir(), "$regionId.json").delete()
        val prefs = TelemetryPreferences(context)
        if (prefs.selectedMapSourceId == "OFFLINE_NATIVE_PACK:$regionId") {
            prefs.selectedMapSourceId = ""
        }
        OfflineManager.getInstance(context).getOfflineRegion(regionId, object : OfflineManager.GetOfflineRegionCallback {
            override fun onRegion(offlineRegion: OfflineRegion) {
                offlineRegion.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                    override fun onDelete() {
                        val updated = _nativePacks.value.filterNot { it.regionId == regionId }
                        _nativePacks.value = updated
                        ioScope.launch {
                            PersistentStorageManager.backupVectorDatabaseToVault(
                                context,
                                forceOverwriteEvenIfEmpty = updated.isEmpty()
                            )
                        }
                    }

                    override fun onError(error: String) {}
                })
            }

            override fun onRegionNotFound() {}
            override fun onError(error: String) {}
        })
    }

    fun restoreVectorPacksFromVaultOrUri(
        treeUri: Uri? = null,
        onResult: (Boolean, String) -> Unit
    ) {
        ioScope.launch {
            val resolved = PersistentStorageManager.resolveBestRestoreCandidateFile(context, treeUri)
            if (resolved == null) {
                withContext(Dispatchers.Main) {
                    onResult(
                        false,
                        currentLang().pick(
                            "No valid vector map backup found",
                            "Nenašla sa žiadna platná záloha vektorových máp",
                            "ไม่พบไฟล์สำรองแผนที่เวกเตอร์ที่ใช้งานได้"
                        )
                    )
                }
                return@launch
            }
            val (sourceFile, isTemporaryStage) = resolved
            val vaultDb = PersistentStorageManager.vectorVaultDbFile(context)
            if (!PersistentStorageManager.isValidSqliteHeader(vaultDb) ||
                PersistentStorageManager.countRegionsInSqliteFile(vaultDb) == 0
            ) {
                PersistentStorageManager.backupDbFileSafely(sourceFile, vaultDb)
            }
            withContext(Dispatchers.Main) {
                MapLibreInitializer.ensureInitialized(context)
                try {
                    OfflineManager.getInstance(context).mergeOfflineRegions(
                        sourceFile.absolutePath,
                        object : OfflineManager.MergeOfflineRegionsCallback {
                            override fun onMerge(offlineRegions: Array<OfflineRegion>?) {
                                if (isTemporaryStage) {
                                    runCatching { sourceFile.delete() }
                                }
                                val count = offlineRegions?.size ?: 0
                                ioScope.launch {
                                    PersistentStorageManager.backupVectorDatabaseToVault(context)
                                }
                                refreshNativeOfflinePacks()
                                onResult(
                                    true,
                                    currentLang().pick(
                                        "Restored $count vector map pack(s)",
                                        "Obnovených $count vektorových balíkov máp",
                                        "กู้คืนชุดแผนที่เวกเตอร์ $count ชุดแล้ว"
                                    )
                                )
                            }

                            override fun onError(error: String) {
                                if (isTemporaryStage) {
                                    runCatching { sourceFile.delete() }
                                }
                                _nativePackError.value = error
                                onResult(false, error)
                            }
                        }
                    )
                } catch (t: Throwable) {
                    if (isTemporaryStage) {
                        runCatching { sourceFile.delete() }
                    }
                    val msg = t.message ?: currentLang().pick(
                        "Failed to restore vector map backup",
                        "Nepodarilo sa obnoviť zálohu vektorových máp",
                        "กู้คืนข้อมูลสำรองแผนที่เวกเตอร์ไม่สำเร็จ"
                    )
                    _nativePackError.value = msg
                    onResult(false, msg)
                }
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }

    companion object {
        private const val PREFS_NAME = "motogeek_offline_maps_prefs"
        private const val KEY_ACTIVE_STYLE_JSON = "active_style_json"
        private const val KEY_ACTIVE_MAPSFORGE_MAP = "active_mapsforge_map"
        private const val DISABLED_SENTINEL = "__NONE__"

        private val _pmtilesDownloads = MutableStateFlow<Map<String, PmtilesDownloadState>>(emptyMap())
        val pmtilesDownloads: StateFlow<Map<String, PmtilesDownloadState>> = _pmtilesDownloads.asStateFlow()

        private val _nativePacks = MutableStateFlow<List<NativeOfflinePackUi>>(emptyList())
        val nativePacks: StateFlow<List<NativeOfflinePackUi>> = _nativePacks.asStateFlow()

        private val _nativePackError = MutableStateFlow<String?>(null)
        val nativePackError: StateFlow<String?> = _nativePackError.asStateFlow()

        private val autoVaultRestoreAttempted = AtomicBoolean(false)

        val OVERLAY_PALETTE = listOf("#00E5FF", "#FFEA00", "#00E676", "#FF4081", "#B388FF")

        val CONTINENT_FILTERS = listOf("All", "Europe", "Asia", "Africa", "Americas", "Oceania")

        internal fun pruneOrphanedManifestFiles(metaDir: File, liveRegionIds: Set<Long>): Set<Long> {
            val files = metaDir.listFiles() ?: return emptySet()
            val deletedIds = mutableSetOf<Long>()
            for (file in files) {
                if (!file.isFile || !file.name.endsWith(".json", ignoreCase = true)) continue
                val id = file.nameWithoutExtension.toLongOrNull()
                if (id == null || id !in liveRegionIds) {
                    if (file.delete() && id != null) {
                        deletedIds.add(id)
                    }
                }
            }
            return deletedIds
        }

        internal fun cleanupStalePartFilesInDir(
            dir: File,
            keyPrefix: String,
            inFlightKeys: Set<String>,
            maxAgeMs: Long,
            nowMs: Long = System.currentTimeMillis()
        ): Int {
            val files = dir.listFiles() ?: return 0
            var deleted = 0
            for (file in files) {
                if (!file.isFile || !file.name.endsWith(".part", ignoreCase = true)) continue
                if ((nowMs - file.lastModified()) < maxAgeMs) continue
                val baseName = file.name.lowercase(Locale.US)
                    .removeSuffix(".unzip.part")
                    .removeSuffix(".zip.part")
                    .removeSuffix(".part")
                val targetKey = "$keyPrefix:$baseName"
                if (targetKey !in inFlightKeys && file.delete()) {
                    try {
                        File("${file.absolutePath}.meta").delete()
                    } catch (_: Exception) {
                    }
                    deleted++
                }
            }
            return deleted
        }

        fun estimatePyramidTileCount(
            north: Double,
            south: Double,
            east: Double,
            west: Double,
            minZoom: Int,
            maxZoom: Int
        ): Long {
            if (!north.isFinite() || !south.isFinite() || !east.isFinite() || !west.isFinite()) return 0L
            val nLat = maxOf(north, south).coerceIn(-85.0511, 85.0511)
            val sLat = minOf(north, south).coerceIn(-85.0511, 85.0511)
            val eLon = maxOf(east, west).coerceIn(-180.0, 180.0)
            val wLon = minOf(east, west).coerceIn(-180.0, 180.0)
            val safeMin = minZoom.coerceIn(0, 18)
            val safeMax = maxZoom.coerceIn(safeMin, 18)

            fun lonToTileX(lon: Double, z: Int): Long {
                val n = (1L shl z).toDouble()
                return floor((lon + 180.0) / 360.0 * n).toLong().coerceIn(0L, (1L shl z) - 1L)
            }

            fun latToTileY(lat: Double, z: Int): Long {
                val n = (1L shl z).toDouble()
                val latRad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
                val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
                return floor(y).toLong().coerceIn(0L, (1L shl z) - 1L)
            }

            var total = 0L
            for (z in safeMin..safeMax) {
                val x0 = lonToTileX(wLon, z)
                val x1 = lonToTileX(eLon, z)
                val y0 = latToTileY(nLat, z)
                val y1 = latToTileY(sLat, z)
                val w = abs(x1 - x0) + 1L
                val h = abs(y1 - y0) + 1L
                val count = w * h
                total = if (Long.MAX_VALUE - total < count) Long.MAX_VALUE else total + count
            }
            return total
        }

        fun resolveVectorPackMaxZoom(
            north: Double,
            south: Double,
            east: Double,
            west: Double,
            minZoom: Double,
            requestedMaxZoom: Double,
            maxTileBudget: Long = 45_000L
        ): Double {
            if (!north.isFinite() || !south.isFinite() || !east.isFinite() || !west.isFinite()) {
                return minZoom.coerceIn(0.0, 18.0)
            }
            val nLat = maxOf(north, south).coerceIn(-85.0511, 85.0511)
            val sLat = minOf(north, south).coerceIn(-85.0511, 85.0511)
            val eLon = maxOf(east, west).coerceIn(-180.0, 180.0)
            val wLon = minOf(east, west).coerceIn(-180.0, 180.0)
            val maxSpan = maxOf(abs(nLat - sLat), abs(eLon - wLon))
            val safeMin = minZoom.coerceIn(0.0, 18.0)
            val spanCap = if (maxSpan <= 1.2) 14.0 else 13.0
            val ceiling = minOf(requestedMaxZoom.coerceIn(safeMin, 18.0), spanCap).coerceAtLeast(safeMin)
            val floorZ = if (maxSpan > 40.0) safeMin else maxOf(safeMin, 10.0).coerceAtMost(ceiling)
            val safeBudget = maxTileBudget.coerceAtLeast(1L)

            val minInt = floor(safeMin).toInt().coerceIn(0, 18)
            val topInt = floor(ceiling).toInt().coerceIn(minInt, 18)
            val floorInt = floor(floorZ).toInt().coerceIn(minInt, topInt)

            for (z in topInt downTo floorInt) {
                val est = estimatePyramidTileCount(nLat, sLat, eLon, wLon, minInt, z)
                if (est <= safeBudget) {
                    return if (z == topInt) ceiling else z.toDouble()
                }
            }
            return floorZ
        }

        fun boundsContain(
            outerNorth: Double,
            outerSouth: Double,
            outerEast: Double,
            outerWest: Double,
            innerNorth: Double,
            innerSouth: Double,
            innerEast: Double,
            innerWest: Double,
            toleranceDeg: Double = 0.02
        ): Boolean {
            if (!outerNorth.isFinite() || !outerSouth.isFinite() ||
                !outerEast.isFinite() || !outerWest.isFinite() ||
                !innerNorth.isFinite() || !innerSouth.isFinite() ||
                !innerEast.isFinite() || !innerWest.isFinite() ||
                !toleranceDeg.isFinite()
            ) {
                return false
            }
            val tol = toleranceDeg.coerceAtLeast(0.0)
            val oN = maxOf(outerNorth, outerSouth)
            val oS = minOf(outerNorth, outerSouth)
            val oE = maxOf(outerEast, outerWest)
            val oW = minOf(outerEast, outerWest)
            val iN = maxOf(innerNorth, innerSouth)
            val iS = minOf(innerNorth, innerSouth)
            val iE = maxOf(innerEast, innerWest)
            val iW = minOf(innerEast, innerWest)
            return oN + tol >= iN && oS - tol <= iS && oE + tol >= iE && oW - tol <= iW
        }

        fun normalizeRasterProviderKey(template: String?): String {
            val cleaned = template.orEmpty()
                .trim()
                .lowercase(Locale.US)
                .removePrefix("https://")
                .removePrefix("http://")
            return cleaned.replace(Regex("""^(?:[a-d]|\{s\})\."""), "")
        }

        fun findCountries(query: String, catalog: List<CountryMapSpec> = worldwideCatalog.value): List<CountryMapSpec> {
            val q = query.trim().lowercase(Locale.US)
            if (q.isEmpty()) return catalog
            return catalog.filter {
                it.nameEn.lowercase(Locale.US).contains(q) ||
                    it.nameSk.lowercase(Locale.US).contains(q) ||
                    it.nameTh.lowercase(Locale.US).contains(q) ||
                    it.code.lowercase(Locale.US).contains(q) ||
                    it.region.lowercase(Locale.US).contains(q)
            }
        }

        val COUNTRY_CATALOG = listOf(
            // --- EUROPE ---
            CountryMapSpec(
                code = "SK", nameEn = "Slovakia", nameSk = "Slovensko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/slovakia.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Slovakia.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Slovakia.zip",
                north = 49.62, south = 47.73, east = 22.57, west = 16.83,
                brouterSegments = listOf("E15_N45.rd5", "E20_N45.rd5"),
                nameTh = "สโลวาเกีย"
            ),
            CountryMapSpec(
                code = "CZ", nameEn = "Czech Republic", nameSk = "Česko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/czech-republic.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Czech-Republic.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Czech-Republic.zip",
                north = 51.06, south = 48.55, east = 18.86, west = 12.09,
                brouterSegments = listOf("E10_N45.rd5", "E15_N45.rd5", "E10_N50.rd5", "E15_N50.rd5"),
                nameTh = "สาธารณรัฐเช็ก"
            ),
            CountryMapSpec(
                code = "AT", nameEn = "Austria", nameSk = "Rakúsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/austria.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Austria.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Austria.zip",
                north = 49.02, south = 46.37, east = 17.16, west = 9.53,
                brouterSegments = listOf("E10_N45.rd5", "E15_N45.rd5"),
                nameTh = "ออสเตรีย"
            ),
            CountryMapSpec(
                code = "PL", nameEn = "Poland", nameSk = "Poľsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/poland.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Poland.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Poland.zip",
                north = 54.84, south = 49.00, east = 24.15, west = 14.12,
                brouterSegments = listOf("E15_N45.rd5", "E15_N50.rd5", "E20_N50.rd5"),
                nameTh = "โปแลนด์"
            ),
            CountryMapSpec(
                code = "HU", nameEn = "Hungary", nameSk = "Maďarsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/hungary.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Hungary.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Hungary.zip",
                north = 48.59, south = 45.74, east = 22.90, west = 16.11,
                brouterSegments = listOf("E15_N45.rd5", "E20_N45.rd5"),
                nameTh = "ฮังการี"
            ),
            CountryMapSpec(
                code = "DE", nameEn = "Germany", nameSk = "Nemecko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/germany.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Alps.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Alps.zip",
                north = 55.06, south = 47.27, east = 15.04, west = 5.87,
                brouterSegments = listOf("E5_N45.rd5", "E10_N45.rd5", "E5_N50.rd5", "E10_N50.rd5"),
                nameTh = "เยอรมนี"
            ),
            CountryMapSpec(
                code = "CH", nameEn = "Switzerland", nameSk = "Švajčiarsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/switzerland.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Switzerland.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Switzerland.zip",
                north = 47.81, south = 45.82, east = 10.49, west = 5.96,
                brouterSegments = listOf("E5_N45.rd5", "E10_N45.rd5"),
                nameTh = "สวิตเซอร์แลนด์"
            ),
            CountryMapSpec(
                code = "SI", nameEn = "Slovenia", nameSk = "Slovinsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/slovenia.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Slovenia.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Slovenia.zip",
                north = 46.88, south = 45.42, east = 16.61, west = 13.38,
                brouterSegments = listOf("E10_N45.rd5", "E15_N45.rd5"),
                nameTh = "สโลวีเนีย"
            ),
            CountryMapSpec(
                code = "HR", nameEn = "Croatia", nameSk = "Chorvátsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/croatia.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Balkan.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Balkan.zip",
                north = 46.55, south = 42.39, east = 19.45, west = 13.49,
                brouterSegments = listOf("E15_N40.rd5", "E15_N45.rd5"),
                nameTh = "โครเอเชีย"
            ),
            CountryMapSpec(
                code = "IT", nameEn = "Italy", nameSk = "Taliansko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/italy.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Italy-North.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Italy-North.zip",
                north = 47.09, south = 36.65, east = 18.52, west = 6.62,
                brouterSegments = listOf("E5_N45.rd5", "E10_N45.rd5", "E10_N40.rd5"),
                nameTh = "อิตาลี"
            ),
            CountryMapSpec(
                code = "FR", nameEn = "France", nameSk = "Francúzsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/france.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/France-South.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/France-South.zip",
                north = 51.09, south = 42.33, east = 8.23, west = -4.79,
                brouterSegments = listOf("E0_N45.rd5", "E5_N45.rd5"),
                nameTh = "ฝรั่งเศส"
            ),
            CountryMapSpec(
                code = "ES", nameEn = "Spain", nameSk = "Španielsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/spain.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Spain-Portugal.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Spain-Portugal.zip",
                north = 43.79, south = 36.00, east = 3.33, west = -9.30,
                brouterSegments = listOf("W5_N40.rd5", "E0_N40.rd5"),
                nameTh = "สเปน"
            ),
            CountryMapSpec(
                code = "PT", nameEn = "Portugal", nameSk = "Portugalsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/portugal.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Portugal.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Portugal.zip",
                north = 42.15, south = 36.96, east = -6.19, west = -9.50,
                brouterSegments = listOf("W10_N35.rd5", "W10_N40.rd5"),
                nameTh = "โปรตุเกส"
            ),
            CountryMapSpec(
                code = "GB", nameEn = "Great Britain", nameSk = "Veľká Británia", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/great-britain.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Great-Britain.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Great-Britain.zip",
                north = 58.64, south = 49.96, east = 1.76, west = -6.23,
                brouterSegments = listOf("W5_N50.rd5", "E0_N50.rd5"),
                nameTh = "สหราชอาณาจักร"
            ),
            CountryMapSpec(
                code = "RO", nameEn = "Romania", nameSk = "Rumunsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/romania.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Romania.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Romania.zip",
                north = 48.27, south = 43.62, east = 29.71, west = 20.26,
                brouterSegments = listOf("E20_N45.rd5", "E25_N45.rd5"),
                nameTh = "โรมาเนีย"
            ),
            CountryMapSpec(
                code = "BG", nameEn = "Bulgaria", nameSk = "Bulharsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/bulgaria.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Bulgaria.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Bulgaria.zip",
                north = 44.22, south = 41.24, east = 28.61, west = 22.36,
                brouterSegments = listOf("E20_N40.rd5", "E25_N40.rd5"),
                nameTh = "บัลแกเรีย"
            ),
            CountryMapSpec(
                code = "GR", nameEn = "Greece", nameSk = "Grécko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/greece.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Greece.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Greece.zip",
                north = 41.75, south = 34.80, east = 28.25, west = 19.37,
                brouterSegments = listOf("E20_N35.rd5", "E20_N40.rd5"),
                nameTh = "กรีซ"
            ),
            CountryMapSpec(
                code = "NL", nameEn = "Netherlands", nameSk = "Holandsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/netherlands.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Netherlands.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Netherlands.zip",
                north = 53.55, south = 50.75, east = 7.22, west = 3.36,
                brouterSegments = listOf("E0_N50.rd5", "E5_N50.rd5"),
                nameTh = "เนเธอร์แลนด์"
            ),
            CountryMapSpec(
                code = "BE", nameEn = "Belgium", nameSk = "Belgicko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/belgium.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Belgium.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Belgium.zip",
                north = 51.51, south = 49.50, east = 6.41, west = 2.55,
                brouterSegments = listOf("E0_N50.rd5", "E5_N50.rd5"),
                nameTh = "เบลเยียม"
            ),
            CountryMapSpec(
                code = "DK", nameEn = "Denmark", nameSk = "Dánsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/denmark.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Denmark.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Denmark.zip",
                north = 57.75, south = 54.56, east = 15.16, west = 8.08,
                brouterSegments = listOf("E5_N55.rd5", "E10_N55.rd5"),
                nameTh = "เดนมาร์ก"
            ),
            CountryMapSpec(
                code = "NO", nameEn = "Norway", nameSk = "Nórsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/norway.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Norway.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Norway.zip",
                north = 71.18, south = 57.96, east = 31.16, west = 4.65,
                brouterSegments = listOf("E5_N60.rd5", "E10_N60.rd5"),
                nameTh = "นอร์เวย์"
            ),
            CountryMapSpec(
                code = "SE", nameEn = "Sweden", nameSk = "Švédsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/sweden.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Sweden.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Sweden.zip",
                north = 69.06, south = 55.34, east = 24.16, west = 10.96,
                brouterSegments = listOf("E10_N55.rd5", "E15_N55.rd5"),
                nameTh = "สวีเดน"
            ),
            CountryMapSpec(
                code = "FI", nameEn = "Finland", nameSk = "Fínsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/finland.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Finland.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Finland.zip",
                north = 70.09, south = 59.81, east = 31.59, west = 20.55,
                brouterSegments = listOf("E20_N60.rd5", "E25_N60.rd5"),
                nameTh = "ฟินแลนด์"
            ),
            CountryMapSpec(
                code = "TR", nameEn = "Turkey", nameSk = "Turecko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/turkey.map",
                north = 42.11, south = 35.82, east = 44.83, west = 25.67,
                brouterSegments = listOf("E25_N40.rd5", "E30_N35.rd5", "E35_N35.rd5"),
                nameTh = "ตุรกี"
            ),
            CountryMapSpec(
                code = "RS", nameEn = "Serbia", nameSk = "Srbsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/serbia.map",
                north = 46.19, south = 42.23, east = 23.01, west = 18.85,
                brouterSegments = listOf("E20_N40.rd5", "E20_N45.rd5"),
                nameTh = "เซอร์เบีย"
            ),
            CountryMapSpec(
                code = "BA", nameEn = "Bosnia & Herzegovina", nameSk = "Bosna a Hercegovina", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/bosnia-herzegovina.map",
                north = 45.28, south = 42.56, east = 19.62, west = 15.72,
                brouterSegments = listOf("E15_N40.rd5", "E15_N45.rd5"),
                nameTh = "บอสเนียและเฮอร์เซโกวีนา"
            ),
            CountryMapSpec(
                code = "AL", nameEn = "Albania", nameSk = "Albánsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/albania.map",
                north = 42.66, south = 39.64, east = 21.06, west = 19.26,
                brouterSegments = listOf("E15_N40.rd5", "E20_N40.rd5"),
                nameTh = "แอลเบเนีย"
            ),
            CountryMapSpec(
                code = "UA", nameEn = "Ukraine", nameSk = "Ukrajina", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/ukraine.map",
                north = 52.38, south = 44.39, east = 40.23, west = 22.14,
                brouterSegments = listOf("E20_N45.rd5", "E25_N45.rd5", "E30_N50.rd5"),
                nameTh = "ยูเครน"
            ),
            CountryMapSpec(
                code = "IE", nameEn = "Ireland", nameSk = "Írsko", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/ireland-and-northern-ireland.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Ireland.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Ireland.zip",
                north = 55.38, south = 51.42, east = -5.43, west = -10.48,
                brouterSegments = listOf("W10_N50.rd5", "W10_N55.rd5"),
                nameTh = "ไอร์แลนด์"
            ),
            CountryMapSpec(
                code = "IS", nameEn = "Iceland", nameSk = "Island", region = "Europe",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/iceland.map",
                openAndroMapsV5Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV5/europe/Iceland.zip",
                openAndroMapsV4Url = "https://ftp.gwdg.de/pub/misc/openstreetmap/openandromaps/mapsV4/europe/Iceland.zip",
                north = 66.54, south = 63.39, east = -13.49, west = -24.54,
                brouterSegments = listOf("W25_N60.rd5", "W20_N65.rd5"),
                nameTh = "ไอซ์แลนด์"
            ),

            // --- ASIA ---
            CountryMapSpec(
                code = "TH", nameEn = "Thailand", nameSk = "Thajsko", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/thailand.map",
                north = 20.46, south = 5.61, east = 105.64, west = 97.34,
                brouterSegments = listOf("E95_N15.rd5", "E100_N10.rd5", "E100_N15.rd5", "E95_N5.rd5"),
                nameTh = "ไทย"
            ),
            CountryMapSpec(
                code = "VN", nameEn = "Vietnam", nameSk = "Vietnam", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/vietnam.map",
                north = 23.39, south = 8.56, east = 109.46, west = 102.14,
                brouterSegments = listOf("E105_N10.rd5", "E105_N15.rd5", "E105_N20.rd5"),
                nameTh = "เวียดนาม"
            ),
            CountryMapSpec(
                code = "JP", nameEn = "Japan", nameSk = "Japonsko", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/japan.map",
                north = 45.52, south = 24.25, east = 145.82, west = 122.93,
                brouterSegments = listOf("E135_N35.rd5", "E140_N35.rd5", "E130_N30.rd5"),
                nameTh = "ญี่ปุ่น"
            ),
            CountryMapSpec(
                code = "ID", nameEn = "Indonesia", nameSk = "Indonézia", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/indonesia.map",
                north = 5.91, south = -11.01, east = 141.02, west = 95.01,
                brouterSegments = listOf("E105_S10.rd5", "E110_S10.rd5", "E115_S10.rd5"),
                nameTh = "อินโดนีเซีย"
            ),
            CountryMapSpec(
                code = "MY", nameEn = "Malaysia & Singapore", nameSk = "Malajzia a Singapur", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/malaysia-singapore-brunei.map",
                north = 7.36, south = 0.85, east = 119.27, west = 99.64,
                brouterSegments = listOf("E100_N0.rd5", "E100_N5.rd5"),
                nameTh = "มาเลเซียและสิงคโปร์"
            ),
            CountryMapSpec(
                code = "KR", nameEn = "South Korea", nameSk = "Južná Kórea", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/south-korea.map",
                north = 38.61, south = 33.11, east = 130.93, west = 124.61,
                brouterSegments = listOf("E125_N35.rd5"),
                nameTh = "เกาหลีใต้"
            ),
            CountryMapSpec(
                code = "PH", nameEn = "Philippines", nameSk = "Filipíny", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/philippines.map",
                north = 21.12, south = 4.59, east = 126.60, west = 116.93,
                brouterSegments = listOf("E120_N10.rd5", "E120_N15.rd5"),
                nameTh = "ฟิลิปปินส์"
            ),
            CountryMapSpec(
                code = "IN", nameEn = "India", nameSk = "India", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/india.map",
                north = 35.51, south = 6.75, east = 97.40, west = 68.18,
                brouterSegments = listOf("E75_N25.rd5", "E75_N15.rd5", "E70_N20.rd5"),
                nameTh = "อินเดีย"
            ),
            CountryMapSpec(
                code = "TW", nameEn = "Taiwan", nameSk = "Taiwan", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/taiwan.map",
                north = 25.30, south = 21.90, east = 122.01, west = 120.04,
                brouterSegments = listOf("E120_N20.rd5", "E120_N25.rd5"),
                nameTh = "ไต้หวัน"
            ),
            CountryMapSpec(
                code = "LA", nameEn = "Laos", nameSk = "Laos", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/laos.map",
                north = 22.50, south = 13.91, east = 107.69, west = 100.09,
                brouterSegments = listOf("E100_N15.rd5", "E100_N20.rd5", "E105_N10.rd5", "E105_N15.rd5", "E105_N20.rd5"),
                nameTh = "ลาว"
            ),
            CountryMapSpec(
                code = "KH", nameEn = "Cambodia", nameSk = "Kambodža", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/cambodia.map",
                north = 14.69, south = 10.41, east = 107.63, west = 102.34,
                brouterSegments = listOf("E100_N10.rd5", "E105_N10.rd5"),
                nameTh = "กัมพูชา"
            ),
            CountryMapSpec(
                code = "NP", nameEn = "Nepal", nameSk = "Nepál", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/nepal.map",
                north = 30.45, south = 26.35, east = 88.20, west = 80.06,
                brouterSegments = listOf("E80_N25.rd5", "E85_N25.rd5"),
                nameTh = "เนปาล"
            ),
            CountryMapSpec(
                code = "LK", nameEn = "Sri Lanka", nameSk = "Srí Lanka", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/sri-lanka.map",
                north = 9.84, south = 5.92, east = 81.88, west = 79.65,
                brouterSegments = listOf("E80_N5.rd5"),
                nameTh = "ศรีลังกา"
            ),
            CountryMapSpec(
                code = "IL", nameEn = "Israel & Palestine", nameSk = "Izrael a Palestína", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/israel-and-palestine.map",
                north = 33.33, south = 29.49, east = 35.89, west = 34.27,
                brouterSegments = listOf("E35_N30.rd5"),
                nameTh = "อิสราเอลและปาเลสไตน์"
            ),
            CountryMapSpec(
                code = "JO", nameEn = "Jordan", nameSk = "Jordánsko", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/jordan.map",
                north = 33.37, south = 29.18, east = 39.30, west = 34.96,
                brouterSegments = listOf("E35_N30.rd5"),
                nameTh = "จอร์แดน"
            ),
            CountryMapSpec(
                code = "AE", nameEn = "UAE & GCC States", nameSk = "SAE a Perzský záliv", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/asia/gcc-states.map",
                north = 32.15, south = 16.38, east = 59.84, west = 34.57,
                brouterSegments = listOf("E55_N25.rd5", "E50_N25.rd5"),
                nameTh = "ยูเออีและกลุ่มประเทศ GCC"
            ),
            CountryMapSpec(
                code = "GE", nameEn = "Georgia", nameSk = "Gruzínsko", region = "Asia",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/europe/georgia.map",
                north = 43.59, south = 41.05, east = 46.72, west = 40.01,
                brouterSegments = listOf("E40_N40.rd5", "E45_N40.rd5"),
                nameTh = "จอร์เจีย"
            ),

            // --- AFRICA ---
            CountryMapSpec(
                code = "EG", nameEn = "Egypt", nameSk = "Egypt", region = "Africa",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/africa/egypt.map",
                north = 31.67, south = 22.00, east = 36.90, west = 24.70,
                brouterSegments = listOf("E30_N30.rd5", "E30_N25.rd5", "E25_N30.rd5"),
                nameTh = "อียิปต์"
            ),
            CountryMapSpec(
                code = "MA", nameEn = "Morocco", nameSk = "Maroko", region = "Africa",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/africa/morocco.map",
                north = 35.92, south = 27.66, east = -0.99, west = -13.17,
                brouterSegments = listOf("W10_N30.rd5", "W5_N30.rd5", "W10_N35.rd5"),
                nameTh = "โมร็อกโก"
            ),
            CountryMapSpec(
                code = "TN", nameEn = "Tunisia", nameSk = "Tunisko", region = "Africa",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/africa/tunisia.map",
                north = 37.54, south = 30.24, east = 11.60, west = 7.52,
                brouterSegments = listOf("E10_N35.rd5", "E5_N35.rd5"),
                nameTh = "ตูนิเซีย"
            ),
            CountryMapSpec(
                code = "ZA", nameEn = "South Africa", nameSk = "Južná Afrika", region = "Africa",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/africa/south-africa.map",
                north = -22.13, south = -34.83, east = 32.89, west = 16.45,
                brouterSegments = listOf("E15_S35.rd5", "E25_S30.rd5", "E25_S25.rd5"),
                nameTh = "แอฟริกาใต้"
            ),
            CountryMapSpec(
                code = "NA", nameEn = "Namibia", nameSk = "Namíbia", region = "Africa",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/africa/namibia.map",
                north = -16.96, south = -28.97, east = 25.26, west = 11.73,
                brouterSegments = listOf("E15_S25.rd5", "E15_S20.rd5"),
                nameTh = "นามิเบีย"
            ),
            CountryMapSpec(
                code = "KE", nameEn = "Kenya", nameSk = "Keňa", region = "Africa",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/africa/kenya.map",
                north = 5.02, south = -4.68, east = 41.91, west = 33.91,
                brouterSegments = listOf("E35_S5.rd5", "E35_N0.rd5"),
                nameTh = "เคนยา"
            ),
            CountryMapSpec(
                code = "TZ", nameEn = "Tanzania", nameSk = "Tanzánia", region = "Africa",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/africa/tanzania.map",
                north = -0.99, south = -11.75, east = 40.44, west = 29.34,
                brouterSegments = listOf("E35_S10.rd5", "E35_S5.rd5"),
                nameTh = "แทนซาเนีย"
            ),
            CountryMapSpec(
                code = "DZ", nameEn = "Algeria", nameSk = "Alžírsko", region = "Africa",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/africa/algeria.map",
                north = 37.09, south = 18.96, east = 11.98, west = -8.67,
                brouterSegments = listOf("E0_N35.rd5", "E5_N35.rd5"),
                nameTh = "แอลจีเรีย"
            ),
            CountryMapSpec(
                code = "NG", nameEn = "Nigeria", nameSk = "Nigéria", region = "Africa",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/africa/nigeria.map",
                north = 13.89, south = 4.27, east = 14.68, west = 2.67,
                brouterSegments = listOf("E0_N5.rd5", "E5_N5.rd5"),
                nameTh = "ไนจีเรีย"
            ),
            CountryMapSpec(
                code = "ET", nameEn = "Ethiopia", nameSk = "Etiópia", region = "Africa",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/africa/ethiopia.map",
                north = 14.89, south = 3.40, east = 47.99, west = 32.99,
                brouterSegments = listOf("E35_N5.rd5", "E40_N5.rd5"),
                nameTh = "เอธิโอเปีย"
            ),
            CountryMapSpec(
                code = "MG", nameEn = "Madagascar", nameSk = "Madagaskar", region = "Africa",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/africa/madagascar.map",
                north = -11.95, south = -25.61, east = 50.48, west = 43.22,
                brouterSegments = listOf("E45_S20.rd5", "E45_S25.rd5"),
                nameTh = "มาดากัสการ์"
            ),

            // --- AMERICAS ---
            CountryMapSpec(
                code = "US_CA", nameEn = "USA — California", nameSk = "USA — Kalifornia", region = "Americas",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/north-america/us/california.map",
                north = 42.01, south = 32.53, east = -114.13, west = -124.41,
                brouterSegments = listOf("W125_N35.rd5", "W120_N35.rd5"),
                nameTh = "สหรัฐอเมริกา — แคลิฟอร์เนีย"
            ),
            CountryMapSpec(
                code = "US_CO", nameEn = "USA — Colorado", nameSk = "USA — Colorado", region = "Americas",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/north-america/us/colorado.map",
                north = 41.00, south = 36.99, east = -102.04, west = -109.06,
                brouterSegments = listOf("W110_N35.rd5", "W105_N35.rd5"),
                nameTh = "สหรัฐอเมริกา — โคโลราโด"
            ),
            CountryMapSpec(
                code = "US_NY", nameEn = "USA — New York", nameSk = "USA — New York", region = "Americas",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/north-america/us/new-york.map",
                north = 45.02, south = 40.50, east = -71.86, west = -79.76,
                brouterSegments = listOf("W75_N40.rd5", "W80_N40.rd5"),
                nameTh = "สหรัฐอเมริกา — นิวยอร์ก"
            ),
            CountryMapSpec(
                code = "US_TX", nameEn = "USA — Texas", nameSk = "USA — Texas", region = "Americas",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/north-america/us/texas.map",
                north = 36.50, south = 25.84, east = -93.51, west = -106.65,
                brouterSegments = listOf("W100_N30.rd5", "W95_N25.rd5"),
                nameTh = "สหรัฐอเมริกา — เท็กซัส"
            ),
            CountryMapSpec(
                code = "CA", nameEn = "Canada", nameSk = "Kanada", region = "Americas",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/north-america/canada.map",
                north = 69.00, south = 41.68, east = -52.62, west = -141.00,
                brouterSegments = listOf("W80_N40.rd5", "W125_N45.rd5"),
                nameTh = "แคนาดา"
            ),
            CountryMapSpec(
                code = "MX", nameEn = "Mexico", nameSk = "Mexiko", region = "Americas",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/north-america/mexico.map",
                north = 32.72, south = 14.53, east = -86.71, west = -117.13,
                brouterSegments = listOf("W100_N15.rd5", "W100_N20.rd5"),
                nameTh = "เม็กซิโก"
            ),
            CountryMapSpec(
                code = "CR", nameEn = "Costa Rica", nameSk = "Kostarika", region = "Americas",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/central-america/costa-rica.map",
                north = 11.22, south = 8.04, east = -82.55, west = -85.95,
                brouterSegments = listOf("W85_N5.rd5", "W85_N10.rd5"),
                nameTh = "คอสตาริกา"
            ),
            CountryMapSpec(
                code = "BR", nameEn = "Brazil", nameSk = "Brazília", region = "Americas",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/south-america/brazil.map",
                north = 5.27, south = -33.75, east = -34.79, west = -73.98,
                brouterSegments = listOf("W50_S25.rd5", "W45_S25.rd5"),
                nameTh = "บราซิล"
            ),
            CountryMapSpec(
                code = "AR", nameEn = "Argentina", nameSk = "Argentína", region = "Americas",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/south-america/argentina.map",
                north = -21.78, south = -55.06, east = -53.64, west = -73.56,
                brouterSegments = listOf("W60_S35.rd5", "W70_S40.rd5"),
                nameTh = "อาร์เจนตินา"
            ),
            CountryMapSpec(
                code = "CL", nameEn = "Chile", nameSk = "Čile", region = "Americas",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/south-america/chile.map",
                north = -17.50, south = -55.98, east = -66.42, west = -75.64,
                brouterSegments = listOf("W75_S35.rd5", "W75_S40.rd5"),
                nameTh = "ชิลี"
            ),
            CountryMapSpec(
                code = "CO", nameEn = "Colombia", nameSk = "Kolumbia", region = "Americas",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/south-america/colombia.map",
                north = 12.46, south = -4.23, east = -66.87, west = -79.00,
                brouterSegments = listOf("W75_N0.rd5", "W75_N5.rd5"),
                nameTh = "โคลอมเบีย"
            ),
            CountryMapSpec(
                code = "PE", nameEn = "Peru", nameSk = "Peru", region = "Americas",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/south-america/peru.map",
                north = -0.04, south = -18.35, east = -68.65, west = -81.33,
                brouterSegments = listOf("W80_S15.rd5", "W75_S15.rd5"),
                nameTh = "เปรู"
            ),

            // --- OCEANIA ---
            CountryMapSpec(
                code = "AU", nameEn = "Australia", nameSk = "Austrália", region = "Oceania",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/australia-oceania/australia.map",
                north = -10.69, south = -43.63, east = 153.64, west = 113.15,
                brouterSegments = listOf("E150_S35.rd5", "E145_S40.rd5", "E150_S30.rd5"),
                nameTh = "ออสเตรเลีย"
            ),
            CountryMapSpec(
                code = "NZ", nameEn = "New Zealand", nameSk = "Nový Zéland", region = "Oceania",
                mapsforgeV5Url = "https://download.mapsforge.org/maps/v5/australia-oceania/new-zealand.map",
                north = -34.39, south = -47.29, east = 178.55, west = 166.43,
                brouterSegments = listOf("E170_S45.rd5", "E175_S40.rd5"),
                nameTh = "นิวซีแลนด์"
            )
        )

        private val _worldwideCatalog = MutableStateFlow(COUNTRY_CATALOG)
        val worldwideCatalog: StateFlow<List<CountryMapSpec>> = _worldwideCatalog.asStateFlow()

        val OPEN_PRESETS = listOf(
            ProtomapsRegionPreset(
                id = "openfreemap_slovakia",
                titleEn = "Slovakia Vector Region (OpenFreeMap / OSM)",
                titleSk = "Slovensko — vektorový región (OpenFreeMap / OSM)",
                subtitle = "Native MapLibre TilePyramid vector cache (z6–z13)",
                url = "https://tiles.openfreemap.org/styles/liberty",
                supportsDirectPmtilesDownload = false,
                tilePyramidStyleUrl = "https://tiles.openfreemap.org/styles/liberty",
                north = 49.62, south = 47.73, east = 22.57, west = 16.83,
                titleTh = "ภูมิภาคเวกเตอร์สโลวาเกีย (OpenFreeMap / OSM)",
                subtitleSk = "Natívna MapLibre TilePyramid vektorová cache (z6–z13)",
                subtitleTh = "แคชเวกเตอร์ MapLibre TilePyramid แบบเนทีฟ (z6–z13)"
            ),
            ProtomapsRegionPreset(
                id = "openfreemap_central_europe",
                titleEn = "Central Europe Vector (SK/CZ/AT/PL/HU)",
                titleSk = "Stredná Európa vektorová (SK/CZ/AT/PL/HU)",
                subtitle = "Native MapLibre TilePyramid vector cache (z5–z11)",
                url = "https://tiles.openfreemap.org/styles/liberty",
                supportsDirectPmtilesDownload = false,
                tilePyramidStyleUrl = "https://tiles.openfreemap.org/styles/liberty",
                north = 51.1, south = 46.3, east = 24.1, west = 12.0,
                titleTh = "เวกเตอร์ยุโรปกลาง (SK/CZ/AT/PL/HU)",
                subtitleSk = "Natívna MapLibre TilePyramid vektorová cache (z5–z11)",
                subtitleTh = "แคชเวกเตอร์ MapLibre TilePyramid แบบเนทีฟ (z5–z11)"
            ),
            ProtomapsRegionPreset(
                id = "srtm_contours_carpathians",
                titleEn = "Carpathians / Alps SRTM Topo (Offroad)",
                titleSk = "Karpaty / Alpy SRTM Topo (Offroad)",
                subtitle = "Topographic elevation & SRTM contours (OpenTopoMap TilePyramid)",
                url = "https://tile.opentopomap.org/{z}/{x}/{y}.png",
                isSrtmLayer = true,
                supportsDirectPmtilesDownload = false,
                north = 49.65, south = 46.50, east = 23.00, west = 14.00,
                titleTh = "คาร์เพเทียน / เทือกเขาแอลป์ SRTM Topo (ออฟโรด)",
                subtitleSk = "Topografická výška a SRTM vrstevnice (OpenTopoMap TilePyramid)",
                subtitleTh = "ระดับความสูงภูมิประเทศและเส้นชั้นความสูง SRTM (OpenTopoMap TilePyramid)"
            )
        )

        fun parseKmlCoordinates(kmlXml: String): List<RoutePoint> {
            val out = mutableListOf<RoutePoint>()
            try {
                val factory = DocumentBuilderFactory.newInstance().apply {
                    isNamespaceAware = false
                    try {
                        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                    } catch (_: Exception) {}
                }
                val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(kmlXml.toByteArray(Charsets.UTF_8)))
                val nodes = doc.getElementsByTagName("coordinates")
                for (i in 0 until nodes.length) {
                    val el = nodes.item(i) as? Element ?: continue
                    val raw = el.textContent?.trim().orEmpty()
                    raw.split(Regex("\\s+")).forEach { token ->
                        val parts = token.split(',')
                        if (parts.size >= 2) {
                            val lon = parts[0].toDoubleOrNull()
                            val lat = parts[1].toDoubleOrNull()
                            val ele = parts.getOrNull(2)?.toDoubleOrNull() ?: 0.0
                            if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                                out.add(RoutePoint(lat, lon, ele.takeIf { it.isFinite() } ?: 0.0))
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
            return out
        }
    }
}
