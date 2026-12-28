package com.motogeek.telemetry.launcher.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.motogeek.telemetry.domain.navigation.KurveAppCoordinator
import com.motogeek.telemetry.service.LiveTelemetryState
import com.motogeek.telemetry.service.TelemetryPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlin.math.abs

data class DvrLiveGpsFix(
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val bearingDeg: Double = 0.0,
    val speedKmh: Double = 0.0,
    val altitudeMeters: Double = 0.0,
    val hasFix: Boolean = false
)

private fun isValidFixCoord(lat: Double, lon: Double): Boolean =
    lat.isFinite() && lon.isFinite() && (abs(lat) > 0.0001 || abs(lon) > 0.0001)

private fun Location.toDvrLiveGpsFix(): DvrLiveGpsFix? {
    if (!isValidFixCoord(latitude, longitude)) return null
    return DvrLiveGpsFix(
        lat = latitude,
        lon = longitude,
        bearingDeg = if (hasBearing() && bearing.isFinite()) bearing.toDouble() else 0.0,
        speedKmh = if (hasSpeed() && speed.isFinite()) (speed * 3.6).toDouble().coerceAtLeast(0.0) else 0.0,
        altitudeMeters = if (hasAltitude() && altitude.isFinite()) altitude else 0.0,
        hasFix = true
    )
}

/**
 * Keeps the DVR cockpit half-map locked onto live GPS even when [TelemetryForegroundService]
 * is idle, persists last known coordinates, and triggers GPS-based offline map selection.
 */
@Composable
fun rememberEffectiveTelemetryForCockpit(telemetryState: LiveTelemetryState): LiveTelemetryState {
    val context = LocalContext.current
    var directFix by remember { mutableStateOf(DvrLiveGpsFix()) }

    DisposableEffect(context) {
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            return@DisposableEffect onDispose {}
        }

        val appCtx = context.applicationContext
        val client = LocationServices.getFusedLocationProviderClient(appCtx)
        val prefs = TelemetryPreferences(appCtx)
        var lastPersistMs = 0L

        fun applyLocation(loc: Location?) {
            val fix = loc?.toDvrLiveGpsFix() ?: return
            directFix = fix
            val now = System.currentTimeMillis()
            if (now - lastPersistMs >= 30_000L) {
                lastPersistMs = now
                runCatching {
                    prefs.saveLastKnownGps(fix.lat, fix.lon)
                }
                @Suppress("OPT_IN_USAGE")
                GlobalScope.launch(Dispatchers.IO) {
                    runCatching {
                        KurveAppCoordinator.getInstance(appCtx)
                            .offlineMapManager
                            .autoSelectMapsforgeMapForLocation(fix.lat, fix.lon)
                    }
                }
            }
        }

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                applyLocation(result.lastLocation)
            }
        }

        runCatching {
            client.lastLocation.addOnSuccessListener { loc ->
                if (loc != null) {
                    applyLocation(loc)
                } else {
                    val lm = appCtx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                    val fallback = runCatching { lm?.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
                        ?: runCatching { lm?.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER) }.getOrNull()
                    applyLocation(fallback)
                }
            }
            val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2_000L)
                .setMinUpdateIntervalMillis(1_000L)
                .build()
            client.requestLocationUpdates(req, callback, Looper.getMainLooper())
        }

        onDispose {
            runCatching { client.removeLocationUpdates(callback) }
        }
    }

    val serviceHasFix = isValidFixCoord(telemetryState.latitude, telemetryState.longitude)
    return if (serviceHasFix || !directFix.hasFix) {
        telemetryState
    } else {
        telemetryState.copy(
            latitude = directFix.lat,
            longitude = directFix.lon,
            bearingDeg = if (directFix.bearingDeg != 0.0) directFix.bearingDeg else telemetryState.bearingDeg,
            currentSpeedKmh = maxOf(telemetryState.currentSpeedKmh, directFix.speedKmh),
            altitudeMeters = if (directFix.altitudeMeters != 0.0) directFix.altitudeMeters else telemetryState.altitudeMeters
        )
    }
}
