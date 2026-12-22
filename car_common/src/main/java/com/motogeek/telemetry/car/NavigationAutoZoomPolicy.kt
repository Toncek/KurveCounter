package com.motogeek.telemetry.car

import kotlin.math.abs
import kotlin.math.ceil

/**
 * Google Maps–style speed- and maneuver-aware automatic zoom & 3D tilt policy,
 * shared between the phone map view and the Android Auto display.
 */
object NavigationAutoZoomPolicy {
    const val MANUAL_ZOOM_HOLD_MS = 12_000L
    const val FREE_RIDE_MIN_SPEED_KMH = 5.0
    const val DEFAULT_DEADBAND = 0.08
    const val DEFAULT_ALPHA = 0.25
    const val DEFAULT_MAX_STEP = 0.35

    fun shouldApplyAutoZoom(
        isNavigating: Boolean,
        isRiding: Boolean,
        speedKmh: Double,
        autoZoomBySpeed: Boolean,
        isManualZoomHeld: Boolean
    ): Boolean {
        if (!autoZoomBySpeed || isManualZoomHeld) return false
        val moving = speedKmh.isFinite() && speedKmh >= FREE_RIDE_MIN_SPEED_KMH
        return isNavigating || isRiding || moving
    }

    private val SPEED_KNOTS_KMH = doubleArrayOf(15.0, 30.0, 50.0, 70.0, 90.0, 110.0, 130.0)
    private val ZOOM_KNOTS = doubleArrayOf(17.2, 16.8, 16.2, 15.5, 14.8, 14.1, 13.4)

    private const val CAR_ZOOM_OFFSET = -0.35
    private const val MIN_ZOOM = 12.8
    private const val MAX_ZOOM = 17.5
    private const val MANEUVER_ZOOM_START_METERS = 350.0
    private const val MANEUVER_ZOOM_PEAK_METERS = 50.0

