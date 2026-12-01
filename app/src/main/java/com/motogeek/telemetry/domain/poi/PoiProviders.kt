package com.motogeek.telemetry.domain.poi

import android.content.Context
import com.motogeek.telemetry.data.local.SavedWaypointEntity
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.service.DistanceUnit
import com.motogeek.telemetry.service.TelemetryPreferences
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

enum class PoiLayerSource {
    OSM_CORRIDOR,
    OSM_FREE_SEARCH,
    OFFLINE_MAPSFORGE_POI,
    OPENTRIPMAP_ODBL,
    FOURSQUARE_OSM,
    GOOGLE_PLACES_ISOLATED // NEVER plotted on OSM/MapLibre canvas (ToS Art. 15.2)
}

data class PoiReviewSnippet(
    val author: String,
    val rating: Double,
    val publishTimeIso: String,
    val relativePublishTime: String,
    val text: String
)

data class PoiResultItem(
    val id: String,
    val name: String,
    val category: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
    val source: PoiLayerSource,
    val detourDistanceMeters: Double? = null,
    val detourDurationSeconds: Long? = null,
    val rating: Double? = null,
    val userRatingCount: Int? = null,
    val latestReviewRelativeTime: String? = null,
    val latestReviewPublishTimeIso: String? = null,
    val reviews: List<PoiReviewSnippet> = emptyList(),
    val googleMapsUri: String? = null,
    val directionsUri: String? = null,
    val localName: String = name,
    val englishName: String? = null,
    val distanceMeters: Double? = null,
    val detourMeters: Double? = detourDistanceMeters,
    val openingHours: String? = null,
    val phone: String? = null,
    val website: String? = null,
    val cuisine: String? = null,
    val description: String? = null,
    val photoUrl: String? = null,
    val wikipediaTag: String? = null
) {
    val canPlotOnOsmMap: Boolean
        get() = source != PoiLayerSource.GOOGLE_PLACES_ISOLATED

    fun formattedBilingualName(): String = formatBilingualPair(localName, englishName, fallback = name)

    fun formattedDistance(
        distanceUnit: DistanceUnit = DistanceUnit.KM,
        includeDetour: Boolean = false
    ): String {
        val dist = distanceMeters?.takeIf { it.isFinite() && it >= 0.0 }
        val detour = (detourMeters ?: detourDistanceMeters)?.takeIf { it.isFinite() && it >= 0.0 }
        val baseText = when {
            dist != null -> formatMetersCompact(dist, distanceUnit)
            !includeDetour && detour != null -> formatMetersCompact(detour, distanceUnit)
            else -> ""
        }
        val detourText = if (includeDetour && detour != null && detour >= 10.0) {
            "+${formatMetersCompact(detour, distanceUnit)}"
        } else {
            ""
        }
        return when {
            baseText.isNotEmpty() && detourText.isNotEmpty() -> "$baseText ($detourText)"
            baseText.isNotEmpty() -> baseText
            detourText.isNotEmpty() -> detourText
            else -> ""
        }
    }

    companion object {
        private val BARE_LANG_PREFIXES = setOf(
            "en", "th", "sk", "cs", "de", "fr", "es", "it", "pl", "ru",
            "ja", "zh", "ko", "vi", "ar", "nl", "pt", "hu", "uk", "ro",
            "hr", "sl", "bg", "el", "tr", "id", "ms", "latin", "int"
        )

        fun formatBilingualPair(localName: String?, englishName: String?, fallback: String = ""): String {
            val en = englishName?.trim().orEmpty()
            var local = localName?.trim().orEmpty()
            if (en.isNotEmpty() && local.isNotEmpty()) {
                val lowerLocal = local.lowercase(Locale.US)
                if (lowerLocal in BARE_LANG_PREFIXES) {
                    local = ""
                } else {
                    val parenStart = local.indexOf(" (")
                    if (parenStart > 0 && local.endsWith(")")) {
                        val prefix = lowerLocal.substring(0, parenStart).trim()
                        val inner = local.substring(parenStart + 2, local.length - 1).trim()
                        if (prefix in BARE_LANG_PREFIXES && inner.equals(en, ignoreCase = true)) {
                            local = ""
                        }
                    }
                }
            }
            return when {
                local.isNotEmpty() && en.isNotEmpty() &&
                    !local.equals(en, ignoreCase = true) &&
                    !local.contains("($en)", ignoreCase = true) &&
                    !en.contains("($local)", ignoreCase = true) -> "$local ($en)"
                local.isNotEmpty() -> local
                en.isNotEmpty() -> en
                else -> fallback.trim()
            }
        }

        fun formatMetersCompact(meters: Double, distanceUnit: DistanceUnit = DistanceUnit.KM): String {
            val safe = meters.takeIf { it.isFinite() && it >= 0.0 } ?: return ""
            return if (distanceUnit == DistanceUnit.MI) {
                val miles = safe * 0.000621371
                if (miles < 0.2) {
                    "${(safe * 3.28084).toInt()} ft"
                } else {
                    String.format(Locale.US, "%.1f mi", miles)
                }
            } else {
                if (safe < 1000.0) {
                    "${safe.toInt()} m"
                } else {
                    String.format(Locale.US, "%.1f km", safe / 1000.0)
                }
            }
        }
    }
}

