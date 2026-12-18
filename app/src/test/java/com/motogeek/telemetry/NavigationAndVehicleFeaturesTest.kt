package com.motogeek.telemetry

import android.view.KeyEvent
import com.motogeek.telemetry.data.local.ActiveNavigationStateEntity
import com.motogeek.telemetry.data.local.CornerEventEntity
import com.motogeek.telemetry.data.local.FuelLogEntity
import com.motogeek.telemetry.data.local.MaintenanceTaskEntity
import com.motogeek.telemetry.data.local.MotoGeekRepository
import com.motogeek.telemetry.data.local.MotorcycleEntity
import com.motogeek.telemetry.data.local.NavWaypointState
import com.motogeek.telemetry.data.local.SavedWaypointEntity
import com.motogeek.telemetry.data.local.VehicleProfileType
import com.motogeek.telemetry.domain.ble.BleTelemetryManager
import com.motogeek.telemetry.domain.offroad.ControllerAction
import com.motogeek.telemetry.domain.offroad.ControllerContext
import com.motogeek.telemetry.domain.offroad.ControllerKeyBinding
import com.motogeek.telemetry.domain.offroad.KeyEventMapper
import com.motogeek.telemetry.domain.dsp.BiquadButterworthFilter
import com.motogeek.telemetry.domain.dsp.CrashDetector
import com.motogeek.telemetry.domain.dsp.MotorcycleSensorFusionEngine
import com.motogeek.telemetry.domain.maintenance.ImportExportManager
import com.motogeek.telemetry.domain.maintenance.MaintenanceEvaluator
import com.motogeek.telemetry.domain.maintenance.MaintenanceTaskStatus
import com.motogeek.telemetry.domain.maintenance.MotorcycleTemplateCatalog
import com.motogeek.telemetry.domain.maintenance.ServiceChecklistCatalog
import com.motogeek.telemetry.domain.maintenance.TaskStatus
import com.motogeek.telemetry.domain.maps.DecodedMvtFeature
import com.motogeek.telemetry.domain.maps.MapStyleBuilder
import com.motogeek.telemetry.domain.maps.MapsforgePoiExtractor
import com.motogeek.telemetry.domain.maps.MvtTileDecoder
import com.motogeek.telemetry.domain.maps.OfflineMapManager
import com.motogeek.telemetry.domain.maps.VectorPackPoiExtractor
import com.motogeek.telemetry.domain.maps.classifyMvtFeature
import com.motogeek.telemetry.domain.navigation.ActiveNavigationController
import com.motogeek.telemetry.domain.navigation.FuelRangeGuard
import com.motogeek.telemetry.domain.navigation.SharpCurvePredictor
import com.motogeek.telemetry.domain.navigation.StopInsertStrategy
import com.motogeek.telemetry.domain.navigation.StopInsertionPlanner
import com.motogeek.telemetry.domain.poi.GooglePlacesAlongRouteClient
import com.motogeek.telemetry.domain.poi.OfflineMapPoiProvider
import com.motogeek.telemetry.domain.poi.OsmCorridorPoiFinder
import com.motogeek.telemetry.domain.poi.OsmFreeSearchClient
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiLayerSource
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.domain.routing.BorderCrossingDetector
import com.motogeek.telemetry.domain.routing.BrouterAssetInstaller
import com.motogeek.telemetry.domain.routing.BrouterRoutingEngine
import com.motogeek.telemetry.domain.routing.BrouterSegmentManager
import com.motogeek.telemetry.domain.routing.CarRoutingEngine
import com.motogeek.telemetry.domain.routing.ComputedRoute
import com.motogeek.telemetry.domain.routing.FatigueStopInjectionService
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.LoopOverlapAnalyzer
import com.motogeek.telemetry.domain.routing.MotorbikeType
import com.motogeek.telemetry.domain.routing.NogoZone
import com.motogeek.telemetry.domain.routing.PlannedRoute
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.RoundtripDirection
import com.motogeek.telemetry.domain.routing.RoundtripEndGoal
import com.motogeek.telemetry.domain.routing.RoundtripPlannerEngine
import com.motogeek.telemetry.domain.routing.RoundtripStyle
import com.motogeek.telemetry.domain.routing.RouteDurationEstimator
import com.motogeek.telemetry.domain.routing.RouteHighlightExtractor
import com.motogeek.telemetry.domain.routing.RouteLeg
import com.motogeek.telemetry.domain.routing.RoutePlannerEngine
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.domain.routing.RoutePreviewStyle
import com.motogeek.telemetry.domain.routing.RouteStop
import com.motogeek.telemetry.domain.routing.RouteStopCategory
import com.motogeek.telemetry.domain.routing.RouteStopTriggerType
import com.motogeek.telemetry.domain.routing.RouteTerrainClassifier
import com.motogeek.telemetry.domain.routing.RouteTerrainSegment
import com.motogeek.telemetry.domain.routing.RouteTerrainType
import com.motogeek.telemetry.domain.routing.RouteWaypoint
import com.motogeek.telemetry.domain.routing.RoutingProfile
import com.motogeek.telemetry.domain.routing.TerrainBreakdown
import com.motogeek.telemetry.ui.components.MapMarkerIcons
import com.motogeek.telemetry.ui.components.MapPinCategory
import com.motogeek.telemetry.ui.theme.AppLang
import okhttp3.MediaType.Companion.toMediaType
import okio.buffer
import java.util.Locale
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import com.motogeek.telemetry.domain.sync.GarageSyncDocument
import com.motogeek.telemetry.domain.sync.GarageSyncMerge
import com.motogeek.telemetry.domain.sync.LocalSyncRow
import com.motogeek.telemetry.service.AltitudeUnit
import com.motogeek.telemetry.service.ConsumptionUnit
import com.motogeek.telemetry.service.DistanceUnit
import com.motogeek.telemetry.service.NetworkCheckResult
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.service.PressureUnit
import com.motogeek.telemetry.service.SettingsSnapshot
import com.motogeek.telemetry.service.SpeedUnit
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.service.TemperatureUnit
import com.motogeek.telemetry.service.UnitFormatter
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import org.mapsforge.core.model.Tag

class NavigationAndVehicleFeaturesTest {

    @Test
    fun testCarAndOffroadTemplatesAndProfileResolution() {
        assertEquals(VehicleProfileType.CAR, VehicleProfileType.fromCode("CAR"))
        assertEquals(VehicleProfileType.MOTO_OFFROAD, VehicleProfileType.fromCode("MOTO_OFFROAD"))
        assertEquals(VehicleProfileType.MOTO_ROAD, VehicleProfileType.fromCode(null, "Naked"))

        val carTasks = MotorcycleTemplateCatalog.buildStandardCarMaintenanceTasks(
            MotorcycleTemplateCatalog.carUniversal.technicalSpecs,
            "sk"
        )
        val ids = carTasks.map { it.taskId }.toSet()
        assertTrue(ids.contains("STD_TIMING_BELT"))
        assertTrue(ids.contains("STD_WHEEL_ALIGNMENT"))
        assertTrue(ids.contains("STD_CABIN_FILTER"))
        assertTrue(ids.contains("STD_FUEL_FILTER"))
        assertTrue(ids.contains("STD_STK_EK"))
        assertTrue(ids.contains("STD_HIGHWAY_VIGNETTE"))
        assertEquals("CAR", MotorcycleTemplateCatalog.carUniversal.motorcycle.vehicleProfileType)
        assertEquals(55.0, MotorcycleTemplateCatalog.carUniversal.motorcycle.tankCapacityLiters!!, 0.01)
    }

