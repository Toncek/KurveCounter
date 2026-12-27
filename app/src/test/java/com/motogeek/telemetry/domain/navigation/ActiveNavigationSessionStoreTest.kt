package com.motogeek.telemetry.domain.navigation

import com.motogeek.telemetry.data.local.NavWaypointState
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.RouteInstruction
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.domain.routing.RouteTerrainSegment
import com.motogeek.telemetry.domain.routing.RouteTerrainType
import com.motogeek.telemetry.domain.routing.RoutingProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ActiveNavigationSessionStoreTest {

    private fun samplePoints(): List<RoutePoint> = listOf(
        RoutePoint(48.10000, 17.10000),
        RoutePoint(48.11000, 17.10000),
        RoutePoint(48.12000, 17.10000),
        RoutePoint(48.13000, 17.10000),
        RoutePoint(48.14000, 17.10000)
    )

    private fun sampleSnapshot(isNavigating: Boolean = true): ActiveNavigationSessionSnapshot {
        val pts = samplePoints()
        val originalPts = listOf(
            RoutePoint(48.09000, 17.10000),
            RoutePoint(48.10000, 17.10000),
            RoutePoint(48.11000, 17.10000),
            RoutePoint(48.12000, 17.10000),
            RoutePoint(48.13000, 17.10000),
            RoutePoint(48.14000, 17.10000)
        )
        val terrainSegs = listOf(
            RouteTerrainSegment(0, 1, RouteTerrainType.PAVED, 1112.0),
            RouteTerrainSegment(1, 3, RouteTerrainType.UNPAVED, 2224.0),
            RouteTerrainSegment(3, 4, RouteTerrainType.ENDURO, 1112.0)
        )
        val originalTerrainSegs = listOf(
            RouteTerrainSegment(0, 2, RouteTerrainType.PAVED, 2224.0),
            RouteTerrainSegment(2, 4, RouteTerrainType.UNPAVED, 2224.0),
            RouteTerrainSegment(4, 5, RouteTerrainType.ENDURO, 1112.0)
        )
        val instructions = listOf(
            RouteInstruction(0, 48.10000, 17.10000, "Head north", "STRAIGHT", 0.0, 1100.0, "Main Rd"),
            RouteInstruction(1, 48.11000, 17.10000, "Turn left", "LEFT", 1100.0, 1000.0, "Forest Way"),
            RouteInstruction(2, 48.12000, 17.10000, "Keep right onto gravel", "SLIGHT_RIGHT", 2100.0, 1235.0, "Gravel Track"),
            RouteInstruction(3, 48.13000, 17.10000, "Sharp right onto trail", "SHARP_RIGHT", 3335.0, 1113.0, "Ridge Trail"),
            RouteInstruction(4, 48.14000, 17.10000, "Arrive at mountain pass", "ARRIVE", 4448.0, 0.0, "")
        )
        val waypoints = listOf(
            NavWaypointState("wp_0", 48.10000, 17.10000, "Start", isShapingPoint = false, isReached = true, legProfile = RoutingProfile.MOTO_TWISTY.code),
            NavWaypointState("wp_1", 48.12500, 17.10000, "Lookout", isShapingPoint = false, isReached = false, legProfile = RoutingProfile.MOTO_FAST.code),
            NavWaypointState("wp_2", 48.14000, 17.10000, "Mountain Pass", isShapingPoint = false, isReached = false, legProfile = RoutingProfile.OFFROAD_ENDURO.code)
        )
        return ActiveNavigationSessionSnapshot(
            isNavigating = isNavigating,
            routeId = "route-42",
            routeName = "Carpathian Ridge Loop",
            vehicleId = "bike-700",
            activeProfileCode = RoutingProfile.OFFROAD_ENDURO.code,
            waypoints = waypoints,
            currentWaypointIndex = 1,
            routePointsEncoded = PolylineCodec.encode(pts),
            originalPlannedPolylineEncoded = PolylineCodec.encode(originalPts),
            terrainSegments = terrainSegs,
            originalPlannedTerrainSegments = originalTerrainSegs,
            instructions = instructions,
            lastRouteProgressIndex = 2,
            remainingDistanceMeters = 2224.0,
            remainingDurationSeconds = 185L,
            isDirectBeeline = true,
            trip1Km = 43.7,
            trip2Km = 128.4,
            updatedAtEpochMs = 1_700_000_000_000L
        )
    }

    @Test
    fun saveLoadAndClear_roundTripsActiveSnapshotAndClearsCleanly() {
        val dir = Files.createTempDirectory("nav-session-store-test").toFile()
        try {
            val file = File(dir, "active_navigation_session.json")
            val store = ActiveNavigationSessionStore(file)

            assertNull(store.load())

            val snapshot = sampleSnapshot(isNavigating = true)
            store.save(snapshot)
            assertTrue(file.exists())

            val loaded = store.load()
            assertNotNull(loaded)
            assertEquals(snapshot, loaded)

            store.clear()
            assertNull(store.load())
            assertTrue(!file.exists())

            // Non-navigating snapshots are ignored on load
            store.save(sampleSnapshot(isNavigating = false))
            assertNull(store.load())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun restoreFromSnapshot_restoresLosslessNavigationStateMidRoute() {
        val snapshot = sampleSnapshot(isNavigating = true)
        val restored = ActiveNavigationSessionRestoreHelper.restoreFromSnapshot(snapshot)

        assertNotNull(restored)
        restored!!

        val ui = restored.uiState
        assertTrue(ui.isNavigating)
        assertEquals("route-42", ui.routeId)
        assertEquals("Carpathian Ridge Loop", ui.routeName)
        assertEquals("bike-700", ui.vehicleId)
        assertEquals(RoutingProfile.OFFROAD_ENDURO.code, ui.activeProfileCode)
        assertEquals(3, ui.waypoints.size)
        assertEquals(1, ui.currentWaypointIndex)
        assertEquals(5, ui.routePoints.size)
        assertEquals(6, restored.originalPlannedPoints.size)
        assertEquals(snapshot.terrainSegments, ui.terrainSegments)
        assertEquals(snapshot.originalPlannedTerrainSegments, restored.originalPlannedTerrainSegments)
        assertEquals(1112.0, ui.terrainBreakdown.pavedMeters, 0.01)
        assertEquals(2224.0, ui.terrainBreakdown.unpavedMeters, 0.01)
        assertEquals(1112.0, ui.terrainBreakdown.enduroMeters, 0.01)
        assertEquals(0.0, ui.terrainBreakdown.roadMeters, 0.01)
        assertEquals(snapshot.instructions, ui.instructions)
        assertEquals(2, restored.lastRouteProgressIndex)
        assertEquals(2, ui.currentRoutePointIndex)
        assertEquals("Sharp right onto trail", ui.nextInstruction?.text)
        assertEquals(3, ui.nextInstruction?.index)
        assertTrue(ui.distanceToNextManeuverMeters in 1050.0..1200.0)
        assertEquals(2224.0, ui.remainingDistanceMeters, 0.01)
        assertEquals(185L, ui.remainingDurationSeconds)
        assertTrue(ui.hasIntermediateWaypoint)
        assertEquals("Lookout", ui.nextWaypointName)
        assertEquals(1, ui.nextWaypointIndex)
        assertTrue(ui.distanceToNextWaypointMeters > 0.0)
        assertTrue(ui.distanceToNextWaypointMeters < ui.remainingDistanceMeters)
        assertTrue(ui.durationToNextWaypointSeconds in 1L until ui.remainingDurationSeconds)
        assertTrue(ui.isDirectBeeline)
        assertEquals(43.7, ui.trip1Km, 0.001)
        assertEquals(128.4, ui.trip2Km, 0.001)
    }

    @Test
    fun restoreFromSnapshot_returnsNullWhenNotNavigatingOrMissingPolyline() {
        val nonNavigating = sampleSnapshot(isNavigating = false)
        assertNull(ActiveNavigationSessionRestoreHelper.restoreFromSnapshot(nonNavigating))

        val singlePoint = sampleSnapshot(isNavigating = true).copy(
            routePointsEncoded = PolylineCodec.encode(listOf(RoutePoint(48.1, 17.1)))
        )
        assertNull(ActiveNavigationSessionRestoreHelper.restoreFromSnapshot(singlePoint))
    }
}
