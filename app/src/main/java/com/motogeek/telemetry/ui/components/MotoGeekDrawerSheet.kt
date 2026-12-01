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
    ModalDrawerSheet(
        drawerContainerColor = CarbonObsidianBg,
        drawerContentColor = Color.White,
        modifier = Modifier.width(320.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Adventure / Dual-Sport Topo Header Card + Language Switcher
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF0D151A),
                border = BorderStroke(1.dp, Color(0xFF1E343D)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp, top = 4.dp)
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    // Layered mountain peaks + topographic contour lines background (cached by size)
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .drawWithCache {
                                val w = size.width
                                val h = size.height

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
                                val topo3 = Path().apply {
                                    moveTo(0f, h * 0.86f)
                                    cubicTo(w * 0.36f, h * 0.70f, w * 0.70f, h * 0.96f, w, h * 0.78f)
                                }
                                val ridgeBackColor = Color(0xFF162A30).copy(alpha = 0.72f)
                                val ridgeFrontColor = Color(0xFF00BFA5).copy(alpha = 0.08f)
                                val topo1Color = Color(0xFF00BFA5).copy(alpha = 0.16f)
                                val topo2Color = Color(0xFF162A30).copy(alpha = 0.95f)
                                val topo3Color = Color(0xFF00BFA5).copy(alpha = 0.14f)
                                val topo1Stroke = Stroke(width = 1.2f)
                                val topo2Stroke = Stroke(width = 1.4f)
                                val topo3Stroke = Stroke(width = 1.1f)

                                onDrawBehind {
                                    drawPath(ridgeBack, color = ridgeBackColor)
                                    drawPath(ridgeFront, color = ridgeFrontColor)
                                    drawPath(topo1, color = topo1Color, style = topo1Stroke)
                                    drawPath(topo2, color = topo2Color, style = topo2Stroke)
                                    drawPath(topo3, color = topo3Color, style = topo3Stroke)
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
                            // Compact ADV emblem badge: mountain peaks + rally orange chevron
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF14242B),
                                border = BorderStroke(1.dp, Color(0xFF00BFA5).copy(alpha = 0.45f)),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(5.dp)
                                        .drawWithCache {
                                            val bw = size.width
                                            val bh = size.height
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
                                            val peaksColor = Color(0xFF00BFA5)
                                            val peaksStroke = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                            val chevronStroke = Stroke(width = 2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)

                                            onDrawBehind {
                                                drawPath(peaks, color = peaksColor, style = peaksStroke)
                                                drawPath(chevron, color = RacingAmberPrimary, style = chevronStroke)
                                            }
                                        }
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "KURVE // ADV",
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = FontFamily.Monospace,
                                    letterSpacing = 1.2.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = tr(
                                        "DUAL-SPORT & ADVENTURE NAV",
                                        "DUAL-SPORT A ADVENTURE NAV",
                                        "เนวิเกเตอร์สายแอดเวนเจอร์"
                                    ),
                                    color = Color(0xFF00BFA5),
                                    fontSize = 8.5.sp,
                                    lineHeight = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.4.sp,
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
                                border = BorderStroke(1.dp, Color(0xFF1E343D)),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text(
                                    text = "${currentLanguage.flagEmoji} ${currentLanguage.shortLabel}",
                                    color = TelemetryIceCyan,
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
            HorizontalDivider(color = TitaniumBorder.copy(alpha = 0.6f))
            Spacer(modifier = Modifier.height(10.dp))

            // SECTION 2: GARAGE & SERVICE
            DrawerSectionHeader(tr("GARAGE & SERVICE", "GARÁŽ A SERVIS", "โรงรถ & การบำรุงรักษา"))
            DrawerTftItem(trRes(R.string.nav_vehicle), "bike_info", Icons.Default.TwoWheeler, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_service), "maintenance", Icons.Default.Build, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_fuel), "fuel", Icons.Default.LocalGasStation, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_parts), "parts", Icons.Default.Handyman, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_reminders), "reminders", Icons.Default.Notifications, currentRoute, onNavigate)

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = TitaniumBorder.copy(alpha = 0.6f))
            Spacer(modifier = Modifier.height(10.dp))

            // SECTION 3: DATA & BACKUP
            DrawerSectionHeader(tr("DATA & BACKUP", "DÁTA A ZÁLOHOVANIE", "ข้อมูล & การสำรอง"))
            DrawerTftItem(trRes(R.string.nav_export), "export", Icons.Default.FileDownload, currentRoute, onNavigate)
            DrawerTftItem(trRes(R.string.nav_backup), "offline_backup", Icons.Default.CloudUpload, currentRoute, onNavigate)

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = TitaniumBorder.copy(alpha = 0.6f))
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
    Text(
        text = title,
        color = Color(0xFF6B7A99),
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
                tint = if (selected) RacingAmberPrimary else Color(0xFF8E9BB0),
                modifier = Modifier.size(20.dp)
            )
        },
        selected = selected,
        onClick = { onNavigate(route) },
        shape = RoundedCornerShape(8.dp),
        colors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = TftSurfaceElevated,
            unselectedContainerColor = Color.Transparent,
            selectedTextColor = RacingAmberPrimary,
            unselectedTextColor = Color(0xFFD6DBE5)
        ),
        modifier = Modifier.padding(vertical = 1.dp)
    )
}
