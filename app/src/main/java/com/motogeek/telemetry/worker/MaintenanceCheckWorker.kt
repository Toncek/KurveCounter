package com.motogeek.telemetry.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.motogeek.telemetry.MainActivity
import com.motogeek.telemetry.R
import com.motogeek.telemetry.data.local.MotoGeekDatabase
import com.motogeek.telemetry.data.local.MotoGeekRepository
import com.motogeek.telemetry.data.local.MotorcycleEntity
import com.motogeek.telemetry.data.local.ReminderEntity
import com.motogeek.telemetry.domain.maintenance.MaintenanceEvaluator
import com.motogeek.telemetry.domain.maintenance.MaintenanceNotificationPolicy
import com.motogeek.telemetry.domain.maintenance.MaintenanceTaskStatus
import com.motogeek.telemetry.domain.maintenance.TaskStatus
import com.motogeek.telemetry.service.AppForegroundTracker
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

class MaintenanceCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val prefs = TelemetryPreferences(context)

        if (!MaintenanceNotificationPolicy.shouldAllowOsNotification(
                notificationsEnabled = prefs.maintenanceNotificationsEnabled,
                onlyWhenAppOpen = prefs.notificationsOnlyWhenAppOpen,
                isAppInForeground = AppForegroundTracker.isAppInForeground
            )
        ) {
            cancelAllMaintenanceNotifications(context)
            return Result.success()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return Result.success()
        }

        val manager = context.getSystemService(NotificationManager::class.java) ?: return Result.success()
        val lang = AppLang.fromCode(prefs.appLanguageCode)
        ensureQuietChannel(context, manager, lang)

        val db = MotoGeekDatabase.getDatabase(context)
        val repository = MotoGeekRepository(db.motoGeekDao())
        val evaluator = MaintenanceEvaluator()
        val motorcycles = repository.getAllMotorcycles().first()

        val today = LocalDate.now()
        val nowMs = System.currentTimeMillis()
        val snoozeMap = MaintenanceNotificationPolicy.parseSnoozeMap(prefs.maintenanceTaskSnoozeUntilJson)
        val metaPrefs = context.getSharedPreferences(META_PREFS_NAME, Context.MODE_PRIVATE)

        for (bike in motorcycles) {
            val tasks = repository.getMaintenanceTasksForMotorcycle(bike.id)
            val logs = repository.getServiceLogsForMotorcycle(bike.id)
            val evaluated = evaluator.evaluate(bike, tasks, logs, today)

            val dueTasksAll = MaintenanceEvaluator.sortBySoonestDue(
                evaluated.filter { it.status == TaskStatus.OVERDUE || it.status == TaskStatus.DUE_SOON }
            )
            val activeTasks = dueTasksAll.filterNot { status ->
                MaintenanceNotificationPolicy.isSnoozed(
                    snoozeMap,
                    MaintenanceNotificationPolicy.taskKey(bike.id, status.task.taskId),
                    nowMs
                )
            }

            val reminders = repository.getRemindersForMotorcycleList(bike.id).filter { !it.isCompleted }
            val dueRemindersAll = reminders.filter { rem ->
                val dueByKm = rem.targetOdometerKm != null && (rem.targetOdometerKm - bike.totalOdometerKm) <= 500.0
                val dueByDate = rem.targetDateIso != null && run {
                    val targetDate = MaintenanceEvaluator.parseFlexibleLocalDate(rem.targetDateIso, today.plusYears(10))
                    ChronoUnit.DAYS.between(today, targetDate) <= 7L
                }
                dueByKm || dueByDate
            }
            val activeReminders = dueRemindersAll.filterNot { rem ->
                MaintenanceNotificationPolicy.isSnoozed(
                    snoozeMap,
                    MaintenanceNotificationPolicy.reminderKey(bike.id, rem.reminderId.toString()),
                    nowMs
                )
            }

            if (activeTasks.isEmpty() && activeReminders.isEmpty()) {
                cancelBikeNotifications(manager, bike.id)
                metaPrefs.edit()
                    .remove(lastSignatureKey(bike.id))
                    .remove(lastTimestampKey(bike.id))
                    .apply()
                continue
            }

            val signature = MaintenanceNotificationPolicy.buildActiveAlertSignature(
                bikeId = bike.id,
                taskIds = activeTasks.map { it.task.taskId },
                reminderIds = activeReminders.map { it.reminderId.toString() }
            )
            val lastTs = metaPrefs.getLong(lastTimestampKey(bike.id), 0L)
            val lastSig = metaPrefs.getString(lastSignatureKey(bike.id), "").orEmpty()

            if (!MaintenanceNotificationPolicy.shouldNotifyNow(
                    lastNotifiedMs = lastTs,
                    activeAlertSignature = signature,
                    lastSignature = lastSig,
                    nowMs = nowMs
                )
            ) {
                continue
            }

            postBikeGroupedNotifications(
                context = context,
                manager = manager,
                lang = lang,
                bike = bike,
                activeTasks = activeTasks,
                activeReminders = activeReminders
            )

            metaPrefs.edit()
                .putLong(lastTimestampKey(bike.id), nowMs)
                .putString(lastSignatureKey(bike.id), signature)
                .apply()
        }

        return Result.success()
    }

    private fun ensureQuietChannel(
        context: Context,
        manager: NotificationManager,
        lang: AppLang
    ) {
        val channelName = lang.pick(
            en = "Maintenance Digest",
            sk = "Prehľad údržby",
            th = "สรุปการบำรุงรักษา"
        )
        val channel = NotificationChannel(
            CHANNEL_ID,
            channelName,
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
        }
        manager.createNotificationChannel(channel)
        if (manager.getNotificationChannel(LEGACY_CHANNEL_ID) != null) {
            manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        }
    }

    private fun postBikeGroupedNotifications(
        context: Context,
        manager: NotificationManager,
        lang: AppLang,
        bike: MotorcycleEntity,
        activeTasks: List<MaintenanceTaskStatus>,
        activeReminders: List<ReminderEntity>
    ) {
        val group = groupKey(bike.id)
        val summaryId = summaryNotificationId(bike.id)
        val displayedTasks = activeTasks.take(MAX_TASK_CARDS)
        val newCardIds = displayedTasks.map { taskNotificationId(bike.id, it.task.taskId) }.toSet()

        // Remove stale cards in this bike's group (e.g., recently snoozed/completed or legacy single ID).
        manager.activeNotifications.forEach { sbn ->
            if (!sbn.isOngoing && sbn.notification.group == group && sbn.id != summaryId && sbn.id !in newCardIds) {
                manager.cancel(sbn.tag, sbn.id)
            }
        }
        val legacyBikeNotifId = bike.id.hashCode()
        if (legacyBikeNotifId != summaryId && legacyBikeNotifId !in newCardIds) {
            manager.cancel(legacyBikeNotifId)
        }

        val bikeOpenPendingIntent = createOpenMaintenancePendingIntent(
            context = context,
            requestCode = ("open_bike::${bike.id}").hashCode(),
            bikeId = bike.id,
            taskId = null
        )

        displayedTasks.forEach { taskStatus ->
            val task = taskStatus.task
            val cardNotifId = taskNotificationId(bike.id, task.taskId)
            val taskKey = MaintenanceNotificationPolicy.taskKey(bike.id, task.taskId)
            val detailText = formatTaskStatus(lang, taskStatus)

            val cardTapIntent = createOpenMaintenancePendingIntent(
                context = context,
                requestCode = ("open_task::${bike.id}::${task.taskId}").hashCode(),
                bikeId = bike.id,
                taskId = null
            )

            val snooze1dIntent = createSnoozeTaskPendingIntent(
                context = context,
                bikeId = bike.id,
                taskKey = taskKey,
                days = 1,
                notifId = cardNotifId,
                summaryNotifId = summaryId
            )
            val snooze5dIntent = createSnoozeTaskPendingIntent(
                context = context,
                bikeId = bike.id,
                taskKey = taskKey,
                days = 5,
                notifId = cardNotifId,
                summaryNotifId = summaryId
            )
            val snoozeLongPickerIntent = createOpenMaintenancePendingIntent(
                context = context,
                requestCode = ("snooze_picker::${bike.id}::${task.taskId}").hashCode(),
                bikeId = bike.id,
                taskId = task.taskId
            )

            val cardNotif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("${bike.displayName} • ${task.taskName}")
                .setContentText(detailText)
                .setGroup(group)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setAutoCancel(true)
                .setContentIntent(cardTapIntent)
                .addAction(0, lang.pick("1d", "1d", "1 วัน"), snooze1dIntent)
                .addAction(0, lang.pick("5d", "5d", "5 วัน"), snooze5dIntent)
                .addAction(0, lang.pick("15d / 30d", "15d / 30d", "15 / 30 วัน"), snoozeLongPickerIntent)
                .build()

            manager.notify(cardNotifId, cardNotif)
        }

        val overdueCount = activeTasks.count { it.status == TaskStatus.OVERDUE }
        val dueSoonCount = activeTasks.count { it.status == TaskStatus.DUE_SOON }
        val totalItems = activeTasks.size + activeReminders.size

        val summaryTitle = lang.pick(
            en = "${bike.displayName} • $totalItems maintenance item(s)",
            sk = "${bike.displayName} • $totalItems položiek údržby",
            th = "${bike.displayName} • $totalItems รายการบำรุงรักษา"
        )
        val summaryText = formatSummaryLine(lang, overdueCount, dueSoonCount, activeReminders.size)

        val inboxStyle = NotificationCompat.InboxStyle()
            .setBigContentTitle(summaryTitle)
            .setSummaryText(bike.displayName)

        activeTasks.take(MAX_TASK_CARDS).forEach { taskStatus ->
            inboxStyle.addLine("${taskStatus.task.taskName} — ${formatTaskStatus(lang, taskStatus)}")
        }
        val remainingSlots = (MAX_INBOX_LINES - activeTasks.take(MAX_TASK_CARDS).size).coerceAtLeast(0)
        activeReminders.take(remainingSlots).forEach { rem ->
            inboxStyle.addLine(rem.title)
        }
        val shownCount = activeTasks.take(MAX_TASK_CARDS).size + activeReminders.take(remainingSlots).size
        val extraCount = totalItems - shownCount
        if (extraCount > 0) {
            inboxStyle.addLine(
                lang.pick(
                    en = "+$extraCount more",
                    sk = "+$extraCount ďalších",
                    th = "และอีก $extraCount รายการ"
                )
            )
        }

        val allSnoozeKeys = ArrayList<String>().apply {
            activeTasks.forEach { add(MaintenanceNotificationPolicy.taskKey(bike.id, it.task.taskId)) }
            activeReminders.forEach { add(MaintenanceNotificationPolicy.reminderKey(bike.id, it.reminderId.toString())) }
        }

        val summaryNotif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(summaryTitle)
            .setContentText(summaryText)
            .setStyle(inboxStyle)
            .setGroup(group)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setContentIntent(bikeOpenPendingIntent)
            .addAction(
                0,
                lang.pick("Sleep 5d", "Uspať 5d", "พัก 5 วัน"),
                createSnoozeAllPendingIntent(context, bike.id, allSnoozeKeys, 5, summaryId)
            )
            .addAction(
                0,
                lang.pick("Sleep 15d", "Uspať 15d", "พัก 15 วัน"),
                createSnoozeAllPendingIntent(context, bike.id, allSnoozeKeys, 15, summaryId)
            )
            .addAction(
                0,
                lang.pick("Sleep 30d", "Uspať 30d", "พัก 30 วัน"),
                createSnoozeAllPendingIntent(context, bike.id, allSnoozeKeys, 30, summaryId)
            )
            .build()

        manager.notify(summaryId, summaryNotif)
    }

    private fun createOpenMaintenancePendingIntent(
        context: Context,
        requestCode: Int,
        bikeId: String,
        taskId: String?
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_ROUTE, "maintenance")
            putExtra(EXTRA_SNOOZE_BIKE_ID, bikeId)
            if (!taskId.isNullOrBlank()) {
                putExtra(EXTRA_SNOOZE_TASK_ID, taskId)
            }
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createSnoozeTaskPendingIntent(
        context: Context,
        bikeId: String,
        taskKey: String,
        days: Int,
        notifId: Int,
        summaryNotifId: Int
    ): PendingIntent {
        val intent = Intent(context, MaintenanceSnoozeReceiver::class.java).apply {
            action = MaintenanceSnoozeReceiver.ACTION_SNOOZE_TASK
            putExtra(MaintenanceSnoozeReceiver.EXTRA_BIKE_ID, bikeId)
            putExtra(MaintenanceSnoozeReceiver.EXTRA_TASK_KEY, taskKey)
            putExtra(MaintenanceSnoozeReceiver.EXTRA_DAYS, days)
            putExtra(MaintenanceSnoozeReceiver.EXTRA_NOTIF_ID, notifId)
            putExtra(MaintenanceSnoozeReceiver.EXTRA_SUMMARY_NOTIF_ID, summaryNotifId)
        }
        return PendingIntent.getBroadcast(
            context,
            ("snooze_task_${days}d::$taskKey").hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createSnoozeAllPendingIntent(
        context: Context,
        bikeId: String,
        taskKeys: ArrayList<String>,
        days: Int,
        summaryNotifId: Int
    ): PendingIntent {
        val intent = Intent(context, MaintenanceSnoozeReceiver::class.java).apply {
            action = MaintenanceSnoozeReceiver.ACTION_SNOOZE_ALL
            putExtra(MaintenanceSnoozeReceiver.EXTRA_BIKE_ID, bikeId)
            putStringArrayListExtra(MaintenanceSnoozeReceiver.EXTRA_TASK_KEYS, taskKeys)
            putExtra(MaintenanceSnoozeReceiver.EXTRA_DAYS, days)
            putExtra(MaintenanceSnoozeReceiver.EXTRA_SUMMARY_NOTIF_ID, summaryNotifId)
        }
        return PendingIntent.getBroadcast(
            context,
            ("snooze_all_${days}d::$bikeId").hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun formatTaskStatus(lang: AppLang, status: MaintenanceTaskStatus): String {
        return if (status.status == TaskStatus.OVERDUE) {
            val kmPart = status.remainingKm
                ?.takeIf { it.isFinite() && it <= 0.0 }
                ?.let { km ->
                    val valKm = abs(km).roundToInt()
                    lang.pick("$valKm km", "$valKm km", "$valKm กม.")
                }
            val daysPart = status.remainingDays
                ?.takeIf { it <= 0L }
                ?.let { days ->
                    val absDays = abs(days)
                    lang.pick("${absDays}d", "$absDays d", "$absDays วัน")
                }
            val metric = listOfNotNull(kmPart, daysPart).joinToString(" / ")
            if (metric.isNotEmpty()) {
                lang.pick(
                    en = "Overdue by $metric",
                    sk = "Po termíne o $metric",
                    th = "เกินกำหนด $metric"
                )
            } else {
                lang.pick(en = "Overdue", sk = "Po termíne", th = "เกินกำหนด")
            }
        } else {
            val kmPart = status.remainingKm
                ?.takeIf { it.isFinite() && it > 0.0 }
                ?.let { km ->
                    val valKm = km.roundToInt()
                    lang.pick("$valKm km", "$valKm km", "$valKm กม.")
                }
            val daysPart = status.remainingDays
                ?.takeIf { it > 0L }
                ?.let { days ->
                    lang.pick("${days}d", "$days d", "$days วัน")
                }
            val metric = listOfNotNull(kmPart, daysPart).joinToString(" / ")
            if (metric.isNotEmpty()) {
                lang.pick(
                    en = "Due in $metric",
                    sk = "Zostáva $metric",
                    th = "อีก $metric"
                )
            } else {
                lang.pick(en = "Due soon", sk = "Čoskoro splatné", th = "ใกล้ถึงกำหนด")
            }
        }
    }

    private fun formatSummaryLine(
        lang: AppLang,
        overdueCount: Int,
        dueSoonCount: Int,
        dueRemindersCount: Int
    ): String {
        return buildString {
            when (lang) {
                AppLang.SK -> {
                    if (overdueCount > 0) append("$overdueCount po termíne. ")
                    if (dueSoonCount > 0) append("$dueSoonCount čoskoro. ")
                    if (dueRemindersCount > 0) append("$dueRemindersCount pripomienok.")
                }
                AppLang.TH -> {
                    if (overdueCount > 0) append("$overdueCount เกินกำหนด ")
                    if (dueSoonCount > 0) append("$dueSoonCount ใกล้ถึงกำหนด ")
                    if (dueRemindersCount > 0) append("$dueRemindersCount การแจ้งเตือน")
                }
                AppLang.EN -> {
                    if (overdueCount > 0) append("$overdueCount overdue. ")
                    if (dueSoonCount > 0) append("$dueSoonCount due soon. ")
                    if (dueRemindersCount > 0) append("$dueRemindersCount reminder(s).")
                }
            }
        }.trim()
    }

    private fun cancelBikeNotifications(manager: NotificationManager, bikeId: String) {
        val group = groupKey(bikeId)
        val summaryId = summaryNotificationId(bikeId)
        manager.activeNotifications.forEach { sbn ->
            if (!sbn.isOngoing && (sbn.notification.group == group || sbn.id == summaryId)) {
                manager.cancel(sbn.tag, sbn.id)
            }
        }
        manager.cancel(summaryId)
        manager.cancel(bikeId.hashCode())
    }

    companion object {
        const val CHANNEL_ID = "maintenance_digest_quiet_v2"
        const val LEGACY_CHANNEL_ID = "maintenance_alerts"

        const val EXTRA_OPEN_ROUTE = "extra_open_route"
        const val EXTRA_SNOOZE_BIKE_ID = "extra_snooze_bike_id"
        const val EXTRA_SNOOZE_TASK_ID = "extra_snooze_task_id"

        private const val META_PREFS_NAME = "maintenance_notif_meta"
        private const val MAX_TASK_CARDS = 5
        private const val MAX_INBOX_LINES = 6

        private fun lastTimestampKey(bikeId: String): String = "last_ts_$bikeId"
        private fun lastSignatureKey(bikeId: String): String = "last_sig_$bikeId"

        fun groupKey(bikeId: String): String = "kurve_maint_$bikeId"

        fun taskNotificationId(bikeId: String, taskId: String): Int =
            0x20000000 or ("$bikeId::$taskId".hashCode() and 0x1FFFFFFF)

        fun summaryNotificationId(bikeId: String): Int =
            0x40000000 or (bikeId.hashCode() and 0x1FFFFFFF)

        fun cancelAllMaintenanceNotifications(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.activeNotifications.forEach { sbn ->
                val ch = sbn.notification.channelId
                if (!sbn.isOngoing && (ch == CHANNEL_ID || ch == LEGACY_CHANNEL_ID)) {
                    manager.cancel(sbn.tag, sbn.id)
                }
            }
        }
    }
}
