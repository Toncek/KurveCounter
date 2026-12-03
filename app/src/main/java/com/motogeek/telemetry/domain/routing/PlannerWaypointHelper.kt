package com.motogeek.telemetry.domain.routing

import com.motogeek.telemetry.domain.poi.PoiResultItem
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos

data class RankedBetweenPoi(
    val poi: PoiResultItem,
    val detourMeters: Double,
    val progressFraction: Double
)

/**
 * Pure Kotlin helper for Route Planner waypoint ordering, 2-opt tour optimization,
 * close-POI / reverse-geocode naming, and between-waypoint stop search ranking.
 */
object PlannerWaypointHelper {

    private val PRIORITY_POI_CATEGORIES = setOf(
        "VIEWPOINT",
        "SIGHTS",
        "CAFE",
        "RESTAURANT",
        "HOTEL",
        "FUEL",
        "MOTO_SHOP"
    )

    private val SECONDARY_POI_CATEGORIES = setOf(
        "PARKING",
        "HOSPITAL",
        "FAVORITE",
        "HOME"
    )

    private val COUNTRY_TAILS = setOf(
        "slovakia", "slovensko", "slovenská republika",
        "thailand", "ประเทศไทย", "siam",
        "austria", "österreich",
        "czechia", "czech republic", "česko", "česká republika",
        "germany", "deutschland",
        "hungary", "magyarország",
        "poland", "polska",
        "switzerland", "schweiz", "suisse",
        "italy", "italia",
        "france",
        "slovenia", "slovenija",
        "croatia", "hrvatska",
        "united states", "usa", "united kingdom", "uk"
    )

    private val PURE_POSTAL_REGEX = Regex("""^[A-Z0-9]{2,4}[\s-]?\d{2,4}$|^\d[\d\s-]{1,10}$""")
    private val LEADING_POSTAL_REGEX = Regex("""^\d{3,6}(?:\s?\d{2,3})?\s+""")

    fun moveWaypoint(
        waypoints: List<RouteWaypoint>,
        fromIndex: Int,
        toIndex: Int
    ): List<RouteWaypoint> {
        if (fromIndex !in waypoints.indices || toIndex !in waypoints.indices || fromIndex == toIndex) {
            return waypoints
        }
        val mutable = waypoints.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return mutable.toList()
    }

    fun insertWaypointBetween(
        waypoints: List<RouteWaypoint>,
        afterIndex: Int,
        waypoint: RouteWaypoint
    ): List<RouteWaypoint> {
        if (waypoints.isEmpty()) return listOf(waypoint)
        val insertIndex = (afterIndex + 1).coerceIn(0, waypoints.size)
        val mutable = waypoints.toMutableList()
        mutable.add(insertIndex, waypoint)
        return mutable.toList()
    }

    fun isRoundTrip(
        waypoints: List<RouteWaypoint>,
        thresholdMeters: Double = 250.0
    ): Boolean {
        if (waypoints.size < 3) return false
        val first = waypoints.first()
        val last = waypoints.last()
        val dist = GeoUtils.distanceMeters(first.latitude, first.longitude, last.latitude, last.longitude)
        return dist.isFinite() && dist <= thresholdMeters
    }

    fun reverseWaypoints(waypoints: List<RouteWaypoint>): List<RouteWaypoint> {
        if (waypoints.size < 2) return waypoints
        return waypoints.reversed()
    }

    fun totalAirDistanceMeters(waypoints: List<RouteWaypoint>): Double {
        if (waypoints.size < 2) return 0.0
        var total = 0.0
        for (i in 0 until waypoints.lastIndex) {
            val a = waypoints[i]
            val b = waypoints[i + 1]
            total += GeoUtils.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
        }
        return total
    }

