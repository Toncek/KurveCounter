package com.motogeek.telemetry.domain.navigation

import com.motogeek.telemetry.data.local.CornerEventEntity
import com.motogeek.telemetry.data.local.FuelLogEntity
import com.motogeek.telemetry.data.local.MotorcycleEntity
import com.motogeek.telemetry.data.local.NavWaypointState
import com.motogeek.telemetry.data.local.VehicleProfileType
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.ui.RiderAnalyticsCalculator
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class FuelRangeWarning(
    val estimatedRangeKm: Double,
    val remainingRouteKm: Double,
    val avgLitersPer100Km: Double,
    val isLowRange: Boolean
)

object FuelRangeGuard {
    fun evaluateRange(
        vehicle: MotorcycleEntity?,
        fuelLogs: List<FuelLogEntity>,
        remainingRouteKm: Double
    ): FuelRangeWarning? {
        if (vehicle == null || !remainingRouteKm.isFinite() || remainingRouteKm <= 0.0) return null
        val tankLiters = vehicle.tankCapacityLiters?.takeIf { it.isFinite() && it > 0.0 }
            ?: when (vehicle.resolvedProfileType()) {
                VehicleProfileType.CAR -> 50.0
                VehicleProfileType.MOTO_OFFROAD -> 12.0
                VehicleProfileType.MOTO_ROAD -> 16.0
            }
        val fuelStats = RiderAnalyticsCalculator.computeFuelEconomyStats(fuelLogs)
        val avgL100 = fuelStats.avgLitersPer100Km.takeIf { it.isFinite() && it > 1.0 }
            ?: when (vehicle.resolvedProfileType()) {
                VehicleProfileType.CAR -> 7.0
                VehicleProfileType.MOTO_OFFROAD -> 5.0
                VehicleProfileType.MOTO_ROAD -> 5.5
            }
        // Conservative usable reserve: 85% of full tank
        val estimatedRangeKm = ((tankLiters * 0.85) / avgL100 * 100.0).takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val isLow = remainingRouteKm > estimatedRangeKm
        return FuelRangeWarning(
            estimatedRangeKm = estimatedRangeKm,
            remainingRouteKm = remainingRouteKm,
            avgLitersPer100Km = avgL100,
            isLowRange = isLow
        )
    }
}

data class SharpCurveAlert(
    val distanceAheadMeters: Double,
    val turnAngleDeg: Double,
    val recommendedSpeedKmh: Double,
    val currentSpeedKmh: Double
)

object SharpCurvePredictor {
    /**
     * Evaluates upcoming polyline curvature within [lookaheadMeters] (100..500m) and compares
     * against physics + rider's historical CornerEventEntity speeds/leans.
     */
    fun predictSharpCurveAhead(
        currentLat: Double,
        currentLon: Double,
        currentSpeedKmh: Double,
        remainingPolyline: List<RoutePoint>,
        historicalCorners: List<CornerEventEntity>,
        lookaheadMeters: Double = 450.0
    ): SharpCurveAlert? {
        if (!currentSpeedKmh.isFinite() || currentSpeedKmh < 35.0 || remainingPolyline.size < 4) return null
        val (_, nearestIdx) = GeoUtils.minDistanceToPolylineMeters(currentLat, currentLon, remainingPolyline)
        var accDist = 0.0
        val riderAvgCornerSpeed = historicalCorners
            .filter { it.apexLeanDeg >= 25.0 && it.entrySpeedKmh.isFinite() && it.entrySpeedKmh > 15.0 }
            .map { it.entrySpeedKmh }
            .takeIf { it.isNotEmpty() }
            ?.average()
            ?.takeIf { it.isFinite() }

        for (i in nearestIdx + 1 until remainingPolyline.size - 2) {
            val p0 = remainingPolyline[i - 1]
            val p1 = remainingPolyline[i]
            val p2 = remainingPolyline[i + 1]
            val segDist = GeoUtils.distanceMeters(p0.latitude, p0.longitude, p1.latitude, p1.longitude)
            accDist += segDist
            if (accDist > lookaheadMeters) break
            if (accDist < 30.0) continue

            val b1 = GeoUtils.bearingDeg(p0.latitude, p0.longitude, p1.latitude, p1.longitude)
            val b2 = GeoUtils.bearingDeg(p1.latitude, p1.longitude, p2.latitude, p2.longitude)
            val delta = abs(GeoUtils.angleDiffDeg(b1, b2))
            val d2 = GeoUtils.distanceMeters(p1.latitude, p1.longitude, p2.latitude, p2.longitude).coerceAtLeast(5.0)
            val curvatureRadPerM = Math.toRadians(delta) / ((segDist + d2) * 0.5).coerceAtLeast(10.0)

            if (delta >= 42.0 && curvatureRadPerM > 0.005) {
                val radiusMeters = (1.0 / curvatureRadPerM).coerceIn(10.0, 200.0)
                // Safe lateral G ~ 0.45 G => v = sqrt(0.45 * 9.81 * R)
                val physicsSpeedKmh = sqrt(0.45 * 9.80665 * radiusMeters) * 3.6
                val recommended = if (riderAvgCornerSpeed != null) {
                    min(physicsSpeedKmh, riderAvgCornerSpeed * 1.05)
                } else {
                    physicsSpeedKmh
                }.coerceIn(25.0, 110.0)

                if (currentSpeedKmh > recommended + 12.0) {
                    return SharpCurveAlert(
                        distanceAheadMeters = accDist,
                        turnAngleDeg = delta,
                        recommendedSpeedKmh = recommended,
                        currentSpeedKmh = currentSpeedKmh
                    )
                }
            }
        }
        return null
    }
}

