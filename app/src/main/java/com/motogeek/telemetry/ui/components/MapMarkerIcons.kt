package com.motogeek.telemetry.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hotel
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.graphics.vector.ImageVector
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.domain.routing.RouteWaypoint
import com.motogeek.telemetry.ui.theme.AppLang
import org.maplibre.android.maps.Style
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

enum class MapPinCategory(
    val iconId: String,
    val badgeColorHex: String,
    val labelEn: String,
    val labelSk: String,
    val labelTh: String
) {
    CAFE("kurve-pin-cafe", "#8D4E2A", "Coffee", "Káva", "คาเฟ่"),
    FUEL("kurve-pin-fuel", "#E53935", "Fuel", "Palivo", "ปั๊มน้ำมัน"),
    VIEWPOINT("kurve-pin-viewpoint", "#0097A7", "Viewpoint", "Vyhliadka", "จุดชมวิว"),
    SIGHTS("kurve-pin-sights", "#7B1FA2", "Sights", "Pamiatky", "สถานที่ท่องเที่ยว"),
    RESTAURANT("kurve-pin-restaurant", "#FB8C00", "Food", "Jedlo", "อาหาร"),
    HOTEL("kurve-pin-hotel", "#3949AB", "Hotel", "Hotel", "โรงแรม"),
    MOTO_SHOP("kurve-pin-moto", "#8E24AA", "Moto / Service", "Moto / Servis", "ร้านซ่อมมอเตอร์ไซค์"),
    PARKING("kurve-pin-parking", "#1E88E5", "Parking", "Parkovanie", "ที่จอดรถ"),
    HOSPITAL("kurve-pin-hospital", "#C62828", "Medical", "Nemocnica", "โรงพยาบาล"),
    START("kurve-pin-start", "#00C853", "Start", "Štart", "จุดเริ่มต้น"),
    FINISH("kurve-pin-finish", "#D50000", "Finish", "Cieľ", "จุดหมาย"),
    WAYPOINT("kurve-pin-waypoint", "#FF9100", "Waypoint", "Bod trasy", "จุดแวะ"),
    SHAPING("kurve-pin-shaping", "#00E5FF", "Shaping", "Tvarovací", "จุดดึงเส้นทาง"),
    HOME("kurve-pin-home", "#00BFA5", "Home", "Domov", "บ้าน"),
    FAVORITE("kurve-pin-favorite", "#FFB300", "Favorite", "Obľúbené", "รายการโปรด"),
    GENERIC_PIN("kurve-pin-generic", "#FF1744", "Pin", "Bod", "หมุด");

    fun label(appLang: AppLang): String = appLang.pick(labelEn, labelSk, labelTh)

    fun label(isSk: Boolean): String = label(if (isSk) AppLang.SK else AppLang.EN)

    /**
     * Maps this category (with optional raw Overpass/GPX category & name hints)
     * to the unified Tier-2 compact circular VPOI_* badge ID.
     */
    fun toCompactBadgeIconId(rawCategory: String? = null, rawName: String? = null): String {
        val hintText = listOfNotNull(rawCategory, rawName)
            .joinToString(" ")
            .lowercase(Locale.ROOT)
            .trim()
        val rawCatLower = rawCategory?.lowercase(Locale.ROOT)?.trim().orEmpty()

        if ((this == SIGHTS || this == VIEWPOINT || this == GENERIC_PIN) && hintText.isNotEmpty()) {
            if (containsAny(hintText, NATURE_BADGE_KEYWORDS) || containsWord(hintText, "park")) {
                return MapMarkerIcons.VPOI_NATURE
            }
            if ((this == GENERIC_PIN && containsAny(hintText, PEAK_BADGE_KEYWORDS)) ||
                (rawCatLower.isNotEmpty() && containsAny(rawCatLower, PEAK_BADGE_KEYWORDS))
            ) {
                return MapMarkerIcons.VPOI_PEAK
            }
            if (this == GENERIC_PIN && containsAny(hintText, SHOP_BADGE_KEYWORDS)) {
                return MapMarkerIcons.VPOI_SHOP
            }
        }

        return when (this) {
            CAFE -> MapMarkerIcons.VPOI_CAFE
            FUEL -> MapMarkerIcons.VPOI_FUEL
            VIEWPOINT -> MapMarkerIcons.VPOI_VIEWPOINT
            SIGHTS -> MapMarkerIcons.VPOI_TEMPLE
            RESTAURANT -> MapMarkerIcons.VPOI_RESTAURANT
            HOTEL -> MapMarkerIcons.VPOI_HOTEL
            MOTO_SHOP -> MapMarkerIcons.VPOI_MOTO
            PARKING -> MapMarkerIcons.VPOI_PARKING
            HOSPITAL -> MapMarkerIcons.VPOI_HOSPITAL
            HOME -> MapMarkerIcons.VPOI_HOME
            FAVORITE -> MapMarkerIcons.VPOI_FAVORITE
            START, FINISH, WAYPOINT, SHAPING, GENERIC_PIN -> {
                if (hintText.isNotEmpty() && (containsAny(hintText, SIGHTS_KEYWORDS) || containsWord(hintText, "wat"))) {
                    MapMarkerIcons.VPOI_TEMPLE
                } else {
                    MapMarkerIcons.VPOI_GENERIC
                }
            }
        }
    }

    fun composeIcon(): ImageVector = when (this) {
        CAFE -> Icons.Filled.LocalCafe
        FUEL -> Icons.Filled.LocalGasStation
        VIEWPOINT -> Icons.Filled.Landscape
        SIGHTS -> Icons.Filled.AccountBalance
        RESTAURANT -> Icons.Filled.Restaurant
        HOTEL -> Icons.Filled.Hotel
        MOTO_SHOP -> Icons.Filled.Build
        PARKING -> Icons.Filled.LocalParking
        HOSPITAL -> Icons.Filled.LocalHospital
        START -> Icons.Filled.PlayArrow
        FINISH -> Icons.Filled.Flag
        WAYPOINT -> Icons.Filled.LocationOn
        SHAPING -> Icons.Filled.FiberManualRecord
        HOME -> Icons.Default.Home
        FAVORITE -> Icons.Default.Star
        GENERIC_PIN -> Icons.Filled.Place
    }

    companion object {
        val PLANNER_PICKABLE: List<MapPinCategory> = listOf(
            WAYPOINT,
            FAVORITE,
            HOME,
            CAFE,
            FUEL,
            VIEWPOINT,
            RESTAURANT,
            HOTEL,
            MOTO_SHOP,
            PARKING,
            HOSPITAL,
            SHAPING
        )

        val CUSTOM_POI_PICKABLE: List<MapPinCategory> = listOf(
            FAVORITE,
            HOME,
            CAFE,
            FUEL,
            VIEWPOINT,
            RESTAURANT,
            HOTEL,
            MOTO_SHOP,
            PARKING,
            WAYPOINT
        )

        fun fromOsmCategory(category: OsmPoiCategory): MapPinCategory = when (category) {
            OsmPoiCategory.CAFE -> CAFE
            OsmPoiCategory.FUEL -> FUEL
            OsmPoiCategory.VIEWPOINT -> VIEWPOINT
            OsmPoiCategory.SIGHTS -> SIGHTS
            OsmPoiCategory.RESTAURANT -> RESTAURANT
            OsmPoiCategory.HOTEL -> HOTEL
            OsmPoiCategory.MOTO_SHOP -> MOTO_SHOP
            OsmPoiCategory.PARKING -> PARKING
            OsmPoiCategory.HOSPITAL -> HOSPITAL
        }

        fun fromCode(code: String?): MapPinCategory? {
            val trimmed = code?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull {
                it.name.equals(trimmed, ignoreCase = true) ||
                    it.iconId.equals(trimmed, ignoreCase = true)
            }
        }

        fun resolve(
            category: String?,
            name: String?,
            fallback: MapPinCategory = GENERIC_PIN
        ): MapPinCategory {
            fromCode(category)?.let { return it }
            val text = listOfNotNull(category, name)
                .joinToString(" ")
                .lowercase(Locale.ROOT)
                .trim()
            if (text.isEmpty()) return fallback

            return when {
                containsAny(text, FUEL_KEYWORDS) -> FUEL
                containsAny(text, CAFE_KEYWORDS) -> CAFE
                containsAny(text, VIEWPOINT_KEYWORDS) -> VIEWPOINT
                containsAny(text, HOSPITAL_KEYWORDS) -> HOSPITAL
                containsAny(text, MOTO_KEYWORDS) -> MOTO_SHOP
                containsAny(text, PARKING_KEYWORDS) -> PARKING
                containsAny(text, HOTEL_KEYWORDS) -> HOTEL
                containsAny(text, RESTAURANT_KEYWORDS) -> RESTAURANT
                containsAny(text, SIGHTS_KEYWORDS) || containsWord(text, "wat") -> SIGHTS
                containsAny(text, HOME_KEYWORDS) -> HOME
                containsAny(text, FAVORITE_KEYWORDS) -> FAVORITE
                containsAny(text, SHAPING_KEYWORDS) -> SHAPING
                containsAny(text, START_KEYWORDS) -> START
                containsAny(text, FINISH_KEYWORDS) -> FINISH
                containsAny(text, WAYPOINT_KEYWORDS) -> WAYPOINT
                else -> fallback
            }
        }

        fun resolveForPoi(poi: PoiResultItem): MapPinCategory =
            resolve(category = poi.category, name = poi.name, fallback = GENERIC_PIN)

        fun resolveForWaypoint(
            wp: RouteWaypoint,
            index: Int,
            totalCount: Int
        ): MapPinCategory {
            if (wp.isShapingPoint) return SHAPING
            fromCode(wp.iconCategory)?.let { return it }
            return when {
                index == 0 -> START
                totalCount > 1 && index == totalCount - 1 -> FINISH
                else -> resolve(category = wp.iconCategory, name = wp.name, fallback = WAYPOINT)
            }
        }

        fun resolveFromOpenMapTiles(
            poiClass: String?,
            poiSubclass: String?,
            name: String? = null
        ): MapPinCategory {
            val sub = poiSubclass?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            val cls = poiClass?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            sub?.let(::mapOpenMapTilesTag)?.let { return it }
            cls?.let(::mapOpenMapTilesTag)?.let { return it }
            return resolve(category = sub ?: cls, name = name, fallback = GENERIC_PIN)
        }

        fun formatOpenMapTilesSubtitle(
            poiClass: String?,
            poiSubclass: String?,
            eleMeters: Double?
        ): String {
            val sub = poiSubclass?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            val cls = poiClass?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            val baseLabel = (sub?.let(::openMapTilesLabel) ?: cls?.let(::openMapTilesLabel))
                ?: (sub ?: cls)?.replace('_', ' ')?.replaceFirstChar {
                    if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString()
                }
                ?: "Point of interest"

            val roundedEle = eleMeters?.takeIf { it.isFinite() }?.roundToInt()?.takeIf { it != 0 }
            return if (roundedEle != null) "$baseLabel • $roundedEle m" else baseLabel
        }

        private fun mapOpenMapTilesTag(tag: String): MapPinCategory? = when (tag) {
            "fuel", "gas", "charging_station" -> FUEL
            "cafe", "coffee_shop", "bakery", "ice_cream", "tea" -> CAFE
            "restaurant", "fast_food", "food_court", "biergarten", "pub", "bar", "bistro" -> RESTAURANT
            "viewpoint", "peak", "volcano", "mountain_pass",
            "saddle", "cliff", "observation_tower", "tower", "lighthouse" -> VIEWPOINT
            "attraction", "waterfall", "castle", "monument",
            "memorial", "ruins", "museum", "gallery", "artwork", "place_of_worship",
            "temple", "wat", "shrine", "pagoda", "church", "chapel", "monastery",
            "cathedral", "mosque", "synagogue", "historic", "archaeological_site",
            "heritage", "theme_park", "tourism", "park", "national_park",
            "nature_reserve", "cave_entrance", "cave" -> SIGHTS
            "hotel", "motel", "guest_house", "bed_and_breakfast", "hostel",
            "camp_site", "caravan_site", "alpine_hut", "chalet", "shelter",
            "resort", "lodging" -> HOTEL
            "hospital", "clinic", "pharmacy", "doctors", "dentist", "first_aid" -> HOSPITAL
            "parking", "parking_entrance", "motorcycle_parking", "bicycle_parking" -> PARKING
            "motorcycle", "car_repair", "auto_repair", "tyres", "car_wash",
            "vehicle_inspection" -> MOTO_SHOP
            "convenience", "supermarket", "marketplace", "grocery", "kiosk",
            "mall", "department_store", "shop" -> GENERIC_PIN
            else -> null
        }

        private fun openMapTilesLabel(tag: String): String? = when (tag) {
            "peak", "volcano" -> "Mountain peak"
            "saddle", "mountain_pass", "pass" -> "Mountain pass"
            "viewpoint" -> "Viewpoint"
            "waterfall" -> "Waterfall"
            "spring", "hot_spring" -> "Spring"
            "cave_entrance", "cave" -> "Cave"
            "cliff", "ridge", "glacier", "nature_reserve", "national_park", "park", "forest", "wood" -> "Nature"
            "fuel", "gas" -> "Fuel station"
            "charging_station" -> "EV charging"
            "cafe", "coffee_shop" -> "Cafe"
            "bakery" -> "Bakery"
            "restaurant" -> "Restaurant"
            "fast_food", "food_court" -> "Fast food"
            "pub", "bar", "biergarten" -> "Pub & bar"
            "temple", "shrine" -> "Temple"
            "place_of_worship", "church", "chapel", "monastery", "cathedral", "mosque", "synagogue" -> "Place of worship"
            "castle", "fortress", "ruins" -> "Castle & ruins"
            "monument", "memorial" -> "Monument"
            "museum" -> "Museum"
            "attraction", "theme_park", "zoo", "aquarium" -> "Attraction"
            "hotel" -> "Hotel"
            "motel" -> "Motel"
            "guest_house", "bed_and_breakfast" -> "Guest house"
            "hostel" -> "Hostel"
            "camp_site", "caravan_site" -> "Campground"
            "alpine_hut", "chalet", "shelter" -> "Mountain hut"
            "hospital" -> "Hospital"
            "clinic", "doctors" -> "Clinic"
            "pharmacy" -> "Pharmacy"
            "parking", "parking_entrance", "motorcycle_parking" -> "Parking"
            "motorcycle" -> "Motorcycle shop"
            "car_repair", "auto_repair", "tyres" -> "Auto & moto service"
            "convenience" -> "Convenience store"
            "supermarket" -> "Supermarket"
            "marketplace" -> "Marketplace"
            "shop" -> "Shop"
            "drinking_water" -> "Drinking water"
            "toilets" -> "Restroom"
            "atm", "bank" -> "Bank / ATM"
            "information" -> "Tourist info"
            else -> null
        }

        private fun containsAny(text: String, keywords: List<String>): Boolean =
            keywords.any { text.contains(it) }

        private fun containsWord(text: String, word: String): Boolean {
            var idx = text.indexOf(word)
            while (idx >= 0) {
                val beforeOk = idx == 0 || !text[idx - 1].isLetterOrDigit()
                val afterIdx = idx + word.length
                val afterOk = afterIdx >= text.length || !text[afterIdx].isLetterOrDigit()
                if (beforeOk && afterOk) return true
                idx = text.indexOf(word, idx + 1)
            }
            return false
        }

        private val CAFE_KEYWORDS = listOf(
            "coffee", "cafe", "café", "káva", "kava", "kaviaren", "kaviareň",
            "espresso", "cappuccino", "bakery", "pekaren", "pekáreň", "starbucks", "costa"
        )
        private val FUEL_KEYWORDS = listOf(
            "fuel", "gas", "gas station", "petrol", "diesel", "benz", "paliv", "čerpac", "cerpac",
            "slovnaft", "omv", "shell", "orlen", "agip", "lukoil", "jurki", "tamoil", "charging_station"
        )
        private val VIEWPOINT_KEYWORDS = listOf(
            "viewpoint", "vyhliad", "rozhľad", "rozhlad", "dalekohlad", "ďalekohľad",
            "scenic", "scenic area", "panorama", "panoráma", "lookout", "overlook", "belvedere", "mirador", "aussicht"
        )
        private val SIGHTS_KEYWORDS = listOf(
            "temple", "shrine", "pagoda", "monument", "memorial", "castle", "ruins",
            "museum", "waterfall", "attraction", "historic", "sight", "pamiatk", "hrad",
            "vodopad", "vodopád", "place_of_worship", "monastery", "cathedral", "church",
            "chapel", "fortress", "palace", "archaeological", "heritage", "chrám", "chram",
            "kostol", "kláštor", "klastor", "zámok", "zamok", "múzeum", "muzeum",
            "zrúcanin", "zrucanin", "national_park", "nature_reserve", "cave"
        )
        private val NATURE_BADGE_KEYWORDS = listOf(
            "waterfall", "vodopad", "vodopád", "national_park", "nature_reserve",
            "cave_entrance", "cave", "jaskyň", "jaskyn", "hot_spring", "spring",
            "prameň", "pramen", "camp_site", "picnic_site", "alpine_hut", "forest",
            "nature", "les", "prírod", "prirod"
        )
        private val PEAK_BADGE_KEYWORDS = listOf(
            "mountain_peak", "peak", "volcano", "summit", "mountain_pass", "saddle", "vrch", "štít", "stit"
        )
        private val SHOP_BADGE_KEYWORDS = listOf(
            "convenience", "supermarket", "marketplace", "grocery", "mall", "department_store",
            "shop", "obchod", "potravin"
        )
        private val RESTAURANT_KEYWORDS = listOf(
            "restaurant", "reštaur", "restaur", "food", "jedlo", "pizza", "burger",
            "kebab", "grill", "fast_food", "fast food", "bistro", "koliba", "salaš", "salas", "pub", "hostinec", "eatery"
        )
        private val HOTEL_KEYWORDS = listOf(
            "hotel", "motel", "penzion", "penzión", "hostel", "resort", "guest_house",
            "guesthouse", "ubytov", "chata", "chalet", "apartm", "camping", "campground", "kemp", "lodge", "lodging"
        )
        private val MOTO_KEYWORDS = listOf(
            "moto", "motorcycle", "servis", "service", "repair", "car repair", "dielň", "dieln",
            "garage", "garáž", "garaz", "pneu", "yamaha", "honda", "kawasaki", "suzuki", "ducati", "ktm"
        )
        private val PARKING_KEYWORDS = listOf(
            "parking", "parkov", "parkplatz", "parkhaus"
        )
        private val HOSPITAL_KEYWORDS = listOf(
            "hospital", "nemocn", "clinic", "klinik", "medical", "lekár", "lekar",
            "pharmacy", "ambulanc", "pohotovost", "pohotovosť", "doctor", "health"
        )
        private val SHAPING_KEYWORDS = listOf("shaping", "tvarovac")
        private val HOME_KEYWORDS = listOf("home", "domov", "residence")
        private val FAVORITE_KEYWORDS = listOf("favorite", "favourite", "obľúben", "obluben", "star")
        private val START_KEYWORDS = listOf("štart", "start")
        private val FINISH_KEYWORDS = listOf("cieľ", "ciel", "finish")
        private val WAYPOINT_KEYWORDS = listOf("waypoint", "bod trasy")
    }
}

