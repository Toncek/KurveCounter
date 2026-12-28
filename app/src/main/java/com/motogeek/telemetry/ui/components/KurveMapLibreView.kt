package com.motogeek.telemetry.ui.components

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.Path as ComposePath
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.motogeek.telemetry.BuildConfig
import com.motogeek.telemetry.car.NavigationAutoZoomPolicy
import com.motogeek.telemetry.domain.dsp.DeviceHeadingMath
import com.motogeek.telemetry.domain.maps.MapColorConfig
import com.motogeek.telemetry.domain.maps.MapColorPreset
import com.motogeek.telemetry.domain.maps.MapLibreInitializer
import com.motogeek.telemetry.domain.maps.MapRenderOptions
import com.motogeek.telemetry.domain.maps.MapStyleBuilder
import com.motogeek.telemetry.domain.maps.MapVisualTheme
import com.motogeek.telemetry.domain.maps.OfflineMapFirstPolicy
import com.motogeek.telemetry.domain.maps.PassiveGpxOverlay
import com.motogeek.telemetry.domain.maps.ResolvedMapStyle
import com.motogeek.telemetry.domain.poi.PoiLayerSource
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.domain.routing.ComputedRoute
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.domain.routing.RoutePuzzleEngine
import com.motogeek.telemetry.domain.routing.RouteTerrainSegment
import com.motogeek.telemetry.domain.routing.RouteWaypoint
import com.motogeek.telemetry.service.NetworkPolicyGuard
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.HillshadeLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.PropertyValue
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterDemSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Point
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow

data class MapCameraCommand(
    val id: Long,
    val zoomDelta: Double = 0.0,
    val panDx: Float = 0f,
    val panDy: Float = 0f,
    val recenter: Boolean = false,
    val flyToLat: Double? = null,
    val flyToLon: Double? = null,
    val flyToZoom: Double? = null,
    val fitBounds: List<Pair<Double, Double>>? = null,
    val fitPaddingBottomPx: Int = 420,
    val resetNorth: Boolean = false
)

