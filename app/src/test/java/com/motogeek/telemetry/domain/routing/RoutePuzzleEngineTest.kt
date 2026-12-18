package com.motogeek.telemetry.domain.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePuzzleEngineTest {

    private fun route(
        id: String,
        points: List<RoutePoint>,
        labelEn: String = id,
        durationSeconds: Long = 1_000L,
        elevationGainMeters: Double = 100.0
    ): ComputedRoute {
        var dist = 0.0
        for (i in 1 until points.size) {
            dist += GeoUtils.distanceMeters(
                points[i - 1].latitude,
                points[i - 1].longitude,
                points[i].latitude,
                points[i].longitude
            )
        }
        val (segs, breakdown) = RouteTerrainClassifier.buildFallbackSegments(points, RoutingProfile.MOTO_TWISTY)
        return ComputedRoute(
            routeId = id,
            name = "Planned Route",
            profileCode = RoutingProfile.MOTO_TWISTY.code,
            waypoints = listOf(
                RouteWaypoint("a", points.first().latitude, points.first().longitude, "Start"),
                RouteWaypoint("b", points.last().latitude, points.last().longitude, "End")
            ),
            points = points,
            distanceMeters = dist,
            durationSeconds = durationSeconds,
            elevationGainMeters = elevationGainMeters,
            encodedPolyline = PolylineCodec.encode(points),
            terrainSegments = segs,
            terrainBreakdown = breakdown,
            optionLabelEn = labelEn,
            optionLabelSk = labelEn,
            styleCode = "CURVY"
        )
    }

    private fun baseAndBranchRoutes(): Pair<ComputedRoute, ComputedRoute> {
        val basePts = listOf(
            RoutePoint(48.1000, 17.0000, 150.0),
            RoutePoint(48.1000, 17.0100, 160.0),
            RoutePoint(48.1000, 17.0200, 170.0),
            RoutePoint(48.1000, 17.0300, 180.0),
            RoutePoint(48.1000, 17.0400, 190.0),
            RoutePoint(48.1000, 17.0500, 185.0),
            RoutePoint(48.1000, 17.0600, 180.0),
            RoutePoint(48.1000, 17.0700, 175.0),
            RoutePoint(48.1000, 17.0800, 170.0)
        )
        val altPts = listOf(
            RoutePoint(48.1000, 17.0000, 150.0),
            RoutePoint(48.1000, 17.0100, 160.0),
            RoutePoint(48.1000, 17.0200, 170.0), // crossing start
            RoutePoint(48.1120, 17.0300, 260.0), // northern loop branch
            RoutePoint(48.1140, 17.0400, 310.0),
            RoutePoint(48.1120, 17.0500, 250.0),
            RoutePoint(48.1000, 17.0600, 180.0), // crossing end
            RoutePoint(48.1000, 17.0700, 175.0),
            RoutePoint(48.1000, 17.0800, 170.0)
        )
        return route("base", basePts, "Fastest") to route("alt", altPts, "Curvy Road")
    }

    @Test
    fun startSessionClonesBaseWithUserDefinedMetadata() {
        val (base, alt) = baseAndBranchRoutes()
        val state = RoutePuzzleEngine.startSession(base, listOf(base, alt))

        assertEquals("puzzle_user_defined", state.composedRoute.routeId)
        assertEquals("USER_DEFINED", state.composedRoute.styleCode)
        assertEquals("User Defined", state.composedRoute.optionLabelEn)
        assertEquals("Vlastná (Puzzle)", state.composedRoute.optionLabelSk)
        assertTrue(state.pieces.isEmpty())
        assertEquals(base.points, state.composedRoute.points)
    }

    @Test
    fun extractPieceAtTapIsolatesBranchBetweenCrossings() {
        val (base, alt) = baseAndBranchRoutes()
        val piece = RoutePuzzleEngine.extractPieceAtTap(
            clickedRoute = alt,
            referenceRoutes = listOf(base, alt),
            tapLat = 48.1140,
            tapLon = 17.0400,
            crossingThresholdMeters = 90.0
        )

        assertNotNull(piece)
        piece!!
        assertEquals("alt", piece.sourceRouteId)
        assertEquals("Curvy Road", piece.sourceLabel)
        // Should start at crossing (48.1000, 17.0200) and end at (48.1000, 17.0600), length 5 points
        assertEquals(5, piece.points.size)
        assertEquals(48.1000, piece.startPoint.latitude, 1e-5)
        assertEquals(17.0200, piece.startPoint.longitude, 1e-5)
        assertEquals(48.1000, piece.endPoint.latitude, 1e-5)
        assertEquals(17.0600, piece.endPoint.longitude, 1e-5)
        assertTrue(piece.distanceMeters > 3_000.0)
    }

    @Test
    fun extractPieceAtTapHandlesSharedCorridorAndEmptyReferenceRoutes() {
        val (base, alt) = baseAndBranchRoutes()
        // Tap on shared start corridor of alt (indices 0..2)
        val sharedPiece = RoutePuzzleEngine.extractPieceAtTap(
            clickedRoute = alt,
            referenceRoutes = listOf(base, alt),
            tapLat = 48.1000,
            tapLon = 17.0100,
            crossingThresholdMeters = 90.0
        )
        assertNotNull(sharedPiece)
        assertEquals(3, sharedPiece!!.points.size)

        // No reference routes -> whole route is one piece
        val fullPiece = RoutePuzzleEngine.extractPieceAtTap(
            clickedRoute = alt,
            referenceRoutes = emptyList(),
            tapLat = 48.1140,
            tapLon = 17.0400
        )
        assertNotNull(fullPiece)
        assertEquals(alt.points.size, fullPiece!!.points.size)

        // Invalid input returns null
        assertNull(
            RoutePuzzleEngine.extractPieceAtTap(
                clickedRoute = alt.copy(points = emptyList()),
                referenceRoutes = listOf(base),
                tapLat = 48.1,
                tapLon = 17.0
            )
        )
        assertNull(
            RoutePuzzleEngine.extractPieceAtTap(
                clickedRoute = alt,
                referenceRoutes = listOf(base),
                tapLat = Double.NaN,
                tapLon = 17.0
            )
        )
    }

    @Test
    fun applyPieceSplicesUpdatesMetricsAndRejectsDuplicates() {
        val (base, alt) = baseAndBranchRoutes()
        val session = RoutePuzzleEngine.startSession(base, listOf(base, alt))
        val piece = RoutePuzzleEngine.extractPieceAtTap(
            clickedRoute = alt,
            referenceRoutes = listOf(base, alt),
            tapLat = 48.1140,
            tapLon = 17.0400
        )!!

        val applied = RoutePuzzleEngine.applyPiece(session, piece)
        assertEquals(1, applied.pieces.size)
        assertEquals("puzzle_user_defined", applied.composedRoute.routeId)
        assertEquals("USER_DEFINED", applied.composedRoute.styleCode)
        assertTrue(applied.composedRoute.points.any { kotlin.math.abs(it.latitude - 48.1140) < 1e-5 })
        assertTrue(applied.composedRoute.distanceMeters > base.distanceMeters)
        assertTrue(applied.composedRoute.durationSeconds > base.durationSeconds)
        assertTrue(applied.composedRoute.elevationGainMeters > base.elevationGainMeters)
        assertTrue(applied.composedRoute.instructions.isNotEmpty())
        assertEquals("DEPART", applied.composedRoute.instructions.first().turnType)
        assertEquals("ARRIVE", applied.composedRoute.instructions.last().turnType)
        assertTrue(applied.composedRoute.terrainSegments.isNotEmpty())
        assertEquals(
            applied.composedRoute.points.size,
            PolylineCodec.decode(applied.composedRoute.encodedPolyline).size
        )

        // Duplicate piece should be ignored
        val duplicateAttempt = RoutePuzzleEngine.applyPiece(applied, piece)
        assertSame(applied, duplicateAttempt)
    }

    @Test
    fun applyPieceReversesPointsWhenStartIsAfterEndOnBaseRoute() {
        val (base, _) = baseAndBranchRoutes()
        val session = RoutePuzzleEngine.startSession(base, listOf(base))
        // Piece ordered from lon 17.0600 -> 17.0200 (reverse of base)
        val reversedPiece = PuzzlePiece(
            id = "rev_piece",
            sourceRouteId = "alt_rev",
            sourceLabel = "Reversed Branch",
            points = listOf(
                RoutePoint(48.1000, 17.0600, 180.0),
                RoutePoint(48.1150, 17.0400, 300.0),
                RoutePoint(48.1000, 17.0200, 170.0)
            ),
            startPoint = RoutePoint(48.1000, 17.0600, 180.0),
            endPoint = RoutePoint(48.1000, 17.0200, 170.0),
            distanceMeters = 5_000.0
        )

        val applied = RoutePuzzleEngine.applyPiece(session, reversedPiece)
        val lons = applied.composedRoute.points.map { it.longitude }
        // Longitudes should remain monotonically increasing from 17.00 to 17.08
        for (i in 1 until lons.size) {
            assertTrue("Expected monotonic lon at $i: ${lons[i - 1]} -> ${lons[i]}", lons[i] >= lons[i - 1])
        }
    }

    @Test
    fun undoLastPieceAndResetRestorePriorStates() {
        val (base, alt) = baseAndBranchRoutes()
        val alt2Pts = listOf(
            RoutePoint(48.1000, 17.0600, 180.0),
            RoutePoint(48.0920, 17.0700, 210.0),
            RoutePoint(48.1000, 17.0800, 170.0)
        )
        val alt2 = route("alt2", alt2Pts, "Scenic")
        val session = RoutePuzzleEngine.startSession(base, listOf(base, alt, alt2))

        val piece1 = RoutePuzzleEngine.extractPieceAtTap(alt, listOf(base, alt, alt2), 48.1140, 17.0400)!!
        val piece2 = RoutePuzzleEngine.extractPieceAtTap(alt2, listOf(base, alt, alt2), 48.0920, 17.0700)!!

        val afterOne = RoutePuzzleEngine.applyPiece(session, piece1)
        val afterTwo = RoutePuzzleEngine.applyPiece(afterOne, piece2)
        assertEquals(2, afterTwo.pieces.size)

        val afterUndo = RoutePuzzleEngine.undoLastPiece(afterTwo)
        assertEquals(1, afterUndo.pieces.size)
        assertEquals(afterOne.composedRoute.points, afterUndo.composedRoute.points)
        assertEquals(afterOne.composedRoute.distanceMeters, afterUndo.composedRoute.distanceMeters, 1e-3)

        val afterReset = RoutePuzzleEngine.reset(afterTwo)
        assertTrue(afterReset.pieces.isEmpty())
        assertEquals(base.points, afterReset.composedRoute.points)
    }

    @Test
    fun findNearestRouteAtTapPrefersAlternativeOverSelectedWhenBothInRange() {
        val (base, alt) = baseAndBranchRoutes()
        // Tap very close to shared corridor (48.1000, 17.0100) where BOTH base and alt pass
        val hit = RoutePuzzleEngine.findNearestRouteAtTap(
            routes = listOf(base, alt),
            preferredExcludeRouteId = "base",
            tapLat = 48.1002,
            tapLon = 17.0100,
            maxDistanceMeters = 100.0
        )
        assertEquals("alt", hit?.routeId)

        // Tap on base-only section (48.1000, 17.0400) far from alt (48.1140)
        val selectedFallback = RoutePuzzleEngine.findNearestRouteAtTap(
            routes = listOf(base, alt),
            preferredExcludeRouteId = "base",
            tapLat = 48.1002,
            tapLon = 17.0400,
            maxDistanceMeters = 100.0
        )
        assertEquals("base", selectedFallback?.routeId)

        // Tap too far away returns null
        val miss = RoutePuzzleEngine.findNearestRouteAtTap(
            routes = listOf(base, alt),
            preferredExcludeRouteId = "base",
            tapLat = 48.2000,
            tapLon = 17.0400,
            maxDistanceMeters = 100.0
        )
        assertNull(miss)
    }

    @Test
    fun dense130KmRoutesExtractAndApplyPieceUnder1500Ms() {
        val pointCount = 9_000
        val startLat = 48.1000
        val startLon = 17.0000
        val totalLonSpan = 1.75 // ~130.1 km at 48.1 deg latitude
        val lonStep = totalLonSpan / (pointCount - 1)
        val branchStartIdx = 3_000
        val branchEndIdx = 6_000

        val basePts = ArrayList<RoutePoint>(pointCount)
        val northPts = ArrayList<RoutePoint>(pointCount)
        val southPts = ArrayList<RoutePoint>(pointCount)

        for (i in 0 until pointCount) {
            val lon = startLon + i * lonStep
            basePts.add(RoutePoint(startLat, lon, 150.0))

            if (i in branchStartIdx..branchEndIdx) {
                val t = (i - branchStartIdx).toDouble() / (branchEndIdx - branchStartIdx).toDouble()
                val latOffset = 0.04 * kotlin.math.sin(Math.PI * t)
                val elevOffset = 200.0 * kotlin.math.sin(Math.PI * t)
                northPts.add(RoutePoint(startLat + latOffset, lon, 150.0 + elevOffset))
                southPts.add(RoutePoint(startLat - latOffset, lon, 150.0 + elevOffset * 0.5))
            } else {
                northPts.add(RoutePoint(startLat, lon, 150.0))
                southPts.add(RoutePoint(startLat, lon, 150.0))
            }
        }

        val base = route("dense_base", basePts, "Fastest")
        val northAlt = route("dense_north", northPts, "North Twisties")
        val southAlt = route("dense_south", southPts, "South Scenic")

        assertTrue("Expected ~130 km base route, got ${base.distanceMeters}", base.distanceMeters in 125_000.0..135_000.0)
        assertTrue("Expected ~130 km north route, got ${northAlt.distanceMeters}", northAlt.distanceMeters in 125_000.0..135_000.0)
        assertTrue("Expected ~130 km south route, got ${southAlt.distanceMeters}", southAlt.distanceMeters in 125_000.0..135_000.0)

        val references = listOf(base, northAlt, southAlt)
        val tapIdx = (branchStartIdx + branchEndIdx) / 2
        val tapPoint = northPts[tapIdx]

        val startNanos = System.nanoTime()
        val session = RoutePuzzleEngine.startSession(base, references)
        val piece = RoutePuzzleEngine.extractPieceAtTap(
            clickedRoute = northAlt,
            referenceRoutes = references,
            tapLat = tapPoint.latitude,
            tapLon = tapPoint.longitude,
            crossingThresholdMeters = 90.0
        )
        assertNotNull(piece)
        piece!!
        val applied = RoutePuzzleEngine.applyPiece(session, piece)
        val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L

        assertTrue("Expected dense puzzle extract+apply < 1500 ms, took $elapsedMs ms", elapsedMs < 1_500L)

        // Piece must isolate only the divergent middle branch, not the whole ~130 km route
        assertTrue("Piece points (${piece.points.size}) should be much smaller than full route ($pointCount)", piece.points.size in 2_500..3_500)
        assertTrue("Piece distance (${piece.distanceMeters}) should be divergent branch only", piece.distanceMeters in 35_000.0..55_000.0)
        assertTrue(piece.startPoint.longitude > startLon + 0.5)
        assertTrue(piece.endPoint.longitude < startLon + totalLonSpan - 0.5)

        // Clean splice into composed route
        assertEquals(1, applied.pieces.size)
        assertEquals(basePts.first(), applied.composedRoute.points.first())
        assertEquals(basePts.last(), applied.composedRoute.points.last())
        assertTrue(applied.composedRoute.points.any { kotlin.math.abs(it.latitude - tapPoint.latitude) < 1e-5 })
        assertTrue(applied.composedRoute.distanceMeters > base.distanceMeters)
        val lons = applied.composedRoute.points.map { it.longitude }
        for (i in 1 until lons.size) {
            assertTrue("Expected monotonic longitude at $i: ${lons[i - 1]} -> ${lons[i]}", lons[i] >= lons[i - 1])
        }
    }

    private fun routeWithTerrain(
        id: String,
        points: List<RoutePoint>,
        profile: RoutingProfile,
        segmentSpecs: List<Triple<Int, Int, RouteTerrainType>>,
        labelEn: String = id
    ): ComputedRoute {
        var totalDist = 0.0
        val segments = segmentSpecs.map { (startIdx, endIdx, terrain) ->
            var segDist = 0.0
            for (i in startIdx + 1..endIdx) {
                segDist += GeoUtils.distanceMeters(
                    points[i - 1].latitude,
                    points[i - 1].longitude,
                    points[i].latitude,
                    points[i].longitude
                )
            }
            totalDist += segDist
            RouteTerrainSegment(startIdx, endIdx, terrain, segDist)
        }
        val breakdown = RouteTerrainClassifier.summarizeBreakdown(segments)
        return ComputedRoute(
            routeId = id,
            name = labelEn,
            profileCode = profile.code,
            waypoints = listOf(
                RouteWaypoint("a", points.first().latitude, points.first().longitude, "Start"),
                RouteWaypoint("b", points.last().latitude, points.last().longitude, "End")
            ),
            points = points,
            distanceMeters = totalDist,
            durationSeconds = 1_000L,
            elevationGainMeters = 100.0,
            encodedPolyline = PolylineCodec.encode(points),
            terrainSegments = segments,
            terrainBreakdown = breakdown,
            optionLabelEn = labelEn,
            optionLabelSk = labelEn,
            styleCode = "ENDURO"
        )
    }

    @Test
    fun applyPiecePreservesMixedTerrainOnOffroadEnduroRouteAndUndo() {
        val (plainBase, plainAlt) = baseAndBranchRoutes()
        val base = routeWithTerrain(
            id = "enduro_base",
            points = plainBase.points,
            profile = RoutingProfile.OFFROAD_ENDURO,
            segmentSpecs = listOf(
                Triple(0, 1, RouteTerrainType.ROAD),
                Triple(1, 2, RouteTerrainType.PAVED),
                Triple(2, 6, RouteTerrainType.UNPAVED),
                Triple(6, 7, RouteTerrainType.ENDURO),
                Triple(7, 8, RouteTerrainType.ROAD)
            ),
            labelEn = "Enduro Base"
        )
        val alt = routeWithTerrain(
            id = "enduro_alt",
            points = plainAlt.points,
            profile = RoutingProfile.OFFROAD_ENDURO,
            segmentSpecs = listOf(
                Triple(0, 1, RouteTerrainType.ROAD),
                Triple(1, 2, RouteTerrainType.PAVED),
                Triple(2, 4, RouteTerrainType.ENDURO),
                Triple(4, 5, RouteTerrainType.PAVED),
                Triple(5, 6, RouteTerrainType.UNPAVED),
                Triple(6, 7, RouteTerrainType.ENDURO),
                Triple(7, 8, RouteTerrainType.ROAD)
            ),
            labelEn = "Mixed Branch"
        )
        val alt2Pts = listOf(
            RoutePoint(48.1000, 17.0600, 180.0),
            RoutePoint(48.0920, 17.0700, 210.0),
            RoutePoint(48.1000, 17.0800, 170.0)
        )
        val alt2 = routeWithTerrain(
            id = "enduro_alt2",
            points = alt2Pts,
            profile = RoutingProfile.OFFROAD_ENDURO,
            segmentSpecs = listOf(
                Triple(0, 1, RouteTerrainType.PAVED),
                Triple(1, 2, RouteTerrainType.UNPAVED)
            ),
            labelEn = "Tail Branch"
        )

        val references = listOf(base, alt, alt2)
        val session = RoutePuzzleEngine.startSession(base, references)
        val piece1 = RoutePuzzleEngine.extractPieceAtTap(alt, references, 48.1140, 17.0400, 90.0)!!
        assertEquals(
            listOf(
                Triple(0, 2, RouteTerrainType.ENDURO),
                Triple(2, 3, RouteTerrainType.PAVED),
                Triple(3, 4, RouteTerrainType.UNPAVED)
            ),
            piece1.terrainSegments.map { Triple(it.startPointIndex, it.endPointIndex, it.terrain) }
        )

        val applied1 = RoutePuzzleEngine.applyPiece(session, piece1)
        assertEquals(
            listOf(
                Triple(0, 1, RouteTerrainType.ROAD),
                Triple(1, 2, RouteTerrainType.PAVED),
                Triple(2, 4, RouteTerrainType.ENDURO),
                Triple(4, 5, RouteTerrainType.PAVED),
                Triple(5, 6, RouteTerrainType.UNPAVED),
                Triple(6, 7, RouteTerrainType.ENDURO),
                Triple(7, 8, RouteTerrainType.ROAD)
            ),
            applied1.composedRoute.terrainSegments.map { Triple(it.startPointIndex, it.endPointIndex, it.terrain) }
        )
        val bd1 = applied1.composedRoute.terrainBreakdown
        assertTrue(bd1.roadMeters > 0.0)
        assertTrue(bd1.pavedMeters > 0.0)
        assertTrue(bd1.unpavedMeters > 0.0)
        assertTrue(bd1.enduroMeters > 0.0)
        assertTrue(bd1.fraction(RouteTerrainType.UNPAVED) < 1.0f)

        val piece2 = RoutePuzzleEngine.extractPieceAtTap(alt2, references, 48.0920, 17.0700, 90.0)!!
        val applied2 = RoutePuzzleEngine.applyPiece(applied1, piece2)
        assertEquals(
            listOf(
                Triple(0, 1, RouteTerrainType.ROAD),
                Triple(1, 2, RouteTerrainType.PAVED),
                Triple(2, 4, RouteTerrainType.ENDURO),
                Triple(4, 5, RouteTerrainType.PAVED),
                Triple(5, 6, RouteTerrainType.UNPAVED),
                Triple(6, 7, RouteTerrainType.PAVED),
                Triple(7, 8, RouteTerrainType.UNPAVED)
            ),
            applied2.composedRoute.terrainSegments.map { Triple(it.startPointIndex, it.endPointIndex, it.terrain) }
        )

        val afterUndo = RoutePuzzleEngine.undoLastPiece(applied2)
        assertEquals(
            applied1.composedRoute.terrainSegments.map { Triple(it.startPointIndex, it.endPointIndex, it.terrain) },
            afterUndo.composedRoute.terrainSegments.map { Triple(it.startPointIndex, it.endPointIndex, it.terrain) }
        )
        assertEquals(applied1.composedRoute.terrainBreakdown.roadMeters, afterUndo.composedRoute.terrainBreakdown.roadMeters, 1e-3)
        assertEquals(applied1.composedRoute.terrainBreakdown.pavedMeters, afterUndo.composedRoute.terrainBreakdown.pavedMeters, 1e-3)
        assertEquals(applied1.composedRoute.terrainBreakdown.unpavedMeters, afterUndo.composedRoute.terrainBreakdown.unpavedMeters, 1e-3)
        assertEquals(applied1.composedRoute.terrainBreakdown.enduroMeters, afterUndo.composedRoute.terrainBreakdown.enduroMeters, 1e-3)
        assertTrue(afterUndo.composedRoute.terrainBreakdown.fraction(RouteTerrainType.UNPAVED) < 1.0f)

        val afterSecondUndo = RoutePuzzleEngine.undoLastPiece(afterUndo)
        assertEquals(
            base.terrainSegments.map { Triple(it.startPointIndex, it.endPointIndex, it.terrain) },
            afterSecondUndo.composedRoute.terrainSegments.map { Triple(it.startPointIndex, it.endPointIndex, it.terrain) }
        )
    }

    @Test
    fun applyReversedPiecePreservesReversedTerrainOnOffroadEnduroRoute() {
        val (plainBase, _) = baseAndBranchRoutes()
        val base = routeWithTerrain(
            id = "enduro_base_rev",
            points = plainBase.points,
            profile = RoutingProfile.OFFROAD_ENDURO,
            segmentSpecs = listOf(
                Triple(0, 1, RouteTerrainType.ROAD),
                Triple(1, 2, RouteTerrainType.PAVED),
                Triple(2, 6, RouteTerrainType.UNPAVED),
                Triple(6, 7, RouteTerrainType.ENDURO),
                Triple(7, 8, RouteTerrainType.PAVED)
            ),
            labelEn = "Enduro Base"
        )
        val reversedPts = listOf(
            RoutePoint(48.1000, 17.0600, 180.0),
            RoutePoint(48.1120, 17.0500, 250.0),
            RoutePoint(48.1140, 17.0400, 310.0),
            RoutePoint(48.1120, 17.0300, 260.0),
            RoutePoint(48.1000, 17.0200, 170.0)
        )
        val reversedAlt = routeWithTerrain(
            id = "enduro_rev_src",
            points = reversedPts,
            profile = RoutingProfile.OFFROAD_ENDURO,
            segmentSpecs = listOf(
                Triple(0, 1, RouteTerrainType.ROAD),
                Triple(1, 2, RouteTerrainType.UNPAVED),
                Triple(2, 3, RouteTerrainType.PAVED),
                Triple(3, 4, RouteTerrainType.ENDURO)
            ),
            labelEn = "Reversed Enduro Branch"
        )
        val reversedPiece = PuzzlePiece(
            id = "rev_terrain_piece",
            sourceRouteId = reversedAlt.routeId,
            sourceLabel = reversedAlt.optionLabelEn,
            points = reversedPts,
            startPoint = reversedPts.first(),
            endPoint = reversedPts.last(),
            distanceMeters = reversedAlt.distanceMeters,
            terrainSegments = reversedAlt.terrainSegments
        )

        val session = RoutePuzzleEngine.startSession(base, listOf(base, reversedAlt))
        val applied = RoutePuzzleEngine.applyPiece(session, reversedPiece)

        assertEquals(
            listOf(
                Triple(0, 1, RouteTerrainType.ROAD),
                Triple(1, 2, RouteTerrainType.PAVED),
                Triple(2, 3, RouteTerrainType.ENDURO),
                Triple(3, 4, RouteTerrainType.PAVED),
                Triple(4, 5, RouteTerrainType.UNPAVED),
                Triple(5, 6, RouteTerrainType.ROAD),
                Triple(6, 7, RouteTerrainType.ENDURO),
                Triple(7, 8, RouteTerrainType.PAVED)
            ),
            applied.composedRoute.terrainSegments.map { Triple(it.startPointIndex, it.endPointIndex, it.terrain) }
        )
        val bd = applied.composedRoute.terrainBreakdown
        assertTrue(bd.roadMeters > 0.0)
        assertTrue(bd.pavedMeters > 0.0)
        assertTrue(bd.unpavedMeters > 0.0)
        assertTrue(bd.enduroMeters > 0.0)
        assertTrue(bd.fraction(RouteTerrainType.UNPAVED) < 1.0f)

        val afterUndo = RoutePuzzleEngine.undoLastPiece(applied)
        assertEquals(
            base.terrainSegments.map { Triple(it.startPointIndex, it.endPointIndex, it.terrain) },
            afterUndo.composedRoute.terrainSegments.map { Triple(it.startPointIndex, it.endPointIndex, it.terrain) }
        )
    }
}
