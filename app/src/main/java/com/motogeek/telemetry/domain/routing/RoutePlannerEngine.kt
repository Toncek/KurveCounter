package com.motogeek.telemetry.domain.routing

import android.content.Context
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToLong

/**
 * Dual-engine route planner supporting mixed profiles per leg
 * (e.g., Leg 1 with CAR_FASTEST via CarRoutingEngine, Leg 2 with OFFROAD_ENDURO via BRouter).
 */
class RoutePlannerEngine(context: Context) {
    private val brouterEngine = BrouterRoutingEngine(context)
    private val carEngine = CarRoutingEngine(context)
    val borderDetector = BorderCrossingDetector(context)
    private val telemetryPrefs = TelemetryPreferences(context)

    private fun applyPreferredRoads(
        waypoints: List<RouteWaypoint>,
        enabled: Boolean
    ): List<RouteWaypoint> {
        if (!enabled || waypoints.size < 2) return waypoints
        val preferred = telemetryPrefs.preferredRoads()
        if (preferred.none { it.enabled }) return waypoints
        return PreferredRoadHelper.injectPreferredRoadsIntoWaypoints(waypoints, preferred)
    }

    suspend fun planMixedRoute(
        waypoints: List<RouteWaypoint>,
        defaultProfile: RoutingProfile,
        routeName: String = "Planned Route",
        avoidBorders: Boolean = false,
        applyPreferredRoads: Boolean = true
    ): Result<ComputedRoute> = withContext(Dispatchers.Default) {
        if (waypoints.size < 2) {
            return@withContext Result.failure(IllegalArgumentException("Need at least 2 waypoints"))
        }
        val effectiveWaypoints = applyPreferredRoads(waypoints, applyPreferredRoads)

        // Check if all legs share the same profile
        val legProfiles = (1 until effectiveWaypoints.size).map { idx ->
            RoutingProfile.fromCode(effectiveWaypoints[idx].legProfileCode ?: defaultProfile.code)
        }
        if (legProfiles.distinct().size == 1) {
            val singleProfile = legProfiles.first()
            val singleRes = routeSegment(effectiveWaypoints, singleProfile, routeName, avoidBorders = avoidBorders)
            return@withContext if (singleRes.isSuccess) {
                singleRes
            } else {
                Result.success(
                    attachBorderAnalysis(
                        buildDirectBeelineRoute(effectiveWaypoints, defaultProfile, routeName, telemetryPrefs.appLanguageCode),
                        effectiveWaypoints
                    )
                )
            }
        }

        val combinedPoints = mutableListOf<RoutePoint>()
        val combinedInstructions = mutableListOf<RouteInstruction>()
        val combinedTerrainSegments = mutableListOf<RouteTerrainSegment>()
        val legSummaries = mutableListOf<RouteLegSummary>()
        var totalDistance = 0.0
        var totalDuration = 0L
        var totalElevationGain = 0.0

        for (i in 0 until effectiveWaypoints.size - 1) {
            val from = effectiveWaypoints[i]
            val to = effectiveWaypoints[i + 1]
            val legProfile = RoutingProfile.fromCode(to.legProfileCode ?: defaultProfile.code)
            val legRes = routeSegment(
                waypoints = listOf(from, to),
                profile = legProfile,
                name = "${from.name} -> ${to.name}",
                avoidBorders = avoidBorders
            )
            if (legRes.isFailure) {
                return@withContext Result.success(
                    attachBorderAnalysis(
                        buildDirectBeelineRoute(effectiveWaypoints, defaultProfile, routeName, telemetryPrefs.appLanguageCode),
                        effectiveWaypoints
                    )
                )
            }
            val leg = legRes.getOrThrow()
            val legSegs = if (leg.terrainSegments.isNotEmpty()) {
                leg.terrainSegments
            } else {
                RouteTerrainClassifier.buildFallbackSegments(leg.points, legProfile).first
            }
            if (leg.points.isNotEmpty()) {
                val baseOffset: Int
                if (combinedPoints.isNotEmpty()) {
                    val last = combinedPoints.last()
                    val first = leg.points.first()
                    if (GeoUtils.distanceMeters(last.latitude, last.longitude, first.latitude, first.longitude) < 5.0) {
                        baseOffset = combinedPoints.lastIndex
                        combinedPoints.addAll(leg.points.drop(1))
                    } else {
                        baseOffset = combinedPoints.size
                        combinedPoints.addAll(leg.points)
                    }
                } else {
                    baseOffset = 0
                    combinedPoints.addAll(leg.points)
                }
                val maxIdx = combinedPoints.lastIndex
                legSegs.forEach { seg ->
                    val s = (baseOffset + seg.startPointIndex).coerceIn(0, maxIdx)
                    val e = (baseOffset + seg.endPointIndex).coerceIn(0, maxIdx)
                    if (e > s) {
                        combinedTerrainSegments.add(seg.copy(startPointIndex = s, endPointIndex = e))
                    }
                }
            }
            val lastLegIdx = effectiveWaypoints.size - 2
            for (inst in leg.instructions) {
                if (i > 0 && inst.turnType == "DEPART") continue
                if (i < lastLegIdx && inst.turnType == "ARRIVE") continue
                combinedInstructions.add(
                    inst.copy(
                        index = combinedInstructions.size,
                        distanceFromStartMeters = totalDistance + inst.distanceFromStartMeters
                    )
                )
            }
            legSummaries.add(
                RouteLegSummary(
                    fromWaypointId = from.id,
                    toWaypointId = to.id,
                    profileCode = legProfile.code,
                    distanceMeters = leg.distanceMeters,
                    durationSeconds = leg.durationSeconds,
                    elevationGainMeters = leg.elevationGainMeters
                )
            )
            totalDistance += leg.distanceMeters
            totalDuration += leg.durationSeconds
            totalElevationGain += leg.elevationGainMeters
        }

        val mergedTerrain = RouteTerrainClassifier.mergeAdjacentSegments(combinedTerrainSegments)
        val (finalTerrainSegs, finalBreakdown) = if (mergedTerrain.isNotEmpty()) {
            mergedTerrain to RouteTerrainClassifier.summarizeBreakdown(mergedTerrain)
        } else {
            RouteTerrainClassifier.buildFallbackSegments(combinedPoints, defaultProfile)
        }

        val borderAnalysis = borderDetector.analyzeRoute(combinedPoints, effectiveWaypoints)

        Result.success(
            ComputedRoute(
                routeId = UUID.randomUUID().toString(),
                name = routeName,
                profileCode = defaultProfile.code,
                waypoints = effectiveWaypoints,
                points = combinedPoints,
                legs = legSummaries,
                instructions = combinedInstructions,
                distanceMeters = totalDistance,
                durationSeconds = totalDuration.coerceAtLeast(1L),
                elevationGainMeters = totalElevationGain,
                encodedPolyline = PolylineCodec.encode(combinedPoints),
                terrainSegments = finalTerrainSegs,
                terrainBreakdown = finalBreakdown,
                optionLabelEn = "Custom Mixed",
                optionLabelSk = "Vlastný mix",
                optionLabelTh = "ผสมผสานกำหนดเอง",
                borderAnalysis = borderAnalysis
            )
        )
    }

