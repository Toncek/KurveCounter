package com.motogeek.telemetry.domain.sync

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.motogeek.telemetry.data.local.MotoGeekDatabase
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.StringReader
import java.util.UUID

internal const val MAX_SYNC_STATE_CHUNK_CHARS = 450_000
internal const val CHUNK_MANIFEST_PREFIX = "__CHUNKED__:"
internal const val CURRENT_SYNC_SCHEMA_VERSION = 1

internal data class SyncTable(val name: String, val keys: List<String>, val numeric: Boolean = false)

internal data class SyncColumnMeta(
    val name: String,
    val type: String,
    val notNull: Boolean,
    val defaultValue: String? = null
)

internal object CloudSyncStateCodec {
    fun chunkKey(account: String, index: Int): String = "$account::chunk::$index"

    fun encodeRows(
        account: String,
        state: LocalSyncState,
        json: Json,
        maxChunkChars: Int = MAX_SYNC_STATE_CHUNK_CHARS
    ): List<Pair<String, String>> {
        val encoded = json.encodeToString(state)
        if (encoded.length <= maxChunkChars) {
            return listOf(account to encoded)
        }
        val chunks = encoded.chunked(maxChunkChars)
        return buildList(chunks.size + 1) {
            add(account to "$CHUNK_MANIFEST_PREFIX${chunks.size}")
            chunks.forEachIndexed { index, chunk ->
                add(chunkKey(account, index) to chunk)
            }
        }
    }

    fun decodeState(
        account: String,
        @Suppress("UNUSED_PARAMETER") json: Json,
        includeTrackPoints: Boolean = true,
        readRow: (String) -> String?
    ): LocalSyncState {
        val manifestOrLegacy = readRow(account) ?: return LocalSyncState()
        if (!manifestOrLegacy.startsWith(CHUNK_MANIFEST_PREFIX)) {
            return GarageSyncStreamCodec.decodeLocalSyncState(
                reader = StringReader(manifestOrLegacy),
                includeTrackPoints = includeTrackPoints
            )
        }
        val count = manifestOrLegacy.removePrefix(CHUNK_MANIFEST_PREFIX).toIntOrNull()
        require(count != null && count > 0) { "Corrupt sync state chunk manifest" }
        return GarageSyncStreamCodec.decodeChunkedLocalSyncState(
            count = count,
            readChunk = { index ->
                readRow(chunkKey(account, index))
                    ?: error("Missing sync state chunk $index of $count")
            },
            includeTrackPoints = includeTrackPoints
        )
    }
}

internal object GarageSyncSchemaProjection {
    private val knownDefaults: Map<Pair<String, String>, JsonElement> = mapOf(
        ("motorcycles" to "name") to JsonPrimitive(""),
        ("motorcycles" to "type") to JsonPrimitive("MotorCycle"),
        ("motorcycles" to "startDateIso") to JsonPrimitive("01/01/2025"),
        ("motorcycles" to "buyingPrice") to JsonPrimitive(0.0),
        ("motorcycles" to "currencySymbol") to JsonPrimitive("€"),
        ("motorcycles" to "vehicleProfileType") to JsonPrimitive("MOTO_ROAD"),
        ("motorcycles" to "technicalSpecsJson") to JsonPrimitive("{}"),
        ("maintenance_tasks" to "oemPartNumbersJson") to JsonPrimitive("[]"),
        ("maintenance_tasks" to "notes") to JsonPrimitive(""),
        ("service_logs" to "taskId") to JsonPrimitive("GENERAL_SERVICE"),
        ("service_logs" to "serviceTitle") to JsonPrimitive("Periodic Maintenance"),
        ("service_logs" to "locationOrShop") to JsonPrimitive("Home Garage"),
        ("service_logs" to "performedBy") to JsonPrimitive("Self"),
        ("service_logs" to "notes") to JsonPrimitive(""),
        ("service_logs" to "checklistItemsJson") to JsonPrimitive("[]"),
        ("service_logs" to "limitKm") to JsonPrimitive(5000.0),
        ("service_logs" to "costEur") to JsonPrimitive(0.0),
        ("fuel_logs" to "notes") to JsonPrimitive(""),
        ("fuel_logs" to "isFullTank") to JsonPrimitive(0L),
        ("reminders" to "isCompleted") to JsonPrimitive(0L),
        ("planned_routes" to "targetVehicleProfile") to JsonPrimitive("MOTO_ROAD"),
        ("planned_routes" to "routingProfile") to JsonPrimitive("MOTO_TWISTY"),
        ("planned_routes" to "waypointsJson") to JsonPrimitive("[]"),
        ("planned_routes" to "shapingPointsJson") to JsonPrimitive("[]"),
        ("planned_routes" to "legsJson") to JsonPrimitive("[]"),
        ("saved_waypoints" to "category") to JsonPrimitive("WAYPOINT")
    )

