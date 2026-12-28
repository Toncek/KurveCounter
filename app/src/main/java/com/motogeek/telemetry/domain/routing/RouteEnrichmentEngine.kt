package com.motogeek.telemetry.domain.routing

import com.motogeek.telemetry.domain.poi.OsmFreeSearchClient
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.ui.components.MapPinCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

enum class EnrichedDetourTier {
    ON_THE_WAY,
    SHORT_DETOUR
}

data class EnrichedRoutePoi(
    val poi: PoiResultItem,
    val alongRouteMeters: Double,
    val routeFraction: Double,
    val crossTrackMeters: Double,
    val estimatedDetourMeters: Double,
    val estimatedDetourSeconds: Long,
    val tier: EnrichedDetourTier,
    val osmCategory: OsmPoiCategory
) {
    val detourMinutesRounded: Int
        get() = (estimatedDetourSeconds / 60.0).roundToInt().coerceAtLeast(0)

    fun toMapPoiResultItem(): PoiResultItem = poi.copy(
        distanceMeters = alongRouteMeters,
        detourDistanceMeters = estimatedDetourMeters,
        detourMeters = estimatedDetourMeters,
        detourDurationSeconds = estimatedDetourSeconds
    )
}

/**
 * Pure-Kotlin corridor enrichment engine for discovering, scoring, deduplicating,
 * and optimally inserting scenic viewpoints and sights along a computed route.
 */
object RouteEnrichmentEngine {

    const val ROAD_CIRCUITY_FACTOR = 1.30
    const val DEFAULT_MAX_DETOUR_MINUTES = 20
    const val ON_THE_WAY_MAX_MINUTES = 5

    private const val DEFAULT_SPEED_MPS = 13.89
    private const val MIN_SPEED_MPS = 9.72
    private const val MAX_SPEED_MPS = 20.83
    private const val MIN_CORRIDOR_METERS = 2_000
    private const val MAX_CORRIDOR_METERS = 10_000
    private const val DEDUP_RADIUS_METERS = 150.0
    private const val WAYPOINT_PROXIMITY_METERS = 120.0
    private const val PROGRESS_BUCKETS = 8
    private const val MAX_CHUNK_METERS = 60_000.0
    private const val MAX_CHUNKS = 5
    private const val POLYLINE_PROGRESS_LEG_MULTIPLIER = 0.95

    val DEFAULT_ENRICH_CATEGORIES: Set<OsmPoiCategory> = setOf(
        OsmPoiCategory.VIEWPOINT,
        OsmPoiCategory.SIGHTS
    )

    val ENRICHABLE_CATEGORIES: List<OsmPoiCategory> = listOf(
        OsmPoiCategory.VIEWPOINT,
        OsmPoiCategory.SIGHTS,
        OsmPoiCategory.CAFE,
        OsmPoiCategory.RESTAURANT,
        OsmPoiCategory.FUEL,
        OsmPoiCategory.HOTEL,
        OsmPoiCategory.MOTO_SHOP,
        OsmPoiCategory.PARKING
    )

    private val CAFE_TEXT_KEYWORDS = listOf(
        "cafe", "café", "coffee", "espresso", "bakery", "tea house", "teahouse", "tearoom", "roastery"
    )
    private val RESTAURANT_TEXT_KEYWORDS = listOf(
        "restaurant", "diner", "dining", "eatery", "bistro", "pizzeria", "steakhouse",
        "food", "brasserie", "tavern", "fast_food", "fast food", "pub"
    )
    private val FUEL_TEXT_KEYWORDS = listOf(
        "fuel", "petrol", "gas station", "gas_station", "diesel", "charging_station", "ev charging"
    )
    private val HOTEL_TEXT_KEYWORDS = listOf(
        "hotel", "motel", "hostel", "inn", "resort", "lodging", "accommodation",
        "guest_house", "guesthouse", "bed_and_breakfast", "campground", "campsite", "camp_site"
    )
    private val MOTO_SHOP_TEXT_KEYWORDS = listOf(
        "moto", "motorcycle", "powersports", "bike shop", "bike_shop"
    )
    private val PARKING_TEXT_KEYWORDS = listOf(
        "parking", "car park", "car_park"
    )
    private val VIEWPOINT_TEXT_KEYWORDS = listOf(
        "viewpoint", "lookout", "overlook", "panorama", "scenic", "vista", "belvedere"
    )

