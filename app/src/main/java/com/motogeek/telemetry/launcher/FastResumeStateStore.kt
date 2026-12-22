package com.motogeek.telemetry.launcher

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

@Serializable
enum class ActiveNavEngine {
    NONE,
    KURVE_BROUTER,
    GOOGLE_MAPS
}

@Serializable
enum class ActiveUiSurface {
    HOME_SPLIT,
    FULL_MAP,
    COCKPIT,
    GOOGLE_MAPS
}

@Serializable
@Immutable
data class CompactLatLon(
    val lat: Double,
    val lon: Double
)

@Serializable
@Immutable
data class KurveNavSnapshot(
    val destLat: Double? = null,
    val destLon: Double? = null,
    val destLabel: String = "",
    val waypoints: List<CompactLatLon> = emptyList(),
    val brouterProfile: String = "",
    val cachedPolyline: List<CompactLatLon> = emptyList(),
    val lastRouteProgressIndex: Int = 0,
    val savedAtMs: Long = 0L
)

@Serializable
@Immutable
data class GoogleMapsNavSnapshot(
    val destLat: Double? = null,
    val destLon: Double? = null,
    val destQuery: String = "",
    val travelMode: String = "l",
    val avoidFlags: String = "",
    val lastObservedMs: Long = 0L
)

@Serializable
@Immutable
data class RideRecordingSnapshot(
    val activeRideId: Long = 0L,
    val motorcycleId: String = "",
    val activeGpxPath: String = "",
    val isRecording: Boolean = false,
    val pausedForAcc: Boolean = false,
    val lastTrackPointMs: Long = 0L,
    val startTimeMs: Long = 0L,
    val distanceKm: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val maxLeanLeftDeg: Double = 0.0,
    val maxLeanRightDeg: Double = 0.0,
    val maxLateralG: Double = 0.0,
    val maxBrakingG: Double = 0.0,
    val maxAccelG: Double = 0.0,
    val elevationGainMeters: Double = 0.0,
    val timePausedMs: Long = 0L
)

@Serializable
@Immutable
data class MediaResumeSnapshot(
    val lastPackage: String = "",
    val wasPlaying: Boolean = false
)

@Serializable
@Immutable
data class FastResumeSnapshot(
    val schemaVersion: Int = 1,
    val savedWallMs: Long = 0L,
    val cleanShutdown: Boolean = false,
    val activeNavEngine: ActiveNavEngine = ActiveNavEngine.NONE,
    val activeUiSurface: ActiveUiSurface = ActiveUiSurface.HOME_SPLIT,
    val lastLat: Double? = null,
    val lastLon: Double? = null,
    val lastZoom: Float = 14.5f,
    val lastBearing: Double = 0.0,
    val mapExpanded: Boolean = false,
    val kurveNav: KurveNavSnapshot? = null,
    val googleMapsNav: GoogleMapsNavSnapshot? = null,
    val rideRecording: RideRecordingSnapshot = RideRecordingSnapshot(),
    val media: MediaResumeSnapshot = MediaResumeSnapshot()
)

object FastResumeStateStore {
    private const val TAG = "FastResumeStore"
    private const val SNAPSHOT_FILE_NAME = "fast_resume_snapshot.json"
    private const val SNAPSHOT_TMP_FILE_NAME = "fast_resume_snapshot.json.tmp"
    private const val GUARD_PREFS_NAME = "fast_resume_guard"
    private const val KEY_ATTEMPT_TIMESTAMPS = "attempt_timestamps_ms"
    private const val CRASH_LOOP_WINDOW_MS = 45_000L
    private const val CRASH_LOOP_THRESHOLD = 2
    const val MAX_POLYLINE_POINTS = 96

    private val ioLock = Any()
    private val guardLock = Any()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    @Volatile
    private var cachedSnapshot: FastResumeSnapshot? = null

    fun prewarmAsync(context: Context) {
        if (cachedSnapshot != null) return
        val appCtx = context.applicationContext
        ioScope.launch {
            runCatching { getSnapshotSync(appCtx) }
        }
    }

