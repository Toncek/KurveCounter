package com.motogeek.telemetry.domain.navigation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.motogeek.telemetry.R
import com.motogeek.telemetry.car.CarNavSnapshot
import com.motogeek.telemetry.car.CarNavigationBridge
import com.motogeek.telemetry.car.CarNavigationDelegate
import com.motogeek.telemetry.car.CarPoiItem
import com.motogeek.telemetry.car.CarRouteGeometryOptimizer
import com.motogeek.telemetry.car.CarRouteOptionItem
import com.motogeek.telemetry.car.CarRoutePoint
import com.motogeek.telemetry.car.CarRoutingProfileItem
import com.motogeek.telemetry.car.CarSavedRouteItem
import com.motogeek.telemetry.car.CarStepItem
import com.motogeek.telemetry.car.CarTerrainSegment
import com.motogeek.telemetry.data.local.MotoGeekDatabase
import com.motogeek.telemetry.data.local.MotoGeekRepository
import com.motogeek.telemetry.data.local.VehicleProfileType
import com.motogeek.telemetry.domain.ble.BleTelemetryManager
import com.motogeek.telemetry.domain.ble.ObdErrorTracker
import com.motogeek.telemetry.domain.ble.ObdOdometerSyncPolicy
import com.motogeek.telemetry.domain.maps.MapStyleBuilder
import com.motogeek.telemetry.domain.maps.MapVisualTheme
import com.motogeek.telemetry.domain.maps.OfflineMapManager
import com.motogeek.telemetry.domain.maps.PassiveGpxOverlay
import com.motogeek.telemetry.domain.poi.FoursquarePoiProvider
import com.motogeek.telemetry.domain.poi.GooglePlacesAlongRouteClient
import com.motogeek.telemetry.domain.poi.OpenTripMapPoiProvider
import com.motogeek.telemetry.domain.poi.OsmCorridorPoiFinder
import com.motogeek.telemetry.domain.poi.OsmFreeSearchClient
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.domain.routing.BrouterRoutingEngine
import com.motogeek.telemetry.domain.routing.BrouterSegmentManager
import com.motogeek.telemetry.domain.routing.ComputedRoute
import com.motogeek.telemetry.domain.routing.EnrichedRoutePoiCache
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.RoundtripPlannerEngine
import com.motogeek.telemetry.domain.routing.RouteInstructionLocalization
import com.motogeek.telemetry.domain.routing.RoutePlannerEngine
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.domain.routing.RouteTerrainSegment
import com.motogeek.telemetry.domain.routing.RouteWaypoint
import com.motogeek.telemetry.domain.routing.RoutingProfile
import com.motogeek.telemetry.domain.sync.DriveSyncScheduler
import com.motogeek.telemetry.service.LiveTelemetryState
import com.motogeek.telemetry.service.RideSimulatorEngine
import com.motogeek.telemetry.service.SettingsSnapshot
import com.motogeek.telemetry.service.TelemetryForegroundService
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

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
    val enrichedRoutePoiCache = EnrichedRoutePoiCache(appContext)

    private val simulatorEngine = RideSimulatorEngine()
    private val obdErrorTracker = ObdErrorTracker()
    private var simulatorJob: Job? = null

    private val _isDemoMode = MutableStateFlow(false)
    val isDemoMode: StateFlow<Boolean> = _isDemoMode.asStateFlow()

    private val _passiveOverlays = MutableStateFlow<List<PassiveGpxOverlay>>(emptyList())
    val passiveOverlays: StateFlow<List<PassiveGpxOverlay>> = _passiveOverlays.asStateFlow()

    private val _activeRouteEnrichedPois = MutableStateFlow<List<PoiResultItem>>(enrichedRoutePoiCache.load())
    val activeRouteEnrichedPois: StateFlow<List<PoiResultItem>> = _activeRouteEnrichedPois.asStateFlow()

    private val carFallbackLocationFlow = MutableStateFlow<LiveTelemetryState?>(null)
    private var carFusedLocationClient: FusedLocationProviderClient? = null
    private var carLocationCallback: LocationCallback? = null
    private val carPreviewRouteCache = ConcurrentHashMap<String, ComputedRoute>()

    val liveTelemetryState: StateFlow<LiveTelemetryState> = combine(
        TelemetryForegroundService.state,
        simulatorEngine.simState,
        _isDemoMode,
        carFallbackLocationFlow
    ) { realState, simState, demoMode, carFallback ->
        when {
            demoMode -> simState
            realState.latitude == 0.0 && realState.longitude == 0.0 && carFallback != null -> carFallback
            else -> realState
        }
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
        startObdOdometerAutoSync()
        startObdErrorAutoTracking()
        scope.launch(Dispatchers.IO) {
            val imported = com.motogeek.telemetry.domain.maps.PersistentStorageManager
                .importStagedOfflineFilesFromPublicDownloads(appContext)
            if (imported > 0) {
                runCatching { offlineMapManager.resolveActiveMapsforgeTileUrl(MapVisualTheme.DAY) }
            }
        }
        scope.launch(Dispatchers.IO) {
            var lastAutoMapCheckMs = 0L
            TelemetryForegroundService.state.collect { st ->
                val now = System.currentTimeMillis()
                if (now - lastAutoMapCheckMs < 30_000L) return@collect
                val lat = st.latitude
                val lon = st.longitude
                if (!lat.isFinite() || !lon.isFinite() || (lat == 0.0 && lon == 0.0)) return@collect
                lastAutoMapCheckMs = now
                val switched = runCatching {
                    offlineMapManager.autoSelectMapsforgeMapForLocation(lat, lon)
                }.getOrNull()
                if (switched != null) {
                    runCatching { offlineMapManager.resolveActiveMapsforgeTileUrl(MapVisualTheme.DAY) }
                }
            }
        }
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

    fun setActiveRouteEnrichedPois(routeId: String?, pois: List<PoiResultItem>) {
        val cleaned = pois
            .filter { it.canPlotOnOsmMap }
            .distinctBy { it.id }
            .take(40)
        _activeRouteEnrichedPois.value = cleaned
        enrichedRoutePoiCache.save(routeId, cleaned)
    }

    fun clearActiveRouteEnrichedPois() {
        _activeRouteEnrichedPois.value = emptyList()
        enrichedRoutePoiCache.clear()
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
                startCarLocationFallback()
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

            override fun onCarSessionStopped() {
                stopCarLocationFallback()
            }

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
                val instructions = BrouterRoutingEngine.buildGeometryInstructions(pts, telemetryPrefs.appLanguageCode)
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
                return if (query.isBlank()) {
                    getSavedPlaces().take(6)
                } else {
                    searchPlaces(query).take(6)
                }
            }

            override suspend fun searchPlaces(query: String): List<CarPoiItem> {
                val trimmed = query.trim()
                if (trimmed.isEmpty()) return emptyList()
                val (nearLat, nearLon) = currentCarAnchorLatLon()
                val osmMatches = osmFreeSearchClient.searchPlaces(
                    query = trimmed,
                    nearLat = nearLat,
                    nearLon = nearLon,
                    limit = 8
                ).getOrDefault(emptyList())
                val savedMatches = repository.getActiveSavedWaypointsList()
                    .filter { wp ->
                        !wp.isDeleted && (
                            wp.name.contains(trimmed, ignoreCase = true) ||
                                wp.category.contains(trimmed, ignoreCase = true) ||
                                wp.note.contains(trimmed, ignoreCase = true)
                            )
                    }
                    .map { wp ->
                        val distM = GeoUtils.distanceMeters(nearLat, nearLon, wp.latitude, wp.longitude)
                        PoiResultItem(
                            id = wp.waypointId,
                            name = wp.name,
                            category = wp.category,
                            address = wp.note,
                            latitude = wp.latitude,
                            longitude = wp.longitude,
                            source = com.motogeek.telemetry.domain.poi.PoiLayerSource.OSM_CORRIDOR,
                            distanceMeters = distM
                        )
                    }
                    .sortedBy { it.distanceMeters ?: Double.MAX_VALUE }

                return (savedMatches + osmMatches)
                    .distinctBy { it.id }
                    .take(10)
                    .map { toCarPoiItem(it, nearLat, nearLon) }
            }

            override suspend fun searchPoisByCategory(categoryCode: String): List<CarPoiItem> {
                val category = resolveOsmPoiCategory(categoryCode) ?: return searchPlaces(categoryCode)
                val (lat, lon) = currentCarAnchorLatLon()
                val nav = navigationController.state.value
                val remainingRoute = if (nav.isNavigating && nav.routePoints.size >= 2) {
                    val split = nav.currentRoutePointIndex.coerceIn(0, nav.routePoints.lastIndex)
                    nav.routePoints.subList(split, nav.routePoints.size)
                } else {
                    emptyList()
                }

                val liveResults = osmFreeSearchClient.searchCategoryNoKey(
                    category = category,
                    centerLat = lat,
                    centerLon = lon,
                    radiusMeters = 20_000,
                    routePolyline = remainingRoute,
                    limit = 12
                ).getOrDefault(emptyList())

                val corridorPois = if (remainingRoute.size >= 2) {
                    val cachedNear = osmFreeSearchClient.getCachedPoisInRadius(
                        categories = setOf(category),
                        centerLat = lat,
                        centerLon = lon,
                        radiusMeters = 25_000,
                        limit = 25
                    ).mapNotNull { item ->
                        val (lineDistM, _) = GeoUtils.minDistanceToPolylineMeters(item.latitude, item.longitude, remainingRoute)
                        val maxCorridor = telemetryPrefs.poiDetourThresholdMeters.toDouble().coerceAtLeast(1_200.0)
                        if (lineDistM.isFinite() && lineDistM <= maxCorridor) {
                            item.copy(detourDistanceMeters = item.detourDistanceMeters ?: (lineDistM * 2.0))
                        } else {
                            null
                        }
                    }
                    val savedCorridor = OsmCorridorPoiFinder.filterCorridorPois(
                        waypoints = repository.getActiveSavedWaypointsList(),
                        remainingRoute = remainingRoute,
                        corridorMeters = telemetryPrefs.poiDetourThresholdMeters.toDouble()
                    ).filter { it.category.equals(category.code, ignoreCase = true) }
                    savedCorridor + cachedNear
                } else {
                    emptyList()
                }

                return (liveResults + corridorPois)
                    .distinctBy { it.id }
                    .sortedBy { it.detourDistanceMeters ?: it.distanceMeters ?: Double.MAX_VALUE }
                    .take(10)
                    .map { toCarPoiItem(it, lat, lon) }
            }

            override suspend fun getSavedPlaces(): List<CarPoiItem> {
                val (lat, lon) = currentCarAnchorLatLon()
                return repository.getActiveSavedWaypointsList()
                    .filter { !it.isDeleted }
                    .map { wp ->
                        val distM = GeoUtils.distanceMeters(lat, lon, wp.latitude, wp.longitude)
                        wp to distM
                    }
                    .sortedBy { it.second }
                    .map { (wp, distM) ->
                        val distLabel = PoiResultItem.formatMetersCompact(distM, telemetryPrefs.distanceUnit)
                        val catOrNote = wp.note.ifBlank { wp.category }.trim()
                        val subtitle = listOf(distLabel, catOrNote).filter { it.isNotBlank() }.joinToString(" • ")
                        CarPoiItem(
                            id = wp.waypointId,
                            title = wp.name,
                            subtitle = subtitle,
                            latitude = wp.latitude,
                            longitude = wp.longitude
                        )
                    }
            }

            override suspend fun previewRoutesToPoi(poi: CarPoiItem): List<CarRouteOptionItem> {
                val (startLat, startLon) = currentCarAnchorLatLon()
                val lang = AppLang.fromCode(telemetryPrefs.appLanguageCode)
                val originLabel = when (lang) {
                    AppLang.SK -> "Štart"
                    AppLang.TH -> "จุดเริ่มต้น"
                    AppLang.EN -> "Origin"
                }
                val defaultRouteName = when (lang) {
                    AppLang.SK -> "Trasa"
                    AppLang.TH -> "เส้นทาง"
                    AppLang.EN -> "Route"
                }
                val wps = listOf(
                    RouteWaypoint("car_start", startLat, startLon, originLabel),
                    RouteWaypoint("car_poi_${poi.id}", poi.latitude, poi.longitude, poi.title)
                )
                val activeProfile = RoutingProfile.fromCode(telemetryPrefs.defaultRoutingProfile)
                val routeName = poi.title.ifBlank { defaultRouteName }
                val optionsResult = routePlannerEngine.planRouteOptions(
                    waypoints = wps,
                    primaryProfile = activeProfile,
                    routeName = routeName,
                    maxOptions = 3,
                    isCar = !activeProfile.usesBrouter,
                    avoidBorders = telemetryPrefs.avoidBorderCrossings
                )
                var routes = optionsResult.getOrDefault(emptyList()).take(3)
                if (routes.isEmpty()) {
                    val primaryFallback = routePlannerEngine.planMixedRoute(
                        waypoints = wps,
                        defaultProfile = activeProfile,
                        routeName = routeName,
                        avoidBorders = telemetryPrefs.avoidBorderCrossings
                    )
                    routes = if (primaryFallback.isSuccess) {
                        listOf(primaryFallback.getOrThrow())
                    } else if (activeProfile != RoutingProfile.CAR_FASTEST) {
                        routePlannerEngine.planMixedRoute(
                            waypoints = wps,
                            defaultProfile = RoutingProfile.CAR_FASTEST,
                            routeName = routeName,
                            avoidBorders = telemetryPrefs.avoidBorderCrossings
                        ).getOrNull()?.let { listOf(it) }.orEmpty()
                    } else {
                        emptyList()
                    }
                }
                if (routes.isEmpty()) return emptyList()

                carPreviewRouteCache.clear()
                val langCode = telemetryPrefs.appLanguageCode
                return routes.mapIndexed { idx, route ->
                    val baseId = route.routeId.ifBlank { "car_opt_$idx" }
                    val optionId = if (carPreviewRouteCache.containsKey(baseId)) "${baseId}_$idx" else baseId
                    carPreviewRouteCache[optionId] = route
                    val profile = RoutingProfile.fromCode(route.profileCode)
                    val profileLabel = localizedRoutingProfileLabel(profile, langCode)
                    val optionTitle = route.localizedOptionLabel(langCode, fallback = profileLabel)
                    CarRouteOptionItem(
                        optionId = optionId,
                        title = optionTitle,
                        profileCode = route.profileCode,
                        profileLabel = profileLabel,
                        distanceMeters = route.distanceMeters,
                        durationSeconds = route.durationSeconds,
                        points = CarRouteGeometryOptimizer.simplifyForCarDisplay(
                            route.points.map { CarRoutePoint(it.latitude, it.longitude) }
                        )
                    )
                }
            }

            override suspend fun startPreviewOption(optionId: String): Boolean {
                val route = carPreviewRouteCache[optionId] ?: return false
                val vehicleId = repository.getActiveMotorcycle()?.id.orEmpty()
                navigationController.startNavigation(route, vehicleId)
                return true
            }

            override suspend fun addStopToActiveRoute(poi: CarPoiItem): Boolean {
                if (!navigationController.state.value.isNavigating) return false
                val (lat, lon) = currentCarAnchorLatLon()
                val stopFallback = when (AppLang.fromCode(telemetryPrefs.appLanguageCode)) {
                    AppLang.SK -> "Zastávka"
                    AppLang.TH -> "จุดแวะพัก"
                    AppLang.EN -> "Stop"
                }
                val res = navigationController.addStopWhileRiding(
                    stopName = poi.title.ifBlank { stopFallback },
                    lat = poi.latitude,
                    lon = poi.longitude,
                    strategy = StopInsertStrategy.OPTIMAL_DETOUR,
                    currentLat = lat,
                    currentLon = lon
                )
                return res.isSuccess
            }

            override fun toggleVoiceMuted(): Boolean {
                return navigationController.toggleVoiceGuidanceMuted()
            }

            override fun setRoutingProfile(profileCode: String) {
                telemetryPrefs.defaultRoutingProfile = RoutingProfile.fromCode(profileCode).code
            }

            override fun getRoutingProfiles(): List<CarRoutingProfileItem> {
                val activeCode = telemetryPrefs.defaultRoutingProfile
                val langCode = telemetryPrefs.appLanguageCode
                val profiles = listOf(
                    RoutingProfile.CAR_FASTEST,
                    RoutingProfile.CAR_SHORTEST,
                    RoutingProfile.MOTO_TWISTY,
                    RoutingProfile.MOTO_FAST,
                    RoutingProfile.OFFROAD_ENDURO
                )
                return profiles.map { profile ->
                    CarRoutingProfileItem(
                        code = profile.code,
                        label = localizedRoutingProfileLabel(profile, langCode),
                        isSelected = profile.code.equals(activeCode, ignoreCase = true)
                    )
                }
            }

            override fun triggerOffRouteAction(actionCode: String) {
                val action = when (actionCode.trim().uppercase()) {
                    "RECALCULATE" -> OffRouteAction.NEW_ROUTE
                    "REJOIN" -> OffRouteAction.REJOIN_ORIGINAL
                    "SKIP_WAYPOINT" -> OffRouteAction.SKIP_WAYPOINT
                    "RETURN_TO_MISSED" -> OffRouteAction.RETURN_TO_MISSED
                    "KEEP_ORIGINAL" -> OffRouteAction.KEEP_ORIGINAL
                    else -> return
                }
                val (lat, lon) = currentCarAnchorLatLon()
                navigationController.handleOffRouteAction(action, lat, lon)
            }

            override suspend fun navigateToPoi(poi: CarPoiItem) {
                val (startLat, startLon) = currentCarAnchorLatLon()
                val wps = listOf(
                    RouteWaypoint("car_start", startLat, startLon, "Origin"),
                    RouteWaypoint("car_poi_${poi.id}", poi.latitude, poi.longitude, poi.title)
                )
                val activeProfile = RoutingProfile.fromCode(telemetryPrefs.defaultRoutingProfile)
                val res = routePlannerEngine.planMixedRoute(wps, activeProfile, poi.title)
                if (res.isSuccess) {
                    val vehicleId = repository.getActiveMotorcycle()?.id.orEmpty()
                    navigationController.startNavigation(res.getOrThrow(), vehicleId)
                }
            }

            override suspend fun handleVoiceDestinationQuery(query: String) {
                val pois = searchPlaces(query)
                pois.firstOrNull()?.let { navigateToPoi(it) }
            }

            override fun toggleSimulationMode(enabled: Boolean) {
                if (enabled) startDemoMode() else stopDemoMode()
                telemetryPrefs.simulationModeEnabled = enabled
            }
        }
    }

    private fun startCarLocationFallback() {
        val hasFine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return

        if (!TelemetryForegroundService.state.value.isRiding) {
            try {
                val intent = Intent(appContext, TelemetryForegroundService::class.java).apply {
                    action = TelemetryForegroundService.ACTION_START_MONITORING
                }
                ContextCompat.startForegroundService(appContext, intent)
            } catch (_: Exception) {
            }
        }

        if (carLocationCallback != null) return
        val client = carFusedLocationClient ?: LocationServices.getFusedLocationProviderClient(appContext).also {
            carFusedLocationClient = it
        }
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { updateCarFallbackLocation(it) }
            }
        }
        carLocationCallback = callback

        try {
            client.lastLocation.addOnSuccessListener { loc ->
                if (loc != null) {
                    updateCarFallbackLocation(loc)
                }
            }
            val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
                .setMinUpdateIntervalMillis(500L)
                .build()
            client.requestLocationUpdates(req, callback, Looper.getMainLooper())
        } catch (_: SecurityException) {
            carLocationCallback = null
        } catch (_: Exception) {
            carLocationCallback = null
        }
    }

    private fun stopCarLocationFallback() {
        val cb = carLocationCallback ?: return
        carLocationCallback = null
        try {
            carFusedLocationClient?.removeLocationUpdates(cb)
        } catch (_: Exception) {
        }
    }

    private fun updateCarFallbackLocation(loc: Location) {
        val lat = loc.latitude
        val lon = loc.longitude
        if (!lat.isFinite() || !lon.isFinite() || (lat == 0.0 && lon == 0.0)) return
        val speedKmh = if (loc.hasSpeed()) (loc.speed * 3.6).coerceAtLeast(0.0) else 0.0
        val bearingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else 0.0
        val alt = if (loc.hasAltitude()) loc.altitude else 0.0
        carFallbackLocationFlow.value = LiveTelemetryState(
            latitude = lat,
            longitude = lon,
            currentSpeedKmh = speedKmh,
            bearingDeg = bearingDeg,
            altitudeMeters = alt
        )
    }

    private fun currentCarAnchorLatLon(): Pair<Double, Double> {
        val live = liveTelemetryState.value
        val nav = navigationController.state.value
        val lat = live.latitude.takeIf { it != 0.0 }
            ?: telemetryPrefs.lastKnownGpsLat.takeIf { it.isFinite() && it != 0.0 }
            ?: nav.routePoints.firstOrNull()?.latitude
            ?: 48.1486
        val lon = live.longitude.takeIf { it != 0.0 }
            ?: telemetryPrefs.lastKnownGpsLon.takeIf { it.isFinite() && it != 0.0 }
            ?: nav.routePoints.firstOrNull()?.longitude
            ?: 17.1077
        return lat to lon
    }

    private fun resolveOsmPoiCategory(categoryCode: String): OsmPoiCategory? {
        return when (categoryCode.trim().uppercase()) {
            "FUEL" -> OsmPoiCategory.FUEL
            "CAFE", "COFFEE" -> OsmPoiCategory.CAFE
            "RESTAURANT", "FOOD" -> OsmPoiCategory.RESTAURANT
            "PARKING" -> OsmPoiCategory.PARKING
            "VIEWPOINT" -> OsmPoiCategory.VIEWPOINT
            "SIGHTS" -> OsmPoiCategory.SIGHTS
            "HOTEL" -> OsmPoiCategory.HOTEL
            "MOTO_SHOP", "SHOP" -> OsmPoiCategory.MOTO_SHOP
            "HOSPITAL", "MEDICAL" -> OsmPoiCategory.HOSPITAL
            else -> OsmPoiCategory.entries.firstOrNull { it.code.equals(categoryCode.trim(), ignoreCase = true) }
        }
    }

    private fun toCarPoiItem(item: PoiResultItem, anchorLat: Double, anchorLon: Double): CarPoiItem {
        val distM = item.distanceMeters?.takeIf { it.isFinite() && it >= 0.0 }
            ?: GeoUtils.distanceMeters(anchorLat, anchorLon, item.latitude, item.longitude)
        val distStr = PoiResultItem.formatMetersCompact(distM, telemetryPrefs.distanceUnit)
        val detail = item.category.ifBlank { item.address }.trim()
        val subtitle = listOf(distStr, detail).filter { it.isNotBlank() }.joinToString(" • ")
        return CarPoiItem(
            id = item.id,
            title = item.formattedBilingualName().ifBlank { item.name },
            subtitle = subtitle,
            latitude = item.latitude,
            longitude = item.longitude,
            detourKm = (item.detourMeters ?: item.detourDistanceMeters)?.let { it / 1000.0 }
        )
    }

    private fun localizedRoutingProfileLabel(profile: RoutingProfile, langCode: String): String {
        return profile.label(langCode)
    }

    private fun startObdOdometerAutoSync() {
        scope.launch(Dispatchers.IO) {
            var lastSyncedBikeId: String? = null
            var lastSyncedOdoKm: Double? = null
            var lastSyncedAtMs = 0L
            var lastLoggedBikeId: String? = null

            bleTelemetryManager.snapshot
                .mapNotNull { it.obd2?.odometerKm }
                .distinctUntilChanged()
                .collect { obdKm ->
                    val bike = repository.getActiveMotorcycle() ?: return@collect
                    val nowMs = System.currentTimeMillis()
                    val previousKm = bike.totalOdometerKm
                    if (ObdOdometerSyncPolicy.shouldSyncToBike(
                            obdOdometerKm = obdKm,
                            currentBikeOdometerKm = previousKm,
                            lastSyncedBikeId = lastSyncedBikeId,
                            bikeId = bike.id,
                            lastSyncedOdoKm = lastSyncedOdoKm,
                            lastSyncedAtMs = lastSyncedAtMs,
                            nowMs = nowMs
                        )
                    ) {
                        repository.updateOdometerManualOffset(
                            motorcycleId = bike.id,
                            userTargetOdometerKm = obdKm,
                            baseOdometerKm = bike.baseOdometerKm,
                            accumulatedTrackedKm = bike.accumulatedTrackedKm
                        )
                        if (ObdOdometerSyncPolicy.shouldLogActivity(
                                previousBikeOdometerKm = previousKm,
                                newOdometerKm = obdKm,
                                lastLoggedBikeId = lastLoggedBikeId,
                                bikeId = bike.id
                            )
                        ) {
                            repository.logActivity(
                                motorcycleId = bike.id,
                                category = "SYSTEM",
                                title = "OBD-II Odometer Sync",
                                details = String.format(
                                    Locale.US,
                                    "Synced odometer %.1f km -> %.1f km (PID 01A6)",
                                    previousKm,
                                    obdKm
                                )
                            )
                            lastLoggedBikeId = bike.id
                        }
                        lastSyncedBikeId = bike.id
                        lastSyncedOdoKm = obdKm
                        lastSyncedAtMs = nowMs
                        DriveSyncScheduler.syncNow(appContext)
                    }
                }
        }
    }

    private fun startObdErrorAutoTracking() {
        scope.launch(Dispatchers.IO) {
            bleTelemetryManager.snapshot
                .mapNotNull { it.obd2 }
                .collect { obd ->
                    val bike = repository.getActiveMotorcycle() ?: return@collect
                    val live = liveTelemetryState.value
                    val errors = obdErrorTracker.evaluate(
                        bikeId = bike.id,
                        bikeOdometerKm = bike.totalOdometerKm,
                        obd = obd,
                        liveLat = live.latitude,
                        liveLon = live.longitude
                    )
                    if (errors.isEmpty()) return@collect
                    errors.forEach { err ->
                        repository.logActivity(
                            motorcycleId = bike.id,
                            category = "OBD",
                            title = err.title,
                            details = err.details,
                            iconKey = err.iconKey
                        )
                    }
                    DriveSyncScheduler.syncNow(appContext)
                }
        }
    }

    private fun startNavigationAndCarFeed() {
        scope.launch(Dispatchers.IO) {
            navigationController.restoreFromDatabaseIfActive()
        }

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
                        telemetryPrefs.saveLastKnownGps(live.latitude, live.longitude)
                        com.motogeek.telemetry.worker.AutoWifiOfflineSyncScheduler.enqueueImmediateIfOnWifi(appContext)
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
            var cachedSourceRoutePoints: List<RoutePoint>? = null
            var cachedSourceTerrainSegments: List<RouteTerrainSegment>? = null
            var cachedSplitIndex: Int = -1
            var cachedSimplifiedCarRoute: List<CarRoutePoint> = emptyList()
            var cachedTraversedCarRoute: List<CarRoutePoint> = emptyList()
            var cachedCarTerrainSegments: List<CarTerrainSegment> = emptyList()
            var cachedRouteVersion = 0L

            var hasPublishedOnce = false
            var lastCarSessionActive = false
            var lastPublishAtMs = 0L
            var lastIsNavigating = false
            var lastRouteVersion = -1L
            var lastDemoMode = false
            var lastIsRecalculating = false
            var lastIsOffRoute = false
            var lastInstructionText = ""
            var lastTurnType = ""
            var lastNextStepText = ""
            var lastNextStepTurnType = ""
            var lastAutoZoomBySpeed = true
            var lastRouteLineColorHex = ""
            var lastLanguageCode = ""
            var lastRoutePointIndex = -1
            var lastVoiceMuted = false
            var lastActiveProfileCode = ""
            var lastCanSkipWaypoint = false
            var lastShowOffRouteOptions = false
            var lastNextWaypointIndex = -1
            var lastNextWaypointName = ""

            combine(
                liveTelemetryState,
                navigationController.state,
                isDemoMode,
                settingsFlow
            ) { live, nav, demo, settings ->
                CarBridgeFeedInput(live, nav, demo, settings)
            }.collect { (live, nav, demo, settings) ->
                val splitIdx = if (nav.isNavigating && nav.currentRoutePointIndex > 0 && nav.routePoints.size >= 2) {
                    nav.currentRoutePointIndex.coerceIn(0, nav.routePoints.lastIndex)
                } else {
                    0
                }
                val routePointsChanged = cachedSourceRoutePoints !== nav.routePoints
                val terrainSegmentsChanged = cachedSourceTerrainSegments !== nav.terrainSegments
                val splitChanged = splitIdx != cachedSplitIndex
                if (routePointsChanged || terrainSegmentsChanged || splitChanged) {
                    if (routePointsChanged || splitChanged) {
                        cachedSourceRoutePoints = nav.routePoints
                        cachedSplitIndex = splitIdx
                        if (nav.routePoints.isEmpty()) {
                            cachedSimplifiedCarRoute = emptyList()
                            cachedTraversedCarRoute = emptyList()
                        } else if (nav.isNavigating && splitIdx > 0 && nav.routePoints.size >= 2) {
                            val traversedRaw = nav.routePoints.subList(0, splitIdx + 1)
                            val remainingRaw = nav.routePoints.subList(splitIdx, nav.routePoints.size)
                            cachedTraversedCarRoute = CarRouteGeometryOptimizer.simplifyForCarDisplay(
                                traversedRaw.map { CarRoutePoint(it.latitude, it.longitude) }
                            )
                            cachedSimplifiedCarRoute = CarRouteGeometryOptimizer.simplifyForCarDisplay(
                                remainingRaw.map { CarRoutePoint(it.latitude, it.longitude) }
                            )
                        } else {
                            cachedTraversedCarRoute = emptyList()
                            cachedSimplifiedCarRoute = CarRouteGeometryOptimizer.simplifyForCarDisplay(
                                nav.routePoints.map { CarRoutePoint(it.latitude, it.longitude) }
                            )
                        }
                    }
                    cachedSourceTerrainSegments = nav.terrainSegments
                    cachedCarTerrainSegments = buildSimplifiedCarTerrainSegments(
                        routePoints = nav.routePoints,
                        terrainSegments = nav.terrainSegments,
                        splitIndex = splitIdx
                    )
                    if (hasPublishedOnce || nav.routePoints.isNotEmpty() || nav.terrainSegments.isNotEmpty()) {
                        cachedRouteVersion += 1L
                    }
                }

                val carSessionActive = CarNavigationBridge.isCarSessionActive
                val navCoreChanged = !hasPublishedOnce ||
                    nav.isNavigating != lastIsNavigating ||
                    cachedRouteVersion != lastRouteVersion ||
                    demo != lastDemoMode

                if (!carSessionActive && !navCoreChanged) {
                    lastCarSessionActive = false
                    return@collect
                }

                val lang = AppLang.fromCode(settings.appLanguageCode)
                val nextInst = nav.nextInstruction?.let {
                    RouteInstructionLocalization.localizeInstruction(it, lang)
                }
                val nextInstText = nextInst?.text.orEmpty()
                val nextTurnType = nextInst?.turnType ?: "STRAIGHT"
                val curInstIdx = nav.nextInstruction?.let { curInst ->
                    nav.instructions.indexOfFirst { it === curInst }
                        .takeIf { it >= 0 }
                        ?: nav.instructions.indexOfFirst { it.index == curInst.index }
                } ?: -1
                val nextStepInst = if (curInstIdx >= 0) {
                    nav.instructions.getOrNull(curInstIdx + 1)?.let {
                        RouteInstructionLocalization.localizeInstruction(it, lang)
                    }
                } else null
                val nextStepText = nextStepInst?.text.orEmpty()
                val nextStepTurn = nextStepInst?.turnType ?: "STRAIGHT"
                val upcomingSteps = if (curInstIdx >= 0) {
                    nav.instructions.drop(curInstIdx).take(8).mapIndexed { offset, rawInst ->
                        val inst = RouteInstructionLocalization.localizeInstruction(rawInst, lang)
                        CarStepItem(
                            instructionText = inst.text,
                            turnType = inst.turnType,
                            roadName = inst.roadName,
                            distanceMeters = if (offset == 0) nav.distanceToNextManeuverMeters else inst.distanceToNextMeters
                        )
                    }
                } else {
                    emptyList()
                }

                val locCtx = lang.localizedContext(appContext)
                val lowFuelAlertText = nav.fuelRangeWarning
                    ?.takeIf { it.isLowRange }
                    ?.let { warn ->
                        locCtx.getString(
                            R.string.nav_fuel_range_warning,
                            warn.estimatedRangeKm.toInt(),
                            warn.remainingRouteKm.toInt()
                        )
                    }
                val sharpCurveAlertText = nav.sharpCurveAlert?.let { alert ->
                    val distLabel = PoiResultItem.formatMetersCompact(alert.distanceAheadMeters, settings.distanceUnit)
                    val speedLabel = UnitFormatter.formatSpeed(alert.recommendedSpeedKmh, settings.speedUnit)
                    "${locCtx.getString(R.string.nav_sharp_curve_warning)} ($distLabel • $speedLabel)"
                }

                val navStateOrInstructionChanged = navCoreChanged ||
                    carSessionActive != lastCarSessionActive ||
                    nav.isRecalculating != lastIsRecalculating ||
                    nav.isOffRoute != lastIsOffRoute ||
                    nav.currentRoutePointIndex != lastRoutePointIndex ||
                    nav.canSkipNextWaypoint != lastCanSkipWaypoint ||
                    nav.showOffRouteOptions != lastShowOffRouteOptions ||
                    nav.nextWaypointIndex != lastNextWaypointIndex ||
                    nav.nextWaypointName != lastNextWaypointName ||
                    settings.voiceGuidanceMuted != lastVoiceMuted ||
                    settings.defaultRoutingProfile != lastActiveProfileCode ||
                    nextInstText != lastInstructionText ||
                    nextTurnType != lastTurnType ||
                    nextStepText != lastNextStepText ||
                    nextStepTurn != lastNextStepTurnType ||
                    settings.autoZoomBySpeed != lastAutoZoomBySpeed ||
                    settings.routeLineColorHex != lastRouteLineColorHex ||
                    settings.appLanguageCode != lastLanguageCode

                val nowMs = System.nanoTime() / 1_000_000L
                if (carSessionActive && !navStateOrInstructionChanged && (nowMs - lastPublishAtMs) < 150L) {
                    return@collect
                }

                val carSnap = CarNavSnapshot(
                    isNavigating = nav.isNavigating,
                    isSimulationMode = demo,
                    routeTitle = nav.routeName,
                    nextInstructionText = nextInstText,
                    turnType = nextTurnType,
                    currentRoad = nextInst?.roadName.orEmpty(),
                    distanceToNextManeuverMeters = nav.distanceToNextManeuverMeters,
                    remainingDistanceMeters = nav.remainingDistanceMeters,
                    remainingDurationSeconds = nav.remainingDurationSeconds,
                    currentLat = live.latitude.takeIf { it != 0.0 } ?: nav.routePoints.firstOrNull()?.latitude ?: 48.1486,
                    currentLon = live.longitude.takeIf { it != 0.0 } ?: nav.routePoints.firstOrNull()?.longitude ?: 17.1077,
                    bearingDeg = live.bearingDeg,
                    routePoints = cachedSimplifiedCarRoute,
                    languageCode = settings.appLanguageCode,
                    speedKmh = live.currentSpeedKmh,
                    autoZoomBySpeed = settings.autoZoomBySpeed,
                    isRecalculating = nav.isRecalculating,
                    isOffRoute = nav.isOffRoute,
                    nextStepInstructionText = nextStepText,
                    nextStepTurnType = nextStepTurn,
                    routeVersion = cachedRouteVersion,
                    routeLineColorHex = settings.routeLineColorHex,
                    terrainSegments = cachedCarTerrainSegments,
                    traversedRoutePoints = cachedTraversedCarRoute,
                    upcomingSteps = upcomingSteps,
                    isVoiceMuted = settings.voiceGuidanceMuted,
                    activeProfileCode = settings.defaultRoutingProfile,
                    canSkipWaypoint = nav.canSkipNextWaypoint,
                    showOffRouteOptions = nav.showOffRouteOptions,
                    lowFuelAlertText = lowFuelAlertText,
                    sharpCurveAlertText = sharpCurveAlertText,
                    destinationLat = nav.routePoints.lastOrNull()?.latitude,
                    destinationLon = nav.routePoints.lastOrNull()?.longitude,
                    nextWaypointName = nav.nextWaypointName,
                    hasIntermediateWaypoint = nav.hasIntermediateWaypoint,
                    distanceToNextWaypointMeters = nav.distanceToNextWaypointMeters,
                    durationToNextWaypointSeconds = nav.durationToNextWaypointSeconds
                )

                hasPublishedOnce = true
                lastCarSessionActive = carSessionActive
                lastPublishAtMs = nowMs
                lastIsNavigating = nav.isNavigating
                lastRouteVersion = cachedRouteVersion
                lastDemoMode = demo
                lastIsRecalculating = nav.isRecalculating
                lastIsOffRoute = nav.isOffRoute
                lastInstructionText = nextInstText
                lastTurnType = nextTurnType
                lastNextStepText = nextStepText
                lastNextStepTurnType = nextStepTurn
                lastAutoZoomBySpeed = settings.autoZoomBySpeed
                lastRouteLineColorHex = settings.routeLineColorHex
                lastLanguageCode = settings.appLanguageCode
                lastRoutePointIndex = nav.currentRoutePointIndex
                lastVoiceMuted = settings.voiceGuidanceMuted
                lastActiveProfileCode = settings.defaultRoutingProfile
                lastCanSkipWaypoint = nav.canSkipNextWaypoint
                lastShowOffRouteOptions = nav.showOffRouteOptions
                lastNextWaypointIndex = nav.nextWaypointIndex
                lastNextWaypointName = nav.nextWaypointName

                CarNavigationBridge.publishSnapshot(carSnap)
            }
        }
    }

    private fun buildSimplifiedCarTerrainSegments(
        routePoints: List<RoutePoint>,
        terrainSegments: List<RouteTerrainSegment>,
        splitIndex: Int = 0,
        totalBudget: Int = CarRouteGeometryOptimizer.DEFAULT_MAX_CAR_ROUTE_POINTS
    ): List<CarTerrainSegment> {
        if (routePoints.size < 2 || terrainSegments.isEmpty()) return emptyList()
        val clippedMinIdx = splitIndex.coerceIn(0, routePoints.lastIndex)
        val validSegments = terrainSegments.mapNotNull { seg ->
            val startIdx = maxOf(seg.startPointIndex.coerceIn(0, routePoints.lastIndex), clippedMinIdx)
            val endIdx = seg.endPointIndex.coerceIn(0, routePoints.lastIndex)
            if (endIdx <= startIdx) return@mapNotNull null
            val pts = routePoints.subList(startIdx, endIdx + 1)
                .filter { it.latitude.isFinite() && it.longitude.isFinite() }
            if (pts.size < 2) null else (seg to pts)
        }
        if (validSegments.isEmpty()) return emptyList()
        val totalRawPoints = validSegments.sumOf { it.second.size }.coerceAtLeast(1)
        return validSegments.mapNotNull { (seg, pts) ->
            val segBudget = if (totalRawPoints <= totalBudget) {
                pts.size.coerceAtLeast(2)
            } else {
                ((pts.size.toDouble() / totalRawPoints.toDouble()) * totalBudget)
                    .toInt()
                    .coerceAtLeast(2)
            }
            val simplified = CarRouteGeometryOptimizer.simplifyForCarDisplay(
                points = pts.map { CarRoutePoint(it.latitude, it.longitude) },
                maxPoints = segBudget
            )
            if (simplified.size < 2) {
                null
            } else {
                CarTerrainSegment(
                    points = simplified,
                    colorHex = seg.terrain.colorHex
                )
            }
        }
    }

    private data class CarBridgeFeedInput(
        val live: LiveTelemetryState,
        val nav: ActiveNavigationUiState,
        val demo: Boolean,
        val settings: SettingsSnapshot
    )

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