    fun expectedColumns(table: SyncTable, columns: Map<String, SyncColumnMeta>): Map<String, SyncColumnMeta> =
        columns.filterKeys {
            !(table.numeric && it == table.keys.single()) && !(table.name == "motorcycles" && it == "isActive")
        }

    fun parentColumn(tableName: String): String? = when (tableName) {
        "corner_events", "telemetry_track_points" -> "rideId"
        "motorcycles", "planned_routes", "saved_waypoints" -> null
        else -> "motorcycleId"
    }

    fun validateRow(
        table: SyncTable,
        key: String,
        row: SyncRow,
        expected: Map<String, SyncColumnMeta>,
        allowUnknownColumns: Boolean = false,
        identityFn: (SyncTable, Map<String, JsonElement>) -> String
    ) {
        require(key == row.key && row.id.isNotBlank()) { "Invalid sync identity" }
        row.trackedDistance?.let { distance ->
            require(
                row.table == "motorcycles" &&
                    distance.baseKm.isFinite() && distance.baseKm >= 0 &&
                    distance.increments.values.all { it.isFinite() && it >= 0 } &&
                    distance.totalKm.isFinite()
            ) {
                "Invalid tracked distance"
            }
        }
        if (!table.numeric) {
            require(table.keys.all { pk ->
                pk in expected && row.fields[pk]?.value?.let { it != JsonNull && it is JsonPrimitive } == true
            }) {
                "Missing required sync primary key"
            }
        }
        if (row.deleted == null) {
            parentColumn(table.name)?.let { parentCol ->
                require(
                    parentCol in expected &&
                        row.fields[parentCol]?.value?.let { it != JsonNull && it is JsonPrimitive } == true
                ) {
                    "Missing required sync parent reference"
                }
            }
        }
        row.fields.forEach { (name, field) ->
            require(field.value is JsonPrimitive) { "Invalid sync value" }
            require(field.version.clock >= 0 && field.version.clock < Long.MAX_VALUE - 1) { "Invalid sync version" }
            val col = expected[name]
            if (col == null) {
                require(allowUnknownColumns) { "Unexpected sync column: $name" }
            } else {
                require(!col.notNull || field.value != JsonNull) { "Missing required sync value" }
            }
        }
        if (!table.numeric) require(identityFn(table, row.values()) == row.id) { "Sync primary key mismatch" }
    }

    fun projectForLocal(
        table: SyncTable,
        values: Map<String, JsonElement>,
        expected: Map<String, SyncColumnMeta>,
        fillMissing: Boolean
    ): MutableMap<String, JsonElement> {
        val projected = LinkedHashMap<String, JsonElement>(expected.size)
        values.forEach { (name, value) ->
            if (name in expected) projected[name] = value
        }
        if (fillMissing) {
            expected.forEach { (name, col) ->
                if (name !in projected) {
                    projected[name] = defaultValueFor(table.name, col)
                }
            }
        }
        return projected
    }

