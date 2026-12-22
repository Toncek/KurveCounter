package com.motogeek.telemetry.domain.maintenance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MaintenanceNotificationPolicyTest {

    @Test
    fun sleepDayOptionsMatchExpectedPresets() {
        assertEquals(listOf(1, 5, 15, 30), MaintenanceNotificationPolicy.SLEEP_DAY_OPTIONS)
        assertEquals(86_400_000L, MaintenanceNotificationPolicy.DAY_MS)
        assertEquals(24L * 3_600_000L, MaintenanceNotificationPolicy.DEFAULT_COOLDOWN_MS)
    }

    @Test
    fun taskAndReminderKeysAreNamespacedByMotorcycle() {
        assertEquals("bike-1::oil", MaintenanceNotificationPolicy.taskKey("bike-1", "oil"))
        assertEquals("bike-1::rem::mot", MaintenanceNotificationPolicy.reminderKey("bike-1", "mot"))
    }

    @Test
    fun snoozeWakeAndExpiryPruningWorkAsExpected() {
        val now = 1_700_000_000_000L
        val key1 = MaintenanceNotificationPolicy.taskKey("b1", "t1")
        val key2 = MaintenanceNotificationPolicy.reminderKey("b1", "r1")

        var map = MaintenanceNotificationPolicy.snoozeForDays(emptyMap(), key1, days = 5, nowMs = now)
        map = MaintenanceNotificationPolicy.snoozeForDays(map, key2, days = 1, nowMs = now)

        assertTrue(MaintenanceNotificationPolicy.isSnoozed(map, key1, now))
        assertTrue(MaintenanceNotificationPolicy.isSnoozed(map, key2, now))
        assertEquals(2, MaintenanceNotificationPolicy.activeSnoozeCount(map, now))

        // Advance 1 day exactly: key2 expires (<= nowMs), key1 stays snoozed
        val afterOneDay = now + MaintenanceNotificationPolicy.DAY_MS
        assertFalse(MaintenanceNotificationPolicy.isSnoozed(map, key2, afterOneDay))
        assertTrue(MaintenanceNotificationPolicy.isSnoozed(map, key1, afterOneDay))
        assertEquals(1, MaintenanceNotificationPolicy.activeSnoozeCount(map, afterOneDay))

        val serialized = MaintenanceNotificationPolicy.serializeSnoozeMap(map, nowMs = afterOneDay)
        val reparsed = MaintenanceNotificationPolicy.parseSnoozeMap(serialized)
        assertEquals(mapOf(key1 to (now + 5 * MaintenanceNotificationPolicy.DAY_MS)), reparsed)

        // Manual wake clears remaining key and serializes back to "{}"
        val cleared = MaintenanceNotificationPolicy.clearSnooze(reparsed, key1)
        assertFalse(MaintenanceNotificationPolicy.isSnoozed(cleared, key1, afterOneDay))
        assertEquals(0, MaintenanceNotificationPolicy.activeSnoozeCount(cleared, afterOneDay))
        assertEquals("{}", MaintenanceNotificationPolicy.serializeSnoozeMap(cleared, afterOneDay))
    }

    @Test
    fun snoozeForDaysClampsOutOfRangeDays() {
        val now = 10_000_000L
        val low = MaintenanceNotificationPolicy.snoozeForDays(emptyMap(), "k1", days = 0, nowMs = now)
        val high = MaintenanceNotificationPolicy.snoozeForDays(emptyMap(), "k2", days = 999, nowMs = now)

        assertEquals(now + MaintenanceNotificationPolicy.DAY_MS, low["k1"])
        assertEquals(now + 365L * MaintenanceNotificationPolicy.DAY_MS, high["k2"])
    }

    @Test
    fun remainingSleepDaysUsesCeilingAndZeroWhenExpiredOrAbsent() {
        val now = 1_000_000_000L
        val key = MaintenanceNotificationPolicy.taskKey("b1", "chain")
        val map = MaintenanceNotificationPolicy.snoozeForDays(emptyMap(), key, days = 5, nowMs = now)

        assertEquals(5, MaintenanceNotificationPolicy.remainingSleepDays(map, key, now))
        assertEquals(5, MaintenanceNotificationPolicy.remainingSleepDays(map, key, now + 1L))
        assertEquals(4, MaintenanceNotificationPolicy.remainingSleepDays(map, key, now + MaintenanceNotificationPolicy.DAY_MS))
        assertEquals(1, MaintenanceNotificationPolicy.remainingSleepDays(map, key, now + 5 * MaintenanceNotificationPolicy.DAY_MS - 1L))
        assertEquals(0, MaintenanceNotificationPolicy.remainingSleepDays(map, key, now + 5 * MaintenanceNotificationPolicy.DAY_MS))
        assertEquals(0, MaintenanceNotificationPolicy.remainingSleepDays(map, "missing", now))
    }

    @Test
    fun shouldNotifyNowRespectsCooldownAndNewSignatureBypass() {
        val now = 1_700_000_000_000L
        val sigA = MaintenanceNotificationPolicy.buildActiveAlertSignature("b1", listOf("t2", "t1", "t1"), listOf("r1"))
        val sigAOtherOrder = MaintenanceNotificationPolicy.buildActiveAlertSignature("b1", listOf("t1", "t2"), listOf("r1"))
        val sigB = MaintenanceNotificationPolicy.buildActiveAlertSignature("b1", listOf("t1", "t2", "t3"), listOf("r1"))
        val emptySig = MaintenanceNotificationPolicy.buildActiveAlertSignature("b1", emptyList(), emptyList())

        assertEquals("", emptySig)
        assertEquals(sigA, sigAOtherOrder)
        assertNotEquals(sigA, sigB)

        // Blank signature never notifies
        assertFalse(
            MaintenanceNotificationPolicy.shouldNotifyNow(
                lastNotifiedMs = 0L,
                activeAlertSignature = emptySig,
                lastSignature = "",
                nowMs = now
            )
        )

        // Same signature within cooldown is suppressed
        assertFalse(
            MaintenanceNotificationPolicy.shouldNotifyNow(
                lastNotifiedMs = now - MaintenanceNotificationPolicy.DEFAULT_COOLDOWN_MS + 1_000L,
                activeAlertSignature = sigA,
                lastSignature = sigA,
                nowMs = now
            )
        )

        // Same signature once cooldown has elapsed notifies again
        assertTrue(
            MaintenanceNotificationPolicy.shouldNotifyNow(
                lastNotifiedMs = now - MaintenanceNotificationPolicy.DEFAULT_COOLDOWN_MS,
                activeAlertSignature = sigA,
                lastSignature = sigA,
                nowMs = now
            )
        )

        // New alert signature notifies immediately even within cooldown
        assertTrue(
            MaintenanceNotificationPolicy.shouldNotifyNow(
                lastNotifiedMs = now - 60_000L,
                activeAlertSignature = sigB,
                lastSignature = sigA,
                nowMs = now
            )
        )
    }

    @Test
    fun parseSnoozeMapRecoversFromCorruptOrInvalidJson() {
        assertEquals(emptyMap<String, Long>(), MaintenanceNotificationPolicy.parseSnoozeMap(null))
        assertEquals(emptyMap<String, Long>(), MaintenanceNotificationPolicy.parseSnoozeMap(""))
        assertEquals(emptyMap<String, Long>(), MaintenanceNotificationPolicy.parseSnoozeMap("   "))
        assertEquals(emptyMap<String, Long>(), MaintenanceNotificationPolicy.parseSnoozeMap("{}"))
        assertEquals(emptyMap<String, Long>(), MaintenanceNotificationPolicy.parseSnoozeMap("{not-json"))
        assertEquals(emptyMap<String, Long>(), MaintenanceNotificationPolicy.parseSnoozeMap("[1, 2, 3]"))
        assertEquals(emptyMap<String, Long>(), MaintenanceNotificationPolicy.parseSnoozeMap("""{"b1::t1":"bad"}"""))

        val filtered = MaintenanceNotificationPolicy.parseSnoozeMap("""{"b1::t1":0,"b1::t2":-100,"b1::t3":5000}""")
        assertEquals(mapOf("b1::t3" to 5000L), filtered)
    }

    @Test
    fun shouldAllowOsNotificationRespectsMasterToggleAndAppOpenPolicy() {
        assertFalse(
            MaintenanceNotificationPolicy.shouldAllowOsNotification(
                notificationsEnabled = false,
                onlyWhenAppOpen = false,
                isAppInForeground = false
            )
        )
        assertFalse(
            MaintenanceNotificationPolicy.shouldAllowOsNotification(
                notificationsEnabled = false,
                onlyWhenAppOpen = false,
                isAppInForeground = true
            )
        )
        assertFalse(
            MaintenanceNotificationPolicy.shouldAllowOsNotification(
                notificationsEnabled = false,
                onlyWhenAppOpen = true,
                isAppInForeground = true
            )
        )

        assertTrue(
            MaintenanceNotificationPolicy.shouldAllowOsNotification(
                notificationsEnabled = true,
                onlyWhenAppOpen = false,
                isAppInForeground = false
            )
        )
        assertTrue(
            MaintenanceNotificationPolicy.shouldAllowOsNotification(
                notificationsEnabled = true,
                onlyWhenAppOpen = false,
                isAppInForeground = true
            )
        )

        assertFalse(
            MaintenanceNotificationPolicy.shouldAllowOsNotification(
                notificationsEnabled = true,
                onlyWhenAppOpen = true,
                isAppInForeground = false
            )
        )
        assertTrue(
            MaintenanceNotificationPolicy.shouldAllowOsNotification(
                notificationsEnabled = true,
                onlyWhenAppOpen = true,
                isAppInForeground = true
            )
        )
    }
}
