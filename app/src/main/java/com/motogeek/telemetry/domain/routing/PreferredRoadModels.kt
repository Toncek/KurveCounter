package com.motogeek.telemetry.domain.routing

import kotlinx.serialization.Serializable

@Serializable
data class PreferredRoadSegment(
    val id: String,
    val name: String,
    val points: List<RoutePoint>,
    val entryLat: Double,
    val entryLon: Double,
    val midLat: Double,
    val midLon: Double,
    val exitLat: Double,
    val exitLon: Double,
    val lengthMeters: Double,
    val enabled: Boolean = true,
    val createdAtEpochMs: Long = 0L
)
