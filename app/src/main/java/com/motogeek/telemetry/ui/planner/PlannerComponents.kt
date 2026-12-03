package com.motogeek.telemetry.ui.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.motogeek.telemetry.data.local.PlannedRouteEntity
import com.motogeek.telemetry.data.local.SavedWaypointEntity
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.PlannerWaypointHelper
import com.motogeek.telemetry.domain.routing.RankedBetweenPoi
import com.motogeek.telemetry.domain.routing.RouteWaypoint
import com.motogeek.telemetry.domain.routing.RoutingProfile
import com.motogeek.telemetry.service.DistanceUnit
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.components.MapPinCategory
import com.motogeek.telemetry.ui.theme.ApexEmeraldGreen
import com.motogeek.telemetry.ui.theme.AppLang
import com.motogeek.telemetry.ui.theme.CarbonObsidianBg
import com.motogeek.telemetry.ui.theme.LocalAppLang
import com.motogeek.telemetry.ui.theme.RacingAmberPrimary
import com.motogeek.telemetry.ui.theme.RedlineCrimson
import com.motogeek.telemetry.ui.theme.TelemetryIceCyan
import com.motogeek.telemetry.ui.theme.TftSurfaceDark
import com.motogeek.telemetry.ui.theme.TftSurfaceElevated
import com.motogeek.telemetry.ui.theme.TitaniumBorder
import com.motogeek.telemetry.ui.theme.tr
import kotlinx.serialization.json.Json
import java.util.Locale

private val BETWEEN_CATEGORIES = listOf(
    OsmPoiCategory.CAFE,
    OsmPoiCategory.RESTAURANT,
    OsmPoiCategory.FUEL,
    OsmPoiCategory.VIEWPOINT,
    OsmPoiCategory.SIGHTS,
    OsmPoiCategory.HOTEL,
    OsmPoiCategory.MOTO_SHOP
)

private val plannerComponentJson = Json { ignoreUnknownKeys = true }

