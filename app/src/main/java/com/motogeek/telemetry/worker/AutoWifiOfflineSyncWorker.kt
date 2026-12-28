package com.motogeek.telemetry.worker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.android.gms.location.LocationServices
import com.motogeek.telemetry.BuildConfig
import com.motogeek.telemetry.domain.backup.GoogleAuthManager
import com.motogeek.telemetry.domain.maps.MapLibreInitializer
import com.motogeek.telemetry.domain.maps.MapVisualTheme
import com.motogeek.telemetry.domain.maps.PersistentStorageManager
import com.motogeek.telemetry.domain.navigation.KurveAppCoordinator
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.routing.BrouterSegmentManager
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.sync.DriveSyncManager
import com.motogeek.telemetry.domain.sync.SyncMode
import com.motogeek.telemetry.launcher.DvrHardwareGuard
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.service.TelemetryForegroundService
import com.motogeek.telemetry.service.TelemetryPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.cos

data class OfflineAreaBounds(
    val north: Double,
    val south: Double,
    val east: Double,
    val west: Double
)

/**
 * Pure policy helpers for background Wi-Fi offline map + POI + vault caching.
 */
object AutoWifiOfflineSyncPolicy {
    const val MIN_MOVE_METERS = 15_000.0
    const val COOLDOWN_MS = 24L * 60L * 60L * 1000L
    const val DEFAULT_MAP_RADIUS_KM = 40.0

    fun isValidLocation(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() && lat in -85.0..85.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

    fun shouldRun(
        currentLat: Double,
        currentLon: Double,
        lastLat: Double,
        lastLon: Double,
        lastCompletedAtMs: Long,
        nowMs: Long,
        hasVectorBackup: Boolean,
        hasPoiCache: Boolean,
        force: Boolean = false
    ): Boolean {
        if (!isValidLocation(currentLat, currentLon)) return false
        if (force) return true
        if (!hasVectorBackup || !hasPoiCache) return true
        if (!isValidLocation(lastLat, lastLon) || lastCompletedAtMs <= 0L) return true
        if ((nowMs - lastCompletedAtMs) >= COOLDOWN_MS) return true
        val movedMeters = GeoUtils.distanceMeters(lastLat, lastLon, currentLat, currentLon)
        return movedMeters >= MIN_MOVE_METERS
    }

    fun computeAreaBounds(centerLat: Double, centerLon: Double, radiusKm: Double): OfflineAreaBounds {
        val safeRadiusKm = radiusKm.coerceIn(10.0, 120.0)
        val latDelta = safeRadiusKm / 111.32
        val cosLat = cos(Math.toRadians(centerLat)).coerceAtLeast(0.15)
        val lonDelta = safeRadiusKm / (111.32 * cosLat)
        return OfflineAreaBounds(
            north = (centerLat + latDelta).coerceIn(-85.0, 85.0),
            south = (centerLat - latDelta).coerceIn(-85.0, 85.0),
            east = (centerLon + lonDelta).coerceIn(-180.0, 180.0),
            west = (centerLon - lonDelta).coerceIn(-180.0, 180.0)
        )
    }
}

object AutoWifiOfflineSyncScheduler {
    private const val PERIODIC_WORK_NAME = "kurve_auto_wifi_offline_periodic"
    private const val ONE_TIME_WORK_NAME = "kurve_auto_wifi_offline_now"
    internal const val PREFS_NAME = "kurve_auto_offline_prefs"
    internal const val KEY_LAST_LAT = "last_lat"
    internal const val KEY_LAST_LON = "last_lon"
    internal const val KEY_LAST_AT_MS = "last_at_ms"
    internal const val KEY_FORCE = "force"

    @Volatile
    private var lastTriggerAttemptAtMs: Long = 0L

