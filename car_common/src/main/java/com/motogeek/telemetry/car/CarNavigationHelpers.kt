package com.motogeek.telemetry.car

import androidx.car.app.model.Distance
import androidx.car.app.navigation.model.Lane
import androidx.car.app.navigation.model.LaneDirection
import androidx.car.app.navigation.model.Maneuver
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure frame-rate throttling policy for Android Auto Surface rendering:
 * caps active MapLibre frame copying to ~30 fps and avoids wasteful background
 * copies once the map becomes idle.
 */
object CarFrameThrottlePolicy {
    const val ACTIVE_INTERVAL_MS = 33L
    const val IDLE_INTERVAL_MS = 1000L

    fun minIntervalMs(isRendering: Boolean): Long {
        return if (isRendering) ACTIVE_INTERVAL_MS else IDLE_INTERVAL_MS
    }

    fun computeDelayMs(isRendering: Boolean, elapsedMs: Long, force: Boolean): Long {
        if (force) return 0L
        val safeElapsed = elapsedMs.coerceAtLeast(0L)
        val interval = minIntervalMs(isRendering)
        return (interval - safeElapsed).coerceAtLeast(0L)
    }
}

data class ParsedVoiceDestination(
    val latitude: Double?,
    val longitude: Double?,
    val query: String
)

/**
 * Parses Google Assistant / Gemini / Android Auto navigation intents (`geo:`, `google.navigation:`,
 * or plain search queries) without requiring Android Uri APIs so it is directly unit-testable.
 */
object CarVoiceIntentParser {
    private val GEO_REGEX = Regex("""^geo:(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)(?:\?(.*))?$""", RegexOption.IGNORE_CASE)
    private val GNAV_REGEX = Regex("""^google\.navigation:(.+)$""", RegexOption.IGNORE_CASE)
    private val LAT_LON_PAIR = Regex("""^(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)(?:\s*\((.+)\))?$""")

    fun parseGeoOrQuery(dataString: String?, queryExtra: String?): ParsedVoiceDestination? {
        val rawData = dataString?.trim().orEmpty()
        val rawExtra = queryExtra?.trim().orEmpty()

        if (rawData.isNotEmpty()) {
            val geoMatch = GEO_REGEX.matchEntire(rawData)
            if (geoMatch != null) {
                val lat = geoMatch.groupValues[1].toDoubleOrNull()
                val lon = geoMatch.groupValues[2].toDoubleOrNull()
                val queryPart = geoMatch.groupValues[3]
                val qParam = extractQueryParam(queryPart, "q")
                val pairFromQ = qParam?.let { LAT_LON_PAIR.matchEntire(it.trim()) }
                val finalLat = when {
                    isValidNonZeroCoord(lat, lon) -> lat
                    pairFromQ != null -> pairFromQ.groupValues[1].toDoubleOrNull()
                    else -> null
                }
                val finalLon = when {
                    isValidNonZeroCoord(lat, lon) -> lon
                    pairFromQ != null -> pairFromQ.groupValues[2].toDoubleOrNull()
                    else -> null
                }
                val label = when {
                    pairFromQ != null && pairFromQ.groupValues[3].isNotBlank() -> pairFromQ.groupValues[3].trim()
                    !qParam.isNullOrBlank() && pairFromQ == null -> qParam.trim()
                    rawExtra.isNotBlank() -> rawExtra
                    else -> ""
                }
                if (isValidNonZeroCoord(finalLat, finalLon) || label.isNotBlank()) {
                    return ParsedVoiceDestination(
                        latitude = if (isValidNonZeroCoord(finalLat, finalLon)) finalLat else null,
                        longitude = if (isValidNonZeroCoord(finalLat, finalLon)) finalLon else null,
                        query = label
                    )
                }
            }

            val gnavMatch = GNAV_REGEX.matchEntire(rawData)
            if (gnavMatch != null) {
                val qParam = extractQueryParam(gnavMatch.groupValues[1], "q").orEmpty().trim()
                val pair = LAT_LON_PAIR.matchEntire(qParam)
                if (pair != null) {
                    val lat = pair.groupValues[1].toDoubleOrNull()
                    val lon = pair.groupValues[2].toDoubleOrNull()
                    if (isValidNonZeroCoord(lat, lon)) {
                        return ParsedVoiceDestination(lat, lon, pair.groupValues[3].trim())
                    }
                }
                if (qParam.isNotBlank()) {
                    return ParsedVoiceDestination(null, null, qParam)
                }
            }

            return ParsedVoiceDestination(null, null, rawData)
        }

        return if (rawExtra.isNotBlank()) {
            ParsedVoiceDestination(null, null, rawExtra)
        } else {
            null
        }
    }

    private fun extractQueryParam(queryPart: String, key: String): String? {
        if (queryPart.isBlank()) return null
        return queryPart.split("&").firstNotNullOfOrNull { segment ->
            val eqIdx = segment.indexOf('=')
            if (eqIdx > 0 && segment.substring(0, eqIdx).equals(key, ignoreCase = true)) {
                val rawVal = segment.substring(eqIdx + 1)
                runCatching { URLDecoder.decode(rawVal, StandardCharsets.UTF_8.name()) }.getOrDefault(rawVal)
            } else {
                null
            }
        }
    }

