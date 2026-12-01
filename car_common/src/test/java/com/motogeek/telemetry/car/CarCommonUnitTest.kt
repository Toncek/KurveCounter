package com.motogeek.telemetry.car

import androidx.car.app.model.Distance
import androidx.car.app.navigation.model.LaneDirection
import androidx.car.app.navigation.model.Maneuver
import org.junit.Assert.assertEquals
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
    }
}
