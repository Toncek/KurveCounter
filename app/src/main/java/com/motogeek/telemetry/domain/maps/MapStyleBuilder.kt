package com.motogeek.telemetry.domain.maps

import com.motogeek.telemetry.ui.theme.AppLang
import java.io.File

enum class MapVisualTheme(val code: String) {
    DAY("DAY"),
    NIGHT("NIGHT"),
    OFFROAD_TOPO("OFFROAD_TOPO")
}

enum class MapColorPreset(
    val code: String,
    val labelEn: String,
    val labelSk: String,
    val swatchHex: String,
    val hueRotateDeg: Float,
    val saturation: Float,
    val contrast: Float,
    val brightness: Float,
    val bgHex: String,
    val waterHex: String,
    val parkHex: String,
    val roadMajorHex: String,
    val roadMinorHex: String,
    val labelTh: String = labelEn
) {
    DEFAULT("DEFAULT", "Standard", "Štandard", "#EEF0E8", 0f, 0f, 0f, 1.0f, "#EEF0E8", "#9ED4F0", "#C9E4C5", "#F5A623", "#FFFFFF", "มาตรฐาน"),
    DARK_NIGHT("DARK_NIGHT", "Dark Night", "Tmavá noc", "#101826", 0f, -0.35f, 0.25f, 0.55f, "#0B0E14", "#0E2238", "#122419", "#FF9100", "#2C3545", "กลางคืนมืด"),
    HIGH_CONTRAST("HIGH_CONTRAST", "High Contrast", "Vysoký kontrast", "#FFEE58", 0f, 0.35f, 0.55f, 1.05f, "#080808", "#00B0FF", "#1B5E20", "#FFEE58", "#E0E0E0", "คอนทราสต์สูง"),
    TOPO_WARM("TOPO_WARM", "Warm Topo", "Teplé Topo", "#D7C49E", -12f, 0.15f, 0.12f, 0.96f, "#EFE6D5", "#6BAED6", "#A1C181", "#D97706", "#FAF3E0", "โทโปโทนอุ่น"),
    MOTO_AMBER("MOTO_AMBER", "Kurve Amber", "Kurve Amber", "#FF9100", 18f, -0.15f, 0.28f, 0.72f, "#14110E", "#192A3E", "#1C2B1E", "#FF9100", "#4A3C2C", "Kurve อำพัน"),
    CUSTOM("CUSTOM", "Custom", "Vlastné", "#00E5FF", 0f, 0f, 0f, 1.0f, "#181C24", "#1F4E79", "#244732", "#FF9100", "#556070", "กำหนดเอง");

    fun label(lang: AppLang): String = lang.pick(labelEn, labelSk, labelTh)

    fun label(langCode: String): String = label(AppLang.fromCode(langCode))

    fun label(isSk: Boolean): String = label(if (isSk) AppLang.SK else AppLang.EN)

    companion object {
        fun fromCode(code: String?): MapColorPreset =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: DEFAULT
    }
}

data class MapColorConfig(
    val presetCode: String = MapColorPreset.DEFAULT.code,
    val routeLineColorHex: String = "#00E5FF",
    val hueRotateDeg: Float = 0f,
    val saturation: Float = 0f,
    val contrast: Float = 0f,
    val brightness: Float = 1f
) {
    val preset: MapColorPreset get() = MapColorPreset.fromCode(presetCode)
    val safeHue: Float get() = if (hueRotateDeg.isFinite()) hueRotateDeg.coerceIn(-180f, 180f) else 0f
    val safeSat: Float get() = if (saturation.isFinite()) saturation.coerceIn(-1f, 1f) else 0f
    val safeContrast: Float get() = if (contrast.isFinite()) contrast.coerceIn(-0.5f, 0.8f) else 0f
    val safeBrightness: Float get() = if (brightness.isFinite()) brightness.coerceIn(0.3f, 1.3f) else 1f
    val safeRouteHex: String get() = routeLineColorHex.takeIf { it.matches(Regex("^#[0-9A-Fa-f]{6}$")) } ?: "#00E5FF"

    companion object {
        val ROUTE_COLOR_SWATCHES = listOf(
            "#00E5FF" to "Cyan",
            "#FF9100" to "Amber",
            "#00E676" to "Neon Green",
            "#FF1744" to "Red",
            "#E040FB" to "Magenta",
            "#2979FF" to "Blue",
            "#FFFFFF" to "White"
        )
    }
}

