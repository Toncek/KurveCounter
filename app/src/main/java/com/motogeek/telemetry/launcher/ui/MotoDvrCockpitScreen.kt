package com.motogeek.telemetry.launcher.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.RoundaboutLeft
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.data.local.MotorcycleEntity
import com.motogeek.telemetry.data.local.PlannedRouteEntity
import com.motogeek.telemetry.data.local.VehicleProfileType
import com.motogeek.telemetry.domain.ble.BleTelemetrySnapshot
import com.motogeek.telemetry.domain.ble.Obd2BatteryHealth
import com.motogeek.telemetry.domain.ble.Obd2ConnectionState
import com.motogeek.telemetry.domain.ble.Obd2EngineThermalState
import com.motogeek.telemetry.domain.ble.Obd2Protocol
import com.motogeek.telemetry.domain.maps.MapColorConfig
import com.motogeek.telemetry.domain.maps.MapColorPreset
import com.motogeek.telemetry.domain.maps.MapRenderOptions
import com.motogeek.telemetry.domain.maps.MapVisualTheme
import com.motogeek.telemetry.domain.maps.OfflineMapManager
import com.motogeek.telemetry.domain.maps.ResolvedMapStyle
import com.motogeek.telemetry.domain.navigation.ActiveNavigationUiState
import com.motogeek.telemetry.domain.poi.OsmFreeSearchClient
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.domain.routing.SavedRouteHelper
import com.motogeek.telemetry.domain.dsp.LeanAngleFilterPolicy
import com.motogeek.telemetry.launcher.ActiveNavEngine
import com.motogeek.telemetry.launcher.DvrHomeLayoutMode
import com.motogeek.telemetry.launcher.DvrHomeLayoutPolicy
import com.motogeek.telemetry.launcher.FastResumeSnapshot
import com.motogeek.telemetry.launcher.LauncherModeManager
import com.motogeek.telemetry.launcher.MotoMediaNotificationListener
import com.motogeek.telemetry.launcher.OemDvrBridge
import com.motogeek.telemetry.launcher.OemNavBarBridge
import com.motogeek.telemetry.launcher.OemNavCommand
import com.motogeek.telemetry.launcher.OemSystemBridge
import com.motogeek.telemetry.launcher.OemTelemetryState
import com.motogeek.telemetry.launcher.OemTpmsPolicy
import com.motogeek.telemetry.service.DistanceUnit
import com.motogeek.telemetry.service.LiveTelemetryState
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.service.SettingsSnapshot
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.MainViewModel
import com.motogeek.telemetry.ui.collectAsStatePausable
import com.motogeek.telemetry.ui.components.KurveMapLibreView
import com.motogeek.telemetry.ui.components.MapCameraCommand
import com.motogeek.telemetry.ui.theme.LocalMotoTheme
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Immutable
data class PhysicalMmScaler(val h: (Float) -> Dp, val v: (Float) -> Dp)

@Immutable
private data class DvrMapPaneModel(
    val theme: MapVisualTheme,
    val resolvedStyle: ResolvedMapStyle,
    val colorConfig: MapColorConfig,
    val renderOptions: MapRenderOptions,
    val centerLat: Double,
    val centerLon: Double,
    val zoomLevel: Double,
    val userHeadingDeg: Double?,
    val bearingDeg: Double,
    val speedKmh: Double,
    val isRiding: Boolean,
    val isNavigating: Boolean,
    val autoZoomBySpeed: Boolean,
    val distanceToNextManeuverMeters: Double,
    val routePoints: List<RoutePoint>,
    val traversedRoutePointIndex: Int,
    val cameraCommand: MapCameraCommand?,
    val thermalMaxFps: Int,
    val showIntro: Boolean,
    val isOffRoute: Boolean,
    val nextTurnType: String,
    val maneuverDist: String,
    val maneuverInstruction: String,
    val etaDist: String,
    val etaTime: String,
    val etaTargetLabel: String = "",
    val osmPoiPins: List<PoiResultItem> = emptyList()
)

@Immutable
private data class DvrMapPaneActions(
    val onOpenNav: () -> Unit,
    val onOpenAppDrawer: () -> Unit,
    val onFirstMapFrameRendered: (() -> Unit)? = null,
    val onStopKurveNav: (() -> Unit)? = null
)

@Composable
fun rememberMmScaler(): PhysicalMmScaler {
    val metrics = LocalContext.current.resources.displayMetrics
    val density = LocalDensity.current
    val pxPerMmX = metrics.xdpi.takeIf { it > 60f }?.div(25.4f) ?: (metrics.density * 6.3f)
    val pxPerMmY = metrics.ydpi.takeIf { it > 60f }?.div(25.4f) ?: (metrics.density * 6.3f)
    return remember(pxPerMmX, pxPerMmY, density) {
        PhysicalMmScaler(
            h = { mm -> with(density) { (mm * pxPerMmX).toDp() } },
            v = { mm -> with(density) { (mm * pxPerMmY).toDp() } }
        )
    }
}

@Composable
private fun rememberWifiConnectionState(): Pair<Boolean, String?> {
    val context = LocalContext.current
    var state by remember(context) {
        val wifi = NetworkPolicyGuard.isConnectedToWifi(context)
        mutableStateOf(wifi to if (wifi) OemSystemBridge.currentWifiSsid(context) else null)
    }
    DisposableEffect(context) {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            onDispose { }
        } else {
            val refresh = {
                val wifi = NetworkPolicyGuard.isConnectedToWifi(context)
                state = wifi to if (wifi) OemSystemBridge.currentWifiSsid(context) else null
            }
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = refresh()
                override fun onLost(network: Network) = refresh()
                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refresh()
            }
            val registered = runCatching {
                cm.registerDefaultNetworkCallback(callback)
                true
            }.getOrDefault(false)
            onDispose {
                if (registered) {
                    runCatching { cm.unregisterNetworkCallback(callback) }
                }
            }
        }
    }
    return state
}

