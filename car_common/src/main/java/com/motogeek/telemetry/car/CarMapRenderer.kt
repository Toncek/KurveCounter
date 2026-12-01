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
 * Offscreen MapLibre MapView container using textureMode(true) and LAYER_TYPE_HARDWARE,
 * attached via WindowManager or a VirtualDisplay + Presentation so TextureView initializes
 * even when SYSTEM_ALERT_WINDOW overlay permission is not granted.
 */
class CarMapContainer(
    private val context: Context,
    widthPx: Int,
    heightPx: Int,
    dpi: Int = context.resources.displayMetrics.densityDpi.coerceAtLeast(160)
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val rootContainer: FrameLayout
    val mapView: MapView
    var mapLibreMap: MapLibreMap? = null
        private set
    private var attachedOverlay = false
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null

    private var surfaceWidthPx: Int = widthPx.coerceAtLeast(1)
    private var surfaceHeightPx: Int = heightPx.coerceAtLeast(1)
    private var lastRouteSignature: Int = 0
    private var lastAppliedDarkMode: Boolean? = null
    private var styleReloadInFlight = false
    private var followCamera = true
    private var panModeActive = false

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
        attachOffscreen(surfaceWidthPx, surfaceHeightPx, dpi)
        mapView.onCreate(null)
        mapView.onStart()
        mapView.onResume()
    }

    private fun attachOffscreen(widthPx: Int, heightPx: Int, dpi: Int) {
        if (attachedOverlay || presentation != null) return
        val w = widthPx.coerceAtLeast(1)
        val h = heightPx.coerceAtLeast(1)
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
                // Fall back to VirtualDisplay + Presentation below
            }
        }
        // Standard MapLibre Android Auto fallback: VirtualDisplay + Presentation attaches TextureView to a real window
        try {
            val vd = displayManager.createVirtualDisplay(
                "KurveCarMapDisplay",
                w,
                h,
                dpi.coerceAtLeast(160),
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

    fun resize(widthPx: Int, heightPx: Int, dpi: Int = context.resources.displayMetrics.densityDpi.coerceAtLeast(160)) {
        surfaceWidthPx = widthPx.coerceAtLeast(1)
        surfaceHeightPx = heightPx.coerceAtLeast(1)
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
            lastRouteSignature = 0
            lastPositionLat = Double.NaN
            lastPositionLon = Double.NaN
            onLoaded()
        }
    }

    fun setFollowCamera(follow: Boolean) {
        followCamera = follow
    }

    fun setPanMode(active: Boolean) {
        panModeActive = active
        if (active) {
            followCamera = false
        }
    }

    fun updateVisibleArea(rect: Rect) {
        if (surfaceWidthPx <= 1 || surfaceHeightPx <= 1) return
        val left = rect.left.coerceIn(0, surfaceWidthPx - 1)
        val top = rect.top.coerceIn(0, surfaceHeightPx - 1)
        val right = (surfaceWidthPx - rect.right).coerceIn(0, surfaceWidthPx - 1)
        val bottom = (surfaceHeightPx - rect.bottom).coerceIn(0, surfaceHeightPx - 1)
        if (left + right >= surfaceWidthPx || top + bottom >= surfaceHeightPx) return
        cameraPadding = intArrayOf(left, top, right, bottom)
        val map = mapLibreMap ?: return
        val current = map.cameraPosition
        val updated = CameraPosition.Builder(current)
            .padding(left.toDouble(), top.toDouble(), right.toDouble(), bottom.toDouble())
            .build()
        map.moveCamera(CameraUpdateFactory.newCameraPosition(updated))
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

        val cameraDeltaSignificant = forceCamera ||
            !lastCameraLat.isFinite() ||
            abs(safeLat - lastCameraLat) > 0.00002 ||
            abs(safeLon - lastCameraLon) > 0.00002 ||
            abs(safeBearing - lastCameraBearing) > 1.5 ||
            lastCameraNavigating != snapshot.isNavigating

        if ((followCamera && !panModeActive || forceCamera) && cameraDeltaSignificant) {
            lastCameraLat = safeLat
            lastCameraLon = safeLon
            lastCameraBearing = safeBearing
            lastCameraNavigating = snapshot.isNavigating

            val cam = CameraPosition.Builder()
                .target(LatLng(safeLat, safeLon))
                .zoom(map.cameraPosition.zoom.takeIf { it.isFinite() && it > 2.0 } ?: if (snapshot.isNavigating) 15.5 else 13.5)
                .bearing(safeBearing)
                .tilt(if (snapshot.isNavigating) 45.0 else 0.0)
                .padding(
                    cameraPadding[0].toDouble(),
                    cameraPadding[1].toDouble(),
                    cameraPadding[2].toDouble(),
                    cameraPadding[3].toDouble()
                )
                .build()
            // Instant camera placement (no driving animations per SA-1)
            map.moveCamera(CameraUpdateFactory.newCameraPosition(cam))
            changed = true
        }

        val sig = snapshot.routePoints.hashCode() * 31 + if (isDarkMode) 1 else 0
        if (sig != lastRouteSignature) {
            lastRouteSignature = sig
            val coordsJson = snapshot.routePoints
                .filter { it.latitude.isFinite() && it.longitude.isFinite() }
                .joinToString(",") { "[${it.longitude},${it.latitude}]" }
            val geoJson = if (snapshot.routePoints.size >= 2) {
                """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"LineString","coordinates":[$coordsJson]}}]}"""
            } else {
                """{"type":"FeatureCollection","features":[]}"""
            }
            val existing = style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE_ID)
            if (existing != null) {
                existing.setGeoJson(geoJson)
            } else {
                style.addSource(GeoJsonSource(ROUTE_SOURCE_ID, geoJson))
                style.addLayer(
                    LineLayer(ROUTE_LAYER_ID, ROUTE_SOURCE_ID).withProperties(
                        PropertyFactory.lineColor(if (isDarkMode) "#00E5FF" else "#FF6D00"),
                        PropertyFactory.lineWidth(6f),
                        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
                    )
                )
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

    fun findEmbeddedTextureView(): TextureView? = findTextureViewRecursive(mapView)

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

    companion object {
        private const val ROUTE_SOURCE_ID = "car-active-route-source"
        private const val ROUTE_LAYER_ID = "car-active-route-layer"
        private const val POSITION_SOURCE_ID = "car-vehicle-pos-source"
        private const val POSITION_HALO_LAYER_ID = "car-vehicle-pos-halo"
        private const val POSITION_CORE_LAYER_ID = "car-vehicle-pos-core"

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
 * Android Auto SurfaceCallback drawing exclusively the clean map & route onto the car Surface.
 * Binds to MapView.OnWillStartRenderingFrameListener & OnDidBecomeIdleListener and throttles
 * frame copying when the scene is idle (no wasteful 30 fps copies).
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

    private val idleFallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val drawRunnable = Runnable {
        drawScheduled = false
        drawFrameToSurface()
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        surface = surfaceContainer.surface
        width = surfaceContainer.width.coerceAtLeast(1)
        height = surfaceContainer.height.coerceAtLeast(1)
        val dpi = surfaceContainer.dpi.takeIf { it > 0 } ?: carContext.resources.displayMetrics.densityDpi

        if (container == null) {
            container = CarMapContainer(carContext, width, height, dpi).apply {
                mapView.addOnWillStartRenderingFrameListener(this@CarMapRenderer)
                mapView.addOnDidBecomeIdleListener(this@CarMapRenderer)
                initializeMap(carContext.isDarkMode) {
                    visibleArea?.let { updateVisibleArea(it) }
                    updateMapScene(CarNavigationBridge.navSnapshot.value, carContext.isDarkMode, forceCamera = true)
                    scheduleFrameDraw(force = true)
                }
            }
        } else {
            container?.resize(width, height, dpi)
            visibleArea?.let { container?.updateVisibleArea(it) }
        }
        scheduleFrameDraw(force = true)
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = visibleArea
        container?.updateVisibleArea(visibleArea)
        scheduleFrameDraw(force = true)
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        if (visibleArea == null) {
            container?.updateVisibleArea(stableArea)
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
        container?.setFollowCamera(false)
        map.scrollBy(-distanceX, -distanceY)
        scheduleFrameDraw(force = true)
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        if (!scaleFactor.isFinite() || scaleFactor <= 0f) return
        val map = container?.mapLibreMap ?: return
        val deltaZoom = kotlin.math.ln(scaleFactor.toDouble().coerceIn(0.1, 10.0)) / kotlin.math.ln(2.0)
        if (!deltaZoom.isFinite()) return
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
            container?.mapLibreMap?.moveCamera(CameraUpdateFactory.zoomBy(deltaZoom))
            scheduleFrameDraw(force = true)
        }
    }

    fun recenter() {
        mainHandler.post {
            container?.setPanMode(false)
            container?.setFollowCamera(true)
            container?.updateMapScene(CarNavigationBridge.navSnapshot.value, carContext.isDarkMode, forceCamera = true)
            scheduleFrameDraw(force = true)
        }
    }

    fun onDarkModeChanged(isDarkMode: Boolean) {
        mainHandler.post {
            val reloaded = container?.reloadStyleIfNeeded(isDarkMode) {
                container?.updateMapScene(CarNavigationBridge.navSnapshot.value, isDarkMode, forceCamera = true)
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
        // One final crisp copy when map settles, then stop all background copying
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
                // Clean placeholder map surface while TextureView initializes (no text overlays on surface per NF-1)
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
