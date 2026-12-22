package com.motogeek.telemetry.launcher

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object ShutdownFlushCoordinator {
    private const val TAG = "ShutdownFlush"
    private const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"
    private const val FOREGROUND_WINDOW_MS = 60_000L
    private const val IDEMPOTENCY_DEBOUNCE_MS = 1_500L

    private val flushMutex = Mutex()
    private val jvmStartNano = System.nanoTime()

    @Volatile
    private var lastCompletedElapsedMs: Long = 0L

    @Volatile
    var lastFlushDurationMs: Long = 0L

    internal fun resetForTest() {
        lastCompletedElapsedMs = 0L
        lastFlushDurationMs = 0L
    }

    private fun monotonicElapsedMs(): Long =
        runCatching { SystemClock.elapsedRealtime() }
            .getOrElse { ((System.nanoTime() - jvmStartNano) / 1_000_000L).coerceAtLeast(0L) + 1L }

    suspend fun executeUrgentFlush(
        context: Context,
        onFlushDatabaseAndGpx: suspend () -> RideRecordingSnapshot?,
        onBeforeFinalize: (() -> MediaResumeSnapshot)? = null
    ): Long {
        val appCtx = context.applicationContext
        return flushMutex.withLock {
            val startElapsedMs = monotonicElapsedMs()
            val prevCompletedMs = lastCompletedElapsedMs
            if (prevCompletedMs > 0L && (startElapsedMs - prevCompletedMs) in 0L until IDEMPOTENCY_DEBOUNCE_MS) {
                return@withLock 0L
            }

            val mediaSnapshot = runCatching {
                onBeforeFinalize?.invoke() ?: MotoMediaNotificationListener.pauseForShutdown()
            }.getOrElse { MediaResumeSnapshot() }

            val rideSnapshot = runCatching {
                onFlushDatabaseAndGpx()
            }.onFailure { err ->
                runCatching { Log.e(TAG, "Error flushing database/GPX during ACC shutdown", err) }
            }.getOrNull()

            val nowMs = System.currentTimeMillis()
            val recentForegroundPkg = MotoKeyAccessibilityService.recentForegroundPackageWithin(
                nowMs = nowMs,
                windowMs = FOREGROUND_WINDOW_MS
            )

            FastResumeStateStore.updateAndPersistSync(appCtx) { current ->
                val mapsWasForeground = recentForegroundPkg == GOOGLE_MAPS_PACKAGE
                val resolvedSurface = if (mapsWasForeground) {
                    ActiveUiSurface.GOOGLE_MAPS
                } else {
                    current.activeUiSurface
                }
                val resolvedNavEngine = when {
                    mapsWasForeground && current.activeNavEngine == ActiveNavEngine.NONE -> ActiveNavEngine.GOOGLE_MAPS
                    else -> current.activeNavEngine
                }
                val resolvedRide = if (rideSnapshot != null && rideSnapshot.isRecording) {
                    rideSnapshot.copy(pausedForAcc = true)
                } else {
                    RideRecordingSnapshot()
                }
                current.copy(
                    savedWallMs = nowMs,
                    cleanShutdown = true,
                    activeNavEngine = resolvedNavEngine,
                    activeUiSurface = resolvedSurface,
                    rideRecording = resolvedRide,
                    media = mediaSnapshot
                )
            }

            val completedElapsedMs = monotonicElapsedMs()
            val elapsedMs = (completedElapsedMs - startElapsedMs).coerceAtLeast(0L)
            lastFlushDurationMs = elapsedMs
            lastCompletedElapsedMs = completedElapsedMs
            runCatching { Log.i(TAG, "ACC flush completed in ${elapsedMs}ms") }
            elapsedMs
        }
    }
}
