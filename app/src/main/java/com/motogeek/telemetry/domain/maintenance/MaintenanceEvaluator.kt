package com.motogeek.telemetry.domain.maintenance

import com.motogeek.telemetry.data.local.MaintenanceTaskEntity
import com.motogeek.telemetry.data.local.MotorcycleEntity
import com.motogeek.telemetry.data.local.ServiceLogEntity
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.max

enum class TaskStatus { OK, DUE_SOON, OVERDUE }

data class MaintenanceTaskStatus(
    val task: MaintenanceTaskEntity,
    val status: TaskStatus,
    val remainingKm: Double?,
    val remainingDays: Long?,
    val nextDueOdometerKm: Double?,
    val lastPerformedKm: Double?,
    val progressFraction: Float
)

class MaintenanceEvaluator {

    companion object {
        private val SUPPORTED_FORMATTERS = listOf(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("yyyy.MM.dd"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd"),
            DateTimeFormatter.ofPattern("dd/MM/yyyy"),
            DateTimeFormatter.ofPattern("dd.MM.yyyy"),
            DateTimeFormatter.ofPattern("MM/dd/yyyy")
        )

        fun parseFlexibleLocalDate(raw: String?, fallback: LocalDate): LocalDate {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return fallback
            val datePart = trimmed.substringBefore('T').substringBefore(' ')
            for (formatter in SUPPORTED_FORMATTERS) {
                try {
                    return LocalDate.parse(datePart, formatter)
                } catch (_: Exception) {
                }
            }
            return fallback
        }

        private const val KM_PER_DAY_EQUIVALENT = 25.0

        /**
         * Sorts maintenance tasks deterministically by what should be done soonest:
         * 1. Urgency bucket: OVERDUE -> DUE_SOON -> OK
         * 2. Scheduled tasks before unscheduled tasks
         * 3. Soonest due metric (smallest remaining km or day-equivalent first; most negative overdue first)
         * 4. Highest progressFraction descending, then remainingKm, remainingDays, and taskName.
         */
        fun sortBySoonestDue(statuses: List<MaintenanceTaskStatus>): List<MaintenanceTaskStatus> {
            return statuses.sortedWith(
                compareBy<MaintenanceTaskStatus> { status ->
                    when (status.status) {
                        TaskStatus.OVERDUE -> 0
                        TaskStatus.DUE_SOON -> 1
                        TaskStatus.OK -> 2
                    }
                }.thenBy { status ->
                    val km = status.remainingKm?.takeIf { it.isFinite() }
                    if (km != null || status.remainingDays != null) 0 else 1
                }.thenBy { status ->
                    val km = status.remainingKm?.takeIf { it.isFinite() }
                    val dayEquiv = status.remainingDays?.toDouble()?.times(KM_PER_DAY_EQUIVALENT)
                    when {
                        km != null && dayEquiv != null -> minOf(km, dayEquiv)
                        km != null -> km
                        dayEquiv != null -> dayEquiv
                        else -> Double.MAX_VALUE
                    }
                }.thenByDescending { status ->
                    status.progressFraction.takeIf { it.isFinite() } ?: 0f
                }.thenBy { status ->
                    status.remainingKm?.takeIf { it.isFinite() } ?: Double.MAX_VALUE
                }.thenBy { status ->
                    status.remainingDays ?: Long.MAX_VALUE
                }.thenBy { status ->
                    status.task.taskName.lowercase()
                }
            )
        }
    }

    fun evaluate(
        motorcycle: MotorcycleEntity,
        tasks: List<MaintenanceTaskEntity>,
        logs: List<ServiceLogEntity>,
        currentDate: LocalDate = LocalDate.now()
    ): List<MaintenanceTaskStatus> {
        val currentOdo = motorcycle.totalOdometerKm

        return tasks.map { task ->
            val taskLogs = logs.filter { log ->
                log.taskId == task.taskId ||
                    log.parseChecklistOrEmpty().any { item ->
                        ServiceChecklistCatalog.itemMatchesAndCompletesTask(item, task)
                    }
            }.sortedWith(
                compareByDescending<ServiceLogEntity> {
                    parseFlexibleLocalDate(it.performedAtIsoDate, LocalDate.MIN)
                }.thenByDescending { it.odometerAtServiceKm }
            )

            val lastLog = taskLogs.firstOrNull()

            var nextDueKm: Double? = null
            var remainingKm: Double? = null
            var remainingDays: Long? = null
            var totalIntervalDays: Long? = null

            // Mileage based logic
            val breakInKm = task.firstBreakInAtKm
            val isEligibleForBreakIn = lastLog == null &&
                breakInKm != null &&
                motorcycle.baseOdometerKm < breakInKm
            if (isEligibleForBreakIn) {
                nextDueKm = breakInKm
            } else if (task.intervalKm != null) {
                val lastPerformedKm = lastLog?.odometerAtServiceKm ?: 0.0
                nextDueKm = lastPerformedKm + task.intervalKm
            }

            if (nextDueKm != null) {
                remainingKm = nextDueKm - currentOdo
            }

            // Time based logic
            if (task.intervalMonths != null && task.intervalMonths > 0) {
                val lastDate = lastLog?.let {
                    parseFlexibleLocalDate(it.performedAtIsoDate, currentDate)
                } ?: parseFlexibleLocalDate(motorcycle.startDateIso, currentDate)
                val nextDueDate = lastDate.plusMonths(task.intervalMonths.toLong())
                remainingDays = ChronoUnit.DAYS.between(currentDate, nextDueDate)
                totalIntervalDays = ChronoUnit.DAYS.between(lastDate, nextDueDate)
            }

            // Determine status
            var status = TaskStatus.OK
            val warnKm = task.warningThresholdKm ?: 500.0
            val warnDays = task.warningThresholdDays ?: 30

            if (remainingKm != null) {
                if (remainingKm <= 0) status = TaskStatus.OVERDUE
                else if (remainingKm <= warnKm && status != TaskStatus.OVERDUE) status = TaskStatus.DUE_SOON
            }

            if (remainingDays != null) {
                if (remainingDays <= 0) status = TaskStatus.OVERDUE
                else if (remainingDays <= warnDays && status != TaskStatus.OVERDUE) status = TaskStatus.DUE_SOON
            }

            // Progress fraction for UI (0.0 = just serviced, 1.0 = due)
            var kmProgress = 0f
            if (remainingKm != null && isEligibleForBreakIn && task.firstBreakInAtKm!! > 0) {
                val p = 1f - (remainingKm / task.firstBreakInAtKm).toFloat()
                if (p.isFinite()) kmProgress = max(0f, p)
            } else if (remainingKm != null && task.intervalKm != null && task.intervalKm > 0) {
                val p = 1f - (remainingKm / task.intervalKm).toFloat()
                if (p.isFinite()) kmProgress = max(0f, p)
            }

            var timeProgress = 0f
            if (remainingDays != null && totalIntervalDays != null && totalIntervalDays > 0L) {
                val p = 1f - (remainingDays.toFloat() / totalIntervalDays.toFloat())
                if (p.isFinite()) timeProgress = max(0f, p)
            }

            val progress = max(kmProgress, timeProgress).coerceIn(0f, 1f)

            MaintenanceTaskStatus(
                task = task,
                status = status,
                remainingKm = remainingKm,
                remainingDays = remainingDays,
                nextDueOdometerKm = nextDueKm,
                lastPerformedKm = lastLog?.odometerAtServiceKm,
                progressFraction = progress
            )
        }
    }
}
