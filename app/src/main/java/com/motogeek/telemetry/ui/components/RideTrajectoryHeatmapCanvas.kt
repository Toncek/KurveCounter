package com.motogeek.telemetry.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.data.local.CornerEventEntity
import com.motogeek.telemetry.data.local.TelemetryTrackPointEntity
import com.motogeek.telemetry.domain.dsp.LeanAngleFilterPolicy
import com.motogeek.telemetry.domain.poi.OfflineMapPoiProvider
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.ui.theme.ApexEmeraldGreen
import com.motogeek.telemetry.ui.theme.CarbonObsidianBg
import com.motogeek.telemetry.ui.theme.RacingAmberPrimary
import com.motogeek.telemetry.ui.theme.RedlineCrimson
import com.motogeek.telemetry.ui.theme.TelemetryIceCyan
import com.motogeek.telemetry.ui.theme.TftSurfaceDark
import com.motogeek.telemetry.ui.theme.TitaniumBorder
import com.motogeek.telemetry.ui.theme.WarningGold
import com.motogeek.telemetry.ui.theme.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class HeatmapMode {
    LEAN_ANGLE,
    BRAKING_ACCEL,
    SPEED
}

data class MercatorTileCoord(
    val zoom: Int,
    val x: Int,
    val y: Int
)

private data class LoadedMapTile(
    val bitmap: ImageBitmap,
    val needsDarkScrim: Boolean
)

/**
 * Pure Web Mercator projection, tile-zoom selection, and Start/Finish place formatting helpers.
 */
object RideTrajectoryMercator {
    const val TILE_SIZE_PX = 256.0
    const val MIN_TILE_ZOOM = 8
    const val MAX_TILE_ZOOM = 16
    const val MAX_COVERING_TILES = 24
    private const val MAX_MERCATOR_LAT = 85.05112878

    fun lonToWorldX(lon: Double, zoom: Int): Double {
        if (!lon.isFinite()) return 0.0
        val safeZoom = zoom.coerceIn(0, 22)
        val worldSize = TILE_SIZE_PX * (1 shl safeZoom)
        val clampedLon = lon.coerceIn(-180.0, 180.0)
        return ((clampedLon + 180.0) / 360.0) * worldSize
    }

    fun latToWorldY(lat: Double, zoom: Int): Double {
        if (!lat.isFinite()) return 0.0
        val safeZoom = zoom.coerceIn(0, 22)
        val worldSize = TILE_SIZE_PX * (1 shl safeZoom)
        val clampedLat = lat.coerceIn(-MAX_MERCATOR_LAT, MAX_MERCATOR_LAT)
        val sinLat = sin(Math.toRadians(clampedLat)).coerceIn(-0.99999999, 0.99999999)
        val yNorm = 0.5 - ln((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * PI)
        return yNorm.coerceIn(0.0, 1.0) * worldSize
    }

    fun coveringTiles(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        zoom: Int,
        maxTiles: Int = MAX_COVERING_TILES
    ): List<MercatorTileCoord> {
        val safeZoom = zoom.coerceIn(0, 22)
        val maxIdx = (1 shl safeZoom) - 1
        val loLat = min(minLat, maxLat)
        val hiLat = max(minLat, maxLat)
        val loLon = min(minLon, maxLon)
        val hiLon = max(minLon, maxLon)

        val minX = floor(lonToWorldX(loLon, safeZoom) / TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)
        val maxX = floor(lonToWorldX(hiLon, safeZoom) / TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)
        val minY = floor(latToWorldY(hiLat, safeZoom) / TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)
        val maxY = floor(latToWorldY(loLat, safeZoom) / TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)

        val centerX = (minX + maxX) / 2.0
        val centerY = (minY + maxY) / 2.0
        val tiles = ArrayList<MercatorTileCoord>((maxX - minX + 1) * (maxY - minY + 1))
        for (ty in minY..maxY) {
            for (tx in minX..maxX) {
                tiles.add(MercatorTileCoord(safeZoom, tx, ty))
            }
        }
        return if (tiles.size <= maxTiles) {
            tiles
        } else {
            tiles.sortedBy { t ->
                val dx = t.x - centerX
                val dy = t.y - centerY
                dx * dx + dy * dy
            }.take(maxTiles)
        }
    }

    fun computeTileZoom(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        widthPx: Int,
        heightPx: Int
    ): Int = computeTileZoom(minLat, maxLat, minLon, maxLon, widthPx.toFloat(), heightPx.toFloat())

    fun computeTileZoom(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        widthPx: Float,
        heightPx: Float
    ): Int {
        val loLat = min(minLat, maxLat)
        val hiLat = max(minLat, maxLat)
        val loLon = min(minLon, maxLon)
        val hiLon = max(minLon, maxLon)
        if (!loLat.isFinite() || !hiLat.isFinite() || !loLon.isFinite() || !hiLon.isFinite()) {
            return MIN_TILE_ZOOM
        }
        val safeW = max(widthPx, 256f).toDouble()
        val safeH = max(heightPx, 256f).toDouble()

        for (z in MAX_TILE_ZOOM downTo MIN_TILE_ZOOM) {
            val maxIdx = (1 shl z) - 1
            val minWX = lonToWorldX(loLon, z)
            val maxWX = lonToWorldX(hiLon, z)
            val minWY = latToWorldY(hiLat, z)
            val maxWY = latToWorldY(loLat, z)

            val minTileX = floor(minWX / TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)
            val maxTileX = floor(maxWX / TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)
            val minTileY = floor(minWY / TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)
            val maxTileY = floor(maxWY / TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)

            val tileCount = (maxTileX - minTileX + 1).toLong() * (maxTileY - minTileY + 1).toLong()
            val spanX = maxWX - minWX
            val spanY = maxWY - minWY

            if (tileCount <= MAX_COVERING_TILES.toLong() &&
                spanX <= safeW * 1.45 &&
                spanY <= safeH * 1.45
            ) {
                return z
            }
        }
        return MIN_TILE_ZOOM
    }

    fun formatStartFinishPlace(
        poiName: String?,
        distanceM: Double?,
        fallbackLat: Double,
        fallbackLon: Double
    ): String {
        val cleanName = poiName?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanName != null) {
            val validDist = distanceM?.takeIf { it.isFinite() && it >= 0.0 }
            return if (validDist != null) {
                val distText = if (validDist < 1000.0) {
                    "${validDist.roundToInt()} m"
                } else {
                    String.format(Locale.US, "%.1f km", validDist / 1000.0)
                }
                "$cleanName ($distText)"
            } else {
                cleanName
            }
        }
        if (fallbackLat.isFinite() && fallbackLon.isFinite()) {
            val latHem = if (fallbackLat >= 0.0) "N" else "S"
            val lonHem = if (fallbackLon >= 0.0) "E" else "W"
            return String.format(
                Locale.US,
                "%.3f°%s, %.3f°%s",
                abs(fallbackLat),
                latHem,
                abs(fallbackLon),
                lonHem
            )
        }
        return "—"
    }
}

