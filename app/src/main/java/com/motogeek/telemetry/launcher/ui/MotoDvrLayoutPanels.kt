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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.domain.ble.BleObd2Reading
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
import com.motogeek.telemetry.service.LiveTelemetryState
import com.motogeek.telemetry.ui.components.FittedMetricText
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val CarbonCardBg = Color(0xFF12161E)
private val CarbonTileBg = Color(0xFF1A202B)
private val CarbonBtnBg = Color(0xFF2B3442)
private val VStromYellow = Color(0xFFFFD100)
private val VStromYellowBorder = Color(0x40FFD100)
private val TelemetryCyan = Color(0xFF12B5CB)
private val AlertCrimson = Color(0xFFD93025)
private val OkGreen = Color(0xFF1E8E3E)
private val OkGreenText = Color(0xFF34A853)
private val MutedText = Color(0xFF9AA4B2)

@Composable
fun RacingHomeRail(
    modifier: Modifier = Modifier,
    mm: PhysicalMmScaler,
    telemetryState: LiveTelemetryState,
    bleState: BleTelemetrySnapshot,
    oemState: OemTelemetryState,
    dvrSegmentLabel: String,
    showSavedFeedback: Boolean,
    onLockVideo: () -> Unit,
    onVolumeDown: () -> Unit,
    onVolumeUp: () -> Unit,
    onOpenObd: () -> Unit,
    onOpenCockpit: () -> Unit
) {
    val obd2 = bleState.obd2
    val rpmVal = obd2?.engineRpm
    val peakRpm = obd2?.peakRpm
    val speedKmh = telemetryState.currentSpeedKmh.roundToInt().coerceAtLeast(0)
    val coolantC = obd2?.coolantTempC
    val battV = obd2?.batteryVoltageV ?: obd2?.controlModuleVoltageV
    val leanDeg = telemetryState.leanAngleDeg.roundToInt()
    val cornerCount = telemetryState.leftCorners + telemetryState.rightCorners
    val throttlePct = obd2?.throttlePct

    Column(
        modifier = modifier.fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(mm.v(1.2f))
    ) {
        // Top (0.45f): 12-segment shift light + Gear + Monospace RPM/PEAK + Speed/Coolant/Batt
        PanelCard(
            modifier = Modifier
                .weight(0.45f)
                .fillMaxWidth()
                .clickable(onClick = onOpenObd),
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
                        seg >= 6 -> VStromYellow
                        else -> TelemetryCyan
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (seg < activeSegments) litColor else Color(0xFF232A36))
                    )
                }
            }

            // Giant Yellow Gear badge + Big monospace RPM + PEAK
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 52.dp, height = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(VStromYellow),
                    contentAlignment = Alignment.Center
                ) {
                    FittedMetricText(
                        text = obd2?.estimatedGear ?: "-",
                        color = Color.Black,
                        maxFontSize = 28.sp,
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
                        maxFontSize = 28.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.Black
                    )
                    FittedMetricText(
                        text = "RPM  PEAK ${peakRpm?.let { String.format(Locale.US, "%,d", it) } ?: "--"}",
                        color = MutedText,
                        maxFontSize = 11.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Speed, Coolant & Battery strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    FittedMetricText(
                        text = "$speedKmh",
                        color = Color.White,
                        maxFontSize = 20.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = null
                    )
                    Text(
                        text = " km/h",
                        color = MutedText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                }
                FittedMetricText(
                    text = coolantC?.let { "${it.roundToInt()}°C" } ?: "--°C",
                    color = coolantColorFor(obd2),
                    maxFontSize = 14.sp,
                    minFontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = null
                )
                FittedMetricText(
                    text = battV?.let { String.format(Locale.US, "%.1fV", it) } ?: "--V",
                    color = batteryColorFor(obd2),
                    maxFontSize = 14.sp,
                    minFontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = null
                )
                if (obd2?.milOn == true) {
                    RailChip(label = "MIL", bgColor = AlertCrimson, textColor = Color.White)
                }
            }
        }

        // Middle (0.37f): Giant Live Lean Angle + horizontal lean bar + Peak L/R + Corners + Throttle %
        PanelCard(
            modifier = Modifier
                .weight(0.37f)
                .fillMaxWidth()
                .clickable(onClick = onOpenCockpit),
            mm = mm
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FittedMetricText(
                    text = LeanAngleFilterPolicy.formatSignedLean(telemetryState.leanAngleDeg),
                    color = VStromYellow,
                    maxFontSize = 30.sp,
                    minFontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = null,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Column(horizontalAlignment = Alignment.End) {
                    FittedMetricText(
                        text = "PK ${LeanAngleFilterPolicy.formatPeakPair(telemetryState.peakLeanLeftDeg, telemetryState.peakLeanRightDeg)}",
                        color = Color(0xFFE0E6ED),
                        maxFontSize = 12.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = null
                    )
                    Text(
                        text = "CORNERS $cornerCount",
                        color = TelemetryCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1
                    )
                }
            }

            // Horizontal centered lean bar (-55° .. +55°)
            val leanFraction = (abs(telemetryState.leanAngleDeg) / 55.0).toFloat().coerceIn(0f, 1f)
            val leanBarColor = when {
                abs(leanDeg) >= 42 -> AlertCrimson
                abs(leanDeg) >= 28 -> VStromYellow
                else -> TelemetryCyan
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF232A36)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
                    if (telemetryState.leanAngleDeg < 0.0) {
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
                    if (telemetryState.leanAngleDeg > 0.0) {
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
            val tpsFraction = ((throttlePct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FittedMetricText(
                    text = "TPS ${throttlePct?.let { "${it.roundToInt()}%" } ?: "--%"}",
                    color = Color(0xFFE0E6ED),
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
                        .background(Color(0xFF232A36))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(tpsFraction)
                            .fillMaxHeight()
                            .background(if (tpsFraction >= 0.85f) VStromYellow else TelemetryCyan)
                    )
                }
            }
        }

        // Bottom (0.18f): SAVE DVR + VOL- + VOL+ + OBD + Yellow DASH
        Row(
            modifier = Modifier
                .weight(0.18f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(mm.h(0.9f))
        ) {
            DvrSaveButton(
                label = if (showSavedFeedback) "SAVED ✓" else "● SAVE",
                dvrRecording = oemState.dvrRecording,
                showSavedFeedback = showSavedFeedback,
                modifier = Modifier.weight(0.30f),
                fontSizeSp = 13,
                onClick = onLockVideo
            )
            RailActionButton(
                label = "VOL-",
                modifier = Modifier.weight(0.16f),
                fontSizeSp = 13,
                onClick = onVolumeDown
            )
            RailActionButton(
                label = "VOL+",
                modifier = Modifier.weight(0.16f),
                fontSizeSp = 13,
                onClick = onVolumeUp
            )
            val obdBg = obdStatusBgColor(obd2, bleState.obdConnectionState)
            RailActionButton(
                label = "OBD",
                containerColor = obdBg,
                textColor = if (obdBg == VStromYellow) Color.Black else Color.White,
                modifier = Modifier.weight(0.17f),
                fontSizeSp = 13,
                onClick = onOpenObd
            )
            RailActionButton(
                label = "DASH",
                containerColor = VStromYellow,
                textColor = Color.Black,
                borderColor = VStromYellow,
                modifier = Modifier.weight(0.21f),
                fontSizeSp = 14,
                onClick = onOpenCockpit
            )
        }
    }
}

@Composable
fun OffroadHomeRail(
    modifier: Modifier = Modifier,
    mm: PhysicalMmScaler,
    telemetryState: LiveTelemetryState,
    bleState: BleTelemetrySnapshot,
    oemState: OemTelemetryState,
    hasLiveGps: Boolean,
    dvrSegmentLabel: String,
    showSavedFeedback: Boolean,
    onLockVideo: () -> Unit,
    onSnapPhoto: () -> Unit,
    onToggleCameraPreview: () -> Unit,
    onVolumeDown: () -> Unit,
    onVolumeUp: () -> Unit,
    onOpenObd: () -> Unit,
    onOpenClipManager: () -> Unit,
    onOpenCockpit: () -> Unit
) {
    val speedKmh = telemetryState.currentSpeedKmh.roundToInt().coerceAtLeast(0)
    val frontWarn = OemTpmsPolicy.isPressureOutOfRange(
        oemState.frontPsi,
        oemState.tpmsLowWarnPsi,
        oemState.tpmsHighWarnPsi
    )
    val rearWarn = OemTpmsPolicy.isPressureOutOfRange(
        oemState.rearPsi,
        oemState.tpmsLowWarnPsi,
        oemState.tpmsHighWarnPsi
    )
    val obd2 = bleState.obd2
    val coolantC = obd2?.coolantTempC
    val battV = obd2?.batteryVoltageV ?: obd2?.controlModuleVoltageV
    val altText = telemetryState.altitudeMeters.takeIf { it.isFinite() }
        ?.let { "${it.roundToInt()} m" } ?: "-- m"
    val compassSector = DvrHomeLayoutPolicy.formatCompassHeading(telemetryState.bearingDeg)
    val bearingText = if (telemetryState.bearingDeg.isFinite()) {
        val normDeg = (((telemetryState.bearingDeg % 360.0) + 360.0) % 360.0).roundToInt() % 360
        String.format(Locale.US, "%s %03d°", compassSector, normDeg)
    } else {
        "-- ---°"
    }

    Column(
        modifier = modifier.fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(mm.v(1.2f))
    ) {
        // Top (0.38f): Oversized Front & Rear TPMS boxes + Speed + GPS LOCK
        PanelCard(
            modifier = Modifier
                .weight(0.38f)
                .fillMaxWidth()
                .clickable(onClick = onOpenCockpit),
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
                        text = "$speedKmh",
                        color = Color.White,
                        maxFontSize = 26.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = null
                    )
                    Text(
                        text = " km/h",
                        color = MutedText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 3.dp)
                    )
                }
                RailChip(
                    label = if (hasLiveGps) "GPS LOCK" else "GPS WAIT",
                    bgColor = if (hasLiveGps) Color(0xFF153622) else CarbonBtnBg,
                    textColor = if (hasLiveGps) OkGreenText else MutedText,
                    borderColor = if (hasLiveGps) OkGreenText else null
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f))
            ) {
                TpmsPressureBox(
                    prefix = "F",
                    psi = oemState.frontPsi,
                    unit = oemState.tpmsUnit,
                    isWarn = frontWarn,
                    modifier = Modifier.weight(1f)
                )
                TpmsPressureBox(
                    prefix = "R",
                    psi = oemState.rearPsi,
                    unit = oemState.tpmsUnit,
                    isWarn = rearWarn,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Middle (0.30f): Trail & Thermal Telemetry grid
        PanelCard(
            modifier = Modifier
                .weight(0.30f)
                .fillMaxWidth()
                .clickable(onClick = onOpenObd),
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
                    valueColor = VStromYellow,
                    modifier = Modifier.weight(1f)
                )
                TrailMetricCell(
                    label = "ENG",
                    value = coolantC?.let { "${it.roundToInt()}°C" } ?: "--°C",
                    valueColor = coolantColorFor(obd2),
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val socTempC = oemState.socTempC
                val socColor = when {
                    oemState.cpuTempStatus > 0 || (socTempC != null && socTempC >= 80) -> AlertCrimson
                    socTempC != null && socTempC >= 70 -> VStromYellow
                    else -> Color.White
                }
                TrailMetricCell(
                    label = "SOC",
                    value = socTempC?.let { "${it}°C" }
                        ?: if (oemState.cpuTempStatus > 0) "HOT" else "--°C",
                    valueColor = socColor,
                    modifier = Modifier.weight(1f)
                )
                TrailMetricCell(
                    label = "BATT",
                    value = battV?.let { String.format(Locale.US, "%.1fV", it) } ?: "--V",
                    valueColor = batteryColorFor(obd2),
                    modifier = Modifier.weight(1f)
                )
                val sdFreeGb = oemState.sdFreeGb
                val sdColor = when (DvrStoragePolicy.classifySdHealth(sdFreeGb)) {
                    SdHealthLevel.CRITICAL -> AlertCrimson
                    SdHealthLevel.LOW -> VStromYellow
                    SdHealthLevel.OK -> TelemetryCyan
                }
                TrailMetricCell(
                    label = "SD",
                    value = sdFreeGb?.let { String.format(Locale.US, "%.1fG", it) } ?: "--",
                    valueColor = sdColor,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onOpenClipManager)
                )
            }
        }

        // Bottom (0.32f): Rugged Trail Controls
        Column(
            modifier = Modifier
                .weight(0.32f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(mm.v(1.0f))
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f))
            ) {
                DvrSaveButton(
                    label = if (showSavedFeedback) "SAVED ✓" else "● $dvrSegmentLabel SAVE",
                    dvrRecording = oemState.dvrRecording,
                    showSavedFeedback = showSavedFeedback,
                    modifier = Modifier.weight(0.58f),
                    fontSizeSp = 14,
                    onClick = onLockVideo
                )
                RailActionButton(
                    label = "SNAP",
                    containerColor = VStromYellow,
                    textColor = Color.Black,
                    borderColor = VStromYellow,
                    modifier = Modifier.weight(0.42f),
                    fontSizeSp = 15,
                    onClick = onSnapPhoto
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(mm.h(0.9f))
            ) {
                RailActionButton(
                    label = "CAM",
                    modifier = Modifier.weight(1f),
                    fontSizeSp = 13,
                    onClick = onToggleCameraPreview
                )
                val obdBg = obdStatusBgColor(obd2, bleState.obdConnectionState)
                RailActionButton(
                    label = "OBD",
                    containerColor = obdBg,
                    textColor = if (obdBg == VStromYellow) Color.Black else Color.White,
                    modifier = Modifier.weight(1f),
                    fontSizeSp = 13,
                    onClick = onOpenObd
                )
                RailActionButton(
                    label = "VOL-",
                    modifier = Modifier.weight(1f),
                    fontSizeSp = 13,
                    onClick = onVolumeDown
                )
                RailActionButton(
                    label = "VOL+",
                    modifier = Modifier.weight(1f),
                    fontSizeSp = 13,
                    onClick = onVolumeUp
                )
            }
        }
    }
}

