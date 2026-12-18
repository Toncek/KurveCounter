package com.motogeek.telemetry.domain.sync

import android.content.Context
import android.content.Intent
import androidx.room.InvalidationTracker
import androidx.work.*
import com.motogeek.telemetry.data.local.MotoGeekDatabase
import com.motogeek.telemetry.domain.backup.GoogleAuthManager
import com.motogeek.telemetry.worker.GarageSyncWorker
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

enum class DriveSyncPhase { IDLE, WAITING, SYNCING, SYNCED, NEEDS_PERMISSION, ACCOUNT_MISMATCH, ERROR }
data class DriveSyncStatus(
    val account: String? = null,
    val phase: DriveSyncPhase = DriveSyncPhase.IDLE,
    val message: String? = null,
    val authorizationIntent: Intent? = null
)

object DriveSyncScheduler {
    private const val WORK_NAME = "garage-google-account-sync"
    private const val PERIODIC_WORK_NAME = "garage-google-account-sync-periodic"
    @Volatile private var applyingRemoteSync = false
    private val mutableStatus = MutableStateFlow(DriveSyncStatus())
    val status = mutableStatus.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pendingChange: Job? = null
    private var observer: InvalidationTracker.Observer? = null

    fun setApplyingRemoteSync(active: Boolean) { applyingRemoteSync = active }

    @Synchronized fun observeChanges(context: Context) {
        if (observer != null) return
        val app = context.applicationContext
        val observedTables = garageSyncTables
            .filterNot { it.name == "telemetry_track_points" }
            .map { it.name }
            .toTypedArray()
        observer = object : InvalidationTracker.Observer(observedTables) {
            override fun onInvalidated(tables: Set<String>) {
                if (applyingRemoteSync) return
                scheduleDebouncedSync(app)
            }
        }.also { MotoGeekDatabase.getDatabase(app).invalidationTracker.addObserver(it) }
    }

    fun notifySettingsChanged(context: Context) {
        val app = context.applicationContext
        val prefs = com.motogeek.telemetry.service.TelemetryPreferences(app)
        if (!prefs.autoSyncGarageAndRoutes) return
        if (GoogleAuthManager(app).getSignedInAccount()?.email == null) return
        scheduleDebouncedSync(app)
    }

    private fun scheduleDebouncedSync(app: Context) {
        synchronized(DriveSyncScheduler) {
            pendingChange?.cancel()
            pendingChange = scope.launch {
                delay(5_000)
                // Append one trailing pass if edits arrived during a running upload.
                enqueue(app, afterCurrent = true)
            }
        }
    }

    fun enqueue(context: Context, afterCurrent: Boolean = false) {
        val prefs = com.motogeek.telemetry.service.TelemetryPreferences(context)
        if (!prefs.autoSyncGarageAndRoutes) return
        val email = GoogleAuthManager(context).getSignedInAccount()?.email ?: return
        val current = mutableStatus.value
        if (current.account != email || current.phase !in setOf(DriveSyncPhase.SYNCING, DriveSyncPhase.NEEDS_PERMISSION)) {
            mutableStatus.value = DriveSyncStatus(email, DriveSyncPhase.WAITING)
        }
        val netType = if (prefs.syncWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request = OneTimeWorkRequestBuilder<GarageSyncWorker>()
            .setInputData(workDataOf("account" to email))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(netType).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME,
            if (afterCurrent) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP, request)
    }

    fun syncNow(context: Context) {
        val email = GoogleAuthManager(context).getSignedInAccount()?.email ?: return
        val prefs = com.motogeek.telemetry.service.TelemetryPreferences(context)
        val netType = if (prefs.syncWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val current = mutableStatus.value
        if (current.account != email || current.phase != DriveSyncPhase.SYNCING) {
            mutableStatus.value = DriveSyncStatus(email, DriveSyncPhase.WAITING)
        }
        val request = OneTimeWorkRequestBuilder<GarageSyncWorker>()
            .setInputData(workDataOf("account" to email))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(netType).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun schedulePeriodic(context: Context, replaceExisting: Boolean = false) {
        val app = context.applicationContext
        val prefs = com.motogeek.telemetry.service.TelemetryPreferences(app)
        if (!prefs.autoSyncGarageAndRoutes) {
            WorkManager.getInstance(app).cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }
        val email = GoogleAuthManager(app).getSignedInAccount()?.email ?: return
        val netType = if (prefs.syncWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request = PeriodicWorkRequestBuilder<GarageSyncWorker>(15, TimeUnit.MINUTES)
            .setInputData(workDataOf("account" to email))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(netType).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            if (replaceExisting) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun report(value: DriveSyncStatus) { mutableStatus.value = value }

    @Synchronized fun cancel(context: Context) {
        pendingChange?.cancel()
        pendingChange = null
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(WORK_NAME)
        wm.cancelUniqueWork(PERIODIC_WORK_NAME)
        mutableStatus.value = DriveSyncStatus()
    }
}