    fun defaultValueFor(tableName: String, col: SyncColumnMeta): JsonElement {
        knownDefaults[tableName to col.name]?.let { return it }
        col.defaultValue?.trim()?.let { raw ->
            parseSqliteDefault(raw, col.notNull)?.let { return it }
        }
        if (!col.notNull) return JsonNull
        val upperType = col.type.uppercase()
        return when {
            "INT" in upperType -> JsonPrimitive(0L)
            "REAL" in upperType || "FLOA" in upperType || "DOUB" in upperType -> JsonPrimitive(0.0)
            else -> JsonPrimitive("")
        }
    }

    private fun parseSqliteDefault(raw: String, notNull: Boolean): JsonElement? {
        if (raw.equals("NULL", ignoreCase = true)) {
            return if (notNull) null else JsonNull
        }
        if (raw.length >= 2 && raw.startsWith("'") && raw.endsWith("'")) {
            return JsonPrimitive(raw.substring(1, raw.length - 1).replace("''", "'"))
        }
        raw.toLongOrNull()?.let { return JsonPrimitive(it) }
        raw.toDoubleOrNull()?.let { return JsonPrimitive(it) }
        return null
    }
}

internal val garageSyncTables = listOf(
    SyncTable("motorcycles", listOf("id")),
    SyncTable("maintenance_tasks", listOf("taskId", "motorcycleId")),
    SyncTable("service_logs", listOf("logId")),
    SyncTable("fuel_logs", listOf("fuelId"), true),
    SyncTable("part_logs", listOf("partId"), true),
    SyncTable("reminders", listOf("reminderId"), true),
    SyncTable("ride_sessions", listOf("rideId"), true),
    SyncTable("corner_events", listOf("cornerId"), true),
    SyncTable("telemetry_track_points", listOf("pointId"), true),
    SyncTable("app_logs", listOf("logId")),
    SyncTable("planned_routes", listOf("routeId")),
    SyncTable("saved_waypoints", listOf("waypointId"))
)

/** Sync uses an explicit table allowlist, bound SQL values, and one Room transaction.
 * UPDATE (never INSERT OR REPLACE) preserves local foreign keys and ongoing ride IDs.
 */
