package com.motogeek.telemetry.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.motogeek.telemetry.MainActivity
import com.motogeek.telemetry.R
import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

data class BackgroundDownloadSummary(
    val activeCount: Int = 0,
    val statusText: String = "",
    val progressFraction: Float = 0f,
    val lastMessage: String = ""
)

class BackgroundDownloadService : Service() {

    private data class TaskState(
        val title: String,
        val fraction: Float,
        val status: String
    )

    @Volatile
    private var hasEnteredForeground: Boolean = false

    @Volatile
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        hasEnteredForeground = false
        activeService = this
        ensureNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureNotificationChannel(this)
        val snap = _summary.value
        val notification = buildNotification(this, snap)
        try {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
            hasEnteredForeground = true
            acquireBackgroundLocks()
        } catch (_: Exception) {
            val lang = currentLang(applicationContext)
            cancelJobsInternal(
                lang.pick(
                    "Failed to start background service.",
                    "Nepodarilo sa spustiť službu na pozadí.",
                    "ไม่สามารถเริ่มบริการพื้นหลังได้"
                )
            )
            releaseBackgroundLocks()
            hasEnteredForeground = false
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val shouldStop = intent?.action == ACTION_STOP || synchronized(stateLock) { activeJobs.isEmpty() }
        if (shouldStop) {
            releaseBackgroundLocks()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            hasEnteredForeground = false
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            super.onTimeout(startId, fgsType)
        }
        val lang = currentLang(applicationContext)
        val timeoutMsg = lang.pick(
            "Background download time limit reached.",
            "Časový limit sťahovania na pozadí vypršal.",
            "หมดเวลาการดาวน์โหลดในพื้นหลังแล้ว"
        )
        cancelJobsInternal(timeoutMsg)
        releaseBackgroundLocks()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        hasEnteredForeground = false
        stopSelf()
    }

    override fun onDestroy() {
        releaseBackgroundLocks()
        hasEnteredForeground = false
        if (activeService === this) {
            activeService = null
        }
        super.onDestroy()
    }

    private fun stopIfIdle() {
        val activeCount = synchronized(stateLock) { activeJobs.size }
        if (canStopServiceDirectly(hasActiveService = true, hasEnteredForeground = hasEnteredForeground, activeJobCount = activeCount)) {
            releaseBackgroundLocks()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            hasEnteredForeground = false
            stopSelf()
        }
    }

    @Synchronized
    private fun acquireBackgroundLocks() {
        try {
            if (wakeLock?.isHeld != true) {
                val pm = getSystemService(PowerManager::class.java)
                if (pm != null) {
                    wakeLock = pm.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        "KurveCounter::BgDownloadWakeLock"
                    ).apply {
                        setReferenceCounted(false)
                        acquire(6L * 60L * 60L * 1000L)
                    }
                }
            }
        } catch (_: Exception) {
        }

