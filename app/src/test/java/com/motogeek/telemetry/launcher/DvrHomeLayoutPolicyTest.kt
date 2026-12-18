package com.motogeek.telemetry.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class DvrHomeLayoutPolicyTest {
    @Test
    fun fromCodeParsesCaseInsensitiveAndDefaultsToAdventure() {
        assertEquals(DvrHomeLayoutMode.ADVENTURE, DvrHomeLayoutPolicy.fromCode(null))
        assertEquals(DvrHomeLayoutMode.ADVENTURE, DvrHomeLayoutPolicy.fromCode(""))
        assertEquals(DvrHomeLayoutMode.ADVENTURE, DvrHomeLayoutPolicy.fromCode("unknown"))
        assertEquals(DvrHomeLayoutMode.ADVENTURE, DvrHomeLayoutPolicy.fromCode("adventure"))
        assertEquals(DvrHomeLayoutMode.RACING, DvrHomeLayoutPolicy.fromCode("racing"))
        assertEquals(DvrHomeLayoutMode.OFFROAD, DvrHomeLayoutPolicy.fromCode("  OfFrOaD "))
        assertEquals(DvrHomeLayoutMode.CRUISE, DvrHomeLayoutPolicy.fromCode("CRUISE"))
    }

    @Test
    fun nextCyclesThroughAllModes() {
        val first = DvrHomeLayoutPolicy.next(DvrHomeLayoutMode.ADVENTURE)
        val second = DvrHomeLayoutPolicy.next(first)
        val third = DvrHomeLayoutPolicy.next(second)
        val fourth = DvrHomeLayoutPolicy.next(third)

        assertEquals(DvrHomeLayoutMode.RACING, first)
        assertEquals(DvrHomeLayoutMode.OFFROAD, second)
        assertEquals(DvrHomeLayoutMode.CRUISE, third)
        assertEquals(DvrHomeLayoutMode.ADVENTURE, fourth)
    }

    @Test
    fun splitWeightsSumToOneForEveryMode() {
        DvrHomeLayoutMode.entries.forEach { mode ->
            assertEquals(1.0f, mode.leftRailWeight + mode.mapWeight, 0.0001f)
        }
        assertEquals(0.38f, DvrHomeLayoutMode.ADVENTURE.leftRailWeight, 0.0001f)
        assertEquals(0.48f, DvrHomeLayoutMode.RACING.leftRailWeight, 0.0001f)
        assertEquals(0.44f, DvrHomeLayoutMode.OFFROAD.leftRailWeight, 0.0001f)
        assertEquals(0.40f, DvrHomeLayoutMode.CRUISE.leftRailWeight, 0.0001f)
    }

    @Test
    fun formatCompassHeadingCoversAllEightDirectionsAndWraparound() {
        assertEquals("N", DvrHomeLayoutPolicy.formatCompassHeading(0.0))
        assertEquals("NE", DvrHomeLayoutPolicy.formatCompassHeading(45.0))
        assertEquals("E", DvrHomeLayoutPolicy.formatCompassHeading(90.0))
        assertEquals("SE", DvrHomeLayoutPolicy.formatCompassHeading(135.0))
        assertEquals("S", DvrHomeLayoutPolicy.formatCompassHeading(180.0))
        assertEquals("SW", DvrHomeLayoutPolicy.formatCompassHeading(225.0))
        assertEquals("W", DvrHomeLayoutPolicy.formatCompassHeading(270.0))
        assertEquals("NW", DvrHomeLayoutPolicy.formatCompassHeading(315.0))

        // Sector boundaries
        assertEquals("N", DvrHomeLayoutPolicy.formatCompassHeading(22.4))
        assertEquals("NE", DvrHomeLayoutPolicy.formatCompassHeading(22.5))
        assertEquals("NW", DvrHomeLayoutPolicy.formatCompassHeading(337.4))
        assertEquals("N", DvrHomeLayoutPolicy.formatCompassHeading(337.5))

        // Wraparound and negative bearings
        assertEquals("N", DvrHomeLayoutPolicy.formatCompassHeading(360.0))
        assertEquals("NE", DvrHomeLayoutPolicy.formatCompassHeading(405.0))
        assertEquals("N", DvrHomeLayoutPolicy.formatCompassHeading(720.0))
        assertEquals("NW", DvrHomeLayoutPolicy.formatCompassHeading(-45.0))
        assertEquals("W", DvrHomeLayoutPolicy.formatCompassHeading(-90.0))
        assertEquals("N", DvrHomeLayoutPolicy.formatCompassHeading(-360.0))

        // Non-finite inputs
        assertEquals("--", DvrHomeLayoutPolicy.formatCompassHeading(Double.NaN))
        assertEquals("--", DvrHomeLayoutPolicy.formatCompassHeading(Double.POSITIVE_INFINITY))
        assertEquals("--", DvrHomeLayoutPolicy.formatCompassHeading(Double.NEGATIVE_INFINITY))
    }
}
