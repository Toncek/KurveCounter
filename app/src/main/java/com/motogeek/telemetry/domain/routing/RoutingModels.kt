package com.motogeek.telemetry.domain.routing

import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.serialization.Serializable
import java.util.EnumMap
import java.util.Locale
import kotlin.math.*

enum class RoutingProfile(
    val code: String,
    val labelEn: String,
    val labelSk: String,
    val usesBrouter: Boolean,
    val brfName: String,
    val labelTh: String = ""
) {
    MOTO_TWISTY("MOTO_TWISTY", "Twisty Moto Roads", "Kľukaté moto okresky", true, "kurve-twisty", "เส้นทางโค้งมอเตอร์ไซค์"),
    MOTO_FAST("MOTO_FAST", "Fast Moto / Touring", "Rýchla moto trasa", true, "kurve-moto-fast", "มอเตอร์ไซค์ทางไกล / ทัวริ่ง"),
    OFFROAD_ENDURO("OFFROAD_ENDURO", "OffRoad / Gravel", "OffRoad / Šotolina", true, "kurve-offroad", "ออฟโรด / ทางลูกรัง"),
    BICYCLE_TREKKING("BICYCLE_TREKKING", "Calm / Bicycle / Trails", "Pokojná jazda / bicykel / chodníky", true, "trekking", "ขี่ชิล / จักรยาน / ทางเดินป่า"),
    SHORTEST("SHORTEST", "Shortest (Offline BRouter)", "Najkratšia (Offline BRouter)", true, "shortest", "สั้นที่สุด (BRouter ออฟไลน์)"),
    CAR_FASTEST("CAR_FASTEST", "Car (Fastest / Highway)", "Auto (Najrýchlejšia / Diaľnica)", false, "car-external", "รถยนต์ (เร็วที่สุด / ทางด่วน)"),
    CAR_SHORTEST("CAR_SHORTEST", "Car (No Tolls / Scenic)", "Auto (Bez poplatkov)", false, "car-external", "รถยนต์ (เลี่ยงค่าผ่านทาง / ชมวิว)");

    fun label(lang: AppLang): String = when (lang) {
        AppLang.SK -> labelSk
        AppLang.TH -> labelTh.ifBlank { labelEn }
        AppLang.EN -> labelEn
    }

    fun label(langCode: String): String = label(AppLang.fromCode(langCode))

    fun label(isSk: Boolean): String = label(if (isSk) AppLang.SK else AppLang.EN)

    companion object {
        fun fromCode(code: String?): RoutingProfile =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: MOTO_TWISTY
    }
}

@Serializable
enum class MotorbikeType(
    val code: String,
    val labelEn: String,
    val labelSk: String,
    val isRoadOnly: Boolean,
    val labelTh: String = ""
) {
    ROAD_SPORT("ROAD_SPORT", "Road / Sport", "Cestná / Šport", true, "ทางเรียบ / สปอร์ต"),
    TOURING("TOURING", "Touring", "Turistická", true, "ทัวริ่ง"),
    ADVENTURE("ADVENTURE", "Adventure", "Adventure", false, "แอดเวนเจอร์"),
    ENDURO("ENDURO", "OffRoad", "OffRoad", false, "ออฟโรด"),
    SCOOTER_URBAN("SCOOTER_URBAN", "Scooter / Urban", "Skúter / Mesto", true, "สกู๊ตเตอร์ / ในเมือง");

    fun label(lang: AppLang): String = when (lang) {
        AppLang.SK -> labelSk
        AppLang.TH -> labelTh.ifBlank { labelEn }
        AppLang.EN -> labelEn
    }

    fun label(langCode: String): String = label(AppLang.fromCode(langCode))

    fun label(isSk: Boolean): String = label(if (isSk) AppLang.SK else AppLang.EN)

    companion object {
        fun fromCode(code: String?): MotorbikeType? =
            entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) }

        fun parseCodeSet(codes: Set<String>): Set<MotorbikeType> =
            codes.mapNotNull { fromCode(it) }.toSet()

        fun defaultSetForVehicle(profileCode: String?, legacyType: String?): Set<MotorbikeType> {
            if (profileCode?.trim().equals("MOTO_OFFROAD", ignoreCase = true)) {
                return setOf(ENDURO, ADVENTURE)
            }
            val legacy = legacyType.orEmpty().lowercase()
            return when {
                legacy.contains("offroad") || legacy.contains("enduro") -> setOf(ENDURO, ADVENTURE)
                legacy.contains("adv") || legacy.contains("dual") -> setOf(ADVENTURE, ROAD_SPORT)
                legacy.contains("touring") || legacy.contains("cruiser") -> setOf(TOURING, ROAD_SPORT)
                legacy.contains("scooter") -> setOf(SCOOTER_URBAN)
                else -> setOf(ROAD_SPORT)
            }
        }
    }
}

