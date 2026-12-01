package com.motogeek.telemetry.domain.navigation

import android.content.Context
import com.motogeek.telemetry.car.CarNavSnapshot
import com.motogeek.telemetry.car.CarNavigationBridge
import com.motogeek.telemetry.car.CarNavigationDelegate
import com.motogeek.telemetry.car.CarPoiItem
import com.motogeek.telemetry.car.CarRoutePoint
import com.motogeek.telemetry.car.CarSavedRouteItem
import com.motogeek.telemetry.data.local.MotoGeekDatabase
import com.motogeek.telemetry.data.local.MotoGeekRepository
import com.motogeek.telemetry.data.local.VehicleProfileType
import com.motogeek.telemetry.domain.ble.BleTelemetryManager
import com.motogeek.telemetry.domain.maps.MapStyleBuilder
import com.motogeek.telemetry.domain.maps.MapVisualTheme
import com.motogeek.telemetry.domain.maps.OfflineMapManager
import com.motogeek.telemetry.domain.maps.PassiveGpxOverlay
import com.motogeek.telemetry.domain.poi.FoursquarePoiProvider
import com.motogeek.telemetry.domain.poi.GooglePlacesAlongRouteClient
import com.motogeek.telemetry.domain.poi.OpenTripMapPoiProvider
import com.motogeek.telemetry.domain.poi.OsmCorridorPoiFinder
import com.motogeek.telemetry.domain.poi.OsmFreeSearchClient
import com.motogeek.telemetry.domain.routing.BrouterRoutingEngine
import com.motogeek.telemetry.domain.routing.BrouterSegmentManager
import com.motogeek.telemetry.domain.routing.ComputedRoute
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.RoundtripPlannerEngine
import com.motogeek.telemetry.domain.routing.RoutePlannerEngine
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.domain.routing.RouteWaypoint
import com.motogeek.telemetry.domain.routing.RoutingProfile
import com.motogeek.telemetry.domain.sync.DriveSyncScheduler
import com.motogeek.telemetry.service.LiveTelemetryState
import com.motogeek.telemetry.service.RideSimulatorEngine
import com.motogeek.telemetry.service.TelemetryForegroundService
import com.motogeek.telemetry.service.TelemetryPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Application-scoped coordinator so ActiveNavigationController, Android Auto CarNavigationBridge,
 * Boot/Crash recovery, Simulator, and Live Telemetry remain operational even when MainActivity is closed
 * (e.g. cold-starting KurveCarAppService directly from Android Auto).
 */
