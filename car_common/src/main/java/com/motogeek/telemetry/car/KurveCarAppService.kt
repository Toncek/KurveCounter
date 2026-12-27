package com.motogeek.telemetry.car

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.text.Spannable
import android.text.SpannableString
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Alert
import androidx.car.app.model.AlertCallback
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarText
import androidx.car.app.model.DistanceSpan
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.car.app.model.Toggle
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.navigation.model.Destination
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.MapController
import androidx.car.app.navigation.model.MapTemplate
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.PlaceListNavigationTemplate
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate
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
import kotlinx.coroutines.delay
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

private fun buildCarIcon(carContext: CarContext, resId: Int): CarIcon {
    return CarIcon.Builder(IconCompat.createWithResource(carContext, resId)).build()
}

private fun buildHeader(title: CharSequence, startHeaderAction: Action? = null): Header {
    return Header.Builder().apply {
        setTitle(title)
        if (startHeaderAction != null) {
            setStartHeaderAction(startHeaderAction)
        }
    }.build()
}

private fun ListTemplate.Builder.applyCompatHeader(
    carContext: CarContext,
    title: CharSequence,
    headerAction: Action? = null
): ListTemplate.Builder {
    if (carContext.carAppApiLevel >= 5) {
        setHeader(buildHeader(title, headerAction))
    } else {
        setTitle(title)
        if (headerAction != null) setHeaderAction(headerAction)
    }
    return this
}

private fun MessageTemplate.Builder.applyCompatHeader(
    carContext: CarContext,
    title: CharSequence,
    headerAction: Action? = null
): MessageTemplate.Builder {
    if (carContext.carAppApiLevel >= 5) {
        setHeader(buildHeader(title, headerAction))
    } else {
        setTitle(title)
        if (headerAction != null) setHeaderAction(headerAction)
    }
    return this
}

private fun RoutePreviewNavigationTemplate.Builder.applyCompatHeader(
    carContext: CarContext,
    title: CharSequence,
    headerAction: Action? = null
): RoutePreviewNavigationTemplate.Builder {
    if (carContext.carAppApiLevel >= 5) {
        setHeader(buildHeader(title, headerAction))
    } else {
        setTitle(title)
        if (headerAction != null) setHeaderAction(headerAction)
    }
    return this
}

private fun buildMapActionStrip(
    carContext: CarContext,
    renderer: CarMapRenderer,
    isNavigating: Boolean = false,
    onActionTriggered: (() -> Unit)? = null
): ActionStrip {
    val zoomInIcon = buildCarIcon(carContext, R.drawable.ic_car_zoom_in)
    val zoomOutIcon = buildCarIcon(carContext, R.drawable.ic_car_zoom_out)
    val useOverviewToggle = isNavigating && !renderer.isOverviewActive && renderer.isFollowingCamera
    val fourthIcon = buildCarIcon(
        carContext,
        if (useOverviewToggle) R.drawable.ic_car_overview else R.drawable.ic_car_recenter
    )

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
                .setIcon(fourthIcon)
                .setOnClickListener {
                    if (useOverviewToggle) {
                        renderer.toggleRouteOverview()
                    } else {
                        renderer.recenter()
                    }
                    onActionTriggered?.invoke()
                }
                .build()
        )
        .build()
}

private fun formatPoiSubtitle(poi: CarPoiItem): String {
    val detourTxt = poi.detourKm
        ?.takeIf { it.isFinite() && it >= 0.0 }
        ?.let { " (+${String.format(Locale.US, "%.1f", it)} km)" }
        .orEmpty()
    return "${poi.subtitle}$detourTxt".trim()
}

private fun pushPoiTargetScreen(
    screen: Screen,
    carContext: CarContext,
    renderer: CarMapRenderer,
    poi: CarPoiItem
) {
    if (CarNavigationBridge.navSnapshot.value.isNavigating) {
        screen.screenManager.push(CarActiveRouteStopChoiceScreen(carContext, renderer, poi))
    } else {
        screen.screenManager.push(CarRoutePreviewScreen(carContext, renderer, poi))
    }
}

class KurveCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return if (isDebuggable) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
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
        val scheme = intent.data?.scheme
        val isNavOrSearchIntent = action == CarContext.ACTION_NAVIGATE ||
            (action == Intent.ACTION_VIEW && (
                scheme.equals("geo", ignoreCase = true) ||
                    scheme.equals("google.navigation", ignoreCase = true)
                )) ||
            action == Intent.ACTION_SEARCH ||
            action == SEARCH_ACTION_GMS
        if (!isNavOrSearchIntent) return

        val queryExtra = intent.getStringExtra(SearchManager.QUERY)
            ?: intent.getStringExtra("query")
            ?: intent.getStringExtra(Intent.EXTRA_TEXT)
        val parsed = CarVoiceIntentParser.parseGeoOrQuery(
            dataString = intent.dataString,
            queryExtra = queryExtra
        )
        if (parsed == null) {
            if (action == Intent.ACTION_SEARCH || action == SEARCH_ACTION_GMS) {
                val screen = mainScreen
                if (screen != null && screen.screenManager.top !is CarSearchScreen) {
                    screen.screenManager.push(CarSearchScreen(carContext, renderer))
                }
            }
            return
        }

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

    companion object {
        private const val SEARCH_ACTION_GMS = "com.google.android.gms.actions.SEARCH_ACTION"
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
    private var lastClusterUpdateAtMs: Long = 0L
    private var navStartedSent = false

    private var offRouteAlertShowing = false
    private var lastLowFuelAlertText: String? = null
    private var lastSharpCurveAlertText: String? = null

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
    }

    fun onSessionDestroyed() {
        dismissAlertSafe(ALERT_ID_OFF_ROUTE)
        dismissAlertSafe(ALERT_ID_LOW_FUEL)
        dismissAlertSafe(ALERT_ID_SHARP_CURVE)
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
        val sig = CarTemplateSignature.from(snapshot, carContext.isDarkMode)
        val sigChanged = sig != lastTemplateSignature

        if (snapshot.isNavigating) {
            if (!navStartedSent) {
                try {
                    navigationManager.navigationStarted()
                    navStartedSent = true
                } catch (_: Exception) {
                }
            }
            val nowMs = SystemClock.uptimeMillis()
            if (sigChanged || (nowMs - lastClusterUpdateAtMs) >= CLUSTER_UPDATE_INTERVAL_MS) {
                lastClusterUpdateAtMs = nowMs
                updateClusterTripAndNotification(snapshot)
            }
            syncAlerts(snapshot)
        } else {
            if (navStartedSent) {
                try {
                    navigationManager.navigationEnded()
                } catch (_: Exception) {
                }
                navStartedSent = false
                lastClusterUpdateAtMs = 0L
                CarNavigationNotificationHelper.cancel(carContext)
            }
            clearAllAlerts()
        }

        if (sigChanged) {
            lastTemplateSignature = sig
            invalidate()
        }
    }

    private fun clearAllAlerts() {
        if (offRouteAlertShowing) {
            dismissAlertSafe(ALERT_ID_OFF_ROUTE)
            offRouteAlertShowing = false
        }
        if (lastLowFuelAlertText != null) {
            dismissAlertSafe(ALERT_ID_LOW_FUEL)
            lastLowFuelAlertText = null
        }
        if (lastSharpCurveAlertText != null) {
            dismissAlertSafe(ALERT_ID_SHARP_CURVE)
            lastSharpCurveAlertText = null
        }
    }

    private fun syncAlerts(snap: CarNavSnapshot) {
        if (carContext.carAppApiLevel < 5) return
        val locCtx = localizedCarContext(carContext, snap.languageCode)

        val wantsOffRoute = snap.showOffRouteOptions || snap.isOffRoute
        if (wantsOffRoute && !offRouteAlertShowing) {
            offRouteAlertShowing = true
            val alert = Alert.Builder(
                ALERT_ID_OFF_ROUTE,
                CarText.create(locCtx.getString(R.string.car_off_route_title)),
                ALERT_DURATION_MS
            )
                .setSubtitle(CarText.create(locCtx.getString(R.string.car_off_route_subtitle)))
                .setIcon(buildCarIcon(carContext, R.drawable.ic_car_warning))
                .addAction(
                    Action.Builder()
                        .setTitle(locCtx.getString(R.string.car_recalculate))
                        .setOnClickListener {
                            CarNavigationBridge.delegate?.triggerOffRouteAction("RECALCULATE")
                            dismissAlertSafe(ALERT_ID_OFF_ROUTE)
                        }
                        .build()
                )
                .addAction(
                    Action.Builder()
                        .setTitle(locCtx.getString(R.string.car_rejoin_route))
                        .setOnClickListener {
                            CarNavigationBridge.delegate?.triggerOffRouteAction("REJOIN")
                            dismissAlertSafe(ALERT_ID_OFF_ROUTE)
                        }
                        .build()
                )
                .setCallback(object : AlertCallback {
                    override fun onCancel(reason: Int) {
                        offRouteAlertShowing = false
                    }

                    override fun onDismiss() {
                        offRouteAlertShowing = false
                    }
                })
                .build()
            showAlertSafe(alert)
        } else if (!wantsOffRoute && offRouteAlertShowing) {
            offRouteAlertShowing = false
            dismissAlertSafe(ALERT_ID_OFF_ROUTE)
        }

        val fuelText = snap.lowFuelAlertText?.takeIf { it.isNotBlank() }
        if (fuelText != null && fuelText != lastLowFuelAlertText) {
            lastLowFuelAlertText = fuelText
            val alert = Alert.Builder(
                ALERT_ID_LOW_FUEL,
                CarText.create(locCtx.getString(R.string.car_low_fuel_title)),
                ALERT_DURATION_MS
            )
                .setSubtitle(CarText.create(fuelText))
                .setIcon(buildCarIcon(carContext, R.drawable.ic_car_fuel))
                .addAction(
                    Action.Builder()
                        .setTitle(locCtx.getString(R.string.car_find_fuel))
                        .setOnClickListener {
                            dismissAlertSafe(ALERT_ID_LOW_FUEL)
                            screenManager.push(
                                CarPoiResultsScreen(
                                    carContext = carContext,
                                    renderer = renderer,
                                    categoryCode = "FUEL",
                                    categoryTitle = locCtx.getString(R.string.car_cat_fuel)
                                )
                            )
                        }
                        .build()
                )
                .setCallback(object : AlertCallback {
                    override fun onCancel(reason: Int) {
                        lastLowFuelAlertText = null
                    }

                    override fun onDismiss() {
                        lastLowFuelAlertText = null
                    }
                })
                .build()
            showAlertSafe(alert)
        } else if (fuelText == null && lastLowFuelAlertText != null) {
            lastLowFuelAlertText = null
            dismissAlertSafe(ALERT_ID_LOW_FUEL)
        }

        val curveText = snap.sharpCurveAlertText?.takeIf { it.isNotBlank() }
        if (curveText != null && curveText != lastSharpCurveAlertText && !wantsOffRoute && fuelText == null) {
            lastSharpCurveAlertText = curveText
            val alert = Alert.Builder(
                ALERT_ID_SHARP_CURVE,
                CarText.create(locCtx.getString(R.string.car_sharp_curve_title)),
                CURVE_ALERT_DURATION_MS
            )
                .setSubtitle(CarText.create(curveText))
                .setIcon(buildCarIcon(carContext, R.drawable.ic_car_warning))
                .setCallback(object : AlertCallback {
                    override fun onCancel(reason: Int) {
                        lastSharpCurveAlertText = null
                    }

                    override fun onDismiss() {
                        lastSharpCurveAlertText = null
                    }
                })
                .build()
            showAlertSafe(alert)
        } else if (curveText == null && lastSharpCurveAlertText != null) {
            lastSharpCurveAlertText = null
            dismissAlertSafe(ALERT_ID_SHARP_CURVE)
        }
    }

    private fun showAlertSafe(alert: Alert) {
        if (carContext.carAppApiLevel < 5) return
        try {
            carContext.getCarService(AppManager::class.java).showAlert(alert)
        } catch (_: Exception) {
        }
    }

    private fun dismissAlertSafe(alertId: Int) {
        if (carContext.carAppApiLevel < 5) return
        try {
            carContext.getCarService(AppManager::class.java).dismissAlert(alertId)
        } catch (_: Exception) {
        }
    }

    private fun buildManeuverStep(
        cue: CharSequence,
        turnType: String,
        road: String? = null,
        includeLanes: Boolean = false
    ): Step {
        val mapped = CarManeuverMapper.mapTurn(turnType)
        val icon = buildCarIcon(carContext, mapped.iconResId)
        val maneuver = Maneuver.Builder(mapped.maneuverType)
            .setIcon(icon)
            .build()

        val stepBuilder = Step.Builder(cue).setManeuver(maneuver)
        if (!road.isNullOrBlank()) {
            stepBuilder.setRoad(road)
        }
        if (includeLanes && mapped.lanes.isNotEmpty()) {
            mapped.lanes.forEach { lane -> stepBuilder.addLane(lane) }
            stepBuilder.setLanesImage(icon)
        }
        return stepBuilder.build()
    }

    private fun buildStep(snap: CarNavSnapshot, locCtx: Context, fallbackCueRes: Int): Step {
        return buildManeuverStep(
            cue = snap.nextInstructionText.ifBlank { locCtx.getString(fallbackCueRes) },
            turnType = snap.turnType,
            road = snap.currentRoad.ifBlank { snap.routeTitle },
            includeLanes = true
        )
    }

    private fun buildNextStep(snap: CarNavSnapshot, locCtx: Context): Step {
        return buildManeuverStep(
            cue = snap.nextStepInstructionText.ifBlank { locCtx.getString(R.string.car_continue) },
            turnType = snap.nextStepTurnType,
            includeLanes = false
        )
    }

    private fun updateClusterTripAndNotification(snap: CarNavSnapshot) {
        val locCtx = localizedCarContext(carContext, snap.languageCode)
        val step = buildStep(snap, locCtx, R.string.car_continue)
        val dist = CarDistanceFormatter.toCarDistance(snap.effectiveRemainingDistanceMeters())
        val remSec = snap.effectiveRemainingDurationSeconds().coerceAtLeast(1L)
        val eta = ZonedDateTime.now().plusSeconds(remSec)
        val estimate = TravelEstimate.Builder(dist, eta)
            .setRemainingTimeSeconds(remSec)
            .build()
        val destName = if (snap.hasIntermediateWaypoint) {
            snap.nextWaypointName.ifBlank { snap.routeTitle.ifBlank { locCtx.getString(R.string.car_destination) } }
        } else {
            snap.routeTitle.ifBlank { locCtx.getString(R.string.car_destination) }
        }
        val dest = Destination.Builder()
            .setName(destName)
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

    override fun onGetTemplate(): Template {
        val snap = latestSnapshot
        val locCtx = localizedCarContext(carContext, snap.languageCode)

        val hasLocation = ContextCompat.checkSelfPermission(carContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(carContext, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        if (!hasLocation && !snap.isSimulationMode) {
            return MessageTemplate.Builder(locCtx.getString(R.string.car_permission_needed))
                .applyCompatHeader(carContext, locCtx.getString(R.string.car_app_title), Action.APP_ICON)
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
            return buildActiveNavigationTemplate(snap, locCtx)
        }
        return buildIdleHomeTemplate(locCtx)
    }

    private fun buildActiveNavigationTemplate(snap: CarNavSnapshot, locCtx: Context): Template {
        val routingInfo = if (snap.isRecalculating) {
            RoutingInfo.Builder()
                .setLoading(true)
                .build()
        } else {
            val step = buildStep(snap, locCtx, R.string.car_follow_route)
            val routingBuilder = RoutingInfo.Builder()
                .setCurrentStep(step, CarDistanceFormatter.toCarDistance(snap.distanceToNextManeuverMeters))
            if (snap.nextStepInstructionText.isNotBlank()) {
                routingBuilder.setNextStep(buildNextStep(snap, locCtx))
            }
            routingBuilder.build()
        }

        val remSec = snap.effectiveRemainingDurationSeconds().coerceAtLeast(1L)
        val eta = ZonedDateTime.now().plusSeconds(remSec)
        val timeColor = if (snap.isOffRoute || snap.showOffRouteOptions || snap.isRecalculating || !snap.lowFuelAlertText.isNullOrBlank()) {
            CarColor.YELLOW
        } else {
            CarColor.GREEN
        }
        val destEstimate = TravelEstimate.Builder(CarDistanceFormatter.toCarDistance(snap.effectiveRemainingDistanceMeters()), eta)
            .setRemainingTimeSeconds(remSec)
            .setRemainingTimeColor(timeColor)
            .build()

        val muteIconRes = if (snap.isVoiceMuted) R.drawable.ic_car_volume_off else R.drawable.ic_car_volume_on
        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(buildCarIcon(carContext, R.drawable.ic_car_search))
                    .setOnClickListener {
                        screenManager.push(CarSearchScreen(carContext, renderer))
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(buildCarIcon(carContext, muteIconRes))
                    .setOnClickListener {
                        val newMuted = CarNavigationBridge.delegate?.toggleVoiceMuted() ?: !latestSnapshot.isVoiceMuted
                        latestSnapshot = latestSnapshot.copy(isVoiceMuted = newMuted)
                        invalidate()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(buildCarIcon(carContext, R.drawable.ic_car_steps))
                    .setOnClickListener {
                        screenManager.push(CarRouteStepsScreen(carContext, renderer))
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(buildCarIcon(carContext, R.drawable.ic_car_stop))
                    .setTitle(locCtx.getString(R.string.car_stop_nav))
                    .setOnClickListener {
                        scope.launch { CarNavigationBridge.delegate?.stopNavigation() }
                    }
                    .build()
            )
            .build()

        val navBuilder = NavigationTemplate.Builder()
            .setNavigationInfo(routingInfo)
            .setDestinationTravelEstimate(destEstimate)
            .setBackgroundColor(NAV_CARD_CONTRAST_COLOR)
            .setActionStrip(actionStrip)

        if (carContext.carAppApiLevel >= 2) {
            navBuilder.setMapActionStrip(
                buildMapActionStrip(carContext, renderer, isNavigating = true) { invalidate() }
            )
            navBuilder.setPanModeListener { isInPanMode -> renderer.setPanMode(isInPanMode) }
        }
        return navBuilder.build()
    }

    private fun buildIdleHomeTemplate(locCtx: Context): Template {
        val menuRows = listOf(
            Row.Builder()
                .setTitle(locCtx.getString(R.string.car_search_destination))
                .addText(locCtx.getString(R.string.car_search_destination_sub))
                .setImage(buildCarIcon(carContext, R.drawable.ic_car_search), Row.IMAGE_TYPE_SMALL)
                .setBrowsable(true)
                .setOnClickListener { screenManager.push(CarSearchScreen(carContext, renderer)) }
                .build(),
            Row.Builder()
                .setTitle(locCtx.getString(R.string.car_saved_routes))
                .addText(locCtx.getString(R.string.car_saved_routes_sub))
                .setImage(buildCarIcon(carContext, R.drawable.ic_car_routes), Row.IMAGE_TYPE_SMALL)
                .setBrowsable(true)
                .setOnClickListener { screenManager.push(CarSavedRoutesScreen(carContext)) }
                .build(),
            Row.Builder()
                .setTitle(locCtx.getString(R.string.car_poi_search))
                .addText(locCtx.getString(R.string.car_poi_search_sub))
                .setImage(buildCarIcon(carContext, R.drawable.ic_car_fuel), Row.IMAGE_TYPE_SMALL)
                .setBrowsable(true)
                .setOnClickListener { screenManager.push(CarPoiCategoriesScreen(carContext, renderer)) }
                .build(),
            Row.Builder()
                .setTitle(locCtx.getString(R.string.car_favorites))
                .addText(locCtx.getString(R.string.car_favorites_sub))
                .setImage(buildCarIcon(carContext, R.drawable.ic_car_favorites), Row.IMAGE_TYPE_SMALL)
                .setBrowsable(true)
                .setOnClickListener { screenManager.push(CarSavedPlacesScreen(carContext, renderer)) }
                .build(),
            Row.Builder()
                .setTitle(locCtx.getString(R.string.car_nav_options))
                .addText(locCtx.getString(R.string.car_nav_options_sub))
                .setImage(buildCarIcon(carContext, R.drawable.ic_car_settings), Row.IMAGE_TYPE_SMALL)
                .setBrowsable(true)
                .setOnClickListener { screenManager.push(CarNavigationOptionsScreen(carContext)) }
                .build()
        )

        val maxItems = resolveListContentLimit(carContext, 6)
        val contentList = ItemList.Builder().apply {
            menuRows.take(maxItems).forEach { addItem(it) }
        }.build()

        val apiLevel = carContext.carAppApiLevel
        val title = locCtx.getString(R.string.car_app_title)

        return when {
            apiLevel >= 7 -> {
                val listTemplate = ListTemplate.Builder()
                    .setHeader(buildHeader(title))
                    .setSingleList(contentList)
                    .build()
                val mapController = MapController.Builder()
                    .setMapActionStrip(buildMapActionStrip(carContext, renderer))
                    .setPanModeListener { isInPanMode -> renderer.setPanMode(isInPanMode) }
                    .build()
                MapWithContentTemplate.Builder()
                    .setMapController(mapController)
                    .setContentTemplate(listTemplate)
                    .build()
            }
            apiLevel in 5..6 -> {
                val mapController = MapController.Builder()
                    .setMapActionStrip(buildMapActionStrip(carContext, renderer))
                    .setPanModeListener { isInPanMode -> renderer.setPanMode(isInPanMode) }
                    .build()
                MapTemplate.Builder()
                    .setHeader(buildHeader(title))
                    .setItemList(contentList)
                    .setMapController(mapController)
                    .build()
            }
            else -> {
                val builder = PlaceListNavigationTemplate.Builder()
                    .setTitle(title)
                    .setHeaderAction(Action.APP_ICON)
                    .setItemList(contentList)
                if (apiLevel >= 2) {
                    builder.setMapActionStrip(buildMapActionStrip(carContext, renderer))
                    builder.setPanModeListener { isInPanMode -> renderer.setPanMode(isInPanMode) }
                }
                builder.build()
            }
        }
    }

    companion object {
        private const val CLUSTER_UPDATE_INTERVAL_MS = 1000L
        private const val ALERT_ID_OFF_ROUTE = 101
        private const val ALERT_ID_LOW_FUEL = 102
        private const val ALERT_ID_SHARP_CURVE = 103
        private const val ALERT_DURATION_MS = 10_000L
        private const val CURVE_ALERT_DURATION_MS = 5_000L

        private val NAV_CARD_CONTRAST_COLOR: CarColor = CarColor.createCustom(
            0xFF00695C.toInt(),
            0xFF004D40.toInt()
        )
    }
}

class CarSearchScreen(
    carContext: CarContext,
    private val renderer: CarMapRenderer
) : Screen(carContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var searchJob: Job? = null
    private var currentQuery: String = ""
    private var isLoading: Boolean = false
    private var results: List<CarPoiItem> = emptyList()

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
    }

    private fun runSearch(query: String, debounceMs: Long) {
        searchJob?.cancel()
        val trimmed = query.trim()
        currentQuery = trimmed
        if (trimmed.isEmpty()) {
            isLoading = false
            results = emptyList()
            invalidate()
            return
        }
        if (debounceMs > 0L && trimmed.length < 2) {
            return
        }
        searchJob = scope.launch {
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            isLoading = true
            invalidate()
            results = CarNavigationBridge.delegate?.searchPlaces(trimmed).orEmpty()
            isLoading = false
            invalidate()
        }
    }

    private fun recordRecentQuery(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        synchronized(recentQueries) {
            recentQueries.removeAll { it.equals(trimmed, ignoreCase = true) }
            recentQueries.add(0, trimmed)
            while (recentQueries.size > MAX_RECENT_QUERIES) {
                recentQueries.removeAt(recentQueries.lastIndex)
            }
        }
    }

    override fun onGetTemplate(): Template {
        val locCtx = localizedCarContext(carContext, CarNavigationBridge.navSnapshot.value.languageCode)
        val callback = object : SearchTemplate.SearchCallback {
            override fun onSearchTextChanged(searchText: String) {
                runSearch(searchText, SEARCH_DEBOUNCE_MS)
            }

            override fun onSearchSubmitted(searchText: String) {
                recordRecentQuery(searchText)
                runSearch(searchText, 0L)
            }
        }

        val builder = SearchTemplate.Builder(callback)
            .setHeaderAction(Action.BACK)
            .setSearchHint(locCtx.getString(R.string.car_search_hint))
            .setShowKeyboardByDefault(true)
            .setLoading(isLoading)

        if (!isLoading) {
            val maxItems = resolveListContentLimit(carContext, 6)
            val listBuilder = ItemList.Builder()
            if (currentQuery.isBlank()) {
                val recentSnapshot = synchronized(recentQueries) { recentQueries.toList() }
                if (recentSnapshot.isEmpty()) {
                    listBuilder.setNoItemsMessage(locCtx.getString(R.string.car_search_prompt))
                } else {
                    recentSnapshot.take(maxItems).forEach { q ->
                        listBuilder.addItem(
                            Row.Builder()
                                .setTitle(q)
                                .addText(locCtx.getString(R.string.car_recent_prefix))
                                .setImage(buildCarIcon(carContext, R.drawable.ic_car_search), Row.IMAGE_TYPE_SMALL)
                                .setOnClickListener {
                                    recordRecentQuery(q)
                                    runSearch(q, 0L)
                                }
                                .build()
                        )
                    }
                }
            } else if (results.isEmpty()) {
                listBuilder.setNoItemsMessage(locCtx.getString(R.string.car_search_no_results))
            } else {
                results.take(maxItems).forEach { poi ->
                    listBuilder.addItem(
                        Row.Builder()
                            .setTitle(poi.title.ifBlank { locCtx.getString(R.string.car_poi_short) })
                            .addText(formatPoiSubtitle(poi))
                            .setOnClickListener {
                                recordRecentQuery(currentQuery)
                                pushPoiTargetScreen(this, carContext, renderer, poi)
                            }
                            .build()
                    )
                }
            }
            builder.setItemList(listBuilder.build())
        }

        return builder.build()
    }

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 350L
        private const val MAX_RECENT_QUERIES = 6
        private val recentQueries = mutableListOf<String>()
    }
}

class CarPoiCategoriesScreen(
    carContext: CarContext,
    private val renderer: CarMapRenderer
) : Screen(carContext) {

    private data class PoiCategorySpec(
        val code: String,
        val titleRes: Int,
        val iconRes: Int
    )

    override fun onGetTemplate(): Template {
        val locCtx = localizedCarContext(carContext, CarNavigationBridge.navSnapshot.value.languageCode)
        val categories = listOf(
            PoiCategorySpec("FUEL", R.string.car_cat_fuel, R.drawable.ic_car_fuel),
            PoiCategorySpec("COFFEE", R.string.car_cat_coffee, R.drawable.ic_car_coffee),
            PoiCategorySpec("FOOD", R.string.car_cat_food, R.drawable.ic_car_food),
            PoiCategorySpec("PARKING", R.string.car_cat_parking, R.drawable.ic_car_parking),
            PoiCategorySpec("VIEWPOINT", R.string.car_cat_viewpoint, R.drawable.ic_car_viewpoint),
            PoiCategorySpec("SIGHTS", R.string.car_cat_sights, R.drawable.ic_car_sights),
            PoiCategorySpec("HOTEL", R.string.car_cat_hotel, R.drawable.ic_car_hotel),
            PoiCategorySpec("SHOP", R.string.car_cat_shop, R.drawable.ic_car_shop),
            PoiCategorySpec("MEDICAL", R.string.car_cat_medical, R.drawable.ic_car_medical)
        )

        val maxItems = resolveListContentLimit(carContext, fallbackMax = categories.size)
        val listBuilder = ItemList.Builder()
        categories.take(maxItems).forEach { cat ->
            val title = locCtx.getString(cat.titleRes)
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(title)
                    .setImage(buildCarIcon(carContext, cat.iconRes), Row.IMAGE_TYPE_SMALL)
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(CarPoiResultsScreen(carContext, renderer, cat.code, title))
                    }
                    .build()
            )
        }

        return ListTemplate.Builder()
            .applyCompatHeader(carContext, locCtx.getString(R.string.car_poi_search), Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}

class CarPoiResultsScreen(
    carContext: CarContext,
    private val renderer: CarMapRenderer,
    private val categoryCode: String,
    private val categoryTitle: String
) : Screen(carContext) {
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
            pois = CarNavigationBridge.delegate?.searchPoisByCategory(categoryCode).orEmpty()
            loaded = true
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val locCtx = localizedCarContext(carContext, CarNavigationBridge.navSnapshot.value.languageCode)
        val builder = ListTemplate.Builder()
            .applyCompatHeader(carContext, categoryTitle, Action.BACK)
        if (!loaded) {
            return builder.setLoading(true).build()
        }

        val listBuilder = ItemList.Builder()
        val maxItems = resolveListContentLimit(carContext, fallbackMax = 6)
        if (pois.isEmpty()) {
            listBuilder.setNoItemsMessage(locCtx.getString(R.string.car_no_poi))
        } else {
            pois.take(maxItems).forEach { poi ->
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(poi.title.ifBlank { locCtx.getString(R.string.car_poi_short) })
                        .addText(formatPoiSubtitle(poi))
                        .setOnClickListener {
                            pushPoiTargetScreen(this, carContext, renderer, poi)
                        }
                        .build()
                )
            }
        }
        return builder.setSingleList(listBuilder.build()).build()
    }
}

