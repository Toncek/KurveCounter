package com.motogeek.telemetry.domain.routing

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
enum class RouteStopCategory {
    VIEWPOINT,
    TEMPLE,
    CAFE,
    FOOD,
    FUEL,
    DESTINATION,
    REST_AREA
}

@Serializable
enum class RouteStopTriggerType {
    DESTINATION,
    FATIGUE_RULE,
    HIGHLIGHT
}

@Serializable
data class RouteStop(
    val id: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val category: RouteStopCategory,
    val triggerType: RouteStopTriggerType,
    val reason: String,
    val distanceFromStartKm: Double,
    val distanceFromPreviousKm: Double = 0.0,
    val durationFromPreviousMin: Int = 0,
    val etaMin: Int,
    val suggestedBreakMin: Int,
    val isPlannedStop: Boolean = triggerType != RouteStopTriggerType.HIGHLIGHT
)

@Serializable
data class RouteLeg(
    val index: Int,
    val fromName: String,
    val toName: String,
    val distanceKm: Double,
    val ridingDurationMin: Int,
    val breakAfterMin: Int = 0,
    val isReturnLeg: Boolean = false,
    val stop: RouteStop? = null
)

@Serializable
data class PlannedRoute(
    val id: String,
    val title: String,
    val polyline: List<RoutePoint>,
    val totalDistanceKm: Double,
    val ridingDurationMin: Int,
    val totalDurationMin: Int,
    val overlapPercentage: Double,
    val outboundSplitPointIndex: Int = 0,
    val highlights: List<String>,
    val legs: List<RouteLeg>,
    val stops: List<RouteStop>,
    val mainDestinationName: String? = null
) {
    val uniquenessPercentage: Int
        get() {
            val safeOverlap = if (overlapPercentage.isFinite()) overlapPercentage else 0.0
            return (100.0 - safeOverlap).roundToInt().coerceIn(0, 100)
        }
}
