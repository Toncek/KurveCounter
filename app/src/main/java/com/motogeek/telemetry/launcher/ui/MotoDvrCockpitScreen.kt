package com.motogeek.telemetry.launcher.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.RoundaboutLeft
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.motogeek.telemetry.domain.ble.BleObd2Reading
import com.motogeek.telemetry.domain.ble.BleTelemetrySnapshot
import com.motogeek.telemetry.domain.ble.Obd2BatteryHealth
import com.motogeek.telemetry.domain.ble.Obd2ConnectionState
import com.motogeek.telemetry.domain.ble.Obd2EngineThermalState
import com.motogeek.telemetry.domain.ble.Obd2Protocol
import com.motogeek.telemetry.domain.maps.MapColorConfig
import com.motogeek.telemetry.domain.maps.MapRenderOptions
import com.motogeek.telemetry.domain.maps.MapVisualTheme
import com.motogeek.telemetry.domain.maps.OfflineMapManager
import com.motogeek.telemetry.domain.navigation.ActiveNavigationUiState
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.domain.routing.SavedRouteHelper
import com.motogeek.telemetry.domain.dsp.LeanAngleFilterPolicy
import com.motogeek.telemetry.launcher.DvrHomeLayoutMode
import com.motogeek.telemetry.launcher.DvrHomeLayoutPolicy
import com.motogeek.telemetry.launcher.DvrStoragePolicy
import com.motogeek.telemetry.launcher.MediaDeckUiState
import com.motogeek.telemetry.launcher.MotoMediaNotificationListener
import com.motogeek.telemetry.launcher.OemDvrBridge
import com.motogeek.telemetry.launcher.OemSystemBridge
import com.motogeek.telemetry.launcher.OemTelemetryState
import com.motogeek.telemetry.launcher.OemTpmsPolicy
import com.motogeek.telemetry.launcher.SdHealthLevel
import com.motogeek.telemetry.service.DistanceUnit
import com.motogeek.telemetry.service.LiveTelemetryState
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.service.SettingsSnapshot
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.MainViewModel
import com.motogeek.telemetry.ui.components.KurveMapLibreView
import com.motogeek.telemetry.ui.components.MapCameraCommand
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