    /**
     * Plans a single route using a named pre-navigation [RoutePreviewStyle], including
     * scenic POI shaping-point injection for [RoutePreviewStyle.NICEST], curve counting,
     * realistic motorcycle/car duration estimation, and nearby scenic POI tallying.
     */
    suspend fun planRouteForStyle(
        waypoints: List<RouteWaypoint>,
        style: RoutePreviewStyle,
        routeName: String = "Planned Route",
        scenicCandidates: List<PoiResultItem> = emptyList(),
        avoidBorders: Boolean = false,
        applyPreferredRoads: Boolean = true
    ): Result<ComputedRoute> = withContext(Dispatchers.Default) {
        if (waypoints.size < 2) {
            return@withContext Result.failure(IllegalArgumentException("Need at least 2 waypoints"))
        }
        val effectiveWaypoints = applyPreferredRoads(waypoints, applyPreferredRoads)

        val hasCarWaypoints = effectiveWaypoints.any {
            it.legProfileCode == RoutingProfile.CAR_FASTEST.code ||
                it.legProfileCode == RoutingProfile.CAR_SHORTEST.code
        }

        val targetProfile = if (style == RoutePreviewStyle.FASTEST && hasCarWaypoints) {
            RoutingProfile.CAR_FASTEST
        } else {
            style.profile
        }
        val brfOverride = if (targetProfile.usesBrouter) style.brfName else null
        val allowedCountries = if (avoidBorders) domesticAllowedCountryCodes(effectiveWaypoints) else null

        var routeWaypoints = effectiveWaypoints
        var selectedScenicNames = emptyList<String>()

        if (style == RoutePreviewStyle.NICEST) {
            val eligibleCandidates = if (allowedCountries != null) {
                scenicCandidates.filter { poi ->
                    borderDetector.detectCountry(poi.latitude, poi.longitude)?.code in allowedCountries
                }
            } else {
                scenicCandidates
            }
            val chosenPois = selectScenicShapingPois(effectiveWaypoints, eligibleCandidates)
            if (chosenPois.isNotEmpty()) {
                routeWaypoints = insertScenicShapingWaypoints(effectiveWaypoints, chosenPois)
                selectedScenicNames = chosenPois.map { it.name.ifBlank { it.localName } }.filter { it.isNotBlank() }
            }
        }

        var res = routeSegment(
            waypoints = routeWaypoints,
            profile = targetProfile,
            name = routeName,
            brfOverrideName = brfOverride,
            avoidBorders = avoidBorders
        )
        if (res.isFailure && style == RoutePreviewStyle.NICEST && routeWaypoints !== effectiveWaypoints) {
            selectedScenicNames = emptyList()
            res = routeSegment(
                waypoints = effectiveWaypoints,
                profile = targetProfile,
                name = routeName,
                brfOverrideName = brfOverride,
                avoidBorders = avoidBorders
            )
        }
        val initialRoute = res.getOrNull()
        if (initialRoute != null && targetProfile.usesBrouter) {
            when (style) {
                RoutePreviewStyle.MOSTLY_ENDURO,
                RoutePreviewStyle.HARD_ENDURO -> {
                    val lowOffroad = if (style == RoutePreviewStyle.HARD_ENDURO) {
                        initialRoute.terrainBreakdown.hardOffroadShare() < 0.10f ||
                            initialRoute.terrainBreakdown.offroadShare() < 0.40f
                    } else {
                        initialRoute.terrainBreakdown.offroadShare() < 0.35f
                    }
                    if (lowOffroad) {
                        val sought = seekBestOffroadRoute(
                            initialRoute = initialRoute,
                            waypoints = routeWaypoints,
                            style = style,
                            targetProfile = targetProfile,
                            routeName = routeName,
                            avoidBorders = avoidBorders,
                            allowedCountries = allowedCountries
                        )
                        res = Result.success(sought)
                    }
                }
                RoutePreviewStyle.ADVENTURE -> {
                    if (initialRoute.terrainBreakdown.offroadShare() < 0.04f) {
                        val chunked = chunkLongLegWaypoints(routeWaypoints)
                        val altRaw = brouterEngine.computeRoute(
                            waypoints = chunked,
                            profile = targetProfile,
                            routeName = routeName,
                            alternativeIdx = 1,
                            brfOverrideName = RoutePreviewStyle.ADVENTURE.brfName,
                            avoidBorders = avoidBorders
                        ).getOrNull()
                        if (altRaw != null) {
                            val analyzed = attachBorderAnalysis(altRaw, routeWaypoints)
                            val candidate = if (allowedCountries != null && analyzed.borderAnalysis?.crossesBorder == true) {
                                refineBrouterBorderFree(
                                    initialRoute = analyzed,
                                    chunkedWaypoints = chunked,
                                    protectedWaypoints = routeWaypoints,
                                    profile = targetProfile,
                                    routeName = routeName,
                                    brfOverrideName = RoutePreviewStyle.ADVENTURE.brfName,
                                    alternativeIdx = 1,
                                    allowedCountries = allowedCountries
                                )
                            } else {
                                analyzed
                            }
                            val altOffroad = candidate.terrainBreakdown.offroadShare()
                            val baseDist = initialRoute.distanceMeters
                            val distOk = candidate.points.size >= 2 &&
                                candidate.distanceMeters.isFinite() &&
                                candidate.distanceMeters > 0.0 &&
                                (baseDist <= 0.0 || candidate.distanceMeters <= baseDist * 1.35)
                            val borderOk = !avoidBorders || allowedCountries == null ||
                                candidate.borderAnalysis?.crossesBorder == false ||
                                initialRoute.borderAnalysis?.crossesBorder == true
                            if (distOk && borderOk && altOffroad in 0.05f..0.40f) {
                                res = Result.success(candidate)
                            }
                        }
                    }
                }
                else -> Unit
            }
        }
        res.map { route ->
            enrichRoute(
                route = route,
                profile = targetProfile,
                style = style,
                scenicCandidates = scenicCandidates,
                includedScenicNames = selectedScenicNames
            )
        }
    }