@Composable
fun PlannerStartPickerCard(
    homeWaypoint: SavedWaypointEntity?,
    hasValidGps: Boolean,
    gpsLat: Double,
    gpsLon: Double,
    onStartFromHome: () -> Unit,
    onSetHome: () -> Unit,
    onStartFromGps: () -> Unit,
    onSaveGpsAsHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
        border = BorderStroke(1.dp, TitaniumBorder)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = tr("CHOOSE START POINT", "VYBERTE ŠTARTOVACÍ BOD", "เลือกจุดเริ่มต้น"),
                color = Color(0xFF9AA7C0),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    onClick = if (homeWaypoint != null) onStartFromHome else onSetHome,
                    color = ApexEmeraldGreen.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, ApexEmeraldGreen.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Home,
                            contentDescription = null,
                            tint = ApexEmeraldGreen,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (homeWaypoint != null) {
                                    tr("Start from Home", "Štart z Domova", "เริ่มจากบ้าน")
                                } else {
                                    tr("Set Home", "Nastaviť Domov", "ตั้งค่าบ้าน")
                                },
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = homeWaypoint?.name?.ifBlank {
                                    tr("Home", "Domov", "บ้าน")
                                } ?: tr("Tap to save Home", "Ťuknite pre uloženie", "แตะเพื่อบันทึกตำแหน่งบ้าน"),
                                color = ApexEmeraldGreen,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Surface(
                    onClick = onStartFromGps,
                    color = TelemetryIceCyan.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, TelemetryIceCyan.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MyLocation,
                            contentDescription = null,
                            tint = TelemetryIceCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr("Current GPS", "Aktuálne GPS", "GPS ปัจจุบัน"),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (hasValidGps) {
                                    String.format(Locale.US, "%.4f, %.4f", gpsLat, gpsLon)
                                } else {
                                    tr("Map fallback", "Záložná poloha", "ใช้ตำแหน่งแผนที่")
                                },
                                color = TelemetryIceCyan,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            if (hasValidGps && homeWaypoint == null) {
                OutlinedButton(
                    onClick = onSaveGpsAsHome,
                    border = BorderStroke(1.dp, ApexEmeraldGreen.copy(alpha = 0.65f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Home,
                        contentDescription = null,
                        tint = ApexEmeraldGreen,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = tr(
                            "Save Current GPS as Home",
                            "Uložiť aktuálne GPS ako Domov",
                            "บันทึก GPS ปัจจุบันเป็นบ้าน"
                        ),
                        color = ApexEmeraldGreen,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
fun PlannerItineraryCard(
    waypoints: List<RouteWaypoint>,
    defaultProfile: RoutingProfile,
    distanceUnit: DistanceUnit,
    locatingWaypointIds: Set<String>,
    onMoveWaypoint: (fromIndex: Int, toIndex: Int) -> Unit,
    onRenameWaypoint: (waypointId: String, newName: String) -> Unit,
    onChangeLegProfile: (waypointIndex: Int, profile: RoutingProfile) -> Unit,
    onRemoveWaypoint: (waypointIndex: Int) -> Unit,
    onAddStopBetween: (afterIndex: Int) -> Unit,
    onOptimizeOrder: () -> Unit,
    onMakeRoundTrip: () -> Unit,
    onReverseOrder: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (waypoints.isEmpty()) return

    val lang = LocalAppLang.current
    val isSk = lang == AppLang.SK
    val haptic = LocalHapticFeedback.current
    val isRoundTrip = PlannerWaypointHelper.isRoundTrip(waypoints)

    var draggingIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val rowBounds = remember { mutableStateMapOf<Int, Pair<Float, Int>>() }
    var renamingWaypoint by remember { mutableStateOf<RouteWaypoint?>(null) }
    var renameText by remember { mutableStateOf("") }

    val currentWaypoints by rememberUpdatedState(waypoints)
    val currentOnMove by rememberUpdatedState(onMoveWaypoint)

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
        border = BorderStroke(1.dp, TitaniumBorder)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(
                        Locale.US,
                        tr("ROUTE STOPS (%d)", "BODY TRASY (%d)", "จุดแวะเส้นทาง (%d)"),
                        waypoints.size
                    ),
                    color = Color(0xFF9AA7C0),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (waypoints.size >= 3) {
                        IconButton(
                            onClick = onOptimizeOrder,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoFixHigh,
                                contentDescription = tr("Optimize stop order", "Optimalizovať poradie", "จัดลำดับจุดแวะ"),
                                tint = RacingAmberPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    if (waypoints.size >= 2 && !isRoundTrip) {
                        IconButton(
                            onClick = onMakeRoundTrip,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Loop,
                                contentDescription = tr("Close loop to Start", "Uzavrieť okruh na Štart", "วนกลับจุดเริ่มต้น"),
                                tint = ApexEmeraldGreen,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    if (waypoints.size >= 2) {
                        IconButton(
                            onClick = onReverseOrder,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SwapVert,
                                contentDescription = tr("Reverse route", "Otočiť trasu", "กลับทิศทาง"),
                                tint = TelemetryIceCyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            waypoints.forEachIndexed { idx, wp ->
                val pinCat = MapPinCategory.resolveForWaypoint(wp, idx, waypoints.size)
                val badgeColor = parsePlannerHexColor(pinCat.badgeColorHex, RacingAmberPrimary)
                val isDragging = draggingIndex == idx
                val isLocating = wp.id in locatingWaypointIds
                val currentIdxState by rememberUpdatedState(idx)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (isDragging) 2f else 0f)
                        .graphicsLayer {
                            translationY = if (isDragging) dragOffsetY else 0f
                            scaleX = if (isDragging) 1.02f else 1f
                            scaleY = if (isDragging) 1.02f else 1f
                        }
                        .onGloballyPositioned { coords ->
                            rowBounds[idx] = coords.positionInParent().y to coords.size.height
                        }
                        .background(
                            color = if (isDragging) TftSurfaceElevated else CarbonObsidianBg.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(8.dp)
                        )
                        .border(
                            width = 1.dp,
                            color = if (isDragging) RacingAmberPrimary else TitaniumBorder.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(8.dp)
                        )
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 44.dp, height = 48.dp)
                            .pointerInput(wp.id) {
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        draggingIndex = currentIdxState
                                        dragOffsetY = 0f
                                    },
                                    onDragEnd = {
                                        draggingIndex = null
                                        dragOffsetY = 0f
                                    },
                                    onDragCancel = {
                                        draggingIndex = null
                                        dragOffsetY = 0f
                                    },
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        val activeIdx = draggingIndex ?: return@detectVerticalDragGestures
                                        dragOffsetY += dragAmount
                                        val activeBound = rowBounds[activeIdx] ?: return@detectVerticalDragGestures
                                        val activeCenterY = activeBound.first + activeBound.second * 0.5f + dragOffsetY

                                        if (activeIdx < currentWaypoints.lastIndex) {
                                            val nextBound = rowBounds[activeIdx + 1]
                                            if (nextBound != null) {
                                                val nextCenterY = nextBound.first + nextBound.second * 0.5f
                                                if (activeCenterY > nextCenterY) {
                                                    val curCenter = activeBound.first + activeBound.second * 0.5f
                                                    currentOnMove(activeIdx, activeIdx + 1)
                                                    draggingIndex = activeIdx + 1
                                                    dragOffsetY -= (nextCenterY - curCenter)
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    return@detectVerticalDragGestures
                                                }
                                            }
                                        }
                                        if (activeIdx > 0) {
                                            val prevBound = rowBounds[activeIdx - 1]
                                            if (prevBound != null) {
                                                val prevCenterY = prevBound.first + prevBound.second * 0.5f
                                                if (activeCenterY < prevCenterY) {
                                                    val curCenter = activeBound.first + activeBound.second * 0.5f
                                                    currentOnMove(activeIdx, activeIdx - 1)
                                                    draggingIndex = activeIdx - 1
                                                    dragOffsetY += (curCenter - prevCenterY)
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                            }
                                        }
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.DragHandle,
                            contentDescription = tr("Reorder stop", "Zmeniť poradie", "ลากเพื่อเรียงลำดับ"),
                            tint = if (isDragging) RacingAmberPrimary else Color.Gray,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .background(badgeColor.copy(alpha = 0.2f), CircleShape)
                            .border(1.dp, badgeColor, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = pinCat.composeIcon(),
                            contentDescription = pinCat.label(isSk),
                            tint = badgeColor,
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clickable {
                                renamingWaypoint = wp
                                renameText = wp.name
                            }
                            .padding(vertical = 6.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "${idx + 1}. ${wp.name.ifBlank { pinCat.label(isSk) }}",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (wp.isShapingPoint) {
                                Text(
                                    text = tr("(Shape)", "(Tvar)", "(จุดดึง)"),
                                    color = TelemetryIceCyan,
                                    fontSize = 10.sp
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = null,
                                tint = Color.Gray,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                        if (isLocating) {
                            Text(
                                text = tr("Locating...", "Zisťujem polohu...", "กำลังระบุตำแหน่ง..."),
                                color = TelemetryIceCyan,
                                fontSize = 10.sp,
                                maxLines = 1
                            )
                        } else {
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%s • %.4f, %.4f",
                                    localizedPinLabel(pinCat, lang),
                                    wp.latitude,
                                    wp.longitude
                                ),
                                color = Color.Gray,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (idx > 0) {
                        var profMenu by remember { mutableStateOf(false) }
                        Box {
                            TextButton(
                                onClick = { profMenu = true },
                                modifier = Modifier.heightIn(min = 48.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp)
                            ) {
                                Text(
                                    text = shortProfileCode(wp.legProfileCode ?: defaultProfile.code),
                                    color = TelemetryIceCyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            DropdownMenu(expanded = profMenu, onDismissRequest = { profMenu = false }) {
                                RoutingProfile.entries.forEach { prof ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = if (isSk) prof.labelSk else prof.labelEn,
                                                fontSize = 12.sp
                                            )
                                        },
                                        onClick = {
                                            onChangeLegProfile(idx, prof)
                                            profMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    IconButton(
                        onClick = { onRemoveWaypoint(idx) },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = tr("Remove stop", "Odstrániť bod", "ลบจุดแวะ"),
                            tint = RedlineCrimson,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (idx < waypoints.lastIndex) {
                    val nextWp = waypoints[idx + 1]
                    val legKm = GeoUtils.distanceMeters(
                        wp.latitude, wp.longitude,
                        nextWp.latitude, nextWp.longitude
                    ) / 1000.0
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            onClick = { onAddStopBetween(idx) },
                            color = TftSurfaceElevated.copy(alpha = 0.85f),
                            border = BorderStroke(1.dp, TelemetryIceCyan.copy(alpha = 0.45f)),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    tint = TelemetryIceCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Icon(
                                    imageVector = Icons.Default.LocalCafe,
                                    contentDescription = null,
                                    tint = RacingAmberPrimary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "%s • %s",
                                        tr("Add stop", "Pridať zastávku", "เพิ่มจุดแวะ"),
                                        UnitFormatter.formatDistance(legKm, distanceUnit)
                                    ),
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    renamingWaypoint?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingWaypoint = null },
            containerColor = TftSurfaceDark,
            title = {
                Text(
                    text = tr("Rename Stop", "Premenovať zastávku", "เปลี่ยนชื่อจุดแวะ"),
                    color = Color.White
                )
            },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text(tr("Stop Name", "Názov bodu", "ชื่อจุดแวะ")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = renameText.trim()
                        if (trimmed.isNotEmpty()) {
                            onRenameWaypoint(target.id, trimmed)
                        }
                        renamingWaypoint = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RacingAmberPrimary),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(tr("Save", "Uložiť", "บันทึก"), color = Color.White)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { renamingWaypoint = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(tr("Cancel", "Zrušiť", "ยกเลิก"), color = Color.Gray)
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddBetweenStopSheet(
    from: RouteWaypoint,
    to: RouteWaypoint,
    selectedCategory: OsmPoiCategory?,
    searchQuery: String,
    isLoading: Boolean,
    results: List<RankedBetweenPoi>,
    distanceUnit: DistanceUnit,
    onSelectCategory: (OsmPoiCategory) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onRunQuerySearch: () -> Unit,
    onInsertPoi: (RankedBetweenPoi) -> Unit,
    onDismiss: () -> Unit
) {
    val lang = LocalAppLang.current
    val isSk = lang == AppLang.SK
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = TftSurfaceDark
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = tr("Add Stop Along Leg", "Pridať zastávku na úseku", "เพิ่มจุดแวะระหว่างทาง"),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp
            )
            Text(
                text = "${from.name} → ${to.name}",
                color = TelemetryIceCyan,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BETWEEN_CATEGORIES.forEach { cat ->
                    val pinCat = MapPinCategory.fromOsmCategory(cat)
                    val catColor = parsePlannerHexColor(pinCat.badgeColorHex, TelemetryIceCyan)
                    val isSelected = selectedCategory == cat
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectCategory(cat) },
                        modifier = Modifier.heightIn(min = 48.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = catColor.copy(alpha = 0.25f),
                            selectedLabelColor = Color.White
                        ),
                        leadingIcon = {
                            Icon(
                                imageVector = pinCat.composeIcon(),
                                contentDescription = null,
                                tint = if (isSelected) Color.White else catColor,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = {
                            Text(
                                text = localizedOsmCategoryLabel(cat, lang),
                                fontSize = 12.sp
                            )
                        }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    label = {
                        Text(
                            tr(
                                "Search cafe, fuel, pass or town...",
                                "Hľadať kávu, palivo, sedlo...",
                                "ค้นหาคาเฟ่ ปั๊มน้ำมัน หรือสถานที่..."
                            )
                        )
                    },
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null, tint = TelemetryIceCyan)
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onRunQuerySearch() }),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = onRunQuerySearch,
                    enabled = searchQuery.isNotBlank() && !isLoading,
                    colors = ButtonDefaults.buttonColors(containerColor = TelemetryIceCyan),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = tr("Find", "Nájsť", "ค้นหา"),
                        color = Color.Black,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (isLoading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = TelemetryIceCyan
                    )
                    Text(
                        text = tr("Searching along leg…", "Hľadám pozdĺž úseku…", "กำลังค้นหาระหว่างทาง…"),
                        color = TelemetryIceCyan,
                        fontSize = 12.sp
                    )
                }
            }

            if (results.isEmpty() && !isLoading) {
                Text(
                    text = tr(
                        "Pick a category or enter a query to find stops along this leg.",
                        "Vyberte kategóriu alebo zadajte názov pre zastávky na tomto úseku.",
                        "เลือกหมวดหมู่หรือพิมพ์คำค้นหาเพื่อหาจุดแวะ"
                    ),
                    color = Color.Gray,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(results, key = { "${it.poi.id}_${it.poi.latitude}_${it.poi.longitude}" }) { ranked ->
                        val poi = ranked.poi
                        val pinCat = MapPinCategory.resolveForPoi(poi)
                        val catColor = parsePlannerHexColor(pinCat.badgeColorHex, TelemetryIceCyan)
                        val detourKm = ranked.detourMeters / 1000.0
                        val detourText = String.format(
                            Locale.US,
                            "+%s %s",
                            UnitFormatter.formatDistance(detourKm, distanceUnit),
                            tr("detour", "zachádzka", "อ้อม")
                        )

                        Card(
                            colors = CardDefaults.cardColors(containerColor = CarbonObsidianBg),
                            border = BorderStroke(1.dp, TitaniumBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .background(catColor.copy(alpha = 0.2f), CircleShape)
                                        .border(1.dp, catColor, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = pinCat.composeIcon(),
                                        contentDescription = pinCat.label(isSk),
                                        tint = catColor,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = poi.formattedBilingualName().ifBlank { pinCat.label(isSk) },
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (poi.address.isNotBlank()) {
                                        Text(
                                            text = poi.address,
                                            color = Color.LightGray,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = detourText,
                                        color = ApexEmeraldGreen,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                IconButton(
                                    onClick = { onInsertPoi(ranked) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .background(ApexEmeraldGreen.copy(alpha = 0.16f), CircleShape)
                                        .border(1.dp, ApexEmeraldGreen.copy(alpha = 0.7f), CircleShape)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = tr("Insert stop", "Vložiť zastávku", "แทรกจุดแวะ"),
                                        tint = ApexEmeraldGreen,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavedRoutesSheet(
    savedRoutes: List<PlannedRouteEntity>,
    distanceUnit: DistanceUnit,
    onLoadRoute: (PlannedRouteEntity) -> Unit,
    onNavigateRoute: (PlannedRouteEntity) -> Unit,
    onDeleteRoute: (PlannedRouteEntity) -> Unit,
    onDismiss: () -> Unit
) {
    var filterQuery by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val filtered = remember(savedRoutes, filterQuery) {
        val q = filterQuery.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) savedRoutes
        else savedRoutes.filter {
            it.name.lowercase(Locale.ROOT).contains(q) ||
                it.note.lowercase(Locale.ROOT).contains(q) ||
                it.routingProfile.lowercase(Locale.ROOT).contains(q)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = TftSurfaceDark
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = TelemetryIceCyan)
                    Text(
                        text = String.format(
                            Locale.US,
                            "%s (%d)",
                            tr("Saved Routes", "Uložené trasy", "เส้นทางที่บันทึกไว้"),
                            savedRoutes.size
                        ),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(tr("Close", "Zavrieť", "ปิด"), color = Color.Gray)
                }
            }

            OutlinedTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                label = { Text(tr("Filter saved routes…", "Filtrovať trasy…", "กรองเส้นทาง…")) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = TelemetryIceCyan) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (filtered.isEmpty()) {
                Text(
                    text = tr("No matching saved routes.", "Žiadne uložené trasy.", "ไม่พบเส้นทางที่บันทึกไว้"),
                    color = Color.Gray,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { it.routeId }) { entity ->
                        val wpCount = remember(entity.waypointsJson) {
                            runCatching {
                                plannerComponentJson.decodeFromString<List<RouteWaypoint>>(entity.waypointsJson).size
                            }.getOrDefault(0)
                        }
                        val distText = UnitFormatter.formatDistance(entity.distanceMeters / 1000.0, distanceUnit)
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CarbonObsidianBg),
                            border = BorderStroke(1.dp, TitaniumBorder)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = entity.name,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "%d %s • %s • %s",
                                        wpCount,
                                        tr("stops", "bodov", "จุด"),
                                        distText,
                                        entity.routingProfile
                                    ),
                                    color = TelemetryIceCyan,
                                    fontSize = 11.sp
                                )
                                if (entity.note.isNotBlank()) {
                                    Text(
                                        text = entity.note,
                                        color = Color.LightGray,
                                        fontSize = 11.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = { onLoadRoute(entity) },
                                        border = BorderStroke(1.dp, TelemetryIceCyan),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                    ) {
                                        Text(
                                            text = tr("Load", "Načítať", "โหลด"),
                                            color = TelemetryIceCyan,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Button(
                                        onClick = { onNavigateRoute(entity) },
                                        colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Navigation,
                                            contentDescription = null,
                                            tint = Color.Black,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = tr("Navigate", "Navigovať", "นำทาง"),
                                            color = Color.Black,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeleteRoute(entity) },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = tr("Delete", "Vymazať", "ลบ"),
                                            tint = RedlineCrimson
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SaveRouteDialog(
    initialName: String,
    initialNote: String,
    isEditingSaved: Boolean,
    onSaveUpdate: (name: String, note: String) -> Unit,
    onSaveAsCopy: (name: String, note: String) -> Unit,
    onDismiss: () -> Unit
) {
    var nameInput by remember(initialName) { mutableStateOf(initialName) }
    var noteInput by remember(initialNote) { mutableStateOf(initialNote) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TftSurfaceDark,
        title = {
            Text(
                text = tr("Save Planned Route", "Uložiť naplánovanú trasu", "บันทึกเส้นทางที่วางแผน"),
                color = Color.White
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text(tr("Route Name", "Názov trasy", "ชื่อเส้นทาง")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = noteInput,
                    onValueChange = { noteInput = it },
                    label = { Text(tr("Note", "Poznámka", "บันทึกย่อ")) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(tr("Cancel", "Zrušiť", "ยกเลิก"), color = Color.Gray)
                    }
                    if (isEditingSaved) {
                        OutlinedButton(
                            onClick = { onSaveAsCopy(nameInput.trim(), noteInput.trim()) },
                            border = BorderStroke(1.dp, TelemetryIceCyan),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = tr("Save as New Copy", "Uložiť ako kópiu", "บันทึกเป็นสำเนาใหม่"),
                                color = TelemetryIceCyan,
                                fontSize = 12.sp
                            )
                        }
                    }
                    Button(
                        onClick = { onSaveUpdate(nameInput.trim(), noteInput.trim()) },
                        colors = ButtonDefaults.buttonColors(containerColor = RacingAmberPrimary),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = if (isEditingSaved) {
                                tr("Update", "Aktualizovať", "อัปเดต")
                            } else {
                                tr("Save", "Uložiť", "บันทึก")
                            },
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    )
}

private fun parsePlannerHexColor(hex: String, fallback: Color): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

private fun shortProfileCode(code: String): String = when (RoutingProfile.fromCode(code)) {
    RoutingProfile.MOTO_TWISTY -> "TWISTY"
    RoutingProfile.MOTO_FAST -> "FAST"
    RoutingProfile.OFFROAD_ENDURO -> "OFFROAD"
    RoutingProfile.BICYCLE_TREKKING -> "TRAIL"
    RoutingProfile.SHORTEST -> "SHORT"
    RoutingProfile.CAR_FASTEST -> "CAR+"
    RoutingProfile.CAR_SHORTEST -> "CAR"
}

private fun localizedPinLabel(cat: MapPinCategory, lang: AppLang): String = when (lang) {
    AppLang.SK -> cat.labelSk
    AppLang.EN -> cat.labelEn
    AppLang.TH -> when (cat) {
        MapPinCategory.CAFE -> "คาเฟ่"
        MapPinCategory.FUEL -> "ปั๊มน้ำมัน"
        MapPinCategory.VIEWPOINT -> "จุดชมวิว"
        MapPinCategory.SIGHTS -> "สถานที่ท่องเที่ยว"
        MapPinCategory.RESTAURANT -> "อาหาร"
        MapPinCategory.HOTEL -> "โรงแรม"
        MapPinCategory.MOTO_SHOP -> "ร้านซ่อมมอเตอร์ไซค์"
        MapPinCategory.PARKING -> "ที่จอดรถ"
        MapPinCategory.HOSPITAL -> "โรงพยาบาล"
        MapPinCategory.START -> "จุดเริ่มต้น"
        MapPinCategory.FINISH -> "จุดหมาย"
        MapPinCategory.WAYPOINT -> "จุดแวะ"
        MapPinCategory.SHAPING -> "จุดดึงเส้นทาง"
        MapPinCategory.HOME -> "บ้าน"
        MapPinCategory.FAVORITE -> "รายการโปรด"
        MapPinCategory.GENERIC_PIN -> "หมุด"
    }
}

private fun localizedOsmCategoryLabel(cat: OsmPoiCategory, lang: AppLang): String = when (lang) {
    AppLang.SK -> cat.labelSk
    AppLang.EN -> cat.labelEn
    AppLang.TH -> when (cat) {
        OsmPoiCategory.FUEL -> "ปั๊มน้ำมัน"
        OsmPoiCategory.CAFE -> "คาเฟ่"
        OsmPoiCategory.RESTAURANT -> "อาหาร"
        OsmPoiCategory.HOTEL -> "โรงแรม"
        OsmPoiCategory.VIEWPOINT -> "จุดชมวิว"
        OsmPoiCategory.SIGHTS -> "สถานที่ท่องเที่ยว"
        OsmPoiCategory.MOTO_SHOP -> "ร้านมอเตอร์ไซค์"
        OsmPoiCategory.PARKING -> "ที่จอดรถ"
        OsmPoiCategory.HOSPITAL -> "โรงพยาบาล"
    }
}
