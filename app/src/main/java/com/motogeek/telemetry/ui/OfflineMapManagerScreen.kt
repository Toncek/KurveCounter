package com.motogeek.telemetry.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.motogeek.telemetry.R
import com.motogeek.telemetry.domain.maps.CountryMapSpec
import com.motogeek.telemetry.domain.maps.MapDownloadVersion
import com.motogeek.telemetry.domain.maps.MapStyleBuilder
import com.motogeek.telemetry.domain.maps.MapsforgeMapAnalysisResult
import com.motogeek.telemetry.domain.maps.NativeOfflinePackUi
import com.motogeek.telemetry.domain.maps.OfflineMapFileEntry
import com.motogeek.telemetry.domain.maps.OfflineMapManager
import com.motogeek.telemetry.domain.maps.PersistentStorageManager
import com.motogeek.telemetry.domain.maps.RemoteMapVersionInfo
import com.motogeek.telemetry.domain.maps.UnsupportedMbtilesException
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiAreaDownloadSummary
import com.motogeek.telemetry.domain.poi.PoiCategoryCacheStat
import com.motogeek.telemetry.domain.poi.PoiDiskCacheStats
import com.motogeek.telemetry.domain.routing.BrouterSegmentManager
import com.motogeek.telemetry.service.BackgroundDownloadService
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.components.MapPinCategory
import com.motogeek.telemetry.ui.theme.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OfflineMapManagerScreen(viewModel: MainViewModel, navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val appLang = LocalAppLang.current
    val settings by viewModel.settingsSnapshot.collectAsState()
    val bgDownloads by BackgroundDownloadService.summary.collectAsState()

    var localFiles by remember { mutableStateOf<List<OfflineMapFileEntry>>(emptyList()) }
    var downloadedSegments by remember { mutableStateOf<List<File>>(emptyList()) }
    var downloadedSegmentSizes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    val worldwideCatalog by OfflineMapManager.worldwideCatalog.collectAsState()
    val fileDownloads by OfflineMapManager.pmtilesDownloads.collectAsState()
    val nativePacks by OfflineMapManager.nativePacks.collectAsState()
    val nativePackError by OfflineMapManager.nativePackError.collectAsState()
    val rd5Downloads by BrouterSegmentManager.downloads.collectAsState()

    var poiCacheStats by remember {
        mutableStateOf(
            PoiDiskCacheStats(
                usedBytes = 0L,
                maxBytes = settings.poiCacheMaxMb.toLong() * 1024L * 1024L,
                tileCount = 0,
                cachedPoiCount = 0
            )
        )
    }
    var perCategoryPoiStats by remember { mutableStateOf<List<PoiCategoryCacheStat>>(emptyList()) }
    var poiBreakdownExpanded by remember { mutableStateOf(true) }

    var selectedPoiCategories by remember {
        mutableStateOf(
            setOf(
                OsmPoiCategory.FUEL,
                OsmPoiCategory.RESTAURANT,
                OsmPoiCategory.CAFE,
                OsmPoiCategory.VIEWPOINT
            )
        )
    }
    var isAnalyzingMap by remember { mutableStateOf(false) }
    var mapAnalysisProgress by remember { mutableStateOf(0f) }
    var mapAnalysisStatus by remember { mutableStateOf<String?>(null) }
    var mapAnalysisResult by remember { mutableStateOf<MapsforgeMapAnalysisResult?>(null) }
    var poiDownloadSummary by remember { mutableStateOf<PoiAreaDownloadSummary?>(null) }
    var lastShownBgMsg by remember { mutableStateOf("") }

    var showMbtilesUnsupportedDialog by remember { mutableStateOf(false) }
    var customMapUrl by remember { mutableStateOf("") }
    var customRd5Name by remember { mutableStateOf("E15_N45.rd5") }
    var isRefreshingCatalog by remember { mutableStateOf(false) }

    // Country + Continent + Version selection state
    var countrySearch by remember { mutableStateOf("") }
    var selectedContinent by remember { mutableStateOf("All") }
    var selectedCountry by remember { mutableStateOf<CountryMapSpec>(OfflineMapManager.COUNTRY_CATALOG.first()) }
    var selectedVersion by remember { mutableStateOf(MapDownloadVersion.MAPSFORGE_V5) }
    var remoteInfo by remember { mutableStateOf<RemoteMapVersionInfo?>(null) }
    var checkingRemoteInfo by remember { mutableStateOf(false) }

    var vaultDbValid by remember { mutableStateOf(false) }
    var vaultDbSizeBytes by remember { mutableStateOf(0L) }
    var permanentFolderUri by remember {
        mutableStateOf(PersistentStorageManager.getPermanentBackupTreeUri(context))
    }
    var isVaultBusy by remember { mutableStateOf(false) }

    val filteredCountries = remember(countrySearch, selectedContinent, worldwideCatalog) {
        val byContinent = if (selectedContinent == "All") worldwideCatalog
        else worldwideCatalog.filter { it.region.equals(selectedContinent, ignoreCase = true) }
        OfflineMapManager.findCountries(countrySearch, byContinent)
    }

    suspend fun refreshStorageAndPoiStats() {
        val entries = withContext(Dispatchers.IO) { viewModel.offlineMapManager.listLocalMapEntries() }
        val (segs, segSizes) = withContext(Dispatchers.IO) {
            val files = BrouterSegmentManager.listDownloadedSegments(context)
            files to files.associate { it.absolutePath to it.length() }
        }
        val diskStats = withContext(Dispatchers.IO) { viewModel.osmFreeSearchClient.getDiskCacheStats() }
        val catStats = withContext(Dispatchers.IO) { viewModel.osmFreeSearchClient.getPerCategoryCacheStats() }
        val (vValid, vSize, vTree) = withContext(Dispatchers.IO) {
            val vaultFile = PersistentStorageManager.vectorVaultDbFile(context)
            val ok = PersistentStorageManager.isValidSqliteHeader(vaultFile)
            val len = if (vaultFile.exists() && vaultFile.isFile) vaultFile.length() else 0L
            Triple(ok, len, PersistentStorageManager.getPermanentBackupTreeUri(context))
        }
        localFiles = entries
        downloadedSegments = segs
        downloadedSegmentSizes = segSizes
        poiCacheStats = diskStats
        perCategoryPoiStats = catStats
        vaultDbValid = vValid
        vaultDbSizeBytes = vSize
        permanentFolderUri = vTree
        viewModel.offlineMapManager.refreshNativeOfflinePacks()
    }

    fun enqueueBackgroundDownload(
        taskId: String,
        title: String,
        block: suspend (updateProgress: (Float, String) -> Unit) -> Unit
    ) {
        val started = BackgroundDownloadService.enqueue(context, taskId, title, block)
        if (!started) {
            val blockMsg = BackgroundDownloadService.summary.value.lastMessage.ifBlank {
                NetworkPolicyGuard.blockMessage(NetworkPolicyGuard.checkDownloadAllowed(context), appLang)
            }
            lastShownBgMsg = blockMsg
            scope.launch { snackbarHostState.showSnackbar(blockMsg) }
        }
    }

    suspend fun handleAnalysisResult(res: Result<MapsforgeMapAnalysisResult>) {
        res.fold(
            onSuccess = { analysis ->
                val summary = withContext(Dispatchers.IO) {
                    val imported = viewModel.osmFreeSearchClient.importPoisToCache(
                        poisByCategory = analysis.poisByCategory,
                        centerLat = analysis.centerLat,
                        centerLon = analysis.centerLon,
                        radiusMeters = analysis.radiusMeters
                    )
                    PersistentStorageManager.backupPoiCacheToVault(context)
                    imported
                }
                refreshStorageAndPoiStats()
                mapAnalysisResult = analysis
                mapAnalysisProgress = 1f
                val msg = appLang.pick(
                    "Saved ${summary.totalPoisCached} POIs from ${analysis.fileName} to cache",
                    "Uložených ${summary.totalPoisCached} POI z ${analysis.fileName} do cache",
                    "บันทึกสถานที่ ${summary.totalPoisCached} แห่งจาก ${analysis.fileName} ลงในแคชแล้ว"
                )
                mapAnalysisStatus = msg
                snackbarHostState.showSnackbar(msg)
            },
            onFailure = { err ->
                val errMsg = err.message ?: appLang.pick("Analysis failed", "Analýza zlyhala", "การวิเคราะห์ล้มเหลว")
                mapAnalysisStatus = errMsg
                snackbarHostState.showSnackbar(errMsg)
            }
        )
    }

    fun analyzeAndCacheMapFile(file: File) {
        if (isAnalyzingMap || selectedPoiCategories.isEmpty()) return
        isAnalyzingMap = true
        mapAnalysisProgress = 0f
        mapAnalysisStatus = appLang.pick(
            "Analyzing ${file.name}…",
            "Analyzujem ${file.name}…",
            "กำลังวิเคราะห์ ${file.name}…"
        )
        scope.launch {
            val res = viewModel.offlineMapManager.poiExtractor.analyzeAndExtractPois(
                file = file,
                categories = selectedPoiCategories,
                onProgress = { tilesScanned, totalTiles, foundSoFar ->
                    withContext(Dispatchers.Main.immediate) {
                        mapAnalysisProgress = if (totalTiles > 0) {
                            (tilesScanned.toFloat() / totalTiles.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        mapAnalysisStatus = appLang.pick(
                            "Scanning ${file.name}: $tilesScanned/$totalTiles blocks ($foundSoFar POIs)",
                            "Skenujem ${file.name}: $tilesScanned/$totalTiles blokov ($foundSoFar POI)",
                            "กำลังสแกน ${file.name}: $tilesScanned/$totalTiles บล็อก ($foundSoFar สถานที่)"
                        )
                    }
                }
            )
            handleAnalysisResult(res)
            isAnalyzingMap = false
        }
    }

    fun analyzeAndCacheVectorPack(pack: NativeOfflinePackUi) {
        if (isAnalyzingMap || selectedPoiCategories.isEmpty()) return
        isAnalyzingMap = true
        mapAnalysisProgress = 0f
        mapAnalysisStatus = appLang.pick(
            "Analyzing ${pack.name}…",
            "Analyzujem ${pack.name}…",
            "กำลังวิเคราะห์ ${pack.name}…"
        )
        scope.launch {
            val res = viewModel.offlineMapManager.vectorPoiExtractor.analyzeVectorPack(
                regionId = pack.regionId,
                packName = pack.name,
                categories = selectedPoiCategories,
                onProgress = { tilesScanned, totalTiles, foundSoFar ->
                    withContext(Dispatchers.Main.immediate) {
                        mapAnalysisProgress = if (totalTiles > 0) {
                            (tilesScanned.toFloat() / totalTiles.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        mapAnalysisStatus = appLang.pick(
                            "Scanning ${pack.name}: $tilesScanned/$totalTiles tiles ($foundSoFar POIs)",
                            "Skenujem ${pack.name}: $tilesScanned/$totalTiles dlaždíc ($foundSoFar POI)",
                            "กำลังสแกน ${pack.name}: $tilesScanned/$totalTiles ไทล์ ($foundSoFar สถานที่)"
                        )
                    }
                }
            )
            handleAnalysisResult(res)
            isAnalyzingMap = false
        }
    }

    fun updatePoiCacheLimitMb(mb: Int) {
        val clamped = TelemetryPreferences.sanitizePoiCacheMaxMb(mb)
        viewModel.updateSettings { it.poiCacheMaxMb = clamped }
        scope.launch(Dispatchers.IO) {
            viewModel.osmFreeSearchClient.setMaxCacheSizeMb(clamped)
            val diskStats = viewModel.osmFreeSearchClient.getDiskCacheStats()
            val catStats = viewModel.osmFreeSearchClient.getPerCategoryCacheStats()
            withContext(Dispatchers.Main) {
                poiCacheStats = diskStats
                perCategoryPoiStats = catStats
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshStorageAndPoiStats()
        isRefreshingCatalog = true
        viewModel.offlineMapManager.refreshWorldwideCatalog()
        isRefreshingCatalog = false
    }
    LaunchedEffect(bgDownloads.activeCount, bgDownloads.lastMessage) {
        if (bgDownloads.activeCount == 0) {
            refreshStorageAndPoiStats()
            viewModel.reloadPassiveOverlays()
        }
        val msg = bgDownloads.lastMessage
        if (msg.isNotBlank() && msg != lastShownBgMsg) {
            lastShownBgMsg = msg
            snackbarHostState.showSnackbar(msg)
        }
    }
    LaunchedEffect(nativePackError) {
        nativePackError?.let { snackbarHostState.showSnackbar("MapLibre Offline: $it") }
    }
    // Auto-select first matching country when user types a specific search (e.g. "Thailand" or "Egypt")
    LaunchedEffect(filteredCountries) {
        if (countrySearch.isNotBlank() && filteredCountries.isNotEmpty() && filteredCountries.none { it.code == selectedCountry.code }) {
            selectedCountry = filteredCountries.first()
            if (selectedVersion == MapDownloadVersion.OPENANDROMAPS_V5 && selectedCountry.openAndroMapsV5Url == null) {
                selectedVersion = MapDownloadVersion.MAPSFORGE_V5
            } else if (selectedVersion == MapDownloadVersion.OPENANDROMAPS_V4 && selectedCountry.openAndroMapsV4Url == null) {
                selectedVersion = MapDownloadVersion.MAPSFORGE_V5
            }
        }
    }
    LaunchedEffect(selectedCountry, selectedVersion) {
        val url = viewModel.offlineMapManager.resolveDownloadUrl(selectedCountry, selectedVersion)
        if (url != null && selectedVersion != MapDownloadVersion.OPENTOPOMAP_TOPO && selectedVersion != MapDownloadVersion.OPENFREEMAP_VECTOR) {
            checkingRemoteInfo = true
            remoteInfo = viewModel.offlineMapManager.fetchRemoteVersionInfo(url)
            checkingRemoteInfo = false
        } else {
            checkingRemoteInfo = false
            remoteInfo = null
        }
    }

    val importDocumentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = viewModel.offlineMapManager.importDocumentUri(uri)
                if (res.isSuccess) {
                    localFiles = withContext(Dispatchers.IO) { viewModel.offlineMapManager.listLocalMapEntries() }
                    viewModel.reloadPassiveOverlays()
                    val entry = res.getOrThrow()
                    when (entry.kind) {
                        "MAPSFORGE_MAP" -> viewModel.updateSettings { it.selectedMapSourceId = "OFFLINE_MAPSFORGE:${entry.name}" }
                        "PMTILES" -> viewModel.updateSettings { it.selectedMapSourceId = "OFFLINE_PMTILES:${entry.name}" }
                        "STYLE_JSON" -> viewModel.updateSettings { it.selectedMapSourceId = "CUSTOM_STYLE:${entry.name}" }
                        "MAPSFORGE_THEME_XML" -> viewModel.updateSettings { it.mapsforgeRenderTheme = "CUSTOM:${entry.name}" }
                    }
                    snackbarHostState.showSnackbar(
                        appLang.pick(
                            "Imported & activated ${entry.name}",
                            "Importované a aktivované ${entry.name}",
                            "นำเข้าและเปิดใช้งาน ${entry.name} แล้ว"
                        )
                    )
                } else if (res.exceptionOrNull() is UnsupportedMbtilesException) {
                    showMbtilesUnsupportedDialog = true
                } else {
                    snackbarHostState.showSnackbar(
                        res.exceptionOrNull()?.message ?: appLang.pick("Import failed", "Import zlyhal", "นำเข้าไม่สำเร็จ")
                    )
                }
            }
        }
    }

    val permanentFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (_: SecurityException) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                }
            }
            PersistentStorageManager.setPermanentBackupTreeUri(context, uri.toString())
            permanentFolderUri = uri.toString()
            scope.launch {
                isVaultBusy = true
                val exported = withContext(Dispatchers.IO) {
                    PersistentStorageManager.backupVectorDatabaseToVault(context)
                    PersistentStorageManager.backupPoiCacheToVault(context)
                    PersistentStorageManager.exportVaultToTreeUri(context, uri)
                }
                refreshStorageAndPoiStats()
                isVaultBusy = false
                snackbarHostState.showSnackbar(
                    if (exported > 0) {
                        appLang.pick(
                            "Permanent folder linked & vector vault exported",
                            "Trvalý priečinok pripojený a trezor exportovaný",
                            "เชื่อมต่อโฟลเดอร์ถาวรและส่งออกคลังแผนที่แล้ว"
                        )
                    } else {
                        appLang.pick(
                            "Permanent backup folder linked",
                            "Trvalý priečinok zálohy pripojený",
                            "เชื่อมต่อโฟลเดอร์สำรองถาวรแล้ว"
                        )
                    }
                )
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = trRes(R.string.nav_offline_maps),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (!navController.popBackStack()) navController.navigate("home")
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = trRes(R.string.action_back), tint = RacingAmberPrimary)
                    }
                },
                actions = {
                    TextButton(onClick = { navController.navigate("map") }) {
                        Text(
                            tr("Open Map", "Otvoriť mapu", "เปิดแผนที่"),
                            color = ApexEmeraldGreen,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CarbonObsidianBg)
            )
        },
        containerColor = CarbonObsidianBg
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Spacer(modifier = Modifier.height(4.dp))

            // 0. LIVE BACKGROUND DOWNLOAD BANNER
            if (bgDownloads.activeCount > 0) {
                Surface(
                    color = ApexEmeraldGreen.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, ApexEmeraldGreen),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tr(
                                        "Background Downloads (${bgDownloads.activeCount})",
                                        "Sťahovanie na pozadí (${bgDownloads.activeCount})",
                                        "การดาวน์โหลดในพื้นหลัง (${bgDownloads.activeCount})"
                                    ),
                                    color = ApexEmeraldGreen,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                                if (bgDownloads.statusText.isNotBlank()) {
                                    Text(
                                        text = bgDownloads.statusText,
                                        color = TelemetryIceCyan,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                            TextButton(onClick = { BackgroundDownloadService.cancelAll(context) }) {
                                Text(trRes(R.string.action_cancel), color = RedlineCrimson, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
                        }
                        if (bgDownloads.progressFraction > 0f) {
                            LinearProgressIndicator(
                                progress = { bgDownloads.progressFraction },
                                modifier = Modifier.fillMaxWidth(),
                                color = ApexEmeraldGreen
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = ApexEmeraldGreen
                            )
                        }
                    }
                }
            }

            // 0b. STORAGE STATS & MANAGEMENT CARD
            val mapsStorageBytes = localFiles.sumOf { it.sizeBytes }
            val vectorPacksBytes = nativePacks.sumOf { it.completedBytes }
            val rd5StorageBytes = downloadedSegmentSizes.values.sum()
            val poiCacheBytes = poiCacheStats.usedBytes
            val totalStorageBytes = mapsStorageBytes + vectorPacksBytes + rd5StorageBytes + poiCacheBytes
            val storageSegments = listOf(
                Triple(tr("Maps", "Mapy", "แผนที่"), mapsStorageBytes, TelemetryIceCyan),
                Triple(tr("Vector Packs", "Vektorové", "ชุดเวกเตอร์"), vectorPacksBytes, ApexEmeraldGreen),
                Triple(tr("Routing .rd5", "Trasy .rd5", "เส้นทาง .rd5"), rd5StorageBytes, RacingAmberPrimary),
                Triple(tr("POI Cache", "POI Cache", "แคช POI"), poiCacheBytes, WarningGold)
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
                border = BorderStroke(1.dp, WarningGold.copy(alpha = 0.6f)),
                shape = RoundedCornerShape(10.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tr(
                                "STORAGE STATS & MANAGEMENT",
                                "ŠTATISTIKY ÚLOŽISKA A SPRÁVA",
                                "สถิติและการจัดการพื้นที่จัดเก็บ"
                            ),
                            color = WarningGold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = formatStorageBytes(totalStorageBytes),
                            color = Color.White,
                            fontWeight = FontWeight.Black,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    // Horizontal proportional colored storage bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(TftSurfaceElevated)
                    ) {
                        if (totalStorageBytes > 0L) {
                            storageSegments.forEach { (_, bytes, color) ->
                                if (bytes > 0L) {
                                    Box(
                                        modifier = Modifier
                                            .weight((bytes.toFloat() / totalStorageBytes.toFloat()).coerceAtLeast(0.02f))
                                            .fillMaxHeight()
                                            .background(color)
                                    )
                                }
                            }
                        }
                    }

                    // 4 compact metric pills (FlowRow prevents right-edge clipping of "Routing .rd5: 0 KB")
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        storageSegments.forEach { (label, bytes, color) ->
                            Surface(
                                color = color.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, color.copy(alpha = 0.6f)),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(color)
                                    )
                                    Text(
                                        text = "$label: ${formatStorageBytes(bytes)}",
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = TitaniumBorder)

                    // Per-category POI Cache Breakdown
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { poiBreakdownExpanded = !poiBreakdownExpanded },
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                imageVector = if (poiBreakdownExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = TelemetryIceCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = tr(
                                    "POI Cache Breakdown (${perCategoryPoiStats.size})",
                                    "Rozpis POI Cache (${perCategoryPoiStats.size})",
                                    "รายละเอียดแคช POI (${perCategoryPoiStats.size})"
                                ),
                                color = TelemetryIceCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (poiCacheStats.cachedPoiCount > 0 || poiCacheStats.usedBytes > 0L || perCategoryPoiStats.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            viewModel.osmFreeSearchClient.clearDiskCache()
                                        }
                                        refreshStorageAndPoiStats()
                                        snackbarHostState.showSnackbar(
                                            appLang.pick(
                                                "Cleared all cached POIs",
                                                "Všetky POI z cache vymazané",
                                                "ล้างแคชสถานที่ทั้งหมดแล้ว"
                                            )
                                        )
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = tr("Clear All POIs", "Vymazať všetky POI", "ล้าง POI ทั้งหมด"),
                                    color = RedlineCrimson,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    if (poiBreakdownExpanded) {
                        if (perCategoryPoiStats.isEmpty()) {
                            Text(
                                text = tr(
                                    "No cached POIs yet. Analyze a local .map or download POIs below.",
                                    "Zatiaľ žiadne uložené POI. Analyzujte .map alebo stiahnite POI nižšie.",
                                    "ยังไม่มีสถานที่ในแคช วิเคราะห์ไฟล์ .map ในเครื่องหรือดาวน์โหลด POI ด้านล่าง"
                                ),
                                color = Color.Gray,
                                fontSize = 11.sp
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                perCategoryPoiStats.forEach { stat ->
                                    val pinCat = MapPinCategory.fromOsmCategory(stat.category)
                                    val catColor = parsePinColor(pinCat.badgeColorHex)
                                    Surface(
                                        color = TftSurfaceElevated,
                                        border = BorderStroke(1.dp, TitaniumBorder),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Surface(
                                                    color = catColor.copy(alpha = 0.2f),
                                                    border = BorderStroke(1.dp, catColor),
                                                    shape = CircleShape,
                                                    modifier = Modifier.size(26.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(
                                                            imageVector = pinCat.composeIcon(),
                                                            contentDescription = null,
                                                            tint = catColor,
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                    }
                                                }
                                                Column {
                                                    Text(
                                                        text = stat.category.localizedLabel(appLang),
                                                        color = Color.White,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                    Text(
                                                        text = tr(
                                                            "${stat.poiCount} POIs • ${formatStorageBytes(stat.approxBytes)}",
                                                            "${stat.poiCount} POI • ${formatStorageBytes(stat.approxBytes)}",
                                                            "${stat.poiCount} สถานที่ • ${formatStorageBytes(stat.approxBytes)}"
                                                        ),
                                                        color = TelemetryIceCyan,
                                                        fontSize = 10.sp,
                                                        fontFamily = FontFamily.Monospace
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = {
                                                    scope.launch {
                                                        withContext(Dispatchers.IO) {
                                                            viewModel.osmFreeSearchClient.clearCategoryFromDiskCache(stat.category)
                                                        }
                                                        refreshStorageAndPoiStats()
                                                    }
                                                },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(
                                                    Icons.Default.Delete,
                                                    contentDescription = tr("Delete category", "Vymazať kategóriu", "ลบหมวดหมู่"),
                                                    tint = RedlineCrimson,
                                                    modifier = Modifier.size(16.dp)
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

            // 0c. PERMANENT VECTOR MAP VAULT CARD
            val vaultSizeLabel = String.format(Locale.US, "%.1f MB", vaultDbSizeBytes / (1024.0 * 1024.0))
            Card(
                colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
                border = BorderStroke(
                    1.dp,
                    if (vaultDbValid) ApexEmeraldGreen.copy(alpha = 0.65f) else TitaniumBorder
                ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (vaultDbValid) Icons.Default.VerifiedUser else Icons.Default.Security,
                                contentDescription = null,
                                tint = if (vaultDbValid) ApexEmeraldGreen else WarningGold,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = tr(
                                    "PERMANENT VECTOR MAP VAULT",
                                    "TRVALÝ TREZOR VEKTOROVÝCH MÁP",
                                    "คลังเก็บแผนที่เวกเตอร์ถาวร"
                                ),
                                color = if (vaultDbValid) ApexEmeraldGreen else WarningGold,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Text(
                            text = vaultSizeLabel,
                            color = Color.White,
                            fontWeight = FontWeight.Black,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Text(
                        text = if (vaultDbValid) {
                            tr(
                                "Protected • Internal Vault + Downloads/KurveCounter/OfflineMaps",
                                "Chránené • Interný trezor + Downloads/KurveCounter/OfflineMaps",
                                "ป้องกันแล้ว • คลังภายใน + Downloads/KurveCounter/OfflineMaps"
                            )
                        } else {
                            tr(
                                "No vector vault snapshot yet. Download a vector pack or tap Backup Now.",
                                "Zatiaľ žiadna záloha trezora. Stiahnite vektorový balík alebo klepnite na Zálohovať.",
                                "ยังไม่มีข้อมูลสำรองในคลัง ดาวน์โหลดชุดเวกเตอร์หรือแตะสำรองตอนนี้"
                            )
                        },
                        color = Color.LightGray,
                        fontSize = 11.sp
                    )
                    Text(
                        text = if (permanentFolderUri != null) {
                            tr(
                                "Permanent Folder: Linked (survives app reinstall)",
                                "Trvalý priečinok: Pripojený (prežije reinštaláciu)",
                                "โฟลเดอร์ถาวร: เชื่อมต่อแล้ว (คงอยู่หลังติดตั้งแอปใหม่)"
                            )
                        } else {
                            tr(
                                "Permanent Folder: Not linked (optional SAF mirror)",
                                "Trvalý priečinok: Nepripojený (voliteľný SAF trezor)",
                                "โฟลเดอร์ถาวร: ยังไม่เชื่อมต่อ (ทางเลือก SAF)"
                            )
                        },
                        color = if (permanentFolderUri != null) TelemetryIceCyan else Color.Gray,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    isVaultBusy = true
                                    val (ok, poiFiles) = withContext(Dispatchers.IO) {
                                        val vecOk = PersistentStorageManager.backupVectorDatabaseToVault(context)
                                        val pois = PersistentStorageManager.backupPoiCacheToVault(context)
                                        (vecOk || pois > 0) to pois
                                    }
                                    refreshStorageAndPoiStats()
                                    isVaultBusy = false
                                    snackbarHostState.showSnackbar(
                                        if (ok) {
                                            appLang.pick(
                                                "Vault backup updated ($poiFiles POI cache files)",
                                                "Záloha trezora aktualizovaná ($poiFiles POI súborov)",
                                                "อัปเดตข้อมูลสำรองคลังแล้ว (ไฟล์ POI $poiFiles ไฟล์)"
                                            )
                                        } else {
                                            appLang.pick(
                                                "No active vector packs to back up",
                                                "Žiadne aktívne vektorové balíky na zálohu",
                                                "ไม่มีชุดแผนที่เวกเตอร์ที่พร้อมสำรอง"
                                            )
                                        }
                                    )
                                }
                            },
                            enabled = !isVaultBusy,
                            border = BorderStroke(1.dp, ApexEmeraldGreen.copy(alpha = 0.75f)),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                text = tr("Backup Now", "Zálohovať", "สำรองตอนนี้"),
                                color = ApexEmeraldGreen,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2
                            )
                        }
                        OutlinedButton(
                            onClick = { permanentFolderLauncher.launch(null) },
                            enabled = !isVaultBusy,
                            border = BorderStroke(1.dp, TelemetryIceCyan.copy(alpha = 0.75f)),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                text = tr("Permanent Folder", "Trvalý priečinok", "โฟลเดอร์ถาวร"),
                                color = TelemetryIceCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                isVaultBusy = true
                                val tree = permanentFolderUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
                                viewModel.offlineMapManager.restoreVectorPacksFromVaultOrUri(treeUri = tree) { ok, msg ->
                                    scope.launch {
                                        val restoredPoiFiles = withContext(Dispatchers.IO) {
                                            val count = PersistentStorageManager.restorePoiCacheFromVaultOrUri(context, explicitTreeUri = tree)
                                            if (count > 0) {
                                                viewModel.osmFreeSearchClient.reloadDiskCache()
                                            }
                                            count
                                        }
                                        refreshStorageAndPoiStats()
                                        isVaultBusy = false
                                        val poiSuffix = if (restoredPoiFiles > 0) {
                                            appLang.pick(
                                                " + $restoredPoiFiles POI cache files",
                                                " + $restoredPoiFiles POI súborov",
                                                " + ไฟล์แคช POI $restoredPoiFiles ไฟล์"
                                            )
                                        } else {
                                            ""
                                        }
                                        snackbarHostState.showSnackbar(
                                            if (ok || restoredPoiFiles > 0) {
                                                appLang.pick(
                                                    "Vault restored ($msg$poiSuffix)",
                                                    "Trezor obnovený ($msg$poiSuffix)",
                                                    "กู้คืนคลังแล้ว ($msg$poiSuffix)"
                                                )
                                            } else {
                                                appLang.pick(
                                                    "Restore failed: $msg",
                                                    "Obnovenie zlyhalo: $msg",
                                                    "กู้คืนไม่สำเร็จ: $msg"
                                                )
                                            }
                                        )
                                    }
                                }
                            },
                            enabled = !isVaultBusy,
                            border = BorderStroke(1.dp, RacingAmberPrimary.copy(alpha = 0.75f)),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                text = tr("Restore", "Obnoviť", "กู้คืน"),
                                color = RacingAmberPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2
                            )
                        }
                    }
                }
            }

            // 1. MY DOWNLOADED & IMPORTED MAPS (Top card for instant activation!)
            Card(
                colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
                border = BorderStroke(1.dp, TelemetryIceCyan.copy(alpha = 0.6f)),
                shape = RoundedCornerShape(10.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = tr(
                                "MY DOWNLOADED & IMPORTED MAPS (${localFiles.size})",
                                "MOJE STIAHNUTÉ A IMPORTOVANÉ MAPY (${localFiles.size})",
                                "แผนที่ที่ดาวน์โหลดและนำเข้า (${localFiles.size})"
                            ),
                            color = TelemetryIceCyan,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        OutlinedButton(
                            onClick = { importDocumentLauncher.launch(arrayOf("*/*")) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(Icons.Default.FileOpen, contentDescription = null, tint = RacingAmberPrimary, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                tr("Import File", "Import", "นำเข้าไฟล์"),
                                color = RacingAmberPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (localFiles.isEmpty()) {
                        Text(
                            text = tr(
                                "No offline maps yet. Search any country below (e.g. Thailand, Egypt, Slovakia) or tap Import File to load osm.map, .zip, .pmtiles, .xml theme, .json, or .gpx.",
                                "Zatiaľ nemáte offline mapy. Vyhľadajte ľubovoľnú krajinu nižšie (napr. Thajsko, Egypt, Slovensko) alebo importujte osm.map, .pmtiles, .gpx.",
                                "ยังไม่มีแผนที่ออฟไลน์ ค้นหาประเทศด้านล่าง (เช่น ไทย, อียิปต์, สโลวาเกีย) หรือแตะนำเข้าไฟล์เพื่อโหลด osm.map, .zip, .pmtiles, ธีม .xml, .json หรือ .gpx"
                            ),
                            color = Color.Gray,
                            fontSize = 11.sp
                        )
                    } else {
                        localFiles.forEach { entry: OfflineMapFileEntry ->
                            val sourceIdForEntry = when (entry.kind) {
                                "MAPSFORGE_MAP" -> "OFFLINE_MAPSFORGE:${entry.name}"
                                "PMTILES", "SRTM_PMTILES" -> "OFFLINE_PMTILES:${entry.name}"
                                "TILEPACK" -> "OFFLINE_TILEPACK:${entry.name}"
                                "STYLE_JSON" -> "CUSTOM_STYLE:${entry.name}"
                                else -> null
                            }
                            val isActive = sourceIdForEntry != null && settings.selectedMapSourceId == sourceIdForEntry
                            val sizeLabel = formatStorageBytes(entry.sizeBytes)
                            Surface(
                                color = if (isActive) ApexEmeraldGreen.copy(alpha = 0.14f) else TftSurfaceElevated,
                                border = BorderStroke(1.dp, if (isActive) ApexEmeraldGreen else TitaniumBorder),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(entry.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        Text("${entry.kind} • $sizeLabel", color = TelemetryIceCyan, fontSize = 10.sp)
                                    }
                                    if (entry.kind == "MAPSFORGE_MAP") {
                                        TextButton(
                                            onClick = { analyzeAndCacheMapFile(entry.file) },
                                            enabled = !isAnalyzingMap && selectedPoiCategories.isNotEmpty(),
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = tr("Analyze POIs", "POI analýza", "วิเคราะห์ POI"),
                                                color = TelemetryIceCyan,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    if (sourceIdForEntry != null) {
                                        TextButton(
                                            onClick = {
                                                if (isActive) {
                                                    viewModel.updateSettings { it.selectedMapSourceId = "" }
                                                    if (entry.kind == "MAPSFORGE_MAP") viewModel.offlineMapManager.setActiveMapsforgeMapName(null)
                                                } else {
                                                    if (entry.kind == "MAPSFORGE_MAP") viewModel.offlineMapManager.setActiveMapsforgeMapName(entry.name)
                                                    if (entry.kind == "STYLE_JSON") viewModel.offlineMapManager.setActiveCustomStyleName(entry.name)
                                                    viewModel.updateSettings { it.selectedMapSourceId = sourceIdForEntry }
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                if (isActive) tr("✓ Active", "✓ Aktívna", "✓ ใช้งานอยู่") else tr("Activate", "Aktivovať", "เปิดใช้งาน"),
                                                color = if (isActive) ApexEmeraldGreen else WarningGold,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    IconButton(onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                viewModel.offlineMapManager.deleteLocalMapEntry(entry)
                                            }
                                            if (isActive) viewModel.updateSettings { it.selectedMapSourceId = "" }
                                            localFiles = withContext(Dispatchers.IO) {
                                                viewModel.offlineMapManager.listLocalMapEntries()
                                            }
                                            viewModel.reloadPassiveOverlays()
                                        }
                                    }) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = tr("Delete offline map", "Odstrániť offline mapu", "ลบแผนที่ออฟไลน์"),
                                            tint = RedlineCrimson,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 1b. ANALYZE MAPS & SAVE / DOWNLOAD POIs OF CHOICE
            val localMapsforgeEntries = remember(localFiles) {
                localFiles.filter { it.kind == "MAPSFORGE_MAP" }
            }
            val selectedCountryLabel = selectedCountry.name(appLang)
            Card(
                colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
                border = BorderStroke(1.dp, ApexEmeraldGreen.copy(alpha = 0.6f)),
                shape = RoundedCornerShape(10.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = tr(
                            "ANALYZE MAPS & SAVE / DOWNLOAD POIs OF CHOICE",
                            "ANALÝZA MÁP A ULOŽENIE / STIAHNUTIE POI",
                            "วิเคราะห์แผนที่ & บันทึก / ดาวน์โหลดสถานที่ที่เลือก"
                        ),
                        color = ApexEmeraldGreen,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OsmPoiCategory.entries.forEach { cat ->
                            val selected = cat in selectedPoiCategories
                            val pinCat = MapPinCategory.fromOsmCategory(cat)
                            val catColor = parsePinColor(pinCat.badgeColorHex)
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    selectedPoiCategories = if (selected) {
                                        selectedPoiCategories - cat
                                    } else {
                                        selectedPoiCategories + cat
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = pinCat.composeIcon(),
                                        contentDescription = null,
                                        tint = catColor,
                                        modifier = Modifier.size(14.dp)
                                    )
                                },
                                label = { Text(cat.localizedLabel(appLang), fontSize = 11.sp) }
                            )
                        }
                    }

                    // Offline POI Cache Distance (5–200 km)
                    val poiRadiusKm = settings.poiOfflineDownloadRadiusKm
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = trRes(R.string.nav_offline_poi_distance).uppercase(Locale.US),
                            color = RacingAmberPrimary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "$poiRadiusKm km",
                            color = TelemetryIceCyan,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(5, 10, 25, 50, 100, 200).forEach { km ->
                            FilterChip(
                                selected = poiRadiusKm == km,
                                onClick = {
                                    viewModel.updateSettings { it.poiOfflineDownloadRadiusKm = km }
                                },
                                label = { Text("$km km", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                            )
                        }
                    }
                    Text(
                        text = trRes(R.string.nav_offline_poi_sources_hint),
                        color = Color.LightGray,
                        fontSize = 10.sp
                    )

                    if (isAnalyzingMap) {
                        LinearProgressIndicator(
                            progress = { mapAnalysisProgress },
                            modifier = Modifier.fillMaxWidth(),
                            color = TelemetryIceCyan
                        )
                    }
                    mapAnalysisStatus?.let { status ->
                        Text(
                            text = status,
                            color = TelemetryIceCyan,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    poiDownloadSummary?.let { summary ->
                        val sourcesText = summary.sourcesUsed.joinToString(", ").ifBlank {
                            tr("Local cache", "Lokálna cache", "แคชในเครื่อง")
                        }
                        Surface(
                            color = ApexEmeraldGreen.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, ApexEmeraldGreen.copy(alpha = 0.55f)),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = tr(
                                        "${summary.totalPoisCached} unique POIs • ${summary.duplicatesRemovedCount} duplicates merged",
                                        "${summary.totalPoisCached} unikátnych POI • ${summary.duplicatesRemovedCount} zlúčených duplicít",
                                        "สถานที่ที่ไม่ซ้ำ ${summary.totalPoisCached} แห่ง • รวมรายการซ้ำ ${summary.duplicatesRemovedCount} รายการ"
                                    ),
                                    color = ApexEmeraldGreen,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = tr("Sources: $sourcesText", "Zdroje: $sourcesText", "แหล่งข้อมูล: $sourcesText"),
                                    color = TelemetryIceCyan,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                    mapAnalysisResult?.let { analysis ->
                        if (analysis.countsByCategory.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                analysis.countsByCategory.forEach { (cat, count) ->
                                    val pinCat = MapPinCategory.fromOsmCategory(cat)
                                    val catColor = parsePinColor(pinCat.badgeColorHex)
                                    Surface(
                                        color = catColor.copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, catColor.copy(alpha = 0.6f)),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = "${cat.localizedLabel(appLang)}: $count",
                                            color = Color.White,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val activeMapEntry = remember(localMapsforgeEntries, settings.selectedMapSourceId) {
                        val activeName = settings.selectedMapSourceId.removePrefix("OFFLINE_MAPSFORGE:")
                        localMapsforgeEntries.firstOrNull { it.name == activeName }
                            ?: localMapsforgeEntries.firstOrNull()
                    }
                    val activeVectorPack = remember(nativePacks, settings.selectedMapSourceId) {
                        val activeRegionId = settings.selectedMapSourceId
                            .takeIf { it.startsWith("OFFLINE_NATIVE_PACK:") }
                            ?.removePrefix("OFFLINE_NATIVE_PACK:")
                            ?.toLongOrNull()
                        activeRegionId?.let { id -> nativePacks.firstOrNull { it.regionId == id } }
                            ?: nativePacks.firstOrNull { it.isComplete }
                            ?: nativePacks.firstOrNull()
                    }
                    val hasAnalyzableLocalMap = activeMapEntry != null || activeVectorPack != null
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                when {
                                    settings.selectedMapSourceId.startsWith("OFFLINE_NATIVE_PACK:") && activeVectorPack != null ->
                                        analyzeAndCacheVectorPack(activeVectorPack)
                                    activeMapEntry != null ->
                                        analyzeAndCacheMapFile(activeMapEntry.file)
                                    activeVectorPack != null ->
                                        analyzeAndCacheVectorPack(activeVectorPack)
                                }
                            },
                            enabled = hasAnalyzableLocalMap && !isAnalyzingMap && selectedPoiCategories.isNotEmpty(),
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, TelemetryIceCyan)
                        ) {
                            Icon(Icons.Default.Analytics, contentDescription = null, tint = TelemetryIceCyan, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = tr(
                                    "Analyze Local Map & Save POIs",
                                    "Analyzovať mapu a uložiť POI",
                                    "วิเคราะห์แผนที่ในเครื่อง & บันทึก POI"
                                ),
                                color = TelemetryIceCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Button(
                            onClick = {
                                val centerLat = (selectedCountry.north + selectedCountry.south) / 2.0
                                val centerLon = (selectedCountry.east + selectedCountry.west) / 2.0
                                val radiusMeters = settings.poiOfflineDownloadRadiusKm * 1000
                                val cats = selectedPoiCategories.toList()
                                poiDownloadSummary = null
                                enqueueBackgroundDownload(
                                    taskId = "poi_${selectedCountry.code}",
                                    title = appLang.pick(
                                        "POIs: $selectedCountryLabel",
                                        "POI: $selectedCountryLabel",
                                        "สถานที่: $selectedCountryLabel"
                                    )
                                ) { updateProgress ->
                                    val res = viewModel.osmFreeSearchClient.downloadPoisForMapArea(
                                        centerLat = centerLat,
                                        centerLon = centerLon,
                                        radiusMeters = radiusMeters,
                                        categories = cats,
                                        onProgress = { _, status ->
                                            updateProgress(0.5f, status)
                                        }
                                    )
                                    val summary = res.getOrElse { err ->
                                        throw err
                                    }
                                    val sourcesText = summary.sourcesUsed.joinToString(", ")
                                        .ifBlank { appLang.pick("Local cache", "Lokálna cache", "แคชในเครื่อง") }
                                    val doneText = appLang.pick(
                                        "${summary.totalPoisCached} unique POIs (${summary.duplicatesRemovedCount} duplicates merged) • $sourcesText",
                                        "${summary.totalPoisCached} unikátnych POI (${summary.duplicatesRemovedCount} zlúčených duplicít) • $sourcesText",
                                        "สถานที่ที่ไม่ซ้ำ ${summary.totalPoisCached} แห่ง (รวมรายการซ้ำ ${summary.duplicatesRemovedCount}) • $sourcesText"
                                    )
                                    updateProgress(1f, doneText)
                                    withContext(Dispatchers.Main) {
                                        poiDownloadSummary = summary
                                        mapAnalysisStatus = doneText
                                    }
                                    scope.launch { snackbarHostState.showSnackbar(doneText) }
                                }
                            },
                            enabled = selectedPoiCategories.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.DownloadForOffline, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = tr(
                                    "Download POIs for $selectedCountryLabel",
                                    "Stiahnuť POI: $selectedCountryLabel",
                                    "ดาวน์โหลด POI: $selectedCountryLabel"
                                ),
                                color = Color.Black,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }

                    HorizontalDivider(color = TitaniumBorder)

                    // POI Cache Size Limit (16 MB – 4 GB)
                    val maxMb = settings.poiCacheMaxMb
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tr(
                                "POI CACHE SIZE LIMIT (16 MB – 4 GB)",
                                "LIMIT POI CACHE (16 MB – 4 GB)",
                                "จำกัดขนาดแคช POI (16 MB – 4 GB)"
                            ),
                            color = RacingAmberPrimary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (maxMb >= 1024) {
                                String.format(Locale.US, "%.2f GB (%d MB)", maxMb / 1024.0, maxMb)
                            } else {
                                "$maxMb MB"
                            },
                            color = TelemetryIceCyan,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            64 to "64 MB",
                            256 to "256 MB",
                            512 to "512 MB",
                            1024 to "1 GB",
                            2048 to "2 GB",
                            4096 to "4 GB"
                        ).forEach { (presetMb, label) ->
                            FilterChip(
                                selected = maxMb == presetMb,
                                onClick = { updatePoiCacheLimitMb(presetMb) },
                                label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                            )
                        }
                    }
                    Slider(
                        value = maxMb.toFloat().coerceIn(16f, 4096f),
                        onValueChange = { v -> updatePoiCacheLimitMb(v.roundToInt()) },
                        valueRange = 16f..4096f,
                        colors = SliderDefaults.colors(thumbColor = RacingAmberPrimary, activeTrackColor = RacingAmberPrimary)
                    )
                }
            }

            // 2. DOWNLOAD MAP OF ANY COUNTRY WORLDWIDE & VERSION
            Card(
                colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
                border = BorderStroke(1.dp, ApexEmeraldGreen.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(10.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = tr(
                                "DOWNLOAD ANY COUNTRY (${worldwideCatalog.size})",
                                "STIAHNUŤ ĽUBOVOĽNÚ KRAJINU (${worldwideCatalog.size})",
                                "ดาวน์โหลดแผนที่ทุกประเทศ (${worldwideCatalog.size})"
                            ),
                            color = ApexEmeraldGreen,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        if (isRefreshingCatalog) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = ApexEmeraldGreen)
                        }
                    }

                    OutlinedTextField(
                        value = countrySearch,
                        onValueChange = { countrySearch = it },
                        label = {
                            Text(
                                tr(
                                    "Search country (Thailand, Egypt, Slovakia…)",
                                    "Hľadať krajinu (Thajsko, Egypt, Slovensko…)",
                                    "ค้นหาประเทศ (ไทย, อียิปต์, สโลวาเกีย…)"
                                )
                            )
                        },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = TelemetryIceCyan) },
                        trailingIcon = {
                            if (countrySearch.isNotEmpty()) {
                                IconButton(onClick = { countrySearch = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = null, tint = Color.Gray)
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Continent filter chips
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OfflineMapManager.CONTINENT_FILTERS.forEach { cont ->
                            val contLabel = when (cont) {
                                "All" -> tr("All", "Všetky", "ทั้งหมด")
                                "Europe" -> tr("Europe", "Európa", "ยุโรป")
                                "Asia" -> tr("Asia", "Ázia", "เอเชีย")
                                "Africa" -> tr("Africa", "Afrika", "แอฟริกา")
                                "Americas" -> tr("Americas", "Amerika", "อเมริกา")
                                "Oceania" -> tr("Oceania", "Oceánia", "โอเชียเนีย")
                                else -> cont
                            }
                            FilterChip(
                                selected = selectedContinent == cont,
                                onClick = { selectedContinent = cont },
                                label = { Text(contLabel, fontSize = 11.sp) }
                            )
                        }
                    }

                    // Country chips
                    if (filteredCountries.isEmpty()) {
                        Text(
                            tr("No matching country found.", "Krajina nebola nájdená.", "ไม่พบประเทศที่ตรงกัน"),
                            color = Color.Gray,
                            fontSize = 12.sp
                        )
                    } else {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filteredCountries, key = { "${it.code}:${it.region}:${it.nameEn}" }) { country ->
                                val isSelected = country.code == selectedCountry.code
                                FilterChip(
                                    selected = isSelected,
                                    onClick = {
                                        selectedCountry = country
                                        if (selectedVersion == MapDownloadVersion.OPENANDROMAPS_V5 && country.openAndroMapsV5Url == null) {
                                            selectedVersion = MapDownloadVersion.MAPSFORGE_V5
                                        } else if (selectedVersion == MapDownloadVersion.OPENANDROMAPS_V4 && country.openAndroMapsV4Url == null) {
                                            selectedVersion = MapDownloadVersion.MAPSFORGE_V5
                                        }
                                    },
                                    label = {
                                        Text(
                                            text = country.name(appLang),
                                            fontSize = 11.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    }
                                )
                            }
                        }
                    }

                    // Version / Edition selector
                    Text(
                        text = tr("MAP VERSION / EDITION", "VERZIA / EDÍCIA MAPY", "เวอร์ชัน / รูปแบบแผนที่"),
                        color = Color.LightGray,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        MapDownloadVersion.entries.forEach { ver ->
                            val available = when (ver) {
                                MapDownloadVersion.OPENANDROMAPS_V5 -> selectedCountry.openAndroMapsV5Url != null
                                MapDownloadVersion.OPENANDROMAPS_V4 -> selectedCountry.openAndroMapsV4Url != null
                                else -> true
                            }
                            FilterChip(
                                selected = selectedVersion == ver,
                                enabled = available,
                                onClick = { selectedVersion = ver },
                                label = {
                                    Text(
                                        text = ver.label(appLang),
                                        fontSize = 11.sp
                                    )
                                }
                            )
                        }
                    }

                    // Selected country + version card
                    Surface(
                        color = TftSurfaceElevated,
                        border = BorderStroke(1.dp, TitaniumBorder),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val countryLabel = selectedCountry.name(appLang)
                            val versionLabel = selectedVersion.label(appLang)
                            val versionSub = selectedVersion.subtitle(appLang)
                            Text("$countryLabel (${selectedCountry.region}) • $versionLabel", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(versionSub, color = Color.Gray, fontSize = 11.sp)
                            val isVectorPackVersion = selectedVersion == MapDownloadVersion.OUTDOOR_TOURING ||
                                selectedVersion == MapDownloadVersion.OPENFREEMAP_VECTOR ||
                                selectedVersion == MapDownloadVersion.OPENFREEMAP_BRIGHT ||
                                selectedVersion == MapDownloadVersion.OPENFREEMAP_POSITRON
                            if (isVectorPackVersion) {
                                val resolvedMaxZ = OfflineMapManager.resolveVectorPackMaxZoom(
                                    north = selectedCountry.north,
                                    south = selectedCountry.south,
                                    east = selectedCountry.east,
                                    west = selectedCountry.west,
                                    minZoom = 5.0,
                                    requestedMaxZoom = 13.0
                                ).toInt()
                                Text(
                                    text = tr(
                                        "Whole country vector map • z5–z$resolvedMaxZ",
                                        "Celá krajina vektorová mapa • z5–z$resolvedMaxZ",
                                        "แผนที่เวกเตอร์ทั้งประเทศ • z5–z$resolvedMaxZ"
                                    ),
                                    color = TelemetryIceCyan,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }

                            if (checkingRemoteInfo) {
                                Text(
                                    tr(
                                        "Checking server version & size…",
                                        "Kontrolujem verziu a veľkosť…",
                                        "กำลังตรวจสอบเวอร์ชันและขนาดไฟล์บนเซิร์ฟเวอร์…"
                                    ),
                                    color = TelemetryIceCyan,
                                    fontSize = 11.sp
                                )
                            } else {
                                remoteInfo?.let { info ->
                                    if (info.isAvailable) {
                                        val sizeMb = if (info.contentLengthBytes > 0L) {
                                            String.format(Locale.US, "%.1f MB", info.contentLengthBytes / (1024.0 * 1024.0))
                                        } else tr("Unknown size", "Neznáma veľkosť", "ไม่ทราบขนาด")
                                        val dateStr = info.lastModified ?: tr("Latest release", "Najnovšia verzia", "เวอร์ชันล่าสุด")
                                        Text(
                                            text = "${tr("Version", "Verzia", "เวอร์ชัน")}: $dateStr • $sizeMb",
                                            color = TelemetryIceCyan,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    } else {
                                        Text(
                                            text = tr(
                                                "Server unreachable — check internet connection",
                                                "Server nedostupný — skontrolujte pripojenie",
                                                "ไม่สามารถเชื่อมต่อเซิร์ฟเวอร์ได้ — กรุณาตรวจสอบอินเทอร์เน็ต"
                                            ),
                                            color = WarningGold,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }

                            val dlKey = "${selectedCountry.code}_${selectedVersion.code}"
                            val dlState = fileDownloads[dlKey]
                            val isAlreadyInstalled = viewModel.offlineMapManager.isCountryVersionInstalled(
                                country = selectedCountry,
                                version = selectedVersion,
                                localEntries = localFiles,
                                nativePacks = nativePacks
                            )
                            val isCurrentlyDownloading = viewModel.offlineMapManager.isCountryVersionDownloading(
                                country = selectedCountry,
                                version = selectedVersion,
                                fileDownloads = fileDownloads,
                                nativePacks = nativePacks
                            )
                            fun startCountryDownload(forceRedownload: Boolean) {
                                if (isVectorPackVersion) {
                                    val expectedRegionName = viewModel.offlineMapManager.nativeRegionNameFor(
                                        selectedCountry,
                                        selectedVersion
                                    ) ?: "$countryLabel ($versionLabel)"
                                    enqueueBackgroundDownload(
                                        taskId = dlKey,
                                        title = "$countryLabel ($versionLabel)"
                                    ) { updateProgress ->
                                        val res = viewModel.offlineMapManager.downloadCountryMap(
                                            selectedCountry,
                                            selectedVersion,
                                            forceRedownload = forceRedownload
                                        )
                                        if (res.isFailure) {
                                            throw res.exceptionOrNull() ?: IllegalStateException("Download failed")
                                        }
                                        val awaitRes = viewModel.offlineMapManager.awaitNativePackDownload(
                                            regionName = expectedRegionName,
                                            onProgress = updateProgress
                                        )
                                        if (awaitRes.isFailure) {
                                            throw awaitRes.exceptionOrNull() ?: IllegalStateException("Download failed")
                                        }
                                    }
                                    return
                                }
                                enqueueBackgroundDownload(
                                    taskId = dlKey,
                                    title = "$countryLabel ($versionLabel)"
                                ) { updateProgress ->
                                    coroutineScope {
                                        val progressJob = launch {
                                            OfflineMapManager.pmtilesDownloads.collect { map ->
                                                map[dlKey]?.let { st ->
                                                    val pct = (st.progressFraction * 100f).toInt()
                                                    updateProgress(
                                                        st.progressFraction,
                                                        "$countryLabel: $pct%"
                                                    )
                                                }
                                            }
                                        }
                                        try {
                                            val res = viewModel.offlineMapManager.downloadCountryMap(
                                                selectedCountry,
                                                selectedVersion,
                                                forceRedownload = forceRedownload
                                            )
                                            if (res.isFailure) {
                                                throw res.exceptionOrNull() ?: IllegalStateException("Download failed")
                                            }
                                            val entry = res.getOrNull()
                                            if (entry != null && entry.kind == "MAPSFORGE_MAP") {
                                                viewModel.updateSettings { it.selectedMapSourceId = "OFFLINE_MAPSFORGE:${entry.name}" }
                                            }
                                            updateProgress(1f, "$countryLabel: 100%")
                                        } catch (ce: CancellationException) {
                                            viewModel.offlineMapManager.cancelDownload(dlKey)
                                            throw ce
                                        } finally {
                                            progressJob.cancel()
                                        }
                                    }
                                }
                            }
                            if (dlState?.isDownloading == true) {
                                val mbDone = dlState.bytesDownloaded / (1024.0 * 1024.0)
                                val mbTotal = dlState.totalBytes / (1024.0 * 1024.0)
                                val pct = (dlState.progressFraction * 100).toInt()
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = if (dlState.totalBytes > 0L) {
                                            String.format(Locale.US, "%d%% (%.1f / %.1f MB)", pct, mbDone, mbTotal)
                                        } else {
                                            String.format(Locale.US, "%.1f MB", mbDone)
                                        },
                                        color = TelemetryIceCyan,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    TextButton(onClick = { viewModel.offlineMapManager.cancelDownload(dlKey) }) {
                                        Text(trRes(R.string.action_cancel), color = RedlineCrimson, fontSize = 11.sp)
                                    }
                                }
                                LinearProgressIndicator(
                                    progress = { dlState.progressFraction },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else if (dlState?.error != null) {
                                Text(dlState.error, color = RedlineCrimson, fontSize = 11.sp)
                            }

                            Button(
                                onClick = { startCountryDownload(forceRedownload = false) },
                                enabled = !isAlreadyInstalled && !isCurrentlyDownloading,
                                colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = if (isAlreadyInstalled) Icons.Default.Check else Icons.Default.Download,
                                    contentDescription = null,
                                    tint = Color.Black
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = when {
                                        isCurrentlyDownloading -> tr("Downloading…", "Sťahuje sa…", "กำลังดาวน์โหลด…")
                                        isAlreadyInstalled -> tr("✓ Already Downloaded", "✓ Už stiahnuté", "✓ ดาวน์โหลดแล้ว")
                                        else -> tr("Download $countryLabel", "Stiahnuť $countryLabel", "ดาวน์โหลด $countryLabel")
                                    },
                                    color = Color.Black,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (isAlreadyInstalled && !isCurrentlyDownloading) {
                                TextButton(
                                    onClick = { startCountryDownload(forceRedownload = true) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.align(Alignment.End)
                                ) {
                                    Text(
                                        text = tr("Re-download / Update", "Znova stiahnuť / Obnoviť", "ดาวน์โหลดใหม่ / อัปเดต"),
                                        color = RacingAmberPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            if (selectedCountry.brouterSegments.isNotEmpty()) {
                                Text(
                                    text = tr(
                                        "Offline routing grid tiles (.rd5) for $countryLabel:",
                                        "Offline segmenty trasy (.rd5) — 5°×5° sieť:",
                                        "ไทล์โครงข่ายเส้นทางออฟไลน์ (.rd5) สำหรับ $countryLabel:"
                                    ),
                                    color = Color.Gray,
                                    fontSize = 10.sp
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    selectedCountry.brouterSegments.forEach { seg ->
                                        val isInstalled = downloadedSegments.any { it.name.equals(seg, true) }
                                        val desc = describeRd5TileLocalized(seg, appLang)
                                        Surface(
                                            color = CarbonObsidianBg.copy(alpha = 0.7f),
                                            border = BorderStroke(1.dp, if (isInstalled) ApexEmeraldGreen.copy(alpha = 0.7f) else TitaniumBorder),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp).fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = if (isInstalled) "✓ $seg" else seg,
                                                        color = if (isInstalled) ApexEmeraldGreen else Color.White,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 11.sp,
                                                        fontFamily = FontFamily.Monospace
                                                    )
                                                    Text(desc, color = TelemetryIceCyan, fontSize = 10.sp)
                                                }
                                                TextButton(
                                                    onClick = {
                                                        enqueueBackgroundDownload(
                                                            taskId = "rd5_$seg",
                                                            title = seg
                                                        ) { updateProgress ->
                                                            coroutineScope {
                                                                val progressJob = launch {
                                                                    BrouterSegmentManager.downloads.collect { map ->
                                                                        map[seg]?.let { st ->
                                                                            val pct = (st.progressFraction * 100f).toInt()
                                                                            updateProgress(st.progressFraction, "$seg: $pct%")
                                                                        }
                                                                    }
                                                                }
                                                                try {
                                                                    val res = BrouterSegmentManager.downloadSegment(context, seg, forceRedownload = isInstalled)
                                                                    if (res.isFailure) {
                                                                        throw res.exceptionOrNull() ?: IllegalStateException("Download error")
                                                                    }
                                                                    updateProgress(1f, "$seg: 100%")
                                                                } finally {
                                                                    progressJob.cancel()
                                                                }
                                                            }
                                                        }
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                                ) {
                                                    Text(
                                                        text = if (isInstalled) {
                                                            tr("Update", "Obnoviť", "อัปเดต")
                                                        } else {
                                                            tr("Get", "Stiahnuť", "รับ")
                                                        },
                                                        color = RacingAmberPrimary,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold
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

            // 3. Custom Direct URL & MapLibre Offline Packs
            Card(
                colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
                border = BorderStroke(1.dp, TitaniumBorder),
                shape = RoundedCornerShape(10.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = tr(
                            "CUSTOM URL & MAPLIBRE OFFLINE PACKS",
                            "VLASTNÁ URL A MAPLIBRE OFFLINE BALÍKY",
                            "URL กำหนดเอง & ชุดแผนที่ออฟไลน์ MAPLIBRE"
                        ),
                        color = TelemetryIceCyan,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = customMapUrl,
                            onValueChange = { customMapUrl = it },
                            label = {
                                Text(
                                    tr(
                                        "Direct .map / .zip / .pmtiles URL",
                                        "Priama .map / .zip / .pmtiles URL",
                                        "ลิงก์ตรง .map / .zip / .pmtiles"
                                    )
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val trimmed = customMapUrl.trim()
                                if (trimmed.isNotBlank()) {
                                    val customId = "custom_${System.currentTimeMillis()}"
                                    val isPmtiles = trimmed.lowercase().contains(".pmtiles")
                                    val targetName = if (isPmtiles) {
                                        trimmed.substringAfterLast('/').ifBlank { "custom_map.pmtiles" }
                                    } else {
                                        trimmed.substringAfterLast('/').substringBefore('?')
                                            .removeSuffix(".zip").ifBlank { "custom_osm.map" }
                                    }
                                    enqueueBackgroundDownload(
                                        taskId = customId,
                                        title = targetName
                                    ) { updateProgress ->
                                        coroutineScope {
                                            val progressJob = launch {
                                                OfflineMapManager.pmtilesDownloads.collect { map ->
                                                    map[customId]?.let { st ->
                                                        val pct = (st.progressFraction * 100f).toInt()
                                                        updateProgress(st.progressFraction, "$targetName: $pct%")
                                                    }
                                                }
                                            }
                                            try {
                                                val res = if (isPmtiles) {
                                                    viewModel.offlineMapManager.downloadPmtilesFromUrl(
                                                        customId,
                                                        targetName,
                                                        trimmed
                                                    )
                                                } else {
                                                    viewModel.offlineMapManager.downloadMapsforgeFromUrl(
                                                        customId,
                                                        targetName,
                                                        trimmed
                                                    )
                                                }
                                                if (res.isFailure) {
                                                    throw res.exceptionOrNull() ?: IllegalStateException("Download failed")
                                                }
                                                val entry = res.getOrThrow()
                                                if (entry.kind == "MAPSFORGE_MAP") {
                                                    viewModel.updateSettings { it.selectedMapSourceId = "OFFLINE_MAPSFORGE:${entry.name}" }
                                                }
                                                updateProgress(1f, "${entry.name}: 100%")
                                            } catch (ce: CancellationException) {
                                                viewModel.offlineMapManager.cancelDownload(customId)
                                                throw ce
                                            } finally {
                                                progressJob.cancel()
                                            }
                                        }
                                    }
                                }
                            }
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null)
                        }
                    }

                    fileDownloads.values.filter { it.id.startsWith("custom_") && (it.isDownloading || it.error != null) }.forEach { dl ->
                        if (dl.isDownloading) {
                            Text("${dl.filename}: ${(dl.progressFraction * 100).toInt()}%", color = TelemetryIceCyan, fontSize = 11.sp)
                            LinearProgressIndicator(progress = { dl.progressFraction }, modifier = Modifier.fillMaxWidth())
                        } else if (dl.error != null) {
                            Text("${dl.filename}: ${dl.error}", color = RedlineCrimson, fontSize = 11.sp)
                        }
                    }

                    HorizontalDivider(color = TitaniumBorder)
                    Text(
                        text = tr(
                            "Download Large Vector Area Around Me",
                            "Stiahnuť veľkú vektorovú oblasť okolo mňa",
                            "ดาวน์โหลดพื้นที่แผนที่เวกเตอร์ขนาดใหญ่รอบตัวฉัน"
                        ),
                        color = Color.LightGray,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(150, 300).forEach { radiusKm ->
                            OutlinedButton(
                                onClick = {
                                    val activeOnlineVectorSource = when (settings.selectedMapSourceId) {
                                        MapStyleBuilder.SOURCE_OUTDOOR_TOURING,
                                        MapStyleBuilder.SOURCE_OPENFREEMAP_LIBERTY,
                                        MapStyleBuilder.SOURCE_OPENFREEMAP_BRIGHT,
                                        MapStyleBuilder.SOURCE_OPENFREEMAP_POSITRON -> settings.selectedMapSourceId
                                        else -> MapStyleBuilder.SOURCE_OUTDOOR_TOURING
                                    }
                                    val hasValidGps = settings.lastKnownGpsLat.isFinite() &&
                                        settings.lastKnownGpsLon.isFinite() &&
                                        (settings.lastKnownGpsLat != 0.0 || settings.lastKnownGpsLon != 0.0)
                                    val centerLat = if (hasValidGps) {
                                        settings.lastKnownGpsLat
                                    } else {
                                        (selectedCountry.north + selectedCountry.south) / 2.0
                                    }
                                    val centerLon = if (hasValidGps) {
                                        settings.lastKnownGpsLon
                                    } else {
                                        (selectedCountry.east + selectedCountry.west) / 2.0
                                    }
                                    val latDelta = radiusKm / 111.0
                                    val lonDelta = radiusKm / (111.0 * cos(Math.toRadians(centerLat)).coerceAtLeast(0.2))
                                    val nLat = (centerLat + latDelta).coerceIn(-85.0, 85.0)
                                    val sLat = (centerLat - latDelta).coerceIn(-85.0, 85.0)
                                    val eLon = (centerLon + lonDelta).coerceIn(-180.0, 180.0)
                                    val wLon = (centerLon - lonDelta).coerceIn(-180.0, 180.0)
                                    val areaTitle = "Area ${radiusKm}km"
                                    val expectedRegionName = viewModel.offlineMapManager.nativeAreaRegionNameFor(
                                        activeOnlineVectorSource,
                                        areaTitle
                                    ) ?: areaTitle
                                    enqueueBackgroundDownload(
                                        taskId = "vector_area_$radiusKm",
                                        title = areaTitle
                                    ) { updateProgress ->
                                        val res = viewModel.offlineMapManager.downloadActiveOnlineMapArea(
                                            sourceId = activeOnlineVectorSource,
                                            regionName = areaTitle,
                                            north = nLat,
                                            south = sLat,
                                            east = eLon,
                                            west = wLon
                                        )
                                        if (res.isFailure) {
                                            throw res.exceptionOrNull() ?: IllegalStateException("Download failed")
                                        }
                                        val awaitRes = viewModel.offlineMapManager.awaitNativePackDownload(
                                            regionName = expectedRegionName,
                                            onProgress = updateProgress
                                        )
                                        if (awaitRes.isFailure) {
                                            throw awaitRes.exceptionOrNull() ?: IllegalStateException("Download failed")
                                        }
                                    }
                                },
                                border = BorderStroke(1.dp, TelemetryIceCyan.copy(alpha = 0.7f)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = null,
                                    tint = TelemetryIceCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "$radiusKm km",
                                    color = TelemetryIceCyan,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    if (nativePacks.isNotEmpty()) {
                        HorizontalDivider(color = TitaniumBorder)
                        Text(
                            tr(
                                "Active MapLibre Offline Packs",
                                "Aktívne offline MapLibre balíky",
                                "ชุดแผนที่ออฟไลน์ MapLibre ที่ใช้งานอยู่"
                            ),
                            color = Color.LightGray,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        nativePacks.forEach { pack ->
                            val packSourceId = "OFFLINE_NATIVE_PACK:${pack.regionId}"
                            val isPackActive = settings.selectedMapSourceId == packSourceId
                            val packSizeLabel = String.format(Locale.US, "%.1f MB", pack.completedBytes / (1024.0 * 1024.0))
                            Surface(
                                color = if (isPackActive) ApexEmeraldGreen.copy(alpha = 0.14f) else TftSurfaceElevated,
                                border = BorderStroke(1.dp, if (isPackActive) ApexEmeraldGreen else TitaniumBorder),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(pack.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            Text(
                                                text = tr(
                                                    "$packSizeLabel • ${pack.completedResources}/${pack.requiredResources} tiles",
                                                    "$packSizeLabel • ${pack.completedResources}/${pack.requiredResources} dlaždíc",
                                                    "$packSizeLabel • ${pack.completedResources}/${pack.requiredResources} ไทล์"
                                                ),
                                                color = TelemetryIceCyan,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                        Text(
                                            text = if (pack.isComplete) tr("✓ Ready", "✓ Pripravený", "✓ พร้อมใช้งาน") else "${(pack.progressFraction * 100).toInt()}%",
                                            color = if (pack.isComplete) ApexEmeraldGreen else WarningGold,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    LinearProgressIndicator(progress = { pack.progressFraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        TextButton(
                                            onClick = {
                                                viewModel.updateSettings {
                                                    it.selectedMapSourceId = if (isPackActive) "" else packSourceId
                                                }
                                            }
                                        ) {
                                            Text(
                                                text = if (isPackActive) tr("✓ Active", "✓ Aktívna", "✓ ใช้งานอยู่") else tr("Activate", "Aktivovať", "เปิดใช้งาน"),
                                                color = if (isPackActive) ApexEmeraldGreen else WarningGold,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        TextButton(
                                            onClick = { analyzeAndCacheVectorPack(pack) },
                                            enabled = !isAnalyzingMap && selectedPoiCategories.isNotEmpty()
                                        ) {
                                            Text(
                                                text = tr("Analyze POIs", "Analyzovať POI", "วิเคราะห์ POI"),
                                                color = TelemetryIceCyan
                                            )
                                        }
                                        TextButton(
                                            onClick = {
                                                if (!pack.isActive && !pack.isComplete) {
                                                    enqueueBackgroundDownload(
                                                        taskId = "native_pack_${pack.regionId}",
                                                        title = pack.name
                                                    ) { updateProgress ->
                                                        viewModel.offlineMapManager.setNativePackPaused(pack.regionId, false)
                                                        val awaitRes = viewModel.offlineMapManager.awaitNativePackDownload(
                                                            pack.name,
                                                            updateProgress
                                                        )
                                                        if (awaitRes.isFailure) {
                                                            throw awaitRes.exceptionOrNull() ?: IllegalStateException("Download failed")
                                                        }
                                                    }
                                                } else {
                                                    viewModel.offlineMapManager.setNativePackPaused(pack.regionId, pack.isActive)
                                                }
                                            }
                                        ) {
                                            Text(if (pack.isActive) tr("Pause", "Pozastaviť", "หยุดชั่วคราว") else tr("Resume", "Pokračovať", "ทำต่อ"))
                                        }
                                        TextButton(onClick = { viewModel.offlineMapManager.deleteNativePack(pack.regionId) }) {
                                            Text(trRes(R.string.action_delete), color = RedlineCrimson)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. BRouter 5x5 .rd5 Routing Segments (auto-downloaded on route, or manual manage)
            Card(
                colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
                border = BorderStroke(1.dp, TitaniumBorder),
                shape = RoundedCornerShape(10.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = tr(
                            "BROUTER OFFLINE ROUTING DATA (.RD5)",
                            "BROUTER OFFLINE DÁTA TRÁS (.RD5)",
                            "ข้อมูลเส้นทางออฟไลน์ BROUTER (.RD5)"
                        ),
                        color = RacingAmberPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Surface(
                        color = TftSurfaceElevated,
                        border = BorderStroke(1.dp, TelemetryIceCyan.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = tr(
                                    "What do .rd5 filenames mean?",
                                    "Čo znamenajú názvy .rd5 súborov?",
                                    "ชื่อไฟล์ .rd5 หมายถึงอะไร?"
                                ),
                                color = TelemetryIceCyan,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            Text(
                                text = tr(
                                    "Each .rd5 file is a 5°×5° (~550×550 km) offline road-graph square named by its south-west corner (E/W longitude + N/S latitude). Larger countries span multiple squares:",
                                    "Každý .rd5 súbor je 5°×5° (~550×550 km) štvorec offline cestnej siete pomenovaný podľa juhozápadného rohu (E/W dĺžka + N/S šírka). Väčšie krajiny pokrýva viac štvorcov:",
                                    "ไฟล์ .rd5 แต่ละไฟล์คือตารางโครงข่ายถนนออฟไลน์ขนาด 5°×5° (~550×550 กม.) ตั้งชื่อตามมุมตะวันตกเฉียงใต้ (ลองจิจูด E/W + ละติจูด N/S) ประเทศขนาดใหญ่จะครอบคลุมหลายช่อง:"
                                ),
                                color = Color.LightGray,
                                fontSize = 11.sp
                            )
                            Text(
                                text = tr(
                                    "• E100_N10.rd5 → 100°E–105°E, 10°N–15°N (Central Thailand / Bangkok)\n• E95_N5.rd5 → 95°E–100°E, 5°N–10°N (Southern Thailand / Phuket)\n• E15_N45.rd5 → 15°E–20°E, 45°N–50°N (Slovakia / Austria / Hungary)",
                                    "• E100_N10.rd5 → 100°E–105°E, 10°N–15°N (Stredné Thajsko / Bangkok)\n• E95_N5.rd5 → 95°E–100°E, 5°N–10°N (Južné Thajsko / Phuket)\n• E15_N45.rd5 → 15°E–20°E, 45°N–50°N (Slovensko / Rakúsko / Maďarsko)",
                                    "• E100_N10.rd5 → 100°E–105°E, 10°N–15°N (ภาคกลางไทย / กรุงเทพฯ)\n• E95_N5.rd5 → 95°E–100°E, 5°N–10°N (ภาคใต้ไทย / ภูเก็ต)\n• E15_N45.rd5 → 15°E–20°E, 45°N–50°N (สโลวาเกีย / ออสเตรีย / ฮังการี)"
                                ),
                                color = WarningGold,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = tr(
                                    "Missing tiles for your route are downloaded automatically before navigation.",
                                    "Chýbajúce štvorce pre vašu trasu sa stiahnu automaticky pred navigáciou.",
                                    "ไฟล์พื้นที่ที่ขาดสำหรับเส้นทางของคุณจะถูกดาวน์โหลดอัตโนมัติก่อนเริ่มนำทาง"
                                ),
                                color = Color.Gray,
                                fontSize = 10.sp
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = customRd5Name,
                            onValueChange = { customRd5Name = it.trim() },
                            label = { Text(tr("Segment (.rd5)", "Segment (.rd5)", "เซกเมนต์ (.rd5)")) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val segName = customRd5Name.trim()
                                if (segName.isNotBlank()) {
                                    val alreadyDownloaded = downloadedSegments.any { it.name.equals(segName, ignoreCase = true) }
                                    if (alreadyDownloaded) {
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                appLang.pick(
                                                    "$segName is already downloaded",
                                                    "$segName je už stiahnutý",
                                                    "ดาวน์โหลด $segName ไว้แล้ว"
                                                )
                                            )
                                        }
                                    } else {
                                        enqueueBackgroundDownload(
                                            taskId = "rd5_$segName",
                                            title = segName
                                        ) { updateProgress ->
                                            coroutineScope {
                                                val progressJob = launch {
                                                    BrouterSegmentManager.downloads.collect { map ->
                                                        map[segName]?.let { st ->
                                                            val pct = (st.progressFraction * 100f).toInt()
                                                            updateProgress(st.progressFraction, "$segName: $pct%")
                                                        }
                                                    }
                                                }
                                                try {
                                                    val res = BrouterSegmentManager.downloadSegment(context, segName)
                                                    if (res.isFailure) {
                                                        throw res.exceptionOrNull() ?: IllegalStateException("Download error")
                                                    }
                                                    updateProgress(1f, "$segName: 100%")
                                                } finally {
                                                    progressJob.cancel()
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = RacingAmberPrimary)
                        ) {
                            Text(tr("Download", "Stiahnuť", "ดาวน์โหลด"), color = Color.White)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val res = BrouterSegmentManager.downloadLookupsDat(context)
                                snackbarHostState.showSnackbar(
                                    if (res.isSuccess) {
                                        appLang.pick(
                                            "Updated lookups.dat",
                                            "lookups.dat aktualizovaný",
                                            "อัปเดต lookups.dat แล้ว"
                                        )
                                    } else {
                                        res.exceptionOrNull()?.message
                                            ?: appLang.pick("lookups.dat error", "Chyba lookups.dat", "เกิดข้อผิดพลาดกับ lookups.dat")
                                    }
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            tr(
                                "Update BRouter lookups.dat",
                                "Aktualizovať BRouter lookups.dat",
                                "อัปเดต BRouter lookups.dat"
                            ),
                            color = TelemetryIceCyan,
                            fontSize = 11.sp
                        )
                    }
                    rd5Downloads.values.filter { it.isDownloading }.forEach { dl ->
                        Text("${dl.filename}: ${(dl.progressFraction * 100).toInt()}%", color = TelemetryIceCyan, fontSize = 11.sp)
                        LinearProgressIndicator(progress = { dl.progressFraction }, modifier = Modifier.fillMaxWidth())
                    }
                    downloadedSegments.forEach { seg ->
                        val desc = describeRd5TileLocalized(seg.name, appLang)
                        val segBytes = downloadedSegmentSizes[seg.absolutePath] ?: 0L
                        val segSizeLabel = String.format(Locale.US, "%.1f MB", segBytes / (1024.0 * 1024.0))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${seg.name} ($segSizeLabel)", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                Text(desc, color = TelemetryIceCyan, fontSize = 10.sp)
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    val (segs, segSizes) = withContext(Dispatchers.IO) {
                                        BrouterSegmentManager.deleteSegment(context, seg.name)
                                        val files = BrouterSegmentManager.listDownloadedSegments(context)
                                        files to files.associate { it.absolutePath to it.length() }
                                    }
                                    downloadedSegments = segs
                                    downloadedSegmentSizes = segSizes
                                }
                            }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = tr("Delete .rd5 segment", "Odstrániť .rd5 segment", "ลบไฟล์ .rd5"),
                                    tint = RedlineCrimson
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showMbtilesUnsupportedDialog) {
        AlertDialog(
            onDismissRequest = { showMbtilesUnsupportedDialog = false },
            containerColor = TftSurfaceDark,
            title = { Text(".mbtiles", color = WarningGold, fontWeight = FontWeight.Bold) },
            text = { Text(trRes(R.string.maps_mbtiles_unsupported), color = Color.White) },
            confirmButton = {
                TextButton(onClick = { showMbtilesUnsupportedDialog = false }) {
                    Text("OK", color = RacingAmberPrimary)
                }
            }
        )
    }
}

private fun formatStorageBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
        safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
        else -> "${safe / 1024L} KB"
    }
}

private fun parsePinColor(hex: String): Color = try {
    Color(android.graphics.Color.parseColor(hex))
} catch (_: Exception) {
    TelemetryIceCyan
}

private fun OsmPoiCategory.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.TH -> when (this) {
        OsmPoiCategory.FUEL -> "ปั๊มน้ำมัน"
        OsmPoiCategory.CAFE -> "กาแฟ / คาเฟ่"
        OsmPoiCategory.RESTAURANT -> "อาหาร"
        OsmPoiCategory.HOTEL -> "โรงแรม"
        OsmPoiCategory.VIEWPOINT -> "จุดชมวิว"
        OsmPoiCategory.SIGHTS -> "สถานที่ท่องเที่ยว"
        OsmPoiCategory.MOTO_SHOP -> "ร้าน / ซ่อมมอเตอร์ไซค์"
        OsmPoiCategory.PARKING -> "ที่จอดรถ"
        OsmPoiCategory.HOSPITAL -> "โรงพยาบาล / การแพทย์"
    }
    AppLang.SK -> label(true)
    AppLang.EN -> label(false)
}

private fun describeRd5TileLocalized(filename: String, appLang: AppLang): String {
    if (appLang != AppLang.TH) {
        return BrouterSegmentManager.describeRd5Tile(filename, appLang == AppLang.SK)
    }
    val info = BrouterSegmentManager.parseRd5TileInfo(filename) ?: return filename
    val regionTh = when (filename.trim().uppercase(Locale.US)) {
        "E15_N45.RD5" -> "สโลวาเกีย / ออสเตรีย / ฮังการี / บอลข่านเหนือ"
        "E20_N45.RD5" -> "สโลวาเกียตะวันออก / โรมาเนีย / ฮังการีตะวันออก"
        "E10_N45.RD5" -> "เทือกเขาแอลป์ / ออสเตรียตะวันตก / อิตาลีเหนือ / เยอรมนีใต้"
        "E15_N50.RD5" -> "โปแลนด์ / เช็กเหนือ / เยอรมนีตะวันออก"
        "E100_N10.RD5" -> "ภาคกลางไทย / กรุงเทพฯ / อ่าวไทย"
        "E95_N5.RD5" -> "ภาคใต้ไทย / ภูเก็ต / ชายฝั่งอันดามัน"
        "E95_N15.RD5" -> "ภาคเหนือไทย / เชียงใหม่ / แม่ฮ่องสอน"
        "E100_N15.RD5" -> "ภาคอีสานไทย / ชายแดนลาว"
        "E30_N30.RD5" -> "อียิปต์เหนือ / ไคโร / ดินดอนสามเหลี่ยมปากแม่น้ำไนล์ / ไซนาย"
        "E30_N25.RD5" -> "อียิปต์กลางและบน / ลักซอร์ / ทะเลแดง"
        "E25_N30.RD5" -> "อียิปต์ตะวันตก / อเล็กซานเดรีย / มาร์ซามาทรูห์"
        "W75_N40.RD5" -> "สหรัฐฯ ตะวันออกเฉียงเหนือ / นิวยอร์ก / นิวอิงแลนด์"
        "E150_S35.RD5" -> "ออสเตรเลียตะวันออกเฉียงใต้ / ซิดนีย์ / แคนเบอร์รา"
        else -> {
            val ns = if (info.southLat >= 0) "เหนือ" else "ใต้"
            val ew = if (info.westLon >= 0) "ตะวันออก" else "ตะวันตก"
            "โครงข่าย 5°×5° (ซีกโลก$ns, $ew)"
        }
    }
    return "$regionTh (${info.coordinateSpanLabel()})"
}
