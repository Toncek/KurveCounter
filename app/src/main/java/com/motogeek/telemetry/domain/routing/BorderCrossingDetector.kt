package com.motogeek.telemetry.domain.routing

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

@Serializable
data class CountryMatch(
    val code: String,
    val name: String
)

@Serializable
data class BorderCrossingPoint(
    val latitude: Double,
    val longitude: Double,
    val fromCountryCode: String,
    val fromCountryName: String,
    val toCountryCode: String,
    val toCountryName: String,
    val distanceFromStartMeters: Double
)

@Serializable
data class BorderCrossingAnalysis(
    val crossesBorder: Boolean = false,
    val countriesVisited: List<CountryMatch> = emptyList(),
    val crossings: List<BorderCrossingPoint> = emptyList(),
    val endpointsInDifferentCountries: Boolean = false,
    val originCountry: CountryMatch? = null,
    val destinationCountry: CountryMatch? = null
) {
    fun formattedCountryChain(): String =
        countriesVisited.joinToString(" → ") { it.code }

    fun foreignExcursionCenters(
        allowedCountryCodes: Set<String>,
        routePoints: List<RoutePoint>,
        protectedWaypoints: List<RouteWaypoint>
    ): List<NogoZone> {
        if (allowedCountryCodes.isEmpty() || routePoints.size < 2 || crossings.isEmpty()) {
            return emptyList()
        }

        val cumDist = RouteTerrainClassifier.buildCumulativeDistances(routePoints)
        val totalDist = cumDist.lastOrNull() ?: 0.0
        if (totalDist <= 0.0) return emptyList()

        val intervals = mutableListOf<Pair<Double, Double>>()
        var inForeign = originCountry?.code?.let { it !in allowedCountryCodes } ?: false
        var segStartDist = 0.0

        for (crossing in crossings) {
            val toAllowed = crossing.toCountryCode in allowedCountryCodes
            if (!inForeign && !toAllowed) {
                inForeign = true
                segStartDist = crossing.distanceFromStartMeters
            } else if (inForeign && toAllowed) {
                intervals.add(segStartDist to crossing.distanceFromStartMeters)
                inForeign = false
            }
        }
        if (inForeign) {
            intervals.add(segStartDist to totalDist)
        }
        if (intervals.isEmpty()) return emptyList()

        val zones = mutableListOf<NogoZone>()
        for ((rawStartD, rawEndD) in intervals) {
            val startD = rawStartD.coerceIn(0.0, totalDist)
            val endD = rawEndD.coerceIn(startD, totalDist)
            val midD = (startD + endD) * 0.5
            val center = pointAtDistance(routePoints, cumDist, midD)

            var maxDistFromCenter = (endD - startD) * 0.35
            for (i in routePoints.indices) {
                val d = cumDist[i]
                if (d in startD..endD) {
                    val distToCenter = GeoUtils.distanceMeters(
                        center.latitude, center.longitude,
                        routePoints[i].latitude, routePoints[i].longitude
                    )
                    if (distToCenter > maxDistFromCenter) {
                        maxDistFromCenter = distToCenter
                    }
                }
            }

            var allowedRadius = maxDistFromCenter.coerceIn(1_000.0, 45_000.0)
            for (wp in protectedWaypoints) {
                if (!wp.latitude.isFinite() || !wp.longitude.isFinite()) continue
                val distToWp = GeoUtils.distanceMeters(
                    center.latitude, center.longitude,
                    wp.latitude, wp.longitude
                )
                allowedRadius = minOf(allowedRadius, distToWp - PROTECTED_WAYPOINT_CLEARANCE_METERS)
            }

            if (allowedRadius >= MIN_NOGO_RADIUS_METERS) {
                zones.add(
                    NogoZone(
                        latitude = center.latitude,
                        longitude = center.longitude,
                        radiusMeters = allowedRadius
                    )
                )
            }
        }
        return zones
    }

    companion object {
        private const val PROTECTED_WAYPOINT_CLEARANCE_METERS = 500.0
        private const val MIN_NOGO_RADIUS_METERS = 150.0

        private fun pointAtDistance(
            points: List<RoutePoint>,
            cumDist: DoubleArray,
            targetDist: Double
        ): RoutePoint {
            if (points.size == 1) return points.first()
            val total = cumDist.lastOrNull() ?: 0.0
            if (total <= 0.0 || targetDist <= 0.0) return points.first()
            if (targetDist >= total) return points.last()
            for (i in 1 until points.size) {
                if (cumDist[i] >= targetDist) {
                    val segLen = cumDist[i] - cumDist[i - 1]
                    val frac = if (segLen > 1e-6) (targetDist - cumDist[i - 1]) / segLen else 0.0
                    return GeoUtils.interpolatePoint(points[i - 1], points[i], frac)
                }
            }
            return points.last()
        }
    }
}

