package com.motogeek.telemetry.car

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.navigation.model.Destination
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.MapController
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.car.app.navigation.model.Trip
import androidx.car.app.notification.CarAppExtender
import androidx.car.app.validation.HostValidator
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import java.util.Locale

private fun localizedCarContext(base: Context, langCode: String): Context {
    val tag = when {
        langCode.equals("th", ignoreCase = true) -> "th"
        langCode.equals("sk", ignoreCase = true) -> "sk"
        else -> "en"
    }
    val locale = Locale.forLanguageTag(tag)
    val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
    return base.createConfigurationContext(config)
}

private fun resolveListContentLimit(carContext: CarContext, fallbackMax: Int = 6): Int {
    return try {
        val cm = carContext.getCarService(ConstraintManager::class.java)
        cm.getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST).coerceIn(1, fallbackMax)
    } catch (_: Exception) {
        fallbackMax
    }
}

class KurveCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return if (isDebuggable) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(R.array.kurve_car_hosts_allowlist)
                .build()
        }
    }

    override fun onCreateSession(): Session {
        return KurveCarSession()
    }
}

class KurveCarSession : Session() {
    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var renderer: CarMapRenderer
    private var mainScreen: CarMainNavigationScreen? = null
    private var navCollectorJob: Job? = null

    override fun onCreateScreen(intent: Intent): Screen {
        CarNavigationBridge.isCarSessionActive = true
        CarNavigationBridge.delegate?.onCarSessionStarted()

        renderer = CarMapRenderer(carContext)
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(renderer)

        val navManager = carContext.getCarService(NavigationManager::class.java)
        navManager.setNavigationManagerCallback(object : NavigationManagerCallback {
            override fun onStopNavigation() {
                sessionScope.launch { CarNavigationBridge.delegate?.stopNavigation() }
            }

            override fun onAutoDriveEnabled() {
                CarNavigationBridge.delegate?.toggleSimulationMode(true)
            }
        })

        val screen = CarMainNavigationScreen(carContext, renderer, navManager)
        mainScreen = screen

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                screen.onSessionDestroyed()
                CarNavigationBridge.isCarSessionActive = false
                CarNavigationBridge.delegate?.onCarSessionStopped()
                CarNavigationNotificationHelper.cancel(carContext)
                navCollectorJob?.cancel()
                sessionScope.cancel()
            }
        })

        handleVoiceOrNavIntent(intent)

        navCollectorJob = sessionScope.launch {
            CarNavigationBridge.navSnapshot.collect { snap ->
                renderer.updateScene(snap)
                screen.onNavSnapshotUpdated(snap)
            }
        }
        return screen
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleVoiceOrNavIntent(intent)
    }

    override fun onCarConfigurationChanged(newConfiguration: Configuration) {
        super.onCarConfigurationChanged(newConfiguration)
        renderer.onDarkModeChanged(carContext.isDarkMode)
        mainScreen?.onCarConfigurationChanged()
    }

    private fun handleVoiceOrNavIntent(intent: Intent) {
        val action = intent.action
        val isNavOrSearchIntent = action == CarContext.ACTION_NAVIGATE ||
            (action == Intent.ACTION_VIEW && intent.data?.scheme.equals("geo", ignoreCase = true)) ||
            action == Intent.ACTION_SEARCH
        if (!isNavOrSearchIntent) return

        val parsed = CarVoiceIntentParser.parseGeoOrQuery(
            dataString = intent.dataString,
            queryExtra = intent.getStringExtra("query")
        ) ?: return

        val locCtx = localizedCarContext(carContext, CarNavigationBridge.navSnapshot.value.languageCode)
        sessionScope.launch {
            if (parsed.latitude != null && parsed.longitude != null) {
                val destTitle = parsed.query.ifBlank { locCtx.getString(R.string.car_voice_destination) }
                CarNavigationBridge.delegate?.navigateToPoi(
                    CarPoiItem(
                        id = "voice_geo_${System.currentTimeMillis()}",
                        title = destTitle,
                        subtitle = locCtx.getString(R.string.car_voice_destination),
                        latitude = parsed.latitude,
                        longitude = parsed.longitude
                    )
                )
            } else if (parsed.query.isNotBlank()) {
                CarNavigationBridge.delegate?.handleVoiceDestinationQuery(parsed.query)
            }
        }
    }
}

