package com.motogeek.telemetry

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.motogeek.telemetry.domain.navigation.NavAudioFocusPolicy
import com.motogeek.telemetry.domain.onboarding.TutorialStage
import com.motogeek.telemetry.domain.sync.DriveSyncScheduler
import com.motogeek.telemetry.launcher.AmbientLightHysteresis
import com.motogeek.telemetry.launcher.DvrBrightnessPolicy
import com.motogeek.telemetry.launcher.DvrBrightnessPreset
import com.motogeek.telemetry.launcher.DvrMapThemeMode
import com.motogeek.telemetry.launcher.DvrWifiPitStopScheduler
import com.motogeek.telemetry.launcher.MapDayNightSchmittTrigger
import com.motogeek.telemetry.launcher.MotoKeyAccessibilityService
import com.motogeek.telemetry.launcher.MotoMediaNotificationListener
import com.motogeek.telemetry.launcher.OemSystemBridge
import com.motogeek.telemetry.launcher.OemTelemetryState
import com.motogeek.telemetry.launcher.PowerLossRecoveryManager
import com.motogeek.telemetry.launcher.ThermalTier
import com.motogeek.telemetry.launcher.VStromSystemWallpaperHelper
import com.motogeek.telemetry.launcher.ui.MotoDvrCockpitScreen
import com.motogeek.telemetry.service.OrientationLockMode
import com.motogeek.telemetry.service.TelemetryForegroundService
import com.motogeek.telemetry.ui.*
import com.motogeek.telemetry.ui.components.AddMotorcycleTutorialDialog
import com.motogeek.telemetry.ui.components.MaintenanceHistoryReviewDialog
import com.motogeek.telemetry.ui.components.MapCameraCommand
import com.motogeek.telemetry.worker.AutoWifiOfflineSyncScheduler
import com.motogeek.telemetry.ui.theme.AppLang
import com.motogeek.telemetry.ui.theme.CarbonObsidianBg
import com.motogeek.telemetry.ui.theme.CrimsonHeaderRed
import com.motogeek.telemetry.ui.theme.LocalAppLang
import com.motogeek.telemetry.ui.theme.MotoGeekTelemetryTheme
import com.motogeek.telemetry.ui.theme.RacingAmberPrimary
import com.motogeek.telemetry.ui.theme.TelemetryIceCyan
import com.motogeek.telemetry.ui.theme.TftSurfaceDark
import com.motogeek.telemetry.ui.theme.TitaniumBorder
import com.motogeek.telemetry.ui.theme.tr
import com.motogeek.telemetry.ui.theme.trRes
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.components.MotoGeekDrawerSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private var oemSystemBridge: OemSystemBridge? = null
    private val handlebarCameraCommand = mutableStateOf<MapCameraCommand?>(null)
    private var handlebarReceiverRegistered = false
    private val handlebarKeyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != MotoKeyAccessibilityService.ACTION_HANDLEBAR_KEY) return
            val cmd = intent.getStringExtra(MotoKeyAccessibilityService.EXTRA_CMD) ?: return
            val id = System.nanoTime()
            handlebarCameraCommand.value = when (cmd) {
                "MAP_ZOOM_IN" -> MapCameraCommand(id = id, zoomDelta = 1.0)
                "MAP_ZOOM_OUT" -> MapCameraCommand(id = id, zoomDelta = -1.0)
                "MAP_RECENTER" -> MapCameraCommand(id = id, recenter = true)
                else -> return
            }
        }
    }

    private var uiFrozenUntilMs: Long = 0L
    private val isUiFrozenState = mutableStateOf(false)
    private var debugFreezeReceiverRegistered = false
    private val debugFreezeUiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!BuildConfig.DEBUG || intent?.action != ACTION_DEBUG_FREEZE_UI) return
            val durationMs = when {
                intent.hasExtra("duration_ms") -> {
                    val rawLong = intent.getLongExtra("duration_ms", -1L)
                    if (rawLong > 0L) rawLong else intent.getIntExtra("duration_ms", 4_000).toLong()
                }
                else -> 4_000L
            }.coerceIn(500L, 30_000L)
            val targetUntil = SystemClock.elapsedRealtime() + durationMs
            uiFrozenUntilMs = targetUntil
            isUiFrozenState.value = true
            lifecycleScope.launch {
                kotlinx.coroutines.delay(durationMs)
                if (SystemClock.elapsedRealtime() >= uiFrozenUntilMs) {
                    isUiFrozenState.value = false
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null && keyCode != KeyEvent.KEYCODE_BACK && keyCode != KeyEvent.KEYCODE_HOME) {
            val handled = viewModel.dispatchHardwareKeyEvent(
                keyCode = keyCode,
                action = event.action,
                repeatCount = event.repeatCount,
                eventTimeMs = event.eventTime
            )
            if (handled) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null && keyCode != KeyEvent.KEYCODE_BACK && keyCode != KeyEvent.KEYCODE_HOME) {
            val handled = viewModel.dispatchHardwareKeyEvent(
                keyCode = keyCode,
                action = event.action,
                repeatCount = event.repeatCount,
                eventTimeMs = event.eventTime
            )
            if (handled) return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        val startBikeId = intent?.getStringExtra(EXTRA_START_RIDE_VEHICLE_ID)
        if (!startBikeId.isNullOrBlank()) {
            startRideService(startBikeId)
        }
    }

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions.values.all { it }
        if (granted) {
            checkAndStartMonitoring()
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.googleAuthManager.refreshAccount()
        com.motogeek.telemetry.domain.sync.DriveSyncScheduler.enqueue(this)
        com.motogeek.telemetry.domain.sync.DriveSyncScheduler.schedulePeriodic(this)
        if (BuildConfig.IS_DVR_LAUNCHER) {
            oemSystemBridge?.start()
            if (!handlebarReceiverRegistered) {
                ContextCompat.registerReceiver(
                    this,
                    handlebarKeyReceiver,
                    IntentFilter(MotoKeyAccessibilityService.ACTION_HANDLEBAR_KEY),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                handlebarReceiverRegistered = true
            }
        }
        if (BuildConfig.DEBUG && !debugFreezeReceiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                debugFreezeUiReceiver,
                IntentFilter(ACTION_DEBUG_FREEZE_UI),
                ContextCompat.RECEIVER_EXPORTED
            )
            debugFreezeReceiverRegistered = true
        }
    }

    override fun onStop() {
        if (debugFreezeReceiverRegistered) {
            runCatching { unregisterReceiver(debugFreezeUiReceiver) }
            debugFreezeReceiverRegistered = false
        }
        if (BuildConfig.IS_DVR_LAUNCHER) {
            oemSystemBridge?.stop()
            if (handlebarReceiverRegistered) {
                runCatching { unregisterReceiver(handlebarKeyReceiver) }
                handlebarReceiverRegistered = false
            }
        }
        viewModel.navigationController.persistStateImmediately()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        if (BuildConfig.IS_DVR_LAUNCHER) {
            NavAudioFocusPolicy.isAudiobookPlayingProvider = {
                MotoMediaNotificationListener.isAudiobookPlaying()
            }
            oemSystemBridge = OemSystemBridge(
                context = applicationContext,
                ioScope = lifecycleScope,
                onEmergencyFlushRequested = {
                    runCatching {
                        startService(
                            Intent(this@MainActivity, TelemetryForegroundService::class.java).apply {
                                action = TelemetryForegroundService.ACTION_EMERGENCY_FLUSH
                            }
                        )
                    }
                }
            )
            lifecycleScope.launch(Dispatchers.IO) {
                PowerLossRecoveryManager.recoverAfterColdBoot(applicationContext)
                VStromSystemWallpaperHelper.applySystemWallpaperOnce(applicationContext)
                kotlinx.coroutines.delay(10_000L)
                DvrWifiPitStopScheduler.schedulePeriodic(applicationContext)
                AutoWifiOfflineSyncScheduler.schedulePeriodic(applicationContext)
            }
        }

        requestRequiredPermissions()
        checkAndStartMonitoring()
        handleLaunchIntent(intent)

        lifecycleScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(3_000L)
            if (!TelemetryForegroundService.state.value.isRiding) {
                runCatching {
                    val purged = viewModel.repository.purgeZeroAvgSpeedRides(File(filesDir, "gpx"))
                    if (purged > 0) {
                        DriveSyncScheduler.enqueue(applicationContext)
                    }
                }
            }
        }

        lifecycleScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(4_500L)
            viewModel.bleTelemetryManager.startObd2AutoConnect()
        }

        setContent {
            val appLang by viewModel.appLanguage.collectAsState()
            val settings by viewModel.settingsSnapshot.collectAsState()
            val isUiFrozen by isUiFrozenState
            var resolvedIsNightMap by remember { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(settings.orientationLock) {
                requestedOrientation = when (settings.orientationLock) {
                    OrientationLockMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    OrientationLockMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    OrientationLockMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
            if (BuildConfig.IS_DVR_LAUNCHER) {
                val oemStateFlow = remember(oemSystemBridge) {
                    oemSystemBridge?.state ?: MutableStateFlow(OemTelemetryState())
                }
                val oemState by oemStateFlow.collectAsStatePausable(isUiFrozen)
                val brightnessPreset = DvrBrightnessPolicy.fromCode(settings.dvrBrightnessPreset)
                val mapThemeMode = DvrMapThemeMode.fromStorage(settings.dvrMapThemeMode)
                val ambientHysteresis = remember { AmbientLightHysteresis() }
                val mapSchmittTrigger = remember { MapDayNightSchmittTrigger(initialNight = false) }
                var autoIsNightMap by remember { mutableStateOf(mapSchmittTrigger.isNightMap) }
                var ambientLux by remember { mutableStateOf<Float?>(null) }
                val needsLightSensor = brightnessPreset == DvrBrightnessPreset.AUTO ||
                    mapThemeMode == DvrMapThemeMode.AUTO

                LaunchedEffect(oemSystemBridge, settings.dvrTpmsSwapped) {
                    oemSystemBridge?.applyTpmsSwap(settings.dvrTpmsSwapped)
                }

                DisposableEffect(needsLightSensor) {
                    if (!needsLightSensor) {
                        ambientLux = null
                        onDispose { }
                    } else {
                        val sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
                        val lightSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LIGHT)
                        if (sensorManager == null || lightSensor == null) {
                            ambientLux = null
                            onDispose { }
                        } else {
                            val listener = object : SensorEventListener {
                                override fun onSensorChanged(event: SensorEvent?) {
                                    val lux = event?.values?.firstOrNull()
                                    if (lux != null && lux.isFinite() && lux >= 0f) {
                                        ambientLux = lux
                                    }
                                }

                                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                            }
                            sensorManager.registerListener(listener, lightSensor, SensorManager.SENSOR_DELAY_NORMAL)
                            onDispose {
                                sensorManager.unregisterListener(listener)
                            }
                        }
                    }
                }

                LaunchedEffect(mapThemeMode, ambientLux) {
                    if (mapThemeMode == DvrMapThemeMode.AUTO) {
                        val lux = ambientLux
                        if (lux != null) {
                            autoIsNightMap = mapSchmittTrigger.update(lux, System.currentTimeMillis())
                            resolvedIsNightMap = autoIsNightMap
                            val dwellMs = if (autoIsNightMap) {
                                MapDayNightSchmittTrigger.DAY_DWELL_MS
                            } else {
                                MapDayNightSchmittTrigger.NIGHT_DWELL_MS
                            }
                            kotlinx.coroutines.delay(dwellMs + 50L)
                            autoIsNightMap = mapSchmittTrigger.update(lux, System.currentTimeMillis())
                        }
                        resolvedIsNightMap = autoIsNightMap
                    } else {
                        resolvedIsNightMap = mapThemeMode == DvrMapThemeMode.NIGHT
                    }
                }

                LaunchedEffect(
                    brightnessPreset,
                    ambientLux,
                    oemState.cpuTempStatus,
                    oemState.socTempC,
                    oemState.thermalTier,
                    oemState.thermalDimMultiplier
                ) {
                    val applyBrightness: () -> Unit = {
                        val attrs = window.attributes
                        val baseBrightness = ambientHysteresis.resolveWindowBrightness(
                            preset = brightnessPreset,
                            lux = if (brightnessPreset == DvrBrightnessPreset.AUTO) ambientLux else null,
                            cpuTempStatus = oemState.cpuTempStatus,
                            socTempC = oemState.socTempC
                        )
                        val targetBrightness = if (oemState.thermalTier == ThermalTier.HOT) {
                            val effectiveBase = if (baseBrightness > 0f) {
                                baseBrightness
                            } else {
                                DvrBrightnessPolicy.THERMAL_CLAMP_BRIGHTNESS
                            }
                            (effectiveBase * oemState.thermalDimMultiplier).coerceIn(0.1f, 1.0f)
                        } else {
                            baseBrightness
                        }
                        if (attrs.screenBrightness != targetBrightness) {
                            attrs.screenBrightness = targetBrightness
                            window.attributes = attrs
                        }
                    }
                    applyBrightness()
                    val remainingMs = if (brightnessPreset == DvrBrightnessPreset.AUTO && ambientLux != null) {
                        ambientHysteresis.remainingDwellMs()
                    } else {
                        null
                    }
                    if (remainingMs != null) {
                        kotlinx.coroutines.delay(remainingMs + 50L)
                        applyBrightness()
                    }
                }
            }
            CompositionLocalProvider(LocalAppLang provides appLang) {
                MotoGeekTelemetryTheme {
                    com.motogeek.telemetry.ui.components.DriveSyncAuthorizationPrompt()
                    val navController = rememberNavController()
                    val needsInitialLanguageChoice by viewModel.needsInitialLanguageChoice.collectAsState()
                    val showOnboarding by viewModel.showOnboarding.collectAsState()
                    val tutorialDraft by viewModel.tutorialDraft.collectAsState()
                    val tutorialStatusMessage by viewModel.tutorialStatusMessage.collectAsState()
                    val activeBike by viewModel.activeMotorcycle.collectAsState(initial = null)
                    val allBikes by viewModel.repository.getAllMotorcycles().collectAsState(initial = emptyList())
                    val activeNavState by viewModel.navigationController.state.collectAsState()
                    var didAutoRestoreNavScreen by remember { mutableStateOf(false) }

                    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
                    val scope = rememberCoroutineScope()

                    if (needsInitialLanguageChoice) {
                        InitialLanguagePickerDialog(
                            onConfirm = { lang -> viewModel.confirmInitialLanguage(lang) }
                        )
                    } else if (showOnboarding) {
                        AlertDialog(
                            onDismissRequest = { viewModel.dismissOnboarding() },
                            title = {
                                Text(
                                    tr(
                                        "Welcome to KurveCounter",
                                        "Vitajte v KurveCounter",
                                        "ยินดีต้อนรับสู่ KurveCounter"
                                    )
                                )
                            },
                            text = {
                                Text(
                                    tr(
                                        "We have seeded your garage with a Universal Motorcycle Template.\n\nGo to the Vehicle tab to edit your bike details, apply one of the 6 Built-In Templates, or paste a custom JSON schedule.",
                                        "Vašu garáž sme predvyplnili univerzálnou šablónou motocykla.\n\nPrejdite na kartu Vozidlo, kde môžete upraviť údaje o motorke, použiť jednu zo 6 vstavaných šablón alebo vložiť vlastný JSON servisný plán.",
                                        "เราได้เตรียมเทมเพลตรถจักรยานยนต์มาตรฐานไว้ในโรงรถของคุณแล้ว\n\nไปที่แท็บ ยานพาหนะ เพื่อแก้ไขข้อมูลรถ ใช้หนึ่งใน 6 เทมเพลตสำเร็จรูป หรือวางตารางบำรุงรักษา JSON ของคุณเอง"
                                    )
                                )
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        viewModel.dismissOnboarding()
                                        viewModel.startNewBikeTutorial()
                                    }
                                ) {
                                    Text(
                                        tr(
                                            "Set Up My Motorcycle",
                                            "Nastaviť môj motocykel",
                                            "ตั้งค่ารถจักรยานยนต์ของฉัน"
                                        )
                                    )
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { viewModel.dismissOnboarding() }) {
                                    Text(tr("Let's Ride!", "Poďme jazdiť!", "ออกไปขี่กันเลย!"))
                                }
                            }
                        )
                    }

                    val activeTutorialDraft = tutorialDraft
                    val navBackStackEntry by navController.currentBackStackEntryAsState()
                    val currentRoute = navBackStackEntry?.destination?.route
                    val homeRoute = if (BuildConfig.IS_DVR_LAUNCHER) "launcher_home" else "home"
                    val isLauncherHome = currentRoute == "launcher_home" ||
                        (BuildConfig.IS_DVR_LAUNCHER && currentRoute == null)
                    val isDvrCockpit = BuildConfig.IS_DVR_LAUNCHER && currentRoute == "cockpit"

                    LaunchedEffect(activeNavState.isNavigating, currentRoute) {
                        if (currentRoute == null) return@LaunchedEffect
                        if (activeNavState.isNavigating && !didAutoRestoreNavScreen) {
                            didAutoRestoreNavScreen = true
                            if (currentRoute != "map") {
                                navController.navigate("map") {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        }
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        ModalNavigationDrawer(
                        drawerState = drawerState,
                        gesturesEnabled = drawerState.isOpen || (!isLauncherHome && currentRoute != "map" && currentRoute?.startsWith("planner") != true),
                        drawerContent = {
                            MotoGeekDrawerSheet(
                                activeBike = activeBike,
                                allBikes = allBikes,
                                onBikeSelected = { bikeId ->
                                    scope.launch { viewModel.repository.selectActiveMotorcycle(bikeId) }
                                },
                                onAddNewBike = {
                                    scope.launch { drawerState.close() }
                                    viewModel.startNewBikeTutorial()
                                },
                                onSyncOdometer = { newKm ->
                                    viewModel.updateActiveBikeOdometer(newKm)
                                },
                                currentLanguage = appLang,
                                onLanguageToggle = { viewModel.toggleAppLanguage() },
                                currentRoute = currentRoute,
                                onNavigate = { route ->
                                    scope.launch { drawerState.close() }
                                    val targetRoute = if (BuildConfig.IS_DVR_LAUNCHER && route == "home") "launcher_home" else route
                                    navController.navigate(targetRoute) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            )
                        }
                    ) {
                        Scaffold(
                            topBar = {
                                if (!isLauncherHome && !isDvrCockpit && (currentRoute == "home" || currentRoute == null || currentRoute == "cockpit")) {
                                    @OptIn(ExperimentalMaterial3Api::class)
                                    TopAppBar(
                                        title = {
                                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                                Text(
                                                    text = "KURVE",
                                                    color = com.motogeek.telemetry.ui.theme.RacingAmberPrimary,
                                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Black,
                                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                    letterSpacing = 1.sp
                                                )
                                                val subTitle = when (currentRoute) {
                                                    "cockpit" -> tr(" // COCKPIT", " // KOKPIT", " // หน้าปัดขับขี่")
                                                    else -> " // TFT"
                                                }
                                                Text(
                                                    text = subTitle,
                                                    color = Color.White,
                                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                    letterSpacing = 1.sp
                                                )
                                            }
                                        },
                                        navigationIcon = {
                                            if (currentRoute == "cockpit") {
                                                IconButton(
                                                    onClick = {
                                                        navController.navigate(homeRoute) {
                                                            popUpTo(navController.graph.findStartDestination().id) {
                                                                saveState = true
                                                            }
                                                            launchSingleTop = true
                                                            restoreState = true
                                                        }
                                                    }
                                                ) {
                                                    Icon(
                                                        Icons.AutoMirrored.Filled.ArrowBack,
                                                        contentDescription = tr("Back", "Späť", "ย้อนกลับ"),
                                                        tint = com.motogeek.telemetry.ui.theme.RacingAmberPrimary
                                                    )
                                                }
                                            } else {
                                                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                                    Icon(
                                                        Icons.Filled.Menu,
                                                        contentDescription = tr("Menu", "Menu", "เมนู"),
                                                        tint = com.motogeek.telemetry.ui.theme.RacingAmberPrimary
                                                    )
                                                }
                                            }
                                        },
                                        actions = {
                                            TextButton(onClick = { viewModel.toggleAppLanguage() }) {
                                                Text(
                                                    text = "${appLang.flagEmoji} ${appLang.shortLabel}",
                                                    color = com.motogeek.telemetry.ui.theme.TelemetryIceCyan,
                                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        },
                                        colors = TopAppBarDefaults.topAppBarColors(
                                            containerColor = com.motogeek.telemetry.ui.theme.CarbonObsidianBg
                                        )
                                    )
                                }
                            },
                            bottomBar = {
                                val hideBottomBar = BuildConfig.IS_DVR_LAUNCHER ||
                                    isLauncherHome ||
                                    isDvrCockpit ||
                                    (currentRoute == "map" && activeNavState.isNavigating)
                                if (!hideBottomBar) {
                                    val bottomNavRoutes = listOf(
                                        Triple(homeRoute, trRes(R.string.nav_home), Icons.Default.Home),
                                        Triple("map", trRes(R.string.nav_map), Icons.Default.Map),
                                        Triple("cockpit", trRes(R.string.nav_cockpit), Icons.Default.Speed),
                                        Triple("maintenance", trRes(R.string.nav_service), Icons.Default.Build),
                                        Triple("bike_info", trRes(R.string.nav_vehicle), Icons.Default.TwoWheeler)
                                    )
                                    NavigationBar(
                                        containerColor = com.motogeek.telemetry.ui.theme.TftSurfaceDark,
                                        contentColor = Color.White
                                    ) {
                                        bottomNavRoutes.forEach { (route, label, icon) ->
                                            val selected = currentRoute == route || (route == "bike_info" && currentRoute == "garage")
                                            NavigationBarItem(
                                                selected = selected,
                                                onClick = {
                                                    navController.navigate(route) {
                                                        popUpTo(navController.graph.findStartDestination().id) {
                                                            saveState = true
                                                        }
                                                        launchSingleTop = true
                                                        restoreState = true
                                                    }
                                                },
                                                icon = { Icon(icon, contentDescription = label) },
                                                label = { Text(label, fontSize = 10.sp) },
                                                colors = NavigationBarItemDefaults.colors(
                                                    selectedIconColor = com.motogeek.telemetry.ui.theme.RacingAmberPrimary,
                                                    selectedTextColor = com.motogeek.telemetry.ui.theme.RacingAmberPrimary,
                                                    indicatorColor = com.motogeek.telemetry.ui.theme.RacingAmberPrimary.copy(alpha = 0.15f),
                                                    unselectedIconColor = Color.Gray,
                                                    unselectedTextColor = Color.Gray
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                    ) { innerPadding ->
                        NavHost(navController, startDestination = homeRoute, Modifier.padding(innerPadding).consumeWindowInsets(innerPadding)) {
                            composable("launcher_home") {
                                val oemStateFlow = remember(oemSystemBridge) {
                                    oemSystemBridge?.state ?: MutableStateFlow(OemTelemetryState())
                                }
                                val oemState by oemStateFlow.collectAsStatePausable(isUiFrozen)
                                val telemetryState by viewModel.liveTelemetryState.collectAsStatePausable(isUiFrozen)
                                val camCmd by handlebarCameraCommand
                                MotoDvrCockpitScreen(
                                    viewModel = viewModel,
                                    oemState = oemState,
                                    cameraCommand = camCmd,
                                    onOpenCockpit = {
                                        navController.navigate("cockpit") {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    onOpenNav = {
                                        navController.navigate("map") {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    onNavigateRoute = { route ->
                                        navController.navigate(route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    onToggleRide = {
                                        if (telemetryState.isRiding) {
                                            stopRideService()
                                        } else {
                                            startRideService(activeBike?.id)
                                        }
                                    },
                                    oemSystemBridge = oemSystemBridge,
                                    isNightMap = resolvedIsNightMap,
                                    uiFrozen = isUiFrozen
                                )
                            }
                            composable("home") { HomeScreen(viewModel, navController) }
                            composable("cockpit") {
                                CockpitScreen(
                                    viewModel = viewModel,
                                    onStartRide = { startRideService(activeBike?.id) },
                                    onStopRide = { stopRideService() },
                                    onBackToHome = {
                                        if (!navController.popBackStack()) {
                                            navController.navigate(homeRoute) {
                                                popUpTo(navController.graph.findStartDestination().id) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        }
                                    },
                                    uiFrozen = isUiFrozen
                                )
                            }
                            composable(
                                route = "history?rideId={rideId}",
                                arguments = listOf(
                                    navArgument("rideId") {
                                        type = NavType.LongType
                                        defaultValue = -1L
                                    }
                                )
                            ) { backStackEntry ->
                                val initialRideId = backStackEntry.arguments?.getLong("rideId")?.takeIf { it > 0L }
                                TelemetryHistoryScreen(
                                    viewModel = viewModel,
                                    initialRideId = initialRideId,
                                    onBack = {
                                        if (!navController.popBackStack()) {
                                            navController.navigate(homeRoute)
                                        }
                                    }
                                )
                            }
                            composable("maintenance") { MaintenanceServiceScreen(viewModel, navController) }
                            composable("garage") { BikeInfoScreen(viewModel, navController) }
                            composable("settings") { SettingsScreen(viewModel, navController) }
                            composable("controller_mapping") { ControllerMappingScreen(viewModel, navController) }
                            composable("map") { NavigationMapScreen(viewModel, navController) }
                            composable(
                                route = "planner?routeId={routeId}",
                                arguments = listOf(
                                    navArgument("routeId") {
                                        type = NavType.StringType
                                        nullable = true
                                        defaultValue = null
                                    }
                                )
                            ) { backStackEntry ->
                                val initialRouteId = backStackEntry.arguments?.getString("routeId")
                                RoutePlannerScreen(viewModel, navController, initialRouteId = initialRouteId)
                            }
                            composable("offline_maps") { OfflineMapManagerScreen(viewModel, navController) }
                            composable("dashboard") { DashboardScreen(viewModel, navController) }
                            composable("export") { BikeDataExportScreen(viewModel, navController) }
                            composable("about") { AboutAndDiagnosticsScreen(viewModel, navController) }
                            composable("bike_info") { BikeInfoScreen(viewModel, navController) }
                            composable("fuel") { FuelScreen(viewModel, navController) }
                            composable("parts") { PartsScreen(viewModel, navController) }
                            composable("reminders") { RemindersScreen(viewModel, navController) }
                            composable("logs") { LogsScreen(viewModel, navController) }
                            composable("offline_backup") { OfflineBackupScreen(viewModel, navController) }
                            composable("cloud_backup") { OfflineBackupScreen(viewModel, navController) }
                        }
                    }
                }

                        if (activeTutorialDraft != null && activeTutorialDraft.isOpen) {
                            when (activeTutorialDraft.stage) {
                                TutorialStage.BIKE_BASICS,
                                TutorialStage.SPECS_AND_SCHEDULE -> {
                                    AddMotorcycleTutorialDialog(
                                        draft = activeTutorialDraft,
                                        statusMessage = tutorialStatusMessage,
                                        onDraftChanged = { viewModel.updateTutorialDraft(it) },
                                        onBuildPrompt = { draft, langCode -> viewModel.buildTutorialAiPrompt(draft, langCode) },
                                        onApplyLlmJson = { rawJson -> viewModel.applyTutorialLlmJson(rawJson) },
                                        onProceedToMaintenanceReview = { viewModel.proceedToMaintenanceReview() },
                                        onSaveBikeOnly = { viewModel.saveTutorialBikeOnly() },
                                        onDiscard = { deletePersisted -> viewModel.discardTutorial(deletePersisted) },
                                        onMinimize = { viewModel.minimizeNewBikeTutorial() }
                                    )
                                }
                                TutorialStage.MAINTENANCE_REVIEW -> {
                                    MaintenanceHistoryReviewDialog(
                                        draft = activeTutorialDraft,
                                        onUpdateItem = { viewModel.updateTutorialMaintenanceReviewItem(it) },
                                        onResetItem = { taskId -> viewModel.resetTutorialMaintenanceItemToExpected(taskId) },
                                        onAddTask = { task, km, date, neverDone ->
                                            viewModel.addTutorialMaintenanceTask(task, km, date, neverDone)
                                        },
                                        onSave = { viewModel.saveTutorialAndFinish() },
                                        onDiscard = { deletePersisted -> viewModel.discardTutorial(deletePersisted) },
                                        onMinimize = { viewModel.minimizeNewBikeTutorial() }
                                    )
                                }
                            }
                        }
                    }
            }
            }
        }
    }

    private fun requestRequiredPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val notGranted = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (notGranted.isNotEmpty()) {
            requestPermissionsLauncher.launch(notGranted.toTypedArray())
        }
    }

    private fun checkAndStartMonitoring() {
        val prefs = TelemetryPreferences(this)
        if (prefs.autoStartAbove5Kmh) {
            val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (hasFine || hasCoarse) {
                val intent = Intent(this, TelemetryForegroundService::class.java).apply {
                    action = TelemetryForegroundService.ACTION_START_MONITORING
                }
                try {
                    ContextCompat.startForegroundService(this, intent)
                } catch (_: Exception) {}
            }
        }
    }

    private fun startRideService(bikeId: String? = null) {
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            requestRequiredPermissions()
            return
        }

        val intent = Intent(this, TelemetryForegroundService::class.java).apply {
            action = TelemetryForegroundService.ACTION_START_RIDE
            putExtra(TelemetryForegroundService.EXTRA_MOTORCYCLE_ID, bikeId ?: "default_bike")
        }
        try {
            ContextCompat.startForegroundService(this, intent)
        } catch (_: Exception) {}
    }

    private fun stopRideService() {
        val intent = Intent(this, TelemetryForegroundService::class.java).apply {
            action = TelemetryForegroundService.ACTION_STOP_RIDE
        }
        try {
            startService(intent)
        } catch (_: Exception) {}
    }

    companion object {
        const val EXTRA_START_RIDE_VEHICLE_ID = "EXTRA_START_RIDE_VEHICLE_ID"
        const val ACTION_DEBUG_FREEZE_UI = "com.motogeek.telemetry.DEBUG_FREEZE_UI"
    }
}

@Composable
private fun InitialLanguagePickerDialog(
    onConfirm: (AppLang) -> Unit
) {
    val context = LocalContext.current
    var selectedLang by remember { mutableStateOf(AppLang.defaultForSystemLocale()) }
    val previewCtx = remember(context, selectedLang) { selectedLang.localizedContext(context) }

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = TftSurfaceDark,
            border = BorderStroke(1.dp, TitaniumBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Language,
                        contentDescription = null,
                        tint = TelemetryIceCyan,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Choose Language • เลือกภาษา • Vyberte jazyk",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Text(
                    text = previewCtx.getString(R.string.lang_picker_subtitle),
                    color = Color.LightGray,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppLang.entries.forEach { lang ->
                        val isSelected = selectedLang == lang
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) RacingAmberPrimary.copy(alpha = 0.14f) else CarbonObsidianBg,
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) RacingAmberPrimary else TitaniumBorder
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedLang = lang }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = lang.flagEmoji,
                                    fontSize = 24.sp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = lang.nativeName,
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = lang.englishName,
                                        color = if (isSelected) TelemetryIceCyan else Color.Gray,
                                        fontSize = 12.sp
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = RacingAmberPrimary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Text(
                    text = previewCtx.getString(R.string.lang_picker_change_later),
                    color = Color.Gray,
                    fontSize = 12.sp
                )

                Button(
                    onClick = { onConfirm(selectedLang) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = RacingAmberPrimary)
                ) {
                    Text(
                        text = previewCtx.getString(R.string.lang_picker_continue),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }
        }
    }
}
