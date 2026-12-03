package com.motogeek.telemetry.ui.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.domain.routing.PreferredRoadSegment
import com.motogeek.telemetry.service.DistanceUnit
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.theme.CarbonObsidianBg
import com.motogeek.telemetry.ui.theme.RacingAmberPrimary
import com.motogeek.telemetry.ui.theme.RedlineCrimson
import com.motogeek.telemetry.ui.theme.TelemetryIceCyan
import com.motogeek.telemetry.ui.theme.TftSurfaceDark
import com.motogeek.telemetry.ui.theme.TitaniumBorder
import com.motogeek.telemetry.ui.theme.tr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreferredRoadsSheet(
    roads: List<PreferredRoadSegment>,
    distanceUnit: DistanceUnit,
    onToggleRoad: (roadId: String, enabled: Boolean) -> Unit,
    onShowOnMap: (PreferredRoadSegment) -> Unit,
    onDeleteRoad: (roadId: String) -> Unit,
    onClearAll: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = TftSurfaceDark
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                        imageVector = Icons.Default.AltRoute,
                        contentDescription = null,
                        tint = Color(0xFFFFD54F)
                    )
                    Text(
                        text = "${tr("Preferred Roads", "Preferované cesty", "ถนนที่ชอบ")} (${roads.size})",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (roads.isNotEmpty()) {
                        TextButton(
                            onClick = onClearAll,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = tr("Clear All", "Vymazať všetko", "ล้างทั้งหมด"),
                                color = RedlineCrimson,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = tr("Close", "Zavrieť", "ปิด"),
                            tint = Color.Gray
                        )
                    }
                }
            }

            if (roads.isEmpty()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CarbonObsidianBg),
                    border = BorderStroke(1.dp, TitaniumBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AltRoute,
                            contentDescription = null,
                            tint = Color.Gray,
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = tr(
                                "No preferred roads saved yet.",
                                "Zatiaľ nie sú uložené žiadne preferované cesty.",
                                "ยังไม่มีถนนที่ชอบบันทึกไว้"
                            ),
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = tr(
                                "Tap any road on the map or pick a route segment to always prefer riding it when planning.",
                                "Ťuknite na ľubovoľnú cestu na mape alebo vyberte úsek trasy, ktorý sa bude pri plánovaní uprednostňovať.",
                                "แตะถนนบนแผนที่หรือเลือกช่วงเส้นทางเพื่อใช้เป็นถนนหลักในการวางแผน"
                            ),
                            color = Color.Gray,
                            fontSize = 12.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items = roads, key = { it.id }) { road ->
                        PreferredRoadItemCard(
                            road = road,
                            distanceUnit = distanceUnit,
                            onToggle = { enabled -> onToggleRoad(road.id, enabled) },
                            onShowOnMap = { onShowOnMap(road) },
                            onDelete = { onDeleteRoad(road.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreferredRoadItemCard(
    road: PreferredRoadSegment,
    distanceUnit: DistanceUnit,
    onToggle: (Boolean) -> Unit,
    onShowOnMap: () -> Unit,
    onDelete: () -> Unit
) {
    val lengthLabel = if (road.lengthMeters > 0.0) {
        UnitFormatter.formatDistance(road.lengthMeters / 1000.0, distanceUnit)
    } else {
        "${tr("Anchor", "Kotva", "หมุด")} • ${UnitFormatter.formatDistance(0.0, distanceUnit)}"
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = CarbonObsidianBg),
        border = BorderStroke(
            width = 1.dp,
            color = if (road.enabled) Color(0xFFFFD54F).copy(alpha = 0.6f) else TitaniumBorder
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = road.name.ifBlank { tr("Preferred Road", "Preferovaná cesta", "ถนนที่ชอบ") },
                        color = if (road.enabled) Color.White else Color.Gray,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = lengthLabel,
                        color = TelemetryIceCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Switch(
                    checked = road.enabled,
                    onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Black,
                        checkedTrackColor = Color(0xFFFFD54F),
                        uncheckedThumbColor = Color.LightGray,
                        uncheckedTrackColor = Color.DarkGray
                    ),
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onShowOnMap,
                    border = BorderStroke(1.dp, TelemetryIceCyan.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Map,
                        contentDescription = null,
                        tint = TelemetryIceCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = tr("Show on Map", "Ukázať na mape", "แสดงบนแผนที่"),
                        color = TelemetryIceCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onDelete,
                    border = BorderStroke(1.dp, RedlineCrimson.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .sizeIn(minWidth = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = tr("Delete", "Vymazať", "ลบ"),
                        tint = RedlineCrimson,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = tr("Delete", "Vymazať", "ลบ"),
                        color = RedlineCrimson,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