    private val NOTABLE_SIGHT_KEYWORDS = listOf(
        "castle", "waterfall", "monument", "palace", "temple", "shrine",
        "viewpoint", "panorama", "lookout", "peak", "gorge", "canyon",
        "ruins", "monastery", "abbey", "cathedral", "fort", "fortress",
        "tower", "heritage", "museum", "vyhliadka", "rozhľadňa", "hrad",
        "zámok", "vodopád", "kaštieľ"
    )

    private data class RouteProjection(
        val crossTrackMeters: Double,
        val alongRouteMeters: Double,
        val routeFraction: Double
    )

    private data class ScoredEnrichedPoi(
        val item: EnrichedRoutePoi,
        val score: Double
    )

    private data class RouteChunk(
        val points: List<RoutePoint>,
        val centerLat: Double,
        val centerLon: Double,
        val radiusMeters: Int,
        val lengthKm: Double
    )

    fun estimateEffectiveSpeedMps(
        routeDistanceMeters: Double,
        routeDurationSeconds: Long
    ): Double {
        if (!routeDistanceMeters.isFinite() || routeDistanceMeters <= 1000.0 || routeDurationSeconds <= 60L) {
            return DEFAULT_SPEED_MPS
        }
        return (routeDistanceMeters / routeDurationSeconds.toDouble()).coerceIn(MIN_SPEED_MPS, MAX_SPEED_MPS)
    }

    fun computeSearchCorridorMeters(
        effectiveSpeedMps: Double,
        maxDetourMinutes: Int = DEFAULT_MAX_DETOUR_MINUTES
    ): Int {
        val safeSpeed = if (effectiveSpeedMps.isFinite() && effectiveSpeedMps > 0.0) {
            effectiveSpeedMps
        } else {
            DEFAULT_SPEED_MPS
        }
        val safeMinutes = maxDetourMinutes.coerceAtLeast(0)
        return (safeSpeed * safeMinutes * 60.0 / (2.0 * ROAD_CIRCUITY_FACTOR))
            .roundToInt()
            .coerceIn(MIN_CORRIDOR_METERS, MAX_CORRIDOR_METERS)
    }

