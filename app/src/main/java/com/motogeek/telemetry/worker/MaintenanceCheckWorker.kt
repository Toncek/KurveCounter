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
import com.motogeek.telemetry.domain.maintenance.MaintenanceEvaluator
import com.motogeek.telemetry.domain.maintenance.TaskStatus
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class MaintenanceCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val db = MotoGeekDatabase.getDatabase(context)
        val repository = MotoGeekRepository(db.motoGeekDao())
        val evaluator = MaintenanceEvaluator()

        val motorcycles = repository.getAllMotorcycles().first()
        val today = LocalDate.now()

        for (bike in motorcycles) {
            val tasks = repository.getMaintenanceTasksForMotorcycle(bike.id)
            val logs = repository.getServiceLogsForMotorcycle(bike.id)
            val evaluated = evaluator.evaluate(bike, tasks, logs, today)

            val overdue = evaluated.filter { it.status == TaskStatus.OVERDUE }
            val dueSoon = evaluated.filter { it.status == TaskStatus.DUE_SOON }

            val reminders = repository.getRemindersForMotorcycleList(bike.id).filter { !it.isCompleted }
            val dueRemindersCount = reminders.count { rem ->
                val dueByKm = rem.targetOdometerKm != null && (rem.targetOdometerKm - bike.totalOdometerKm) <= 500.0
                val dueByDate = rem.targetDateIso != null && run {
                    val targetDate = MaintenanceEvaluator.parseFlexibleLocalDate(rem.targetDateIso, today.plusYears(10))
                    ChronoUnit.DAYS.between(today, targetDate) <= 7L
                }
                dueByKm || dueByDate
            }

            if (overdue.isNotEmpty() || dueSoon.isNotEmpty() || dueRemindersCount > 0) {
                sendNotification(context, bike.id, bike.displayName, overdue.size, dueSoon.size, dueRemindersCount)
            }
        }
        return Result.success()
    }

    private fun sendNotification(
        context: Context,
        bikeId: String,
        bikeName: String,
        overdueCount: Int,
        dueSoonCount: Int,
        dueRemindersCount: Int
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val lang = AppLang.fromCode(TelemetryPreferences(context).appLanguageCode)
        val channelId = "maintenance_alerts"
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channelName = lang.pick(
            en = "Maintenance Alerts",
            sk = "Upozornenia na údržbu",
            th = "แจ้งเตือนการบำรุงรักษา"
        )
        val channel = NotificationChannel(channelId, channelName, NotificationManager.IMPORTANCE_HIGH)
        notificationManager.createNotificationChannel(channel)

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent: PendingIntent = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)

        val text = buildString {
            when (lang) {
                AppLang.SK -> {
                    if (overdueCount > 0) append("$overdueCount úloh(y) PO TERMÍNE. ")
                    if (dueSoonCount > 0) append("$dueSoonCount úloh(y) čoskoro. ")
                    if (dueRemindersCount > 0) append("$dueRemindersCount pripomienok splatných.")
                }
                AppLang.TH -> {
                    if (overdueCount > 0) append("$overdueCount รายการเกินกำหนด ")
                    if (dueSoonCount > 0) append("$dueSoonCount รายการใกล้ถึงกำหนด ")
                    if (dueRemindersCount > 0) append("$dueRemindersCount การแจ้งเตือนถึงกำหนด")
                }
                AppLang.EN -> {
                    if (overdueCount > 0) append("$overdueCount task(s) OVERDUE. ")
                    if (dueSoonCount > 0) append("$dueSoonCount task(s) due soon. ")
                    if (dueRemindersCount > 0) append("$dueRemindersCount reminder(s) due.")
                }
            }
        }.trim()

        val title = lang.pick(
            en = "Maintenance Alert: $bikeName",
            sk = "Upozornenie na údržbu: $bikeName",
            th = "แจ้งเตือนการบำรุงรักษา: $bikeName"
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        notificationManager.notify(bikeId.hashCode(), builder.build())
    }
}
