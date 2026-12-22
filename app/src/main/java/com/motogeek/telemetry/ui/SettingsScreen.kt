package com.motogeek.telemetry.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.car.app.connection.CarConnection
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Observer
import androidx.navigation.NavController
import com.motogeek.telemetry.R
import com.motogeek.telemetry.domain.maintenance.MaintenanceNotificationPolicy
import com.motogeek.telemetry.domain.maps.PersistentStorageManager
import com.motogeek.telemetry.domain.routing.RoutingProfile
import com.motogeek.telemetry.domain.sync.DriveSyncPhase
import com.motogeek.telemetry.domain.sync.DriveSyncScheduler
import com.motogeek.telemetry.domain.toSafeDouble
import com.motogeek.telemetry.domain.toSafeInt
import com.motogeek.telemetry.launcher.LauncherModeManager
import com.motogeek.telemetry.service.*
import com.motogeek.telemetry.ui.theme.*
import com.motogeek.telemetry.worker.AutoWifiOfflineSyncScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(viewModel: MainViewModel, navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val settings by viewModel.settingsSnapshot.collectAsState()
    val activeBike by viewModel.activeMotorcycle.collectAsState()
    val allVehicles by viewModel.allMotorcycles.collectAsState()
    val syncStatus by DriveSyncScheduler.status.collectAsState()
    val appLang = LocalAppLang.current
    val motoTheme = LocalMotoTheme.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isDefaultHome by remember(context) { mutableStateOf(LauncherModeManager.isDefaultHomeApp(context)) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isDefaultHome = LauncherModeManager.isDefaultHomeApp(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var pairedDevices by remember { mutableStateOf<List<PairedBtDeviceInfo>>(emptyList()) }
    var showBtBindDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        pairedDevices = withContext(Dispatchers.IO) {
            BluetoothAutoStartManager.listPairedBluetoothDevices(context)
        }
    }

    val btPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        scope.launch {
            pairedDevices = withContext(Dispatchers.IO) {
                BluetoothAutoStartManager.listPairedBluetoothDevices(context)
            }
        }
    }

    val cdmLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) {
        scope.launch {
            snackbarHostState.showSnackbar(
                appLang.pick("Companion Bluetooth device updated.", "Párovanie Companion Bluetooth zariadenia dokončené.", "อัปเดตอุปกรณ์ Bluetooth Companion แล้ว")
            )
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = trRes(R.string.settings_title),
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
                    TextButton(onClick = { viewModel.toggleAppLanguage() }) {
                        Text(
                            text = "${appLang.flagEmoji} ${appLang.shortLabel}",
                            color = TelemetryIceCyan,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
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

            // 1. UNITS & LOCALIZATION
            SettingsSectionCard(
                title = trRes(R.string.settings_section_units),
                icon = Icons.Default.Straighten,
                accent = TelemetryIceCyan
            ) {
                Text(
                    text = tr(
                        "Database stores canonical metric SI values for GPX & Drive sync consistency.",
                        "Databáza ukladá hodnoty interne v metrických SI jednotkách pre konzistenciu GPX a synchronizácie.",
                        "ฐานข้อมูลเก็บค่าเป็นหน่วยเมตริก SI มาตรฐานเพื่อความสอดคล้องในการซิงค์ GPX และ Drive"
                    ),
                    color = Color.Gray,
                    fontSize = 11.sp
                )
                Spacer(modifier = Modifier.height(10.dp))

                ChipSelectorRow(
                    label = tr("Distance", "Vzdialenosť", "ระยะทาง"),
                    options = DistanceUnit.entries.map { it.label to (settings.distanceUnit == it) },
                    onSelect = { idx -> viewModel.updateSettings { it.distanceUnit = DistanceUnit.entries[idx] } }
                )
                ChipSelectorRow(
                    label = tr("Speed", "Rýchlosť", "ความเร็ว"),
                    options = SpeedUnit.entries.map { it.label to (settings.speedUnit == it) },
                    onSelect = { idx -> viewModel.updateSettings { it.speedUnit = SpeedUnit.entries[idx] } }
                )
                ChipSelectorRow(
                    label = tr("Consumption", "Spotreba", "อัตราสิ้นเปลือง"),
                    options = ConsumptionUnit.entries.map { it.label to (settings.consumptionUnit == it) },
                    onSelect = { idx -> viewModel.updateSettings { it.consumptionUnit = ConsumptionUnit.entries[idx] } }
                )
                ChipSelectorRow(
                    label = tr("Pressure", "Tlak", "แรงดันลมยาง"),
                    options = PressureUnit.entries.map { it.label to (settings.pressureUnit == it) },
                    onSelect = { idx -> viewModel.updateSettings { it.pressureUnit = PressureUnit.entries[idx] } }
                )
                ChipSelectorRow(
                    label = tr("Altitude", "Výška", "ระดับความสูง"),
                    options = AltitudeUnit.entries.map { it.label to (settings.altitudeUnit == it) },
                    onSelect = { idx -> viewModel.updateSettings { it.altitudeUnit = AltitudeUnit.entries[idx] } }
                )
                ChipSelectorRow(
                    label = tr("Temperature", "Teplota", "อุณหภูมิ"),
                    options = TemperatureUnit.entries.map { it.label to (settings.temperatureUnit == it) },
                    onSelect = { idx -> viewModel.updateSettings { it.temperatureUnit = TemperatureUnit.entries[idx] } }
                )
                ChipSelectorRow(
                    label = tr("Language", "Jazyk", "ภาษา"),
                    options = AppLang.entries.map { "${it.flagEmoji} ${it.displayName}" to (appLang == it) },
                    onSelect = { idx -> viewModel.setAppLanguage(AppLang.entries[idx]) }
                )

                var currencyInput by remember(settings.currencySymbol) { mutableStateOf(settings.currencySymbol) }
                OutlinedTextField(
                    value = currencyInput,
                    onValueChange = {
                        currencyInput = it
                        if (it.isNotBlank()) viewModel.updateSettings { p -> p.currencySymbol = it.trim() }
                    },
                    label = { Text(tr("Currency Symbol", "Symbol meny", "สัญลักษณ์สกุลเงิน")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // OFFLINE & DOWNLOAD NETWORK MODE
            SettingsSectionCard(
                title = tr("Offline & Download Network Mode", "Offline režim a sieť sťahovania", "โหมดออฟไลน์และการดาวน์โหลด"),
                icon = Icons.Default.WifiOff,
                accent = WarningGold
            ) {
                SettingsSwitchRow(
                    title = tr(
                        "Full Offline Mode (disable all online map/POI/route traffic)",
                        "Plný offline režim (zakázať online prenos dát)",
                        "โหมดออฟไลน์เต็มรูปแบบ (ปิดการเชื่อมต่อแผนที่/POI/เส้นทางออนไลน์)"
                    ),
                    checked = settings.fullOfflineMode,
                    onCheckedChange = { v -> viewModel.updateSettings { it.fullOfflineMode = v } }
                )
                SettingsSwitchRow(
                    title = tr(
                        "Download maps & POIs on Wi-Fi only",
                        "Sťahovať mapy a POI len cez Wi-Fi",
                        "ดาวน์โหลดแผนที่และ POI ผ่าน Wi-Fi เท่านั้น"
                    ),
                    checked = settings.downloadsWifiOnly,
                    onCheckedChange = { v -> viewModel.updateSettings { it.downloadsWifiOnly = v } }
                )
                SettingsSwitchRow(
                    title = tr(
                        "Auto-download local map & POIs to vault on Wi-Fi",
                        "Automaticky sťahovať lokálnu mapu a POI na Wi-Fi",
                        "ดาวน์โหลดแผนที่และ POI พื้นที่ปัจจุบันอัตโนมัติเมื่อต่อ Wi-Fi"
                    ),
                    checked = settings.autoDownloadOfflineOnWifi,
                    onCheckedChange = { v ->
                        viewModel.updateSettings { it.autoDownloadOfflineOnWifi = v }
                        if (v) {
                            AutoWifiOfflineSyncScheduler.schedulePeriodic(context)
                            AutoWifiOfflineSyncScheduler.enqueueImmediateIfOnWifi(context, force = true)
                        } else {
                            AutoWifiOfflineSyncScheduler.cancelAll(context)
                        }
                    }
                )
            }

            // 2. ACCOUNT, BACKUP & SYNC
            SettingsSectionCard(
                title = trRes(R.string.settings_section_sync),
                icon = Icons.Default.CloudSync,
                accent = ApexEmeraldGreen
            ) {
                val signedAccount = remember { viewModel.googleAuthManager.getSignedInAccount() }
                Text(
                    text = if (signedAccount != null) {
                        "${tr("Google Account", "Google účet", "บัญชี Google")}: ${signedAccount.email} (${syncStatus.phase.name})"
                    } else {
                        tr("Not signed in to Google Account", "Neprihlásený Google účet", "ยังไม่ได้ลงชื่อเข้าใช้บัญชี Google")
                    },
                    color = Color.LightGray,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                SettingsSwitchRow(
                    title = tr(
                        "Auto-sync garage, routes & settings",
                        "Automatický sync garáže, trás a nastavení",
                        "ซิงค์โรงรถ เส้นทาง และการตั้งค่าอัตโนมัติ"
                    ),
                    checked = settings.autoSyncGarageAndRoutes,
                    onCheckedChange = { v ->
                        viewModel.updateSettings { it.autoSyncGarageAndRoutes = v }
                        if (v) {
                            DriveSyncScheduler.schedulePeriodic(context, replaceExisting = true)
                            DriveSyncScheduler.enqueue(context)
                        } else {
                            DriveSyncScheduler.cancel(context)
                        }
                    }
                )
                SettingsSwitchRow(
                    title = tr("Sync on Wi-Fi only", "Synchronizovať len na Wi-Fi", "ซิงค์ผ่าน Wi-Fi เท่านั้น"),
                    checked = settings.syncWifiOnly,
                    onCheckedChange = { v ->
                        viewModel.updateSettings { it.syncWifiOnly = v }
                        DriveSyncScheduler.schedulePeriodic(context, replaceExisting = true)
                    }
                )
                SettingsSwitchRow(
                    title = tr("Auto local safety backup before import", "Automatická lokálna záloha pred importom", "สำรองข้อมูลในเครื่องอัตโนมัติก่อนนำเข้า"),
                    checked = settings.autoBackupBeforeImport,
                    onCheckedChange = { v -> viewModel.updateSettings { it.autoBackupBeforeImport = v } }
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { navController.navigate("offline_backup") },
                        border = BorderStroke(1.dp, TitaniumBorder),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(tr("Backup & Restore", "Záloha a obnova", "สำรองและกู้คืน"), color = Color.White, fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            viewModel.triggerImmediateDriveSync()
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    if (syncStatus.phase == DriveSyncPhase.NEEDS_PERMISSION) {
                                        appLang.pick(
                                            "Authorize Google Drive in Backup screen",
                                            "Povoľte prístup na Drive v obrazovke Zálohy",
                                            "อนุญาต Google Drive ในหน้าจอสำรองข้อมูล"
                                        )
                                    } else {
                                        appLang.pick("Cloud sync queued", "Cloud synchronizácia spustená", "เริ่มคิวซิงค์คลาวด์แล้ว")
                                    }
                                )
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(tr("Sync Now", "Synchronizovať", "ซิงค์ทันที"), color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }

            // 3. AUTO-CONNECT & START (BT / ANDROID AUTO)
            SettingsSectionCard(
                title = trRes(R.string.settings_section_automation),
                icon = Icons.Default.BluetoothConnected,
                accent = RacingAmberPrimary
            ) {
                SettingsSwitchRow(
                    title = tr("Auto-start ride > 20 km/h", "Auto-štart jazdy > 20 km/h", "เริ่มบันทึกอัตโนมัติ > 20 กม./ชม."),
                    checked = settings.autoStartAbove5Kmh,
                    onCheckedChange = { v ->
                        viewModel.updateSettings { it.autoStartAbove5Kmh = v }
                        val serviceState = TelemetryForegroundService.state.value
                        try {
                            if (v) {
                                val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                if (hasFine || hasCoarse) {
                                    ContextCompat.startForegroundService(
                                        context,
                                        Intent(context, TelemetryForegroundService::class.java).apply {
                                            action = TelemetryForegroundService.ACTION_START_MONITORING
                                        }
                                    )
                                }
                            } else if (!serviceState.isRiding) {
                                context.startService(
                                    Intent(context, TelemetryForegroundService::class.java).apply {
                                        action = TelemetryForegroundService.ACTION_STOP_MONITORING
                                    }
                                )
                            } else {
                                context.startService(
                                    Intent(context, TelemetryForegroundService::class.java).apply {
                                        action = TelemetryForegroundService.ACTION_SYNC_PREFS
                                    }
                                )
                            }
                        } catch (_: Exception) {
                        }
                    }
                )
                SettingsSwitchRow(
                    title = tr("Run on Phone Boot", "Spustiť po štarte telefónu", "ทำงานเมื่อเปิดเครื่อง"),
                    checked = settings.startOnBoot,
                    onCheckedChange = { v ->
                        viewModel.updateSettings { it.startOnBoot = v }
                        try {
                            context.startService(
                                Intent(context, TelemetryForegroundService::class.java).apply {
                                    action = TelemetryForegroundService.ACTION_SYNC_PREFS
                                }
                            )
                        } catch (_: Exception) {
                        }
                    }
                )
                SettingsSwitchRow(
                    title = tr("Show one-tap start notification on BT connect", "Notifikácia jedným klikom pri BT pripojení", "แจ้งเตือนเริ่มขับขี่เมื่อเชื่อมต่อ BT"),
                    checked = settings.autoStartOnBluetooth,
                    onCheckedChange = { v -> viewModel.updateSettings { it.autoStartOnBluetooth = v } }
                )

                var pauseSpeedText by remember(settings.autoPauseSpeedKmh) { mutableStateOf(settings.autoPauseSpeedKmh.toString()) }
                OutlinedTextField(
                    value = pauseSpeedText,
                    onValueChange = {
                        pauseSpeedText = it
                        val parsed = it.toSafeDouble(-1.0)
                        if (parsed >= 0.0) viewModel.updateSettings { p -> p.autoPauseSpeedKmh = parsed }
                    },
                    label = { Text(tr("Auto-pause speed threshold (km/h)", "Prah Auto-Pause rýchlosti (km/h)", "เกณฑ์ความเร็วหยุดชั่วคราวอัตโนมัติ (km/h)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = tr(
                        "Bluetooth Vehicle Bindings (${settings.bluetoothBindings.size})",
                        "Väzby Bluetooth na vozidlá (${settings.bluetoothBindings.size})",
                        "การผูกอุปกรณ์ Bluetooth กับรถ (${settings.bluetoothBindings.size})"
                    ),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
                settings.bluetoothBindings.forEach { binding ->
                    val vehicleName = allVehicles.firstOrNull { it.id == binding.vehicleId }?.displayName ?: binding.vehicleId
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(binding.deviceName, color = TelemetryIceCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("→ $vehicleName", color = Color.Gray, fontSize = 11.sp)
                        }
                        IconButton(onClick = { viewModel.updateSettings { it.removeBluetoothBinding(binding.deviceAddress) } }) {
                            Icon(Icons.Default.Delete, contentDescription = tr("Delete", "Vymazať", "ลบ"), tint = RedlineCrimson)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                            ) {
                                btPermLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN))
                            } else {
                                scope.launch {
                                    pairedDevices = withContext(Dispatchers.IO) {
                                        BluetoothAutoStartManager.listPairedBluetoothDevices(context)
                                    }
                                    showBtBindDialog = true
                                }
                            }
                        },
                        border = BorderStroke(1.dp, RacingAmberPrimary),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(tr("Bind Paired BT", "Priradiť BT", "ผูกอุปกรณ์ BT"), color = RacingAmberPrimary, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            BluetoothAutoStartManager.requestCompanionAssociation(
                                context = context,
                                onIntentSenderReady = { sender ->
                                    cdmLauncher.launch(IntentSenderRequest.Builder(sender).build())
                                },
                                onFailure = { err ->
                                    scope.launch { snackbarHostState.showSnackbar(err) }
                                }
                            )
                        },
                        border = BorderStroke(1.dp, TelemetryIceCyan),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(tr("Companion Pair", "Companion BT", "จับคู่ Companion"), color = TelemetryIceCyan, fontSize = 12.sp)
                    }
                }
            }

            // NOTIFICATIONS
            val snoozeMap = remember(settings.maintenanceTaskSnoozeUntilJson) {
                MaintenanceNotificationPolicy.parseSnoozeMap(settings.maintenanceTaskSnoozeUntilJson)
            }
            val sleepingCount = remember(snoozeMap) {
                MaintenanceNotificationPolicy.activeSnoozeCount(snoozeMap)
            }
            SettingsSectionCard(
                title = tr("Notifications", "Upozornenia", "การแจ้งเตือน"),
                icon = Icons.Default.Notifications,
                accent = motoTheme.primary
            ) {
                SettingsSwitchRow(
                    title = tr(
                        "Quiet Service Reminders",
                        "Tiché servisné pripomienky",
                        "การแจ้งเตือนบริการแบบเงียบ"
                    ),
                    checked = settings.maintenanceNotificationsEnabled,
                    onCheckedChange = { v -> viewModel.setMaintenanceNotificationsEnabled(v) }
                )
                SettingsSwitchRow(
                    title = tr(
                        "Allow notifications only when app is open",
                        "Povoliť upozornenia len keď je aplikácia otvorená",
                        "อนุญาตการแจ้งเตือนเฉพาะเมื่อเปิดแอปอยู่"
                    ),
                    checked = settings.notificationsOnlyWhenAppOpen,
                    onCheckedChange = { v -> viewModel.setNotificationsOnlyWhenAppOpen(v) }
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = tr(
                        "Sleeping reminders: $sleepingCount",
                        "Uspané pripomienky: $sleepingCount",
                        "รายการที่พักแจ้งเตือน: $sleepingCount"
                    ),
                    color = if (sleepingCount > 0) motoTheme.secondary else motoTheme.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (sleepingCount > 0) {
                        OutlinedButton(
                            onClick = { viewModel.wakeAllMaintenanceTasks() },
                            border = BorderStroke(1.dp, motoTheme.secondary),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 44.dp)
                        ) {
                            Text(
                                text = tr("Wake All", "Prebudiť všetky", "ปลุกทั้งหมด"),
                                color = motoTheme.secondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                    Button(
                        onClick = { navController.navigate("maintenance") },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = motoTheme.primary,
                            contentColor = motoTheme.onPrimary
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 44.dp)
                    ) {
                        Text(
                            text = tr("Manage Tasks", "Spravovať úlohy", "จัดการรายการ"),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }

            // ANDROID AUTO
            var carConnectionType by remember { mutableIntStateOf(CarConnection.CONNECTION_TYPE_NOT_CONNECTED) }
            DisposableEffect(context) {
                val liveData = CarConnection(context).type
                val observer = Observer<Int> { value ->
                    carConnectionType = value
                }
                liveData.observeForever(observer)
                onDispose {
                    liveData.removeObserver(observer)
                }
            }
            val isSideloaded = remember(context) {
                runCatching {
                    val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
                    } else {
                        @Suppress("DEPRECATION")
                        context.packageManager.getInstallerPackageName(context.packageName)
                    }
                    installer != "com.android.vending"
                }.getOrDefault(false)
            }
            val isCarConnected = carConnectionType == CarConnection.CONNECTION_TYPE_PROJECTION ||
                carConnectionType == CarConnection.CONNECTION_TYPE_NATIVE
            val carStatusText = when (carConnectionType) {
                CarConnection.CONNECTION_TYPE_PROJECTION -> tr(
                    "Connected (Android Auto Projection)",
                    "Pripojené (Android Auto Projection)",
                    "เชื่อมต่อแล้ว (Android Auto Projection)"
                )
                CarConnection.CONNECTION_TYPE_NATIVE -> tr(
                    "Connected (Automotive)",
                    "Pripojené (Automotive OS)",
                    "เชื่อมต่อแล้ว (Automotive OS)"
                )
                else -> tr("Not connected", "Nepripojené", "ไม่ได้เชื่อมต่อ")
            }

            SettingsSectionCard(
                title = tr("Android Auto", "Android Auto", "Android Auto"),
                icon = Icons.Default.DirectionsCar,
                accent = if (isCarConnected) ApexEmeraldGreen else TelemetryIceCyan
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tr("Connection status", "Stav pripojenia", "สถานะการเชื่อมต่อ"),
                        color = Color.LightGray,
                        fontSize = 12.sp
                    )
                    Text(
                        text = carStatusText,
                        color = if (isCarConnected) ApexEmeraldGreen else Color.Gray,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
                if (isSideloaded) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        color = WarningGold.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, WarningGold.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = tr(
                                "Sideloaded APK detected: to show KurveCounter in your car launcher, open Android Auto Settings -> tap Version 10x -> Developer settings -> enable Unknown sources.",
                                "Zistený sideload APK: pre zobrazenie KurveCounter v aute otvorte Nastavenia Android Auto -> 10x ťuknite na Verzia -> Vývojárske nastavenia -> povoľte Neznáme zdroje.",
                                "ตรวจพบการติดตั้งแบบ Sideload: หากต้องการให้ KurveCounter แสดงในรถ ให้เปิด Android Auto Settings -> แตะ Version 10 ครั้ง -> Developer settings -> เปิด Unknown sources"
                            ),
                            color = WarningGold,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                SettingsSwitchRow(
                    title = tr("Auto-switch to Car profile on Android Auto", "Prepnúť profil na Auto pri Android Auto", "สลับเป็นโปรไฟล์รถยนต์อัตโนมัติบน Android Auto"),
                    checked = settings.autoSwitchCarOnAndroidAuto,
                    onCheckedChange = { v -> viewModel.updateSettings { it.autoSwitchCarOnAndroidAuto = v } }
                )
                SettingsSwitchRow(
                    title = tr("Mute turn-by-turn voice guidance", "Stlmiť hlasové pokyny navigácie", "ปิดเสียงนำทางแบบเลี้ยวต่อเลี้ยว"),
                    checked = settings.voiceGuidanceMuted,
                    onCheckedChange = { v -> viewModel.updateSettings { it.voiceGuidanceMuted = v } }
                )
            }

            // 4. NAVIGATION, MAPS & GPX
            SettingsSectionCard(
                title = trRes(R.string.settings_section_navigation),
                icon = Icons.Default.Map,
                accent = TelemetryIceCyan
            ) {
                SettingsSwitchRow(
                    title = tr("Auto-record GPX during navigation", "Automatický GPX záznam pri navigácii", "บันทึก GPX อัตโนมัติระหว่างนำทาง"),
                    checked = settings.autoRecordGpxOnNav,
                    onCheckedChange = { v -> viewModel.updateSettings { it.autoRecordGpxOnNav = v } }
                )
                SettingsSwitchRow(
                    title = tr("Store offline maps on SD Card (if available)", "Ukladať offline mapy na SD kartu", "เก็บแผนที่ออฟไลน์บนการ์ด SD (ถ้ามี)"),
                    checked = settings.useSdCardForMaps,
                    onCheckedChange = { v ->
                        val previous = settings.useSdCardForMaps
                        viewModel.updateSettings { it.useSdCardForMaps = v }
                        if (previous != v) {
                            scope.launch {
                                val movedCount = withContext(Dispatchers.IO) {
                                    PersistentStorageManager.migrateAllPersistentData(
                                        context = context,
                                        fromSdCard = !v,
                                        toSdCard = v
                                    )
                                }
                                val destLabel = if (v) {
                                    appLang.pick("SD Card", "SD kartu", "การ์ด SD")
                                } else {
                                    appLang.pick("Internal storage", "interné úložisko", "ที่เก็บข้อมูลภายใน")
                                }
                                val msg = if (movedCount > 0) {
                                    appLang.pick(
                                        "Migrated $movedCount offline file(s) to $destLabel",
                                        "Presunutých $movedCount offline súborov na $destLabel",
                                        "ย้ายไฟล์ออฟไลน์ $movedCount ไฟล์ไปยัง$destLabel แล้ว"
                                    )
                                } else {
                                    appLang.pick(
                                        "Offline map storage set to $destLabel",
                                        "Úložisko offline máp nastavené na $destLabel",
                                        "ตั้งค่าที่เก็บแผนที่ออฟไลน์เป็น$destLabel แล้ว"
                                    )
                                }
                                snackbarHostState.showSnackbar(msg)
                            }
                        }
                    }
                )
                SettingsSwitchRow(
                    title = tr("Auto-recalculate when off-route", "Automaticky prepočítať pri vybočení", "คำนวณเส้นทางใหม่อัตโนมัติเมื่อออกนอกเส้นทาง"),
                    checked = settings.autoRecalculateRoute,
                    onCheckedChange = { v -> viewModel.updateSettings { it.autoRecalculateRoute = v } }
                )
                SettingsSwitchRow(
                    title = tr("Auto-zoom by speed during navigation", "Automatický zoom podľa rýchlosti pri navigácii", "ซูมอัตโนมัติตามความเร็วระหว่างนำทาง"),
                    checked = settings.autoZoomBySpeed,
                    onCheckedChange = { v -> viewModel.updateSettings { it.autoZoomBySpeed = v } }
                )

                var poiCorridorText by remember(settings.poiDetourThresholdMeters) { mutableStateOf(settings.poiDetourThresholdMeters.toString()) }
                OutlinedTextField(
                    value = poiCorridorText,
                    onValueChange = {
                        poiCorridorText = it
                        val v = it.toSafeInt(-1)
                        if (v >= 100) viewModel.updateSettings { p -> p.poiDetourThresholdMeters = v }
                    },
                    label = { Text(tr("POI corridor / detour threshold (m)", "Prah zachádzky POI (m)", "ระยะเบี่ยงเส้นทางค้นหา POI (ม.)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                var offTrackText by remember(settings.offTrackAlertMeters) { mutableStateOf(settings.offTrackAlertMeters.toString()) }
                OutlinedTextField(
                    value = offTrackText,
                    onValueChange = {
                        offTrackText = it
                        val v = it.toSafeInt(-1)
                        if (v >= 15) viewModel.updateSettings { p -> p.offTrackAlertMeters = v }
                    },
                    label = { Text(tr("Off-track GPX alert threshold (m)", "Upozornenie na opustenie stopy (m)", "ระยะแจ้งเตือนออกนอกเส้นทาง GPX (ม.)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                ChipSelectorRow(
                    label = tr("Default Routing Profile", "Predvolený smerovací profil", "โปรไฟล์เส้นทางเริ่มต้น"),
                    options = RoutingProfile.entries.map {
                        it.name.replace("_", " ") to (settings.defaultRoutingProfile == it.code)
                    },
                    onSelect = { idx -> viewModel.updateSettings { it.defaultRoutingProfile = RoutingProfile.entries[idx].code } }
                )
                Spacer(modifier = Modifier.height(6.dp))
                var googleKey by remember(settings.googlePlacesApiKey) { mutableStateOf(settings.googlePlacesApiKey) }
                OutlinedTextField(
                    value = googleKey,
                    onValueChange = {
                        googleKey = it
                        viewModel.updateSettings { p -> p.googlePlacesApiKey = it }
                    },
                    label = { Text(tr("Google Places / Routes API Key (Optional)", "Google Places / Routes API kľúč (Voliteľné)", "คีย์ API Google Places / Routes (ไม่บังคับ)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                var otmKey by remember(settings.openTripMapApiKey) { mutableStateOf(settings.openTripMapApiKey) }
                OutlinedTextField(
                    value = otmKey,
                    onValueChange = {
                        otmKey = it
                        viewModel.updateSettings { p -> p.openTripMapApiKey = it }
                    },
                    label = { Text(tr("OpenTripMap ODbL API Key (Optional)", "OpenTripMap ODbL API kľúč (Voliteľné)", "คีย์ API OpenTripMap ODbL (ไม่บังคับ)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                var fsqKey by remember(settings.foursquareApiKey) { mutableStateOf(settings.foursquareApiKey) }
                OutlinedTextField(
                    value = fsqKey,
                    onValueChange = {
                        fsqKey = it
                        viewModel.updateSettings { p -> p.foursquareApiKey = it }
                    },
                    label = { Text(tr("Foursquare Places API Key (Optional)", "Foursquare Places API kľúč (Voliteľné)", "คีย์ API Foursquare Places (ไม่บังคับ)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = { navController.navigate("offline_maps") },
                    colors = ButtonDefaults.buttonColors(containerColor = TelemetryIceCyan),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.DownloadForOffline, contentDescription = null, tint = Color.Black)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(tr("Open Offline OSM & BRouter Manager", "Otvoriť správcu offline máp a BRoutera", "เปิดจัดการแผนที่ออฟไลน์ OSM และ BRouter"), color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }

            // APP THEME (BY BIKE TYPE)
            val resolvedAutoTheme = remember(activeBike) {
                BikeTypeThemeResolver.resolveForOverrideOrBike(overrideCode = null, bike = activeBike)
            }
            val currentOverride = remember(settings.appBikeThemeOverride) {
                MotoThemeType.fromCode(settings.appBikeThemeOverride)
            }
            val activeThemeType = currentOverride ?: resolvedAutoTheme
            val activeThemePalette = remember(activeThemeType) {
                MotoThemePalette.forType(activeThemeType)
            }
            SettingsSectionCard(
                title = tr("App Theme (By Bike Type)", "Téma aplikácie (podľa typu motorky)", "ธีมแอป (ตามประเภทรถ)"),
                icon = Icons.Default.Palette,
                accent = activeThemePalette.primary
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (currentOverride == null) {
                                tr(
                                    "Auto (Active Bike): ${activeThemeType.label(appLang)}",
                                    "Auto (Aktívna motorka): ${activeThemeType.label(appLang)}",
                                    "อัตโนมัติ (รถคันปัจจุบัน): ${activeThemeType.label(appLang)}"
                                )
                            } else {
                                tr(
                                    "Manual Override: ${activeThemeType.label(appLang)}",
                                    "Manuálna téma: ${activeThemeType.label(appLang)}",
                                    "กำหนดธีมเอง: ${activeThemeType.label(appLang)}"
                                )
                            },
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = appLang.pick(
                                activeThemeType.taglineEn,
                                activeThemeType.taglineSk,
                                activeThemeType.taglineEn
                            ),
                            color = motoTheme.textMuted,
                            fontSize = 11.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(
                            activeThemePalette.primary,
                            activeThemePalette.secondary,
                            activeThemePalette.tertiary
                        ).forEach { swatch ->
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .background(swatch, CircleShape)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val isAutoSelected = currentOverride == null
                    val autoSwatchPalette = MotoThemePalette.forType(resolvedAutoTheme)
                    FilterChip(
                        selected = isAutoSelected,
                        onClick = { viewModel.updateSettings { it.appBikeThemeOverride = "AUTO" } },
                        leadingIcon = {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .background(autoSwatchPalette.primary, CircleShape)
                            )
                        },
                        label = {
                            Text(
                                text = tr("Auto (Active Bike)", "Auto (Aktívna motorka)", "อัตโนมัติ (รถปัจจุบัน)"),
                                fontSize = 12.sp,
                                fontWeight = if (isAutoSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = motoTheme.surfaceElevated,
                            labelColor = Color.White,
                            selectedContainerColor = autoSwatchPalette.primary.copy(alpha = 0.22f),
                            selectedLabelColor = autoSwatchPalette.primary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isAutoSelected,
                            borderColor = motoTheme.border,
                            selectedBorderColor = autoSwatchPalette.primary
                        )
                    )

                    MotoThemeType.entries.forEach { themeType ->
                        val palette = MotoThemePalette.forType(themeType)
                        val isSelected = currentOverride == themeType
                        FilterChip(
                            selected = isSelected,
                            onClick = { viewModel.updateSettings { it.appBikeThemeOverride = themeType.code } },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .background(palette.primary, CircleShape)
                                )
                            },
                            label = {
                                Text(
                                    text = themeType.label(appLang),
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = motoTheme.surfaceElevated,
                                labelColor = Color.White,
                                selectedContainerColor = palette.primary.copy(alpha = 0.22f),
                                selectedLabelColor = palette.primary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSelected,
                                borderColor = motoTheme.border,
                                selectedBorderColor = palette.primary
                            )
                        )
                    }
                }
            }

            // LAUNCHER & HOME APP
            SettingsSectionCard(
                title = tr("Launcher & Home App", "Launcher a domovská aplikácia", "ตัวเรียกใช้และแอปหน้าหลัก"),
                icon = Icons.Default.Home,
                accent = if (isDefaultHome) ApexEmeraldGreen else motoTheme.primary
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tr("Default Launcher Status", "Stav predvoleného launchera", "สถานะตัวเรียกใช้เริ่มต้น"),
                        color = Color.LightGray,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Surface(
                        color = if (isDefaultHome) ApexEmeraldGreen.copy(alpha = 0.16f) else WarningGold.copy(alpha = 0.16f),
                        border = BorderStroke(
                            1.dp,
                            if (isDefaultHome) ApexEmeraldGreen.copy(alpha = 0.65f) else WarningGold.copy(alpha = 0.65f)
                        ),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (isDefaultHome) {
                                tr("ACTIVE DEFAULT HOME", "AKTÍVNY HLAVNÝ LAUNCHER", "ใช้งานเป็นหน้าหลักแล้ว")
                            } else {
                                tr("NOT DEFAULT", "NIE JE PREDVOLENÝ", "ยังไม่ได้ตั้งเป็นค่าเริ่มต้น")
                            },
                            color = if (isDefaultHome) ApexEmeraldGreen else WarningGold,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = tr(
                        "Set KurveCounter as your Android Home launcher for glove-first cockpit boot, media deck integration, and handlebar key navigation.",
                        "Nastavte KurveCounter ako predvolený Android launcher pre kokpit po štarte, ovládanie médií a tlačidlá na riadidlách.",
                        "ตั้ง KurveCounter เป็นตัวเรียกใช้หน้าหลักของ Android เพื่อเข้าหน้าปัดขับขี่ทันที ควบคุมสื่อ และใช้ปุ่มแฮนด์"
                    ),
                    color = motoTheme.textMuted,
                    fontSize = 11.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { LauncherModeManager.openHomeAppSelector(context) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = motoTheme.primary,
                            contentColor = motoTheme.onPrimary
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 46.dp)
                    ) {
                        Text(
                            text = tr("Select Default Launcher", "Vybrať predvolený launcher", "เลือกตัวเรียกใช้เริ่มต้น"),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                    OutlinedButton(
                        onClick = { navController.navigate("launcher_home") },
                        border = BorderStroke(1.dp, motoTheme.secondary),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 46.dp)
                    ) {
                        Text(
                            text = tr("Open Launcher Cockpit", "Otvoriť Launcher Kokpit", "เปิดหน้าปัด Launcher"),
                            color = motoTheme.secondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { LauncherModeManager.openNotificationListenerSettings(context) },
                        border = BorderStroke(1.dp, motoTheme.border),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 46.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = motoTheme.secondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tr("Media Deck Access", "Prístup k médiám", "สิทธิ์ควบคุมสื่อ"),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                    OutlinedButton(
                        onClick = { LauncherModeManager.openAccessibilitySettings(context) },
                        border = BorderStroke(1.dp, motoTheme.border),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 46.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Gamepad,
                            contentDescription = null,
                            tint = motoTheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tr("Handlebar Keys", "Tlačidlá na riadidlách", "ปุ่มบนแฮนด์"),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }

            // 5. DISPLAY, ORIENTATION & INPUTS
            SettingsSectionCard(
                title = trRes(R.string.settings_section_display),
                icon = Icons.Default.ScreenRotation,
                accent = WarningGold
            ) {
                ChipSelectorRow(
                    label = tr("Orientation Lock", "Zámok orientácie", "ล็อกการหมุนหน้าจอ"),
                    options = OrientationLockMode.entries.map { it.code to (settings.orientationLock == it) },
                    onSelect = { idx -> viewModel.updateSettings { it.orientationLock = OrientationLockMode.entries[idx] } }
                )
                ChipSelectorRow(
                    label = tr("Theme Mode", "Denný / Nočný režim", "โหมดธีม"),
                    options = ThemeMode.entries.map { it.code to (settings.themeMode == it) },
                    onSelect = { idx -> viewModel.updateSettings { it.themeMode = ThemeMode.entries[idx] } }
                )
                SettingsSwitchRow(
                    title = tr("Keep screen on during ride/navigation", "Trvalo rozsvietený displej počas jazdy", "เปิดหน้าจอค้างไว้ขณะขับขี่/นำทาง"),
                    checked = settings.keepScreenOnDuringRide,
                    onCheckedChange = { v -> viewModel.updateSettings { it.keepScreenOnDuringRide = v } }
                )
                SettingsSwitchRow(
                    title = tr("Demo Simulation Mode (Stationary Test)", "Simulačný režim jazdy (bez pohybu)", "โหมดจำลองการขับขี่ (ทดสอบอยู่กับที่)"),
                    checked = settings.simulationModeEnabled,
                    onCheckedChange = { v ->
                        viewModel.updateSettings { it.simulationModeEnabled = v }
                        if (v) viewModel.startDemoMode() else viewModel.stopDemoMode()
                    }
                )
                SettingsSwitchRow(
                    title = tr("100 Hz Fall / Crash Detector & SOS", "Detektor pádu (100 Hz) a SOS maják", "ตรวจจับการล้ม/ชน 100 Hz และ SOS"),
                    checked = settings.crashDetectionEnabled,
                    onCheckedChange = { v -> viewModel.updateSettings { it.crashDetectionEnabled = v } }
                )
                if (settings.crashDetectionEnabled) {
                    var sosPhone by remember(settings.sosContactNumber) { mutableStateOf(settings.sosContactNumber) }
                    OutlinedTextField(
                        value = sosPhone,
                        onValueChange = {
                            sosPhone = it
                            viewModel.updateSettings { p -> p.sosContactNumber = it }
                        },
                        label = { Text(tr("Emergency SOS Phone Number", "Núdzové SOS telefónne číslo", "เบอร์โทรฉุกเฉิน SOS")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
                OutlinedButton(
                    onClick = { navController.navigate("controller_mapping") },
                    border = BorderStroke(1.dp, WarningGold),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Gamepad, contentDescription = null, tint = WarningGold)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(tr("Handlebar BT/HID Controller Mapping", "Mapovanie BT/HID ovládača na riadidlách", "ตั้งค่าปุ่มรีโมท BT/HID บนแฮนด์"), color = WarningGold, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showBtBindDialog) {
        var selectedVehicleId by remember { mutableStateOf(allVehicles.firstOrNull()?.id.orEmpty()) }
        AlertDialog(
            onDismissRequest = { showBtBindDialog = false },
            containerColor = TftSurfaceDark,
            title = { Text(tr("Bind Bluetooth Device to Vehicle", "Priradiť BT zariadenie k vozidlu", "ผูกอุปกรณ์ Bluetooth กับรถ"), color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("Select vehicle:", "Vyberte vozidlo:", "เลือกรถ:"), color = Color.Gray, fontSize = 12.sp)
                    allVehicles.forEach { v ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { selectedVehicleId = v.id }
                        ) {
                            RadioButton(selected = selectedVehicleId == v.id, onClick = { selectedVehicleId = v.id })
                            Text("${v.displayName} (${v.resolvedProfileType().code})", color = Color.White, fontSize = 13.sp)
                        }
                    }
                    HorizontalDivider(color = TitaniumBorder)
                    Text(tr("Paired Bluetooth Devices:", "Spárované BT zariadenia:", "อุปกรณ์ Bluetooth ที่จับคู่แล้ว:"), color = Color.Gray, fontSize = 12.sp)
                    if (pairedDevices.isEmpty()) {
                        Text(tr("No paired devices found (or permission missing).", "Žiadne spárované zariadenia.", "ไม่พบอุปกรณ์ที่จับคู่ (หรือยังไม่ได้รับสิทธิ์)"), color = Color.Gray, fontSize = 12.sp)
                    } else {
                        pairedDevices.forEach { dev ->
                            OutlinedButton(
                                onClick = {
                                    if (selectedVehicleId.isNotBlank()) {
                                        viewModel.updateSettings {
                                            it.bindBluetoothDevice(
                                                BluetoothVehicleBinding(dev.address, dev.name, selectedVehicleId, true)
                                            )
                                        }
                                        showBtBindDialog = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("${dev.name} (${dev.address})", color = TelemetryIceCyan, fontSize = 12.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBtBindDialog = false }) {
                    Text(trRes(R.string.action_cancel), color = Color.Gray)
                }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    accent: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
        border = BorderStroke(1.dp, motoTheme.border)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title.uppercase(),
                    color = accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 0.8.sp
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipSelectorRow(
    label: String,
    options: List<Pair<String, Boolean>>,
    onSelect: (Int) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(text = label, color = Color.LightGray, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEachIndexed { idx, (text, selected) ->
                FilterChip(
                    selected = selected,
                    onClick = { onSelect(idx) },
                    label = { Text(text, fontSize = 12.sp, maxLines = 1) }
                )
            }
        }
    }
}
