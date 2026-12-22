package com.motogeek.telemetry.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OemWifiSsidSelectionTest {

    @Test
    fun redactedTransportInfoDoesNotBlockCallbackOrWifiManagerSsid() {
        assertEquals(
            "GarageWifi_5G",
            OemSystemBridge.selectFirstValidWifiSsid(
                "<unknown ssid>",
                "\"GarageWifi_5G\"",
                "FallbackWifi"
            )
        )
        assertEquals(
            "FallbackWifi",
            OemSystemBridge.selectFirstValidWifiSsid(
                "\"<UNKNOWN SSID>\"",
                null,
                "  \"FallbackWifi\"  "
            )
        )
    }

    @Test
    fun skipsNullBlankAndSentinelAndPicksFirstValidCandidate() {
        assertEquals(
            "ObservedHomeNet",
            OemSystemBridge.selectFirstValidWifiSsid(
                null,
                "   ",
                "\"\"",
                "<unknown ssid>",
                "ObservedHomeNet",
                "SecondNet"
            )
        )
    }

    @Test
    fun returnsNullWhenAllCandidatesAreMissingOrRedacted() {
        assertNull(OemSystemBridge.selectFirstValidWifiSsid())
        assertNull(
            OemSystemBridge.selectFirstValidWifiSsid(
                null,
                "",
                "   ",
                "\"\"",
                "<unknown ssid>",
                "\"<Unknown SSID>\""
            )
        )
    }
}
