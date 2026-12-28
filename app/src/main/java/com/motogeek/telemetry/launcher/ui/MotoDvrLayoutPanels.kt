package com.motogeek.telemetry.launcher.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.domain.ble.BleTelemetrySnapshot
import com.motogeek.telemetry.domain.ble.Obd2BatteryHealth
import com.motogeek.telemetry.domain.ble.Obd2ConnectionState
import com.motogeek.telemetry.domain.ble.Obd2EngineThermalState
import com.motogeek.telemetry.domain.ble.Obd2Protocol
import com.motogeek.telemetry.domain.dsp.LeanAngleFilterPolicy
import com.motogeek.telemetry.launcher.DvrHomeLayoutMode
import com.motogeek.telemetry.launcher.DvrHomeLayoutPolicy
import com.motogeek.telemetry.launcher.DvrStoragePolicy
import com.motogeek.telemetry.launcher.MediaDeckUiState
import com.motogeek.telemetry.launcher.MotoMediaNotificationListener
import com.motogeek.telemetry.launcher.OemTelemetryState
import com.motogeek.telemetry.launcher.OemTpmsPolicy
import com.motogeek.telemetry.launcher.SdHealthLevel
import com.motogeek.telemetry.launcher.ThermalTier
import com.motogeek.telemetry.service.LiveTelemetryState
import com.motogeek.telemetry.ui.components.FittedMetricText
import com.motogeek.telemetry.ui.theme.LocalMotoTheme
import com.motogeek.telemetry.ui.theme.MotoThemePalette
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val AlertCrimson = Color(0xFFD93025)
private val OkGreen = Color(0xFF1E8E3E)
private val OkGreenText = Color(0xFF34A853)
private val DVR_MEDIA_PLACEHOLDERS = setOf("car", "null", "unknown", "audio")

internal fun formatDvrMediaHeader(sourceLabel: String, title: String): String {
    val cleanSource = sourceLabel.trim().takeUnless {
        it.isEmpty() || it.lowercase(Locale.US) in DVR_MEDIA_PLACEHOLDERS
    }
    val cleanTitle = title.trim().takeUnless {
        it.isEmpty() || it.lowercase(Locale.US) in DVR_MEDIA_PLACEHOLDERS
    }
    return when {
        cleanSource == null && cleanTitle == null -> "Media Ready"
        cleanSource == null -> cleanTitle!!
        cleanTitle == null -> cleanSource
        cleanSource.equals(cleanTitle, ignoreCase = true) -> cleanTitle
        else -> "$cleanSource: $cleanTitle"
    }
}

@Immutable
data class DvrRailTelemetryModel(
    val speedKmh: Int,
    val leanAngleDeg: Double,
    val peakLeanLeftDeg: Double,
    val peakLeanRightDeg: Double,
    val cornerCount: Int,
    val altitudeMeters: Double,
    val bearingDeg: Double,
    val hasLiveGps: Boolean,
    val frontPsi: Float?,
    val rearPsi: Float?,
    val tpmsUnit: String,
    val tpmsLowWarnPsi: Float,
    val tpmsHighWarnPsi: Float,
    val tpmsLiveThisRide: Boolean,
    val tpmsIsStale: Boolean,
    val socTempC: Int?,
    val cpuTempStatus: Int,
    val thermalTier: ThermalTier,
    val adbWifiEnabled: Boolean,
    val isOnHomeWifi: Boolean,
    val cam1Online: Boolean,
    val sdFreeGb: Float?,
    val isWifiConnected: Boolean,
    val dvrRecording: Boolean,
    val dvrSegmentLabel: String,
    val showSavedFeedback: Boolean,
    val currentVolPct: Int,
    val hasObd: Boolean,
    val engineRpm: Int?,
    val peakRpm: Int?,
    val estimatedGear: String,
    val coolantTempC: Double?,
    val coolantThermalState: Obd2EngineThermalState,
    val batteryVoltageV: Double?,
    val batteryHealth: Obd2BatteryHealth,
    val throttlePct: Double?,
    val milOn: Boolean,
    val mediaSourceLabel: String,
    val mediaTitle: String,
    val mediaIsPlaying: Boolean,
    val mediaIsAudiobook: Boolean,
    val mediaPackageName: String,
    val isMediaListenerConnected: Boolean,
    val isRiding: Boolean = false,
    val hasOemDvrCamera: Boolean = true,
    val bikeBadgeLabel: String = "V-STROM 650"
)