    /**
     * Reorders intermediate waypoints using Nearest-Neighbor construction followed by
     * up to 200 passes of 2-opt segment reversals, keeping [start] fixed (and [end] fixed
     * when [keepEndFixed] is true or the route is a 4+ stop round trip).
     */
    fun optimizeWaypointOrder(
        waypoints: List<RouteWaypoint>,
        keepEndFixed: Boolean = false
    ): List<RouteWaypoint> {
        if (waypoints.size <= 2) return waypoints
        val lockEnd = keepEndFixed || (waypoints.size >= 4 && isRoundTrip(waypoints))
        if (lockEnd && waypoints.size <= 3) return waypoints

        val start = waypoints.first()
        val fixedEnd = if (lockEnd) waypoints.last() else null
        val remaining = if (lockEnd) {
            waypoints.subList(1, waypoints.lastIndex).toMutableList()
        } else {
            waypoints.subList(1, waypoints.size).toMutableList()
        }
        if (remaining.size <= 1) return waypoints

        // Nearest-Neighbor seed starting from `start`
        val middle = ArrayList<RouteWaypoint>(remaining.size)
        var cursor = start
        while (remaining.isNotEmpty()) {
            var bestIdx = 0
            var bestDist = Double.MAX_VALUE
            for (i in remaining.indices) {
                val cand = remaining[i]
                val d = wpDist(cursor, cand)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            val picked = remaining.removeAt(bestIdx)
            middle.add(picked)
            cursor = picked
        }

        // 2-opt segment reversals (up to 200 passes)
        val n = middle.size
        for (pass in 0 until 200) {
            var improved = false
            for (i in 0 until n - 1) {
                for (j in i + 1 until n) {
                    val prev = if (i == 0) start else middle[i - 1]
                    val next = when {
                        j < n - 1 -> middle[j + 1]
                        fixedEnd != null -> fixedEnd
                        else -> null
                    }
                    val before = wpDist(prev, middle[i]) + (if (next != null) wpDist(middle[j], next) else 0.0)
                    val after = wpDist(prev, middle[j]) + (if (next != null) wpDist(middle[i], next) else 0.0)
                    if (after < before - 1e-6) {
                        reverseSublist(middle, i, j)
                        improved = true
                    }
                }
            }
            if (!improved) break
        }

        val result = ArrayList<RouteWaypoint>(waypoints.size)
        result.add(start)
        result.addAll(middle)
        if (fixedEnd != null) result.add(fixedEnd)
        return result
    }

    fun pickBestNearbyPoi(
        lat: Double,
        lon: Double,
        candidates: List<PoiResultItem>,
        maxRadiusMeters: Double = 350.0
    ): PoiResultItem? {
        if (!lat.isFinite() || !lon.isFinite() || candidates.isEmpty()) return null
        var best: PoiResultItem? = null
        var bestScore = Double.MAX_VALUE

        for (poi in candidates) {
            if (!poi.latitude.isFinite() || !poi.longitude.isFinite()) continue
            val displayName = poi.formattedBilingualName().trim()
            if (displayName.isEmpty()) continue
            val dist = GeoUtils.distanceMeters(lat, lon, poi.latitude, poi.longitude)
            if (!dist.isFinite() || dist > maxRadiusMeters) continue

            val tier = categoryTier(poi.category)
            val score = tier * 1_000.0 + dist
            if (score < bestScore) {
                bestScore = score
                best = poi
            }
        }
        return best
    }

    fun formatPlaceLabel(rawLabel: String?, maxLength: Int = 42): String? {
        if (rawLabel.isNullOrBlank()) return null
        val rawParts = rawLabel.split(',')
            .map { part -> part.trim().replace(LEADING_POSTAL_REGEX, "").trim() }
            .filter { it.isNotEmpty() && !PURE_POSTAL_REGEX.matches(it) }

        if (rawParts.isEmpty()) return null

        val filtered = rawParts.toMutableList()
        while (filtered.size > 1 && filtered.last().lowercase(Locale.ROOT) in COUNTRY_TAILS) {
            filtered.removeAt(filtered.lastIndex)
        }

        val deduped = ArrayList<String>(filtered.size)
        for (part in filtered) {
            if (deduped.none { it.equals(part, ignoreCase = true) }) {
                deduped.add(part)
            }
        }
        if (deduped.isEmpty()) return null

        val combined = if (deduped.size >= 2) {
            val two = "${deduped[0]}, ${deduped[1]}"
            if (two.length <= maxLength || deduped[0].length > maxLength) two else deduped[0]
        } else {
            deduped[0]
        }

        return if (combined.length <= maxLength) {
            combined
        } else if (maxLength >= 4) {
            combined.take(maxLength - 3).trimEnd(' ', ',') + "..."
        } else {
            combined.take(maxLength.coerceAtLeast(0))
        }
    }

    fun computeBetweenSearchArea(
        from: RouteWaypoint,
        to: RouteWaypoint
    ): Triple<Double, Double, Int> {
        val midLat = (from.latitude + to.latitude) / 2.0
        val midLon = (from.longitude + to.longitude) / 2.0
        val legMeters = GeoUtils.distanceMeters(from.latitude, from.longitude, to.latitude, to.longitude)
        val radius = (legMeters * 0.65).toInt().coerceIn(2_500, 35_000)
        return Triple(midLat, midLon, radius)
    }

    fun extractLegPolyline(
        routePoints: List<RoutePoint>,
        from: RouteWaypoint,
        to: RouteWaypoint
    ): List<RoutePoint> {
        if (routePoints.size < 2) return emptyList()
        var fromIdx = 0
        var bestFromDist = Double.MAX_VALUE
        for (i in 0 until routePoints.lastIndex) {
            val pt = routePoints[i]
            val d = GeoUtils.distanceMeters(from.latitude, from.longitude, pt.latitude, pt.longitude)
            if (d < bestFromDist) {
                bestFromDist = d
                fromIdx = i
            }
        }

        var toIdx = (fromIdx + 1).coerceAtMost(routePoints.lastIndex)
        var bestToDist = Double.MAX_VALUE
        for (i in fromIdx + 1..routePoints.lastIndex) {
            val pt = routePoints[i]
            val d = GeoUtils.distanceMeters(to.latitude, to.longitude, pt.latitude, pt.longitude)
            if (d < bestToDist) {
                bestToDist = d
                toIdx = i
            }
        }

        if (toIdx <= fromIdx) return emptyList()
        return routePoints.subList(fromIdx, toIdx + 1)
    }

    fun rankPoisBetween(
        from: RouteWaypoint,
        to: RouteWaypoint,
        candidates: List<PoiResultItem>,
        legPolyline: List<RoutePoint> = emptyList(),
        limit: Int = 25
    ): List<RankedBetweenPoi> {
        if (limit <= 0 || candidates.isEmpty()) return emptyList()
        val directDist = GeoUtils.distanceMeters(from.latitude, from.longitude, to.latitude, to.longitude)
        val maxDetour = maxOf(15_000.0, directDist * 1.35)
        val hasLegPolyline = legPolyline.size >= 2
        val cumDist = if (hasLegPolyline) RouteTerrainClassifier.buildCumulativeDistances(legPolyline) else DoubleArray(0)
        val totalLegDist = cumDist.lastOrNull() ?: 0.0

        val scored = ArrayList<RankedBetweenPoi>(candidates.size)
        for (poi in candidates) {
            if (!poi.latitude.isFinite() || !poi.longitude.isFinite()) continue
            val detour: Double
            val progress: Double
            if (hasLegPolyline) {
                val (perpDist, nearestIdx) = GeoUtils.minDistanceToPolylineMeters(
                    poi.latitude,
                    poi.longitude,
                    legPolyline
                )
                detour = (perpDist * 2.0).coerceAtLeast(0.0)
                progress = if (totalLegDist > 1.0 && nearestIdx in cumDist.indices) {
                    (cumDist[nearestIdx] / totalLegDist).coerceIn(0.0, 1.0)
                } else {
                    (nearestIdx.toDouble() / (legPolyline.size - 1).coerceAtLeast(1).toDouble()).coerceIn(0.0, 1.0)
                }
            } else {
                val dFrom = GeoUtils.distanceMeters(from.latitude, from.longitude, poi.latitude, poi.longitude)
                val dTo = GeoUtils.distanceMeters(poi.latitude, poi.longitude, to.latitude, to.longitude)
                detour = (dFrom + dTo - directDist).coerceAtLeast(0.0)
                progress = projectProgressFraction(from, to, poi.latitude, poi.longitude)
            }
            if (detour.isFinite() && detour <= maxDetour) {
                scored.add(RankedBetweenPoi(poi = poi, detourMeters = detour, progressFraction = progress))
            }
        }

        // Deduplicate within 35m or matching name close together, preferring smaller detour
        scored.sortWith(compareBy<RankedBetweenPoi> { it.detourMeters }.thenBy { abs(it.progressFraction - 0.5) })
        val deduped = ArrayList<RankedBetweenPoi>(minOf(limit, scored.size))
        for (item in scored) {
            val candName = item.poi.formattedBilingualName().trim().lowercase(Locale.ROOT)
            val isDup = deduped.any { existing ->
                val dist = GeoUtils.distanceMeters(
                    existing.poi.latitude,
                    existing.poi.longitude,
                    item.poi.latitude,
                    item.poi.longitude
                )
                if (!dist.isFinite()) return@any false
                if (dist <= 35.0) return@any true
                val existingName = existing.poi.formattedBilingualName().trim().lowercase(Locale.ROOT)
                candName.isNotEmpty() && existingName == candName && dist <= 250.0
            }
            if (!isDup) {
                deduped.add(item)
                if (deduped.size >= limit) break
            }
        }
        return deduped
    }

    fun buildDraftRoute(
        routeId: String,
        name: String,
        profileCode: String,
        waypoints: List<RouteWaypoint>
    ): ComputedRoute {
        val points = waypoints.map { RoutePoint(it.latitude, it.longitude) }
        val profile = RoutingProfile.fromCode(profileCode)
        val legs = if (waypoints.size >= 2) {
            waypoints.zipWithNext().map { (a, b) ->
                val legProfile = RoutingProfile.fromCode(b.legProfileCode ?: profile.code)
                val legDist = GeoUtils.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
                val legDur = RouteDurationEstimator.estimateDurationSeconds(
                    distanceMeters = legDist,
                    terrainBreakdown = TerrainBreakdown(),
                    elevationGainMeters = 0.0,
                    curveCount = 0,
                    profile = legProfile
                )
                RouteLegSummary(
                    fromWaypointId = a.id,
                    toWaypointId = b.id,
                    profileCode = legProfile.code,
                    distanceMeters = legDist,
                    durationSeconds = legDur,
                    elevationGainMeters = 0.0
                )
            }
        } else {
            emptyList()
        }
        val totalDistance = legs.sumOf { it.distanceMeters }
        val totalDuration = legs.sumOf { it.durationSeconds }
        return ComputedRoute(
            routeId = routeId,
            name = name.ifBlank {
                if (waypoints.size >= 2) "${waypoints.first().name} -> ${waypoints.last().name}" else "Draft Route"
            },
            profileCode = profile.code,
            waypoints = waypoints,
            points = points,
            legs = legs,
            distanceMeters = totalDistance,
            durationSeconds = totalDuration,
            elevationGainMeters = 0.0,
            encodedPolyline = PolylineCodec.encode(points),
            isDirectBeeline = true
        )
    }

    private fun wpDist(a: RouteWaypoint, b: RouteWaypoint): Double =
        GeoUtils.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)