private class SmoothKurveMapView(
    context: Context,
    options: MapLibreMapOptions
) : MapView(context, options) {
    @Volatile
    var isUserTouchingMap: Boolean = false
    var onTouchDownCancelTransitions: (() -> Unit)? = null
    var onUserDragStart: (() -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragReported = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isUserTouchingMap = true
                dragReported = false
                downX = ev.x
                downY = ev.y
                parent?.requestDisallowInterceptTouchEvent(true)
                onTouchDownCancelTransitions?.invoke()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                isUserTouchingMap = true
                parent?.requestDisallowInterceptTouchEvent(true)
                if (!dragReported) {
                    dragReported = true
                    onUserDragStart?.invoke()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (!dragReported) {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (dx * dx + dy * dy > touchSlop * touchSlop || ev.pointerCount > 1) {
                        dragReported = true
                        onUserDragStart?.invoke()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isUserTouchingMap = false
                dragReported = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}

private class FollowCameraTracker {
    var wasFollowing: Boolean = false
    var lastLat: Double = Double.NaN
    var lastLon: Double = Double.NaN
    var lastBearing: Double = 0.0
    var lastIs3d: Boolean = false
    var lastZoom: Double = Double.NaN
    var manualZoomHoldUntilMs: Long = 0L
}

private class MapListenerRegistry {
    var map: MapLibreMap? = null
    var onCameraMove: MapLibreMap.OnCameraMoveListener? = null
    var onCameraIdle: MapLibreMap.OnCameraIdleListener? = null
    var onCameraMoveStarted: MapLibreMap.OnCameraMoveStartedListener? = null
    var onMapClick: MapLibreMap.OnMapClickListener? = null
    var onMapLongClick: MapLibreMap.OnMapLongClickListener? = null

    fun unregisterAll() {
        val targetMap = map
        if (targetMap != null) {
            onCameraMove?.let { runCatching { targetMap.removeOnCameraMoveListener(it) } }
            onCameraIdle?.let { runCatching { targetMap.removeOnCameraIdleListener(it) } }
            onCameraMoveStarted?.let { runCatching { targetMap.removeOnCameraMoveStartedListener(it) } }
            onMapClick?.let { runCatching { targetMap.removeOnMapClickListener(it) } }
            onMapLongClick?.let { runCatching { targetMap.removeOnMapLongClickListener(it) } }
        }
        onCameraMove = null
        onCameraIdle = null
        onCameraMoveStarted = null
        onMapClick = null
        onMapLongClick = null
        map = null
    }
}

private const val EMPTY_FC = """{"type":"FeatureCollection","features":[]}"""

private data class UserHeadingOverlayState(
    val screenX: Float,
    val screenY: Float,
    val screenAngleDeg: Float
)

private val KURVE_CUSTOM_LAYER_IDS = setOf(
    "kurve-hillshade-lyr",
    "kurve-vpoi-peaks",
    "kurve-vpoi-major",
    "kurve-vpoi-minor",
    "preview-alt-casing",
    "preview-alt-line",
    "active-route-traversed-casing",
    "active-route-traversed-line",
    "active-route-casing",
    "active-route-line",
    "active-route-beeline-line",
    "active-route-return-line",
    "active-route-terrain-line",
    "direct-connector-line",
    "preferred-roads-casing",
    "preferred-roads-line",
    "puzzle-highlight-casing",
    "puzzle-highlight-line",
    "active-route-arrows-lyr",
    "waypoints-lyr",
    "osm-poi-cluster-circles",
    "osm-poi-cluster-count",
    "osm-poi-lyr",
    "selected-pin-lyr",
    "user-puck-outer",
    "user-puck-inner"
)

@Composable
fun KurveMapLibreView(
    modifier: Modifier = Modifier,
    theme: MapVisualTheme = MapVisualTheme.NIGHT,
    resolvedStyle: ResolvedMapStyle? = null,
    colorConfig: MapColorConfig = MapColorConfig(),
    renderOptions: MapRenderOptions = MapRenderOptions(),
    localVectorPmtiles: File? = null,
    localSrtmPmtiles: File? = null,
    localMapsforgeTileUrl: String? = null,
    customStyleJson: String? = null,
    centerLat: Double = 48.1486,
    centerLon: Double = 17.1077,
    userHeadingDeg: Double? = null,
    bearingDeg: Double = 0.0,
    zoomLevel: Double = 14.0,
    is3dFollow: Boolean = false,
    followUser: Boolean = true,
    isNavigating: Boolean = false,
    isRiding: Boolean = false,
    autoZoomBySpeed: Boolean = false,
    speedKmh: Double = 0.0,
    distanceToNextManeuverMeters: Double = Double.POSITIVE_INFINITY,
    nextTurnType: String = "STRAIGHT",
    routePoints: List<RoutePoint> = emptyList(),
    traversedRoutePointIndex: Int = 0,
    waypoints: List<RouteWaypoint> = emptyList(),
    passiveOverlays: List<PassiveGpxOverlay> = emptyList(),
    osmPoiPins: List<PoiResultItem> = emptyList(),
    selectedPin: Pair<Double, Double>? = null,
    cameraCommand: MapCameraCommand? = null,
    onUserMapDrag: (() -> Unit)? = null,
    onMapClick: ((Double, Double) -> Unit)? = null,
    onMapLongClick: ((Double, Double) -> Unit)? = null,
    routeTerrainSegments: List<RouteTerrainSegment> = emptyList(),
    showTerrainColors: Boolean = false,
    previewRoutes: List<ComputedRoute> = emptyList(),
    selectedPreviewRouteId: String? = null,
    selectedPinCategory: MapPinCategory = MapPinCategory.GENERIC_PIN,
    isPoiFilterActive: Boolean = false,
    onCameraIdle: ((Double, Double, Double, Double) -> Unit)? = null,
    onBearingChanged: ((Double) -> Unit)? = null,
    onPoiClick: ((PoiResultItem) -> Unit)? = null,
    onPreviewRouteClick: ((String) -> Unit)? = null,
    onPreviewRouteTap: ((routeId: String, lat: Double, lon: Double) -> Unit)? = null,
    highlightedPuzzleSegments: List<List<RoutePoint>> = emptyList(),
    preferredRoadSegments: List<List<RoutePoint>> = emptyList(),
    outboundSplitPointIndex: Int? = null,
    isDirectBeelineRoute: Boolean = false,
    directConnectorPoints: List<Pair<Double, Double>> = emptyList(),
    showAttribution: Boolean = true,
    maxFps: Int? = null,
    lowMemoryMode: Boolean = BuildConfig.IS_DVR_LAUNCHER,
    thermalMaxFps: Int? = null,
    onFirstMapFrameRendered: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    remember(context) {
        MapLibreInitializer.ensureInitialized(context)
        true
    }

    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }
    var vectorWasCustomStyled by remember { mutableStateOf(false) }
    var isDisposed by remember { mutableStateOf(false) }
    var isMapViewDestroyed by remember { mutableStateOf(false) }
    val followTracker = remember { FollowCameraTracker() }
    val listenerRegistry = remember { MapListenerRegistry() }

    val currentOnMapClick by rememberUpdatedState(onMapClick)
    val currentOnMapLongClick by rememberUpdatedState(onMapLongClick)
    val currentOnUserMapDrag by rememberUpdatedState(onUserMapDrag)
    val currentOnCameraIdle by rememberUpdatedState(onCameraIdle)
    val currentOnBearingChanged by rememberUpdatedState(onBearingChanged)
    val currentOnPoiClick by rememberUpdatedState(onPoiClick)
    val currentOnPreviewRouteClick by rememberUpdatedState(onPreviewRouteClick)
    val currentOnPreviewRouteTap by rememberUpdatedState(onPreviewRouteTap)
    val currentPreviewRoutes by rememberUpdatedState(previewRoutes)
    val currentSelectedPreviewRouteId by rememberUpdatedState(selectedPreviewRouteId)
    val currentOsmPoiPins by rememberUpdatedState(osmPoiPins)
    val currentRenderOptions by rememberUpdatedState(renderOptions)
    val currentIsPoiFilterActive by rememberUpdatedState(isPoiFilterActive)
    val currentShowAttribution by rememberUpdatedState(showAttribution)
    val currentLowMemoryMode by rememberUpdatedState(lowMemoryMode)
    val currentFollowUser by rememberUpdatedState(followUser)
    val currentCenterLat by rememberUpdatedState(centerLat)
    val currentCenterLon by rememberUpdatedState(centerLon)
    val currentUserHeadingDeg by rememberUpdatedState(userHeadingDeg)
    val currentOnFirstMapFrameRendered by rememberUpdatedState(onFirstMapFrameRendered)
    val firstFrameFired = remember { AtomicBoolean(false) }
    var hasFirstFrameRendered by remember { mutableStateOf(false) }
    val frameListenerHolder = remember { arrayOfNulls<MapView.OnDidFinishRenderingFrameListener>(1) }
    val idleListenerHolder = remember { arrayOfNulls<MapView.OnDidBecomeIdleListener>(1) }
    val headingOverlayState = remember { mutableStateOf<UserHeadingOverlayState?>(null) }
    var lastReportedBearing by remember { mutableDoubleStateOf(Double.NaN) }

    fun refreshHeadingOverlay(map: MapLibreMap?) {
        if (map == null || isDisposed || isMapViewDestroyed) {
            headingOverlayState.value = null
            return
        }
        val hdg = currentUserHeadingDeg
        val lat = currentCenterLat
        val lon = currentCenterLon
        val validCoords = lat.isFinite() && lon.isFinite() &&
            lat in -85.0..85.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)
        if (hdg == null || !hdg.isFinite() || !validCoords) {
            if (headingOverlayState.value != null) headingOverlayState.value = null
            return
        }
        val pt = try {
            map.projection.toScreenLocation(LatLng(lat, lon))
        } catch (_: Throwable) {
            null
        } ?: return
        val mapBearing = map.cameraPosition.bearing.takeIf { it.isFinite() } ?: 0.0
        val screenAngle = DeviceHeadingMath.computeScreenHeadingDeg(hdg, mapBearing)
        if (pt.x.isFinite() && pt.y.isFinite() && screenAngle.isFinite()) {
            val next = UserHeadingOverlayState(pt.x, pt.y, screenAngle.toFloat())
            if (headingOverlayState.value != next) headingOverlayState.value = next
        }
    }

    val isOutdoorTouring = resolvedStyle?.sourceId == MapStyleBuilder.SOURCE_OUTDOOR_TOURING
    val isDarkPreset = colorConfig.preset == MapColorPreset.DARK_NIGHT ||
        colorConfig.preset == MapColorPreset.MOTO_AMBER ||
        colorConfig.preset == MapColorPreset.HIGH_CONTRAST ||
        colorConfig.safeBrightness < 0.75f
    val isOfflineMode = NetworkPolicyGuard.isFullOfflineMode(context) ||
        resolvedStyle?.sourceId?.startsWith("OFFLINE_") == true
    val currentIsOutdoorTouring by rememberUpdatedState(isOutdoorTouring)
    val currentIsDarkPreset by rememberUpdatedState(isDarkPreset)
    val currentIsOfflineMode by rememberUpdatedState(isOfflineMode)

    val mapView = remember {
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(!lowMemoryMode)
            .compassEnabled(false)
            .logoEnabled(false)
            .attributionEnabled(showAttribution)
        SmoothKurveMapView(context, options).apply {
            setBackgroundColor(0xFF090B0E.toInt())
            onTouchDownCancelTransitions = {
                if (!isDisposed && !isMapViewDestroyed) {
                    if (currentFollowUser) {
                        followTracker.manualZoomHoldUntilMs = SystemClock.uptimeMillis() + NavigationAutoZoomPolicy.MANUAL_ZOOM_HOLD_MS
                    }
                    mapLibreMap?.cancelTransitions()
                }
            }
            onUserDragStart = {
                if (!isDisposed && !isMapViewDestroyed) {
                    currentOnUserMapDrag?.invoke()
                }
            }
            onCreate(null)
            val baseMaxFps = maxFps ?: if (lowMemoryMode) 20 else null
            val initialMaxFps = listOfNotNull(baseMaxFps, thermalMaxFps?.takeIf { it > 0 }).minOrNull()
            initialMaxFps?.let { setMaximumFps(it) }
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        fun destroyMapViewOnce() {
            if (!isMapViewDestroyed) {
                isMapViewDestroyed = true
                mapView.onDestroy()
            }
        }

        val componentCallbacks = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {}

            override fun onConfigurationChanged(newConfig: Configuration) {}

            @Suppress("OVERRIDE_DEPRECATION")
            override fun onLowMemory() {
                if (mapLibreMap != null && !isDisposed && !isMapViewDestroyed) {
                    try {
                        mapView.onLowMemory()
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            if (isDisposed || isMapViewDestroyed) return@LifecycleEventObserver
            try {
                when (event) {
                    Lifecycle.Event.ON_START -> mapView.onStart()
                    Lifecycle.Event.ON_RESUME -> mapView.onResume()
                    Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                    Lifecycle.Event.ON_STOP -> mapView.onStop()
                    Lifecycle.Event.ON_DESTROY -> {
                        isDisposed = true
                        listenerRegistry.unregisterAll()
                        loadedStyle = null
                        mapLibreMap = null
                        destroyMapViewOnce()
                    }
                    else -> {}
                }
            } catch (_: Throwable) {
            }
        }
        context.registerComponentCallbacks(componentCallbacks)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            isDisposed = true
            listenerRegistry.unregisterAll()
            loadedStyle = null
            mapLibreMap = null
            mapView.onTouchDownCancelTransitions = null
            mapView.onUserDragStart = null
            frameListenerHolder[0]?.let { runCatching { mapView.removeOnDidFinishRenderingFrameListener(it) } }
            idleListenerHolder[0]?.let { runCatching { mapView.removeOnDidBecomeIdleListener(it) } }
            frameListenerHolder[0] = null
            idleListenerHolder[0] = null
            lifecycleOwner.lifecycle.removeObserver(observer)
            try {
                context.unregisterComponentCallbacks(componentCallbacks)
            } catch (_: Throwable) {
            }
            if (!isMapViewDestroyed) {
                try {
                    mapView.onPause()
                    mapView.onStop()
                } catch (_: Throwable) {
                }
                try {
                    destroyMapViewOnce()
                } catch (_: Throwable) {
                }
            }
        }
    }

    val effectiveStyleUrl = resolvedStyle?.styleUrl
    val effectiveStyleJson = remember(
        resolvedStyle?.sourceId,
        resolvedStyle?.styleUrl,
        resolvedStyle?.styleJson,
        theme,
        localVectorPmtiles?.absolutePath,
        localSrtmPmtiles?.absolutePath,
        localMapsforgeTileUrl,
        customStyleJson
    ) {
        when {
            resolvedStyle?.styleUrl != null -> null
            resolvedStyle?.styleJson != null -> resolvedStyle.styleJson
            customStyleJson != null -> customStyleJson
            else -> MapStyleBuilder.buildStyleJson(
                theme = theme,
                localVectorPmtiles = localVectorPmtiles,
                localSrtmPmtiles = localSrtmPmtiles,
                localMapsforgeTileUrl = localMapsforgeTileUrl
            )
        }
    }

    LaunchedEffect(mapLibreMap, showAttribution) {
        if (isDisposed || mapView.isDestroyed) return@LaunchedEffect
        mapLibreMap?.uiSettings?.isAttributionEnabled = showAttribution
    }

    var hadMaxFpsApplied by remember {
        mutableStateOf(
            listOfNotNull(
                maxFps ?: if (lowMemoryMode) 20 else null,
                thermalMaxFps?.takeIf { it > 0 }
            ).isNotEmpty()
        )
    }
    LaunchedEffect(maxFps, thermalMaxFps, lowMemoryMode) {
        if (isDisposed || isMapViewDestroyed || mapView.isDestroyed) return@LaunchedEffect
        val baseMaxFps = maxFps ?: if (lowMemoryMode) 20 else null
        val effectiveMaxFps = listOfNotNull(baseMaxFps, thermalMaxFps?.takeIf { it > 0 }).minOrNull()
        if (effectiveMaxFps != null) {
            mapView.setMaximumFps(effectiveMaxFps)
            hadMaxFpsApplied = true
        } else if (hadMaxFpsApplied) {
            mapView.setMaximumFps(Int.MAX_VALUE)
            hadMaxFpsApplied = false
        }
    }

    LaunchedEffect(resolvedStyle?.sourceId) {
        syncMapLibreNetworkPolicy(context, resolvedStyle?.sourceId)
    }

    // Reload base style ONLY when the chosen map source/URL/base JSON actually changes — never touch camera!
    val styleReloadKey = remember(resolvedStyle?.sourceId, effectiveStyleUrl, effectiveStyleJson) {
        "${resolvedStyle?.sourceId.orEmpty()}|${effectiveStyleUrl.orEmpty()}|${effectiveStyleJson?.hashCode() ?: 0}"
    }

    LaunchedEffect(mapLibreMap, styleReloadKey) {
        if (isDisposed || mapView.isDestroyed) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        loadedStyle = null
        vectorWasCustomStyled = false
        try {
            syncMapLibreNetworkPolicy(context, resolvedStyle?.sourceId)
            val builder = if (!effectiveStyleUrl.isNullOrBlank()) {
                Style.Builder().fromUri(effectiveStyleUrl)
            } else {
                Style.Builder().fromJson(effectiveStyleJson ?: MapStyleBuilder.buildStyleJson(theme))
            }
            val isVectorBase = !effectiveStyleUrl.isNullOrBlank() || localVectorPmtiles != null
            map.setStyle(builder) { style ->
                if (!isDisposed && !mapView.isDestroyed && style.isFullyLoaded && map.style === style) {
                    runCatching {
                        if (map.locationComponent.isLocationComponentActivated) {
                            map.locationComponent.isLocationComponentEnabled = false
                        }
                    }
                    MapMarkerIcons.registerAllOnStyle(style)
                    val showPuck = currentUserHeadingDeg?.isFinite() != true
                    ensureKurveSourcesAndLayers(style, colorConfig.safeRouteHex, showUserPuck = showPuck)
                    updateUserPuckLayer(style, currentCenterLat, currentCenterLon, showUserPuck = showPuck)
                    loadedStyle = style
                    if (isVectorBase) {
                        applyVectorRenderOptions(style, currentRenderOptions)
                        applyOutdoorTouringStyleAndHillshade(
                            style = style,
                            isOutdoorTouring = currentIsOutdoorTouring,
                            isDarkPreset = currentIsDarkPreset,
                            isOfflineMode = currentIsOfflineMode
                        )
                        ensureInstantVectorPoiLayers(style, currentRenderOptions, currentIsPoiFilterActive)
                    }
                    if (!firstFrameFired.get()) {
                        mapView.postDelayed({
                            if (!isDisposed && !isMapViewDestroyed && firstFrameFired.compareAndSet(false, true)) {
                                hasFirstFrameRendered = true
                                currentOnFirstMapFrameRendered?.invoke()
                            }
                        }, 250L)
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    // 1. Active route + terrain segments + preview alternative routes
    LaunchedEffect(
        mapLibreMap,
        loadedStyle,
        routePoints,
        traversedRoutePointIndex,
        outboundSplitPointIndex,
        routeTerrainSegments,
        showTerrainColors,
        previewRoutes,
        selectedPreviewRouteId,
        colorConfig.safeRouteHex,
        isDirectBeelineRoute,
        directConnectorPoints
    ) {
        if (isDisposed || isMapViewDestroyed || mapView.isDestroyed) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        val initialStyle = map.style?.takeIf { it.isFullyLoaded && it === loadedStyle } ?: return@LaunchedEffect
        try {
            val prepared = withContext(Dispatchers.Default) {
                buildRouteGeoJson(
                    routePoints = routePoints,
                    traversedRoutePointIndex = traversedRoutePointIndex,
                    routeTerrainSegments = routeTerrainSegments,
                    showTerrainColors = showTerrainColors,
                    previewRoutes = previewRoutes,
                    selectedPreviewRouteId = selectedPreviewRouteId,
                    outboundSplitPointIndex = outboundSplitPointIndex,
                    directConnectorPoints = directConnectorPoints
                )
            }
            if (isDisposed || isMapViewDestroyed || mapView.isDestroyed) return@LaunchedEffect
            val style = mapLibreMap?.style?.takeIf {
                it.isFullyLoaded && it === loadedStyle && it === initialStyle
            } ?: return@LaunchedEffect
            ensureKurveSourcesAndLayers(style, colorConfig.safeRouteHex, showUserPuck = currentUserHeadingDeg?.isFinite() != true)
            applyRouteGeoJsonLayers(
                style = style,
                prepared = prepared,
                routeColorHex = colorConfig.safeRouteHex,
                isDirectBeelineRoute = isDirectBeelineRoute
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
    }

    // 2. Passive GPX/KML overlays
    LaunchedEffect(mapLibreMap, loadedStyle, passiveOverlays) {
        if (isDisposed || mapView.isDestroyed) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        val style = map.style?.takeIf { it.isFullyLoaded && it === loadedStyle } ?: return@LaunchedEffect
        try {
            ensureKurveSourcesAndLayers(style, colorConfig.safeRouteHex, showUserPuck = currentUserHeadingDeg?.isFinite() != true)
            updatePassiveOverlayLayers(style, passiveOverlays)
        } catch (_: Throwable) {
        }
    }

    // 2b. Preferred roads highlight layer (gold)
    LaunchedEffect(mapLibreMap, loadedStyle, preferredRoadSegments) {
        if (isDisposed || isMapViewDestroyed || mapView.isDestroyed) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        val initialStyle = map.style?.takeIf { it.isFullyLoaded && it === loadedStyle } ?: return@LaunchedEffect
        try {
            val geoJson = withContext(Dispatchers.Default) {
                buildMultiLineGeoJson(preferredRoadSegments)
            }
            if (isDisposed || isMapViewDestroyed || mapView.isDestroyed) return@LaunchedEffect
            val style = mapLibreMap?.style?.takeIf {
                it.isFullyLoaded && it === loadedStyle && it === initialStyle
            } ?: return@LaunchedEffect
            ensureKurveSourcesAndLayers(style, colorConfig.safeRouteHex, showUserPuck = currentUserHeadingDeg?.isFinite() != true)
            style.getSourceAs<GeoJsonSource>("preferred-roads-src")?.setGeoJson(geoJson)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
    }

    // 2c. Puzzle picked-pieces highlight layer (magenta)
    LaunchedEffect(mapLibreMap, loadedStyle, highlightedPuzzleSegments) {
        if (isDisposed || isMapViewDestroyed || mapView.isDestroyed) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        val initialStyle = map.style?.takeIf { it.isFullyLoaded && it === loadedStyle } ?: return@LaunchedEffect
        try {
            val geoJson = withContext(Dispatchers.Default) {
                buildMultiLineGeoJson(highlightedPuzzleSegments)
            }
            if (isDisposed || isMapViewDestroyed || mapView.isDestroyed) return@LaunchedEffect
            val style = mapLibreMap?.style?.takeIf {
                it.isFullyLoaded && it === loadedStyle && it === initialStyle
            } ?: return@LaunchedEffect
            ensureKurveSourcesAndLayers(style, colorConfig.safeRouteHex, showUserPuck = currentUserHeadingDeg?.isFinite() != true)
            style.getSourceAs<GeoJsonSource>("puzzle-highlight-src")?.setGeoJson(geoJson)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
    }

    // 3. Waypoints, OSM POIs, and Selected Pin (custom category icons)
    LaunchedEffect(
        mapLibreMap,
        loadedStyle,
        waypoints,
        osmPoiPins,
        selectedPin,
        selectedPinCategory
    ) {
        if (isDisposed || isMapViewDestroyed || mapView.isDestroyed) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        val initialStyle = map.style?.takeIf { it.isFullyLoaded && it === loadedStyle } ?: return@LaunchedEffect
        try {
            val prepared = withContext(Dispatchers.Default) {
                buildMarkerGeoJson(
                    waypoints = waypoints,
                    osmPoiPins = osmPoiPins.filter { it.canPlotOnOsmMap }, // STRICT LEGAL GUARD: never plot Google Places on OSM!
                    selectedPin = selectedPin,
                    selectedPinCategory = selectedPinCategory
                )
            }
            if (isDisposed || isMapViewDestroyed || mapView.isDestroyed) return@LaunchedEffect
            val style = mapLibreMap?.style?.takeIf {
                it.isFullyLoaded && it === loadedStyle && it === initialStyle
            } ?: return@LaunchedEffect
            MapMarkerIcons.registerAll(style)
            ensureKurveSourcesAndLayers(style, colorConfig.safeRouteHex, showUserPuck = currentUserHeadingDeg?.isFinite() != true)
            applyMarkerGeoJsonLayers(
                style = style,
                prepared = prepared
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
    }

    // 4. User vehicle puck ONLY (never re-serializes routes/POIs/waypoints on GPS ticks!)
    LaunchedEffect(mapLibreMap, loadedStyle, centerLat, centerLon, userHeadingDeg) {
        if (isDisposed || mapView.isDestroyed) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        refreshHeadingOverlay(map)
        val style = map.style?.takeIf { it.isFullyLoaded && it === loadedStyle } ?: return@LaunchedEffect
        try {
            val showPuck = userHeadingDeg?.isFinite() != true
            ensureKurveSourcesAndLayers(style, colorConfig.safeRouteHex, showUserPuck = showPuck)
            updateUserPuckLayer(style, centerLat, centerLon, showUserPuck = showPuck)
            refreshHeadingOverlay(map)
        } catch (_: Throwable) {
        }
    }

    // Live in-place map recoloring + vector language/text-scale/layer toggles WITHOUT moving camera
    LaunchedEffect(mapLibreMap, loadedStyle, colorConfig, renderOptions, isPoiFilterActive, isOutdoorTouring, isDarkPreset, isOfflineMode) {
        if (isDisposed || mapView.isDestroyed) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        val style = map.style?.takeIf { it.isFullyLoaded && it === loadedStyle } ?: return@LaunchedEffect
        val isVectorBase = !effectiveStyleUrl.isNullOrBlank() || localVectorPmtiles != null
        val isDefaultColor = colorConfig.preset == MapColorPreset.DEFAULT &&
            colorConfig.safeHue == 0f &&
            colorConfig.safeSat == 0f &&
            colorConfig.safeContrast == 0f &&
            abs(colorConfig.safeBrightness - 1f) < 0.02f

        try {
            if (isVectorBase && isDefaultColor && vectorWasCustomStyled) {
                // Clear loadedStyle BEFORE setStyle so concurrent GPS recompositions never touch the superseded style!
                loadedStyle = null
                vectorWasCustomStyled = false
                syncMapLibreNetworkPolicy(context, resolvedStyle?.sourceId)
                val builder = if (!effectiveStyleUrl.isNullOrBlank()) {
                    Style.Builder().fromUri(effectiveStyleUrl)
                } else {
                    Style.Builder().fromJson(effectiveStyleJson ?: MapStyleBuilder.buildStyleJson(theme))
                }
                map.setStyle(builder) { freshStyle ->
                    if (!isDisposed && !mapView.isDestroyed && freshStyle.isFullyLoaded && map.style === freshStyle) {
                        runCatching {
                            if (map.locationComponent.isLocationComponentActivated) {
                                map.locationComponent.isLocationComponentEnabled = false
                            }
                        }
                        MapMarkerIcons.registerAllOnStyle(freshStyle)
                        val showPuck = currentUserHeadingDeg?.isFinite() != true
                        ensureKurveSourcesAndLayers(freshStyle, colorConfig.safeRouteHex, showUserPuck = showPuck)
                        updateUserPuckLayer(freshStyle, currentCenterLat, currentCenterLon, showUserPuck = showPuck)
                        loadedStyle = freshStyle
                        applyVectorRenderOptions(freshStyle, renderOptions)
                        applyOutdoorTouringStyleAndHillshade(
                            style = freshStyle,
                            isOutdoorTouring = isOutdoorTouring,
                            isDarkPreset = isDarkPreset,
                            isOfflineMode = isOfflineMode
                        )
                        ensureInstantVectorPoiLayers(freshStyle, renderOptions, isPoiFilterActive)
                    }
                }
            } else {
                applyLiveMapColors(style, colorConfig, isVectorBase)
                ensureInstantVectorPoiLayers(style, renderOptions, isPoiFilterActive)
                if (isVectorBase) {
                    applyVectorRenderOptions(style, renderOptions)
                    applyOutdoorTouringStyleAndHillshade(
                        style = style,
                        isOutdoorTouring = isOutdoorTouring,
                        isDarkPreset = isDarkPreset,
                        isOfflineMode = isOfflineMode
                    )
                    if (!isDefaultColor) {
                        vectorWasCustomStyled = true
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    // Smooth GPS follow camera: guard against active finger touch, skip tiny jitter, ignore bearing in 2D
    LaunchedEffect(
        mapLibreMap,
        centerLat,
        centerLon,
        bearingDeg,
        is3dFollow,
        followUser,
        isNavigating,
        isRiding,
        autoZoomBySpeed,
        speedKmh,
        distanceToNextManeuverMeters,
        nextTurnType
    ) {
        if (!followUser) {
            followTracker.wasFollowing = false
            return@LaunchedEffect
        }
        if (isDisposed || mapView.isUserTouchingMap) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        val safeLat = centerLat.takeIf { it.isFinite() && it in -85.0..85.0 } ?: return@LaunchedEffect
        val safeLon = centerLon.takeIf { it.isFinite() && it in -180.0..180.0 } ?: return@LaunchedEffect
        val targetBearing = if (is3dFollow && bearingDeg.isFinite()) bearingDeg else 0.0

        if (!followTracker.wasFollowing) {
            followTracker.manualZoomHoldUntilMs = 0L
        }

        val currentCamZoom = map.cameraPosition.zoom.takeIf { it.isFinite() && it > 2.0 } ?: zoomLevel
        val useAutoZoom = NavigationAutoZoomPolicy.shouldApplyAutoZoom(
            isNavigating = isNavigating,
            isRiding = isRiding,
            speedKmh = speedKmh,
            autoZoomBySpeed = autoZoomBySpeed,
            isManualZoomHeld = SystemClock.uptimeMillis() < followTracker.manualZoomHoldUntilMs
        )
        val targetZoom = if (useAutoZoom) {
            val desiredZoom = NavigationAutoZoomPolicy.computeTargetZoom(
                speedKmh = speedKmh,
                distanceToNextManeuverMeters = distanceToNextManeuverMeters,
                turnType = nextTurnType,
                isCarDisplay = false
            )
            NavigationAutoZoomPolicy.smoothZoom(
                currentZoom = currentCamZoom,
                targetZoom = desiredZoom
            )
        } else {
            currentCamZoom
        }
        val targetTilt = if (useAutoZoom) {
            NavigationAutoZoomPolicy.computeTargetTilt(
                speedKmh = speedKmh,
                is3dFollow = is3dFollow,
                distanceToNextManeuverMeters = distanceToNextManeuverMeters,
                turnType = nextTurnType
            )
        } else {
            if (is3dFollow) 48.0 else 0.0
        }
        val zoomDelta = if (followTracker.lastZoom.isFinite()) {
            abs(targetZoom - followTracker.lastZoom)
        } else {
            Double.POSITIVE_INFINITY
        }

        if (followTracker.wasFollowing &&
            followTracker.lastIs3d == is3dFollow &&
            followTracker.lastLat.isFinite() &&
            followTracker.lastLon.isFinite()
        ) {
            val movedMeters = GeoUtils.distanceMeters(
                followTracker.lastLat,
                followTracker.lastLon,
                safeLat,
                safeLon
            )
            val bearingDiff = abs(GeoUtils.angleDiffDeg(followTracker.lastBearing, targetBearing))
            if (movedMeters < 1.5 && bearingDiff < 2.5 && (!useAutoZoom || zoomDelta < NavigationAutoZoomPolicy.DEFAULT_DEADBAND)) {
                return@LaunchedEffect
            }
        }

        try {
            val pos = CameraPosition.Builder()
                .target(LatLng(safeLat, safeLon))
                .zoom(targetZoom)
                .bearing(targetBearing)
                .tilt(targetTilt)
                .build()
            map.easeCamera(CameraUpdateFactory.newCameraPosition(pos), 300)
            followTracker.wasFollowing = true
            followTracker.lastLat = safeLat
            followTracker.lastLon = safeLon
            followTracker.lastBearing = targetBearing
            followTracker.lastIs3d = is3dFollow
            followTracker.lastZoom = targetZoom
        } catch (_: Throwable) {
        }
    }

    var lastExecutedCommandId by remember { mutableLongStateOf(0L) }
    LaunchedEffect(mapLibreMap, cameraCommand?.id) {
        if (isDisposed) return@LaunchedEffect
        val cmd = cameraCommand ?: return@LaunchedEffect
        if (cmd.id == lastExecutedCommandId) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        lastExecutedCommandId = cmd.id
        try {
            when {
                !cmd.fitBounds.isNullOrEmpty() -> {
                    val validPts = cmd.fitBounds.filter { (lat, lon) ->
                        lat.isFinite() && lon.isFinite() && lat in -85.0..85.0 && lon in -180.0..180.0
                    }
                    if (validPts.size >= 2) {
                        val minLat = validPts.minOf { it.first }
                        val maxLat = validPts.maxOf { it.first }
                        val minLon = validPts.minOf { it.second }
                        val maxLon = validPts.maxOf { it.second }
                        if (abs(maxLat - minLat) > 1e-5 || abs(maxLon - minLon) > 1e-5) {
                            val builder = LatLngBounds.Builder()
                            validPts.forEach { (lat, lon) -> builder.include(LatLng(lat, lon)) }
                            val bounds = builder.build()
                            map.easeCamera(
                                CameraUpdateFactory.newLatLngBounds(
                                    bounds,
                                    72,
                                    140,
                                    72,
                                    cmd.fitPaddingBottomPx.coerceAtLeast(48)
                                ),
                                450
                            )
                        } else {
                            val pt = validPts.first()
                            map.easeCamera(
                                CameraUpdateFactory.newCameraPosition(
                                    CameraPosition.Builder()
                                        .target(LatLng(pt.first, pt.second))
                                        .zoom(14.0)
                                        .bearing(0.0)
                                        .tilt(0.0)
                                        .build()
                                ),
                                450
                            )
                        }
                    } else if (validPts.size == 1) {
                        val pt = validPts.first()
                        map.easeCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder()
                                    .target(LatLng(pt.first, pt.second))
                                    .zoom(14.0)
                                    .bearing(0.0)
                                    .tilt(0.0)
                                    .build()
                            ),
                            450
                        )
                    }
                }
                cmd.flyToLat != null && cmd.flyToLon != null && cmd.flyToLat.isFinite() && cmd.flyToLon.isFinite() -> {
                    val targetZoom = cmd.flyToZoom ?: map.cameraPosition.zoom.takeIf { it.isFinite() }?.coerceAtLeast(13.0) ?: 13.5
                    map.animateCamera(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder()
                                .target(LatLng(cmd.flyToLat.coerceIn(-85.0, 85.0), cmd.flyToLon.coerceIn(-180.0, 180.0)))
                                .zoom(targetZoom)
                                .bearing(0.0)
                                .tilt(0.0)
                                .build()
                        ),
                        450
                    )
                }
                cmd.resetNorth -> {
                    val camPos = map.cameraPosition
                    val target = camPos.target
                    val curZoom = camPos.zoom.takeIf { it.isFinite() } ?: zoomLevel
                    if (target != null && target.latitude.isFinite() && target.longitude.isFinite()) {
                        map.animateCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder()
                                    .target(target)
                                    .zoom(curZoom)
                                    .bearing(0.0)
                                    .tilt(camPos.tilt)
                                    .build()
                            ),
                            300
                        )
                    }
                }
                cmd.recenter -> {
                    followTracker.manualZoomHoldUntilMs = 0L
                    val safeLat = centerLat.takeIf { it.isFinite() && it in -85.0..85.0 } ?: 48.1486
                    val safeLon = centerLon.takeIf { it.isFinite() && it in -180.0..180.0 } ?: 17.1077
                    val recenterUseAutoZoom = NavigationAutoZoomPolicy.shouldApplyAutoZoom(
                        isNavigating = isNavigating,
                        isRiding = isRiding,
                        speedKmh = speedKmh,
                        autoZoomBySpeed = autoZoomBySpeed,
                        isManualZoomHeld = false
                    )
                    val recenterZoom = if (recenterUseAutoZoom) {
                        NavigationAutoZoomPolicy.computeTargetZoom(
                            speedKmh = speedKmh,
                            distanceToNextManeuverMeters = distanceToNextManeuverMeters,
                            turnType = nextTurnType,
                            isCarDisplay = false
                        )
                    } else {
                        zoomLevel
                    }
                    val recenterTilt = if (recenterUseAutoZoom) {
                        NavigationAutoZoomPolicy.computeTargetTilt(
                            speedKmh = speedKmh,
                            is3dFollow = is3dFollow,
                            distanceToNextManeuverMeters = distanceToNextManeuverMeters,
                            turnType = nextTurnType
                        )
                    } else {
                        if (is3dFollow) 48.0 else 0.0
                    }
                    map.animateCamera(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder()
                                .target(LatLng(safeLat, safeLon))
                                .zoom(recenterZoom)
                                .bearing(if (is3dFollow && bearingDeg.isFinite()) bearingDeg else 0.0)
                                .tilt(recenterTilt)
                                .build()
                        ),
                        300
                    )
                    followTracker.lastZoom = recenterZoom
                }
                else -> {
                    if (cmd.zoomDelta != 0.0 && cmd.zoomDelta.isFinite()) {
                        followTracker.manualZoomHoldUntilMs = SystemClock.uptimeMillis() + NavigationAutoZoomPolicy.MANUAL_ZOOM_HOLD_MS
                        map.animateCamera(CameraUpdateFactory.zoomBy(cmd.zoomDelta), 200)
                    }
                    if ((cmd.panDx != 0f || cmd.panDy != 0f) && cmd.panDx.isFinite() && cmd.panDy.isFinite()) {
                        map.scrollBy(cmd.panDx, cmd.panDy)
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    val chevronPath = remember { ComposePath() }
    Box(
        modifier = modifier.background(ComposeColor(0xFF090B0E))
    ) {
        AndroidView(
            factory = {
                mapView.apply {
                    if (frameListenerHolder[0] == null && !firstFrameFired.get()) {
                        val notifyFirstFrameOnce = {
                            if (!isDisposed && !isMapViewDestroyed && firstFrameFired.compareAndSet(false, true)) {
                                hasFirstFrameRendered = true
                                currentOnFirstMapFrameRendered?.invoke()
                                post {
                                    frameListenerHolder[0]?.let { runCatching { removeOnDidFinishRenderingFrameListener(it) } }
                                    idleListenerHolder[0]?.let { runCatching { removeOnDidBecomeIdleListener(it) } }
                                    frameListenerHolder[0] = null
                                    idleListenerHolder[0] = null
                                }
                            }
                        }
                        val frameListener = MapView.OnDidFinishRenderingFrameListener { fully, _, _ ->
                            if (fully) notifyFirstFrameOnce()
                        }
                        val idleListener = MapView.OnDidBecomeIdleListener {
                            notifyFirstFrameOnce()
                        }
                        frameListenerHolder[0] = frameListener
                        idleListenerHolder[0] = idleListener
                        addOnDidFinishRenderingFrameListener(frameListener)
                        addOnDidBecomeIdleListener(idleListener)
                    }
                    getMapAsync { map ->
                        if (isDisposed || isMapViewDestroyed) return@getMapAsync
                        listenerRegistry.unregisterAll()
                        mapLibreMap = map
                        runCatching {
                            if (map.locationComponent.isLocationComponentActivated) {
                                map.locationComponent.isLocationComponentEnabled = false
                            }
                        }
                        if (currentLowMemoryMode) {
                            map.setPrefetchZoomDelta(0)
                            map.setPrefetchesTiles(false)
                        }
                        map.uiSettings.apply {
                            isCompassEnabled = false
                            isLogoEnabled = false
                            isAttributionEnabled = currentShowAttribution
                            isScrollGesturesEnabled = true
                            isHorizontalScrollGesturesEnabled = true
                            isZoomGesturesEnabled = true
                            isRotateGesturesEnabled = true
                            isTiltGesturesEnabled = true
                            isDoubleTapGesturesEnabled = true
                            isQuickZoomGesturesEnabled = true
                            isFlingVelocityAnimationEnabled = true
                            isScaleVelocityAnimationEnabled = true
                            isRotateVelocityAnimationEnabled = true
                            isDisableRotateWhenScaling = true
                            isIncreaseScaleThresholdWhenRotating = true
                        }
                        val safeLat = centerLat.takeIf { it.isFinite() && it in -85.0..85.0 } ?: 48.1486
                        val safeLon = centerLon.takeIf { it.isFinite() && it in -180.0..180.0 } ?: 17.1077
                        val safeZoom = zoomLevel.takeIf { it.isFinite() && it in 1.0..22.0 } ?: 14.0
                        map.moveCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder()
                                    .target(LatLng(safeLat, safeLon))
                                    .zoom(safeZoom)
                                    .build()
                            )
                        )
                        fun reportBearingIfChanged() {
                            val cb = currentOnBearingChanged ?: return
                            val bearing = map.cameraPosition.bearing
                            if (!bearing.isFinite()) return
                            val normalized = ((bearing % 360.0) + 360.0) % 360.0
                            if (!lastReportedBearing.isFinite() ||
                                abs(GeoUtils.angleDiffDeg(lastReportedBearing, normalized)) > 2.0
                            ) {
                                lastReportedBearing = normalized
                                cb.invoke(normalized)
                            }
                        }

                        reportCameraIdle(map, currentOnCameraIdle)
                        reportBearingIfChanged()
                        refreshHeadingOverlay(map)

                        val cameraMoveListener = MapLibreMap.OnCameraMoveListener {
                            if (!isDisposed && !isMapViewDestroyed) {
                                reportBearingIfChanged()
                                refreshHeadingOverlay(map)
                            }
                        }
                        val cameraIdleListener = MapLibreMap.OnCameraIdleListener {
                            if (!isDisposed && !isMapViewDestroyed) {
                                reportCameraIdle(map, currentOnCameraIdle)
                                reportBearingIfChanged()
                                refreshHeadingOverlay(map)
                            }
                        }
                        // Immediately drop follow mode when user pans, drags, rotates, or pinches!
                        val cameraMoveStartedListener = MapLibreMap.OnCameraMoveStartedListener { reason ->
                            if (!isDisposed && !isMapViewDestroyed && reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                                if (currentFollowUser) {
                                    followTracker.manualZoomHoldUntilMs = SystemClock.uptimeMillis() + NavigationAutoZoomPolicy.MANUAL_ZOOM_HOLD_MS
                                }
                                currentOnUserMapDrag?.invoke()
                            }
                        }
                        val mapClickListener = MapLibreMap.OnMapClickListener { point ->
                            if (isDisposed || isMapViewDestroyed) return@OnMapClickListener false
                            val hitHalfPx = 34f * context.resources.displayMetrics.density
                            val screenPt = map.projection.toScreenLocation(point)
                            val hitBox = RectF(
                                screenPt.x - hitHalfPx,
                                screenPt.y - hitHalfPx,
                                screenPt.x + hitHalfPx,
                                screenPt.y + hitHalfPx
                            )
                            val clusterFeatures = try {
                                map.queryRenderedFeatures(hitBox, "osm-poi-cluster-circles")
                            } catch (_: Throwable) {
                                emptyList()
                            }
                            val hitCluster = clusterFeatures.firstOrNull()
                            if (hitCluster != null) {
                                val centerPt = hitCluster.geometry() as? Point
                                val targetLatLng = if (centerPt != null && centerPt.latitude().isFinite() && centerPt.longitude().isFinite()) {
                                    LatLng(centerPt.latitude(), centerPt.longitude())
                                } else {
                                    point
                                }
                                val curZoom = map.cameraPosition.zoom.takeIf { it.isFinite() } ?: zoomLevel
                                val nextZoom = (curZoom + 2.2).coerceAtMost(15.5)
                                map.animateCamera(
                                    CameraUpdateFactory.newLatLngZoom(targetLatLng, nextZoom),
                                    350
                                )
                                return@OnMapClickListener true
                            }
                            val poiCb = currentOnPoiClick
                            if (poiCb != null) {
                                val poiFeatures = try {
                                    map.queryRenderedFeatures(hitBox, "osm-poi-lyr")
                                } catch (_: Throwable) {
                                    emptyList()
                                }
                                val hitFeature = poiFeatures.firstOrNull()
                                if (hitFeature != null) {
                                    val poiId = hitFeature.getStringProperty("poiId")
                                    val matchedPoi = currentOsmPoiPins.firstOrNull { it.id == poiId }
                                        ?: currentOsmPoiPins.minByOrNull {
                                            GeoUtils.distanceMeters(point.latitude, point.longitude, it.latitude, it.longitude)
                                        }
                                    if (matchedPoi != null) {
                                        poiCb.invoke(matchedPoi)
                                        return@OnMapClickListener true
                                    }
                                }
                                val vectorFeatures = try {
                                    map.queryRenderedFeatures(
                                        hitBox,
                                        "kurve-vpoi-major",
                                        "kurve-vpoi-minor",
                                        "kurve-vpoi-peaks"
                                    )
                                } catch (_: Throwable) {
                                    emptyList()
                                }
                                val hitVector = vectorFeatures.firstOrNull()
                                if (hitVector != null) {
                                    val (vLat, vLon) = (hitVector.geometry() as? Point)?.let {
                                        it.latitude() to it.longitude()
                                    } ?: (point.latitude to point.longitude)
                                    val rawName = runCatching { hitVector.getStringProperty("name") }
                                        .getOrNull()?.trim().orEmpty()
                                    val nameEn = runCatching { hitVector.getStringProperty("name:en") }
                                        .getOrNull()?.trim()?.takeIf { it.isNotBlank() }
                                    val nameLatin = runCatching { hitVector.getStringProperty("name:latin") }
                                        .getOrNull()?.trim()?.takeIf { it.isNotBlank() }
                                    val rawClass = runCatching { hitVector.getStringProperty("class") }
                                        .getOrNull()?.trim()?.takeIf { it.isNotBlank() }
                                    val poiSubclass = runCatching { hitVector.getStringProperty("subclass") }
                                        .getOrNull()?.trim()?.takeIf { it.isNotBlank() }
                                    val ele = runCatching {
                                        if (hitVector.hasProperty("ele")) {
                                            hitVector.getNumberProperty("ele")?.toDouble()
                                                ?: hitVector.getStringProperty("ele")?.toDoubleOrNull()
                                        } else {
                                            null
                                        }
                                    }.getOrNull()?.takeIf { it.isFinite() }
                                    val poiClass = rawClass ?: if (poiSubclass == null && ele != null) "peak" else null
                                    val localName = rawName.ifBlank { nameLatin ?: nameEn ?: "" }
                                    val englishName = nameEn ?: nameLatin
                                    val subtitle = MapMarkerIcons.formatOpenMapTilesSubtitle(poiClass, poiSubclass, ele)
                                    val displayName = localName.ifBlank {
                                        englishName ?: subtitle.ifBlank { "Point of Interest" }
                                    }
                                    val categoryName = MapMarkerIcons.resolveFromOpenMapTiles(
                                        poiClass,
                                        poiSubclass,
                                        displayName
                                    ).name
                                    val vectorPoi = PoiResultItem(
                                        id = "vpoi_${"%.5f".format(Locale.US, vLat)}_${"%.5f".format(Locale.US, vLon)}_${displayName.hashCode()}",
                                        name = displayName,
                                        category = categoryName,
                                        address = subtitle,
                                        latitude = vLat,
                                        longitude = vLon,
                                        source = PoiLayerSource.OSM_FREE_SEARCH,
                                        localName = localName.ifBlank { displayName },
                                        englishName = englishName
                                    )
                                    poiCb.invoke(vectorPoi)
                                    return@OnMapClickListener true
                                }
                            }
                            val previewTapCb = currentOnPreviewRouteTap
                            if (previewTapCb != null) {
                                val routeFeatures = try {
                                    map.queryRenderedFeatures(hitBox, "preview-alt-line")
                                } catch (_: Throwable) {
                                    emptyList()
                                }
                                val hitAltRouteId = routeFeatures.firstOrNull()?.getStringProperty("routeId")
                                if (!hitAltRouteId.isNullOrBlank()) {
                                    previewTapCb.invoke(hitAltRouteId, point.latitude, point.longitude)
                                    return@OnMapClickListener true
                                }
                                val camZoom = map.cameraPosition.zoom.takeIf { it.isFinite() } ?: zoomLevel
                                val metersPerPx = 156_543.03 * cos(Math.toRadians(point.latitude)).coerceAtLeast(0.15) /
                                    2.0.pow(camZoom.coerceIn(1.0, 22.0))
                                val maxTapMeters = (hitHalfPx * metersPerPx).coerceIn(35.0, 3_000.0)
                                val nearestRoute = RoutePuzzleEngine.findNearestRouteAtTap(
                                    routes = currentPreviewRoutes,
                                    preferredExcludeRouteId = currentSelectedPreviewRouteId,
                                    tapLat = point.latitude,
                                    tapLon = point.longitude,
                                    maxDistanceMeters = maxTapMeters
                                )
                                if (nearestRoute != null) {
                                    previewTapCb.invoke(nearestRoute.routeId, point.latitude, point.longitude)
                                    return@OnMapClickListener true
                                }
                            } else {
                                val routeCb = currentOnPreviewRouteClick
                                if (routeCb != null) {
                                    val routeFeatures = try {
                                        map.queryRenderedFeatures(hitBox, "preview-alt-line")
                                    } catch (_: Throwable) {
                                        emptyList()
                                    }
                                    val routeId = routeFeatures.firstOrNull()?.getStringProperty("routeId")
                                    if (!routeId.isNullOrBlank()) {
                                        routeCb.invoke(routeId)
                                        return@OnMapClickListener true
                                    }
                                }
                            }
                            val cb = currentOnMapClick
                            cb?.invoke(point.latitude, point.longitude)
                            cb != null
                        }
                        val mapLongClickListener = MapLibreMap.OnMapLongClickListener { point ->
                            if (isDisposed || isMapViewDestroyed) return@OnMapLongClickListener false
                            val cb = currentOnMapLongClick ?: currentOnMapClick
                            cb?.invoke(point.latitude, point.longitude)
                            cb != null
                        }

                        listenerRegistry.map = map
                        listenerRegistry.onCameraMove = cameraMoveListener
                        listenerRegistry.onCameraIdle = cameraIdleListener
                        listenerRegistry.onCameraMoveStarted = cameraMoveStartedListener
                        listenerRegistry.onMapClick = mapClickListener
                        listenerRegistry.onMapLongClick = mapLongClickListener

                        map.addOnCameraMoveListener(cameraMoveListener)
                        map.addOnCameraIdleListener(cameraIdleListener)
                        map.addOnCameraMoveStartedListener(cameraMoveStartedListener)
                        map.addOnMapClickListener(mapClickListener)
                        map.addOnMapLongClickListener(mapLongClickListener)
                    }
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        if (!hasFirstFrameRendered) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ComposeColor(0xFF090B0E))
            )
        }

        Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
            val state = headingOverlayState.value ?: return@Canvas
            val margin = 40.dp.toPx()
            if (state.screenX < -margin || state.screenX > size.width + margin ||
                state.screenY < -margin || state.screenY > size.height + margin
            ) {
                return@Canvas
            }
            val cx = state.screenX
            val cy = state.screenY
            val innerR = 10.dp.toPx()
            val outerR = 28.dp.toPx()

            rotate(degrees = state.screenAngleDeg, pivot = Offset(cx, cy)) {
                drawArc(
                    brush = Brush.radialGradient(
                        0f to ComposeColor.Transparent,
                        (innerR / outerR) to ComposeColor(0x5500B8D4),
                        1f to ComposeColor.Transparent,
                        center = Offset(cx, cy),
                        radius = outerR
                    ),
                    startAngle = -117f,
                    sweepAngle = 54f,
                    useCenter = true,
                    topLeft = Offset(cx - outerR, cy - outerR),
                    size = Size(outerR * 2f, outerR * 2f)
                )

                val tipY = cy - 20.dp.toPx()
                val wingY = cy - 11.5.dp.toPx()
                val notchY = cy - 13.5.dp.toPx()
                val wingHalfW = 6.dp.toPx()
                chevronPath.reset()
                chevronPath.moveTo(cx, tipY)
                chevronPath.lineTo(cx - wingHalfW, wingY)
                chevronPath.lineTo(cx, notchY)
                chevronPath.lineTo(cx + wingHalfW, wingY)
                chevronPath.close()

                drawPath(
                    path = chevronPath,
                    color = ComposeColor(0xAA0B0E14),
                    style = Stroke(
                        width = 3.2.dp.toPx(),
                        join = StrokeJoin.Round,
                        cap = StrokeCap.Round
                    )
                )
                drawPath(
                    path = chevronPath,
                    color = ComposeColor.White,
                    style = Stroke(
                        width = 2.0.dp.toPx(),
                        join = StrokeJoin.Round,
                        cap = StrokeCap.Round
                    )
                )
                drawPath(
                    path = chevronPath,
                    color = ComposeColor(0xFF00E5FF)
                )
            }
        }
    }
}

private fun reportCameraIdle(
    map: MapLibreMap,
    onCameraIdle: ((Double, Double, Double, Double) -> Unit)?
) {
    val cb = onCameraIdle ?: return
    val camPos = map.cameraPosition
    val target = camPos.target ?: return
    val zoom = camPos.zoom
    if (!target.latitude.isFinite() || !target.longitude.isFinite() || !zoom.isFinite()) return

    val visibleRadiusMeters = try {
        val bounds = map.projection.visibleRegion.latLngBounds
        val dist = GeoUtils.distanceMeters(
            target.latitude,
            target.longitude,
            bounds.latitudeNorth,
            bounds.longitudeEast
        )
        if (dist.isFinite() && dist > 50.0) dist else approxVisibleRadiusMeters(target.latitude, zoom)
    } catch (_: Throwable) {
        approxVisibleRadiusMeters(target.latitude, zoom)
    }
    cb.invoke(target.latitude, target.longitude, zoom, visibleRadiusMeters)
}

private fun approxVisibleRadiusMeters(lat: Double, zoom: Double): Double {
    val metersPerPx = 156_543.03 * cos(Math.toRadians(lat)).coerceAtLeast(0.1) / 2.0.pow(zoom.coerceIn(1.0, 22.0))
    return (metersPerPx * 500.0).coerceIn(250.0, 250_000.0)
}

private fun applyVectorRenderOptions(
    style: Style,
    options: MapRenderOptions
) {
    val lang = options.safeLanguage
    val textScale = options.safeTextScale
    val textExpr: Expression = when {
        lang.isBlank() -> Expression.coalesce(Expression.get("name"), Expression.get("name:latin"))
        lang == "latin" -> Expression.coalesce(Expression.get("name:latin"), Expression.get("name:en"), Expression.get("name"))
        else -> Expression.coalesce(Expression.get("name:$lang"), Expression.get("name:latin"), Expression.get("name"))
    }
    try {
        for (layer in style.layers) {
            val id = layer.id
            if (id in KURVE_CUSTOM_LAYER_IDS || id.startsWith("passive-lyr-")) continue
            val lower = id.lowercase()

            when (layer) {
                is SymbolLayer -> {
                    val isPoi = lower.contains("poi") || lower.contains("shop") || lower.contains("amenity")
                    val visible = if (isPoi) options.showMapPois && options.showMapLabels else options.showMapLabels
                    val isShieldOrIcon = lower.contains("shield") || lower.contains("ref") ||
                        lower.contains("oneway") || lower.contains("arrow") || lower.contains("icon")
                    val baseSize = when {
                        lower.contains("country") || lower.contains("continent") -> 16f
                        lower.contains("state") || lower.contains("capital") || lower.contains("city") -> 15f
                        lower.contains("town") || lower.contains("village") || lower.contains("place") -> 13f
                        lower.contains("water") || lower.contains("park") || lower.contains("poi") || lower.contains("shop") || lower.contains("amenity") -> 11f
                        lower.contains("road") || lower.contains("street") || lower.contains("highway") || lower.contains("motorway") -> 11.5f
                        else -> 12f
                    }
                    val props = mutableListOf<PropertyValue<*>>(
                        PropertyFactory.visibility(if (visible) Property.VISIBLE else Property.NONE),
                        PropertyFactory.textSize((baseSize * textScale).coerceIn(7f, 34f))
                    )
                    if (lang.isNotBlank() && !isShieldOrIcon) {
                        props.add(PropertyFactory.textField(textExpr))
                    }
                    if (textScale > 1.2f) {
                        props.add(PropertyFactory.textHaloWidth((1.2f * textScale).coerceIn(1f, 2.5f)))
                    }
                    layer.setProperties(*props.toTypedArray())
                }
                is FillLayer, is FillExtrusionLayer -> {
                    if (lower.contains("building")) {
                        layer.setProperties(
                            PropertyFactory.visibility(if (options.showMapBuildings) Property.VISIBLE else Property.NONE)
                        )
                    } else if (lower.contains("hillshade") || lower.contains("contour")) {
                        layer.setProperties(
                            PropertyFactory.visibility(if (options.showMapContours) Property.VISIBLE else Property.NONE)
                        )
                    }
                }
                is LineLayer -> {
                    if (lower.contains("contour")) {
                        layer.setProperties(
                            PropertyFactory.visibility(if (options.showMapContours) Property.VISIBLE else Property.NONE)
                        )
                    }
                }
            }
        }
    } catch (_: Exception) {
    }
}

private fun applyLiveMapColors(
    style: Style,
    config: MapColorConfig,
    isVectorBase: Boolean
) {
    val brightMax = config.safeBrightness.coerceAtMost(1.0f)
    val brightMin = if (config.safeBrightness > 1.0f) (config.safeBrightness - 1.0f).coerceIn(0f, 0.3f) else 0f
    val preset = config.preset

    try {
        for (layer in style.layers) {
            val id = layer.id
            if (id in KURVE_CUSTOM_LAYER_IDS || id.startsWith("passive-lyr-")) continue

            when (layer) {
                is RasterLayer -> {
                    layer.setProperties(
                        PropertyFactory.rasterHueRotate(config.safeHue),
                        PropertyFactory.rasterSaturation(config.safeSat),
                        PropertyFactory.rasterContrast(config.safeContrast),
                        PropertyFactory.rasterBrightnessMin(brightMin),
                        PropertyFactory.rasterBrightnessMax(brightMax)
                    )
                }
                is BackgroundLayer -> {
                    if (preset != MapColorPreset.DEFAULT || config.safeBrightness < 0.85f) {
                        val bg = if (preset == MapColorPreset.DEFAULT) "#0B0E14" else preset.bgHex
                        layer.setProperties(PropertyFactory.backgroundColor(bg))
                    }
                }
                is FillLayer -> {
                    if (isVectorBase && preset != MapColorPreset.DEFAULT) {
                        val lower = id.lowercase()
                        when {
                            lower.contains("water") || lower.contains("ocean") || lower.contains("river") ->
                                layer.setProperties(PropertyFactory.fillColor(preset.waterHex))
                            lower.contains("park") || lower.contains("landuse") || lower.contains("wood") || lower.contains("forest") || lower.contains("grass") ->
                                layer.setProperties(PropertyFactory.fillColor(preset.parkHex))
                            lower.contains("land") || lower.contains("earth") || lower.contains("background") ->
                                layer.setProperties(PropertyFactory.fillColor(preset.bgHex))
                        }
                    }
                }
                is LineLayer -> {
                    if (isVectorBase && preset != MapColorPreset.DEFAULT) {
                        val lower = id.lowercase()
                        when {
                            lower.contains("motorway") || lower.contains("trunk") || lower.contains("primary") || lower.contains("highway") || lower.contains("major") ->
                                layer.setProperties(PropertyFactory.lineColor(preset.roadMajorHex))
                            lower.contains("road") || lower.contains("street") || lower.contains("minor") || lower.contains("secondary") || lower.contains("tertiary") ->
                                layer.setProperties(PropertyFactory.lineColor(preset.roadMinorHex))
                            lower.contains("water") || lower.contains("river") ->
                                layer.setProperties(PropertyFactory.lineColor(preset.waterHex))
                        }
                    }
                }
            }
        }
    } catch (_: Exception) {
    }
}

private val MAJOR_VPOI_KEYS = listOf(
    "monument", "memorial", "castle", "ruins", "archaeological_site", "fort", "palace", "tower",
    "heritage", "historic", "attraction", "museum", "gallery", "artwork", "theme_park",
    "place_of_worship", "temple", "shrine", "monastery", "viewpoint", "waterfall",
    "cave_entrance", "hot_spring", "spring", "lighthouse", "fuel", "camp_site",
    "hotel", "motel", "guest_house", "hostel", "hospital", "motorcycle",
    "park", "national_park", "alpine_hut"
)

private val MINOR_VPOI_KEYS = listOf(
    "cafe", "coffee_shop", "restaurant", "fast_food", "bar", "pub", "biergarten",
    "bakery", "convenience", "supermarket", "marketplace", "parking", "pharmacy",
    "atm", "bank", "ice_cream", "food_court", "car_repair", "shop", "clinic", "doctors"
)

private fun applyOutdoorTouringStyleAndHillshade(
    style: Style,
    isOutdoorTouring: Boolean,
    isDarkPreset: Boolean,
    isOfflineMode: Boolean
) {
    if (!style.isFullyLoaded) return
    try {
        if (isOutdoorTouring && !isDarkPreset) {
            for (layer in style.layers) {
                val id = layer.id
                if (id in KURVE_CUSTOM_LAYER_IDS || id.startsWith("passive-lyr-")) continue
                val lower = id.lowercase(Locale.ROOT)
                when (layer) {
                    is BackgroundLayer -> {
                        layer.setProperties(PropertyFactory.backgroundColor("#F3F1E6"))
                    }
                    is FillLayer -> {
                        when {
                            lower.contains("park") || lower.contains("national_park") ->
                                layer.setProperties(PropertyFactory.fillColor("#D6EBC4"))
                            lower.contains("wood") || lower.contains("forest") ->
                                layer.setProperties(PropertyFactory.fillColor("#C5E3B3"))
                            lower.contains("grass") || lower.contains("meadow") ||
                                lower.contains("farmland") || lower.contains("scrub") ->
                                layer.setProperties(PropertyFactory.fillColor("#E4F0D3"))
                            lower.contains("water") ->
                                layer.setProperties(PropertyFactory.fillColor("#80CBE8"))
                            lower.contains("building") ->
                                layer.setProperties(PropertyFactory.fillColor("#DFD9CD"))
                        }
                    }
                    is FillExtrusionLayer -> {
                        if (lower.contains("building")) {
                            layer.setProperties(PropertyFactory.fillExtrusionColor("#DFD9CD"))
                        }
                    }
                    is LineLayer -> {
                        val isCasing = lower.contains("casing")
                        when {
                            lower.contains("waterway") ->
                                layer.setProperties(PropertyFactory.lineColor("#5EB4D8"))
                            isCasing && (lower.contains("motorway") || lower.contains("trunk") || lower.contains("primary")) ->
                                layer.setProperties(PropertyFactory.lineColor("#B45309"))
                            isCasing && (lower.contains("secondary") || lower.contains("tertiary")) ->
                                layer.setProperties(PropertyFactory.lineColor("#8D806E"))
                            !isCasing && (lower.contains("motorway") || lower.contains("trunk")) ->
                                layer.setProperties(PropertyFactory.lineColor("#F59E0B"))
                            !isCasing && lower.contains("primary") ->
                                layer.setProperties(PropertyFactory.lineColor("#FACC15"))
                            !isCasing && (lower.contains("secondary") || lower.contains("tertiary")) ->
                                layer.setProperties(PropertyFactory.lineColor("#FFFDF5"))
                            !isCasing && (lower.contains("track") || lower.contains("path") || lower.contains("unpaved")) ->
                                layer.setProperties(PropertyFactory.lineColor("#8D5524"))
                        }
                    }
                }
            }

            if (!isOfflineMode) {
                if (style.getSource("kurve-hillshade-dem") == null) {
                    val tileSet = TileSet("2.2.0", MapStyleBuilder.TERRARIUM_DEM_TILE_URL).apply {
                        minZoom = 0f
                        maxZoom = 14f
                        encoding = "terrarium"
                    }
                    style.addSource(RasterDemSource("kurve-hillshade-dem", tileSet, 256))
                }
                val existingHillshade = style.getLayer("kurve-hillshade-lyr")
                if (existingHillshade == null) {
                    val hillshadeLayer = HillshadeLayer("kurve-hillshade-lyr", "kurve-hillshade-dem").withProperties(
                        PropertyFactory.hillshadeIlluminationDirection(315f),
                        PropertyFactory.hillshadeExaggeration(0.55f),
                        PropertyFactory.hillshadeShadowColor("#3E5240"),
                        PropertyFactory.hillshadeHighlightColor("#FFFDF5"),
                        PropertyFactory.hillshadeAccentColor("#5D7358"),
                        PropertyFactory.visibility(Property.VISIBLE)
                    )
                    val belowId = style.layers.firstOrNull { lyr ->
                        val lid = lyr.id.lowercase(Locale.ROOT)
                        lid !in KURVE_CUSTOM_LAYER_IDS &&
                            (lid.contains("water") || lid.contains("road") || lid.contains("highway") || lid.contains("tunnel"))
                    }?.id
                    if (belowId != null) {
                        style.addLayerBelow(hillshadeLayer, belowId)
                    } else {
                        style.addLayer(hillshadeLayer)
                    }
                } else {
                    existingHillshade.setProperties(PropertyFactory.visibility(Property.VISIBLE))
                }
            } else {
                style.getLayer("kurve-hillshade-lyr")?.setProperties(PropertyFactory.visibility(Property.NONE))
            }
        } else {
            style.getLayer("kurve-hillshade-lyr")?.setProperties(PropertyFactory.visibility(Property.NONE))
        }
    } catch (_: Throwable) {
    }
}

private fun ensureInstantVectorPoiLayers(
    style: Style,
    options: MapRenderOptions,
    isPoiFilterActive: Boolean = false
) {
    if (!style.isFullyLoaded) return

    // Scale active search / filter pins larger while keeping idle 3rd-party pins compact
    try {
        style.getLayerAs<SymbolLayer>("osm-poi-lyr")?.setProperties(
            PropertyFactory.iconSize(
                if (isPoiFilterActive) {
                    Expression.interpolate(
                        Expression.linear(),
                        Expression.zoom(),
                        Expression.stop(7.0f, 1.18f),
                        Expression.stop(11.0f, 1.38f),
                        Expression.stop(14.0f, 1.56f),
                        Expression.stop(16.5f, 1.72f)
                    )
                } else {
                    Expression.interpolate(
                        Expression.linear(),
                        Expression.zoom(),
                        Expression.stop(7.0f, 0.95f),
                        Expression.stop(11.0f, 1.14f),
                        Expression.stop(14.0f, 1.30f),
                        Expression.stop(16.5f, 1.44f)
                    )
                }
            ),
            PropertyFactory.textOpacity(
                if (isPoiFilterActive) {
                    Expression.interpolate(
                        Expression.linear(),
                        Expression.zoom(),
                        Expression.stop(11.2f, 0f),
                        Expression.stop(12.0f, 1f)
                    )
                } else {
                    Expression.interpolate(
                        Expression.linear(),
                        Expression.zoom(),
                        Expression.stop(12.2f, 0f),
                        Expression.stop(12.8f, 1f)
                    )
                }
            )
        )
    } catch (_: Throwable) {
    }

    val vectorSourceId = style.sources.firstOrNull { it is VectorSource }?.id ?: return

    try {
        for (defaultPoiId in listOf("poi_r1", "poi_r7", "poi_r20")) {
            style.getLayer(defaultPoiId)?.setProperties(PropertyFactory.visibility(Property.NONE))
        }

        val lang = options.safeLanguage
        val textExpr: Expression = when {
            lang.isBlank() -> Expression.coalesce(Expression.get("name"), Expression.get("name:latin"))
            lang == "latin" -> Expression.coalesce(Expression.get("name:latin"), Expression.get("name:en"), Expression.get("name"))
            else -> Expression.coalesce(Expression.get("name:$lang"), Expression.get("name:latin"), Expression.get("name"))
        }
        val peakTextExpr = Expression.switchCase(
            Expression.has("ele"),
            Expression.concat(
                textExpr,
                Expression.literal(" "),
                Expression.toString(Expression.get("ele")),
                Expression.literal(" m")
            ),
            textExpr
        )
        val textSizeSp = (10.5f * options.safeTextScale).coerceIn(8f, 22f)
        val visibilityVal = if (options.showMapPois) Property.VISIBLE else Property.NONE
        val minorVisibilityVal = if (options.showMapPois && !isPoiFilterActive) Property.VISIBLE else Property.NONE

        val vpoiIconSizeExpr = Expression.interpolate(
            Expression.linear(),
            Expression.zoom(),
            Expression.stop(11.0f, 0.42f),
            Expression.stop(14.0f, 0.50f),
            Expression.stop(17.0f, 0.56f)
        )
        val vpoiIconOpacityVal = if (isPoiFilterActive) 0.22f else 0.86f
        val peaksTextOpacityExpr: Expression = if (isPoiFilterActive) {
            Expression.literal(0.15f)
        } else {
            Expression.literal(1.0f)
        }
        val majorTextOpacityExpr: Expression = if (isPoiFilterActive) {
            Expression.literal(0.15f)
        } else {
            Expression.interpolate(
                Expression.linear(),
                Expression.zoom(),
                Expression.stop(11.5f, 0f),
                Expression.stop(12.6f, 1f)
            )
        }
        val minorTextOpacityExpr: Expression = if (isPoiFilterActive) {
            Expression.literal(0.15f)
        } else {
            Expression.literal(1.0f)
        }

        val existingPeaks = style.getLayerAs<SymbolLayer>("kurve-vpoi-peaks")
        val existingMajor = style.getLayerAs<SymbolLayer>("kurve-vpoi-major")
        val existingMinor = style.getLayerAs<SymbolLayer>("kurve-vpoi-minor")

        if (existingPeaks != null && existingMajor != null && existingMinor != null) {
            existingPeaks.setProperties(
                PropertyFactory.iconSize(vpoiIconSizeExpr),
                PropertyFactory.iconOpacity(vpoiIconOpacityVal),
                PropertyFactory.textField(peakTextExpr),
                PropertyFactory.textSize(textSizeSp),
                PropertyFactory.textOpacity(peaksTextOpacityExpr),
                PropertyFactory.visibility(visibilityVal)
            )
            existingMajor.setProperties(
                PropertyFactory.iconSize(vpoiIconSizeExpr),
                PropertyFactory.iconOpacity(vpoiIconOpacityVal),
                PropertyFactory.textField(textExpr),
                PropertyFactory.textSize(textSizeSp),
                PropertyFactory.textOpacity(majorTextOpacityExpr),
                PropertyFactory.visibility(visibilityVal)
            )
            existingMinor.setProperties(
                PropertyFactory.iconSize(vpoiIconSizeExpr),
                PropertyFactory.iconOpacity(vpoiIconOpacityVal),
                PropertyFactory.textField(textExpr),
                PropertyFactory.textSize(textSizeSp),
                PropertyFactory.textOpacity(minorTextOpacityExpr),
                PropertyFactory.visibility(minorVisibilityVal)
            )
            return
        }

        val styleFonts = style.layers
            .filterIsInstance<SymbolLayer>()
            .firstNotNullOfOrNull { sym ->
                if (sym.id in KURVE_CUSTOM_LAYER_IDS) null
                else sym.textFont.value?.takeIf { it.isNotEmpty() }
            }

        val poiKeyExpr = Expression.coalesce(Expression.get("subclass"), Expression.get("class"))
        val iconExpr = buildVpoiIconMatch(poiKeyExpr)
        val anchorId = listOf(
            "osm-poi-cluster-circles",
            "osm-poi-lyr",
            "active-route-casing",
            "preview-alt-casing"
        ).firstOrNull { style.getLayer(it) != null }

        fun addBelowAnchor(layer: SymbolLayer) {
            if (anchorId != null) {
                style.addLayerBelow(layer, anchorId)
            } else {
                style.addLayer(layer)
            }
        }

        if (existingPeaks == null) {
            val peaksLayer = SymbolLayer("kurve-vpoi-peaks", vectorSourceId).apply {
                sourceLayer = "mountain_peak"
                minZoom = 9.0f
                val props = mutableListOf<PropertyValue<*>>(
                    PropertyFactory.iconImage(MapMarkerIcons.VPOI_PEAK),
                    PropertyFactory.iconSize(vpoiIconSizeExpr),
                    PropertyFactory.iconOpacity(vpoiIconOpacityVal),
                    PropertyFactory.iconAllowOverlap(false),
                    PropertyFactory.textAllowOverlap(false),
                    PropertyFactory.textField(peakTextExpr),
                    PropertyFactory.textSize(textSizeSp),
                    PropertyFactory.textColor("#4E342E"),
                    PropertyFactory.textHaloColor("#FFFFFF"),
                    PropertyFactory.textHaloWidth(1.5f),
                    PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                    PropertyFactory.textOffset(arrayOf(0f, 0.85f)),
                    PropertyFactory.textOptional(true),
                    PropertyFactory.textOpacity(peaksTextOpacityExpr),
                    PropertyFactory.visibility(visibilityVal)
                )
                if (styleFonts != null) props.add(PropertyFactory.textFont(styleFonts))
                setProperties(*props.toTypedArray())
            }
            addBelowAnchor(peaksLayer)
        }

        if (existingMajor == null) {
            val majorLayer = SymbolLayer("kurve-vpoi-major", vectorSourceId).apply {
                sourceLayer = "poi"
                minZoom = 11.0f
                setFilter(buildVpoiFilter(poiKeyExpr, MAJOR_VPOI_KEYS))
                val props = mutableListOf<PropertyValue<*>>(
                    PropertyFactory.iconImage(iconExpr),
                    PropertyFactory.iconSize(vpoiIconSizeExpr),
                    PropertyFactory.iconOpacity(vpoiIconOpacityVal),
                    PropertyFactory.iconAllowOverlap(false),
                    PropertyFactory.textAllowOverlap(false),
                    PropertyFactory.textField(textExpr),
                    PropertyFactory.textSize(textSizeSp),
                    PropertyFactory.textColor("#2D2A26"),
                    PropertyFactory.textHaloColor("#FFFFFF"),
                    PropertyFactory.textHaloWidth(1.5f),
                    PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                    PropertyFactory.textOffset(arrayOf(0f, 0.85f)),
                    PropertyFactory.textOptional(true),
                    PropertyFactory.textOpacity(majorTextOpacityExpr),
                    PropertyFactory.visibility(visibilityVal)
                )
                if (styleFonts != null) props.add(PropertyFactory.textFont(styleFonts))
                setProperties(*props.toTypedArray())
            }
            addBelowAnchor(majorLayer)
        }

        if (existingMinor == null) {
            val minorLayer = SymbolLayer("kurve-vpoi-minor", vectorSourceId).apply {
                sourceLayer = "poi"
                minZoom = 13.0f
                setFilter(buildVpoiFilter(poiKeyExpr, MINOR_VPOI_KEYS))
                val props = mutableListOf<PropertyValue<*>>(
                    PropertyFactory.iconImage(iconExpr),
                    PropertyFactory.iconSize(vpoiIconSizeExpr),
                    PropertyFactory.iconOpacity(vpoiIconOpacityVal),
                    PropertyFactory.iconAllowOverlap(false),
                    PropertyFactory.textAllowOverlap(false),
                    PropertyFactory.textField(textExpr),
                    PropertyFactory.textSize(textSizeSp),
                    PropertyFactory.textColor("#37474F"),
                    PropertyFactory.textHaloColor("#FFFFFF"),
                    PropertyFactory.textHaloWidth(1.5f),
                    PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                    PropertyFactory.textOffset(arrayOf(0f, 0.85f)),
                    PropertyFactory.textOptional(true),
                    PropertyFactory.textOpacity(minorTextOpacityExpr),
                    PropertyFactory.visibility(minorVisibilityVal)
                )
                if (styleFonts != null) props.add(PropertyFactory.textFont(styleFonts))
                setProperties(*props.toTypedArray())
            }
            addBelowAnchor(minorLayer)
        }
    } catch (_: Throwable) {
    }
}

private fun buildVpoiFilter(poiKeyExpr: Expression, keys: List<String>): Expression {
    val stops = keys.map { Expression.stop(it, true) }.toTypedArray()
    return Expression.match(poiKeyExpr, Expression.literal(false), *stops)
}

private fun buildVpoiIconMatch(poiKeyExpr: Expression): Expression {
    val stops = buildList {
        fun mapKeys(iconId: String, vararg keys: String) {
            for (k in keys) add(Expression.stop(k, iconId))
        }
        mapKeys(MapMarkerIcons.VPOI_FUEL, "fuel", "gas", "charging_station")
        mapKeys(MapMarkerIcons.VPOI_CAFE, "cafe", "coffee_shop")
        mapKeys(
            MapMarkerIcons.VPOI_RESTAURANT,
            "restaurant", "fast_food", "bar", "pub", "biergarten", "ice_cream", "food_court"
        )
        mapKeys(MapMarkerIcons.VPOI_VIEWPOINT, "viewpoint", "lighthouse")
        mapKeys(
            MapMarkerIcons.VPOI_TEMPLE,
            "place_of_worship", "temple", "monastery", "shrine", "church", "chapel",
            "cathedral", "mosque", "synagogue", "attraction", "monument", "memorial",
            "castle", "fort", "fortress", "palace", "tower", "ruins", "archaeological_site",
            "heritage", "historic", "museum", "gallery", "artwork", "theme_park"
        )
        mapKeys(
            MapMarkerIcons.VPOI_NATURE,
            "waterfall", "park", "national_park", "nature_reserve", "cave_entrance", "cave",
            "hot_spring", "spring", "camp_site", "picnic_site", "alpine_hut", "chalet", "shelter"
        )
        mapKeys(
            MapMarkerIcons.VPOI_HOTEL,
            "hotel", "motel", "guest_house", "hostel", "resort", "lodging", "bed_and_breakfast"
        )
        mapKeys(MapMarkerIcons.VPOI_MOTO, "motorcycle", "car_repair", "auto_repair", "bicycle", "tyres")
        mapKeys(MapMarkerIcons.VPOI_HOSPITAL, "hospital", "clinic", "pharmacy", "doctors")
        mapKeys(MapMarkerIcons.VPOI_PARKING, "parking", "parking_entrance", "motorcycle_parking")
        mapKeys(
            MapMarkerIcons.VPOI_SHOP,
            "convenience", "supermarket", "marketplace", "bakery", "alcohol", "shop"
        )
    }.toTypedArray()
    return Expression.match(poiKeyExpr, Expression.literal(MapMarkerIcons.VPOI_GENERIC), *stops)
}

private fun ensureKurveSourcesAndLayers(
    style: Style,
    routeColorHex: String,
    showUserPuck: Boolean = true
) {
    if (!style.isFullyLoaded) return

    if (style.getSource("preview-alt-src") == null) {
        style.addSource(GeoJsonSource("preview-alt-src", EMPTY_FC))
    }
    if (style.getLayer("preview-alt-casing") == null) {
        style.addLayer(
            LineLayer("preview-alt-casing", "preview-alt-src").withProperties(
                PropertyFactory.lineColor("#0B0E14"),
                PropertyFactory.lineWidth(8.0f),
                PropertyFactory.lineOpacity(0.65f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
    }
    if (style.getLayer("preview-alt-line") == null) {
        style.addLayer(
            LineLayer("preview-alt-line", "preview-alt-src").withProperties(
                PropertyFactory.lineColor("#90A4AE"),
                PropertyFactory.lineWidth(4.5f),
                PropertyFactory.lineOpacity(0.85f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
    }

    if (style.getSource("active-route-traversed-src") == null) {
        style.addSource(GeoJsonSource("active-route-traversed-src", EMPTY_FC))
    }
    if (style.getLayer("active-route-traversed-casing") == null) {
        val traversedCasing = LineLayer("active-route-traversed-casing", "active-route-traversed-src").withProperties(
            PropertyFactory.lineColor("#263238"),
            PropertyFactory.lineWidth(8.0f),
            PropertyFactory.lineOpacity(0.55f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        )
        if (style.getLayer("active-route-casing") != null) {
            style.addLayerBelow(traversedCasing, "active-route-casing")
        } else {
            style.addLayer(traversedCasing)
        }
    }
    if (style.getLayer("active-route-traversed-line") == null) {
        val traversedLine = LineLayer("active-route-traversed-line", "active-route-traversed-src").withProperties(
            PropertyFactory.lineColor("#8D99AE"),
            PropertyFactory.lineWidth(4.8f),
            PropertyFactory.lineOpacity(0.75f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        )
        if (style.getLayer("active-route-casing") != null) {
            style.addLayerBelow(traversedLine, "active-route-casing")
        } else {
            style.addLayer(traversedLine)
        }
    }

    if (style.getSource("active-route-src") == null) {
        style.addSource(GeoJsonSource("active-route-src", EMPTY_FC))
    }
    if (style.getLayer("active-route-casing") == null) {
        style.addLayer(
            LineLayer("active-route-casing", "active-route-src").withProperties(
                PropertyFactory.lineColor("#000000"),
                PropertyFactory.lineWidth(9.5f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
    }
    if (style.getLayer("active-route-line") == null) {
        style.addLayer(
            LineLayer("active-route-line", "active-route-src").withProperties(
                PropertyFactory.lineColor(routeColorHex),
                PropertyFactory.lineWidth(5.8f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
    }

    if (style.getSource("active-route-return-src") == null) {
        style.addSource(GeoJsonSource("active-route-return-src", EMPTY_FC))
    }
    if (style.getLayer("active-route-return-line") == null) {
        val returnLayer = LineLayer("active-route-return-line", "active-route-return-src").withProperties(
            PropertyFactory.lineColor("#FF6D00"),
            PropertyFactory.lineWidth(5.8f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        )
        if (style.getLayer("active-route-terrain-line") != null) {
            style.addLayerBelow(returnLayer, "active-route-terrain-line")
        } else {
            style.addLayer(returnLayer)
        }
    }

    if (style.getSource("active-route-terrain-src") == null) {
        style.addSource(GeoJsonSource("active-route-terrain-src", EMPTY_FC))
    }
    if (style.getLayer("active-route-terrain-line") == null) {
        style.addLayer(
            LineLayer("active-route-terrain-line", "active-route-terrain-src").withProperties(
                PropertyFactory.lineColor(Expression.get("color")),
                PropertyFactory.lineWidth(5.8f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
    }

    if (style.getLayer("active-route-beeline-line") == null) {
        style.addLayer(
            LineLayer("active-route-beeline-line", "active-route-src").withProperties(
                PropertyFactory.lineColor("#FFAB00"),
                PropertyFactory.lineWidth(4.8f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineDasharray(arrayOf(0.8f, 2.2f)),
                PropertyFactory.visibility(Property.NONE)
            )
        )
    }

    if (style.getSource("direct-connector-src") == null) {
        style.addSource(GeoJsonSource("direct-connector-src", EMPTY_FC))
    }
    if (style.getLayer("direct-connector-line") == null) {
        style.addLayer(
            LineLayer("direct-connector-line", "direct-connector-src").withProperties(
                PropertyFactory.lineColor("#FFAB00"),
                PropertyFactory.lineWidth(4.2f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineDasharray(arrayOf(0.8f, 2.2f))
            )
        )
    }

    fun addAboveRoutes(layer: LineLayer) {
        val anchorId = listOf(
            "active-route-arrows-lyr",
            "osm-poi-cluster-circles",
            "waypoints-lyr",
            "selected-pin-lyr",
            "user-puck-outer"
        ).firstOrNull { style.getLayer(it) != null }
        if (anchorId != null) {
            style.addLayerBelow(layer, anchorId)
        } else {
            style.addLayer(layer)
        }
    }

    if (style.getSource("preferred-roads-src") == null) {
        style.addSource(GeoJsonSource("preferred-roads-src", EMPTY_FC))
    }
    if (style.getLayer("preferred-roads-casing") == null) {
        addAboveRoutes(
            LineLayer("preferred-roads-casing", "preferred-roads-src").withProperties(
                PropertyFactory.lineColor("#1A1400"),
                PropertyFactory.lineWidth(9.5f),
                PropertyFactory.lineOpacity(0.85f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
    }
    if (style.getLayer("preferred-roads-line") == null) {
        addAboveRoutes(
            LineLayer("preferred-roads-line", "preferred-roads-src").withProperties(
                PropertyFactory.lineColor("#FFD54F"),
                PropertyFactory.lineWidth(5.5f),
                PropertyFactory.lineOpacity(0.95f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
    }

    if (style.getSource("puzzle-highlight-src") == null) {
        style.addSource(GeoJsonSource("puzzle-highlight-src", EMPTY_FC))
    }
    if (style.getLayer("puzzle-highlight-casing") == null) {
        addAboveRoutes(
            LineLayer("puzzle-highlight-casing", "puzzle-highlight-src").withProperties(
                PropertyFactory.lineColor("#1F0012"),
                PropertyFactory.lineWidth(10.5f),
                PropertyFactory.lineOpacity(0.88f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
    }
    if (style.getLayer("puzzle-highlight-line") == null) {
        addAboveRoutes(
            LineLayer("puzzle-highlight-line", "puzzle-highlight-src").withProperties(
                PropertyFactory.lineColor("#FF2E93"),
                PropertyFactory.lineWidth(6.2f),
                PropertyFactory.lineOpacity(0.98f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
    }

    val styleFonts = style.layers
        .filterIsInstance<SymbolLayer>()
        .firstNotNullOfOrNull { sym ->
            if (sym.id in KURVE_CUSTOM_LAYER_IDS) null
            else sym.textFont.value?.takeIf { it.isNotEmpty() }
        }

    if (style.getLayer("active-route-arrows-lyr") == null) {
        val arrowsLayer = SymbolLayer("active-route-arrows-lyr", "active-route-src").apply {
            val props = mutableListOf<PropertyValue<*>>(
                PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_LINE),
                PropertyFactory.symbolSpacing(90f),
                PropertyFactory.textField("▸"),
                PropertyFactory.textSize(14f),
                PropertyFactory.textColor("#FFFFFF"),
                PropertyFactory.textHaloColor("#0F172A"),
                PropertyFactory.textHaloWidth(1.2f),
                PropertyFactory.textKeepUpright(false),
                PropertyFactory.textAllowOverlap(true),
                PropertyFactory.textIgnorePlacement(true),
                PropertyFactory.visibility(Property.NONE)
            )
            if (styleFonts != null) props.add(PropertyFactory.textFont(styleFonts))
            setProperties(*props.toTypedArray())
        }
        if (style.getLayer("active-route-terrain-line") != null) {
            style.addLayerAbove(arrowsLayer, "active-route-terrain-line")
        } else {
            style.addLayer(arrowsLayer)
        }
    }

    if (style.getSource("osm-poi-src") == null) {
        style.addSource(
            GeoJsonSource(
                "osm-poi-src",
                EMPTY_FC,
                GeoJsonOptions()
                    .withCluster(true)
                    .withClusterRadius(42)
                    .withClusterMaxZoom(13)
            )
        )
    }
    if (style.getLayer("osm-poi-cluster-circles") == null) {
        style.addLayer(
            CircleLayer("osm-poi-cluster-circles", "osm-poi-src").apply {
                setFilter(Expression.has("point_count"))
                setProperties(
                    PropertyFactory.circleColor(
                        Expression.step(
                            Expression.get("point_count"),
                            Expression.color(Color.parseColor("#00897B")),
                            Expression.stop(10, Expression.color(Color.parseColor("#1565C0"))),
                            Expression.stop(30, Expression.color(Color.parseColor("#F57C00")))
                        )
                    ),
                    PropertyFactory.circleRadius(
                        Expression.step(
                            Expression.get("point_count"),
                            Expression.literal(22f),
                            Expression.stop(10, 26f),
                            Expression.stop(30, 30f)
                        )
                    ),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2.5f)
                )
            }
        )
    }
    if (style.getLayer("osm-poi-cluster-count") == null) {
        style.addLayer(
            SymbolLayer("osm-poi-cluster-count", "osm-poi-src").apply {
                setFilter(Expression.has("point_count"))
                val props = mutableListOf<PropertyValue<*>>(
                    PropertyFactory.textField(Expression.get("point_count_abbreviated")),
                    PropertyFactory.textSize(15f),
                    PropertyFactory.textColor("#FFFFFF"),
                    PropertyFactory.textAllowOverlap(true),
                    PropertyFactory.textIgnorePlacement(true)
                )
                if (styleFonts != null) props.add(PropertyFactory.textFont(styleFonts))
                setProperties(*props.toTypedArray())
            }
        )
    }
    if (style.getLayer("osm-poi-lyr") == null) {
        style.addLayer(
            SymbolLayer("osm-poi-lyr", "osm-poi-src").apply {
                setFilter(Expression.not(Expression.has("point_count")))
                val props = mutableListOf<PropertyValue<*>>(
                    PropertyFactory.iconImage(Expression.get("icon")),
                    PropertyFactory.iconAnchor(Property.ICON_ANCHOR_CENTER),
                    PropertyFactory.iconSize(
                        Expression.interpolate(
                            Expression.linear(),
                            Expression.zoom(),
                            Expression.stop(7.0f, 0.95f),
                            Expression.stop(11.0f, 1.14f),
                            Expression.stop(14.0f, 1.30f),
                            Expression.stop(16.5f, 1.44f)
                        )
                    ),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(false),
                    PropertyFactory.iconPadding(2f),
                    PropertyFactory.textField(Expression.get("label")),
                    PropertyFactory.textSize(13.5f),
                    PropertyFactory.textColor("#1E293B"),
                    PropertyFactory.textHaloColor("#FFFFFF"),
                    PropertyFactory.textHaloWidth(2.0f),
                    PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                    PropertyFactory.textOffset(arrayOf(0f, 1.35f)),
                    PropertyFactory.textOptional(true),
                    PropertyFactory.textAllowOverlap(false),
                    PropertyFactory.textIgnorePlacement(false),
                    PropertyFactory.textOpacity(
                        Expression.interpolate(
                            Expression.linear(),
                            Expression.zoom(),
                            Expression.stop(12.2f, 0f),
                            Expression.stop(12.8f, 1f)
                        )
                    )
                )
                if (styleFonts != null) props.add(PropertyFactory.textFont(styleFonts))
                setProperties(*props.toTypedArray())
            }
        )
    }

    if (style.getSource("waypoints-src") == null) {
        style.addSource(GeoJsonSource("waypoints-src", EMPTY_FC))
    }
    if (style.getLayer("waypoints-lyr") == null) {
        style.addLayer(
            SymbolLayer("waypoints-lyr", "waypoints-src").withProperties(
                PropertyFactory.iconImage(Expression.get("icon")),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true)
            )
        )
    }

    if (style.getSource("selected-pin-src") == null) {
        style.addSource(GeoJsonSource("selected-pin-src", EMPTY_FC))
    }
    if (style.getLayer("selected-pin-lyr") == null) {
        style.addLayer(
            SymbolLayer("selected-pin-lyr", "selected-pin-src").withProperties(
                PropertyFactory.iconImage(Expression.get("icon")),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true)
            )
        )
    }

    val puckVisibility = if (showUserPuck) Property.VISIBLE else Property.NONE
    if (style.getSource("user-puck-src") == null) {
        style.addSource(GeoJsonSource("user-puck-src", EMPTY_FC))
    }
    if (style.getLayer("user-puck-outer") == null) {
        style.addLayer(
            CircleLayer("user-puck-outer", "user-puck-src").withProperties(
                PropertyFactory.circleColor("#FFFFFF"),
                PropertyFactory.circleRadius(10f),
                PropertyFactory.visibility(puckVisibility)
            )
        )
    }
    if (style.getLayer("user-puck-inner") == null) {
        style.addLayer(
            CircleLayer("user-puck-inner", "user-puck-src").withProperties(
                PropertyFactory.circleColor("#00E5FF"),
                PropertyFactory.circleRadius(7f),
                PropertyFactory.visibility(puckVisibility)
            )
        )
    }
}

private data class PreparedRouteGeoJson(
    val altGeo: String,
    val traversedGeo: String,
    val routeGeo: String,
    val showLoopDirectionArrows: Boolean,
    val terrainGeo: String,
    val hasTerrainFeatures: Boolean,
    val connectorGeo: String
)

private fun buildRouteGeoJson(
    routePoints: List<RoutePoint>,
    traversedRoutePointIndex: Int = 0,
    routeTerrainSegments: List<RouteTerrainSegment>,
    showTerrainColors: Boolean,
    previewRoutes: List<ComputedRoute>,
    selectedPreviewRouteId: String?,
    outboundSplitPointIndex: Int? = null,
    directConnectorPoints: List<Pair<Double, Double>> = emptyList()
): PreparedRouteGeoJson {
    // Alternative preview routes (unselected)
    val altFeatures = previewRoutes
        .filter { it.routeId != selectedPreviewRouteId }
        .mapNotNull { route ->
            val pts = route.points.filter { it.latitude.isFinite() && it.longitude.isFinite() }
            if (pts.size < 2) return@mapNotNull null
            val coords = pts.joinToString(",") { "[${it.longitude},${it.latitude}]" }
            """{"type":"Feature","properties":{"routeId":"${escapeJson(route.routeId)}"},"geometry":{"type":"LineString","coordinates":[$coords]}}"""
        }
    val altGeo = if (altFeatures.isNotEmpty()) {
        """{"type":"FeatureCollection","features":[${altFeatures.joinToString(",")}]}"""
    } else {
        EMPTY_FC
    }

    // Active route polyline: always preserve Road/Paved/Unpaved/Enduro terrain colors (never override with outbound/return split colors),
    // while still displaying directional arrows along loop routes when outboundSplitPointIndex is provided.
    val safeRoutePts = routePoints.filter { it.latitude.isFinite() && it.longitude.isFinite() }
    val showLoopDirectionArrows = outboundSplitPointIndex != null &&
        safeRoutePts.size >= 5 &&
        outboundSplitPointIndex in 2 until safeRoutePts.lastIndex - 1

    val splitIdx = if (traversedRoutePointIndex > 0 && safeRoutePts.size >= 2) {
        traversedRoutePointIndex.coerceIn(0, safeRoutePts.lastIndex)
    } else {
        0
    }

    val traversedPts = if (splitIdx > 0 && safeRoutePts.size >= 2) {
        safeRoutePts.subList(0, splitIdx + 1)
    } else {
        emptyList()
    }
    val traversedGeo = if (traversedPts.size >= 2) {
        val coords = traversedPts.joinToString(",") { "[${it.longitude},${it.latitude}]" }
        """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"LineString","coordinates":[$coords]}}]}"""
    } else {
        EMPTY_FC
    }

    val remainingPts = if (splitIdx > 0 && safeRoutePts.size >= 2) {
        safeRoutePts.subList(splitIdx, safeRoutePts.size)
    } else {
        safeRoutePts
    }
    val routeGeo = if (remainingPts.size >= 2) {
        val routeCoords = remainingPts.joinToString(",") { "[${it.longitude},${it.latitude}]" }
        """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"LineString","coordinates":[$routeCoords]}}]}"""
    } else {
        EMPTY_FC
    }

    // Terrain-colored segments on top of active-route-casing when enabled
    val terrainSplitIdx = if (traversedRoutePointIndex > 0 && routePoints.size >= 2) {
        traversedRoutePointIndex.coerceIn(0, routePoints.lastIndex)
    } else {
        0
    }
    val terrainFeatures = if (showTerrainColors && routeTerrainSegments.isNotEmpty() && routePoints.size >= 2) {
        routeTerrainSegments.mapNotNull { seg ->
            val rawStartIdx = seg.startPointIndex.coerceIn(0, routePoints.lastIndex)
            val startIdx = maxOf(rawStartIdx, terrainSplitIdx)
            val endIdx = seg.endPointIndex.coerceIn(0, routePoints.lastIndex)
            if (endIdx <= startIdx) return@mapNotNull null
            val segPts = routePoints.subList(startIdx, endIdx + 1)
                .filter { it.latitude.isFinite() && it.longitude.isFinite() }
            if (segPts.size < 2) return@mapNotNull null
            val coords = segPts.joinToString(",") { "[${it.longitude},${it.latitude}]" }
            """{"type":"Feature","properties":{"color":"${seg.terrain.colorHex}"},"geometry":{"type":"LineString","coordinates":[$coords]}}"""
        }
    } else {
        emptyList()
    }
    val terrainGeo = if (terrainFeatures.isNotEmpty()) {
        """{"type":"FeatureCollection","features":[${terrainFeatures.joinToString(",")}]}"""
    } else {
        EMPTY_FC
    }

    val safeConnectorPts = directConnectorPoints.filter { (lat, lon) ->
        lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0
    }
    val connectorGeo = if (safeConnectorPts.size >= 2) {
        val coords = safeConnectorPts.joinToString(",") { (lat, lon) -> "[$lon,$lat]" }
        """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"LineString","coordinates":[$coords]}}]}"""
    } else {
        EMPTY_FC
    }

    return PreparedRouteGeoJson(
        altGeo = altGeo,
        traversedGeo = traversedGeo,
        routeGeo = routeGeo,
        showLoopDirectionArrows = showLoopDirectionArrows,
        terrainGeo = terrainGeo,
        hasTerrainFeatures = terrainFeatures.isNotEmpty(),
        connectorGeo = connectorGeo
    )
}

private fun applyRouteGeoJsonLayers(
    style: Style,
    prepared: PreparedRouteGeoJson,
    routeColorHex: String,
    isDirectBeelineRoute: Boolean = false
) {
    if (!style.isFullyLoaded) return

    style.getSourceAs<GeoJsonSource>("preview-alt-src")?.setGeoJson(prepared.altGeo)
    style.getSourceAs<GeoJsonSource>("active-route-traversed-src")?.setGeoJson(prepared.traversedGeo)
    style.getSourceAs<GeoJsonSource>("active-route-src")?.setGeoJson(prepared.routeGeo)
    style.getLayerAs<LineLayer>("active-route-line")?.setProperties(PropertyFactory.lineColor(routeColorHex))
    style.getSourceAs<GeoJsonSource>("active-route-return-src")?.setGeoJson(EMPTY_FC)
    style.getLayerAs<SymbolLayer>("active-route-arrows-lyr")?.setProperties(
        PropertyFactory.visibility(if (prepared.showLoopDirectionArrows) Property.VISIBLE else Property.NONE)
    )
    style.getSourceAs<GeoJsonSource>("active-route-terrain-src")?.setGeoJson(prepared.terrainGeo)
    if (isDirectBeelineRoute) {
        style.getLayerAs<LineLayer>("active-route-traversed-casing")?.setProperties(
            PropertyFactory.visibility(Property.NONE)
        )
        style.getLayerAs<LineLayer>("active-route-traversed-line")?.setProperties(
            PropertyFactory.visibility(Property.NONE)
        )
        style.getLayerAs<LineLayer>("active-route-casing")?.setProperties(
            PropertyFactory.visibility(Property.NONE)
        )
        style.getLayerAs<LineLayer>("active-route-line")?.setProperties(
            PropertyFactory.visibility(Property.NONE)
        )
        style.getLayerAs<LineLayer>("active-route-terrain-line")?.setProperties(
            PropertyFactory.visibility(Property.NONE)
        )
        style.getLayerAs<LineLayer>("active-route-beeline-line")?.setProperties(
            PropertyFactory.visibility(Property.VISIBLE)
        )
    } else {
        style.getLayerAs<LineLayer>("active-route-traversed-casing")?.setProperties(
            PropertyFactory.visibility(Property.VISIBLE)
        )
        style.getLayerAs<LineLayer>("active-route-traversed-line")?.setProperties(
            PropertyFactory.visibility(Property.VISIBLE)
        )
        style.getLayerAs<LineLayer>("active-route-beeline-line")?.setProperties(
            PropertyFactory.visibility(Property.NONE)
        )
        style.getLayerAs<LineLayer>("active-route-casing")?.setProperties(
            PropertyFactory.visibility(Property.VISIBLE)
        )
        style.getLayerAs<LineLayer>("active-route-line")?.setProperties(
            PropertyFactory.visibility(if (prepared.hasTerrainFeatures) Property.NONE else Property.VISIBLE)
        )
        style.getLayerAs<LineLayer>("active-route-terrain-line")?.setProperties(
            PropertyFactory.visibility(Property.VISIBLE)
        )
    }

    style.getSourceAs<GeoJsonSource>("direct-connector-src")?.setGeoJson(prepared.connectorGeo)
}

private fun updatePassiveOverlayLayers(
    style: Style,
    passiveOverlays: List<PassiveGpxOverlay>
) {
    if (!style.isFullyLoaded) return
    passiveOverlays.forEachIndexed { idx, ov ->
        val srcId = "passive-src-$idx"
        val lyrId = "passive-lyr-$idx"
        val safePts = ov.points.filter { it.latitude.isFinite() && it.longitude.isFinite() }
        val geo = if (ov.isVisible && safePts.size >= 2) {
            val coords = safePts.joinToString(",") { "[${it.longitude},${it.latitude}]" }
            """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"LineString","coordinates":[$coords]}}]}"""
        } else {
            EMPTY_FC
        }
        val src = style.getSourceAs<GeoJsonSource>(srcId)
        if (src != null) {
            src.setGeoJson(geo)
            style.getLayerAs<LineLayer>(lyrId)?.setProperties(PropertyFactory.lineColor(ov.colorHex))
        } else {
            style.addSource(GeoJsonSource(srcId, geo))
            val layer = LineLayer(lyrId, srcId).withProperties(
                PropertyFactory.lineColor(ov.colorHex),
                PropertyFactory.lineWidth(4.5f),
                PropertyFactory.lineOpacity(0.85f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND)
            )
            if (style.getLayer("preview-alt-casing") != null) {
                style.addLayerBelow(layer, "preview-alt-casing")
            } else {
                style.addLayer(layer)
            }
        }
    }
    var staleIdx = passiveOverlays.size
    while (staleIdx < 32) {
        val staleSrc = style.getSourceAs<GeoJsonSource>("passive-src-$staleIdx") ?: break
        staleSrc.setGeoJson(EMPTY_FC)
        staleIdx++
    }
}

private fun buildMultiLineGeoJson(segments: List<List<RoutePoint>>): String {
    if (segments.isEmpty()) return EMPTY_FC
    val features = segments.mapNotNull { seg ->
        val safePts = seg.filter { it.latitude.isFinite() && it.longitude.isFinite() }
        if (safePts.size < 2) return@mapNotNull null
        val coords = safePts.joinToString(",") { "[${it.longitude},${it.latitude}]" }
        """{"type":"Feature","geometry":{"type":"LineString","coordinates":[$coords]}}"""
    }
    return if (features.isNotEmpty()) {
        """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""
    } else {
        EMPTY_FC
    }
}

private data class PreparedMarkerGeoJson(
    val waypointsGeo: String,
    val osmPoiGeo: String,
    val selectedPinGeo: String
)

private fun buildMarkerGeoJson(
    waypoints: List<RouteWaypoint>,
    osmPoiPins: List<PoiResultItem>,
    selectedPin: Pair<Double, Double>?,
    selectedPinCategory: MapPinCategory
): PreparedMarkerGeoJson {
    // Waypoints
    val totalWps = waypoints.size
    val wpFeatures = waypoints.mapIndexedNotNull { index, wp ->
        if (!wp.latitude.isFinite() || !wp.longitude.isFinite()) return@mapIndexedNotNull null
        val cat = MapPinCategory.resolveForWaypoint(wp, index, totalWps)
        """{"type":"Feature","properties":{"icon":"${cat.iconId}","waypointId":"${escapeJson(wp.id)}"},"geometry":{"type":"Point","coordinates":[${wp.longitude},${wp.latitude}]}}"""
    }
    val waypointsGeo = """{"type":"FeatureCollection","features":[${wpFeatures.joinToString(",")}]}"""

    // OSM/ODbL POIs
    val poiFeatures = osmPoiPins.mapNotNull { poi ->
        if (!poi.canPlotOnOsmMap || !poi.latitude.isFinite() || !poi.longitude.isFinite()) {
            return@mapNotNull null
        }
        val cat = MapPinCategory.resolveForPoi(poi)
        val badgeIconId = cat.toCompactBadgeIconId(poi.category, poi.name)
        val shortLabel = poi.name.trim().let { if (it.length > 26) it.take(25) + "…" else it }
        """{"type":"Feature","properties":{"icon":"$badgeIconId","poiId":"${escapeJson(poi.id)}","name":"${escapeJson(poi.name)}","label":"${escapeJson(shortLabel)}"},"geometry":{"type":"Point","coordinates":[${poi.longitude},${poi.latitude}]}}"""
    }
    val osmPoiGeo = """{"type":"FeatureCollection","features":[${poiFeatures.joinToString(",")}]}"""

    // Selected / dropped pin
    val selectedPinGeo = if (selectedPin != null && selectedPin.first.isFinite() && selectedPin.second.isFinite()) {
        """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"icon":"${selectedPinCategory.iconId}"},"geometry":{"type":"Point","coordinates":[${selectedPin.second},${selectedPin.first}]}}]}"""
    } else {
        EMPTY_FC
    }

    return PreparedMarkerGeoJson(
        waypointsGeo = waypointsGeo,
        osmPoiGeo = osmPoiGeo,
        selectedPinGeo = selectedPinGeo
    )
}

private fun applyMarkerGeoJsonLayers(
    style: Style,
    prepared: PreparedMarkerGeoJson
) {
    if (!style.isFullyLoaded) return
    style.getSourceAs<GeoJsonSource>("waypoints-src")?.setGeoJson(prepared.waypointsGeo)
    style.getSourceAs<GeoJsonSource>("osm-poi-src")?.setGeoJson(prepared.osmPoiGeo)
    style.getSourceAs<GeoJsonSource>("selected-pin-src")?.setGeoJson(prepared.selectedPinGeo)
}

private fun updateUserPuckLayer(
    style: Style,
    userLat: Double,
    userLon: Double,
    showUserPuck: Boolean = true
) {
    if (!style.isFullyLoaded) return
    val visibility = if (showUserPuck) Property.VISIBLE else Property.NONE
    style.getLayer("user-puck-outer")?.setProperties(PropertyFactory.visibility(visibility))
    style.getLayer("user-puck-inner")?.setProperties(PropertyFactory.visibility(visibility))
    val hasValidCoords = userLat.isFinite() && userLon.isFinite() && !(userLat == 0.0 && userLon == 0.0)
    val puckGeo = if (showUserPuck && hasValidCoords) {
        """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Point","coordinates":[$userLon,$userLat]}}]}"""
    } else {
        EMPTY_FC
    }
    style.getSourceAs<GeoJsonSource>("user-puck-src")?.setGeoJson(puckGeo)
}

private fun escapeJson(value: String): String {
    if (value.isEmpty()) return value
    val sb = StringBuilder(value.length + 8)
    for (ch in value) {
        when (ch) {
            '\\' -> sb.append("\\\\")
            '"' -> sb.append("\\\"")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> if (ch.code < 0x20) {
                sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
            } else {
                sb.append(ch)
            }
        }
    }
    return sb.toString()
}

private fun syncMapLibreNetworkPolicy(context: Context, sourceId: String?) {
    val allowNetwork = OfflineMapFirstPolicy.shouldAllowMapLibreNetwork(
        sourceId = sourceId.orEmpty(),
        isDvrLauncher = BuildConfig.IS_DVR_LAUNCHER,
        isFullOfflineMode = NetworkPolicyGuard.isFullOfflineMode(context),
        isConnectedToUnmeteredWifi = NetworkPolicyGuard.isConnectedToWifi(context)
    )
    runCatching { MapLibre.setConnected(allowNetwork) }
}
