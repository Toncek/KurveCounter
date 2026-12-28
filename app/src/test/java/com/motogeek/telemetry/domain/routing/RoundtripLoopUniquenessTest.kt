package com.motogeek.telemetry.domain.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoundtripLoopUniquenessTest {

    private val startLat = 48.1486
    private val startLon = 17.1077

    private fun project(lat: Double, lon: Double, distKm: Double, bearingDeg: Double): RoutePoint {
        val (outLat, outLon) = RoundtripPlannerEngine.offsetLatLon(lat, lon, distKm, bearingDeg)
        return RoutePoint(outLat, outLon)
    }

    @Test
    fun pureOutAndBack_hasZeroUniquePercent_andIsNotGenuineLoop() {
        val outbound = (0..20).map { step ->
            project(startLat, startLon, step.toDouble(), 0.0)
        }
        val outAndBack = outbound + outbound.dropLast(1).reversed()
        val splitIdx = LoopOverlapAnalyzer.findOutboundSplitIndex(outAndBack)

        val uniquePct = LoopOverlapAnalyzer.computeUniqueRoutePercent(outAndBack, splitIdx)

        assertEquals(20, splitIdx)
        assertEquals(0.0, uniquePct, 0.5)
        assertFalse(LoopOverlapAnalyzer.isGenuineUniqueLoop(outAndBack, splitIdx))
    }

    @Test
    fun seventyFivePercentRetracedLollipop_isAround25Percent_andFailsGate() {
        val stemTop = project(startLat, startLon, 15.0, 0.0)
        val p2 = project(stemTop.latitude, stemTop.longitude, 2.5, 60.0)
        val turnaround = project(p2.latitude, p2.longitude, 2.5, 300.0)
        val p4 = project(turnaround.latitude, turnaround.longitude, 2.5, 240.0)

        val lollipop = listOf(
            RoutePoint(startLat, startLon),
            stemTop,
            p2,
            turnaround,
            p4,
            stemTop,
            RoutePoint(startLat, startLon)
        )
        val splitIdx = LoopOverlapAnalyzer.findOutboundSplitIndex(lollipop)
        val uniquePct = LoopOverlapAnalyzer.computeUniqueRoutePercent(lollipop, splitIdx)

        assertEquals(3, splitIdx)
        assertTrue("Expected ~25% unique road for 75%-retraced lollipop, was $uniquePct", uniquePct in 20.0..32.0)
        assertFalse(LoopOverlapAnalyzer.isGenuineUniqueLoop(lollipop, splitIdx))
    }

    @Test
    fun fiftyPercentLoopAndFiftyPercentStem_meets50PercentGate() {
        val stemTop = project(startLat, startLon, 5.0, 0.0)
        val p2 = project(stemTop.latitude, stemTop.longitude, 2.5, 60.0)
        val turnaround = project(p2.latitude, p2.longitude, 2.5, 300.0)
        val p4 = project(turnaround.latitude, turnaround.longitude, 2.5, 240.0)

        val fiftyFiftyLollipop = listOf(
            RoutePoint(startLat, startLon),
            stemTop,
            p2,
            turnaround,
            p4,
            stemTop,
            RoutePoint(startLat, startLon)
        )
        val splitIdx = LoopOverlapAnalyzer.findOutboundSplitIndex(fiftyFiftyLollipop)
        val uniquePct = LoopOverlapAnalyzer.computeUniqueRoutePercent(fiftyFiftyLollipop, splitIdx)

        assertEquals(3, splitIdx)
        assertTrue("Expected >= 50% unique road for 50/50 lollipop, was $uniquePct", uniquePct >= 50.0)
        assertTrue(LoopOverlapAnalyzer.isGenuineUniqueLoop(fiftyFiftyLollipop, splitIdx))
    }

    @Test
    fun cleanWideCircleAndDiamond_haveAtLeast85PercentUnique_andPassGate() {
        val center = project(startLat, startLon, 5.0, 0.0)
        val circle = (0..16).map { i ->
            val bearing = (180.0 + i * 22.5) % 360.0
            project(center.latitude, center.longitude, 5.0, bearing)
        }
        val circleSplit = LoopOverlapAnalyzer.findOutboundSplitIndex(circle)
        val circleUniquePct = LoopOverlapAnalyzer.computeUniqueRoutePercent(circle, circleSplit)

        assertTrue("Expected clean circle >= 85% unique road, was $circleUniquePct", circleUniquePct >= 85.0)
        assertTrue(LoopOverlapAnalyzer.isGenuineUniqueLoop(circle, circleSplit))

        val diamond = listOf(
            RoutePoint(startLat, startLon),
            project(center.latitude, center.longitude, 6.0, 90.0),
            project(center.latitude, center.longitude, 6.0, 0.0),
            project(center.latitude, center.longitude, 6.0, 270.0),
            RoutePoint(startLat, startLon)
        )
        val diamondSplit = LoopOverlapAnalyzer.findOutboundSplitIndex(diamond)
        val diamondUniquePct = LoopOverlapAnalyzer.computeUniqueRoutePercent(diamond, diamondSplit)

        assertTrue("Expected wide diamond >= 85% unique road, was $diamondUniquePct", diamondUniquePct >= 85.0)
        assertTrue(LoopOverlapAnalyzer.isGenuineUniqueLoop(diamond, diamondSplit))
    }
}
