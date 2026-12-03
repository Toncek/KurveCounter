package com.motogeek.telemetry.domain.routing

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToLong

/**
 * Pure-Kotlin helper for extracting road segments between OSM crossings from Overpass JSON,
 * constructing preview/offline preferred road segments, and idempotently injecting them as
 * shaping waypoints into planned legs.
 */
object PreferredRoadHelper {
    private const val MAX_EXTENSION_HOPS = 20
    private const val MAX_EXTENSION_METERS = 15_000.0
    private const val MAX_SHAPING_POINTS_PER_LEG = 4
    private const val MIN_LEG_METERS = 300.0
    private const val MIN_ENDPOINT_CLEARANCE_METERS = 120.0
    private const val MIN_DETOUR_BUDGET_METERS = 4_000.0
    private const val MAX_DETOUR_FRACTION = 0.45

    private val json = Json { ignoreUnknownKeys = true }

    private data class ParsedWay(
        val id: Long,
        val nodeIds: List<Long>,
        val points: List<RoutePoint>,
        val highway: String,
        val name: String,
        val ref: String
    )

    private val IGNORED_HIGHWAYS = setOf("proposed", "construction", "abandoned", "razed", "platform")

    fun extractRoadBetweenCrossingsFromOverpassJson(
        overpassJson: String,
        tapLat: Double,
        tapLon: Double,
        maxSnapMeters: Double = 140.0
    ): PreferredRoadSegment? {
        if (overpassJson.isBlank() || !tapLat.isFinite() || !tapLon.isFinite() || maxSnapMeters <= 0.0) {
            return null
        }
        val root = runCatching { json.parseToJsonElement(overpassJson).jsonObject }.getOrNull() ?: return null
        val elements = root["elements"]?.jsonArray ?: return null

        val nodesById = HashMap<Long, RoutePoint>()
        val rawWays = mutableListOf<JsonObject>()

        for (el in elements) {
            val obj = runCatching { el.jsonObject }.getOrNull() ?: continue
            when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                "node" -> {
                    val id = obj["id"]?.jsonPrimitive?.longOrNull ?: continue
                    val lat = obj["lat"]?.jsonPrimitive?.doubleOrNull ?: continue
                    val lon = obj["lon"]?.jsonPrimitive?.doubleOrNull ?: continue
                    if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) {
                        nodesById[id] = RoutePoint(lat, lon)
                    }
                }
                "way" -> rawWays.add(obj)
            }
        }

        val ways = ArrayList<ParsedWay>(rawWays.size)
        val wayIdsPerNode = HashMap<Long, MutableSet<Long>>()
        val waysByNode = HashMap<Long, MutableList<ParsedWay>>()

        for (obj in rawWays) {
            val wayId = obj["id"]?.jsonPrimitive?.longOrNull ?: continue
            val tags = runCatching { obj["tags"]?.jsonObject }.getOrNull() ?: continue
            val highway = tags["highway"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (highway.isBlank() || highway in IGNORED_HIGHWAYS) continue

            val nodeIds = obj["nodes"]?.jsonArray?.mapNotNull { it.jsonPrimitive.longOrNull }.orEmpty()
            if (nodeIds.size < 2) continue

            val points = ArrayList<RoutePoint>(nodeIds.size)
            val resolvedIds = ArrayList<Long>(nodeIds.size)
            for (nid in nodeIds) {
                val pt = nodesById[nid] ?: continue
                resolvedIds.add(nid)
                points.add(pt)
            }
            if (resolvedIds.size < 2) continue

            val name = tags["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val ref = tags["ref"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val parsed = ParsedWay(
                id = wayId,
                nodeIds = resolvedIds,
                points = points,
                highway = highway,
                name = name,
                ref = ref
            )
            ways.add(parsed)
            for (nid in resolvedIds.distinct()) {
                wayIdsPerNode.getOrPut(nid) { HashSet() }.add(wayId)
                waysByNode.getOrPut(nid) { ArrayList() }.add(parsed)
            }
        }

        if (ways.isEmpty()) return null

        val nodeWayCounts = HashMap<Long, Int>(wayIdsPerNode.size)
        for ((nid, ids) in wayIdsPerNode) {
            nodeWayCounts[nid] = ids.size
        }

        var bestWay: ParsedWay? = null
        var bestDist = Double.POSITIVE_INFINITY
        var bestLocalIdx = 0
        for (way in ways) {
            val (dist, idx) = GeoUtils.minDistanceToPolylineMeters(tapLat, tapLon, way.points)
            if (dist < bestDist) {
                bestDist = dist
                bestWay = way
                bestLocalIdx = idx.coerceIn(0, way.points.lastIndex)
            }
        }

        val targetWay = bestWay ?: return null
        if (!bestDist.isFinite() || bestDist > maxSnapMeters) return null

        val chainNodeIds = targetWay.nodeIds.toMutableList()
        val chainPoints = targetWay.points.toMutableList()
        val isJunctionAtIdx = MutableList(chainNodeIds.size) { idx ->
            (nodeWayCounts[chainNodeIds[idx]] ?: 1) >= 3
        }
        val usedWayIds = hashSetOf(targetWay.id)
        var tapChainIdx = bestLocalIdx
        var totalChainLength = polylineDistanceMeters(chainPoints)

        var headWay = targetWay
        var tailWay = targetWay
        var hops = 0

        // Extend backward from chain start across degree-2 continuations
        while (hops < MAX_EXTENSION_HOPS && totalChainLength < MAX_EXTENSION_METERS) {
            val headNode = chainNodeIds.first()
            if ((nodeWayCounts[headNode] ?: 1) != 2) break
            val candidate = waysByNode[headNode]
                ?.firstOrNull { it.id !in usedWayIds }
                ?: break
            if (!isCompatibleContinuation(headWay, candidate)) {
                isJunctionAtIdx[0] = true
                break
            }
            val oriented = orientEndingAt(candidate, headNode)
            if (oriented == null) {
                isJunctionAtIdx[0] = true
                break
            }
            val addNodeIds = oriented.first.dropLast(1)
            val addPoints = oriented.second.dropLast(1)
            if (addPoints.isEmpty()) break
            val addedLen = polylineDistanceMeters(oriented.second)
            if (totalChainLength + addedLen > MAX_EXTENSION_METERS) break

            usedWayIds.add(candidate.id)
            chainNodeIds.addAll(0, addNodeIds)
            chainPoints.addAll(0, addPoints)
            val addedJunctionFlags = addNodeIds.map { nid -> (nodeWayCounts[nid] ?: 1) >= 3 }
            isJunctionAtIdx.addAll(0, addedJunctionFlags)
            tapChainIdx += addNodeIds.size
            totalChainLength += addedLen
            headWay = candidate
            hops++
        }

        // Extend forward from chain end across degree-2 continuations
        while (hops < MAX_EXTENSION_HOPS && totalChainLength < MAX_EXTENSION_METERS) {
            val tailNode = chainNodeIds.last()
            if ((nodeWayCounts[tailNode] ?: 1) != 2) break
            val candidate = waysByNode[tailNode]
                ?.firstOrNull { it.id !in usedWayIds }
                ?: break
            if (!isCompatibleContinuation(tailWay, candidate)) {
                isJunctionAtIdx[isJunctionAtIdx.lastIndex] = true
                break
            }
            val oriented = orientStartingAt(candidate, tailNode)
            if (oriented == null) {
                isJunctionAtIdx[isJunctionAtIdx.lastIndex] = true
                break
            }
            val addNodeIds = oriented.first.drop(1)
            val addPoints = oriented.second.drop(1)
            if (addPoints.isEmpty()) break
            val addedLen = polylineDistanceMeters(oriented.second)
            if (totalChainLength + addedLen > MAX_EXTENSION_METERS) break

            usedWayIds.add(candidate.id)
            chainNodeIds.addAll(addNodeIds)
            chainPoints.addAll(addPoints)
            val addedJunctionFlags = addNodeIds.map { nid -> (nodeWayCounts[nid] ?: 1) >= 3 }
            isJunctionAtIdx.addAll(addedJunctionFlags)
            totalChainLength += addedLen
            tailWay = candidate
            hops++
        }

        var startIdx = 0
        for (i in tapChainIdx - 1 downTo 0) {
            if (i == 0 || isJunctionAtIdx[i] || (nodeWayCounts[chainNodeIds[i]] ?: 1) >= 3) {
                startIdx = i
                break
            }
        }

        var endIdx = chainPoints.lastIndex
        for (i in tapChainIdx + 1..chainPoints.lastIndex) {
            if (i == chainPoints.lastIndex || isJunctionAtIdx[i] || (nodeWayCounts[chainNodeIds[i]] ?: 1) >= 3) {
                endIdx = i
                break
            }
        }

        if (endIdx <= startIdx) {
            if (endIdx < chainPoints.lastIndex) {
                endIdx = startIdx + 1
            } else if (startIdx > 0) {
                startIdx = endIdx - 1
            }
        }
        if (endIdx <= startIdx) return null

        val slicedPoints = chainPoints.subList(startIdx, endIdx + 1).toList()
        val lengthMeters = polylineDistanceMeters(slicedPoints)
        if (lengthMeters < 1.0) return null

        val entry = interpolateAtFraction(slicedPoints, 0.15)
        val mid = interpolateAtFraction(slicedPoints, 0.50)
        val exit = interpolateAtFraction(slicedPoints, 0.85)
        val formattedName = formatRoadName(targetWay.ref, targetWay.name, targetWay.highway)
        val id = "road_${targetWay.id}_${chainNodeIds[startIdx]}_${chainNodeIds[endIdx]}"

        return PreferredRoadSegment(
            id = id,
            name = formattedName,
            points = slicedPoints,
            entryLat = entry.latitude,
            entryLon = entry.longitude,
            midLat = mid.latitude,
            midLon = mid.longitude,
            exitLat = exit.latitude,
            exitLon = exit.longitude,
            lengthMeters = lengthMeters,
            enabled = true,
            createdAtEpochMs = System.currentTimeMillis()
        )
    }

    fun buildFromPreviewSegment(
        name: String,
        points: List<RoutePoint>,
        createdAtEpochMs: Long = System.currentTimeMillis()
    ): PreferredRoadSegment? {
        val valid = points.filter { it.latitude.isFinite() && it.longitude.isFinite() }
        if (valid.size < 2) return null
        val lengthMeters = polylineDistanceMeters(valid)
        if (lengthMeters < 1.0) return null

        val entry = interpolateAtFraction(valid, 0.15)
        val mid = interpolateAtFraction(valid, 0.50)
        val exit = interpolateAtFraction(valid, 0.85)
        val cleanName = name.trim().ifBlank { "Preferred Road" }
        val first = valid.first()
        val last = valid.last()
        val id = "seg_${(first.latitude * 1e4).roundToLong()}_${(first.longitude * 1e4).roundToLong()}_" +
            "${(last.latitude * 1e4).roundToLong()}_${(last.longitude * 1e4).roundToLong()}_${lengthMeters.roundToLong()}"

        return PreferredRoadSegment(
            id = id,
            name = cleanName,
            points = valid,
            entryLat = entry.latitude,
            entryLon = entry.longitude,
            midLat = mid.latitude,
            midLon = mid.longitude,
            exitLat = exit.latitude,
            exitLon = exit.longitude,
            lengthMeters = lengthMeters,
            enabled = true,
            createdAtEpochMs = createdAtEpochMs
        )
    }

    fun buildOfflineAnchor(
        lat: Double,
        lon: Double,
        name: String = "Road",
        createdAtEpochMs: Long = System.currentTimeMillis()
    ): PreferredRoadSegment {
        val cleanName = name.trim().ifBlank { "Road" }
        val id = "anchor_${(lat * 1e5).roundToLong()}_${(lon * 1e5).roundToLong()}"
        return PreferredRoadSegment(
            id = id,
            name = cleanName,
            points = listOf(RoutePoint(lat, lon)),
            entryLat = lat,
            entryLon = lon,
            midLat = lat,
            midLon = lon,
            exitLat = lat,
            exitLon = lon,
            lengthMeters = 0.0,
            enabled = true,
            createdAtEpochMs = createdAtEpochMs
        )
    }

    fun injectPreferredRoadsIntoWaypoints(
        waypoints: List<RouteWaypoint>,
        preferredRoads: List<PreferredRoadSegment>
    ): List<RouteWaypoint> {
        if (waypoints.size < 2) return waypoints
        val enabledRoads = preferredRoads.filter {
            it.enabled && it.midLat.isFinite() && it.midLon.isFinite() &&
                it.entryLat.isFinite() && it.entryLon.isFinite() &&
                it.exitLat.isFinite() && it.exitLon.isFinite()
        }
        if (enabledRoads.isEmpty()) return waypoints

        val alreadyInjectedRoadIds = enabledRoads
            .filter { road -> waypoints.any { wp -> wp.id.startsWith("pref_road_${road.id}") } }
            .map { it.id }
            .toMutableSet()

        val result = ArrayList<RouteWaypoint>(waypoints.size + enabledRoads.size * 3)
        result.add(waypoints.first())

        for (i in 0 until waypoints.size - 1) {
            val fromWp = waypoints[i]
            val toWp = waypoints[i + 1]
            val dAB = GeoUtils.distanceMeters(
                fromWp.latitude,
                fromWp.longitude,
                toWp.latitude,
                toWp.longitude
            )

            if (dAB >= MIN_LEG_METERS) {
                val candidates = evaluateLegCandidates(
                    fromWp = fromWp,
                    toWp = toWp,
                    dAB = dAB,
                    enabledRoads = enabledRoads,
                    usedRoadIds = alreadyInjectedRoadIds
                )
                if (candidates.isNotEmpty()) {
                    val chosenWaypoints = selectLegShapingWaypoints(
                        candidates = candidates,
                        fromWp = fromWp,
                        toWp = toWp,
                        usedRoadIds = alreadyInjectedRoadIds
                    )
                    result.addAll(chosenWaypoints)
                }
            }
            result.add(toWp)
        }

        return result
    }

    private data class LegRoadCandidate(
        val road: PreferredRoadSegment,
        val detourMeters: Double,
        val isReverse: Boolean,
        val midProjectionT: Double
    )

    private fun evaluateLegCandidates(
        fromWp: RouteWaypoint,
        toWp: RouteWaypoint,
        dAB: Double,
        enabledRoads: List<PreferredRoadSegment>,
        usedRoadIds: Set<String>
    ): List<LegRoadCandidate> {
        val maxDetour = maxOf(MIN_DETOUR_BUDGET_METERS, dAB * MAX_DETOUR_FRACTION)
        val candidates = mutableListOf<LegRoadCandidate>()

        for (road in enabledRoads) {
            if (road.id in usedRoadIds) continue

            val distAMid = GeoUtils.distanceMeters(fromWp.latitude, fromWp.longitude, road.midLat, road.midLon)
            val distBMid = GeoUtils.distanceMeters(toWp.latitude, toWp.longitude, road.midLat, road.midLon)
            if (distAMid <= MIN_ENDPOINT_CLEARANCE_METERS || distBMid <= MIN_ENDPOINT_CLEARANCE_METERS) {
                continue
            }

            val projT = scalarProjectionT(fromWp, toWp, road.midLat, road.midLon)
            if (projT !in -0.15..1.15) continue

            val fwdDist = GeoUtils.distanceMeters(fromWp.latitude, fromWp.longitude, road.entryLat, road.entryLon) +
                GeoUtils.distanceMeters(road.entryLat, road.entryLon, road.exitLat, road.exitLon) +
                GeoUtils.distanceMeters(road.exitLat, road.exitLon, toWp.latitude, toWp.longitude)
            val revDist = GeoUtils.distanceMeters(fromWp.latitude, fromWp.longitude, road.exitLat, road.exitLon) +
                GeoUtils.distanceMeters(road.exitLat, road.exitLon, road.entryLat, road.entryLon) +
                GeoUtils.distanceMeters(road.entryLat, road.entryLon, toWp.latitude, toWp.longitude)

            val isReverse = revDist < fwdDist
            val bestViaDist = minOf(fwdDist, revDist)
            val detour = bestViaDist - dAB
            if (detour <= maxDetour) {
                candidates.add(
                    LegRoadCandidate(
                        road = road,
                        detourMeters = detour,
                        isReverse = isReverse,
                        midProjectionT = projT
                    )
                )
            }
        }
        return candidates.sortedBy { it.detourMeters }
    }

    private fun selectLegShapingWaypoints(
        candidates: List<LegRoadCandidate>,
        fromWp: RouteWaypoint,
        toWp: RouteWaypoint,
        usedRoadIds: MutableSet<String>
    ): List<RouteWaypoint> {
        val selected = mutableListOf<Pair<Double, RouteWaypoint>>()
        for (cand in candidates) {
            val road = cand.road
            val pointsForRoad = if (road.lengthMeters >= 250.0) {
                val ordered = if (cand.isReverse) {
                    listOf(
                        Triple("exit", road.exitLat, road.exitLon),
                        Triple("mid", road.midLat, road.midLon),
                        Triple("entry", road.entryLat, road.entryLon)
                    )
                } else {
                    listOf(
                        Triple("entry", road.entryLat, road.entryLon),
                        Triple("mid", road.midLat, road.midLon),
                        Triple("exit", road.exitLat, road.exitLon)
                    )
                }
                ordered.map { (suffix, lat, lon) ->
                    scalarProjectionT(fromWp, toWp, lat, lon) to RouteWaypoint(
                        id = "pref_road_${road.id}_$suffix",
                        latitude = lat,
                        longitude = lon,
                        name = road.name,
                        isShapingPoint = true,
                        legProfileCode = toWp.legProfileCode
                    )
                }
            } else {
                listOf(
                    cand.midProjectionT to RouteWaypoint(
                        id = "pref_road_${road.id}_mid",
                        latitude = road.midLat,
                        longitude = road.midLon,
                        name = road.name,
                        isShapingPoint = true,
                        legProfileCode = toWp.legProfileCode
                    )
                )
            }

            if (selected.size + pointsForRoad.size <= MAX_SHAPING_POINTS_PER_LEG) {
                selected.addAll(pointsForRoad)
                usedRoadIds.add(road.id)
            }
            if (selected.size >= MAX_SHAPING_POINTS_PER_LEG) break
        }
        return selected
            .sortedBy { it.first }
            .take(MAX_SHAPING_POINTS_PER_LEG)
            .map { it.second }
    }

    private fun scalarProjectionT(
        a: RouteWaypoint,
        b: RouteWaypoint,
        pLat: Double,
        pLon: Double
    ): Double {
        val cosLat = cos(Math.toRadians((a.latitude + b.latitude) * 0.5)).coerceAtLeast(0.15)
        val abX = (b.longitude - a.longitude) * cosLat * 111_320.0
        val abY = (b.latitude - a.latitude) * 110_574.0
        val abLenSq = abX * abX + abY * abY
        if (abLenSq <= 1e-6) return -1.0
        val apX = (pLon - a.longitude) * cosLat * 111_320.0
        val apY = (pLat - a.latitude) * 110_574.0
        return (apX * abX + apY * abY) / abLenSq
    }

    private fun isCompatibleContinuation(a: ParsedWay, b: ParsedWay): Boolean {
        if (a.ref.isNotBlank() && b.ref.isNotBlank()) {
            return a.ref.equals(b.ref, ignoreCase = true)
        }
        if (a.name.isNotBlank() && b.name.isNotBlank()) {
            return a.name.equals(b.name, ignoreCase = true)
        }
        return highwayClassGroup(a.highway) == highwayClassGroup(b.highway)
    }

    private fun highwayClassGroup(highway: String): String = when (highway) {
        "motorway", "motorway_link" -> "motorway"
        "trunk", "trunk_link" -> "trunk"
        "primary", "primary_link" -> "primary"
        "secondary", "secondary_link" -> "secondary"
        "tertiary", "tertiary_link" -> "tertiary"
        "unclassified", "residential", "living_street" -> "minor"
        else -> highway
    }

    private fun orientEndingAt(way: ParsedWay, nodeId: Long): Pair<List<Long>, List<RoutePoint>>? =
        when {
            way.nodeIds.last() == nodeId -> way.nodeIds to way.points
            way.nodeIds.first() == nodeId -> way.nodeIds.reversed() to way.points.reversed()
            else -> null
        }

    private fun orientStartingAt(way: ParsedWay, nodeId: Long): Pair<List<Long>, List<RoutePoint>>? =
        when {
            way.nodeIds.first() == nodeId -> way.nodeIds to way.points
            way.nodeIds.last() == nodeId -> way.nodeIds.reversed() to way.points.reversed()
            else -> null
        }

    private fun polylineDistanceMeters(points: List<RoutePoint>): Double {
        var sum = 0.0
        for (i in 1 until points.size) {
            sum += GeoUtils.distanceMeters(
                points[i - 1].latitude,
                points[i - 1].longitude,
                points[i].latitude,
                points[i].longitude
            )
        }
        return sum
    }

    private fun interpolateAtFraction(points: List<RoutePoint>, fraction: Double): RoutePoint {
        if (points.size == 1) return points.first()
        val cumDist = RouteTerrainClassifier.buildCumulativeDistances(points)
        val total = cumDist.lastOrNull() ?: 0.0
        if (total <= 1e-6) return points[points.size / 2]
        val target = total * fraction.coerceIn(0.0, 1.0)
        for (i in 1 until points.size) {
            if (cumDist[i] >= target) {
                val segLen = cumDist[i] - cumDist[i - 1]
                val localFrac = if (segLen > 1e-6) (target - cumDist[i - 1]) / segLen else 0.0
                return GeoUtils.interpolatePoint(points[i - 1], points[i], localFrac)
            }
        }
        return points.last()
    }

    private fun formatRoadName(ref: String, name: String, highway: String): String {
        val cleanRef = ref.trim()
        val cleanName = name.trim()
        return when {
            cleanRef.isNotBlank() && cleanName.isNotBlank() -> {
                if (cleanName.contains(cleanRef, ignoreCase = true)) cleanName else "$cleanRef · $cleanName"
            }
            cleanName.isNotBlank() -> cleanName
            cleanRef.isNotBlank() -> cleanRef
            else -> highway.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }.ifBlank { "Road" }
        }
    }
}