enum class RoutePreviewStyle(
    val code: String,
    val labelEn: String,
    val labelSk: String,
    val profile: RoutingProfile,
    val isStrictRoadOnly: Boolean = false,
    val brfName: String,
    val labelTh: String = ""
) {
    FASTEST("FASTEST", "Fastest", "Najrýchlejšia", RoutingProfile.MOTO_FAST, isStrictRoadOnly = true, brfName = "kurve-road-fast", labelTh = "เร็วที่สุด"),
    TOURING("TOURING", "Touring Flow", "Turistická plynulá", RoutingProfile.MOTO_FAST, isStrictRoadOnly = true, brfName = "kurve-road-touring", labelTh = "ทัวริ่งลื่นไหล"),
    CURVY("CURVY", "Curvy Road", "Kľukatá cesta", RoutingProfile.MOTO_TWISTY, isStrictRoadOnly = true, brfName = "kurve-road-curvy", labelTh = "เส้นทางโค้ง"),
    EXTRA_CURVY("EXTRA_CURVY", "Extra Curvy (Longer)", "Extra kľukatá (Dlhšia)", RoutingProfile.MOTO_TWISTY, isStrictRoadOnly = true, brfName = "kurve-road-extra-curvy", labelTh = "โค้งจัดเต็ม (ไกลขึ้น)"),
    NICEST("NICEST", "Nicest (Scenic)", "Najkrajšia (Vyhliadky)", RoutingProfile.MOTO_TWISTY, isStrictRoadOnly = true, brfName = "kurve-road-scenic", labelTh = "วิวสวยที่สุด"),
    NO_ENDURO("NO_ENDURO", "No OffRoad", "Bez OffRoadu", RoutingProfile.MOTO_TWISTY, isStrictRoadOnly = true, brfName = "kurve-no-enduro", labelTh = "ไม่ลงออฟโรด"),
    NO_HIGHWAYS("NO_HIGHWAYS", "No Highways", "Bez diaľnic", RoutingProfile.SHORTEST, isStrictRoadOnly = true, brfName = "kurve-road-scooter", labelTh = "เลี่ยงทางด่วน"),
    ADVENTURE("ADVENTURE", "Adventure", "Adventure mix", RoutingProfile.OFFROAD_ENDURO, isStrictRoadOnly = false, brfName = "kurve-adventure-mix", labelTh = "แอดเวนเจอร์มิกซ์"),
    GRAVEL_EXPLORER("GRAVEL_EXPLORER", "Gravel Explorer", "Šotolina Explorer", RoutingProfile.OFFROAD_ENDURO, isStrictRoadOnly = false, brfName = "kurve-gravel-explorer", labelTh = "ลุยทางลูกรัง"),
    MOSTLY_ENDURO("MOSTLY_ENDURO", "Mostly OffRoad", "Prevažne OffRoad", RoutingProfile.OFFROAD_ENDURO, isStrictRoadOnly = false, brfName = "kurve-mostly-enduro", labelTh = "เน้นออฟโรด"),
    HARD_ENDURO("HARD_ENDURO", "Hard OffRoad", "Ťažký OffRoad", RoutingProfile.OFFROAD_ENDURO, isStrictRoadOnly = false, brfName = "kurve-hard-enduro", labelTh = "ฮาร์ดออฟโรด");

    fun label(lang: AppLang): String = when (lang) {
        AppLang.SK -> labelSk
        AppLang.TH -> labelTh.ifBlank { labelEn }
        AppLang.EN -> labelEn
    }

    fun label(langCode: String): String = label(AppLang.fromCode(langCode))

    fun label(isSk: Boolean): String = label(if (isSk) AppLang.SK else AppLang.EN)

    companion object {
        fun fromCode(code: String?): RoutePreviewStyle? =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) }
    }
}

@Serializable
enum class RouteTerrainType(
    val code: String,
    val labelEn: String,
    val labelSk: String,
    val colorHex: String,
    val labelTh: String = ""
) {
    ROAD("ROAD", "Road 1st Class", "Cesta 1. tr.", "#2979FF", "ถนนสายหลัก"),
    PAVED("PAVED", "Road 2nd–3rd", "Cesta 2.–3. tr.", "#00E5FF", "ถนนลาดยางสายรอง"),
    UNPAVED("UNPAVED", "Road 4th–5th", "Cesta 4.–5. tr.", "#FFB300", "ทางลูกรัง / ดิน"),
    ENDURO("ENDURO", "Enduro", "Enduro", "#FF5722", "ทางเอนดูโร่");

    fun label(lang: AppLang): String = when (lang) {
        AppLang.SK -> labelSk
        AppLang.TH -> labelTh.ifBlank { labelEn }
        AppLang.EN -> labelEn
    }

    fun label(langCode: String): String = label(AppLang.fromCode(langCode))

    fun label(isSk: Boolean): String = label(if (isSk) AppLang.SK else AppLang.EN)
}

@Serializable
data class RouteTerrainSegment(
    val startPointIndex: Int,
    val endPointIndex: Int,
    val terrain: RouteTerrainType,
    val distanceMeters: Double
)

@Serializable
data class TerrainBreakdown(
    val roadMeters: Double = 0.0,
    val pavedMeters: Double = 0.0,
    val unpavedMeters: Double = 0.0,
    val enduroMeters: Double = 0.0
) {
    val totalMeters: Double
        get() = (roadMeters + pavedMeters + unpavedMeters + enduroMeters).coerceAtLeast(0.0)

    fun metersFor(type: RouteTerrainType): Double = when (type) {
        RouteTerrainType.ROAD -> roadMeters
        RouteTerrainType.PAVED -> pavedMeters
        RouteTerrainType.UNPAVED -> unpavedMeters
        RouteTerrainType.ENDURO -> enduroMeters
    }.coerceAtLeast(0.0)

    fun fraction(type: RouteTerrainType): Float {
        val total = totalMeters
        if (total <= 0.0) return 0f
        return (metersFor(type) / total).toFloat().coerceIn(0f, 1f)
    }

    fun percent(type: RouteTerrainType): Int = (fraction(type) * 100f).roundToInt()

    fun offroadShare(): Float = fraction(RouteTerrainType.ENDURO) + fraction(RouteTerrainType.UNPAVED)

    fun hardOffroadShare(): Float = fraction(RouteTerrainType.ENDURO)

    fun hasData(): Boolean = totalMeters > 0.0
}

@Serializable
data class RoutePoint(
    val latitude: Double,
    val longitude: Double,
    val elevationMeters: Double = 0.0
)

@Serializable
data class NogoZone(
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double
)

