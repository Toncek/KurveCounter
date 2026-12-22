package com.motogeek.telemetry.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.data.local.MotorcycleEntity
import com.motogeek.telemetry.domain.toSafeDouble
import com.motogeek.telemetry.ui.theme.*

@Composable
fun ActiveBikeDropdownCard(
    activeBike: MotorcycleEntity?,
    allBikes: List<MotorcycleEntity>,
    onBikeSelected: (String) -> Unit,
    onAddNewBike: () -> Unit,
    onSyncOdometer: ((Double) -> Unit)? = null,
    showOdometer: Boolean = true,
    modifier: Modifier = Modifier
) {
    val motoTheme = LocalMotoTheme.current
    val appLang = LocalAppLang.current
    var expanded by remember { mutableStateOf(false) }
    var showSyncDialog by remember { mutableStateOf(false) }
    var syncInputKm by remember(activeBike) {
        mutableStateOf(activeBike?.totalOdometerKm?.toInt()?.toString() ?: "")
    }

    val rawBikeMeta = remember(activeBike?.type, activeBike?.model) {
        "${activeBike?.type} ${activeBike?.model}".lowercase()
    }

    val categoryBadge = remember(rawBikeMeta) {
        when {
            rawBikeMeta.contains("adv") || rawBikeMeta.contains("adventure") -> "ADV"
            rawBikeMeta.contains("offroad") || rawBikeMeta.contains("off-road") -> "OFFROAD"
            rawBikeMeta.contains("sport") || rawBikeMeta.contains("supersport") || rawBikeMeta.contains("r1") || rawBikeMeta.contains("r6") || rawBikeMeta.contains("cbr") || rawBikeMeta.contains("ninja") -> "SPORT"
            rawBikeMeta.contains("naked") || rawBikeMeta.contains("mt-") || rawBikeMeta.contains("z900") || rawBikeMeta.contains("monster") || rawBikeMeta.contains("duke") -> "NAKED"
            rawBikeMeta.contains("scoot") || rawBikeMeta.contains("vespa") || rawBikeMeta.contains("forza") || rawBikeMeta.contains("xmax") -> "SCOOTER"
            rawBikeMeta.contains("dirt") || rawBikeMeta.contains("enduro") || rawBikeMeta.contains("crf") || rawBikeMeta.contains("wr") -> "DIRT"
            rawBikeMeta.contains("cruis") || rawBikeMeta.contains("harley") || rawBikeMeta.contains("rebel") -> "CRUISER"
            rawBikeMeta.contains("tour") -> "TOURING"
            else -> "MOTO"
        }
    }

    val isAdventureOrOffRoad = remember(rawBikeMeta, categoryBadge, motoTheme.type) {
        categoryBadge == "ADV" || categoryBadge == "OFFROAD" || categoryBadge == "DIRT" ||
            motoTheme.type == MotoThemeType.ADVENTURE || motoTheme.type == MotoThemeType.ENDURO ||
            rawBikeMeta.contains("dual") || rawBikeMeta.contains("rally") || rawBikeMeta.contains("tenere") ||
            rawBikeMeta.contains("desert") || rawBikeMeta.contains("africa twin")
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable { expanded = true },
        colors = CardDefaults.cardColors(containerColor = motoTheme.surface),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, motoTheme.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Left dynamic category badge + bike title & specs
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Category pill (with mini Dual-Sport / ADV silhouette for Adventure & OffRoad bikes)
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isAdventureOrOffRoad) motoTheme.cardHeaderBg else motoTheme.primary.copy(alpha = 0.16f),
                        border = BorderStroke(
                            1.dp,
                            if (isAdventureOrOffRoad) motoTheme.secondary.copy(alpha = 0.65f) else motoTheme.primary.copy(alpha = 0.6f)
                        )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            if (isAdventureOrOffRoad) {
                                MiniAdvBikeSilhouette(
                                    palette = motoTheme,
                                    modifier = Modifier.size(width = 28.dp, height = 18.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                            }
                            Text(
                                text = categoryBadge,
                                color = motoTheme.primary,
                                fontWeight = FontWeight.Black,
                                fontSize = 11.sp,
                                letterSpacing = 1.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Column {
                        val title = activeBike?.displayName?.uppercase()
                            ?: tr("NO MOTORCYCLE", "ŽIADNY MOTOCYKEL", "ไม่มีรถจักรยานยนต์")
                        val subtitle = if (activeBike != null) {
                            buildList {
                                if (activeBike.year > 0) add(activeBike.year.toString())
                                if (activeBike.engineDisplacementCc > 0) add("${activeBike.engineDisplacementCc} CC")
                                if (activeBike.make.isNotBlank()) add(activeBike.make.uppercase())
                            }.joinToString(" • ").ifBlank {
                                tr("Tap to select motorcycle", "Ťuknutím vyberte motocykel", "แตะเพื่อเลือกรถจักรยานยนต์")
                            }
                        } else {
                            tr("Select or Add Motorcycle", "Vybrať alebo pridať motocykel", "เลือกหรือเพิ่มรถจักรยานยนต์")
                        }

                        Text(
                            text = title,
                            color = motoTheme.textPrimary,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.sp,
                            letterSpacing = 0.5.sp,
                            maxLines = 1
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = subtitle,
                                color = motoTheme.textMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = motoTheme.secondary.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, motoTheme.secondary.copy(alpha = 0.45f))
                            ) {
                                Text(
                                    text = motoTheme.type.label(appLang).uppercase(),
                                    color = motoTheme.secondary,
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }

                // Dropdown trigger indicator
                Icon(
                    imageVector = Icons.Default.ArrowDropDown,
                    contentDescription = tr("Select Motorcycle", "Vybrať motocykel", "เลือกรถจักรยานยนต์"),
                    tint = motoTheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }

            // Odometer pill row
            if (showOdometer && activeBike != null) {
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = motoTheme.border.copy(alpha = 0.7f), thickness = 1.dp)
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = motoTheme.surfaceElevated,
                        border = BorderStroke(1.dp, motoTheme.border)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "ODO ",
                                color = motoTheme.textMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            SegmentedDigitalText(
                                text = String.format(java.util.Locale.US, "%,d", activeBike.totalOdometerKm.toInt()),
                                unit = "KM",
                                color = motoTheme.secondary,
                                fontSize = 16.sp
                            )
                        }
                    }

                    // One-tap SYNC KM chip
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = motoTheme.primary.copy(alpha = 0.15f),
                        border = BorderStroke(1.dp, motoTheme.primary.copy(alpha = 0.5f)),
                        modifier = Modifier.clickable {
                            syncInputKm = activeBike.totalOdometerKm.toInt().toString()
                            showSyncDialog = true
                        }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Sync,
                                contentDescription = tr("Sync Odometer", "Synchronizovať tachometer", "ซิงค์เลขไมล์"),
                                tint = motoTheme.primary,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = tr("SYNC KM", "UPRAVIŤ KM", "ปรับเลขไมล์"),
                                color = motoTheme.primary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp
                            )
                        }
                    }
                }
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(motoTheme.surface)
        ) {
            allBikes.forEach { bike ->
                val isSelected = bike.id == activeBike?.id
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isSelected) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = tr("Active", "Aktívny", "ใช้งานอยู่"),
                                    tint = ApexEmeraldGreen,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Column {
                                Text(
                                    text = bike.displayName.uppercase(),
                                    color = if (isSelected) motoTheme.primary else motoTheme.textPrimary,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                )
                                val itemMeta = buildList {
                                    if (bike.year > 0) add(bike.year.toString())
                                    if (bike.engineDisplacementCc > 0) add("${bike.engineDisplacementCc} CC")
                                    add("${bike.totalOdometerKm.toInt()} km")
                                }.joinToString(" • ")
                                Text(
                                    text = itemMeta,
                                    color = motoTheme.textMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    },
                    onClick = {
                        onBikeSelected(bike.id)
                        expanded = false
                    }
                )
            }
            HorizontalDivider(color = motoTheme.border)
            DropdownMenuItem(
                leadingIcon = {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = tr("Add New Motorcycle", "Pridať nový motocykel", "เพิ่มรถจักรยานยนต์ใหม่"),
                        tint = motoTheme.primary
                    )
                },
                text = {
                    Text(
                        tr("+ Add New Motorcycle", "+ Pridať nový motocykel", "+ เพิ่มรถจักรยานยนต์ใหม่"),
                        color = motoTheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                },
                onClick = {
                    expanded = false
                    onAddNewBike()
                }
            )
        }
    }

    if (showSyncDialog && activeBike != null) {
        AlertDialog(
            onDismissRequest = { showSyncDialog = false },
            containerColor = motoTheme.surface,
            title = {
                Text(
                    text = tr("Sync Odometer Reading", "Úprava stavu tachometra", "ปรับเทียบเลขไมล์"),
                    color = motoTheme.textPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column {
                    Text(
                        text = tr(
                            "Enter current dash reading for ${activeBike.displayName}:",
                            "Zadajte aktuálny stav na prístrojovke pre ${activeBike.displayName}:",
                            "กรอกเลขไมล์ปัจจุบันบนหน้าปัดสำหรับ ${activeBike.displayName}:"
                        ),
                        color = motoTheme.textMuted,
                        fontSize = 14.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = syncInputKm,
                        onValueChange = { syncInputKm = it },
                        label = { Text(tr("Odometer (km)", "Tachometer (km)", "เลขไมล์ (กม.)")) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = motoTheme.primary,
                            unfocusedBorderColor = motoTheme.border,
                            focusedTextColor = motoTheme.textPrimary,
                            unfocusedTextColor = motoTheme.textPrimary
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val newKm = syncInputKm.toSafeDouble(activeBike.totalOdometerKm)
                        onSyncOdometer?.invoke(newKm)
                        showSyncDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = motoTheme.primary,
                        contentColor = motoTheme.onPrimary
                    )
                ) {
                    Text(tr("Save Odo", "Uložiť km", "บันทึกเลขไมล์"), color = motoTheme.onPrimary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSyncDialog = false }) {
                    Text(tr("Cancel", "Zrušiť", "ยกเลิก"), color = motoTheme.textMuted)
                }
            }
        )
    }
}

/**
 * Crisp custom Canvas side-profile silhouette of a Dual-Sport / ADV motorcycle
 * featuring a high front beak, tall rally windscreen, spoked wheels, and theme-adapted accents.
 */
@Composable
private fun MiniAdvBikeSilhouette(
    palette: MotoThemePalette,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        val wheelR = h * 0.26f
        val rearCenter = Offset(w * 0.20f, h * 0.72f)
        val frontCenter = Offset(w * 0.80f, h * 0.71f)

        val drawSpokedWheel = { center: Offset ->
            drawCircle(
                color = palette.textPrimary.copy(alpha = 0.82f),
                radius = wheelR,
                center = center,
                style = Stroke(width = 1.8f)
            )
            for (deg in 0 until 180 step 45) {
                val rad = deg * PI / 180.0
                val dx = (wheelR * 0.86f * cos(rad)).toFloat()
                val dy = (wheelR * 0.86f * sin(rad)).toFloat()
                drawLine(
                    color = palette.secondary.copy(alpha = 0.75f),
                    start = Offset(center.x - dx, center.y - dy),
                    end = Offset(center.x + dx, center.y + dy),
                    strokeWidth = 0.8f
                )
            }
            drawCircle(color = palette.primary, radius = 1.5f, center = center)
        }

        drawSpokedWheel(rearCenter)
        drawSpokedWheel(frontCenter)

        // Swingarm, trellis frame & high-clearance bashplate
        val chassis = Path().apply {
            moveTo(rearCenter.x, rearCenter.y)
            lineTo(w * 0.44f, h * 0.68f)
            lineTo(w * 0.62f, h * 0.64f)
            lineTo(w * 0.68f, h * 0.34f)
            lineTo(w * 0.42f, h * 0.40f)
            lineTo(w * 0.14f, h * 0.36f)
        }
        drawPath(
            chassis,
            color = palette.textMuted,
            style = Stroke(width = 1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Long-travel front fork
        drawLine(
            color = palette.textPrimary.copy(alpha = 0.9f),
            start = Offset(w * 0.66f, h * 0.24f),
            end = frontCenter,
            strokeWidth = 1.9f,
            cap = StrokeCap.Round
        )

        // Rally tank & seat silhouette (theme primary accent)
        val tankSeat = Path().apply {
            moveTo(w * 0.14f, h * 0.35f)
            lineTo(w * 0.36f, h * 0.40f)
            lineTo(w * 0.56f, h * 0.28f)
            lineTo(w * 0.67f, h * 0.32f)
            lineTo(w * 0.58f, h * 0.44f)
            lineTo(w * 0.36f, h * 0.46f)
            close()
        }
        drawPath(tankSeat, color = palette.primary)

        // High front ADV beak
        val beak = Path().apply {
            moveTo(w * 0.67f, h * 0.34f)
            lineTo(w * 0.94f, h * 0.39f)
            lineTo(w * 0.77f, h * 0.44f)
            close()
        }
        drawPath(beak, color = palette.primary)

        // Tall rally windscreen
        val windscreen = Path().apply {
            moveTo(w * 0.66f, h * 0.28f)
            lineTo(w * 0.75f, h * 0.08f)
            lineTo(w * 0.79f, h * 0.24f)
        }
        drawPath(
            windscreen,
            color = palette.secondary,
            style = Stroke(width = 1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}
