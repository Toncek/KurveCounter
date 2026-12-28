package com.motogeek.telemetry.launcher.ui

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.motogeek.telemetry.BuildConfig
import com.motogeek.telemetry.data.local.AppLogEntity
import com.motogeek.telemetry.domain.ble.BleObd2Reading
import com.motogeek.telemetry.domain.ble.BleTelemetryManager
import com.motogeek.telemetry.domain.ble.BleTelemetrySnapshot
import com.motogeek.telemetry.domain.ble.Obd2BatteryHealth
import com.motogeek.telemetry.domain.ble.Obd2ConnectionState
import com.motogeek.telemetry.domain.ble.Obd2DtcCode
import com.motogeek.telemetry.domain.ble.Obd2EngineThermalState
import com.motogeek.telemetry.domain.ble.Obd2Protocol
import com.motogeek.telemetry.domain.ble.Obd2TransportMode
import com.motogeek.telemetry.domain.navigation.KurveAppCoordinator
import com.motogeek.telemetry.ui.components.FittedMetricText
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val ObdCarbonBg = Color(0xFF12161E)
private val ObdTileBg = Color(0xFF1A202B)
private val ObdSectionBg = Color(0xFF161B24)
private val ObdYellow = Color(0xFFFFD100)
private val ObdCyan = Color(0xFF12B5CB)
private val ObdGreen = Color(0xFF1E8E3E)
private val ObdAmber = Color(0xFFF59E0B)
private val ObdCrimson = Color(0xFFD93025)
private val ObdMuted = Color(0xFF9AA4B2)
private val ObdBorder = Color(0xFF2B3442)
private val ObdHistoryDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM dd, HH:mm", Locale.US)

private data class ObdGaugeTileData(
    val label: String,
    val value: String,
    val subtitle: String? = null,
    val valueColor: Color = Color.White,
    val accentBorder: Color = ObdBorder
)

/**
 * Full-height glove-friendly OBD-II live telemetry & DTC diagnostics dialog
 * supporting both 1440x720 landscape DVR and portrait phone layouts.
 */