data class MapSourceOption(
    val id: String,
    val titleEn: String,
    val titleSk: String,
    val subtitleEn: String,
    val subtitleSk: String,
    val isOffline: Boolean,
    val kind: String, // "ONLINE_VECTOR", "ONLINE_RASTER", "MAPSFORGE_MAP", "PMTILES", "STYLE_JSON"
    val attributionText: String = "© OpenStreetMap contributors",
    val attributionUrl: String = "https://www.openstreetmap.org/copyright",
    val titleTh: String = titleEn,
    val subtitleTh: String = subtitleEn
) {
    fun title(lang: AppLang): String = lang.pick(titleEn, titleSk, titleTh)

    fun title(langCode: String): String = title(AppLang.fromCode(langCode))

    fun title(isSk: Boolean): String = title(if (isSk) AppLang.SK else AppLang.EN)

    fun subtitle(lang: AppLang): String = lang.pick(subtitleEn, subtitleSk, subtitleTh)

    fun subtitle(langCode: String): String = subtitle(AppLang.fromCode(langCode))

    fun subtitle(isSk: Boolean): String = subtitle(if (isSk) AppLang.SK else AppLang.EN)
}

data class ResolvedMapStyle(
    val sourceId: String,
    val styleUrl: String? = null,
    val styleJson: String? = null
)

data class MapRenderOptions(
    val mapLabelLanguage: String = "",
    val mapTextScale: Float = 1.0f,
    val mapsforgeRenderTheme: String = "AUTO",
    val mapsforgeThemeStyleId: String = "",
    val disabledMapsforgeOverlays: Set<String> = emptySet(),
    val showMapBuildings: Boolean = true,
    val showMapPois: Boolean = true,
    val showMapContours: Boolean = true,
    val showMapLabels: Boolean = true
) {
    val safeTextScale: Float get() = if (mapTextScale.isFinite()) mapTextScale.coerceIn(0.75f, 1.75f) else 1.0f
    val safeLanguage: String get() = mapLabelLanguage.trim().lowercase()

    fun mapsforgeRevisionKey(): String {
        val disabled = disabledMapsforgeOverlays.sorted().joinToString(",")
        return "${safeLanguage}_${(safeTextScale * 100).toInt()}_${mapsforgeRenderTheme}_${mapsforgeThemeStyleId}_${disabled.hashCode()}"
    }

    companion object {
        fun parseDisabledOverlays(jsonRaw: String?): Set<String> {
            if (jsonRaw.isNullOrBlank()) return emptySet()
            return try {
                kotlinx.serialization.json.Json.decodeFromString<List<String>>(jsonRaw)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toSet()
            } catch (_: Exception) {
                emptySet()
            }
        }

        val COMMON_LANGUAGES = listOf(
            "" to "Local",
            "en" to "EN",
            "latin" to "Latin",
            "sk" to "SK",
            "de" to "DE",
            "th" to "TH",
            "ar" to "AR",
            "cs" to "CS",
            "pl" to "PL",
            "it" to "IT",
            "fr" to "FR",
            "es" to "ES"
        )
    }
}

data class MapsforgeMapMetadata(
    val fileName: String,
    val embeddedLanguages: List<String>,
    val comment: String? = null,
    val createdBy: String? = null,
    val centerLat: Double? = null,
    val centerLon: Double? = null
)

data class MapsforgeOverlayOption(
    val id: String,
    val title: String,
    val defaultEnabled: Boolean
)

data class MapsforgeStyleOption(
    val id: String,
    val title: String,
    val overlays: List<MapsforgeOverlayOption>
)

data class MapsforgeStyleMenuSnapshot(
    val themeId: String,
    val defaultStyleId: String,
    val styles: List<MapsforgeStyleOption>
)

object MapStyleBuilder {

    const val SOURCE_OUTDOOR_TOURING = "ONLINE_OUTDOOR_TOURING"
    const val SOURCE_OPENFREEMAP_LIBERTY = "ONLINE_OPENFREEMAP_LIBERTY"
    const val SOURCE_OPENFREEMAP_BRIGHT = "ONLINE_OPENFREEMAP_BRIGHT"
    const val SOURCE_OPENFREEMAP_POSITRON = "ONLINE_OPENFREEMAP_POSITRON"
    const val SOURCE_OSM_STANDARD = "ONLINE_OSM_STANDARD"
    const val SOURCE_OPENTOPOMAP = "ONLINE_OPENTOPOMAP"

    const val TERRARIUM_DEM_TILE_URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"

