package com.motogeek.telemetry.domain.maps

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.motogeek.telemetry.domain.poi.OfflineMapPoiProvider
import com.motogeek.telemetry.domain.poi.OsmFreeSearchClient
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiLayerSource
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.RoutePoint
import com.motogeek.telemetry.service.NetworkPolicyGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

data class DecodedMvtFeature(
    val layer: String,
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    val tags: Map<String, String>
)

/**
 * Zero-dependency pure-Kotlin Mapbox Vector Tile (MVT v2.1) decoder for `.pbf` tiles
 * (both raw protobuf and gzip-compressed payloads).
 */
object MvtTileDecoder {

    val DEFAULT_POI_LAYERS: Set<String> = setOf(
        "poi",
        "mountain_peak",
        "place",
        "park",
        "aerodrome_label"
    )

    private const val WIRE_VARINT = 0
    private const val WIRE_FIXED64 = 1
    private const val WIRE_LENGTH_DELIMITED = 2
    private const val WIRE_FIXED32 = 5

    private const val GEOM_POINT = 1
    private const val GEOM_LINESTRING = 2
    private const val GEOM_POLYGON = 3

    private const val CMD_MOVE_TO = 1
    private const val CMD_LINE_TO = 2
    private const val CMD_CLOSE_PATH = 7

    fun decode(
        rawBytes: ByteArray,
        z: Int,
        x: Int,
        y: Int,
        targetLayers: Set<String> = DEFAULT_POI_LAYERS
    ): List<DecodedMvtFeature> {
        if (rawBytes.isEmpty() || z < 0 || z > 24 || targetLayers.isEmpty()) return emptyList()
        val payload = maybeGunzip(rawBytes) ?: return emptyList()
        if (payload.isEmpty()) return emptyList()

        val featuresOut = ArrayList<DecodedMvtFeature>()
        val reader = ProtoReader(payload, 0, payload.size)

        while (reader.hasRemaining()) {
            val tag = reader.readVarint32OrNull() ?: break
            val fieldNumber = tag ushr 3
            val wireType = tag and 0x7
            if (fieldNumber == 3 && wireType == WIRE_LENGTH_DELIMITED) {
                val len = reader.readVarint32OrNull() ?: break
                if (len < 0 || reader.pos + len > reader.end) break
                val layerStart = reader.pos
                val layerEnd = layerStart + len
                reader.pos = layerEnd
                decodeLayer(payload, layerStart, layerEnd, z, x, y, targetLayers, featuresOut)
            } else {
                if (!reader.skipField(wireType)) break
            }
        }
        return featuresOut
    }

