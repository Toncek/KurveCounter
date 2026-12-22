package com.motogeek.telemetry.ui.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.routing.EnrichedDetourTier
import com.motogeek.telemetry.domain.routing.EnrichedRoutePoi
import com.motogeek.telemetry.domain.routing.RouteEnrichmentEngine
import com.motogeek.telemetry.domain.routing.RouteWaypoint
import com.motogeek.telemetry.service.DistanceUnit
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.theme.ApexEmeraldGreen
import com.motogeek.telemetry.ui.theme.AppLang
import com.motogeek.telemetry.ui.theme.LocalMotoTheme

private enum class EnrichPoiFilter {
    ALL,
    ON_THE_WAY,
    SHORT_DETOUR,
    VIEWPOINTS,
    ATTRACTIONS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteEnrichSheetDialog(
    enrichedPois: List<EnrichedRoutePoi>,
    isLoading: Boolean,
    waypoints: List<RouteWaypoint>,
    distanceUnit: DistanceUnit,
    appLang: AppLang,
    onTogglePoi: (EnrichedRoutePoi) -> Unit,
    onFocusPoi: (EnrichedRoutePoi) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeFilter by remember { mutableStateOf(EnrichPoiFilter.ALL) }

    val filteredPois = remember(enrichedPois, activeFilter) {
        when (activeFilter) {
            EnrichPoiFilter.ALL -> enrichedPois
            EnrichPoiFilter.ON_THE_WAY -> enrichedPois.filter { it.tier == EnrichedDetourTier.ON_THE_WAY }
            EnrichPoiFilter.SHORT_DETOUR -> enrichedPois.filter { it.tier == EnrichedDetourTier.SHORT_DETOUR }
            EnrichPoiFilter.VIEWPOINTS -> enrichedPois.filter { it.osmCategory == OsmPoiCategory.VIEWPOINT }
            EnrichPoiFilter.ATTRACTIONS -> enrichedPois.filter { it.osmCategory == OsmPoiCategory.SIGHTS }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = motoTheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = motoTheme.primary
                    )
                    Text(
                        text = buildString {
                            append(appLang.pick("Enrich Route", "Obohatiť trasu", "เพิ่มจุดแวะบนเส้นทาง"))
                            if (enrichedPois.isNotEmpty()) {
                                append(" (${enrichedPois.size})")
                            }
                        },
                        color = motoTheme.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = onRefresh,
                        enabled = !isLoading,
                        modifier = Modifier.size(48.dp)
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = motoTheme.primary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = appLang.pick("Refresh", "Obnoviť", "รีเฟรช"),
                                tint = motoTheme.secondary
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = appLang.pick("Close", "Zavrieť", "ปิด"),
                            tint = motoTheme.textMuted
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                EnrichPoiFilter.entries.forEach { filter ->
                    val isSelected = activeFilter == filter
                    val label = when (filter) {
                        EnrichPoiFilter.ALL -> appLang.pick("All", "Všetky", "ทั้งหมด")
                        EnrichPoiFilter.ON_THE_WAY -> appLang.pick("<= 5 min", "<= 5 min", "<= 5 นาที")
                        EnrichPoiFilter.SHORT_DETOUR -> appLang.pick("5–20 min", "5–20 min", "5–20 นาที")
                        EnrichPoiFilter.VIEWPOINTS -> appLang.pick("Viewpoints", "Vyhliadky", "จุดชมวิว")
                        EnrichPoiFilter.ATTRACTIONS -> appLang.pick("Attractions", "Atrakcie", "สถานที่ท่องเที่ยว")
                    }
                    FilterChip(
                        selected = isSelected,
                        onClick = { activeFilter = filter },
                        modifier = Modifier.heightIn(min = 48.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = motoTheme.primary.copy(alpha = 0.22f),
                            selectedLabelColor = motoTheme.textPrimary,
                            labelColor = motoTheme.textMuted
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            borderColor = motoTheme.border,
                            selectedBorderColor = motoTheme.primary
                        ),
                        label = {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    )
                }
            }

            if (isLoading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = motoTheme.primary
                    )
                    Text(
                        text = appLang.pick(
                            "Finding viewpoints & attractions along route…",
                            "Hľadám vyhliadky a atrakcie pozdĺž trasy…",
                            "กำลังค้นหาจุดชมวิวและสถานที่ท่องเที่ยวตามเส้นทาง…"
                        ),
                        color = motoTheme.secondary,
                        fontSize = 12.sp
                    )
                }
            }

            if (filteredPois.isEmpty() && !isLoading) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = motoTheme.background),
                    border = BorderStroke(1.dp, motoTheme.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Landscape,
                            contentDescription = null,
                            tint = motoTheme.textMuted,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = if (enrichedPois.isEmpty()) {
                                appLang.pick(
                                    "No viewpoints or attractions found along this corridor.",
                                    "Pozdĺž tejto trasy sa nenašli žiadne vyhliadky ani atrakcie.",
                                    "ไม่พบจุดชมวิวหรือสถานที่ท่องเที่ยวตามแนวเส้นทางนี้"
                                )
                            } else {
                                appLang.pick(
                                    "No stops match the selected filter.",
                                    "Zvolenému filtru nezodpovedajú žiadne body.",
                                    "ไม่มีจุดแวะที่ตรงกับตัวกรองที่เลือก"
                                )
                            },
                            color = motoTheme.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            } else if (filteredPois.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(
                        items = filteredPois,
                        key = { index, item -> "${item.poi.id}_$index" }
                    ) { _, item ->
                        val isAdded = RouteEnrichmentEngine.isPoiInWaypoints(waypoints, item.poi)
                        EnrichedPoiCard(
                            item = item,
                            isAdded = isAdded,
                            distanceUnit = distanceUnit,
                            appLang = appLang,
                            onFocus = { onFocusPoi(item) },
                            onToggle = { onTogglePoi(item) }
                        )
                    }
                }
            }

            Text(
                text = appLang.pick(
                    "Saved to offline cache — unselected points stay visible on the map during navigation.",
                    "Uložené do offline vyrovnávacej pamäte — nevybrané body zostanú počas navigácie viditeľné na mape.",
                    "บันทึกไว้ในแคชออฟไลน์แล้ว — จุดที่ไม่ได้เลือกจะยังคงแสดงบนแผนที่ระหว่างนำทาง"
                ),
                color = motoTheme.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
private fun EnrichedPoiCard(
    item: EnrichedRoutePoi,
    isAdded: Boolean,
    distanceUnit: DistanceUnit,
    appLang: AppLang,
    onFocus: () -> Unit,
    onToggle: () -> Unit
) {
    val motoTheme = LocalMotoTheme.current
    val isViewpoint = item.osmCategory == OsmPoiCategory.VIEWPOINT
    val catIcon = if (isViewpoint) Icons.Default.Landscape else Icons.Default.AccountBalance
    val catTint = if (isViewpoint) motoTheme.secondary else motoTheme.primary

    val distKm = item.alongRouteMeters / 1000.0
    val convertedDist = UnitFormatter.convertDistanceFromKm(distKm, distanceUnit)
    val distStr = UnitFormatter.formatDistance(
        km = distKm,
        unit = distanceUnit,
        decimals = if (convertedDist < 10.0) 1 else 0
    )
    val progressText = appLang.pick("at $distStr", "na $distStr", "ที่ $distStr")

    val isOnTheWay = item.tier == EnrichedDetourTier.ON_THE_WAY
    val detourColor = if (isOnTheWay) ApexEmeraldGreen else motoTheme.primary
    val detourText = if (isOnTheWay) {
        appLang.pick("On the way", "Po ceste", "ตามทางผ่าน")
    } else {
        "+${item.detourMinutesRounded} ${appLang.pick("min", "min", "นาที")}"
    }

    val displayName = item.poi.formattedBilingualName().ifBlank { item.poi.name }

    Card(
        onClick = onFocus,
        colors = CardDefaults.cardColors(
            containerColor = if (isAdded) motoTheme.surfaceElevated else motoTheme.background
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (isAdded) ApexEmeraldGreen.copy(alpha = 0.7f) else motoTheme.border
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .background(catTint.copy(alpha = 0.16f), CircleShape)
                    .border(1.dp, catTint.copy(alpha = 0.75f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = catIcon,
                    contentDescription = null,
                    tint = catTint,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = displayName,
                    color = motoTheme.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = progressText,
                        color = motoTheme.textMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                    Surface(
                        color = detourColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, detourColor.copy(alpha = 0.65f)),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = detourText,
                            color = detourColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            maxLines = 1
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = onToggle,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isAdded) ApexEmeraldGreen else motoTheme.primary
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = if (isAdded) {
                        appLang.pick("Added ✓", "Pridané ✓", "เพิ่มแล้ว ✓")
                    } else {
                        appLang.pick("+ Add", "+ Pridať", "+ เพิ่ม")
                    },
                    color = if (isAdded) ApexEmeraldGreen else motoTheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }
}