enum class StopInsertStrategy {
    INSERT_NEXT,
    OPTIMAL_DETOUR
}

object StopInsertionPlanner {
    /**
     * Inserts [newStop] into [waypoints] either immediately after [currentIndex] (INSERT_NEXT)
     * or at the position >= currentIndex that minimizes added great-circle detour distance (OPTIMAL_DETOUR).
     */
    fun insertStop(
        waypoints: List<NavWaypointState>,
        currentIndex: Int,
        newStop: NavWaypointState,
        strategy: StopInsertStrategy,
        currentLat: Double? = null,
        currentLon: Double? = null
    ): List<NavWaypointState> {
        if (waypoints.isEmpty()) return listOf(newStop)
        val safeCurr = currentIndex.coerceIn(0, waypoints.size)
        if (strategy == StopInsertStrategy.INSERT_NEXT || safeCurr >= waypoints.size - 1) {
            val insertAt = min(safeCurr, waypoints.size)
            return waypoints.toMutableList().apply { add(insertAt, newStop) }
        }

        // Optimal Detour: evaluate inserting between every pair of remaining waypoints
        var bestIndex = safeCurr
        var bestDeltaMeters = Double.MAX_VALUE

        for (idx in safeCurr..waypoints.size) {
            val prevLat: Double
            val prevLon: Double
            if (idx == safeCurr && currentLat != null && currentLon != null) {
                prevLat = currentLat
                prevLon = currentLon
            } else if (idx > 0) {
                prevLat = waypoints[idx - 1].latitude
                prevLon = waypoints[idx - 1].longitude
            } else {
                prevLat = newStop.latitude
                prevLon = newStop.longitude
            }

            val delta = if (idx < waypoints.size) {
                val next = waypoints[idx]
                val baseDist = if (idx > 0 || (currentLat != null && currentLon != null)) {
                    GeoUtils.distanceMeters(prevLat, prevLon, next.latitude, next.longitude)
                } else 0.0
                val viaStop = GeoUtils.distanceMeters(prevLat, prevLon, newStop.latitude, newStop.longitude) +
                    GeoUtils.distanceMeters(newStop.latitude, newStop.longitude, next.latitude, next.longitude)
                viaStop - baseDist
            } else {
                GeoUtils.distanceMeters(prevLat, prevLon, newStop.latitude, newStop.longitude)
            }

            if (delta < bestDeltaMeters) {
                bestDeltaMeters = delta
                bestIndex = idx
            }
        }

        return waypoints.toMutableList().apply { add(bestIndex, newStop) }
    }
}
