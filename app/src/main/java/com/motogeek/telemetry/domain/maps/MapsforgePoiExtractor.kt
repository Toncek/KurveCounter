package com.motogeek.telemetry.domain.maps

import com.motogeek.telemetry.domain.poi.OfflineMapPoiProvider
import com.motogeek.telemetry.domain.poi.OsmFreeSearchClient
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiLayerSource
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.RoutePoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.Tag
import org.mapsforge.core.model.Tile
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.datastore.PointOfInterest
import org.mapsforge.map.reader.MapFile
import java.io.File
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class MapsforgeMapAnalysisResult(
    val fileName: String,
    val fileSizeBytes: Long,
    val centerLat: Double,
    val centerLon: Double,
    val radiusMeters: Int,
    val embeddedLanguages: List<String>,
    val countsByCategory: Map<OsmPoiCategory, Int>,
    val poisByCategory: Map<OsmPoiCategory, List<PoiResultItem>>,
    val totalPois: Int
)

/**
 * 100% Offline POI Extractor reading OSM [PointOfInterest] records directly from
 * downloaded/imported Mapsforge `.map` files (including OpenAndroMaps & multilingual `.map` files).
 * Extracts BOTH local & English names (supporting standard OSM tags and Mapsforge v5 `\r`/`\b` encoding).
 */