    val ONLINE_MAP_SOURCES = listOf(
        MapSourceOption(
            id = SOURCE_OUTDOOR_TOURING,
            titleEn = "Outdoor Touring (Mapy-Style)",
            titleSk = "Outdoor Touring (Mapy štýl)",
            titleTh = "Outdoor Touring (สไตล์ Mapy)",
            subtitleEn = "Global topo hillshade, mountain peaks & instant OSM POIs",
            subtitleSk = "Globálne tieňovanie hôr, vrcholy a okamžité OSM POI",
            subtitleTh = "แผนที่ภูมิประเทศแรเงาภูเขา ยอดเขา และจุด POI จาก OSM ทันที",
            isOffline = false,
            kind = "ONLINE_VECTOR",
            attributionText = "© OpenStreetMap contributors • OpenFreeMap • OpenMapTiles • Elevation: Mapzen Terrarium",
            attributionUrl = "https://openfreemap.org"
        ),
        MapSourceOption(
            id = SOURCE_OPENFREEMAP_LIBERTY,
            titleEn = "OpenFreeMap Liberty (Vector)",
            titleSk = "OpenFreeMap Liberty (Vektor)",
            titleTh = "OpenFreeMap Liberty (เวกเตอร์)",
            subtitleEn = "Crisp online OSM vector map, free & fast",
            subtitleSk = "Ostrá online OSM vektorová mapa, zadarmo",
            subtitleTh = "แผนที่เวกเตอร์ OSM ออนไลน์คมชัด ฟรีและรวดเร็ว",
            isOffline = false,
            kind = "ONLINE_VECTOR",
            attributionText = "© OpenStreetMap contributors • OpenFreeMap • OpenMapTiles",
            attributionUrl = "https://openfreemap.org"
        ),
        MapSourceOption(
            id = SOURCE_OPENFREEMAP_BRIGHT,
            titleEn = "OpenFreeMap Bright (Vector)",
            titleSk = "OpenFreeMap Bright (Vektor)",
            titleTh = "OpenFreeMap Bright (เวกเตอร์)",
            subtitleEn = "High-visibility daylight vector map",
            subtitleSk = "Vysoko čitateľná denná vektorová mapa",
            subtitleTh = "แผนที่เวกเตอร์กลางวันคมชัด มองเห็นง่าย",
            isOffline = false,
            kind = "ONLINE_VECTOR",
            attributionText = "© OpenStreetMap contributors • OpenFreeMap • OpenMapTiles",
            attributionUrl = "https://openfreemap.org"
        ),
        MapSourceOption(
            id = SOURCE_OPENFREEMAP_POSITRON,
            titleEn = "OpenFreeMap Positron (Minimal)",
            titleSk = "OpenFreeMap Positron (Minimal)",
            titleTh = "OpenFreeMap Positron (มินิมอล)",
            subtitleEn = "Clean minimal vector canvas for route focus",
            subtitleSk = "Čistá minimalistická mapa pre zvýraznenie trasy",
            subtitleTh = "แผนที่เวกเตอร์แบบเรียบง่าย เน้นเส้นทางให้เด่นชัด",
            isOffline = false,
            kind = "ONLINE_VECTOR",
            attributionText = "© OpenStreetMap contributors • OpenFreeMap • OpenMapTiles",
            attributionUrl = "https://openfreemap.org"
        ),
        MapSourceOption(
            id = SOURCE_OSM_STANDARD,
            titleEn = "OpenStreetMap Standard",
            titleSk = "OpenStreetMap Štandard",
            titleTh = "OpenStreetMap มาตรฐาน",
            subtitleEn = "Classic OSM raster tiles worldwide",
            subtitleSk = "Klasické OSM dlaždice pre celý svet",
            subtitleTh = "แผนที่ภาพ Raster OSM แบบคลาสสิกทั่วโลก",
            isOffline = false,
            kind = "ONLINE_RASTER",
            attributionText = "© OpenStreetMap contributors (ODbL)",
            attributionUrl = "https://www.openstreetmap.org/copyright"
        ),
        MapSourceOption(
            id = SOURCE_OPENTOPOMAP,
            titleEn = "OpenTopoMap (Topo & Contours)",
            titleSk = "OpenTopoMap (Topo a vrstevnice)",
            titleTh = "OpenTopoMap (ภูมิประเทศและเส้นชั้นความสูง)",
            subtitleEn = "Topographic hills, trails & elevation contours",
            subtitleSk = "Topografické kopce, chodníky a vrstevnice",
            subtitleTh = "เนินเขา เส้นทางเดินป่า และเส้นชั้นความสูง",
            isOffline = false,
            kind = "ONLINE_RASTER",
            attributionText = "Map data: © OpenStreetMap contributors, SRTM | Map style: © OpenTopoMap (CC-BY-SA)",
            attributionUrl = "https://opentopomap.org/about"
        )
    )

