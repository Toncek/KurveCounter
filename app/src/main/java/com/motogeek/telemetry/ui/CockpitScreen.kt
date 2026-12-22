package com.motogeek.telemetry.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.BuildConfig
import com.motogeek.telemetry.domain.ble.BleTelemetrySnapshot
import com.motogeek.telemetry.domain.ble.Obd2BatteryHealth
import com.motogeek.telemetry.domain.ble.Obd2ConnectionState
import com.motogeek.telemetry.domain.dsp.LeanAngleFilterPolicy
import com.motogeek.telemetry.launcher.ui.Obd2DiagnosticsDialog
import com.motogeek.telemetry.service.LiveTelemetryState
import com.motogeek.telemetry.service.SpeedUnit
import com.motogeek.telemetry.service.TelemetryForegroundService
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.theme.LocalMotoTheme
import com.motogeek.telemetry.ui.theme.RedlineCrimson
import com.motogeek.telemetry.ui.theme.WarningGold
import com.motogeek.telemetry.ui.theme.tr
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class CockpitLayoutMode {
    APEX_R, CIRCUIT, LAB, OBD_DASH
}

/** Low-frequency cockpit chrome flags so sibling chip/button bars do not recompose at 60fps. */
@Immutable
private data class CockpitChromeState(
    val isRiding: Boolean = false,
    val isPaused: Boolean = false,
    val isAutoPaused: Boolean = false,
    val calibrationStatus: String = "CALIBRATING POCKET MODE",
    val autoStartAbove5Kmh: Boolean = true
)

@Immutable
private data class CockpitStageCallbacks(
    val onResetPeaks: () -> Unit,
    val onOpenDiagnostics: () -> Unit
)

@Composable
internal fun <T> StateFlow<T>.collectAsStatePausable(paused: Boolean): State<T> {
    val state = remember(this) { mutableStateOf(value) }
    val isPaused by rememberUpdatedState(paused)
    LaunchedEffect(this, paused) {
        if (!isPaused) {
            collect { emission ->
                if (!isPaused) {
                    state.value = emission
                }
            }
        }
    }
    return state
}

private val LeanZoneColors = listOf(
    Color(0xFFFF1744), // Red > 48
    Color(0xFFFF5722), // Orange 40-48
    Color(0xFFFFEA00), // Yellow 30-40
    Color(0xFF00E5FF), // Cyan 15-30
    Color(0xFF00E676), // Green 0-15
    Color(0xFF00E5FF), // Cyan 15-30
    Color(0xFFFFEA00), // Yellow 30-40
    Color(0xFFFF5722), // Orange 40-48
    Color(0xFFFF1744)  // Red > 48
)