    /**
     * Computes up to [maxOptions] distinct route previews for [waypoints] around [primaryProfile]
     * and selected [bikeTypes] by running rider styles in parallel, deduplicating near-identical
     * geometries/terrains, and running a second parallel distinctness pass (BRouter alternatives +
     * perpendicular shaping detours) whenever styles collapse or fewer than 4 distinct options exist.
     */
    suspend fun planRouteOptions(
        waypoints: List<RouteWaypoint>,
        primaryProfile: RoutingProfile,
        routeName: String = "Planned Route",
        maxOptions: Int = 5,
        scenicCandidates: List<PoiResultItem> = emptyList(),
        bikeTypes: Set<MotorbikeType> = emptySet(),
        isCar: Boolean = false,
        avoidBorders: Boolean = false,
        applyPreferredRoads: Boolean = true,
        onPartialRoutes: (suspend (List<ComputedRoute>) -> Unit)? = null
    ): Result<List<ComputedRoute>> = withContext(Dispatchers.Default) {
        if (waypoints.size < 2) {
            return@withContext Result.failure(IllegalArgumentException("Need at least 2 waypoints"))
        }
        val effectiveWaypoints = applyPreferredRoads(waypoints, applyPreferredRoads)
        val safeMax = maxOptions.coerceAtLeast(1)
        val previewStyles = if (bikeTypes.isNotEmpty() || isCar) {
            stylesForMotorbikeTypes(bikeTypes, isCar)
        } else {
            buildPreviewStyles(primaryProfile)
        }
        val orderedStyles = orderStylesFastestFirst(previewStyles)
        val allowedCountries = if (avoidBorders) domesticAllowedCountryCodes(effectiveWaypoints) else null

        fun snapshotForEmit(routes: List<ComputedRoute>): List<ComputedRoute> {
            val sorted = if (avoidBorders) {
                routes.sortedBy { it.borderAnalysis?.crossesBorder == true }
            } else {
                routes.toList()
            }
            return sorted.take(safeMax)
        }

        val primaryTopRoutes = mutableListOf<ComputedRoute>()
        val primaryExtraCarAlts = mutableListOf<ComputedRoute>()
        val styleRoutes = mutableListOf<ComputedRoute>()
        var lastError: Throwable? = null
        val firstStyle = orderedStyles.firstOrNull()

        // Stage 1: Compute Fastest (or primary custom + first style) alone first for immediate display.
        coroutineScope {
            val primaryCustomJob = when {
                !primaryProfile.usesBrouter -> async {
                    val carRes = carEngine.computeRouteAlternatives(effectiveWaypoints, primaryProfile, routeName)
                    if (avoidBorders && allowedCountries != null && carRes.isSuccess) {
                        val analyzed = carRes.getOrThrow().map { attachBorderAnalysis(it, effectiveWaypoints) }
                        if (analyzed.none { it.borderAnalysis?.crossesBorder == false }) {
                            val brouterFallback = routeSegment(
                                waypoints = effectiveWaypoints,
                                profile = primaryProfile,
                                name = routeName,
                                avoidBorders = true
                            )
                            if (brouterFallback.isSuccess) {
                                Result.success(listOf(brouterFallback.getOrThrow()) + analyzed)
                            } else {
                                Result.success(analyzed)
                            }
                        } else {
                            Result.success(analyzed.sortedBy { it.borderAnalysis?.crossesBorder == true })
                        }
                    } else {
                        carRes
                    }
                }
                primaryProfile == RoutingProfile.BICYCLE_TREKKING -> async {
                    routeSegment(effectiveWaypoints, primaryProfile, routeName, avoidBorders = avoidBorders).map { listOf(it) }
                }
                else -> null
            }

            if (primaryCustomJob == null) {
                if (firstStyle != null) {
                    val firstRes = planRouteForStyle(
                        waypoints = effectiveWaypoints,
                        style = firstStyle,
                        routeName = routeName,
                        scenicCandidates = scenicCandidates,
                        avoidBorders = avoidBorders,
                        applyPreferredRoads = false
                    )
                    if (firstRes.isSuccess) {
                        styleRoutes.add(firstRes.getOrThrow())
                    } else if (lastError == null) {
                        lastError = firstRes.exceptionOrNull()
                    }
                }
            } else {
                val firstStyleJob = firstStyle?.let { style ->
                    async {
                        planRouteForStyle(
                            waypoints = effectiveWaypoints,
                            style = style,
                            routeName = routeName,
                            scenicCandidates = scenicCandidates,
                            avoidBorders = avoidBorders,
                            applyPreferredRoads = false
                        )
                    }
                }

                val res = primaryCustomJob.await()
                if (res.isSuccess) {
                    val enriched = res.getOrThrow().map {
                        enrichRoute(it, primaryProfile, style = null, scenicCandidates = scenicCandidates)
                    }
                    enriched.firstOrNull()?.let { primaryTopRoutes.add(it) }
                    if (enriched.size > 1) {
                        primaryExtraCarAlts.addAll(enriched.drop(1))
                    }
                } else if (lastError == null) {
                    lastError = res.exceptionOrNull()
                }

                if (firstStyleJob != null) {
                    val firstRes = firstStyleJob.await()
                    if (firstRes.isSuccess) {
                        styleRoutes.add(firstRes.getOrThrow())
                    } else if (lastError == null) {
                        lastError = firstRes.exceptionOrNull()
                    }
                }
            }
        }

        val orderedInitial = buildList {
            addAll(primaryTopRoutes)
            if (!primaryProfile.usesBrouter) {
                primaryExtraCarAlts.firstOrNull()?.let { add(it) }
                addAll(styleRoutes)
                addAll(primaryExtraCarAlts.drop(1))
            } else {
                addAll(styleRoutes)
                addAll(primaryExtraCarAlts)
            }
        }

        var totalRawCandidates = orderedInitial.size
        val distinct = deduplicateRoutes(orderedInitial).toMutableList()
        if (distinct.isNotEmpty()) {
            onPartialRoutes?.invoke(snapshotForEmit(distinct))
        }

        // Stage 2: Stream remaining styles sequentially so BRouter passes don't thrash CPU/RAM.
        for (style in orderedStyles.drop(1)) {
            if (distinct.size >= safeMax) break
            val res = planRouteForStyle(
                waypoints = effectiveWaypoints,
                style = style,
                routeName = routeName,
                scenicCandidates = scenicCandidates,
                avoidBorders = avoidBorders,
                applyPreferredRoads = false
            )
            if (res.isSuccess) {
                val candidate = res.getOrThrow()
                totalRawCandidates++
                if (distinct.none { existing -> isNearDuplicateRoute(existing, candidate) }) {
                    distinct.add(candidate)
                    onPartialRoutes?.invoke(snapshotForEmit(distinct))
                }
            } else if (lastError == null) {
                lastError = res.exceptionOrNull()
            }
        }

        val collapsed = distinct.size < totalRawCandidates
        val targetDistinctCount = minOf(safeMax, 4)

        if (!isCar &&
            (primaryProfile.usesBrouter || bikeTypes.isNotEmpty()) &&
            distinct.size < safeMax &&
            (collapsed || distinct.size < targetDistinctCount)
        ) {
            val isStrictRoadMode = if (bikeTypes.isNotEmpty()) {
                bikeTypes.all { it.isRoadOnly }
            } else {
                primaryProfile != RoutingProfile.OFFROAD_ENDURO &&
                    primaryProfile != RoutingProfile.BICYCLE_TREKKING
            }
            val beforeSecondPassSize = distinct.size
            val secondPassError = runDistinctnessSecondPass(
                waypoints = effectiveWaypoints,
                routeName = routeName,
                previewStyles = orderedStyles,
                isStrictRoadMode = isStrictRoadMode,
                scenicCandidates = scenicCandidates,
                safeMax = safeMax,
                distinct = distinct,
                avoidBorders = avoidBorders,
                allowedCountries = allowedCountries
            )
            if (lastError == null && secondPassError != null) {
                lastError = secondPassError
            }
            if (distinct.size > beforeSecondPassSize) {
                onPartialRoutes?.invoke(snapshotForEmit(distinct))
            }
        }

        if (distinct.size < 2 && primaryProfile.usesBrouter) {
            val osrmRes = carEngine.computeZeroKeyOsrmAlternatives(effectiveWaypoints, primaryProfile, routeName)
            if (osrmRes.isSuccess) {
                val osrmExtras = osrmRes.getOrThrow().map {
                    enrichRoute(it, primaryProfile, style = null, scenicCandidates = scenicCandidates)
                }
                for (cand in osrmExtras) {
                    if (distinct.size >= safeMax) break
                    if (distinct.none { existing -> isNearDuplicateRoute(existing, cand) }) {
                        distinct.add(cand)
                    }
                }
            } else if (lastError == null) {
                lastError = osrmRes.exceptionOrNull()
            }
        }

        if (distinct.isEmpty()) {
            return@withContext Result.success(
                listOf(
                    attachBorderAnalysis(
                        buildDirectBeelineRoute(effectiveWaypoints, primaryProfile, routeName, telemetryPrefs.appLanguageCode),
                        effectiveWaypoints
                    )
                )
            )
        }
        val sortedOptions = if (avoidBorders) {
            distinct.sortedBy { it.borderAnalysis?.crossesBorder == true }
        } else {
            distinct
        }
        Result.success(sortedOptions.take(safeMax))
    }

    private suspend fun runDistinctnessSecondPass(
        waypoints: List<RouteWaypoint>,
        routeName: String,
        previewStyles: List<RoutePreviewStyle>,
        isStrictRoadMode: Boolean,
        scenicCandidates: List<PoiResultItem>,
        safeMax: Int,
        distinct: MutableList<ComputedRoute>,
        avoidBorders: Boolean = false,
        allowedCountries: Set<String>? = null
    ): Throwable? {
        val shortestDistMeters = distinct
            .mapNotNull { it.distanceMeters.takeIf { d -> d.isFinite() && d > 0.0 } }
            .minOrNull() ?: 0.0
        val maxAllowedDistMeters = if (shortestDistMeters > 0.0) shortestDistMeters * 1.75 else Double.MAX_VALUE

        val acceptedStyleCodes = distinct.mapNotNull { it.styleCode.takeIf { c -> c.isNotBlank() } }.toSet()
        val unusedStyles = previewStyles.filter { it.code !in acceptedStyleCodes }
        val fallbackPool = if (isStrictRoadMode) {
            listOf(RoutePreviewStyle.EXTRA_CURVY, RoutePreviewStyle.NICEST, RoutePreviewStyle.CURVY, RoutePreviewStyle.TOURING)
        } else {
            listOf(RoutePreviewStyle.ADVENTURE, RoutePreviewStyle.GRAVEL_EXPLORER, RoutePreviewStyle.MOSTLY_ENDURO)
        }
        val altStyles = (unusedStyles + fallbackPool).distinct().take(2)

        val chunkedDirect = chunkLongLegWaypoints(waypoints)
        val fromWp = waypoints.first()
        val toWp = waypoints.last()
        val directAirMeters = GeoUtils.distanceMeters(fromWp.latitude, fromWp.longitude, toWp.latitude, toWp.longitude)

        val detourSpecs = if (directAirMeters >= 500.0) {
            if (isStrictRoadMode) {
                listOf(
                    Triple(RoutePreviewStyle.EXTRA_CURVY, +0.20, "Extra Curvy Loop L"),
                    Triple(RoutePreviewStyle.NICEST, -0.22, "Scenic Loop R")
                )
            } else {
                listOf(
                    Triple(RoutePreviewStyle.ADVENTURE, +0.20, "Adventure Loop L"),
                    Triple(RoutePreviewStyle.GRAVEL_EXPLORER, -0.22, "Gravel Loop R")
                )
            }
        } else {
            emptyList()
        }

        val candidates = mutableListOf<Pair<RoutePreviewStyle, Result<ComputedRoute>>>()
        coroutineScope {
            val altJobs = altStyles.flatMap { style ->
                listOf(1, 2).map { altIdx ->
                    async {
                        val res = brouterEngine.computeRoute(
                            waypoints = chunkedDirect,
                            profile = style.profile,
                            routeName = routeName,
                            alternativeIdx = altIdx,
                            brfOverrideName = style.brfName,
                            avoidBorders = avoidBorders
                        ).map { raw ->
                            val analyzed = attachBorderAnalysis(raw, waypoints)
                            if (allowedCountries != null && analyzed.borderAnalysis?.crossesBorder == true) {
                                refineBrouterBorderFree(
                                    initialRoute = analyzed,
                                    chunkedWaypoints = chunkedDirect,
                                    protectedWaypoints = waypoints,
                                    profile = style.profile,
                                    routeName = routeName,
                                    brfOverrideName = style.brfName,
                                    alternativeIdx = altIdx,
                                    allowedCountries = allowedCountries
                                )
                            } else {
                                analyzed
                            }
                        }
                        style to res
                    }
                }
            }

            val detourJobs = detourSpecs.mapNotNull { (style, signedOffset, label) ->
                val sideSign = if (signedOffset >= 0.0) 1.0 else -1.0
                val detourWp = buildPerpendicularDetourWaypoint(
                    from = fromWp,
                    to = toWp,
                    offsetFraction = abs(signedOffset),
                    sideSign = sideSign,
                    label = label,
                    profileCode = style.profile.code
                )
                if (allowedCountries != null) {
                    val detourCode = borderDetector.detectCountry(detourWp.latitude, detourWp.longitude)?.code
                    if (detourCode !in allowedCountries) {
                        return@mapNotNull null
                    }
                }
                val detourWaypoints = insertDetourWaypoint(waypoints, detourWp)
                val chunkedDetour = chunkLongLegWaypoints(detourWaypoints)
                async {
                    val res = brouterEngine.computeRoute(
                        waypoints = chunkedDetour,
                        profile = style.profile,
                        routeName = routeName,
                        alternativeIdx = 0,
                        brfOverrideName = style.brfName,
                        avoidBorders = avoidBorders
                    ).map { raw ->
                        val analyzed = attachBorderAnalysis(raw, detourWaypoints)
                        if (allowedCountries != null && analyzed.borderAnalysis?.crossesBorder == true) {
                            refineBrouterBorderFree(
                                initialRoute = analyzed,
                                chunkedWaypoints = chunkedDetour,
                                protectedWaypoints = detourWaypoints,
                                profile = style.profile,
                                routeName = routeName,
                                brfOverrideName = style.brfName,
                                alternativeIdx = 0,
                                allowedCountries = allowedCountries
                            )
                        } else {
                            analyzed
                        }
                    }
                    style to res
                }
            }

            candidates.addAll(altJobs.awaitAll())
            candidates.addAll(detourJobs.awaitAll())
        }

        var firstError: Throwable? = null
        val usedStylesNow = acceptedStyleCodes.toMutableSet()
        for ((style, res) in candidates) {
            if (distinct.size >= safeMax) break
            if (res.isFailure) {
                if (firstError == null) firstError = res.exceptionOrNull()
                continue
            }
            val rawRoute = res.getOrThrow()
            if (rawRoute.points.size < 2 || !rawRoute.distanceMeters.isFinite() || rawRoute.distanceMeters <= 0.0) {
                continue
            }
            if (rawRoute.distanceMeters > maxAllowedDistMeters) {
                continue
            }
            val isUnusedStyle = usedStylesNow.add(style.code)
            val enriched = if (isUnusedStyle) {
                enrichRoute(rawRoute, style.profile, style = style, scenicCandidates = scenicCandidates)
            } else {
                enrichRoute(rawRoute, style.profile, style = null, scenicCandidates = scenicCandidates).copy(
                    optionLabelEn = "${style.labelEn} (Alt)",
                    optionLabelSk = "${style.labelSk} (Alt)",
                    optionLabelTh = "${style.labelTh} (ทางเลือก)",
                    styleCode = ""
                )
            }
            if (distinct.none { existing -> isNearDuplicateRoute(existing, enriched) }) {
                distinct.add(enriched)
            }
        }
        return firstError
    }

