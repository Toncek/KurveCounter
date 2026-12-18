package com.motogeek.telemetry.launcher

/**
 * Pure-JVM selectable front main home layout modes and formatting helpers for `dvrLauncher`.
 */
enum class DvrHomeLayoutMode(
    val code: String,
    val shortLabel: String,
    val displayName: String,
    val subtitle: String,
    val leftRailWeight: Float,
    val mapWeight: Float
) {
    ADVENTURE(
        code = "ADVENTURE",
        shortLabel = "ADV",
        displayName = "Adventure",
        subtitle = "Balanced map, TPMS, OBD, DVR & media",
        leftRailWeight = 0.38f,
        mapWeight = 0.62f
    ),
    RACING(
        code = "RACING",
        shortLabel = "RACE",
        displayName = "Racing",
        subtitle = "Big RPM, shift light, gear & lean angle",
        leftRailWeight = 0.48f,
        mapWeight = 0.52f
    ),
    OFFROAD(
        code = "OFFROAD",
        shortLabel = "TRAIL",
        displayName = "Offroad",
        subtitle = "Big TPMS, altitude, compass, heat & cam",
        leftRailWeight = 0.44f,
        mapWeight = 0.56f
    ),
    CRUISE(
        code = "CRUISE",
        shortLabel = "CRUISE",
        displayName = "Cruise",
        subtitle = "Oversized audiobook/music deck & nav",
        leftRailWeight = 0.40f,
        mapWeight = 0.60f
    )
}

object DvrHomeLayoutPolicy {
    private val COMPASS_SECTORS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

    fun fromCode(raw: String?): DvrHomeLayoutMode {
        val norm = raw?.trim()?.uppercase()
        return DvrHomeLayoutMode.entries.firstOrNull { it.code == norm } ?: DvrHomeLayoutMode.ADVENTURE
    }

    fun next(current: DvrHomeLayoutMode): DvrHomeLayoutMode = when (current) {
        DvrHomeLayoutMode.ADVENTURE -> DvrHomeLayoutMode.RACING
        DvrHomeLayoutMode.RACING -> DvrHomeLayoutMode.OFFROAD
        DvrHomeLayoutMode.OFFROAD -> DvrHomeLayoutMode.CRUISE
        DvrHomeLayoutMode.CRUISE -> DvrHomeLayoutMode.ADVENTURE
    }

    fun formatCompassHeading(bearingDeg: Double): String {
        if (!bearingDeg.isFinite()) return "--"
        val normalized = ((bearingDeg % 360.0) + 360.0) % 360.0
        val sectorIndex = ((normalized + 22.5) / 45.0).toInt() % COMPASS_SECTORS.size
        return COMPASS_SECTORS[sectorIndex]
    }
}