    fun rankAndFilterCandidates(
        routePoints: List<RoutePoint>,
        candidates: List<PoiResultItem>,
        routeDistanceMeters: Double,
        routeDurationSeconds: Long,
        maxDetourMinutes: Int = DEFAULT_MAX_DETOUR_MINUTES,
        maxResults: Int = 36,
        allowedCategories: Set<OsmPoiCategory> = ENRICHABLE_CATEGORIES.toSet()
    ): List<EnrichedRoutePoi> {
        if (routePoints.size < 2 || candidates.isEmpty() || maxResults <= 0 || maxDetourMinutes < 0 || allowedCategories.isEmpty()) {
            return emptyList()
        }

        val cumulativeMeters = buildCumulativeDistances(routePoints)
        val totalPolylineMeters = cumulativeMeters.last().coerceAtLeast(1.0)
        val effectiveSpeedMps = estimateEffectiveSpeedMps(routeDistanceMeters, routeDurationSeconds)
        val maxDetourSeconds = maxDetourMinutes.toLong() * 60L
        val onTheWayLimitSeconds = ON_THE_WAY_MAX_MINUTES.toLong() * 60L

        val scored = ArrayList<ScoredEnrichedPoi>(candidates.size)
        for (poi in candidates) {
            if (!poi.canPlotOnOsmMap) continue
            if (!isValidCoordinate(poi.latitude, poi.longitude)) continue
            if (poi.name.isBlank()) continue

            val osmCategory = resolveCategory(poi)
            if (osmCategory !in allowedCategories) continue

            val projection = projectOntoPolyline(
                lat = poi.latitude,
                lon = poi.longitude,
                routePoints = routePoints,
                cumulativeMeters = cumulativeMeters,
                totalPolylineMeters = totalPolylineMeters
            ) ?: continue

            val estimatedDetourMeters = projection.crossTrackMeters * 2.0 * ROAD_CIRCUITY_FACTOR
            if (!estimatedDetourMeters.isFinite()) continue
            val estimatedDetourSeconds = (estimatedDetourMeters / effectiveSpeedMps)
                .roundToLong()
                .coerceAtLeast(0L)
            if (estimatedDetourSeconds > maxDetourSeconds) continue

            val tier = if (estimatedDetourSeconds <= onTheWayLimitSeconds) {
                EnrichedDetourTier.ON_THE_WAY
            } else {
                EnrichedDetourTier.SHORT_DETOUR
            }
            val enriched = EnrichedRoutePoi(
                poi = poi,
                alongRouteMeters = projection.alongRouteMeters,
                routeFraction = projection.routeFraction,
                crossTrackMeters = projection.crossTrackMeters,
                estimatedDetourMeters = estimatedDetourMeters,
                estimatedDetourSeconds = estimatedDetourSeconds,
                tier = tier,
                osmCategory = osmCategory
            )
            scored.add(
                ScoredEnrichedPoi(
                    item = enriched,
                    score = scoreCandidate(enriched)
                )
            )
        }

        if (scored.isEmpty()) return emptyList()

        // Deduplicate within 150 m keeping the higher-scored POI.
        val sortedByScore = scored.sortedWith(
            compareByDescending<ScoredEnrichedPoi> { it.score }
                .thenBy { it.item.estimatedDetourSeconds }
                .thenBy { it.item.alongRouteMeters }
        )
        val deduplicated = ArrayList<ScoredEnrichedPoi>(sortedByScore.size)
        for (candidate in sortedByScore) {
            val isDuplicate = deduplicated.any { kept ->
                val d = GeoUtils.distanceMeters(
                    kept.item.poi.latitude,
                    kept.item.poi.longitude,
                    candidate.item.poi.latitude,
                    candidate.item.poi.longitude
                )
                d.isFinite() && d <= DEDUP_RADIUS_METERS
            }
            if (!isDuplicate) {
                deduplicated.add(candidate)
            }
        }

        // Spread selected POIs across up to 8 progress buckets along 0.0..1.0.
        val buckets = Array(PROGRESS_BUCKETS) { ArrayDeque<ScoredEnrichedPoi>() }
        for (entry in deduplicated) {
            val bucketIdx = (entry.item.routeFraction * PROGRESS_BUCKETS)
                .toInt()
                .coerceIn(0, PROGRESS_BUCKETS - 1)
            buckets[bucketIdx].addLast(entry)
        }

        val selected = ArrayList<EnrichedRoutePoi>(minOf(maxResults, deduplicated.size))
        while (selected.size < maxResults) {
            var pickedInRound = false
            for (bucket in buckets) {
                if (selected.size >= maxResults) break
                val next = bucket.removeFirstOrNull() ?: continue
                selected.add(next.item)
                pickedInRound = true
            }
            if (!pickedInRound) break
        }

        return selected.sortedWith(
            compareBy<EnrichedRoutePoi> { it.alongRouteMeters }
                .thenBy { it.estimatedDetourSeconds }
                .thenBy { it.poi.id }
        )
    }

    fun findOptimalInsertionIndex(
        waypoints: List<RouteWaypoint>,
        routePoints: List<RoutePoint>,
        poiLat: Double,
        poiLon: Double
    ): Int {
        if (waypoints.size < 2) return waypoints.size
        if (!isValidCoordinate(poiLat, poiLon)) return waypoints.size - 1

        val preferredLeg = if (routePoints.size >= 4) {
            resolvePolylineProgressLeg(waypoints, routePoints, poiLat, poiLon)
        } else {
            null
        }

        var bestLeg = 0
        var bestCost = Double.MAX_VALUE
        for (i in 0 until waypoints.lastIndex) {
            val a = waypoints[i]
            val b = waypoints[i + 1]
            val direct = GeoUtils.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
            val viaPoi = GeoUtils.distanceMeters(a.latitude, a.longitude, poiLat, poiLon) +
                GeoUtils.distanceMeters(poiLat, poiLon, b.latitude, b.longitude)
            var detour = (viaPoi - direct).coerceAtLeast(0.0)
            if (!detour.isFinite()) continue
            if (preferredLeg == i) {
                detour *= POLYLINE_PROGRESS_LEG_MULTIPLIER
            }
            if (detour < bestCost) {
                bestCost = detour
                bestLeg = i
            }
        }
        return bestLeg + 1
    }

