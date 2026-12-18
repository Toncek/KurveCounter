package com.motogeek.telemetry.domain.sync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader

class GarageSyncStreamCodecTest {
    private val json = Json { encodeDefaults = true }

    @Test
    fun roundTripsDocumentWithAllValueTypesDeletedAndTrackedDistance() {
        val v1 = SyncVersion(1000L, "phone-A")
        val v2 = SyncVersion(2000L, "dvr-B")
        val doc = GarageSyncDocument(
            schemaVersion = 1,
            rows = linkedMapOf(
                "motorcycles:bike-1" to SyncRow(
                    table = "motorcycles",
                    id = "bike-1",
                    fields = linkedMapOf(
                        "id" to SyncField(JsonPrimitive("bike-1"), v1),
                        "name" to SyncField(JsonPrimitive("CB650R"), v1),
                        "year" to SyncField(JsonPrimitive(2024L), v1),
                        "zeroLong" to SyncField(JsonPrimitive(0L), v1),
                        "negativeLong" to SyncField(JsonPrimitive(-42L), v1),
                        "accumulatedTrackedKm" to SyncField(JsonPrimitive(1234.5), v2),
                        "zeroDouble" to SyncField(JsonPrimitive(0.0), v1),
                        "flagTrue" to SyncField(JsonPrimitive(true), v1),
                        "flagFalse" to SyncField(JsonPrimitive(false), v2),
                        "notes" to SyncField(JsonNull, v2)
                    ),
                    deleted = null,
                    trackedDistance = TrackedDistance(
                        baseKm = 1000.0,
                        increments = linkedMapOf("phone-A" to 123.5, "dvr-B" to 111.0)
                    )
                ),
                "service_logs:log-1" to SyncRow(
                    table = "service_logs",
                    id = "log-1",
                    fields = linkedMapOf(
                        "logId" to SyncField(JsonPrimitive("log-1"), v1),
                        "motorcycleId" to SyncField(JsonPrimitive("bike-1"), v1),
                        "costEur" to SyncField(JsonPrimitive(89.95), v1)
                    ),
                    deleted = SyncVersion(3000L, "phone-A"),
                    trackedDistance = null
                )
            )
        )

        val encoded = json.encodeToString(doc)
        val decoded = GarageSyncStreamCodec.decodeGarageDocument(StringReader(encoded), includeTrackPoints = true)

        assertEquals(doc, decoded)
        val bikeFields = decoded.rows.getValue("motorcycles:bike-1").fields
        assertEquals(JsonPrimitive(2024L), bikeFields.getValue("year").value)
        assertEquals(JsonPrimitive(0L), bikeFields.getValue("zeroLong").value)
        assertEquals(JsonPrimitive(0.0), bikeFields.getValue("zeroDouble").value)
        assertEquals(JsonPrimitive(true), bikeFields.getValue("flagTrue").value)
        assertEquals(JsonPrimitive(false), bikeFields.getValue("flagFalse").value)
        assertEquals(JsonNull, bikeFields.getValue("notes").value)
    }

    @Test
    fun skipsFiveThousandTrackPointsWhenIncludeTrackPointsIsFalse() {
        val v = SyncVersion(5000L, "phone-A")
        val rows = LinkedHashMap<String, SyncRow>()
        val expectedNonTrackRows = LinkedHashMap<String, SyncRow>()

        val bikeRow = SyncRow(
            table = "motorcycles",
            id = "bike-1",
            fields = mapOf(
                "id" to SyncField(JsonPrimitive("bike-1"), v),
                "name" to SyncField(JsonPrimitive("MT-09"), v)
            )
        )
        val rideRow = SyncRow(
            table = "ride_sessions",
            id = "ride-uuid-1",
            fields = mapOf(
                "motorcycleId" to SyncField(JsonPrimitive("bike-1"), v),
                "distanceKm" to SyncField(JsonPrimitive(42.5), v)
            )
        )
        rows[bikeRow.key] = bikeRow
        rows[rideRow.key] = rideRow
        expectedNonTrackRows[bikeRow.key] = bikeRow
        expectedNonTrackRows[rideRow.key] = rideRow

        for (i in 0 until 5_000) {
            val ptId = "pt-uuid-$i"
            val ptRow = SyncRow(
                table = "telemetry_track_points",
                id = ptId,
                fields = mapOf(
                    "rideId" to SyncField(JsonPrimitive("ride-uuid-1"), v),
                    "timestampMs" to SyncField(JsonPrimitive(1_700_000_000_000L + i * 100L), v),
                    "latitude" to SyncField(JsonPrimitive(48.1 + i * 0.0001), v),
                    "longitude" to SyncField(JsonPrimitive(17.1 + i * 0.0001), v),
                    "speedKmh" to SyncField(JsonPrimitive(85.5), v)
                )
            )
            rows[ptRow.key] = ptRow
        }

        val cornerRow = SyncRow(
            table = "corner_events",
            id = "corner-uuid-1",
            fields = mapOf(
                "rideId" to SyncField(JsonPrimitive("ride-uuid-1"), v),
                "maxLeanAngleDeg" to SyncField(JsonPrimitive(38.2), v)
            )
        )
        rows[cornerRow.key] = cornerRow
        expectedNonTrackRows[cornerRow.key] = cornerRow

        val encoded = json.encodeToString(GarageSyncDocument(schemaVersion = 1, rows = rows))

        val decodedFiltered = GarageSyncStreamCodec.decodeGarageDocument(
            StringReader(encoded),
            includeTrackPoints = false
        )
        assertEquals(3, decodedFiltered.rows.size)
        assertFalse(decodedFiltered.rows.keys.any { it.startsWith("telemetry_track_points:") })
        assertEquals(GarageSyncDocument(schemaVersion = 1, rows = expectedNonTrackRows), decodedFiltered)

        val decodedAll = GarageSyncStreamCodec.decodeGarageDocument(
            StringReader(encoded),
            includeTrackPoints = true
        )
        assertEquals(5_003, decodedAll.rows.size)
    }