    internal fun resetForTest() {
        synchronized(ioLock) {
            cachedSnapshot = null
        }
    }

    fun getSnapshotSync(context: Context): FastResumeSnapshot {
        cachedSnapshot?.let { return it }
        val appCtx = context.applicationContext
        synchronized(ioLock) {
            cachedSnapshot?.let { return it }
            val loaded = readSnapshotFromDisk(appCtx)
            cachedSnapshot = loaded
            return loaded
        }
    }

    fun saveSync(context: Context, snapshot: FastResumeSnapshot) {
        val appCtx = context.applicationContext
        val sanitized = sanitizeSnapshot(snapshot)
        synchronized(ioLock) {
            writeSnapshotAtomically(appCtx, sanitized)
            cachedSnapshot = sanitized
        }
    }

    fun updateAndPersistSync(
        context: Context,
        transform: (FastResumeSnapshot) -> FastResumeSnapshot
    ): FastResumeSnapshot {
        val appCtx = context.applicationContext
        synchronized(ioLock) {
            val current = cachedSnapshot ?: readSnapshotFromDisk(appCtx)
            val updated = sanitizeSnapshot(transform(current))
            writeSnapshotAtomically(appCtx, updated)
            cachedSnapshot = updated
            return updated
        }
    }

    fun updateAndPersistAsync(
        context: Context,
        transform: (FastResumeSnapshot) -> FastResumeSnapshot
    ) {
        val appCtx = context.applicationContext
        ioScope.launch {
            runCatching { updateAndPersistSync(appCtx, transform) }
                .onFailure { err -> runCatching { Log.w(TAG, "Async persist failed", err) } }
        }
    }

    fun downsamplePolyline(
        points: List<CompactLatLon>,
        maxPoints: Int = MAX_POLYLINE_POINTS
    ): List<CompactLatLon> {
        val finite = points.filter { it.lat.isFinite() && it.lon.isFinite() }
        if (maxPoints <= 0) return emptyList()
        if (finite.size <= maxPoints) return finite
        if (maxPoints == 1) return listOf(finite.first())
        val sampled = ArrayList<CompactLatLon>(maxPoints)
        val lastIdx = finite.lastIndex
        for (i in 0 until maxPoints) {
            val idx = ((i.toLong() * lastIdx) / (maxPoints - 1)).toInt().coerceIn(0, lastIdx)
            sampled.add(finite[idx])
        }
        return sampled
    }

    fun recordAutoResumeAttempt(context: Context, nowMs: Long = System.currentTimeMillis()) {
        val appCtx = context.applicationContext
        synchronized(guardLock) {
            val prefs = appCtx.getSharedPreferences(GUARD_PREFS_NAME, Context.MODE_PRIVATE)
            val recent = parseRecentAttempts(prefs.getString(KEY_ATTEMPT_TIMESTAMPS, null), nowMs)
                .toMutableList()
            recent.add(nowMs)
            prefs.edit()
                .putString(KEY_ATTEMPT_TIMESTAMPS, recent.joinToString(","))
                .commit()
        }
    }

    fun isCrashLoopBlocked(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val appCtx = context.applicationContext
        synchronized(guardLock) {
            val prefs = appCtx.getSharedPreferences(GUARD_PREFS_NAME, Context.MODE_PRIVATE)
            val recent = parseRecentAttempts(prefs.getString(KEY_ATTEMPT_TIMESTAMPS, null), nowMs)
            return recent.size >= CRASH_LOOP_THRESHOLD
        }
    }

    fun clearCrashLoopHistory(context: Context) {
        val appCtx = context.applicationContext
        synchronized(guardLock) {
            val prefs = appCtx.getSharedPreferences(GUARD_PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().remove(KEY_ATTEMPT_TIMESTAMPS).apply()
        }
    }

    private fun parseRecentAttempts(raw: String?, nowMs: Long): List<Long> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(',')
            .mapNotNull { it.trim().toLongOrNull() }
            .filter { ts -> (nowMs - ts) in 0L..CRASH_LOOP_WINDOW_MS }
    }

