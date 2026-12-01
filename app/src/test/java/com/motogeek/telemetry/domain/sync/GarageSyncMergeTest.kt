package com.motogeek.telemetry.domain.sync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class GarageSyncMergeTest {
    private fun bike(name: String = "Original", notes: String = "", km: Double = 100.0, offset: Double = 0.0) =
        LocalSyncRow("motorcycles", "bike", mapOf("name" to JsonPrimitive(name), "notes" to JsonPrimitive(notes),
            "accumulatedTrackedKm" to JsonPrimitive(km), "manualAdjustmentOffsetKm" to JsonPrimitive(offset)))
    private fun capture(base: GarageSyncDocument, row: LocalSyncRow, node: String, remote: GarageSyncDocument = base) =
        GarageSyncMerge.capture(base, listOf(row), remote, node, 1000)
    private fun field(doc: GarageSyncDocument, name: String) = doc.rows.getValue("motorcycles:bike").fields.getValue(name).value
    private fun initial() = capture(GarageSyncDocument(), bike(), "A")

    @Test fun independentOfflineEditsAreBothRetained() {
        val base = initial()
        val a = capture(base, bike(name = "New name"), "A")
        val b = capture(base, bike(notes = "New notes"), "B")
        val merged = GarageSyncMerge.merge(a, b)
        assertEquals(JsonPrimitive("New name"), field(merged, "name"))
        assertEquals(JsonPrimitive("New notes"), field(merged, "notes"))
    }

    @Test fun concurrentSameFieldConflictConvergesInEitherOrder() {
        val base = initial()
        val a = capture(base, bike(name = "A"), "A")
        val b = capture(base, bike(name = "B"), "B")
        assertEquals(GarageSyncMerge.merge(a, b), GarageSyncMerge.merge(b, a))
        assertEquals(JsonPrimitive("B"), field(GarageSyncMerge.merge(a, b), "name"))
    }

    @Test fun repeatedAndStaleReplicasAreIdempotent() {
        val base = initial()
        val changed = capture(base, bike(name = "Edited"), "A")
        assertEquals(changed, GarageSyncMerge.merge(changed, changed))
        assertEquals(changed, GarageSyncMerge.merge(changed, base))
        assertEquals(changed, capture(changed, bike(name = "Edited"), "A", base))
    }

    @Test fun deletionWinsAgainstOfflineEditsAndOldReplicas() {
        val base = initial()
        val deleted = GarageSyncMerge.capture(base, emptyList(), base, "A", 2000)
        val edited = capture(base, bike(name = "Offline edit"), "B", deleted)
        assertNotNull(edited.rows.getValue("motorcycles:bike").deleted)
        assertEquals(edited, GarageSyncMerge.merge(edited, base))
    }

    @Test fun emptyCloudDoesNotDeleteLocalRows() {
        val base = initial()
        assertEquals(base, capture(base, bike(), "A", GarageSyncDocument()))
    }

    @Test fun cloudWinsExistingIdentityOnFirstLink() {
        val cloud = capture(initial(), bike(name = "Cloud"), "A")
        val linked = capture(GarageSyncDocument(), bike(name = "Old restored copy"), "B", cloud)
        assertEquals(JsonPrimitive("Cloud"), field(linked, "name"))
    }

    @Test fun offlineRideDistanceFromBothDevicesIsAddedExactlyOnce() {
        val base = initial()
        val a = capture(base, bike(km = 110.0), "A")
        val b = capture(base, bike(km = 120.0), "B")
        val merged = GarageSyncMerge.merge(a, b)
        assertEquals(130.0, field(merged, "accumulatedTrackedKm").jsonPrimitive.double, 0.0001)
        assertEquals(merged, GarageSyncMerge.merge(merged, a))
        assertEquals(merged, capture(merged, bike(km = 130.0), "B"))
    }

    @Test fun telemetryCannotDecreaseButExplicitCorrectionCan() {
        val base = initial()
        val result = capture(base, bike(km = 90.0, offset = -50.0), "A")
        assertEquals(100.0, field(result, "accumulatedTrackedKm").jsonPrimitive.double, 0.0)
        assertEquals(-50.0, field(result, "manualAdjustmentOffsetKm").jsonPrimitive.double, 0.0)
    }

    @Test fun mergedStateRoundTripsIncludingTombstonesAndDistance() {
        val base = initial()
        val deleted = GarageSyncMerge.capture(base, emptyList(), base, "A", 3000)
        assertEquals(deleted, Json.decodeFromString<GarageSyncDocument>(Json.encodeToString(deleted)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun newerSchemaFailsBeforeMerge() {
        GarageSyncMerge.merge(initial(), GarageSyncDocument(schemaVersion = 2))
    }

    @Test fun mergeIsAssociativeAcrossThreeOfflineDevices() {
        val base = initial()
        val a = capture(base, bike(name = "A", km = 110.0), "A")
        val b = capture(base, bike(notes = "B", km = 120.0), "B")
        val c = capture(base, bike(offset = 20.0, km = 130.0), "C")
        assertEquals(GarageSyncMerge.merge(GarageSyncMerge.merge(a, b), c),
            GarageSyncMerge.merge(a, GarageSyncMerge.merge(b, c)))
    }

    @Test fun offlineTrackedKmDeltaIsPreservedOnFirstLinkWhenExceedingCloud() {
        val cloud = capture(initial(), bike(name = "Cloud", km = 100.0), "A")
        val linked = capture(GarageSyncDocument(), bike(name = "Local", km = 135.0), "B", cloud)
        assertEquals(JsonPrimitive("Cloud"), field(linked, "name"))
        assertEquals(135.0, field(linked, "accumulatedTrackedKm").jsonPrimitive.double, 0.0001)
        assertEquals(135.0, linked.rows.getValue("motorcycles:bike").trackedDistance!!.totalKm, 0.0001)
    }

    @Test fun olderRestoredCopyDoesNotRollBackCloudTrackedKmOnFirstLink() {
        val cloud = capture(initial(), bike(name = "Cloud", km = 150.0), "A")
        val linked = capture(GarageSyncDocument(), bike(name = "Old", km = 80.0), "B", cloud)
        assertEquals(150.0, field(linked, "accumulatedTrackedKm").jsonPrimitive.double, 0.0001)
        assertEquals(150.0, linked.rows.getValue("motorcycles:bike").trackedDistance!!.totalKm, 0.0001)
    }

    @Test fun crossVersionExtraColumnsAreIgnoredLocallyWhilePreservingSyncDocument() {
        val table = garageSyncTables.first { it.name == "motorcycles" }
        val localCols = mapOf(
            "id" to SyncColumnMeta("id", "TEXT", notNull = true),
            "name" to SyncColumnMeta("name", "TEXT", notNull = true),
            "isActive" to SyncColumnMeta("isActive", "INTEGER", notNull = true)
        )
        val expected = GarageSyncSchemaProjection.expectedColumns(table, localCols)
        val v = SyncVersion(1000L, "newer-device")
        val row = SyncRow(
            table = "motorcycles",
            id = "bike-1",
            fields = mapOf(
                "id" to SyncField(JsonPrimitive("bike-1"), v),
                "name" to SyncField(JsonPrimitive("MT-09"), v),
                "futureFeatureFlag" to SyncField(JsonPrimitive("v5-only"), v)
            )
        )
        GarageSyncSchemaProjection.validateRow(
            table = table,
            key = row.key,
            row = row,
            expected = expected,
            allowUnknownColumns = true
        ) { t, vals ->
            vals.getValue(t.keys.single()).jsonPrimitive.content
        }
        val projected = GarageSyncSchemaProjection.projectForLocal(table, row.values(), expected, fillMissing = true)
        assertEquals(setOf("id", "name"), projected.keys)
        assertFalse("futureFeatureFlag" in projected)
        assertTrue("futureFeatureFlag" in row.fields)
    }

    @Test(expected = IllegalArgumentException::class)
    fun sameSchemaVersionRejectsUnexpectedColumns() {
        val table = garageSyncTables.first { it.name == "motorcycles" }
        val localCols = mapOf(
            "id" to SyncColumnMeta("id", "TEXT", notNull = true),
            "name" to SyncColumnMeta("name", "TEXT", notNull = true),
            "isActive" to SyncColumnMeta("isActive", "INTEGER", notNull = true)
        )
        val expected = GarageSyncSchemaProjection.expectedColumns(table, localCols)
        val v = SyncVersion(1000L, "corrupt-device")
        val row = SyncRow(
            table = "motorcycles",
            id = "bike-1",
            fields = mapOf(
                "id" to SyncField(JsonPrimitive("bike-1"), v),
                "name" to SyncField(JsonPrimitive("MT-09"), v),
                "unexpectedColumn" to SyncField(JsonPrimitive("bad"), v)
            )
        )
        GarageSyncSchemaProjection.validateRow(table, row.key, row, expected) { t, vals ->
            vals.getValue(t.keys.single()).jsonPrimitive.content
        }
    }

    @Test fun crossVersionMissingColumnsAreFilledWithSafeDefaultsLocally() {
        val table = garageSyncTables.first { it.name == "motorcycles" }
        val localCols = mapOf(
            "id" to SyncColumnMeta("id", "TEXT", notNull = true),
            "name" to SyncColumnMeta("name", "TEXT", notNull = true),
            "vehicleProfileType" to SyncColumnMeta("vehicleProfileType", "TEXT", notNull = true),
            "tankCapacityLiters" to SyncColumnMeta("tankCapacityLiters", "REAL", notNull = false),
            "buyingPrice" to SyncColumnMeta("buyingPrice", "REAL", notNull = true),
            "isActive" to SyncColumnMeta("isActive", "INTEGER", notNull = true)
        )
        val expected = GarageSyncSchemaProjection.expectedColumns(table, localCols)
        val v = SyncVersion(1000L, "older-device")
        val row = SyncRow(
            table = "motorcycles",
            id = "bike-1",
            fields = mapOf(
                "id" to SyncField(JsonPrimitive("bike-1"), v),
                "name" to SyncField(JsonPrimitive("MT-07"), v)
            )
        )
        GarageSyncSchemaProjection.validateRow(table, row.key, row, expected) { t, vals ->
            vals.getValue(t.keys.single()).jsonPrimitive.content
        }
        val forInsert = GarageSyncSchemaProjection.projectForLocal(table, row.values(), expected, fillMissing = true)
        assertEquals(JsonPrimitive("MOTO_ROAD"), forInsert["vehicleProfileType"])
        assertEquals(JsonNull, forInsert["tankCapacityLiters"])
        assertEquals(JsonPrimitive(0.0), forInsert["buyingPrice"])

        val forUpdate = GarageSyncSchemaProjection.projectForLocal(table, row.values(), expected, fillMissing = false)
        assertEquals(setOf("id", "name"), forUpdate.keys)
    }

    @Test(expected = IllegalArgumentException::class)
    fun validationStillRequiresMandatoryParentReferenceOnLiveChildRow() {
        val table = garageSyncTables.first { it.name == "service_logs" }
        val localCols = mapOf(
            "logId" to SyncColumnMeta("logId", "TEXT", notNull = true),
            "motorcycleId" to SyncColumnMeta("motorcycleId", "TEXT", notNull = true)
        )
        val expected = GarageSyncSchemaProjection.expectedColumns(table, localCols)
        val v = SyncVersion(1000L, "A")
        val row = SyncRow(
            table = "service_logs",
            id = "log-1",
            fields = mapOf("logId" to SyncField(JsonPrimitive("log-1"), v))
        )
        GarageSyncSchemaProjection.validateRow(table, row.key, row, expected) { t, vals ->
            vals.getValue(t.keys.single()).jsonPrimitive.content
        }
    }

    @Test fun chunkedSyncStateRoundTripsLargePayloadWithinChunkSizeLimit() {
        val json = Json { encodeDefaults = true }
        val account = "rider_test@example.com"
        val bigNotes = "X".repeat(10_000)
        val v = SyncVersion(2000L, "A")
        val rows = (0 until 220).associate { i ->
            val id = "bike-$i"
            "motorcycles:$id" to SyncRow(
                table = "motorcycles",
                id = id,
                fields = mapOf(
                    "id" to SyncField(JsonPrimitive(id), v),
                    "notes" to SyncField(JsonPrimitive(bigNotes), v)
                )
            )
        }
        val state = LocalSyncState(
            document = GarageSyncDocument(rows = rows),
            numericIds = mapOf("ride_sessions" to mapOf("1" to "global-ride-1"))
        )
        val encodedRows = CloudSyncStateCodec.encodeRows(account, state, json)
        assertTrue(encodedRows.size > 2)
        val manifest = encodedRows.first()
        assertEquals(account, manifest.first)
        assertTrue(manifest.second.startsWith(CHUNK_MANIFEST_PREFIX))
        val chunkCount = manifest.second.removePrefix(CHUNK_MANIFEST_PREFIX).toInt()
        assertEquals(chunkCount + 1, encodedRows.size)
        encodedRows.drop(1).forEachIndexed { index, (key, chunk) ->
            assertEquals(CloudSyncStateCodec.chunkKey(account, index), key)
            assertTrue(chunk.length <= MAX_SYNC_STATE_CHUNK_CHARS)
        }
        val tableMap = encodedRows.toMap()
        val decoded = CloudSyncStateCodec.decodeState(account, json) { key -> tableMap[key] }
        assertEquals(state, decoded)
    }

    @Test fun legacySingleRowSyncStateRemainsBackwardCompatible() {
        val json = Json { encodeDefaults = true }
        val account = "legacy@example.com"
        val state = LocalSyncState(document = initial())
        val encodedRows = CloudSyncStateCodec.encodeRows(account, state, json)
        assertEquals(1, encodedRows.size)
        assertFalse(encodedRows.single().second.startsWith(CHUNK_MANIFEST_PREFIX))
        val tableMap = encodedRows.toMap()
        assertEquals(state, CloudSyncStateCodec.decodeState(account, json) { key -> tableMap[key] })
        assertEquals(LocalSyncState(), CloudSyncStateCodec.decodeState("missing@example.com", json) { key -> tableMap[key] })
    }
}
