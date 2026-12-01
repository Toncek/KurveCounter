package com.motogeek.telemetry

import com.motogeek.telemetry.domain.poi.OsmFreeSearchClient
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.poi.PoiLayerSource
import com.motogeek.telemetry.domain.poi.PoiResultItem
import java.net.URLDecoder
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WildcardSearchTest {

    private fun poi(
        id: String,
        name: String,
        lat: Double,
        lon: Double,
        address: String = "",
        localName: String = name,
        englishName: String? = null,
        distanceMeters: Double? = null
    ) = PoiResultItem(
        id = id,
        name = name,
        category = "Peak",
        address = address,
        latitude = lat,
        longitude = lon,
        source = PoiLayerSource.OSM_FREE_SEARCH,
        localName = localName,
        englishName = englishName,
        distanceMeters = distanceMeters
    )

    @Test
    fun `matchesWildcardQuery matches prefix suffix mid-word and multi-token`() {
        val doiInthanon = poi("1", "Doi Inthanon", 18.588, 98.486, address = "Chiang Mai, Thailand")
        val doiPhakKut = poi("2", "Doi Phak Kut", 19.35, 98.15, address = "Mae Hong Son")
        val doiPui = poi("3", "Doi Pui", 18.83, 98.89, address = "Chiang Mai")
        val doiSuthepPui = poi("4", "Doi Suthep-Pui", 18.805, 98.921)

        // Mid-word, prefix, suffix
        assertTrue(OsmFreeSearchClient.matchesWildcardQuery(doiInthanon, "Inthan"))
        assertTrue(OsmFreeSearchClient.matchesWildcardQuery(doiInthanon, "inthanon"))
        assertTrue(OsmFreeSearchClient.matchesWildcardQuery(doiPhakKut, "Doi"))
        assertTrue(OsmFreeSearchClient.matchesWildcardQuery(doiPui, "Pui"))

        // Multi-token across name and address (order-independent)
        assertTrue(OsmFreeSearchClient.matchesWildcardQuery(doiSuthepPui, "doi pui"))
        assertTrue(OsmFreeSearchClient.matchesWildcardQuery(doiInthanon, "inthan chiang"))
        assertFalse(OsmFreeSearchClient.matchesWildcardQuery(doiPhakKut, "doi pui"))
        assertFalse(OsmFreeSearchClient.matchesWildcardQuery(doiInthanon, "   "))
    }

    @Test
    fun `buildOverpassWildcardRegexQuery escapes special chars and builds case-insensitive query`() {
        assertEquals("", OsmFreeSearchClient.buildOverpassWildcardRegexQuery("D", 19.298, 97.968))
        assertEquals("", OsmFreeSearchClient.buildOverpassWildcardRegexQuery("  a ", 19.298, 97.968))

        val simple = OsmFreeSearchClient.buildOverpassWildcardRegexQuery("Inthan", 19.298, 97.968)
        assertTrue(simple.startsWith("[out:json][timeout:8];("))
        assertTrue(simple.contains("""nwr["name"~"Inthan",i](around:200000,19.29800,97.96800);"""))
        assertTrue(simple.contains("""nwr["name:en"~"Inthan",i](around:200000,19.29800,97.96800);"""))
        assertTrue(simple.endsWith(");out center tags 25;"))

        val special = OsmFreeSearchClient.buildOverpassWildcardRegexQuery(
            rawQuery = """  Doi.Inthanon+(1)[a]*?^$|\"  """,
            centerLat = 19.298,
            centerLon = 97.968,
            radiusMeters = 150_000,
            limit = 15
        )
        assertFalse(special.contains("""\Q"""))
        assertTrue(special.contains("""Doi\.Inthanon\+\(1\)\[a\]\*\?\^\$\|\\\"""))
        assertTrue(special.contains("(around:150000,19.29800,97.96800)"))
        assertTrue(special.endsWith("out center tags 15;"))
    }

    @Test
    fun `rankAndFilterRegionalWildcardResults prioritizes Northern Thailand Doi peaks and excludes Doi India`() {
        val userLat = 19.298
        val userLon = 97.968 // Mae Hong Son, Northern Thailand

        val doiIndia = poi("india", "Doi", 22.9, 77.6, address = "Madhya Pradesh, India")
        val doiPui = poi("pui", "Doi Pui", 18.831, 98.890, address = "Chiang Mai, Thailand")
        val doiInthanon = poi("inthanon", "Doi Inthanon", 18.588, 98.486, address = "Chiang Mai, Thailand")
        val doiPhakKut = poi("phakkut", "Doi Phak Kut", 19.355, 98.180, address = "Mae Hong Son, Thailand")
        val addressOnlyPoi = poi("addr", "Mountain Cafe", 19.300, 97.970, address = "12 Doi Road, Mae Hong Son")

        val ranked = OsmFreeSearchClient.rankAndFilterRegionalWildcardResults(
            items = listOf(doiIndia, addressOnlyPoi, doiPui, doiInthanon, doiPhakKut),
            rawQuery = "Doi",
            biasLat = userLat,
            biasLon = userLon
        )

        // Doi India (~2,200 km away) must be excluded when >= 2 regional matches exist
        assertFalse(ranked.any { it.id == "india" })
        assertEquals(4, ranked.size)

        // All 3 regional "Doi ..." peaks come before address-only match, ordered by distance
        assertEquals(listOf("phakkut", "inthanon", "pui", "addr"), ranked.map { it.id })
        assertTrue(ranked.all { (it.distanceMeters ?: Double.MAX_VALUE) <= 500_000.0 })
        assertNotNull(ranked[0].distanceMeters)
    }

    @Test
    fun `rankAndFilterRegionalWildcardResults preserves global city when zero regional matches exist`() {
        val userLat = 19.298
        val userLon = 97.968

        val vienna = poi("vienna", "Vienna", 48.2082, 16.3738, address = "Austria")
        val viennaAirport = poi("vie", "Vienna International Airport", 48.1103, 16.5697, address = "Schwechat, Austria")

        val ranked = OsmFreeSearchClient.rankAndFilterRegionalWildcardResults(
            items = listOf(viennaAirport, vienna),
            rawQuery = "Vienna",
            biasLat = userLat,
            biasLon = userLon
        )

        assertEquals(2, ranked.size)
        assertEquals("vienna", ranked[0].id)
        assertEquals("vie", ranked[1].id)
    }

    @Test
    fun `searchPlaces uses 500km bounded Nominatim and Overpass wildcard and skips unbounded Nominatim when regional results exist`() = runBlocking {
        val capturedUrls = Collections.synchronizedList(mutableListOf<String>())
        val capturedOverpassBodies = Collections.synchronizedList(mutableListOf<String>())

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val urlStr = req.url.toString()
                capturedUrls.add(urlStr)
                val bodyJson = when {
                    urlStr.contains("overpass") || urlStr.contains("interpreter") -> {
                        val rawForm = req.body?.let { body ->
                            val buf = okio.Buffer()
                            body.writeTo(buf)
                            URLDecoder.decode(buf.readUtf8(), "UTF-8")
                        }.orEmpty()
                        capturedOverpassBodies.add(rawForm)
                        """
                        {
                          "elements": [
                            {
                              "type": "node",
                              "id": 1001,
                              "lat": 18.588,
                              "lon": 98.486,
                              "tags": { "name": "ดอยอินทนนท์", "name:en": "Doi Inthanon", "natural": "peak" }
                            },
                            {
                              "type": "node",
                              "id": 1002,
                              "lat": 19.355,
                              "lon": 98.180,
                              "tags": { "name": "Doi Phak Kut", "natural": "peak" }
                            }
                          ]
                        }
                        """.trimIndent()
                    }
                    urlStr.contains("photon.komoot.io") -> """{"features":[]}"""
                    urlStr.contains("geocoding-api.open-meteo.com") -> {
                        // Simulate distant "Doi" in India returned by global city search
                        """
                        {
                          "results": [
                            { "id": 999, "name": "Doi", "latitude": 22.9, "longitude": 77.6, "country": "India" }
                          ]
                        }
                        """.trimIndent()
                    }
                    urlStr.contains("nominatim.openstreetmap.org") && urlStr.contains("bounded=1") -> {
                        """
                        [
                          {
                            "place_id": 2001,
                            "lat": "18.831",
                            "lon": "98.890",
                            "display_name": "Doi Pui, Chiang Mai, Thailand",
                            "type": "peak",
                            "namedetails": { "name": "ดอยปุย", "name:en": "Doi Pui" }
                          }
                        ]
                        """.trimIndent()
                    }
                    else -> """[]"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(bodyJson.toResponseBody())
                    .build()
            }
            .build()

        val client = OsmFreeSearchClient(httpClient = mockHttp)
        val result = client.searchPlaces(
            query = "Doi",
            nearLat = 19.298,
            nearLon = 97.968,
            limit = 10,
            radiusMeters = 8_000
        )

        val items = result.getOrThrow()
        assertEquals(3, items.size)
        assertTrue(items.any { it.name.contains("Doi Inthanon") })
        assertTrue(items.any { it.name.contains("Doi Phak Kut") })
        assertTrue(items.any { it.name.contains("Doi Pui") })
        assertFalse("Doi in India must be filtered out", items.any { it.address.contains("India") })

        // Verify bounded Nominatim used ~500 km viewbox (~±4.5°) instead of 8 km
        val boundedNomUrl = capturedUrls.firstOrNull {
            it.contains("nominatim.openstreetmap.org") && it.contains("bounded=1")
        }
        assertNotNull(boundedNomUrl)
        val viewboxParam = boundedNomUrl!!.substringAfter("viewbox=").substringBefore("&").split(",")
        val westLon = viewboxParam[0].toDouble()
        val eastLon = viewboxParam[2].toDouble()
        assertTrue("Expected ~9 deg wide regional viewbox, got ${eastLon - westLon}", (eastLon - westLon) > 7.0)

        // Verify Overpass wildcard regex ran
        assertTrue(capturedOverpassBodies.any { it.contains("""nwr["name"~"Doi",i]""") })

        // Verify unbounded worldwide Nominatim was NOT called
        assertFalse(capturedUrls.any { it.contains("nominatim.openstreetmap.org") && !it.contains("bounded=1") })
    }

    @Test
    fun `searchPlaces returns instant wildcard hits from local cached POIs when offline`() = runBlocking {
        val tempDir = Files.createTempDirectory("wildcard_cache_test").toFile()
        try {
            val client = OsmFreeSearchClient(cacheDir = tempDir).apply {
                isOnlineAllowedProvider = { false }
            }
            client.putCategoryCacheForTest(
                category = OsmPoiCategory.VIEWPOINT,
                centerLat = 18.788,
                centerLon = 98.985,
                radiusMeters = 20_000,
                items = listOf(
                    poi("vp1", "Doi Inthanon Summit Viewpoint", 18.588, 98.486, address = "Chiang Mai"),
                    poi("vp2", "Doi Suthep Viewpoint", 18.805, 98.921, address = "Chiang Mai")
                )
            )

            val res = client.searchPlaces(
                query = "Inthan",
                nearLat = 19.298,
                nearLon = 97.968,
                limit = 10,
                radiusMeters = 8_000
            ).getOrThrow()

            assertEquals(1, res.size)
            assertEquals("vp1", res[0].id)
            assertTrue((res[0].distanceMeters ?: Double.MAX_VALUE) <= 500_000.0)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