@Composable
fun CockpitScreen(
    viewModel: MainViewModel,
    onStartRide: () -> Unit,
    onStopRide: () -> Unit,
    onBackToHome: (() -> Unit)? = null,
    uiFrozen: Boolean = false
) {
    val chromeFlow = remember(viewModel) {
        viewModel.liveTelemetryState
            .map { state ->
                CockpitChromeState(
                    isRiding = state.isRiding,
                    isPaused = state.isPaused,
                    isAutoPaused = state.isRiding && state.currentSpeedKmh < 1.0,
                    calibrationStatus = state.calibrationStatus,
                    autoStartAbove5Kmh = state.autoStartAbove5Kmh
                )
            }
            .distinctUntilChanged()
    }
    val isFrozenState by rememberUpdatedState(uiFrozen)
    var chromeState by remember(chromeFlow) { mutableStateOf(CockpitChromeState()) }
    LaunchedEffect(chromeFlow, uiFrozen) {
        if (!isFrozenState) {
            chromeFlow.collect { emission ->
                if (!isFrozenState) {
                    chromeState = emission
                }
            }
        }
    }

    val isDemoMode by viewModel.isDemoMode.collectAsState()
    val activeBike by viewModel.activeMotorcycle.collectAsState(initial = null)
    val settings by viewModel.settingsSnapshot.collectAsState()
    val bleState by viewModel.bleTelemetryManager.snapshot.collectAsStatePausable(uiFrozen)

    val haptic = LocalHapticFeedback.current
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    val motoTheme = LocalMotoTheme.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isRidingOrDemo = chromeState.isRiding || isDemoMode
    var currentLayoutMode by remember { mutableStateOf(CockpitLayoutMode.APEX_R) }
    var showObdDialog by remember { mutableStateOf(false) }

    val autoStartThresholdLabel = remember(settings.speedUnit) {
        UnitFormatter.formatSpeed(20.0, settings.speedUnit)
    }

    DisposableEffect(isRidingOrDemo) {
        val window = (context as? Activity)?.window
        if (isRidingOrDemo) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val onPauseAction = remember(haptic, viewModel) {
        {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            viewModel.pauseRide()
        }
    }
    val onResumeAction = remember(haptic, viewModel) {
        {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            viewModel.resumeRide()
        }
    }
    val onStopAction = remember(haptic, isDemoMode, viewModel, onStopRide) {
        {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (isDemoMode) viewModel.stopDemoMode() else onStopRide()
        }
    }
    val onStartAction = remember(haptic, onStartRide) {
        {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onStartRide()
        }
    }
    val onCalibrateAction = remember(haptic, context) {
        {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            sendTelemetryServiceAction(context, TelemetryForegroundService.ACTION_CALIBRATE_ZERO)
        }
    }
    val onResetPeaksAction = remember(viewModel) {
        { viewModel.resetPeaks() }
    }

    val stageCallbacks = remember(onResetPeaksAction) {
        CockpitStageCallbacks(
            onResetPeaks = onResetPeaksAction,
            onOpenDiagnostics = { showObdDialog = true }
        )
    }

    if (isLandscape) {
        val isDvrLandscape = BuildConfig.IS_DVR_LAUNCHER
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Compact top bar: mode chips, Auto-Start & Sim (when idle), calibration badge
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (isDvrLandscape) 92.dp else 48.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(if (isDvrLandscape) 8.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isDvrLandscape && onBackToHome != null) {
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onBackToHome()
                        },
                        border = BorderStroke(1.5.dp, motoTheme.primary),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = motoTheme.surfaceElevated,
                            contentColor = motoTheme.primary
                        ),
                        modifier = Modifier
                            .heightIn(min = 92.dp)
                            .widthIn(min = 96.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = "← HOME",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1
                        )
                    }
                }

                CockpitLayoutMode.entries.forEach { mode ->
                    val isSelected = currentLayoutMode == mode
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentLayoutMode = mode
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = motoTheme.primary.copy(alpha = 0.2f),
                            selectedLabelColor = motoTheme.primary,
                            labelColor = motoTheme.textMuted
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            selectedBorderColor = motoTheme.primary,
                            borderColor = motoTheme.border
                        ),
                        modifier = if (isDvrLandscape) {
                            Modifier.heightIn(min = 92.dp).widthIn(min = 88.dp)
                        } else {
                            Modifier.heightIn(min = 44.dp)
                        },
                        label = {
                            Text(
                                text = mode.name.replace("_", "-"),
                                fontSize = if (isDvrLandscape) 13.sp else 11.sp,
                                maxLines = 1,
                                fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold
                            )
                        }
                    )
                }

                if (!isRidingOrDemo) {
                    FilterChip(
                        selected = chromeState.autoStartAbove5Kmh,
                        onClick = {
                            toggleAutoStartMonitoring(context, chromeState.autoStartAbove5Kmh)
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = motoTheme.secondary.copy(alpha = 0.2f),
                            selectedLabelColor = motoTheme.secondary
                        ),
                        modifier = if (isDvrLandscape) {
                            Modifier.heightIn(min = 92.dp).widthIn(min = 88.dp)
                        } else {
                            Modifier.heightIn(min = 44.dp)
                        },
                        label = {
                            Text(
                                text = tr(
                                    "Auto-Start >$autoStartThresholdLabel",
                                    "Auto-Štart >$autoStartThresholdLabel",
                                    "เริ่มอัตโนมัติ >$autoStartThresholdLabel"
                                ),
                                fontSize = if (isDvrLandscape) 12.sp else 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    )
                    FilledTonalButton(
                        onClick = { viewModel.startDemoMode() },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = motoTheme.surfaceElevated,
                            contentColor = motoTheme.primary
                        ),
                        modifier = if (isDvrLandscape) {
                            Modifier.heightIn(min = 92.dp).widthIn(min = 88.dp)
                        } else {
                            Modifier.heightIn(min = 44.dp)
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = tr("Sim", "Simulácia", "จำลอง"),
                            fontSize = if (isDvrLandscape) 14.sp else 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1
                        )
                    }
                }

                Badge(
                    containerColor = if (chromeState.calibrationStatus == "LOCKED") Color(0xFF00E676) else Color(0xFFFFEA00)
                ) {
                    Text(
                        text = localizedCalibrationStatus(chromeState.calibrationStatus),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        color = Color.Black,
                        fontWeight = FontWeight.Black,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }

                if (chromeState.isAutoPaused && !isDemoMode) {
                    Badge(containerColor = MaterialTheme.colorScheme.tertiary) {
                        Text(
                            text = tr("AUTO-PAUSED", "AUTO-PAUZA", "หยุดชั่วคราวอัตโนมัติ"),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            color = Color.Black,
                            fontWeight = FontWeight.Black,
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }
                }

                ObdStatusChip(
                    bleState = bleState,
                    modifier = if (isDvrLandscape) {
                        Modifier.heightIn(min = 92.dp).widthIn(min = 88.dp)
                    } else {
                        Modifier
                    },
                    onClick = { showObdDialog = true }
                )
            }

            if (activeBike == null && !isRidingOrDemo) {
                NullActiveBikeWarningBanner()
            }

            if (currentLayoutMode != CockpitLayoutMode.OBD_DASH &&
                (bleState.obdConnectionState == Obd2ConnectionState.CONNECTED || bleState.obd2 != null)
            ) {
                CockpitObdLiveBanner(
                    bleState = bleState,
                    onOpenDiagnostics = { showObdDialog = true }
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                CockpitLandscapeStage(
                    telemetryFlow = viewModel.liveTelemetryState,
                    bleState = bleState,
                    layoutMode = currentLayoutMode,
                    speedUnit = settings.speedUnit,
                    uiFrozen = uiFrozen,
                    callbacks = stageCallbacks,
                    controlsContent = {
                        LandscapeActionControls(
                            isRidingOrDemo = isRidingOrDemo,
                            isDemoMode = isDemoMode,
                            isPaused = chromeState.isPaused,
                            hasActiveBike = activeBike != null,
                            isDvrLandscape = isDvrLandscape,
                            onPauseRide = onPauseAction,
                            onResumeRide = onResumeAction,
                            onStop = onStopAction,
                            onStartRide = onStartAction,
                            onCalibrateZero = onCalibrateAction
                        )
                    }
                )
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Row: 3-mode segmented bar on left + Calibration/Auto-Pause badges on right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(motoTheme.surface, shape = MaterialTheme.shapes.large),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CockpitLayoutMode.entries.forEach { mode ->
                        val isSelected = currentLayoutMode == mode
                        TextButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                currentLayoutMode = mode
                            },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp)
                        ) {
                            Text(
                                text = mode.name.replace("_", "-"),
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isSelected) motoTheme.primary else motoTheme.textMuted,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }

                Badge(
                    containerColor = if (chromeState.calibrationStatus == "LOCKED") Color(0xFF00E676) else Color(0xFFFFEA00)
                ) {
                    Text(
                        text = localizedCalibrationStatus(chromeState.calibrationStatus),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        fontSize = 10.sp,
                        maxLines = 1
                    )
                }

                if (chromeState.isAutoPaused && !isDemoMode) {
                    Badge(containerColor = MaterialTheme.colorScheme.tertiary) {
                        Text(
                            text = tr("AUTO-PAUSED", "AUTO-PAUZA", "หยุดชั่วคราวอัตโนมัติ"),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            color = Color.Black,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            maxLines = 1
                        )
                    }
                }

                ObdStatusChip(
                    bleState = bleState,
                    onClick = { showObdDialog = true }
                )
            }

            if (activeBike == null && !isRidingOrDemo) {
                NullActiveBikeWarningBanner()
            }

            if (currentLayoutMode != CockpitLayoutMode.OBD_DASH &&
                (bleState.obdConnectionState == Obd2ConnectionState.CONNECTED || bleState.obd2 != null)
            ) {
                CockpitObdLiveBanner(
                    bleState = bleState,
                    onOpenDiagnostics = { showObdDialog = true }
                )
            }

            // Main Telemetry Stage (isolated from chrome so fast telemetry never recomposes top/bottom bars)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                CockpitPortraitStage(
                    telemetryFlow = viewModel.liveTelemetryState,
                    bleState = bleState,
                    layoutMode = currentLayoutMode,
                    speedUnit = settings.speedUnit,
                    uiFrozen = uiFrozen,
                    callbacks = stageCallbacks
                )
            }

            // Pre-ride glove-friendly utility row
            if (!isRidingOrDemo) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = chromeState.autoStartAbove5Kmh,
                        onClick = {
                            toggleAutoStartMonitoring(context, chromeState.autoStartAbove5Kmh)
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = motoTheme.secondary.copy(alpha = 0.2f),
                            selectedLabelColor = motoTheme.secondary
                        ),
                        modifier = Modifier.heightIn(min = 44.dp),
                        label = {
                            Text(
                                text = tr(
                                    "Auto-Start >$autoStartThresholdLabel",
                                    "Auto-Štart >$autoStartThresholdLabel",
                                    "เริ่มอัตโนมัติ >$autoStartThresholdLabel"
                                ),
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    )
                    FilledTonalButton(
                        onClick = { viewModel.startDemoMode() },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = motoTheme.surfaceElevated,
                            contentColor = motoTheme.primary
                        ),
                        modifier = Modifier.heightIn(min = 44.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = tr("Sim", "Simulácia", "จำลอง"),
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            // Bottom Action Row: glove-friendly height >= 48dp, Calibrate 0° always accessible
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isRidingOrDemo) {
                    if (!isDemoMode && !chromeState.isPaused) {
                        Button(
                            onClick = onPauseAction,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(tr("PAUSE", "PAUZA", "หยุดชั่วคราว"), color = Color.Black, fontSize = 12.sp, maxLines = 1)
                        }
                    } else if (!isDemoMode && chromeState.isPaused) {
                        Button(
                            onClick = onResumeAction,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E676)),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(tr("RESUME", "POKRAČOVAŤ", "ทำต่อ"), color = Color.Black, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = onCalibrateAction,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(tr("0° Cal", "0° Kal", "ตั้งค่า 0°"), fontSize = 12.sp, maxLines = 1)
                    }
                    Button(
                        onClick = onStopAction,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = if (isDemoMode) tr("STOP SIM", "ZASTAVIŤ SIM", "หยุดจำลอง") else tr("STOP", "ZASTAVIŤ", "หยุด"),
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                } else {
                    Button(
                        onClick = onStartAction,
                        enabled = activeBike != null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = motoTheme.primary,
                            contentColor = motoTheme.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(tr("START RIDE", "SPUSTIŤ JAZDU", "เริ่มขี่"), fontSize = 12.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onCalibrateAction,
                        border = BorderStroke(1.dp, motoTheme.secondary),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = motoTheme.secondary),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(tr("0° Cal", "0° Kal", "ตั้งค่า 0°"), fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
    }

    if (showObdDialog) {
        Obd2DiagnosticsDialog(
            bleState = bleState,
            bleTelemetryManager = viewModel.bleTelemetryManager,
            onDismiss = { showObdDialog = false }
        )
    }
}

@Composable
private fun ObdStatusChip(
    bleState: BleTelemetrySnapshot,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val obd2 = bleState.obd2
    val bgColor = when {
        obd2?.milOn == true ||
            obd2?.batteryHealth == Obd2BatteryHealth.KEY_ON_CRITICAL ||
            obd2?.batteryHealth == Obd2BatteryHealth.OVERCHARGE -> Color(0xFFD93025)
        obd2?.batteryHealth == Obd2BatteryHealth.KEY_ON_LOW ||
            obd2?.batteryHealth == Obd2BatteryHealth.CHARGING_LOW -> Color(0xFFF59E0B)
        bleState.obdConnectionState == Obd2ConnectionState.CONNECTED -> Color(0xFF1E8E3E)
        else -> Color(0xFF2B3442)
    }
    val textColor = if (bgColor == Color(0xFFF59E0B)) Color.Black else Color.White

    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "OBD",
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
    }
}

@Composable
private fun CockpitPortraitStage(
    telemetryFlow: StateFlow<LiveTelemetryState>,
    bleState: BleTelemetrySnapshot,
    layoutMode: CockpitLayoutMode,
    speedUnit: SpeedUnit,
    uiFrozen: Boolean,
    callbacks: CockpitStageCallbacks
) {
    val telemetryStateHolder = telemetryFlow.collectAsStatePausable(uiFrozen)
    val animatedLean = remember { Animatable(telemetryStateHolder.value.leanAngleDeg.toFloat()) }
    val animatedSpeed = remember { Animatable(telemetryStateHolder.value.currentSpeedKmh.toFloat()) }
    val animatedLongG = remember { Animatable(telemetryStateHolder.value.longitudinalG.toFloat()) }
    val animatedLatG = remember { Animatable(telemetryStateHolder.value.lateralG.toFloat()) }

    LaunchedEffect(telemetryStateHolder) {
        snapshotFlow { telemetryStateHolder.value.leanAngleDeg.toFloat() }
            .collectLatest { target ->
                animatedLean.animateTo(
                    target,
                    spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
                )
            }
    }
    LaunchedEffect(telemetryStateHolder) {
        snapshotFlow { telemetryStateHolder.value.currentSpeedKmh.toFloat() }
            .collectLatest { target ->
                animatedSpeed.animateTo(
                    target,
                    spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
                )
            }
    }
    LaunchedEffect(telemetryStateHolder) {
        snapshotFlow { telemetryStateHolder.value.longitudinalG.toFloat() }
            .collectLatest { target ->
                animatedLongG.animateTo(
                    target,
                    spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
                )
            }
    }
    LaunchedEffect(telemetryStateHolder) {
        snapshotFlow { telemetryStateHolder.value.lateralG.toFloat() }
            .collectLatest { target ->
                animatedLatG.animateTo(
                    target,
                    spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
                )
            }
    }

    when (layoutMode) {
        CockpitLayoutMode.APEX_R -> {
            ApexRLayout(
                telemetryStateHolder = telemetryStateHolder,
                leanAngleProvider = { animatedLean.value },
                speedKmhProvider = { animatedSpeed.value },
                speedUnit = speedUnit,
                onResetPeaks = callbacks.onResetPeaks
            )
        }
        CockpitLayoutMode.CIRCUIT -> {
            CircuitLayout(
                telemetryStateHolder = telemetryStateHolder,
                longitudinalGProvider = { animatedLongG.value.toDouble() },
                lateralGProvider = { animatedLatG.value.toDouble() }
            )
        }
        CockpitLayoutMode.LAB -> {
            LabLayout(telemetryStateHolder = telemetryStateHolder)
        }
        CockpitLayoutMode.OBD_DASH -> {
            ObdRaceDashStageHost(
                telemetryStateHolder = telemetryStateHolder,
                bleState = bleState,
                speedUnit = speedUnit,
                isLandscape = false,
                onOpenDiagnostics = callbacks.onOpenDiagnostics
            )
        }
    }
}

@Composable
private fun CockpitLandscapeStage(
    telemetryFlow: StateFlow<LiveTelemetryState>,
    bleState: BleTelemetrySnapshot,
    layoutMode: CockpitLayoutMode,
    speedUnit: SpeedUnit,
    uiFrozen: Boolean,
    callbacks: CockpitStageCallbacks,
    controlsContent: @Composable () -> Unit
) {
    val telemetryStateHolder = telemetryFlow.collectAsStatePausable(uiFrozen)
    val animatedLean = remember { Animatable(telemetryStateHolder.value.leanAngleDeg.toFloat()) }
    val animatedSpeed = remember { Animatable(telemetryStateHolder.value.currentSpeedKmh.toFloat()) }
    val animatedLongG = remember { Animatable(telemetryStateHolder.value.longitudinalG.toFloat()) }
    val animatedLatG = remember { Animatable(telemetryStateHolder.value.lateralG.toFloat()) }

    LaunchedEffect(telemetryStateHolder) {
        snapshotFlow { telemetryStateHolder.value.leanAngleDeg.toFloat() }
            .collectLatest { target ->
                animatedLean.animateTo(
                    target,
                    spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
                )
            }
    }
    LaunchedEffect(telemetryStateHolder) {
        snapshotFlow { telemetryStateHolder.value.currentSpeedKmh.toFloat() }
            .collectLatest { target ->
                animatedSpeed.animateTo(
                    target,
                    spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
                )
            }
    }
    LaunchedEffect(telemetryStateHolder) {
        snapshotFlow { telemetryStateHolder.value.longitudinalG.toFloat() }
            .collectLatest { target ->
                animatedLongG.animateTo(
                    target,
                    spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
                )
            }
    }
    LaunchedEffect(telemetryStateHolder) {
        snapshotFlow { telemetryStateHolder.value.lateralG.toFloat() }
            .collectLatest { target ->
                animatedLatG.animateTo(
                    target,
                    spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
                )
            }
    }

    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when (layoutMode) {
            CockpitLayoutMode.APEX_R -> {
                // Left: Responsive Lean Gauge + dedicated peak & glove-friendly Reset pill below
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        val gaugeSize = minOf(maxWidth, maxHeight).coerceIn(110.dp, 190.dp)
                        Box(modifier = Modifier.size(gaugeSize)) {
                            LeanAngleGauge(
                                leanAngleProvider = { animatedLean.value },
                                peakLeftProvider = { telemetryStateHolder.value.peakLeanLeftDeg },
                                peakRightProvider = { telemetryStateHolder.value.peakLeanRightDeg }
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PeakPairLabel(telemetryStateHolder = telemetryStateHolder)
                        GloveResetPillButton(onClick = callbacks.onResetPeaks)
                    }
                }

                // Center: Speed & Compact Avg Speed / Corners
                Column(
                    modifier = Modifier
                        .weight(0.95f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    DigitalSpeedReadout(
                        speedKmhProvider = { animatedSpeed.value },
                        speedUnit = speedUnit,
                        stacked = true
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DerivedMetricCard(
                            label = tr("Avg Speed", "Priem. rýchlosť", "ความเร็วเฉลี่ย"),
                            valueProvider = {
                                UnitFormatter.formatSpeed(telemetryStateHolder.value.averageSpeedKmh, speedUnit)
                            },
                            modifier = Modifier.weight(1f).height(52.dp)
                        )
                        DerivedMetricCard(
                            label = tr("Corners", "Zákruty", "ทางโค้ง"),
                            valueProvider = {
                                val s = telemetryStateHolder.value
                                "${s.leftCorners}L | ${s.rightCorners}R"
                            },
                            modifier = Modifier.weight(1f).height(52.dp)
                        )
                    }
                }

                // Right: Responsive GForceGauge + Slim Controls
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        val gSize = minOf(maxWidth, maxHeight).coerceIn(85.dp, 140.dp)
                        Box(modifier = Modifier.size(gSize)) {
                            GForceGauge(
                                rawLongitudinalGProvider = { telemetryStateHolder.value.longitudinalG },
                                rawLateralGProvider = { telemetryStateHolder.value.lateralG },
                                longitudinalGProvider = { animatedLongG.value.toDouble() },
                                lateralGProvider = { animatedLatG.value.toDouble() }
                            )
                        }
                    }
                    controlsContent()
                }
            }

            CockpitLayoutMode.CIRCUIT -> {
                Box(
                    modifier = Modifier
                        .weight(1.8f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    CircuitLayout(
                        telemetryStateHolder = telemetryStateHolder,
                        longitudinalGProvider = { animatedLongG.value.toDouble() },
                        lateralGProvider = { animatedLatG.value.toDouble() }
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    controlsContent()
                }
            }

            CockpitLayoutMode.LAB -> {
                Box(
                    modifier = Modifier
                        .weight(1.8f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    LabLayout(telemetryStateHolder = telemetryStateHolder)
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    controlsContent()
                }
            }

            CockpitLayoutMode.OBD_DASH -> {
                Box(
                    modifier = Modifier
                        .weight(2.1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    ObdRaceDashStageHost(
                        telemetryStateHolder = telemetryStateHolder,
                        bleState = bleState,
                        speedUnit = speedUnit,
                        isLandscape = true,
                        onOpenDiagnostics = callbacks.onOpenDiagnostics
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(0.9f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    controlsContent()
                }
            }
        }
    }
}

@Composable
private fun ObdRaceDashStageHost(
    telemetryStateHolder: State<LiveTelemetryState>,
    bleState: BleTelemetrySnapshot,
    speedUnit: SpeedUnit,
    isLandscape: Boolean,
    onOpenDiagnostics: () -> Unit
) {
    ObdRaceDashLayout(
        telemetryState = telemetryStateHolder.value,
        bleState = bleState,
        speedUnit = speedUnit,
        isLandscape = isLandscape,
        onOpenDiagnostics = onOpenDiagnostics
    )
}

@Composable
private fun PeakPairLabel(telemetryStateHolder: State<LiveTelemetryState>) {
    val text by remember(telemetryStateHolder) {
        derivedStateOf {
            LeanAngleFilterPolicy.formatPeakPair(
                telemetryStateHolder.value.peakLeanLeftDeg,
                telemetryStateHolder.value.peakLeanRightDeg
            )
        }
    }
    Text(
        text = text,
        fontSize = 12.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        maxLines = 1
    )
}

@Composable
private fun GloveResetPillButton(onClick: () -> Unit) {
    val motoTheme = LocalMotoTheme.current
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.5.dp, motoTheme.primary),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = motoTheme.surfaceElevated,
            contentColor = motoTheme.textPrimary
        ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
        modifier = Modifier
            .heightIn(min = 94.dp)
            .widthIn(min = 96.dp)
    ) {
        Text(
            text = tr("Reset", "Nulovať", "รีเซ็ต"),
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
    }
}

@Composable
private fun DerivedMetricCard(
    label: String,
    valueProvider: () -> String,
    modifier: Modifier = Modifier
) {
    val value by remember(valueProvider) { derivedStateOf(valueProvider) }
    MetricCard(label = label, value = value, modifier = modifier)
}

@Composable
private fun DigitalSpeedReadout(
    speedKmhProvider: () -> Float,
    speedUnit: SpeedUnit,
    stacked: Boolean = false
) {
    val displaySpeed by remember(speedKmhProvider, speedUnit) {
        derivedStateOf {
            UnitFormatter.convertSpeedFromKmh(speedKmhProvider().toDouble(), speedUnit).toInt()
        }
    }

    if (stacked) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "$displaySpeed",
                fontSize = 48.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
            )
            Text(text = speedUnit.label, fontSize = 13.sp, color = Color.Gray)
        }
    } else {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "$displaySpeed",
                fontSize = 44.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
            )
            Text(
                text = speedUnit.label,
                fontSize = 14.sp,
                color = Color.Gray,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }
    }
}

private fun sendTelemetryServiceAction(context: Context, action: String) {
    val intent = Intent(context, TelemetryForegroundService::class.java).apply {
        this.action = action
    }
    try {
        context.startService(intent)
    } catch (_: Exception) {}
}

/** Persists the auto-start preference and starts or stops standby monitoring immediately. */
private fun toggleAutoStartMonitoring(context: Context, currentEnabled: Boolean) {
    val nextEnabled = !currentEnabled
    TelemetryPreferences(context).autoStartAbove5Kmh = nextEnabled
    if (nextEnabled) {
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (hasFine || hasCoarse) {
            val intent = Intent(context, TelemetryForegroundService::class.java).apply {
                action = TelemetryForegroundService.ACTION_START_MONITORING
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {
            }
        } else {
            sendTelemetryServiceAction(context, TelemetryForegroundService.ACTION_SYNC_PREFS)
        }
    } else {
        sendTelemetryServiceAction(context, TelemetryForegroundService.ACTION_STOP_MONITORING)
    }
}

@Composable
private fun localizedCalibrationStatus(status: String): String = when (status.uppercase()) {
    "LOCKED" -> tr("LOCKED", "UZAMKNUTÉ", "ล็อกแล้ว")
    "MANUAL 0° LOCKED" -> tr("MANUAL 0° LOCKED", "MANUÁLNE 0° UZAMKNUTÉ", "ล็อก 0° ด้วยตนเอง")
    "GRAVITY_LOCKED" -> tr("GRAVITY LOCKED", "GRAVITÁCIA UZAMKNUTÁ", "ล็อกแรงโน้มถ่วงแล้ว")
    "CALIBRATING POCKET MODE" -> tr("CALIBRATING POCKET MODE", "KALIBRÁCIA REŽIMU VRECKA", "กำลังปรับเทียบโหมดพกพา")
    "SIMULATOR" -> tr("SIMULATOR", "SIMULÁTOR", "โหมดจำลอง")
    "WAITING" -> tr("WAITING", "ČAKÁ SA", "กำลังรอ")
    else -> status
}

@Composable
private fun NullActiveBikeWarningBanner(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = WarningGold.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, WarningGold.copy(alpha = 0.7f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = WarningGold,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = tr(
                    "No active motorcycle selected. Select or add a bike in Garage to start a ride.",
                    "Nie je vybraný žiadny motocykel. Vyberte alebo pridajte motorku v Garáži pre spustenie jazdy.",
                    "ยังไม่ได้เลือกรถจักรยานยนต์ กรุณาเลือกหรือเพิ่มรถในโรงรถเพื่อเริ่มการขี่"
                ),
                color = WarningGold,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LandscapeActionControls(
    isRidingOrDemo: Boolean,
    isDemoMode: Boolean,
    isPaused: Boolean,
    hasActiveBike: Boolean,
    isDvrLandscape: Boolean = false,
    onPauseRide: () -> Unit,
    onResumeRide: () -> Unit,
    onStop: () -> Unit,
    onStartRide: () -> Unit,
    onCalibrateZero: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val btnModifier = if (isDvrLandscape) {
        Modifier.heightIn(min = 92.dp).widthIn(min = 88.dp)
    } else {
        Modifier.heightIn(min = 44.dp)
    }
    val btnFontSize = if (isDvrLandscape) 14.sp else 11.sp
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isRidingOrDemo) {
            if (!isDemoMode && !isPaused) {
                Button(
                    onClick = onPauseRide,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = btnModifier
                ) {
                    Text(tr("PAUSE", "PAUZA", "หยุดชั่วคราว"), color = Color.Black, fontSize = btnFontSize, maxLines = 1)
                }
            } else if (!isDemoMode && isPaused) {
                Button(
                    onClick = onResumeRide,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E676)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = btnModifier
                ) {
                    Text(tr("RESUME", "POKRAČOVAŤ", "ทำต่อ"), color = Color.Black, fontSize = btnFontSize, maxLines = 1)
                }
            }
            OutlinedButton(
                onClick = onCalibrateZero,
                border = BorderStroke(1.dp, motoTheme.secondary),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = motoTheme.secondary),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = btnModifier
            ) {
                Text(tr("0°", "0°", "0°"), fontSize = btnFontSize, maxLines = 1)
            }
            Button(
                onClick = onStop,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = btnModifier
            ) {
                Text(
                    text = if (isDemoMode) tr("STOP SIM", "ZASTAVIŤ SIM", "หยุดจำลอง") else tr("STOP", "ZASTAVIŤ", "หยุด"),
                    fontSize = btnFontSize,
                    maxLines = 1
                )
            }
        } else {
            Button(
                onClick = onStartRide,
                enabled = hasActiveBike,
                colors = ButtonDefaults.buttonColors(
                    containerColor = motoTheme.primary,
                    contentColor = motoTheme.onPrimary
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = btnModifier
            ) {
                Text(tr("START", "ŠTART", "เริ่ม"), fontSize = btnFontSize, maxLines = 1)
            }
            OutlinedButton(
                onClick = onCalibrateZero,
                border = BorderStroke(1.dp, motoTheme.secondary),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = motoTheme.secondary),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = btnModifier
            ) {
                Text(tr("0° Cal", "0° Kal", "ตั้งค่า 0°"), fontSize = btnFontSize, maxLines = 1)
            }
        }
    }
}