    fun buildRasterStyleJson(
        name: String,
        tileUrl: String,
        attribution: String,
        bgColor: String = "#0B0E14",
        colorConfig: MapColorConfig = MapColorConfig(),
        maxZoom: Int = 18,
        tileSize: Int = 256
    ): String {
        val safeTileSize = tileSize.coerceIn(192, 448)
        val brightMax = colorConfig.safeBrightness.coerceAtMost(1.0f)
        val brightMin = if (colorConfig.safeBrightness > 1.0f) (colorConfig.safeBrightness - 1.0f).coerceIn(0f, 0.3f) else 0f
        return """
        {
          "version": 8,
          "name": "$name",
          "sources": {
            "raster-src": {
              "type": "raster",
              "tiles": ["$tileUrl"],
              "tileSize": $safeTileSize,
              "maxzoom": $maxZoom,
              "attribution": "$attribution"
            }
          },
          "layers": [
            {
              "id": "background",
              "type": "background",
              "paint": { "background-color": "$bgColor" }
            },
            {
              "id": "raster-layer",
              "type": "raster",
              "source": "raster-src",
              "paint": {
                "raster-hue-rotate": ${colorConfig.safeHue},
                "raster-saturation": ${colorConfig.safeSat},
                "raster-contrast": ${colorConfig.safeContrast},
                "raster-brightness-min": $brightMin,
                "raster-brightness-max": $brightMax
              }
            }
          ]
        }
        """.trimIndent()
    }

