package com.motogeek.telemetry.domain.routing

import java.util.BitSet
import kotlin.math.cos
import kotlin.math.roundToLong

data class PuzzlePiece(
    val id: String,
    val sourceRouteId: String,
    val sourceLabel: String,
    val points: List<RoutePoint>,
    val startPoint: RoutePoint,
    val endPoint: RoutePoint,
    val distanceMeters: Double
)

data class PuzzleState(
    val baseRoute: ComputedRoute,
    val sourceRoutes: List<ComputedRoute>,
    val pieces: List<PuzzlePiece>,
    val composedRoute: ComputedRoute
)

/**
 * Pure-Kotlin route puzzle engine that extracts divergent branches or shared corridor segments
 * between route crossings and splices them onto a user-defined composed route.
 */
object RoutePuzzleEngine {
    const val USER_DEFINED_ROUTE_ID = "puzzle_user_defined"
    const val USER_DEFINED_STYLE_CODE = "USER_DEFINED"
    const val USER_DEFINED_LABEL_EN = "User Defined"
    const val USER_DEFINED_LABEL_SK = "Vlastná (Puzzle)"

    fun startSession(
        baseRoute: ComputedRoute,
        sourceRoutes: List<ComputedRoute>
    ): PuzzleState {
        val initialComposed = baseRoute.copy(
            routeId = USER_DEFINED_ROUTE_ID,
            styleCode = USER_DEFINED_STYLE_CODE,
            optionLabelEn = USER_DEFINED_LABEL_EN,
            optionLabelSk = USER_DEFINED_LABEL_SK
        )
        return PuzzleState(
            baseRoute = baseRoute,
            sourceRoutes = sourceRoutes,
            pieces = emptyList(),
            composedRoute = initialComposed
        )
    }

    fun extractPieceAtTap(
        clickedRoute: ComputedRoute,
        referenceRoutes: List<ComputedRoute>,
        tapLat: Double,
        tapLon: Double,
        crossingThresholdMeters: Double = 90.0
    ): PuzzlePiece? {
        val pts = clickedRoute.points
        if (pts.size < 2 || !tapLat.isFinite() || !tapLon.isFinite() || crossingThresholdMeters <= 0.0) {
            return null
        }

        val (_, rawTapIdx) = GeoUtils.minDistanceToPolylineMeters(tapLat, tapLon, pts)
        val tapIdx = rawTapIdx.coerceIn(0, pts.lastIndex)

        val otherRoutes = referenceRoutes.filter { it.routeId != clickedRoute.routeId && it.points.size >= 2 }
        val memberships = if (otherRoutes.isEmpty()) {
            Array(pts.size) { BitSet(0) }
        } else {
            val cosLat = cos(Math.toRadians(tapLat)).coerceAtLeast(0.15)
            val latPad = (crossingThresholdMeters / 110_574.0) + 0.0005
            val lonPad = (crossingThresholdMeters / (111_320.0 * cosLat)) + 0.0005
            val bboxes = otherRoutes.map { route ->
                var minLat = Double.POSITIVE_INFINITY
                var maxLat = Double.NEGATIVE_INFINITY
                var minLon = Double.POSITIVE_INFINITY
                var maxLon = Double.NEGATIVE_INFINITY
                for (p in route.points) {
                    if (p.latitude < minLat) minLat = p.latitude
                    if (p.latitude > maxLat) maxLat = p.latitude
                    if (p.longitude < minLon) minLon = p.longitude
                    if (p.longitude > maxLon) maxLon = p.longitude
                }
                doubleArrayOf(minLat - latPad, maxLat + latPad, minLon - lonPad, maxLon + lonPad)
            }
            Array(pts.size) { idx ->
                val p = pts[idx]
                val mask = BitSet(otherRoutes.size)
                for (rIdx in otherRoutes.indices) {
                    val box = bboxes[rIdx]
                    if (p.latitude < box[0] || p.latitude > box[1] || p.longitude < box[2] || p.longitude > box[3]) {
                        continue
                    }
                    val (d, _) = GeoUtils.minDistanceToPolylineMeters(p.latitude, p.longitude, otherRoutes[rIdx].points)
                    if (d <= crossingThresholdMeters) {
                        mask.set(rIdx)
                    }
                }
                mask
            }
        }

        val tapMask = memberships[tapIdx]
        var startIdx = 0
        for (i in tapIdx - 1 downTo 0) {
            if (memberships[i] != tapMask) {
                startIdx = if (tapMask.isEmpty) i else (i + 1).coerceAtMost(tapIdx)
                break
            }
        }

        var endIdx = pts.lastIndex
        for (i in tapIdx + 1..pts.lastIndex) {
            if (memberships[i] != tapMask) {
                endIdx = if (tapMask.isEmpty) i else (i - 1).coerceAtLeast(tapIdx)
                break
            }
        }

        if (endIdx <= startIdx) {
            if (endIdx < pts.lastIndex) {
                endIdx = startIdx + 1
            } else if (startIdx > 0) {
                startIdx = endIdx - 1
            }
        }
        if (endIdx <= startIdx) return null

        val piecePoints = pts.subList(startIdx, endIdx + 1).toList()
        val distMeters = computePolylineDistanceMeters(piecePoints)
        val sourceLabel = clickedRoute.optionLabelEn
            .ifBlank { clickedRoute.name }
            .ifBlank { clickedRoute.profileCode }

        return PuzzlePiece(
            id = "piece_${clickedRoute.routeId}_${startIdx}_${endIdx}",
            sourceRouteId = clickedRoute.routeId,
            sourceLabel = sourceLabel,
            points = piecePoints,
            startPoint = piecePoints.first(),
            endPoint = piecePoints.last(),
            distanceMeters = distMeters
        )
    }