    private fun readSnapshotFromDisk(context: Context): FastResumeSnapshot {
        val file = File(context.filesDir, SNAPSHOT_FILE_NAME)
        if (!file.exists() || !file.isFile) {
            return FastResumeSnapshot()
        }
        return try {
            val text = file.readText(Charsets.UTF_8)
            if (text.isBlank()) {
                FastResumeSnapshot()
            } else {
                sanitizeSnapshot(json.decodeFromString<FastResumeSnapshot>(text))
            }
        } catch (err: Exception) {
            runCatching { Log.w(TAG, "Corrupt fast resume snapshot; falling back to default", err) }
            FastResumeSnapshot()
        }
    }

    private fun writeSnapshotAtomically(context: Context, snapshot: FastResumeSnapshot) {
        val dir = context.filesDir
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val tmpFile = File(dir, SNAPSHOT_TMP_FILE_NAME)
        val targetFile = File(dir, SNAPSHOT_FILE_NAME)
        val encoded = json.encodeToString(snapshot)
        try {
            FileOutputStream(tmpFile).use { fos ->
                fos.write(encoded.toByteArray(Charsets.UTF_8))
                fos.flush()
                fos.fd.sync()
            }
            if (!tmpFile.renameTo(targetFile)) {
                // Fallback only if renameTo across edge FS fails; keeps target intact if write succeeded.
                FileOutputStream(targetFile).use { fos ->
                    fos.write(encoded.toByteArray(Charsets.UTF_8))
                    fos.flush()
                    fos.fd.sync()
                }
                tmpFile.delete()
            }
        } catch (err: Exception) {
            runCatching { Log.e(TAG, "Failed writing fast resume snapshot", err) }
            runCatching { tmpFile.delete() }
        }
    }

    private fun sanitizeSnapshot(snapshot: FastResumeSnapshot): FastResumeSnapshot {
        return snapshot.copy(
            lastLat = snapshot.lastLat?.takeIf { it.isFinite() },
            lastLon = snapshot.lastLon?.takeIf { it.isFinite() },
            lastZoom = snapshot.lastZoom.takeIf { it.isFinite() } ?: 14.5f,
            lastBearing = snapshot.lastBearing.takeIf { it.isFinite() } ?: 0.0,
            kurveNav = snapshot.kurveNav?.let { nav ->
                nav.copy(
                    destLat = nav.destLat?.takeIf { it.isFinite() },
                    destLon = nav.destLon?.takeIf { it.isFinite() },
                    waypoints = nav.waypoints.filter { it.lat.isFinite() && it.lon.isFinite() },
                    cachedPolyline = downsamplePolyline(nav.cachedPolyline, MAX_POLYLINE_POINTS)
                )
            },
            googleMapsNav = snapshot.googleMapsNav?.let { gNav ->
                gNav.copy(
                    destLat = gNav.destLat?.takeIf { it.isFinite() },
                    destLon = gNav.destLon?.takeIf { it.isFinite() }
                )
            },
            rideRecording = snapshot.rideRecording.let { ride ->
                ride.copy(
                    distanceKm = ride.distanceKm.takeIf { it.isFinite() } ?: 0.0,
                    maxSpeedKmh = ride.maxSpeedKmh.takeIf { it.isFinite() } ?: 0.0,
                    maxLeanLeftDeg = ride.maxLeanLeftDeg.takeIf { it.isFinite() } ?: 0.0,
                    maxLeanRightDeg = ride.maxLeanRightDeg.takeIf { it.isFinite() } ?: 0.0,
                    maxLateralG = ride.maxLateralG.takeIf { it.isFinite() } ?: 0.0,
                    maxBrakingG = ride.maxBrakingG.takeIf { it.isFinite() } ?: 0.0,
                    maxAccelG = ride.maxAccelG.takeIf { it.isFinite() } ?: 0.0,
                    elevationGainMeters = ride.elevationGainMeters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
                )
            }
        )
    }
}
