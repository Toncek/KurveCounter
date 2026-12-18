package com.motogeek.telemetry.domain.routing

import com.motogeek.telemetry.data.local.PlannedRouteEntity
import kotlinx.serialization.json.Json
import java.util.Locale
import java.util.UUID

enum class SavedRouteSort {
    RECENT,
    SHORTEST,
    LONGEST,
    NAME
}

data class DecodedSavedRoute(
    val entity: PlannedRouteEntity,
    val route: ComputedRoute,
    val waypointCount: Int,
    val isRoundTrip: Boolean,
    val isDraft: Boolean
)

/**
 * Pure Kotlin helper for decoding, preparing, naming, filtering, sorting, and duplicating saved routes.
 */
object SavedRouteHelper {

    private val jsonCodec = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val GENERIC_ROUTE_NAMES = setOf(
        "route",
        "draft",
        "draft route",
        "saved route",
        "custom route",
        "untitled"
    )

    fun decodeSavedRoute(entity: PlannedRouteEntity): DecodedSavedRoute {
        val pts = PolylineCodec.decode(entity.encodedPolyline)
        val parsedWps = runCatching {
            if (entity.waypointsJson.isBlank()) emptyList()
            else jsonCodec.decodeFromString<List<RouteWaypoint>>(entity.waypointsJson)
        }.getOrElse {
            runCatching {
                if (entity.shapingPointsJson.isBlank()) emptyList()
                else jsonCodec.decodeFromString<List<RouteWaypoint>>(entity.shapingPointsJson)
            }.getOrDefault(emptyList())
        }

        val resolvedProfile = entity.routingProfile.ifBlank { RoutingProfile.MOTO_TWISTY.code }
        val resolvedWps = when {
            parsedWps.isNotEmpty() -> parsedWps
            pts.size >= 2 -> listOf(
                RouteWaypoint(
                    id = "${entity.routeId}_start",
                    latitude = pts.first().latitude,
                    longitude = pts.first().longitude,
                    name = "Start",
                    legProfileCode = resolvedProfile
                ),
                RouteWaypoint(
                    id = "${entity.routeId}_end",
                    latitude = pts.last().latitude,
                    longitude = pts.last().longitude,
                    name = entity.name.ifBlank { "Destination" },
                    legProfileCode = resolvedProfile
                )
            )
            else -> emptyList()
        }

        val legs = runCatching {
            if (entity.legsJson.isBlank()) emptyList()
            else jsonCodec.decodeFromString<List<RouteLegSummary>>(entity.legsJson)
        }.getOrDefault(emptyList())

        val isRoundTrip = PlannerWaypointHelper.isRoundTrip(resolvedWps) ||
            (resolvedWps.size <= 2 && pts.size >= 3 &&
                GeoUtils.distanceMeters(
                    pts.first().latitude,
                    pts.first().longitude,
                    pts.last().latitude,
                    pts.last().longitude
                ) <= 250.0)

        val isBeelineDraft = resolvedWps.size >= 2 &&
            pts.size == resolvedWps.size &&
            pts.indices.all { idx ->
                GeoUtils.distanceMeters(
                    pts[idx].latitude,
                    pts[idx].longitude,
                    resolvedWps[idx].latitude,
                    resolvedWps[idx].longitude
                ) <= 5.0
            }
        val isDraft = pts.size < 2 || entity.distanceMeters <= 0.0 || isBeelineDraft

        val instructions = if (pts.size >= 2) {
            BrouterRoutingEngine.buildGeometryInstructions(pts)
        } else {
            emptyList()
        }

        val route = ComputedRoute(
            routeId = entity.routeId,
            name = entity.name.ifBlank { "Route" },
            profileCode = resolvedProfile,
            waypoints = resolvedWps,
            points = pts,
            legs = legs,
            instructions = instructions,
            distanceMeters = entity.distanceMeters,
            durationSeconds = entity.durationSeconds,
            elevationGainMeters = entity.elevationGainMeters,
            encodedPolyline = entity.encodedPolyline,
            isDirectBeeline = isDraft
        )

        return DecodedSavedRoute(
            entity = entity,
            route = route,
            waypointCount = resolvedWps.size,
            isRoundTrip = isRoundTrip,
            isDraft = isDraft
        )
    }

    fun prepareRouteForSave(
        route: ComputedRoute,
        name: String,
        routeIdOverride: String? = null,
        fallbackWaypoints: List<RouteWaypoint> = emptyList()
    ): ComputedRoute {
        val resolvedId = routeIdOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: route.routeId.trim().takeIf { it.isNotEmpty() }
            ?: UUID.randomUUID().toString()
        val resolvedName = name.trim().ifBlank { suggestDefaultRouteName(route) }
        val resolvedProfile = route.profileCode.ifBlank { RoutingProfile.MOTO_TWISTY.code }

        val resolvedWaypoints = when {
            route.waypoints.isNotEmpty() -> route.waypoints
            fallbackWaypoints.isNotEmpty() -> fallbackWaypoints
            route.points.size >= 2 -> listOf(
                RouteWaypoint(
                    id = "${resolvedId}_start",
                    latitude = route.points.first().latitude,
                    longitude = route.points.first().longitude,
                    name = "Start",
                    legProfileCode = resolvedProfile
                ),
                RouteWaypoint(
                    id = "${resolvedId}_end",
                    latitude = route.points.last().latitude,
                    longitude = route.points.last().longitude,
                    name = resolvedName,
                    legProfileCode = resolvedProfile
                )
            )
            route.points.size == 1 -> listOf(
                RouteWaypoint(
                    id = "${resolvedId}_start",
                    latitude = route.points.first().latitude,
                    longitude = route.points.first().longitude,
                    name = resolvedName,
                    legProfileCode = resolvedProfile
                )
            )
            else -> emptyList()
        }

        val resolvedPoints = when {
            route.points.isNotEmpty() -> route.points
            route.encodedPolyline.isNotBlank() -> PolylineCodec.decode(route.encodedPolyline)
            resolvedWaypoints.isNotEmpty() -> resolvedWaypoints.map { RoutePoint(it.latitude, it.longitude) }
            else -> emptyList()
        }

        val resolvedPolyline = when {
            route.points.isNotEmpty() -> PolylineCodec.encode(resolvedPoints)
            route.encodedPolyline.isNotBlank() -> route.encodedPolyline
            resolvedPoints.isNotEmpty() -> PolylineCodec.encode(resolvedPoints)
            else -> ""
        }

        return route.copy(
            routeId = resolvedId,
            name = resolvedName,
            profileCode = resolvedProfile,
            waypoints = resolvedWaypoints,
            points = resolvedPoints,
            encodedPolyline = resolvedPolyline
        )
    }