    fun applyPiece(state: PuzzleState, piece: PuzzlePiece): PuzzleState {
        val basePts = state.composedRoute.points
        if (piece.points.size < 2 || basePts.size < 2) return state

        val isDuplicate = state.pieces.any { existing ->
            existing.id == piece.id || (
                existing.sourceRouteId == piece.sourceRouteId &&
                    existing.points.size == piece.points.size &&
                    GeoUtils.distanceMeters(
                        existing.startPoint.latitude,
                        existing.startPoint.longitude,
                        piece.startPoint.latitude,
                        piece.startPoint.longitude
                    ) < 10.0 &&
                    GeoUtils.distanceMeters(
                        existing.endPoint.latitude,
                        existing.endPoint.longitude,
                        piece.endPoint.latitude,
                        piece.endPoint.longitude
                    ) < 10.0
                )
        }
        if (isDuplicate) return state

        val (_, rawStartIdx) = GeoUtils.minDistanceToPolylineMeters(
            piece.startPoint.latitude,
            piece.startPoint.longitude,
            basePts
        )
        val (_, rawEndIdx) = GeoUtils.minDistanceToPolylineMeters(
            piece.endPoint.latitude,
            piece.endPoint.longitude,
            basePts
        )
        val baseStartIdx = rawStartIdx.coerceIn(0, basePts.lastIndex)
        val baseEndIdx = rawEndIdx.coerceIn(0, basePts.lastIndex)

        val spliceStart = minOf(baseStartIdx, baseEndIdx)
        val spliceEnd = maxOf(baseStartIdx, baseEndIdx)
        val orderedPiecePoints = if (baseStartIdx > baseEndIdx) {
            piece.points.reversed()
        } else {
            piece.points
        }

        val rawMerged = ArrayList<RoutePoint>(
            spliceStart + orderedPiecePoints.size + (basePts.size - spliceEnd)
        ).apply {
            addAll(basePts.subList(0, spliceStart))
            addAll(orderedPiecePoints)
            if (spliceEnd + 1 < basePts.size) {
                addAll(basePts.subList(spliceEnd + 1, basePts.size))
            }
        }
        val newPoints = deduplicateConsecutivePoints(rawMerged)
        if (newPoints.size < 2) return state

        val prevDist = state.composedRoute.distanceMeters
        val newDistance = computePolylineDistanceMeters(newPoints)
        val profile = RoutingProfile.fromCode(state.composedRoute.profileCode)
        val (newTerrainSegments, newTerrainBreakdown) = RouteTerrainClassifier.buildFallbackSegments(newPoints, profile)
        val newCurves = RouteDurationEstimator.countCurves(newPoints)

        val hasElevation = newPoints.any { it.elevationMeters != 0.0 }
        val newElevationGain = if (hasElevation) {
            var gain = 0.0
            for (i in 1 until newPoints.size) {
                val diff = newPoints[i].elevationMeters - newPoints[i - 1].elevationMeters
                if (diff.isFinite() && diff > 0.0) gain += diff
            }
            gain
        } else if (prevDist > 1.0 && state.composedRoute.elevationGainMeters > 0.0) {
            state.composedRoute.elevationGainMeters * (newDistance / prevDist)
        } else {
            0.0
        }

        val newDuration = if (prevDist > 1.0 && state.composedRoute.durationSeconds > 0L) {
            ((state.composedRoute.durationSeconds.toDouble() * (newDistance / prevDist)).roundToLong())
                .coerceAtLeast(1L)
        } else {
            RouteDurationEstimator.estimateDurationSeconds(
                distanceMeters = newDistance,
                terrainBreakdown = newTerrainBreakdown,
                elevationGainMeters = newElevationGain,
                curveCount = newCurves,
                profile = profile
            )
        }

        val updatedRoute = state.composedRoute.copy(
            routeId = USER_DEFINED_ROUTE_ID,
            styleCode = USER_DEFINED_STYLE_CODE,
            optionLabelEn = USER_DEFINED_LABEL_EN,
            optionLabelSk = USER_DEFINED_LABEL_SK,
            points = newPoints,
            distanceMeters = newDistance,
            durationSeconds = newDuration,
            elevationGainMeters = newElevationGain,
            encodedPolyline = PolylineCodec.encode(newPoints),
            instructions = BrouterRoutingEngine.buildGeometryInstructions(newPoints),
            terrainSegments = newTerrainSegments,
            terrainBreakdown = newTerrainBreakdown,
            curveCount = newCurves
        )
        return state.copy(
            pieces = state.pieces + piece,
            composedRoute = updatedRoute
        )
    }

