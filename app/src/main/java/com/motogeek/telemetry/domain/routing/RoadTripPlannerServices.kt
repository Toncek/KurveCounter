package com.motogeek.telemetry.domain.routing

import com.motogeek.telemetry.domain.poi.PoiResultItem
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Analyzes outbound vs return leg overlap for circular road trips and builds
 * perpendicular return via-points and outbound midpoint nogo zones to enforce distinct loops.
 */
object LoopOverlapAnalyzer {
    const val MAX_ALLOWED_OVERLAP_PCT = 20.0
    const val START_FINISH_EXCLUSION_METERS = 5_000.0
    const val MIN_UNIQUE_LOOP_SHARE_PCT = 50.0
    const val UNIQUE_LOOP_EXCLUSION_METERS = 400.0
    private const val MIN_NOGO_RADIUS_METERS = 250.0
    private const val MAX_NOGO_RADIUS_METERS = 2_500.0
    private const val PROTECTED_WAYPOINT_CLEARANCE_METERS = 600.0

    fun findOutboundSplitIndex(
        points: List<RoutePoint>,
        anchorLat: Double? = null,
        anchorLon: Double? = null
    ): Int {
        if (points.size < 2) return 0
        if (points.size == 2) return 1

        if (anchorLat != null && anchorLon != null && anchorLat.isFinite() && anchorLon.isFinite()) {
            var bestIdx = 1
            var bestDist = Double.MAX_VALUE
            for (i in 1 until points.lastIndex) {
                val p = points[i]
                val d = GeoUtils.distanceMeters(p.latitude, p.longitude, anchorLat, anchorLon)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            return bestIdx
        }

        val start = points.first()
        var farthestIdx = 1
        var farthestDist = -1.0
        for (i in 1 until points.lastIndex) {
            val p = points[i]
            val d = GeoUtils.distanceMeters(start.latitude, start.longitude, p.latitude, p.longitude)
            if (d > farthestDist) {
                farthestDist = d
                farthestIdx = i
            }
        }
        return farthestIdx
    }

    fun computeOutboundReturnOverlapPercent(
        points: List<RoutePoint>,
        splitIndex: Int = -1,
        exclusionMeters: Double = START_FINISH_EXCLUSION_METERS,
        proximityThresholdMeters: Double = 120.0
    ): Double {
        val slices = sliceOutboundAndReturn(points, splitIndex, exclusionMeters) ?: return 0.0
        val (returnLen, overlappingMeters) = measureReturnOverlapMeters(
            outboundSlice = slices.first,
            returnSlice = slices.second,
            proximityThresholdMeters = proximityThresholdMeters
        )
        if (returnLen <= 0.0) return 0.0
        return ((overlappingMeters / returnLen) * 100.0).coerceIn(0.0, 100.0)
    }

    /**
     * Computes the percentage of the route consisting of unique (non-retraced) road beyond
     * [exclusionMeters] from start/finish: `0%` for full out-and-back, `~50%` for 50/50 lollipop,
     * `~100%` for a clean circular loop.
     */
    fun computeUniqueRoutePercent(
        points: List<RoutePoint>,
        splitIndex: Int = -1,
        exclusionMeters: Double = UNIQUE_LOOP_EXCLUSION_METERS,
        proximityThresholdMeters: Double = 120.0
    ): Double {
        val slices = sliceOutboundAndReturn(points, splitIndex, exclusionMeters) ?: return 0.0
        val outboundLen = polylineLengthMeters(slices.first)
        val (returnLen, overlappingMeters) = measureReturnOverlapMeters(
            outboundSlice = slices.first,
            returnSlice = slices.second,
            proximityThresholdMeters = proximityThresholdMeters
        )
        val totalLen = outboundLen + returnLen
        if (totalLen <= 0.0) return 0.0
        return (((totalLen - 2.0 * overlappingMeters) / totalLen) * 100.0).coerceIn(0.0, 100.0)
    }

    fun isGenuineUniqueLoop(
        points: List<RoutePoint>,
        splitIndex: Int = -1,
        minUniquePct: Double = MIN_UNIQUE_LOOP_SHARE_PCT
    ): Boolean = computeUniqueRoutePercent(points, splitIndex) >= minUniquePct

    fun exceedsOverlapLimit(overlapPct: Double): Boolean =
        overlapPct.isFinite() && overlapPct > MAX_ALLOWED_OVERLAP_PCT

    private fun sliceOutboundAndReturn(
        points: List<RoutePoint>,
        splitIndex: Int,
        exclusionMeters: Double
    ): Pair<List<RoutePoint>, List<RoutePoint>>? {
        if (points.size < 4) return null
        val effectiveSplit = if (splitIndex in 1 until points.lastIndex) {
            splitIndex
        } else {
            findOutboundSplitIndex(points)
        }
        if (effectiveSplit !in 1 until points.lastIndex) return null

        val cumDist = RouteTerrainClassifier.buildCumulativeDistances(points)
        val totalDist = cumDist.lastOrNull() ?: 0.0
        val safeExclusion = exclusionMeters.coerceAtLeast(0.0)
        if (totalDist <= safeExclusion * 2.0) return null

        val splitDist = cumDist[effectiveSplit]
        val outboundStartDist = safeExclusion
        if (splitDist <= outboundStartDist + 50.0) return null

        val returnStartDist = maxOf(splitDist, outboundStartDist)
        val returnEndDist = (totalDist - safeExclusion).coerceAtLeast(returnStartDist)
        if (returnEndDist <= returnStartDist + 50.0) return null

        val outboundSlice = slicePolylineByDistance(
            points = points.subList(0, effectiveSplit + 1),
            cumDist = cumDist.sliceArray(0..effectiveSplit),
            startDistMeters = outboundStartDist,
            endDistMeters = splitDist
        )
        val returnSlice = slicePolylineByDistance(
            points = points,
            cumDist = cumDist,
            startDistMeters = returnStartDist,
            endDistMeters = returnEndDist
        )
        if (outboundSlice.size < 2 || returnSlice.size < 2) return null
        return outboundSlice to returnSlice
    }

    private fun polylineLengthMeters(points: List<RoutePoint>): Double {
        var len = 0.0
        for (i in 0 until points.lastIndex) {
            val a = points[i]
            val b = points[i + 1]
            val segLen = GeoUtils.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
            if (segLen.isFinite() && segLen > 0.0) len += segLen
        }
        return len
    }

    private fun measureReturnOverlapMeters(
        outboundSlice: List<RoutePoint>,
        returnSlice: List<RoutePoint>,
        proximityThresholdMeters: Double
    ): Pair<Double, Double> {
        var evaluatedMeters = 0.0
        var overlappingMeters = 0.0
        val maxSubStepMeters = 100.0

        for (i in 0 until returnSlice.lastIndex) {
            val a = returnSlice[i]
            val b = returnSlice[i + 1]
            val segLen = GeoUtils.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
            if (!segLen.isFinite() || segLen <= 1e-3) continue

            val steps = ceil(segLen / maxSubStepMeters).toInt().coerceIn(1, 200)
            val subLen = segLen / steps.toDouble()
            for (step in 0 until steps) {
                val midFrac = (step + 0.5) / steps.toDouble()
                val midPt = GeoUtils.interpolatePoint(a, b, midFrac)
                val (minDist, _) = GeoUtils.minDistanceToPolylineMeters(
                    midPt.latitude,
                    midPt.longitude,
                    outboundSlice
                )
                evaluatedMeters += subLen
                if (minDist.isFinite() && minDist <= proximityThresholdMeters) {
                    overlappingMeters += subLen
                }
            }
        }
        return evaluatedMeters to overlappingMeters
    }

    fun buildPerpendicularReturnViaPoints(
        startLat: Double,
        startLon: Double,
        destLat: Double,
        destLon: Double,
        offsetRatio: Double = 0.32,
        sideSign: Double = 1.0
    ): List<Pair<Double, Double>> {
        if (!startLat.isFinite() || !startLon.isFinite() || !destLat.isFinite() || !destLon.isFinite()) {
            return emptyList()
        }
        val midLat = (startLat + destLat) * 0.5
        val cosLat = cos(Math.toRadians(midLat)).coerceAtLeast(0.15)
        // Return vector: Destination -> Start
        val dx = (startLon - destLon) * cosLat * 111_320.0
        val dy = (startLat - destLat) * 110_574.0
        val chordMeters = hypot(dx, dy)
        if (chordMeters < 500.0) return emptyList()

        val ux = dx / chordMeters
        val uy = dy / chordMeters
        val sign = if (sideSign >= 0.0) 1.0 else -1.0
        val px = -uy * sign
        val py = ux * sign
        val safeRatio = offsetRatio.coerceIn(0.10, 0.75)
        val offsetMeters = chordMeters * safeRatio

        val fractions = if (chordMeters >= 15_000.0) listOf(0.35, 0.65) else listOf(0.50)
        return fractions.map { frac ->
            val baseX = dx * frac + px * offsetMeters
            val baseY = dy * frac + py * offsetMeters
            val lat = (destLat + baseY / 110_574.0).coerceIn(-85.0, 85.0)
            val rawLon = destLon + baseX / (cosLat * 111_320.0)
            val lon = ((rawLon + 540.0) % 360.0) - 180.0
            lat to lon
        }
    }

    fun buildOutboundMidpointNogos(
        points: List<RoutePoint>,
        splitIndex: Int,
        protectedWaypoints: List<RouteWaypoint> = emptyList()
    ): List<NogoZone> {
        if (points.size < 3) return emptyList()
        val effectiveSplit = if (splitIndex in 1 until points.lastIndex) {
            splitIndex
        } else {
            findOutboundSplitIndex(points)
        }
        if (effectiveSplit < 1) return emptyList()

        val outboundPts = points.subList(0, effectiveSplit + 1)
        val cumDist = RouteTerrainClassifier.buildCumulativeDistances(outboundPts)
        val outboundTotal = cumDist.lastOrNull() ?: 0.0
        if (outboundTotal < 4_000.0) return emptyList()

        val desiredRadius = (outboundTotal * 0.12).coerceIn(800.0, MAX_NOGO_RADIUS_METERS)
        val sampleFractions = listOf(0.35, 0.50, 0.65)
        val zones = mutableListOf<NogoZone>()

        for (frac in sampleFractions) {
            val targetDist = outboundTotal * frac
            val center = interpolateAtDistance(outboundPts, cumDist, targetDist)
            var allowedRadius = desiredRadius
            for (wp in protectedWaypoints) {
                if (!wp.latitude.isFinite() || !wp.longitude.isFinite()) continue
                val d = GeoUtils.distanceMeters(center.latitude, center.longitude, wp.latitude, wp.longitude)
                allowedRadius = minOf(allowedRadius, d - PROTECTED_WAYPOINT_CLEARANCE_METERS)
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

    private fun slicePolylineByDistance(
        points: List<RoutePoint>,
        cumDist: DoubleArray,
        startDistMeters: Double,
        endDistMeters: Double
    ): List<RoutePoint> {
        if (points.size < 2 || endDistMeters <= startDistMeters) return emptyList()
        val out = mutableListOf<RoutePoint>()
        out.add(interpolateAtDistance(points, cumDist, startDistMeters))
        for (i in points.indices) {
            if (cumDist[i] > startDistMeters && cumDist[i] < endDistMeters) {
                out.add(points[i])
            }
        }
        out.add(interpolateAtDistance(points, cumDist, endDistMeters))
        return out
    }

    private fun interpolateAtDistance(
        points: List<RoutePoint>,
        cumDist: DoubleArray,
        targetDistMeters: Double
    ): RoutePoint {
        if (points.size == 1 || targetDistMeters <= 0.0) return points.first()
        val total = cumDist.lastOrNull() ?: 0.0
        if (targetDistMeters >= total) return points.last()
        for (i in 1 until points.size) {
            if (cumDist[i] >= targetDistMeters) {
                val segLen = cumDist[i] - cumDist[i - 1]
                val frac = if (segLen > 1e-6) (targetDistMeters - cumDist[i - 1]) / segLen else 0.0
                return GeoUtils.interpolatePoint(points[i - 1], points[i], frac)
            }
        }
        return points.last()
    }
}

/**
 * Injects fatigue reset stops every min(90 min, 100 km) weighted by terrain speed,
 * snaps them to nearby scenic/cafe/lunch POIs within +/-10 km along route and <= 3 km detour,
 * extracts up to 3 pass-by highlights, and produces vertical riding legs.
 */
object FatigueStopInjectionService {
    const val MAX_CONTINUOUS_RIDING_MIN = 90.0
    const val MAX_CONTINUOUS_DISTANCE_KM = 100.0
    const val SEARCH_ALONG_ROUTE_KM = 10.0
    const val MAX_DETOUR_KM = 3.0

    private const val FINISH_EXCLUSION_KM = 25.0
    private const val DESTINATION_EXCLUSION_KM = 12.0
    private const val HIGHLIGHT_MAX_DETOUR_METERS = 1_500.0
    private const val MAX_HIGHLIGHT_STOPS = 3

    private data class RouteSample(
        val point: RoutePoint,
        val cumDistKm: Double,
        val cumRidingMin: Double
    )

    fun injectFatigueAndHighlightStops(
        points: List<RoutePoint>,
        totalRidingDurationMin: Int,
        terrainSegments: List<RouteTerrainSegment> = emptyList(),
        candidatePois: List<PoiResultItem> = emptyList(),
        mainDestination: RouteStop? = null,
        startName: String = "Start",
        finishName: String = "Finish",
        departureHour24: Int = 9,
        outboundSplitIndex: Int = -1
    ): Pair<List<RouteStop>, List<RouteLeg>> {
        if (points.size < 2) {
            val singleLeg = RouteLeg(
                index = 0,
                fromName = startName,
                toName = finishName,
                distanceKm = 0.0,
                ridingDurationMin = totalRidingDurationMin.coerceAtLeast(0),
                breakAfterMin = 0,
                isReturnLeg = false,
                stop = null
            )
            return emptyList<RouteStop>() to listOf(singleLeg)
        }

        val samples = buildTerrainWeightedSamples(points, totalRidingDurationMin, terrainSegments)
        val totalDistKm = samples.last().cumDistKm
        val effectiveTotalRidingMin = if (totalRidingDurationMin > 0) {
            totalRidingDurationMin
        } else {
            samples.last().cumRidingMin.roundToInt().coerceAtLeast(1)
        }

        val destDistKm: Double?
        val destRidingMin: Double?
        val resolvedMainDest: RouteStop?
        if (mainDestination != null) {
            val (_, nearestIdx) = GeoUtils.minDistanceToPolylineMeters(
                mainDestination.lat,
                mainDestination.lng,
                points
            )
            val destPoint = points.getOrElse(nearestIdx) { points[points.size / 2] }
            val matchedSample = samples.minByOrNull {
                GeoUtils.distanceMeters(it.point.latitude, it.point.longitude, destPoint.latitude, destPoint.longitude)
            } ?: samples[samples.size / 2]
            destDistKm = matchedSample.cumDistKm
            destRidingMin = matchedSample.cumRidingMin
            resolvedMainDest = mainDestination.copy(
                category = RouteStopCategory.DESTINATION,
                triggerType = RouteStopTriggerType.DESTINATION,
                isPlannedStop = true,
                distanceFromStartKm = destDistKm
            )
        } else {
            destDistKm = null
            destRidingMin = null
            resolvedMainDest = null
        }

        val splitDistKm = if (outboundSplitIndex in 1 until points.lastIndex) {
            val splitPt = points[outboundSplitIndex]
            samples.minByOrNull {
                GeoUtils.distanceMeters(it.point.latitude, it.point.longitude, splitPt.latitude, splitPt.longitude)
            }?.cumDistKm ?: (destDistKm ?: (totalDistKm * 0.5))
        } else {
            destDistKm ?: (totalDistKm * 0.5)
        }

        val usedPoiIds = mutableSetOf<String>()
        val plannedStops = mutableListOf<RouteStop>()

        var lastResetDistKm = 0.0
        var lastResetRidingMin = 0.0
        var accumulatedBreakMin = 0
        var destInserted = false
        var lunchScheduled = false
        var suppressedBeforeDest = false
        var stopCounter = 0

        for (i in 1 until samples.size) {
            val sample = samples[i]

            if (resolvedMainDest != null && !destInserted && destDistKm != null && sample.cumDistKm >= destDistKm) {
                plannedStops.add(resolvedMainDest)
                accumulatedBreakMin += resolvedMainDest.suggestedBreakMin.coerceAtLeast(0)
                lastResetDistKm = destDistKm
                lastResetRidingMin = destRidingMin ?: sample.cumRidingMin
                destInserted = true
                suppressedBeforeDest = false
                continue
            }

            if (sample.cumDistKm <= lastResetDistKm) continue

            val continuousDistKm = sample.cumDistKm - lastResetDistKm
            val continuousRidingMin = sample.cumRidingMin - lastResetRidingMin

            val hitTimeLimit = continuousRidingMin >= MAX_CONTINUOUS_RIDING_MIN
            val hitDistLimit = continuousDistKm >= MAX_CONTINUOUS_DISTANCE_KM
            if (!hitTimeLimit && !hitDistLimit) continue

            if (totalDistKm - sample.cumDistKm < FINISH_EXCLUSION_KM) {
                continue
            }
            if (destDistKm != null && abs(sample.cumDistKm - destDistKm) < DESTINATION_EXCLUSION_KM) {
                if (sample.cumDistKm < destDistKm) {
                    suppressedBeforeDest = true
                }
                continue
            }
            if (suppressedBeforeDest && !destInserted) continue

            val triggeredByTime = if (hitTimeLimit && hitDistLimit) {
                (continuousRidingMin / MAX_CONTINUOUS_RIDING_MIN) >= (continuousDistKm / MAX_CONTINUOUS_DISTANCE_KM)
            } else {
                hitTimeLimit
            }

            val triggerEtaMin = sample.cumRidingMin.roundToInt() + accumulatedBreakMin
            val clockMin = ((departureHour24.coerceIn(0, 23) * 60) + triggerEtaMin) % (24 * 60)
            val isMiddayWindow = clockMin in (11 * 60 + 30)..(14 * 60)

            val snapped = snapFatigueStopToPoi(
                samples = samples,
                triggerDistKm = sample.cumDistKm,
                totalDistKm = totalDistKm,
                minSafeDistKm = lastResetDistKm + 5.0,
                destDistKm = destDistKm,
                candidatePois = candidatePois,
                usedPoiIds = usedPoiIds,
                isMiddayWindow = isMiddayWindow
            )

            val stopDistKm: Double
            val stopRidingMin: Double
            val stopLat: Double
            val stopLng: Double
            val stopName: String
            val stopCategory: RouteStopCategory
            val stopId: String

            if (snapped != null) {
                val (poi, cat, snapDistKm, snapRidingMin) = snapped
                usedPoiIds.add(poiIdentity(poi))
                stopId = "stop_fatigue_${++stopCounter}_${poi.id.ifBlank { stopCounter }}"
                stopName = poi.name.ifBlank { poi.localName }.ifBlank { defaultNameForCategory(cat, stopCounter) }
                stopLat = poi.latitude
                stopLng = poi.longitude
                stopCategory = cat
                stopDistKm = snapDistKm
                stopRidingMin = snapRidingMin
            } else {
                stopId = "stop_fatigue_${++stopCounter}"
                stopCategory = if (isMiddayWindow && !lunchScheduled) RouteStopCategory.FOOD else RouteStopCategory.REST_AREA
                stopName = if (stopCategory == RouteStopCategory.FOOD) "Midday Rest & Lunch Stop" else "Scenic Rest Area"
                stopLat = sample.point.latitude
                stopLng = sample.point.longitude
                stopDistKm = sample.cumDistKm
                stopRidingMin = sample.cumRidingMin
            }

            val isLunchBreak = isMiddayWindow && !lunchScheduled &&
                (stopCategory == RouteStopCategory.FOOD || snapped == null)
            val breakMin = if (isLunchBreak) {
                lunchScheduled = true
                45
            } else {
                15
            }
            val reason = buildFatigueReason(triggeredByTime, stopCategory, isLunchBreak)

            plannedStops.add(
                RouteStop(
                    id = stopId,
                    name = stopName,
                    lat = stopLat,
                    lng = stopLng,
                    category = stopCategory,
                    triggerType = RouteStopTriggerType.FATIGUE_RULE,
                    reason = reason,
                    distanceFromStartKm = stopDistKm,
                    etaMin = stopRidingMin.roundToInt() + accumulatedBreakMin,
                    suggestedBreakMin = breakMin,
                    isPlannedStop = true
                )
            )
            accumulatedBreakMin += breakMin
            lastResetDistKm = stopDistKm
            lastResetRidingMin = stopRidingMin
        }

        if (resolvedMainDest != null && !destInserted) {
            plannedStops.add(resolvedMainDest)
        }

        val sortedPlanned = plannedStops.sortedBy { it.distanceFromStartKm }

        // Recompute exact sequential ETA, distanceFromPreviousKm, durationFromPreviousMin, and RouteLegs
        var runningBreakMin = 0
        var prevDistKm = 0.0
        var prevRidingMinInt = 0
        val finalizedPlanned = mutableListOf<RouteStop>()
        val legs = mutableListOf<RouteLeg>()

        for ((idx, stop) in sortedPlanned.withIndex()) {
            val stopRidingMinInt = interpolateRidingMinAtDist(samples, stop.distanceFromStartKm, effectiveTotalRidingMin)
                .coerceIn(prevRidingMinInt, effectiveTotalRidingMin)
            val legDistKm = (stop.distanceFromStartKm - prevDistKm).coerceAtLeast(0.0)
            val legRidingMin = (stopRidingMinInt - prevRidingMinInt).coerceAtLeast(0)
            val etaMin = stopRidingMinInt + runningBreakMin
            val finalizedStop = stop.copy(
                distanceFromPreviousKm = legDistKm,
                durationFromPreviousMin = legRidingMin,
                etaMin = etaMin
            )
            finalizedPlanned.add(finalizedStop)

            val legMidKm = (prevDistKm + stop.distanceFromStartKm) * 0.5
            val isReturn = legMidKm > splitDistKm + 0.25 && stop.triggerType != RouteStopTriggerType.DESTINATION
            legs.add(
                RouteLeg(
                    index = idx,
                    fromName = if (idx == 0) startName else finalizedPlanned[idx - 1].name,
                    toName = finalizedStop.name,
                    distanceKm = legDistKm,
                    ridingDurationMin = legRidingMin,
                    breakAfterMin = finalizedStop.suggestedBreakMin,
                    isReturnLeg = isReturn,
                    stop = finalizedStop
                )
            )

            runningBreakMin += finalizedStop.suggestedBreakMin.coerceAtLeast(0)
            prevDistKm = finalizedStop.distanceFromStartKm
            prevRidingMinInt = stopRidingMinInt
        }

        val finalLegDistKm = (totalDistKm - prevDistKm).coerceAtLeast(0.0)
        val finalLegRidingMin = (effectiveTotalRidingMin - prevRidingMinInt).coerceAtLeast(0)
        legs.add(
            RouteLeg(
                index = legs.size,
                fromName = finalizedPlanned.lastOrNull()?.name ?: startName,
                toName = finishName,
                distanceKm = finalLegDistKm,
                ridingDurationMin = finalLegRidingMin,
                breakAfterMin = 0,
                isReturnLeg = finalizedPlanned.isNotEmpty() || outboundSplitIndex > 0,
                stop = null
            )
        )

        val highlightStops = extractPassByHighlights(
            points = points,
            samples = samples,
            totalDistKm = totalDistKm,
            totalRidingMin = effectiveTotalRidingMin,
            candidatePois = candidatePois,
            usedPoiIds = usedPoiIds,
            plannedStops = finalizedPlanned
        )

        val allStops = (finalizedPlanned + highlightStops).sortedBy { it.distanceFromStartKm }
        return allStops to legs
    }

    private data class SnappedPoiCandidate(
        val poi: PoiResultItem,
        val category: RouteStopCategory,
        val snapDistKm: Double,
        val snapRidingMin: Double,
        val score: Double
    )

    private fun snapFatigueStopToPoi(
        samples: List<RouteSample>,
        triggerDistKm: Double,
        totalDistKm: Double,
        minSafeDistKm: Double,
        destDistKm: Double?,
        candidatePois: List<PoiResultItem>,
        usedPoiIds: Set<String>,
        isMiddayWindow: Boolean
    ): SnappedPoiCandidate? {
        if (candidatePois.isEmpty()) return null
        val minAlongKm = maxOf(minSafeDistKm, triggerDistKm - SEARCH_ALONG_ROUTE_KM)
        val maxAlongKm = minOf(totalDistKm - 2.0, triggerDistKm + SEARCH_ALONG_ROUTE_KM)
        if (maxAlongKm <= minAlongKm) return null

        val windowSamples = samples.filter { it.cumDistKm in minAlongKm..maxAlongKm }
        if (windowSamples.size < 2) return null
        val windowPts = windowSamples.map { it.point }

        var best: SnappedPoiCandidate? = null
        for (poi in candidatePois) {
            if (!poi.latitude.isFinite() || !poi.longitude.isFinite()) continue
            if (poiIdentity(poi) in usedPoiIds) continue

            val (detourMeters, localIdx) = GeoUtils.minDistanceToPolylineMeters(
                poi.latitude,
                poi.longitude,
                windowPts
            )
            val detourKm = detourMeters / 1000.0
            if (!detourKm.isFinite() || detourKm > MAX_DETOUR_KM) continue

            val matchedSample = windowSamples[localIdx.coerceIn(0, windowSamples.lastIndex)]
            if (destDistKm != null && abs(matchedSample.cumDistKm - destDistKm) < 4.0) continue

            val cat = classifyPoiCategory(poi)
            val tierScore = categoryPriorityScore(cat, isMiddayWindow)
            val detourPenalty = detourKm * 20.0
            val alongOffsetPenalty = abs(matchedSample.cumDistKm - triggerDistKm) * 1.5
            val ratingBonus = (poi.rating ?: 0.0).coerceIn(0.0, 5.0) * 4.0
            val totalScore = tierScore + ratingBonus - detourPenalty - alongOffsetPenalty

            if (best == null || totalScore > best.score) {
                best = SnappedPoiCandidate(
                    poi = poi,
                    category = cat,
                    snapDistKm = matchedSample.cumDistKm,
                    snapRidingMin = matchedSample.cumRidingMin,
                    score = totalScore
                )
            }
        }
        return best
    }

    private fun extractPassByHighlights(
        points: List<RoutePoint>,
        samples: List<RouteSample>,
        totalDistKm: Double,
        totalRidingMin: Int,
        candidatePois: List<PoiResultItem>,
        usedPoiIds: Set<String>,
        plannedStops: List<RouteStop>
    ): List<RouteStop> {
        if (candidatePois.isEmpty() || totalDistKm < 10.0) return emptyList()
        val picked = mutableListOf<Pair<RouteStop, Double>>()
        val localUsed = usedPoiIds.toMutableSet()

        val scored = candidatePois.mapNotNull { poi ->
            if (!poi.latitude.isFinite() || !poi.longitude.isFinite()) return@mapNotNull null
            if (poiIdentity(poi) in localUsed) return@mapNotNull null
            val cat = classifyPoiCategory(poi)
            if (cat != RouteStopCategory.VIEWPOINT && cat != RouteStopCategory.TEMPLE) {
                val desc = "${poi.category} ${poi.name}".lowercase(Locale.ROOT)
                val isScenic = desc.contains("waterfall") || desc.contains("castle") ||
                    desc.contains("monument") || desc.contains("peak") || desc.contains("pass") ||
                    desc.contains("attraction") || desc.contains("hrad") || desc.contains("vodop")
                if (!isScenic) return@mapNotNull null
            }

            val (detourM, ptIdx) = GeoUtils.minDistanceToPolylineMeters(poi.latitude, poi.longitude, points)
            if (!detourM.isFinite() || detourM > HIGHLIGHT_MAX_DETOUR_METERS) return@mapNotNull null

            val pt = points[ptIdx.coerceIn(0, points.lastIndex)]
            val matchedSample = samples.minByOrNull {
                GeoUtils.distanceMeters(it.point.latitude, it.point.longitude, pt.latitude, pt.longitude)
            } ?: return@mapNotNull null

            if (matchedSample.cumDistKm < 3.0 || matchedSample.cumDistKm > totalDistKm - 3.0) return@mapNotNull null
            val tooCloseToPlanned = plannedStops.any {
                abs(it.distanceFromStartKm - matchedSample.cumDistKm) < 2.0
            }
            if (tooCloseToPlanned) return@mapNotNull null

            val score = RoundtripPlannerEngine.scoreScenicPoi(poi) - (detourM / 1000.0) * 10.0
            Triple(poi, matchedSample, score)
        }.sortedByDescending { it.third }

        for ((poi, sample, _) in scored) {
            if (picked.size >= MAX_HIGHLIGHT_STOPS) break
            val tooCloseToPicked = picked.any { abs(it.second - sample.cumDistKm) < 5.0 }
            if (tooCloseToPicked) continue

            localUsed.add(poiIdentity(poi))
            val cat = classifyPoiCategory(poi)
            val ridingMinAtStop = interpolateRidingMinAtDist(samples, sample.cumDistKm, totalRidingMin)
            val breaksBefore = plannedStops
                .filter { it.distanceFromStartKm <= sample.cumDistKm }
                .sumOf { it.suggestedBreakMin }
            val prevPlannedDist = plannedStops
                .lastOrNull { it.distanceFromStartKm <= sample.cumDistKm }
                ?.distanceFromStartKm ?: 0.0
            val prevPlannedMin = plannedStops
                .lastOrNull { it.distanceFromStartKm <= sample.cumDistKm }
                ?.let { interpolateRidingMinAtDist(samples, it.distanceFromStartKm, totalRidingMin) } ?: 0

            val stop = RouteStop(
                id = "highlight_${picked.size + 1}_${poi.id.ifBlank { picked.size + 1 }}",
                name = poi.name.ifBlank { poi.localName }.ifBlank { "Scenic Highlight" },
                lat = poi.latitude,
                lng = poi.longitude,
                category = cat,
                triggerType = RouteStopTriggerType.HIGHLIGHT,
                reason = "Scenic pass-by: ${poi.category.ifBlank { cat.name.lowercase(Locale.ROOT) }}",
                distanceFromStartKm = sample.cumDistKm,
                distanceFromPreviousKm = (sample.cumDistKm - prevPlannedDist).coerceAtLeast(0.0),
                durationFromPreviousMin = (ridingMinAtStop - prevPlannedMin).coerceAtLeast(0),
                etaMin = ridingMinAtStop + breaksBefore,
                suggestedBreakMin = 0,
                isPlannedStop = false
            )
            picked.add(stop to sample.cumDistKm)
        }
        return picked.map { it.first }
    }

    private fun buildTerrainWeightedSamples(
        points: List<RoutePoint>,
        totalRidingDurationMin: Int,
        terrainSegments: List<RouteTerrainSegment>
    ): List<RouteSample> {
        val edgeTerrains = Array(points.size - 1) { RouteTerrainType.PAVED }
        for (seg in terrainSegments) {
            val s = seg.startPointIndex.coerceIn(0, edgeTerrains.lastIndex)
            val e = seg.endPointIndex.coerceIn(0, points.lastIndex)
            for (idx in s until e) {
                edgeTerrains[idx] = seg.terrain
            }
        }

        val rawSubSamples = mutableListOf<RouteSample>()
        var accDistKm = 0.0
        var accRawMin = 0.0
        rawSubSamples.add(RouteSample(points.first(), 0.0, 0.0))

        for (i in 0 until points.lastIndex) {
            val a = points[i]
            val b = points[i + 1]
            val segKm = GeoUtils.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude) / 1000.0
            if (!segKm.isFinite() || segKm <= 0.0) continue

            val speedKmh = terrainSpeedKmh(edgeTerrains[i])
            val steps = ceil(segKm / 1.0).toInt().coerceIn(1, 100)
            val subKm = segKm / steps.toDouble()
            val subMin = (subKm / speedKmh) * 60.0

            for (step in 1..steps) {
                val frac = step.toDouble() / steps.toDouble()
                val pt = if (step == steps) b else GeoUtils.interpolatePoint(a, b, frac)
                accDistKm += subKm
                accRawMin += subMin
                rawSubSamples.add(RouteSample(pt, accDistKm, accRawMin))
            }
        }

        if (totalRidingDurationMin <= 0 || accRawMin <= 0.0) {
            return rawSubSamples
        }

        val scale = totalRidingDurationMin.toDouble() / accRawMin
        return rawSubSamples.map { sample ->
            sample.copy(cumRidingMin = sample.cumRidingMin * scale)
        }
    }

    private fun interpolateRidingMinAtDist(
        samples: List<RouteSample>,
        targetDistKm: Double,
        totalRidingMin: Int
    ): Int {
        if (samples.isEmpty() || targetDistKm <= 0.0) return 0
        val totalDist = samples.last().cumDistKm
        if (totalDist <= 0.0 || targetDistKm >= totalDist) return totalRidingMin
        for (i in 1 until samples.size) {
            if (samples[i].cumDistKm >= targetDistKm) {
                val prev = samples[i - 1]
                val curr = samples[i]
                val span = curr.cumDistKm - prev.cumDistKm
                val frac = if (span > 1e-6) (targetDistKm - prev.cumDistKm) / span else 0.0
                val min = prev.cumRidingMin + (curr.cumRidingMin - prev.cumRidingMin) * frac
                return min.roundToInt().coerceIn(0, totalRidingMin)
            }
        }
        return totalRidingMin
    }

    private fun terrainSpeedKmh(terrain: RouteTerrainType): Double = when (terrain) {
        RouteTerrainType.ROAD -> 94.0
        RouteTerrainType.PAVED -> 64.0
        RouteTerrainType.UNPAVED -> 36.0
        RouteTerrainType.ENDURO -> 22.0
    }

    private fun categoryPriorityScore(category: RouteStopCategory, isMiddayWindow: Boolean): Double = when (category) {
        RouteStopCategory.FOOD -> if (isMiddayWindow) 600.0 else 200.0
        RouteStopCategory.VIEWPOINT -> 500.0
        RouteStopCategory.CAFE -> 400.0
        RouteStopCategory.TEMPLE -> 300.0
        RouteStopCategory.FUEL -> 100.0
        RouteStopCategory.REST_AREA, RouteStopCategory.DESTINATION -> 50.0
    }

    fun classifyPoiCategory(poi: PoiResultItem): RouteStopCategory {
        val descriptor = buildString {
            append(poi.category).append(' ')
            append(poi.name).append(' ')
            append(poi.localName).append(' ')
            append(poi.englishName.orEmpty()).append(' ')
            append(poi.description.orEmpty())
        }.lowercase(Locale.ROOT)

        return when {
            containsAny(
                descriptor,
                "cafe", "coffee", "espresso", "káva", "kava", "kaviareň", "kaviaren"
            ) -> RouteStopCategory.CAFE
            containsAny(
                descriptor,
                "restaurant", "food", "bistro", "diner", "eatery", "koliba", "motorest",
                "lunch", "reštaurácia", "restauracia", "jedlo"
            ) || (!poi.cuisine.isNullOrBlank() && !poi.cuisine.contains("coffee", ignoreCase = true)) ->
                RouteStopCategory.FOOD
            containsAny(
                descriptor,
                "temple", "wat", "shrine", "sanctuary", "place_of_worship", "place of worship",
                "monastery", "abbey", "pagoda", "cathedral", "basilica", "church", "chapel",
                "mosque", "kláštor", "klastor", "kostol", "chrám", "chram"
            ) -> RouteStopCategory.TEMPLE
            containsAny(
                descriptor,
                "viewpoint", "lookout", "panorama", "vyhliad", "rozhľad", "rozhlad",
                "waterfall", "vodopád", "vodopad", "peak", "pass", "saddle", "sedlo",
                "castle", "hrad", "monument", "sights", "attraction"
            ) -> RouteStopCategory.VIEWPOINT
            containsAny(descriptor, "fuel", "petrol", "gas station", "benzín", "benzin", "palivo") ->
                RouteStopCategory.FUEL
            else -> RouteStopCategory.REST_AREA
        }
    }

    private fun buildFatigueReason(
        triggeredByTime: Boolean,
        category: RouteStopCategory,
        isLunchBreak: Boolean
    ): String {
        val triggerPrefix = if (triggeredByTime) "90-min reset" else "100 km stretch"
        if (isLunchBreak) {
            return "$triggerPrefix + midday lunch stop"
        }
        val suffix = when (category) {
            RouteStopCategory.VIEWPOINT -> "scenic viewpoint"
            RouteStopCategory.CAFE -> "coffee break"
            RouteStopCategory.TEMPLE -> "temple & stretch"
            RouteStopCategory.FOOD -> "food break"
            RouteStopCategory.FUEL -> "fuel & stretch"
            RouteStopCategory.REST_AREA, RouteStopCategory.DESTINATION -> "rest break"
        }
        return "$triggerPrefix + $suffix"
    }

    private fun defaultNameForCategory(category: RouteStopCategory, idx: Int): String = when (category) {
        RouteStopCategory.VIEWPOINT -> "Scenic Viewpoint #$idx"
        RouteStopCategory.CAFE -> "Roadside Cafe #$idx"
        RouteStopCategory.TEMPLE -> "Temple Stop #$idx"
        RouteStopCategory.FOOD -> "Lunch Stop #$idx"
        RouteStopCategory.FUEL -> "Fuel Stop #$idx"
        RouteStopCategory.REST_AREA -> "Rest Area #$idx"
        RouteStopCategory.DESTINATION -> "Destination"
    }

    private fun poiIdentity(poi: PoiResultItem): String =
        poi.id.ifBlank { "${poi.latitude}_${poi.longitude}_${poi.name}" }

    private fun containsAny(haystack: String, vararg needles: String): Boolean =
        needles.any { haystack.contains(it) }
}

/**
 * Produces 3-5 concise, concrete "Why This Route" bullets referencing real stops,
 * distance markers, fatigue/lunch breaks, curve count, and loop uniqueness %.
 */
object RouteHighlightExtractor {
    fun extractHighlights(
        plannedStops: List<RouteStop>,
        highlightStops: List<RouteStop>,
        totalDistanceKm: Double,
        ridingDurationMin: Int,
        overlapPercentage: Double,
        curveCount: Int,
        mainDestinationName: String? = null,
        returnCorridorHint: String? = null,
        endGoalLabel: String? = null
    ): List<String> {
        val safeDistKm = totalDistanceKm.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val safeOverlap = if (overlapPercentage.isFinite()) overlapPercentage else 0.0
        val uniquenessPct = (100.0 - safeOverlap).roundToInt().coerceIn(0, 100)
        val bullets = mutableListOf<String>()
        val isOneWayEndGoal = !endGoalLabel.isNullOrBlank()
        val trimmedDest = mainDestinationName?.trim()?.takeIf { it.isNotEmpty() }

        // 1. Loop uniqueness & destination (or one-way end-goal summary)
        if (isOneWayEndGoal) {
            val destLabel = trimmedDest ?: "Destination"
            bullets.add("Finish at $endGoalLabel: $destLabel (${safeDistKm.roundToInt()} km)")
        } else {
            val destPart = trimmedDest
                ?.let { "Loop to $it (${safeDistKm.roundToInt()} km)" }
                ?: "${safeDistKm.roundToInt()} km circular loop"
            val corridorPart = returnCorridorHint?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { " returning via $it" }.orEmpty()
            bullets.add("$destPart — $uniquenessPct% unique roads$corridorPart")
        }

        // 2. Curves / riding flow
        val durationText = formatDuration(ridingDurationMin)
        if (curveCount > 0) {
            bullets.add("$curveCount curves across $durationText of riding")
        } else if (ridingDurationMin > 0) {
            val suffix = if (isOneWayEndGoal) "" else " with varied outbound/return corridors"
            bullets.add("$durationText of riding over ${safeDistKm.roundToInt()} km$suffix")
        }

        // 3. Planned fatigue / lunch breaks (up to 2)
        val breakStops = plannedStops.filter { it.triggerType == RouteStopTriggerType.FATIGUE_RULE }
        for (stop in breakStops.take(2)) {
            val kmMark = stop.distanceFromStartKm.roundToInt()
            bullets.add("${stop.name} at km $kmMark (${stop.reason}, ${stop.suggestedBreakMin} min break)")
        }

        // 4. Pass-by highlights or scenic planned stops
        if (highlightStops.isNotEmpty()) {
            val labels = highlightStops.take(3).joinToString(", ") {
                "${it.name} (km ${it.distanceFromStartKm.roundToInt()})"
            }
            bullets.add("Scenic pass-bys: $labels")
        } else if (breakStops.isEmpty() || isOneWayEndGoal) {
            val destStop = plannedStops.firstOrNull { it.triggerType == RouteStopTriggerType.DESTINATION }
            if (destStop != null) {
                if (isOneWayEndGoal) {
                    bullets.add("Destination highlight: ${destStop.name} ($endGoalLabel, km ${destStop.distanceFromStartKm.roundToInt()})")
                } else {
                    bullets.add("Turnaround highlight at ${destStop.name} (km ${destStop.distanceFromStartKm.roundToInt()})")
                }
            }
        }

        // Pad to minimum 3 concrete bullets if needed
        if (bullets.size < 3) {
            bullets.add("Smart 90-min / 100-km pacing across ${safeDistKm.roundToInt()} km ($durationText riding)")
        }
        if (bullets.size < 3) {
            if (isOneWayEndGoal) {
                bullets.add("Point-to-point scenic ride to ${trimmedDest ?: "destination"} (${safeDistKm.roundToInt()} km)")
            } else {
                bullets.add("Outbound and return legs avoid >20% road overlap (${safeOverlap.roundToInt()}% shared)")
            }
        }

        return bullets.distinct().take(5)
    }

    private fun formatDuration(totalMin: Int): String {
        val safe = totalMin.coerceAtLeast(0)
        val h = safe / 60
        val m = safe % 60
        return when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h"
            else -> "${m}m"
        }
    }
}
