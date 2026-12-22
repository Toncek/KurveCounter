package com.motogeek.telemetry.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.domain.ble.BleObd2Reading
import com.motogeek.telemetry.domain.ble.BleTelemetrySnapshot
import com.motogeek.telemetry.domain.ble.Obd2BatteryHealth
import com.motogeek.telemetry.domain.ble.Obd2ConnectionState
import com.motogeek.telemetry.domain.ble.Obd2EngineThermalState
import com.motogeek.telemetry.domain.ble.Obd2Protocol
import com.motogeek.telemetry.domain.ble.Obd2ShiftLightLevel
import com.motogeek.telemetry.domain.dsp.LeanAngleFilterPolicy
import com.motogeek.telemetry.service.LiveTelemetryState
import com.motogeek.telemetry.service.SpeedUnit
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.components.FittedMetricText
import com.motogeek.telemetry.ui.theme.LocalMotoTheme
import com.motogeek.telemetry.ui.theme.MotoThemePalette
import com.motogeek.telemetry.ui.theme.RedlineCrimson
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val DashGreen = Color(0xFF00E676)
private val DashGreenBg = Color(0xFF1E8E3E)
private val DashOrange = Color(0xFFFF6D00)
private val DashAmber = Color(0xFFFFB300)
private val DashCrimson = RedlineCrimson
private val DashCrimsonBg = Color(0xFFD93025)
private val DashColdBlue = Color(0xFF64B5F6)

private const val MAX_RPM_SCALE = 10_500f

/**
 * Compact single-row live OBD-II HUD bar displayed above APEX-R / CIRCUIT / LAB stages
 * when an OBD-II adapter is connected or has a recent snapshot.
 */