@Composable
fun CruiseHomeRail(
    modifier: Modifier = Modifier,
    mm: PhysicalMmScaler,
    telemetryState: LiveTelemetryState,
    bleState: BleTelemetrySnapshot,
    oemState: OemTelemetryState,
    mediaState: MediaDeckUiState,
    isMediaListenerConnected: Boolean,
    isWifiConnected: Boolean,
    dvrSegmentLabel: String,
    showSavedFeedback: Boolean,
    currentVolPct: Int,
    onLockVideo: () -> Unit,
    onSnapPhoto: () -> Unit,
    onVolumeDown: () -> Unit,
    onVolumeUp: () -> Unit,
    onOpenObd: () -> Unit,
    onOpenClipManager: () -> Unit,
    onOpenCockpit: () -> Unit,
    onGrantMediaSync: () -> Unit
) {
    val speedKmh = telemetryState.currentSpeedKmh.roundToInt().coerceAtLeast(0)
    val obd2 = bleState.obd2
    val hasObd = bleState.obdConnectionState == Obd2ConnectionState.CONNECTED || obd2 != null
    val tpmsWarn = OemTpmsPolicy.isPressureOutOfRange(
        oemState.frontPsi,
        oemState.tpmsLowWarnPsi,
        oemState.tpmsHighWarnPsi
    ) || OemTpmsPolicy.isPressureOutOfRange(
        oemState.rearPsi,
        oemState.tpmsLowWarnPsi,
        oemState.tpmsHighWarnPsi
    )
    val fText = oemState.frontPsi?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
    val rText = oemState.rearPsi?.let { String.format(Locale.US, "%.1f", it) } ?: "--"

    Column(
        modifier = modifier.fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(mm.v(1.2f))
    ) {
        // Top (0.26f): Compact Touring Telemetry bar
        PanelCard(
            modifier = Modifier
                .weight(0.26f)
                .fillMaxWidth()
                .clickable(onClick = onOpenCockpit),
            mm = mm
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    FittedMetricText(
                        text = "$speedKmh",
                        color = Color.White,
                        maxFontSize = 26.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = null
                    )
                    Text(
                        text = " km/h",
                        color = MutedText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 3.dp)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                if (hasObd) {
                    val gear = obd2?.estimatedGear ?: "-"
                    val cool = obd2?.coolantTempC?.let { "${it.roundToInt()}°C" } ?: "--°C"
                    val batt = (obd2?.batteryVoltageV ?: obd2?.controlModuleVoltageV)
                        ?.let { String.format(Locale.US, "%.1fV", it) } ?: "--V"
                    FittedMetricText(
                        text = "$gear · $cool · $batt",
                        color = VStromYellow,
                        maxFontSize = 13.sp,
                        minFontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = null,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                } else {
                    Text(
                        text = "V-STROM 650",
                        color = Color.Black,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(VStromYellow)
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
                    text = "F $fText / R $rText ${oemState.tpmsUnit}",
                    color = if (tpmsWarn) AlertCrimson else TelemetryCyan,
                    maxFontSize = 13.sp,
                    minFontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = null,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val sdFreeGb = oemState.sdFreeGb
                    if (sdFreeGb != null) {
                        val (sdBg, sdText) = when (DvrStoragePolicy.classifySdHealth(sdFreeGb)) {
                            SdHealthLevel.CRITICAL -> AlertCrimson to Color.White
                            SdHealthLevel.LOW -> Color(0xFFF59E0B) to Color.Black
                            SdHealthLevel.OK -> CarbonBtnBg to Color.White
                        }
                        RailChip(
                            label = "SD ${String.format(Locale.US, "%.1fG", sdFreeGb)}",
                            bgColor = sdBg,
                            textColor = sdText,
                            onClick = onOpenClipManager
                        )
                    }
                    RailChip(
                        label = if (isWifiConnected) "WIFI" else "OFFLINE",
                        bgColor = if (isWifiConnected) OkGreen else CarbonBtnBg,
                        textColor = Color.White
                    )
                    val obdBg = obdStatusBgColor(obd2, bleState.obdConnectionState)
                    RailChip(
                        label = "OBD",
                        bgColor = obdBg,
                        textColor = if (obdBg == VStromYellow) Color.Black else Color.White,
                        onClick = onOpenObd
                    )
                }
            }
        }

        // Middle (0.54f): Oversized Audiobook / Spotify Media Deck
        PanelCard(
            modifier = Modifier
                .weight(0.54f)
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
                    text = mediaState.sourceLabel.uppercase(Locale.US),
                    color = VStromYellow,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    modifier = Modifier.clickable { MotoMediaNotificationListener.cycleSession() }
                )
                if (!isMediaListenerConnected) {
                    RailChip(
                        label = "Grant Media Sync",
                        bgColor = VStromYellow,
                        textColor = Color.Black,
                        onClick = onGrantMediaSync
                    )
                } else {
                    Text(
                        text = if (mediaState.isAudiobook) "AUDIOBOOK" else "MEDIA DECK",
                        color = MutedText,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { MotoMediaNotificationListener.cycleSession() },
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = mediaState.title,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (mediaState.packageName.isNotBlank()) {
                        "${mediaState.sourceLabel} · Tap to switch source"
                    } else {
                        "Tap ▶ to resume playback"
                    },
                    color = MutedText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Big glove transport buttons: -15s / Yellow Play-Pause / +30s
            val useSeekLabels = mediaState.isAudiobook || mediaState.packageName.isBlank()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f))
            ) {
                RailActionButton(
                    label = if (useSeekLabels) "-15s" else "⏮",
                    modifier = Modifier.weight(1f),
                    fontSizeSp = 17,
                    onClick = { MotoMediaNotificationListener.prevOrRewind() }
                )
                RailActionButton(
                    label = if (mediaState.isPlaying) "⏸" else "▶",
                    containerColor = VStromYellow,
                    textColor = Color.Black,
                    borderColor = VStromYellow,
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
                    .height(mm.v(10.5f)),
                horizontalArrangement = Arrangement.spacedBy(mm.h(0.9f)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RailActionButton(
                    label = "VOL -",
                    modifier = Modifier.weight(0.36f),
                    fontSizeSp = 14,
                    onClick = onVolumeDown
                )
                Box(
                    modifier = Modifier
                        .weight(0.28f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .background(CarbonTileBg),
                    contentAlignment = Alignment.Center
                ) {
                    FittedMetricText(
                        text = "$currentVolPct%",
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
                    onClick = onVolumeUp
                )
            }
        }

        // Bottom (0.20f): Wide Red SAVE DVR + SNAP + DASH row
        Row(
            modifier = Modifier
                .weight(0.20f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f))
        ) {
            DvrSaveButton(
                label = if (showSavedFeedback) "SAVED ✓" else "● $dvrSegmentLabel SAVE",
                dvrRecording = oemState.dvrRecording,
                showSavedFeedback = showSavedFeedback,
                modifier = Modifier.weight(0.46f),
                fontSizeSp = 14,
                onClick = onLockVideo
            )
            RailActionButton(
                label = "SNAP",
                borderColor = VStromYellow,
                modifier = Modifier.weight(0.27f),
                fontSizeSp = 14,
                onClick = onSnapPhoto
            )
            RailActionButton(
                label = "DASH",
                containerColor = VStromYellow,
                textColor = Color.Black,
                borderColor = VStromYellow,
                modifier = Modifier.weight(0.27f),
                fontSizeSp = 14,
                onClick = onOpenCockpit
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
    val modes = DvrHomeLayoutMode.entries
    val dismissInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xCC090B0E))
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
                .background(CarbonCardBg)
                .border(1.5.dp, Color(0x66FFD100), RoundedCornerShape(14.dp))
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
                        color = VStromYellow,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1
                    )
                    Text(
                        text = "Tap a ride profile for the cockpit left rail & map split",
                        color = MutedText,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(CarbonBtnBg)
                        .border(1.dp, VStromYellowBorder, RoundedCornerShape(10.dp))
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
    val bg = if (isSelected) Color(0xFF1F2418) else CarbonTileBg
    val borderColor = if (isSelected) VStromYellow else Color(0xFF2B3442)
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
                color = if (isSelected) Color.Black else VStromYellow,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (isSelected) VStromYellow else CarbonBtnBg)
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
            color = if (isSelected) VStromYellow else MutedText,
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
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(mm.v(2f)))
            .background(CarbonCardBg)
            .border(1.dp, VStromYellowBorder, RoundedCornerShape(mm.v(2f)))
    ) {
        if (showLeftAccent) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(VStromYellow)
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
    val valueText = psi?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
    val accent = if (isWarn) AlertCrimson else TelemetryCyan
    Row(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isWarn) Color(0xFF2B1416) else CarbonTileBg)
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
            color = MutedText,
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
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(CarbonTileBg)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = label,
            color = MutedText,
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
private fun DvrSaveButton(
    label: String,
    dvrRecording: Boolean,
    showSavedFeedback: Boolean,
    modifier: Modifier,
    fontSizeSp: Int,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxHeight(),
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = when {
                showSavedFeedback -> OkGreen
                dvrRecording -> AlertCrimson
                else -> Color(0xFF474E59)
            }
        ),
        contentPadding = PaddingValues(horizontal = 6.dp)
    ) {
        Text(
            text = label,
            color = Color.White,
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
    containerColor: Color = CarbonBtnBg,
    textColor: Color = Color.White,
    borderColor: Color = VStromYellowBorder,
    fontSizeSp: Int = 14,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxHeight(),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, borderColor),
        colors = ButtonDefaults.buttonColors(containerColor = containerColor),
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
private fun RailChip(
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

private fun coolantColorFor(obd2: BleObd2Reading?): Color {
    val thermalState = obd2?.thermalState
        ?.takeIf { it != Obd2EngineThermalState.UNKNOWN }
        ?: Obd2Protocol.classifyEngineThermalState(obd2?.coolantTempC)
    return when (thermalState) {
        Obd2EngineThermalState.COLD -> Color(0xFF64B5F6)
        Obd2EngineThermalState.WARMING,
        Obd2EngineThermalState.OPTIMAL -> Color.White
        Obd2EngineThermalState.HOT -> VStromYellow
        Obd2EngineThermalState.OVERHEAT -> AlertCrimson
        Obd2EngineThermalState.UNKNOWN -> Color(0xFFE0E6ED)
    }
}

private fun batteryColorFor(obd2: BleObd2Reading?): Color = when (obd2?.batteryHealth) {
    Obd2BatteryHealth.KEY_ON_CRITICAL,
    Obd2BatteryHealth.OVERCHARGE -> AlertCrimson
    Obd2BatteryHealth.KEY_ON_LOW,
    Obd2BatteryHealth.CHARGING_LOW -> VStromYellow
    else -> OkGreenText
}

private fun obdStatusBgColor(obd2: BleObd2Reading?, connectionState: Obd2ConnectionState): Color = when {
    obd2?.milOn == true ||
        obd2?.batteryHealth == Obd2BatteryHealth.KEY_ON_CRITICAL ||
        obd2?.batteryHealth == Obd2BatteryHealth.OVERCHARGE -> AlertCrimson
    obd2?.batteryHealth == Obd2BatteryHealth.KEY_ON_LOW -> VStromYellow
    connectionState == Obd2ConnectionState.CONNECTED -> OkGreen
    else -> CarbonBtnBg
}