data class PhysicalMmScaler(val h: (Float) -> Dp, val v: (Float) -> Dp)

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
    oemSystemBridge: OemSystemBridge? = null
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

    val telemetryState by viewModel.liveTelemetryState.collectAsState()
    val bleState by viewModel.bleTelemetryManager.snapshot.collectAsState()
    val navState by viewModel.navigationController.state.collectAsState()
    val settings by viewModel.settingsSnapshot.collectAsState()
    val activeVehicle by viewModel.activeMotorcycle.collectAsState(initial = null)
    val savedRoutes by viewModel.plannedRoutes.collectAsState()
    val mediaState by MotoMediaNotificationListener.deckState.collectAsState()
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
    mediaState: MediaDeckUiState,
    cameraCommand: MapCameraCommand?,
    showIntro: Boolean,
    isMediaListenerConnected: Boolean,
    isWifiConnected: Boolean,
    currentWifiSsid: String?,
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
    var showLayoutPicker by remember { mutableStateOf(false) }
    var adbBannerDismissed by remember { mutableStateOf(false) }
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
            showLayoutPicker -> showLayoutPicker = false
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

    val onLockVideo = {
        OemDvrBridge.triggerLockVideo(context)
        lastLockTapMs = System.currentTimeMillis()
    }
    val onSnapPhoto = {
        OemDvrBridge.takeSnapshot(context)
        Toast.makeText(context, "Photo snapped ✓", Toast.LENGTH_SHORT).show()
    }
    val onVolumeDown = {
        currentVolPct = adjustMusicVolumePct(audioManager, AudioManager.ADJUST_LOWER)
    }
    val onVolumeUp = {
        currentVolPct = adjustMusicVolumePct(audioManager, AudioManager.ADJUST_RAISE)
    }
    val onGrantMediaSync = {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        Unit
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
                    telemetryState = telemetryState,
                    bleState = bleState,
                    oemState = oemState,
                    mediaState = mediaState,
                    hasLiveGps = hasLiveGps,
                    isMediaListenerConnected = isMediaListenerConnected,
                    isWifiConnected = isWifiConnected,
                    dvrSegmentLabel = dvrSegmentLabel,
                    showSavedFeedback = showSavedFeedback,
                    currentVolPct = currentVolPct,
                    onLockVideo = onLockVideo,
                    onSnapPhoto = onSnapPhoto,
                    onToggleCameraPreview = { OemDvrBridge.toggleFullPreview(context) },
                    onVolumeDown = onVolumeDown,
                    onVolumeUp = onVolumeUp,
                    onOpenObd = { showObdDialog = true },
                    onOpenClipManager = { showClipManager = true },
                    onOpenCockpit = onOpenCockpit,
                    onGrantMediaSync = onGrantMediaSync
                )
            }

            MotoDvrMapPane(
                modifier = Modifier.weight(if (mapExpanded) 1f else homeLayoutMode.mapWeight),
                mm = mm,
                offlineMapManager = viewModel.offlineMapManager,
                activeVehicle = activeVehicle,
                telemetryState = telemetryState,
                navState = navState,
                settings = settings,
                oemState = oemState,
                cameraCommand = cameraCommand,
                homeLayoutMode = homeLayoutMode,
                mapExpanded = mapExpanded,
                showIntro = showIntro,
                currentWifiSsid = currentWifiSsid,
                adbBannerDismissed = adbBannerDismissed,
                hasLiveGps = hasLiveGps,
                onDismissAdbBanner = { adbBannerDismissed = true },
                onOpenDevSettings = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                },
                onOpenNav = onOpenNav,
                onOpenAppDrawer = { showAppDrawer = true },
                onToggleMapExpanded = { mapExpanded = !mapExpanded },
                onOpenLayoutPicker = { showLayoutPicker = true }
            )
        }

        MotoDvrCockpitDialogs(
            viewModel = viewModel,
            resolvedBridge = resolvedBridge,
            telemetryState = telemetryState,
            bleState = bleState,
            oemState = oemState,
            savedRoutes = savedRoutes,
            homeLayoutMode = homeLayoutMode,
            isMediaListenerConnected = isMediaListenerConnected,
            showAppDrawer = showAppDrawer,
            showClipManager = showClipManager,
            showObdDialog = showObdDialog,
            showLayoutPicker = showLayoutPicker,
            showIntro = showIntro,
            onDismissAppDrawer = { showAppDrawer = false },
            onDismissClipManager = { showClipManager = false },
            onDismissObdDialog = { showObdDialog = false },
            onDismissLayoutPicker = { showLayoutPicker = false },
            onOpenClipManager = { showClipManager = true },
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
private fun MotoDvrHomeRail(
    modifier: Modifier,
    homeLayoutMode: DvrHomeLayoutMode,
    mm: PhysicalMmScaler,
    telemetryState: LiveTelemetryState,
    bleState: BleTelemetrySnapshot,
    oemState: OemTelemetryState,
    mediaState: MediaDeckUiState,
    hasLiveGps: Boolean,
    isMediaListenerConnected: Boolean,
    isWifiConnected: Boolean,
    dvrSegmentLabel: String,
    showSavedFeedback: Boolean,
    currentVolPct: Int,
    onLockVideo: () -> Unit,
    onSnapPhoto: () -> Unit,
    onToggleCameraPreview: () -> Unit,
    onVolumeDown: () -> Unit,
    onVolumeUp: () -> Unit,
    onOpenObd: () -> Unit,
    onOpenClipManager: () -> Unit,
    onOpenCockpit: () -> Unit,
    onGrantMediaSync: () -> Unit
) {
    when (homeLayoutMode) {
        DvrHomeLayoutMode.ADVENTURE -> AdventureHomeRail(
            modifier = modifier,
            mm = mm,
            telemetryState = telemetryState,
            bleState = bleState,
            oemState = oemState,
            mediaState = mediaState,
            hasLiveGps = hasLiveGps,
            isMediaListenerConnected = isMediaListenerConnected,
            isWifiConnected = isWifiConnected,
            dvrSegmentLabel = dvrSegmentLabel,
            showSavedFeedback = showSavedFeedback,
            currentVolPct = currentVolPct,
            onLockVideo = onLockVideo,
            onVolumeDown = onVolumeDown,
            onVolumeUp = onVolumeUp,
            onOpenObd = onOpenObd,
            onOpenCockpit = onOpenCockpit,
            onGrantMediaSync = onGrantMediaSync
        )
        DvrHomeLayoutMode.RACING -> RacingHomeRail(
            modifier = modifier,
            mm = mm,
            telemetryState = telemetryState,
            bleState = bleState,
            oemState = oemState,
            dvrSegmentLabel = dvrSegmentLabel,
            showSavedFeedback = showSavedFeedback,
            onLockVideo = onLockVideo,
            onVolumeDown = onVolumeDown,
            onVolumeUp = onVolumeUp,
            onOpenObd = onOpenObd,
            onOpenCockpit = onOpenCockpit
        )
        DvrHomeLayoutMode.OFFROAD -> OffroadHomeRail(
            modifier = modifier,
            mm = mm,
            telemetryState = telemetryState,
            bleState = bleState,
            oemState = oemState,
            hasLiveGps = hasLiveGps,
            dvrSegmentLabel = dvrSegmentLabel,
            showSavedFeedback = showSavedFeedback,
            onLockVideo = onLockVideo,
            onSnapPhoto = onSnapPhoto,
            onToggleCameraPreview = onToggleCameraPreview,
            onVolumeDown = onVolumeDown,
            onVolumeUp = onVolumeUp,
            onOpenObd = onOpenObd,
            onOpenClipManager = onOpenClipManager,
            onOpenCockpit = onOpenCockpit
        )
        DvrHomeLayoutMode.CRUISE -> CruiseHomeRail(
            modifier = modifier,
            mm = mm,
            telemetryState = telemetryState,
            bleState = bleState,
            oemState = oemState,
            mediaState = mediaState,
            isMediaListenerConnected = isMediaListenerConnected,
            isWifiConnected = isWifiConnected,
            dvrSegmentLabel = dvrSegmentLabel,
            showSavedFeedback = showSavedFeedback,
            currentVolPct = currentVolPct,
            onLockVideo = onLockVideo,
            onSnapPhoto = onSnapPhoto,
            onVolumeDown = onVolumeDown,
            onVolumeUp = onVolumeUp,
            onOpenObd = onOpenObd,
            onOpenClipManager = onOpenClipManager,
            onOpenCockpit = onOpenCockpit,
            onGrantMediaSync = onGrantMediaSync
        )
    }
}

@Composable
private fun MotoDvrCockpitDialogs(
    viewModel: MainViewModel,
    resolvedBridge: OemSystemBridge,
    telemetryState: LiveTelemetryState,
    bleState: BleTelemetrySnapshot,
    oemState: OemTelemetryState,
    savedRoutes: List<PlannedRouteEntity>,
    homeLayoutMode: DvrHomeLayoutMode,
    isMediaListenerConnected: Boolean,
    showAppDrawer: Boolean,
    showClipManager: Boolean,
    showObdDialog: Boolean,
    showLayoutPicker: Boolean,
    showIntro: Boolean,
    onDismissAppDrawer: () -> Unit,
    onDismissClipManager: () -> Unit,
    onDismissObdDialog: () -> Unit,
    onDismissLayoutPicker: () -> Unit,
    onOpenClipManager: () -> Unit,
    onReplayIntro: () -> Unit,
    onFinishIntro: () -> Unit,
    onNavigateRoute: (String) -> Unit,
    onToggleRide: () -> Unit,
    onOpenCockpit: () -> Unit
) {
    val context = LocalContext.current
    if (showAppDrawer) {
        AppDrawerOverlay(
            isRiding = telemetryState.isRiding,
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
    if (showLayoutPicker) {
        DvrHomeLayoutPickerDialog(
            currentMode = homeLayoutMode,
            onSelectMode = { selected ->
                TelemetryPreferences(context).dvrHomeLayoutMode = selected.code
                onDismissLayoutPicker()
            },
            onDismiss = onDismissLayoutPicker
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
    telemetryState: LiveTelemetryState,
    bleState: BleTelemetrySnapshot,
    oemState: OemTelemetryState,
    mediaState: MediaDeckUiState,
    hasLiveGps: Boolean,
    isMediaListenerConnected: Boolean,
    isWifiConnected: Boolean,
    dvrSegmentLabel: String,
    showSavedFeedback: Boolean,
    currentVolPct: Int,
    onLockVideo: () -> Unit,
    onVolumeDown: () -> Unit,
    onVolumeUp: () -> Unit,
    onOpenObd: () -> Unit,
    onOpenCockpit: () -> Unit,
    onGrantMediaSync: () -> Unit
) {
    // LEFT RAIL: 38% width — Telemetry + DVR + Media
    Column(
        modifier = modifier.fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(mm.v(1.4f))
    ) {
        AdventureTelemetryCard(
            modifier = Modifier.weight(0.42f).fillMaxWidth(),
            mm = mm,
            telemetryState = telemetryState,
            bleState = bleState,
            oemState = oemState,
            hasLiveGps = hasLiveGps,
            isWifiConnected = isWifiConnected,
            onOpenObd = onOpenObd,
            onOpenCockpit = onOpenCockpit
        )
        AdventureDvrControlsRow(
            modifier = Modifier.weight(0.28f).fillMaxWidth(),
            mm = mm,
            oemState = oemState,
            dvrSegmentLabel = dvrSegmentLabel,
            showSavedFeedback = showSavedFeedback,
            onLockVideo = onLockVideo,
            onVolumeDown = onVolumeDown,
            onVolumeUp = onVolumeUp
        )
        AdventureMediaDeckCard(
            modifier = Modifier.weight(0.30f).fillMaxWidth(),
            mm = mm,
            mediaState = mediaState,
            isMediaListenerConnected = isMediaListenerConnected,
            currentVolPct = currentVolPct,
            onGrantMediaSync = onGrantMediaSync
        )
    }
}

@Composable
private fun AdventureTelemetryCard(
    modifier: Modifier,
    mm: PhysicalMmScaler,
    telemetryState: LiveTelemetryState,
    bleState: BleTelemetrySnapshot,
    oemState: OemTelemetryState,
    hasLiveGps: Boolean,
    isWifiConnected: Boolean,
    onOpenObd: () -> Unit,
    onOpenCockpit: () -> Unit
) {
    val cardBg = Color(0xFF13171E)
    val amber = Color(0xFFFFD100)
    val cyan = Color(0xFF12B5CB)
    val crimson = Color(0xFFD93025)
    val speedKmh = telemetryState.currentSpeedKmh.roundToInt().coerceAtLeast(0)
    val cornerCount = telemetryState.leftCorners + telemetryState.rightCorners
    val tpmsWarn = OemTpmsPolicy.isPressureOutOfRange(
        oemState.frontPsi,
        oemState.tpmsLowWarnPsi,
        oemState.tpmsHighWarnPsi
    ) || OemTpmsPolicy.isPressureOutOfRange(
        oemState.rearPsi,
        oemState.tpmsLowWarnPsi,
        oemState.tpmsHighWarnPsi
    )
    val obd2 = bleState.obd2

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(mm.v(2f)))
            .background(cardBg)
            .border(1.dp, Color(0x40FFD100), RoundedCornerShape(mm.v(2f)))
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
                .padding(horizontal = mm.h(2.0f), vertical = mm.v(1.0f)),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "$speedKmh",
                        color = Color.White,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1
                    )
                    Text(
                        text = " km/h",
                        color = Color(0xFF9AA4B2),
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
                        text = if (hasLiveGps) "GPS LOCK" else "GPS WAIT",
                        color = if (hasLiveGps) Color(0xFF34A853) else Color(0xFF9AA4B2),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = LeanAngleFilterPolicy.formatSignedLean(telemetryState.leanAngleDeg),
                        color = amber,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Text(
                        text = "C $cornerCount",
                        color = Color(0xFFE0E6ED),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }

            // Middle Row: Full unclipped TPMS readout + STALE badge + compact SoC temp badge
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
                    val tpmsPrefix = if (oemState.tpmsLiveThisRide) "● " else ""
                    val fText = oemState.frontPsi?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
                    val rText = oemState.rearPsi?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
                    Text(
                        text = "${tpmsPrefix}F $fText  R $rText ${oemState.tpmsUnit}",
                        color = tpmsColor,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    if (oemState.tpmsIsStale) {
                        StatusMiniChip(
                            label = "STALE",
                            bgColor = amber,
                            textColor = Color.Black
                        )
                    }
                }
                val socTempC = oemState.socTempC
                val cpuHot = oemState.cpuTempStatus > 0
                val tempLabel = when {
                    socTempC != null -> "${socTempC}°C"
                    cpuHot -> "HOT"
                    else -> null
                }
                if (tempLabel != null) {
                    val (tempBg, tempText) = when {
                        cpuHot || (socTempC != null && socTempC >= 80) -> crimson to Color.White
                        socTempC != null && socTempC >= 70 -> amber to Color.Black
                        else -> Color(0xFF2B3442) to Color.White
                    }
                    StatusMiniChip(
                        label = tempLabel,
                        bgColor = tempBg,
                        textColor = tempText
                    )
                }
            }

            // OBD-II Live Strip (between TPMS row and bottom chip row)
            if (bleState.obdConnectionState == Obd2ConnectionState.CONNECTED || obd2 != null) {
                AdventureObdStrip(obd2 = obd2, onOpenObd = onOpenObd)
            }

            // Bottom Row: Read-only status badges (glove actions live in Drawer / OFFROAD)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!oemState.cam1Online) {
                    StatusMiniChip(label = "CAM1 OFF", bgColor = Color(0xFFFA903E), textColor = Color.Black)
                }
                val sdFreeGb = oemState.sdFreeGb
                val sdHealth = DvrStoragePolicy.classifySdHealth(sdFreeGb)
                if (sdFreeGb != null) {
                    val (sdBg, sdText) = when (sdHealth) {
                        SdHealthLevel.CRITICAL -> crimson to Color.White
                        SdHealthLevel.LOW -> Color(0xFFF59E0B) to Color.Black
                        SdHealthLevel.OK -> Color(0xFF2B3442) to Color.White
                    }
                    StatusMiniChip(
                        label = "SD ${String.format(Locale.US, "%.1fG", sdFreeGb)}",
                        bgColor = sdBg,
                        textColor = sdText
                    )
                }
                StatusMiniChip(
                    label = if (isWifiConnected) "WIFI" else "OFFLINE",
                    bgColor = if (isWifiConnected) Color(0xFF1E8E3E) else Color(0xFF2B3442),
                    textColor = Color.White
                )
                val obdChipBg = when {
                    obd2?.milOn == true ||
                        obd2?.batteryHealth == Obd2BatteryHealth.KEY_ON_CRITICAL ||
                        obd2?.batteryHealth == Obd2BatteryHealth.OVERCHARGE -> crimson
                    obd2?.batteryHealth == Obd2BatteryHealth.KEY_ON_LOW -> amber
                    bleState.obdConnectionState == Obd2ConnectionState.CONNECTED -> Color(0xFF1E8E3E)
                    else -> Color(0xFF2B3442)
                }
                StatusMiniChip(
                    label = "OBD",
                    bgColor = obdChipBg,
                    textColor = if (obdChipBg == amber) Color.Black else Color.White
                )
            }
        }
    }
}

