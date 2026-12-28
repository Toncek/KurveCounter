package com.motogeek.telemetry.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.motogeek.telemetry.data.local.CornerEventEntity
import com.motogeek.telemetry.data.local.RideSessionEntity
import com.motogeek.telemetry.data.local.TelemetryTrackPointEntity
import com.motogeek.telemetry.domain.dsp.LeanAngleFilterPolicy
import com.motogeek.telemetry.domain.maintenance.ImportExportManager
import com.motogeek.telemetry.domain.maps.MapVisualTheme
import com.motogeek.telemetry.domain.poi.OfflineMapPoiProvider
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.sync.DriveSyncPhase
import com.motogeek.telemetry.domain.sync.DriveSyncScheduler
import com.motogeek.telemetry.domain.telemetry.RaceChronoTelemetryCsvCodec
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.components.RideSocialCardGenerator
import com.motogeek.telemetry.ui.components.RideTrajectoryHeatmapCanvas
import com.motogeek.telemetry.ui.components.RideTrajectoryMercator
import com.motogeek.telemetry.ui.components.SynchronizedTelemetryChart
import com.motogeek.telemetry.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelemetryHistoryScreen(
    viewModel: MainViewModel,
    initialRideId: Long? = null,
    onBack: (() -> Unit)? = null
) {
    val rides by viewModel.allRides.collectAsState(initial = emptyList())
    val activeBike by viewModel.activeMotorcycle.collectAsState()
    val allBikes by viewModel.allMotorcycles.collectAsState()
    val settings by viewModel.settingsSnapshot.collectAsState()

    var selectedRide by remember { mutableStateOf<RideSessionEntity?>(null) }
    var filterActiveBikeOnly by remember { mutableStateOf(false) }
    var selectedStyle by remember { mutableStateOf("All") }
    var searchQuery by remember { mutableStateOf("") }
    var scrubbedTimestampMs by remember { mutableStateOf<Long?>(null) }
    var cornerDirectionFilter by remember { mutableStateOf("ALL") }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showEditDialog by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val appLang = LocalAppLang.current
    val motoTheme = LocalMotoTheme.current

    // Auto-select initialRideId when rides load
    LaunchedEffect(rides, initialRideId) {
        if (initialRideId != null && selectedRide == null && rides.isNotEmpty()) {
            selectedRide = rides.find { it.rideId == initialRideId }
        }
    }

    // Intercept back button when in detail view
    BackHandler(enabled = selectedRide != null) {
        selectedRide = null
        scrubbedTimestampMs = null
    }

    val importGpxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val targetBikeId = activeBike?.id ?: allBikes.firstOrNull()?.id ?: ""
                val res = viewModel.importExportManager.importGpxFromUri(uri, targetBikeId)
                if (res.isSuccess) {
                    val imported = res.getOrNull()
                    val msg = if (imported != null) {
                        appLang.pick(
                            "Imported GPX: ${imported.name ?: "Ride #${imported.rideId}"}",
                            "GPX importované: ${imported.name ?: "Jazda #${imported.rideId}"}",
                            "นำเข้า GPX แล้ว: ${imported.name ?: "ทริป #${imported.rideId}"}"
                        )
                    } else {
                        appLang.pick("GPX track imported successfully", "GPX stopa úspešne importovaná", "นำเข้าเส้นทาง GPX สำเร็จ")
                    }
                    snackbarHostState.showSnackbar(msg)
                    if (imported != null) {
                        selectedRide = imported
                    }
                } else {
                    snackbarHostState.showSnackbar(
                        appLang.pick(
                            "GPX import failed: ${res.exceptionOrNull()?.message}",
                            "Import GPX zlyhal: ${res.exceptionOrNull()?.message}",
                            "นำเข้า GPX ไม่สำเร็จ: ${res.exceptionOrNull()?.message}"
                        )
                    )
                }
            }
        }
    }

    val saveGpxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/gpx+xml")
    ) { uri: Uri? ->
        val ride = selectedRide
        if (uri != null && ride != null) {
            scope.launch {
                val res = viewModel.importExportManager.exportRideAsGpx(uri, ride.rideId)
                if (res.isSuccess) {
                    snackbarHostState.showSnackbar(
                        appLang.pick("GPX saved successfully", "GPX súbor bol úspešne uložený", "บันทึกไฟล์ GPX สำเร็จ")
                    )
                } else {
                    snackbarHostState.showSnackbar(
                        appLang.pick(
                            "GPX save failed: ${res.exceptionOrNull()?.message}",
                            "Uloženie GPX zlyhalo: ${res.exceptionOrNull()?.message}",
                            "บันทึก GPX ไม่สำเร็จ: ${res.exceptionOrNull()?.message}"
                        )
                    )
                }
            }
        }
    }

    val saveCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri: Uri? ->
        val ride = selectedRide
        if (uri != null && ride != null) {
            scope.launch {
                val res = viewModel.importExportManager.exportRideAsCsv(uri, ride.rideId)
                if (res.isSuccess) {
                    snackbarHostState.showSnackbar(
                        appLang.pick("CSV saved successfully", "CSV súbor bol úspešne uložený", "บันทึกไฟล์ CSV สำเร็จ")
                    )
                } else {
                    snackbarHostState.showSnackbar(
                        appLang.pick(
                            "CSV save failed: ${res.exceptionOrNull()?.message}",
                            "Uloženie CSV zlyhalo: ${res.exceptionOrNull()?.message}",
                            "บันทึก CSV ไม่สำเร็จ: ${res.exceptionOrNull()?.message}"
                        )
                    )
                }
            }
        }
    }

    if (showDeleteConfirm && selectedRide != null) {
        val ride = selectedRide!!
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(tr("Delete Ride", "Vymazať jazdu", "ลบทริป")) },
            text = { Text(tr("Are you sure you want to delete this ride? This cannot be undone.", "Naozaj chcete vymazať túto jazdu? Túto akciu nemožno vrátiť späť.", "คุณแน่ใจหรือไม่ว่าต้องการลบทริปนี้? การดำเนินการนี้ไม่สามารถย้อนกลับได้")) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteRideSession(ride.rideId)
                    showDeleteConfirm = false
                    selectedRide = null
                    scrubbedTimestampMs = null
                }) {
                    Text(tr("Delete", "Vymazať", "ลบ"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(tr("Cancel", "Zrušiť", "ยกเลิก"))
                }
            }
        )
    }

    if (showEditDialog && selectedRide != null) {
        val ride = selectedRide!!
        var editName by remember(ride.rideId) { mutableStateOf(ride.name ?: "") }
        var editNotes by remember(ride.rideId) { mutableStateOf(ride.notes ?: "") }

        AlertDialog(
            onDismissRequest = { showEditDialog = false },
            title = { Text(tr("Edit Ride Details", "Upraviť detail jazdy", "แก้ไขรายละเอียดทริป")) },
            text = {
                Column {
                    OutlinedTextField(
                        value = editName,
                        onValueChange = { editName = it },
                        label = { Text(tr("Ride Name", "Názov jazdy", "ชื่อทริป")) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editNotes,
                        onValueChange = { editNotes = it },
                        label = { Text(tr("Notes", "Poznámky", "บันทึกช่วยจำ")) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.updateRideSessionDetails(
                        ride.rideId,
                        editName.takeIf { it.isNotBlank() },
                        editNotes.takeIf { it.isNotBlank() }
                    )
                    selectedRide = ride.copy(
                        name = editName.takeIf { it.isNotBlank() },
                        notes = editNotes.takeIf { it.isNotBlank() }
                    )
                    showEditDialog = false
                }) {
                    Text(tr("Save", "Uložiť", "บันทึก"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditDialog = false }) {
                    Text(tr("Cancel", "Zrušiť", "ยกเลิก"))
                }
            }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = motoTheme.background,
        topBar = {
            if (selectedRide == null) {
                TopAppBar(
                    title = {
                        Text(
                            text = tr("Ride History", "História jázd", "ประวัติการขับขี่"),
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontSize = 18.sp
                        )
                    },
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("Back", "Späť", "กลับ"), tint = motoTheme.primary)
                            }
                        }
                    },
                    actions = {
                        TextButton(onClick = { viewModel.toggleAppLanguage() }) {
                            Text(
                                text = "${appLang.flagEmoji} ${appLang.shortLabel}",
                                color = motoTheme.secondary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            )
                        }
                        TextButton(
                            onClick = {
                                importGpxLauncher.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "*/*"))
                            }
                        ) {
                            Icon(Icons.Filled.FileUpload, contentDescription = null, tint = motoTheme.primary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(tr("Import GPX", "Import GPX", "นำเข้า GPX"), color = motoTheme.primary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = motoTheme.background)
                )
            } else {
                val ride = selectedRide!!
                TopAppBar(
                    title = {
                        Text(
                            text = ride.name ?: tr("Ride Details", "Detail jazdy", "รายละเอียดทริป"),
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            selectedRide = null
                            scrubbedTimestampMs = null
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("Back", "Späť", "กลับ"), tint = motoTheme.primary)
                        }
                    },
                    actions = {
                        IconButton(onClick = { showEditDialog = true }) {
                            Icon(Icons.Filled.Edit, contentDescription = tr("Edit", "Upraviť", "แก้ไข"), tint = Color.White)
                        }
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(Icons.Filled.Delete, contentDescription = tr("Delete", "Vymazať", "ลบ"), tint = RedlineCrimson)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = motoTheme.background)
                )
            }
        }
    ) { paddingValues ->
        if (selectedRide == null) {
            // LIST VIEW
            val displayedRides = remember(rides, activeBike, filterActiveBikeOnly, selectedStyle, searchQuery) {
                rides.filter { ride ->
                    val matchesBike = if (filterActiveBikeOnly && activeBike != null) {
                        ride.motorcycleId == activeBike!!.id
                    } else true

                    val matchesStyle = if (selectedStyle == "All") true else {
                        ride.ridingStyleBadge.contains(selectedStyle, ignoreCase = true)
                    }

                    val matchesQuery = if (searchQuery.isBlank()) true else {
                        (ride.name?.contains(searchQuery, ignoreCase = true) == true) ||
                        (ride.notes?.contains(searchQuery, ignoreCase = true) == true)
                    }

                    matchesBike && matchesStyle && matchesQuery
                }
            }

            val totalKm = displayedRides.sumOf { it.distanceKm }
            val profileCode = activeBike?.vehicleProfileType
            val peakLean = LeanAngleFilterPolicy.selectPlausibleHistoricalPeak(
                displayedRides.flatMap { listOf(it.maxLeanLeftDeg, it.maxLeanRightDeg) },
                profileCode
            )
            val totalCorners = displayedRides.sumOf { it.totalCornersCount }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 80.dp, top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // KPI Strip
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                        border = BorderStroke(1.dp, motoTheme.border)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SummaryKpiItem(
                                label = tr("RIDES", "JAZDY", "ทริป"),
                                value = "${displayedRides.size}",
                                color = Color.White,
                                modifier = Modifier.weight(1f)
                            )
                            SummaryKpiItem(
                                label = tr("TOTAL DIST", "CELKOVO KM", "ระยะทางรวม"),
                                value = UnitFormatter.formatDistance(totalKm, settings.distanceUnit, decimals = 0),
                                color = motoTheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            SummaryKpiItem(
                                label = tr("PEAK LEAN", "MAX NÁKLON", "เอียงสูงสุด"),
                                value = "${peakLean.roundToInt()}°",
                                color = motoTheme.secondary,
                                modifier = Modifier.weight(1f)
                            )
                            SummaryKpiItem(
                                label = tr("CORNERS", "ZÁKRUTY", "โค้ง"),
                                value = "$totalCorners",
                                color = ApexEmeraldGreen,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Search box
                item {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        placeholder = {
                            Text(
                                tr("Search by ride name or notes…", "Hľadať podľa názvu alebo poznámok…", "ค้นหาตามชื่อทริปหรือบันทึก…"),
                                fontSize = 13.sp,
                                color = Color.Gray
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(18.dp))
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = tr("Clear", "Vymazať", "ล้าง"), tint = Color.Gray, modifier = Modifier.size(16.dp))
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = motoTheme.surface,
                            unfocusedContainerColor = motoTheme.surface,
                            focusedBorderColor = motoTheme.primary,
                            unfocusedBorderColor = motoTheme.border
                        )
                    )
                }

                // Filter chips: Styles and Bikes
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val styles = listOf("All", "Track", "Canyon", "Urban")
                        styles.forEach { style ->
                            val label = when (style) {
                                "All" -> tr("All", "Všetky", "ทั้งหมด")
                                "Track" -> tr("Track", "Okruh", "สนามแข่ง")
                                "Canyon" -> tr("Canyon", "Priesmyk", "โค้งเขา")
                                "Urban" -> tr("Urban", "Mesto", "ในเมือง")
                                else -> style
                            }
                            FilterChip(
                                selected = selectedStyle == style,
                                onClick = { selectedStyle = style },
                                label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = motoTheme.primary.copy(alpha = 0.2f),
                                    selectedLabelColor = motoTheme.primary
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    borderColor = if (selectedStyle == style) motoTheme.primary else motoTheme.border,
                                    selectedBorderColor = motoTheme.primary,
                                    enabled = true,
                                    selected = selectedStyle == style
                                )
                            )
                        }

                        if (activeBike != null) {
                            FilterChip(
                                selected = filterActiveBikeOnly,
                                onClick = { filterActiveBikeOnly = !filterActiveBikeOnly },
                                label = {
                                    Text(
                                        if (filterActiveBikeOnly) activeBike!!.displayName else tr("All Bikes", "Všetky motorky", "รถทุกคัน"),
                                        fontSize = 11.sp
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = motoTheme.secondary.copy(alpha = 0.2f),
                                    selectedLabelColor = motoTheme.secondary
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    borderColor = if (filterActiveBikeOnly) motoTheme.secondary else motoTheme.border,
                                    selectedBorderColor = motoTheme.secondary,
                                    enabled = true,
                                    selected = filterActiveBikeOnly
                                )
                            )
                        }
                    }
                }

                // Empty state or ride cards
                if (displayedRides.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 24.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                            border = BorderStroke(1.dp, motoTheme.border)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    Icons.Default.Route,
                                    contentDescription = null,
                                    tint = Color.Gray,
                                    modifier = Modifier.size(48.dp)
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    tr("No rides found", "Nenašli sa žiadne jazdy", "ไม่พบบันทึกการขับขี่"),
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    tr(
                                        "Record telemetry in Live Cockpit or import a .GPX track.",
                                        "Nahrajte telemetriu v Kokpite alebo importujte .GPX stopu.",
                                        "บันทึกข้อมูลในหน้าจอขับขี่หรือนำเข้าไฟล์ .GPX"
                                    ),
                                    color = Color.Gray,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                Button(
                                    onClick = {
                                        importGpxLauncher.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "*/*"))
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = motoTheme.primary,
                                        contentColor = motoTheme.onPrimary
                                    ),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(Icons.Filled.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(tr("Import GPX File", "Importovať GPX súbor", "นำเข้าไฟล์ GPX"), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                } else {
                    items(displayedRides, key = { it.rideId }) { ride ->
                        val sdf = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()) }
                        val dateStr = remember(ride.startTimeEpochMs) { sdf.format(Date(ride.startTimeEpochMs)) }
                        val bikeName = remember(ride.motorcycleId, allBikes, appLang) {
                            allBikes.find { it.id == ride.motorcycleId }?.displayName ?: appLang.pick("Motorcycle", "Motocykel", "รถจักรยานยนต์")
                        }
                        val durationSeconds = remember(ride.startTimeEpochMs, ride.endTimeEpochMs) {
                            ((ride.endTimeEpochMs - ride.startTimeEpochMs) / 1000).coerceAtLeast(0L)
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedRide = ride },
                            shape = RoundedCornerShape(10.dp),
                            colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                            border = BorderStroke(1.dp, motoTheme.border)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                // Title row
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = ride.name?.ifBlank { dateStr } ?: dateStr,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            fontSize = 15.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "$bikeName • $dateStr",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.Gray,
                                            fontSize = 11.sp
                                        )
                                    }

                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = motoTheme.primary.copy(alpha = 0.15f),
                                        border = BorderStroke(1.dp, motoTheme.primary.copy(alpha = 0.4f))
                                    ) {
                                        Text(
                                            text = ride.ridingStyleBadge,
                                            color = motoTheme.primary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                // Metrics grid
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    RideMetricMini(
                                        label = tr("DIST", "VZDIAL", "ระยะทาง"),
                                        value = UnitFormatter.formatDistance(ride.distanceKm, settings.distanceUnit, decimals = 1),
                                        modifier = Modifier.weight(0.85f)
                                    )
                                    RideMetricMini(
                                        label = tr("TIME", "ČAS", "เวลา"),
                                        value = formatRideDuration(durationSeconds),
                                        modifier = Modifier.weight(0.85f)
                                    )
                                    RideMetricMini(
                                        label = tr("AVG/MAX", "PR/MAX", "เฉลี่ย/สูงสุด"),
                                        value = "${UnitFormatter.convertSpeedFromKmh(ride.avgSpeedKmh, settings.speedUnit).toInt()}/${UnitFormatter.convertSpeedFromKmh(ride.maxSpeedKmh, settings.speedUnit).toInt()} ${settings.speedUnit.label}",
                                        modifier = Modifier.weight(1.1f)
                                    )
                                    RideMetricMini(
                                        label = tr("MAX LEAN", "NÁKLON", "เอียงสูงสุด"),
                                        value = LeanAngleFilterPolicy.formatPeakPair(ride.maxLeanLeftDeg, ride.maxLeanRightDeg),
                                        highlightColor = motoTheme.secondary,
                                        modifier = Modifier.weight(1.2f)
                                    )
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    RideMetricMini(
                                        label = tr("CORNERS", "ZÁKRUTY", "โค้ง"),
                                        value = "${ride.totalCornersCount}",
                                        modifier = Modifier.weight(0.85f)
                                    )
                                    RideMetricMini(
                                        label = tr("SCORE", "SKÓRE", "คะแนน"),
                                        value = "${ride.avgCornerScore.toInt()}",
                                        highlightColor = ApexEmeraldGreen,
                                        modifier = Modifier.weight(0.85f)
                                    )
                                    RideMetricMini(
                                        label = tr("ELEVATION", "PREVÝŠENIE", "ความสูง"),
                                        value = "+${UnitFormatter.formatAltitude(ride.elevationGainMeters, settings.altitudeUnit)}",
                                        modifier = Modifier.weight(1.1f)
                                    )
                                    RideMetricMini(
                                        label = tr("LAT G", "BOČNÉ G", "แรง G ข้าง"),
                                        value = String.format(Locale.US, "%.2fg", ride.maxLateralG),
                                        modifier = Modifier.weight(1.2f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // DETAIL VIEW
            val ride = selectedRide!!
            val trackPoints by viewModel.getTelemetryTrackPointsForRide(ride.rideId).collectAsState(initial = emptyList())
            val cornerEvents by viewModel.getCornerEventsForRide(ride.rideId).collectAsState(initial = emptyList())

            val displayedCornerEvents = remember(cornerEvents, cornerDirectionFilter) {
                when (cornerDirectionFilter) {
                    "LEFT" -> cornerEvents.filter { it.direction.contains("Left", ignoreCase = true) }
                    "RIGHT" -> cornerEvents.filter { it.direction.contains("Right", ignoreCase = true) }
                    else -> cornerEvents
                }
            }

            val durationSeconds = remember(ride.startTimeEpochMs, ride.endTimeEpochMs) {
                ((ride.endTimeEpochMs - ride.startTimeEpochMs) / 1000).coerceAtLeast(0L)
            }
            val bikeDisplayName = remember(ride.motorcycleId, allBikes, appLang) {
                allBikes.find { it.id == ride.motorcycleId }?.displayName ?: appLang.pick("Motorcycle", "Motocykel", "รถจักรยานยนต์")
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 48.dp, top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Action Strip
                if (trackPoints.isEmpty() && ride.distanceKm > 0.1) {
                    item {
                        val syncStatus by DriveSyncScheduler.status.collectAsState()
                        val syncLabel = when (syncStatus.phase) {
                            DriveSyncPhase.SYNCING -> appLang.pick("Syncing track on Wi-Fi...", "Synchronizujem trasu cez Wi-Fi...", "กำลังซิงค์เส้นทางผ่าน Wi-Fi...")
                            DriveSyncPhase.WAITING -> appLang.pick("Waiting for Wi-Fi...", "Čakám na Wi-Fi...", "กำลังรอ Wi-Fi...")
                            DriveSyncPhase.NEEDS_PERMISSION -> appLang.pick("Drive sign-in needed", "Vyžaduje sa prihlásenie na Drive", "ต้องลงชื่อเข้าใช้ Drive")
                            else -> appLang.pick("Track points not synced locally yet", "Body trasy ešte nie sú stiahnuté lokálne", "ยังไม่ได้ซิงค์จุดพิกัดเส้นทางในเครื่อง")
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = TftSurfaceDark,
                            border = BorderStroke(1.dp, TelemetryIceCyan.copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = syncLabel,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                TextButton(
                                    onClick = { DriveSyncScheduler.enqueueWifiFullSync(context, force = true) }
                                ) {
                                    Text(
                                        text = appLang.pick("Sync Track (Wi-Fi)", "Sync trasy (Wi-Fi)", "ซิงค์เส้นทาง (Wi-Fi)"),
                                        color = TelemetryIceCyan,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                        border = BorderStroke(1.dp, motoTheme.border)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = tr("EXPORT & SHARE", "EXPORT A ZDIEĽANIE", "ส่งออกและแชร์"),
                                color = Color(0xFF6B7A99),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 1.sp,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { saveGpxLauncher.launch("ride_${ride.rideId}.gpx") },
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, motoTheme.border),
                                    modifier = Modifier.weight(1f).height(34.dp),
                                    contentPadding = PaddingValues(horizontal = 4.dp)
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, tint = ApexEmeraldGreen, modifier = Modifier.size(13.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(tr("Save GPX", "Uložiť GPX", "บันทึก GPX"), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }

                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val res = viewModel.importExportManager.shareRideGpx(ride.rideId)
                                            if (res.isFailure) {
                                                snackbarHostState.showSnackbar(
                                                    appLang.pick("GPX share failed: ${res.exceptionOrNull()?.message}", "Zdieľanie GPX zlyhalo: ${res.exceptionOrNull()?.message}", "แชร์ GPX ไม่สำเร็จ: ${res.exceptionOrNull()?.message}")
                                                )
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, motoTheme.border),
                                    modifier = Modifier.weight(1f).height(34.dp),
                                    contentPadding = PaddingValues(horizontal = 4.dp)
                                ) {
                                    Icon(Icons.Default.ShareLocation, contentDescription = null, tint = ApexEmeraldGreen, modifier = Modifier.size(13.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(tr("Share GPX", "Zdieľať GPX", "แชร์ GPX"), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }

                                OutlinedButton(
                                    onClick = { saveCsvLauncher.launch("ride_${ride.rideId}.csv") },
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, motoTheme.border),
                                    modifier = Modifier.weight(1f).height(34.dp),
                                    contentPadding = PaddingValues(horizontal = 4.dp)
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, tint = motoTheme.primary, modifier = Modifier.size(13.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(tr("Save CSV", "Uložiť CSV", "บันทึก CSV"), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val res = viewModel.importExportManager.shareRideGoProCsv(ride.rideId)
                                            if (res.isFailure) {
                                                snackbarHostState.showSnackbar(
                                                    appLang.pick("CSV share failed: ${res.exceptionOrNull()?.message}", "Zdieľanie CSV zlyhalo: ${res.exceptionOrNull()?.message}", "แชร์ CSV ไม่สำเร็จ: ${res.exceptionOrNull()?.message}")
                                                )
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, motoTheme.border),
                                    modifier = Modifier.weight(1f).height(34.dp),
                                    contentPadding = PaddingValues(horizontal = 4.dp)
                                ) {
                                    Icon(Icons.Default.Videocam, contentDescription = null, tint = motoTheme.primary, modifier = Modifier.size(13.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(tr("Share CSV", "Zdieľať CSV", "แชร์ CSV"), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }

                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            try {
                                                val bikeName = allBikes.find { it.id == ride.motorcycleId }?.displayName
                                                val shareFile = withContext(Dispatchers.IO) {
                                                    val csvContent = RaceChronoTelemetryCsvCodec.encodeRideToCsv(
                                                        ride = ride,
                                                        trackPoints = trackPoints,
                                                        bikeName = bikeName
                                                    )
                                                    val fileName = RaceChronoTelemetryCsvCodec.buildExportFileName(
                                                        ride = ride,
                                                        bikeName = bikeName,
                                                        extension = "csv"
                                                    )
                                                    RaceChronoTelemetryCsvCodec.writeRideCsvAtomically(
                                                        dir = context.cacheDir,
                                                        fileName = fileName,
                                                        csvContent = csvContent
                                                    )
                                                }
                                                val uri = FileProvider.getUriForFile(
                                                    context,
                                                    "${context.packageName}.fileprovider",
                                                    shareFile
                                                )
                                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/csv"
                                                    putExtra(Intent.EXTRA_STREAM, uri)
                                                    putExtra(
                                                        Intent.EXTRA_SUBJECT,
                                                        appLang.pick(
                                                            "Ride CSV (PC) - ${ride.name ?: "Ride #${ride.rideId}"}",
                                                            "Jazda CSV (PC) - ${ride.name ?: "Jazda #${ride.rideId}"}",
                                                            "ไฟล์ CSV (PC) - ${ride.name ?: "ทริป #${ride.rideId}"}"
                                                        )
                                                    )
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                context.startActivity(
                                                    Intent.createChooser(
                                                        shareIntent,
                                                        appLang.pick(
                                                            "Export CSV (PC)",
                                                            "Export CSV (PC)",
                                                            "ส่งออก CSV (PC)"
                                                        )
                                                    )
                                                )
                                            } catch (e: Exception) {
                                                snackbarHostState.showSnackbar(
                                                    appLang.pick(
                                                        "PC CSV export failed: ${e.message}",
                                                        "Export CSV (PC) zlyhal: ${e.message}",
                                                        "ส่งออก CSV (PC) ไม่สำเร็จ: ${e.message}"
                                                    )
                                                )
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, motoTheme.border),
                                    modifier = Modifier.weight(1f).height(34.dp),
                                    contentPadding = PaddingValues(horizontal = 4.dp)
                                ) {
                                    Icon(Icons.Default.TableChart, contentDescription = null, tint = motoTheme.primary, modifier = Modifier.size(13.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = tr("Export CSV (PC)", "Export CSV (PC)", "ส่งออก CSV (PC)"),
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Button(
                                    onClick = {
                                        scope.launch {
                                            try {
                                                val file = RideSocialCardGenerator.generateAndSaveCard(context, ride, trackPoints, bikeDisplayName, appLang)
                                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "image/png"
                                                    putExtra(Intent.EXTRA_STREAM, uri)
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                context.startActivity(Intent.createChooser(shareIntent, appLang.pick("Share Ride Card", "Zdieľať kartu jazdy", "แชร์การ์ดทริป")))
                                            } catch (e: Exception) {
                                                snackbarHostState.showSnackbar(
                                                    appLang.pick("Card generation failed: ${e.message}", "Vytvorenie karty zlyhalo: ${e.message}", "สร้างการ์ดไม่สำเร็จ: ${e.message}")
                                                )
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = motoTheme.primary,
                                        contentColor = motoTheme.onPrimary
                                    ),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.weight(1f).height(34.dp),
                                    contentPadding = PaddingValues(horizontal = 4.dp)
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(13.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(tr("Social Card", "Karta jazdy", "การ์ดแชร์"), fontWeight = FontWeight.Bold, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                }

                // Notes (if any)
                if (!ride.notes.isNullOrBlank()) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                            border = BorderStroke(1.dp, motoTheme.border)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = tr("NOTES", "POZNÁMKY", "บันทึกช่วยจำ"),
                                    color = Color.Gray,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = ride.notes,
                                    color = Color.White,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }

                // Trajectory Heatmap
                item {
                    val localTileUrlTemplate by produceState<String?>(initialValue = null, ride.rideId) {
                        value = withContext(Dispatchers.IO) {
                            runCatching {
                                viewModel.offlineMapManager.resolveActiveMapsforgeTileUrl(
                                    theme = MapVisualTheme.NIGHT,
                                    colorPresetCode = "DARK_NIGHT"
                                )
                            }.getOrNull()
                        }
                    }

                    val validStartPt = remember(trackPoints) {
                        trackPoints.firstOrNull { p ->
                            p.latitude.isFinite() && p.longitude.isFinite() &&
                                !(abs(p.latitude) < 1e-6 && abs(p.longitude) < 1e-6)
                        }
                    }
                    val validEndPt = remember(trackPoints) {
                        trackPoints.lastOrNull { p ->
                            p.latitude.isFinite() && p.longitude.isFinite() &&
                                !(abs(p.latitude) < 1e-6 && abs(p.longitude) < 1e-6)
                        }
                    }

                    var offlineStartLabel by remember(ride.rideId) { mutableStateOf<String?>(null) }
                    var offlineFinishLabel by remember(ride.rideId) { mutableStateOf<String?>(null) }

                    LaunchedEffect(ride.rideId, validStartPt?.latitude, validStartPt?.longitude, validEndPt?.latitude, validEndPt?.longitude) {
                        val poiProvider = viewModel.offlineMapManager.offlinePoiProvider
                        if (validStartPt != null) {
                            offlineStartLabel = resolveOfflinePoiWithin2Km(
                                provider = poiProvider,
                                lat = validStartPt.latitude,
                                lon = validStartPt.longitude
                            )
                        }
                        if (validEndPt != null) {
                            offlineFinishLabel = resolveOfflinePoiWithin2Km(
                                provider = poiProvider,
                                lat = validEndPt.latitude,
                                lon = validEndPt.longitude
                            )
                        }
                    }

                    Column {
                        Text(
                            tr("Trajectory Heatmap", "Tepelná mapa trajektórie", "แผนที่ความร้อนเส้นทาง"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        RideTrajectoryHeatmapCanvas(
                            trackPoints = trackPoints,
                            cornerEvents = displayedCornerEvents,
                            selectedTimestampMs = scrubbedTimestampMs,
                            onPointSelected = { scrubbedTimestampMs = it },
                            startPlaceLabel = offlineStartLabel,
                            finishPlaceLabel = offlineFinishLabel,
                            localTileUrlTemplate = localTileUrlTemplate,
                            offlinePoiProvider = viewModel.offlineMapManager.offlinePoiProvider,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Synchronized Telemetry Chart
                item {
                    Column {
                        Text(
                            tr("Telemetry Analytics", "Analýza telemetrie", "การวิเคราะห์ข้อมูลขับขี่"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        SynchronizedTelemetryChart(
                            trackPoints = trackPoints,
                            onScrub = { timestamp -> scrubbedTimestampMs = timestamp },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Full Telemetry Cards Grid
                item {
                    Text(
                        tr("Ride Performance Metrics", "Výkonnostné metriky jazdy", "ค่าสมรรถนะการขับขี่"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                        border = BorderStroke(1.dp, motoTheme.border)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                DetailMetricTile(
                                    label = tr("SPEED (AVG / MAX)", "RÝCHLOSŤ (PR / MAX)", "ความเร็ว (เฉลี่ย / สูงสุด)"),
                                    value = "${UnitFormatter.convertSpeedFromKmh(ride.avgSpeedKmh, settings.speedUnit).toInt()} / ${UnitFormatter.convertSpeedFromKmh(ride.maxSpeedKmh, settings.speedUnit).toInt()} ${settings.speedUnit.label}",
                                    color = Color.White,
                                    modifier = Modifier.weight(1.2f)
                                )
                                DetailMetricTile(
                                    label = tr("DURATION", "TRVANIE", "ระยะเวลา"),
                                    value = formatRideDuration(durationSeconds),
                                    color = Color.White,
                                    modifier = Modifier.weight(0.85f)
                                )
                                DetailMetricTile(
                                    label = tr("ELEVATION GAIN", "PREVÝŠENIE", "ความสูงสะสม"),
                                    value = "+${UnitFormatter.formatAltitude(ride.elevationGainMeters, settings.altitudeUnit)}",
                                    color = motoTheme.secondary,
                                    modifier = Modifier.weight(0.95f)
                                )
                            }

                            HorizontalDivider(color = motoTheme.border, thickness = 0.5.dp)

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                DetailMetricTile(
                                    label = tr("LATERAL G", "BOČNÉ PREŤAŽENIE", "แรง G ข้าง"),
                                    value = String.format(Locale.US, "%.2fg", ride.maxLateralG),
                                    color = motoTheme.primary,
                                    modifier = Modifier.weight(1f)
                                )
                                DetailMetricTile(
                                    label = tr("BRAKING G", "BRZDNÉ PREŤAŽENIE", "แรงเบรก G"),
                                    value = String.format(Locale.US, "%.2fg", ride.maxBrakingG),
                                    color = RedlineCrimson,
                                    modifier = Modifier.weight(1f)
                                )
                                DetailMetricTile(
                                    label = tr("ACCEL G", "ZRÝCHLENIE", "แรงเร่ง G"),
                                    value = String.format(Locale.US, "%.2fg", ride.maxAccelG),
                                    color = ApexEmeraldGreen,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            HorizontalDivider(color = motoTheme.border, thickness = 0.5.dp)

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                DetailMetricTile(
                                    label = tr("TURN-IN RATE", "RÝCHLOSŤ KLOPENIA", "อัตราพลิกรถ"),
                                    value = String.format(Locale.US, "%.1f°/s", ride.maxTurnInRateDegPerSec),
                                    color = motoTheme.secondary,
                                    modifier = Modifier.weight(1f)
                                )
                                DetailMetricTile(
                                    label = tr("TRAIL BRAKING", "TRAIL BRAKING", "เทรลเบรก"),
                                    value = "${ride.trailBrakingScorePct.toInt()}%",
                                    color = WarningGold,
                                    modifier = Modifier.weight(1f)
                                )
                                DetailMetricTile(
                                    label = tr("CORNER SCORE", "SKÓRE ZÁKRUT", "คะแนนเข้าโค้ง"),
                                    value = "${ride.avgCornerScore.toInt()}",
                                    color = ApexEmeraldGreen,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            HorizontalDivider(color = motoTheme.border, thickness = 0.5.dp)

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                DetailMetricTile(
                                    label = tr("GPS SAMPLES", "VZORKY GPS", "จุด GPS"),
                                    value = "${trackPoints.size}",
                                    color = Color.LightGray,
                                    modifier = Modifier.weight(0.9f)
                                )
                                DetailMetricTile(
                                    label = tr("TOTAL CORNERS", "CELKOVO ZÁKRUT", "จำนวนโค้ง"),
                                    value = "${ride.totalCornersCount} (${ride.leftCornersCount}L / ${ride.rightCornersCount}R)",
                                    color = Color.White,
                                    modifier = Modifier.weight(1.2f)
                                )
                                DetailMetricTile(
                                    label = tr("STYLE BADGE", "ŠTÝL JAZDY", "สไตล์การขี่"),
                                    value = ride.ridingStyleBadge,
                                    color = motoTheme.primary,
                                    modifier = Modifier.weight(0.9f)
                                )
                            }
                        }
                    }
                }

                // Top Corners Podium
                item {
                    Text(tr("Top Corners Podium", "Pódium najlepších zákrut", "อันดับโค้งยอดเยี่ยม"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
                    Spacer(modifier = Modifier.height(8.dp))

                    if (cornerEvents.isNotEmpty()) {
                        val topCorners = cornerEvents.sortedWith(
                            compareByDescending<CornerEventEntity> { it.cornerScore }
                                .thenByDescending { it.apexLeanDeg }
                        ).take(3)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            if (topCorners.size > 1) {
                                PodiumCard(
                                    corner = topCorners[1],
                                    rank = 2,
                                    color = Color(0xFFC0C0C0),
                                    height = 120.dp,
                                    onClick = { scrubbedTimestampMs = topCorners[1].timestampMs }
                                )
                            }
                            if (topCorners.isNotEmpty()) {
                                PodiumCard(
                                    corner = topCorners[0],
                                    rank = 1,
                                    color = Color(0xFFFFD700),
                                    height = 140.dp,
                                    onClick = { scrubbedTimestampMs = topCorners[0].timestampMs }
                                )
                            }
                            if (topCorners.size > 2) {
                                PodiumCard(
                                    corner = topCorners[2],
                                    rank = 3,
                                    color = Color(0xFFCD7F32),
                                    height = 100.dp,
                                    onClick = { scrubbedTimestampMs = topCorners[2].timestampMs }
                                )
                            }
                        }
                    } else {
                        Text(tr("No corner data recorded for this ride.", "Pre túto jazdu neboli zaznamenané žiadne zákruty.", "ไม่มีข้อมูลโค้งที่บันทึกไว้สำหรับทริปนี้"), style = MaterialTheme.typography.bodyMedium, color = Color.Gray)
                    }
                }

                // Corner Inspector with Left/Right filter & Scrub
                item {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                tr("Corner Inspector (Tap to scrub)", "Inšpektor zákrut (kliknutím preskúmať)", "ตรวจสอบโค้ง (แตะเพื่อเลื่อนดู)"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                val leftCount = cornerEvents.count { it.direction.contains("Left", ignoreCase = true) }
                                val rightCount = cornerEvents.count { it.direction.contains("Right", ignoreCase = true) }

                                FilterChip(
                                    selected = cornerDirectionFilter == "ALL",
                                    onClick = { cornerDirectionFilter = "ALL" },
                                    label = { Text(tr("All (${cornerEvents.size})", "Všetky (${cornerEvents.size})", "ทั้งหมด (${cornerEvents.size})"), fontSize = 10.sp) },
                                    modifier = Modifier.height(28.dp)
                                )
                                FilterChip(
                                    selected = cornerDirectionFilter == "LEFT",
                                    onClick = { cornerDirectionFilter = "LEFT" },
                                    label = { Text(tr("Left ($leftCount)", "Ľavé ($leftCount)", "ซ้าย ($leftCount)"), fontSize = 10.sp) },
                                    modifier = Modifier.height(28.dp)
                                )
                                FilterChip(
                                    selected = cornerDirectionFilter == "RIGHT",
                                    onClick = { cornerDirectionFilter = "RIGHT" },
                                    label = { Text(tr("Right ($rightCount)", "Pravé ($rightCount)", "ขวา ($rightCount)"), fontSize = 10.sp) },
                                    modifier = Modifier.height(28.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        if (displayedCornerEvents.isNotEmpty()) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(vertical = 4.dp)
                            ) {
                                items(displayedCornerEvents, key = { it.cornerId }) { corner ->
                                    val isSelected = scrubbedTimestampMs == corner.timestampMs
                                    Card(
                                        modifier = Modifier
                                            .width(130.dp)
                                            .clickable { scrubbedTimestampMs = corner.timestampMs },
                                        shape = RoundedCornerShape(8.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (isSelected) motoTheme.primary.copy(alpha = 0.2f) else motoTheme.surface
                                        ),
                                        border = BorderStroke(
                                            1.dp,
                                            if (isSelected) motoTheme.primary else motoTheme.border
                                        )
                                    ) {
                                        Column(modifier = Modifier.padding(8.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    "T${corner.sequenceNumber}",
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White,
                                                    fontSize = 12.sp
                                                )
                                                Text(
                                                    corner.direction.take(1).uppercase(),
                                                    color = if (corner.direction.contains("Left", ignoreCase = true)) motoTheme.secondary else WarningGold,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 12.sp
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                "${String.format(Locale.US, "%.1f", corner.apexLeanDeg)}° ${tr("lean", "náklon", "เอียง")}",
                                                color = Color.LightGray,
                                                fontSize = 11.sp
                                            )
                                            Text(
                                                UnitFormatter.formatSpeed(corner.entrySpeedKmh, settings.speedUnit),
                                                color = Color.Gray,
                                                fontSize = 10.sp
                                            )
                                            Text(
                                                "${tr("Score", "Skóre", "คะแนน")}: ${corner.cornerScore.toInt()}",
                                                color = ApexEmeraldGreen,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Text(
                                tr("No corners in this filter.", "Žiadne zákruty v tomto filtri.", "ไม่มีโค้งในตัวกรองนี้"),
                                color = Color.Gray,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                // Asymmetry Analyzer
                item {
                    Text(tr("Asymmetry Analyzer", "Analyzátor asymetrie", "วิเคราะห์ความสมดุลซ้าย/ขวา"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
                    Spacer(modifier = Modifier.height(8.dp))

                    val leftCorners = cornerEvents.filter { it.direction.contains("Left", ignoreCase = true) }
                    val rightCorners = cornerEvents.filter { it.direction.contains("Right", ignoreCase = true) }

                    val avgLeftSpeed = if (leftCorners.isNotEmpty()) leftCorners.map { it.entrySpeedKmh }.average() else 0.0
                    val avgRightSpeed = if (rightCorners.isNotEmpty()) rightCorners.map { it.entrySpeedKmh }.average() else 0.0

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                        border = BorderStroke(1.dp, motoTheme.border)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.Start
                                ) {
                                    Text(tr("LEFT", "VĽAVO", "ซ้าย"), fontWeight = FontWeight.Bold, color = motoTheme.secondary, maxLines = 1, softWrap = false)
                                    AutoFitSingleLineText(
                                        text = "${tr("Avg Entry", "Priem. nájazd", "ความเร็วเข้าโค้งเฉลี่ย")}: ${String.format(Locale.US, "%.1f", UnitFormatter.convertSpeedFromKmh(avgLeftSpeed, settings.speedUnit))} ${settings.speedUnit.label}",
                                        color = Color.LightGray,
                                        maxFontSize = 12.sp,
                                        minFontSize = 9.sp,
                                        fontWeight = FontWeight.Normal
                                    )
                                    AutoFitSingleLineText(
                                        text = "${tr("Max Lean", "Max náklon", "เอียงสูงสุด")}: ${String.format(Locale.US, "%.1f", ride.maxLeanLeftDeg)}°",
                                        color = Color.White,
                                        maxFontSize = 12.sp,
                                        minFontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.End
                                ) {
                                    Text(tr("RIGHT", "VPRAVO", "ขวา"), fontWeight = FontWeight.Bold, color = WarningGold, maxLines = 1, softWrap = false)
                                    AutoFitSingleLineText(
                                        text = "${tr("Avg Entry", "Priem. nájazd", "ความเร็วเข้าโค้งเฉลี่ย")}: ${String.format(Locale.US, "%.1f", UnitFormatter.convertSpeedFromKmh(avgRightSpeed, settings.speedUnit))} ${settings.speedUnit.label}",
                                        color = Color.LightGray,
                                        maxFontSize = 12.sp,
                                        minFontSize = 9.sp,
                                        fontWeight = FontWeight.Normal,
                                        textAlign = TextAlign.End
                                    )
                                    AutoFitSingleLineText(
                                        text = "${tr("Max Lean", "Max náklon", "เอียงสูงสุด")}: ${String.format(Locale.US, "%.1f", ride.maxLeanRightDeg)}°",
                                        color = Color.White,
                                        maxFontSize = 12.sp,
                                        minFontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = TextAlign.End
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            // Tire Cross-Section Canvas
                            Canvas(modifier = Modifier.fillMaxWidth().height(150.dp)) {
                                val width = size.width
                                val height = size.height
                                val radius = height * 0.9f
                                val center = Offset(width / 2, height)

                                // Base Tire
                                drawArc(
                                    color = Color.DarkGray,
                                    startAngle = 180f,
                                    sweepAngle = 180f,
                                    useCenter = false,
                                    topLeft = Offset(center.x - radius, center.y - radius),
                                    size = Size(radius * 2, radius * 2),
                                    style = Stroke(width = 40f, cap = StrokeCap.Round)
                                )

                                // Used Tire (Left)
                                val leftSweep = (ride.maxLeanLeftDeg.toFloat() / 60f).coerceIn(0f, 1f) * 90f
                                drawArc(
                                    color = motoTheme.secondary,
                                    startAngle = 270f - leftSweep,
                                    sweepAngle = leftSweep,
                                    useCenter = false,
                                    topLeft = Offset(center.x - radius, center.y - radius),
                                    size = Size(radius * 2, radius * 2),
                                    style = Stroke(width = 40f)
                                )

                                // Used Tire (Right)
                                val rightSweep = (ride.maxLeanRightDeg.toFloat() / 60f).coerceIn(0f, 1f) * 90f
                                drawArc(
                                    color = WarningGold,
                                    startAngle = 270f,
                                    sweepAngle = rightSweep,
                                    useCenter = false,
                                    topLeft = Offset(center.x - radius, center.y - radius),
                                    size = Size(radius * 2, radius * 2),
                                    style = Stroke(width = 40f)
                                )

                                // Center line
                                drawLine(
                                    color = Color.White,
                                    start = Offset(center.x, center.y - radius - 20f),
                                    end = Offset(center.x, center.y - radius + 20f),
                                    strokeWidth = 2f
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                tr("Tire Utilization (Estimated from Lean Angle)", "Využitie pneumatiky (odhad z náklonu)", "การใช้หน้ายาง (ประมาณจากองศาเอียง)"),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.Gray,
                                modifier = Modifier.align(Alignment.CenterHorizontally)
                            )
                            Text(
                                "${tr("Chicken Strips", "Nevyužitý okraj", "ขอบยางที่เหลือ")}: ${tr("L", "Ľ", "ซ้าย")}: ${String.format(Locale.US, "%.1f", 100f - (ride.maxLeanLeftDeg.toFloat() / 60f).coerceIn(0f, 1f) * 100f)}% | ${tr("R", "P", "ขวา")}: ${String.format(Locale.US, "%.1f", 100f - (ride.maxLeanRightDeg.toFloat() / 60f).coerceIn(0f, 1f) * 100f)}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.LightGray,
                                modifier = Modifier.align(Alignment.CenterHorizontally)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryKpiItem(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = Color.Gray,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        AutoFitSingleLineText(
            text = value,
            color = color,
            maxFontSize = 16.sp,
            minFontSize = 10.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun RideMetricMini(
    label: String,
    value: String,
    highlightColor: Color = Color.White,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = Color.Gray,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        AutoFitSingleLineText(
            text = value,
            color = highlightColor,
            maxFontSize = 11.sp,
            minFontSize = 8.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun DetailMetricTile(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = Color.Gray,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        AutoFitSingleLineText(
            text = value,
            color = color,
            maxFontSize = 13.sp,
            minFontSize = 9.5.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun AutoFitSingleLineText(
    text: String,
    color: Color,
    maxFontSize: androidx.compose.ui.unit.TextUnit,
    minFontSize: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight = FontWeight.Normal,
    fontFamily: FontFamily? = null,
    textAlign: TextAlign? = null,
    modifier: Modifier = Modifier
) {
    var fontSize by remember(text, maxFontSize) { mutableStateOf(maxFontSize) }
    var readyToDraw by remember(text, maxFontSize) { mutableStateOf(false) }

    Text(
        text = text,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        textAlign = textAlign,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { result ->
            if (result.didOverflowWidth && fontSize.value > minFontSize.value) {
                fontSize = (fontSize.value - 0.8f).coerceAtLeast(minFontSize.value).sp
            } else {
                readyToDraw = true
            }
        },
        modifier = modifier
    )
}

private suspend fun resolveOfflinePoiWithin2Km(
    provider: OfflineMapPoiProvider,
    lat: Double,
    lon: Double
): String? = withContext(Dispatchers.IO) {
    runCatching {
        val nearest = provider.searchNearby(
            category = null,
            query = null,
            centerLat = lat,
            centerLon = lon,
            radiusMeters = 2_000,
            limit = 12
        ).mapNotNull { poi ->
            val name = poi.formattedBilingualName().ifBlank { poi.name }.trim()
            if (name.isEmpty()) return@mapNotNull null
            val distM = GeoUtils.distanceMeters(lat, lon, poi.latitude, poi.longitude)
            if (distM <= 2_000.0) name to distM else null
        }.minByOrNull { it.second } ?: return@runCatching null

        RideTrajectoryMercator.formatStartFinishPlace(
            poiName = nearest.first,
            distanceM = nearest.second,
            fallbackLat = lat,
            fallbackLon = lon
        )
    }.getOrNull()
}

@Composable
fun PodiumCard(
    corner: CornerEventEntity,
    rank: Int,
    color: Color,
    height: Dp,
    onClick: () -> Unit = {}
) {
    Card(
        modifier = Modifier
            .width(100.dp)
            .height(height)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.2f)),
        border = BorderStroke(2.dp, color)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("#$rank", fontWeight = FontWeight.Bold, color = color, style = MaterialTheme.typography.titleLarge)
            Spacer(modifier = Modifier.height(4.dp))
            Text("T${corner.sequenceNumber} (${corner.direction.take(1)})", style = MaterialTheme.typography.bodySmall, color = Color.White)
            Text("${tr("Score", "Skóre", "คะแนน")}: ${corner.cornerScore.toInt()}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = Color.White)
            Text("${String.format(Locale.US, "%.1f", corner.apexLeanDeg)}°", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
        }
    }
}

private fun formatRideDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "${h}h ${m}m" else "${m}m ${s}s"
}