class KurveAppCoordinator private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val database = MotoGeekDatabase.getDatabase(appContext)
    val telemetryPrefs = TelemetryPreferences(appContext)
    val repository = MotoGeekRepository(database.motoGeekDao(), database)
    val offlineMapManager = OfflineMapManager(appContext)
    val routePlannerEngine = RoutePlannerEngine(appContext)
    val navigationController = ActiveNavigationController(appContext, repository)
    val bleTelemetryManager = BleTelemetryManager(appContext)
    val openTripMapProvider = OpenTripMapPoiProvider(appContext)
    val foursquareProvider = FoursquarePoiProvider(appContext)
    val googlePlacesClient = GooglePlacesAlongRouteClient(appContext)
    val osmFreeSearchClient = OsmFreeSearchClient(
        offlinePoiProvider = offlineMapManager.offlinePoiProvider,
        cacheDir = com.motogeek.telemetry.domain.maps.PersistentStorageManager.poiCacheDir(appContext)
    )
    val roundtripPlannerEngine = RoundtripPlannerEngine(
        routePlannerEngine = routePlannerEngine,
        osmSearchClient = osmFreeSearchClient
    )

    private val simulatorEngine = RideSimulatorEngine()
    private var simulatorJob: Job? = null

    private val _isDemoMode = MutableStateFlow(false)
    val isDemoMode: StateFlow<Boolean> = _isDemoMode.asStateFlow()

    private val _passiveOverlays = MutableStateFlow<List<PassiveGpxOverlay>>(emptyList())
    val passiveOverlays: StateFlow<List<PassiveGpxOverlay>> = _passiveOverlays.asStateFlow()

    val liveTelemetryState: StateFlow<LiveTelemetryState> = combine(
        TelemetryForegroundService.state,
        simulatorEngine.simState,
        _isDemoMode
    ) { realState, simState, demoMode ->
        if (demoMode) simState else realState
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = LiveTelemetryState()
    )

    init {
        telemetryPrefs.refreshFlow()
        osmFreeSearchClient.setMaxCacheSizeMb(telemetryPrefs.poiCacheMaxMb)
        osmFreeSearchClient.isOnlineAllowedProvider = {
            com.motogeek.telemetry.service.NetworkPolicyGuard.checkOnlineAllowed(appContext)
        }
        osmFreeSearchClient.countryCodeResolver = { lat, lon ->
            routePlannerEngine.borderDetector.detectCountry(lat, lon)?.code
        }
        reloadPassiveOverlays()
        registerCarBridge()
        startNavigationAndCarFeed()
    }

    fun reloadPassiveOverlays() {
        scope.launch(Dispatchers.IO) {
            _passiveOverlays.value = offlineMapManager.loadPassiveOverlays()
        }
    }

    fun togglePassiveOverlayVisibility(overlayId: String) {
        _passiveOverlays.update { list ->
            list.map { if (it.id == overlayId) it.copy(isVisible = !it.isVisible) else it }
        }
    }

    fun startDemoMode() {
        _isDemoMode.value = true
        simulatorJob?.cancel()
        simulatorJob = scope.launch {
            simulatorEngine.startSimulation()
        }
    }

    fun stopDemoMode() {
        simulatorJob?.cancel()
        simulatorEngine.stopSimulation()
        _isDemoMode.value = false
    }

    private fun registerCarBridge() {
        CarNavigationBridge.styleJsonProvider = { isDark ->
            val theme = if (isDark) MapVisualTheme.NIGHT else MapVisualTheme.DAY
            val localVectorPm = offlineMapManager.listLocalMapEntries()
                .firstOrNull { it.kind == "PMTILES" }?.file
            val localSrtmPm = offlineMapManager.listLocalMapEntries()
                .firstOrNull { it.kind == "SRTM_PMTILES" }?.file
            val mapsforgeUrl = offlineMapManager.resolveActiveMapsforgeTileUrl(theme)
            MapStyleBuilder.buildStyleJson(
                theme = theme,
                localVectorPmtiles = localVectorPm,
                localSrtmPmtiles = localSrtmPm,
                localMapsforgeTileUrl = mapsforgeUrl
            )
        }

        CarNavigationBridge.delegate = object : CarNavigationDelegate {
            override fun onCarSessionStarted() {
                scope.launch(Dispatchers.IO) {
                    if (telemetryPrefs.autoSwitchCarOnAndroidAuto) {
                        val bikes = repository.getAllMotorcycles().firstOrNull().orEmpty()
                        val active = repository.getActiveMotorcycle()
                        val carBike = bikes.firstOrNull {
                            it.resolvedProfileType() == VehicleProfileType.CAR
                        }
                        if (carBike != null && active?.id != carBike.id) {
                            repository.selectActiveMotorcycle(carBike.id)
                        }
                    }
                    DriveSyncScheduler.syncNow(appContext)
                    navigationController.restoreFromDatabaseIfActive()
                    if (telemetryPrefs.simulationModeEnabled && !_isDemoMode.value) {
                        kotlinx.coroutines.withContext(Dispatchers.Main) {
                            startDemoMode()
                        }
                    }
                }
            }

            override fun onCarSessionStopped() {}

            override suspend fun restoreOrRefreshRoutes(): List<CarSavedRouteItem> {
                DriveSyncScheduler.syncNow(appContext)
                return repository.getActivePlannedRoutesList().map {
                    CarSavedRouteItem(
                        routeId = it.routeId,
                        title = it.name,
                        distanceKm = it.distanceMeters / 1000.0,
                        profileCode = it.routingProfile
                    )
                }
            }

            override suspend fun startSavedRoute(routeId: String) {
                val entity = repository.getPlannedRouteById(routeId) ?: return
                val jsonCodec = Json { ignoreUnknownKeys = true }
                val wps = runCatching { jsonCodec.decodeFromString<List<RouteWaypoint>>(entity.waypointsJson) }
                    .getOrDefault(emptyList())
                val pts = PolylineCodec.decode(entity.encodedPolyline)
                val instructions = BrouterRoutingEngine.buildGeometryInstructions(pts)
                val route = ComputedRoute(
                    routeId = entity.routeId,
                    name = entity.name,
                    profileCode = entity.routingProfile,
                    waypoints = wps,
                    points = pts,
                    instructions = instructions,
                    distanceMeters = entity.distanceMeters,
                    durationSeconds = entity.durationSeconds,
                    elevationGainMeters = entity.elevationGainMeters,
                    encodedPolyline = entity.encodedPolyline
                )
                val vehicleId = repository.getActiveMotorcycle()?.id.orEmpty()
                navigationController.startNavigation(route, vehicleId)
            }

            override suspend fun stopNavigation() {
                navigationController.stopNavigation(stopTelemetryRecording = true)
            }

            override suspend fun searchNearbyPois(query: String): List<CarPoiItem> {
                val nav = navigationController.state.value
                val live = liveTelemetryState.value
                val lat = live.latitude.takeIf { it != 0.0 } ?: 48.1486
                val lon = live.longitude.takeIf { it != 0.0 } ?: 17.1077
                val savedCorridor = OsmCorridorPoiFinder.filterCorridorPois(
                    waypoints = repository.getActiveSavedWaypointsList(),
                    remainingRoute = nav.routePoints.ifEmpty { listOf(RoutePoint(lat, lon)) },
                    corridorMeters = telemetryPrefs.poiDetourThresholdMeters.toDouble()
                )
                val freeSearch = if (query.isNotBlank()) {
                    osmFreeSearchClient.searchPlaces(query, nearLat = lat, nearLon = lon, limit = 6).getOrDefault(emptyList())
                } else emptyList()
                val otm = openTripMapProvider.searchAlongRoute(lat, lon).getOrDefault(emptyList())
                val combined = (freeSearch + savedCorridor + otm).distinctBy { it.id }.take(6)
                return combined.map {
                    CarPoiItem(
                        id = it.id,
                        title = it.name,
                        subtitle = it.category.ifBlank { it.address },
                        latitude = it.latitude,
                        longitude = it.longitude,
                        detourKm = it.detourDistanceMeters?.let { m -> m / 1000.0 }
                    )
                }
            }

            override suspend fun navigateToPoi(poi: CarPoiItem) {
                val live = liveTelemetryState.value
                val startLat = live.latitude.takeIf { it != 0.0 } ?: 48.1486
                val startLon = live.longitude.takeIf { it != 0.0 } ?: 17.1077
                val wps = listOf(
                    RouteWaypoint("car_start", startLat, startLon, "Origin"),
                    RouteWaypoint("car_poi_${poi.id}", poi.latitude, poi.longitude, poi.title)
                )
                val res = routePlannerEngine.planMixedRoute(wps, RoutingProfile.CAR_FASTEST, poi.title)
                if (res.isSuccess) {
                    val vehicleId = repository.getActiveMotorcycle()?.id.orEmpty()
                    navigationController.startNavigation(res.getOrThrow(), vehicleId)
                }
            }

            override suspend fun handleVoiceDestinationQuery(query: String) {
                val pois = searchNearbyPois(query)
                pois.firstOrNull()?.let { navigateToPoi(it) }
            }

            override fun toggleSimulationMode(enabled: Boolean) {
                if (enabled) startDemoMode() else stopDemoMode()
                telemetryPrefs.simulationModeEnabled = enabled
            }
        }
    }

    private fun startNavigationAndCarFeed() {
        val activeVehicleFlow = repository.getActiveMotorcycleFlow()
        val settingsFlow = TelemetryPreferences.settingsFlow

        val cachedVehicle = MutableStateFlow<com.motogeek.telemetry.data.local.MotorcycleEntity?>(null)
        val cachedFuelLogs = MutableStateFlow<List<com.motogeek.telemetry.data.local.FuelLogEntity>>(emptyList())
        val cachedCorners = MutableStateFlow<List<com.motogeek.telemetry.data.local.CornerEventEntity>>(emptyList())

        // Keep active vehicle + fuel logs + historical CornerEventEntity synced off the Main thread
        scope.launch(Dispatchers.IO) {
            activeVehicleFlow.collect { bike ->
                cachedVehicle.value = bike
                if (bike == null) {
                    cachedFuelLogs.value = emptyList()
                    cachedCorners.value = emptyList()
                } else {
                    cachedFuelLogs.value = runCatching {
                        repository.getFuelLogsForMotorcycleList(bike.id)
                    }.getOrDefault(emptyList())
                    cachedCorners.value = runCatching {
                        repository.getRideSessionsForMotorcycleList(bike.id)
                            .take(15)
                            .flatMap { ride -> repository.getCornerEventsListForRide(ride.rideId) }
                    }.getOrDefault(emptyList())
                }
            }
        }

        // Feed GPS location updates into ActiveNavigationController without feeding back on navigationController.state
        scope.launch(Dispatchers.IO) {
            liveTelemetryState
                .distinctUntilChangedBy { Triple(it.latitude, it.longitude, it.currentSpeedKmh) }
                .collect { live ->
                    if (live.latitude != 0.0 && live.longitude != 0.0) {
                        scope.launch(Dispatchers.IO) {
                            BrouterSegmentManager.ensureLocalDataForPoint(appContext, live.latitude, live.longitude)
                            runCatching {
                                osmFreeSearchClient.prefetchCoreCategories(
                                    centerLat = live.latitude,
                                    centerLon = live.longitude,
                                    radiusMeters = 20_000
                                )
                            }
                        }
                        navigationController.onLocationUpdate(
                            lat = live.latitude,
                            lon = live.longitude,
                            speedKmh = live.currentSpeedKmh,
                            activeVehicle = cachedVehicle.value,
                            fuelLogs = cachedFuelLogs.value,
                            historicalCorners = cachedCorners.value,
                            passiveOverlays = _passiveOverlays.value
                        )
                    }
                }
        }

        // Publish read-only CarNavSnapshot to Android Auto bridge
        scope.launch(Dispatchers.Default) {
            combine(
                liveTelemetryState,
                navigationController.state,
                isDemoMode,
                settingsFlow
            ) { live, nav, demo, settings ->
                CarNavSnapshot(
                    isNavigating = nav.isNavigating,
                    isSimulationMode = demo,
                    routeTitle = nav.routeName,
                    nextInstructionText = nav.nextInstruction?.text.orEmpty(),
                    turnType = nav.nextInstruction?.turnType ?: "STRAIGHT",
                    currentRoad = nav.nextInstruction?.roadName.orEmpty(),
                    distanceToNextManeuverMeters = nav.distanceToNextManeuverMeters,
                    remainingDistanceMeters = nav.remainingDistanceMeters,
                    remainingDurationSeconds = nav.remainingDurationSeconds,
                    currentLat = live.latitude.takeIf { it != 0.0 } ?: nav.routePoints.firstOrNull()?.latitude ?: 48.1486,
                    currentLon = live.longitude.takeIf { it != 0.0 } ?: nav.routePoints.firstOrNull()?.longitude ?: 17.1077,
                    bearingDeg = live.bearingDeg,
                    routePoints = nav.routePoints.map { CarRoutePoint(it.latitude, it.longitude) },
                    languageCode = settings.appLanguageCode
                )
            }.collect { carSnap ->
                CarNavigationBridge.publishSnapshot(carSnap)
            }
        }
    }

    companion object {
        @Volatile
        private var INSTANCE: KurveAppCoordinator? = null

        fun getInstance(context: Context): KurveAppCoordinator {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: KurveAppCoordinator(context).also { INSTANCE = it }
            }
        }
    }
}