@Serializable
data class RouteWaypoint(
    val id: String,
    val latitude: Double,
    val longitude: Double,
    val name: String = "",
    val isShapingPoint: Boolean = false,
    val isReached: Boolean = false,
    val legProfileCode: String? = null,
    val iconCategory: String? = null
)

@Serializable
data class RouteLegSummary(
    val fromWaypointId: String,
    val toWaypointId: String,
    val profileCode: String,
    val distanceMeters: Double,
    val durationSeconds: Long,
    val elevationGainMeters: Double
)

@Serializable
data class RouteInstruction(
    val index: Int,
    val latitude: Double,
    val longitude: Double,
    val text: String,
    val turnType: String = "STRAIGHT",
    val distanceFromStartMeters: Double = 0.0,
    val distanceToNextMeters: Double = 0.0,
    val roadName: String = ""
)

@Serializable
data class ComputedRoute(
    val routeId: String,
    val name: String,
    val profileCode: String,
    val waypoints: List<RouteWaypoint>,
    val points: List<RoutePoint>,
    val legs: List<RouteLegSummary> = emptyList(),
    val instructions: List<RouteInstruction> = emptyList(),
    val distanceMeters: Double,
    val durationSeconds: Long,
    val elevationGainMeters: Double,
    val encodedPolyline: String,
    val terrainSegments: List<RouteTerrainSegment> = emptyList(),
    val terrainBreakdown: TerrainBreakdown = TerrainBreakdown(),
    val optionLabelEn: String = "",
    val optionLabelSk: String = "",
    val styleCode: String = "",
    val curveCount: Int = 0,
    val scenicPoiCount: Int = 0,
    val scenicPoiNames: List<String> = emptyList(),
    val borderAnalysis: BorderCrossingAnalysis? = null,
    val isDirectBeeline: Boolean = false,
    val optionLabelTh: String = ""
) {
    fun localizedOptionLabel(langCode: String, fallback: String = ""): String =
        localizedOptionLabel(AppLang.fromCode(langCode), fallback)

    fun localizedOptionLabel(lang: AppLang, fallback: String = ""): String {
        val styleFallback = if (styleCode.isNotBlank()) {
            RoutePreviewStyle.fromCode(styleCode)?.label(lang).orEmpty()
        } else {
            ""
        }
        return when (lang) {
            AppLang.SK -> optionLabelSk.ifBlank { styleFallback }.ifBlank { optionLabelEn }.ifBlank { fallback }
            AppLang.TH -> optionLabelTh.ifBlank { styleFallback }.ifBlank { optionLabelEn }.ifBlank { fallback }
            AppLang.EN -> optionLabelEn.ifBlank { styleFallback }.ifBlank { fallback }
        }
    }
}

/**
 * Shared EN/SK/TH localization helper for turn-by-turn navigation instructions and voice prompts.
 */
object RouteInstructionLocalization {
    private val ENGLISH_MANEUVER_PREFIXES = listOf(
        "head out", "head directly", "turn ", "sharp turn", "continue",
        "roundabout", "rotary", "depart", "arrive", "fork", "merge",
        "on ramp", "off ramp", "end of road", "new name", "notification",
        "use lane", "make a u-turn"
    )

    fun isEnglishManeuverText(text: String): Boolean {
        val lower = text.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return false
        return ENGLISH_MANEUVER_PREFIXES.any { lower.startsWith(it) }
    }

