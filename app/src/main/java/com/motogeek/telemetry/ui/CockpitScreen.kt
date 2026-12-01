package com.motogeek.telemetry.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.view.WindowManager
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.motogeek.telemetry.service.LiveTelemetryState
import com.motogeek.telemetry.service.TelemetryForegroundService
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.theme.WarningGold
import com.motogeek.telemetry.ui.theme.tr
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class CockpitLayoutMode {
    APEX_R, CIRCUIT, LAB
}

@Composable
fun CockpitScreen(viewModel: MainViewModel, onStartRide: () -> Unit, onStopRide: () -> Unit) {
    val telemetryState by viewModel.liveTelemetryState.collectAsState()
    val isDemoMode by viewModel.isDemoMode.collectAsState()
    val activeBike by viewModel.activeMotorcycle.collectAsState(initial = null)

    val animatedLeanAngle by animateFloatAsState(
        targetValue = telemetryState.leanAngleDeg.toFloat(),
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "leanAngle"
    )
    val animatedSpeed by animateFloatAsState(
        targetValue = telemetryState.currentSpeedKmh.toFloat(),
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "speed"
    )
    val animatedLongitudinalG by animateFloatAsState(
        targetValue = telemetryState.longitudinalG.toFloat(),
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "longitudinalG"
    )
    val animatedLateralG by animateFloatAsState(
        targetValue = telemetryState.lateralG.toFloat(),
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "lateralG"
    )

    val haptic = LocalHapticFeedback.current
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isRidingOrDemo = telemetryState.isRiding || isDemoMode
    var currentLayoutMode by remember { mutableStateOf(CockpitLayoutMode.APEX_R) }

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

    if (isLandscape) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Compact top bar: mode chips, compact Auto-Start & Sim (when idle), calibration badge
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CockpitLayoutMode.entries.forEach { mode ->
                    val isSelected = currentLayoutMode == mode
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentLayoutMode = mode
                        },
                        modifier = Modifier.height(30.dp),
                        label = {
                            Text(
                                text = mode.name.replace("_", "-"),
                                fontSize = 11.sp,
                                maxLines = 1,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    )
                }

                if (!isRidingOrDemo) {
                    FilterChip(
                        selected = telemetryState.autoStartAbove5Kmh,
                        onClick = {
                            val prefs = TelemetryPreferences(context)
                            prefs.autoStartAbove5Kmh = !prefs.autoStartAbove5Kmh
                            sendTelemetryServiceAction(context, TelemetryForegroundService.ACTION_SYNC_PREFS)
                        },
                        modifier = Modifier.height(30.dp),
                        label = {
                            Text(
                                text = tr("Auto-Start >20", "Auto-Štart >20"),
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    )
                    FilledTonalButton(
                        onClick = { viewModel.startDemoMode() },
                        modifier = Modifier.height(30.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = tr("Sim", "Simulácia"),
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }
                }

                Badge(
                    containerColor = if (telemetryState.calibrationStatus == "LOCKED") Color(0xFF00E676) else Color(0xFFFFEA00)
                ) {
                    Text(
                        text = localizedCalibrationStatus(telemetryState.calibrationStatus),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        fontSize = 10.sp,
                        maxLines = 1
                    )
                }

                if (telemetryState.isRiding && telemetryState.currentSpeedKmh < 1.0 && !isDemoMode) {
                    Badge(containerColor = MaterialTheme.colorScheme.tertiary) {
                        Text(
                            text = tr("AUTO-PAUSED", "AUTO-PAUZA"),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            color = Color.Black,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            if (activeBike == null && !isRidingOrDemo) {
                NullActiveBikeWarningBanner()
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val onPauseAction = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.pauseRide()
                }
                val onResumeAction = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.resumeRide()
                }
                val onStopAction = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (isDemoMode) viewModel.stopDemoMode() else onStopRide()
                }
                val onStartAction = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onStartRide()
                }
                val onCalibrateAction = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    sendTelemetryServiceAction(context, TelemetryForegroundService.ACTION_CALIBRATE_ZERO)
                }

                when (currentLayoutMode) {
                    CockpitLayoutMode.APEX_R -> {
                        // Left: Responsive Lean Gauge + inline peak & Reset
                        BoxWithConstraints(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            val gaugeSize = minOf(maxWidth, maxHeight).coerceIn(130.dp, 200.dp)
                            Box(modifier = Modifier.size(gaugeSize), contentAlignment = Alignment.Center) {
                                LeanAngleGauge(
                                    leanAngle = animatedLeanAngle.toDouble(),
                                    peakLeft = telemetryState.peakLeanLeftDeg,
                                    peakRight = telemetryState.peakLeanRightDeg
                                )
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "L ${telemetryState.peakLeanLeftDeg.toInt()}° • R ${telemetryState.peakLeanRightDeg.toInt()}°",
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color.LightGray,
                                        maxLines = 1
                                    )
                                    TextButton(
                                        onClick = { viewModel.resetPeaks() },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                        modifier = Modifier.height(22.dp)
                                    ) {
                                        Text(tr("Reset", "Nulovať"), fontSize = 10.sp, maxLines = 1)
                                    }
                                }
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
                            Text(
                                text = "${animatedSpeed.toInt()}",
                                fontSize = 48.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                            )
                            Text(text = "km/h", fontSize = 13.sp, color = Color.Gray)
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                MetricCard(
                                    label = tr("Avg Speed", "Priem. rýchlosť"),
                                    value = "${telemetryState.averageSpeedKmh.toInt()} km/h",
                                    modifier = Modifier.weight(1f).height(52.dp)
                                )
                                MetricCard(
                                    label = tr("Corners", "Zákruty"),
                                    value = "${telemetryState.leftCorners}L | ${telemetryState.rightCorners}R",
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
                                val gSize = minOf(maxWidth, maxHeight).coerceIn(90.dp, 140.dp)
                                Box(modifier = Modifier.size(gSize)) {
                                    GForceGauge(
                                        longitudinalG = animatedLongitudinalG.toDouble(),
                                        lateralG = animatedLateralG.toDouble()
                                    )
                                }
                            }
                            LandscapeActionControls(
                                isRidingOrDemo = isRidingOrDemo,
                                isDemoMode = isDemoMode,
                                isPaused = telemetryState.isPaused,
                                hasActiveBike = activeBike != null,
                                onPauseRide = onPauseAction,
                                onResumeRide = onResumeAction,
                                onStop = onStopAction,
                                onStartRide = onStartAction,
                                onCalibrateZero = onCalibrateAction
                            )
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
                                telemetryState = telemetryState,
                                animatedLongitudinalG = animatedLongitudinalG,
                                animatedLateralG = animatedLateralG
                            )
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            LandscapeActionControls(
                                isRidingOrDemo = isRidingOrDemo,
                                isDemoMode = isDemoMode,
                                isPaused = telemetryState.isPaused,
                                hasActiveBike = activeBike != null,
                                onPauseRide = onPauseAction,
                                onResumeRide = onResumeAction,
                                onStop = onStopAction,
                                onStartRide = onStartAction,
                                onCalibrateZero = onCalibrateAction
                            )
                        }
                    }

                    CockpitLayoutMode.LAB -> {
                        Box(
                            modifier = Modifier
                                .weight(1.8f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            LabLayout(telemetryState = telemetryState)
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            LandscapeActionControls(
                                isRidingOrDemo = isRidingOrDemo,
                                isDemoMode = isDemoMode,
                                isPaused = telemetryState.isPaused,
                                hasActiveBike = activeBike != null,
                                onPauseRide = onPauseAction,
                                onResumeRide = onResumeAction,
                                onStop = onStopAction,
                                onStartRide = onStartAction,
                                onCalibrateZero = onCalibrateAction
                            )
                        }
                    }
                }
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
                    .height(38.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(Color.DarkGray.copy(alpha = 0.3f), shape = MaterialTheme.shapes.large),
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
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                        ) {
                            Text(
                                text = mode.name.replace("_", "-"),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isSelected) Color(0xFF00E5FF) else Color.Gray,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }

                Badge(
                    containerColor = if (telemetryState.calibrationStatus == "LOCKED") Color(0xFF00E676) else Color(0xFFFFEA00)
                ) {
                    Text(
                        text = localizedCalibrationStatus(telemetryState.calibrationStatus),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        fontSize = 10.sp,
                        maxLines = 1
                    )
                }

                if (telemetryState.isRiding && telemetryState.currentSpeedKmh < 1.0 && !isDemoMode) {
                    Badge(containerColor = MaterialTheme.colorScheme.tertiary) {
                        Text(
                            text = tr("AUTO-PAUSED", "AUTO-PAUZA"),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            color = Color.Black,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            if (activeBike == null && !isRidingOrDemo) {
                NullActiveBikeWarningBanner()
            }

            // Main Telemetry Stage
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (currentLayoutMode) {
                    CockpitLayoutMode.APEX_R -> {
                        ApexRLayout(
                            telemetryState = telemetryState,
                            animatedLeanAngle = animatedLeanAngle,
                            animatedSpeed = animatedSpeed,
                            onResetPeaks = { viewModel.resetPeaks() }
                        )
                    }
                    CockpitLayoutMode.CIRCUIT -> {
                        CircuitLayout(
                            telemetryState = telemetryState,
                            animatedLongitudinalG = animatedLongitudinalG,
                            animatedLateralG = animatedLateralG
                        )
                    }
                    CockpitLayoutMode.LAB -> {
                        LabLayout(telemetryState = telemetryState)
                    }
                }
            }

            // Pre-ride compact utility row
            if (!isRidingOrDemo) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = telemetryState.autoStartAbove5Kmh,
                        onClick = {
                            val prefs = TelemetryPreferences(context)
                            prefs.autoStartAbove5Kmh = !prefs.autoStartAbove5Kmh
                            sendTelemetryServiceAction(context, TelemetryForegroundService.ACTION_SYNC_PREFS)
                        },
                        modifier = Modifier.height(32.dp),
                        label = {
                            Text(
                                text = tr("Auto-Start >20", "Auto-Štart >20"),
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    )
                    FilledTonalButton(
                        onClick = { viewModel.startDemoMode() },
                        modifier = Modifier.height(32.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = tr("Sim", "Simulácia"),
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            // Bottom Action Row: slim, compact, Calibrate 0° always accessible
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isRidingOrDemo) {
                    if (!isDemoMode && !telemetryState.isPaused) {
                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.pauseRide()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(40.dp)
                        ) {
                            Text(tr("PAUSE", "PAUZA"), color = Color.Black, fontSize = 12.sp, maxLines = 1)
                        }
                    } else if (!isDemoMode && telemetryState.isPaused) {
                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.resumeRide()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E676)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(40.dp)
                        ) {
                            Text(tr("RESUME", "POKRAČOVAŤ"), color = Color.Black, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            sendTelemetryServiceAction(context, TelemetryForegroundService.ACTION_CALIBRATE_ZERO)
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Text(tr("0° Cal", "0° Kal"), fontSize = 12.sp, maxLines = 1)
                    }
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (isDemoMode) viewModel.stopDemoMode() else onStopRide()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Text(
                            text = if (isDemoMode) tr("STOP SIM", "ZASTAVIŤ SIM") else tr("STOP", "ZASTAVIŤ"),
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                } else {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onStartRide()
                        },
                        enabled = activeBike != null,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Text(tr("START RIDE", "SPUSTIŤ JAZDU"), fontSize = 12.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            sendTelemetryServiceAction(context, TelemetryForegroundService.ACTION_CALIBRATE_ZERO)
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Text(tr("0° Cal", "0° Kal"), fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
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

@Composable
private fun localizedCalibrationStatus(status: String): String = when (status) {
    "LOCKED" -> tr("LOCKED", "UZAMKNUTÉ")
    "MANUAL 0° LOCKED" -> tr("MANUAL 0° LOCKED", "MANUÁLNE 0° UZAMKNUTÉ")
    "CALIBRATING POCKET MODE" -> tr("CALIBRATING POCKET MODE", "KALIBRÁCIA REŽIMU VRECKA")
    "SIMULATOR" -> tr("SIMULATOR", "SIMULÁTOR")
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
                    "Nie je vybraný žiadny motocykel. Vyberte alebo pridajte motorku v Garáži pre spustenie jazdy."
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
    onPauseRide: () -> Unit,
    onResumeRide: () -> Unit,
    onStop: () -> Unit,
    onStartRide: () -> Unit,
    onCalibrateZero: () -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isRidingOrDemo) {
            if (!isDemoMode && !isPaused) {
                Button(
                    onClick = onPauseRide,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Text(tr("PAUSE", "PAUZA"), color = Color.Black, fontSize = 11.sp, maxLines = 1)
                }
            } else if (!isDemoMode && isPaused) {
                Button(
                    onClick = onResumeRide,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E676)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Text(tr("RESUME", "POKRAČOVAŤ"), color = Color.Black, fontSize = 11.sp, maxLines = 1)
                }
            }
            OutlinedButton(
                onClick = onCalibrateZero,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text(tr("0°", "0°"), fontSize = 11.sp, maxLines = 1)
            }
            Button(
                onClick = onStop,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text(
                    text = if (isDemoMode) tr("STOP SIM", "ZASTAVIŤ SIM") else tr("STOP", "ZASTAVIŤ"),
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
        } else {
            Button(
                onClick = onStartRide,
                enabled = hasActiveBike,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text(tr("START", "ŠTART"), fontSize = 11.sp, maxLines = 1)
            }
            OutlinedButton(
                onClick = onCalibrateZero,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text(tr("0° Cal", "0° Kal"), fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

@Composable
fun LeanAngleGauge(leanAngle: Double, peakLeft: Double, peakRight: Double) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val sweepAngle = 110f
        val startAngle = 270f - (sweepAngle / 2f)
        val radius = size.minDimension / 2 - 20f
        val s = (radius / 100f).coerceAtLeast(0.5f)

        // Subtle mountain horizon & topographic contour lines in lower gauge (0.12f alpha)
        val horizonBaseY = center.y + radius * 0.56f
        val leftEdgeX = center.x - radius * 0.82f
        val rightEdgeX = center.x + radius * 0.82f

        val farRidgePath = Path().apply {
            moveTo(leftEdgeX, horizonBaseY)
            lineTo(center.x - radius * 0.48f, center.y + radius * 0.22f)
            lineTo(center.x - radius * 0.22f, center.y + radius * 0.38f)
            lineTo(center.x + radius * 0.06f, center.y + radius * 0.14f)
            lineTo(center.x + radius * 0.38f, center.y + radius * 0.36f)
            lineTo(center.x + radius * 0.58f, center.y + radius * 0.24f)
            lineTo(rightEdgeX, horizonBaseY)
            close()
        }
        drawPath(
            path = farRidgePath,
            color = Color(0xFF00BFA5).copy(alpha = 0.12f)
        )
        drawPath(
            path = farRidgePath,
            color = Color(0xFF00E5FF).copy(alpha = 0.12f),
            style = Stroke(width = 1.2f * s, join = StrokeJoin.Round)
        )

        val topoArc1 = Path().apply {
            moveTo(center.x - radius * 0.72f, center.y + radius * 0.48f)
            cubicTo(
                center.x - radius * 0.34f, center.y + radius * 0.34f,
                center.x + radius * 0.22f, center.y + radius * 0.58f,
                center.x + radius * 0.72f, center.y + radius * 0.44f
            )
        }
        val topoArc2 = Path().apply {
            moveTo(center.x - radius * 0.58f, center.y + radius * 0.64f)
            cubicTo(
                center.x - radius * 0.20f, center.y + radius * 0.50f,
                center.x + radius * 0.26f, center.y + radius * 0.70f,
                center.x + radius * 0.58f, center.y + radius * 0.58f
            )
        }
        drawPath(topoArc1, color = Color.White.copy(alpha = 0.12f), style = Stroke(width = 1.2f * s, cap = StrokeCap.Round))
        drawPath(topoArc2, color = Color(0xFF00BFA5).copy(alpha = 0.12f), style = Stroke(width = 1.1f * s, cap = StrokeCap.Round))
        drawLine(
            color = Color.White.copy(alpha = 0.12f),
            start = Offset(center.x - radius * 0.85f, center.y),
            end = Offset(center.x + radius * 0.85f, center.y),
            strokeWidth = 1f * s
        )

        // 5 Zones Colors
        val zoneColors = listOf(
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

        // Gradient Arc
        drawArc(
            brush = Brush.sweepGradient(
                colors = zoneColors,
                center = center
            ),
            startAngle = startAngle,
            sweepAngle = sweepAngle,
            useCenter = false,
            style = Stroke(width = 20f, cap = StrokeCap.Round)
        )

        // Tick marks
        for (i in -55..55 step 10) {
            val tickAngle = 270f + i
            val tickRadiusInner = radius - 15f
            val tickRadiusOuter = radius + 5f
            val startX = center.x + tickRadiusInner * cos(tickAngle * PI / 180).toFloat()
            val startY = center.y + tickRadiusInner * sin(tickAngle * PI / 180).toFloat()
            val endX = center.x + tickRadiusOuter * cos(tickAngle * PI / 180).toFloat()
            val endY = center.y + tickRadiusOuter * sin(tickAngle * PI / 180).toFloat()

            drawLine(
                color = Color.White.copy(alpha = 0.5f),
                start = Offset(startX, startY),
                end = Offset(endX, endY),
                strokeWidth = 2f
            )
        }

        // Animated peak-hold needles
        val drawPeak = { peakVal: Double, color: Color ->
            val peakAngle = 270f + peakVal
            val peakX = center.x + radius * cos(peakAngle * PI / 180).toFloat()
            val peakY = center.y + radius * sin(peakAngle * PI / 180).toFloat()
            drawLine(
                color = color.copy(alpha = 0.7f),
                start = center,
                end = Offset(peakX, peakY),
                strokeWidth = 4f,
                cap = StrokeCap.Round
            )
        }
        drawPeak(-peakLeft, Color.Red)
        drawPeak(peakRight, Color.Red)

        // Current Lean Needle
        val leanClamped = leanAngle.coerceIn(-55.0, 55.0).toFloat()
        val leanColor = when {
            kotlin.math.abs(leanClamped) < 15 -> Color(0xFF00E676)
            kotlin.math.abs(leanClamped) < 30 -> Color(0xFF00E5FF)
            kotlin.math.abs(leanClamped) < 40 -> Color(0xFFFFEA00)
            kotlin.math.abs(leanClamped) < 48 -> Color(0xFFFF5722)
            else -> Color(0xFFFF1744)
        }

        val centerAngle = 270f
        val needleAngle = centerAngle + leanClamped
        val needleX = center.x + radius * cos(needleAngle * PI / 180).toFloat()
        val needleY = center.y + radius * sin(needleAngle * PI / 180).toFloat()

        drawLine(
            color = leanColor,
            start = center,
            end = Offset(needleX, needleY),
            strokeWidth = 8f,
            cap = StrokeCap.Round
        )

        // Tilting Adventure / Dual-Sport front silhouette centered at gauge pivot
        rotate(degrees = leanClamped, pivot = center) {
            val cx = center.x
            val cy = center.y

            // Knobby front tire
            val tireW = 8.4f * s
            val tireH = 16f * s
            val tireTop = cy + 7.5f * s
            drawRoundRect(
                color = Color(0xFF141C22),
                topLeft = Offset(cx - tireW / 2f, tireTop),
                size = Size(tireW, tireH),
                cornerRadius = CornerRadius(3f * s, 3f * s)
            )
            drawRoundRect(
                color = Color(0xFF78909C),
                topLeft = Offset(cx - tireW / 2f, tireTop),
                size = Size(tireW, tireH),
                cornerRadius = CornerRadius(3f * s, 3f * s),
                style = Stroke(width = 1.4f * s)
            )
            // Knobby side tread blocks
            for (k in 0..3) {
                val ky = tireTop + (2.5f + k * 3.4f) * s
                drawLine(
                    color = Color(0xFFB0BEC5),
                    start = Offset(cx - tireW / 2f - 1.3f * s, ky),
                    end = Offset(cx - tireW / 2f + 1.2f * s, ky),
                    strokeWidth = 1.6f * s,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = Color(0xFFB0BEC5),
                    start = Offset(cx + tireW / 2f - 1.2f * s, ky),
                    end = Offset(cx + tireW / 2f + 1.3f * s, ky),
                    strokeWidth = 1.6f * s,
                    cap = StrokeCap.Round
                )
            }

            // Twin USD forks
            drawLine(
                color = Color(0xFFB0BEC5),
                start = Offset(cx - 7.2f * s, cy - 3.5f * s),
                end = Offset(cx - 5.2f * s, cy + 16f * s),
                strokeWidth = 2.4f * s,
                cap = StrokeCap.Round
            )
            drawLine(
                color = Color(0xFFB0BEC5),
                start = Offset(cx + 7.2f * s, cy - 3.5f * s),
                end = Offset(cx + 5.2f * s, cy + 16f * s),
                strokeWidth = 2.4f * s,
                cap = StrokeCap.Round
            )

            // High front fender beak (rally orange)
            val beakPath = Path().apply {
                moveTo(cx - 8.5f * s, cy + 4.2f * s)
                lineTo(cx + 8.5f * s, cy + 4.2f * s)
                lineTo(cx + 3.2f * s, cy + 9.2f * s)
                lineTo(cx - 3.2f * s, cy + 9.2f * s)
                close()
            }
            drawPath(beakPath, color = Color(0xFFFF5F1F))
            drawPath(
                beakPath,
                color = Color(0xFFFFAB91),
                style = Stroke(width = 0.9f * s, join = StrokeJoin.Round)
            )

            // Rally fairing cowl
            val cowlPath = Path().apply {
                moveTo(cx - 9.5f * s, cy - 6.5f * s)
                lineTo(cx + 9.5f * s, cy - 6.5f * s)
                lineTo(cx + 8f * s, cy + 2.5f * s)
                lineTo(cx - 8f * s, cy + 2.5f * s)
                close()
            }
            drawPath(cowlPath, color = Color(0xFF14242B))
            drawPath(
                cowlPath,
                color = Color(0xFF00BFA5).copy(alpha = 0.85f),
                style = Stroke(width = 1.2f * s, join = StrokeJoin.Round)
            )

            // Tall rally windscreen
            val screenPath = Path().apply {
                moveTo(cx - 7.5f * s, cy - 6.5f * s)
                lineTo(cx - 5.2f * s, cy - 22.5f * s)
                lineTo(cx + 5.2f * s, cy - 22.5f * s)
                lineTo(cx + 7.5f * s, cy - 6.5f * s)
                close()
            }
            drawPath(screenPath, color = Color(0xFF0D151A).copy(alpha = 0.82f))
            drawPath(
                screenPath,
                color = Color(0xFF00E5FF).copy(alpha = 0.9f),
                style = Stroke(width = 1.4f * s, join = StrokeJoin.Round)
            )

            // Wide ADV handlebars & handguards
            val barPath = Path().apply {
                moveTo(cx - 22.5f * s, cy - 5.2f * s)
                lineTo(cx - 16f * s, cy - 8.2f * s)
                lineTo(cx - 7f * s, cy - 6.5f * s)
                lineTo(cx + 7f * s, cy - 6.5f * s)
                lineTo(cx + 16f * s, cy - 8.2f * s)
                lineTo(cx + 22.5f * s, cy - 5.2f * s)
            }
            drawPath(
                barPath,
                color = Color(0xFFECEFF1),
                style = Stroke(width = 2.3f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            // Wraparound rally orange handguards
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
            drawPath(leftGuard, color = Color(0xFFFF5F1F), style = Stroke(width = 2.1f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(rightGuard, color = Color(0xFFFF5F1F), style = Stroke(width = 2.1f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))

            // Twin ADV rally headlights (warm amber glow + bright core)
            val leftLight = Offset(cx - 4.4f * s, cy - 2.2f * s)
            val rightLight = Offset(cx + 4.4f * s, cy - 2.2f * s)
            drawCircle(color = Color(0xFFFFB300).copy(alpha = 0.42f), radius = 4.2f * s, center = leftLight)
            drawCircle(color = Color(0xFFFFB300).copy(alpha = 0.42f), radius = 4.2f * s, center = rightLight)
            drawCircle(color = Color(0xFFFFF8E1), radius = 2.2f * s, center = leftLight)
            drawCircle(color = Color(0xFFFFF8E1), radius = 2.2f * s, center = rightLight)
        }
    }
}

@Composable
fun MetricCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.heightIn(min = 52.dp)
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
                color = Color.Gray,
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
fun GForceGauge(longitudinalG: Double, lateralG: Double) {
    // Ring buffer for comet trail
    val trailPoints = remember { mutableStateListOf<Pair<Double, Double>>() }

    LaunchedEffect(longitudinalG, lateralG) {
        trailPoints.add(Pair(longitudinalG, lateralG))
        if (trailPoints.size > 30) {
            trailPoints.removeAt(0)
        }
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val radius = size.minDimension / 2
        val maxG = 1.5 // Assuming max G for scale is 1.5G

        // Draw concentric circles
        for (i in 1..3) {
            drawCircle(
                color = Color.DarkGray.copy(alpha = 0.5f),
                radius = radius * (i / 3f),
                style = Stroke(width = 2f)
            )
        }

        // Draw crosshairs
        drawLine(
            color = Color.DarkGray.copy(alpha = 0.5f),
            start = Offset(center.x, 0f),
            end = Offset(center.x, size.height),
            strokeWidth = 2f
        )
        drawLine(
            color = Color.DarkGray.copy(alpha = 0.5f),
            start = Offset(0f, center.y),
            end = Offset(size.width, center.y),
            strokeWidth = 2f
        )

        // Draw comet trail
        trailPoints.forEachIndexed { index, point ->
            val alpha = (index + 1) / trailPoints.size.toFloat()
            val pointRadius = 10f * alpha
            val x = center.x + (((point.second / maxG).toFloat() * radius).takeIf { it.isFinite() } ?: 0f)
            val y = center.y - (((point.first / maxG).toFloat() * radius).takeIf { it.isFinite() } ?: 0f) // Invert Y so positive long G is up

            drawCircle(
                color = Color(0xFF00E5FF).copy(alpha = alpha),
                radius = pointRadius,
                center = Offset(x, y)
            )
        }

        // Draw current G-force point
        val currentX = center.x + (((lateralG / maxG).toFloat() * radius).takeIf { it.isFinite() } ?: 0f)
        val currentY = center.y - (((longitudinalG / maxG).toFloat() * radius).takeIf { it.isFinite() } ?: 0f)
        drawCircle(
            color = Color(0xFFFF2A54),
            radius = 12f,
            center = Offset(currentX, currentY)
        )
    }
}

@Composable
fun ApexRLayout(
    telemetryState: LiveTelemetryState,
    animatedLeanAngle: Float,
    animatedSpeed: Float,
    onResetPeaks: () -> Unit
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
            val gaugeSize = minOf(maxWidth, maxHeight).coerceIn(150.dp, 250.dp)
            Box(modifier = Modifier.size(gaugeSize), contentAlignment = Alignment.Center) {
                LeanAngleGauge(
                    leanAngle = animatedLeanAngle.toDouble(),
                    peakLeft = telemetryState.peakLeanLeftDeg,
                    peakRight = telemetryState.peakLeanRightDeg
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "${animatedSpeed.toInt()}",
                        fontSize = 44.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                    )
                    Text(text = "km/h", fontSize = 13.sp, color = Color.Gray)
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "L ${telemetryState.peakLeanLeftDeg.toInt()}° • R ${telemetryState.peakLeanRightDeg.toInt()}°",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color.LightGray,
                        maxLines = 1
                    )
                    TextButton(
                        onClick = onResetPeaks,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(24.dp)
                    ) {
                        Text(tr("Reset", "Nulovať"), fontSize = 10.sp, maxLines = 1)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricCard(
                label = tr("Avg Speed", "Priem. rýchlosť"),
                value = "${telemetryState.averageSpeedKmh.toInt()} km/h",
                modifier = Modifier.weight(1f).height(58.dp)
            )
            MetricCard(
                label = tr("Corners", "Zákruty"),
                value = "${telemetryState.leftCorners}L | ${telemetryState.rightCorners}R",
                modifier = Modifier.weight(1f).height(58.dp)
            )
        }
    }
}

@Composable
fun CircuitLayout(
    telemetryState: LiveTelemetryState,
    animatedLongitudinalG: Float,
    animatedLateralG: Float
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
                    longitudinalG = animatedLongitudinalG.toDouble(),
                    lateralG = animatedLateralG.toDouble()
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricCard(
                label = tr("Timer", "Časovač"),
                value = formatDuration(telemetryState.durationSeconds),
                modifier = Modifier.weight(1f).height(60.dp)
            )
            MetricCard(
                label = tr("Turn-In °/s", "Nájazd °/s"),
                value = "${telemetryState.peakRollRateDegPerSec.toInt()} °/s",
                modifier = Modifier.weight(1f).height(60.dp)
            )
            MetricCard(
                label = tr("Corner Score", "Skóre zákruty"),
                value = if (telemetryState.lastCornerScore > 0) "${telemetryState.lastCornerScore.toInt()} / 100" else "—",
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
    telemetryState: LiveTelemetryState
) {
    // Ring buffers for sparklines (approx 15 seconds at some sample rate, here we just keep last N for demo)
    val leanHistory = remember { mutableStateListOf<Float>() }
    val longGHistory = remember { mutableStateListOf<Float>() }
    val latGHistory = remember { mutableStateListOf<Float>() }

    LaunchedEffect(telemetryState.leanAngleDeg, telemetryState.longitudinalG, telemetryState.lateralG) {
        leanHistory.add(telemetryState.leanAngleDeg.toFloat())
        longGHistory.add(telemetryState.longitudinalG.toFloat())
        latGHistory.add(telemetryState.lateralG.toFloat())

        val maxPoints = 100 // Arbitrary demo limit
        if (leanHistory.size > maxPoints) leanHistory.removeAt(0)
        if (longGHistory.size > maxPoints) longGHistory.removeAt(0)
        if (latGHistory.size > maxPoints) latGHistory.removeAt(0)
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        SparklineChart(
            title = tr("Lean Angle (°)", "Uhol náklonu (°)"),
            data = leanHistory,
            color = Color(0xFF00E5FF),
            yRange = -60f..60f,
            modifier = Modifier.weight(1f)
        )
        SparklineChart(
            title = tr("Longitudinal G", "Pozdĺžne preťaženie G"),
            data = longGHistory,
            color = Color(0xFFFF2A54),
            yRange = -1.5f..1.5f,
            modifier = Modifier.weight(1f)
        )
        SparklineChart(
            title = tr("Lateral G", "Bočné preťaženie G"),
            data = latGHistory,
            color = Color(0xFFFFEA00),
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
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = Color.Gray,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.DarkGray.copy(alpha = 0.2f))
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (data.isEmpty()) return@Canvas

                val width = size.width
                val height = size.height
                val pointWidth = width / 100f // maxPoints

                val path = Path()
                data.forEachIndexed { index, value ->
                    val rawNorm = (value - yRange.start) / (yRange.endInclusive - yRange.start)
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
                    style = Stroke(width = 3f)
                )
            }
        }
    }
}
