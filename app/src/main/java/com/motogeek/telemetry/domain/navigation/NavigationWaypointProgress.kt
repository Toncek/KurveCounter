package com.motogeek.telemetry.domain.navigation

import com.motogeek.telemetry.data.local.NavWaypointState
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.RoutePoint
import kotlin.math.roundToLong

data class NextWaypointProgress(
    val targetWaypointIndex: Int,
    val targetWaypointName: String,
    val isIntermediateWaypoint: Boolean,
    val distanceMeters: Double,
    val durationSeconds: Long,
    val targetRoutePointIndex: Int
)

/**
 * Pure-JVM next-waypoint distance, ETA, monotonic route-index mapping, and advancement logic.
 */
object NavigationWaypointProgress {
    private const val MATCH_WINDOW_METERS = 150.0
    private const val INTERMEDIATE_REACH_METERS = 55.0
    private const val SHAPING_REACH_METERS = 120.0
    private const val PASSED_ON_ROUTE_METERS = 250.0
    private const val FALLBACK_SPEED_MS = 16.6

    fun mapWaypointsToRouteIndices(
        waypoints: List<NavWaypointState>,
        routePoints: List<RoutePoint>
    ): IntArray {
        if (waypoints.isEmpty()) return IntArray(0)
        if (routePoints.isEmpty()) return IntArray(waypoints.size) { 0 }
        val result = IntArray(waypoints.size)
        val lastRouteIdx = routePoints.lastIndex
        result[0] = 0
        if (waypoints.size == 1) return result
        result[waypoints.lastIndex] = lastRouteIdx

        var prevIdx = 0
        for (k in 1 until waypoints.lastIndex) {
            val wp = waypoints[k]
            if (!wp.latitude.isFinite() || !wp.longitude.isFinite()) {
                result[k] = prevIdx
                continue
            }
            var inWindow = false
            var windowBestIdx = prevIdx
            var windowBestDist = Double.POSITIVE_INFINITY
            var globalBestIdx = prevIdx
            var globalBestDist = Double.POSITIVE_INFINITY

            for (i in prevIdx..lastRouteIdx) {
                val pt = routePoints[i]
                val d = GeoUtils.distanceMeters(wp.latitude, wp.longitude, pt.latitude, pt.longitude)
                if (!d.isFinite()) continue
                if (d < globalBestDist) {
                    globalBestDist = d
                    globalBestIdx = i
                }
                if (d <= MATCH_WINDOW_METERS) {
                    if (!inWindow || d < windowBestDist) {
                        inWindow = true
                        windowBestDist = d
                        windowBestIdx = i
                    }
                } else if (inWindow && d > windowBestDist + MATCH_WINDOW_METERS) {
                    break
                }
            }

            val chosenIdx = if (inWindow) windowBestIdx else globalBestIdx
            result[k] = chosenIdx.coerceIn(prevIdx, lastRouteIdx)
            prevIdx = result[k]
        }
        return result
    }

    fun resolveNextTargetWaypointIndex(
        waypoints: List<NavWaypointState>,
        currentWaypointIndex: Int
    ): Int? {
        if (waypoints.isEmpty()) return null
        val start = currentWaypointIndex.coerceIn(0, waypoints.lastIndex)
        for (i in start..waypoints.lastIndex) {
            val wp = waypoints[i]
            if (!wp.isReached && !wp.isShapingPoint) {
                return i
            }
        }
        for (i in start..waypoints.lastIndex) {
            if (!waypoints[i].isReached) {
                return i
            }
        }
        return waypoints.lastIndex
    }

    fun polylineLengthMeters(
        points: List<RoutePoint>,
        fromIndex: Int,
        toIndex: Int
    ): Double {
        if (points.size < 2) return 0.0
        val safeFrom = fromIndex.coerceIn(0, points.lastIndex)
        val safeTo = toIndex.coerceIn(0, points.lastIndex)
        if (safeTo <= safeFrom) return 0.0
        var sum = 0.0
        for (i in safeFrom until safeTo) {
            val d = GeoUtils.distanceMeters(
                points[i].latitude,
                points[i].longitude,
                points[i + 1].latitude,
                points[i + 1].longitude
            )
            if (d.isFinite() && d >= 0.0) {
                sum += d
            }
        }
        return sum.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    }

