package com.motogeek.telemetry.domain.navigation

import com.motogeek.telemetry.data.local.NavWaypointState
import com.motogeek.telemetry.domain.routing.BrouterRoutingEngine
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.RouteInstruction
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.domain.routing.RouteTerrainClassifier
import com.motogeek.telemetry.domain.routing.RouteTerrainSegment
import com.motogeek.telemetry.domain.routing.RoutingProfile
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class ActiveNavigationSessionSnapshot(
    val isNavigating: Boolean = false,
    val routeId: String? = null,
    val routeName: String = "",
    val vehicleId: String = "",
    val activeProfileCode: String = RoutingProfile.MOTO_TWISTY.code,
    val waypoints: List<NavWaypointState> = emptyList(),
    val currentWaypointIndex: Int = 0,
    val routePointsEncoded: String = "",
    val originalPlannedPolylineEncoded: String = "",
    val terrainSegments: List<RouteTerrainSegment> = emptyList(),
    val originalPlannedTerrainSegments: List<RouteTerrainSegment> = emptyList(),
    val instructions: List<RouteInstruction> = emptyList(),
    val lastRouteProgressIndex: Int = 0,
    val remainingDistanceMeters: Double = 0.0,
    val remainingDurationSeconds: Long = 0L,
    val isDirectBeeline: Boolean = false,
    val trip1Km: Double = 0.0,
    val trip2Km: Double = 0.0,
    val updatedAtEpochMs: Long = 0L
)

data class RestoredActiveNavigation(
    val uiState: ActiveNavigationUiState,
    val originalPlannedPoints: List<RoutePoint>,
    val originalPlannedTerrainSegments: List<RouteTerrainSegment>,
    val lastRouteProgressIndex: Int
)

/**
 * Atomic file-backed persistence for the active navigation session so closing,
 * swiping away, or restarting the app resumes navigation with exact route name,
 * progress index, terrain colors, instructions, and trip counters.
 */
class ActiveNavigationSessionStore(
    private val file: File
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val ioLock = Any()

    fun save(snapshot: ActiveNavigationSessionSnapshot) {
        synchronized(ioLock) {
            try {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "${file.name}.tmp")
                val payload = json.encodeToString(snapshot)
                tmp.writeText(payload, Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.writeText(payload, Charsets.UTF_8)
                    tmp.delete()
                }
            } catch (_: Exception) {
            }
        }
    }

    fun load(): ActiveNavigationSessionSnapshot? {
        synchronized(ioLock) {
            return try {
                if (!file.exists() || file.length() <= 0L) return null
                val raw = file.readText(Charsets.UTF_8)
                val parsed = json.decodeFromString<ActiveNavigationSessionSnapshot>(raw)
                parsed.takeIf { it.isNavigating }
            } catch (_: Exception) {
                null
            }
        }
    }

    fun clear() {
        synchronized(ioLock) {
            try {
                if (file.exists()) file.delete()
                val tmp = File(file.parentFile, "${file.name}.tmp")
                if (tmp.exists()) tmp.delete()
            } catch (_: Exception) {
            }
        }
    }
}