@Composable
private fun AdventureObdStrip(
    obd2: BleObd2Reading?,
    onOpenObd: () -> Unit
) {
    val amber = Color(0xFFFFD100)
    val cyan = Color(0xFF12B5CB)
    val crimson = Color(0xFFD93025)
    val rpmVal = obd2?.engineRpm
    val rpmBarFraction = ((rpmVal ?: 0) / 10_500f).coerceIn(0f, 1f)
    val rpmBarColor = when {
        (rpmVal ?: 0) >= 9_500 -> crimson
        (rpmVal ?: 0) >= 8_500 -> Color(0xFFFF6D00)
        (rpmVal ?: 0) >= 7_500 -> amber
        else -> cyan
    }
    val coolantC = obd2?.coolantTempC
    val thermalState = obd2?.thermalState
        ?.takeIf { it != Obd2EngineThermalState.UNKNOWN }
        ?: Obd2Protocol.classifyEngineThermalState(coolantC)
    val coolantColor = when (thermalState) {
        Obd2EngineThermalState.COLD -> Color(0xFF64B5F6)
        Obd2EngineThermalState.WARMING,
        Obd2EngineThermalState.OPTIMAL -> Color.White
        Obd2EngineThermalState.HOT -> amber
        Obd2EngineThermalState.OVERHEAT -> crimson
        Obd2EngineThermalState.UNKNOWN -> Color(0xFFE0E6ED)
    }
    val battV = obd2?.batteryVoltageV ?: obd2?.controlModuleVoltageV
    val battColor = when (obd2?.batteryHealth) {
        Obd2BatteryHealth.KEY_ON_CRITICAL, Obd2BatteryHealth.OVERCHARGE -> crimson
        Obd2BatteryHealth.KEY_ON_LOW, Obd2BatteryHealth.CHARGING_LOW -> amber
        else -> Color(0xFF34A853)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF1A202B))
            .clickable(onClick = onOpenObd)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = obd2?.estimatedGear ?: "-",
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
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1
            )
            Box(
                modifier = Modifier
                    .width(42.dp)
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
            text = coolantC?.let { "${it.roundToInt()}°C" } ?: "--°C",
            color = coolantColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Text(
            text = battV?.let { String.format(Locale.US, "%.1fV", it) } ?: "--V",
            color = battColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Text(
            text = obd2?.throttlePct?.let { "${it.roundToInt()}%" } ?: "--%",
            color = cyan,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        if (obd2?.milOn == true) {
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
    oemState: OemTelemetryState,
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
        horizontalArrangement = Arrangement.spacedBy(mm.h(1.4f))
    ) {
        Button(
            onClick = onLockVideo,
            modifier = Modifier
                .weight(0.46f)
                .fillMaxHeight()
                .testTag("btn_dvr_save"),
            shape = RoundedCornerShape(mm.v(2f)),
            colors = ButtonDefaults.buttonColors(
                containerColor = when {
                    showSavedFeedback -> Color(0xFF1E8E3E)
                    oemState.dvrRecording -> crimson
                    else -> Color(0xFF474E59)
                }
            ),
            contentPadding = PaddingValues(mm.h(1f))
        ) {
            Text(
                text = when {
                    showSavedFeedback -> "SAVED ✓"
                    !oemState.dvrRecording -> "DVR IDLE"
                    else -> "● $dvrSegmentLabel SAVE"
                },
                color = if (!showSavedFeedback && !oemState.dvrRecording) amber else Color.White,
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
    mediaState: MediaDeckUiState,
    isMediaListenerConnected: Boolean,
    currentVolPct: Int,
    onGrantMediaSync: () -> Unit
) {
    val cardBg = Color(0xFF13171E)
    val amber = Color(0xFFFFD100)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(mm.v(2f)))
            .background(cardBg)
            .border(1.dp, Color(0x40FFD100), RoundedCornerShape(mm.v(2f)))
            .padding(horizontal = mm.h(1.2f), vertical = mm.v(1.0f)),
        verticalArrangement = Arrangement.spacedBy(mm.v(0.8f))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${mediaState.sourceLabel}: ${mediaState.title}",
                color = Color(0xFFE0E6ED),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clickable { MotoMediaNotificationListener.cycleSession() }
            )
            if (!isMediaListenerConnected) {
                Spacer(modifier = Modifier.size(4.dp))
                Text(
                    text = "Grant Media Sync",
                    color = Color.Black,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(amber)
                        .clickable(onClick = onGrantMediaSync)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Spacer(modifier = Modifier.size(6.dp))
            Text(
                text = "VOL ${currentVolPct}%",
                color = Color(0xFF9AA4B2),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.2f))
        ) {
            val isBook = mediaState.isAudiobook
            GloveTransportBtn(
                label = if (isBook) "-15s" else "⏮",
                modifier = Modifier.weight(1f).testTag("btn_media_prev"),
                onClick = { MotoMediaNotificationListener.prevOrRewind() }
            )
            GloveTransportBtn(
                label = if (mediaState.isPlaying) "⏸" else "▶",
                modifier = Modifier.weight(1.15f).testTag("btn_media_play"),
                container = Color(0xFFFFD100),
                onClick = { MotoMediaNotificationListener.playPause() }
            )
            GloveTransportBtn(
                label = if (isBook) "+30s" else "⏭",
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
    offlineMapManager: OfflineMapManager,
    activeVehicle: MotorcycleEntity?,
    telemetryState: LiveTelemetryState,
    navState: ActiveNavigationUiState,
    settings: SettingsSnapshot,
    oemState: OemTelemetryState,
    cameraCommand: MapCameraCommand?,
    homeLayoutMode: DvrHomeLayoutMode,
    mapExpanded: Boolean,
    showIntro: Boolean,
    currentWifiSsid: String?,
    adbBannerDismissed: Boolean,
    hasLiveGps: Boolean,
    onDismissAdbBanner: () -> Unit,
    onOpenDevSettings: () -> Unit,
    onOpenNav: () -> Unit,
    onOpenAppDrawer: () -> Unit,
    onToggleMapExpanded: () -> Unit,
    onOpenLayoutPicker: () -> Unit
) {
    val bg = Color(0xFF090B0E)
    val amber = Color(0xFFFFD100)

    val isOffroadProfile = activeVehicle?.resolvedProfileType() == VehicleProfileType.MOTO_OFFROAD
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

    // RIGHT CANVAS: dynamic map weight (or 100% expanded), FULL 68 mm height MapLibre
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(mm.v(2f)))
    ) {
        if (!showIntro) {
            KurveMapLibreView(
                modifier = Modifier.fillMaxSize(),
                theme = fallbackMapTheme,
                resolvedStyle = resolvedStyle,
                colorConfig = colorConfig,
                renderOptions = renderOptions,
                centerLat = centerLat,
                centerLon = centerLon,
                userHeadingDeg = userHeadingDeg,
                bearingDeg = telemetryState.bearingDeg,
                isNavigating = navState.isNavigating,
                routePoints = navState.routePoints,
                traversedRoutePointIndex = navState.currentRoutePointIndex,
                speedKmh = telemetryState.currentSpeedKmh,
                cameraCommand = cameraCommand,
                showAttribution = false,
                maxFps = if (oemState.cpuTempStatus > 0) 10 else 20,
                lowMemoryMode = true
            )
        } else {
            Box(Modifier.fillMaxSize().background(bg))
        }

        if (navState.isNavigating) {
            MotoDvrNavManeuverBanner(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(horizontal = mm.h(1.4f), vertical = mm.v(1.4f))
                    .widthIn(max = if (mapExpanded) mm.h(50.0f) else mm.h(30.0f)),
                mm = mm,
                navState = navState,
                distanceUnit = settings.distanceUnit,
                onOpenNav = onOpenNav
            )
        }

        val isOnHomeWifi = settings.dvrHomeWifiSsid.isNotBlank() &&
            currentWifiSsid.equals(settings.dvrHomeWifiSsid, ignoreCase = true)
        val showAdbHomeChip = oemState.adbWifiEnabled && isOnHomeWifi
        val showAdbWarningBanner = oemState.adbWifiEnabled && !isOnHomeWifi && !adbBannerDismissed
        if (showAdbHomeChip || showAdbWarningBanner || navState.isNavigating) {
            MotoDvrBottomLeftBanners(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = mm.h(1.4f), vertical = mm.v(1.4f)),
                mm = mm,
                navState = navState,
                distanceUnit = settings.distanceUnit,
                showAdbHomeChip = showAdbHomeChip,
                showAdbWarningBanner = showAdbWarningBanner,
                onOpenDevSettings = onOpenDevSettings,
                onDismissAdbBanner = onDismissAdbBanner,
                onOpenNav = onOpenNav
            )
        }

        // Top-right map action buttons (de-conflicted from OEM floating ball)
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
                onClick = onOpenAppDrawer
            )
            MapOverlayButton(
                label = "NAV",
                modifier = Modifier.testTag("btn_map_nav"),
                onClick = onOpenNav
            )
            MapOverlayButton(
                label = if (mapExpanded) "SPLIT" else "FULL",
                modifier = Modifier.testTag("btn_map_full"),
                onClick = onToggleMapExpanded
            )
        }

        // Bottom-right layout switcher (moved out of OEM floating ball zone x=[745..885], y=[0..145])
        MapOverlayButton(
            label = homeLayoutMode.shortLabel,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp)
                .testTag("btn_layout_mode"),
            minWidth = 90.dp,
            height = 90.dp,
            fontSizeSp = 13,
            borderColor = amber,
            borderWidth = 1.5.dp,
            textColor = amber,
            onClick = onOpenLayoutPicker
        )
    }
}