    fun undoLastPiece(state: PuzzleState): PuzzleState {
        if (state.pieces.isEmpty()) return state
        val remaining = state.pieces.dropLast(1)
        var rebuilt = startSession(state.baseRoute, state.sourceRoutes)
        for (piece in remaining) {
            rebuilt = applyPiece(rebuilt, piece)
        }
        return rebuilt
    }

    fun reset(state: PuzzleState): PuzzleState =
        startSession(state.baseRoute, state.sourceRoutes)

    fun findNearestRouteAtTap(
        routes: List<ComputedRoute>,
        preferredExcludeRouteId: String?,
        tapLat: Double,
        tapLon: Double,
        maxDistanceMeters: Double
    ): ComputedRoute? {
        if (!tapLat.isFinite() || !tapLon.isFinite() || maxDistanceMeters <= 0.0) return null

        var bestAlt: ComputedRoute? = null
        var bestAltDist = Double.POSITIVE_INFINITY
        var bestSelected: ComputedRoute? = null
        var bestSelectedDist = Double.POSITIVE_INFINITY

        for (route in routes) {
            if (route.points.size < 2) continue
            val (dist, _) = GeoUtils.minDistanceToPolylineMeters(tapLat, tapLon, route.points)
            if (!dist.isFinite() || dist > maxDistanceMeters) continue
            if (preferredExcludeRouteId != null && route.routeId == preferredExcludeRouteId) {
                if (dist < bestSelectedDist) {
                    bestSelectedDist = dist
                    bestSelected = route
                }
            } else {
                if (dist < bestAltDist) {
                    bestAltDist = dist
                    bestAlt = route
                }
            }
        }
        return bestAlt ?: bestSelected
    }

    private fun computePolylineDistanceMeters(points: List<RoutePoint>): Double {
        var total = 0.0
        for (i in 1 until points.size) {
            total += GeoUtils.distanceMeters(
                points[i - 1].latitude,
                points[i - 1].longitude,
                points[i].latitude,
                points[i].longitude
            )
        }
        return total
    }

    private fun deduplicateConsecutivePoints(points: List<RoutePoint>): List<RoutePoint> {
        if (points.size <= 2) return points
        val out = ArrayList<RoutePoint>(points.size)
        out.add(points.first())
        for (i in 1 until points.lastIndex) {
            val prev = out.last()
            val curr = points[i]
            if (GeoUtils.distanceMeters(prev.latitude, prev.longitude, curr.latitude, curr.longitude) >= 0.5) {
                out.add(curr)
            }
        }
        val last = points.last()
        val prev = out.last()
        if (GeoUtils.distanceMeters(prev.latitude, prev.longitude, last.latitude, last.longitude) >= 0.5 || out.size == 1) {
            out.add(last)
        }
        return out
    }
}
