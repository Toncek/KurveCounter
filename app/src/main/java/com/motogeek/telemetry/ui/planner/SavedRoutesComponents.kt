package com.motogeek.telemetry.ui.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.data.local.PlannedRouteEntity
import com.motogeek.telemetry.domain.routing.ComputedRoute
import com.motogeek.telemetry.domain.routing.PlannerWaypointHelper
import com.motogeek.telemetry.domain.routing.RoutingProfile
import com.motogeek.telemetry.domain.routing.SavedRouteHelper
import com.motogeek.telemetry.domain.routing.SavedRouteSort
import com.motogeek.telemetry.service.AltitudeUnit
import com.motogeek.telemetry.service.DistanceUnit
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.theme.ApexEmeraldGreen
import com.motogeek.telemetry.ui.theme.CarbonObsidianBg
import com.motogeek.telemetry.ui.theme.RacingAmberPrimary
import com.motogeek.telemetry.ui.theme.RedlineCrimson
import com.motogeek.telemetry.ui.theme.TelemetryIceCyan
import com.motogeek.telemetry.ui.theme.TftSurfaceDark
import com.motogeek.telemetry.ui.theme.TftSurfaceElevated
import com.motogeek.telemetry.ui.theme.TitaniumBorder
import com.motogeek.telemetry.ui.theme.tr
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SAVED_ROUTE_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveRouteSheetDialog(
    route: ComputedRoute,
    initialName: String = SavedRouteHelper.suggestDefaultRouteName(route),
    initialNote: String = "",
    existingSavedId: String? = null,
    distanceUnit: DistanceUnit,
    altitudeUnit: AltitudeUnit = AltitudeUnit.M,
    onConfirmSave: (name: String, note: String, overwriteExisting: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var nameInput by remember(initialName, existingSavedId, route.routeId) { mutableStateOf(initialName) }
    var noteInput by remember(initialNote, existingSavedId, route.routeId) { mutableStateOf(initialNote) }
    var overwriteExisting by remember(existingSavedId) { mutableStateOf(existingSavedId != null) }

    val isRoundTrip = remember(route.waypoints) { PlannerWaypointHelper.isRoundTrip(route.waypoints) }
    val distText = UnitFormatter.formatDistance(route.distanceMeters / 1000.0, distanceUnit)
    val durText = formatSavedDuration(route.durationSeconds)
    val elevText = UnitFormatter.formatAltitude(route.elevationGainMeters, altitudeUnit)
    val stopsCount = route.waypoints.size

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = TftSurfaceDark
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                    Icon(
                        imageVector = Icons.Default.Bookmark,
                        contentDescription = null,
                        tint = RacingAmberPrimary
                    )
                    Text(
                        text = tr("Save Route", "Uložiť trasu", "บันทึกเส้นทาง"),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = tr("Close", "Zavrieť", "ปิด"),
                        tint = Color.Gray
                    )
                }
            }

            // Route Summary Strip
            Card(
                colors = CardDefaults.cardColors(containerColor = CarbonObsidianBg),
                border = BorderStroke(1.dp, TitaniumBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SavedRouteBadge(
                            text = shortSavedProfileLabel(route.profileCode),
                            color = TelemetryIceCyan
                        )
                        if (isRoundTrip) {
                            SavedRouteBadge(
                                text = tr("Round-Trip", "Okruh", "วนรอบ"),
                                color = ApexEmeraldGreen
                            )
                        }
                        if (route.isDirectBeeline) {
                            SavedRouteBadge(
                                text = tr("Draft", "Koncept", "แบบร่าง"),
                                color = RacingAmberPrimary
                            )
                        }
                    }
                    Text(
                        text = String.format(
                            Locale.US,
                            "%s • %s • ↗ %s • %d %s",
                            distText,
                            durText,
                            elevText,
                            stopsCount,
                            tr("stops", "bodov", "จุด")
                        ),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            OutlinedTextField(
                value = nameInput,
                onValueChange = { nameInput = it },
                label = { Text(tr("Route Name", "Názov trasy", "ชื่อเส้นทาง")) },
                singleLine = true,
                trailingIcon = {
                    if (nameInput.isNotEmpty()) {
                        IconButton(onClick = { nameInput = "" }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = tr("Clear", "Vymazať", "ล้าง"),
                                tint = Color.Gray
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = noteInput,
                onValueChange = { noteInput = it },
                label = { Text(tr("Note (optional)", "Poznámka (voliteľné)", "บันทึกย่อ (ไม่บังคับ)")) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )

            if (existingSavedId != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = tr("Save Mode", "Spôsob uloženia", "รูปแบบการบันทึก"),
                        color = Color.LightGray,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = overwriteExisting,
                            onClick = { overwriteExisting = true },
                            label = {
                                Text(
                                    text = tr("Overwrite", "Prepísať", "บันทึกทับ"),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RacingAmberPrimary.copy(alpha = 0.25f),
                                selectedLabelColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = !overwriteExisting,
                            onClick = { overwriteExisting = false },
                            label = {
                                Text(
                                    text = tr("New Copy", "Nová kópia", "สำเนาใหม่"),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TelemetryIceCyan.copy(alpha = 0.25f),
                                selectedLabelColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    border = BorderStroke(1.dp, TitaniumBorder),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(
                        text = tr("Cancel", "Zrušiť", "ยกเลิก"),
                        color = Color.LightGray,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Button(
                    onClick = {
                        val finalName = nameInput.trim()
                        if (finalName.isNotEmpty()) {
                            onConfirmSave(
                                finalName,
                                noteInput.trim(),
                                existingSavedId != null && overwriteExisting
                            )
                        }
                    },
                    enabled = nameInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = RacingAmberPrimary),
                    modifier = Modifier
                        .weight(1.4f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(
                        text = if (existingSavedId != null && overwriteExisting) {
                            tr("Update Route", "Aktualizovať trasu", "อัปเดตเส้นทาง")
                        } else {
                            tr("Save Route", "Uložiť trasu", "บันทึกเส้นทาง")
                        },
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnifiedSavedRoutesSheet(
    savedRoutes: List<PlannedRouteEntity>,
    distanceUnit: DistanceUnit,
    altitudeUnit: AltitudeUnit = AltitudeUnit.M,
    primaryLoadLabel: String = tr("Load", "Načítať", "โหลด"),
    onLoadRoute: (PlannedRouteEntity) -> Unit,
    onNavigateRoute: (PlannedRouteEntity) -> Unit,
    onEditInPlanner: ((PlannedRouteEntity) -> Unit)? = null,
    onNewPlan: (() -> Unit)? = null,
    onSyncNow: () -> Unit = {},
    onUpdateMeta: (routeId: String, newName: String, newNote: String) -> Unit = { _, _, _ -> },
    onDuplicateRoute: (PlannedRouteEntity) -> Unit = {},
    onDeleteRoute: (PlannedRouteEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val syncStatus by com.motogeek.telemetry.domain.sync.DriveSyncScheduler.status.collectAsState()
    var searchQuery by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf(SavedRouteSort.RECENT) }
    var selectedProfile by remember { mutableStateOf<String?>(null) }

    var renameTarget by remember { mutableStateOf<PlannedRouteEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<PlannedRouteEntity?>(null) }

    val availableProfiles = remember(savedRoutes) {
        val presentCodes = savedRoutes
            .filter { !it.isDeleted && it.routingProfile.isNotBlank() }
            .map { it.routingProfile.uppercase(Locale.ROOT) }
            .distinct()
        val orderedKnown = RoutingProfile.entries
            .map { it.code }
            .filter { it in presentCodes }
        val extras = presentCodes.filter { it !in orderedKnown }
        orderedKnown + extras
    }

    val filteredRoutes = remember(savedRoutes, searchQuery, sortOrder, selectedProfile) {
        SavedRouteHelper.filterAndSortSavedRoutes(
            routes = savedRoutes,
            query = searchQuery,
            sort = sortOrder,
            profileFilter = selectedProfile
        )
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
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        tint = TelemetryIceCyan
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "%s (%d)",
                            tr("Saved Routes", "Uložené trasy", "เส้นทางที่บันทึกไว้"),
                            savedRoutes.count { !it.isDeleted }
                        ),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(onClick = { com.motogeek.telemetry.domain.sync.DriveSyncScheduler.quickSync(ctx, force = true) }) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = tr("Sync routes", "Synchronizovať trasy", "ซิงค์เส้นทาง"),
                            tint = when (syncStatus.phase) {
                                com.motogeek.telemetry.domain.sync.DriveSyncPhase.SYNCING -> TelemetryIceCyan
                                com.motogeek.telemetry.domain.sync.DriveSyncPhase.NEEDS_PERMISSION,
                                com.motogeek.telemetry.domain.sync.DriveSyncPhase.ERROR -> Color(0xFFFFB300)
                                else -> Color.LightGray
                            }
                        )
                    }
                    if (onNewPlan != null) {
                        TextButton(
                            onClick = onNewPlan,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                tint = RacingAmberPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = tr("New Plan", "Nový plán", "แผนใหม่"),
                                color = RacingAmberPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    IconButton(
                        onClick = onSyncNow,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Sync,
                            contentDescription = tr("Sync", "Synchronizovať", "ซิงค์"),
                            tint = TelemetryIceCyan
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = tr("Close", "Zavrieť", "ปิด"),
                            tint = Color.Gray
                        )
                    }
                }
            }

            // Search input
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = {
                    Text(tr("Search saved routes…", "Hľadať uložené trasy…", "ค้นหาเส้นทางที่บันทึก…"))
                },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null, tint = TelemetryIceCyan)
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = tr("Clear", "Vymazať", "ล้าง"),
                                tint = Color.Gray
                            )
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Sort chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SavedRouteSortChip(
                    label = tr("Recent", "Najnovšie", "ล่าสุด"),
                    selected = sortOrder == SavedRouteSort.RECENT,
                    onClick = { sortOrder = SavedRouteSort.RECENT }
                )
                SavedRouteSortChip(
                    label = tr("Shortest", "Najkratšie", "สั้นที่สุด"),
                    selected = sortOrder == SavedRouteSort.SHORTEST,
                    onClick = { sortOrder = SavedRouteSort.SHORTEST }
                )
                SavedRouteSortChip(
                    label = tr("Longest", "Najdlhšie", "ยาวที่สุด"),
                    selected = sortOrder == SavedRouteSort.LONGEST,
                    onClick = { sortOrder = SavedRouteSort.LONGEST }
                )
                SavedRouteSortChip(
                    label = tr("A-Z", "A-Z", "ก-ฮ"),
                    selected = sortOrder == SavedRouteSort.NAME,
                    onClick = { sortOrder = SavedRouteSort.NAME }
                )
            }

            // Profile filter chips
            if (availableProfiles.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedProfile == null,
                        onClick = { selectedProfile = null },
                        label = {
                            Text(
                                text = tr("All", "Všetky", "ทั้งหมด"),
                                fontSize = 11.sp
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = TelemetryIceCyan.copy(alpha = 0.22f),
                            selectedLabelColor = Color.White
                        ),
                        modifier = Modifier.heightIn(min = 36.dp)
                    )
                    availableProfiles.forEach { profileCode ->
                        val isSel = selectedProfile.equals(profileCode, ignoreCase = true)
                        FilterChip(
                            selected = isSel,
                            onClick = {
                                selectedProfile = if (isSel) null else profileCode
                            },
                            label = {
                                Text(
                                    text = shortSavedProfileLabel(profileCode),
                                    fontSize = 11.sp
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TelemetryIceCyan.copy(alpha = 0.22f),
                                selectedLabelColor = Color.White
                            ),
                            modifier = Modifier.heightIn(min = 36.dp)
                        )
                    }
                }
            }

            // Empty state or list
            if (filteredRoutes.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (savedRoutes.none { !it.isDeleted }) {
                            tr(
                                "No saved routes yet. Plan a route and save it here.",
                                "Zatiaľ žiadne uložené trasy. Naplánujte trasu a uložte ju.",
                                "ยังไม่มีเส้นทางที่บันทึก วางแผนเส้นทางแล้วบันทึกไว้ที่นี่"
                            )
                        } else {
                            tr(
                                "No saved routes match your filter.",
                                "Žiadne uložené trasy nezodpovedajú filtru.",
                                "ไม่พบเส้นทางที่ตรงกับการค้นหา"
                            )
                        },
                        color = Color.Gray,
                        fontSize = 13.sp
                    )
                    if (searchQuery.isNotBlank() || selectedProfile != null) {
                        TextButton(
                            onClick = {
                                searchQuery = ""
                                selectedProfile = null
                            }
                        ) {
                            Text(
                                text = tr("Clear Filters", "Zrušiť filtre", "ล้างตัวกรอง"),
                                color = TelemetryIceCyan
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filteredRoutes, key = { it.routeId }) { entity ->
                        val decoded = remember(
                            entity.routeId,
                            entity.updatedAtEpochMs,
                            entity.waypointsJson,
                            entity.encodedPolyline,
                            entity.distanceMeters
                        ) {
                            SavedRouteHelper.decodeSavedRoute(entity)
                        }
                        SavedRouteCard(
                            entity = entity,
                            waypointCount = decoded.waypointCount,
                            isRoundTrip = decoded.isRoundTrip,
                            isDraft = decoded.isDraft,
                            distanceUnit = distanceUnit,
                            altitudeUnit = altitudeUnit,
                            primaryLoadLabel = primaryLoadLabel,
                            onNavigate = { onNavigateRoute(entity) },
                            onLoad = { onLoadRoute(entity) },
                            onEditInPlanner = onEditInPlanner?.let { cb -> { cb(entity) } },
                            onRename = { renameTarget = entity },
                            onDuplicate = { onDuplicateRoute(entity) },
                            onDelete = { deleteTarget = entity }
                        )
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        RenameRouteMetaDialog(
            initialName = target.name,
            initialNote = target.note,
            onConfirm = { newName, newNote ->
                onUpdateMeta(target.routeId, newName, newNote)
                renameTarget = null
            },
            onDismiss = { renameTarget = null }
        )
    }

    deleteTarget?.let { target ->
        DeleteSavedRouteDialog(
            routeName = target.name,
            onConfirmDelete = {
                onDeleteRoute(target)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null }
        )
    }
}

@Composable
private fun SavedRouteSortChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = RacingAmberPrimary.copy(alpha = 0.25f),
            selectedLabelColor = Color.White
        ),
        modifier = Modifier.heightIn(min = 38.dp)
    )
}

@Composable
private fun SavedRouteCard(
    entity: PlannedRouteEntity,
    waypointCount: Int,
    isRoundTrip: Boolean,
    isDraft: Boolean,
    distanceUnit: DistanceUnit,
    altitudeUnit: AltitudeUnit,
    primaryLoadLabel: String,
    onNavigate: () -> Unit,
    onLoad: () -> Unit,
    onEditInPlanner: (() -> Unit)?,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val distText = UnitFormatter.formatDistance(entity.distanceMeters / 1000.0, distanceUnit)
    val durText = formatSavedDuration(entity.durationSeconds)
    val elevText = UnitFormatter.formatAltitude(entity.elevationGainMeters, altitudeUnit)
    val dateText = remember(entity.updatedAtEpochMs) { formatSavedDate(entity.updatedAtEpochMs) }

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
            // Title + Overflow Menu
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = entity.name.ifBlank { tr("Route", "Trasa", "เส้นทาง") },
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = tr("More options", "Ďalšie možnosti", "ตัวเลือกเพิ่มเติม"),
                            tint = Color.LightGray
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        modifier = Modifier.background(TftSurfaceElevated)
                    ) {
                        if (onEditInPlanner != null) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = tr("Edit in Planner", "Upraviť v plánovači", "แก้ไขในเครื่องมือวางแผน"),
                                        color = Color.White
                                    )
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.Edit, contentDescription = null, tint = RacingAmberPrimary)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onEditInPlanner()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = tr("Rename / Edit Note", "Premenovať / Poznámka", "เปลี่ยนชื่อ / แก้ไขบันทึก"),
                                    color = Color.White
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Default.Edit, contentDescription = null, tint = TelemetryIceCyan)
                            },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = tr("Duplicate", "Duplikovať", "ทำสำเนา"),
                                    color = Color.White
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, tint = Color.LightGray)
                            },
                            onClick = {
                                menuExpanded = false
                                onDuplicate()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = tr("Delete", "Vymazať", "ลบ"),
                                    color = RedlineCrimson
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Default.Delete, contentDescription = null, tint = RedlineCrimson)
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }

            // Badges + Date
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SavedRouteBadge(
                    text = shortSavedProfileLabel(entity.routingProfile),
                    color = TelemetryIceCyan
                )
                if (isRoundTrip) {
                    SavedRouteBadge(
                        text = tr("Round-Trip", "Okruh", "วนรอบ"),
                        color = ApexEmeraldGreen
                    )
                }
                if (isDraft) {
                    SavedRouteBadge(
                        text = tr("Draft", "Koncept", "แบบร่าง"),
                        color = RacingAmberPrimary
                    )
                }
                if (dateText.isNotEmpty()) {
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = dateText,
                        color = Color.Gray,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
            }

            // Metrics
            Text(
                text = String.format(
                    Locale.US,
                    "%s • %s • ↗ %s • %d %s",
                    distText,
                    durText,
                    elevText,
                    waypointCount,
                    tr("stops", "bodov", "จุด")
                ),
                color = TelemetryIceCyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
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

            Spacer(modifier = Modifier.height(2.dp))

            // Primary actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onNavigate,
                    colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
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
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onLoad,
                    border = BorderStroke(1.dp, TelemetryIceCyan),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(
                        text = primaryLoadLabel,
                        color = TelemetryIceCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (onEditInPlanner != null) {
                    IconButton(
                        onClick = onEditInPlanner,
                        modifier = Modifier
                            .size(48.dp)
                            .border(1.dp, RacingAmberPrimary.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = tr("Edit in Planner", "Upraviť v plánovači", "แก้ไขในเครื่องมือวางแผน"),
                            tint = RacingAmberPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedRouteBadge(
    text: String,
    color: Color
) {
    Box(
        modifier = Modifier
            .background(color.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
            .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun RenameRouteMetaDialog(
    initialName: String,
    initialNote: String,
    onConfirm: (name: String, note: String) -> Unit,
    onDismiss: () -> Unit
) {
    var nameInput by remember(initialName) { mutableStateOf(initialName) }
    var noteInput by remember(initialNote) { mutableStateOf(initialNote) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TftSurfaceDark,
        title = {
            Text(
                text = tr("Rename / Edit Note", "Premenovať / Upraviť poznámku", "เปลี่ยนชื่อ / แก้ไขบันทึก"),
                color = Color.White,
                fontWeight = FontWeight.Bold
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
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = nameInput.trim()
                    if (trimmed.isNotEmpty()) {
                        onConfirm(trimmed, noteInput.trim())
                    }
                },
                enabled = nameInput.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = RacingAmberPrimary),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = tr("Save", "Uložiť", "บันทึก"),
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(tr("Cancel", "Zrušiť", "ยกเลิก"), color = Color.Gray)
            }
        }
    )
}

@Composable
private fun DeleteSavedRouteDialog(
    routeName: String,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TftSurfaceDark,
        title = {
            Text(
                text = tr("Delete Saved Route?", "Vymazať uloženú trasu?", "ลบเส้นทางที่บันทึกไว้หรือไม่?"),
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = String.format(
                    Locale.US,
                    "%s \"%s\"?",
                    tr("Remove", "Odstrániť", "ลบ"),
                    routeName.ifBlank { tr("this route", "túto trasu", "เส้นทางนี้") }
                ),
                color = Color.LightGray,
                fontSize = 13.sp
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirmDelete,
                colors = ButtonDefaults.buttonColors(containerColor = RedlineCrimson),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = tr("Delete", "Vymazať", "ลบ"),
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(tr("Cancel", "Zrušiť", "ยกเลิก"), color = Color.Gray)
            }
        }
    )
}

private fun shortSavedProfileLabel(code: String): String = when (RoutingProfile.fromCode(code)) {
    RoutingProfile.MOTO_TWISTY -> "TWISTY"
    RoutingProfile.MOTO_FAST -> "FAST"
    RoutingProfile.OFFROAD_ENDURO -> "OFFROAD"
    RoutingProfile.BICYCLE_TREKKING -> "TRAIL"
    RoutingProfile.SHORTEST -> "SHORT"
    RoutingProfile.CAR_FASTEST -> "CAR+"
    RoutingProfile.CAR_SHORTEST -> "CAR"
}

private fun formatSavedDuration(durationSeconds: Long): String {
    if (durationSeconds <= 0L) return "—"
    val totalMin = (durationSeconds / 60L).coerceAtLeast(1L)
    val h = totalMin / 60L
    val m = totalMin % 60L
    return if (h > 0L) "${h}h ${m}m" else "${m}m"
}

private fun formatSavedDate(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return runCatching {
        SAVED_ROUTE_DATE_FORMATTER.format(
            Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        )
    }.getOrDefault("")
}
