package com.motogeek.telemetry.data.local

import androidx.room.withTransaction
import com.motogeek.telemetry.domain.maintenance.ServiceTaskDeduplicator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.io.File

class MotoGeekRepository(
    val dao: MotoGeekDao,
    private val database: MotoGeekDatabase? = null
) {
    suspend fun <R> runInTransaction(block: suspend () -> R): R =
        database?.withTransaction(block) ?: block()

    fun getAllMotorcycles(): Flow<List<MotorcycleEntity>> = dao.getAllMotorcycles()

    suspend fun getActiveMotorcycle(): MotorcycleEntity? = dao.getActiveMotorcycle()

    fun getActiveMotorcycleFlow(): Flow<MotorcycleEntity?> = dao.getActiveMotorcycleFlow()

    suspend fun getMotorcycleById(id: String): MotorcycleEntity? = dao.getMotorcycleById(id)

    suspend fun clearActiveMotorcycles() {
        dao.clearActiveMotorcycles()
    }

    suspend fun selectActiveMotorcycle(motorcycleId: String) {
        runInTransaction {
            dao.clearActiveMotorcycles()
            dao.setActiveMotorcycle(motorcycleId)
        }
    }

    suspend fun insertMotorcycle(motorcycle: MotorcycleEntity) {
        dao.insertMotorcycle(motorcycle)
    }

    suspend fun updateMotorcycle(motorcycle: MotorcycleEntity) {
        dao.updateMotorcycle(motorcycle)
    }

    suspend fun deleteMotorcycle(motorcycleId: String) {
        dao.deleteMotorcycle(motorcycleId)
    }

    suspend fun deleteAllMotorcycles() {
        dao.deleteAllMotorcycles()
    }

    suspend fun updateOdometerManualOffset(motorcycleId: String, userTargetOdometerKm: Double, baseOdometerKm: Double, accumulatedTrackedKm: Double) {
        val offset = userTargetOdometerKm - (baseOdometerKm + accumulatedTrackedKm)
        dao.updateMotorcycleManualOffset(motorcycleId, offset)
    }

    suspend fun addAccumulatedTrackedKm(motorcycleId: String, distanceKm: Double) {
        dao.addAccumulatedTrackedKm(motorcycleId, distanceKm)
    }

    fun getAllRideSessions(): Flow<List<RideSessionEntity>> = dao.getAllRideSessions()

    fun getRideSessionsForMotorcycle(motorcycleId: String): Flow<List<RideSessionEntity>> =
        dao.getRideSessionsForMotorcycle(motorcycleId)

    suspend fun getRideSessionsForMotorcycleList(motorcycleId: String): List<RideSessionEntity> =
        dao.getRideSessionsForMotorcycleList(motorcycleId)

    suspend fun getRideSessionById(rideId: Long): RideSessionEntity? = dao.getRideSessionById(rideId)

    suspend fun deleteRideSession(rideId: Long) {
        runInTransaction {
            dao.deleteTrackPointsForRide(rideId)
            dao.deleteCornerEventsForRide(rideId)
            dao.deleteRideSession(rideId)
        }
    }

    suspend fun purgeZeroAvgSpeedRides(gpxDir: File? = null, excludeRideId: Long = 0L): Int {
        val rideIds = dao.getZeroAvgSpeedFinishedRideIds()
            .filterNot { excludeRideId > 0L && it == excludeRideId }
        if (rideIds.isEmpty()) return 0
        for (rideId in rideIds) {
            deleteRideSession(rideId)
            deleteRideGpxFiles(gpxDir, rideId)
        }
        return rideIds.size
    }

    private fun deleteRideGpxFiles(gpxDir: File?, rideId: Long) {
        if (gpxDir == null || !gpxDir.exists() || !gpxDir.isDirectory) return
        val exactName = "ride_${rideId}.gpx"
        val prefix = "ride_${rideId}_"
        gpxDir.listFiles { file ->
            file.isFile && (file.name == exactName || (file.name.startsWith(prefix) && file.name.endsWith(".gpx")))
        }?.forEach { file ->
            runCatching { file.delete() }
        }
    }

    suspend fun updateRideSessionDetails(rideId: Long, name: String?, notes: String?) {
        dao.updateRideSessionDetails(rideId, name, notes)
    }

    suspend fun insertRideSession(rideSession: RideSessionEntity): Long {
        return dao.insertRideSession(rideSession)
    }

    suspend fun updateRideSession(rideSession: RideSessionEntity) {
        dao.updateRideSession(rideSession)
    }

    suspend fun insertCornerEvents(cornerEvents: List<CornerEventEntity>) {
        dao.insertCornerEvents(cornerEvents)
    }

    fun getCornerEventsForRide(rideId: Long): Flow<List<CornerEventEntity>> = dao.getCornerEventsForRide(rideId)

    suspend fun getCornerEventsListForRide(rideId: Long): List<CornerEventEntity> =
        dao.getCornerEventsListForRide(rideId)

    suspend fun insertTelemetryTrackPoints(trackPoints: List<TelemetryTrackPointEntity>) {
        dao.insertTelemetryTrackPoints(trackPoints)
    }

    fun getTelemetryTrackPointsForRide(rideId: Long): Flow<List<TelemetryTrackPointEntity>> =
        dao.getTelemetryTrackPointsForRide(rideId)

    suspend fun getTelemetryTrackPointsListForRide(rideId: Long): List<TelemetryTrackPointEntity> =
        dao.getTelemetryTrackPointsListForRide(rideId)

    // --- Maintenance Tasks ---
    suspend fun insertMaintenanceTask(task: MaintenanceTaskEntity) {
        dao.insertMaintenanceTask(task)
    }

    suspend fun insertMaintenanceTasks(tasks: List<MaintenanceTaskEntity>) {
        dao.insertMaintenanceTasks(tasks)
    }

    suspend fun deleteMaintenanceTask(taskId: String, motorcycleId: String) {
        dao.deleteMaintenanceTask(taskId, motorcycleId)
    }

    suspend fun getMaintenanceTasksForMotorcycle(motorcycleId: String): List<MaintenanceTaskEntity> {
        return dao.getMaintenanceTasksForMotorcycle(motorcycleId)
    }

    fun getMaintenanceTasksForMotorcycleFlow(motorcycleId: String): Flow<List<MaintenanceTaskEntity>> {
        return dao.getMaintenanceTasksForMotorcycleFlow(motorcycleId)
    }

    suspend fun deduplicateMaintenanceTasksForBike(motorcycleId: String): Int = runInTransaction {
        val currentTasks = dao.getMaintenanceTasksForMotorcycle(motorcycleId)
        val result = ServiceTaskDeduplicator.deduplicateTasks(currentTasks)
        for (taskId in result.removedTaskIds) {
            dao.deleteMaintenanceTask(taskId, motorcycleId)
        }
        if (result.deduplicatedTasks.isNotEmpty()) {
            dao.insertMaintenanceTasks(result.deduplicatedTasks)
        }
        val currentLogs = dao.getServiceLogsForMotorcycle(motorcycleId)
        for (log in currentLogs) {
            val remapped = ServiceTaskDeduplicator.remapServiceLog(
                log,
                result.deduplicatedTasks,
                result.remappedTaskIds
            )
            if (remapped != log) {
                dao.updateServiceLog(remapped)
            }
        }
        result.removedTaskIds.size
    }

    // --- Service Logs ---
    suspend fun insertServiceLog(serviceLog: ServiceLogEntity) {
        dao.insertServiceLog(serviceLog)
    }

    suspend fun insertServiceLogs(serviceLogs: List<ServiceLogEntity>) {
        dao.insertServiceLogs(serviceLogs)
    }

    suspend fun updateServiceLog(serviceLog: ServiceLogEntity) {
        dao.updateServiceLog(serviceLog)
    }

    suspend fun deleteServiceLog(logId: String) {
        dao.deleteServiceLog(logId)
    }

    suspend fun getServiceLogsForMotorcycle(motorcycleId: String): List<ServiceLogEntity> {
        return dao.getServiceLogsForMotorcycle(motorcycleId)
    }

    fun getServiceLogsForMotorcycleFlow(motorcycleId: String): Flow<List<ServiceLogEntity>> {
        return dao.getServiceLogsForMotorcycleFlow(motorcycleId)
    }

    // --- Fuel Logs ---
    suspend fun insertFuelLog(fuelLog: FuelLogEntity) { dao.insertFuelLog(fuelLog) }
    suspend fun updateFuelLog(fuelLog: FuelLogEntity) { dao.updateFuelLog(fuelLog) }
    suspend fun deleteFuelLog(fuelId: Long) { dao.deleteFuelLog(fuelId) }
    fun getFuelLogsForMotorcycle(motorcycleId: String): Flow<List<FuelLogEntity>> =
        dao.getFuelLogsForMotorcycle(motorcycleId)
    suspend fun getFuelLogsForMotorcycleList(motorcycleId: String): List<FuelLogEntity> =
        dao.getFuelLogsForMotorcycleList(motorcycleId)

    // --- Part Logs ---
    suspend fun insertPartLog(partLog: PartLogEntity) { dao.insertPartLog(partLog) }
    suspend fun updatePartLog(partLog: PartLogEntity) { dao.updatePartLog(partLog) }
    suspend fun deletePartLog(partId: Long) { dao.deletePartLog(partId) }
    fun getPartLogsForMotorcycle(motorcycleId: String): Flow<List<PartLogEntity>> =
        dao.getPartLogsForMotorcycle(motorcycleId)
    suspend fun getPartLogsForMotorcycleList(motorcycleId: String): List<PartLogEntity> =
        dao.getPartLogsForMotorcycleList(motorcycleId)

    // --- Reminders ---
    suspend fun insertReminder(reminder: ReminderEntity) { dao.insertReminder(reminder) }
    suspend fun updateReminder(reminder: ReminderEntity) { dao.updateReminder(reminder) }
    suspend fun deleteReminder(reminderId: Long) { dao.deleteReminder(reminderId) }
    fun getRemindersForMotorcycle(motorcycleId: String): Flow<List<ReminderEntity>> =
        dao.getRemindersForMotorcycle(motorcycleId)
    suspend fun getRemindersForMotorcycleList(motorcycleId: String): List<ReminderEntity> =
        dao.getRemindersForMotorcycleList(motorcycleId)

    // --- Activity App Logs ---
    suspend fun logActivity(motorcycleId: String, category: String, title: String, details: String, iconKey: String = "INFO") {
        dao.insertAppLog(
            AppLogEntity(
                motorcycleId = motorcycleId,
                category = category,
                title = title,
                details = details,
                iconKey = iconKey
            )
        )
    }
    suspend fun insertAppLogs(appLogs: List<AppLogEntity>) { dao.insertAppLogs(appLogs) }
    fun getAppLogsForMotorcycle(motorcycleId: String): Flow<List<AppLogEntity>> =
        dao.getAppLogsForMotorcycle(motorcycleId)
    suspend fun getAppLogsForMotorcycleList(motorcycleId: String): List<AppLogEntity> =
        dao.getAppLogsForMotorcycleList(motorcycleId)
    suspend fun deleteAppLog(logId: String) { dao.deleteAppLog(logId) }
    suspend fun clearAppLogs(motorcycleId: String) { dao.clearAppLogs(motorcycleId) }

    // --- Aggregations ---
    suspend fun getTotalServiceCost(motorcycleId: String): Double? = dao.getTotalServiceCost(motorcycleId)
    suspend fun getTotalPartsCost(motorcycleId: String): Double? = dao.getTotalPartsCost(motorcycleId)
    suspend fun getTotalFuelCost(motorcycleId: String): Double? = dao.getTotalFuelCost(motorcycleId)
    fun getAvgFuelConsumption(motorcycleId: String): Flow<Double?> = dao.getAvgFuelConsumption(motorcycleId)

    // --- Active Navigation State ---
    suspend fun upsertActiveNavigationState(state: ActiveNavigationStateEntity) =
        dao.upsertActiveNavigationState(state)
    suspend fun getActiveNavigationState(): ActiveNavigationStateEntity? =
        dao.getActiveNavigationState()
    fun getActiveNavigationStateFlow(): Flow<ActiveNavigationStateEntity?> =
        dao.getActiveNavigationStateFlow()
    suspend fun clearActiveNavigationState() = dao.clearActiveNavigationState()

    // --- Planned Routes & Saved Waypoints ---
    suspend fun upsertPlannedRoute(route: PlannedRouteEntity) = dao.upsertPlannedRoute(route)
    fun getActivePlannedRoutesFlow(): Flow<List<PlannedRouteEntity>> = dao.getActivePlannedRoutesFlow()
    suspend fun getActivePlannedRoutesList(): List<PlannedRouteEntity> = dao.getActivePlannedRoutesList()
    suspend fun getPlannedRouteById(routeId: String): PlannedRouteEntity? = dao.getPlannedRouteById(routeId)
    suspend fun softDeletePlannedRoute(routeId: String, updatedAtMs: Long = System.currentTimeMillis()) =
        dao.softDeletePlannedRoute(routeId, updatedAtMs)

    suspend fun upsertSavedWaypoint(waypoint: SavedWaypointEntity) = dao.upsertSavedWaypoint(waypoint)
    fun getActiveSavedWaypointsFlow(): Flow<List<SavedWaypointEntity>> = dao.getActiveSavedWaypointsFlow()
    suspend fun getActiveSavedWaypointsList(): List<SavedWaypointEntity> = dao.getActiveSavedWaypointsList()
    suspend fun softDeleteSavedWaypoint(waypointId: String, updatedAtMs: Long = System.currentTimeMillis()) =
        dao.softDeleteSavedWaypoint(waypointId, updatedAtMs)
}
