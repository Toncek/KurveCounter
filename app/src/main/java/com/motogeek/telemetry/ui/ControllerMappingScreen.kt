package com.motogeek.telemetry.ui

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.motogeek.telemetry.R
import com.motogeek.telemetry.domain.offroad.ControllerAction
import com.motogeek.telemetry.domain.offroad.ControllerContext
import com.motogeek.telemetry.domain.offroad.ControllerKeyBinding
import com.motogeek.telemetry.domain.offroad.KeyEventMapper
import com.motogeek.telemetry.ui.theme.*

private fun ControllerContext.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.EN -> labelEn
    AppLang.SK -> labelSk
    AppLang.TH -> when (this) {
        ControllerContext.GLOBAL_LONG_PRESS -> "ทั้งหมด (กดค้างเท่านั้น)"
        ControllerContext.MAP_VIEW -> "มุมมองแผนที่"
        ControllerContext.ROADBOOK -> "โร้ดบุ๊กและทริปมาสเตอร์"
        ControllerContext.MENUS_DIALOGS -> "เมนูและหน้าต่างโต้ตอบ"
    }
}

private fun ControllerAction.localizedLabel(appLang: AppLang): String = when (appLang) {
    AppLang.EN -> labelEn
    AppLang.SK -> labelSk
    AppLang.TH -> when (this) {
        ControllerAction.ZOOM_IN -> "ซูมเข้า"
        ControllerAction.ZOOM_OUT -> "ซูมออก"
        ControllerAction.PAN_UP -> "เลื่อนขึ้น"
        ControllerAction.PAN_DOWN -> "เลื่อนลง"
        ControllerAction.PAN_LEFT -> "เลื่อนซ้าย"
        ControllerAction.PAN_RIGHT -> "เลื่อนขวา"
        ControllerAction.RECENTER -> "จัดกึ่งกลางแผนที่"
        ControllerAction.RAIN_LOCK_TOGGLE -> "สลับล็อกกันฝน"
        ControllerAction.ROADBOOK_NEXT -> "เลื่อนโร้ดบุ๊กลง"
        ControllerAction.ROADBOOK_PREV -> "เลื่อนโร้ดบุ๊กขึ้น"
        ControllerAction.TRIP1_RESET -> "รีเซ็ต Trip 1"
        ControllerAction.TRIP2_PLUS -> "Trip 2 +0.1 กม."
        ControllerAction.TRIP2_MINUS -> "Trip 2 -0.1 กม."
        ControllerAction.MENU_NEXT -> "เมนูถัดไป / ลง"
        ControllerAction.MENU_PREV -> "เมนูก่อนหน้า / ขึ้น"
        ControllerAction.MENU_CONFIRM -> "ยืนยัน / ตกลง"
        ControllerAction.MENU_BACK -> "กลับ / ยกเลิก"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControllerMappingScreen(viewModel: MainViewModel, navController: NavController) {
    val context = LocalContext.current
    val appLang = LocalAppLang.current
    var selectedContext by remember { mutableStateOf(ControllerContext.MAP_VIEW) }
    var bindings by remember { mutableStateOf(viewModel.keyEventMapper.getBindings()) }
    var showAddDialog by remember { mutableStateOf(false) }

    fun saveAndApply(updated: List<ControllerKeyBinding>) {
        bindings = updated
        viewModel.keyEventMapper.setBindings(updated)
        KeyEventMapper.saveToPrefs(context, updated)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = tr("BT/HID Controller Mapping", "Mapovanie BT/HID ovládača", "ตั้งค่าปุ่มรีโมท BT/HID"),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (!navController.popBackStack()) navController.navigate("settings")
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = trRes(R.string.action_back), tint = RacingAmberPrimary)
                    }
                },
                actions = {
                    IconButton(onClick = { saveAndApply(KeyEventMapper.defaultBindings()) }) {
                        Icon(Icons.Default.Refresh, contentDescription = tr("Reset Defaults", "Obnoviť predvolené", "คืนค่าเริ่มต้น"), tint = TelemetryIceCyan)
                    }
                    IconButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = tr("Add Binding", "Pridať väzbu", "เพิ่มการผูกปุ่ม"), tint = RacingAmberPrimary)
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
        ) {
            Text(
                text = tr(
                    "Map Bluetooth / HID handlebar remote buttons independently per screen context. Global Long Press blocks key repeat on that key.",
                    "Priraďte tlačidlá BT/HID ovládača na riadidlá nezávisle pre každý kontext. Globálne dlhé stlačenie blokuje opakovanie klávesy.",
                    "กำหนดปุ่มรีโมท BT/HID บนแฮนด์แยกตามหน้าจอ กดค้างแบบ Global จะบล็อกการกดซ้ำของปุ่มนั้น"
                ),
                color = Color.Gray,
                fontSize = 11.sp
            )
            Spacer(modifier = Modifier.height(10.dp))

            ScrollableTabRow(
                selectedTabIndex = ControllerContext.entries.indexOf(selectedContext),
                containerColor = TftSurfaceDark,
                contentColor = RacingAmberPrimary,
                edgePadding = 4.dp
            ) {
                ControllerContext.entries.forEach { ctx ->
                    Tab(
                        selected = selectedContext == ctx,
                        onClick = { selectedContext = ctx },
                        text = {
                            Text(
                                text = ctx.localizedLabel(appLang),
                                fontSize = 11.sp,
                                fontWeight = if (selectedContext == ctx) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            val filtered = bindings.filter { it.contextName == selectedContext.name }
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(filtered) { b ->
                    val actionObj = runCatching { ControllerAction.valueOf(b.actionName) }.getOrNull()
                    val actionLabel = actionObj?.localizedLabel(appLang) ?: b.actionName
                    val keyName = KeyEvent.keyCodeToString(b.keyCode).removePrefix("KEYCODE_")
                    val isGlobalBlocked = selectedContext != ControllerContext.GLOBAL_LONG_PRESS &&
                        viewModel.keyEventMapper.hasGlobalLongPress(b.keyCode)

                    Card(
                        colors = CardDefaults.cardColors(containerColor = TftSurfaceDark),
                        border = BorderStroke(1.dp, TitaniumBorder),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(actionLabel, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(
                                    text = "$keyName • ${if (b.triggerOnLongPress) tr("Long Press", "Dlhé stlačenie", "กดค้าง") else tr("Short Press", "Krátke stlačenie", "กดสั้น")} • ${if (b.allowKeyRepeat && !isGlobalBlocked) tr("Repeat ON", "Opakovanie ZAP", "เปิดกดซ้ำ") else tr("No Repeat", "Bez opakovania", "ไม่กดซ้ำ")}",
                                    color = TelemetryIceCyan,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                if (isGlobalBlocked) {
                                    Text(
                                        text = tr("Repeat suppressed by Global Long Press", "Opakovanie potlačené globálnym dlhým stlačením", "ระงับการกดซ้ำโดยการกดค้างแบบ Global"),
                                        color = WarningGold,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                            IconButton(onClick = {
                                saveAndApply(bindings - b)
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = tr("Delete", "Vymazať", "ลบ"), tint = RedlineCrimson)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var capturedKeyCode by remember { mutableIntStateOf(KeyEvent.KEYCODE_DPAD_CENTER) }
        var selectedAction by remember { mutableStateOf(ControllerAction.ZOOM_IN) }
        var isLongPress by remember { mutableStateOf(selectedContext == ControllerContext.GLOBAL_LONG_PRESS) }
        var allowRepeat by remember { mutableStateOf(selectedContext != ControllerContext.GLOBAL_LONG_PRESS) }
        val focusRequester = remember { FocusRequester() }

        LaunchedEffect(Unit) {
            try { focusRequester.requestFocus() } catch (_: Exception) {}
        }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            containerColor = TftSurfaceDark,
            title = { Text(tr("Capture Handlebar Key", "Zachytiť kláves ovládača", "จับปุ่มรีโมทบนแฮนด์"), color = Color.White) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .focusRequester(focusRequester)
                        .focusable()
                        .onPreviewKeyEvent { evt ->
                            val native = evt.nativeKeyEvent
                            if (native.keyCode != KeyEvent.KEYCODE_BACK) {
                                capturedKeyCode = native.keyCode
                                true
                            } else false
                        }
                ) {
                    Surface(
                        color = TftSurfaceElevated,
                        border = BorderStroke(1.dp, RacingAmberPrimary),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Gamepad, contentDescription = null, tint = RacingAmberPrimary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(tr("Press any BT/HID button now", "Stlačte ľubovoľné BT/HID tlačidlo", "กดปุ่ม BT/HID ใดก็ได้ตอนนี้"), color = Color.Gray, fontSize = 11.sp)
                                Text(
                                    KeyEvent.keyCodeToString(capturedKeyCode),
                                    color = TelemetryIceCyan,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }

                    Text(tr("Action:", "Akcia:", "การทำงาน:"), color = Color.LightGray, fontSize = 12.sp)
                    var dropdownExpanded by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(onClick = { dropdownExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(selectedAction.localizedLabel(appLang), color = Color.White)
                        }
                        DropdownMenu(expanded = dropdownExpanded, onDismissRequest = { dropdownExpanded = false }) {
                            ControllerAction.entries.forEach { act ->
                                DropdownMenuItem(
                                    text = { Text(act.localizedLabel(appLang)) },
                                    onClick = {
                                        selectedAction = act
                                        dropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(tr("Long Press Only", "Len dlhé stlačenie", "กดค้างเท่านั้น"), color = Color.White, fontSize = 12.sp)
                        Switch(
                            checked = isLongPress,
                            onCheckedChange = { isLongPress = it },
                            enabled = selectedContext != ControllerContext.GLOBAL_LONG_PRESS
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(tr("Allow Key Repeat", "Povoliť opakovanie", "อนุญาตการกดซ้ำ"), color = Color.White, fontSize = 12.sp)
                        Switch(checked = allowRepeat, onCheckedChange = { allowRepeat = it })
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val newBinding = ControllerKeyBinding(
                            contextName = selectedContext.name,
                            keyCode = capturedKeyCode,
                            actionName = selectedAction.name,
                            triggerOnLongPress = isLongPress,
                            allowKeyRepeat = allowRepeat
                        )
                        val updated = bindings.filterNot {
                            it.contextName == newBinding.contextName &&
                                it.keyCode == newBinding.keyCode &&
                                it.triggerOnLongPress == newBinding.triggerOnLongPress
                        } + newBinding
                        saveAndApply(updated)
                        showAddDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RacingAmberPrimary)
                ) {
                    Text(trRes(R.string.action_save), color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) {
                    Text(trRes(R.string.action_cancel), color = Color.Gray)
                }
            }
        )
    }
}