    fun compute(
        waypoints: List<NavWaypointState>,
        currentWaypointIndex: Int,
        routePoints: List<RoutePoint>,
        currentRoutePointIndex: Int,
        totalRemainingDistanceMeters: Double,
        totalRemainingDurationSeconds: Long,
        currentLat: Double? = null,
        currentLon: Double? = null,
        precomputedWaypointRouteIndices: IntArray? = null
    ): NextWaypointProgress {
        val safeTotalDist = totalRemainingDistanceMeters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val safeTotalDur = totalRemainingDurationSeconds.coerceAtLeast(0L)
        val targetIdx = resolveNextTargetWaypointIndex(waypoints, currentWaypointIndex)
        if (targetIdx == null || waypoints.isEmpty() || targetIdx >= waypoints.lastIndex || routePoints.size < 2) {
            val safeIdx = targetIdx ?: 0
            return NextWaypointProgress(
                targetWaypointIndex = safeIdx,
                targetWaypointName = waypoints.getOrNull(targetIdx ?: waypoints.lastIndex)?.name.orEmpty(),
                isIntermediateWaypoint = false,
                distanceMeters = safeTotalDist,
                durationSeconds = safeTotalDur,
                targetRoutePointIndex = routePoints.lastIndex.coerceAtLeast(0)
            )
        }

        val indices = precomputedWaypointRouteIndices?.takeIf { it.size == waypoints.size }
            ?: mapWaypointsToRouteIndices(waypoints, routePoints)
        val wpRouteIdx = indices[targetIdx].coerceIn(0, routePoints.lastIndex)
        val startIdx = currentRoutePointIndex.coerceIn(0, routePoints.lastIndex)
        val targetWp = waypoints[targetIdx]
        val rawDist = if (wpRouteIdx > startIdx) {
            polylineLengthMeters(routePoints, startIdx, wpRouteIdx)
        } else {
            GeoUtils.distanceMeters(
                currentLat?.takeIf { it.isFinite() } ?: routePoints[startIdx].latitude,
                currentLon?.takeIf { it.isFinite() } ?: routePoints[startIdx].longitude,
                targetWp.latitude,
                targetWp.longitude
            )
        }
        val safeRawDist = rawDist.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val distM = if (safeTotalDist > 0.0) safeRawDist.coerceAtMost(safeTotalDist) else safeRawDist
        val durSec = if (safeTotalDist > 1.0 && safeTotalDur > 0L) {
            (safeTotalDur.toDouble() * (distM / safeTotalDist))
                .takeIf { it.isFinite() }?.roundToLong() ?: 0L
        } else {
            (distM / FALLBACK_SPEED_MS)
                .takeIf { it.isFinite() }?.roundToLong() ?: 0L
        }.coerceAtLeast(if (distM > 0.0) 1L else 0L)

        return NextWaypointProgress(
            targetWaypointIndex = targetIdx,
            targetWaypointName = targetWp.name,
            isIntermediateWaypoint = true,
            distanceMeters = distM,
            durationSeconds = durSec,
            targetRoutePointIndex = wpRouteIdx
        )
    }

    fun shouldAdvanceIntermediateWaypoint(
        waypoint: NavWaypointState,
        waypointRouteIndex: Int,
        currentRoutePointIndex: Int,
        routePoints: List<RoutePoint>,
        distanceToWaypointMeters: Double,
        isOnRoute: Boolean
    ): Boolean {
        val safeDist = distanceToWaypointMeters.takeIf { it.isFinite() && it >= 0.0 } ?: Double.POSITIVE_INFINITY
        if (safeDist <= INTERMEDIATE_REACH_METERS) return true
        if (waypoint.isShapingPoint) {
            if (safeDist <= SHAPING_REACH_METERS) return true
            if (isOnRoute && currentRoutePointIndex > waypointRouteIndex) return true
        }
        if (isOnRoute && currentRoutePointIndex > waypointRouteIndex) {
            val pastDist = polylineLengthMeters(routePoints, waypointRouteIndex, currentRoutePointIndex)
            if (pastDist >= PASSED_ON_ROUTE_METERS) return true
        }
        return false
    }
}