@Immutable
data class DvrRailActions(
    val onLockVideo: () -> Unit,
    val onToggleCameraPreview: () -> Unit,
    val onVolumeDown: () -> Unit,
    val onVolumeUp: () -> Unit,
    val onOpenObd: () -> Unit,
    val onOpenCockpit: () -> Unit,
    val onToggleRide: () -> Unit = {}
)

fun buildDvrRailTelemetryModel(
    telemetryState: LiveTelemetryState,
    bleState: BleTelemetrySnapshot,
    oemState: OemTelemetryState,
    mediaState: MediaDeckUiState,
    hasLiveGps: Boolean,
    isMediaListenerConnected: Boolean,
    isWifiConnected: Boolean,
    isOnHomeWifi: Boolean,
    dvrSegmentLabel: String,
    showSavedFeedback: Boolean,
    currentVolPct: Int,
    hasOemDvrCamera: Boolean,
    bikeBadgeLabel: String
): DvrRailTelemetryModel {
    val obd2 = bleState.obd2
    val coolantC = obd2?.coolantTempC
    val coolantThermal = obd2?.thermalState
        ?.takeIf { it != Obd2EngineThermalState.UNKNOWN }
        ?: Obd2Protocol.classifyEngineThermalState(coolantC)
    return DvrRailTelemetryModel(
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
        isMediaListenerConnected = isMediaListenerConnected,
        isRiding = telemetryState.isRiding,
        hasOemDvrCamera = hasOemDvrCamera,
        bikeBadgeLabel = bikeBadgeLabel
    )
}