    fun formatTurnInstruction(
        turnType: String,
        roadName: String = "",
        lang: AppLang,
        slightHint: Boolean = false
    ): String {
        val road = roadName.trim()
        return when (turnType.uppercase(Locale.ROOT)) {
            "ARRIVE" -> when (lang) {
                AppLang.SK -> "Dorazili ste do cieľa"
                AppLang.TH -> "ถึงจุดหมายแล้ว"
                AppLang.EN -> "Arrive at destination"
            }
            "DEPART" -> when (lang) {
                AppLang.SK -> if (road.isNotEmpty()) "Vydajte sa po $road" else "Vydajte sa po trase"
                AppLang.TH -> if (road.isNotEmpty()) "ออกเดินทางไปตาม $road" else "ออกเดินทางตามเส้นทาง"
                AppLang.EN -> if (road.isNotEmpty()) "Head out on $road" else "Head out on route"
            }
            "ROUNDABOUT" -> when (lang) {
                AppLang.SK -> if (road.isNotEmpty()) "Vojdite na kruhový objazd smer $road" else "Vojdite na kruhový objazd"
                AppLang.TH -> if (road.isNotEmpty()) "เข้าวงเวียนมุ่งหน้า $road" else "เข้าวงเวียน"
                AppLang.EN -> if (road.isNotEmpty()) "Enter roundabout onto $road" else "Enter roundabout"
            }
            "U_TURN", "UTURN" -> when (lang) {
                AppLang.SK -> if (road.isNotEmpty()) "Otočte sa do protismeru na $road" else "Otočte sa do protismeru"
                AppLang.TH -> if (road.isNotEmpty()) "กลับรถเข้าสู่ $road" else "กลับรถ"
                AppLang.EN -> if (road.isNotEmpty()) "Make a U-turn onto $road" else "Make a U-turn"
            }
            "SHARP_LEFT" -> when (lang) {
                AppLang.SK -> if (road.isNotEmpty()) "Ostrá zákruta doľava na $road" else "Ostrá zákruta doľava"
                AppLang.TH -> if (road.isNotEmpty()) "เลี้ยวซ้ายหักศอกเข้าสู่ $road" else "เลี้ยวซ้ายหักศอก"
                AppLang.EN -> if (road.isNotEmpty()) "Sharp turn left onto $road" else "Sharp turn left"
            }
            "LEFT" -> if (slightHint) {
                when (lang) {
                    AppLang.SK -> if (road.isNotEmpty()) "Držte sa vľavo na $road" else "Držte sa vľavo"
                    AppLang.TH -> if (road.isNotEmpty()) "เบี่ยงซ้ายเข้าสู่ $road" else "เบี่ยงซ้าย"
                    AppLang.EN -> if (road.isNotEmpty()) "Bear left onto $road" else "Bear left"
                }
            } else {
                when (lang) {
                    AppLang.SK -> if (road.isNotEmpty()) "Odbočte doľava na $road" else "Odbočte doľava"
                    AppLang.TH -> if (road.isNotEmpty()) "เลี้ยวซ้ายเข้าสู่ $road" else "เลี้ยวซ้าย"
                    AppLang.EN -> if (road.isNotEmpty()) "Turn left onto $road" else "Turn left"
                }
            }
            "SHARP_RIGHT" -> when (lang) {
                AppLang.SK -> if (road.isNotEmpty()) "Ostrá zákruta doprava na $road" else "Ostrá zákruta doprava"
                AppLang.TH -> if (road.isNotEmpty()) "เลี้ยวขวาหักศอกเข้าสู่ $road" else "เลี้ยวขวาหักศอก"
                AppLang.EN -> if (road.isNotEmpty()) "Sharp turn right onto $road" else "Sharp turn right"
            }
            "RIGHT" -> if (slightHint) {
                when (lang) {
                    AppLang.SK -> if (road.isNotEmpty()) "Držte sa vpravo na $road" else "Držte sa vpravo"
                    AppLang.TH -> if (road.isNotEmpty()) "เบี่ยงขวาเข้าสู่ $road" else "เบี่ยงขวา"
                    AppLang.EN -> if (road.isNotEmpty()) "Bear right onto $road" else "Bear right"
                }
            } else {
                when (lang) {
                    AppLang.SK -> if (road.isNotEmpty()) "Odbočte doprava na $road" else "Odbočte doprava"
                    AppLang.TH -> if (road.isNotEmpty()) "เลี้ยวขวาเข้าสู่ $road" else "เลี้ยวขวา"
                    AppLang.EN -> if (road.isNotEmpty()) "Turn right onto $road" else "Turn right"
                }
            }
            else -> when (lang) {
                AppLang.SK -> if (road.isNotEmpty()) "Pokračujte rovno po $road" else "Pokračujte rovno"
                AppLang.TH -> if (road.isNotEmpty()) "ตรงไปตาม $road" else "ตรงไป"
                AppLang.EN -> if (road.isNotEmpty()) "Continue onto $road" else "Continue"
            }
        }
    }

    fun formatOsrmInstruction(
        maneuverType: String,
        modifier: String,
        roadName: String,
        turnType: String,
        lang: AppLang
    ): String {
        val modLower = modifier.lowercase(Locale.ROOT)
        if (lang == AppLang.EN) {
            return buildString {
                append(maneuverType.replaceFirstChar { it.uppercase() })
                if (modifier.isNotBlank()) append(" $modifier")
                if (roadName.isNotBlank()) append(" onto $roadName")
            }.ifBlank { "Continue" }
        }
        val slight = modLower.contains("slight")
        return formatTurnInstruction(
            turnType = turnType,
            roadName = roadName,
            lang = lang,
            slightHint = slight
        )
    }

    fun localizeInstruction(instruction: RouteInstruction, lang: AppLang): RouteInstruction {
        if (lang == AppLang.EN) return instruction
        val raw = instruction.text.trim()
        if (raw.isNotEmpty() && !isEnglishManeuverText(raw)) {
            return instruction
        }
        val lower = raw.lowercase(Locale.ROOT)
        val localizedText = when {
            lower.startsWith("head directly toward ") -> {
                val target = raw.substring("head directly toward ".length).trim()
                when (lang) {
                    AppLang.SK -> "Choďte priamo smer $target"
                    AppLang.TH -> "มุ่งหน้าตรงไปยัง $target"
                    AppLang.EN -> raw
                }
            }
            lower.startsWith("arrive at ") -> {
                val dest = raw.substring("arrive at ".length).trim()
                if (dest.isEmpty() || dest.equals("destination", ignoreCase = true)) {
                    formatTurnInstruction("ARRIVE", "", lang)
                } else {
                    when (lang) {
                        AppLang.SK -> "Dorazili ste do: $dest"
                        AppLang.TH -> "ถึง $dest แล้ว"
                        AppLang.EN -> raw
                    }
                }
            }
            else -> formatTurnInstruction(
                turnType = instruction.turnType,
                roadName = instruction.roadName,
                lang = lang,
                slightHint = lower.contains("slight")
            )
        }
        return if (localizedText == instruction.text) instruction else instruction.copy(text = localizedText)
    }

    fun localizeList(instructions: List<RouteInstruction>, lang: AppLang): List<RouteInstruction> {
        if (lang == AppLang.EN || instructions.isEmpty()) return instructions
        return instructions.map { localizeInstruction(it, lang) }
    }
}

object RouteDurationEstimator {
    private const val MIN_CURVE_ANGLE_DEG = 28.0
    private const val MIN_CURVE_SPACING_METERS = 60.0