    private suspend fun seekBestOffroadRoute(
        initialRoute: ComputedRoute,
        waypoints: List<RouteWaypoint>,
        style: RoutePreviewStyle,
        targetProfile: RoutingProfile,
        routeName: String,
        avoidBorders: Boolean,
        allowedCountries: Set<String>?
    ): ComputedRoute {
        val chunkedDirect = chunkLongLegWaypoints(waypoints)
        val brfNames = listOf(RoutePreviewStyle.HARD_ENDURO.brfName, style.brfName).distinct()
        val fromWp = waypoints.first()
        val toWp = waypoints.last()
        val directAirMeters = GeoUtils.distanceMeters(fromWp.latitude, fromWp.longitude, toWp.latitude, toWp.longitude)

        suspend fun computeCandidate(
            candidateWaypoints: List<RouteWaypoint>,
            protectedWaypoints: List<RouteWaypoint>,
            brfName: String,
            alternativeIdx: Int
        ): ComputedRoute? {
            val raw = brouterEngine.computeRoute(
                waypoints = candidateWaypoints,
                profile = targetProfile,
                routeName = routeName,
                alternativeIdx = alternativeIdx,
                brfOverrideName = brfName,
                avoidBorders = avoidBorders
            ).getOrNull() ?: return null
            val analyzed = attachBorderAnalysis(raw, protectedWaypoints)
            return if (allowedCountries != null && analyzed.borderAnalysis?.crossesBorder == true) {
                refineBrouterBorderFree(
                    initialRoute = analyzed,
                    chunkedWaypoints = candidateWaypoints,
                    protectedWaypoints = protectedWaypoints,
                    profile = targetProfile,
                    routeName = routeName,
                    brfOverrideName = brfName,
                    alternativeIdx = alternativeIdx,
                    allowedCountries = allowedCountries
                )
            } else {
                analyzed
            }
        }

        val soughtCandidates = coroutineScope {
            val altJobs = brfNames.flatMap { brf ->
                val indices = if (brf == style.brfName) listOf(1, 2) else listOf(0, 1, 2)
                indices.map { altIdx ->
                    async {
                        computeCandidate(
                            candidateWaypoints = chunkedDirect,
                            protectedWaypoints = waypoints,
                            brfName = brf,
                            alternativeIdx = altIdx
                        )
                    }
                }
            }

            val detourJobs = if (directAirMeters >= 500.0) {
                listOf(1.0 to "OffRoad Detour L", -1.0 to "OffRoad Detour R").mapNotNull { (sideSign, label) ->
                    val detourWp = buildPerpendicularDetourWaypoint(
                        from = fromWp,
                        to = toWp,
                        offsetFraction = 0.18,
                        sideSign = sideSign,
                        label = label,
                        profileCode = targetProfile.code
                    )
                    if (allowedCountries != null) {
                        val detourCode = borderDetector.detectCountry(detourWp.latitude, detourWp.longitude)?.code
                        if (detourCode !in allowedCountries) {
                            return@mapNotNull null
                        }
                    }
                    val detourWaypoints = insertDetourWaypoint(waypoints, detourWp)
                    val chunkedDetour = chunkLongLegWaypoints(detourWaypoints)
                    async {
                        computeCandidate(
                            candidateWaypoints = chunkedDetour,
                            protectedWaypoints = detourWaypoints,
                            brfName = RoutePreviewStyle.HARD_ENDURO.brfName,
                            alternativeIdx = 0
                        )
                    }
                }
            } else {
                emptyList()
            }

            (altJobs.awaitAll() + detourJobs.awaitAll())
                .filterNotNull()
                .filter { it.points.size >= 2 && it.distanceMeters.isFinite() && it.distanceMeters > 0.0 }
        }

        val combinedPool = listOf(initialRoute) + soughtCandidates
        val borderSafePool = if (avoidBorders && combinedPool.any { it.borderAnalysis?.crossesBorder == false }) {
            combinedPool.filter { it.borderAnalysis?.crossesBorder == false }
        } else {
            combinedPool
        }
        return selectBestOffroadCandidate(
            candidates = borderSafePool,
            preferHardOffroad = style == RoutePreviewStyle.HARD_ENDURO
        ) ?: initialRoute
    }

    private fun insertDetourWaypoint(
        waypoints: List<RouteWaypoint>,
        detour: RouteWaypoint
    ): List<RouteWaypoint> {
        if (waypoints.size <= 2) {
            return listOf(waypoints.first(), detour, waypoints.last())
        }
        val insertIdx = (waypoints.size / 2).coerceIn(1, waypoints.lastIndex)
        return buildList(waypoints.size + 1) {
            waypoints.forEachIndexed { index, wp ->
                if (index == insertIdx) add(detour)
                add(wp)
            }
        }
    }