@Composable
fun LeanAngleGauge(
    leanAngleProvider: () -> Float,
    peakLeftProvider: () -> Double,
    peakRightProvider: () -> Double
) {
    val motoTheme = LocalMotoTheme.current
    key(motoTheme) {
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                val sweepAngle = 110f
                val startAngle = 270f - (sweepAngle / 2f)
                val radius = size.minDimension / 2f - 20f
                val s = (radius / 100f).coerceAtLeast(0.5f)
                val gaugeCenter = Offset(size.width / 2f, size.height / 2f)
                val cx = gaugeCenter.x
                val cy = gaugeCenter.y

                // Cached mountain horizon & topographic contours
                val horizonBaseY = cy + radius * 0.56f
                val leftEdgeX = cx - radius * 0.82f
                val rightEdgeX = cx + radius * 0.82f

                val farRidgePath = Path().apply {
                    moveTo(leftEdgeX, horizonBaseY)
                    lineTo(cx - radius * 0.48f, cy + radius * 0.22f)
                    lineTo(cx - radius * 0.22f, cy + radius * 0.38f)
                    lineTo(cx + radius * 0.06f, cy + radius * 0.14f)
                    lineTo(cx + radius * 0.38f, cy + radius * 0.36f)
                    lineTo(cx + radius * 0.58f, cy + radius * 0.24f)
                    lineTo(rightEdgeX, horizonBaseY)
                    close()
                }
                val topoArc1 = Path().apply {
                    moveTo(cx - radius * 0.72f, cy + radius * 0.48f)
                    cubicTo(
                        cx - radius * 0.34f, cy + radius * 0.34f,
                        cx + radius * 0.22f, cy + radius * 0.58f,
                        cx + radius * 0.72f, cy + radius * 0.44f
                    )
                }
                val topoArc2 = Path().apply {
                    moveTo(cx - radius * 0.58f, cy + radius * 0.64f)
                    cubicTo(
                        cx - radius * 0.20f, cy + radius * 0.50f,
                        cx + radius * 0.26f, cy + radius * 0.70f,
                        cx + radius * 0.58f, cy + radius * 0.58f
                    )
                }

                // Cached gradient brush & strokes
                val sweepBrush = Brush.sweepGradient(
                    colors = LeanZoneColors,
                    center = gaugeCenter
                )
                val arcStroke = Stroke(width = 20f, cap = StrokeCap.Round)
                val ridgeStroke = Stroke(width = 1.2f * s, join = StrokeJoin.Round)
                val topoArc1Stroke = Stroke(width = 1.2f * s, cap = StrokeCap.Round)
                val topoArc2Stroke = Stroke(width = 1.1f * s, cap = StrokeCap.Round)

                // Cached tick mark endpoints
                val tickRadiusInner = radius - 15f
                val tickRadiusOuter = radius + 5f
                val tickOffsets = (-55..55 step 10).map { i ->
                    val tickAngleRad = (270f + i) * PI / 180.0
                    val cosA = cos(tickAngleRad).toFloat()
                    val sinA = sin(tickAngleRad).toFloat()
                    Offset(cx + tickRadiusInner * cosA, cy + tickRadiusInner * sinA) to
                        Offset(cx + tickRadiusOuter * cosA, cy + tickRadiusOuter * sinA)
                }

                // Cached motorcycle front silhouette geometry around center
                val tireW = 8.4f * s
                val tireH = 16f * s
                val tireTop = cy + 7.5f * s
                val tireTopLeft = Offset(cx - tireW / 2f, tireTop)
                val tireSize = Size(tireW, tireH)
                val tireCorner = CornerRadius(3f * s, 3f * s)
                val tireStroke = Stroke(width = 1.4f * s)

                val treadLines = (0..3).flatMap { k ->
                    val ky = tireTop + (2.5f + k * 3.4f) * s
                    listOf(
                        Offset(cx - tireW / 2f - 1.3f * s, ky) to Offset(cx - tireW / 2f + 1.2f * s, ky),
                        Offset(cx + tireW / 2f - 1.2f * s, ky) to Offset(cx + tireW / 2f + 1.3f * s, ky)
                    )
                }

                val leftForkStart = Offset(cx - 7.2f * s, cy - 3.5f * s)
                val leftForkEnd = Offset(cx - 5.2f * s, cy + 16f * s)
                val rightForkStart = Offset(cx + 7.2f * s, cy - 3.5f * s)
                val rightForkEnd = Offset(cx + 5.2f * s, cy + 16f * s)

                val beakPath = Path().apply {
                    moveTo(cx - 8.5f * s, cy + 4.2f * s)
                    lineTo(cx + 8.5f * s, cy + 4.2f * s)
                    lineTo(cx + 3.2f * s, cy + 9.2f * s)
                    lineTo(cx - 3.2f * s, cy + 9.2f * s)
                    close()
                }
                val beakStroke = Stroke(width = 0.9f * s, join = StrokeJoin.Round)

                val cowlPath = Path().apply {
                    moveTo(cx - 9.5f * s, cy - 6.5f * s)
                    lineTo(cx + 9.5f * s, cy - 6.5f * s)
                    lineTo(cx + 8f * s, cy + 2.5f * s)
                    lineTo(cx - 8f * s, cy + 2.5f * s)
                    close()
                }
                val cowlStroke = Stroke(width = 1.2f * s, join = StrokeJoin.Round)

                val screenPath = Path().apply {
                    moveTo(cx - 7.5f * s, cy - 6.5f * s)
                    lineTo(cx - 5.2f * s, cy - 22.5f * s)
                    lineTo(cx + 5.2f * s, cy - 22.5f * s)
                    lineTo(cx + 7.5f * s, cy - 6.5f * s)
                    close()
                }
                val screenStroke = Stroke(width = 1.4f * s, join = StrokeJoin.Round)

                val barPath = Path().apply {
                    moveTo(cx - 22.5f * s, cy - 5.2f * s)
                    lineTo(cx - 16f * s, cy - 8.2f * s)
                    lineTo(cx - 7f * s, cy - 6.5f * s)
                    lineTo(cx + 7f * s, cy - 6.5f * s)
                    lineTo(cx + 16f * s, cy - 8.2f * s)
                    lineTo(cx + 22.5f * s, cy - 5.2f * s)
                }
                val barStroke = Stroke(width = 2.3f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)

                val leftGuard = Path().apply {
                    moveTo(cx - 22.8f * s, cy - 5.4f * s)
                    lineTo(cx - 20.5f * s, cy - 1.2f * s)
                    lineTo(cx - 14.5f * s, cy - 2.4f * s)
                }
                val rightGuard = Path().apply {
                    moveTo(cx + 22.8f * s, cy - 5.4f * s)
                    lineTo(cx + 20.5f * s, cy - 1.2f * s)
                    lineTo(cx + 14.5f * s, cy - 2.4f * s)
                }
                val guardStroke = Stroke(width = 2.1f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)

                val leftLight = Offset(cx - 4.4f * s, cy - 2.2f * s)
                val rightLight = Offset(cx + 4.4f * s, cy - 2.2f * s)
                val horizonStart = Offset(cx - radius * 0.85f, cy)
                val horizonEnd = Offset(cx + radius * 0.85f, cy)

                // Precomputed colors
                val ridgeFillColor = motoTheme.secondary.copy(alpha = 0.14f)
                val ridgeStrokeColor = motoTheme.secondary.copy(alpha = 0.25f)
                val topo1Color = Color.White.copy(alpha = 0.12f)
                val topo2Color = motoTheme.secondary.copy(alpha = 0.14f)
                val tickColor = Color.White.copy(alpha = 0.5f)
                val peakColor = RedlineCrimson.copy(alpha = 0.7f)
                val tireFillColor = motoTheme.surface
                val tireStrokeColor = Color(0xFF78909C)
                val forkColor = Color(0xFFB0BEC5)
                val beakFillColor = motoTheme.primary
                val beakStrokeColor = motoTheme.primary.copy(alpha = 0.7f)
                val cowlFillColor = motoTheme.surfaceElevated
                val cowlStrokeColor = motoTheme.secondary.copy(alpha = 0.85f)
                val screenFillColor = motoTheme.background.copy(alpha = 0.82f)
                val screenStrokeColor = motoTheme.primary.copy(alpha = 0.9f)
                val barColor = Color(0xFFECEFF1)
                val lightGlowColor = motoTheme.gaugeGlow
                val lightCoreColor = Color(0xFFFFF8E1)

                onDrawBehind {
                    // Mountains & topographic contours
                    drawPath(path = farRidgePath, color = ridgeFillColor)
                    drawPath(path = farRidgePath, color = ridgeStrokeColor, style = ridgeStroke)
                    drawPath(path = topoArc1, color = topo1Color, style = topoArc1Stroke)
                    drawPath(path = topoArc2, color = topo2Color, style = topoArc2Stroke)
                    drawLine(
                        color = topo1Color,
                        start = horizonStart,
                        end = horizonEnd,
                        strokeWidth = 1f * s
                    )

                    // Gradient Arc
                    drawArc(
                        brush = sweepBrush,
                        startAngle = startAngle,
                        sweepAngle = sweepAngle,
                        useCenter = false,
                        style = arcStroke
                    )

                    // Tick marks
                    for (i in tickOffsets.indices) {
                        val tick = tickOffsets[i]
                        drawLine(
                            color = tickColor,
                            start = tick.first,
                            end = tick.second,
                            strokeWidth = 2f
                        )
                    }

                    // Peak-hold needles
                    val peakLeftAngle = (270.0 - peakLeftProvider()) * PI / 180.0
                    drawLine(
                        color = peakColor,
                        start = center,
                        end = Offset(
                            cx + radius * cos(peakLeftAngle).toFloat(),
                            cy + radius * sin(peakLeftAngle).toFloat()
                        ),
                        strokeWidth = 4f,
                        cap = StrokeCap.Round
                    )
                    val peakRightAngle = (270.0 + peakRightProvider()) * PI / 180.0
                    drawLine(
                        color = peakColor,
                        start = center,
                        end = Offset(
                            cx + radius * cos(peakRightAngle).toFloat(),
                            cy + radius * sin(peakRightAngle).toFloat()
                        ),
                        strokeWidth = 4f,
                        cap = StrokeCap.Round
                    )

                    // Current Lean Needle
                    val leanClamped = leanAngleProvider().coerceIn(-55f, 55f)
                    val absLean = kotlin.math.abs(leanClamped)
                    val leanColor = when {
                        absLean < 15f -> Color(0xFF00E676)
                        absLean < 30f -> Color(0xFF00E5FF)
                        absLean < 40f -> Color(0xFFFFEA00)
                        absLean < 48f -> Color(0xFFFF5722)
                        else -> Color(0xFFFF1744)
                    }
                    val needleAngleRad = (270f + leanClamped) * PI / 180.0
                    drawLine(
                        color = leanColor,
                        start = center,
                        end = Offset(
                            cx + radius * cos(needleAngleRad).toFloat(),
                            cy + radius * sin(needleAngleRad).toFloat()
                        ),
                        strokeWidth = 8f,
                        cap = StrokeCap.Round
                    )

                    // Tilting Adventure / Dual-Sport front silhouette centered at gauge pivot
                    rotate(degrees = leanClamped, pivot = center) {
                        drawRoundRect(
                            color = tireFillColor,
                            topLeft = tireTopLeft,
                            size = tireSize,
                            cornerRadius = tireCorner
                        )
                        drawRoundRect(
                            color = tireStrokeColor,
                            topLeft = tireTopLeft,
                            size = tireSize,
                            cornerRadius = tireCorner,
                            style = tireStroke
                        )
                        for (i in treadLines.indices) {
                            val tread = treadLines[i]
                            drawLine(
                                color = forkColor,
                                start = tread.first,
                                end = tread.second,
                                strokeWidth = 1.6f * s,
                                cap = StrokeCap.Round
                            )
                        }
                        drawLine(
                            color = forkColor,
                            start = leftForkStart,
                            end = leftForkEnd,
                            strokeWidth = 2.4f * s,
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = forkColor,
                            start = rightForkStart,
                            end = rightForkEnd,
                            strokeWidth = 2.4f * s,
                            cap = StrokeCap.Round
                        )
                        drawPath(beakPath, color = beakFillColor)
                        drawPath(beakPath, color = beakStrokeColor, style = beakStroke)
                        drawPath(cowlPath, color = cowlFillColor)
                        drawPath(cowlPath, color = cowlStrokeColor, style = cowlStroke)
                        drawPath(screenPath, color = screenFillColor)
                        drawPath(screenPath, color = screenStrokeColor, style = screenStroke)
                        drawPath(barPath, color = barColor, style = barStroke)
                        drawPath(leftGuard, color = beakFillColor, style = guardStroke)
                        drawPath(rightGuard, color = beakFillColor, style = guardStroke)
                        drawCircle(color = lightGlowColor, radius = 4.2f * s, center = leftLight)
                        drawCircle(color = lightGlowColor, radius = 4.2f * s, center = rightLight)
                        drawCircle(color = lightCoreColor, radius = 2.2f * s, center = leftLight)
                        drawCircle(color = lightCoreColor, radius = 2.2f * s, center = rightLight)
                    }
                }
            }
        )
    }
}

