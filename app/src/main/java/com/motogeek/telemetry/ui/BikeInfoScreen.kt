package com.motogeek.telemetry.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.motogeek.telemetry.R
import com.motogeek.telemetry.data.local.MotorcycleEntity
import com.motogeek.telemetry.data.local.VehicleProfileType
import com.motogeek.telemetry.domain.maintenance.ImportPreviewPlan
import com.motogeek.telemetry.domain.maintenance.ImportSourceFormat
import com.motogeek.telemetry.domain.maintenance.MotorcycleBackupDto
import com.motogeek.telemetry.domain.maintenance.MotorcycleTemplateCatalog
import com.motogeek.telemetry.domain.maintenance.RestoreMode
import com.motogeek.telemetry.domain.maintenance.TechnicalSpecsDto
import com.motogeek.telemetry.domain.maintenance.localizeTorqueName
import com.motogeek.telemetry.domain.routing.MotorbikeType
import com.motogeek.telemetry.domain.toSafeDouble
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.components.ActiveBikeDropdownCard
import com.motogeek.telemetry.ui.components.GuidedImportDialog
import com.motogeek.telemetry.ui.components.SegmentedDigitalText
import com.motogeek.telemetry.ui.theme.*
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val BIKE_CATEGORY_CHIPS = listOf(
    "Adventure" to MotoThemeType.ADVENTURE,
    "Enduro" to MotoThemeType.ENDURO,
    "Street" to MotoThemeType.STREET,
    "Sport" to MotoThemeType.SPORT,
    "Touring" to MotoThemeType.TOURING,
    "Cruiser" to MotoThemeType.CRUISER,
    "Scooter" to MotoThemeType.SCOOTER,
    "Universal" to MotoThemeType.UNIVERSAL
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BikeInfoScreen(viewModel: MainViewModel, navController: NavController) {
    val activeBike by viewModel.activeMotorcycle.collectAsState()
    val allBikes by viewModel.allMotorcycles.collectAsState()
    val settings by viewModel.settingsSnapshot.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val appLang = LocalAppLang.current
    val motoTheme = LocalMotoTheme.current

    var pendingGuidedPlan by remember { mutableStateOf<ImportPreviewPlan?>(null) }
    var isImportingGuidedPlan by remember { mutableStateOf(false) }

    val jsonFileImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val res = viewModel.importExportManager.analyzeJsonFile(uri)
                if (res.isSuccess) {
                    pendingGuidedPlan = res.getOrNull()
                } else {
                    snackbarHostState.showSnackbar(
                        appLang.pick(
                            "Failed to analyze JSON file: ${res.exceptionOrNull()?.message}",
                            "Chyba analýzy JSON súboru: ${res.exceptionOrNull()?.message}",
                            "วิเคราะห์ไฟล์ JSON ไม่สำเร็จ: ${res.exceptionOrNull()?.message}"
                        )
                    )
                }
            }
        }
    }

    var name by remember(activeBike) { mutableStateOf(activeBike?.name ?: "") }
    var type by remember(activeBike) { mutableStateOf(activeBike?.type ?: "") }
    var make by remember(activeBike) { mutableStateOf(activeBike?.make ?: "") }
    var model by remember(activeBike) { mutableStateOf(activeBike?.model ?: "") }
    var yearText by remember(activeBike) { mutableStateOf(activeBike?.year?.takeIf { it > 0 }?.toString() ?: "") }
    var ccText by remember(activeBike) { mutableStateOf(activeBike?.engineDisplacementCc?.takeIf { it > 0 }?.toString() ?: "") }
    var startDateIso by remember(activeBike) { mutableStateOf(activeBike?.startDateIso ?: "") }
    var baseOdoText by remember(activeBike) {
        mutableStateOf(
            activeBike?.baseOdometerKm?.let { odo ->
                if (odo == odo.toLong().toDouble()) odo.toLong().toString() else odo.toString()
            } ?: ""
        )
    }
    var buyingPriceText by remember(activeBike) {
        mutableStateOf(
            activeBike?.buyingPrice?.takeIf { it > 0.0 }?.let { price ->
                if (price == price.toLong().toDouble()) price.toLong().toString() else price.toString()
            } ?: ""
        )
    }
    var currencySymbol by remember(activeBike) { mutableStateOf(activeBike?.currencySymbol?.ifBlank { "€" } ?: "€") }
    var vehicleProfileType by remember(activeBike) { mutableStateOf(activeBike?.resolvedProfileType() ?: VehicleProfileType.MOTO_ROAD) }
    var tankCapacityText by remember(activeBike) {
        mutableStateOf(activeBike?.tankCapacityLiters?.let { it.toString() } ?: "")
    }

    val hasUnfinishedDraft by viewModel.hasUnfinishedTutorialDraft.collectAsState()

    val draftResolvedTheme = remember(type, make, model, name, vehicleProfileType) {
        BikeTypeThemeResolver.resolveFromBikeMetadata(
            type = type,
            make = make,
            model = model,
            name = name,
            vehicleProfileType = vehicleProfileType.code
        )
    }
    val overrideThemeType = remember(settings.appBikeThemeOverride) {
        MotoThemeType.fromCode(settings.appBikeThemeOverride)
    }
    val effectivePreviewTheme = overrideThemeType ?: draftResolvedTheme
    val previewPalette = remember(effectivePreviewTheme) {
        MotoThemePalette.forType(effectivePreviewTheme)
    }

    var showPasteDialog by remember { mutableStateOf(false) }
    var pasteJsonText by remember { mutableStateOf("") }
    var pendingTemplate by remember { mutableStateOf<Pair<String, MotorcycleBackupDto>?>(null) }

    var showAddTorqueDialog by remember { mutableStateOf(false) }
    var showEditSpecsDialog by remember { mutableStateOf(false) }
    var showDeleteBikeConfirm by remember { mutableStateOf(false) }
    var showCalibrateOdoDialog by remember { mutableStateOf(false) }
    var calibrateOdoInput by remember(activeBike) {
        mutableStateOf(
            activeBike?.totalOdometerKm?.let { odo ->
                if (odo == odo.toLong().toDouble()) odo.toLong().toString() else odo.toString()
            } ?: ""
        )
    }
    var useBarUnits by remember { mutableStateOf(false) }
    var torqueSearchQuery by remember { mutableStateOf("") }

    // Parse technical specs & bolt torques
    val json = remember { Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true } }
    val specs = remember(activeBike?.technicalSpecsJson) {
        try {
            if (!activeBike?.technicalSpecsJson.isNullOrBlank() && activeBike?.technicalSpecsJson != "{}") {
                json.decodeFromString<TechnicalSpecsDto>(activeBike!!.technicalSpecsJson)
            } else TechnicalSpecsDto()
        } catch (_: Exception) {
            TechnicalSpecsDto()
        }
    }

    // Consolidated torque map (all 11 named fields + torquesNm + boltTorquesNm)
    val allTorques = remember(specs) {
        specs.toConsolidatedTorqueMap()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = tr("Bike Profile", "Profil", "ข้อมูลรถ"),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (!navController.popBackStack()) {
                            navController.navigate("home")
                        }
                    }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = tr("Back", "Späť", "กลับ"),
                            tint = motoTheme.primary
                        )
                    }
                },
                actions = {
                    TextButton(
                        onClick = { viewModel.toggleAppLanguage() },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "${appLang.flagEmoji} ${appLang.shortLabel}",
                            color = motoTheme.secondary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                    }
                    TextButton(
                        onClick = { viewModel.startNewBikeTutorial() },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = tr("+ NEW", "+ NOVÁ", "+ เพิ่มรถ"),
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }
                    Button(
                        onClick = {
                            activeBike?.let { bike ->
                                scope.launch {
                                    val updated = bike.copy(
                                        name = name.trim().ifBlank { "$make $model".trim() },
                                        type = type.trim(),
                                        make = make.trim(),
                                        model = model.trim(),
                                        year = yearText.trim().toIntOrNull()?.takeIf { it > 0 } ?: 0,
                                        engineDisplacementCc = ccText.trim().toIntOrNull()?.takeIf { it > 0 } ?: 0,
                                        startDateIso = startDateIso.trim(),
                                        baseOdometerKm = baseOdoText.toSafeDouble(0.0),
                                        buyingPrice = buyingPriceText.toSafeDouble(0.0),
                                        currencySymbol = currencySymbol.trim().ifBlank { "€" },
                                        vehicleProfileType = vehicleProfileType.code,
                                        tankCapacityLiters = tankCapacityText.trim().takeIf { it.isNotBlank() }?.toSafeDouble(0.0)?.takeIf { it > 0.0 }
                                    )
                                    viewModel.repository.updateMotorcycle(updated)
                                    viewModel.repository.logActivity(
                                        bike.id,
                                        "SYSTEM",
                                        "Profile Updated",
                                        "Saved changes for ${updated.displayName}"
                                    )
                                    snackbarHostState.showSnackbar(
                                        appLang.pick(
                                            "Motorcycle profile saved successfully!",
                                            "Profil motorky bol úspešne uložený!",
                                            "บันทึกข้อมูลรถเรียบร้อยแล้ว!"
                                        )
                                    )
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = motoTheme.primary,
                            contentColor = motoTheme.onPrimary
                        ),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        Text(tr("SAVE", "ULOŽIŤ", "บันทึก"), fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = motoTheme.background)
            )
        },
        containerColor = motoTheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Spacer(modifier = Modifier.height(2.dp))

            // Active Bike Dropdown Header
            ActiveBikeDropdownCard(
                activeBike = activeBike,
                allBikes = allBikes,
                onBikeSelected = { id -> viewModel.selectActiveMotorcycle(id) },
                onAddNewBike = { viewModel.startNewBikeTutorial() },
                onSyncOdometer = { newKm -> viewModel.updateActiveBikeOdometer(newKm) },
                showOdometer = true
            )

            if (hasUnfinishedDraft) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = CardDefaults.cardColors(containerColor = motoTheme.surfaceElevated),
                    border = BorderStroke(1.dp, motoTheme.primary)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr("Resume unfinished bike setup", "Dokončiť rozpracované nastavenie", "ตั้งค่ารถที่ค้างไว้ต่อ"),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = tr("Your draft is autosaved.", "Váš návrh je automaticky uložený.", "บันทึกแบบร่างอัตโนมัติแล้ว"),
                                color = Color.Gray,
                                fontSize = 11.sp
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(
                                onClick = { viewModel.discardTutorial(deletePersistedBike = true) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(tr("Discard", "Zahodiť", "ละทิ้ง"), color = RedlineCrimson, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            Button(
                                onClick = { viewModel.resumeNewBikeTutorial() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = motoTheme.primary,
                                    contentColor = motoTheme.onPrimary
                                ),
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(tr("Resume", "Pokračovať", "ทำต่อ"), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Live Active Bike Theme Preview Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = previewPalette.surface),
                border = BorderStroke(1.5.dp, previewPalette.primary.copy(alpha = 0.75f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Palette,
                                contentDescription = null,
                                tint = previewPalette.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = tr("ACTIVE BIKE THEME", "AKTÍVNA TÉMA MOTORKY", "ธีมของรถที่ใช้งาน"),
                                color = previewPalette.primary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 0.9.sp
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = previewPalette.primary.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, previewPalette.primary.copy(alpha = 0.6f))
                        ) {
                            Text(
                                text = if (overrideThemeType != null) {
                                    tr("OVERRIDE", "MANUÁLNE", "กำหนดเอง")
                                } else {
                                    tr("AUTO", "AUTO", "อัตโนมัติ")
                                },
                                color = previewPalette.primary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = effectivePreviewTheme.label(appLang),
                                color = previewPalette.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = appLang.pick(
                                    effectivePreviewTheme.taglineEn,
                                    effectivePreviewTheme.taglineSk,
                                    effectivePreviewTheme.taglineEn
                                ),
                                color = previewPalette.textMuted,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                            if (overrideThemeType != null) {
                                Text(
                                    text = tr(
                                        "Detected from bike: ${draftResolvedTheme.label(appLang)}",
                                        "Detekovaná podľa motorky: ${draftResolvedTheme.label(appLang)}",
                                        "ตรวจพบจากข้อมูลรถ: ${draftResolvedTheme.label(appLang)}"
                                    ),
                                    color = previewPalette.secondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(previewPalette.primary, previewPalette.secondary, previewPalette.tertiary).forEach { swatchColor ->
                                Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .background(swatchColor, CircleShape)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (overrideThemeType != null) {
                            OutlinedButton(
                                onClick = { viewModel.updateSettings { it.appBikeThemeOverride = "AUTO" } },
                                border = BorderStroke(1.dp, previewPalette.primary),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = tr("Use Bike Auto", "Použiť Auto", "ใช้อัตโนมัติ"),
                                    color = previewPalette.primary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { navController.navigate("settings") },
                            border = BorderStroke(1.dp, previewPalette.border),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = tr("App Theme Settings", "Nastavenie témy", "ตั้งค่าธีมแอป"),
                                color = previewPalette.secondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Current Odometer & Calibration Banner
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                border = BorderStroke(1.dp, motoTheme.border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = tr("CURRENT TOTAL ODOMETER", "AKTUÁLNE CELKOVÉ KILOMETRE", "เลขไมล์รวมปัจจุบัน"),
                            color = motoTheme.primary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        SegmentedDigitalText(
                            text = String.format(Locale.US, "%,d", activeBike?.totalOdometerKm?.toInt() ?: 0),
                            unit = "KM",
                            color = motoTheme.secondary,
                            fontSize = 22.sp
                        )
                        Text(
                            text = tr(
                                "Base: ${activeBike?.baseOdometerKm?.toInt() ?: 0} km • Tracked: ${activeBike?.accumulatedTrackedKm?.toInt() ?: 0} km • Offset: ${activeBike?.manualAdjustmentOffsetKm?.toInt() ?: 0} km",
                                "Základ: ${activeBike?.baseOdometerKm?.toInt() ?: 0} km • Zaznamenané: ${activeBike?.accumulatedTrackedKm?.toInt() ?: 0} km • Korekcia: ${activeBike?.manualAdjustmentOffsetKm?.toInt() ?: 0} km",
                                "ตั้งต้น: ${activeBike?.baseOdometerKm?.toInt() ?: 0} km • บันทึก: ${activeBike?.accumulatedTrackedKm?.toInt() ?: 0} km • ชดเชย: ${activeBike?.manualAdjustmentOffsetKm?.toInt() ?: 0} km"
                            ),
                            color = Color.Gray,
                            fontSize = 10.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            activeBike?.let { bike ->
                                calibrateOdoInput = if (bike.totalOdometerKm == bike.totalOdometerKm.toLong().toDouble()) {
                                    bike.totalOdometerKm.toLong().toString()
                                } else {
                                    bike.totalOdometerKm.toString()
                                }
                                showCalibrateOdoDialog = true
                            }
                        },
                        enabled = activeBike != null,
                        colors = ButtonDefaults.buttonColors(containerColor = motoTheme.surfaceElevated),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, motoTheme.accentBorder)
                    ) {
                        Text(tr("CALIBRATE", "KALIBROVAŤ", "ปรับเทียบ"), color = motoTheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // General Bike Details Form Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                border = BorderStroke(1.dp, motoTheme.border)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = tr("MOTORCYCLE SPECIFICATIONS", "ŠPECIFIKÁCIE MOTOCYKLA", "ข้อมูลจำเพาะของรถ"),
                        color = motoTheme.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 1.sp
                    )

                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(tr("Display Name / Nickname", "Zobrazovaný názov / Prezývka", "ชื่อแสดง / ชื่อเล่น"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = motoTheme.primary,
                            unfocusedBorderColor = motoTheme.border,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = make,
                            onValueChange = { make = it },
                            label = { Text(tr("Make (e.g., Yamaha)", "Značka (napr. Yamaha)", "ยี่ห้อ (เช่น Yamaha)"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = motoTheme.primary,
                                unfocusedBorderColor = motoTheme.border,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = model,
                            onValueChange = { model = it },
                            label = { Text(tr("Model (e.g., MT-09)", "Model (napr. MT-09)", "รุ่น (เช่น MT-09)"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = motoTheme.primary,
                                unfocusedBorderColor = motoTheme.border,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = yearText,
                            onValueChange = { yearText = it },
                            label = { Text(tr("Year", "Rok", "ปี"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = motoTheme.primary,
                                unfocusedBorderColor = motoTheme.border,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = ccText,
                            onValueChange = { ccText = it },
                            label = { Text(tr("Engine (cc)", "Objem (cm³)", "ความจุ (cc)"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = motoTheme.primary,
                                unfocusedBorderColor = motoTheme.border,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = type,
                            onValueChange = { type = it },
                            label = { Text(tr("Category", "Kategória", "ประเภท"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = motoTheme.primary,
                                unfocusedBorderColor = motoTheme.border,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = baseOdoText,
                            onValueChange = { baseOdoText = it },
                            label = { Text(tr("Start Odo (km)", "Počiatočný stav km", "ไมล์เริ่มต้น (km)"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = motoTheme.primary,
                                unfocusedBorderColor = motoTheme.border,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // 1-Tap Category Chips (updates Category `type` & live Bike Theme preview)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = tr("1-Tap Category & Cockpit Theme", "Kategória jedným klepnutím", "เลือกประเภทและธีมด้วยการแตะครั้งเดียว"),
                            color = motoTheme.textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BIKE_CATEGORY_CHIPS.forEach { (chipLabel, chipThemeType) ->
                                val chipPalette = MotoThemePalette.forType(chipThemeType)
                                val isSelected = draftResolvedTheme == chipThemeType
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { type = chipLabel },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .background(chipPalette.primary, CircleShape)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = chipLabel,
                                            fontSize = 11.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = motoTheme.surfaceElevated,
                                        labelColor = motoTheme.textPrimary,
                                        selectedContainerColor = chipPalette.primary.copy(alpha = 0.22f),
                                        selectedLabelColor = chipPalette.primary
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = isSelected,
                                        borderColor = motoTheme.border,
                                        selectedBorderColor = chipPalette.primary
                                    )
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = buyingPriceText,
                            onValueChange = { buyingPriceText = it },
                            label = { Text(tr("Purchase Price", "Kúpna cena", "ราคาซื้อ"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = motoTheme.primary,
                                unfocusedBorderColor = motoTheme.border,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = currencySymbol,
                            onValueChange = { currencySymbol = it },
                            label = { Text(tr("Currency", "Mena", "สกุลเงิน"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = motoTheme.primary,
                                unfocusedBorderColor = motoTheme.border,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Vehicle Profile Type & Tank Capacity
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        VehicleProfileType.entries.forEach { prof ->
                            val label = when (prof) {
                                VehicleProfileType.MOTO_ROAD -> trRes(R.string.profile_moto_road)
                                VehicleProfileType.MOTO_OFFROAD -> trRes(R.string.profile_moto_offroad)
                                VehicleProfileType.CAR -> trRes(R.string.profile_car)
                            }
                            FilterChip(
                                selected = vehicleProfileType == prof,
                                onClick = { vehicleProfileType = prof },
                                label = { Text(label, fontSize = 10.sp) }
                            )
                        }
                    }

                    if (vehicleProfileType != VehicleProfileType.CAR) {
                        val parsedMotoTypes = remember(settings.selectedMotoTypesJson) {
                            MotorbikeType.parseCodeSet(
                                TelemetryPreferences.parseSelectedMotoTypes(settings.selectedMotoTypesJson)
                            )
                        }
                        val activeMotoTypes = parsedMotoTypes.ifEmpty {
                            MotorbikeType.defaultSetForVehicle(vehicleProfileType.code, type)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = trRes(R.string.nav_bike_types_title),
                                color = Color(0xFF9EAEC8),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                MotorbikeType.entries.forEach { motoType ->
                                    val selected = motoType in activeMotoTypes
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            val next = if (selected) {
                                                if (activeMotoTypes.size > 1) activeMotoTypes - motoType else activeMotoTypes
                                            } else {
                                                activeMotoTypes + motoType
                                            }
                                            if (next != activeMotoTypes) {
                                                viewModel.updateSettings {
                                                    it.setSelectedMotoTypes(next.map { t -> t.code }.toSet())
                                                }
                                            }
                                        },
                                        label = {
                                            val motoTypeLabel = when (motoType) {
                                                MotorbikeType.ROAD_SPORT -> tr("Road / Sport", "Cestná / Šport", "ถนน / สปอร์ต")
                                                MotorbikeType.TOURING -> tr("Touring", "Turistická", "ทัวริ่ง")
                                                MotorbikeType.ADVENTURE -> tr("Adventure", "Adventure", "แอดเวนเจอร์")
                                                MotorbikeType.ENDURO -> tr("OffRoad", "OffRoad", "ออฟโรด")
                                                MotorbikeType.SCOOTER_URBAN -> tr("Scooter / Urban", "Skúter / Mesto", "สกู๊ตเตอร์ / ในเมือง")
                                            }
                                            Text(motoTypeLabel, fontSize = 10.sp)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = tankCapacityText,
                        onValueChange = { tankCapacityText = it },
                        label = { Text(trRes(R.string.label_tank_capacity)) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = motoTheme.primary,
                            unfocusedBorderColor = motoTheme.border,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Factory Specs & Bolt Torques Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                border = BorderStroke(1.dp, motoTheme.border)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tr("FACTORY SPECS & BOLT TORQUES", "TOVÁRENSKÉ ÚDAJE A MOMENTY", "สเปคโรงงานและแรงขันน็อต"),
                            color = motoTheme.primary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 1.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Row {
                            TextButton(
                                onClick = { useBarUnits = !useBarUnits },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = if (useBarUnits) tr("UNIT: BAR", "JEDN: BAR", "หน่วย: BAR") else tr("UNIT: PSI", "JEDN: PSI", "หน่วย: PSI"),
                                    color = motoTheme.secondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            TextButton(
                                onClick = { showEditSpecsDialog = true },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = tr("EDIT SPECS", "UPRAVIŤ", "แก้ไขสเปค"),
                                    color = motoTheme.success,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            TextButton(
                                onClick = { showAddTorqueDialog = true },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = tr("+ TORQUE", "+ MOMENT", "+ แรงขัน"),
                                    color = motoTheme.primary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    val frontPressureStr = specs.frontTirePressurePsi?.let { frontPsi ->
                        if (useBarUnits) String.format(Locale.US, "%.2f BAR", frontPsi / 14.5038) else "${frontPsi.toInt()} PSI"
                    } ?: "—"
                    val rearPressureStr = specs.rearTirePressurePsi?.let { rearPsi ->
                        if (useBarUnits) String.format(Locale.US, "%.2f BAR", rearPsi / 14.5038) else "${rearPsi.toInt()} PSI"
                    } ?: "—"

                    // Key Fluid & Tire Pressure Chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SpecPill(tr("Oil Cap", "Objem oleja", "น้ำมันเครื่อง"), specs.oilCapacityLiters?.let { "$it L" } ?: "—", motoTheme.secondary, Modifier.weight(1f))
                        SpecPill(tr("Front Tire", "Predná pneu", "ลมยางหน้า"), frontPressureStr, motoTheme.success, Modifier.weight(1f))
                        SpecPill(tr("Rear Tire", "Zadná pneu", "ลมยางหลัง"), rearPressureStr, motoTheme.success, Modifier.weight(1f))
                        SpecPill(tr("Chain Slack", "Vôľa reťaze", "ระยะหย่อนโซ่"), specs.chainSlackMm?.trim()?.ifBlank { null } ?: "—", motoTheme.warning, Modifier.weight(1f))
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SpecPill(tr("Oil Grade", "Typ oleja", "เบอร์น้ำมัน"), specs.oilViscosityAndSpec.trim().ifBlank { "—" }.take(10), motoTheme.secondary, Modifier.weight(1f))
                        SpecPill(tr("Coolant", "Chladiaca", "น้ำยาหล่อเย็น"), specs.coolantCapacityLiters?.let { "$it L" } ?: "—", motoTheme.secondary, Modifier.weight(1f))
                        SpecPill(tr("Brake Fluid", "Brzdovka", "น้ำมันเบรก"), specs.brakeFluidType.trim().ifBlank { "—" }, motoTheme.warning, Modifier.weight(1f))
                        SpecPill(tr("Spark Plug", "Sviečka", "หัวเทียน"), specs.sparkPlugModel.trim().ifBlank { "—" }.take(10), motoTheme.primary, Modifier.weight(1f))
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = torqueSearchQuery,
                        onValueChange = { torqueSearchQuery = it },
                        placeholder = {
                            Text(
                                tr("Search bolt or nut torque (Nm)...", "Hľadať moment skrutky / matice (Nm)...", "ค้นหาค่าแรงขันน็อต (Nm)..."),
                                color = Color.Gray,
                                fontSize = 12.sp
                            )
                        },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(18.dp)) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = motoTheme.primary,
                            unfocusedBorderColor = motoTheme.border,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    val filteredTorques = allTorques.filter {
                        it.key.contains(torqueSearchQuery, ignoreCase = true) ||
                            localizeTorqueName(it.key, appLang.code).contains(torqueSearchQuery, ignoreCase = true)
                    }

                    if (filteredTorques.isEmpty()) {
                        Text(
                            text = tr(
                                "No bolt torques found. Tap '+ TORQUE' to add one.",
                                "Nenašli sa žiadne uťahovacie momenty. Ťuknite na '+ MOMENT' pre pridanie.",
                                "ไม่พบค่าแรงขันน็อต แตะ '+ แรงขัน' เพื่อเพิ่ม"
                            ),
                            color = Color.Gray,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    } else {
                        filteredTorques.forEach { (boltName, torqueNm) ->
                            val isCustomBolt = specs.boltTorquesNm?.containsKey(boltName) == true
                            val localizedBoltName = localizeTorqueName(boltName, appLang.code)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 5.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = localizedBoltName,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "${torqueNm.toInt()} Nm",
                                        color = motoTheme.primary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    if (isCustomBolt && activeBike != null) {
                                        IconButton(
                                            onClick = {
                                                scope.launch {
                                                    val updatedTorques = (specs.boltTorquesNm ?: emptyMap()).toMutableMap().apply {
                                                        remove(boltName)
                                                    }
                                                    val updatedSpecs = specs.copy(boltTorquesNm = updatedTorques)
                                                    val updatedBike = activeBike!!.copy(technicalSpecsJson = json.encodeToString(updatedSpecs))
                                                    viewModel.repository.updateMotorcycle(updatedBike)
                                                    snackbarHostState.showSnackbar(
                                                        appLang.pick(
                                                            "Removed custom torque: $localizedBoltName",
                                                            "Odstránený vlastný moment: $localizedBoltName",
                                                            "ลบค่าแรงขันที่กำหนดเองแล้ว: $localizedBoltName"
                                                        )
                                                    )
                                                }
                                            },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Close,
                                                contentDescription = tr("Delete torque", "Odstrániť moment", "ลบค่าแรงขัน"),
                                                tint = Color.Gray,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(color = motoTheme.border.copy(alpha = 0.4f), thickness = 0.5.dp)
                        }
                    }
                }
            }

            // AI Service Manual Prompt Generator
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                border = BorderStroke(1.dp, motoTheme.border)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tr("AI SERVICE MANUAL EXTRACTOR", "AI EXTRAKTOR SERVISNÉHO MANUÁLU", "ดึงข้อมูลคู่มือซ่อมด้วย AI"),
                            color = motoTheme.primary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 1.sp
                        )
                        Icon(Icons.Default.Psychology, contentDescription = null, tint = motoTheme.primary)
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    val bikeTailoredEn = activeBike?.let { " tailored for ${it.year} ${it.make} ${it.model}" } ?: ""
                    val bikeTailoredSk = activeBike?.let { " prispôsobený pre ${it.year} ${it.make} ${it.model}" } ?: ""
                    val bikeTailoredTh = activeBike?.let { " สำหรับรุ่น ${it.year} ${it.make} ${it.model}" } ?: ""
                    Text(
                        text = tr(
                            "Feed your motorcycle's PDF service manual or workshop book into ChatGPT, Claude, or Gemini using our Master Mechanic prompt$bikeTailoredEn. Copy the resulting JSON and paste it into KurveCounter to auto-populate all service schedules and bolt torques!",
                            "Nahrajte PDF servisný manuál alebo dielenskú príručku do ChatGPT, Claude alebo Gemini s naším Master Mechanic promptom$bikeTailoredSk. Skopírujte výsledný JSON a vložte ho do KurveCounter na automatické vyplnenie servisných intervalov a momentov!",
                            "นำคู่มือซ่อม PDF ของรถคุณไปใส่ใน ChatGPT, Claude หรือ Gemini พร้อมคำสั่ง Master Mechanic$bikeTailoredTh แล้วคัดลอก JSON ที่ได้มาวางใน KurveCounter เพื่อดึงตารางซ่อมบำรุงและค่าแรงขันน็อตอัตโนมัติ!"
                        ),
                        color = Color.LightGray,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = motoTheme.secondary.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, motoTheme.secondary.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = null,
                                tint = motoTheme.secondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = trRes(R.string.lang_prompt_language_badge, appLang.displayName),
                                color = motoTheme.secondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Button(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val prompt = viewModel.importExportManager.buildAiServiceManualPrompt(
                                bike = activeBike,
                                langCode = appLang.code
                            )
                            clipboard.setPrimaryClip(ClipData.newPlainText("AI Mechanic Prompt", prompt))
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    appLang.pick(
                                        en = "AI Master Mechanic Prompt copied to clipboard!",
                                        sk = "AI prompt skopírovaný do schránky!",
                                        th = "คัดลอกคำสั่ง AI Master Mechanic แล้ว!"
                                    )
                                )
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = motoTheme.surfaceElevated),
                        border = BorderStroke(1.dp, motoTheme.primary),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, tint = motoTheme.primary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = tr("Copy AI Master Mechanic Prompt", "Kopírovať AI Master Mechanic Prompt", "คัดลอกคำสั่ง AI ช่างผู้เชี่ยวชาญ"),
                            color = motoTheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Paste JSON from Clipboard Button
                    OutlinedButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clipItem = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
                            if (!clipItem.isNullOrBlank()) {
                                pasteJsonText = clipItem
                            }
                            showPasteDialog = true
                        },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, motoTheme.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, tint = motoTheme.success, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = tr("Paste AI JSON / Clipboard Import", "Vložiť AI JSON zo schránky", "วาง AI JSON จากคลิปบอร์ด"),
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Import JSON File (MyBikes / Backup / AI)
                    OutlinedButton(
                        onClick = { jsonFileImportLauncher.launch(arrayOf("application/json", "text/*", "*/*")) },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, motoTheme.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.FileOpen, contentDescription = null, tint = motoTheme.secondary, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = tr("Import JSON File (MyBikes / Backup / AI)", "Importovať JSON súbor (MyBikes / Záloha / AI)", "นำเข้าไฟล์ JSON (MyBikes / สำรอง / AI)"),
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Built-In Factory Motorcycle Templates
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
                border = BorderStroke(1.dp, motoTheme.border)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = tr("BUILT-IN MOTORCYCLE TEMPLATES", "VSTAVANÉ ŠABLÓNY MOTOCYKLOV", "เทมเพลตรถจักรยานยนต์ในตัว"),
                        color = motoTheme.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    val universalLabel = tr("Universal Motorcycle", "Univerzálny motocykel", "รถจักรยานยนต์ทั่วไป")
                    TemplateTile(
                        title = universalLabel,
                        subtitle = tr("Standard 5000 km intervals, 4-stroke", "Štandardné intervaly 5000 km, 4-takt", "ระยะซ่อมมาตรฐาน 5,000 กม., เครื่องยนต์ 4 จังหวะ"),
                        onApply = { pendingTemplate = universalLabel to MotorcycleTemplateCatalog.universal }
                    )
                    TemplateTile(
                        title = "Yamaha MT-09 / Tracer 9",
                        subtitle = tr("CP3 890cc • 10,000 km service • Factory torques", "CP3 890 cm³ • servis 10 000 km • Továrenské momenty", "CP3 890cc • เช็กระยะ 10,000 กม. • ค่าแรงขันโรงงาน"),
                        onApply = { pendingTemplate = "Yamaha MT-09" to MotorcycleTemplateCatalog.mt09 }
                    )
                    TemplateTile(
                        title = "Honda CB650R / CBR650R",
                        subtitle = tr("Inline-4 649cc • 12,000 km service intervals", "Radový 4-valec 649 cm³ • intervaly 12 000 km", "4 สูบเรียง 649cc • เช็กระยะทุก 12,000 กม."),
                        onApply = { pendingTemplate = "Honda CB650R" to MotorcycleTemplateCatalog.cb650r }
                    )
                    TemplateTile(
                        title = "BMW R1250GS Boxer",
                        subtitle = tr("1254cc ShiftCam • Cardan shaft & valve checks", "1254 cm³ ShiftCam • Kardan a kontrola ventilov", "1254cc ShiftCam • ขับเพลาและเช็กวาล์ว"),
                        onApply = { pendingTemplate = "BMW R1250GS" to MotorcycleTemplateCatalog.r1250gs }
                    )
                    TemplateTile(
                        title = "KTM 890 Duke / Adventure",
                        subtitle = tr("889cc Parallel-Twin • 15,000 km intervals & torques", "889 cm³ dvojvalec • intervaly 15 000 km a momenty", "2 สูบเรียง 889cc • เช็กระยะ 15,000 กม. และค่าแรงขัน"),
                        onApply = { pendingTemplate = "KTM 890 Duke" to MotorcycleTemplateCatalog.ktm890 }
                    )
                    TemplateTile(
                        title = "Kawasaki Z900",
                        subtitle = tr("948cc Inline-4 • 12,000 km intervals & torques", "948 cm³ radový 4-valec • intervaly 12 000 km a momenty", "4 สูบเรียง 948cc • เช็กระยะ 12,000 กม. และค่าแรงขัน"),
                        onApply = { pendingTemplate = "Kawasaki Z900" to MotorcycleTemplateCatalog.z900 }
                    )
                    TemplateTile(
                        title = tr("OffRoad (Rally)", "OffRoad (Rally)", "ออฟโรด (แรลลี่)"),
                        subtitle = tr("Dual-Sport 690cc • OffRoad GPS azimuth corner filter", "OffRoad 690 cm³ • OffRoad GPS azimutový filter zákrut", "Dual-Sport 690cc • ตัวกรองโค้ง OffRoad GPS"),
                        onApply = { pendingTemplate = "OffRoad" to MotorcycleTemplateCatalog.offroadEnduro }
                    )
                    TemplateTile(
                        title = tr("Universal Car / Automobile", "Univerzálny osobný automobil", "รถยนต์ทั่วไป"),
                        subtitle = tr("Car profile (Lateral G, Timing Belt, Geometry, STK/EK)", "Auto profil (Bočné G, Rozvody, Geometria, STK/EK)", "โปรไฟล์รถยนต์ (แรง G ด้านข้าง, ไทม์มิ่ง, ศูนย์ล้อ, ตรวจสภาพ)"),
                        onApply = { pendingTemplate = "Passenger Car" to MotorcycleTemplateCatalog.carUniversal }
                    )
                }
            }

            if (activeBike != null) {
                OutlinedButton(
                    onClick = { showDeleteBikeConfirm = true },
                    border = BorderStroke(1.dp, RedlineCrimson),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = RedlineCrimson, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = tr("Delete Motorcycle (${activeBike?.displayName})", "Vymazať motorku (${activeBike?.displayName})", "ลบรถจักรยานยนต์ (${activeBike?.displayName})"),
                        color = RedlineCrimson,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(30.dp))
        }
    }

    if (showCalibrateOdoDialog && activeBike != null) {
        val parsedKm = calibrateOdoInput.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
        AlertDialog(
            onDismissRequest = { showCalibrateOdoDialog = false },
            containerColor = motoTheme.surface,
            title = {
                Text(
                    text = tr("Calibrate Odometer", "Kalibrovať počítadlo km", "ปรับเทียบเลขไมล์"),
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column {
                    Text(
                        text = tr(
                            "Enter the current dashboard odometer reading for ${activeBike?.displayName}:",
                            "Zadajte aktuálny stav počítadla km z prístrojovej dosky pre ${activeBike?.displayName}:",
                            "กรอกเลขไมล์ปัจจุบันจากหน้าปัดของ ${activeBike?.displayName}:"
                        ),
                        color = Color.LightGray,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = calibrateOdoInput,
                        onValueChange = { calibrateOdoInput = it },
                        label = { Text(tr("Dashboard Odometer (km)", "Stav počítadla (km)", "เลขไมล์หน้าปัด (km)")) },
                        isError = calibrateOdoInput.isNotBlank() && parsedKm == null,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = motoTheme.primary,
                            unfocusedBorderColor = motoTheme.border,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (parsedKm != null) {
                            viewModel.updateActiveBikeOdometer(parsedKm)
                            showCalibrateOdoDialog = false
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    appLang.pick(
                                        "Odometer calibrated to ${parsedKm.toInt()} km",
                                        "Počítadlo nakalibrované na ${parsedKm.toInt()} km",
                                        "ปรับเทียบเลขไมล์เป็น ${parsedKm.toInt()} km แล้ว"
                                    )
                                )
                            }
                        }
                    },
                    enabled = parsedKm != null,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = motoTheme.primary,
                        contentColor = motoTheme.onPrimary
                    )
                ) {
                    Text(tr("Calibrate", "Kalibrovať", "ปรับเทียบ"), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCalibrateOdoDialog = false }) {
                    Text(tr("Cancel", "Zrušiť", "ยกเลิก"), color = Color.Gray)
                }
            }
        )
    }

    pendingTemplate?.let { (label, templateDto) ->
        AlertDialog(
            onDismissRequest = { pendingTemplate = null },
            containerColor = motoTheme.surface,
            title = { Text(tr("Apply $label Template?", "Použiť šablónu $label?", "ใช้เทมเพลต $label หรือไม่?"), color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = if (activeBike != null) {
                        tr(
                            "Choose whether to apply $label factory specs & schedule to your active motorcycle (${activeBike?.displayName}) or add it as a new motorcycle in your garage.",
                            "Vyberte, či chcete použiť továrenské údaje a servisný plán šablóny $label pre aktívnu motorku (${activeBike?.displayName}), alebo ju pridať ako novú motorku do garáže.",
                            "เลือกว่าจะนำสเปคโรงงานและตารางซ่อมของ $label ไปใช้กับรถคันปัจจุบัน (${activeBike?.displayName}) หรือเพิ่มเป็นรถคันใหม่ในโรงรถ"
                        )
                    } else {
                        tr(
                            "Add $label with factory specs, torques, and maintenance schedule to your garage?",
                            "Pridať $label s továrensými údajmi, momentmi a servisným plánom do garáže?",
                            "เพิ่ม $label พร้อมสเปคโรงงาน ค่าแรงขัน และตารางซ่อมบำรุงลงในโรงรถหรือไม่?"
                        )
                    },
                    color = Color.LightGray,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (activeBike != null) {
                        Button(
                            onClick = {
                                viewModel.applyTemplate(templateDto, applyToActiveBike = true)
                                pendingTemplate = null
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        appLang.pick(
                                            "Applied $label specs & schedule to ${activeBike?.displayName}!",
                                            "Údaje a plán šablóny $label použité pre ${activeBike?.displayName}!",
                                            "นำสเปคและตารางซ่อมของ $label ไปใช้กับ ${activeBike?.displayName} แล้ว!"
                                        )
                                    )
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = motoTheme.primary,
                                contentColor = motoTheme.onPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(tr("Update Active Bike (${activeBike?.displayName})", "Aktualizovať aktívnu (${activeBike?.displayName})", "อัปเดตรถปัจจุบัน (${activeBike?.displayName})"), fontWeight = FontWeight.Bold)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.applyTemplate(templateDto, applyToActiveBike = false)
                            pendingTemplate = null
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    appLang.pick(
                                        "Added $label as a new motorcycle!",
                                        "Motorka $label bola pridaná ako nová!",
                                        "เพิ่ม $label เป็นรถคันใหม่เรียบร้อยแล้ว!"
                                    )
                                )
                            }
                        },
                        border = BorderStroke(1.dp, motoTheme.secondary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(tr("Add as New Motorcycle", "Pridať ako novú motorku", "เพิ่มเป็นรถคันใหม่"), color = motoTheme.secondary, fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingTemplate = null }) {
                    Text(tr("Cancel", "Zrušiť", "ยกเลิก"), color = Color.Gray)
                }
            }
        )
    }

    if (showPasteDialog) {
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            containerColor = motoTheme.surface,
            title = { Text(tr("Paste AI JSON / Schedule", "Vložiť AI JSON / Plán", "วาง AI JSON / ตารางซ่อม"), color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        text = tr(
                            "Paste the JSON output produced by the LLM from your service manual:",
                            "Vložte JSON výstup vygenerovaný AI z vášho servisného manuálu:",
                            "วางผลลัพธ์ JSON ที่ AI สร้างจากคู่มือซ่อมของคุณ:"
                        ),
                        color = Color.LightGray,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = pasteJsonText,
                        onValueChange = { pasteJsonText = it },
                        placeholder = { Text("{\n  \"technicalSpecs\": {...},\n  \"maintenanceSchedule\": [...]\n}", color = Color.DarkGray) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = motoTheme.primary,
                            unfocusedBorderColor = motoTheme.border,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            val planResult = viewModel.importExportManager.analyzeJsonString(pasteJsonText)
                            val plan = planResult.getOrNull()
                            if (plan != null && (plan.format == ImportSourceFormat.MYBIKES_EXPORT || plan.format == ImportSourceFormat.KURVE_GARAGE_BACKUP)) {
                                showPasteDialog = false
                                pendingGuidedPlan = plan
                            } else {
                                val res = viewModel.importExportManager.importFromJsonString(
                                    pasteJsonText,
                                    activeBike?.id,
                                    RestoreMode.MERGE
                                )
                                if (res.isSuccess) {
                                    val s = res.getOrNull()
                                    snackbarHostState.showSnackbar(
                                        appLang.pick(
                                            "Successfully imported! ${s?.motorcyclesImported ?: 0} bikes, ${s?.tasksImported ?: 0} tasks.",
                                            "Úspešne naimportované! ${s?.motorcyclesImported ?: 0} motocyklov, ${s?.tasksImported ?: 0} úloh.",
                                            "นำเข้าสำเร็จ! ${s?.motorcyclesImported ?: 0} คัน, ${s?.tasksImported ?: 0} รายการ"
                                        )
                                    )
                                    showPasteDialog = false
                                } else {
                                    snackbarHostState.showSnackbar(
                                        appLang.pick(
                                            "Parsing Failed: ${res.exceptionOrNull()?.message}",
                                            "Spracovanie zlyhalo: ${res.exceptionOrNull()?.message}",
                                            "ประมวลผลไม่สำเร็จ: ${res.exceptionOrNull()?.message}"
                                        )
                                    )
                                }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = motoTheme.primary,
                        contentColor = motoTheme.onPrimary
                    )
                ) {
                    Text(tr("Import JSON", "Importovať JSON", "นำเข้า JSON"), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasteDialog = false }) { Text(tr("Cancel", "Zrušiť", "ยกเลิก"), color = Color.Gray) }
            }
        )
    }

    if (pendingGuidedPlan != null) {
        GuidedImportDialog(
            plan = pendingGuidedPlan!!,
            existingBikes = allBikes,
            isImporting = isImportingGuidedPlan,
            onDismiss = { pendingGuidedPlan = null },
            onConfirm = { selection ->
                scope.launch {
                    isImportingGuidedPlan = true
                    val result = viewModel.importExportManager.executeGuidedImport(
                        plan = pendingGuidedPlan!!,
                        selection = selection,
                        langCode = appLang.code
                    )
                    isImportingGuidedPlan = false
                    pendingGuidedPlan = null
                    if (result.isSuccess) {
                        val s = result.getOrNull()
                        snackbarHostState.showSnackbar(
                            appLang.pick(
                                "Import Successful! ${s?.motorcyclesImported ?: 0} bikes, ${s?.tasksImported ?: 0} tasks, ${s?.logsImported ?: 0} service logs, ${s?.fuelLogsImported ?: 0} fuel logs, ${s?.ridesImported ?: 0} rides.",
                                "Import dokončený: ${s?.motorcyclesImported ?: 0} motocyklov, ${s?.tasksImported ?: 0} úloh, ${s?.logsImported ?: 0} servisov, ${s?.fuelLogsImported ?: 0} tankovaní, ${s?.ridesImported ?: 0} jázd.",
                                "นำเข้าเสร็จสิ้น: ${s?.motorcyclesImported ?: 0} คัน, ${s?.tasksImported ?: 0} รายการซ่อม, ${s?.logsImported ?: 0} ประวัติซ่อม, ${s?.fuelLogsImported ?: 0} เติมน้ำมัน, ${s?.ridesImported ?: 0} ทริป"
                            )
                        )
                    } else {
                        snackbarHostState.showSnackbar(
                            appLang.pick(
                                "Import Error: ${result.exceptionOrNull()?.message}",
                                "Chyba importu: ${result.exceptionOrNull()?.message}",
                                "ข้อผิดพลาดการนำเข้า: ${result.exceptionOrNull()?.message}"
                            )
                        )
                    }
                }
            }
        )
    }

    if (showDeleteBikeConfirm && activeBike != null) {
        AlertDialog(
            onDismissRequest = { showDeleteBikeConfirm = false },
            containerColor = TftSurfaceDark,
            title = { Text(tr("Delete ${activeBike?.displayName}?", "Vymazať ${activeBike?.displayName}?", "ลบ ${activeBike?.displayName} หรือไม่?"), color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    tr(
                        "This will permanently delete ${activeBike?.displayName} and its associated logs. Your other motorcycles will remain untouched.",
                        "Týmto natrvalo vymažete motorku ${activeBike?.displayName} a jej záznamy. Ostatné motocykle zostanú nedotknuté.",
                        "การดำเนินการนี้จะลบ ${activeBike?.displayName} และประวัติทั้งหมดอย่างถาวร รถคันอื่นของคุณจะไม่ได้รับผลกระทบ"
                    ),
                    color = Color.LightGray,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val idToDelete = activeBike!!.id
                        showDeleteBikeConfirm = false
                        viewModel.deleteMotorcycle(idToDelete)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RedlineCrimson)
                ) {
                    Text(tr("Delete Motorcycle", "Vymazať motorku", "ลบรถจักรยานยนต์"), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteBikeConfirm = false }) {
                    Text(tr("Cancel", "Zrušiť", "ยกเลิก"), color = Color.Gray)
                }
            }
        )
    }

    if (showEditSpecsDialog && activeBike != null) {
        EditTechnicalSpecsDialog(
            initialSpecs = specs,
            useBarUnits = useBarUnits,
            onDismiss = { showEditSpecsDialog = false },
            onSave = { updatedSpecs ->
                scope.launch {
                    val updatedBike = activeBike!!.copy(technicalSpecsJson = json.encodeToString(updatedSpecs))
                    viewModel.repository.updateMotorcycle(updatedBike)
                    showEditSpecsDialog = false
                    snackbarHostState.showSnackbar(
                        appLang.pick(
                            "Technical & fluid specifications updated!",
                            "Technické a prevádzkové špecifikácie aktualizované!",
                            "อัปเดตข้อมูลสเปคและของเหลวแล้ว!"
                        )
                    )
                }
            }
        )
    }

    if (showAddTorqueDialog && activeBike != null) {
        QuickAddTorqueDialog(
            onDismiss = { showAddTorqueDialog = false },
            onSave = { boltName, torqueNm ->
                scope.launch {
                    val updatedTorques = (specs.boltTorquesNm ?: emptyMap()).toMutableMap().apply {
                        put(boltName, torqueNm)
                    }
                    val updatedSpecs = specs.copy(boltTorquesNm = updatedTorques)
                    val updatedBike = activeBike!!.copy(technicalSpecsJson = json.encodeToString(updatedSpecs))
                    viewModel.repository.updateMotorcycle(updatedBike)
                    snackbarHostState.showSnackbar(
                        appLang.pick(
                            "Added torque spec: ${localizeTorqueName(boltName, appLang.code)} = ${torqueNm.toInt()} Nm",
                            "Pridaný uťahovací moment: ${localizeTorqueName(boltName, appLang.code)} = ${torqueNm.toInt()} Nm",
                            "เพิ่มค่าแรงขันแล้ว: ${localizeTorqueName(boltName, appLang.code)} = ${torqueNm.toInt()} Nm"
                        )
                    )
                    showAddTorqueDialog = false
                }
            }
        )
    }
}

@Composable
private fun SpecPill(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    val motoTheme = LocalMotoTheme.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = motoTheme.surfaceElevated,
        border = BorderStroke(1.dp, motoTheme.border)
    ) {
        Column(
            modifier = Modifier.padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(label, color = Color.Gray, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(2.dp))
            Text(value, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun EditTechnicalSpecsDialog(
    initialSpecs: TechnicalSpecsDto,
    useBarUnits: Boolean,
    onDismiss: () -> Unit,
    onSave: (TechnicalSpecsDto) -> Unit
) {
    val psiPerBar = 14.5038
    var oilCap by remember(initialSpecs) { mutableStateOf(initialSpecs.oilCapacityLiters?.toString() ?: "") }
    var oilVisc by remember(initialSpecs) { mutableStateOf(initialSpecs.oilViscosityAndSpec) }
    var coolantCap by remember(initialSpecs) { mutableStateOf(initialSpecs.coolantCapacityLiters?.toString() ?: "") }
    var brakeFluid by remember(initialSpecs) { mutableStateOf(initialSpecs.brakeFluidType) }
    var frontPressure by remember(initialSpecs, useBarUnits) {
        mutableStateOf(
            initialSpecs.frontTirePressurePsi?.let {
                if (useBarUnits) String.format(Locale.US, "%.2f", it / psiPerBar) else it.toString()
            } ?: ""
        )
    }
    var rearPressure by remember(initialSpecs, useBarUnits) {
        mutableStateOf(
            initialSpecs.rearTirePressurePsi?.let {
                if (useBarUnits) String.format(Locale.US, "%.2f", it / psiPerBar) else it.toString()
            } ?: ""
        )
    }
    var chainSlack by remember(initialSpecs) { mutableStateOf(initialSpecs.chainSlackMm ?: "") }
    var sparkPlug by remember(initialSpecs) { mutableStateOf(initialSpecs.sparkPlugModel) }
    var valveIntake by remember(initialSpecs) { mutableStateOf(initialSpecs.valveClearanceIntakeMm) }
    var valveExhaust by remember(initialSpecs) { mutableStateOf(initialSpecs.valveClearanceExhaustMm) }

    fun parseOptionalPositiveDouble(raw: String): Double? {
        val parsed = raw.trim().replace(',', '.').toDoubleOrNull() ?: return null
        return parsed.takeIf { it.isFinite() && it > 0.0 }
    }

    val motoTheme = LocalMotoTheme.current
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = motoTheme.primary,
        unfocusedBorderColor = motoTheme.border,
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = motoTheme.surface,
        title = { Text(tr("Edit Fluid & Workshop Specs", "Upraviť náplne a dielenské údaje", "แก้ไขสเปคของเหลวและข้อมูลซ่อม"), color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = oilCap,
                        onValueChange = { oilCap = it },
                        label = { Text(tr("Oil w/ Filter (L)", "Olej s filtrom (L)", "น้ำมันเครื่องพร้อมกรอง (L)")) },
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = oilVisc,
                        onValueChange = { oilVisc = it },
                        label = { Text(tr("Oil Viscosity", "Viskozita oleja", "ความหนืดน้ำมันเครื่อง")) },
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = coolantCap,
                        onValueChange = { coolantCap = it },
                        label = { Text(tr("Coolant (L)", "Chladiaca (L)", "น้ำยาหล่อเย็น (L)")) },
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = brakeFluid,
                        onValueChange = { brakeFluid = it },
                        label = { Text(tr("Brake Fluid", "Brzdová kvapalina", "น้ำมันเบรก")) },
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = frontPressure,
                        onValueChange = { frontPressure = it },
                        label = {
                            Text(
                                if (useBarUnits) tr("Front Tire (BAR)", "Predná pneu (BAR)", "ลมยางหน้า (BAR)")
                                else tr("Front Tire (PSI)", "Predná pneu (PSI)", "ลมยางหน้า (PSI)")
                            )
                        },
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = rearPressure,
                        onValueChange = { rearPressure = it },
                        label = {
                            Text(
                                if (useBarUnits) tr("Rear Tire (BAR)", "Zadná pneu (BAR)", "ลมยางหลัง (BAR)")
                                else tr("Rear Tire (PSI)", "Zadná pneu (PSI)", "ลมยางหลัง (PSI)")
                            )
                        },
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = chainSlack,
                        onValueChange = { chainSlack = it },
                        label = { Text(tr("Chain Slack (mm)", "Vôľa reťaze (mm)", "ระยะหย่อนโซ่ (mm)")) },
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = sparkPlug,
                        onValueChange = { sparkPlug = it },
                        label = { Text(tr("Spark Plug Model", "Model sviečky", "รุ่นหัวเทียน")) },
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = valveIntake,
                        onValueChange = { valveIntake = it },
                        label = { Text(tr("Intake Valve (mm)", "Sací ventil (mm)", "วาล์วไอดี (mm)")) },
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = valveExhaust,
                        onValueChange = { valveExhaust = it },
                        label = { Text(tr("Exhaust Valve (mm)", "Výfukový ventil (mm)", "วาล์วไอเสีย (mm)")) },
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsedFrontPsi = parseOptionalPositiveDouble(frontPressure)?.let {
                        if (useBarUnits) it * psiPerBar else it
                    }
                    val parsedRearPsi = parseOptionalPositiveDouble(rearPressure)?.let {
                        if (useBarUnits) it * psiPerBar else it
                    }
                    onSave(
                        initialSpecs.copy(
                            oilCapacityLiters = parseOptionalPositiveDouble(oilCap),
                            oilViscosityAndSpec = oilVisc.trim(),
                            coolantCapacityLiters = parseOptionalPositiveDouble(coolantCap),
                            brakeFluidType = brakeFluid.trim(),
                            frontTirePressurePsi = parsedFrontPsi,
                            rearTirePressurePsi = parsedRearPsi,
                            chainSlackMm = chainSlack.trim().ifBlank { null },
                            sparkPlugModel = sparkPlug.trim(),
                            valveClearanceIntakeMm = valveIntake.trim(),
                            valveClearanceExhaustMm = valveExhaust.trim()
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = motoTheme.primary,
                    contentColor = motoTheme.onPrimary
                )
            ) {
                Text(tr("Save Specs", "Uložiť údaje", "บันทึกสเปค"), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Cancel", "Zrušiť", "ยกเลิก"), color = Color.Gray) }
        }
    )
}

@Composable
private fun QuickAddTorqueDialog(
    onDismiss: () -> Unit,
    onSave: (String, Double) -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    var boltName by remember { mutableStateOf("") }
    var torqueNmText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = motoTheme.surface,
        title = { Text(tr("Quick Add Torque Spec", "Rýchle pridanie momentu", "เพิ่มค่าแรงขันด่วน"), color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                OutlinedTextField(
                    value = boltName,
                    onValueChange = { boltName = it },
                    label = { Text(tr("Bolt / Fastener Name (e.g. Front Axle Pinch)", "Názov skrutky / matice (napr. Predná os)", "ชื่อน็อต / จุดยึด (เช่น น็อตยึดแกนล้อหน้า)")) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = motoTheme.primary,
                        unfocusedBorderColor = motoTheme.border,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = torqueNmText,
                    onValueChange = { torqueNmText = it },
                    label = { Text(tr("Torque in Nm (e.g. 23)", "Moment v Nm (napr. 23)", "ค่าแรงขัน Nm (เช่น 23)")) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = motoTheme.primary,
                        unfocusedBorderColor = motoTheme.border,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val nm = torqueNmText.toSafeDouble(0.0)
                    if (boltName.isNotBlank() && nm > 0) {
                        onSave(boltName.trim(), nm)
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = motoTheme.primary,
                    contentColor = motoTheme.onPrimary
                )
            ) {
                Text(tr("Add Torque", "Pridať moment", "เพิ่มแรงขัน"), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Cancel", "Zrušiť", "ยกเลิก"), color = Color.Gray) }
        }
    )
}

@Composable
private fun TemplateTile(title: String, subtitle: String, onApply: () -> Unit) {
    val motoTheme = LocalMotoTheme.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = RoundedCornerShape(8.dp),
        color = motoTheme.surfaceElevated,
        border = BorderStroke(1.dp, motoTheme.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(subtitle, color = Color.Gray, fontSize = 11.sp)
            }
            Button(
                onClick = onApply,
                colors = ButtonDefaults.buttonColors(containerColor = motoTheme.primary.copy(alpha = 0.2f)),
                border = BorderStroke(1.dp, motoTheme.primary),
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp)
            ) {
                Text(tr("Apply", "Použiť", "ใช้งาน"), color = motoTheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