/**
 * Glove-first asymmetric 38/62 split cockpit home screen for `dvrLauncher` (1440x720 @ 240dpi).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MotoDvrCockpitScreen(
    viewModel: MainViewModel,
    oemState: OemTelemetryState,
    cameraCommand: MapCameraCommand?,
    onOpenCockpit: () -> Unit,
    onOpenNav: () -> Unit,
    onNavigateRoute: (String) -> Unit,
    onToggleRide: () -> Unit,
    oemSystemBridge: OemSystemBridge? = null,
    isNightMap: Boolean? = null,
    uiFrozen: Boolean = false,
    initialSnapshot: FastResumeSnapshot? = null,
    onFirstMapFrameRendered: (() -> Unit)? = null,
    onStopKurveNav: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val resolvedBridge = remember(oemSystemBridge, context) {
        oemSystemBridge ?: OemSystemBridge(
            context = context.applicationContext,
            ioScope = coroutineScope,
            onEmergencyFlushRequested = {}
        )
    }

    val telemetryState by viewModel.liveTelemetryState.collectAsStatePausable(uiFrozen)
    val bleState by viewModel.bleTelemetryManager.snapshot.collectAsStatePausable(uiFrozen)
    val navState by viewModel.navigationController.state.collectAsStatePausable(uiFrozen)
    val settings by viewModel.settingsSnapshot.collectAsState()
    val activeVehicle by viewModel.activeMotorcycle.collectAsState(initial = null)
    val savedRoutes by viewModel.plannedRoutes.collectAsState()
    val activeRouteEnrichedPois by viewModel.activeRouteEnrichedPois.collectAsState()
    val mediaState by MotoMediaNotificationListener.deckState.collectAsStatePausable(uiFrozen)
    val isMediaListenerConnected by MotoMediaNotificationListener.isConnected.collectAsState()
    val (isWifiConnected, currentWifiSsid) = rememberWifiConnectionState()

    var showIntro by remember { mutableStateOf(false) }

    LaunchedEffect(oemState.accWakeEpoch) {
        if (oemState.accWakeEpoch > 0) {
            viewModel.bleTelemetryManager.reconnectObd2Now()
        }
    }

    LaunchedEffect(telemetryState.crashDetectedEpochMs) {
        if (telemetryState.crashDetectedEpochMs != null && LauncherModeManager.hasOemDvrCamera(context)) {
            OemDvrBridge.triggerLockVideo(context)
        }
    }

    MotoDvrCockpitContent(
        viewModel = viewModel,
        resolvedBridge = resolvedBridge,
        telemetryState = telemetryState,
        bleState = bleState,
        navState = navState,
        settings = settings,
        activeVehicle = activeVehicle,
        savedRoutes = savedRoutes,
        activeRouteEnrichedPois = activeRouteEnrichedPois,
        oemState = oemState,
        mediaState = mediaState,
        cameraCommand = cameraCommand,
        showIntro = showIntro,
        isMediaListenerConnected = isMediaListenerConnected,
        isWifiConnected = isWifiConnected,
        currentWifiSsid = currentWifiSsid,
        isNightMap = isNightMap,
        initialSnapshot = initialSnapshot,
        onOpenCockpit = onOpenCockpit,
        onOpenNav = onOpenNav,
        onNavigateRoute = onNavigateRoute,
        onToggleRide = onToggleRide,
        onSetShowIntro = { showIntro = it },
        onFirstMapFrameRendered = onFirstMapFrameRendered,
        onStopKurveNav = onStopKurveNav
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun MotoDvrCockpitContent(
    viewModel: MainViewModel,
    resolvedBridge: OemSystemBridge,
    telemetryState: LiveTelemetryState,
    bleState: BleTelemetrySnapshot,
    navState: ActiveNavigationUiState,
    settings: SettingsSnapshot,
    activeVehicle: MotorcycleEntity?,
    savedRoutes: List<PlannedRouteEntity>,
    activeRouteEnrichedPois: List<PoiResultItem>,
    oemState: OemTelemetryState,
    mediaState: com.motogeek.telemetry.launcher.MediaDeckUiState,
    cameraCommand: MapCameraCommand?,
    showIntro: Boolean,
    isMediaListenerConnected: Boolean,
    isWifiConnected: Boolean,
    currentWifiSsid: String?,
    isNightMap: Boolean?,
    initialSnapshot: FastResumeSnapshot?,
    onOpenCockpit: () -> Unit,
    onOpenNav: () -> Unit,
    onNavigateRoute: (String) -> Unit,
    onToggleRide: () -> Unit,
    onSetShowIntro: (Boolean) -> Unit,
    onFirstMapFrameRendered: (() -> Unit)?,
    onStopKurveNav: (() -> Unit)?
) {
    val context = LocalContext.current
    val mm = rememberMmScaler()
    val motoTheme = LocalMotoTheme.current
    val hasOemDvrCamera = remember(context) { LauncherModeManager.hasOemDvrCamera(context) }
    val bikeBadgeLabel = remember(activeVehicle, motoTheme.type) {
        activeVehicle?.displayName?.takeIf { it.isNotBlank() }?.uppercase(Locale.US)
            ?: motoTheme.type.labelEn.uppercase(Locale.US)
    }
    var mapFirstFrameReady by remember { mutableStateOf(false) }
    var appDrawerMode by remember { mutableIntStateOf(0) }
    var showClipManager by remember { mutableStateOf(false) }
    var showObdDialog by remember { mutableStateOf(false) }
    val oemNavEvent by OemNavBarBridge.events.collectAsState()
    LaunchedEffect(oemNavEvent?.seq) {
        val event = oemNavEvent ?: return@LaunchedEffect
        if (!OemNavBarBridge.consumeForCockpit(event.seq)) return@LaunchedEffect
        when (event.command) {
            OemNavCommand.GO_HOME -> {
                appDrawerMode = 0
                showClipManager = false
                showObdDialog = false
            }
            OemNavCommand.TOGGLE_APP_DRAWER -> {
                appDrawerMode = if (appDrawerMode == 2 && !event.forceOpenIfFromSubRoute) 0 else 2
                showClipManager = false
                showObdDialog = false
            }
            OemNavCommand.OPEN_APP_DRAWER -> {
                appDrawerMode = 2
                showClipManager = false
                showObdDialog = false
            }
            OemNavCommand.CLOSE_APP_DRAWER -> appDrawerMode = 0
        }
    }
    val homeLayoutMode = DvrHomeLayoutPolicy.fromCode(settings.dvrHomeLayoutMode)

    val audioManager = remember(context) {
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    var currentVolPct by remember { mutableIntStateOf(readMusicVolumePct(audioManager)) }
    var lastLockTapMs by remember { mutableLongStateOf(0L) }
    var showSavedFeedback by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        currentVolPct = readMusicVolumePct(audioManager)
    }

    LaunchedEffect(lastLockTapMs) {
        if (lastLockTapMs > 0L) {
            showSavedFeedback = true
            delay(2_500L)
            showSavedFeedback = false
        }
    }

    // Back button never exits the dedicated launcher home screen.
    BackHandler(enabled = true) {
        when {
            showObdDialog -> showObdDialog = false
            showClipManager -> showClipManager = false
            appDrawerMode != 0 -> appDrawerMode = 0
        }
    }

    val effectiveTelemetryState = rememberEffectiveTelemetryForCockpit(telemetryState)
    val hasLiveGps = effectiveTelemetryState.latitude.isFinite() &&
        effectiveTelemetryState.longitude.isFinite() &&
        (abs(effectiveTelemetryState.latitude) > 0.0001 || abs(effectiveTelemetryState.longitude) > 0.0001)
    val segSec = oemState.dvrSegmentSec.coerceAtLeast(0)
    val dvrSegmentLabel = String.format(Locale.US, "%02d:%02d", segSec / 60, segSec % 60)
    val isOnHomeWifi = settings.dvrHomeWifiSsid.isNotBlank() &&
        currentWifiSsid.equals(settings.dvrHomeWifiSsid, ignoreCase = true)

    val railModel = remember(
        effectiveTelemetryState,
        bleState,
        oemState,
        mediaState,
        hasLiveGps,
        isMediaListenerConnected,
        isWifiConnected,
        isOnHomeWifi,
        dvrSegmentLabel,
        showSavedFeedback,
        currentVolPct,
        hasOemDvrCamera,
        bikeBadgeLabel
    ) {
        buildDvrRailTelemetryModel(
            telemetryState = effectiveTelemetryState,
            bleState = bleState,
            oemState = oemState,
            mediaState = mediaState,
            hasLiveGps = hasLiveGps,
            isMediaListenerConnected = isMediaListenerConnected,
            isWifiConnected = isWifiConnected,
            isOnHomeWifi = isOnHomeWifi,
            dvrSegmentLabel = dvrSegmentLabel,
            showSavedFeedback = showSavedFeedback,
            currentVolPct = currentVolPct,
            hasOemDvrCamera = hasOemDvrCamera,
            bikeBadgeLabel = bikeBadgeLabel
        )
    }

    val railActions = remember(context, audioManager, onOpenCockpit, onToggleRide) {
        DvrRailActions(
            onLockVideo = {
                OemDvrBridge.triggerLockVideo(context)
                lastLockTapMs = System.currentTimeMillis()
            },
            onToggleCameraPreview = { OemDvrBridge.toggleFullPreview(context) },
            onVolumeDown = {
                currentVolPct = adjustMusicVolumePct(audioManager, AudioManager.ADJUST_LOWER)
            },
            onVolumeUp = {
                currentVolPct = adjustMusicVolumePct(audioManager, AudioManager.ADJUST_RAISE)
            },
            onOpenObd = { showObdDialog = true },
            onOpenCockpit = onOpenCockpit,
            onToggleRide = onToggleRide
        )
    }

    val mapModel = rememberDvrMapPaneModel(
        offlineMapManager = viewModel.offlineMapManager,
        osmFreeSearchClient = viewModel.osmFreeSearchClient,
        activeVehicle = activeVehicle,
        telemetryState = effectiveTelemetryState,
        navState = navState,
        settings = settings,
        thermalTargetMapFps = oemState.thermalTargetMapFps,
        cameraCommand = cameraCommand,
        showIntro = showIntro,
        hasLiveGps = hasLiveGps,
        isNightMap = isNightMap,
        initialSnapshot = initialSnapshot,
        activeRouteEnrichedPois = activeRouteEnrichedPois
    )

    val mapActions = remember(onOpenNav, onFirstMapFrameRendered, onStopKurveNav, viewModel) {
        DvrMapPaneActions(
            onOpenNav = onOpenNav,
            onOpenAppDrawer = { appDrawerMode = 1 },
            onFirstMapFrameRendered = {
                mapFirstFrameReady = true
                onFirstMapFrameRendered?.invoke()
            },
            onStopKurveNav = onStopKurveNav ?: { viewModel.stopNavigation() }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(motoTheme.background)
            .semantics { testTagsAsResourceId = true }
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = mm.h(1.2f), vertical = mm.v(1.2f)),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.5f))
        ) {
            MotoDvrHomeRail(
                modifier = Modifier.weight(homeLayoutMode.leftRailWeight),
                homeLayoutMode = homeLayoutMode,
                mm = mm,
                model = railModel,
                actions = railActions
            )

            MotoDvrMapPane(
                modifier = Modifier.weight(homeLayoutMode.mapWeight),
                mm = mm,
                model = mapModel,
                actions = mapActions
            )
        }

        MotoDvrBootProgressHost(
            mapFirstFrameReady = mapFirstFrameReady,
            dvrRecording = oemState.dvrRecording,
            gpsLocked = hasLiveGps,
            bootIndex = oemState.accWakeEpoch,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(horizontal = mm.h(1.2f), vertical = mm.v(0.6f))
        )

        MotoDvrCockpitDialogs(
            viewModel = viewModel,
            resolvedBridge = resolvedBridge,
            isRiding = telemetryState.isRiding,
            bleState = bleState,
            oemState = oemState,
            savedRoutes = savedRoutes,
            isMediaListenerConnected = isMediaListenerConnected,
            showAppDrawer = appDrawerMode != 0,
            allAppsOnly = appDrawerMode == 2,
            showClipManager = showClipManager,
            showObdDialog = showObdDialog,
            showIntro = showIntro,
            onDismissAppDrawer = { appDrawerMode = 0 },
            onDismissClipManager = { showClipManager = false },
            onDismissObdDialog = { showObdDialog = false },
            onOpenClipManager = { showClipManager = true },
            onOpenObd = { showObdDialog = true },
            onReplayIntro = { onSetShowIntro(true) },
            onFinishIntro = {
                VStromIntroSession.playedThisProcess = true
                onSetShowIntro(false)
            },
            onNavigateRoute = onNavigateRoute,
            onToggleRide = onToggleRide,
            onOpenCockpit = onOpenCockpit
        )
    }
}

@Composable
private fun rememberDvrMapPaneModel(
    offlineMapManager: OfflineMapManager,
    osmFreeSearchClient: OsmFreeSearchClient,
    activeVehicle: MotorcycleEntity?,
    telemetryState: LiveTelemetryState,
    navState: ActiveNavigationUiState,
    settings: SettingsSnapshot,
    thermalTargetMapFps: Int,
    cameraCommand: MapCameraCommand?,
    showIntro: Boolean,
    hasLiveGps: Boolean,
    isNightMap: Boolean?,
    initialSnapshot: FastResumeSnapshot?,
    activeRouteEnrichedPois: List<PoiResultItem> = emptyList()
): DvrMapPaneModel {
    val resolvedIsNight = isNightMap ?: (settings.themeMode.code != "DAY")
    val isOffroadProfile = activeVehicle?.resolvedProfileType() == VehicleProfileType.MOTO_OFFROAD
    val fallbackMapTheme = when {
        isOffroadProfile && resolvedIsNight -> MapVisualTheme.OFFROAD_TOPO
        resolvedIsNight -> MapVisualTheme.NIGHT
        else -> MapVisualTheme.DAY
    }
    val effectivePresetCode = if (settings.mapColorPreset == "DEFAULT") {
        if (resolvedIsNight) MapColorPreset.DARK_NIGHT.code else MapColorPreset.DEFAULT.code
    } else {
        settings.mapColorPreset
    }
    val colorConfig = remember(
        effectivePresetCode,
        settings.routeLineColorHex,
        settings.mapHueRotateDeg,
        settings.mapSaturation,
        settings.mapContrast,
        settings.mapBrightness
    ) {
        MapColorConfig(
            presetCode = effectivePresetCode,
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
        offlineMapManager.resolveMapStyle(
            selectedSourceId = settings.selectedMapSourceId,
            fallbackTheme = fallbackMapTheme,
            colorConfig = colorConfig,
            options = renderOptions
        )
    }
    val mapsforgeCenter = remember(resolvedStyle.sourceId) {
        offlineMapManager.resolveMapCenterForSource(resolvedStyle.sourceId)
    }
    val snapshotLat = initialSnapshot?.lastLat?.takeIf { it.isFinite() && it in -85.0..85.0 }
    val snapshotLon = initialSnapshot?.lastLon?.takeIf { it.isFinite() && it in -180.0..180.0 }
    val useSnapshotCamera = !hasLiveGps && snapshotLat != null && snapshotLon != null
    val centerLat = when {
        hasLiveGps -> telemetryState.latitude
        useSnapshotCamera -> snapshotLat!!
        settings.lastKnownGpsLat.isFinite() -> settings.lastKnownGpsLat
        mapsforgeCenter != null -> mapsforgeCenter.first
        else -> 48.1486
    }
    val centerLon = when {
        hasLiveGps -> telemetryState.longitude
        useSnapshotCamera -> snapshotLon!!
        settings.lastKnownGpsLon.isFinite() -> settings.lastKnownGpsLon
        mapsforgeCenter != null -> mapsforgeCenter.second
        else -> 17.1077
    }
    val zoomLevel = if (useSnapshotCamera) {
        initialSnapshot?.lastZoom?.toDouble()?.takeIf { it.isFinite() && it in 2.0..21.0 } ?: 14.0
    } else {
        14.0
    }
    val cachedPolylinePoints = remember(initialSnapshot) {
        if (initialSnapshot?.activeNavEngine == ActiveNavEngine.KURVE_BROUTER) {
            initialSnapshot.kurveNav?.cachedPolyline
                ?.filter { it.lat.isFinite() && it.lon.isFinite() }
                ?.map { RoutePoint(latitude = it.lat, longitude = it.lon) }
                .orEmpty()
        } else {
            emptyList()
        }
    }
    val effectiveRoutePoints = if (!navState.isNavigating && cachedPolylinePoints.isNotEmpty()) {
        cachedPolylinePoints
    } else {
        navState.routePoints
    }
    val effectiveTraversedIdx = if (!navState.isNavigating && cachedPolylinePoints.isNotEmpty()) {
        initialSnapshot?.kurveNav?.lastRouteProgressIndex ?: 0
    } else {
        navState.currentRoutePointIndex
    }
    val userHeadingDeg = telemetryState.bearingDeg.takeIf {
        it.isFinite() && telemetryState.currentSpeedKmh >= 2.0
    }
    val maneuverDist = if (navState.isNavigating) {
        PoiResultItem.formatMetersCompact(navState.distanceToNextManeuverMeters, settings.distanceUnit).ifBlank { "--" }
    } else ""
    val maneuverInstruction = if (navState.isNavigating) {
        navState.nextInstruction?.text?.takeIf { it.isNotBlank() }
            ?: navState.routeName.ifBlank { "Follow route" }
    } else ""
    val etaDist = if (navState.isNavigating) {
        UnitFormatter.formatDistance(navState.effectiveNextWaypointDistanceMeters / 1000.0, settings.distanceUnit)
    } else ""
    val etaTime = if (navState.isNavigating) formatEtaRemaining(navState.effectiveNextWaypointDurationSeconds) else ""
    val etaTargetLabel = if (navState.isNavigating && navState.hasIntermediateWaypoint) {
        navState.nextWaypointName.takeIf { it.isNotBlank() } ?: "WP"
    } else ""
    val cachedSelectedPois = rememberDvrCachedSelectedPois(
        osmFreeSearchClient = osmFreeSearchClient,
        autoShowPoiCategoriesJson = settings.autoShowPoiCategoriesJson,
        autoShowPoiRadiusMeters = settings.autoShowPoiRadiusMeters,
        centerLat = centerLat,
        centerLon = centerLon
    )
    val osmPoiPins = remember(activeRouteEnrichedPois, cachedSelectedPois) {
        (cachedSelectedPois + activeRouteEnrichedPois)
            .filter { it.canPlotOnOsmMap }
            .distinctBy { it.id }
            .take(36)
    }

    return DvrMapPaneModel(
        theme = fallbackMapTheme,
        resolvedStyle = resolvedStyle,
        colorConfig = colorConfig,
        renderOptions = renderOptions,
        centerLat = centerLat,
        centerLon = centerLon,
        zoomLevel = zoomLevel,
        userHeadingDeg = userHeadingDeg,
        bearingDeg = telemetryState.bearingDeg,
        speedKmh = telemetryState.currentSpeedKmh,
        isRiding = telemetryState.isRiding,
        isNavigating = navState.isNavigating,
        autoZoomBySpeed = settings.autoZoomBySpeed,
        distanceToNextManeuverMeters = navState.distanceToNextManeuverMeters,
        routePoints = effectiveRoutePoints,
        traversedRoutePointIndex = effectiveTraversedIdx,
        cameraCommand = cameraCommand,
        thermalMaxFps = thermalTargetMapFps,
        showIntro = showIntro,
        isOffRoute = navState.isOffRoute,
        nextTurnType = navState.nextInstruction?.turnType ?: "STRAIGHT",
        maneuverDist = maneuverDist,
        maneuverInstruction = maneuverInstruction,
        etaDist = etaDist,
        etaTime = etaTime,
        etaTargetLabel = etaTargetLabel,
        osmPoiPins = osmPoiPins
    )
}

@Composable
private fun rememberDvrCachedSelectedPois(
    osmFreeSearchClient: OsmFreeSearchClient,
    autoShowPoiCategoriesJson: String,
    autoShowPoiRadiusMeters: Int,
    centerLat: Double,
    centerLon: Double
): List<PoiResultItem> {
    val selectedCategories = remember(autoShowPoiCategoriesJson) {
        TelemetryPreferences.parseAutoShowPoiCategories(autoShowPoiCategoriesJson)
            .mapNotNull { code -> OsmPoiCategory.entries.firstOrNull { it.code == code } }
            .toSet()
    }
    var cachedPois by remember { mutableStateOf<List<PoiResultItem>>(emptyList()) }
    var lastFetchCenter by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var lastFetchConfig by remember { mutableStateOf<Pair<Set<OsmPoiCategory>, Int>?>(null) }

    LaunchedEffect(selectedCategories, autoShowPoiRadiusMeters, centerLat, centerLon) {
        if (selectedCategories.isEmpty()) {
            cachedPois = emptyList()
            lastFetchCenter = null
            lastFetchConfig = null
            return@LaunchedEffect
        }
        if (!centerLat.isFinite() || !centerLon.isFinite()) return@LaunchedEffect
        val config = selectedCategories to autoShowPoiRadiusMeters
        val prevCenter = lastFetchCenter
        if (lastFetchConfig == config &&
            prevCenter != null &&
            GeoUtils.distanceMeters(prevCenter.first, prevCenter.second, centerLat, centerLon) <= 1_500.0
        ) {
            return@LaunchedEffect
        }
        val loaded = withContext(Dispatchers.IO) {
            osmFreeSearchClient.getCachedPoisInRadius(
                categories = selectedCategories,
                centerLat = centerLat,
                centerLon = centerLon,
                radiusMeters = autoShowPoiRadiusMeters,
                limit = 36
            )
        }
        cachedPois = loaded
        lastFetchCenter = centerLat to centerLon
        lastFetchConfig = config
    }

    return cachedPois
}

@Composable
private fun MotoDvrHomeRail(
    modifier: Modifier,
    homeLayoutMode: DvrHomeLayoutMode,
    mm: PhysicalMmScaler,
    model: DvrRailTelemetryModel,
    actions: DvrRailActions
) {
    when (homeLayoutMode) {
        DvrHomeLayoutMode.ADVENTURE -> AdventureHomeRail(
            modifier = modifier,
            mm = mm,
            model = model,
            actions = actions
        )
        DvrHomeLayoutMode.RACING -> RacingHomeRail(
            modifier = modifier,
            mm = mm,
            model = model,
            actions = actions
        )
        DvrHomeLayoutMode.OFFROAD -> OffroadHomeRail(
            modifier = modifier,
            mm = mm,
            model = model,
            actions = actions
        )
        DvrHomeLayoutMode.CRUISE -> CruiseHomeRail(
            modifier = modifier,
            mm = mm,
            model = model,
            actions = actions
        )
    }
}

@Composable
private fun MotoDvrCockpitDialogs(
    viewModel: MainViewModel,
    resolvedBridge: OemSystemBridge,
    isRiding: Boolean,
    bleState: BleTelemetrySnapshot,
    oemState: OemTelemetryState,
    savedRoutes: List<PlannedRouteEntity>,
    isMediaListenerConnected: Boolean,
    showAppDrawer: Boolean,
    allAppsOnly: Boolean,
    showClipManager: Boolean,
    showObdDialog: Boolean,
    showIntro: Boolean,
    onDismissAppDrawer: () -> Unit,
    onDismissClipManager: () -> Unit,
    onDismissObdDialog: () -> Unit,
    onOpenClipManager: () -> Unit,
    onOpenObd: () -> Unit,
    onReplayIntro: () -> Unit,
    onFinishIntro: () -> Unit,
    onNavigateRoute: (String) -> Unit,
    onToggleRide: () -> Unit,
    onOpenCockpit: () -> Unit
) {
    if (showAppDrawer) {
        AppDrawerOverlay(
            isRiding = isRiding,
            onNavigateRoute = onNavigateRoute,
            onToggleRide = onToggleRide,
            onDismiss = onDismissAppDrawer,
            savedRoutes = savedRoutes,
            onStartSavedRoute = { entity ->
                val decoded = SavedRouteHelper.decodeSavedRoute(entity)
                onDismissAppDrawer()
                if (decoded.route.points.size >= 2) viewModel.startNavigation(decoded.route)
                else onNavigateRoute("planner?routeId=${Uri.encode(entity.routeId)}")
            },
            onOpenClipManager = {
                onDismissAppDrawer()
                onOpenClipManager()
            },
            onOpenObd = {
                onDismissAppDrawer()
                onOpenObd()
            },
            onReplayIntro = {
                onDismissAppDrawer()
                onReplayIntro()
            },
            oemState = oemState,
            isMediaListenerConnected = isMediaListenerConnected,
            initialAllAppsOnly = allAppsOnly
        )
    }
    if (showClipManager) {
        DvrClipManagerDialog(
            oemState = oemState,
            oemSystemBridge = resolvedBridge,
            onDismiss = onDismissClipManager
        )
    }
    if (showObdDialog) {
        Obd2DiagnosticsDialog(
            bleState = bleState,
            bleTelemetryManager = viewModel.bleTelemetryManager,
            onDismiss = onDismissObdDialog,
            onOpenFullDash = {
                onDismissObdDialog()
                onOpenCockpit()
            }
        )
    }
    if (showIntro) {
        VStromStartupOverlay(
            dvrRecording = oemState.dvrRecording,
            tpmsReady = oemState.frontPsi != null && oemState.rearPsi != null,
            onFinished = onFinishIntro
        )
    }
}

@Composable
private fun AdventureHomeRail(
    modifier: Modifier = Modifier,
    mm: PhysicalMmScaler,
    model: DvrRailTelemetryModel,
    actions: DvrRailActions
) {
    // LEFT RAIL: 38% width — Telemetry + DVR + Media
    Column(
        modifier = modifier.fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(mm.v(1.2f))
    ) {
        AdventureTelemetryCard(
            modifier = Modifier.weight(0.40f).fillMaxWidth(),
            mm = mm,
            model = model,
            onOpenCockpit = actions.onOpenCockpit
        )
        AdventureDvrControlsRow(
            modifier = Modifier.weight(0.26f).fillMaxWidth(),
            mm = mm,
            hasOemDvrCamera = model.hasOemDvrCamera,
            dvrRecording = model.dvrRecording,
            dvrSegmentLabel = model.dvrSegmentLabel,
            showSavedFeedback = model.showSavedFeedback,
            isRiding = model.isRiding,
            onLockVideo = actions.onLockVideo,
            onToggleRide = actions.onToggleRide,
            onVolumeDown = actions.onVolumeDown,
            onVolumeUp = actions.onVolumeUp
        )
        AdventureMediaDeckCard(
            modifier = Modifier.weight(0.34f).fillMaxWidth(),
            mm = mm,
            mediaSourceLabel = model.mediaSourceLabel,
            mediaTitle = model.mediaTitle,
            mediaIsPlaying = model.mediaIsPlaying,
            mediaIsAudiobook = model.mediaIsAudiobook,
            isMediaListenerConnected = model.isMediaListenerConnected,
            currentVolPct = model.currentVolPct
        )
    }
}

@Composable
private fun AdventureTelemetryCard(
    modifier: Modifier,
    mm: PhysicalMmScaler,
    model: DvrRailTelemetryModel,
    onOpenCockpit: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val cardBg = motoTheme.surface
    val primary = motoTheme.primary
    val secondary = motoTheme.secondary
    val crimson = Color(0xFFD93025)
    val tpmsWarn = OemTpmsPolicy.isPressureOutOfRange(
        model.frontPsi,
        model.tpmsLowWarnPsi,
        model.tpmsHighWarnPsi
    ) || OemTpmsPolicy.isPressureOutOfRange(
        model.rearPsi,
        model.tpmsLowWarnPsi,
        model.tpmsHighWarnPsi
    )

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(mm.v(2f)))
            .background(cardBg)
            .border(1.5.dp, motoTheme.accentBorder, RoundedCornerShape(mm.v(2f)))
            .clickable(onClick = onOpenCockpit)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(primary)
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = mm.h(2.0f), vertical = mm.v(0.9f)),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "${model.speedKmh}",
                        color = Color.White,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1
                    )
                    Text(
                        text = " km/h",
                        color = motoTheme.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 5.dp)
                    )
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = model.bikeBadgeLabel,
                        color = motoTheme.onPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(primary)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Text(
                        text = if (model.hasLiveGps) "GPS LOCK" else "GPS WAIT",
                        color = if (model.hasLiveGps) Color(0xFF34A853) else motoTheme.textMuted,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = LeanAngleFilterPolicy.formatSignedLean(model.leanAngleDeg),
                        color = primary,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Text(
                        text = "C ${model.cornerCount}",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }

            // Middle Row: Full unclipped TPMS readout + non-clickable STALE badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val tpmsColor = if (tpmsWarn) crimson else secondary
                    val tpmsPrefix = if (model.tpmsLiveThisRide) "● " else ""
                    val fText = model.frontPsi?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
                    val rText = model.rearPsi?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
                    Text(
                        text = "${tpmsPrefix}F $fText  R $rText ${model.tpmsUnit}",
                        color = tpmsColor,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    if (model.tpmsIsStale) {
                        RailStatusPill(
                            label = "STALE",
                            bgColor = motoTheme.warning,
                            textColor = Color.Black
                        )
                    }
                }
            }

            // Non-clickable OBD-II Live Strip
            if (model.hasObd) {
                AdventureObdStrip(model = model)
            }

            // Bottom Row: Crisp non-clickable status text strip (ZERO .clickable modifiers!)
            DvrPassiveStatusStrip(model = model, includeObd = true)
        }
    }
}

@Composable
private fun AdventureObdStrip(model: DvrRailTelemetryModel) {
    val motoTheme = LocalMotoTheme.current
    val primary = motoTheme.primary
    val secondary = motoTheme.secondary
    val crimson = Color(0xFFD93025)
    val rpmVal = model.engineRpm
    val rpmBarFraction = ((rpmVal ?: 0) / 10_500f).coerceIn(0f, 1f)
    val rpmBarColor = when {
        (rpmVal ?: 0) >= 9_500 -> crimson
        (rpmVal ?: 0) >= 8_500 -> Color(0xFFFF6D00)
        (rpmVal ?: 0) >= 7_500 -> motoTheme.warning
        else -> secondary
    }
    val coolantColor = when (model.coolantThermalState) {
        Obd2EngineThermalState.COLD -> Color(0xFF64B5F6)
        Obd2EngineThermalState.WARMING,
        Obd2EngineThermalState.OPTIMAL -> Color.White
        Obd2EngineThermalState.HOT -> motoTheme.warning
        Obd2EngineThermalState.OVERHEAT -> crimson
        Obd2EngineThermalState.UNKNOWN -> Color(0xFFE0E6ED)
    }
    val battColor = when (model.batteryHealth) {
        Obd2BatteryHealth.KEY_ON_CRITICAL, Obd2BatteryHealth.OVERCHARGE -> crimson
        Obd2BatteryHealth.KEY_ON_LOW, Obd2BatteryHealth.CHARGING_LOW -> motoTheme.warning
        else -> Color(0xFF34A853)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(motoTheme.surfaceElevated)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = model.estimatedGear,
                color = motoTheme.onPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(primary)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
            Text(
                text = rpmVal?.let { String.format(Locale.US, "%,d", it) } ?: "--",
                color = if ((rpmVal ?: 0) >= 9_500) crimson else Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1
            )
            Box(
                modifier = Modifier
                    .width(40.dp)
                    .height(7.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(motoTheme.border)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(rpmBarFraction)
                        .fillMaxHeight()
                        .background(rpmBarColor)
                )
            }
        }
        Text(
            text = model.coolantTempC?.let { "${it.roundToInt()}°C" } ?: "--°C",
            color = coolantColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Text(
            text = model.batteryVoltageV?.let { String.format(Locale.US, "%.1fV", it) } ?: "--V",
            color = battColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Text(
            text = model.throttlePct?.let { "${it.roundToInt()}%" } ?: "--%",
            color = secondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        if (model.milOn) {
            Text(
                text = "MIL",
                color = Color.White,
                fontSize = 9.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(crimson)
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
    }
}

@Composable
private fun AdventureDvrControlsRow(
    modifier: Modifier,
    mm: PhysicalMmScaler,
    hasOemDvrCamera: Boolean,
    dvrRecording: Boolean,
    dvrSegmentLabel: String,
    showSavedFeedback: Boolean,
    isRiding: Boolean,
    onLockVideo: () -> Unit,
    onToggleRide: () -> Unit,
    onVolumeDown: () -> Unit,
    onVolumeUp: () -> Unit
) {
    val dvrLabel = when {
        showSavedFeedback -> "SAVED ✓"
        !dvrRecording -> "DVR IDLE"
        else -> "● $dvrSegmentLabel SAVE"
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(mm.h(1.2f))
    ) {
        PrimaryDvrOrRideButton(
            dvrLabel = dvrLabel,
            hasOemDvrCamera = hasOemDvrCamera,
            dvrRecording = dvrRecording,
            showSavedFeedback = showSavedFeedback,
            isRiding = isRiding,
            modifier = Modifier
                .weight(0.46f)
                .testTag("btn_dvr_save"),
            fontSizeSp = 15,
            cornerRadiusDp = 12,
            onLockVideo = onLockVideo,
            onToggleRide = onToggleRide
        )
        GloveVolumeButton(
            label = "VOL -",
            modifier = Modifier.weight(0.27f).testTag("btn_vol_down"),
            onClick = onVolumeDown
        )
        GloveVolumeButton(
            label = "VOL +",
            modifier = Modifier.weight(0.27f).testTag("btn_vol_up"),
            onClick = onVolumeUp
        )
    }
}

@Composable
private fun AdventureMediaDeckCard(
    modifier: Modifier,
    mm: PhysicalMmScaler,
    mediaSourceLabel: String,
    mediaTitle: String,
    mediaIsPlaying: Boolean,
    mediaIsAudiobook: Boolean,
    isMediaListenerConnected: Boolean,
    currentVolPct: Int
) {
    val motoTheme = LocalMotoTheme.current
    val cardBg = motoTheme.surface
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(mm.v(2f)))
            .background(cardBg)
            .border(1.5.dp, motoTheme.accentBorder, RoundedCornerShape(mm.v(2f)))
            .padding(horizontal = mm.h(1.2f), vertical = mm.v(0.8f)),
        verticalArrangement = Arrangement.spacedBy(mm.v(0.6f))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = formatDvrMediaHeader(mediaSourceLabel, mediaTitle),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (!isMediaListenerConnected) {
                Spacer(modifier = Modifier.size(4.dp))
                RailStatusPill(
                    label = "NO SYNC",
                    bgColor = motoTheme.warning,
                    textColor = Color.Black
                )
            }
            Spacer(modifier = Modifier.size(6.dp))
            Text(
                text = "VOL ${currentVolPct}%",
                color = motoTheme.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .heightIn(min = 92.dp),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f))
        ) {
            GloveTransportBtn(
                label = if (mediaIsAudiobook) "-15s" else "⏮",
                modifier = Modifier.weight(1f).testTag("btn_media_prev"),
                onClick = { MotoMediaNotificationListener.prevOrRewind() }
            )
            GloveTransportBtn(
                label = if (mediaIsPlaying) "⏸" else "▶",
                modifier = Modifier.weight(1.15f).testTag("btn_media_play"),
                isPrimary = true,
                onClick = { MotoMediaNotificationListener.playPause() }
            )
            GloveTransportBtn(
                label = if (mediaIsAudiobook) "+30s" else "⏭",
                modifier = Modifier.weight(1f).testTag("btn_media_next"),
                onClick = { MotoMediaNotificationListener.nextOrSkipForward() }
            )
        }
    }
}

@Composable
private fun MotoDvrMapPane(
    modifier: Modifier = Modifier,
    mm: PhysicalMmScaler,
    model: DvrMapPaneModel,
    actions: DvrMapPaneActions
) {
    val motoTheme = LocalMotoTheme.current
    val bg = motoTheme.background

    // RIGHT CANVAS: dynamic map weight (or 100% expanded), FULL height MapLibre
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(mm.v(2f)))
    ) {
        if (!model.showIntro) {
            KurveMapLibreView(
                modifier = Modifier.fillMaxSize(),
                theme = model.theme,
                resolvedStyle = model.resolvedStyle,
                colorConfig = model.colorConfig,
                renderOptions = model.renderOptions,
                centerLat = model.centerLat,
                centerLon = model.centerLon,
                userHeadingDeg = model.userHeadingDeg,
                bearingDeg = model.bearingDeg,
                zoomLevel = model.zoomLevel,
                isNavigating = model.isNavigating,
                isRiding = model.isRiding,
                autoZoomBySpeed = model.autoZoomBySpeed,
                distanceToNextManeuverMeters = model.distanceToNextManeuverMeters,
                nextTurnType = model.nextTurnType,
                routePoints = model.routePoints,
                traversedRoutePointIndex = model.traversedRoutePointIndex,
                osmPoiPins = model.osmPoiPins,
                isPoiFilterActive = model.osmPoiPins.isNotEmpty(),
                speedKmh = model.speedKmh,
                cameraCommand = model.cameraCommand,
                showAttribution = false,
                maxFps = model.thermalMaxFps,
                lowMemoryMode = true,
                thermalMaxFps = model.thermalMaxFps,
                onFirstMapFrameRendered = actions.onFirstMapFrameRendered
            )
        } else {
            Box(Modifier.fillMaxSize().background(bg))
        }

        if (model.isNavigating) {
            MotoDvrNavManeuverBanner(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(horizontal = mm.h(1.4f), vertical = mm.v(1.4f))
                    .widthIn(min = 96.dp, max = mm.h(30.0f)),
                mm = mm,
                maneuverDist = model.maneuverDist,
                instructionText = model.maneuverInstruction,
                turnType = model.nextTurnType,
                isOffRoute = model.isOffRoute,
                onOpenNav = actions.onOpenNav
            )

            MotoDvrBottomLeftEtaPill(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = mm.h(1.4f), vertical = mm.v(1.4f)),
                mm = mm,
                etaDist = model.etaDist,
                etaTime = model.etaTime,
                etaTargetLabel = model.etaTargetLabel
            )

            actions.onStopKurveNav?.let { stopNav ->
                MotoDvrStopNavButton(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(horizontal = mm.h(1.4f), vertical = mm.v(1.4f)),
                    onClick = stopNav
                )
            }
        }

        // Top-right glove map action buttons (matte #E60E1116 fill, >= 108.dp x 94.dp)
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(horizontal = mm.h(1.4f), vertical = mm.v(1.4f)),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.2f)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MapOverlayButton(
                label = "APPS",
                minWidth = 108.dp,
                height = 94.dp,
                modifier = Modifier.testTag("btn_map_apps"),
                onClick = actions.onOpenAppDrawer
            )
            MapOverlayButton(
                label = "NAV",
                minWidth = 108.dp,
                height = 94.dp,
                modifier = Modifier.testTag("btn_map_nav"),
                onClick = actions.onOpenNav
            )
        }
    }
}

@Composable
private fun MotoDvrNavManeuverBanner(
    modifier: Modifier,
    mm: PhysicalMmScaler,
    maneuverDist: String,
    instructionText: String,
    turnType: String?,
    isOffRoute: Boolean,
    onOpenNav: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val primary = motoTheme.primary
    val secondary = motoTheme.secondary
    val crimson = Color(0xFFD93025)

    Row(
        modifier = modifier
            .heightIn(min = 92.dp)
            .clip(RoundedCornerShape(mm.v(1.8f)))
            .background(motoTheme.cardHeaderBg.copy(alpha = 0.90f))
            .border(
                1.5.dp,
                if (isOffRoute) crimson else motoTheme.accentBorder,
                RoundedCornerShape(mm.v(1.8f))
            )
            .clickable(onClick = onOpenNav)
            .padding(horizontal = mm.h(1.4f), vertical = mm.v(1.0f)),
        horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = cockpitManeuverIcon(turnType),
            contentDescription = null,
            tint = if (isOffRoute) crimson else primary,
            modifier = Modifier.size(26.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = maneuverDist,
                    color = secondary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1
                )
                if (isOffRoute) {
                    Text(
                        text = "OFF ROUTE",
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(crimson)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
            Text(
                text = instructionText,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MotoDvrBottomLeftEtaPill(
    modifier: Modifier,
    mm: PhysicalMmScaler,
    etaDist: String,
    etaTime: String,
    etaTargetLabel: String = ""
) {
    val motoTheme = LocalMotoTheme.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(mm.v(1.8f)))
            .background(motoTheme.cardHeaderBg.copy(alpha = 0.90f))
            .border(1.dp, motoTheme.border, RoundedCornerShape(mm.v(1.8f)))
            .padding(horizontal = mm.h(1.6f), vertical = mm.v(1.0f)),
        horizontalArrangement = Arrangement.spacedBy(mm.h(0.9f)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (etaTargetLabel.isNotBlank()) {
            Text(
                text = "→ $etaTargetLabel",
                color = motoTheme.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = mm.h(14f))
            )
            Text(
                text = "•",
                color = motoTheme.textMuted,
                fontSize = 12.sp
            )
        }
        Text(
            text = etaDist,
            color = motoTheme.secondary,
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
        Text(
            text = "•",
            color = motoTheme.textMuted,
            fontSize = 12.sp
        )
        Text(
            text = etaTime,
            color = Color(0xFF34A853),
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
    }
}

private object VStromIntroSession {
    var playedThisProcess = false
}

private fun cockpitManeuverIcon(turnType: String?): ImageVector = when (turnType) {
    "LEFT", "SHARP_LEFT" -> Icons.Default.TurnLeft
    "RIGHT", "SHARP_RIGHT" -> Icons.Default.TurnRight
    "ROUNDABOUT" -> Icons.Default.RoundaboutLeft
    "ARRIVE" -> Icons.Default.Flag
    else -> Icons.Default.Straight
}

private fun formatEtaRemaining(seconds: Long): String {
    val totalMin = (seconds / 60L).coerceAtLeast(1L)
    val hours = totalMin / 60L
    val mins = totalMin % 60L
    return if (hours > 0L) "${hours}h ${mins}m" else "${totalMin} min"
}

@Composable
private fun GloveVolumeButton(
    label: String,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val mm = rememberMmScaler()
    val motoTheme = LocalMotoTheme.current
    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxHeight()
            .heightIn(min = 92.dp)
            .widthIn(min = 84.dp),
        shape = RoundedCornerShape(mm.v(2f)),
        border = BorderStroke(1.5.dp, motoTheme.accentBorder),
        colors = ButtonDefaults.buttonColors(containerColor = motoTheme.surfaceElevated),
        contentPadding = PaddingValues(mm.h(1f))
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

private fun readMusicVolumePct(audioManager: AudioManager?): Int {
    if (audioManager == null) return 0
    val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
    return ((current * 100f) / max).roundToInt().coerceIn(0, 100)
}

private fun adjustMusicVolumePct(audioManager: AudioManager?, direction: Int): Int {
    audioManager?.adjustStreamVolume(
        AudioManager.STREAM_MUSIC,
        direction,
        AudioManager.FLAG_SHOW_UI
    )
    return readMusicVolumePct(audioManager)
}

@Composable
private fun GloveTransportBtn(
    label: String,
    modifier: Modifier,
    isPrimary: Boolean = false,
    onClick: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val container = if (isPrimary) motoTheme.primary else motoTheme.surfaceElevated
    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxHeight()
            .heightIn(min = 92.dp)
            .widthIn(min = 84.dp),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.5.dp, if (isPrimary) motoTheme.primary else motoTheme.accentBorder),
        colors = ButtonDefaults.buttonColors(containerColor = container),
        contentPadding = PaddingValues(0.dp)
    ) {
        Text(
            text = label,
            color = if (isPrimary) motoTheme.onPrimary else Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun MotoDvrBootProgressHost(
    mapFirstFrameReady: Boolean,
    dvrRecording: Boolean,
    gpsLocked: Boolean,
    bootIndex: Int,
    modifier: Modifier = Modifier
) {
    val startMs = remember { SystemClock.elapsedRealtime() }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var readyAtElapsedMs by remember { mutableStateOf<Long?>(null) }
    val currentMapReady by rememberUpdatedState(mapFirstFrameReady)
    val currentDvrRec by rememberUpdatedState(dvrRecording)
    val currentGpsLocked by rememberUpdatedState(gpsLocked)

    LaunchedEffect(mapFirstFrameReady, dvrRecording, gpsLocked) {
        if (readyAtElapsedMs == null && mapFirstFrameReady && dvrRecording && gpsLocked) {
            readyAtElapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
        }
    }

    val state = BootProgressEvaluator.evaluate(
        mapReady = mapFirstFrameReady,
        dvrRecording = dvrRecording,
        gpsLocked = gpsLocked,
        elapsedMs = elapsedMs,
        bootIndex = bootIndex,
        readyAtElapsedMs = readyAtElapsedMs
    )

    LaunchedEffect(state.visible) {
        if (!state.visible) return@LaunchedEffect
        while (true) {
            delay(250L)
            val nowElapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
            elapsedMs = nowElapsed
            val nextReadyAt = readyAtElapsedMs ?: if (
                (currentMapReady && currentDvrRec && currentGpsLocked) ||
                nowElapsed >= BootProgressEvaluator.READY_TIMEOUT_MS
            ) {
                nowElapsed.also { readyAtElapsedMs = it }
            } else {
                null
            }
            val nextState = BootProgressEvaluator.evaluate(
                mapReady = currentMapReady,
                dvrRecording = currentDvrRec,
                gpsLocked = currentGpsLocked,
                elapsedMs = nowElapsed,
                bootIndex = bootIndex,
                readyAtElapsedMs = nextReadyAt
            )
            if (!nextState.visible) break
        }
    }

    if (state.visible) {
        BootProgressHeaderBar(
            state = state,
            modifier = modifier
        )
    }
}

@Composable
private fun MapOverlayButton(
    label: String,
    modifier: Modifier = Modifier,
    minWidth: Dp = 96.dp,
    height: Dp = 94.dp,
    fontSizeSp: Int = 15,
    borderColor: Color? = null,
    borderWidth: Dp = 1.5.dp,
    textColor: Color = Color.White,
    onClick: () -> Unit
) {
    val mm = rememberMmScaler()
    val motoTheme = LocalMotoTheme.current
    Button(
        onClick = onClick,
        modifier = modifier
            .widthIn(min = minWidth)
            .height(height),
        shape = RoundedCornerShape(mm.v(2f)),
        border = BorderStroke(borderWidth, borderColor ?: motoTheme.accentBorder),
        colors = ButtonDefaults.buttonColors(containerColor = motoTheme.surface.copy(alpha = 0.96f)),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = fontSizeSp.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
    }
}
