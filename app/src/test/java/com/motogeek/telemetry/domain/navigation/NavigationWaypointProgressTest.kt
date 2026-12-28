package com.motogeek.telemetry.domain.navigation

import com.motogeek.telemetry.data.local.NavWaypointState
import com.motogeek.telemetry.domain.routing.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationWaypointProgressTest {

    @Test
    fun multiWaypointRoute_computesDistanceAndEtaToNextWaypointThenSwitches() {
        val points = listOf(
            RoutePoint(48.1000, 17.1000),
            RoutePoint(48.1100, 17.1000), // ~1112m
            RoutePoint(48.1200, 17.1000), // ~2224m (WP1)
            RoutePoint(48.1300, 17.1000), // ~3336m
            RoutePoint(48.1400, 17.1000), // ~4448m (WP2)
            RoutePoint(48.1600, 17.1000)  // ~6672m (Dest)
        )
        val waypoints = listOf(
            NavWaypointState("start", 48.1000, 17.1000, "Start", isReached = true),
            NavWaypointState("wp1", 48.1200, 17.1000, "Coffee Stop", isReached = false),
            NavWaypointState("wp2", 48.1400, 17.1000, "Mountain Pass", isReached = false),
            NavWaypointState("dest", 48.1600, 17.1000, "Home", isReached = false)
        )
        val totalDist = NavigationWaypointProgress.polylineLengthMeters(points, 0, points.lastIndex)
        val totalDur = 600L

        val toWp1 = NavigationWaypointProgress.compute(
            waypoints = waypoints,
            currentWaypointIndex = 1,
            routePoints = points,
            currentRoutePointIndex = 0,
            totalRemainingDistanceMeters = totalDist,
            totalRemainingDurationSeconds = totalDur
        )
        assertTrue(toWp1.isIntermediateWaypoint)
        assertEquals(1, toWp1.targetWaypointIndex)
        assertEquals("Coffee Stop", toWp1.targetWaypointName)
        assertEquals(2, toWp1.targetRoutePointIndex)
        assertEquals(totalDist / 3.0, toWp1.distanceMeters, 15.0)
        assertEquals(200L, toWp1.durationSeconds)

        // Advance past WP1 -> next target should be WP2
        val wp1Reached = waypoints.mapIndexed { idx, wp -> if (idx == 1) wp.copy(isReached = true) else wp }
        val toWp2 = NavigationWaypointProgress.compute(
            waypoints = wp1Reached,
            currentWaypointIndex = 2,
            routePoints = points,
            currentRoutePointIndex = 2,
            totalRemainingDistanceMeters = NavigationWaypointProgress.polylineLengthMeters(points, 2, 5),
            totalRemainingDurationSeconds = 400L
        )
        assertTrue(toWp2.isIntermediateWaypoint)
        assertEquals(2, toWp2.targetWaypointIndex)
        assertEquals("Mountain Pass", toWp2.targetWaypointName)
        assertEquals(4, toWp2.targetRoutePointIndex)
        assertEquals(totalDist / 3.0, toWp2.distanceMeters, 15.0)
        assertEquals(200L, toWp2.durationSeconds)

        // Advance past WP2 -> final leg to destination uses total remaining distance/ETA
        val wp2Reached = wp1Reached.mapIndexed { idx, wp -> if (idx == 2) wp.copy(isReached = true) else wp }
        val finalRemDist = NavigationWaypointProgress.polylineLengthMeters(points, 4, 5)
        val toDest = NavigationWaypointProgress.compute(
            waypoints = wp2Reached,
            currentWaypointIndex = 3,
            routePoints = points,
            currentRoutePointIndex = 4,
            totalRemainingDistanceMeters = finalRemDist,
            totalRemainingDurationSeconds = 200L
        )
        assertFalse(toDest.isIntermediateWaypoint)
        assertEquals(3, toDest.targetWaypointIndex)
        assertEquals("Home", toDest.targetWaypointName)
        assertEquals(finalRemDist, toDest.distanceMeters, 0.01)
        assertEquals(200L, toDest.durationSeconds)
    }

    @Test
    fun shapingPointsAreSkippedInFavorOfNextRealWaypoint() {
        val points = listOf(
            RoutePoint(48.10, 17.10),
            RoutePoint(48.11, 17.10),
            RoutePoint(48.12, 17.10),
            RoutePoint(48.14, 17.10)
        )
        val waypointsWithRealStop = listOf(
            NavWaypointState("s", 48.10, 17.10, "Start", isReached = true),
            NavWaypointState("sh", 48.11, 17.10, "Via", isShapingPoint = true, isReached = false),
            NavWaypointState("wp", 48.12, 17.10, "Fuel", isShapingPoint = false, isReached = false),
            NavWaypointState("d", 48.14, 17.10, "Finish", isShapingPoint = false, isReached = false)
        )
        val next = NavigationWaypointProgress.compute(
            waypoints = waypointsWithRealStop,
            currentWaypointIndex = 1,
            routePoints = points,
            currentRoutePointIndex = 0,
            totalRemainingDistanceMeters = NavigationWaypointProgress.polylineLengthMeters(points, 0, 3),
            totalRemainingDurationSeconds = 400L
        )
        assertTrue(next.isIntermediateWaypoint)
        assertEquals(2, next.targetWaypointIndex)
        assertEquals("Fuel", next.targetWaypointName)

        // When only shaping points remain before destination, target final destination
        val onlyShapingLeft = listOf(
            NavWaypointState("s", 48.10, 17.10, "Start", isReached = true),
            NavWaypointState("sh", 48.11, 17.10, "Via", isShapingPoint = true, isReached = false),
            NavWaypointState("d", 48.14, 17.10, "Finish", isShapingPoint = false, isReached = false)
        )
        val toFinish = NavigationWaypointProgress.compute(
            waypoints = onlyShapingLeft,
            currentWaypointIndex = 1,
            routePoints = points,
            currentRoutePointIndex = 0,
            totalRemainingDistanceMeters = 4448.0,
            totalRemainingDurationSeconds = 300L
        )
        assertFalse(toFinish.isIntermediateWaypoint)
        assertEquals(2, toFinish.targetWaypointIndex)
        assertEquals(4448.0, toFinish.distanceMeters, 0.01)
    }

    @Test
    fun outAndBackOverlappingLoop_mapsMonotonicallyToOutboundPassAndFinalIndex() {
        val outAndBack = listOf(
            RoutePoint(48.1000, 17.1000), // 0 Start
            RoutePoint(48.1100, 17.1000), // 1 Outbound WP
            RoutePoint(48.1200, 17.1000), // 2 Turnaround
            RoutePoint(48.1100, 17.1000), // 3 Return past WP
            RoutePoint(48.1000, 17.1000)  // 4 Return to Start
        )
        val waypoints = listOf(
            NavWaypointState("start", 48.1000, 17.1000, "Start", isReached = true),
            NavWaypointState("wp_out", 48.1100, 17.1000, "Lookout", isReached = false),
            NavWaypointState("turn", 48.1200, 17.1000, "Peak", isReached = false),
            NavWaypointState("end", 48.1000, 17.1000, "Return", isReached = false)
        )
        val indices = NavigationWaypointProgress.mapWaypointsToRouteIndices(waypoints, outAndBack)
        assertEquals(0, indices[0])
        assertEquals(1, indices[1]) // outbound leg, not index 3
        assertEquals(2, indices[2])
        assertEquals(4, indices[3]) // final return index
    }

    @Test
    fun shouldAdvanceIntermediateWaypoint_respectsProximityAndPassedDistance() {
        val points = listOf(
            RoutePoint(48.1000, 17.1000), // 0
            RoutePoint(48.1010, 17.1000), // 1 (~111m)
            RoutePoint(48.1025, 17.1000), // 2 (~278m)
            RoutePoint(48.1040, 17.1000)  // 3 (~445m)
        )
        val wp = NavWaypointState("wp1", 48.1010, 17.1000, "Cafe", isShapingPoint = false)
        val shaping = wp.copy(isShapingPoint = true)

        assertFalse(
            NavigationWaypointProgress.shouldAdvanceIntermediateWaypoint(
                waypoint = wp,
                waypointRouteIndex = 1,
                currentRoutePointIndex = 0,
                routePoints = points,
                distanceToWaypointMeters = 120.0,
                isOnRoute = true
            )
        )
        assertTrue(
            NavigationWaypointProgress.shouldAdvanceIntermediateWaypoint(
                waypoint = wp,
                waypointRouteIndex = 1,
                currentRoutePointIndex = 0,
                routePoints = points,
                distanceToWaypointMeters = 50.0,
                isOnRoute = false
            )
        )
        // Passed only ~167m (< 250m) -> do not advance yet
        assertFalse(
            NavigationWaypointProgress.shouldAdvanceIntermediateWaypoint(
                waypoint = wp,
                waypointRouteIndex = 1,
                currentRoutePointIndex = 2,
                routePoints = points,
                distanceToWaypointMeters = 167.0,
                isOnRoute = true
            )
        )
        // Passed ~334m (>= 250m) on-route -> advance
        assertTrue(
            NavigationWaypointProgress.shouldAdvanceIntermediateWaypoint(
                waypoint = wp,
                waypointRouteIndex = 1,
                currentRoutePointIndex = 3,
                routePoints = points,
                distanceToWaypointMeters = 334.0,
                isOnRoute = true
            )
        )
        // Shaping point advances at 100m
        assertTrue(
            NavigationWaypointProgress.shouldAdvanceIntermediateWaypoint(
                waypoint = shaping,
                waypointRouteIndex = 1,
                currentRoutePointIndex = 0,
                routePoints = points,
                distanceToWaypointMeters = 100.0,
                isOnRoute = false
            )
        )
    }
}