    fun estimateDurationSeconds(
        distanceMeters: Double,
        terrainBreakdown: TerrainBreakdown,
        elevationGainMeters: Double,
        curveCount: Int,
        profile: RoutingProfile,
        rawDurationSeconds: Long = 0L
    ): Long {
        val safeDist = distanceMeters.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        if (safeDist <= 0.0) return rawDurationSeconds.coerceAtLeast(0L)

        if (profile == RoutingProfile.BICYCLE_TREKKING) {
            val bikeSpeedMps = 19.0 / 3.6
            val fallbackSeconds = (safeDist / bikeSpeedMps).roundToLong()
            val rawImpliedKmh = if (rawDurationSeconds > 0L) {
                (safeDist / rawDurationSeconds.toDouble()) * 3.6
            } else {
                0.0
            }
            val chosen = if (rawDurationSeconds > 0L && rawImpliedKmh in 10.0..30.0) {
                rawDurationSeconds
            } else {
                fallbackSeconds
            }
            return if (safeDist > 200.0) chosen.coerceAtLeast(60L) else chosen.coerceAtLeast(1L)
        }

        val roadSpeedKmh = when (profile) {
            RoutingProfile.MOTO_FAST, RoutingProfile.CAR_FASTEST -> 96.0
            else -> 84.0
        }
        val pavedSpeedKmh = when (profile) {
            RoutingProfile.MOTO_FAST, RoutingProfile.CAR_FASTEST, RoutingProfile.CAR_SHORTEST -> 68.0
            else -> 60.0
        }
        val unpavedSpeedKmh = 36.0
        val enduroSpeedKmh = 22.0

        val baseSeconds = if (terrainBreakdown.hasData()) {
            val totalBreakdown = terrainBreakdown.totalMeters
            val scale = if (totalBreakdown > 0.0) safeDist / totalBreakdown else 1.0
            val roadSec = (terrainBreakdown.roadMeters.coerceAtLeast(0.0) * scale) / (roadSpeedKmh / 3.6)
            val pavedSec = (terrainBreakdown.pavedMeters.coerceAtLeast(0.0) * scale) / (pavedSpeedKmh / 3.6)
            val unpavedSec = (terrainBreakdown.unpavedMeters.coerceAtLeast(0.0) * scale) / (unpavedSpeedKmh / 3.6)
            val enduroSec = (terrainBreakdown.enduroMeters.coerceAtLeast(0.0) * scale) / (enduroSpeedKmh / 3.6)
            roadSec + pavedSec + unpavedSec + enduroSec
        } else {
            val defaultSpeedKmh = when (RouteTerrainClassifier.defaultTerrainForProfile(profile)) {
                RouteTerrainType.ROAD -> roadSpeedKmh
                RouteTerrainType.PAVED -> pavedSpeedKmh
                RouteTerrainType.UNPAVED -> unpavedSpeedKmh
                RouteTerrainType.ENDURO -> enduroSpeedKmh
            }
            safeDist / (defaultSpeedKmh / 3.6)
        }

        val safeClimb = elevationGainMeters.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val climbPenaltySec = (safeClimb / 100.0) * 12.0
        val curvePenaltySec = curveCount.coerceAtLeast(0) * 2.5
        val estimated = (baseSeconds + climbPenaltySec + curvePenaltySec).roundToLong()

        return if (safeDist > 200.0) estimated.coerceAtLeast(60L) else estimated.coerceAtLeast(1L)
    }

    fun countCurves(points: List<RoutePoint>): Int {
        if (points.size < 3) return 0
        var count = 0
        var accMeters = 0.0
        var lastCurveDistMeters = -MIN_CURVE_SPACING_METERS
        for (i in 1 until points.size - 1) {
            val prev = points[i - 1]
            val curr = points[i]
            val next = points[i + 1]
            val d1 = GeoUtils.distanceMeters(prev.latitude, prev.longitude, curr.latitude, curr.longitude)
            val d2 = GeoUtils.distanceMeters(curr.latitude, curr.longitude, next.latitude, next.longitude)
            accMeters += d1
            if (d1 < 1.0 || d2 < 1.0) continue
            val b1 = GeoUtils.bearingDeg(prev.latitude, prev.longitude, curr.latitude, curr.longitude)
            val b2 = GeoUtils.bearingDeg(curr.latitude, curr.longitude, next.latitude, next.longitude)
            val delta = abs(GeoUtils.angleDiffDeg(b1, b2))
            if (delta >= MIN_CURVE_ANGLE_DEG && (accMeters - lastCurveDistMeters) >= MIN_CURVE_SPACING_METERS) {
                count++
                lastCurveDistMeters = accMeters
            }
        }
        return count
    }
}

object RouteTerrainClassifier {
    private val ENDURO_HIGHWAYS = setOf("path", "bridleway", "footway", "steps", "trail", "via_ferrata")
    private val HARD_ENDURO_SURFACES = setOf("mud", "sand", "rock", "roots", "snow", "ice", "moss", "clay")
    private val ENDURO_TRACKTYPES = setOf("grade4", "grade5")
    private val HARD_ENDURO_SMOOTHNESS = setOf("horrible", "very_horrible", "impassable")

    private val UNPAVED_SURFACES = setOf(
        "unpaved", "gravel", "fine_gravel", "compacted", "crushed_stone",
        "dirt", "earth", "ground", "grass", "stone", "pebblestone",
        "cobblestone", "unhewn_cobblestone", "sett", "metal_grid", "wood", "woodchips"
    )
    private val UNPAVED_TRACKTYPES = setOf("grade2", "grade3")

    private val PAVED_SURFACES = setOf(
        "asphalt", "paved", "concrete", "concrete:plates", "concrete:lanes",
        "paving_stones", "chipseal", "bricks", "brick"
    )
    private val MAJOR_ROAD_HIGHWAYS = setOf(
        "motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link"
    )
    private val STANDARD_MOTOR_HIGHWAYS = setOf(
        "motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link",
        "secondary", "secondary_link", "tertiary", "tertiary_link", "residential", "living_street"
    )