    fun schedulePeriodic(context: Context) {
        val appCtx = context.applicationContext
        val prefs = TelemetryPreferences(appCtx)
        if (!prefs.autoDownloadOfflineOnWifi) {
            WorkManager.getInstance(appCtx).cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .setRequiresBatteryNotLow(true)
            .build()
        val requestBuilder = PeriodicWorkRequestBuilder<AutoWifiOfflineSyncWorker>(12, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
        if (BuildConfig.IS_DVR_LAUNCHER) {
            requestBuilder.setInitialDelay(6, TimeUnit.HOURS)
        }
        val request = requestBuilder.build()
        val policy = if (BuildConfig.IS_DVR_LAUNCHER) {
            ExistingPeriodicWorkPolicy.UPDATE
        } else {
            ExistingPeriodicWorkPolicy.KEEP
        }
        WorkManager.getInstance(appCtx).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            policy,
            request
        )
    }

    fun enqueueImmediateIfOnWifi(context: Context, force: Boolean = false) {
        if (BuildConfig.IS_DVR_LAUNCHER && !force) return
        val appCtx = context.applicationContext
        val prefs = TelemetryPreferences(appCtx)
        if (!prefs.autoDownloadOfflineOnWifi || prefs.fullOfflineMode) return
        if (!NetworkPolicyGuard.isConnectedToWifi(appCtx)) return
        val now = System.currentTimeMillis()
        if (!force && (now - lastTriggerAttemptAtMs) < 60_000L) return
        lastTriggerAttemptAtMs = now

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .build()
        val request = OneTimeWorkRequestBuilder<AutoWifiOfflineSyncWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(KEY_FORCE to force))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(appCtx).enqueueUniqueWork(
            ONE_TIME_WORK_NAME,
            if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun cancelAll(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.cancelUniqueWork(PERIODIC_WORK_NAME)
        wm.cancelUniqueWork(ONE_TIME_WORK_NAME)
    }
}

/**
 * Background Wi-Fi worker that keeps the current location's offline vector map,
 * BRouter routing segment, and offline POI cache downloaded and saved to the Permanent Vault.
 */
class AutoWifiOfflineSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val appCtx = applicationContext
        val force = inputData.getBoolean(AutoWifiOfflineSyncScheduler.KEY_FORCE, false)
        val prefs = TelemetryPreferences(appCtx)
        if (!prefs.autoDownloadOfflineOnWifi || prefs.fullOfflineMode) {
            return Result.success()
        }
        if (!NetworkPolicyGuard.isConnectedToWifi(appCtx)) {
            return Result.retry()
        }
        if (BuildConfig.IS_DVR_LAUNCHER) {
            val decision = DvrHardwareGuard.evaluate(DvrHardwareGuard.readSnapshot(appCtx), force = force)
            if (!decision.allowed) {
                Log.i(TAG, "Auto Wi-Fi offline sync deferred by hardware guard: ${decision.reason}")
                return Result.success()
            }
        }
        // First thing on Wi-Fi (before BRouter / offline maps / POIs): full Drive sync when signed in and not riding.
        val email = GoogleAuthManager(appCtx).getSignedInAccount()?.email
        if (prefs.autoSyncGarageAndRoutes &&
            !email.isNullOrBlank() &&
            !TelemetryForegroundService.state.value.isRiding
        ) {
            runCatching { DriveSyncManager(appCtx).sync(email, SyncMode.FULL_WIFI) }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    Log.w(TAG, "Full Wi-Fi Drive sync failed in AutoWifiOfflineSyncWorker", err)
                }
        }

        val coordinator = KurveAppCoordinator.getInstance(appCtx)
        val (lat, lon) = resolveCurrentLocation(appCtx, coordinator, prefs) ?: return Result.success()
        if (!AutoWifiOfflineSyncPolicy.isValidLocation(lat, lon)) return Result.success()

        val statePrefs = appCtx.getSharedPreferences(AutoWifiOfflineSyncScheduler.PREFS_NAME, Context.MODE_PRIVATE)
        val lastLat = Double.fromBits(statePrefs.getLong(AutoWifiOfflineSyncScheduler.KEY_LAST_LAT, java.lang.Double.doubleToRawLongBits(Double.NaN)))
        val lastLon = Double.fromBits(statePrefs.getLong(AutoWifiOfflineSyncScheduler.KEY_LAST_LON, java.lang.Double.doubleToRawLongBits(Double.NaN)))
        val lastAtMs = statePrefs.getLong(AutoWifiOfflineSyncScheduler.KEY_LAST_AT_MS, 0L)

        val hasVectorVault = PersistentStorageManager.isValidSqliteHeader(PersistentStorageManager.vectorVaultDbFile(appCtx)) &&
            PersistentStorageManager.countRegionsInSqliteFile(PersistentStorageManager.vectorVaultDbFile(appCtx)) != 0
        val hasPoiCache = coordinator.osmFreeSearchClient.getDiskCacheStats().tileCount > 0

        val nowMs = System.currentTimeMillis()
        if (!AutoWifiOfflineSyncPolicy.shouldRun(
                currentLat = lat,
                currentLon = lon,
                lastLat = lastLat,
                lastLon = lastLon,
                lastCompletedAtMs = lastAtMs,
                nowMs = nowMs,
                hasVectorBackup = hasVectorVault,
                hasPoiCache = hasPoiCache
            )
        ) {
            return Result.success()
        }

        val poiRadiusKm = prefs.poiOfflineDownloadRadiusKm.coerceIn(15, 60)
        val mapRadiusKm = maxOf(poiRadiusKm.toDouble(), AutoWifiOfflineSyncPolicy.DEFAULT_MAP_RADIUS_KM)

        // 1. Ensure BRouter offline routing tile for current location
        runCatching {
            BrouterSegmentManager.ensureLocalDataForPoint(appCtx, lat, lon)
        }

