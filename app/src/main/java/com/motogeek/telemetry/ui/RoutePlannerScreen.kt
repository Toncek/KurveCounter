package com.motogeek.telemetry.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Looper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PublicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.motogeek.telemetry.R
import com.motogeek.telemetry.data.local.PlannedRouteEntity
import com.motogeek.telemetry.data.local.SavedWaypointEntity
import com.motogeek.telemetry.data.local.VehicleProfileType
import com.motogeek.telemetry.domain.dsp.DeviceHeadingMath
import com.motogeek.telemetry.domain.maps.MapColorConfig
import com.motogeek.telemetry.domain.maps.MapRenderOptions
import com.motogeek.telemetry.domain.maps.MapVisualTheme
import com.motogeek.telemetry.domain.poi.OsmFreeSearchClient
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiLayerSource
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.domain.routing.BrouterSegmentManager
import com.motogeek.telemetry.domain.routing.ComputedRoute
import com.motogeek.telemetry.domain.routing.EnrichedRoutePoi
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.MotorbikeType
import com.motogeek.telemetry.domain.routing.PlannerWaypointHelper
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.PreferredRoadHelper
import com.motogeek.telemetry.domain.routing.PreferredRoadSegment
import com.motogeek.telemetry.domain.routing.PuzzleState
import com.motogeek.telemetry.domain.routing.RankedBetweenPoi
import com.motogeek.telemetry.domain.routing.RouteEnrichmentEngine
import com.motogeek.telemetry.domain.routing.RoutePlannerEngine
import com.motogeek.telemetry.domain.routing.RoutePreviewStyle
import com.motogeek.telemetry.domain.routing.RoutePuzzleEngine
import com.motogeek.telemetry.domain.routing.RouteTerrainType
import com.motogeek.telemetry.domain.routing.RouteWaypoint
import com.motogeek.telemetry.domain.routing.RoutingProfile
import com.motogeek.telemetry.domain.routing.SavedRouteHelper
import com.motogeek.telemetry.domain.routing.TerrainBreakdown
import com.motogeek.telemetry.domain.telemetry.GpxTelemetryCodec
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.components.KurveMapLibreView
import com.motogeek.telemetry.ui.components.MapCameraCommand
import com.motogeek.telemetry.ui.components.MapPinCategory
import com.motogeek.telemetry.ui.components.rememberDeviceHeadingDegrees
import com.motogeek.telemetry.ui.planner.AddBetweenStopSheet
import com.motogeek.telemetry.ui.planner.PlannerItineraryCard
import com.motogeek.telemetry.ui.planner.PlannerStartPickerCard
import com.motogeek.telemetry.ui.planner.PreferredRoadsSheet
import com.motogeek.telemetry.ui.planner.RouteEnrichSheetDialog
import com.motogeek.telemetry.ui.planner.SaveRouteSheetDialog
import com.motogeek.telemetry.ui.planner.UnifiedSavedRoutesSheet
import com.motogeek.telemetry.ui.planner.localizedLabel
import com.motogeek.telemetry.ui.theme.ApexEmeraldGreen
import com.motogeek.telemetry.ui.theme.AppLang
import com.motogeek.telemetry.ui.theme.CarbonObsidianBg
import com.motogeek.telemetry.ui.theme.LocalAppLang
import com.motogeek.telemetry.ui.theme.LocalMotoTheme
import com.motogeek.telemetry.ui.theme.RacingAmberPrimary
import com.motogeek.telemetry.ui.theme.RedlineCrimson
import com.motogeek.telemetry.ui.theme.TelemetryIceCyan
import com.motogeek.telemetry.ui.theme.TftSurfaceDark
import com.motogeek.telemetry.ui.theme.TftSurfaceElevated
import com.motogeek.telemetry.ui.theme.TitaniumBorder
import com.motogeek.telemetry.ui.theme.WarningGold
import com.motogeek.telemetry.ui.theme.tr
import com.motogeek.telemetry.ui.theme.trRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RoutePlannerScreen(
    viewModel: MainViewModel,
    navController: NavController,
    initialRouteId: String? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val appLang = LocalAppLang.current
    val motoTheme = LocalMotoTheme.current
    val settings by viewModel.settingsSnapshot.collectAsState()
    val activeVehicle by viewModel.activeMotorcycle.collectAsState()
    val savedRoutes by viewModel.plannedRoutes.collectAsState()
    val savedWaypoints by viewModel.savedWaypoints.collectAsState()
    val homeWaypoint by viewModel.homeWaypoint.collectAsState()
    val liveState by viewModel.liveTelemetryState.collectAsState()
    val isDemoMode by viewModel.isDemoMode.collectAsState()

    var mapGpsLat by remember { mutableStateOf<Double?>(null) }
    var mapGpsLon by remember { mutableStateOf<Double?>(null) }
    var mapGpsBearing by remember { mutableStateOf<Double?>(null) }

    DisposableEffect(context) {
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            onDispose { }
        } else {
            val client = LocationServices.getFusedLocationProviderClient(context)
            val callback = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    val loc = result.lastLocation ?: return
                    if (GpxTelemetryCodec.isValidCoordinate(loc.latitude, loc.longitude)) {
                        mapGpsLat = loc.latitude
                        mapGpsLon = loc.longitude
                        mapGpsBearing = if (loc.hasBearing() && loc.bearing.isFinite() && (!loc.hasSpeed() || loc.speed >= 1.0f)) {
                            loc.bearing.toDouble()
                        } else {
                            null
                        }
                    }
                }
            }
            try {
                client.lastLocation.addOnSuccessListener { loc ->
                    if (loc != null && GpxTelemetryCodec.isValidCoordinate(loc.latitude, loc.longitude)) {
                        if (mapGpsLat == null || mapGpsLon == null) {
                            mapGpsLat = loc.latitude
                            mapGpsLon = loc.longitude
                            mapGpsBearing = if (loc.hasBearing() && loc.bearing.isFinite() && (!loc.hasSpeed() || loc.speed >= 1.0f)) {
                                loc.bearing.toDouble()
                            } else {
                                null
                            }
                        }
                    }
                }
                val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000L)
                    .setMinUpdateIntervalMillis(1500L)
                    .build()
                client.requestLocationUpdates(req, callback, Looper.getMainLooper())
            } catch (_: SecurityException) {
            }
            onDispose {
                try {
                    client.removeLocationUpdates(callback)
                } catch (_: Exception) {
                }
            }
        }
    }

    val hasValidServiceGps = GpxTelemetryCodec.isValidCoordinate(liveState.latitude, liveState.longitude)
    val hasValidMapGps = mapGpsLat != null && mapGpsLon != null &&
        GpxTelemetryCodec.isValidCoordinate(mapGpsLat!!, mapGpsLon!!)
    val savedGpsLat = settings.lastKnownGpsLat.takeIf {
        settings.lastKnownGpsLon.isFinite() && GpxTelemetryCodec.isValidCoordinate(it, settings.lastKnownGpsLon)
    }
    val savedGpsLon = settings.lastKnownGpsLon.takeIf { savedGpsLat != null }

    val resolvedGpsLat = if (hasValidServiceGps) {
        liveState.latitude
    } else if (hasValidMapGps) {
        mapGpsLat
    } else {
        savedGpsLat
    }
    val resolvedGpsLon = if (hasValidServiceGps) {
        liveState.longitude
    } else if (hasValidMapGps) {
        mapGpsLon
    } else {
        savedGpsLon
    }
    val hasValidGps = resolvedGpsLat != null && resolvedGpsLon != null
    val startLat = resolvedGpsLat ?: homeWaypoint?.latitude ?: 48.1486
    val startLon = resolvedGpsLon ?: homeWaypoint?.longitude ?: 17.1077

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
    var hasInitializedStart by remember { mutableStateOf(false) }
    var locatingWaypointIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var computedRoute by remember { mutableStateOf<ComputedRoute?>(null) }
    var routeOptions by remember { mutableStateOf<List<ComputedRoute>>(emptyList()) }
    var selectedOptionId by remember { mutableStateOf<String?>(null) }
    var puzzleModeEnabled by remember { mutableStateOf(false) }
    var puzzleState by remember { mutableStateOf<PuzzleState?>(null) }
    var puzzleWorkJob by remember { mutableStateOf<Job?>(null) }
    var plannerScenicCandidates by remember { mutableStateOf<List<PoiResultItem>>(emptyList()) }
    var loadingExtraStyleCode by remember { mutableStateOf<String?>(null) }
    val selectedRoute = routeOptions.firstOrNull { it.routeId == selectedOptionId }
        ?: routeOptions.firstOrNull()
        ?: computedRoute
    val activeRoute = if (puzzleModeEnabled) {
        puzzleState?.composedRoute ?: selectedRoute
    } else {
        selectedRoute
    }
    var isCalculating by remember { mutableStateOf(false) }
    var loadedRouteId by remember { mutableStateOf<String?>(null) }
    var routeNameInput by remember { mutableStateOf("") }
    var routeNoteInput by remember { mutableStateOf("") }
    var showSaveDialog by remember { mutableStateOf(false) }
    var showSavedRoutesSheet by remember { mutableStateOf(false) }
    var showPreferredRoadsSheet by remember { mutableStateOf(false) }
    var enrichedPois by remember { mutableStateOf<List<EnrichedRoutePoi>>(emptyList()) }
    var enrichSelectedCategories by remember { mutableStateOf(RouteEnrichmentEngine.DEFAULT_ENRICH_CATEGORIES) }
    var isEnriching by remember { mutableStateOf(false) }
    var showEnrichSheet by remember { mutableStateOf(false) }
    var enrichJob by remember { mutableStateOf<Job?>(null) }
    var longPressedCoord by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var isExtractingPreferredRoad by remember { mutableStateOf(false) }
    var handledInitialRouteId by remember { mutableStateOf<String?>(null) }
    var isMapExpanded by remember { mutableStateOf(false) }
    var showTuneOptions by remember { mutableStateOf(false) }

    val preferredRoads = remember(settings.preferredRoadsJson) {
        TelemetryPreferences.parsePreferredRoads(settings.preferredRoadsJson)
    }
    val enabledPreferredRoadCount = remember(preferredRoads) {
        preferredRoads.count { it.enabled }
    }
    val enabledPreferredRoadSegments = remember(preferredRoads) {
        preferredRoads.filter { it.enabled }.map { it.points }
    }
    val activeSavedCount = remember(savedRoutes) {
        savedRoutes.count { !it.isDeleted }
    }

    var placeSearchQuery by remember { mutableStateOf("") }
    var placeSearchResults by remember { mutableStateOf<List<PoiResultItem>>(emptyList()) }
    var isSearchingPlace by remember { mutableStateOf(false) }
    var cameraCommand by remember { mutableStateOf<MapCameraCommand?>(null) }
    val routingStatus by BrouterSegmentManager.routingStatus.collectAsState()

    // Between-waypoint `+` stop insertion state
    var betweenInsertAfterIndex by remember { mutableStateOf<Int?>(null) }
    val isPendingBetweenInsert = betweenInsertAfterIndex != null
    var betweenCategory by remember { mutableStateOf<OsmPoiCategory?>(OsmPoiCategory.CAFE) }
    var betweenSearchQuery by remember { mutableStateOf("") }
    var betweenSearchResults by remember { mutableStateOf<List<RankedBetweenPoi>>(emptyList()) }
    var isBetweenSearching by remember { mutableStateOf(false) }
    var betweenSearchJob by remember { mutableStateOf<Job?>(null) }

    val homeLabelDefault = tr("Home", "Domov", "บ้าน")
    val currentGpsLabel = tr("Current GPS", "Aktuálne GPS", "GPS ปัจจุบัน")
    val noPlacesFoundLabel = tr("No places found", "Miesto sa nenašlo", "ไม่พบสถานที่")
    val syncStartedLabel = tr(
        "Syncing planned routes…",
        "Synchronizujem naplánované trasy…",
        "กำลังซิงค์เส้นทางที่วางแผน…"
    )
    val routeSavedLabel = tr(
        "Route saved & Drive sync queued",
        "Trasa uložená a synchronizácia spustená",
        "บันทึกเส้นทางและเข้าคิวซิงค์แล้ว"
    )
    val homeSavedLabel = tr(
        "Home location saved",
        "Poloha Domov bola uložená",
        "บันทึกตำแหน่งบ้านแล้ว"
    )

    fun invalidateComputedRoute() {
        bikeTypeCalcJob?.cancel()
        enrichJob?.cancel()
        isEnriching = false
        enrichedPois = emptyList()
        showEnrichSheet = false
        computedRoute = null
        routeOptions = emptyList()
        selectedOptionId = null
        puzzleModeEnabled = false
        puzzleState = null
        loadingExtraStyleCode = null
    }

    LaunchedEffect(homeWaypoint) {
        if (!hasInitializedStart && waypoints.isEmpty() && homeWaypoint != null) {
            val home = homeWaypoint ?: return@LaunchedEffect
            waypoints = listOf(buildHomeStartWaypoint(home, selectedDefaultProfile.code, homeLabelDefault))
            hasInitializedStart = true
        }
    }

    fun calculateRouteOptions(
        bikeTypesOverride: Set<MotorbikeType> = activeBikeTypes,
        avoidBordersOverride: Boolean = settings.avoidBorderCrossings
    ) {
        if (waypoints.size < 2) return
        bikeTypeCalcJob?.cancel()
        isCalculating = true
        puzzleModeEnabled = false
        puzzleState = null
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
                val scenicCandidates = OsmFreeSearchClient.mergeAndDeduplicatePois(
                    cachedScenic,
                    sortByDetour = false
                )
                plannerScenicCandidates = scenicCandidates

                var hasEmittedPartial = false
                val res = viewModel.routePlannerEngine.planRouteOptions(
                    waypoints = waypoints,
                    primaryProfile = selectedDefaultProfile,
                    routeName = routeTitle,
                    maxOptions = 5,
                    scenicCandidates = scenicCandidates,
                    bikeTypes = if (isCarProfile) emptySet() else bikeTypesOverride,
                    isCar = isCarProfile,
                    avoidBorders = avoidBordersOverride,
                    onPartialRoutes = { partial ->
                        if (partial.isNotEmpty()) {
                            withContext(Dispatchers.Main) {
                                routeOptions = partial
                                if (!hasEmittedPartial) {
                                    hasEmittedPartial = true
                                    isCalculating = false
                                    loadingExtraStyleCode = "__LOADING_MORE__"
                                    val firstRoute = partial.first()
                                    selectedOptionId = firstRoute.routeId
                                    computedRoute = firstRoute
                                    val boundsPts = partial.flatMap { opt ->
                                        opt.points.map { pt -> pt.latitude to pt.longitude }
                                    }
                                    if (boundsPts.size >= 2) {
                                        cameraCommand = MapCameraCommand(
                                            id = System.nanoTime(),
                                            fitBounds = boundsPts,
                                            fitPaddingBottomPx = 120
                                        )
                                    }
                                } else {
                                    val currentSelId = selectedOptionId
                                    val kept = if (currentSelId != null) {
                                        partial.firstOrNull { it.routeId == currentSelId }
                                    } else {
                                        null
                                    }
                                    if (kept != null) {
                                        computedRoute = kept
                                    } else {
                                        val fallback = partial.first()
                                        selectedOptionId = fallback.routeId
                                        computedRoute = fallback
                                    }
                                }
                            }
                        }
                    }
                )
                if (res.isSuccess) {
                    val options = res.getOrThrow()
                    routeOptions = options
                    if (options.isNotEmpty()) {
                        if (!hasEmittedPartial) {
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
                        } else {
                            val currentSelId = selectedOptionId
                            val kept = if (currentSelId != null) {
                                options.firstOrNull { it.routeId == currentSelId }
                            } else {
                                null
                            }
                            if (kept != null) {
                                computedRoute = kept
                            } else {
                                selectedOptionId = options.first().routeId
                                computedRoute = options.first()
                            }
                        }
                    }
                } else {
                    snackbarHostState.showSnackbar(
                        res.exceptionOrNull()?.message ?: appLang.pick(
                            "Routing error",
                            "Chyba výpočtu trasy",
                            "เกิดข้อผิดพลาดในการคำนวณเส้นทาง"
                        )
                    )
                }
            } finally {
                isCalculating = false
                if (loadingExtraStyleCode == "__LOADING_MORE__") {
                    loadingExtraStyleCode = null
                }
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
    fun recomputeIfReady() {
        if (waypoints.size >= 2) {
            calculateRouteOptions()
        }
    }

    fun runRouteEnrichment(
        route: ComputedRoute,
        categories: Set<OsmPoiCategory> = enrichSelectedCategories
    ) {
        if (route.points.size < 2) return
        enrichJob?.cancel()
        enrichedPois = enrichedPois.filter { it.osmCategory in categories }
        isEnriching = true
        showEnrichSheet = true
        enrichJob = scope.launch {
            val myJob = coroutineContext[Job]
            try {
                val res = RouteEnrichmentEngine.enrichRoute(
                    route = route,
                    osmFreeSearchClient = viewModel.osmFreeSearchClient,
                    maxDetourMinutes = RouteEnrichmentEngine.DEFAULT_MAX_DETOUR_MINUTES,
                    categories = categories,
                    onPartialResults = { partial ->
                        withContext(Dispatchers.Main) {
                            enrichedPois = partial
                        }
                        viewModel.cacheEnrichedRoutePois(
                            route.routeId,
                            partial.map { it.toMapPoiResultItem() }
                        )
                    }
                )
                res.getOrNull()?.let { finalList ->
                    enrichedPois = finalList
                    viewModel.cacheEnrichedRoutePois(
                        route.routeId,
                        finalList.map { it.toMapPoiResultItem() }
                    )
                }
            } finally {
                if (enrichJob === myJob) {
                    isEnriching = false
                }
            }
        }
    }

    fun toggleEnrichedPoi(item: EnrichedRoutePoi) {
        val route = activeRoute ?: return
        val alreadyAdded = RouteEnrichmentEngine.isPoiInWaypoints(waypoints, item.poi)
        val (updatedWaypoints, changed) = if (alreadyAdded) {
            RouteEnrichmentEngine.removePoiFromWaypoints(waypoints, item.poi)
        } else {
            RouteEnrichmentEngine.insertPoiOptimally(
                waypoints = waypoints,
                routePoints = route.points,
                poi = item.poi,
                defaultProfileCode = selectedDefaultProfile.code
            )
        }
        if (!changed) return
        hasInitializedStart = true
        waypoints = updatedWaypoints
        calculateRouteOptions()
    }

    fun startRouteOnMap(route: ComputedRoute) {
        viewModel.startNavigation(
            route = route,
            enrichedPois = enrichedPois.map { it.toMapPoiResultItem() }
        )
        navController.navigate("map")
    }

    fun loadSavedRouteIntoEditor(entity: PlannedRouteEntity) {
        val route = SavedRouteHelper.decodeSavedRoute(entity).route
        enrichJob?.cancel()
        isEnriching = false
        enrichedPois = emptyList()
        showEnrichSheet = false
        hasInitializedStart = true
        waypoints = route.waypoints
        loadedRouteId = entity.routeId
        routeNameInput = entity.name
        routeNoteInput = entity.note
        selectedDefaultProfile = RoutingProfile.fromCode(entity.routingProfile)
        computedRoute = route
        routeOptions = emptyList()
        selectedOptionId = null
        puzzleModeEnabled = false
        puzzleState = null
        plannerScenicCandidates = emptyList()
        loadingExtraStyleCode = null
        showSavedRoutesSheet = false
        val fitPts = route.points.takeIf { it.size >= 2 }?.map { it.latitude to it.longitude }
            ?: route.waypoints.map { it.latitude to it.longitude }
        if (fitPts.size >= 2) {
            cameraCommand = MapCameraCommand(
                id = System.nanoTime(),
                fitBounds = fitPts,
                fitPaddingBottomPx = 100
            )
        }
    }

    LaunchedEffect(initialRouteId, savedRoutes) {
        val targetId = initialRouteId?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (handledInitialRouteId == targetId) return@LaunchedEffect
        val match = savedRoutes.firstOrNull { !it.isDeleted && it.routeId == targetId } ?: return@LaunchedEffect
        handledInitialRouteId = targetId
        loadSavedRouteIntoEditor(match)
    }

    LaunchedEffect(Unit) {
        viewModel.osmFreeSearchClient.offlinePoiProvider = viewModel.offlineMapManager.offlinePoiProvider
        viewModel.triggerImmediateDriveSync()
    }

    val deviceCompassDeg = rememberDeviceHeadingDegrees(startLat, startLon, liveState.altitudeMeters)
    val serviceGpsBearing = liveState.bearingDeg.takeIf {
        hasValidServiceGps && liveState.currentSpeedKmh >= 3.6 && it.isFinite()
    }
    val effectiveGpsBearing = mapGpsBearing ?: serviceGpsBearing
    val userHeadingDeg = DeviceHeadingMath.resolveDisplayHeading(
        deviceCompassDeg = deviceCompassDeg,
        gpsBearingDeg = effectiveGpsBearing,
        hasGpsBearing = effectiveGpsBearing != null,
        isSimulated = isDemoMode,
        simulatedBearingDeg = liveState.bearingDeg
    )
    var mapFocusLat by remember { mutableStateOf(startLat) }
    var mapFocusLon by remember { mutableStateOf(startLon) }
    var mapVisibleRadiusMeters by remember { mutableStateOf(15_000.0) }

    fun applyStartWaypoint(startWp: RouteWaypoint) {
        hasInitializedStart = true
        waypoints = if (waypoints.isEmpty()) {
            listOf(startWp)
        } else {
            listOf(startWp) + waypoints.drop(1)
        }
        invalidateComputedRoute()
        cameraCommand = MapCameraCommand(
            id = System.nanoTime(),
            flyToLat = startWp.latitude,
            flyToLon = startWp.longitude,
            flyToZoom = 12.5
        )
    }

    fun setStartFromHome() {
        val home = homeWaypoint
        if (home != null) {
            applyStartWaypoint(buildHomeStartWaypoint(home, selectedDefaultProfile.code, homeLabelDefault))
        } else {
            val targetLat = resolvedGpsLat ?: mapFocusLat
            val targetLon = resolvedGpsLon ?: mapFocusLon
            viewModel.saveHomeLocation(targetLat, targetLon, name = homeLabelDefault)
            applyStartWaypoint(
                RouteWaypoint(
                    id = UUID.randomUUID().toString(),
                    latitude = targetLat,
                    longitude = targetLon,
                    name = homeLabelDefault,
                    isShapingPoint = false,
                    legProfileCode = selectedDefaultProfile.code,
                    iconCategory = MapPinCategory.HOME.name
                )
            )
            scope.launch { snackbarHostState.showSnackbar(homeSavedLabel) }
        }
    }

    fun setStartFromGps() {
        applyStartWaypoint(
            RouteWaypoint(
                id = UUID.randomUUID().toString(),
                latitude = startLat,
                longitude = startLon,
                name = currentGpsLabel,
                isShapingPoint = false,
                legProfileCode = selectedDefaultProfile.code,
                iconCategory = MapPinCategory.START.name
            )
        )
    }

    fun addPoiAsWaypoint(poi: PoiResultItem) {
        hasInitializedStart = true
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
        invalidateComputedRoute()
        cameraCommand = MapCameraCommand(
            id = System.nanoTime(),
            flyToLat = poi.latitude,
            flyToLon = poi.longitude,
            flyToZoom = 12.5
        )
        placeSearchResults = emptyList()
        placeSearchQuery = ""
    }

    fun addWaypointAt(lat: Double, lon: Double) {
        hasInitializedStart = true
        val idx = waypoints.size + 1
        val effectiveIcon = if (addAsShapingPoint) MapPinCategory.SHAPING else selectedPointIcon
        val provisionalLabel = when {
            effectiveIcon != MapPinCategory.WAYPOINT && effectiveIcon != MapPinCategory.SHAPING ->
                "${effectiveIcon.label(appLang)} $idx"
            waypoints.isEmpty() -> appLang.pick("Start", "Štart", "เริ่มต้น")
            addAsShapingPoint -> "${appLang.pick("Shape", "Tvar", "จุดดึง")} $idx"
            else -> "${appLang.pick("Stop", "Bod", "จุดแวะ")} $idx"
        }
        val wpId = UUID.randomUUID().toString()
        val newWp = RouteWaypoint(
            id = wpId,
            latitude = lat,
            longitude = lon,
            name = provisionalLabel,
            isShapingPoint = addAsShapingPoint || effectiveIcon == MapPinCategory.SHAPING,
            legProfileCode = selectedDefaultProfile.code,
            iconCategory = effectiveIcon.name
        )
        waypoints = waypoints + newWp
        invalidateComputedRoute()
        locatingWaypointIds = locatingWaypointIds + wpId

        scope.launch {
            try {
                val localCandidates = withContext(Dispatchers.IO) {
                    val cached = viewModel.osmFreeSearchClient.getCachedPoisInRadius(
                        categories = OsmPoiCategory.entries.toSet(),
                        centerLat = lat,
                        centerLon = lon,
                        radiusMeters = 350,
                        limit = 20
                    )
                    val mapsforge = viewModel.offlineMapManager.offlinePoiProvider?.searchNearby(
                        category = null,
                        query = null,
                        centerLat = lat,
                        centerLon = lon,
                        radiusMeters = 350,
                        limit = 20
                    ).orEmpty()
                    val savedLocal = savedWaypoints
                        .filter { !it.isDeleted }
                        .map { it.toPoiResultItem() }
                    cached + mapsforge + savedLocal
                }
                val nearbyPoi = PlannerWaypointHelper.pickBestNearbyPoi(
                    lat = lat,
                    lon = lon,
                    candidates = localCandidates,
                    maxRadiusMeters = 350.0
                )
                val resolvedName: String?
                val resolvedCatName: String?
                if (nearbyPoi != null) {
                    val rawName = nearbyPoi.formattedBilingualName()
                    resolvedName = PlannerWaypointHelper.formatPlaceLabel(rawName) ?: rawName
                    resolvedCatName = if (effectiveIcon == MapPinCategory.WAYPOINT && !newWp.isShapingPoint) {
                        MapPinCategory.resolveForPoi(nearbyPoi).name
                    } else {
                        null
                    }
                } else {
                    val revLabel = viewModel.osmFreeSearchClient.reverseGeocode(lat, lon)
                    resolvedName = PlannerWaypointHelper.formatPlaceLabel(revLabel)
                    resolvedCatName = null
                }
                if (!resolvedName.isNullOrBlank()) {
                    waypoints = waypoints.map { item ->
                        if (item.id == wpId && item.name == provisionalLabel) {
                            item.copy(
                                name = resolvedName,
                                iconCategory = resolvedCatName ?: item.iconCategory
                            )
                        } else {
                            item
                        }
                    }
                }
            } finally {
                locatingWaypointIds = locatingWaypointIds - wpId
            }
        }
    }

    fun runPlaceSearch() {
        val q = placeSearchQuery.trim()
        if (q.isEmpty()) return
        isSearchingPlace = true
        scope.launch {
            try {
                val res = viewModel.osmFreeSearchClient.searchPlaces(
                    query = q,
                    nearLat = mapFocusLat,
                    nearLon = mapFocusLon,
                    limit = 8,
                    radiusMeters = mapVisibleRadiusMeters.toInt().coerceIn(2_500, 25_000)
                )
                placeSearchResults = res.getOrDefault(emptyList())
                val hasSavedMatches = savedWaypoints.any {
                    !it.isDeleted && (
                        it.name.lowercase(Locale.ROOT).contains(q.lowercase(Locale.ROOT)) ||
                            it.note.lowercase(Locale.ROOT).contains(q.lowercase(Locale.ROOT))
                        )
                }
                if (placeSearchResults.isEmpty() && !hasSavedMatches) {
                    snackbarHostState.showSnackbar(res.exceptionOrNull()?.message ?: noPlacesFoundLabel)
                }
            } finally {
                isSearchingPlace = false
            }
        }
    }

    fun runBetweenSearch(
        afterIndex: Int,
        category: OsmPoiCategory?,
        query: String
    ) {
        if (afterIndex !in 0 until waypoints.lastIndex) return
        val fromWp = waypoints[afterIndex]
        val toWp = waypoints[afterIndex + 1]
        betweenSearchJob?.cancel()
        betweenSearchJob = scope.launch {
            isBetweenSearching = true
            try {
                val (midLat, midLon, radius) = PlannerWaypointHelper.computeBetweenSearchArea(fromWp, toWp)
                val legPolyline = PlannerWaypointHelper.extractLegPolyline(
                    activeRoute?.points.orEmpty(),
                    fromWp,
                    toWp
                )

                val savedAsPois = savedWaypoints
                    .filter { !it.isDeleted }
                    .map { it.toPoiResultItem() }
                val searchCats = if (category != null) {
                    setOf(category)
                } else {
                    setOf(
                        OsmPoiCategory.CAFE,
                        OsmPoiCategory.RESTAURANT,
                        OsmPoiCategory.FUEL,
                        OsmPoiCategory.VIEWPOINT,
                        OsmPoiCategory.SIGHTS
                    )
                }
                val offlineLocal = withContext(Dispatchers.IO) {
                    val cached = viewModel.osmFreeSearchClient.getCachedPoisInRadius(
                        categories = searchCats,
                        centerLat = midLat,
                        centerLon = midLon,
                        radiusMeters = radius,
                        limit = 50
                    )
                    val mapsforge = viewModel.offlineMapManager.offlinePoiProvider?.searchNearby(
                        category = category,
                        query = query.takeIf { it.isNotBlank() },
                        centerLat = midLat,
                        centerLon = midLon,
                        radiusMeters = radius,
                        limit = 35
                    ).orEmpty()
                    val filteredSaved = if (query.isNotBlank()) {
                        val qLower = query.trim().lowercase(Locale.ROOT)
                        savedAsPois.filter {
                            it.name.lowercase(Locale.ROOT).contains(qLower) ||
                                it.address.lowercase(Locale.ROOT).contains(qLower)
                        }
                    } else {
                        savedAsPois
                    }
                    OsmFreeSearchClient.mergeAndDeduplicatePois(
                        cached + mapsforge + filteredSaved,
                        sortByDetour = false
                    )
                }

                if (betweenInsertAfterIndex == afterIndex) {
                    betweenSearchResults = PlannerWaypointHelper.rankPoisBetween(
                        from = fromWp,
                        to = toWp,
                        candidates = offlineLocal,
                        legPolyline = legPolyline
                    )
                }

                val onlineItems = withContext(Dispatchers.IO) {
                    if (query.isNotBlank()) {
                        viewModel.osmFreeSearchClient.searchPlaces(
                            query = query.trim(),
                            nearLat = midLat,
                            nearLon = midLon,
                            limit = 20,
                            radiusMeters = radius
                        ).getOrDefault(emptyList())
                    } else if (category != null) {
                        viewModel.osmFreeSearchClient.searchCategoryNoKey(
                            category = category,
                            centerLat = midLat,
                            centerLon = midLon,
                            radiusMeters = radius,
                            routePolyline = legPolyline,
                            limit = 25
                        ).getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }
                }

                if (betweenInsertAfterIndex == afterIndex) {
                    val combined = OsmFreeSearchClient.mergeAndDeduplicatePois(
                        offlineLocal + onlineItems,
                        sortByDetour = false
                    )
                    betweenSearchResults = PlannerWaypointHelper.rankPoisBetween(
                        from = fromWp,
                        to = toWp,
                        candidates = combined,
                        legPolyline = legPolyline
                    )
                }
            } finally {
                if (betweenInsertAfterIndex == afterIndex) {
                    isBetweenSearching = false
                }
            }
        }
    }

    val matchingSavedPlaces = remember(savedWaypoints, placeSearchQuery) {
        val q = placeSearchQuery.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) {
            emptyList()
        } else {
            savedWaypoints
                .filter { !it.isDeleted && (it.name.lowercase(Locale.ROOT).contains(q) || it.note.lowercase(Locale.ROOT).contains(q)) }
                .take(4)
        }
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
                        fontSize = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (!navController.popBackStack()) navController.navigate("home")
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = trRes(R.string.action_back),
                            tint = motoTheme.primary
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showSavedRoutesSheet = true },
                        modifier = Modifier.size(48.dp)
                    ) {
                        BadgedBox(
                            badge = {
                                if (activeSavedCount > 0) {
                                    Badge(
                                        containerColor = motoTheme.primary,
                                        contentColor = motoTheme.onPrimary
                                    ) {
                                        Text("$activeSavedCount", fontSize = 9.sp)
                                    }
                                }
                            }
                        ) {
                            Icon(
                                Icons.Default.FolderOpen,
                                contentDescription = tr("Load Route", "Načítať trasu", "โหลดเส้นทาง"),
                                tint = motoTheme.secondary
                            )
                        }
                    }
                    IconButton(
                        onClick = { showSaveDialog = true },
                        enabled = waypoints.size >= 2,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Default.Save,
                            contentDescription = tr("Save Route", "Uložiť trasu", "บันทึกเส้นทาง"),
                            tint = if (waypoints.size >= 2) ApexEmeraldGreen else Color.DarkGray
                        )
                    }
                    IconButton(
                        onClick = {
                            viewModel.triggerImmediateDriveSync()
                            scope.launch { snackbarHostState.showSnackbar(syncStartedLabel) }
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Default.Sync,
                            contentDescription = tr("Sync Routes", "Synchronizovať trasy", "ซิงค์เส้นทาง"),
                            tint = motoTheme.secondary
                        )
                    }
                    if (waypoints.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                hasInitializedStart = true
                                waypoints = emptyList()
                                loadedRouteId = null
                                routeNameInput = ""
                                routeNoteInput = ""
                                locClear(locatingWaypointIds) { locatingWaypointIds = emptySet() }
                                invalidateComputedRoute()
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.Default.DeleteSweep,
                                contentDescription = tr("Clear", "Vymazať", "ล้างทั้งหมด"),
                                tint = RedlineCrimson
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = motoTheme.background)
            )
        },
        containerColor = motoTheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isMapExpanded) 440.dp else 290.dp)
            ) {
                val combinedOsmPoiPins = remember(placeSearchResults, enrichedPois) {
                    (enrichedPois.map { it.toMapPoiResultItem() } + placeSearchResults)
                        .filter { it.canPlotOnOsmMap }
                        .distinctBy { it.id }
                }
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
                    routePoints = puzzleState?.composedRoute?.points ?: selectedRoute?.points.orEmpty(),
                    waypoints = waypoints,
                    osmPoiPins = combinedOsmPoiPins,
                    isPoiFilterActive = enrichedPois.isNotEmpty() || placeSearchResults.isNotEmpty(),
                    cameraCommand = cameraCommand,
                    routeTerrainSegments = activeRoute?.terrainSegments.orEmpty(),
                    showTerrainColors = true,
                    previewRoutes = routeOptions,
                    selectedPreviewRouteId = if (puzzleModeEnabled) {
                        puzzleState?.baseRoute?.routeId ?: selectedOptionId
                    } else {
                        selectedOptionId
                    },
                    highlightedPuzzleSegments = if (puzzleModeEnabled) {
                        puzzleState?.pieces?.map { it.points }.orEmpty()
                    } else {
                        emptyList()
                    },
                    preferredRoadSegments = enabledPreferredRoadSegments,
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
                    onPoiClick = { poi ->
                        val matched = enrichedPois.firstOrNull { it.poi.id == poi.id }
                        if (matched != null && activeRoute != null) {
                            toggleEnrichedPoi(matched)
                        } else {
                            addPoiAsWaypoint(poi)
                        }
                    },
                    onPreviewRouteClick = { id ->
                        puzzleModeEnabled = false
                        puzzleState = null
                        selectedOptionId = id
                        computedRoute = routeOptions.firstOrNull { it.routeId == id } ?: computedRoute
                    },
                    onPreviewRouteTap = if (puzzleModeEnabled) {
                        { tappedRouteId, lat, lon ->
                            val currentPuzzle = puzzleState
                            val clickedRoute = routeOptions.firstOrNull { it.routeId == tappedRouteId }
                            if (currentPuzzle != null && clickedRoute != null) {
                                puzzleWorkJob?.cancel()
                                puzzleWorkJob = scope.launch {
                                    val nextState = withContext(Dispatchers.Default) {
                                        val piece = RoutePuzzleEngine.extractPieceAtTap(
                                            clickedRoute = clickedRoute,
                                            referenceRoutes = currentPuzzle.sourceRoutes,
                                            tapLat = lat,
                                            tapLon = lon
                                        ) ?: return@withContext null
                                        RoutePuzzleEngine.applyPiece(currentPuzzle, piece)
                                    }
                                    if (nextState != null && puzzleModeEnabled && puzzleState === currentPuzzle) {
                                        puzzleState = nextState
                                    }
                                }
                            }
                        }
                    } else {
                        null
                    },
                    onMapClick = { lat, lon -> addWaypointAt(lat, lon) },
                    onMapLongClick = { lat, lon -> longPressedCoord = lat to lon }
                )

                Surface(
                    color = motoTheme.background.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                ) {
                    Text(
                        text = routingStatus ?: tr(
                            "Tap map or search place below to add stops",
                            "Ťuknite na mapu alebo vyhľadajte miesto nižšie",
                            "แตะแผนที่หรือค้นหาสถานที่ด้านล่าง"
                        ),
                        color = if (routingStatus != null) WarningGold else Color.White,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        onClick = { isMapExpanded = !isMapExpanded },
                        color = motoTheme.background.copy(alpha = 0.88f),
                        shape = CircleShape,
                        border = BorderStroke(1.dp, motoTheme.border),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isMapExpanded) Icons.Default.CloseFullscreen else Icons.Default.OpenInFull,
                                contentDescription = tr("Resize map", "Zmeniť veľkosť mapy", "ปรับขนาดแผนที่"),
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            cameraCommand = MapCameraCommand(
                                id = System.nanoTime(),
                                flyToLat = startLat,
                                flyToLon = startLon,
                                flyToZoom = 13.0
                            )
                        },
                        color = motoTheme.background.copy(alpha = 0.88f),
                        shape = CircleShape,
                        border = BorderStroke(1.dp, motoTheme.secondary.copy(alpha = 0.65f)),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.MyLocation,
                                contentDescription = tr("Center on me", "Centrovať na polohu", "กึ่งกลางที่ตำแหน่งฉัน"),
                                tint = motoTheme.secondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    if (waypoints.size >= 2 || (activeRoute?.points?.size ?: 0) >= 2) {
                        Surface(
                            onClick = {
                                val pts = activeRoute?.points?.takeIf { it.size >= 2 }?.map { it.latitude to it.longitude }
                                    ?: waypoints.map { it.latitude to it.longitude }
                                if (pts.size >= 2) {
                                    cameraCommand = MapCameraCommand(
                                        id = System.nanoTime(),
                                        fitBounds = pts,
                                        fitPaddingBottomPx = 90
                                    )
                                }
                            },
                            color = motoTheme.background.copy(alpha = 0.88f),
                            shape = CircleShape,
                            border = BorderStroke(1.dp, motoTheme.primary.copy(alpha = 0.65f)),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.CenterFocusStrong,
                                    contentDescription = tr("Fit route", "Prispôsobiť trasu", "แสดงเส้นทางทั้งหมด"),
                                    tint = motoTheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Unified Place + Saved Places Search Bar
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = placeSearchQuery,
                        onValueChange = { placeSearchQuery = it },
                        label = {
                            Text(
                                tr(
                                    "Search city, saved place or POI",
                                    "Hľadať mesto, uložené miesto alebo POI",
                                    "ค้นหาเมือง สถานที่บันทึก หรือ POI"
                                )
                            )
                        },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = motoTheme.secondary) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { runPlaceSearch() }),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { runPlaceSearch() },
                        enabled = !isSearchingPlace && placeSearchQuery.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = motoTheme.secondary,
                            contentColor = motoTheme.onSecondary
                        ),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        if (isSearchingPlace) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = motoTheme.onSecondary)
                        } else {
                            Text(tr("Find", "Nájsť", "ค้นหา"), color = motoTheme.onSecondary, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (matchingSavedPlaces.isNotEmpty() || placeSearchResults.isNotEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                        border = BorderStroke(1.dp, motoTheme.secondary.copy(alpha = 0.6f))
                    ) {
                        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            matchingSavedPlaces.forEach { saved ->
                                val savedPoi = saved.toPoiResultItem()
                                val savedCat = MapPinCategory.resolveForPoi(savedPoi)
                                val savedColor = parseHexColor(savedCat.badgeColorHex, ApexEmeraldGreen)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable { addPoiAsWaypoint(savedPoi) }
                                        .padding(6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .background(savedColor.copy(alpha = 0.2f), CircleShape)
                                            .border(1.dp, savedColor, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(savedCat.composeIcon(), contentDescription = null, tint = savedColor, modifier = Modifier.size(15.dp))
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(saved.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        Text(
                                            text = listOf(
                                                tr("Saved place", "Uložené miesto", "สถานที่ที่บันทึกไว้"),
                                                saved.note
                                            ).filter { it.isNotBlank() }.joinToString(" • "),
                                            color = ApexEmeraldGreen,
                                            fontSize = 10.sp
                                        )
                                    }
                                    Icon(Icons.Default.AddLocationAlt, contentDescription = null, tint = ApexEmeraldGreen, modifier = Modifier.size(20.dp))
                                }
                            }
                            placeSearchResults.take(5).forEach { poi ->
                                val poiCat = MapPinCategory.resolveForPoi(poi)
                                val poiColor = parseHexColor(poiCat.badgeColorHex, motoTheme.secondary)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable { addPoiAsWaypoint(poi) }
                                        .padding(6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .background(poiColor.copy(alpha = 0.2f), CircleShape)
                                            .border(1.dp, poiColor, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(poiCat.composeIcon(), contentDescription = null, tint = poiColor, modifier = Modifier.size(15.dp))
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(poi.formattedBilingualName(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        val distTxt = poi.formattedDistance(settings.distanceUnit)
                                        val subTxt = listOf(distTxt, poi.address).filter { it.isNotBlank() }.joinToString(" • ")
                                        if (subTxt.isNotBlank()) {
                                            Text(subTxt, color = motoTheme.secondary, fontSize = 10.sp)
                                        }
                                    }
                                    Icon(Icons.Default.AddLocationAlt, contentDescription = null, tint = ApexEmeraldGreen, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }

                // Smart Start Picker (full card when empty, compact Start: Home | GPS switcher otherwise)
                if (waypoints.isEmpty()) {
                    PlannerStartPickerCard(
                        homeWaypoint = homeWaypoint,
                        hasValidGps = hasValidGps,
                        gpsLat = startLat,
                        gpsLon = startLon,
                        onStartFromHome = { setStartFromHome() },
                        onSetHome = { setStartFromHome() },
                        onStartFromGps = { setStartFromGps() },
                        onSaveGpsAsHome = {
                            if (resolvedGpsLat != null && resolvedGpsLon != null) {
                                viewModel.saveHomeLocation(resolvedGpsLat, resolvedGpsLon, name = homeLabelDefault)
                                scope.launch { snackbarHostState.showSnackbar(homeSavedLabel) }
                            }
                        }
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tr("Start:", "Štart:", "เริ่มต้น:"),
                            color = Color.Gray,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            onClick = { setStartFromHome() },
                            color = ApexEmeraldGreen.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, ApexEmeraldGreen.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.Home, contentDescription = null, tint = ApexEmeraldGreen, modifier = Modifier.size(16.dp))
                                Text(
                                    text = homeWaypoint?.name?.ifBlank { homeLabelDefault } ?: tr("Set Home", "Nastaviť Domov", "ตั้งค่าบ้าน"),
                                    color = ApexEmeraldGreen,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Surface(
                            onClick = { setStartFromGps() },
                            color = motoTheme.secondary.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, motoTheme.secondary.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.MyLocation, contentDescription = null, tint = motoTheme.secondary, modifier = Modifier.size(16.dp))
                                Text(
                                    text = tr("GPS", "GPS", "GPS"),
                                    color = motoTheme.secondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                // Compact Routing Profile Row + No Borders + Tune toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RoutingProfile.entries.forEach { prof ->
                        FilterChip(
                            selected = selectedDefaultProfile == prof,
                            onClick = { selectedDefaultProfile = prof },
                            modifier = Modifier.heightIn(min = 48.dp),
                            label = {
                                Text(
                                    text = prof.localizedLabel(appLang),
                                    fontSize = 11.sp
                                )
                            }
                        )
                    }
                    FilterChip(
                        selected = settings.avoidBorderCrossings,
                        onClick = {
                            val nextAvoid = !settings.avoidBorderCrossings
                            viewModel.setAvoidBorderCrossings(nextAvoid)
                            if (waypoints.size >= 2) {
                                calculateRouteOptions(avoidBordersOverride = nextAvoid)
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.PublicOff,
                                contentDescription = null,
                                tint = if (settings.avoidBorderCrossings) motoTheme.primary else Color.LightGray,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = motoTheme.primary.copy(alpha = 0.2f),
                            selectedLabelColor = motoTheme.primary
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
                    FilterChip(
                        selected = showTuneOptions,
                        onClick = { showTuneOptions = !showTuneOptions },
                        modifier = Modifier.heightIn(min = 48.dp),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                tint = if (showTuneOptions) motoTheme.secondary else Color.LightGray,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = motoTheme.secondary.copy(alpha = 0.2f),
                            selectedLabelColor = motoTheme.secondary
                        ),
                        label = {
                            Text(
                                text = tr("Tune", "Ladenie", "ปรับแต่ง"),
                                fontSize = 11.sp
                            )
                        }
                    )
                    FilterChip(
                        selected = enabledPreferredRoadCount > 0,
                        onClick = { showPreferredRoadsSheet = true },
                        modifier = Modifier.heightIn(min = 48.dp),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.AltRoute,
                                contentDescription = null,
                                tint = if (enabledPreferredRoadCount > 0) Color(0xFFFFD54F) else Color.LightGray,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFFFFD54F).copy(alpha = 0.2f),
                            selectedLabelColor = Color(0xFFFFD54F)
                        ),
                        label = {
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%s (%d)",
                                    tr("Roads", "Cesty", "ถนน"),
                                    enabledPreferredRoadCount
                                ),
                                fontSize = 11.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    )
                }

                AnimatedVisibility(visible = showTuneOptions) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                        border = BorderStroke(1.dp, motoTheme.border)
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (!isCarProfile) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    MotorbikeType.entries.forEach { motoType ->
                                        val selected = motoType in activeBikeTypes
                                        FilterChip(
                                            selected = selected,
                                            modifier = Modifier.heightIn(min = 48.dp),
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
                                            label = { Text(motoType.localizedLabel(appLang), fontSize = 11.sp) }
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                MapPinCategory.PLANNER_PICKABLE.forEach { cat ->
                                    val catColor = parseHexColor(cat.badgeColorHex, motoTheme.primary)
                                    val isSelected = selectedPointIcon == cat
                                    FilterChip(
                                        selected = isSelected,
                                        modifier = Modifier.heightIn(min = 48.dp),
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
                                            Text(text = cat.label(appLang), fontSize = 11.sp)
                                        }
                                    )
                                }
                            }

                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                FilterChip(
                                    selected = addAsShapingPoint,
                                    modifier = Modifier.heightIn(min = 48.dp),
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
                                            text = if (addAsShapingPoint) {
                                                tr("Shaping Point", "Tvarovací bod", "จุดดึงเส้นทาง")
                                            } else {
                                                tr("Stop Waypoint", "Prejazdný bod", "จุดแวะ")
                                            },
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                )
                            }
                        }
                    }
                }

                // Itinerary Card with drag-to-reorder, 2-opt Optimize, Loop, Reverse, inline rename, between-stop `+`
                PlannerItineraryCard(
                    waypoints = waypoints,
                    defaultProfile = selectedDefaultProfile,
                    distanceUnit = settings.distanceUnit,
                    locatingWaypointIds = locatingWaypointIds,
                    onMoveWaypoint = { fromIdx, toIdx ->
                        waypoints = PlannerWaypointHelper.moveWaypoint(waypoints, fromIdx, toIdx)
                        invalidateComputedRoute()
                    },
                    onRenameWaypoint = { wpId, newName ->
                        waypoints = waypoints.map { if (it.id == wpId) it.copy(name = newName) else it }
                    },
                    onChangeLegProfile = { wpIdx, profile ->
                        waypoints = waypoints.mapIndexed { i, item ->
                            if (i == wpIdx) item.copy(legProfileCode = profile.code) else item
                        }
                        invalidateComputedRoute()
                    },
                    onRemoveWaypoint = { wpIdx ->
                        hasInitializedStart = true
                        waypoints = waypoints.filterIndexed { i, _ -> i != wpIdx }
                        invalidateComputedRoute()
                    },
                    onAddStopBetween = { afterIdx ->
                        betweenInsertAfterIndex = afterIdx
                        betweenSearchQuery = ""
                        val cat = betweenCategory ?: OsmPoiCategory.CAFE
                        betweenCategory = cat
                        runBetweenSearch(afterIdx, cat, "")
                    },
                    onOptimizeOrder = {
                        waypoints = PlannerWaypointHelper.optimizeWaypointOrder(waypoints)
                        invalidateComputedRoute()
                    },
                    onMakeRoundTrip = {
                        val first = waypoints.firstOrNull() ?: return@PlannerItineraryCard
                        waypoints = waypoints + first.copy(
                            id = UUID.randomUUID().toString(),
                            isShapingPoint = false,
                            iconCategory = MapPinCategory.FINISH.name,
                            legProfileCode = selectedDefaultProfile.code
                        )
                        invalidateComputedRoute()
                    },
                    onReverseOrder = {
                        waypoints = PlannerWaypointHelper.reverseWaypoints(waypoints)
                        invalidateComputedRoute()
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { calculateRouteOptions() },
                        enabled = waypoints.size >= 2 && !isCalculating,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = motoTheme.primary,
                            contentColor = motoTheme.onPrimary
                        ),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        if (isCalculating) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = motoTheme.onPrimary)
                        } else {
                            Icon(Icons.Default.Route, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = tr("Calculate Route", "Vypočítať trasu", "คำนวณเส้นทาง"),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    if (waypoints.size >= 2 && activeRoute == null && !isCalculating) {
                        OutlinedButton(
                            onClick = { showSaveDialog = true },
                            border = BorderStroke(1.dp, motoTheme.secondary),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(
                                Icons.Default.Save,
                                contentDescription = null,
                                tint = motoTheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = trRes(R.string.action_save),
                                color = motoTheme.secondary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Computed Route Summary + Route Options + Terrain Breakdown + Elevation Profile
                activeRoute?.let { route ->
                    val distKm = route.distanceMeters / 1000.0
                    val durationText = formatPlannerDuration(route.durationSeconds, appLang)
                    val routeTitleForStyle = routeNameInput.ifBlank {
                        if (waypoints.size >= 2) "${waypoints.first().name} → ${waypoints.last().name}" else route.name
                    }

                    Card(
                        colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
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
                                    color = motoTheme.secondary,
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
                                            color = motoTheme.primary.copy(alpha = 0.16f),
                                            border = BorderStroke(1.dp, motoTheme.primary.copy(alpha = 0.65f)),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = trRes(R.string.nav_border_badge, chain),
                                                color = motoTheme.primary,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                maxLines = 1
                                            )
                                        }
                                    }
                                    if (route.curveCount > 0) {
                                        Surface(
                                            color = motoTheme.primary.copy(alpha = 0.16f),
                                            border = BorderStroke(1.dp, motoTheme.primary.copy(alpha = 0.55f)),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = "${route.curveCount} ${tr("curves", "zákrut", "โค้ง")}",
                                                color = motoTheme.primary,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    if (route.scenicPoiCount > 0) {
                                        Surface(
                                            color = motoTheme.secondary.copy(alpha = 0.16f),
                                            border = BorderStroke(1.dp, motoTheme.secondary.copy(alpha = 0.55f)),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = "★ ${route.scenicPoiCount} ${tr("viewpoints", "vyhliadky", "จุดชมวิว")}",
                                                color = motoTheme.secondary,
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
                                        val isSelectedStyle = !puzzleModeEnabled && route.styleCode.equals(style.code, ignoreCase = true)
                                        val isLoadingStyle = loadingExtraStyleCode == style.code
                                        val chipLabel = style.localizedLabel(appLang)
                                        Surface(
                                            onClick = {
                                                puzzleModeEnabled = false
                                                puzzleState = null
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
                                                                    styleRes.exceptionOrNull()?.message ?: appLang.pick(
                                                                        "Routing error",
                                                                        "Chyba výpočtu trasy",
                                                                        "เกิดข้อผิดพลาดในการคำนวณเส้นทาง"
                                                                    )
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
                                                existing != null -> motoTheme.surfaceElevated
                                                else -> motoTheme.background.copy(alpha = 0.7f)
                                            },
                                            border = BorderStroke(
                                                width = if (isSelectedStyle) 1.5.dp else 1.dp,
                                                color = when {
                                                    isSelectedStyle -> ApexEmeraldGreen
                                                    existing != null -> motoTheme.secondary.copy(alpha = 0.45f)
                                                    else -> motoTheme.border
                                                }
                                            ),
                                            shape = RoundedCornerShape(999.dp),
                                            modifier = Modifier.heightIn(min = 48.dp)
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
                                                        color = motoTheme.secondary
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

                                    if (routeOptions.size >= 2) {
                                        FilterChip(
                                            selected = puzzleModeEnabled,
                                            onClick = {
                                                if (puzzleModeEnabled) {
                                                    puzzleModeEnabled = false
                                                    puzzleState = null
                                                } else {
                                                    puzzleModeEnabled = true
                                                    puzzleState = RoutePuzzleEngine.startSession(
                                                        baseRoute = selectedRoute ?: routeOptions.first(),
                                                        sourceRoutes = routeOptions
                                                    )
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.Extension,
                                                    contentDescription = null,
                                                    tint = if (puzzleModeEnabled) Color(0xFFE040FB) else Color.LightGray,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = Color(0xFFE040FB).copy(alpha = 0.22f),
                                                selectedLabelColor = Color.White
                                            ),
                                            label = {
                                                Text(
                                                    text = tr("User Defined", "Vlastná (Puzzle)", "กำหนดเอง"),
                                                    fontSize = 11.sp,
                                                    fontWeight = if (puzzleModeEnabled) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        )
                                    }
                                }
                            }

                            if (puzzleModeEnabled) {
                                puzzleState?.let { pState ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = motoTheme.background),
                                        border = BorderStroke(1.dp, Color(0xFFE040FB).copy(alpha = 0.65f))
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Extension,
                                                        contentDescription = null,
                                                        tint = Color(0xFFE040FB),
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Text(
                                                        text = String.format(
                                                            Locale.US,
                                                            "%s: %d",
                                                            tr("Pieces", "Úseky", "ชิ้นส่วน"),
                                                            pState.pieces.size
                                                        ),
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 12.sp
                                                    )
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    OutlinedButton(
                                                        onClick = {
                                                            puzzleWorkJob?.cancel()
                                                            puzzleWorkJob = scope.launch {
                                                                val undone = withContext(Dispatchers.Default) {
                                                                    RoutePuzzleEngine.undoLastPiece(pState)
                                                                }
                                                                if (puzzleModeEnabled && puzzleState === pState) {
                                                                    puzzleState = undone
                                                                }
                                                            }
                                                        },
                                                        enabled = pState.pieces.isNotEmpty(),
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                        modifier = Modifier.heightIn(min = 48.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.AutoMirrored.Filled.Undo,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(15.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text(
                                                            text = tr("Undo", "Späť", "เลิกทำ"),
                                                            fontSize = 11.sp
                                                        )
                                                    }
                                                    OutlinedButton(
                                                        onClick = { puzzleState = RoutePuzzleEngine.reset(pState) },
                                                        enabled = pState.pieces.isNotEmpty(),
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                        modifier = Modifier.heightIn(min = 48.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Refresh,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(15.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text(
                                                            text = tr("Reset", "Reset", "รีเซ็ต"),
                                                            fontSize = 11.sp
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                text = tr(
                                                    "Tap any alternate route on the map to splice segments.",
                                                    "Ťuknite na alternatívnu trasu na mape pre vloženie úseku.",
                                                    "แตะเส้นทางอื่นบนแผนที่เพื่อต่อช่วงเส้นทาง"
                                                ),
                                                color = Color.LightGray,
                                                fontSize = 11.sp
                                            )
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
                                        val isSelected = !puzzleModeEnabled && option.routeId == (selectedOptionId ?: route.routeId)
                                        val optDistKm = option.distanceMeters / 1000.0
                                        val optDurationText = formatPlannerDuration(option.durationSeconds, appLang)
                                        val optLabel = option.localizedOptionLabel(appLang)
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
                                                    puzzleModeEnabled = false
                                                    puzzleState = null
                                                    selectedOptionId = option.routeId
                                                    computedRoute = option
                                                },
                                            colors = CardDefaults.cardColors(
                                                containerColor = if (isSelected) motoTheme.surfaceElevated else motoTheme.background
                                            ),
                                            border = BorderStroke(
                                                width = if (isSelected) 1.5.dp else 1.dp,
                                                color = if (isSelected) ApexEmeraldGreen else motoTheme.border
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
                                                    color = motoTheme.secondary,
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
                                                                color = motoTheme.primary.copy(alpha = 0.16f),
                                                                border = BorderStroke(1.dp, motoTheme.primary.copy(alpha = 0.65f)),
                                                                shape = RoundedCornerShape(5.dp)
                                                            ) {
                                                                Text(
                                                                    text = trRes(R.string.nav_border_badge, chain),
                                                                    color = motoTheme.primary,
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
                                                                color = motoTheme.secondary.copy(alpha = 0.14f),
                                                                border = BorderStroke(1.dp, motoTheme.secondary.copy(alpha = 0.5f)),
                                                                shape = RoundedCornerShape(5.dp)
                                                            ) {
                                                                Text(
                                                                    text = trRes(
                                                                        R.string.nav_longer_scenic_badge,
                                                                        UnitFormatter.formatDistance(extraDistM / 1000.0, settings.distanceUnit)
                                                                    ),
                                                                    color = motoTheme.secondary,
                                                                    fontSize = 9.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                                                    maxLines = 1
                                                                )
                                                            }
                                                        }
                                                        if (option.curveCount > 0) {
                                                            Surface(
                                                                color = motoTheme.primary.copy(alpha = 0.16f),
                                                                border = BorderStroke(1.dp, motoTheme.primary.copy(alpha = 0.55f)),
                                                                shape = RoundedCornerShape(5.dp)
                                                            ) {
                                                                Text(
                                                                    text = "${option.curveCount} ${tr("curves", "zákrut", "โค้ง")}",
                                                                    color = motoTheme.primary,
                                                                    fontSize = 9.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                                                    maxLines = 1
                                                                )
                                                            }
                                                        }
                                                        if (option.scenicPoiCount > 0) {
                                                            Surface(
                                                                color = motoTheme.secondary.copy(alpha = 0.16f),
                                                                border = BorderStroke(1.dp, motoTheme.secondary.copy(alpha = 0.55f)),
                                                                shape = RoundedCornerShape(5.dp)
                                                            ) {
                                                                Text(
                                                                    text = "★ ${option.scenicPoiCount} ${tr("viewpoints", "vyhliadky", "จุดชมวิว")}",
                                                                    color = motoTheme.secondary,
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
                                    appLang = appLang,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            ElevationProfileCanvas(
                                elevationsMeters = route.points.map { it.elevationMeters },
                                modifier = Modifier.fillMaxWidth().height(72.dp)
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { showSaveDialog = true },
                                    border = BorderStroke(1.dp, motoTheme.secondary),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.Save, contentDescription = null, tint = motoTheme.secondary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = trRes(R.string.action_save),
                                        color = motoTheme.secondary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        if (enrichedPois.isNotEmpty() || isEnriching) {
                                            showEnrichSheet = true
                                        } else {
                                            runRouteEnrichment(route)
                                        }
                                    },
                                    border = BorderStroke(1.dp, motoTheme.primary),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                ) {
                                    if (isEnriching) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(15.dp),
                                            strokeWidth = 2.dp,
                                            color = motoTheme.primary
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            tint = motoTheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = appLang.pick("Enrich", "Obohatiť", "เพิ่มจุดแวะ"),
                                        color = motoTheme.primary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (enrichedPois.isNotEmpty()) {
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Badge(
                                            containerColor = motoTheme.primary,
                                            contentColor = motoTheme.onPrimary
                                        ) {
                                            Text(
                                                text = enrichedPois.size.toString(),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                                Button(
                                    onClick = { startRouteOnMap(route) },
                                    colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.Navigation, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = trRes(R.string.nav_start),
                                        color = Color.Black,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (isPendingBetweenInsert) {
        val afterIdx = betweenInsertAfterIndex
        if (afterIdx != null && afterIdx in 0 until waypoints.lastIndex) {
            val fromWp = waypoints[afterIdx]
            val toWp = waypoints[afterIdx + 1]
            AddBetweenStopSheet(
                from = fromWp,
                to = toWp,
                selectedCategory = betweenCategory,
                searchQuery = betweenSearchQuery,
                isLoading = isBetweenSearching,
                results = betweenSearchResults,
                distanceUnit = settings.distanceUnit,
                onSelectCategory = { cat ->
                    betweenCategory = cat
                    betweenSearchQuery = ""
                    runBetweenSearch(afterIdx, cat, "")
                },
                onSearchQueryChange = { q -> betweenSearchQuery = q },
                onRunQuerySearch = {
                    if (betweenSearchQuery.isNotBlank()) {
                        runBetweenSearch(afterIdx, null, betweenSearchQuery)
                    }
                },
                onInsertPoi = { ranked ->
                    val poi = ranked.poi
                    val cat = MapPinCategory.resolveForPoi(poi)
                    val newWp = RouteWaypoint(
                        id = UUID.randomUUID().toString(),
                        latitude = poi.latitude,
                        longitude = poi.longitude,
                        name = poi.formattedBilingualName().ifBlank { poi.name },
                        isShapingPoint = false,
                        legProfileCode = selectedDefaultProfile.code,
                        iconCategory = cat.name
                    )
                    waypoints = PlannerWaypointHelper.insertWaypointBetween(waypoints, afterIdx, newWp)
                    betweenSearchJob?.cancel()
                    betweenInsertAfterIndex = null
                    isBetweenSearching = false
                    invalidateComputedRoute()
                    cameraCommand = MapCameraCommand(
                        id = System.nanoTime(),
                        flyToLat = poi.latitude,
                        flyToLon = poi.longitude,
                        flyToZoom = 12.5
                    )
                },
                onDismiss = {
                    betweenSearchJob?.cancel()
                    betweenInsertAfterIndex = null
                    isBetweenSearching = false
                }
            )
        } else {
            betweenInsertAfterIndex = null
            isBetweenSearching = false
        }
    }

    LaunchedEffect(showSavedRoutesSheet) {
        if (showSavedRoutesSheet) {
            com.motogeek.telemetry.domain.sync.DriveSyncScheduler.quickSync(context, force = true)
        }
    }

    if (showSavedRoutesSheet) {
        UnifiedSavedRoutesSheet(
            savedRoutes = savedRoutes,
            distanceUnit = settings.distanceUnit,
            altitudeUnit = settings.altitudeUnit,
            onLoadRoute = { entity -> loadSavedRouteIntoEditor(entity) },
            onNavigateRoute = { entity ->
                val route = SavedRouteHelper.decodeSavedRoute(entity).route
                showSavedRoutesSheet = false
                startRouteOnMap(route)
            },
            onSyncNow = {
                viewModel.triggerImmediateDriveSync()
                scope.launch { snackbarHostState.showSnackbar(syncStartedLabel) }
            },
            onUpdateMeta = { id, name, note ->
                viewModel.updatePlannedRouteMeta(id, name, note)
                if (loadedRouteId == id) {
                    routeNameInput = name
                    routeNoteInput = note
                }
            },
            onDuplicateRoute = { entity ->
                viewModel.duplicatePlannedRoute(entity)
            },
            onDeleteRoute = { entity ->
                viewModel.deletePlannedRoute(entity.routeId)
                if (loadedRouteId == entity.routeId) {
                    loadedRouteId = null
                }
            },
            onDismiss = { showSavedRoutesSheet = false }
        )
    }

    if (showSaveDialog && waypoints.size >= 2) {
        val editingSavedEntity = loadedRouteId?.let { id ->
            savedRoutes.firstOrNull { !it.isDeleted && it.routeId == id }
        }
        val editingSavedRouteId = editingSavedEntity?.routeId
        val editingSavedRouteNote = routeNoteInput.ifBlank { editingSavedEntity?.note.orEmpty() }
        val defaultTitle = routeNameInput.ifBlank {
            "${waypoints.first().name} → ${waypoints.last().name}"
        }
        val baseSaveRoute = (puzzleState?.composedRoute ?: selectedRoute)
            ?: PlannerWaypointHelper.buildDraftRoute(
                routeId = editingSavedRouteId ?: UUID.randomUUID().toString(),
                name = defaultTitle,
                profileCode = selectedDefaultProfile.code,
                waypoints = waypoints
            )
        val activeSaveRoute = baseSaveRoute.copy(
            routeId = editingSavedRouteId ?: baseSaveRoute.routeId,
            name = routeNameInput.ifBlank { baseSaveRoute.name },
            waypoints = waypoints,
            encodedPolyline = if (baseSaveRoute.points.isNotEmpty()) {
                PolylineCodec.encode(baseSaveRoute.points)
            } else {
                baseSaveRoute.encodedPolyline
            }
        )
        SaveRouteSheetDialog(
            route = activeSaveRoute,
            initialName = routeNameInput.ifBlank { SavedRouteHelper.suggestDefaultRouteName(activeSaveRoute) },
            initialNote = editingSavedRouteNote,
            existingSavedId = editingSavedRouteId,
            distanceUnit = settings.distanceUnit,
            altitudeUnit = settings.altitudeUnit,
            onConfirmSave = { finalName, finalNote, overwrite ->
                val targetId = if (overwrite && editingSavedRouteId != null) {
                    editingSavedRouteId
                } else {
                    UUID.randomUUID().toString()
                }
                val finalRoute = SavedRouteHelper.prepareRouteForSave(
                    route = activeSaveRoute,
                    name = finalName.ifBlank { defaultTitle },
                    routeIdOverride = targetId,
                    fallbackWaypoints = waypoints
                )
                routeNameInput = finalRoute.name
                routeNoteInput = finalNote
                loadedRouteId = finalRoute.routeId
                if (computedRoute != null && routeOptions.isEmpty()) {
                    computedRoute = finalRoute
                }
                viewModel.savePlannedRoute(
                    route = finalRoute,
                    vehicleProfile = activeVehicle?.resolvedProfileType()?.code ?: "MOTO_ROAD",
                    note = finalNote
                )
                showSaveDialog = false
                scope.launch { snackbarHostState.showSnackbar(routeSavedLabel) }
            },
            onDismiss = { showSaveDialog = false }
        )
    }

    if (showEnrichSheet) {
        RouteEnrichSheetDialog(
            enrichedPois = enrichedPois,
            isLoading = isEnriching,
            waypoints = waypoints,
            distanceUnit = settings.distanceUnit,
            appLang = appLang,
            selectedCategories = enrichSelectedCategories,
            onToggleCategory = { cat ->
                val next = if (cat in enrichSelectedCategories) {
                    if (enrichSelectedCategories.size <= 1) enrichSelectedCategories
                    else enrichSelectedCategories - cat
                } else {
                    enrichSelectedCategories + cat
                }
                if (next != enrichSelectedCategories) {
                    enrichSelectedCategories = next
                    activeRoute?.let { runRouteEnrichment(it, next) }
                }
            },
            onTogglePoi = { item -> toggleEnrichedPoi(item) },
            onFocusPoi = { item ->
                showEnrichSheet = false
                cameraCommand = MapCameraCommand(
                    id = System.nanoTime(),
                    flyToLat = item.poi.latitude,
                    flyToLon = item.poi.longitude,
                    flyToZoom = 14.0
                )
            },
            onRefresh = {
                activeRoute?.let { runRouteEnrichment(it, enrichSelectedCategories) }
            },
            onDismiss = { showEnrichSheet = false }
        )
    }

    if (showPreferredRoadsSheet) {
        PreferredRoadsSheet(
            roads = preferredRoads,
            distanceUnit = settings.distanceUnit,
            onToggleRoad = { id, enabled ->
                viewModel.togglePreferredRoad(id, enabled)
                recomputeIfReady()
            },
            onShowOnMap = { road ->
                cameraCommand = MapCameraCommand(
                    id = System.nanoTime(),
                    flyToLat = road.midLat,
                    flyToLon = road.midLon,
                    flyToZoom = 14.5
                )
                showPreferredRoadsSheet = false
            },
            onDeleteRoad = { id ->
                viewModel.removePreferredRoad(id)
                recomputeIfReady()
            },
            onClearAll = {
                viewModel.clearPreferredRoads()
                recomputeIfReady()
            },
            onDismiss = { showPreferredRoadsSheet = false }
        )
    }

    longPressedCoord?.let { (pressedLat, pressedLon) ->
        AlertDialog(
            onDismissRequest = {
                if (!isExtractingPreferredRoad) {
                    longPressedCoord = null
                }
            },
            containerColor = motoTheme.surface,
            title = {
                Text(
                    text = tr("Map Point", "Bod na mape", "จุดบนแผนที่"),
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = String.format(Locale.US, "%.5f, %.5f", pressedLat, pressedLon),
                        color = motoTheme.secondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = tr(
                            "Add this point as a waypoint or always prefer riding this road.",
                            "Pridajte tento bod do trasy alebo vždy uprednostnite túto cestu.",
                            "เพิ่มจุดนี้เป็นจุดแวะหรือกำหนดให้ใช้ถนนสายนี้เป็นหลัก"
                        ),
                        color = Color.LightGray,
                        fontSize = 13.sp
                    )
                    Button(
                        onClick = {
                            longPressedCoord = null
                            addWaypointAt(pressedLat, pressedLon)
                        },
                        enabled = !isExtractingPreferredRoad,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = motoTheme.secondary,
                            contentColor = motoTheme.onSecondary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AddLocationAlt,
                            contentDescription = null,
                            tint = motoTheme.onSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tr("Add Waypoint", "Pridať bod", "เพิ่มจุดแวะ"),
                            color = motoTheme.onSecondary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Button(
                        onClick = {
                            if (isExtractingPreferredRoad) return@Button
                            isExtractingPreferredRoad = true
                            scope.launch {
                                val segment: PreferredRoadSegment = try {
                                    val osmRoad = withTimeoutOrNull(4500L) {
                                        viewModel.osmFreeSearchClient.fetchRoadSegmentBetweenCrossings(
                                            pressedLat,
                                            pressedLon
                                        )
                                    }
                                    if (osmRoad != null) {
                                        osmRoad
                                    } else {
                                        val candidateRoutes = routeOptions.ifEmpty { listOfNotNull(computedRoute) }
                                        val nearestPreview = RoutePuzzleEngine.findNearestRouteAtTap(
                                            routes = candidateRoutes,
                                            preferredExcludeRouteId = null,
                                            tapLat = pressedLat,
                                            tapLon = pressedLon,
                                            maxDistanceMeters = 350.0
                                        )
                                        val previewPiece = if (nearestPreview != null) {
                                            RoutePuzzleEngine.extractPieceAtTap(
                                                clickedRoute = nearestPreview,
                                                referenceRoutes = candidateRoutes,
                                                tapLat = pressedLat,
                                                tapLon = pressedLon
                                            )
                                        } else {
                                            null
                                        }
                                        val fromPreview = previewPiece?.let { piece ->
                                            PreferredRoadHelper.buildFromPreviewSegment(
                                                name = piece.sourceLabel,
                                                points = piece.points
                                            )
                                        }
                                        if (fromPreview != null) {
                                            fromPreview
                                        } else {
                                            val revName = withTimeoutOrNull(2500L) {
                                                viewModel.osmFreeSearchClient.reverseGeocode(pressedLat, pressedLon)
                                            }
                                            val cleanName = PlannerWaypointHelper.formatPlaceLabel(revName)
                                                ?: String.format(Locale.US, "%.4f, %.4f", pressedLat, pressedLon)
                                            PreferredRoadHelper.buildOfflineAnchor(
                                                lat = pressedLat,
                                                lon = pressedLon,
                                                name = cleanName
                                            )
                                        }
                                    }
                                } finally {
                                    isExtractingPreferredRoad = false
                                    longPressedCoord = null
                                }
                                viewModel.addPreferredRoad(segment)
                                recomputeIfReady()
                                val snackRes = snackbarHostState.showSnackbar(
                                    message = String.format(
                                        Locale.US,
                                        "%s: %s",
                                        appLang.pick(
                                            "Preferred road added",
                                            "Preferovaná cesta pridaná",
                                            "เพิ่มถนนหลักแล้ว"
                                        ),
                                        segment.name
                                    ),
                                    actionLabel = appLang.pick("Undo", "Späť", "เลิกทำ"),
                                    duration = SnackbarDuration.Short
                                )
                                if (snackRes == SnackbarResult.ActionPerformed) {
                                    viewModel.removePreferredRoad(segment.id)
                                    recomputeIfReady()
                                }
                            }
                        },
                        enabled = !isExtractingPreferredRoad,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD54F)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        if (isExtractingPreferredRoad) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.Black
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.AltRoute,
                                contentDescription = null,
                                tint = Color.Black,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tr("Always Use This Road", "Vždy použiť túto cestu", "ใช้ถนนนี้เสมอ"),
                            color = Color.Black,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = { longPressedCoord = null },
                    enabled = !isExtractingPreferredRoad,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = tr("Cancel", "Zrušiť", "ยกเลิก"),
                        color = Color.LightGray
                    )
                }
            }
        )
    }
}

private inline fun locClear(ids: Set<String>, clear: () -> Unit) {
    if (ids.isNotEmpty()) clear()
}

private fun buildHomeStartWaypoint(
    home: SavedWaypointEntity,
    profileCode: String,
    defaultName: String = "Home"
): RouteWaypoint = RouteWaypoint(
    id = UUID.randomUUID().toString(),
    latitude = home.latitude,
    longitude = home.longitude,
    name = home.name.ifBlank { defaultName },
    isShapingPoint = false,
    legProfileCode = profileCode,
    iconCategory = MapPinCategory.HOME.name
)

private fun SavedWaypointEntity.toPoiResultItem(): PoiResultItem = PoiResultItem(
    id = waypointId,
    name = name,
    category = category,
    address = note,
    latitude = latitude,
    longitude = longitude,
    source = PoiLayerSource.OSM_FREE_SEARCH,
    localName = name
)

@Composable
private fun TerrainBreakdownBar(
    breakdown: TerrainBreakdown,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(3.dp))
            .background(motoTheme.border)
    ) {
        if (!breakdown.hasData()) return@Row
        RouteTerrainType.entries.forEach { type ->
            val frac = breakdown.fraction(type)
            if (frac > 0.005f) {
                Box(
                    modifier = Modifier
                        .weight(frac)
                        .fillMaxHeight()
                        .background(parseHexColor(type.colorHex, motoTheme.secondary))
                )
            }
        }
    }
}

@Composable
private fun TerrainLegendRow(
    breakdown: TerrainBreakdown,
    appLang: AppLang,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RouteTerrainType.entries.forEach { type ->
            val pct = breakdown.percent(type)
            val color = parseHexColor(type.colorHex, motoTheme.secondary)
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
                    text = "${type.localizedLabel(appLang)} $pct%",
                    color = Color.LightGray,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

private fun MotorbikeType.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.EN -> labelEn
    AppLang.SK -> labelSk
    AppLang.TH -> when (this) {
        MotorbikeType.ROAD_SPORT -> "ทางเรียบ / สปอร์ต"
        MotorbikeType.TOURING -> "ทัวร์ริ่ง"
        MotorbikeType.ADVENTURE -> "แอดเวนเจอร์"
        MotorbikeType.ENDURO -> "ออฟโรด"
        MotorbikeType.SCOOTER_URBAN -> "สกู๊ตเตอร์ / ในเมือง"
    }
}

private fun RoutePreviewStyle.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.EN -> labelEn
    AppLang.SK -> labelSk
    AppLang.TH -> when (this) {
        RoutePreviewStyle.FASTEST -> "เร็วที่สุด"
        RoutePreviewStyle.TOURING -> "ทัวร์ริ่งไหลลื่น"
        RoutePreviewStyle.CURVY -> "ถนนโค้ง"
        RoutePreviewStyle.EXTRA_CURVY -> "โค้งเยอะพิเศษ (ไกลขึ้น)"
        RoutePreviewStyle.NICEST -> "วิวสวยที่สุด"
        RoutePreviewStyle.NO_ENDURO -> "ไม่เข้าออฟโรด"
        RoutePreviewStyle.NO_HIGHWAYS -> "เลี่ยงทางหลวง"
        RoutePreviewStyle.ADVENTURE -> "แอดเวนเจอร์ผสม"
        RoutePreviewStyle.GRAVEL_EXPLORER -> "สำรวจทางลูกรัง"
        RoutePreviewStyle.MOSTLY_ENDURO -> "ออฟโรดเป็นหลัก"
        RoutePreviewStyle.HARD_ENDURO -> "ออฟโรดโหด"
    }
}

private fun RouteTerrainType.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.EN -> labelEn
    AppLang.SK -> labelSk
    AppLang.TH -> when (this) {
        RouteTerrainType.ROAD -> "ถนนสายหลัก"
        RouteTerrainType.PAVED -> "ถนนสายรอง"
        RouteTerrainType.UNPAVED -> "ถนนลูกรัง/ชนบท"
        RouteTerrainType.ENDURO -> "เอนดูโร"
    }
}

private fun ComputedRoute.localizedOptionLabel(appLang: AppLang): String = when (appLang) {
    AppLang.SK -> optionLabelSk.ifBlank {
        optionLabelEn.ifBlank { RoutingProfile.fromCode(profileCode).localizedLabel(AppLang.SK) }
    }
    AppLang.EN -> optionLabelEn.ifBlank {
        RoutingProfile.fromCode(profileCode).localizedLabel(AppLang.EN)
    }
    AppLang.TH -> {
        val style = RoutePreviewStyle.fromCode(styleCode)
        when {
            style != null && optionLabelEn.endsWith(" (Alt)") -> "${style.localizedLabel(AppLang.TH)} (ทางเลือก)"
            style != null -> style.localizedLabel(AppLang.TH)
            optionLabelEn == "Custom Mixed" -> "ผสมผสานกำหนดเอง"
            optionLabelEn == "Direct (No Road)" -> "เส้นตรง (นอกถนน)"
            optionLabelEn == "User Defined" -> "กำหนดเอง"
            optionLabelEn == "No Tolls / Scenic" -> "เลี่ยงค่าผ่านทาง / วิวสวย"
            optionLabelEn == "Fastest Route" -> "เส้นทางเร็วที่สุด"
            optionLabelEn == "Alternative Route" -> "เส้นทางทางเลือก"
            optionLabelEn.startsWith("Alternative ") -> "ทางเลือก ${optionLabelEn.removePrefix("Alternative ")}"
            optionLabelEn.startsWith("Option ") -> "ตัวเลือก ${optionLabelEn.removePrefix("Option ")}"
            else -> {
                val matchedProfile = RoutingProfile.entries.firstOrNull { it.labelEn == optionLabelEn }
                matchedProfile?.localizedLabel(AppLang.TH)
                    ?: optionLabelEn.ifBlank { RoutingProfile.fromCode(profileCode).localizedLabel(AppLang.TH) }
            }
        }
    }
}

private fun formatPlannerDuration(durationSeconds: Long, appLang: AppLang = AppLang.EN): String {
    val totalMin = (durationSeconds / 60L).coerceAtLeast(1L)
    return if (totalMin >= 60L) {
        val hours = totalMin / 60L
        val mins = totalMin % 60L
        when (appLang) {
            AppLang.TH -> if (mins > 0L) "$hours ชม. $mins นาที" else "$hours ชม."
            AppLang.EN, AppLang.SK -> if (mins > 0L) "${hours}h ${mins}m" else "${hours}h"
        }
    } else {
        when (appLang) {
            AppLang.TH -> "$totalMin นาที"
            AppLang.EN, AppLang.SK -> "$totalMin min"
        }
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
    val motoTheme = LocalMotoTheme.current
    val clean = remember(elevationsMeters) {
        elevationsMeters.filter { it.isFinite() }
    }
    val cache = remember(clean) { ElevationPathCache() }
    Canvas(modifier = modifier.background(motoTheme.background, RoundedCornerShape(6.dp))) {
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
        drawPath(cache.path, color = motoTheme.secondary, style = Stroke(width = 3f))
    }
}
