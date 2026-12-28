package com.motogeek.telemetry.launcher.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.BuildConfig
import com.motogeek.telemetry.data.local.PlannedRouteEntity
import com.motogeek.telemetry.domain.backup.GoogleAuthManager
import com.motogeek.telemetry.domain.routing.SavedRouteHelper
import com.motogeek.telemetry.domain.sync.DriveSyncPhase
import com.motogeek.telemetry.domain.sync.DriveSyncScheduler
import com.motogeek.telemetry.launcher.DvrBrightnessPolicy
import com.motogeek.telemetry.launcher.DvrBrightnessPreset
import com.motogeek.telemetry.launcher.DvrDriveVideoOffloader
import com.motogeek.telemetry.launcher.DvrHomeLayoutPolicy
import com.motogeek.telemetry.launcher.DvrMapThemeMode
import com.motogeek.telemetry.launcher.DvrSoundEffectManager
import com.motogeek.telemetry.launcher.DvrStoragePolicy
import com.motogeek.telemetry.launcher.DvrWifiPitStopScheduler
import com.motogeek.telemetry.launcher.GoogleMapsNavLauncher
import com.motogeek.telemetry.launcher.InstalledAppsRepository
import com.motogeek.telemetry.launcher.LaunchableAppInfo
import com.motogeek.telemetry.launcher.LauncherModeManager
import com.motogeek.telemetry.launcher.OemDvrBridge
import com.motogeek.telemetry.launcher.OemSystemBridge
import com.motogeek.telemetry.launcher.OemTelemetryState
import com.motogeek.telemetry.launcher.SdHealthLevel
import com.motogeek.telemetry.launcher.ThermalTier
import com.motogeek.telemetry.launcher.VStromSystemWallpaperHelper
import com.motogeek.telemetry.service.DistanceUnit
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.theme.LocalMotoTheme
import com.motogeek.telemetry.worker.AutoWifiOfflineSyncScheduler
import java.util.Locale

@Immutable
private data class KurveShortcut(
    val label: String,
    val route: String? = null,
    val isRideToggle: Boolean = false,
    val isCloudSync: Boolean = false,
    val isClipManager: Boolean = false,
    val isBrightnessPreset: Boolean = false,
    val isMapTheme: Boolean = false,
    val isHomeLayout: Boolean = false,
    val isTpmsSwap: Boolean = false,
    val isAutoSavePr: Boolean = false,
    val isHomeWifi: Boolean = false,
    val isReplayIntro: Boolean = false,
    val isGoogleMapsMode: Boolean = false,
    val isStitchWindow: Boolean = false,
    val isAutoResume: Boolean = false,
    val isNextTheme: Boolean = false
)

/**
 * Full-screen glove-friendly app drawer and KurveCounter shortcut overlay for `dvrLauncher`.
 */