    fun computeTargetZoom(
        speedKmh: Double,
        distanceToNextManeuverMeters: Double = Double.POSITIVE_INFINITY,
        turnType: String = "STRAIGHT",
        isCarDisplay: Boolean = false
    ): Double {
        val safeSpeed = speedKmh.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val baseZoom = interpolateCurve(safeSpeed, SPEED_KNOTS_KMH, ZOOM_KNOTS) +
            if (isCarDisplay) CAR_ZOOM_OFFSET else 0.0

        val isActionableTurn = turnType.isNotBlank() &&
            !turnType.equals("STRAIGHT", ignoreCase = true) &&
            !turnType.equals("CONTINUE", ignoreCase = true)

        val maneuverZoom = if (
            isActionableTurn &&
            distanceToNextManeuverMeters.isFinite() &&
            distanceToNextManeuverMeters in 0.0..MANEUVER_ZOOM_START_METERS
        ) {
            val blend = ((MANEUVER_ZOOM_START_METERS - distanceToNextManeuverMeters) /
                (MANEUVER_ZOOM_START_METERS - MANEUVER_ZOOM_PEAK_METERS)).coerceIn(0.0, 1.0)
            val peakZoom = if (isCarDisplay) 16.9 else 17.2
            baseZoom + (peakZoom - baseZoom) * blend
        } else {
            baseZoom
        }

        return maxOf(baseZoom, maneuverZoom).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    fun computeTargetTilt(
        speedKmh: Double,
        is3dFollow: Boolean,
        distanceToNextManeuverMeters: Double = Double.POSITIVE_INFINITY,
        turnType: String = "STRAIGHT"
    ): Double {
        if (!is3dFollow) return 0.0
        val safeSpeed = speedKmh.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val speedFraction = ((safeSpeed - 25.0) / 85.0).coerceIn(0.0, 1.0)
        val baseTilt = 42.0 + 10.0 * speedFraction

        val isActionableTurn = turnType.isNotBlank() &&
            !turnType.equals("STRAIGHT", ignoreCase = true) &&
            !turnType.equals("CONTINUE", ignoreCase = true)

        if (isActionableTurn && distanceToNextManeuverMeters.isFinite() && distanceToNextManeuverMeters in 0.0..150.0) {
            val blend = ((150.0 - distanceToNextManeuverMeters) / 100.0).coerceIn(0.0, 1.0)
            return baseTilt + (44.0 - baseTilt) * blend
        }
        return baseTilt
    }

    fun smoothZoom(
        currentZoom: Double,
        targetZoom: Double,
        maxStepPerUpdate: Double = DEFAULT_MAX_STEP,
        alpha: Double = DEFAULT_ALPHA,
        deadband: Double = DEFAULT_DEADBAND
    ): Double {
        if (!targetZoom.isFinite()) return currentZoom
        if (!currentZoom.isFinite() || currentZoom <= 2.0) return targetZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val diff = targetZoom - currentZoom
        if (abs(diff) < deadband) return currentZoom
        val step = (diff * alpha).coerceIn(-maxStepPerUpdate, maxStepPerUpdate)
        return (currentZoom + step).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    private fun interpolateCurve(x: Double, xs: DoubleArray, ys: DoubleArray): Double {
        if (x <= xs.first()) return ys.first()
        if (x >= xs.last()) return ys.last()
        for (i in 0 until xs.size - 1) {
            if (x <= xs[i + 1]) {
                val frac = (x - xs[i]) / (xs[i + 1] - xs[i])
                return ys[i] + (ys[i + 1] - ys[i]) * frac
            }
        }
        return ys.last()
    }
}

/**
 * Pure-Kotlin geometry and camera-padding utilities optimizing route rendering and
 * forward road lookahead on Android Auto displays.
 */
object CarRouteGeometryOptimizer {
    const val DEFAULT_MAX_CAR_ROUTE_POINTS = 1200

    /**
     * Simplifies dense route polylines (e.g. 10k+ points on 130 km routes) to keep
     * Android Auto GeoJSON serialization and MapLibre GPU line upload fast while
     * preserving endpoints and sharp turns.
     */
    fun simplifyForCarDisplay(
        points: List<CarRoutePoint>,
        maxPoints: Int = DEFAULT_MAX_CAR_ROUTE_POINTS
    ): List<CarRoutePoint> {
        if (points.size <= 2) return points.filter { it.latitude.isFinite() && it.longitude.isFinite() }
        val limit = maxPoints.coerceAtLeast(2)

        val cleaned = ArrayList<CarRoutePoint>(points.size)
        for (p in points) {
            if (!p.latitude.isFinite() || !p.longitude.isFinite()) continue
            val prev = cleaned.lastOrNull()
            if (prev == null ||
                abs(p.latitude - prev.latitude) >= 1e-5 ||
                abs(p.longitude - prev.longitude) >= 1e-5
            ) {
                cleaned.add(p)
            }
        }
        if (cleaned.size <= limit) return cleaned

        val stride = ceil((cleaned.size - 1).toDouble() / (limit - 1).toDouble()).toInt().coerceAtLeast(2)
        val out = ArrayList<CarRoutePoint>(limit)
        out.add(cleaned.first())
        var idx = stride
        while (idx < cleaned.lastIndex) {
            out.add(cleaned[idx])
            idx += stride
        }
        val last = cleaned.last()
        if (out.last() != last) {
            out.add(last)
        }
        return out
    }

    fun buildRouteGeoJson(points: List<CarRoutePoint>): String {
        if (points.size < 2) {
            return """{"type":"FeatureCollection","features":[]}"""
        }
        val sb = StringBuilder(points.size * 24 + 96)
        sb.append("""{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"LineString","coordinates":[""")
        var written = 0
        for (p in points) {
            if (!p.latitude.isFinite() || !p.longitude.isFinite()) continue
            if (written > 0) sb.append(',')
            sb.append('[').append(p.longitude).append(',').append(p.latitude).append(']')
            written++
        }
        if (written < 2) {
            return """{"type":"FeatureCollection","features":[]}"""
        }
        sb.append("""]}}]}""")
        return sb.toString()
    }

    fun buildTerrainGeoJson(segments: List<CarTerrainSegment>): String {
        if (segments.isEmpty()) {
            return """{"type":"FeatureCollection","features":[]}"""
        }
        val totalPts = segments.sumOf { it.points.size }
        val sb = StringBuilder(totalPts * 24 + segments.size * 96 + 64)
        sb.append("""{"type":"FeatureCollection","features":[""")
        var featureCount = 0
        for (seg in segments) {
            if (seg.points.size < 2) continue
            val startPos = sb.length
            if (featureCount > 0) sb.append(',')
            sb.append("""{"type":"Feature","properties":{"color":"""").append(seg.colorHex)
                .append(""""},"geometry":{"type":"LineString","coordinates":[""")
            var written = 0
            for (p in seg.points) {
                if (!p.latitude.isFinite() || !p.longitude.isFinite()) continue
                if (written > 0) sb.append(',')
                sb.append('[').append(p.longitude).append(',').append(p.latitude).append(']')
                written++
            }
            if (written < 2) {
                sb.setLength(startPos)
                continue
            }
            sb.append("""]}}""")
            featureCount++
        }
        if (featureCount == 0) {
            return """{"type":"FeatureCollection","features":[]}"""
        }
        sb.append("]}")
        return sb.toString()
    }

    /**
     * Computes MapLibre camera padding [left, top, right, bottom] inside the Android Auto
     * safe visible area. During active navigation, biases the vehicle puck into the lower
     * third of the visible area so ~65–70% of the viewport shows the road ahead.
     */
    fun computeNavigationCameraPadding(
        surfaceWidthPx: Int,
        surfaceHeightPx: Int,
        visibleLeft: Int,
        visibleTop: Int,
        visibleRight: Int,
        visibleBottom: Int,
        isNavigating: Boolean
    ): IntArray {
        if (surfaceWidthPx <= 1 || surfaceHeightPx <= 1) return intArrayOf(0, 0, 0, 0)
        val left = visibleLeft.coerceIn(0, surfaceWidthPx - 1)
        val top = visibleTop.coerceIn(0, surfaceHeightPx - 1)
        val right = (surfaceWidthPx - visibleRight).coerceIn(0, surfaceWidthPx - 1)
        val bottom = (surfaceHeightPx - visibleBottom).coerceIn(0, surfaceHeightPx - 1)
        if (left + right >= surfaceWidthPx || top + bottom >= surfaceHeightPx) {
            return intArrayOf(0, 0, 0, 0)
        }

        if (!isNavigating) {
            return intArrayOf(left, top, right, bottom)
        }

        val visibleHeight = (surfaceHeightPx - top - bottom).coerceAtLeast(1)
        val lookaheadBias = (visibleHeight * 0.32).toInt()
        val maxExtraTop = ((surfaceHeightPx - top - bottom) * 0.45).toInt().coerceAtLeast(0)
        val biasedTop = top + lookaheadBias.coerceAtMost(maxExtraTop)
        return intArrayOf(left, biasedTop, right, bottom)
    }
}
