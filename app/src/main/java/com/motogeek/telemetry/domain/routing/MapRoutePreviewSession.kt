package com.motogeek.telemetry.domain.routing

import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiResultItem

/**
 * Persists offered route-preview options during trip planning on the map screen
 * so inspecting a POI, pressing Back, or switching tabs never dismisses them
 * until explicitly closed or navigation starts.
 */
data class MapRoutePreviewSession(
    val previewRoutes: List<ComputedRoute> = emptyList(),
    val selectedPreviewRouteId: String? = null,
    val previewTargetWaypoints: List<RouteWaypoint> = emptyList(),
    val previewTargetName: String = "",
    val previewScenicCandidates: List<PoiResultItem> = emptyList(),
    val activeRoundtripOptions: List<RoundtripOption> = emptyList(),
    val roundtripScenicStopPois: List<PoiResultItem> = emptyList(),
    val puzzleModeEnabled: Boolean = false,
    val puzzleState: PuzzleState? = null,
    val loadedSavedRouteId: String? = null,
    val loadedSavedRouteNote: String = "",
    val enrichedRoutePois: List<EnrichedRoutePoi> = emptyList(),
    val enrichSelectedCategories: Set<OsmPoiCategory> = RouteEnrichmentEngine.DEFAULT_ENRICH_CATEGORIES
) {
    val hasOfferedRoutes: Boolean
        get() = previewRoutes.isNotEmpty()
}

enum class MapTripPlanningBackAction {
    CLOSE_SAVE_ROUTE_DRAFT,
    CLOSE_PENDING_PREVIEW_STOP,
    CLOSE_ADD_STOP_DIALOG,
    CLOSE_SAVED_ROUTES_SHEET,
    CLOSE_PREFERRED_ROADS_SHEET,
    CLOSE_POI_SHEET,
    CLOSE_MAP_CONFIG_SHEET,
    CLOSE_AUTO_POI_SHEET,
    CLOSE_ROAD_TRIP_DETAILS_SHEET,
    CLOSE_NEARBY_TRIPS_SHEET,
    CLOSE_FAVORITES_SHEET,
    CLOSE_ROADBOOK_PANEL,
    CLOSE_POI_RESULTS_LIST,
    CLOSE_IN_NAV_SEARCH,
    CLOSE_TOOLS_MENU,
    CLOSE_SELECTED_TARGET,
    KEEP_OFFERED_ROUTES,
    ALLOW_SYSTEM_BACK
}

object MapTripPlanningBackPolicy {
    fun resolveBackAction(
        hasSaveRouteDraft: Boolean = false,
        hasPendingPreviewStop: Boolean = false,
        showAddStopDialog: Boolean = false,
        showSavedRoutesSheet: Boolean = false,
        showPreferredRoadsSheet: Boolean = false,
        showPoiSheet: Boolean = false,
        showMapConfigSheet: Boolean = false,
        showAutoPoiSheet: Boolean = false,
        showRoadTripDetailsSheet: Boolean = false,
        showNearbyTripsSheet: Boolean = false,
        showFavoritesSheet: Boolean = false,
        showRoadbookPanel: Boolean = false,
        showPoiResultsList: Boolean = false,
        showInNavSearch: Boolean = false,
        showToolsMenu: Boolean = false,
        hasSelectedTarget: Boolean = false,
        hasOfferedRoutes: Boolean = false,
        isLoadingOfferedRoutes: Boolean = false
    ): MapTripPlanningBackAction = when {
        hasSaveRouteDraft -> MapTripPlanningBackAction.CLOSE_SAVE_ROUTE_DRAFT
        hasPendingPreviewStop -> MapTripPlanningBackAction.CLOSE_PENDING_PREVIEW_STOP
        showAddStopDialog -> MapTripPlanningBackAction.CLOSE_ADD_STOP_DIALOG
        showSavedRoutesSheet -> MapTripPlanningBackAction.CLOSE_SAVED_ROUTES_SHEET
        showPreferredRoadsSheet -> MapTripPlanningBackAction.CLOSE_PREFERRED_ROADS_SHEET
        showPoiSheet -> MapTripPlanningBackAction.CLOSE_POI_SHEET
        showMapConfigSheet -> MapTripPlanningBackAction.CLOSE_MAP_CONFIG_SHEET
        showAutoPoiSheet -> MapTripPlanningBackAction.CLOSE_AUTO_POI_SHEET
        showRoadTripDetailsSheet -> MapTripPlanningBackAction.CLOSE_ROAD_TRIP_DETAILS_SHEET
        showNearbyTripsSheet -> MapTripPlanningBackAction.CLOSE_NEARBY_TRIPS_SHEET
        showFavoritesSheet -> MapTripPlanningBackAction.CLOSE_FAVORITES_SHEET
        showRoadbookPanel -> MapTripPlanningBackAction.CLOSE_ROADBOOK_PANEL
        showPoiResultsList -> MapTripPlanningBackAction.CLOSE_POI_RESULTS_LIST
        showInNavSearch -> MapTripPlanningBackAction.CLOSE_IN_NAV_SEARCH
        showToolsMenu -> MapTripPlanningBackAction.CLOSE_TOOLS_MENU
        hasSelectedTarget -> MapTripPlanningBackAction.CLOSE_SELECTED_TARGET
        hasOfferedRoutes || isLoadingOfferedRoutes -> MapTripPlanningBackAction.KEEP_OFFERED_ROUTES
        else -> MapTripPlanningBackAction.ALLOW_SYSTEM_BACK
    }
}