        try {
            if (wifiLock?.isHeld != true) {
                val wm = applicationContext.getSystemService(WifiManager::class.java)
                if (wm != null) {
                    wifiLock = wm.createWifiLock(
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
                        "KurveCounter::BgDownloadWifiLock"
                    ).apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    @Synchronized
    private fun releaseBackgroundLocks() {
        try {
            val wl = wakeLock
            wakeLock = null
            if (wl != null && wl.isHeld) {
                wl.release()
            }
        } catch (_: Exception) {
        }

        try {
            val wfl = wifiLock
            wifiLock = null
            if (wfl != null && wfl.isHeld) {
                wfl.release()
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        const val CHANNEL_ID = "kurve_bg_downloads"
        private const val NOTIF_ID = 4208
        private const val ACTION_START = "com.motogeek.telemetry.action.BG_DOWNLOAD_START"
        private const val ACTION_STOP = "com.motogeek.telemetry.action.BG_DOWNLOAD_STOP"
        private const val EXTRA_TITLE = "extra_title"
        private const val NOTIFY_THROTTLE_MS = 750L

        internal fun canStopServiceDirectly(
            hasActiveService: Boolean,
            hasEnteredForeground: Boolean,
            activeJobCount: Int
        ): Boolean = hasActiveService && hasEnteredForeground && activeJobCount <= 0

        private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
        private val stateLock = Any()
        private val activeJobs = LinkedHashMap<String, Job>()
        private val taskProgress = LinkedHashMap<String, TaskState>()

        @Volatile
        private var activeService: BackgroundDownloadService? = null

        @Volatile
        private var lastNotifyElapsedMs: Long = 0L

        private val _summary = MutableStateFlow(BackgroundDownloadSummary())
        val summary: StateFlow<BackgroundDownloadSummary> = _summary.asStateFlow()

        private fun currentLang(context: Context): AppLang =
            AppLang.fromCode(TelemetryPreferences(context.applicationContext).appLanguageCode)

        fun enqueue(
            context: Context,
            taskId: String,
            title: String,
            block: suspend (updateProgress: (Float, String) -> Unit) -> Unit
        ): Boolean {
            val appCtx = context.applicationContext
            val lang = currentLang(appCtx)
            val policy = NetworkPolicyGuard.checkDownloadAllowed(appCtx)
            if (policy != NetworkCheckResult.ALLOWED) {
                val msg = NetworkPolicyGuard.blockMessage(policy, lang)
                _summary.update { it.copy(lastMessage = msg) }
                return false
            }

            val job = appScope.launch(start = CoroutineStart.LAZY) {
                val myJob = coroutineContext[Job]
                var finalMessage: String? = null
                try {
                    block { fraction, status ->
                        val clamped = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
                        val text = status.ifBlank { title }
                        synchronized(stateLock) {
                            if (activeJobs[taskId] === myJob) {
                                taskProgress[taskId] = TaskState(title = title, fraction = clamped, status = text)
                                publishSummaryLocked()
                            }
                        }
                        maybeNotifyProgress(appCtx)
                    }
                    finalMessage = lang.pick("$title: completed", "$title: dokončené", "$title: เสร็จสมบูรณ์")
                } catch (_: CancellationException) {
                    finalMessage = lang.pick("$title: cancelled", "$title: zrušené", "$title: ยกเลิกแล้ว")
                } catch (e: Exception) {
                    val detail = e.message?.takeIf { it.isNotBlank() } ?: lang.pick("error", "chyba", "ข้อผิดพลาด")
                    finalMessage = "$title: $detail"
                } finally {
                    var shouldStop = false
                    synchronized(stateLock) {
                        if (activeJobs[taskId] === myJob) {
                            activeJobs.remove(taskId)
                            taskProgress.remove(taskId)
                            publishSummaryLocked(lastMessage = finalMessage)
                            shouldStop = activeJobs.isEmpty()
                        }
                    }
                    if (shouldStop) {
                        stopServiceIfIdle()
                    } else {
                        maybeNotifyProgress(appCtx, force = true)
                    }
                }
            }

            var alreadyActive = false
            synchronized(stateLock) {
                if (activeJobs[taskId]?.isActive == true) {
                    alreadyActive = true
                    _summary.update { prev ->
                        prev.copy(
                            lastMessage = lang.pick(
                                "$title: already downloading",
                                "$title: už sa sťahuje",
                                "$title: กำลังดาวน์โหลดอยู่แล้ว"
                            )
                        )
                    }
                } else {
                    activeJobs.remove(taskId)?.cancel()
                    activeJobs[taskId] = job
                    taskProgress[taskId] = TaskState(title = title, fraction = 0f, status = title)
                    publishSummaryLocked()
                }
            }
            if (alreadyActive) {
                job.cancel()
                return false
            }

            if (!startForegroundServiceSafe(appCtx, title)) {
                val failMsg = lang.pick(
                    "$title: failed to start background service",
                    "$title: nepodarilo sa spustiť službu na pozadí",
                    "$title: ไม่สามารถเริ่มบริการพื้นหลังได้"
                )
                var shouldStop = false
                synchronized(stateLock) {
                    if (activeJobs[taskId] === job) {
                        activeJobs.remove(taskId)
                        taskProgress.remove(taskId)
                        publishSummaryLocked(lastMessage = failMsg)
                        shouldStop = activeJobs.isEmpty()
                    }
                }
                job.cancel()
                if (shouldStop) {
                    stopServiceIfIdle()
                }
                return false
            }
            job.start()
            return true
        }

        fun cancelAll(context: Context) {
            val appCtx = context.applicationContext
            val lang = currentLang(appCtx)
            cancelJobsInternal(
                lang.pick(
                    "Downloads cancelled.",
                    "Sťahovanie bolo zrušené.",
                    "ยกเลิกการดาวน์โหลดแล้ว"
                )
            )
            stopServiceIfIdle()
        }

        private fun cancelJobsInternal(message: String) {
            val jobsToCancel: List<Job>
            synchronized(stateLock) {
                jobsToCancel = activeJobs.values.toList()
                activeJobs.clear()
                taskProgress.clear()
                _summary.value = BackgroundDownloadSummary(
                    activeCount = 0,
                    statusText = "",
                    progressFraction = 0f,
                    lastMessage = message
                )
            }
            jobsToCancel.forEach { it.cancel() }
        }

        private fun publishSummaryLocked(lastMessage: String? = null) {
            val count = activeJobs.size
            val tasks = taskProgress.values.toList()
            val avgProgress = if (tasks.isEmpty()) 0f else tasks.map { it.fraction }.average().toFloat().coerceIn(0f, 1f)
            val currentStatus = tasks.lastOrNull()?.status.orEmpty()
            _summary.update { prev ->
                prev.copy(
                    activeCount = count,
                    statusText = currentStatus,
                    progressFraction = avgProgress,
                    lastMessage = lastMessage ?: prev.lastMessage
                )
            }
        }

        private fun startForegroundServiceSafe(appCtx: Context, title: String): Boolean {
            val running = activeService
            if (running != null && running.hasEnteredForeground) {
                maybeNotifyProgress(appCtx, force = true)
                return true
            }
            return try {
                val intent = Intent(appCtx, BackgroundDownloadService::class.java).apply {
                    action = ACTION_START
                    putExtra(EXTRA_TITLE, title)
                }
                ContextCompat.startForegroundService(appCtx, intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        private fun stopServiceIfIdle() {
            val svc = activeService ?: return
            if (!svc.hasEnteredForeground) return
            mainHandler.post { svc.stopIfIdle() }
        }

        private fun maybeNotifyProgress(appCtx: Context, force: Boolean = false) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (!force && now - lastNotifyElapsedMs < NOTIFY_THROTTLE_MS) return
            val isIdle = synchronized(stateLock) { activeJobs.isEmpty() }
            if (isIdle) return
            lastNotifyElapsedMs = now
            try {
                ensureNotificationChannel(appCtx)
                val nm = appCtx.getSystemService(NotificationManager::class.java) ?: return
                nm.notify(NOTIF_ID, buildNotification(appCtx, _summary.value))
            } catch (_: Exception) {
            }
        }

        private fun ensureNotificationChannel(context: Context) {
            val lang = currentLang(context)
            val channel = NotificationChannel(
                CHANNEL_ID,
                lang.pick(
                    "Background Map & POI Downloads",
                    "Sťahovanie máp a POI na pozadí",
                    "ดาวน์โหลดแผนที่และสถานที่ในพื้นหลัง"
                ),
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = context.getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }

        private fun buildNotification(context: Context, summary: BackgroundDownloadSummary): Notification {
            val lang = currentLang(context)
            val baseTitle = lang.pick(
                "Background Downloads",
                "Sťahovanie na pozadí",
                "การดาวน์โหลดในพื้นหลัง"
            )
            val title = if (summary.activeCount > 1) "$baseTitle (${summary.activeCount})" else baseTitle
            val body = summary.statusText.ifBlank {
                lang.pick("Preparing download…", "Pripravujem sťahovanie…", "กำลังเตรียมดาวน์โหลด…")
            }
            val pct = (summary.progressFraction * 100f).toInt().coerceIn(0, 100)
            val indeterminate = summary.activeCount > 0 && summary.progressFraction <= 0f
            val pendingIntent = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(body)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(pendingIntent)
                .setProgress(100, pct, indeterminate)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
        }
    }
}