    @Test
    fun cloudSyncStateCodecStreamsMultiChunkStateAndExcludesTrackPoints() {
        val account = "rider@example.com"
        val v = SyncVersion(9000L, "dvr-1")
        val rows = LinkedHashMap<String, SyncRow>()
        rows["motorcycles:bike-1"] = SyncRow(
            table = "motorcycles",
            id = "bike-1",
            fields = mapOf(
                "id" to SyncField(JsonPrimitive("bike-1"), v),
                "notes" to SyncField(JsonPrimitive("A".repeat(2_000)), v)
            )
        )
        rows["ride_sessions:ride-1"] = SyncRow(
            table = "ride_sessions",
            id = "ride-1",
            fields = mapOf("motorcycleId" to SyncField(JsonPrimitive("bike-1"), v))
        )
        val trackNumericIds = LinkedHashMap<String, String>()
        for (i in 0 until 250) {
            val id = "pt-$i"
            rows["telemetry_track_points:$id"] = SyncRow(
                table = "telemetry_track_points",
                id = id,
                fields = mapOf(
                    "rideId" to SyncField(JsonPrimitive("ride-1"), v),
                    "speedKmh" to SyncField(JsonPrimitive(100.0 + i), v)
                )
            )
            trackNumericIds[(i + 1).toString()] = id
        }
        val state = LocalSyncState(
            document = GarageSyncDocument(schemaVersion = 1, rows = rows),
            numericIds = linkedMapOf(
                "ride_sessions" to mapOf("1" to "ride-1"),
                "telemetry_track_points" to trackNumericIds,
                "corner_events" to mapOf("7" to "corner-1")
            )
        )

        val encodedRows = CloudSyncStateCodec.encodeRows(account, state, json, maxChunkChars = 2_048)
        assertTrue(encodedRows.size > 5)
        assertTrue(encodedRows.first().second.startsWith(CHUNK_MANIFEST_PREFIX))
        val tableMap = encodedRows.toMap()

        val decodedFull = CloudSyncStateCodec.decodeState(account, json, includeTrackPoints = true) { key ->
            tableMap[key]
        }
        assertEquals(state, decodedFull)

        val decodedFiltered = CloudSyncStateCodec.decodeState(account, json, includeTrackPoints = false) { key ->
            tableMap[key]
        }
        assertEquals(setOf("motorcycles:bike-1", "ride_sessions:ride-1"), decodedFiltered.document.rows.keys)
        assertEquals(
            mapOf(
                "ride_sessions" to mapOf("1" to "ride-1"),
                "corner_events" to mapOf("7" to "corner-1")
            ),
            decodedFiltered.numericIds
        )
        assertFalse("telemetry_track_points" in decodedFiltered.numericIds)
    }

    @Test
    fun chunkedReaderHandlesEmptyAndSingleCharChunksAcrossTokenBoundaries() {
        val v = SyncVersion(123L, "A")
        val state = LocalSyncState(
            document = GarageSyncDocument(
                schemaVersion = 1,
                rows = linkedMapOf(
                    "motorcycles:bike-1" to SyncRow(
                        table = "motorcycles",
                        id = "bike-1",
                        fields = mapOf("name" to SyncField(JsonPrimitive("R1"), v))
                    ),
                    "telemetry_track_points:pt-1" to SyncRow(
                        table = "telemetry_track_points",
                        id = "pt-1",
                        fields = mapOf("speedKmh" to SyncField(JsonPrimitive(120.5), v))
                    )
                )
            ),
            numericIds = linkedMapOf(
                "telemetry_track_points" to mapOf("1" to "pt-1"),
                "ride_sessions" to mapOf("2" to "ride-2")
            )
        )
        val raw = json.encodeToString(state)
        val chunks = buildList {
            add("")
            raw.forEach { ch ->
                add(ch.toString())
                add("")
            }
        }
        val decoded = GarageSyncStreamCodec.decodeChunkedLocalSyncState(
            count = chunks.size,
            readChunk = { chunks[it] },
            includeTrackPoints = false
        )
        assertEquals(setOf("motorcycles:bike-1"), decoded.document.rows.keys)
        assertEquals(mapOf("ride_sessions" to mapOf("2" to "ride-2")), decoded.numericIds)
    }
}