    fun parseWayKeyValues(wayKeyValues: String): Map<String, String> {
        if (wayKeyValues.isBlank()) return emptyMap()
        val out = HashMap<String, String>()
        wayKeyValues.trim().split(' ').forEach { token ->
            val eq = token.indexOf('=')
            if (eq > 0 && eq < token.length - 1) {
                val k = token.substring(0, eq).trim().lowercase()
                val v = token.substring(eq + 1).trim().lowercase()
                if (k.isNotEmpty() && v.isNotEmpty()) out[k] = v
            }
        }
        return out
    }

    fun classifyOsmWayTags(wayKeyValues: String): RouteTerrainType {
        val tags = parseWayKeyValues(wayKeyValues)
        if (tags.isEmpty()) return RouteTerrainType.PAVED
        val highway = tags["highway"].orEmpty()
        val surface = tags["surface"].orEmpty()
        val tracktype = tags["tracktype"].orEmpty()
        val smoothness = tags["smoothness"].orEmpty()

        if (surface in PAVED_SURFACES) {
            return if (highway in MAJOR_ROAD_HIGHWAYS) RouteTerrainType.ROAD else RouteTerrainType.PAVED
        }

        val mtbScale = tags["mtb:scale"]
        val hasHardMtbScale = mtbScale != null && mtbScale != "0" && mtbScale != "0-" &&
            highway !in STANDARD_MOTOR_HIGHWAYS
        val isHardSmoothness = smoothness in HARD_ENDURO_SMOOTHNESS && (
            highway == "track" ||
                highway in ENDURO_HIGHWAYS ||
                surface in UNPAVED_SURFACES ||
                surface in HARD_ENDURO_SURFACES
            )

        if (
            highway in ENDURO_HIGHWAYS ||
            tags["4wd_only"] == "yes" ||
            tags.containsKey("sac_scale") ||
            hasHardMtbScale ||
            tracktype in ENDURO_TRACKTYPES ||
            surface in HARD_ENDURO_SURFACES ||
            isHardSmoothness
        ) {
            return RouteTerrainType.ENDURO
        }

        if (
            surface in UNPAVED_SURFACES ||
            tracktype in UNPAVED_TRACKTYPES ||
            (highway == "track" && tracktype != "grade1")
        ) {
            return RouteTerrainType.UNPAVED
        }

        return if (highway in MAJOR_ROAD_HIGHWAYS) RouteTerrainType.ROAD else RouteTerrainType.PAVED
    }

    /**
     * Classifies each exact polyline edge (i-1 -> i) directly from per-node BRouter [nodeWayKeyValues].
     */
    fun classifyFromNodeWayKeyValues(
        points: List<RoutePoint>,
        nodeWayKeyValues: List<String?>,
        fallbackProfile: RoutingProfile
    ): Pair<List<RouteTerrainSegment>, TerrainBreakdown> {
        if (points.size < 2) return emptyList<RouteTerrainSegment>() to TerrainBreakdown()
        val rawSegments = ArrayList<RouteTerrainSegment>(points.size - 1)
        var lastValidTags: String? = null
        val defaultTerrain = defaultTerrainForProfile(fallbackProfile)

        for (i in 1..points.lastIndex) {
            val a = points[i - 1]
            val b = points[i]
            val dist = GeoUtils.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
            val edgeKv = nodeWayKeyValues.getOrNull(i)?.trim()
            val effectiveKv = if (!edgeKv.isNullOrEmpty()) {
                lastValidTags = edgeKv
                edgeKv
            } else {
                lastValidTags
            }
            val terrain = if (effectiveKv != null) {
                classifyOsmWayTags(effectiveKv)
            } else {
                defaultTerrain
            }
            rawSegments.add(RouteTerrainSegment(i - 1, i, terrain, dist))
        }

        val merged = mergeAdjacentSegments(rawSegments)
        return merged to summarizeBreakdown(merged)
    }

    /**
     * Parses BRouter `OsmTrack.aggregateMessages()` lines (13 tab-separated columns where col 0=lon microdeg,
     * col 1=lat microdeg, col 3=linkdist meters, col 9=wayKeyValues) and aligns them to [points].
     */
    fun classifyFromBrouterMessages(
        points: List<RoutePoint>,
        messages: List<String>,
        fallbackProfile: RoutingProfile
    ): Pair<List<RouteTerrainSegment>, TerrainBreakdown> {
        if (points.size < 2) return emptyList<RouteTerrainSegment>() to TerrainBreakdown()
        if (messages.isEmpty()) return buildFallbackSegments(points, fallbackProfile)

        val cumDist = buildCumulativeDistances(points)
        val totalPolylineDist = cumDist.lastOrNull() ?: 0.0
        if (totalPolylineDist <= 1.0) return buildFallbackSegments(points, fallbackProfile)

        val rawSegments = mutableListOf<RouteTerrainSegment>()
        var cursorIdx = 0
        var accMsgDist = 0.0

        for (line in messages) {
            val cols = line.split('\t')
            if (cols.size < 10) continue
            val linkDist = cols[3].trim().toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
            val wayKv = cols[9].trim()
            if (linkDist <= 0.0) continue

            val terrain = classifyOsmWayTags(wayKv)
            accMsgDist += linkDist

            val endIdx = findNextPointIndexByDistance(
                cumDist = cumDist,
                startIdx = cursorIdx,
                targetCumDist = accMsgDist
            )
            if (endIdx > cursorIdx) {
                val segDist = (cumDist[endIdx] - cumDist[cursorIdx]).coerceAtLeast(0.0)
                rawSegments.add(RouteTerrainSegment(cursorIdx, endIdx, terrain, segDist))
                cursorIdx = endIdx
            }
        }

        if (cursorIdx < points.lastIndex) {
            val tailDist = (cumDist.last() - cumDist[cursorIdx]).coerceAtLeast(0.0)
            val tailTerrain = if (tailDist > 100.0) {
                dominantTerrain(rawSegments) ?: defaultTerrainForProfile(fallbackProfile)
            } else {
                rawSegments.lastOrNull()?.terrain ?: defaultTerrainForProfile(fallbackProfile)
            }
            rawSegments.add(
                RouteTerrainSegment(
                    startPointIndex = cursorIdx,
                    endPointIndex = points.lastIndex,
                    terrain = tailTerrain,
                    distanceMeters = tailDist
                )
            )
        }

        if (rawSegments.isEmpty()) return buildFallbackSegments(points, fallbackProfile)
        val merged = mergeAdjacentSegments(rawSegments)
        return merged to summarizeBreakdown(merged)
    }

