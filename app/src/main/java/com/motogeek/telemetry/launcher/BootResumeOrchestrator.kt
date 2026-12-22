package com.motogeek.telemetry.launcher

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import com.motogeek.telemetry.service.TelemetryForegroundService
import com.motogeek.telemetry.service.TelemetryPreferences
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

@Immutable
enum class BootRideAction {
    STITCH_EXISTING,
    FINALIZE_AND_STANDBY,
    STANDBY_AUTO_START
}

@Immutable
enum class BootNavAction {
    NONE,
    RESUME_KURVE_BROUTER,
    PROMPT_RESUME_GOOGLE_MAPS
}

@Immutable
data class BootResumeDecision(
    val rideAction: BootRideAction,
    val stitchRideId: Long = 0L,
    val finalizeRideId: Long? = null,
    val navAction: BootNavAction = BootNavAction.NONE,
    val kurveNav: KurveNavSnapshot? = null,
    val googleMapsNav: GoogleMapsNavSnapshot? = null,
    val shouldResumeMedia: Boolean = false
)

/**
 * Pure decision policy + cold-boot orchestration for stitching day rides across ACC power cycles,
 * auto-resuming Kurve/Google Maps navigation, and resuming helmet A2DP playback.
 */
object BootResumeOrchestrator {
    private const val KURVE_MAX_RESUME_AGE_MS = 12L * 3_600_000L
    private const val GOOGLE_MAPS_MAX_RESUME_AGE_MS = 6L * 3_600_000L
    private const val ARRIVED_THRESHOLD_METERS = 150.0

    fun decideBootResume(
        snapshot: FastResumeSnapshot,
        nowMs: Long,
        currentLat: Double? = null,
        currentLon: Double? = null,
        autoStitchWindowMin: Int = 120,
        autoResumeEnabled: Boolean = true,
        crashLoopBlocked: Boolean = false
    ): BootResumeDecision {
        val windowMs = autoStitchWindowMin.coerceAtLeast(0).toLong() * 60_000L
        val activeRideId = snapshot.rideRecording.activeRideId
        val rideAgeMs = nowMs - snapshot.savedWallMs

        val rideAction: BootRideAction
        val stitchRideId: Long
        val finalizeRideId: Long?
        when {
            snapshot.rideRecording.isRecording &&
                activeRideId > 0L &&
                rideAgeMs in 0L..windowMs -> {
                rideAction = BootRideAction.STITCH_EXISTING
                stitchRideId = activeRideId
                finalizeRideId = null
            }
            activeRideId > 0L -> {
                rideAction = BootRideAction.FINALIZE_AND_STANDBY
                stitchRideId = 0L
                finalizeRideId = activeRideId
            }
            else -> {
                rideAction = BootRideAction.STANDBY_AUTO_START
                stitchRideId = 0L
                finalizeRideId = null
            }
        }

        var navAction = BootNavAction.NONE
        var resolvedKurveNav: KurveNavSnapshot? = null
        var resolvedGoogleMapsNav: GoogleMapsNavSnapshot? = null

        if (autoResumeEnabled) {
            when (snapshot.activeNavEngine) {
                ActiveNavEngine.KURVE_BROUTER -> {
                    val kNav = snapshot.kurveNav
                    if (kNav != null) {
                        val ageMs = nowMs - kNav.savedAtMs
                        val within12h = kNav.savedAtMs > 0L && ageMs in 0L..KURVE_MAX_RESUME_AGE_MS
                        val farEnough = if (
                            isValidCoord(currentLat, currentLon) &&
                            isValidCoord(kNav.destLat, kNav.destLon)
                        ) {
                            haversineMeters(currentLat!!, currentLon!!, kNav.destLat!!, kNav.destLon!!) > ARRIVED_THRESHOLD_METERS
                        } else {
                            true
                        }
                        if (within12h && farEnough) {
                            navAction = BootNavAction.RESUME_KURVE_BROUTER
                            resolvedKurveNav = kNav
                        }
                    }
                }
                ActiveNavEngine.GOOGLE_MAPS -> {
                    val gNav = snapshot.googleMapsNav
                    val lastObservedOrSavedMs = gNav?.lastObservedMs?.takeIf { it > 0L } ?: snapshot.savedWallMs
                    val ageMs = nowMs - lastObservedOrSavedMs
                    val within6h = lastObservedOrSavedMs > 0L && ageMs in 0L..GOOGLE_MAPS_MAX_RESUME_AGE_MS
                    if (!crashLoopBlocked && within6h) {
                        navAction = BootNavAction.PROMPT_RESUME_GOOGLE_MAPS
                        resolvedGoogleMapsNav = gNav ?: GoogleMapsNavSnapshot(lastObservedMs = lastObservedOrSavedMs)
                    }
                }
                ActiveNavEngine.NONE -> Unit
            }
        }

        val shouldResumeMedia = autoResumeEnabled && snapshot.media.wasPlaying

        return BootResumeDecision(
            rideAction = rideAction,
            stitchRideId = stitchRideId,
            finalizeRideId = finalizeRideId,
            navAction = navAction,
            kurveNav = resolvedKurveNav,
            googleMapsNav = resolvedGoogleMapsNav,
            shouldResumeMedia = shouldResumeMedia
        )
    }