    fun insertPoiOptimally(
        waypoints: List<RouteWaypoint>,
        routePoints: List<RoutePoint>,
        poi: PoiResultItem,
        defaultProfileCode: String
    ): Pair<List<RouteWaypoint>, Boolean> {
        if (!isValidCoordinate(poi.latitude, poi.longitude)) return waypoints to false
        if (isPoiInWaypoints(waypoints, poi)) return waypoints to false

        val insertIndex = findOptimalInsertionIndex(
            waypoints = waypoints,
            routePoints = routePoints,
            poiLat = poi.latitude,
            poiLon = poi.longitude
        ).coerceIn(0, waypoints.size)

        val baseId = "enriched_${poi.id.ifBlank { UUID.randomUUID().toString() }}"
        val uniqueId = if (waypoints.any { it.id == baseId }) {
            "${baseId}_${waypoints.size}"
        } else {
            baseId
        }
        val iconCategory = MapPinCategory.resolveForPoi(poi).name
        val displayName = poi.name.ifBlank { poi.localName.ifBlank { "POI" } }
        val newWaypoint = RouteWaypoint(
            id = uniqueId,
            latitude = poi.latitude,
            longitude = poi.longitude,
            name = displayName,
            isShapingPoint = false,
            legProfileCode = defaultProfileCode,
            iconCategory = iconCategory
        )

        val updated = waypoints.toMutableList().apply {
            add(insertIndex, newWaypoint)
        }.toList()
        return updated to true
    }