    private fun enrichRoute(
        route: ComputedRoute,
        profile: RoutingProfile,
        style: RoutePreviewStyle? = null,
        scenicCandidates: List<PoiResultItem> = emptyList(),
        includedScenicNames: List<String> = emptyList()
    ): ComputedRoute {
        val curves = if (route.curveCount > 0) {
            route.curveCount
        } else {
            RouteDurationEstimator.countCurves(route.points)
        }
        val durationSec = if (profile.usesBrouter || route.durationSeconds <= 0L) {
            RouteDurationEstimator.estimateDurationSeconds(
                distanceMeters = route.distanceMeters,
                terrainBreakdown = route.terrainBreakdown,
                elevationGainMeters = route.elevationGainMeters,
                curveCount = curves,
                profile = profile,
                rawDurationSeconds = route.durationSeconds
            )
        } else {
            route.durationSeconds
        }
        val nearbyNames = findNearbyScenicPois(route.points, scenicCandidates, 800.0)
        val allScenicNames = (includedScenicNames + nearbyNames)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val borderAnalysis = route.borderAnalysis ?: borderDetector.analyzeRoute(route.points, route.waypoints)
        return route.copy(
            optionLabelEn = style?.labelEn ?: route.optionLabelEn.ifBlank { profile.labelEn },
            optionLabelSk = style?.labelSk ?: route.optionLabelSk.ifBlank { profile.labelSk },
            optionLabelTh = style?.labelTh ?: route.optionLabelTh.ifBlank { profile.labelTh },
            styleCode = style?.code ?: route.styleCode,
            curveCount = curves,
            durationSeconds = durationSec.coerceAtLeast(1L),
            scenicPoiCount = allScenicNames.size,
            scenicPoiNames = allScenicNames,
            borderAnalysis = borderAnalysis
        )
    }

    private fun attachBorderAnalysis(
        route: ComputedRoute,
        waypoints: List<RouteWaypoint> = route.waypoints
    ): ComputedRoute {
        val analysis = route.borderAnalysis ?: borderDetector.analyzeRoute(route.points, waypoints)
        return route.copy(borderAnalysis = analysis)
    }

    private fun domesticAllowedCountryCodes(waypoints: List<RouteWaypoint>): Set<String>? {
        val userWps = waypoints.filter { !it.isShapingPoint }.ifEmpty { waypoints }
        if (userWps.isEmpty()) return null
        val codes = userWps.mapNotNull { borderDetector.detectCountry(it.latitude, it.longitude)?.code }
        if (codes.size != userWps.size) return null
        val distinct = codes.toSet()
        return if (distinct.size == 1) distinct else null
    }

    private suspend fun refineBrouterBorderFree(
        initialRoute: ComputedRoute,
        chunkedWaypoints: List<RouteWaypoint>,
        protectedWaypoints: List<RouteWaypoint>,
        profile: RoutingProfile,
        routeName: String,
        brfOverrideName: String?,
        alternativeIdx: Int = 0,
        allowedCountries: Set<String>
    ): ComputedRoute {
        val initialAnalysis = initialRoute.borderAnalysis
            ?: borderDetector.analyzeRoute(initialRoute.points, protectedWaypoints)
        var bestRoute = initialRoute.copy(borderAnalysis = initialAnalysis)
        var bestAnalysis = initialAnalysis
        if (!bestAnalysis.crossesBorder) return bestRoute

        val accumulatedNogos = mutableListOf<NogoZone>()
        var currentRoute = bestRoute
        var currentAnalysis = bestAnalysis

        for (pass in 1..MAX_BORDER_NOGO_PASSES) {
            if (!currentAnalysis.crossesBorder) break
            val newZones = currentAnalysis.foreignExcursionCenters(
                allowedCountryCodes = allowedCountries,
                routePoints = currentRoute.points,
                protectedWaypoints = protectedWaypoints
            )
            if (newZones.isEmpty()) break
            accumulatedNogos.addAll(newZones)

            val retryRes = brouterEngine.computeRoute(
                waypoints = chunkedWaypoints,
                profile = profile,
                routeName = routeName,
                alternativeIdx = alternativeIdx,
                brfOverrideName = brfOverrideName,
                avoidBorders = true,
                nogoZones = accumulatedNogos
            )
            if (retryRes.isFailure) break
            val cand = retryRes.getOrThrow()
            val candAnalysis = borderDetector.analyzeRoute(cand.points, protectedWaypoints)
            val candWithBorder = cand.copy(borderAnalysis = candAnalysis)
            currentRoute = candWithBorder
            currentAnalysis = candAnalysis

            if (!candAnalysis.crossesBorder) {
                return candWithBorder
            }
            if (candAnalysis.crossings.size < bestAnalysis.crossings.size) {
                bestRoute = candWithBorder
                bestAnalysis = candAnalysis
            }
        }
        return bestRoute
    }

    private suspend fun routeSegment(
        waypoints: List<RouteWaypoint>,
        profile: RoutingProfile,
        name: String,
        brfOverrideName: String? = null,
        avoidBorders: Boolean = false
    ): Result<ComputedRoute> {
        val allowedCountries = if (avoidBorders) domesticAllowedCountryCodes(waypoints) else null
        if (profile.usesBrouter) {
            val chunked = chunkLongLegWaypoints(waypoints)
            val brouterRes = brouterEngine.computeRoute(
                waypoints = chunked,
                profile = profile,
                routeName = name,
                brfOverrideName = brfOverrideName,
                avoidBorders = avoidBorders
            )
            if (brouterRes.isSuccess) {
                val withBorder = attachBorderAnalysis(brouterRes.getOrThrow(), waypoints)
                return if (allowedCountries != null && withBorder.borderAnalysis?.crossesBorder == true) {
                    Result.success(
                        refineBrouterBorderFree(
                            initialRoute = withBorder,
                            chunkedWaypoints = chunked,
                            protectedWaypoints = waypoints,
                            profile = profile,
                            routeName = name,
                            brfOverrideName = brfOverrideName,
                            allowedCountries = allowedCountries
                        )
                    )
                } else {
                    Result.success(withBorder)
                }
            }

            // Graceful zero-API-key online OSRM fallback if local BRouter segment download or snap fails
            if (allowedCountries != null) {
                val osrmAltsRes = carEngine.computeZeroKeyOsrmAlternatives(waypoints, profile, name)
                if (osrmAltsRes.isSuccess) {
                    val analyzed = osrmAltsRes.getOrThrow().map { attachBorderAnalysis(it, waypoints) }
                    val borderFree = analyzed.firstOrNull { it.borderAnalysis?.crossesBorder == false }
                    if (borderFree != null) return Result.success(borderFree)
                    analyzed.firstOrNull()?.let { return Result.success(it) }
                }
            }
            val fallback = carEngine.computeZeroKeyOsrmFallback(waypoints, profile, name)
            return if (fallback.isSuccess) {
                fallback.map { attachBorderAnalysis(it, waypoints) }
            } else {
                brouterRes
            }
        }

        if (allowedCountries != null) {
            val altsRes = carEngine.computeRouteAlternatives(waypoints, profile, name)
            if (altsRes.isFailure) {
                return Result.failure(altsRes.exceptionOrNull()!!)
            }
            val analyzedAlts = altsRes.getOrThrow().map { attachBorderAnalysis(it, waypoints) }
            val borderFreeAlt = analyzedAlts.firstOrNull { it.borderAnalysis?.crossesBorder == false }
            if (borderFreeAlt != null) {
                return Result.success(borderFreeAlt)
            }
            val primaryCar = analyzedAlts.firstOrNull()
                ?: return Result.failure(IllegalStateException("No car route found"))
            val seedNogos = primaryCar.borderAnalysis?.foreignExcursionCenters(
                allowedCountryCodes = allowedCountries,
                routePoints = primaryCar.points,
                protectedWaypoints = waypoints
            ).orEmpty()
            if (seedNogos.isNotEmpty()) {
                val (brouterProfile, brouterBrf) = if (profile == RoutingProfile.CAR_SHORTEST) {
                    RoutingProfile.MOTO_TWISTY to "kurve-road-touring"
                } else {
                    RoutingProfile.MOTO_FAST to "kurve-road-fast"
                }
                val chunked = chunkLongLegWaypoints(waypoints)
                val brouterFallback = brouterEngine.computeRoute(
                    waypoints = chunked,
                    profile = brouterProfile,
                    routeName = name,
                    brfOverrideName = brouterBrf,
                    avoidBorders = true,
                    nogoZones = seedNogos
                )
                if (brouterFallback.isSuccess) {
                    val rawBrouter = attachBorderAnalysis(
                        brouterFallback.getOrThrow().copy(profileCode = profile.code),
                        waypoints
                    )
                    val refined = refineBrouterBorderFree(
                        initialRoute = rawBrouter,
                        chunkedWaypoints = chunked,
                        protectedWaypoints = waypoints,
                        profile = brouterProfile,
                        routeName = name,
                        brfOverrideName = brouterBrf,
                        allowedCountries = allowedCountries
                    ).copy(profileCode = profile.code)
                    if (refined.borderAnalysis?.crossesBorder == false) {
                        return Result.success(refined)
                    }
                }
            }
            return Result.success(primaryCar)
        }

        return carEngine.computeRoute(waypoints, profile, name)
            .map { attachBorderAnalysis(it, waypoints) }
    }

