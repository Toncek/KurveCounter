package com.motogeek.telemetry.domain.navigation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.motogeek.telemetry.data.local.ActiveNavigationStateEntity
import com.motogeek.telemetry.data.local.CornerEventEntity
import com.motogeek.telemetry.data.local.FuelLogEntity
import com.motogeek.telemetry.data.local.MotoGeekRepository
import com.motogeek.telemetry.data.local.MotorcycleEntity
import com.motogeek.telemetry.data.local.NavWaypointState
import com.motogeek.telemetry.domain.maps.PassiveGpxOverlay
import com.motogeek.telemetry.domain.routing.BrouterRoutingEngine
import com.motogeek.telemetry.domain.routing.ComputedRoute
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.RouteInstruction
import com.motogeek.telemetry.domain.routing.RoutePlannerEngine
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.domain.routing.RouteWaypoint
import com.motogeek.telemetry.domain.routing.RoutingProfile
import com.motogeek.telemetry.service.TelemetryForegroundService
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.math.max

enum class OffRouteAction {
    REJOIN_ORIGINAL,
    RETURN_TO_MISSED,
    NEW_ROUTE,
    SKIP_WAYPOINT,
    KEEP_ORIGINAL
}

data class ActiveNavigationUiState(
    val isNavigating: Boolean = false,
    val routeId: String? = null,
    val routeName: String = "",
    val vehicleId: String = "",
    val activeProfileCode: String = RoutingProfile.MOTO_TWISTY.code,
    val waypoints: List<NavWaypointState> = emptyList(),
    val currentWaypointIndex: Int = 0,
    val routePoints: List<RoutePoint> = emptyList(),
    val instructions: List<RouteInstruction> = emptyList(),
    val nextInstruction: RouteInstruction? = null,
    val distanceToNextManeuverMeters: Double = 0.0,
    val remainingDistanceMeters: Double = 0.0,
    val remainingDurationSeconds: Long = 0L,
    val offTrackMeters: Double = 0.0,
    val isOffRoute: Boolean = false,
    val showOffRouteOptions: Boolean = false,
    val offRouteAutoRecalcSecondsLeft: Int? = null,
    val canSkipNextWaypoint: Boolean = false,
    val missedTrackPointLat: Double? = null,
    val missedTrackPointLon: Double? = null,
    val passiveTrackAlertMeters: Double? = null,
    val passiveTrackAlertName: String? = null,
    val isRecalculating: Boolean = false,
    val fuelRangeWarning: FuelRangeWarning? = null,
    val sharpCurveAlert: SharpCurveAlert? = null,
    val isRainLockEnabled: Boolean = false,
    val trip1Km: Double = 0.0,
    val trip2Km: Double = 0.0,
    val lastError: String? = null,
    val isDirectBeeline: Boolean = false
)

/**
 * Live Navigation Engine + ActiveNavigationStateEntity Persistence & Restart Recovery + GPX Recording Link.
 */