@Composable
fun RacingHomeRail(
    modifier: Modifier = Modifier,
    mm: PhysicalMmScaler,
    model: DvrRailTelemetryModel,
    actions: DvrRailActions
) {
    val motoTheme = LocalMotoTheme.current
    val rpmVal = model.engineRpm
    val peakRpm = model.peakRpm
    val leanDeg = model.leanAngleDeg.roundToInt()

    Column(
        modifier = modifier.fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(mm.v(1.2f))
    ) {
        // Top (0.40f): 12-segment shift light + Gear + Monospace RPM/PEAK + Speed/Coolant/Batt + status strip
        PanelCard(
            modifier = Modifier
                .weight(0.40f)
                .fillMaxWidth()
                .clickable(onClick = actions.onOpenObd),
            mm = mm,
            showLeftAccent = true
        ) {
            // 12-segment LED RPM / shift-light bar (0..10,500)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                val activeSegments = ((rpmVal ?: 0) / 10_500f * 12f).roundToInt().coerceIn(0, 12)
                for (seg in 0 until 12) {
                    val litColor = when {
                        seg >= 11 -> AlertCrimson
                        seg >= 9 -> Color(0xFFFF6D00)
                        seg >= 6 -> motoTheme.primary
                        else -> motoTheme.secondary
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(9.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (seg < activeSegments) litColor else motoTheme.surfaceElevated)
                    )
                }
            }

            // Giant themed Gear badge + Big monospace RPM + PEAK
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 48.dp, height = 44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(motoTheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    FittedMetricText(
                        text = model.estimatedGear,
                        color = motoTheme.onPrimary,
                        maxFontSize = 26.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = null
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End
                ) {
                    FittedMetricText(
                        text = rpmVal?.let { String.format(Locale.US, "%,d", it) } ?: "----",
                        color = if ((rpmVal ?: 0) >= 9_500) AlertCrimson else Color.White,
                        maxFontSize = 26.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.Black
                    )
                    FittedMetricText(
                        text = "RPM  PEAK ${peakRpm?.let { String.format(Locale.US, "%,d", it) } ?: "--"}",
                        color = motoTheme.textMuted,
                        maxFontSize = 11.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Speed, Coolant, Battery & passive status strip (ZERO clickable pills)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    FittedMetricText(
                        text = "${model.speedKmh}",
                        color = Color.White,
                        maxFontSize = 20.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = null
                    )
                    Text(
                        text = " km/h",
                        color = motoTheme.textMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                }
                FittedMetricText(
                    text = model.coolantTempC?.let { "${it.roundToInt()}°C" } ?: "--°C",
                    color = coolantColorFor(model.coolantThermalState, motoTheme),
                    maxFontSize = 14.sp,
                    minFontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = null
                )
                FittedMetricText(
                    text = model.batteryVoltageV?.let { String.format(Locale.US, "%.1fV", it) } ?: "--V",
                    color = batteryColorFor(model.batteryHealth, motoTheme),
                    maxFontSize = 14.sp,
                    minFontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = null
                )
                if (model.milOn) {
                    RailStatusPill(label = "MIL", bgColor = AlertCrimson, textColor = Color.White)
                }
            }

            DvrPassiveStatusStrip(model = model, includeObd = false)
        }

        // Middle (0.34f): Giant Live Lean Angle + horizontal lean bar + Peak L/R + Corners + Throttle %
        PanelCard(
            modifier = Modifier
                .weight(0.34f)
                .fillMaxWidth()
                .clickable(onClick = actions.onOpenCockpit),
            mm = mm
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FittedMetricText(
                    text = LeanAngleFilterPolicy.formatSignedLean(model.leanAngleDeg),
                    color = motoTheme.primary,
                    maxFontSize = 28.sp,
                    minFontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = null,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Column(horizontalAlignment = Alignment.End) {
                    FittedMetricText(
                        text = "PK ${LeanAngleFilterPolicy.formatPeakPair(model.peakLeanLeftDeg, model.peakLeanRightDeg)}",
                        color = Color.White,
                        maxFontSize = 12.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = null
                    )
                    Text(
                        text = if (model.isRiding || model.cornerCount > 0) "CORNERS ${model.cornerCount}" else "STBY · C 0",
                        color = motoTheme.secondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1
                    )
                }
            }

            // Horizontal centered lean bar (-55° .. +55°)
            val leanFraction = (abs(model.leanAngleDeg) / 55.0).toFloat().coerceIn(0f, 1f)
            val leanBarColor = when {
                abs(leanDeg) >= 42 -> AlertCrimson
                abs(leanDeg) >= 28 -> motoTheme.primary
                else -> motoTheme.secondary
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(motoTheme.surfaceElevated),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
                    if (model.leanAngleDeg < 0.0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(leanFraction)
                                .fillMaxHeight()
                                .background(leanBarColor)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(Color.White)
                )
                Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                    if (model.leanAngleDeg > 0.0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(leanFraction)
                                .fillMaxHeight()
                                .background(leanBarColor)
                        )
                    }
                }
            }

            // Throttle % bar
            val tpsFraction = ((model.throttlePct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FittedMetricText(
                    text = "TPS ${model.throttlePct?.let { "${it.roundToInt()}%" } ?: "--%"}",
                    color = Color.White,
                    maxFontSize = 12.sp,
                    minFontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = null
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(motoTheme.surfaceElevated)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(tpsFraction)
                            .fillMaxHeight()
                            .background(if (tpsFraction >= 0.85f) motoTheme.primary else motoTheme.secondary)
                    )
                }
            }
        }

        // Bottom (0.26f): Glove-sized SAVE DVR (or REC/STOP RIDE) + VOL- + VOL+ + DASH
        Row(
            modifier = Modifier
                .weight(0.26f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(mm.h(0.9f))
        ) {
            PrimaryDvrOrRideButton(
                dvrLabel = if (model.showSavedFeedback) "SAVED ✓" else "● SAVE",
                hasOemDvrCamera = model.hasOemDvrCamera,
                dvrRecording = model.dvrRecording,
                showSavedFeedback = model.showSavedFeedback,
                isRiding = model.isRiding,
                modifier = Modifier.weight(0.34f),
                fontSizeSp = 14,
                onLockVideo = actions.onLockVideo,
                onToggleRide = actions.onToggleRide
            )
            RailActionButton(
                label = "VOL-",
                modifier = Modifier.weight(0.21f),
                fontSizeSp = 14,
                onClick = actions.onVolumeDown
            )
            RailActionButton(
                label = "VOL+",
                modifier = Modifier.weight(0.21f),
                fontSizeSp = 14,
                onClick = actions.onVolumeUp
            )
            RailActionButton(
                label = "DASH",
                containerColor = motoTheme.primary,
                textColor = motoTheme.onPrimary,
                borderColor = motoTheme.primary,
                modifier = Modifier.weight(0.24f),
                fontSizeSp = 14,
                onClick = actions.onOpenCockpit
            )
        }
    }
}

