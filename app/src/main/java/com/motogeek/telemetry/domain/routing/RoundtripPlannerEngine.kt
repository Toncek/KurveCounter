package com.motogeek.telemetry.domain.routing

import com.motogeek.telemetry.domain.poi.OsmFreeSearchClient
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiLayerSource
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

enum class RoundtripStyle(
    val code: String,
    val labelEn: String,
    val labelSk: String,
    val routeStyle: RoutePreviewStyle,
    val labelTh: String = ""
) {
    CURVY("CURVY", "Curvy", "Kľukatá", RoutePreviewStyle.CURVY, "เส้นทางโค้ง"),
    SCENIC("SCENIC", "Scenic", "Výhľady", RoutePreviewStyle.NICEST, "ชมวิว"),
    ADVENTURE("ADVENTURE", "Adventure", "Adventure", RoutePreviewStyle.ADVENTURE, "แอดเวนเจอร์"),
    ENDURO("ENDURO", "OffRoad", "OffRoad", RoutePreviewStyle.MOSTLY_ENDURO, "ออฟโรด");

    fun label(lang: AppLang): String = when (lang) {
        AppLang.SK -> labelSk
        AppLang.TH -> labelTh.ifBlank { labelEn }
        AppLang.EN -> labelEn
    }

    fun label(langCode: String): String = label(AppLang.fromCode(langCode))

    fun label(isSk: Boolean): String = label(if (isSk) AppLang.SK else AppLang.EN)

    companion object {
        fun fromCode(code: String?): RoundtripStyle? =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) }
    }
}

enum class RoundtripDirection(
    val code: String,
    val labelEn: String,
    val labelSk: String,
    val bearingDeg: Double?,
    val labelTh: String = ""
) {
    ANY("ANY", "Any", "Akýkoľvek", null, "ทุกทิศ"),
    NORTH("NORTH", "North", "Sever", 0.0, "ทิศเหนือ"),
    EAST("EAST", "East", "Východ", 90.0, "ทิศตะวันออก"),
    SOUTH("SOUTH", "South", "Juh", 180.0, "ทิศใต้"),
    WEST("WEST", "West", "Západ", 270.0, "ทิศตะวันตก");

    fun label(lang: AppLang): String = when (lang) {
        AppLang.SK -> labelSk
        AppLang.TH -> labelTh.ifBlank { labelEn }
        AppLang.EN -> labelEn
    }

    fun label(langCode: String): String = label(AppLang.fromCode(langCode))

    fun label(isSk: Boolean): String = label(if (isSk) AppLang.SK else AppLang.EN)
}

enum class RoundtripEndGoal(
    val code: String,
    val labelEn: String,
    val labelSk: String,
    val labelTh: String,
    val osmCategory: OsmPoiCategory?
) {
    LOOP_TO_START("LOOP_TO_START", "Loop to Start", "Okruh späť", "วนกลับจุดเริ่ม", null),
    CAFE("CAFE", "Coffee / Café", "Káva", "ร้านกาแฟ", OsmPoiCategory.CAFE),
    FOOD("FOOD", "Food", "Jedlo", "ร้านอาหาร", OsmPoiCategory.RESTAURANT),
    VIEWPOINT("VIEWPOINT", "Viewpoint", "Vyhliadka", "จุดชมวิว", OsmPoiCategory.VIEWPOINT),
    SIGHTS("SIGHTS", "Sight / Temple", "Pamiatka", "วัด / ที่เที่ยว", OsmPoiCategory.SIGHTS),
    OTHER("OTHER", "Other POI", "Iné miesto", "จุดอื่น ๆ", null);

    fun label(lang: AppLang): String = when (lang) {
        AppLang.SK -> labelSk
        AppLang.TH -> labelTh
        AppLang.EN -> labelEn
    }

    fun label(langCode: String): String = labelForCode(langCode)

    fun label(isSk: Boolean): String = label(if (isSk) AppLang.SK else AppLang.EN)

    fun labelForCode(langCode: String): String {
        val normalized = langCode.trim().lowercase(Locale.ROOT)
        return when {
            normalized == "sk" || normalized.startsWith("sk-") -> labelSk
            normalized == "th" || normalized.startsWith("th-") -> labelTh
            else -> labelEn
        }
    }

    companion object {
        fun fromCode(code: String?): RoundtripEndGoal? =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) }
    }
}

data class RoundtripOption(
    val route: ComputedRoute,
    val waypoints: List<RouteWaypoint>,
    val scenicStops: List<PoiResultItem>,
    val directionLabel: String,
    val targetDistanceKm: Int,
    val plannedRoute: PlannedRoute? = null
)

/**
 * Generates "Nearby Trips" scenic motorcycle roundtrips (20–600 km) anchored on real scenic POIs
 * (viewpoints, temples/shrines, waterfalls, castles, peaks, scenic cafes) with 100% offline
 * geometric loop fallback and optional domestic-only border avoidance.
 */
