package com.motogeek.telemetry.domain.maintenance

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.ceil

/**
 * Pure policy helpers for maintenance due/overdue notifications, snooze ("sleep")
 * persistence, expiry pruning, and alert-signature cooldown gating.
 */
object MaintenanceNotificationPolicy {
    val SLEEP_DAY_OPTIONS: List<Int> = listOf(1, 5, 15, 30)
    const val DAY_MS = 86_400_000L
    const val DEFAULT_COOLDOWN_MS = 24L * 3_600_000L

    private val jsonCodec = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun taskKey(motorcycleId: String, taskId: String): String = "$motorcycleId::$taskId"

    fun reminderKey(motorcycleId: String, reminderId: String): String = "$motorcycleId::rem::$reminderId"

    fun parseSnoozeMap(json: String?): Map<String, Long> {
        val raw = json?.trim().orEmpty()
        if (raw.isEmpty() || raw == "{}") return emptyMap()
        return runCatching {
            jsonCodec.decodeFromString<Map<String, Long>>(raw)
        }.getOrDefault(emptyMap())
            .filterValues { it > 0L }
    }

    fun serializeSnoozeMap(map: Map<String, Long>, nowMs: Long = System.currentTimeMillis()): String {
        val active: Map<String, Long> = map.filterValues { it > nowMs }.toSortedMap()
        if (active.isEmpty()) return "{}"
        return jsonCodec.encodeToString(active)
    }

    fun snoozeForDays(
        map: Map<String, Long>,
        key: String,
        days: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, Long> {
        val untilMs = nowMs + days.coerceIn(1, 365) * DAY_MS
        return map + (key to untilMs)
    }

    fun clearSnooze(map: Map<String, Long>, key: String): Map<String, Long> = map - key

    fun isSnoozed(
        map: Map<String, Long>,
        key: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val untilMs = map[key] ?: return false
        return untilMs > nowMs
    }

    fun remainingSleepDays(
        map: Map<String, Long>,
        key: String,
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        val untilMs = map[key] ?: return 0
        if (untilMs <= nowMs) return 0
        return ceil((untilMs - nowMs) / DAY_MS.toDouble()).toInt().coerceAtLeast(0)
    }

    fun activeSnoozeCount(
        map: Map<String, Long>,
        nowMs: Long = System.currentTimeMillis()
    ): Int = map.values.count { it > nowMs }

    fun buildActiveAlertSignature(
        bikeId: String,
        taskIds: List<String>,
        reminderIds: List<String>
    ): String {
        val cleanTasks = taskIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
        val cleanReminders = reminderIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
        if (cleanTasks.isEmpty() && cleanReminders.isEmpty()) return ""
        return "${bikeId.trim()}|T:${cleanTasks.joinToString(",")}|R:${cleanReminders.joinToString(",")}"
    }

    fun shouldNotifyNow(
        lastNotifiedMs: Long,
        activeAlertSignature: String,
        lastSignature: String,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (activeAlertSignature.isBlank()) return false
        if (activeAlertSignature == lastSignature && (nowMs - lastNotifiedMs) in 0 until cooldownMs) {
            return false
        }
        return true
    }

    fun shouldAllowOsNotification(
        notificationsEnabled: Boolean,
        onlyWhenAppOpen: Boolean,
        isAppInForeground: Boolean
    ): Boolean = notificationsEnabled && (!onlyWhenAppOpen || isAppInForeground)
}
