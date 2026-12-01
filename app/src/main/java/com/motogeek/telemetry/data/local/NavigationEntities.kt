package com.motogeek.telemetry.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
data class NavWaypointState(
    val id: String,
    val latitude: Double,
    val longitude: Double,
    val name: String = "",
    val isShapingPoint: Boolean = false,
    val isReached: Boolean = false,
    val legProfile: String? = null
)

@Serializable
@Entity(tableName = "active_navigation_state")
data class ActiveNavigationStateEntity(
    @PrimaryKey
    val id: String = SINGLETON_ID,
    val routeId: String? = null,
    val vehicleId: String = "",
    val waypointsJson: String = "[]",
    val currentWaypointIndex: Int = 0,
    val remainingPolylineEncoded: String = "",
    val activeRoutingProfile: String = "MOTO_TWISTY",
    val isNavigating: Boolean = false,
    val updatedAtEpochMs: Long = 0L
) {
    companion object {
        const val SINGLETON_ID = "ACTIVE"
    }
}

@Serializable
@Entity(tableName = "planned_routes")
data class PlannedRouteEntity(
    @PrimaryKey
    val routeId: String,
    val name: String,
    val targetVehicleProfile: String = VehicleProfileType.MOTO_ROAD.code,
    val routingProfile: String = "MOTO_TWISTY",
    val waypointsJson: String = "[]",
    val shapingPointsJson: String = "[]",
    val legsJson: String = "[]",
    val encodedPolyline: String = "",
    val distanceMeters: Double = 0.0,
    val durationSeconds: Long = 0L,
    val elevationGainMeters: Double = 0.0,
    val note: String = "",
    val updatedAtEpochMs: Long = 0L,
    val isDeleted: Boolean = false
)

@Serializable
@Entity(tableName = "saved_waypoints")
data class SavedWaypointEntity(
    @PrimaryKey
    val waypointId: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val category: String = "WAYPOINT",
    val note: String = "",
    val updatedAtEpochMs: Long = 0L,
    val isDeleted: Boolean = false
)