    private fun isValidNonZeroCoord(lat: Double?, lon: Double?): Boolean {
        if (lat == null || lon == null) return false
        if (!lat.isFinite() || !lon.isFinite()) return false
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return false
        return !(lat == 0.0 && lon == 0.0)
    }
}

data class MappedCarManeuver(
    val maneuverType: Int,
    val iconResId: Int,
    val lanes: List<Lane>
)

object CarManeuverMapper {
    private fun singleLane(shape: Int): List<Lane> = listOf(
        Lane.Builder()
            .addDirection(LaneDirection.create(shape, true))
            .build()
    )

    private fun twoLanes(
        leftShape: Int,
        leftRecommended: Boolean,
        rightShape: Int,
        rightRecommended: Boolean
    ): List<Lane> = listOf(
        Lane.Builder()
            .addDirection(LaneDirection.create(leftShape, leftRecommended))
            .build(),
        Lane.Builder()
            .addDirection(LaneDirection.create(rightShape, rightRecommended))
            .build()
    )

    fun mapTurn(turnType: String): MappedCarManeuver {
        val normalized = turnType.trim().uppercase(Locale.US)
        return when (normalized) {
            "LEFT" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_TURN_NORMAL_LEFT,
                iconResId = R.drawable.ic_car_turn_left,
                lanes = twoLanes(LaneDirection.SHAPE_NORMAL_LEFT, true, LaneDirection.SHAPE_STRAIGHT, false)
            )
            "SHARP_LEFT" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_TURN_SHARP_LEFT,
                iconResId = R.drawable.ic_car_turn_sharp_left,
                lanes = twoLanes(LaneDirection.SHAPE_SHARP_LEFT, true, LaneDirection.SHAPE_STRAIGHT, false)
            )
            "SLIGHT_LEFT" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_TURN_SLIGHT_LEFT,
                iconResId = R.drawable.ic_car_turn_left,
                lanes = twoLanes(LaneDirection.SHAPE_SLIGHT_LEFT, true, LaneDirection.SHAPE_STRAIGHT, false)
            )
            "RIGHT" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_TURN_NORMAL_RIGHT,
                iconResId = R.drawable.ic_car_turn_right,
                lanes = twoLanes(LaneDirection.SHAPE_STRAIGHT, false, LaneDirection.SHAPE_NORMAL_RIGHT, true)
            )
            "SHARP_RIGHT" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_TURN_SHARP_RIGHT,
                iconResId = R.drawable.ic_car_turn_sharp_right,
                lanes = twoLanes(LaneDirection.SHAPE_STRAIGHT, false, LaneDirection.SHAPE_SHARP_RIGHT, true)
            )
            "SLIGHT_RIGHT" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_TURN_SLIGHT_RIGHT,
                iconResId = R.drawable.ic_car_turn_right,
                lanes = twoLanes(LaneDirection.SHAPE_STRAIGHT, false, LaneDirection.SHAPE_SLIGHT_RIGHT, true)
            )
            "ROUNDABOUT" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW,
                iconResId = R.drawable.ic_car_roundabout,
                lanes = singleLane(LaneDirection.SHAPE_STRAIGHT)
            )
            "UTURN" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_U_TURN_LEFT,
                iconResId = R.drawable.ic_car_uturn,
                lanes = singleLane(LaneDirection.SHAPE_U_TURN_LEFT)
            )
            "MERGE" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_MERGE_SIDE_UNSPECIFIED,
                iconResId = R.drawable.ic_car_turn_straight,
                lanes = singleLane(LaneDirection.SHAPE_STRAIGHT)
            )
            "FORK_LEFT" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_FORK_LEFT,
                iconResId = R.drawable.ic_car_turn_left,
                lanes = twoLanes(LaneDirection.SHAPE_SLIGHT_LEFT, true, LaneDirection.SHAPE_SLIGHT_RIGHT, false)
            )
            "FORK_RIGHT" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_FORK_RIGHT,
                iconResId = R.drawable.ic_car_turn_right,
                lanes = twoLanes(LaneDirection.SHAPE_SLIGHT_LEFT, false, LaneDirection.SHAPE_SLIGHT_RIGHT, true)
            )
            "RAMP_LEFT" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_OFF_RAMP_SLIGHT_LEFT,
                iconResId = R.drawable.ic_car_turn_left,
                lanes = twoLanes(LaneDirection.SHAPE_SLIGHT_LEFT, true, LaneDirection.SHAPE_STRAIGHT, false)
            )
            "RAMP_RIGHT" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_OFF_RAMP_SLIGHT_RIGHT,
                iconResId = R.drawable.ic_car_turn_right,
                lanes = twoLanes(LaneDirection.SHAPE_STRAIGHT, false, LaneDirection.SHAPE_SLIGHT_RIGHT, true)
            )
            "KEEP_LEFT" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_KEEP_LEFT,
                iconResId = R.drawable.ic_car_turn_left,
                lanes = twoLanes(LaneDirection.SHAPE_SLIGHT_LEFT, true, LaneDirection.SHAPE_STRAIGHT, false)
            )
            "KEEP_RIGHT" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_KEEP_RIGHT,
                iconResId = R.drawable.ic_car_turn_right,
                lanes = twoLanes(LaneDirection.SHAPE_STRAIGHT, false, LaneDirection.SHAPE_SLIGHT_RIGHT, true)
            )
            "ARRIVE" -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_DESTINATION,
                iconResId = R.drawable.ic_car_destination,
                lanes = emptyList()
            )
            else -> MappedCarManeuver(
                maneuverType = Maneuver.TYPE_STRAIGHT,
                iconResId = R.drawable.ic_car_turn_straight,
                lanes = singleLane(LaneDirection.SHAPE_STRAIGHT)
            )
        }
    }
}

