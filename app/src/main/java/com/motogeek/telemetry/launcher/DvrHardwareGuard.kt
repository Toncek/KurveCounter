package com.motogeek.telemetry.launcher

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import java.io.File

data class DvrHardwareSnapshot(
    val uptimeMs: Long,
    val socTempC: Int?,
    val cpuTempStatus: Int,
    val memAvailableMb: Int?
)

data class DvrHardwareDecision(
    val allowed: Boolean,
    val reason: String
)

/**
 * Hardware-budget guard for battery-less DVR pit-stop, remux, and offline sync workloads.
 */
object DvrHardwareGuard {
    const val MIN_UPTIME_MS = 180_000L
    const val MAX_AUTO_SOC_TEMP_C = 68
    const val MAX_FORCE_SOC_TEMP_C = 74
    const val MIN_MEM_AVAILABLE_MB = 650

    private const val PROC_MEMINFO_PATH = "/proc/meminfo"
    private const val SETTING_CPU_TEMPERATURE_STATUS = "cpu_temperature_status"
    private val MEM_AVAILABLE_REGEX = Regex("""MemAvailable:\s+(\d+)\s+kB""")

    fun parseMemAvailableMb(procMemInfo: String?): Int? {
        if (procMemInfo.isNullOrBlank()) return null
        val match = MEM_AVAILABLE_REGEX.find(procMemInfo) ?: return null
        val kb = match.groupValues[1].toLongOrNull() ?: return null
        return (kb / 1024L).toInt()
    }

    fun evaluate(snapshot: DvrHardwareSnapshot, force: Boolean = false): DvrHardwareDecision {
        if (!force && snapshot.uptimeMs < MIN_UPTIME_MS) {
            return DvrHardwareDecision(allowed = false, reason = "boot_settle")
        }
        if (snapshot.cpuTempStatus > 0) {
            return DvrHardwareDecision(allowed = false, reason = "cpu_temp_status")
        }
        val maxTemp = if (force) MAX_FORCE_SOC_TEMP_C else MAX_AUTO_SOC_TEMP_C
        if (snapshot.socTempC != null && snapshot.socTempC >= maxTemp) {
            return DvrHardwareDecision(allowed = false, reason = "thermal_${snapshot.socTempC}C")
        }
        if (snapshot.memAvailableMb != null && snapshot.memAvailableMb < MIN_MEM_AVAILABLE_MB) {
            return DvrHardwareDecision(allowed = false, reason = "low_ram_${snapshot.memAvailableMb}MB")
        }
        return DvrHardwareDecision(allowed = true, reason = "ok")
    }

    fun nextCompanionIndex(currentIndex: Int, listSize: Int): Int {
        if (listSize <= 0) return 0
        return (if (currentIndex < 0) 0 else currentIndex) % listSize
    }

    fun advanceCompanionIndex(currentIndex: Int, listSize: Int): Int {
        if (listSize <= 0) return 0
        return (nextCompanionIndex(currentIndex, listSize) + 1) % listSize
    }

    fun readSnapshot(context: Context): DvrHardwareSnapshot {
        val uptimeMs = SystemClock.elapsedRealtime()
        val socTempC = OemSystemBridge.readSocTempC()
        val cpuTempStatus = runCatching {
            Settings.Global.getInt(context.contentResolver, SETTING_CPU_TEMPERATURE_STATUS, 0)
        }.getOrDefault(0)
        val memAvailableMb = runCatching {
            File(PROC_MEMINFO_PATH).takeIf { it.isFile && it.canRead() }?.readText()
        }.getOrNull()?.let(::parseMemAvailableMb)

        return DvrHardwareSnapshot(
            uptimeMs = uptimeMs,
            socTempC = socTempC,
            cpuTempStatus = cpuTempStatus,
            memAvailableMb = memAvailableMb
        )
    }
}