@Composable
fun AppDrawerOverlay(
    isRiding: Boolean,
    onNavigateRoute: (String) -> Unit,
    onToggleRide: () -> Unit,
    onDismiss: () -> Unit,
    savedRoutes: List<PlannedRouteEntity> = emptyList(),
    onStartSavedRoute: ((PlannedRouteEntity) -> Unit)? = null,
    onOpenClipManager: (() -> Unit)? = null,
    onOpenObd: (() -> Unit)? = null,
    onReplayIntro: (() -> Unit)? = null,
    oemState: OemTelemetryState? = null,
    isMediaListenerConnected: Boolean = false,
    initialAllAppsOnly: Boolean = false
) {
    val context = LocalContext.current
    val mm = rememberMmScaler()
    val motoTheme = LocalMotoTheme.current
    val hasOemDvr = remember(context) { LauncherModeManager.hasOemDvrCamera(context) }

    var allAppsOnly by remember(initialAllAppsOnly) { mutableStateOf(initialAllAppsOnly) }
    var searchQuery by remember { mutableStateOf("") }
    var allApps by remember { mutableStateOf<List<LaunchableAppInfo>>(emptyList()) }
    val telemetryPrefs = remember(context) { TelemetryPreferences(context) }
    var brightnessPreset by remember {
        mutableStateOf(DvrBrightnessPolicy.fromCode(telemetryPrefs.dvrBrightnessPreset))
    }
    var mapThemeMode by remember {
        mutableStateOf(DvrMapThemeMode.fromStorage(telemetryPrefs.dvrMapThemeMode))
    }
    var layoutMode by remember {
        mutableStateOf(DvrHomeLayoutPolicy.fromCode(telemetryPrefs.dvrHomeLayoutMode))
    }
    var tpmsSwapped by remember {
        mutableStateOf(telemetryPrefs.dvrTpmsSwapped)
    }
    var autoSavePr by remember {
        mutableStateOf(telemetryPrefs.dvrAutoSaveRecordVideos)
    }
    var homeWifiSsid by remember {
        mutableStateOf(telemetryPrefs.dvrHomeWifiSsid)
    }
    var showHomeWifiDialog by remember { mutableStateOf(false) }
    var homeWifiDraft by remember { mutableStateOf("") }
    var gMapsTravelMode by remember {
        mutableStateOf(telemetryPrefs.dvrGoogleMapsTravelMode)
    }
    var stitchWindowMin by remember {
        mutableIntStateOf(telemetryPrefs.dvrAutoStitchWindowMin)
    }
    var autoResumeEnabled by remember {
        mutableStateOf(telemetryPrefs.dvrAutoResumeEnabled)
    }
    val drawerBgRes = remember(context) {
        context.resources.getIdentifier("vstrom_drawer_bg", "drawable", context.packageName)
    }
    val syncStatus by DriveSyncScheduler.status.collectAsState()
    val pitStopStatus by DvrWifiPitStopScheduler.status.collectAsState()
    val driveStatus by DvrDriveVideoOffloader.status.collectAsState()
    val signedInAccount = remember(syncStatus) {
        GoogleAuthManager(context).getSignedInAccount()
    }
    val cloudSyncLabel = when {
        signedInAccount == null -> "Sign In"
        syncStatus.phase == DriveSyncPhase.NEEDS_PERMISSION -> "Drive Auth"
        syncStatus.phase == DriveSyncPhase.SYNCING -> "Syncing…"
        syncStatus.phase == DriveSyncPhase.SYNCED -> "Synced ✓"
        else -> "Sync Now"
    }

    LaunchedEffect(Unit) {
        DvrDriveVideoOffloader.ensureWifiCallbackRegistered(context)
    }

    LaunchedEffect(context) {
        allApps = InstalledAppsRepository.loadLaunchableApps(context)
    }

    BackHandler(enabled = true) {
        onDismiss()
    }

    val pinnedApps = remember(allApps) {
        InstalledAppsRepository.filterPinnedApps(allApps)
    }
    val filteredApps = remember(allApps, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            allApps
        } else {
            allApps.filter {
                it.label.contains(q, ignoreCase = true) ||
                    it.packageName.contains(q, ignoreCase = true)
            }
        }
    }

    val shortcuts = remember(
        isRiding,
        hasOemDvr,
        cloudSyncLabel,
        brightnessPreset,
        mapThemeMode,
        layoutMode,
        tpmsSwapped,
        autoSavePr,
        homeWifiSsid,
        gMapsTravelMode,
        stitchWindowMin,
        autoResumeEnabled
    ) {
        buildList {
            add(KurveShortcut("Map", route = "map"))
            add(KurveShortcut("Cockpit", route = "cockpit"))
            add(KurveShortcut("Routes", route = "planner"))
            add(
                KurveShortcut(
                    if (homeWifiSsid.isNotBlank()) "Home Wi-Fi ✓" else "Home Wi-Fi",
                    isHomeWifi = true
                )
            )
            add(
                KurveShortcut(
                    if (gMapsTravelMode == GoogleMapsNavLauncher.MODE_DRIVING) "Maps: Car" else "Maps: Moto",
                    isGoogleMapsMode = true
                )
            )
            if (hasOemDvr) {
                add(KurveShortcut("Stitch ${stitchWindowMin}m", isStitchWindow = true))
            }
            add(KurveShortcut("Resume: ${if (autoResumeEnabled) "ON" else "OFF"}", isAutoResume = true))
            if (hasOemDvr) {
                add(KurveShortcut("DVR Clips", isClipManager = true))
                add(KurveShortcut("Auto-Save PR: ${if (autoSavePr) "ON" else "OFF"}", isAutoSavePr = true))
            }
            add(KurveShortcut(brightnessPreset.label, isBrightnessPreset = true))
            add(KurveShortcut("Map: ${mapThemeMode.label}", isMapTheme = true))
            add(KurveShortcut("Layout: ${layoutMode.shortLabel}", isHomeLayout = true))
            if (BuildConfig.IS_DVR_LAUNCHER) {
                add(KurveShortcut("Next Theme", isNextTheme = true))
            }
            if (hasOemDvr) {
                add(KurveShortcut("TPMS: ${if (tpmsSwapped) "F4/R2" else "F2/R4"}", isTpmsSwap = true))
            }
            add(KurveShortcut("Replay Intro", isReplayIntro = true))
            add(KurveShortcut("Offline Maps", route = "offline_maps"))
            add(KurveShortcut("Garage", route = "bike_info"))
            add(KurveShortcut("Service", route = "maintenance"))
            add(KurveShortcut("Settings", route = "settings"))
            add(KurveShortcut(cloudSyncLabel, isCloudSync = true))
            add(KurveShortcut(if (isRiding) "Stop Ride" else "Start Ride", isRideToggle = true))
        }
    }

    val bg = motoTheme.background
    val cardBg = motoTheme.surface

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
    ) {
        if (drawerBgRes != 0) {
            Image(
                painter = painterResource(drawerBgRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(0.18f)
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = mm.h(2.0f), vertical = mm.v(1.2f)),
            verticalArrangement = Arrangement.spacedBy(mm.v(1.0f))
        ) {
        // Top action bar: Search + [SNAP?] + [OBD] + [WI-FI SYNC] + [Home App] + [CLOSE]
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.weight(1f).widthIn(min = 150.dp),
                singleLine = true,
                placeholder = { Text("Search apps...", color = motoTheme.textMuted, fontSize = 14.sp) },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null, tint = motoTheme.secondary)
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear", tint = motoTheme.textPrimary)
                        }
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = motoTheme.textPrimary,
                    unfocusedTextColor = motoTheme.textPrimary,
                    focusedContainerColor = cardBg,
                    unfocusedContainerColor = cardBg,
                    focusedBorderColor = motoTheme.secondary,
                    unfocusedBorderColor = motoTheme.border
                ),
                shape = RoundedCornerShape(mm.v(1.5f))
            )

            if (allAppsOnly) {
                OverlayActionButton(
                    label = "TOOLS",
                    container = motoTheme.surfaceElevated,
                    borderColor = motoTheme.secondary,
                    textColor = motoTheme.secondary,
                    modifier = Modifier.widthIn(min = 96.dp).height(82.dp),
                    onClick = { allAppsOnly = false }
                )
            } else {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (hasOemDvr) {
                        OverlayActionButton(
                            label = "SNAP",
                            container = motoTheme.surfaceElevated,
                            borderColor = motoTheme.primary,
                            textColor = motoTheme.primary,
                            modifier = Modifier.widthIn(min = 84.dp).height(82.dp),
                            onClick = {
                                OemDvrBridge.takeSnapshot(context)
                                Toast.makeText(context, "Photo snapped ✓", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }

                    OverlayActionButton(
                        label = "OBD",
                        container = motoTheme.surfaceElevated,
                        borderColor = motoTheme.secondary,
                        textColor = motoTheme.secondary,
                        modifier = Modifier.widthIn(min = 84.dp).height(82.dp),
                        onClick = {
                            if (onOpenObd != null) {
                                onOpenObd()
                            } else {
                                onDismiss()
                                onNavigateRoute("cockpit")
                            }
                        }
                    )

                    OverlayActionButton(
                        label = if (pitStopStatus.running) "SYNCING..." else "WI-FI SYNC",
                        container = motoTheme.primary,
                        textColor = motoTheme.onPrimary,
                        modifier = Modifier.widthIn(min = 96.dp).height(82.dp),
                        onClick = {
                            DvrWifiPitStopScheduler.enqueueNow(context, force = true)
                            AutoWifiOfflineSyncScheduler.enqueueImmediateIfOnWifi(context, force = true)
                            if (signedInAccount != null) {
                                DriveSyncScheduler.syncNow(context)
                            }
                            val msg = if (NetworkPolicyGuard.isConnectedToWifi(context)) {
                                if (signedInAccount != null) {
                                    "Wi-Fi & cloud sync queued"
                                } else {
                                    "Wi-Fi offline sync queued"
                                }
                            } else {
                                "Connect to Wi-Fi to sync maps & POIs"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    )

                    OverlayActionButton(
                        label = "Home App",
                        container = motoTheme.surfaceElevated,
                        borderColor = motoTheme.accentBorder,
                        textColor = motoTheme.primary,
                        modifier = Modifier.widthIn(min = 96.dp).height(82.dp),
                        onClick = { LauncherModeManager.openHomeAppSelector(context) }
                    )

                    OverlayActionButton(
                        label = "ALL APPS",
                        container = motoTheme.surfaceElevated,
                        borderColor = motoTheme.secondary,
                        textColor = motoTheme.secondary,
                        modifier = Modifier.widthIn(min = 96.dp).height(82.dp),
                        onClick = { allAppsOnly = true }
                    )
                }
            }

            OverlayActionButton(
                label = "CLOSE",
                container = motoTheme.danger,
                modifier = Modifier.widthIn(min = 88.dp).height(82.dp),
                onClick = onDismiss
            )
        }

        if (!allAppsOnly) {
        if (driveStatus.storageQuotaExceeded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(mm.v(1.4f)))
                    .background(Color(0xFF2B0E0E))
                    .border(2.dp, motoTheme.danger, RoundedCornerShape(mm.v(1.4f)))
                    .then(
                        if (onOpenClipManager != null) Modifier.clickable(onClick = onOpenClipManager)
                        else Modifier
                    )
                    .padding(horizontal = mm.h(1.6f), vertical = mm.v(0.9f)),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "DRIVE QUOTA FULL",
                    color = motoTheme.onPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(motoTheme.primary)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
                Text(
                    text = driveStatus.storageQuotaAlert
                        ?: "Google Drive storage quota exceeded — local SD clips preserved. Free Drive space before retrying.",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // KurveCounter shortcut chips
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.2f))
        ) {
            items(shortcuts) { shortcut ->
                val chipColor = when {
                    shortcut.isRideToggle && isRiding -> motoTheme.danger
                    shortcut.isRideToggle -> Color(0xFF1E8E3E)
                    else -> cardBg
                }
                val borderColor = when {
                    shortcut.isRideToggle -> Color.Transparent
                    shortcut.isClipManager -> motoTheme.secondary
                    shortcut.isBrightnessPreset -> when (brightnessPreset) {
                        DvrBrightnessPreset.SUN -> motoTheme.primary
                        DvrBrightnessPreset.NIGHT -> motoTheme.secondary
                        DvrBrightnessPreset.AUTO -> motoTheme.border
                    }
                    shortcut.isMapTheme -> when (mapThemeMode) {
                        DvrMapThemeMode.DAY -> motoTheme.primary
                        DvrMapThemeMode.NIGHT -> motoTheme.secondary
                        DvrMapThemeMode.AUTO -> Color(0xFF34A853)
                    }
                    shortcut.isHomeLayout -> motoTheme.primary
                    shortcut.isNextTheme -> motoTheme.primary
                    shortcut.isTpmsSwap -> if (tpmsSwapped) motoTheme.primary else motoTheme.secondary
                    shortcut.isAutoSavePr -> if (autoSavePr) motoTheme.primary else motoTheme.border
                    shortcut.isHomeWifi -> if (homeWifiSsid.isNotBlank()) Color(0xFF1E8E3E) else motoTheme.border
                    shortcut.isReplayIntro -> motoTheme.primary
                    shortcut.isGoogleMapsMode -> if (gMapsTravelMode == GoogleMapsNavLauncher.MODE_DRIVING) motoTheme.secondary else Color(0xFF34A853)
                    shortcut.isStitchWindow -> motoTheme.secondary
                    shortcut.isAutoResume -> if (autoResumeEnabled) Color(0xFF1E8E3E) else motoTheme.border
                    shortcut.isCloudSync && syncStatus.phase == DriveSyncPhase.SYNCED -> Color(0xFF1E8E3E)
                    shortcut.isCloudSync && (syncStatus.phase == DriveSyncPhase.NEEDS_PERMISSION ||
                        syncStatus.phase == DriveSyncPhase.ACCOUNT_MISMATCH) -> motoTheme.warning
                    shortcut.isCloudSync -> Color(0xFF1A73E8)
                    else -> motoTheme.border
                }
                Box(
                    modifier = Modifier
                        .height(92.dp)
                        .widthIn(min = 88.dp)
                        .clip(RoundedCornerShape(mm.v(1.5f)))
                        .background(chipColor)
                        .border(1.5.dp, borderColor, RoundedCornerShape(mm.v(1.5f)))
                        .clickable {
                            when {
                                shortcut.isRideToggle -> onToggleRide()
                                shortcut.isClipManager -> {
                                    if (onOpenClipManager != null) {
                                        onOpenClipManager()
                                    } else {
                                        onDismiss()
                                        OemDvrBridge.openVideoBrowser(context)
                                    }
                                }
                                shortcut.isBrightnessPreset -> {
                                    val next = DvrBrightnessPolicy.next(brightnessPreset)
                                    telemetryPrefs.dvrBrightnessPreset = next.code
                                    brightnessPreset = next
                                    Toast.makeText(context, next.label, Toast.LENGTH_SHORT).show()
                                }
                                shortcut.isMapTheme -> {
                                    val next = when (mapThemeMode) {
                                        DvrMapThemeMode.AUTO -> DvrMapThemeMode.DAY
                                        DvrMapThemeMode.DAY -> DvrMapThemeMode.NIGHT
                                        DvrMapThemeMode.NIGHT -> DvrMapThemeMode.AUTO
                                    }
                                    telemetryPrefs.dvrMapThemeMode = next.storageValue
                                    mapThemeMode = next
                                    Toast.makeText(context, "Map: ${next.label}", Toast.LENGTH_SHORT).show()
                                }
                                shortcut.isHomeLayout -> {
                                    val next = DvrHomeLayoutPolicy.next(layoutMode)
                                    telemetryPrefs.dvrHomeLayoutMode = next.code
                                    layoutMode = next
                                    Toast.makeText(context, "Layout: ${next.displayName}", Toast.LENGTH_SHORT).show()
                                }
                                shortcut.isNextTheme -> {
                                    val appliedTheme = VStromSystemWallpaperHelper.rotateWallpaperSafely(
                                        context = context,
                                        socTempC = oemState?.socTempC,
                                        force = true
                                    )
                                    val toastText = if (!appliedTheme.isNullOrBlank()) {
                                        "Theme: $appliedTheme"
                                    } else {
                                        "Theme unchanged"
                                    }
                                    Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
                                }
                                shortcut.isTpmsSwap -> {
                                    val next = !tpmsSwapped
                                    telemetryPrefs.dvrTpmsSwapped = next
                                    tpmsSwapped = next
                                    Toast.makeText(
                                        context,
                                        "TPMS: ${if (next) "F4/R2" else "F2/R4"}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                shortcut.isAutoSavePr -> {
                                    val next = !autoSavePr
                                    telemetryPrefs.dvrAutoSaveRecordVideos = next
                                    autoSavePr = next
                                    Toast.makeText(
                                        context,
                                        "Auto-Save PR: ${if (next) "ON" else "OFF"}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                shortcut.isHomeWifi -> {
                                    val ssid = OemSystemBridge.currentWifiSsid(context)
                                    if (ssid != null) {
                                        telemetryPrefs.dvrHomeWifiSsid = ssid
                                        homeWifiSsid = ssid
                                        Toast.makeText(context, "Home Wi-Fi saved: $ssid", Toast.LENGTH_SHORT).show()
                                    } else if (!NetworkPolicyGuard.isConnectedToWifi(context)) {
                                        Toast.makeText(context, "Connect to Wi-Fi first", Toast.LENGTH_SHORT).show()
                                    } else {
                                        homeWifiDraft = homeWifiSsid
                                        showHomeWifiDialog = true
                                    }
                                }
                                shortcut.isReplayIntro -> {
                                    DvrSoundEffectManager.playTestBootSound(context)
                                    onReplayIntro?.invoke()
                                }
                                shortcut.isGoogleMapsMode -> {
                                    val next = if (gMapsTravelMode == GoogleMapsNavLauncher.MODE_DRIVING) {
                                        GoogleMapsNavLauncher.MODE_TWO_WHEELER
                                    } else {
                                        GoogleMapsNavLauncher.MODE_DRIVING
                                    }
                                    telemetryPrefs.dvrGoogleMapsTravelMode = next
                                    gMapsTravelMode = next
                                    Toast.makeText(
                                        context,
                                        if (next == GoogleMapsNavLauncher.MODE_DRIVING) "Maps: Car" else "Maps: Moto",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                shortcut.isStitchWindow -> {
                                    val windows = listOf(30, 60, 120, 240)
                                    val next = windows.firstOrNull { it > stitchWindowMin } ?: windows.first()
                                    telemetryPrefs.dvrAutoStitchWindowMin = next
                                    stitchWindowMin = next
                                    Toast.makeText(context, "Stitch ${next}m", Toast.LENGTH_SHORT).show()
                                }
                                shortcut.isAutoResume -> {
                                    val next = !autoResumeEnabled
                                    telemetryPrefs.dvrAutoResumeEnabled = next
                                    autoResumeEnabled = next
                                    Toast.makeText(
                                        context,
                                        "Resume: ${if (next) "ON" else "OFF"}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                shortcut.isCloudSync -> {
                                    val account = signedInAccount
                                    if (account == null ||
                                        syncStatus.phase == DriveSyncPhase.NEEDS_PERMISSION ||
                                        syncStatus.phase == DriveSyncPhase.ACCOUNT_MISMATCH
                                    ) {
                                        onDismiss()
                                        onNavigateRoute("offline_backup")
                                    } else {
                                        DriveSyncScheduler.syncNow(context)
                                        Toast.makeText(
                                            context,
                                            "Cloud sync triggered (${account.email})",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                                shortcut.route != null -> {
                                    onDismiss()
                                    onNavigateRoute(shortcut.route)
                                }
                            }
                        }
                        .padding(horizontal = mm.h(2.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = shortcut.label,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }

        // V-Strom System Health Strip
        val keysOk = remember(context) {
            runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )?.contains("MotoKeyAccessibilityService") == true
            }.getOrDefault(false)
        }
        val dvrRecording = oemState?.dvrRecording == true
        val socTempC = oemState?.socTempC
        val thermalTier = oemState?.thermalTier ?: ThermalTier.NORMAL
        val cpuHot = (oemState?.cpuTempStatus ?: 0) > 0
        val sdFreeGb = oemState?.sdFreeGb
        val sdHealth = DvrStoragePolicy.classifySdHealth(sdFreeGb)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (hasOemDvr) {
                HealthStripPill(
                    label = if (dvrRecording) "DVR REC" else "DVR OFF",
                    bgColor = if (dvrRecording) Color(0xFF1E8E3E) else motoTheme.surfaceElevated,
                    textColor = Color.White,
                    borderColor = motoTheme.accentBorder
                )
            } else {
                HealthStripPill(
                    label = if (isRiding) "RIDE REC" else "RIDE IDLE",
                    bgColor = if (isRiding) Color(0xFF1E8E3E) else motoTheme.surfaceElevated,
                    textColor = Color.White,
                    borderColor = motoTheme.accentBorder
                )
            }
            HealthStripPill(
                label = if (keysOk) "KEYS OK" else "KEYS OFF",
                bgColor = if (keysOk) Color(0xFF1E8E3E) else motoTheme.warning,
                textColor = if (keysOk) Color.White else Color.Black,
                borderColor = motoTheme.accentBorder,
                modifier = Modifier.heightIn(min = 52.dp).widthIn(min = 104.dp),
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            )
            HealthStripPill(
                label = if (isMediaListenerConnected) "BT MEDIA" else "MEDIA SYNC",
                bgColor = if (isMediaListenerConnected) Color(0xFF1E8E3E) else motoTheme.primary,
                textColor = if (isMediaListenerConnected) Color.White else motoTheme.onPrimary,
                borderColor = motoTheme.accentBorder,
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            )
            val (socBg, socText) = when {
                thermalTier == ThermalTier.HOT || cpuHot -> motoTheme.danger to Color.White
                thermalTier == ThermalTier.WARM -> motoTheme.warning to Color.Black
                else -> motoTheme.surfaceElevated to Color.White
            }
            HealthStripPill(
                label = if (socTempC != null) "SoC ${socTempC}°C" else "SoC --°C",
                bgColor = socBg,
                textColor = socText,
                borderColor = motoTheme.accentBorder
            )
            val (sdBg, sdText) = when (sdHealth) {
                SdHealthLevel.CRITICAL -> motoTheme.danger to Color.White
                SdHealthLevel.LOW -> motoTheme.warning to Color.Black
                SdHealthLevel.OK -> motoTheme.surfaceElevated to Color.White
            }
            HealthStripPill(
                label = if (sdFreeGb != null) String.format(Locale.US, "SD %.1fG", sdFreeGb) else "SD --",
                bgColor = sdBg,
                textColor = sdText,
                borderColor = motoTheme.accentBorder,
                onClick = if (hasOemDvr) {
                    {
                        if (onOpenClipManager != null) {
                            onOpenClipManager()
                        } else {
                            onDismiss()
                            OemDvrBridge.openVideoBrowser(context)
                        }
                    }
                } else null
            )
        }

        // Saved Routes quick-launch strip (synced S22/DVR routes in 1 tap)
        if (savedRoutes.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Saved Routes",
                    color = motoTheme.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f))
                ) {
                    items(savedRoutes, key = { "saved_route_${it.routeId}" }) { route ->
                        val distLabel = UnitFormatter.formatDistance(
                            route.distanceMeters / 1000.0,
                            DistanceUnit.KM
                        )
                        Row(
                            modifier = Modifier.height(92.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .height(92.dp)
                                    .clip(RoundedCornerShape(mm.v(1.4f)))
                                    .background(cardBg)
                                    .border(1.dp, motoTheme.secondary.copy(alpha = 0.6f), RoundedCornerShape(mm.v(1.4f)))
                                    .clickable {
                                        if (onStartSavedRoute != null) {
                                            onStartSavedRoute(route)
                                        } else {
                                            onDismiss()
                                            onNavigateRoute("planner?routeId=${Uri.encode(route.routeId)}")
                                        }
                                    }
                                    .padding(horizontal = mm.h(1.6f)),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(mm.h(0.8f))
                            ) {
                                Text(
                                    text = route.name.ifBlank { "Route" },
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = distLabel,
                                    color = motoTheme.secondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                            Button(
                                onClick = {
                                    val decoded = SavedRouteHelper.decodeSavedRoute(route)
                                    val lastPt = decoded.route.points.lastOrNull()
                                    val lastWp = decoded.route.waypoints.lastOrNull()
                                    val destLat = lastPt?.latitude ?: lastWp?.latitude
                                    val destLon = lastPt?.longitude ?: lastWp?.longitude
                                    val destQuery = lastWp?.name?.takeIf { it.isNotBlank() }
                                        ?: route.name.ifBlank { "Destination" }
                                    if (GoogleMapsNavLauncher.launchTurnByTurn(
                                            context = context,
                                            destLat = destLat,
                                            destLon = destLon,
                                            destQuery = destQuery,
                                            travelMode = gMapsTravelMode
                                        )
                                    ) {
                                        onDismiss()
                                    } else {
                                        Toast.makeText(context, "Google Maps not installed", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier
                                    .width(96.dp)
                                    .height(92.dp),
                                shape = RoundedCornerShape(mm.v(1.4f)),
                                border = BorderStroke(1.5.dp, Color(0xFF34A853)),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF14261C)),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Text(
                                    text = "MAPS",
                                    color = Color(0xFF34A853),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }

        // Pinned riding apps row
        if (pinnedApps.isNotEmpty() && searchQuery.isBlank()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(mm.h(1.2f))
            ) {
                items(pinnedApps, key = { "pinned_${it.packageName}" }) { app ->
                    PinnedAppChip(
                        app = app,
                        cardBg = cardBg,
                        onClick = {
                            if (InstalledAppsRepository.launchPackage(context, app.packageName)) {
                                onDismiss()
                            }
                        }
                    )
                }
            }
        }
        }

        // 5-column installed Android apps grid
        LazyVerticalGrid(
            columns = GridCells.Fixed(5),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(vertical = mm.v(0.8f)),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.2f)),
            verticalArrangement = Arrangement.spacedBy(mm.v(1.2f))
        ) {
            items(filteredApps, key = { it.packageName }) { app ->
                AppGridTile(
                    app = app,
                    cardBg = cardBg,
                    onClick = {
                        if (InstalledAppsRepository.launchPackage(context, app.packageName)) {
                            onDismiss()
                        }
                    }
                )
            }
        }
        }

        if (showHomeWifiDialog) {
            AlertDialog(
                onDismissRequest = { showHomeWifiDialog = false },
                containerColor = motoTheme.surface,
                title = {
                    Text(
                        text = "Home Wi-Fi SSID",
                        color = motoTheme.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Android hid the current Wi-Fi name. Enter your home Wi-Fi SSID manually or clear the saved network.",
                            color = motoTheme.textMuted,
                            fontSize = 13.sp
                        )
                        OutlinedTextField(
                            value = homeWifiDraft,
                            onValueChange = { homeWifiDraft = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = {
                                Text(
                                    text = "e.g. HomeWifi_5G",
                                    color = motoTheme.textMuted
                                )
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = motoTheme.textPrimary,
                                unfocusedTextColor = motoTheme.textPrimary,
                                focusedContainerColor = motoTheme.background,
                                unfocusedContainerColor = motoTheme.background,
                                focusedBorderColor = motoTheme.secondary,
                                unfocusedBorderColor = motoTheme.border
                            )
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val trimmed = homeWifiDraft.trim()
                            if (trimmed.isNotEmpty()) {
                                telemetryPrefs.dvrHomeWifiSsid = trimmed
                                homeWifiSsid = trimmed
                                showHomeWifiDialog = false
                                Toast.makeText(context, "Home Wi-Fi saved: $trimmed", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "Enter a Wi-Fi SSID or tap Clear", Toast.LENGTH_SHORT).show()
                            }
                        }
                    ) {
                        Text("Save", color = motoTheme.primary, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = {
                                telemetryPrefs.dvrHomeWifiSsid = ""
                                homeWifiSsid = ""
                                showHomeWifiDialog = false
                                Toast.makeText(context, "Home Wi-Fi cleared", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Text("Clear", color = motoTheme.danger, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = { showHomeWifiDialog = false }) {
                            Text("Cancel", color = motoTheme.textMuted)
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun HealthStripPill(
    label: String,
    bgColor: Color,
    textColor: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(6.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
    }
}

@Composable
private fun OverlayActionButton(
    label: String,
    container: Color,
    modifier: Modifier = Modifier,
    borderColor: Color? = null,
    textColor: Color? = null,
    onClick: () -> Unit
) {
    val mm = rememberMmScaler()
    val resolvedTextColor = textColor ?: Color.White
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(mm.v(1.5f)),
        border = borderColor?.let { androidx.compose.foundation.BorderStroke(1.5.dp, it) },
        colors = ButtonDefaults.buttonColors(containerColor = container),
        contentPadding = PaddingValues(horizontal = mm.h(1.6f), vertical = 0.dp)
    ) {
        Text(
            text = label,
            color = resolvedTextColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
    }
}

@Composable
private fun PinnedAppChip(
    app: LaunchableAppInfo,
    cardBg: Color,
    onClick: () -> Unit
) {
    val mm = rememberMmScaler()
    val motoTheme = LocalMotoTheme.current
    val iconBitmap = remember(app.packageName, app.icon) {
        app.icon?.toSafeImageBitmap(72)
    }
    Row(
        modifier = Modifier
            .height(mm.v(10.0f))
            .clip(RoundedCornerShape(mm.v(1.5f)))
            .background(cardBg)
            .border(1.dp, motoTheme.primary.copy(alpha = 0.45f), RoundedCornerShape(mm.v(1.5f)))
            .clickable(onClick = onClick)
            .padding(horizontal = mm.h(1.8f)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap,
                contentDescription = app.label,
                modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = app.label,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AppGridTile(
    app: LaunchableAppInfo,
    cardBg: Color,
    onClick: () -> Unit
) {
    val mm = rememberMmScaler()
    val iconBitmap = remember(app.packageName, app.icon) {
        app.icon?.toSafeImageBitmap(96)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(mm.v(1.6f)))
            .background(cardBg)
            .clickable(onClick = onClick)
            .padding(horizontal = mm.h(1.0f), vertical = mm.v(1.4f)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap,
                contentDescription = app.label,
                modifier = Modifier.size(44.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF2B3442)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = app.label.take(1).uppercase(),
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = app.label,
            color = Color(0xFFE0E6ED),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

private fun Drawable.toSafeImageBitmap(sizePx: Int): ImageBitmap? = runCatching {
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, canvas.width, canvas.height)
    draw(canvas)
    bitmap.asImageBitmap()
}.getOrNull()