class CarMainNavigationScreen(
    carContext: CarContext,
    private val renderer: CarMapRenderer,
    private val navigationManager: NavigationManager
) : Screen(carContext) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var latestSnapshot = CarNavigationBridge.navSnapshot.value
    private var lastTemplateSignature: CarTemplateSignature? = null
    private var navStartedSent = false

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
    }

    fun onSessionDestroyed() {
        if (navStartedSent) {
            try {
                navigationManager.navigationEnded()
            } catch (_: Exception) {
            }
            navStartedSent = false
        }
    }

    fun onCarConfigurationChanged() {
        lastTemplateSignature = null
        invalidate()
    }

    fun onNavSnapshotUpdated(snapshot: CarNavSnapshot) {
        latestSnapshot = snapshot
        if (snapshot.isNavigating) {
            if (!navStartedSent) {
                try {
                    navigationManager.navigationStarted()
                    navStartedSent = true
                } catch (_: Exception) {
                }
            }
            updateClusterTripAndNotification(snapshot)
        } else if (navStartedSent) {
            try {
                navigationManager.navigationEnded()
            } catch (_: Exception) {
            }
            navStartedSent = false
            CarNavigationNotificationHelper.cancel(carContext)
        }

        val sig = CarTemplateSignature.from(snapshot, carContext.isDarkMode)
        if (sig != lastTemplateSignature) {
            lastTemplateSignature = sig
            invalidate()
        }
    }

    private fun buildStep(snap: CarNavSnapshot, locCtx: Context, fallbackCueRes: Int): Step {
        val mapped = CarManeuverMapper.mapTurn(snap.turnType)
        val icon = CarIcon.Builder(
            IconCompat.createWithResource(carContext, mapped.iconResId)
        ).build()
        val maneuver = Maneuver.Builder(mapped.maneuverType)
            .setIcon(icon)
            .build()

        val stepBuilder = Step.Builder(snap.nextInstructionText.ifBlank { locCtx.getString(fallbackCueRes) })
            .setManeuver(maneuver)
            .setRoad(snap.currentRoad.ifBlank { snap.routeTitle })

        if (mapped.lanes.isNotEmpty()) {
            mapped.lanes.forEach { lane -> stepBuilder.addLane(lane) }
            stepBuilder.setLanesImage(icon)
        }
        return stepBuilder.build()
    }

    private fun updateClusterTripAndNotification(snap: CarNavSnapshot) {
        val locCtx = localizedCarContext(carContext, snap.languageCode)
        val step = buildStep(snap, locCtx, R.string.car_continue)
        val dist = CarDistanceFormatter.toCarDistance(snap.remainingDistanceMeters)
        val remSec = snap.remainingDurationSeconds.coerceAtLeast(1L)
        val eta = ZonedDateTime.now().plusSeconds(remSec)
        val estimate = TravelEstimate.Builder(dist, eta)
            .setRemainingTimeSeconds(remSec)
            .build()
        val dest = Destination.Builder()
            .setName(snap.routeTitle.ifBlank { locCtx.getString(R.string.car_destination) })
            .build()
        val stepEstimate = TravelEstimate.Builder(
            CarDistanceFormatter.toCarDistance(snap.distanceToNextManeuverMeters),
            eta
        ).build()
        val trip = Trip.Builder()
            .addDestination(dest, estimate)
            .addStep(step, stepEstimate)
            .setCurrentRoad(snap.currentRoad.ifBlank { snap.routeTitle })
            .build()

        try {
            navigationManager.updateTrip(trip)
        } catch (_: Exception) {
        }
        CarNavigationNotificationHelper.postOrUpdate(carContext, snap)
    }

    /**
     * Map action strip strictly uses icon-only actions per ACTIONS_CONSTRAINTS_MAP (no custom titles).
     */
    private fun buildMapActionStrip(): ActionStrip {
        val zoomInIcon = CarIcon.Builder(
            IconCompat.createWithResource(carContext, R.drawable.ic_car_zoom_in)
        ).build()
        val zoomOutIcon = CarIcon.Builder(
            IconCompat.createWithResource(carContext, R.drawable.ic_car_zoom_out)
        ).build()
        val recenterIcon = CarIcon.Builder(
            IconCompat.createWithResource(carContext, R.drawable.ic_car_recenter)
        ).build()

        return ActionStrip.Builder()
            .addAction(Action.PAN)
            .addAction(
                Action.Builder()
                    .setIcon(zoomInIcon)
                    .setOnClickListener { renderer.zoomBy(1.0) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(zoomOutIcon)
                    .setOnClickListener { renderer.zoomBy(-1.0) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(recenterIcon)
                    .setOnClickListener { renderer.recenter() }
                    .build()
            )
            .build()
    }

    override fun onGetTemplate(): Template {
        val snap = latestSnapshot
        val locCtx = localizedCarContext(carContext, snap.languageCode)

        val hasLocation = ContextCompat.checkSelfPermission(carContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(carContext, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        if (!hasLocation && !snap.isSimulationMode) {
            // Safe car-only prompt when location permission is missing (zero phone wakeups or dialogs)
            val header = Header.Builder()
                .setTitle(locCtx.getString(R.string.car_app_title))
                .build()
            return MessageTemplate.Builder(locCtx.getString(R.string.car_permission_needed))
                .setHeader(header)
                .addAction(
                    Action.Builder()
                        .setTitle(locCtx.getString(R.string.car_sim_mode))
                        .setOnClickListener {
                            CarNavigationBridge.delegate?.toggleSimulationMode(true)
                        }
                        .build()
                )
                .build()
        }

        if (snap.isNavigating) {
            val step = buildStep(snap, locCtx, R.string.car_follow_route)
            val routingInfo = RoutingInfo.Builder()
                .setCurrentStep(step, CarDistanceFormatter.toCarDistance(snap.distanceToNextManeuverMeters))
                .build()
            val remSec = snap.remainingDurationSeconds.coerceAtLeast(1L)
            val eta = ZonedDateTime.now().plusSeconds(remSec)
            val destEstimate = TravelEstimate.Builder(CarDistanceFormatter.toCarDistance(snap.remainingDistanceMeters), eta)
                .setRemainingTimeSeconds(remSec)
                .build()

            val actionStrip = ActionStrip.Builder()
                .addAction(
                    Action.Builder()
                        .setTitle(locCtx.getString(R.string.car_poi_short))
                        .setOnClickListener {
                            screenManager.push(CarPoiSearchScreen(carContext))
                        }
                        .build()
                )
                .addAction(
                    Action.Builder()
                        .setTitle(locCtx.getString(R.string.car_stop_nav))
                        .setOnClickListener {
                            scope.launch { CarNavigationBridge.delegate?.stopNavigation() }
                        }
                        .build()
                )
                .build()

            return NavigationTemplate.Builder()
                .setNavigationInfo(routingInfo)
                .setDestinationTravelEstimate(destEstimate)
                .setBackgroundColor(NAV_CARD_CONTRAST_COLOR)
                .setActionStrip(actionStrip)
                .setMapActionStrip(buildMapActionStrip())
                .setPanModeListener { isInPanMode -> renderer.setPanMode(isInPanMode) }
                .build()
        }

        // Idle state: Modern MapWithContentTemplate (replaces deprecated RoutePreview/PlaceListNavigationTemplate)
        val contentList = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle(locCtx.getString(R.string.car_saved_routes))
                    .addText(locCtx.getString(R.string.car_saved_routes_sub))
                    .setOnClickListener {
                        screenManager.push(CarSavedRoutesScreen(carContext))
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(locCtx.getString(R.string.car_poi_search))
                    .addText(locCtx.getString(R.string.car_poi_search_sub))
                    .setOnClickListener {
                        screenManager.push(CarPoiSearchScreen(carContext))
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(
                        if (snap.isSimulationMode) locCtx.getString(R.string.car_stop_sim_mode)
                        else locCtx.getString(R.string.car_sim_mode_review)
                    )
                    .setOnClickListener {
                        CarNavigationBridge.delegate?.toggleSimulationMode(!snap.isSimulationMode)
                    }
                    .build()
            )
            .build()

        val listTemplate = ListTemplate.Builder()
            .setHeader(Header.Builder().setTitle(locCtx.getString(R.string.car_app_title)).build())
            .setSingleList(contentList)
            .build()

        val mapController = MapController.Builder()
            .setMapActionStrip(buildMapActionStrip())
            .setPanModeListener { isInPanMode -> renderer.setPanMode(isInPanMode) }
            .build()

        return MapWithContentTemplate.Builder()
            .setMapController(mapController)
            .setContentTemplate(listTemplate)
            .build()
    }

    companion object {
        // High-contrast Day (#00695C) & Night (#004D40) routing card color passing WCAG contrast checks
        private val NAV_CARD_CONTRAST_COLOR: CarColor = CarColor.createCustom(
            0xFF00695C.toInt(),
            0xFF004D40.toInt()
        )
    }
}

class CarSavedRoutesScreen(carContext: CarContext) : Screen(carContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var routes: List<CarSavedRouteItem> = emptyList()
    private var loaded = false

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
        scope.launch {
            routes = CarNavigationBridge.delegate?.restoreOrRefreshRoutes().orEmpty()
            loaded = true
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val locCtx = localizedCarContext(carContext, CarNavigationBridge.navSnapshot.value.languageCode)
        val header = Header.Builder()
            .setTitle(locCtx.getString(R.string.car_saved_routes))
            .setStartHeaderAction(Action.BACK)
            .build()
        val listBuilder = ItemList.Builder()
        if (!loaded) {
            return ListTemplate.Builder()
                .setHeader(header)
                .setLoading(true)
                .build()
        }
        val maxItems = resolveListContentLimit(carContext, fallbackMax = 6)
        if (routes.isEmpty()) {
            listBuilder.setNoItemsMessage(locCtx.getString(R.string.car_no_saved_routes))
        } else {
            routes.take(maxItems).forEach { r ->
                val safeDistKm = r.distanceKm.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(r.title.ifBlank { locCtx.getString(R.string.car_saved_routes) })
                        .addText("${String.format(Locale.US, "%.1f", safeDistKm)} km • ${r.profileCode}")
                        .setOnClickListener {
                            scope.launch {
                                CarNavigationBridge.delegate?.startSavedRoute(r.routeId)
                                screenManager.popToRoot()
                            }
                        }
                        .build()
                )
            }
        }
        return ListTemplate.Builder()
            .setHeader(header)
            .setSingleList(listBuilder.build())
            .build()
    }
}

class CarPoiSearchScreen(carContext: CarContext) : Screen(carContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pois: List<CarPoiItem> = emptyList()
    private var loaded = false

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
        scope.launch {
            pois = CarNavigationBridge.delegate?.searchNearbyPois("fuel coffee viewpoint").orEmpty()
            loaded = true
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val locCtx = localizedCarContext(carContext, CarNavigationBridge.navSnapshot.value.languageCode)
        val header = Header.Builder()
            .setTitle(locCtx.getString(R.string.car_poi_search))
            .setStartHeaderAction(Action.BACK)
            .build()
        val listBuilder = ItemList.Builder()
        if (!loaded) {
            return ListTemplate.Builder()
                .setHeader(header)
                .setLoading(true)
                .build()
        }
        val maxItems = resolveListContentLimit(carContext, fallbackMax = 6)
        if (pois.isEmpty()) {
            listBuilder.setNoItemsMessage(locCtx.getString(R.string.car_no_poi))
        } else {
            pois.take(maxItems).forEach { poi ->
                val detourTxt = poi.detourKm
                    ?.takeIf { it.isFinite() && it >= 0.0 }
                    ?.let { " (+${String.format(Locale.US, "%.1f", it)} km)" }
                    .orEmpty()
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(poi.title.ifBlank { locCtx.getString(R.string.car_poi_short) })
                        .addText("${poi.subtitle}$detourTxt")
                        .setOnClickListener {
                            scope.launch {
                                CarNavigationBridge.delegate?.navigateToPoi(poi)
                                screenManager.popToRoot()
                            }
                        }
                        .build()
                )
            }
        }
        return ListTemplate.Builder()
            .setHeader(header)
            .setSingleList(listBuilder.build())
            .build()
    }
}

object CarNavigationNotificationHelper {
    private const val CHANNEL_ID = "kurve_car_nav_channel"
    private const val NOTIF_ID = 3001
    private const val MIN_UPDATE_INTERVAL_MS = 2000L

    @Volatile
    private var lastSignature: String? = null

    @Volatile
    private var lastPostedAtMs: Long = 0L

    @Volatile
    private var channelCreated: Boolean = false

    private fun ensureChannel(manager: NotificationManager, locCtx: Context) {
        if (channelCreated) return
        synchronized(this) {
            if (channelCreated) return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    locCtx.getString(R.string.car_nav_channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                )
                manager.createNotificationChannel(channel)
            }
            channelCreated = true
        }
    }

    fun postOrUpdate(context: Context, snap: CarNavSnapshot) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val locCtx = localizedCarContext(context, snap.languageCode)
        val title = snap.nextInstructionText.ifBlank { snap.routeTitle.ifBlank { locCtx.getString(R.string.car_app_title) } }
        val text = CarDistanceFormatter.formatNotificationSummary(snap.remainingDistanceMeters, snap.remainingDurationSeconds)
        val signature = "$title|$text|${snap.turnType}"
        val now = SystemClock.uptimeMillis()
        if (signature == lastSignature && (now - lastPostedAtMs) < MIN_UPDATE_INTERVAL_MS) {
            return
        }
        lastSignature = signature
        lastPostedAtMs = now

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureChannel(manager, locCtx)

        val mapped = CarManeuverMapper.mapTurn(snap.turnType)
        val extender = CarAppExtender.Builder()
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(mapped.iconResId)
            .setImportance(NotificationManagerCompat.IMPORTANCE_HIGH)
            .build()

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .setSmallIcon(R.drawable.ic_car_nav_notif)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .extend(extender)
            .build()

        manager.notify(NOTIF_ID, notification)
    }

    fun cancel(context: Context) {
        lastSignature = null
        lastPostedAtMs = 0L
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(NOTIF_ID)
    }
}
