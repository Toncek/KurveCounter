package com.motogeek.telemetry

import android.app.Application
import android.content.ComponentCallbacks2
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.ExistingPeriodicWorkPolicy
import com.motogeek.telemetry.domain.maps.MapsforgeTileServer
import com.motogeek.telemetry.service.AppForegroundTracker
import com.motogeek.telemetry.worker.AutoWifiOfflineSyncScheduler
import com.motogeek.telemetry.worker.MaintenanceCheckWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class MotoGeekApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppForegroundTracker.register(this)
        if (BuildConfig.IS_DVR_LAUNCHER) {
            com.motogeek.telemetry.launcher.FastResumeStateStore.prewarmAsync(this)
        }
        com.motogeek.telemetry.domain.navigation.KurveAppCoordinator.getInstance(this)
        com.motogeek.telemetry.domain.sync.DriveSyncScheduler.observeChanges(this)
        com.motogeek.telemetry.domain.sync.DriveSyncScheduler.registerNetworkObserver(this)
        val appContext = applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            delay(12_000L)
            AutoWifiOfflineSyncScheduler.schedulePeriodic(appContext)
            if (!BuildConfig.IS_DVR_LAUNCHER) {
                AutoWifiOfflineSyncScheduler.enqueueImmediateIfOnWifi(appContext)
            }

            // Schedule daily maintenance checks
            val workRequest = PeriodicWorkRequestBuilder<MaintenanceCheckWorker>(24, TimeUnit.HOURS)
                .build()

            WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
                "MaintenanceCheckWork",
                ExistingPeriodicWorkPolicy.KEEP,
                workRequest
            )
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            MapsforgeTileServer.trimAllMemoryCaches()
        }
    }
}