    /**
     * Builds a MapLibre style JSON supporting:
     * 1. Local Mapsforge .map offline vector tiles via loopback HTTP tile server (http://127.0.0.1:<port>/.../{z}/{x}/{y}.png)
     * 2. Local .pmtiles vector archive via pmtiles://file://<absolute-path>
     * 3. Optional local SRTM contour/hillshade .pmtiles overlay
     * 4. Online OpenStreetMap / OpenTopoMap fallback when no local offline map is loaded
     */
    fun buildStyleJson(
        theme: MapVisualTheme,
        localVectorPmtiles: File? = null,
        localSrtmPmtiles: File? = null,
        localMapsforgeTileUrl: String? = null
    ): String {
        val isNight = theme == MapVisualTheme.NIGHT
        val isOffroad = theme == MapVisualTheme.OFFROAD_TOPO
        val bgColor = when {
            isNight -> "#0B0E14"
            isOffroad -> "#171D16"
            else -> "#EEF0E8"
        }
        val waterColor = if (isNight) "#0E2238" else "#9ED4F0"
        val parkColor = if (isNight) "#122419" else "#C9E4C5"
        val roadMajorColor = if (isNight) "#FF9100" else "#F5A623"
        val roadMinorColor = if (isNight) "#2C3545" else "#FFFFFF"
        val trackColor = if (isOffroad) "#A67B5B" else if (isNight) "#3D4657" else "#D2C4A8"
        val labelColor = if (isNight) "#E5EAF2" else "#1F242D"
        val labelHalo = if (isNight) "#0B0E14" else "#FFFFFF"

        if (!localMapsforgeTileUrl.isNullOrBlank()) {
            val rasterBrightnessMax = if (isNight) 0.58 else 1.0
            val rasterContrast = if (isNight) 0.22 else 0.0
            val rasterSaturation = if (isNight) -0.35 else 0.0
            return """
            {
              "version": 8,
              "name": "KurveCounter Mapsforge ${theme.code}",
              "sources": {
                "mapsforge-local": {
                  "type": "raster",
                  "tiles": ["$localMapsforgeTileUrl"],
                  "tileSize": 256,
                  "minzoom": 2,
                  "maxzoom": 19,
                  "attribution": "© OpenStreetMap contributors | Offline Mapsforge"
                }
              },
              "layers": [
                {
                  "id": "background",
                  "type": "background",
                  "paint": { "background-color": "$bgColor" }
                },
                {
                  "id": "mapsforge-layer",
                  "type": "raster",
                  "source": "mapsforge-local",
                  "paint": {
                    "raster-brightness-max": $rasterBrightnessMax,
                    "raster-contrast": $rasterContrast,
                    "raster-saturation": $rasterSaturation
                  }
                }
              ]
            }
            """.trimIndent()
        }

        if (localVectorPmtiles != null && localVectorPmtiles.exists()) {
            val pmtilesUri = "pmtiles://file://${localVectorPmtiles.absolutePath}"
            val srtmSource = if (localSrtmPmtiles != null && localSrtmPmtiles.exists()) {
                """,
                "srtm": {
                  "type": "vector",
                  "url": "pmtiles://file://${localSrtmPmtiles.absolutePath}"
                }"""
            } else ""
            val srtmLayer = if (localSrtmPmtiles != null && localSrtmPmtiles.exists()) {
                """,
                {
                  "id": "srtm-contours",
                  "type": "line",
                  "source": "srtm",
                  "source-layer": "contours",
                  "paint": {
                    "line-color": "${if (isNight) "#2D4C3E" else "#8A6F4E"}",
                    "line-width": 1.0,
                    "line-opacity": 0.55
                  }
                }"""
            } else ""

            return """
            {
              "version": 8,
              "name": "KurveCounter PMTiles ${theme.code}",
              "glyphs": "https://demotiles.maplibre.org/font/{fontstack}/{range}.pbf",
              "sources": {
                "protomaps": {
                  "type": "vector",
                  "url": "$pmtilesUri"
                }$srtmSource
              },
              "layers": [
                {
                  "id": "background",
                  "type": "background",
                  "paint": { "background-color": "$bgColor" }
                },
                {
                  "id": "landuse-park",
                  "type": "fill",
                  "source": "protomaps",
                  "source-layer": "landuse",
                  "paint": { "fill-color": "$parkColor", "fill-opacity": 0.5 }
                },
                {
                  "id": "water",
                  "type": "fill",
                  "source": "protomaps",
                  "source-layer": "water",
                  "paint": { "fill-color": "$waterColor" }
                }$srtmLayer,
                {
                  "id": "roads-track",
                  "type": "line",
                  "source": "protomaps",
                  "source-layer": "roads",
                  "filter": ["any", ["in", "kind", "path", "track", "service"], ["in", "pmap:kind", "path", "track", "service"]],
                  "paint": {
                    "line-color": "$trackColor",
                    "line-width": ${if (isOffroad) 2.2 else 1.2}
                  }
                },
                {
                  "id": "roads-minor",
                  "type": "line",
                  "source": "protomaps",
                  "source-layer": "roads",
                  "filter": ["any", ["in", "kind", "minor_road", "medium_road"], ["in", "pmap:kind", "minor_road", "medium_road"]],
                  "paint": {
                    "line-color": "$roadMinorColor",
                    "line-width": ["interpolate", ["linear"], ["zoom"], 8, 0.8, 15, 4.5]
                  }
                },
                {
                  "id": "roads-major",
                  "type": "line",
                  "source": "protomaps",
                  "source-layer": "roads",
                  "filter": ["any", ["in", "kind", "major_road", "highway"], ["in", "pmap:kind", "major_road", "highway"]],
                  "paint": {
                    "line-color": "$roadMajorColor",
                    "line-width": ["interpolate", ["linear"], ["zoom"], 6, 1.2, 15, 6.5]
                  }
                },
                {
                  "id": "places-label",
                  "type": "symbol",
                  "source": "protomaps",
                  "source-layer": "places",
                  "layout": {
                    "text-field": ["get", "name"],
                    "text-font": ["Open Sans Regular", "Noto Sans Regular"],
                    "text-size": 12
                  },
                  "paint": {
                    "text-color": "$labelColor",
                    "text-halo-color": "$labelHalo",
                    "text-halo-width": 1.5
                  }
                }
              ]
            }
            """.trimIndent()
        }

        // Online OSM raster tile style (zero API key required, works with OfflineManager TilePyramid)
        val tileUrl = if (isOffroad) {
            "https://tile.opentopomap.org/{z}/{x}/{y}.png"
        } else {
            "https://tile.openstreetmap.org/{z}/{x}/{y}.png"
        }
        val attribution = if (isOffroad) {
            "© OpenStreetMap contributors, SRTM | OpenTopoMap"
        } else {
            "© OpenStreetMap contributors"
        }
        val rasterBrightnessMax = if (isNight) 0.55 else 1.0
        val rasterContrast = if (isNight) 0.25 else 0.0
        val rasterSaturation = if (isNight) -0.35 else 0.0

        return """
        {
          "version": 8,
          "name": "KurveCounter OSM ${theme.code}",
          "sources": {
            "osm-raster": {
              "type": "raster",
              "tiles": ["$tileUrl"],
              "tileSize": 256,
              "maxzoom": 18,
              "attribution": "$attribution"
            }
          },
          "layers": [
            {
              "id": "background",
              "type": "background",
              "paint": { "background-color": "$bgColor" }
            },
            {
              "id": "osm-layer",
              "type": "raster",
              "source": "osm-raster",
              "paint": {
                "raster-brightness-max": $rasterBrightnessMax,
                "raster-contrast": $rasterContrast,
                "raster-saturation": $rasterSaturation
              }
            }
          ]
        }
        """.trimIndent()
    }
}
