package com.motogeek.telemetry.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.motogeek.telemetry.data.local.MotorcycleEntity

@Immutable
enum class MotoThemeType(
    val code: String,
    val labelEn: String,
    val labelSk: String,
    val labelTh: String,
    val taglineEn: String,
    val taglineSk: String
) {
    ADVENTURE(
        code = "ADVENTURE",
        labelEn = "Adventure",
        labelSk = "Adventure",
        labelTh = "แอดเวนเจอร์",
        taglineEn = "High-visibility amber & teal expedition cockpit",
        taglineSk = "Vysoko kontrastný expedičný kokpit"
    ),
    ENDURO(
        code = "ENDURO",
        labelEn = "Enduro",
        labelSk = "Enduro",
        labelTh = "เอนดูโร่",
        taglineEn = "Trail-ready neon lime & orange off-road contrast",
        taglineSk = "Neónový terénny kontrast do prachu a blata"
    ),
    STREET(
        code = "STREET",
        labelEn = "Street / Naked",
        labelSk = "Street / Naháč",
        labelTh = "สตรีท / เน็กเก็ต",
        taglineEn = "Sharp ice-cyan & violet urban telemetry",
        taglineSk = "Ostrá mestská telemetria s ľadovou azúrovou"
    ),
    SPORT(
        code = "SPORT",
        labelEn = "Sport",
        labelSk = "Šport",
        labelTh = "สปอร์ต",
        taglineEn = "Track-bred redline crimson & race amber",
        taglineSk = "Okruhový kokpit v pretekárskej karmínovej"
    ),
    TOURING(
        code = "TOURING",
        labelEn = "Touring",
        labelSk = "Turistická",
        labelTh = "ทัวริ่ง",
        taglineEn = "Calm sapphire & warm gold long-haul clarity",
        taglineSk = "Pokojná zafírová čitateľnosť na dlhé trasy"
    ),
    CRUISER(
        code = "CRUISER",
        labelEn = "Cruiser",
        labelSk = "Cruiser",
        labelTh = "ครูซเซอร์",
        taglineEn = "Warm copper & brushed chrome classic gauge feel",
        taglineSk = "Teplá medená a chrómová klasika budíkov"
    ),
    SCOOTER(
        code = "SCOOTER",
        labelEn = "Scooter",
        labelSk = "Skúter",
        labelTh = "สกู๊ตเตอร์",
        taglineEn = "Clean mint & sky-blue city commuter display",
        taglineSk = "Čistý mestský displej v mätovej a modrej"
    ),
    UNIVERSAL(
        code = "UNIVERSAL",
        labelEn = "Universal",
        labelSk = "Univerzálna",
        labelTh = "ทั่วไป",
        taglineEn = "Classic ApexCarbon motorsport orange & cyan",
        taglineSk = "Klasická ApexCarbon oranžová a azúrová"
    );

    fun label(lang: AppLang): String = lang.pick(labelEn, labelSk, labelTh)

    companion object {
        fun fromCode(code: String?): MotoThemeType? {
            val normalized = code?.trim()?.uppercase().orEmpty()
            if (normalized.isEmpty()) return null
            return entries.firstOrNull { it.code == normalized }
        }
    }
}