@Composable
fun MetricCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    Card(
        modifier = modifier.heightIn(min = 52.dp),
        colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
        border = BorderStroke(1.dp, motoTheme.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = motoTheme.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFeatureSettings = "tnum",
                    fontFamily = FontFamily.Monospace
                ),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun GForceGauge(
    rawLongitudinalGProvider: () -> Double,
    rawLateralGProvider: () -> Double,
    longitudinalGProvider: () -> Double,
    lateralGProvider: () -> Double
) {
    val motoTheme = LocalMotoTheme.current
    // Ring buffer for comet trail (10Hz samples); read inside onDrawBehind so outer scope stays idle
    val trailPoints = remember { mutableStateListOf<Pair<Double, Double>>() }

    LaunchedEffect(rawLongitudinalGProvider, rawLateralGProvider) {
        snapshotFlow { rawLongitudinalGProvider() to rawLateralGProvider() }
            .collect { sample ->
                trailPoints.add(sample)
                if (trailPoints.size > 30) {
                    trailPoints.removeAt(0)
                }
            }
    }

    key(motoTheme) {
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val radius = size.minDimension / 2f
                    val maxG = 1.5
                    val gridStroke = Stroke(width = 2f)
                    val gridColor = motoTheme.border.copy(alpha = 0.7f)
                    val trailBaseColor = motoTheme.secondary
                    val dotColor = RedlineCrimson
                    val ringRadii = floatArrayOf(radius / 3f, radius * (2f / 3f), radius)
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val vStart = Offset(cx, 0f)
                    val vEnd = Offset(cx, size.height)
                    val hStart = Offset(0f, cy)
                    val hEnd = Offset(size.width, cy)

                    onDrawBehind {
                        // Concentric circles
                        for (r in ringRadii) {
                            drawCircle(
                                color = gridColor,
                                radius = r,
                                style = gridStroke
                            )
                        }

                        // Crosshairs
                        drawLine(color = gridColor, start = vStart, end = vEnd, strokeWidth = 2f)
                        drawLine(color = gridColor, start = hStart, end = hEnd, strokeWidth = 2f)

                        // Comet trail
                        val count = trailPoints.size
                        if (count > 0) {
                            val invCount = 1f / count.toFloat()
                            for (index in 0 until count) {
                                val point = trailPoints[index]
                                val alpha = (index + 1) * invCount
                                val pointRadius = 10f * alpha
                                val x = center.x + (((point.second / maxG).toFloat() * radius).takeIf { it.isFinite() } ?: 0f)
                                val y = center.y - (((point.first / maxG).toFloat() * radius).takeIf { it.isFinite() } ?: 0f)

                                drawCircle(
                                    color = trailBaseColor.copy(alpha = alpha),
                                    radius = pointRadius,
                                    center = Offset(x, y)
                                )
                            }
                        }

                        // Current G-force point
                        val currentLat = lateralGProvider()
                        val currentLong = longitudinalGProvider()
                        val currentX = center.x + (((currentLat / maxG).toFloat() * radius).takeIf { it.isFinite() } ?: 0f)
                        val currentY = center.y - (((currentLong / maxG).toFloat() * radius).takeIf { it.isFinite() } ?: 0f)
                        drawCircle(
                            color = dotColor,
                            radius = 12f,
                            center = Offset(currentX, currentY)
                        )
                    }
                }
        )
    }
}