class GarageSyncStore(
    private val database: MotoGeekDatabase,
    private val includeTrackPoints: Boolean = true
) {
    private val json = Json { encodeDefaults = true }
    private val activeTables = if (includeTrackPoints) {
        garageSyncTables
    } else {
        garageSyncTables.filterNot { it.name == "telemetry_track_points" }
    }

    suspend fun mergeAndApply(
        account: String,
        device: String,
        remote: GarageSyncDocument,
        verifySession: () -> Unit = {}
    ): GarageSyncDocument =
        database.withTransaction {
            verifySession()
            val filteredRemote = if (includeTrackPoints) {
                remote
            } else {
                GarageSyncDocument(
                    schemaVersion = remote.schemaVersion,
                    rows = remote.rows.filterNot { it.value.table == "telemetry_track_points" }
                )
            }
            val db = database.openHelper.writableDatabase
            val baseline = readSyncState(db, account)
            val ids = mutableMapOf<String, MutableMap<String, String>>()
            val local = mutableListOf<LocalSyncRow>()
            val rawByKey = mutableMapOf<String, Map<String, JsonElement>>()
            activeTables.forEach { table ->
                val used = mutableSetOf<String>()
                val mapping = mutableMapOf<String, String>()
                ids[table.name] = mapping
                readTable(db, table).forEach { raw ->
                    val values = raw.toMutableMap()
                    if (table.name == "motorcycles") values.remove("isActive") // selection is per device
                    if (table.numeric) values.remove(table.keys.single())
                    if ("rideId" in values) {
                        val ride = ids.getValue("ride_sessions")[values.getValue("rideId").jsonPrimitive.content]
                            ?: error("Ride reference missing from local garage")
                        values["rideId"] = JsonPrimitive(ride)
                    }
                    val id = if (table.numeric) {
                        val localId = raw.getValue(table.keys.single()).jsonPrimitive.content
                        val existing = baseline.numericIds[table.name]?.get(localId)
                        // Adopt identical previously imported rows on first link, one-to-one. Numeric
                        // key collisions between different devices never overwrite unrelated records.
                        val match = if (existing == null) filteredRemote.rows.values.firstOrNull {
                            it.table == table.name && it.deleted == null && it.id !in used && it.values() == values
                        }?.id else null
                        (existing ?: match ?: UUID.randomUUID().toString()).also { mapping[localId] = it }
                    } else identity(table, raw)
                    used += id
                    val row = LocalSyncRow(table.name, id, values)
                    local += row
                    rawByKey[row.key] = raw
                }
            }
            val merged = GarageSyncMerge.capture(baseline.document, local, filteredRemote, device, System.currentTimeMillis())
            val schemaColumns = readSchemaColumns(db)
            validate(schemaColumns, merged)
            val live = merged.rows.filterValues { isLive(it, merged) }
            verifySession()

            // Remove children first. Parent deletions propagate even when another device was offline.
            activeTables.asReversed().forEach { table ->
                local.filter { it.table == table.name && it.key !in live }.forEach { row ->
                    val raw = rawByKey.getValue(row.key)
                    db.delete(table.name, where(table), arguments(table, raw))
                    if (table.numeric) ids.getValue(table.name).remove(raw.getValue(table.keys.single()).jsonPrimitive.content)
                }
            }
            activeTables.forEach { table ->
                val expected = GarageSyncSchemaProjection.expectedColumns(table, schemaColumns.getValue(table.name))
                live.values.filter { it.table == table.name }.sortedBy { it.id }.forEach { row ->
                    val previous = rawByKey[row.key]
                    val values = GarageSyncSchemaProjection.projectForLocal(
                        table = table,
                        values = row.values(),
                        expected = expected,
                        fillMissing = previous == null
                    )
                    if ("rideId" in values) {
                        val globalRide = values.getValue("rideId").jsonPrimitive.content
                        val localRide = ids.getValue("ride_sessions").entries.firstOrNull { it.value == globalRide }?.key
                            ?: error("Synced ride reference is missing")
                        values["rideId"] = JsonPrimitive(localRide.toLong())
                    }
                    if (previous == null) {
                        if (table.name == "motorcycles") values["isActive"] = JsonPrimitive(0)
                        val inserted = db.insert(table.name, SQLiteDatabase.CONFLICT_ABORT, contentValues(values))
                        if (table.numeric) ids.getValue(table.name)[inserted.toString()] = row.id
                    } else {
                        val changes = values.filter { (key, value) -> previous[key] != value }
                        if (changes.isNotEmpty()) db.update(table.name, SQLiteDatabase.CONFLICT_ABORT,
                            contentValues(changes), where(table), arguments(table, previous))
                    }
                }
            }
            // Keep the current selection; if its bike was deleted, select one of the remaining bikes.
            db.execSQL("UPDATE motorcycles SET isActive = 1 WHERE id = (SELECT id FROM motorcycles ORDER BY id LIMIT 1) AND NOT EXISTS (SELECT 1 FROM motorcycles WHERE isActive = 1)")
            writeSyncState(db, account, LocalSyncState(merged, ids))
            verifySession()
            merged
        }

    private fun readSyncState(db: SupportSQLiteDatabase, account: String): LocalSyncState =
        CloudSyncStateCodec.decodeState(account, json, includeTrackPoints) { key ->
            db.query("SELECT stateJson FROM cloud_sync_state WHERE accountEmail = ?", arrayOf(key)).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }

    private fun writeSyncState(db: SupportSQLiteDatabase, account: String, state: LocalSyncState) {
        val escaped = account
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        db.execSQL(
            "DELETE FROM cloud_sync_state WHERE accountEmail = ? OR accountEmail LIKE ? ESCAPE '\\'",
            arrayOf(account, "$escaped::chunk::%")
        )
        CloudSyncStateCodec.encodeRows(account, state, json).forEach { (key, value) ->
            db.execSQL(
                "INSERT OR REPLACE INTO cloud_sync_state(accountEmail, stateJson) VALUES (?, ?)",
                arrayOf(key, value)
            )
        }
    }

    private fun readSchemaColumns(db: SupportSQLiteDatabase): Map<String, Map<String, SyncColumnMeta>> =
        activeTables.associate { table ->
            table.name to db.query("PRAGMA table_info(${table.name})").use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(1)
                        put(
                            name,
                            SyncColumnMeta(
                                name = name,
                                type = cursor.getString(2).orEmpty(),
                                notNull = cursor.getInt(3) == 1,
                                defaultValue = if (cursor.isNull(4)) null else cursor.getString(4)
                            )
                        )
                    }
                }
            }
        }

    private fun validate(
        schemaColumns: Map<String, Map<String, SyncColumnMeta>>,
        document: GarageSyncDocument
    ) {
        require(document.schemaVersion == CURRENT_SYNC_SCHEMA_VERSION) { "Update the app to sync this garage" }
        val allowUnknownColumns = document.schemaVersion > CURRENT_SYNC_SCHEMA_VERSION
        document.rows.forEach { (key, row) ->
            val table = activeTables.firstOrNull { it.name == row.table } ?: error("Unsupported sync table")
            val expected = GarageSyncSchemaProjection.expectedColumns(table, schemaColumns.getValue(row.table))
            GarageSyncSchemaProjection.validateRow(
                table = table,
                key = key,
                row = row,
                expected = expected,
                allowUnknownColumns = allowUnknownColumns,
                identityFn = ::identity
            )
        }
    }

    private fun isLive(row: SyncRow, doc: GarageSyncDocument): Boolean {
        if (row.deleted != null) return false
        val parent = when {
            row.table in setOf("corner_events", "telemetry_track_points") -> "ride_sessions:${row.fields.getValue("rideId").value.jsonPrimitive.content}"
            row.table in setOf("motorcycles", "planned_routes", "saved_waypoints") -> return true
            else -> "motorcycles:${row.fields.getValue("motorcycleId").value.jsonPrimitive.content}"
        }
        return isLive(doc.rows[parent] ?: error("Sync parent record is missing"), doc)
    }

    private fun identity(table: SyncTable, values: Map<String, JsonElement>): String =
        if (table.keys.size == 1) values.getValue(table.keys.single()).jsonPrimitive.content
        else JsonArray(table.keys.map { values.getValue(it) }).toString()

    private fun readTable(db: SupportSQLiteDatabase, table: SyncTable): List<Map<String, JsonElement>> =
        db.query("SELECT * FROM ${table.name}").use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.columnNames.mapIndexed { index, name ->
                    name to when (cursor.getType(index)) {
                        Cursor.FIELD_TYPE_NULL -> JsonNull
                        Cursor.FIELD_TYPE_INTEGER -> JsonPrimitive(cursor.getLong(index))
                        Cursor.FIELD_TYPE_FLOAT -> JsonPrimitive(cursor.getDouble(index))
                        Cursor.FIELD_TYPE_STRING -> JsonPrimitive(cursor.getString(index))
                        else -> error("Unsupported garage column type")
                    }
                }.toMap())
            }
        }

    private fun where(table: SyncTable) = table.keys.joinToString(" AND ") { "$it = ?" }
    private fun arguments(table: SyncTable, values: Map<String, JsonElement>): Array<Any> =
        table.keys.map { values.getValue(it).jsonPrimitive.content as Any }.toTypedArray()

    private fun contentValues(values: Map<String, JsonElement>) = ContentValues().apply {
        values.forEach { (key, value) ->
            val primitive = value.jsonPrimitive
            when {
                value == JsonNull -> putNull(key)
                primitive.isString -> put(key, primitive.content)
                primitive.longOrNull != null -> put(key, primitive.long)
                primitive.doubleOrNull != null -> put(key, primitive.double)
                else -> error("Invalid garage value")
            }
        }
    }
}