class CarSavedPlacesScreen(
    carContext: CarContext,
    private val renderer: CarMapRenderer
) : Screen(carContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var places: List<CarPoiItem> = emptyList()
    private var loaded = false

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
        scope.launch {
            places = CarNavigationBridge.delegate?.getSavedPlaces().orEmpty()
            loaded = true
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val locCtx = localizedCarContext(carContext, CarNavigationBridge.navSnapshot.value.languageCode)
        val builder = ListTemplate.Builder()
            .applyCompatHeader(carContext, locCtx.getString(R.string.car_favorites), Action.BACK)
        if (!loaded) {
            return builder.setLoading(true).build()
        }

        val listBuilder = ItemList.Builder()
        val maxItems = resolveListContentLimit(carContext, fallbackMax = 6)
        if (places.isEmpty()) {
            listBuilder.setNoItemsMessage(locCtx.getString(R.string.car_no_favorites))
        } else {
            places.take(maxItems).forEach { poi ->
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(poi.title.ifBlank { locCtx.getString(R.string.car_favorites) })
                        .addText(formatPoiSubtitle(poi))
                        .setImage(buildCarIcon(carContext, R.drawable.ic_car_favorites), Row.IMAGE_TYPE_SMALL)
                        .setOnClickListener {
                            pushPoiTargetScreen(this, carContext, renderer, poi)
                        }
                        .build()
                )
            }
        }
        return builder.setSingleList(listBuilder.build()).build()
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
        val builder = ListTemplate.Builder()
            .applyCompatHeader(carContext, locCtx.getString(R.string.car_saved_routes), Action.BACK)
        if (!loaded) {
            return builder.setLoading(true).build()
        }

        val listBuilder = ItemList.Builder()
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
        return builder.setSingleList(listBuilder.build()).build()
    }
}

