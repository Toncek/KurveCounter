package com.motogeek.telemetry.domain.routing

import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiLayerSource
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.ui.components.MapPinCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.roundToInt

class RouteEnrichmentEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun poi(
        id: String,
        lat: Double,
        lon: Double,
        name: String = "Scenic Spot $id",
        category: String = "VIEWPOINT",
        source: PoiLayerSource = PoiLayerSource.OSM_FREE_SEARCH,
        wikipediaTag: String? = null,
        description: String? = null,
        rating: Double? = null
    ) = PoiResultItem(
        id = id,
        name = name,
        category = category,
        address = "Mountain Road",
        latitude = lat,
        longitude = lon,
        source = source,
        wikipediaTag = wikipediaTag,
        description = description,
        rating = rating
    )

    private fun wp(
        id: String,
        lat: Double,
        lon: Double,
        name: String = id
    ) = RouteWaypoint(
        id = id,
        latitude = lat,
        longitude = lon,
        name = name
    )

    /**
     * Straight eastbound line along equator (~111.32 km per degree lon).
     * 0.001 deg lon ~= 111.32 m; 0.01 deg lat ~= 1105.74 m.
     */
    private fun straightEastRoute(lengthDeg: Double = 0.4, pointCount: Int = 5): List<RoutePoint> {
        return (0 until pointCount).map { idx ->
            val fraction = idx.toDouble() / (pointCount - 1).toDouble()
            RoutePoint(latitude = 0.0, longitude = lengthDeg * fraction)
        }
    }

    @Test
    fun estimateEffectiveSpeedMps_handlesDefaultsAndClamps() {
        assertEquals(13.89, RouteEnrichmentEngine.estimateEffectiveSpeedMps(500.0, 120L), 0.001)
        assertEquals(13.89, RouteEnrichmentEngine.estimateEffectiveSpeedMps(5_000.0, 30L), 0.001)
        assertEquals(9.72, RouteEnrichmentEngine.estimateEffectiveSpeedMps(2_000.0, 1_000L), 0.001)
        assertEquals(20.83, RouteEnrichmentEngine.estimateEffectiveSpeedMps(100_000.0, 1_000L), 0.001)
        assertEquals(15.0, RouteEnrichmentEngine.estimateEffectiveSpeedMps(15_000.0, 1_000L), 0.001)
    }

    @Test
    fun computeSearchCorridorMeters_followsFormulaAndClamps() {
        val expected = (13.89 * 20 * 60.0 / (2.0 * RouteEnrichmentEngine.ROAD_CIRCUITY_FACTOR)).roundToInt()
        assertEquals(expected, RouteEnrichmentEngine.computeSearchCorridorMeters(13.89, 20))
        assertEquals(2_000, RouteEnrichmentEngine.computeSearchCorridorMeters(9.72, 2))
        assertEquals(10_000, RouteEnrichmentEngine.computeSearchCorridorMeters(20.83, 30))
    }

    @Test
    fun rankAndFilterCandidates_filtersDetourTiersAndSortsByAlongRoute() {
        val route = straightEastRoute(lengthDeg = 0.4, pointCount = 5)
        // Speed = 13.89 m/s.
        // At ~1500m cross-track: detour = 1500 * 2 * 1.3 = 3900m -> ~281s -> ON_THE_WAY (<=300s).
        // At ~3500m cross-track: detour = 3500 * 2 * 1.3 = 9100m -> ~655s -> SHORT_DETOUR (301..1200s).
        // At ~8000m cross-track: detour = 8000 * 2 * 1.3 = 20800m -> ~1497s -> filtered out (>1200s).
        val onTheWay = poi("p_near", lat = 0.0135, lon = 0.30, name = "Ridge Lookout", category = "VIEWPOINT")
        val shortDetour = poi("p_mid", lat = 0.0316, lon = 0.10, name = "Old Castle", category = "SIGHTS")
        val tooFar = poi("p_far", lat = 0.0724, lon = 0.20, name = "Distant Peak", category = "VIEWPOINT")

        val ranked = RouteEnrichmentEngine.rankAndFilterCandidates(
            routePoints = route,
            candidates = listOf(onTheWay, shortDetour, tooFar),
            routeDistanceMeters = 44_528.0,
            routeDurationSeconds = 3_206L
        )

        assertEquals(2, ranked.size)
        // Sorted ascending by alongRouteMeters: lon 0.10 before lon 0.30
        assertEquals("p_mid", ranked[0].poi.id)
        assertEquals(EnrichedDetourTier.SHORT_DETOUR, ranked[0].tier)
        assertEquals(OsmPoiCategory.SIGHTS, ranked[0].osmCategory)

        assertEquals("p_near", ranked[1].poi.id)
        assertEquals(EnrichedDetourTier.ON_THE_WAY, ranked[1].tier)
        assertEquals(OsmPoiCategory.VIEWPOINT, ranked[1].osmCategory)

        val mapped = ranked[1].toMapPoiResultItem()
        assertEquals(ranked[1].alongRouteMeters, mapped.distanceMeters!!, 0.01)
        assertEquals(ranked[1].estimatedDetourMeters, mapped.detourDistanceMeters!!, 0.01)
        assertEquals(ranked[1].estimatedDetourMeters, mapped.detourMeters!!, 0.01)
        assertEquals(ranked[1].estimatedDetourSeconds, mapped.detourDurationSeconds)
        assertEquals((ranked[1].estimatedDetourSeconds / 60.0).roundToInt(), ranked[1].detourMinutesRounded)
    }

    @Test
    fun rankAndFilterCandidates_deduplicatesWithin150mKeepingHigherScore() {
        val route = straightEastRoute(lengthDeg = 0.2, pointCount = 3)
        val plain = poi("plain", lat = 0.001, lon = 0.10, name = "Roadside Marker", category = "Place")
        val rich = poi(
            id = "rich",
            lat = 0.0015, // ~55 m away from plain
            lon = 0.1003,
            name = "Panorama Castle",
            category = "VIEWPOINT",
            wikipediaTag = "en:Panorama_Castle",
            description = "Historic hilltop viewpoint"
        )

        val ranked = RouteEnrichmentEngine.rankAndFilterCandidates(
            routePoints = route,
            candidates = listOf(plain, rich),
            routeDistanceMeters = 22_264.0,
            routeDurationSeconds = 1_603L
        )

        assertEquals(1, ranked.size)
        assertEquals("rich", ranked.first().poi.id)
    }

    @Test
    fun rankAndFilterCandidates_rejectsGoogleIsolatedBlankAndNonFinite() {
        val route = straightEastRoute(lengthDeg = 0.2, pointCount = 3)
        val googlePoi = poi("g1", lat = 0.002, lon = 0.10, source = PoiLayerSource.GOOGLE_PLACES_ISOLATED)
        val blankPoi = poi("b1", lat = 0.002, lon = 0.12, name = "   ")
        val nanPoi = poi("n1", lat = Double.NaN, lon = 0.14)
        val infPoi = poi("i1", lat = 0.002, lon = Double.POSITIVE_INFINITY)
        val validPoi = poi("v1", lat = 0.002, lon = 0.16, name = "Valid Viewpoint")

        val ranked = RouteEnrichmentEngine.rankAndFilterCandidates(
            routePoints = route,
            candidates = listOf(googlePoi, blankPoi, nanPoi, infPoi, validPoi),
            routeDistanceMeters = 22_264.0,
            routeDurationSeconds = 1_603L
        )

        assertEquals(listOf("v1"), ranked.map { it.poi.id })
    }

    @Test
    fun rankAndFilterCandidates_spreadsAcrossProgressBucketsWhenCapped() {
        val route = straightEastRoute(lengthDeg = 0.8, pointCount = 9)
        val candidates = ArrayList<PoiResultItem>()
        // Cluster 10 POIs in bucket 0 (~lon 0.02..0.06, spaced >200m apart)
        for (i in 0 until 10) {
            candidates.add(poi("b0_$i", lat = 0.002, lon = 0.01 + i * 0.005, name = "Start Spot $i"))
        }
        // Add 2 POIs near the end in bucket 7 (lon 0.75, 0.78)
        candidates.add(poi("b7_0", lat = 0.002, lon = 0.75, name = "Finish Spot 0"))
        candidates.add(poi("b7_1", lat = 0.002, lon = 0.78, name = "Finish Spot 1"))

        val ranked = RouteEnrichmentEngine.rankAndFilterCandidates(
            routePoints = route,
            candidates = candidates,
            routeDistanceMeters = 89_056.0,
            routeDurationSeconds = 6_412L,
            maxResults = 4
        )

        assertEquals(4, ranked.size)
        assertTrue(ranked.any { it.poi.id.startsWith("b7_") })
        assertTrue(ranked.any { it.poi.id.startsWith("b0_") })
    }

    @Test
    fun findOptimalInsertionIndex_and_insertPoiOptimally_respectsLegsAndDuplicates() {
        val waypoints = listOf(
            wp("start", 0.0, 0.0),
            wp("mid", 0.0, 0.2),
            wp("end", 0.0, 0.4)
        )
        val routePoints = straightEastRoute(lengthDeg = 0.4, pointCount = 5)
        val secondLegPoi = poi("castle", lat = 0.005, lon = 0.30, name = "Castle Keep", category = "SIGHTS")

        val idx = RouteEnrichmentEngine.findOptimalInsertionIndex(
            waypoints = waypoints,
            routePoints = routePoints,
            poiLat = secondLegPoi.latitude,
            poiLon = secondLegPoi.longitude
        )
        assertEquals(2, idx)

        val (inserted, wasAdded) = RouteEnrichmentEngine.insertPoiOptimally(
            waypoints = waypoints,
            routePoints = routePoints,
            poi = secondLegPoi,
            defaultProfileCode = "MOTO_TWISTY"
        )
        assertTrue(wasAdded)
        assertEquals(4, inserted.size)
        assertEquals("start", inserted.first().id)
        assertEquals("end", inserted.last().id)
        assertEquals("enriched_castle", inserted[2].id)
        assertEquals(MapPinCategory.SIGHTS.name, inserted[2].iconCategory)
        assertEquals("MOTO_TWISTY", inserted[2].legProfileCode)
        assertTrue(RouteEnrichmentEngine.isPoiInWaypoints(inserted, secondLegPoi))

        // Duplicate within 120 m is rejected
        val nearbyDup = poi("castle_dup", lat = 0.0054, lon = 0.3004, name = "Castle Dup")
        val (unchanged, addedDup) = RouteEnrichmentEngine.insertPoiOptimally(
            waypoints = inserted,
            routePoints = routePoints,
            poi = nearbyDup,
            defaultProfileCode = "MOTO_TWISTY"
        )
        assertFalse(addedDup)
        assertEquals(inserted, unchanged)
    }

    @Test
    fun removePoiFromWaypoints_removesOnlyIntermediateWithin120m() {
        val waypoints = listOf(
            wp("start", 0.0, 0.0),
            wp("mid1", 0.005, 0.2),
            wp("end", 0.0, 0.4)
        )

        // Near start (< 120 m): must NOT remove start
        val nearStartPoi = poi("near_start", lat = 0.0003, lon = 0.0003)
        val (afterStartAttempt, removedStart) = RouteEnrichmentEngine.removePoiFromWaypoints(waypoints, nearStartPoi)
        assertFalse(removedStart)
        assertEquals(waypoints, afterStartAttempt)

        // Near end (< 120 m): must NOT remove end
        val nearEndPoi = poi("near_end", lat = 0.0003, lon = 0.4003)
        val (afterEndAttempt, removedEnd) = RouteEnrichmentEngine.removePoiFromWaypoints(waypoints, nearEndPoi)
        assertFalse(removedEnd)
        assertEquals(waypoints, afterEndAttempt)

        // Near intermediate (< 120 m): MUST remove mid1
        val nearMidPoi = poi("near_mid", lat = 0.0054, lon = 0.2003)
        val (afterMidRemoval, removedMid) = RouteEnrichmentEngine.removePoiFromWaypoints(waypoints, nearMidPoi)
        assertTrue(removedMid)
        assertEquals(listOf("start", "end"), afterMidRemoval.map { it.id })
    }

    @Test
    fun enrichedRoutePoiCache_saveLoadClearAndCorruptRecovery() {
        val cacheDir = tempFolder.newFolder("route_poi_cache")
        val cache = EnrichedRoutePoiCache(cacheDir)

        // Missing file -> emptyList
        assertTrue(cache.load().isEmpty())

        val valid = poi(
            id = "vp_1",
            lat = 48.8,
            lon = 19.6,
            name = "Chopok View",
            category = "VIEWPOINT",
            wikipediaTag = "sk:Chopok",
            description = "High ridge panorama"
        )
        val google = poi(
            id = "gp_1",
            lat = 48.9,
            lon = 19.7,
            name = "Isolated",
            source = PoiLayerSource.GOOGLE_PLACES_ISOLATED
        )

        cache.save(routeId = "route-42", pois = listOf(valid, google))
        val cacheFile = File(cacheDir, "enriched_route_pois.json")
        assertTrue(cacheFile.exists())

        val loaded = cache.load()
        assertEquals(1, loaded.size)
        assertEquals("vp_1", loaded.first().id)
        assertEquals("Chopok View", loaded.first().name)
        assertEquals("sk:Chopok", loaded.first().wikipediaTag)

        // Corrupt JSON -> safe emptyList
        cacheFile.writeText("{not valid json!!!")
        assertTrue(cache.load().isEmpty())

        // Re-save then clear
        cache.save(routeId = "route-42", pois = listOf(valid))
        assertEquals(1, cache.load().size)
        cache.clear()
        assertFalse(cacheFile.exists())
        assertTrue(cache.load().isEmpty())
    }

    @Test
    fun defaultEnrichCategories_containsOnlyViewpointAndSights() {
        assertEquals(
            setOf(OsmPoiCategory.VIEWPOINT, OsmPoiCategory.SIGHTS),
            RouteEnrichmentEngine.DEFAULT_ENRICH_CATEGORIES
        )
        assertEquals(
            listOf(
                OsmPoiCategory.VIEWPOINT,
                OsmPoiCategory.SIGHTS,
                OsmPoiCategory.CAFE,
                OsmPoiCategory.RESTAURANT,
                OsmPoiCategory.FUEL,
                OsmPoiCategory.HOTEL,
                OsmPoiCategory.MOTO_SHOP,
                OsmPoiCategory.PARKING
            ),
            RouteEnrichmentEngine.ENRICHABLE_CATEGORIES
        )
    }

    @Test
    fun rankAndFilterCandidates_classifiesAndFiltersByAllowedCategories() {
        val route = straightEastRoute(lengthDeg = 0.4, pointCount = 5)
        val candidates = listOf(
            poi("vp", lat = 0.002, lon = 0.05, name = "Eagle Ridge", category = "VIEWPOINT"),
            poi("sg", lat = 0.002, lon = 0.10, name = "Old Fort", category = "SIGHTS"),
            poi("cf", lat = 0.002, lon = 0.15, name = "Espresso Stop", category = "Coffee / Cafe"),
            poi("rs", lat = 0.002, lon = 0.20, name = "Rider Diner", category = "Dining"),
            poi("fl", lat = 0.002, lon = 0.25, name = "Alpine Petrol", category = "Fuel Station"),
            poi("ht", lat = 0.002, lon = 0.30, name = "Summit Lodge", category = "Hotel"),
            poi("ms", lat = 0.002, lon = 0.33, name = "Moto Garage", category = "MOTO_SHOP"),
            poi("pk", lat = 0.002, lon = 0.36, name = "Trailhead Parking", category = "PARKING"),
            poi("un", lat = 0.002, lon = 0.38, name = "Unknown Landmark", category = "")
        )

        val allAllowed = RouteEnrichmentEngine.rankAndFilterCandidates(
            routePoints = route,
            candidates = candidates,
            routeDistanceMeters = 44_528.0,
            routeDurationSeconds = 3_206L
        )
        assertEquals(
            mapOf(
                "vp" to OsmPoiCategory.VIEWPOINT,
                "sg" to OsmPoiCategory.SIGHTS,
                "cf" to OsmPoiCategory.CAFE,
                "rs" to OsmPoiCategory.RESTAURANT,
                "fl" to OsmPoiCategory.FUEL,
                "ht" to OsmPoiCategory.HOTEL,
                "ms" to OsmPoiCategory.MOTO_SHOP,
                "pk" to OsmPoiCategory.PARKING,
                "un" to OsmPoiCategory.SIGHTS
            ),
            allAllowed.associate { it.poi.id to it.osmCategory }
        )

        val defaultOnly = RouteEnrichmentEngine.rankAndFilterCandidates(
            routePoints = route,
            candidates = candidates,
            routeDistanceMeters = 44_528.0,
            routeDurationSeconds = 3_206L,
            allowedCategories = RouteEnrichmentEngine.DEFAULT_ENRICH_CATEGORIES
        )
        assertEquals(listOf("vp", "sg", "un"), defaultOnly.map { it.poi.id })

        val cafeAndFuelOnly = RouteEnrichmentEngine.rankAndFilterCandidates(
            routePoints = route,
            candidates = candidates,
            routeDistanceMeters = 44_528.0,
            routeDurationSeconds = 3_206L,
            allowedCategories = setOf(OsmPoiCategory.CAFE, OsmPoiCategory.FUEL)
        )
        assertEquals(listOf("cf", "fl"), cafeAndFuelOnly.map { it.poi.id })
        assertEquals(listOf(OsmPoiCategory.CAFE, OsmPoiCategory.FUEL), cafeAndFuelOnly.map { it.osmCategory })
    }
}
