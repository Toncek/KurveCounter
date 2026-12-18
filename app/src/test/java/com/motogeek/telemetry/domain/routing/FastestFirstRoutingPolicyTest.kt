package com.motogeek.telemetry.domain.routing

import org.junit.Assert.assertEquals
import org.junit.Test

class FastestFirstRoutingPolicyTest {

    @Test
    fun orderStylesFastestFirst_placesFastestFirstAndPreservesRelativeOrder() {
        val input = listOf(
            RoutePreviewStyle.CURVY,
            RoutePreviewStyle.EXTRA_CURVY,
            RoutePreviewStyle.FASTEST,
            RoutePreviewStyle.TOURING,
            RoutePreviewStyle.NICEST,
            RoutePreviewStyle.NO_HIGHWAYS
        )

        val ordered = RoutePlannerEngine.orderStylesFastestFirst(input)

        assertEquals(
            listOf(
                RoutePreviewStyle.FASTEST,
                RoutePreviewStyle.CURVY,
                RoutePreviewStyle.EXTRA_CURVY,
                RoutePreviewStyle.TOURING,
                RoutePreviewStyle.NICEST,
                RoutePreviewStyle.NO_HIGHWAYS
            ),
            ordered
        )
    }

    @Test
    fun orderStylesFastestFirst_keepsFastestAtIndexZeroWhenAlreadyFirst() {
        val input = listOf(
            RoutePreviewStyle.FASTEST,
            RoutePreviewStyle.NO_HIGHWAYS,
            RoutePreviewStyle.NICEST,
            RoutePreviewStyle.TOURING
        )

        val ordered = RoutePlannerEngine.orderStylesFastestFirst(input)

        assertEquals(input, ordered)
    }

    @Test
    fun orderStylesFastestFirst_preservesOrderWhenFastestAbsent() {
        val input = listOf(
            RoutePreviewStyle.ADVENTURE,
            RoutePreviewStyle.GRAVEL_EXPLORER,
            RoutePreviewStyle.CURVY,
            RoutePreviewStyle.NICEST
        )

        val ordered = RoutePlannerEngine.orderStylesFastestFirst(input)

        assertEquals(input, ordered)
    }

    @Test
    fun orderStylesFastestFirst_handlesEmptyList() {
        val ordered = RoutePlannerEngine.orderStylesFastestFirst(emptyList())

        assertEquals(emptyList<RoutePreviewStyle>(), ordered)
    }
}
