package com.motogeek.telemetry.worker

import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.motogeek.telemetry.domain.maintenance.MaintenanceNotificationPolicy
import com.motogeek.telemetry.domain.sync.DriveSyncScheduler
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.theme.AppLang

/**
 * Handles inline snooze ("sleep") notification actions for individual maintenance tasks
 * and per-bike group summaries.
 */
class MaintenanceSnoozeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val prefs = TelemetryPreferences(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        val bikeId = intent.getStringExtra(EXTRA_BIKE_ID).orEmpty()
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, 0)
        val summaryNotifId = intent.getIntExtra(EXTRA_SUMMARY_NOTIF_ID, 0)
        val days = intent.getIntExtra(EXTRA_DAYS, 1).coerceIn(1, 365)

        when (action) {
            ACTION_SNOOZE_TASK -> {
                val taskKey = intent.getStringExtra(EXTRA_TASK_KEY)?.takeIf { it.isNotBlank() } ?: return
                val currentMap = MaintenanceNotificationPolicy.parseSnoozeMap(prefs.maintenanceTaskSnoozeUntilJson)
                val updatedMap = MaintenanceNotificationPolicy.snoozeForDays(currentMap, taskKey, days)
                prefs.maintenanceTaskSnoozeUntilJson = MaintenanceNotificationPolicy.serializeSnoozeMap(updatedMap)

                if (manager != null) {
                    if (notifId != 0) {
                        manager.cancel(notifId)
                    }
                    if (summaryNotifId != 0 && !hasRemainingGroupChildren(manager, bikeId, notifId, summaryNotifId)) {
                        manager.cancel(summaryNotifId)
                    }
                }
            }

            ACTION_SNOOZE_ALL -> {
                val taskKeys = intent.getStringArrayListExtra(EXTRA_TASK_KEYS).orEmpty()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                if (taskKeys.isEmpty()) return

                var updatedMap = MaintenanceNotificationPolicy.parseSnoozeMap(prefs.maintenanceTaskSnoozeUntilJson)
                val nowMs = System.currentTimeMillis()
                for (key in taskKeys) {
                    updatedMap = MaintenanceNotificationPolicy.snoozeForDays(updatedMap, key, days, nowMs)
                }
                prefs.maintenanceTaskSnoozeUntilJson = MaintenanceNotificationPolicy.serializeSnoozeMap(updatedMap, nowMs)

                if (manager != null) {
                    if (notifId != 0) manager.cancel(notifId)
                    if (summaryNotifId != 0) manager.cancel(summaryNotifId)
                    if (bikeId.isNotBlank()) {
                        val groupKey = MaintenanceCheckWorker.groupKey(bikeId)
                        manager.activeNotifications.forEach { sbn ->
                            if (!sbn.isOngoing && sbn.notification.group == groupKey) {
                                manager.cancel(sbn.tag, sbn.id)
                            }
                        }
                    }
                }
            }

            else -> return
        }

        DriveSyncScheduler.syncNow(context.applicationContext)

        val lang = AppLang.fromCode(prefs.appLanguageCode)
        val message = lang.pick(
            en = "Sleeping for ${days}d",
            sk = "Uspané na $days dní",
            th = "พักการแจ้งเตือน $days วัน"
        )
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    private fun hasRemainingGroupChildren(
        manager: NotificationManager,
        bikeId: String,
        cancelledNotifId: Int,
        summaryNotifId: Int
    ): Boolean {
        val groupKey = if (bikeId.isNotBlank()) {
            MaintenanceCheckWorker.groupKey(bikeId)
        } else {
            manager.activeNotifications.firstOrNull { it.id == summaryNotifId }?.notification?.group
        }
        if (groupKey.isNullOrBlank()) return false

        return manager.activeNotifications.any { sbn ->
            !sbn.isOngoing &&
                sbn.id != cancelledNotifId &&
                sbn.id != summaryNotifId &&
                (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 &&
                sbn.notification.group == groupKey
        }
    }

    companion object {
        const val ACTION_SNOOZE_TASK = "com.motogeek.telemetry.ACTION_SNOOZE_MAINTENANCE_TASK"
        const val ACTION_SNOOZE_ALL = "com.motogeek.telemetry.ACTION_SNOOZE_MAINTENANCE_ALL"

        const val EXTRA_BIKE_ID = "extra_bike_id"
        const val EXTRA_TASK_KEY = "extra_task_key"
        const val EXTRA_TASK_KEYS = "extra_task_keys"
        const val EXTRA_DAYS = "extra_days"
        const val EXTRA_NOTIF_ID = "extra_notif_id"
        const val EXTRA_SUMMARY_NOTIF_ID = "extra_summary_notif_id"
    }
}