    companion object {
        const val MAX_BROUTER_LEG_KM = BrouterRoutingEngine.MAX_CHUNK_AIR_KM
        private const val MAX_BORDER_NOGO_PASSES = 3
        private const val DUPLICATE_DIST_RATIO_THRESHOLD = 0.08
        private const val DUPLICATE_INTERIOR_METERS_THRESHOLD = 250.0
        private const val DUPLICATE_INTERIOR_MATCH_RATIO_THRESHOLD = 0.65
        private const val DUPLICATE_TERRAIN_PERCENT_DIFF_THRESHOLD = 10

        fun chunkLongLegWaypoints(
            waypoints: List<RouteWaypoint>,
            maxAirKm: Double = MAX_BROUTER_LEG_KM
        ): List<RouteWaypoint> = BrouterRoutingEngine.splitLongLegWaypoints(waypoints, maxAirKm)

        fun orderStylesFastestFirst(styles: List<RoutePreviewStyle>): List<RoutePreviewStyle> {
            val (fastest, rest) = styles.partition { it == RoutePreviewStyle.FASTEST }
            return fastest + rest
        }

        fun stylesForMotorbikeTypes(
            bikeTypes: Set<MotorbikeType>,
            isCar: Boolean = false
        ): List<RoutePreviewStyle> {
            if (isCar) {
                return listOf(
                    RoutePreviewStyle.FASTEST,
                    RoutePreviewStyle.NO_HIGHWAYS,
                    RoutePreviewStyle.NICEST,
                    RoutePreviewStyle.TOURING
                )
            }
            val perTypeStyles = mapOf(
                MotorbikeType.ROAD_SPORT to listOf(
                    RoutePreviewStyle.CURVY,
                    RoutePreviewStyle.EXTRA_CURVY,
                    RoutePreviewStyle.FASTEST,
                    RoutePreviewStyle.TOURING,
                    RoutePreviewStyle.NICEST,
                    RoutePreviewStyle.NO_HIGHWAYS
                ),
                MotorbikeType.TOURING to listOf(
                    RoutePreviewStyle.TOURING,
                    RoutePreviewStyle.FASTEST,
                    RoutePreviewStyle.NICEST,
                    RoutePreviewStyle.CURVY,
                    RoutePreviewStyle.EXTRA_CURVY
                ),
                MotorbikeType.SCOOTER_URBAN to listOf(
                    RoutePreviewStyle.NO_HIGHWAYS,
                    RoutePreviewStyle.CURVY,
                    RoutePreviewStyle.NICEST,
                    RoutePreviewStyle.NO_ENDURO
                ),
                MotorbikeType.ADVENTURE to listOf(
                    RoutePreviewStyle.ADVENTURE,
                    RoutePreviewStyle.GRAVEL_EXPLORER,
                    RoutePreviewStyle.CURVY,
                    RoutePreviewStyle.NICEST
                ),
                MotorbikeType.ENDURO to listOf(
                    RoutePreviewStyle.MOSTLY_ENDURO,
                    RoutePreviewStyle.HARD_ENDURO,
                    RoutePreviewStyle.ADVENTURE,
                    RoutePreviewStyle.GRAVEL_EXPLORER
                )
            )
            if (bikeTypes.isEmpty()) {
                return perTypeStyles.getValue(MotorbikeType.ROAD_SPORT)
            }
            val lists = bikeTypes.mapNotNull { perTypeStyles[it] }
            val maxLen = lists.maxOfOrNull { it.size } ?: 0
            val merged = linkedSetOf<RoutePreviewStyle>()
            for (rank in 0 until maxLen) {
                for (list in lists) {
                    if (rank < list.size) {
                        merged.add(list[rank])
                    }
                }
            }
            val roadOnly = bikeTypes.all { it.isRoadOnly }
            return if (roadOnly) {
                merged.filter { it.isStrictRoadOnly }
            } else {
                merged.toList()
            }
        }

        fun buildPerpendicularDetourWaypoint(
            from: RouteWaypoint,
            to: RouteWaypoint,
            offsetFraction: Double,
            sideSign: Double,
            label: String,
            profileCode: String
        ): RouteWaypoint {
            val midLat = (from.latitude + to.latitude) * 0.5
            val midLon = (from.longitude + to.longitude) * 0.5
            val cosLat = cos(Math.toRadians(midLat)).coerceAtLeast(0.15)
            val dxMeters = (to.longitude - from.longitude) * cosLat * 111_320.0
            val dyMeters = (to.latitude - from.latitude) * 110_574.0
            val distMeters = hypot(dxMeters, dyMeters)
            val sign = if (sideSign >= 0.0) 1.0 else -1.0
            val safeFraction = offsetFraction.coerceIn(0.0, 0.75)
            val (detourLat, detourLon) = if (distMeters < 1.0) {
                midLat to midLon
            } else {
                val ux = dxMeters / distMeters
                val uy = dyMeters / distMeters
                val px = -uy
                val py = ux
                val offsetMeters = distMeters * safeFraction * sign
                val lat = (midLat + (py * offsetMeters) / 110_574.0).coerceIn(-85.0, 85.0)
                val rawLon = midLon + (px * offsetMeters) / (cosLat * 111_320.0)
                val lon = ((rawLon + 540.0) % 360.0) - 180.0
                lat to lon
            }
            return RouteWaypoint(
                id = "detour_${if (sign > 0) "L" else "R"}_${(safeFraction * 100.0).toInt()}",
                latitude = detourLat,
                longitude = detourLon,
                name = label,
                isShapingPoint = true,
                legProfileCode = profileCode
            )
        }

        fun buildPreviewStyles(primary: RoutingProfile): List<RoutePreviewStyle> = when (primary) {
            RoutingProfile.MOTO_FAST -> listOf(
                RoutePreviewStyle.FASTEST,
                RoutePreviewStyle.CURVY,
                RoutePreviewStyle.NO_ENDURO,
                RoutePreviewStyle.NICEST,
                RoutePreviewStyle.MOSTLY_ENDURO
            )
            RoutingProfile.MOTO_TWISTY -> listOf(
                RoutePreviewStyle.CURVY,
                RoutePreviewStyle.NO_ENDURO,
                RoutePreviewStyle.NICEST,
                RoutePreviewStyle.FASTEST,
                RoutePreviewStyle.MOSTLY_ENDURO
            )
            RoutingProfile.OFFROAD_ENDURO -> listOf(
                RoutePreviewStyle.MOSTLY_ENDURO,
                RoutePreviewStyle.ADVENTURE,
                RoutePreviewStyle.CURVY,
                RoutePreviewStyle.NICEST,
                RoutePreviewStyle.FASTEST
            )
            RoutingProfile.SHORTEST -> listOf(
                RoutePreviewStyle.NO_HIGHWAYS,
                RoutePreviewStyle.CURVY,
                RoutePreviewStyle.NO_ENDURO,
                RoutePreviewStyle.FASTEST,
                RoutePreviewStyle.NICEST
            )
            RoutingProfile.BICYCLE_TREKKING -> listOf(
                RoutePreviewStyle.CURVY,
                RoutePreviewStyle.NICEST,
                RoutePreviewStyle.ADVENTURE,
                RoutePreviewStyle.MOSTLY_ENDURO
            )
            RoutingProfile.CAR_FASTEST -> listOf(
                RoutePreviewStyle.FASTEST,
                RoutePreviewStyle.CURVY,
                RoutePreviewStyle.NO_ENDURO,
                RoutePreviewStyle.NICEST
            )
            RoutingProfile.CAR_SHORTEST -> listOf(
                RoutePreviewStyle.NO_HIGHWAYS,
                RoutePreviewStyle.NICEST,
                RoutePreviewStyle.CURVY,
                RoutePreviewStyle.FASTEST
            )
        }

        private val SCENIC_KEYWORDS = listOf(
            "viewpoint", "scenic", "lookout", "panorama", "vyhliad", "rozhlad",
            "pass", "saddle", "sedlo", "peak", "castle", "hrad", "waterfall",
            "lake", "tourist", "attraction", "monument"
        )

        private data class ScoredScenicCandidate(
            val poi: PoiResultItem,
            val progress: Double,
            val score: Double
        )

        fun selectScenicShapingPois(
            waypoints: List<RouteWaypoint>,
            candidates: List<PoiResultItem>
        ): List<PoiResultItem> {
            if (waypoints.size < 2 || candidates.isEmpty()) return emptyList()
            val start = waypoints.first()
            val end = waypoints.last()
            val airDist = GeoUtils.distanceMeters(start.latitude, start.longitude, end.latitude, end.longitude)
            val maxDetourMeters = maxOf(6_000.0, airDist * 0.30)

            val midLat = (start.latitude + end.latitude) * 0.5
            val cosLat = cos(Math.toRadians(midLat)).coerceAtLeast(0.15)
            val ex = (end.longitude - start.longitude) * cosLat * 111_320.0
            val ey = (end.latitude - start.latitude) * 110_574.0
            val segLenSq = ex * ex + ey * ey

            val scored = mutableListOf<ScoredScenicCandidate>()
            for (poi in candidates) {
                if (!poi.latitude.isFinite() || !poi.longitude.isFinite()) continue
                if (GeoUtils.distanceMeters(start.latitude, start.longitude, poi.latitude, poi.longitude) < 300.0) continue
                if (GeoUtils.distanceMeters(end.latitude, end.longitude, poi.latitude, poi.longitude) < 300.0) continue

                val px = (poi.longitude - start.longitude) * cosLat * 111_320.0
                val py = (poi.latitude - start.latitude) * 110_574.0
                val progress = if (segLenSq > 1.0) ((px * ex + py * ey) / segLenSq).coerceIn(0.0, 1.0) else 0.5
                if (airDist > 1_000.0 && (progress < 0.05 || progress > 0.95)) continue

                val lineDetour = hypot(px - progress * ex, py - progress * ey)
                if (lineDetour > maxDetourMeters) continue

                val descriptor = "${poi.category} ${poi.name}".lowercase()
                val keywordBonus = if (SCENIC_KEYWORDS.any { descriptor.contains(it) }) 40.0 else 10.0
                val ratingBonus = (poi.rating ?: 4.0) * 5.0
                val reviewBonus = minOf(10.0, (poi.userRatingCount ?: 0) / 50.0)
                val detourPenalty = (lineDetour / maxDetourMeters) * 25.0
                scored.add(
                    ScoredScenicCandidate(
                        poi = poi,
                        progress = progress,
                        score = keywordBonus + ratingBonus + reviewBonus - detourPenalty
                    )
                )
            }

            if (scored.isEmpty()) return emptyList()
            scored.sortByDescending { it.score }

            val minSpacingMeters = if (airDist > 3_000.0) 1_500.0 else 400.0
            val picked = mutableListOf<ScoredScenicCandidate>()
            for (cand in scored) {
                val tooClose = picked.any { existing ->
                    GeoUtils.distanceMeters(
                        existing.poi.latitude, existing.poi.longitude,
                        cand.poi.latitude, cand.poi.longitude
                    ) < minSpacingMeters
                }
                if (!tooClose) {
                    picked.add(cand)
                    if (picked.size >= 2) break
                }
            }
            return picked.sortedBy { it.progress }.map { it.poi }
        }

        private fun insertScenicShapingWaypoints(
            waypoints: List<RouteWaypoint>,
            scenicPois: List<PoiResultItem>
        ): List<RouteWaypoint> {
            if (waypoints.size < 2 || scenicPois.isEmpty()) return waypoints
            val shaping = scenicPois.mapIndexed { idx, poi ->
                RouteWaypoint(
                    id = "scenic_${idx}_${poi.id}",
                    latitude = poi.latitude,
                    longitude = poi.longitude,
                    name = poi.name.ifBlank { poi.localName.ifBlank { "Scenic Viewpoint" } },
                    isShapingPoint = true
                )
            }
            if (waypoints.size == 2) {
                return listOf(waypoints.first()) + shaping + waypoints.last()
            }
            val start = waypoints.first()
            val end = waypoints.last()
            val midLat = (start.latitude + end.latitude) * 0.5
            val cosLat = cos(Math.toRadians(midLat)).coerceAtLeast(0.15)
            val ex = (end.longitude - start.longitude) * cosLat * 111_320.0
            val ey = (end.latitude - start.latitude) * 110_574.0
            val segLenSq = ex * ex + ey * ey

            fun progressOf(lat: Double, lon: Double): Double {
                if (segLenSq <= 1.0) return 0.5
                val px = (lon - start.longitude) * cosLat * 111_320.0
                val py = (lat - start.latitude) * 110_574.0
                return ((px * ex + py * ey) / segLenSq).coerceIn(0.0, 1.0)
            }

            val result = waypoints.toMutableList()
            for (wp in shaping) {
                val wpProg = progressOf(wp.latitude, wp.longitude)
                var insertIdx = result.lastIndex
                for (i in 1 until result.lastIndex) {
                    if (progressOf(result[i].latitude, result[i].longitude) > wpProg) {
                        insertIdx = i
                        break
                    }
                }
                result.add(insertIdx, wp)
            }
            return result
        }

        fun findNearbyScenicPois(
            points: List<RoutePoint>,
            candidates: List<PoiResultItem>,
            maxDistanceMeters: Double = 800.0
        ): List<String> {
            if (points.isEmpty() || candidates.isEmpty()) return emptyList()
            val step = maxOf(1, points.size / 600)
            val sampled = if (step == 1) {
                points
            } else {
                buildList {
                    for (i in points.indices step step) add(points[i])
                    if (last() != points.last()) add(points.last())
                }
            }
            val minLat = sampled.minOf { it.latitude } - 0.01
            val maxLat = sampled.maxOf { it.latitude } + 0.01
            val minLon = sampled.minOf { it.longitude } - 0.015
            val maxLon = sampled.maxOf { it.longitude } + 0.015

            val names = linkedSetOf<String>()
            for (poi in candidates) {
                if (!poi.latitude.isFinite() || !poi.longitude.isFinite()) continue
                if (poi.latitude !in minLat..maxLat || poi.longitude !in minLon..maxLon) continue
                val (distMeters, _) = GeoUtils.minDistanceToPolylineMeters(poi.latitude, poi.longitude, sampled)
                if (distMeters <= maxDistanceMeters) {
                    val label = poi.name.ifBlank { poi.localName }.trim()
                    if (label.isNotEmpty()) names.add(label)
                }
            }
            return names.toList()
        }

        fun buildCandidateProfiles(primary: RoutingProfile): List<RoutingProfile> = when (primary) {
            RoutingProfile.MOTO_TWISTY -> listOf(
                RoutingProfile.MOTO_TWISTY,
                RoutingProfile.MOTO_FAST,
                RoutingProfile.OFFROAD_ENDURO
            )
            RoutingProfile.MOTO_FAST -> listOf(
                RoutingProfile.MOTO_FAST,
                RoutingProfile.MOTO_TWISTY,
                RoutingProfile.CAR_FASTEST
            )
            RoutingProfile.OFFROAD_ENDURO -> listOf(
                RoutingProfile.OFFROAD_ENDURO,
                RoutingProfile.BICYCLE_TREKKING,
                RoutingProfile.MOTO_TWISTY
            )
            RoutingProfile.BICYCLE_TREKKING -> listOf(
                RoutingProfile.BICYCLE_TREKKING,
                RoutingProfile.OFFROAD_ENDURO,
                RoutingProfile.MOTO_TWISTY
            )
            RoutingProfile.SHORTEST -> listOf(
                RoutingProfile.SHORTEST,
                RoutingProfile.MOTO_TWISTY,
                RoutingProfile.MOTO_FAST
            )
            RoutingProfile.CAR_FASTEST -> listOf(
                RoutingProfile.CAR_FASTEST,
                RoutingProfile.CAR_SHORTEST,
                RoutingProfile.MOTO_TWISTY
            )
            RoutingProfile.CAR_SHORTEST -> listOf(
                RoutingProfile.CAR_SHORTEST,
                RoutingProfile.CAR_FASTEST,
                RoutingProfile.MOTO_TWISTY
            )
        }

        fun selectBestOffroadCandidate(
            candidates: List<ComputedRoute>,
            preferHardOffroad: Boolean,
            maxDistanceRatio: Double = 2.2
        ): ComputedRoute? {
            if (candidates.isEmpty()) return null
            val shortestDist = candidates
                .mapNotNull { it.distanceMeters.takeIf { d -> d.isFinite() && d > 0.0 } }
                .minOrNull() ?: 0.0
            val eligible = if (shortestDist > 0.0) {
                val maxAllowed = shortestDist * maxDistanceRatio.coerceAtLeast(1.0)
                candidates.filter {
                    it.distanceMeters.isFinite() && it.distanceMeters > 0.0 && it.distanceMeters <= maxAllowed
                }.ifEmpty { candidates }
            } else {
                candidates
            }
            val useHardFirst = preferHardOffroad &&
                eligible.any { it.terrainBreakdown.hardOffroadShare() >= 0.03f }
            return eligible.maxWithOrNull(
                compareBy<ComputedRoute> { route ->
                    if (useHardFirst) route.terrainBreakdown.hardOffroadShare() else route.terrainBreakdown.offroadShare()
                }.thenBy { route ->
                    if (useHardFirst) route.terrainBreakdown.offroadShare() else route.terrainBreakdown.hardOffroadShare()
                }.thenByDescending { route ->
                    if (route.distanceMeters.isFinite() && route.distanceMeters > 0.0) route.distanceMeters else Double.MAX_VALUE
                }
            )
        }

        fun deduplicateRoutes(routes: List<ComputedRoute>): List<ComputedRoute> {
            val distinct = mutableListOf<ComputedRoute>()
            for (candidate in routes) {
                if (distinct.none { existing -> isNearDuplicateRoute(existing, candidate) }) {
                    distinct.add(candidate)
                }
            }
            return distinct
        }

        fun isNearDuplicateRoute(a: ComputedRoute, b: ComputedRoute): Boolean {
            if (a.encodedPolyline.isNotBlank() && a.encodedPolyline == b.encodedPolyline) {
                val maxTerrainDiff = RouteTerrainType.entries.maxOf { type ->
                    abs(a.terrainBreakdown.percent(type) - b.terrainBreakdown.percent(type))
                }
                if (maxTerrainDiff < DUPLICATE_TERRAIN_PERCENT_DIFF_THRESHOLD) return true
            }
            if (a.points.isEmpty() || b.points.isEmpty()) return false

            val maxDist = maxOf(a.distanceMeters, b.distanceMeters)
            if (maxDist > 0.0) {
                val distRatio = abs(a.distanceMeters - b.distanceMeters) / maxDist
                if (distRatio >= DUPLICATE_DIST_RATIO_THRESHOLD) return false
            }

            val maxTerrainDiff = RouteTerrainType.entries.maxOf { type ->
                abs(a.terrainBreakdown.percent(type) - b.terrainBreakdown.percent(type))
            }
            if (maxTerrainDiff >= DUPLICATE_TERRAIN_PERCENT_DIFF_THRESHOLD) return false

            val cumA = RouteTerrainClassifier.buildCumulativeDistances(a.points)
            val cumB = RouteTerrainClassifier.buildCumulativeDistances(b.points)
            val fractions = listOf(0.15, 0.35, 0.50, 0.65, 0.85)
            var closeMatches = 0
            for (frac in fractions) {
                val ptA = samplePointAtFraction(a.points, cumA, frac)
                val ptB = samplePointAtFraction(b.points, cumB, frac)
                val distMeters = GeoUtils.distanceMeters(
                    ptA.latitude, ptA.longitude,
                    ptB.latitude, ptB.longitude
                )
                if (distMeters <= DUPLICATE_INTERIOR_METERS_THRESHOLD) {
                    closeMatches++
                }
            }
            return (closeMatches.toDouble() / fractions.size.toDouble()) > DUPLICATE_INTERIOR_MATCH_RATIO_THRESHOLD
        }

        private fun samplePointAtFraction(
            points: List<RoutePoint>,
            cumDist: DoubleArray,
            fraction: Double
        ): RoutePoint {
            if (points.size == 1) return points.first()
            val total = cumDist.lastOrNull() ?: 0.0
            if (total <= 0.0) {
                val idx = ((points.lastIndex) * fraction).toInt().coerceIn(0, points.lastIndex)
                return points[idx]
            }
            val targetDist = total * fraction.coerceIn(0.0, 1.0)
            for (i in 1 until points.size) {
                if (cumDist[i] >= targetDist) {
                    val segLen = cumDist[i] - cumDist[i - 1]
                    val localFrac = if (segLen > 1e-6) (targetDist - cumDist[i - 1]) / segLen else 0.0
                    return GeoUtils.interpolatePoint(points[i - 1], points[i], localFrac)
                }
            }
            return points.last()
        }

        fun buildDirectBeelineRoute(
            waypoints: List<RouteWaypoint>,
            profile: RoutingProfile,
            routeName: String = "Direct Route",
            langCode: String = "en"
        ): ComputedRoute {
            val lang = AppLang.fromCode(langCode)
            if (waypoints.size < 2) {
                val pts = waypoints.map { RoutePoint(it.latitude, it.longitude) }
                return ComputedRoute(
                    routeId = UUID.randomUUID().toString(),
                    name = routeName,
                    profileCode = profile.code,
                    waypoints = waypoints,
                    points = pts,
                    legs = emptyList(),
                    instructions = emptyList(),
                    distanceMeters = 0.0,
                    durationSeconds = 1L,
                    elevationGainMeters = 0.0,
                    encodedPolyline = PolylineCodec.encode(pts),
                    terrainSegments = emptyList(),
                    terrainBreakdown = TerrainBreakdown(),
                    optionLabelEn = "Direct (No Road)",
                    optionLabelSk = "Priamo (Bez cesty)",
                    optionLabelTh = "ตรงไป (ไม่มีถนน)",
                    isDirectBeeline = true
                )
            }

            val stepsPerLeg = 16
            val beelineSpeedMps = 30.0 / 3.6
            val points = ArrayList<RoutePoint>((waypoints.size - 1) * stepsPerLeg + 1)
            val legSummaries = ArrayList<RouteLegSummary>(waypoints.size - 1)
            var totalDistance = 0.0

            for (i in 0 until waypoints.size - 1) {
                val from = waypoints[i]
                val to = waypoints[i + 1]
                val legDist = GeoUtils.distanceMeters(from.latitude, from.longitude, to.latitude, to.longitude)
                totalDistance += legDist

                val rawLegSec = (legDist / beelineSpeedMps).roundToLong()
                val legDur = if (legDist > 200.0) rawLegSec.coerceAtLeast(60L) else rawLegSec.coerceAtLeast(1L)
                legSummaries.add(
                    RouteLegSummary(
                        fromWaypointId = from.id,
                        toWaypointId = to.id,
                        profileCode = to.legProfileCode ?: profile.code,
                        distanceMeters = legDist,
                        durationSeconds = legDur,
                        elevationGainMeters = 0.0
                    )
                )

                for (step in 0..stepsPerLeg) {
                    if (i > 0 && step == 0) continue
                    val pt = when (step) {
                        0 -> RoutePoint(from.latitude, from.longitude)
                        stepsPerLeg -> RoutePoint(to.latitude, to.longitude)
                        else -> {
                            val frac = step.toDouble() / stepsPerLeg.toDouble()
                            RoutePoint(
                                latitude = from.latitude + (to.latitude - from.latitude) * frac,
                                longitude = from.longitude + (to.longitude - from.longitude) * frac
                            )
                        }
                    }
                    points.add(pt)
                }
            }

            val rawTotalSec = (totalDistance / beelineSpeedMps).roundToLong()
            val totalDuration = if (totalDistance > 200.0) rawTotalSec.coerceAtLeast(60L) else rawTotalSec.coerceAtLeast(1L)
            val startWp = waypoints.first()
            val endWp = waypoints.last()
            val defaultDest = when (lang) {
                AppLang.SK -> "Cieľ"
                AppLang.TH -> "จุดหมาย"
                AppLang.EN -> "Destination"
            }
            val destLabel = endWp.name.ifBlank { defaultDest }
            val departText = when (lang) {
                AppLang.SK -> "Choďte priamo smer $destLabel"
                AppLang.TH -> "มุ่งหน้าตรงไปยัง $destLabel"
                AppLang.EN -> "Head directly toward $destLabel"
            }
            val arriveText = when (lang) {
                AppLang.SK -> "Dorazili ste do: $destLabel"
                AppLang.TH -> "ถึง $destLabel แล้ว"
                AppLang.EN -> "Arrive at $destLabel"
            }
            val beelineRoad = when (lang) {
                AppLang.SK -> "Vzdušná čiara"
                AppLang.TH -> "เส้นทางตรง"
                AppLang.EN -> "Direct Beeline"
            }
            val instructions = listOf(
                RouteInstruction(
                    index = 0,
                    latitude = startWp.latitude,
                    longitude = startWp.longitude,
                    text = departText,
                    turnType = "DEPART",
                    distanceFromStartMeters = 0.0,
                    distanceToNextMeters = totalDistance,
                    roadName = beelineRoad
                ),
                RouteInstruction(
                    index = 1,
                    latitude = endWp.latitude,
                    longitude = endWp.longitude,
                    text = arriveText,
                    turnType = "ARRIVE",
                    distanceFromStartMeters = totalDistance,
                    distanceToNextMeters = 0.0,
                    roadName = ""
                )
            )

            return ComputedRoute(
                routeId = UUID.randomUUID().toString(),
                name = routeName,
                profileCode = profile.code,
                waypoints = waypoints,
                points = points,
                legs = legSummaries,
                instructions = instructions,
                distanceMeters = totalDistance,
                durationSeconds = totalDuration,
                elevationGainMeters = 0.0,
                encodedPolyline = PolylineCodec.encode(points),
                terrainSegments = emptyList(),
                terrainBreakdown = TerrainBreakdown(),
                optionLabelEn = "Direct (No Road)",
                optionLabelSk = "Priamo (Bez cesty)",
                optionLabelTh = "ตรงไป (ไม่มีถนน)",
                isDirectBeeline = true
            )
        }
    }
}
