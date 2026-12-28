package com.motogeek.telemetry.ui

import android.Manifest
import android.app.Activity
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.LruCache
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.navigation.NavController
import com.motogeek.telemetry.BuildConfig
import com.motogeek.telemetry.R
import com.motogeek.telemetry.data.local.NavWaypointState
import com.motogeek.telemetry.data.local.SavedWaypointEntity
import com.motogeek.telemetry.data.local.VehicleProfileType
import com.motogeek.telemetry.domain.ble.BleTelemetrySnapshot
import com.motogeek.telemetry.domain.dsp.DeviceHeadingMath
import com.motogeek.telemetry.domain.maps.MapColorConfig
import com.motogeek.telemetry.domain.maps.MapColorPreset
import com.motogeek.telemetry.domain.maps.MapRenderOptions
import com.motogeek.telemetry.domain.maps.MapSourceOption
import com.motogeek.telemetry.domain.maps.MapStyleBuilder
import com.motogeek.telemetry.domain.maps.MapVisualTheme
import com.motogeek.telemetry.domain.navigation.OffRouteAction
import com.motogeek.telemetry.domain.navigation.StopInsertStrategy
import com.motogeek.telemetry.domain.navigation.StopInsertionPlanner
import com.motogeek.telemetry.domain.offroad.ControllerAction
import com.motogeek.telemetry.domain.offroad.ControllerContext
import com.motogeek.telemetry.domain.poi.OsmCorridorPoiFinder
import com.motogeek.telemetry.domain.poi.OsmFreeSearchClient
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiAreaDownloadSummary
import com.motogeek.telemetry.domain.poi.PoiCategoryCacheStat
import com.motogeek.telemetry.domain.poi.PoiDiskCacheStats
import com.motogeek.telemetry.domain.poi.PoiLayerSource
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.domain.routing.BorderCrossingAnalysis
import com.motogeek.telemetry.domain.routing.BrouterSegmentManager
import com.motogeek.telemetry.domain.routing.ComputedRoute
import com.motogeek.telemetry.domain.routing.EnrichedRoutePoi
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.MapRoutePreviewSession
import com.motogeek.telemetry.domain.routing.MapTripPlanningBackAction
import com.motogeek.telemetry.domain.routing.MapTripPlanningBackPolicy
import com.motogeek.telemetry.domain.routing.MotorbikeType
import com.motogeek.telemetry.domain.routing.PlannedRoute
import com.motogeek.telemetry.domain.routing.PreferredRoadHelper
import com.motogeek.telemetry.domain.routing.PuzzleState
import com.motogeek.telemetry.domain.routing.RoundtripDirection
import com.motogeek.telemetry.domain.routing.RoundtripEndGoal
import com.motogeek.telemetry.domain.routing.RoundtripOption
import com.motogeek.telemetry.domain.routing.RoundtripStyle
import com.motogeek.telemetry.domain.routing.RouteEnrichmentEngine
import com.motogeek.telemetry.domain.routing.RouteLeg
import com.motogeek.telemetry.domain.routing.RoutePlannerEngine
import com.motogeek.telemetry.domain.routing.RoutePreviewStyle
import com.motogeek.telemetry.domain.routing.RoutePuzzleEngine
import com.motogeek.telemetry.domain.routing.RouteStop
import com.motogeek.telemetry.domain.routing.RouteStopCategory
import com.motogeek.telemetry.domain.routing.RouteStopTriggerType
import com.motogeek.telemetry.domain.routing.RouteTerrainType
import com.motogeek.telemetry.domain.routing.RouteWaypoint
import com.motogeek.telemetry.domain.routing.RoutingProfile
import com.motogeek.telemetry.domain.routing.SavedRouteHelper
import com.motogeek.telemetry.domain.telemetry.GpxTelemetryCodec
import com.motogeek.telemetry.service.BackgroundDownloadService
import com.motogeek.telemetry.service.DistanceUnit
import com.motogeek.telemetry.service.NetworkCheckResult
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.components.KurveMapLibreView
import com.motogeek.telemetry.ui.components.MapCameraCommand
import com.motogeek.telemetry.ui.components.MapPinCategory
import com.motogeek.telemetry.ui.components.rememberDeviceHeadingDegrees
import com.motogeek.telemetry.ui.map.MapOverlayPalette
import com.motogeek.telemetry.ui.map.MapTopOverlayActions
import com.motogeek.telemetry.ui.map.MapTopOverlaySearchState
import com.motogeek.telemetry.ui.map.MapTopOverlayUiState
import com.motogeek.telemetry.ui.map.MapTopOverlays
import com.motogeek.telemetry.ui.map.maneuverIcon
import com.motogeek.telemetry.ui.map.parseHexColorSafe
import com.motogeek.telemetry.ui.planner.PreferredRoadsSheet
import com.motogeek.telemetry.ui.planner.RouteEnrichSheetDialog
import com.motogeek.telemetry.ui.planner.SaveRouteSheetDialog
import com.motogeek.telemetry.ui.planner.UnifiedSavedRoutesSheet
import com.motogeek.telemetry.ui.theme.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

private val poiThumbnailCache = LruCache<String, Bitmap>(24)

private data class SelectedMapTarget(
    val latitude: Double,
    val longitude: Double,
    val title: String,
    val subtitle: String = "",
    val distanceLabel: String = "",
    val category: MapPinCategory = MapPinCategory.GENERIC_PIN,
    val openingHours: String? = null,
    val rating: Double? = null,
    val userRatingCount: Int? = null,
    val phone: String? = null,
    val website: String? = null,
    val cuisine: String? = null,
    val description: String? = null,
    val photoUrl: String? = null,
    val latestReviewText: String? = null,
    val savedWaypointId: String? = null,
    val wikipediaTag: String? = null,
    val sourcePoi: PoiResultItem? = null,
    val isLongPressPin: Boolean = false
)

private data class SaveRouteDraft(
    val route: ComputedRoute,
    val initialName: String,
    val initialNote: String
)

