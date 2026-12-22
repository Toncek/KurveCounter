package com.motogeek.telemetry.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.motogeek.telemetry.domain.dsp.LeanAngleFilterPolicy
import com.motogeek.telemetry.domain.maintenance.MaintenanceNotificationPolicy
import com.motogeek.telemetry.domain.maintenance.TaskStatus
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.components.ActiveBikeDropdownCard
import com.motogeek.telemetry.ui.components.SegmentedDigitalText
import com.motogeek.telemetry.ui.theme.*

@Composable
fun HomeScreen(viewModel: MainViewModel, navController: NavController) {
    val motoTheme = LocalMotoTheme.current
    val activeBike by viewModel.activeMotorcycle.collectAsState()
    val allBikes by viewModel.allMotorcycles.collectAsState()
    val allTasks by produceState(initialValue = emptyList<com.motogeek.telemetry.data.local.MaintenanceTaskEntity>(), activeBike) {
        activeBike?.let {
            viewModel.repository.getMaintenanceTasksForMotorcycleFlow(it.id).collect { t ->
                value = t
            }
        }
    }
    val serviceLogs by viewModel.currentServiceLogs.collectAsState()
    val fuelStats by viewModel.fuelEconomyStats.collectAsState()
    val tcoStats by viewModel.tcoStats.collectAsState()
    val rides by viewModel.currentRideSessions.collectAsState()
    val telemetryState by viewModel.liveTelemetryState.collectAsState()
    val settings by viewModel.settingsSnapshot.collectAsState()

    // Calculate Maintenance Health
    val evaluatedTasks = remember(activeBike, allTasks, serviceLogs) {
        if (activeBike != null) {
            viewModel.evaluator.evaluate(activeBike!!, allTasks, serviceLogs)
        } else emptyList()
    }

    val snoozeMap = remember(settings.maintenanceTaskSnoozeUntilJson) {
        MaintenanceNotificationPolicy.parseSnoozeMap(settings.maintenanceTaskSnoozeUntilJson)
    }

    val healthCounts = remember(evaluatedTasks, snoozeMap, activeBike?.id) {
        val bikeId = activeBike?.id.orEmpty()
        var overdue = 0
        var dueSoon = 0
        var ok = 0
        var sleeping = 0
        evaluatedTasks.forEach {
            val key = MaintenanceNotificationPolicy.taskKey(bikeId, it.task.taskId)
            val isAsleep = bikeId.isNotEmpty() && MaintenanceNotificationPolicy.isSnoozed(snoozeMap, key)
            if (isAsleep) {
                sleeping++
            }
            when (it.status) {
                TaskStatus.OVERDUE -> if (!isAsleep) overdue++
                TaskStatus.DUE_SOON -> if (!isAsleep) dueSoon++
                TaskStatus.OK -> ok++
            }
        }
        intArrayOf(overdue, dueSoon, ok, sleeping)
    }
    val overdueCount = healthCounts[0]
    val dueSoonCount = healthCounts[1]
    val okCount = healthCounts[2]
    val sleepingCount = healthCounts[3]
    val totalCount = evaluatedTasks.size

    val healthPercent = remember(okCount, totalCount) {
        if (totalCount > 0) ((okCount.toDouble() / totalCount) * 100).toInt() else 100
    }
    val healthColor = when {
        overdueCount > 0 -> RedlineCrimson
        dueSoonCount > 0 -> WarningGold
        else -> ApexEmeraldGreen
    }
    val sleepingSuffix = if (sleepingCount > 0) {
        tr(" • $sleepingCount sleeping", " • $sleepingCount uspaných", " • พัก $sleepingCount")
    } else {
        ""
    }
    val healthText = when {
        overdueCount > 0 -> tr(
            "$overdueCount ${if (overdueCount == 1) "TASK" else "TASKS"} OVERDUE • SERVICE REQUIRED",
            "$overdueCount ${skTaskCountNoun(overdueCount)} PO TERMÍNE • VYŽADUJE SERVIS",
            "เกินกำหนด $overdueCount รายการ • ต้องเข้ารับบริการ"
        )
        dueSoonCount > 0 -> tr(
            "$dueSoonCount ${if (dueSoonCount == 1) "TASK" else "TASKS"} DUE SOON • HEALTH: $healthPercent%",
            "$dueSoonCount ${skTaskCountNoun(dueSoonCount)} ČOSKORO • STAV: $healthPercent%",
            "ใกล้ถึงกำหนด $dueSoonCount รายการ • สภาพ: $healthPercent%"
        )
        else -> tr(
            "SERVICE HEALTH: $healthPercent% • ALL SYSTEMS OK",
            "STAV SERVISU: $healthPercent% • VŠETKO OK",
            "สภาพการบำรุงรักษา: $healthPercent% • ปกติทุกระบบ"
        )
    } + sleepingSuffix

    // Peak lean angles across all recorded rides & formatted KPI values
    val profileCode = activeBike?.vehicleProfileType
    val (maxLeanLeft, maxLeanRight) = remember(rides, profileCode) {
        val left = LeanAngleFilterPolicy.selectPlausibleHistoricalPeak(
            rides.map { it.maxLeanLeftDeg },
            profileCode
        )
        val right = LeanAngleFilterPolicy.selectPlausibleHistoricalPeak(
            rides.map { it.maxLeanRightDeg },
            profileCode
        )
        left to right
    }
    val avgFuelValue = remember(fuelStats.avgLitersPer100Km, settings.consumptionUnit) {
        val converted = UnitFormatter.convertConsumptionFromLPer100Km(
            fuelStats.avgLitersPer100Km,
            settings.consumptionUnit
        )
        if (converted > 0.0) String.format(java.util.Locale.US, "%.1f", converted) else "—"
    }
    val costPerKmValue = remember(tcoStats.costPerKm) {
        if (tcoStats.costPerKm > 0) String.format(java.util.Locale.US, "%.2f", tcoStats.costPerKm) else "—"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(motoTheme.background)
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        // 1. Top Telemetry & Bike Status Banner
        ActiveBikeDropdownCard(
            activeBike = activeBike,
            allBikes = allBikes,
            onBikeSelected = { bikeId -> viewModel.selectActiveMotorcycle(bikeId) },
            onAddNewBike = { viewModel.startNewBikeTutorial() },
            onSyncOdometer = { newKm -> viewModel.updateActiveBikeOdometer(newKm) },
            showOdometer = true
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Live Maintenance Health Status Bar (Clickable -> Maintenance)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { navController.navigate("maintenance") },
            shape = RoundedCornerShape(8.dp),
            color = healthColor.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, healthColor.copy(alpha = 0.6f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(healthColor, RoundedCornerShape(4.dp))
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = healthText,
                        color = healthColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        letterSpacing = 0.5.sp
                    )
                }
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = tr("View Maintenance", "Zobraziť údržbu", "ดูการบำรุงรักษา"),
                    tint = healthColor,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 2. 3-Column Live Mini-KPI Strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MiniKpiCard(
                label = tr("AVG FUEL", "PRIEM. SPOTREBA", "อัตราสิ้นเปลือง"),
                value = avgFuelValue,
                unit = settings.consumptionUnit.label,
                valueColor = motoTheme.secondary,
                modifier = Modifier.weight(1f)
            )
            MiniKpiCard(
                label = tr("PEAK LEAN", "MAX. NÁKLON", "เอียงสูงสุด"),
                value = LeanAngleFilterPolicy.formatPeakPair(maxLeanLeft, maxLeanRight),
                unit = "",
                valueColor = motoTheme.primary,
                modifier = Modifier.weight(1f)
            )
            MiniKpiCard(
                label = tr("COST / KM", "NÁKLADY / KM", "ค่าใช้จ่าย/กม."),
                value = costPerKmValue,
                unit = "${tcoStats.currency}/KM",
                valueColor = motoTheme.tertiary,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 3. Asymmetric Action Bento Grid
        // Primary Wide Hero Card: LAUNCH LIVE COCKPIT
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
            border = BorderStroke(1.5.dp, motoTheme.primary)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = tr("LIVE TELEMETRY COCKPIT", "ŽIVÝ TELEMETRICKÝ KOKPIT", "หน้าปัดเทเลเมทรีสด"),
                            color = motoTheme.textPrimary,
                            fontWeight = FontWeight.Black,
                            fontSize = 15.sp,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 1.sp
                        )
                        val liveStatusText = if (telemetryState.isRiding) {
                            val liveSpeedLabel = UnitFormatter.formatSpeed(telemetryState.currentSpeedKmh, settings.speedUnit)
                            tr(
                                "SESSION ACTIVE • $liveSpeedLabel",
                                "JAZDA AKTÍVNA • $liveSpeedLabel",
                                "กำลังบันทึก • $liveSpeedLabel"
                            )
                        } else {
                            tr(
                                "READY FOR GPS & IMU TRACKING",
                                "PRIPRAVENÉ NA GPS A IMU ZÁZNAM",
                                "พร้อมบันทึก GPS & IMU"
                            )
                        }
                        Text(
                            text = liveStatusText,
                            color = if (telemetryState.isRiding) ApexEmeraldGreen else motoTheme.textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = (if (telemetryState.isRiding) ApexEmeraldGreen else motoTheme.primary).copy(alpha = 0.2f),
                        border = BorderStroke(1.dp, if (telemetryState.isRiding) ApexEmeraldGreen else motoTheme.primary)
                    ) {
                        Text(
                            text = if (telemetryState.isRiding) {
                                tr("100 HZ LIVE", "100 HZ NAŽIVO", "สด 100 HZ")
                            } else {
                                tr("STANDBY", "PRIPRAVENÉ", "สแตนด์บาย")
                            },
                            color = if (telemetryState.isRiding) ApexEmeraldGreen else motoTheme.primary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { navController.navigate("cockpit") },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = motoTheme.primary,
                            contentColor = motoTheme.onPrimary
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1.45f)
                            .fillMaxHeight()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = tr("Launch Cockpit", "Spustiť kokpit", "เปิดหน้าปัดขับขี่"),
                            tint = motoTheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tr("LAUNCH COCKPIT", "SPUSTIŤ KOKPIT", "เปิดหน้าปัด"),
                            color = motoTheme.onPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            textAlign = TextAlign.Center,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            viewModel.startDemoMode()
                            navController.navigate("cockpit")
                        },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, motoTheme.border),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(0.85f)
                            .fillMaxHeight()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            text = tr("SIMULATE", "DEMO", "จำลอง"),
                            color = motoTheme.textPrimary,
                            fontSize = 12.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            textAlign = TextAlign.Center,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Quick Log Row (3 buttons)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QuickLogButton(
                label = tr("+ Fuel", "+ Palivo", "+ น้ำมัน"),
                icon = Icons.Default.LocalGasStation,
                modifier = Modifier.weight(1f)
            ) { navController.navigate("fuel") }

            QuickLogButton(
                label = tr("+ Service", "+ Servis", "+ ซ่อมบำรุง"),
                icon = Icons.Default.Handyman,
                modifier = Modifier.weight(1f)
            ) { navController.navigate("maintenance") }

            QuickLogButton(
                label = tr("+ Part", "+ Diel", "+ อะไหล่"),
                icon = Icons.Default.Build,
                modifier = Modifier.weight(1f)
            ) { navController.navigate("parts") }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Management Grid (4 cards, 2x2)
        Text(
            text = tr("GARAGE & TELEMETRY MODULES", "MODULY GARÁŽE A TELEMETRIE", "โมดูลโรงรถ & เทเลเมทรี"),
            color = motoTheme.textMuted.copy(alpha = 0.75f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 1.sp,
            modifier = Modifier.padding(start = 2.dp, bottom = 8.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            BentoGridCard(
                title = tr("Analytics & TCO", "Analytika a TCO", "วิเคราะห์ & TCO"),
                subtitle = tr("Cost & ride insights", "Náklady a štatistiky jázd", "ต้นทุน & สถิติการขับขี่"),
                icon = Icons.Default.Dashboard,
                iconTint = motoTheme.secondary,
                modifier = Modifier.weight(1f)
            ) { navController.navigate("dashboard") }

            BentoGridCard(
                title = tr("AI Manual & Backup", "AI Manuál a Záloha", "คู่มือ AI & สำรองข้อมูล"),
                subtitle = tr("JSON garage export", "Záloha garáže a šablóny", "ส่งออก JSON โรงรถ"),
                icon = Icons.Default.Psychology,
                iconTint = motoTheme.primary,
                modifier = Modifier.weight(1f)
            ) { navController.navigate("offline_backup") }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            BentoGridCard(
                title = tr("Reminders & Alerts", "Pripomienky a výstrahy", "แจ้งเตือนเช็คระยะ"),
                subtitle = tr(
                    "${overdueCount + dueSoonCount} alerts pending",
                    "${overdueCount + dueSoonCount} aktívnych upozornení",
                    "${overdueCount + dueSoonCount} รายการรอดำเนินการ"
                ),
                icon = Icons.Default.Notifications,
                iconTint = if (overdueCount > 0) RedlineCrimson else WarningGold,
                modifier = Modifier.weight(1f)
            ) { navController.navigate("reminders") }

            BentoGridCard(
                title = tr("Specs & Bolt Torques", "Špecifikácie a momenty", "สเปค & แรงขันน็อต"),
                subtitle = tr("Factory torque tables", "Uťahovacie momenty (Nm)", "ตารางแรงขันมาตรฐาน (Nm)"),
                icon = Icons.Default.TwoWheeler,
                iconTint = motoTheme.tertiary,
                modifier = Modifier.weight(1f)
            ) { navController.navigate("bike_info") }
        }

        Spacer(modifier = Modifier.height(28.dp))
    }
}

@Composable
private fun MiniKpiCard(
    label: String,
    value: String,
    unit: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = motoTheme.surface,
        border = BorderStroke(1.dp, motoTheme.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                color = motoTheme.textMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 0.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            SegmentedDigitalText(
                text = value,
                unit = unit,
                color = valueColor,
                fontSize = 15.sp,
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            )
        }
    }
}

@Composable
private fun QuickLogButton(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 44.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = motoTheme.surfaceElevated,
        border = BorderStroke(1.dp, motoTheme.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = motoTheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                color = motoTheme.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun BentoGridCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    iconTint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 96.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = motoTheme.surface,
        border = BorderStroke(1.dp, motoTheme.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp)
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = motoTheme.textMuted.copy(alpha = 0.6f),
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Column {
                Text(
                    text = title,
                    color = motoTheme.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = motoTheme.textMuted,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun skTaskCountNoun(count: Int): String = when (count) {
    1 -> "ÚKON"
    in 2..4 -> "ÚKONY"
    else -> "ÚKONOV"
}