class CarRoutePreviewScreen(
    carContext: CarContext,
    private val renderer: CarMapRenderer,
    private val poi: CarPoiItem
) : Screen(carContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var options: List<CarRouteOptionItem> = emptyList()
    private var selectedIndex: Int = 0
    private var loaded = false

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                renderer.clearPreviewRoute()
                scope.cancel()
            }
        })
        loadPreviewOptions()
    }

    private fun loadPreviewOptions() {
        loaded = false
        invalidate()
        scope.launch {
            options = CarNavigationBridge.delegate?.previewRoutesToPoi(poi).orEmpty()
            selectedIndex = 0
            loaded = true
            options.firstOrNull()?.let { first ->
                renderer.showPreviewRoute(first.points)
            }
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val locCtx = localizedCarContext(carContext, CarNavigationBridge.navSnapshot.value.languageCode)
        val title = poi.title.ifBlank { locCtx.getString(R.string.car_route_preview) }
        val builder = RoutePreviewNavigationTemplate.Builder()
            .applyCompatHeader(carContext, title, Action.BACK)

        if (carContext.carAppApiLevel >= 2) {
            builder.setMapActionStrip(buildMapActionStrip(carContext, renderer))
            builder.setPanModeListener { isInPanMode -> renderer.setPanMode(isInPanMode) }
        }

        if (!loaded) {
            return builder.setLoading(true).build()
        }

        val maxItems = resolveListContentLimit(carContext, fallbackMax = 4)
        val displayedOptions = options.take(maxItems)
        val listBuilder = ItemList.Builder()

        if (displayedOptions.isEmpty()) {
            listBuilder.setNoItemsMessage(locCtx.getString(R.string.car_route_calc_failed))
        } else {
            val safeIndex = selectedIndex.coerceIn(0, displayedOptions.lastIndex)
            listBuilder.setSelectedIndex(safeIndex)
            listBuilder.setOnSelectedListener { index ->
                if (index in displayedOptions.indices) {
                    selectedIndex = index
                    renderer.showPreviewRoute(displayedOptions[index].points)
                }
            }
            displayedOptions.forEach { opt ->
                val durStr = CarDistanceFormatter.formatDurationShort(opt.durationSeconds)
                val profilePart = if (opt.profileLabel.isNotBlank()) " • ${opt.profileLabel}" else ""
                val text = SpannableString("  • $durStr$profilePart").apply {
                    setSpan(
                        DistanceSpan.create(CarDistanceFormatter.toCarDistance(opt.distanceMeters)),
                        0,
                        1,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(opt.title.ifBlank { opt.profileLabel })
                        .addText(text)
                        .build()
                )
            }
        }

        val navigateAction = Action.Builder()
            .setTitle(locCtx.getString(R.string.car_start_navigation))
            .setOnClickListener {
                scope.launch {
                    val chosen = displayedOptions.getOrNull(selectedIndex)
                    val started = if (chosen != null) {
                        CarNavigationBridge.delegate?.startPreviewOption(chosen.optionId) ?: false
                    } else {
                        false
                    }
                    if (!started) {
                        CarNavigationBridge.delegate?.navigateToPoi(poi)
                    }
                    screenManager.popToRoot()
                }
            }
            .build()

        return builder
            .setNavigateAction(navigateAction)
            .setItemList(listBuilder.build())
            .build()
    }
}

class CarActiveRouteStopChoiceScreen(
    carContext: CarContext,
    private val renderer: CarMapRenderer,
    private val poi: CarPoiItem
) : Screen(carContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
    }

    override fun onGetTemplate(): Template {
        val locCtx = localizedCarContext(carContext, CarNavigationBridge.navSnapshot.value.languageCode)
        val detail = formatPoiSubtitle(poi)
        val messageText = if (detail.isNotBlank()) "${poi.title}\n$detail" else poi.title

        return MessageTemplate.Builder(messageText.ifBlank { locCtx.getString(R.string.car_destination) })
            .applyCompatHeader(carContext, locCtx.getString(R.string.car_add_stop_title), Action.BACK)
            .setIcon(buildCarIcon(carContext, R.drawable.ic_car_destination))
            .addAction(
                Action.Builder()
                    .setTitle(locCtx.getString(R.string.car_add_stop_action))
                    .setFlags(Action.FLAG_PRIMARY)
                    .setOnClickListener {
                        scope.launch {
                            val added = CarNavigationBridge.delegate?.addStopToActiveRoute(poi) ?: false
                            if (added) {
                                CarToast.makeText(
                                    carContext,
                                    locCtx.getString(R.string.car_stop_added_toast),
                                    CarToast.LENGTH_SHORT
                                ).show()
                            }
                            screenManager.popToRoot()
                        }
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(locCtx.getString(R.string.car_replace_route_action))
                    .setOnClickListener {
                        screenManager.push(CarRoutePreviewScreen(carContext, renderer, poi))
                    }
                    .build()
            )
            .build()
    }
}

class CarRouteStepsScreen(
    carContext: CarContext,
    private val renderer: CarMapRenderer
) : Screen(carContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var latestSnapshot = CarNavigationBridge.navSnapshot.value

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
        scope.launch {
            CarNavigationBridge.navSnapshot.collect { snap ->
                val changed = snap.upcomingSteps != latestSnapshot.upcomingSteps ||
                    snap.canSkipWaypoint != latestSnapshot.canSkipWaypoint ||
                    snap.languageCode != latestSnapshot.languageCode
                latestSnapshot = snap
                if (changed) invalidate()
            }
        }
    }

    override fun onGetTemplate(): Template {
        val snap = latestSnapshot
        val locCtx = localizedCarContext(carContext, snap.languageCode)

        val overviewIconRes = if (renderer.isOverviewActive) R.drawable.ic_car_recenter else R.drawable.ic_car_overview
        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(buildCarIcon(carContext, overviewIconRes))
                    .setOnClickListener {
                        renderer.toggleRouteOverview()
                        invalidate()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(locCtx.getString(R.string.car_recalculate))
                    .setOnClickListener {
                        CarNavigationBridge.delegate?.triggerOffRouteAction("RECALCULATE")
                        screenManager.pop()
                    }
                    .build()
            )
            .build()

        val maxItems = resolveListContentLimit(carContext, fallbackMax = 6)
        val listBuilder = ItemList.Builder()
        var addedRows = 0

        if (snap.canSkipWaypoint && addedRows < maxItems) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(locCtx.getString(R.string.car_skip_waypoint))
                    .setImage(buildCarIcon(carContext, R.drawable.ic_car_destination), Row.IMAGE_TYPE_SMALL)
                    .setOnClickListener {
                        CarNavigationBridge.delegate?.triggerOffRouteAction("SKIP_WAYPOINT")
                        screenManager.pop()
                    }
                    .build()
            )
            addedRows++
        }

        val steps = snap.upcomingSteps
        if (steps.isEmpty() && addedRows == 0) {
            listBuilder.setNoItemsMessage(locCtx.getString(R.string.car_no_upcoming_steps))
        } else {
            val remainingSlots = (maxItems - addedRows).coerceAtLeast(0)
            steps.take(remainingSlots).forEach { step ->
                val mapped = CarManeuverMapper.mapTurn(step.turnType)
                val roadSuffix = if (step.roadName.isNotBlank()) " • ${step.roadName}" else ""
                val distText = SpannableString(" $roadSuffix").apply {
                    setSpan(
                        DistanceSpan.create(CarDistanceFormatter.toCarDistance(step.distanceMeters)),
                        0,
                        1,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(step.instructionText.ifBlank { locCtx.getString(R.string.car_continue) })
                        .addText(distText)
                        .setImage(buildCarIcon(carContext, mapped.iconResId), Row.IMAGE_TYPE_SMALL)
                        .build()
                )
            }
        }

        return ListTemplate.Builder()
            .applyCompatHeader(carContext, locCtx.getString(R.string.car_steps_title), Action.BACK)
            .setActionStrip(actionStrip)
            .setSingleList(listBuilder.build())
            .build()
    }
}