@Composable
private fun MotoDvrNavManeuverBanner(
    modifier: Modifier,
    mm: PhysicalMmScaler,
    navState: ActiveNavigationUiState,
    distanceUnit: DistanceUnit,
    onOpenNav: () -> Unit
) {
    val amber = Color(0xFFFFD100)
    val cyan = Color(0xFF12B5CB)
    val crimson = Color(0xFFD93025)
    val maneuverDist = PoiResultItem.formatMetersCompact(
        navState.distanceToNextManeuverMeters,
        distanceUnit
    ).ifBlank { "--" }
    val instructionText = navState.nextInstruction?.text
        ?.takeIf { it.isNotBlank() }
        ?: navState.routeName.ifBlank { "Follow route" }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(mm.v(1.8f)))
            .background(Color(0xD90E1116))
            .border(
                1.dp,
                if (navState.isOffRoute) crimson else Color(0xFF2B3442),
                RoundedCornerShape(mm.v(1.8f))
            )
            .clickable(onClick = onOpenNav)
            .padding(horizontal = mm.h(1.4f), vertical = mm.v(1.0f)),
        horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = cockpitManeuverIcon(navState.nextInstruction?.turnType),
            contentDescription = null,
            tint = if (navState.isOffRoute) crimson else amber,
            modifier = Modifier.size(22.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = maneuverDist,
                    color = cyan,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1
                )
                if (navState.isOffRoute) {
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
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MotoDvrBottomLeftBanners(
    modifier: Modifier,
    mm: PhysicalMmScaler,
    navState: ActiveNavigationUiState,
    distanceUnit: DistanceUnit,
    showAdbHomeChip: Boolean,
    showAdbWarningBanner: Boolean,
    onOpenDevSettings: () -> Unit,
    onDismissAdbBanner: () -> Unit,
    onOpenNav: () -> Unit
) {
    val cyan = Color(0xFF12B5CB)
    val crimson = Color(0xFFD93025)
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (showAdbHomeChip) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(mm.v(1.8f)))
                    .background(Color(0xD90E1116))
                    .border(1.dp, Color(0xFF2B3442), RoundedCornerShape(mm.v(1.8f)))
                    .clickable(onClick = onOpenDevSettings)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ADB (HOME)",
                    color = Color(0xFF8C96A6),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }

        if (showAdbWarningBanner) {
            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(mm.v(1.8f)))
                    .background(crimson)
                    .border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(mm.v(1.8f)))
                    .clickable(onClick = onOpenDevSettings)
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "WI-FI ADB ACTIVE — TAP FOR DEV OPTS",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                IconButton(
                    onClick = onDismissAdbBanner,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Dismiss",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        if (navState.isNavigating) {
            val etaDist = UnitFormatter.formatDistance(
                navState.remainingDistanceMeters / 1000.0,
                distanceUnit
            )
            val etaTime = formatEtaRemaining(navState.remainingDurationSeconds)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(mm.v(1.8f)))
                    .background(Color(0xD90E1116))
                    .border(1.dp, Color(0xFF2B3442), RoundedCornerShape(mm.v(1.8f)))
                    .clickable(onClick = onOpenNav)
                    .padding(horizontal = mm.h(1.6f), vertical = mm.v(1.0f)),
                horizontalArrangement = Arrangement.spacedBy(mm.h(0.9f)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = etaDist,
                    color = cyan,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1
                )
                Text(
                    text = "•",
                    color = Color(0xFF8C96A6),
                    fontSize = 12.sp
                )
                Text(
                    text = etaTime,
                    color = Color(0xFF34A853),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1
                )
            }
        }
    }
}

private object VStromIntroSession {
    var playedThisProcess = false
}

@Composable
private fun StatusMiniChip(
    label: String,
    bgColor: Color,
    textColor: Color,
    borderColor: Color? = null,
    onClick: (() -> Unit)? = null
) {
    Text(
        text = label,
        color = textColor,
        fontSize = 10.sp,
        fontWeight = FontWeight.ExtraBold,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bgColor)
            .then(
                if (borderColor != null) Modifier.border(1.dp, borderColor, RoundedCornerShape(5.dp))
                else Modifier
            )
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 5.dp, vertical = 2.dp)
    )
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
        modifier = modifier.fillMaxHeight(),
        shape = RoundedCornerShape(mm.v(2f)),
        border = BorderStroke(1.dp, Color(0x38FFD100)),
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
        modifier = modifier.fillMaxHeight(),
        shape = RoundedCornerShape(8.dp),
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
    minWidth: Dp = 84.dp,
    height: Dp = 90.dp,
    fontSizeSp: Int = 14,
    borderColor: Color = Color(0x38FFD100),
    borderWidth: Dp = 1.dp,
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
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xEB12161E)),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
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