@Composable
fun OffroadHomeRail(
    modifier: Modifier = Modifier,
    mm: PhysicalMmScaler,
    model: DvrRailTelemetryModel,
    actions: DvrRailActions
) {
    val motoTheme = LocalMotoTheme.current
    val frontWarn = OemTpmsPolicy.isPressureOutOfRange(
        model.frontPsi,
        model.tpmsLowWarnPsi,
        model.tpmsHighWarnPsi
    )
    val rearWarn = OemTpmsPolicy.isPressureOutOfRange(
        model.rearPsi,
        model.tpmsLowWarnPsi,
        model.tpmsHighWarnPsi
    )
    val altText = model.altitudeMeters.takeIf { it.isFinite() }
        ?.let { "${it.roundToInt()} m" } ?: "-- m"
    val compassSector = DvrHomeLayoutPolicy.formatCompassHeading(model.bearingDeg)
    val bearingText = if (model.bearingDeg.isFinite()) {
        val normDeg = (((model.bearingDeg % 360.0) + 360.0) % 360.0).roundToInt() % 360
        String.format(Locale.US, "%s %03d°", compassSector, normDeg)
    } else {
        "-- ---°"
    }

    Column(
        modifier = modifier.fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(mm.v(1.2f))
    ) {
        // Top (0.40f): Oversized Front & Rear TPMS boxes + Speed + passive ADB/GPS header
        PanelCard(
            modifier = Modifier
                .weight(0.40f)
                .fillMaxWidth()
                .clickable(onClick = actions.onOpenCockpit),
            mm = mm,
            showLeftAccent = true
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    FittedMetricText(
                        text = "${model.speedKmh}",
                        color = Color.White,
                        maxFontSize = 26.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = null
                    )
                    Text(
                        text = " km/h",
                        color = motoTheme.textMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 3.dp)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (model.adbWifiEnabled) {
                        RailStatusPill(
                            label = if (model.isOnHomeWifi) "ADB" else "ADB!",
                            bgColor = if (model.isOnHomeWifi) motoTheme.border else AlertCrimson,
                            textColor = Color.White
                        )
                    }
                    if (model.hasOemDvrCamera && !model.cam1Online) {
                        RailStatusPill(label = "CAM1 OFF", bgColor = Color(0xFFFA903E), textColor = Color.Black)
                    }
                    RailStatusPill(
                        label = if (model.hasLiveGps) "GPS LOCK" else "GPS WAIT",
                        bgColor = if (model.hasLiveGps) Color(0xFF153622) else motoTheme.border,
                        textColor = if (model.hasLiveGps) OkGreenText else motoTheme.textMuted,
                        borderColor = if (model.hasLiveGps) OkGreenText else null
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f))
            ) {
                TpmsPressureBox(
                    prefix = "F",
                    psi = model.frontPsi,
                    unit = model.tpmsUnit,
                    isWarn = frontWarn,
                    modifier = Modifier.weight(1f)
                )
                TpmsPressureBox(
                    prefix = "R",
                    psi = model.rearPsi,
                    unit = model.tpmsUnit,
                    isWarn = rearWarn,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Middle (0.34f): Trail & Thermal Telemetry grid (non-clickable cells inside clickable card)
        PanelCard(
            modifier = Modifier
                .weight(0.34f)
                .fillMaxWidth()
                .clickable(onClick = actions.onOpenObd),
            mm = mm
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TrailMetricCell(
                    label = "ALT",
                    value = altText,
                    valueColor = Color.White,
                    modifier = Modifier.weight(1f)
                )
                TrailMetricCell(
                    label = "HDG",
                    value = bearingText,
                    valueColor = motoTheme.primary,
                    modifier = Modifier.weight(1f)
                )
                TrailMetricCell(
                    label = "ENG",
                    value = model.coolantTempC?.let { "${it.roundToInt()}°C" } ?: "--°C",
                    valueColor = coolantColorFor(model.coolantThermalState, motoTheme),
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val socColor = when (model.thermalTier) {
                    ThermalTier.HOT -> AlertCrimson
                    ThermalTier.WARM -> motoTheme.warning
                    ThermalTier.NORMAL -> Color.White
                }
                TrailMetricCell(
                    label = "SOC",
                    value = model.socTempC?.let { "${it}°C" }
                        ?: if (model.thermalTier == ThermalTier.HOT) "HOT" else "--°C",
                    valueColor = socColor,
                    modifier = Modifier.weight(1f)
                )
                TrailMetricCell(
                    label = "BATT",
                    value = model.batteryVoltageV?.let { String.format(Locale.US, "%.1fV", it) } ?: "--V",
                    valueColor = batteryColorFor(model.batteryHealth, motoTheme),
                    modifier = Modifier.weight(1f)
                )
                val sdFreeGb = model.sdFreeGb
                val sdColor = when (DvrStoragePolicy.classifySdHealth(sdFreeGb)) {
                    SdHealthLevel.CRITICAL -> AlertCrimson
                    SdHealthLevel.LOW -> motoTheme.warning
                    SdHealthLevel.OK -> motoTheme.secondary
                }
                TrailMetricCell(
                    label = "SD",
                    value = sdFreeGb?.let { String.format(Locale.US, "%.1fG", it) } ?: "--",
                    valueColor = sdColor,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Bottom (0.26f): Single glove-sized Trail row (SAVE/REC + CAM/DASH + VOL- + VOL+)
        Row(
            modifier = Modifier
                .weight(0.26f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(mm.h(0.9f))
        ) {
            PrimaryDvrOrRideButton(
                dvrLabel = if (model.showSavedFeedback) "SAVED ✓" else "● SAVE",
                hasOemDvrCamera = model.hasOemDvrCamera,
                dvrRecording = model.dvrRecording,
                showSavedFeedback = model.showSavedFeedback,
                isRiding = model.isRiding,
                modifier = Modifier.weight(0.34f),
                fontSizeSp = 14,
                onLockVideo = actions.onLockVideo,
                onToggleRide = actions.onToggleRide
            )
            if (model.hasOemDvrCamera) {
                RailActionButton(
                    label = "CAM",
                    modifier = Modifier.weight(0.22f),
                    fontSizeSp = 14,
                    onClick = actions.onToggleCameraPreview
                )
            } else {
                RailActionButton(
                    label = "DASH",
                    containerColor = motoTheme.primary,
                    textColor = motoTheme.onPrimary,
                    borderColor = motoTheme.primary,
                    modifier = Modifier.weight(0.22f),
                    fontSizeSp = 14,
                    onClick = actions.onOpenCockpit
                )
            }
            RailActionButton(
                label = "VOL-",
                modifier = Modifier.weight(0.22f),
                fontSizeSp = 14,
                onClick = actions.onVolumeDown
            )
            RailActionButton(
                label = "VOL+",
                modifier = Modifier.weight(0.22f),
                fontSizeSp = 14,
                onClick = actions.onVolumeUp
            )
        }
    }
}

@Composable
fun CruiseHomeRail(
    modifier: Modifier = Modifier,
    mm: PhysicalMmScaler,
    model: DvrRailTelemetryModel,
    actions: DvrRailActions
) {
    val motoTheme = LocalMotoTheme.current
    val tpmsWarn = OemTpmsPolicy.isPressureOutOfRange(
        model.frontPsi,
        model.tpmsLowWarnPsi,
        model.tpmsHighWarnPsi
    ) || OemTpmsPolicy.isPressureOutOfRange(
        model.rearPsi,
        model.tpmsLowWarnPsi,
        model.tpmsHighWarnPsi
    )
    val fText = model.frontPsi?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
    val rText = model.rearPsi?.let { String.format(Locale.US, "%.1f", it) } ?: "--"

    Column(
        modifier = modifier.fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(mm.v(1.0f))
    ) {
        // Top (0.21f): Compact Touring Telemetry bar + passive status strip
        PanelCard(
            modifier = Modifier
                .weight(0.21f)
                .fillMaxWidth()
                .heightIn(min = 92.dp)
                .clickable(onClick = actions.onOpenCockpit),
            mm = mm
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    FittedMetricText(
                        text = "${model.speedKmh}",
                        color = Color.White,
                        maxFontSize = 24.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = null
                    )
                    Text(
                        text = " km/h",
                        color = motoTheme.textMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 3.dp)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                if (model.hasObd) {
                    val cool = model.coolantTempC?.let { "${it.roundToInt()}°C" } ?: "--°C"
                    val batt = model.batteryVoltageV?.let { String.format(Locale.US, "%.1fV", it) } ?: "--V"
                    FittedMetricText(
                        text = "${model.estimatedGear} · $cool · $batt",
                        color = motoTheme.primary,
                        maxFontSize = 13.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = null,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                } else {
                    Text(
                        text = model.bikeBadgeLabel,
                        color = motoTheme.onPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(motoTheme.primary)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FittedMetricText(
                    text = "F $fText / R $rText ${model.tpmsUnit}",
                    color = if (tpmsWarn) AlertCrimson else motoTheme.secondary,
                    maxFontSize = 12.sp,
                    minFontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = null,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(4.dp))
                DvrPassiveStatusStrip(model = model, includeObd = false, compact = true)
            }
        }

        // Middle (0.58f): Oversized Audiobook / Spotify Media Deck
        PanelCard(
            modifier = Modifier
                .weight(0.58f)
                .fillMaxWidth(),
            mm = mm,
            showLeftAccent = true
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formatDvrMediaHeader(model.mediaSourceLabel, model.mediaTitle),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (!model.isMediaListenerConnected) "NO SYNC" else if (model.mediaIsAudiobook) "BOOK" else "MEDIA",
                    color = if (!model.isMediaListenerConnected) motoTheme.primary else motoTheme.textMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1
                )
            }

            // Big glove transport buttons: -15s / Primary Play-Pause / +30s
            val useSeekLabels = model.mediaIsAudiobook || model.mediaPackageName.isBlank()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .heightIn(min = 92.dp),
                horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f))
            ) {
                RailActionButton(
                    label = if (useSeekLabels) "-15s" else "⏮",
                    modifier = Modifier.weight(1f),
                    fontSizeSp = 17,
                    onClick = { MotoMediaNotificationListener.prevOrRewind() }
                )
                RailActionButton(
                    label = if (model.mediaIsPlaying) "⏸" else "▶",
                    containerColor = motoTheme.primary,
                    textColor = motoTheme.onPrimary,
                    borderColor = motoTheme.primary,
                    modifier = Modifier.weight(1.25f),
                    fontSizeSp = 22,
                    onClick = { MotoMediaNotificationListener.playPause() }
                )
                RailActionButton(
                    label = if (useSeekLabels) "+30s" else "⏭",
                    modifier = Modifier.weight(1f),
                    fontSizeSp = 17,
                    onClick = { MotoMediaNotificationListener.nextOrSkipForward() }
                )
            }

            // Volume strip: VOL - / Volume % / VOL +
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .heightIn(min = 92.dp),
                horizontalArrangement = Arrangement.spacedBy(mm.h(0.9f)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RailActionButton(
                    label = "VOL -",
                    modifier = Modifier.weight(0.36f),
                    fontSizeSp = 14,
                    onClick = actions.onVolumeDown
                )
                Box(
                    modifier = Modifier
                        .weight(0.28f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .background(motoTheme.surfaceElevated),
                    contentAlignment = Alignment.Center
                ) {
                    FittedMetricText(
                        text = "${model.currentVolPct}%",
                        color = Color.White,
                        maxFontSize = 14.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = null
                    )
                }
                RailActionButton(
                    label = "VOL +",
                    modifier = Modifier.weight(0.36f),
                    fontSizeSp = 14,
                    onClick = actions.onVolumeUp
                )
            }
        }

        // Bottom (0.21f): Wide Red SAVE DVR (or REC/STOP RIDE) + DASH row
        Row(
            modifier = Modifier
                .weight(0.21f)
                .fillMaxWidth()
                .heightIn(min = 92.dp),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f))
        ) {
            PrimaryDvrOrRideButton(
                dvrLabel = if (model.showSavedFeedback) "SAVED ✓" else "● ${model.dvrSegmentLabel} SAVE",
                hasOemDvrCamera = model.hasOemDvrCamera,
                dvrRecording = model.dvrRecording,
                showSavedFeedback = model.showSavedFeedback,
                isRiding = model.isRiding,
                modifier = Modifier.weight(0.60f),
                fontSizeSp = 14,
                onLockVideo = actions.onLockVideo,
                onToggleRide = actions.onToggleRide
            )
            RailActionButton(
                label = "DASH",
                containerColor = motoTheme.primary,
                textColor = motoTheme.onPrimary,
                borderColor = motoTheme.primary,
                modifier = Modifier.weight(0.40f),
                fontSizeSp = 15,
                onClick = actions.onOpenCockpit
            )
        }
    }
}

@Composable
fun DvrPassiveStatusStrip(
    model: DvrRailTelemetryModel,
    includeObd: Boolean = true,
    compact: Boolean = false
) {
    val motoTheme = LocalMotoTheme.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!compact && model.hasOemDvrCamera && !model.cam1Online) {
            RailStatusPill(label = "CAM1 OFF", bgColor = Color(0xFFFA903E), textColor = Color.Black)
        }
        val sdFreeGb = model.sdFreeGb
        if (sdFreeGb != null) {
            val (sdBg, sdText) = when (DvrStoragePolicy.classifySdHealth(sdFreeGb)) {
                SdHealthLevel.CRITICAL -> AlertCrimson to Color.White
                SdHealthLevel.LOW -> motoTheme.warning to Color.Black
                SdHealthLevel.OK -> motoTheme.surfaceElevated to Color.White
            }
            RailStatusPill(
                label = "SD ${String.format(Locale.US, "%.1fG", sdFreeGb)}",
                bgColor = sdBg,
                textColor = sdText
            )
        }
        RailStatusPill(
            label = if (model.isWifiConnected) "WIFI" else "OFFLINE",
            bgColor = if (model.isWifiConnected) OkGreen else motoTheme.surfaceElevated,
            textColor = Color.White
        )
        if (model.adbWifiEnabled) {
            RailStatusPill(
                label = if (model.isOnHomeWifi) "ADB" else "ADB!",
                bgColor = if (model.isOnHomeWifi) motoTheme.surfaceElevated else AlertCrimson,
                textColor = Color.White
            )
        }
        val socLabel = when {
            model.socTempC != null -> "SoC ${model.socTempC}°C"
            model.thermalTier == ThermalTier.HOT -> "SoC HOT"
            model.thermalTier == ThermalTier.WARM -> "SoC WARM"
            else -> null
        }
        if (socLabel != null) {
            val (socBg, socText) = when (model.thermalTier) {
                ThermalTier.HOT -> AlertCrimson to Color.White
                ThermalTier.WARM -> motoTheme.warning to Color.Black
                ThermalTier.NORMAL -> motoTheme.surfaceElevated to Color.White
            }
            RailStatusPill(label = socLabel, bgColor = socBg, textColor = socText)
        }
        if (includeObd) {
            val obdBg = obdStatusBgColor(model.milOn, model.batteryHealth, model.hasObd, motoTheme)
            RailStatusPill(
                label = "OBD",
                bgColor = obdBg,
                textColor = if (obdBg == motoTheme.warning) Color.Black else Color.White
            )
        }
    }
}