    fun suggestDefaultRouteName(
        route: ComputedRoute,
        roundtripTitle: String? = null
    ): String {
        val rtTitle = roundtripTitle?.trim().orEmpty()
        if (rtTitle.isNotEmpty()) return rtTitle

        val existingName = route.name.trim()
        if (existingName.isNotEmpty() && existingName.lowercase(Locale.ROOT) !in GENERIC_ROUTE_NAMES) {
            return existingName
        }

        val primaryWaypoints = route.waypoints.filter { !it.isShapingPoint }.ifEmpty { route.waypoints }
        if (PlannerWaypointHelper.isRoundTrip(route.waypoints)) {
            val startName = primaryWaypoints.firstOrNull()?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Start"
            val viaName = primaryWaypoints
                .drop(1)
                .dropLast(1)
                .firstOrNull { it.name.isNotBlank() && !it.name.trim().equals(startName, ignoreCase = true) }
                ?.name
                ?.trim()
            return if (viaName != null) "$startName -> $viaName Loop" else "$startName Loop"
        }

        if (primaryWaypoints.size >= 2) {
            val startName = primaryWaypoints.first().name.trim().ifBlank { "Start" }
            val endName = primaryWaypoints.last().name.trim().ifBlank { "Finish" }
            return "$startName -> $endName"
        }

        if (primaryWaypoints.size == 1) {
            return primaryWaypoints.first().name.trim().ifBlank { "Saved Route" }
        }

        return existingName.ifBlank { "Saved Route" }
    }

    fun suggestRoundtripNote(planned: PlannedRoute?): String {
        val stopNames = planned?.stops
            ?.filter { it.isPlannedStop && it.name.isNotBlank() }
            ?.map { it.name.trim() }
            ?.distinct()
            .orEmpty()
        if (stopNames.isEmpty()) return ""
        return "Stops: ${stopNames.joinToString(" • ")}"
    }

    fun filterAndSortSavedRoutes(
        routes: List<PlannedRouteEntity>,
        query: String,
        sort: SavedRouteSort,
        profileFilter: String? = null
    ): List<PlannedRouteEntity> {
        val normalizedProfile = profileFilter?.trim()?.takeIf { it.isNotEmpty() && !it.equals("ALL", ignoreCase = true) }
        val q = query.trim().lowercase(Locale.ROOT)

        val filtered = routes.filter { entity ->
            if (entity.isDeleted) return@filter false
            if (normalizedProfile != null && !entity.routingProfile.equals(normalizedProfile, ignoreCase = true)) {
                return@filter false
            }
            if (q.isNotEmpty()) {
                val matches = entity.name.lowercase(Locale.ROOT).contains(q) ||
                    entity.note.lowercase(Locale.ROOT).contains(q) ||
                    entity.routingProfile.lowercase(Locale.ROOT).contains(q) ||
                    entity.targetVehicleProfile.lowercase(Locale.ROOT).contains(q)
                if (!matches) return@filter false
            }
            true
        }

        return when (sort) {
            SavedRouteSort.RECENT -> filtered.sortedWith(
                compareByDescending<PlannedRouteEntity> { it.updatedAtEpochMs }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
            SavedRouteSort.SHORTEST -> filtered.sortedWith(
                compareBy<PlannedRouteEntity> { it.distanceMeters }
                    .thenByDescending { it.updatedAtEpochMs }
            )
            SavedRouteSort.LONGEST -> filtered.sortedWith(
                compareByDescending<PlannedRouteEntity> { it.distanceMeters }
                    .thenByDescending { it.updatedAtEpochMs }
            )
            SavedRouteSort.NAME -> filtered.sortedWith(
                compareBy<PlannedRouteEntity> { it.name.lowercase(Locale.ROOT) }
                    .thenByDescending { it.updatedAtEpochMs }
            )
        }
    }

    fun duplicateRouteCopy(
        entity: PlannedRouteEntity,
        copySuffix: String = "Copy"
    ): ComputedRoute {
        val decoded = decodeSavedRoute(entity)
        val suffix = copySuffix.trim().ifBlank { "Copy" }
        val baseName = entity.name.trim().ifBlank { "Route" }
        return decoded.route.copy(
            routeId = UUID.randomUUID().toString(),
            name = "$baseName ($suffix)"
        )
    }
}