    private fun reverseSublist(list: MutableList<RouteWaypoint>, from: Int, to: Int) {
        var l = from
        var r = to
        while (l < r) {
            val tmp = list[l]
            list[l] = list[r]
            list[r] = tmp
            l++
            r--
        }
    }

    private fun categoryTier(rawCategory: String?): Int {
        val norm = rawCategory?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (norm in PRIORITY_POI_CATEGORIES) return 0
        if (norm in SECONDARY_POI_CATEGORIES) return 1
        val lower = norm.lowercase(Locale.ROOT)
        return when {
            lower.contains("viewpoint") || lower.contains("sight") || lower.contains("attraction") ||
                lower.contains("castle") || lower.contains("temple") || lower.contains("cafe") ||
                lower.contains("coffee") || lower.contains("restaurant") || lower.contains("hotel") ||
                lower.contains("fuel") || lower.contains("moto") -> 0
            lower.contains("parking") || lower.contains("hospital") || lower.contains("clinic") -> 1
            else -> 2
        }
    }

    private fun projectProgressFraction(
        from: RouteWaypoint,
        to: RouteWaypoint,
        lat: Double,
        lon: Double
    ): Double {
        val midLatRad = Math.toRadians((from.latitude + to.latitude) * 0.5)
        val cosLat = cos(midLatRad).coerceAtLeast(0.15)
        val bx = (to.longitude - from.longitude) * cosLat * 111_320.0
        val by = (to.latitude - from.latitude) * 110_574.0
        val lenSq = bx * bx + by * by
        if (lenSq <= 1.0) return 0.5
        val px = (lon - from.longitude) * cosLat * 111_320.0
        val py = (lat - from.latitude) * 110_574.0
        return ((px * bx + py * by) / lenSq).coerceIn(0.0, 1.0)
    }
}
