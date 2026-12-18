package com.motogeek.telemetry.launcher.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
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
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.domain.routing.SavedRouteHelper
import com.motogeek.telemetry.domain.dsp.LeanAngleFilterPolicy
import com.motogeek.telemetry.launcher.DvrHomeLayoutMode
import com.motogeek.telemetry.launcher.DvrHomeLayoutPolicy
import com.motogeek.telemetry.launcher.MotoMediaNotificationListener
import com.motogeek.telemetry.launcher.OemDvrBridge
import com.motogeek.telemetry.launcher.OemSystemBridge
import com.motogeek.telemetry.launcher.OemTelemetryState
import com.motogeek.telemetry.launcher.OemTpmsPolicy
import com.motogeek.telemetry.service.DistanceUnit
import com.motogeek.telemetry.service.LiveTelemetryState
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.service.SettingsSnapshot
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.MainViewModel
import com.motogeek.telemetry.ui.collectAsStatePausable
import com.motogeek.telemetry.ui.components.KurveMapLibreView
import com.motogeek.telemetry.ui.components.MapCameraCommand
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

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
    val userHeadingDeg: Double?,
    val bearingDeg: Double,
    val speedKmh: Double,
    val isNavigating: Boolean,
    val routePoints: List<RoutePoint>,
    val traversedRoutePointIndex: Int,
    val cameraCommand: MapCameraCommand?,
    val thermalMaxFps: Int,
    val mapExpanded: Boolean,
    val showIntro: Boolean,
    val isOffRoute: Boolean,
    val nextTurnType: String?,
    val maneuverDist: String,
    val maneuverInstruction: String,
    val etaDist: String,
    val etaTime: String
)