    private fun maybeGunzip(rawBytes: ByteArray): ByteArray? {
        val isGzip = rawBytes.size >= 2 &&
            rawBytes[0] == 0x1f.toByte() &&
            rawBytes[1] == 0x8b.toByte()
        if (!isGzip) return rawBytes
        return try {
            GZIPInputStream(ByteArrayInputStream(rawBytes)).use { it.readBytes() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun findLayerName(bytes: ByteArray, start: Int, end: Int): String? {
        val scan = ProtoReader(bytes, start, end)
        while (scan.hasRemaining()) {
            val tag = scan.readVarint32OrNull() ?: return null
            val fieldNumber = tag ushr 3
            val wireType = tag and 0x7
            if (fieldNumber == 1 && wireType == WIRE_LENGTH_DELIMITED) {
                return scan.readStringOrNull()
            }
            if (!scan.skipField(wireType)) return null
        }
        return null
    }

    private fun decodeLayer(
        bytes: ByteArray,
        start: Int,
        end: Int,
        z: Int,
        x: Int,
        y: Int,
        targetLayers: Set<String>,
        out: MutableList<DecodedMvtFeature>
    ) {
        val layerName = findLayerName(bytes, start, end) ?: return
        if (layerName !in targetLayers) return

        val keys = ArrayList<String>()
        val values = ArrayList<String>()
        val featureSlices = ArrayList<Long>() // packed (fStart shl 32) or (fEnd and 0xffffffffL)
        var extent = 4096

        val reader = ProtoReader(bytes, start, end)
        while (reader.hasRemaining()) {
            val tag = reader.readVarint32OrNull() ?: break
            val fieldNumber = tag ushr 3
            val wireType = tag and 0x7
            when {
                fieldNumber == 1 && wireType == WIRE_LENGTH_DELIMITED -> {
                    if (!reader.skipField(wireType)) break
                }
                fieldNumber == 2 && wireType == WIRE_LENGTH_DELIMITED -> {
                    val len = reader.readVarint32OrNull() ?: break
                    if (len < 0 || reader.pos + len > reader.end) break
                    val fStart = reader.pos
                    val fEnd = fStart + len
                    reader.pos = fEnd
                    featureSlices.add((fStart.toLong() shl 32) or (fEnd.toLong() and 0xFFFF_FFFFL))
                }
                fieldNumber == 3 && wireType == WIRE_LENGTH_DELIMITED -> {
                    keys.add(reader.readStringOrNull() ?: break)
                }
                fieldNumber == 4 && wireType == WIRE_LENGTH_DELIMITED -> {
                    val len = reader.readVarint32OrNull() ?: break
                    if (len < 0 || reader.pos + len > reader.end) break
                    val vStart = reader.pos
                    val vEnd = vStart + len
                    reader.pos = vEnd
                    values.add(decodeValue(bytes, vStart, vEnd))
                }
                fieldNumber == 5 && wireType == WIRE_VARINT -> {
                    val ext = reader.readVarint32OrNull() ?: break
                    if (ext > 0) extent = ext
                }
                else -> {
                    if (!reader.skipField(wireType)) break
                }
            }
        }

        if (featureSlices.isEmpty()) return
        val extentD = extent.toDouble()
        val n = (1L shl z).toDouble()

        for (slice in featureSlices) {
            val fStart = (slice ushr 32).toInt()
            val fEnd = (slice and 0xFFFF_FFFFL).toInt()
            decodeFeature(
                bytes = bytes,
                start = fStart,
                end = fEnd,
                layerName = layerName,
                keys = keys,
                values = values,
                extent = extentD,
                n = n,
                tileX = x,
                tileY = y,
                out = out
            )
        }
    }

    private fun decodeValue(bytes: ByteArray, start: Int, end: Int): String {
        val reader = ProtoReader(bytes, start, end)
        var result = ""
        while (reader.hasRemaining()) {
            val tag = reader.readVarint32OrNull() ?: break
            val fieldNumber = tag ushr 3
            val wireType = tag and 0x7
            when {
                fieldNumber == 1 && wireType == WIRE_LENGTH_DELIMITED -> {
                    result = reader.readStringOrNull() ?: break
                }
                fieldNumber == 2 && wireType == WIRE_FIXED32 -> {
                    val bits = reader.readFixed32OrNull() ?: break
                    result = Float.fromBits(bits).toString()
                }
                fieldNumber == 3 && wireType == WIRE_FIXED64 -> {
                    val bits = reader.readFixed64OrNull() ?: break
                    result = Double.fromBits(bits).toString()
                }
                fieldNumber == 4 && wireType == WIRE_VARINT -> {
                    val v = reader.readVarint64OrNull() ?: break
                    result = v.toString()
                }
                fieldNumber == 5 && wireType == WIRE_VARINT -> {
                    val v = reader.readVarint64OrNull() ?: break
                    result = java.lang.Long.toUnsignedString(v)
                }
                fieldNumber == 6 && wireType == WIRE_VARINT -> {
                    val raw = reader.readVarint64OrNull() ?: break
                    val signed = (raw ushr 1) xor -(raw and 1L)
                    result = signed.toString()
                }
                fieldNumber == 7 && wireType == WIRE_VARINT -> {
                    val v = reader.readVarint64OrNull() ?: break
                    result = (v != 0L).toString()
                }
                else -> {
                    if (!reader.skipField(wireType)) break
                }
            }
        }
        return result
    }

    private fun decodeFeature(
        bytes: ByteArray,
        start: Int,
        end: Int,
        layerName: String,
        keys: List<String>,
        values: List<String>,
        extent: Double,
        n: Double,
        tileX: Int,
        tileY: Int,
        out: MutableList<DecodedMvtFeature>
    ) {
        var featureId = 0L
        var geomType = 0
        val tagIndices = ArrayList<Int>(8)
        val geomInts = ArrayList<Int>(16)

        val reader = ProtoReader(bytes, start, end)
        while (reader.hasRemaining()) {
            val tag = reader.readVarint32OrNull() ?: break
            val fieldNumber = tag ushr 3
            val wireType = tag and 0x7
            when {
                fieldNumber == 1 && wireType == WIRE_VARINT -> {
                    featureId = reader.readVarint64OrNull() ?: break
                }
                fieldNumber == 2 && wireType == WIRE_LENGTH_DELIMITED -> {
                    val len = reader.readVarint32OrNull() ?: break
                    if (len < 0 || reader.pos + len > reader.end) break
                    val packedEnd = reader.pos + len
                    while (reader.pos < packedEnd) {
                        tagIndices.add(reader.readVarint32OrNull() ?: break)
                    }
                    reader.pos = packedEnd
                }
                fieldNumber == 2 && wireType == WIRE_VARINT -> {
                    tagIndices.add(reader.readVarint32OrNull() ?: break)
                }
                fieldNumber == 3 && wireType == WIRE_VARINT -> {
                    geomType = reader.readVarint32OrNull() ?: break
                }
                fieldNumber == 4 && wireType == WIRE_LENGTH_DELIMITED -> {
                    val len = reader.readVarint32OrNull() ?: break
                    if (len < 0 || reader.pos + len > reader.end) break
                    val packedEnd = reader.pos + len
                    while (reader.pos < packedEnd) {
                        geomInts.add(reader.readVarint32OrNull() ?: break)
                    }
                    reader.pos = packedEnd
                }
                fieldNumber == 4 && wireType == WIRE_VARINT -> {
                    geomInts.add(reader.readVarint32OrNull() ?: break)
                }
                else -> {
                    if (!reader.skipField(wireType)) break
                }
            }
        }

        if (geomInts.isEmpty()) return

        val tags = LinkedHashMap<String, String>(tagIndices.size / 2 + 1)
        var ti = 0
        while (ti + 1 < tagIndices.size) {
            val k = keys.getOrNull(tagIndices[ti])
            val v = values.getOrNull(tagIndices[ti + 1])
            if (k != null && v != null) {
                tags[k] = v
            }
            ti += 2
        }

        when (geomType) {
            GEOM_POINT -> {
                var cx = 0
                var cy = 0
                var idx = 0
                while (idx < geomInts.size) {
                    val cmdInt = geomInts[idx++]
                    val cmdId = cmdInt and 0x7
                    val count = cmdInt ushr 3
                    if (cmdId == CMD_MOVE_TO) {
                        for (c in 0 until count) {
                            if (idx + 1 >= geomInts.size) break
                            cx += zigzag32(geomInts[idx++])
                            cy += zigzag32(geomInts[idx++])
                            emitPoint(layerName, featureId, cx.toDouble(), cy.toDouble(), extent, n, tileX, tileY, tags, out)
                        }
                    } else if (cmdId == CMD_LINE_TO) {
                        val skip = count * 2
                        idx = (idx + skip).coerceAtMost(geomInts.size)
                    }
                }
            }
            GEOM_LINESTRING -> {
                val pts = ArrayList<Pair<Double, Double>>()
                var cx = 0
                var cy = 0
                var idx = 0
                var started = false
                while (idx < geomInts.size) {
                    val cmdInt = geomInts[idx++]
                    val cmdId = cmdInt and 0x7
                    val count = cmdInt ushr 3
                    when (cmdId) {
                        CMD_MOVE_TO -> {
                            if (started) break // midpoint of first linestring
                            started = true
                            for (c in 0 until count) {
                                if (idx + 1 >= geomInts.size) break
                                cx += zigzag32(geomInts[idx++])
                                cy += zigzag32(geomInts[idx++])
                                pts.add(cx.toDouble() to cy.toDouble())
                            }
                        }
                        CMD_LINE_TO -> {
                            for (c in 0 until count) {
                                if (idx + 1 >= geomInts.size) break
                                cx += zigzag32(geomInts[idx++])
                                cy += zigzag32(geomInts[idx++])
                                pts.add(cx.toDouble() to cy.toDouble())
                            }
                        }
                    }
                }
                if (pts.isNotEmpty()) {
                    val (mx, my) = computePolylineMidpoint(pts)
                    emitPoint(layerName, featureId, mx, my, extent, n, tileX, tileY, tags, out)
                }
            }
            GEOM_POLYGON -> {
                val ring = ArrayList<Pair<Double, Double>>()
                var cx = 0
                var cy = 0
                var idx = 0
                var started = false
                loop@ while (idx < geomInts.size) {
                    val cmdInt = geomInts[idx++]
                    val cmdId = cmdInt and 0x7
                    val count = cmdInt ushr 3
                    when (cmdId) {
                        CMD_MOVE_TO -> {
                            if (started) break@loop // first ring only
                            started = true
                            for (c in 0 until count) {
                                if (idx + 1 >= geomInts.size) break
                                cx += zigzag32(geomInts[idx++])
                                cy += zigzag32(geomInts[idx++])
                                ring.add(cx.toDouble() to cy.toDouble())
                            }
                        }
                        CMD_LINE_TO -> {
                            for (c in 0 until count) {
                                if (idx + 1 >= geomInts.size) break
                                cx += zigzag32(geomInts[idx++])
                                cy += zigzag32(geomInts[idx++])
                                ring.add(cx.toDouble() to cy.toDouble())
                            }
                        }
                        CMD_CLOSE_PATH -> {
                            break@loop
                        }
                    }
                }
                if (ring.isNotEmpty()) {
                    val (rx, ry) = computePolygonCentroid(ring)
                    emitPoint(layerName, featureId, rx, ry, extent, n, tileX, tileY, tags, out)
                }
            }
        }
    }

    private fun emitPoint(
        layerName: String,
        featureId: Long,
        px: Double,
        py: Double,
        extent: Double,
        n: Double,
        tileX: Int,
        tileY: Int,
        tags: Map<String, String>,
        out: MutableList<DecodedMvtFeature>
    ) {
        val lon = ((tileX + px / extent) / n) * 360.0 - 180.0
        val latRad = atan(sinh(PI * (1.0 - 2.0 * (tileY + py / extent) / n)))
        val lat = Math.toDegrees(latRad)
        if (!lat.isFinite() || !lon.isFinite()) return
        out.add(
            DecodedMvtFeature(
                layer = layerName,
                id = featureId,
                latitude = lat,
                longitude = lon,
                tags = tags
            )
        )
    }

    private fun computePolylineMidpoint(pts: List<Pair<Double, Double>>): Pair<Double, Double> {
        if (pts.size == 1) return pts[0]
        var totalLen = 0.0
        for (i in 0 until pts.size - 1) {
            totalLen += hypot(pts[i + 1].first - pts[i].first, pts[i + 1].second - pts[i].second)
        }
        if (totalLen <= 1e-9) return pts[0]
        val half = totalLen / 2.0
        var acc = 0.0
        for (i in 0 until pts.size - 1) {
            val a = pts[i]
            val b = pts[i + 1]
            val seg = hypot(b.first - a.first, b.second - a.second)
            if (acc + seg >= half && seg > 1e-9) {
                val t = (half - acc) / seg
                return (a.first + (b.first - a.first) * t) to (a.second + (b.second - a.second) * t)
            }
            acc += seg
        }
        return pts.last()
    }

    private fun computePolygonCentroid(ring: List<Pair<Double, Double>>): Pair<Double, Double> {
        if (ring.size == 1) return ring[0]
        if (ring.size == 2) return ((ring[0].first + ring[1].first) / 2.0) to ((ring[0].second + ring[1].second) / 2.0)

        var signedArea2 = 0.0
        var cx = 0.0
        var cy = 0.0
        for (i in ring.indices) {
            val (x0, y0) = ring[i]
            val (x1, y1) = ring[(i + 1) % ring.size]
            val cross = x0 * y1 - x1 * y0
            signedArea2 += cross
            cx += (x0 + x1) * cross
            cy += (y0 + y1) * cross
        }
        if (abs(signedArea2) > 1e-6) {
            return (cx / (3.0 * signedArea2)) to (cy / (3.0 * signedArea2))
        }
        var sumX = 0.0
        var sumY = 0.0
        for ((x, y) in ring) {
            sumX += x
            sumY += y
        }
        return (sumX / ring.size) to (sumY / ring.size)
    }

    private fun hypot(dx: Double, dy: Double): Double = sqrt(dx * dx + dy * dy)

    private fun zigzag32(v: Int): Int = (v ushr 1) xor -(v and 1)

    private class ProtoReader(
        private val buf: ByteArray,
        var pos: Int,
        val end: Int
    ) {
        fun hasRemaining(): Boolean = pos < end

        fun readVarint32OrNull(): Int? {
            val v = readVarint64OrNull() ?: return null
            return v.toInt()
        }

        fun readVarint64OrNull(): Long? {
            var shift = 0
            var result = 0L
            while (pos < end && shift < 64) {
                val b = buf[pos++].toInt() and 0xFF
                result = result or ((b.toLong() and 0x7FL) shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            return null
        }

        fun readFixed32OrNull(): Int? {
            if (pos + 4 > end) return null
            val b0 = buf[pos++].toInt() and 0xFF
            val b1 = buf[pos++].toInt() and 0xFF
            val b2 = buf[pos++].toInt() and 0xFF
            val b3 = buf[pos++].toInt() and 0xFF
            return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        }

        fun readFixed64OrNull(): Long? {
            if (pos + 8 > end) return null
            var v = 0L
            for (i in 0 until 8) {
                v = v or ((buf[pos++].toLong() and 0xFFL) shl (i * 8))
            }
            return v
        }

        fun readStringOrNull(): String? {
            val len = readVarint32OrNull() ?: return null
            if (len < 0 || pos + len > end) return null
            val s = String(buf, pos, len, Charsets.UTF_8)
            pos += len
            return s
        }

        fun skipField(wireType: Int): Boolean {
            return when (wireType) {
                WIRE_VARINT -> readVarint64OrNull() != null
                WIRE_FIXED64 -> {
                    if (pos + 8 > end) false else {
                        pos += 8
                        true
                    }
                }
                WIRE_LENGTH_DELIMITED -> {
                    val len = readVarint32OrNull() ?: return false
                    if (len < 0 || pos + len > end) false else {
                        pos += len
                        true
                    }
                }
                WIRE_FIXED32 -> {
                    if (pos + 4 > end) false else {
                        pos += 4
                        true
                    }
                }
                else -> false
            }
        }
    }
}

private val FUEL_VALUES = setOf("fuel", "petrol", "gas_station")
private val CAFE_VALUES = setOf("cafe", "coffee", "coffee_shop", "tea", "bakery")
private val RESTAURANT_VALUES = setOf("restaurant", "fast_food", "food_court", "pub", "bar", "biergarten")
private val HOTEL_VALUES = setOf(
    "hotel", "motel", "guest_house", "hostel", "resort", "lodging",
    "campsite", "camp_site", "alpine_hut", "chalet", "caravan_site"
)
private val VIEWPOINT_VALUES = setOf(
    "viewpoint", "mountain_peak", "peak", "saddle", "cliff", "lookout", "observation_tower"
)
private val SIGHTS_CLASS_VALUES = setOf(
    "attraction", "castle", "monument", "museum", "place_of_worship", "park",
    "gallery", "historic", "tourism", "stadium", "zoo", "theme_park", "ruins"
)
private val SIGHTS_SUBCLASS_VALUES = setOf(
    "place_of_worship", "temple", "church", "chapel", "mosque", "synagogue", "shrine",
    "castle", "museum", "monument", "memorial", "attraction", "ruins", "archaeological_site",
    "fort", "palace", "tower", "heritage", "gallery", "artwork", "theme_park",
    "waterfall", "cave_entrance", "hot_spring", "park", "national_park", "nature_reserve",
    "zoo", "wayside_shrine", "wayside_cross"
)
private val MOTO_PRIMARY_VALUES = setOf("motorcycle", "motorcycle_repair", "car_repair", "tyres", "tyre", "car_parts")
private val MOTO_SECONDARY_VALUES = setOf("shop", "supermarket", "convenience", "hardware", "department_store", "mall", "bicycle")
private val PARKING_VALUES = setOf("parking", "motorcycle_parking", "parking_entrance")
private val HOSPITAL_VALUES = setOf("hospital", "clinic", "pharmacy", "doctors", "dentist", "emergency")

fun classifyMvtFeature(feature: DecodedMvtFeature): Set<OsmPoiCategory> {
    val layer = feature.layer.lowercase(Locale.US)
    val cls = feature.tags["class"]?.trim()?.lowercase(Locale.US).orEmpty()
    val sub = feature.tags["subclass"]?.trim()?.lowercase(Locale.US).orEmpty()
    val amenity = feature.tags["amenity"]?.trim()?.lowercase(Locale.US).orEmpty()
    val tourism = feature.tags["tourism"]?.trim()?.lowercase(Locale.US).orEmpty()
    val shop = feature.tags["shop"]?.trim()?.lowercase(Locale.US).orEmpty()
    val historic = feature.tags["historic"]?.trim()?.lowercase(Locale.US).orEmpty()
    val natural = feature.tags["natural"]?.trim()?.lowercase(Locale.US).orEmpty()
    val craft = feature.tags["craft"]?.trim()?.lowercase(Locale.US).orEmpty()

    val out = LinkedHashSet<OsmPoiCategory>()
    if (layer == "mountain_peak") {
        out.add(OsmPoiCategory.VIEWPOINT)
    }
    if (layer == "park") {
        out.add(OsmPoiCategory.SIGHTS)
    }

    if (cls in FUEL_VALUES || sub in FUEL_VALUES || amenity == "fuel") {
        out.add(OsmPoiCategory.FUEL)
    }
    if (cls in CAFE_VALUES || sub in CAFE_VALUES || amenity == "cafe" || shop in setOf("coffee", "tea", "bakery")) {
        out.add(OsmPoiCategory.CAFE)
    }
    if (cls in RESTAURANT_VALUES || sub in RESTAURANT_VALUES || amenity in RESTAURANT_VALUES) {
        out.add(OsmPoiCategory.RESTAURANT)
    }
    if (cls in HOTEL_VALUES || sub in HOTEL_VALUES || tourism in HOTEL_VALUES) {
        out.add(OsmPoiCategory.HOTEL)
    }
    if (cls in VIEWPOINT_VALUES || sub in VIEWPOINT_VALUES || tourism == "viewpoint") {
        out.add(OsmPoiCategory.VIEWPOINT)
    }
    if (cls in SIGHTS_CLASS_VALUES || sub in SIGHTS_SUBCLASS_VALUES ||
        tourism in setOf("attraction", "museum", "gallery", "artwork", "theme_park") ||
        historic.isNotEmpty() ||
        amenity == "place_of_worship" ||
        natural in setOf("waterfall", "cave_entrance", "hot_spring")
    ) {
        out.add(OsmPoiCategory.SIGHTS)
    }
    if (cls in MOTO_PRIMARY_VALUES || sub in MOTO_PRIMARY_VALUES ||
        cls in MOTO_SECONDARY_VALUES || sub in MOTO_SECONDARY_VALUES ||
        shop in MOTO_PRIMARY_VALUES || shop in MOTO_SECONDARY_VALUES ||
        craft == "motorcycle_repair"
    ) {
        out.add(OsmPoiCategory.MOTO_SHOP)
    }
    if (cls in PARKING_VALUES || sub in PARKING_VALUES || amenity in PARKING_VALUES) {
        out.add(OsmPoiCategory.PARKING)
    }
    if (cls in HOSPITAL_VALUES || sub in HOSPITAL_VALUES || amenity in HOSPITAL_VALUES) {
        out.add(OsmPoiCategory.HOSPITAL)
    }
    return out
}

/**
 * Extracts POIs from MapLibre Native offline vector packs (`mbgl-offline.db`) and disk-cached
 * OpenFreeMap `.pbf` tiles (`vector_poi_tiles/{z}/{x}/{y}.pbf`), automatically decoding lower-zoom
 * tiles and fetching up to 9/25 missing `z=14` tiles when online and no local `z=14` tiles exist.
 */
class VectorPackPoiExtractor(
    private val context: Context,
    private val offlineMapManager: OfflineMapManager
) : OfflineMapPoiProvider {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    private val tileJsonMutex = Mutex()

    @Volatile
    private var cachedTileUrlTemplate: String? = null

    fun vectorPoiTilesDir(): File = File(offlineMapManager.mapsRootDir(), "vector_poi_tiles").apply { mkdirs() }

    private fun mbglDbFile(): File {
        val vaultDb = PersistentStorageManager.vectorVaultDbFile(context)
        return if (vaultDb.exists() && vaultDb.isFile && vaultDb.length() > 4096L) {
            vaultDb
        } else {
            File(context.filesDir, "mbgl-offline.db")
        }
    }

    private fun diskTileFile(z: Int, x: Int, y: Int): File =
        File(File(File(vectorPoiTilesDir(), z.toString()), x.toString()), "$y.pbf")

    private fun hasAnyLocalVectorContext(): Boolean {
        val db = mbglDbFile()
        if (db.exists() && db.isFile && db.length() > 0L) return true
        if (offlineMapManager.getAllNativePackManifests().isNotEmpty()) return true
        val dir = vectorPoiTilesDir()
        return dir.exists() && (dir.listFiles()?.isNotEmpty() == true)
    }

    private suspend fun resolveOpenFreeMapTileTemplate(): String? {
        cachedTileUrlTemplate?.let { return it }
        return tileJsonMutex.withLock {
            cachedTileUrlTemplate?.let { return@withLock it }
            val resolved = try {
                val req = Request.Builder()
                    .url(OPENFREEMAP_TILEJSON_URL)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null
                    else {
                        val body = resp.body?.string().orEmpty()
                        val tilesArr = JSONObject(body).optJSONArray("tiles")
                        val tpl = tilesArr?.optString(0)?.trim()
                        tpl?.takeIf { it.contains("{z}") && it.contains("{x}") && it.contains("{y}") }
                    }
                }
            } catch (_: Throwable) {
                null
            }
            if (resolved != null) {
                cachedTileUrlTemplate = resolved
            }
            resolved
        }
    }

    private fun isRasterOrDemUrl(urlTemplate: String?): Boolean {
        val lower = urlTemplate?.lowercase(Locale.US).orEmpty()
        return lower.contains(".png") ||
            lower.contains(".jpg") ||
            lower.contains(".jpeg") ||
            lower.contains(".webp") ||
            lower.contains("terrarium")
    }

    private fun decompressTileBlobIfNeeded(data: ByteArray, compressedFlag: Int): ByteArray {
        if (data.size >= 2 && data[0] == 0x1f.toByte() && data[1] == 0x8b.toByte()) {
            return data
        }
        if (compressedFlag == 1 && data.isNotEmpty()) {
            return try {
                InflaterInputStream(ByteArrayInputStream(data)).use { it.readBytes() }
            } catch (_: Throwable) {
                data
            }
        }
        return data
    }

    private data class TileCoord(val z: Int, val x: Int, val y: Int)

    private fun readMbglTileCoordsAndPayloads(
        zFilter: Int?,
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int,
        outMap: LinkedHashMap<TileCoord, ByteArray>
    ) {
        val dbFile = mbglDbFile()
        if (!dbFile.exists() || !dbFile.isFile || dbFile.length() <= 0L) return
        var db: SQLiteDatabase? = null
        try {
            db = SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
            )
            var hasCompressedCol = false
            db.rawQuery("PRAGMA table_info(tiles)", null).use { pragmaCursor ->
                val nameIdx = pragmaCursor.getColumnIndex("name")
                while (pragmaCursor.moveToNext()) {
                    if (nameIdx >= 0 && pragmaCursor.getString(nameIdx).equals("compressed", ignoreCase = true)) {
                        hasCompressedCol = true
                        break
                    }
                }
            }

            val cols = if (hasCompressedCol) "url_template, z, x, y, data, compressed" else "url_template, z, x, y, data"
            val sql = if (zFilter != null) {
                "SELECT $cols FROM tiles WHERE z = ? AND x BETWEEN ? AND ? AND y BETWEEN ? AND ?"
            } else {
                "SELECT $cols FROM tiles"
            }
            val args = if (zFilter != null) {
                arrayOf(zFilter.toString(), minX.toString(), maxX.toString(), minY.toString(), maxY.toString())
            } else {
                null
            }
            db.rawQuery(sql, args).use { cursor ->
                val urlIdx = cursor.getColumnIndex("url_template")
                val zIdx = cursor.getColumnIndex("z")
                val xIdx = cursor.getColumnIndex("x")
                val yIdx = cursor.getColumnIndex("y")
                val dataIdx = cursor.getColumnIndex("data")
                val compIdx = if (hasCompressedCol) cursor.getColumnIndex("compressed") else -1

                while (cursor.moveToNext()) {
                    val urlTpl = if (urlIdx >= 0) cursor.getString(urlIdx) else null
                    if (isRasterOrDemUrl(urlTpl)) continue
                    val tz = if (zIdx >= 0) cursor.getInt(zIdx) else continue
                    val tx = if (xIdx >= 0) cursor.getInt(xIdx) else continue
                    val ty = if (yIdx >= 0) cursor.getInt(yIdx) else continue
                    val blob = if (dataIdx >= 0) cursor.getBlob(dataIdx) else null
                    if (blob == null || blob.isEmpty()) continue
                    val comp = if (compIdx >= 0) cursor.getInt(compIdx) else 0
                    val coord = TileCoord(tz, tx, ty)
                    outMap.putIfAbsent(coord, decompressTileBlobIfNeeded(blob, comp))
                }
            }
        } catch (_: Throwable) {
            // Safe fallback if mbgl-offline.db is locked, empty, or not yet initialized
        } finally {
            try {
                db?.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun readLocalTilesInRange(
        z: Int,
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int,
        maxTiles: Int = 64
    ): LinkedHashMap<TileCoord, ByteArray> {
        val out = LinkedHashMap<TileCoord, ByteArray>()
        val maxIdx = (1 shl z) - 1
        val cx0 = minX.coerceIn(0, maxIdx)
        val cx1 = maxX.coerceIn(0, maxIdx)
        val cy0 = minY.coerceIn(0, maxIdx)
        val cy1 = maxY.coerceIn(0, maxIdx)
        if (cx0 > cx1 || cy0 > cy1) return out

        // 1. Check disk cache vector_poi_tiles/{z}/{x}/{y}.pbf
        for (tx in cx0..cx1) {
            for (ty in cy0..cy1) {
                if (out.size >= maxTiles) break
                val f = diskTileFile(z, tx, ty)
                if (f.exists() && f.isFile && f.length() > 0L) {
                    runCatching { f.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { bytes ->
                        out[TileCoord(z, tx, ty)] = bytes
                    }
                }
            }
        }

        // 2. Check mbgl-offline.db
        if (out.size < maxTiles) {
            readMbglTileCoordsAndPayloads(z, cx0, cx1, cy0, cy1, out)
        }
        return out
    }

    private fun readAvailableLowerZoomTiles(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        maxTiles: Int = 24
    ): LinkedHashMap<TileCoord, ByteArray> {
        val out = LinkedHashMap<TileCoord, ByteArray>()
        for (z in 13 downTo 8) {
            val (x0, y0) = latLonToTile(maxLat, minLon, z)
            val (x1, y1) = latLonToTile(minLat, maxLon, z)
            val found = readLocalTilesInRange(
                z = z,
                minX = min(x0, x1),
                maxX = max(x0, x1),
                minY = min(y0, y1),
                maxY = max(y0, y1),
                maxTiles = maxTiles - out.size
            )
            out.putAll(found)
            if (out.isNotEmpty()) break
        }
        return out
    }

    private suspend fun fetchMissingZ14Tiles(
        coords: List<TileCoord>,
        maxDownloads: Int,
        existingLocal: MutableMap<TileCoord, ByteArray>
    ) {
        if (maxDownloads <= 0 || coords.isEmpty()) return
        if (!NetworkPolicyGuard.checkOnlineAllowed(context)) return
        val template = resolveOpenFreeMapTileTemplate() ?: return

        var downloaded = 0
        for (coord in coords) {
            coroutineContext.ensureActive()
            if (downloaded >= maxDownloads) break
            if (coord.z != 14) continue
            if (existingLocal.containsKey(coord)) continue
            val targetFile = diskTileFile(coord.z, coord.x, coord.y)
            if (targetFile.exists() && targetFile.isFile && targetFile.length() > 0L) {
                runCatching { targetFile.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let {
                    existingLocal[coord] = it
                }
                continue
            }

            val url = template
                .replace("{z}", coord.z.toString())
                .replace("{x}", coord.x.toString())
                .replace("{y}", coord.y.toString())
            val bytes = try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.bytes() else null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (bytes != null && bytes.isNotEmpty()) {
                writeBytesAtomically(targetFile, bytes)
                existingLocal[coord] = bytes
                downloaded++
            }
        }
    }

    private fun writeBytesAtomically(targetFile: File, bytes: ByteArray) {
        try {
            targetFile.parentFile?.mkdirs()
            val tmp = File(targetFile.parentFile, "${targetFile.name}.tmp.${System.nanoTime()}")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(targetFile)) {
                targetFile.writeBytes(bytes)
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }

    private fun gridAroundCenter(centerLat: Double, centerLon: Double, z: Int, radiusTiles: Int): List<TileCoord> {
        val maxIdx = (1 shl z) - 1
        val (cx, cy) = latLonToTile(centerLat, centerLon, z)
        val out = ArrayList<TileCoord>((2 * radiusTiles + 1) * (2 * radiusTiles + 1))
        for (dy in -radiusTiles..radiusTiles) {
            for (dx in -radiusTiles..radiusTiles) {
                val tx = (cx + dx).coerceIn(0, maxIdx)
                val ty = (cy + dy).coerceIn(0, maxIdx)
                val coord = TileCoord(z, tx, ty)
                if (coord !in out) out.add(coord)
            }
        }
        return out
    }

    private suspend fun collectTilesForArea(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        centerLat: Double,
        centerLon: Double,
        maxZ14Downloads: Int,
        allowNetworkWithoutDb: Boolean
    ): LinkedHashMap<TileCoord, ByteArray> {
        val (x0, y0) = latLonToTile(maxLat, minLon, 14)
        val (x1, y1) = latLonToTile(minLat, maxLon, 14)
        val minX = min(x0, x1)
        val maxX = max(x0, x1)
        val minY = min(y0, y1)
        val maxY = max(y0, y1)

        // Clamp window around center if bbox is huge
        val (cx, cy) = latLonToTile(centerLat, centerLon, 14)
        val wMinX = max(minX, cx - 6)
        val wMaxX = min(maxX, cx + 6)
        val wMinY = max(minY, cy - 6)
        val wMaxY = min(maxY, cy + 6)

        val tiles = readLocalTilesInRange(14, wMinX, wMaxX, wMinY, wMaxY, maxTiles = 169)
        if (tiles.isEmpty()) {
            // Zoom-insufficient fallback: decode lower-zoom tiles first
            val lower = readAvailableLowerZoomTiles(minLat, maxLat, minLon, maxLon)
            tiles.putAll(lower)
        }
        // If any desired z=14 tiles around center are still missing (e.g. pack/viewport zoom < 14),
        // fetch ONLY the missing ones once and cache them on disk in vector_poi_tiles/14/{x}/{y}.pbf.
        if ((allowNetworkWithoutDb || hasAnyLocalVectorContext()) &&
            NetworkPolicyGuard.checkOnlineAllowed(context)
        ) {
            val maxIdx = (1 shl 14) - 1
            val desiredCoords = when {
                maxZ14Downloads >= 25 -> gridAroundCenter(centerLat, centerLon, 14, 2)
                maxZ14Downloads in 10..24 -> {
                    val center3x3 = gridAroundCenter(centerLat, centerLon, 14, 1)
                    val spanX = maxX - minX
                    val spanY = maxY - minY
                    val midX = (minX + maxX) / 2
                    val midY = (minY + maxY) / 2
                    val q1X = minX + spanX / 4
                    val q3X = minX + (spanX * 3) / 4
                    val q1Y = minY + spanY / 4
                    val q3Y = minY + (spanY * 3) / 4
                    val distributed = listOf(
                        q1X to q1Y,
                        q3X to q1Y,
                        q1X to q3Y,
                        q3X to q3Y,
                        midX to minY,
                        midX to maxY,
                        minX to midY,
                        maxX to midY
                    ).map { (x, y) ->
                        TileCoord(14, x.coerceIn(0, maxIdx), y.coerceIn(0, maxIdx))
                    }.filter { it !in center3x3 }
                        .distinct()
                        .take(7)
                    center3x3 + distributed
                }
                else -> gridAroundCenter(centerLat, centerLon, 14, 1)
            }
            if (desiredCoords.any { !tiles.containsKey(it) }) {
                fetchMissingZ14Tiles(desiredCoords, maxZ14Downloads, tiles)
            }
        }
        return tiles
    }

    suspend fun analyzeVectorPack(
        regionId: Long,
        packName: String,
        categories: Set<OsmPoiCategory>,
        focusLat: Double? = null,
        focusLon: Double? = null,
        onProgress: (suspend (tilesScanned: Int, totalTiles: Int, foundSoFar: Int) -> Unit)? = null
    ): Result<MapsforgeMapAnalysisResult> = withContext(Dispatchers.IO) {
        val manifest = offlineMapManager.getNativePackManifest(regionId)
            ?: return@withContext Result.failure(IllegalArgumentException("Vector pack manifest not found for #$regionId"))

        val minLat = minOf(manifest.north, manifest.south).coerceIn(-85.0, 85.0)
        val maxLat = maxOf(manifest.north, manifest.south).coerceIn(-85.0, 85.0)
        val minLon = minOf(manifest.west, manifest.east).coerceIn(-180.0, 180.0)
        val maxLon = maxOf(manifest.west, manifest.east).coerceIn(-180.0, 180.0)

        val centerLat = focusLat?.takeIf { it.isFinite() } ?: ((minLat + maxLat) / 2.0)
        val centerLon = focusLon?.takeIf { it.isFinite() } ?: ((minLon + maxLon) / 2.0)
        val radiusMeters = GeoUtils.distanceMeters(centerLat, centerLon, maxLat, maxLon)
            .takeIf { it.isFinite() && it > 0.0 }
            ?.roundToInt()
            ?.coerceAtLeast(1_000)
            ?: 10_000

        if (categories.isEmpty()) {
            onProgress?.invoke(0, 0, 0)
            return@withContext Result.success(
                MapsforgeMapAnalysisResult(
                    fileName = packName,
                    fileSizeBytes = manifest.completedBytes,
                    centerLat = centerLat,
                    centerLon = centerLon,
                    radiusMeters = radiusMeters,
                    embeddedLanguages = listOf("local", "en"),
                    countsByCategory = emptyMap(),
                    poisByCategory = emptyMap(),
                    totalPois = 0
                )
            )
        }

        try {
            val tiles = collectTilesForArea(
                minLat = minLat,
                maxLat = maxLat,
                minLon = minLon,
                maxLon = maxLon,
                centerLat = centerLat,
                centerLon = centerLon,
                maxZ14Downloads = 25,
                allowNetworkWithoutDb = true
            )

            val rawByCategory = categories.associateWith { mutableListOf<PoiResultItem>() }
            val seenIdsByCategory = categories.associateWith { HashSet<String>() }
            val totalTiles = tiles.size
            val sourceLabel = "Vector pack ($packName)"
            onProgress?.invoke(0, totalTiles, 0)

            var scanned = 0
            for ((coord, bytes) in tiles) {
                coroutineContext.ensureActive()
                val features = MvtTileDecoder.decode(bytes, coord.z, coord.x, coord.y)
                for (feature in features) {
                    if (!feature.latitude.isFinite() || !feature.longitude.isFinite()) continue
                    if (feature.latitude !in minLat..maxLat || feature.longitude !in minLon..maxLon) continue
                    val matchedCats = classifyMvtFeature(feature)
                    if (matchedCats.isEmpty()) continue
                    val distM = GeoUtils.distanceMeters(centerLat, centerLon, feature.latitude, feature.longitude)
                        .takeIf { it.isFinite() }
                    for (cat in matchedCats) {
                        if (cat !in categories) continue
                        val item = buildPoiResultItem(
                            feature = feature,
                            requestedCategory = cat,
                            distanceMeters = distM,
                            detourMeters = null,
                            sourceLabel = sourceLabel
                        ) ?: continue
                        if (seenIdsByCategory.getValue(cat).add(item.id)) {
                            rawByCategory.getValue(cat).add(item)
                        }
                    }
                }
                scanned++
                val foundSoFar = rawByCategory.values.sumOf { it.size }
                onProgress?.invoke(scanned, totalTiles, foundSoFar)
            }

            val dedupedByCategory = rawByCategory.mapValues { (_, items) ->
                OsmFreeSearchClient.mergeAndDeduplicatePois(items, sortByDetour = false)
            }
            val countsByCategory = categories.associateWith { cat -> dedupedByCategory[cat]?.size ?: 0 }
            val nonEmpty = dedupedByCategory.filterValues { it.isNotEmpty() }
            Result.success(
                MapsforgeMapAnalysisResult(
                    fileName = packName,
                    fileSizeBytes = manifest.completedBytes,
                    centerLat = centerLat,
                    centerLon = centerLon,
                    radiusMeters = radiusMeters,
                    embeddedLanguages = listOf("local", "en"),
                    countsByCategory = countsByCategory,
                    poisByCategory = nonEmpty,
                    totalPois = countsByCategory.values.sum()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    override suspend fun searchNearby(
        category: OsmPoiCategory?,
        query: String?,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        limit: Int
    ): List<PoiResultItem> = withContext(Dispatchers.IO) {
        if (!centerLat.isFinite() || !centerLon.isFinite()) return@withContext emptyList()
        val safeRadiusM = radiusMeters.coerceIn(500, 120_000)
        val latDelta = safeRadiusM / 111_000.0
        val lonDelta = safeRadiusM / (111_000.0 * cos(Math.toRadians(centerLat)).coerceAtLeast(0.2))
        val minLat = (centerLat - latDelta).coerceIn(-85.0, 85.0)
        val maxLat = (centerLat + latDelta).coerceIn(-85.0, 85.0)
        val minLon = (centerLon - lonDelta).coerceIn(-180.0, 180.0)
        val maxLon = (centerLon + lonDelta).coerceIn(-180.0, 180.0)

        val tiles = collectTilesForArea(
            minLat = minLat,
            maxLat = maxLat,
            minLon = minLon,
            maxLon = maxLon,
            centerLat = centerLat,
            centerLon = centerLon,
            maxZ14Downloads = 16,
            allowNetworkWithoutDb = false
        )
        if (tiles.isEmpty()) return@withContext emptyList()

        val trimmedQuery = query?.trim().orEmpty()
        val sourceLabel = resolveSourceLabelForPoint(centerLat, centerLon)
        val collected = ArrayList<PoiResultItem>()

        for ((coord, bytes) in tiles) {
            coroutineContext.ensureActive()
            val features = MvtTileDecoder.decode(bytes, coord.z, coord.x, coord.y)
            for (feature in features) {
                if (!feature.latitude.isFinite() || !feature.longitude.isFinite()) continue
                val distM = GeoUtils.distanceMeters(centerLat, centerLon, feature.latitude, feature.longitude)
                if (!distM.isFinite() || distM > safeRadiusM.toDouble()) continue

                if (category != null) {
                    if (category !in classifyMvtFeature(feature)) continue
                }

                val item = buildPoiResultItem(
                    feature = feature,
                    requestedCategory = category,
                    distanceMeters = distM,
                    detourMeters = null,
                    sourceLabel = sourceLabel
                ) ?: continue

                if (trimmedQuery.isNotEmpty() && !OsmFreeSearchClient.matchesWildcardQuery(item, trimmedQuery)) {
                    continue
                }
                collected.add(item)
            }
        }

        val deduped = OsmFreeSearchClient.mergeAndDeduplicatePois(collected, sortByDetour = false)
        val sorted = if (category == OsmPoiCategory.MOTO_SHOP) {
            deduped.sortedWith(
                compareBy<PoiResultItem> { motoShopPriorityRank(it) }
                    .thenBy { it.distanceMeters ?: Double.MAX_VALUE }
            )
        } else {
            deduped.sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
        }
        sorted.take(limit.coerceAtLeast(1))
    }

    override suspend fun searchAlongRoute(
        category: OsmPoiCategory?,
        query: String?,
        routePolyline: List<RoutePoint>,
        userLat: Double,
        userLon: Double,
        corridorMeters: Int,
        maxAheadKm: Double,
        limit: Int
    ): List<PoiResultItem> = withContext(Dispatchers.IO) {
        if (!userLat.isFinite() || !userLon.isFinite()) return@withContext emptyList()
        if (routePolyline.size < 2) {
            return@withContext searchNearby(category, query, userLat, userLon, corridorMeters.coerceAtLeast(3_000), limit)
        }

        val forwardSlice = PolylineCodec.trimPolylineForwardKm(routePolyline, userLat, userLon, maxAheadKm)
            .ifEmpty { listOf(RoutePoint(userLat, userLon)) }
        val safeCorridor = corridorMeters.coerceIn(250, 10_000).toDouble()
        val padLat = (safeCorridor / 111_000.0).coerceAtLeast(0.015)
        val padLon = (safeCorridor / (111_000.0 * cos(Math.toRadians(userLat)).coerceAtLeast(0.2))).coerceAtLeast(0.015)
        val minLat = (forwardSlice.minOf { it.latitude } - padLat).coerceIn(-85.0, 85.0)
        val maxLat = (forwardSlice.maxOf { it.latitude } + padLat).coerceIn(-85.0, 85.0)
        val minLon = (forwardSlice.minOf { it.longitude } - padLon).coerceIn(-180.0, 180.0)
        val maxLon = (forwardSlice.maxOf { it.longitude } + padLon).coerceIn(-180.0, 180.0)

        val focusPt = forwardSlice[forwardSlice.size / 2]
        val tiles = collectTilesForArea(
            minLat = minLat,
            maxLat = maxLat,
            minLon = minLon,
            maxLon = maxLon,
            centerLat = focusPt.latitude,
            centerLon = focusPt.longitude,
            maxZ14Downloads = 9,
            allowNetworkWithoutDb = false
        )
        if (tiles.isEmpty()) return@withContext emptyList()

        val trimmedQuery = query?.trim().orEmpty()
        val maxDistM = maxAheadKm * 1000.0 + safeCorridor
        val sourceLabel = resolveSourceLabelForPoint(userLat, userLon)
        val collected = ArrayList<PoiResultItem>()

        for ((coord, bytes) in tiles) {
            coroutineContext.ensureActive()
            val features = MvtTileDecoder.decode(bytes, coord.z, coord.x, coord.y)
            for (feature in features) {
                if (!feature.latitude.isFinite() || !feature.longitude.isFinite()) continue
                if (feature.latitude !in minLat..maxLat || feature.longitude !in minLon..maxLon) continue
                val distM = GeoUtils.distanceMeters(userLat, userLon, feature.latitude, feature.longitude)
                if (!distM.isFinite() || distM > maxDistM) continue
                val (crossTrackM, _) = GeoUtils.minDistanceToPolylineMeters(feature.latitude, feature.longitude, forwardSlice)
                if (!crossTrackM.isFinite() || crossTrackM > safeCorridor) continue
                val detourM = crossTrackM * 2.0

                if (category != null) {
                    if (category !in classifyMvtFeature(feature)) continue
                }

                val item = buildPoiResultItem(
                    feature = feature,
                    requestedCategory = category,
                    distanceMeters = distM,
                    detourMeters = detourM,
                    sourceLabel = sourceLabel
                ) ?: continue

                if (trimmedQuery.isNotEmpty() && !OsmFreeSearchClient.matchesWildcardQuery(item, trimmedQuery)) {
                    continue
                }
                collected.add(item)
            }
        }

        OsmFreeSearchClient.mergeAndDeduplicatePois(collected, sortByDetour = true)
            .take(limit.coerceAtLeast(1))
    }

    override suspend fun extractAllLocalMapsInRadius(
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        categories: Set<OsmPoiCategory>
    ): Map<OsmPoiCategory, List<PoiResultItem>> = withContext(Dispatchers.IO) {
        if (!centerLat.isFinite() || !centerLon.isFinite() || categories.isEmpty()) {
            return@withContext emptyMap()
        }
        val safeRadiusM = radiusMeters.coerceIn(1_000, 250_000)
        val latDelta = safeRadiusM / 111_000.0
        val lonDelta = safeRadiusM / (111_000.0 * cos(Math.toRadians(centerLat)).coerceAtLeast(0.2))
        val minLat = (centerLat - latDelta).coerceIn(-85.0, 85.0)
        val maxLat = (centerLat + latDelta).coerceIn(-85.0, 85.0)
        val minLon = (centerLon - lonDelta).coerceIn(-180.0, 180.0)
        val maxLon = (centerLon + lonDelta).coerceIn(-180.0, 180.0)

        val tiles = collectTilesForArea(
            minLat = minLat,
            maxLat = maxLat,
            minLon = minLon,
            maxLon = maxLon,
            centerLat = centerLat,
            centerLon = centerLon,
            maxZ14Downloads = 9,
            allowNetworkWithoutDb = false
        )
        if (tiles.isEmpty()) return@withContext emptyMap()

        val rawByCategory = categories.associateWith { mutableListOf<PoiResultItem>() }
        val seenIdsByCategory = categories.associateWith { HashSet<String>() }
        val sourceLabel = resolveSourceLabelForPoint(centerLat, centerLon)

        for ((coord, bytes) in tiles) {
            coroutineContext.ensureActive()
            val features = MvtTileDecoder.decode(bytes, coord.z, coord.x, coord.y)
            for (feature in features) {
                if (!feature.latitude.isFinite() || !feature.longitude.isFinite()) continue
                val distM = GeoUtils.distanceMeters(centerLat, centerLon, feature.latitude, feature.longitude)
                if (!distM.isFinite() || distM > safeRadiusM.toDouble()) continue
                val matched = classifyMvtFeature(feature)
                for (cat in matched) {
                    if (cat !in categories) continue
                    val item = buildPoiResultItem(
                        feature = feature,
                        requestedCategory = cat,
                        distanceMeters = distM,
                        detourMeters = null,
                        sourceLabel = sourceLabel
                    ) ?: continue
                    if (seenIdsByCategory.getValue(cat).add(item.id)) {
                        rawByCategory.getValue(cat).add(item)
                    }
                }
            }
        }

        rawByCategory
            .mapValues { (_, items) -> OsmFreeSearchClient.mergeAndDeduplicatePois(items, sortByDetour = false) }
            .filterValues { it.isNotEmpty() }
    }

    private fun resolveSourceLabelForPoint(lat: Double, lon: Double): String {
        val matchingPack = offlineMapManager.getAllNativePackManifests().firstOrNull { m ->
            (m.isComplete || m.completedBytes > 0L) &&
                lat in minOf(m.north, m.south)..maxOf(m.north, m.south) &&
                lon in minOf(m.west, m.east)..maxOf(m.west, m.east)
        }
        return if (matchingPack != null) {
            "Vector pack (${matchingPack.name})"
        } else {
            "Offline vector map"
        }
    }

    companion object {
        private const val OPENFREEMAP_TILEJSON_URL = "https://tiles.openfreemap.org/planet"
        private const val USER_AGENT = "KurveCounter-Android/1.0"

        internal fun extractBilingualNames(feature: DecodedMvtFeature): Pair<String, String?> {
            val t = feature.tags
            fun clean(key: String): String? = t[key]?.trim()?.takeIf { it.isNotBlank() }

            val localName = clean("name")
                ?: clean("name:sk")
                ?: clean("name:th")
                ?: clean("name:latin")
                ?: clean("name:en")
                ?: clean("name:int")
                ?: clean("int_name")
                ?: ""

            val englishName = clean("name:en")
                ?: clean("name:int")
                ?: clean("int_name")
                ?: clean("name:latin")

            return localName to englishName
        }

        internal fun buildPoiResultItem(
            feature: DecodedMvtFeature,
            requestedCategory: OsmPoiCategory?,
            distanceMeters: Double?,
            detourMeters: Double?,
            sourceLabel: String
        ): PoiResultItem? {
            val (localName, englishName) = extractBilingualNames(feature)
            val catLabel = resolveCategoryLabel(feature, requestedCategory)
            val fallbackLabel = if (requestedCategory != null) {
                localName.ifBlank { englishName ?: catLabel }
            } else {
                localName.ifBlank { englishName ?: "" }
            }
            if (fallbackLabel.isBlank()) return null

            val bilingual = PoiResultItem.formatBilingualPair(localName, englishName, fallbackLabel)
            if (bilingual.isBlank()) return null

            val eleSuffix = if (feature.layer.equals("mountain_peak", ignoreCase = true)) {
                feature.tags["ele"]?.trim()?.takeIf { it.isNotBlank() }?.let { rawEle ->
                    val rounded = rawEle.toDoubleOrNull()?.roundToInt()
                    when {
                        rounded != null -> "($rounded m)"
                        rawEle.endsWith("m", ignoreCase = true) -> "($rawEle)"
                        else -> "($rawEle m)"
                    }
                }
            } else {
                null
            }

            val displayName = if (eleSuffix != null && !bilingual.contains(eleSuffix, ignoreCase = true)) {
                "$bilingual $eleSuffix"
            } else {
                bilingual
            }

            val t = feature.tags
            val phone = t["phone"]?.trim()?.takeIf { it.isNotBlank() }
                ?: t["contact:phone"]?.trim()?.takeIf { it.isNotBlank() }
            val website = t["website"]?.trim()?.takeIf { it.isNotBlank() }
                ?: t["contact:website"]?.trim()?.takeIf { it.isNotBlank() }
            val rating = OsmFreeSearchClient.parseStarsRating(t["stars"])
            val photoUrl = OsmFreeSearchClient.resolvePhotoUrlFromTags(t["image"], t["wikimedia_commons"])
            val id = "vp_${feature.layer}_${(feature.latitude * 1e5).toLong()}_${(feature.longitude * 1e5).toLong()}_${displayName.hashCode()}"

            return PoiResultItem(
                id = id,
                name = displayName,
                category = catLabel,
                address = sourceLabel,
                latitude = feature.latitude,
                longitude = feature.longitude,
                source = PoiLayerSource.OFFLINE_MAPSFORGE_POI,
                detourDistanceMeters = detourMeters,
                rating = rating,
                localName = localName.ifBlank { fallbackLabel },
                englishName = englishName,
                distanceMeters = distanceMeters,
                detourMeters = detourMeters,
                openingHours = t["opening_hours"]?.trim()?.takeIf { it.isNotBlank() },
                phone = phone,
                website = website,
                cuisine = t["cuisine"]?.trim()?.takeIf { it.isNotBlank() },
                description = t["description"]?.trim()?.takeIf { it.isNotBlank() },
                photoUrl = photoUrl,
                wikipediaTag = t["wikipedia"]?.trim()?.takeIf { it.isNotBlank() }
            )
        }

        private fun resolveCategoryLabel(feature: DecodedMvtFeature, requested: OsmPoiCategory?): String {
            if (requested != null) {
                if (requested == OsmPoiCategory.MOTO_SHOP) {
                    val sub = feature.tags["subclass"]?.lowercase(Locale.US).orEmpty()
                    val cls = feature.tags["class"]?.lowercase(Locale.US).orEmpty()
                    if (sub in MOTO_PRIMARY_VALUES || cls in MOTO_PRIMARY_VALUES) {
                        return sub.ifBlank { cls }.replace('_', ' ')
                            .replaceFirstChar { it.uppercase(Locale.US) }
                    }
                }
                return requested.label(false)
            }
            val sub = feature.tags["subclass"]?.trim().orEmpty()
            val cls = feature.tags["class"]?.trim().orEmpty()
            val raw = sub.ifBlank { cls }.ifBlank { feature.layer }
            return raw.replace('_', ' ').replaceFirstChar { it.uppercase(Locale.US) }
        }

        private fun motoShopPriorityRank(item: PoiResultItem): Int {
            val c = item.category.lowercase(Locale.US)
            val n = item.name.lowercase(Locale.US)
            return when {
                c.contains("motorcycle") || n.contains("moto") || c.contains("car repair") || c.contains("tyre") -> 0
                c.contains("shop") -> 1
                else -> 2
            }
        }

        internal fun latLonToTile(lat: Double, lon: Double, zoom: Int): Pair<Int, Int> {
            val clampedLat = lat.coerceIn(-85.0511, 85.0511)
            val n = (1 shl zoom).toDouble()
            val x = floor(((lon + 180.0) / 360.0) * n).toInt().coerceIn(0, (1 shl zoom) - 1)
            val latRad = Math.toRadians(clampedLat)
            val y = floor((1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n).toInt()
                .coerceIn(0, (1 shl zoom) - 1)
            return x to y
        }
    }
}

/**
 * Merges and deduplicates offline POI results from both Mapsforge `.map` files and
 * MapLibre Vector Packs (`mbgl-offline.db` + cached `.pbf` tiles).
 */
class CompositeOfflinePoiProvider(
    private val mapsforge: MapsforgePoiExtractor,
    private val vectorPack: VectorPackPoiExtractor
) : OfflineMapPoiProvider {

    override suspend fun searchNearby(
        category: OsmPoiCategory?,
        query: String?,
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        limit: Int
    ): List<PoiResultItem> = coroutineScope {
        val mfJob = async {
            try {
                mapsforge.searchNearby(category, query, centerLat, centerLon, radiusMeters, limit)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val vpJob = async {
            try {
                vectorPack.searchNearby(category, query, centerLat, centerLon, radiusMeters, limit)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val combined = mfJob.await() + vpJob.await()
        OsmFreeSearchClient.mergeAndDeduplicatePois(combined, sortByDetour = false)
            .sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
            .take(limit.coerceAtLeast(1))
    }

    override suspend fun searchAlongRoute(
        category: OsmPoiCategory?,
        query: String?,
        routePolyline: List<RoutePoint>,
        userLat: Double,
        userLon: Double,
        corridorMeters: Int,
        maxAheadKm: Double,
        limit: Int
    ): List<PoiResultItem> = coroutineScope {
        val mfJob = async {
            try {
                mapsforge.searchAlongRoute(category, query, routePolyline, userLat, userLon, corridorMeters, maxAheadKm, limit)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val vpJob = async {
            try {
                vectorPack.searchAlongRoute(category, query, routePolyline, userLat, userLon, corridorMeters, maxAheadKm, limit)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val combined = mfJob.await() + vpJob.await()
        OsmFreeSearchClient.mergeAndDeduplicatePois(combined, sortByDetour = true)
            .take(limit.coerceAtLeast(1))
    }

    override suspend fun extractAllLocalMapsInRadius(
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Int,
        categories: Set<OsmPoiCategory>
    ): Map<OsmPoiCategory, List<PoiResultItem>> = coroutineScope {
        if (categories.isEmpty()) return@coroutineScope emptyMap()
        val mfJob = async {
            try {
                mapsforge.extractAllLocalMapsInRadius(centerLat, centerLon, radiusMeters, categories)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyMap()
            }
        }
        val vpJob = async {
            try {
                vectorPack.extractAllLocalMapsInRadius(centerLat, centerLon, radiusMeters, categories)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyMap()
            }
        }
        val mfMap = mfJob.await()
        val vpMap = vpJob.await()
        val out = LinkedHashMap<OsmPoiCategory, List<PoiResultItem>>(categories.size)
        for (cat in categories) {
            val combined = mfMap[cat].orEmpty() + vpMap[cat].orEmpty()
            if (combined.isNotEmpty()) {
                out[cat] = OsmFreeSearchClient.mergeAndDeduplicatePois(combined, sortByDetour = false)
            }
        }
        out
    }
}