    @Test
    fun testCarSensorFusionBranchHasZeroLeanAndDetectsLateralGCorner() {
        val corners = mutableListOf<CornerEventEntity>()
        val engine = MotorcycleSensorFusionEngine { corners.add(it) }
        engine.setVehicleProfile("CAR")

        var tsNanos = 1_000_000_000L
        var wallMs = 1_700_000_000_000L
        // Lock gravity
        for (i in 0..160) {
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, 0.0, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        engine.calibrateManualZero()

        // Drive into a right turn at 18 m/s (64.8 km/h) with yaw rate -0.35 rad/s -> lateral G ~ 0.64 G > 0.25 G
        // Confirmed with changing GPS bearing
        var bearing = 10.0
        for (i in 0..200) {
            if (i % 20 == 0) {
                engine.processGps(wallMs, 18.0, true, bearing, true, 48.15, 17.11)
                bearing = (bearing + 5.0) % 360.0
            }
            engine.processImu(tsNanos, 0.0, -4.5, 9.80665, 0.0, 0.0, -0.35, wallMs)
            assertEquals("CAR profile must keep lean angle at 0.0", 0.0, engine.currentLeanAngleDeg, 0.001)
            tsNanos += 10_000_000L
            wallMs += 10L
        }

        // Straighten out
        for (i in 0..40) {
            engine.processGps(wallMs, 18.0, true, bearing, true, 48.16, 17.12)
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, 0.0, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }

        assertEquals(1, engine.totalCorners)
        assertEquals(1, corners.size)
        assertEquals(0.0, corners[0].apexLeanDeg, 0.001)
        assertTrue(corners[0].peakLateralG >= 0.25)
    }

    @Test
    fun testOffroadRejectsPotholeLeanSpikeWithoutGpsAzimuthChange() {
        val corners = mutableListOf<CornerEventEntity>()
        val engine = MotorcycleSensorFusionEngine { corners.add(it) }
        engine.setVehicleProfile("MOTO_OFFROAD")

        var tsNanos = 1_000_000_000L
        var wallMs = 1_700_000_000_000L
        for (i in 0..160) {
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, 0.0, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        // Straight GPS bearing (0 deg constantly) despite roll spike from pothole/rut
        engine.processGps(wallMs, 15.0, true, 0.0, true, 48.5, 19.1)
        for (i in 0..180) {
            if (i % 50 == 0) {
                engine.processGps(wallMs, 15.0, true, 0.0, true, 48.5 + i * 0.0001, 19.1)
            }
            val rollRate = if (i < 30) 1.0 else 0.0
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, rollRate, -0.30, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        // Straighten
        for (i in 0..100) {
            val rollRate = if (i < 30) -1.0 else 0.0
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, rollRate, 0.0, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        assertEquals("Offroad must ignore lean spike when GPS heading stays straight", 0, engine.totalCorners)
    }

    @Test
    fun testBrouterChunkingOver120KmAndRd5TileNaming() {
        assertEquals("E15_N45.rd5", BrouterSegmentManager.rd5FilenameFor(48.1486, 17.1077))
        // Bratislava (48.15, 17.11) to Kosice (48.72, 21.26) ~ 312 km air distance -> must split into <= 120 km chunks
        val start = RouteWaypoint("s", 48.1486, 17.1077, "BA")
        val end = RouteWaypoint("e", 48.7164, 21.2611, "KE")
        val chunked = BrouterRoutingEngine.splitLongLegWaypoints(listOf(start, end), maxAirKm = 120.0)
        assertTrue("Expected at least 4 waypoints for ~312 km leg", chunked.size >= 4)
        for (i in 0 until chunked.size - 1) {
            val legKm = GeoUtils.distanceMeters(
                chunked[i].latitude, chunked[i].longitude,
                chunked[i + 1].latitude, chunked[i + 1].longitude
            ) / 1000.0
            assertTrue("Each chunk must be <= 120 km, was $legKm", legKm <= 120.1)
        }
    }

    @Test
    fun testPolylineRoundTripAndForwardLoopTrimming() {
        // Build a circular loop (~80 km total) starting & ending near Bratislava
        val loop = (0..40).map { idx ->
            val angle = (idx / 40.0) * 2.0 * Math.PI
            RoutePoint(
                latitude = 48.15 + 0.15 * kotlin.math.sin(angle),
                longitude = 17.10 + 0.20 * kotlin.math.cos(angle)
            )
        }
        val encoded = PolylineCodec.encode(loop)
        val decoded = PolylineCodec.decode(encoded)
        assertEquals(loop.size, decoded.size)
        assertEquals(loop[0].latitude, decoded[0].latitude, 0.0001)

        val trimmed = PolylineCodec.trimPolylineForwardKm(decoded, decoded[0].latitude, decoded[0].longitude, maxForwardKm = 25.0)
        assertTrue(trimmed.size in 3 until decoded.size)
        var lenKm = 0.0
        for (i in 0 until trimmed.size - 1) {
            lenKm += GeoUtils.distanceMeters(trimmed[i].latitude, trimmed[i].longitude, trimmed[i + 1].latitude, trimmed[i + 1].longitude) / 1000.0
        }
        assertTrue("Trimmed loop slice must be <= 35 km, was $lenKm", lenKm <= 35.0)
    }

    @Test
    fun testGooglePlacesDetourMathFieldMaskAndLegalIsolation() {
        assertFalse(GooglePlacesAlongRouteClient.buildListFieldMask(false).contains("places.rating"))
        assertTrue(GooglePlacesAlongRouteClient.buildListFieldMask(true).contains("places.reviews"))

        val sampleJson = """
            {
              "places": [
                {
                  "id": "place_1",
                  "displayName": {"text": "Biker Espresso"},
                  "formattedAddress": "Horská 12",
                  "location": {"latitude": 48.55, "longitude": 19.12},
                  "googleMapsUri": "https://maps.google.com/?cid=123",
                  "rating": 4.8,
                  "userRatingCount": 140,
                  "reviews": [
                    {
                      "authorAttribution": {"displayName": "Jano"},
                      "rating": 5.0,
                      "publishTime": "2026-10-12T10:00:00Z",
                      "relativePublishTimeDescription": "a month ago",
                      "text": {"text": "Great espresso"}
                    }
                  ]
                }
              ],
              "routingSummaries": [
                {
                  "legs": [
                    {"distanceMeters": 12000, "duration": "600s"},
                    {"distanceMeters": 40500, "duration": "1900s"}
                  ]
                }
              ]
            }
        """.trimIndent()

        // Base route = 50,000 m, 2,300 s => Detour = (12000 + 40500) - 50000 = 2500 m, 200 s
        val parsed = GooglePlacesAlongRouteClient.parseSearchTextResponse(sampleJson, 50_000.0, 2_300L)
        assertEquals(1, parsed.size)
        val poi = parsed[0]
        assertEquals(PoiLayerSource.GOOGLE_PLACES_ISOLATED, poi.source)
        assertFalse("Google Places must NEVER be plotted on OSM map!", poi.canPlotOnOsmMap)
        assertEquals(2500.0, poi.detourDistanceMeters!!, 0.1)
        assertEquals(200L, poi.detourDurationSeconds!!)
        assertEquals(4.8, poi.rating!!, 0.01)
        assertEquals("2026-10-12T10:00:00Z", poi.latestReviewPublishTimeIso)
    }

    @Test
    fun testOsmCorridorPoiFilterAndStopInsertionStrategies() {
        val route = listOf(
            RoutePoint(48.0, 17.0),
            RoutePoint(48.1, 17.0),
            RoutePoint(48.2, 17.0)
        )
        val wps = listOf(
            SavedWaypointEntity("near", "Near Cafe", 48.101, 17.001),
            SavedWaypointEntity("far", "Far Peak", 48.10, 17.20)
        )
        val corridor = OsmCorridorPoiFinder.filterCorridorPois(wps, route, corridorMeters = 500.0)
        assertEquals(1, corridor.size)
        assertEquals("near", corridor[0].id)
        assertTrue(corridor[0].canPlotOnOsmMap)

        val navWps = listOf(
            NavWaypointState("w0", 48.0, 17.0, "Start", isReached = true),
            NavWaypointState("w1", 48.1, 17.0, "Mid"),
            NavWaypointState("w2", 48.3, 17.0, "End")
        )
        // New stop at 48.2, 17.001 is right on segment w1->w2 (index 2), whereas INSERT_NEXT inserts at currentIndex (1)
        val newStop = NavWaypointState("stop", 48.2, 17.001, "Fuel")
        val nextList = StopInsertionPlanner.insertStop(navWps, 1, newStop, StopInsertStrategy.INSERT_NEXT, 48.02, 17.0)
        assertEquals("stop", nextList[1].id)

        val optimalList = StopInsertionPlanner.insertStop(navWps, 1, newStop, StopInsertStrategy.OPTIMAL_DETOUR, 48.02, 17.0)
        assertEquals("stop", optimalList[2].id)
    }

    @Test
    fun testPlannedRouteSyncLwwMergeAndActiveNavStateSerialization() {
        val rowA = LocalSyncRow(
            table = "planned_routes",
            id = "route-uuid-1",
            values = mapOf(
                "routeId" to JsonPrimitive("route-uuid-1"),
                "name" to JsonPrimitive("Alps Pass"),
                "updatedAtEpochMs" to JsonPrimitive(1000L),
                "isDeleted" to JsonPrimitive(0)
            )
        )
        val docA = GarageSyncMerge.capture(GarageSyncDocument(), listOf(rowA), GarageSyncDocument(), "A", 1000L)
        val docB = GarageSyncMerge.capture(
            docA,
            listOf(rowA.copy(values = rowA.values + ("name" to JsonPrimitive("Alps Pass v2")))),
            docA,
            "B",
            2000L
        )
        val merged = GarageSyncMerge.merge(docA, docB)
        assertEquals(
            JsonPrimitive("Alps Pass v2"),
            merged.rows.getValue("planned_routes:route-uuid-1").fields.getValue("name").value
        )

        val json = Json { encodeDefaults = true }
        val activeNav = ActiveNavigationStateEntity(
            routeId = "route-uuid-1",
            vehicleId = "bike-1",
            waypointsJson = json.encodeToString(listOf(NavWaypointState("w1", 48.1, 17.1, "Start", isReached = true))),
            currentWaypointIndex = 1,
            remainingPolylineEncoded = PolylineCodec.encode(listOf(RoutePoint(48.1, 17.1), RoutePoint(48.2, 17.2))),
            activeRoutingProfile = "MOTO_TWISTY",
            isNavigating = true,
            updatedAtEpochMs = 123456L
        )
        val roundTrip = json.decodeFromString<ActiveNavigationStateEntity>(json.encodeToString(activeNav))
        assertEquals(activeNav, roundTrip)
    }

    @Test
    fun testKeyEventMapperGlobalLongPressSuppressesRepeat() {
        val mapper = KeyEventMapper()
        mapper.setBindings(KeyEventMapper.defaultBindings())

        // Bind KEYCODE_VOLUME_DOWN to BOTH Global Long Press (Rain Lock) AND Map View short/repeat (Zoom Out)
        mapper.upsertBinding(
            ControllerKeyBinding(
                contextName = ControllerContext.MAP_VIEW.name,
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                actionName = ControllerAction.ZOOM_OUT.name,
                triggerOnLongPress = false,
                allowKeyRepeat = true
            )
        )

        // Initial down + repeat < threshold must NOT trigger repeat because Global Long Press is attached
        assertNull(mapper.handleKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 1000L, ControllerContext.MAP_VIEW))
        assertNull(mapper.handleKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 1, 1150L, ControllerContext.MAP_VIEW))

        // Holding past 550ms triggers Global Long Press RAIN_LOCK_TOGGLE
        val longEvt = mapper.handleKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 5, 1600L, ControllerContext.MAP_VIEW)
        assertNotNull(longEvt)
        assertEquals(ControllerAction.RAIN_LOCK_TOGGLE, longEvt!!.action)
        assertTrue(longEvt.isLongPress)
    }

    @Test
    fun testCrashDetectorSmartFeaturesUnitFormatterAndBleParsers() {
        val crash = CrashDetector()
        // 5G impact spike at t=1000ms
        assertFalse(crash.processSample(1000L, 50.0, 0.0, 0.0, 60.0))
        // Begin stillness right after impact
        assertFalse(crash.processSample(1_050L, 0.0, 0.0, 9.8, 0.0))
        // Stillness for 14s -> not yet
        assertFalse(crash.processSample(15_000L, 0.0, 0.0, 9.8, 0.0))
        // Stillness >= 15s -> triggered!
        assertTrue(crash.processSample(16_100L, 0.0, 0.0, 9.8, 0.0))

        val bike = MotorcycleEntity("b1", "KTM", "890", 2024, 889, 0.0, 0.0, 0.0, "{}", tankCapacityLiters = 16.0)
        val fuels = listOf(
            FuelLogEntity(1, "b1", "2026-01-01", 1000.0, 10.0, 1.6, 16.0, true, ""),
            FuelLogEntity(2, "b1", "2026-01-05", 1200.0, 12.0, 1.6, 19.2, true, "")
        )
        val rangeWarn = FuelRangeGuard.evaluateRange(bike, fuels, remainingRouteKm = 300.0)
        assertNotNull(rangeWarn)
        assertTrue(rangeWarn!!.isLowRange)

        // Sharp curve ahead test
        val curveRoute = listOf(
            RoutePoint(48.0000, 17.0000),
            RoutePoint(48.0010, 17.0000),
            RoutePoint(48.0013, 17.0000),
            RoutePoint(48.0013, 17.0005), // ~90 deg right hairpin!
            RoutePoint(48.0013, 17.0015)
        )
        val curveAlert = SharpCurvePredictor.predictSharpCurveAhead(48.0001, 17.0000, 110.0, curveRoute, emptyList())
        assertNotNull(curveAlert)

        // Unit conversions & finite guards
        assertEquals(62.137, UnitFormatter.convertDistanceFromKm(100.0, DistanceUnit.MI), 0.01)
        assertEquals(0.0, UnitFormatter.convertDistanceFromKm(Double.NaN, DistanceUnit.MI), 0.001)
        assertEquals(62.137, UnitFormatter.convertSpeedFromKmh(100.0, SpeedUnit.MPH), 0.01)
        assertEquals(20.0, UnitFormatter.convertConsumptionFromLPer100Km(5.0, ConsumptionUnit.KM_L), 0.01)
        assertEquals(47.04, UnitFormatter.convertConsumptionFromLPer100Km(5.0, ConsumptionUnit.MPG), 0.1)
        assertEquals(2.48, UnitFormatter.convertPressureFromPsi(36.0, PressureUnit.BAR), 0.02)
        assertEquals(3280.84, UnitFormatter.convertAltitudeFromMeters(1000.0, AltitudeUnit.FT), 0.1)
        assertEquals(68.0, UnitFormatter.convertTempFromCelsius(20.0, TemperatureUnit.F), 0.01)

        // BLE TPMS parser (250.0 kPa = 250000 * 0.001 = 36.26 PSI, 25.0 C)
        val kpaRaw = 250_000
        val tpmsBytes = byteArrayOf(
            0x01,
            (kpaRaw and 0xFF).toByte(),
            ((kpaRaw shr 8) and 0xFF).toByte(),
            ((kpaRaw shr 16) and 0xFF).toByte(),
            ((kpaRaw shr 24) and 0xFF).toByte(),
            0xC4.toByte(), 0x09, // 2500 -> 25.0 C
            95
        )
        val tpms = BleTelemetryManager.parseTpmsBeaconBytes(tpmsBytes, "TPMS_F")
        assertNotNull(tpms)
        assertEquals(36.26, tpms!!.pressurePsi, 0.2)
        assertEquals(25.0, tpms.temperatureC, 0.1)

        // KML coordinate parser
        val kml = """<kml><Placemark><LineString><coordinates>17.1,48.1,150 17.2,48.2,200</coordinates></LineString></Placemark></kml>"""
        val kmlPts = OfflineMapManager.parseKmlCoordinates(kml)
        assertEquals(2, kmlPts.size)
        assertEquals(48.1, kmlPts[0].latitude, 0.001)
    }

    @Test
    fun testBiquadFilterResilienceToNaNAndInfinity() {
        val filter = BiquadButterworthFilter(100.0, 3.5)
        filter.process(1.0)
        assertEquals(0.0, filter.process(Double.NaN), 1e-6)
        assertEquals(0.0, filter.process(Double.POSITIVE_INFINITY), 1e-6)
        val recovered = filter.process(2.0)
        assertTrue("Filter state must not stay poisoned by NaN", recovered.isFinite())
    }

    @Test
    fun testMotoRoadTrailBrakingAndTireUtilization() {
        val engine = MotorcycleSensorFusionEngine { }
        engine.setVehicleProfile("MOTO_ROAD")
        var tsNanos = 1_000_000_000L
        var wallMs = 1_700_000_000_000L
        for (i in 0..160) {
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, 0.0, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        engine.calibrateManualZero()
        // Feed braking (-0.25 G => -2.45 m/s^2 on bikeAx) + leaning right (>20 deg) at 20 m/s
        engine.processGps(wallMs, 20.0, true, 90.0, true, 48.2, 17.2)
        for (i in 0..220) {
            engine.processImu(tsNanos, 0.0, -2.5, 9.80665, 0.0, 0.0, -0.35, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        assertTrue("Lean should exceed 15 deg, was ${engine.currentLeanAngleDeg}", kotlin.math.abs(engine.currentLeanAngleDeg) > 15.0)
        assertTrue("Trail-braking should be active (< -0.15 G & lean > 15 deg)", engine.isTrailBraking)
        assertTrue("Tire utilization should reflect lean vs 50 deg", engine.tireUtilizationPct > 30.0)
        assertEquals(-0.15, MotorcycleSensorFusionEngine.TRAIL_BRAKING_MAX_LONG_G, 0.001)
        assertEquals(15.0, MotorcycleSensorFusionEngine.TRAIL_BRAKING_MIN_LEAN_DEG, 0.001)
    }

    @Test
    fun testOffroadConfirmsRealTurnWithGpsAzimuthChange() {
        val corners = mutableListOf<CornerEventEntity>()
        val engine = MotorcycleSensorFusionEngine { corners.add(it) }
        engine.setVehicleProfile("MOTO_OFFROAD")

        var tsNanos = 1_000_000_000L
        var wallMs = 1_700_000_000_000L
        for (i in 0..160) {
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, 0.0, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        var bearing = 20.0
        for (i in 0..240) {
            if (i % 20 == 0) {
                engine.processGps(wallMs, 15.0, true, bearing, true, 48.5, 19.1)
                bearing = (bearing + 6.0) % 360.0
            }
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, -0.35, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        for (i in 0..240) {
            engine.processGps(wallMs, 15.0, true, bearing, true, 48.51, 19.11)
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, 0.0, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        assertEquals("Offroad must confirm real turn with consistent GPS azimuth change", 1, engine.totalCorners)
    }

    @Test
    fun testCarRejectsSideSlopeWithoutGpsHeadingChange() {
        val corners = mutableListOf<CornerEventEntity>()
        val engine = MotorcycleSensorFusionEngine { corners.add(it) }
        engine.setVehicleProfile("CAR")

        var tsNanos = 1_000_000_000L
        var wallMs = 1_700_000_000_000L
        for (i in 0..160) {
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, 0.0, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        engine.calibrateManualZero()
        // Sustained lateral accel without GPS bearing change -> must NOT count as corner
        for (i in 0..180) {
            if (i % 20 == 0) {
                engine.processGps(wallMs, 18.0, true, 45.0, true, 48.15, 17.11)
            }
            engine.processImu(tsNanos, 0.0, -4.0, 9.80665, 0.0, 0.0, 0.0, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        for (i in 0..40) {
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, 0.0, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        assertEquals("CAR profile must require GPS heading change confirmation", 0, engine.totalCorners)
    }

    @Test
    fun testCarChecklistExcludesMotoChainAndUsesTimingSubOptions() {
        val carChecks = ServiceChecklistCatalog.remainingCarChecks(emptyList())
        val keys = carChecks.map { it.key }.toSet()
        assertFalse("Car checklist must exclude motorcycle drive chain", keys.contains("GEN_CHAIN"))
        assertFalse("Car checklist must exclude front forks", keys.contains("GEN_FORKS"))
        assertTrue(keys.contains("GEN_TIMING_BELT"))
        assertTrue(keys.contains("GEN_WHEEL_ALIGNMENT"))
        assertTrue(keys.contains("GEN_SEASONAL_TIRES"))
        assertTrue(keys.contains("GEN_CABIN_FILTER"))
        assertTrue(keys.contains("GEN_FUEL_FILTER"))
        assertTrue(keys.contains("GEN_STK_EK"))
        assertTrue(keys.contains("GEN_VIGNETTE"))

        val timingSubs = ServiceChecklistCatalog.getSubOptionsFor("STD_TIMING_BELT", "Timing Belt / Chain Kit", "Engine")
        assertTrue(timingSubs.any { it.key == "TIMING_KIT_REPLACED" })
        assertFalse(timingSubs.any { it.key == "CHAIN_CLEANED_LUBED" })

        val timingGuide = MotorcycleTemplateCatalog.getProcedureGuideForTask("Timing Belt / Chain Kit", "Engine", null, "en")
        assertTrue(timingGuide.contains("timing belt", ignoreCase = true))
        assertFalse(timingGuide.contains("chain lube", ignoreCase = true))
    }

    @Test
    fun testGooglePlacesDirectionsUriAndReviewChronologicalOrder() {
        val sampleJson = """
            {
              "places": [
                {
                  "id": "place_2",
                  "displayName": {"text": "Pass Coffee"},
                  "formattedAddress": "Alpine Rd 1",
                  "location": {"latitude": 48.55, "longitude": 19.12},
                  "googleMapsUri": "https://maps.google.com/?cid=456",
                  "rating": 4.9,
                  "userRatingCount": 88,
                  "reviews": [
                    {
                      "authorAttribution": {"displayName": "Old"},
                      "rating": 4.0,
                      "publishTime": "2025-01-10T10:00:00Z",
                      "relativePublishTimeDescription": "a year ago",
                      "text": {"text": "Good"}
                    },
                    {
                      "authorAttribution": {"displayName": "Recent"},
                      "rating": 5.0,
                      "publishTime": "2026-11-01T12:00:00Z",
                      "relativePublishTimeDescription": "2 weeks ago",
                      "text": {"text": "Awesome"}
                    }
                  ]
                }
              ],
              "routingSummaries": [
                {
                  "directionsUri": "https://www.google.com/maps/dir/?api=1&destination=48.55,19.12",
                  "legs": [
                    {"distanceMeters": 10000, "duration": "480.5s"},
                    {"distanceMeters": 27000, "duration": "1220.2s"}
                  ]
                }
              ]
            }
        """.trimIndent()
        val parsed = GooglePlacesAlongRouteClient.parseSearchTextResponse(sampleJson, 35_000.0, 1_500L)
        assertEquals(1, parsed.size)
        val poi = parsed[0]
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=48.55,19.12", poi.directionsUri)
        assertEquals("https://maps.google.com/?cid=456", poi.googleMapsUri)
        assertEquals("2026-11-01T12:00:00Z", poi.latestReviewPublishTimeIso)
        assertEquals("2 weeks ago", poi.latestReviewRelativeTime)
        assertEquals(2000.0, poi.detourDistanceMeters!!, 0.1)
        assertEquals(200L, poi.detourDurationSeconds!!)
    }

    @Test
    fun testSavedWaypointsAndPlannedRoutesLwwConflictAndTombstoneSync() {
        val wp = LocalSyncRow(
            table = "saved_waypoints",
            id = "wp-uuid-1",
            values = mapOf(
                "waypointId" to JsonPrimitive("wp-uuid-1"),
                "name" to JsonPrimitive("Viewpoint"),
                "latitude" to JsonPrimitive(48.8),
                "longitude" to JsonPrimitive(19.5),
                "updatedAtEpochMs" to JsonPrimitive(1000L),
                "isDeleted" to JsonPrimitive(0)
            )
        )
        val base = GarageSyncMerge.capture(GarageSyncDocument(), listOf(wp), GarageSyncDocument(), "A", 1000L)
        val devAEdit = GarageSyncMerge.capture(
            base,
            listOf(wp.copy(values = wp.values + ("name" to JsonPrimitive("Viewpoint A")))),
            base,
            "A",
            2000L
        )
        val devBDelete = GarageSyncMerge.capture(
            base,
            listOf(wp.copy(values = wp.values + ("isDeleted" to JsonPrimitive(1)) + ("updatedAtEpochMs" to JsonPrimitive(3000L)))),
            base,
            "B",
            3000L
        )
        val mergedAB = GarageSyncMerge.merge(devAEdit, devBDelete)
        val mergedBA = GarageSyncMerge.merge(devBDelete, devAEdit)
        assertEquals("LWW merge must be commutative", mergedAB, mergedBA)
        assertEquals(JsonPrimitive(1), mergedAB.rows.getValue("saved_waypoints:wp-uuid-1").fields.getValue("isDeleted").value)
        assertEquals(JsonPrimitive("Viewpoint A"), mergedAB.rows.getValue("saved_waypoints:wp-uuid-1").fields.getValue("name").value)
    }

    @Test
    fun testActiveNavigationStateRestartRecoveryPayload() {
        val json = Json { encodeDefaults = true }
        val waypoints = listOf(
            NavWaypointState("w0", 48.15, 17.11, "Start", isReached = true),
            NavWaypointState("w1", 48.35, 17.55, "Via Pass", isShapingPoint = false, isReached = false, legProfile = "MOTO_TWISTY"),
            NavWaypointState("w2", 48.72, 19.15, "Finish", isReached = false, legProfile = "FASTEST")
        )
        val remaining = listOf(RoutePoint(48.20, 17.20), RoutePoint(48.35, 17.55), RoutePoint(48.72, 19.15))
        val saved = ActiveNavigationStateEntity(
            routeId = "r-restore-1",
            vehicleId = "car-1",
            waypointsJson = json.encodeToString(waypoints),
            currentWaypointIndex = 1,
            remainingPolylineEncoded = PolylineCodec.encode(remaining),
            activeRoutingProfile = "CAR_FAST",
            isNavigating = true,
            updatedAtEpochMs = 999_999L
        )
        val restored = json.decodeFromString<ActiveNavigationStateEntity>(json.encodeToString(saved))
        assertTrue(restored.isNavigating)
        assertEquals(1, restored.currentWaypointIndex)
        assertEquals("CAR_FAST", restored.activeRoutingProfile)
        val restoredWps = json.decodeFromString<List<NavWaypointState>>(restored.waypointsJson)
        assertEquals(3, restoredWps.size)
        assertTrue(restoredWps[0].isReached)
        assertFalse(restoredWps[1].isReached)
        assertEquals(remaining.size, PolylineCodec.decode(restored.remainingPolylineEncoded).size)
    }

    @Test
    fun testOsmFreeSearchPhotonNominatimAndOverpassParsing() {
        val photonJson = """
            {
              "type": "FeatureCollection",
              "features": [
                {
                  "type": "Feature",
                  "properties": {
                    "osm_type": "R",
                    "osm_id": 92277,
                    "osm_value": "city",
                    "name": "Bangkok",
                    "country": "Thailand"
                  },
                  "geometry": {"type": "Point", "coordinates": [100.5018, 13.7563]}
                },
                {
                  "type": "Feature",
                  "properties": {
                    "osm_type": "N",
                    "osm_id": 12345,
                    "osm_value": "fuel",
                    "name": "PTT Station",
                    "street": "Sukhumvit Rd",
                    "city": "Bangkok",
                    "country": "Thailand"
                  },
                  "geometry": {"type": "Point", "coordinates": [100.5610, 13.7367]}
                }
              ]
            }
        """.trimIndent()
        val photonResults = OsmFreeSearchClient.parsePhotonSearchResponse(photonJson, 13.7563, 100.5018)
        assertEquals(2, photonResults.size)
        assertEquals("Bangkok", photonResults[0].name)
        assertEquals("Thailand", photonResults[0].address)
        assertEquals(PoiLayerSource.OSM_FREE_SEARCH, photonResults[0].source)
        assertTrue("OSM free search results must be legally plottable on OSM map", photonResults[0].canPlotOnOsmMap)
        assertEquals("Bangkok, Thailand", OsmFreeSearchClient.parsePhotonReverseResponse(photonJson))

        val nominatimJson = """
            [
              {
                "place_id": 999,
                "lat": "30.0444",
                "lon": "31.2357",
                "name": "Cairo",
                "type": "city",
                "display_name": "Cairo, Cairo Governorate, Egypt"
              }
            ]
        """.trimIndent()
        val nomResults = OsmFreeSearchClient.parseNominatimSearchResponse(nominatimJson)
        assertEquals(1, nomResults.size)
        assertEquals("Cairo", nomResults[0].name)
        assertEquals(30.0444, nomResults[0].latitude, 0.0001)
        assertEquals(31.2357, nomResults[0].longitude, 0.0001)
        assertTrue(nomResults[0].canPlotOnOsmMap)

        val nomReverseJson = """{"name":"Pyramids Rd","display_name":"Pyramids Rd, Giza, Egypt"}"""
        assertEquals("Pyramids Rd, Giza, Egypt", OsmFreeSearchClient.parseNominatimReverseResponse(nomReverseJson))

        val overpassJson = """
            {
              "elements": [
                {
                  "type": "node",
                  "id": 501,
                  "lat": 13.7580,
                  "lon": 100.5030,
                  "tags": {"amenity": "fuel", "name": "Shell Rama IV", "addr:city": "Bangkok"}
                },
                {
                  "type": "way",
                  "id": 502,
                  "center": {"lat": 13.8100, "lon": 100.5500},
                  "tags": {"amenity": "fuel", "brand": "Bangchak"}
                }
              ]
            }
        """.trimIndent()
        val route = listOf(RoutePoint(13.7563, 100.5018), RoutePoint(13.7600, 100.5050))
        val overpassResults = OsmFreeSearchClient.parseOverpassResponse(
            rawJson = overpassJson,
            category = OsmPoiCategory.FUEL,
            centerLat = 13.7563,
            centerLon = 100.5018,
            routePolyline = route
        )
        assertEquals(2, overpassResults.size)
        assertEquals("Shell Rama IV", overpassResults[0].name)
        assertEquals("Bangchak", overpassResults[1].name)
        assertTrue(overpassResults[0].detourDistanceMeters!! < overpassResults[1].detourDistanceMeters!!)
        assertTrue(overpassResults.all { it.canPlotOnOsmMap })
    }

    @Test
    fun testMapSwitcherAndColorPreferenceSanitization() {
        val defaults = SettingsSnapshot()
        assertEquals("", defaults.selectedMapSourceId)
        assertEquals("DEFAULT", defaults.mapColorPreset)
        assertEquals("#00E5FF", defaults.routeLineColorHex)
        assertEquals(0f, defaults.mapHueRotateDeg, 0.001f)
        assertEquals(0f, defaults.mapSaturation, 0.001f)
        assertEquals(0f, defaults.mapContrast, 0.001f)
        assertEquals(1f, defaults.mapBrightness, 0.001f)

        assertEquals("MOTO_AMBER", TelemetryPreferences.sanitizeMapColorPreset("moto_amber"))
        assertEquals("DEFAULT", TelemetryPreferences.sanitizeMapColorPreset("INVALID_PRESET"))
        assertEquals("#FF6D00", TelemetryPreferences.sanitizeRouteColorHex("#ff6d00"))
        assertEquals("#00E5FF", TelemetryPreferences.sanitizeRouteColorHex("not-a-color"))

        assertEquals(180f, TelemetryPreferences.sanitizeMapHueRotateDeg(999f), 0.001f)
        assertEquals(0f, TelemetryPreferences.sanitizeMapHueRotateDeg(Float.NaN), 0.001f)
        assertEquals(-1f, TelemetryPreferences.sanitizeMapSaturation(-5f), 0.001f)
        assertEquals(0f, TelemetryPreferences.sanitizeMapSaturation(Float.POSITIVE_INFINITY), 0.001f)
        assertEquals(0.8f, TelemetryPreferences.sanitizeMapContrast(2.5f), 0.001f)
        assertEquals(-0.5f, TelemetryPreferences.sanitizeMapContrast(-3.0f), 0.001f)
        assertEquals(0.3f, TelemetryPreferences.sanitizeMapBrightness(0.05f), 0.001f)
        assertEquals(1.3f, TelemetryPreferences.sanitizeMapBrightness(9.0f), 0.001f)
        assertEquals(1f, TelemetryPreferences.sanitizeMapBrightness(Float.NaN), 0.001f)

        // Map language & map options (#33)
        assertEquals("", defaults.mapLabelLanguage)
        assertEquals(1.0f, defaults.mapTextScale, 0.001f)
        assertEquals("AUTO", defaults.mapsforgeRenderTheme)
        assertEquals("", defaults.mapsforgeThemeStyleId)
        assertEquals("[]", defaults.mapsforgeDisabledOverlaysJson)
        assertTrue(defaults.showMapBuildings)
        assertTrue(defaults.showMapPois)
        assertTrue(defaults.showMapContours)
        assertTrue(defaults.showMapLabels)

        assertEquals("en", TelemetryPreferences.sanitizeMapLabelLanguage("EN"))
        assertEquals("latin", TelemetryPreferences.sanitizeMapLabelLanguage("Latin"))
        assertEquals("th", TelemetryPreferences.sanitizeMapLabelLanguage("th"))
        assertEquals("", TelemetryPreferences.sanitizeMapLabelLanguage("local"))
        assertEquals("", TelemetryPreferences.sanitizeMapLabelLanguage("bad lang!"))

        assertEquals(0.75f, TelemetryPreferences.sanitizeMapTextScale(0.1f), 0.001f)
        assertEquals(1.75f, TelemetryPreferences.sanitizeMapTextScale(3.5f), 0.001f)
        assertEquals(1.0f, TelemetryPreferences.sanitizeMapTextScale(Float.NaN), 0.001f)

        assertEquals("MOTORIDER_DARK", TelemetryPreferences.sanitizeMapsforgeRenderTheme("motorider_dark"))
        assertEquals("CUSTOM:elevate.xml", TelemetryPreferences.sanitizeMapsforgeRenderTheme("custom:elevate.xml"))
        assertEquals("AUTO", TelemetryPreferences.sanitizeMapsforgeRenderTheme("CUSTOM:  "))
        assertEquals("AUTO", TelemetryPreferences.sanitizeMapsforgeRenderTheme("UNKNOWN"))
    }

    @Test
    fun testGlobalFourHemisphereRd5NamingAndWorldwideCountryCatalog() {
        // 4-hemisphere 5x5 deg BRouter .rd5 filenames
        assertEquals("E100_N10.rd5", BrouterSegmentManager.rd5FilenameFor(13.7563, 100.5018)) // Bangkok, Thailand
        assertEquals("E30_N30.rd5", BrouterSegmentManager.rd5FilenameFor(30.0444, 31.2357))   // Cairo, Egypt
        assertEquals("E15_N45.rd5", BrouterSegmentManager.rd5FilenameFor(48.1486, 17.1077))   // Bratislava, Slovakia
        assertEquals("W75_N40.rd5", BrouterSegmentManager.rd5FilenameFor(40.7128, -74.0060))  // New York, USA
        assertEquals("E150_S35.rd5", BrouterSegmentManager.rd5FilenameFor(-33.8688, 151.2093)) // Sydney, Australia
        assertEquals("W60_S35.rd5", BrouterSegmentManager.rd5FilenameFor(-34.6037, -58.3816)) // Buenos Aires, Argentina

        val catalog = OfflineMapManager.COUNTRY_CATALOG
        assertTrue("Expected worldwide catalog with >= 65 countries, got ${catalog.size}", catalog.size >= 65)

        val thailand = OfflineMapManager.findCountries("Thailand", catalog)
        assertTrue("Thailand must be in worldwide country catalog", thailand.isNotEmpty())
        assertTrue(thailand.first().mapsforgeV5Url.contains("asia/thailand.map"))

        val egypt = OfflineMapManager.findCountries("Egypt", catalog)
        assertTrue("Egypt must be in worldwide country catalog", egypt.isNotEmpty())
        assertTrue(egypt.first().mapsforgeV5Url.contains("africa/egypt.map"))

        val regions = catalog.map { it.region }.toSet()
        assertTrue(regions.any { it.equals("Asia", ignoreCase = true) })
        assertTrue(regions.any { it.equals("Africa", ignoreCase = true) })
        assertTrue(regions.any { it.equals("Europe", ignoreCase = true) })
    }

    @Test
    fun testMaintenanceSortBySoonestDueOrder() {
        fun task(id: String, name: String) = MaintenanceTaskEntity(
            taskId = id,
            motorcycleId = "b1",
            category = "Engine",
            taskName = name,
            actionType = "Replace",
            firstBreakInAtKm = null,
            intervalKm = 6000.0,
            intervalMonths = 12,
            warningThresholdKm = 500.0,
            warningThresholdDays = 30,
            oemPartNumbersJson = "[]",
            notes = ""
        )

        val okFar = MaintenanceTaskStatus(task("t_ok_far", "Valves"), TaskStatus.OK, 8000.0, 250L, 18000.0, 10000.0, 0.2f)
        val okSoon = MaintenanceTaskStatus(task("t_ok_soon", "Air Filter"), TaskStatus.OK, 900.0, 90L, 10900.0, 10000.0, 0.85f)
        val dueSoonLater = MaintenanceTaskStatus(task("t_soon_2", "Spark Plugs"), TaskStatus.DUE_SOON, 420.0, 20L, 10420.0, 10000.0, 0.93f)
        val dueSoonFirst = MaintenanceTaskStatus(task("t_soon_1", "Chain"), TaskStatus.DUE_SOON, 120.0, 60L, 10120.0, 10000.0, 0.98f)
        val overdueMild = MaintenanceTaskStatus(task("t_over_mild", "Brake Fluid"), TaskStatus.OVERDUE, -150.0, 10L, 9850.0, 9000.0, 1.0f)
        val overdueSevere = MaintenanceTaskStatus(task("t_over_sev", "Engine Oil"), TaskStatus.OVERDUE, -1800.0, -40L, 8200.0, 5000.0, 1.0f)
        val unscheduled = MaintenanceTaskStatus(task("t_none", "Custom Check"), TaskStatus.OK, null, null, null, null, 0f)

        val sorted = MaintenanceEvaluator.sortBySoonestDue(
            listOf(unscheduled, okFar, dueSoonLater, overdueMild, okSoon, overdueSevere, dueSoonFirst)
        )
        assertEquals(
            listOf("t_over_sev", "t_over_mild", "t_soon_1", "t_soon_2", "t_ok_soon", "t_ok_far", "t_none"),
            sorted.map { it.task.taskId }
        )
    }

    @Test
    fun testBilingualPoiFormattingDistanceDetourProgressiveAndCorridorQueries() {
        // 1. Bilingual formatting: local + distinct English vs identical vs blank
        val thaiCafe = PoiResultItem(
            id = "p1",
            name = "กาแฟอเมซอน",
            category = "Coffee / Cafe",
            address = "Chiang Mai",
            latitude = 18.7900,
            longitude = 98.9850,
            source = PoiLayerSource.OFFLINE_MAPSFORGE_POI,
            detourDistanceMeters = 180.0,
            localName = "กาแฟอเมซอน",
            englishName = "Cafe Amazon",
            distanceMeters = 320.0,
            detourMeters = 180.0
        )
        assertEquals("กาแฟอเมซอน (Cafe Amazon)", thaiCafe.formattedBilingualName())
        assertEquals("320 m", thaiCafe.formattedDistance(DistanceUnit.KM, includeDetour = false))
        assertEquals("320 m (+180 m)", thaiCafe.formattedDistance(DistanceUnit.KM, includeDetour = true))
        assertTrue(thaiCafe.canPlotOnOsmMap)

        val sameName = thaiCafe.copy(localName = "Shell", englishName = "shell", distanceMeters = 1850.0, detourMeters = 1200.0)
        assertEquals("Shell", sameName.formattedBilingualName())
        assertEquals("1.9 km (+1.2 km)", sameName.formattedDistance(DistanceUnit.KM, includeDetour = true))

        // 2. Multi-mirror progressive Overpass + broad coffee tags + corridor query
        assertTrue(OsmFreeSearchClient.OVERPASS_MIRRORS.size >= 3)
        assertEquals(listOf(2_500, 8_000, 20_000), OsmFreeSearchClient.buildProgressiveRadii(20_000))
        val coffeeQl = OsmFreeSearchClient.buildOverpassNearbyQuery(OsmPoiCategory.CAFE, 18.79, 98.98, 2_500)
        assertTrue(coffeeQl.contains("""["amenity"="cafe"]"""))
        assertTrue(coffeeQl.contains("""["shop"="coffee"]"""))
        assertTrue(coffeeQl.contains("""["cuisine"~"coffee",i]"""))

        val route = listOf(RoutePoint(18.78, 98.98), RoutePoint(18.85, 99.02), RoutePoint(18.92, 99.05))
        val corridorQl = OsmFreeSearchClient.buildOverpassCorridorQuery(OsmPoiCategory.CAFE, null, route, 1_200)
        assertNotNull(corridorQl)
        assertTrue(corridorQl!!.contains("(around:1200,18.78000,98.98000,18.85000,99.02000,18.92000,99.05000)"))

        // 3. Bilingual Overpass & Nominatim namedetails extraction
        val overpassBilingual = """
            {
              "elements": [
                {
                  "type": "node",
                  "id": 901,
                  "lat": 18.7901,
                  "lon": 98.9851,
                  "tags": {"amenity": "cafe", "name": "กาแฟอเมซอน", "name:en": "Cafe Amazon"}
                },
                {
                  "type": "node",
                  "id": 902,
                  "lat": 18.7960,
                  "lon": 98.9900,
                  "tags": {"shop": "coffee", "name": "อาข่า อ่ามา", "int_name": "Akha Ama Coffee"}
                }
              ]
            }
        """.trimIndent()
        val parsedOverpass = OsmFreeSearchClient.parseOverpassResponse(overpassBilingual, OsmPoiCategory.CAFE, 18.7890, 98.9845)
        assertEquals(2, parsedOverpass.size)
        assertEquals("กาแฟอเมซอน (Cafe Amazon)", parsedOverpass[0].formattedBilingualName())
        assertEquals("อาข่า อ่ามา (Akha Ama Coffee)", parsedOverpass[1].formattedBilingualName())
        assertTrue(parsedOverpass[0].distanceMeters!! < parsedOverpass[1].distanceMeters!!)

        val nominatimBilingual = """
            [
              {
                "place_id": 77,
                "lat": "30.0444",
                "lon": "31.2357",
                "name": "القاهرة",
                "namedetails": {"name": "القاهرة", "name:en": "Cairo"},
                "type": "city",
                "display_name": "القاهرة, Egypt"
              }
            ]
        """.trimIndent()
        val parsedNom = OsmFreeSearchClient.parseNominatimSearchResponse(nominatimBilingual, 30.05, 31.24)
        assertEquals("القاهرة (Cairo)", parsedNom[0].formattedBilingualName())

        // 4. Deduplication merges offline + online POIs within 60 m & sorts strictly by closest distance / detour
        val offlineWithoutEn = thaiCafe.copy(id = "offline_1", englishName = null, address = "")
        val onlineWithEn = parsedOverpass[0].copy(id = "osm_node_901", address = "Nimman Rd")
        val merged = OsmFreeSearchClient.mergeAndDeduplicatePois(listOf(parsedOverpass[1], offlineWithoutEn, onlineWithEn), sortByDetour = false)
        assertEquals(2, merged.size)
        assertEquals("กาแฟอเมซอน (Cafe Amazon)", merged[0].formattedBilingualName())
        assertEquals("Nimman Rd", merged[0].address)
    }

    @Test
    fun testRd5GridTileExplanation() {
        val e100 = BrouterSegmentManager.parseRd5TileInfo("E100_N10.rd5")
        val e95 = BrouterSegmentManager.parseRd5TileInfo("E95_N5.rd5")
        val w75 = BrouterSegmentManager.parseRd5TileInfo("W75_N40.rd5")
        val s35 = BrouterSegmentManager.parseRd5TileInfo("E150_S35.rd5")
        assertNotNull(e100)
        assertNotNull(e95)
        assertNotNull(w75)
        assertNotNull(s35)
        assertNull(BrouterSegmentManager.parseRd5TileInfo("invalid.rd5"))

        val desc100 = BrouterSegmentManager.describeRd5Tile("E100_N10.rd5", isSk = false)
        val desc95 = BrouterSegmentManager.describeRd5Tile("E95_N5.rd5", isSk = false)
        val descW75 = BrouterSegmentManager.describeRd5Tile("W75_N40.rd5", isSk = false)
        val descS35 = BrouterSegmentManager.describeRd5Tile("E150_S35.rd5", isSk = false)
        assertTrue("Expected 10°N–15°N in $desc100", desc100.contains("10°N") && desc100.contains("15°N") && desc100.contains("100°E") && desc100.contains("105°E"))
        assertTrue("Expected 5°N–10°N in $desc95", desc95.contains("5°N") && desc95.contains("10°N") && desc95.contains("95°E") && desc95.contains("100°E"))
        assertTrue("Expected 40°N–45°N, 75°W–70°W in $descW75", descW75.contains("40°N") && descW75.contains("75°W") && descW75.contains("70°W"))
        assertTrue("Expected 35°S–30°S, 150°E–155°E in $descS35", descS35.contains("35°S") && descS35.contains("30°S") && descS35.contains("150°E"))
        assertNotEquals(desc100, desc95)
    }

    @Test
    fun testMapPinCategoryResolutionForCoffeeViewpointFuelAndWaypoints() {
        assertEquals(MapPinCategory.CAFE, MapPinCategory.resolve("Coffee / Cafe", "Starbucks"))
        assertEquals(MapPinCategory.CAFE, MapPinCategory.resolve(null, "Kaviareň u babičky"))
        assertEquals(MapPinCategory.VIEWPOINT, MapPinCategory.resolve("viewpoint", "Kamzík"))
        assertEquals(MapPinCategory.VIEWPOINT, MapPinCategory.resolve(null, "Dalekohlad Devín"))
        assertEquals(MapPinCategory.VIEWPOINT, MapPinCategory.resolve(null, "Vyhliadka Hrad"))
        assertEquals(MapPinCategory.FUEL, MapPinCategory.resolve("fuel", "Station"))
        assertEquals(MapPinCategory.FUEL, MapPinCategory.resolve(null, "Gas Station"))
        assertEquals(MapPinCategory.FUEL, MapPinCategory.resolve(null, "Slovnaft Bratislava"))
        assertEquals(MapPinCategory.RESTAURANT, MapPinCategory.resolve("restaurant", "Koliba"))

        val cafePoi = PoiResultItem(
            id = "poi_cafe",
            name = "Cafe Amazon",
            category = "Coffee / Cafe",
            address = "Main St",
            latitude = 48.15,
            longitude = 17.11,
            source = PoiLayerSource.OSM_FREE_SEARCH
        )
        assertEquals(MapPinCategory.CAFE, MapPinCategory.resolveForPoi(cafePoi))

        val genericPoi = cafePoi.copy(id = "poi_unknown", name = "Random Spot", category = "Place")
        assertEquals(MapPinCategory.GENERIC_PIN, MapPinCategory.resolveForPoi(genericPoi))

        val baseWp = RouteWaypoint(id = "w1", latitude = 48.15, longitude = 17.11, name = "Point")
        assertEquals(MapPinCategory.START, MapPinCategory.resolveForWaypoint(baseWp, index = 0, totalCount = 3))
        assertEquals(MapPinCategory.WAYPOINT, MapPinCategory.resolveForWaypoint(baseWp, index = 1, totalCount = 3))
        assertEquals(MapPinCategory.FINISH, MapPinCategory.resolveForWaypoint(baseWp, index = 2, totalCount = 3))
        assertEquals(
            MapPinCategory.SHAPING,
            MapPinCategory.resolveForWaypoint(baseWp.copy(isShapingPoint = true), index = 1, totalCount = 3)
        )
        assertEquals(
            MapPinCategory.CAFE,
            MapPinCategory.resolveForWaypoint(baseWp.copy(iconCategory = "CAFE"), index = 0, totalCount = 3)
        )
        assertEquals(
            MapPinCategory.FUEL,
            MapPinCategory.resolveForWaypoint(baseWp.copy(iconCategory = MapPinCategory.FUEL.name), index = 1, totalCount = 3)
        )
    }

    @Test
    fun testTerrainClassificationFromBrouterTagsAndOsrmAlternatives() {
        assertEquals(RouteTerrainType.ROAD, RouteTerrainClassifier.classifyOsmWayTags("highway=motorway surface=asphalt"))
        assertEquals(RouteTerrainType.PAVED, RouteTerrainClassifier.classifyOsmWayTags("highway=secondary surface=asphalt"))
        assertEquals(RouteTerrainType.UNPAVED, RouteTerrainClassifier.classifyOsmWayTags("highway=track surface=gravel"))
        assertEquals(RouteTerrainType.ENDURO, RouteTerrainClassifier.classifyOsmWayTags("highway=path surface=dirt tracktype=grade5"))

        val pts = listOf(
            RoutePoint(48.1000, 17.1000),
            RoutePoint(48.1100, 17.1000),
            RoutePoint(48.1200, 17.1000),
            RoutePoint(48.1300, 17.1000),
            RoutePoint(48.1400, 17.1000)
        )
        fun brouterMsg(pt: RoutePoint, linkDistMeters: Int, wayKv: String): String = listOf(
            (pt.longitude * 1_000_000).toLong().toString(),
            (pt.latitude * 1_000_000).toLong().toString(),
            "200",
            linkDistMeters.toString(),
            "40",
            "80",
            "10",
            "0",
            "0",
            wayKv,
            "",
            "",
            ""
        ).joinToString("\t")

        val messages = listOf(
            brouterMsg(pts[1], 1112, "highway=motorway surface=asphalt"),
            brouterMsg(pts[2], 1112, "highway=secondary surface=asphalt"),
            brouterMsg(pts[3], 1112, "highway=track surface=gravel"),
            brouterMsg(pts[4], 1112, "highway=path surface=dirt tracktype=grade5")
        )
        val (segs, breakdown) = RouteTerrainClassifier.classifyFromBrouterMessages(pts, messages, RoutingProfile.MOTO_TWISTY)
        assertEquals(4, segs.size)
        assertEquals(
            listOf(RouteTerrainType.ROAD, RouteTerrainType.PAVED, RouteTerrainType.UNPAVED, RouteTerrainType.ENDURO),
            segs.map { it.terrain }
        )
        assertTrue(breakdown.hasData())
        assertTrue(breakdown.roadMeters > 0.0)
        assertTrue(breakdown.pavedMeters > 0.0)
        assertTrue(breakdown.unpavedMeters > 0.0)
        assertTrue(breakdown.enduroMeters > 0.0)

        val altPts1 = listOf(RoutePoint(48.10, 17.10), RoutePoint(48.12, 17.11), RoutePoint(48.14, 17.12))
        val altPts2 = listOf(RoutePoint(48.10, 17.10), RoutePoint(48.12, 17.14), RoutePoint(48.14, 17.12))
        val poly1 = PolylineCodec.encode(altPts1)
        val poly2 = PolylineCodec.encode(altPts2)
        val osrmJson = """
            {
              "code": "Ok",
              "routes": [
                {
                  "geometry": "$poly1",
                  "distance": 5200.0,
                  "duration": 280.0,
                  "legs": [
                    {
                      "steps": [
                        {
                          "distance": 3000.0,
                          "duration": 100.0,
                          "name": "D1",
                          "ref": "D1",
                          "maneuver": {"type": "depart", "location": [17.10, 48.10]},
                          "intersections": [{"classes": ["motorway"]}]
                        },
                        {
                          "distance": 2200.0,
                          "duration": 180.0,
                          "name": "Hlavna",
                          "ref": "",
                          "maneuver": {"type": "turn", "modifier": "right", "location": [17.11, 48.12]},
                          "intersections": [{"classes": []}]
                        }
                      ]
                    }
                  ]
                },
                {
                  "geometry": "$poly2",
                  "distance": 6100.0,
                  "duration": 420.0,
                  "legs": [
                    {
                      "steps": [
                        {
                          "distance": 3500.0,
                          "duration": 220.0,
                          "name": "Gravel Track",
                          "ref": "",
                          "maneuver": {"type": "depart", "location": [17.10, 48.10]},
                          "intersections": [{"classes": ["unpaved"]}]
                        },
                        {
                          "distance": 2600.0,
                          "duration": 200.0,
                          "name": "Scenic Rd",
                          "ref": "",
                          "maneuver": {"type": "arrive", "location": [17.12, 48.14]},
                          "intersections": [{"classes": []}]
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val wps = listOf(
            RouteWaypoint("s", 48.10, 17.10, "Start"),
            RouteWaypoint("e", 48.14, 17.12, "End")
        )
        val osrmRoutes = CarRoutingEngine.parseOsrmRoutesJson(osrmJson, wps, RoutingProfile.CAR_FASTEST, "Test OSRM")
        assertTrue("Expected >= 2 OSRM alternative routes", osrmRoutes.size >= 2)
        assertTrue(osrmRoutes.all { it.terrainSegments.isNotEmpty() && it.terrainBreakdown.hasData() })
        assertTrue(osrmRoutes[0].terrainBreakdown.roadMeters > 0.0)
        assertTrue(osrmRoutes[1].terrainBreakdown.unpavedMeters > 0.0)
    }

    @Test
    fun testRoutePlannerCandidateProfilesAndDeduplication() {
        for (profile in RoutingProfile.entries) {
            val candidates = RoutePlannerEngine.buildCandidateProfiles(profile)
            assertEquals("Expected 3 candidate profiles for $profile", 3, candidates.size)
            assertEquals("Primary profile must be first for $profile", profile, candidates.first())
            assertEquals("Candidate profiles must be distinct for $profile", 3, candidates.distinct().size)
        }

        val ptsA = listOf(RoutePoint(48.1486, 17.1077), RoutePoint(48.1586, 17.1177), RoutePoint(48.1686, 17.1277))
        val ptsNearDup = listOf(RoutePoint(48.1486, 17.1077), RoutePoint(48.1588, 17.1179), RoutePoint(48.1686, 17.1277))
        val ptsDistinct = listOf(RoutePoint(48.1486, 17.1077), RoutePoint(48.1700, 17.1450), RoutePoint(48.1686, 17.1277))

        val routeA = ComputedRoute(
            routeId = "r_a",
            name = "Route A",
            profileCode = RoutingProfile.MOTO_TWISTY.code,
            waypoints = emptyList(),
            points = ptsA,
            distanceMeters = 3000.0,
            durationSeconds = 180L,
            elevationGainMeters = 50.0,
            encodedPolyline = PolylineCodec.encode(ptsA),
            terrainBreakdown = TerrainBreakdown(pavedMeters = 3000.0)
        )
        val routeNearDup = routeA.copy(
            routeId = "r_dup",
            points = ptsNearDup,
            distanceMeters = 3030.0,
            encodedPolyline = PolylineCodec.encode(ptsNearDup)
        )
        val routeDistinct = routeA.copy(
            routeId = "r_distinct",
            points = ptsDistinct,
            distanceMeters = 4500.0,
            encodedPolyline = PolylineCodec.encode(ptsDistinct),
            terrainBreakdown = TerrainBreakdown(unpavedMeters = 4500.0)
        )

        val deduped = RoutePlannerEngine.deduplicateRoutes(listOf(routeA, routeNearDup, routeDistinct))
        assertEquals(2, deduped.size)
        assertEquals(listOf("r_a", "r_distinct"), deduped.map { it.routeId })
    }

    @Test
    fun testOsmPoiSearchCacheHitsSpatialToleranceAndTtlExpiry() = runBlocking {
        var nowMs = 1_000_000L
        var providerCallCount = 0
        val samplePoi = PoiResultItem(
            id = "offline_cafe_1",
            name = "Cafe Bratislava",
            category = "Coffee / Cafe",
            address = "Korzo 1",
            latitude = 48.1495,
            longitude = 17.1085,
            source = PoiLayerSource.OFFLINE_MAPSFORGE_POI
        )
        val fakeProvider = object : OfflineMapPoiProvider {
            override suspend fun searchNearby(
                category: OsmPoiCategory?,
                query: String?,
                centerLat: Double,
                centerLon: Double,
                radiusMeters: Int,
                limit: Int
            ): List<PoiResultItem> {
                providerCallCount++
                val d = GeoUtils.distanceMeters(centerLat, centerLon, samplePoi.latitude, samplePoi.longitude)
                return listOf(samplePoi.copy(distanceMeters = d, detourDistanceMeters = d))
            }

            override suspend fun searchAlongRoute(
                category: OsmPoiCategory?,
                query: String?,
                routePolyline: List<RoutePoint>,
                userLat: Double,
                userLon: Double,
                corridorMeters: Int,
                maxAheadKm: Double,
                limit: Int
            ): List<PoiResultItem> = emptyList()
        }
        val offlineHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Offline test stub")
                    .body("".toResponseBody(null))
                    .build()
            }
            .build()

        val client = OsmFreeSearchClient(
            httpClient = offlineHttp,
            offlinePoiProvider = fakeProvider,
            clockMs = { nowMs }
        )

        // (a) Initial miss populates cache; second call at exact coords hits cache without calling provider
        val firstRes = client.searchCategoryNoKey(OsmPoiCategory.CAFE, 48.1486, 17.1077, radiusMeters = 5_000).getOrThrow()
        assertEquals(1, firstRes.size)
        assertEquals(1, providerCallCount)

        val secondRes = client.searchCategoryNoKey(OsmPoiCategory.CAFE, 48.1486, 17.1077, radiusMeters = 5_000).getOrThrow()
        assertEquals(1, secondRes.size)
        assertEquals(1, providerCallCount)

        // (b) Nearby call ~300 m away hits spatial tolerance cache and recomputes distanceMeters
        val nearbyLat = 48.1513 // ~300 m north of 48.1486
        val nearbyLon = 17.1077
        val thirdRes = client.searchCategoryNoKey(OsmPoiCategory.CAFE, nearbyLat, nearbyLon, radiusMeters = 5_000).getOrThrow()
        assertEquals(1, thirdRes.size)
        assertEquals(1, providerCallCount)
        val expectedDist = GeoUtils.distanceMeters(nearbyLat, nearbyLon, samplePoi.latitude, samplePoi.longitude)
        assertEquals(expectedDist, thirdRes[0].distanceMeters!!, 1.0)
        assertNotEquals(firstRes[0].distanceMeters!!, thirdRes[0].distanceMeters!!, 5.0)

        // (c) Core category CAFE uses 6-hour TTL (21_600_000 ms), so 15 min is STILL a cache hit
        nowMs += OsmFreeSearchClient.DEFAULT_CACHE_TTL_MS + 1_000L
        val stillCachedCafe = client.searchCategoryNoKey(OsmPoiCategory.CAFE, 48.1486, 17.1077, radiusMeters = 5_000).getOrThrow()
        assertEquals(1, stillCachedCafe.size)
        assertEquals(1, providerCallCount)

        // Advancing past 6-hour CORE_CACHE_TTL_MS expires CAFE cache and calls provider again
        nowMs += (OsmFreeSearchClient.CORE_CACHE_TTL_MS - OsmFreeSearchClient.DEFAULT_CACHE_TTL_MS)
        val fourthRes = client.searchCategoryNoKey(OsmPoiCategory.CAFE, 48.1486, 17.1077, radiusMeters = 5_000).getOrThrow()
        assertEquals(1, fourthRes.size)
        assertEquals(2, providerCallCount)

        // (d) Non-core category PARKING uses 15-minute DEFAULT_CACHE_TTL_MS
        val parkingFirst = client.searchCategoryNoKey(OsmPoiCategory.PARKING, 48.1486, 17.1077, radiusMeters = 5_000).getOrThrow()
        assertEquals(1, parkingFirst.size)
        assertEquals(3, providerCallCount)

        val parkingHit = client.searchCategoryNoKey(OsmPoiCategory.PARKING, 48.1486, 17.1077, radiusMeters = 5_000).getOrThrow()
        assertEquals(1, parkingHit.size)
        assertEquals(3, providerCallCount)

        nowMs += OsmFreeSearchClient.DEFAULT_CACHE_TTL_MS + 1_000L
        val parkingExpired = client.searchCategoryNoKey(OsmPoiCategory.PARKING, 48.1486, 17.1077, radiusMeters = 5_000).getOrThrow()
        assertEquals(1, parkingExpired.size)
        assertEquals(4, providerCallCount)

        // (e) clearCache() invalidates entries
        client.clearCache()
        client.searchCategoryNoKey(OsmPoiCategory.CAFE, 48.1486, 17.1077, radiusMeters = 5_000).getOrThrow()
        assertEquals(5, providerCallCount)
    }

    @Test
    fun testStreamingPoiSearchCombinedOverpassAndDiskTileCache() = runBlocking {
        assertEquals(
            "",
            OsmFreeSearchClient.buildCombinedCategoriesOverpassQuery(emptyList(), 48.1486, 17.1077, 5_000)
        )
        val query = OsmFreeSearchClient.buildCombinedCategoriesOverpassQuery(
            categories = listOf(OsmPoiCategory.FUEL, OsmPoiCategory.CAFE),
            centerLat = 48.1486,
            centerLon = 17.1077,
            radiusMeters = 8_000
        )
        assertTrue(query.contains("(around:8000,48.14860,17.10770)"))
        assertTrue(query.contains("""["amenity"="fuel"]"""))
        assertTrue(query.contains("""["amenity"="cafe"]"""))

        val rawOverpassJson = """
            {
              "elements": [
                {
                  "type": "node",
                  "id": 1001,
                  "lat": 48.1490,
                  "lon": 17.1080,
                  "tags": {
                    "amenity": "fuel",
                    "name": "Slovnaft",
                    "brand": "Slovnaft",
                    "addr:street": "Bajkalská"
                  }
                },
                {
                  "type": "way",
                  "id": 2002,
                  "center": { "lat": 48.1500, "lon": 17.1090 },
                  "tags": {
                    "amenity": "cafe",
                    "name": "Kaviareň Korzo",
                    "name:en": "Korzo Coffee"
                  }
                }
              ]
            }
        """.trimIndent()
        val parsed = OsmFreeSearchClient.parseCombinedOverpassResponse(
            rawJson = rawOverpassJson,
            categories = listOf(OsmPoiCategory.FUEL, OsmPoiCategory.CAFE),
            centerLat = 48.1486,
            centerLon = 17.1077
        )
        assertEquals(1, parsed[OsmPoiCategory.FUEL]?.size)
        assertEquals("Slovnaft", parsed[OsmPoiCategory.FUEL]?.first()?.localName)
        assertEquals(1, parsed[OsmPoiCategory.CAFE]?.size)
        assertTrue(parsed[OsmPoiCategory.CAFE]?.first()?.name?.contains("Korzo Coffee") == true)

        val tempDir = Files.createTempDirectory("kurve_poi_tile_test").toFile()
        try {
            val partialEmissions = mutableListOf<List<PoiResultItem>>()
            val fakeProvider = object : OfflineMapPoiProvider {
                override suspend fun searchNearby(
                    category: OsmPoiCategory?,
                    query: String?,
                    centerLat: Double,
                    centerLon: Double,
                    radiusMeters: Int,
                    limit: Int
                ): List<PoiResultItem> = parsed[category].orEmpty()

                override suspend fun searchAlongRoute(
                    category: OsmPoiCategory?,
                    query: String?,
                    routePolyline: List<RoutePoint>,
                    userLat: Double,
                    userLon: Double,
                    corridorMeters: Int,
                    maxAheadKm: Double,
                    limit: Int
                ): List<PoiResultItem> = emptyList()
            }
            val offlineHttp = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(503)
                        .message("Offline")
                        .body("".toResponseBody(null))
                        .build()
                }
                .build()
            val client = OsmFreeSearchClient(
                httpClient = offlineHttp,
                offlinePoiProvider = fakeProvider,
                cacheDir = tempDir
            )
            client.isOnlineAllowedProvider = { false }

            // Clamping 99999 MB -> 4 GB (4096 MB)
            client.setMaxCacheSizeMb(99_999)
            assertEquals(4096L * 1024L * 1024L, client.getDiskCacheStats().maxBytes)

            val importSummary = client.importPoisToCache(
                poisByCategory = parsed,
                centerLat = 48.1486,
                centerLon = 17.1077,
                radiusMeters = 8_000
            )
            assertEquals(2, importSummary.totalPoisCached)
            assertEquals(2, importSummary.categoriesFetched)

            val stats = client.getDiskCacheStats()
            assertTrue(stats.usedBytes > 0L)
            assertEquals(2, stats.tileCount)
            assertEquals(2, stats.cachedPoiCount)

            val perCat = client.getPerCategoryCacheStats()
            assertEquals(setOf(OsmPoiCategory.FUEL, OsmPoiCategory.CAFE), perCat.map { it.category }.toSet())
            assertTrue(perCat.all { it.poiCount == 1 && it.approxBytes > 0L })

            // Verify onPartialResults callback fires on cached / offline search
            val searchRes = client.searchCategoryNoKey(
                category = OsmPoiCategory.FUEL,
                centerLat = 48.1486,
                centerLon = 17.1077,
                radiusMeters = 8_000,
                onPartialResults = { items -> partialEmissions.add(items) }
            ).getOrThrow()
            assertEquals(1, searchRes.size)
            assertTrue(partialEmissions.isNotEmpty())
            assertEquals("Slovnaft", partialEmissions.first().first().localName)

            // Deleting FUEL removes only FUEL and keeps CAFE
            client.clearCategoryFromDiskCache(OsmPoiCategory.FUEL)
            val afterDelete = client.getPerCategoryCacheStats()
            assertEquals(listOf(OsmPoiCategory.CAFE), afterDelete.map { it.category })
            assertEquals(1, client.getDiskCacheStats().tileCount)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testNetworkPolicyGuardAndOfflineAutoShowPreferences() {
        assertEquals(
            NetworkCheckResult.BLOCKED_FULL_OFFLINE,
            NetworkPolicyGuard.evaluateDownloadPolicy(fullOfflineMode = true, wifiOnly = false, isOnWifi = true)
        )
        assertEquals(
            NetworkCheckResult.BLOCKED_FULL_OFFLINE,
            NetworkPolicyGuard.evaluateDownloadPolicy(fullOfflineMode = true, wifiOnly = true, isOnWifi = true)
        )
        assertEquals(
            NetworkCheckResult.BLOCKED_FULL_OFFLINE,
            NetworkPolicyGuard.evaluateDownloadPolicy(fullOfflineMode = true, wifiOnly = false, isOnWifi = false)
        )
        assertEquals(
            NetworkCheckResult.BLOCKED_WIFI_ONLY,
            NetworkPolicyGuard.evaluateDownloadPolicy(fullOfflineMode = false, wifiOnly = true, isOnWifi = false)
        )
        assertEquals(
            NetworkCheckResult.ALLOWED,
            NetworkPolicyGuard.evaluateDownloadPolicy(fullOfflineMode = false, wifiOnly = true, isOnWifi = true)
        )
        assertEquals(
            NetworkCheckResult.ALLOWED,
            NetworkPolicyGuard.evaluateDownloadPolicy(fullOfflineMode = false, wifiOnly = false, isOnWifi = false)
        )
        assertEquals(
            NetworkCheckResult.ALLOWED,
            NetworkPolicyGuard.evaluateDownloadPolicy(fullOfflineMode = false, wifiOnly = false, isOnWifi = true)
        )

        assertEquals(emptySet<String>(), TelemetryPreferences.parseAutoShowPoiCategories(null))
        assertEquals(emptySet<String>(), TelemetryPreferences.parseAutoShowPoiCategories(""))
        assertEquals(emptySet<String>(), TelemetryPreferences.parseAutoShowPoiCategories("[]"))
        assertEquals(emptySet<String>(), TelemetryPreferences.parseAutoShowPoiCategories("not-json"))
        assertEquals(
            setOf("FUEL", "CAFE", "VIEWPOINT"),
            TelemetryPreferences.parseAutoShowPoiCategories("""["fuel", " cafe ", "", "VIEWPOINT"]""")
        )

        assertEquals(1_000, TelemetryPreferences.sanitizeAutoShowPoiRadiusMeters(100))
        assertEquals(5_000, TelemetryPreferences.sanitizeAutoShowPoiRadiusMeters(5_000))
        assertEquals(25_000, TelemetryPreferences.sanitizeAutoShowPoiRadiusMeters(90_000))

        assertEquals(16, TelemetryPreferences.sanitizePoiCacheMaxMb(1))
        assertEquals(512, TelemetryPreferences.sanitizePoiCacheMaxMb(512))
        assertEquals(4096, TelemetryPreferences.sanitizePoiCacheMaxMb(99_999))
    }

    @Test
    fun testMotorcycleDurationEstimatorAndRoutePreviewStyles() {
        assertEquals("kurve-moto-fast", RoutingProfile.MOTO_FAST.brfName)
        assertNotEquals("fastbike", RoutingProfile.MOTO_FAST.brfName)

        // 100 km ROAD route on MOTO_FAST -> realistic motorcycle duration (~55–75 min, NOT 240+ min bicycle time)
        val motoRoadDurationSec = RouteDurationEstimator.estimateDurationSeconds(
            distanceMeters = 100_000.0,
            terrainBreakdown = TerrainBreakdown(roadMeters = 100_000.0),
            elevationGainMeters = 400.0,
            curveCount = 25,
            profile = RoutingProfile.MOTO_FAST
        )
        val motoRoadMin = motoRoadDurationSec / 60.0
        assertTrue("Expected MOTO_FAST 100km road duration in 55..75 min, got $motoRoadMin", motoRoadMin in 55.0..75.0)

        // 30 km ENDURO route takes significantly longer per km than 30 km ROAD
        val road30Sec = RouteDurationEstimator.estimateDurationSeconds(
            distanceMeters = 30_000.0,
            terrainBreakdown = TerrainBreakdown(roadMeters = 30_000.0),
            elevationGainMeters = 200.0,
            curveCount = 10,
            profile = RoutingProfile.MOTO_TWISTY
        )
        val enduro30Sec = RouteDurationEstimator.estimateDurationSeconds(
            distanceMeters = 30_000.0,
            terrainBreakdown = TerrainBreakdown(enduroMeters = 30_000.0),
            elevationGainMeters = 200.0,
            curveCount = 10,
            profile = RoutingProfile.OFFROAD_ENDURO
        )
        assertTrue(
            "Expected 30km ENDURO ($enduro30Sec s) to take >2x longer than 30km ROAD ($road30Sec s)",
            enduro30Sec > road30Sec * 2L
        )

        // BICYCLE_TREKKING still uses cycling speed (~18–22 km/h)
        val bikeDistanceMeters = 20_000.0
        val bikeSec = RouteDurationEstimator.estimateDurationSeconds(
            distanceMeters = bikeDistanceMeters,
            terrainBreakdown = TerrainBreakdown(pavedMeters = bikeDistanceMeters),
            elevationGainMeters = 150.0,
            curveCount = 5,
            profile = RoutingProfile.BICYCLE_TREKKING
        )
        val bikeSpeedKmh = (bikeDistanceMeters / bikeSec.toDouble()) * 3.6
        assertTrue("Expected BICYCLE_TREKKING speed in 18..22 km/h, got $bikeSpeedKmh", bikeSpeedKmh in 18.0..22.0)

        // countCurves detects sharp turns on a zigzag polyline with >= 60m spacing
        val zigzagPoints = List(10) { idx ->
            val lat = 48.15 + if (idx % 2 == 0) 0.0 else 0.002
            val lon = 17.10 + idx * 0.003
            RoutePoint(latitude = lat, longitude = lon)
        }
        val detectedCurves = RouteDurationEstimator.countCurves(zigzagPoints)
        assertTrue("Expected multiple detected curves on zigzag polyline, got $detectedCurves", detectedCurves >= 6)

        // RoutePreviewStyle.entries includes all 11 expected styles
        val expectedStyles = setOf(
            RoutePreviewStyle.FASTEST,
            RoutePreviewStyle.TOURING,
            RoutePreviewStyle.CURVY,
            RoutePreviewStyle.EXTRA_CURVY,
            RoutePreviewStyle.NICEST,
            RoutePreviewStyle.NO_ENDURO,
            RoutePreviewStyle.NO_HIGHWAYS,
            RoutePreviewStyle.ADVENTURE,
            RoutePreviewStyle.GRAVEL_EXPLORER,
            RoutePreviewStyle.MOSTLY_ENDURO,
            RoutePreviewStyle.HARD_ENDURO
        )
        assertEquals(expectedStyles, RoutePreviewStyle.entries.toSet())
    }

    @Test
    fun testMotorbikeTypesStrictRoadProfilesAndDistinctDetourMath() {
        // 1. MotorbikeType.defaultSetForVehicle mappings
        assertEquals(
            setOf(MotorbikeType.ENDURO, MotorbikeType.ADVENTURE),
            MotorbikeType.defaultSetForVehicle("MOTO_OFFROAD", null)
        )
        assertEquals(
            setOf(MotorbikeType.TOURING, MotorbikeType.ROAD_SPORT),
            MotorbikeType.defaultSetForVehicle("MOTO_ROAD", "Touring")
        )
        assertEquals(
            setOf(MotorbikeType.SCOOTER_URBAN),
            MotorbikeType.defaultSetForVehicle("MOTO_ROAD", "Scooter")
        )
        assertEquals(
            setOf(MotorbikeType.ROAD_SPORT),
            MotorbikeType.defaultSetForVehicle("MOTO_ROAD", null)
        )

        // 2. Strict road-only styles for ROAD_SPORT (zero offroad/enduro options)
        val roadSportStyles = RoutePlannerEngine.stylesForMotorbikeTypes(setOf(MotorbikeType.ROAD_SPORT))
        assertTrue("Expected >= 5 styles for ROAD_SPORT, got ${roadSportStyles.size}", roadSportStyles.size >= 5)
        assertTrue(
            "Expected all ROAD_SPORT styles to be strict road only",
            roadSportStyles.all { it.isStrictRoadOnly }
        )

        // 3. Multi-select ROAD_SPORT + ADVENTURE includes both strict road and adventure styles
        val mixedStyles = RoutePlannerEngine.stylesForMotorbikeTypes(
            setOf(MotorbikeType.ROAD_SPORT, MotorbikeType.ADVENTURE)
        )
        assertTrue(mixedStyles.contains(RoutePreviewStyle.CURVY))
        assertTrue(mixedStyles.contains(RoutePreviewStyle.EXTRA_CURVY))
        assertTrue(mixedStyles.contains(RoutePreviewStyle.ADVENTURE))
        assertTrue(mixedStyles.contains(RoutePreviewStyle.GRAVEL_EXPLORER))

        // 4. All 9 new .brf profiles exist, contain # KURVE_PROFILE_V9, and strict-road profiles penalize unpaved/track/path with 10000
        val strictRoadBrfNames = listOf(
            "kurve-road-fast.brf",
            "kurve-road-touring.brf",
            "kurve-road-curvy.brf",
            "kurve-road-extra-curvy.brf",
            "kurve-road-scenic.brf",
            "kurve-road-scooter.brf"
        )
        val adventureEnduroBrfNames = listOf(
            "kurve-adventure-mix.brf",
            "kurve-gravel-explorer.brf",
            "kurve-hard-enduro.brf"
        )
        val allNewBrfNames = strictRoadBrfNames + adventureEnduroBrfNames
        for (name in allNewBrfNames) {
            val content = BrouterAssetInstaller.ALL_KURVE_BRF_PROFILES[name]
            assertNotNull("Missing profile $name in ALL_KURVE_BRF_PROFILES", content)
            assertTrue("$name missing # KURVE_PROFILE_V9", content!!.contains("# KURVE_PROFILE_V9"))
        }
        for (name in strictRoadBrfNames) {
            val content = BrouterAssetInstaller.ALL_KURVE_BRF_PROFILES.getValue(name)
            assertTrue("$name missing isunpavedsurface", content.contains("isunpavedsurface"))
            assertTrue("$name missing highway=track|path", content.contains("highway=track|path"))
            assertTrue("$name missing 10000 penalty for unpaved", content.contains("if isunpavedsurface then 10000"))
        }

        // 5. buildPerpendicularDetourWaypoint offsets +1.0 and -1.0 onto opposite sides at ~offsetFraction * airDistance
        val fromWp = RouteWaypoint(id = "from", latitude = 48.15, longitude = 17.10, name = "From")
        val toWp = RouteWaypoint(id = "to", latitude = 48.35, longitude = 17.40, name = "To")
        val airDistance = GeoUtils.distanceMeters(fromWp.latitude, fromWp.longitude, toWp.latitude, toWp.longitude)
        val midLat = (fromWp.latitude + toWp.latitude) * 0.5
        val midLon = (fromWp.longitude + toWp.longitude) * 0.5
        val offsetFraction = 0.25
        val expectedOffset = offsetFraction * airDistance

        val wpPos = RoutePlannerEngine.buildPerpendicularDetourWaypoint(
            from = fromWp,
            to = toWp,
            offsetFraction = offsetFraction,
            sideSign = 1.0,
            label = "Left Detour",
            profileCode = RoutingProfile.MOTO_TWISTY.code
        )
        val wpNeg = RoutePlannerEngine.buildPerpendicularDetourWaypoint(
            from = fromWp,
            to = toWp,
            offsetFraction = offsetFraction,
            sideSign = -1.0,
            label = "Right Detour",
            profileCode = RoutingProfile.MOTO_TWISTY.code
        )
        val posOffsetDist = GeoUtils.distanceMeters(midLat, midLon, wpPos.latitude, wpPos.longitude)
        val negOffsetDist = GeoUtils.distanceMeters(midLat, midLon, wpNeg.latitude, wpNeg.longitude)
        val oppositeSpan = GeoUtils.distanceMeters(wpPos.latitude, wpPos.longitude, wpNeg.latitude, wpNeg.longitude)
        assertTrue(wpPos.isShapingPoint && wpNeg.isShapingPoint)
        assertEquals(expectedOffset, posOffsetDist, expectedOffset * 0.08)
        assertEquals(expectedOffset, negOffsetDist, expectedOffset * 0.08)
        assertEquals(expectedOffset * 2.0, oppositeSpan, expectedOffset * 0.16)
        assertEquals(midLat, (wpPos.latitude + wpNeg.latitude) * 0.5, 1e-4)
        assertEquals(midLon, (wpPos.longitude + wpNeg.longitude) * 0.5, 1e-4)

        // 6. isNearDuplicateRoute: true for overlapping routes within 100m, false for longer curvy route offset by ~2km
        val basePoints = (0..10).map { idx ->
            RoutePoint(latitude = 48.15 + idx * 0.01, longitude = 17.10 + idx * 0.01)
        }
        val overlappingPoints = basePoints.map { pt ->
            RoutePoint(latitude = pt.latitude + 0.0004, longitude = pt.longitude) // ~44m shift
        }
        val curvyOffsetPoints = basePoints.mapIndexed { idx, pt ->
            val latOffset = if (idx == 0 || idx == basePoints.lastIndex) 0.0 else 0.02 // ~2.2 km interior offset
            RoutePoint(latitude = pt.latitude + latOffset, longitude = pt.longitude)
        }
        val baseDist = 13_300.0
        val curvyDist = 15_500.0
        val baseRoute = ComputedRoute(
            routeId = "r1",
            name = "Base",
            profileCode = RoutingProfile.MOTO_FAST.code,
            waypoints = listOf(fromWp, toWp),
            points = basePoints,
            distanceMeters = baseDist,
            durationSeconds = 600L,
            elevationGainMeters = 100.0,
            encodedPolyline = "poly_base",
            terrainBreakdown = TerrainBreakdown(roadMeters = baseDist)
        )
        val nearOverlapRoute = baseRoute.copy(
            routeId = "r2",
            name = "Near Overlap",
            points = overlappingPoints,
            encodedPolyline = "poly_near"
        )
        val distinctCurvyRoute = baseRoute.copy(
            routeId = "r3",
            name = "Curvy Offset",
            points = curvyOffsetPoints,
            distanceMeters = curvyDist,
            encodedPolyline = "poly_curvy",
            terrainBreakdown = TerrainBreakdown(roadMeters = curvyDist)
        )
        assertTrue(RoutePlannerEngine.isNearDuplicateRoute(baseRoute, nearOverlapRoute))
        assertFalse(RoutePlannerEngine.isNearDuplicateRoute(baseRoute, distinctCurvyRoute))

        // 7. TelemetryPreferences.parseSelectedMotoTypes parses multi-select JSON and filters invalid codes
        assertEquals(emptySet<String>(), TelemetryPreferences.parseSelectedMotoTypes(null))
        assertEquals(emptySet<String>(), TelemetryPreferences.parseSelectedMotoTypes("[]"))
        assertEquals(emptySet<String>(), TelemetryPreferences.parseSelectedMotoTypes("not-json"))
        assertEquals(
            setOf("ROAD_SPORT", "ADVENTURE", "TOURING"),
            TelemetryPreferences.parseSelectedMotoTypes(
                """["road_sport", "INVALID_TYPE", " adventure ", "", "TOURING", "car"]"""
            )
        )
    }

    @Test
    fun testOffRouteForwardRejoinAndCleanStitching() {
        val original = listOf(
            RoutePoint(48.1000, 17.1000),
            RoutePoint(48.1045, 17.1000), // ~500m
            RoutePoint(48.1090, 17.1000), // ~1000m
            RoutePoint(48.1135, 17.1000), // ~1500m
            RoutePoint(48.1180, 17.1000), // ~2000m
            RoutePoint(48.1225, 17.1000)  // ~2500m
        )

        val rejoinIdx = ActiveNavigationController.findForwardRejoinIndex(
            points = original,
            nearestIdx = 1,
            minAheadMeters = 800.0
        )
        assertEquals(3, rejoinIdx)
        val aheadMeters = GeoUtils.distanceMeters(
            original[1].latitude, original[1].longitude,
            original[rejoinIdx].latitude, original[rejoinIdx].longitude
        )
        assertTrue("Rejoin point must be at least 800m ahead of progress, was $aheadMeters", aheadMeters >= 800.0)

        // Near end of route clamps safely to lastIndex; empty list returns 0
        assertEquals(original.lastIndex, ActiveNavigationController.findForwardRejoinIndex(original, 4, 800.0))
        assertEquals(0, ActiveNavigationController.findForwardRejoinIndex(emptyList(), 0, 800.0))

        // Connector ending within 5m of rejoin point must not duplicate the join point
        val nearJoinConnector = listOf(
            RoutePoint(48.1100, 17.1200),
            RoutePoint(original[rejoinIdx].latitude + 0.00001, original[rejoinIdx].longitude)
        )
        val stitchedNoDup = ActiveNavigationController.stitchRouteWithOriginalTail(
            connectorPoints = nearJoinConnector,
            originalPoints = original,
            rejoinIdx = rejoinIdx
        )
        assertEquals(nearJoinConnector.size + (original.size - rejoinIdx) - 1, stitchedNoDup.size)
        assertEquals(original[4], stitchedNoDup[2])
        assertEquals(original[5], stitchedNoDup[3])

        // Connector ending >= 5m away preserves full tail
        val farJoinConnector = listOf(
            RoutePoint(48.1100, 17.1200),
            RoutePoint(48.1120, 17.1050)
        )
        val stitchedWithGap = ActiveNavigationController.stitchRouteWithOriginalTail(
            connectorPoints = farJoinConnector,
            originalPoints = original,
            rejoinIdx = rejoinIdx
        )
        assertEquals(farJoinConnector.size + (original.size - rejoinIdx), stitchedWithGap.size)
        assertEquals(original[rejoinIdx], stitchedWithGap[2])
    }

    @Test
    fun testOsmRichMetadataPhotoMergeDiskRoundTripAndOpenMeteoGeocoding() = runBlocking {
        // 1. Photo URL resolution from image HTTPS tag and wikimedia_commons File: tag
        assertEquals(
            "https://example.com/biker-cafe.jpg",
            OsmFreeSearchClient.resolvePhotoUrlFromTags("https://example.com/biker-cafe.jpg", null)
        )
        assertEquals(
            "https://commons.wikimedia.org/wiki/Special:FilePath/Bratislava_Castle.jpg?width=480",
            OsmFreeSearchClient.resolvePhotoUrlFromTags(null, "File:Bratislava Castle.jpg")
        )
        assertNull(OsmFreeSearchClient.resolvePhotoUrlFromTags("ftp://invalid.example/a.jpg", " "))

        // 2. Cross-source deduplication preserves rich metadata across duplicate POIs
        val offlinePoi = PoiResultItem(
            id = "offline_1",
            name = "Kaviareň Korzo",
            category = "Coffee / Cafe",
            address = "Hlavná 12",
            latitude = 48.1486,
            longitude = 17.1077,
            source = PoiLayerSource.OFFLINE_MAPSFORGE_POI,
            localName = "Kaviareň Korzo",
            openingHours = "Mo-Fr 08:00-20:00",
            distanceMeters = 120.0
        )
        val onlinePoi = PoiResultItem(
            id = "overpass_2",
            name = "Kaviareň Korzo",
            category = "Coffee / Cafe",
            address = "Hlavná 12, Bratislava",
            latitude = 48.1487,
            longitude = 17.1078,
            source = PoiLayerSource.OSM_FREE_SEARCH,
            localName = "Kaviareň Korzo",
            phone = "+421 2 1234 5678",
            website = "https://korzo.sk",
            photoUrl = "https://commons.wikimedia.org/wiki/Special:FilePath/Korzo_Cafe.jpg?width=480",
            rating = 4.7,
            userRatingCount = 64,
            distanceMeters = 135.0
        )
        val merged = OsmFreeSearchClient.mergeAndDeduplicatePois(listOf(offlinePoi, onlinePoi), sortByDetour = false)
        assertEquals(1, merged.size)
        val mergedPoi = merged[0]
        assertEquals("Mo-Fr 08:00-20:00", mergedPoi.openingHours)
        assertEquals("+421 2 1234 5678", mergedPoi.phone)
        assertEquals("https://korzo.sk", mergedPoi.website)
        assertEquals("https://commons.wikimedia.org/wiki/Special:FilePath/Korzo_Cafe.jpg?width=480", mergedPoi.photoUrl)
        assertEquals(4.7, mergedPoi.rating!!, 0.001)
        assertEquals(64, mergedPoi.userRatingCount)

        // 3. importPoisToCache + disk cache round-trip in temp dir preserves rich metadata
        val tempDir = Files.createTempDirectory("kurve_rich_poi_disk_roundtrip").toFile()
        try {
            val offlineHttp = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(503)
                        .message("Offline")
                        .body("".toResponseBody(null))
                        .build()
                }
                .build()
            val richPoi = mergedPoi.copy(
                englishName = "Korzo Coffee",
                cuisine = "coffee_shop",
                description = "Biker friendly espresso stop",
                wikipediaTag = "sk:Bratislava"
            )
            val writerClient = OsmFreeSearchClient(
                httpClient = offlineHttp,
                cacheDir = tempDir
            )
            val summary = writerClient.importPoisToCache(
                poisByCategory = mapOf(OsmPoiCategory.CAFE to listOf(richPoi)),
                centerLat = 48.1486,
                centerLon = 17.1077,
                radiusMeters = 8_000
            )
            assertEquals(1, summary.totalPoisCached)

            // Fresh client instance reads strictly from disk cache
            val readerClient = OsmFreeSearchClient(
                httpClient = offlineHttp,
                offlinePoiProvider = null,
                cacheDir = tempDir
            )
            readerClient.isOnlineAllowedProvider = { false }
            val loaded = readerClient.searchCategoryNoKey(
                category = OsmPoiCategory.CAFE,
                centerLat = 48.1486,
                centerLon = 17.1077,
                radiusMeters = 8_000
            ).getOrThrow()
            assertEquals(1, loaded.size)
            val restored = loaded[0]
            assertEquals("Mo-Fr 08:00-20:00", restored.openingHours)
            assertEquals("+421 2 1234 5678", restored.phone)
            assertEquals("https://korzo.sk", restored.website)
            assertEquals("https://commons.wikimedia.org/wiki/Special:FilePath/Korzo_Cafe.jpg?width=480", restored.photoUrl)
            assertEquals(4.7, restored.rating!!, 0.001)
            assertEquals(64, restored.userRatingCount)
            assertEquals("Korzo Coffee", restored.englishName)
            assertEquals("coffee_shop", restored.cuisine)
            assertEquals("Biker friendly espresso stop", restored.description)
            assertEquals("sk:Bratislava", restored.wikipediaTag)
        } finally {
            tempDir.deleteRecursively()
        }

        // 4. Open-Meteo geocoding JSON parsing
        val openMeteoJson = """
            {
              "results": [
                {
                  "id": 723846,
                  "name": "Poprad",
                  "latitude": 49.0614,
                  "longitude": 20.2979,
                  "country": "Slovakia",
                  "admin1": "Prešov Region",
                  "feature_code": "PPLA2"
                }
              ]
            }
        """.trimIndent()
        val cities = OsmFreeSearchClient.parseOpenMeteoGeocodingResponse(
            rawJson = openMeteoJson,
            nearLat = 48.1486,
            nearLon = 17.1077
        )
        assertEquals(1, cities.size)
        val city = cities[0]
        assertEquals("openmeteo_723846", city.id)
        assertEquals("Poprad", city.name)
        assertEquals("City", city.category)
        assertEquals("Prešov Region, Slovakia", city.address)
        assertEquals(49.0614, city.latitude, 0.0001)
        assertEquals(20.2979, city.longitude, 0.0001)
        assertTrue(city.canPlotOnOsmMap)
        assertTrue(city.distanceMeters!! > 200_000.0)
    }

    @Test
    fun testOfflinePoiRadiusClampingAndHomeFavoritePinCategories() {
        assertEquals(5, TelemetryPreferences.sanitizePoiOfflineDownloadRadiusKm(-10))
        assertEquals(5, TelemetryPreferences.sanitizePoiOfflineDownloadRadiusKm(4))
        assertEquals(50, TelemetryPreferences.sanitizePoiOfflineDownloadRadiusKm(50))
        assertEquals(200, TelemetryPreferences.sanitizePoiOfflineDownloadRadiusKm(200))
        assertEquals(250, TelemetryPreferences.sanitizePoiOfflineDownloadRadiusKm(300))

        assertEquals(MapPinCategory.HOME, MapPinCategory.resolve("HOME", "My Place"))
        assertEquals(MapPinCategory.HOME, MapPinCategory.resolve(null, "Domov"))
        assertEquals(MapPinCategory.FAVORITE, MapPinCategory.resolve("FAVORITE", "Pass"))
        assertEquals(MapPinCategory.FAVORITE, MapPinCategory.resolve(null, "Obľúbené"))
    }

    @Test
    fun testOfflineBorderCrossingDetectorDomesticExcursionAndCrossBorder() {
        val assetFile = File("src/main/assets/world_countries_compact.bin").takeIf { it.exists() }
            ?: File("app/src/main/assets/world_countries_compact.bin")
        assertTrue("Missing world_countries_compact.bin at ${assetFile.absolutePath}", assetFile.exists())
        val detector = BorderCrossingDetector.fromFile(assetFile)

        // 1. Domestic SK route: Bratislava -> Trnava -> Nitra
        val domesticPts = listOf(
            RoutePoint(48.1486, 17.1077),
            RoutePoint(48.3774, 17.5872),
            RoutePoint(48.3061, 18.0764)
        )
        val domestic = detector.analyzeRoute(domesticPts)
        assertFalse(domestic.crossesBorder)
        assertEquals(listOf("SK"), domestic.countriesVisited.map { it.code })
        assertFalse(domestic.endpointsInDifferentCountries)

        // 2. Domestic endpoints clipping Austria: Bratislava -> Hainburg AT -> Wolfsthal AT -> Šamorín SK
        val excursionPts = listOf(
            RoutePoint(48.1486, 17.1077),
            RoutePoint(48.1480, 16.9420),
            RoutePoint(48.1370, 17.0050),
            RoutePoint(48.0281, 17.3119)
        )
        val skWaypoints = listOf(
            RouteWaypoint("ba", 48.1486, 17.1077, "Bratislava"),
            RouteWaypoint("sam", 48.0281, 17.3119, "Šamorín")
        )
        val excursion = detector.analyzeRoute(excursionPts, skWaypoints)
        assertTrue(excursion.crossesBorder)
        assertFalse(excursion.endpointsInDifferentCountries)
        val visitedCodes = excursion.countriesVisited.map { it.code }
        assertTrue("Expected SK in visited codes: $visitedCodes", "SK" in visitedCodes)
        assertTrue("Expected AT in visited codes: $visitedCodes", "AT" in visitedCodes)
        assertTrue(excursion.formattedCountryChain().contains("AT"))

        val zones: List<NogoZone> = excursion.foreignExcursionCenters(setOf("SK"), excursionPts, skWaypoints)
        assertTrue("Expected >= 1 NogoZone in Austria", zones.isNotEmpty())
        for (zone in zones) {
            assertEquals("AT", detector.detectCountry(zone.latitude, zone.longitude)?.code)
            for (wp in skWaypoints) {
                val dist = GeoUtils.distanceMeters(zone.latitude, zone.longitude, wp.latitude, wp.longitude)
                assertTrue(
                    "NogoZone edge must stay >= 500m from SK waypoint ${wp.name}, clearance=${dist - zone.radiusMeters}",
                    dist - zone.radiusMeters >= 500.0 - 1e-6
                )
            }
        }

        // 3. Cross-country EU route: Bratislava SK -> Vienna AT
        val euCross = detector.analyzeRoute(
            listOf(
                RoutePoint(48.1486, 17.1077),
                RoutePoint(48.2082, 16.3738)
            )
        )
        assertTrue(euCross.crossesBorder)
        assertTrue(euCross.endpointsInDifferentCountries)
        assertEquals("SK", euCross.originCountry?.code)
        assertEquals("AT", euCross.destinationCountry?.code)

        // 4. Cross-country SE Asia route: Mae Hong Son TH -> Loikaw MM
        val seaCross = detector.analyzeRoute(
            listOf(
                RoutePoint(19.3020, 97.9654),
                RoutePoint(19.6742, 97.2094)
            )
        )
        assertTrue(seaCross.crossesBorder)
        assertEquals("TH", seaCross.originCountry?.code)
        assertEquals("MM", seaCross.destinationCountry?.code)
    }

    @Test
    fun testBrouterProfilesContainV5MarkerAndAvoidBorders() {
        assertTrue(BrouterAssetInstaller.KURVE_TWISTY_BRF.contains("# KURVE_PROFILE_V9"))
        assertTrue(BrouterAssetInstaller.KURVE_TWISTY_BRF.contains("avoid_borders"))
        assertTrue(BrouterAssetInstaller.ALL_KURVE_BRF_PROFILES.isNotEmpty())
        for ((name, content) in BrouterAssetInstaller.ALL_KURVE_BRF_PROFILES) {
            assertTrue("$name missing # KURVE_PROFILE_V9", content.contains("# KURVE_PROFILE_V9"))
            assertTrue("$name missing avoid_borders", content.contains("avoid_borders"))
        }
    }

    @Test
    fun testOutdoorTouringMapConfigAndOpenMapTilesPoiResolution() {
        assertEquals(MapStyleBuilder.SOURCE_OUTDOOR_TOURING, MapStyleBuilder.ONLINE_MAP_SOURCES.first().id)
        assertTrue(MapStyleBuilder.TERRARIUM_DEM_TILE_URL.contains("terrarium", ignoreCase = true))

        assertEquals(MapPinCategory.FUEL, MapMarkerIcons.resolveFromOpenMapTiles("amenity", "fuel", "OMV"))
        assertEquals("Fuel station", MapMarkerIcons.formatOpenMapTilesSubtitle("amenity", "fuel", null))

        assertEquals(MapPinCategory.SIGHTS, MapMarkerIcons.resolveFromOpenMapTiles("amenity", "place_of_worship", "Cathedral"))
        assertEquals("Place of worship", MapMarkerIcons.formatOpenMapTilesSubtitle("amenity", "place_of_worship", null))

        assertEquals(MapPinCategory.SIGHTS, MapMarkerIcons.resolveFromOpenMapTiles("historic", "monument", "Bradlo"))
        assertEquals("Monument", MapMarkerIcons.formatOpenMapTilesSubtitle("historic", "monument", null))

        assertEquals(MapPinCategory.SIGHTS, MapMarkerIcons.resolveFromOpenMapTiles("amenity", "temple", "Wat Phra"))
        assertEquals("Temple", MapMarkerIcons.formatOpenMapTilesSubtitle("amenity", "temple", null))

        assertEquals(MapPinCategory.SIGHTS, MapMarkerIcons.resolveFromOpenMapTiles("natural", "waterfall", "Skok"))
        assertEquals("Waterfall", MapMarkerIcons.formatOpenMapTilesSubtitle("natural", "waterfall", null))

        assertEquals(MapPinCategory.VIEWPOINT, MapMarkerIcons.resolveFromOpenMapTiles("mountain_peak", "peak", "Gerlachovsky stit"))
        val peakSubtitle = MapMarkerIcons.formatOpenMapTilesSubtitle("mountain_peak", "peak", 2565.0)
        assertTrue("Expected 2565 m in peak subtitle, was '$peakSubtitle'", peakSubtitle.contains("2565 m"))

        assertEquals(MapPinCategory.CAFE, MapMarkerIcons.resolveFromOpenMapTiles("amenity", "cafe", "Biker Espresso"))
        assertEquals("Cafe", MapMarkerIcons.formatOpenMapTilesSubtitle("amenity", "cafe", null))

        assertEquals(MapPinCategory.MOTO_SHOP, MapMarkerIcons.resolveFromOpenMapTiles("shop", "motorcycle", "Moto Garage"))
        assertEquals("Motorcycle shop", MapMarkerIcons.formatOpenMapTilesSubtitle("shop", "motorcycle", null))
    }

    @Test
    fun testOsmPoiCategorySightsFiltersAndMatches() {
        val filters = OsmPoiCategory.SIGHTS.overpassTagFilters()
        assertTrue(filters.any { it.contains("tourism") && it.contains("attraction") })
        assertTrue(filters.any { it.contains("historic") && it.contains("monument") })
        assertTrue(filters.any { it.contains("amenity") && it.contains("place_of_worship") })
        assertTrue(filters.any { it.contains("natural") && it.contains("waterfall") })

        assertTrue(OsmPoiCategory.SIGHTS.matchesOverpassTags(JsonObject(mapOf("historic" to JsonPrimitive("monument")))))
        assertTrue(OsmPoiCategory.SIGHTS.matchesOverpassTags(JsonObject(mapOf("amenity" to JsonPrimitive("place_of_worship")))))
        assertTrue(OsmPoiCategory.SIGHTS.matchesOverpassTags(JsonObject(mapOf("tourism" to JsonPrimitive("attraction")))))
        assertTrue(OsmPoiCategory.SIGHTS.matchesOverpassTags(JsonObject(mapOf("natural" to JsonPrimitive("waterfall")))))
        assertFalse(OsmPoiCategory.SIGHTS.matchesOverpassTags(JsonObject(mapOf("amenity" to JsonPrimitive("fuel")))))
    }

    @Test
    fun testRoundtripPlannerEngineHelpersScenicScoringAndBorderFiltering() {
        assertEquals(20, RoundtripPlannerEngine.clampTargetDistanceKm(5))
        assertEquals(180, RoundtripPlannerEngine.clampTargetDistanceKm(180))
        assertEquals(600, RoundtripPlannerEngine.clampTargetDistanceKm(900))

        val distances = listOf(20, 60, 120, 240, 400, 600)
        val radii = distances.map { RoundtripPlannerEngine.computeTargetLoopRadiusKm(it) }
        for (i in 0 until radii.size - 1) {
            assertTrue(
                "Loop radius must increase monotonically from ${distances[i]} km to ${distances[i + 1]} km",
                radii[i] < radii[i + 1]
            )
        }

        val genericPoi = PoiResultItem(
            id = "generic_1",
            name = "Highway Stop",
            category = "Shop",
            address = "Main Rd",
            latitude = 48.20,
            longitude = 17.20,
            source = PoiLayerSource.OSM_FREE_SEARCH
        )
        val viewpointPoi = genericPoi.copy(id = "vp_1", name = "Devinska Vyhliadka", category = "Viewpoint")
        val monumentPoi = genericPoi.copy(id = "mon_1", name = "Mohyla Bradlo", category = "Monument")
        val templePoi = genericPoi.copy(id = "tmp_1", name = "Wooden Temple", category = "Temple / Shrine")
        val waterfallPoi = genericPoi.copy(id = "wf_1", name = "Vodopad Skok", category = "Waterfall")

        val genericScore = RoundtripPlannerEngine.scoreScenicPoi(genericPoi)
        assertTrue(RoundtripPlannerEngine.scoreScenicPoi(viewpointPoi) > genericScore)
        assertTrue(RoundtripPlannerEngine.scoreScenicPoi(monumentPoi) > genericScore)
        assertTrue(RoundtripPlannerEngine.scoreScenicPoi(templePoi) > genericScore)
        assertTrue(RoundtripPlannerEngine.scoreScenicPoi(waterfallPoi) > genericScore)

        val assetFile = File("src/main/assets/world_countries_compact.bin").takeIf { it.exists() }
            ?: File("app/src/main/assets/world_countries_compact.bin")
        assertTrue("Missing world_countries_compact.bin at ${assetFile.absolutePath}", assetFile.exists())
        val detector = BorderCrossingDetector.fromFile(assetFile)

        val startLat = 48.1486
        val startLon = 17.1077
        val targetKm = 120
        val bearingDeg = 0.0

        // Sector anchors for 120 km loop North of Bratislava:
        // Stop 1 (West sector) lies near the AT border; Stops 2 & 3 (North/East sectors) lie inside SK.
        val foreignAtPoi = PoiResultItem(
            id = "at_foreign_viewpoint",
            name = "Marchfeld Schloss Viewpoint",
            category = "Viewpoint",
            address = "Lower Austria",
            latitude = 48.2200,
            longitude = 16.8500,
            source = PoiLayerSource.OSM_FREE_SEARCH,
            rating = 5.0,
            userRatingCount = 500
        )
        val domesticNorthPoi = PoiResultItem(
            id = "sk_north_castle",
            name = "Plavecky Hrad",
            category = "Castle / Ruins",
            address = "Malacky",
            latitude = 48.3800,
            longitude = 17.1200,
            source = PoiLayerSource.OSM_FREE_SEARCH
        )
        val domesticEastPoi = PoiResultItem(
            id = "sk_east_monument",
            name = "Pezinska Baba Lookout",
            category = "Viewpoint",
            address = "Pezinok",
            latitude = 48.2800,
            longitude = 17.3100,
            source = PoiLayerSource.OSM_FREE_SEARCH
        )
        assertEquals("AT", detector.detectCountry(foreignAtPoi.latitude, foreignAtPoi.longitude)?.code)
        assertEquals("SK", detector.detectCountry(domesticNorthPoi.latitude, domesticNorthPoi.longitude)?.code)
        assertEquals("SK", detector.detectCountry(domesticEastPoi.latitude, domesticEastPoi.longitude)?.code)

        val candidates = listOf(foreignAtPoi, domesticNorthPoi, domesticEastPoi)

        // Without border filtering, all 3 sector POIs including the Austrian one are selected
        val (unfilteredWps, unfilteredStops) = RoundtripPlannerEngine.selectScenicLoopStops(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = targetKm,
            directionBearingDeg = bearingDeg,
            candidates = candidates
        )
        assertEquals(startLat, unfilteredWps.first().latitude, 1e-6)
        assertEquals(startLon, unfilteredWps.first().longitude, 1e-6)
        assertEquals(startLat, unfilteredWps.last().latitude, 1e-6)
        assertEquals(startLon, unfilteredWps.last().longitude, 1e-6)
        assertTrue(unfilteredStops.any { it.id == foreignAtPoi.id })
        assertTrue(unfilteredStops.any { it.id == domesticNorthPoi.id })
        assertTrue(unfilteredStops.any { it.id == domesticEastPoi.id })

        // With SK domestic-only border filtering, foreign AT POI is excluded while SK sector POIs remain
        val (skWps, skStops) = RoundtripPlannerEngine.selectScenicLoopStops(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = targetKm,
            directionBearingDeg = bearingDeg,
            candidates = candidates,
            borderDetector = detector,
            allowedCountryCodes = setOf("SK")
        )
        assertEquals(startLat, skWps.first().latitude, 1e-6)
        assertEquals(startLon, skWps.first().longitude, 1e-6)
        assertEquals(startLat, skWps.last().latitude, 1e-6)
        assertEquals(startLon, skWps.last().longitude, 1e-6)
        assertFalse("Foreign AT POI must be excluded when allowedCountryCodes = SK", skStops.any { it.id == foreignAtPoi.id })
        assertTrue(skStops.any { it.id == domesticNorthPoi.id })
        assertTrue(skStops.any { it.id == domesticEastPoi.id })
        assertTrue(skStops.all { detector.detectCountry(it.latitude, it.longitude)?.code == "SK" })

        // Empty candidates still produces valid closed geometric loop waypoints
        val (emptyWps, emptyStops) = RoundtripPlannerEngine.selectScenicLoopStops(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = targetKm,
            directionBearingDeg = 90.0,
            candidates = emptyList()
        )
        assertTrue(emptyStops.isEmpty())
        assertEquals(5, emptyWps.size)
        assertEquals(startLat, emptyWps.first().latitude, 1e-6)
        assertEquals(startLon, emptyWps.first().longitude, 1e-6)
        assertEquals(startLat, emptyWps.last().latitude, 1e-6)
        assertEquals(startLon, emptyWps.last().longitude, 1e-6)
        val shapingStops = emptyWps.subList(1, emptyWps.lastIndex)
        assertTrue(shapingStops.all { it.isShapingPoint })
        assertTrue(shapingStops.all { it.latitude.isFinite() && it.longitude.isFinite() })
        assertTrue(shapingStops.all { GeoUtils.distanceMeters(startLat, startLon, it.latitude, it.longitude) > 1000.0 })
    }

    @Test
    fun testAppLangMultiLanguageSupport() {
        assertEquals(listOf(AppLang.EN, AppLang.SK, AppLang.TH), AppLang.entries)
        assertEquals("en-US", AppLang.EN.ttsLocaleTag)
        assertEquals("sk-SK", AppLang.SK.ttsLocaleTag)
        assertEquals("th-TH", AppLang.TH.ttsLocaleTag)
        assertEquals("Thai (ภาษาไทย)", AppLang.TH.llmLanguageDirectiveName)

        assertEquals(AppLang.SK, AppLang.EN.next())
        assertEquals(AppLang.TH, AppLang.SK.next())
        assertEquals(AppLang.EN, AppLang.TH.next())

        assertEquals(AppLang.TH, AppLang.fromCode("th"))
        assertEquals(AppLang.TH, AppLang.fromCode(" TH "))
        assertEquals(AppLang.SK, AppLang.fromCode("sk"))
        assertEquals(AppLang.EN, AppLang.fromCode(null))
        assertEquals(AppLang.EN, AppLang.fromCode("unknown"))

        assertEquals(AppLang.TH, AppLang.defaultForSystemLocale(Locale.forLanguageTag("th-TH")))
        assertEquals(AppLang.SK, AppLang.defaultForSystemLocale(Locale.forLanguageTag("sk-SK")))
        assertEquals(AppLang.EN, AppLang.defaultForSystemLocale(Locale.US))
        assertEquals(AppLang.EN, AppLang.defaultForSystemLocale(Locale.GERMAN))

        assertEquals("Ride", AppLang.EN.pick("Ride", "Jazda", "ขี่รถ"))
        assertEquals("Jazda", AppLang.SK.pick("Ride", "Jazda", "ขี่รถ"))
        assertEquals("ขี่รถ", AppLang.TH.pick("Ride", "Jazda", "ขี่รถ"))
    }

    @Test
    fun testBuildAiServiceManualPromptDynamicLanguageDirectives() {
        val manager = ImportExportManager(
            GuidedImportTest.FakeContext(),
            MotoGeekRepository(GuidedImportTest.FakeMotoGeekDao())
        )

        val promptEn = manager.buildAiServiceManualPrompt(
            make = "Honda",
            model = "CB650R",
            year = 2023,
            engineDisplacementCc = 649,
            type = "Naked",
            langCode = "en"
        )
        assertTrue(promptEn.contains("clear English"))
        assertTrue(promptEn.contains("keeping all JSON keys and category names in English"))
        assertTrue(promptEn.contains("\"maintenanceSchedule\""))

        val promptSk = manager.buildAiServiceManualPrompt(
            make = "Honda",
            model = "CB650R",
            year = 2023,
            engineDisplacementCc = 649,
            type = "Naked",
            langCode = "sk"
        )
        assertTrue(promptSk.contains("Slovak (Slovenčina)"))
        assertTrue(promptSk.contains("keeping all JSON keys, vehicleProfile codes, and category names strictly in English"))
        assertTrue(promptSk.contains("confirmation question and safety warning below in Slovak (Slovenčina)"))

        val promptTh = manager.buildAiServiceManualPrompt(
            make = "Honda",
            model = "CB650R",
            year = 2023,
            engineDisplacementCc = 649,
            type = "Naked",
            langCode = "th"
        )
        assertTrue(promptTh.contains("Thai (ภาษาไทย)"))
        assertTrue(promptTh.contains("keeping all JSON keys, vehicleProfile codes, and category names strictly in English"))
        assertTrue(promptTh.contains("confirmation question and safety warning below in Thai (ภาษาไทย)"))
        assertTrue(promptTh.contains("\"technicalSpecs\""))
        assertTrue(promptTh.contains("\"maintenanceSchedule\""))
        assertEquals(manager.buildLanguageDirective("th"), manager.buildLanguageDirective("TH"))
    }

    @Test
    fun testTightenedEnduroClassificationAndPerNodeAlignment() {
        // 1. Paved roads with bad smoothness or mtb:scale never become ENDURO or UNPAVED
        assertEquals(
            RouteTerrainType.ROAD,
            RouteTerrainClassifier.classifyOsmWayTags("highway=primary surface=asphalt smoothness=very_bad")
        )
        assertEquals(
            RouteTerrainType.PAVED,
            RouteTerrainClassifier.classifyOsmWayTags("highway=secondary surface=asphalt")
        )
        assertEquals(
            RouteTerrainType.PAVED,
            RouteTerrainClassifier.classifyOsmWayTags("highway=tertiary surface=asphalt mtb:scale=1")
        )

        // 2. Dirt/gravel tracks are UNPAVED, not ENDURO
        assertEquals(
            RouteTerrainType.UNPAVED,
            RouteTerrainClassifier.classifyOsmWayTags("highway=track surface=dirt")
        )

        // 3. Truly difficult offroad / singletrack / 4wd_only -> ENDURO
        assertEquals(
            RouteTerrainType.ENDURO,
            RouteTerrainClassifier.classifyOsmWayTags("highway=track surface=mud")
        )
        assertEquals(
            RouteTerrainType.ENDURO,
            RouteTerrainClassifier.classifyOsmWayTags("highway=track tracktype=grade4")
        )
        assertEquals(
            RouteTerrainType.ENDURO,
            RouteTerrainClassifier.classifyOsmWayTags("highway=path surface=dirt")
        )
        assertEquals(
            RouteTerrainType.ENDURO,
            RouteTerrainClassifier.classifyOsmWayTags("highway=unclassified 4wd_only=yes")
        )

        // 4. classifyFromNodeWayKeyValues gives identical terrain percentages on the same paved road regardless of RoutingProfile
        val pavedPts = listOf(
            RoutePoint(48.1000, 17.1000),
            RoutePoint(48.1100, 17.1000),
            RoutePoint(48.1200, 17.1000),
            RoutePoint(48.1300, 17.1000)
        )
        val nodeTags = listOf(
            null,
            "highway=primary surface=asphalt smoothness=very_bad",
            "highway=secondary surface=asphalt",
            "highway=secondary surface=asphalt"
        )
        val (_, fastBreakdown) = RouteTerrainClassifier.classifyFromNodeWayKeyValues(
            pavedPts, nodeTags, RoutingProfile.MOTO_FAST
        )
        val (_, enduroBreakdown) = RouteTerrainClassifier.classifyFromNodeWayKeyValues(
            pavedPts, nodeTags, RoutingProfile.OFFROAD_ENDURO
        )
        assertEquals(fastBreakdown.percent(RouteTerrainType.ROAD), enduroBreakdown.percent(RouteTerrainType.ROAD))
        assertEquals(fastBreakdown.percent(RouteTerrainType.PAVED), enduroBreakdown.percent(RouteTerrainType.PAVED))
        assertEquals(0, fastBreakdown.percent(RouteTerrainType.UNPAVED))
        assertEquals(0, fastBreakdown.percent(RouteTerrainType.ENDURO))
        assertEquals(0, enduroBreakdown.percent(RouteTerrainType.UNPAVED))
        assertEquals(0, enduroBreakdown.percent(RouteTerrainType.ENDURO))

        // 5. classifyFromBrouterMessages: long paved run whose start coord is pts[1] + tiny 20m path segment
        // must NOT turn the ~46% tail into ENDURO
        val longPts = listOf(
            RoutePoint(48.1000, 17.1000), // 0
            RoutePoint(48.1100, 17.1000), // 1 (~1112m)
            RoutePoint(48.1500, 17.1000), // 2 (~5560m)
            RoutePoint(48.1900, 17.1000), // 3 (~10008m)
            RoutePoint(48.19018, 17.1000) // 4 (~10028m, +20m)
        )
        fun msg(pt: RoutePoint, linkDistMeters: Int, wayKv: String): String = listOf(
            (pt.longitude * 1_000_000).toLong().toString(),
            (pt.latitude * 1_000_000).toLong().toString(),
            "200",
            linkDistMeters.toString(),
            "40",
            "80",
            "10",
            "0",
            "0",
            wayKv,
            "",
            "",
            ""
        ).joinToString("\t")

        val messages = listOf(
            msg(longPts[1], 10008, "highway=secondary surface=asphalt"),
            msg(longPts[3], 20, "highway=path surface=dirt")
        )
        val (_, msgBreakdown) = RouteTerrainClassifier.classifyFromBrouterMessages(
            longPts, messages, RoutingProfile.MOTO_TWISTY
        )
        assertTrue("Expected >= 95% paved, got ${msgBreakdown.percent(RouteTerrainType.PAVED)}%", msgBreakdown.percent(RouteTerrainType.PAVED) >= 95)
        assertTrue("Expected <= 5% enduro, got ${msgBreakdown.percent(RouteTerrainType.ENDURO)}%", msgBreakdown.percent(RouteTerrainType.ENDURO) <= 5)

        // 6. OSRM step with "trail" in street name on paved road is no longer misclassified as ENDURO
        assertEquals(
            RouteTerrainType.PAVED,
            CarRoutingEngine.classifyOsrmStepTerrain(
                intersectionClasses = emptySet(),
                roadRef = "",
                roadName = "Scenic Trail Blvd",
                speedKmh = 50.0,
                profile = RoutingProfile.MOTO_TWISTY
            )
        )
    }

    @Test
    fun testLocalizedPoiSearchQueriesNeverLeakUiLanguage() = runBlocking {
        // 1. Category inference recognizes Slovak, English, and Thai POI terms
        assertEquals(OsmPoiCategory.VIEWPOINT, OsmFreeSearchClient.inferCategoryFromQuery("vyhliadka"))
        assertEquals(OsmPoiCategory.VIEWPOINT, OsmFreeSearchClient.inferCategoryFromQuery("มุมมอง"))
        assertEquals(OsmPoiCategory.VIEWPOINT, OsmFreeSearchClient.inferCategoryFromQuery("จุดชมวิว"))
        assertEquals(OsmPoiCategory.CAFE, OsmFreeSearchClient.inferCategoryFromQuery("กาแฟ"))
        assertEquals(OsmPoiCategory.CAFE, OsmFreeSearchClient.inferCategoryFromQuery("คาเฟ่"))
        assertEquals(OsmPoiCategory.FUEL, OsmFreeSearchClient.inferCategoryFromQuery("ปั๊ม"))
        assertEquals(OsmPoiCategory.FUEL, OsmFreeSearchClient.inferCategoryFromQuery("น้ำมัน"))
        assertEquals(OsmPoiCategory.RESTAURANT, OsmFreeSearchClient.inferCategoryFromQuery("ร้านอาหาร"))
        assertEquals(OsmPoiCategory.RESTAURANT, OsmFreeSearchClient.inferCategoryFromQuery("อาหาร"))
        assertEquals(OsmPoiCategory.HOTEL, OsmFreeSearchClient.inferCategoryFromQuery("โรงแรม"))
        assertEquals(OsmPoiCategory.HOTEL, OsmFreeSearchClient.inferCategoryFromQuery("ที่พัก"))
        assertEquals(OsmPoiCategory.SIGHTS, OsmFreeSearchClient.inferCategoryFromQuery("วัด"))
        assertEquals(OsmPoiCategory.SIGHTS, OsmFreeSearchClient.inferCategoryFromQuery("น้ำตก"))
        assertEquals(OsmPoiCategory.SIGHTS, OsmFreeSearchClient.inferCategoryFromQuery("อนุสาวรีย์"))
        assertEquals(OsmPoiCategory.SIGHTS, OsmFreeSearchClient.inferCategoryFromQuery("สถานที่ท่องเที่ยว"))
        assertEquals(OsmPoiCategory.MOTO_SHOP, OsmFreeSearchClient.inferCategoryFromQuery("ซ่อมมอเตอร์ไซค์"))
        assertEquals(OsmPoiCategory.PARKING, OsmFreeSearchClient.inferCategoryFromQuery("ที่จอดรถ"))
        assertEquals(OsmPoiCategory.HOSPITAL, OsmFreeSearchClient.inferCategoryFromQuery("โรงพยาบาล"))
        assertEquals(OsmPoiCategory.HOSPITAL, OsmFreeSearchClient.inferCategoryFromQuery("คลินิก"))

        // 2. Query resolution always produces English + target country local keyword (never Slovak UI word in Thailand)
        val thFromSk = OsmFreeSearchClient.resolveSearchQueriesForLocation("vyhliadka", OsmPoiCategory.VIEWPOINT, "TH")
        assertEquals(listOf("viewpoint", "จุดชมวิว"), thFromSk)
        assertFalse(thFromSk.contains("vyhliadka"))

        assertEquals(
            listOf("viewpoint", "จุดชมวิว"),
            OsmFreeSearchClient.resolveSearchQueriesForLocation("มุมมอง", OsmPoiCategory.VIEWPOINT, "TH")
        )
        assertEquals(
            listOf("viewpoint", "vyhliadka"),
            OsmFreeSearchClient.resolveSearchQueriesForLocation("vyhliadka", OsmPoiCategory.VIEWPOINT, "SK")
        )
        assertEquals(
            listOf("Chiang Mai"),
            OsmFreeSearchClient.resolveSearchQueriesForLocation("Chiang Mai", null, "TH")
        )

        // 3. Verify live searchPlaces("vyhliadka", Chiang Mai) never sends "vyhliadka" or Slovak Accept-Language
        val capturedUrls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val capturedAcceptLangs = java.util.Collections.synchronizedList(mutableListOf<String>())
        val mockHttp = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val urlStr = req.url.toString()
                capturedUrls.add(urlStr)
                req.header("Accept-Language")?.let { capturedAcceptLangs.add(it) }
                val bodyJson = when {
                    urlStr.contains("overpass") || urlStr.contains("interpreter") -> """{"elements":[]}"""
                    urlStr.contains("photon.komoot.io") -> """{"features":[]}"""
                    else -> """[]"""
                }
                okhttp3.Response.Builder()
                    .request(req)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        okhttp3.ResponseBody.create(
                            null,
                            bodyJson
                        )
                    )
                    .build()
            }
            .build()

        val client = OsmFreeSearchClient(httpClient = mockHttp)
        client.countryCodeResolver = { _, _ -> "TH" }
        client.searchPlaces(
            query = "vyhliadka",
            nearLat = 18.7883,
            nearLon = 98.9853,
            limit = 10,
            radiusMeters = 10_000
        )

        assertTrue(capturedUrls.isNotEmpty())
        assertTrue(
            "Expected no request to contain Slovak 'vyhliadka', got: $capturedUrls",
            capturedUrls.none { java.net.URLDecoder.decode(it, "UTF-8").contains("vyhliadka", ignoreCase = true) }
        )
        assertTrue(
            "Expected bounded Nominatim with Thai keyword จุดชมวิว, got: $capturedUrls",
            capturedUrls.any {
                it.contains("nominatim.openstreetmap.org") &&
                    it.contains("bounded=1") &&
                    java.net.URLDecoder.decode(it, "UTF-8").contains("จุดชมวิว")
            }
        )
        assertTrue(
            "Expected NO unbounded worldwide Nominatim for pure category search with location bias, got: $capturedUrls",
            capturedUrls.none { it.contains("nominatim.openstreetmap.org/search") && !it.contains("bounded=1") }
        )
        assertTrue(
            "Expected Photon/Nominatim Accept-Language to use English/Thai, got: $capturedAcceptLangs",
            capturedAcceptLangs.isNotEmpty() && capturedAcceptLangs.all { it.startsWith("en") && !it.contains("sk") }
        )
    }

    @Test
    fun testLoopOverlapRejectionAndDistinctCircularLoopAnalysis() {
        // 1. Out-and-back ~60 km route: identical outbound and return path -> >80% overlap, triggers reroute
        val outboundOutBack = (0..30).map { step ->
            RoutePoint(48.0 + step * 0.009, 17.0) // ~1 km per step -> ~30 km north
        }
        val outAndBack = outboundOutBack + outboundOutBack.dropLast(1).reversed()
        val outBackSplit = LoopOverlapAnalyzer.findOutboundSplitIndex(outAndBack)
        assertEquals(30, outBackSplit)

        val outBackOverlap = LoopOverlapAnalyzer.computeOutboundReturnOverlapPercent(
            points = outAndBack,
            splitIndex = outBackSplit
        )
        assertTrue("Expected out-and-back overlap > 80%, was $outBackOverlap", outBackOverlap > 80.0)
        assertTrue(LoopOverlapAnalyzer.exceedsOverlapLimit(outBackOverlap))

        val protectedWps = listOf(
            RouteWaypoint("s", 48.0, 17.0, "Start"),
            RouteWaypoint("d", outAndBack[outBackSplit].latitude, outAndBack[outBackSplit].longitude, "Dest")
        )
        val nogos = LoopOverlapAnalyzer.buildOutboundMidpointNogos(outAndBack, outBackSplit, protectedWps)
        assertTrue("Expected midpoint nogos to force alternate return roads", nogos.isNotEmpty())
        for (zone in nogos) {
            for (wp in protectedWps) {
                val dist = GeoUtils.distanceMeters(zone.latitude, zone.longitude, wp.latitude, wp.longitude)
                assertTrue("NogoZone must not swallow protected waypoint", dist - zone.radiusMeters >= 500.0)
            }
        }
        val returnVias = LoopOverlapAnalyzer.buildPerpendicularReturnViaPoints(
            startLat = 48.0,
            startLon = 17.0,
            destLat = outAndBack[outBackSplit].latitude,
            destLon = outAndBack[outBackSplit].longitude,
            offsetRatio = 0.35,
            sideSign = 1.0
        )
        assertEquals(2, returnVias.size)

        // 2. Distinct circular loop sharing only first 4 km and last 4 km (< 5 km exclusion) -> <10% overlap
        val sharedStem = (0..4).map { step -> RoutePoint(48.0 + step * 0.009, 17.0) } // 0..4 km north
        val eastOutbound = (1..25).map { step ->
            val lat = 48.036 + step * 0.009
            val lon = 17.0 + kotlin.math.sin((step / 25.0) * Math.PI) * 0.14
            RoutePoint(lat, lon)
        }
        val westReturn = (24 downTo 1).map { step ->
            val lat = 48.036 + step * 0.009
            val lon = 17.0 - kotlin.math.sin((step / 25.0) * Math.PI) * 0.14
            RoutePoint(lat, lon)
        }
        val circularLoop = sharedStem + eastOutbound + westReturn + sharedStem.reversed()
        val loopSplit = LoopOverlapAnalyzer.findOutboundSplitIndex(circularLoop)
        val loopOverlap = LoopOverlapAnalyzer.computeOutboundReturnOverlapPercent(
            points = circularLoop,
            splitIndex = loopSplit
        )
        assertTrue("Expected distinct circular loop overlap < 10%, was $loopOverlap", loopOverlap < 10.0)
        assertFalse(LoopOverlapAnalyzer.exceedsOverlapLimit(loopOverlap))
    }

    @Test
    fun testFatigueStopRuleFastHighwayVsSlowMountainRoadAndLunchBoost() {
        val degPerKmLat = 1.0 / 111.195

        // 1. Fast 220 km highway (~145 min, ~91 km/h): 100-km distance rule fires before 90 min
        val highwayPts = (0..220).map { km -> RoutePoint(48.0 + km * degPerKmLat, 17.0) }
        val highwaySegs = listOf(RouteTerrainSegment(0, 220, RouteTerrainType.ROAD, 220_000.0))
        val highwayPois = listOf(
            PoiResultItem(
                id = "vp_hw",
                name = "Danube Panorama Viewpoint",
                category = "Viewpoint",
                address = "Km 102",
                latitude = 48.0 + 102.0 * degPerKmLat,
                longitude = 17.0 + 0.015, // ~1.1 km east detour (<= 3 km)
                source = PoiLayerSource.OSM_FREE_SEARCH
            ),
            PoiResultItem(
                id = "cafe_hw",
                name = "Espresso Pitstop",
                category = "Cafe",
                address = "Km 101",
                latitude = 48.0 + 101.0 * degPerKmLat,
                longitude = 17.0 + 0.015,
                source = PoiLayerSource.OSM_FREE_SEARCH
            ),
            PoiResultItem(
                id = "far_vp_hw",
                name = "Too Far Lookout",
                category = "Viewpoint",
                address = "Off route",
                latitude = 48.0 + 100.0 * degPerKmLat,
                longitude = 17.0 + 0.08, // ~6 km detour (> 3 km limit)
                source = PoiLayerSource.OSM_FREE_SEARCH
            )
        )
        val (hwStops, hwLegs) = FatigueStopInjectionService.injectFatigueAndHighlightStops(
            points = highwayPts,
            totalRidingDurationMin = 145,
            terrainSegments = highwaySegs,
            candidatePois = highwayPois,
            departureHour24 = 8
        )
        val hwPlanned = hwStops.filter { it.isPlannedStop }
        assertEquals("Expected 1 planned stop on 220 km highway (200 km skipped within 25 km of finish)", 1, hwPlanned.size)
        val firstHw = hwPlanned.first()
        assertEquals("Danube Panorama Viewpoint", firstHw.name)
        assertEquals(RouteStopCategory.VIEWPOINT, firstHw.category)
        assertEquals(RouteStopTriggerType.FATIGUE_RULE, firstHw.triggerType)
        assertTrue("Expected ~100 km trigger, was ${firstHw.distanceFromStartKm}", firstHw.distanceFromStartKm in 95.0..108.0)
        assertTrue("Expected < 90 min ETA at 100 km on highway, was ${firstHw.etaMin}", firstHw.etaMin < 90)
        assertTrue("Expected '100 km' in reason, was '${firstHw.reason}'", firstHw.reason.contains("100 km"))
        assertEquals(15, firstHw.suggestedBreakMin)
        assertEquals(2, hwLegs.size)
        assertEquals(145, hwLegs.sumOf { it.ridingDurationMin })

        // 2. Slow 130 km mountain road (~210 min, ~37 km/h) crossing noon: 90-min time rule fires first (~55 km) + lunch boost
        val mountainPts = (0..130).map { km -> RoutePoint(48.0 + km * degPerKmLat, 18.0) }
        val mountainSegs = listOf(RouteTerrainSegment(0, 130, RouteTerrainType.PAVED, 130_000.0))
        val mountainPois = listOf(
            PoiResultItem(
                id = "vp_mtn",
                name = "Alpine Ridge Lookout",
                category = "Viewpoint",
                address = "Km 56",
                latitude = 48.0 + 56.0 * degPerKmLat,
                longitude = 18.0 + 0.012,
                source = PoiLayerSource.OSM_FREE_SEARCH
            ),
            PoiResultItem(
                id = "food_mtn",
                name = "Koliba Horsky Chata",
                category = "Restaurant",
                address = "Km 57",
                latitude = 48.0 + 57.0 * degPerKmLat,
                longitude = 18.0 + 0.012,
                source = PoiLayerSource.OSM_FREE_SEARCH,
                cuisine = "regional"
            ),
            PoiResultItem(
                id = "temple_passby",
                name = "Forest Wooden Shrine",
                category = "Temple / Shrine",
                address = "Km 85",
                latitude = 48.0 + 85.0 * degPerKmLat,
                longitude = 18.0 + 0.005, // ~370 m pass-by
                source = PoiLayerSource.OSM_FREE_SEARCH
            )
        )
        val (mtnStops, mtnLegs) = FatigueStopInjectionService.injectFatigueAndHighlightStops(
            points = mountainPts,
            totalRidingDurationMin = 210,
            terrainSegments = mountainSegs,
            candidatePois = mountainPois,
            departureHour24 = 11 // 11:00 departure -> 90 min = 12:30 (midday lunch window)
        )
        val mtnPlanned = mtnStops.filter { it.isPlannedStop }
        assertEquals(1, mtnPlanned.size)
        val lunchStop = mtnPlanned.first()
        assertEquals("Koliba Horsky Chata", lunchStop.name)
        assertEquals(RouteStopCategory.FOOD, lunchStop.category)
        assertTrue("Expected ~55 km stop on slow mountain road, was ${lunchStop.distanceFromStartKm}", lunchStop.distanceFromStartKm in 46.0..66.0)
        assertTrue("Expected '90-min' in reason, was '${lunchStop.reason}'", lunchStop.reason.contains("90-min"))
        assertTrue("Expected midday lunch break >= 45 min, was ${lunchStop.suggestedBreakMin}", lunchStop.suggestedBreakMin >= 45)

        val mtnHighlights = mtnStops.filter { !it.isPlannedStop }
        assertTrue("Expected pass-by highlight stop for Forest Wooden Shrine", mtnHighlights.any { it.name == "Forest Wooden Shrine" })
        assertTrue(mtnHighlights.all { it.suggestedBreakMin == 0 && it.triggerType == RouteStopTriggerType.HIGHLIGHT })
        assertEquals(2, mtnLegs.size)
        assertEquals(210, mtnLegs.sumOf { it.ridingDurationMin })
    }

    @Test
    fun testRouteHighlightExtractorAndPlannedRouteSerialization() {
        val plannedStop = RouteStop(
            id = "s1",
            name = "Biker Espresso Terrace",
            lat = 48.55,
            lng = 19.12,
            category = RouteStopCategory.CAFE,
            triggerType = RouteStopTriggerType.FATIGUE_RULE,
            reason = "90-min reset + coffee break",
            distanceFromStartKm = 62.4,
            distanceFromPreviousKm = 62.4,
            durationFromPreviousMin = 90,
            etaMin = 90,
            suggestedBreakMin = 15,
            isPlannedStop = true
        )
        val passByHighlight = RouteStop(
            id = "h1",
            name = "Wat Phra Doi",
            lat = 48.70,
            lng = 19.25,
            category = RouteStopCategory.TEMPLE,
            triggerType = RouteStopTriggerType.HIGHLIGHT,
            reason = "Scenic pass-by: Temple",
            distanceFromStartKm = 104.0,
            distanceFromPreviousKm = 41.6,
            durationFromPreviousMin = 55,
            etaMin = 160,
            suggestedBreakMin = 0,
            isPlannedStop = false
        )
        val highlights = RouteHighlightExtractor.extractHighlights(
            plannedStops = listOf(plannedStop),
            highlightStops = listOf(passByHighlight),
            totalDistanceKm = 185.0,
            ridingDurationMin = 225,
            overlapPercentage = 8.4,
            curveCount = 148,
            mainDestinationName = "Donovaly Pass",
            returnCorridorHint = "Sturec Valley"
        )
        assertTrue("Expected 3..5 highlights, got ${highlights.size}", highlights.size in 3..5)
        val joined = highlights.joinToString("\n")
        assertTrue(joined.contains("Biker Espresso Terrace"))
        assertTrue(joined.contains("Wat Phra Doi"))
        assertTrue(joined.contains("62"))
        assertTrue(joined.contains("92%")) // 100 - 8.4 = 91.6 -> 92%
        assertTrue(joined.contains("148"))

        val route = PlannedRoute(
            id = "plan-1",
            title = "Donovaly Loop",
            polyline = listOf(RoutePoint(48.15, 17.11), RoutePoint(48.55, 19.12)),
            totalDistanceKm = 185.0,
            ridingDurationMin = 225,
            totalDurationMin = 240,
            overlapPercentage = 8.4,
            outboundSplitPointIndex = 1,
            highlights = highlights,
            legs = listOf(
                RouteLeg(0, "Start", plannedStop.name, 62.4, 90, 15, false, plannedStop),
                RouteLeg(1, plannedStop.name, "Finish", 122.6, 135, 0, true, null)
            ),
            stops = listOf(plannedStop, passByHighlight),
            mainDestinationName = "Donovaly Pass"
        )
        assertEquals(92, route.uniquenessPercentage)
        val json = Json { encodeDefaults = true }
        val decoded = json.decodeFromString<PlannedRoute>(json.encodeToString(route))
        assertEquals(route, decoded)
    }

    @Test
    fun testOffroadLabelsAndSelectBestOffroadCandidate() {
        // 1. User-facing OffRoad labels (enums/codes/.brf filenames preserved)
        assertEquals("OffRoad / Gravel", RoutingProfile.OFFROAD_ENDURO.labelEn)
        assertEquals("OffRoad / Šotolina", RoutingProfile.OFFROAD_ENDURO.labelSk)
        assertEquals("OffRoad", MotorbikeType.ENDURO.label(isSk = false))
        assertEquals("OffRoad", MotorbikeType.ENDURO.label(isSk = true))
        assertEquals(
            setOf(MotorbikeType.ENDURO, MotorbikeType.ADVENTURE),
            MotorbikeType.defaultSetForVehicle("MOTO_ROAD", "OffRoad")
        )
        assertEquals("No OffRoad", RoutePreviewStyle.NO_ENDURO.label(isSk = false))
        assertEquals("Bez OffRoadu", RoutePreviewStyle.NO_ENDURO.label(isSk = true))
        assertEquals("Mostly OffRoad", RoutePreviewStyle.MOSTLY_ENDURO.label(isSk = false))
        assertEquals("Prevažne OffRoad", RoutePreviewStyle.MOSTLY_ENDURO.label(isSk = true))
        assertEquals("Hard OffRoad", RoutePreviewStyle.HARD_ENDURO.label(isSk = false))
        assertEquals("Ťažký OffRoad", RoutePreviewStyle.HARD_ENDURO.label(isSk = true))
        assertEquals("Road 1st Class", RouteTerrainType.ROAD.label(isSk = false))
        assertEquals("Cesta 1. tr.", RouteTerrainType.ROAD.label(isSk = true))
        assertEquals("Road 2nd–3rd", RouteTerrainType.PAVED.label(isSk = false))
        assertEquals("Cesta 2.–3. tr.", RouteTerrainType.PAVED.label(isSk = true))
        assertEquals("Road 4th–5th", RouteTerrainType.UNPAVED.label(isSk = false))
        assertEquals("Cesta 4.–5. tr.", RouteTerrainType.UNPAVED.label(isSk = true))
        assertEquals("Enduro", RouteTerrainType.ENDURO.label(isSk = false))
        assertEquals("Enduro", RouteTerrainType.ENDURO.label(isSk = true))
        assertEquals("OffRoad", RoundtripStyle.ENDURO.label(isSk = false))
        assertEquals("OffRoad", RoundtripStyle.ENDURO.label(isSk = true))

        // 2. TerrainBreakdown offroadShare() / hardOffroadShare()
        val mixedBreakdown = TerrainBreakdown(
            roadMeters = 2_000.0,
            pavedMeters = 3_000.0,
            unpavedMeters = 3_500.0,
            enduroMeters = 1_500.0
        )
        assertEquals(0.15f, mixedBreakdown.hardOffroadShare(), 1e-4f)
        assertEquals(0.50f, mixedBreakdown.offroadShare(), 1e-4f)

        // 3. Upgraded BRF profiles zero out elevation cost and recognize hard/unpaved surfaces
        val mostlyBrf = BrouterAssetInstaller.KURVE_MOSTLY_ENDURO_BRF
        val hardBrf = BrouterAssetInstaller.KURVE_HARD_ENDURO_BRF
        for (brf in listOf(mostlyBrf, hardBrf)) {
            assertTrue(brf.contains("assign uphillcost = 0"))
            assertTrue(brf.contains("assign downhillcost = 0"))
            assertTrue(brf.contains("assign ishardoffroad"))
            assertTrue(brf.contains("assign isunpaved"))
            assertTrue(brf.contains("4wd_only=yes"))
        }

        // 4. RoutePlannerEngine.selectBestOffroadCandidate
        fun candidate(
            id: String,
            distMeters: Double,
            pavedMeters: Double,
            unpavedMeters: Double,
            enduroMeters: Double
        ) = ComputedRoute(
            routeId = id,
            name = id,
            profileCode = RoutingProfile.OFFROAD_ENDURO.code,
            waypoints = emptyList(),
            points = emptyList(),
            distanceMeters = distMeters,
            durationSeconds = 600L,
            elevationGainMeters = 0.0,
            encodedPolyline = "",
            terrainBreakdown = TerrainBreakdown(
                pavedMeters = pavedMeters,
                unpavedMeters = unpavedMeters,
                enduroMeters = enduroMeters
            )
        )

        val pavedShort = candidate("paved", 10_000.0, 9_500.0, 500.0, 0.0)
        val gravelMed = candidate("gravel", 14_000.0, 3_000.0, 10_800.0, 200.0) // hard = 1.4% (<3%), offroad = 78.6%
        val hardOk = candidate("hard", 16_000.0, 6_000.0, 4_000.0, 6_000.0) // hard = 37.5%, offroad = 62.5%
        val tooFar = candidate("too_far", 25_000.0, 1_000.0, 4_000.0, 20_000.0) // 2.5x > 2.2x shortest (10km)

        // Prefer hard offroad when >= 3% hard offroad exists, rejecting > 2.2x detour
        val pickedHard = RoutePlannerEngine.selectBestOffroadCandidate(
            candidates = listOf(pavedShort, gravelMed, hardOk, tooFar),
            preferHardOffroad = true
        )
        assertEquals("hard", pickedHard?.routeId)

        // When preferHardOffroad = false, pick highest total offroadShare (ENDURO + UNPAVED), still rejecting > 2.2x
        val pickedMostly = RoutePlannerEngine.selectBestOffroadCandidate(
            candidates = listOf(pavedShort, gravelMed, hardOk, tooFar),
            preferHardOffroad = false
        )
        assertEquals("gravel", pickedMostly?.routeId)

        // Max unpaved fallback when preferHardOffroad = true but no eligible candidate has >= 3% hard offroad
        val pickedFallback = RoutePlannerEngine.selectBestOffroadCandidate(
            candidates = listOf(pavedShort, gravelMed, tooFar),
            preferHardOffroad = true
        )
        assertEquals("gravel", pickedFallback?.routeId)

        // Tie-breaker picks shorter distance
        val tieLonger = candidate("tie_longer", 15_000.0, 7_500.0, 4_500.0, 3_000.0)
        val tieShorter = candidate("tie_shorter", 12_000.0, 6_000.0, 3_600.0, 2_400.0)
        val pickedTie = RoutePlannerEngine.selectBestOffroadCandidate(
            candidates = listOf(tieLonger, tieShorter),
            preferHardOffroad = true
        )
        assertEquals("tie_shorter", pickedTie?.routeId)
    }

    @Test
    fun testRoundtripEndGoalLabelsAndSelectEndGoalCandidates() {
        // 1. Enum entries, OsmPoiCategory mappings, and EN/SK/TH localized labels
        assertEquals(6, RoundtripEndGoal.entries.size)
        assertNull(RoundtripEndGoal.LOOP_TO_START.osmCategory)
        assertEquals(OsmPoiCategory.CAFE, RoundtripEndGoal.CAFE.osmCategory)
        assertEquals(OsmPoiCategory.RESTAURANT, RoundtripEndGoal.FOOD.osmCategory)
        assertEquals(OsmPoiCategory.VIEWPOINT, RoundtripEndGoal.VIEWPOINT.osmCategory)
        assertEquals(OsmPoiCategory.SIGHTS, RoundtripEndGoal.SIGHTS.osmCategory)
        assertNull(RoundtripEndGoal.OTHER.osmCategory)

        assertEquals("Loop to Start", RoundtripEndGoal.LOOP_TO_START.label(isSk = false))
        assertEquals("Okruh späť", RoundtripEndGoal.LOOP_TO_START.label(isSk = true))
        assertEquals("วนกลับจุดเริ่ม", RoundtripEndGoal.LOOP_TO_START.labelForCode("th"))

        assertEquals("Coffee / Café", RoundtripEndGoal.CAFE.labelForCode("en"))
        assertEquals("Káva", RoundtripEndGoal.CAFE.labelForCode("sk"))
        assertEquals("ร้านกาแฟ", RoundtripEndGoal.CAFE.labelForCode("th"))

        assertEquals("Food", RoundtripEndGoal.FOOD.labelForCode("en"))
        assertEquals("Jedlo", RoundtripEndGoal.FOOD.labelForCode("sk"))
        assertEquals("ร้านอาหาร", RoundtripEndGoal.FOOD.labelForCode("th"))

        assertEquals("Viewpoint", RoundtripEndGoal.VIEWPOINT.labelForCode("en"))
        assertEquals("Vyhliadka", RoundtripEndGoal.VIEWPOINT.labelForCode("sk"))
        assertEquals("จุดชมวิว", RoundtripEndGoal.VIEWPOINT.labelForCode("th"))

        assertEquals("Sight / Temple", RoundtripEndGoal.SIGHTS.labelForCode("en"))
        assertEquals("Pamiatka", RoundtripEndGoal.SIGHTS.labelForCode("sk"))
        assertEquals("วัด / ที่เที่ยว", RoundtripEndGoal.SIGHTS.labelForCode("th"))

        assertEquals("Other POI", RoundtripEndGoal.OTHER.labelForCode("en"))
        assertEquals("Iné miesto", RoundtripEndGoal.OTHER.labelForCode("sk"))
        assertEquals("จุดอื่น ๆ", RoundtripEndGoal.OTHER.labelForCode("th"))
        assertEquals(RoundtripEndGoal.CAFE, RoundtripEndGoal.fromCode("cafe"))

        // 2. selectEndGoalCandidates: picks cafes/food/viewpoints near idealAirKm with >= 30 deg spread + border filter
        val assetFile = File("src/main/assets/world_countries_compact.bin").takeIf { it.exists() }
            ?: File("app/src/main/assets/world_countries_compact.bin")
        assertTrue("Missing world_countries_compact.bin at ${assetFile.absolutePath}", assetFile.exists())
        val detector = BorderCrossingDetector.fromFile(assetFile)

        // Start in Bratislava (SK); targetKm = 80 -> idealAirKm ~ 58 km, window ~ [20.3 .. 66.7] km
        val startLat = 48.1486
        val startLon = 17.1077

        fun poiAt(
            id: String,
            name: String,
            category: String,
            distKm: Double,
            bearingDeg: Double,
            rating: Double? = null
        ): PoiResultItem {
            val (lat, lon) = RoundtripPlannerEngine.offsetLatLon(startLat, startLon, distKm, bearingDeg)
            return PoiResultItem(
                id = id,
                name = name,
                category = category,
                address = "$distKm km @ $bearingDeg deg",
                latitude = lat,
                longitude = lon,
                source = PoiLayerSource.OSM_FREE_SEARCH,
                rating = rating
            )
        }

        val cafeNorthA = poiAt("cafe_n1", "Biker Espresso North", "Coffee / Cafe", 55.0, 10.0, 4.9)
        val cafeNorthCluster = poiAt("cafe_n2", "Clustered Cafe North", "Coffee / Cafe", 56.0, 18.0, 4.8) // <30 deg from cafeNorthA
        val cafeEast = poiAt("cafe_e", "Nitra Roastery", "Coffee / Cafe", 58.0, 78.0, 4.7)
        val cafeSouthEast = poiAt("cafe_se", "Danube Coffee", "Coffee / Cafe", 48.0, 128.0, 4.5)
        val cafeWestAustria = poiAt("cafe_at", "Vienna Border Espresso", "Coffee / Cafe", 50.0, 275.0, 5.0)
        val cafeTooClose = poiAt("cafe_close", "City Espresso", "Coffee / Cafe", 5.0, 45.0, 5.0)
        val foodEast = poiAt("food_e", "Koliba Saddle", "Food", 54.0, 82.0, 4.8)
        val viewpointNe = poiAt("vp_ne", "Inovec Panorama", "Viewpoint", 57.0, 48.0, 4.9)

        assertEquals("AT", detector.detectCountry(cafeWestAustria.latitude, cafeWestAustria.longitude)?.code)
        assertEquals("SK", detector.detectCountry(cafeNorthA.latitude, cafeNorthA.longitude)?.code)
        assertEquals("SK", detector.detectCountry(cafeEast.latitude, cafeEast.longitude)?.code)

        val mixedCandidates = listOf(
            cafeNorthA,
            cafeNorthCluster,
            cafeEast,
            cafeSouthEast,
            cafeWestAustria,
            cafeTooClose,
            foodEast,
            viewpointNe
        )

        // Cafe selection with SK border filter: excludes AT cafe, excludes too-close cafe, enforces >=30 deg spread
        val pickedCafesSk = RoundtripPlannerEngine.selectEndGoalCandidates(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = 80,
            endGoal = RoundtripEndGoal.CAFE,
            direction = RoundtripDirection.ANY,
            candidates = mixedCandidates,
            borderDetector = detector,
            allowedCountryCodes = setOf("SK"),
            maxCount = 3,
            shuffleSeed = 0
        )
        assertEquals(3, pickedCafesSk.size)
        assertFalse("Foreign AT cafe must be filtered out", pickedCafesSk.any { it.id == cafeWestAustria.id })
        assertFalse("Too-close cafe must be rejected", pickedCafesSk.any { it.id == cafeTooClose.id })
        assertTrue(pickedCafesSk.all { it.category.contains("Cafe", ignoreCase = true) })
        assertFalse(
            "Clustered second north cafe (<30 deg) should be skipped in favor of spread-out cafes",
            pickedCafesSk.any { it.id == cafeNorthA.id } && pickedCafesSk.any { it.id == cafeNorthCluster.id }
        )
        for (i in pickedCafesSk.indices) {
            for (j in i + 1 until pickedCafesSk.size) {
                val b1 = GeoUtils.bearingDeg(startLat, startLon, pickedCafesSk[i].latitude, pickedCafesSk[i].longitude)
                val b2 = GeoUtils.bearingDeg(startLat, startLon, pickedCafesSk[j].latitude, pickedCafesSk[j].longitude)
                assertTrue(
                    "Selected end goals must be separated by >= 30 deg",
                    kotlin.math.abs(GeoUtils.angleDiffDeg(b1, b2)) >= 30.0
                )
            }
        }

        // Without border filter, the 5.0-rated Austrian cafe is eligible
        val pickedCafesAll = RoundtripPlannerEngine.selectEndGoalCandidates(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = 80,
            endGoal = RoundtripEndGoal.CAFE,
            direction = RoundtripDirection.ANY,
            candidates = mixedCandidates,
            borderDetector = detector,
            allowedCountryCodes = emptySet(),
            maxCount = 3,
            shuffleSeed = 0
        )
        assertTrue("Without border filter, AT cafe should be eligible", pickedCafesAll.any { it.id == cafeWestAustria.id })

        // Direction preference + shuffleSeed rotation
        val northCafe = RoundtripPlannerEngine.selectEndGoalCandidates(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = 80,
            endGoal = RoundtripEndGoal.CAFE,
            direction = RoundtripDirection.NORTH,
            candidates = mixedCandidates,
            borderDetector = detector,
            allowedCountryCodes = setOf("SK"),
            maxCount = 1,
            shuffleSeed = 0
        )
        assertEquals(cafeNorthA.id, northCafe.firstOrNull()?.id)

        val shuffledCafe = RoundtripPlannerEngine.selectEndGoalCandidates(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = 80,
            endGoal = RoundtripEndGoal.CAFE,
            direction = RoundtripDirection.ANY,
            candidates = mixedCandidates,
            borderDetector = detector,
            allowedCountryCodes = setOf("SK"),
            maxCount = 3,
            shuffleSeed = 1
        )
        assertNotEquals(
            "shuffleSeed=1 should rotate top cafe order for variety",
            pickedCafesSk.map { it.id },
            shuffledCafe.map { it.id }
        )

        // Food & Viewpoint matching
        val pickedFood = RoundtripPlannerEngine.selectEndGoalCandidates(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = 80,
            endGoal = RoundtripEndGoal.FOOD,
            direction = RoundtripDirection.ANY,
            candidates = mixedCandidates
        )
        assertEquals(listOf(foodEast.id), pickedFood.map { it.id })

        val pickedViewpoint = RoundtripPlannerEngine.selectEndGoalCandidates(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = 80,
            endGoal = RoundtripEndGoal.VIEWPOINT,
            direction = RoundtripDirection.ANY,
            candidates = mixedCandidates
        )
        assertEquals(listOf(viewpointNe.id), pickedViewpoint.map { it.id })

        // Sparse fallback when no candidate falls in [idealAirKm * 0.35 .. idealAirKm * 1.15]
        val sparseCafe = RoundtripPlannerEngine.selectEndGoalCandidates(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = 80,
            endGoal = RoundtripEndGoal.CAFE,
            direction = RoundtripDirection.ANY,
            candidates = listOf(cafeTooClose)
        )
        assertEquals(listOf(cafeTooClose.id), sparseCafe.map { it.id })

        // One-way end-goal highlight bullets reference finish goal cleanly
        val finishStop = RouteStop(
            id = cafeEast.id,
            name = cafeEast.name,
            lat = cafeEast.latitude,
            lng = cafeEast.longitude,
            category = RouteStopCategory.CAFE,
            triggerType = RouteStopTriggerType.DESTINATION,
            reason = "Finish at ${RoundtripEndGoal.CAFE.labelEn}: ${cafeEast.name}",
            distanceFromStartKm = 80.0,
            etaMin = 85,
            suggestedBreakMin = 0,
            isPlannedStop = true
        )
        val endGoalHighlights = RouteHighlightExtractor.extractHighlights(
            plannedStops = listOf(finishStop),
            highlightStops = emptyList(),
            totalDistanceKm = 80.0,
            ridingDurationMin = 85,
            overlapPercentage = 0.0,
            curveCount = 64,
            mainDestinationName = cafeEast.name,
            endGoalLabel = RoundtripEndGoal.CAFE.labelEn
        )
        assertTrue(endGoalHighlights.any { it.contains("Finish at Coffee / Café: ${cafeEast.name}") })
        assertTrue(endGoalHighlights.any { it.contains("64 curves") })
    }

    @Test
    fun testAllKurveBrfProfilesParseCleanlyInRealBrouterEngine() {
        val lookupsFile = File("src/main/assets/brouter/profiles2/lookups.dat").takeIf { it.exists() }
            ?: File("app/src/main/assets/brouter/profiles2/lookups.dat")
        assertTrue("Missing lookups.dat at ${lookupsFile.absolutePath}", lookupsFile.exists())
        assertEquals(15, BrouterAssetInstaller.ALL_KURVE_BRF_PROFILES.size)

        val tempDir = Files.createTempDirectory("brouter_brf_test").toFile()
        try {
            fun evalWayCost(
                wayCtx: btools.expressions.BExpressionContextWay,
                vararg tags: Pair<String, String>
            ): Float {
                val data = wayCtx.createNewLookupData()
                for ((k, v) in tags) {
                    wayCtx.addLookupValue(k, v, data)
                }
                val encoded = wayCtx.encode(data)
                wayCtx.evaluate(false, encoded)
                return wayCtx.costfactor
            }

            val costsByProfile = mutableMapOf<String, Map<String, Float>>()

            for ((filename, content) in BrouterAssetInstaller.ALL_KURVE_BRF_PROFILES) {
                assertTrue("$filename missing # KURVE_PROFILE_V9", content.contains("# KURVE_PROFILE_V9"))
                val brfFile = File(tempDir, filename)
                brfFile.writeText(content)

                val meta = btools.expressions.BExpressionMetaData()
                val wayCtx = btools.expressions.BExpressionContextWay(meta)
                val nodeCtx = btools.expressions.BExpressionContextNode(meta)
                nodeCtx.setForeignContext(wayCtx)
                meta.readMetaData(lookupsFile)

                wayCtx.parseFile(brfFile, "global")
                nodeCtx.parseFile(brfFile, "global")

                val primaryCost = evalWayCost(wayCtx, "highway" to "primary", "surface" to "asphalt")
                val secondaryCost = evalWayCost(wayCtx, "highway" to "secondary", "surface" to "asphalt")
                val unpavedTrackCost = evalWayCost(wayCtx, "highway" to "track", "surface" to "dirt")
                val hardPathMudCost = evalWayCost(wayCtx, "highway" to "path", "surface" to "mud")
                val hardGrade5Cost = evalWayCost(wayCtx, "highway" to "track", "tracktype" to "grade5")

                val cases = mapOf(
                    "primary" to primaryCost,
                    "secondary" to secondaryCost,
                    "unpavedTrack" to unpavedTrackCost,
                    "hardPathMud" to hardPathMudCost,
                    "hardGrade5" to hardGrade5Cost
                )
                for ((label, cost) in cases) {
                    assertTrue(
                        "$filename $label costfactor must be >= 1.0f, was $cost",
                        cost >= 1.0f
                    )
                }
                costsByProfile[filename] = cases
            }

            val hardEnduro = costsByProfile.getValue("kurve-hard-enduro.brf")
            assertTrue(hardEnduro.getValue("hardPathMud") < hardEnduro.getValue("unpavedTrack"))
            assertTrue(hardEnduro.getValue("hardGrade5") < hardEnduro.getValue("unpavedTrack"))
            assertTrue(hardEnduro.getValue("unpavedTrack") < hardEnduro.getValue("secondary"))
            assertTrue(hardEnduro.getValue("secondary") < hardEnduro.getValue("primary"))

            val mostlyEnduro = costsByProfile.getValue("kurve-mostly-enduro.brf")
            assertTrue(mostlyEnduro.getValue("unpavedTrack") < mostlyEnduro.getValue("secondary"))
            assertTrue(mostlyEnduro.getValue("hardPathMud") < mostlyEnduro.getValue("secondary"))
            assertTrue(mostlyEnduro.getValue("hardGrade5") < mostlyEnduro.getValue("primary"))

            val roadTouring = costsByProfile.getValue("kurve-road-touring.brf")
            assertTrue(roadTouring.getValue("primary") < roadTouring.getValue("unpavedTrack"))
            assertTrue(roadTouring.getValue("secondary") < roadTouring.getValue("unpavedTrack"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testUrbanFastEscapeMotorroadAndStopPenaltiesInBrouterProfiles() {
        val lookupsFile = File("src/main/assets/brouter/profiles2/lookups.dat").takeIf { it.exists() }
            ?: File("app/src/main/assets/brouter/profiles2/lookups.dat")
        assertTrue("Missing lookups.dat at ${lookupsFile.absolutePath}", lookupsFile.exists())

        val urbanFastEscapeProfiles = listOf(
            "kurve-road-fast.brf",
            "kurve-moto-fast.brf",
            "kurve-road-touring.brf",
            "kurve-road-curvy.brf",
            "kurve-road-extra-curvy.brf",
            "kurve-road-scenic.brf"
        )

        val tempDir = Files.createTempDirectory("brouter_urban_escape_test").toFile()
        try {
            fun evalWay(
                wayCtx: btools.expressions.BExpressionContextWay,
                vararg tags: Pair<String, String>
            ): btools.expressions.BExpressionContextWay {
                val data = wayCtx.createNewLookupData()
                for ((k, v) in tags) {
                    wayCtx.addLookupValue(k, v, data)
                }
                wayCtx.evaluate(false, wayCtx.encode(data))
                return wayCtx
            }

            fun evalNodeInitialCost(
                nodeCtx: btools.expressions.BExpressionContextNode,
                vararg tags: Pair<String, String>
            ): Float {
                val data = nodeCtx.createNewLookupData()
                for ((k, v) in tags) {
                    nodeCtx.addLookupValue(k, v, data)
                }
                nodeCtx.evaluate(false, nodeCtx.encode(data))
                return nodeCtx.initialcost
            }

            for (filename in urbanFastEscapeProfiles) {
                val content = BrouterAssetInstaller.ALL_KURVE_BRF_PROFILES.getValue(filename)
                assertTrue("$filename missing isurban", content.contains("isurban"))
                assertFalse("$filename should allow motorroad=yes", content.contains("not motorroad=yes"))
                assertTrue("$filename missing highway=traffic_signals", content.contains("highway=traffic_signals"))
                assertTrue("$filename missing highway=stop", content.contains("highway=stop"))
                assertTrue("$filename missing traffic_calming", content.contains("traffic_calming=bump|hump|table|cushion|choker|chicane"))

                val brfFile = File(tempDir, filename)
                brfFile.writeText(content)

                val meta = btools.expressions.BExpressionMetaData()
                val wayCtx = btools.expressions.BExpressionContextWay(meta)
                val nodeCtx = btools.expressions.BExpressionContextNode(meta)
                nodeCtx.setForeignContext(wayCtx)
                meta.readMetaData(lookupsFile)
                wayCtx.parseFile(brfFile, "global")
                nodeCtx.parseFile(brfFile, "global")

                // Urban turncost >= 150 and residential entry initialcost > 0
                evalWay(wayCtx, "highway" to "primary", "maxspeed" to "50", "surface" to "asphalt")
                assertTrue(
                    "$filename urban turncost should be >= 150, was ${wayCtx.turncost}",
                    wayCtx.turncost >= 150.0f
                )
                val urbanPrimaryCost = wayCtx.costfactor

                evalWay(wayCtx, "highway" to "residential", "surface" to "asphalt")
                assertTrue(
                    "$filename residential turncost should be >= 150, was ${wayCtx.turncost}",
                    wayCtx.turncost >= 150.0f
                )
                assertTrue(
                    "$filename residential initialcost should be > 0, was ${wayCtx.initialcost}",
                    wayCtx.initialcost > 0.0f
                )
                assertTrue(
                    "$filename urban primary ($urbanPrimaryCost) should be cheaper than residential (${wayCtx.costfactor})",
                    urbanPrimaryCost < wayCtx.costfactor
                )

                // Urban motorroad=yes expressway/trunk and rural primary motorroad=yes are allowed across all 6 profiles
                evalWay(wayCtx, "highway" to "trunk", "motorroad" to "yes", "maxspeed" to "60", "surface" to "asphalt")
                assertTrue(
                    "$filename urban motorroad=yes trunk should be fast, cost was ${wayCtx.costfactor}",
                    wayCtx.costfactor < 5.0f
                )
                evalWay(wayCtx, "highway" to "primary", "motorroad" to "yes", "surface" to "asphalt")
                assertTrue(
                    "$filename primary motorroad=yes should be allowed, cost was ${wayCtx.costfactor}",
                    wayCtx.costfactor < 100.0f
                )
                if (filename == "kurve-road-fast.brf" ||
                    filename == "kurve-moto-fast.brf" ||
                    filename == "kurve-road-touring.brf"
                ) {
                    evalWay(wayCtx, "highway" to "motorway", "surface" to "asphalt")
                    assertTrue(
                        "$filename rural motorway should be allowed, cost was ${wayCtx.costfactor}",
                        wayCtx.costfactor < 5.0f
                    )
                }

                // Stop/signal/traffic_calming node penalties
                assertTrue(evalNodeInitialCost(nodeCtx, "highway" to "traffic_signals") > 0.0f)
                assertTrue(evalNodeInitialCost(nodeCtx, "highway" to "stop") > 0.0f)
                assertTrue(evalNodeInitialCost(nodeCtx, "traffic_calming" to "bump") > 0.0f)
            }

            // Scooter profile must keep not motorroad=yes and omit isurban
            val scooterContent = BrouterAssetInstaller.ALL_KURVE_BRF_PROFILES.getValue("kurve-road-scooter.brf")
            assertTrue("kurve-road-scooter.brf must keep not motorroad=yes", scooterContent.contains("not motorroad=yes"))
            assertFalse("kurve-road-scooter.brf must omit isurban", scooterContent.contains("isurban"))
            val scooterBrfFile = File(tempDir, "kurve-road-scooter.brf").apply { writeText(scooterContent) }
            val scooterMeta = btools.expressions.BExpressionMetaData()
            val scooterWayCtx = btools.expressions.BExpressionContextWay(scooterMeta)
            scooterMeta.readMetaData(lookupsFile)
            scooterWayCtx.parseFile(scooterBrfFile, "global")
            evalWay(scooterWayCtx, "highway" to "primary", "motorroad" to "yes", "surface" to "asphalt")
            assertTrue(
                "kurve-road-scooter.brf must block motorroad=yes, cost was ${scooterWayCtx.costfactor}",
                scooterWayCtx.costfactor >= 9999.0f
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testBuildDirectBeelineRouteFallback() {
        val wpStart = RouteWaypoint("wp_start", 48.1486, 17.1077, "Bratislava")
        val wpMid = RouteWaypoint("wp_mid", 48.2000, 17.2000, "Forest Clearing")
        val wpEnd = RouteWaypoint("wp_end", 48.2500, 17.3000, "Mountain Peak")

        val singleLeg = RoutePlannerEngine.buildDirectBeelineRoute(
            waypoints = listOf(wpStart, wpEnd),
            profile = RoutingProfile.MOTO_TWISTY,
            routeName = "Peak Direct"
        )
        assertTrue(singleLeg.isDirectBeeline)
        assertEquals("Peak Direct", singleLeg.name)
        assertEquals(RoutingProfile.MOTO_TWISTY.code, singleLeg.profileCode)
        assertEquals("Direct (No Road)", singleLeg.optionLabelEn)
        assertEquals("Priamo (Bez cesty)", singleLeg.optionLabelSk)
        assertTrue(singleLeg.terrainSegments.isEmpty())
        assertFalse(singleLeg.terrainBreakdown.hasData())
        assertEquals(17, singleLeg.points.size)
        assertEquals(wpStart.latitude, singleLeg.points.first().latitude, 1e-9)
        assertEquals(wpStart.longitude, singleLeg.points.first().longitude, 1e-9)
        assertEquals(wpEnd.latitude, singleLeg.points.last().latitude, 1e-9)
        assertEquals(wpEnd.longitude, singleLeg.points.last().longitude, 1e-9)

        val expectedSingleDist = GeoUtils.distanceMeters(
            wpStart.latitude, wpStart.longitude,
            wpEnd.latitude, wpEnd.longitude
        )
        assertEquals(expectedSingleDist, singleLeg.distanceMeters, 1e-3)
        assertTrue(singleLeg.durationSeconds >= 60L)
        assertEquals(2, singleLeg.instructions.size)
        assertEquals("DEPART", singleLeg.instructions.first().turnType)
        assertEquals("ARRIVE", singleLeg.instructions.last().turnType)

        // Multi-leg route preserves intermediate waypoint, great-circle sum, and minimum 60s on short >200m legs
        val multiLeg = RoutePlannerEngine.buildDirectBeelineRoute(
            waypoints = listOf(wpStart, wpMid, wpEnd),
            profile = RoutingProfile.OFFROAD_ENDURO
        )
        assertTrue(multiLeg.isDirectBeeline)
        assertEquals(33, multiLeg.points.size)
        assertEquals(2, multiLeg.legs.size)
        val expectedMultiDist =
            GeoUtils.distanceMeters(wpStart.latitude, wpStart.longitude, wpMid.latitude, wpMid.longitude) +
                GeoUtils.distanceMeters(wpMid.latitude, wpMid.longitude, wpEnd.latitude, wpEnd.longitude)
        assertEquals(expectedMultiDist, multiLeg.distanceMeters, 1e-3)
        assertTrue(multiLeg.durationSeconds > 0L)
        assertEquals("DEPART", multiLeg.instructions.first().turnType)
        assertEquals("ARRIVE", multiLeg.instructions.last().turnType)
    }

    @Test
    fun testOnlineMapSourcesHaveValidAttribution() {
        assertTrue(MapStyleBuilder.ONLINE_MAP_SOURCES.isNotEmpty())
        MapStyleBuilder.ONLINE_MAP_SOURCES.forEach { source ->
            assertTrue("Blank attributionText for ${source.id}", source.attributionText.isNotBlank())
            assertTrue("Invalid attributionUrl for ${source.id}", source.attributionUrl.startsWith("https://"))
        }
    }

    @Test
    fun testOfflineMapManagerBoundsContain() {
        // Exact match & strictly smaller inner region
        assertTrue(
            OfflineMapManager.boundsContain(
                outerNorth = 49.62, outerSouth = 47.73, outerEast = 22.57, outerWest = 16.83,
                innerNorth = 49.62, innerSouth = 47.73, innerEast = 22.57, innerWest = 16.83
            )
        )
        assertTrue(
            OfflineMapManager.boundsContain(
                outerNorth = 51.1, outerSouth = 46.3, outerEast = 24.1, outerWest = 12.0,
                innerNorth = 49.62, innerSouth = 47.73, innerEast = 22.57, innerWest = 16.83
            )
        )
        // Within default 0.02 deg tolerance
        assertTrue(
            OfflineMapManager.boundsContain(
                outerNorth = 49.62, outerSouth = 47.73, outerEast = 22.57, outerWest = 16.83,
                innerNorth = 49.635, innerSouth = 47.715, innerEast = 22.585, innerWest = 16.815
            )
        )
        // Outside tolerance on any edge
        assertFalse(
            OfflineMapManager.boundsContain(
                outerNorth = 49.62, outerSouth = 47.73, outerEast = 22.57, outerWest = 16.83,
                innerNorth = 49.70, innerSouth = 47.73, innerEast = 22.57, innerWest = 16.83
            )
        )
        assertFalse(
            OfflineMapManager.boundsContain(
                outerNorth = 49.62, outerSouth = 47.73, outerEast = 22.57, outerWest = 16.83,
                innerNorth = 49.62, innerSouth = 47.60, innerEast = 22.57, innerWest = 16.83
            )
        )
        assertFalse(
            OfflineMapManager.boundsContain(
                outerNorth = 49.62, outerSouth = 47.73, outerEast = 22.57, outerWest = 16.83,
                innerNorth = 49.62, innerSouth = 47.73, innerEast = 22.70, innerWest = 16.83
            )
        )
        assertFalse(
            OfflineMapManager.boundsContain(
                outerNorth = 49.62, outerSouth = 47.73, outerEast = 22.57, outerWest = 16.83,
                innerNorth = 49.62, innerSouth = 47.73, innerEast = 22.57, innerWest = 16.70
            )
        )
        // Non-finite inputs return false
        assertFalse(
            OfflineMapManager.boundsContain(
                outerNorth = Double.NaN, outerSouth = 47.73, outerEast = 22.57, outerWest = 16.83,
                innerNorth = 49.0, innerSouth = 48.0, innerEast = 20.0, innerWest = 18.0
            )
        )
    }

    @Test
    fun testOfflineMapManagerNormalizeRasterProviderKey() {
        assertEquals("", OfflineMapManager.normalizeRasterProviderKey(null))
        assertEquals("", OfflineMapManager.normalizeRasterProviderKey("   "))
        assertEquals(
            "tile.opentopomap.org/{z}/{x}/{y}.png",
            OfflineMapManager.normalizeRasterProviderKey("https://a.tile.opentopomap.org/{z}/{x}/{y}.png")
        )
        assertEquals(
            "tile.opentopomap.org/{z}/{x}/{y}.png",
            OfflineMapManager.normalizeRasterProviderKey("HTTP://B.tile.opentopomap.org/{z}/{x}/{y}.png ")
        )
        assertEquals(
            "tile.opentopomap.org/{z}/{x}/{y}.png",
            OfflineMapManager.normalizeRasterProviderKey("https://c.tile.opentopomap.org/{z}/{x}/{y}.png")
        )
        assertEquals(
            "tile.opentopomap.org/{z}/{x}/{y}.png",
            OfflineMapManager.normalizeRasterProviderKey("https://d.tile.opentopomap.org/{z}/{x}/{y}.png")
        )
        assertEquals(
            "tile.openstreetmap.org/{z}/{x}/{y}.png",
            OfflineMapManager.normalizeRasterProviderKey("  HTTPS://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png  ")
        )
        assertEquals(
            "tile.openstreetmap.org/{z}/{x}/{y}.png",
            OfflineMapManager.normalizeRasterProviderKey("https://tile.openstreetmap.org/{z}/{x}/{y}.png")
        )
        assertEquals(
            "api.example.com/tiles/{z}/{x}/{y}.png",
            OfflineMapManager.normalizeRasterProviderKey("https://api.example.com/tiles/{z}/{x}/{y}.png")
        )
    }

    @Test
    fun testMvtTileDecoderRawAndGzipWithClassification() {
        fun encodeVarint(out: ByteArrayOutputStream, value: Long) {
            var v = value
            while (true) {
                if ((v and 0x7FL.inv()) == 0L) {
                    out.write(v.toInt())
                    return
                }
                out.write(((v.toInt() and 0x7F) or 0x80))
                v = v ushr 7
            }
        }

        fun encodeTag(out: ByteArrayOutputStream, field: Int, wireType: Int) {
            encodeVarint(out, ((field shl 3) or wireType).toLong())
        }

        fun encodeStringField(out: ByteArrayOutputStream, field: Int, s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            encodeTag(out, field, 2)
            encodeVarint(out, bytes.size.toLong())
            out.write(bytes)
        }

        fun encodeBytesField(out: ByteArrayOutputStream, field: Int, payload: ByteArray) {
            encodeTag(out, field, 2)
            encodeVarint(out, payload.size.toLong())
            out.write(payload)
        }

        fun encodePackedUint32(out: ByteArrayOutputStream, field: Int, ints: List<Int>) {
            val packed = ByteArrayOutputStream()
            for (v in ints) encodeVarint(packed, v.toLong() and 0xFFFF_FFFFL)
            encodeBytesField(out, field, packed.toByteArray())
        }

        fun zigzag32(n: Int): Int = (n shl 1) xor (n shr 31)

        fun buildLayer(
            name: String,
            features: List<Triple<Long, Int, Pair<Map<String, String>, List<Int>>>>,
            extent: Int = 4096
        ): ByteArray {
            val keys = LinkedHashMap<String, Int>()
            val values = LinkedHashMap<String, Int>()
            fun keyIdx(k: String): Int = keys.getOrPut(k) { keys.size }
            fun valIdx(v: String): Int = values.getOrPut(v) { values.size }

            val featurePayloads = features.map { (id, geomType, tagGeom) ->
                val (tags, geom) = tagGeom
                val tagInts = ArrayList<Int>(tags.size * 2)
                for ((k, v) in tags) {
                    tagInts.add(keyIdx(k))
                    tagInts.add(valIdx(v))
                }
                val fOut = ByteArrayOutputStream()
                encodeTag(fOut, 1, 0)
                encodeVarint(fOut, id)
                encodePackedUint32(fOut, 2, tagInts)
                encodeTag(fOut, 3, 0)
                encodeVarint(fOut, geomType.toLong())
                encodePackedUint32(fOut, 4, geom)
                fOut.toByteArray()
            }

            val lOut = ByteArrayOutputStream()
            encodeStringField(lOut, 1, name)
            for (fp in featurePayloads) {
                encodeBytesField(lOut, 2, fp)
            }
            for (k in keys.keys) {
                encodeStringField(lOut, 3, k)
            }
            for (v in values.keys) {
                val vOut = ByteArrayOutputStream()
                encodeStringField(vOut, 1, v)
                encodeBytesField(lOut, 4, vOut.toByteArray())
            }
            encodeTag(lOut, 5, 0)
            encodeVarint(lOut, extent.toLong())
            return lOut.toByteArray()
        }

        fun pointGeom(px: Int, py: Int): List<Int> =
            listOf((1 shl 3) or 1, zigzag32(px), zigzag32(py))

        fun polygonSquareGeom(x0: Int, y0: Int, size: Int): List<Int> = listOf(
            (1 shl 3) or 1, zigzag32(x0), zigzag32(y0),
            (3 shl 3) or 2, zigzag32(size), 0, 0, zigzag32(size), zigzag32(-size), 0,
            (1 shl 3) or 7
        )

        val roadLayer = buildLayer(
            name = "transportation",
            features = listOf(
                Triple(99L, 2, mapOf("class" to "primary", "name" to "Ignored Road") to pointGeom(100, 100))
            )
        )
        val poiLayer = buildLayer(
            name = "poi",
            features = listOf(
                Triple(1L, 1, mapOf("class" to "fuel", "name" to "Slovnaft", "name:en" to "Slovnaft Fuel") to pointGeom(2048, 2048)),
                Triple(2L, 1, mapOf("class" to "cafe", "name" to "Kaviareň", "name:en" to "Mountain Cafe") to pointGeom(1024, 1024)),
                Triple(3L, 1, mapOf("class" to "viewpoint", "subclass" to "viewpoint", "name" to "Vyhliadka") to pointGeom(3072, 1024)),
                Triple(4L, 1, mapOf("class" to "restaurant", "name" to "Koliba", "name:en" to "Koliba Restaurant") to pointGeom(1024, 3072)),
                Triple(5L, 1, mapOf("class" to "lodging", "subclass" to "hotel", "name" to "Hotel Tatry") to pointGeom(3072, 3072)),
                Triple(6L, 1, mapOf("class" to "shop", "subclass" to "motorcycle", "name" to "Moto Shop SK") to pointGeom(1500, 1500)),
                Triple(7L, 3, mapOf("class" to "castle", "subclass" to "castle", "name" to "Spišský hrad", "name:en" to "Spis Castle") to polygonSquareGeom(2000, 2000, 200))
            )
        )
        val peakLayer = buildLayer(
            name = "mountain_peak",
            features = listOf(
                Triple(
                    10L,
                    1,
                    mapOf("name" to "Gerlachovský štít", "name:en" to "Gerlach Peak", "ele" to "2655") to pointGeom(2048, 2048)
                )
            )
        )

        val tileOut = ByteArrayOutputStream()
        encodeBytesField(tileOut, 3, roadLayer)
        encodeBytesField(tileOut, 3, poiLayer)
        encodeBytesField(tileOut, 3, peakLayer)
        val rawPbf = tileOut.toByteArray()

        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { it.write(rawPbf) }
        val gzPbf = gzOut.toByteArray()

        val z = 14
        val tx = 8970
        val ty = 5680
        val decodedRaw = MvtTileDecoder.decode(rawPbf, z, tx, ty)
        val decodedGz = MvtTileDecoder.decode(gzPbf, z, tx, ty)

        assertEquals(8, decodedRaw.size)
        assertEquals(decodedRaw, decodedGz)
        assertTrue(decodedRaw.none { it.layer == "transportation" })

        val fuel = decodedRaw.first { it.id == 1L }
        assertEquals("Slovnaft", fuel.tags["name"])
        assertEquals("Slovnaft Fuel", fuel.tags["name:en"])
        // Center of tile (8970, 5680) at z=14 -> lon ~ 17.1057, lat ~ 48.144
        val n = (1L shl z).toDouble()
        val expectedLon = ((tx + 0.5) / n) * 360.0 - 180.0
        val expectedLat = Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(Math.PI * (1.0 - 2.0 * (ty + 0.5) / n))))
        assertEquals(expectedLat, fuel.latitude, 0.0005)
        assertEquals(expectedLon, fuel.longitude, 0.0005)

        assertEquals(setOf(OsmPoiCategory.FUEL), classifyMvtFeature(fuel))
        assertEquals(setOf(OsmPoiCategory.CAFE), classifyMvtFeature(decodedRaw.first { it.id == 2L }))
        assertEquals(setOf(OsmPoiCategory.VIEWPOINT), classifyMvtFeature(decodedRaw.first { it.id == 3L }))
        assertEquals(setOf(OsmPoiCategory.RESTAURANT), classifyMvtFeature(decodedRaw.first { it.id == 4L }))
        assertEquals(setOf(OsmPoiCategory.HOTEL), classifyMvtFeature(decodedRaw.first { it.id == 5L }))
        assertEquals(setOf(OsmPoiCategory.MOTO_SHOP), classifyMvtFeature(decodedRaw.first { it.id == 6L }))
        assertEquals(setOf(OsmPoiCategory.SIGHTS), classifyMvtFeature(decodedRaw.first { it.id == 7L }))

        val peak = decodedRaw.first { it.layer == "mountain_peak" }
        assertEquals(setOf(OsmPoiCategory.VIEWPOINT), classifyMvtFeature(peak))
        val peakItem = VectorPackPoiExtractor.buildPoiResultItem(
            feature = peak,
            requestedCategory = OsmPoiCategory.VIEWPOINT,
            distanceMeters = 1200.0,
            detourMeters = null,
            sourceLabel = "Vector pack (Test)"
        )
        assertNotNull(peakItem)
        assertEquals(PoiLayerSource.OFFLINE_MAPSFORGE_POI, peakItem!!.source)
        assertTrue(peakItem.canPlotOnOsmMap)
        assertTrue(peakItem.name.contains("Gerlachovský štít"))
        assertTrue(peakItem.name.contains("Gerlach Peak"))
        assertTrue(peakItem.name.contains("2655 m"))
        assertEquals("Vector pack (Test)", peakItem.address)
    }

    @Test
    fun testOsmFreeSearchClientGetCachedPoisInRadiusOffline() {
        val tempDir = Files.createTempDirectory("poi_radius_cache_test").toFile()
        try {
            val client = OsmFreeSearchClient(cacheDir = tempDir)
            client.isOnlineAllowedProvider = { false }

            val centerLat = 48.1486
            val centerLon = 17.1077
            client.importPoisToCache(
                poisByCategory = mapOf(
                    OsmPoiCategory.VIEWPOINT to listOf(
                        PoiResultItem(
                            id = "vp_1",
                            name = "Kamzík Viewpoint",
                            category = "Viewpoint",
                            address = "Bratislava",
                            latitude = 48.1825,
                            longitude = 17.0947,
                            source = PoiLayerSource.OFFLINE_MAPSFORGE_POI
                        )
                    ),
                    OsmPoiCategory.SIGHTS to listOf(
                        PoiResultItem(
                            id = "sg_1",
                            name = "Bratislava Castle",
                            category = "Sights & Monuments",
                            address = "Bratislava",
                            latitude = 48.1421,
                            longitude = 17.1003,
                            source = PoiLayerSource.OSM_FREE_SEARCH
                        )
                    ),
                    OsmPoiCategory.FUEL to listOf(
                        PoiResultItem(
                            id = "fl_near",
                            name = "Slovnaft Center",
                            category = "Fuel",
                            address = "Bratislava",
                            latitude = 48.1510,
                            longitude = 17.1150,
                            source = PoiLayerSource.OFFLINE_MAPSFORGE_POI
                        ),
                        PoiResultItem(
                            id = "fl_far",
                            name = "Distant Highway Fuel",
                            category = "Fuel",
                            address = "Kosice",
                            latitude = 48.7164,
                            longitude = 21.2611,
                            source = PoiLayerSource.OSM_FREE_SEARCH
                        )
                    )
                ),
                centerLat = centerLat,
                centerLon = centerLon,
                radiusMeters = 15_000
            )

            // Reload from disk in a brand-new offline OsmFreeSearchClient instance
            val coldOfflineClient = OsmFreeSearchClient(cacheDir = tempDir)
            coldOfflineClient.isOnlineAllowedProvider = { false }

            val found = coldOfflineClient.getCachedPoisInRadius(
                categories = setOf(OsmPoiCategory.VIEWPOINT, OsmPoiCategory.SIGHTS, OsmPoiCategory.FUEL),
                centerLat = centerLat,
                centerLon = centerLon,
                radiusMeters = 20_000,
                limit = 20
            )
            val foundIds = found.map { it.id }.toSet()
            assertTrue(foundIds.contains("vp_1"))
            assertTrue(foundIds.contains("sg_1"))
            assertTrue(foundIds.contains("fl_near"))
            assertFalse(foundIds.contains("fl_far"))
            assertTrue(found.all { it.distanceMeters != null && it.distanceMeters!! <= 20_000.0 })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testResolveVectorPackMaxZoomAndOverpassNearbyCap() {
        // Slovakia (47.73..49.62, 16.83..22.57) -> whole country at z13
        val skZoom = OfflineMapManager.resolveVectorPackMaxZoom(
            north = 49.62,
            south = 47.73,
            east = 22.57,
            west = 16.83,
            minZoom = 5.0,
            requestedMaxZoom = 13.0
        )
        assertEquals(13.0, skZoom, 0.001)

        // Thailand (5.61..20.46, 97.34..105.64) -> whole country at z12
        val thZoom = OfflineMapManager.resolveVectorPackMaxZoom(
            north = 20.46,
            south = 5.61,
            east = 105.64,
            west = 97.34,
            minZoom = 5.0,
            requestedMaxZoom = 13.0
        )
        assertEquals(12.0, thZoom, 0.001)

        // Compact local region (<= 1.2 deg span) -> z14
        val localZoom = OfflineMapManager.resolveVectorPackMaxZoom(
            north = 48.35,
            south = 47.95,
            east = 17.35,
            west = 16.95,
            minZoom = 5.0,
            requestedMaxZoom = 14.0
        )
        assertEquals(14.0, localZoom, 0.001)

        // Overpass nearby query requests up to 200 POIs
        val overpassQuery = OsmFreeSearchClient.buildOverpassNearbyQuery(
            category = OsmPoiCategory.FUEL,
            centerLat = 48.1486,
            centerLon = 17.1077,
            radiusMeters = 30_000
        )
        assertTrue(overpassQuery.contains("out center tags 200;"))
    }

    @Test
    fun testMapsforgeExtractBilingualNamesAndFormatBilingualPair() {
        val enOnly = MapsforgePoiExtractor.extractBilingualNames(listOf(Tag("name", "en\bJi Ji")))
        assertEquals("Ji Ji", enOnly.first)
        assertEquals("Ji Ji", enOnly.second)
        assertEquals("Ji Ji", PoiResultItem.formatBilingualPair(enOnly.first, enOnly.second))

        val localAndLangs = MapsforgePoiExtractor.extractBilingualNames(
            listOf(Tag("name", "คาเฟ่\ren\bMountain Coffee\rth\bคาเฟ่"))
        )
        assertEquals("คาเฟ่", localAndLangs.first)
        assertEquals("Mountain Coffee", localAndLangs.second)
        assertEquals("คาเฟ่ (Mountain Coffee)", PoiResultItem.formatBilingualPair(localAndLangs.first, localAndLangs.second))

        val thAndEn = MapsforgePoiExtractor.extractBilingualNames(
            listOf(Tag("name", "th\bอาหาร\ren\bFood stalls"))
        )
        assertEquals("อาหาร", thAndEn.first)
        assertEquals("Food stalls", thAndEn.second)
        assertEquals("อาหาร (Food stalls)", PoiResultItem.formatBilingualPair(thAndEn.first, thAndEn.second))

        assertEquals("Ji Ji", PoiResultItem.formatBilingualPair("en", "Ji Ji"))
        assertEquals("Ji Ji", PoiResultItem.formatBilingualPair("en (Ji Ji)", "Ji Ji"))
        assertEquals("คาเฟ่ (Cafe)", PoiResultItem.formatBilingualPair("คาเฟ่", "Cafe"))
    }

    @Test
    fun testPruneOrphanedManifestFilesAndCleanupStalePartFiles() {
        val tempRoot = Files.createTempDirectory("offline_map_audit_test").toFile()
        try {
            val metaDir = File(tempRoot, "native_packs").apply { mkdirs() }
            val liveFile = File(metaDir, "42.json").apply { writeText("{}") }
            val orphanFile = File(metaDir, "99.json").apply { writeText("{}") }
            val invalidNameFile = File(metaDir, "corrupt.json").apply { writeText("{}") }
            val nonJsonFile = File(metaDir, "99.txt").apply { writeText("keep") }

            val pruned = OfflineMapManager.pruneOrphanedManifestFiles(metaDir, setOf(42L))
            assertEquals(setOf(99L), pruned)
            assertTrue(liveFile.exists())
            assertFalse(orphanFile.exists())
            assertFalse(invalidNameFile.exists())
            assertTrue(nonJsonFile.exists())

            val mapsforgeDir = File(tempRoot, "mapsforge").apply { mkdirs() }
            val nowMs = 1_000_000_000L
            val maxAgeMs = 10L * 60L * 1000L
            val stalePart = File(mapsforgeDir, "thailand.map.part").apply {
                writeText("partial")
                setLastModified(nowMs - maxAgeMs - 5_000L)
            }
            val staleZipPart = File(mapsforgeDir, "slovakia.map.zip.part").apply {
                writeText("partial-zip")
                setLastModified(nowMs - maxAgeMs)
            }
            val staleInFlight = File(mapsforgeDir, "austria.map.unzip.part").apply {
                writeText("inflight")
                setLastModified(nowMs - maxAgeMs - 60_000L)
            }
            val freshPart = File(mapsforgeDir, "czechia.map.part").apply {
                writeText("fresh")
                setLastModified(nowMs - 30_000L)
            }
            val completeMap = File(mapsforgeDir, "thailand.map").apply {
                writeText("complete")
                setLastModified(nowMs - maxAgeMs - 60_000L)
            }

            val deletedCount = OfflineMapManager.cleanupStalePartFilesInDir(
                dir = mapsforgeDir,
                keyPrefix = "mapsforge",
                inFlightKeys = setOf("mapsforge:austria.map"),
                maxAgeMs = maxAgeMs,
                nowMs = nowMs
            )
            assertEquals(2, deletedCount)
            assertFalse(stalePart.exists())
            assertFalse(staleZipPart.exists())
            assertTrue(staleInFlight.exists())
            assertTrue(freshPart.exists())
            assertTrue(completeMap.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun testBackgroundDownloadServiceDoesNotStopBeforeForeground() {
        assertFalse(
            com.motogeek.telemetry.service.BackgroundDownloadService.canStopServiceDirectly(
                hasActiveService = false,
                hasEnteredForeground = false,
                activeJobCount = 0
            )
        )
        assertFalse(
            com.motogeek.telemetry.service.BackgroundDownloadService.canStopServiceDirectly(
                hasActiveService = true,
                hasEnteredForeground = false,
                activeJobCount = 0
            )
        )
        assertFalse(
            com.motogeek.telemetry.service.BackgroundDownloadService.canStopServiceDirectly(
                hasActiveService = true,
                hasEnteredForeground = true,
                activeJobCount = 1
            )
        )
        assertTrue(
            com.motogeek.telemetry.service.BackgroundDownloadService.canStopServiceDirectly(
                hasActiveService = true,
                hasEnteredForeground = true,
                activeJobCount = 0
            )
        )
    }

    @Test
    fun testPersistentStorageNoMediaAndMigration() {
        val root = createTempDir(prefix = "kurve_persist_test_")
        try {
            val legacy = File(root, "legacy").apply { mkdirs() }
            val target = File(root, "target").apply { mkdirs() }
            File(legacy, "sub").mkdirs()
            File(legacy, "sub/a.map").writeText("map-bytes")
            File(legacy, "conflict.map").writeText("old-version")
            File(target, "conflict.map").writeText("newer-version")
            com.motogeek.telemetry.domain.maps.PersistentStorageManager.ensureNoMedia(legacy)
            assertTrue(File(legacy, ".nomedia").exists())

            val migrated = com.motogeek.telemetry.domain.maps.PersistentStorageManager.migrateDirectoryContentsIfNeeded(
                legacyDir = legacy,
                targetDir = target
            )
            assertEquals(1, migrated)
            assertEquals("map-bytes", File(target, "sub/a.map").readText())
            assertEquals("newer-version", File(target, "conflict.map").readText())
            assertFalse(File(legacy, "sub/a.map").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun testResumableFileDownloaderIncrementalRangeAnd416() {
        assertEquals(500L, com.motogeek.telemetry.domain.maps.ResumableFileDownloader.parseContentRangeTotal("bytes 100-199/500"))
        assertEquals(1024L, com.motogeek.telemetry.domain.maps.ResumableFileDownloader.parseContentRangeTotal("bytes */1024"))
        assertEquals(-1L, com.motogeek.telemetry.domain.maps.ResumableFileDownloader.parseContentRangeTotal("invalid"))

        val fullPayload = "PMTiles_HEADER_0123456789_RESUMED_TAIL_END".toByteArray(Charsets.UTF_8)
        val splitOffset = 15
        var attempt = 0
        val octetStream = "application/octet-stream".toMediaType()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                attempt++
                val req = chain.request()
                val rangeHeader = req.header("Range")
                when (attempt) {
                    1 -> {
                        // First attempt returns partial bytes then fails mid-stream via IOException after writing
                        val partial = fullPayload.copyOfRange(0, splitOffset)
                        okhttp3.Response.Builder()
                            .request(req)
                            .protocol(okhttp3.Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("ETag", "\"v1\"")
                            .header("Content-Length", fullPayload.size.toString())
                            .body(
                                object : okhttp3.ResponseBody() {
                                    override fun contentType() = octetStream
                                    override fun contentLength() = fullPayload.size.toLong()
                                    override fun source(): okio.BufferedSource {
                                        val failing = object : okio.Source {
                                            var sent = false
                                            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                                                if (!sent) {
                                                    sent = true
                                                    sink.write(partial)
                                                    return partial.size.toLong()
                                                }
                                                throw java.io.IOException("Simulated mid-stream drop")
                                            }
                                            override fun timeout() = okio.Timeout.NONE
                                            override fun close() {}
                                        }
                                        return failing.buffer()
                                    }
                                }
                            )
                            .build()
                    }
                    2 -> {
                        // Second attempt must send Range: bytes=15- and receive 206 Partial Content
                        assertEquals("bytes=$splitOffset-", rangeHeader)
                        val tail = fullPayload.copyOfRange(splitOffset, fullPayload.size)
                        okhttp3.Response.Builder()
                            .request(req)
                            .protocol(okhttp3.Protocol.HTTP_1_1)
                            .code(206)
                            .message("Partial Content")
                            .header("ETag", "\"v1\"")
                            .header("Content-Range", "bytes $splitOffset-${fullPayload.size - 1}/${fullPayload.size}")
                            .body(tail.toResponseBody(octetStream))
                            .build()
                    }
                    else -> {
                        // Third attempt simulates 416 when partFile is already full length
                        okhttp3.Response.Builder()
                            .request(req)
                            .protocol(okhttp3.Protocol.HTTP_1_1)
                            .code(416)
                            .message("Range Not Satisfiable")
                            .header("Content-Range", "bytes */${fullPayload.size}")
                            .body(ByteArray(0).toResponseBody(octetStream))
                            .build()
                    }
                }
            }
            .build()

        val tempDir = createTempDir(prefix = "kurve_resume_test_")
        try {
            kotlinx.coroutines.runBlocking {
                val partFile = File(tempDir, "test.pmtiles.part")
                val url = "https://example.test/test.pmtiles"

                // Attempt 1 fails mid-stream -> .part and .meta MUST remain on disk!
                var failedAsExpected = false
                try {
                    com.motogeek.telemetry.domain.maps.ResumableFileDownloader.downloadWithResume(
                        httpClient = client,
                        url = url,
                        partFile = partFile,
                        expectedHeaderMagic = "PMTiles"
                    )
                } catch (_: java.io.IOException) {
                    failedAsExpected = true
                }
                assertTrue(failedAsExpected)
                assertTrue(partFile.exists())
                assertEquals(splitOffset.toLong(), partFile.length())
                assertTrue(com.motogeek.telemetry.domain.maps.ResumableFileDownloader.metaFileFor(partFile).exists())

                // Attempt 2 resumes from byte 15 via HTTP 206 and completes full payload!
                val res2 = com.motogeek.telemetry.domain.maps.ResumableFileDownloader.downloadWithResume(
                    httpClient = client,
                    url = url,
                    partFile = partFile,
                    expectedHeaderMagic = "PMTiles"
                )
                assertEquals(splitOffset.toLong(), res2.resumedFromBytes)
                assertEquals(fullPayload.size.toLong(), res2.bytesDownloaded)
                assertArrayEquals(fullPayload, partFile.readBytes())
                assertFalse(com.motogeek.telemetry.domain.maps.ResumableFileDownloader.metaFileFor(partFile).exists())

                // Attempt 3 handles HTTP 416 already-complete cleanly
                val res3 = com.motogeek.telemetry.domain.maps.ResumableFileDownloader.downloadWithResume(
                    httpClient = client,
                    url = url,
                    partFile = partFile,
                    expectedHeaderMagic = "PMTiles"
                )
                assertEquals(fullPayload.size.toLong(), res3.bytesDownloaded)
                assertEquals(fullPayload.size.toLong(), res3.resumedFromBytes)
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testCircularTripDistanceToleranceAndWorthyPoiDetours() {
        // Step 1: X ± 50% distance tolerance
        assertTrue(RoundtripPlannerEngine.isWithinDistanceTolerance(50.0, 100))
        assertTrue(RoundtripPlannerEngine.isWithinDistanceTolerance(100.0, 100))
        assertTrue(RoundtripPlannerEngine.isWithinDistanceTolerance(150.0, 100))
        assertFalse(RoundtripPlannerEngine.isWithinDistanceTolerance(49.0, 100))
        assertFalse(RoundtripPlannerEngine.isWithinDistanceTolerance(151.0, 100))

        // Circular polygon waypoints start and end at exact start spot
        val startLat = 48.1486
        val startLon = 17.1077
        val cwWps = RoundtripPlannerEngine.buildCircularLoopWaypoints(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = 100,
            directionBearingDeg = 45.0,
            clockwise = true
        )
        val ccwWps = RoundtripPlannerEngine.buildCircularLoopWaypoints(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = 100,
            directionBearingDeg = 45.0,
            clockwise = false
        )
        assertEquals(5, cwWps.size) // Start + 3 circular vertices + Return to Start
        assertEquals(startLat, cwWps.first().latitude, 1e-5)
        assertEquals(startLat, cwWps.last().latitude, 1e-5)
        assertTrue(GeoUtils.distanceMeters(cwWps[1].latitude, cwWps[1].longitude, ccwWps[1].latitude, ccwWps[1].longitude) > 5_000.0)

        // Step 2: Worthiness evaluation near route
        val worthyViewpoint = PoiResultItem(
            id = "vp_worthy",
            name = "Kamzík Panorama Viewpoint",
            category = "Viewpoint",
            address = "Bratislava",
            latitude = cwWps[1].latitude + 0.004,
            longitude = cwWps[1].longitude,
            source = PoiLayerSource.OSM_FREE_SEARCH,
            rating = 4.7
        )
        val worthyCastle = PoiResultItem(
            id = "castle_worthy",
            name = "Devín Castle Ruins",
            category = "Sights",
            address = "Devín",
            latitude = cwWps[2].latitude,
            longitude = cwWps[2].longitude + 0.005,
            source = PoiLayerSource.OSM_FREE_SEARCH,
            wikipediaTag = "en:Devín Castle"
        )
        val genericUnnamed = PoiResultItem(
            id = "generic_vp",
            name = "Viewpoint",
            category = "Viewpoint",
            address = "",
            latitude = cwWps[1].latitude,
            longitude = cwWps[1].longitude,
            source = PoiLayerSource.OSM_FREE_SEARCH
        )
        val unworthyFuel = PoiResultItem(
            id = "fuel_1",
            name = "Shell Station",
            category = "Fuel",
            address = "",
            latitude = cwWps[2].latitude,
            longitude = cwWps[2].longitude,
            source = PoiLayerSource.OSM_FREE_SEARCH
        )

        assertTrue(RoundtripPlannerEngine.evaluatePoiWorthiness(worthyViewpoint, 0.5, 4.0).isWorthy)
        assertTrue(RoundtripPlannerEngine.evaluatePoiWorthiness(worthyCastle, 0.6, 4.0).isWorthy)
        assertFalse(RoundtripPlannerEngine.evaluatePoiWorthiness(genericUnnamed, 0.2, 4.0).isWorthy)
        assertFalse(RoundtripPlannerEngine.evaluatePoiWorthiness(unworthyFuel, 0.2, 4.0).isWorthy)
        assertFalse(RoundtripPlannerEngine.evaluatePoiWorthiness(worthyViewpoint, 6.0, 4.0).isWorthy)

        // Step 3: Select worthy POIs along circular polyline and insert as short detours
        val syntheticCircle = cwWps.map { RoutePoint(it.latitude, it.longitude) }
        val selected = RoundtripPlannerEngine.selectWorthyRouteDetourPois(
            routePoints = syntheticCircle,
            routeDistanceKm = 100.0,
            startLat = startLat,
            startLon = startLon,
            candidates = listOf(worthyCastle, genericUnnamed, unworthyFuel, worthyViewpoint),
            maxCorridorKm = 4.0,
            maxStops = 2
        )
        assertEquals(2, selected.size)
        // Must be ordered along route progression: viewpoint (near wp1) before castle (near wp2)
        assertEquals("vp_worthy", selected[0].first.id)
        assertEquals("castle_worthy", selected[1].first.id)

        val mergedWps = RoundtripPlannerEngine.insertDetourPoisIntoCircularWaypoints(
            baseWaypoints = cwWps,
            routePoints = syntheticCircle,
            detourPoisWithIndex = selected
        )
        assertEquals("Start", mergedWps.first().name)
        assertEquals("Return to Start", mergedWps.last().name)
        assertTrue(mergedWps.any { it.name == "Kamzík Panorama Viewpoint" && !it.isShapingPoint })
        assertTrue(mergedWps.any { it.name == "Devín Castle Ruins" && !it.isShapingPoint })
    }

    @Test
    fun testCrashDetectorExpiresStaleImpactAfter60SecondsAtLowSpeed() {
        val crash = CrashDetector()
        // 5G pothole spike while riding at 40 km/h
        assertFalse(crash.processSample(1_000L, 50.0, 0.0, 0.0, 40.0))

        // Rider stays below 10 km/h (e.g. rolling slowly to a red light) past 60s expiry
        assertFalse(crash.processSample(30_000L, 0.0, 0.0, 9.8, 5.0))
        assertFalse(crash.processSample(62_000L, 0.0, 0.0, 9.8, 0.0))

        // Even after waiting >15s completely still at 0 km/h, stale impact must NOT trigger
        assertFalse(crash.processSample(70_000L, 0.0, 0.0, 9.8, 0.0))
        assertFalse(crash.processSample(80_000L, 0.0, 0.0, 9.8, 0.0))
        assertFalse(crash.isCrashTriggered)

        // A fresh 5G impact followed by 15s stillness must still trigger normally
        assertFalse(crash.processSample(90_000L, 50.0, 0.0, 0.0, 45.0))
        assertFalse(crash.processSample(90_050L, 0.0, 0.0, 9.8, 0.0))
        assertTrue(crash.processSample(106_000L, 0.0, 0.0, 9.8, 0.0))
        assertTrue(crash.isCrashTriggered)
    }

    @Test
    fun testMotorcycleSensorFusionEngineDecaysStaleGpsSpeedAfter10Seconds() {
        val engine = MotorcycleSensorFusionEngine { }
        engine.setVehicleProfile("MOTO_ROAD")

        var tsNanos = 1_000_000_000L
        var wallMs = 1_700_000_000_000L
        for (i in 0..160) {
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, 0.0, wallMs)
            tsNanos += 10_000_000L
            wallMs += 10L
        }
        engine.calibrateManualZero()

        // Fresh GPS fix at 25 m/s (90 km/h)
        engine.processGps(wallMs, 25.0, true, 90.0, true, 48.2, 17.2)
        assertEquals(90.0, engine.currentSpeedKmh, 0.1)

        // Within 10s window, yaw produces kinematic lateral G using active GPS speed (let 3.5 Hz filter settle)
        for (i in 0 until 30) {
            wallMs += 10L
            tsNanos += 10_000_000L
            engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, -0.35, wallMs)
        }
        assertEquals(90.0, engine.currentSpeedKmh, 0.1)
        assertTrue("Active GPS must produce lateral G, was ${engine.currentLateralG}", kotlin.math.abs(engine.currentLateralG) > 0.5)

        // Advance > 10_000 ms without any GPS fix -> speed and lateral G must decay to 0.0
        wallMs += 10_500L // total 10_800 ms since last GPS update
        tsNanos += 10_500_000_000L
        engine.processImu(tsNanos, 0.0, 0.0, 9.80665, 0.0, 0.0, -0.35, wallMs)
        assertEquals(0.0, engine.currentSpeedKmh, 0.001)
        assertEquals(0.0, engine.currentLateralG, 0.001)

        // Fresh GPS fix restores speed
        engine.processGps(wallMs, 15.0, true, 90.0, true, 48.201, 17.201)
        assertEquals(54.0, engine.currentSpeedKmh, 0.1)
    }

    @Test
    fun testEvaluatePoiWorthinessAllowsAtmosphereAndHospitalityScenicPois() {
        val atmosphereViewpoint = PoiResultItem(
            id = "poi_atmosphere",
            name = "Atmosphere Panorama Viewpoint",
            category = "Viewpoint",
            address = "Bratislava",
            latitude = 48.18,
            longitude = 17.11,
            source = PoiLayerSource.OSM_FREE_SEARCH,
            rating = 4.6
        )
        val hospitalityCastle = PoiResultItem(
            id = "poi_hospitality",
            name = "Hospitality Heritage Castle",
            category = "Sights",
            address = "Carpathians",
            latitude = 48.22,
            longitude = 17.18,
            source = PoiLayerSource.OSM_FREE_SEARCH,
            wikipediaTag = "en:Hospitality_Castle"
        )
        val actualAtm = PoiResultItem(
            id = "poi_atm",
            name = "City ATM",
            category = "ATM",
            address = "Center",
            latitude = 48.15,
            longitude = 17.12,
            source = PoiLayerSource.OSM_FREE_SEARCH
        )
        val actualHospital = PoiResultItem(
            id = "poi_hospital",
            name = "Regional Hospital",
            category = "Hospital",
            address = "Center",
            latitude = 48.16,
            longitude = 17.13,
            source = PoiLayerSource.OSM_FREE_SEARCH
        )

        assertTrue(RoundtripPlannerEngine.evaluatePoiWorthiness(atmosphereViewpoint, 0.5, 4.0).isWorthy)
        assertTrue(RoundtripPlannerEngine.evaluatePoiWorthiness(hospitalityCastle, 0.6, 4.0).isWorthy)
        assertFalse(RoundtripPlannerEngine.evaluatePoiWorthiness(actualAtm, 0.2, 4.0).isWorthy)
        assertFalse(RoundtripPlannerEngine.evaluatePoiWorthiness(actualHospital, 0.2, 4.0).isWorthy)
    }

    @Test
    fun testSmall25KmLoopRetainsShapingPointsAndPreservesOrderOnDetourInsert() {
        val startLat = 48.1486
        val startLon = 17.1077
        val smallWps = RoundtripPlannerEngine.buildCircularLoopWaypoints(
            startLat = startLat,
            startLon = startLon,
            targetDistanceKm = 25,
            directionBearingDeg = 45.0,
            clockwise = true
        )
        assertEquals(5, smallWps.size)
        val syntheticRoute = smallWps.map { RoutePoint(it.latitude, it.longitude) }

        // Midpoint between Loop Point 1 and Loop Point 2 (~2.1 km from each on a 25 km loop):
        // scaled drop radius (~1.04 km) must NOT drop either shaping point.
        val midLat = (smallWps[1].latitude + smallWps[2].latitude) / 2.0
        val midLon = (smallWps[1].longitude + smallWps[2].longitude) / 2.0
        val midPoi = PoiResultItem(
            id = "mid_scenic",
            name = "Mid Loop Viewpoint",
            category = "Viewpoint",
            address = "",
            latitude = midLat,
            longitude = midLon,
            source = PoiLayerSource.OSM_FREE_SEARCH,
            rating = 4.7
        )
        val midMerged = RoundtripPlannerEngine.insertDetourPoisIntoCircularWaypoints(
            baseWaypoints = smallWps,
            routePoints = syntheticRoute,
            detourPoisWithIndex = listOf(midPoi to 1)
        )
        assertEquals("Start", midMerged.first().name)
        assertEquals("Return to Start", midMerged.last().name)
        assertEquals(3, midMerged.count { it.isShapingPoint })
        assertTrue(midMerged.any { it.name == "Mid Loop Viewpoint" && !it.isShapingPoint })

        // POI close to Loop Point 1 (~0.3 km away) drops only Loop Point 1 and retains Loop Points 2 & 3
        val nearWp1Poi = PoiResultItem(
            id = "near_wp1",
            name = "Forest Lookout",
            category = "Viewpoint",
            address = "",
            latitude = smallWps[1].latitude + 0.0025,
            longitude = smallWps[1].longitude,
            source = PoiLayerSource.OSM_FREE_SEARCH,
            rating = 4.8
        )
        val nearMerged = RoundtripPlannerEngine.insertDetourPoisIntoCircularWaypoints(
            baseWaypoints = smallWps,
            routePoints = syntheticRoute,
            detourPoisWithIndex = listOf(nearWp1Poi to 1)
        )
        assertEquals(2, nearMerged.count { it.isShapingPoint })
        assertTrue(nearMerged.any { it.name == "Loop Point 2" })
        assertTrue(nearMerged.any { it.name == "Loop Point 3" })

        // Even with start/return overlap near Loop Point 1, shaping points preserve monotonic order
        val overlappedRoute = listOf(
            RoutePoint(smallWps[0].latitude, smallWps[0].longitude),
            RoutePoint(smallWps[1].latitude + 0.001, smallWps[1].longitude),
            RoutePoint(smallWps[2].latitude, smallWps[2].longitude),
            RoutePoint(smallWps[3].latitude, smallWps[3].longitude),
            RoutePoint(smallWps[1].latitude, smallWps[1].longitude), // return leg swings right over Loop Point 1
            RoutePoint(smallWps[4].latitude, smallWps[4].longitude)
        )
        val ordered = RoundtripPlannerEngine.insertDetourPoisIntoCircularWaypoints(
            baseWaypoints = smallWps,
            routePoints = overlappedRoute,
            detourPoisWithIndex = listOf(midPoi to 2)
        )
        val shapingNames = ordered.filter { it.isShapingPoint }.map { it.name }
        assertEquals(listOf("Loop Point 1", "Loop Point 2", "Loop Point 3"), shapingNames)
    }

    @Test
    fun testStopInsertionPlannerNeverPlacesStopAfterDestination() {
        val navWps = listOf(
            NavWaypointState("w0", 48.0, 17.0, "Start", isReached = true),
            NavWaypointState("w1", 48.1, 17.0, "Mid"),
            NavWaypointState("w2", 48.2, 17.0, "End")
        )
        // Stop located slightly beyond End (w2): OPTIMAL_DETOUR must still insert BEFORE End
        val pastEndStop = NavWaypointState("stop_past_end", 48.205, 17.0, "Cafe Past End")

        val optimal = StopInsertionPlanner.insertStop(
            waypoints = navWps,
            currentIndex = 1,
            newStop = pastEndStop,
            strategy = StopInsertStrategy.OPTIMAL_DETOUR,
            currentLat = 48.05,
            currentLon = 17.0
        )
        assertEquals("w2", optimal.last().id)
        assertEquals("stop_past_end", optimal[optimal.size - 2].id)

        val atLastOptimal = StopInsertionPlanner.insertStop(
            waypoints = navWps,
            currentIndex = 2,
            newStop = pastEndStop,
            strategy = StopInsertStrategy.OPTIMAL_DETOUR,
            currentLat = 48.15,
            currentLon = 17.0
        )
        assertEquals("w2", atLastOptimal.last().id)
        assertEquals("stop_past_end", atLastOptimal[atLastOptimal.size - 2].id)

        val outOfBoundsNext = StopInsertionPlanner.insertStop(
            waypoints = navWps,
            currentIndex = 10,
            newStop = pastEndStop,
            strategy = StopInsertStrategy.INSERT_NEXT
        )
        assertEquals("w2", outOfBoundsNext.last().id)
        assertEquals("stop_past_end", outOfBoundsNext[outOfBoundsNext.size - 2].id)
    }
}