@Immutable
private data class DvrMapPaneActions(
    val onOpenNav: () -> Unit,
    val onOpenAppDrawer: () -> Unit,
    val onToggleMapExpanded: () -> Unit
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
    uiFrozen: Boolean = false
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
    val mediaState by MotoMediaNotificationListener.deckState.collectAsStatePausable(uiFrozen)
    val isMediaListenerConnected by MotoMediaNotificationListener.isConnected.collectAsState()
    val (isWifiConnected, currentWifiSsid) = rememberWifiConnectionState()

    var showIntro by remember { mutableStateOf(!VStromIntroSession.playedThisProcess) }

    LaunchedEffect(oemState.accWakeEpoch) {
        if (oemState.accWakeEpoch > 0) {
            showIntro = true
            viewModel.bleTelemetryManager.reconnectObd2Now()
        }
    }

    LaunchedEffect(telemetryState.crashDetectedEpochMs) {
        if (telemetryState.crashDetectedEpochMs != null) {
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
        oemState = oemState,
        mediaState = mediaState,
        cameraCommand = cameraCommand,
        showIntro = showIntro,
        isMediaListenerConnected = isMediaListenerConnected,
        isWifiConnected = isWifiConnected,
        currentWifiSsid = currentWifiSsid,
        isNightMap = isNightMap,
        onOpenCockpit = onOpenCockpit,
        onOpenNav = onOpenNav,
        onNavigateRoute = onNavigateRoute,
        onToggleRide = onToggleRide,
        onSetShowIntro = { showIntro = it }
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
    oemState: OemTelemetryState,
    mediaState: com.motogeek.telemetry.launcher.MediaDeckUiState,
    cameraCommand: MapCameraCommand?,
    showIntro: Boolean,
    isMediaListenerConnected: Boolean,
    isWifiConnected: Boolean,
    currentWifiSsid: String?,
    isNightMap: Boolean?,
    onOpenCockpit: () -> Unit,
    onOpenNav: () -> Unit,
    onNavigateRoute: (String) -> Unit,
    onToggleRide: () -> Unit,
    onSetShowIntro: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val mm = rememberMmScaler()
    var mapExpanded by remember { mutableStateOf(false) }
    var showAppDrawer by remember { mutableStateOf(false) }
    var showClipManager by remember { mutableStateOf(false) }
    var showObdDialog by remember { mutableStateOf(false) }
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
            showAppDrawer -> showAppDrawer = false
        }
    }

    val hasLiveGps = telemetryState.latitude.isFinite() &&
        telemetryState.longitude.isFinite() &&
        (abs(telemetryState.latitude) > 0.0001 || abs(telemetryState.longitude) > 0.0001)
    val segSec = oemState.dvrSegmentSec.coerceAtLeast(0)
    val dvrSegmentLabel = String.format(Locale.US, "%02d:%02d", segSec / 60, segSec % 60)
    val isOnHomeWifi = settings.dvrHomeWifiSsid.isNotBlank() &&
        currentWifiSsid.equals(settings.dvrHomeWifiSsid, ignoreCase = true)

    val railModel = remember(
        telemetryState,
        bleState,
        oemState,
        mediaState,
        hasLiveGps,
        isMediaListenerConnected,
        isWifiConnected,
        isOnHomeWifi,
        dvrSegmentLabel,
        showSavedFeedback,
        currentVolPct
    ) {
        val obd2 = bleState.obd2
        val coolantC = obd2?.coolantTempC
        val coolantThermal = obd2?.thermalState
            ?.takeIf { it != Obd2EngineThermalState.UNKNOWN }
            ?: Obd2Protocol.classifyEngineThermalState(coolantC)
        DvrRailTelemetryModel(
            speedKmh = telemetryState.currentSpeedKmh.roundToInt().coerceAtLeast(0),
            leanAngleDeg = telemetryState.leanAngleDeg,
            peakLeanLeftDeg = telemetryState.peakLeanLeftDeg,
            peakLeanRightDeg = telemetryState.peakLeanRightDeg,
            cornerCount = telemetryState.leftCorners + telemetryState.rightCorners,
            altitudeMeters = telemetryState.altitudeMeters,
            bearingDeg = telemetryState.bearingDeg,
            hasLiveGps = hasLiveGps,
            frontPsi = oemState.frontPsi,
            rearPsi = oemState.rearPsi,
            tpmsUnit = oemState.tpmsUnit,
            tpmsLowWarnPsi = oemState.tpmsLowWarnPsi,
            tpmsHighWarnPsi = oemState.tpmsHighWarnPsi,
            tpmsLiveThisRide = oemState.tpmsLiveThisRide,
            tpmsIsStale = oemState.tpmsIsStale,
            socTempC = oemState.socTempC,
            cpuTempStatus = oemState.cpuTempStatus,
            thermalTier = oemState.thermalTier,
            adbWifiEnabled = oemState.adbWifiEnabled,
            isOnHomeWifi = isOnHomeWifi,
            cam1Online = oemState.cam1Online,
            sdFreeGb = oemState.sdFreeGb,
            isWifiConnected = isWifiConnected,
            dvrRecording = oemState.dvrRecording,
            dvrSegmentLabel = dvrSegmentLabel,
            showSavedFeedback = showSavedFeedback,
            currentVolPct = currentVolPct,
            hasObd = bleState.obdConnectionState == Obd2ConnectionState.CONNECTED || obd2 != null,
            engineRpm = obd2?.engineRpm,
            peakRpm = obd2?.peakRpm,
            estimatedGear = obd2?.estimatedGear ?: "-",
            coolantTempC = coolantC,
            coolantThermalState = coolantThermal,
            batteryVoltageV = obd2?.batteryVoltageV ?: obd2?.controlModuleVoltageV,
            batteryHealth = obd2?.batteryHealth ?: Obd2BatteryHealth.UNKNOWN,
            throttlePct = obd2?.throttlePct,
            milOn = obd2?.milOn == true,
            mediaSourceLabel = mediaState.sourceLabel,
            mediaTitle = mediaState.title,
            mediaIsPlaying = mediaState.isPlaying,
            mediaIsAudiobook = mediaState.isAudiobook,
            mediaPackageName = mediaState.packageName,
            isMediaListenerConnected = isMediaListenerConnected
        )
    }

    val railActions = remember(context, audioManager, onOpenCockpit) {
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
            onOpenCockpit = onOpenCockpit
        )
    }

    val mapModel = rememberDvrMapPaneModel(
        offlineMapManager = viewModel.offlineMapManager,
        activeVehicle = activeVehicle,
        telemetryState = telemetryState,
        navState = navState,
        settings = settings,
        thermalTargetMapFps = oemState.thermalTargetMapFps,
        cameraCommand = cameraCommand,
        mapExpanded = mapExpanded,
        showIntro = showIntro,
        hasLiveGps = hasLiveGps,
        isNightMap = isNightMap
    )

    val mapActions = remember(onOpenNav) {
        DvrMapPaneActions(
            onOpenNav = onOpenNav,
            onOpenAppDrawer = { showAppDrawer = true },
            onToggleMapExpanded = { mapExpanded = !mapExpanded }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF090B0E))
            .semantics { testTagsAsResourceId = true }
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = mm.h(1.2f), vertical = mm.v(1.2f)),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.5f))
        ) {
            if (!mapExpanded) {
                MotoDvrHomeRail(
                    modifier = Modifier.weight(homeLayoutMode.leftRailWeight),
                    homeLayoutMode = homeLayoutMode,
                    mm = mm,
                    model = railModel,
                    actions = railActions
                )
            }

            MotoDvrMapPane(
                modifier = Modifier.weight(if (mapExpanded) 1f else homeLayoutMode.mapWeight),
                mm = mm,
                model = mapModel,
                actions = mapActions
            )
        }

        MotoDvrCockpitDialogs(
            viewModel = viewModel,
            resolvedBridge = resolvedBridge,
            isRiding = telemetryState.isRiding,
            bleState = bleState,
            oemState = oemState,
            savedRoutes = savedRoutes,
            isMediaListenerConnected = isMediaListenerConnected,
            showAppDrawer = showAppDrawer,
            showClipManager = showClipManager,
            showObdDialog = showObdDialog,
            showIntro = showIntro,
            onDismissAppDrawer = { showAppDrawer = false },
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
    activeVehicle: MotorcycleEntity?,
    telemetryState: LiveTelemetryState,
    navState: ActiveNavigationUiState,
    settings: SettingsSnapshot,
    thermalTargetMapFps: Int,
    cameraCommand: MapCameraCommand?,
    mapExpanded: Boolean,
    showIntro: Boolean,
    hasLiveGps: Boolean,
    isNightMap: Boolean?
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
    val centerLat = when {
        hasLiveGps -> telemetryState.latitude
        settings.lastKnownGpsLat.isFinite() -> settings.lastKnownGpsLat
        mapsforgeCenter != null -> mapsforgeCenter.first
        else -> 48.1486
    }
    val centerLon = when {
        hasLiveGps -> telemetryState.longitude
        settings.lastKnownGpsLon.isFinite() -> settings.lastKnownGpsLon
        mapsforgeCenter != null -> mapsforgeCenter.second
        else -> 17.1077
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
        UnitFormatter.formatDistance(navState.remainingDistanceMeters / 1000.0, settings.distanceUnit)
    } else ""
    val etaTime = if (navState.isNavigating) formatEtaRemaining(navState.remainingDurationSeconds) else ""

    return DvrMapPaneModel(
        theme = fallbackMapTheme,
        resolvedStyle = resolvedStyle,
        colorConfig = colorConfig,
        renderOptions = renderOptions,
        centerLat = centerLat,
        centerLon = centerLon,
        userHeadingDeg = userHeadingDeg,
        bearingDeg = telemetryState.bearingDeg,
        speedKmh = telemetryState.currentSpeedKmh,
        isNavigating = navState.isNavigating,
        routePoints = navState.routePoints,
        traversedRoutePointIndex = navState.currentRoutePointIndex,
        cameraCommand = cameraCommand,
        thermalMaxFps = thermalTargetMapFps,
        mapExpanded = mapExpanded,
        showIntro = showIntro,
        isOffRoute = navState.isOffRoute,
        nextTurnType = navState.nextInstruction?.turnType,
        maneuverDist = maneuverDist,
        maneuverInstruction = maneuverInstruction,
        etaDist = etaDist,
        etaTime = etaTime
    )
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
            isMediaListenerConnected = isMediaListenerConnected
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
            dvrRecording = model.dvrRecording,
            dvrSegmentLabel = model.dvrSegmentLabel,
            showSavedFeedback = model.showSavedFeedback,
            onLockVideo = actions.onLockVideo,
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
    val cardBg = Color(0xFF13171E)
    val amber = Color(0xFFFFD100)
    val cyan = Color(0xFF12B5CB)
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
            .border(1.5.dp, Color(0x66FFD100), RoundedCornerShape(mm.v(2f)))
            .clickable(onClick = onOpenCockpit)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(amber)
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
                        color = Color(0xFFB8C2D0),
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
                        text = "V-STROM 650",
                        color = Color.Black,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(amber)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Text(
                        text = if (model.hasLiveGps) "GPS LOCK" else "GPS WAIT",
                        color = if (model.hasLiveGps) Color(0xFF34A853) else Color(0xFFB8C2D0),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = LeanAngleFilterPolicy.formatSignedLean(model.leanAngleDeg),
                        color = amber,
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
                    val tpmsColor = if (tpmsWarn) crimson else cyan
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
                            bgColor = amber,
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
    val amber = Color(0xFFFFD100)
    val cyan = Color(0xFF12B5CB)
    val crimson = Color(0xFFD93025)
    val rpmVal = model.engineRpm
    val rpmBarFraction = ((rpmVal ?: 0) / 10_500f).coerceIn(0f, 1f)
    val rpmBarColor = when {
        (rpmVal ?: 0) >= 9_500 -> crimson
        (rpmVal ?: 0) >= 8_500 -> Color(0xFFFF6D00)
        (rpmVal ?: 0) >= 7_500 -> amber
        else -> cyan
    }
    val coolantColor = when (model.coolantThermalState) {
        Obd2EngineThermalState.COLD -> Color(0xFF64B5F6)
        Obd2EngineThermalState.WARMING,
        Obd2EngineThermalState.OPTIMAL -> Color.White
        Obd2EngineThermalState.HOT -> amber
        Obd2EngineThermalState.OVERHEAT -> crimson
        Obd2EngineThermalState.UNKNOWN -> Color(0xFFE0E6ED)
    }
    val battColor = when (model.batteryHealth) {
        Obd2BatteryHealth.KEY_ON_CRITICAL, Obd2BatteryHealth.OVERCHARGE -> crimson
        Obd2BatteryHealth.KEY_ON_LOW, Obd2BatteryHealth.CHARGING_LOW -> amber
        else -> Color(0xFF34A853)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF1A202B))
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
                color = Color.Black,
                fontSize = 14.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(amber)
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
                    .background(Color(0xFF2B3442))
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
            color = cyan,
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
    dvrRecording: Boolean,
    dvrSegmentLabel: String,
    showSavedFeedback: Boolean,
    onLockVideo: () -> Unit,
    onVolumeDown: () -> Unit,
    onVolumeUp: () -> Unit
) {
    val amber = Color(0xFFFFD100)
    val crimson = Color(0xFFD93025)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(mm.h(1.2f))
    ) {
        Button(
            onClick = onLockVideo,
            modifier = Modifier
                .weight(0.46f)
                .fillMaxHeight()
                .heightIn(min = 92.dp)
                .widthIn(min = 84.dp)
                .testTag("btn_dvr_save"),
            shape = RoundedCornerShape(mm.v(2f)),
            colors = ButtonDefaults.buttonColors(
                containerColor = when {
                    showSavedFeedback -> Color(0xFF1E8E3E)
                    dvrRecording -> crimson
                    else -> Color(0xFF474E59)
                }
            ),
            contentPadding = PaddingValues(mm.h(1f))
        ) {
            Text(
                text = when {
                    showSavedFeedback -> "SAVED ✓"
                    !dvrRecording -> "DVR IDLE"
                    else -> "● $dvrSegmentLabel SAVE"
                },
                color = if (!showSavedFeedback && !dvrRecording) amber else Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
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
    val cardBg = Color(0xFF13171E)
    val amber = Color(0xFFFFD100)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(mm.v(2f)))
            .background(cardBg)
            .border(1.5.dp, Color(0x66FFD100), RoundedCornerShape(mm.v(2f)))
            .padding(horizontal = mm.h(1.2f), vertical = mm.v(0.8f)),
        verticalArrangement = Arrangement.spacedBy(mm.v(0.6f))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$mediaSourceLabel: $mediaTitle",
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
                    bgColor = amber,
                    textColor = Color.Black
                )
            }
            Spacer(modifier = Modifier.size(6.dp))
            Text(
                text = "VOL ${currentVolPct}%",
                color = Color(0xFFB8C2D0),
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
                container = Color(0xFFFFD100),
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
    val bg = Color(0xFF090B0E)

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
                isNavigating = model.isNavigating,
                routePoints = model.routePoints,
                traversedRoutePointIndex = model.traversedRoutePointIndex,
                speedKmh = model.speedKmh,
                cameraCommand = model.cameraCommand,
                showAttribution = false,
                maxFps = model.thermalMaxFps,
                lowMemoryMode = true,
                thermalMaxFps = model.thermalMaxFps
            )
        } else {
            Box(Modifier.fillMaxSize().background(bg))
        }

        if (model.isNavigating) {
            MotoDvrNavManeuverBanner(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(horizontal = mm.h(1.4f), vertical = mm.v(1.4f))
                    .widthIn(min = 96.dp, max = if (model.mapExpanded) mm.h(50.0f) else mm.h(30.0f)),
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
                etaTime = model.etaTime
            )
        }

        // Top-right glove map action buttons (matte #E60E1116 fill, 94.dp x >=96.dp)
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(horizontal = mm.h(1.4f), vertical = mm.v(1.4f)),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.2f)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MapOverlayButton(
                label = "APPS",
                modifier = Modifier.testTag("btn_map_apps"),
                onClick = actions.onOpenAppDrawer
            )
            MapOverlayButton(
                label = "NAV",
                modifier = Modifier.testTag("btn_map_nav"),
                onClick = actions.onOpenNav
            )
            MapOverlayButton(
                label = if (model.mapExpanded) "SPLIT" else "FULL",
                modifier = Modifier.testTag("btn_map_full"),
                onClick = actions.onToggleMapExpanded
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
    val amber = Color(0xFFFFD100)
    val cyan = Color(0xFF12B5CB)
    val crimson = Color(0xFFD93025)

    Row(
        modifier = modifier
            .heightIn(min = 92.dp)
            .clip(RoundedCornerShape(mm.v(1.8f)))
            .background(Color(0xE60E1116))
            .border(
                1.5.dp,
                if (isOffRoute) crimson else Color(0x66FFD100),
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
            tint = if (isOffRoute) crimson else amber,
            modifier = Modifier.size(26.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = maneuverDist,
                    color = cyan,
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
    etaTime: String
) {
    val cyan = Color(0xFF12B5CB)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(mm.v(1.8f)))
            .background(Color(0xE60E1116))
            .border(1.dp, Color(0xFF3E4B5E), RoundedCornerShape(mm.v(1.8f)))
            .padding(horizontal = mm.h(1.6f), vertical = mm.v(1.0f)),
        horizontalArrangement = Arrangement.spacedBy(mm.h(0.9f)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = etaDist,
            color = cyan,
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
        Text(
            text = "•",
            color = Color(0xFFB8C2D0),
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
    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxHeight()
            .heightIn(min = 92.dp)
            .widthIn(min = 84.dp),
        shape = RoundedCornerShape(mm.v(2f)),
        border = BorderStroke(1.5.dp, Color(0x66FFD100)),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2B3442)),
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
    onClick: () -> Unit,
    container: Color = Color(0xFF2B3442)
) {
    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxHeight()
            .heightIn(min = 92.dp)
            .widthIn(min = 84.dp),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.5.dp, if (container == Color(0xFFFFD100)) Color(0xFFFFD100) else Color(0x66FFD100)),
        colors = ButtonDefaults.buttonColors(containerColor = container),
        contentPadding = PaddingValues(0.dp)
    ) {
        Text(
            text = label,
            color = if (container == Color(0xFFFFD100)) Color.Black else Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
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
    borderColor: Color = Color(0x66FFD100),
    borderWidth: Dp = 1.5.dp,
    textColor: Color = Color.White,
    onClick: () -> Unit
) {
    val mm = rememberMmScaler()
    Button(
        onClick = onClick,
        modifier = modifier
            .widthIn(min = minWidth)
            .height(height),
        shape = RoundedCornerShape(mm.v(2f)),
        border = BorderStroke(borderWidth, borderColor),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xE60E1116)),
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
