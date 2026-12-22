package com.motogeek.telemetry.launcher

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class OemTelemetryState(
    val dvrRecording: Boolean = false,
    val dvrSegmentSec: Int = 0,
    val cam0Online: Boolean = true,
    val cam1Online: Boolean = true,
    val cpuTempStatus: Int = 0,
    val accPowered: Boolean = true,
    val frontPsi: Float? = null,
    val rearPsi: Float? = null,
    val tpmsLowWarnPsi: Float = 25.0f,
    val tpmsHighWarnPsi: Float = 58.1f,
    val tpmsLiveThisRide: Boolean = false,
    val tpmsLastUpdateEpochMs: Long = 0L,
    val tpmsUnit: String = "PSI",
    val sdFreeGb: Float? = null,
    val sdTotalGb: Float? = null,
    val lockVideoCount: Int = 0,
    val lockVideoGb: Float = 0f,
    val adbWifiEnabled: Boolean = false,
    val accWakeEpoch: Int = 0,
    val socTempC: Int? = null,
    val thermalTier: ThermalTier = ThermalTier.NORMAL,
    val thermalTargetMapFps: Int = 20,
    val thermalDimMultiplier: Float = 1.0f,
    val thermalPauseDriveOffload: Boolean = false,
    val thermalHeadroom: Float? = null
) {
    val tpmsIsStale: Boolean
        get() {
            if (frontPsi == null && rearPsi == null) return false
            val now = System.currentTimeMillis()
            return !tpmsLiveThisRide ||
                (tpmsLastUpdateEpochMs > 0L && now - tpmsLastUpdateEpochMs > 15 * 60_000L)
        }
}

/**
 * Pure-JVM TPMS pressure conversion and threshold evaluation rules.
 */
object OemTpmsPolicy {
    const val PSI_PER_BAR = 14.50377f

    fun convertPressure(value: Float, fromUnit: String?, toUnit: String?): Float {
        if (!value.isFinite()) return value
        val from = fromUnit?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return value
        val to = toUnit?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return value
        if (from == to) return value
        return when {
            from == "BAR" && to == "PSI" -> value * PSI_PER_BAR
            from == "PSI" && to == "BAR" -> value / PSI_PER_BAR
            else -> value
        }
    }

    fun isPressureOutOfRange(value: Float?, lowWarn: Float, highWarn: Float): Boolean {
        return value != null && (value < lowWarn || (highWarn > lowWarn && value > highWarn))
    }
}

object OemDvrBridge {
    private const val DVR_PACKAGE = "com.zqc.camera"
    private const val VIDEO_BROWSER_PACKAGE = "com.zqc.videolisttest"
    private const val TPMS_PACKAGE = "com.zqc.tirepressure"

    private const val LOCK_DEBOUNCE_MS = 1500L
    private const val PREVIEW_DEBOUNCE_MS = 800L

    private var lastLockMs = 0L
    private var lastFullPreviewMs = 0L
    private var lastMiniPreviewMs = 0L
    private var fullPreviewOpen = false
    private var miniPreviewOpen = false

    fun triggerLockVideo(context: Context): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - lastLockMs < LOCK_DEBOUNCE_MS) return false
        lastLockMs = now
        context.sendBroadcast(Intent("com.zqc.action.cam.lock.video").setPackage(DVR_PACKAGE))
        return true
    }

    fun takeSnapshot(context: Context) {
        context.sendBroadcast(Intent("com.zqc.action.take_picture").setPackage(DVR_PACKAGE))
    }

    fun toggleFullPreview(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastFullPreviewMs < PREVIEW_DEBOUNCE_MS) return
        lastFullPreviewMs = now
        val action = if (fullPreviewOpen) "com.zqc.action.close.fullpreview" else "com.zqc.action.fullpreview"
        fullPreviewOpen = !fullPreviewOpen
        context.sendBroadcast(Intent(action).setPackage(DVR_PACKAGE))
    }

    fun toggleMiniPreview(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastMiniPreviewMs < PREVIEW_DEBOUNCE_MS) return
        lastMiniPreviewMs = now
        val action = if (miniPreviewOpen) "com.zqc.action.hide.preview" else "com.zqc.action.minipreview"
        miniPreviewOpen = !miniPreviewOpen
        context.sendBroadcast(Intent(action).setPackage(DVR_PACKAGE))
    }

    fun requestRecordingTime(context: Context) {
        context.sendBroadcast(Intent("action.request.recording.time").setPackage(DVR_PACKAGE))
    }

    fun openDvrApp(context: Context): Boolean = launchApp(context, DVR_PACKAGE)

    fun openVideoBrowser(context: Context): Boolean = launchApp(context, VIDEO_BROWSER_PACKAGE)

    fun openTpmsApp(context: Context): Boolean = launchApp(context, TPMS_PACKAGE)

    private fun launchApp(context: Context, packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}