class CarNavigationOptionsScreen(carContext: CarContext) : Screen(carContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var latestSnapshot = CarNavigationBridge.navSnapshot.value

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
        scope.launch {
            CarNavigationBridge.navSnapshot.collect { snap ->
                val changed = snap.isVoiceMuted != latestSnapshot.isVoiceMuted ||
                    snap.activeProfileCode != latestSnapshot.activeProfileCode ||
                    snap.isSimulationMode != latestSnapshot.isSimulationMode ||
                    snap.languageCode != latestSnapshot.languageCode
                latestSnapshot = snap
                if (changed) invalidate()
            }
        }
    }

    override fun onGetTemplate(): Template {
        val snap = latestSnapshot
        val locCtx = localizedCarContext(carContext, snap.languageCode)
        val maxItems = resolveListContentLimit(carContext, fallbackMax = 6)
        val listBuilder = ItemList.Builder()
        var count = 0

        if (count < maxItems) {
            val voiceTitle = if (snap.isVoiceMuted) {
                locCtx.getString(R.string.car_voice_off)
            } else {
                locCtx.getString(R.string.car_voice_on)
            }
            val voiceIconRes = if (snap.isVoiceMuted) R.drawable.ic_car_volume_off else R.drawable.ic_car_volume_on
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(voiceTitle)
                    .setImage(buildCarIcon(carContext, voiceIconRes), Row.IMAGE_TYPE_SMALL)
                    .setToggle(
                        Toggle.Builder { _ ->
                            val newMuted = CarNavigationBridge.delegate?.toggleVoiceMuted() ?: !latestSnapshot.isVoiceMuted
                            latestSnapshot = latestSnapshot.copy(isVoiceMuted = newMuted)
                            invalidate()
                        }
                            .setChecked(!snap.isVoiceMuted)
                            .build()
                    )
                    .build()
            )
            count++
        }

        if (count < maxItems) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(locCtx.getString(R.string.car_sim_mode))
                    .setToggle(
                        Toggle.Builder { enabled ->
                            CarNavigationBridge.delegate?.toggleSimulationMode(enabled)
                            latestSnapshot = latestSnapshot.copy(isSimulationMode = enabled)
                            invalidate()
                        }
                            .setChecked(snap.isSimulationMode)
                            .build()
                    )
                    .build()
            )
            count++
        }

        val profiles = CarNavigationBridge.delegate?.getRoutingProfiles().orEmpty()
        profiles.take((maxItems - count).coerceAtLeast(0)).forEach { profile ->
            val selected = profile.isSelected || profile.code.equals(snap.activeProfileCode, ignoreCase = true)
            val subtitle = if (selected) "✓ ${locCtx.getString(R.string.car_routing_profile)}" else locCtx.getString(R.string.car_routing_profile)
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(profile.label)
                    .addText(subtitle)
                    .setOnClickListener {
                        CarNavigationBridge.delegate?.setRoutingProfile(profile.code)
                        latestSnapshot = latestSnapshot.copy(activeProfileCode = profile.code)
                        CarToast.makeText(
                            carContext,
                            locCtx.getString(R.string.car_profile_updated, profile.label),
                            CarToast.LENGTH_SHORT
                        ).show()
                        invalidate()
                    }
                    .build()
            )
        }

        return ListTemplate.Builder()
            .applyCompatHeader(carContext, locCtx.getString(R.string.car_nav_options), Action.BACK)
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
        val text = CarDistanceFormatter.formatNotificationSummary(
            snap.effectiveRemainingDistanceMeters(),
            snap.effectiveRemainingDurationSeconds()
        )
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
