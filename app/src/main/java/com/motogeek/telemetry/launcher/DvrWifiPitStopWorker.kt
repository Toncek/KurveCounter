package com.motogeek.telemetry.launcher

import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.motogeek.telemetry.R
import com.motogeek.telemetry.domain.backup.GoogleAuthManager
import com.motogeek.telemetry.domain.sync.DriveSyncManager
import com.motogeek.telemetry.domain.sync.SyncMode
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.service.TelemetryForegroundService
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.worker.AutoWifiOfflineSyncScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure policy deciding whether Wi-Fi pit-stop should wake companion apps for background sync.
 */
object DvrPitStopPolicy {
    const val WAKE_COOLDOWN_MS = 6L * 3600_000L
    const val MAX_STATIONARY_SPEED_KMH = 2.0

    fun shouldWakeCompanionApps(
        isOnUnmeteredWifi: Boolean,
        isRiding: Boolean,
        speedKmh: Double,
        lastWakeMs: Long,
        nowMs: Long,
        force: Boolean
    ): Boolean {
        if (!isOnUnmeteredWifi || isRiding || !speedKmh.isFinite() || speedKmh > MAX_STATIONARY_SPEED_KMH) {
            return false
        }
        if (force) return true
        return (nowMs - lastWakeMs) >= WAKE_COOLDOWN_MS
    }
}

data class DvrPitStopStatus(
    val running: Boolean = false,
    val lastCompletedAtMs: Long = 0L,
    val summary: String = ""
)

object DvrWifiPitStopScheduler {
    private const val PERIODIC_WORK_NAME = "dvr_wifi_pitstop_periodic"
    private const val ONE_TIME_WORK_NAME = "dvr_wifi_pitstop_now"
    private const val AUTO_WIFI_DEBOUNCE_MS = 15L * 60_000L
    internal const val KEY_FORCE = "force"

    private val wifiObserverRegistered = AtomicBoolean(false)
    @Volatile
    private var lastAutoEnqueueElapsedMs = -AUTO_WIFI_DEBOUNCE_MS

    private val _status = MutableStateFlow(DvrPitStopStatus())
    val status: StateFlow<DvrPitStopStatus> = _status.asStateFlow()

    internal fun updateStatus(transform: (DvrPitStopStatus) -> DvrPitStopStatus) {
        _status.update(transform)
    }

    fun schedulePeriodic(context: Context) {
        val appCtx = context.applicationContext
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .build()
        val request = PeriodicWorkRequestBuilder<DvrWifiPitStopWorker>(4, TimeUnit.HOURS)
            .setInitialDelay(4, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(appCtx).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
        registerWifiConnectObserver(appCtx)
    }

    fun enqueueNow(context: Context, force: Boolean = false) {
        val appCtx = context.applicationContext
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .build()
        val request = OneTimeWorkRequestBuilder<DvrWifiPitStopWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(KEY_FORCE to force))
            .build()
        WorkManager.getInstance(appCtx).enqueueUniqueWork(
            ONE_TIME_WORK_NAME,
            if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun enqueueOffloadOnlyIfOnWifi(context: Context) {
        val appCtx = context.applicationContext
        if (!DvrDriveVideoOffloader.isOnUnmeteredWifi(appCtx)) return
        val telemetry = TelemetryForegroundService.state.value
        if (telemetry.isRiding ||
            !telemetry.currentSpeedKmh.isFinite() ||
            telemetry.currentSpeedKmh > DvrPitStopPolicy.MAX_STATIONARY_SPEED_KMH
        ) {
            return
        }
        // CHG-036: Never trigger within 3 minutes of cold boot or under thermal/RAM pressure.
        if (!DvrHardwareGuard.evaluate(DvrHardwareGuard.readSnapshot(appCtx), force = false).allowed) {
            return
        }
        val nowElapsed = SystemClock.elapsedRealtime()
        if ((nowElapsed - lastAutoEnqueueElapsedMs) < AUTO_WIFI_DEBOUNCE_MS) return
        lastAutoEnqueueElapsedMs = nowElapsed
        enqueueNow(appCtx, force = false)
    }

    private fun registerWifiConnectObserver(appCtx: Context) {
        if (!wifiObserverRegistered.compareAndSet(false, true)) return
        runCatching {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(
                request,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        enqueueOffloadOnlyIfOnWifi(appCtx)
                    }
                }
            )
        }
    }
}

