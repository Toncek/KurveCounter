package com.motogeek.telemetry.domain.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapRoutePreviewSessionTest {

    private fun sampleRoute(id: String = "route-1") = ComputedRoute(
        routeId = id,
        name = "Sample Route",
        profileCode = "MOTO_CURVY",
        waypoints = emptyList(),
        points = emptyList(),
        distanceMeters = 12_500.0,
        durationSeconds = 900L,
        elevationGainMeters = 180.0,
        encodedPolyline = ""
    )

    @Test
    fun hasOfferedRoutes_isFalseWhenPreviewRoutesEmpty() {
        val session = MapRoutePreviewSession()
        assertFalse(session.hasOfferedRoutes)
    }

    @Test
    fun hasOfferedRoutes_isTrueWhenPreviewRoutesNonEmpty() {
        val session = MapRoutePreviewSession(previewRoutes = listOf(sampleRoute()))
        assertTrue(session.hasOfferedRoutes)
    }

    @Test
    fun resolveBackAction_selectedTargetWithOfferedRoutes_closesSelectedTarget() {
        val action = MapTripPlanningBackPolicy.resolveBackAction(
            hasSelectedTarget = true,
            hasOfferedRoutes = true
        )
        assertEquals(MapTripPlanningBackAction.CLOSE_SELECTED_TARGET, action)
    }

    @Test
    fun resolveBackAction_pendingPreviewStop_closesPendingPreviewStop() {
        val action = MapTripPlanningBackPolicy.resolveBackAction(
            hasPendingPreviewStop = true,
            hasSelectedTarget = true,
            hasOfferedRoutes = true
        )
        assertEquals(MapTripPlanningBackAction.CLOSE_PENDING_PREVIEW_STOP, action)
    }

    @Test
    fun resolveBackAction_offeredRoutesWithNoOverlays_keepsOfferedRoutes() {
        val action = MapTripPlanningBackPolicy.resolveBackAction(
            hasOfferedRoutes = true
        )
        assertEquals(MapTripPlanningBackAction.KEEP_OFFERED_ROUTES, action)
    }

    @Test
    fun resolveBackAction_loadingOfferedRoutes_keepsOfferedRoutes() {
        val action = MapTripPlanningBackPolicy.resolveBackAction(
            isLoadingOfferedRoutes = true
        )
        assertEquals(MapTripPlanningBackAction.KEEP_OFFERED_ROUTES, action)
    }

    @Test
    fun resolveBackAction_emptyState_allowsSystemBack() {
        val action = MapTripPlanningBackPolicy.resolveBackAction()
        assertEquals(MapTripPlanningBackAction.ALLOW_SYSTEM_BACK, action)
    }
}
