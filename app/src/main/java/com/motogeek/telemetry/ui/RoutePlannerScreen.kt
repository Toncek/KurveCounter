package com.motogeek.telemetry.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.motogeek.telemetry.R
import com.motogeek.telemetry.data.local.VehicleProfileType
import com.motogeek.telemetry.domain.dsp.DeviceHeadingMath
import com.motogeek.telemetry.domain.maps.MapColorConfig
import com.motogeek.telemetry.domain.maps.MapRenderOptions
import com.motogeek.telemetry.domain.maps.MapVisualTheme
import com.motogeek.telemetry.domain.poi.OsmFreeSearchClient
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.domain.routing.BrouterRoutingEngine
import com.motogeek.telemetry.domain.routing.BrouterSegmentManager
import com.motogeek.telemetry.domain.routing.ComputedRoute
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.MotorbikeType
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.RoutePlannerEngine
import com.motogeek.telemetry.domain.routing.RoutePreviewStyle
import com.motogeek.telemetry.domain.routing.RouteTerrainType
import com.motogeek.telemetry.domain.routing.RouteWaypoint
import com.motogeek.telemetry.domain.routing.RoutingProfile
import com.motogeek.telemetry.domain.routing.TerrainBreakdown
import com.motogeek.telemetry.domain.telemetry.GpxTelemetryCodec
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.components.KurveMapLibreView
import com.motogeek.telemetry.ui.components.MapCameraCommand
import com.motogeek.telemetry.ui.components.MapPinCategory
import com.motogeek.telemetry.ui.components.rememberDeviceHeadingDegrees
import com.motogeek.telemetry.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RoutePlannerScreen(viewModel: MainViewModel, navController: NavController) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val appLang = LocalAppLang.current
    val isSk = appLang == AppLang.SK
    val settings by viewModel.settingsSnapshot.collectAsState()
    val activeVehicle by viewModel.activeMotorcycle.collectAsState()
    val savedRoutes by viewModel.plannedRoutes.collectAsState()
    val liveState by viewModel.liveTelemetryState.collectAsState()
    val isDemoMode by viewModel.isDemoMode.collectAsState()

    var selectedDefaultProfile by remember { mutableStateOf(RoutingProfile.fromCode(settings.defaultRoutingProfile)) }
    val isCarProfile = activeVehicle?.resolvedProfileType() == VehicleProfileType.CAR
    val activeBikeTypes: Set<MotorbikeType> = remember(
        settings.selectedMotoTypesJson,
        activeVehicle?.resolvedProfileType(),
        activeVehicle?.type
    ) {
        val parsed = MotorbikeType.parseCodeSet(
            TelemetryPreferences.parseSelectedMotoTypes(settings.selectedMotoTypesJson)
        )
        parsed.ifEmpty {
            MotorbikeType.defaultSetForVehicle(
                activeVehicle?.resolvedProfileType()?.code,
                activeVehicle?.type
            )
        }
    }
    var bikeTypeCalcJob by remember { mutableStateOf<Job?>(null) }
    var addAsShapingPoint by remember { mutableStateOf(false) }
    var selectedPointIcon by remember { mutableStateOf(MapPinCategory.WAYPOINT) }
    var waypoints by remember { mutableStateOf<List<RouteWaypoint>>(emptyList()) }
    var computedRoute by remember { mutableStateOf<ComputedRoute?>(null) }
    var routeOptions by remember { mutableStateOf<List<ComputedRoute>>(emptyList()) }
    var selectedOptionId by remember { mutableStateOf<String?>(null) }
    var plannerScenicCandidates by remember { mutableStateOf<List<PoiResultItem>>(emptyList()) }
    var loadingExtraStyleCode by remember { mutableStateOf<String?>(null) }
    val activeRoute = routeOptions.firstOrNull { it.routeId == selectedOptionId }
        ?: routeOptions.firstOrNull()
        ?: computedRoute
    var isCalculating by remember { mutableStateOf(false) }
    var routeNameInput by remember { mutableStateOf("") }
    var routeNoteInput by remember { mutableStateOf("") }
    var showSaveDialog by remember { mutableStateOf(false) }
    var placeSearchQuery by remember { mutableStateOf("") }
    var placeSearchResults by remember { mutableStateOf<List<PoiResultItem>>(emptyList()) }
    var isSearchingPlace by remember { mutableStateOf(false) }
    var cameraCommand by remember { mutableStateOf<MapCameraCommand?>(null) }
    val routingStatus by BrouterSegmentManager.routingStatus.collectAsState()

    fun calculateRouteOptions(
        bikeTypesOverride: Set<MotorbikeType> = activeBikeTypes,
        avoidBordersOverride: Boolean = settings.avoidBorderCrossings
    ) {
        if (waypoints.size < 2) return
        bikeTypeCalcJob?.cancel()
        isCalculating = true
        loadingExtraStyleCode = null
        bikeTypeCalcJob = scope.launch {
            try {
                val routeTitle = routeNameInput.ifBlank { "${waypoints.first().name} → ${waypoints.last().name}" }
                val firstWp = waypoints.first()
                val lastWp = waypoints.last()
                val airDist = GeoUtils.distanceMeters(firstWp.latitude, firstWp.longitude, lastWp.latitude, lastWp.longitude)
                val midLat = (firstWp.latitude + lastWp.latitude) / 2.0
                val midLon = (firstWp.longitude + lastWp.longitude) / 2.0
                val viewRadius = minOf(25_000, maxOf(5_000, (airDist / 2.0).toInt()))
                val cachedScenic = withContext(Dispatchers.IO) {
                    viewModel.osmFreeSearchClient.getCachedPoisInRadius(
                        categories = setOf(OsmPoiCategory.VIEWPOINT, OsmPoiCategory.SIGHTS),
                        centerLat = midLat,
                        centerLon = midLon,
                        radiusMeters = viewRadius,
                        limit = 40
                    )
                }
                var partialViewpoints = emptyList<PoiResultItem>()
                var partialSights = emptyList<PoiResultItem>()
                val fetchedScenic = withTimeoutOrNull(2200L) {
                    coroutineScope {
                        val vpJob = async(Dispatchers.IO) {
                            viewModel.osmFreeSearchClient.searchCategoryNoKey(
                                category = OsmPoiCategory.VIEWPOINT,
                                centerLat = midLat,
                                centerLon = midLon,
                                radiusMeters = viewRadius,
                                limit = 20,
                                onPartialResults = { partialViewpoints = it }
                            ).getOrNull()
                        }
                        val sightsJob = async(Dispatchers.IO) {
                            viewModel.osmFreeSearchClient.searchCategoryNoKey(
                                category = OsmPoiCategory.SIGHTS,
                                centerLat = midLat,
                                centerLon = midLon,
                                radiusMeters = viewRadius,
                                limit = 20,
                                onPartialResults = { partialSights = it }
                            ).getOrNull()
                        }
                        (vpJob.await() ?: partialViewpoints) + (sightsJob.await() ?: partialSights)
                    }
                } ?: (partialViewpoints + partialSights)
                val scenicCandidates = OsmFreeSearchClient.mergeAndDeduplicatePois(
                    cachedScenic + fetchedScenic,
                    sortByDetour = false
                )
                plannerScenicCandidates = scenicCandidates

                val res = viewModel.routePlannerEngine.planRouteOptions(
                    waypoints = waypoints,
                    primaryProfile = selectedDefaultProfile,
                    routeName = routeTitle,
                    maxOptions = 5,
                    scenicCandidates = scenicCandidates,
                    bikeTypes = if (isCarProfile) emptySet() else bikeTypesOverride,
                    isCar = isCarProfile,
                    avoidBorders = avoidBordersOverride
                )
                if (res.isSuccess) {
                    val options = res.getOrThrow()
                    routeOptions = options
                    if (options.isNotEmpty()) {
                        selectedOptionId = options.first().routeId
                        computedRoute = options.first()
                        val boundsPts = options.flatMap { opt ->
                            opt.points.map { pt -> pt.latitude to pt.longitude }
                        }
                        if (boundsPts.size >= 2) {
                            cameraCommand = MapCameraCommand(
                                id = System.nanoTime(),
                                fitBounds = boundsPts,
                                fitPaddingBottomPx = 120
                            )
                        }
                    }
                } else {
                    snackbarHostState.showSnackbar(res.exceptionOrNull()?.message ?: "Routing error")
                }
            } finally {
                isCalculating = false
            }
        }
    }

    val plannerMapTheme = if (settings.themeMode.code == "DAY") MapVisualTheme.DAY else MapVisualTheme.NIGHT
    val colorConfig = remember(
        settings.mapColorPreset,
        settings.routeLineColorHex,
        settings.mapHueRotateDeg,
        settings.mapSaturation,
        settings.mapContrast,
        settings.mapBrightness
    ) {
        MapColorConfig(
            presetCode = settings.mapColorPreset,
            routeLineColorHex = settings.routeLineColorHex,
            hueRotateDeg = settings.mapHueRotateDeg,
            saturation = settings.mapSaturation,
            contrast = settings.mapContrast,
            brightness = settings.mapBrightness
        )
    }
    val renderOptions = remember(
        settings.mapLabelLanguage,
        settings.mapTextScale,
        settings.mapsforgeRenderTheme,
        settings.mapsforgeThemeStyleId,
        settings.mapsforgeDisabledOverlaysJson,
        settings.showMapBuildings,
        settings.showMapPois,
        settings.showMapContours,
        settings.showMapLabels
    ) {
        MapRenderOptions(
            mapLabelLanguage = settings.mapLabelLanguage,
            mapTextScale = settings.mapTextScale,
            mapsforgeRenderTheme = settings.mapsforgeRenderTheme,
            mapsforgeThemeStyleId = settings.mapsforgeThemeStyleId,
            disabledMapsforgeOverlays = MapRenderOptions.parseDisabledOverlays(settings.mapsforgeDisabledOverlaysJson),
            showMapBuildings = settings.showMapBuildings,
            showMapPois = settings.showMapPois,
            showMapContours = settings.showMapContours,
            showMapLabels = settings.showMapLabels
        )
    }
    val resolvedStyle = remember(
        settings.selectedMapSourceId,
        settings.useSdCardForMaps,
        plannerMapTheme,
        colorConfig.presetCode,
        renderOptions.mapsforgeRevisionKey()
    ) {
        viewModel.offlineMapManager.resolveMapStyle(
            selectedSourceId = settings.selectedMapSourceId,
            fallbackTheme = plannerMapTheme,
            colorConfig = colorConfig,
            options = renderOptions
        )
    }
    val plannerJson = remember { Json { ignoreUnknownKeys = true } }

    fun decodeSavedRoute(entity: com.motogeek.telemetry.data.local.PlannedRouteEntity): ComputedRoute {
        val pts = PolylineCodec.decode(entity.encodedPolyline)
        val parsedWps = runCatching { plannerJson.decodeFromString<List<RouteWaypoint>>(entity.waypointsJson) }
            .getOrDefault(emptyList())
        val resolvedWps = if (parsedWps.isNotEmpty()) {
            parsedWps
        } else if (pts.size >= 2) {
            listOf(
                RouteWaypoint("${entity.routeId}_start", pts.first().latitude, pts.first().longitude, "Start", legProfileCode = entity.routingProfile),
                RouteWaypoint("${entity.routeId}_end", pts.last().latitude, pts.last().longitude, entity.name, legProfileCode = entity.routingProfile)
            )
        } else emptyList()
        return ComputedRoute(
            routeId = entity.routeId,
            name = entity.name,
            profileCode = entity.routingProfile,
            waypoints = resolvedWps,
            points = pts,
            instructions = BrouterRoutingEngine.buildGeometryInstructions(pts),
            distanceMeters = entity.distanceMeters,
            durationSeconds = entity.durationSeconds,
            elevationGainMeters = entity.elevationGainMeters,
            encodedPolyline = entity.encodedPolyline
        )
    }

    LaunchedEffect(Unit) {
        viewModel.osmFreeSearchClient.offlinePoiProvider = viewModel.offlineMapManager.offlinePoiProvider
        viewModel.triggerImmediateDriveSync()
    }

    val startLat = liveState.latitude.takeIf { it != 0.0 } ?: 48.1486
    val startLon = liveState.longitude.takeIf { it != 0.0 } ?: 17.1077
    val deviceCompassDeg = rememberDeviceHeadingDegrees(startLat, startLon, liveState.altitudeMeters)
    val hasValidServiceGps = GpxTelemetryCodec.isValidCoordinate(liveState.latitude, liveState.longitude)
    val hasServiceGpsBearing = hasValidServiceGps && liveState.currentSpeedKmh >= 3.6 && liveState.bearingDeg.isFinite()
    val userHeadingDeg = DeviceHeadingMath.resolveDisplayHeading(
        deviceCompassDeg = deviceCompassDeg,
        gpsBearingDeg = liveState.bearingDeg,
        hasGpsBearing = hasServiceGpsBearing,
        isSimulated = isDemoMode,
        simulatedBearingDeg = liveState.bearingDeg
    )
    var mapFocusLat by remember { mutableStateOf(startLat) }
    var mapFocusLon by remember { mutableStateOf(startLon) }
    var mapVisibleRadiusMeters by remember { mutableStateOf(15_000.0) }

    fun addPoiAsWaypoint(poi: PoiResultItem) {
        val resolvedCategory = MapPinCategory.resolveForPoi(poi)
        waypoints = waypoints + RouteWaypoint(
            id = UUID.randomUUID().toString(),
            latitude = poi.latitude,
            longitude = poi.longitude,
            name = poi.formattedBilingualName().ifBlank { poi.name },
            isShapingPoint = addAsShapingPoint || resolvedCategory == MapPinCategory.SHAPING,
            legProfileCode = selectedDefaultProfile.code,
            iconCategory = resolvedCategory.name
        )
        cameraCommand = MapCameraCommand(
            id = System.nanoTime(),
            flyToLat = poi.latitude,
            flyToLon = poi.longitude,
            flyToZoom = 12.5
        )
        placeSearchResults = emptyList()
        placeSearchQuery = ""
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = trRes(R.string.nav_planner),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (!navController.popBackStack()) navController.navigate("home")
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = trRes(R.string.action_back), tint = RacingAmberPrimary)
                    }
                },
                actions = {
                    IconButton(onClick = {
                        viewModel.triggerImmediateDriveSync()
                        scope.launch {
                            snackbarHostState.showSnackbar(appLang.pick("Syncing planned routes…", "Synchronizujem naplánované trasy…"))
                        }
                    }) {
                        Icon(Icons.Default.Sync, contentDescription = tr("Sync Routes", "Synchronizovať trasy"), tint = TelemetryIceCyan)
                    }
                    if (waypoints.isNotEmpty()) {
                        IconButton(onClick = {
                            waypoints = emptyList()
                            computedRoute = null
                            routeOptions = emptyList()
                            selectedOptionId = null
                            plannerScenicCandidates = emptyList()
                            loadingExtraStyleCode = null
                        }) {
                            Icon(Icons.Default.Clear, contentDescription = tr("Clear", "Vymazať"), tint = RedlineCrimson)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CarbonObsidianBg)
            )
        },
        containerColor = CarbonObsidianBg
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            // Interactive MapLibre Canvas (free-pan! never snaps back when tapping or dragging)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(290.dp)
            ) {
                KurveMapLibreView(
                    modifier = Modifier.fillMaxSize(),
                    theme = plannerMapTheme,
                    resolvedStyle = resolvedStyle,
                    colorConfig = colorConfig,
                    renderOptions = renderOptions,
                    centerLat = startLat,
                    centerLon = startLon,
                    userHeadingDeg = userHeadingDeg,
                    zoomLevel = 11.5,
                    followUser = false,
                    routePoints = activeRoute?.points.orEmpty(),
                    waypoints = waypoints,
                    osmPoiPins = placeSearchResults,
                    cameraCommand = cameraCommand,
                    routeTerrainSegments = activeRoute?.terrainSegments.orEmpty(),
                    showTerrainColors = true,
                    previewRoutes = routeOptions,
                    selectedPreviewRouteId = selectedOptionId,
                    selectedPinCategory = selectedPointIcon,
                    onCameraIdle = { lat, lon, _, visibleRadiusMeters ->
                        if (lat.isFinite() && lon.isFinite()) {
                            mapFocusLat = lat
                            mapFocusLon = lon
                        }
                        if (visibleRadiusMeters.isFinite() && visibleRadiusMeters > 0.0) {
                            mapVisibleRadiusMeters = visibleRadiusMeters
                        }
                    },
                    onPoiClick = { poi -> addPoiAsWaypoint(poi) },
                    onPreviewRouteClick = { id ->
                        selectedOptionId = id
                        computedRoute = routeOptions.firstOrNull { it.routeId == id } ?: computedRoute
                    },
                    onMapClick = { lat, lon ->
                        val idx = waypoints.size + 1
                        val effectiveIcon = if (addAsShapingPoint) MapPinCategory.SHAPING else selectedPointIcon
                        val label = when {
                            effectiveIcon != MapPinCategory.WAYPOINT && effectiveIcon != MapPinCategory.SHAPING ->
                                "${effectiveIcon.label(isSk)} $idx"
                            waypoints.isEmpty() -> if (isSk) "Štart" else "Start"
                            addAsShapingPoint -> "Shape $idx"
                            else -> "WP $idx"
                        }
                        waypoints = waypoints + RouteWaypoint(
                            id = UUID.randomUUID().toString(),
                            latitude = lat,
                            longitude = lon,
                            name = label,
                            isShapingPoint = addAsShapingPoint || effectiveIcon == MapPinCategory.SHAPING,
                            legProfileCode = selectedDefaultProfile.code,
                            iconCategory = effectiveIcon.name
                        )
                    }
                )

                Surface(
                    color = CarbonObsidianBg.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp)
                ) {
                    Text(
                        text = routingStatus ?: tr("Tap map or search city below to add waypoints", "Ťuknite na mapu alebo vyhľadajte mesto nižšie"),
                        color = if (routingStatus != null) WarningGold else Color.White,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Zero-API-key City / Place Search to add Start / Waypoints / Destination by name
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = placeSearchQuery,
                        onValueChange = { placeSearchQuery = it },
                        label = { Text(tr("Search city, address or POI (no API key)", "Hľadať mesto, adresu alebo POI")) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = TelemetryIceCyan) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            if (placeSearchQuery.isNotBlank()) {
                                isSearchingPlace = true
                                scope.launch {
                                    val res = viewModel.osmFreeSearchClient.searchPlaces(
                                        query = placeSearchQuery,
                                        nearLat = mapFocusLat,
                                        nearLon = mapFocusLon,
                                        limit = 8,
                                        radiusMeters = mapVisibleRadiusMeters.toInt().coerceIn(2_500, 25_000)
                                    )
                                    isSearchingPlace = false
                                    placeSearchResults = res.getOrDefault(emptyList())
                                    if (placeSearchResults.isEmpty()) {
                                        snackbarHostState.showSnackbar(res.exceptionOrNull()?.message ?: appLang.pick("No places found", "Miesto sa nenašlo"))
                                    }
                                }
                            }
                        },
                        enabled = !isSearchingPlace && placeSearchQuery.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = TelemetryIceCyan)
                    ) {
                        if (isSearchingPlace) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                        } else {
                            Text(tr("Find", "Nájsť"), color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                if (placeSearchResults.isNotEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
                        border = BorderStroke(1.dp, TelemetryIceCyan.copy(alpha = 0.6f))
                    ) {
                        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            placeSearchResults.take(5).forEach { poi ->
                                val poiCat = MapPinCategory.resolveForPoi(poi)
                                val poiColor = parseHexColor(poiCat.badgeColorHex, TelemetryIceCyan)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { addPoiAsWaypoint(poi) }
                                        .padding(6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .background(poiColor.copy(alpha = 0.2f), CircleShape)
                                            .border(1.dp, poiColor, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(poiCat.composeIcon(), contentDescription = null, tint = poiColor, modifier = Modifier.size(14.dp))
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(poi.formattedBilingualName(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        val distTxt = poi.formattedDistance(settings.distanceUnit)
                                        val subTxt = listOf(distTxt, poi.address).filter { it.isNotBlank() }.joinToString(" • ")
                                        if (subTxt.isNotBlank()) {
                                            Text(subTxt, color = TelemetryIceCyan, fontSize = 10.sp)
                                        }
                                    }
                                    Icon(Icons.Default.AddLocationAlt, contentDescription = null, tint = ApexEmeraldGreen, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }

                // Compact Point Icon Picker row for tap-to-add waypoints
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MapPinCategory.PLANNER_PICKABLE.forEach { cat ->
                        val catColor = parseHexColor(cat.badgeColorHex, RacingAmberPrimary)
                        val isSelected = selectedPointIcon == cat
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                selectedPointIcon = cat
                                addAsShapingPoint = (cat == MapPinCategory.SHAPING)
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = cat.composeIcon(),
                                    contentDescription = null,
                                    tint = if (isSelected) Color.White else catColor,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = cat.label(isSk),
                                    fontSize = 11.sp
                                )
                            }
                        )
                    }
                }

                // Routing Profile Selector + Shaping toggle
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RoutingProfile.entries.forEach { prof ->
                        FilterChip(
                            selected = selectedDefaultProfile == prof,
                            onClick = { selectedDefaultProfile = prof },
                            label = {
                                Text(
                                    text = if (isSk) prof.labelSk else prof.labelEn,
                                    fontSize = 11.sp
                                )
                            }
                        )
                    }
                }

                if (!isCarProfile) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MotorbikeType.entries.forEach { motoType ->
                            val selected = motoType in activeBikeTypes
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val next = if (selected) {
                                        if (activeBikeTypes.size > 1) activeBikeTypes - motoType else activeBikeTypes
                                    } else {
                                        activeBikeTypes + motoType
                                    }
                                    if (next != activeBikeTypes) {
                                        viewModel.updateSettings {
                                            it.setSelectedMotoTypes(next.map { t -> t.code }.toSet())
                                        }
                                        if (waypoints.size >= 2 && routeOptions.isNotEmpty()) {
                                            calculateRouteOptions(next)
                                        }
                                    }
                                },
                                label = { Text(motoType.label(isSk), fontSize = 11.sp) }
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = addAsShapingPoint,
                            onClick = {
                                addAsShapingPoint = !addAsShapingPoint
                                if (addAsShapingPoint) {
                                    selectedPointIcon = MapPinCategory.SHAPING
                                } else if (selectedPointIcon == MapPinCategory.SHAPING) {
                                    selectedPointIcon = MapPinCategory.WAYPOINT
                                }
                            },
                            label = {
                                Text(
                                    text = if (addAsShapingPoint) tr("Shaping", "Tvarovací")
                                    else tr("Waypoint", "Prejazdný"),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )
                        FilterChip(
                            selected = settings.avoidBorderCrossings,
                            onClick = {
                                val nextAvoid = !settings.avoidBorderCrossings
                                viewModel.setAvoidBorderCrossings(nextAvoid)
                                if (waypoints.size >= 2) {
                                    calculateRouteOptions(avoidBordersOverride = nextAvoid)
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.PublicOff,
                                    contentDescription = null,
                                    tint = if (settings.avoidBorderCrossings) RacingAmberPrimary else Color.LightGray,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RacingAmberPrimary.copy(alpha = 0.2f),
                                selectedLabelColor = RacingAmberPrimary
                            ),
                            label = {
                                Text(
                                    text = trRes(R.string.nav_border_avoid_enabled),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )
                        if (waypoints.isEmpty()) {
                            AssistChip(
                                onClick = {
                                    waypoints = listOf(
                                        RouteWaypoint(
                                            id = UUID.randomUUID().toString(),
                                            latitude = startLat,
                                            longitude = startLon,
                                            name = if (isSk) "Moja poloha" else "Current GPS",
                                            isShapingPoint = false,
                                            legProfileCode = selectedDefaultProfile.code,
                                            iconCategory = MapPinCategory.START.name
                                        )
                                    )
                                },
                                label = {
                                    Text(
                                        text = tr("GPS Start", "GPS Štart"),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            )
                        }
                    }
                    Button(
                        onClick = { calculateRouteOptions() },
                        enabled = waypoints.size >= 2 && !isCalculating,
                        colors = ButtonDefaults.buttonColors(containerColor = RacingAmberPrimary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isCalculating) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                        } else {
                            Icon(Icons.Default.Route, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(tr("Calculate", "Vypočítať"), fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Waypoints & per-leg mixed profile selector
                if (waypoints.isNotEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
                        border = BorderStroke(1.dp, TitaniumBorder)
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = tr("WAYPOINTS & MIXED STAGE PROFILES (${waypoints.size})", "BODY TRASY A PROFILY ETÁP (${waypoints.size})"),
                                color = Color.Gray,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                            waypoints.forEachIndexed { idx, wp ->
                                val pinCat = MapPinCategory.resolveForWaypoint(wp, idx, waypoints.size)
                                val badgeColor = parseHexColor(pinCat.badgeColorHex, RacingAmberPrimary)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .background(badgeColor.copy(alpha = 0.2f), CircleShape)
                                            .border(1.dp, badgeColor, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = pinCat.composeIcon(),
                                            contentDescription = pinCat.label(isSk),
                                            tint = badgeColor,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${idx + 1}. ${wp.name} ${if (wp.isShapingPoint) "(Shape)" else ""}",
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "${pinCat.label(isSk)} • ${String.format(java.util.Locale.US, "%.4f", wp.latitude)}, ${String.format(java.util.Locale.US, "%.4f", wp.longitude)}",
                                            color = Color.Gray,
                                            fontSize = 10.sp
                                        )
                                    }
                                    if (idx > 0) {
                                        var profMenu by remember { mutableStateOf(false) }
                                        Box {
                                            TextButton(onClick = { profMenu = true }) {
                                                Text(wp.legProfileCode ?: selectedDefaultProfile.code, color = TelemetryIceCyan, fontSize = 10.sp)
                                            }
                                            DropdownMenu(expanded = profMenu, onDismissRequest = { profMenu = false }) {
                                                RoutingProfile.entries.forEach { prof ->
                                                    DropdownMenuItem(
                                                        text = { Text(if (isSk) prof.labelSk else prof.labelEn, fontSize = 12.sp) },
                                                        onClick = {
                                                            waypoints = waypoints.mapIndexed { i, item ->
                                                                if (i == idx) item.copy(legProfileCode = prof.code) else item
                                                            }
                                                            profMenu = false
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    IconButton(onClick = { waypoints = waypoints.filterIndexed { i, _ -> i != idx } }) {
                                        Icon(Icons.Default.Close, contentDescription = null, tint = RedlineCrimson, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                // Computed Route Summary + Route Options + Terrain Breakdown + Elevation Profile
                activeRoute?.let { route ->
                    val distKm = route.distanceMeters / 1000.0
                    val durationText = formatPlannerDuration(route.durationSeconds)
                    val routeTitleForStyle = routeNameInput.ifBlank {
                        if (waypoints.size >= 2) "${waypoints.first().name} → ${waypoints.last().name}" else route.name
                    }

                    Card(
                        colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
                        border = BorderStroke(1.dp, ApexEmeraldGreen)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    text = "${UnitFormatter.formatDistance(distKm, settings.distanceUnit)} • $durationText",
                                    color = Color.White,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 15.sp
                                )
                                Text(
                                    text = "↗ ${UnitFormatter.formatAltitude(route.elevationGainMeters, settings.altitudeUnit)}",
                                    color = TelemetryIceCyan,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }

                            val activeBorderAnalysis = route.borderAnalysis
                            val activeCrossesBorder = activeBorderAnalysis?.crossesBorder == true
                            if (activeCrossesBorder || route.curveCount > 0 || route.scenicPoiCount > 0) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (activeCrossesBorder && activeBorderAnalysis != null) {
                                        val chain = activeBorderAnalysis.formattedCountryChain().ifBlank { "!" }
                                        Surface(
                                            color = RacingAmberPrimary.copy(alpha = 0.16f),
                                            border = BorderStroke(1.dp, RacingAmberPrimary.copy(alpha = 0.65f)),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = trRes(R.string.nav_border_badge, chain),
                                                color = RacingAmberPrimary,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                maxLines = 1
                                            )
                                        }
                                    }
                                    if (route.curveCount > 0) {
                                        Surface(
                                            color = RacingAmberPrimary.copy(alpha = 0.16f),
                                            border = BorderStroke(1.dp, RacingAmberPrimary.copy(alpha = 0.55f)),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = "${route.curveCount} ${if (isSk) "zákrut" else "curves"}",
                                                color = RacingAmberPrimary,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    if (route.scenicPoiCount > 0) {
                                        Surface(
                                            color = TelemetryIceCyan.copy(alpha = 0.16f),
                                            border = BorderStroke(1.dp, TelemetryIceCyan.copy(alpha = 0.55f)),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = "★ ${route.scenicPoiCount} ${if (isSk) "vyhliadky" else "viewpoints"}",
                                                color = TelemetryIceCyan,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            if (activeCrossesBorder && activeBorderAnalysis != null) {
                                BorderCrossingWarningBanner(
                                    analysis = activeBorderAnalysis,
                                    avoidBorderCrossings = settings.avoidBorderCrossings,
                                    onAvoidBorders = {
                                        viewModel.setAvoidBorderCrossings(true)
                                        if (waypoints.size >= 2) {
                                            calculateRouteOptions(avoidBordersOverride = true)
                                        }
                                    },
                                    compact = false,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            if (waypoints.size >= 2) {
                                val visibleStyles = RoutePlannerEngine.stylesForMotorbikeTypes(activeBikeTypes, isCarProfile)
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    visibleStyles.forEach { style ->
                                        val existing = routeOptions.firstOrNull { it.styleCode.equals(style.code, ignoreCase = true) }
                                        val isSelectedStyle = route.styleCode.equals(style.code, ignoreCase = true)
                                        val isLoadingStyle = loadingExtraStyleCode == style.code
                                        val chipLabel = if (isSk) style.labelSk else style.labelEn
                                        Surface(
                                            onClick = {
                                                if (existing != null) {
                                                    selectedOptionId = existing.routeId
                                                    computedRoute = existing
                                                } else if (loadingExtraStyleCode == null) {
                                                    scope.launch {
                                                        loadingExtraStyleCode = style.code
                                                        try {
                                                            val styleRes = viewModel.routePlannerEngine.planRouteForStyle(
                                                                waypoints = waypoints,
                                                                style = style,
                                                                routeName = routeTitleForStyle,
                                                                scenicCandidates = plannerScenicCandidates,
                                                                avoidBorders = settings.avoidBorderCrossings
                                                            )
                                                            if (styleRes.isSuccess) {
                                                                val newRoute = styleRes.getOrThrow()
                                                                val baseList = if (routeOptions.isEmpty()) listOf(route) else routeOptions
                                                                routeOptions = baseList + newRoute
                                                                selectedOptionId = newRoute.routeId
                                                                computedRoute = newRoute
                                                            } else {
                                                                snackbarHostState.showSnackbar(
                                                                    styleRes.exceptionOrNull()?.message ?: "Routing error"
                                                                )
                                                            }
                                                        } finally {
                                                            loadingExtraStyleCode = null
                                                        }
                                                    }
                                                }
                                            },
                                            enabled = !isLoadingStyle,
                                            color = when {
                                                isSelectedStyle -> ApexEmeraldGreen.copy(alpha = 0.18f)
                                                existing != null -> TftSurfaceElevated
                                                else -> CarbonObsidianBg.copy(alpha = 0.7f)
                                            },
                                            border = BorderStroke(
                                                width = if (isSelectedStyle) 1.5.dp else 1.dp,
                                                color = when {
                                                    isSelectedStyle -> ApexEmeraldGreen
                                                    existing != null -> TelemetryIceCyan.copy(alpha = 0.45f)
                                                    else -> TitaniumBorder
                                                }
                                            ),
                                            shape = RoundedCornerShape(999.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                if (isLoadingStyle) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(11.dp),
                                                        strokeWidth = 1.5.dp,
                                                        color = TelemetryIceCyan
                                                    )
                                                }
                                                Text(
                                                    text = chipLabel,
                                                    color = when {
                                                        isSelectedStyle -> ApexEmeraldGreen
                                                        existing != null -> Color.White
                                                        else -> Color.LightGray
                                                    },
                                                    fontSize = 11.sp,
                                                    fontWeight = if (isSelectedStyle || existing != null) FontWeight.SemiBold else FontWeight.Normal,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (routeOptions.isNotEmpty()) {
                                val minDistM = routeOptions.minOfOrNull { it.distanceMeters } ?: 0.0
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    routeOptions.forEach { option ->
                                        val isSelected = option.routeId == (selectedOptionId ?: route.routeId)
                                        val optDistKm = option.distanceMeters / 1000.0
                                        val optDurationText = formatPlannerDuration(option.durationSeconds)
                                        val optLabel = (if (isSk) option.optionLabelSk else option.optionLabelEn).ifBlank {
                                            RoutingProfile.fromCode(option.profileCode).let { if (isSk) it.labelSk else it.labelEn }
                                        }
                                        val breakdown = option.terrainBreakdown
                                        val isStrictRoad = (breakdown.hasData() &&
                                            breakdown.percent(RouteTerrainType.UNPAVED) == 0 &&
                                            breakdown.percent(RouteTerrainType.ENDURO) == 0) ||
                                            (RoutePreviewStyle.fromCode(option.styleCode)?.isStrictRoadOnly == true &&
                                                breakdown.percent(RouteTerrainType.ENDURO) == 0)
                                        val extraDistM = option.distanceMeters - minDistM
                                        val isLongerScenic = option.distanceMeters > minDistM * 1.05 && extraDistM >= 500.0
                                        Card(
                                            modifier = Modifier
                                                .widthIn(min = 175.dp, max = 225.dp)
                                                .clickable {
                                                    selectedOptionId = option.routeId
                                                    computedRoute = option
                                                },
                                            colors = CardDefaults.cardColors(
                                                containerColor = if (isSelected) TftSurfaceElevated else CarbonObsidianBg
                                            ),
                                            border = BorderStroke(
                                                width = if (isSelected) 1.5.dp else 1.dp,
                                                color = if (isSelected) ApexEmeraldGreen else TitaniumBorder
                                            )
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text(
                                                    text = optLabel,
                                                    color = if (isSelected) ApexEmeraldGreen else Color.White,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 12.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${UnitFormatter.formatDistance(optDistKm, settings.distanceUnit)} • $optDurationText",
                                                    color = Color.White,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Text(
                                                    text = "↗ ${UnitFormatter.formatAltitude(option.elevationGainMeters, settings.altitudeUnit)}",
                                                    color = TelemetryIceCyan,
                                                    fontSize = 10.sp
                                                )
                                                val optBorderAnalysis = option.borderAnalysis
                                                val optCrossesBorder = optBorderAnalysis?.crossesBorder == true
                                                if (optCrossesBorder || option.curveCount > 0 || option.scenicPoiCount > 0 || isStrictRoad || isLongerScenic) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        if (optCrossesBorder && optBorderAnalysis != null) {
                                                            val chain = optBorderAnalysis.formattedCountryChain().ifBlank { "!" }
                                                            Surface(
                                                                color = RacingAmberPrimary.copy(alpha = 0.16f),
                                                                border = BorderStroke(1.dp, RacingAmberPrimary.copy(alpha = 0.65f)),
                                                                shape = RoundedCornerShape(5.dp)
                                                            ) {
                                                                Text(
                                                                    text = trRes(R.string.nav_border_badge, chain),
                                                                    color = RacingAmberPrimary,
                                                                    fontSize = 9.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                                                    maxLines = 1
                                                                )
                                                            }
                                                        }
                                                        if (isStrictRoad) {
                                                            Surface(
                                                                color = ApexEmeraldGreen.copy(alpha = 0.16f),
                                                                border = BorderStroke(1.dp, ApexEmeraldGreen.copy(alpha = 0.65f)),
                                                                shape = RoundedCornerShape(5.dp)
                                                            ) {
                                                                Text(
                                                                    text = trRes(R.string.nav_strict_road_badge),
                                                                    color = ApexEmeraldGreen,
                                                                    fontSize = 9.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                                                    maxLines = 1
                                                                )
                                                            }
                                                        }
                                                        if (isLongerScenic) {
                                                            Surface(
                                                                color = TelemetryIceCyan.copy(alpha = 0.14f),
                                                                border = BorderStroke(1.dp, TelemetryIceCyan.copy(alpha = 0.5f)),
                                                                shape = RoundedCornerShape(5.dp)
                                                            ) {
                                                                Text(
                                                                    text = trRes(
                                                                        R.string.nav_longer_scenic_badge,
                                                                        UnitFormatter.formatDistance(extraDistM / 1000.0, settings.distanceUnit)
                                                                    ),
                                                                    color = TelemetryIceCyan,
                                                                    fontSize = 9.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                                                    maxLines = 1
                                                                )
                                                            }
                                                        }
                                                        if (option.curveCount > 0) {
                                                            Surface(
                                                                color = RacingAmberPrimary.copy(alpha = 0.16f),
                                                                border = BorderStroke(1.dp, RacingAmberPrimary.copy(alpha = 0.55f)),
                                                                shape = RoundedCornerShape(5.dp)
                                                            ) {
                                                                Text(
                                                                    text = "${option.curveCount} ${if (isSk) "zákrut" else "curves"}",
                                                                    color = RacingAmberPrimary,
                                                                    fontSize = 9.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                                                    maxLines = 1
                                                                )
                                                            }
                                                        }
                                                        if (option.scenicPoiCount > 0) {
                                                            Surface(
                                                                color = TelemetryIceCyan.copy(alpha = 0.16f),
                                                                border = BorderStroke(1.dp, TelemetryIceCyan.copy(alpha = 0.55f)),
                                                                shape = RoundedCornerShape(5.dp)
                                                            ) {
                                                                Text(
                                                                    text = "★ ${option.scenicPoiCount} ${if (isSk) "vyhliadky" else "viewpoints"}",
                                                                    color = TelemetryIceCyan,
                                                                    fontSize = 9.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                                                    maxLines = 1
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                                TerrainBreakdownBar(
                                                    breakdown = option.terrainBreakdown,
                                                    modifier = Modifier.fillMaxWidth().height(6.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (routeOptions.isNotEmpty() || route.terrainBreakdown.hasData()) {
                                TerrainLegendRow(
                                    breakdown = route.terrainBreakdown,
                                    isSk = isSk,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            // Elevation profile chart
                            ElevationProfileCanvas(
                                elevationsMeters = route.points.map { it.elevationMeters },
                                modifier = Modifier.fillMaxWidth().height(72.dp)
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { showSaveDialog = true },
                                    border = BorderStroke(1.dp, TelemetryIceCyan),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Save, contentDescription = null, tint = TelemetryIceCyan, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(trRes(R.string.action_save), color = TelemetryIceCyan)
                                }
                                Button(
                                    onClick = {
                                        viewModel.startNavigation(route)
                                        navController.navigate("map")
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Navigation, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(trRes(R.string.nav_start), color = Color.Black, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                // Saved & Drive-Synced Planned Routes
                Text(
                    text = tr("SAVED & CLOUD-SYNCED ROUTES (${savedRoutes.size})", "ULOŽENÉ A SYNCHRONIZOVANÉ TRASY (${savedRoutes.size})"),
                    color = Color(0xFF6B7A99),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                if (savedRoutes.isEmpty()) {
                    Text(tr("No planned routes saved yet.", "Zatiaľ nie sú uložené žiadne trasy."), color = Color.Gray, fontSize = 12.sp)
                } else {
                    savedRoutes.forEach { entity ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
                            border = BorderStroke(1.dp, TitaniumBorder),
                            modifier = Modifier.fillMaxWidth().clickable {
                                val route = decodeSavedRoute(entity)
                                waypoints = route.waypoints
                                computedRoute = route
                                routeOptions = emptyList()
                                selectedOptionId = null
                                plannerScenicCandidates = emptyList()
                                loadingExtraStyleCode = null
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp).fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entity.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text(
                                        "${UnitFormatter.formatDistance(entity.distanceMeters / 1000.0, settings.distanceUnit)} • ${entity.routingProfile} • ${entity.targetVehicleProfile}",
                                        color = TelemetryIceCyan,
                                        fontSize = 11.sp
                                    )
                                }
                                IconButton(onClick = {
                                    val route = decodeSavedRoute(entity)
                                    viewModel.startNavigation(route)
                                    navController.navigate("map")
                                }) {
                                    Icon(Icons.Default.Navigation, contentDescription = null, tint = ApexEmeraldGreen)
                                }
                                IconButton(onClick = { viewModel.deletePlannedRoute(entity.routeId) }) {
                                    Icon(Icons.Default.Delete, contentDescription = null, tint = RedlineCrimson)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSaveDialog && activeRoute != null) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = TftSurfaceDark,
            title = { Text(tr("Save Planned Route", "Uložiť naplánovanú trasu"), color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = routeNameInput,
                        onValueChange = { routeNameInput = it },
                        label = { Text(tr("Route Name", "Názov trasy")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = routeNoteInput,
                        onValueChange = { routeNoteInput = it },
                        label = { Text(tr("Note", "Poznámka")) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val finalRoute = activeRoute.copy(name = routeNameInput.ifBlank { activeRoute.name })
                        viewModel.savePlannedRoute(
                            route = finalRoute,
                            vehicleProfile = activeVehicle?.resolvedProfileType()?.code ?: "MOTO_ROAD",
                            note = routeNoteInput
                        )
                        showSaveDialog = false
                        scope.launch {
                            snackbarHostState.showSnackbar(appLang.pick("Route saved & Drive sync queued", "Trasa uložená a synchronizácia spustená"))
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RacingAmberPrimary)
                ) {
                    Text(trRes(R.string.action_save), color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text(trRes(R.string.action_cancel), color = Color.Gray)
                }
            }
        )
    }
}

@Composable
private fun TerrainBreakdownBar(
    breakdown: TerrainBreakdown,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(3.dp))
            .background(TitaniumBorder)
    ) {
        if (!breakdown.hasData()) return@Row
        RouteTerrainType.entries.forEach { type ->
            val frac = breakdown.fraction(type)
            if (frac > 0.005f) {
                Box(
                    modifier = Modifier
                        .weight(frac)
                        .fillMaxHeight()
                        .background(parseHexColor(type.colorHex, TelemetryIceCyan))
                )
            }
        }
    }
}

@Composable
private fun TerrainLegendRow(
    breakdown: TerrainBreakdown,
    isSk: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RouteTerrainType.entries.forEach { type ->
            val pct = breakdown.percent(type)
            val color = parseHexColor(type.colorHex, TelemetryIceCyan)
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(color, CircleShape)
                )
                Text(
                    text = "${type.label(isSk)} $pct%",
                    color = Color.LightGray,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

private fun formatPlannerDuration(durationSeconds: Long): String {
    val totalMin = (durationSeconds / 60L).coerceAtLeast(1L)
    return if (totalMin >= 60L) {
        val hours = totalMin / 60L
        val mins = totalMin % 60L
        if (mins > 0L) "${hours}h ${mins}m" else "${hours}h"
    } else {
        "$totalMin min"
    }
}

private fun parseHexColor(hex: String, fallback: Color): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

private class ElevationPathCache {
    var width: Float = -1f
    var height: Float = -1f
    val path: Path = Path()
}

@Composable
private fun ElevationProfileCanvas(elevationsMeters: List<Double>, modifier: Modifier = Modifier) {
    val clean = remember(elevationsMeters) {
        elevationsMeters.filter { it.isFinite() }
    }
    val cache = remember(clean) { ElevationPathCache() }
    Canvas(modifier = modifier.background(CarbonObsidianBg, RoundedCornerShape(6.dp))) {
        if (clean.size < 2) return@Canvas
        if (cache.width != size.width || cache.height != size.height) {
            cache.path.reset()
            val minE = clean.minOrNull() ?: 0.0
            val maxE = clean.maxOrNull() ?: (minE + 10.0)
            val span = (maxE - minE).coerceAtLeast(1.0)
            clean.forEachIndexed { idx, ele ->
                val x = (idx.toFloat() / (clean.size - 1).toFloat()) * size.width
                val normY = ((ele - minE) / span).toFloat().coerceIn(0f, 1f)
                val y = size.height - 6f - normY * (size.height - 12f)
                val safeX = x.takeIf { it.isFinite() } ?: 0f
                val safeY = y.takeIf { it.isFinite() } ?: size.height * 0.5f
                if (idx == 0) cache.path.moveTo(safeX, safeY) else cache.path.lineTo(safeX, safeY)
            }
            cache.width = size.width
            cache.height = size.height
        }
        drawPath(cache.path, color = Color(0xFF00E5FF), style = Stroke(width = 3f))
    }
}