@Immutable
data class MotoThemePalette(
    val type: MotoThemeType,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val cardHeaderBg: Color,
    val primary: Color,
    val onPrimary: Color,
    val secondary: Color,
    val onSecondary: Color,
    val tertiary: Color,
    val border: Color,
    val accentBorder: Color,
    val success: Color = Color(0xFF00E676),
    val warning: Color = Color(0xFFFFD100),
    val danger: Color = Color(0xFFFF1744),
    val gaugeGlow: Color,
    val textPrimary: Color = Color.White,
    val textMuted: Color = Color(0xFFB8C2D0)
) {
    companion object {
        private val PALETTES: Map<MotoThemeType, MotoThemePalette> = mapOf(
            MotoThemeType.ADVENTURE to MotoThemePalette(
                type = MotoThemeType.ADVENTURE,
                background = Color(0xFF0A0D12),
                surface = Color(0xFF121720),
                surfaceElevated = Color(0xFF1A2230),
                cardHeaderBg = Color(0xFF0E141D),
                primary = Color(0xFFFFD100),
                onPrimary = Color.Black,
                secondary = Color(0xFF12B5CB),
                onSecondary = Color.Black,
                tertiary = Color(0xFFFF9F1C),
                border = Color(0xFF2E3A4D),
                accentBorder = Color(0x66FFD100),
                gaugeGlow = Color(0x40FFD100)
            ),
            MotoThemeType.ENDURO to MotoThemePalette(
                type = MotoThemeType.ENDURO,
                background = Color(0xFF0A0F0C),
                surface = Color(0xFF121A15),
                surfaceElevated = Color(0xFF1B261F),
                cardHeaderBg = Color(0xFF0E1811),
                primary = Color(0xFFAEEA00),
                onPrimary = Color.Black,
                secondary = Color(0xFFFF6D00),
                onSecondary = Color.Black,
                tertiary = Color(0xFFFFD600),
                border = Color(0xFF2B3D30),
                accentBorder = Color(0x66AEEA00),
                gaugeGlow = Color(0x40AEEA00)
            ),
            MotoThemeType.STREET to MotoThemePalette(
                type = MotoThemeType.STREET,
                background = Color(0xFF090C14),
                surface = Color(0xFF111624),
                surfaceElevated = Color(0xFF1A2236),
                cardHeaderBg = Color(0xFF0D1220),
                primary = Color(0xFF00E5FF),
                onPrimary = Color.Black,
                secondary = Color(0xFFB388FF),
                onSecondary = Color.Black,
                tertiary = Color(0xFF1DE9B6),
                border = Color(0xFF26334D),
                accentBorder = Color(0x6600E5FF),
                gaugeGlow = Color(0x4000E5FF)
            ),
            MotoThemeType.SPORT to MotoThemePalette(
                type = MotoThemeType.SPORT,
                background = Color(0xFF0B090C),
                surface = Color(0xFF151117),
                surfaceElevated = Color(0xFF211A24),
                cardHeaderBg = Color(0xFF160D11),
                primary = Color(0xFFFF1E42),
                onPrimary = Color.White,
                secondary = Color(0xFFFF9100),
                onSecondary = Color.Black,
                tertiary = Color(0xFF00E5FF),
                border = Color(0xFF3B2630),
                accentBorder = Color(0x66FF1E42),
                gaugeGlow = Color(0x40FF1E42)
            ),
            MotoThemeType.TOURING to MotoThemePalette(
                type = MotoThemeType.TOURING,
                background = Color(0xFF090D16),
                surface = Color(0xFF111827),
                surfaceElevated = Color(0xFF1B263B),
                cardHeaderBg = Color(0xFF0C1422),
                primary = Color(0xFF38BDF8),
                onPrimary = Color.Black,
                secondary = Color(0xFFFBBF24),
                onSecondary = Color.Black,
                tertiary = Color(0xFF34D399),
                border = Color(0xFF283752),
                accentBorder = Color(0x6638BDF8),
                gaugeGlow = Color(0x4038BDF8)
            ),
            MotoThemeType.CRUISER to MotoThemePalette(
                type = MotoThemeType.CRUISER,
                background = Color(0xFF0E0C0A),
                surface = Color(0xFF191512),
                surfaceElevated = Color(0xFF26201B),
                cardHeaderBg = Color(0xFF18120E),
                primary = Color(0xFFE68A3E),
                onPrimary = Color.Black,
                secondary = Color(0xFFCBD5E1),
                onSecondary = Color.Black,
                tertiary = Color(0xFFF5C451),
                border = Color(0xFF3D3229),
                accentBorder = Color(0x66E68A3E),
                gaugeGlow = Color(0x40E68A3E)
            ),
            MotoThemeType.SCOOTER to MotoThemePalette(
                type = MotoThemeType.SCOOTER,
                background = Color(0xFF0A0F12),
                surface = Color(0xFF121B20),
                surfaceElevated = Color(0xFF1C2930),
                cardHeaderBg = Color(0xFF0D171C),
                primary = Color(0xFF00E6A8),
                onPrimary = Color.Black,
                secondary = Color(0xFF38BDF8),
                onSecondary = Color.Black,
                tertiary = Color(0xFFFACC15),
                border = Color(0xFF2A3E48),
                accentBorder = Color(0x6600E6A8),
                gaugeGlow = Color(0x4000E6A8)
            ),
            MotoThemeType.UNIVERSAL to MotoThemePalette(
                type = MotoThemeType.UNIVERSAL,
                background = Color(0xFF0B0E14),
                surface = Color(0xFF131822),
                surfaceElevated = Color(0xFF1C2331),
                cardHeaderBg = Color(0xFF10151F),
                primary = Color(0xFFFF5F1F),
                onPrimary = Color.White,
                secondary = Color(0xFF00E5FF),
                onSecondary = Color.Black,
                tertiary = Color(0xFFFFEA00),
                border = Color(0xFF2A3447),
                accentBorder = Color(0x66FF5F1F),
                gaugeGlow = Color(0x40FF5F1F)
            )
        )

        fun forType(type: MotoThemeType): MotoThemePalette =
            PALETTES.getValue(type)
    }
}

/**
 * Pure-JVM resolver mapping explicit theme overrides or active motorcycle metadata
 * to one of the 8 high-contrast motorcycle-type cockpit themes.
 */