@Composable
fun Obd2DiagnosticsDialog(
    bleState: BleTelemetrySnapshot,
    bleTelemetryManager: BleTelemetryManager,
    onDismiss: () -> Unit,
    onOpenFullDash: (() -> Unit)? = null
) {
    val obd2 = bleState.obd2
    val currentRpm = obd2?.engineRpm ?: 0
    var confirmClearDtc by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val coordinator = remember(context) { KurveAppCoordinator.getInstance(context) }
    val activeBike by coordinator.repository.getActiveMotorcycleFlow().collectAsState(initial = null)
    val obdHistoryFlow = remember(activeBike?.id) {
        val bikeId = activeBike?.id
        if (bikeId == null) {
            flowOf(emptyList())
        } else {
            coordinator.repository.getAppLogsForMotorcycle(bikeId).map { logs ->
                logs.filter { it.category.equals("OBD", ignoreCase = true) }.take(5)
            }
        }
    }
    val obdFaultHistory by obdHistoryFlow.collectAsState(initial = emptyList())

    LaunchedEffect(currentRpm) {
        if (currentRpm > 0 && confirmClearDtc) {
            confirmClearDtc = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            shape = RoundedCornerShape(14.dp),
            color = ObdCarbonBg,
            border = BorderStroke(1.5.dp, ObdYellow.copy(alpha = 0.5f))
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp)
            ) {
                val isWide = maxWidth >= 560.dp
                val gridColumns = if (LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE) {
                    2
                } else {
                    3
                }

                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ObdDialogHeader(
                        bleState = bleState,
                        obd2 = obd2,
                        onDismiss = onDismiss
                    )

                    val batteryWarning = resolveBatteryBanner(obd2)
                    if (batteryWarning != null) {
                        val (bannerBg, bannerBorder, bannerText) = batteryWarning
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(bannerBg)
                                .border(1.dp, bannerBorder, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = bannerText,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    ObdActionRow(
                        isWide = isWide,
                        isPaused = bleState.obdPaused,
                        onOpenFullDash = onOpenFullDash,
                        onReconnect = { bleTelemetryManager.reconnectObd2Now() },
                        onTogglePause = {
                            if (bleState.obdPaused) bleTelemetryManager.resumeObd2()
                            else bleTelemetryManager.pauseObd2()
                        },
                        onScanDtcs = { bleTelemetryManager.requestDtcRescan() },
                        onResetPeaks = { bleTelemetryManager.resetTripPeaks() }
                    )

                    ObdTransportModeRow(
                        selectedMode = bleState.obdTransportMode,
                        onSelectMode = { mode -> bleTelemetryManager.setTransportMode(mode) }
                    )

                    val showSppAudioWarning =
                        (bleState.obdConnectionState == Obd2ConnectionState.CONNECTED &&
                            obd2?.transportType.equals("SPP", ignoreCase = true)) ||
                            (BuildConfig.IS_DVR_LAUNCHER && bleState.obdTransportMode == Obd2TransportMode.SPP_ONLY)
                    if (showSppAudioWarning) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(ObdAmber.copy(alpha = 0.16f))
                                .border(1.dp, ObdAmber.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = "Using Classic SPP — if BT music headphones disconnect, switch to BLE ONLY (IOS-Vlink) & unpair Android-Vlink in Android BT settings.",
                                color = Color(0xFFFFE599),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val gauges = remember(obd2) { buildGaugeTiles(obd2) }
                        gauges.chunked(gridColumns).forEach { rowTiles ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowTiles.forEach { tile ->
                                    ObdGaugeTile(
                                        tile = tile,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(gridColumns - rowTiles.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }

                        ObdSupportedPidsCard(supportedPids = obd2?.supportedPids.orEmpty())

                        ObdDtcSection(
                            bleState = bleState,
                            obd2 = obd2,
                            faultHistory = obdFaultHistory,
                            confirmClearDtc = confirmClearDtc,
                            onRequestConfirmClear = { confirmClearDtc = true },
                            onCancelConfirmClear = { confirmClearDtc = false },
                            onConfirmClear = {
                                confirmClearDtc = false
                                bleTelemetryManager.requestClearDtcs()
                            }
                        )

                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ObdDialogHeader(
    bleState: BleTelemetrySnapshot,
    obd2: BleObd2Reading?,
    onDismiss: () -> Unit
) {
    val (statusLabel, statusBg, statusText) = when (bleState.obdConnectionState) {
        Obd2ConnectionState.CONNECTED -> Triple("CONNECTED", ObdGreen, Color.White)
        Obd2ConnectionState.CONNECTING -> Triple("CONNECTING", ObdCyan, Color.Black)
        Obd2ConnectionState.INITIALIZING -> Triple("INITIALIZING", ObdAmber, Color.Black)
        Obd2ConnectionState.PAUSED -> Triple("PAUSED", Color(0xFF475569), Color.White)
        Obd2ConnectionState.ERROR -> Triple("ERROR", ObdCrimson, Color.White)
        Obd2ConnectionState.DISCONNECTED -> Triple("WAITING KEY ON", ObdAmber, Color.Black)
    }

    val defaultAdapter = if (bleState.obdTransportMode == Obd2TransportMode.BLE_ONLY) "IOS-Vlink" else "Android-Vlink"
    val adapterName = obd2?.adapterName?.takeIf { it.isNotBlank() } ?: defaultAdapter
    val transportRaw = obd2?.transportType?.takeIf { it.isNotBlank() }
        ?: if (bleState.obdTransportMode == Obd2TransportMode.BLE_ONLY) "BLE" else "SPP"
    val transport = if (transportRaw.equals("BLE", ignoreCase = true)) "BLE (Music-Safe)" else transportRaw
    val protocol = obd2?.protocolName?.takeIf { it.isNotBlank() } ?: "--"
    val firmware = obd2?.adapterFirmware?.takeIf { it.isNotBlank() } ?: "--"
    val pidCount = obd2?.supportedPids?.size ?: 0

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "V-STROM OBD-II",
                    color = ObdYellow,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1
                )
                Text(
                    text = statusLabel,
                    color = statusText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(statusBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            Text(
                text = "$adapterName • $transport  |  ATDP: $protocol",
                color = Color(0xFFE0E6ED),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "ATI: $firmware  |  PIDs: $pidCount" +
                    (bleState.obdStatusDetail?.takeIf { it.isNotBlank() }?.let { "  |  $it" } ?: ""),
                color = ObdMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Button(
            onClick = onDismiss,
            modifier = Modifier.size(44.dp),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(containerColor = ObdTileBg),
            border = BorderStroke(1.dp, ObdBorder),
            contentPadding = PaddingValues(0.dp)
        ) {
            Text(
                text = "✕",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun ObdActionRow(
    isWide: Boolean,
    isPaused: Boolean,
    onOpenFullDash: (() -> Unit)?,
    onReconnect: () -> Unit,
    onTogglePause: () -> Unit,
    onScanDtcs: () -> Unit,
    onResetPeaks: () -> Unit
) {
    if (isWide) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (onOpenFullDash != null) {
                ObdActionButton(
                    label = "RPM + LEAN DASH",
                    container = ObdYellow,
                    textColor = Color.Black,
                    modifier = Modifier.weight(1.3f),
                    onClick = onOpenFullDash
                )
            }
            ObdActionButton(
                label = "RECONNECT",
                container = if (onOpenFullDash != null) ObdTileBg else ObdYellow,
                textColor = if (onOpenFullDash != null) ObdYellow else Color.Black,
                modifier = Modifier.weight(1f),
                onClick = onReconnect
            )
            ObdActionButton(
                label = if (isPaused) "RESUME" else "PAUSE",
                container = if (isPaused) ObdGreen else ObdTileBg,
                textColor = Color.White,
                modifier = Modifier.weight(1f),
                onClick = onTogglePause
            )
            ObdActionButton("SCAN DTCs", ObdCyan, Color.Black, Modifier.weight(1f), onScanDtcs)
            ObdActionButton("RESET PEAKS", ObdTileBg, Color.White, Modifier.weight(1f), onResetPeaks)
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (onOpenFullDash != null) {
                ObdActionButton(
                    label = "RPM + LEAN DASH",
                    container = ObdYellow,
                    textColor = Color.Black,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenFullDash
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ObdActionButton(
                    label = "RECONNECT",
                    container = if (onOpenFullDash != null) ObdTileBg else ObdYellow,
                    textColor = if (onOpenFullDash != null) ObdYellow else Color.Black,
                    modifier = Modifier.weight(1f),
                    onClick = onReconnect
                )
                ObdActionButton(
                    label = if (isPaused) "RESUME" else "PAUSE",
                    container = if (isPaused) ObdGreen else ObdTileBg,
                    textColor = Color.White,
                    modifier = Modifier.weight(1f),
                    onClick = onTogglePause
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ObdActionButton("SCAN DTCs", ObdCyan, Color.Black, Modifier.weight(1f), onScanDtcs)
                ObdActionButton("RESET PEAKS", ObdTileBg, Color.White, Modifier.weight(1f), onResetPeaks)
            }
        }
    }
}

@Composable
private fun ObdActionButton(
    label: String,
    container: Color,
    textColor: Color,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp),
        shape = RoundedCornerShape(9.dp),
        colors = ButtonDefaults.buttonColors(containerColor = container),
        border = if (container == ObdTileBg) BorderStroke(1.dp, ObdBorder) else null,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ObdTransportModeRow(
    selectedMode: Obd2TransportMode,
    onSelectMode: (Obd2TransportMode) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Obd2TransportMode.entries.forEach { mode ->
            val isSelected = mode == selectedMode
            val container = if (isSelected) ObdYellow else ObdTileBg
            val textColor = if (isSelected) Color.Black else Color.White
            Button(
                onClick = { onSelectMode(mode) },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp),
                shape = RoundedCornerShape(9.dp),
                colors = ButtonDefaults.buttonColors(containerColor = container),
                border = BorderStroke(1.dp, if (isSelected) ObdYellow else ObdBorder),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
            ) {
                Text(
                    text = mode.label,
                    color = textColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ObdGaugeTile(
    tile: ObdGaugeTileData,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(ObdTileBg)
            .border(1.dp, tile.accentBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = tile.label,
            color = ObdMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        FittedMetricText(
            text = tile.value,
            color = tile.valueColor,
            maxFontSize = 22.sp,
            minFontSize = 12.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth()
        )
        if (!tile.subtitle.isNullOrBlank()) {
            Text(
                text = tile.subtitle,
                color = Color(0xFFB8C2D0),
                fontSize = 10.sp,
                lineHeight = 13.sp,
                maxLines = 2,
                softWrap = true,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ObdSupportedPidsCard(supportedPids: Set<Int>) {
    val pidHexList = remember(supportedPids) {
        if (supportedPids.isEmpty()) {
            "None discovered yet"
        } else {
            supportedPids.sorted().joinToString(", ") { pid ->
                String.format(Locale.US, "01%02X", pid and 0xFF)
            }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ObdSectionBg)
            .border(1.dp, ObdBorder, RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = "SUPPORTED MODE 01 PIDs (${supportedPids.size})",
            color = ObdYellow,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold
        )
        Text(
            text = pidHexList,
            color = Color(0xFFD1D9E4),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun ObdDtcSection(
    bleState: BleTelemetrySnapshot,
    obd2: BleObd2Reading?,
    faultHistory: List<AppLogEntity>,
    confirmClearDtc: Boolean,
    onRequestConfirmClear: () -> Unit,
    onCancelConfirmClear: () -> Unit,
    onConfirmClear: () -> Unit
) {
    val milOn = obd2?.milOn == true
    val stored = obd2?.storedDtcs.orEmpty()
    val pending = obd2?.pendingDtcs.orEmpty()
    val rpmRunning = (obd2?.engineRpm ?: 0) > 0
    val isConnected = bleState.obdConnectionState == Obd2ConnectionState.CONNECTED

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ObdSectionBg)
            .border(1.dp, if (milOn) ObdCrimson else ObdBorder, RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "DIAGNOSTIC TROUBLE CODES",
                    color = ObdYellow,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = if (milOn) "CHECK ENGINE" else "MIL OFF",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (milOn) ObdCrimson else ObdGreen)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
            Text(
                text = "Stored ${stored.size} • Pending ${pending.size}",
                color = ObdMuted,
                fontSize = 11.sp
            )
        }

        if (stored.isEmpty() && pending.isEmpty()) {
            Text(
                text = "No fault codes stored",
                color = Color(0xFFB8C2D0),
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        } else {
            stored.forEach { dtc ->
                ObdDtcRow(dtc = dtc, badge = "STORED", badgeBg = ObdCrimson)
            }
            pending.forEach { dtc ->
                ObdDtcRow(dtc = dtc, badge = "PENDING", badgeBg = ObdAmber)
            }
        }

        HorizontalDivider(color = ObdBorder, thickness = 1.dp)

        if (!confirmClearDtc) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (rpmRunning) {
                        Text(
                            text = "Stop engine (0 RPM) before clearing DTCs",
                            color = ObdAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else if (!isConnected) {
                        Text(
                            text = "Connect adapter with Key ON to clear DTCs",
                            color = ObdMuted,
                            fontSize = 11.sp
                        )
                    }
                    bleState.lastClearDtcResult?.takeIf { it.isNotBlank() }?.let { feedback ->
                        Text(
                            text = feedback,
                            color = ObdCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = onRequestConfirmClear,
                    enabled = !rpmRunning && isConnected,
                    modifier = Modifier.heightIn(min = 44.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ObdCrimson,
                        disabledContainerColor = Color(0xFF2B3442)
                    )
                ) {
                    Text(
                        text = "CLEAR DTCs",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Confirm ECU DTC reset (Mode 04)?",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = onCancelConfirmClear,
                    modifier = Modifier.heightIn(min = 44.dp),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, ObdBorder)
                ) {
                    Text("CANCEL", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onConfirmClear,
                    enabled = !rpmRunning && isConnected,
                    modifier = Modifier.heightIn(min = 44.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ObdCrimson)
                ) {
                    Text("CONFIRM CLEAR", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black)
                }
            }
        }

        HorizontalDivider(color = ObdBorder, thickness = 1.dp)

        ObdFaultHistoryBlock(faultHistory = faultHistory)
    }
}

@Composable
private fun ObdFaultHistoryBlock(faultHistory: List<AppLogEntity>) {
    val zoneId = remember { ZoneId.systemDefault() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "SAVED & SYNCED FAULT HISTORY",
            color = ObdYellow,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold
        )
        if (faultHistory.isEmpty()) {
            Text(
                text = "Auto-saved & synced to Garage Logs when faults appear",
                color = ObdMuted,
                fontSize = 11.sp
            )
        } else {
            faultHistory.forEach { log ->
                val ts = remember(log.timestampEpochMs, zoneId) {
                    Instant.ofEpochMilli(log.timestampEpochMs)
                        .atZone(zoneId)
                        .format(ObdHistoryDateFormatter)
                }
                val titleColor = if (log.iconKey == "OBD_ERROR") ObdCrimson else ObdAmber
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(7.dp))
                        .background(ObdTileBg)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = log.title,
                            color = titleColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = ts,
                            color = ObdMuted,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (log.details.isNotBlank()) {
                        Text(
                            text = log.details,
                            color = Color(0xFFB8C2D0),
                            fontSize = 10.sp,
                            lineHeight = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ObdDtcRow(
    dtc: Obd2DtcCode,
    badge: String,
    badgeBg: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(7.dp))
            .background(ObdTileBg)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = badge,
            color = if (badgeBg == ObdAmber) Color.Black else Color.White,
            fontSize = 9.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(badgeBg)
                .padding(horizontal = 5.dp, vertical = 2.dp)
        )
        Text(
            text = dtc.code,
            color = ObdYellow,
            fontSize = 13.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = dtc.description,
            color = Color.White,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun resolveBatteryBanner(obd2: BleObd2Reading?): Triple<Color, Color, String>? {
    if (obd2 == null) return null
    val voltage = obd2.batteryVoltageV ?: obd2.controlModuleVoltageV
    val vStr = voltage?.let { String.format(Locale.US, "%.2fV", it) } ?: "--V"
    return when (obd2.batteryHealth) {
        Obd2BatteryHealth.KEY_ON_CRITICAL -> Triple(
            ObdCrimson.copy(alpha = 0.25f),
            ObdCrimson,
            "CRITICAL BATTERY ($vStr) — Engine is OFF and voltage is dropping! Turn ignition key OFF immediately."
        )
        Obd2BatteryHealth.KEY_ON_LOW -> Triple(
            ObdAmber.copy(alpha = 0.22f),
            ObdAmber,
            "LOW BATTERY ($vStr) — Engine is OFF and voltage is dropping. Turn key OFF if not starting."
        )
        Obd2BatteryHealth.CHARGING_LOW -> Triple(
            ObdAmber.copy(alpha = 0.22f),
            ObdAmber,
            "LOW CHARGING ($vStr) — Engine running below 13.0V. Check stator / regulator-rectifier."
        )
        Obd2BatteryHealth.OVERCHARGE -> Triple(
            ObdCrimson.copy(alpha = 0.25f),
            ObdCrimson,
            "OVERCHARGE ($vStr) — Charging voltage above 15.0V! Check regulator-rectifier."
        )
        Obd2BatteryHealth.UNKNOWN,
        Obd2BatteryHealth.CHARGING_OK,
        Obd2BatteryHealth.KEY_ON_OK -> null
    }
}

private fun buildGaugeTiles(obd2: BleObd2Reading?): List<ObdGaugeTileData> {
    val coolant = obd2?.coolantTempC
    val thermalState = obd2?.thermalState
        ?.takeIf { it != Obd2EngineThermalState.UNKNOWN }
        ?: Obd2Protocol.classifyEngineThermalState(coolant)
    val coolantColor = when (thermalState) {
        Obd2EngineThermalState.COLD -> Color(0xFF64B5F6)
        Obd2EngineThermalState.WARMING,
        Obd2EngineThermalState.OPTIMAL -> ObdCyan
        Obd2EngineThermalState.HOT -> ObdAmber
        Obd2EngineThermalState.OVERHEAT -> ObdCrimson
        Obd2EngineThermalState.UNKNOWN -> Color.White
    }
    val peakCoolantStr = obd2?.peakCoolantTempC?.let { "${it.roundToInt()}°C" } ?: "--"
    val coolantSubtitle = if (thermalState != Obd2EngineThermalState.UNKNOWN) {
        "Peak: $peakCoolantStr • ${thermalState.name}"
    } else {
        "Peak: $peakCoolantStr"
    }
    val battV = obd2?.batteryVoltageV ?: obd2?.controlModuleVoltageV
    val battHealth = obd2?.batteryHealth ?: Obd2BatteryHealth.UNKNOWN
    val battColor = when (battHealth) {
        Obd2BatteryHealth.KEY_ON_CRITICAL, Obd2BatteryHealth.OVERCHARGE -> ObdCrimson
        Obd2BatteryHealth.KEY_ON_LOW, Obd2BatteryHealth.CHARGING_LOW -> ObdAmber
        Obd2BatteryHealth.CHARGING_OK, Obd2BatteryHealth.KEY_ON_OK -> Color(0xFF34A853)
        Obd2BatteryHealth.UNKNOWN -> Color.White
    }
    val rpm = obd2?.engineRpm
    val rpmColor = when {
        rpm == null -> Color.White
        rpm >= 9000 -> ObdCrimson
        rpm >= 7000 -> ObdAmber
        else -> Color.White
    }

    return listOf(
        ObdGaugeTileData(
            label = "GEAR",
            value = obd2?.estimatedGear ?: "--",
            valueColor = ObdYellow,
            accentBorder = ObdYellow.copy(alpha = 0.45f)
        ),
        ObdGaugeTileData(
            label = "RPM",
            value = rpm?.let { String.format(Locale.US, "%,d", it) } ?: "--",
            subtitle = "Peak: ${obd2?.peakRpm?.let { String.format(Locale.US, "%,d", it) } ?: "--"}",
            valueColor = rpmColor
        ),
        ObdGaugeTileData(
            label = "ECU SPEED",
            value = obd2?.ecuSpeedKmh?.let { "$it km/h" } ?: "--"
        ),
        ObdGaugeTileData(
            label = "THROTTLE",
            value = obd2?.throttlePct?.let { "${it.roundToInt()}%" } ?: "--",
            subtitle = "Peak: ${obd2?.peakThrottlePct?.let { "${it.roundToInt()}%" } ?: "--"}"
        ),
        ObdGaugeTileData(
            label = "ENGINE LOAD",
            value = obd2?.engineLoadPct?.let { "${it.roundToInt()}%" } ?: "--"
        ),
        ObdGaugeTileData(
            label = "COOLANT",
            value = coolant?.let { "${it.roundToInt()}°C" } ?: "--",
            subtitle = coolantSubtitle,
            valueColor = coolantColor,
            accentBorder = if (thermalState == Obd2EngineThermalState.HOT || thermalState == Obd2EngineThermalState.OVERHEAT) coolantColor else ObdBorder
        ),
        ObdGaugeTileData(
            label = "BATTERY",
            value = battV?.let { String.format(Locale.US, "%.2f V", it) } ?: "--",
            subtitle = "Min: ${obd2?.minBatteryVoltageV?.let { String.format(Locale.US, "%.2fV", it) } ?: "--"} • ${formatBatteryHealth(battHealth)}",
            valueColor = battColor,
            accentBorder = if (battColor != Color.White && battColor != Color(0xFF34A853)) battColor else ObdBorder
        ),
        ObdGaugeTileData(
            label = "INTAKE AIR",
            value = obd2?.intakeAirTempC?.let { "${it.roundToInt()}°C" } ?: "--"
        ),
        ObdGaugeTileData(
            label = "MAP",
            value = obd2?.intakeMapKpa?.let { "$it kPa" } ?: "--"
        ),
        ObdGaugeTileData(
            label = "TIMING ADV",
            value = obd2?.timingAdvanceDeg?.let { String.format(Locale.US, "%.1f°", it) } ?: "--"
        ),
        ObdGaugeTileData(
            label = "STFT / LTFT",
            value = "${formatTrimPct(obd2?.stftPct)} / ${formatTrimPct(obd2?.ltftPct)}"
        ),
        ObdGaugeTileData(
            label = "FUEL LOOP",
            value = obd2?.fuelSystemStatus ?: "--",
            valueColor = if (obd2?.fuelSystemStatus?.startsWith("CLOSED") == true) Color(0xFF34A853) else Color.White
        ),
        ObdGaugeTileData(
            label = "O2 SENSOR",
            value = obd2?.o2SensorVoltageV?.let { String.format(Locale.US, "%.2f V", it) } ?: "--",
            subtitle = "O2 STFT: ${formatTrimPct(obd2?.o2SensorStftPct)}"
        ),
        ObdGaugeTileData(
            label = "FUEL LEVEL",
            value = obd2?.fuelLevelPct?.let { "${it.roundToInt()}%" } ?: "--"
        ),
        ObdGaugeTileData(
            label = "BARO",
            value = obd2?.baroKpa?.let { "$it kPa" } ?: "--"
        ),
        ObdGaugeTileData(
            label = "RUNTIME",
            value = formatRuntimeSec(obd2?.engineRuntimeSec)
        ),
        ObdGaugeTileData(
            label = "ODOMETER",
            value = obd2?.odometerKm?.let { String.format(Locale.US, "%,.1f km", it) } ?: "--",
            subtitle = if (obd2?.odometerKm != null) "Auto-synced to bike" else "PID 01A6"
        ),
        ObdGaugeTileData(
            label = "VIN",
            value = obd2?.vin ?: "--"
        )
    )
}

private fun formatBatteryHealth(health: Obd2BatteryHealth): String = when (health) {
    Obd2BatteryHealth.UNKNOWN -> "UNKNOWN"
    Obd2BatteryHealth.CHARGING_OK -> "CHARGING OK"
    Obd2BatteryHealth.KEY_ON_OK -> "KEY ON OK"
    Obd2BatteryHealth.KEY_ON_LOW -> "KEY ON LOW"
    Obd2BatteryHealth.KEY_ON_CRITICAL -> "CRITICAL"
    Obd2BatteryHealth.CHARGING_LOW -> "CHRG LOW"
    Obd2BatteryHealth.OVERCHARGE -> "OVERCHARGE"
}

private fun formatTrimPct(value: Double?): String {
    if (value == null || !value.isFinite()) return "--"
    val sign = if (value > 0.05) "+" else ""
    return String.format(Locale.US, "%s%.1f%%", sign, value)
}

private fun formatRuntimeSec(seconds: Int?): String {
    if (seconds == null || seconds < 0) return "--"
    val hrs = seconds / 3600
    val mins = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hrs > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}