object CarDistanceFormatter {
    fun toCarDistance(meters: Double): Distance {
        val safeM = meters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        return if (safeM >= 1000.0) {
            Distance.create(safeM / 1000.0, Distance.UNIT_KILOMETERS_P1)
        } else {
            Distance.create(safeM, Distance.UNIT_METERS)
        }
    }

    fun formatDurationShort(seconds: Long): String {
        if (seconds <= 0L) return "0 min"
        val totalMinutes = (seconds / 60L).coerceAtLeast(1L)
        val hours = totalMinutes / 60L
        val mins = totalMinutes % 60L
        return when {
            hours > 0L && mins > 0L -> "$hours h $mins min"
            hours > 0L -> "$hours h"
            else -> "$mins min"
        }
    }

    fun formatNotificationSummary(remainingMeters: Double, remainingSeconds: Long): String {
        val safeM = remainingMeters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val distStr = if (safeM >= 1000.0) {
            String.format(Locale.US, "%.1f km", safeM / 1000.0)
        } else {
            "${safeM.roundToInt()} m"
        }
        val etaMin = (remainingSeconds / 60L).coerceAtLeast(1L)
        return "$distStr • $etaMin min"
    }
}

/**
 * Equality key representing only template-visible fields so high-frequency GPS ticks
 * do not trigger unnecessary Car App template invalidations.
 */
data class CarTemplateSignature(
    val isNavigating: Boolean,
    val isSimulationMode: Boolean,
    val routeTitle: String,
    val nextInstructionText: String,
    val turnType: String,
    val currentRoad: String,
    val maneuverDistanceBucket: Int,
    val remainingDistanceBucket: Int,
    val remainingMinutes: Long,
    val languageCode: String,
    val isDarkMode: Boolean,
    val isRecalculating: Boolean = false,
    val nextStepInstructionText: String = "",
    val nextStepTurnType: String = "STRAIGHT",
    val isVoiceMuted: Boolean = false,
    val showOffRouteOptions: Boolean = false,
    val canSkipWaypoint: Boolean = false,
    val activeProfileCode: String = "MOTO_TWISTY",
    val nextWaypointName: String = ""
) {
    companion object {
        fun from(snapshot: CarNavSnapshot, isDarkMode: Boolean): CarTemplateSignature {
            val safeManeuverM = snapshot.distanceToNextManeuverMeters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val safeRemM = snapshot.effectiveRemainingDistanceMeters().takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val maneuverBucket = if (safeManeuverM >= 1000.0) {
                (safeManeuverM / 100.0).roundToInt() * 100
            } else {
                (safeManeuverM / 10.0).roundToInt() * 10
            }
            val remainingBucket = (safeRemM / 100.0).roundToInt() * 100
            val remMinutes = (snapshot.effectiveRemainingDurationSeconds().coerceAtLeast(0L) / 60L)
            return CarTemplateSignature(
                isNavigating = snapshot.isNavigating,
                isSimulationMode = snapshot.isSimulationMode,
                routeTitle = snapshot.routeTitle,
                nextInstructionText = snapshot.nextInstructionText,
                turnType = snapshot.turnType,
                currentRoad = snapshot.currentRoad,
                maneuverDistanceBucket = maneuverBucket,
                remainingDistanceBucket = remainingBucket,
                remainingMinutes = remMinutes,
                languageCode = snapshot.languageCode,
                isDarkMode = isDarkMode,
                isRecalculating = snapshot.isRecalculating,
                nextStepInstructionText = snapshot.nextStepInstructionText,
                nextStepTurnType = snapshot.nextStepTurnType,
                isVoiceMuted = snapshot.isVoiceMuted,
                showOffRouteOptions = snapshot.showOffRouteOptions,
                canSkipWaypoint = snapshot.canSkipWaypoint,
                activeProfileCode = snapshot.activeProfileCode,
                nextWaypointName = if (snapshot.hasIntermediateWaypoint) snapshot.nextWaypointName else ""
            )
        }
    }
}
