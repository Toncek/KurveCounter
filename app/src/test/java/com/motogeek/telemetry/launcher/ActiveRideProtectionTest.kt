package com.motogeek.telemetry.launcher

import com.motogeek.telemetry.data.local.MotoGeekDao
import com.motogeek.telemetry.data.local.MotoGeekRepository
import com.motogeek.telemetry.service.TelemetryForegroundService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class ActiveRideProtectionTest {

    @Test
    fun purgeZeroAvgSpeedRides_skipsExcludeRideId() = runBlocking {
        val deletedTrackRideIds = mutableListOf<Long>()
        val deletedCornerRideIds = mutableListOf<Long>()
        val deletedSessionRideIds = mutableListOf<Long>()

        val fakeDao = Proxy.newProxyInstance(
            MotoGeekDao::class.java.classLoader,
            arrayOf(MotoGeekDao::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getZeroAvgSpeedFinishedRideIds" -> listOf(10L, 42L, 99L)
                "deleteTrackPointsForRide" -> {
                    deletedTrackRideIds.add(args[0] as Long)
                    Unit
                }
                "deleteCornerEventsForRide" -> {
                    deletedCornerRideIds.add(args[0] as Long)
                    Unit
                }
                "deleteRideSession" -> {
                    deletedSessionRideIds.add(args[0] as Long)
                    Unit
                }
                else -> error("Unexpected DAO call: ${method.name}")
            }
        } as MotoGeekDao

        val repo = MotoGeekRepository(fakeDao, database = null)
        val purged = repo.purgeZeroAvgSpeedRides(gpxDir = null, excludeRideId = 42L)

        assertEquals(2, purged)
        assertEquals(listOf(10L, 99L), deletedSessionRideIds)
        assertEquals(listOf(10L, 99L), deletedTrackRideIds)
        assertEquals(listOf(10L, 99L), deletedCornerRideIds)
        assertFalse(deletedSessionRideIds.contains(42L))
    }

    @Test
    fun currentActiveRideId_isResettable() {
        val original = TelemetryForegroundService.currentActiveRideId
        try {
            TelemetryForegroundService.currentActiveRideId = 77L
            assertEquals(77L, TelemetryForegroundService.currentActiveRideId)
            TelemetryForegroundService.currentActiveRideId = 0L
            assertTrue(TelemetryForegroundService.currentActiveRideId == 0L)
        } finally {
            TelemetryForegroundService.currentActiveRideId = original
        }
    }
}