    private fun dominantTerrain(segments: List<RouteTerrainSegment>): RouteTerrainType? {
        if (segments.isEmpty()) return null
        val sums = EnumMap<RouteTerrainType, Double>(RouteTerrainType::class.java)
        for (seg in segments) {
            val d = seg.distanceMeters.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
            sums[seg.terrain] = (sums[seg.terrain] ?: 0.0) + d
        }
        return sums.maxByOrNull { it.value }?.key
    }

    fun defaultTerrainForProfile(profile: RoutingProfile): RouteTerrainType = when (profile) {
        RoutingProfile.CAR_FASTEST -> RouteTerrainType.ROAD
        RoutingProfile.OFFROAD_ENDURO -> RouteTerrainType.UNPAVED
        RoutingProfile.MOTO_FAST -> RouteTerrainType.ROAD
        RoutingProfile.MOTO_TWISTY,
        RoutingProfile.CAR_SHORTEST,
        RoutingProfile.BICYCLE_TREKKING,
        RoutingProfile.SHORTEST -> RouteTerrainType.PAVED
    }

    fun buildFallbackSegments(
        points: List<RoutePoint>,
        profile: RoutingProfile
    ): Pair<List<RouteTerrainSegment>, TerrainBreakdown> {
        if (points.size < 2) return emptyList<RouteTerrainSegment>() to TerrainBreakdown()
        val cumDist = buildCumulativeDistances(points)
        val total = cumDist.lastOrNull() ?: 0.0
        val terrain = defaultTerrainForProfile(profile)
        val segs = listOf(RouteTerrainSegment(0, points.lastIndex, terrain, total))
        return segs to summarizeBreakdown(segs)
    }

    fun mergeAdjacentSegments(segments: List<RouteTerrainSegment>): List<RouteTerrainSegment> {
        if (segments.isEmpty()) return emptyList()
        val out = mutableListOf<RouteTerrainSegment>()
        for (seg in segments) {
            if (seg.endPointIndex <= seg.startPointIndex) continue
            val prev = out.lastOrNull()
            if (prev != null && prev.terrain == seg.terrain && prev.endPointIndex == seg.startPointIndex) {
                out[out.lastIndex] = prev.copy(
                    endPointIndex = seg.endPointIndex,
                    distanceMeters = prev.distanceMeters + seg.distanceMeters
                )
            } else {
                out.add(seg)
            }
        }
        return out
    }

    fun summarizeBreakdown(segments: List<RouteTerrainSegment>): TerrainBreakdown {
        var road = 0.0
        var paved = 0.0
        var unpaved = 0.0
        var enduro = 0.0
        for (seg in segments) {
            val d = seg.distanceMeters.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
            when (seg.terrain) {
                RouteTerrainType.ROAD -> road += d
                RouteTerrainType.PAVED -> paved += d
                RouteTerrainType.UNPAVED -> unpaved += d
                RouteTerrainType.ENDURO -> enduro += d
            }
        }
        return TerrainBreakdown(
            roadMeters = road,
            pavedMeters = paved,
            unpavedMeters = unpaved,
            enduroMeters = enduro
        )
    }

    fun buildCumulativeDistances(points: List<RoutePoint>): DoubleArray {
        val cum = DoubleArray(points.size)
        var acc = 0.0
        for (i in 1 until points.size) {
            acc += GeoUtils.distanceMeters(
                points[i - 1].latitude, points[i - 1].longitude,
                points[i].latitude, points[i].longitude
            )
            cum[i] = acc
        }
        return cum
    }

    private fun findNextPointIndexByDistance(
        cumDist: DoubleArray,
        startIdx: Int,
        targetCumDist: Double
    ): Int {
        val last = cumDist.lastIndex
        if (startIdx >= last) return last
        // Wait until cumulative message distance crosses at least the midpoint of the next edge
        val nextEdgeMid = (cumDist[startIdx] + cumDist[startIdx + 1]) * 0.5
        if (targetCumDist < nextEdgeMid) return startIdx
        var idx = startIdx + 1
        while (idx < last && cumDist[idx] < targetCumDist) {
            idx++
        }
        if (idx - 1 > startIdx) {
            val dPrev = abs(targetCumDist - cumDist[idx - 1])
            val dCurr = abs(cumDist[idx] - targetCumDist)
            if (dPrev <= dCurr) return idx - 1
        }
        return idx.coerceIn(startIdx + 1, last)
    }
}