private object HeatmapTileCache {
    private val memoryCache = LruCache<String, LoadedMapTile>(48)

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    fun getFromMemory(key: String): LoadedMapTile? = memoryCache.get(key)

    fun putInMemory(key: String, tile: LoadedMapTile) {
        memoryCache.put(key, tile)
    }

    suspend fun loadTile(
        context: Context,
        coord: MercatorTileCoord,
        localTileUrlTemplate: String?
    ): LoadedMapTile? = withContext(Dispatchers.IO) {
        val cacheDir = File(context.cacheDir, "heatmap_tiles")
        val localTemplate = localTileUrlTemplate?.takeIf { it.isNotBlank() }

        // 1. Try local MapsforgeTileServer (works 100% offline on DVR & phone)
        if (localTemplate != null) {
            val localKey = "local_${localTemplate.hashCode()}_${coord.zoom}_${coord.x}_${coord.y}"
            getFromMemory(localKey)?.let { return@withContext it }
            val localUrl = localTemplate
                .replace("{z}", coord.zoom.toString())
                .replace("{x}", coord.x.toString())
                .replace("{y}", coord.y.toString())
            val localTile = fetchAndDecode(localUrl, userAgent = null, needsDarkScrim = false)
            if (localTile != null) {
                putInMemory(localKey, localTile)
                return@withContext localTile
            }
        }

        // 2. Check Carto Dark disk/memory cache, then network if online
        val cartoKey = "carto_${coord.zoom}_${coord.x}_${coord.y}"
        getFromMemory(cartoKey)?.let { return@withContext it }
        val cartoDisk = File(cacheDir, "$cartoKey.png")
        readDiskTile(cartoDisk, needsDarkScrim = false)?.let {
            putInMemory(cartoKey, it)
            return@withContext it
        }

        // 3. Check OSM disk/memory cache
        val osmKey = "osm_${coord.zoom}_${coord.x}_${coord.y}"
        getFromMemory(osmKey)?.let { return@withContext it }
        val osmDisk = File(cacheDir, "$osmKey.png")

        if (!NetworkPolicyGuard.checkOnlineAllowed(context)) {
            readDiskTile(osmDisk, needsDarkScrim = true)?.let {
                putInMemory(osmKey, it)
                return@withContext it
            }
            return@withContext null
        }

        // 4. Online fallback: Carto Dark first
        val cartoUrl = "https://basemaps.cartocdn.com/dark_all/${coord.zoom}/${coord.x}/${coord.y}.png"
        val cartoTile = fetchAndDecode(
            url = cartoUrl,
            userAgent = "KurveCounter/1.0",
            needsDarkScrim = false,
            diskFile = cartoDisk
        )
        if (cartoTile != null) {
            putInMemory(cartoKey, cartoTile)
            return@withContext cartoTile
        }

        // Fallback to cached OSM before hitting OSM network
        readDiskTile(osmDisk, needsDarkScrim = true)?.let {
            putInMemory(osmKey, it)
            return@withContext it
        }

        // 5. Fallback: OSM standard tile (drawn with subtle dark scrim)
        val osmUrl = "https://tile.openstreetmap.org/${coord.zoom}/${coord.x}/${coord.y}.png"
        val osmTile = fetchAndDecode(
            url = osmUrl,
            userAgent = "KurveCounter/1.0",
            needsDarkScrim = true,
            diskFile = osmDisk
        )
        if (osmTile != null) {
            putInMemory(osmKey, osmTile)
            return@withContext osmTile
        }

        null
    }

    private fun readDiskTile(file: File, needsDarkScrim: Boolean): LoadedMapTile? {
        if (!file.exists() || !file.isFile || file.length() <= 64L) return null
        return runCatching {
            val bytes = file.readBytes()
            decodeTileBytes(bytes, needsDarkScrim)
        }.getOrNull()
    }

    private fun fetchAndDecode(
        url: String,
        userAgent: String?,
        needsDarkScrim: Boolean,
        diskFile: File? = null
    ): LoadedMapTile? {
        return runCatching {
            val builder = Request.Builder().url(url)
            if (userAgent != null) {
                builder.header("User-Agent", userAgent)
            }
            httpClient.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val bytes = resp.body?.bytes() ?: return null
                if (bytes.size <= 64) return null
                val tile = decodeTileBytes(bytes, needsDarkScrim) ?: return null
                if (diskFile != null) {
                    runCatching {
                        diskFile.parentFile?.mkdirs()
                        diskFile.writeBytes(bytes)
                    }
                }
                tile
            }
        }.getOrNull()
    }

    private fun decodeTileBytes(bytes: ByteArray, needsDarkScrim: Boolean): LoadedMapTile? {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        // Reject 1x1 placeholder PNGs returned by MapsforgeTileServer outside .map coverage
        if (bmp.width <= 1 || bmp.height <= 1) {
            bmp.recycle()
            return null
        }
        return LoadedMapTile(bitmap = bmp.asImageBitmap(), needsDarkScrim = needsDarkScrim)
    }
}

