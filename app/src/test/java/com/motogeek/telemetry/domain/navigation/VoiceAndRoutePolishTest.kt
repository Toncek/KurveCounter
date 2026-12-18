package com.motogeek.telemetry.domain.navigation

import com.motogeek.telemetry.domain.routing.ComputedRoute
import com.motogeek.telemetry.domain.routing.MapRoutePreviewSession
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.domain.routing.RouteTerrainType
import com.motogeek.telemetry.domain.routing.RouteWaypoint
import com.motogeek.telemetry.domain.routing.SavedRouteHelper
import com.motogeek.telemetry.worker.AutoWifiOfflineSyncPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceAndRoutePolishTest {

    @Test
    fun voiceSpeechTimingPolicy_computesExpectedPrerollMs() {
        assertEquals(
            450L,
            VoiceSpeechTimingPolicy.computePrerollMs(
                wasAudioFocused = false,
                isExternalAudioOutput = true,
                isCarSessionActive = false
            )
        )
        assertEquals(
            450L,
            VoiceSpeechTimingPolicy.computePrerollMs(
                wasAudioFocused = false,
                isExternalAudioOutput = false,
                isCarSessionActive = true
            )
        )
        assertEquals(
            280L,
            VoiceSpeechTimingPolicy.computePrerollMs(
                wasAudioFocused = true,
                isExternalAudioOutput = true,
                isCarSessionActive = false
            )
        )
        assertEquals(
            280L,
            VoiceSpeechTimingPolicy.computePrerollMs(
                wasAudioFocused = true,
                isExternalAudioOutput = false,
                isCarSessionActive = true
            )
        )
        assertEquals(
            120L,
            VoiceSpeechTimingPolicy.computePrerollMs(
                wasAudioFocused = true,
                isExternalAudioOutput = false,
                isCarSessionActive = false
            )
        )
    }

    @Test
    fun savedRouteHelper_prepareRouteForSave_reencodesUpdatedPointsAndHonorsIdOverride() {
        val oldPoints = listOf(
            RoutePoint(48.1486, 17.1077),
            RoutePoint(48.3064, 18.0764)
        )
        val oldPolyline = PolylineCodec.encode(oldPoints)

        val updatedPoints = listOf(
            RoutePoint(48.5000, 18.1000),
            RoutePoint(48.5500, 18.1500),
            RoutePoint(48.6200, 18.2300)
        )
        val expectedNewPolyline = PolylineCodec.encode(updatedPoints)

        val raw = ComputedRoute(
            routeId = "original-route-id",
            name = "Old Name",
            profileCode = "MOTO_TWISTY",
            waypoints = listOf(
                RouteWaypoint("wp1", 48.5000, 18.1000, "Start"),
                RouteWaypoint("wp2", 48.6200, 18.2300, "End")
            ),
            points = updatedPoints,
            distanceMeters = 24_500.0,
            durationSeconds = 1_500L,
            elevationGainMeters = 320.0,
            encodedPolyline = oldPolyline
        )

        val prepared = SavedRouteHelper.prepareRouteForSave(
            route = raw,
            name = "Refined Pass Route",
            routeIdOverride = "override-route-42"
        )

        assertEquals("override-route-42", prepared.routeId)
        assertEquals("Refined Pass Route", prepared.name)
        assertNotEquals(oldPolyline, prepared.encodedPolyline)
        assertEquals(expectedNewPolyline, prepared.encodedPolyline)
        assertEquals(3, PolylineCodec.decode(prepared.encodedPolyline).size)
    }

    @Test
    fun mapRoutePreviewSession_storesLoadedSavedRouteIdAndNote() {
        val emptySession = MapRoutePreviewSession()
        assertNull(emptySession.loadedSavedRouteId)
        assertEquals("", emptySession.loadedSavedRouteNote)

        val populated = MapRoutePreviewSession(
            loadedSavedRouteId = "saved-route-99",
            loadedSavedRouteNote = "Coffee stop at Pezinská Baba"
        )
        assertEquals("saved-route-99", populated.loadedSavedRouteId)
        assertEquals("Coffee stop at Pezinská Baba", populated.loadedSavedRouteNote)
    }

    @Test
    fun routeTerrainType_labelsMatchExpectedEnglishLabels() {
        assertEquals("Road 1st Class", RouteTerrainType.ROAD.label(isSk = false))
        assertEquals("Road 2nd–3rd", RouteTerrainType.PAVED.label(isSk = false))
        assertEquals("Road 4th–5th", RouteTerrainType.UNPAVED.label(isSk = false))
        assertEquals("Enduro", RouteTerrainType.ENDURO.label(isSk = false))
    }

    @Test
    fun autoWifiOfflineSyncPolicy_shouldRun_respectsCooldownDistanceAndBackupPresence() {
        val baseLat = 48.1486
        val baseLon = 17.1077
        val lastAtMs = 1_000_000L
        val withinCooldownMs = lastAtMs + 6 * 60 * 60 * 1000L

        // Skips within 15 km & <24 h when both vector map backup and POI cache exist
        assertFalse(
            AutoWifiOfflineSyncPolicy.shouldRun(
                currentLat = baseLat + 0.05,
                currentLon = baseLon,
                lastLat = baseLat,
                lastLon = baseLon,
                lastCompletedAtMs = lastAtMs,
                nowMs = withinCooldownMs,
                hasVectorBackup = true,
                hasPoiCache = true
            )
        )

        // Runs when missing POI cache even within distance and cooldown
        assertTrue(
            AutoWifiOfflineSyncPolicy.shouldRun(
                currentLat = baseLat + 0.01,
                currentLon = baseLon,
                lastLat = baseLat,
                lastLon = baseLon,
                lastCompletedAtMs = lastAtMs,
                nowMs = withinCooldownMs,
                hasVectorBackup = true,
                hasPoiCache = false
            )
        )

        // Runs when moved >= 15 km (~22.2 km)
        assertTrue(
            AutoWifiOfflineSyncPolicy.shouldRun(
                currentLat = baseLat + 0.20,
                currentLon = baseLon,
                lastLat = baseLat,
                lastLon = baseLon,
                lastCompletedAtMs = lastAtMs,
                nowMs = withinCooldownMs,
                hasVectorBackup = true,
                hasPoiCache = true
            )
        )

        // Runs after >= 24 h cooldown
        assertTrue(
            AutoWifiOfflineSyncPolicy.shouldRun(
                currentLat = baseLat,
                currentLon = baseLon,
                lastLat = baseLat,
                lastLon = baseLon,
                lastCompletedAtMs = lastAtMs,
                nowMs = lastAtMs + AutoWifiOfflineSyncPolicy.COOLDOWN_MS,
                hasVectorBackup = true,
                hasPoiCache = true
            )
        )
    }

    @Test
    fun autoWifiOfflineSyncPolicy_computeAreaBounds_computesExpectedAndClampedBounds() {
        val bounds = AutoWifiOfflineSyncPolicy.computeAreaBounds(
            centerLat = 48.1486,
            centerLon = 17.1077,
            radiusKm = 40.0
        )
        val expectedLatDelta = 40.0 / 111.32
        val expectedLonDelta = 40.0 / (111.32 * kotlin.math.cos(Math.toRadians(48.1486)))
        assertEquals(48.1486 + expectedLatDelta, bounds.north, 1e-6)
        assertEquals(48.1486 - expectedLatDelta, bounds.south, 1e-6)
        assertEquals(17.1077 + expectedLonDelta, bounds.east, 1e-6)
        assertEquals(17.1077 - expectedLonDelta, bounds.west, 1e-6)

        // Radius clamps below 10 km and above 120 km, coordinates clamp to [-85, 85] / [-180, 180]
        val minBounds = AutoWifiOfflineSyncPolicy.computeAreaBounds(0.0, 0.0, 2.0)
        assertEquals(10.0 / 111.32, minBounds.north, 1e-6)

        val clampedBounds = AutoWifiOfflineSyncPolicy.computeAreaBounds(84.9, 179.9, 500.0)
        assertEquals(85.0, clampedBounds.north, 1e-6)
        assertEquals(180.0, clampedBounds.east, 1e-6)
        assertEquals(84.9 - 120.0 / 111.32, clampedBounds.south, 1e-6)
    }
}
