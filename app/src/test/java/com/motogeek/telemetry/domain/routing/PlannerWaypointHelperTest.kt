package com.motogeek.telemetry.domain.routing

import com.motogeek.telemetry.domain.poi.PoiLayerSource
import com.motogeek.telemetry.domain.poi.PoiResultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerWaypointHelperTest {

    private fun wp(
        id: String,
        lat: Double,
        lon: Double,
        name: String = id,
        isShaping: Boolean = false,
        legProfile: String? = null
    ) = RouteWaypoint(
        id = id,
        latitude = lat,
        longitude = lon,
        name = name,
        isShapingPoint = isShaping,
        legProfileCode = legProfile
    )

    private fun poi(
        id: String,
        lat: Double,
        lon: Double,
        name: String,
        category: String = "CAFE"
    ) = PoiResultItem(
        id = id,
        name = name,
        category = category,
        address = "",
        latitude = lat,
        longitude = lon,
        source = PoiLayerSource.OSM_FREE_SEARCH
    )

    @Test
    fun testMoveWaypoint_validAndOutOfBounds() {
        val list = listOf(wp("a", 48.1, 17.1), wp("b", 48.2, 17.2), wp("c", 48.3, 17.3))

        val moved = PlannerWaypointHelper.moveWaypoint(list, 0, 2)
        assertEquals(listOf("b", "c", "a"), moved.map { it.id })

        val movedUp = PlannerWaypointHelper.moveWaypoint(list, 2, 1)
        assertEquals(listOf("a", "c", "b"), movedUp.map { it.id })

        assertEquals(list, PlannerWaypointHelper.moveWaypoint(list, -1, 1))
        assertEquals(list, PlannerWaypointHelper.moveWaypoint(list, 1, 5))
        assertEquals(list, PlannerWaypointHelper.moveWaypoint(list, 1, 1))
    }

    @Test
    fun testInsertWaypointBetween() {
        val start = wp("start", 48.1, 17.1)
        val end = wp("end", 48.3, 17.3)
        val mid = wp("mid", 48.2, 17.2)

        assertEquals(listOf("mid"), PlannerWaypointHelper.insertWaypointBetween(emptyList(), 0, mid).map { it.id })
        assertEquals(
            listOf("start", "mid", "end"),
            PlannerWaypointHelper.insertWaypointBetween(listOf(start, end), 0, mid).map { it.id }
        )
        assertEquals(
            listOf("start", "end", "mid"),
            PlannerWaypointHelper.insertWaypointBetween(listOf(start, end), 99, mid).map { it.id }
        )
        assertEquals(
            listOf("mid", "start", "end"),
            PlannerWaypointHelper.insertWaypointBetween(listOf(start, end), -5, mid).map { it.id }
        )
    }

    @Test
    fun testIsRoundTrip() {
        val a = wp("a", 48.1486, 17.1077)
        val b = wp("b", 48.3000, 17.2000)
        val aNear = wp("a2", 48.1495, 17.1080) // ~100m away
        val far = wp("far", 48.2000, 17.1500)

        assertFalse(PlannerWaypointHelper.isRoundTrip(listOf(a, aNear)))
        assertTrue(PlannerWaypointHelper.isRoundTrip(listOf(a, b, aNear)))
        assertFalse(PlannerWaypointHelper.isRoundTrip(listOf(a, b, far)))
        assertFalse(PlannerWaypointHelper.isRoundTrip(listOf(a, b, aNear), thresholdMeters = 20.0))
    }

    @Test
    fun testReverseWaypointsAndTotalAirDistance() {
        val list = listOf(wp("a", 48.1, 17.1), wp("b", 48.2, 17.2), wp("c", 48.3, 17.3))
        assertEquals(listOf("c", "b", "a"), PlannerWaypointHelper.reverseWaypoints(list).map { it.id })
        assertEquals(listOf(list.first()), PlannerWaypointHelper.reverseWaypoints(listOf(list.first())))

        assertEquals(0.0, PlannerWaypointHelper.totalAirDistanceMeters(listOf(list.first())), 0.01)
        val total = PlannerWaypointHelper.totalAirDistanceMeters(list)
        val reversedTotal = PlannerWaypointHelper.totalAirDistanceMeters(PlannerWaypointHelper.reverseWaypoints(list))
        assertTrue(total > 20_000.0)
        assertEquals(total, reversedTotal, 1.0)
    }

    @Test
    fun testOptimizeWaypointOrder_openAndFixedEndAndRoundTrip() {
        // Scrambled line along longitude: 17.0 -> 17.4 -> 17.1 -> 17.3 -> 17.2
        val openList = listOf(
            wp("s", 48.1, 17.0),
            wp("p4", 48.1, 17.4),
            wp("p1", 48.1, 17.1),
            wp("p3", 48.1, 17.3),
            wp("p2", 48.1, 17.2)
        )
        val openOpt = PlannerWaypointHelper.optimizeWaypointOrder(openList, keepEndFixed = false)
        assertEquals("s", openOpt.first().id)
        assertEquals(listOf("s", "p1", "p2", "p3", "p4"), openOpt.map { it.id })
        assertTrue(
            PlannerWaypointHelper.totalAirDistanceMeters(openOpt) <
                PlannerWaypointHelper.totalAirDistanceMeters(openList)
        )

        // Fixed end keeps last waypoint anchored
        val fixedEndOpt = PlannerWaypointHelper.optimizeWaypointOrder(openList, keepEndFixed = true)
        assertEquals("s", fixedEndOpt.first().id)
        assertEquals("p2", fixedEndOpt.last().id)

        // Round trip (>= 4 stops) locks start and end automatically
        val loop = listOf(
            wp("start", 48.10, 17.10),
            wp("north", 48.30, 17.20),
            wp("south", 48.00, 17.20),
            wp("east", 48.15, 17.35),
            wp("endLoop", 48.1005, 17.1005)
        )
        val loopOpt = PlannerWaypointHelper.optimizeWaypointOrder(loop, keepEndFixed = false)
        assertEquals("start", loopOpt.first().id)
        assertEquals("endLoop", loopOpt.last().id)
        assertTrue(
            PlannerWaypointHelper.totalAirDistanceMeters(loopOpt) <=
                PlannerWaypointHelper.totalAirDistanceMeters(loop)
        )
    }

    @Test
    fun testPickBestNearbyPoi_prioritizesCategoryAndRespectsRadiusAndName() {
        val lat = 48.1486
        val lon = 17.1077
        val candidates = listOf(
            poi("unnamed", lat, lon, "", category = "VIEWPOINT"),
            poi("too_far", 48.1600, 17.1077, "Far Cafe", category = "CAFE"),
            poi("parking_close", lat + 0.0002, lon, "City Parking", category = "PARKING"),
            poi("viewpoint_near", lat + 0.0010, lon, "Castle Viewpoint", category = "VIEWPOINT"),
            poi("cafe_farther", lat + 0.0020, lon, "Biker Cafe", category = "CAFE")
        )

        val best = PlannerWaypointHelper.pickBestNearbyPoi(lat, lon, candidates, maxRadiusMeters = 350.0)
        assertNotNull(best)
        assertEquals("viewpoint_near", best?.id)

        assertNull(PlannerWaypointHelper.pickBestNearbyPoi(lat, lon, candidates, maxRadiusMeters = 10.0))
        assertNull(PlannerWaypointHelper.pickBestNearbyPoi(Double.NaN, lon, candidates))
    }

    @Test
    fun testFormatPlaceLabel() {
        assertNull(PlannerWaypointHelper.formatPlaceLabel(null))
        assertNull(PlannerWaypointHelper.formatPlaceLabel("   "))
        assertNull(PlannerWaypointHelper.formatPlaceLabel("811 01"))

        assertEquals(
            "Hlavná 12, Pezinok",
            PlannerWaypointHelper.formatPlaceLabel("Hlavná 12, 902 01 Pezinok, Slovakia")
        )
        assertEquals(
            "Pezinská Baba, Pernek",
            PlannerWaypointHelper.formatPlaceLabel("Pezinská Baba, Pernek, Pezinská Baba, Slovensko")
        )
        val truncated = PlannerWaypointHelper.formatPlaceLabel(
            "Very Long Scenic Mountain Pass Road Name, Upper Tatras Region",
            maxLength = 25
        )
        assertNotNull(truncated)
        assertTrue(truncated!!.length <= 25)
        assertTrue(truncated.endsWith("..."))
    }

    @Test
    fun testComputeBetweenSearchArea() {
        val from = wp("from", 48.10, 17.10)
        val to = wp("to", 48.30, 17.30)
        val (midLat, midLon, radius) = PlannerWaypointHelper.computeBetweenSearchArea(from, to)
        assertEquals(48.20, midLat, 1e-6)
        assertEquals(17.20, midLon, 1e-6)
        val directDist = GeoUtils.distanceMeters(from.latitude, from.longitude, to.latitude, to.longitude)
        assertEquals((directDist * 0.65).toInt().coerceIn(2_500, 35_000), radius)

        // Clamp lower & upper bounds
        val veryClose = PlannerWaypointHelper.computeBetweenSearchArea(
            wp("a", 48.1000, 17.1000),
            wp("b", 48.1005, 17.1005)
        )
        assertEquals(2_500, veryClose.third)

        val veryFar = PlannerWaypointHelper.computeBetweenSearchArea(
            wp("a", 48.10, 17.10),
            wp("b", 49.50, 19.50)
        )
        assertEquals(35_000, veryFar.third)
    }

    @Test
    fun testExtractLegPolyline() {
        val routePoints = listOf(
            RoutePoint(48.10, 17.10),
            RoutePoint(48.15, 17.15),
            RoutePoint(48.20, 17.20),
            RoutePoint(48.25, 17.25),
            RoutePoint(48.30, 17.30)
        )
        val leg = PlannerWaypointHelper.extractLegPolyline(
            routePoints = routePoints,
            from = wp("from", 48.151, 17.149),
            to = wp("to", 48.249, 17.251)
        )
        assertEquals(3, leg.size)
        assertEquals(48.15, leg.first().latitude, 1e-6)
        assertEquals(48.25, leg.last().latitude, 1e-6)

        assertTrue(
            PlannerWaypointHelper.extractLegPolyline(
                listOf(RoutePoint(48.1, 17.1)),
                wp("a", 48.1, 17.1),
                wp("b", 48.2, 17.2)
            ).isEmpty()
        )
    }

    @Test
    fun testRankPoisBetween_detourProgressDedupAndLimit() {
        val from = wp("from", 48.10, 17.10)
        val to = wp("to", 48.30, 17.10) // ~22.2 km north
        val legPolyline = listOf(
            RoutePoint(48.10, 17.10),
            RoutePoint(48.20, 17.10),
            RoutePoint(48.30, 17.10)
        )

        val candidates = listOf(
            poi("on_line_mid", 48.20, 17.10, "Midpoint Cafe", "CAFE"),
            poi("dup_close", 48.2001, 17.1001, "Duplicate Cafe", "CAFE"), // < 35m from on_line_mid
            poi("slight_detour", 48.20, 17.12, "Slight Detour", "VIEWPOINT"),
            poi("huge_detour", 48.20, 18.00, "Too Far Away", "SIGHTS") // > maxDetour (~30km)
        )

        val ranked = PlannerWaypointHelper.rankPoisBetween(
            from = from,
            to = to,
            candidates = candidates,
            legPolyline = legPolyline,
            limit = 25
        )
        assertEquals(2, ranked.size)
        assertEquals("on_line_mid", ranked[0].poi.id)
        assertEquals(0.5, ranked[0].progressFraction, 0.05)
        assertEquals("slight_detour", ranked[1].poi.id)
        assertTrue(ranked[1].detourMeters > ranked[0].detourMeters)

        // Without legPolyline (direct beeline mode) + limit = 1
        val rankedDirect = PlannerWaypointHelper.rankPoisBetween(
            from = from,
            to = to,
            candidates = candidates,
            legPolyline = emptyList(),
            limit = 1
        )
        assertEquals(1, rankedDirect.size)
        assertEquals("on_line_mid", rankedDirect[0].poi.id)
    }

    @Test
    fun testBuildDraftRoute() {
        val wps = listOf(
            wp("w1", 48.1486, 17.1077, "Bratislava", legProfile = RoutingProfile.MOTO_TWISTY.code),
            wp("w2", 48.2880, 17.2690, "Pezinok", legProfile = RoutingProfile.MOTO_FAST.code)
        )
        val draft = PlannerWaypointHelper.buildDraftRoute(
            routeId = "draft_1",
            name = "",
            profileCode = RoutingProfile.MOTO_TWISTY.code,
            waypoints = wps
        )
        assertEquals("draft_1", draft.routeId)
        assertEquals("Bratislava -> Pezinok", draft.name)
        assertTrue(draft.isDirectBeeline)
        assertEquals(2, draft.points.size)
        assertEquals(1, draft.legs.size)
        assertEquals(RoutingProfile.MOTO_FAST.code, draft.legs[0].profileCode)
        assertTrue(draft.encodedPolyline.isNotBlank())
        assertEquals(PlannerWaypointHelper.totalAirDistanceMeters(wps), draft.distanceMeters, 1.0)
        assertTrue(draft.durationSeconds > 0L)
    }
}