object ActiveNavigationSessionRestoreHelper {
    fun restoreFromSnapshot(snapshot: ActiveNavigationSessionSnapshot): RestoredActiveNavigation? {
        if (!snapshot.isNavigating) return null
        val routePts = PolylineCodec.decode(snapshot.routePointsEncoded)
        if (routePts.size < 2) return null

        val originalPts = snapshot.originalPlannedPolylineEncoded
            .takeIf { it.isNotBlank() }
            ?.let { PolylineCodec.decode(it) }
            ?.takeIf { it.size >= 2 }
            ?: routePts

        val profile = RoutingProfile.fromCode(snapshot.activeProfileCode)
        val (terrainSegments, terrainBreakdown) = if (snapshot.terrainSegments.isNotEmpty()) {
            snapshot.terrainSegments to RouteTerrainClassifier.summarizeBreakdown(snapshot.terrainSegments)
        } else {
            RouteTerrainClassifier.buildFallbackSegments(routePts, profile)
        }
        val originalTerrainSegments = if (snapshot.originalPlannedTerrainSegments.isNotEmpty()) {
            snapshot.originalPlannedTerrainSegments
        } else if (originalPts === routePts) {
            terrainSegments
        } else {
            RouteTerrainClassifier.buildFallbackSegments(originalPts, profile).first
        }

        val instructions = snapshot.instructions.ifEmpty {
            BrouterRoutingEngine.buildGeometryInstructions(routePts)
        }
        val progressIdx = snapshot.lastRouteProgressIndex.coerceIn(0, routePts.lastIndex)
        val coveredDist = if (progressIdx > 0) {
            computePolylineDistanceMeters(routePts.subList(0, progressIdx + 1))
        } else {
            0.0
        }
        val remainingPts = if (progressIdx in 0 until routePts.lastIndex) {
            routePts.subList(progressIdx, routePts.size)
        } else {
            routePts
        }
        val computedRemainingDist = computePolylineDistanceMeters(remainingPts)
        val remainingDist = snapshot.remainingDistanceMeters
            .takeIf { it.isFinite() && it > 0.0 }
            ?: computedRemainingDist
        val remainingDur = snapshot.remainingDurationSeconds
            .takeIf { it > 0L }
            ?: (remainingDist / 16.6).toLong().coerceAtLeast(1L)

        val nextInst = instructions.firstOrNull { it.distanceFromStartMeters >= coveredDist - 25.0 }
            ?: instructions.lastOrNull()
        val distToNext = if (nextInst != null) {
            (nextInst.distanceFromStartMeters - coveredDist).coerceAtLeast(0.0)
        } else {
            remainingDist
        }

        val safeWaypoints = snapshot.waypoints
        val safeWpIndex = snapshot.currentWaypointIndex.coerceIn(0, maxOf(0, safeWaypoints.size - 1))
        val routeTitle = snapshot.routeName.ifBlank {
            safeWaypoints.lastOrNull()?.name?.ifBlank { "Restored Route" } ?: "Restored Route"
        }
        val nextWp = NavigationWaypointProgress.compute(
            waypoints = safeWaypoints,
            currentWaypointIndex = safeWpIndex,
            routePoints = routePts,
            currentRoutePointIndex = progressIdx,
            totalRemainingDistanceMeters = remainingDist,
            totalRemainingDurationSeconds = remainingDur
        )

        val uiState = ActiveNavigationUiState(
            isNavigating = true,
            routeId = snapshot.routeId,
            routeName = routeTitle,
            vehicleId = snapshot.vehicleId,
            activeProfileCode = snapshot.activeProfileCode,
            waypoints = safeWaypoints,
            currentWaypointIndex = safeWpIndex,
            routePoints = routePts,
            currentRoutePointIndex = progressIdx,
            terrainSegments = terrainSegments,
            terrainBreakdown = terrainBreakdown,
            instructions = instructions,
            nextInstruction = nextInst,
            distanceToNextManeuverMeters = distToNext,
            remainingDistanceMeters = remainingDist,
            remainingDurationSeconds = remainingDur,
            nextWaypointName = nextWp.targetWaypointName,
            nextWaypointIndex = nextWp.targetWaypointIndex,
            hasIntermediateWaypoint = nextWp.isIntermediateWaypoint,
            distanceToNextWaypointMeters = nextWp.distanceMeters,
            durationToNextWaypointSeconds = nextWp.durationSeconds,
            trip1Km = snapshot.trip1Km.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            trip2Km = snapshot.trip2Km.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            isDirectBeeline = snapshot.isDirectBeeline
        )
        return RestoredActiveNavigation(
            uiState = uiState,
            originalPlannedPoints = originalPts,
            originalPlannedTerrainSegments = originalTerrainSegments,
            lastRouteProgressIndex = progressIdx
        )
    }

    private fun computePolylineDistanceMeters(points: List<RoutePoint>): Double {
        var total = 0.0
        for (i in 1 until points.size) {
            total += GeoUtils.distanceMeters(
                points[i - 1].latitude,
                points[i - 1].longitude,
                points[i].latitude,
                points[i].longitude
            )
        }
        return total
    }
}