    fun removePoiFromWaypoints(
        waypoints: List<RouteWaypoint>,
        poi: PoiResultItem
    ): Pair<List<RouteWaypoint>, Boolean> {
        if (waypoints.size <= 2 || !isValidCoordinate(poi.latitude, poi.longitude)) {
            return waypoints to false
        }
        var bestIdx = -1
        var bestDist = Double.MAX_VALUE
        for (i in 1 until waypoints.lastIndex) {
            val wp = waypoints[i]
            val d = GeoUtils.distanceMeters(wp.latitude, wp.longitude, poi.latitude, poi.longitude)
            if (d.isFinite() && d <= WAYPOINT_PROXIMITY_METERS && d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        if (bestIdx < 0) return waypoints to false
        val updated = waypoints.toMutableList().apply { removeAt(bestIdx) }.toList()
        return updated to true
    }

    fun isPoiInWaypoints(
        waypoints: List<RouteWaypoint>,
        poi: PoiResultItem
    ): Boolean {
        if (!isValidCoordinate(poi.latitude, poi.longitude)) return false
        return waypoints.any { wp ->
            val d = GeoUtils.distanceMeters(wp.latitude, wp.longitude, poi.latitude, poi.longitude)
            d.isFinite() && d <= WAYPOINT_PROXIMITY_METERS
        }
    }

    suspend fun enrichRoute(
        route: ComputedRoute,
        osmFreeSearchClient: OsmFreeSearchClient,
        maxDetourMinutes: Int = DEFAULT_MAX_DETOUR_MINUTES,
        categories: Set<OsmPoiCategory> = DEFAULT_ENRICH_CATEGORIES,
        onPartialResults: (suspend (List<EnrichedRoutePoi>) -> Unit)? = null
    ): Result<List<EnrichedRoutePoi>> = withContext(Dispatchers.IO) {
        if (route.points.size < 2) {
            return@withContext Result.success(emptyList())
        }

        val effectiveCategories = categories.ifEmpty { DEFAULT_ENRICH_CATEGORIES }
        val effectiveSpeedMps = estimateEffectiveSpeedMps(route.distanceMeters, route.durationSeconds)
        val corridorMeters = computeSearchCorridorMeters(effectiveSpeedMps, maxDetourMinutes)
        val chunks = splitRouteIntoChunks(route.points, corridorMeters)
        if (chunks.isEmpty()) {
            return@withContext Result.success(emptyList())
        }

        val collectorMutex = Mutex()
        val collected = ArrayList<PoiResultItem>()

        suspend fun collectAndEmit(newItems: List<PoiResultItem>) {
            if (newItems.isEmpty()) return
            val ranked = collectorMutex.withLock {
                collected.addAll(newItems)
                rankAndFilterCandidates(
                    routePoints = route.points,
                    candidates = collected,
                    routeDistanceMeters = route.distanceMeters,
                    routeDurationSeconds = route.durationSeconds,
                    maxDetourMinutes = maxDetourMinutes,
                    allowedCategories = effectiveCategories
                )
            }
            if (ranked.isNotEmpty()) {
                onPartialResults?.invoke(ranked)
            }
        }

        // Phase 1: Instant offline cache lookup along each chunk.
        val cachedItems = collectCachedPoisForChunks(chunks, osmFreeSearchClient, effectiveCategories)
        collectAndEmit(cachedItems)

        // Phase 2: Corridor search per chunk for selected categories, emitting partials.
        val searchCategories = ENRICHABLE_CATEGORIES.filter { it in effectiveCategories } +
            effectiveCategories.filter { it !in ENRICHABLE_CATEGORIES }
        for (chunk in chunks) {
            val startPt = chunk.points.first()
            val maxAheadKm = (chunk.lengthKm + 2.0).coerceIn(5.0, 65.0)
            for (category in searchCategories) {
                try {
                    val result = osmFreeSearchClient.searchAlongRouteCorridor(
                        category = category,
                        query = null,
                        routePolyline = chunk.points,
                        userLat = startPt.latitude,
                        userLon = startPt.longitude,
                        corridorMeters = corridorMeters,
                        maxAheadKm = maxAheadKm,
                        limit = 30,
                        onPartialResults = { partial ->
                            collectAndEmit(partial)
                        }
                    )
                    result.getOrNull()?.let { items ->
                        collectAndEmit(items)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Keep enriching remaining chunks/categories even if one call fails.
                }
            }
        }

        val finalSnapshot = collectorMutex.withLock { collected.toList() }
        val finalRanked = rankAndFilterCandidates(
            routePoints = route.points,
            candidates = finalSnapshot,
            routeDistanceMeters = route.distanceMeters,
            routeDurationSeconds = route.durationSeconds,
            maxDetourMinutes = maxDetourMinutes,
            allowedCategories = effectiveCategories
        )

        // Phase 3: Persist all discovered valid POIs into permanent spatial cache per chunk.
        val validDiscovered = finalSnapshot
            .asSequence()
            .filter {
                it.canPlotOnOsmMap &&
                    isValidCoordinate(it.latitude, it.longitude) &&
                    it.name.isNotBlank() &&
                    resolveCategory(it) in effectiveCategories
            }
            .distinctBy { it.id }
            .toList()

        if (validDiscovered.isNotEmpty()) {
            for (chunk in chunks) {
                val chunkMap = validDiscovered
                    .filter { poi ->
                        val d = GeoUtils.distanceMeters(chunk.centerLat, chunk.centerLon, poi.latitude, poi.longitude)
                        d.isFinite() && d <= chunk.radiusMeters.toDouble()
                    }
                    .groupBy { resolveCategory(it) }
                if (chunkMap.isNotEmpty()) {
                    try {
                        osmFreeSearchClient.importPoisToCache(
                            poisByCategory = chunkMap,
                            centerLat = chunk.centerLat,
                            centerLon = chunk.centerLon,
                            radiusMeters = chunk.radiusMeters
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        Result.success(finalRanked)
    }

    fun loadCachedCorridorPois(
        route: ComputedRoute,
        osmFreeSearchClient: OsmFreeSearchClient,
        maxDetourMinutes: Int = DEFAULT_MAX_DETOUR_MINUTES,
        categories: Set<OsmPoiCategory> = DEFAULT_ENRICH_CATEGORIES
    ): List<EnrichedRoutePoi> {
        if (route.points.size < 2) return emptyList()
        val effectiveCategories = categories.ifEmpty { DEFAULT_ENRICH_CATEGORIES }
        val effectiveSpeedMps = estimateEffectiveSpeedMps(route.distanceMeters, route.durationSeconds)
        val corridorMeters = computeSearchCorridorMeters(effectiveSpeedMps, maxDetourMinutes)
        val chunks = splitRouteIntoChunks(route.points, corridorMeters)
        if (chunks.isEmpty()) return emptyList()

        val cachedItems = collectCachedPoisForChunks(chunks, osmFreeSearchClient, effectiveCategories)
        return rankAndFilterCandidates(
            routePoints = route.points,
            candidates = cachedItems,
            routeDistanceMeters = route.distanceMeters,
            routeDurationSeconds = route.durationSeconds,
            maxDetourMinutes = maxDetourMinutes,
            allowedCategories = effectiveCategories
        )
    }

    private fun collectCachedPoisForChunks(
        chunks: List<RouteChunk>,
        osmFreeSearchClient: OsmFreeSearchClient,
        categories: Set<OsmPoiCategory>
    ): List<PoiResultItem> {
        val collected = ArrayList<PoiResultItem>()
        for (chunk in chunks) {
            val items = runCatching {
                osmFreeSearchClient.getCachedPoisInRadius(
                    categories = categories,
                    centerLat = chunk.centerLat,
                    centerLon = chunk.centerLon,
                    radiusMeters = chunk.radiusMeters,
                    limit = 80
                )
            }.getOrDefault(emptyList())
            collected.addAll(items)
        }
        return collected
    }

    private fun splitRouteIntoChunks(
        points: List<RoutePoint>,
        corridorMeters: Int
    ): List<RouteChunk> {
        if (points.size < 2) return emptyList()

        // Normalize oversized segments (> 60 km) so every chunk stays <= 60 km.
        val densePoints = ArrayList<RoutePoint>(points.size)
        densePoints.add(points.first())
        for (i in 1 until points.size) {
            val prev = densePoints.last()
            val next = points[i]
            val segMeters = GeoUtils.distanceMeters(prev.latitude, prev.longitude, next.latitude, next.longitude)
            if (segMeters.isFinite() && segMeters > MAX_CHUNK_METERS) {
                val steps = kotlin.math.ceil(segMeters / MAX_CHUNK_METERS).toInt().coerceAtLeast(2)
                for (step in 1 until steps) {
                    densePoints.add(GeoUtils.interpolatePoint(prev, next, step.toDouble() / steps.toDouble()))
                }
            }
            densePoints.add(next)
        }

        val allChunks = ArrayList<RouteChunk>()
        var currentPoints = ArrayList<RoutePoint>()
        currentPoints.add(densePoints.first())
        var currentMeters = 0.0

        for (i in 1 until densePoints.size) {
            val prev = densePoints[i - 1]
            val curr = densePoints[i]
            val seg = GeoUtils.distanceMeters(prev.latitude, prev.longitude, curr.latitude, curr.longitude)
                .takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

            if (currentPoints.size >= 2 && currentMeters + seg > MAX_CHUNK_METERS) {
                allChunks.add(buildChunk(currentPoints, currentMeters, corridorMeters))
                currentPoints = ArrayList()
                currentPoints.add(prev)
                currentMeters = 0.0
            }
            currentPoints.add(curr)
            currentMeters += seg
        }
        if (currentPoints.size >= 2) {
            allChunks.add(buildChunk(currentPoints, currentMeters, corridorMeters))
        }

        if (allChunks.size <= MAX_CHUNKS) return allChunks

        val selectedIndices = (0 until MAX_CHUNKS)
            .map { k ->
                ((k.toDouble() * allChunks.lastIndex.toDouble()) / (MAX_CHUNKS - 1).toDouble())
                    .roundToInt()
                    .coerceIn(0, allChunks.lastIndex)
            }
            .distinct()
        return selectedIndices.map { allChunks[it] }
    }

    private fun buildChunk(
        chunkPoints: List<RoutePoint>,
        lengthMeters: Double,
        corridorMeters: Int
    ): RouteChunk {
        val cumulative = buildCumulativeDistances(chunkPoints)
        val total = cumulative.last().coerceAtLeast(0.0)
        val half = total / 2.0
        var centerPoint = chunkPoints[chunkPoints.size / 2]
        for (i in 1 until chunkPoints.size) {
            if (cumulative[i] >= half) {
                val segLen = (cumulative[i] - cumulative[i - 1]).coerceAtLeast(1e-6)
                val fraction = ((half - cumulative[i - 1]) / segLen).coerceIn(0.0, 1.0)
                centerPoint = GeoUtils.interpolatePoint(chunkPoints[i - 1], chunkPoints[i], fraction)
                break
            }
        }
        val radius = ((lengthMeters / 2.0) + corridorMeters.toDouble())
            .roundToInt()
            .coerceIn(corridorMeters, 60_000)
        return RouteChunk(
            points = chunkPoints.toList(),
            centerLat = centerPoint.latitude,
            centerLon = centerPoint.longitude,
            radiusMeters = radius,
            lengthKm = (lengthMeters / 1000.0).coerceAtLeast(0.0)
        )
    }

    private fun resolvePolylineProgressLeg(
        waypoints: List<RouteWaypoint>,
        routePoints: List<RoutePoint>,
        poiLat: Double,
        poiLon: Double
    ): Int? {
        if (waypoints.size < 2 || routePoints.size < 4) return null
        val cumulative = buildCumulativeDistances(routePoints)
        val total = cumulative.last().coerceAtLeast(1.0)
        val poiProjection = projectOntoPolyline(poiLat, poiLon, routePoints, cumulative, total) ?: return null

        val wpAlong = DoubleArray(waypoints.size)
        wpAlong[0] = 0.0
        wpAlong[waypoints.lastIndex] = total
        var minAlong = 0.0
        for (k in 1 until waypoints.lastIndex) {
            val wp = waypoints[k]
            val proj = projectOntoPolyline(wp.latitude, wp.longitude, routePoints, cumulative, total)
            val along = proj?.alongRouteMeters?.coerceAtLeast(minAlong) ?: minAlong
            wpAlong[k] = along
            minAlong = along
        }

        for (i in 0 until waypoints.lastIndex) {
            if (poiProjection.alongRouteMeters >= wpAlong[i] && poiProjection.alongRouteMeters <= wpAlong[i + 1]) {
                return i
            }
        }
        return null
    }

    private fun buildCumulativeDistances(routePoints: List<RoutePoint>): DoubleArray {
        val cumulative = DoubleArray(routePoints.size)
        for (i in 1 until routePoints.size) {
            val prev = routePoints[i - 1]
            val curr = routePoints[i]
            val d = GeoUtils.distanceMeters(prev.latitude, prev.longitude, curr.latitude, curr.longitude)
            cumulative[i] = cumulative[i - 1] + if (d.isFinite() && d >= 0.0) d else 0.0
        }
        return cumulative
    }

    private fun projectOntoPolyline(
        lat: Double,
        lon: Double,
        routePoints: List<RoutePoint>,
        cumulativeMeters: DoubleArray,
        totalPolylineMeters: Double
    ): RouteProjection? {
        if (routePoints.size < 2) return null
        var bestDist = Double.MAX_VALUE
        var bestAlong = 0.0
        val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.15)

        for (i in 0 until routePoints.size - 1) {
            val a = routePoints[i]
            val b = routePoints[i + 1]
            if (!isValidCoordinate(a.latitude, a.longitude) || !isValidCoordinate(b.latitude, b.longitude)) {
                continue
            }
            val ax = (a.longitude - lon) * cosLat * 111_320.0
            val ay = (a.latitude - lat) * 110_574.0
            val bx = (b.longitude - lon) * cosLat * 111_320.0
            val by = (b.latitude - lat) * 110_574.0
            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            val t = if (lenSq > 1e-6) (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0) else 0.0
            val px = ax + t * dx
            val py = ay + t * dy
            val d = sqrt(px * px + py * py)
            if (d.isFinite() && d < bestDist) {
                bestDist = d
                val segLen = (cumulativeMeters[i + 1] - cumulativeMeters[i]).coerceAtLeast(0.0)
                bestAlong = cumulativeMeters[i] + t * segLen
            }
        }
        if (!bestDist.isFinite() || bestDist == Double.MAX_VALUE) return null
        val fraction = (bestAlong / totalPolylineMeters).coerceIn(0.0, 1.0)
        return RouteProjection(
            crossTrackMeters = bestDist,
            alongRouteMeters = bestAlong,
            routeFraction = fraction
        )
    }

    private fun scoreCandidate(candidate: EnrichedRoutePoi): Double {
        val poi = candidate.poi
        var score = 0.0
        if (!poi.wikipediaTag.isNullOrBlank()) score += 30.0
        if (!poi.description.isNullOrBlank()) score += 15.0
        if (candidate.osmCategory == OsmPoiCategory.VIEWPOINT) score += 20.0
        if (candidate.tier == EnrichedDetourTier.ON_THE_WAY) score += 10.0

        val text = listOfNotNull(poi.name, poi.category, poi.description)
            .joinToString(" ")
            .lowercase(Locale.ROOT)
        if (NOTABLE_SIGHT_KEYWORDS.any { text.contains(it) }) {
            score += 12.0
        }
        poi.rating?.takeIf { it.isFinite() && it > 0.0 }?.let { rating ->
            score += rating.coerceIn(0.0, 5.0) * 2.0
        }
        score -= (candidate.estimatedDetourSeconds.toDouble() / 120.0)
        return score
    }

    fun resolveCategory(poi: PoiResultItem): OsmPoiCategory {
        when (MapPinCategory.resolveForPoi(poi)) {
            MapPinCategory.CAFE -> return OsmPoiCategory.CAFE
            MapPinCategory.RESTAURANT -> return OsmPoiCategory.RESTAURANT
            MapPinCategory.FUEL -> return OsmPoiCategory.FUEL
            MapPinCategory.HOTEL -> return OsmPoiCategory.HOTEL
            MapPinCategory.MOTO_SHOP -> return OsmPoiCategory.MOTO_SHOP
            MapPinCategory.PARKING -> return OsmPoiCategory.PARKING
            MapPinCategory.VIEWPOINT -> return OsmPoiCategory.VIEWPOINT
            MapPinCategory.SIGHTS -> return OsmPoiCategory.SIGHTS
            MapPinCategory.HOSPITAL -> return OsmPoiCategory.HOSPITAL
            else -> Unit
        }
        return resolveCategoryFromText(poi.category)
            ?: resolveCategoryFromText(poi.name)
            ?: OsmPoiCategory.SIGHTS
    }

    private fun resolveCategoryFromText(raw: String?): OsmPoiCategory? {
        val text = raw?.lowercase(Locale.ROOT)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            CAFE_TEXT_KEYWORDS.any { text.contains(it) } -> OsmPoiCategory.CAFE
            FUEL_TEXT_KEYWORDS.any { text.contains(it) } -> OsmPoiCategory.FUEL
            MOTO_SHOP_TEXT_KEYWORDS.any { text.contains(it) } -> OsmPoiCategory.MOTO_SHOP
            PARKING_TEXT_KEYWORDS.any { text.contains(it) } -> OsmPoiCategory.PARKING
            HOTEL_TEXT_KEYWORDS.any { text.contains(it) } -> OsmPoiCategory.HOTEL
            RESTAURANT_TEXT_KEYWORDS.any { text.contains(it) } -> OsmPoiCategory.RESTAURANT
            VIEWPOINT_TEXT_KEYWORDS.any { text.contains(it) } -> OsmPoiCategory.VIEWPOINT
            else -> null
        }
    }

    private fun isValidCoordinate(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0
}
