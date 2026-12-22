package com.motogeek.telemetry.domain.maps

/**
 * 100% offline-first MapLibre policy for zero-SIM-data cold boots and instant local map rendering.
 */
object OfflineMapFirstPolicy {

    fun shouldPreferLocalOfflineSource(
        isDvrLauncher: Boolean,
        isFullOfflineMode: Boolean,
        isConnectedToUnmeteredWifi: Boolean,
        hasLocalOfflineSource: Boolean
    ): Boolean = hasLocalOfflineSource && (isDvrLauncher || isFullOfflineMode || !isConnectedToUnmeteredWifi)

    fun shouldAllowMapLibreNetwork(
        sourceId: String,
        isDvrLauncher: Boolean,
        isFullOfflineMode: Boolean,
        isConnectedToUnmeteredWifi: Boolean
    ): Boolean {
        if (sourceId.startsWith("OFFLINE_MAPSFORGE:")) return true
        if (isFullOfflineMode) return false
        if (isDvrLauncher && !isConnectedToUnmeteredWifi) return false
        if (sourceId.startsWith("OFFLINE_NATIVE_PACK:") && isDvrLauncher) return false
        return true
    }
}
