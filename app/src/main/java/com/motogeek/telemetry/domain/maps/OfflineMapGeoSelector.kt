package com.motogeek.telemetry.domain.maps

data class LocalMapBounds(
    val name: String,
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double
) {
    fun contains(lat: Double, lon: Double, marginDeg: Double = 0.0): Boolean {
        if (!lat.isFinite() || !lon.isFinite()) return false
        return lat >= south - marginDeg &&
            lat <= north + marginDeg &&
            lon >= west - marginDeg &&
            lon <= east + marginDeg
    }

    fun areaDegSq(): Double = ((north - south).coerceAtLeast(0.0)) * ((east - west).coerceAtLeast(0.0))
}

/**
 * Pure geographic selector that picks the best local offline map pack for a GPS coordinate
 * with border hysteresis so riding near borders (e.g., Mekong / Thailand–Laos) never flaps.
 */
object OfflineMapGeoSelector {
    const val DEFAULT_BORDER_HYSTERESIS_DEG = 0.02

    fun selectBestMapForLocation(
        lat: Double,
        lon: Double,
        maps: List<LocalMapBounds>,
        currentMapName: String?,
        borderHysteresisDeg: Double = DEFAULT_BORDER_HYSTERESIS_DEG
    ): String? {
        if (!lat.isFinite() || !lon.isFinite() || maps.isEmpty()) return null
        if (!currentMapName.isNullOrBlank()) {
            val current = maps.firstOrNull { it.name.equals(currentMapName, ignoreCase = true) }
            if (current != null && current.contains(lat, lon, marginDeg = borderHysteresisDeg)) {
                return current.name
            }
        }
        return maps
            .filter { it.contains(lat, lon, marginDeg = 0.0) }
            .minByOrNull { it.areaDegSq() }
            ?.name
    }
}