class BorderCrossingDetector private constructor(
    private val appContext: Context?,
    private val preloadedCountries: List<CountryPolygon>?
) {
    constructor(context: Context) : this(context.applicationContext, null)

    @Serializable
    private data class CompactCountryJson(
        val c: String,
        val n: String,
        val b: List<Double>,
        val p: List<List<List<Double>>>
    )

    private data class CountryPolygon(
        val code: String,
        val name: String,
        val minLat: Double,
        val maxLat: Double,
        val minLon: Double,
        val maxLon: Double,
        val polygons: List<List<DoubleArray>>
    )

    private fun countries(): List<CountryPolygon> {
        preloadedCountries?.let { return it }
        cachedAssetCountries?.let { return it }
        synchronized(cacheLock) {
            cachedAssetCountries?.let { return it }
            val ctx = appContext ?: return emptyList()
            val loaded = runCatching {
                ctx.assets.open(ASSET_FILE).use { raw ->
                    GZIPInputStream(raw).use { gzip ->
                        parseCountriesFromStream(gzip)
                    }
                }
            }.getOrElse { emptyList() }
            if (loaded.isNotEmpty()) {
                cachedAssetCountries = loaded
            }
            return loaded
        }
    }

    fun detectCountry(lat: Double, lon: Double): CountryMatch? {
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
            return null
        }
        val list = countries()
        for (country in list) {
            if (lat < country.minLat || lat > country.maxLat || lon < country.minLon || lon > country.maxLon) {
                continue
            }
            for (rings in country.polygons) {
                if (rings.isEmpty()) continue
                if (!pointInRing(lat, lon, rings[0])) continue
                var inHole = false
                for (h in 1 until rings.size) {
                    if (pointInRing(lat, lon, rings[h])) {
                        inHole = true
                        break
                    }
                }
                if (!inHole) {
                    return CountryMatch(code = country.code, name = country.name)
                }
            }
        }
        return null
    }

    fun analyzeRoute(
        points: List<RoutePoint>,
        waypoints: List<RouteWaypoint> = emptyList()
    ): BorderCrossingAnalysis {
        val effectivePoints = if (points.isNotEmpty()) {
            points
        } else {
            waypoints.map { RoutePoint(it.latitude, it.longitude) }
        }
        if (effectivePoints.isEmpty()) {
            return BorderCrossingAnalysis()
        }
        if (effectivePoints.size == 1) {
            val onlyMatch = detectCountry(effectivePoints[0].latitude, effectivePoints[0].longitude)
            return BorderCrossingAnalysis(
                crossesBorder = false,
                countriesVisited = listOfNotNull(onlyMatch),
                crossings = emptyList(),
                endpointsInDifferentCountries = false,
                originCountry = onlyMatch,
                destinationCountry = onlyMatch
            )
        }

        val samples = buildSamples(effectivePoints)
        val visitedChain = mutableListOf<CountryMatch>()
        val crossings = mutableListOf<BorderCrossingPoint>()

        var prevMatch: CountryMatch? = null
        var prevPt: RoutePoint? = null
        var prevDist = 0.0

        for ((pt, dist) in samples) {
            val match = detectCountry(pt.latitude, pt.longitude) ?: continue
            if (visitedChain.lastOrNull()?.code != match.code) {
                visitedChain.add(match)
            }
            if (prevMatch != null && prevMatch.code != match.code && prevPt != null) {
                val (crossPt, crossDist) = refineCrossingPoint(
                    prevPt = prevPt,
                    prevDist = prevDist,
                    currPt = pt,
                    currDist = dist,
                    fromCode = prevMatch.code
                )
                crossings.add(
                    BorderCrossingPoint(
                        latitude = crossPt.latitude,
                        longitude = crossPt.longitude,
                        fromCountryCode = prevMatch.code,
                        fromCountryName = prevMatch.name,
                        toCountryCode = match.code,
                        toCountryName = match.name,
                        distanceFromStartMeters = crossDist
                    )
                )
            }
            prevMatch = match
            prevPt = pt
            prevDist = dist
        }

        val originCountry = detectCountry(effectivePoints.first().latitude, effectivePoints.first().longitude)
            ?: waypoints.firstOrNull()?.let { detectCountry(it.latitude, it.longitude) }
            ?: visitedChain.firstOrNull()
        val destinationCountry = detectCountry(effectivePoints.last().latitude, effectivePoints.last().longitude)
            ?: waypoints.lastOrNull()?.let { detectCountry(it.latitude, it.longitude) }
            ?: visitedChain.lastOrNull()

        val endpointsInDifferentCountries =
            originCountry != null && destinationCountry != null && originCountry.code != destinationCountry.code

        val crossesBorder = crossings.isNotEmpty() ||
            endpointsInDifferentCountries ||
            visitedChain.map { it.code }.distinct().size > 1

        return BorderCrossingAnalysis(
            crossesBorder = crossesBorder,
            countriesVisited = visitedChain,
            crossings = crossings,
            endpointsInDifferentCountries = endpointsInDifferentCountries,
            originCountry = originCountry,
            destinationCountry = destinationCountry
        )
    }

    private fun buildSamples(points: List<RoutePoint>): List<Pair<RoutePoint, Double>> {
        val samples = mutableListOf<Pair<RoutePoint, Double>>()
        samples.add(points.first() to 0.0)
        var accDist = 0.0
        var nextSampleDist = SAMPLE_INTERVAL_METERS

        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            val segLen = GeoUtils.distanceMeters(prev.latitude, prev.longitude, curr.latitude, curr.longitude)
            val segEndDist = accDist + segLen

            if (segLen > 1e-3) {
                while (nextSampleDist < segEndDist - 1.0) {
                    val frac = ((nextSampleDist - accDist) / segLen).coerceIn(0.0, 1.0)
                    samples.add(GeoUtils.interpolatePoint(prev, curr, frac) to nextSampleDist)
                    nextSampleDist += SAMPLE_INTERVAL_METERS
                }
            }
            accDist = segEndDist
        }

        val lastPt = points.last()
        val lastSample = samples.lastOrNull()
        if (lastSample == null ||
            GeoUtils.distanceMeters(lastSample.first.latitude, lastSample.first.longitude, lastPt.latitude, lastPt.longitude) > 1.0
        ) {
            samples.add(lastPt to accDist)
        }
        return samples
    }

    private fun refineCrossingPoint(
        prevPt: RoutePoint,
        prevDist: Double,
        currPt: RoutePoint,
        currDist: Double,
        fromCode: String
    ): Pair<RoutePoint, Double> {
        var loFrac = 0.0
        var hiFrac = 1.0
        for (step in 0 until 4) {
            val midFrac = (loFrac + hiFrac) * 0.5
            val midPt = GeoUtils.interpolatePoint(prevPt, currPt, midFrac)
            val midMatch = detectCountry(midPt.latitude, midPt.longitude)
            if (midMatch?.code == fromCode) {
                loFrac = midFrac
            } else {
                hiFrac = midFrac
            }
        }
        val finalFrac = (loFrac + hiFrac) * 0.5
        val finalPt = GeoUtils.interpolatePoint(prevPt, currPt, finalFrac)
        val finalDist = prevDist + (currDist - prevDist) * finalFrac
        return finalPt to finalDist
    }

    companion object {
        private const val ASSET_FILE = "world_countries_compact.bin"
        private const val SAMPLE_INTERVAL_METERS = 500.0

        @Volatile
        private var cachedAssetCountries: List<CountryPolygon>? = null
        private val cacheLock = Any()

        private val compactJson = Json {
            ignoreUnknownKeys = true
        }

        fun fromGzipStream(inputStream: InputStream): BorderCrossingDetector {
            val loaded = GZIPInputStream(inputStream).use { gzip ->
                parseCountriesFromStream(gzip)
            }
            return BorderCrossingDetector(appContext = null, preloadedCountries = loaded)
        }

        fun fromFile(file: File): BorderCrossingDetector {
            BufferedInputStream(FileInputStream(file)).use { bis ->
                bis.mark(2)
                val b0 = bis.read()
                val b1 = bis.read()
                bis.reset()
                val isGzip = (b0 == 0x1f && b1 == 0x8b) || file.name.endsWith(".gz", ignoreCase = true)
                val loaded = if (isGzip) {
                    GZIPInputStream(bis).use { gzip -> parseCountriesFromStream(gzip) }
                } else {
                    parseCountriesFromStream(bis)
                }
                return BorderCrossingDetector(appContext = null, preloadedCountries = loaded)
            }
        }

        private fun parseCountriesFromStream(inputStream: InputStream): List<CountryPolygon> {
            val text = inputStream.bufferedReader().use { it.readText() }
            val rawList = compactJson.decodeFromString<List<CompactCountryJson>>(text)
            return rawList.mapNotNull { item ->
                if (item.b.size < 4 || item.p.isEmpty()) return@mapNotNull null
                val polys = item.p.mapNotNull { polyRings ->
                    val rings = polyRings.mapNotNull { flatCoords ->
                        if (flatCoords.size < 6) null else flatCoords.toDoubleArray()
                    }
                    if (rings.isEmpty()) null else rings
                }
                if (polys.isEmpty()) return@mapNotNull null
                CountryPolygon(
                    code = item.c,
                    name = item.n,
                    minLat = item.b[0],
                    maxLat = item.b[1],
                    minLon = item.b[2],
                    maxLon = item.b[3],
                    polygons = polys
                )
            }
        }

        private fun pointInRing(lat: Double, lon: Double, coords: DoubleArray): Boolean {
            val n = coords.size / 2
            if (n < 3) return false
            var inside = false
            var j = n - 1
            for (i in 0 until n) {
                val yi = coords[i * 2]
                val xi = coords[i * 2 + 1]
                val yj = coords[j * 2]
                val xj = coords[j * 2 + 1]
                val intersects = ((yi > lat) != (yj > lat)) &&
                    (lon < (xj - xi) * (lat - yi) / (yj - yi) + xi)
                if (intersects) inside = !inside
                j = i
            }
            return inside
        }
    }
}
