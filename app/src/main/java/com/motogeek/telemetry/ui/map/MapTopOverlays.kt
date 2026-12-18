package com.motogeek.telemetry.ui.map

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.motogeek.telemetry.R
import com.motogeek.telemetry.domain.ble.BleTelemetrySnapshot
import com.motogeek.telemetry.domain.navigation.ActiveNavigationUiState
import com.motogeek.telemetry.domain.navigation.OffRouteAction
import com.motogeek.telemetry.domain.navigation.StopInsertStrategy
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiLayerSource
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.service.DistanceUnit
import com.motogeek.telemetry.service.PressureUnit
import com.motogeek.telemetry.service.SpeedUnit
import com.motogeek.telemetry.service.TemperatureUnit
import com.motogeek.telemetry.service.UnitFormatter
import com.motogeek.telemetry.ui.components.MapPinCategory
import com.motogeek.telemetry.ui.theme.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class MapOverlayPalette(
    val isDayMap: Boolean,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceSolid: Color,
    val chipInactiveBg: Color,
    val border: Color,
    val chipBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accentCyan: Color,
    val accentEmerald: Color,
    val accentAmber: Color,
    val shadowElevation: Dp,
    val fadeEdgeColor: Color
) {
    companion object {
        fun from(isDayMap: Boolean): MapOverlayPalette = if (isDayMap) {
            MapOverlayPalette(
                isDayMap = true,
                surface = Color(0xF5FFFFFF),
                surfaceElevated = Color(0xFFF1F5F9),
                surfaceSolid = Color(0xFFFFFFFF),
                chipInactiveBg = Color(0xFFFFFFFF),
                border = Color(0xFFDCE3EC),
                chipBorder = Color(0xFFCBD5E1),
                textPrimary = Color(0xFF0F172A),
                textSecondary = Color(0xFF475569),
                textMuted = Color(0xFF64748B),
                accentCyan = Color(0xFF0284C7),
                accentEmerald = Color(0xFF059669),
                accentAmber = Color(0xFFD97706),
                shadowElevation = 6.dp,
                fadeEdgeColor = Color(0xFFF8FAFC)
            )
        } else {
            MapOverlayPalette(
                isDayMap = false,
                surface = Color(0xEB151B26),
                surfaceElevated = Color(0xFF1E2430),
                surfaceSolid = Color(0xFF1E2430),
                chipInactiveBg = Color(0xFF1E2430),
                border = Color(0xFF334155),
                chipBorder = Color(0xFF334155),
                textPrimary = Color(0xFFF8FAFC),
                textSecondary = Color(0xFFCBD5E1),
                textMuted = Color(0xFF94A3B8),
                accentCyan = TelemetryIceCyan,
                accentEmerald = ApexEmeraldGreen,
                accentAmber = RacingAmberPrimary,
                shadowElevation = 6.dp,
                fadeEdgeColor = Color(0xFF151B26)
            )
        }
    }
}

internal data class MapTopOverlaySearchState(
    val searchQuery: String,
    val isSearching: Boolean,
    val searchResults: List<PoiResultItem>,
    val activePoiCategory: OsmPoiCategory?,
    val osmMapPoisCount: Int,
    val showPoiResultsList: Boolean,
    val canSearchThisArea: Boolean,
    val showInNavSearch: Boolean
)

internal data class MapTopOverlayUiState(
    val navState: ActiveNavigationUiState,
    val bleState: BleTelemetrySnapshot,
    val routingStatus: String?,
    val distanceUnit: DistanceUnit,
    val speedUnit: SpeedUnit,
    val pressureUnit: PressureUnit,
    val temperatureUnit: TemperatureUnit,
    val isLandscape: Boolean,
    val overlayPalette: MapOverlayPalette,
    val mapBearingDeg: Double,
    val search: MapTopOverlaySearchState,
    val hasSelectedTarget: Boolean,
    val hasPreviewRoutes: Boolean,
    val followUser: Boolean,
    val showToolsMenu: Boolean,
    val is3dFollow: Boolean,
    val hasRoundtripActive: Boolean,
    val savedRoutesCount: Int = 0,
    val preferredRoadsCount: Int = 0
)

