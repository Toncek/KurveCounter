package com.motogeek.telemetry.car

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CarRoutePoint(
    val latitude: Double,
    val longitude: Double
)

data class CarTerrainSegment(
    val points: List<CarRoutePoint>,
    val colorHex: String
)

data class CarSavedRouteItem(
    val routeId: String,
    val title: String,
    val distanceKm: Double,
    val profileCode: String
)

data class CarPoiItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val latitude: Double,
    val longitude: Double,
    val detourKm: Double? = null
)

data class CarStepItem(
    val instructionText: String,
    val turnType: String,
    val roadName: String,
    val distanceMeters: Double
)

data class CarRouteOptionItem(
    val optionId: String,
    val title: String,
    val profileCode: String,
    val profileLabel: String,
    val distanceMeters: Double,
    val durationSeconds: Long,
    val points: List<CarRoutePoint>
)

data class CarRoutingProfileItem(
    val code: String,
    val label: String,
    val isSelected: Boolean
)

data class CarNavSnapshot(
    val isNavigating: Boolean = false,
    val isSimulationMode: Boolean = false,
    val routeTitle: String = "",
    val nextInstructionText: String = "",
    val turnType: String = "STRAIGHT",
    val currentRoad: String = "",
    val distanceToNextManeuverMeters: Double = 0.0,
    val remainingDistanceMeters: Double = 0.0,
    val remainingDurationSeconds: Long = 0L,
    val currentLat: Double = 48.1486,
    val currentLon: Double = 17.1077,
    val bearingDeg: Double = 0.0,
    val routePoints: List<CarRoutePoint> = emptyList(),
    val languageCode: String = "en",
    val speedKmh: Double = 0.0,
    val autoZoomBySpeed: Boolean = true,
    val isRecalculating: Boolean = false,
    val isOffRoute: Boolean = false,
    val nextStepInstructionText: String = "",
    val nextStepTurnType: String = "STRAIGHT",
    val routeVersion: Long = 0L,
    val routeLineColorHex: String = "#00E5FF",
    val terrainSegments: List<CarTerrainSegment> = emptyList(),
    val traversedRoutePoints: List<CarRoutePoint> = emptyList(),
    val upcomingSteps: List<CarStepItem> = emptyList(),
    val isVoiceMuted: Boolean = false,
    val activeProfileCode: String = "MOTO_TWISTY",
    val canSkipWaypoint: Boolean = false,
    val showOffRouteOptions: Boolean = false,
    val lowFuelAlertText: String? = null,
    val sharpCurveAlertText: String? = null,
    val destinationLat: Double? = null,
    val destinationLon: Double? = null,
    val nextWaypointName: String = "",
    val hasIntermediateWaypoint: Boolean = false,
    val distanceToNextWaypointMeters: Double = 0.0,
    val durationToNextWaypointSeconds: Long = 0L
) {
    fun effectiveRemainingDistanceMeters(): Double =
        if (hasIntermediateWaypoint && distanceToNextWaypointMeters.isFinite() && distanceToNextWaypointMeters >= 0.0) {
            distanceToNextWaypointMeters
        } else {
            remainingDistanceMeters
        }

    fun effectiveRemainingDurationSeconds(): Long =
        if (hasIntermediateWaypoint) {
            durationToNextWaypointSeconds.coerceAtLeast(0L)
        } else {
            remainingDurationSeconds
        }
}

interface CarNavigationDelegate {
    fun onCarSessionStarted()
    fun onCarSessionStopped()
    suspend fun restoreOrRefreshRoutes(): List<CarSavedRouteItem>
    suspend fun startSavedRoute(routeId: String)
    suspend fun stopNavigation()
    suspend fun searchNearbyPois(query: String): List<CarPoiItem>
    suspend fun navigateToPoi(poi: CarPoiItem)
    suspend fun handleVoiceDestinationQuery(query: String)
    fun toggleSimulationMode(enabled: Boolean)

    suspend fun searchPlaces(query: String): List<CarPoiItem> = searchNearbyPois(query)
    suspend fun searchPoisByCategory(categoryCode: String): List<CarPoiItem> = searchNearbyPois(categoryCode)
    suspend fun getSavedPlaces(): List<CarPoiItem> = emptyList()
    suspend fun previewRoutesToPoi(poi: CarPoiItem): List<CarRouteOptionItem> = emptyList()
    suspend fun startPreviewOption(optionId: String): Boolean = false
    suspend fun addStopToActiveRoute(poi: CarPoiItem): Boolean = false
    fun toggleVoiceMuted(): Boolean = false
    fun setRoutingProfile(profileCode: String) {}
    fun getRoutingProfiles(): List<CarRoutingProfileItem> = emptyList()
    fun triggerOffRouteAction(actionCode: String) {}
}

object CarNavigationBridge {
    private val _navSnapshot = MutableStateFlow(CarNavSnapshot())
    val navSnapshot: StateFlow<CarNavSnapshot> = _navSnapshot.asStateFlow()

    @Volatile
    var delegate: CarNavigationDelegate? = null

    @Volatile
    var isCarSessionActive: Boolean = false

    @Volatile
    var styleJsonProvider: ((isDark: Boolean) -> String)? = null

    fun publishSnapshot(snapshot: CarNavSnapshot) {
        _navSnapshot.value = snapshot
    }
}
