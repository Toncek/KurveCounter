package com.motogeek.telemetry.domain.maps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineMapFirstPolicyTest {

    @Test
    fun shouldPreferLocalOfflineSource_falseWhenNoLocalMapExists() {
        assertFalse(
            OfflineMapFirstPolicy.shouldPreferLocalOfflineSource(
                isDvrLauncher = true,
                isFullOfflineMode = true,
                isConnectedToUnmeteredWifi = false,
                hasLocalOfflineSource = false
            )
        )
    }

    @Test
    fun shouldPreferLocalOfflineSource_trueOnDvrLauncherEvenWithWifi() {
        assertTrue(
            OfflineMapFirstPolicy.shouldPreferLocalOfflineSource(
                isDvrLauncher = true,
                isFullOfflineMode = false,
                isConnectedToUnmeteredWifi = true,
                hasLocalOfflineSource = true
            )
        )
    }

    @Test
    fun shouldPreferLocalOfflineSource_trueInFullOfflineOrCellular() {
        assertTrue(
            OfflineMapFirstPolicy.shouldPreferLocalOfflineSource(
                isDvrLauncher = false,
                isFullOfflineMode = true,
                isConnectedToUnmeteredWifi = true,
                hasLocalOfflineSource = true
            )
        )
        assertTrue(
            OfflineMapFirstPolicy.shouldPreferLocalOfflineSource(
                isDvrLauncher = false,
                isFullOfflineMode = false,
                isConnectedToUnmeteredWifi = false,
                hasLocalOfflineSource = true
            )
        )
    }

    @Test
    fun shouldPreferLocalOfflineSource_falseOnPhoneWithWifiAndOnlineMode() {
        assertFalse(
            OfflineMapFirstPolicy.shouldPreferLocalOfflineSource(
                isDvrLauncher = false,
                isFullOfflineMode = false,
                isConnectedToUnmeteredWifi = true,
                hasLocalOfflineSource = true
            )
        )
    }

    @Test
    fun shouldAllowMapLibreNetwork_alwaysTrueForLoopbackMapsforge() {
        assertTrue(
            OfflineMapFirstPolicy.shouldAllowMapLibreNetwork(
                sourceId = "OFFLINE_MAPSFORGE:thailand.map",
                isDvrLauncher = true,
                isFullOfflineMode = true,
                isConnectedToUnmeteredWifi = false
            )
        )
    }

    @Test
    fun shouldAllowMapLibreNetwork_falseInFullOfflineForNonMapsforge() {
        assertFalse(
            OfflineMapFirstPolicy.shouldAllowMapLibreNetwork(
                sourceId = MapStyleBuilder.SOURCE_OUTDOOR_TOURING,
                isDvrLauncher = false,
                isFullOfflineMode = true,
                isConnectedToUnmeteredWifi = true
            )
        )
    }

    @Test
    fun shouldAllowMapLibreNetwork_falseOnDvrLauncherWithoutWifi() {
        assertFalse(
            OfflineMapFirstPolicy.shouldAllowMapLibreNetwork(
                sourceId = MapStyleBuilder.SOURCE_OUTDOOR_TOURING,
                isDvrLauncher = true,
                isFullOfflineMode = false,
                isConnectedToUnmeteredWifi = false
            )
        )
        assertFalse(
            OfflineMapFirstPolicy.shouldAllowMapLibreNetwork(
                sourceId = "OFFLINE_TILEPACK:slovakia",
                isDvrLauncher = true,
                isFullOfflineMode = false,
                isConnectedToUnmeteredWifi = false
            )
        )
    }

    @Test
    fun shouldAllowMapLibreNetwork_falseForNativePackOnDvrLauncherEvenWithWifi() {
        assertFalse(
            OfflineMapFirstPolicy.shouldAllowMapLibreNetwork(
                sourceId = "OFFLINE_NATIVE_PACK:42",
                isDvrLauncher = true,
                isFullOfflineMode = false,
                isConnectedToUnmeteredWifi = true
            )
        )
    }

    @Test
    fun shouldAllowMapLibreNetwork_trueOnPhoneWithWifiOrNativePackOnPhone() {
        assertTrue(
            OfflineMapFirstPolicy.shouldAllowMapLibreNetwork(
                sourceId = MapStyleBuilder.SOURCE_OUTDOOR_TOURING,
                isDvrLauncher = false,
                isFullOfflineMode = false,
                isConnectedToUnmeteredWifi = true
            )
        )
        assertTrue(
            OfflineMapFirstPolicy.shouldAllowMapLibreNetwork(
                sourceId = "OFFLINE_NATIVE_PACK:42",
                isDvrLauncher = false,
                isFullOfflineMode = false,
                isConnectedToUnmeteredWifi = true
            )
        )
    }
}