@Composable
fun DvrHomeLayoutPickerDialog(
    currentMode: DvrHomeLayoutMode,
    onSelectMode: (DvrHomeLayoutMode) -> Unit,
    onDismiss: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val modes = DvrHomeLayoutMode.entries
    val dismissInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(motoTheme.background.copy(alpha = 0.85f))
            .clickable(
                interactionSource = dismissInteraction,
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .widthIn(max = 640.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(motoTheme.surface)
                .border(1.5.dp, motoTheme.accentBorder, RoundedCornerShape(14.dp))
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    onClick = {}
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "HOME LAYOUT",
                        color = motoTheme.primary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1
                    )
                    Text(
                        text = "Tap a ride profile for the cockpit left rail & map split",
                        color = motoTheme.textMuted,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(motoTheme.surfaceElevated)
                        .border(1.dp, motoTheme.accentBorder, RoundedCornerShape(10.dp))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "✕",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // 2x2 glove-friendly card grid
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (rowIdx in 0 until 2) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        for (colIdx in 0 until 2) {
                            val mode = modes[rowIdx * 2 + colIdx]
                            val isSelected = mode == currentMode
                            LayoutOptionCard(
                                mode = mode,
                                isSelected = isSelected,
                                modifier = Modifier.weight(1f),
                                onClick = { onSelectMode(mode) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LayoutOptionCard(
    mode: DvrHomeLayoutMode,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val bg = if (isSelected) motoTheme.primary.copy(alpha = 0.14f) else motoTheme.surfaceElevated
    val borderColor = if (isSelected) motoTheme.primary else motoTheme.border
    val borderWidth = if (isSelected) 2.dp else 1.dp

    Column(
        modifier = modifier
            .height(104.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(borderWidth, borderColor, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = mode.displayName,
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1
            )
            Text(
                text = mode.shortLabel,
                color = if (isSelected) motoTheme.onPrimary else motoTheme.primary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (isSelected) motoTheme.primary else motoTheme.surface)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            )
        }
        Text(
            text = mode.subtitle,
            color = Color(0xFFD0D7E2),
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "Rail ${(mode.leftRailWeight * 100).roundToInt()}% · Map ${(mode.mapWeight * 100).roundToInt()}%",
            color = if (isSelected) motoTheme.primary else motoTheme.textMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun PanelCard(
    modifier: Modifier,
    mm: PhysicalMmScaler,
    showLeftAccent: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(mm.v(2f)))
            .background(motoTheme.surface)
            .border(1.dp, motoTheme.accentBorder, RoundedCornerShape(mm.v(2f)))
    ) {
        if (showLeftAccent) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(motoTheme.primary)
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = mm.h(1.6f), vertical = mm.v(1.0f)),
            verticalArrangement = Arrangement.SpaceBetween,
            content = content
        )
    }
}

@Composable
private fun TpmsPressureBox(
    prefix: String,
    psi: Float?,
    unit: String,
    isWarn: Boolean,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    val valueText = psi?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
    val accent = if (isWarn) AlertCrimson else motoTheme.secondary
    Row(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isWarn) Color(0xFF2B1416) else motoTheme.surfaceElevated)
            .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        FittedMetricText(
            text = "$prefix $valueText",
            color = accent,
            maxFontSize = 22.sp,
            minFontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = null,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = unit,
            color = motoTheme.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(top = 5.dp)
        )
    }
}

@Composable
private fun TrailMetricCell(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(motoTheme.surfaceElevated)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = label,
            color = motoTheme.textMuted,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        FittedMetricText(
            text = value,
            color = valueColor,
            maxFontSize = 13.sp,
            minFontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = null,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
fun PrimaryDvrOrRideButton(
    dvrLabel: String,
    hasOemDvrCamera: Boolean,
    dvrRecording: Boolean,
    showSavedFeedback: Boolean,
    isRiding: Boolean,
    modifier: Modifier = Modifier,
    fontSizeSp: Int = 14,
    cornerRadiusDp: Int = 10,
    onLockVideo: () -> Unit,
    onToggleRide: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val containerColor = if (hasOemDvrCamera) {
        when {
            showSavedFeedback -> OkGreen
            dvrRecording -> AlertCrimson
            else -> Color(0xFF474E59)
        }
    } else {
        if (isRiding) AlertCrimson else motoTheme.primary
    }
    val textColor = if (hasOemDvrCamera) {
        if (!showSavedFeedback && !dvrRecording) motoTheme.primary else Color.White
    } else {
        if (isRiding) Color.White else motoTheme.onPrimary
    }
    val label = if (hasOemDvrCamera) {
        dvrLabel
    } else {
        if (isRiding) "STOP RIDE" else "REC"
    }

    Button(
        onClick = if (hasOemDvrCamera) onLockVideo else onToggleRide,
        modifier = modifier
            .fillMaxHeight()
            .heightIn(min = 92.dp)
            .widthIn(min = 84.dp),
        shape = RoundedCornerShape(cornerRadiusDp.dp),
        colors = ButtonDefaults.buttonColors(containerColor = containerColor),
        contentPadding = PaddingValues(horizontal = 6.dp)
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = fontSizeSp.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RailActionButton(
    label: String,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
    textColor: Color = Color.White,
    borderColor: Color? = null,
    fontSizeSp: Int = 14,
    onClick: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxHeight()
            .heightIn(min = 92.dp)
            .widthIn(min = 84.dp),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.5.dp, borderColor ?: motoTheme.accentBorder),
        colors = ButtonDefaults.buttonColors(containerColor = containerColor ?: motoTheme.surfaceElevated),
        contentPadding = PaddingValues(horizontal = 4.dp)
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

@Composable
fun RailStatusPill(
    label: String,
    bgColor: Color,
    textColor: Color,
    borderColor: Color? = null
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
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

private fun coolantColorFor(thermalState: Obd2EngineThermalState, motoTheme: MotoThemePalette): Color = when (thermalState) {
    Obd2EngineThermalState.COLD -> Color(0xFF64B5F6)
    Obd2EngineThermalState.WARMING,
    Obd2EngineThermalState.OPTIMAL -> Color.White
    Obd2EngineThermalState.HOT -> motoTheme.warning
    Obd2EngineThermalState.OVERHEAT -> AlertCrimson
    Obd2EngineThermalState.UNKNOWN -> Color(0xFFE0E6ED)
}

private fun batteryColorFor(batteryHealth: Obd2BatteryHealth, motoTheme: MotoThemePalette): Color = when (batteryHealth) {
    Obd2BatteryHealth.KEY_ON_CRITICAL,
    Obd2BatteryHealth.OVERCHARGE -> AlertCrimson
    Obd2BatteryHealth.KEY_ON_LOW,
    Obd2BatteryHealth.CHARGING_LOW -> motoTheme.warning
    else -> OkGreenText
}

private fun obdStatusBgColor(
    milOn: Boolean,
    batteryHealth: Obd2BatteryHealth,
    hasObd: Boolean,
    motoTheme: MotoThemePalette
): Color = when {
    milOn ||
        batteryHealth == Obd2BatteryHealth.KEY_ON_CRITICAL ||
        batteryHealth == Obd2BatteryHealth.OVERCHARGE -> AlertCrimson
    batteryHealth == Obd2BatteryHealth.KEY_ON_LOW -> motoTheme.warning
    hasObd -> OkGreen
    else -> motoTheme.surfaceElevated
}

@Composable
fun MotoDvrStopNavButton(
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    Button(
        onClick = onClick,
        modifier = modifier
            .widthIn(min = 128.dp)
            .height(94.dp)
            .testTag("btn_stop_nav"),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(2.dp, AlertCrimson),
        colors = ButtonDefaults.buttonColors(containerColor = motoTheme.cardHeaderBg.copy(alpha = 0.90f)),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp)
    ) {
        Text(
            text = "STOP NAV",
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Black,
            maxLines = 1
        )
    }
}
