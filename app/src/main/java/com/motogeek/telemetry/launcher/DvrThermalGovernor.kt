package com.motogeek.telemetry.launcher

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.Immutable

enum class ThermalTier {
    NORMAL,
    WARM,
    HOT
}

@Immutable
data class ThermalGovernorDecision(
    val tier: ThermalTier = ThermalTier.NORMAL,
    val targetMapFps: Int = 20,
    val dimMultiplier: Float = 1.0f,
    val pauseDriveOffload: Boolean = false,
    val socTempC: Int? = null,
    val headroom: Float? = null
)

/**
 * 3-tier hysteretic thermal governor combining SoC sysfs temperature, Android PowerManager
 * thermal status (API 29+), and throttled thermal headroom forecast (API 30+).
 */
object DvrThermalGovernor {
    const val WARM_ENTER_SOC_C = 72
    const val WARM_EXIT_SOC_C = 67
    const val HOT_ENTER_SOC_C = 78
    const val HOT_EXIT_SOC_C = 73

    const val WARM_ENTER_HEADROOM = 0.85f
    const val WARM_EXIT_HEADROOM = 0.78f
    const val HOT_ENTER_HEADROOM = 0.95f
    const val HOT_EXIT_HEADROOM = 0.88f

    const val WARM_ENTER_THERMAL_STATUS = 3
    const val HOT_ENTER_THERMAL_STATUS = 4

    const val HEADROOM_FORECAST_SECONDS = 10
    const val HEADROOM_THROTTLE_MS = 10_000L

    @Volatile
    var currentDecision: ThermalGovernorDecision = ThermalGovernorDecision()

    private val headroomLock = Any()
    private var lastHeadroomQueryMs: Long = Long.MIN_VALUE
    private var cachedHeadroom: Float? = null

    fun shouldPauseDriveOffload(): Boolean = currentDecision.pauseDriveOffload

    fun evaluate(
        socTempC: Int?,
        headroom: Float?,
        thermalStatus: Int,
        currentTier: ThermalTier
    ): ThermalGovernorDecision {
        val finiteHeadroom = headroom?.takeIf { it.isFinite() }

        val enterHot = (socTempC != null && socTempC >= HOT_ENTER_SOC_C) ||
            (finiteHeadroom != null && finiteHeadroom >= HOT_ENTER_HEADROOM) ||
            thermalStatus >= HOT_ENTER_THERMAL_STATUS
        val exitHot = (socTempC == null || socTempC < HOT_EXIT_SOC_C) &&
            (finiteHeadroom == null || finiteHeadroom < HOT_EXIT_HEADROOM) &&
            thermalStatus < HOT_ENTER_THERMAL_STATUS

        val enterWarm = (socTempC != null && socTempC >= WARM_ENTER_SOC_C) ||
            (finiteHeadroom != null && finiteHeadroom >= WARM_ENTER_HEADROOM) ||
            thermalStatus >= WARM_ENTER_THERMAL_STATUS
        val exitWarm = (socTempC == null || socTempC < WARM_EXIT_SOC_C) &&
            (finiteHeadroom == null || finiteHeadroom < WARM_EXIT_HEADROOM) &&
            thermalStatus < WARM_ENTER_THERMAL_STATUS

        val nextTier = when {
            enterHot -> ThermalTier.HOT
            currentTier == ThermalTier.HOT && !exitHot -> ThermalTier.HOT
            enterWarm -> ThermalTier.WARM
            currentTier == ThermalTier.WARM && !exitWarm -> ThermalTier.WARM
            else -> ThermalTier.NORMAL
        }

        return when (nextTier) {
            ThermalTier.HOT -> ThermalGovernorDecision(
                tier = ThermalTier.HOT,
                targetMapFps = 5,
                dimMultiplier = 0.80f,
                pauseDriveOffload = true,
                socTempC = socTempC,
                headroom = finiteHeadroom
            )
            ThermalTier.WARM -> ThermalGovernorDecision(
                tier = ThermalTier.WARM,
                targetMapFps = 10,
                dimMultiplier = 1.0f,
                pauseDriveOffload = false,
                socTempC = socTempC,
                headroom = finiteHeadroom
            )
            ThermalTier.NORMAL -> ThermalGovernorDecision(
                tier = ThermalTier.NORMAL,
                targetMapFps = 20,
                dimMultiplier = 1.0f,
                pauseDriveOffload = false,
                socTempC = socTempC,
                headroom = finiteHeadroom
            )
        }
    }

    fun readThermalHeadroom(
        context: Context,
        nowMs: Long = SystemClock.elapsedRealtime()
    ): Float? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val powerManager = context.applicationContext.getSystemService(PowerManager::class.java)
            ?: return synchronized(headroomLock) { cachedHeadroom }
        return readThermalHeadroomWith(nowMs) {
            runCatching { powerManager.getThermalHeadroom(HEADROOM_FORECAST_SECONDS) }.getOrNull()
        }
    }

    internal fun readThermalHeadroomWith(
        nowMs: Long,
        fetcher: () -> Float?
    ): Float? = synchronized(headroomLock) {
        val elapsed = if (lastHeadroomQueryMs == Long.MIN_VALUE) {
            Long.MAX_VALUE
        } else {
            nowMs - lastHeadroomQueryMs
        }
        if (elapsed in 0L until HEADROOM_THROTTLE_MS) {
            return cachedHeadroom
        }
        lastHeadroomQueryMs = nowMs
        val raw = runCatching { fetcher() }.getOrNull()
        if (raw != null && !raw.isNaN() && raw.isFinite()) {
            cachedHeadroom = raw
        }
        cachedHeadroom
    }

    fun readCurrentThermalStatus(context: Context): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        val powerManager = context.applicationContext.getSystemService(PowerManager::class.java)
            ?: return 0
        return runCatching { powerManager.currentThermalStatus }.getOrDefault(0)
    }

    internal fun resetHeadroomCacheForTest() {
        synchronized(headroomLock) {
            lastHeadroomQueryMs = Long.MIN_VALUE
            cachedHeadroom = null
        }
    }
}
