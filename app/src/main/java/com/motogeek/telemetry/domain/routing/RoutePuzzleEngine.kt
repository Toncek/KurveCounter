package com.motogeek.telemetry.domain.routing

import java.util.BitSet
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToLong

data class PuzzlePiece(
    val id: String,
    val sourceRouteId: String,
    val sourceLabel: String,
    val points: List<RoutePoint>,
    val startPoint: RoutePoint,
    val endPoint: RoutePoint,
    val distanceMeters: Double,
    val terrainSegments: List<RouteTerrainSegment> = emptyList()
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
    const val USER_DEFINED_LABEL_TH = "กำหนดเอง (ต่อเส้นทาง)"

    fun startSession(
        baseRoute: ComputedRoute,
        sourceRoutes: List<ComputedRoute>
    ): PuzzleState {
        val initialComposed = baseRoute.copy(
            routeId = USER_DEFINED_ROUTE_ID,
            styleCode = USER_DEFINED_STYLE_CODE,
            optionLabelEn = USER_DEFINED_LABEL_EN,
            optionLabelSk = USER_DEFINED_LABEL_SK,
            optionLabelTh = USER_DEFINED_LABEL_TH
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
        crossingThresholdMeters: Double = 90.0,
        langCode: String = "en"
    ): PuzzlePiece? {
        val pts = clickedRoute.points
        if (pts.size < 2 || !tapLat.isFinite() || !tapLon.isFinite() || crossingThresholdMeters <= 0.0) {
            return null
        }

        val (_, rawTapIdx) = GeoUtils.minDistanceToPolylineMeters(tapLat, tapLon, pts)
        val tapIdx = rawTapIdx.coerceIn(0, pts.lastIndex)

        val otherRoutes = referenceRoutes.filter { it.routeId != clickedRoute.routeId && it.points.size >= 2 }
        var startIdx = 0
        var endIdx = pts.lastIndex

        if (otherRoutes.isNotEmpty()) {
            val otherIndices = otherRoutes.map { PolylineSpatialIndex(it.points, crossingThresholdMeters) }
            if (otherIndices.size <= 64) {
                fun membershipBitsAt(idx: Int): Long {
                    val p = pts[idx]
                    var bits = 0L
                    for (rIdx in otherIndices.indices) {
                        if (otherIndices[rIdx].isWithinMeters(p.latitude, p.longitude, crossingThresholdMeters)) {
                            bits = bits or (1L shl rIdx)
                        }
                    }
                    return bits
                }

                val tapMask = membershipBitsAt(tapIdx)
                for (i in tapIdx - 1 downTo 0) {
                    if (membershipBitsAt(i) != tapMask) {
                        startIdx = if (tapMask == 0L) i else (i + 1).coerceAtMost(tapIdx)
                        break
                    }
                }
                for (i in tapIdx + 1..pts.lastIndex) {
                    if (membershipBitsAt(i) != tapMask) {
                        endIdx = if (tapMask == 0L) i else (i - 1).coerceAtLeast(tapIdx)
                        break
                    }
                }
            } else {
                fun membershipAt(idx: Int): BitSet {
                    val p = pts[idx]
                    val mask = BitSet(otherIndices.size)
                    for (rIdx in otherIndices.indices) {
                        if (otherIndices[rIdx].isWithinMeters(p.latitude, p.longitude, crossingThresholdMeters)) {
                            mask.set(rIdx)
                        }
                    }
                    return mask
                }

                val tapMask = membershipAt(tapIdx)
                for (i in tapIdx - 1 downTo 0) {
                    if (membershipAt(i) != tapMask) {
                        startIdx = if (tapMask.isEmpty) i else (i + 1).coerceAtMost(tapIdx)
                        break
                    }
                }
                for (i in tapIdx + 1..pts.lastIndex) {
                    if (membershipAt(i) != tapMask) {
                        endIdx = if (tapMask.isEmpty) i else (i - 1).coerceAtLeast(tapIdx)
                        break
                    }
                }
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
        val clickedFallbackTerrain = RouteTerrainClassifier.defaultTerrainForProfile(
            RoutingProfile.fromCode(clickedRoute.profileCode)
        )
        val clickedEdgeTerrains = expandEdgeTerrains(pts, clickedRoute.terrainSegments, clickedFallbackTerrain)
        val pieceEdgeTerrains = clickedEdgeTerrains.copyOfRange(startIdx, endIdx)
        val (pieceTerrainSegments, _) = buildSegmentsFromEdgeTerrains(piecePoints, pieceEdgeTerrains)
        val sourceLabel = clickedRoute.localizedOptionLabel(langCode)
            .ifBlank { clickedRoute.name }
            .ifBlank { clickedRoute.profileCode }

        return PuzzlePiece(
            id = "piece_${clickedRoute.routeId}_${startIdx}_${endIdx}",
            sourceRouteId = clickedRoute.routeId,
            sourceLabel = sourceLabel,
            points = piecePoints,
            startPoint = piecePoints.first(),
            endPoint = piecePoints.last(),
            distanceMeters = distMeters,
            terrainSegments = pieceTerrainSegments
        )
    }

    fun applyPiece(state: PuzzleState, piece: PuzzlePiece, langCode: String = "en"): PuzzleState {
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
        val reversePiece = baseStartIdx > baseEndIdx
        val orderedPiecePoints = if (reversePiece) {
            piece.points.reversed()
        } else {
            piece.points
        }

        val profile = RoutingProfile.fromCode(state.composedRoute.profileCode)
        val baseFallbackTerrain = RouteTerrainClassifier.defaultTerrainForProfile(profile)
        val baseEdgeTerrains = expandEdgeTerrains(basePts, state.composedRoute.terrainSegments, baseFallbackTerrain)

        val pieceSourceRoute = state.sourceRoutes.firstOrNull { it.routeId == piece.sourceRouteId }
        val pieceFallbackTerrain = if (pieceSourceRoute != null) {
            RouteTerrainClassifier.defaultTerrainForProfile(RoutingProfile.fromCode(pieceSourceRoute.profileCode))
        } else {
            baseFallbackTerrain
        }
        val rawPieceEdges = expandEdgeTerrains(piece.points, piece.terrainSegments, pieceFallbackTerrain)
        if (reversePiece) {
            rawPieceEdges.reverse()
        }

        val rawMerged = ArrayList<RoutePoint>(
            spliceStart + orderedPiecePoints.size + (basePts.size - spliceEnd)
        )
        val rawMergedEdges = ArrayList<RouteTerrainType>(
            (spliceStart + orderedPiecePoints.size + (basePts.size - spliceEnd)).coerceAtLeast(1)
        )

        if (spliceStart > 0) {
            rawMerged.addAll(basePts.subList(0, spliceStart))
            for (i in 0 until spliceStart - 1) {
                rawMergedEdges.add(baseEdgeTerrains[i])
            }
            rawMergedEdges.add(baseEdgeTerrains[(spliceStart - 1).coerceIn(0, baseEdgeTerrains.lastIndex)])
        }

        rawMerged.addAll(orderedPiecePoints)
        for (edge in rawPieceEdges) {
            rawMergedEdges.add(edge)
        }

        if (spliceEnd + 1 < basePts.size) {
            rawMergedEdges.add(baseEdgeTerrains[spliceEnd.coerceIn(0, baseEdgeTerrains.lastIndex)])
            rawMerged.addAll(basePts.subList(spliceEnd + 1, basePts.size))
            for (i in (spliceEnd + 1) until baseEdgeTerrains.size) {
                rawMergedEdges.add(baseEdgeTerrains[i])
            }
        }

        val (newPoints, alignedEdgeTerrains) = deduplicateConsecutivePointsWithTerrain(rawMerged, rawMergedEdges)
        if (newPoints.size < 2) return state

        val prevDist = state.composedRoute.distanceMeters
        val newDistance = computePolylineDistanceMeters(newPoints)
        val (newTerrainSegments, newTerrainBreakdown) = buildSegmentsFromEdgeTerrains(newPoints, alignedEdgeTerrains)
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
            optionLabelTh = USER_DEFINED_LABEL_TH,
            points = newPoints,
            distanceMeters = newDistance,
            durationSeconds = newDuration,
            elevationGainMeters = newElevationGain,
            encodedPolyline = PolylineCodec.encode(newPoints),
            instructions = BrouterRoutingEngine.buildGeometryInstructions(newPoints, langCode),
            terrainSegments = newTerrainSegments,
            terrainBreakdown = newTerrainBreakdown,
            curveCount = newCurves
        )
        return state.copy(
            pieces = state.pieces + piece,
            composedRoute = updatedRoute
        )
    }

    fun undoLastPiece(state: PuzzleState, langCode: String = "en"): PuzzleState {
        if (state.pieces.isEmpty()) return state
        val remaining = state.pieces.dropLast(1)
        var rebuilt = startSession(state.baseRoute, state.sourceRoutes)
        for (piece in remaining) {
            rebuilt = applyPiece(rebuilt, piece, langCode)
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

    private fun expandEdgeTerrains(
        points: List<RoutePoint>,
        segments: List<RouteTerrainSegment>,
        fallbackTerrain: RouteTerrainType
    ): Array<RouteTerrainType> {
        val edgeCount = (points.size - 1).coerceAtLeast(0)
        val edges = Array(edgeCount) { fallbackTerrain }
        if (edgeCount == 0 || segments.isEmpty()) return edges
        for (seg in segments) {
            val s = seg.startPointIndex.coerceIn(0, edgeCount)
            val e = seg.endPointIndex.coerceIn(0, edgeCount)
            for (i in s until e) {
                edges[i] = seg.terrain
            }
        }
        return edges
    }

    private fun buildSegmentsFromEdgeTerrains(
        points: List<RoutePoint>,
        edgeTerrains: Array<RouteTerrainType>
    ): Pair<List<RouteTerrainSegment>, TerrainBreakdown> {
        if (points.size < 2 || edgeTerrains.isEmpty()) {
            return emptyList<RouteTerrainSegment>() to TerrainBreakdown()
        }
        val limit = minOf(points.size - 1, edgeTerrains.size)
        val merged = mutableListOf<RouteTerrainSegment>()
        var runStart = 0
        var runTerrain = edgeTerrains[0]
        var runDist = 0.0
        for (i in 0 until limit) {
            val terrain = edgeTerrains[i]
            val edgeDist = GeoUtils.distanceMeters(
                points[i].latitude,
                points[i].longitude,
                points[i + 1].latitude,
                points[i + 1].longitude
            )
            if (terrain != runTerrain && i > runStart) {
                merged.add(RouteTerrainSegment(runStart, i, runTerrain, runDist))
                runStart = i
                runTerrain = terrain
                runDist = edgeDist
            } else {
                runDist += edgeDist
            }
        }
        merged.add(RouteTerrainSegment(runStart, limit, runTerrain, runDist))
        return merged to RouteTerrainClassifier.summarizeBreakdown(merged)
    }

    private fun deduplicateConsecutivePointsWithTerrain(
        points: List<RoutePoint>,
        edgeTerrains: List<RouteTerrainType>
    ): Pair<List<RoutePoint>, Array<RouteTerrainType>> {
        if (points.size <= 2) {
            val edges = if (points.size == 2) {
                arrayOf(edgeTerrains.firstOrNull() ?: RouteTerrainType.PAVED)
            } else {
                emptyArray()
            }
            return points to edges
        }
        val outPts = ArrayList<RoutePoint>(points.size)
        val outEdges = ArrayList<RouteTerrainType>(points.size)
        outPts.add(points.first())
        for (i in 1 until points.lastIndex) {
            val prev = outPts.last()
            val curr = points[i]
            if (GeoUtils.distanceMeters(prev.latitude, prev.longitude, curr.latitude, curr.longitude) >= 0.5) {
                outPts.add(curr)
                outEdges.add(edgeTerrains.getOrElse(i - 1) { RouteTerrainType.PAVED })
            }
        }
        val last = points.last()
        val prev = outPts.last()
        if (GeoUtils.distanceMeters(prev.latitude, prev.longitude, last.latitude, last.longitude) >= 0.5 || outPts.size == 1) {
            outPts.add(last)
            outEdges.add(edgeTerrains.lastOrNull() ?: RouteTerrainType.PAVED)
        }
        return outPts to outEdges.toTypedArray()
    }

    private class IntBucket {
        var data = IntArray(4)
        var size = 0

        fun addUniqueMonotonic(value: Int) {
            if (size > 0 && data[size - 1] == value) return
            if (size == data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[size++] = value
        }
    }

    /**
     * Grid spatial index over polyline segments so point-to-route proximity checks
     * run in O(1) amortized time instead of scanning all O(M) segments per query.
     */
    private class PolylineSpatialIndex(
        private val points: List<RoutePoint>,
        thresholdMeters: Double
    ) {
        private val minLatPad: Double
        private val maxLatPad: Double
        private val minLonPad: Double
        private val maxLonPad: Double
        private val latStep: Double
        private val lonStep: Double
        private val cells = HashMap<Long, IntBucket>()
        private val longSegments = IntBucket()
        private val valid: Boolean

        init {
            var minLat = Double.POSITIVE_INFINITY
            var maxLat = Double.NEGATIVE_INFINITY
            var minLon = Double.POSITIVE_INFINITY
            var maxLon = Double.NEGATIVE_INFINITY
            var maxAbsLat = 0.0
            for (p in points) {
                if (!p.latitude.isFinite() || !p.longitude.isFinite()) continue
                if (p.latitude < minLat) minLat = p.latitude
                if (p.latitude > maxLat) maxLat = p.latitude
                if (p.longitude < minLon) minLon = p.longitude
                if (p.longitude > maxLon) maxLon = p.longitude
                val absLat = abs(p.latitude)
                if (absLat > maxAbsLat) maxAbsLat = absLat
            }
            valid = minLat.isFinite() && maxLat.isFinite() && minLon.isFinite() && maxLon.isFinite() && points.size >= 2
            val minCosLat = cos(Math.toRadians(maxAbsLat.coerceIn(0.0, 89.0))).coerceAtLeast(0.15)
            val cellMeters = maxOf(thresholdMeters, 250.0)
            latStep = cellMeters / 110_574.0
            lonStep = cellMeters / (111_320.0 * minCosLat)
            val latPad = (thresholdMeters / 110_574.0) + 0.0005
            val lonPad = (thresholdMeters / (111_320.0 * minCosLat)) + 0.0005
            minLatPad = minLat - latPad
            maxLatPad = maxLat + latPad
            minLonPad = minLon - lonPad
            maxLonPad = maxLon + lonPad

            if (valid) {
                for (i in 0 until points.size - 1) {
                    val a = points[i]
                    val b = points[i + 1]
                    if (!a.latitude.isFinite() || !a.longitude.isFinite() || !b.latitude.isFinite() || !b.longitude.isFinite()) {
                        continue
                    }
                    val cy0 = floor(a.latitude / latStep).toInt()
                    val cx0 = floor(a.longitude / lonStep).toInt()
                    val cy1 = floor(b.latitude / latStep).toInt()
                    val cx1 = floor(b.longitude / lonStep).toInt()
                    if (cy0 == cy1 && cx0 == cx1) {
                        addSegmentToCell(cy0, cx0, i)
                        continue
                    }
                    val steps = maxOf(abs(cy1 - cy0), abs(cx1 - cx0))
                    if (steps > 256) {
                        longSegments.addUniqueMonotonic(i)
                        continue
                    }
                    var prevCy = cy0
                    var prevCx = cx0
                    addSegmentToCell(cy0, cx0, i)
                    val dLat = b.latitude - a.latitude
                    val dLon = b.longitude - a.longitude
                    for (s in 1..steps) {
                        val t = s.toDouble() / steps.toDouble()
                        val cy = floor((a.latitude + dLat * t) / latStep).toInt()
                        val cx = floor((a.longitude + dLon * t) / lonStep).toInt()
                        if (cy != prevCy && cx != prevCx) {
                            addSegmentToCell(prevCy, cx, i)
                            addSegmentToCell(cy, prevCx, i)
                        }
                        addSegmentToCell(cy, cx, i)
                        prevCy = cy
                        prevCx = cx
                    }
                }
            }
        }

        private fun addSegmentToCell(cy: Int, cx: Int, segIdx: Int) {
            val key = cellKey(cy, cx)
            val bucket = cells[key] ?: IntBucket().also { cells[key] = it }
            bucket.addUniqueMonotonic(segIdx)
        }

        fun isWithinMeters(lat: Double, lon: Double, thresholdMeters: Double): Boolean {
            if (!valid || !lat.isFinite() || !lon.isFinite()) return false
            if (lat < minLatPad || lat > maxLatPad || lon < minLonPad || lon > maxLonPad) return false

            val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.15)
            val thresholdSq = thresholdMeters * thresholdMeters

            for (k in 0 until longSegments.size) {
                val segIdx = longSegments.data[k]
                if (pointToSegmentDistSqMeters(lat, lon, cosLat, points[segIdx], points[segIdx + 1]) <= thresholdSq) {
                    return true
                }
            }

            val qy = floor(lat / latStep).toInt()
            val qx = floor(lon / lonStep).toInt()
            for (dy in -1..1) {
                for (dx in -1..1) {
                    val bucket = cells[cellKey(qy + dy, qx + dx)] ?: continue
                    val data = bucket.data
                    val count = bucket.size
                    for (k in 0 until count) {
                        val segIdx = data[k]
                        if (pointToSegmentDistSqMeters(lat, lon, cosLat, points[segIdx], points[segIdx + 1]) <= thresholdSq) {
                            return true
                        }
                    }
                }
            }
            return false
        }

        private fun cellKey(cy: Int, cx: Int): Long =
            (cy.toLong() shl 32) or (cx.toLong() and 0xFFFF_FFFFL)

        private fun pointToSegmentDistSqMeters(
            lat: Double,
            lon: Double,
            cosLat: Double,
            a: RoutePoint,
            b: RoutePoint
        ): Double {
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
            val distSq = px * px + py * py
            return if (distSq.isFinite()) distSq else Double.MAX_VALUE
        }
    }
}