class MapsforgePoiExtractor(
    private val offlineMapManager: OfflineMapManager
) : OfflineMapPoiProvider {

    /**
     * Scans a Mapsforge `.map` file across bounded zoom-12/zoom-13 tile blocks (capped at
     * [MAX_ANALYSIS_BLOCKS] reads so large country `.map` files complete quickly without OOM),
     * classifies POIs into [categories], builds bilingual [PoiResultItem]s, and returns
     * counts + deduplicated POIs per category.
     */
    suspend fun analyzeAndExtractPois(
        file: File,
        categories: Set<OsmPoiCategory>,
        onProgress: (suspend (tilesScanned: Int, totalTiles: Int, foundSoFar: Int) -> Unit)? = null
    ): Result<MapsforgeMapAnalysisResult> = withContext(Dispatchers.IO) {
        if (!file.exists() || !file.isFile || file.length() <= 32L) {
            return@withContext Result.failure(IllegalArgumentException("Invalid or missing .map file: ${file.name}"))
        }

        var mapFile: MapFile? = null
        try {
            mapFile = MapFile(file)
            val bbox = mapFile.boundingBox()
                ?: return@withContext Result.failure(IllegalStateException("Map file has no bounding box"))
            val info = mapFile.mapFileInfo
            val embeddedLanguages = info?.languagesPreference
                ?.split(',', ';', ' ')
                ?.map { it.trim().lowercase(Locale.US) }
                ?.filter { it.isNotBlank() }
                ?.distinct()
                .orEmpty()

            val minLat = bbox.minLatitude.coerceIn(-85.0, 85.0)
            val maxLat = bbox.maxLatitude.coerceIn(-85.0, 85.0)
            val minLon = bbox.minLongitude.coerceIn(-180.0, 180.0)
            val maxLon = bbox.maxLongitude.coerceIn(-180.0, 180.0)

            val centerLat = bbox.centerPoint?.latitude?.takeIf { it.isFinite() }
                ?: ((minLat + maxLat) / 2.0)
            val centerLon = bbox.centerPoint?.longitude?.takeIf { it.isFinite() }
                ?: ((minLon + maxLon) / 2.0)
            val radiusMeters = GeoUtils.distanceMeters(centerLat, centerLon, maxLat, maxLon)
                .takeIf { it.isFinite() && it > 0.0 }
                ?.roundToInt()
                ?.coerceAtLeast(1_000)
                ?: 10_000

            if (categories.isEmpty()) {
                onProgress?.invoke(0, 0, 0)
                return@withContext Result.success(
                    MapsforgeMapAnalysisResult(
                        fileName = file.name,
                        fileSizeBytes = file.length(),
                        centerLat = centerLat,
                        centerLon = centerLon,
                        radiusMeters = radiusMeters,
                        embeddedLanguages = embeddedLanguages,
                        countsByCategory = emptyMap(),
                        poisByCategory = emptyMap(),
                        totalPois = 0
                    )
                )
            }

            val tileBlocks = buildAnalysisTileBlocks(minLat, maxLat, minLon, maxLon)
            val rawByCategory = categories.associateWith { mutableListOf<PoiResultItem>() }
            val seenIdsByCategory = categories.associateWith { HashSet<String>() }
            val sourceLabel = "Offline map (${file.nameWithoutExtension})"

            collectPoisFromTileBlocks(
                mapFile = mapFile,
                tileBlocks = tileBlocks,
                categories = categories,
                centerLat = centerLat,
                centerLon = centerLon,
                maxDistMeters = null,
                sourceLabel = sourceLabel,
                rawByCategory = rawByCategory,
                seenIdsByCategory = seenIdsByCategory,
                onBlockDone = onProgress
            )

            val dedupedByCategory = rawByCategory.mapValues { (_, items) ->
                dedupeCategoryPois(items)
            }
            val countsByCategory = categories.associateWith { cat ->
                dedupedByCategory[cat]?.size ?: 0
            }
            val nonEmptyPoisByCategory = dedupedByCategory.filterValues { it.isNotEmpty() }
            val totalPois = countsByCategory.values.sum()

            Result.success(
                MapsforgeMapAnalysisResult(
                    fileName = file.name,
                    fileSizeBytes = file.length(),
                    centerLat = centerLat,
                    centerLon = centerLon,
                    radiusMeters = radiusMeters,
                    embeddedLanguages = embeddedLanguages,
                    countsByCategory = countsByCategory,
                    poisByCategory = nonEmptyPoisByCategory,
                    totalPois = totalPois
                )
            )
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Result.failure(e)
        } finally {
            try {
                mapFile?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun buildAnalysisTileBlocks(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double
    ): List<Pair<Tile, Tile>> {
        val chunkSize = ANALYSIS_CHUNK_TILES
        val z13: Byte = 13
        val maxIdx13 = (1 shl z13.toInt()) - 1
        val minX13 = min(
            MercatorProjection.longitudeToTileX(minLon, z13),
            MercatorProjection.longitudeToTileX(maxLon, z13)
        ).coerceIn(0, maxIdx13)
        val maxX13 = max(
            MercatorProjection.longitudeToTileX(minLon, z13),
            MercatorProjection.longitudeToTileX(maxLon, z13)
        ).coerceIn(0, maxIdx13)
        val minY13 = min(
            MercatorProjection.latitudeToTileY(maxLat, z13),
            MercatorProjection.latitudeToTileY(minLat, z13)
        ).coerceIn(0, maxIdx13)
        val maxY13 = max(
            MercatorProjection.latitudeToTileY(maxLat, z13),
            MercatorProjection.latitudeToTileY(minLat, z13)
        ).coerceIn(0, maxIdx13)

        val chunksX13 = (maxX13 - minX13 + chunkSize) / chunkSize
        val chunksY13 = (maxY13 - minY13 + chunkSize) / chunkSize

        val zoom: Byte
        val minX: Int
        val maxX: Int
        val minY: Int
        val maxY: Int
        val cols: Int
        val rows: Int

        if (chunksX13 * chunksY13 <= MAX_ANALYSIS_BLOCKS) {
            zoom = z13
            minX = minX13
            maxX = maxX13
            minY = minY13
            maxY = maxY13
            cols = chunksX13
            rows = chunksY13
        } else {
            zoom = 12
            val maxIdx12 = (1 shl zoom.toInt()) - 1
            val x1 = MercatorProjection.longitudeToTileX(minLon, zoom).coerceIn(0, maxIdx12)
            val x2 = MercatorProjection.longitudeToTileX(maxLon, zoom).coerceIn(0, maxIdx12)
            val y1 = MercatorProjection.latitudeToTileY(maxLat, zoom).coerceIn(0, maxIdx12)
            val y2 = MercatorProjection.latitudeToTileY(minLat, zoom).coerceIn(0, maxIdx12)
            minX = min(x1, x2)
            maxX = max(x1, x2)
            minY = min(y1, y2)
            maxY = max(y1, y2)
            cols = (maxX - minX + chunkSize) / chunkSize
            rows = (maxY - minY + chunkSize) / chunkSize
        }

        val totalChunks = cols * rows
        val selectedCoords = if (totalChunks <= MAX_ANALYSIS_BLOCKS) {
            buildList(totalChunks) {
                for (r in 0 until rows) {
                    for (c in 0 until cols) add(c to r)
                }
            }
        } else {
            val scale = sqrt(MAX_ANALYSIS_BLOCKS.toDouble() / totalChunks.toDouble())
            var sCols = max(1, (cols * scale).toInt()).coerceAtMost(cols)
            var sRows = max(1, (rows * scale).toInt()).coerceAtMost(rows)
            while (sCols * sRows > MAX_ANALYSIS_BLOCKS) {
                if (sCols >= sRows && sCols > 1) sCols-- else if (sRows > 1) sRows-- else break
            }
            val unique = LinkedHashSet<Pair<Int, Int>>(sCols * sRows)
            for (sr in 0 until sRows) {
                val r = if (sRows == 1) rows / 2 else ((sr + 0.5) * rows / sRows).toInt().coerceIn(0, rows - 1)
                for (sc in 0 until sCols) {
                    val c = if (sCols == 1) cols / 2 else ((sc + 0.5) * cols / sCols).toInt().coerceIn(0, cols - 1)
                    unique.add(c to r)
                }
            }
            unique.toList()
        }

        return selectedCoords.map { (c, r) ->
            val bx1 = (minX + c * chunkSize).coerceAtMost(maxX)
            val bx2 = (bx1 + chunkSize - 1).coerceAtMost(maxX)
            val by1 = (minY + r * chunkSize).coerceAtMost(maxY)
            val by2 = (by1 + chunkSize - 1).coerceAtMost(maxY)
            Tile(bx1, by1, zoom, 256) to Tile(bx2, by2, zoom, 256)
        }
    }

    private fun dedupeCategoryPois(items: List<PoiResultItem>): List<PoiResultItem> {
        if (items.size <= 1) return items
        val sorted = items.sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
        val cellDeg = 0.002
        val grid = HashMap<Long, MutableList<PoiResultItem>>()
        val out = ArrayList<PoiResultItem>(sorted.size)

        for (item in sorted) {
            val bx = (item.latitude / cellDeg).toLong()
            val by = (item.longitude / cellDeg).toLong()
            var isDup = false
            outer@ for (dx in -1L..1L) {
                for (dy in -1L..1L) {
                    val key = ((bx + dx) shl 32) xor ((by + dy) and 0xFFFF_FFFFL)
                    val bucket = grid[key] ?: continue
                    for (existing in bucket) {
                        if (GeoUtils.distanceMeters(existing.latitude, existing.longitude, item.latitude, item.longitude) <= 50.0 &&
                            existing.localName.equals(item.localName, ignoreCase = true)
                        ) {
                            isDup = true
                            break@outer
                        }
                    }
                }
            }
            if (!isDup) {
                out.add(item)
                val key = (bx shl 32) xor (by and 0xFFFF_FFFFL)
                grid.getOrPut(key) { mutableListOf() }.add(item)
            }
        }
        return out
    }

    override suspend fun extractAllLocalMapsInRadius(
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        categories: Set<OsmPoiCategory>
    ): Map<OsmPoiCategory, List<PoiResultItem>> = withContext(Dispatchers.IO) {
        if (!centerLat.isFinite() || !centerLon.isFinite() || categories.isEmpty()) {
            return@withContext emptyMap()
        }
        val mapFiles = candidateMapFiles()
        if (mapFiles.isEmpty()) return@withContext emptyMap()

        val safeRadiusM = radiusMeters.coerceIn(1_000, 250_000)
        val latDelta = safeRadiusM / 111_000.0
        val lonDelta = safeRadiusM / (111_000.0 * cos(Math.toRadians(centerLat)).coerceAtLeast(0.2))
        val reqMinLat = (centerLat - latDelta).coerceIn(-85.0, 85.0)
        val reqMaxLat = (centerLat + latDelta).coerceIn(-85.0, 85.0)
        val reqMinLon = (centerLon - lonDelta).coerceIn(-180.0, 180.0)
        val reqMaxLon = (centerLon + lonDelta).coerceIn(-180.0, 180.0)

        val rawByCategory = categories.associateWith { mutableListOf<PoiResultItem>() }
        val seenIdsByCategory = categories.associateWith { HashSet<String>() }

        for (file in mapFiles) {
            coroutineContext.ensureActive()
            var mapFile: MapFile? = null
            try {
                mapFile = MapFile(file)
                val bbox = mapFile.boundingBox() ?: continue
                if (bbox.maxLatitude < reqMinLat || bbox.minLatitude > reqMaxLat ||
                    bbox.maxLongitude < reqMinLon || bbox.minLongitude > reqMaxLon
                ) {
                    continue
                }
                val scanMinLat = max(reqMinLat, bbox.minLatitude.coerceIn(-85.0, 85.0))
                val scanMaxLat = min(reqMaxLat, bbox.maxLatitude.coerceIn(-85.0, 85.0))
                val scanMinLon = max(reqMinLon, bbox.minLongitude.coerceIn(-180.0, 180.0))
                val scanMaxLon = min(reqMaxLon, bbox.maxLongitude.coerceIn(-180.0, 180.0))
                if (scanMinLat > scanMaxLat || scanMinLon > scanMaxLon) continue

                val tileBlocks = buildAnalysisTileBlocks(scanMinLat, scanMaxLat, scanMinLon, scanMaxLon)
                if (tileBlocks.isEmpty()) continue
                collectPoisFromTileBlocks(
                    mapFile = mapFile,
                    tileBlocks = tileBlocks,
                    categories = categories,
                    centerLat = centerLat,
                    centerLon = centerLon,
                    maxDistMeters = safeRadiusM.toDouble(),
                    sourceLabel = "Offline map (${file.nameWithoutExtension})",
                    rawByCategory = rawByCategory,
                    seenIdsByCategory = seenIdsByCategory
                )
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
            } finally {
                try {
                    mapFile?.close()
                } catch (_: Exception) {
                }
            }
        }

        rawByCategory
            .mapValues { (_, items) -> dedupeCategoryPois(items) }
            .filterValues { it.isNotEmpty() }
    }

    private suspend fun collectPoisFromTileBlocks(
        mapFile: MapFile,
        tileBlocks: List<Pair<Tile, Tile>>,
        categories: Set<OsmPoiCategory>,
        centerLat: Double,
        centerLon: Double,
        maxDistMeters: Double?,
        sourceLabel: String,
        rawByCategory: Map<OsmPoiCategory, MutableList<PoiResultItem>>,
        seenIdsByCategory: Map<OsmPoiCategory, MutableSet<String>>,
        onBlockDone: (suspend (tilesScanned: Int, totalTiles: Int, foundSoFar: Int) -> Unit)? = null
    ) {
        val totalBlocks = tileBlocks.size
        onBlockDone?.invoke(0, totalBlocks, rawByCategory.values.sumOf { it.size })

        for ((idx, block) in tileBlocks.withIndex()) {
            coroutineContext.ensureActive()
            val (upperLeft, lowerRight) = block
            val readRes = try {
                mapFile.readPoiData(upperLeft, lowerRight)
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                null
            }

            for (poi: PointOfInterest in readRes?.pointOfInterests.orEmpty()) {
                val pos: LatLong = poi.position ?: continue
                if (!pos.latitude.isFinite() || !pos.longitude.isFinite()) continue
                val distM = GeoUtils.distanceMeters(centerLat, centerLon, pos.latitude, pos.longitude)
                    .takeIf { it.isFinite() }
                if (maxDistMeters != null && (distM == null || distM > maxDistMeters)) continue
                val tags = poi.tags ?: continue

                var cachedNames: Pair<String, String?>? = null
                var cachedMeta: RichMapsforgeMetadata? = null
                for (cat in categories) {
                    if (!matchesFilter(tags, cat, "")) continue
                    val names = cachedNames ?: extractBilingualNames(tags).also { cachedNames = it }
                    val meta = cachedMeta ?: extractRichMetadata(tags).also { cachedMeta = it }
                    val (localName, englishName) = names
                    val catLabel = resolveCategoryLabel(tags, cat)
                    val fallbackLabel = localName.ifBlank { englishName ?: catLabel }
                    val bilingual = PoiResultItem.formatBilingualPair(localName, englishName, fallbackLabel)
                    if (bilingual.isBlank()) continue

                    val id = "mf_${(pos.latitude * 1e5).toLong()}_${(pos.longitude * 1e5).toLong()}_${bilingual.hashCode()}"
                    if (!seenIdsByCategory.getValue(cat).add(id)) continue

                    rawByCategory.getValue(cat).add(
                        PoiResultItem(
                            id = id,
                            name = bilingual,
                            latitude = pos.latitude,
                            longitude = pos.longitude,
                            source = PoiLayerSource.OFFLINE_MAPSFORGE_POI,
                            category = catLabel,
                            address = sourceLabel,
                            detourDistanceMeters = null,
                            rating = meta.rating,
                            localName = localName.ifBlank { fallbackLabel },
                            englishName = englishName,
                            distanceMeters = distM,
                            detourMeters = null,
                            openingHours = meta.openingHours,
                            phone = meta.phone,
                            website = meta.website,
                            cuisine = meta.cuisine,
                            description = meta.description,
                            photoUrl = meta.photoUrl,
                            wikipediaTag = meta.wikipediaTag
                        )
                    )
                }
            }

            if (onBlockDone != null) {
                val foundSoFar = rawByCategory.values.sumOf { it.size }
                onBlockDone.invoke(idx + 1, totalBlocks, foundSoFar)
            }
        }
    }

    override suspend fun searchNearby(
        category: OsmPoiCategory?,
        query: String?,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        limit: Int
    ): List<PoiResultItem> = withContext(Dispatchers.IO) {
        if (!centerLat.isFinite() || !centerLon.isFinite()) return@withContext emptyList()
        val mapFiles = candidateMapFiles()
        if (mapFiles.isEmpty()) return@withContext emptyList()

        val safeRadiusM = radiusMeters.coerceIn(500, 25_000)
        val latDelta = safeRadiusM / 111_000.0
        val lonDelta = safeRadiusM / (111_000.0 * cos(Math.toRadians(centerLat)).coerceAtLeast(0.2))
        val minLat = (centerLat - latDelta).coerceIn(-85.0, 85.0)
        val maxLat = (centerLat + latDelta).coerceIn(-85.0, 85.0)
        val minLon = (centerLon - lonDelta).coerceIn(-180.0, 180.0)
        val maxLon = (centerLon + lonDelta).coerceIn(-180.0, 180.0)

        val collected = mutableListOf<PoiResultItem>()
        for (file in mapFiles) {
            extractPoisFromFileInBbox(
                file = file,
                minLat = minLat,
                maxLat = maxLat,
                minLon = minLon,
                maxLon = maxLon,
                category = category,
                query = query,
                userLat = centerLat,
                userLon = centerLon,
                maxDistMeters = safeRadiusM.toDouble(),
                corridorPolyline = null,
                corridorMeters = null,
                out = collected
            )
            if (collected.size >= limit * 2) break
        }
        dedupeAndSort(collected, byDetour = false, limit = limit)
    }

    override suspend fun searchAlongRoute(
        category: OsmPoiCategory?,
        query: String?,
        routePolyline: List<RoutePoint>,
        userLat: Double,
        userLon: Double,
        corridorMeters: Int,
        maxAheadKm: Double,
        limit: Int
    ): List<PoiResultItem> = withContext(Dispatchers.IO) {
        if (!userLat.isFinite() || !userLon.isFinite()) return@withContext emptyList()
        val mapFiles = candidateMapFiles()
        if (mapFiles.isEmpty()) return@withContext emptyList()

        val forwardSlice = if (routePolyline.size >= 2) {
            PolylineCodec.trimPolylineForwardKm(routePolyline, userLat, userLon, maxAheadKm)
                .ifEmpty { listOf(RoutePoint(userLat, userLon)) }
        } else {
            return@withContext searchNearby(category, query, userLat, userLon, corridorMeters.coerceAtLeast(3_000), limit)
        }

        val safeCorridor = corridorMeters.coerceIn(250, 10_000).toDouble()
        val padLat = (safeCorridor / 111_000.0).coerceAtLeast(0.015)
        val padLon = (safeCorridor / (111_000.0 * cos(Math.toRadians(userLat)).coerceAtLeast(0.2))).coerceAtLeast(0.015)
        val minLat = (forwardSlice.minOf { it.latitude } - padLat).coerceIn(-85.0, 85.0)
        val maxLat = (forwardSlice.maxOf { it.latitude } + padLat).coerceIn(-85.0, 85.0)
        val minLon = (forwardSlice.minOf { it.longitude } - padLon).coerceIn(-180.0, 180.0)
        val maxLon = (forwardSlice.maxOf { it.longitude } + padLon).coerceIn(-180.0, 180.0)

        val collected = mutableListOf<PoiResultItem>()
        for (file in mapFiles) {
            extractPoisFromFileInBbox(
                file = file,
                minLat = minLat,
                maxLat = maxLat,
                minLon = minLon,
                maxLon = maxLon,
                category = category,
                query = query,
                userLat = userLat,
                userLon = userLon,
                maxDistMeters = maxAheadKm * 1000.0 + safeCorridor,
                corridorPolyline = forwardSlice,
                corridorMeters = safeCorridor,
                out = collected
            )
            if (collected.size >= limit * 2) break
        }
        dedupeAndSort(collected, byDetour = true, limit = limit)
    }

    private fun candidateMapFiles(): List<File> {
        val active = offlineMapManager.getActiveMapsforgeFile()
        val all = offlineMapManager.mapsforgeDir()
            .listFiles { f -> f.isFile && f.name.endsWith(".map", ignoreCase = true) && f.length() > 32L }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        return if (active != null && active.exists()) {
            listOf(active) + all.filterNot { it.absolutePath == active.absolutePath }
        } else all
    }

    private fun extractPoisFromFileInBbox(
        file: File,
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        category: OsmPoiCategory?,
        query: String?,
        userLat: Double,
        userLon: Double,
        maxDistMeters: Double,
        corridorPolyline: List<RoutePoint>?,
        corridorMeters: Double?,
        out: MutableList<PoiResultItem>
    ) {
        var mapFile: MapFile? = null
        try {
            mapFile = MapFile(file)
            val bbox = mapFile.boundingBox() ?: return
            // Fast bbox overlap check before touching tile blocks
            if (bbox.maxLatitude < minLat || bbox.minLatitude > maxLat ||
                bbox.maxLongitude < minLon || bbox.minLongitude > maxLon
            ) {
                return
            }

            val zoom: Byte = 14
            val x1 = MercatorProjection.longitudeToTileX(minLon, zoom)
            val x2 = MercatorProjection.longitudeToTileX(maxLon, zoom)
            val y1 = MercatorProjection.latitudeToTileY(maxLat, zoom)
            val y2 = MercatorProjection.latitudeToTileY(minLat, zoom)

            val minX = min(x1, x2)
            val maxX = max(x1, x2)
            val minY = min(y1, y2)
            val maxY = max(y1, y2)

            // Cap tile span around center to keep reads fast (<25 ms)
            val centerX = (minX + maxX) / 2
            val centerY = (minY + maxY) / 2
            val clampedMinX = max(minX, centerX - 4)
            val clampedMaxX = min(maxX, centerX + 4)
            val clampedMinY = max(minY, centerY - 4)
            val clampedMaxY = min(maxY, centerY + 4)

            val upperLeft = Tile(clampedMinX, clampedMinY, zoom, 256)
            val lowerRight = Tile(clampedMaxX, clampedMaxY, zoom, 256)
            val readRes = mapFile.readPoiData(upperLeft, lowerRight) ?: return
            val queryLower = query?.trim()?.lowercase(Locale.US).orEmpty()

            for (poi: PointOfInterest in readRes.pointOfInterests.orEmpty()) {
                val pos: LatLong = poi.position ?: continue
                if (!pos.latitude.isFinite() || !pos.longitude.isFinite()) continue
                val distM = GeoUtils.distanceMeters(userLat, userLon, pos.latitude, pos.longitude)
                if (!distM.isFinite() || distM > maxDistMeters) continue

                var detourM: Double? = null
                if (corridorPolyline != null && corridorMeters != null) {
                    val (crossTrackM, _) = GeoUtils.minDistanceToPolylineMeters(pos.latitude, pos.longitude, corridorPolyline)
                    if (!crossTrackM.isFinite() || crossTrackM > corridorMeters) continue
                    detourM = crossTrackM * 2.0
                }

                val tags = poi.tags ?: continue
                if (!matchesFilter(tags, category, queryLower)) continue

                val (localName, englishName) = extractBilingualNames(tags)
                val meta = extractRichMetadata(tags)
                val catLabel = resolveCategoryLabel(tags, category)
                val fallbackLabel = localName.ifBlank { englishName ?: catLabel }
                val bilingual = PoiResultItem.formatBilingualPair(localName, englishName, fallbackLabel)
                if (bilingual.isBlank()) continue

                val id = "mf_${(pos.latitude * 1e5).toLong()}_${(pos.longitude * 1e5).toLong()}_${bilingual.hashCode()}"
                out.add(
                    PoiResultItem(
                        id = id,
                        name = bilingual,
                        latitude = pos.latitude,
                        longitude = pos.longitude,
                        source = PoiLayerSource.OFFLINE_MAPSFORGE_POI,
                        category = catLabel,
                        address = "Offline map (${file.nameWithoutExtension})",
                        detourDistanceMeters = detourM,
                        rating = meta.rating,
                        localName = localName.ifBlank { fallbackLabel },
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
                )
            }
        } catch (_: Throwable) {
        } finally {
            try {
                mapFile?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun dedupeAndSort(items: List<PoiResultItem>, byDetour: Boolean, limit: Int): List<PoiResultItem> {
        val sorted = if (byDetour) {
            items.sortedWith(
                compareBy<PoiResultItem> { it.detourMeters ?: Double.MAX_VALUE }
                    .thenBy { it.distanceMeters ?: Double.MAX_VALUE }
            )
        } else {
            items.sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
        }
        val out = mutableListOf<PoiResultItem>()
        for (item in sorted) {
            val isDup = out.any { existing ->
                GeoUtils.distanceMeters(existing.latitude, existing.longitude, item.latitude, item.longitude) <= 50.0 &&
                    existing.localName.equals(item.localName, ignoreCase = true)
            }
            if (!isDup) {
                out.add(item)
                if (out.size >= limit) break
            }
        }
        return out
    }

    companion object {
        private const val MAX_ANALYSIS_BLOCKS = 64
        private const val ANALYSIS_CHUNK_TILES = 4

        private data class RichMapsforgeMetadata(
            val openingHours: String? = null,
            val phone: String? = null,
            val website: String? = null,
            val cuisine: String? = null,
            val description: String? = null,
            val rating: Double? = null,
            val photoUrl: String? = null,
            val wikipediaTag: String? = null
        )

        private fun extractRichMetadata(tags: List<Tag>): RichMapsforgeMetadata {
            var openingHours: String? = null
            var phone: String? = null
            var contactPhone: String? = null
            var website: String? = null
            var contactWebsite: String? = null
            var cuisine: String? = null
            var description: String? = null
            var starsRaw: String? = null
            var imageTag: String? = null
            var wikimediaCommonsTag: String? = null
            var wikipediaTag: String? = null

            for (tag in tags) {
                val k = tag.key?.lowercase(Locale.US) ?: continue
                val v = tag.value?.trim()?.takeIf { it.isNotBlank() } ?: continue
                when (k) {
                    "opening_hours" -> if (openingHours == null) openingHours = v
                    "phone" -> if (phone == null) phone = v
                    "contact:phone" -> if (contactPhone == null) contactPhone = v
                    "website" -> if (website == null) website = v
                    "contact:website" -> if (contactWebsite == null) contactWebsite = v
                    "cuisine" -> if (cuisine == null) cuisine = v
                    "description" -> if (description == null) description = v
                    "stars" -> if (starsRaw == null) starsRaw = v
                    "image" -> if (imageTag == null) imageTag = v
                    "wikimedia_commons" -> if (wikimediaCommonsTag == null) wikimediaCommonsTag = v
                    "wikipedia" -> if (wikipediaTag == null) wikipediaTag = v
                }
            }

            return RichMapsforgeMetadata(
                openingHours = openingHours,
                phone = phone ?: contactPhone,
                website = website ?: contactWebsite,
                cuisine = cuisine,
                description = description,
                rating = OsmFreeSearchClient.parseStarsRating(starsRaw),
                photoUrl = OsmFreeSearchClient.resolvePhotoUrlFromTags(imageTag, wikimediaCommonsTag),
                wikipediaTag = wikipediaTag
            )
        }

        /**
         * Parses both standard OSM tags (`name`, `name:en`, `int_name`, `name:latin`)
         * and Mapsforge v5 multilingual `\r`/`\b`-delimited `name` values
         * (e.g. `"คาเฟ่\ren\bMountain Coffee\rth\bคาเฟ่"` -> `("คาเฟ่", "Mountain Coffee")`).
         */
        fun extractBilingualNames(tags: List<Tag>): Pair<String, String?> {
            var localName = ""
            var englishName: String? = null
            var latinName: String? = null
            var fallbackLangName: String? = null

            for (tag in tags) {
                val k = tag.key ?: continue
                val v = tag.value?.trim().orEmpty()
                if (v.isEmpty()) continue
                when (k) {
                    "name" -> {
                        if (v.contains('\r') || v.contains('\b')) {
                            val parts = v.split('\r')
                            for (part in parts) {
                                val sep = part.indexOf('\b')
                                if (sep > 0) {
                                    val lang = part.substring(0, sep).trim().lowercase(Locale.US)
                                    val txt = part.substring(sep + 1).trim()
                                    if (txt.isNotEmpty()) {
                                        when (lang) {
                                            "en" -> if (englishName == null) englishName = txt
                                            "latin" -> if (latinName == null) latinName = txt
                                            else -> if (fallbackLangName == null) fallbackLangName = txt
                                        }
                                    }
                                } else if (sep < 0) {
                                    val plain = part.trim()
                                    if (plain.isNotEmpty() && localName.isBlank()) {
                                        localName = plain
                                    }
                                }
                            }
                        } else if (localName.isBlank()) {
                            localName = v
                        }
                    }
                    "name:en", "int_name" -> if (englishName == null) englishName = v
                    "name:latin" -> if (latinName == null) latinName = v
                    "brand" -> if (localName.isBlank()) localName = v
                }
            }
            if (localName.isBlank()) {
                localName = fallbackLangName ?: englishName ?: latinName ?: ""
            }
            return localName to (englishName ?: latinName)
        }

        private fun matchesFilter(tags: List<Tag>, category: OsmPoiCategory?, queryLower: String): Boolean {
            if (category != null) {
                val catMatch = tags.any { tag ->
                    val k = tag.key?.lowercase(Locale.US).orEmpty()
                    val v = tag.value?.lowercase(Locale.US).orEmpty()
                    when (category) {
                        OsmPoiCategory.FUEL -> k == "amenity" && v == "fuel"
                        OsmPoiCategory.CAFE -> (k == "amenity" && v == "cafe") ||
                            (k == "shop" && (v == "coffee" || v == "tea" || v == "bakery")) ||
                            (k == "cuisine" && v.contains("coffee"))
                        OsmPoiCategory.RESTAURANT -> k == "amenity" && (v == "restaurant" || v == "fast_food" || v == "food_court" || v == "pub" || v == "bar")
                        OsmPoiCategory.HOTEL -> k == "tourism" && (v == "hotel" || v == "motel" || v == "guest_house" || v == "resort" || v == "hostel" || v == "camp_site")
                        OsmPoiCategory.VIEWPOINT -> k == "tourism" && (v == "viewpoint" || v == "attraction")
                        OsmPoiCategory.SIGHTS -> (k == "historic" && v.isNotBlank()) ||
                            (k == "tourism" && (v == "attraction" || v == "museum" || v == "gallery" || v == "artwork" || v == "theme_park")) ||
                            (k == "amenity" && v == "place_of_worship") ||
                            (k == "natural" && (v == "waterfall" || v == "cave_entrance" || v == "hot_spring"))
                        OsmPoiCategory.MOTO_SHOP -> (k == "shop" && (v == "motorcycle" || v == "car_repair" || v == "tyres")) ||
                            (k == "amenity" && v == "motorcycle_parking")
                        OsmPoiCategory.PARKING -> k == "amenity" && (v == "parking" || v == "motorcycle_parking")
                        OsmPoiCategory.HOSPITAL -> k == "amenity" && (v == "hospital" || v == "clinic" || v == "pharmacy")
                    }
                }
                if (!catMatch) return false
            }
            if (queryLower.isNotBlank() && category == null) {
                val textMatch = tags.any { tag ->
                    val v = tag.value?.lowercase(Locale.US).orEmpty()
                    v.contains(queryLower)
                }
                if (!textMatch) return false
            }
            return true
        }

        private fun resolveCategoryLabel(tags: List<Tag>, requested: OsmPoiCategory?): String {
            if (requested != null) return requested.label(false)
            for (tag in tags) {
                val k = tag.key?.lowercase(Locale.US).orEmpty()
                val v = tag.value?.lowercase(Locale.US).orEmpty()
                if (k in setOf("amenity", "tourism", "shop", "historic", "natural")) {
                    return v.replace('_', ' ').replaceFirstChar { it.uppercase(Locale.US) }
                }
            }
            return "POI"
        }
    }
}