class RoundtripPlannerEngine(
    private val routePlannerEngine: RoutePlannerEngine,
    private val osmSearchClient: OsmFreeSearchClient,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()
) {
    data class WorthyPoiDecision(
        val isWorthy: Boolean,
        val score: Double,
        val distanceToRouteKm: Double,
        val reason: String
    )

    private data class ScenicHarvestCacheEntry(
        val items: List<PoiResultItem>,
        val timestampMs: Long
    )

    private val harvestCacheLock = Any()
    private val harvestCache = object : LinkedHashMap<String, ScenicHarvestCacheEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ScenicHarvestCacheEntry>?): Boolean =
            size > 16
    }

    /**
     * Generates up to [maxOptions] distinct scenic roundtrips starting and ending at
     * `([startLat], [startLon])` for [targetDistanceKm] (clamped to 20–600 km), or anchored on
     * [mainDestination] when provided, enforcing <= 20% outbound/return overlap and injecting
     * 90-min / 100-km fatigue stops and "Why This Route" highlights.
     */
    suspend fun generateRoundtrips(
        startLat: Double,
        startLon: Double,
        targetDistanceKm: Int,
        style: RoundtripStyle,
        direction: RoundtripDirection = RoundtripDirection.ANY,
        avoidBorders: Boolean = false,
        shuffleSeed: Int = 0,
        maxOptions: Int = 3,
        mainDestination: RouteWaypoint? = null,
        targetDurationHours: Double? = null,
        endGoal: RoundtripEndGoal = RoundtripEndGoal.LOOP_TO_START
    ): Result<List<RoundtripOption>> = withContext(Dispatchers.Default) {
        if (!isValidCoord(startLat, startLon)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid start coordinates"))
        }

        val effectiveRawTargetKm = if (
            targetDistanceKm <= 0 &&
            targetDurationHours != null &&
            targetDurationHours.isFinite() &&
            targetDurationHours > 0.0
        ) {
            (targetDurationHours * estimatedAvgSpeedKmh(style)).roundToInt()
        } else {
            targetDistanceKm
        }
        val clampedTargetKm = clampTargetDistanceKm(effectiveRawTargetKm)
        val safeMax = maxOptions.coerceIn(1, 6)
        val borderDetector = routePlannerEngine.borderDetector
        val allowedCountryCodes = if (avoidBorders) {
            borderDetector.detectCountry(startLat, startLon)?.code?.let { setOf(it) } ?: emptySet()
        } else {
            emptySet()
        }

        if (endGoal != RoundtripEndGoal.LOOP_TO_START) {
            return@withContext generateEndGoalTrips(
                startLat = startLat,
                startLon = startLon,
                targetKm = clampedTargetKm,
                style = style,
                direction = direction,
                endGoal = endGoal,
                avoidBorders = avoidBorders,
                shuffleSeed = shuffleSeed,
                maxOptions = safeMax,
                mainDestination = mainDestination,
                borderDetector = borderDetector,
                allowedCountryCodes = allowedCountryCodes
            )
        }

        if (mainDestination != null && isValidCoord(mainDestination.latitude, mainDestination.longitude)) {
            return@withContext generateDestinationLoops(
                startLat = startLat,
                startLon = startLon,
                mainDestination = mainDestination,
                targetKm = clampedTargetKm,
                style = style,
                avoidBorders = avoidBorders,
                shuffleSeed = shuffleSeed,
                maxOptions = safeMax,
                borderDetector = borderDetector,
                allowedCountryCodes = allowedCountryCodes
            )
        }

        val harvestRadiusM = (clampedTargetKm * 380).coerceIn(12_000, 120_000)
        val scenicCandidates = harvestScenicPois(
            centerLat = startLat,
            centerLon = startLon,
            radiusMeters = harvestRadiusM
        )

        val bearings = buildCompassBearings(direction, shuffleSeed, safeMax)

        val attempts = coroutineScope {
            bearings.mapIndexed { idx, bearingDeg ->
                async {
                    generateSingleLoopOption(
                        startLat = startLat,
                        startLon = startLon,
                        targetKm = clampedTargetKm,
                        style = style,
                        bearingDeg = bearingDeg,
                        optionIndex = idx,
                        scenicCandidates = scenicCandidates,
                        borderDetector = borderDetector,
                        allowedCountryCodes = allowedCountryCodes,
                        avoidBorders = avoidBorders
                    )
                }
            }.awaitAll()
        }

        val successes = mutableListOf<RoundtripOption>()
        var lastError: Throwable? = null
        for (res in attempts) {
            if (res.isSuccess) {
                successes.add(res.getOrThrow())
            } else if (lastError == null) {
                lastError = res.exceptionOrNull()
            }
        }

        if (successes.isEmpty()) {
            return@withContext Result.failure(
                lastError ?: IllegalStateException("Failed to generate roundtrip routes")
            )
        }

        val sorted = successes.sortedWith(
            compareBy<RoundtripOption> { option ->
                if (avoidBorders && option.route.borderAnalysis?.crossesBorder == true) 1 else 0
            }.thenBy { option ->
                val actualKm = option.route.distanceMeters / 1000.0
                if (isWithinDistanceTolerance(actualKm, clampedTargetKm)) 0 else 1
            }.thenBy { option ->
                val overlap = option.plannedRoute?.overlapPercentage ?: 0.0
                if (LoopOverlapAnalyzer.exceedsOverlapLimit(overlap)) 1 else 0
            }.let { base ->
                if (style == RoundtripStyle.ENDURO) {
                    base.thenByDescending { option -> offroadSortScore(option.route) }
                } else {
                    base
                }
            }.thenBy { option ->
                val actualKm = option.route.distanceMeters / 1000.0
                val distErr = abs(actualKm - clampedTargetKm) / clampedTargetKm.toDouble().coerceAtLeast(1.0)
                val stopBonus = minOf(option.scenicStops.size, 3) * 0.08 +
                    minOf(option.route.scenicPoiCount, 8) * 0.01
                distErr - stopBonus
            }
        )

        val distinct = mutableListOf<RoundtripOption>()
        for (candidate in sorted) {
            if (distinct.none { existing ->
                    RoutePlannerEngine.isNearDuplicateRoute(existing.route, candidate.route)
                }
            ) {
                distinct.add(candidate)
                if (distinct.size >= safeMax) break
            }
        }

        Result.success(distinct)
    }

    private suspend fun generateEndGoalTrips(
        startLat: Double,
        startLon: Double,
        targetKm: Int,
        style: RoundtripStyle,
        direction: RoundtripDirection,
        endGoal: RoundtripEndGoal,
        avoidBorders: Boolean,
        shuffleSeed: Int,
        maxOptions: Int,
        mainDestination: RouteWaypoint?,
        borderDetector: BorderCrossingDetector,
        allowedCountryCodes: Set<String>
    ): Result<List<RoundtripOption>> {
        val idealAirKm = (targetKm / 1.38).coerceAtLeast(6.0)
        val harvestRadiusM = (targetKm * 850).coerceIn(15_000, 140_000)

        val destTargets: List<Pair<RouteWaypoint, PoiResultItem?>>
        val scenicCandidates: List<PoiResultItem>

        if (mainDestination != null &&
            isValidCoord(mainDestination.latitude, mainDestination.longitude) &&
            endGoal == RoundtripEndGoal.OTHER
        ) {
            val midLat = (startLat + mainDestination.latitude) * 0.5
            val midLon = (startLon + mainDestination.longitude) * 0.5
            val chordKm = GeoUtils.distanceMeters(
                startLat, startLon,
                mainDestination.latitude, mainDestination.longitude
            ) / 1000.0
            val midRadiusM = ((chordKm * 0.8 + 25.0) * 1000.0).toInt().coerceIn(15_000, 120_000)
            scenicCandidates = harvestEndGoalMidRoutePois(midLat, midLon, midRadiusM)
            val destName = mainDestination.name.ifBlank { endGoal.labelEn }
            destTargets = listOf(mainDestination.copy(name = destName, isShapingPoint = false) to null)
        } else {
            val (goalPois, midPois) = harvestEndGoalAndScenicPois(
                startLat = startLat,
                startLon = startLon,
                targetKm = targetKm,
                idealAirKm = idealAirKm,
                harvestRadiusM = harvestRadiusM,
                endGoal = endGoal,
                direction = direction,
                shuffleSeed = shuffleSeed,
                maxOptions = maxOptions
            )
            scenicCandidates = midPois

            val selectedPois = selectEndGoalCandidates(
                startLat = startLat,
                startLon = startLon,
                targetDistanceKm = targetKm,
                endGoal = endGoal,
                direction = direction,
                candidates = goalPois,
                borderDetector = borderDetector,
                allowedCountryCodes = allowedCountryCodes,
                maxCount = maxOptions,
                shuffleSeed = shuffleSeed
            )

            destTargets = if (selectedPois.isNotEmpty()) {
                selectedPois.mapIndexed { idx, poi ->
                    val name = poi.name.ifBlank { poi.localName }.ifBlank { "${endGoal.labelEn} #${idx + 1}" }
                    RouteWaypoint(
                        id = "endgoal_poi_${idx}_${poi.id}",
                        latitude = poi.latitude,
                        longitude = poi.longitude,
                        name = name,
                        isShapingPoint = false,
                        iconCategory = poi.category.ifBlank { endGoal.osmCategory?.name ?: endGoal.code }
                    ) to poi
                }
            } else {
                val bearings = buildCompassBearings(direction, shuffleSeed, maxOptions)
                val enforceCountry = avoidBorders && allowedCountryCodes.size == 1
                bearings.mapIndexed { idx, bearingDeg ->
                    val raw = offsetLatLon(startLat, startLon, idealAirKm, bearingDeg)
                    val safe = if (enforceCountry) {
                        nudgeInsideAllowedCountry(
                            startLat = startLat,
                            startLon = startLon,
                            targetLat = raw.first,
                            targetLon = raw.second,
                            borderDetector = borderDetector,
                            allowedCountryCodes = allowedCountryCodes
                        )
                    } else {
                        raw
                    }
                    RouteWaypoint(
                        id = "endgoal_geom_$idx",
                        latitude = safe.first,
                        longitude = safe.second,
                        name = "${endGoal.labelEn} (${compassLabel(bearingDeg)})",
                        isShapingPoint = false,
                        iconCategory = endGoal.osmCategory?.name ?: endGoal.code
                    ) to null
                }
            }
        }

        val attempts = coroutineScope {
            destTargets.mapIndexed { idx, (destWp, destPoi) ->
                async {
                    buildSingleEndGoalOption(
                        startLat = startLat,
                        startLon = startLon,
                        targetKm = targetKm,
                        style = style,
                        endGoal = endGoal,
                        destWp = destWp,
                        destPoi = destPoi,
                        optionIndex = idx,
                        scenicCandidates = scenicCandidates,
                        borderDetector = borderDetector,
                        allowedCountryCodes = allowedCountryCodes,
                        avoidBorders = avoidBorders
                    )
                }
            }.awaitAll()
        }

        val successes = mutableListOf<RoundtripOption>()
        var lastError: Throwable? = null
        for (res in attempts) {
            if (res.isSuccess) successes.add(res.getOrThrow())
            else if (lastError == null) lastError = res.exceptionOrNull()
        }
        if (successes.isEmpty()) {
            return Result.failure(lastError ?: IllegalStateException("Failed to generate ${endGoal.labelEn} trips"))
        }

        val sorted = successes.sortedWith(
            compareBy<RoundtripOption> { option ->
                if (avoidBorders && option.route.borderAnalysis?.crossesBorder == true) 1 else 0
            }.let { base ->
                if (style == RoundtripStyle.ENDURO) {
                    base.thenByDescending { option -> offroadSortScore(option.route) }
                } else {
                    base
                }
            }.thenBy { option ->
                val actualKm = option.route.distanceMeters / 1000.0
                val distErr = abs(actualKm - targetKm) / targetKm.toDouble().coerceAtLeast(1.0)
                val stopBonus = minOf(option.scenicStops.size, 3) * 0.08 +
                    minOf(option.route.scenicPoiCount, 8) * 0.01
                distErr - stopBonus
            }
        )

        val distinct = mutableListOf<RoundtripOption>()
        for (candidate in sorted) {
            if (distinct.none { existing ->
                    RoutePlannerEngine.isNearDuplicateRoute(existing.route, candidate.route)
                }
            ) {
                distinct.add(candidate)
                if (distinct.size >= maxOptions) break
            }
        }
        return Result.success(distinct)
    }

    private suspend fun buildSingleEndGoalOption(
        startLat: Double,
        startLon: Double,
        targetKm: Int,
        style: RoundtripStyle,
        endGoal: RoundtripEndGoal,
        destWp: RouteWaypoint,
        destPoi: PoiResultItem?,
        optionIndex: Int,
        scenicCandidates: List<PoiResultItem>,
        borderDetector: BorderCrossingDetector,
        allowedCountryCodes: Set<String>,
        avoidBorders: Boolean
    ): Result<RoundtripOption> {
        val destName = destWp.name.ifBlank { endGoal.labelEn }
        val bearing = GeoUtils.bearingDeg(startLat, startLon, destWp.latitude, destWp.longitude)
        val dirLabel = compassLabel(bearing)
        val routeTitle = "${style.labelEn} → $destName"

        val startWp = RouteWaypoint(
            id = "roundtrip_start",
            latitude = startLat,
            longitude = startLon,
            name = "Start",
            isShapingPoint = false
        )

        val midPoi = if (targetKm >= 60) {
            findMidRouteScenicStop(
                startLat = startLat,
                startLon = startLon,
                destLat = destWp.latitude,
                destLon = destWp.longitude,
                destPoi = destPoi,
                candidates = scenicCandidates,
                borderDetector = borderDetector,
                allowedCountryCodes = allowedCountryCodes,
                avoidBorders = avoidBorders
            )
        } else {
            null
        }
        val midWp = midPoi?.let { poi ->
            RouteWaypoint(
                id = "endgoal_mid_${optionIndex}_${poi.id}",
                latitude = poi.latitude,
                longitude = poi.longitude,
                name = poi.name.ifBlank { poi.localName }.ifBlank { "Scenic Stop" },
                isShapingPoint = false,
                iconCategory = poi.category
            )
        }

        val initialWaypoints = listOfNotNull(startWp, midWp, destWp)
        val combinedCandidates = (scenicCandidates + listOfNotNull(destPoi))
            .distinctBy { it.id.ifBlank { "${it.latitude}_${it.longitude}" } }

        val initialRes = routePlannerEngine.planRouteForStyle(
            waypoints = initialWaypoints,
            style = style.routeStyle,
            routeName = routeTitle,
            scenicCandidates = combinedCandidates,
            avoidBorders = avoidBorders
        )
        if (initialRes.isFailure) {
            return Result.failure(initialRes.exceptionOrNull()!!)
        }

        var chosenRoute = initialRes.getOrThrow()
        var chosenWaypoints = chosenRoute.waypoints.ifEmpty { initialWaypoints }

        if (style == RoundtripStyle.ENDURO && chosenRoute.terrainBreakdown.offroadShare() < 0.15f) {
            val hardRes = routePlannerEngine.planRouteForStyle(
                waypoints = chosenWaypoints,
                style = RoutePreviewStyle.HARD_ENDURO,
                routeName = routeTitle,
                scenicCandidates = combinedCandidates,
                avoidBorders = avoidBorders
            )
            if (hardRes.isSuccess) {
                val hardRoute = hardRes.getOrThrow()
                val currCrosses = avoidBorders && chosenRoute.borderAnalysis?.crossesBorder == true
                val hardCrosses = avoidBorders && hardRoute.borderAnalysis?.crossesBorder == true
                if ((!hardCrosses && currCrosses) ||
                    (hardCrosses == currCrosses && offroadSortScore(hardRoute) > offroadSortScore(chosenRoute))
                ) {
                    chosenRoute = hardRoute
                    chosenWaypoints = hardRoute.waypoints.ifEmpty { chosenWaypoints }
                }
            }
        }

        return Result.success(
            finalizeEndGoalOption(
                route = chosenRoute,
                initialWaypoints = chosenWaypoints,
                midPoi = midPoi,
                destWp = destWp,
                destPoi = destPoi,
                endGoal = endGoal,
                scenicCandidates = combinedCandidates,
                directionLabel = dirLabel,
                targetKm = targetKm,
                routeTitle = routeTitle
            )
        )
    }

    private fun finalizeEndGoalOption(
        route: ComputedRoute,
        initialWaypoints: List<RouteWaypoint>,
        midPoi: PoiResultItem?,
        destWp: RouteWaypoint,
        destPoi: PoiResultItem?,
        endGoal: RoundtripEndGoal,
        scenicCandidates: List<PoiResultItem>,
        directionLabel: String,
        targetKm: Int,
        routeTitle: String
    ): RoundtripOption {
        val totalDistKm = route.distanceMeters / 1000.0
        val ridingMin = (route.durationSeconds / 60.0).roundToInt().coerceAtLeast(1)
        val destName = destWp.name.ifBlank { endGoal.labelEn }

        val (baseStops, baseLegs) = FatigueStopInjectionService.injectFatigueAndHighlightStops(
            points = route.points,
            totalRidingDurationMin = ridingMin,
            terrainSegments = route.terrainSegments,
            candidatePois = scenicCandidates,
            mainDestination = null,
            startName = "Start",
            finishName = destName,
            outboundSplitIndex = 0
        )

        val prevPlannedStop = baseStops.lastOrNull { it.isPlannedStop }
        val lastLeg = baseLegs.lastOrNull()
        val breakMinBeforeDest = baseStops
            .filter { it.isPlannedStop }
            .sumOf { it.suggestedBreakMin.coerceAtLeast(0) }

        val finalDestStop = RouteStop(
            id = destPoi?.id?.takeIf { it.isNotBlank() } ?: destWp.id,
            name = destName,
            lat = destWp.latitude,
            lng = destWp.longitude,
            category = endGoalToRouteStopCategory(endGoal, destPoi),
            triggerType = RouteStopTriggerType.DESTINATION,
            reason = "Finish at ${endGoal.labelEn}: $destName",
            distanceFromStartKm = totalDistKm,
            distanceFromPreviousKm = (totalDistKm - (prevPlannedStop?.distanceFromStartKm ?: 0.0)).coerceAtLeast(0.0),
            durationFromPreviousMin = lastLeg?.ridingDurationMin ?: ridingMin,
            etaMin = ridingMin + breakMinBeforeDest,
            suggestedBreakMin = 0,
            isPlannedStop = true
        )

        val allStops = baseStops + finalDestStop
        val finalLegs = baseLegs.mapIndexed { idx, leg ->
            if (idx == baseLegs.lastIndex) {
                leg.copy(toName = destName, isReturnLeg = false, stop = finalDestStop)
            } else {
                leg.copy(isReturnLeg = false)
            }
        }

        val plannedStops = allStops.filter { it.isPlannedStop }
        val highlightStops = allStops.filter { !it.isPlannedStop }
        val totalBreakMin = plannedStops.sumOf { it.suggestedBreakMin.coerceAtLeast(0) }
        val highlights = RouteHighlightExtractor.extractHighlights(
            plannedStops = plannedStops,
            highlightStops = highlightStops,
            totalDistanceKm = totalDistKm,
            ridingDurationMin = ridingMin,
            overlapPercentage = 0.0,
            curveCount = route.curveCount,
            mainDestinationName = destName,
            returnCorridorHint = null,
            endGoalLabel = endGoal.labelEn
        )

        val plannedRoute = PlannedRoute(
            id = route.routeId,
            title = routeTitle,
            polyline = route.points,
            totalDistanceKm = totalDistKm,
            ridingDurationMin = ridingMin,
            totalDurationMin = ridingMin + totalBreakMin,
            overlapPercentage = 0.0,
            outboundSplitPointIndex = 0,
            highlights = highlights,
            legs = finalLegs,
            stops = allStops,
            mainDestinationName = destName
        )

        val destItem = destPoi ?: PoiResultItem(
            id = finalDestStop.id,
            name = destName,
            category = endGoal.labelEn,
            address = finalDestStop.reason,
            latitude = destWp.latitude,
            longitude = destWp.longitude,
            source = PoiLayerSource.OSM_FREE_SEARCH
        )
        val mergedScenicStops = (listOfNotNull(midPoi, destItem) + allStops.mapNotNull { stop ->
            scenicCandidates.firstOrNull { poi ->
                GeoUtils.distanceMeters(poi.latitude, poi.longitude, stop.lat, stop.lng) < 50.0
            } ?: if (stop.triggerType == RouteStopTriggerType.FATIGUE_RULE) {
                PoiResultItem(
                    id = stop.id,
                    name = stop.name,
                    category = stop.category.name,
                    address = stop.reason,
                    latitude = stop.lat,
                    longitude = stop.lng,
                    source = PoiLayerSource.OSM_FREE_SEARCH
                )
            } else {
                null
            }
        }).distinctBy { "${it.id}_${it.latitude}_${it.longitude}" }

        val mergedWaypoints = mergeFatigueStopWaypoints(initialWaypoints, plannedStops)

        return RoundtripOption(
            route = route,
            waypoints = mergedWaypoints,
            scenicStops = mergedScenicStops,
            directionLabel = directionLabel,
            targetDistanceKm = targetKm,
            plannedRoute = plannedRoute
        )
    }

    private fun findMidRouteScenicStop(
        startLat: Double,
        startLon: Double,
        destLat: Double,
        destLon: Double,
        destPoi: PoiResultItem?,
        candidates: List<PoiResultItem>,
        borderDetector: BorderCrossingDetector,
        allowedCountryCodes: Set<String>,
        avoidBorders: Boolean
    ): PoiResultItem? {
        if (candidates.isEmpty()) return null
        val midLat = (startLat + destLat) * 0.5
        val midLon = (startLon + destLon) * 0.5
        val chordKm = GeoUtils.distanceMeters(startLat, startLon, destLat, destLon) / 1000.0
        val maxMidRadiusKm = maxOf(10.0, chordKm * 0.40)
        val enforceCountry = avoidBorders && allowedCountryCodes.size == 1

        var best: PoiResultItem? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (poi in candidates) {
            if (!isValidCoord(poi.latitude, poi.longitude)) continue
            if (destPoi != null && poi.id.isNotBlank() && poi.id == destPoi.id) continue
            val distStartKm = GeoUtils.distanceMeters(startLat, startLon, poi.latitude, poi.longitude) / 1000.0
            val distDestKm = GeoUtils.distanceMeters(destLat, destLon, poi.latitude, poi.longitude) / 1000.0
            if (distStartKm < 4.0 || distDestKm < 4.0) continue

            val distMidKm = GeoUtils.distanceMeters(midLat, midLon, poi.latitude, poi.longitude) / 1000.0
            if (distMidKm > maxMidRadiusKm) continue

            if (enforceCountry) {
                val code = borderDetector.detectCountry(poi.latitude, poi.longitude)?.code
                if (code != null && code !in allowedCountryCodes) continue
            }

            val rank = scoreScenicPoi(poi) - distMidKm * 2.5
            if (rank > bestScore) {
                bestScore = rank
                best = poi
            }
        }
        return best
    }

    private fun endGoalToRouteStopCategory(
        endGoal: RoundtripEndGoal,
        destPoi: PoiResultItem?
    ): RouteStopCategory = when (endGoal) {
        RoundtripEndGoal.CAFE -> RouteStopCategory.CAFE
        RoundtripEndGoal.FOOD -> RouteStopCategory.FOOD
        RoundtripEndGoal.VIEWPOINT -> RouteStopCategory.VIEWPOINT
        RoundtripEndGoal.SIGHTS -> {
            val classified = destPoi?.let { FatigueStopInjectionService.classifyPoiCategory(it) }
            when (classified) {
                RouteStopCategory.TEMPLE -> RouteStopCategory.TEMPLE
                RouteStopCategory.VIEWPOINT -> RouteStopCategory.VIEWPOINT
                else -> RouteStopCategory.DESTINATION
            }
        }
        RoundtripEndGoal.OTHER -> {
            val classified = destPoi?.let { FatigueStopInjectionService.classifyPoiCategory(it) }
            if (classified != null && classified != RouteStopCategory.REST_AREA) classified
            else RouteStopCategory.DESTINATION
        }
        RoundtripEndGoal.LOOP_TO_START -> RouteStopCategory.DESTINATION
    }

    private suspend fun harvestEndGoalMidRoutePois(
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int
    ): List<PoiResultItem> = withContext(Dispatchers.IO) {
        val searchRadiusM = radiusMeters.coerceIn(15_000, 50_000)
        val collected = mutableListOf<PoiResultItem>()
        coroutineScope {
            val vpJob = async { harvestCategorySafe(OsmPoiCategory.VIEWPOINT, centerLat, centerLon, searchRadiusM, limit = 30) }
            val sightsJob = async { harvestCategorySafe(OsmPoiCategory.SIGHTS, centerLat, centerLon, searchRadiusM, limit = 30) }
            collected += vpJob.await()
            collected += sightsJob.await()
        }
        OsmFreeSearchClient.mergeAndDeduplicatePois(collected, sortByDetour = false)
    }

    private suspend fun harvestEndGoalAndScenicPois(
        startLat: Double,
        startLon: Double,
        targetKm: Int,
        idealAirKm: Double,
        harvestRadiusM: Int,
        endGoal: RoundtripEndGoal,
        direction: RoundtripDirection,
        shuffleSeed: Int,
        maxOptions: Int
    ): Pair<List<PoiResultItem>, List<PoiResultItem>> = withContext(Dispatchers.IO) {
        val goalCategories = endGoal.osmCategory?.let { listOf(it) }
            ?: listOf(OsmPoiCategory.HOTEL, OsmPoiCategory.SIGHTS, OsmPoiCategory.CAFE)
        val scenicCategories = listOf(OsmPoiCategory.VIEWPOINT, OsmPoiCategory.SIGHTS)
        val allCategories = (goalCategories + scenicCategories).distinct()
        val ringDistKm = (idealAirKm * 0.72).coerceAtLeast(35.0)
        val bearings = if (harvestRadiusM > 50_000) {
            buildCompassBearings(direction, shuffleSeed, minOf(maxOptions, 3))
        } else {
            emptyList()
        }

        val byCategory = mutableMapOf<OsmPoiCategory, MutableList<PoiResultItem>>()
        coroutineScope {
            val baseJobs = allCategories.map { cat ->
                cat to async {
                    harvestCategorySafe(cat, startLat, startLon, harvestRadiusM, limit = 40)
                }
            }
            val outerJobs = if (bearings.isNotEmpty() && targetKm >= 60) {
                bearings.flatMap { bearingDeg ->
                    val (cLat, cLon) = offsetLatLon(startLat, startLon, ringDistKm, bearingDeg)
                    goalCategories.map { cat ->
                        cat to async {
                            harvestCategorySafe(cat, cLat, cLon, 50_000, limit = 30)
                        }
                    }
                }
            } else {
                emptyList()
            }

            for ((cat, job) in baseJobs + outerJobs) {
                byCategory.getOrPut(cat) { mutableListOf() }.addAll(job.await())
            }
        }

        val goalRaw = goalCategories.flatMap { byCategory[it].orEmpty() }
        val midRaw = scenicCategories.flatMap { byCategory[it].orEmpty() }
        val mergedGoal = OsmFreeSearchClient.mergeAndDeduplicatePois(goalRaw, sortByDetour = false)
        val mergedMid = OsmFreeSearchClient.mergeAndDeduplicatePois(midRaw, sortByDetour = false)
        mergedGoal to mergedMid
    }

    private suspend fun generateDestinationLoops(
        startLat: Double,
        startLon: Double,
        mainDestination: RouteWaypoint,
        targetKm: Int,
        style: RoundtripStyle,
        avoidBorders: Boolean,
        shuffleSeed: Int,
        maxOptions: Int,
        borderDetector: BorderCrossingDetector,
        allowedCountryCodes: Set<String>
    ): Result<List<RoundtripOption>> {
        val midLat = (startLat + mainDestination.latitude) * 0.5
        val midLon = (startLon + mainDestination.longitude) * 0.5
        val chordKm = GeoUtils.distanceMeters(
            startLat, startLon,
            mainDestination.latitude, mainDestination.longitude
        ) / 1000.0
        val harvestRadiusM = ((chordKm * 0.8 + 25.0) * 1000.0).toInt().coerceIn(15_000, 120_000)
        val scenicCandidates = harvestScenicPois(
            centerLat = midLat,
            centerLon = midLon,
            radiusMeters = harvestRadiusM
        )

        val destName = mainDestination.name.ifBlank { "Destination" }
        val startWp = RouteWaypoint(
            id = "roundtrip_start",
            latitude = startLat,
            longitude = startLon,
            name = "Start",
            isShapingPoint = false
        )
        val destWp = mainDestination.copy(name = destName, isShapingPoint = false)
        val finishWp = RouteWaypoint(
            id = "roundtrip_return",
            latitude = startLat,
            longitude = startLon,
            name = "Return to Start",
            isShapingPoint = false
        )

        val outboundRes = routePlannerEngine.planRouteForStyle(
            waypoints = listOf(startWp, destWp),
            style = style.routeStyle,
            routeName = "$destName Outbound",
            scenicCandidates = scenicCandidates,
            avoidBorders = avoidBorders
        )
        if (outboundRes.isFailure) {
            return Result.failure(outboundRes.exceptionOrNull()!!)
        }
        val outboundRoute = outboundRes.getOrThrow()
        val outboundBearing = GeoUtils.bearingDeg(startLat, startLon, destWp.latitude, destWp.longitude)
        val dirLabel = compassLabel(outboundBearing)

        val baseSide = if (shuffleSeed % 2 == 0) 1.0 else -1.0
        val optionSpecs = listOf(
            0.32 to baseSide,
            0.34 to -baseSide,
            0.48 to baseSide,
            0.50 to -baseSide,
            0.40 to baseSide,
            0.42 to -baseSide
        ).take(maxOptions)

        val results = coroutineScope {
            optionSpecs.mapIndexed { idx, (initialOffset, initialSide) ->
                async {
                    buildDestinationLoopOption(
                        startWp = startWp,
                        destWp = destWp,
                        finishWp = finishWp,
                        outboundRoute = outboundRoute,
                        style = style,
                        routeTitle = "$destName Loop #${idx + 1}",
                        dirLabel = dirLabel,
                        targetKm = maxOf(targetKm, ((outboundRoute.distanceMeters / 1000.0) * 2.0).roundToInt()),
                        initialOffsetRatio = initialOffset,
                        initialSideSign = initialSide,
                        scenicCandidates = scenicCandidates,
                        borderDetector = borderDetector,
                        allowedCountryCodes = allowedCountryCodes,
                        avoidBorders = avoidBorders
                    )
                }
            }.awaitAll()
        }

        val successes = mutableListOf<RoundtripOption>()
        var lastError: Throwable? = null
        for (res in results) {
            if (res.isSuccess) successes.add(res.getOrThrow())
            else if (lastError == null) lastError = res.exceptionOrNull()
        }
        if (successes.isEmpty()) {
            return Result.failure(lastError ?: IllegalStateException("Failed to build circular loop to $destName"))
        }

        val sorted = successes.sortedWith(
            compareBy<RoundtripOption> { option ->
                if (avoidBorders && option.route.borderAnalysis?.crossesBorder == true) 1 else 0
            }.thenBy { option ->
                val overlap = option.plannedRoute?.overlapPercentage ?: 100.0
                if (LoopOverlapAnalyzer.exceedsOverlapLimit(overlap)) 1 else 0
            }.let { base ->
                if (style == RoundtripStyle.ENDURO) {
                    base.thenByDescending { option -> offroadSortScore(option.route) }
                } else {
                    base
                }
            }.thenBy { option ->
                option.plannedRoute?.overlapPercentage ?: 100.0
            }
        )

        val distinct = mutableListOf<RoundtripOption>()
        for (cand in sorted) {
            if (distinct.none { RoutePlannerEngine.isNearDuplicateRoute(it.route, cand.route) }) {
                distinct.add(cand)
                if (distinct.size >= maxOptions) break
            }
        }
        return Result.success(distinct)
    }

    private suspend fun buildDestinationLoopOption(
        startWp: RouteWaypoint,
        destWp: RouteWaypoint,
        finishWp: RouteWaypoint,
        outboundRoute: ComputedRoute,
        style: RoundtripStyle,
        routeTitle: String,
        dirLabel: String,
        targetKm: Int,
        initialOffsetRatio: Double,
        initialSideSign: Double,
        scenicCandidates: List<PoiResultItem>,
        borderDetector: BorderCrossingDetector,
        allowedCountryCodes: Set<String>,
        avoidBorders: Boolean
    ): Result<RoundtripOption> {
        val outboundSplitIdx = (outboundRoute.points.lastIndex).coerceAtLeast(0)
        val attemptConfigs = listOf(
            Triple(initialOffsetRatio, initialSideSign, style.routeStyle),
            Triple((initialOffsetRatio * 1.55).coerceAtMost(0.65), -initialSideSign, style.routeStyle),
            Triple(0.68, initialSideSign, alternateReturnStyle(style.routeStyle))
        )

        var bestRoute: ComputedRoute? = null
        var bestOverlap = Double.MAX_VALUE
        var bestStops: List<PoiResultItem> = emptyList()
        var lastError: Throwable? = null
        var activeNogos: List<NogoZone> = emptyList()

        for ((attemptIdx, config) in attemptConfigs.withIndex()) {
            val (offsetRatio, sideSign, returnStyle) = config
            val rawVias = LoopOverlapAnalyzer.buildPerpendicularReturnViaPoints(
                startLat = startWp.latitude,
                startLon = startWp.longitude,
                destLat = destWp.latitude,
                destLon = destWp.longitude,
                offsetRatio = offsetRatio,
                sideSign = sideSign
            )
            val repelledVias = if (activeNogos.isNotEmpty()) {
                repelViaPointsFromNogos(rawVias, activeNogos, startWp, destWp, sideSign)
            } else {
                rawVias
            }

            val returnViaWps = mutableListOf<RouteWaypoint>()
            val pickedReturnPois = mutableListOf<PoiResultItem>()
            repelledVias.forEachIndexed { viaIdx, (vLat, vLon) ->
                val safeCoord = if (avoidBorders && allowedCountryCodes.size == 1) {
                    nudgeInsideAllowedCountry(
                        startLat = startWp.latitude,
                        startLon = startWp.longitude,
                        targetLat = vLat,
                        targetLon = vLon,
                        borderDetector = borderDetector,
                        allowedCountryCodes = allowedCountryCodes
                    )
                } else {
                    vLat to vLon
                }
                val snappedPoi = findBestPoiNearCoord(
                    lat = safeCoord.first,
                    lon = safeCoord.second,
                    candidates = scenicCandidates,
                    maxRadiusKm = 6.0,
                    excludeIds = pickedReturnPois.map { it.id }.toSet(),
                    borderDetector = borderDetector,
                    allowedCountryCodes = allowedCountryCodes,
                    avoidBorders = avoidBorders
                )
                if (snappedPoi != null) {
                    pickedReturnPois.add(snappedPoi)
                    returnViaWps.add(
                        RouteWaypoint(
                            id = "return_poi_${attemptIdx}_${viaIdx}_${snappedPoi.id}",
                            latitude = snappedPoi.latitude,
                            longitude = snappedPoi.longitude,
                            name = snappedPoi.name.ifBlank { snappedPoi.localName }.ifBlank { "Return Stop ${viaIdx + 1}" },
                            isShapingPoint = true,
                            iconCategory = snappedPoi.category
                        )
                    )
                } else {
                    returnViaWps.add(
                        RouteWaypoint(
                            id = "return_via_${attemptIdx}_$viaIdx",
                            latitude = safeCoord.first,
                            longitude = safeCoord.second,
                            name = "Return Loop ${viaIdx + 1}",
                            isShapingPoint = true
                        )
                    )
                }
            }

            val returnWaypoints = listOf(destWp) + returnViaWps + listOf(finishWp)
            val returnRes = routePlannerEngine.planRouteForStyle(
                waypoints = returnWaypoints,
                style = returnStyle,
                routeName = "$routeTitle (Return)",
                scenicCandidates = scenicCandidates,
                avoidBorders = avoidBorders
            )
            if (returnRes.isFailure) {
                lastError = returnRes.exceptionOrNull()
                continue
            }

            val combined = combineOutboundAndReturnRoutes(
                outbound = outboundRoute,
                returnRoute = returnRes.getOrThrow(),
                routeName = routeTitle
            )
            val overlapPct = LoopOverlapAnalyzer.computeOutboundReturnOverlapPercent(
                points = combined.points,
                splitIndex = outboundSplitIdx
            )

            val currCrosses = avoidBorders && combined.borderAnalysis?.crossesBorder == true
            val bestCrosses = avoidBorders && bestRoute?.borderAnalysis?.crossesBorder == true
            if (bestRoute == null ||
                (!currCrosses && bestCrosses) ||
                (currCrosses == bestCrosses && overlapPct < bestOverlap)
            ) {
                bestRoute = combined
                bestOverlap = overlapPct
                bestStops = pickedReturnPois
            }

            if (!LoopOverlapAnalyzer.exceedsOverlapLimit(overlapPct) && !currCrosses) {
                break
            }

            activeNogos = LoopOverlapAnalyzer.buildOutboundMidpointNogos(
                points = combined.points,
                splitIndex = outboundSplitIdx,
                protectedWaypoints = listOf(startWp, destWp, finishWp)
            )
        }

        val finalRoute = bestRoute
            ?: return Result.failure(lastError ?: IllegalStateException("Failed to route return leg"))

        return Result.success(
            finalizeRoundtripOption(
                route = finalRoute,
                initialWaypoints = finalRoute.waypoints,
                initialStops = bestStops,
                scenicCandidates = scenicCandidates,
                directionLabel = dirLabel,
                targetKm = targetKm,
                mainDestination = destWp,
                outboundSplitIndex = outboundSplitIdx,
                routeTitle = routeTitle
            )
        )
    }

    private suspend fun generateSingleLoopOption(
        startLat: Double,
        startLon: Double,
        targetKm: Int,
        style: RoundtripStyle,
        bearingDeg: Double,
        optionIndex: Int,
        scenicCandidates: List<PoiResultItem>,
        borderDetector: BorderCrossingDetector,
        allowedCountryCodes: Set<String>,
        avoidBorders: Boolean
    ): Result<RoundtripOption> {
        val dirLabel = compassLabel(bearingDeg)
        val routeName = "${style.labelEn} ${targetKm} km $dirLabel #${optionIndex + 1}"
        val clockwise = (optionIndex % 2 == 0)
        val initialRadiusKm = computeTargetLoopRadiusKm(targetKm)

        // Step 1: Generate a clean circular loop starting/ending at start within X +/- 50%
        val initialWaypoints = buildCircularLoopWaypoints(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = targetKm,
            directionBearingDeg = bearingDeg,
            loopRadiusKm = initialRadiusKm,
            clockwise = clockwise,
            borderDetector = borderDetector,
            allowedCountryCodes = allowedCountryCodes
        )

        val initialRes = routePlannerEngine.planRouteForStyle(
            waypoints = initialWaypoints,
            style = style.routeStyle,
            routeName = routeName,
            scenicCandidates = scenicCandidates,
            avoidBorders = avoidBorders
        )
        if (initialRes.isFailure) {
            return Result.failure(initialRes.exceptionOrNull()!!)
        }

        var chosenRoute = initialRes.getOrThrow()
        var chosenWaypoints = chosenRoute.waypoints.ifEmpty { initialWaypoints }
        var activeRouteStyle = style.routeStyle

        val actualKm = chosenRoute.distanceMeters / 1000.0
        if (actualKm > 0.5 && (
                actualKm < 0.65 * targetKm ||
                    actualKm > 1.35 * targetKm ||
                    !isWithinDistanceTolerance(actualKm, targetKm)
                )
        ) {
            val scale = (targetKm / actualKm).coerceIn(0.55, 1.75)
            val rescaledRadiusKm = initialRadiusKm * scale
            val retryWaypoints = buildCircularLoopWaypoints(
                startLat = startLat,
                startLon = startLon,
                targetDistanceKm = targetKm,
                directionBearingDeg = bearingDeg,
                loopRadiusKm = rescaledRadiusKm,
                clockwise = clockwise,
                borderDetector = borderDetector,
                allowedCountryCodes = allowedCountryCodes
            )
            val retryRes = routePlannerEngine.planRouteForStyle(
                waypoints = retryWaypoints,
                style = style.routeStyle,
                routeName = routeName,
                scenicCandidates = scenicCandidates,
                avoidBorders = avoidBorders
            )
            if (retryRes.isSuccess) {
                val retryRoute = retryRes.getOrThrow()
                val retryKm = retryRoute.distanceMeters / 1000.0
                val retryErr = abs(retryKm - targetKm)
                val initialErr = abs(actualKm - targetKm)
                val initialCrosses = avoidBorders && chosenRoute.borderAnalysis?.crossesBorder == true
                val retryCrosses = avoidBorders && retryRoute.borderAnalysis?.crossesBorder == true
                val initialInTol = isWithinDistanceTolerance(actualKm, targetKm)
                val retryInTol = isWithinDistanceTolerance(retryKm, targetKm)
                if ((!retryCrosses && initialCrosses) ||
                    (retryCrosses == initialCrosses && retryInTol && !initialInTol) ||
                    (retryCrosses == initialCrosses && retryInTol == initialInTol && retryErr < initialErr)
                ) {
                    chosenRoute = retryRoute
                    chosenWaypoints = retryRoute.waypoints.ifEmpty { retryWaypoints }
                }
            }
        }

        if (style == RoundtripStyle.ENDURO && chosenRoute.terrainBreakdown.offroadShare() < 0.15f) {
            val hardRes = routePlannerEngine.planRouteForStyle(
                waypoints = chosenWaypoints,
                style = RoutePreviewStyle.HARD_ENDURO,
                routeName = routeName,
                scenicCandidates = scenicCandidates,
                avoidBorders = avoidBorders
            )
            if (hardRes.isSuccess) {
                val hardRoute = hardRes.getOrThrow()
                val currCrosses = avoidBorders && chosenRoute.borderAnalysis?.crossesBorder == true
                val hardCrosses = avoidBorders && hardRoute.borderAnalysis?.crossesBorder == true
                if ((!hardCrosses && currCrosses) ||
                    (hardCrosses == currCrosses && offroadSortScore(hardRoute) > offroadSortScore(chosenRoute))
                ) {
                    chosenRoute = hardRoute
                    chosenWaypoints = hardRoute.waypoints.ifEmpty { chosenWaypoints }
                    activeRouteStyle = RoutePreviewStyle.HARD_ENDURO
                }
            }
        }

        var splitIdx = LoopOverlapAnalyzer.findOutboundSplitIndex(
            points = chosenRoute.points,
            anchorLat = null,
            anchorLon = null
        )
        var overlapPct = LoopOverlapAnalyzer.computeOutboundReturnOverlapPercent(
            points = chosenRoute.points,
            splitIndex = splitIdx
        )

        // Enforce <= 20% overlap on circular loops via up to 2 perpendicular-return reroutes
        if (LoopOverlapAnalyzer.exceedsOverlapLimit(overlapPct) && chosenRoute.points.size >= 4) {
            val splitPt = chosenRoute.points[splitIdx.coerceIn(0, chosenRoute.points.lastIndex)]
            val anchorLat = splitPt.latitude
            val anchorLon = splitPt.longitude
            val startWp = RouteWaypoint("roundtrip_start", startLat, startLon, "Start", isShapingPoint = false)
            val anchorWp = RouteWaypoint("roundtrip_anchor", anchorLat, anchorLon, "Scenic Turnaround", isShapingPoint = false)
            val finishWp = RouteWaypoint("roundtrip_return", startLat, startLon, "Return to Start", isShapingPoint = false)
            val nogos = LoopOverlapAnalyzer.buildOutboundMidpointNogos(
                points = chosenRoute.points,
                splitIndex = splitIdx,
                protectedWaypoints = listOf(startWp, anchorWp, finishWp)
            )
            val retryOffsets = listOf(0.42 to 1.0, 0.58 to -1.0)
            for ((retryIdx, spec) in retryOffsets.withIndex()) {
                val rawVias = LoopOverlapAnalyzer.buildPerpendicularReturnViaPoints(
                    startLat = startLat,
                    startLon = startLon,
                    destLat = anchorLat,
                    destLon = anchorLon,
                    offsetRatio = spec.first,
                    sideSign = spec.second
                )
                val repelledVias = repelViaPointsFromNogos(rawVias, nogos, startWp, anchorWp, spec.second)
                val viaWps = repelledVias.mapIndexed { i, (lat, lon) ->
                    RouteWaypoint("loop_reroute_${retryIdx}_$i", lat, lon, "Loop Via ${i + 1}", isShapingPoint = true)
                }
                val rerouteWps = listOf(startWp, anchorWp) + viaWps + listOf(finishWp)
                val rerouteRes = routePlannerEngine.planRouteForStyle(
                    waypoints = rerouteWps,
                    style = if (retryIdx == 0) style.routeStyle else alternateReturnStyle(style.routeStyle),
                    routeName = routeName,
                    scenicCandidates = scenicCandidates,
                    avoidBorders = avoidBorders
                )
                if (rerouteRes.isSuccess) {
                    val reroute = rerouteRes.getOrThrow()
                    val rerouteSplit = LoopOverlapAnalyzer.findOutboundSplitIndex(reroute.points, anchorLat, anchorLon)
                    val rerouteOverlap = LoopOverlapAnalyzer.computeOutboundReturnOverlapPercent(reroute.points, rerouteSplit)
                    val currCrosses = avoidBorders && chosenRoute.borderAnalysis?.crossesBorder == true
                    val newCrosses = avoidBorders && reroute.borderAnalysis?.crossesBorder == true
                    val currInTol = isWithinDistanceTolerance(chosenRoute.distanceMeters / 1000.0, targetKm)
                    val newInTol = isWithinDistanceTolerance(reroute.distanceMeters / 1000.0, targetKm)
                    if ((!newCrosses && currCrosses) ||
                        (newCrosses == currCrosses && (!currInTol || newInTol) && rerouteOverlap < overlapPct)
                    ) {
                        chosenRoute = reroute
                        chosenWaypoints = reroute.waypoints.ifEmpty { rerouteWps }
                        splitIdx = rerouteSplit
                        overlapPct = rerouteOverlap
                        if (!LoopOverlapAnalyzer.exceedsOverlapLimit(overlapPct) && !newCrosses) break
                    }
                }
            }
        }

        // Step 2: Search POIs near the routed circle & decide worthiness
        val maxCorridorKm = (targetKm * 0.05).coerceIn(1.5, 4.5)
        val maxDetourStops = when {
            targetKm < 45 -> 1
            targetKm <= 130 -> 2
            else -> 3
        }
        val corridorCachedPois = harvestRouteCorridorPois(chosenRoute.points, maxCorridorKm)
        val corridorPool = OsmFreeSearchClient.mergeAndDeduplicatePois(
            scenicCandidates + corridorCachedPois,
            sortByDetour = false
        )
        val baseRoutePoints = chosenRoute.points
        val baseKm = chosenRoute.distanceMeters / 1000.0
        val worthyDetours = selectWorthyRouteDetourPois(
            routePoints = baseRoutePoints,
            routeDistanceKm = baseKm,
            startLat = startLat,
            startLon = startLon,
            candidates = corridorPool,
            maxCorridorKm = maxCorridorKm,
            maxStops = maxDetourStops,
            borderDetector = borderDetector,
            allowedCountryCodes = allowedCountryCodes,
            avoidBorders = avoidBorders
        )

        // Step 3: Insert worthy POIs as short detours while staying within X +/- 50%
        var chosenStops: List<PoiResultItem> = emptyList()
        if (worthyDetours.isNotEmpty()) {
            val currCrosses = avoidBorders && chosenRoute.borderAnalysis?.crossesBorder == true
            val maxDetourBudgetKm = maxOf(5.0, targetKm * 0.22)

            suspend fun tryApplyDetours(detours: List<Pair<PoiResultItem, Int>>): Boolean {
                val detourWaypoints = insertDetourPoisIntoCircularWaypoints(
                    baseWaypoints = chosenWaypoints,
                    routePoints = baseRoutePoints,
                    detourPoisWithIndex = detours,
                    loopRadiusKm = computeTargetLoopRadiusKm(targetKm)
                )
                val detourRes = routePlannerEngine.planRouteForStyle(
                    waypoints = detourWaypoints,
                    style = activeRouteStyle,
                    routeName = routeName,
                    scenicCandidates = corridorPool,
                    avoidBorders = avoidBorders
                )
                if (detourRes.isFailure) return false

                val detourRoute = detourRes.getOrThrow()
                val detourKm = detourRoute.distanceMeters / 1000.0
                val detourSplitIdx = LoopOverlapAnalyzer.findOutboundSplitIndex(
                    points = detourRoute.points,
                    anchorLat = null,
                    anchorLon = null
                )
                val detourOverlapPct = LoopOverlapAnalyzer.computeOutboundReturnOverlapPercent(
                    points = detourRoute.points,
                    splitIndex = detourSplitIdx
                )
                val borderOk = !avoidBorders || detourRoute.borderAnalysis?.crossesBorder != true || currCrosses
                val withinTol = isWithinDistanceTolerance(detourKm, targetKm)
                val shortDetour = (detourKm - baseKm) <= maxDetourBudgetKm
                val overlapOk = !LoopOverlapAnalyzer.exceedsOverlapLimit(detourOverlapPct)
                if (!borderOk || !withinTol || !shortDetour || !overlapOk) return false

                chosenStops = detours.map { (poi, _) ->
                    val (distToBaseKm, _) = distanceToPolylineKm(poi.latitude, poi.longitude, baseRoutePoints)
                    val detourMeters = if (distToBaseKm.isFinite()) (distToBaseKm * 1000.0).coerceAtLeast(0.0) else null
                    poi.copy(
                        detourDistanceMeters = detourMeters ?: poi.detourDistanceMeters,
                        detourMeters = detourMeters ?: poi.detourMeters
                    )
                }
                chosenRoute = detourRoute
                chosenWaypoints = detourRoute.waypoints.ifEmpty { detourWaypoints }
                splitIdx = detourSplitIdx
                overlapPct = detourOverlapPct
                return true
            }

            val appliedAll = tryApplyDetours(worthyDetours)
            if (!appliedAll && worthyDetours.size > 1) {
                val topDetour = worthyDetours.maxByOrNull { (poi, _) ->
                    val (distKm, _) = distanceToPolylineKm(poi.latitude, poi.longitude, baseRoutePoints)
                    evaluatePoiWorthiness(poi, distKm, maxCorridorKm).score
                }
                if (topDetour != null) {
                    tryApplyDetours(listOf(topDetour))
                }
            }
        }

        val finalScenicPool = if (chosenStops.isNotEmpty()) {
            (chosenStops + corridorPool).distinctBy { "${it.id}_${it.latitude}_${it.longitude}" }
        } else {
            corridorPool
        }

        return Result.success(
            finalizeRoundtripOption(
                route = chosenRoute,
                initialWaypoints = chosenWaypoints,
                initialStops = chosenStops,
                scenicCandidates = finalScenicPool,
                directionLabel = dirLabel,
                targetKm = targetKm,
                mainDestination = null,
                outboundSplitIndex = splitIdx,
                routeTitle = routeName
            )
        )
    }

    private suspend fun harvestRouteCorridorPois(
        routePoints: List<RoutePoint>,
        maxCorridorKm: Double
    ): List<PoiResultItem> = withContext(Dispatchers.IO) {
        if (routePoints.size < 2) return@withContext emptyList()
        val sampleCount = minOf(5, routePoints.size)
        val queryRadiusM = (maxCorridorKm * 1800.0).roundToInt().coerceIn(3_000, 25_000)
        val categories = setOf(
            OsmPoiCategory.VIEWPOINT,
            OsmPoiCategory.SIGHTS,
            OsmPoiCategory.CAFE,
            OsmPoiCategory.RESTAURANT
        )
        val collected = mutableListOf<PoiResultItem>()
        for (i in 1..sampleCount) {
            val idx = ((i.toDouble() / (sampleCount + 1)) * routePoints.lastIndex)
                .roundToInt()
                .coerceIn(0, routePoints.lastIndex)
            val pt = routePoints[idx]
            if (!isValidCoord(pt.latitude, pt.longitude)) continue
            collected += osmSearchClient.getCachedPoisInRadius(
                categories = categories,
                centerLat = pt.latitude,
                centerLon = pt.longitude,
                radiusMeters = queryRadiusM,
                limit = 40
            )
        }
        OsmFreeSearchClient.mergeAndDeduplicatePois(collected, sortByDetour = false)
    }

    private fun finalizeRoundtripOption(
        route: ComputedRoute,
        initialWaypoints: List<RouteWaypoint>,
        initialStops: List<PoiResultItem>,
        scenicCandidates: List<PoiResultItem>,
        directionLabel: String,
        targetKm: Int,
        mainDestination: RouteWaypoint?,
        outboundSplitIndex: Int,
        routeTitle: String
    ): RoundtripOption {
        val totalDistKm = route.distanceMeters / 1000.0
        val ridingMin = (route.durationSeconds / 60.0).roundToInt().coerceAtLeast(1)
        val effectiveSplit = if (outboundSplitIndex in 1 until route.points.lastIndex) {
            outboundSplitIndex
        } else {
            LoopOverlapAnalyzer.findOutboundSplitIndex(
                points = route.points,
                anchorLat = mainDestination?.latitude,
                anchorLon = mainDestination?.longitude
            )
        }
        val overlapPct = LoopOverlapAnalyzer.computeOutboundReturnOverlapPercent(
            points = route.points,
            splitIndex = effectiveSplit
        )

        val mainDestStop = mainDestination?.let { dest ->
            val cumDist = RouteTerrainClassifier.buildCumulativeDistances(route.points)
            val splitDistKm = cumDist.getOrElse(effectiveSplit) { route.distanceMeters * 0.5 } / 1000.0
            val frac = if (totalDistKm > 0.0) (splitDistKm / totalDistKm).coerceIn(0.0, 1.0) else 0.5
            RouteStop(
                id = dest.id.ifBlank { "main_destination" },
                name = dest.name.ifBlank { "Destination" },
                lat = dest.latitude,
                lng = dest.longitude,
                category = RouteStopCategory.DESTINATION,
                triggerType = RouteStopTriggerType.DESTINATION,
                reason = "Main destination",
                distanceFromStartKm = splitDistKm,
                etaMin = (ridingMin * frac).roundToInt(),
                suggestedBreakMin = 20,
                isPlannedStop = true
            )
        }

        val (stops, legs) = FatigueStopInjectionService.injectFatigueAndHighlightStops(
            points = route.points,
            totalRidingDurationMin = ridingMin,
            terrainSegments = route.terrainSegments,
            candidatePois = scenicCandidates,
            mainDestination = mainDestStop,
            startName = "Start",
            finishName = "Return to Start",
            outboundSplitIndex = effectiveSplit
        )

        val plannedStops = stops.filter { it.isPlannedStop }
        val highlightStops = stops.filter { !it.isPlannedStop }
        val totalBreakMin = plannedStops.sumOf { it.suggestedBreakMin.coerceAtLeast(0) }
        val returnCorridorHint = stops
            .firstOrNull { it.triggerType == RouteStopTriggerType.FATIGUE_RULE }
            ?.name
        val highlights = RouteHighlightExtractor.extractHighlights(
            plannedStops = plannedStops,
            highlightStops = highlightStops,
            totalDistanceKm = totalDistKm,
            ridingDurationMin = ridingMin,
            overlapPercentage = overlapPct,
            curveCount = route.curveCount,
            mainDestinationName = mainDestination?.name?.takeIf { it.isNotBlank() },
            returnCorridorHint = returnCorridorHint
        )

        val plannedRoute = PlannedRoute(
            id = route.routeId,
            title = routeTitle,
            polyline = route.points,
            totalDistanceKm = totalDistKm,
            ridingDurationMin = ridingMin,
            totalDurationMin = ridingMin + totalBreakMin,
            overlapPercentage = overlapPct,
            outboundSplitPointIndex = effectiveSplit,
            highlights = highlights,
            legs = legs,
            stops = stops,
            mainDestinationName = mainDestination?.name?.takeIf { it.isNotBlank() }
        )

        // Include snapped fatigue stops in scenicStops and waypoints for map/list consistency
        val mergedScenicStops = (initialStops + stops.mapNotNull { stop ->
            scenicCandidates.firstOrNull { poi ->
                GeoUtils.distanceMeters(poi.latitude, poi.longitude, stop.lat, stop.lng) < 50.0
            } ?: if (stop.triggerType == RouteStopTriggerType.FATIGUE_RULE) {
                PoiResultItem(
                    id = stop.id,
                    name = stop.name,
                    category = stop.category.name,
                    address = stop.reason,
                    latitude = stop.lat,
                    longitude = stop.lng,
                    source = PoiLayerSource.OSM_FREE_SEARCH
                )
            } else {
                null
            }
        }).distinctBy { "${it.id}_${it.latitude}_${it.longitude}" }

        val mergedWaypoints = mergeFatigueStopWaypoints(initialWaypoints, plannedStops)

        return RoundtripOption(
            route = route,
            waypoints = mergedWaypoints,
            scenicStops = mergedScenicStops,
            directionLabel = directionLabel,
            targetDistanceKm = targetKm,
            plannedRoute = plannedRoute
        )
    }

    private fun mergeFatigueStopWaypoints(
        baseWaypoints: List<RouteWaypoint>,
        plannedStops: List<RouteStop>
    ): List<RouteWaypoint> {
        val fatigueWps = plannedStops
            .filter { it.triggerType == RouteStopTriggerType.FATIGUE_RULE }
            .filter { stop ->
                baseWaypoints.none { wp ->
                    GeoUtils.distanceMeters(wp.latitude, wp.longitude, stop.lat, stop.lng) < 150.0
                }
            }
            .map { stop ->
                RouteWaypoint(
                    id = stop.id,
                    latitude = stop.lat,
                    longitude = stop.lng,
                    name = stop.name,
                    isShapingPoint = false,
                    iconCategory = stop.category.name
                )
            }
        if (fatigueWps.isEmpty() || baseWaypoints.size < 2) return baseWaypoints
        return baseWaypoints.dropLast(1) + fatigueWps + baseWaypoints.last()
    }

    private fun combineOutboundAndReturnRoutes(
        outbound: ComputedRoute,
        returnRoute: ComputedRoute,
        routeName: String
    ): ComputedRoute {
        val combinedPoints = mutableListOf<RoutePoint>()
        combinedPoints.addAll(outbound.points)
        val baseOffset: Int
        if (returnRoute.points.isNotEmpty()) {
            val lastOut = combinedPoints.lastOrNull()
            val firstRet = returnRoute.points.first()
            if (lastOut != null && GeoUtils.distanceMeters(
                    lastOut.latitude, lastOut.longitude,
                    firstRet.latitude, firstRet.longitude
                ) < 5.0
            ) {
                baseOffset = combinedPoints.lastIndex.coerceAtLeast(0)
                combinedPoints.addAll(returnRoute.points.drop(1))
            } else {
                baseOffset = combinedPoints.size
                combinedPoints.addAll(returnRoute.points)
            }
        } else {
            baseOffset = combinedPoints.size
        }

        val maxIdx = combinedPoints.lastIndex.coerceAtLeast(0)
        val combinedSegments = mutableListOf<RouteTerrainSegment>()
        combinedSegments.addAll(outbound.terrainSegments)
        for (seg in returnRoute.terrainSegments) {
            val s = (baseOffset + seg.startPointIndex).coerceIn(0, maxIdx)
            val e = (baseOffset + seg.endPointIndex).coerceIn(0, maxIdx)
            if (e > s) {
                combinedSegments.add(seg.copy(startPointIndex = s, endPointIndex = e))
            }
        }
        val mergedTerrain = RouteTerrainClassifier.mergeAdjacentSegments(combinedSegments)
        val terrainBreakdown = if (mergedTerrain.isNotEmpty()) {
            RouteTerrainClassifier.summarizeBreakdown(mergedTerrain)
        } else {
            outbound.terrainBreakdown
        }

        val combinedWaypoints = if (returnRoute.waypoints.size > 1) {
            outbound.waypoints + returnRoute.waypoints.drop(1)
        } else {
            outbound.waypoints
        }

        val combinedInstructions = mutableListOf<RouteInstruction>()
        for (inst in outbound.instructions) {
            if (returnRoute.instructions.isNotEmpty() && inst.turnType == "ARRIVE") continue
            combinedInstructions.add(inst.copy(index = combinedInstructions.size))
        }
        for (inst in returnRoute.instructions) {
            if (inst.turnType == "DEPART") continue
            combinedInstructions.add(
                inst.copy(
                    index = combinedInstructions.size,
                    distanceFromStartMeters = outbound.distanceMeters + inst.distanceFromStartMeters
                )
            )
        }

        val allScenicNames = (outbound.scenicPoiNames + returnRoute.scenicPoiNames)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        return outbound.copy(
            routeId = UUID.randomUUID().toString(),
            name = routeName,
            waypoints = combinedWaypoints,
            points = combinedPoints,
            legs = outbound.legs + returnRoute.legs,
            instructions = combinedInstructions,
            distanceMeters = outbound.distanceMeters + returnRoute.distanceMeters,
            durationSeconds = (outbound.durationSeconds + returnRoute.durationSeconds).coerceAtLeast(1L),
            elevationGainMeters = outbound.elevationGainMeters + returnRoute.elevationGainMeters,
            encodedPolyline = PolylineCodec.encode(combinedPoints),
            terrainSegments = mergedTerrain,
            terrainBreakdown = terrainBreakdown,
            curveCount = (outbound.curveCount + returnRoute.curveCount).takeIf { it > 0 }
                ?: RouteDurationEstimator.countCurves(combinedPoints),
            scenicPoiCount = allScenicNames.size,
            scenicPoiNames = allScenicNames,
            borderAnalysis = routePlannerEngine.borderDetector.analyzeRoute(combinedPoints, combinedWaypoints)
        )
    }

    private fun selectScenicAnchorPoi(
        startLat: Double,
        startLon: Double,
        targetKm: Int,
        bearingDeg: Double,
        candidates: List<PoiResultItem>,
        borderDetector: BorderCrossingDetector,
        allowedCountryCodes: Set<String>,
        avoidBorders: Boolean
    ): PoiResultItem? {
        val idealKm = targetKm * 0.42
        val minKm = targetKm * 0.25
        val maxKm = targetKm * 0.52
        var bestPoi: PoiResultItem? = null
        var bestScore = Double.NEGATIVE_INFINITY
        val enforceCountry = avoidBorders && allowedCountryCodes.size == 1

        for (poi in candidates) {
            if (!isValidCoord(poi.latitude, poi.longitude)) continue
            val distKm = GeoUtils.distanceMeters(startLat, startLon, poi.latitude, poi.longitude) / 1000.0
            if (distKm !in minKm..maxKm) continue

            val poiBearing = GeoUtils.bearingDeg(startLat, startLon, poi.latitude, poi.longitude)
            val angleDiff = abs(GeoUtils.angleDiffDeg(bearingDeg, poiBearing))
            if (angleDiff > 70.0) continue

            if (enforceCountry) {
                val code = borderDetector.detectCountry(poi.latitude, poi.longitude)?.code
                if (code != null && code !in allowedCountryCodes) continue
            }

            val distPenalty = abs(distKm - idealKm) * 1.5
            val anglePenalty = angleDiff * 0.2
            val rank = scoreScenicPoi(poi) - distPenalty - anglePenalty
            if (rank > bestScore) {
                bestScore = rank
                bestPoi = poi
            }
        }
        return bestPoi
    }

    private fun findBestPoiNearCoord(
        lat: Double,
        lon: Double,
        candidates: List<PoiResultItem>,
        maxRadiusKm: Double,
        excludeIds: Set<String>,
        borderDetector: BorderCrossingDetector,
        allowedCountryCodes: Set<String>,
        avoidBorders: Boolean
    ): PoiResultItem? {
        var best: PoiResultItem? = null
        var bestRank = Double.NEGATIVE_INFINITY
        val enforceCountry = avoidBorders && allowedCountryCodes.size == 1

        for (poi in candidates) {
            if (!isValidCoord(poi.latitude, poi.longitude)) continue
            if (poi.id in excludeIds) continue
            val distKm = GeoUtils.distanceMeters(lat, lon, poi.latitude, poi.longitude) / 1000.0
            if (distKm > maxRadiusKm) continue
            if (enforceCountry) {
                val code = borderDetector.detectCountry(poi.latitude, poi.longitude)?.code
                if (code != null && code !in allowedCountryCodes) continue
            }
            val rank = scoreScenicPoi(poi) - distKm * 4.0
            if (rank > bestRank) {
                bestRank = rank
                best = poi
            }
        }
        return best
    }

    private fun repelViaPointsFromNogos(
        vias: List<Pair<Double, Double>>,
        nogos: List<NogoZone>,
        startWp: RouteWaypoint,
        destWp: RouteWaypoint,
        sideSign: Double
    ): List<Pair<Double, Double>> {
        if (nogos.isEmpty()) return vias
        val perpBearing = normalizeBearing(
            GeoUtils.bearingDeg(destWp.latitude, destWp.longitude, startWp.latitude, startWp.longitude) +
                if (sideSign >= 0.0) 90.0 else -90.0
        )
        return vias.map { (lat, lon) ->
            var curLat = lat
            var curLon = lon
            for (zone in nogos) {
                val d = GeoUtils.distanceMeters(curLat, curLon, zone.latitude, zone.longitude)
                if (d < zone.radiusMeters + 500.0) {
                    val pushKm = ((zone.radiusMeters + 1_200.0 - d) / 1000.0).coerceAtLeast(1.5)
                    val pushed = offsetLatLon(curLat, curLon, pushKm, perpBearing)
                    curLat = pushed.first
                    curLon = pushed.second
                }
            }
            curLat to curLon
        }
    }

    private fun offroadSortScore(route: ComputedRoute): Float =
        route.terrainBreakdown.offroadShare() + route.terrainBreakdown.hardOffroadShare() * 0.35f

    private fun alternateReturnStyle(style: RoutePreviewStyle): RoutePreviewStyle = when (style) {
        RoutePreviewStyle.CURVY -> RoutePreviewStyle.NICEST
        RoutePreviewStyle.NICEST -> RoutePreviewStyle.EXTRA_CURVY
        RoutePreviewStyle.ADVENTURE -> RoutePreviewStyle.GRAVEL_EXPLORER
        RoutePreviewStyle.MOSTLY_ENDURO -> RoutePreviewStyle.HARD_ENDURO
        RoutePreviewStyle.HARD_ENDURO -> RoutePreviewStyle.MOSTLY_ENDURO
        else -> RoutePreviewStyle.NICEST
    }

    private fun estimatedAvgSpeedKmh(style: RoundtripStyle): Double = when (style) {
        RoundtripStyle.CURVY -> 56.0
        RoundtripStyle.SCENIC -> 52.0
        RoundtripStyle.ADVENTURE -> 44.0
        RoundtripStyle.ENDURO -> 30.0
    }

    private suspend fun harvestScenicPois(
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int
    ): List<PoiResultItem> = withContext(Dispatchers.IO) {
        val cacheKey = harvestCacheKey(centerLat, centerLon, radiusMeters)
        val now = System.currentTimeMillis()
        synchronized(harvestCacheLock) {
            harvestCache[cacheKey]?.let { cached ->
                if ((now - cached.timestampMs) < HARVEST_CACHE_TTL_MS) {
                    return@withContext cached.items
                }
            }
        }

        val searchRadiusM = radiusMeters.coerceIn(12_000, 50_000)
        val allCollected = mutableListOf<PoiResultItem>()
        allCollected += osmSearchClient.getCachedPoisInRadius(
            categories = setOf(OsmPoiCategory.VIEWPOINT, OsmPoiCategory.SIGHTS, OsmPoiCategory.CAFE),
            centerLat = centerLat,
            centerLon = centerLon,
            radiusMeters = searchRadiusM,
            limit = 80
        )

        var vpList: List<PoiResultItem> = emptyList()
        var sgList: List<PoiResultItem> = emptyList()
        var cfList: List<PoiResultItem> = emptyList()
        var ovList: List<PoiResultItem> = emptyList()

        coroutineScope {
            val viewpointsJob = async {
                harvestCategorySafe(OsmPoiCategory.VIEWPOINT, centerLat, centerLon, searchRadiusM, limit = 40)
            }
            val sightsJob = async {
                harvestCategorySafe(OsmPoiCategory.SIGHTS, centerLat, centerLon, searchRadiusM, limit = 40)
            }
            val cafesJob = async {
                harvestCategorySafe(OsmPoiCategory.CAFE, centerLat, centerLon, searchRadiusM, limit = 25)
            }

            val scenicOverpassJob = async {
                if (!osmSearchClient.isOnlineAllowedProvider()) {
                    emptyList()
                } else {
                    try {
                        val query = buildScenicOverpassQuery(centerLat, centerLon, radiusMeters)
                        val raw = executeOverpassParallelRace(query)
                        if (!raw.isNullOrBlank()) {
                            parseScenicOverpassResponse(raw, centerLat, centerLon)
                        } else {
                            emptyList()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }

            vpList = viewpointsJob.await()
            sgList = sightsJob.await()
            cfList = cafesJob.await()
            ovList = scenicOverpassJob.await()
            allCollected += vpList
            allCollected += sgList
            allCollected += cfList
            allCollected += ovList
        }

        val merged = OsmFreeSearchClient.mergeAndDeduplicatePois(allCollected, sortByDetour = false)
        if (merged.isNotEmpty()) {
            val toCache = LinkedHashMap<OsmPoiCategory, MutableList<PoiResultItem>>()
            if (vpList.isNotEmpty()) toCache.getOrPut(OsmPoiCategory.VIEWPOINT) { mutableListOf() } += vpList
            if (sgList.isNotEmpty()) toCache.getOrPut(OsmPoiCategory.SIGHTS) { mutableListOf() } += sgList
            if (cfList.isNotEmpty()) toCache.getOrPut(OsmPoiCategory.CAFE) { mutableListOf() } += cfList
            for (item in ovList) {
                val cat = when (item.category) {
                    "Viewpoint", "Peak / Pass" -> OsmPoiCategory.VIEWPOINT
                    else -> OsmPoiCategory.SIGHTS
                }
                toCache.getOrPut(cat) { mutableListOf() }.add(item)
            }
            if (toCache.isNotEmpty()) {
                osmSearchClient.importPoisToCache(
                    poisByCategory = toCache.mapValues { (_, list) ->
                        OsmFreeSearchClient.mergeAndDeduplicatePois(list, sortByDetour = false)
                    },
                    centerLat = centerLat,
                    centerLon = centerLon,
                    radiusMeters = searchRadiusM
                )
            }
            synchronized(harvestCacheLock) {
                harvestCache[cacheKey] = ScenicHarvestCacheEntry(merged, System.currentTimeMillis())
            }
        }
        merged
    }

    private suspend fun harvestCategorySafe(
        category: OsmPoiCategory,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        limit: Int
    ): List<PoiResultItem> = try {
        osmSearchClient.searchCategoryNoKey(
            category = category,
            centerLat = centerLat,
            centerLon = centerLon,
            radiusMeters = radiusMeters,
            limit = limit
        ).getOrDefault(emptyList())
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    private suspend fun executeOverpassParallelRace(overpassQuery: String): String? {
        if (!osmSearchClient.isOnlineAllowedProvider() || OsmFreeSearchClient.OVERPASS_MIRRORS.isEmpty()) {
            return null
        }
        return coroutineScope {
            val winner = CompletableDeferred<String?>()
            val activeCalls = Collections.synchronizedList(mutableListOf<Call>())
            val remaining = AtomicInteger(OsmFreeSearchClient.OVERPASS_MIRRORS.size)

            val jobs = OsmFreeSearchClient.OVERPASS_MIRRORS.map { mirrorUrl ->
                launch(Dispatchers.IO) {
                    try {
                        if (winner.isCompleted) return@launch
                        val body = FormBody.Builder().add("data", overpassQuery).build()
                        val req = Request.Builder()
                            .url(mirrorUrl)
                            .header("User-Agent", OsmFreeSearchClient.USER_AGENT)
                            .header("Accept", "*/*")
                            .post(body)
                            .build()
                        val call = httpClient.newCall(req)
                        activeCalls.add(call)
                        if (winner.isCompleted) {
                            call.cancel()
                            return@launch
                        }
                        call.execute().use { resp ->
                            if (resp.isSuccessful) {
                                val payload = resp.body?.string().orEmpty()
                                if (payload.contains("\"elements\"") && winner.complete(payload)) {
                                    synchronized(activeCalls) {
                                        activeCalls.forEach { other ->
                                            if (other !== call) other.cancel()
                                        }
                                    }
                                }
                            }
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                    } finally {
                        if (remaining.decrementAndGet() == 0 && !winner.isCompleted) {
                            winner.complete(null)
                        }
                    }
                }
            }

            try {
                val result = winner.await()
                synchronized(activeCalls) { activeCalls.forEach { it.cancel() } }
                jobs.forEach { it.cancel() }
                result
            } catch (t: Throwable) {
                synchronized(activeCalls) { activeCalls.forEach { it.cancel() } }
                jobs.forEach { it.cancel() }
                throw t
            }
        }
    }

    companion object {
        const val DISTANCE_TOLERANCE_FRACTION = 0.50
        const val WORTHY_POI_MIN_SCORE = 42.0

        private const val EARTH_RADIUS_KM = 6_371.0
        private const val HARVEST_CACHE_TTL_MS = 900_000L
        private const val TORTUOSITY_DIVISOR = 8.4

        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        private val COMPASS_LABELS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        private val DIRECTION_SEED_OFFSETS = listOf(0.0, 18.0, -18.0, 30.0, -30.0)
        private val GENERIC_POI_NAMES = setOf(
            "viewpoint", "cafe", "café", "restaurant", "sights", "sight",
            "attraction", "poi", "point of interest", "food", "fuel", "parking"
        )
        private val UTILITY_POI_REGEX = Regex("\\b(atm|fuel|parking|hospital|clinic|pharmacy|repair|supermarket)\\b")

        fun isWithinDistanceTolerance(
            actualKm: Double,
            targetKm: Int,
            toleranceFraction: Double = DISTANCE_TOLERANCE_FRACTION
        ): Boolean {
            if (!actualKm.isFinite() || actualKm <= 0.0 || targetKm <= 0) return false
            if (!toleranceFraction.isFinite() || toleranceFraction < 0.0) return false
            val minKm = targetKm * (1.0 - toleranceFraction)
            val maxKm = targetKm * (1.0 + toleranceFraction)
            return actualKm in minKm..maxKm
        }

        /**
         * Builds a true circular polygon `[Start, CirclePt1, CirclePt2, CirclePt3, (CirclePt4 for >= 120 km), Return to Start]`
         * around the offset circle center at [directionBearingDeg] with evenly spaced vertices
         * (90°/180°/270° or 72°/144°/216°/288° clockwise or counter-clockwise), nudged inside
         * [allowedCountryCodes] when border avoidance is active.
         */
        fun buildCircularLoopWaypoints(
            startLat: Double,
            startLon: Double,
            targetDistanceKm: Int,
            directionBearingDeg: Double,
            loopRadiusKm: Double = computeTargetLoopRadiusKm(targetDistanceKm),
            clockwise: Boolean = true,
            borderDetector: BorderCrossingDetector? = null,
            allowedCountryCodes: Set<String> = emptySet()
        ): List<RouteWaypoint> {
            val clampedKm = clampTargetDistanceKm(targetDistanceKm)
            val safeRadiusKm = (if (loopRadiusKm.isFinite() && loopRadiusKm > 0.0) {
                loopRadiusKm
            } else {
                computeTargetLoopRadiusKm(clampedKm)
            }).coerceAtLeast(1.8)
            val (centerLat, centerLon) = offsetLatLon(startLat, startLon, safeRadiusKm, directionBearingDeg)
            val vertexCount = if (clampedKm >= 120) 4 else 3
            val startBearingFromCenter = normalizeBearing(directionBearingDeg + 180.0)
            val stepDeg = 360.0 / (vertexCount + 1)
            val dirSign = if (clockwise) 1.0 else -1.0
            val enforceCountry = borderDetector != null && allowedCountryCodes.size == 1

            return buildList(vertexCount + 2) {
                add(
                    RouteWaypoint(
                        id = "roundtrip_start",
                        latitude = startLat,
                        longitude = startLon,
                        name = "Start",
                        isShapingPoint = false
                    )
                )
                for (i in 1..vertexCount) {
                    val vertexBearing = normalizeBearing(startBearingFromCenter + dirSign * stepDeg * i)
                    val (rawLat, rawLon) = offsetLatLon(centerLat, centerLon, safeRadiusKm, vertexBearing)
                    val (ptLat, ptLon) = if (enforceCountry) {
                        nudgeInsideAllowedCountry(
                            startLat = startLat,
                            startLon = startLon,
                            targetLat = rawLat,
                            targetLon = rawLon,
                            borderDetector = borderDetector!!,
                            allowedCountryCodes = allowedCountryCodes
                        )
                    } else {
                        rawLat to rawLon
                    }
                    add(
                        RouteWaypoint(
                            id = "roundtrip_circle_$i",
                            latitude = ptLat,
                            longitude = ptLon,
                            name = "Loop Point $i",
                            isShapingPoint = true
                        )
                    )
                }
                add(
                    RouteWaypoint(
                        id = "roundtrip_return",
                        latitude = startLat,
                        longitude = startLon,
                        name = "Return to Start",
                        isShapingPoint = false
                    )
                )
            }
        }

        /**
         * Returns `(minDistanceKm, closestPointIndex)` from `([lat], [lon])` to [polyline],
         * subsampling gracefully with local full-resolution refinement when `polyline.size > 600`.
         */
        fun distanceToPolylineKm(
            lat: Double,
            lon: Double,
            polyline: List<RoutePoint>
        ): Pair<Double, Int> {
            if (!lat.isFinite() || !lon.isFinite() || polyline.isEmpty()) {
                return Double.MAX_VALUE to -1
            }
            if (polyline.size == 1) {
                val distKm = GeoUtils.distanceMeters(lat, lon, polyline[0].latitude, polyline[0].longitude) / 1000.0
                return distKm to 0
            }
            if (polyline.size <= 600) {
                val (distMeters, idx) = GeoUtils.minDistanceToPolylineMeters(lat, lon, polyline)
                return (distMeters / 1000.0) to idx.coerceIn(0, polyline.lastIndex)
            }

            val step = (polyline.size + 499) / 500
            val sampledIndices = ArrayList<Int>(502)
            var idx = 0
            while (idx < polyline.size) {
                sampledIndices.add(idx)
                idx += step
            }
            if (sampledIndices.last() != polyline.lastIndex) {
                sampledIndices.add(polyline.lastIndex)
            }
            val sampledPoints = sampledIndices.map { polyline[it] }
            val (_, coarseSampledIdx) = GeoUtils.minDistanceToPolylineMeters(lat, lon, sampledPoints)
            val approxOrigIdx = sampledIndices.getOrElse(coarseSampledIdx) { 0 }
            val windowStart = (approxOrigIdx - step * 2).coerceAtLeast(0)
            val windowEnd = (approxOrigIdx + step * 2).coerceAtMost(polyline.lastIndex)
            val (refinedMeters, localIdx) = GeoUtils.minDistanceToPolylineMeters(
                lat,
                lon,
                polyline.subList(windowStart, windowEnd + 1)
            )
            return (refinedMeters / 1000.0) to (windowStart + localIdx).coerceIn(0, polyline.lastIndex)
        }

        /**
         * Evaluates whether a POI near the circular route is worthy of a short detour.
         */
        fun evaluatePoiWorthiness(
            poi: PoiResultItem,
            distanceToRouteKm: Double,
            maxCorridorKm: Double
        ): WorthyPoiDecision {
            if (!isValidCoord(poi.latitude, poi.longitude)) {
                return WorthyPoiDecision(
                    isWorthy = false,
                    score = 0.0,
                    distanceToRouteKm = distanceToRouteKm,
                    reason = "Invalid coordinates"
                )
            }
            if (!distanceToRouteKm.isFinite() || distanceToRouteKm < 0.0 ||
                !maxCorridorKm.isFinite() || maxCorridorKm <= 0.0 ||
                distanceToRouteKm > maxCorridorKm
            ) {
                return WorthyPoiDecision(
                    isWorthy = false,
                    score = 0.0,
                    distanceToRouteKm = distanceToRouteKm,
                    reason = "Outside route corridor"
                )
            }

            val trimmedName = poi.name.trim()
            val trimmedCategory = poi.category.trim()
            if (trimmedName.isBlank() ||
                (trimmedCategory.isNotEmpty() && trimmedName.equals(trimmedCategory, ignoreCase = true)) ||
                trimmedName.lowercase(Locale.ROOT) in GENERIC_POI_NAMES
            ) {
                return WorthyPoiDecision(
                    isWorthy = false,
                    score = 0.0,
                    distanceToRouteKm = distanceToRouteKm,
                    reason = "Generic or unnamed POI"
                )
            }

            val catAndName = buildString {
                append(poi.category).append(' ')
                append(poi.name).append(' ')
                append(poi.localName).append(' ')
                append(poi.englishName.orEmpty())
            }.lowercase(Locale.ROOT)
            if (UTILITY_POI_REGEX.containsMatchIn(catAndName)) {
                return WorthyPoiDecision(
                    isWorthy = false,
                    score = 0.0,
                    distanceToRouteKm = distanceToRouteKm,
                    reason = "Utility POI excluded"
                )
            }

            val fullDescriptor = buildString {
                append(catAndName).append(' ')
                append(poi.description.orEmpty())
            }.lowercase(Locale.ROOT)

            val baseScore = scoreScenicPoi(poi)
            val proximityBonus = (1.0 - (distanceToRouteKm / maxCorridorKm).coerceIn(0.0, 1.0)) * 15.0
            val totalScore = baseScore + proximityBonus
            val ratingQualifies = poi.rating != null && poi.rating.isFinite() &&
                poi.rating >= 4.3 && baseScore >= 32.0
            val isWorthy = baseScore >= WORTHY_POI_MIN_SCORE || ratingQualifies
            val reason = deriveWorthyPoiReason(fullDescriptor, isWorthy)
            return WorthyPoiDecision(
                isWorthy = isWorthy,
                score = totalScore,
                distanceToRouteKm = distanceToRouteKm,
                reason = reason
            )
        }

        private fun deriveWorthyPoiReason(descriptor: String, isWorthy: Boolean): String {
            if (!isWorthy) return "Score below scenic threshold"
            return when {
                containsAny(descriptor, "viewpoint", "lookout", "panorama", "scenic", "vyhliad", "rozhľad", "rozhlad") ->
                    "Scenic viewpoint"
                containsAny(descriptor, "waterfall", "vodopád", "vodopad", "cascade", "gorge", "canyon", "tiesňava", "roklina") ->
                    "Waterfall / gorge"
                containsAny(descriptor, "castle", "fortress", "chateau", "citadel", "ruins", "ruin", "hrad", "zámok", "zamok", "zrúcanina", "zrucanina") ->
                    "Historic castle"
                containsAny(
                    descriptor,
                    "temple", "wat", "shrine", "sanctuary", "place_of_worship", "place of worship",
                    "monastery", "abbey", "pagoda", "cathedral", "basilica", "church", "chapel",
                    "mosque", "kláštor", "klastor", "kostol", "chrám", "chram", "kaplnka"
                ) ->
                    "Temple / shrine"
                containsAny(descriptor, "peak", "mountain", "pass", "saddle", "volcano", "ridge", "sedlo", "štít", "stit", "vrch") ->
                    "Mountain pass / peak"
                else ->
                    "Top-rated scenic stop"
            }
        }

        /**
         * Evaluates [candidates] along [routePoints], filters out POIs too close to start or across borders,
         * greedily selects up to [maxStops] highest-scoring worthy POIs with spacing, and returns them
         * sorted by ascending `closestPointIndex` along the route.
         */
        fun selectWorthyRouteDetourPois(
            routePoints: List<RoutePoint>,
            routeDistanceKm: Double,
            startLat: Double,
            startLon: Double,
            candidates: List<PoiResultItem>,
            maxCorridorKm: Double,
            maxStops: Int,
            borderDetector: BorderCrossingDetector? = null,
            allowedCountryCodes: Set<String> = emptySet(),
            avoidBorders: Boolean = false
        ): List<Pair<PoiResultItem, Int>> {
            if (routePoints.size < 2 || maxStops <= 0 || candidates.isEmpty() ||
                !isValidCoord(startLat, startLon) || !maxCorridorKm.isFinite() || maxCorridorKm <= 0.0
            ) {
                return emptyList()
            }

            val safeRouteKm = if (routeDistanceKm.isFinite() && routeDistanceKm > 0.0) routeDistanceKm else 0.0
            val minStartDistKm = maxOf(2.5, safeRouteKm * 0.06)
            val minInterStopKm = maxOf(4.0, safeRouteKm * 0.14)
            val enforceCountry = avoidBorders && borderDetector != null && allowedCountryCodes.size == 1
            val startPolygonLoaded = enforceCountry && borderDetector?.detectCountry(startLat, startLon) != null

            data class WorthyCandidate(
                val poi: PoiResultItem,
                val closestIdx: Int,
                val score: Double
            )

            val seenKeys = HashSet<String>()
            val worthyList = mutableListOf<WorthyCandidate>()

            for (poi in candidates) {
                if (!isValidCoord(poi.latitude, poi.longitude)) continue
                val key = poi.id.ifBlank { "${poi.latitude}_${poi.longitude}_${poi.name}" }
                if (!seenKeys.add(key)) continue

                val distFromStartKm = GeoUtils.distanceMeters(startLat, startLon, poi.latitude, poi.longitude) / 1000.0
                if (!distFromStartKm.isFinite() || distFromStartKm < minStartDistKm) continue

                if (enforceCountry) {
                    val detectedCode = borderDetector!!.detectCountry(poi.latitude, poi.longitude)?.code
                    if (detectedCode != null && detectedCode !in allowedCountryCodes) continue
                    if (startPolygonLoaded && detectedCode == null) continue
                }

                val (distToRouteKm, closestIdx) = distanceToPolylineKm(poi.latitude, poi.longitude, routePoints)
                if (closestIdx < 0) continue

                val decision = evaluatePoiWorthiness(poi, distToRouteKm, maxCorridorKm)
                if (!decision.isWorthy) continue

                worthyList.add(WorthyCandidate(poi, closestIdx, decision.score))
            }

            if (worthyList.isEmpty()) return emptyList()

            val picked = mutableListOf<WorthyCandidate>()
            for (cand in worthyList.sortedByDescending { it.score }) {
                if (picked.size >= maxStops) break
                val tooCloseToPicked = picked.any { existing ->
                    (GeoUtils.distanceMeters(
                        existing.poi.latitude, existing.poi.longitude,
                        cand.poi.latitude, cand.poi.longitude
                    ) / 1000.0) < minInterStopKm
                }
                if (tooCloseToPicked) continue
                picked.add(cand)
            }

            return picked.sortedBy { it.closestIdx }.map { it.poi to it.closestIdx }
        }

        /**
         * Inserts worthy detour POIs into [baseWaypoints] ordered along [routePoints], dropping any
         * intermediate shaping point within a loop-scaled radius (`0.5..3.0` km) of an inserted POI
         * while preserving monotonic loop ordering across shaping waypoints.
         */
        fun insertDetourPoisIntoCircularWaypoints(
            baseWaypoints: List<RouteWaypoint>,
            routePoints: List<RoutePoint>,
            detourPoisWithIndex: List<Pair<PoiResultItem, Int>>,
            loopRadiusKm: Double? = null
        ): List<RouteWaypoint> {
            if (baseWaypoints.size < 2 || detourPoisWithIndex.isEmpty()) return baseWaypoints
            val startWp = baseWaypoints.first()
            val endWp = baseWaypoints.last()
            val intermediateWps = if (baseWaypoints.size > 2) {
                baseWaypoints.subList(1, baseWaypoints.lastIndex)
            } else {
                emptyList()
            }

            val effectiveLoopRadiusKm = if (loopRadiusKm != null && loopRadiusKm.isFinite() && loopRadiusKm > 0.0) {
                loopRadiusKm
            } else {
                val maxWpDistKm = baseWaypoints.maxOfOrNull {
                    GeoUtils.distanceMeters(startWp.latitude, startWp.longitude, it.latitude, it.longitude) / 1000.0
                } ?: 0.0
                val maxPtDistKm = routePoints.maxOfOrNull {
                    GeoUtils.distanceMeters(startWp.latitude, startWp.longitude, it.latitude, it.longitude) / 1000.0
                } ?: 0.0
                maxOf(maxWpDistKm, maxPtDistKm) / 2.0
            }
            val dropRadiusKm = minOf(3.0, maxOf(0.5, effectiveLoopRadiusKm * 0.35))

            data class IndexedWaypoint(
                val waypoint: RouteWaypoint,
                val routeIndex: Int,
                val sequenceOrder: Int,
                val sortGroup: Int
            )

            val merged = mutableListOf<IndexedWaypoint>()
            val maxRouteIdx = (routePoints.size - 1).coerceAtLeast(0)
            val interiorMinIdx = if (routePoints.size > 2) 1 else 0
            val interiorMaxIdx = if (routePoints.size > 2) maxRouteIdx - 1 else maxRouteIdx

            val cumDist = if (routePoints.size >= 2) {
                RouteTerrainClassifier.buildCumulativeDistances(routePoints)
            } else {
                DoubleArray(0)
            }
            val totalRouteMeters = cumDist.lastOrNull() ?: 0.0
            var monotonicCursor = interiorMinIdx

            intermediateWps.forEachIndexed { idx, wp ->
                val routeIdx = if (routePoints.size > 2) {
                    val expectedFrac = (idx + 1).toDouble() / (intermediateWps.size + 1).toDouble()
                    val searchStart = monotonicCursor.coerceIn(interiorMinIdx, interiorMaxIdx)
                    val remainingAfter = (intermediateWps.size - 1 - idx).coerceAtLeast(0)
                    val searchEnd = (interiorMaxIdx - remainingAfter).coerceAtLeast(searchStart)
                    var bestIdx = searchStart
                    var bestCost = Double.MAX_VALUE
                    for (k in searchStart..searchEnd) {
                        val pt = routePoints[k]
                        val distM = GeoUtils.distanceMeters(wp.latitude, wp.longitude, pt.latitude, pt.longitude)
                        val fracPenaltyM = if (totalRouteMeters > 0.0) {
                            abs((cumDist[k] / totalRouteMeters) - expectedFrac) * (totalRouteMeters * 0.15)
                        } else {
                            0.0
                        }
                        val cost = distM + fracPenaltyM
                        if (cost < bestCost) {
                            bestCost = cost
                            bestIdx = k
                        }
                    }
                    monotonicCursor = (bestIdx + 1).coerceAtMost(interiorMaxIdx)
                    bestIdx
                } else if (routePoints.isNotEmpty()) {
                    idx.coerceIn(0, maxRouteIdx)
                } else {
                    idx
                }

                val nearDetour = wp.isShapingPoint && detourPoisWithIndex.any { (poi, _) ->
                    (GeoUtils.distanceMeters(wp.latitude, wp.longitude, poi.latitude, poi.longitude) / 1000.0) < dropRadiusKm
                }
                if (!nearDetour) {
                    merged.add(IndexedWaypoint(wp, routeIdx, idx, 0))
                }
            }

            detourPoisWithIndex.forEachIndexed { idx, (poi, rawRouteIdx) ->
                val clampedIdx = if (routePoints.size > 2) {
                    rawRouteIdx.coerceIn(interiorMinIdx, interiorMaxIdx)
                } else if (routePoints.isNotEmpty()) {
                    rawRouteIdx.coerceIn(0, maxRouteIdx)
                } else {
                    idx
                }
                val wp = RouteWaypoint(
                    id = "roundtrip_detour_${idx}_${poi.id.ifBlank { "${poi.latitude}_${poi.longitude}" }}",
                    latitude = poi.latitude,
                    longitude = poi.longitude,
                    name = poi.name.ifBlank { poi.localName }.ifBlank { "Scenic Stop ${idx + 1}" },
                    isShapingPoint = false,
                    iconCategory = poi.category.takeIf { it.isNotBlank() }
                )
                merged.add(IndexedWaypoint(wp, clampedIdx, idx, 1))
            }

            val orderedMiddle = merged
                .sortedWith(
                    compareBy<IndexedWaypoint> { it.routeIndex }
                        .thenBy { it.sortGroup }
                        .thenBy { it.sequenceOrder }
                )
                .map { it.waypoint }

            return listOf(startWp) + orderedMiddle + listOf(endWp)
        }

        fun clampTargetDistanceKm(km: Int): Int = km.coerceIn(20, 600)

        /**
         * Converts [targetDistanceKm] into centroid-to-vertex loop radius in km, accounting for
         * ~1.38x road tortuosity across a 3–4 leg motorcycle loop (`target / 4.2` diameter, `target / 8.4` radius).
         */
        fun computeTargetLoopRadiusKm(targetDistanceKm: Int): Double =
            clampTargetDistanceKm(targetDistanceKm).toDouble() / TORTUOSITY_DIVISOR

        /**
         * Great-circle forward projection from `([lat], [lon])` by [distanceKm] along [bearingDeg].
         */
        fun offsetLatLon(
            lat: Double,
            lon: Double,
            distanceKm: Double,
            bearingDeg: Double
        ): Pair<Double, Double> {
            if (!lat.isFinite() || !lon.isFinite() || !distanceKm.isFinite() || !bearingDeg.isFinite()) {
                return lat to lon
            }
            if (distanceKm <= 0.0) {
                return lat.coerceIn(-89.9999, 89.9999) to (((lon + 540.0) % 360.0) - 180.0)
            }
            val angularDist = distanceKm / EARTH_RADIUS_KM
            val lat1 = Math.toRadians(lat)
            val lon1 = Math.toRadians(lon)
            val brng = Math.toRadians(bearingDeg)

            val sinLat1 = sin(lat1)
            val cosLat1 = cos(lat1)
            val sinAd = sin(angularDist)
            val cosAd = cos(angularDist)

            val lat2 = asin((sinLat1 * cosAd + cosLat1 * sinAd * cos(brng)).coerceIn(-1.0, 1.0))
            val lon2 = lon1 + atan2(sin(brng) * sinAd * cosLat1, cosAd - sinLat1 * sin(lat2))

            val outLat = Math.toDegrees(lat2).coerceIn(-89.9999, 89.9999)
            val outLon = ((Math.toDegrees(lon2) + 540.0) % 360.0) - 180.0
            return outLat to outLon
        }

        /**
         * Scores scenic motorcycle trip candidates by boosting viewpoints, temples/shrines,
         * waterfalls, castles/ruins, monuments, peaks/passes, attractions, scenic cafes, ratings,
         * and Wikipedia/photo metadata.
         */
        fun scoreScenicPoi(poi: PoiResultItem): Double {
            val descriptor = buildString {
                append(poi.category).append(' ')
                append(poi.name).append(' ')
                append(poi.localName).append(' ')
                append(poi.englishName.orEmpty()).append(' ')
                append(poi.description.orEmpty())
            }.lowercase(Locale.ROOT)

            var score = 10.0
            var matchedScenic = false

            if (containsAny(descriptor, "viewpoint", "lookout", "panorama", "scenic", "vyhliad", "rozhľad", "rozhlad")) {
                score += 45.0
                matchedScenic = true
            }
            if (containsAny(
                    descriptor,
                    "temple", "wat", "shrine", "sanctuary", "place_of_worship", "place of worship",
                    "monastery", "abbey", "pagoda", "cathedral", "basilica", "church", "chapel",
                    "mosque", "kláštor", "klastor", "kostol", "chrám", "chram", "kaplnka"
                )
            ) {
                score += 42.0
                matchedScenic = true
            }
            if (containsAny(descriptor, "waterfall", "vodopád", "vodopad", "cascade", "gorge", "canyon", "tiesňava", "roklina")) {
                score += 42.0
                matchedScenic = true
            }
            if (containsAny(descriptor, "castle", "fortress", "chateau", "citadel", "ruins", "ruin", "hrad", "zámok", "zamok", "zrúcanina", "zrucanina")) {
                score += 38.0
                matchedScenic = true
            }
            if (containsAny(descriptor, "peak", "mountain", "pass", "saddle", "volcano", "ridge", "sedlo", "štít", "stit", "vrch")) {
                score += 35.0
                matchedScenic = true
            }
            if (containsAny(descriptor, "sights", "pamiatk", "monument", "memorial", "attraction", "historic", "museum", "heritage", "lake", "pleso", "jazero", "cave", "jaskyňa", "jaskyna")) {
                score += 28.0
                matchedScenic = true
            }
            if (containsAny(descriptor, "cafe", "coffee", "káva", "kava", "kaviareň", "kaviaren", "motorest", "koliba")) {
                score += 14.0
                if (matchedScenic || containsAny(descriptor, "terrace", "terasa", "hill", "lake", "river")) {
                    score += 8.0
                }
                matchedScenic = true
            }

            if (!matchedScenic && UTILITY_POI_REGEX.containsMatchIn(descriptor)) {
                score -= 25.0
            }

            poi.rating?.takeIf { it.isFinite() && it > 0.0 }?.let { rating ->
                score += rating.coerceIn(0.0, 5.0) * 5.0
            }
            poi.userRatingCount?.takeIf { it > 0 }?.let { count ->
                score += minOf(12.0, count / 40.0)
            }
            if (!poi.wikipediaTag.isNullOrBlank()) {
                score += 12.0
            }
            if (!poi.photoUrl.isNullOrBlank()) {
                score += 10.0
            }
            if (poi.name.isNotBlank() && !poi.name.equals(poi.category, ignoreCase = true)) {
                score += 6.0
            }
            return score
        }

        /**
         * Selects up to [maxCount] distinct destination POIs matching [endGoal] around ideal one-way air distance
         * `(clampTargetDistanceKm(targetDistanceKm) / 1.38).coerceAtLeast(6.0)` with >= 30° angular separation,
         * border filtering, direction preference, and [shuffleSeed] rotation for variety.
         */
        fun selectEndGoalCandidates(
            startLat: Double,
            startLon: Double,
            targetDistanceKm: Int,
            endGoal: RoundtripEndGoal,
            direction: RoundtripDirection,
            candidates: List<PoiResultItem>,
            borderDetector: BorderCrossingDetector? = null,
            allowedCountryCodes: Set<String> = emptySet(),
            maxCount: Int = 3,
            shuffleSeed: Int = 0
        ): List<PoiResultItem> {
            if (!isValidCoord(startLat, startLon) || maxCount <= 0 || candidates.isEmpty()) {
                return emptyList()
            }
            if (endGoal == RoundtripEndGoal.LOOP_TO_START) {
                return emptyList()
            }

            val idealAirKm = (clampTargetDistanceKm(targetDistanceKm) / 1.38).coerceAtLeast(6.0)
            val minAirKm = idealAirKm * 0.35
            val maxAirKm = idealAirKm * 1.15
            val enforceCountry = borderDetector != null && allowedCountryCodes.size == 1
            val startPolygonLoaded = enforceCountry && borderDetector?.detectCountry(startLat, startLon) != null

            val seenKeys = HashSet<String>()
            val borderFiltered = mutableListOf<PoiResultItem>()
            for (poi in candidates) {
                if (!isValidCoord(poi.latitude, poi.longitude)) continue
                val key = poi.id.ifBlank { "${poi.latitude}_${poi.longitude}_${poi.name}" }
                if (!seenKeys.add(key)) continue
                if (enforceCountry) {
                    val code = borderDetector!!.detectCountry(poi.latitude, poi.longitude)?.code
                    if (code != null && code !in allowedCountryCodes) continue
                    if (startPolygonLoaded && code == null) continue
                }
                borderFiltered.add(poi)
            }
            if (borderFiltered.isEmpty()) return emptyList()

            val categoryPool = if (endGoal == RoundtripEndGoal.OTHER) {
                borderFiltered
            } else {
                val matched = borderFiltered.filter { matchesEndGoal(it, endGoal) }
                if (matched.isNotEmpty()) {
                    matched
                } else {
                    borderFiltered.filter { it.category.isBlank() }
                }
            }
            if (categoryPool.isEmpty()) return emptyList()

            data class ScoredEndGoal(
                val poi: PoiResultItem,
                val bearingDeg: Double,
                val inDistWindow: Boolean,
                val inDirection: Boolean,
                val score: Double
            )

            val targetBearing = direction.bearingDeg
            val scored = categoryPool.mapNotNull { poi ->
                val distKm = GeoUtils.distanceMeters(startLat, startLon, poi.latitude, poi.longitude) / 1000.0
                if (!distKm.isFinite() || distKm < 0.5) return@mapNotNull null
                val bearing = GeoUtils.bearingDeg(startLat, startLon, poi.latitude, poi.longitude)
                val inDist = distKm in minAirKm..maxAirKm
                val angleDiff = if (targetBearing != null) {
                    abs(GeoUtils.angleDiffDeg(targetBearing, bearing))
                } else {
                    0.0
                }
                val inDir = targetBearing == null || angleDiff <= 65.0

                val distErr = abs(distKm - idealAirKm) / idealAirKm.coerceAtLeast(1.0)
                val distScore = (1.0 - distErr) * 50.0
                val ratingBonus = (poi.rating?.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(0.0, 5.0) ?: 0.0) * 5.0
                val ratingCountBonus = poi.userRatingCount?.takeIf { it > 0 }?.let { minOf(10.0, it / 40.0) } ?: 0.0
                val metadataBonus =
                    (if (!poi.wikipediaTag.isNullOrBlank()) 8.0 else 0.0) +
                    (if (!poi.photoUrl.isNullOrBlank()) 6.0 else 0.0) +
                    (if (!poi.openingHours.isNullOrBlank()) 4.0 else 0.0) +
                    (if (!poi.website.isNullOrBlank()) 3.0 else 0.0) +
                    (if (poi.name.isNotBlank() && !poi.name.equals(poi.category, ignoreCase = true)) 4.0 else 0.0)
                val dirBonus = if (targetBearing != null) {
                    if (inDir) (1.0 - angleDiff / 65.0) * 12.0 else -25.0
                } else {
                    0.0
                }
                val windowBonus = if (inDist) 40.0 else -distErr * 20.0
                val totalScore = windowBonus + distScore + ratingBonus + ratingCountBonus + metadataBonus + dirBonus

                ScoredEndGoal(poi, bearing, inDist, inDir, totalScore)
            }
            if (scored.isEmpty()) return emptyList()

            val tier1 = scored.filter { it.inDistWindow && it.inDirection }.sortedByDescending { it.score }
            val tier2 = scored.filter { !it.inDistWindow && it.inDirection }.sortedByDescending { it.score }
            val tier3 = scored.filter { it.inDistWindow && !it.inDirection }.sortedByDescending { it.score }
            val tier4 = scored.filter { !it.inDistWindow && !it.inDirection }.sortedByDescending { it.score }

            fun rotateTier(tier: List<ScoredEndGoal>): List<ScoredEndGoal> {
                if (tier.size <= 1 || shuffleSeed == 0) return tier
                val cap = minOf(tier.size, maxOf(maxCount * 3, 6))
                val head = tier.take(cap)
                val tail = tier.drop(cap)
                val offset = Math.floorMod(shuffleSeed, head.size)
                return head.drop(offset) + head.take(offset) + tail
            }

            val orderedPool = rotateTier(tier1) + rotateTier(tier2) + rotateTier(tier3) + rotateTier(tier4)

            val picked = mutableListOf<ScoredEndGoal>()
            for (cand in orderedPool) {
                if (picked.size >= maxCount) break
                val tooCloseBearing = picked.any { existing ->
                    abs(GeoUtils.angleDiffDeg(existing.bearingDeg, cand.bearingDeg)) < 30.0
                }
                if (tooCloseBearing) continue
                val tooCloseMeters = picked.any { existing ->
                    GeoUtils.distanceMeters(
                        existing.poi.latitude, existing.poi.longitude,
                        cand.poi.latitude, cand.poi.longitude
                    ) < 500.0
                }
                if (tooCloseMeters) continue
                picked.add(cand)
            }
            return picked.map { it.poi }
        }

        private fun matchesEndGoal(poi: PoiResultItem, endGoal: RoundtripEndGoal): Boolean {
            if (endGoal == RoundtripEndGoal.OTHER || endGoal == RoundtripEndGoal.LOOP_TO_START) return true
            val desc = buildString {
                append(poi.category).append(' ')
                append(poi.name).append(' ')
                append(poi.localName).append(' ')
                append(poi.englishName.orEmpty()).append(' ')
                append(poi.description.orEmpty())
            }.lowercase(Locale.ROOT)
            val stopCat = FatigueStopInjectionService.classifyPoiCategory(poi)
            return when (endGoal) {
                RoundtripEndGoal.CAFE ->
                    stopCat == RouteStopCategory.CAFE ||
                        containsAny(
                            desc,
                            "cafe", "café", "coffee", "espresso", "roastery",
                            "káva", "kava", "kaviareň", "kaviaren", "กาแฟ", "คาเฟ่"
                        )
                RoundtripEndGoal.FOOD ->
                    stopCat == RouteStopCategory.FOOD ||
                        containsAny(
                            desc,
                            "restaurant", "food", "bistro", "diner", "eatery", "koliba", "motorest",
                            "pub", "tavern", "reštaurácia", "restauracia", "jedlo", "อาหาร", "ร้านอาหาร"
                        )
                RoundtripEndGoal.VIEWPOINT ->
                    containsAny(
                        desc,
                        "viewpoint", "lookout", "panorama", "scenic", "vyhliad", "rozhľad", "rozhlad", "จุดชมวิว"
                    ) || stopCat == RouteStopCategory.VIEWPOINT
                RoundtripEndGoal.SIGHTS ->
                    stopCat == RouteStopCategory.TEMPLE ||
                        containsAny(
                            desc,
                            "sights", "temple", "wat", "shrine", "monastery", "church", "chapel", "pagoda",
                            "castle", "ruins", "monument", "memorial", "museum", "heritage", "attraction",
                            "waterfall", "pamiatk", "hrad", "zámok", "zamok", "vodop", "วัด", "ที่เที่ยว"
                        )
                RoundtripEndGoal.OTHER, RoundtripEndGoal.LOOP_TO_START -> true
            }
        }

        /**
         * Builds a non-self-intersecting clockwise loop of `[Start, Stop1, Stop2, (Stop3), Return to Start]`
         * around an offset centroid at [directionBearingDeg], picking the best scenic POIs per sector
         * or placing clean geometric shaping waypoints when offline / no POI is nearby.
         */
        fun selectScenicLoopStops(
            startLat: Double,
            startLon: Double,
            targetDistanceKm: Int,
            directionBearingDeg: Double,
            candidates: List<PoiResultItem>,
            borderDetector: BorderCrossingDetector? = null,
            allowedCountryCodes: Set<String> = emptySet()
        ): Pair<List<RouteWaypoint>, List<PoiResultItem>> {
            val clampedKm = clampTargetDistanceKm(targetDistanceKm)
            val loopRadiusKm = computeTargetLoopRadiusKm(clampedKm)
            return selectScenicLoopStopsWithRadius(
                startLat = startLat,
                startLon = startLon,
                targetDistanceKm = clampedKm,
                loopRadiusKm = loopRadiusKm,
                directionBearingDeg = directionBearingDeg,
                candidates = candidates,
                borderDetector = borderDetector,
                allowedCountryCodes = allowedCountryCodes
            )
        }

        private fun selectScenicLoopStopsWithRadius(
            startLat: Double,
            startLon: Double,
            targetDistanceKm: Int,
            loopRadiusKm: Double,
            directionBearingDeg: Double,
            candidates: List<PoiResultItem>,
            borderDetector: BorderCrossingDetector?,
            allowedCountryCodes: Set<String>
        ): Pair<List<RouteWaypoint>, List<PoiResultItem>> {
            val safeRadiusKm = loopRadiusKm.coerceAtLeast(1.8)
            val (centerLat, centerLon) = offsetLatLon(startLat, startLon, safeRadiusKm, directionBearingDeg)
            val stopCount = if (targetDistanceKm < 90) 2 else 3
            val startBearingFromCenter = normalizeBearing(directionBearingDeg + 180.0)
            val stepDeg = 360.0 / (stopCount + 1)

            val maxAnchorDistKm = maxOf(4.0, safeRadiusKm * 0.72)
            val minStartDistKm = maxOf(2.5, safeRadiusKm * 0.35)
            val minInterStopDistKm = maxOf(2.0, safeRadiusKm * 0.28)
            val enforceCountry = borderDetector != null && allowedCountryCodes.size == 1
            val startPolygonLoaded = enforceCountry &&
                borderDetector?.detectCountry(startLat, startLon) != null

            val usedIds = mutableSetOf<String>()
            val chosenPois = mutableListOf<PoiResultItem>()

            data class LoopStop(
                val lat: Double,
                val lon: Double,
                val poi: PoiResultItem?,
                val angleFromStart: Double
            )

            val stops = mutableListOf<LoopStop>()

            for (i in 1..stopCount) {
                val anchorBearing = normalizeBearing(startBearingFromCenter + stepDeg * i)
                val (anchorLat, anchorLon) = offsetLatLon(centerLat, centerLon, safeRadiusKm, anchorBearing)

                var bestPoi: PoiResultItem? = null
                var bestRank = Double.NEGATIVE_INFINITY

                for (poi in candidates) {
                    if (!isValidCoord(poi.latitude, poi.longitude)) continue
                    val poiKey = poi.id.ifBlank { "${poi.latitude}_${poi.longitude}" }
                    if (poiKey in usedIds) continue

                    val distFromStartKm = GeoUtils.distanceMeters(
                        startLat, startLon,
                        poi.latitude, poi.longitude
                    ) / 1000.0
                    if (distFromStartKm < minStartDistKm) continue

                    val distToAnchorKm = GeoUtils.distanceMeters(
                        anchorLat, anchorLon,
                        poi.latitude, poi.longitude
                    ) / 1000.0
                    if (distToAnchorKm > maxAnchorDistKm) continue

                    val tooCloseToPicked = stops.any { picked ->
                        (GeoUtils.distanceMeters(picked.lat, picked.lon, poi.latitude, poi.longitude) / 1000.0) < minInterStopDistKm
                    }
                    if (tooCloseToPicked) continue

                    if (enforceCountry) {
                        val detectedCode = borderDetector!!.detectCountry(poi.latitude, poi.longitude)?.code
                        if (detectedCode != null && detectedCode !in allowedCountryCodes) continue
                        if (startPolygonLoaded && detectedCode == null) continue
                    }

                    val rank = scoreScenicPoi(poi) - (distToAnchorKm / maxAnchorDistKm) * 5.0
                    if (rank > bestRank) {
                        bestRank = rank
                        bestPoi = poi
                    }
                }

                if (bestPoi != null) {
                    val poiKey = bestPoi.id.ifBlank { "${bestPoi.latitude}_${bestPoi.longitude}" }
                    usedIds.add(poiKey)
                    chosenPois.add(bestPoi)
                    val angle = normalizeBearing(
                        GeoUtils.bearingDeg(centerLat, centerLon, bestPoi.latitude, bestPoi.longitude) - startBearingFromCenter
                    )
                    stops.add(LoopStop(bestPoi.latitude, bestPoi.longitude, bestPoi, angle))
                } else {
                    val (shapeLat, shapeLon) = if (enforceCountry) {
                        nudgeInsideAllowedCountry(
                            startLat = startLat,
                            startLon = startLon,
                            targetLat = anchorLat,
                            targetLon = anchorLon,
                            borderDetector = borderDetector!!,
                            allowedCountryCodes = allowedCountryCodes
                        )
                    } else {
                        anchorLat to anchorLon
                    }
                    val angle = normalizeBearing(
                        GeoUtils.bearingDeg(centerLat, centerLon, shapeLat, shapeLon) - startBearingFromCenter
                    )
                    stops.add(LoopStop(shapeLat, shapeLon, null, angle))
                }
            }

            // Sort clockwise from start bearing around centroid so loop legs never cross
            val orderedStops = stops.sortedBy { it.angleFromStart }
            val orderedPois = orderedStops.mapNotNull { it.poi }

            val waypoints = buildList(orderedStops.size + 2) {
                add(
                    RouteWaypoint(
                        id = "roundtrip_start",
                        latitude = startLat,
                        longitude = startLon,
                        name = "Start",
                        isShapingPoint = false
                    )
                )
                orderedStops.forEachIndexed { idx, stop ->
                    val poi = stop.poi
                    if (poi != null) {
                        add(
                            RouteWaypoint(
                                id = "roundtrip_stop_${idx}_${poi.id}",
                                latitude = poi.latitude,
                                longitude = poi.longitude,
                                name = poi.name.ifBlank { poi.localName }.ifBlank { "Scenic Stop ${idx + 1}" },
                                isShapingPoint = false,
                                iconCategory = poi.category
                            )
                        )
                    } else {
                        add(
                            RouteWaypoint(
                                id = "roundtrip_shape_${idx}",
                                latitude = stop.lat,
                                longitude = stop.lon,
                                name = "Loop Point ${idx + 1}",
                                isShapingPoint = true
                            )
                        )
                    }
                }
                add(
                    RouteWaypoint(
                        id = "roundtrip_return",
                        latitude = startLat,
                        longitude = startLon,
                        name = "Return to Start",
                        isShapingPoint = false
                    )
                )
            }

            return waypoints to orderedPois
        }

        private fun nudgeInsideAllowedCountry(
            startLat: Double,
            startLon: Double,
            targetLat: Double,
            targetLon: Double,
            borderDetector: BorderCrossingDetector,
            allowedCountryCodes: Set<String>
        ): Pair<Double, Double> {
            val initialCode = borderDetector.detectCountry(targetLat, targetLon)?.code
            if (initialCode == null || initialCode in allowedCountryCodes) {
                return targetLat to targetLon
            }
            val totalDistKm = GeoUtils.distanceMeters(startLat, startLon, targetLat, targetLon) / 1000.0
            val bearing = GeoUtils.bearingDeg(startLat, startLon, targetLat, targetLon)
            for (frac in listOf(0.82, 0.68, 0.54, 0.40, 0.28)) {
                val (candLat, candLon) = offsetLatLon(startLat, startLon, totalDistKm * frac, bearing)
                val code = borderDetector.detectCountry(candLat, candLon)?.code
                if (code in allowedCountryCodes) {
                    return candLat to candLon
                }
            }
            return targetLat to targetLon
        }

        private fun buildCompassBearings(
            direction: RoundtripDirection,
            shuffleSeed: Int,
            maxOptions: Int
        ): List<Double> {
            val baseBearing = direction.bearingDeg
            val rawBearings = if (baseBearing == null) {
                val seedDeg = shuffleSeed * 45.0
                val baseCycle = listOf(0.0, 120.0, 240.0, 60.0, 180.0, 300.0)
                baseCycle.map { normalizeBearing(it + seedDeg) }
            } else {
                val shift = DIRECTION_SEED_OFFSETS[Math.floorMod(shuffleSeed, DIRECTION_SEED_OFFSETS.size)]
                val offsets = listOf(0.0, 45.0, -45.0, 25.0, -25.0, 70.0)
                offsets.map { normalizeBearing(baseBearing + it + shift) }
            }
            return rawBearings.distinct().take(maxOptions)
        }

        private fun buildScenicOverpassQuery(
            centerLat: Double,
            centerLon: Double,
            radiusMeters: Int
        ): String {
            val r = radiusMeters.coerceIn(5_000, 120_000)
            val filters = listOf(
                """["tourism"~"^(viewpoint|attraction|museum)$"]""",
                """["amenity"="place_of_worship"]""",
                """["waterway"="waterfall"]""",
                """["natural"~"^(peak|saddle|waterfall|volcano)$"]""",
                """["historic"~"^(castle|ruins|monument|memorial)$"]"""
            )
            val clauses = filters.joinToString("\n") { tagFilter ->
                String.format(
                    Locale.US,
                    "  node%s(around:%d,%.5f,%.5f);\n  way%s(around:%d,%.5f,%.5f);",
                    tagFilter, r, centerLat, centerLon,
                    tagFilter, r, centerLat, centerLon
                )
            }
            return "[out:json][timeout:12];\n(\n$clauses\n);\nout center tags 140;"
        }

        private fun parseScenicOverpassResponse(
            rawJson: String,
            centerLat: Double,
            centerLon: Double
        ): List<PoiResultItem> {
            if (rawJson.isBlank()) return emptyList()
            val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
            val elements = root["elements"]?.jsonArray.orEmpty()
            val seen = mutableSetOf<String>()
            val parsed = elements.mapNotNull { el ->
                val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
                val item = parseScenicOverpassElement(obj, centerLat, centerLon) ?: return@mapNotNull null
                if (!seen.add(item.id)) return@mapNotNull null
                item
            }
            return OsmFreeSearchClient.mergeAndDeduplicatePois(parsed, sortByDetour = false)
        }

        private fun parseScenicOverpassElement(
            obj: JsonObject,
            centerLat: Double,
            centerLon: Double
        ): PoiResultItem? {
            val center = obj["center"]?.jsonObject
            val lat = obj["lat"]?.jsonPrimitive?.doubleOrNull
                ?: center?.get("lat")?.jsonPrimitive?.doubleOrNull
                ?: return null
            val lon = obj["lon"]?.jsonPrimitive?.doubleOrNull
                ?: center?.get("lon")?.jsonPrimitive?.doubleOrNull
                ?: return null
            if (!isValidCoord(lat, lon)) return null

            val tags = obj["tags"]?.jsonObject ?: return null
            fun tag(key: String): String? =
                runCatching { tags[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } }.getOrNull()

            val localName = tag("name") ?: tag("int_name") ?: tag("name:en") ?: return null
            val englishName = tag("name:en") ?: tag("int_name") ?: tag("name:latin")
            val bilingual = PoiResultItem.formatBilingualPair(localName, englishName, localName)

            val category = deriveScenicCategoryLabel(
                tourism = tag("tourism"),
                amenity = tag("amenity"),
                waterway = tag("waterway"),
                natural = tag("natural"),
                historic = tag("historic")
            )

            val elemType = obj["type"]?.jsonPrimitive?.contentOrNull ?: "node"
            val elemId = obj["id"]?.jsonPrimitive?.contentOrNull ?: "${lat}_$lon"
            val id = "osm_${elemType}_$elemId"
            val distM = GeoUtils.distanceMeters(centerLat, centerLon, lat, lon).takeIf { it.isFinite() }

            val meta = OsmFreeSearchClient.extractRichOsmMetadata(tags)
            val addr = listOfNotNull(tag("addr:city"), tag("addr:street"), tag("ele")?.let { "${it}m" })
                .joinToString(", ")

            return PoiResultItem(
                id = id,
                name = bilingual,
                category = category,
                address = addr,
                latitude = lat,
                longitude = lon,
                source = PoiLayerSource.OSM_FREE_SEARCH,
                detourDistanceMeters = distM,
                rating = meta.rating,
                localName = localName,
                englishName = englishName,
                distanceMeters = distM,
                openingHours = meta.openingHours,
                phone = meta.phone,
                website = meta.website,
                cuisine = meta.cuisine,
                description = meta.description,
                photoUrl = meta.photoUrl,
                wikipediaTag = meta.wikipediaTag
            )
        }

        private fun deriveScenicCategoryLabel(
            tourism: String?,
            amenity: String?,
            waterway: String?,
            natural: String?,
            historic: String?
        ): String = when {
            tourism.equals("viewpoint", ignoreCase = true) -> "Viewpoint"
            waterway.equals("waterfall", ignoreCase = true) || natural.equals("waterfall", ignoreCase = true) -> "Waterfall"
            amenity.equals("place_of_worship", ignoreCase = true) -> "Temple / Shrine"
            historic.equals("castle", ignoreCase = true) || historic.equals("ruins", ignoreCase = true) -> "Castle / Ruins"
            historic.equals("monument", ignoreCase = true) || historic.equals("memorial", ignoreCase = true) -> "Monument"
            natural.equals("peak", ignoreCase = true) || natural.equals("saddle", ignoreCase = true) || natural.equals("volcano", ignoreCase = true) -> "Peak / Pass"
            tourism.equals("museum", ignoreCase = true) -> "Museum"
            else -> "Attraction"
        }

        private fun harvestCacheKey(lat: Double, lon: Double, radiusMeters: Int): String {
            val latBucket = (lat / 0.02).roundToLong()
            val lonBucket = (lon / 0.02).roundToLong()
            val radBucket = ((radiusMeters + 4999) / 5000) * 5000
            return "$latBucket,$lonBucket,$radBucket"
        }

        private fun compassLabel(bearingDeg: Double): String {
            val idx = (((normalizeBearing(bearingDeg) + 22.5) / 45.0).toInt()) % COMPASS_LABELS.size
            return COMPASS_LABELS[idx]
        }

        private fun normalizeBearing(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0

        private fun isValidCoord(lat: Double, lon: Double): Boolean =
            lat.isFinite() && lon.isFinite() &&
                lat in -90.0..90.0 && lon in -180.0..180.0 &&
                !(abs(lat) < 0.0001 && abs(lon) < 0.0001)

        private fun containsAny(haystack: String, vararg needles: String): Boolean =
            needles.any { haystack.contains(it) }
    }
}