internal class MapTopOverlayActions(
    val onToggleInNavSearch: () -> Unit,
    val onSearchQueryChange: (String) -> Unit,
    val onSubmitSearch: () -> Unit,
    val onClearSearch: () -> Unit,
    val onQuickCategory: (OsmPoiCategory) -> Unit,
    val onSearchThisArea: () -> Unit,
    val onTogglePoiResultsList: (Boolean) -> Unit,
    val onClearMapPois: () -> Unit,
    val onSelectSearchResult: (PoiResultItem) -> Unit,
    val onQuickAddStop: (PoiResultItem, StopInsertStrategy) -> Unit,
    val onToggleToolsMenu: () -> Unit,
    val onOpenMapConfig: () -> Unit,
    val onToggle3d: () -> Unit,
    val onToggleBleScan: () -> Unit,
    val onToggleRoadbook: () -> Unit,
    val onOpenOfflineMaps: () -> Unit,
    val onOpenPlanner: () -> Unit,
    val onToggleRainLock: () -> Unit,
    val onOpenAutoPoiSheet: () -> Unit,
    val onOpenFavoritesSheet: () -> Unit,
    val onOpenNearbyTripsSheet: () -> Unit,
    val onOpenSavedRoutes: () -> Unit = {},
    val onOpenPreferredRoads: () -> Unit = {},
    val onOffRouteAction: (OffRouteAction) -> Unit,
    val onRecenter: () -> Unit,
    val onResetNorth: () -> Unit
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BoxScope.MapTopOverlays(
    state: MapTopOverlayUiState,
    actions: MapTopOverlayActions
) {
    val navState = state.navState
    val bleState = state.bleState
    val overlayPalette = state.overlayPalette
    val search = state.search
    val isLandscape = state.isLandscape

    var isSearchFocused by remember { mutableStateOf(false) }
    val isSearchIdle = !isSearchFocused &&
        search.searchQuery.isBlank() &&
        !search.showPoiResultsList &&
        search.searchResults.isEmpty()
    val landscapeSearchFraction by animateFloatAsState(
        targetValue = if (isSearchIdle) 0.33f else 0.45f,
        label = "landscapeSearchWidth"
    )
    val landscapeTopBannerModifier = if (isLandscape) {
        Modifier.fillMaxWidth(0.42f).widthIn(min = 240.dp, max = 380.dp)
    } else {
        Modifier.fillMaxWidth()
    }
    val searchContainerModifier = if (isLandscape) {
        Modifier
            .fillMaxWidth(landscapeSearchFraction)
            .widthIn(min = 210.dp, max = if (isSearchIdle) 320.dp else 420.dp)
    } else {
        Modifier.fillMaxWidth()
    }

    Column(
        modifier = Modifier
            .align(if (isLandscape) Alignment.TopStart else Alignment.TopCenter)
            .zIndex(20f)
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (navState.isNavigating) {
            Surface(
                color = overlayPalette.surface,
                border = BorderStroke(1.5.dp, overlayPalette.accentAmber),
                shape = RoundedCornerShape(16.dp),
                shadowElevation = overlayPalette.shadowElevation,
                modifier = landscapeTopBannerModifier
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Surface(
                            color = overlayPalette.accentAmber.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = maneuverIcon(navState.nextInstruction?.turnType),
                                    contentDescription = null,
                                    tint = overlayPalette.accentAmber,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = navState.nextInstruction?.text ?: tr("Follow route", "Pokračujte po trase", "ไปตามเส้นทาง"),
                                color = overlayPalette.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${PoiResultItem.formatMetersCompact(navState.distanceToNextManeuverMeters, state.distanceUnit)} • ${navState.nextInstruction?.roadName.orEmpty().ifBlank { navState.routeName }}",
                                color = overlayPalette.accentCyan,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (navState.isRecalculating) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = overlayPalette.accentAmber)
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        // Search Along Current Road toggle — enabled EVEN DURING ACTIVE NAVIGATION!
                        FilledTonalIconButton(
                            onClick = actions.onToggleInNavSearch,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = if (search.showInNavSearch) TelemetryIceCyan else overlayPalette.surfaceElevated,
                                contentColor = if (search.showInNavSearch) Color.Black else overlayPalette.accentCyan
                            ),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = if (search.showInNavSearch) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = trRes(R.string.nav_search_along_route)
                            )
                        }
                    }
                }
            }

            if (navState.showOffRouteOptions) {
                val offRouteCardModifier = if (isLandscape) {
                    Modifier.fillMaxWidth(0.44f).widthIn(min = 250.dp, max = 420.dp)
                } else {
                    Modifier.fillMaxWidth()
                }
                Surface(
                    color = overlayPalette.surface,
                    border = BorderStroke(1.5.dp, WarningGold),
                    shape = RoundedCornerShape(14.dp),
                    shadowElevation = overlayPalette.shadowElevation,
                    modifier = offRouteCardModifier
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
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
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = WarningGold,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = trRes(R.string.nav_off_route_title, navState.offTrackMeters.roundToInt()),
                                    color = WarningGold,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            navState.offRouteAutoRecalcSecondsLeft?.let { secs ->
                                Surface(
                                    color = RacingAmberPrimary.copy(alpha = 0.2f),
                                    border = BorderStroke(1.dp, RacingAmberPrimary),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "${secs}s",
                                        color = RacingAmberPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Black,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = { actions.onOffRouteAction(OffRouteAction.REJOIN_ORIGINAL) },
                                colors = ButtonDefaults.buttonColors(containerColor = ApexEmeraldGreen),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.heightIn(min = 38.dp)
                            ) {
                                Text(trRes(R.string.nav_off_route_rejoin), color = Color.Black, fontWeight = FontWeight.Black, fontSize = 11.5.sp)
                            }
                            Button(
                                onClick = { actions.onOffRouteAction(OffRouteAction.NEW_ROUTE) },
                                colors = ButtonDefaults.buttonColors(containerColor = TelemetryIceCyan),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.heightIn(min = 38.dp)
                            ) {
                                Text(trRes(R.string.nav_off_route_new_route), color = Color.Black, fontWeight = FontWeight.Black, fontSize = 11.5.sp)
                            }
                            OutlinedButton(
                                onClick = { actions.onOffRouteAction(OffRouteAction.RETURN_TO_MISSED) },
                                border = BorderStroke(1.dp, RacingAmberPrimary),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.heightIn(min = 38.dp)
                            ) {
                                Text(trRes(R.string.nav_off_route_return), color = RacingAmberPrimary, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                            }
                            if (navState.canSkipNextWaypoint) {
                                OutlinedButton(
                                    onClick = { actions.onOffRouteAction(OffRouteAction.SKIP_WAYPOINT) },
                                    border = BorderStroke(1.dp, WarningGold),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.heightIn(min = 38.dp)
                                ) {
                                    Text(trRes(R.string.nav_off_route_skip_stop), color = WarningGold, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                                }
                            }
                            OutlinedButton(
                                onClick = { actions.onOffRouteAction(OffRouteAction.KEEP_ORIGINAL) },
                                border = BorderStroke(1.dp, TitaniumBorder),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.heightIn(min = 38.dp)
                            ) {
                                Text(trRes(R.string.nav_off_route_keep), color = Color.LightGray, fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp)
                            }
                        }
                    }
                }
            }
        }

        // Show Search Bar + Quick Category Chips in Browse mode (unless choosing preview route) OR when expanded during Active Navigation!
        if ((!navState.isNavigating && !state.hasPreviewRoutes) || (navState.isNavigating && search.showInNavSearch)) {
            DisposableEffect(Unit) {
                onDispose { isSearchFocused = false }
            }
            Column(
                modifier = searchContainerModifier,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Surface(
                    color = overlayPalette.surface,
                    border = BorderStroke(
                        1.dp,
                        if (navState.isNavigating) overlayPalette.accentCyan else overlayPalette.border
                    ),
                    shape = RoundedCornerShape(999.dp),
                    shadowElevation = overlayPalette.shadowElevation,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .padding(start = 12.dp, end = if (search.searchQuery.isNotEmpty() && !search.isSearching) 2.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            tint = overlayPalette.accentCyan,
                            modifier = Modifier.size(17.dp)
                        )
                        BasicTextField(
                            value = search.searchQuery,
                            onValueChange = actions.onSearchQueryChange,
                            singleLine = true,
                            textStyle = TextStyle(color = overlayPalette.textPrimary, fontSize = 12.5.sp),
                            cursorBrush = SolidColor(overlayPalette.textPrimary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { actions.onSubmitSearch() }),
                            decorationBox = { innerTextField ->
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (search.searchQuery.isEmpty()) {
                                        Text(
                                            text = if (navState.isNavigating) trRes(R.string.nav_search_along_route) else trRes(R.string.nav_search_placeholder),
                                            color = overlayPalette.textSecondary.copy(alpha = 0.78f),
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    innerTextField()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { isSearchFocused = it.isFocused }
                        )
                        if (search.isSearching) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = overlayPalette.accentCyan)
                        } else if (search.searchQuery.isNotEmpty()) {
                            IconButton(onClick = actions.onClearSearch, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = tr("Clear search", "Vymazať hľadanie", "ล้างการค้นหา"),
                                    tint = overlayPalette.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = actions.onSubmitSearch, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Default.ArrowForward,
                                    contentDescription = tr("Search", "Hľadať", "ค้นหา"),
                                    tint = overlayPalette.accentEmerald,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                // Quick Zero-API-Key POI Category Chips + 28.dp right-edge scroll fade
                val chipScrollState = rememberScrollState()
                val inactiveChipTextColor = if (overlayPalette.isDayMap) Color(0xFF1E293B) else Color(0xFFF1F5F9)
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(chipScrollState),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        val tripsActiveFill = Color(0xFF00796B)
                        val tripsInactiveTint = Color(0xFF00897B)
                        Surface(
                            onClick = actions.onOpenNearbyTripsSheet,
                            shape = RoundedCornerShape(999.dp),
                            color = if (state.hasRoundtripActive) tripsActiveFill else overlayPalette.chipInactiveBg,
                            border = BorderStroke(
                                if (state.hasRoundtripActive) 1.25.dp else 1.dp,
                                if (state.hasRoundtripActive) tripsActiveFill else tripsInactiveTint.copy(alpha = 0.7f)
                            ),
                            shadowElevation = 4.dp,
                            modifier = Modifier.height(28.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Loop,
                                    contentDescription = null,
                                    tint = if (state.hasRoundtripActive) Color.White else tripsInactiveTint,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = trRes(R.string.nav_nearby_trips),
                                    color = if (state.hasRoundtripActive) Color.White else inactiveChipTextColor,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                        val savedRoutesTint = overlayPalette.accentCyan
                        val savedRoutesChipLabel = if (state.savedRoutesCount > 0) {
                            String.format(
                                Locale.US,
                                "%s (%d)",
                                tr("Saved Routes", "Uložené trasy", "เส้นทางที่บันทึก"),
                                state.savedRoutesCount
                            )
                        } else {
                            tr("Saved Routes", "Uložené trasy", "เส้นทางที่บันทึก")
                        }
                        Surface(
                            onClick = actions.onOpenSavedRoutes,
                            shape = RoundedCornerShape(999.dp),
                            color = overlayPalette.chipInactiveBg,
                            border = BorderStroke(1.dp, savedRoutesTint.copy(alpha = 0.7f)),
                            shadowElevation = 4.dp,
                            modifier = Modifier.height(28.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Bookmarks,
                                    contentDescription = null,
                                    tint = savedRoutesTint,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = savedRoutesChipLabel,
                                    color = inactiveChipTextColor,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                        listOf(
                            OsmPoiCategory.CAFE,
                            OsmPoiCategory.FUEL,
                            OsmPoiCategory.RESTAURANT,
                            OsmPoiCategory.HOTEL,
                            OsmPoiCategory.VIEWPOINT,
                            OsmPoiCategory.SIGHTS,
                            OsmPoiCategory.MOTO_SHOP,
                            OsmPoiCategory.PARKING
                        ).forEach { cat ->
                            val isActive = search.activePoiCategory == cat
                            val pinCat = MapPinCategory.fromOsmCategory(cat)
                            val catColor = parseHexColorSafe(pinCat.badgeColorHex)
                            val activeChipFill = Color(0xFFE65100)
                            Surface(
                                onClick = { actions.onQuickCategory(cat) },
                                shape = RoundedCornerShape(999.dp),
                                color = if (isActive) activeChipFill else overlayPalette.chipInactiveBg,
                                border = BorderStroke(
                                    if (isActive) 1.25.dp else 1.dp,
                                    when {
                                        isActive -> activeChipFill
                                        navState.isNavigating -> overlayPalette.accentCyan.copy(alpha = 0.65f)
                                        else -> overlayPalette.chipBorder
                                    }
                                ),
                                shadowElevation = 4.dp,
                                modifier = Modifier.height(28.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = pinCat.composeIcon(),
                                        contentDescription = null,
                                        tint = if (isActive) Color.White else catColor,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = poiCategoryChipLabel(cat),
                                        color = if (isActive) Color.White else inactiveChipTextColor,
                                        fontSize = 10.5.sp,
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                    if (chipScrollState.canScrollForward) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .width(28.dp)
                                .height(28.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            Color.Transparent,
                                            overlayPalette.fadeEdgeColor.copy(alpha = 0.85f)
                                        )
                                    )
                                )
                        )
                    }
                }

                // Compact map-status pill when POIs are plotted on map (keeps map mostly unobstructed)
                if (search.osmMapPoisCount > 0 && !search.showPoiResultsList) {
                    Surface(
                        color = overlayPalette.surface,
                        border = BorderStroke(1.dp, overlayPalette.accentCyan.copy(alpha = 0.65f)),
                        shape = RoundedCornerShape(20.dp),
                        shadowElevation = overlayPalette.shadowElevation
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val activeCat = search.activePoiCategory?.let { MapPinCategory.fromOsmCategory(it) }
                            if (activeCat != null) {
                                Icon(
                                    imageVector = activeCat.composeIcon(),
                                    contentDescription = null,
                                    tint = parseHexColorSafe(activeCat.badgeColorHex),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Text(
                                text = "${search.osmMapPoisCount} POI",
                                color = overlayPalette.textPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            if (search.canSearchThisArea) {
                                Surface(
                                    onClick = actions.onSearchThisArea,
                                    color = overlayPalette.accentEmerald.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, overlayPalette.accentEmerald),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        text = trRes(R.string.nav_search_this_area),
                                        color = overlayPalette.accentEmerald,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            if (search.searchResults.isNotEmpty()) {
                                Surface(
                                    onClick = { actions.onTogglePoiResultsList(true) },
                                    color = overlayPalette.accentCyan.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, overlayPalette.accentCyan.copy(alpha = 0.7f)),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        text = trRes(R.string.nav_show_list),
                                        color = overlayPalette.accentCyan,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = actions.onClearMapPois,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = tr("Clear POIs", "Vymazať POI", "ล้างจุดสนใจ"),
                                    tint = overlayPalette.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                // Expandable Search Results Dropdown Card (only rendered when user toggles "List")
                if (search.showPoiResultsList && search.searchResults.isNotEmpty()) {
                    Surface(
                        color = overlayPalette.surface,
                        border = BorderStroke(1.dp, overlayPalette.accentCyan),
                        shape = RoundedCornerShape(14.dp),
                        shadowElevation = 8.dp,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)
                    ) {
                        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${search.searchResults.size} POI",
                                    color = overlayPalette.accentCyan,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Surface(
                                        onClick = { actions.onTogglePoiResultsList(false) },
                                        color = overlayPalette.surfaceElevated,
                                        border = BorderStroke(1.dp, overlayPalette.border),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(Icons.Default.Map, contentDescription = null, tint = overlayPalette.accentEmerald, modifier = Modifier.size(13.dp))
                                            Text(
                                                text = trRes(R.string.nav_show_map),
                                                color = overlayPalette.textPrimary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                    IconButton(onClick = actions.onClearMapPois, modifier = Modifier.size(48.dp)) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = tr("Clear POIs", "Vymazať POI", "ล้างจุดสนใจ"),
                                            tint = overlayPalette.textMuted,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }

                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(search.searchResults, key = { it.id }) { poi ->
                                    val bilingual = poi.formattedBilingualName()
                                    val distTxt = poi.formattedDistance(state.distanceUnit, includeDetour = navState.isNavigating)
                                    val isOfflinePoi = poi.source == PoiLayerSource.OFFLINE_MAPSFORGE_POI
                                    val poiPinCat = MapPinCategory.resolveForPoi(poi)
                                    val poiCatColor = parseHexColorSafe(poiPinCat.badgeColorHex)
                                    Surface(
                                        color = overlayPalette.surfaceElevated,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { actions.onSelectSearchResult(poi) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                modifier = Modifier.weight(1f),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Surface(
                                                    color = poiCatColor.copy(alpha = 0.22f),
                                                    shape = CircleShape,
                                                    modifier = Modifier.size(28.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(
                                                            imageVector = poiPinCat.composeIcon(),
                                                            contentDescription = null,
                                                            tint = poiCatColor,
                                                            modifier = Modifier.size(15.dp)
                                                        )
                                                    }
                                                }
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = bilingual,
                                                        color = overlayPalette.textPrimary,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 13.sp,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    val meta = buildList {
                                                        if (distTxt.isNotBlank()) add(distTxt)
                                                        if (isOfflinePoi) add(tr("Offline map", "Offline mapa", "แผนที่ออฟไลน์"))
                                                        val addr = poi.address.ifBlank { poi.category }
                                                        if (addr.isNotBlank() && !addr.startsWith("Offline map")) add(addr)
                                                    }.joinToString(" • ")
                                                    if (meta.isNotBlank()) {
                                                        Text(
                                                            text = meta,
                                                            color = if (isOfflinePoi) overlayPalette.accentEmerald else overlayPalette.accentCyan,
                                                            fontSize = 10.sp,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                            }
                                            if (navState.isNavigating) {
                                                TextButton(
                                                    onClick = { actions.onQuickAddStop(poi, StopInsertStrategy.OPTIMAL_DETOUR) },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                                ) {
                                                    Text(tr("+ Stop", "+ Zastávka", "+ จุดแวะ"), color = overlayPalette.accentAmber, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                                }
                                            } else {
                                                Icon(Icons.Default.Navigation, contentDescription = null, tint = overlayPalette.accentEmerald, modifier = Modifier.size(20.dp))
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

        // BRouter Auto-Download Routing Status Pill
        if (!state.routingStatus.isNullOrBlank()) {
            Surface(color = CarbonObsidianBg.copy(alpha = 0.94f), border = BorderStroke(1.dp, WarningGold), shape = RoundedCornerShape(8.dp), modifier = landscapeTopBannerModifier) {
                Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = WarningGold)
                    Text(state.routingStatus, color = WarningGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        navState.sharpCurveAlert?.let { alert ->
            val distLabel = PoiResultItem.formatMetersCompact(alert.distanceAheadMeters, state.distanceUnit)
            val speedLabel = UnitFormatter.formatSpeed(alert.recommendedSpeedKmh, state.speedUnit)
            Surface(color = RedlineCrimson.copy(alpha = 0.92f), shape = RoundedCornerShape(8.dp), modifier = landscapeTopBannerModifier) {
                Text(
                    text = "${trRes(R.string.nav_sharp_curve_warning)} ($distLabel • $speedLabel)",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(8.dp)
                )
            }
        }
        navState.passiveTrackAlertMeters?.let { dist ->
            Surface(color = WarningGold.copy(alpha = 0.92f), shape = RoundedCornerShape(8.dp), modifier = landscapeTopBannerModifier) {
                Text(
                    text = "${trRes(R.string.nav_off_track_warning, dist.toInt())} (${navState.passiveTrackAlertName.orEmpty()})",
                    color = Color.Black,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(8.dp)
                )
            }
        }
        bleState.warningMessage?.let { warn ->
            Surface(color = RedlineCrimson.copy(alpha = 0.9f), shape = RoundedCornerShape(8.dp)) {
                Text("BLE: $warn", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
        if (bleState.frontTpms != null || bleState.rearTpms != null || bleState.obd2 != null) {
            val summary = buildList {
                bleState.frontTpms?.let { add("F ${UnitFormatter.formatPressureFromPsi(it.pressurePsi, state.pressureUnit)}") }
                bleState.rearTpms?.let { add("R ${UnitFormatter.formatPressureFromPsi(it.pressurePsi, state.pressureUnit)}") }
                bleState.obd2?.estimatedGear?.let { add(if (it == "N") "N" else "G$it") }
                bleState.obd2?.engineRpm?.let { add("$it RPM") }
                bleState.obd2?.coolantTempC?.let { add(UnitFormatter.formatTemperature(it, state.temperatureUnit)) }
                (bleState.obd2?.batteryVoltageV ?: bleState.obd2?.controlModuleVoltageV)?.let {
                    add("${String.format(java.util.Locale.US, "%.1f", it)}V")
                }
                bleState.obd2?.throttlePct?.let { add("THR ${it.roundToInt()}%") }
                if (bleState.obd2?.milOn == true) add("MIL")
            }.joinToString(" • ")
            Surface(color = CarbonObsidianBg.copy(alpha = 0.85f), border = BorderStroke(1.dp, TelemetryIceCyan), shape = RoundedCornerShape(8.dp)) {
                Text("BLE: $summary", color = TelemetryIceCyan, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
    }

    // Decluttered Unified 48.dp Floating Right Controls (hidden during route preview; shifts cleanly above bottom pill / dropped-pin card)
    if (!state.hasPreviewRoutes) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    top = if (navState.isNavigating && search.showInNavSearch) 152.dp else 84.dp,
                    end = 12.dp,
                    bottom = when {
                        state.hasSelectedTarget && !isLandscape -> 230.dp
                        navState.isNavigating -> 80.dp
                        else -> 6.dp
                    }
                ),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.showToolsMenu) {
                Surface(
                    color = overlayPalette.surface,
                    border = BorderStroke(1.dp, overlayPalette.border),
                    shape = RoundedCornerShape(14.dp),
                    shadowElevation = 8.dp,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    val menuBtnPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                    val menuBtnModifier = Modifier.heightIn(min = 34.dp)
                    Column(
                        modifier = Modifier
                            .padding(6.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        TextButton(onClick = actions.onOpenNearbyTripsSheet, contentPadding = menuBtnPadding, modifier = menuBtnModifier) {
                            Icon(Icons.Default.Loop, contentDescription = null, tint = Color(0xFF00897B), modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(trRes(R.string.nav_nearby_trips), color = Color(0xFF00897B), fontSize = 12.sp, fontWeight = FontWeight.Black)
                        }
                        TextButton(onClick = actions.onOpenSavedRoutes, contentPadding = menuBtnPadding, modifier = menuBtnModifier) {
                            Icon(Icons.Default.Bookmarks, contentDescription = null, tint = overlayPalette.accentCyan, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%s (%d)",
                                    tr("Saved Routes", "Uložené trasy", "เส้นทางที่บันทึก"),
                                    state.savedRoutesCount
                                ),
                                color = overlayPalette.accentCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                        val preferredGold = if (overlayPalette.isDayMap) Color(0xFFB45309) else Color(0xFFFFD54F)
                        TextButton(onClick = actions.onOpenPreferredRoads, contentPadding = menuBtnPadding, modifier = menuBtnModifier) {
                            Icon(Icons.Default.AltRoute, contentDescription = null, tint = preferredGold, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%s (%d)",
                                    tr("Preferred Roads", "Preferované cesty", "ถนนที่ชอบ"),
                                    state.preferredRoadsCount
                                ),
                                color = preferredGold,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                        TextButton(onClick = actions.onOpenAutoPoiSheet, contentPadding = menuBtnPadding, modifier = menuBtnModifier) {
                            Icon(Icons.Default.Place, contentDescription = null, tint = overlayPalette.accentAmber, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(trRes(R.string.nav_auto_poi_title), color = overlayPalette.accentAmber, fontSize = 12.sp, fontWeight = FontWeight.Black)
                        }
                        TextButton(onClick = actions.onOpenFavoritesSheet, contentPadding = menuBtnPadding, modifier = menuBtnModifier) {
                            Icon(Icons.Default.Star, contentDescription = null, tint = if (overlayPalette.isDayMap) Color(0xFFD97706) else WarningGold, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(trRes(R.string.nav_favorites_title), color = if (overlayPalette.isDayMap) Color(0xFFD97706) else WarningGold, fontSize = 12.sp, fontWeight = FontWeight.Black)
                        }
                        TextButton(onClick = actions.onToggle3d, contentPadding = menuBtnPadding, modifier = menuBtnModifier) {
                            Text(if (state.is3dFollow) "3D → 2D" else "2D → 3D", color = overlayPalette.accentCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = actions.onOpenPlanner, contentPadding = menuBtnPadding, modifier = menuBtnModifier) {
                            Text(tr("Route Planner", "Plánovač trás", "วางแผนเส้นทาง"), color = overlayPalette.accentEmerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = actions.onToggleRoadbook, contentPadding = menuBtnPadding, modifier = menuBtnModifier) {
                            Text(tr("Rally Roadbook", "Rally Roadbook", "โร้ดบุ๊ก"), color = if (overlayPalette.isDayMap) Color(0xFFD97706) else WarningGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = actions.onToggleBleScan, contentPadding = menuBtnPadding, modifier = menuBtnModifier) {
                            Text(
                                if (bleState.isScanning) tr("Stop BLE Scan", "Zastaviť BLE", "หยุดสแกน BLE") else tr("BLE TPMS / OBD2", "BLE TPMS / OBD2", "BLE TPMS / OBD2"),
                                color = if (bleState.isScanning) overlayPalette.accentEmerald else overlayPalette.textPrimary,
                                fontSize = 12.sp
                            )
                        }
                        TextButton(onClick = actions.onToggleRainLock, contentPadding = menuBtnPadding, modifier = menuBtnModifier) {
                            Text(tr("Rain Lock", "Zámok dažďa", "ล็อกกันฝน"), color = overlayPalette.textPrimary, fontSize = 12.sp)
                        }
                        TextButton(onClick = actions.onOpenOfflineMaps, contentPadding = menuBtnPadding, modifier = menuBtnModifier) {
                            Text(tr("Download Maps", "Stiahnuť mapy", "ดาวน์โหลดแผนที่"), color = overlayPalette.accentCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Integrated Compass button (appears only when map is rotated > 2.5° from North)
            val bearingDeviation = abs(((state.mapBearingDeg + 180.0) % 360.0 + 360.0) % 360.0 - 180.0)
            if (bearingDeviation > 2.5) {
                Surface(
                    onClick = actions.onResetNorth,
                    color = overlayPalette.surface,
                    border = BorderStroke(1.dp, overlayPalette.border),
                    shape = RoundedCornerShape(14.dp),
                    shadowElevation = overlayPalette.shadowElevation,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Canvas(
                            modifier = Modifier
                                .size(24.dp)
                                .graphicsLayer { rotationZ = -state.mapBearingDeg.toFloat() }
                        ) {
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val tipOffset = size.height * 0.42f
                            val halfW = size.width * 0.18f
                            val north = Path().apply {
                                moveTo(cx, cy - tipOffset)
                                lineTo(cx + halfW, cy)
                                lineTo(cx - halfW, cy)
                                close()
                            }
                            val south = Path().apply {
                                moveTo(cx, cy + tipOffset)
                                lineTo(cx + halfW, cy)
                                lineTo(cx - halfW, cy)
                                close()
                            }
                            drawPath(north, Color(0xFFE53935))
                            drawPath(south, overlayPalette.textSecondary.copy(alpha = 0.7f))
                            drawCircle(overlayPalette.surfaceSolid, radius = 2.2.dp.toPx(), center = Offset(cx, cy))
                        }
                    }
                }
            }

            // Unified 48.dp glove-friendly FAB stack
            Surface(
                onClick = actions.onOpenMapConfig,
                color = overlayPalette.surface,
                border = BorderStroke(1.dp, overlayPalette.accentAmber.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(14.dp),
                shadowElevation = overlayPalette.shadowElevation,
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Layers, contentDescription = trRes(R.string.maps_switcher_title), tint = overlayPalette.accentAmber)
                }
            }

            Surface(
                onClick = actions.onToggleToolsMenu,
                color = if (state.showToolsMenu) RacingAmberPrimary else overlayPalette.surface,
                border = BorderStroke(1.dp, if (state.showToolsMenu) RacingAmberPrimary else overlayPalette.border),
                shape = RoundedCornerShape(14.dp),
                shadowElevation = overlayPalette.shadowElevation,
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Tune,
                        contentDescription = tr("Tools", "Nástroje", "เครื่องมือ"),
                        tint = if (state.showToolsMenu) Color.White else overlayPalette.textPrimary
                    )
                }
            }

            Surface(
                onClick = actions.onRecenter,
                color = if (state.followUser) TelemetryIceCyan else overlayPalette.surface,
                border = BorderStroke(1.dp, if (state.followUser) TelemetryIceCyan else overlayPalette.border),
                shape = RoundedCornerShape(14.dp),
                shadowElevation = overlayPalette.shadowElevation,
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (state.followUser) Icons.Default.MyLocation else Icons.Default.LocationSearching,
                        contentDescription = if (state.followUser) trRes(R.string.nav_follow_on) else trRes(R.string.nav_follow_off),
                        tint = if (state.followUser) Color.Black else overlayPalette.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun poiCategoryChipLabel(category: OsmPoiCategory): String = when (category) {
    OsmPoiCategory.FUEL -> tr("Fuel", "Palivo", "น้ำมัน")
    OsmPoiCategory.CAFE -> tr("Coffee / Cafe", "Káva", "กาแฟ")
    OsmPoiCategory.RESTAURANT -> tr("Food", "Jedlo", "อาหาร")
    OsmPoiCategory.HOTEL -> tr("Hotel", "Hotel", "โรงแรม")
    OsmPoiCategory.VIEWPOINT -> tr("Viewpoint", "Vyhliadka", "จุดชมวิว")
    OsmPoiCategory.SIGHTS -> tr("Sights & Monuments", "Pamiatky", "สถานที่ท่องเที่ยว")
    OsmPoiCategory.MOTO_SHOP -> tr("Shop", "Moto/Servis", "ร้านมอเตอร์ไซค์")
    OsmPoiCategory.PARKING -> tr("Parking", "Parkovanie", "ที่จอดรถ")
    OsmPoiCategory.HOSPITAL -> tr("Medical", "Nemocnica", "โรงพยาบาล")
}

internal fun parseHexColorSafe(hex: String): Color {
    return try {
        Color(android.graphics.Color.parseColor(hex))
    } catch (_: Exception) {
        Color(0xFF00E5FF)
    }
}

internal fun maneuverIcon(turnType: String?): ImageVector = when (turnType) {
    "LEFT", "SHARP_LEFT" -> Icons.Default.TurnLeft
    "RIGHT", "SHARP_RIGHT" -> Icons.Default.TurnRight
    "ROUNDABOUT" -> Icons.Default.RoundaboutLeft
    "ARRIVE" -> Icons.Default.Flag
    else -> Icons.Default.Straight
}