    fun executeColdBootRecoveryAndRideResume(
        context: Context,
        bikeId: String = "",
        currentLat: Double? = null,
        currentLon: Double? = null
    ): BootResumeDecision {
        val appCtx = context.applicationContext
        val prefs = TelemetryPreferences(appCtx)
        val snapshot = FastResumeStateStore.getSnapshotSync(appCtx)
        val nowMs = System.currentTimeMillis()
        val crashLoopBlocked = FastResumeStateStore.isCrashLoopBlocked(appCtx, nowMs)
        val lat = currentLat ?: prefs.lastKnownGpsLat.takeIf { it.isFinite() }
        val lon = currentLon ?: prefs.lastKnownGpsLon.takeIf { it.isFinite() }

        val decision = decideBootResume(
            snapshot = snapshot,
            nowMs = nowMs,
            currentLat = lat,
            currentLon = lon,
            autoStitchWindowMin = prefs.dvrAutoStitchWindowMin,
            autoResumeEnabled = prefs.dvrAutoResumeEnabled,
            crashLoopBlocked = crashLoopBlocked
        )

        val preserveId = decision.stitchRideId.takeIf {
            decision.rideAction == BootRideAction.STITCH_EXISTING && it > 0L
        }
        PowerLossRecoveryManager.recoverAfterColdBoot(appCtx, preserveRideId = preserveId)

        if (decision.rideAction == BootRideAction.STITCH_EXISTING && decision.stitchRideId > 0L) {
            val intent = Intent(appCtx, TelemetryForegroundService::class.java).apply {
                action = TelemetryForegroundService.ACTION_STITCH_OR_RESUME_RIDE
                putExtra(TelemetryForegroundService.EXTRA_RESUME_RIDE_ID, decision.stitchRideId)
                putExtra(
                    TelemetryForegroundService.EXTRA_MOTORCYCLE_ID,
                    snapshot.rideRecording.motorcycleId.ifBlank { bikeId }
                )
                putExtra(TelemetryForegroundService.EXTRA_AUTO_START_IF_NONE, prefs.startOnBoot)
            }
            runCatching { ContextCompat.startForegroundService(appCtx, intent) }
        } else if (decision.rideAction == BootRideAction.FINALIZE_AND_STANDBY || prefs.startOnBoot) {
            val intent = Intent(appCtx, TelemetryForegroundService::class.java).apply {
                action = TelemetryForegroundService.ACTION_START_MONITORING
            }
            runCatching { ContextCompat.startForegroundService(appCtx, intent) }
        }

        return decision
    }

    private fun isValidCoord(lat: Double?, lon: Double?): Boolean =
        lat != null && lon != null &&
            lat.isFinite() && lon.isFinite() &&
            lat in -90.0..90.0 && lon in -180.0..180.0 &&
            !(abs(lat) < 0.0001 && abs(lon) < 0.0001)

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val rMeters = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        val c = 2 * atan2(sqrt(a.coerceIn(0.0, 1.0)), sqrt((1.0 - a).coerceIn(0.0, 1.0)))
        return rMeters * c
    }
}