object GeoUtils {
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (!lat1.isFinite() || !lon1.isFinite() || !lat2.isFinite() || !lon2.isFinite()) return 0.0
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dPhi = Math.toRadians(lat2 - lat1)
        val dLambda = Math.toRadians(lon2 - lon1)
        val a = sin(dPhi / 2.0).pow(2.0) + cos(phi1) * cos(phi2) * sin(dLambda / 2.0).pow(2.0)
        val c = 2.0 * atan2(sqrt(a.coerceIn(0.0, 1.0)), sqrt((1.0 - a).coerceIn(0.0, 1.0)))
        return (EARTH_RADIUS_M * c).takeIf { it.isFinite() } ?: 0.0
    }

    fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (!lat1.isFinite() || !lon1.isFinite() || !lat2.isFinite() || !lon2.isFinite()) return 0.0
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLon = Math.toRadians(lon2 - lon1)
        val y = sin(dLon) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
        val deg = Math.toDegrees(atan2(y, x))
        return if (deg.isFinite()) ((deg % 360.0) + 360.0) % 360.0 else 0.0
    }

    fun angleDiffDeg(a: Double, b: Double): Double {
        var diff = (b - a) % 360.0
        if (diff > 180.0) diff -= 360.0
        if (diff < -180.0) diff += 360.0
        return diff.takeIf { it.isFinite() } ?: 0.0
    }

    /** Approximate minimum distance from point (lat, lon) to polyline in meters. */
    fun minDistanceToPolylineMeters(lat: Double, lon: Double, polyline: List<RoutePoint>): Pair<Double, Int> {
        if (polyline.isEmpty()) return Double.MAX_VALUE to -1
        if (polyline.size == 1) return distanceMeters(lat, lon, polyline[0].latitude, polyline[0].longitude) to 0
        var bestDist = Double.MAX_VALUE
        var bestIdx = 0
        val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.15)
        for (i in 0 until polyline.size - 1) {
            val a = polyline[i]
            val b = polyline[i + 1]
            val ax = (a.longitude - lon) * cosLat * 111_320.0
            val ay = (a.latitude - lat) * 110_574.0
            val bx = (b.longitude - lon) * cosLat * 111_320.0
            val by = (b.latitude - lat) * 110_574.0
            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            val t = if (lenSq > 1e-6) (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0) else 0.0
            val px = ax + t * dx
            val py = ay + t * dy
            val d = sqrt(px * px + py * py).takeIf { it.isFinite() } ?: Double.MAX_VALUE
            if (d < bestDist) {
                bestDist = d
                bestIdx = if (t < 0.5) i else i + 1
            }
        }
        return bestDist to bestIdx
    }

    fun interpolatePoint(a: RoutePoint, b: RoutePoint, fraction: Double): RoutePoint {
        val f = fraction.coerceIn(0.0, 1.0)
        return RoutePoint(
            latitude = a.latitude + (b.latitude - a.latitude) * f,
            longitude = a.longitude + (b.longitude - a.longitude) * f,
            elevationMeters = a.elevationMeters + (b.elevationMeters - a.elevationMeters) * f
        )
    }
}

object PolylineCodec {
    fun encode(points: List<RoutePoint>): String {
        val sb = StringBuilder()
        var prevLat = 0L
        var prevLon = 0L
        for (p in points) {
            if (!p.latitude.isFinite() || !p.longitude.isFinite()) continue
            val lat = (p.latitude * 1e5).roundToLong()
            val lon = (p.longitude * 1e5).roundToLong()
            encodeValue(lat - prevLat, sb)
            encodeValue(lon - prevLon, sb)
            prevLat = lat
            prevLon = lon
        }
        return sb.toString()
    }

    fun decode(encoded: String): List<RoutePoint> {
        if (encoded.isBlank()) return emptyList()
        val result = mutableListOf<RoutePoint>()
        var index = 0
        var lat = 0L
        var lon = 0L
        val len = encoded.length
        while (index < len) {
            var shift = 0
            var resultVal = 0L
            var b: Int
            do {
                if (index >= len) return result
                b = encoded[index++].code - 63
                resultVal = resultVal or ((b and 0x1f).toLong() shl shift)
                shift += 5
            } while (b >= 0x20)
            val dLat = if ((resultVal and 1L) != 0L) (resultVal shr 1).inv() else (resultVal shr 1)
            lat += dLat

            shift = 0
            resultVal = 0L
            do {
                if (index >= len) return result
                b = encoded[index++].code - 63
                resultVal = resultVal or ((b and 0x1f).toLong() shl shift)
                shift += 5
            } while (b >= 0x20)
            val dLon = if ((resultVal and 1L) != 0L) (resultVal shr 1).inv() else (resultVal shr 1)
            lon += dLon

            val latDeg = lat / 1e5
            val lonDeg = lon / 1e5
            if (latDeg in -90.0..90.0 && lonDeg in -180.0..180.0) {
                result.add(RoutePoint(latDeg, lonDeg))
            }
        }
        return result
    }

    private fun encodeValue(value: Long, sb: StringBuilder) {
        var v = if (value < 0) (value shl 1).inv() else (value shl 1)
        while (v >= 0x20) {
            sb.append(((0x20L or (v and 0x1fL)) + 63L).toInt().toChar())
            v = v shr 5
        }
        sb.append((v + 63L).toInt().toChar())
    }

    /**
     * Trims a polyline to only the forward N km starting from the nearest point to (originLat, originLon).
     * Crucial for Google Places API searchAlongRouteParameters on circular/loop routes where start ~= destination.
     */
    fun trimPolylineForwardKm(
        points: List<RoutePoint>,
        originLat: Double,
        originLon: Double,
        maxForwardKm: Double = 35.0
    ): List<RoutePoint> {
        if (points.size <= 1) return points
        val (_, startIdx) = GeoUtils.minDistanceToPolylineMeters(originLat, originLon, points)
        val out = mutableListOf(points[startIdx])
        var accMeters = 0.0
        val maxMeters = maxForwardKm.coerceIn(5.0, 80.0) * 1000.0
        for (i in startIdx + 1 until points.size) {
            val seg = GeoUtils.distanceMeters(
                points[i - 1].latitude, points[i - 1].longitude,
                points[i].latitude, points[i].longitude
            )
            accMeters += seg
            out.add(points[i])
            if (accMeters >= maxMeters) break
        }
        return out
    }
}
