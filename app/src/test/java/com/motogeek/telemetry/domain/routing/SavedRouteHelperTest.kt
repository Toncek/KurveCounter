package com.motogeek.telemetry.domain.routing

import com.motogeek.telemetry.data.local.PlannedRouteEntity
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedRouteHelperTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun wp(id: String, lat: Double, lon: Double, name: String, isShaping: Boolean = false) =
        RouteWaypoint(
            id = id,
            latitude = lat,
            longitude = lon,
            name = name,
            isShapingPoint = isShaping,
            legProfileCode = RoutingProfile.MOTO_TWISTY.code
        )

    @Test
    fun testDecodeSavedRoute_fullRouteAndRoundTripDetection() {
        val wps = listOf(
            wp("w1", 48.1486, 17.1077, "Bratislava"),
            wp("w2", 48.3000, 17.2500, "Modra"),
            wp("w3", 48.1490, 17.1080, "Bratislava")
        )
        // Dense road polyline (more points than waypoints, with a sharp turn)
        val pts = listOf(
            RoutePoint(48.1486, 17.1077),
            RoutePoint(48.2200, 17.1100),
            RoutePoint(48.3000, 17.2500),
            RoutePoint(48.2000, 17.2200),
            RoutePoint(48.1490, 17.1080)
        )
        val legs = listOf(
            RouteLegSummary("w1", "w2", "MOTO_TWISTY", 22_000.0, 1_500L, 350.0),
            RouteLegSummary("w2", "w3", "MOTO_TWISTY", 20_000.0, 1_400L, 120.0)
        )
        val entity = PlannedRouteEntity(
            routeId = "r1",
            name = "Little Carpathians Loop",
            routingProfile = "MOTO_TWISTY",
            waypointsJson = json.encodeToString(wps),
            legsJson = json.encodeToString(legs),
            encodedPolyline = PolylineCodec.encode(pts),
            distanceMeters = 42_000.0,
            durationSeconds = 2_900L,
            elevationGainMeters = 470.0
        )

        val decoded = SavedRouteHelper.decodeSavedRoute(entity)
        assertEquals(3, decoded.waypointCount)
        assertTrue(decoded.isRoundTrip)
        assertFalse(decoded.isDraft)
        assertEquals(5, decoded.route.points.size)
        assertEquals(2, decoded.route.legs.size)
        assertTrue(decoded.route.instructions.isNotEmpty())
        assertEquals("DEPART", decoded.route.instructions.first().turnType)
        assertEquals("ARRIVE", decoded.route.instructions.last().turnType)
    }

    @Test
    fun testDecodeSavedRoute_draftAndFallbackSynthesis() {
        val wps = listOf(
            wp("w1", 48.1486, 17.1077, "Start"),
            wp("w2", 48.2880, 17.2690, "Finish")
        )
        val draftRoute = PlannerWaypointHelper.buildDraftRoute("draft_1", "My Draft", "MOTO_FAST", wps)
        val draftEntity = PlannedRouteEntity(
            routeId = draftRoute.routeId,
            name = draftRoute.name,
            routingProfile = draftRoute.profileCode,
            waypointsJson = json.encodeToString(draftRoute.waypoints),
            legsJson = json.encodeToString(draftRoute.legs),
            encodedPolyline = draftRoute.encodedPolyline,
            distanceMeters = draftRoute.distanceMeters,
            durationSeconds = draftRoute.durationSeconds,
            elevationGainMeters = 0.0
        )

        val decodedDraft = SavedRouteHelper.decodeSavedRoute(draftEntity)
        assertTrue(decodedDraft.isDraft)
        assertTrue(decodedDraft.route.isDirectBeeline)
        assertFalse(decodedDraft.isRoundTrip)
        assertEquals(2, decodedDraft.waypointCount)

        // Malformed JSON waypoints falls back to polyline endpoints
        val pts = listOf(
            RoutePoint(48.10, 17.10),
            RoutePoint(48.15, 17.15),
            RoutePoint(48.20, 17.20)
        )
        val fallbackEntity = PlannedRouteEntity(
            routeId = "r_fallback",
            name = "Legacy Route",
            routingProfile = "SHORTEST",
            waypointsJson = "not-json",
            legsJson = "not-json",
            encodedPolyline = PolylineCodec.encode(pts),
            distanceMeters = 15_000.0
        )
        val decodedFallback = SavedRouteHelper.decodeSavedRoute(fallbackEntity)
        assertEquals(2, decodedFallback.waypointCount)
        assertEquals("Start", decodedFallback.route.waypoints.first().name)
        assertEquals("Legacy Route", decodedFallback.route.waypoints.last().name)
        assertFalse(decodedFallback.isDraft)
    }

    @Test
    fun testPrepareRouteForSave() {
        val pts = listOf(RoutePoint(48.10, 17.10), RoutePoint(48.20, 17.20))
        val raw = ComputedRoute(
            routeId = "",
            name = "",
            profileCode = "MOTO_TWISTY",
            waypoints = emptyList(),
            points = pts,
            distanceMeters = 15_000.0,
            durationSeconds = 900L,
            elevationGainMeters = 100.0,
            encodedPolyline = ""
        )

        val prepared = SavedRouteHelper.prepareRouteForSave(
            route = raw,
            name = "  Sunday Ride  ",
            routeIdOverride = null,
            fallbackWaypoints = emptyList()
        )
        assertTrue(prepared.routeId.isNotBlank())
        assertEquals("Sunday Ride", prepared.name)
        assertTrue(prepared.encodedPolyline.isNotBlank())
        assertEquals(2, prepared.waypoints.size)

        // With routeIdOverride and fallbackWaypoints
        val fallbackWps = listOf(wp("fw1", 48.10, 17.10, "A"), wp("fw2", 48.20, 17.20, "B"))
        val preparedOverride = SavedRouteHelper.prepareRouteForSave(
            route = raw,
            name = "",
            routeIdOverride = "custom-id-123",
            fallbackWaypoints = fallbackWps
        )
        assertEquals("custom-id-123", preparedOverride.routeId)
        assertEquals(fallbackWps, preparedOverride.waypoints)
        assertTrue(preparedOverride.name.isNotBlank())
    }

    @Test
    fun testSuggestDefaultRouteName() {
        val openRoute = ComputedRoute(
            routeId = "1",
            name = "Draft Route",
            profileCode = "MOTO_TWISTY",
            waypoints = listOf(
                wp("a", 48.1, 17.1, "Bratislava"),
                wp("s", 48.2, 17.15, "Via", isShaping = true),
                wp("b", 48.3, 17.2, "Trnava")
            ),
            points = emptyList(),
            distanceMeters = 50_000.0,
            durationSeconds = 3000L,
            elevationGainMeters = 0.0,
            encodedPolyline = ""
        )
        assertEquals("Bratislava -> Trnava", SavedRouteHelper.suggestDefaultRouteName(openRoute))
        assertEquals(
            "Carpathian Morning Loop",
            SavedRouteHelper.suggestDefaultRouteName(openRoute, roundtripTitle = "Carpathian Morning Loop")
        )

        val customNamed = openRoute.copy(name = "My Favorite Twisties")
        assertEquals("My Favorite Twisties", SavedRouteHelper.suggestDefaultRouteName(customNamed))

        val loopRoute = openRoute.copy(
            name = "",
            waypoints = listOf(
                wp("a", 48.10, 17.10, "Home"),
                wp("b", 48.30, 17.30, "Pezinská Baba"),
                wp("c", 48.1005, 17.1005, "Home")
            )
        )
        assertEquals("Home -> Pezinská Baba Loop", SavedRouteHelper.suggestDefaultRouteName(loopRoute))
    }

    @Test
    fun testSuggestRoundtripNote() {
        assertEquals("", SavedRouteHelper.suggestRoundtripNote(null))

        val planned = PlannedRoute(
            id = "rt1",
            title = "Mountain Loop",
            polyline = emptyList(),
            totalDistanceKm = 120.0,
            ridingDurationMin = 110,
            totalDurationMin = 135,
            overlapPercentage = 10.0,
            highlights = emptyList(),
            legs = emptyList(),
            stops = listOf(
                RouteStop(
                    id = "s1",
                    name = "Ignored Highlight",
                    lat = 48.2,
                    lng = 17.2,
                    category = RouteStopCategory.VIEWPOINT,
                    triggerType = RouteStopTriggerType.HIGHLIGHT,
                    reason = "Scenic",
                    distanceFromStartKm = 20.0,
                    etaMin = 20,
                    suggestedBreakMin = 0,
                    isPlannedStop = false
                ),
                RouteStop(
                    id = "s2",
                    name = "Biker Cafe",
                    lat = 48.3,
                    lng = 17.3,
                    category = RouteStopCategory.CAFE,
                    triggerType = RouteStopTriggerType.FATIGUE_RULE,
                    reason = "Coffee break",
                    distanceFromStartKm = 60.0,
                    etaMin = 60,
                    suggestedBreakMin = 15,
                    isPlannedStop = true
                ),
                RouteStop(
                    id = "s3",
                    name = "Summit Viewpoint",
                    lat = 48.4,
                    lng = 17.4,
                    category = RouteStopCategory.DESTINATION,
                    triggerType = RouteStopTriggerType.DESTINATION,
                    reason = "Turnaround",
                    distanceFromStartKm = 80.0,
                    etaMin = 80,
                    suggestedBreakMin = 10,
                    isPlannedStop = true
                )
            )
        )

        val note = SavedRouteHelper.suggestRoundtripNote(planned)
        assertTrue(note.contains("Biker Cafe"))
        assertTrue(note.contains("Summit Viewpoint"))
        assertFalse(note.contains("Ignored Highlight"))
    }

    @Test
    fun testFilterAndSortSavedRoutes() {
        val routes = listOf(
            PlannedRouteEntity(
                routeId = "1",
                name = "Zebra Pass",
                routingProfile = "MOTO_TWISTY",
                distanceMeters = 90_000.0,
                updatedAtEpochMs = 1000L,
                note = "Great tarmac"
            ),
            PlannedRouteEntity(
                routeId = "2",
                name = "Alpine Sprint",
                routingProfile = "MOTO_FAST",
                distanceMeters = 150_000.0,
                updatedAtEpochMs = 3000L,
                note = "Fast sweeping corners"
            ),
            PlannedRouteEntity(
                routeId = "3",
                name = "Forest Gravel",
                routingProfile = "OFFROAD_ENDURO",
                distanceMeters = 40_000.0,
                updatedAtEpochMs = 2000L,
                note = "Dusty trail"
            ),
            PlannedRouteEntity(
                routeId = "4",
                name = "Deleted Route",
                routingProfile = "MOTO_TWISTY",
                distanceMeters = 10_000.0,
                updatedAtEpochMs = 5000L,
                isDeleted = true
            )
        )

        assertEquals(
            listOf("2", "3", "1"),
            SavedRouteHelper.filterAndSortSavedRoutes(routes, "", SavedRouteSort.RECENT).map { it.routeId }
        )
        assertEquals(
            listOf("3", "1", "2"),
            SavedRouteHelper.filterAndSortSavedRoutes(routes, "", SavedRouteSort.SHORTEST).map { it.routeId }
        )
        assertEquals(
            listOf("2", "1", "3"),
            SavedRouteHelper.filterAndSortSavedRoutes(routes, "", SavedRouteSort.LONGEST).map { it.routeId }
        )
        assertEquals(
            listOf("2", "3", "1"),
            SavedRouteHelper.filterAndSortSavedRoutes(routes, "", SavedRouteSort.NAME).map { it.routeId }
        )

        // Query & profile filter
        assertEquals(
            listOf("3"),
            SavedRouteHelper.filterAndSortSavedRoutes(routes, "dusty", SavedRouteSort.RECENT).map { it.routeId }
        )
        assertEquals(
            listOf("1"),
            SavedRouteHelper.filterAndSortSavedRoutes(
                routes = routes,
                query = "",
                sort = SavedRouteSort.RECENT,
                profileFilter = "MOTO_TWISTY"
            ).map { it.routeId }
        )
    }

    @Test
    fun testDuplicateRouteCopy() {
        val pts = listOf(RoutePoint(48.1, 17.1), RoutePoint(48.2, 17.2), RoutePoint(48.3, 17.3))
        val wps = listOf(wp("w1", 48.1, 17.1, "Start"), wp("w2", 48.3, 17.3, "End"))
        val entity = PlannedRouteEntity(
            routeId = "orig-id",
            name = "Danube Cruise",
            routingProfile = "MOTO_FAST",
            waypointsJson = json.encodeToString(wps),
            encodedPolyline = PolylineCodec.encode(pts),
            distanceMeters = 32_000.0,
            durationSeconds = 1_800L,
            elevationGainMeters = 120.0
        )

        val copy = SavedRouteHelper.duplicateRouteCopy(entity, copySuffix = "Copy")
        assertNotEquals("orig-id", copy.routeId)
        assertEquals("Danube Cruise (Copy)", copy.name)
        assertEquals(entity.routingProfile, copy.profileCode)
        assertEquals(entity.distanceMeters, copy.distanceMeters, 0.1)
        assertEquals(2, copy.waypoints.size)
        assertEquals(3, copy.points.size)
    }
}
