package com.motogeek.telemetry.service

import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import com.motogeek.telemetry.domain.sync.DriveSyncScheduler
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tracks whether any app Activity is currently in the started (foreground) state
 * and clears app-open-only notification channels when the app returns to background.
 */
object AppForegroundTracker : Application.ActivityLifecycleCallbacks {
    private val APP_OPEN_ONLY_CHANNEL_IDS = setOf(
        "maintenance_digest_quiet_v2",
        "bt_vehicle_autostart_quiet_v2",
        "maintenance_alerts",
        "bt_vehicle_autostart"
    )

    private val registered = AtomicBoolean(false)
    private val startedCount = AtomicInteger(0)

    val isAppInForeground: Boolean
        get() = startedCount.get() > 0

    fun register(application: Application) {
        if (registered.compareAndSet(false, true)) {
            application.registerActivityLifecycleCallbacks(this)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityStarted(activity: Activity) {
        val prev = startedCount.getAndIncrement()
        if (prev == 0) {
            runCatching {
                DriveSyncScheduler.quickSync(activity.applicationContext)
            }
        }
    }

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) {
        val prev = startedCount.getAndUpdate { count -> (count - 1).coerceAtLeast(0) }
        val remaining = (prev - 1).coerceAtLeast(0)
        if (prev > 0 && remaining == 0) {
            val appCtx = activity.applicationContext
            runCatching {
                if (TelemetryPreferences(appCtx).notificationsOnlyWhenAppOpen) {
                    cancelAppOpenOnlyNotifications(appCtx)
                }
            }
            runCatching {
                DriveSyncScheduler.quickSync(appCtx)
            }
        }
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit

    private fun cancelAppOpenOnlyNotifications(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.activeNotifications.forEach { sbn ->
            if (!sbn.isOngoing && sbn.notification.channelId in APP_OPEN_ONLY_CHANNEL_IDS) {
                manager.cancel(sbn.tag, sbn.id)
            }
        }
    }
}
