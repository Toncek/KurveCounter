package com.motogeek.telemetry.launcher

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.motogeek.telemetry.service.TelemetryForegroundService
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Launches Google Maps turn-by-turn navigation while persisting a crash/ACC-safe
 * [GoogleMapsNavSnapshot] in [FastResumeStateStore] before leaving the launcher surface.
 */
object GoogleMapsNavLauncher {
    const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"
    const val MODE_TWO_WHEELER = "l"
    const val MODE_DRIVING = "d"

    fun sanitizeTravelMode(travelMode: String?): String =
        if (travelMode?.trim()?.lowercase() == MODE_DRIVING) MODE_DRIVING else MODE_TWO_WHEELER

    fun buildNavigationUriString(
        destLat: Double?,
        destLon: Double?,
        destQuery: String?,
        travelMode: String = MODE_TWO_WHEELER
    ): String? {
        val mode = sanitizeTravelMode(travelMode)
        if (isValidCoord(destLat, destLon)) {
            return "google.navigation:q=$destLat,$destLon&mode=$mode"
        }
        val query = destQuery?.trim().orEmpty()
        if (query.isNotEmpty()) {
            return "google.navigation:q=${encodeQueryComponent(query)}&mode=$mode"
        }
        return null
    }

    fun launchTurnByTurn(
        context: Context,
        destLat: Double? = null,
        destLon: Double? = null,
        destQuery: String = "",
        travelMode: String = MODE_TWO_WHEELER
    ): Boolean {
        val appCtx = context.applicationContext
        val mode = sanitizeTravelMode(travelMode)
        val trimmedQuery = destQuery.trim()
        val nowMs = System.currentTimeMillis()

        val mapsSnapshot = GoogleMapsNavSnapshot(
            destLat = destLat?.takeIf { isValidCoord(it, destLon) },
            destLon = destLon?.takeIf { isValidCoord(destLat, it) },
            destQuery = trimmedQuery,
            travelMode = mode,
            lastObservedMs = nowMs
        )

        FastResumeStateStore.updateAndPersistSync(appCtx) { snap ->
            snap.copy(
                savedWallMs = nowMs,
                activeNavEngine = ActiveNavEngine.GOOGLE_MAPS,
                activeUiSurface = ActiveUiSurface.GOOGLE_MAPS,
                googleMapsNav = mapsSnapshot
            )
        }
        TelemetryForegroundService.recordExternalForegroundLaunch(appCtx, GOOGLE_MAPS_PACKAGE)

        val uriString = buildNavigationUriString(destLat, destLon, trimmedQuery, mode)
        if (uriString != null) {
            val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
                setPackage(GOOGLE_MAPS_PACKAGE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                appCtx.startActivity(navIntent)
                return true
            } catch (_: ActivityNotFoundException) {
                // Fall back to opening Google Maps launcher activity below.
            } catch (_: Exception) {
                return false
            }
        }

        val fallbackIntent = appCtx.packageManager.getLaunchIntentForPackage(GOOGLE_MAPS_PACKAGE)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return false

        return try {
            appCtx.startActivity(fallbackIntent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun isValidCoord(lat: Double?, lon: Double?): Boolean =
        lat != null && lon != null &&
            lat.isFinite() && lon.isFinite() &&
            lat in -90.0..90.0 && lon in -180.0..180.0 &&
            !(abs(lat) < 0.0001 && abs(lon) < 0.0001)

    private fun encodeQueryComponent(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}