@Composable
fun ApexRLayout(
    telemetryStateHolder: State<LiveTelemetryState>,
    leanAngleProvider: () -> Float,
    speedKmhProvider: () -> Float,
    speedUnit: SpeedUnit,
    onResetPeaks: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Dedicated Lean Angle Gauge stage (no speed text overlapping bike/mountains)
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val gaugeSize = minOf(maxWidth, maxHeight).coerceIn(140.dp, 240.dp)
            Box(modifier = Modifier.size(gaugeSize)) {
                LeanAngleGauge(
                    leanAngleProvider = leanAngleProvider,
                    peakLeftProvider = { telemetryStateHolder.value.peakLeanLeftDeg },
                    peakRightProvider = { telemetryStateHolder.value.peakLeanRightDeg }
                )
            }
        }

        // Dedicated Speed readout row cleanly below the gauge & mountains
        DigitalSpeedReadout(
            speedKmhProvider = speedKmhProvider,
            speedUnit = speedUnit,
            stacked = false
        )

        // Peak lean + glove-friendly Reset pill button row
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PeakPairLabel(telemetryStateHolder = telemetryStateHolder)
            GloveResetPillButton(onClick = onResetPeaks)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DerivedMetricCard(
                label = tr("Avg Speed", "Priem. rýchlosť", "ความเร็วเฉลี่ย"),
                valueProvider = { UnitFormatter.formatSpeed(telemetryStateHolder.value.averageSpeedKmh, speedUnit) },
                modifier = Modifier.weight(1f).height(58.dp)
            )
            DerivedMetricCard(
                label = tr("Corners", "Zákruty", "ทางโค้ง"),
                valueProvider = {
                    val s = telemetryStateHolder.value
                    "${s.leftCorners}L | ${s.rightCorners}R"
                },
                modifier = Modifier.weight(1f).height(58.dp)
            )
        }
    }
}

