package com.motogeek.telemetry.car

import androidx.car.app.model.Distance
import androidx.car.app.navigation.model.LaneDirection
import androidx.car.app.navigation.model.Maneuver
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarCommonUnitTest {

    @Test
    fun frameThrottlePolicyCapsActiveAndThrottlesIdle() {
        assertEquals(CarFrameThrottlePolicy.ACTIVE_INTERVAL_MS, CarFrameThrottlePolicy.minIntervalMs(true))
        assertEquals(CarFrameThrottlePolicy.IDLE_INTERVAL_MS, CarFrameThrottlePolicy.minIntervalMs(false))

        // Active frame within 33ms returns remaining delay
        assertEquals(23L, CarFrameThrottlePolicy.computeDelayMs(isRendering = true, elapsedMs = 10L, force = false))
        assertEquals(0L, CarFrameThrottlePolicy.computeDelayMs(isRendering = true, elapsedMs = 40L, force = false))

        // Idle frame throttled to 1000ms unless forced
        assertEquals(900L, CarFrameThrottlePolicy.computeDelayMs(isRendering = false, elapsedMs = 100L, force = false))
        assertEquals(0L, CarFrameThrottlePolicy.computeDelayMs(isRendering = false, elapsedMs = 100L, force = true))
    }

    @Test
    fun voiceIntentParserExtractsGeoCoordinatesAndQueries() {
        val geoWithLabel = CarVoiceIntentParser.parseGeoOrQuery("geo:48.1486,17.1077?q=Slovnaft+Fuel", null)
        assertNotNull(geoWithLabel)
        assertEquals(48.1486, geoWithLabel!!.latitude!!, 1e-6)
        assertEquals(17.1077, geoWithLabel.longitude!!, 1e-6)
        assertEquals("Slovnaft Fuel", geoWithLabel.query)

        val geoZeroQuery = CarVoiceIntentParser.parseGeoOrQuery("geo:0,0?q=Coffee+Bratislava", null)
        assertNotNull(geoZeroQuery)
        assertNull(geoZeroQuery!!.latitude)
        assertNull(geoZeroQuery.longitude)
        assertEquals("Coffee Bratislava", geoZeroQuery.query)

        val gnavCoords = CarVoiceIntentParser.parseGeoOrQuery("google.navigation:q=48.2000,17.3000(Pezinska+Baba)", null)
        assertNotNull(gnavCoords)
        assertEquals(48.2, gnavCoords!!.latitude!!, 1e-6)
        assertEquals(17.3, gnavCoords.longitude!!, 1e-6)
        assertEquals("Pezinska Baba", gnavCoords.query)

        val plainExtra = CarVoiceIntentParser.parseGeoOrQuery(null, "Nearest gas station")
        assertNotNull(plainExtra)
        assertNull(plainExtra!!.latitude)
        assertEquals("Nearest gas station", plainExtra.query)

        assertNull(CarVoiceIntentParser.parseGeoOrQuery("   ", ""))
    }

    @Test
    fun maneuverMapperProducesDistinctManeuversAndLaneGuidance() {
        val left = CarManeuverMapper.mapTurn("LEFT")
        assertEquals(Maneuver.TYPE_TURN_NORMAL_LEFT, left.maneuverType)
        assertEquals(R.drawable.ic_car_turn_left, left.iconResId)
        assertEquals(2, left.lanes.size)
        assertTrue(left.lanes[0].directions.first().isRecommended)
        assertEquals(LaneDirection.SHAPE_NORMAL_LEFT, left.lanes[0].directions.first().shape)

        val right = CarManeuverMapper.mapTurn("SHARP_RIGHT")
        assertEquals(Maneuver.TYPE_TURN_SHARP_RIGHT, right.maneuverType)
        assertEquals(R.drawable.ic_car_turn_sharp_right, right.iconResId)
        assertEquals(2, right.lanes.size)
        assertTrue(right.lanes[1].directions.first().isRecommended)

        val arrive = CarManeuverMapper.mapTurn("ARRIVE")
        assertEquals(Maneuver.TYPE_DESTINATION, arrive.maneuverType)
        assertTrue(arrive.lanes.isEmpty())

        val uturn = CarManeuverMapper.mapTurn("UTURN")
        assertEquals(Maneuver.TYPE_U_TURN_LEFT, uturn.maneuverType)
        assertEquals(R.drawable.ic_car_uturn, uturn.iconResId)
        assertEquals(1, uturn.lanes.size)
        assertEquals(LaneDirection.SHAPE_U_TURN_LEFT, uturn.lanes[0].directions.first().shape)

        val merge = CarManeuverMapper.mapTurn("MERGE")
        assertEquals(Maneuver.TYPE_MERGE_SIDE_UNSPECIFIED, merge.maneuverType)
        assertEquals(R.drawable.ic_car_turn_straight, merge.iconResId)

        val forkLeft = CarManeuverMapper.mapTurn("FORK_LEFT")
        assertEquals(Maneuver.TYPE_FORK_LEFT, forkLeft.maneuverType)
        assertEquals(R.drawable.ic_car_turn_left, forkLeft.iconResId)
        assertTrue(forkLeft.lanes[0].directions.first().isRecommended)

        val forkRight = CarManeuverMapper.mapTurn("FORK_RIGHT")
        assertEquals(Maneuver.TYPE_FORK_RIGHT, forkRight.maneuverType)
        assertEquals(R.drawable.ic_car_turn_right, forkRight.iconResId)
        assertTrue(forkRight.lanes[1].directions.first().isRecommended)

        val rampLeft = CarManeuverMapper.mapTurn("RAMP_LEFT")
        assertEquals(Maneuver.TYPE_OFF_RAMP_SLIGHT_LEFT, rampLeft.maneuverType)
        assertEquals(R.drawable.ic_car_turn_left, rampLeft.iconResId)

        val rampRight = CarManeuverMapper.mapTurn("RAMP_RIGHT")
        assertEquals(Maneuver.TYPE_OFF_RAMP_SLIGHT_RIGHT, rampRight.maneuverType)
        assertEquals(R.drawable.ic_car_turn_right, rampRight.iconResId)

        val keepLeft = CarManeuverMapper.mapTurn("KEEP_LEFT")
        assertEquals(Maneuver.TYPE_KEEP_LEFT, keepLeft.maneuverType)
        assertEquals(R.drawable.ic_car_turn_left, keepLeft.iconResId)

        val keepRight = CarManeuverMapper.mapTurn("KEEP_RIGHT")
        assertEquals(Maneuver.TYPE_KEEP_RIGHT, keepRight.maneuverType)
        assertEquals(R.drawable.ic_car_turn_right, keepRight.iconResId)
    }

    @Test
    fun distanceFormatterHandlesUnitsAndNonFiniteInputs() {
        val shortDist = CarDistanceFormatter.toCarDistance(350.0)
        assertEquals(Distance.UNIT_METERS, shortDist.displayUnit)
        assertEquals(350.0, shortDist.displayDistance, 0.01)

        val longDist = CarDistanceFormatter.toCarDistance(4250.0)
        assertEquals(Distance.UNIT_KILOMETERS_P1, longDist.displayUnit)
        assertEquals(4.25, longDist.displayDistance, 0.01)

        val nanDist = CarDistanceFormatter.toCarDistance(Double.NaN)
        assertEquals(0.0, nanDist.displayDistance, 0.01)

        assertEquals("12.5 km • 15 min", CarDistanceFormatter.formatNotificationSummary(12500.0, 900L))
        assertEquals("450 m • 1 min", CarDistanceFormatter.formatNotificationSummary(450.0, 20L))

        assertEquals("1 h 15 min", CarDistanceFormatter.formatDurationShort(4500L))
        assertEquals("12 min", CarDistanceFormatter.formatDurationShort(720L))
        assertEquals("1 h", CarDistanceFormatter.formatDurationShort(3600L))
        assertEquals("1 min", CarDistanceFormatter.formatDurationShort(20L))
        assertEquals("0 min", CarDistanceFormatter.formatDurationShort(0L))
    }

    @Test
    fun templateSignatureSuppressesMicroGpsJitterInvalidations() {
        val base = CarNavSnapshot(
            isNavigating = true,
            routeTitle = "Pezinska Baba",
            nextInstructionText = "Turn right",
            turnType = "RIGHT",
            currentRoad = "503",
            distanceToNextManeuverMeters = 242.0,
            remainingDistanceMeters = 12420.0,
            remainingDurationSeconds = 910L,
            currentLat = 48.1486,
            currentLon = 17.1077
        )
        val movedSlightly = base.copy(
            currentLat = 48.1490,
            currentLon = 17.1080,
            distanceToNextManeuverMeters = 244.0,
            remainingDistanceMeters = 12410.0,
            remainingDurationSeconds = 905L
        )
        val changedTurn = base.copy(turnType = "LEFT")
        val darkModeChanged = CarTemplateSignature.from(base, isDarkMode = true)

        assertEquals(
            CarTemplateSignature.from(base, isDarkMode = false),
            CarTemplateSignature.from(movedSlightly, isDarkMode = false)
        )
        assertNotEquals(
            CarTemplateSignature.from(base, isDarkMode = false),
            CarTemplateSignature.from(changedTurn, isDarkMode = false)
        )
        assertNotEquals(
            CarTemplateSignature.from(base, isDarkMode = false),
            darkModeChanged
        )

        val recalculatingChanged = base.copy(isRecalculating = true)
        assertNotEquals(
            CarTemplateSignature.from(base, isDarkMode = false),
            CarTemplateSignature.from(recalculatingChanged, isDarkMode = false)
        )

        val nextStepTextChanged = base.copy(nextStepInstructionText = "Then turn left")
        assertNotEquals(
            CarTemplateSignature.from(base, isDarkMode = false),
            CarTemplateSignature.from(nextStepTextChanged, isDarkMode = false)
        )

        val nextStepTurnChanged = base.copy(nextStepTurnType = "LEFT")
        assertNotEquals(
            CarTemplateSignature.from(base, isDarkMode = false),
            CarTemplateSignature.from(nextStepTurnChanged, isDarkMode = false)
        )

        val sig = CarTemplateSignature.from(
            base.copy(
                isRecalculating = true,
                nextStepInstructionText = "Merge onto D1",
                nextStepTurnType = "SLIGHT_RIGHT",
                isVoiceMuted = true,
                showOffRouteOptions = true,
                canSkipWaypoint = true,
                activeProfileCode = "FAST"
            ),
            isDarkMode = false
        )
        assertTrue(sig.isRecalculating)
        assertEquals("Merge onto D1", sig.nextStepInstructionText)
        assertEquals("SLIGHT_RIGHT", sig.nextStepTurnType)
        assertTrue(sig.isVoiceMuted)
        assertTrue(sig.showOffRouteOptions)
        assertTrue(sig.canSkipWaypoint)
        assertEquals("FAST", sig.activeProfileCode)

        assertNotEquals(
            CarTemplateSignature.from(base, isDarkMode = false),
            CarTemplateSignature.from(base.copy(isVoiceMuted = true), isDarkMode = false)
        )
        assertNotEquals(
            CarTemplateSignature.from(base, isDarkMode = false),
            CarTemplateSignature.from(base.copy(showOffRouteOptions = true), isDarkMode = false)
        )
        assertNotEquals(
            CarTemplateSignature.from(base, isDarkMode = false),
            CarTemplateSignature.from(base.copy(canSkipWaypoint = true), isDarkMode = false)
        )
        assertNotEquals(
            CarTemplateSignature.from(base, isDarkMode = false),
            CarTemplateSignature.from(base.copy(activeProfileCode = "FAST"), isDarkMode = false)
        )
    }

    @Test
    fun autoZoomPolicyAdjustsZoomForSpeedAndManeuverProximity() {
        val lowSpeedPhone = NavigationAutoZoomPolicy.computeTargetZoom(speedKmh = 15.0, isCarDisplay = false)
        val highSpeedPhone = NavigationAutoZoomPolicy.computeTargetZoom(speedKmh = 130.0, isCarDisplay = false)
        val lowSpeedCar = NavigationAutoZoomPolicy.computeTargetZoom(speedKmh = 15.0, isCarDisplay = true)
        val highSpeedCar = NavigationAutoZoomPolicy.computeTargetZoom(speedKmh = 130.0, isCarDisplay = true)

        assertTrue(lowSpeedPhone > highSpeedPhone)
        assertTrue(lowSpeedCar > highSpeedCar)
        assertEquals(lowSpeedPhone - 0.35, lowSpeedCar, 1e-6)
        assertEquals(13.05, NavigationAutoZoomPolicy.computeTargetZoom(speedKmh = 200.0, isCarDisplay = true), 1e-6)
        assertEquals(17.2, NavigationAutoZoomPolicy.computeTargetZoom(speedKmh = Double.NaN, isCarDisplay = false), 1e-6)

        // Actionable turn within 350m zooms in near 16.9 on car display; STRAIGHT does not
        val approachingTurnCar = NavigationAutoZoomPolicy.computeTargetZoom(
            speedKmh = 110.0,
            distanceToNextManeuverMeters = 50.0,
            turnType = "RIGHT",
            isCarDisplay = true
        )
        val straightHighwayCar = NavigationAutoZoomPolicy.computeTargetZoom(
            speedKmh = 110.0,
            distanceToNextManeuverMeters = 50.0,
            turnType = "STRAIGHT",
            isCarDisplay = true
        )
        assertEquals(16.9, approachingTurnCar, 1e-6)
        assertTrue(approachingTurnCar > straightHighwayCar + 2.0)

        // Beyond 350m, maneuver proximity does not pull zoom up
        val farTurnCar = NavigationAutoZoomPolicy.computeTargetZoom(
            speedKmh = 110.0,
            distanceToNextManeuverMeters = 500.0,
            turnType = "LEFT",
            isCarDisplay = true
        )
        assertEquals(straightHighwayCar, farTurnCar, 1e-6)
    }

    @Test
    fun autoZoomPolicySmoothsStepsRespectsDeadbandAndComputesTilt() {
        // Inside deadband (0.08): unchanged
        assertEquals(15.0, NavigationAutoZoomPolicy.smoothZoom(15.0, 15.05), 1e-6)

        // Outside deadband: capped at maxStepPerUpdate (0.35)
        assertEquals(14.35, NavigationAutoZoomPolicy.smoothZoom(14.0, 16.5), 1e-6)

        // Moderate delta: scales by alpha (0.25)
        assertEquals(15.1, NavigationAutoZoomPolicy.smoothZoom(15.0, 15.4), 1e-6)

        // Adaptive 3D tilt
        assertEquals(0.0, NavigationAutoZoomPolicy.computeTargetTilt(80.0, is3dFollow = false), 1e-6)
        val slowTilt = NavigationAutoZoomPolicy.computeTargetTilt(20.0, is3dFollow = true)
        val fastTilt = NavigationAutoZoomPolicy.computeTargetTilt(110.0, is3dFollow = true)
        assertEquals(42.0, slowTilt, 1e-6)
        assertEquals(52.0, fastTilt, 1e-6)

        // Near turn (<= 50m), tilt eases down to 44 deg for intersection clarity
        val nearTurnTilt = NavigationAutoZoomPolicy.computeTargetTilt(
            speedKmh = 110.0,
            is3dFollow = true,
            distanceToNextManeuverMeters = 40.0,
            turnType = "LEFT"
        )
        assertEquals(44.0, nearTurnTilt, 1e-6)
    }

    @Test
    fun autoZoomPolicyAppliesDuringNavigationFreeRideOrMovementUnlessHeldOrDisabled() {
        // Navigating
        assertTrue(
            NavigationAutoZoomPolicy.shouldApplyAutoZoom(
                isNavigating = true,
                isRiding = false,
                speedKmh = 0.0,
                autoZoomBySpeed = true,
                isManualZoomHeld = false
            )
        )
        // Free-riding (isRiding = true even at 0 km/h)
        assertTrue(
            NavigationAutoZoomPolicy.shouldApplyAutoZoom(
                isNavigating = false,
                isRiding = true,
                speedKmh = 0.0,
                autoZoomBySpeed = true,
                isManualZoomHeld = false
            )
        )
        // Moving (>= 5.0 km/h)
        assertTrue(
            NavigationAutoZoomPolicy.shouldApplyAutoZoom(
                isNavigating = false,
                isRiding = false,
                speedKmh = NavigationAutoZoomPolicy.FREE_RIDE_MIN_SPEED_KMH,
                autoZoomBySpeed = true,
                isManualZoomHeld = false
            )
        )
        assertTrue(
            NavigationAutoZoomPolicy.shouldApplyAutoZoom(
                isNavigating = false,
                isRiding = false,
                speedKmh = 65.0,
                autoZoomBySpeed = true,
                isManualZoomHeld = false
            )
        )
        // Stationary non-riding (< 5.0 km/h or non-finite)
        assertFalse(
            NavigationAutoZoomPolicy.shouldApplyAutoZoom(
                isNavigating = false,
                isRiding = false,
                speedKmh = 4.9,
                autoZoomBySpeed = true,
                isManualZoomHeld = false
            )
        )
        assertFalse(
            NavigationAutoZoomPolicy.shouldApplyAutoZoom(
                isNavigating = false,
                isRiding = false,
                speedKmh = Double.NaN,
                autoZoomBySpeed = true,
                isManualZoomHeld = false
            )
        )
        // Disabled by setting
        assertFalse(
            NavigationAutoZoomPolicy.shouldApplyAutoZoom(
                isNavigating = true,
                isRiding = true,
                speedKmh = 80.0,
                autoZoomBySpeed = false,
                isManualZoomHeld = false
            )
        )
        // Suppressed by manual zoom hold
        assertFalse(
            NavigationAutoZoomPolicy.shouldApplyAutoZoom(
                isNavigating = true,
                isRiding = true,
                speedKmh = 80.0,
                autoZoomBySpeed = true,
                isManualZoomHeld = true
            )
        )
    }

    @Test
    fun routeGeometryOptimizerSimplifies10kPointsBuildsGeoJsonAndBiasesPadding() {
        val denseRoute = List(10_000) { idx ->
            CarRoutePoint(48.0 + idx * 0.0001, 17.0 + idx * 0.0001)
        }
        val simplified = CarRouteGeometryOptimizer.simplifyForCarDisplay(denseRoute)
        assertTrue(simplified.size <= CarRouteGeometryOptimizer.DEFAULT_MAX_CAR_ROUTE_POINTS)
        assertEquals(denseRoute.first(), simplified.first())
        assertEquals(denseRoute.last(), simplified.last())

        val withInvalid = listOf(
            CarRoutePoint(Double.NaN, 17.0),
            CarRoutePoint(48.1, 17.1),
            CarRoutePoint(48.2, 17.2)
        )
        val geoJson = CarRouteGeometryOptimizer.buildRouteGeoJson(withInvalid)
        assertTrue(geoJson.contains("\"type\":\"LineString\""))
        assertTrue(geoJson.contains("[17.1,48.1],[17.2,48.2]"))
        assertEquals(
            """{"type":"FeatureCollection","features":[]}""",
            CarRouteGeometryOptimizer.buildRouteGeoJson(listOf(CarRoutePoint(48.1, 17.1)))
        )

        val idlePadding = CarRouteGeometryOptimizer.computeNavigationCameraPadding(
            surfaceWidthPx = 1000,
            surfaceHeightPx = 600,
            visibleLeft = 200,
            visibleTop = 40,
            visibleRight = 980,
            visibleBottom = 560,
            isNavigating = false
        )
        assertArrayEquals(intArrayOf(200, 40, 20, 40), idlePadding)

        val navPadding = CarRouteGeometryOptimizer.computeNavigationCameraPadding(
            surfaceWidthPx = 1000,
            surfaceHeightPx = 600,
            visibleLeft = 200,
            visibleTop = 40,
            visibleRight = 980,
            visibleBottom = 560,
            isNavigating = true
        )
        assertEquals(200, navPadding[0])
        assertEquals(20, navPadding[2])
        assertEquals(40, navPadding[3])
        // visibleHeight = 520, lookaheadBias = (520 * 0.32).toInt() = 166 -> top = 206
        assertEquals(40 + (520 * 0.32).toInt(), navPadding[1])
    }

    @Test
    fun terrainGeoJsonBuildsMultiColorFeaturesAndFiltersInvalidSegments() {
        val emptyCollection = """{"type":"FeatureCollection","features":[]}"""
        assertEquals(emptyCollection, CarRouteGeometryOptimizer.buildTerrainGeoJson(emptyList()))

        val onlyInvalid = listOf(
            CarTerrainSegment(
                points = listOf(CarRoutePoint(48.1, 17.1)),
                colorHex = "#2979FF"
            ),
            CarTerrainSegment(
                points = listOf(CarRoutePoint(Double.NaN, 17.1), CarRoutePoint(48.2, Double.POSITIVE_INFINITY)),
                colorHex = "#00E5FF"
            ),
            CarTerrainSegment(
                points = listOf(CarRoutePoint(48.3, 17.3), CarRoutePoint(Double.NaN, 17.4)),
                colorHex = "#FFB300"
            )
        )
        assertEquals(emptyCollection, CarRouteGeometryOptimizer.buildTerrainGeoJson(onlyInvalid))

        val mixedSegments = listOf(
            CarTerrainSegment(
                points = listOf(CarRoutePoint(48.1, 17.1)), // single point -> filtered out
                colorHex = "#AAAAAA"
            ),
            CarTerrainSegment(
                points = listOf(
                    CarRoutePoint(48.10, 17.10),
                    CarRoutePoint(Double.NaN, 17.11), // invalid point filtered inside valid segment
                    CarRoutePoint(48.12, 17.12)
                ),
                colorHex = "#2979FF"
            ),
            CarTerrainSegment(
                points = listOf(CarRoutePoint(48.12, 17.12), CarRoutePoint(48.14, 17.14)),
                colorHex = "#00E5FF"
            ),
            CarTerrainSegment(
                points = listOf(CarRoutePoint(48.14, 17.14), CarRoutePoint(48.16, 17.16)),
                colorHex = "#FFB300"
            ),
            CarTerrainSegment(
                points = listOf(CarRoutePoint(48.16, 17.16), CarRoutePoint(48.18, 17.18)),
                colorHex = "#FF5722"
            ),
            CarTerrainSegment(
                points = listOf(CarRoutePoint(48.18, 17.18), CarRoutePoint(48.20, Double.NaN)), // <2 valid points -> filtered out
                colorHex = "#BBBBBB"
            )
        )

        val geoJson = CarRouteGeometryOptimizer.buildTerrainGeoJson(mixedSegments)
        assertFalse(geoJson.contains("#AAAAAA"))
        assertFalse(geoJson.contains("#BBBBBB"))
        assertTrue(geoJson.contains("""{"type":"Feature","properties":{"color":"#2979FF"},"geometry":{"type":"LineString","coordinates":[[17.1,48.1],[17.12,48.12]]}}"""))
        assertTrue(geoJson.contains("""{"type":"Feature","properties":{"color":"#00E5FF"},"geometry":{"type":"LineString","coordinates":[[17.12,48.12],[17.14,48.14]]}}"""))
        assertTrue(geoJson.contains("""{"type":"Feature","properties":{"color":"#FFB300"},"geometry":{"type":"LineString","coordinates":[[17.14,48.14],[17.16,48.16]]}}"""))
        assertTrue(geoJson.contains("""{"type":"Feature","properties":{"color":"#FF5722"},"geometry":{"type":"LineString","coordinates":[[17.16,48.16],[17.18,48.18]]}}"""))
    }

    @Test
    fun carNavSnapshotAndSignaturePreferNextIntermediateWaypoint() {
        val withIntermediate = CarNavSnapshot(
            isNavigating = true,
            routeTitle = "Alpine Loop",
            remainingDistanceMeters = 120_000.0,
            remainingDurationSeconds = 7_200L,
            nextWaypointName = "Lookout",
            hasIntermediateWaypoint = true,
            distanceToNextWaypointMeters = 25_400.0,
            durationToNextWaypointSeconds = 1_500L
        )
        assertEquals(25_400.0, withIntermediate.effectiveRemainingDistanceMeters(), 1e-6)
        assertEquals(1_500L, withIntermediate.effectiveRemainingDurationSeconds())

        val sigIntermediate = CarTemplateSignature.from(withIntermediate, isDarkMode = true)
        assertEquals(25_400, sigIntermediate.remainingDistanceBucket)
        assertEquals(25L, sigIntermediate.remainingMinutes)
        assertEquals("Lookout", sigIntermediate.nextWaypointName)

        val finalLeg = withIntermediate.copy(
            hasIntermediateWaypoint = false,
            nextWaypointName = "Destination"
        )
        assertEquals(120_000.0, finalLeg.effectiveRemainingDistanceMeters(), 1e-6)
        assertEquals(7_200L, finalLeg.effectiveRemainingDurationSeconds())

        val sigFinal = CarTemplateSignature.from(finalLeg, isDarkMode = true)
        assertEquals(120_000, sigFinal.remainingDistanceBucket)
        assertEquals(120L, sigFinal.remainingMinutes)
        assertEquals("", sigFinal.nextWaypointName)
        assertNotEquals(sigIntermediate, sigFinal)

        val invalidIntermediate = withIntermediate.copy(
            distanceToNextWaypointMeters = Double.NaN
        )
        assertEquals(120_000.0, invalidIntermediate.effectiveRemainingDistanceMeters(), 1e-6)
    }
}