private suspend fun resolveNearestPlaceLabel(
    context: Context,
    lat: Double,
    lon: Double,
    offlinePoiProvider: OfflineMapPoiProvider?
): String {
    if (!lat.isFinite() || !lon.isFinite()) {
        return RideTrajectoryMercator.formatStartFinishPlace(null, null, lat, lon)
    }

    // 1. Offline Mapsforge / Vector POI lookup within 2 km
    if (offlinePoiProvider != null) {
        val nearestOffline = withContext(Dispatchers.IO) {
            runCatching {
                offlinePoiProvider.searchNearby(
                    category = null,
                    query = null,
                    centerLat = lat,
                    centerLon = lon,
                    radiusMeters = 2_000,
                    limit = 12
                ).mapNotNull { poi ->
                    val name = poi.formattedBilingualName().ifBlank { poi.name }.trim()
                    if (name.isEmpty()) return@mapNotNull null
                    val dist = GeoUtils.distanceMeters(lat, lon, poi.latitude, poi.longitude)
                    if (dist <= 2_000.0) name to dist else null
                }.minByOrNull { it.second }
            }.getOrNull()
        }
        if (nearestOffline != null) {
            return RideTrajectoryMercator.formatStartFinishPlace(
                poiName = nearestOffline.first,
                distanceM = nearestOffline.second,
                fallbackLat = lat,
                fallbackLon = lon
            )
        }
    }

    // 2. Android Geocoder fallback
    if (Geocoder.isPresent()) {
        val geocoded = withTimeoutOrNull(2500L) {
            reverseGeocodePlace(context, lat, lon)
        }
        if (!geocoded.isNullOrBlank()) {
            return RideTrajectoryMercator.formatStartFinishPlace(
                poiName = geocoded,
                distanceM = null,
                fallbackLat = lat,
                fallbackLon = lon
            )
        }
    }

    // 3. Coordinate fallback
    return RideTrajectoryMercator.formatStartFinishPlace(null, null, lat, lon)
}

private suspend fun reverseGeocodePlace(
    context: Context,
    lat: Double,
    lon: Double
): String? = withContext(Dispatchers.IO) {
    runCatching {
        val geocoder = Geocoder(context, Locale.getDefault())
        val address: Address? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { cont ->
                geocoder.getFromLocation(lat, lon, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) {
                        if (cont.isActive) cont.resume(addresses.firstOrNull())
                    }

                    override fun onError(errorMessage: String?) {
                        if (cont.isActive) cont.resume(null)
                    }
                })
            }
        } else {
            @Suppress("DEPRECATION")
            geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
        }
        address?.let(::extractConciseAddressName)
    }.getOrNull()
}

private fun extractConciseAddressName(address: Address): String? {
    val locality = address.locality?.trim()?.takeIf { it.isNotEmpty() }
        ?: address.subLocality?.trim()?.takeIf { it.isNotEmpty() }
        ?: address.subAdminArea?.trim()?.takeIf { it.isNotEmpty() }
        ?: address.adminArea?.trim()?.takeIf { it.isNotEmpty() }
    val road = address.thoroughfare?.trim()?.takeIf { it.isNotEmpty() }
    val feature = address.featureName?.trim()?.takeIf { feat ->
        feat.isNotEmpty() && !feat.all { it.isDigit() || it == '-' || it == '/' }
    }
    return when {
        feature != null && locality != null && !feature.equals(locality, ignoreCase = true) ->
            "$feature, $locality"
        road != null && locality != null && !road.equals(locality, ignoreCase = true) ->
            "$road, $locality"
        locality != null -> locality
        feature != null -> feature
        road != null -> road
        else -> null
    }
}