object BikeTypeThemeResolver {
    private val WORD_EXC_REGEX = Regex("(?<![a-z])exc(?![a-z])")
    private val WORD_ADV_REGEX = Regex("(?<![a-z])adv(?![a-z])")
    private val WORD_MX_REGEX = Regex("(?<![a-z])mx(?![a-z])")
    private val WORD_CLICK_REGEX = Regex("(?<![a-z])click(?![a-z])")

    private val ADVENTURE_SIGNATURES = listOf(
        "v-strom", "vstrom", "dl650", "r1250gs", "tenere", "ténéré", "africa twin", "versys"
    )
    private val ENDURO_SIGNATURES = listOf(
        "crf250l", "crf300l", "klx", "drz", "dr650", "enduro"
    )
    private val SPORT_SIGNATURES = listOf(
        "panigale", "cbr", "gsx-r", "gsxr", "yzf-r", "zx-6r", "zx-10r", "s1000rr", "rsv4", "ninja"
    )
    private val TOURING_SIGNATURES = listOf(
        "goldwing", "gold wing", "r1250rt", "fjr", "tracer", "nt1100", "k1600"
    )
    private val CRUISER_SIGNATURES = listOf(
        "harley", "indian", "rebel", "vulcan", "boulevard", "shadow", "bonneville", "sportster", "diavel"
    )
    private val SCOOTER_SIGNATURES = listOf(
        "vespa", "pcx", "nmax", "xmax", "tmax", "forza", "burgman", "aerox"
    )
    private val STREET_SIGNATURES = listOf(
        "mt-07", "mt-09", "mt-10", "z900", "z650", "duke", "monster", "cb650",
        "hornet", "sv650", "street triple", "speed triple", "xsr"
    )

    fun resolveForOverrideOrBike(overrideCode: String?, bike: MotorcycleEntity?): MotoThemeType {
        MotoThemeType.fromCode(overrideCode)?.let { return it }
        if (bike == null) return MotoThemeType.UNIVERSAL
        return resolveFromBikeMetadata(
            type = bike.type,
            make = bike.make,
            model = bike.model,
            name = bike.name,
            vehicleProfileType = bike.vehicleProfileType
        )
    }

    fun resolveFromBikeMetadata(
        type: String?,
        make: String?,
        model: String?,
        name: String?,
        vehicleProfileType: String?
    ): MotoThemeType {
        resolveExplicitType(type)?.let { return it }

        val meta = listOfNotNull(make, model, name)
            .joinToString(" ")
            .trim()
            .lowercase()

        if (meta.isNotEmpty()) {
            when {
                ADVENTURE_SIGNATURES.any { it in meta } -> return MotoThemeType.ADVENTURE
                WORD_EXC_REGEX.containsMatchIn(meta) || ENDURO_SIGNATURES.any { it in meta } -> return MotoThemeType.ENDURO
                SPORT_SIGNATURES.any { it in meta } -> return MotoThemeType.SPORT
                TOURING_SIGNATURES.any { it in meta } -> return MotoThemeType.TOURING
                CRUISER_SIGNATURES.any { it in meta } -> return MotoThemeType.CRUISER
                WORD_CLICK_REGEX.containsMatchIn(meta) || SCOOTER_SIGNATURES.any { it in meta } -> return MotoThemeType.SCOOTER
                STREET_SIGNATURES.any { it in meta } -> return MotoThemeType.STREET
            }
        }

        return if (vehicleProfileType?.trim()?.uppercase() == "MOTO_OFFROAD") {
            MotoThemeType.ENDURO
        } else {
            MotoThemeType.UNIVERSAL
        }
    }

    private fun resolveExplicitType(rawType: String?): MotoThemeType? {
        val norm = rawType?.trim()?.lowercase().orEmpty()
        if (norm.isEmpty()) return null

        return when {
            "universal" in norm -> MotoThemeType.UNIVERSAL
            "enduro" in norm || "offroad" in norm || "off-road" in norm || "off road" in norm ||
                "dirt" in norm || "motocross" in norm || WORD_MX_REGEX.containsMatchIn(norm) -> MotoThemeType.ENDURO
            "adventure" in norm || "dual sport" in norm || "dual-sport" in norm || "dualsport" in norm ||
                "rally" in norm || WORD_ADV_REGEX.containsMatchIn(norm) -> MotoThemeType.ADVENTURE
            "touring" in norm || "tourer" in norm -> MotoThemeType.TOURING
            "scooter" in norm || "moped" in norm -> MotoThemeType.SCOOTER
            "cruiser" in norm || "chopper" in norm || "bobber" in norm || "bagger" in norm -> MotoThemeType.CRUISER
            "street" in norm || "naked" in norm || "roadster" in norm || "streetfighter" in norm -> MotoThemeType.STREET
            "sport" in norm || "supersport" in norm || "superbike" in norm || "racing" in norm ||
                "track" in norm -> MotoThemeType.SPORT
            else -> null
        }
    }
}