        // 2. Download OpenFreeMap Liberty vector pack covering current location if not already covered
        val alreadyCovered = runCatching { hasCompletedVectorPackCovering(appCtx, lat, lon) }.getOrDefault(false)
        if (!alreadyCovered && NetworkPolicyGuard.isConnectedToWifi(appCtx)) {
            val bounds = AutoWifiOfflineSyncPolicy.computeAreaBounds(lat, lon, mapRadiusKm)
            val regionLabel = String.format(Locale.US, "Auto Local Area (%.2f, %.2f)", lat, lon)
            withContext(Dispatchers.Main) {
                coordinator.offlineMapManager.startNativeTilePyramidDownload(
                    regionName = regionLabel,
                    north = bounds.north,
                    south = bounds.south,
                    east = bounds.east,
                    west = bounds.west,
                    minZoom = 5.0,
                    maxZoom = 13.0,
                    theme = MapVisualTheme.DAY,
                    styleUrlOverride = "https://tiles.openfreemap.org/styles/liberty",
                    forceRedownload = false
                )
            }
            // Wait up to 90s for vector tiles to finish so we can snapshot into the Permanent Vault
            waitForVectorCoverage(appCtx, lat, lon, timeoutMs = 90_000L)
        }

        // 3. Download offline POIs for current location across all categories
        if (NetworkPolicyGuard.isConnectedToWifi(appCtx)) {
            runCatching {
                coordinator.osmFreeSearchClient.downloadPoisForMapArea(
                    centerLat = lat,
                    centerLon = lon,
                    radiusMeters = poiRadiusKm * 1000,
                    categories = OsmPoiCategory.entries
                )
            }
        }

        // 4. Save both vector map database and POI cache archive to Internal Vault + MediaStore + Permanent SAF folder
        withContext(Dispatchers.IO) {
            runCatching { PersistentStorageManager.backupVectorDatabaseToVault(appCtx) }
            runCatching { PersistentStorageManager.backupPoiCacheToVault(appCtx) }
        }

        statePrefs.edit()
            .putLong(AutoWifiOfflineSyncScheduler.KEY_LAST_LAT, java.lang.Double.doubleToRawLongBits(lat))
            .putLong(AutoWifiOfflineSyncScheduler.KEY_LAST_LON, java.lang.Double.doubleToRawLongBits(lon))
            .putLong(AutoWifiOfflineSyncScheduler.KEY_LAST_AT_MS, System.currentTimeMillis())
            .apply()

        Log.i(TAG, "Auto Wi-Fi offline sync completed for %.4f, %.4f".format(Locale.US, lat, lon))
        return Result.success()
    }

    private suspend fun resolveCurrentLocation(
        context: Context,
        coordinator: KurveAppCoordinator,
        prefs: TelemetryPreferences
    ): Pair<Double, Double>? {
        val live = coordinator.liveTelemetryState.value
        if (AutoWifiOfflineSyncPolicy.isValidLocation(live.latitude, live.longitude)) {
            return live.latitude to live.longitude
        }
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            val loc = withTimeoutOrNull(4_000L) {
                runCatching {
                    LocationServices.getFusedLocationProviderClient(context).lastLocation.await()
                }.getOrNull()
            }
            if (loc != null && AutoWifiOfflineSyncPolicy.isValidLocation(loc.latitude, loc.longitude)) {
                prefs.saveLastKnownGps(loc.latitude, loc.longitude)
                return loc.latitude to loc.longitude
            }
        }
        val savedLat = prefs.lastKnownGpsLat
        val savedLon = prefs.lastKnownGpsLon
        return if (AutoWifiOfflineSyncPolicy.isValidLocation(savedLat, savedLon)) {
            savedLat to savedLon
        } else {
            null
        }
    }

    private suspend fun waitForVectorCoverage(context: Context, lat: Double, lon: Double, timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            delay(3_000L)
            if (runCatching { hasCompletedVectorPackCovering(context, lat, lon) }.getOrDefault(false)) {
                return
            }
            if (!NetworkPolicyGuard.isConnectedToWifi(context)) return
        }
    }

    private suspend fun hasCompletedVectorPackCovering(context: Context, lat: Double, lon: Double): Boolean {
        return withTimeoutOrNull(8_000L) {
            withContext(Dispatchers.Main) {
                MapLibreInitializer.ensureInitialized(context)
                val target = LatLng(lat, lon)
                suspendCancellableCoroutine { cont ->
                    OfflineManager.getInstance(context).listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
                        override fun onList(offlineRegions: Array<OfflineRegion>?) {
                            val matching = offlineRegions.orEmpty().filter { region ->
                                val def = region.definition as? OfflineTilePyramidRegionDefinition ?: return@filter false
                                def.bounds?.contains(target) == true
                            }
                            if (matching.isEmpty()) {
                                if (cont.isActive) cont.resume(false)
                                return
                            }
                            var remaining = matching.size
                            var anyComplete = false
                            for (region in matching) {
                                region.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                                    override fun onStatus(status: OfflineRegionStatus?) {
                                        if (status?.isComplete == true) {
                                            anyComplete = true
                                        }
                                        remaining--
                                        if (remaining <= 0 && cont.isActive) {
                                            cont.resume(anyComplete)
                                        }
                                    }

                                    override fun onError(error: String?) {
                                        remaining--
                                        if (remaining <= 0 && cont.isActive) {
                                            cont.resume(anyComplete)
                                        }
                                    }
                                })
                            }
                        }

                        override fun onError(error: String) {
                            if (cont.isActive) cont.resume(false)
                        }
                    })
                }
            }
        } ?: false
    }

    companion object {
        private const val TAG = "AutoWifiOfflineSync"
    }
}
