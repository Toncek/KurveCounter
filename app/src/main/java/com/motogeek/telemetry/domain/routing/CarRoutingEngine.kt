package com.motogeek.telemetry.domain.routing

import android.content.Context
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Extension hook for offline memory-mapped car routing graphs (e.g. GraphHopper MMAP or OSRM MLD).
 */
fun interface OfflineCarMmapHook {
    suspend fun computeOfflineCarRoute(
        graphDir: File,
        waypoints: List<RouteWaypoint>,
        profile: RoutingProfile,
        routeName: String
    ): Result<ComputedRoute>
}

/**
 * Dedicated Car Routing Engine.
 * Strictly avoids BRouter's experimental car-test profile (which ignores turn restrictions).
 * Priority order:
 * 1. Local offline GraphHopper/OSRM MMAP directory (when provisioned at filesDir/graphhopper/<region>)
 * 2. Online Google Routes API v2 (when API key configured in Settings)
 * 3. Online OSRM Car Driving API (turn-restriction-aware OSM car graph)
 */
class CarRoutingEngine(
    private val context: Context,
    private val offlineMmapHook: OfflineCarMmapHook? = registeredOfflineMmapHook
) {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun graphHopperMmapDir(): File = File(context.filesDir, "graphhopper").apply { mkdirs() }

    fun findOfflineGraphDirectory(): File? {
        val dir = graphHopperMmapDir()
        return dir.listFiles()?.firstOrNull {
            it.isDirectory && (File(it, "nodes").exists() || File(it, "properties").exists() || File(it, "edges").exists())
        }
    }

    fun hasOfflineGraphHopperGraph(): Boolean = findOfflineGraphDirectory() != null

    suspend fun computeRoute(
        waypoints: List<RouteWaypoint>,
        profile: RoutingProfile = RoutingProfile.CAR_FASTEST,
        routeName: String = "Car Route"
    ): Result<ComputedRoute> {
        val alts = computeRouteAlternatives(waypoints, profile, routeName)
        return alts.mapCatching { list ->
            list.firstOrNull() ?: throw IllegalStateException("No car route found")
        }
    }

    suspend fun computeRouteAlternatives(
        waypoints: List<RouteWaypoint>,
        profile: RoutingProfile = RoutingProfile.CAR_FASTEST,
        routeName: String = "Car Route"
    ): Result<List<ComputedRoute>> = withContext(Dispatchers.IO) {
        if (waypoints.size < 2) {
            return@withContext Result.failure(IllegalArgumentException("At least 2 waypoints required"))
        }

        // 1. Offline MMAP car graph hook (GraphHopper / OSRM compatible)
        val offlineDir = findOfflineGraphDirectory()
        val hook = offlineMmapHook ?: registeredOfflineMmapHook
        if (offlineDir != null && hook != null) {
            val offlineRes = hook.computeOfflineCarRoute(offlineDir, waypoints, profile, routeName)
            if (offlineRes.isSuccess) return@withContext Result.success(listOf(offlineRes.getOrThrow()))
        }

        if (!NetworkPolicyGuard.checkOnlineAllowed(context)) {
            val lang = AppLang.fromCode(TelemetryPreferences(context).appLanguageCode)
            val msg = when (lang) {
                AppLang.SK -> "Plný offline režim: online automobilové navigovanie je vypnuté"
                AppLang.TH -> "โหมดออฟไลน์เต็มรูปแบบ: ปิดการใช้งานคำนวณเส้นทางรถยนต์ออนไลน์"
                AppLang.EN -> "Full Offline Mode: online car routing disabled"
            }
            return@withContext Result.failure(
                IllegalStateException(msg)
            )
        }

        // 2. Google Routes API v2 if API key is configured (requests alternative routes too)
        val apiKey = TelemetryPreferences(context).googlePlacesApiKey
        if (apiKey.isNotBlank()) {
            val googleRes = computeViaGoogleRoutesApi(waypoints, profile, apiKey, routeName)
            if (googleRes.isSuccess) return@withContext googleRes
        }

        // 3. OSRM car driving engine (full turn restrictions, motorway, unpaved classes & alternatives=3)
        val osrmRes = computeViaOsrmDriving(waypoints, profile, routeName)
        if (osrmRes.isSuccess) return@withContext osrmRes

        val lang = AppLang.fromCode(TelemetryPreferences(context).appLanguageCode)
        val unavailableMsg = when (lang) {
            AppLang.SK -> "Automobilové navigovanie je offline nedostupné bez GraphHopper MMAP grafu alebo internetu"
            AppLang.TH -> "ไม่สามารถคำนวณเส้นทางรถยนต์แบบออฟไลน์ได้หากไม่มีแผนที่ GraphHopper MMAP หรืออินเทอร์เน็ต"
            AppLang.EN -> "Car routing unavailable offline without GraphHopper MMAP graph or internet connection"
        }
        Result.failure(
            osrmRes.exceptionOrNull()
                ?: IllegalStateException(unavailableMsg)
        )
    }

    /**
     * Zero-API-key OSRM fallback so any destination/city worldwide can still be routed
     * even if local BRouter .rd5 download fails or a remote region has no offline tile.
     */
    suspend fun computeZeroKeyOsrmFallback(
        waypoints: List<RouteWaypoint>,
        profile: RoutingProfile,
        routeName: String
    ): Result<ComputedRoute> = withContext(Dispatchers.IO) {
        if (waypoints.size < 2) {
            return@withContext Result.failure(IllegalArgumentException("At least 2 waypoints required"))
        }
        if (!NetworkPolicyGuard.checkOnlineAllowed(context)) {
            val lang = AppLang.fromCode(TelemetryPreferences(context).appLanguageCode)
            val msg = when (lang) {
                AppLang.SK -> "Plný offline režim: online automobilové navigovanie je vypnuté"
                AppLang.TH -> "โหมดออฟไลน์เต็มรูปแบบ: ปิดการใช้งานคำนวณเส้นทางรถยนต์ออนไลน์"
                AppLang.EN -> "Full Offline Mode: online car routing disabled"
            }
            return@withContext Result.failure(
                IllegalStateException(msg)
            )
        }
        computeViaOsrmDriving(waypoints, profile, routeName).mapCatching { list ->
            list.firstOrNull() ?: throw IllegalStateException("No OSRM route found")
        }
    }

    suspend fun computeZeroKeyOsrmAlternatives(
        waypoints: List<RouteWaypoint>,
        profile: RoutingProfile,
        routeName: String
    ): Result<List<ComputedRoute>> = withContext(Dispatchers.IO) {
        if (waypoints.size < 2) {
            return@withContext Result.failure(IllegalArgumentException("At least 2 waypoints required"))
        }
        if (!NetworkPolicyGuard.checkOnlineAllowed(context)) {
            val lang = AppLang.fromCode(TelemetryPreferences(context).appLanguageCode)
            val msg = when (lang) {
                AppLang.SK -> "Plný offline režim: online automobilové navigovanie je vypnuté"
                AppLang.TH -> "โหมดออฟไลน์เต็มรูปแบบ: ปิดการใช้งานคำนวณเส้นทางรถยนต์ออนไลน์"
                AppLang.EN -> "Full Offline Mode: online car routing disabled"
            }
            return@withContext Result.failure(
                IllegalStateException(msg)
            )
        }
        computeViaOsrmDriving(waypoints, profile, routeName)
    }

    private fun computeViaGoogleRoutesApi(
        waypoints: List<RouteWaypoint>,
        profile: RoutingProfile,
        apiKey: String,
        routeName: String
    ): Result<List<ComputedRoute>> {
        return try {
            val origin = waypoints.first()
            val dest = waypoints.last()
            val intermediates = waypoints.drop(1).dropLast(1)
            val avoidTolls = profile == RoutingProfile.CAR_SHORTEST
            val intermediatesJson = intermediates.joinToString(",") { wp ->
                """{"location":{"latLng":{"latitude":${wp.latitude},"longitude":${wp.longitude}}}}"""
            }
            val payload = """
                {
                  "origin":{"location":{"latLng":{"latitude":${origin.latitude},"longitude":${origin.longitude}}}},
                  "destination":{"location":{"latLng":{"latitude":${dest.latitude},"longitude":${dest.longitude}}}},
                  ${if (intermediates.isNotEmpty()) "\"intermediates\":[$intermediatesJson]," else ""}
                  "travelMode":"DRIVE",
                  "routingPreference":"TRAFFIC_AWARE",
                  "computeAlternativeRoutes":true,
                  "routeModifiers":{"avoidTolls":$avoidTolls}
                }
            """.trimIndent()
            val req = Request.Builder()
                .url("https://routes.googleapis.com/directions/v2:computeRoutes")
                .addHeader("X-Goog-Api-Key", apiKey)
                .addHeader("X-Goog-FieldMask", "routes.duration,routes.distanceMeters,routes.polyline.encodedPolyline,routes.description")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return Result.failure(IllegalStateException("Google Routes HTTP ${resp.code}"))
                }
                val body = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(body).jsonObject
                val routesArr = root["routes"]?.jsonArray.orEmpty()
                if (routesArr.isEmpty()) return Result.failure(IllegalStateException("No routes returned"))
                val parsed = routesArr.mapIndexedNotNull { idx, el ->
                    val route = el.jsonObject
                    val distM = route["distanceMeters"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                    val durRaw = route["duration"]?.jsonPrimitive?.content ?: "0s"
                    val durSec = durRaw.removeSuffix("s").toLongOrNull() ?: 0L
                    val encoded = route["polyline"]?.jsonObject?.get("encodedPolyline")?.jsonPrimitive?.content.orEmpty()
                    val desc = route["description"]?.jsonPrimitive?.content.orEmpty()
                    val pts = PolylineCodec.decode(encoded)
                    if (pts.isEmpty()) return@mapIndexedNotNull null
                    val (segs, breakdown) = RouteTerrainClassifier.buildFallbackSegments(pts, profile)
                    val langCode = TelemetryPreferences(context).appLanguageCode
                    val labelEn = desc.ifBlank { if (idx == 0) profile.labelEn else "Alternative ${idx + 1}" }
                    val labelSk = desc.ifBlank { if (idx == 0) profile.labelSk else "Alternatíva ${idx + 1}" }
                    val labelTh = desc.ifBlank { if (idx == 0) profile.labelTh else "ทางเลือก ${idx + 1}" }
                    ComputedRoute(
                        routeId = UUID.randomUUID().toString(),
                        name = routeName,
                        profileCode = profile.code,
                        waypoints = waypoints,
                        points = pts,
                        instructions = BrouterRoutingEngine.buildGeometryInstructions(pts, langCode),
                        distanceMeters = distM,
                        durationSeconds = durSec.coerceAtLeast(1L),
                        elevationGainMeters = 0.0,
                        encodedPolyline = encoded,
                        terrainSegments = segs,
                        terrainBreakdown = breakdown,
                        optionLabelEn = labelEn,
                        optionLabelSk = labelSk,
                        optionLabelTh = labelTh
                    )
                }
                if (parsed.isEmpty()) Result.failure(IllegalStateException("Empty polyline from Google Routes"))
                else Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun computeViaOsrmDriving(
        waypoints: List<RouteWaypoint>,
        profile: RoutingProfile,
        routeName: String
    ): Result<List<ComputedRoute>> {
        return try {
            val coords = waypoints.joinToString(";") { wp ->
                String.format(Locale.US, "%.6f,%.6f", wp.longitude, wp.latitude)
            }
            val url = "https://router.project-osrm.org/route/v1/driving/$coords?overview=full&geometries=polyline&steps=true&alternatives=3"
            val req = Request.Builder().url(url).header("User-Agent", "KurveCounter-Android/1.0").build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return Result.failure(IllegalStateException("Car routing HTTP ${resp.code}"))
                }
                val body = resp.body?.string().orEmpty()
                val langCode = TelemetryPreferences(context).appLanguageCode
                val parsed = parseOsrmRoutesJson(body, waypoints, profile, routeName, langCode)
                if (parsed.isEmpty()) Result.failure(IllegalStateException("No car route found"))
                else Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun mapOsrmTurnType(type: String, modifier: String): String {
        if (type.equals("arrive", ignoreCase = true)) return "ARRIVE"
        if (type.equals("depart", ignoreCase = true)) return "DEPART"
        if (type.contains("roundabout", ignoreCase = true)) return "ROUNDABOUT"
        return when {
            modifier.contains("sharp left", ignoreCase = true) -> "SHARP_LEFT"
            modifier.contains("left", ignoreCase = true) -> "LEFT"
            modifier.contains("sharp right", ignoreCase = true) -> "SHARP_RIGHT"
            modifier.contains("right", ignoreCase = true) -> "RIGHT"
            else -> "STRAIGHT"
        }
    }

    companion object {
        @Volatile
        var registeredOfflineMmapHook: OfflineCarMmapHook? = null

        private val staticJson = Json { ignoreUnknownKeys = true; isLenient = true }

        fun parseOsrmRoutesJson(
            rawJson: String,
            waypoints: List<RouteWaypoint>,
            profile: RoutingProfile,
            routeName: String,
            langCode: String = "en"
        ): List<ComputedRoute> {
            val lang = AppLang.fromCode(langCode)
            val root = runCatching { staticJson.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
            val routesArr = root["routes"]?.jsonArray.orEmpty()
            return routesArr.mapIndexedNotNull { routeIdx, el ->
                val routeObj = el.jsonObject
                val encoded = routeObj["geometry"]?.jsonPrimitive?.content.orEmpty()
                val distM = routeObj["distance"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                val durSec = routeObj["duration"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: 0L
                val pts = PolylineCodec.decode(encoded)
                if (pts.size < 2) return@mapIndexedNotNull null

                val instructions = mutableListOf<RouteInstruction>()
                val stepTerrains = mutableListOf<Pair<Double, RouteTerrainType>>()
                var accDist = 0.0
                val legs = routeObj["legs"]?.jsonArray.orEmpty()
                for (legEl in legs) {
                    val steps = legEl.jsonObject["steps"]?.jsonArray.orEmpty()
                    for (stepEl in steps) {
                        val step = stepEl.jsonObject
                        val stepDist = step["distance"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                        val stepDur = step["duration"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                        val name = step["name"]?.jsonPrimitive?.content.orEmpty()
                        val ref = step["ref"]?.jsonPrimitive?.content.orEmpty()
                        val maneuver = step["maneuver"]?.jsonObject
                        val loc = maneuver?.get("location")?.jsonArray
                        val lon = loc?.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: pts.first().longitude
                        val lat = loc?.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: pts.first().latitude
                        val mType = maneuver?.get("type")?.jsonPrimitive?.content.orEmpty()
                        val modifier = maneuver?.get("modifier")?.jsonPrimitive?.content.orEmpty()
                        val turnType = mapOsrmTurnTypeStatic(mType, modifier)
                        val text = RouteInstructionLocalization.formatOsrmInstruction(
                            maneuverType = mType,
                            modifier = modifier,
                            roadName = name,
                            turnType = turnType,
                            lang = lang
                        )

                        val classes = step["intersections"]?.jsonArray.orEmpty().flatMap { interEl ->
                            interEl.jsonObject["classes"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.content.lowercase() }
                        }.toSet()
                        val speedKmh = if (stepDur > 1.0) (stepDist / stepDur) * 3.6 else 50.0
                        val terrain = classifyOsrmStepTerrain(classes, ref, name, speedKmh, profile)
                        if (stepDist > 0.0) {
                            stepTerrains.add(stepDist to terrain)
                        }

                        instructions.add(
                            RouteInstruction(
                                index = instructions.size,
                                latitude = lat,
                                longitude = lon,
                                text = text,
                                turnType = turnType,
                                distanceFromStartMeters = accDist,
                                distanceToNextMeters = stepDist,
                                roadName = name
                            )
                        )
                        accDist += stepDist
                    }
                }

                val (terrainSegs, terrainBreakdown) = mapStepTerrainsToSegments(pts, stepTerrains, profile)
                val labelEn = when (routeIdx) {
                    0 -> if (profile == RoutingProfile.CAR_SHORTEST) "No Tolls / Scenic" else "Fastest Route"
                    1 -> "Alternative Route"
                    else -> "Option ${routeIdx + 1}"
                }
                val labelSk = when (routeIdx) {
                    0 -> if (profile == RoutingProfile.CAR_SHORTEST) "Bez poplatkov" else "Najrýchlejšia"
                    1 -> "Alternatívna trasa"
                    else -> "Možnosť ${routeIdx + 1}"
                }
                val labelTh = when (routeIdx) {
                    0 -> if (profile == RoutingProfile.CAR_SHORTEST) "เลี่ยงค่าผ่านทาง / ชมวิว" else "เส้นทางเร็วที่สุด"
                    1 -> "เส้นทางทางเลือก"
                    else -> "ทางเลือก ${routeIdx + 1}"
                }
                ComputedRoute(
                    routeId = UUID.randomUUID().toString(),
                    name = routeName,
                    profileCode = profile.code,
                    waypoints = waypoints,
                    points = pts,
                    instructions = if (instructions.isNotEmpty()) instructions else BrouterRoutingEngine.buildGeometryInstructions(pts, langCode),
                    distanceMeters = distM,
                    durationSeconds = durSec.coerceAtLeast(1L),
                    elevationGainMeters = 0.0,
                    encodedPolyline = encoded,
                    terrainSegments = terrainSegs,
                    terrainBreakdown = terrainBreakdown,
                    optionLabelEn = labelEn,
                    optionLabelSk = labelSk,
                    optionLabelTh = labelTh
                )
            }
        }

        private fun mapOsrmTurnTypeStatic(type: String, modifier: String): String {
            if (type.equals("arrive", ignoreCase = true)) return "ARRIVE"
            if (type.equals("depart", ignoreCase = true)) return "DEPART"
            if (type.contains("roundabout", ignoreCase = true) || type.contains("rotary", ignoreCase = true)) return "ROUNDABOUT"
            if (modifier.contains("uturn", ignoreCase = true) || type.contains("uturn", ignoreCase = true)) return "U_TURN"
            return when {
                modifier.contains("sharp left", ignoreCase = true) -> "SHARP_LEFT"
                modifier.contains("left", ignoreCase = true) -> "LEFT"
                modifier.contains("sharp right", ignoreCase = true) -> "SHARP_RIGHT"
                modifier.contains("right", ignoreCase = true) -> "RIGHT"
                else -> "STRAIGHT"
            }
        }

        fun classifyOsrmStepTerrain(
            intersectionClasses: Set<String>,
            roadRef: String,
            roadName: String,
            speedKmh: Double,
            profile: RoutingProfile
        ): RouteTerrainType {
            if ("unpaved" in intersectionClasses) {
                return if (profile == RoutingProfile.OFFROAD_ENDURO && speedKmh < 20.0) {
                    RouteTerrainType.ENDURO
                } else {
                    RouteTerrainType.UNPAVED
                }
            }
            val nameLower = roadName.lowercase()
            if (nameLower.contains("gravel") || nameLower.contains("šotolin") || nameLower.contains("track")) {
                return RouteTerrainType.UNPAVED
            }
            if ("motorway" in intersectionClasses || "toll" in intersectionClasses) {
                return RouteTerrainType.ROAD
            }
            val refUpper = roadRef.uppercase()
            if (speedKmh >= 72.0 || Regex("""^(D|R|A|E|M|I/)\d+""").containsMatchIn(refUpper)) {
                return RouteTerrainType.ROAD
            }
            return RouteTerrainType.PAVED
        }

        private fun mapStepTerrainsToSegments(
            points: List<RoutePoint>,
            stepTerrains: List<Pair<Double, RouteTerrainType>>,
            profile: RoutingProfile
        ): Pair<List<RouteTerrainSegment>, TerrainBreakdown> {
            if (points.size < 2 || stepTerrains.isEmpty()) {
                return RouteTerrainClassifier.buildFallbackSegments(points, profile)
            }
            val cumDist = RouteTerrainClassifier.buildCumulativeDistances(points)
            val totalPoly = cumDist.lastOrNull() ?: 0.0
            val totalStep = stepTerrains.sumOf { it.first }
            if (totalPoly <= 1.0 || totalStep <= 1.0) {
                return RouteTerrainClassifier.buildFallbackSegments(points, profile)
            }
            val scale = totalPoly / totalStep
            val raw = mutableListOf<RouteTerrainSegment>()
            var cursor = 0
            var accDist = 0.0
            for ((stepDist, terrain) in stepTerrains) {
                accDist += stepDist * scale
                var endIdx = cursor + 1
                while (endIdx < points.lastIndex && cumDist[endIdx] < accDist) {
                    endIdx++
                }
                endIdx = endIdx.coerceIn(cursor, points.lastIndex)
                if (endIdx > cursor) {
                    raw.add(RouteTerrainSegment(cursor, endIdx, terrain, stepDist))
                    cursor = endIdx
                }
            }
            if (cursor < points.lastIndex) {
                val tail = raw.lastOrNull()?.terrain ?: RouteTerrainClassifier.defaultTerrainForProfile(profile)
                raw.add(RouteTerrainSegment(cursor, points.lastIndex, tail, (totalPoly - cumDist[cursor]).coerceAtLeast(0.0)))
            }
            val merged = RouteTerrainClassifier.mergeAdjacentSegments(raw)
            return if (merged.isNotEmpty()) {
                merged to RouteTerrainClassifier.summarizeBreakdown(merged)
            } else {
                RouteTerrainClassifier.buildFallbackSegments(points, profile)
            }
        }
    }
}