/**
 * Layer A — 100% legal & offline OSM / Saved Waypoint corridor search (never touches Google data).
 */
object OsmCorridorPoiFinder {
    fun filterCorridorPois(
        waypoints: List<SavedWaypointEntity>,
        remainingRoute: List<RoutePoint>,
        corridorMeters: Double = 500.0
    ): List<PoiResultItem> {
        if (waypoints.isEmpty() || remainingRoute.isEmpty()) return emptyList()
        val safeCorridor = corridorMeters.coerceIn(50.0, 10_000.0)
        return waypoints.mapNotNull { wp ->
            if (wp.isDeleted) return@mapNotNull null
            val (distM, _) = GeoUtils.minDistanceToPolylineMeters(wp.latitude, wp.longitude, remainingRoute)
            if (distM <= safeCorridor) {
                PoiResultItem(
                    id = wp.waypointId,
                    name = wp.name,
                    category = wp.category,
                    address = wp.note,
                    latitude = wp.latitude,
                    longitude = wp.longitude,
                    source = PoiLayerSource.OSM_CORRIDOR,
                    detourDistanceMeters = distM * 2.0
                )
            } else null
        }.sortedBy { it.detourDistanceMeters ?: Double.MAX_VALUE }
    }
}

/**
 * Layer A — OpenTripMap API (ODbL, legal to cache and render directly on MapLibre OSM map).
 */