/**
 * Generates and caches crisp HiDPI teardrop marker bitmaps and compact circular
 * vector POI badges for MapLibre SymbolLayers.
 */
object MapMarkerIcons {
    const val VPOI_FUEL = "kurve-vpoi-fuel"
    const val VPOI_CAFE = "kurve-vpoi-cafe"
    const val VPOI_RESTAURANT = "kurve-vpoi-restaurant"
    const val VPOI_VIEWPOINT = "kurve-vpoi-viewpoint"
    const val VPOI_TEMPLE = "kurve-vpoi-temple"
    const val VPOI_NATURE = "kurve-vpoi-nature"
    const val VPOI_HOTEL = "kurve-vpoi-hotel"
    const val VPOI_MOTO = "kurve-vpoi-moto"
    const val VPOI_HOSPITAL = "kurve-vpoi-hospital"
    const val VPOI_PARKING = "kurve-vpoi-parking"
    const val VPOI_SHOP = "kurve-vpoi-shop"
    const val VPOI_PEAK = "kurve-vpoi-peak"
    const val VPOI_HOME = "kurve-vpoi-home"
    const val VPOI_FAVORITE = "kurve-vpoi-favorite"
    const val VPOI_GENERIC = "kurve-vpoi-generic"

    private const val PIN_WIDTH = 96
    private const val PIN_HEIGHT = 116
    private const val SHAPING_SIZE = 44
    private const val VPOI_SIZE = 52
    private const val VPOI_GLYPH_SCALE = 0.56f

