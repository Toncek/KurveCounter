package com.motogeek.telemetry.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.R
import com.motogeek.telemetry.data.local.MotorcycleEntity
import com.motogeek.telemetry.ui.theme.*

@Composable
fun MotoGeekDrawerSheet(
    activeBike: MotorcycleEntity?,
    allBikes: List<MotorcycleEntity>,
    onBikeSelected: (String) -> Unit,
    onAddNewBike: () -> Unit,
    onSyncOdometer: ((Double) -> Unit)? = null,
    currentLanguage: AppLang = AppLang.EN,
    onLanguageToggle: (() -> Unit)? = null,
    currentRoute: String?,
    onNavigate: (String) -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val themeType = motoTheme.type
    val themeShortTag = remember(themeType) {
        when (themeType) {
            MotoThemeType.ADVENTURE -> "ADV"
            MotoThemeType.ENDURO -> "ENDURO"
            MotoThemeType.STREET -> "STREET"
            MotoThemeType.SPORT -> "SPORT"
            MotoThemeType.TOURING -> "TOURING"
            MotoThemeType.CRUISER -> "CRUISER"
            MotoThemeType.SCOOTER -> "SCOOTER"
            MotoThemeType.UNIVERSAL -> "TFT"
        }
    }

    ModalDrawerSheet(
        drawerContainerColor = motoTheme.background,
        drawerContentColor = motoTheme.textPrimary,
        modifier = Modifier.width(320.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Dynamic Bike-Type Header Card + Language Switcher
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = motoTheme.cardHeaderBg,
                border = BorderStroke(1.dp, motoTheme.accentBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp, top = 4.dp)
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    // Adapted motif background per MotoThemeType (cached by size & theme)
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .drawWithCache {
                                val w = size.width
                                val h = size.height

                                val layerBackColor = motoTheme.surfaceElevated.copy(alpha = 0.72f)
                                val layerAccentColor = motoTheme.secondary.copy(alpha = 0.10f)
                                val strokePrimaryColor = motoTheme.primary.copy(alpha = 0.22f)
                                val strokeSecondaryColor = motoTheme.secondary.copy(alpha = 0.18f)
                                val strokeThin = Stroke(width = 1.2f)
                                val strokeMed = Stroke(width = 1.5f)

                                when (themeType) {
                                    MotoThemeType.ADVENTURE, MotoThemeType.ENDURO -> {
                                        val ridgeBack = Path().apply {
                                            moveTo(0f, h)
                                            lineTo(w * 0.14f, h * 0.42f)
                                            lineTo(w * 0.30f, h * 0.68f)
                                            lineTo(w * 0.50f, h * 0.24f)
                                            lineTo(w * 0.68f, h * 0.58f)
                                            lineTo(w * 0.85f, h * 0.34f)
                                            lineTo(w, h * 0.62f)
                                            lineTo(w, h)
                                            close()
                                        }
                                        val ridgeFront = Path().apply {
                                            moveTo(0f, h)
                                            lineTo(w * 0.22f, h * 0.58f)
                                            lineTo(w * 0.40f, h * 0.78f)
                                            lineTo(w * 0.62f, h * 0.44f)
                                            lineTo(w * 0.78f, h * 0.70f)
                                            lineTo(w, h * 0.48f)
                                            lineTo(w, h)
                                            close()
                                        }
                                        val topo1 = Path().apply {
                                            moveTo(0f, h * 0.28f)
                                            cubicTo(w * 0.26f, h * 0.10f, w * 0.52f, h * 0.44f, w, h * 0.18f)
                                        }
                                        val topo2 = Path().apply {
                                            moveTo(0f, h * 0.64f)
                                            cubicTo(w * 0.30f, h * 0.46f, w * 0.64f, h * 0.82f, w, h * 0.54f)
                                        }
                                        onDrawBehind {
                                            drawPath(ridgeBack, color = layerBackColor)
                                            drawPath(ridgeFront, color = layerAccentColor)
                                            drawPath(topo1, color = strokeSecondaryColor, style = strokeThin)
                                            drawPath(topo2, color = strokePrimaryColor, style = strokeMed)
                                        }
                                    }
                                    MotoThemeType.SPORT -> {
                                        val stripe1 = Path().apply {
                                            moveTo(w * 0.52f, h)
                                            lineTo(w * 0.72f, 0f)
                                            lineTo(w * 0.84f, 0f)
                                            lineTo(w * 0.64f, h)
                                            close()
                                        }
                                        val stripe2 = Path().apply {
                                            moveTo(w * 0.68f, h)
                                            lineTo(w * 0.88f, 0f)
                                            lineTo(w * 0.96f, 0f)
                                            lineTo(w * 0.76f, h)
                                            close()
                                        }
                                        val apexCurve = Path().apply {
                                            moveTo(0f, h * 0.82f)
                                            cubicTo(w * 0.35f, h * 0.70f, w * 0.65f, h * 0.25f, w, h * 0.15f)
                                        }
                                        onDrawBehind {
                                            drawPath(stripe1, color = layerBackColor)
                                            drawPath(stripe2, color = layerAccentColor)
                                            drawPath(apexCurve, color = strokePrimaryColor, style = strokeMed)
                                        }
                                    }
                                    MotoThemeType.STREET -> {
                                        val shard = Path().apply {
                                            moveTo(w * 0.55f, 0f)
                                            lineTo(w, 0f)
                                            lineTo(w, h)
                                            lineTo(w * 0.38f, h)
                                            close()
                                        }
                                        val hud1 = Path().apply {
                                            moveTo(0f, h * 0.25f)
                                            lineTo(w * 0.45f, h * 0.25f)
                                            lineTo(w * 0.58f, h * 0.52f)
                                            lineTo(w, h * 0.52f)
                                        }
                                        val hud2 = Path().apply {
                                            moveTo(0f, h * 0.76f)
                                            lineTo(w * 0.62f, h * 0.76f)
                                            lineTo(w * 0.76f, h * 0.90f)
                                            lineTo(w, h * 0.90f)
                                        }
                                        onDrawBehind {
                                            drawPath(shard, color = layerBackColor)
                                            drawPath(hud1, color = strokePrimaryColor, style = strokeThin)
                                            drawPath(hud2, color = strokeSecondaryColor, style = strokeMed)
                                        }
                                    }
                                    MotoThemeType.TOURING, MotoThemeType.SCOOTER -> {
                                        val horizon1 = Path().apply {
                                            moveTo(0f, h * 0.72f)
                                            cubicTo(w * 0.32f, h * 0.36f, w * 0.68f, h * 0.88f, w, h * 0.30f)
                                        }
                                        val horizon2 = Path().apply {
                                            moveTo(0f, h * 0.45f)
                                            cubicTo(w * 0.28f, h * 0.18f, w * 0.72f, h * 0.62f, w, h * 0.14f)
                                        }
                                        val hillFill = Path().apply {
                                            moveTo(0f, h)
                                            lineTo(0f, h * 0.72f)
                                            cubicTo(w * 0.35f, h * 0.45f, w * 0.70f, h * 0.82f, w, h * 0.40f)
                                            lineTo(w, h)
                                            close()
                                        }
                                        onDrawBehind {
                                            drawPath(hillFill, color = layerBackColor)
                                            drawPath(horizon1, color = strokePrimaryColor, style = strokeMed)
                                            drawPath(horizon2, color = strokeSecondaryColor, style = strokeThin)
                                        }
                                    }
                                    MotoThemeType.CRUISER, MotoThemeType.UNIVERSAL -> {
                                        val pinstripe1 = Path().apply {
                                            moveTo(0f, h * 0.22f)
                                            lineTo(w * 0.78f, h * 0.22f)
                                            lineTo(w * 0.90f, h * 0.42f)
                                            lineTo(w, h * 0.42f)
                                        }
                                        val pinstripe2 = Path().apply {
                                            moveTo(0f, h * 0.78f)
                                            lineTo(w * 0.64f, h * 0.78f)
                                            lineTo(w * 0.78f, h * 0.58f)
                                            lineTo(w, h * 0.58f)
                                        }
                                        val panel = Path().apply {
                                            moveTo(w * 0.62f, 0f)
                                            lineTo(w, 0f)
                                            lineTo(w, h)
                                            lineTo(w * 0.48f, h)
                                            close()
                                        }
                                        onDrawBehind {
                                            drawPath(panel, color = layerBackColor)
                                            drawPath(pinstripe1, color = strokeSecondaryColor, style = strokeThin)
                                            drawPath(pinstripe2, color = strokePrimaryColor, style = strokeMed)
                                        }
                                    }
                                }
                            }
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            // Compact emblem badge adapted per MotoThemeType
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = motoTheme.surfaceElevated,
                                border = BorderStroke(1.dp, motoTheme.primary.copy(alpha = 0.55f)),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(5.dp)
                                        .drawWithCache {
                                            val bw = size.width
                                            val bh = size.height
                                            val primaryColor = motoTheme.primary
                                            val secondaryColor = motoTheme.secondary
                                            val primaryStroke = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                            val secondaryStroke = Stroke(width = 2.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)

                                            when (themeType) {
                                                MotoThemeType.ADVENTURE, MotoThemeType.ENDURO -> {
                                                    val peaks = Path().apply {
                                                        moveTo(bw * 0.05f, bh * 0.74f)
                                                        lineTo(bw * 0.34f, bh * 0.20f)
                                                        lineTo(bw * 0.54f, bh * 0.50f)
                                                        lineTo(bw * 0.72f, bh * 0.28f)
                                                        lineTo(bw * 0.95f, bh * 0.74f)
                                                    }
                                                    val chevron = Path().apply {
                                                        moveTo(bw * 0.22f, bh * 0.88f)
                                                        lineTo(bw * 0.50f, bh * 0.62f)
                                                        lineTo(bw * 0.78f, bh * 0.88f)
                                                    }
                                                    onDrawBehind {
                                                        drawPath(peaks, color = secondaryColor, style = secondaryStroke)
                                                        drawPath(chevron, color = primaryColor, style = primaryStroke)
                                                    }
                                                }
                                                MotoThemeType.SPORT -> {
                                                    val revArc = Path().apply {
                                                        moveTo(bw * 0.12f, bh * 0.76f)
                                                        cubicTo(bw * 0.14f, bh * 0.18f, bw * 0.78f, bh * 0.12f, bw * 0.90f, bh * 0.55f)
                                                    }
                                                    val needle = Path().apply {
                                                        moveTo(bw * 0.45f, bh * 0.78f)
                                                        lineTo(bw * 0.82f, bh * 0.24f)
                                                    }
                                                    onDrawBehind {
                                                        drawPath(revArc, color = secondaryColor, style = secondaryStroke)
                                                        drawPath(needle, color = primaryColor, style = primaryStroke)
                                                    }
                                                }
                                                MotoThemeType.STREET -> {
                                                    val bolt = Path().apply {
                                                        moveTo(bw * 0.58f, bh * 0.10f)
                                                        lineTo(bw * 0.24f, bh * 0.54f)
                                                        lineTo(bw * 0.52f, bh * 0.54f)
                                                        lineTo(bw * 0.40f, bh * 0.90f)
                                                        lineTo(bw * 0.78f, bh * 0.44f)
                                                        lineTo(bw * 0.50f, bh * 0.44f)
                                                    }
                                                    onDrawBehind {
                                                        drawPath(bolt, color = primaryColor, style = primaryStroke)
                                                    }
                                                }
                                                else -> {
                                                    val outerChevron = Path().apply {
                                                        moveTo(bw * 0.12f, bh * 0.65f)
                                                        lineTo(bw * 0.50f, bh * 0.22f)
                                                        lineTo(bw * 0.88f, bh * 0.65f)
                                                    }
                                                    val innerChevron = Path().apply {
                                                        moveTo(bw * 0.26f, bh * 0.84f)
                                                        lineTo(bw * 0.50f, bh * 0.54f)
                                                        lineTo(bw * 0.74f, bh * 0.84f)
                                                    }
                                                    onDrawBehind {
                                                        drawPath(outerChevron, color = secondaryColor, style = secondaryStroke)
                                                        drawPath(innerChevron, color = primaryColor, style = primaryStroke)
                                                    }
                                                }
                                            }
                                        }
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "KURVE // $themeShortTag",
                                        color = motoTheme.textPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Black,
                                        fontFamily = FontFamily.Monospace,
                                        letterSpacing = 1.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = motoTheme.primary.copy(alpha = 0.18f),
                                        border = BorderStroke(1.dp, motoTheme.primary.copy(alpha = 0.55f))
                                    ) {
                                        Text(
                                            text = themeType.label(currentLanguage).uppercase(),
                                            color = motoTheme.primary,
                                            fontSize = 8.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = currentLanguage.pick(
                                        themeType.taglineEn,
                                        themeType.taglineSk,
                                        themeType.taglineEn
                                    ),
                                    color = motoTheme.secondary,
                                    fontSize = 8.5.sp,
                                    lineHeight = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.3.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (onLanguageToggle != null) {
                            Spacer(modifier = Modifier.width(6.dp))
                            OutlinedButton(
                                onClick = onLanguageToggle,
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, motoTheme.border),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text(
                                    text = "${currentLanguage.flagEmoji} ${currentLanguage.shortLabel}",
                                    color = motoTheme.secondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Redesigned Active Bike Dropdown
            ActiveBikeDropdownCard(
                activeBike = activeBike,
                allBikes = allBikes,
                onBikeSelected = onBikeSelected,
                onAddNewBike = onAddNewBike,
                onSyncOdometer = onSyncOdometer,
                showOdometer = true
            )

            Spacer(modifier = Modifier.height(14.dp))

            // SECTION 1: COCKPIT & ANALYTICS
            DrawerSectionHeader(tr("COCKPIT & NAVIGATION", "KOKPIT A NAVIGÁCIA", "หน้าปัด & ระบบนำทาง"))
            DrawerTftItem(trRes(R.string.nav_home), "home", Icons.Default.Home, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_map), "map", Icons.Default.Map, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_planner), "planner", Icons.Default.AltRoute, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_offline_maps), "offline_maps", Icons.Default.DownloadForOffline, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_analytics), "dashboard", Icons.Default.Dashboard, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_cockpit), "cockpit", Icons.Default.Speed, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_history), "history", Icons.Default.Route, currentRoute, onNavigate)

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = motoTheme.border.copy(alpha = 0.65f))
            Spacer(modifier = Modifier.height(10.dp))

            // SECTION 2: GARAGE & SERVICE
            DrawerSectionHeader(tr("GARAGE & SERVICE", "GARÁŽ A SERVIS", "โรงรถ & การบำรุงรักษา"))
            DrawerTftItem(trRes(R.string.nav_vehicle), "bike_info", Icons.Default.TwoWheeler, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_service), "maintenance", Icons.Default.Build, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_fuel), "fuel", Icons.Default.LocalGasStation, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_parts), "parts", Icons.Default.Handyman, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_reminders), "reminders", Icons.Default.Notifications, currentRoute, onNavigate)

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = motoTheme.border.copy(alpha = 0.65f))
            Spacer(modifier = Modifier.height(10.dp))

            // SECTION 3: DATA & BACKUP
            DrawerSectionHeader(tr("DATA & BACKUP", "DÁTA A ZÁLOHOVANIE", "ข้อมูล & การสำรอง"))
            DrawerTftItem(trRes(R.string.nav_export), "export", Icons.Default.FileDownload, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_backup), "offline_backup", Icons.Default.CloudUpload, currentRoute, onNavigate)

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = motoTheme.border.copy(alpha = 0.65f))
            Spacer(modifier = Modifier.height(10.dp))

            // SECTION 4: SYSTEM
            DrawerSectionHeader(tr("SYSTEM", "SYSTÉM", "ระบบ"))
            DrawerTftItem(trRes(R.string.nav_settings), "settings", Icons.Default.Settings, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_logs), "logs", Icons.AutoMirrored.Filled.Article, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_about), "about", Icons.Default.Info, currentRoute, onNavigate)

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun DrawerSectionHeader(title: String) {
    val motoTheme = LocalMotoTheme.current
    Text(
        text = title,
        color = motoTheme.textMuted.copy(alpha = 0.72f),
        fontSize = 10.sp,
        fontWeight = FontWeight.ExtraBold,
        fontFamily = FontFamily.Monospace,
        letterSpacing = 1.2.sp,
        modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 4.dp)
    )
}

@Composable
private fun DrawerTftItem(
    label: String,
    route: String,
    icon: ImageVector,
    currentRoute: String?,
    onNavigate: (String) -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val selected = remember(currentRoute, route) {
        val baseRoute = currentRoute?.substringBefore("?")
        val normalizedRoute = when (baseRoute) {
            "garage" -> "bike_info"
            "cloud_backup" -> "offline_backup"
            else -> baseRoute
        }
        normalizedRoute == route
    }
    NavigationDrawerItem(
        label = {
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
        },
        icon = {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) motoTheme.primary else motoTheme.textMuted,
                modifier = Modifier.size(20.dp)
            )
        },
        selected = selected,
        onClick = { onNavigate(route) },
        shape = RoundedCornerShape(8.dp),
        colors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = motoTheme.surfaceElevated,
            unselectedContainerColor = Color.Transparent,
            selectedTextColor = motoTheme.primary,
            unselectedTextColor = motoTheme.textPrimary.copy(alpha = 0.85f)
        ),
        modifier = Modifier.padding(vertical = 1.dp)
    )
}
