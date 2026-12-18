package com.motogeek.telemetry.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RideTrajectoryMathTest {

    @Test
    fun lonToWorldX_mapsBoundsAndMidpointAccurately() {
        val zoom = 10
        val worldSize = 256.0 * (1 shl zoom) // 262,144.0

        assertEquals(0.0, RideTrajectoryMercator.lonToWorldX(-180.0, zoom), 1e-6)
        assertEquals(worldSize / 2.0, RideTrajectoryMercator.lonToWorldX(0.0, zoom), 1e-6)
        assertEquals(worldSize, RideTrajectoryMercator.lonToWorldX(180.0, zoom), 1e-6)

        val xWest = RideTrajectoryMercator.lonToWorldX(17.1077, zoom)
        val xEast = RideTrajectoryMercator.lonToWorldX(100.2980, zoom)
        assertTrue(xWest < xEast)
    }

    @Test
    fun latToWorldY_mapsEquatorHemispheresAndClampsExtremes() {
        val zoom = 10
        val worldSize = 256.0 * (1 shl zoom)

        assertEquals(worldSize / 2.0, RideTrajectoryMercator.latToWorldY(0.0, zoom), 1e-6)

        val yNorth = RideTrajectoryMercator.latToWorldY(48.1486, zoom) // Bratislava
        val ySouth = RideTrajectoryMercator.latToWorldY(-33.8688, zoom) // Sydney
        assertTrue(yNorth < worldSize / 2.0)
        assertTrue(ySouth > worldSize / 2.0)

        val yNorthPole = RideTrajectoryMercator.latToWorldY(90.0, zoom)
        val ySouthPole = RideTrajectoryMercator.latToWorldY(-90.0, zoom)
        assertTrue(yNorthPole.isFinite() && yNorthPole in 0.0..worldSize)
        assertTrue(ySouthPole.isFinite() && ySouthPole in 0.0..worldSize)
    }

    @Test
    fun computeTileZoom_staysWithin8To16AndTileBudgetAtMost24() {
        val boxes = listOf(
            // Single point / zero-span
            doubleArrayOf(19.524, 19.524, 100.298, 100.298),
            // Short twisty pass (~3 km)
            doubleArrayOf(19.500, 19.530, 100.280, 100.310),
            // Medium day ride (~25 km)
            doubleArrayOf(48.100, 48.320, 17.050, 17.350),
            // Long regional loop (~120 km)
            doubleArrayOf(18.700, 19.650, 99.800, 100.750),
            // Huge cross-country span (~600 km)
            doubleArrayOf(13.700, 18.800, 98.900, 100.600)
        )

        for (box in boxes) {
            val z = RideTrajectoryMercator.computeTileZoom(
                minLat = box[0],
                maxLat = box[1],
                minLon = box[2],
                maxLon = box[3],
                widthPx = 960f,
                heightPx = 720f
            )
            assertTrue("Zoom $z must be in 8..16", z in 8..16)
            val tiles = RideTrajectoryMercator.coveringTiles(
                minLat = box[0],
                maxLat = box[1],
                minLon = box[2],
                maxLon = box[3],
                zoom = z
            )
            assertTrue("Covering tile count ${tiles.size} must be <= 24", tiles.size <= 24)
            assertTrue("Covering tiles must not be empty", tiles.isNotEmpty())
        }

        val smallRideZoom = RideTrajectoryMercator.computeTileZoom(
            minLat = 19.510,
            maxLat = 19.525,
            minLon = 100.290,
            maxLon = 100.305,
            widthPx = 960,
            heightPx = 720
        )
        val largeRideZoom = RideTrajectoryMercator.computeTileZoom(
            minLat = 18.700,
            maxLat = 19.650,
            minLon = 99.800,
            maxLon = 100.750,
            widthPx = 960,
            heightPx = 720
        )
        assertTrue(smallRideZoom > largeRideZoom)
    }

    @Test
    fun formatStartFinishPlace_handlesPoiDistanceCityAndFallbackCoordinates() {
        assertEquals(
            "Shell Station (180 m)",
            RideTrajectoryMercator.formatStartFinishPlace("Shell Station", 180.4, 19.524, 100.298)
        )
        assertEquals(
            "Mae Rim Viewpoint (1.4 km)",
            RideTrajectoryMercator.formatStartFinishPlace("Mae Rim Viewpoint", 1420.0, 18.91, 98.94)
        )
        assertEquals(
            "Chiang Kham",
            RideTrajectoryMercator.formatStartFinishPlace("Chiang Kham", null, 19.524, 100.298)
        )
        assertEquals(
            "19.524°N, 100.298°E",
            RideTrajectoryMercator.formatStartFinishPlace(null, null, 19.524, 100.298)
        )
        assertEquals(
            "33.868°S, 151.209°W",
            RideTrajectoryMercator.formatStartFinishPlace("   ", 50.0, -33.868, -151.209)
        )
    }
}