@Composable
fun CircuitLayout(
    telemetryStateHolder: State<LiveTelemetryState>,
    longitudinalGProvider: () -> Double,
    lateralGProvider: () -> Double
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val gaugeSize = minOf(maxWidth, maxHeight).coerceIn(120.dp, 190.dp)
            Box(modifier = Modifier.size(gaugeSize)) {
                GForceGauge(
                    rawLongitudinalGProvider = { telemetryStateHolder.value.longitudinalG },
                    rawLateralGProvider = { telemetryStateHolder.value.lateralG },
                    longitudinalGProvider = longitudinalGProvider,
                    lateralGProvider = lateralGProvider
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DerivedMetricCard(
                label = tr("Timer", "Časovač", "จับเวลา"),
                valueProvider = { formatDuration(telemetryStateHolder.value.durationSeconds) },
                modifier = Modifier.weight(1f).height(60.dp)
            )
            DerivedMetricCard(
                label = tr("Turn-In °/s", "Nájazd °/s", "อัตราเอียง °/s"),
                valueProvider = { "${telemetryStateHolder.value.peakRollRateDegPerSec.toInt()} °/s" },
                modifier = Modifier.weight(1f).height(60.dp)
            )
            DerivedMetricCard(
                label = tr("Corner Score", "Skóre zákruty", "คะแนนเข้าโค้ง"),
                valueProvider = {
                    val score = telemetryStateHolder.value.lastCornerScore
                    if (score > 0) "${score.toInt()} / 100" else "—"
                },
                modifier = Modifier.weight(1f).height(60.dp)
            )
        }
    }
}