private data class ResolvedCorner(
    val corner: CornerEventEntity,
    val latitude: Double,
    val longitude: Double
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RideTrajectoryHeatmapCanvas(
    trackPoints: List<TelemetryTrackPointEntity>,
    cornerEvents: List<CornerEventEntity>,
    selectedTimestampMs: Long? = null,
    onPointSelected: ((Long?) -> Unit)? = null,
    startPlaceLabel: String? = null,
    finishPlaceLabel: String? = null,
    localTileUrlTemplate: String? = null,
    offlinePoiProvider: OfflineMapPoiProvider? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val validTrackPoints = remember(trackPoints) {
        trackPoints.filter { p ->
            p.latitude.isFinite() && p.longitude.isFinite() &&
                !(abs(p.latitude) < 1e-6 && abs(p.longitude) < 1e-6)
        }
    }

    if (validTrackPoints.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(350.dp)
                .background(TftSurfaceDark, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = tr("No GPS trajectory data available.", "Nie sú k dispozícii žiadne GPS údaje.", "ไม่มีข้อมูลเส้นทาง GPS"),
                color = Color.LightGray,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        return
    }

    var selectedMode by remember { mutableStateOf(HeatmapMode.LEAN_ANGLE) }
    var showMapUnderlay by remember { mutableStateOf(true) }
    var selectedCorner by remember { mutableStateOf<CornerEventEntity?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val startPt = validTrackPoints.first()
    val endPt = validTrackPoints.last()

    var autoStartLabel by remember(startPt.latitude, startPt.longitude) {
        mutableStateOf(
            RideTrajectoryMercator.formatStartFinishPlace(null, null, startPt.latitude, startPt.longitude)
        )
    }
    var autoFinishLabel by remember(endPt.latitude, endPt.longitude) {
        mutableStateOf(
            RideTrajectoryMercator.formatStartFinishPlace(null, null, endPt.latitude, endPt.longitude)
        )
    }

    LaunchedEffect(
        startPt.latitude,
        startPt.longitude,
        endPt.latitude,
        endPt.longitude,
        startPlaceLabel,
        finishPlaceLabel,
        offlinePoiProvider
    ) {
        if (startPlaceLabel == null) {
            autoStartLabel = resolveNearestPlaceLabel(
                context = context,
                lat = startPt.latitude,
                lon = startPt.longitude,
                offlinePoiProvider = offlinePoiProvider
            )
        }
        if (finishPlaceLabel == null) {
            autoFinishLabel = resolveNearestPlaceLabel(
                context = context,
                lat = endPt.latitude,
                lon = endPt.longitude,
                offlinePoiProvider = offlinePoiProvider
            )
        }
    }

    val effectiveStartLabel = startPlaceLabel?.takeIf { it.isNotBlank() } ?: autoStartLabel
    val effectiveFinishLabel = finishPlaceLabel?.takeIf { it.isNotBlank() } ?: autoFinishLabel

    val resolvedCorners = remember(cornerEvents, validTrackPoints) {
        cornerEvents.mapNotNull { corner ->
            val hasValidCoords = corner.latitude.isFinite() && corner.longitude.isFinite() &&
                !(abs(corner.latitude) < 1e-6 && abs(corner.longitude) < 1e-6)
            if (hasValidCoords) {
                ResolvedCorner(corner, corner.latitude, corner.longitude)
            } else {
                val nearest = validTrackPoints.minByOrNull { abs(it.timestampMs - corner.timestampMs) }
                if (nearest != null) {
                    ResolvedCorner(corner, nearest.latitude, nearest.longitude)
                } else {
                    null
                }
            }
        }
    }

    val minLat = remember(validTrackPoints) { validTrackPoints.minOf { it.latitude } }
    val maxLat = remember(validTrackPoints) { validTrackPoints.maxOf { it.latitude } }
    val minLon = remember(validTrackPoints) { validTrackPoints.minOf { it.longitude } }
    val maxLon = remember(validTrackPoints) { validTrackPoints.maxOf { it.longitude } }

    val maxSpeed = remember(validTrackPoints) {
        validTrackPoints.maxOfOrNull { it.speedKmh }?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
    }

    val peakLeanPoint = remember(validTrackPoints) {
        validTrackPoints.maxByOrNull { abs(it.leanAngleDeg) }
    }

    // Exact Web Mercator world coordinates at tileZoom
    val tileZoom = remember(minLat, maxLat, minLon, maxLon, canvasSize) {
        RideTrajectoryMercator.computeTileZoom(
            minLat = minLat,
            maxLat = maxLat,
            minLon = minLon,
            maxLon = maxLon,
            widthPx = canvasSize.width.coerceAtLeast(320),
            heightPx = canvasSize.height.coerceAtLeast(320)
        )
    }

    val rawMinWorldX = remember(minLon, tileZoom) { RideTrajectoryMercator.lonToWorldX(minLon, tileZoom) }
    val rawMaxWorldX = remember(maxLon, tileZoom) { RideTrajectoryMercator.lonToWorldX(maxLon, tileZoom) }
    val rawMinWorldY = remember(maxLat, tileZoom) { RideTrajectoryMercator.latToWorldY(maxLat, tileZoom) }
    val rawMaxWorldY = remember(minLat, tileZoom) { RideTrajectoryMercator.latToWorldY(minLat, tileZoom) }

    val isDegenerateBbox = (rawMaxWorldX - rawMinWorldX) < 1.0 && (rawMaxWorldY - rawMinWorldY) < 1.0
    val worldSpanX = if (isDegenerateBbox) 256.0 else (rawMaxWorldX - rawMinWorldX).coerceAtLeast(1e-3)
    val worldSpanY = if (isDegenerateBbox) 256.0 else (rawMaxWorldY - rawMinWorldY).coerceAtLeast(1e-3)
    val originWorldX = if (isDegenerateBbox) (rawMinWorldX + rawMaxWorldX) / 2.0 - 128.0 else rawMinWorldX
    val originWorldY = if (isDegenerateBbox) (rawMinWorldY + rawMaxWorldY) / 2.0 - 128.0 else rawMinWorldY

    val paddingPx = 48f
    val usableWidth = (canvasSize.width - paddingPx * 2).coerceAtLeast(1f)
    val usableHeight = (canvasSize.height - paddingPx * 2).coerceAtLeast(1f)

    val scaleX = usableWidth / worldSpanX.toFloat()
    val scaleY = usableHeight / worldSpanY.toFloat()
    val baseScale = min(scaleX, scaleY).takeIf { it.isFinite() && it > 0f } ?: 1f

    val baseXOffset = (usableWidth - worldSpanX.toFloat() * baseScale) / 2f + paddingPx
    val baseYOffset = (usableHeight - worldSpanY.toFloat() * baseScale) / 2f + paddingPx

    val centerX = canvasSize.width / 2f
    val centerY = canvasSize.height / 2f

    fun worldToScreenOffset(worldX: Double, worldY: Double): Offset {
        val normX = (worldX - originWorldX).toFloat() * baseScale + baseXOffset
        val normY = (worldY - originWorldY).toFloat() * baseScale + baseYOffset
        val x = (normX - centerX) * zoom + centerX + pan.x
        val y = (normY - centerY) * zoom + centerY + pan.y
        return Offset(x, y)
    }

    fun toScreenOffset(lat: Double, lon: Double): Offset {
        return worldToScreenOffset(
            worldX = RideTrajectoryMercator.lonToWorldX(lon, tileZoom),
            worldY = RideTrajectoryMercator.latToWorldY(lat, tileZoom)
        )
    }

    // Precompute covering Web Mercator tiles across the full visible canvas (at most 24 tiles)
    val coveringTiles = remember(
        tileZoom, canvasSize, originWorldX, originWorldY, baseScale, baseXOffset, baseYOffset,
        minLat, maxLat, minLon, maxLon
    ) {
        if (canvasSize.width <= 0 || canvasSize.height <= 0) {
            emptyList()
        } else {
            val maxIdx = (1 shl tileZoom) - 1
            val visMinWX = originWorldX + (0f - baseXOffset) / baseScale
            val visMaxWX = originWorldX + (canvasSize.width - baseXOffset) / baseScale
            val visMinWY = originWorldY + (0f - baseYOffset) / baseScale
            val visMaxWY = originWorldY + (canvasSize.height - baseYOffset) / baseScale

            val minTileX = floor(visMinWX / RideTrajectoryMercator.TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)
            val maxTileX = floor(visMaxWX / RideTrajectoryMercator.TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)
            val minTileY = floor(visMinWY / RideTrajectoryMercator.TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)
            val maxTileY = floor(visMaxWY / RideTrajectoryMercator.TILE_SIZE_PX).toInt().coerceIn(0, maxIdx)

            val centerWX = (rawMinWorldX + rawMaxWorldX) / 2.0 / RideTrajectoryMercator.TILE_SIZE_PX
            val centerWY = (rawMinWorldY + rawMaxWorldY) / 2.0 / RideTrajectoryMercator.TILE_SIZE_PX

            val list = ArrayList<MercatorTileCoord>((maxTileX - minTileX + 1) * (maxTileY - minTileY + 1))
            for (ty in minTileY..maxTileY) {
                for (tx in minTileX..maxTileX) {
                    list.add(MercatorTileCoord(tileZoom, tx, ty))
                }
            }
            if (list.size <= RideTrajectoryMercator.MAX_COVERING_TILES) {
                list
            } else {
                list.sortedBy { t ->
                    val dx = (t.x + 0.5) - centerWX
                    val dy = (t.y + 0.5) - centerWY
                    dx * dx + dy * dy
                }.take(RideTrajectoryMercator.MAX_COVERING_TILES)
            }
        }
    }

    val loadedTiles = remember { mutableStateMapOf<MercatorTileCoord, LoadedMapTile>() }

    LaunchedEffect(coveringTiles, showMapUnderlay, localTileUrlTemplate) {
        if (!showMapUnderlay || coveringTiles.isEmpty()) return@LaunchedEffect
        val sem = Semaphore(4)
        coroutineScope {
            coveringTiles.map { coord ->
                async {
                    if (loadedTiles.containsKey(coord)) return@async
                    val tile = sem.withPermit {
                        HeatmapTileCache.loadTile(context, coord, localTileUrlTemplate)
                    }
                    if (tile != null) {
                        loadedTiles[coord] = tile
                    }
                }
            }.awaitAll()
        }
    }

    val cornerPinOffsets = remember(
        resolvedCorners, canvasSize, zoom, pan, tileZoom,
        originWorldX, originWorldY, baseScale, baseXOffset, baseYOffset, centerX, centerY
    ) {
        if (canvasSize.width <= 0 || canvasSize.height <= 0) {
            emptyList()
        } else {
            resolvedCorners.map { rc ->
                rc to toScreenOffset(rc.latitude, rc.longitude)
            }
        }
    }

    val textPaint = remember {
        android.graphics.Paint().apply {
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        // Mode & Map Controls Bar (wraps cleanly, zero clipping on 360dp portrait or DVR landscape)
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            HeatmapTogglePill(
                label = tr("Lean", "Náklon", "องศาเอียง"),
                selected = selectedMode == HeatmapMode.LEAN_ANGLE,
                accentColor = WarningGold,
                onClick = { selectedMode = HeatmapMode.LEAN_ANGLE }
            )
            HeatmapTogglePill(
                label = tr("G-Force", "Preťaženie", "แรง G"),
                selected = selectedMode == HeatmapMode.BRAKING_ACCEL,
                accentColor = ApexEmeraldGreen,
                onClick = { selectedMode = HeatmapMode.BRAKING_ACCEL }
            )
            HeatmapTogglePill(
                label = tr("Speed", "Rýchlosť", "ความเร็ว"),
                selected = selectedMode == HeatmapMode.SPEED,
                accentColor = TelemetryIceCyan,
                onClick = { selectedMode = HeatmapMode.SPEED }
            )
            HeatmapTogglePill(
                label = tr("Map", "Mapa", "แผนที่"),
                selected = showMapUnderlay,
                accentColor = RacingAmberPrimary,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Map,
                        contentDescription = null,
                        tint = if (showMapUnderlay) RacingAmberPrimary else Color.LightGray,
                        modifier = Modifier.size(13.dp)
                    )
                },
                onClick = { showMapUnderlay = !showMapUnderlay }
            )
        }

        // Start & Finish Closest POI Banner
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            color = TftSurfaceDark,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, TitaniumBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                StartFinishPlaceRow(
                    dotColor = ApexEmeraldGreen,
                    prefix = tr("START:", "ŠTART:", "เริ่มต้น:"),
                    placeName = effectiveStartLabel
                )
                StartFinishPlaceRow(
                    dotColor = RedlineCrimson,
                    prefix = tr("FINISH:", "CIEĽ:", "สิ้นสุด:"),
                    placeName = effectiveFinishLabel
                )
            }
        }

        // Map Canvas Box
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(360.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(CarbonObsidianBg, RoundedCornerShape(12.dp))
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(tileZoom, originWorldX, originWorldY, baseScale, baseXOffset, baseYOffset, canvasSize) {
                        detectTapGestures { tapOffset ->
                            // Corner pin hit test
                            val cornerThreshold = 50f
                            val closestCorner = cornerPinOffsets.minByOrNull { (_, off) -> (off - tapOffset).getDistance() }
                            if (closestCorner != null && (closestCorner.second - tapOffset).getDistance() < cornerThreshold) {
                                selectedCorner = closestCorner.first.corner
                                onPointSelected?.invoke(closestCorner.first.corner.timestampMs)
                                return@detectTapGestures
                            }

                            selectedCorner = null

                            // Route trackpoint hit test
                            val routeThreshold = 65f
                            var bestPoint: TelemetryTrackPointEntity? = null
                            var bestDist = Float.MAX_VALUE
                            for (pt in validTrackPoints) {
                                val ptOffset = toScreenOffset(pt.latitude, pt.longitude)
                                val dist = (ptOffset - tapOffset).getDistance()
                                if (dist < bestDist) {
                                    bestDist = dist
                                    bestPoint = pt
                                }
                            }

                            if (bestPoint != null && bestDist < routeThreshold) {
                                onPointSelected?.invoke(bestPoint.timestampMs)
                            } else {
                                onPointSelected?.invoke(null)
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, panDelta, zoomDelta, _ ->
                            val newZoom = (zoom * zoomDelta).coerceIn(1f, 10f)
                            zoom = newZoom
                            if (newZoom <= 1.001f) {
                                pan = Offset.Zero
                            } else {
                                pan += panDelta
                            }
                        }
                    }
            ) {
                // 0a. Subtle cartographic grid underlay (always visible while tiles load or when offline without .map)
                val gridSpacing = 48f
                val gridColor = Color.White.copy(alpha = 0.05f)
                var gx = (pan.x % gridSpacing)
                while (gx < size.width) {
                    if (gx >= 0f) {
                        drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1f)
                    }
                    gx += gridSpacing
                }
                var gy = (pan.y % gridSpacing)
                while (gy < size.height) {
                    if (gy >= 0f) {
                        drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
                    }
                    gy += gridSpacing
                }

                // 0b. Web Mercator map tiles drawn with the EXACT same transform as the trajectory
                if (showMapUnderlay) {
                    var drewScrimNeededTile = false
                    for (coord in coveringTiles) {
                        val tile = loadedTiles[coord] ?: continue
                        val topLeft = worldToScreenOffset(
                            worldX = coord.x * RideTrajectoryMercator.TILE_SIZE_PX,
                            worldY = coord.y * RideTrajectoryMercator.TILE_SIZE_PX
                        )
                        val bottomRight = worldToScreenOffset(
                            worldX = (coord.x + 1) * RideTrajectoryMercator.TILE_SIZE_PX,
                            worldY = (coord.y + 1) * RideTrajectoryMercator.TILE_SIZE_PX
                        )
                        val leftPx = topLeft.x.roundToInt()
                        val topPx = topLeft.y.roundToInt()
                        val widthPx = (bottomRight.x.roundToInt() - leftPx).coerceAtLeast(1)
                        val heightPx = (bottomRight.y.roundToInt() - topPx).coerceAtLeast(1)
                        drawImage(
                            image = tile.bitmap,
                            dstOffset = IntOffset(leftPx, topPx),
                            dstSize = IntSize(widthPx, heightPx)
                        )
                        if (tile.needsDarkScrim) {
                            drewScrimNeededTile = true
                        }
                    }
                    if (drewScrimNeededTile) {
                        drawRect(color = Color.Black.copy(alpha = 0.28f))
                    }
                }

                // Subtle dark vignette border for contrast
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f)),
                        center = Offset(size.width / 2f, size.height / 2f),
                        radius = max(size.width, size.height) * 0.72f
                    )
                )

                if (validTrackPoints.size == 1) {
                    val singleCenter = toScreenOffset(validTrackPoints[0].latitude, validTrackPoints[0].longitude)
                    drawCircle(color = Color.Black, radius = 19f, center = singleCenter)
                    drawCircle(color = ApexEmeraldGreen, radius = 16f, center = singleCenter)
                    drawCircle(color = Color.White, radius = 8f, center = singleCenter)
                    return@Canvas
                }

                // 1. Draw dark casing halo under track segments for high contrast over any map tile
                for (i in 0 until validTrackPoints.size - 1) {
                    val p1 = validTrackPoints[i]
                    val p2 = validTrackPoints[i + 1]
                    drawLine(
                        color = Color.Black.copy(alpha = 0.65f),
                        start = toScreenOffset(p1.latitude, p1.longitude),
                        end = toScreenOffset(p2.latitude, p2.longitude),
                        strokeWidth = 12f,
                        cap = StrokeCap.Round
                    )
                }

                // 2. Draw glowing colored heatmap segments
                for (i in 0 until validTrackPoints.size - 1) {
                    val p1 = validTrackPoints[i]
                    val p2 = validTrackPoints[i + 1]

                    val color = when (selectedMode) {
                        HeatmapMode.LEAN_ANGLE -> {
                            val lean = abs(p1.leanAngleDeg)
                            when {
                                lean < 12.0 -> Color(0xFF00E676) // Neon Green
                                lean < 25.0 -> Color(0xFFCDDC39) // Lime
                                lean < 38.0 -> Color(0xFFFFD600) // Electric Yellow
                                lean < 48.0 -> Color(0xFFFF9100) // Orange
                                else -> Color(0xFFFF1744)        // Redline Crimson
                            }
                        }
                        HeatmapMode.BRAKING_ACCEL -> {
                            val longG = p1.longitudinalG
                            when {
                                longG < -0.35 -> Color(0xFFFF1744) // Hard braking
                                longG < -0.12 -> Color(0xFFFF7043) // Moderate braking
                                longG > 0.30 -> Color(0xFF00E676)  // Hard acceleration
                                longG > 0.12 -> Color(0xFF76FF03)  // Moderate accel
                                else -> Color(0xFF00BCD4)          // Coasting / neutral
                            }
                        }
                        HeatmapMode.SPEED -> {
                            val ratio = (p1.speedKmh / maxSpeed).coerceIn(0.0, 1.0).toFloat().takeIf { it.isFinite() } ?: 0f
                            when {
                                ratio < 0.5f -> {
                                    val r = ratio / 0.5f
                                    Color(
                                        red = r,
                                        green = 0.9f + 0.1f * r,
                                        blue = 1f - r
                                    )
                                }
                                else -> {
                                    val r = (ratio - 0.5f) / 0.5f
                                    Color(
                                        red = 1f,
                                        green = 1f - 0.8f * r,
                                        blue = 0.1f * (1f - r)
                                    )
                                }
                            }
                        }
                    }

                    drawLine(
                        color = color,
                        start = toScreenOffset(p1.latitude, p1.longitude),
                        end = toScreenOffset(p2.latitude, p2.longitude),
                        strokeWidth = 6.5f,
                        cap = StrokeCap.Round
                    )
                }

                // 3. Draw Peak Lean Marker + Auto-Sized Signed Lean Pill (e.g., 36°L)
                peakLeanPoint?.let { peakPoint ->
                    val peakOffset = toScreenOffset(peakPoint.latitude, peakPoint.longitude)
                    drawCircle(color = WarningGold.copy(alpha = 0.35f), radius = 18f, center = peakOffset)
                    drawCircle(color = Color.Black, radius = 12f, center = peakOffset)
                    drawCircle(color = WarningGold, radius = 9f, center = peakOffset)

                    val peakLabel = LeanAngleFilterPolicy.formatSignedLean(peakPoint.leanAngleDeg)
                    textPaint.textSize = 24f
                    val textW = textPaint.measureText(peakLabel)
                    val pillW = textW + 18f
                    val pillH = 30f
                    val pillLeft = (peakOffset.x - pillW / 2f).coerceIn(6f, (size.width - pillW - 6f).coerceAtLeast(6f))
                    val pillTop = (peakOffset.y - 22f - pillH).coerceIn(6f, (size.height - pillH - 6f).coerceAtLeast(6f))

                    drawRoundRect(
                        color = Color.Black.copy(alpha = 0.86f),
                        topLeft = Offset(pillLeft, pillTop),
                        size = Size(pillW, pillH),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f)
                    )
                    drawRoundRect(
                        color = WarningGold,
                        topLeft = Offset(pillLeft, pillTop),
                        size = Size(pillW, pillH),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f),
                        style = Stroke(width = 2f)
                    )
                    textPaint.color = android.graphics.Color.WHITE
                    drawContext.canvas.nativeCanvas.drawText(
                        peakLabel,
                        pillLeft + pillW / 2f,
                        pillTop + pillH / 2f - (textPaint.descent() + textPaint.ascent()) / 2f,
                        textPaint
                    )
                }

                // 4. Draw Start marker (S)
                val startOffset = toScreenOffset(startPt.latitude, startPt.longitude)
                drawCircle(color = Color.Black, radius = 16f, center = startOffset)
                drawCircle(color = ApexEmeraldGreen, radius = 13f, center = startOffset)
                textPaint.color = android.graphics.Color.BLACK
                textPaint.textSize = 26f
                drawContext.canvas.nativeCanvas.drawText(
                    "S",
                    startOffset.x,
                    startOffset.y - (textPaint.descent() + textPaint.ascent()) / 2f,
                    textPaint
                )

                // 5. Draw Finish marker (F)
                val finishOffset = toScreenOffset(endPt.latitude, endPt.longitude)
                drawCircle(color = Color.Black, radius = 16f, center = finishOffset)
                drawCircle(color = RedlineCrimson, radius = 13f, center = finishOffset)
                textPaint.color = android.graphics.Color.WHITE
                textPaint.textSize = 26f
                drawContext.canvas.nativeCanvas.drawText(
                    "F",
                    finishOffset.x,
                    finishOffset.y - (textPaint.descent() + textPaint.ascent()) / 2f,
                    textPaint
                )

                // 6. Draw Numbered Corner Pins (read from precomputed list)
                cornerPinOffsets.forEach { (rc, offset) ->
                    val isSelected = selectedCorner?.cornerId == rc.corner.cornerId
                    val outerRadius = if (isSelected) 18f else 13f
                    val innerRadius = if (isSelected) 15f else 11f

                    drawCircle(color = Color.Black, radius = outerRadius + 2f, center = offset)
                    drawCircle(
                        color = if (isSelected) Color.White else RacingAmberPrimary,
                        radius = outerRadius,
                        center = offset
                    )
                    drawCircle(
                        color = if (isSelected) RacingAmberPrimary else Color(0xFF1E1E1E),
                        radius = innerRadius,
                        center = offset
                    )

                    textPaint.color = android.graphics.Color.WHITE
                    textPaint.textSize = if (isSelected) 26f else 22f
                    val numStr = "${rc.corner.sequenceNumber}"
                    drawContext.canvas.nativeCanvas.drawText(
                        numStr,
                        offset.x,
                        offset.y - (textPaint.descent() + textPaint.ascent()) / 2f,
                        textPaint
                    )
                }

                // 7. Draw Synced Highlight Reticle
                selectedTimestampMs?.let { syncTime ->
                    val closest = validTrackPoints.minByOrNull { abs(it.timestampMs - syncTime) }
                    if (closest != null) {
                        val reticleOffset = toScreenOffset(closest.latitude, closest.longitude)
                        drawCircle(
                            color = TelemetryIceCyan.copy(alpha = 0.45f),
                            radius = 22f,
                            center = reticleOffset,
                            style = Stroke(width = 4f)
                        )
                        drawCircle(
                            color = Color.White,
                            radius = 14f,
                            center = reticleOffset,
                            style = Stroke(width = 2.5f)
                        )
                        drawCircle(
                            color = TelemetryIceCyan,
                            radius = 6f,
                            center = reticleOffset
                        )

                        // Crosshairs
                        drawLine(
                            color = Color.White,
                            start = Offset(reticleOffset.x - 26f, reticleOffset.y),
                            end = Offset(reticleOffset.x - 16f, reticleOffset.y),
                            strokeWidth = 2f
                        )
                        drawLine(
                            color = Color.White,
                            start = Offset(reticleOffset.x + 16f, reticleOffset.y),
                            end = Offset(reticleOffset.x + 26f, reticleOffset.y),
                            strokeWidth = 2f
                        )
                        drawLine(
                            color = Color.White,
                            start = Offset(reticleOffset.x, reticleOffset.y - 26f),
                            end = Offset(reticleOffset.x, reticleOffset.y - 16f),
                            strokeWidth = 2f
                        )
                        drawLine(
                            color = Color.White,
                            start = Offset(reticleOffset.x, reticleOffset.y + 16f),
                            end = Offset(reticleOffset.x, reticleOffset.y + 26f),
                            strokeWidth = 2f
                        )
                    }
                }
            }

            // Always-visible bottom-right floating +, -, and Reset map zoom buttons
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MapControlButton(
                    onClick = {
                        zoom = (zoom * 1.4f).coerceIn(1f, 10f)
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = tr("Zoom in", "Priblížiť", "ซูมเข้า"),
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                MapControlButton(
                    onClick = {
                        val newZoom = (zoom / 1.4f).coerceIn(1f, 10f)
                        zoom = newZoom
                        if (newZoom <= 1.001f) {
                            pan = Offset.Zero
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = tr("Zoom out", "Oddialiť", "ซูมออก"),
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = TftSurfaceDark.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, TitaniumBorder),
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            zoom = 1f
                            pan = Offset.Zero
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            tint = RacingAmberPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = tr("Reset", "Pôvodné", "รีเซ็ต"),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            // Floating HUD for Selected Corner
            selectedCorner?.let { corner ->
                Card(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(8.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.Black.copy(alpha = 0.88f)),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val dirStr = if (corner.direction.equals("LEFT", ignoreCase = true)) tr("Left", "Vľavo", "ซ้าย") else tr("Right", "Vpravo", "ขวา")
                            Text(
                                text = "${tr("Turn", "Zákruta", "โค้ง")} ${corner.sequenceNumber} ($dirStr)",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            IconButton(
                                onClick = {
                                    selectedCorner = null
                                    onPointSelected?.invoke(null)
                                },
                                modifier = Modifier.size(20.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.LightGray)
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column {
                                Text(
                                    "${tr("Entry", "Nájazd", "ความเร็วเข้าโค้ง")}: ${String.format(Locale.US, "%.1f", corner.entrySpeedKmh)} km/h",
                                    color = Color.LightGray,
                                    fontSize = 11.sp
                                )
                                Text(
                                    "${tr("Apex Lean", "Náklon", "เอียงกลางโค้ง")}: ${String.format(Locale.US, "%.1f", corner.apexLeanDeg)}°",
                                    color = WarningGold,
                                    fontSize = 11.sp
                                )
                            }
                            Column {
                                Text(
                                    "${tr("Peak G", "Max G", "แรง G สูงสุด")}: ${String.format(Locale.US, "%.2f", corner.peakLateralG)}g",
                                    color = RedlineCrimson,
                                    fontSize = 11.sp
                                )
                                Text(
                                    "${tr("Score", "Skóre", "คะแนน")}: ${String.format(Locale.US, "%.0f", corner.cornerScore)}",
                                    color = ApexEmeraldGreen,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        // Color Legend Strip (wraps cleanly so no legend label ever clips)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            color = TftSurfaceDark,
            shape = RoundedCornerShape(6.dp)
        ) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                when (selectedMode) {
                    HeatmapMode.LEAN_ANGLE -> {
                        Text(tr("Lean:", "Náklon:", "องศาเอียง:"), fontSize = 11.sp, color = Color.Gray, maxLines = 1, softWrap = false)
                        LegendItem(color = Color(0xFF00E676), label = "<12°")
                        LegendItem(color = Color(0xFFCDDC39), label = "25°")
                        LegendItem(color = Color(0xFFFFD600), label = "38°")
                        LegendItem(color = Color(0xFFFF9100), label = "48°")
                        LegendItem(color = Color(0xFFFF1744), label = "50°+")
                    }
                    HeatmapMode.BRAKING_ACCEL -> {
                        Text(tr("G-Force:", "G-Sily:", "แรง G:"), fontSize = 11.sp, color = Color.Gray, maxLines = 1, softWrap = false)
                        LegendItem(color = Color(0xFFFF1744), label = tr("Braking", "Brzdenie", "เบรก"))
                        LegendItem(color = Color(0xFF00BCD4), label = tr("Coast", "Plynule", "ปล่อยไหล"))
                        LegendItem(color = Color(0xFF00E676), label = tr("Accel", "Akcelerácia", "เร่ง"))
                    }
                    HeatmapMode.SPEED -> {
                        Text(tr("Speed:", "Rýchlosť:", "ความเร็ว:"), fontSize = 11.sp, color = Color.Gray, maxLines = 1, softWrap = false)
                        LegendItem(color = Color(0xFF00E5FF), label = "0 km/h")
                        LegendItem(color = Color(0xFFFFD600), label = "${(maxSpeed * 0.5).toInt()} km/h")
                        LegendItem(color = Color(0xFFFF1744), label = "${maxSpeed.toInt()} km/h")
                    }
                }
            }
        }
    }
}

@Composable
private fun HeatmapTogglePill(
    label: String,
    selected: Boolean,
    accentColor: Color,
    leadingIcon: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) accentColor.copy(alpha = 0.22f) else TftSurfaceDark,
        border = BorderStroke(1.dp, if (selected) accentColor else TitaniumBorder),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (leadingIcon != null) {
                leadingIcon()
            }
            Text(
                text = label,
                color = if (selected) accentColor else Color.LightGray,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun StartFinishPlaceRow(
    dotColor: Color,
    prefix: String,
    placeName: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(dotColor, CircleShape)
        )
        Text(
            text = prefix,
            color = dotColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
        )
        Text(
            text = placeName,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MapControlButton(
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = TftSurfaceDark.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, TitaniumBorder),
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color, CircleShape)
        )
        Text(
            text = label,
            fontSize = 10.sp,
            color = Color.LightGray,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
fun RideTrajectoryHeatmapCanvas(
    trackPoints: List<TelemetryTrackPointEntity>,
    cornerEvents: List<CornerEventEntity>,
    synchronizedTimestampMs: Long?,
    modifier: Modifier = Modifier
) = RideTrajectoryHeatmapCanvas(
    trackPoints = trackPoints,
    cornerEvents = cornerEvents,
    selectedTimestampMs = synchronizedTimestampMs,
    onPointSelected = null,
    modifier = modifier
)
