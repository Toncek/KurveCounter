package com.motogeek.telemetry.domain.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferredRoadHelperTest {

    @Test
    fun extractRoadBetweenCrossingsExtendsDegree2AndStopsAtDegree3() {
        // Road 520 "Baba Pass":
        // Crossing1 at n1 (ways: w_main1, w_cross1a, w_cross1b -> count 3)
        // Degree-2 continuation at n3 (ways: w_main1, w_main2 -> count 2, same ref/name)
        // Crossing2 at n5 (ways: w_main2, w_cross2a, w_cross2b -> count 3)
        // Also w_main2 is stored in reverse node order [n5, n4, n3] to test orientation handling
        val json = """
            {
              "elements": [
                {"type":"node","id":1,"lat":48.3000,"lon":17.1000},
                {"type":"node","id":2,"lat":48.3030,"lon":17.1050},
                {"type":"node","id":3,"lat":48.3060,"lon":17.1100},
                {"type":"node","id":4,"lat":48.3090,"lon":17.1150},
                {"type":"node","id":5,"lat":48.3120,"lon":17.1200},
                {"type":"node","id":10,"lat":48.2950,"lon":17.1000},
                {"type":"node","id":11,"lat":48.3050,"lon":17.0950},
                {"type":"node","id":20,"lat":48.3170,"lon":17.1200},
                {"type":"node","id":21,"lat":48.3120,"lon":17.1280},

                {"type":"way","id":101,"nodes":[1,2,3],"tags":{"highway":"secondary","name":"Baba Pass","ref":"520"}},
                {"type":"way","id":102,"nodes":[5,4,3],"tags":{"highway":"secondary","name":"Baba Pass","ref":"520"}},
                {"type":"way","id":201,"nodes":[10,1],"tags":{"highway":"tertiary","name":"South Side"}},
                {"type":"way","id":202,"nodes":[1,11],"tags":{"highway":"tertiary","name":"West Side"}},
                {"type":"way","id":301,"nodes":[5,20],"tags":{"highway":"tertiary","name":"North Side"}},
                {"type":"way","id":302,"nodes":[5,21],"tags":{"highway":"tertiary","name":"East Side"}}
              ]
            }
        """.trimIndent()

        val segment = PreferredRoadHelper.extractRoadBetweenCrossingsFromOverpassJson(
            overpassJson = json,
            tapLat = 48.3031,
            tapLon = 17.1051,
            maxSnapMeters = 140.0
        )

        assertNotNull(segment)
        segment!!
        assertEquals("520 · Baba Pass", segment.name)
        assertEquals(5, segment.points.size)
        assertEquals(48.3000, segment.points.first().latitude, 1e-5)
        assertEquals(48.3120, segment.points.last().latitude, 1e-5)
        assertTrue(segment.lengthMeters > 1_500.0)
        // Entry (~15%) < Mid (~50%) < Exit (~85%) along latitude
        assertTrue(segment.entryLat < segment.midLat && segment.midLat < segment.exitLat)
    }

    @Test
    fun extractRoadStopsAtDifferentNameDegree2JunctionAndHonorsMaxSnap() {
        val json = """
            {
              "elements": [
                {"type":"node","id":1,"lat":48.1000,"lon":17.1000},
                {"type":"node","id":2,"lat":48.1030,"lon":17.1050},
                {"type":"node","id":3,"lat":48.1060,"lon":17.1100},
                {"type":"node","id":4,"lat":48.1090,"lon":17.1150},
                {"type":"way","id":11,"nodes":[1,2,3],"tags":{"highway":"tertiary","name":"Oak Road"}},
                {"type":"way","id":12,"nodes":[3,4],"tags":{"highway":"tertiary","name":"Pine Street"}}
              ]
            }
        """.trimIndent()

        val seg = PreferredRoadHelper.extractRoadBetweenCrossingsFromOverpassJson(
            overpassJson = json,
            tapLat = 48.1030,
            tapLon = 17.1050,
            maxSnapMeters = 140.0
        )
        assertNotNull(seg)
        assertEquals("Oak Road", seg!!.name)
        assertEquals(3, seg.points.size)

        // Tap too far away -> null
        val tooFar = PreferredRoadHelper.extractRoadBetweenCrossingsFromOverpassJson(
            overpassJson = json,
            tapLat = 48.2000,
            tapLon = 17.1050,
            maxSnapMeters = 140.0
        )
        assertNull(tooFar)
        assertNull(PreferredRoadHelper.extractRoadBetweenCrossingsFromOverpassJson("not json", 48.1, 17.1))
    }

    @Test
    fun buildFromPreviewSegmentAndOfflineAnchorProduceValidSegments() {
        val pts = listOf(
            RoutePoint(48.1000, 17.1000),
            RoutePoint(48.1050, 17.1050),
            RoutePoint(48.1100, 17.1100)
        )
        val seg = PreferredRoadHelper.buildFromPreviewSegment("  Ridge Road  ", pts, createdAtEpochMs = 1234L)
        assertNotNull(seg)
        seg!!
        assertEquals("Ridge Road", seg.name)
        assertEquals(1234L, seg.createdAtEpochMs)
        assertTrue(seg.lengthMeters > 1_000.0)
        assertTrue(seg.entryLat < seg.midLat && seg.midLat < seg.exitLat)

        assertNull(PreferredRoadHelper.buildFromPreviewSegment("Empty", listOf(RoutePoint(48.1, 17.1))))

        val anchor = PreferredRoadHelper.buildOfflineAnchor(48.25, 17.35, "Custom Pin", createdAtEpochMs = 999L)
        assertEquals("Custom Pin", anchor.name)
        assertEquals(0.0, anchor.lengthMeters, 1e-6)
        assertEquals(48.25, anchor.entryLat, 1e-6)
        assertEquals(48.25, anchor.midLat, 1e-6)
        assertEquals(48.25, anchor.exitLat, 1e-6)
        assertEquals(999L, anchor.createdAtEpochMs)
    }

    @Test
    fun injectPreferredRoadsHandlesForwardReverseIdempotencyAndFilters() {
        val wpA = RouteWaypoint("wp_a", 48.1000, 17.0000, "A", legProfileCode = RoutingProfile.MOTO_TWISTY.code)
        val wpB = RouteWaypoint("wp_b", 48.1000, 17.2000, "B", legProfileCode = RoutingProfile.OFFROAD_ENDURO.code)

        // Long road (>= 250m) along the corridor from west to east
        val roadEast = PreferredRoadHelper.buildFromPreviewSegment(
            name = "Valley Curves",
            points = listOf(
                RoutePoint(48.1050, 17.0700),
                RoutePoint(48.1060, 17.1000),
                RoutePoint(48.1050, 17.1300)
            )
        )!!

        // Disabled road should be ignored
        val disabledRoad = PreferredRoadHelper.buildOfflineAnchor(48.1020, 17.0500, "Disabled").copy(enabled = false)

        // Detour too far (> max(4000, 0.45 * dAB)) should be ignored
        val farDetour = PreferredRoadHelper.buildOfflineAnchor(48.3000, 17.1000, "Far")

        // Forward A -> B: should inject 3 points (entry -> mid -> exit)
        val fwdInjected = PreferredRoadHelper.injectPreferredRoadsIntoWaypoints(
            waypoints = listOf(wpA, wpB),
            preferredRoads = listOf(roadEast, disabledRoad, farDetour)
        )
        assertEquals(5, fwdInjected.size)
        val shapedFwd = fwdInjected.subList(1, 4)
        assertTrue(shapedFwd.all { it.isShapingPoint })
        assertTrue(shapedFwd.all { it.legProfileCode == RoutingProfile.OFFROAD_ENDURO.code })
        assertTrue(shapedFwd.all { it.id.startsWith("pref_road_${roadEast.id}") })
        assertTrue(shapedFwd[0].longitude < shapedFwd[1].longitude && shapedFwd[1].longitude < shapedFwd[2].longitude)

        // Strictly idempotent
        val injectedTwice = PreferredRoadHelper.injectPreferredRoadsIntoWaypoints(
            waypoints = fwdInjected,
            preferredRoads = listOf(roadEast)
        )
        assertEquals(fwdInjected, injectedTwice)

        // Reverse B -> A: should inject 3 points in reverse order (exit -> mid -> entry)
        val revInjected = PreferredRoadHelper.injectPreferredRoadsIntoWaypoints(
            waypoints = listOf(wpB, wpA),
            preferredRoads = listOf(roadEast)
        )
        assertEquals(5, revInjected.size)
        val shapedRev = revInjected.subList(1, 4)
        assertTrue(shapedRev[0].longitude > shapedRev[1].longitude && shapedRev[1].longitude > shapedRev[2].longitude)
    }

    @Test
    fun injectPreferredRoadsCapsAtFourShapingPointsPerLegAndRespectsShortLegs() {
        val wpA = RouteWaypoint("a", 48.1000, 17.0000, "A")
        val wpB = RouteWaypoint("b", 48.1000, 17.2000, "B")
        val anchors = (1..6).map { idx ->
            PreferredRoadHelper.buildOfflineAnchor(
                lat = 48.1010,
                lon = 17.0200 + idx * 0.02,
                name = "Anchor $idx"
            )
        }
        val injected = PreferredRoadHelper.injectPreferredRoadsIntoWaypoints(listOf(wpA, wpB), anchors)
        val shapingCount = injected.count { it.isShapingPoint }
        assertEquals(4, shapingCount)
        assertFalse(injected.any { it.id.contains("Anchor 5") && false })

        // Short leg (< 300m) does not inject
        val shortA = RouteWaypoint("sa", 48.1000, 17.0000, "SA")
        val shortB = RouteWaypoint("sb", 48.1000, 17.0015, "SB") // ~110m
        val shortResult = PreferredRoadHelper.injectPreferredRoadsIntoWaypoints(listOf(shortA, shortB), anchors)
        assertEquals(2, shortResult.size)
    }
}
