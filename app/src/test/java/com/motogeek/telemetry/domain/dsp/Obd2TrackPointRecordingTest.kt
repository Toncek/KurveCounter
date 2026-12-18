package com.motogeek.telemetry.domain.dsp

import com.motogeek.telemetry.data.local.TelemetryTrackPointEntity
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Obd2TrackPointRecordingTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun legacyConstructorDefaultsAllObdFieldsToNull() {
        val point = TelemetryTrackPointEntity(
            pointId = 10L,
            rideId = 42L,
            timestampMs = 1_700_000_000_000L,
            latitude = 48.1486,
            longitude = 17.1077,
            speedKmh = 84.5,
            leanAngleDeg = 22.3,
            longitudinalG = 0.15,
            lateralG = 0.41,
            altitudeMeters = 215.0
        )

        assertNull(point.engineRpm)
        assertNull(point.throttlePct)
        assertNull(point.coolantTempC)
        assertNull(point.estimatedGear)
        assertNull(point.batteryVoltageV)
    }

    @Test
    fun fullObdPopulationAndJsonRoundTripPreservesAllFields() {
        val point = TelemetryTrackPointEntity(
            pointId = 11L,
            rideId = 42L,
            timestampMs = 1_700_000_001_000L,
            latitude = 48.1501,
            longitude = 17.1099,
            speedKmh = 102.4,
            leanAngleDeg = -31.8,
            longitudinalG = 0.28,
            lateralG = -0.62,
            altitudeMeters = 240.5,
            engineRpm = 6450,
            throttlePct = 47.5,
            coolantTempC = 86.0,
            estimatedGear = "4",
            batteryVoltageV = 14.2
        )

        val encoded = json.encodeToString(point)
        val decoded = json.decodeFromString<TelemetryTrackPointEntity>(encoded)

        assertEquals(point, decoded)
        assertEquals(6450, decoded.engineRpm)
        assertEquals(47.5, decoded.throttlePct!!, 1e-6)
        assertEquals(86.0, decoded.coolantTempC!!, 1e-6)
        assertEquals("4", decoded.estimatedGear)
        assertEquals(14.2, decoded.batteryVoltageV!!, 1e-6)
    }

    @Test
    fun legacyJsonWithoutObdKeysDeserializesCleanly() {
        val legacyJson = """
            {
              "pointId": 7,
              "rideId": 99,
              "timestampMs": 1700000123456,
              "latitude": 48.2000,
              "longitude": 17.1500,
              "speedKmh": 65.0,
              "leanAngleDeg": 12.5,
              "longitudinalG": -0.1,
              "lateralG": 0.22,
              "altitudeMeters": 180.0
            }
        """.trimIndent()

        val decodedDefault = Json.decodeFromString<TelemetryTrackPointEntity>(legacyJson)
        val decodedLenient = json.decodeFromString<TelemetryTrackPointEntity>(legacyJson)

        assertEquals(decodedDefault, decodedLenient)
        assertEquals(7L, decodedDefault.pointId)
        assertEquals(99L, decodedDefault.rideId)
        assertEquals(65.0, decodedDefault.speedKmh, 1e-6)
        assertNull(decodedDefault.engineRpm)
        assertNull(decodedDefault.throttlePct)
        assertNull(decodedDefault.coolantTempC)
        assertNull(decodedDefault.estimatedGear)
        assertNull(decodedDefault.batteryVoltageV)
    }
}