@Composable
fun CockpitObdLiveBanner(
    bleState: BleTelemetrySnapshot,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    val obd2 = bleState.obd2
    val rpm = obd2?.engineRpm
    val coolantC = obd2?.coolantTempC
    val thermal = resolveThermalState(obd2)
    val battV = obd2?.batteryVoltageV ?: obd2?.controlModuleVoltageV
    val battHealth = obd2?.batteryHealth ?: Obd2BatteryHealth.UNKNOWN

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onOpenDiagnostics),
        shape = RoundedCornerShape(10.dp),
        color = motoTheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (obd2?.milOn == true) DashCrimsonBg else motoTheme.accentBorder
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = obd2?.estimatedGear ?: "-",
                color = motoTheme.onPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(motoTheme.primary)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            )

            FittedMetricText(
                text = rpm?.let { String.format(Locale.US, "%,d RPM", it) } ?: "-- RPM",
                color = if ((rpm ?: 0) >= 9_500) DashCrimson else Color.White,
                maxFontSize = 14.sp,
                minFontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold
            )

            SegmentedRpmBar(
                rpm = rpm,
                segmentCount = 10,
                barHeight = 10.dp,
                modifier = Modifier
                    .weight(1f)
                    .widthIn(min = 48.dp)
            )

            FittedMetricText(
                text = coolantC?.let { "${it.roundToInt()}°C" } ?: "--°C",
                color = thermalTintColor(thermal, motoTheme),
                maxFontSize = 13.sp,
                minFontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = null
            )

            FittedMetricText(
                text = obd2?.throttlePct?.let { "${it.roundToInt()}%" } ?: "--%",
                color = motoTheme.secondary,
                maxFontSize = 13.sp,
                minFontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = null
            )

            FittedMetricText(
                text = battV?.let { String.format(Locale.US, "%.1fV", it) } ?: "--V",
                color = batteryHealthColor(battHealth),
                maxFontSize = 13.sp,
                minFontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = null
            )

            if (obd2?.milOn == true) {
                Text(
                    text = "MIL",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(DashCrimsonBg)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

/**
 * Full-screen glove-readable OBD-II + Lean Angle Race Dash.
 */
@Composable
fun ObdRaceDashLayout(
    telemetryState: LiveTelemetryState,
    bleState: BleTelemetrySnapshot,
    speedUnit: SpeedUnit,
    isLandscape: Boolean,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    val obd2 = bleState.obd2
    val spacing = if (isLandscape) 6.dp else 8.dp

    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .background(motoTheme.surface)
            .border(1.dp, motoTheme.accentBorder, RoundedCornerShape(12.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(spacing)
    ) {
        ObdTopTachStrip(
            bleState = bleState,
            obd2 = obd2,
            isLandscape = isLandscape
        )

        if (isLandscape) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GearSpeedHeroCard(
                    telemetryState = telemetryState,
                    bleState = bleState,
                    obd2 = obd2,
                    speedUnit = speedUnit,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
                LeanAngleHeroCard(
                    telemetryState = telemetryState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
                ThrottleLoadHeroCard(
                    obd2 = obd2,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1.1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GearSpeedHeroCard(
                        telemetryState = telemetryState,
                        bleState = bleState,
                        obd2 = obd2,
                        speedUnit = speedUnit,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    LeanAngleHeroCard(
                        telemetryState = telemetryState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
                ThrottleLoadHeroCard(
                    obd2 = obd2,
                    modifier = Modifier
                        .weight(0.85f)
                        .fillMaxWidth()
                )
            }
        }

        ObdBottomHealthSection(
            obd2 = obd2,
            isLandscape = isLandscape,
            onOpenDiagnostics = onOpenDiagnostics
        )
    }
}

@Composable
private fun ObdTopTachStrip(
    bleState: BleTelemetrySnapshot,
    obd2: BleObd2Reading?,
    isLandscape: Boolean
) {
    val motoTheme = LocalMotoTheme.current
    val rpm = obd2?.engineRpm
    val shiftLevel = obd2?.shiftLightLevel
        ?.takeIf { it != Obd2ShiftLightLevel.OFF }
        ?: Obd2Protocol.classifyShiftLight(rpm)

    val borderColor = when (shiftLevel) {
        Obd2ShiftLightLevel.REDLINE -> DashCrimson
        Obd2ShiftLightLevel.SHIFT -> DashOrange
        Obd2ShiftLightLevel.PRE_SHIFT -> motoTheme.primary
        Obd2ShiftLightLevel.OFF -> motoTheme.border
    }

    val (badgeLabel, badgeBg, badgeFg) = when (shiftLevel) {
        Obd2ShiftLightLevel.REDLINE -> Triple("REDLINE", DashCrimson, Color.White)
        Obd2ShiftLightLevel.SHIFT -> Triple("SHIFT", DashOrange, Color.Black)
        Obd2ShiftLightLevel.PRE_SHIFT,
        Obd2ShiftLightLevel.OFF -> when (bleState.obdConnectionState) {
            Obd2ConnectionState.CONNECTED -> Triple("CONNECTED", DashGreenBg, Color.White)
            Obd2ConnectionState.CONNECTING -> Triple("CONNECTING", motoTheme.secondary, motoTheme.onSecondary)
            Obd2ConnectionState.INITIALIZING -> Triple("INIT", DashAmber, Color.Black)
            Obd2ConnectionState.PAUSED -> Triple("PAUSED", Color(0xFF475569), Color.White)
            Obd2ConnectionState.ERROR -> Triple("ERROR", DashCrimsonBg, Color.White)
            Obd2ConnectionState.DISCONNECTED -> Triple("KEY OFF", motoTheme.border, DashAmber)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(motoTheme.surfaceElevated)
            .border(1.5.dp, borderColor, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        SegmentedRpmBar(
            rpm = rpm,
            segmentCount = 18,
            barHeight = if (isLandscape) 13.dp else 11.dp,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FittedMetricText(
                    text = rpm?.let { String.format(Locale.US, "%,d", it) } ?: "--",
                    color = when (shiftLevel) {
                        Obd2ShiftLightLevel.REDLINE -> DashCrimson
                        Obd2ShiftLightLevel.SHIFT -> DashOrange
                        else -> Color.White
                    },
                    maxFontSize = if (isLandscape) 38.sp else 32.sp,
                    minFontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    text = "RPM",
                    color = motoTheme.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 5.dp),
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = badgeLabel,
                    color = badgeFg,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(badgeBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
                FittedMetricText(
                    text = "PEAK ${obd2?.peakRpm?.let { String.format(Locale.US, "%,d", it) } ?: "--"}",
                    color = motoTheme.primary,
                    maxFontSize = 11.sp,
                    minFontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun GearSpeedHeroCard(
    telemetryState: LiveTelemetryState,
    bleState: BleTelemetrySnapshot,
    obd2: BleObd2Reading?,
    speedUnit: SpeedUnit,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    val ecuSpeed = obd2?.ecuSpeedKmh
    val useEcuSpeed = bleState.obdConnectionState == Obd2ConnectionState.CONNECTED && (ecuSpeed ?: 0) > 0
    val displaySpeedKmh = if (useEcuSpeed) ecuSpeed!!.toDouble() else telemetryState.currentSpeedKmh
    val formattedSpeed = UnitFormatter.formatSpeed(displaySpeedKmh, speedUnit)
    val speedDigits = formattedSpeed.substringBefore(" ")
    val speedLabel = formattedSpeed.substringAfter(" ", speedUnit.label)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(motoTheme.surfaceElevated)
            .border(1.dp, motoTheme.accentBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "GEAR & SPEED",
            color = motoTheme.textMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(motoTheme.primary.copy(alpha = 0.14f))
                    .border(1.5.dp, motoTheme.primary, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                FittedMetricText(
                    text = obd2?.estimatedGear ?: "-",
                    color = motoTheme.primary,
                    maxFontSize = 56.sp,
                    minFontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = null
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.End
            ) {
                FittedMetricText(
                    text = speedDigits,
                    color = Color.White,
                    maxFontSize = 34.sp,
                    minFontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                FittedMetricText(
                    text = "$speedLabel • ${if (useEcuSpeed) "ECU" else "GPS"}",
                    color = motoTheme.textMuted,
                    maxFontSize = 11.sp,
                    minFontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = null
                )
            }
        }
    }
}

@Composable
private fun LeanAngleHeroCard(
    telemetryState: LiveTelemetryState,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    val leanDeg = telemetryState.leanAngleDeg
    val absLean = abs(leanDeg)
    val leanColor = leanZoneColor(absLean, motoTheme)
    val leanLabel = LeanAngleFilterPolicy.formatSignedLean(leanDeg)
    val leanFraction = (leanDeg.toFloat() / 60f).coerceIn(-1f, 1f)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(motoTheme.surfaceElevated)
            .border(1.dp, leanColor.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "LEAN ANGLE",
            color = motoTheme.textMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )

        FittedMetricText(
            text = leanLabel,
            color = leanColor,
            maxFontSize = 42.sp,
            minFontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )

        // Centered horizontal live lean-angle bar (-60° left .. 0° .. +60° right)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(motoTheme.border),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.CenterEnd
            ) {
                if (leanFraction < 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth((-leanFraction).coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(leanColor)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .fillMaxHeight()
                    .background(Color.White.copy(alpha = 0.7f))
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.CenterStart
            ) {
                if (leanFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(leanFraction.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(leanColor)
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FittedMetricText(
                text = "Peak ${LeanAngleFilterPolicy.formatPeakPair(telemetryState.peakLeanLeftDeg, telemetryState.peakLeanRightDeg)}",
                color = Color(0xFFE0E6ED),
                maxFontSize = 12.sp,
                minFontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = null,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "C ${telemetryState.leftCorners + telemetryState.rightCorners}",
                color = motoTheme.primary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ThrottleLoadHeroCard(
    obd2: BleObd2Reading?,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    val throttlePct = obd2?.throttlePct
    val throttleFraction = ((throttlePct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(motoTheme.surfaceElevated)
            .border(1.dp, motoTheme.border, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "THROTTLE & LOAD",
            color = motoTheme.textMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            FittedMetricText(
                text = throttlePct?.let { "${it.roundToInt()}%" } ?: "--%",
                color = motoTheme.secondary,
                maxFontSize = 36.sp,
                minFontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f, fill = false)
            )
            Text(
                text = "TPS",
                color = motoTheme.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 5.dp),
                maxLines = 1
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(motoTheme.border)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(throttleFraction)
                    .fillMaxHeight()
                    .background(motoTheme.secondary)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FittedMetricText(
                text = obd2?.engineLoadPct?.let { "LOAD ${it.roundToInt()}%" } ?: "LOAD --%",
                color = Color(0xFFE0E6ED),
                maxFontSize = 12.sp,
                minFontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = null,
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(modifier = Modifier.width(4.dp))
            FittedMetricText(
                text = obd2?.timingAdvanceDeg?.let { String.format(Locale.US, "ADV %.1f°", it) } ?: "ADV --°",
                color = motoTheme.primary,
                maxFontSize = 12.sp,
                minFontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = null
            )
        }
    }
}

@Composable
private fun ObdBottomHealthSection(
    obd2: BleObd2Reading?,
    isLandscape: Boolean,
    onOpenDiagnostics: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val coolantC = obd2?.coolantTempC
    val thermal = resolveThermalState(obd2)
    val thermalColor = thermalTintColor(thermal, motoTheme)
    val thermalPillText = if (thermal == Obd2EngineThermalState.UNKNOWN) "--" else thermal.name

    val battV = obd2?.batteryVoltageV ?: obd2?.controlModuleVoltageV
    val battHealth = obd2?.batteryHealth ?: Obd2BatteryHealth.UNKNOWN
    val battColor = batteryHealthColor(battHealth)
    val battPillText = formatBatteryHealthLabel(battHealth)

    val fuelLoopText = obd2?.fuelSystemStatus ?: "--"
    val o2Text = obd2?.o2SensorVoltageV?.let { String.format(Locale.US, "O2 %.2fV", it) } ?: "O2 --V"
    val trimText = "STFT ${formatTrimShort(obd2?.stftPct)} / LTFT ${formatTrimShort(obd2?.ltftPct)}"

    val milOn = obd2?.milOn == true
    val dtcCount = obd2?.dtcCount ?: (obd2?.storedDtcs?.size ?: 0)
    val hasFault = milOn || dtcCount > 0
    val diagTitle = if (hasFault) "MIL • $dtcCount DTC" else "DTCs: 0"
    val diagColor = if (hasFault) DashCrimson else DashGreen

    if (isLandscape) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ObdHealthTile(
                label = "COOLANT",
                value = coolantC?.let { "${it.roundToInt()}°C" } ?: "--°C",
                valueColor = thermalColor,
                pillText = thermalPillText,
                pillBg = thermalColor.copy(alpha = 0.2f),
                pillFg = thermalColor,
                borderColor = if (thermal == Obd2EngineThermalState.OVERHEAT || thermal == Obd2EngineThermalState.HOT) thermalColor else motoTheme.border,
                onClick = onOpenDiagnostics,
                modifier = Modifier.weight(1f)
            )
            ObdHealthTile(
                label = "BATTERY",
                value = battV?.let { String.format(Locale.US, "%.1fV", it) } ?: "--V",
                valueColor = battColor,
                pillText = battPillText,
                pillBg = battColor.copy(alpha = 0.2f),
                pillFg = battColor,
                borderColor = if (battColor == DashCrimson || battColor == DashAmber) battColor else motoTheme.border,
                onClick = onOpenDiagnostics,
                modifier = Modifier.weight(1f)
            )
            ObdHealthTile(
                label = "FUEL / O2",
                value = fuelLoopText,
                valueColor = if (fuelLoopText.startsWith("CLOSED")) DashGreen else Color.White,
                subtitle = "$o2Text • $trimText",
                borderColor = motoTheme.border,
                onClick = onOpenDiagnostics,
                modifier = Modifier.weight(1f)
            )
            ObdHealthTile(
                label = "DIAG & DTCs",
                value = diagTitle,
                valueColor = diagColor,
                subtitle = "TAP FOR DTCs",
                borderColor = if (hasFault) DashCrimson else motoTheme.border,
                onClick = onOpenDiagnostics,
                modifier = Modifier.weight(1f)
            )
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ObdHealthTile(
                    label = "COOLANT",
                    value = coolantC?.let { "${it.roundToInt()}°C" } ?: "--°C",
                    valueColor = thermalColor,
                    pillText = thermalPillText,
                    pillBg = thermalColor.copy(alpha = 0.2f),
                    pillFg = thermalColor,
                    borderColor = if (thermal == Obd2EngineThermalState.OVERHEAT || thermal == Obd2EngineThermalState.HOT) thermalColor else motoTheme.border,
                    onClick = onOpenDiagnostics,
                    modifier = Modifier.weight(1f)
                )
                ObdHealthTile(
                    label = "BATTERY",
                    value = battV?.let { String.format(Locale.US, "%.1fV", it) } ?: "--V",
                    valueColor = battColor,
                    pillText = battPillText,
                    pillBg = battColor.copy(alpha = 0.2f),
                    pillFg = battColor,
                    borderColor = if (battColor == DashCrimson || battColor == DashAmber) battColor else motoTheme.border,
                    onClick = onOpenDiagnostics,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ObdHealthTile(
                    label = "FUEL / O2",
                    value = fuelLoopText,
                    valueColor = if (fuelLoopText.startsWith("CLOSED")) DashGreen else Color.White,
                    subtitle = "$o2Text • $trimText",
                    borderColor = motoTheme.border,
                    onClick = onOpenDiagnostics,
                    modifier = Modifier.weight(1f)
                )
                ObdHealthTile(
                    label = "DIAG & DTCs",
                    value = diagTitle,
                    valueColor = diagColor,
                    subtitle = "TAP FOR DTCs",
                    borderColor = if (hasFault) DashCrimson else motoTheme.border,
                    onClick = onOpenDiagnostics,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ObdHealthTile(
    label: String,
    value: String,
    valueColor: Color,
    borderColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    pillText: String? = null,
    pillBg: Color? = null,
    pillFg: Color = Color.White,
    subtitle: String? = null
) {
    val motoTheme = LocalMotoTheme.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(motoTheme.surfaceElevated)
            .border(1.dp, borderColor, RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = label,
            color = motoTheme.textMuted,
            fontSize = 9.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FittedMetricText(
                text = value,
                color = valueColor,
                maxFontSize = 16.sp,
                minFontSize = 11.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (pillText != null) {
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = pillText,
                    color = pillFg,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(pillBg ?: motoTheme.border)
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
        }
        if (subtitle != null) {
            Text(
                text = subtitle,
                color = Color(0xFFB8C2D0),
                fontSize = 10.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                softWrap = true,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SegmentedRpmBar(
    rpm: Int?,
    segmentCount: Int,
    barHeight: Dp,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    val activeSegments = if ((rpm ?: 0) <= 0) {
        0
    } else {
        ((rpm!!.coerceIn(0, MAX_RPM_SCALE.toInt()) / MAX_RPM_SCALE) * segmentCount)
            .roundToInt()
            .coerceIn(1, segmentCount)
    }

    Row(
        modifier = modifier.height(barHeight),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in 0 until segmentCount) {
            val fraction = (i + 1).toFloat() / segmentCount
            val segColor = when {
                fraction <= 0.55f -> motoTheme.secondary
                fraction <= 0.72f -> motoTheme.primary
                fraction <= 0.85f -> DashOrange
                else -> DashCrimson
            }
            val isLit = i < activeSegments
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (isLit) segColor else motoTheme.border)
            )
        }
    }
}

private fun resolveThermalState(obd2: BleObd2Reading?): Obd2EngineThermalState {
    val state = obd2?.thermalState ?: Obd2EngineThermalState.UNKNOWN
    return if (state != Obd2EngineThermalState.UNKNOWN) {
        state
    } else {
        Obd2Protocol.classifyEngineThermalState(obd2?.coolantTempC)
    }
}

private fun thermalTintColor(state: Obd2EngineThermalState, motoTheme: MotoThemePalette): Color = when (state) {
    Obd2EngineThermalState.COLD -> DashColdBlue
    Obd2EngineThermalState.WARMING -> Color(0xFFE0E6ED)
    Obd2EngineThermalState.OPTIMAL -> DashGreen
    Obd2EngineThermalState.HOT -> DashAmber
    Obd2EngineThermalState.OVERHEAT -> DashCrimson
    Obd2EngineThermalState.UNKNOWN -> motoTheme.textMuted
}

private fun batteryHealthColor(health: Obd2BatteryHealth): Color = when (health) {
    Obd2BatteryHealth.KEY_ON_CRITICAL,
    Obd2BatteryHealth.OVERCHARGE -> DashCrimson
    Obd2BatteryHealth.KEY_ON_LOW,
    Obd2BatteryHealth.CHARGING_LOW -> DashAmber
    Obd2BatteryHealth.CHARGING_OK,
    Obd2BatteryHealth.KEY_ON_OK -> DashGreen
    Obd2BatteryHealth.UNKNOWN -> Color(0xFFE0E6ED)
}

private fun formatBatteryHealthLabel(health: Obd2BatteryHealth): String = when (health) {
    Obd2BatteryHealth.CHARGING_OK -> "CHARGING OK"
    Obd2BatteryHealth.KEY_ON_OK -> "KEY ON OK"
    Obd2BatteryHealth.KEY_ON_LOW -> "KEY ON LOW"
    Obd2BatteryHealth.KEY_ON_CRITICAL -> "CRITICAL"
    Obd2BatteryHealth.CHARGING_LOW -> "CHRG LOW"
    Obd2BatteryHealth.OVERCHARGE -> "OVERCHARGE"
    Obd2BatteryHealth.UNKNOWN -> "--"
}

private fun leanZoneColor(absLeanDeg: Double, motoTheme: MotoThemePalette): Color = when {
    absLeanDeg >= 48.0 -> DashCrimson
    absLeanDeg >= 40.0 -> Color(0xFFFF5722)
    absLeanDeg >= 30.0 -> motoTheme.warning
    absLeanDeg >= 15.0 -> motoTheme.secondary
    else -> DashGreen
}

private fun formatTrimShort(value: Double?): String {
    if (value == null || !value.isFinite()) return "--"
    val sign = if (value > 0.05) "+" else ""
    return String.format(Locale.US, "%s%.1f%%", sign, value)
}