class OpenTripMapPoiProvider(private val context: Context) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun searchAlongRoute(
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int = 5000,
        kinds: String = "view_points,natural,historic,architecture"
    ): Result<List<PoiResultItem>> = withContext(Dispatchers.IO) {
        val apiKey = TelemetryPreferences(context).openTripMapApiKey
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("OpenTripMap API key not configured in Settings"))
        }
        try {
            val realUrl = "https://api.opentripmap.com/0.1/en/places/radius?radius=$radiusMeters&lon=$centerLon&lat=$centerLat&kinds=$kinds&limit=25&apikey=$apiKey"
            val req = Request.Builder().url(realUrl).build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(IllegalStateException("OpenTripMap HTTP ${resp.code}"))
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val features = root["features"]?.jsonArray.orEmpty()
                val items = features.mapNotNull { el ->
                    val obj = el.jsonObject
                    val props = obj["properties"]?.jsonObject ?: return@mapNotNull null
                    val geom = obj["geometry"]?.jsonObject ?: return@mapNotNull null
                    val coords = geom["coordinates"]?.jsonArray ?: return@mapNotNull null
                    val lon = coords.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                    val lat = coords.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                    val name = props["name"]?.jsonPrimitive?.content.orEmpty().ifBlank { return@mapNotNull null }
                    val xid = props["xid"]?.jsonPrimitive?.content ?: "${lat}_$lon"
                    val dist = props["dist"]?.jsonPrimitive?.doubleOrNull
                    PoiResultItem(
                        id = xid,
                        name = name,
                        category = props["kinds"]?.jsonPrimitive?.content.orEmpty(),
                        address = "",
                        latitude = lat,
                        longitude = lon,
                        source = PoiLayerSource.OPENTRIPMAP_ODBL,
                        detourDistanceMeters = dist
                    )
                }
                Result.success(items)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

/**
 * Layer B (Variant 1) — Foursquare Places API (can be displayed on OSM map).
 */
class FoursquarePoiProvider(private val context: Context) {
    private val httpClient = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun searchNearby(
        lat: Double,
        lon: Double,
        query: String,
        radiusMeters: Int = 5000
    ): Result<List<PoiResultItem>> = withContext(Dispatchers.IO) {
        val apiKey = TelemetryPreferences(context).foursquareApiKey
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Foursquare API key not configured in Settings"))
        }
        try {
            val encodedQ = java.net.URLEncoder.encode(query, "UTF-8")
            val url = "https://api.foursquare.com/v3/places/search?ll=$lat,$lon&radius=$radiusMeters&query=$encodedQ&fields=fsq_id,name,location,geocodes,rating,stats,categories&limit=20"
            val req = Request.Builder()
                .url(url)
                .addHeader("Authorization", apiKey)
                .addHeader("Accept", "application/json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(IllegalStateException("Foursquare HTTP ${resp.code}"))
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val results = root["results"]?.jsonArray.orEmpty()
                val out = results.mapNotNull { el ->
                    val obj = el.jsonObject
                    val fsqId = obj["fsq_id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val name = obj["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val main = obj["geocodes"]?.jsonObject?.get("main")?.jsonObject ?: return@mapNotNull null
                    val pLat = main["latitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                    val pLon = main["longitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                    val addr = obj["location"]?.jsonObject?.get("formatted_address")?.jsonPrimitive?.content.orEmpty()
                    val rating = obj["rating"]?.jsonPrimitive?.doubleOrNull
                    val totalRatings = obj["stats"]?.jsonObject?.get("total_ratings")?.jsonPrimitive?.intOrNull
                    PoiResultItem(
                        id = fsqId,
                        name = name,
                        category = "POI",
                        address = addr,
                        latitude = pLat,
                        longitude = pLon,
                        source = PoiLayerSource.FOURSQUARE_OSM,
                        rating = rating?.let { it / 2.0 }, // FSQ is 0..10 -> normalize to 5 stars
                        userRatingCount = totalRatings
                    )
                }
                Result.success(out)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

/**
 * Layer B (Variant 2) — Google Places API (New) strictly isolated from OSM canvas.
 * - Uses searchAlongRouteParameters with forward-trimmed 20-50 km polyline (handles loop routes!)
 * - Computes exact detour distance & duration from routingSummaries
 * - Optimizes SKU cost via X-Goog-FieldMask (list vs Atmosphere Place Details on click)
 */
class GooglePlacesAlongRouteClient(private val context: Context) {
    private val httpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun searchAlongRoute(
        textQuery: String,
        originLat: Double,
        originLon: Double,
        remainingRoutePoints: List<RoutePoint>,
        baseRouteDistanceMeters: Double,
        baseRouteDurationSeconds: Long,
        includeAtmosphereRatings: Boolean = false
    ): Result<List<PoiResultItem>> = withContext(Dispatchers.IO) {
        val apiKey = TelemetryPreferences(context).googlePlacesApiKey
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Google Places API key not configured in Settings"))
        }
        try {
            val forwardSlice = PolylineCodec.trimPolylineForwardKm(remainingRoutePoints, originLat, originLon, 35.0)
            val encodedForward = PolylineCodec.encode(forwardSlice)
            val sliceDistMeters = polylineLengthMeters(forwardSlice)
            val effectiveBaseDist = if (sliceDistMeters > 0.0 && (baseRouteDistanceMeters <= 0.0 || sliceDistMeters < baseRouteDistanceMeters)) {
                sliceDistMeters
            } else {
                baseRouteDistanceMeters
            }
            val effectiveBaseDur = if (baseRouteDistanceMeters > 0.0 && baseRouteDurationSeconds > 0L && effectiveBaseDist < baseRouteDistanceMeters) {
                (baseRouteDurationSeconds * (effectiveBaseDist / baseRouteDistanceMeters)).toLong().coerceAtLeast(1L)
            } else {
                baseRouteDurationSeconds
            }
            val fieldMask = buildListFieldMask(includeAtmosphereRatings)
            val payload = """
                {
                  "textQuery": ${json.encodeToString(kotlinx.serialization.serializer<String>(), textQuery)},
                  "searchAlongRouteParameters": {
                    "polyline": { "encodedPolyline": ${json.encodeToString(kotlinx.serialization.serializer<String>(), encodedForward)} }
                  },
                  "routingParameters": {
                    "origin": { "latitude": $originLat, "longitude": $originLon }
                  }
                }
            """.trimIndent()

            val req = Request.Builder()
                .url("https://places.googleapis.com/v1/places:searchText")
                .addHeader("X-Goog-Api-Key", apiKey)
                .addHeader("X-Goog-FieldMask", fieldMask)
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("Google Places HTTP ${resp.code}"))
                }
                val body = resp.body?.string().orEmpty()
                Result.success(parseSearchTextResponse(body, effectiveBaseDist, effectiveBaseDur))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchPlaceDetailsAtmosphere(placeId: String): Result<PoiResultItem> = withContext(Dispatchers.IO) {
        val apiKey = TelemetryPreferences(context).googlePlacesApiKey
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Google Places API key not configured in Settings"))
        }
        try {
            val req = Request.Builder()
                .url("https://places.googleapis.com/v1/places/$placeId")
                .addHeader("X-Goog-Api-Key", apiKey)
                .addHeader("X-Goog-FieldMask", DETAILS_ATMOSPHERE_FIELD_MASK)
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("Place Details HTTP ${resp.code}"))
                }
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                Result.success(parseSinglePlace(obj, null, 0.0, 0L))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        const val LIST_BASIC_FIELD_MASK =
            "places.id,places.displayName,places.formattedAddress,places.location,places.googleMapsUri,routingSummaries"
        const val DETAILS_ATMOSPHERE_FIELD_MASK =
            "id,displayName,formattedAddress,location,googleMapsUri,rating,userRatingCount,reviews"

        fun buildListFieldMask(includeAtmosphere: Boolean): String =
            if (includeAtmosphere) {
                "$LIST_BASIC_FIELD_MASK,places.rating,places.userRatingCount,places.reviews"
            } else {
                LIST_BASIC_FIELD_MASK
            }

        fun polylineLengthMeters(points: List<RoutePoint>): Double {
            if (points.size < 2) return 0.0
            var total = 0.0
            for (i in 0 until points.size - 1) {
                total += GeoUtils.distanceMeters(
                    points[i].latitude, points[i].longitude,
                    points[i + 1].latitude, points[i + 1].longitude
                )
            }
            return total.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        }

        fun parseSearchTextResponse(
            rawJson: String,
            baseRouteDistanceMeters: Double,
            baseRouteDurationSeconds: Long
        ): List<PoiResultItem> {
            val parser = Json { ignoreUnknownKeys = true; isLenient = true }
            val root = parser.parseToJsonElement(rawJson).jsonObject
            val places = root["places"]?.jsonArray.orEmpty()
            val summaries = root["routingSummaries"]?.jsonArray.orEmpty()
            return places.mapIndexed { idx, el ->
                val summaryObj = summaries.getOrNull(idx)?.jsonObject
                parseSinglePlace(el.jsonObject, summaryObj, baseRouteDistanceMeters, baseRouteDurationSeconds)
            }
        }

        private fun parseSinglePlace(
            placeObj: kotlinx.serialization.json.JsonObject,
            routingSummaryObj: kotlinx.serialization.json.JsonObject?,
            baseRouteDistanceMeters: Double,
            baseRouteDurationSeconds: Long
        ): PoiResultItem {
            val id = placeObj["id"]?.jsonPrimitive?.content.orEmpty()
            val name = placeObj["displayName"]?.jsonObject?.get("text")?.jsonPrimitive?.content.orEmpty()
            val addr = placeObj["formattedAddress"]?.jsonPrimitive?.content.orEmpty()
            val loc = placeObj["location"]?.jsonObject
            val lat = loc?.get("latitude")?.jsonPrimitive?.doubleOrNull ?: 0.0
            val lon = loc?.get("longitude")?.jsonPrimitive?.doubleOrNull ?: 0.0
            val rating = placeObj["rating"]?.jsonPrimitive?.doubleOrNull
            val count = placeObj["userRatingCount"]?.jsonPrimitive?.intOrNull
            val mapsUri = placeObj["googleMapsUri"]?.jsonPrimitive?.content
            val directionsUri = routingSummaryObj?.get("directionsUri")?.jsonPrimitive?.content

            val reviews = placeObj["reviews"]?.jsonArray.orEmpty().map { revEl ->
                val rev = revEl.jsonObject
                PoiReviewSnippet(
                    author = rev["authorAttribution"]?.jsonObject?.get("displayName")?.jsonPrimitive?.content.orEmpty(),
                    rating = rev["rating"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    publishTimeIso = rev["publishTime"]?.jsonPrimitive?.content.orEmpty(),
                    relativePublishTime = rev["relativePublishTimeDescription"]?.jsonPrimitive?.content.orEmpty(),
                    text = rev["text"]?.jsonObject?.get("text")?.jsonPrimitive?.content.orEmpty()
                )
            }.sortedByDescending { it.publishTimeIso }

            // Calculate exact detour from routingSummaries legs (Leg 1: origin->POI, Leg 2: POI->dest)
            var detourDistM: Double? = null
            var detourDurS: Long? = null
            val legs = routingSummaryObj?.get("legs")?.jsonArray
            if (!legs.isNullOrEmpty()) {
                val sumDist = legs.sumOf { it.jsonObject["distanceMeters"]?.jsonPrimitive?.doubleOrNull ?: 0.0 }
                val sumDur = legs.sumOf {
                    it.jsonObject["duration"]?.jsonPrimitive?.content?.removeSuffix("s")?.toDoubleOrNull()?.toLong() ?: 0L
                }
                if (sumDist > 0.0 && baseRouteDistanceMeters > 0.0) {
                    detourDistM = (sumDist - baseRouteDistanceMeters).coerceAtLeast(0.0)
                } else if (sumDist > 0.0) {
                    detourDistM = sumDist
                }
                if (sumDur > 0L && baseRouteDurationSeconds > 0L) {
                    detourDurS = (sumDur - baseRouteDurationSeconds).coerceAtLeast(0L)
                } else if (sumDur > 0L) {
                    detourDurS = sumDur
                }
            }

            val latest = reviews.firstOrNull()
            return PoiResultItem(
                id = id,
                name = name,
                category = "Google Place",
                address = addr,
                latitude = lat,
                longitude = lon,
                source = PoiLayerSource.GOOGLE_PLACES_ISOLATED,
                detourDistanceMeters = detourDistM,
                detourDurationSeconds = detourDurS,
                rating = rating,
                userRatingCount = count,
                latestReviewRelativeTime = latest?.relativePublishTime,
                latestReviewPublishTimeIso = latest?.publishTimeIso,
                reviews = reviews,
                googleMapsUri = mapsUri,
                directionsUri = directionsUri
            )
        }
    }
}