fun formatDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s) else String.format(java.util.Locale.US, "%02d:%02d", m, s)
}

@Composable
fun LabLayout(
    telemetryStateHolder: State<LiveTelemetryState>
) {
    val motoTheme = LocalMotoTheme.current
    // Ring buffers for sparklines; mutated via snapshotFlow and read inside onDrawBehind
    val leanHistory = remember { mutableStateListOf<Float>() }
    val longGHistory = remember { mutableStateListOf<Float>() }
    val latGHistory = remember { mutableStateListOf<Float>() }

    LaunchedEffect(telemetryStateHolder) {
        snapshotFlow {
            val s = telemetryStateHolder.value
            Triple(s.leanAngleDeg.toFloat(), s.longitudinalG.toFloat(), s.lateralG.toFloat())
        }.collect { (lean, longG, latG) ->
            leanHistory.add(lean)
            longGHistory.add(longG)
            latGHistory.add(latG)

            val maxPoints = 100
            if (leanHistory.size > maxPoints) leanHistory.removeAt(0)
            if (longGHistory.size > maxPoints) longGHistory.removeAt(0)
            if (latGHistory.size > maxPoints) latGHistory.removeAt(0)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        SparklineChart(
            title = tr("Lean Angle (°)", "Uhol náklonu (°)", "มุมเอียง (°)"),
            data = leanHistory,
            color = motoTheme.secondary,
            yRange = -60f..60f,
            modifier = Modifier.weight(1f)
        )
        SparklineChart(
            title = tr("Longitudinal G", "Pozdĺžne preťaženie G", "แรง G แนวหน้า-หลัง"),
            data = longGHistory,
            color = RedlineCrimson,
            yRange = -1.5f..1.5f,
            modifier = Modifier.weight(1f)
        )
        SparklineChart(
            title = tr("Lateral G", "Bočné preťaženie G", "แรง G ด้านข้าง"),
            data = latGHistory,
            color = motoTheme.primary,
            yRange = -1.5f..1.5f,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun SparklineChart(
    title: String,
    data: List<Float>,
    color: Color,
    yRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = motoTheme.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(motoTheme.surface)
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val path = Path()
                        val stroke = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        val width = size.width
                        val height = size.height
                        val pointWidth = width / 100f
                        val rangeSpan = (yRange.endInclusive - yRange.start).takeIf { it != 0f } ?: 1f

                        onDrawBehind {
                            if (data.isEmpty()) return@onDrawBehind

                            path.reset()
                            for (index in data.indices) {
                                val rawNorm = (data[index] - yRange.start) / rangeSpan
                                val normalizedY = (1f - rawNorm).takeIf { it.isFinite() } ?: 0.5f
                                val x = (index * pointWidth).takeIf { it.isFinite() } ?: 0f
                                val y = (normalizedY * height).takeIf { it.isFinite() } ?: 0f

                                if (index == 0) {
                                    path.moveTo(x, y)
                                } else {
                                    path.lineTo(x, y)
                                }
                            }

                            drawPath(
                                path = path,
                                color = color,
                                style = stroke
                            )
                        }
                    }
            )
        }
    }
}