/**
 * Coordinates Wi-Fi pit-stop syncs (Drive, offline maps/POIs, and companion app cache warmups).
 */
class DvrWifiPitStopWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val appCtx = applicationContext
        val force = inputData.getBoolean(DvrWifiPitStopScheduler.KEY_FORCE, false)

        if (!NetworkPolicyGuard.isConnectedToWifi(appCtx)) {
            return Result.retry()
        }

        DvrWifiPitStopScheduler.updateStatus { it.copy(running = true) }
        var summary = if (force) "Queued Drive & offline Wi-Fi sync" else "Queued Drive Wi-Fi sync"
        try {
            val syncPrefs = TelemetryPreferences(appCtx)
            val signedInEmail = GoogleAuthManager(appCtx).getSignedInAccount()?.email
            if (!syncPrefs.fullOfflineMode &&
                (force || syncPrefs.autoSyncGarageAndRoutes) &&
                !signedInEmail.isNullOrBlank() &&
                !TelemetryForegroundService.state.value.isRiding
            ) {
                runCatching { DriveSyncManager(appCtx).sync(signedInEmail, SyncMode.FULL_WIFI) }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        Log.w(TAG, "Full Wi-Fi Drive sync failed in DvrWifiPitStopWorker", err)
                    }
            }

            val hw = DvrHardwareGuard.readSnapshot(appCtx)
            val hwDecision = DvrHardwareGuard.evaluate(hw, force = force)
            if (!hwDecision.allowed) {
                summary = "Deferred (${hwDecision.reason})"
                return Result.success()
            }

            if (force) {
                AutoWifiOfflineSyncScheduler.enqueueImmediateIfOnWifi(appCtx, force = true)
            }

            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lastWakeMs = prefs.getLong(KEY_LAST_PITSTOP_MS, 0L)
            val nowMs = System.currentTimeMillis()
            val telemetry = TelemetryForegroundService.state.value
            val unmeteredWifi = isOnUnmeteredWifi(appCtx)

            val driveResult = if (!telemetry.isRiding &&
                telemetry.currentSpeedKmh.isFinite() &&
                telemetry.currentSpeedKmh <= DvrPitStopPolicy.MAX_STATIONARY_SPEED_KMH
            ) {
                promoteToForegroundSafely()
                DvrDriveVideoOffloader.offloadLockedVideosToDrive(
                    appCtx,
                    maxClips = if (force) 4 else 2,
                    force = force
                )
            } else {
                DvrDriveOffloadResult()
            }

            if (driveResult.storageQuotaExceeded) {
                summary = driveResult.storageQuotaAlert ?: driveResult.message
                return Result.failure()
            }
            if (driveResult.retryableFailure) {
                summary = driveResult.message
                return Result.retry()
            }
            val driveUploadedCount = driveResult.uploadedCount

            var warmedCompanion = false
            var abortedForRide = false

            if (DvrPitStopPolicy.shouldWakeCompanionApps(
                    isOnUnmeteredWifi = unmeteredWifi,
                    isRiding = telemetry.isRiding,
                    speedKmh = telemetry.currentSpeedKmh,
                    lastWakeMs = lastWakeMs,
                    nowMs = nowMs,
                    force = force
                )
            ) {
                val rawIndex = prefs.getInt(KEY_COMPANION_INDEX, 0)
                val targetIndex = DvrHardwareGuard.nextCompanionIndex(rawIndex, COMPANION_PACKAGES.size)
                val nextIndex = DvrHardwareGuard.advanceCompanionIndex(targetIndex, COMPANION_PACKAGES.size)
                val targetPkg = COMPANION_PACKAGES[targetIndex]

                prefs.edit()
                    .putLong(KEY_LAST_PITSTOP_MS, nowMs)
                    .putInt(KEY_COMPANION_INDEX, nextIndex)
                    .commit()

                val launchIntent = appCtx.packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (launchIntent != null) {
                    val launched = runCatching {
                        appCtx.startActivity(launchIntent)
                        true
                    }.getOrDefault(false)
                    if (launched) {
                        warmedCompanion = true
                        abortedForRide = waitOrAbortOnRide(COMPANION_WAKE_WINDOW_MS)
                        if (force) {
                            bringMainActivityForward(appCtx)
                        }
                    }
                }
            }

            var remuxedCount = 0
            if (abortedForRide) {
                summary = if (driveUploadedCount > 0) {
                    "Uploaded $driveUploadedCount Drive clip(s); companion wake aborted: riding started"
                } else {
                    "Companion wake aborted: riding started"
                }
            } else {
                val shouldAttemptRemux = force || (!warmedCompanion && !TelemetryForegroundService.state.value.isRiding)
                if (shouldAttemptRemux) {
                    val remuxDecision = DvrHardwareGuard.evaluate(
                        DvrHardwareGuard.readSnapshot(appCtx),
                        force = force
                    )
                    if (remuxDecision.allowed) {
                        remuxedCount = withContext(Dispatchers.IO) {
                            runCatching { DvrVideoRemuxer.remuxRecentLockedClips(appCtx, maxCount = 1) }
                                .getOrDefault(0)
                        }
                    }
                }

                val summaryParts = mutableListOf<String>()
                if (driveUploadedCount > 0) {
                    summaryParts += "Drive +$driveUploadedCount clip${if (driveUploadedCount == 1) "" else "s"}"
                }
                if (remuxedCount > 0) {
                    summaryParts += "Remuxed $remuxedCount clip"
                }
                if (warmedCompanion) {
                    summaryParts += "Warmed 1 companion app"
                }
                summary = when {
                    summaryParts.isNotEmpty() -> summaryParts.joinToString(" • ")
                    force -> "Queued Drive & offline Wi-Fi sync"
                    else -> "Queued Drive Wi-Fi sync"
                }
            }
        } finally {
            val completedAt = System.currentTimeMillis()
            DvrWifiPitStopScheduler.updateStatus {
                DvrPitStopStatus(
                    running = false,
                    lastCompletedAtMs = completedAt,
                    summary = summary
                )
            }
        }
        return Result.success()
    }

    private suspend fun promoteToForegroundSafely() {
        try {
            setForeground(createForegroundInfo())
        } catch (e: IllegalStateException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            ) {
                Log.w(TAG, "Foreground promotion skipped on API 31+: ${e.message}")
            } else {
                Log.w(TAG, "Foreground promotion unavailable: ${e.message}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Foreground promotion failed: ${e.message}")
        }
    }

    private fun createForegroundInfo(): ForegroundInfo {
        ensureNotificationChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("MotoDVR Wi-Fi Pit-Stop")
            .setContentText("Offloading locked DVR clips to Google Drive")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "DVR Wi-Fi Pit-Stop Upload",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }
    }

    private suspend fun waitOrAbortOnRide(durationMs: Long): Boolean {
        val stepMs = 1_000L
        var elapsed = 0L
        while (elapsed < durationMs) {
            delay(stepMs)
            elapsed += stepMs
            val live = TelemetryForegroundService.state.value
            if (live.isRiding || live.currentSpeedKmh > DvrPitStopPolicy.MAX_STATIONARY_SPEED_KMH) {
                return true
            }
        }
        return false
    }

    private fun bringMainActivityForward(context: Context) {
        val intent = Intent().apply {
            setClassName(context.packageName, "com.motogeek.telemetry.MainActivity")
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        runCatching { context.startActivity(intent) }
    }

    private fun isOnUnmeteredWifi(context: Context): Boolean {
        if (!NetworkPolicyGuard.isConnectedToWifi(context)) return false
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) || !cm.isActiveNetworkMetered)
        }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "DvrWifiPitStopWorker"
        private const val CHANNEL_ID = "dvr_pitstop_drive_sync"
        private const val FOREGROUND_NOTIFICATION_ID = 4208
        private const val PREFS_NAME = "dvr_pitstop_prefs"
        private const val KEY_LAST_PITSTOP_MS = "last_pitstop_ms"
        private const val KEY_COMPANION_INDEX = "companion_index"
        private const val COMPANION_WAKE_WINDOW_MS = 12_000L

        private val COMPANION_PACKAGES = listOf(
            "com.google.android.apps.maps",
            "com.spotify.music",
            "com.audioteka",
            "ak.alizandro.smartaudiobookplayer"
        )
    }
}
