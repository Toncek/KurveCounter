package com.motogeek.telemetry.car

import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import kotlin.math.abs

/**
 * MapLibre MapView container attaching a VirtualDisplay + Presentation directly onto the
 * Android Auto Surface for zero-copy GPU rendering (with TextureView canvas-copy fallback
 * only if direct Presentation onto targetSurface fails).
 */
class CarMapContainer(
    private val context: Context,
    widthPx: Int,
    heightPx: Int,
    dpi: Int = context.resources.displayMetrics.densityDpi.coerceAtLeast(160),
    targetSurface: Surface? = null
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val rootContainer: FrameLayout
    val mapView: MapView
    var mapLibreMap: MapLibreMap? = null
        private set
    var isDirectGpuSurface: Boolean = false
        private set
    private var attachedOverlay = false
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null

    private var surfaceWidthPx: Int = widthPx.coerceAtLeast(1)
    private var surfaceHeightPx: Int = heightPx.coerceAtLeast(1)
    private var lastRouteSignature: RouteRenderSignature? = null
    private var lastTraversedSignature: TraversedRenderSignature? = null
    private var lastDestSignature: DestRenderSignature? = null
    private var lastAppliedDarkMode: Boolean? = null
    private var styleReloadInFlight = false
    private var followCamera = true
    private var panModeActive = false
    private var overviewModeActive = false
    private var previewRoutePoints: List<CarRoutePoint>? = null
    private var lastVisibleArea: Rect? = null
    private var manualZoomHoldUntilMs: Long = 0L
    private var cachedTextureView: TextureView? = null

    private var lastCameraLat: Double = Double.NaN
    private var lastCameraLon: Double = Double.NaN
    private var lastCameraBearing: Double = Double.NaN
    private var lastCameraNavigating: Boolean? = null
    private var lastPositionLat: Double = Double.NaN
    private var lastPositionLon: Double = Double.NaN
    private var cameraPadding = intArrayOf(0, 0, 0, 0)

    init {
        MapLibre.getInstance(context.applicationContext)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true)
            .compassEnabled(false)
            .logoEnabled(false)
            .attributionEnabled(false)

        mapView = MapView(context, options).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            layoutParams = FrameLayout.LayoutParams(surfaceWidthPx, surfaceHeightPx)
        }
        rootContainer = FrameLayout(context).apply {
            addView(mapView)
        }
        attachOffscreen(surfaceWidthPx, surfaceHeightPx, dpi, targetSurface)
        mapView.onCreate(null)
        mapView.onStart()
        mapView.onResume()
    }

    private fun attachOffscreen(widthPx: Int, heightPx: Int, dpi: Int, targetSurface: Surface?) {
        if (attachedOverlay || presentation != null) return
        val w = widthPx.coerceAtLeast(1)
        val h = heightPx.coerceAtLeast(1)
        val safeDpi = dpi.coerceAtLeast(160)

        // Primary path: direct GPU VirtualDisplay + Presentation onto Android Auto Surface (zero bitmap copy, no overlay permission)
        if (targetSurface != null && targetSurface.isValid) {
            try {
                val vd = displayManager.createVirtualDisplay(
                    "KurveCarMapDisplay",
                    w,
                    h,
                    safeDpi,
                    targetSurface,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                )
                val pres = Presentation(context.applicationContext, vd.display)
                pres.setContentView(rootContainer)
                pres.show()
                virtualDisplay = vd
                presentation = pres
                isDirectGpuSurface = true
                return
            } catch (_: Exception) {
                try {
                    presentation?.dismiss()
                } catch (_: Exception) {
                }
                presentation = null
                try {
                    virtualDisplay?.release()
                } catch (_: Exception) {
                }
                virtualDisplay = null
                isDirectGpuSurface = false
            }
        }

        // Fallback path ONLY when direct Presentation(targetSurface) fails or surface unavailable
        if (Settings.canDrawOverlays(context)) {
            try {
                val params = WindowManager.LayoutParams(
                    w,
                    h,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT
                )
                windowManager.addView(rootContainer, params)
                attachedOverlay = true
                return
            } catch (_: Exception) {
            }
        }
        try {
            val vd = displayManager.createVirtualDisplay(
                "KurveCarMapDisplay",
                w,
                h,
                safeDpi,
                null,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            )
            virtualDisplay = vd
            val pres = Presentation(context.applicationContext, vd.display)
            pres.setContentView(rootContainer)
            pres.show()
            presentation = pres
        } catch (_: Exception) {
            val wSpec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
            val hSpec = View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
            rootContainer.measure(wSpec, hSpec)
            rootContainer.layout(0, 0, w, h)
        }
    }

    fun attachSurface(
        targetSurface: Surface?,
        widthPx: Int,
        heightPx: Int,
        dpi: Int = context.resources.displayMetrics.densityDpi.coerceAtLeast(160)
    ) {
        surfaceWidthPx = widthPx.coerceAtLeast(1)
        surfaceHeightPx = heightPx.coerceAtLeast(1)
        val safeDpi = dpi.coerceAtLeast(160)
        recomputeCameraPadding(lastCameraNavigating ?: false)
        mapView.layoutParams = FrameLayout.LayoutParams(surfaceWidthPx, surfaceHeightPx)

        val vd = virtualDisplay
        if (vd != null && targetSurface != null && targetSurface.isValid) {
            try {
                vd.resize(surfaceWidthPx, surfaceHeightPx, safeDpi)
                vd.setSurface(targetSurface)
                isDirectGpuSurface = presentation != null
                return
            } catch (_: Exception) {
                isDirectGpuSurface = false
            }
        }
        resize(surfaceWidthPx, surfaceHeightPx, safeDpi)
    }

    fun resize(widthPx: Int, heightPx: Int, dpi: Int = context.resources.displayMetrics.densityDpi.coerceAtLeast(160)) {
        surfaceWidthPx = widthPx.coerceAtLeast(1)
        surfaceHeightPx = heightPx.coerceAtLeast(1)
        recomputeCameraPadding(lastCameraNavigating ?: false)
        mapView.layoutParams = FrameLayout.LayoutParams(surfaceWidthPx, surfaceHeightPx)
        if (attachedOverlay) {
            try {
                val params = rootContainer.layoutParams as WindowManager.LayoutParams
                params.width = surfaceWidthPx
                params.height = surfaceHeightPx
                windowManager.updateViewLayout(rootContainer, params)
            } catch (_: Exception) {
            }
        } else if (virtualDisplay != null) {
            try {
                virtualDisplay?.resize(surfaceWidthPx, surfaceHeightPx, dpi.coerceAtLeast(160))
            } catch (_: Exception) {
            }
        } else {
            val wSpec = View.MeasureSpec.makeMeasureSpec(surfaceWidthPx, View.MeasureSpec.EXACTLY)
            val hSpec = View.MeasureSpec.makeMeasureSpec(surfaceHeightPx, View.MeasureSpec.EXACTLY)
            rootContainer.measure(wSpec, hSpec)
            rootContainer.layout(0, 0, surfaceWidthPx, surfaceHeightPx)
        }
    }

    fun initializeMap(isDarkMode: Boolean, onMapReady: (MapLibreMap) -> Unit) {
        mapView.getMapAsync { map ->
            mapLibreMap = map
            loadStyle(map, isDarkMode) {
                onMapReady(map)
            }
        }
    }

    fun reloadStyleIfNeeded(isDarkMode: Boolean, onStyleReady: () -> Unit): Boolean {
        val map = mapLibreMap ?: return false
        if (lastAppliedDarkMode == isDarkMode || styleReloadInFlight) return false
        loadStyle(map, isDarkMode, onStyleReady)
        return true
    }

    private fun loadStyle(map: MapLibreMap, isDarkMode: Boolean, onLoaded: () -> Unit) {
        styleReloadInFlight = true
        val styleJson = CarNavigationBridge.styleJsonProvider?.invoke(isDarkMode)
            ?: defaultCarStyleJson(isDarkMode)
        map.setStyle(Style.Builder().fromJson(styleJson)) {
            styleReloadInFlight = false
            lastAppliedDarkMode = isDarkMode
            lastRouteSignature = null
            lastTraversedSignature = null
            lastDestSignature = null
            lastPositionLat = Double.NaN
            lastPositionLon = Double.NaN
            onLoaded()
        }
    }

    fun isOverviewActive(): Boolean = overviewModeActive

    fun isFollowing(): Boolean = followCamera && !panModeActive && !overviewModeActive

    fun setFollowCamera(follow: Boolean) {
        followCamera = follow
    }

    fun setOverviewMode(active: Boolean) {
        overviewModeActive = active
        if (active) {
            followCamera = false
            panModeActive = false
        }
    }

    fun setPanMode(active: Boolean) {
        panModeActive = active
        if (active) {
            followCamera = false
        }
    }

    fun holdManualZoom() {
        manualZoomHoldUntilMs = SystemClock.uptimeMillis() + NavigationAutoZoomPolicy.MANUAL_ZOOM_HOLD_MS
    }

    fun clearManualZoomHold() {
        manualZoomHoldUntilMs = 0L
    }

    private fun recomputeCameraPadding(isNavigating: Boolean) {
        val rect = lastVisibleArea
        cameraPadding = if (rect != null) {
            CarRouteGeometryOptimizer.computeNavigationCameraPadding(
                surfaceWidthPx = surfaceWidthPx,
                surfaceHeightPx = surfaceHeightPx,
                visibleLeft = rect.left,
                visibleTop = rect.top,
                visibleRight = rect.right,
                visibleBottom = rect.bottom,
                isNavigating = isNavigating
            )
        } else {
            CarRouteGeometryOptimizer.computeNavigationCameraPadding(
                surfaceWidthPx = surfaceWidthPx,
                surfaceHeightPx = surfaceHeightPx,
                visibleLeft = 0,
                visibleTop = 0,
                visibleRight = surfaceWidthPx,
                visibleBottom = surfaceHeightPx,
                isNavigating = isNavigating
            )
        }
    }

    fun updateVisibleArea(rect: Rect, isNavigating: Boolean = lastCameraNavigating ?: false) {
        if (surfaceWidthPx <= 1 || surfaceHeightPx <= 1) return
        lastVisibleArea = Rect(rect)
        recomputeCameraPadding(isNavigating)
        val map = mapLibreMap ?: return
        val current = map.cameraPosition
        val updated = CameraPosition.Builder(current)
            .padding(
                cameraPadding[0].toDouble(),
                cameraPadding[1].toDouble(),
                cameraPadding[2].toDouble(),
                cameraPadding[3].toDouble()
            )
            .build()
        map.moveCamera(CameraUpdateFactory.newCameraPosition(updated))
    }

    fun showPreviewRoute(points: List<CarRoutePoint>, snapshot: CarNavSnapshot, isDarkMode: Boolean) {
        previewRoutePoints = points
        overviewModeActive = false
        followCamera = false
        lastRouteSignature = null
        lastTraversedSignature = null
        lastDestSignature = null
        updateMapScene(snapshot, isDarkMode, forceCamera = false)
        fitBoundsToPoints(points)
    }

    fun clearPreviewRoute(snapshot: CarNavSnapshot, isDarkMode: Boolean) {
        if (previewRoutePoints == null) return
        previewRoutePoints = null
        overviewModeActive = false
        followCamera = true
        lastRouteSignature = null
        lastTraversedSignature = null
        lastDestSignature = null
        updateMapScene(snapshot, isDarkMode, forceCamera = true)
    }

    fun fitBoundsToPoints(points: List<CarRoutePoint>) {
        val map = mapLibreMap ?: return
        val valid = points.filter {
            it.latitude.isFinite() && it.longitude.isFinite() &&
                it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0
        }
        if (valid.isEmpty()) return

        if (valid.size == 1) {
            val pt = valid.first()
            map.moveCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(pt.latitude, pt.longitude))
                        .zoom(14.5)
                        .tilt(0.0)
                        .bearing(0.0)
                        .build()
                )
            )
            return
        }

        val boundsBuilder = LatLngBounds.Builder()
        valid.forEach { boundsBuilder.include(LatLng(it.latitude, it.longitude)) }
        val bounds = boundsBuilder.build()
        if (bounds.latitudeSpan < 1e-6 && bounds.longitudeSpan < 1e-6) {
            val pt = valid.first()
            map.moveCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(pt.latitude, pt.longitude))
                        .zoom(14.5)
                        .tilt(0.0)
                        .bearing(0.0)
                        .build()
                )
            )
            return
        }

        val baseLeft = lastVisibleArea?.left ?: 0
        val baseTop = lastVisibleArea?.top ?: 0
        val baseRight = lastVisibleArea?.let { surfaceWidthPx - it.right } ?: 0
        val baseBottom = lastVisibleArea?.let { surfaceHeightPx - it.bottom } ?: 0
        val margin = 48
        var padLeft = (baseLeft + margin).coerceAtLeast(0)
        var padTop = (baseTop + margin).coerceAtLeast(0)
        var padRight = (baseRight + margin).coerceAtLeast(0)
        var padBottom = (baseBottom + margin).coerceAtLeast(0)
        if (padLeft + padRight >= surfaceWidthPx - 16) {
            padLeft = baseLeft.coerceIn(0, (surfaceWidthPx / 3).coerceAtLeast(0))
            padRight = baseRight.coerceIn(0, (surfaceWidthPx / 3).coerceAtLeast(0))
        }
        if (padTop + padBottom >= surfaceHeightPx - 16) {
            padTop = baseTop.coerceIn(0, (surfaceHeightPx / 3).coerceAtLeast(0))
            padBottom = baseBottom.coerceIn(0, (surfaceHeightPx / 3).coerceAtLeast(0))
        }

        map.moveCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder(map.cameraPosition)
                    .tilt(0.0)
                    .bearing(0.0)
                    .build()
            )
        )
        map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, padLeft, padTop, padRight, padBottom))
    }

    fun updateMapScene(snapshot: CarNavSnapshot, isDarkMode: Boolean, forceCamera: Boolean = false): Boolean {
        val map = mapLibreMap ?: return false
        val style = map.style ?: return false
        if (lastAppliedDarkMode != null && lastAppliedDarkMode != isDarkMode && !styleReloadInFlight) {
            reloadStyleIfNeeded(isDarkMode) {
                updateMapScene(snapshot, isDarkMode, forceCamera = true)
            }
            return true
        }

        var changed = false
        val safeLat = snapshot.currentLat.takeIf { it.isFinite() && it in -90.0..90.0 } ?: 48.1486
        val safeLon = snapshot.currentLon.takeIf { it.isFinite() && it in -180.0..180.0 } ?: 17.1077
        val safeBearing = snapshot.bearingDeg.takeIf { it.isFinite() } ?: 0.0

        if (lastCameraNavigating != snapshot.isNavigating) {
            recomputeCameraPadding(snapshot.isNavigating)
        }

        val currentZoom = map.cameraPosition.zoom.takeIf { it.isFinite() && it > 2.0 }
            ?: if (snapshot.isNavigating) 15.5 else 13.5
        val nowMs = SystemClock.uptimeMillis()
        val isPreviewing = previewRoutePoints != null
        val autoZoomAllowed = snapshot.isNavigating &&
            snapshot.autoZoomBySpeed &&
            followCamera &&
            !panModeActive &&
            !overviewModeActive &&
            !isPreviewing &&
            nowMs >= manualZoomHoldUntilMs
        val desiredZoom = if (autoZoomAllowed) {
            val targetZoom = NavigationAutoZoomPolicy.computeTargetZoom(
                speedKmh = snapshot.speedKmh,
                distanceToNextManeuverMeters = snapshot.distanceToNextManeuverMeters,
                turnType = snapshot.turnType,
                isCarDisplay = true
            )
            NavigationAutoZoomPolicy.smoothZoom(
                currentZoom = currentZoom,
                targetZoom = targetZoom
            )
        } else {
            currentZoom
        }
        val zoomDeltaSignificant = autoZoomAllowed &&
            abs(desiredZoom - currentZoom) >= NavigationAutoZoomPolicy.DEFAULT_DEADBAND
        val desiredTilt = NavigationAutoZoomPolicy.computeTargetTilt(
            speedKmh = snapshot.speedKmh,
            is3dFollow = snapshot.isNavigating && !overviewModeActive && !isPreviewing,
            distanceToNextManeuverMeters = snapshot.distanceToNextManeuverMeters,
            turnType = snapshot.turnType
        )

        val cameraDeltaSignificant = forceCamera ||
            !lastCameraLat.isFinite() ||
            abs(safeLat - lastCameraLat) > 0.00002 ||
            abs(safeLon - lastCameraLon) > 0.00002 ||
            abs(safeBearing - lastCameraBearing) > 1.5 ||
            lastCameraNavigating != snapshot.isNavigating ||
            zoomDeltaSignificant

        if (!overviewModeActive && !isPreviewing && ((followCamera && !panModeActive) || forceCamera) && cameraDeltaSignificant) {
            lastCameraLat = safeLat
            lastCameraLon = safeLon
            lastCameraBearing = safeBearing
            lastCameraNavigating = snapshot.isNavigating

            val cam = CameraPosition.Builder()
                .target(LatLng(safeLat, safeLon))
                .zoom(desiredZoom)
                .bearing(safeBearing)
                .tilt(desiredTilt)
                .padding(
                    cameraPadding[0].toDouble(),
                    cameraPadding[1].toDouble(),
                    cameraPadding[2].toDouble(),
                    cameraPadding[3].toDouble()
                )
                .build()
            map.moveCamera(CameraUpdateFactory.newCameraPosition(cam))
            changed = true
        }

        val activePoints = previewRoutePoints ?: snapshot.routePoints
        val activeTerrain = if (isPreviewing) emptyList() else snapshot.terrainSegments
        val sig = RouteRenderSignature(
            routeVersion = snapshot.routeVersion,
            pointCount = activePoints.size,
            terrainSegmentCount = activeTerrain.size,
            routeLineColorHex = snapshot.routeLineColorHex,
            isDarkMode = isDarkMode,
            isPreview = isPreviewing
        )
        if (sig != lastRouteSignature) {
            lastRouteSignature = sig
            val simplified = CarRouteGeometryOptimizer.simplifyForCarDisplay(activePoints)
            val geoJson = CarRouteGeometryOptimizer.buildRouteGeoJson(simplified)
            val terrainGeoJson = CarRouteGeometryOptimizer.buildTerrainGeoJson(activeTerrain)
            val casingColor = if (isDarkMode) "#05080D" else "#09131D"
            val routeColor = resolveRouteColor(snapshot.routeLineColorHex, isDarkMode)

            val existing = style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE_ID)
            if (existing != null) {
                existing.setGeoJson(geoJson)
                style.getLayerAs<LineLayer>(ROUTE_CASING_LAYER_ID)?.setProperties(
                    PropertyFactory.lineColor(casingColor)
                )
                style.getLayerAs<LineLayer>(ROUTE_LAYER_ID)?.setProperties(
                    PropertyFactory.lineColor(routeColor)
                )
                val existingTerrainSource = style.getSourceAs<GeoJsonSource>(ROUTE_TERRAIN_SOURCE_ID)
                if (existingTerrainSource != null) {
                    existingTerrainSource.setGeoJson(terrainGeoJson)
                } else {
                    style.addSource(GeoJsonSource(ROUTE_TERRAIN_SOURCE_ID, terrainGeoJson))
                }
                if (style.getLayer(ROUTE_TERRAIN_LAYER_ID) == null) {
                    val terrainLayer = createTerrainLayer()
                    when {
                        style.getLayer(ROUTE_LAYER_ID) != null -> style.addLayerAbove(terrainLayer, ROUTE_LAYER_ID)
                        style.getLayer(POSITION_HALO_LAYER_ID) != null -> style.addLayerBelow(terrainLayer, POSITION_HALO_LAYER_ID)
                        else -> style.addLayer(terrainLayer)
                    }
                }
            } else {
                style.addSource(GeoJsonSource(ROUTE_SOURCE_ID, geoJson))
                style.addSource(GeoJsonSource(ROUTE_TERRAIN_SOURCE_ID, terrainGeoJson))
                val casingLayer = LineLayer(ROUTE_CASING_LAYER_ID, ROUTE_SOURCE_ID).withProperties(
                    PropertyFactory.lineColor(casingColor),
                    PropertyFactory.lineWidth(9.5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
                )
                val routeLayer = LineLayer(ROUTE_LAYER_ID, ROUTE_SOURCE_ID).withProperties(
                    PropertyFactory.lineColor(routeColor),
                    PropertyFactory.lineWidth(6.5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
                )
                val terrainLayer = createTerrainLayer()
                val anchor = when {
                    style.getLayer(DEST_HALO_LAYER_ID) != null -> DEST_HALO_LAYER_ID
                    style.getLayer(POSITION_HALO_LAYER_ID) != null -> POSITION_HALO_LAYER_ID
                    else -> null
                }
                if (anchor != null) {
                    style.addLayerBelow(casingLayer, anchor)
                    style.addLayerBelow(routeLayer, anchor)
                    style.addLayerBelow(terrainLayer, anchor)
                } else {
                    style.addLayer(casingLayer)
                    style.addLayer(routeLayer)
                    style.addLayer(terrainLayer)
                }
            }
            changed = true
        }

        // Traversed (already-ridden) route dimming layers placed strictly BELOW active route layers
        val traversedPoints = if (isPreviewing) emptyList() else snapshot.traversedRoutePoints
        val traversedLast = traversedPoints.lastOrNull()
        val traversedSig = TraversedRenderSignature(
            routeVersion = snapshot.routeVersion,
            pointCount = traversedPoints.size,
            lastLat = traversedLast?.latitude ?: Double.NaN,
            lastLon = traversedLast?.longitude ?: Double.NaN,
            isPreview = isPreviewing
        )
        if (traversedSig != lastTraversedSignature) {
            lastTraversedSignature = traversedSig
            val traversedGeoJson = CarRouteGeometryOptimizer.buildRouteGeoJson(
                CarRouteGeometryOptimizer.simplifyForCarDisplay(traversedPoints)
            )
            val existingTraversed = style.getSourceAs<GeoJsonSource>(TRAVERSED_ROUTE_SOURCE_ID)
            if (existingTraversed != null) {
                existingTraversed.setGeoJson(traversedGeoJson)
            } else {
                style.addSource(GeoJsonSource(TRAVERSED_ROUTE_SOURCE_ID, traversedGeoJson))
                val traversedCasing = LineLayer(TRAVERSED_ROUTE_CASING_LAYER_ID, TRAVERSED_ROUTE_SOURCE_ID).withProperties(
                    PropertyFactory.lineColor("#263238"),
                    PropertyFactory.lineWidth(9.0f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
                )
                val traversedLayer = LineLayer(TRAVERSED_ROUTE_LAYER_ID, TRAVERSED_ROUTE_SOURCE_ID).withProperties(
                    PropertyFactory.lineColor("#8D99AE"),
                    PropertyFactory.lineWidth(6.0f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
                )
                val belowActive = when {
                    style.getLayer(ROUTE_CASING_LAYER_ID) != null -> ROUTE_CASING_LAYER_ID
                    style.getLayer(POSITION_HALO_LAYER_ID) != null -> POSITION_HALO_LAYER_ID
                    else -> null
                }
                if (belowActive != null) {
                    style.addLayerBelow(traversedCasing, belowActive)
                    style.addLayerBelow(traversedLayer, belowActive)
                } else {
                    style.addLayer(traversedCasing)
                    style.addLayer(traversedLayer)
                }
            }
            changed = true
        }

        // Destination marker circle layers (#FF5252 core with white halo)
        val destPoint = resolveDestinationPoint(snapshot, activePoints, isPreviewing)
        val destSig = DestRenderSignature(
            lat = destPoint?.latitude ?: Double.NaN,
            lon = destPoint?.longitude ?: Double.NaN
        )
        if (destSig != lastDestSignature) {
            lastDestSignature = destSig
            val destGeoJson = if (destPoint != null) {
                """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Point","coordinates":[${destPoint.longitude},${destPoint.latitude}]}}]}"""
            } else {
                """{"type":"FeatureCollection","features":[]}"""
            }
            val existingDest = style.getSourceAs<GeoJsonSource>(DEST_SOURCE_ID)
            if (existingDest != null) {
                existingDest.setGeoJson(destGeoJson)
            } else {
                style.addSource(GeoJsonSource(DEST_SOURCE_ID, destGeoJson))
                val destHalo = CircleLayer(DEST_HALO_LAYER_ID, DEST_SOURCE_ID).withProperties(
                    PropertyFactory.circleColor("#FFFFFF"),
                    PropertyFactory.circleRadius(10f),
                    PropertyFactory.circleOpacity(0.95f)
                )
                val destCore = CircleLayer(DEST_CORE_LAYER_ID, DEST_SOURCE_ID).withProperties(
                    PropertyFactory.circleColor("#FF5252"),
                    PropertyFactory.circleRadius(6.5f)
                )
                if (style.getLayer(POSITION_HALO_LAYER_ID) != null) {
                    style.addLayerBelow(destHalo, POSITION_HALO_LAYER_ID)
                    style.addLayerBelow(destCore, POSITION_HALO_LAYER_ID)
                } else {
                    style.addLayer(destHalo)
                    style.addLayer(destCore)
                }
            }
            changed = true
        }

        // Pure map vehicle puck layer (zero text or HUD elements on Surface per NF-1)
        val posMoved = !lastPositionLat.isFinite() ||
            abs(safeLat - lastPositionLat) > 0.00001 ||
            abs(safeLon - lastPositionLon) > 0.00001
        if (posMoved) {
            lastPositionLat = safeLat
            lastPositionLon = safeLon
            val posGeoJson = """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Point","coordinates":[$safeLon,$safeLat]}}]}"""
            val existingPos = style.getSourceAs<GeoJsonSource>(POSITION_SOURCE_ID)
            if (existingPos != null) {
                existingPos.setGeoJson(posGeoJson)
            } else {
                style.addSource(GeoJsonSource(POSITION_SOURCE_ID, posGeoJson))
                style.addLayer(
                    CircleLayer(POSITION_HALO_LAYER_ID, POSITION_SOURCE_ID).withProperties(
                        PropertyFactory.circleColor("#FFFFFF"),
                        PropertyFactory.circleRadius(9f),
                        PropertyFactory.circleOpacity(0.95f)
                    )
                )
                style.addLayer(
                    CircleLayer(POSITION_CORE_LAYER_ID, POSITION_SOURCE_ID).withProperties(
                        PropertyFactory.circleColor(if (isDarkMode) "#00E5FF" else "#00695C"),
                        PropertyFactory.circleRadius(6f)
                    )
                )
            }
            changed = true
        }
        return changed
    }

    private fun resolveDestinationPoint(
        snapshot: CarNavSnapshot,
        activePoints: List<CarRoutePoint>,
        isPreviewing: Boolean
    ): CarRoutePoint? {
        if (!isPreviewing) {
            val dLat = snapshot.destinationLat
            val dLon = snapshot.destinationLon
            if (dLat != null && dLon != null &&
                dLat.isFinite() && dLon.isFinite() &&
                dLat in -90.0..90.0 && dLon in -180.0..180.0
            ) {
                return CarRoutePoint(dLat, dLon)
            }
        }
        return activePoints.lastOrNull {
            it.latitude.isFinite() && it.longitude.isFinite() &&
                it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0
        }
    }

    fun findEmbeddedTextureView(): TextureView? {
        val cached = cachedTextureView
        if (cached != null && cached.parent != null) {
            return cached
        }
        return findTextureViewRecursive(mapView)?.also { cachedTextureView = it }
    }

    private fun findTextureViewRecursive(view: View): TextureView? {
        if (view is TextureView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findTextureViewRecursive(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    fun destroy() {
        cachedTextureView = null
        try {
            virtualDisplay?.setSurface(null)
        } catch (_: Exception) {
        }
        isDirectGpuSurface = false
        try {
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        } catch (_: Exception) {
        }
        if (attachedOverlay) {
            try {
                windowManager.removeViewImmediate(rootContainer)
            } catch (_: Exception) {
            }
            attachedOverlay = false
        }
        try {
            presentation?.dismiss()
        } catch (_: Exception) {
        }
        presentation = null
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null
    }

    private fun createTerrainLayer(): LineLayer {
        return LineLayer(ROUTE_TERRAIN_LAYER_ID, ROUTE_TERRAIN_SOURCE_ID).withProperties(
            PropertyFactory.lineColor(org.maplibre.android.style.expressions.Expression.get("color")),
            PropertyFactory.lineWidth(6.5f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        )
    }

    private data class RouteRenderSignature(
        val routeVersion: Long,
        val pointCount: Int,
        val terrainSegmentCount: Int,
        val routeLineColorHex: String,
        val isDarkMode: Boolean,
        val isPreview: Boolean
    )

    private data class TraversedRenderSignature(
        val routeVersion: Long,
        val pointCount: Int,
        val lastLat: Double,
        val lastLon: Double,
        val isPreview: Boolean
    )

    private data class DestRenderSignature(
        val lat: Double,
        val lon: Double
    )

    companion object {
        private const val TRAVERSED_ROUTE_SOURCE_ID = "car-traversed-route-source"
        private const val TRAVERSED_ROUTE_CASING_LAYER_ID = "car-traversed-route-casing"
        private const val TRAVERSED_ROUTE_LAYER_ID = "car-traversed-route-layer"
        private const val ROUTE_SOURCE_ID = "car-active-route-source"
        private const val ROUTE_CASING_LAYER_ID = "car-active-route-casing-layer"
        private const val ROUTE_LAYER_ID = "car-active-route-layer"
        private const val ROUTE_TERRAIN_SOURCE_ID = "car-active-route-terrain-source"
        private const val ROUTE_TERRAIN_LAYER_ID = "car-active-route-terrain-layer"
        private const val DEST_SOURCE_ID = "car-dest-source"
        private const val DEST_HALO_LAYER_ID = "car-dest-halo"
        private const val DEST_CORE_LAYER_ID = "car-dest-core"
        private const val POSITION_SOURCE_ID = "car-vehicle-pos-source"
        private const val POSITION_HALO_LAYER_ID = "car-vehicle-pos-halo"
        private const val POSITION_CORE_LAYER_ID = "car-vehicle-pos-core"

        private fun resolveRouteColor(hex: String, isDarkMode: Boolean): String {
            val trimmed = hex.trim()
            val fallback = if (isDarkMode) "#00E5FF" else "#FF6D00"
            if (!trimmed.startsWith("#") || (trimmed.length != 7 && trimmed.length != 9)) {
                return fallback
            }
            return try {
                Color.parseColor(trimmed)
                trimmed
            } catch (_: Exception) {
                fallback
            }
        }

        private fun defaultCarStyleJson(isDark: Boolean): String {
            val bg = if (isDark) "#0B0E14" else "#EEF0E8"
            val brightness = if (isDark) 0.55 else 1.0
            return """
            {
              "version": 8,
              "sources": {
                "osm-raster": {
                  "type": "raster",
                  "tiles": ["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
                  "tileSize": 256,
                  "maxzoom": 18
                }
              },
              "layers": [
                {"id":"bg","type":"background","paint":{"background-color":"$bg"}},
                {"id":"osm","type":"raster","source":"osm-raster","paint":{"raster-brightness-max":$brightness}}
              ]
            }
            """.trimIndent()
        }
    }
}

/**
 * Android Auto SurfaceCallback rendering the clean map, traversed dimming, destination marker,
 * and route onto the car Surface via direct GPU VirtualDisplay Presentation (with TextureView
 * fallback only if direct GPU Presentation fails).
 */
class CarMapRenderer(
    private val carContext: CarContext
) : SurfaceCallback,
    MapView.OnWillStartRenderingFrameListener,
    MapView.OnDidBecomeIdleListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var surface: Surface? = null
    private var width: Int = 800
    private var height: Int = 480
    private var container: CarMapContainer? = null
    private var bitmapBuffer: Bitmap? = null
    private var isMapRendering = false
    private var drawScheduled = false
    private var lastDrawAtMs = 0L
    private var visibleArea: Rect? = null
    private var pendingPreviewPoints: List<CarRoutePoint>? = null

    val isOverviewActive: Boolean
        get() = container?.isOverviewActive() == true

    val isFollowingCamera: Boolean
        get() = container?.isFollowing() == true

    private val idleFallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val drawRunnable = Runnable {
        drawScheduled = false
        drawFrameToSurface()
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        val targetSurface = surfaceContainer.surface
        surface = targetSurface
        width = surfaceContainer.width.coerceAtLeast(1)
        height = surfaceContainer.height.coerceAtLeast(1)
        val dpi = surfaceContainer.dpi.takeIf { it > 0 } ?: carContext.resources.displayMetrics.densityDpi

        if (container == null) {
            container = CarMapContainer(carContext, width, height, dpi, targetSurface).apply {
                mapView.addOnWillStartRenderingFrameListener(this@CarMapRenderer)
                mapView.addOnDidBecomeIdleListener(this@CarMapRenderer)
                initializeMap(carContext.isDarkMode) {
                    val snap = CarNavigationBridge.navSnapshot.value
                    visibleArea?.let { updateVisibleArea(it, snap.isNavigating) }
                    val preview = pendingPreviewPoints
                    if (preview != null) {
                        showPreviewRoute(preview, snap, carContext.isDarkMode)
                    } else {
                        updateMapScene(snap, carContext.isDarkMode, forceCamera = true)
                    }
                    scheduleFrameDraw(force = true)
                }
            }
        } else {
            container?.attachSurface(targetSurface, width, height, dpi)
            visibleArea?.let { container?.updateVisibleArea(it, CarNavigationBridge.navSnapshot.value.isNavigating) }
        }
        scheduleFrameDraw(force = true)
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = Rect(visibleArea)
        container?.updateVisibleArea(visibleArea, CarNavigationBridge.navSnapshot.value.isNavigating)
        scheduleFrameDraw(force = true)
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        if (visibleArea == null) {
            container?.updateVisibleArea(stableArea, CarNavigationBridge.navSnapshot.value.isNavigating)
            scheduleFrameDraw(force = true)
        }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        mainHandler.removeCallbacks(drawRunnable)
        drawScheduled = false
        container?.mapView?.removeOnWillStartRenderingFrameListener(this)
        container?.mapView?.removeOnDidBecomeIdleListener(this)
        container?.destroy()
        container = null
        bitmapBuffer?.recycle()
        bitmapBuffer = null
        surface = null
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        if (!distanceX.isFinite() || !distanceY.isFinite()) return
        val map = container?.mapLibreMap ?: return
        container?.setOverviewMode(false)
        container?.setFollowCamera(false)
        map.scrollBy(-distanceX, -distanceY)
        scheduleFrameDraw(force = true)
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        if (!scaleFactor.isFinite() || scaleFactor <= 0f) return
        val map = container?.mapLibreMap ?: return
        val deltaZoom = kotlin.math.ln(scaleFactor.toDouble().coerceIn(0.1, 10.0)) / kotlin.math.ln(2.0)
        if (!deltaZoom.isFinite()) return
        container?.holdManualZoom()
        map.moveCamera(CameraUpdateFactory.zoomBy(deltaZoom))
        scheduleFrameDraw(force = true)
    }

    fun setPanMode(enabled: Boolean) {
        mainHandler.post {
            container?.setPanMode(enabled)
        }
    }

    fun zoomBy(deltaZoom: Double) {
        if (!deltaZoom.isFinite()) return
        mainHandler.post {
            container?.holdManualZoom()
            container?.mapLibreMap?.moveCamera(CameraUpdateFactory.zoomBy(deltaZoom))
            scheduleFrameDraw(force = true)
        }
    }

    fun recenter() {
        mainHandler.post {
            container?.setOverviewMode(false)
            container?.clearManualZoomHold()
            container?.setPanMode(false)
            container?.setFollowCamera(true)
            val preview = pendingPreviewPoints
            if (preview != null) {
                container?.showPreviewRoute(preview, CarNavigationBridge.navSnapshot.value, carContext.isDarkMode)
            } else {
                container?.updateMapScene(CarNavigationBridge.navSnapshot.value, carContext.isDarkMode, forceCamera = true)
            }
            scheduleFrameDraw(force = true)
        }
    }

    fun showPreviewRoute(points: List<CarRoutePoint>) {
        mainHandler.post {
            pendingPreviewPoints = points
            container?.showPreviewRoute(points, CarNavigationBridge.navSnapshot.value, carContext.isDarkMode)
            scheduleFrameDraw(force = true)
        }
    }

    fun clearPreviewRoute() {
        mainHandler.post {
            pendingPreviewPoints = null
            container?.clearPreviewRoute(CarNavigationBridge.navSnapshot.value, carContext.isDarkMode)
            scheduleFrameDraw(force = true)
        }
    }

    fun toggleRouteOverview() {
        mainHandler.post {
            val c = container ?: return@post
            val nextOverview = !c.isOverviewActive()
            if (nextOverview) {
                c.setOverviewMode(true)
                val snap = CarNavigationBridge.navSnapshot.value
                val basePoints = pendingPreviewPoints ?: snap.routePoints
                val fitPoints = if (snap.isNavigating && pendingPreviewPoints == null) {
                    basePoints + CarRoutePoint(snap.currentLat, snap.currentLon)
                } else {
                    basePoints
                }
                c.fitBoundsToPoints(fitPoints)
                scheduleFrameDraw(force = true)
            } else {
                recenter()
            }
        }
    }

    fun onDarkModeChanged(isDarkMode: Boolean) {
        mainHandler.post {
            val reloaded = container?.reloadStyleIfNeeded(isDarkMode) {
                val snap = CarNavigationBridge.navSnapshot.value
                val preview = pendingPreviewPoints
                if (preview != null) {
                    container?.showPreviewRoute(preview, snap, isDarkMode)
                } else {
                    container?.updateMapScene(snap, isDarkMode, forceCamera = true)
                }
                scheduleFrameDraw(force = true)
            } ?: false
            if (!reloaded) {
                scheduleFrameDraw(force = true)
            }
        }
    }

    override fun onWillStartRenderingFrame() {
        isMapRendering = true
        scheduleFrameDraw(force = false)
    }

    override fun onDidBecomeIdle() {
        isMapRendering = false
        scheduleFrameDraw(force = true)
    }

    fun updateScene(snapshot: CarNavSnapshot) {
        mainHandler.post {
            val changed = container?.updateMapScene(snapshot, carContext.isDarkMode) ?: false
            if (changed) {
                scheduleFrameDraw(force = false)
            }
        }
    }

    private fun scheduleFrameDraw(force: Boolean) {
        if (container?.isDirectGpuSurface == true) return
        val now = SystemClock.uptimeMillis()
        val elapsed = now - lastDrawAtMs
        val delayMs = CarFrameThrottlePolicy.computeDelayMs(
            isRendering = isMapRendering,
            elapsedMs = elapsed,
            force = force
        )
        if (delayMs == 0L) {
            mainHandler.removeCallbacks(drawRunnable)
            drawScheduled = true
            mainHandler.post(drawRunnable)
        } else if (isMapRendering && !drawScheduled) {
            drawScheduled = true
            mainHandler.postDelayed(drawRunnable, delayMs)
        }
    }

    private fun drawFrameToSurface() {
        if (container?.isDirectGpuSurface == true) return
        val s = surface ?: return
        if (!s.isValid) return
        lastDrawAtMs = SystemClock.uptimeMillis()

        val canvas = try {
            s.lockHardwareCanvas()
        } catch (_: Exception) {
            try {
                s.lockCanvas(null)
            } catch (_: Exception) {
                return
            }
        }

        try {
            val bgColor = if (carContext.isDarkMode) Color.parseColor("#0B0E14") else Color.parseColor("#EEF0E8")
            canvas.drawColor(bgColor)

            val texView = container?.findEmbeddedTextureView()
            if (texView != null && texView.isAvailable && width > 0 && height > 0) {
                val bmp = bitmapBuffer?.takeIf { it.width == width && it.height == height }
                    ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                        bitmapBuffer?.recycle()
                        bitmapBuffer = it
                    }
                val copied = texView.getBitmap(bmp)
                canvas.drawBitmap(copied, 0f, 0f, null)
            } else {
                idleFallbackPaint.color = if (carContext.isDarkMode) Color.parseColor("#131A24") else Color.parseColor("#DCE3DC")
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), idleFallbackPaint)
            }
        } finally {
            try {
                s.unlockCanvasAndPost(canvas)
            } catch (_: Exception) {
            }
        }
    }
}
