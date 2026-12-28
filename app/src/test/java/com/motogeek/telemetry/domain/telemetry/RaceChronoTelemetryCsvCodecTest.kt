package com.motogeek.telemetry.domain.telemetry

import com.motogeek.telemetry.data.local.RideSessionEntity
import com.motogeek.telemetry.data.local.TelemetryTrackPointEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale
import kotlin.math.hypot

class RaceChronoTelemetryCsvCodecTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleRide(name: String? = "Alpine Pass & Switchbacks"): RideSessionEntity = RideSessionEntity(
        rideId = 77L,
        motorcycleId = "suzuki_vstrom_800de",
        startTimeEpochMs = 1_715_335_200_000L, // 2024-05-10T10:00:00Z
        endTimeEpochMs = 1_715_338_800_000L,
        distanceKm = 25.4,
        avgSpeedKmh = 72.0,
        maxSpeedKmh = 128.0,
        maxLeanLeftDeg = 41.0,
        maxLeanRightDeg = 43.0,
        maxLateralG = 0.95,
        maxBrakingG = -0.72,
        maxAccelG = 0.51,
        totalCornersCount = 12,
        leftCornersCount = 6,
        rightCornersCount = 6,
        maxTurnInRateDegPerSec = 55.0,
        trailBrakingScorePct = 78.0,
        avgCornerScore = 84.0,
        elevationGainMeters = 420.0,
        ridingStyleBadge = "TECHNICIAN",
        name = name
    )

    private fun parseCsvRow(line: String): List<String> {
        val cells = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (inQuotes) {
                if (ch == '"' && i + 1 < line.length && line[i + 1] == '"') {
                    current.append('"')
                    i++
                } else if (ch == '"') {
                    inQuotes = false
                } else {
                    current.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        cells.add(current.toString())
                        current.setLength(0)
                    }
                    else -> current.append(ch)
                }
            }
            i++
        }
        cells.add(current.toString())
        return cells
    }

    @Test
    fun encodeRideToCsv_emitsRaceChronoV3MetadataAndMatchingColumnCounts() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale("sk", "SK"))

            val ride = sampleRide(name = "Pezinska Baba, Fast Run")
            val points = listOf(
                TelemetryTrackPointEntity(
                    pointId = 1L,
                    rideId = 77L,
                    timestampMs = 1_715_335_200_000L,
                    latitude = 48.331200,
                    longitude = 17.185600,
                    speedKmh = 72.0,
                    leanAngleDeg = -22.5,
                    longitudinalG = -0.35,
                    lateralG = -0.45,
                    altitudeMeters = 340.5
                ),
                // Invalid (0,0) coordinate must be filtered out
                TelemetryTrackPointEntity(
                    pointId = 2L,
                    rideId = 77L,
                    timestampMs = 1_715_335_201_000L,
                    latitude = 0.0,
                    longitude = 0.0,
                    speedKmh = 80.0,
                    leanAngleDeg = 0.0,
                    longitudinalG = 0.0,
                    lateralG = 0.0,
                    altitudeMeters = 341.0
                ),
                TelemetryTrackPointEntity(
                    pointId = 3L,
                    rideId = 77L,
                    timestampMs = 1_715_335_202_000L,
                    latitude = 48.332500,
                    longitude = 17.187200,
                    speedKmh = 90.0,
                    leanAngleDeg = 34.0,
                    longitudinalG = 0.25,
                    lateralG = 0.68,
                    altitudeMeters = 352.25
                )
            )

            val csv = RaceChronoTelemetryCsvCodec.encodeRideToCsv(
                ride = ride,
                trackPoints = points,
                bikeName = "Suzuki V-Strom 800DE"
            )

            val lines = csv.trimEnd('\n').split('\n')
            assertEquals("This file is created using KurveCounter (RaceChrono v3 compatible CSV)", lines[0])
            assertEquals("Format,3", lines[1])
            assertEquals("Session title,\"Pezinska Baba, Fast Run\"", lines[2])
            assertEquals("Session type,Ride", lines[3])
            assertEquals("Track name,Suzuki V-Strom 800DE", lines[4])
            assertEquals("Created,2024-05-10T10:00:00Z", lines[5])
            assertEquals("Note,GPS + IMU lean/braking + OBD-II telemetry", lines[6])
            assertEquals("", lines[7])
            assertEquals(RaceChronoTelemetryCsvCodec.COLUMN_HEADER, lines[8])
            assertEquals(RaceChronoTelemetryCsvCodec.UNITS_HEADER, lines[9])

            val headerCols = parseCsvRow(lines[8])
            val unitCols = parseCsvRow(lines[9])
            assertEquals(31, headerCols.size)
            assertEquals(headerCols.size, unitCols.size)

            // 2 valid points -> lines[10] and lines[11]
            assertEquals(12, lines.size)
            for (rowIndex in 10..11) {
                val rowCols = parseCsvRow(lines[rowIndex])
                assertEquals("Row $rowIndex column count mismatch", headerCols.size, rowCols.size)
            }
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun encodeRideToCsv_computesBrakingGAccelGCombinedGAndSignedLean() {
        val ride = sampleRide()
        val points = listOf(
            TelemetryTrackPointEntity(
                pointId = 1L,
                rideId = 77L,
                timestampMs = 1_715_335_200_000L,
                latitude = 48.331200,
                longitude = 17.185600,
                speedKmh = 90.0,
                leanAngleDeg = -34.5,
                longitudinalG = -0.65,
                lateralG = -0.80,
                altitudeMeters = 300.0
            ),
            TelemetryTrackPointEntity(
                pointId = 2L,
                rideId = 77L,
                timestampMs = 1_715_335_201_000L,
                latitude = 48.332000,
                longitude = 17.186500,
                speedKmh = 108.0,
                leanAngleDeg = 28.4,
                longitudinalG = 0.42,
                lateralG = 0.55,
                altitudeMeters = 305.0
            ),
            TelemetryTrackPointEntity(
                pointId = 3L,
                rideId = 77L,
                timestampMs = 1_715_335_202_000L,
                latitude = 48.332800,
                longitude = 17.187400,
                speedKmh = 108.0,
                leanAngleDeg = 0.0,
                longitudinalG = 0.0,
                lateralG = 0.0,
                altitudeMeters = 305.0
            )
        )

        val csv = RaceChronoTelemetryCsvCodec.encodeRideToCsv(ride, points, "MT-09")
        assertFalse(csv.contains("-0.000"))

        val lines = csv.trimEnd('\n').split('\n')
        val cols = parseCsvRow(lines[8]).withIndex().associate { it.value to it.index }

        val brakingRow = parseCsvRow(lines[10])
        assertEquals(25.0, brakingRow[cols.getValue("speed")].toDouble(), 1e-3)
        assertEquals(90.0, brakingRow[cols.getValue("speed_kmh")].toDouble(), 1e-2)
        assertEquals(-34.5, brakingRow[cols.getValue("lean_angle")].toDouble(), 1e-2)
        assertEquals(-0.65, brakingRow[cols.getValue("longitudinal_acc")].toDouble(), 1e-3)
        assertEquals(0.65, brakingRow[cols.getValue("braking_g")].toDouble(), 1e-3)
        assertEquals(0.0, brakingRow[cols.getValue("accel_g")].toDouble(), 1e-3)
        assertEquals(hypot(-0.80, -0.65), brakingRow[cols.getValue("combined_acc")].toDouble(), 1e-3)

        val accelRow = parseCsvRow(lines[11])
        assertEquals(30.0, accelRow[cols.getValue("speed")].toDouble(), 1e-3)
        assertEquals(28.4, accelRow[cols.getValue("lean_angle")].toDouble(), 1e-2)
        assertEquals(0.0, accelRow[cols.getValue("braking_g")].toDouble(), 1e-3)
        assertEquals(0.42, accelRow[cols.getValue("accel_g")].toDouble(), 1e-3)
        assertEquals(hypot(0.55, 0.42), accelRow[cols.getValue("combined_acc")].toDouble(), 1e-3)

        val coastRow = parseCsvRow(lines[12])
        assertEquals("0.000", coastRow[cols.getValue("braking_g")])
        assertEquals("0.000", coastRow[cols.getValue("accel_g")])
    }

    @Test
    fun encodeRideToCsv_obdFieldsPopulatedAndNullSafeWithoutNullOrNaNStrings() {
        val ride = sampleRide()
        val points = listOf(
            TelemetryTrackPointEntity(
                pointId = 1L,
                rideId = 77L,
                timestampMs = 1_715_335_200_000L,
                latitude = 48.331200,
                longitude = 17.185600,
                speedKmh = 98.5,
                leanAngleDeg = -18.2,
                longitudinalG = 0.15,
                lateralG = -0.32,
                altitudeMeters = 310.0,
                engineRpm = 7250,
                throttlePct = 62.4,
                coolantTempC = 88.5,
                estimatedGear = "4",
                batteryVoltageV = 14.15,
                engineLoadPct = 71.2,
                intakeAirTempC = 26.8,
                ecuSpeedKmh = 97,
                headingDeg = 142.35
            ),
            TelemetryTrackPointEntity(
                pointId = 2L,
                rideId = 77L,
                timestampMs = 1_715_335_201_000L,
                latitude = 48.332000,
                longitude = 17.186500,
                speedKmh = Double.NaN,
                leanAngleDeg = Double.NaN,
                longitudinalG = Double.NaN,
                lateralG = Double.NaN,
                altitudeMeters = Double.NaN,
                engineRpm = null,
                throttlePct = Double.NaN,
                coolantTempC = null,
                estimatedGear = null,
                batteryVoltageV = null,
                engineLoadPct = null,
                intakeAirTempC = Double.POSITIVE_INFINITY,
                ecuSpeedKmh = null,
                headingDeg = null
            )
        )

        val csv = RaceChronoTelemetryCsvCodec.encodeRideToCsv(ride, points)
        assertFalse(csv.contains("null", ignoreCase = true))
        assertFalse(csv.contains("NaN", ignoreCase = true))
        assertFalse(csv.contains("Infinity", ignoreCase = true))

        val lines = csv.trimEnd('\n').split('\n')
        val cols = parseCsvRow(lines[8]).withIndex().associate { it.value to it.index }

        val populatedRow = parseCsvRow(lines[10])
        assertEquals("142.35", populatedRow[cols.getValue("bearing")])
        assertEquals("7250", populatedRow[cols.getValue("rpm")])
        assertEquals("62.4", populatedRow[cols.getValue("throttle_pos")])
        assertEquals("71.2", populatedRow[cols.getValue("engine_load")])
        assertEquals("4", populatedRow[cols.getValue("gear")])
        assertEquals("97", populatedRow[cols.getValue("obd_speed")])
        assertEquals("88.5", populatedRow[cols.getValue("coolant_temp")])
        assertEquals("26.8", populatedRow[cols.getValue("intake_temp")])
        assertEquals("14.15", populatedRow[cols.getValue("battery_voltage")])

        val nullRow = parseCsvRow(lines[11])
        assertEquals("", nullRow[cols.getValue("altitude")])
        assertEquals("", nullRow[cols.getValue("rpm")])
        assertEquals("", nullRow[cols.getValue("throttle_pos")])
        assertEquals("", nullRow[cols.getValue("engine_load")])
        assertEquals("", nullRow[cols.getValue("gear")])
        assertEquals("", nullRow[cols.getValue("obd_speed")])
        assertEquals("", nullRow[cols.getValue("coolant_temp")])
        assertEquals("", nullRow[cols.getValue("intake_temp")])
        assertEquals("", nullRow[cols.getValue("battery_voltage")])
    }

    @Test
    fun encodeRideToCsv_monotonicCumulativeDistanceAndElapsedTime() {
        val ride = sampleRide()
        val points = listOf(
            TelemetryTrackPointEntity(1L, 77L, 1_715_335_200_000L, 48.148600, 17.107700, 60.0, 0.0, 0.0, 0.0, 150.0),
            TelemetryTrackPointEntity(2L, 77L, 1_715_335_202_000L, 48.149000, 17.108200, 65.0, 10.0, 0.1, 0.2, 151.0),
            TelemetryTrackPointEntity(3L, 77L, 1_715_335_204_500L, 48.149500, 17.108900, 70.0, 15.0, 0.1, 0.3, 153.0),
            TelemetryTrackPointEntity(4L, 77L, 1_715_335_207_000L, 48.150200, 17.109800, 75.0, 5.0, 0.05, 0.1, 155.0)
        )

        val csv = RaceChronoTelemetryCsvCodec.encodeRideToCsv(ride, points)
        val lines = csv.trimEnd('\n').split('\n')
        val cols = parseCsvRow(lines[8]).withIndex().associate { it.value to it.index }

        val distances = (10..13).map { parseCsvRow(lines[it])[cols.getValue("distance_traveled")].toDouble() }
        val elapsedTimes = (10..13).map { parseCsvRow(lines[it])[cols.getValue("elapsed_time")].toDouble() }

        assertEquals(0.0, distances.first(), 1e-6)
        assertEquals(0.0, elapsedTimes.first(), 1e-6)
        assertEquals(7.0, elapsedTimes.last(), 1e-3)

        for (i in 1 until distances.size) {
            assertTrue("Distance must be strictly monotonic at $i", distances[i] > distances[i - 1])
            assertTrue("Elapsed time must be strictly monotonic at $i", elapsedTimes[i] > elapsedTimes[i - 1])
        }
    }

    @Test
    fun buildExportFileName_andWriteRideCsvAtomically() {
        val ride = sampleRide(name = "Stelvio Pass / North Face: 2024!")
        val fileName = RaceChronoTelemetryCsvCodec.buildExportFileName(
            ride = ride,
            bikeName = "Yamaha MT-09 SP",
            extension = "csv"
        )

        assertTrue(fileName.endsWith(".csv"))
        assertTrue(fileName.contains("20240510_100000"))
        assertFalse(fileName.contains('/'))
        assertFalse(fileName.contains(':'))
        assertFalse(fileName.contains(' '))

        val outDir = tempFolder.newFolder("racechrono_exports")
        val content1 = "Format,3\ninitial\n"
        val file1 = RaceChronoTelemetryCsvCodec.writeRideCsvAtomically(outDir, fileName, content1)
        assertTrue(file1.exists())
        assertEquals(content1, file1.readText(Charsets.UTF_8))
        assertFalse(java.io.File(outDir, "$fileName.tmp").exists())

        val content2 = "Format,3\nupdated\n"
        val file2 = RaceChronoTelemetryCsvCodec.writeRideCsvAtomically(outDir, fileName, content2)
        assertEquals(file1.absolutePath, file2.absolutePath)
        assertEquals(content2, file2.readText(Charsets.UTF_8))
        assertFalse(java.io.File(outDir, "$fileName.tmp").exists())
    }

    @Test
    fun gpxRoundTrip_preservesAllNineOptionalTelemetryFieldsAndBrakingG() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale("sk", "SK"))

            val ride = sampleRide()
            val fullPoint = TelemetryTrackPointEntity(
                pointId = 1L,
                rideId = 77L,
                timestampMs = 1_715_335_200_000L,
                latitude = 48.331200,
                longitude = 17.185600,
                speedKmh = 104.5,
                leanAngleDeg = -37.25,
                longitudinalG = -0.58,
                lateralG = -0.91,
                altitudeMeters = 412.5,
                engineRpm = 8420,
                throttlePct = 12.5,
                coolantTempC = 91.25,
                estimatedGear = "3",
                batteryVoltageV = 14.32,
                engineLoadPct = 38.75,
                intakeAirTempC = 24.5,
                ecuSpeedKmh = 103,
                headingDeg = 273.45
            )
            val barePoint = TelemetryTrackPointEntity(
                pointId = 2L,
                rideId = 77L,
                timestampMs = 1_715_335_201_000L,
                latitude = 48.332400,
                longitude = 17.187000,
                speedKmh = 115.0,
                leanAngleDeg = 18.0,
                longitudinalG = 0.34,
                lateralG = 0.42,
                altitudeMeters = 415.0
            )

            val gpxXml = GpxTelemetryCodec.encodeRideToGpx(
                ride = ride,
                trackPoints = listOf(fullPoint, barePoint),
                bikeName = "Suzuki V-Strom 800DE"
            )

            assertTrue(gpxXml.contains("<kurve:brakingG>0.580</kurve:brakingG>"))
            assertTrue(gpxXml.contains("<kurve:brakingG>0.000</kurve:brakingG>"))
            assertTrue(gpxXml.contains("<kurve:headingDeg>273.45</kurve:headingDeg>"))
            assertTrue(gpxXml.contains("<kurve:engineRpm>8420</kurve:engineRpm>"))
            assertTrue(gpxXml.contains("<kurve:throttlePct>12.50</kurve:throttlePct>"))
            assertTrue(gpxXml.contains("<kurve:engineLoadPct>38.75</kurve:engineLoadPct>"))
            assertTrue(gpxXml.contains("<kurve:coolantTempC>91.25</kurve:coolantTempC>"))
            assertTrue(gpxXml.contains("<kurve:intakeAirTempC>24.50</kurve:intakeAirTempC>"))
            assertTrue(gpxXml.contains("<kurve:estimatedGear>3</kurve:estimatedGear>"))
            assertTrue(gpxXml.contains("<kurve:ecuSpeedKmh>103</kurve:ecuSpeedKmh>"))
            assertTrue(gpxXml.contains("<kurve:batteryVoltageV>14.32</kurve:batteryVoltageV>"))

            val parsed = GpxTelemetryCodec.parseGpxToRide(
                gpxXml = gpxXml,
                motorcycleId = ride.motorcycleId
            )

            assertEquals(2, parsed.trackPoints.size)
            val rtFull = parsed.trackPoints[0]
            assertEquals(273.45, rtFull.headingDeg!!, 1e-2)
            assertEquals(8420, rtFull.engineRpm)
            assertEquals(12.5, rtFull.throttlePct!!, 1e-2)
            assertEquals(38.75, rtFull.engineLoadPct!!, 1e-2)
            assertEquals(91.25, rtFull.coolantTempC!!, 1e-2)
            assertEquals(24.5, rtFull.intakeAirTempC!!, 1e-2)
            assertEquals("3", rtFull.estimatedGear)
            assertEquals(103, rtFull.ecuSpeedKmh)
            assertEquals(14.32, rtFull.batteryVoltageV!!, 1e-2)
            assertEquals(-0.58, rtFull.longitudinalG, 1e-3)

            val rtBare = parsed.trackPoints[1]
            assertNull(rtBare.headingDeg)
            assertNull(rtBare.engineRpm)
            assertNull(rtBare.throttlePct)
            assertNull(rtBare.engineLoadPct)
            assertNull(rtBare.coolantTempC)
            assertNull(rtBare.intakeAirTempC)
            assertNull(rtBare.estimatedGear)
            assertNull(rtBare.ecuSpeedKmh)
            assertNull(rtBare.batteryVoltageV)
            assertEquals(0.34, rtBare.longitudinalG, 1e-3)
        } finally {
            Locale.setDefault(originalLocale)
        }
    }
}