class ActiveNavigationController(
    private val context: Context,
    private val repository: MotoGeekRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val routePlanner = RoutePlannerEngine(context)
    private val voiceSpeaker = VoiceNavigationSpeaker(context)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _state = MutableStateFlow(ActiveNavigationUiState())
    val state: StateFlow<ActiveNavigationUiState> = _state.asStateFlow()

    private var lastSpokenInstructionIndex: Int = -1
    private var lastPassiveOffTrackAlertMs: Long = 0L
    @Volatile
    private var lastGpsLat: Double? = null
    @Volatile
    private var lastGpsLon: Double? = null
    @Volatile
    private var lastRecalcAtMs: Long = 0L
    @Volatile
    private var originalPlannedPoints: List<RoutePoint> = emptyList()
    @Volatile
    private var lastRouteProgressIndex: Int = 0
    private var offRouteMutedUntilMs: Long = 0L
    private var offRouteDetectedAtMs: Long = 0L
    private var offRouteCountdownJob: Job? = null

    suspend fun restoreFromDatabaseIfActive() {
        if (_state.value.isNavigating) return
        val saved = repository.getActiveNavigationState() ?: return
        if (!saved.isNavigating) return
        val waypoints = try {
            json.decodeFromString<List<NavWaypointState>>(saved.waypointsJson)
        } catch (_: Exception) {
            emptyList()
        }
        val pts = PolylineCodec.decode(saved.remainingPolylineEncoded)
        if (pts.isEmpty() && waypoints.size < 2) return
        val instructions = BrouterRoutingEngine.buildGeometryInstructions(pts)
        val totalDist = computePolylineLengthMeters(pts)
        originalPlannedPoints = pts
        lastRouteProgressIndex = 0
        offRouteMutedUntilMs = 0L
        offRouteDetectedAtMs = 0L
        offRouteCountdownJob?.cancel()
        offRouteCountdownJob = null
        _state.value = ActiveNavigationUiState(
            isNavigating = true,
            routeId = saved.routeId,
            routeName = waypoints.lastOrNull()?.name?.ifBlank { "Restored Route" } ?: "Restored Route",
            vehicleId = saved.vehicleId,
            activeProfileCode = saved.activeRoutingProfile,
            waypoints = waypoints,
            currentWaypointIndex = saved.currentWaypointIndex.coerceIn(0, maxOf(0, waypoints.size - 1)),
            routePoints = pts,
            instructions = instructions,
            nextInstruction = instructions.firstOrNull(),
            distanceToNextManeuverMeters = instructions.firstOrNull()?.distanceToNextMeters ?: totalDist,
            remainingDistanceMeters = totalDist,
            remainingDurationSeconds = (totalDist / 16.6).toLong().coerceAtLeast(1L)
        )
        maybeStartGpxTelemetryService(saved.vehicleId)
    }

    suspend fun startNavigation(
        route: ComputedRoute,
        vehicleId: String
    ) {
        val sourceWaypoints = if (route.waypoints.isNotEmpty()) {
            route.waypoints
        } else if (route.points.size >= 2) {
            listOf(
                RouteWaypoint("${route.routeId}_start", route.points.first().latitude, route.points.first().longitude, "Start", legProfileCode = route.profileCode),
                RouteWaypoint("${route.routeId}_end", route.points.last().latitude, route.points.last().longitude, route.name.ifBlank { "Destination" }, legProfileCode = route.profileCode)
            )
        } else {
            emptyList()
        }
        val navWaypoints = sourceWaypoints.mapIndexed { idx, wp ->
            NavWaypointState(
                id = wp.id,
                latitude = wp.latitude,
                longitude = wp.longitude,
                name = wp.name,
                isShapingPoint = wp.isShapingPoint,
                isReached = idx == 0,
                legProfile = wp.legProfileCode
            )
        }
        lastSpokenInstructionIndex = -1
        originalPlannedPoints = route.points
        lastRouteProgressIndex = 0
        offRouteMutedUntilMs = 0L
        offRouteDetectedAtMs = 0L
        offRouteCountdownJob?.cancel()
        offRouteCountdownJob = null
        _state.value = ActiveNavigationUiState(
            isNavigating = true,
            routeId = route.routeId,
            routeName = route.name,
            vehicleId = vehicleId,
            activeProfileCode = route.profileCode,
            waypoints = navWaypoints,
            currentWaypointIndex = if (navWaypoints.size > 1) 1 else 0,
            routePoints = route.points,
            instructions = route.instructions,
            nextInstruction = route.instructions.getOrNull(1) ?: route.instructions.firstOrNull(),
            distanceToNextManeuverMeters = route.instructions.firstOrNull()?.distanceToNextMeters ?: route.distanceMeters,
            remainingDistanceMeters = route.distanceMeters,
            remainingDurationSeconds = route.durationSeconds,
            isDirectBeeline = route.isDirectBeeline
        )
        persistState()
        maybeStartGpxTelemetryService(vehicleId)
        route.instructions.firstOrNull()?.let { voiceSpeaker.speak(it.text) }
    }

    suspend fun stopNavigation(stopTelemetryRecording: Boolean = true) {
        offRouteCountdownJob?.cancel()
        offRouteCountdownJob = null
        offRouteDetectedAtMs = 0L
        offRouteMutedUntilMs = 0L
        originalPlannedPoints = emptyList()
        lastRouteProgressIndex = 0
        _state.update {
            ActiveNavigationUiState(
                isRainLockEnabled = false,
                trip1Km = it.trip1Km,
                trip2Km = it.trip2Km
            )
        }
        repository.upsertActiveNavigationState(
            ActiveNavigationStateEntity(
                id = ActiveNavigationStateEntity.SINGLETON_ID,
                isNavigating = false,
                updatedAtEpochMs = System.currentTimeMillis()
            )
        )
        if (stopTelemetryRecording) {
            stopGpxTelemetryService()
        }
    }

    suspend fun addStopWhileRiding(
        stopName: String,
        lat: Double,
        lon: Double,
        strategy: StopInsertStrategy,
        currentLat: Double?,
        currentLon: Double?
    ): Result<ComputedRoute> {
        val current = _state.value
        val newStop = NavWaypointState(
            id = UUID.randomUUID().toString(),
            latitude = lat,
            longitude = lon,
            name = stopName,
            isShapingPoint = false,
            isReached = false,
            legProfile = current.activeProfileCode
        )
        val updatedWaypoints = StopInsertionPlanner.insertStop(
            waypoints = current.waypoints,
            currentIndex = current.currentWaypointIndex,
            newStop = newStop,
            strategy = strategy,
            currentLat = currentLat,
            currentLon = currentLon
        )

        val originLat = currentLat ?: updatedWaypoints.firstOrNull()?.latitude ?: lat
        val originLon = currentLon ?: updatedWaypoints.firstOrNull()?.longitude ?: lon
        val remainingWps = listOf(
            RouteWaypoint("cur_pos", originLat, originLon, "Current Position", legProfileCode = current.activeProfileCode)
        ) + updatedWaypoints.drop(current.currentWaypointIndex).map {
            RouteWaypoint(it.id, it.latitude, it.longitude, it.name, it.isShapingPoint, it.isReached, it.legProfile)
        }

        _state.update { it.copy(isRecalculating = true, waypoints = updatedWaypoints) }
        val res = routePlanner.planMixedRoute(remainingWps, RoutingProfile.fromCode(current.activeProfileCode), current.routeName)
        if (res.isSuccess) {
            val newRoute = res.getOrThrow()
            originalPlannedPoints = newRoute.points
            lastRouteProgressIndex = 0
            _state.update {
                it.copy(
                    isRecalculating = false,
                    routePoints = newRoute.points,
                    instructions = newRoute.instructions,
                    nextInstruction = newRoute.instructions.firstOrNull(),
                    remainingDistanceMeters = newRoute.distanceMeters,
                    remainingDurationSeconds = newRoute.durationSeconds,
                    lastError = null,
                    isDirectBeeline = newRoute.isDirectBeeline
                )
            }
            persistState()
        } else {
            _state.update { it.copy(isRecalculating = false, lastError = res.exceptionOrNull()?.message) }
            persistState()
        }
        return res
    }

    fun onLocationUpdate(
        lat: Double,
        lon: Double,
        speedKmh: Double,
        activeVehicle: MotorcycleEntity?,
        fuelLogs: List<FuelLogEntity>,
        historicalCorners: List<CornerEventEntity>,
        passiveOverlays: List<PassiveGpxOverlay>
    ) {
        if (!lat.isFinite() || !lon.isFinite() || (lat == 0.0 && lon == 0.0)) return
        val prevLat = lastGpsLat
        val prevLon = lastGpsLon
        lastGpsLat = lat
        lastGpsLon = lon

        val deltaKm = if (prevLat != null && prevLon != null) {
            val d = GeoUtils.distanceMeters(prevLat, prevLon, lat, lon) / 1000.0
            if (d.isFinite() && d in 0.0..2.0) d else 0.0
        } else 0.0

        val cur = _state.value
        val prefs = TelemetryPreferences(context)

        // Check passive GPX overlay off-track threshold (audio + visual alert)
        var passiveAlertName: String? = null
        var passiveAlertDist: Double? = null
        val visibleOverlays = passiveOverlays.filter { it.isVisible && it.points.isNotEmpty() }
        if (visibleOverlays.isNotEmpty()) {
            val closest = visibleOverlays.map { ov ->
                val (d, _) = GeoUtils.minDistanceToPolylineMeters(lat, lon, ov.points)
                ov to d
            }.minByOrNull { it.second }
            if (closest != null && closest.second > prefs.offTrackAlertMeters.toDouble()) {
                passiveAlertName = closest.first.name
                passiveAlertDist = closest.second
                val nowAlert = System.currentTimeMillis()
                if (nowAlert - lastPassiveOffTrackAlertMs > 15_000L) {
                    lastPassiveOffTrackAlertMs = nowAlert
                    val dist = closest.second.toInt()
                    val msg = when (AppLang.fromCode(prefs.appLanguageCode)) {
                        AppLang.SK -> "Mimo stopy, $dist metrov"
                        AppLang.TH -> "ออกนอกเส้นทาง $dist เมตร"
                        AppLang.EN -> "Off track, $dist meters"
                    }
                    voiceSpeaker.speak(msg)
                }
            }
        }

        if (!cur.isNavigating || cur.routePoints.isEmpty()) {
            _state.update {
                it.copy(
                    trip1Km = it.trip1Km + deltaKm,
                    trip2Km = it.trip2Km + deltaKm,
                    passiveTrackAlertName = passiveAlertName,
                    passiveTrackAlertMeters = passiveAlertDist
                )
            }
            return
        }

        val (offTrackM, nearestIdx) = findNearestPointMonotonic(
            lat = lat,
            lon = lon,
            routePoints = cur.routePoints,
            offTrackThresholdMeters = prefs.offTrackAlertMeters.toDouble()
        )
        val remainingPts = cur.routePoints.drop(nearestIdx)
        val remainingDistM = computePolylineLengthMeters(remainingPts)
        val estSpeedMs = max(speedKmh / 3.6, 12.0)
        val remainingDurSec = (remainingDistM / estSpeedMs).toLong().coerceAtLeast(1L)

        val totalRouteMeters = computePolylineLengthMeters(cur.routePoints)
        val traveledMeters = (totalRouteMeters - remainingDistM).coerceAtLeast(0.0)

        // Advance waypoint if within 45m
        var wpIdx = cur.currentWaypointIndex
        var updatedWaypoints = cur.waypoints
        var reachedDestination = false
        var waypointAdvanced = false
        val activeWp = updatedWaypoints.getOrNull(wpIdx)
        if (activeWp != null && !activeWp.isReached) {
            val distToWp = GeoUtils.distanceMeters(lat, lon, activeWp.latitude, activeWp.longitude)
            if (distToWp <= 45.0) {
                updatedWaypoints = updatedWaypoints.mapIndexed { i, wp ->
                    if (i == wpIdx) wp.copy(isReached = true) else wp
                }
                waypointAdvanced = true
                if (wpIdx < updatedWaypoints.size - 1) {
                    wpIdx++
                } else {
                    reachedDestination = true
                }
            }
        }

        // O(instructions) lookup using distanceFromStartMeters instead of O(instructions * points) geometry scans
        val nextInst = cur.instructions.firstOrNull { inst ->
            inst.distanceFromStartMeters >= traveledMeters - 25.0
        } ?: cur.instructions.lastOrNull()
        val distToInst = if (nextInst != null) {
            GeoUtils.distanceMeters(lat, lon, nextInst.latitude, nextInst.longitude)
        } else remainingDistM

        if (reachedDestination) {
            offRouteCountdownJob?.cancel()
            offRouteCountdownJob = null
            offRouteDetectedAtMs = 0L
            val arriveInst = cur.instructions.lastOrNull()
            voiceSpeaker.speak(arriveInst?.text ?: "Arrive at destination")
            _state.update {
                it.copy(
                    isNavigating = false,
                    trip1Km = it.trip1Km + deltaKm,
                    trip2Km = it.trip2Km + deltaKm,
                    waypoints = updatedWaypoints,
                    currentWaypointIndex = wpIdx,
                    offTrackMeters = 0.0,
                    isOffRoute = false,
                    showOffRouteOptions = false,
                    offRouteAutoRecalcSecondsLeft = null,
                    canSkipNextWaypoint = false,
                    missedTrackPointLat = null,
                    missedTrackPointLon = null,
                    nextInstruction = arriveInst,
                    distanceToNextManeuverMeters = 0.0,
                    remainingDistanceMeters = 0.0,
                    remainingDurationSeconds = 0L,
                    passiveTrackAlertName = passiveAlertName,
                    passiveTrackAlertMeters = passiveAlertDist
                )
            }
            scope.launch {
                persistState()
                stopGpxTelemetryService()
            }
            return
        }

        if (nextInst != null && nextInst.index != lastSpokenInstructionIndex && distToInst <= 160.0) {
            lastSpokenInstructionIndex = nextInst.index
            voiceSpeaker.speak(nextInst.text)
        }

        val fuelWarning = FuelRangeGuard.evaluateRange(activeVehicle, fuelLogs, remainingDistM / 1000.0)
        val curveAlert = SharpCurvePredictor.predictSharpCurveAhead(
            currentLat = lat,
            currentLon = lon,
            currentSpeedKmh = speedKmh,
            remainingPolyline = remainingPts,
            historicalCorners = historicalCorners
        )

        val isOffRoute = offTrackM > prefs.offTrackAlertMeters.toDouble()
        val now = System.currentTimeMillis()
        val canSkip = wpIdx < updatedWaypoints.lastIndex
        val showOffRoute: Boolean
        var autoRecalcSeconds = cur.offRouteAutoRecalcSecondsLeft
        var missedLat = cur.missedTrackPointLat
        var missedLon = cur.missedTrackPointLon
        var startCountdown = false

        if (!isOffRoute) {
            offRouteDetectedAtMs = 0L
            offRouteCountdownJob?.cancel()
            offRouteCountdownJob = null
            showOffRoute = false
            autoRecalcSeconds = null
            missedLat = null
            missedLon = null
        } else if (now >= offRouteMutedUntilMs && !cur.isRecalculating) {
            if (offRouteDetectedAtMs == 0L) {
                offRouteDetectedAtMs = now
            }
            val nearestPt = cur.routePoints.getOrNull(nearestIdx)
            if (nearestPt != null) {
                missedLat = nearestPt.latitude
                missedLon = nearestPt.longitude
            }
            showOffRoute = true
            if (prefs.autoRecalculateRoute) {
                if (offRouteCountdownJob?.isActive != true && (now - lastRecalcAtMs) > 15_000L) {
                    startCountdown = true
                    autoRecalcSeconds = 8
                }
            } else {
                offRouteCountdownJob?.cancel()
                offRouteCountdownJob = null
                autoRecalcSeconds = null
            }
        } else {
            showOffRoute = false
            autoRecalcSeconds = null
        }

        _state.update {
            it.copy(
                trip1Km = it.trip1Km + deltaKm,
                trip2Km = it.trip2Km + deltaKm,
                waypoints = updatedWaypoints,
                currentWaypointIndex = wpIdx,
                offTrackMeters = offTrackM,
                isOffRoute = isOffRoute,
                showOffRouteOptions = showOffRoute,
                offRouteAutoRecalcSecondsLeft = autoRecalcSeconds,
                canSkipNextWaypoint = canSkip,
                missedTrackPointLat = missedLat,
                missedTrackPointLon = missedLon,
                nextInstruction = nextInst,
                distanceToNextManeuverMeters = distToInst,
                remainingDistanceMeters = remainingDistM,
                remainingDurationSeconds = remainingDurSec,
                fuelRangeWarning = fuelWarning,
                sharpCurveAlert = curveAlert,
                passiveTrackAlertName = passiveAlertName,
                passiveTrackAlertMeters = passiveAlertDist
            )
        }

        if (waypointAdvanced) {
            scope.launch { persistState(remainingPts.takeIf { it.size >= 2 }) }
        }

        if (startCountdown) {
            offRouteCountdownJob?.cancel()
            offRouteCountdownJob = scope.launch {
                for (sec in 8 downTo 1) {
                    _state.update { it.copy(offRouteAutoRecalcSecondsLeft = sec) }
                    delay(1_000L)
                }
                if (!_state.value.isNavigating) return@launch
                lastRecalcAtMs = System.currentTimeMillis()
                _state.update {
                    it.copy(
                        showOffRouteOptions = false,
                        offRouteAutoRecalcSecondsLeft = null
                    )
                }
                rejoinOriginalRoute(lastGpsLat ?: lat, lastGpsLon ?: lon)
            }
        }
    }

    fun handleOffRouteAction(action: OffRouteAction, currentLat: Double, currentLon: Double) {
        offRouteCountdownJob?.cancel()
        offRouteCountdownJob = null
        val cur = _state.value
        val missedLat = cur.missedTrackPointLat
        val missedLon = cur.missedTrackPointLon

        if (action == OffRouteAction.KEEP_ORIGINAL) {
            offRouteMutedUntilMs = System.currentTimeMillis() + 60_000L
            _state.update {
                it.copy(
                    showOffRouteOptions = false,
                    offRouteAutoRecalcSecondsLeft = null
                )
            }
            return
        }

        if (action == OffRouteAction.SKIP_WAYPOINT && cur.currentWaypointIndex < cur.waypoints.lastIndex) {
            val idx = cur.currentWaypointIndex
            val updatedWps = cur.waypoints.mapIndexed { i, wp ->
                if (i == idx) wp.copy(isReached = true) else wp
            }
            _state.update {
                it.copy(
                    waypoints = updatedWps,
                    currentWaypointIndex = idx + 1,
                    canSkipNextWaypoint = (idx + 1) < updatedWps.lastIndex,
                    showOffRouteOptions = false,
                    offRouteAutoRecalcSecondsLeft = null
                )
            }
        } else {
            _state.update {
                it.copy(
                    showOffRouteOptions = false,
                    offRouteAutoRecalcSecondsLeft = null
                )
            }
        }

        lastRecalcAtMs = System.currentTimeMillis()
        scope.launch {
            when (action) {
                OffRouteAction.REJOIN_ORIGINAL -> rejoinOriginalRoute(currentLat, currentLon)
                OffRouteAction.RETURN_TO_MISSED -> returnToMissedTurn(currentLat, currentLon, missedLat, missedLon)
                OffRouteAction.NEW_ROUTE,
                OffRouteAction.SKIP_WAYPOINT -> recalculateFromPosition(currentLat, currentLon)
                OffRouteAction.KEEP_ORIGINAL -> Unit
            }
        }
    }

    private suspend fun rejoinOriginalRoute(currentLat: Double, currentLon: Double) {
        val cur = _state.value
        val basePoints = originalPlannedPoints.ifEmpty { cur.routePoints }
        if (basePoints.isEmpty()) {
            recalculateFromPosition(currentLat, currentLon)
            return
        }
        val (_, nearestIdx) = GeoUtils.minDistanceToPolylineMeters(currentLat, currentLon, basePoints)
        val rejoinIdx = findForwardRejoinIndex(basePoints, nearestIdx, minAheadMeters = 800.0)
        val targetPt = basePoints[rejoinIdx]
        routeAndStitchToOriginal(
            currentLat = currentLat,
            currentLon = currentLon,
            targetLat = targetPt.latitude,
            targetLon = targetPt.longitude,
            targetName = "Rejoin Route",
            basePoints = basePoints,
            stitchIdx = rejoinIdx
        )
    }

    private suspend fun returnToMissedTurn(
        currentLat: Double,
        currentLon: Double,
        missedLat: Double?,
        missedLon: Double?
    ) {
        val cur = _state.value
        val basePoints = originalPlannedPoints.ifEmpty { cur.routePoints }
        if (basePoints.isEmpty()) {
            recalculateFromPosition(currentLat, currentLon)
            return
        }
        val targetLat: Double
        val targetLon: Double
        val stitchIdx: Int
        if (missedLat != null && missedLon != null) {
            val (_, idx) = GeoUtils.minDistanceToPolylineMeters(missedLat, missedLon, basePoints)
            stitchIdx = idx.coerceIn(0, basePoints.lastIndex)
            targetLat = missedLat
            targetLon = missedLon
        } else {
            val (_, idx) = GeoUtils.minDistanceToPolylineMeters(currentLat, currentLon, basePoints)
            stitchIdx = idx.coerceIn(0, basePoints.lastIndex)
            targetLat = basePoints[stitchIdx].latitude
            targetLon = basePoints[stitchIdx].longitude
        }
        routeAndStitchToOriginal(
            currentLat = currentLat,
            currentLon = currentLon,
            targetLat = targetLat,
            targetLon = targetLon,
            targetName = "Missed Turn",
            basePoints = basePoints,
            stitchIdx = stitchIdx
        )
    }

    private suspend fun routeAndStitchToOriginal(
        currentLat: Double,
        currentLon: Double,
        targetLat: Double,
        targetLon: Double,
        targetName: String,
        basePoints: List<RoutePoint>,
        stitchIdx: Int
    ) {
        val cur = _state.value
        val connectorWps = listOf(
            RouteWaypoint("rejoin_cur", currentLat, currentLon, "Current", legProfileCode = cur.activeProfileCode),
            RouteWaypoint("rejoin_target", targetLat, targetLon, targetName, legProfileCode = cur.activeProfileCode)
        )
        _state.update { it.copy(isRecalculating = true) }
        val res = routePlanner.planMixedRoute(connectorWps, RoutingProfile.fromCode(cur.activeProfileCode), cur.routeName)
        if (res.isSuccess) {
            val connector = res.getOrThrow()
            val stitched = stitchRouteWithOriginalTail(connector.points, basePoints, stitchIdx)
            val instructions = BrouterRoutingEngine.buildGeometryInstructions(stitched)
            val totalDist = computePolylineLengthMeters(stitched)
            val avgSpeedMs = if (connector.durationSeconds > 0L && connector.distanceMeters > 0.0) {
                (connector.distanceMeters / connector.durationSeconds).coerceIn(8.0, 25.0)
            } else {
                16.6
            }
            val totalDur = (totalDist / avgSpeedMs).toLong().coerceAtLeast(1L)
            lastRouteProgressIndex = 0
            _state.update {
                it.copy(
                    isRecalculating = false,
                    routePoints = stitched,
                    instructions = instructions,
                    nextInstruction = instructions.firstOrNull(),
                    distanceToNextManeuverMeters = instructions.firstOrNull()?.distanceToNextMeters ?: totalDist,
                    remainingDistanceMeters = totalDist,
                    remainingDurationSeconds = totalDur,
                    missedTrackPointLat = null,
                    missedTrackPointLon = null,
                    lastError = null
                )
            }
            persistState()
        } else {
            _state.update { it.copy(isRecalculating = false, lastError = res.exceptionOrNull()?.message) }
        }
    }

    private suspend fun recalculateFromPosition(lat: Double, lon: Double) {
        val cur = _state.value
        val remainingWps = listOf(
            RouteWaypoint("recalc_cur", lat, lon, "Current", legProfileCode = cur.activeProfileCode)
        ) + cur.waypoints.drop(cur.currentWaypointIndex).map {
            RouteWaypoint(it.id, it.latitude, it.longitude, it.name, it.isShapingPoint, it.isReached, it.legProfile)
        }
        if (remainingWps.size < 2) return
        _state.update { it.copy(isRecalculating = true) }
        val res = routePlanner.planMixedRoute(remainingWps, RoutingProfile.fromCode(cur.activeProfileCode), cur.routeName)
        if (res.isSuccess) {
            val route = res.getOrThrow()
            originalPlannedPoints = route.points
            lastRouteProgressIndex = 0
            _state.update {
                it.copy(
                    isRecalculating = false,
                    routePoints = route.points,
                    instructions = route.instructions,
                    nextInstruction = route.instructions.firstOrNull(),
                    distanceToNextManeuverMeters = route.instructions.firstOrNull()?.distanceToNextMeters ?: route.distanceMeters,
                    remainingDistanceMeters = route.distanceMeters,
                    remainingDurationSeconds = route.durationSeconds,
                    missedTrackPointLat = null,
                    missedTrackPointLon = null,
                    lastError = null,
                    isDirectBeeline = route.isDirectBeeline
                )
            }
            persistState()
        } else {
            _state.update { it.copy(isRecalculating = false, lastError = res.exceptionOrNull()?.message) }
        }
    }

    fun toggleRainLock() {
        _state.update { it.copy(isRainLockEnabled = !it.isRainLockEnabled) }
    }

    fun setRainLock(enabled: Boolean) {
        _state.update { it.copy(isRainLockEnabled = enabled) }
    }

    fun resetTrip1() {
        _state.update { it.copy(trip1Km = 0.0) }
    }

    fun adjustTrip2(deltaKm: Double) {
        _state.update { it.copy(trip2Km = (it.trip2Km + deltaKm).coerceAtLeast(0.0)) }
    }

    fun resetTrip2() {
        _state.update { it.copy(trip2Km = 0.0) }
    }

    fun shutdown() {
        offRouteCountdownJob?.cancel()
        offRouteCountdownJob = null
        scope.cancel()
        voiceSpeaker.shutdown()
    }

    private fun findNearestPointMonotonic(
        lat: Double,
        lon: Double,
        routePoints: List<RoutePoint>,
        offTrackThresholdMeters: Double
    ): Pair<Double, Int> {
        if (routePoints.isEmpty()) return Double.MAX_VALUE to -1
        if (routePoints.size == 1) {
            return GeoUtils.minDistanceToPolylineMeters(lat, lon, routePoints)
        }

        val lastIdx = routePoints.lastIndex
        val progressIdx = lastRouteProgressIndex.coerceIn(0, lastIdx)
        val backSlack = if (routePoints.size >= 10) 3 else 0
        val winStart = (progressIdx - backSlack).coerceIn(0, lastIdx - 1)
        val maxForwardSteps = if (routePoints.size < 6) {
            (routePoints.size / 2).coerceAtLeast(1)
        } else {
            (routePoints.size / 3).coerceAtLeast(2)
        }
        val maxWinEnd = (progressIdx + maxForwardSteps).coerceAtMost(lastIdx)
        var winEnd = (progressIdx + 1).coerceAtMost(lastIdx)
        var forwardDist = 0.0
        var i = progressIdx
        while (i < maxWinEnd) {
            forwardDist += GeoUtils.distanceMeters(
                routePoints[i].latitude, routePoints[i].longitude,
                routePoints[i + 1].latitude, routePoints[i + 1].longitude
            )
            winEnd = i + 1
            if (forwardDist >= 2_000.0 && (winEnd - progressIdx) >= minOf(4, maxForwardSteps)) {
                break
            }
            i++
        }
        if (winEnd <= winStart) {
            winEnd = (winStart + 1).coerceAtMost(lastIdx)
        }

        val window = routePoints.subList(winStart, winEnd + 1)
        val (winDist, relIdx) = GeoUtils.minDistanceToPolylineMeters(lat, lon, window)
        val winAbsIdx = (winStart + relIdx).coerceIn(0, lastIdx)

        if (winDist <= offTrackThresholdMeters) {
            lastRouteProgressIndex = maxOf(progressIdx, winAbsIdx)
            return winDist to winAbsIdx
        }

        val (fullDist, fullIdx) = GeoUtils.minDistanceToPolylineMeters(lat, lon, routePoints)
        if (fullDist <= offTrackThresholdMeters) {
            lastRouteProgressIndex = maxOf(progressIdx, fullIdx.coerceIn(0, lastIdx))
            return fullDist to fullIdx
        }
        return if (fullDist < winDist) fullDist to fullIdx else winDist to winAbsIdx
    }

    private suspend fun persistState(remainingOverride: List<RoutePoint>? = null) {
        val cur = _state.value
        val ptsToPersist = remainingOverride ?: cur.routePoints
        val entity = ActiveNavigationStateEntity(
            id = ActiveNavigationStateEntity.SINGLETON_ID,
            routeId = cur.routeId,
            vehicleId = cur.vehicleId,
            waypointsJson = json.encodeToString(cur.waypoints),
            currentWaypointIndex = cur.currentWaypointIndex,
            remainingPolylineEncoded = PolylineCodec.encode(ptsToPersist),
            activeRoutingProfile = cur.activeProfileCode,
            isNavigating = cur.isNavigating,
            updatedAtEpochMs = System.currentTimeMillis()
        )
        repository.upsertActiveNavigationState(entity)
    }

    private fun maybeStartGpxTelemetryService(vehicleId: String) {
        if (!TelemetryPreferences(context).autoRecordGpxOnNav) return
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return
        if (TelemetryForegroundService.state.value.isRiding) return
        val intent = Intent(context, TelemetryForegroundService::class.java).apply {
            action = TelemetryForegroundService.ACTION_START_RIDE
            putExtra(TelemetryForegroundService.EXTRA_MOTORCYCLE_ID, vehicleId)
        }
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (_: Exception) {
        }
    }

    private fun stopGpxTelemetryService() {
        if (!TelemetryForegroundService.state.value.isRiding) return
        val intent = Intent(context, TelemetryForegroundService::class.java).apply {
            action = TelemetryForegroundService.ACTION_STOP_RIDE
        }
        try {
            context.startService(intent)
        } catch (_: Exception) {
        }
    }

    private fun computePolylineLengthMeters(points: List<RoutePoint>): Double {
        if (points.size < 2) return 0.0
        var sum = 0.0
        for (i in 0 until points.size - 1) {
            sum += GeoUtils.distanceMeters(
                points[i].latitude, points[i].longitude,
                points[i + 1].latitude, points[i + 1].longitude
            )
        }
        return sum.takeIf { it.isFinite() } ?: 0.0
    }

    companion object {
        fun findForwardRejoinIndex(
            points: List<RoutePoint>,
            nearestIdx: Int,
            minAheadMeters: Double = 800.0
        ): Int {
            if (points.isEmpty()) return 0
            val startIdx = nearestIdx.coerceIn(0, points.lastIndex)
            if (minAheadMeters <= 0.0 || startIdx >= points.lastIndex) return startIdx
            var accumulated = 0.0
            for (i in startIdx until points.lastIndex) {
                accumulated += GeoUtils.distanceMeters(
                    points[i].latitude, points[i].longitude,
                    points[i + 1].latitude, points[i + 1].longitude
                )
                if (accumulated >= minAheadMeters) {
                    return i + 1
                }
            }
            return points.lastIndex
        }

        fun stitchRouteWithOriginalTail(
            connectorPoints: List<RoutePoint>,
            originalPoints: List<RoutePoint>,
            rejoinIdx: Int
        ): List<RoutePoint> {
            if (originalPoints.isEmpty()) return connectorPoints
            val safeIdx = rejoinIdx.coerceIn(0, originalPoints.lastIndex)
            val tail = originalPoints.subList(safeIdx, originalPoints.size)
            if (connectorPoints.isEmpty()) return tail.toList()
            val lastConn = connectorPoints.last()
            val firstTail = tail.first()
            val gapMeters = GeoUtils.distanceMeters(
                lastConn.latitude, lastConn.longitude,
                firstTail.latitude, firstTail.longitude
            )
            val dedupTail = if (gapMeters < 5.0) tail.drop(1) else tail
            return connectorPoints + dedupTail
        }
    }
}