class OemSystemBridge(
    private val context: Context,
    private val ioScope: CoroutineScope,
    private val onEmergencyFlushRequested: suspend () -> Unit
) {
    private val _state = MutableStateFlow(OemTelemetryState())
    val state: StateFlow<OemTelemetryState> = _state.asStateFlow()

    private val flushMutex = Mutex()
    private var frontSlot = 2 // Matches observed TIRPRESSURE_VALUE_2=29.9
    private var rearSlot = 4  // Matches observed TIRPRESSURE_VALUE_4=32.3
    private var lastAcc = 1
    private var started = false
    private var storageRefreshJob: Job? = null
    private var thermalRefreshJob: Job? = null

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            val isTpmsUpdate = uri?.lastPathSegment?.startsWith("TIRPRESSURE_VALUE_") == true
            readAllSettings(markTpmsLive = isTpmsUpdate)
        }
    }

    private val powerAndDvrReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                "acc_disconnect", "com.zqc.action.system_sleep", Intent.ACTION_SHUTDOWN -> {
                    if (intent.action == "acc_disconnect") {
                        _state.update { it.copy(tpmsLiveThisRide = false) }
                    }
                    val pending = goAsync()
                    ioScope.launch(Dispatchers.IO) {
                        try {
                            flushMutex.withLock { onEmergencyFlushRequested() }
                        } finally {
                            pending.finish()
                        }
                    }
                }
                "acc_connect", "com.zqc.action.system_wakeup" -> {
                    _state.update { it.copy(accWakeEpoch = it.accWakeEpoch + 1) }
                    readAllSettings(markTpmsLive = false)
                    refreshStorageStatsAsync()
                }
                "action.send.recording.time" -> {
                    val rawDur = intent.getIntExtra(
                        "record_duration",
                        intent.getIntExtra("record_time", _state.value.dvrSegmentSec)
                    )
                    _state.update { it.copy(dvrSegmentSec = normalizeDurationSec(rawDur)) }
                }
            }
        }
    }

    fun setTpmsSlots(front: Int, rear: Int) {
        frontSlot = front.coerceIn(1, 4)
        rearSlot = rear.coerceIn(1, 4)
        readAllSettings(markTpmsLive = false)
    }

    fun applyTpmsSwap(swapped: Boolean) {
        setTpmsSlots(
            front = if (swapped) 4 else 2,
            rear = if (swapped) 2 else 4
        )
    }

    fun currentWifiSsid(context: Context): String? = Companion.currentWifiSsid(context)

    fun start() {
        if (started) return
        started = true

        val cr = context.contentResolver
        listOf(
            "camera_record_status",
            "camera_record_time",
            "cpu_temperature_status",
            "acc_status",
            "adb_wifi_enabled",
            "TIRPRESSURE_VALUE_1",
            "TIRPRESSURE_VALUE_2",
            "TIRPRESSURE_VALUE_3",
            "TIRPRESSURE_VALUE_4",
            "TIRPRESSURE_UINIT",
            "TIRPRESSURE_WARN_VALUE"
        ).forEach { key ->
            cr.registerContentObserver(Settings.Global.getUriFor(key), false, observer)
        }

        listOf("isVideo0Plugin", "isVideo1Plugin").forEach { key ->
            cr.registerContentObserver(Settings.System.getUriFor(key), false, observer)
        }

        val filter = IntentFilter().apply {
            addAction("acc_disconnect")
            addAction("acc_connect")
            addAction("com.zqc.action.system_sleep")
            addAction("com.zqc.action.system_wakeup")
            addAction(Intent.ACTION_SHUTDOWN)
            addAction("action.send.recording.time")
        }
        ContextCompat.registerReceiver(context, powerAndDvrReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        readAllSettings(markTpmsLive = false)
        refreshStorageStatsAsync()
        storageRefreshJob?.cancel()
        storageRefreshJob = ioScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(STORAGE_REFRESH_INTERVAL_MS)
                refreshStorageStats()
            }
        }
        thermalRefreshJob?.cancel()
        thermalRefreshJob = ioScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(THERMAL_REFRESH_INTERVAL_MS)
                refreshThermalState()
            }
        }
    }

    fun stop() {
        if (!started) return
        started = false
        storageRefreshJob?.cancel()
        storageRefreshJob = null
        thermalRefreshJob?.cancel()
        thermalRefreshJob = null
        runCatching { context.contentResolver.unregisterContentObserver(observer) }
        runCatching { context.unregisterReceiver(powerAndDvrReceiver) }
    }

    fun refreshStorageStatsAsync() {
        ioScope.launch(Dispatchers.IO) {
            refreshStorageStats()
        }
    }

    private fun evaluateThermalState(): ThermalGovernorDecision {
        val socTempC = readSocTempC()
        val headroom = DvrThermalGovernor.readThermalHeadroom(context)
        val thermalStatus = DvrThermalGovernor.readCurrentThermalStatus(context)
        val decision = DvrThermalGovernor.evaluate(
            socTempC = socTempC,
            headroom = headroom,
            thermalStatus = thermalStatus,
            currentTier = DvrThermalGovernor.currentDecision.tier
        )
        DvrThermalGovernor.currentDecision = decision
        return decision
    }

    private fun refreshThermalState() {
        val decision = evaluateThermalState()
        _state.update {
            it.copy(
                socTempC = decision.socTempC,
                thermalTier = decision.tier,
                thermalTargetMapFps = decision.targetMapFps,
                thermalDimMultiplier = decision.dimMultiplier,
                thermalPauseDriveOffload = decision.pauseDriveOffload,
                thermalHeadroom = decision.headroom
            )
        }
    }

    private fun refreshStorageStats() {
        val sdRoot = resolveExternalSdRoot(context)
        val (freeGb, totalGb) = readExternalSdStats(sdRoot)
        val lockSummary = DvrStorageInspector.scanLockVideoFolder(sdRoot)
        val decision = evaluateThermalState()
        _state.update {
            it.copy(
                sdFreeGb = freeGb,
                sdTotalGb = totalGb,
                lockVideoCount = lockSummary.count,
                lockVideoGb = lockSummary.totalGb,
                socTempC = decision.socTempC,
                thermalTier = decision.tier,
                thermalTargetMapFps = decision.targetMapFps,
                thermalDimMultiplier = decision.dimMultiplier,
                thermalPauseDriveOffload = decision.pauseDriveOffload,
                thermalHeadroom = decision.headroom
            )
        }
    }

    private fun readAllSettings(markTpmsLive: Boolean) {
        val cr = context.contentResolver
        val acc = Settings.Global.getInt(cr, "acc_status", 1)
        val accDropped = lastAcc == 1 && acc == 0
        if (accDropped) {
            ioScope.launch(Dispatchers.IO) {
                flushMutex.withLock { onEmergencyFlushRequested() }
            }
        }
        lastAcc = acc

        val warnObj = runCatching {
            val warnJson = Settings.Global.getString(cr, "TIRPRESSURE_WARN_VALUE")
            JSONObject(warnJson ?: "{}")
        }.getOrNull()

        val warnUnit = warnObj?.optString("unit")?.takeIf { it.isNotBlank() }
        val tpmsUnit = Settings.Global.getString(cr, "TIRPRESSURE_UINIT")?.takeIf { it.isNotBlank() }
            ?: warnUnit
            ?: "PSI"
        val defaultLow = if (!tpmsUnit.equals("Bar", ignoreCase = true)) 25.0f else 1.7f
        val rawLow = warnObj?.optDouble("lowWarn", Double.NaN)?.toFloat()?.takeIf { it.isFinite() }
        val lowWarn = if (rawLow != null) {
            OemTpmsPolicy.convertPressure(rawLow, warnUnit, tpmsUnit)
        } else {
            defaultLow
        }
        val defaultHigh = OemTpmsPolicy.convertPressure(58.1f, "PSI", tpmsUnit)
        val rawHigh = warnObj?.optDouble("highWarn", Double.NaN)?.toFloat()?.takeIf { it.isFinite() }
        val highWarn = if (rawHigh != null) {
            OemTpmsPolicy.convertPressure(rawHigh, warnUnit, tpmsUnit)
        } else {
            defaultHigh
        }

        val dvrRecording = Settings.Global.getInt(cr, "camera_record_status", 0) == 1
        val rawRecordTime = Settings.Global.getInt(cr, "camera_record_time", _state.value.dvrSegmentSec)
        val segmentSec = normalizeDurationSec(rawRecordTime)
        val adbWifiEnabled = Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1

        val nowMs = System.currentTimeMillis()
        _state.update { current ->
            val nextTpmsLive = if (accDropped) false else (current.tpmsLiveThisRide || markTpmsLive)
            val nextTpmsEpochMs = if (markTpmsLive) nowMs else current.tpmsLastUpdateEpochMs
            current.copy(
                dvrRecording = dvrRecording,
                dvrSegmentSec = segmentSec,
                cam0Online = Settings.System.getString(cr, "isVideo0Plugin") != "false",
                cam1Online = Settings.System.getString(cr, "isVideo1Plugin") != "false",
                cpuTempStatus = Settings.Global.getInt(cr, "cpu_temperature_status", 0),
                accPowered = acc == 1,
                frontPsi = Settings.Global.getString(cr, "TIRPRESSURE_VALUE_$frontSlot")?.toFloatOrNull(),
                rearPsi = Settings.Global.getString(cr, "TIRPRESSURE_VALUE_$rearSlot")?.toFloatOrNull(),
                tpmsLowWarnPsi = lowWarn,
                tpmsHighWarnPsi = highWarn,
                tpmsLiveThisRide = nextTpmsLive,
                tpmsLastUpdateEpochMs = nextTpmsEpochMs,
                tpmsUnit = tpmsUnit,
                adbWifiEnabled = adbWifiEnabled
            )
        }
    }

    private fun normalizeDurationSec(raw: Int): Int {
        if (raw <= 0) return 0
        return if (raw > 3600) raw / 1000 else raw
    }

    private fun readExternalSdStats(sdRoot: File?): Pair<Float?, Float?> {
        if (sdRoot == null) return null to null
        return runCatching {
            val stat = StatFs(sdRoot.absolutePath)
            val totalBytes = stat.totalBytes
            if (totalBytes <= 0L) return@runCatching null to null
            val freeBytes = stat.availableBytes
            val gbDivisor = 1024f * 1024f * 1024f
            (freeBytes / gbDivisor) to (totalBytes / gbDivisor)
        }.getOrDefault(null to null)
    }

    companion object {
        private const val STORAGE_ROOT = "/storage"
        private const val FALLBACK_SD_PATH = "/storage/FAC2-999E"
        private const val STORAGE_REFRESH_INTERVAL_MS = 60_000L
        private const val THERMAL_REFRESH_INTERVAL_MS = 10_000L
        private const val LOCK_VIDEO_SUBDIR = "DCIM/LockVideo"
        private const val THERMAL_SYSFS_DIR = "/sys/class/thermal"
        private const val THERMAL_ZONE3_PATH = "/sys/class/thermal/thermal_zone3/temp"
        private const val THERMAL_ZONE4_PATH = "/sys/class/thermal/thermal_zone4/temp"

        internal fun sanitizeWifiSsid(raw: String?): String? {
            val cleaned = raw?.trim()?.removePrefix("\"")?.removeSuffix("\"")?.trim().orEmpty()
            if (cleaned.isEmpty() || cleaned.equals("<unknown ssid>", ignoreCase = true)) {
                return null
            }
            return cleaned
        }

        internal fun selectFirstValidWifiSsid(vararg candidates: String?): String? =
            candidates.firstNotNullOfOrNull(::sanitizeWifiSsid)

        @SuppressLint("MissingPermission")
        @Suppress("DEPRECATION")
        fun currentWifiSsid(context: Context): String? = runCatching {
            val appContext = context.applicationContext ?: context
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val activeCaps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            if (cm != null && activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
                return@runCatching null
            }
            val transportWifi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                activeCaps?.transportInfo as? WifiInfo
            } else {
                null
            }
            val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            selectFirstValidWifiSsid(
                DvrDriveVideoOffloader.currentObservedWifiSsid(appContext),
                transportWifi?.ssid,
                wifiManager?.connectionInfo?.ssid
            )
        }.getOrNull()

        fun parseThermalMillidegrees(raw: String?): Int? {
            val value = raw?.trim()?.toIntOrNull() ?: return null
            return when (value) {
                in 15_000..130_000 -> value / 1000
                in 15..130 -> value
                else -> null
            }
        }

        fun readSocTempC(): Int? {
            for (path in listOf(THERMAL_ZONE3_PATH, THERMAL_ZONE4_PATH)) {
                val parsed = runCatching {
                    File(path).takeIf { it.isFile && it.canRead() }?.readText()
                }.getOrNull()?.let(::parseThermalMillidegrees)
                if (parsed != null) return parsed
            }
            val zoneDirs = runCatching {
                File(THERMAL_SYSFS_DIR).listFiles { file ->
                    file.isDirectory && file.name.startsWith("thermal_zone")
                }?.sortedBy { it.name }
            }.getOrNull().orEmpty()
            var maxValidTemp: Int? = null
            for (zoneDir in zoneDirs) {
                val parsed = runCatching {
                    File(zoneDir, "temp").takeIf { it.isFile && it.canRead() }?.readText()
                }.getOrNull()?.let(::parseThermalMillidegrees)
                if (parsed != null && (maxValidTemp == null || parsed > maxValidTemp)) {
                    maxValidTemp = parsed
                }
            }
            return maxValidTemp
        }

        fun resolveExternalSdRoot(context: Context? = null): File? {
            if (context != null) {
                val storageManager = context.getSystemService(StorageManager::class.java)
                val removableMounted = storageManager?.storageVolumes?.firstOrNull { volume ->
                    volume.isRemovable && volume.state == Environment.MEDIA_MOUNTED
                }
                if (removableMounted != null) {
                    val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        removableMounted.directory
                    } else {
                        removableMounted.uuid?.let { File(STORAGE_ROOT, it) }
                    }
                    if (dir != null && dir.exists() && dir.isDirectory) {
                        return dir
                    }
                }
            }

            val candidates = File(STORAGE_ROOT).listFiles()?.filter { dir ->
                dir.isDirectory &&
                    dir.name != "emulated" &&
                    dir.name != "self" &&
                    runCatching { Environment.getExternalStorageState(dir) == Environment.MEDIA_MOUNTED }
                        .getOrDefault(false)
            }.orEmpty()
            if (candidates.isNotEmpty()) {
                return candidates.first()
            }

            return File(FALLBACK_SD_PATH).takeIf { it.exists() && it.isDirectory }
        }

        fun listLockedClips(): List<DvrClipMeta> {
            val sdRoot = resolveExternalSdRoot() ?: return emptyList()
            return listLockedClipsInDir(File(sdRoot, LOCK_VIDEO_SUBDIR))
        }

        fun deleteLockedClip(clipName: String, nowMs: Long = System.currentTimeMillis()): Boolean {
            val sdRoot = resolveExternalSdRoot() ?: return false
            return deleteLockedClipInDir(File(sdRoot, LOCK_VIDEO_SUBDIR), clipName, nowMs)
        }

        internal fun listLockedClipsInDir(lockDir: File): List<DvrClipMeta> {
            if (!lockDir.exists() || !lockDir.isDirectory) return emptyList()
            return lockDir.listFiles()
                ?.asSequence()
                ?.filter { file ->
                    file.isFile &&
                        !file.name.startsWith(".") &&
                        file.name.endsWith(".ts", ignoreCase = true)
                }
                ?.map { file ->
                    DvrClipMeta(
                        name = file.name,
                        sizeBytes = file.length().coerceAtLeast(0L),
                        lastModifiedMs = file.lastModified()
                    )
                }
                ?.sortedByDescending { it.lastModifiedMs }
                ?.toList()
                .orEmpty()
        }

        internal fun deleteLockedClipInDir(
            lockDir: File,
            clipName: String,
            nowMs: Long = System.currentTimeMillis()
        ): Boolean {
            val sanitizedName = clipName.trim()
            if (sanitizedName.isEmpty() || sanitizedName != File(sanitizedName).name) return false
            if (!lockDir.exists() || !lockDir.isDirectory) return false
            val target = File(lockDir, sanitizedName)
            if (!target.exists() || !target.isFile) return false
            val meta = DvrClipMeta(
                name = target.name,
                sizeBytes = target.length().coerceAtLeast(0L),
                lastModifiedMs = target.lastModified()
            )
            if (DvrStoragePolicy.filterEligibleOffloadClips(listOf(meta), nowMs).isEmpty()) {
                return false
            }
            return runCatching { target.delete() }.getOrDefault(false)
        }
    }
}

/** Call inside serialized shutdown flush right after Room ride commit to merge -wal cleanly. */
fun SupportSQLiteDatabase.checkpointForPowerLoss() {
    query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
}