    private data class VpoiSpec(
        val id: String,
        val colorHex: String,
        val drawGlyph: (Canvas, Float, Float, Paint, Paint, Paint) -> Unit
    )

    private val VPOI_SPECS: List<VpoiSpec> = listOf(
        VpoiSpec(VPOI_FUEL, "#F57C00") { c, cx, cy, fill, stroke, cut ->
            drawFuelPump(c, cx, cy, fill, stroke, cut)
        },
        VpoiSpec(VPOI_CAFE, "#6D4C41") { c, cx, cy, fill, stroke, _ ->
            drawCafe(c, cx, cy, fill, stroke)
        },
        VpoiSpec(VPOI_RESTAURANT, "#E53935") { c, cx, cy, fill, stroke, _ ->
            drawForkAndKnife(c, cx, cy, fill, stroke)
        },
        VpoiSpec(VPOI_VIEWPOINT, "#00897B") { c, cx, cy, fill, stroke, cut ->
            drawBinoculars(c, cx, cy, fill, stroke, cut)
        },
        VpoiSpec(VPOI_TEMPLE, "#7B1FA2") { c, cx, cy, fill, stroke, cut ->
            drawTemple(c, cx, cy, fill, stroke, cut)
        },
        VpoiSpec(VPOI_NATURE, "#2E7D32") { c, cx, cy, fill, _, _ ->
            drawPineTree(c, cx, cy, fill)
        },
        VpoiSpec(VPOI_HOTEL, "#3949AB") { c, cx, cy, fill, stroke, _ ->
            drawBed(c, cx, cy, fill, stroke)
        },
        VpoiSpec(VPOI_MOTO, "#455A64") { c, cx, cy, fill, _, cut ->
            drawWrench(c, cx, cy, fill, cut)
        },
        VpoiSpec(VPOI_HOSPITAL, "#C62828") { c, cx, cy, fill, _, _ ->
            drawMedicalCross(c, cx, cy, fill)
        },
        VpoiSpec(VPOI_PARKING, "#1976D2") { c, cx, cy, fill, _, _ ->
            drawParkingP(c, cx, cy, fill)
        },
        VpoiSpec(VPOI_SHOP, "#0097A7") { c, cx, cy, fill, stroke, cut ->
            drawShoppingBag(c, cx, cy, fill, stroke, cut)
        },
        VpoiSpec(VPOI_PEAK, "#5D4037") { c, cx, cy, fill, _, _ ->
            drawMountainPeak(c, cx, cy, fill)
        },
        VpoiSpec(VPOI_HOME, "#00BFA5") { c, cx, cy, fill, _, cut ->
            drawHome(c, cx, cy, fill, cut)
        },
        VpoiSpec(VPOI_FAVORITE, "#FFB300") { c, cx, cy, fill, _, _ ->
            drawStar(c, cx, cy, fill)
        },
        VpoiSpec(VPOI_GENERIC, "#5C6BC0") { c, cx, cy, fill, stroke, _ ->
            drawWaypointFlag(c, cx, cy, fill, stroke)
        }
    )

