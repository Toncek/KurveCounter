package com.motogeek.telemetry.domain.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineMapAutoSelectTest {

    private val thailand = LocalMapBounds("thailand.map", south = 5.61, west = 97.34, north = 20.46, east = 105.64)
    private val laos = LocalMapBounds("laos.map", south = 13.91, west = 100.09, north = 22.50, east = 107.69)
    private val sea = LocalMapBounds("se_asia.map", south = -10.0, west = 90.0, north = 25.0, east = 120.0)

    @Test
    fun selectsSpecificCountryByGpsCoordinates() {
        val maps = listOf(sea, thailand, laos)
        assertEquals("thailand.map", OfflineMapGeoSelector.selectBestMapForLocation(18.79, 98.98, maps, null))
        assertEquals("laos.map", OfflineMapGeoSelector.selectBestMapForLocation(19.88, 102.13, maps, null))
        assertNull(OfflineMapGeoSelector.selectBestMapForLocation(48.15, 17.11, maps, null))
    }

    @Test
    fun keepsCurrentMapWithinBorderHysteresisAndSwitchesPastMargin() {
        val maps = listOf(thailand, laos)
        // 0.01 deg north of Thailand's northern border (20.46) -> inside 0.02 deg hysteresis
        assertEquals(
            "thailand.map",
            OfflineMapGeoSelector.selectBestMapForLocation(20.47, 100.40, maps, currentMapName = "thailand.map")
        )
        // 0.10 deg north of Thailand's border -> switches to laos.map
        assertEquals(
            "laos.map",
            OfflineMapGeoSelector.selectBestMapForLocation(20.56, 100.40, maps, currentMapName = "thailand.map")
        )
    }
}
