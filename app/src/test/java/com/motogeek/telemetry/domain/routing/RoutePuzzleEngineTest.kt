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
}