    private val cache = ConcurrentHashMap<MapPinCategory, Bitmap>()
    private val vpoiCache = ConcurrentHashMap<String, Bitmap>()

    fun resolveFromOpenMapTiles(
        poiClass: String?,
        poiSubclass: String?,
        name: String? = null
    ): MapPinCategory = MapPinCategory.resolveFromOpenMapTiles(poiClass, poiSubclass, name)

    fun formatOpenMapTilesSubtitle(
        poiClass: String?,
        poiSubclass: String?,
        eleMeters: Double?
    ): String = MapPinCategory.formatOpenMapTilesSubtitle(poiClass, poiSubclass, eleMeters)

    fun registerAll(style: Style) {
        if (!style.isFullyLoaded) return
        for (category in MapPinCategory.entries) {
            try {
                if (style.getImage(category.iconId) == null) {
                    style.addImage(category.iconId, getOrCreateBitmap(category))
                }
            } catch (_: Throwable) {
            }
        }
        for (spec in VPOI_SPECS) {
            try {
                if (style.getImage(spec.id) == null) {
                    style.addImage(spec.id, getOrCreateVpoiBitmap(spec))
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun registerAllOnStyle(style: Style) {
        registerAll(style)
    }

    private fun getOrCreateBitmap(category: MapPinCategory): Bitmap {
        val existing = cache[category]
        if (existing != null && !existing.isRecycled) return existing
        val created = if (category == MapPinCategory.SHAPING) {
            createShapingBitmap(category)
        } else {
            createTeardropBitmap(category)
        }
        cache[category] = created
        return created
    }

    private fun getOrCreateVpoiBitmap(spec: VpoiSpec): Bitmap {
        val existing = vpoiCache[spec.id]
        if (existing != null && !existing.isRecycled) return existing
        val created = createVpoiBitmap(spec)
        vpoiCache[spec.id] = created
        return created
    }

    private fun createVpoiBitmap(spec: VpoiSpec): Bitmap {
        val bmp = Bitmap.createBitmap(VPOI_SIZE, VPOI_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = VPOI_SIZE / 2f
        val cy = VPOI_SIZE / 2f
        val badgeColor = Color.parseColor(spec.colorHex)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        // Subtle soft shadow
        fillPaint.color = Color.argb(36, 0, 0, 0)
        canvas.drawCircle(cx, cy + 1.5f, 23.5f, fillPaint)
        fillPaint.color = Color.argb(56, 0, 0, 0)
        canvas.drawCircle(cx, cy + 1.0f, 22.2f, fillPaint)

        // Crisp 3f white outline ring + rich category color fill
        fillPaint.color = Color.WHITE
        canvas.drawCircle(cx, cy, 21.5f, fillPaint)
        fillPaint.color = badgeColor
        canvas.drawCircle(cx, cy, 18.5f, fillPaint)

        val whiteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        val whiteStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = badgeColor
        }

        canvas.save()
        canvas.scale(VPOI_GLYPH_SCALE, VPOI_GLYPH_SCALE, cx, cy)
        spec.drawGlyph(canvas, cx, cy, whiteFill, whiteStroke, cutPaint)
        canvas.restore()
        return bmp
    }

    private fun createShapingBitmap(category: MapPinCategory): Bitmap {
        val bmp = Bitmap.createBitmap(SHAPING_SIZE, SHAPING_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = SHAPING_SIZE / 2f
        val cy = SHAPING_SIZE / 2f
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        fillPaint.color = Color.parseColor("#0B0E14")
        canvas.drawCircle(cx, cy, 19f, fillPaint)

        fillPaint.color = Color.WHITE
        canvas.drawCircle(cx, cy, 16f, fillPaint)

        fillPaint.color = Color.parseColor(category.badgeColorHex)
        canvas.drawCircle(cx, cy, 12.5f, fillPaint)

        fillPaint.color = Color.WHITE
        canvas.drawCircle(cx, cy, 4f, fillPaint)
        return bmp
    }

    private fun createTeardropBitmap(category: MapPinCategory): Bitmap {
        val bmp = Bitmap.createBitmap(PIN_WIDTH, PIN_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = PIN_WIDTH / 2f
        val cy = 44f
        val radius = 36f
        val tipY = 111f

        val pinPath = buildTeardropPath(cx, cy, radius, tipY)
        val badgeColor = Color.parseColor(category.badgeColorHex)

        val darkRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 9f
            strokeJoin = Paint.Join.ROUND
            color = Color.parseColor("#0B0E14")
        }
        val whiteRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            strokeJoin = Paint.Join.ROUND
            color = Color.WHITE
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = badgeColor
        }

        canvas.drawPath(pinPath, darkRimPaint)
        canvas.drawPath(pinPath, whiteRimPaint)
        canvas.drawPath(pinPath, fillPaint)

        drawCategorySilhouette(canvas, category, cx, cy, badgeColor)
        return bmp
    }

    private fun buildTeardropPath(cx: Float, cy: Float, r: Float, tipY: Float): Path {
        val startAngleDeg = 36f
        val sweepDeg = -252f
        val startRad = Math.toRadians(startAngleDeg.toDouble())
        val endRad = Math.toRadians((startAngleDeg + sweepDeg).toDouble())
        val startX = (cx + r * cos(startRad)).toFloat()
        val startY = (cy + r * sin(startRad)).toFloat()
        val endX = (cx + r * cos(endRad)).toFloat()
        val endY = (cy + r * sin(endRad)).toFloat()

        return Path().apply {
            arcTo(RectF(cx - r, cy - r, cx + r, cy + r), startAngleDeg, sweepDeg, true)
            cubicTo(
                endX - 2f,
                endY + 18f,
                cx - 7f,
                tipY - 14f,
                cx,
                tipY
            )
            cubicTo(
                cx + 7f,
                tipY - 14f,
                startX + 2f,
                startY + 18f,
                startX,
                startY
            )
            close()
        }
    }

    private fun drawCategorySilhouette(
        canvas: Canvas,
        category: MapPinCategory,
        cx: Float,
        cy: Float,
        badgeColor: Int
    ) {
        val whiteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        val whiteStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = badgeColor
        }

        when (category) {
            MapPinCategory.CAFE -> drawCafe(canvas, cx, cy, whiteFill, whiteStroke)
            MapPinCategory.VIEWPOINT -> drawBinoculars(canvas, cx, cy, whiteFill, whiteStroke, cutPaint)
            MapPinCategory.SIGHTS -> drawTemple(canvas, cx, cy, whiteFill, whiteStroke, cutPaint)
            MapPinCategory.FUEL -> drawFuelPump(canvas, cx, cy, whiteFill, whiteStroke, cutPaint)
            MapPinCategory.RESTAURANT -> drawForkAndKnife(canvas, cx, cy, whiteFill, whiteStroke)
            MapPinCategory.HOTEL -> drawBed(canvas, cx, cy, whiteFill, whiteStroke)
            MapPinCategory.MOTO_SHOP -> drawWrench(canvas, cx, cy, whiteFill, cutPaint)
            MapPinCategory.PARKING -> drawParkingP(canvas, cx, cy, whiteFill)
            MapPinCategory.HOSPITAL -> drawMedicalCross(canvas, cx, cy, whiteFill)
            MapPinCategory.START -> drawPlayArrow(canvas, cx, cy, whiteFill)
            MapPinCategory.FINISH -> drawCheckeredFlag(canvas, cx, cy, whiteFill, whiteStroke, cutPaint)
            MapPinCategory.WAYPOINT -> drawDiamond(canvas, cx, cy, whiteFill, cutPaint)
            MapPinCategory.HOME -> drawHome(canvas, cx, cy, whiteFill, cutPaint)
            MapPinCategory.FAVORITE -> drawStar(canvas, cx, cy, whiteFill)
            MapPinCategory.GENERIC_PIN -> drawWaypointFlag(canvas, cx, cy, whiteFill, whiteStroke)
            MapPinCategory.SHAPING -> {
                canvas.drawCircle(cx, cy, 12f, whiteFill)
                canvas.drawCircle(cx, cy, 5.5f, cutPaint)
                canvas.drawCircle(cx, cy, 3f, whiteFill)
            }
        }
    }

    private fun drawCafe(canvas: Canvas, cx: Float, cy: Float, fill: Paint, stroke: Paint) {
        // Cup body
        val cupPath = Path().apply {
            moveTo(cx - 14f, cy - 3f)
            lineTo(cx + 8f, cy - 3f)
            lineTo(cx + 6f, cy + 9f)
            quadTo(cx - 3f, cy + 16f, cx - 12f, cy + 9f)
            close()
        }
        canvas.drawPath(cupPath, fill)
        // Handle
        stroke.strokeWidth = 3.5f
        canvas.drawArc(RectF(cx + 5f, cy - 1f, cx + 15f, cy + 9f), -90f, 180f, false, stroke)
        // Saucer
        canvas.drawRoundRect(RectF(cx - 17f, cy + 14.5f, cx + 13f, cy + 18.5f), 2f, 2f, fill)
        // Steam waves
        stroke.strokeWidth = 2.6f
        for (offset in listOf(-9f, -3f, 3f)) {
            val steam = Path().apply {
                moveTo(cx + offset, cy - 7f)
                cubicTo(cx + offset - 3f, cy - 11f, cx + offset + 3f, cy - 14f, cx + offset, cy - 18f)
            }
            canvas.drawPath(steam, stroke)
        }
    }

    private fun drawBinoculars(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        fill: Paint,
        stroke: Paint,
        cut: Paint
    ) {
        // Dual eyepieces at top
        canvas.drawRoundRect(RectF(cx - 13f, cy - 16f, cx - 4f, cy - 6f), 2.5f, 2.5f, fill)
        canvas.drawRoundRect(RectF(cx + 4f, cy - 16f, cx + 13f, cy - 6f), 2.5f, 2.5f, fill)
        // Center bridge
        canvas.drawRoundRect(RectF(cx - 5f, cy - 8f, cx + 5f, cy - 1f), 2f, 2f, fill)
        // Connecting barrels
        val leftBarrel = Path().apply {
            moveTo(cx - 13f, cy - 8f)
            lineTo(cx - 4f, cy - 8f)
            lineTo(cx - 2.5f, cy + 5f)
            lineTo(cx - 18f, cy + 5f)
            close()
        }
        val rightBarrel = Path().apply {
            moveTo(cx + 4f, cy - 8f)
            lineTo(cx + 13f, cy - 8f)
            lineTo(cx + 18f, cy + 5f)
            lineTo(cx + 2.5f, cy + 5f)
            close()
        }
        canvas.drawPath(leftBarrel, fill)
        canvas.drawPath(rightBarrel, fill)
        // Two large circular objective lenses
        val lensR = 9.2f
        val lensY = cy + 6.5f
        canvas.drawCircle(cx - 10.5f, lensY, lensR, fill)
        canvas.drawCircle(cx + 10.5f, lensY, lensR, fill)
        // Inner lens cutouts + specular highlight dot
        canvas.drawCircle(cx - 10.5f, lensY, 5.0f, cut)
        canvas.drawCircle(cx + 10.5f, lensY, 5.0f, cut)
        stroke.strokeWidth = 1.8f
        canvas.drawCircle(cx - 12f, lensY - 1.5f, 1.5f, fill)
        canvas.drawCircle(cx + 9f, lensY - 1.5f, 1.5f, fill)
    }

    private fun drawFuelPump(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        fill: Paint,
        stroke: Paint,
        cut: Paint
    ) {
        // Pump body
        canvas.drawRoundRect(RectF(cx - 13f, cy - 15f, cx + 6f, cy + 16f), 3f, 3f, fill)
        // Base plinth
        canvas.drawRoundRect(RectF(cx - 16f, cy + 13f, cx + 9f, cy + 17f), 1.5f, 1.5f, fill)
        // Display screen cutout
        canvas.drawRoundRect(RectF(cx - 9.5f, cy - 11f, cx + 2.5f, cy - 2f), 2f, 2f, cut)
        // Hose & nozzle on right
        stroke.strokeWidth = 3f
        val hose = Path().apply {
            moveTo(cx + 6f, cy + 3f)
            lineTo(cx + 12f, cy + 3f)
            lineTo(cx + 12f, cy + 11f)
            arcTo(RectF(cx + 12f, cy + 8f, cx + 17f, cy + 13f), 180f, -180f, false)
            lineTo(cx + 17f, cy - 6f)
            lineTo(cx + 12f, cy - 11f)
        }
        canvas.drawPath(hose, stroke)
    }

    private fun drawForkAndKnife(canvas: Canvas, cx: Float, cy: Float, fill: Paint, stroke: Paint) {
        // Fork (left)
        stroke.strokeWidth = 3f
        canvas.drawLine(cx - 8f, cy - 1f, cx - 8f, cy + 16f, stroke)
        stroke.strokeWidth = 2.2f
        for (px in listOf(-12.5f, -8f, -3.5f)) {
            canvas.drawLine(cx + px, cy - 16f, cx + px, cy - 5f, stroke)
        }
        canvas.drawArc(RectF(cx - 12.5f, cy - 9f, cx - 3.5f, cy - 1f), 0f, 180f, false, stroke)

        // Knife (right)
        stroke.strokeWidth = 3.2f
        canvas.drawLine(cx + 8f, cy + 1f, cx + 8f, cy + 16f, stroke)
        val blade = Path().apply {
            moveTo(cx + 6.5f, cy + 2f)
            lineTo(cx + 6.5f, cy - 16f)
            quadTo(cx + 13.5f, cy - 11f, cx + 11f, cy + 2f)
            close()
        }
        canvas.drawPath(blade, fill)
    }

    private fun drawBed(canvas: Canvas, cx: Float, cy: Float, fill: Paint, stroke: Paint) {
        // Headboard + footboard + legs
        stroke.strokeWidth = 3.4f
        canvas.drawLine(cx - 16f, cy - 11f, cx - 16f, cy + 12f, stroke)
        canvas.drawLine(cx + 16f, cy - 2f, cx + 16f, cy + 12f, stroke)
        // Horizontal bed frame
        canvas.drawRoundRect(RectF(cx - 17.5f, cy + 2f, cx + 17.5f, cy + 7.5f), 2f, 2f, fill)
        // Pillow
        canvas.drawRoundRect(RectF(cx - 13f, cy - 6f, cx - 4f, cy + 0.5f), 3f, 3f, fill)
        // Blanket / mattress body
        canvas.drawRoundRect(RectF(cx - 2f, cy - 4.5f, cx + 14f, cy + 1f), 3f, 3f, fill)
    }

    private fun drawWrench(canvas: Canvas, cx: Float, cy: Float, fill: Paint, cut: Paint) {
        canvas.save()
        canvas.rotate(-45f, cx, cy)
        // Handle
        canvas.drawRoundRect(RectF(cx - 4f, cy - 11f, cx + 4f, cy + 13f), 3f, 3f, fill)
        // Top jaw
        canvas.drawCircle(cx, cy - 11f, 8.5f, fill)
        canvas.drawRect(RectF(cx - 3.6f, cy - 20f, cx + 3.6f, cy - 9.5f), cut)
        // Bottom closed ring
        canvas.drawCircle(cx, cy + 12f, 6.5f, fill)
        canvas.drawCircle(cx, cy + 12f, 2.8f, cut)
        canvas.restore()
    }

    private fun drawParkingP(canvas: Canvas, cx: Float, cy: Float, fill: Paint) {
        val textPaint = Paint(fill).apply {
            textSize = 34f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        val fm = textPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText("P", cx, baseline, textPaint)
    }

    private fun drawMedicalCross(canvas: Canvas, cx: Float, cy: Float, fill: Paint) {
        canvas.drawRoundRect(RectF(cx - 5f, cy - 15f, cx + 5f, cy + 15f), 2.5f, 2.5f, fill)
        canvas.drawRoundRect(RectF(cx - 15f, cy - 5f, cx + 15f, cy + 5f), 2.5f, 2.5f, fill)
    }

    private fun drawPlayArrow(canvas: Canvas, cx: Float, cy: Float, fill: Paint) {
        val play = Path().apply {
            moveTo(cx - 9f, cy - 14f)
            lineTo(cx + 15f, cy)
            lineTo(cx - 9f, cy + 14f)
            close()
        }
        canvas.drawPath(play, fill)
    }

    private fun drawCheckeredFlag(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        fill: Paint,
        stroke: Paint,
        cut: Paint
    ) {
        // Pole
        stroke.strokeWidth = 3.2f
        canvas.drawLine(cx - 12f, cy - 15f, cx - 12f, cy + 16f, stroke)
        // Flag rectangle (4x3 checker)
        val left = cx - 10f
        val top = cy - 14f
        val cellW = 6f
        val cellH = 6f
        canvas.drawRoundRect(RectF(left - 1f, top - 1f, left + cellW * 4 + 1f, top + cellH * 3 + 1f), 2f, 2f, fill)
        for (row in 0 until 3) {
            for (col in 0 until 4) {
                val p = if ((row + col) % 2 == 0) fill else cut
                canvas.drawRect(
                    left + col * cellW,
                    top + row * cellH,
                    left + (col + 1) * cellW,
                    top + (row + 1) * cellH,
                    p
                )
            }
        }
    }

    private fun drawDiamond(canvas: Canvas, cx: Float, cy: Float, fill: Paint, cut: Paint) {
        val diamond = Path().apply {
            moveTo(cx, cy - 16f)
            lineTo(cx + 15f, cy)
            lineTo(cx, cy + 16f)
            lineTo(cx - 15f, cy)
            close()
        }
        canvas.drawPath(diamond, fill)
        canvas.drawCircle(cx, cy, 4.5f, cut)
    }

    private fun drawHome(canvas: Canvas, cx: Float, cy: Float, fill: Paint, cut: Paint) {
        val roof = Path().apply {
            moveTo(cx, cy - 16f)
            lineTo(cx + 16f, cy - 1f)
            lineTo(cx - 16f, cy - 1f)
            close()
        }
        canvas.drawPath(roof, fill)
        canvas.drawRoundRect(RectF(cx - 11.5f, cy - 2f, cx + 11.5f, cy + 14.5f), 1.5f, 1.5f, fill)
        canvas.drawRoundRect(RectF(cx - 3.5f, cy + 3.5f, cx + 3.5f, cy + 15f), 1.2f, 1.2f, cut)
    }

    private fun drawStar(canvas: Canvas, cx: Float, cy: Float, fill: Paint) {
        val outerR = 16.5f
        val innerR = 7.0f
        val star = Path()
        for (i in 0 until 10) {
            val angleRad = Math.toRadians(-90.0 + i * 36.0)
            val radius = if (i % 2 == 0) outerR else innerR
            val x = (cx + radius * cos(angleRad)).toFloat()
            val y = (cy + radius * sin(angleRad)).toFloat()
            if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
        }
        star.close()
        canvas.drawPath(star, fill)
    }

    private fun drawTemple(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        fill: Paint,
        stroke: Paint,
        cut: Paint
    ) {
        // Spire finial
        stroke.strokeWidth = 2.6f
        canvas.drawLine(cx, cy - 16f, cx, cy - 11f, stroke)
        // Upper pagoda roof
        val topRoof = Path().apply {
            moveTo(cx, cy - 12f)
            quadTo(cx + 5f, cy - 8f, cx + 11.5f, cy - 6.5f)
            lineTo(cx + 8.5f, cy - 4.5f)
            lineTo(cx - 8.5f, cy - 4.5f)
            lineTo(cx - 11.5f, cy - 6.5f)
            quadTo(cx - 5f, cy - 8f, cx, cy - 12f)
            close()
        }
        canvas.drawPath(topRoof, fill)
        // Lower pagoda roof
        val lowerRoof = Path().apply {
            moveTo(cx - 8f, cy - 4.5f)
            lineTo(cx + 8f, cy - 4.5f)
            quadTo(cx + 10.5f, cy - 0.5f, cx + 15.5f, cy + 1.5f)
            lineTo(cx + 11f, cy + 3.5f)
            lineTo(cx - 11f, cy + 3.5f)
            lineTo(cx - 15.5f, cy + 1.5f)
            quadTo(cx - 10.5f, cy - 0.5f, cx - 8f, cy - 4.5f)
            close()
        }
        canvas.drawPath(lowerRoof, fill)
        // Shrine body & doorway cutout
        canvas.drawRect(RectF(cx - 9f, cy + 3.5f, cx + 9f, cy + 13f), fill)
        canvas.drawRoundRect(RectF(cx - 3f, cy + 6f, cx + 3f, cy + 13.2f), 1.5f, 1.5f, cut)
        // Base plinth
        canvas.drawRoundRect(RectF(cx - 13f, cy + 12.5f, cx + 13f, cy + 15.5f), 1.5f, 1.5f, fill)
    }

    private fun drawPineTree(canvas: Canvas, cx: Float, cy: Float, fill: Paint) {
        val tiers = listOf(
            Triple(-16.5f, -4.5f, 8.5f),
            Triple(-9.5f, 2.5f, 11.5f),
            Triple(-2.5f, 10f, 14.5f)
        )
        for ((topY, baseY, halfW) in tiers) {
            val tier = Path().apply {
                moveTo(cx, cy + topY)
                lineTo(cx + halfW, cy + baseY)
                lineTo(cx - halfW, cy + baseY)
                close()
            }
            canvas.drawPath(tier, fill)
        }
        canvas.drawRoundRect(RectF(cx - 2.8f, cy + 9.5f, cx + 2.8f, cy + 16f), 1f, 1f, fill)
    }

    private fun drawShoppingBag(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        fill: Paint,
        stroke: Paint,
        cut: Paint
    ) {
        stroke.strokeWidth = 3.2f
        canvas.drawArc(RectF(cx - 6f, cy - 14.5f, cx + 6f, cy - 1.5f), 180f, 180f, false, stroke)
        val bag = Path().apply {
            moveTo(cx - 11.5f, cy - 4f)
            lineTo(cx + 11.5f, cy - 4f)
            lineTo(cx + 13.5f, cy + 14.5f)
            lineTo(cx - 13.5f, cy + 14.5f)
            close()
        }
        canvas.drawPath(bag, fill)
        canvas.drawCircle(cx - 5.5f, cy + 0.5f, 1.6f, cut)
        canvas.drawCircle(cx + 5.5f, cy + 0.5f, 1.6f, cut)
    }

    private fun drawMountainPeak(canvas: Canvas, cx: Float, cy: Float, fill: Paint) {
        val peak = Path().apply {
            moveTo(cx, cy - 13.5f)
            lineTo(cx + 14.5f, cy + 11.5f)
            lineTo(cx - 14.5f, cy + 11.5f)
            close()
        }
        canvas.drawPath(peak, fill)
    }

    private fun drawWaypointFlag(canvas: Canvas, cx: Float, cy: Float, fill: Paint, stroke: Paint) {
        stroke.strokeWidth = 3.2f
        canvas.drawLine(cx - 9.5f, cy - 15f, cx - 9.5f, cy + 16f, stroke)
        val flag = Path().apply {
            moveTo(cx - 8f, cy - 14.5f)
            lineTo(cx + 14.5f, cy - 8f)
            lineTo(cx + 9.5f, cy - 2f)
            lineTo(cx + 14.5f, cy + 4f)
            lineTo(cx - 8f, cy + 4f)
            close()
        }
        canvas.drawPath(flag, fill)
    }
}