@OptIn(ExperimentalMaterial3WindowSizeClassApi::class, ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NavigationMapScreen(viewModel: MainViewModel, navController: NavController) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val appLang = LocalAppLang.current
    val motoTheme = LocalMotoTheme.current
    val configuration = LocalConfiguration.current
    val windowSizeClass = activity?.let { runCatching { calculateWindowSizeClass(it) }.getOrNull() }
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
        windowSizeClass?.widthSizeClass == WindowWidthSizeClass.Expanded

    val liveState by viewModel.liveTelemetryState.collectAsState()
    val isDemoMode by viewModel.isDemoMode.collectAsState()
    val navState by viewModel.navigationController.state.collectAsState()
    val settings by viewModel.settingsSnapshot.collectAsState()
    val activeVehicle by viewModel.activeMotorcycle.collectAsState()
    val passiveOverlays by viewModel.passiveOverlays.collectAsState()
    val bleState by viewModel.bleTelemetryManager.snapshot.collectAsState()
    val routingStatus by BrouterSegmentManager.routingStatus.collectAsState()
    val savedWaypoints by viewModel.savedWaypoints.collectAsState()
    val homeWaypoint by viewModel.homeWaypoint.collectAsState()
    val savedRoutes by viewModel.plannedRoutes.collectAsState()
    val activeRouteEnrichedPois by viewModel.activeRouteEnrichedPois.collectAsState()
    val preferredRoads = remember(settings.preferredRoadsJson) {
        TelemetryPreferences.parsePreferredRoads(settings.preferredRoadsJson)
    }

    var is3dFollow by remember { mutableStateOf(navState.isNavigating) }
    // Map must NOT always center: start in free-pan unless actively navigating; drop immediately on gesture!
    var followUser by remember { mutableStateOf(navState.isNavigating) }
    var showRoadbookPanel by remember { mutableStateOf(false) }
    var showAddStopDialog by remember { mutableStateOf(false) }
    var showPoiSheet by remember { mutableStateOf(false) }
    var showMapConfigSheet by remember { mutableStateOf(false) }
    var showToolsMenu by remember { mutableStateOf(false) }
    var showFavoritesSheet by remember { mutableStateOf(false) }
    var showSavedRoutesSheet by remember { mutableStateOf(false) }
    var showPreferredRoadsSheet by remember { mutableStateOf(false) }
    var saveRouteDraft by remember { mutableStateOf<SaveRouteDraft?>(null) }
    var isSavingPreferredRoad by remember { mutableStateOf(false) }
    val initialPreviewSession = remember { viewModel.mapRoutePreviewSession.value }
    var puzzleModeEnabled by remember { mutableStateOf(initialPreviewSession.puzzleModeEnabled) }
    var puzzleState by remember { mutableStateOf(initialPreviewSession.puzzleState) }
    var puzzleWorkJob by remember { mutableStateOf<Job?>(null) }
    var showInNavSearch by remember { mutableStateOf(false) }
    var poiInitialQuery by remember { mutableStateOf("fuel") }
    var cameraCommand by remember { mutableStateOf<MapCameraCommand?>(null) }
    var mapBearingDeg by remember { mutableDoubleStateOf(0.0) }
    var dvrThermalHot by remember { mutableStateOf(false) }

    if (BuildConfig.IS_DVR_LAUNCHER) {
        DisposableEffect(context) {
            val cr = context.contentResolver
            val readHot = {
                runCatching {
                    Settings.Global.getInt(cr, "cpu_temperature_status", 0) > 0
                }.getOrDefault(false)
            }
            dvrThermalHot = readHot()
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    dvrThermalHot = readHot()
                }
            }
            val uri = Settings.Global.getUriFor("cpu_temperature_status")
            runCatching { cr.registerContentObserver(uri, false, observer) }
            onDispose {
                runCatching { cr.unregisterContentObserver(observer) }
            }
        }
    }

    LaunchedEffect(navState.isNavigating) {
        if (navState.isNavigating) {
            followUser = true
            is3dFollow = true
            cameraCommand = MapCameraCommand(System.nanoTime(), recenter = true)
        }
    }

    // Top zero-API-key search bar & dropped pin state
    var searchQuery by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var searchResults by remember { mutableStateOf<List<PoiResultItem>>(emptyList()) }
    var selectedTarget by remember { mutableStateOf<SelectedMapTarget?>(null) }
    var pendingPreviewStop by remember { mutableStateOf<SelectedMapTarget?>(null) }
    var isRoutingToTarget by remember { mutableStateOf(false) }
    var osmMapPois by remember { mutableStateOf<List<PoiResultItem>>(emptyList()) }

    var roadbookLines by remember { mutableStateOf(listOf("0.0 km • START", "2.4 km • Gravel Fork RIGHT", "8.1 km • Ridge Crest STRAIGHT", "14.6 km • Fuel / Coffee")) }
    var roadbookBitmaps by remember { mutableStateOf<List<ImageBitmap>>(emptyList()) }
    val roadbookScrollState = rememberScrollState()

    val isCarProfile = activeVehicle?.resolvedProfileType() == VehicleProfileType.CAR
    val isOffroadProfile = activeVehicle?.resolvedProfileType() == VehicleProfileType.MOTO_OFFROAD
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

    val fallbackMapTheme = when {
        isOffroadProfile -> MapVisualTheme.OFFROAD_TOPO
        settings.themeMode.code == "DAY" -> MapVisualTheme.DAY
        else -> MapVisualTheme.NIGHT
    }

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
        fallbackMapTheme,
        colorConfig.presetCode,
        renderOptions.mapsforgeRevisionKey()
    ) {
        viewModel.offlineMapManager.resolveMapStyle(
            selectedSourceId = settings.selectedMapSourceId,
            fallbackTheme = fallbackMapTheme,
            colorConfig = colorConfig,
            options = renderOptions
        )
    }

    val isDarkColorPreset = colorConfig.preset == MapColorPreset.DARK_NIGHT ||
        colorConfig.preset == MapColorPreset.MOTO_AMBER ||
        colorConfig.preset == MapColorPreset.HIGH_CONTRAST ||
        colorConfig.safeBrightness < 0.75f
    val isDayMapSource = resolvedStyle.sourceId in setOf(
        MapStyleBuilder.SOURCE_OUTDOOR_TOURING,
        MapStyleBuilder.SOURCE_OPENFREEMAP_LIBERTY,
        MapStyleBuilder.SOURCE_OPENFREEMAP_BRIGHT,
        MapStyleBuilder.SOURCE_OPENFREEMAP_POSITRON,
        MapStyleBuilder.SOURCE_OSM_STANDARD,
        MapStyleBuilder.SOURCE_OPENTOPOMAP
    ) || (resolvedStyle.sourceId.startsWith("OFFLINE_") && fallbackMapTheme != MapVisualTheme.NIGHT)
    val isDayMap = isDayMapSource && !isDarkColorPreset
    val overlayPalette = remember(isDayMap) { MapOverlayPalette.from(isDayMap) }

    val mapsforgeCenter = remember(resolvedStyle.sourceId) {
        viewModel.offlineMapManager.resolveMapCenterForSource(resolvedStyle.sourceId)
    }

    var mapGpsLat by remember { mutableStateOf<Double?>(null) }
    var mapGpsLon by remember { mutableStateOf<Double?>(null) }
    var mapGpsAccuracy by remember { mutableStateOf<Float?>(null) }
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
                        mapGpsAccuracy = if (loc.hasAccuracy() && loc.accuracy.isFinite()) loc.accuracy else null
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
                            mapGpsAccuracy = if (loc.hasAccuracy() && loc.accuracy.isFinite()) loc.accuracy else null
                            mapGpsBearing = if (loc.hasBearing() && loc.bearing.isFinite() && (!loc.hasSpeed() || loc.speed >= 1.0f)) {
                                loc.bearing.toDouble()
                            } else {
                                null
                            }
                        }
                    }
                }
                val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
                    .setMinUpdateIntervalMillis(1000L)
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
    val liveGpsLat = if (hasValidServiceGps) liveState.latitude else if (hasValidMapGps) mapGpsLat else null
    val liveGpsLon = if (hasValidServiceGps) liveState.longitude else if (hasValidMapGps) mapGpsLon else null

    val savedGpsLat = settings.lastKnownGpsLat.takeIf {
        settings.lastKnownGpsLon.isFinite() && GpxTelemetryCodec.isValidCoordinate(it, settings.lastKnownGpsLon)
    }
    val savedGpsLon = settings.lastKnownGpsLon.takeIf { savedGpsLat != null }

    val curLat = liveGpsLat
        ?: savedGpsLat
        ?: navState.routePoints.firstOrNull()?.latitude
        ?: mapsforgeCenter?.first
        ?: 48.1486
    val curLon = liveGpsLon
        ?: savedGpsLon
        ?: navState.routePoints.firstOrNull()?.longitude
        ?: mapsforgeCenter?.second
        ?: 17.1077

    val deviceCompassDeg = rememberDeviceHeadingDegrees(curLat, curLon, liveState.altitudeMeters)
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

    var mapFocusLat by remember { mutableDoubleStateOf(curLat) }
    var mapFocusLon by remember { mutableDoubleStateOf(curLon) }
    var mapVisibleRadiusMeters by remember { mutableDoubleStateOf(8_000.0) }
    var mapZoomLevel by remember { mutableDoubleStateOf(14.0) }
    var activePoiCategory by remember { mutableStateOf<OsmPoiCategory?>(null) }
    var lastPoiSearchFocus by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var lastPoiSearchZoom by remember { mutableDoubleStateOf(Double.NaN) }
    var showPoiResultsList by remember { mutableStateOf(false) }
    var previewRoutes by remember { mutableStateOf(initialPreviewSession.previewRoutes) }
    var userHasManuallyMovedMap by remember { mutableStateOf(initialPreviewSession.hasOfferedRoutes) }
    var autoCenteredPoint by remember { mutableStateOf<Pair<Double, Double>?>(null) }

    LaunchedEffect(liveGpsLat, liveGpsLon) {
        val gpsLat = liveGpsLat ?: return@LaunchedEffect
        val gpsLon = liveGpsLon ?: return@LaunchedEffect
        if (!GpxTelemetryCodec.isValidCoordinate(gpsLat, gpsLon)) return@LaunchedEffect

        viewModel.saveLastKnownGps(gpsLat, gpsLon)
        launch(Dispatchers.IO) {
            try {
                viewModel.osmFreeSearchClient.prefetchCoreCategories(
                    centerLat = gpsLat,
                    centerLon = gpsLon,
                    radiusMeters = 20_000
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }

        if (!userHasManuallyMovedMap &&
            !navState.isNavigating &&
            selectedTarget == null &&
            previewRoutes.isEmpty()
        ) {
            val prev = autoCenteredPoint
            if (prev == null || GeoUtils.distanceMeters(prev.first, prev.second, gpsLat, gpsLon) > 100.0) {
                autoCenteredPoint = gpsLat to gpsLon
                mapFocusLat = gpsLat
                mapFocusLon = gpsLon
                cameraCommand = MapCameraCommand(
                    id = System.nanoTime(),
                    flyToLat = gpsLat,
                    flyToLon = gpsLon,
                    flyToZoom = 14.5
                )
            }
        }
    }
    var selectedPreviewRouteId by remember { mutableStateOf(initialPreviewSession.selectedPreviewRouteId) }
    var previewTargetWaypoints by remember { mutableStateOf(initialPreviewSession.previewTargetWaypoints) }
    var previewTargetName by remember { mutableStateOf(initialPreviewSession.previewTargetName) }
    var previewScenicCandidates by remember { mutableStateOf(initialPreviewSession.previewScenicCandidates) }
    var loadingExtraStyleCode by remember { mutableStateOf<String?>(null) }
    var isLoadingPreviewRoutes by remember { mutableStateOf(false) }
    var bikeTypePreviewJob by remember { mutableStateOf<Job?>(null) }
    var roundtripJob by remember { mutableStateOf<Job?>(null) }
    var lastPreviewAvoidBorders by remember { mutableStateOf(settings.avoidBorderCrossings) }

    var showNearbyTripsSheet by remember { mutableStateOf(false) }
    var nearbyTripDistanceKm by remember { mutableIntStateOf(220) }
    var nearbyTripUseDuration by remember { mutableStateOf(false) }
    var nearbyTripDurationHours by remember { mutableFloatStateOf(4.5f) }
    var nearbyTripMainDestination by remember { mutableStateOf<RouteWaypoint?>(null) }
    var nearbyTripEndGoal by remember { mutableStateOf(RoundtripEndGoal.LOOP_TO_START) }
    var nearbyTripOrigin by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var nearbyTripOriginLabel by remember { mutableStateOf<String?>(null) }
    var showRoadTripDetailsSheet by remember { mutableStateOf(false) }
    var nearbyTripStyle by remember { mutableStateOf(RoundtripStyle.CURVY) }
    var nearbyTripDirection by remember { mutableStateOf(RoundtripDirection.ANY) }
    var nearbyTripShuffleSeed by remember { mutableIntStateOf(0) }
    var isGeneratingRoundtrips by remember { mutableStateOf(false) }
    var activeRoundtripOptions by remember { mutableStateOf(initialPreviewSession.activeRoundtripOptions) }
    var roundtripScenicStopPois by remember { mutableStateOf(initialPreviewSession.roundtripScenicStopPois) }
    var loadedSavedRouteId by remember { mutableStateOf(initialPreviewSession.loadedSavedRouteId) }
    var loadedSavedRouteNote by remember { mutableStateOf(initialPreviewSession.loadedSavedRouteNote) }
    var previewEnrichedPois by remember { mutableStateOf(initialPreviewSession.enrichedRoutePois) }
    var previewEnrichCategories by remember { mutableStateOf(initialPreviewSession.enrichSelectedCategories) }
    var isEnrichingPreview by remember { mutableStateOf(false) }
    var showEnrichPreviewSheet by remember { mutableStateOf(false) }
    var enrichPreviewJob by remember { mutableStateOf<Job?>(null) }

    SideEffect {
        viewModel.saveMapRoutePreviewSession(
            MapRoutePreviewSession(
                previewRoutes = previewRoutes,
                selectedPreviewRouteId = selectedPreviewRouteId,
                previewTargetWaypoints = previewTargetWaypoints,
                previewTargetName = previewTargetName,
                previewScenicCandidates = previewScenicCandidates,
                activeRoundtripOptions = activeRoundtripOptions,
                roundtripScenicStopPois = roundtripScenicStopPois,
                puzzleModeEnabled = puzzleModeEnabled,
                puzzleState = puzzleState,
                loadedSavedRouteId = loadedSavedRouteId,
                loadedSavedRouteNote = loadedSavedRouteNote,
                enrichedRoutePois = previewEnrichedPois,
                enrichSelectedCategories = previewEnrichCategories
            )
        )
    }

    var showAutoPoiSheet by remember { mutableStateOf(false) }
    var autoShownPois by remember { mutableStateOf<List<PoiResultItem>>(emptyList()) }
    var activePoiSearchJob by remember { mutableStateOf<Job?>(null) }
    var autoPoiSearchJob by remember { mutableStateOf<Job?>(null) }
    var lastAutoPoiFocus by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var lastAutoPoiConfig by remember { mutableStateOf<Triple<List<OsmPoiCategory>, Int, Triple<Int, Double, Double>?>?>(null) }
    val enabledAutoPoiCategories = remember(settings.autoShowPoiCategoriesJson) {
        TelemetryPreferences.parseAutoShowPoiCategories(settings.autoShowPoiCategoriesJson)
            .mapNotNull { code -> OsmPoiCategory.entries.firstOrNull { it.code == code } }
    }

    val pendingBackAction = MapTripPlanningBackPolicy.resolveBackAction(
        hasSaveRouteDraft = saveRouteDraft != null,
        hasPendingPreviewStop = pendingPreviewStop != null,
        showAddStopDialog = showAddStopDialog,
        showSavedRoutesSheet = showSavedRoutesSheet,
        showPreferredRoadsSheet = showPreferredRoadsSheet,
        showPoiSheet = showPoiSheet,
        showMapConfigSheet = showMapConfigSheet,
        showAutoPoiSheet = showAutoPoiSheet,
        showRoadTripDetailsSheet = showRoadTripDetailsSheet,
        showNearbyTripsSheet = showNearbyTripsSheet,
        showFavoritesSheet = showFavoritesSheet,
        showRoadbookPanel = showRoadbookPanel,
        showPoiResultsList = showPoiResultsList,
        showInNavSearch = showInNavSearch,
        showToolsMenu = showToolsMenu,
        hasSelectedTarget = selectedTarget != null,
        hasOfferedRoutes = previewRoutes.isNotEmpty(),
        isLoadingOfferedRoutes = isLoadingPreviewRoutes || isGeneratingRoundtrips
    )

    BackHandler(enabled = pendingBackAction != MapTripPlanningBackAction.ALLOW_SYSTEM_BACK) {
        when (pendingBackAction) {
            MapTripPlanningBackAction.CLOSE_SAVE_ROUTE_DRAFT -> saveRouteDraft = null
            MapTripPlanningBackAction.CLOSE_PENDING_PREVIEW_STOP -> pendingPreviewStop = null
            MapTripPlanningBackAction.CLOSE_ADD_STOP_DIALOG -> showAddStopDialog = false
            MapTripPlanningBackAction.CLOSE_SAVED_ROUTES_SHEET -> showSavedRoutesSheet = false
            MapTripPlanningBackAction.CLOSE_PREFERRED_ROADS_SHEET -> showPreferredRoadsSheet = false
            MapTripPlanningBackAction.CLOSE_POI_SHEET -> showPoiSheet = false
            MapTripPlanningBackAction.CLOSE_MAP_CONFIG_SHEET -> showMapConfigSheet = false
            MapTripPlanningBackAction.CLOSE_AUTO_POI_SHEET -> showAutoPoiSheet = false
            MapTripPlanningBackAction.CLOSE_ROAD_TRIP_DETAILS_SHEET -> showRoadTripDetailsSheet = false
            MapTripPlanningBackAction.CLOSE_NEARBY_TRIPS_SHEET -> showNearbyTripsSheet = false
            MapTripPlanningBackAction.CLOSE_FAVORITES_SHEET -> showFavoritesSheet = false
            MapTripPlanningBackAction.CLOSE_ROADBOOK_PANEL -> showRoadbookPanel = false
            MapTripPlanningBackAction.CLOSE_POI_RESULTS_LIST -> showPoiResultsList = false
            MapTripPlanningBackAction.CLOSE_IN_NAV_SEARCH -> showInNavSearch = false
            MapTripPlanningBackAction.CLOSE_TOOLS_MENU -> showToolsMenu = false
            MapTripPlanningBackAction.CLOSE_SELECTED_TARGET -> selectedTarget = null
            MapTripPlanningBackAction.KEEP_OFFERED_ROUTES -> Unit
            MapTripPlanningBackAction.ALLOW_SYSTEM_BACK -> Unit
        }
    }

    // Inject offline Mapsforge .map + Vector Pack POI provider into OsmFreeSearchClient
    LaunchedEffect(Unit) {
        viewModel.osmFreeSearchClient.offlinePoiProvider = viewModel.offlineMapManager.offlinePoiProvider
        viewModel.offlineMapManager.refreshNativeOfflinePacks()
    }
    LaunchedEffect(settings.poiCacheMaxMb) {
        withContext(Dispatchers.IO) {
            viewModel.osmFreeSearchClient.setMaxCacheSizeMb(settings.poiCacheMaxMb)
        }
    }
    LaunchedEffect(selectedTarget?.latitude, selectedTarget?.longitude) {
        val target = selectedTarget ?: return@LaunchedEffect
        if (target.photoUrl != null && target.openingHours != null) return@LaunchedEffect
        val basePoi = target.sourcePoi ?: PoiResultItem(
            id = target.savedWaypointId?.let { "saved_$it" } ?: "pin_${target.latitude}_${target.longitude}",
            name = target.title,
            category = target.category.name,
            address = target.subtitle,
            latitude = target.latitude,
            longitude = target.longitude,
            source = PoiLayerSource.OSM_FREE_SEARCH,
            rating = target.rating,
            userRatingCount = target.userRatingCount,
            openingHours = target.openingHours,
            phone = target.phone,
            website = target.website,
            cuisine = target.cuisine,
            description = target.description,
            photoUrl = target.photoUrl,
            wikipediaTag = target.wikipediaTag
        )
        val enriched = withContext(Dispatchers.IO) {
            viewModel.osmFreeSearchClient.enrichPoiDetailsOnSelect(basePoi)
        }
        selectedTarget?.let { cur ->
            if (abs(cur.latitude - target.latitude) < 1e-6 &&
                abs(cur.longitude - target.longitude) < 1e-6
            ) {
                val enrichedReview = enriched.reviews.firstOrNull()?.text?.trim()?.takeIf { it.isNotBlank() }
                selectedTarget = cur.copy(
                    openingHours = cur.openingHours ?: enriched.openingHours?.takeIf { it.isNotBlank() },
                    rating = cur.rating ?: enriched.rating,
                    userRatingCount = cur.userRatingCount ?: enriched.userRatingCount,
                    phone = cur.phone ?: enriched.phone?.takeIf { it.isNotBlank() },
                    website = cur.website ?: enriched.website?.takeIf { it.isNotBlank() },
                    cuisine = cur.cuisine ?: enriched.cuisine?.takeIf { it.isNotBlank() },
                    description = cur.description ?: enriched.description?.takeIf { it.isNotBlank() },
                    photoUrl = cur.photoUrl ?: enriched.photoUrl?.takeIf { it.isNotBlank() },
                    latestReviewText = cur.latestReviewText ?: enrichedReview,
                    wikipediaTag = cur.wikipediaTag ?: enriched.wikipediaTag?.takeIf { it.isNotBlank() },
                    sourcePoi = enriched
                )
            }
        }
    }
    LaunchedEffect(mapFocusLat, mapFocusLon) {
        delay(900L)
        withContext(Dispatchers.IO) {
            try {
                viewModel.osmFreeSearchClient.prefetchCoreCategories(
                    centerLat = mapFocusLat,
                    centerLon = mapFocusLon,
                    radiusMeters = 20_000
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }
    val useLiveAutoPoiCenter = followUser || navState.isNavigating || liveState.isRiding
    val autoPoiQueryLat = if (useLiveAutoPoiCenter) curLat else mapFocusLat
    val autoPoiQueryLon = if (useLiveAutoPoiCenter) curLon else mapFocusLon
    val useRouteCorridorAutoPoi = navState.isNavigating && navState.routePoints.size >= 2
    val autoPoiRouteKey = if (useRouteCorridorAutoPoi) {
        val pts = navState.routePoints
        Triple(pts.size, pts.first().latitude, pts.last().longitude)
    } else {
        null
    }
    LaunchedEffect(
        enabledAutoPoiCategories,
        settings.autoShowPoiRadiusMeters,
        autoPoiQueryLat,
        autoPoiQueryLon,
        useRouteCorridorAutoPoi,
        autoPoiRouteKey
    ) {
        if (enabledAutoPoiCategories.isEmpty()) {
            autoPoiSearchJob?.cancel()
            autoShownPois = emptyList()
            lastAutoPoiFocus = null
            lastAutoPoiConfig = null
            return@LaunchedEffect
        }
        val currentConfig = Triple(
            enabledAutoPoiCategories,
            settings.autoShowPoiRadiusMeters,
            autoPoiRouteKey
        )
        val prevFocus = lastAutoPoiFocus
        if (lastAutoPoiConfig == currentConfig &&
            prevFocus != null &&
            autoShownPois.isNotEmpty() &&
            GeoUtils.distanceMeters(prevFocus.first, prevFocus.second, autoPoiQueryLat, autoPoiQueryLon) <= 600.0
        ) {
            return@LaunchedEffect
        }
        delay(if (useLiveAutoPoiCenter) 150L else 450L)
        val targetLat = autoPoiQueryLat
        val targetLon = autoPoiQueryLon
        val targetRadius = settings.autoShowPoiRadiusMeters
        val corridorMode = useRouteCorridorAutoPoi
        val routePolylineSnapshot = if (corridorMode) navState.routePoints else emptyList()
        val categoriesSnapshot = enabledAutoPoiCategories.toList()
        lastAutoPoiFocus = targetLat to targetLon
        lastAutoPoiConfig = currentConfig
        autoPoiSearchJob?.cancel()
        autoPoiSearchJob = scope.launch {
            val collectedByCategory = linkedMapOf<OsmPoiCategory, List<PoiResultItem>>()
            val mergeMutex = Mutex()
            coroutineScope {
                categoriesSnapshot.forEach { cat ->
                    launch {
                        val onPartial: suspend (List<PoiResultItem>) -> Unit = { partial ->
                            mergeMutex.withLock {
                                collectedByCategory[cat] = partial
                                val merged = collectedByCategory.values.flatten().distinctBy { it.id }
                                withContext(Dispatchers.Main.immediate) {
                                    autoShownPois = merged
                                }
                            }
                        }
                        val res = if (corridorMode && routePolylineSnapshot.size >= 2) {
                            viewModel.osmFreeSearchClient.searchAlongRouteCorridor(
                                category = cat,
                                query = null,
                                routePolyline = routePolylineSnapshot,
                                userLat = targetLat,
                                userLon = targetLon,
                                corridorMeters = targetRadius.coerceIn(1_500, 10_000),
                                maxAheadKm = 45.0,
                                limit = 40,
                                onPartialResults = onPartial
                            )
                        } else {
                            viewModel.osmFreeSearchClient.searchCategoryNoKey(
                                category = cat,
                                centerLat = targetLat,
                                centerLon = targetLon,
                                radiusMeters = targetRadius,
                                limit = 40,
                                onPartialResults = onPartial
                            )
                        }
                        res.onSuccess { finalItems ->
                            mergeMutex.withLock {
                                collectedByCategory[cat] = finalItems
                                val merged = collectedByCategory.values.flatten().distinctBy { it.id }
                                withContext(Dispatchers.Main.immediate) {
                                    autoShownPois = merged
                                }
                            }
                        }
                    }
                }
            }
            autoShownPois = collectedByCategory.values.flatten().distinctBy { it.id }
        }
    }
    LaunchedEffect(liveState.latitude, liveState.longitude) {
        if (liveState.latitude != 0.0 && liveState.longitude != 0.0) {
            BrouterSegmentManager.ensureLocalDataForPoint(context, liveState.latitude, liveState.longitude)
        }
    }

    val roadbookImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
                val pathHint = uri.lastPathSegment.orEmpty().lowercase()
                when {
                    mime.contains("pdf") || pathHint.endsWith(".pdf") -> {
                        val pages = loadPdfRoadbookPages(context, uri)
                        if (pages.isNotEmpty()) {
                            roadbookBitmaps = pages
                            roadbookLines = listOf(
                                appLang.pick(
                                    "PDF Roadbook (${pages.size} pages)",
                                    "PDF Roadbook (${pages.size} strán)",
                                    "สมุดนำทาง PDF (${pages.size} หน้า)"
                                )
                            ) + roadbookLines
                        } else {
                            snackbarHostState.showSnackbar(
                                appLang.pick(
                                    "Could not render PDF roadbook",
                                    "Nepodarilo sa načítať PDF roadbook",
                                    "ไม่สามารถแสดงผลสมุดนำทาง PDF ได้"
                                )
                            )
                        }
                    }
                    mime.startsWith("image/") || pathHint.endsWith(".png") || pathHint.endsWith(".jpg") || pathHint.endsWith(".jpeg") || pathHint.endsWith(".webp") -> {
                        val bmp = loadImageRoadbook(context, uri)
                        if (bmp != null) {
                            roadbookBitmaps = listOf(bmp)
                            roadbookLines = listOf(
                                appLang.pick(
                                    "Image Roadbook Loaded",
                                    "Obrázkový roadbook načítaný",
                                    "โหลดสมุดนำทางแบบภาพแล้ว"
                                )
                            ) + roadbookLines
                        } else {
                            snackbarHostState.showSnackbar(
                                appLang.pick(
                                    "Could not decode image roadbook",
                                    "Nepodarilo sa načítať obrázkový roadbook",
                                    "ไม่สามารถถอดรหัสสมุดนำทางแบบภาพได้"
                                )
                            )
                        }
                    }
                    else -> {
                        val res = viewModel.offlineMapManager.importDocumentUri(uri)
                        if (res.isSuccess) {
                            val entry = res.getOrThrow()
                            viewModel.reloadPassiveOverlays()
                            roadbookLines = listOf("GPX/KML: ${entry.name}") + roadbookLines
                        } else {
                            snackbarHostState.showSnackbar(
                                res.exceptionOrNull()?.message ?: appLang.pick(
                                    "Roadbook import failed",
                                    "Import roadbooku zlyhal",
                                    "นำเข้าสมุดนำทางไม่สำเร็จ"
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    // Keep screen on during navigation/ride if enabled in Settings
    DisposableEffect(settings.keepScreenOnDuringRide, navState.isNavigating, liveState.isRiding) {
        val win = activity?.window
        if (settings.keepScreenOnDuringRide && (navState.isNavigating || liveState.isRiding)) {
            win?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Handle BT/HID handlebar controller events
    LaunchedEffect(Unit) {
        viewModel.setControllerContext(ControllerContext.MAP_VIEW)
        viewModel.controllerEvents.collect { evt ->
            when (evt.action) {
                ControllerAction.ZOOM_IN -> cameraCommand = MapCameraCommand(System.nanoTime(), zoomDelta = 1.0)
                ControllerAction.ZOOM_OUT -> cameraCommand = MapCameraCommand(System.nanoTime(), zoomDelta = -1.0)
                ControllerAction.PAN_UP -> {
                    followUser = false
                    cameraCommand = MapCameraCommand(System.nanoTime(), panDy = 140f)
                }
                ControllerAction.PAN_DOWN -> {
                    followUser = false
                    cameraCommand = MapCameraCommand(System.nanoTime(), panDy = -140f)
                }
                ControllerAction.PAN_LEFT -> {
                    followUser = false
                    cameraCommand = MapCameraCommand(System.nanoTime(), panDx = 140f)
                }
                ControllerAction.PAN_RIGHT -> {
                    followUser = false
                    cameraCommand = MapCameraCommand(System.nanoTime(), panDx = -140f)
                }
                ControllerAction.RECENTER -> {
                    followUser = true
                    cameraCommand = MapCameraCommand(System.nanoTime(), recenter = true)
                }
                ControllerAction.ROADBOOK_NEXT -> scope.launch { roadbookScrollState.animateScrollTo(roadbookScrollState.value + 120) }
                ControllerAction.ROADBOOK_PREV -> scope.launch { roadbookScrollState.animateScrollTo((roadbookScrollState.value - 120).coerceAtLeast(0)) }
                else -> {}
            }
        }
    }

    LaunchedEffect(
        showRoadbookPanel,
        showAddStopDialog,
        showPoiSheet,
        showMapConfigSheet,
        showAutoPoiSheet,
        showNearbyTripsSheet,
        showRoadTripDetailsSheet
    ) {
        val ctx = when {
            showAddStopDialog || showPoiSheet || showMapConfigSheet || showAutoPoiSheet || showNearbyTripsSheet || showRoadTripDetailsSheet -> ControllerContext.MENUS_DIALOGS
            showRoadbookPanel -> ControllerContext.ROADBOOK
            else -> ControllerContext.MAP_VIEW
        }
        viewModel.setControllerContext(ctx)
    }

    fun launchProgressivePoiSearch(
        focusLat: Double,
        focusLon: Double,
        searchRadius: Int,
        useCorridor: Boolean,
        singleFlyZoom: Double,
        alwaysFlyToTopResult: Boolean = false,
        preserveExisting: Boolean = false,
        emptyErrorFallback: String,
        searchCall: suspend (onPartial: suspend (List<PoiResultItem>) -> Unit) -> Result<List<PoiResultItem>>
    ) {
        activePoiSearchJob?.cancel()
        isSearching = true
        showPoiResultsList = false
        lastPoiSearchFocus = focusLat to focusLon
        lastPoiSearchZoom = mapZoomLevel
        val keepRangeMeters = maxOf(searchRadius * 1.8, 20_000.0)
        val preservedBaseline = if (preserveExisting) {
            osmMapPois.filter { poi ->
                val d = GeoUtils.distanceMeters(focusLat, focusLon, poi.latitude, poi.longitude)
                d.isFinite() && d <= keepRangeMeters
            }
        } else {
            emptyList()
        }
        if (preserveExisting) {
            osmMapPois = preservedBaseline
            searchResults = preservedBaseline
        } else {
            osmMapPois = emptyList()
            searchResults = emptyList()
        }

        activePoiSearchJob = scope.launch {
            val revealedIds = if (preserveExisting) {
                preservedBaseline.mapTo(HashSet()) { it.id }
            } else {
                HashSet()
            }
            val revealMutex = Mutex()

            suspend fun revealOneByOne(incoming: List<PoiResultItem>) {
                revealMutex.withLock {
                    val newItems = incoming.filter { revealedIds.add(it.id) }
                    if (newItems.isEmpty()) return
                    val stepDelayMs = if (newItems.size <= 10) 30L else (300L / newItems.size).coerceAtLeast(10L)
                    for (poi in newItems) {
                        withContext(Dispatchers.Main.immediate) {
                            if (preserveExisting) {
                                val merged = OsmFreeSearchClient.mergeAndDeduplicatePois(
                                    osmMapPois + poi,
                                    sortByDetour = useCorridor
                                ).take(250)
                                osmMapPois = merged
                                searchResults = merged
                            } else {
                                osmMapPois = (osmMapPois + poi).distinctBy { it.id }
                                searchResults = (searchResults + poi).distinctBy { it.id }
                            }
                        }
                        delay(stepDelayMs)
                    }
                }
            }

            val res = searchCall { partial ->
                revealOneByOne(partial)
            }
            val items = res.getOrDefault(emptyList())
            val finalMerged = if (preserveExisting) {
                OsmFreeSearchClient.mergeAndDeduplicatePois(
                    preservedBaseline + items,
                    sortByDetour = useCorridor
                ).take(250)
            } else {
                items
            }
            if (items.isNotEmpty()) {
                revealOneByOne(items)
                withContext(Dispatchers.Main.immediate) {
                    searchResults = finalMerged
                    osmMapPois = finalMerged
                    showPoiResultsList = alwaysFlyToTopResult && finalMerged.size > 1
                }
            } else if (preserveExisting) {
                withContext(Dispatchers.Main.immediate) {
                    searchResults = preservedBaseline
                    osmMapPois = preservedBaseline
                }
            }
            isSearching = false

            if (items.isNotEmpty()) {
                if (!useCorridor && !preserveExisting) {
                    if (alwaysFlyToTopResult) {
                        val top = items.first()
                        followUser = false
                        userHasManuallyMovedMap = true
                        mapFocusLat = top.latitude
                        mapFocusLon = top.longitude
                        cameraCommand = MapCameraCommand(
                            id = System.nanoTime(),
                            flyToLat = top.latitude,
                            flyToLon = top.longitude,
                            flyToZoom = preferredFlyZoomForPlace(top)
                        )
                    } else {
                        val closestDist = items.minOf {
                            GeoUtils.distanceMeters(focusLat, focusLon, it.latitude, it.longitude)
                        }
                        if (closestDist.isFinite() && closestDist > searchRadius * 1.5) {
                            followUser = false
                            userHasManuallyMovedMap = true
                            val pts = items.take(10).map { it.latitude to it.longitude }
                            cameraCommand = if (pts.size == 1) {
                                MapCameraCommand(
                                    id = System.nanoTime(),
                                    flyToLat = pts.first().first,
                                    flyToLon = pts.first().second,
                                    flyToZoom = singleFlyZoom
                                )
                            } else {
                                MapCameraCommand(
                                    id = System.nanoTime(),
                                    fitBounds = pts,
                                    fitPaddingBottomPx = 240
                                )
                            }
                        }
                    }
                }
            } else if (!preserveExisting || preservedBaseline.isEmpty()) {
                snackbarHostState.showSnackbar(res.exceptionOrNull()?.message ?: emptyErrorFallback)
            }
        }
    }

    fun executeFreePlaceSearch(query: String, continueArea: Boolean = false) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        val focusLat = mapFocusLat
        val focusLon = mapFocusLon
        val searchRadius = mapVisibleRadiusMeters.toInt().coerceIn(2_500, 100_000)
        val useCorridor = navState.isNavigating && followUser && navState.routePoints.size >= 2
        activePoiCategory = null
        launchProgressivePoiSearch(
            focusLat = focusLat,
            focusLon = focusLon,
            searchRadius = searchRadius,
            useCorridor = useCorridor,
            singleFlyZoom = 12.5,
            alwaysFlyToTopResult = !useCorridor && !continueArea,
            preserveExisting = continueArea,
            emptyErrorFallback = appLang.pick(
                "No places found for '$trimmed'",
                "Nenašli sa výsledky pre '$trimmed'",
                "ไม่พบสถานที่สำหรับ '$trimmed'"
            )
        ) { onPartial ->
            if (useCorridor) {
                viewModel.osmFreeSearchClient.searchAlongRouteCorridor(
                    category = null,
                    query = trimmed,
                    routePolyline = navState.routePoints,
                    userLat = curLat,
                    userLon = curLon,
                    corridorMeters = 1_500,
                    maxAheadKm = 35.0,
                    limit = 60,
                    onPartialResults = onPartial
                )
            } else {
                viewModel.osmFreeSearchClient.searchPlaces(
                    query = trimmed,
                    nearLat = focusLat,
                    nearLon = focusLon,
                    limit = 60,
                    radiusMeters = searchRadius,
                    onPartialResults = onPartial
                )
            }
        }
    }

    fun executeCategorySearch(cat: OsmPoiCategory, continueArea: Boolean = false) {
        val focusLat = mapFocusLat
        val focusLon = mapFocusLon
        val searchRadius = mapVisibleRadiusMeters.toInt().coerceIn(2_500, 100_000)
        val useCorridor = navState.isNavigating && followUser && navState.routePoints.size >= 2
        activePoiCategory = cat
        launchProgressivePoiSearch(
            focusLat = focusLat,
            focusLon = focusLon,
            searchRadius = searchRadius,
            useCorridor = useCorridor,
            singleFlyZoom = 13.5,
            preserveExisting = continueArea,
            emptyErrorFallback = appLang.pick(
                "No ${cat.label(false)} found nearby",
                "V okolí sa nenašli žiadne ${cat.label(true)}",
                "ไม่พบ${cat.localizedLabel(AppLang.TH)}ในบริเวณใกล้เคียง"
            )
        ) { onPartial ->
            if (useCorridor) {
                viewModel.osmFreeSearchClient.searchAlongRouteCorridor(
                    category = cat,
                    query = null,
                    routePolyline = navState.routePoints,
                    userLat = curLat,
                    userLon = curLon,
                    corridorMeters = 1_500,
                    maxAheadKm = 35.0,
                    limit = 100,
                    onPartialResults = onPartial
                )
            } else {
                viewModel.osmFreeSearchClient.searchCategoryNoKey(
                    category = cat,
                    centerLat = focusLat,
                    centerLon = focusLon,
                    radiusMeters = searchRadius,
                    routePolyline = emptyList(),
                    limit = 100,
                    onPartialResults = onPartial
                )
            }
        }
    }

    LaunchedEffect(
        mapFocusLat,
        mapFocusLon,
        mapZoomLevel,
        activePoiCategory,
        searchQuery,
        navState.isNavigating,
        previewRoutes.isEmpty()
    ) {
        val cat = activePoiCategory
        val canContinueFreeSearch = cat == null && searchQuery.isNotBlank() && osmMapPois.isNotEmpty()
        if (cat == null && !canContinueFreeSearch) return@LaunchedEffect
        delay(600L)
        if (mapZoomLevel < 9.0 || isSearching || followUser || previewRoutes.isNotEmpty()) return@LaunchedEffect
        val prevFocus = lastPoiSearchFocus
        val movedEnough = prevFocus != null &&
            GeoUtils.distanceMeters(prevFocus.first, prevFocus.second, mapFocusLat, mapFocusLon) >
            maxOf(800.0, mapVisibleRadiusMeters * 0.30)
        val zoomedInEnough = lastPoiSearchZoom.isFinite() && mapZoomLevel >= lastPoiSearchZoom + 0.8
        if (!movedEnough && !zoomedInEnough) return@LaunchedEffect
        if (cat != null) {
            executeCategorySearch(cat, continueArea = true)
        } else if (searchQuery.isNotBlank() && osmMapPois.isNotEmpty()) {
            executeFreePlaceSearch(searchQuery, continueArea = true)
        }
    }

    fun fitPreviewRoutesCamera(options: List<ComputedRoute>, fallbackPts: List<Pair<Double, Double>>) {
        val allPts = options.flatMap { it.points.map { p -> p.latitude to p.longitude } }
        val sampledPts = if (allPts.isNotEmpty()) {
            allPts.chunked(maxOf(1, allPts.size / 120)).map { it.first() }
        } else {
            fallbackPts
        }
        if (sampledPts.isNotEmpty()) {
            cameraCommand = MapCameraCommand(
                id = System.nanoTime(),
                fitBounds = sampledPts,
                fitPaddingBottomPx = if (isLandscape) 120 else 440
            )
        }
    }

    LaunchedEffect(Unit) {
        if (initialPreviewSession.hasOfferedRoutes) {
            fitPreviewRoutesCamera(
                options = initialPreviewSession.previewRoutes,
                fallbackPts = initialPreviewSession.previewTargetWaypoints.map { it.latitude to it.longitude }
            )
        }
    }

    fun clearPuzzleSession() {
        puzzleWorkJob?.cancel()
        puzzleWorkJob = null
        puzzleModeEnabled = false
        puzzleState = null
    }

    fun recomputePreviewForBikeTypes(
        newTypes: Set<MotorbikeType>,
        avoidBordersOverride: Boolean = settings.avoidBorderCrossings
    ) {
        if (previewTargetWaypoints.size < 2) return
        lastPreviewAvoidBorders = avoidBordersOverride
        val profile = when {
            isCarProfile -> RoutingProfile.CAR_FASTEST
            newTypes.any { !it.isRoadOnly } -> RoutingProfile.OFFROAD_ENDURO
            else -> RoutingProfile.fromCode(settings.defaultRoutingProfile).let {
                if (it == RoutingProfile.OFFROAD_ENDURO) RoutingProfile.MOTO_TWISTY else it
            }
        }
        bikeTypePreviewJob?.cancel()
        bikeTypePreviewJob = scope.launch {
            loadingExtraStyleCode = "__BIKE_TYPE_REFRESH__"
            try {
                var hasEmittedPartial = false
                val res = viewModel.routePlannerEngine.planRouteOptions(
                    waypoints = previewTargetWaypoints,
                    primaryProfile = profile,
                    routeName = previewTargetName.ifBlank {
                        appLang.pick("Planned Route", "Plánovaná trasa", "เส้นทางที่วางแผน")
                    },
                    maxOptions = 5,
                    scenicCandidates = previewScenicCandidates,
                    bikeTypes = if (isCarProfile) emptySet() else newTypes,
                    isCar = isCarProfile,
                    avoidBorders = avoidBordersOverride,
                    onPartialRoutes = { partial ->
                        if (partial.isNotEmpty()) {
                            withContext(Dispatchers.Main) {
                                if (!hasEmittedPartial) {
                                    hasEmittedPartial = true
                                    clearPuzzleSession()
                                    previewRoutes = partial
                                    selectedPreviewRouteId = partial.first().routeId
                                    userHasManuallyMovedMap = true
                                    fitPreviewRoutesCamera(
                                        options = partial,
                                        fallbackPts = previewTargetWaypoints.map { it.latitude to it.longitude }
                                    )
                                } else {
                                    previewRoutes = partial
                                    val currentSel = selectedPreviewRouteId
                                    if (currentSel == null || partial.none { it.routeId == currentSel }) {
                                        selectedPreviewRouteId = partial.first().routeId
                                    }
                                }
                            }
                        }
                    }
                )
                if (res.isSuccess) {
                    val options = res.getOrThrow()
                    if (options.isNotEmpty()) {
                        if (!hasEmittedPartial) {
                            clearPuzzleSession()
                            previewRoutes = options
                            selectedPreviewRouteId = options.first().routeId
                            userHasManuallyMovedMap = true
                            fitPreviewRoutesCamera(
                                options = options,
                                fallbackPts = previewTargetWaypoints.map { it.latitude to it.longitude }
                            )
                        } else {
                            previewRoutes = options
                            val currentSel = selectedPreviewRouteId
                            if (currentSel == null || options.none { it.routeId == currentSel }) {
                                selectedPreviewRouteId = options.first().routeId
                            }
                        }
                    }
                } else {
                    snackbarHostState.showSnackbar(
                        res.exceptionOrNull()?.message ?: appLang.pick(
                            "Route calculation failed",
                            "Výpočet trasy zlyhal",
                            "คำนวณเส้นทางไม่สำเร็จ"
                        )
                    )
                }
            } finally {
                if (loadingExtraStyleCode == "__BIKE_TYPE_REFRESH__") {
                    loadingExtraStyleCode = null
                }
            }
        }
    }

    fun selectPreviewRouteOption(routeId: String) {
        selectedPreviewRouteId = routeId
        val matchingRoundtrip = activeRoundtripOptions.firstOrNull { it.route.routeId == routeId }
        if (matchingRoundtrip != null) {
            previewTargetWaypoints = matchingRoundtrip.waypoints
            previewTargetName = matchingRoundtrip.route.name
            roundtripScenicStopPois = buildRoundtripStopPois(matchingRoundtrip, appLang)
        }
    }

    fun launchNearbyRoundtrips(
        distanceKm: Int,
        style: RoundtripStyle,
        direction: RoundtripDirection,
        avoidBorders: Boolean,
        shuffleSeed: Int,
        useDuration: Boolean = nearbyTripUseDuration,
        durationHours: Float = nearbyTripDurationHours,
        mainDestination: RouteWaypoint? = nearbyTripMainDestination,
        endGoal: RoundtripEndGoal = nearbyTripEndGoal,
        originOverride: Pair<Double, Double>? = nearbyTripOrigin
    ) {
        roundtripJob?.cancel()
        bikeTypePreviewJob?.cancel()
        enrichPreviewJob?.cancel()
        isEnrichingPreview = false
        showEnrichPreviewSheet = false
        previewEnrichedPois = emptyList()
        val clampedDistanceKm = distanceKm.coerceIn(20, 600)
        val clampedDurationHours = durationHours.coerceIn(1f, 10f)
        nearbyTripDistanceKm = clampedDistanceKm
        nearbyTripUseDuration = useDuration
        nearbyTripDurationHours = clampedDurationHours
        nearbyTripMainDestination = mainDestination
        nearbyTripEndGoal = endGoal
        nearbyTripOrigin = originOverride
        nearbyTripStyle = style
        nearbyTripDirection = direction
        nearbyTripShuffleSeed = shuffleSeed
        lastPreviewAvoidBorders = avoidBorders
        isGeneratingRoundtrips = true
        isLoadingPreviewRoutes = true
        selectedTarget = null
        showNearbyTripsSheet = false
        showRoadTripDetailsSheet = false
        showPoiResultsList = false
        showToolsMenu = false

        lateinit var launchedJob: Job
        launchedJob = scope.launch {
            var hasEmittedPartial = false
            val seenEmittedRouteIds = mutableSetOf<String>()
            try {
                val res = viewModel.roundtripPlannerEngine.generateRoundtrips(
                    startLat = originOverride?.first ?: curLat,
                    startLon = originOverride?.second ?: curLon,
                    targetDistanceKm = if (useDuration) 0 else clampedDistanceKm,
                    style = style,
                    direction = direction,
                    avoidBorders = avoidBorders,
                    shuffleSeed = shuffleSeed,
                    maxOptions = 3,
                    mainDestination = mainDestination,
                    targetDurationHours = if (useDuration) clampedDurationHours.toDouble() else null,
                    endGoal = endGoal,
                    onPartialOptions = onPartialOptions@{ partial ->
                        if (roundtripJob !== launchedJob) return@onPartialOptions
                        if (partial.isEmpty()) return@onPartialOptions
                        withContext(Dispatchers.Main) {
                            if (roundtripJob !== launchedJob) return@withContext
                            if (!hasEmittedPartial) {
                                hasEmittedPartial = true
                                isLoadingPreviewRoutes = false
                                loadingExtraStyleCode = "__LOADING_MORE__"
                                clearPuzzleSession()
                                loadedSavedRouteId = null
                                loadedSavedRouteNote = ""
                                val firstOpt = partial.first()
                                seenEmittedRouteIds.addAll(partial.map { it.route.routeId })
                                activeRoundtripOptions = partial
                                previewRoutes = partial.map { it.route }
                                selectedPreviewRouteId = firstOpt.route.routeId
                                previewTargetWaypoints = firstOpt.waypoints
                                previewTargetName = firstOpt.route.name
                                roundtripScenicStopPois = emptyList()
                                previewScenicCandidates = emptyList()
                                searchResults = emptyList()
                                followUser = false
                                userHasManuallyMovedMap = true
                                fitPreviewRoutesCamera(
                                    options = partial.map { it.route },
                                    fallbackPts = firstOpt.waypoints.map { it.latitude to it.longitude }
                                )
                            } else {
                                val newOpts = partial.filter { seenEmittedRouteIds.add(it.route.routeId) }
                                if (newOpts.isNotEmpty()) {
                                    activeRoundtripOptions = activeRoundtripOptions + newOpts
                                    previewRoutes = previewRoutes + newOpts.map { it.route }
                                }
                                if (selectedPreviewRouteId == null && activeRoundtripOptions.isNotEmpty()) {
                                    selectedPreviewRouteId = activeRoundtripOptions.first().route.routeId
                                }
                            }
                        }
                    }
                )
                if (roundtripJob !== launchedJob) return@launch
                if (res.isSuccess) {
                    val options = res.getOrThrow()
                    if (options.isNotEmpty()) {
                        if (!hasEmittedPartial) {
                            clearPuzzleSession()
                            loadedSavedRouteId = null
                            loadedSavedRouteNote = ""
                            val firstOpt = options.first()
                            seenEmittedRouteIds.addAll(options.map { it.route.routeId })
                            activeRoundtripOptions = options
                            previewRoutes = options.map { it.route }
                            selectedPreviewRouteId = firstOpt.route.routeId
                            previewTargetWaypoints = firstOpt.waypoints
                            previewTargetName = firstOpt.route.name
                            roundtripScenicStopPois = buildRoundtripStopPois(firstOpt, appLang)
                            previewScenicCandidates = firstOpt.scenicStops
                            searchResults = emptyList()
                            followUser = false
                            userHasManuallyMovedMap = true
                            fitPreviewRoutesCamera(
                                options = options.map { it.route },
                                fallbackPts = firstOpt.waypoints.map { it.latitude to it.longitude }
                            )
                        } else {
                            val newOpts = options.filter { seenEmittedRouteIds.add(it.route.routeId) }
                            if (newOpts.isNotEmpty()) {
                                activeRoundtripOptions = activeRoundtripOptions + newOpts
                                previewRoutes = previewRoutes + newOpts.map { it.route }
                            }
                        }
                    } else if (!hasEmittedPartial) {
                        snackbarHostState.showSnackbar(
                            appLang.pick(
                                "No roundtrips found for this distance and direction",
                                "Pre túto vzdialenosť a smer sa nenašli žiadne okruhy",
                                "ไม่พบทริปวนรอบสำหรับระยะทางและทิศทางนี้"
                            )
                        )
                    }
                } else if (!hasEmittedPartial) {
                    snackbarHostState.showSnackbar(
                        res.exceptionOrNull()?.message ?: appLang.pick(
                            "Could not generate roundtrips right now",
                            "Okružné výlety sa teraz nepodarilo vytvoriť",
                            "ไม่สามารถสร้างทริปวนรอบได้ในขณะนี้"
                        )
                    )
                }
            } finally {
                if (roundtripJob === launchedJob) {
                    isGeneratingRoundtrips = false
                    isLoadingPreviewRoutes = false
                    loadingExtraStyleCode = null
                }
            }
        }
        roundtripJob = launchedJob
    }

    LaunchedEffect(settings.avoidBorderCrossings) {
        if (previewRoutes.isNotEmpty() &&
            settings.avoidBorderCrossings != lastPreviewAvoidBorders
        ) {
            if (activeRoundtripOptions.isNotEmpty()) {
                launchNearbyRoundtrips(
                    distanceKm = nearbyTripDistanceKm,
                    style = nearbyTripStyle,
                    direction = nearbyTripDirection,
                    avoidBorders = settings.avoidBorderCrossings,
                    shuffleSeed = nearbyTripShuffleSeed,
                    useDuration = nearbyTripUseDuration,
                    durationHours = nearbyTripDurationHours,
                    mainDestination = nearbyTripMainDestination,
                    endGoal = nearbyTripEndGoal,
                    originOverride = nearbyTripOrigin
                )
            } else if (previewTargetWaypoints.size >= 2) {
                recomputePreviewForBikeTypes(
                    newTypes = activeBikeTypes,
                    avoidBordersOverride = settings.avoidBorderCrossings
                )
            }
        }
    }

    fun previewRoutesToTarget(
        target: SelectedMapTarget,
        avoidBordersOverride: Boolean = settings.avoidBorderCrossings
    ) {
        if (isRoutingToTarget) return
        roundtripJob?.cancel()
        bikeTypePreviewJob?.cancel()
        enrichPreviewJob?.cancel()
        isEnrichingPreview = false
        showEnrichPreviewSheet = false
        previewEnrichedPois = emptyList()
        activeRoundtripOptions = emptyList()
        roundtripScenicStopPois = emptyList()
        showRoadTripDetailsSheet = false
        isGeneratingRoundtrips = false
        isLoadingPreviewRoutes = false
        isRoutingToTarget = true
        lastPreviewAvoidBorders = avoidBordersOverride
        val profile = when {
            isCarProfile -> RoutingProfile.CAR_FASTEST
            isOffroadProfile -> RoutingProfile.OFFROAD_ENDURO
            else -> RoutingProfile.fromCode(settings.defaultRoutingProfile)
        }
        scope.launch {
            val wps = listOf(
                RouteWaypoint(
                    id = UUID.randomUUID().toString(),
                    latitude = curLat,
                    longitude = curLon,
                    name = appLang.pick("My Location", "Moja poloha", "ตำแหน่งของฉัน"),
                    legProfileCode = profile.code,
                    iconCategory = MapPinCategory.START.name
                ),
                RouteWaypoint(
                    id = UUID.randomUUID().toString(),
                    latitude = target.latitude,
                    longitude = target.longitude,
                    name = target.title,
                    legProfileCode = profile.code,
                    iconCategory = target.category.name
                )
            )
            if (!navState.isNavigating) {
                loadedSavedRouteId = null
                loadedSavedRouteNote = ""
                previewTargetWaypoints = wps
                previewTargetName = target.title
                loadingExtraStyleCode = null

                val airDist = GeoUtils.distanceMeters(curLat, curLon, target.latitude, target.longitude)
                val midLat = (curLat + target.latitude) / 2.0
                val midLon = (curLon + target.longitude) / 2.0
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
                previewScenicCandidates = scenicCandidates

                val bikeTypes = if (isCarProfile) emptySet() else activeBikeTypes
                var hasEmittedPartial = false
                try {
                    val res = viewModel.routePlannerEngine.planRouteOptions(
                        waypoints = wps,
                        primaryProfile = profile,
                        routeName = target.title,
                        maxOptions = 5,
                        scenicCandidates = scenicCandidates,
                        bikeTypes = bikeTypes,
                        isCar = isCarProfile,
                        avoidBorders = avoidBordersOverride,
                        onPartialRoutes = { partial ->
                            if (partial.isNotEmpty()) {
                                withContext(Dispatchers.Main) {
                                    if (!hasEmittedPartial) {
                                        hasEmittedPartial = true
                                        clearPuzzleSession()
                                        previewRoutes = partial
                                        selectedPreviewRouteId = partial.first().routeId
                                        isRoutingToTarget = false
                                        loadingExtraStyleCode = "__LOADING_MORE__"
                                        selectedTarget = null
                                        searchResults = emptyList()
                                        showPoiResultsList = false
                                        followUser = false
                                        userHasManuallyMovedMap = true
                                        fitPreviewRoutesCamera(
                                            options = partial,
                                            fallbackPts = listOf(curLat to curLon, target.latitude to target.longitude)
                                        )
                                    } else {
                                        previewRoutes = partial
                                        val currentSel = selectedPreviewRouteId
                                        if (currentSel == null || partial.none { it.routeId == currentSel }) {
                                            selectedPreviewRouteId = partial.first().routeId
                                        }
                                    }
                                }
                            }
                        }
                    )
                    isRoutingToTarget = false
                    if (res.isSuccess) {
                        val options = res.getOrThrow()
                        if (options.isNotEmpty()) {
                            if (!hasEmittedPartial) {
                                clearPuzzleSession()
                                previewRoutes = options
                                selectedPreviewRouteId = options.first().routeId
                                selectedTarget = null
                                searchResults = emptyList()
                                showPoiResultsList = false
                                followUser = false
                                userHasManuallyMovedMap = true
                                fitPreviewRoutesCamera(
                                    options = options,
                                    fallbackPts = listOf(curLat to curLon, target.latitude to target.longitude)
                                )
                            } else {
                                previewRoutes = options
                                val currentSel = selectedPreviewRouteId
                                if (currentSel == null || options.none { it.routeId == currentSel }) {
                                    selectedPreviewRouteId = options.first().routeId
                                }
                            }
                        } else {
                            snackbarHostState.showSnackbar(
                                appLang.pick("Route calculation failed", "Výpočet trasy zlyhal", "คำนวณเส้นทางไม่สำเร็จ")
                            )
                        }
                    } else {
                        snackbarHostState.showSnackbar(
                            res.exceptionOrNull()?.message ?: appLang.pick(
                                "Route calculation failed",
                                "Výpočet trasy zlyhal",
                                "คำนวณเส้นทางไม่สำเร็จ"
                            )
                        )
                    }
                } finally {
                    isRoutingToTarget = false
                    if (loadingExtraStyleCode == "__LOADING_MORE__") {
                        loadingExtraStyleCode = null
                    }
                }
            } else {
                val res = viewModel.routePlannerEngine.planMixedRoute(
                    waypoints = wps,
                    defaultProfile = profile,
                    routeName = target.title,
                    avoidBorders = avoidBordersOverride
                )
                isRoutingToTarget = false
                if (res.isSuccess) {
                    val route = res.getOrThrow()
                    viewModel.startNavigation(route)
                    selectedTarget = null
                    searchResults = emptyList()
                    showPoiResultsList = false
                    followUser = true
                    is3dFollow = true
                    cameraCommand = MapCameraCommand(System.nanoTime(), recenter = true)
                } else {
                    snackbarHostState.showSnackbar(
                        res.exceptionOrNull()?.message ?: appLang.pick(
                            "Route calculation failed",
                            "Výpočet trasy zlyhal",
                            "คำนวณเส้นทางไม่สำเร็จ"
                        )
                    )
                }
            }
        }
    }

    fun insertPreviewViaStop(stop: SelectedMapTarget, strategy: StopInsertStrategy) {
        if (previewTargetWaypoints.isEmpty()) return
        val profile = when {
            isCarProfile -> RoutingProfile.CAR_FASTEST
            activeBikeTypes.any { !it.isRoadOnly } -> RoutingProfile.OFFROAD_ENDURO
            else -> RoutingProfile.fromCode(settings.defaultRoutingProfile).let {
                if (it == RoutingProfile.OFFROAD_ENDURO) RoutingProfile.MOTO_TWISTY else it
            }
        }
        val navWps = previewTargetWaypoints.mapIndexed { idx, wp ->
            NavWaypointState(
                id = wp.id,
                latitude = wp.latitude,
                longitude = wp.longitude,
                name = wp.name,
                isShapingPoint = wp.isShapingPoint,
                isReached = idx == 0,
                legProfile = wp.legProfileCode
            )
        }
        val newStopId = UUID.randomUUID().toString()
        val updatedNavWps = StopInsertionPlanner.insertStop(
            waypoints = navWps,
            currentIndex = 1,
            newStop = NavWaypointState(newStopId, stop.latitude, stop.longitude, stop.title),
            strategy = strategy,
            currentLat = previewTargetWaypoints.first().latitude,
            currentLon = previewTargetWaypoints.first().longitude
        )
        val insertIndex = updatedNavWps.indexOfFirst { it.id == newStopId }
            .takeIf { it >= 0 }
            ?.coerceIn(1, previewTargetWaypoints.size)
            ?: 1
        val newRouteWp = RouteWaypoint(
            id = newStopId,
            latitude = stop.latitude,
            longitude = stop.longitude,
            name = stop.title,
            isShapingPoint = false,
            legProfileCode = profile.code,
            iconCategory = stop.category.name
        )
        previewTargetWaypoints = previewTargetWaypoints.toMutableList().apply {
            add(insertIndex, newRouteWp)
        }
        pendingPreviewStop = null
        recomputePreviewForBikeTypes(activeBikeTypes)
    }

    fun onMapTapPin(lat: Double, lon: Double, isLongPress: Boolean = false) {
        showPoiResultsList = false
        pendingPreviewStop = null
        showRoadTripDetailsSheet = false
        val coordsLabel = String.format(Locale.US, "%.5f, %.5f", lat, lon)
        val distM = GeoUtils.distanceMeters(curLat, curLon, lat, lon)
        val distLabel = if (distM.isFinite() && distM >= 5.0) {
            PoiResultItem.formatMetersCompact(distM, settings.distanceUnit)
        } else ""
        selectedTarget = SelectedMapTarget(
            latitude = lat,
            longitude = lon,
            title = appLang.pick("Dropped Pin", "Vybraný bod", "จุดที่ปักหมุด"),
            subtitle = coordsLabel,
            distanceLabel = distLabel,
            category = MapPinCategory.GENERIC_PIN,
            isLongPressPin = isLongPress
        )
        scope.launch {
            val resolvedName = viewModel.osmFreeSearchClient.reverseGeocode(lat, lon)
            if (!resolvedName.isNullOrBlank()) {
                selectedTarget?.let { cur ->
                    if (abs(cur.latitude - lat) < 1e-5 && abs(cur.longitude - lon) < 1e-5) {
                        selectedTarget = cur.copy(
                            title = resolvedName,
                            category = MapPinCategory.resolve(category = null, name = resolvedName, fallback = cur.category)
                        )
                    }
                }
            }
        }
    }

    fun recomputePreferredPreviewIfNeeded() {
        if (previewRoutes.isNotEmpty() && activeRoundtripOptions.isEmpty() && previewTargetWaypoints.size >= 2) {
            recomputePreviewForBikeTypes(activeBikeTypes)
        }
    }

    fun savePreferredRoadAt(lat: Double, lon: Double, fallbackTitle: String) {
        if (isSavingPreferredRoad) return
        isSavingPreferredRoad = true
        scope.launch {
            val savedRoad = try {
                val fetched = runCatching {
                    viewModel.osmFreeSearchClient.fetchRoadSegmentBetweenCrossings(lat, lon)
                }.getOrNull()
                fetched ?: run {
                    val previewPiece = if (previewRoutes.isNotEmpty()) {
                        val clickedRoute = RoutePuzzleEngine.findNearestRouteAtTap(
                            routes = previewRoutes,
                            preferredExcludeRouteId = null,
                            tapLat = lat,
                            tapLon = lon,
                            maxDistanceMeters = 250.0
                        )
                        val piece = clickedRoute?.let {
                            RoutePuzzleEngine.extractPieceAtTap(
                                clickedRoute = it,
                                referenceRoutes = previewRoutes,
                                tapLat = lat,
                                tapLon = lon
                            )
                        }
                        piece?.let {
                            PreferredRoadHelper.buildFromPreviewSegment(
                                name = fallbackTitle.ifBlank { it.sourceLabel },
                                points = it.points
                            )
                        }
                    } else {
                        null
                    }
                    previewPiece ?: PreferredRoadHelper.buildOfflineAnchor(
                        lat = lat,
                        lon = lon,
                        name = fallbackTitle.ifBlank {
                            appLang.pick("Preferred Road", "Obľúbená cesta", "ถนนโปรด")
                        }
                    )
                }
            } finally {
                isSavingPreferredRoad = false
            }

            viewModel.addPreferredRoad(savedRoad)
            pendingPreviewStop = null
            selectedTarget = null
            recomputePreferredPreviewIfNeeded()

            val result = snackbarHostState.showSnackbar(
                message = appLang.pick(
                    "Always use: ${savedRoad.name}",
                    "Vždy použiť: ${savedRoad.name}",
                    "ใช้เสมอ: ${savedRoad.name}"
                ),
                actionLabel = appLang.pick("Undo", "Späť", "เลิกทำ"),
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.removePreferredRoad(savedRoad.id)
                recomputePreferredPreviewIfNeeded()
            }
        }
    }

    fun openSaveRouteDraft(route: ComputedRoute, roundtripPlanned: PlannedRoute? = null) {
        val matchingRoundtrip = roundtripPlanned
            ?: activeRoundtripOptions.firstOrNull { it.route.routeId == route.routeId }?.plannedRoute
        val loadedEntity = loadedSavedRouteId?.let { id ->
            savedRoutes.firstOrNull { !it.isDeleted && it.routeId == id }
        }
        val effectiveRoute = when {
            loadedEntity != null && previewTargetWaypoints.size >= 2 -> route.copy(
                name = loadedEntity.name.ifBlank { previewTargetName.ifBlank { route.name } },
                waypoints = previewTargetWaypoints
            )
            previewTargetWaypoints.size >= 2 && route.waypoints.size != previewTargetWaypoints.size -> route.copy(
                waypoints = previewTargetWaypoints
            )
            else -> route
        }
        val suggestedName = loadedEntity?.name?.takeIf { it.isNotBlank() }
            ?: SavedRouteHelper.suggestDefaultRouteName(
                route = effectiveRoute,
                roundtripTitle = matchingRoundtrip?.title
            )
        val suggestedNote = loadedSavedRouteNote.ifBlank {
            loadedEntity?.note?.takeIf { it.isNotBlank() }
                ?: SavedRouteHelper.suggestRoundtripNote(matchingRoundtrip)
        }
        saveRouteDraft = SaveRouteDraft(
            route = effectiveRoute,
            initialName = suggestedName,
            initialNote = suggestedNote
        )
    }

    val routeWaypoints = remember(navState.waypoints) {
        navState.waypoints.map {
            RouteWaypoint(it.id, it.latitude, it.longitude, it.name, it.isShapingPoint, it.isReached, it.legProfile)
        }
    }
    val selectedPreviewRoute = remember(previewRoutes, selectedPreviewRouteId) {
        previewRoutes.firstOrNull { it.routeId == selectedPreviewRouteId } ?: previewRoutes.firstOrNull()
    }
    val selectedRoundtripOption = remember(activeRoundtripOptions, selectedPreviewRoute) {
        val routeId = selectedPreviewRoute?.routeId ?: return@remember null
        activeRoundtripOptions.firstOrNull { it.route.routeId == routeId }
    }
    val activeProfile = when {
        isCarProfile -> RoutingProfile.CAR_FASTEST
        activeBikeTypes.any { !it.isRoadOnly } -> RoutingProfile.OFFROAD_ENDURO
        else -> RoutingProfile.fromCode(settings.defaultRoutingProfile).let {
            if (it == RoutingProfile.OFFROAD_ENDURO) RoutingProfile.MOTO_TWISTY else it
        }
    }

    fun runPreviewRouteEnrichment(
        route: ComputedRoute,
        categories: Set<OsmPoiCategory> = previewEnrichCategories
    ) {
        if (route.points.size < 2) return
        enrichPreviewJob?.cancel()
        previewEnrichedPois = previewEnrichedPois.filter { it.osmCategory in categories }
        isEnrichingPreview = true
        showEnrichPreviewSheet = true
        enrichPreviewJob = scope.launch {
            val myJob = coroutineContext[Job]
            try {
                val res = RouteEnrichmentEngine.enrichRoute(
                    route = route,
                    osmFreeSearchClient = viewModel.osmFreeSearchClient,
                    maxDetourMinutes = RouteEnrichmentEngine.DEFAULT_MAX_DETOUR_MINUTES,
                    categories = categories,
                    onPartialResults = { partial ->
                        withContext(Dispatchers.Main) {
                            previewEnrichedPois = partial
                        }
                        viewModel.cacheEnrichedRoutePois(
                            route.routeId,
                            partial.map { it.toMapPoiResultItem() }
                        )
                    }
                )
                res.getOrNull()?.let { finalList ->
                    previewEnrichedPois = finalList
                    viewModel.cacheEnrichedRoutePois(
                        route.routeId,
                        finalList.map { it.toMapPoiResultItem() }
                    )
                }
            } finally {
                if (enrichPreviewJob === myJob) {
                    isEnrichingPreview = false
                }
            }
        }
    }

    fun togglePreviewEnrichedPoi(item: EnrichedRoutePoi) {
        if (activeRoundtripOptions.isNotEmpty()) {
            val opt = activeRoundtripOptions.firstOrNull { it.route.routeId == selectedPreviewRouteId }
                ?: activeRoundtripOptions.firstOrNull()
                ?: return
            if (opt.waypoints.size < 2) return
            val alreadyAdded = RouteEnrichmentEngine.isPoiInWaypoints(opt.waypoints, item.poi)
            val (updatedWps, changed) = if (alreadyAdded) {
                RouteEnrichmentEngine.removePoiFromWaypoints(opt.waypoints, item.poi)
            } else {
                RouteEnrichmentEngine.insertPoiOptimally(
                    waypoints = opt.waypoints,
                    routePoints = opt.route.points,
                    poi = item.poi,
                    defaultProfileCode = activeProfile.code
                )
            }
            if (!changed) return
            val targetRouteId = opt.route.routeId
            val style = RoutePreviewStyle.fromCode(opt.route.styleCode)
                ?: RoutePreviewStyle.entries.firstOrNull { it.profile == activeProfile }
                ?: nearbyTripStyle.routeStyle
            bikeTypePreviewJob?.cancel()
            lateinit var recalcJob: Job
            recalcJob = scope.launch {
                if (loadingExtraStyleCode == null) {
                    loadingExtraStyleCode = "__BIKE_TYPE_REFRESH__"
                }
                try {
                    val res = viewModel.routePlannerEngine.planRouteForStyle(
                        waypoints = updatedWps,
                        style = style,
                        routeName = opt.route.name,
                        avoidBorders = settings.avoidBorderCrossings
                    )
                    if (bikeTypePreviewJob !== recalcJob) return@launch
                    if (res.isSuccess) {
                        val recalculated = res.getOrThrow().copy(routeId = targetRouteId)
                        val updatedOpt = opt.copy(
                            route = recalculated,
                            waypoints = updatedWps
                        )
                        if (activeRoundtripOptions.any { it.route.routeId == targetRouteId }) {
                            activeRoundtripOptions = activeRoundtripOptions.map { existing ->
                                if (existing.route.routeId == targetRouteId) updatedOpt else existing
                            }
                            previewRoutes = previewRoutes.map { existing ->
                                if (existing.routeId == targetRouteId) recalculated else existing
                            }
                            if (selectedPreviewRouteId == null || selectedPreviewRouteId == targetRouteId) {
                                selectedPreviewRouteId = targetRouteId
                                previewTargetWaypoints = updatedWps
                            }
                        }
                    } else {
                        snackbarHostState.showSnackbar(
                            res.exceptionOrNull()?.message ?: appLang.pick(
                                "Route calculation failed",
                                "Výpočet trasy zlyhal",
                                "คำนวณเส้นทางไม่สำเร็จ"
                            )
                        )
                    }
                } finally {
                    if (bikeTypePreviewJob === recalcJob && loadingExtraStyleCode == "__BIKE_TYPE_REFRESH__") {
                        loadingExtraStyleCode = if (roundtripJob?.isActive == true) "__LOADING_MORE__" else null
                    }
                }
            }
            bikeTypePreviewJob = recalcJob
            return
        }
        val route = (if (puzzleModeEnabled) puzzleState?.composedRoute else null)
            ?: selectedPreviewRoute
            ?: previewRoutes.firstOrNull()
            ?: return
        val currentWaypoints = if (previewTargetWaypoints.size >= 2) {
            previewTargetWaypoints
        } else {
            route.waypoints
        }
        if (currentWaypoints.size < 2) return
        val alreadyAdded = RouteEnrichmentEngine.isPoiInWaypoints(currentWaypoints, item.poi)
        val (updatedWaypoints, changed) = if (alreadyAdded) {
            RouteEnrichmentEngine.removePoiFromWaypoints(currentWaypoints, item.poi)
        } else {
            RouteEnrichmentEngine.insertPoiOptimally(
                waypoints = currentWaypoints,
                routePoints = route.points,
                poi = item.poi,
                defaultProfileCode = activeProfile.code
            )
        }
        if (!changed) return
        previewTargetWaypoints = updatedWaypoints
        recomputePreviewForBikeTypes(activeBikeTypes)
    }

    fun startPreviewRouteNavigation(selectedOption: ComputedRoute) {
        val isRoundtripSelection = activeRoundtripOptions.any { it.route.routeId == selectedOption.routeId }
        val enrichedForNav = previewEnrichedPois.map { it.toMapPoiResultItem() }
        roundtripJob?.cancel()
        bikeTypePreviewJob?.cancel()
        enrichPreviewJob?.cancel()
        isEnrichingPreview = false
        showEnrichPreviewSheet = false
        pendingPreviewStop = null
        showRoadTripDetailsSheet = false
        clearPuzzleSession()
        viewModel.startNavigation(selectedOption, enrichedForNav)
        loadedSavedRouteId = null
        loadedSavedRouteNote = ""
        previewRoutes = emptyList()
        selectedPreviewRouteId = null
        previewTargetWaypoints = emptyList()
        previewTargetName = ""
        previewScenicCandidates = emptyList()
        previewEnrichedPois = emptyList()
        activeRoundtripOptions = emptyList()
        if (!isRoundtripSelection) {
            roundtripScenicStopPois = emptyList()
        }
        viewModel.clearMapRoutePreviewSession()
        loadingExtraStyleCode = null
        isGeneratingRoundtrips = false
        isLoadingPreviewRoutes = false
        selectedTarget = null
        searchResults = emptyList()
        showPoiResultsList = false
        followUser = true
        is3dFollow = true
        cameraCommand = MapCameraCommand(System.nanoTime(), recenter = true)
    }
    val canSearchThisArea = remember(lastPoiSearchFocus, mapFocusLat, mapFocusLon, activePoiCategory, searchQuery) {
        val prev = lastPoiSearchFocus
        prev != null &&
            (activePoiCategory != null || searchQuery.isNotBlank()) &&
            GeoUtils.distanceMeters(prev.first, prev.second, mapFocusLat, mapFocusLon) > 600.0
    }

    val savedMapPois = remember(savedWaypoints) {
        savedWaypoints.map { wp ->
            val resolvedCat = MapPinCategory.resolve(wp.category, wp.name, MapPinCategory.FAVORITE)
            PoiResultItem(
                id = "saved_${wp.waypointId}",
                name = wp.name,
                category = wp.category.ifBlank { resolvedCat.name },
                address = wp.note,
                latitude = wp.latitude,
                longitude = wp.longitude,
                source = PoiLayerSource.OSM_CORRIDOR,
                description = wp.note.takeIf { it.isNotBlank() }
            )
        }
    }

    val isSearchPoiActive = activePoiCategory != null || searchResults.isNotEmpty() || osmMapPois.isNotEmpty() || isSearching
    val isPoiFilterActive = isSearchPoiActive ||
        activeRoundtripOptions.isNotEmpty() ||
        previewEnrichedPois.isNotEmpty() ||
        (navState.isNavigating && (activeRouteEnrichedPois.isNotEmpty() || autoShownPois.isNotEmpty())) ||
        (liveState.isRiding && autoShownPois.isNotEmpty())
    val previewEnrichedMapPois = remember(previewEnrichedPois) {
        previewEnrichedPois.map { it.toMapPoiResultItem() }
    }

    val combinedMapPois = remember(
        isSearchPoiActive,
        previewRoutes,
        activeRoundtripOptions,
        navState.isNavigating,
        liveState.isRiding,
        savedMapPois,
        osmMapPois,
        autoShownPois,
        roundtripScenicStopPois,
        previewEnrichedMapPois,
        activeRouteEnrichedPois
    ) {
        val baseList = when {
            isSearchPoiActive -> osmMapPois
            activeRoundtripOptions.isNotEmpty() -> roundtripScenicStopPois
            else -> savedMapPois + autoShownPois + roundtripScenicStopPois
        }
        val activeList = buildList {
            if (previewRoutes.isNotEmpty()) {
                addAll(previewEnrichedMapPois)
            }
            if (navState.isNavigating) {
                addAll(activeRouteEnrichedPois)
                addAll(autoShownPois)
                addAll(savedMapPois)
            } else if (liveState.isRiding) {
                addAll(autoShownPois)
                addAll(savedMapPois)
            }
            addAll(baseList)
        }
        activeList
            .filter { it.canPlotOnOsmMap }
            .distinctBy { it.id }
    }

    fun buildTargetFromPoi(poi: PoiResultItem): SelectedMapTarget {
        val distLabel = poi.formattedDistance(settings.distanceUnit, includeDetour = navState.isNavigating).ifBlank {
            val d = GeoUtils.distanceMeters(curLat, curLon, poi.latitude, poi.longitude)
            if (d.isFinite() && d >= 5.0) PoiResultItem.formatMetersCompact(d, settings.distanceUnit) else ""
        }
        val directSavedId = if (poi.id.startsWith("saved_")) poi.id.removePrefix("saved_") else null
        val matchedSavedId = directSavedId ?: savedWaypoints.firstOrNull { wp ->
            GeoUtils.distanceMeters(wp.latitude, wp.longitude, poi.latitude, poi.longitude) < 20.0 &&
                wp.name.equals(poi.formattedBilingualName(), ignoreCase = true)
        }?.waypointId
        val latestReview = poi.reviews.firstOrNull()?.text?.trim()?.takeIf { it.isNotBlank() }
        return SelectedMapTarget(
            latitude = poi.latitude,
            longitude = poi.longitude,
            title = poi.formattedBilingualName(),
            subtitle = poi.address.ifBlank { poi.category },
            distanceLabel = distLabel,
            category = MapPinCategory.resolveForPoi(poi),
            openingHours = poi.openingHours?.takeIf { it.isNotBlank() },
            rating = poi.rating,
            userRatingCount = poi.userRatingCount,
            phone = poi.phone?.takeIf { it.isNotBlank() },
            website = poi.website?.takeIf { it.isNotBlank() },
            cuisine = poi.cuisine?.takeIf { it.isNotBlank() },
            description = poi.description?.takeIf { it.isNotBlank() },
            photoUrl = poi.photoUrl?.takeIf { it.isNotBlank() },
            latestReviewText = latestReview,
            savedWaypointId = matchedSavedId,
            wikipediaTag = poi.wikipediaTag?.takeIf { it.isNotBlank() },
            sourcePoi = poi
        )
    }

    val overlayContent: @Composable BoxScope.() -> Unit = {
        MapTopOverlays(
            state = MapTopOverlayUiState(
                navState = navState,
                bleState = bleState,
                routingStatus = routingStatus,
                distanceUnit = settings.distanceUnit,
                speedUnit = settings.speedUnit,
                pressureUnit = settings.pressureUnit,
                temperatureUnit = settings.temperatureUnit,
                isLandscape = isLandscape,
                overlayPalette = overlayPalette,
                mapBearingDeg = mapBearingDeg,
                search = MapTopOverlaySearchState(
                    searchQuery = searchQuery,
                    isSearching = isSearching,
                    searchResults = searchResults,
                    activePoiCategory = activePoiCategory,
                    osmMapPoisCount = osmMapPois.size,
                    showPoiResultsList = showPoiResultsList,
                    canSearchThisArea = canSearchThisArea,
                    showInNavSearch = showInNavSearch
                ),
                hasSelectedTarget = selectedTarget != null,
                hasPreviewRoutes = previewRoutes.isNotEmpty(),
                followUser = followUser,
                showToolsMenu = showToolsMenu,
                is3dFollow = is3dFollow,
                hasRoundtripActive = activeRoundtripOptions.isNotEmpty(),
                savedRoutesCount = savedRoutes.count { !it.isDeleted },
                preferredRoadsCount = preferredRoads.count { it.enabled }
            ),
            actions = MapTopOverlayActions(
                onToggleInNavSearch = {
                    showInNavSearch = !showInNavSearch
                    if (!showInNavSearch) {
                        searchResults = emptyList()
                        showPoiResultsList = false
                    }
                },
                onSearchQueryChange = {
                    searchQuery = it
                    if (it.isBlank() && activePoiCategory == null) {
                        searchResults = emptyList()
                        showPoiResultsList = false
                    }
                },
                onSubmitSearch = { executeFreePlaceSearch(searchQuery) },
                onClearSearch = {
                    activePoiSearchJob?.cancel()
                    isSearching = false
                    searchQuery = ""
                    searchResults = emptyList()
                    osmMapPois = emptyList()
                    activePoiCategory = null
                    lastPoiSearchFocus = null
                    lastPoiSearchZoom = Double.NaN
                    showPoiResultsList = false
                },
                onQuickCategory = { executeCategorySearch(it) },
                onSearchThisArea = {
                    val cat = activePoiCategory
                    if (cat != null) {
                        executeCategorySearch(cat, continueArea = true)
                    } else if (searchQuery.isNotBlank()) {
                        executeFreePlaceSearch(searchQuery, continueArea = true)
                    }
                },
                onTogglePoiResultsList = { showPoiResultsList = it },
                onClearMapPois = {
                    activePoiSearchJob?.cancel()
                    isSearching = false
                    osmMapPois = emptyList()
                    searchResults = emptyList()
                    activePoiCategory = null
                    lastPoiSearchFocus = null
                    lastPoiSearchZoom = Double.NaN
                    showPoiResultsList = false
                },
                onSelectSearchResult = { poi ->
                    followUser = false
                    userHasManuallyMovedMap = true
                    showPoiResultsList = false
                    showInNavSearch = false
                    val bilingual = poi.formattedBilingualName()
                    searchQuery = bilingual
                    selectedTarget = buildTargetFromPoi(poi)
                    mapFocusLat = poi.latitude
                    mapFocusLon = poi.longitude
                    cameraCommand = MapCameraCommand(
                        id = System.nanoTime(),
                        flyToLat = poi.latitude,
                        flyToLon = poi.longitude,
                        flyToZoom = preferredFlyZoomForPlace(poi)
                    )
                },
                onQuickAddStop = { poi, strategy ->
                    searchResults = emptyList()
                    showPoiResultsList = false
                    showInNavSearch = false
                    scope.launch {
                        viewModel.navigationController.addStopWhileRiding(
                            poi.formattedBilingualName(), poi.latitude, poi.longitude,
                            strategy, curLat, curLon
                        )
                        snackbarHostState.showSnackbar(
                            appLang.pick(
                                "Added stop: ${poi.formattedBilingualName()}",
                                "Pridaná zastávka: ${poi.formattedBilingualName()}",
                                "เพิ่มจุดแวะพักแล้ว: ${poi.formattedBilingualName()}"
                            )
                        )
                    }
                },
                onToggleToolsMenu = { showToolsMenu = !showToolsMenu },
                onOpenMapConfig = { showMapConfigSheet = true },
                onToggle3d = { is3dFollow = !is3dFollow },
                onToggleBleScan = {
                    if (bleState.isScanning) viewModel.bleTelemetryManager.stopScanning()
                    else viewModel.bleTelemetryManager.startScanning()
                },
                onToggleRoadbook = {
                    showToolsMenu = false
                    showRoadbookPanel = !showRoadbookPanel
                },
                onOpenOfflineMaps = {
                    showToolsMenu = false
                    navController.navigate("offline_maps")
                },
                onOpenPlanner = {
                    showToolsMenu = false
                    navController.navigate("planner")
                },
                onToggleRainLock = {
                    showToolsMenu = false
                    viewModel.navigationController.toggleRainLock()
                },
                onOpenAutoPoiSheet = {
                    showToolsMenu = false
                    showAutoPoiSheet = true
                },
                onOpenFavoritesSheet = {
                    showToolsMenu = false
                    showFavoritesSheet = true
                },
                onOpenNearbyTripsSheet = {
                    showToolsMenu = false
                    nearbyTripOrigin = null
                    nearbyTripOriginLabel = null
                    showNearbyTripsSheet = true
                },
                onOpenSavedRoutes = {
                    showToolsMenu = false
                    showSavedRoutesSheet = true
                },
                onOpenPreferredRoads = {
                    showToolsMenu = false
                    showPreferredRoadsSheet = true
                },
                onOffRouteAction = { action ->
                    viewModel.navigationController.handleOffRouteAction(action, curLat, curLon)
                },
                onRecenter = {
                    followUser = true
                    cameraCommand = MapCameraCommand(System.nanoTime(), recenter = true)
                },
                onResetNorth = {
                    cameraCommand = MapCameraCommand(id = System.nanoTime(), resetNorth = true)
                }
            )
        )

        // Dropped Pin / Search Destination Card with rich POI metadata, thumbnail, Favorite/Home actions, icon picker, and Navigate / + Stop buttons
        selectedTarget?.let { target ->
            val targetBadgeColor = parseHexColorSafe(target.category.badgeColorHex)
            val matchedSaved = remember(savedWaypoints, target.savedWaypointId, target.latitude, target.longitude, target.title) {
                savedWaypoints.firstOrNull { wp ->
                    (target.savedWaypointId != null && wp.waypointId == target.savedWaypointId) ||
                        (GeoUtils.distanceMeters(wp.latitude, wp.longitude, target.latitude, target.longitude) < 20.0 &&
                            wp.name.equals(target.title, ignoreCase = true))
                }
            }
            val isHomeTarget = matchedSaved?.category.equals("HOME", ignoreCase = true) ||
                (homeWaypoint != null && GeoUtils.distanceMeters(homeWaypoint!!.latitude, homeWaypoint!!.longitude, target.latitude, target.longitude) < 20.0)
            val isFavoriteSaved = matchedSaved != null && !isHomeTarget
            val hasRichPills = target.rating != null ||
                !target.openingHours.isNullOrBlank() ||
                !target.cuisine.isNullOrBlank() ||
                !target.phone.isNullOrBlank() ||
                !target.website.isNullOrBlank() ||
                !isHomeTarget
            val snippetText = target.latestReviewText?.takeIf { it.isNotBlank() }
                ?: target.description?.takeIf { it.isNotBlank() }

            Surface(
                color = overlayPalette.surface,
                border = BorderStroke(1.5.dp, overlayPalette.accentEmerald),
                shape = RoundedCornerShape(16.dp),
                shadowElevation = overlayPalette.shadowElevation,
                modifier = if (isLandscape) {
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .fillMaxWidth(0.38f)
                        .widthIn(min = 260.dp, max = 380.dp)
                } else {
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                }
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = targetBadgeColor,
                                shape = CircleShape,
                                border = BorderStroke(1.5.dp, Color.White),
                                modifier = Modifier.size(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = target.category.composeIcon(),
                                        contentDescription = target.category.localizedLabel(appLang),
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = target.title,
                                        color = overlayPalette.textPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (target.distanceLabel.isNotBlank()) {
                                        Surface(
                                            color = overlayPalette.accentCyan.copy(alpha = 0.14f),
                                            border = BorderStroke(1.dp, overlayPalette.accentCyan.copy(alpha = 0.55f)),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = target.distanceLabel,
                                                color = overlayPalette.accentCyan,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 10.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                                if (target.subtitle.isNotBlank()) {
                                    Text(
                                        text = target.subtitle,
                                        color = overlayPalette.textSecondary,
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(0.dp)
                        ) {
                            PoiThumbnailImage(
                                photoUrl = target.photoUrl,
                                modifier = Modifier.size(48.dp)
                            )
                            IconButton(
                                onClick = {
                                    if (isFavoriteSaved && matchedSaved != null) {
                                        viewModel.deleteSavedWaypoint(matchedSaved.waypointId)
                                        selectedTarget = target.copy(savedWaypointId = null)
                                    } else {
                                        val catName = if (target.category == MapPinCategory.GENERIC_PIN || target.category == MapPinCategory.HOME) {
                                            MapPinCategory.FAVORITE.name
                                        } else {
                                            target.category.name
                                        }
                                        viewModel.saveWaypoint(
                                            name = target.title,
                                            lat = target.latitude,
                                            lon = target.longitude,
                                            category = catName,
                                            note = target.subtitle
                                        )
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                appLang.pick(
                                                    "Saved to Favorites",
                                                    "Uložené do obľúbených",
                                                    "บันทึกในรายการโปรดแล้ว"
                                                )
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = if (isFavoriteSaved) Icons.Default.Star else Icons.Default.StarBorder,
                                    contentDescription = trRes(R.string.nav_favorites_title),
                                    tint = if (isFavoriteSaved) WarningGold else overlayPalette.textSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(onClick = { selectedTarget = null }, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = tr("Close", "Zavrieť", "ปิด"),
                                    tint = overlayPalette.textMuted,
                                    modifier = Modifier.size(20.dp)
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
                        val preferredGold = if (overlayPalette.isDayMap) Color(0xFFB45309) else Color(0xFFFFD54F)
                        Surface(
                            onClick = {
                                savePreferredRoadAt(
                                    lat = target.latitude,
                                    lon = target.longitude,
                                    fallbackTitle = target.title
                                )
                            },
                            enabled = !isSavingPreferredRoad,
                            color = preferredGold.copy(alpha = 0.16f),
                            border = BorderStroke(
                                width = if (target.isLongPressPin) 1.25.dp else 1.dp,
                                color = preferredGold.copy(alpha = 0.8f)
                            ),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (isSavingPreferredRoad) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        strokeWidth = 1.5.dp,
                                        color = preferredGold
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.AltRoute,
                                        contentDescription = null,
                                        tint = preferredGold,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                                Text(
                                    text = tr("Use This Road", "Použiť túto cestu", "ใช้ถนนนี้"),
                                    color = preferredGold,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                        if (hasRichPills) {
                            target.rating?.let { ratingVal ->
                                val countSuffix = target.userRatingCount?.takeIf { it > 0 }?.let { " ($it)" }.orEmpty()
                                Surface(
                                    color = WarningGold.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, WarningGold.copy(alpha = 0.65f)),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "★ ${String.format(Locale.US, "%.1f", ratingVal)}$countSuffix",
                                        color = if (overlayPalette.isDayMap) Color(0xFFB45309) else WarningGold,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            target.openingHours?.takeIf { it.isNotBlank() }?.let { hours ->
                                Surface(
                                    color = overlayPalette.accentEmerald.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, overlayPalette.accentEmerald.copy(alpha = 0.55f)),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "${trRes(R.string.nav_opening_hours)}: $hours",
                                        color = overlayPalette.accentEmerald,
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            target.cuisine?.takeIf { it.isNotBlank() }?.let { cuisine ->
                                Surface(
                                    color = overlayPalette.accentAmber.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, overlayPalette.accentAmber.copy(alpha = 0.55f)),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = cuisine,
                                        color = overlayPalette.accentAmber,
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            target.phone?.takeIf { it.isNotBlank() }?.let { phone ->
                                Surface(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${phone.trim()}")))
                                        }
                                    },
                                    color = overlayPalette.accentCyan.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, overlayPalette.accentCyan.copy(alpha = 0.55f)),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(Icons.Default.Phone, contentDescription = null, tint = overlayPalette.accentCyan, modifier = Modifier.size(12.dp))
                                        Text(phone, color = overlayPalette.accentCyan, fontSize = 10.5.sp, maxLines = 1)
                                    }
                                }
                            }
                            target.website?.takeIf { it.isNotBlank() }?.let { rawUrl ->
                                val normalizedUrl = if (rawUrl.startsWith("http://", ignoreCase = true) || rawUrl.startsWith("https://", ignoreCase = true)) {
                                    rawUrl
                                } else {
                                    "https://$rawUrl"
                                }
                                val hostLabel = runCatching { Uri.parse(normalizedUrl).host?.removePrefix("www.") }.getOrNull()
                                    ?.takeIf { it.isNotBlank() } ?: rawUrl
                                Surface(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalizedUrl)))
                                        }
                                    },
                                    color = overlayPalette.accentCyan.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, overlayPalette.accentCyan.copy(alpha = 0.55f)),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(Icons.Default.Language, contentDescription = null, tint = overlayPalette.accentCyan, modifier = Modifier.size(12.dp))
                                        Text(hostLabel, color = overlayPalette.accentCyan, fontSize = 10.5.sp, maxLines = 1)
                                    }
                                }
                            }
                            if (!isHomeTarget) {
                                val homeTeal = Color(0xFF00897B)
                                Surface(
                                    onClick = {
                                        viewModel.saveHomeLocation(
                                            lat = target.latitude,
                                            lon = target.longitude,
                                            name = target.title.ifBlank {
                                                appLang.pick("Home", "Domov", "บ้าน")
                                            },
                                            note = target.subtitle
                                        )
                                        selectedTarget = target.copy(
                                            category = MapPinCategory.HOME,
                                            savedWaypointId = MainViewModel.HOME_WAYPOINT_ID
                                        )
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                appLang.pick(
                                                    "Home location updated",
                                                    "Domovská poloha aktualizovaná",
                                                    "อัปเดตตำแหน่งบ้านแล้ว"
                                                )
                                            )
                                        }
                                    },
                                    color = homeTeal.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, homeTeal.copy(alpha = 0.7f)),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(Icons.Default.Home, contentDescription = null, tint = homeTeal, modifier = Modifier.size(12.dp))
                                        Text(trRes(R.string.nav_set_home), color = homeTeal, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    if (!snippetText.isNullOrBlank()) {
                        Text(
                            text = snippetText,
                            color = overlayPalette.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    PinCategoryPickerRow(
                        selectedCategory = target.category,
                        appLang = appLang,
                        overlayPalette = overlayPalette,
                        onSelectCategory = { selectedTarget = target.copy(category = it) }
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        if (navState.isNavigating) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        viewModel.navigationController.addStopWhileRiding(
                                            target.title, target.latitude, target.longitude,
                                            StopInsertStrategy.INSERT_NEXT, curLat, curLon
                                        )
                                        selectedTarget = null
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                                modifier = Modifier.weight(1f).height(40.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Text(trRes(R.string.nav_insert_next), color = Color.Black, fontWeight = FontWeight.Black, fontSize = 12.sp)
                            }
                            Button(
                                onClick = {
                                    scope.launch {
                                        viewModel.navigationController.addStopWhileRiding(
                                            target.title, target.latitude, target.longitude,
                                            StopInsertStrategy.OPTIMAL_DETOUR, curLat, curLon
                                        )
                                        selectedTarget = null
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = motoTheme.primary,
                                    contentColor = motoTheme.onPrimary
                                ),
                                modifier = Modifier.weight(1f).height(40.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Text(trRes(R.string.nav_optimal_detour), color = motoTheme.onPrimary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        } else {
                            val tripsTeal = if (overlayPalette.isDayMap) Color(0xFF00796B) else Color(0xFF00BFA5)
                            Button(
                                onClick = { previewRoutesToTarget(target) },
                                enabled = !isRoutingToTarget,
                                colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                                modifier = Modifier.weight(1.1f).height(40.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                if (isRoutingToTarget) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                                } else {
                                    Icon(Icons.Default.Navigation, contentDescription = null, tint = Color.Black, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = trRes(R.string.nav_navigate_here),
                                        color = Color.Black,
                                        fontWeight = FontWeight.Black,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    nearbyTripOrigin = target.latitude to target.longitude
                                    nearbyTripOriginLabel = target.title
                                    nearbyTripMainDestination = null
                                    showNearbyTripsSheet = true
                                },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = tripsTeal.copy(alpha = 0.14f)
                                ),
                                border = BorderStroke(1.dp, tripsTeal.copy(alpha = 0.75f)),
                                modifier = Modifier.weight(1.05f).height(40.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp)
                            ) {
                                Icon(Icons.Default.Loop, contentDescription = null, tint = tripsTeal, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = trRes(R.string.nav_nearby_trips),
                                    color = tripsTeal,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    if (previewRoutes.isNotEmpty() && previewTargetWaypoints.size >= 2) {
                                        pendingPreviewStop = target
                                        selectedTarget = null
                                    } else {
                                        previewRoutesToTarget(target)
                                    }
                                },
                                border = BorderStroke(1.dp, overlayPalette.accentAmber),
                                modifier = Modifier.weight(0.75f).height(40.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp)
                            ) {
                                Text(
                                    text = trRes(R.string.nav_add_stop),
                                    color = overlayPalette.accentAmber,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        if (isGeneratingRoundtrips && previewRoutes.isEmpty()) {
            Surface(
                color = overlayPalette.surface,
                border = BorderStroke(1.25.dp, Color(0xFF00897B)),
                shape = RoundedCornerShape(999.dp),
                shadowElevation = overlayPalette.shadowElevation,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 76.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFF00897B)
                    )
                    Text(
                        text = trRes(R.string.nav_roundtrip_generating),
                        color = overlayPalette.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }

        if (selectedTarget == null && previewRoutes.isNotEmpty()) {
            RouteOptionsPreviewCard(
                previewRoutes = previewRoutes,
                selectedPreviewRouteId = selectedPreviewRoute?.routeId,
                distanceUnit = settings.distanceUnit,
                appLang = appLang,
                isLandscape = isLandscape,
                overlayPalette = overlayPalette,
                activeBikeTypes = activeBikeTypes,
                isCarProfile = isCarProfile,
                avoidBorderCrossings = settings.avoidBorderCrossings,
                viaStopCount = (previewTargetWaypoints.size - 2).coerceAtLeast(0),
                loadingExtraStyleCode = loadingExtraStyleCode,
                activeRoundtripOptions = activeRoundtripOptions,
                isGeneratingRoundtrips = isGeneratingRoundtrips,
                puzzleModeEnabled = puzzleModeEnabled,
                puzzlePiecesCount = puzzleState?.pieces?.size ?: 0,
                puzzleComposedRoute = puzzleState?.composedRoute,
                enrichedPoisCount = previewEnrichedPois.size,
                isEnrichingPreview = isEnrichingPreview,
                onOpenEnrichPreview = {
                    val active = (if (puzzleModeEnabled) puzzleState?.composedRoute else null)
                        ?: selectedPreviewRoute
                        ?: previewRoutes.firstOrNull()
                    if (active != null) {
                        if (previewEnrichedPois.isNotEmpty() || isEnrichingPreview) {
                            showEnrichPreviewSheet = true
                        } else {
                            runPreviewRouteEnrichment(active)
                        }
                    }
                },
                onTogglePuzzleMode = {
                    if (puzzleModeEnabled) {
                        clearPuzzleSession()
                    } else {
                        val base = selectedPreviewRoute ?: previewRoutes.firstOrNull()
                        if (base != null && previewRoutes.size >= 2) {
                            puzzleState = RoutePuzzleEngine.startSession(
                                baseRoute = base,
                                sourceRoutes = previewRoutes
                            )
                            puzzleModeEnabled = true
                        }
                    }
                },
                onUndoPuzzlePiece = {
                    val current = puzzleState
                    if (current != null && current.pieces.isNotEmpty()) {
                        puzzleWorkJob?.cancel()
                        puzzleWorkJob = scope.launch {
                            val undone = withContext(Dispatchers.Default) {
                                RoutePuzzleEngine.undoLastPiece(current)
                            }
                            if (puzzleModeEnabled && puzzleState === current) {
                                puzzleState = undone
                            }
                        }
                    }
                },
                onResetPuzzle = {
                    puzzleWorkJob?.cancel()
                    puzzleWorkJob = null
                    puzzleState?.let { current ->
                        puzzleState = RoutePuzzleEngine.reset(current)
                    }
                },
                onShuffleRoundtrips = {
                    val nextSeed = nearbyTripShuffleSeed + 1
                    launchNearbyRoundtrips(
                        distanceKm = nearbyTripDistanceKm,
                        style = nearbyTripStyle,
                        direction = nearbyTripDirection,
                        avoidBorders = settings.avoidBorderCrossings,
                        shuffleSeed = nextSeed,
                        useDuration = nearbyTripUseDuration,
                        durationHours = nearbyTripDurationHours,
                        mainDestination = nearbyTripMainDestination,
                        endGoal = nearbyTripEndGoal,
                        originOverride = nearbyTripOrigin
                    )
                },
                onOpenRoadTripDetails = { showRoadTripDetailsSheet = true },
                onSelectRoute = { routeId ->
                    selectPreviewRouteOption(routeId)
                    if (puzzleModeEnabled) {
                        val newBase = previewRoutes.firstOrNull { it.routeId == routeId }
                        if (newBase != null) {
                            puzzleState = RoutePuzzleEngine.startSession(newBase, previewRoutes)
                        }
                    }
                },
                onToggleBikeTypes = { next ->
                    viewModel.updateSettings {
                        it.setSelectedMotoTypes(next.map { t -> t.code }.toSet())
                    }
                    if (activeRoundtripOptions.isEmpty()) {
                        recomputePreviewForBikeTypes(next)
                    }
                },
                onToggleAvoidBorders = { nextAvoid ->
                    viewModel.setAvoidBorderCrossings(nextAvoid)
                    if (activeRoundtripOptions.isNotEmpty()) {
                        launchNearbyRoundtrips(
                            distanceKm = nearbyTripDistanceKm,
                            style = nearbyTripStyle,
                            direction = nearbyTripDirection,
                            avoidBorders = nextAvoid,
                            shuffleSeed = nearbyTripShuffleSeed,
                            useDuration = nearbyTripUseDuration,
                            durationHours = nearbyTripDurationHours,
                            mainDestination = nearbyTripMainDestination,
                            endGoal = nearbyTripEndGoal,
                            originOverride = nearbyTripOrigin
                        )
                    } else {
                        recomputePreviewForBikeTypes(activeBikeTypes, avoidBordersOverride = nextAvoid)
                    }
                },
                onSelectStyle = { style ->
                    val existing = previewRoutes.firstOrNull { it.styleCode.equals(style.code, ignoreCase = true) }
                    if (existing != null) {
                        selectPreviewRouteOption(existing.routeId)
                    } else if (loadingExtraStyleCode == null && previewTargetWaypoints.size >= 2) {
                        scope.launch {
                            loadingExtraStyleCode = style.code
                            try {
                                val res = viewModel.routePlannerEngine.planRouteForStyle(
                                    waypoints = previewTargetWaypoints,
                                    style = style,
                                    routeName = previewTargetName,
                                    scenicCandidates = previewScenicCandidates,
                                    avoidBorders = settings.avoidBorderCrossings
                                )
                                if (res.isSuccess) {
                                    val newRoute = res.getOrThrow()
                                    previewRoutes = previewRoutes + newRoute
                                    selectedPreviewRouteId = newRoute.routeId
                                    if (puzzleModeEnabled) {
                                        puzzleState = RoutePuzzleEngine.startSession(newRoute, previewRoutes)
                                    }
                                } else {
                                    snackbarHostState.showSnackbar(
                                        res.exceptionOrNull()?.message ?: appLang.pick(
                                            "Route calculation failed",
                                            "Výpočet trasy zlyhal",
                                            "คำนวณเส้นทางไม่สำเร็จ"
                                        )
                                    )
                                }
                            } finally {
                                loadingExtraStyleCode = null
                            }
                        }
                    }
                },
                onSaveRoute = { routeToSave ->
                    openSaveRouteDraft(routeToSave)
                },
                onStartNavigation = { selectedOption ->
                    startPreviewRouteNavigation(selectedOption)
                },
                onDismiss = {
                    roundtripJob?.cancel()
                    bikeTypePreviewJob?.cancel()
                    enrichPreviewJob?.cancel()
                    isEnrichingPreview = false
                    showEnrichPreviewSheet = false
                    pendingPreviewStop = null
                    showRoadTripDetailsSheet = false
                    clearPuzzleSession()
                    loadedSavedRouteId = null
                    loadedSavedRouteNote = ""
                    previewRoutes = emptyList()
                    selectedPreviewRouteId = null
                    previewTargetWaypoints = emptyList()
                    previewTargetName = ""
                    previewScenicCandidates = emptyList()
                    previewEnrichedPois = emptyList()
                    previewEnrichCategories = RouteEnrichmentEngine.DEFAULT_ENRICH_CATEGORIES
                    activeRoundtripOptions = emptyList()
                    roundtripScenicStopPois = emptyList()
                    viewModel.clearMapRoutePreviewSession()
                    loadingExtraStyleCode = null
                    isGeneratingRoundtrips = false
                    isLoadingPreviewRoutes = false
                }
            )
        }

        pendingPreviewStop?.let { stop ->
            val stopBadgeColor = parseHexColorSafe(stop.category.badgeColorHex)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f))
                    .clickable { pendingPreviewStop = null },
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = overlayPalette.surface,
                    border = BorderStroke(1.5.dp, overlayPalette.accentEmerald),
                    shape = RoundedCornerShape(16.dp),
                    shadowElevation = 12.dp,
                    modifier = Modifier
                        .padding(horizontal = 20.dp)
                        .widthIn(max = 380.dp)
                        .fillMaxWidth()
                        .clickable(enabled = false) {}
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = stopBadgeColor,
                                    shape = CircleShape,
                                    border = BorderStroke(1.5.dp, Color.White),
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = stop.category.composeIcon(),
                                            contentDescription = stop.category.localizedLabel(appLang),
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = stop.title,
                                            color = overlayPalette.textPrimary,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (stop.distanceLabel.isNotBlank()) {
                                            Text(
                                                text = stop.distanceLabel,
                                                color = overlayPalette.accentCyan,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                    }
                                    if (stop.subtitle.isNotBlank()) {
                                        Text(
                                            text = stop.subtitle,
                                            color = overlayPalette.textSecondary,
                                            fontSize = 10.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            IconButton(onClick = { pendingPreviewStop = null }, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = tr("Close", "Zavrieť", "ปิด"),
                                    tint = overlayPalette.textMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        PinCategoryPickerRow(
                            selectedCategory = stop.category,
                            appLang = appLang,
                            overlayPalette = overlayPalette,
                            onSelectCategory = { pendingPreviewStop = stop.copy(category = it) }
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { insertPreviewViaStop(stop, StopInsertStrategy.INSERT_NEXT) },
                                colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                                modifier = Modifier.weight(1f).height(40.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Text(
                                    text = trRes(R.string.nav_insert_next),
                                    color = Color.Black,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 12.sp,
                                    maxLines = 1
                                )
                            }
                            Button(
                                onClick = { insertPreviewViaStop(stop, StopInsertStrategy.OPTIMAL_DETOUR) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = motoTheme.primary,
                                    contentColor = motoTheme.onPrimary
                                ),
                                modifier = Modifier.weight(1f).height(40.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Text(
                                    text = trRes(R.string.nav_optimal_detour),
                                    color = motoTheme.onPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    maxLines = 1
                                )
                            }
                        }

                        val preferredGold = if (overlayPalette.isDayMap) Color(0xFFB45309) else Color(0xFFFFD54F)
                        OutlinedButton(
                            onClick = {
                                savePreferredRoadAt(
                                    lat = stop.latitude,
                                    lon = stop.longitude,
                                    fallbackTitle = stop.title
                                )
                            },
                            enabled = !isSavingPreferredRoad,
                            border = BorderStroke(1.dp, preferredGold.copy(alpha = 0.85f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = preferredGold.copy(alpha = 0.12f)
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            if (isSavingPreferredRoad) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = preferredGold
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.AltRoute,
                                    contentDescription = null,
                                    tint = preferredGold,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = tr("Use This Road", "Použiť túto cestu", "ใช้ถนนนี้"),
                                color = preferredGold,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // Compact translucent floating bottom HUD (no big black box, no +Stop/POI/Rally clutter!)
        if (selectedTarget == null && previewRoutes.isEmpty()) {
            if (navState.isNavigating) {
                Surface(
                    color = overlayPalette.surface,
                    border = BorderStroke(1.dp, overlayPalette.border),
                    shape = RoundedCornerShape(20.dp),
                    shadowElevation = overlayPalette.shadowElevation,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = UnitFormatter.convertSpeedFromKmh(liveState.currentSpeedKmh, settings.speedUnit).toInt().toString(),
                                color = overlayPalette.textPrimary,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = settings.speedUnit.label,
                                color = overlayPalette.textMuted,
                                fontSize = 10.sp,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                            val dynamicMetric = if (isCarProfile) {
                                String.format(Locale.US, "%.2fG", abs(liveState.lateralG))
                            } else {
                                "${abs(liveState.leanAngleDeg).toInt()}°"
                            }
                            if (liveState.currentSpeedKmh > 5.0 || abs(liveState.leanAngleDeg) >= 3.0) {
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = dynamicMetric,
                                    color = overlayPalette.accentAmber,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(bottom = 3.dp)
                                )
                            }
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (navState.hasIntermediateWaypoint) {
                                Text(
                                    text = navState.nextWaypointName.ifBlank { tr("Next waypoint", "Ďalší bod", "จุดแวะถัดไป") },
                                    color = overlayPalette.accentAmber,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 120.dp)
                                )
                            }
                            Text(
                                text = UnitFormatter.formatDistance(navState.effectiveNextWaypointDistanceMeters / 1000.0, settings.distanceUnit),
                                color = overlayPalette.accentCyan,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            val etaMin = (navState.effectiveNextWaypointDurationSeconds / 60L).coerceAtLeast(1L)
                            Text(
                                tr("ETA $etaMin min", "ETA $etaMin min", "ถึงใน $etaMin นาที"),
                                color = overlayPalette.accentEmerald,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        val isVoiceMuted = settings.voiceGuidanceMuted
                        Surface(
                            onClick = { viewModel.navigationController.toggleVoiceGuidanceMuted() },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isVoiceMuted) {
                                RedlineCrimson.copy(alpha = 0.22f)
                            } else {
                                overlayPalette.accentCyan.copy(alpha = 0.16f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (isVoiceMuted) overlayPalette.accentAmber else overlayPalette.accentCyan
                            ),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isVoiceMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                    contentDescription = if (isVoiceMuted) {
                                        tr("Unmute Voice", "Zapnúť hlas", "เปิดเสียงนำทาง")
                                    } else {
                                        tr("Mute Voice", "Stlmiť hlas", "ปิดเสียงนำทาง")
                                    },
                                    tint = if (isVoiceMuted) overlayPalette.accentAmber else overlayPalette.accentCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Button(
                            onClick = {
                                activeRoundtripOptions = emptyList()
                                roundtripScenicStopPois = emptyList()
                                viewModel.stopNavigation()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = RedlineCrimson),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            modifier = Modifier.height(40.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(trRes(R.string.nav_stop), color = Color.White, fontWeight = FontWeight.Black, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                // Browse mode: tiny floating Speed pill + optional compact Home button in bottom-left so map fills the screen edge-to-edge
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 12.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = overlayPalette.surface,
                        border = BorderStroke(1.dp, overlayPalette.border),
                        shape = RoundedCornerShape(16.dp),
                        shadowElevation = overlayPalette.shadowElevation
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = UnitFormatter.convertSpeedFromKmh(liveState.currentSpeedKmh, settings.speedUnit).toInt().toString(),
                                color = overlayPalette.textPrimary,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = settings.speedUnit.label,
                                color = overlayPalette.accentCyan,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(bottom = 3.dp)
                            )
                        }
                    }
                    homeWaypoint?.let { home ->
                        val homeTeal = Color(0xFF00897B)
                        Surface(
                            onClick = {
                                val distM = GeoUtils.distanceMeters(curLat, curLon, home.latitude, home.longitude)
                                val distLabel = if (distM.isFinite() && distM >= 5.0) {
                                    PoiResultItem.formatMetersCompact(distM, settings.distanceUnit)
                                } else ""
                                previewRoutesToTarget(
                                    SelectedMapTarget(
                                        latitude = home.latitude,
                                        longitude = home.longitude,
                                        title = home.name.ifBlank { context.getString(R.string.nav_go_home) },
                                        subtitle = home.note.ifBlank { String.format(Locale.US, "%.5f, %.5f", home.latitude, home.longitude) },
                                        distanceLabel = distLabel,
                                        category = MapPinCategory.HOME,
                                        savedWaypointId = home.waypointId
                                    )
                                )
                            },
                            color = overlayPalette.surface,
                            border = BorderStroke(1.25.dp, homeTeal),
                            shape = RoundedCornerShape(16.dp),
                            shadowElevation = overlayPalette.shadowElevation
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Home,
                                    contentDescription = trRes(R.string.nav_go_home),
                                    tint = homeTeal,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = trRes(R.string.nav_go_home),
                                    color = overlayPalette.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val isDirectBeelineRoute = (selectedPreviewRoute?.isDirectBeeline == true) ||
        (selectedPreviewRoute == null && navState.isNavigating && navState.isDirectBeeline)
    val directConnectorPoints = remember(
        isDirectBeelineRoute,
        selectedPreviewRoute,
        navState.isNavigating,
        navState.isDirectBeeline,
        navState.routePoints,
        routeWaypoints,
        previewTargetWaypoints,
        curLat,
        curLon
    ) {
        if (selectedPreviewRoute == null && navState.isNavigating && navState.isDirectBeeline && routeWaypoints.isNotEmpty()) {
            val dest = routeWaypoints.last()
            listOf(curLat to curLon, dest.latitude to dest.longitude)
        } else {
            val activePts = selectedPreviewRoute?.points ?: if (navState.isNavigating) navState.routePoints else emptyList()
            val targetWp = if (selectedPreviewRoute != null) {
                selectedPreviewRoute.waypoints.lastOrNull() ?: previewTargetWaypoints.lastOrNull()
            } else if (navState.isNavigating) {
                routeWaypoints.lastOrNull()
            } else {
                null
            }
            val lastRoadPt = activePts.lastOrNull()
            if (!isDirectBeelineRoute && lastRoadPt != null && targetWp != null) {
                val gapMeters = GeoUtils.distanceMeters(
                    lastRoadPt.latitude, lastRoadPt.longitude,
                    targetWp.latitude, targetWp.longitude
                )
                if (gapMeters > 80.0) {
                    listOf(lastRoadPt.latitude to lastRoadPt.longitude, targetWp.latitude to targetWp.longitude)
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }
        }
    }

    val activeTerrainSegments = if (puzzleModeEnabled) {
        puzzleState?.composedRoute?.terrainSegments ?: selectedPreviewRoute?.terrainSegments ?: navState.terrainSegments
    } else {
        selectedPreviewRoute?.terrainSegments ?: navState.terrainSegments
    }

    // Full-bleed edge-to-edge map in BOTH Portrait and Landscape with strict Z-index hierarchy!
    Box(modifier = Modifier.fillMaxSize().background(motoTheme.background)) {
        KurveMapLibreView(
            modifier = Modifier.fillMaxSize().zIndex(0f),
            theme = fallbackMapTheme,
            resolvedStyle = resolvedStyle,
            colorConfig = colorConfig,
            renderOptions = renderOptions,
            centerLat = curLat,
            centerLon = curLon,
            userHeadingDeg = userHeadingDeg,
            bearingDeg = liveState.bearingDeg,
            is3dFollow = is3dFollow,
            followUser = followUser,
            isNavigating = navState.isNavigating,
            isRiding = liveState.isRiding,
            autoZoomBySpeed = settings.autoZoomBySpeed,
            speedKmh = liveState.currentSpeedKmh,
            distanceToNextManeuverMeters = navState.distanceToNextManeuverMeters,
            nextTurnType = navState.nextInstruction?.turnType ?: "STRAIGHT",
            routePoints = if (puzzleModeEnabled) {
                puzzleState?.composedRoute?.points ?: selectedPreviewRoute?.points ?: navState.routePoints
            } else {
                selectedPreviewRoute?.points ?: navState.routePoints
            },
            traversedRoutePointIndex = if (navState.isNavigating && previewRoutes.isEmpty()) navState.currentRoutePointIndex else 0,
            waypoints = if (previewRoutes.isNotEmpty() && previewTargetWaypoints.isNotEmpty()) previewTargetWaypoints else routeWaypoints,
            passiveOverlays = passiveOverlays,
            osmPoiPins = combinedMapPois,
            selectedPin = (pendingPreviewStop ?: selectedTarget)?.let { it.latitude to it.longitude },
            selectedPinCategory = (pendingPreviewStop ?: selectedTarget)?.category ?: MapPinCategory.GENERIC_PIN,
            isPoiFilterActive = isPoiFilterActive,
            routeTerrainSegments = activeTerrainSegments,
            showTerrainColors = activeTerrainSegments.isNotEmpty(),
            outboundSplitPointIndex = selectedRoundtripOption?.plannedRoute?.outboundSplitPointIndex?.takeIf { it > 1 },
            isDirectBeelineRoute = isDirectBeelineRoute,
            directConnectorPoints = directConnectorPoints,
            previewRoutes = previewRoutes,
            selectedPreviewRouteId = selectedPreviewRoute?.routeId,
            highlightedPuzzleSegments = if (puzzleModeEnabled) {
                puzzleState?.pieces?.map { it.points }.orEmpty()
            } else {
                emptyList()
            },
            preferredRoadSegments = preferredRoads.filter { it.enabled }.map { it.points },
            cameraCommand = cameraCommand,
            showAttribution = false,
            maxFps = if (BuildConfig.IS_DVR_LAUNCHER) {
                if (dvrThermalHot) 10 else 20
            } else {
                null
            },
            onUserMapDrag = {
                followUser = false
                userHasManuallyMovedMap = true
            },
            onCameraIdle = { lat, lon, zoom, radius ->
                mapFocusLat = lat
                mapFocusLon = lon
                mapZoomLevel = zoom
                mapVisibleRadiusMeters = radius
            },
            onBearingChanged = { mapBearingDeg = it },
            onPoiClick = { poi ->
                followUser = false
                showPoiResultsList = false
                showInNavSearch = false
                val matchedEnriched = if (previewRoutes.isNotEmpty()) {
                    previewEnrichedPois.firstOrNull { item ->
                        item.poi.id == poi.id ||
                            GeoUtils.distanceMeters(
                                item.poi.latitude,
                                item.poi.longitude,
                                poi.latitude,
                                poi.longitude
                            ) <= 30.0
                    }
                } else {
                    null
                }
                if (matchedEnriched != null) {
                    val currentWps = if (previewTargetWaypoints.size >= 2) {
                        previewTargetWaypoints
                    } else {
                        selectedPreviewRoute?.waypoints ?: previewRoutes.firstOrNull()?.waypoints.orEmpty()
                    }
                    val wasInWaypoints = RouteEnrichmentEngine.isPoiInWaypoints(currentWps, matchedEnriched.poi)
                    togglePreviewEnrichedPoi(matchedEnriched)
                    scope.launch {
                        val poiTitle = matchedEnriched.poi.formattedBilingualName().ifBlank { matchedEnriched.poi.name }
                        snackbarHostState.showSnackbar(
                            if (wasInWaypoints) {
                                appLang.pick(
                                    "Removed stop: $poiTitle",
                                    "Zastávka odstránená: $poiTitle",
                                    "ลบจุดแวะแล้ว: $poiTitle"
                                )
                            } else {
                                appLang.pick(
                                    "Added stop along route: $poiTitle",
                                    "Pridaná zastávka na trase: $poiTitle",
                                    "เพิ่มจุดแวะตามเส้นทางแล้ว: $poiTitle"
                                )
                            }
                        )
                    }
                } else {
                    selectedTarget = buildTargetFromPoi(poi)
                }
            },
            onPreviewRouteClick = {
                selectedTarget = null
                selectPreviewRouteOption(it)
            },
            onPreviewRouteTap = if (puzzleModeEnabled) { tappedRouteId, tapLat, tapLon ->
                val currentPuzzle = puzzleState
                val routesSnapshot = previewRoutes
                val clickedRoute = routesSnapshot.firstOrNull { it.routeId == tappedRouteId }
                if (currentPuzzle != null && clickedRoute != null) {
                    puzzleWorkJob?.cancel()
                    puzzleWorkJob = scope.launch {
                        val result = withContext(Dispatchers.Default) {
                            val piece = RoutePuzzleEngine.extractPieceAtTap(
                                clickedRoute = clickedRoute,
                                referenceRoutes = routesSnapshot,
                                tapLat = tapLat,
                                tapLon = tapLon
                            ) ?: return@withContext null
                            piece to RoutePuzzleEngine.applyPiece(currentPuzzle, piece)
                        }
                        if (result != null && puzzleModeEnabled && puzzleState === currentPuzzle) {
                            val (piece, nextState) = result
                            puzzleState = nextState
                            if (nextState.pieces.size > currentPuzzle.pieces.size) {
                                snackbarHostState.showSnackbar(
                                    appLang.pick(
                                        "Added piece from ${piece.sourceLabel}",
                                        "Pridaný úsek z ${piece.sourceLabel}",
                                        "เพิ่มช่วงจาก ${piece.sourceLabel} แล้ว"
                                    )
                                )
                            }
                        }
                    }
                }
            } else null,
            onMapClick = { lat, lon -> onMapTapPin(lat, lon, isLongPress = false) },
            onMapLongClick = { lat, lon ->
                if (previewRoutes.isNotEmpty()) {
                    val coordsLabel = String.format(Locale.US, "%.5f, %.5f", lat, lon)
                    val distM = GeoUtils.distanceMeters(curLat, curLon, lat, lon)
                    val distLabel = if (distM.isFinite() && distM >= 5.0) {
                        PoiResultItem.formatMetersCompact(distM, settings.distanceUnit)
                    } else ""
                    pendingPreviewStop = SelectedMapTarget(
                        latitude = lat,
                        longitude = lon,
                        title = appLang.pick("Via Stop", "Nová zastávka", "จุดแวะพัก"),
                        subtitle = coordsLabel,
                        distanceLabel = distLabel,
                        category = MapPinCategory.WAYPOINT,
                        isLongPressPin = true
                    )
                    scope.launch {
                        val resolvedName = viewModel.osmFreeSearchClient.reverseGeocode(lat, lon)
                        if (!resolvedName.isNullOrBlank()) {
                            pendingPreviewStop?.let { cur ->
                                if (abs(cur.latitude - lat) < 1e-5 && abs(cur.longitude - lon) < 1e-5) {
                                    pendingPreviewStop = cur.copy(
                                        title = resolvedName,
                                        category = MapPinCategory.resolve(category = null, name = resolvedName, fallback = cur.category)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    onMapTapPin(lat, lon, isLongPress = true)
                }
            }
        )

        Box(modifier = Modifier.fillMaxSize().zIndex(10f), content = overlayContent)

        // Collapsible Digital Roadbook + Tripmaster + Passive GPX Layer Panel
        if (showRoadbookPanel) {
            Surface(
                color = motoTheme.background.copy(alpha = 0.96f),
                border = BorderStroke(1.dp, motoTheme.primary),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .zIndex(30f)
                    .fillMaxHeight(0.88f)
                    .width(290.dp)
                    .padding(10.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp).fillMaxSize()) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            tr("RALLY ROADBOOK & TRIP", "RALLY ROADBOOK & TRIP", "สมุดนำทางแรลลี่ & ทริป"),
                            color = motoTheme.primary,
                            fontWeight = FontWeight.Black,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        IconButton(onClick = { showRoadbookPanel = false }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = tr("Close roadbook", "Zavrieť roadbook", "ปิดสมุดนำทาง"),
                                tint = Color.White
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            tr(
                                "HDG ${liveState.bearingDeg.toInt()}°",
                                "SMER ${liveState.bearingDeg.toInt()}°",
                                "ทิศ ${liveState.bearingDeg.toInt()}°"
                            ),
                            color = motoTheme.secondary,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            tr(
                                "PITCH ${String.format(Locale.US, "%.1f", liveState.pitchDeg)}°",
                                "SKLON ${String.format(Locale.US, "%.1f", liveState.pitchDeg)}°",
                                "ก้มเงย ${String.format(Locale.US, "%.1f", liveState.pitchDeg)}°"
                            ),
                            color = WarningGold,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { viewModel.navigationController.resetTrip1() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) {
                            Text("T1: ${String.format(Locale.US, "%.1f", navState.trip1Km)}", fontSize = 11.sp, color = Color.White)
                        }
                        OutlinedButton(onClick = { viewModel.navigationController.adjustTrip2(0.1) }, modifier = Modifier.weight(0.6f), contentPadding = PaddingValues(4.dp)) {
                            Text("+0.1", fontSize = 11.sp, color = ApexEmeraldGreen)
                        }
                        OutlinedButton(onClick = { viewModel.navigationController.resetTrip2() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) {
                            Text("T2: ${String.format(Locale.US, "%.1f", navState.trip2Km)}", fontSize = 11.sp, color = Color.White)
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { roadbookImportLauncher.launch(arrayOf("application/pdf", "image/*", "*/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            tr(
                                "Load PDF / Image / GPX Roadbook",
                                "Načítať PDF / Obrázok / GPX Roadbook",
                                "โหลดสมุดนำทาง PDF / รูปภาพ / GPX"
                            ),
                            fontSize = 11.sp,
                            color = motoTheme.secondary
                        )
                    }
                    if (passiveOverlays.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        passiveOverlays.forEach { ov ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { viewModel.togglePassiveOverlayVisibility(ov.id) },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(ov.name, color = Color.LightGray, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                Checkbox(checked = ov.isVisible, onCheckedChange = { viewModel.togglePassiveOverlayVisibility(ov.id) })
                            }
                        }
                    }
                    HorizontalDivider(color = motoTheme.border, modifier = Modifier.padding(vertical = 6.dp))
                    Column(modifier = Modifier.weight(1f).verticalScroll(roadbookScrollState), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        roadbookBitmaps.forEachIndexed { idx, img ->
                            Surface(color = Color.White, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) {
                                Image(
                                    bitmap = img,
                                    contentDescription = tr(
                                        "Roadbook page ${idx + 1}",
                                        "Strana roadbooku ${idx + 1}",
                                        "สมุดนำทางหน้า ${idx + 1}"
                                    ),
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        roadbookLines.forEach { line ->
                            Surface(color = motoTheme.surface, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) {
                                Text(line, color = Color.White, fontSize = 13.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(10.dp))
                            }
                        }
                    }
                }
            }
        }

        // Rain Lock (Wet Screen Touch Guard)
        if (navState.isRainLockEnabled) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(30f)
                    .background(Color.Black.copy(alpha = 0.25f))
                    .clickable(enabled = true) { /* Consume raindrop touches */ }
            ) {
                Surface(
                    color = motoTheme.background.copy(alpha = 0.9f),
                    border = BorderStroke(1.5.dp, motoTheme.secondary),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp)
                        .combinedClickable(
                            onClick = {},
                            onLongClick = { viewModel.navigationController.setRainLock(false) }
                        )
                ) {
                    Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = motoTheme.secondary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(trRes(R.string.nav_rain_lock_active), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Crash / Fall Detector 30-second SOS Countdown Overlay (driven by TelemetryForegroundService)
        val secondsLeft = liveState.crashCountdownSec
        if (liveState.crashDetectedEpochMs != null && secondsLeft != null) {
            Box(
                modifier = Modifier.fillMaxSize().zIndex(40f).background(RedlineCrimson.copy(alpha = 0.92f)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = Color.White, modifier = Modifier.size(64.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = trRes(R.string.nav_sos_countdown, secondsLeft),
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Button(
                        onClick = { viewModel.dismissCrashAlert() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        Text(trRes(R.string.nav_sos_cancel), color = RedlineCrimson, fontWeight = FontWeight.Black, fontSize = 16.sp)
                    }
                }
            }
        }

        SnackbarHost(
            snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .zIndex(30f)
                .padding(bottom = if (selectedTarget != null || previewRoutes.isNotEmpty()) 224.dp else 8.dp)
        )
    }

    // Map Switcher + Map Colors + Map Options (Language / Text Scale / Features / Themes) Bottom Sheet
    if (showMapConfigSheet) {
        MapSwitcherColorsOptionsSheet(
            viewModel = viewModel,
            activeSourceId = resolvedStyle.sourceId,
            onDismiss = { showMapConfigSheet = false },
            onOpenDownloadMaps = {
                showMapConfigSheet = false
                navController.navigate("offline_maps")
            },
            onOpenAutoPoiSheet = {
                showMapConfigSheet = false
                showAutoPoiSheet = true
            }
        )
    }

    if (showAutoPoiSheet) {
        AutoShowPoiAndCacheSheet(
            viewModel = viewModel,
            mapFocusLat = mapFocusLat,
            mapFocusLon = mapFocusLon,
            mapVisibleRadiusMeters = mapVisibleRadiusMeters,
            onDismiss = { showAutoPoiSheet = false }
        )
    }

    if (showFavoritesSheet) {
        FavoritesAndOwnPoisSheet(
            viewModel = viewModel,
            curLat = curLat,
            curLon = curLon,
            mapFocusLat = mapFocusLat,
            mapFocusLon = mapFocusLon,
            distanceUnit = settings.distanceUnit,
            onDismiss = { showFavoritesSheet = false },
            onNavigateToWaypoint = { wp ->
                showFavoritesSheet = false
                val distM = GeoUtils.distanceMeters(curLat, curLon, wp.latitude, wp.longitude)
                val distLabel = if (distM.isFinite() && distM >= 5.0) {
                    PoiResultItem.formatMetersCompact(distM, settings.distanceUnit)
                } else ""
                previewRoutesToTarget(
                    SelectedMapTarget(
                        latitude = wp.latitude,
                        longitude = wp.longitude,
                        title = wp.name,
                        subtitle = wp.note.ifBlank { wp.category },
                        distanceLabel = distLabel,
                        category = MapPinCategory.resolve(wp.category, wp.name, MapPinCategory.FAVORITE),
                        description = wp.note.takeIf { it.isNotBlank() },
                        savedWaypointId = wp.waypointId
                    )
                )
            }
        )
    }

    if (showNearbyTripsSheet) {
        NearbyTripsSheet(
            initialDistanceKm = nearbyTripDistanceKm,
            initialUseDuration = nearbyTripUseDuration,
            initialDurationHours = nearbyTripDurationHours,
            initialMainDestination = nearbyTripMainDestination,
            initialEndGoal = nearbyTripEndGoal,
            originLabel = nearbyTripOriginLabel,
            mapCenterLat = mapFocusLat,
            mapCenterLon = mapFocusLon,
            selectedPinTarget = selectedTarget,
            initialStyle = nearbyTripStyle,
            initialDirection = nearbyTripDirection,
            distanceUnit = settings.distanceUnit,
            avoidBorders = settings.avoidBorderCrossings,
            isGenerating = isGeneratingRoundtrips,
            appLang = appLang,
            onToggleAvoidBorders = { viewModel.setAvoidBorderCrossings(it) },
            onClearOrigin = {
                nearbyTripOrigin = null
                nearbyTripOriginLabel = null
            },
            onGenerate = { distanceKm, useDuration, durationHours, mainDestination, style, direction, avoidBorders, endGoal ->
                launchNearbyRoundtrips(
                    distanceKm = distanceKm,
                    style = style,
                    direction = direction,
                    avoidBorders = avoidBorders,
                    shuffleSeed = nearbyTripShuffleSeed,
                    useDuration = useDuration,
                    durationHours = durationHours,
                    mainDestination = mainDestination,
                    endGoal = endGoal,
                    originOverride = nearbyTripOrigin
                )
            },
            onDismiss = { showNearbyTripsSheet = false }
        )
    }

    if (showRoadTripDetailsSheet) {
        val detailsOption = selectedRoundtripOption
        val detailsPlanned = detailsOption?.plannedRoute
        if (detailsOption != null && detailsPlanned != null) {
            RoadTripDetailsSheet(
                planned = detailsPlanned,
                option = detailsOption,
                distanceUnit = settings.distanceUnit,
                overlayPalette = overlayPalette,
                onSaveTrip = {
                    openSaveRouteDraft(
                        route = detailsOption.route,
                        roundtripPlanned = detailsPlanned
                    )
                },
                onStartNavigation = { startPreviewRouteNavigation(detailsOption.route) },
                onDismiss = { showRoadTripDetailsSheet = false }
            )
        }
    }

    saveRouteDraft?.let { draft ->
        val existingSavedId = remember(loadedSavedRouteId, draft.route.routeId, savedRoutes) {
            val candidateId = loadedSavedRouteId ?: draft.route.routeId
            savedRoutes.firstOrNull { !it.isDeleted && it.routeId == candidateId }?.routeId
        }
        SaveRouteSheetDialog(
            route = draft.route,
            initialName = draft.initialName,
            initialNote = draft.initialNote,
            existingSavedId = existingSavedId,
            distanceUnit = settings.distanceUnit,
            altitudeUnit = settings.altitudeUnit,
            onConfirmSave = { finalName, finalNote, overwriteExisting ->
                val routeIdOverride = when {
                    overwriteExisting && existingSavedId != null -> existingSavedId
                    existingSavedId != null && !overwriteExisting -> UUID.randomUUID().toString()
                    draft.route.routeId == RoutePuzzleEngine.USER_DEFINED_ROUTE_ID -> UUID.randomUUID().toString()
                    else -> null
                }
                val prepared = SavedRouteHelper.prepareRouteForSave(
                    route = draft.route,
                    name = finalName,
                    routeIdOverride = routeIdOverride,
                    fallbackWaypoints = previewTargetWaypoints
                )
                viewModel.savePlannedRoute(
                    route = prepared,
                    vehicleProfile = activeVehicle?.resolvedProfileType()?.code ?: "MOTO_ROAD",
                    note = finalNote
                )
                loadedSavedRouteId = prepared.routeId
                loadedSavedRouteNote = finalNote
                previewTargetName = prepared.name
                saveRouteDraft = null
                scope.launch {
                    snackbarHostState.showSnackbar(
                        appLang.pick(
                            "Saved route: ${prepared.name}",
                            "Uložená trasa: ${prepared.name}",
                            "บันทึกเส้นทางแล้ว: ${prepared.name}"
                        )
                    )
                }
            },
            onDismiss = { saveRouteDraft = null }
        )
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
            primaryLoadLabel = tr("Preview", "Náhľad", "ดูตัวอย่าง"),
            onLoadRoute = { entity ->
                val decoded = SavedRouteHelper.decodeSavedRoute(entity)
                clearPuzzleSession()
                roundtripJob?.cancel()
                bikeTypePreviewJob?.cancel()
                enrichPreviewJob?.cancel()
                isEnrichingPreview = false
                showEnrichPreviewSheet = false
                previewEnrichedPois = emptyList()
                activeRoundtripOptions = emptyList()
                roundtripScenicStopPois = emptyList()
                pendingPreviewStop = null
                selectedTarget = null
                showRoadTripDetailsSheet = false
                previewRoutes = listOf(decoded.route)
                selectedPreviewRouteId = decoded.route.routeId
                previewTargetWaypoints = decoded.route.waypoints
                previewTargetName = decoded.route.name
                loadedSavedRouteId = entity.routeId
                loadedSavedRouteNote = entity.note
                followUser = false
                userHasManuallyMovedMap = true
                fitPreviewRoutesCamera(
                    options = listOf(decoded.route),
                    fallbackPts = decoded.route.waypoints.map { it.latitude to it.longitude }
                )
                showSavedRoutesSheet = false
            },
            onNavigateRoute = { entity ->
                val decoded = SavedRouteHelper.decodeSavedRoute(entity)
                showSavedRoutesSheet = false
                startPreviewRouteNavigation(decoded.route)
            },
            onEditInPlanner = { entity ->
                showSavedRoutesSheet = false
                navController.navigate("planner?routeId=${Uri.encode(entity.routeId)}")
            },
            onNewPlan = {
                showSavedRoutesSheet = false
                navController.navigate("planner")
            },
            onSyncNow = { viewModel.triggerImmediateDriveSync() },
            onUpdateMeta = { routeId, newName, newNote ->
                viewModel.updatePlannedRouteMeta(routeId, newName, newNote)
                if (loadedSavedRouteId == routeId) {
                    previewTargetName = newName
                    loadedSavedRouteNote = newNote
                }
            },
            onDuplicateRoute = { entity ->
                viewModel.duplicatePlannedRoute(entity)
            },
            onDeleteRoute = { entity ->
                viewModel.deletePlannedRoute(entity.routeId)
                if (loadedSavedRouteId == entity.routeId) {
                    loadedSavedRouteId = null
                    loadedSavedRouteNote = ""
                }
            },
            onDismiss = { showSavedRoutesSheet = false }
        )
    }

    if (showPreferredRoadsSheet) {
        PreferredRoadsSheet(
            roads = preferredRoads,
            distanceUnit = settings.distanceUnit,
            onToggleRoad = { roadId, enabled ->
                viewModel.togglePreferredRoad(roadId, enabled)
                recomputePreferredPreviewIfNeeded()
            },
            onShowOnMap = { road ->
                showPreferredRoadsSheet = false
                followUser = false
                userHasManuallyMovedMap = true
                mapFocusLat = road.midLat
                mapFocusLon = road.midLon
                cameraCommand = MapCameraCommand(
                    id = System.nanoTime(),
                    flyToLat = road.midLat,
                    flyToLon = road.midLon,
                    flyToZoom = 14.5
                )
            },
            onDeleteRoad = { roadId ->
                viewModel.removePreferredRoad(roadId)
                recomputePreferredPreviewIfNeeded()
            },
            onClearAll = {
                viewModel.clearPreferredRoads()
                recomputePreferredPreviewIfNeeded()
            },
            onDismiss = { showPreferredRoadsSheet = false }
        )
    }

    // Dynamic Add Stop Dialog (Insert Next vs Optimal Detour)
    if (showAddStopDialog) {
        var stopName by remember { mutableStateOf("") }
        var stopLatText by remember { mutableStateOf(String.format(Locale.US, "%.5f", curLat + 0.015)) }
        var stopLonText by remember { mutableStateOf(String.format(Locale.US, "%.5f", curLon + 0.015)) }
        AlertDialog(
            onDismissRequest = { showAddStopDialog = false },
            containerColor = motoTheme.surface,
            title = { Text(trRes(R.string.nav_add_stop), color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = stopName,
                        onValueChange = { stopName = it },
                        label = { Text(tr("Stop Name", "Názov zastávky", "ชื่อจุดแวะพัก")) },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = stopLatText,
                        onValueChange = { stopLatText = it },
                        label = { Text(tr("Latitude", "Zemepisná šírka", "ละติจูด")) },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = stopLonText,
                        onValueChange = { stopLonText = it },
                        label = { Text(tr("Longitude", "Zemepisná dĺžka", "ลองจิจูด")) },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val lat = stopLatText.replace(',', '.').toDoubleOrNull() ?: return@OutlinedButton
                        val lon = stopLonText.replace(',', '.').toDoubleOrNull() ?: return@OutlinedButton
                        showAddStopDialog = false
                        scope.launch {
                            viewModel.navigationController.addStopWhileRiding(
                                stopName.ifBlank {
                                    appLang.pick("Via Stop", "Nová zastávka", "จุดแวะพัก")
                                },
                                lat, lon,
                                StopInsertStrategy.INSERT_NEXT, curLat, curLon
                            )
                        }
                    }) {
                        Text(trRes(R.string.nav_insert_next), fontSize = 11.sp)
                    }
                    Button(
                        onClick = {
                            val lat = stopLatText.replace(',', '.').toDoubleOrNull() ?: return@Button
                            val lon = stopLonText.replace(',', '.').toDoubleOrNull() ?: return@Button
                            showAddStopDialog = false
                            scope.launch {
                                viewModel.navigationController.addStopWhileRiding(
                                    stopName.ifBlank {
                                        appLang.pick("Detour Stop", "Zastávka obchádzky", "จุดแวะอ้อมเส้นทาง")
                                    },
                                    lat, lon,
                                    StopInsertStrategy.OPTIMAL_DETOUR, curLat, curLon
                                )
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = motoTheme.primary,
                            contentColor = motoTheme.onPrimary
                        )
                    ) {
                        Text(trRes(R.string.nav_optimal_detour), fontSize = 11.sp, color = motoTheme.onPrimary)
                    }
                }
            }
        )
    }

    // Dual-Layer Legal POI Sheet (Layer A: Free Zero-Key OSM/Overpass/Photon/OpenTripMap/Foursquare vs Layer B: Isolated Google Places List)
    if (showPoiSheet) {
        DualLayerPoiSheet(
            viewModel = viewModel,
            curLat = mapFocusLat,
            curLon = mapFocusLon,
            initialQuery = poiInitialQuery,
            onDismiss = { showPoiSheet = false },
            onPlotOsmPois = {
                osmMapPois = it
                searchResults = it
                showPoiResultsList = false
                lastPoiSearchFocus = mapFocusLat to mapFocusLon
            },
            onNavigateToPoi = { poi ->
                showPoiSheet = false
                previewRoutesToTarget(
                    SelectedMapTarget(
                        latitude = poi.latitude,
                        longitude = poi.longitude,
                        title = poi.formattedBilingualName(),
                        subtitle = poi.address.ifBlank { poi.category },
                        category = MapPinCategory.resolveForPoi(poi)
                    )
                )
            },
            onAddPoiStop = { poi, strategy ->
                showPoiSheet = false
                scope.launch {
                    if (navState.isNavigating) {
                        viewModel.navigationController.addStopWhileRiding(
                            poi.formattedBilingualName(), poi.latitude, poi.longitude, strategy, curLat, curLon
                        )
                    } else if (previewRoutes.isNotEmpty() && previewTargetWaypoints.size >= 2) {
                        insertPreviewViaStop(
                            stop = buildTargetFromPoi(poi),
                            strategy = strategy
                        )
                    } else {
                        previewRoutesToTarget(
                            SelectedMapTarget(
                                latitude = poi.latitude,
                                longitude = poi.longitude,
                                title = poi.formattedBilingualName(),
                                subtitle = poi.address.ifBlank { poi.category },
                                category = MapPinCategory.resolveForPoi(poi)
                            )
                        )
                    }
                }
            },
            onOpenGoogleMaps = { uriStr ->
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uriStr)))
                } catch (_: Exception) {}
            }
        )
    }

    if (showEnrichPreviewSheet && previewRoutes.isNotEmpty()) {
        val activeEnrichRoute = (if (puzzleModeEnabled) puzzleState?.composedRoute else null)
            ?: selectedPreviewRoute
            ?: previewRoutes.firstOrNull()
        val activeEnrichWaypoints = if (previewTargetWaypoints.size >= 2) {
            previewTargetWaypoints
        } else {
            activeEnrichRoute?.waypoints.orEmpty()
        }
        RouteEnrichSheetDialog(
            enrichedPois = previewEnrichedPois,
            isLoading = isEnrichingPreview,
            waypoints = activeEnrichWaypoints,
            distanceUnit = settings.distanceUnit,
            appLang = appLang,
            selectedCategories = previewEnrichCategories,
            onToggleCategory = { cat ->
                val next = if (cat in previewEnrichCategories) {
                    if (previewEnrichCategories.size <= 1) previewEnrichCategories
                    else previewEnrichCategories - cat
                } else {
                    previewEnrichCategories + cat
                }
                if (next != previewEnrichCategories) {
                    previewEnrichCategories = next
                    activeEnrichRoute?.let { runPreviewRouteEnrichment(it, next) }
                }
            },
            onTogglePoi = { item -> togglePreviewEnrichedPoi(item) },
            onFocusPoi = { item ->
                showEnrichPreviewSheet = false
                followUser = false
                userHasManuallyMovedMap = true
                mapFocusLat = item.poi.latitude
                mapFocusLon = item.poi.longitude
                cameraCommand = MapCameraCommand(
                    id = System.nanoTime(),
                    flyToLat = item.poi.latitude,
                    flyToLon = item.poi.longitude,
                    flyToZoom = 14.0
                )
            },
            onRefresh = {
                activeEnrichRoute?.let { runPreviewRouteEnrichment(it, previewEnrichCategories) }
            },
            onDismiss = { showEnrichPreviewSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MapSwitcherColorsOptionsSheet(
    viewModel: MainViewModel,
    activeSourceId: String,
    onDismiss: () -> Unit,
    onOpenDownloadMaps: () -> Unit,
    onOpenAutoPoiSheet: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val appLang = LocalAppLang.current
    val motoTheme = LocalMotoTheme.current
    val settings by viewModel.settingsSnapshot.collectAsState()
    val themeStyleMenu by viewModel.offlineMapManager.activeThemeStyleMenu.collectAsState()

    var activeTab by remember { mutableIntStateOf(0) } // 0 = Maps, 1 = Colors, 2 = Options
    var infoSource by remember { mutableStateOf<MapSourceOption?>(null) }
    var allSources by remember { mutableStateOf(viewModel.offlineMapManager.listAllMapSources()) }
    var customThemes by remember { mutableStateOf(viewModel.offlineMapManager.listCustomMapsforgeThemes()) }
    val activeMeta = remember(activeSourceId) {
        viewModel.offlineMapManager.readActiveMapsforgeMetadata(activeSourceId)
    }
    val disabledOverlays = remember(settings.mapsforgeDisabledOverlaysJson) {
        MapRenderOptions.parseDisabledOverlays(settings.mapsforgeDisabledOverlaysJson)
    }

    val importXmlThemeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = viewModel.offlineMapManager.importDocumentUri(uri)
                if (res.isSuccess) {
                    val entry = res.getOrThrow()
                    customThemes = viewModel.offlineMapManager.listCustomMapsforgeThemes()
                    if (entry.kind == "MAPSFORGE_THEME_XML") {
                        viewModel.updateSettings { it.mapsforgeRenderTheme = "CUSTOM:${entry.name}" }
                    }
                }
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = motoTheme.surface) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .fillMaxWidth()
                .heightIn(max = 520.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TabRow(selectedTabIndex = activeTab, containerColor = motoTheme.background, contentColor = motoTheme.primary) {
                Tab(selected = activeTab == 0, onClick = { activeTab = 0 }, text = { Text(trRes(R.string.maps_switcher_title), fontSize = 12.sp, maxLines = 1) })
                Tab(selected = activeTab == 1, onClick = { activeTab = 1 }, text = { Text(trRes(R.string.maps_colors_title), fontSize = 12.sp, maxLines = 1) })
                Tab(selected = activeTab == 2, onClick = { activeTab = 2 }, text = { Text(tr("Options", "Možnosti", "ตัวเลือก"), fontSize = 12.sp, maxLines = 1) })
            }

            Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (activeTab) {
                    // TAB 0: MAP SWITCHER
                    0 -> {
                        val offlineList = allSources.filter { it.isOffline }
                        val onlineList = allSources.filter { !it.isOffline }

                        if (offlineList.isNotEmpty()) {
                            Text(
                                tr("OFFLINE DOWNLOADED / IMPORTED MAPS", "OFFLINE STIAHNUTÉ / IMPORTOVANÉ MAPY", "แผนที่ออฟไลน์ที่ดาวน์โหลด / นำเข้า"),
                                color = ApexEmeraldGreen,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                            offlineList.forEach { src ->
                                val selected = activeSourceId == src.id
                                MapSourceRow(
                                    title = src.localizedTitle(appLang),
                                    subtitle = src.localizedSubtitle(appLang),
                                    selected = selected,
                                    isOffline = true,
                                    onClick = {
                                        viewModel.updateSettings { it.selectedMapSourceId = src.id }
                                    },
                                    onInfoClick = { infoSource = src }
                                )
                            }
                        }

                        Text(
                            tr("ONLINE FREE MAPS", "ONLINE BEZPLATNÉ MAPY", "แผนที่ออนไลน์ฟรี"),
                            color = motoTheme.secondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                        onlineList.forEach { src ->
                            val selected = activeSourceId == src.id
                            MapSourceRow(
                                title = src.localizedTitle(appLang),
                                subtitle = src.localizedSubtitle(appLang),
                                selected = selected,
                                isOffline = false,
                                onClick = {
                                    viewModel.updateSettings { it.selectedMapSourceId = src.id }
                                },
                                onInfoClick = { infoSource = src }
                            )
                        }

                        Button(
                            onClick = onOpenDownloadMaps,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = motoTheme.primary,
                                contentColor = motoTheme.onPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, tint = motoTheme.onPrimary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(trRes(R.string.maps_download_more), color = motoTheme.onPrimary, fontWeight = FontWeight.Bold)
                        }
                    }

                    // TAB 1: MAP COLORS (Live without moving camera!)
                    1 -> {
                        Text(tr("COLOR PRESETS", "FAREBNÉ PREDVOĽBY", "ชุดสีที่ตั้งไว้"), color = motoTheme.secondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MapColorPreset.entries.forEach { preset ->
                                val selected = settings.mapColorPreset.equals(preset.code, ignoreCase = true)
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        viewModel.updateSettings {
                                            it.mapColorPreset = preset.code
                                            if (preset != MapColorPreset.CUSTOM) {
                                                it.mapHueRotateDeg = preset.hueRotateDeg
                                                it.mapSaturation = preset.saturation
                                                it.mapContrast = preset.contrast
                                                it.mapBrightness = preset.brightness
                                            }
                                        }
                                    },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(parseHexColorSafe(preset.swatchHex))
                                                .border(1.dp, Color.White, CircleShape)
                                        )
                                    },
                                    label = { Text(preset.localizedLabel(appLang), fontSize = 11.sp) }
                                )
                            }
                        }

                        Text(tr("ROUTE LINE COLOR", "FARBA TRASY", "สีเส้นทาง"), color = motoTheme.secondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            MapColorConfig.ROUTE_COLOR_SWATCHES.forEach { (hex, _) ->
                                val selected = settings.routeLineColorHex.equals(hex, ignoreCase = true)
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(parseHexColorSafe(hex))
                                        .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else Color.Gray, CircleShape)
                                        .clickable {
                                            viewModel.updateSettings { it.routeLineColorHex = hex }
                                        }
                                )
                            }
                        }

                        Text(tr("FINE COLOR ADJUSTMENT", "JEMNÉ DOLADENIE FARIEB", "ปรับแต่งสีอย่างละเอียด"), color = Color.LightGray, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        ColorSliderRow(
                            label = tr("Hue Rotate", "Odtieň (Hue)", "หมุนโทนสี (Hue)"),
                            value = settings.mapHueRotateDeg,
                            range = -180f..180f,
                            valueLabel = "${settings.mapHueRotateDeg.toInt()}°",
                            onValueChange = { v ->
                                viewModel.updateSettings {
                                    it.mapColorPreset = MapColorPreset.CUSTOM.code
                                    it.mapHueRotateDeg = v
                                }
                            }
                        )
                        ColorSliderRow(
                            label = tr("Saturation", "Sýtosť", "ความอิ่มตัวของสี"),
                            value = settings.mapSaturation,
                            range = -1f..1f,
                            valueLabel = String.format(Locale.US, "%+.2f", settings.mapSaturation),
                            onValueChange = { v ->
                                viewModel.updateSettings {
                                    it.mapColorPreset = MapColorPreset.CUSTOM.code
                                    it.mapSaturation = v
                                }
                            }
                        )
                        ColorSliderRow(
                            label = tr("Contrast", "Kontrast", "คอนทราสต์"),
                            value = settings.mapContrast,
                            range = -0.5f..0.8f,
                            valueLabel = String.format(Locale.US, "%+.2f", settings.mapContrast),
                            onValueChange = { v ->
                                viewModel.updateSettings {
                                    it.mapColorPreset = MapColorPreset.CUSTOM.code
                                    it.mapContrast = v
                                }
                            }
                        )
                        ColorSliderRow(
                            label = tr("Brightness", "Jas", "ความสว่าง"),
                            value = settings.mapBrightness,
                            range = 0.3f..1.3f,
                            valueLabel = "${(settings.mapBrightness * 100).toInt()}%",
                            onValueChange = { v ->
                                viewModel.updateSettings {
                                    it.mapColorPreset = MapColorPreset.CUSTOM.code
                                    it.mapBrightness = v
                                }
                            }
                        )

                        OutlinedButton(
                            onClick = { viewModel.updateSettings { it.resetMapColors() } },
                            border = BorderStroke(1.dp, WarningGold),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = WarningGold, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(trRes(R.string.maps_reset_colors), color = WarningGold, fontWeight = FontWeight.Bold)
                        }
                    }

                    // TAB 2: OPTIONS (Map Language, Text Scale, Layer Toggles, Mapsforge Themes & XML Style Menu)
                    2 -> {
                        val discoveredLangs = activeMeta?.embeddedLanguages.orEmpty()
                        Text(
                            text = if (discoveredLangs.isNotEmpty()) {
                                tr(
                                    "MAP LABEL LANGUAGE (embedded in map: ${discoveredLangs.joinToString(", ").uppercase()})",
                                    "JAZYK POPISOV MAPY (v mape: ${discoveredLangs.joinToString(", ").uppercase()})",
                                    "ภาษาป้ายชื่อบนแผนที่ (ในแผนที่: ${discoveredLangs.joinToString(", ").uppercase()})"
                                )
                            } else {
                                tr("MAP LABEL LANGUAGE", "JAZYK POPISOV MAPY", "ภาษาป้ายชื่อบนแผนที่")
                            },
                            color = TelemetryIceCyan,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )

                        // Show embedded languages from active .map FIRST, then common languages
                        val localLabel = appLang.pick("Local", "Lokálny", "ภาษาท้องถิ่น")
                        val languageChips = remember(discoveredLangs, localLabel) {
                            val seen = linkedSetOf<String>()
                            val out = mutableListOf<Pair<String, String>>()
                            out.add("" to localLabel)
                            seen.add("")
                            discoveredLangs.forEach { code ->
                                if (seen.add(code)) out.add(code to code.uppercase(Locale.US))
                            }
                            MapRenderOptions.COMMON_LANGUAGES.forEach { (code, label) ->
                                if (seen.add(code)) out.add(code to label)
                            }
                            out
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            languageChips.forEach { (code, label) ->
                                FilterChip(
                                    selected = settings.mapLabelLanguage.equals(code, ignoreCase = true),
                                    onClick = { viewModel.updateSettings { it.mapLabelLanguage = code } },
                                    label = { Text(label, fontSize = 11.sp) }
                                )
                            }
                        }

                        // Text Scale slider (0.75x - 1.75x)
                        ColorSliderRow(
                            label = tr("Map Text Scale", "Veľkosť písma mapy", "ขนาดตัวอักษรบนแผนที่"),
                            value = settings.mapTextScale,
                            range = 0.75f..1.75f,
                            valueLabel = String.format(Locale.US, "%.2fx", settings.mapTextScale),
                            onValueChange = { v -> viewModel.updateSettings { it.mapTextScale = v } }
                        )

                        // Map Layer Visibility Toggles
                        Text(tr("MAP FEATURES", "PRVKY MAPY", "องค์ประกอบแผนที่"), color = motoTheme.secondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        OptionToggleRow(tr("3D / Footprint Buildings", "Budovy", "อาคาร 3 มิติ / โครงร่างอาคาร"), settings.showMapBuildings) { v ->
                            viewModel.updateSettings { it.showMapBuildings = v }
                        }
                        OptionToggleRow(tr("Map POIs & Amenities", "Body záujmu (POI)", "จุดสนใจ (POI) และสิ่งอำนวยความสะดวก"), settings.showMapPois) { v ->
                            viewModel.updateSettings { it.showMapPois = v }
                        }
                        OptionToggleRow(tr("Elevation Contours / Hillshade", "Vrstevnice / reliéf", "เส้นชั้นความสูง / เงาภูมิประเทศ"), settings.showMapContours) { v ->
                            viewModel.updateSettings { it.showMapContours = v }
                        }
                        OptionToggleRow(tr("Street & City Labels", "Názvy ulíc a miest", "ชื่อถนนและเมือง"), settings.showMapLabels) { v ->
                            viewModel.updateSettings { it.showMapLabels = v }
                        }
                        OptionToggleRow(
                            tr(
                                "Auto-zoom by speed during navigation",
                                "Automatický zoom podľa rýchlosti pri navigácii",
                                "ซูมอัตโนมัติตามความเร็วระหว่างนำทาง"
                            ),
                            settings.autoZoomBySpeed
                        ) { v ->
                            viewModel.updateSettings { it.autoZoomBySpeed = v }
                        }

                        HorizontalDivider(color = motoTheme.border)
                        OutlinedButton(
                            onClick = onOpenAutoPoiSheet,
                            border = BorderStroke(1.dp, motoTheme.secondary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Place, contentDescription = null, tint = motoTheme.secondary, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(trRes(R.string.nav_auto_poi_title), color = motoTheme.secondary, fontWeight = FontWeight.Bold)
                        }

                        // Mapsforge Render Theme Selector + Custom .xml Import
                        HorizontalDivider(color = motoTheme.border)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("OFFLINE .MAP RENDER THEME", "ŠTÝL OFFLINE .MAP", "ธีมแสดงผลแผนที่ออฟไลน์ .MAP"), color = motoTheme.primary, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                            TextButton(onClick = { importXmlThemeLauncher.launch(arrayOf("text/xml", "application/xml", "*/*")) }) {
                                Text(tr("+ Import .xml", "+ Import .xml", "+ นำเข้า .xml"), color = motoTheme.secondary, fontSize = 11.sp)
                            }
                        }
                        val builtInThemes = listOf(
                            "AUTO" to tr("Auto", "Auto", "อัตโนมัติ"),
                            "MOTORIDER" to "Motorider",
                            "MOTORIDER_DARK" to "Motorider Dark",
                            "DEFAULT" to "Default Topo",
                            "OSMARENDER" to "OSMARender"
                        ) + customThemes.map { "CUSTOM:${it.name}" to it.nameWithoutExtension }

                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            builtInThemes.forEach { (code, label) ->
                                FilterChip(
                                    selected = settings.mapsforgeRenderTheme.equals(code, ignoreCase = true),
                                    onClick = { viewModel.updateSettings { it.mapsforgeRenderTheme = code } },
                                    label = { Text(label, fontSize = 11.sp) }
                                )
                            }
                        }

                        // Dynamic XML Theme Style & Overlay Options (e.g. Elevate / Motorider categories)
                        themeStyleMenu?.let { menu ->
                            if (menu.styles.isNotEmpty()) {
                                Text(tr("THEME STYLE & OVERLAYS", "ŠTÝL A VRSTVY TÉMY", "สไตล์ธีมและเลเยอร์ซ้อนทับ"), color = ApexEmeraldGreen, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                val currentStyleId = settings.mapsforgeThemeStyleId.ifBlank { menu.defaultStyleId }
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    menu.styles.forEach { st ->
                                        FilterChip(
                                            selected = currentStyleId == st.id,
                                            onClick = { viewModel.updateSettings { it.mapsforgeThemeStyleId = st.id } },
                                            label = { Text(st.title, fontSize = 11.sp) }
                                        )
                                    }
                                }
                                val activeStyle = menu.styles.firstOrNull { it.id == currentStyleId } ?: menu.styles.first()
                                activeStyle.overlays.forEach { ov ->
                                    val enabled = ov.id !in disabledOverlays
                                    OptionToggleRow(ov.title, enabled) { checked ->
                                        val next = if (checked) disabledOverlays - ov.id else disabledOverlays + ov.id
                                        viewModel.updateSettings { it.setDisabledMapsforgeOverlays(next) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    infoSource?.let { src ->
        AlertDialog(
            containerColor = motoTheme.surface,
            onDismissRequest = { infoSource = null },
            title = {
                Text(
                    text = src.localizedTitle(appLang),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = trRes(R.string.maps_source_info_title),
                        color = motoTheme.secondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = src.attributionText,
                        color = Color.White,
                        fontSize = 13.sp
                    )
                    Text(
                        text = tr(
                            "Map engine: MapLibre Native",
                            "Mapový engine: MapLibre Native",
                            "เอนจินแผนที่: MapLibre Native"
                        ),
                        color = Color.LightGray,
                        fontSize = 11.sp
                    )
                    Text(
                        text = src.attributionUrl,
                        color = motoTheme.secondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(src.attributionUrl)))
                        }
                    }
                ) {
                    Text(trRes(R.string.maps_source_open_link), color = motoTheme.secondary, fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = {
                TextButton(onClick = { infoSource = null }) {
                    Text(trRes(R.string.action_close), color = motoTheme.primary, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutoShowPoiAndCacheSheet(
    viewModel: MainViewModel,
    mapFocusLat: Double,
    mapFocusLon: Double,
    mapVisibleRadiusMeters: Double,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appLang = LocalAppLang.current
    val motoTheme = LocalMotoTheme.current
    val settings by viewModel.settingsSnapshot.collectAsState()
    val bgDownloads by BackgroundDownloadService.summary.collectAsState()

    val enabledCodes = remember(settings.autoShowPoiCategoriesJson) {
        TelemetryPreferences.parseAutoShowPoiCategories(settings.autoShowPoiCategoriesJson)
    }
    var selectedDownloadCats by remember {
        mutableStateOf(
            setOf(
                OsmPoiCategory.FUEL,
                OsmPoiCategory.CAFE,
                OsmPoiCategory.RESTAURANT,
                OsmPoiCategory.VIEWPOINT
            )
        )
    }
    var downloadProgressText by remember { mutableStateOf<String?>(null) }
    var downloadBlockedOrError by remember { mutableStateOf(false) }
    var hadActiveBgDownload by remember { mutableStateOf(false) }
    var lastDownloadSummary by remember { mutableStateOf<PoiAreaDownloadSummary?>(null) }
    var cacheStats by remember {
        mutableStateOf(
            PoiDiskCacheStats(
                usedBytes = 0L,
                maxBytes = settings.poiCacheMaxMb.toLong() * 1024L * 1024L,
                tileCount = 0,
                cachedPoiCount = 0
            )
        )
    }
    var perCategoryStats by remember { mutableStateOf<List<PoiCategoryCacheStat>>(emptyList()) }

    suspend fun refreshCacheStats() {
        val updated = withContext(Dispatchers.IO) {
            viewModel.osmFreeSearchClient.getDiskCacheStats()
        }
        val cats = withContext(Dispatchers.IO) {
            viewModel.osmFreeSearchClient.getPerCategoryCacheStats()
        }
        cacheStats = updated
        perCategoryStats = cats
    }

    LaunchedEffect(Unit) {
        refreshCacheStats()
    }

    LaunchedEffect(bgDownloads.activeCount, bgDownloads.lastMessage) {
        if (bgDownloads.activeCount > 0) {
            hadActiveBgDownload = true
            downloadBlockedOrError = false
            if (bgDownloads.statusText.isNotBlank()) {
                downloadProgressText = bgDownloads.statusText
            }
        } else {
            refreshCacheStats()
            if (hadActiveBgDownload && bgDownloads.lastMessage.isNotBlank()) {
                hadActiveBgDownload = false
                downloadProgressText = bgDownloads.lastMessage
            }
        }
    }

    fun updateCacheLimitMb(mb: Int) {
        val clamped = mb.coerceIn(TelemetryPreferences.MIN_POI_CACHE_MB, TelemetryPreferences.MAX_POI_CACHE_MB)
        viewModel.updateSettings { it.poiCacheMaxMb = clamped }
        scope.launch {
            withContext(Dispatchers.IO) {
                viewModel.osmFreeSearchClient.setMaxCacheSizeMb(clamped)
            }
            refreshCacheStats()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = motoTheme.surface) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = trRes(R.string.nav_auto_poi_title),
                    color = Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 17.sp
                )
                Text(
                    text = trRes(R.string.nav_auto_poi_subtitle),
                    color = Color.LightGray,
                    fontSize = 12.sp
                )
                Surface(
                    color = motoTheme.secondary.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, motoTheme.secondary.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = trRes(R.string.nav_auto_poi_cached_hint),
                        color = motoTheme.secondary,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            // Auto-Show Nearby Categories list
            Text(
                text = tr(
                    "AUTO-SHOW NEARBY CATEGORIES",
                    "AUTOMATICKY ZOBRAZIŤ KATEGÓRIE",
                    "แสดงหมวดหมู่ใกล้เคียงอัตโนมัติ"
                ),
                color = motoTheme.secondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OsmPoiCategory.entries.forEach { cat ->
                    val checked = cat.code in enabledCodes
                    val pinCat = MapPinCategory.fromOsmCategory(cat)
                    val catColor = parseHexColorSafe(pinCat.badgeColorHex)
                    val onToggle: (Boolean) -> Unit = { enable ->
                        val next = if (enable) enabledCodes + cat.code else enabledCodes - cat.code
                        viewModel.updateSettings { it.setAutoShowPoiCategories(next) }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (checked) catColor.copy(alpha = 0.12f) else motoTheme.surfaceElevated.copy(alpha = 0.5f))
                            .clickable { onToggle(!checked) }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                color = catColor.copy(alpha = 0.22f),
                                border = BorderStroke(1.dp, catColor),
                                shape = CircleShape,
                                modifier = Modifier.size(28.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = pinCat.composeIcon(),
                                        contentDescription = null,
                                        tint = catColor,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Text(
                                text = cat.localizedLabel(appLang),
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = if (checked) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                        Switch(checked = checked, onCheckedChange = onToggle)
                    }
                }
            }

            // Nearby Radius chips
            Text(
                text = trRes(R.string.nav_auto_poi_radius).uppercase(Locale.US),
                color = motoTheme.secondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    2_000 to "2 km",
                    5_000 to "5 km",
                    10_000 to "10 km",
                    20_000 to "20 km"
                ).forEach { (radiusM, label) ->
                    FilterChip(
                        selected = settings.autoShowPoiRadiusMeters == radiusM,
                        onClick = { viewModel.updateSettings { it.autoShowPoiRadiusMeters = radiusM } },
                        label = { Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    )
                }
            }

            HorizontalDivider(color = motoTheme.border)

            // Download POIs in Current Map Area to Cache
            Text(
                text = tr(
                    "DOWNLOAD POIS IN CURRENT MAP AREA TO CACHE",
                    "STIAHNUŤ POI AKTUÁLNEJ OBLASTI DO CACHE",
                    "ดาวน์โหลด POI ในพื้นที่แผนที่ปัจจุบันลงแคช"
                ),
                color = ApexEmeraldGreen,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OsmPoiCategory.entries.forEach { cat ->
                    val selected = cat in selectedDownloadCats
                    val pinCat = MapPinCategory.fromOsmCategory(cat)
                    val catColor = parseHexColorSafe(pinCat.badgeColorHex)
                    FilterChip(
                        selected = selected,
                        onClick = {
                            selectedDownloadCats = if (selected) {
                                selectedDownloadCats - cat
                            } else {
                                selectedDownloadCats + cat
                            }
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = pinCat.composeIcon(),
                                contentDescription = null,
                                tint = catColor,
                                modifier = Modifier.size(14.dp)
                            )
                        },
                        label = { Text(cat.localizedLabel(appLang), fontSize = 11.sp) }
                    )
                }
            }

            val poiRadiusKm = settings.poiOfflineDownloadRadiusKm
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = trRes(R.string.nav_offline_poi_distance).uppercase(Locale.US),
                    color = motoTheme.primary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$poiRadiusKm km",
                    color = motoTheme.secondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(5, 10, 25, 50, 100, 200).forEach { km ->
                    FilterChip(
                        selected = poiRadiusKm == km,
                        onClick = { viewModel.updateSettings { it.poiOfflineDownloadRadiusKm = km } },
                        label = { Text("$km km", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    )
                }
            }
            Text(
                text = trRes(R.string.nav_offline_poi_sources_hint),
                color = Color.LightGray,
                fontSize = 10.sp
            )

            val isBgDownloading = bgDownloads.activeCount > 0
            if (isBgDownloading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = ApexEmeraldGreen
                )
            }
            downloadProgressText?.let { status ->
                Text(
                    text = status,
                    color = if (downloadBlockedOrError) RedlineCrimson else TelemetryIceCyan,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            lastDownloadSummary?.let { summary ->
                val sourcesText = summary.sourcesUsed.joinToString(", ")
                    .ifBlank { tr("Local cache", "Lokálna cache", "แคชในเครื่อง") }
                Surface(
                    color = ApexEmeraldGreen.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, ApexEmeraldGreen.copy(alpha = 0.55f)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = tr(
                                "${summary.totalPoisCached} unique POIs • ${summary.duplicatesRemovedCount} duplicates removed",
                                "${summary.totalPoisCached} unikátnych POI • ${summary.duplicatesRemovedCount} odstránených duplicít",
                                "พบ ${summary.totalPoisCached} POI ไม่ซ้ำ • ลบรายการซ้ำ ${summary.duplicatesRemovedCount} รายการ"
                            ),
                            color = ApexEmeraldGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = tr("Sources: $sourcesText", "Zdroje: $sourcesText", "แหล่งข้อมูล: $sourcesText"),
                            color = TelemetryIceCyan,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            val areaRadiusKm = poiRadiusKm
            val areaRadiusMeters = areaRadiusKm * 1000
            Button(
                onClick = {
                    if (isBgDownloading) return@Button
                    downloadBlockedOrError = false
                    lastDownloadSummary = null
                    viewModel.osmFreeSearchClient.offlinePoiProvider = viewModel.offlineMapManager.offlinePoiProvider
                    val dlTitle = appLang.pick(
                        "Map Area POIs ($areaRadiusKm km)",
                        "POI oblasti ($areaRadiusKm km)",
                        "POI พื้นที่แผนที่ ($areaRadiusKm กม.)"
                    )
                    val cats = selectedDownloadCats.toList()
                    val started = BackgroundDownloadService.enqueue(
                        context = context,
                        taskId = "nav_area_pois",
                        title = dlTitle
                    ) { updateProgress ->
                        val res = viewModel.osmFreeSearchClient.downloadPoisForMapArea(
                            centerLat = mapFocusLat,
                            centerLon = mapFocusLon,
                            radiusMeters = areaRadiusMeters,
                            categories = cats,
                            onProgress = { _, statusText ->
                                updateProgress(0.5f, statusText)
                            }
                        )
                        if (res.isFailure) {
                            throw res.exceptionOrNull() ?: IllegalStateException(
                                appLang.pick("Download failed", "Sťahovanie zlyhalo", "ดาวน์โหลดไม่สำเร็จ")
                            )
                        }
                        val summary = res.getOrThrow()
                        val sourcesText = summary.sourcesUsed.joinToString(", ")
                            .ifBlank { appLang.pick("Local cache", "Lokálna cache", "แคชในเครื่อง") }
                        val doneMsg = appLang.pick(
                            "${summary.totalPoisCached} unique POIs • ${summary.duplicatesRemovedCount} duplicates removed • $sourcesText",
                            "${summary.totalPoisCached} unikátnych POI • ${summary.duplicatesRemovedCount} odstránených duplicít • $sourcesText",
                            "พบ ${summary.totalPoisCached} POI ไม่ซ้ำ • ลบรายการซ้ำ ${summary.duplicatesRemovedCount} รายการ • $sourcesText"
                        )
                        withContext(Dispatchers.Main) {
                            lastDownloadSummary = summary
                            downloadProgressText = doneMsg
                        }
                        updateProgress(1f, doneMsg)
                    }
                    if (!started) {
                        downloadBlockedOrError = true
                        downloadProgressText = BackgroundDownloadService.summary.value.lastMessage.ifBlank {
                            localizedNetworkBlockMessage(NetworkPolicyGuard.checkDownloadAllowed(context), appLang)
                        }
                    } else {
                        downloadProgressText = appLang.pick(
                            "Downloading POIs ($areaRadiusKm km radius)...",
                            "Sťahujem POI (okruh $areaRadiusKm km)...",
                            "กำลังดาวน์โหลด POI (รัศมี $areaRadiusKm กม.)..."
                        )
                    }
                },
                enabled = !isBgDownloading && selectedDownloadCats.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.DownloadForOffline, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = tr(
                        "Download Map Area POIs ($areaRadiusKm km)",
                        "Stiahnuť POI oblasti ($areaRadiusKm km)",
                        "ดาวน์โหลด POI พื้นที่แผนที่ ($areaRadiusKm กม.)"
                    ),
                    color = Color.Black,
                    fontWeight = FontWeight.Black,
                    fontSize = 12.sp
                )
            }

            HorizontalDivider(color = motoTheme.border)

            // POI Cache Size Limit (max 4 GB)
            Text(
                text = tr(
                    "POI CACHE SIZE LIMIT (MAX 4 GB)",
                    "LIMIT VEĽKOSTI POI CACHE (MAX 4 GB)",
                    "จำกัดขนาดแคช POI (สูงสุด 4 GB)"
                ),
                color = motoTheme.primary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
            val usedMb = cacheStats.usedBytes / (1024.0 * 1024.0)
            val maxMb = settings.poiCacheMaxMb
            Text(
                text = String.format(
                    Locale.US,
                    tr(
                        "Used %.1f MB / Max %d MB • %d tiles • %d POIs",
                        "Využité %.1f MB / Max %d MB • %d dlaždíc • %d POI",
                        "ใช้แล้ว %.1f MB / สูงสุด %d MB • %d ไทล์ • %d POI"
                    ),
                    usedMb,
                    maxMb,
                    cacheStats.tileCount,
                    cacheStats.cachedPoiCount
                ),
                color = motoTheme.secondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )

            if (perCategoryStats.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    perCategoryStats.forEach { stat ->
                        val pinCat = MapPinCategory.fromOsmCategory(stat.category)
                        val catColor = parseHexColorSafe(pinCat.badgeColorHex)
                        val sizeStr = if (stat.approxBytes >= 1024L * 1024L) {
                            String.format(Locale.US, "%.1f MB", stat.approxBytes / (1024.0 * 1024.0))
                        } else {
                            "${stat.approxBytes / 1024L} KB"
                        }
                        Surface(
                            color = motoTheme.surfaceElevated,
                            border = BorderStroke(1.dp, motoTheme.border),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = pinCat.composeIcon(),
                                        contentDescription = null,
                                        tint = catColor,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column {
                                        Text(
                                            text = stat.category.localizedLabel(appLang),
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "${stat.poiCount} POIs • $sizeStr",
                                            color = motoTheme.secondary,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                viewModel.osmFreeSearchClient.clearCategoryFromDiskCache(stat.category)
                                            }
                                            refreshCacheStats()
                                        }
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = tr("Delete category", "Vymazať kategóriu", "ลบหมวดหมู่"),
                                        tint = RedlineCrimson,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    64 to "64 MB",
                    256 to "256 MB",
                    512 to "512 MB",
                    1024 to "1 GB",
                    2048 to "2 GB",
                    4096 to "4 GB"
                ).forEach { (presetMb, label) ->
                    FilterChip(
                        selected = settings.poiCacheMaxMb == presetMb,
                        onClick = { updateCacheLimitMb(presetMb) },
                        label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    )
                }
            }

            ColorSliderRow(
                label = tr("Max Cache Size", "Maximálna veľkosť cache", "ขนาดแคชสูงสุด"),
                value = settings.poiCacheMaxMb.toFloat(),
                range = 16f..4096f,
                valueLabel = if (settings.poiCacheMaxMb >= 1024) {
                    String.format(Locale.US, "%.2f GB (%d MB)", settings.poiCacheMaxMb / 1024.0, settings.poiCacheMaxMb)
                } else {
                    "${settings.poiCacheMaxMb} MB"
                },
                onValueChange = { v ->
                    updateCacheLimitMb(v.roundToInt())
                }
            )

            OutlinedButton(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            viewModel.osmFreeSearchClient.clearDiskCache()
                        }
                        refreshCacheStats()
                        downloadBlockedOrError = false
                        downloadProgressText = appLang.pick("POI cache cleared", "POI cache vymazaná", "ล้างแคช POI แล้ว")
                    }
                },
                border = BorderStroke(1.dp, RedlineCrimson),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = RedlineCrimson, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(tr("Clear Cache", "Vymazať cache", "ล้างแคช"), color = RedlineCrimson, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun MapSourceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    isOffline: Boolean,
    onClick: () -> Unit,
    onInfoClick: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    Surface(
        color = if (selected) ApexEmeraldGreen.copy(alpha = 0.16f) else motoTheme.surfaceElevated,
        border = BorderStroke(1.dp, if (selected) ApexEmeraldGreen else motoTheme.border),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = if (isOffline) Icons.Default.DownloadForOffline else Icons.Default.Public,
                        contentDescription = null,
                        tint = if (isOffline) ApexEmeraldGreen else motoTheme.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                Text(subtitle, color = Color.Gray, fontSize = 10.sp)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = onInfoClick,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = trRes(R.string.maps_source_info_title),
                        tint = motoTheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (selected) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = ApexEmeraldGreen, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun ColorSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueLabel: String,
    onValueChange: (Float) -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = Color.White, fontSize = 12.sp)
            Text(valueLabel, color = motoTheme.secondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = motoTheme.primary, activeTrackColor = motoTheme.primary)
        )
    }
}

@Composable
private fun OptionToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PinCategoryPickerRow(
    selectedCategory: MapPinCategory,
    appLang: AppLang,
    overlayPalette: MapOverlayPalette,
    onSelectCategory: (MapPinCategory) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = trRes(R.string.nav_point_icon),
            color = overlayPalette.textMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold
        )
        MapPinCategory.PLANNER_PICKABLE.forEach { cat ->
            val isSelected = selectedCategory == cat
            val catColor = parseHexColorSafe(cat.badgeColorHex)
            Surface(
                onClick = { onSelectCategory(cat) },
                color = if (isSelected) catColor else overlayPalette.chipInactiveBg,
                border = BorderStroke(1.dp, if (isSelected) catColor else overlayPalette.chipBorder),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = cat.composeIcon(),
                        contentDescription = cat.localizedLabel(appLang),
                        tint = if (isSelected) Color.White else catColor,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = cat.localizedLabel(appLang),
                        color = if (isSelected) Color.White else overlayPalette.textPrimary,
                        fontSize = 10.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

private fun formatPreviewDuration(durationSeconds: Long): String {
    val totalMin = (durationSeconds / 60L).coerceAtLeast(1L)
    return if (totalMin >= 60L) {
        val hours = totalMin / 60L
        val mins = totalMin % 60L
        if (mins > 0L) "${hours}h ${mins}m" else "${hours}h"
    } else {
        "$totalMin min"
    }
}

private fun formatMinutesCompact(totalMinutes: Int): String {
    val safeMin = totalMinutes.coerceAtLeast(1)
    return if (safeMin >= 60) {
        val hours = safeMin / 60
        val mins = safeMin % 60
        if (mins > 0) "${hours}h ${mins}m" else "${hours}h"
    } else {
        "$safeMin min"
    }
}

private fun formatDurationHoursLabel(hours: Float): String {
    val totalMin = (hours * 60f).roundToInt().coerceAtLeast(30)
    return formatMinutesCompact(totalMin)
}

private fun routeStopCategoryToPinCategory(cat: RouteStopCategory): MapPinCategory = when (cat) {
    RouteStopCategory.VIEWPOINT -> MapPinCategory.VIEWPOINT
    RouteStopCategory.TEMPLE -> MapPinCategory.SIGHTS
    RouteStopCategory.CAFE -> MapPinCategory.CAFE
    RouteStopCategory.FOOD -> MapPinCategory.RESTAURANT
    RouteStopCategory.FUEL -> MapPinCategory.FUEL
    RouteStopCategory.DESTINATION -> MapPinCategory.FAVORITE
    RouteStopCategory.REST_AREA -> MapPinCategory.PARKING
}

private fun buildRoundtripStopPois(option: RoundtripOption, appLang: AppLang): List<PoiResultItem> {
    val planned = option.plannedRoute ?: return option.scenicStops
    return planned.stops.map { stop ->
        val pinCat = routeStopCategoryToPinCategory(stop.category)
        val breakText = if (stop.suggestedBreakMin > 0) {
            appLang.pick(
                "${stop.suggestedBreakMin} min break",
                "${stop.suggestedBreakMin} min prestávka",
                "พัก ${stop.suggestedBreakMin} นาที"
            )
        } else null
        val summary = listOfNotNull(
            stop.reason.takeIf { it.isNotBlank() },
            breakText
        ).joinToString(" • ")
        val kmText = String.format(Locale.US, "km %.1f", stop.distanceFromStartKm)
        val fullAddress = listOfNotNull(
            kmText,
            summary.takeIf { it.isNotBlank() }
        ).joinToString(" • ")
        PoiResultItem(
            id = "rt_stop_${stop.id}",
            name = stop.name,
            category = pinCat.name,
            address = fullAddress,
            latitude = stop.lat,
            longitude = stop.lng,
            source = PoiLayerSource.OSM_CORRIDOR,
            distanceMeters = stop.distanceFromStartKm * 1000.0,
            description = summary.ifBlank { stop.reason }
        )
    }
}

@Composable
private fun BoxScope.RouteOptionsPreviewCard(
    previewRoutes: List<ComputedRoute>,
    selectedPreviewRouteId: String?,
    distanceUnit: DistanceUnit,
    appLang: AppLang,
    isLandscape: Boolean,
    overlayPalette: MapOverlayPalette,
    activeBikeTypes: Set<MotorbikeType>,
    isCarProfile: Boolean,
    avoidBorderCrossings: Boolean,
    viaStopCount: Int,
    loadingExtraStyleCode: String?,
    activeRoundtripOptions: List<RoundtripOption> = emptyList(),
    isGeneratingRoundtrips: Boolean = false,
    puzzleModeEnabled: Boolean = false,
    puzzlePiecesCount: Int = 0,
    puzzleComposedRoute: ComputedRoute? = null,
    enrichedPoisCount: Int = 0,
    isEnrichingPreview: Boolean = false,
    onOpenEnrichPreview: () -> Unit = {},
    onTogglePuzzleMode: () -> Unit = {},
    onUndoPuzzlePiece: () -> Unit = {},
    onResetPuzzle: () -> Unit = {},
    onShuffleRoundtrips: () -> Unit = {},
    onOpenRoadTripDetails: () -> Unit = {},
    onSelectRoute: (String) -> Unit,
    onToggleBikeTypes: (Set<MotorbikeType>) -> Unit,
    onToggleAvoidBorders: (Boolean) -> Unit,
    onSelectStyle: (RoutePreviewStyle) -> Unit,
    onSaveRoute: (ComputedRoute) -> Unit = {},
    onStartNavigation: (ComputedRoute) -> Unit,
    onDismiss: () -> Unit
) {
    var showBikeTypeFilter by remember { mutableStateOf(false) }
    val selectedOption = previewRoutes.firstOrNull { it.routeId == selectedPreviewRouteId } ?: previewRoutes.first()
    val activeOption = if (puzzleModeEnabled) puzzleComposedRoute ?: selectedOption else selectedOption
    val selectedPlanned = activeRoundtripOptions
        .firstOrNull { it.route.routeId == selectedOption.routeId }
        ?.plannedRoute
    val visibleStyles = RoutePlannerEngine.stylesForMotorbikeTypes(activeBikeTypes, isCarProfile)
    val isRefreshingBikeTypes = loadingExtraStyleCode == "__BIKE_TYPE_REFRESH__"
    val minDistM = previewRoutes.minOfOrNull { it.distanceMeters } ?: 0.0
    val bikeSummaryLabel = remember(activeBikeTypes, appLang, showBikeTypeFilter) {
        val primary = activeBikeTypes.firstOrNull()?.localizedLabel(appLang)?.substringBefore(" / ")
            ?: appLang.pick("Road", "Moto", "ทางเรียบ")
        val extra = if (activeBikeTypes.size > 1) "+${activeBikeTypes.size - 1}" else ""
        val arrow = if (showBikeTypeFilter) "▴" else "▾"
        "$primary$extra $arrow"
    }

    Surface(
        color = overlayPalette.surface,
        border = BorderStroke(1.5.dp, overlayPalette.accentEmerald),
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 10.dp,
        modifier = if (isLandscape) {
            Modifier
                .align(Alignment.CenterStart)
                .padding(8.dp)
                .fillMaxWidth(0.36f)
                .widthIn(min = 250.dp, max = 330.dp)
                .fillMaxHeight()
        } else {
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp)
        }
    ) {
        Column(
            modifier = (if (isLandscape) Modifier.fillMaxSize() else Modifier)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Row 1: Compact Header (~28 dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 26.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = activeOption.name.ifBlank { trRes(R.string.nav_route_options) },
                        color = overlayPalette.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        color = overlayPalette.accentCyan.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, overlayPalette.accentCyan.copy(alpha = 0.55f)),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "${previewRoutes.size}",
                            color = overlayPalette.accentCyan,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                    if (viaStopCount > 0) {
                        Surface(
                            color = overlayPalette.accentAmber.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, overlayPalette.accentAmber.copy(alpha = 0.65f)),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = tr("+$viaStopCount via", "+$viaStopCount prejazd.", "+$viaStopCount จุดแวะ"),
                                color = overlayPalette.accentAmber,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                    if (!isCarProfile) {
                        Surface(
                            onClick = { showBikeTypeFilter = !showBikeTypeFilter },
                            color = if (showBikeTypeFilter) overlayPalette.accentCyan.copy(alpha = 0.18f) else overlayPalette.surfaceElevated,
                            border = BorderStroke(1.dp, if (showBikeTypeFilter) overlayPalette.accentCyan else overlayPalette.border),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.height(22.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.TwoWheeler,
                                    contentDescription = null,
                                    tint = overlayPalette.accentCyan,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = bikeSummaryLabel,
                                    color = overlayPalette.textPrimary,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    if (isRefreshingBikeTypes) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.5.dp,
                            color = overlayPalette.accentCyan
                        )
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = tr("Close", "Zavrieť", "ปิด"),
                        tint = overlayPalette.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Collapsible Motorbike Type Pills (0 dp when collapsed)
            if (showBikeTypeFilter && !isCarProfile) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MotorbikeType.entries.forEach { motoType ->
                        val selected = motoType in activeBikeTypes
                        Surface(
                            onClick = {
                                val next = if (selected) {
                                    if (activeBikeTypes.size > 1) activeBikeTypes - motoType else activeBikeTypes
                                } else {
                                    activeBikeTypes + motoType
                                }
                                if (next != activeBikeTypes) {
                                    onToggleBikeTypes(next)
                                }
                            },
                            color = if (selected) overlayPalette.accentCyan.copy(alpha = 0.16f) else overlayPalette.surfaceElevated,
                            border = BorderStroke(1.dp, if (selected) overlayPalette.accentCyan else overlayPalette.border),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.height(24.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = motoType.localizedLabel(appLang),
                                    color = if (selected) overlayPalette.accentCyan else overlayPalette.textSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // Row 2: Style Quick-Strip & Border Filter (~24 dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (activeRoundtripOptions.isNotEmpty()) {
                    val tripsTeal = Color(0xFF00BFA5)
                    Surface(
                        onClick = onShuffleRoundtrips,
                        enabled = !isGeneratingRoundtrips,
                        color = tripsTeal.copy(alpha = 0.22f),
                        border = BorderStroke(1.25.dp, tripsTeal),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.height(24.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (isGeneratingRoundtrips) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(10.dp),
                                    strokeWidth = 1.5.dp,
                                    color = tripsTeal
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Shuffle,
                                    contentDescription = null,
                                    tint = tripsTeal,
                                    modifier = Modifier.size(11.dp)
                                )
                            }
                            Text(
                                text = trRes(R.string.nav_roundtrip_shuffle),
                                color = tripsTeal,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                }
                Surface(
                    onClick = { onToggleAvoidBorders(!avoidBorderCrossings) },
                    enabled = !isRefreshingBikeTypes,
                    color = if (avoidBorderCrossings) overlayPalette.accentAmber.copy(alpha = 0.16f) else overlayPalette.surfaceElevated,
                    border = BorderStroke(
                        width = if (avoidBorderCrossings) 1.25.dp else 1.dp,
                        color = if (avoidBorderCrossings) overlayPalette.accentAmber else overlayPalette.border
                    ),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.height(24.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PublicOff,
                            contentDescription = null,
                            tint = if (avoidBorderCrossings) overlayPalette.accentAmber else overlayPalette.textSecondary,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = trRes(R.string.nav_border_avoid_enabled),
                            color = if (avoidBorderCrossings) overlayPalette.accentAmber else overlayPalette.textSecondary,
                            fontSize = 10.sp,
                            fontWeight = if (avoidBorderCrossings) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
                if (previewRoutes.size >= 2) {
                    val puzzleTint = if (overlayPalette.isDayMap) Color(0xFF9333EA) else Color(0xFFE040FB)
                    Surface(
                        onClick = onTogglePuzzleMode,
                        color = if (puzzleModeEnabled) puzzleTint.copy(alpha = 0.22f) else overlayPalette.surfaceElevated,
                        border = BorderStroke(
                            width = if (puzzleModeEnabled) 1.25.dp else 1.dp,
                            color = if (puzzleModeEnabled) puzzleTint else overlayPalette.border
                        ),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.height(24.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Extension,
                                contentDescription = null,
                                tint = if (puzzleModeEnabled) puzzleTint else overlayPalette.textSecondary,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = tr("User Defined", "Vlastná (Puzzle)", "กำหนดเอง"),
                                color = if (puzzleModeEnabled) puzzleTint else overlayPalette.textSecondary,
                                fontSize = 10.sp,
                                fontWeight = if (puzzleModeEnabled) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1
                            )
                        }
                    }
                }
                val enrichActive = enrichedPoisCount > 0 || isEnrichingPreview
                val enrichTint = overlayPalette.accentCyan
                Surface(
                    onClick = onOpenEnrichPreview,
                    color = if (enrichActive) enrichTint.copy(alpha = 0.18f) else overlayPalette.surfaceElevated,
                    border = BorderStroke(
                        width = if (enrichActive) 1.25.dp else 1.dp,
                        color = if (enrichActive) enrichTint else overlayPalette.border
                    ),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.height(24.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isEnrichingPreview) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(10.dp),
                                strokeWidth = 1.5.dp,
                                color = enrichTint
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = if (enrichActive) enrichTint else overlayPalette.textSecondary,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                        Text(
                            text = tr("Enrich", "Obohatiť", "เพิ่มจุดแวะ"),
                            color = if (enrichActive) enrichTint else overlayPalette.textSecondary,
                            fontSize = 10.sp,
                            fontWeight = if (enrichActive) FontWeight.Bold else FontWeight.SemiBold,
                            maxLines = 1
                        )
                        if (enrichedPoisCount > 0) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .background(enrichTint, CircleShape)
                                    .padding(horizontal = 4.dp, vertical = 0.5.dp)
                            ) {
                                Text(
                                    text = enrichedPoisCount.toString(),
                                    color = Color.Black,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                visibleStyles.forEach { style ->
                    val existing = previewRoutes.firstOrNull { it.styleCode.equals(style.code, ignoreCase = true) }
                    val isSelectedStyle = selectedOption.styleCode.equals(style.code, ignoreCase = true)
                    val isLoadingStyle = loadingExtraStyleCode == style.code
                    val chipLabel = style.localizedLabel(appLang)
                    Surface(
                        onClick = { onSelectStyle(style) },
                        enabled = !isLoadingStyle,
                        color = when {
                            isSelectedStyle -> overlayPalette.accentEmerald.copy(alpha = 0.16f)
                            existing != null -> overlayPalette.surfaceElevated
                            else -> overlayPalette.chipInactiveBg
                        },
                        border = BorderStroke(
                            width = if (isSelectedStyle) 1.25.dp else 1.dp,
                            color = when {
                                isSelectedStyle -> overlayPalette.accentEmerald
                                existing != null -> overlayPalette.accentCyan.copy(alpha = 0.5f)
                                else -> overlayPalette.border
                            }
                        ),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.height(24.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (isLoadingStyle) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(10.dp),
                                    strokeWidth = 1.5.dp,
                                    color = overlayPalette.accentCyan
                                )
                            }
                            Text(
                                text = chipLabel,
                                color = when {
                                    isSelectedStyle -> overlayPalette.accentEmerald
                                    existing != null -> overlayPalette.textPrimary
                                    else -> overlayPalette.textSecondary
                                },
                                fontSize = 10.sp,
                                fontWeight = if (isSelectedStyle || existing != null) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            if (puzzleModeEnabled && puzzleComposedRoute != null) {
                val puzzleTint = if (overlayPalette.isDayMap) Color(0xFF9333EA) else Color(0xFFE040FB)
                val composedDist = PoiResultItem.formatMetersCompact(puzzleComposedRoute.distanceMeters, distanceUnit)
                val composedDur = formatPreviewDuration(puzzleComposedRoute.durationSeconds)
                Surface(
                    color = puzzleTint.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, puzzleTint.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Extension,
                                    contentDescription = null,
                                    tint = puzzleTint,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "%s: %d • %s • %s",
                                        tr("Pieces", "Úseky", "ชิ้นส่วน"),
                                        puzzlePiecesCount,
                                        composedDist,
                                        composedDur
                                    ),
                                    color = overlayPalette.textPrimary,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    onClick = onUndoPuzzlePiece,
                                    enabled = puzzlePiecesCount > 0,
                                    color = overlayPalette.surfaceElevated,
                                    border = BorderStroke(1.dp, if (puzzlePiecesCount > 0) puzzleTint.copy(alpha = 0.7f) else overlayPalette.border),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Undo,
                                            contentDescription = tr("Undo", "Späť", "เลิกทำ"),
                                            tint = if (puzzlePiecesCount > 0) puzzleTint else overlayPalette.textMuted,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Text(
                                            text = tr("Undo", "Späť", "เลิกทำ"),
                                            color = if (puzzlePiecesCount > 0) puzzleTint else overlayPalette.textMuted,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Surface(
                                    onClick = onResetPuzzle,
                                    enabled = puzzlePiecesCount > 0,
                                    color = overlayPalette.surfaceElevated,
                                    border = BorderStroke(1.dp, if (puzzlePiecesCount > 0) overlayPalette.accentAmber.copy(alpha = 0.7f) else overlayPalette.border),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = tr("Reset", "Reset", "รีเซ็ต"),
                                            tint = if (puzzlePiecesCount > 0) overlayPalette.accentAmber else overlayPalette.textMuted,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Text(
                                            text = tr("Reset", "Reset", "รีเซ็ต"),
                                            color = if (puzzlePiecesCount > 0) overlayPalette.accentAmber else overlayPalette.textMuted,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = tr(
                                "Tap any alternate route segment on the map to splice it into your custom route.",
                                "Ťuknite na ľubovoľný úsek alternatívnej trasy na mape a spojte si vlastnú trasu.",
                                "แตะช่วงเส้นทางอื่นบนแผนที่เพื่อนำมาต่อเป็นเส้นทางของคุณเอง"
                            ),
                            color = overlayPalette.textSecondary,
                            fontSize = 10.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            selectedOption.borderAnalysis?.takeIf { it.crossesBorder }?.let { borderAnalysis ->
                BorderCrossingWarningBanner(
                    analysis = borderAnalysis,
                    avoidBorderCrossings = avoidBorderCrossings,
                    onAvoidBorders = { onToggleAvoidBorders(true) },
                    compact = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (selectedPlanned != null) {
                val uniqPct = selectedPlanned.uniquenessPercentage
                val uniqColor = if (uniqPct >= 80) ApexEmeraldGreen else RacingAmberPrimary
                val saddleStr = formatMinutesCompact(selectedPlanned.ridingDurationMin)
                val totalStr = formatMinutesCompact(selectedPlanned.totalDurationMin)
                val tripsTeal = Color(0xFF00BFA5)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = uniqColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, uniqColor.copy(alpha = 0.8f)),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.height(24.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = trRes(R.string.roadtrip_unique_roads, uniqPct),
                                color = uniqColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                    Surface(
                        color = overlayPalette.surfaceElevated,
                        border = BorderStroke(1.dp, overlayPalette.border),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.height(24.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Schedule,
                                contentDescription = null,
                                tint = overlayPalette.accentCyan,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = "$saddleStr • $totalStr",
                                color = overlayPalette.textPrimary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1
                            )
                        }
                    }
                    Surface(
                        onClick = onOpenRoadTripDetails,
                        color = tripsTeal.copy(alpha = 0.22f),
                        border = BorderStroke(1.25.dp, tripsTeal),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.height(24.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = tripsTeal,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = trRes(R.string.roadtrip_why_this_route),
                                color = tripsTeal,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Row 3: Compact Route Option Cards (horizontal in portrait, vertical scrollable in landscape)
            if (isLandscape) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    previewRoutes.forEach { option ->
                        val matchingRoundtrip = activeRoundtripOptions
                            .firstOrNull { it.route.routeId == option.routeId }
                        val roundtripStopCount = matchingRoundtrip?.scenicStops?.size ?: 0
                        val roundtripOverlapPct = matchingRoundtrip?.plannedRoute?.overlapPercentage
                        RoutePreviewOptionCard(
                            option = option,
                            isSelected = option.routeId == selectedOption.routeId,
                            minDistM = minDistM,
                            distanceUnit = distanceUnit,
                            appLang = appLang,
                            overlayPalette = overlayPalette,
                            roundtripScenicStopCount = roundtripStopCount,
                            roundtripOverlapPct = roundtripOverlapPct,
                            onSelect = { onSelectRoute(option.routeId) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    previewRoutes.forEach { option ->
                        val matchingRoundtrip = activeRoundtripOptions
                            .firstOrNull { it.route.routeId == option.routeId }
                        val roundtripStopCount = matchingRoundtrip?.scenicStops?.size ?: 0
                        val roundtripOverlapPct = matchingRoundtrip?.plannedRoute?.overlapPercentage
                        RoutePreviewOptionCard(
                            option = option,
                            isSelected = option.routeId == selectedOption.routeId,
                            minDistM = minDistM,
                            distanceUnit = distanceUnit,
                            appLang = appLang,
                            overlayPalette = overlayPalette,
                            roundtripScenicStopCount = roundtripStopCount,
                            roundtripOverlapPct = roundtripOverlapPct,
                            onSelect = { onSelectRoute(option.routeId) },
                            modifier = Modifier.width(158.dp)
                        )
                    }
                }
            }

            // Row 4: Always show Road / Paved / Unpaved / Enduro Terrain Legend + Save & Start Navigation Buttons
            if (isLandscape) {
                RouteTerrainLegend(selectedOption = activeOption, overlayPalette = overlayPalette, modifier = Modifier.fillMaxWidth())
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { onSaveRoute(activeOption) },
                        border = BorderStroke(1.dp, overlayPalette.accentAmber),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.weight(0.85f).height(38.dp)
                    ) {
                        Icon(Icons.Default.BookmarkAdd, contentDescription = null, tint = overlayPalette.accentAmber, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = tr("Save", "Uložiť", "บันทึก"),
                            color = overlayPalette.accentAmber,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                    Button(
                        onClick = { onStartNavigation(activeOption) },
                        colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.weight(1.15f).height(38.dp)
                    ) {
                        Icon(Icons.Default.Navigation, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(trRes(R.string.nav_start), color = Color.Black, fontWeight = FontWeight.Black, fontSize = 12.sp, maxLines = 1)
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RouteTerrainLegend(
                        selectedOption = activeOption,
                        overlayPalette = overlayPalette,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = { onSaveRoute(activeOption) },
                        border = BorderStroke(1.dp, overlayPalette.accentAmber),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(38.dp)
                    ) {
                        Icon(Icons.Default.BookmarkAdd, contentDescription = null, tint = overlayPalette.accentAmber, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = tr("Save", "Uložiť", "บันทึก"),
                            color = overlayPalette.accentAmber,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                    Button(
                        onClick = { onStartNavigation(activeOption) },
                        colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(38.dp)
                    ) {
                        Icon(Icons.Default.Navigation, contentDescription = null, tint = Color.Black, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(trRes(R.string.nav_start), color = Color.Black, fontWeight = FontWeight.Black, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun RoutePreviewOptionCard(
    option: ComputedRoute,
    isSelected: Boolean,
    minDistM: Double,
    distanceUnit: DistanceUnit,
    appLang: AppLang,
    overlayPalette: MapOverlayPalette,
    roundtripScenicStopCount: Int = 0,
    roundtripOverlapPct: Double? = null,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val optionLabel = option.localizedOptionLabel(appLang)
    val durationText = formatPreviewDuration(option.durationSeconds)
    val distText = PoiResultItem.formatMetersCompact(option.distanceMeters, distanceUnit)
    val elevText = "${option.elevationGainMeters.toInt()}m"
    val breakdown = option.terrainBreakdown
    val isStrictRoad = !option.isDirectBeeline && ((breakdown.hasData() &&
        breakdown.percent(RouteTerrainType.UNPAVED) == 0 &&
        breakdown.percent(RouteTerrainType.ENDURO) == 0) ||
        (RoutePreviewStyle.fromCode(option.styleCode)?.isStrictRoadOnly == true &&
            breakdown.percent(RouteTerrainType.ENDURO) == 0))
    val extraDistM = option.distanceMeters - minDistM
    val isLongerScenic = option.distanceMeters > minDistM * 1.05 && extraDistM >= 500.0
    val roundtripUniquePct = roundtripOverlapPct?.let { overlapPct ->
        val safeOverlap = if (overlapPct.isFinite()) overlapPct else 0.0
        (100.0 - safeOverlap).roundToInt().coerceIn(0, 100)
    }
    val motoTheme = LocalMotoTheme.current

    Surface(
        onClick = onSelect,
        color = if (isSelected) overlayPalette.surfaceElevated else overlayPalette.chipInactiveBg,
        border = BorderStroke(
            if (isSelected) 1.5.dp else 1.dp,
            if (isSelected) overlayPalette.accentEmerald else overlayPalette.border
        ),
        shape = RoundedCornerShape(11.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            // Line 1: Option label
            Text(
                text = optionLabel,
                color = if (isSelected) overlayPalette.accentEmerald else overlayPalette.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            // Line 2: Distance • Duration + ↑Elevation on same Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$distText • $durationText",
                    color = overlayPalette.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "↑$elevText",
                    color = overlayPalette.accentCyan,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1
                )
            }
            // Line 3: Compact highlights
            val borderAnalysis = option.borderAnalysis
            val crossesBorder = borderAnalysis?.crossesBorder == true
            if (option.isDirectBeeline || crossesBorder || roundtripUniquePct != null || roundtripScenicStopCount > 0 || option.curveCount > 0 || option.scenicPoiCount > 0 || isStrictRoad || isLongerScenic) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (option.isDirectBeeline) {
                        RoutePreviewMicroBadge(
                            text = trRes(R.string.nav_direct_beeline_badge),
                            color = motoTheme.primary
                        )
                    }
                    if (roundtripUniquePct != null) {
                        RoutePreviewMicroBadge(
                            text = tr(
                                "$roundtripUniquePct% unique",
                                "$roundtripUniquePct% unikátna",
                                "$roundtripUniquePct% ไม่ซ้ำ"
                            ),
                            color = if (roundtripUniquePct >= 80) ApexEmeraldGreen else RacingAmberPrimary
                        )
                    }
                    if (roundtripScenicStopCount > 0) {
                        RoutePreviewMicroBadge(
                            text = trRes(R.string.nav_roundtrip_stops, roundtripScenicStopCount),
                            color = Color(0xFF00BFA5)
                        )
                    }
                    if (crossesBorder && borderAnalysis != null) {
                        val chain = borderAnalysis.formattedCountryChain().ifBlank { "!" }
                        RoutePreviewMicroBadge(
                            text = trRes(R.string.nav_border_badge, chain),
                            color = motoTheme.primary
                        )
                    }
                    if (isStrictRoad) {
                        RoutePreviewMicroBadge(
                            text = trRes(R.string.nav_strict_road_badge),
                            color = ApexEmeraldGreen
                        )
                    }
                    if (isLongerScenic) {
                        RoutePreviewMicroBadge(
                            text = "+${UnitFormatter.formatDistance(extraDistM / 1000.0, distanceUnit)}",
                            color = motoTheme.secondary
                        )
                    }
                    if (option.curveCount > 0) {
                        RoutePreviewMicroBadge(
                            text = tr(
                                "${option.curveCount} curves",
                                "${option.curveCount} zákr.",
                                "${option.curveCount} โค้ง"
                            ),
                            color = motoTheme.primary
                        )
                    }
                    if (option.scenicPoiCount > 0) {
                        RoutePreviewMicroBadge(
                            text = "★ ${option.scenicPoiCount}",
                            color = motoTheme.secondary
                        )
                    }
                }
            }
            // Line 4: Crisp 5.dp proportional terrain bar
            if (breakdown.hasData()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(2.5.dp))
                        .background(motoTheme.background)
                ) {
                    RouteTerrainType.entries.forEach { tType ->
                        val frac = breakdown.fraction(tType)
                        if (frac > 0.005f) {
                            Box(
                                modifier = Modifier
                                    .weight(frac)
                                    .fillMaxHeight()
                                    .background(parseHexColorSafe(tType.colorHex))
                            )
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(2.5.dp))
                        .background(if (isSelected) ApexEmeraldGreen else motoTheme.border)
                )
            }
        }
    }
}

@Composable
private fun RoutePreviewMicroBadge(text: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.15f),
        border = BorderStroke(0.75.dp, color.copy(alpha = 0.55f)),
        shape = RoundedCornerShape(4.dp)
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
        )
    }
}

@Composable
internal fun BorderCrossingWarningBanner(
    analysis: BorderCrossingAnalysis,
    avoidBorderCrossings: Boolean,
    onAvoidBorders: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    if (!analysis.crossesBorder) return
    val chain = analysis.formattedCountryChain().ifBlank { "—" }
    val warningText = when {
        analysis.endpointsInDifferentCountries ->
            trRes(R.string.nav_border_warning_endpoints_diff, chain)
        !avoidBorderCrossings ->
            trRes(R.string.nav_border_warning_title, chain)
        else ->
            trRes(R.string.nav_border_avoid_impossible, chain)
    }
    val showAvoidButton = !analysis.endpointsInDifferentCountries && !avoidBorderCrossings
    val motoTheme = LocalMotoTheme.current

    Surface(
        color = motoTheme.primary.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, motoTheme.primary.copy(alpha = 0.72f)),
        shape = RoundedCornerShape(if (compact) 8.dp else 10.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = if (compact) 8.dp else 10.dp,
                vertical = if (compact) 6.dp else 8.dp
            ),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = motoTheme.primary,
                    modifier = Modifier.size(if (compact) 14.dp else 16.dp)
                )
                Text(
                    text = warningText,
                    color = Color.White,
                    fontSize = if (compact) 10.5.sp else 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = if (compact) 13.sp else 15.sp,
                    modifier = Modifier.weight(1f)
                )
            }
            if (showAvoidButton) {
                Button(
                    onClick = onAvoidBorders,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = motoTheme.primary,
                        contentColor = motoTheme.onPrimary
                    ),
                    shape = RoundedCornerShape(7.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier.height(if (compact) 26.dp else 30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PublicOff,
                        contentDescription = null,
                        tint = motoTheme.onPrimary,
                        modifier = Modifier.size(if (compact) 12.dp else 14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = trRes(R.string.nav_border_avoid_action),
                        color = motoTheme.onPrimary,
                        fontWeight = FontWeight.Black,
                        fontSize = if (compact) 10.sp else 11.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoadTripLoopLegend(
    overlayPalette: MapOverlayPalette? = null,
    modifier: Modifier = Modifier
) {
    val outboundTeal = Color(0xFF00BFA5)
    val returnAmber = Color(0xFFFF6D00)
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        listOf(
            outboundTeal to trRes(R.string.roadtrip_outbound_leg),
            returnAmber to trRes(R.string.roadtrip_return_leg)
        ).forEach { (dotColor, label) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = "▸ $label",
                    color = overlayPalette?.textPrimary ?: Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RouteTerrainLegend(
    selectedOption: ComputedRoute,
    overlayPalette: MapOverlayPalette? = null,
    modifier: Modifier = Modifier
) {
    val displayTypes = RouteTerrainType.entries
        .filter { selectedOption.terrainBreakdown.percent(it) > 0 }
        .ifEmpty { listOf(RouteTerrainType.ROAD, RouteTerrainType.PAVED) }
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        displayTypes.forEach { tType ->
            val pct = selectedOption.terrainBreakdown.percent(tType)
            val dotColor = parseHexColorSafe(tType.colorHex)
            val labelRes = when (tType) {
                RouteTerrainType.ROAD -> R.string.nav_terrain_road
                RouteTerrainType.PAVED -> R.string.nav_terrain_paved
                RouteTerrainType.UNPAVED -> R.string.nav_terrain_unpaved
                RouteTerrainType.ENDURO -> R.string.nav_terrain_enduro
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = "${trRes(labelRes)} $pct%",
                    color = if (pct > 0) (overlayPalette?.textPrimary ?: Color.White) else (overlayPalette?.textMuted ?: Color.Gray),
                    fontSize = 9.5.sp,
                    fontWeight = if (pct > 0) FontWeight.SemiBold else FontWeight.Normal,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun PortraitNavBottomPanel(
    modifier: Modifier,
    isCarProfile: Boolean,
    speedKmh: Double,
    leanDeg: Double,
    lateralG: Double,
    navState: com.motogeek.telemetry.domain.navigation.ActiveNavigationUiState,
    settings: com.motogeek.telemetry.service.SettingsSnapshot,
    onAddStop: () -> Unit,
    onOpenPoi: () -> Unit,
    onToggleRoadbook: () -> Unit,
    onOpenPlanner: () -> Unit,
    onStopNav: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    Column(modifier = modifier, verticalArrangement = Arrangement.SpaceBetween) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text(
                    text = UnitFormatter.convertSpeedFromKmh(speedKmh, settings.speedUnit).toInt().toString(),
                    color = Color.White,
                    fontSize = 36.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace
                )
                Text(settings.speedUnit.label, color = Color.Gray, fontSize = 11.sp)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (isCarProfile) String.format(Locale.US, "%.2f G", abs(lateralG)) else "${abs(leanDeg).toInt()}°",
                    color = motoTheme.primary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = if (isCarProfile) {
                        tr("LATERAL G", "BOČNÉ G", "แรง G ด้านข้าง")
                    } else {
                        tr("LEAN", "NÁKLON", "องศาเอียง")
                    },
                    color = Color.Gray,
                    fontSize = 10.sp
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                if (navState.hasIntermediateWaypoint) {
                    Text(
                        text = navState.nextWaypointName.ifBlank { tr("Next waypoint", "Ďalší bod", "จุดแวะถัดไป") },
                        color = motoTheme.primary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 120.dp)
                    )
                }
                Text(
                    text = UnitFormatter.formatDistance(navState.effectiveNextWaypointDistanceMeters / 1000.0, settings.distanceUnit),
                    color = motoTheme.secondary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                val etaMin = (navState.effectiveNextWaypointDurationSeconds / 60L).coerceAtLeast(0L)
                Text(
                    tr("ETA $etaMin min", "ETA $etaMin min", "ถึงใน $etaMin นาที"),
                    color = ApexEmeraldGreen,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = onAddStop,
                colors = ButtonDefaults.buttonColors(
                    containerColor = motoTheme.primary,
                    contentColor = motoTheme.onPrimary
                ),
                modifier = Modifier.weight(1f).height(48.dp),
                contentPadding = PaddingValues(4.dp)
            ) {
                Text(trRes(R.string.nav_add_stop), color = motoTheme.onPrimary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = onOpenPoi,
                border = BorderStroke(1.dp, motoTheme.secondary),
                modifier = Modifier.weight(1f).height(48.dp),
                contentPadding = PaddingValues(4.dp)
            ) {
                Text("POI", color = motoTheme.secondary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = onToggleRoadbook,
                border = BorderStroke(1.dp, WarningGold),
                modifier = Modifier.weight(1f).height(48.dp),
                contentPadding = PaddingValues(4.dp)
            ) {
                Text(tr("Rally", "Rally", "แรลลี่"), color = WarningGold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            if (navState.isNavigating) {
                Button(
                    onClick = onStopNav,
                    colors = ButtonDefaults.buttonColors(containerColor = RedlineCrimson),
                    modifier = Modifier.weight(0.9f).height(48.dp),
                    contentPadding = PaddingValues(4.dp)
                ) {
                    Text(tr("STOP", "STOP", "หยุด"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            } else {
                OutlinedButton(
                    onClick = onOpenPlanner,
                    border = BorderStroke(1.dp, ApexEmeraldGreen),
                    modifier = Modifier.weight(1f).height(48.dp),
                    contentPadding = PaddingValues(4.dp)
                ) {
                    Text(tr("Plan", "Plán", "วางแผน"), color = ApexEmeraldGreen, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun LandscapeNavDashboardColumn(
    modifier: Modifier,
    isCarProfile: Boolean,
    speedKmh: Double,
    leanDeg: Double,
    lateralG: Double,
    bearingDeg: Double,
    pitchDeg: Double,
    navState: com.motogeek.telemetry.domain.navigation.ActiveNavigationUiState,
    settings: com.motogeek.telemetry.service.SettingsSnapshot,
    bleWarning: String?,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onAddStop: () -> Unit,
    onOpenPoi: () -> Unit,
    onToggleRoadbook: () -> Unit,
    onResetTrip1: () -> Unit,
    onResetTrip2: () -> Unit,
    onStopNav: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    Column(modifier = modifier, verticalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(maneuverIcon(navState.nextInstruction?.turnType), contentDescription = null, tint = motoTheme.primary, modifier = Modifier.size(38.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(
                    text = "${navState.distanceToNextManeuverMeters.toInt()} m",
                    color = motoTheme.secondary,
                    fontWeight = FontWeight.Black,
                    fontSize = 18.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = navState.nextInstruction?.text ?: tr("Ready", "Pripravené", "พร้อมนำทาง"),
                    color = Color.White,
                    fontSize = 12.sp,
                    maxLines = 2
                )
            }
        }

        Column {
            Text(
                text = UnitFormatter.convertSpeedFromKmh(speedKmh, settings.speedUnit).toInt().toString(),
                color = Color.White,
                fontSize = 44.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace
            )
            val metricLabel = if (isCarProfile) {
                tr(
                    "LAT ${String.format(Locale.US, "%.2f", abs(lateralG))}G",
                    "BOČ ${String.format(Locale.US, "%.2f", abs(lateralG))}G",
                    "แรง G ข้าง ${String.format(Locale.US, "%.2f", abs(lateralG))}G"
                )
            } else {
                tr(
                    "LEAN ${abs(leanDeg).toInt()}°",
                    "NÁKLON ${abs(leanDeg).toInt()}°",
                    "เอียง ${abs(leanDeg).toInt()}°"
                )
            }
            Text(
                text = "${settings.speedUnit.label} • $metricLabel",
                color = motoTheme.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            Surface(color = motoTheme.surfaceElevated, shape = RoundedCornerShape(6.dp), modifier = Modifier.weight(1f).clickable { onResetTrip1() }) {
                Column(modifier = Modifier.padding(6.dp)) {
                    Text(tr("TRIP 1", "TRIP 1", "ทริป 1"), color = Color.Gray, fontSize = 9.sp)
                    Text("${String.format(Locale.US, "%.1f", navState.trip1Km)} km", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
            Surface(color = motoTheme.surfaceElevated, shape = RoundedCornerShape(6.dp), modifier = Modifier.weight(1f).clickable { onResetTrip2() }) {
                Column(modifier = Modifier.padding(6.dp)) {
                    Text(tr("TRIP 2", "TRIP 2", "ทริป 2"), color = Color.Gray, fontSize = 9.sp)
                    Text("${String.format(Locale.US, "%.1f", navState.trip2Km)} km", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }

        Text(
            tr(
                "HDG ${bearingDeg.toInt()}° • PITCH ${String.format(Locale.US, "%.1f", pitchDeg)}°",
                "SMER ${bearingDeg.toInt()}° • SKLON ${String.format(Locale.US, "%.1f", pitchDeg)}°",
                "ทิศ ${bearingDeg.toInt()}° • ก้มเงย ${String.format(Locale.US, "%.1f", pitchDeg)}°"
            ),
            color = motoTheme.secondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        if (bleWarning != null) {
            Text("BLE: $bleWarning", color = RedlineCrimson, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = onZoomIn, modifier = Modifier.weight(1f).height(44.dp), colors = ButtonDefaults.buttonColors(containerColor = motoTheme.surfaceElevated)) {
                    Text("+", fontSize = 18.sp, fontWeight = FontWeight.Black, color = Color.White)
                }
                Button(onClick = onZoomOut, modifier = Modifier.weight(1f).height(44.dp), colors = ButtonDefaults.buttonColors(containerColor = motoTheme.surfaceElevated)) {
                    Text("−", fontSize = 18.sp, fontWeight = FontWeight.Black, color = Color.White)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onAddStop,
                    modifier = Modifier.weight(1f).height(44.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = motoTheme.primary,
                        contentColor = motoTheme.onPrimary
                    ),
                    contentPadding = PaddingValues(2.dp)
                ) {
                    Text(trRes(R.string.nav_add_stop), fontSize = 11.sp, color = motoTheme.onPrimary, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(onClick = onOpenPoi, modifier = Modifier.weight(0.7f).height(44.dp), contentPadding = PaddingValues(2.dp)) {
                    Text("POI", fontSize = 11.sp, color = motoTheme.secondary, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(onClick = onToggleRoadbook, modifier = Modifier.weight(0.8f).height(44.dp), contentPadding = PaddingValues(2.dp)) {
                    Text("RB", fontSize = 11.sp, color = WarningGold, fontWeight = FontWeight.Bold)
                }
            }
            if (navState.isNavigating) {
                Button(onClick = onStopNav, modifier = Modifier.fillMaxWidth().height(40.dp), colors = ButtonDefaults.buttonColors(containerColor = RedlineCrimson)) {
                    Text(trRes(R.string.nav_stop), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DualLayerPoiSheet(
    viewModel: MainViewModel,
    curLat: Double,
    curLon: Double,
    initialQuery: String = "fuel",
    onDismiss: () -> Unit,
    onPlotOsmPois: (List<PoiResultItem>) -> Unit,
    onNavigateToPoi: (PoiResultItem) -> Unit,
    onAddPoiStop: (PoiResultItem, StopInsertStrategy) -> Unit,
    onOpenGoogleMaps: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val appLang = LocalAppLang.current
    val motoTheme = LocalMotoTheme.current
    val savedWaypoints by viewModel.savedWaypoints.collectAsState()
    val navState by viewModel.navigationController.state.collectAsState()
    val settings by viewModel.settingsSnapshot.collectAsState()

    var activeTab by remember { mutableIntStateOf(0) } // 0 = Free Zero-Key OSM/Overpass/Photon, 1 = Google Places Isolated Text List
    var searchQuery by remember(initialQuery) { mutableStateOf(initialQuery) }
    var includeRatingsUpfront by remember { mutableStateOf(false) }
    var osmResults by remember { mutableStateOf<List<PoiResultItem>>(emptyList()) }
    var googleResults by remember { mutableStateOf<List<PoiResultItem>>(emptyList()) }
    var selectedGoogleDetails by remember { mutableStateOf<PoiResultItem?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = motoTheme.surface) {
        Column(modifier = Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(trRes(R.string.nav_poi_along_route), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            TabRow(selectedTabIndex = activeTab, containerColor = motoTheme.background, contentColor = motoTheme.primary) {
                Tab(selected = activeTab == 0, onClick = { activeTab = 0 }, text = { Text(tr("Free OSM POI (No Key)", "OSM POI (Bez kľúča)", "OSM POI ฟรี (ไม่ต้องใช้คีย์)"), fontSize = 12.sp) })
                Tab(selected = activeTab == 1, onClick = { activeTab = 1 }, text = { Text(tr("Google Places (List)", "Google Places (Zoznam)", "Google Places (รายการ)"), fontSize = 12.sp) })
            }

            if (activeTab == 0) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OsmPoiCategory.entries.forEach { cat ->
                        AssistChip(
                            onClick = {
                                isLoading = true
                                errorMsg = null
                                scope.launch {
                                    val res = if (navState.isNavigating && navState.routePoints.size >= 2) {
                                        viewModel.osmFreeSearchClient.searchAlongRouteCorridor(
                                            category = cat,
                                            query = null,
                                            routePolyline = navState.routePoints,
                                            userLat = curLat,
                                            userLon = curLon,
                                            corridorMeters = 1_500,
                                            maxAheadKm = 35.0
                                        )
                                    } else {
                                        viewModel.osmFreeSearchClient.searchCategoryNoKey(
                                            category = cat,
                                            centerLat = curLat,
                                            centerLon = curLon,
                                            radiusMeters = 20_000,
                                            routePolyline = navState.routePoints
                                        )
                                    }
                                    val list = res.getOrDefault(emptyList())
                                    osmResults = list
                                    onPlotOsmPois(list)
                                    isLoading = false
                                    if (list.isEmpty()) errorMsg = res.exceptionOrNull()?.message
                                }
                            },
                            label = { Text(cat.localizedLabel(appLang), fontSize = 11.sp) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text(tr("Search any city or POI (no key)", "Hľadať mesto alebo POI", "ค้นหาเมืองหรือจุดสนใจ (ไม่ต้องใช้คีย์)")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            isLoading = true
                            errorMsg = null
                            scope.launch {
                                val corridor = OsmCorridorPoiFinder.filterCorridorPois(
                                    savedWaypoints, navState.routePoints, settings.poiDetourThresholdMeters.toDouble()
                                )
                                val free = viewModel.osmFreeSearchClient.searchPlaces(searchQuery, curLat, curLon, limit = 15)
                                val otm = viewModel.openTripMapProvider.searchAlongRoute(curLat, curLon)
                                val list = (free.getOrDefault(emptyList()) + corridor + otm.getOrDefault(emptyList())).distinctBy { it.id }
                                osmResults = list
                                onPlotOsmPois(list) // Legal to plot on MapLibre OSM map!
                                isLoading = false
                                if (list.isEmpty()) errorMsg = free.exceptionOrNull()?.message
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen)
                    ) {
                        Text(tr("Search", "Hľadať", "ค้นหา"), color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                Text(
                    text = tr(
                        "Google Places results are shown strictly in this text list (never pinned on OSM map per Terms 15.2).",
                        "Výsledky Google Places sa zobrazujú výlučne v tomto textovom zozname (nikdy na OSM mape).",
                        "ผลลัพธ์ Google Places แสดงในรายการข้อความนี้เท่านั้น (ไม่ปักหมุดบนแผนที่ OSM ตามข้อกำหนด 15.2)"
                    ),
                    color = WarningGold,
                    fontSize = 10.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text(tr("Search (coffee, hotel, viewpoint)", "Hľadať (káva, hotel, vyhliadka)", "ค้นหา (กาแฟ, โรงแรม, จุดชมวิว)")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            isLoading = true
                            errorMsg = null
                            scope.launch {
                                val res = viewModel.googlePlacesClient.searchAlongRoute(
                                    textQuery = searchQuery,
                                    originLat = curLat,
                                    originLon = curLon,
                                    remainingRoutePoints = navState.routePoints,
                                    baseRouteDistanceMeters = navState.remainingDistanceMeters,
                                    baseRouteDurationSeconds = navState.remainingDurationSeconds,
                                    includeAtmosphereRatings = includeRatingsUpfront
                                )
                                isLoading = false
                                if (res.isSuccess) {
                                    googleResults = res.getOrThrow()
                                } else {
                                    errorMsg = res.exceptionOrNull()?.message
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = motoTheme.primary,
                            contentColor = motoTheme.onPrimary
                        )
                    ) {
                        Text(tr("Go", "Hľadať", "ค้นหา"), color = motoTheme.onPrimary)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Load Atmosphere ratings upfront (higher SKU)", "Načítať hodnotenia hneď", "โหลดคะแนนรีวิวและบรรยากาศล่วงหน้า (ใช้ SKU สูงขึ้น)"), color = Color.Gray, fontSize = 11.sp)
                    Switch(checked = includeRatingsUpfront, onCheckedChange = { includeRatingsUpfront = it })
                }
            }

            if (isLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            errorMsg?.let { Text(it, color = RedlineCrimson, fontSize = 11.sp) }

            val listToShow = if (activeTab == 0) osmResults else googleResults
            LazyColumn(modifier = Modifier.heightIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listToShow, key = { it.id }) { poi ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = motoTheme.surfaceElevated),
                        border = BorderStroke(1.dp, motoTheme.border)
                    ) {
                        Column(modifier = Modifier.padding(10.dp).fillMaxWidth()) {
                            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(poi.formattedBilingualName(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    val distTxt = poi.formattedDistance(settings.distanceUnit, includeDetour = navState.isNavigating)
                                    val infoTxt = listOf(distTxt, poi.address.ifBlank { poi.category }).filter { it.isNotBlank() }.joinToString(" • ")
                                    Text(infoTxt, color = motoTheme.secondary, fontSize = 11.sp)
                                    poi.rating?.let { r ->
                                        Text(
                                            "★ ${String.format(Locale.US, "%.1f", r)} (${poi.userRatingCount ?: 0}) • ${poi.latestReviewRelativeTime ?: poi.latestReviewPublishTimeIso.orEmpty()}",
                                            color = WarningGold,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                                Row {
                                    if (poi.source == PoiLayerSource.GOOGLE_PLACES_ISOLATED) {
                                        IconButton(onClick = {
                                            scope.launch {
                                                val details = viewModel.googlePlacesClient.fetchPlaceDetailsAtmosphere(poi.id)
                                                if (details.isSuccess) selectedGoogleDetails = details.getOrThrow()
                                            }
                                        }) {
                                            Icon(Icons.Default.Star, contentDescription = tr("Details", "Detaily", "รายละเอียด"), tint = WarningGold)
                                        }
                                        poi.googleMapsUri?.let { uri ->
                                            IconButton(onClick = { onOpenGoogleMaps(uri) }) {
                                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = tr("Google Maps", "Google Maps", "Google Maps"), tint = TelemetryIceCyan)
                                            }
                                        }
                                    } else {
                                        IconButton(onClick = { onNavigateToPoi(poi) }) {
                                            Icon(Icons.Default.Navigation, contentDescription = tr("Navigate", "Navigovať", "นำทาง"), tint = ApexEmeraldGreen)
                                        }
                                    }
                                    IconButton(onClick = { onAddPoiStop(poi, StopInsertStrategy.OPTIMAL_DETOUR) }) {
                                        Icon(Icons.Default.AddLocationAlt, contentDescription = tr("Add Stop", "Pridať zastávku", "เพิ่มจุดแวะ"), tint = RacingAmberPrimary)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            selectedGoogleDetails?.let { det ->
                Surface(color = CarbonObsidianBg, border = BorderStroke(1.dp, WarningGold), shape = RoundedCornerShape(8.dp)) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("${det.name} — ★ ${det.rating ?: "-"} (${det.userRatingCount ?: 0})", color = WarningGold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        det.reviews.take(2).forEach { rev ->
                            Text("• ${rev.relativePublishTime} (${rev.publishTimeIso}): ${rev.text.take(120)}", color = Color.LightGray, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

private suspend fun loadPdfRoadbookPages(
    context: android.content.Context,
    uri: Uri,
    maxPages: Int = 12
): List<ImageBitmap> = withContext(Dispatchers.IO) {
    val pages = mutableListOf<ImageBitmap>()
    try {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val count = renderer.pageCount.coerceAtMost(maxPages)
                for (i in 0 until count) {
                    renderer.openPage(i).use { page ->
                        val targetWidth = 720
                        val scale = targetWidth.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val targetHeight = (page.height * scale).toInt().coerceIn(200, 1800)
                        val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        pages.add(bmp.asImageBitmap())
                    }
                }
            }
        }
    } catch (_: Exception) {
    }
    pages
}

private tailrec fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private suspend fun loadImageRoadbook(
    context: android.content.Context,
    uri: Uri
): ImageBitmap? = withContext(Dispatchers.IO) {
    try {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream)?.asImageBitmap()
        }
    } catch (_: Exception) {
        null
    }
}

private fun preferredFlyZoomForPlace(poi: PoiResultItem): Double {
    val cat = poi.category.lowercase(Locale.ROOT)
    return when {
        cat.contains("city") ||
            cat.contains("town") ||
            cat.contains("municipality") ||
            cat.contains("administrative") ||
            cat.contains("region") ||
            cat.contains("state") ||
            cat.contains("country") -> 11.5
        cat.contains("village") ||
            cat.contains("hamlet") ||
            cat.contains("suburb") ||
            cat.contains("locality") ||
            cat.contains("place") -> 13.0
        else -> 14.5
    }
}

@Composable
private fun PoiThumbnailImage(photoUrl: String?, modifier: Modifier = Modifier) {
    val cleanUrl = photoUrl?.trim()?.takeIf {
        it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
    } ?: return
    var bitmap by remember(cleanUrl) { mutableStateOf<Bitmap?>(poiThumbnailCache.get(cleanUrl)) }

    LaunchedEffect(cleanUrl) {
        if (bitmap == null) {
            val loaded = withContext(Dispatchers.IO) {
                fetchDownsampledPoiThumbnail(cleanUrl, targetPx = 160)
            }
            if (loaded != null) {
                poiThumbnailCache.put(cleanUrl, loaded)
                bitmap = loaded
            }
        }
    }

    bitmap?.let { bmp ->
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, TitaniumBorder, RoundedCornerShape(10.dp))
        )
    }
}

private fun fetchDownsampledPoiThumbnail(urlStr: String, targetPx: Int = 160): Bitmap? {
    var conn: HttpURLConnection? = null
    return try {
        conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4_000
            readTimeout = 4_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "KurveCounter/1.0")
        }
        if (conn.responseCode !in 200..299) return null
        val bytes = conn.inputStream.use { input ->
            val buf = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > 2 * 1024 * 1024) return null
                out.write(buf, 0, read)
            }
            out.toByteArray()
        }
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        var sampleSize = 1
        while (maxDim / (sampleSize * 2) >= targetPx) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    } catch (_: Throwable) {
        null
    } finally {
        conn?.disconnect()
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FavoritesAndOwnPoisSheet(
    viewModel: MainViewModel,
    curLat: Double,
    curLon: Double,
    mapFocusLat: Double,
    mapFocusLon: Double,
    distanceUnit: DistanceUnit,
    onDismiss: () -> Unit,
    onNavigateToWaypoint: (SavedWaypointEntity) -> Unit
) {
    val appLang = LocalAppLang.current
    val motoTheme = LocalMotoTheme.current
    val savedWaypoints by viewModel.savedWaypoints.collectAsState()
    val homeWaypoint by viewModel.homeWaypoint.collectAsState()

    var newName by remember { mutableStateOf("") }
    var newNote by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(MapPinCategory.FAVORITE) }
    var useMapCenter by remember { mutableStateOf(true) }

    val favoritePois = remember(savedWaypoints, homeWaypoint) {
        savedWaypoints.filter {
            it.waypointId != MainViewModel.HOME_WAYPOINT_ID &&
                !it.category.equals("HOME", ignoreCase = true)
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = motoTheme.surface) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = trRes(R.string.nav_favorites_title),
                color = Color.White,
                fontWeight = FontWeight.Black,
                fontSize = 17.sp
            )

            // Home Card
            Surface(
                color = Color(0xFF00BFA5).copy(alpha = 0.12f),
                border = BorderStroke(1.dp, Color(0xFF00BFA5).copy(alpha = 0.65f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Home, contentDescription = null, tint = Color(0xFF00BFA5), modifier = Modifier.size(20.dp))
                            Column {
                                Text(
                                    text = homeWaypoint?.name?.ifBlank { trRes(R.string.nav_go_home) } ?: trRes(R.string.nav_go_home),
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                Text(
                                    text = homeWaypoint?.let { home ->
                                        val d = GeoUtils.distanceMeters(curLat, curLon, home.latitude, home.longitude)
                                        val dTxt = if (d.isFinite() && d >= 5.0) PoiResultItem.formatMetersCompact(d, distanceUnit) else ""
                                        listOfNotNull(
                                            dTxt.takeIf { it.isNotBlank() },
                                            home.note.takeIf { it.isNotBlank() }
                                                ?: String.format(Locale.US, "%.5f, %.5f", home.latitude, home.longitude)
                                        ).joinToString(" • ")
                                    } ?: tr("No Home location set yet", "Domovská poloha zatiaľ nie je nastavená", "ยังไม่ได้ตั้งค่าตำแหน่งบ้าน"),
                                    color = Color.LightGray,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        homeWaypoint?.let { home ->
                            Button(
                                onClick = { onNavigateToWaypoint(home) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00BFA5)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Icon(Icons.Default.Navigation, contentDescription = null, tint = Color.Black, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(tr("Navigate", "Navigovať", "นำทาง"), color = Color.Black, fontWeight = FontWeight.Black, fontSize = 11.sp)
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                viewModel.saveHomeLocation(
                                    lat = mapFocusLat,
                                    lon = mapFocusLon,
                                    name = homeWaypoint?.name ?: appLang.pick("Home", "Domov", "บ้าน")
                                )
                            },
                            border = BorderStroke(1.dp, Color(0xFF00BFA5)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text(tr("Set at Map Center", "Nastaviť stred mapy", "ตั้งที่กึ่งกลางแผนที่"), color = Color(0xFF00BFA5), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = {
                                viewModel.saveHomeLocation(
                                    lat = curLat,
                                    lon = curLon,
                                    name = homeWaypoint?.name ?: appLang.pick("Home", "Domov", "บ้าน")
                                )
                            },
                            border = BorderStroke(1.dp, TelemetryIceCyan),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text(tr("Set at GPS", "Nastaviť GPS", "ตั้งที่ตำแหน่ง GPS"), color = TelemetryIceCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        homeWaypoint?.let { home ->
                            OutlinedButton(
                                onClick = { viewModel.deleteSavedWaypoint(home.waypointId) },
                                border = BorderStroke(1.dp, RedlineCrimson),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text(tr("Remove", "Odstrániť", "ลบออก"), color = RedlineCrimson, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = TitaniumBorder)

            // Add Own POI Form
            Text(
                text = trRes(R.string.nav_add_own_poi).uppercase(Locale.US),
                color = RacingAmberPrimary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                label = { Text(tr("POI Name", "Názov bodu", "ชื่อจุดสนใจ")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = newNote,
                onValueChange = { newNote = it },
                label = { Text(tr("Note (optional)", "Poznámka (voliteľné)", "บันทึกเพิ่มเติม (ไม่บังคับ)")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MapPinCategory.CUSTOM_POI_PICKABLE.forEach { cat ->
                    val isSel = selectedCategory == cat
                    val catColor = parseHexColorSafe(cat.badgeColorHex)
                    Surface(
                        onClick = { selectedCategory = cat },
                        color = if (isSel) catColor.copy(alpha = 0.28f) else TftSurfaceElevated,
                        border = BorderStroke(1.dp, if (isSel) catColor else TitaniumBorder),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = cat.composeIcon(),
                                contentDescription = cat.localizedLabel(appLang),
                                tint = catColor,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = cat.localizedLabel(appLang),
                                color = if (isSel) Color.White else Color.LightGray,
                                fontSize = 11.sp,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = useMapCenter,
                    onClick = { useMapCenter = true },
                    label = { Text(tr("Map Center", "Stred mapy", "กึ่งกลางแผนที่"), fontSize = 11.sp) }
                )
                FilterChip(
                    selected = !useMapCenter,
                    onClick = { useMapCenter = false },
                    label = { Text("GPS", fontSize = 11.sp) }
                )
                Spacer(modifier = Modifier.weight(1f))
                Button(
                    onClick = {
                        val lat = if (useMapCenter) mapFocusLat else curLat
                        val lon = if (useMapCenter) mapFocusLon else curLon
                        val cleanName = newName.trim()
                        val cleanNote = newNote.trim()
                        if (selectedCategory == MapPinCategory.HOME) {
                            viewModel.saveHomeLocation(
                                lat = lat,
                                lon = lon,
                                name = cleanName.ifBlank { appLang.pick("Home", "Domov", "บ้าน") },
                                note = cleanNote
                            )
                        } else {
                            viewModel.saveWaypoint(
                                name = cleanName.ifBlank { selectedCategory.localizedLabel(appLang) },
                                lat = lat,
                                lon = lon,
                                category = selectedCategory.name,
                                note = cleanNote
                            )
                        }
                        newName = ""
                        newNote = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen)
                ) {
                    Text(tr("Save", "Uložiť", "บันทึก"), color = Color.Black, fontWeight = FontWeight.Black, fontSize = 12.sp)
                }
            }

            HorizontalDivider(color = motoTheme.border)

            // Saved POIs List
            Text(
                text = tr(
                    "SAVED POIS (${favoritePois.size})",
                    "ULOŽENÉ BODY (${favoritePois.size})",
                    "จุดสนใจที่บันทึกไว้ (${favoritePois.size})"
                ),
                color = motoTheme.secondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
            if (favoritePois.isEmpty()) {
                Text(
                    text = tr(
                        "No saved POIs yet. Tap the star on any pin or add your own above.",
                        "Zatiaľ žiadne uložené body. Kliknite na hviezdičku na pine alebo pridajte vlastný bod vyššie.",
                        "ยังไม่มีจุดสนใจที่บันทึกไว้ แตะรูปดาวที่หมุดใดก็ได้หรือเพิ่มจุดของคุณด้านบน"
                    ),
                    color = Color.Gray,
                    fontSize = 12.sp
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    favoritePois.forEach { wp ->
                        val pinCat = MapPinCategory.resolve(wp.category, wp.name, MapPinCategory.FAVORITE)
                        val catColor = parseHexColorSafe(pinCat.badgeColorHex)
                        val d = GeoUtils.distanceMeters(curLat, curLon, wp.latitude, wp.longitude)
                        val distText = if (d.isFinite() && d >= 5.0) {
                            PoiResultItem.formatMetersCompact(d, distanceUnit)
                        } else ""
                        Surface(
                            color = motoTheme.surfaceElevated,
                            border = BorderStroke(1.dp, motoTheme.border),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        color = catColor.copy(alpha = 0.22f),
                                        border = BorderStroke(1.dp, catColor),
                                        shape = CircleShape,
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = pinCat.composeIcon(),
                                                contentDescription = null,
                                                tint = catColor,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = wp.name,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val meta = listOfNotNull(
                                            distText.takeIf { it.isNotBlank() },
                                            wp.note.takeIf { it.isNotBlank() } ?: pinCat.localizedLabel(appLang)
                                        ).joinToString(" • ")
                                        if (meta.isNotBlank()) {
                                            Text(
                                                text = meta,
                                                color = TelemetryIceCyan,
                                                fontSize = 10.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    TextButton(
                                        onClick = { onNavigateToWaypoint(wp) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Text(tr("Route", "Trasa", "เส้นทาง"), color = ApexEmeraldGreen, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                    IconButton(
                                        onClick = { viewModel.deleteSavedWaypoint(wp.waypointId) },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = tr("Delete", "Vymazať", "ลบ"),
                                            tint = RedlineCrimson,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun NearbyTripsSheet(
    initialDistanceKm: Int,
    initialUseDuration: Boolean,
    initialDurationHours: Float,
    initialMainDestination: RouteWaypoint?,
    initialEndGoal: RoundtripEndGoal,
    originLabel: String?,
    mapCenterLat: Double,
    mapCenterLon: Double,
    selectedPinTarget: SelectedMapTarget?,
    initialStyle: RoundtripStyle,
    initialDirection: RoundtripDirection,
    distanceUnit: DistanceUnit,
    avoidBorders: Boolean,
    isGenerating: Boolean,
    appLang: AppLang,
    onToggleAvoidBorders: (Boolean) -> Unit,
    onClearOrigin: () -> Unit,
    onGenerate: (
        distanceKm: Int,
        useDuration: Boolean,
        durationHours: Float,
        mainDestination: RouteWaypoint?,
        style: RoundtripStyle,
        direction: RoundtripDirection,
        avoidBorders: Boolean,
        endGoal: RoundtripEndGoal
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val tripsTeal = Color(0xFF00BFA5)
    var distanceKm by remember(initialDistanceKm) { mutableIntStateOf(initialDistanceKm.coerceIn(20, 600)) }
    var useDuration by remember(initialUseDuration) { mutableStateOf(initialUseDuration) }
    var durationHours by remember(initialDurationHours) { mutableFloatStateOf(initialDurationHours.coerceIn(1f, 10f)) }
    var mainDestination by remember(initialMainDestination) { mutableStateOf(initialMainDestination) }
    var selectedEndGoal by remember(initialEndGoal) { mutableStateOf(initialEndGoal) }
    var selectedStyle by remember(initialStyle) { mutableStateOf(initialStyle) }
    var selectedDirection by remember(initialDirection) { mutableStateOf(initialDirection) }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = motoTheme.surface) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = tripsTeal.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, tripsTeal),
                    shape = CircleShape,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Loop,
                            contentDescription = null,
                            tint = tripsTeal,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = trRes(R.string.nav_nearby_trips),
                        color = Color.White,
                        fontWeight = FontWeight.Black,
                        fontSize = 17.sp
                    )
                    Text(
                        text = trRes(R.string.nav_nearby_trips_subtitle),
                        color = Color.LightGray,
                        fontSize = 12.sp
                    )
                }
            }

            if (originLabel != null) {
                Surface(
                    color = tripsTeal.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, tripsTeal.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Place,
                            contentDescription = null,
                            tint = tripsTeal,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = originLabel.ifBlank { tr("Selected Point", "Vybraný bod", "จุดที่เลือก") },
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            onClick = onClearOrigin,
                            color = motoTheme.background,
                            border = BorderStroke(1.dp, motoTheme.secondary.copy(alpha = 0.7f)),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MyLocation,
                                    contentDescription = null,
                                    tint = motoTheme.secondary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "GPS",
                                    color = motoTheme.secondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // Ride Style
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = trRes(R.string.nav_roundtrip_style),
                    color = TelemetryIceCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RoundtripStyle.entries.forEach { style ->
                        val isSelected = selectedStyle == style
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedStyle = style },
                            label = {
                                Text(
                                    text = style.localizedLabel(appLang),
                                    fontSize = 11.5.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tripsTeal.copy(alpha = 0.24f),
                                selectedLabelColor = tripsTeal,
                                containerColor = CarbonObsidianBg,
                                labelColor = Color.LightGray
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSelected,
                                borderColor = TitaniumBorder,
                                selectedBorderColor = tripsTeal
                            )
                        )
                    }
                }
            }

            // Mode Toggle (By Distance / By Time) + Slider + Quick Presets
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !useDuration,
                        onClick = { useDuration = false },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Straighten,
                                contentDescription = null,
                                tint = if (!useDuration) tripsTeal else Color.LightGray,
                                modifier = Modifier.size(14.dp)
                            )
                        },
                        label = {
                            Text(
                                text = trRes(R.string.roadtrip_mode_distance),
                                fontSize = 11.5.sp,
                                fontWeight = if (!useDuration) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tripsTeal.copy(alpha = 0.22f),
                            selectedLabelColor = tripsTeal,
                            containerColor = CarbonObsidianBg,
                            labelColor = Color.LightGray
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = !useDuration,
                            borderColor = TitaniumBorder,
                            selectedBorderColor = tripsTeal
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = useDuration,
                        onClick = { useDuration = true },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Schedule,
                                contentDescription = null,
                                tint = if (useDuration) tripsTeal else Color.LightGray,
                                modifier = Modifier.size(14.dp)
                            )
                        },
                        label = {
                            Text(
                                text = trRes(R.string.roadtrip_mode_duration),
                                fontSize = 11.5.sp,
                                fontWeight = if (useDuration) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tripsTeal.copy(alpha = 0.22f),
                            selectedLabelColor = tripsTeal,
                            containerColor = CarbonObsidianBg,
                            labelColor = Color.LightGray
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = useDuration,
                            borderColor = TitaniumBorder,
                            selectedBorderColor = tripsTeal
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }

                if (!useDuration) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = trRes(R.string.nav_roundtrip_distance),
                            color = TelemetryIceCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = UnitFormatter.formatDistance(distanceKm.toDouble(), distanceUnit, decimals = 0),
                            color = tripsTeal,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Slider(
                        value = distanceKm.toFloat(),
                        onValueChange = { raw ->
                            distanceKm = ((raw / 10f).roundToInt() * 10).coerceIn(20, 600)
                        },
                        valueRange = 20f..600f,
                        colors = SliderDefaults.colors(
                            thumbColor = tripsTeal,
                            activeTrackColor = tripsTeal,
                            inactiveTrackColor = TitaniumBorder
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(120, 220, 320, 450).forEach { presetKm ->
                            val isPreset = distanceKm == presetKm
                            FilterChip(
                                selected = isPreset,
                                onClick = { distanceKm = presetKm },
                                label = {
                                    Text(
                                        text = UnitFormatter.formatDistance(presetKm.toDouble(), distanceUnit, decimals = 0),
                                        fontSize = 11.sp,
                                        fontWeight = if (isPreset) FontWeight.Bold else FontWeight.Medium,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = tripsTeal.copy(alpha = 0.22f),
                                    selectedLabelColor = tripsTeal,
                                    containerColor = CarbonObsidianBg,
                                    labelColor = Color.LightGray
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = isPreset,
                                    borderColor = TitaniumBorder,
                                    selectedBorderColor = tripsTeal
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = trRes(R.string.roadtrip_mode_duration),
                            color = TelemetryIceCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = formatDurationHoursLabel(durationHours),
                            color = tripsTeal,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Slider(
                        value = durationHours,
                        onValueChange = { raw ->
                            durationHours = ((raw * 2f).roundToInt() / 2f).coerceIn(1f, 10f)
                        },
                        valueRange = 1f..10f,
                        colors = SliderDefaults.colors(
                            thumbColor = tripsTeal,
                            activeTrackColor = tripsTeal,
                            inactiveTrackColor = TitaniumBorder
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(2f, 4f, 5f, 6f).forEach { presetHours ->
                            val isPreset = abs(durationHours - presetHours) < 0.05f
                            FilterChip(
                                selected = isPreset,
                                onClick = { durationHours = presetHours },
                                label = {
                                    Text(
                                        text = "${presetHours.toInt()}h",
                                        fontSize = 11.sp,
                                        fontWeight = if (isPreset) FontWeight.Bold else FontWeight.Medium,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = tripsTeal.copy(alpha = 0.22f),
                                    selectedLabelColor = tripsTeal,
                                    containerColor = CarbonObsidianBg,
                                    labelColor = Color.LightGray
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = isPreset,
                                    borderColor = TitaniumBorder,
                                    selectedBorderColor = tripsTeal
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Finish at (End Goal)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = trRes(R.string.roadtrip_finish_at),
                    color = TelemetryIceCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RoundtripEndGoal.entries.forEach { goal ->
                        val isSelected = selectedEndGoal == goal
                        val goalIcon = when (goal) {
                            RoundtripEndGoal.LOOP_TO_START -> Icons.Default.Loop
                            RoundtripEndGoal.CAFE -> Icons.Default.LocalCafe
                            RoundtripEndGoal.FOOD -> Icons.Default.Restaurant
                            RoundtripEndGoal.VIEWPOINT -> Icons.Default.Landscape
                            RoundtripEndGoal.SIGHTS -> Icons.Default.AccountBalance
                            RoundtripEndGoal.OTHER -> Icons.Default.Explore
                        }
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedEndGoal = goal },
                            leadingIcon = {
                                Icon(
                                    imageVector = goalIcon,
                                    contentDescription = null,
                                    tint = if (isSelected) tripsTeal else Color.LightGray,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = goal.labelForCode(appLang.code),
                                    fontSize = 11.5.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tripsTeal.copy(alpha = 0.24f),
                                selectedLabelColor = tripsTeal,
                                containerColor = CarbonObsidianBg,
                                labelColor = Color.LightGray
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSelected,
                                borderColor = TitaniumBorder,
                                selectedBorderColor = tripsTeal
                            )
                        )
                    }
                }
            }

            if (selectedEndGoal == RoundtripEndGoal.LOOP_TO_START || selectedEndGoal == RoundtripEndGoal.OTHER) {
                // Optional Main Destination Anchor
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = trRes(R.string.roadtrip_main_destination),
                        color = TelemetryIceCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        color = CarbonObsidianBg,
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (mainDestination != null) tripsTeal else TitaniumBorder
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (mainDestination != null) Icons.Default.Star else Icons.Default.Explore,
                                contentDescription = null,
                                tint = if (mainDestination != null) WarningGold else Color.LightGray,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = mainDestination?.name?.ifBlank { null }
                                    ?: trRes(R.string.roadtrip_auto_scenic_anchor),
                                color = if (mainDestination != null) Color.White else Color.LightGray,
                                fontSize = 12.sp,
                                fontWeight = if (mainDestination != null) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (mainDestination != null) {
                                IconButton(
                                    onClick = { mainDestination = null },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = tr("Clear", "Vymazať", "ล้าง"),
                                        tint = Color.LightGray,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val isMapCenterSelected = mainDestination?.id == "anchor_map_center"
                        FilterChip(
                            selected = isMapCenterSelected,
                            onClick = {
                                val coords = String.format(Locale.US, "%.3f, %.3f", mapCenterLat, mapCenterLon)
                                mainDestination = RouteWaypoint(
                                    id = "anchor_map_center",
                                    latitude = mapCenterLat,
                                    longitude = mapCenterLon,
                                    name = appLang.pick(
                                        "Map Center ($coords)",
                                        "Stred mapy ($coords)",
                                        "กึ่งกลางแผนที่ ($coords)"
                                    ),
                                    iconCategory = MapPinCategory.FAVORITE.name
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.MyLocation,
                                    contentDescription = null,
                                    tint = if (isMapCenterSelected) tripsTeal else Color.LightGray,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = trRes(R.string.roadtrip_use_map_center),
                                    fontSize = 11.sp,
                                    fontWeight = if (isMapCenterSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tripsTeal.copy(alpha = 0.22f),
                                selectedLabelColor = tripsTeal,
                                containerColor = CarbonObsidianBg,
                                labelColor = Color.LightGray
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isMapCenterSelected,
                                borderColor = TitaniumBorder,
                                selectedBorderColor = tripsTeal
                            )
                        )
                        if (selectedPinTarget != null) {
                            val isPinSelected = mainDestination?.id == "anchor_selected_pin"
                            FilterChip(
                                selected = isPinSelected,
                                onClick = {
                                    mainDestination = RouteWaypoint(
                                        id = "anchor_selected_pin",
                                        latitude = selectedPinTarget.latitude,
                                        longitude = selectedPinTarget.longitude,
                                        name = selectedPinTarget.title.ifBlank {
                                            appLang.pick("Selected Pin", "Vybraný bod", "หมุดที่เลือก")
                                        },
                                        iconCategory = selectedPinTarget.category.name
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Place,
                                        contentDescription = null,
                                        tint = if (isPinSelected) RacingAmberPrimary else Color.LightGray,
                                        modifier = Modifier.size(14.dp)
                                    )
                                },
                                label = {
                                    Text(
                                        text = tr("Use Selected Pin", "Použiť vybraný bod", "ใช้หมุดที่เลือก"),
                                        fontSize = 11.sp,
                                        fontWeight = if (isPinSelected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = motoTheme.primary.copy(alpha = 0.22f),
                                    selectedLabelColor = motoTheme.primary,
                                    containerColor = motoTheme.background,
                                    labelColor = Color.LightGray
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = isPinSelected,
                                    borderColor = motoTheme.border,
                                    selectedBorderColor = motoTheme.primary
                                )
                            )
                        }
                    }
                }
            }

            // Direction + No Borders
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = trRes(R.string.nav_roundtrip_direction),
                    color = motoTheme.secondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    RoundtripDirection.entries.forEach { dir ->
                        val isSelected = selectedDirection == dir
                        val dirLabel = when (dir) {
                            RoundtripDirection.ANY -> dir.localizedLabel(appLang)
                            RoundtripDirection.NORTH -> "N"
                            RoundtripDirection.EAST -> "E"
                            RoundtripDirection.SOUTH -> "S"
                            RoundtripDirection.WEST -> "W"
                        }
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedDirection = dir },
                            label = {
                                Text(
                                    text = dirLabel,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tripsTeal.copy(alpha = 0.22f),
                                selectedLabelColor = tripsTeal,
                                containerColor = CarbonObsidianBg,
                                labelColor = Color.LightGray
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSelected,
                                borderColor = TitaniumBorder,
                                selectedBorderColor = tripsTeal
                            )
                        )
                    }
                    FilterChip(
                        selected = avoidBorders,
                        onClick = { onToggleAvoidBorders(!avoidBorders) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.PublicOff,
                                contentDescription = null,
                                tint = if (avoidBorders) RacingAmberPrimary else Color.LightGray,
                                modifier = Modifier.size(14.dp)
                            )
                        },
                        label = {
                            Text(
                                text = trRes(R.string.nav_border_avoid_enabled),
                                fontSize = 11.5.sp,
                                fontWeight = if (avoidBorders) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = RacingAmberPrimary.copy(alpha = 0.22f),
                            selectedLabelColor = RacingAmberPrimary,
                            containerColor = CarbonObsidianBg,
                            labelColor = Color.LightGray
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = avoidBorders,
                            borderColor = TitaniumBorder,
                            selectedBorderColor = RacingAmberPrimary
                        )
                    )
                }
            }

            Button(
                onClick = {
                    onGenerate(
                        distanceKm,
                        useDuration,
                        durationHours,
                        mainDestination,
                        selectedStyle,
                        selectedDirection,
                        avoidBorders,
                        selectedEndGoal
                    )
                },
                enabled = !isGenerating,
                colors = ButtonDefaults.buttonColors(containerColor = tripsTeal),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
            ) {
                if (isGenerating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.Black
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                } else {
                    Icon(
                        imageVector = Icons.Default.Loop,
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = trRes(R.string.nav_roundtrip_generate),
                    color = Color.Black,
                    fontWeight = FontWeight.Black,
                    fontSize = 14.sp
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RoadTripDetailsSheet(
    planned: PlannedRoute,
    option: RoundtripOption,
    distanceUnit: DistanceUnit,
    overlayPalette: MapOverlayPalette,
    onSaveTrip: () -> Unit = {},
    onStartNavigation: () -> Unit,
    onDismiss: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val outboundTeal = Color(0xFF00BFA5)
    val returnAmber = Color(0xFFFF6D00)
    val uniqPct = planned.uniquenessPercentage
    val uniqColor = if (uniqPct >= 80) ApexEmeraldGreen else motoTheme.primary
    val plannedStopCount = remember(planned.stops) { planned.stops.count { it.isPlannedStop } }
    val passByHighlights = remember(planned.stops) {
        planned.stops.filter { it.triggerType == RouteStopTriggerType.HIGHLIGHT }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = motoTheme.surface) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header: Route title + Outbound / Return legend chips
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = planned.title.ifBlank { option.route.name },
                    color = Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 17.sp
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        color = outboundTeal.copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, outboundTeal),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(outboundTeal)
                            )
                            Text(
                                text = trRes(R.string.roadtrip_outbound_leg),
                                color = outboundTeal,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Surface(
                        color = returnAmber.copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, returnAmber),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(returnAmber)
                            )
                            Text(
                                text = trRes(R.string.roadtrip_return_leg),
                                color = returnAmber,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    if (option.directionLabel.isNotBlank()) {
                        Surface(
                            color = CarbonObsidianBg,
                            border = BorderStroke(1.dp, overlayPalette.border),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = option.directionLabel,
                                color = Color.LightGray,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            // "Why This Route" Summary Card
            Surface(
                color = CarbonObsidianBg,
                border = BorderStroke(1.dp, outboundTeal.copy(alpha = 0.55f)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = outboundTeal,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = trRes(R.string.roadtrip_why_this_route),
                            color = outboundTeal,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Black
                        )
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        RoadTripStatChip(
                            label = trRes(R.string.nav_roundtrip_distance),
                            value = UnitFormatter.formatDistance(planned.totalDistanceKm, distanceUnit, decimals = 1),
                            accentColor = TelemetryIceCyan
                        )
                        RoadTripStatChip(
                            label = trRes(R.string.roadtrip_saddle_time),
                            value = formatMinutesCompact(planned.ridingDurationMin),
                            accentColor = Color.White
                        )
                        RoadTripStatChip(
                            label = trRes(R.string.roadtrip_total_with_breaks),
                            value = formatMinutesCompact(planned.totalDurationMin),
                            accentColor = outboundTeal
                        )
                        RoadTripStatChip(
                            label = trRes(R.string.roadtrip_unique_roads, uniqPct),
                            value = "$uniqPct%",
                            accentColor = uniqColor
                        )
                        RoadTripStatChip(
                            label = tr("Stops", "Zastávky", "จุดแวะพัก"),
                            value = "$plannedStopCount",
                            accentColor = RacingAmberPrimary
                        )
                    }

                    if (planned.highlights.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            planned.highlights.forEach { bullet ->
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 6.dp)
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(outboundTeal)
                                    )
                                    Text(
                                        text = bullet,
                                        color = Color.LightGray,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Vertical Stop Timeline
            if (planned.legs.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = trRes(R.string.roadtrip_stop_timeline),
                        color = TelemetryIceCyan,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        color = CarbonObsidianBg,
                        border = BorderStroke(1.dp, TitaniumBorder),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            // Start node
                            val startColor = parseHexColorSafe(MapPinCategory.START.badgeColorHex)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    color = startColor.copy(alpha = 0.22f),
                                    border = BorderStroke(1.dp, startColor),
                                    shape = CircleShape,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = MapPinCategory.START.composeIcon(),
                                            contentDescription = null,
                                            tint = startColor,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = planned.legs.first().fromName.ifBlank { tr("Start", "Štart", "จุดเริ่มต้น") },
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "0 km",
                                    color = Color.LightGray,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }

                            planned.legs.forEach { leg ->
                                val legColor = if (leg.isReturnLeg) returnAmber else outboundTeal
                                val legDistLabel = UnitFormatter.formatDistance(leg.distanceKm, distanceUnit, decimals = 1)
                                val legTimeLabel = formatMinutesCompact(leg.ridingDurationMin)

                                // Connector segment
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(IntrinsicSize.Min),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(28.dp)
                                            .fillMaxHeight(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .fillMaxHeight()
                                                .defaultMinSize(minHeight = 28.dp)
                                                .background(legColor)
                                        )
                                    }
                                    Surface(
                                        color = legColor.copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, legColor.copy(alpha = 0.45f)),
                                        shape = RoundedCornerShape(999.dp),
                                        modifier = Modifier.padding(vertical = 5.dp)
                                    ) {
                                        Text(
                                            text = "▸ $legDistLabel • $legTimeLabel",
                                            color = legColor,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }

                                // Destination node of this leg
                                val stop = leg.stop
                                if (stop != null) {
                                    val pinCat = routeStopCategoryToPinCategory(stop.category)
                                    val stopColor = parseHexColorSafe(pinCat.badgeColorHex)
                                    Row(
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Surface(
                                            color = stopColor.copy(alpha = 0.22f),
                                            border = BorderStroke(1.dp, stopColor),
                                            shape = CircleShape,
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = pinCat.composeIcon(),
                                                    contentDescription = null,
                                                    tint = stopColor,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = stop.name,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 13.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = UnitFormatter.formatDistance(stop.distanceFromStartKm, distanceUnit, decimals = 1),
                                                    color = TelemetryIceCyan,
                                                    fontSize = 10.5.sp,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            }
                                            if (stop.reason.isNotBlank()) {
                                                Text(
                                                    text = stop.reason,
                                                    color = Color.LightGray,
                                                    fontSize = 11.5.sp,
                                                    lineHeight = 15.sp
                                                )
                                            }
                                            if (leg.breakAfterMin > 0) {
                                                Surface(
                                                    color = RacingAmberPrimary.copy(alpha = 0.18f),
                                                    border = BorderStroke(1.dp, RacingAmberPrimary.copy(alpha = 0.7f)),
                                                    shape = RoundedCornerShape(999.dp),
                                                    modifier = Modifier.padding(top = 2.dp)
                                                ) {
                                                    Text(
                                                        text = trRes(R.string.roadtrip_break_min, leg.breakAfterMin),
                                                        color = RacingAmberPrimary,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    // Finish node
                                    val finishColor = parseHexColorSafe(MapPinCategory.FINISH.badgeColorHex)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Surface(
                                            color = finishColor.copy(alpha = 0.22f),
                                            border = BorderStroke(1.dp, finishColor),
                                            shape = CircleShape,
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = MapPinCategory.FINISH.composeIcon(),
                                                    contentDescription = null,
                                                    tint = finishColor,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = leg.toName.ifBlank { tr("Finish", "Cieľ", "จุดหมาย") },
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = UnitFormatter.formatDistance(planned.totalDistanceKm, distanceUnit, decimals = 1),
                                            color = ApexEmeraldGreen,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Pass-by Highlights
            if (passByHighlights.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = trRes(R.string.roadtrip_passby_highlights),
                        color = TelemetryIceCyan,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        passByHighlights.forEach { stop ->
                            val pinCat = routeStopCategoryToPinCategory(stop.category)
                            val catColor = parseHexColorSafe(pinCat.badgeColorHex)
                            Surface(
                                color = CarbonObsidianBg,
                                border = BorderStroke(1.dp, TitaniumBorder),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Surface(
                                        color = catColor.copy(alpha = 0.22f),
                                        shape = CircleShape,
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = pinCat.composeIcon(),
                                                contentDescription = null,
                                                tint = catColor,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stop.name,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (stop.reason.isNotBlank()) {
                                            Text(
                                                text = stop.reason,
                                                color = Color.LightGray,
                                                fontSize = 11.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Text(
                                        text = UnitFormatter.formatDistance(stop.distanceFromStartKm, distanceUnit, decimals = 1),
                                        color = TelemetryIceCyan,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Footer: Save Trip + Start Navigation buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onSaveTrip,
                    border = BorderStroke(1.dp, motoTheme.primary),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(0.95f)
                        .height(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.BookmarkAdd,
                        contentDescription = null,
                        tint = motoTheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = tr("Save Trip", "Uložiť výlet", "บันทึกทริป"),
                        color = motoTheme.primary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Button(
                    onClick = onStartNavigation,
                    colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .height(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Navigation,
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = trRes(R.string.nav_start),
                        color = Color.Black,
                        fontWeight = FontWeight.Black,
                        fontSize = 14.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun RoadTripStatChip(
    label: String,
    value: String,
    accentColor: Color
) {
    val motoTheme = LocalMotoTheme.current
    Surface(
        color = motoTheme.surface,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(9.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                text = value,
                color = accentColor,
                fontWeight = FontWeight.Black,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1
            )
            Text(
                text = label,
                color = Color.LightGray,
                fontSize = 9.5.sp,
                maxLines = 1
            )
        }
    }
}

private fun MapPinCategory.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.EN -> labelEn
    AppLang.SK -> labelSk
    AppLang.TH -> when (this) {
        MapPinCategory.CAFE -> "คาเฟ่"
        MapPinCategory.FUEL -> "ปั๊มน้ำมัน"
        MapPinCategory.VIEWPOINT -> "จุดชมวิว"
        MapPinCategory.SIGHTS -> "สถานที่ท่องเที่ยว"
        MapPinCategory.RESTAURANT -> "อาหาร"
        MapPinCategory.HOTEL -> "โรงแรม"
        MapPinCategory.MOTO_SHOP -> "ร้านซ่อมมอเตอร์ไซค์"
        MapPinCategory.PARKING -> "ที่จอดรถ"
        MapPinCategory.HOSPITAL -> "โรงพยาบาล"
        MapPinCategory.START -> "จุดเริ่มต้น"
        MapPinCategory.FINISH -> "จุดหมาย"
        MapPinCategory.WAYPOINT -> "จุดแวะพัก"
        MapPinCategory.SHAPING -> "จุดดึงเส้นทาง"
        MapPinCategory.HOME -> "บ้าน"
        MapPinCategory.FAVORITE -> "รายการโปรด"
        MapPinCategory.GENERIC_PIN -> "หมุด"
    }
}

private fun OsmPoiCategory.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.EN -> labelEn
    AppLang.SK -> labelSk
    AppLang.TH -> when (this) {
        OsmPoiCategory.FUEL -> "ปั๊มน้ำมัน"
        OsmPoiCategory.CAFE -> "คาเฟ่"
        OsmPoiCategory.RESTAURANT -> "อาหาร"
        OsmPoiCategory.HOTEL -> "โรงแรม"
        OsmPoiCategory.VIEWPOINT -> "จุดชมวิว"
        OsmPoiCategory.SIGHTS -> "สถานที่ท่องเที่ยว"
        OsmPoiCategory.MOTO_SHOP -> "ร้านมอเตอร์ไซค์"
        OsmPoiCategory.PARKING -> "ที่จอดรถ"
        OsmPoiCategory.HOSPITAL -> "โรงพยาบาล"
    }
}

private fun MotorbikeType.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.EN -> labelEn
    AppLang.SK -> labelSk
    AppLang.TH -> when (this) {
        MotorbikeType.ROAD_SPORT -> "ทางเรียบ / สปอร์ต"
        MotorbikeType.TOURING -> "ทัวร์ริ่ง"
        MotorbikeType.ADVENTURE -> "แอดเวนเจอร์"
        MotorbikeType.ENDURO -> "ออฟโรด / เอนดูโร่"
        MotorbikeType.SCOOTER_URBAN -> "สกู๊ตเตอร์ / ในเมือง"
    }
}

private fun RoutePreviewStyle.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.EN -> labelEn
    AppLang.SK -> labelSk
    AppLang.TH -> when (this) {
        RoutePreviewStyle.FASTEST -> "เร็วที่สุด"
        RoutePreviewStyle.TOURING -> "ทัวร์ริ่งไหลลื่น"
        RoutePreviewStyle.CURVY -> "ถนนโค้งมันส์"
        RoutePreviewStyle.EXTRA_CURVY -> "โค้งจัดเต็ม (ไกลกว่า)"
        RoutePreviewStyle.NICEST -> "สวยที่สุด (ชมวิว)"
        RoutePreviewStyle.NO_ENDURO -> "เลี่ยงทางออฟโรด"
        RoutePreviewStyle.NO_HIGHWAYS -> "เลี่ยงทางหลวง"
        RoutePreviewStyle.ADVENTURE -> "แอดเวนเจอร์ผสม"
        RoutePreviewStyle.GRAVEL_EXPLORER -> "ลุยทางลูกรัง"
        RoutePreviewStyle.MOSTLY_ENDURO -> "เน้นทางออฟโรด"
        RoutePreviewStyle.HARD_ENDURO -> "ฮาร์ดออฟโรด"
    }
}

private fun RoutingProfile.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.EN -> labelEn
    AppLang.SK -> labelSk
    AppLang.TH -> when (this) {
        RoutingProfile.MOTO_TWISTY -> "เส้นทางโค้งมอเตอร์ไซค์"
        RoutingProfile.MOTO_FAST -> "มอเตอร์ไซค์ทางเร็ว / ทัวร์ริ่ง"
        RoutingProfile.OFFROAD_ENDURO -> "ออฟโรด / ลูกรัง"
        RoutingProfile.BICYCLE_TREKKING -> "ขับขี่สบาย / จักรยาน / เทรล"
        RoutingProfile.SHORTEST -> "สั้นที่สุด (BRouter ออฟไลน์)"
        RoutingProfile.CAR_FASTEST -> "รถยนต์ (เร็วที่สุด / ทางด่วน)"
        RoutingProfile.CAR_SHORTEST -> "รถยนต์ (ไม่เสียค่าผ่านทาง / ชมวิว)"
    }
}

private fun ComputedRoute.localizedOptionLabel(appLang: AppLang): String = when (appLang) {
    AppLang.SK -> optionLabelSk
    AppLang.EN -> optionLabelEn
    AppLang.TH -> {
        val byStyle = styleCode.takeIf { it.isNotBlank() }
            ?.let { RoutePreviewStyle.fromCode(it)?.localizedLabel(AppLang.TH) }
        when {
            byStyle != null -> byStyle
            optionLabelEn.equals("Custom Mix", ignoreCase = true) -> "ผสมเส้นทางเอง"
            optionLabelEn.equals("Direct (Beeline)", ignoreCase = true) -> "เส้นตรง (ไม่ตามถนน)"
            optionLabelEn.equals("User Defined", ignoreCase = true) -> "กำหนดเอง"
            optionLabelEn.startsWith("Alternative ", ignoreCase = true) ->
                "ทางเลือก ${optionLabelEn.removePrefix("Alternative ").trim()}"
            else -> optionLabelEn
        }
    }
}.ifBlank {
    RoutingProfile.fromCode(profileCode).localizedLabel(appLang)
}

private fun RoundtripStyle.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.EN -> labelEn
    AppLang.SK -> labelSk
    AppLang.TH -> when (this) {
        RoundtripStyle.CURVY -> "ถนนโค้ง"
        RoundtripStyle.SCENIC -> "ชมวิว"
        RoundtripStyle.ADVENTURE -> "แอดเวนเจอร์"
        RoundtripStyle.ENDURO -> "ออฟโรด"
    }
}

private fun RoundtripDirection.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.EN -> labelEn
    AppLang.SK -> labelSk
    AppLang.TH -> when (this) {
        RoundtripDirection.ANY -> "ทุกทิศ"
        RoundtripDirection.NORTH -> "เหนือ"
        RoundtripDirection.EAST -> "ตะวันออก"
        RoundtripDirection.SOUTH -> "ใต้"
        RoundtripDirection.WEST -> "ตะวันตก"
    }
}

private fun MapColorPreset.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.EN -> labelEn
    AppLang.SK -> labelSk
    AppLang.TH -> when (this) {
        MapColorPreset.DEFAULT -> "มาตรฐาน"
        MapColorPreset.DARK_NIGHT -> "กลางคืนเข้ม"
        MapColorPreset.HIGH_CONTRAST -> "คอนทราสต์สูง"
        MapColorPreset.TOPO_WARM -> "ภูมิประเทศโทนอุ่น"
        MapColorPreset.MOTO_AMBER -> "Kurve อำพัน"
        MapColorPreset.CUSTOM -> "กำหนดเอง"
    }
}

private fun MapSourceOption.localizedTitle(appLang: AppLang): String = when (appLang) {
    AppLang.SK -> titleSk
    AppLang.EN -> titleEn
    AppLang.TH -> when (id) {
        MapStyleBuilder.SOURCE_OUTDOOR_TOURING -> "Outdoor Touring (สไตล์ Mapy)"
        MapStyleBuilder.SOURCE_OPENFREEMAP_LIBERTY -> "OpenFreeMap Liberty (เวกเตอร์)"
        MapStyleBuilder.SOURCE_OPENFREEMAP_BRIGHT -> "OpenFreeMap Bright (เวกเตอร์)"
        MapStyleBuilder.SOURCE_OPENFREEMAP_POSITRON -> "OpenFreeMap Positron (มินิมอล)"
        MapStyleBuilder.SOURCE_OSM_STANDARD -> "OpenStreetMap มาตรฐาน"
        MapStyleBuilder.SOURCE_OPENTOPOMAP -> "OpenTopoMap (ภูมิประเทศและเส้นชั้นความสูง)"
        else -> titleEn.replace(" (Offline)", " (ออฟไลน์)")
    }
}

private fun MapSourceOption.localizedSubtitle(appLang: AppLang): String = when (appLang) {
    AppLang.SK -> subtitleSk
    AppLang.EN -> subtitleEn
    AppLang.TH -> when (id) {
        MapStyleBuilder.SOURCE_OUTDOOR_TOURING -> "แผนที่ภูเขาแรเงา ยอดเขา และ POI จาก OSM ทันที"
        MapStyleBuilder.SOURCE_OPENFREEMAP_LIBERTY -> "แผนที่เวกเตอร์ OSM ออนไลน์คมชัด ฟรีและเร็ว"
        MapStyleBuilder.SOURCE_OPENFREEMAP_BRIGHT -> "แผนที่เวกเตอร์กลางวันอ่านง่ายชัดเจน"
        MapStyleBuilder.SOURCE_OPENFREEMAP_POSITRON -> "แผนที่เวกเตอร์เรียบง่าย เน้นเส้นทางให้เด่นชัด"
        MapStyleBuilder.SOURCE_OSM_STANDARD -> "ไทล์แผนที่ OSM คลาสสิกทั่วโลก"
        MapStyleBuilder.SOURCE_OPENTOPOMAP -> "แผนที่ภูมิประเทศ เนินเขา เส้นทาง และเส้นชั้นความสูง"
        else -> when {
            subtitleEn.startsWith("Offline Mapsforge .map") ->
                subtitleEn.replace("Offline Mapsforge .map", "แผนที่ออฟไลน์ Mapsforge .map")
            subtitleEn.startsWith("Offline Raster Pack") ->
                subtitleEn.replace("Offline Raster Pack", "ชุดแผนที่แรสเตอร์ออฟไลน์")
            subtitleEn.startsWith("Offline PMTiles") ->
                subtitleEn.replace("Offline PMTiles", "แผนที่ออฟไลน์ PMTiles")
            subtitleEn.startsWith("Custom MapLibre JSON style") ->
                subtitleEn.replace("Custom MapLibre JSON style", "สไตล์ MapLibre JSON กำหนดเอง")
            subtitleEn == "Offline OpenFreeMap Vector Pack" ->
                "ชุดแผนที่เวกเตอร์ออฟไลน์ OpenFreeMap"
            else -> subtitleEn
        }
    }
}

private fun localizedNetworkBlockMessage(result: NetworkCheckResult, appLang: AppLang): String = when (appLang) {
    AppLang.SK -> NetworkPolicyGuard.blockMessage(result, true)
    AppLang.EN -> NetworkPolicyGuard.blockMessage(result, false)
    AppLang.TH -> when (result) {
        NetworkCheckResult.ALLOWED -> ""
        NetworkCheckResult.BLOCKED_FULL_OFFLINE ->
            "เปิดโหมดออฟไลน์เต็มรูปแบบอยู่ — บล็อกการรับส่งข้อมูลและการดาวน์โหลดออนไลน์"
        NetworkCheckResult.BLOCKED_WIFI_ONLY ->
            "จำกัดการดาวน์โหลดเฉพาะ Wi-Fi เท่านั้น กรุณาเชื่อมต่อ Wi-Fi หรือเปลี่ยนการตั้งค่า"
    }
}
