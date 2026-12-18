package com.motogeek.telemetry.domain.sync

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.io.Reader

private const val TRACK_POINTS_TABLE = "telemetry_track_points"
private const val TRACK_POINTS_KEY_PREFIX = "telemetry_track_points:"

/**
 * Streaming Gson [JsonReader] decoder for [GarageSyncDocument] and [LocalSyncState].
 * Avoids materializing whole JSON documents or intermediate Strings in memory so large
 * Drive sync replicas and chunked SQLite baselines decode within tight mobile/DVR heaps.
 */
object GarageSyncStreamCodec {

    fun decodeGarageDocument(reader: Reader, includeTrackPoints: Boolean = true): GarageSyncDocument =
        JsonReader(reader).use { jr ->
            jr.isLenient = false
            val doc = readGarageDocument(jr, includeTrackPoints)
            require(jr.peek() == JsonToken.END_DOCUMENT) { "Unexpected trailing JSON content" }
            doc
        }

    fun decodeLocalSyncState(reader: Reader, includeTrackPoints: Boolean = true): LocalSyncState =
        JsonReader(reader).use { jr ->
            jr.isLenient = false
            val state = readLocalSyncState(jr, includeTrackPoints)
            require(jr.peek() == JsonToken.END_DOCUMENT) { "Unexpected trailing JSON content" }
            state
        }

    fun decodeChunkedLocalSyncState(
        count: Int,
        readChunk: (Int) -> String,
        includeTrackPoints: Boolean = true
    ): LocalSyncState =
        ChunkedStringReader(count, readChunk).use { reader ->
            decodeLocalSyncState(reader, includeTrackPoints)
        }

    private fun readLocalSyncState(reader: JsonReader, includeTrackPoints: Boolean): LocalSyncState {
        var document = GarageSyncDocument()
        var numericIds: Map<String, Map<String, String>> = emptyMap()
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "document" -> {
                    if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                        document = GarageSyncDocument()
                    } else {
                        document = readGarageDocument(reader, includeTrackPoints)
                    }
                }
                "numericIds" -> {
                    if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                        numericIds = emptyMap()
                    } else {
                        numericIds = readNumericIds(reader, includeTrackPoints)
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return LocalSyncState(document = document, numericIds = numericIds)
    }

    private fun readNumericIds(
        reader: JsonReader,
        includeTrackPoints: Boolean
    ): Map<String, Map<String, String>> {
        val result = LinkedHashMap<String, Map<String, String>>()
        reader.beginObject()
        while (reader.hasNext()) {
            val tableName = reader.nextName()
            if (!includeTrackPoints && tableName == TRACK_POINTS_TABLE) {
                reader.skipValue()
            } else {
                val mapping = LinkedHashMap<String, String>()
                reader.beginObject()
                while (reader.hasNext()) {
                    val localId = reader.nextName()
                    val globalId = reader.nextString()
                    mapping[localId] = globalId
                }
                reader.endObject()
                result[tableName] = mapping
            }
        }
        reader.endObject()
        return result
    }

    private fun readGarageDocument(reader: JsonReader, includeTrackPoints: Boolean): GarageSyncDocument {
        var schemaVersion = 1
        var rows: Map<String, SyncRow> = emptyMap()
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "schemaVersion" -> schemaVersion = reader.nextInt()
                "rows" -> {
                    if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                        rows = emptyMap()
                    } else {
                        rows = readRowsMap(reader, includeTrackPoints)
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return GarageSyncDocument(schemaVersion = schemaVersion, rows = rows)
    }

    private fun readRowsMap(reader: JsonReader, includeTrackPoints: Boolean): Map<String, SyncRow> {
        val rows = LinkedHashMap<String, SyncRow>()
        reader.beginObject()
        while (reader.hasNext()) {
            val key = reader.nextName()
            if (!includeTrackPoints && key.startsWith(TRACK_POINTS_KEY_PREFIX)) {
                reader.skipValue()
            } else {
                val row = readSyncRow(reader)
                if (includeTrackPoints || row.table != TRACK_POINTS_TABLE) {
                    rows[key] = row
                }
            }
        }
        reader.endObject()
        return rows
    }

    private fun readSyncRow(reader: JsonReader): SyncRow {
        var table: String? = null
        var id: String? = null
        var fields: Map<String, SyncField>? = null
        var deleted: SyncVersion? = null
        var trackedDistance: TrackedDistance? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "table" -> table = reader.nextString()
                "id" -> id = reader.nextString()
                "fields" -> {
                    fields = if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                        emptyMap()
                    } else {
                        readFieldsMap(reader)
                    }
                }
                "deleted" -> {
                    deleted = if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                        null
                    } else {
                        readSyncVersion(reader)
                    }
                }
                "trackedDistance" -> {
                    trackedDistance = if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                        null
                    } else {
                        readTrackedDistance(reader)
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return SyncRow(
            table = requireNotNull(table) { "Missing sync row table" },
            id = requireNotNull(id) { "Missing sync row id" },
            fields = fields ?: emptyMap(),
            deleted = deleted,
            trackedDistance = trackedDistance
        )
    }

    private fun readFieldsMap(reader: JsonReader): Map<String, SyncField> {
        val fields = LinkedHashMap<String, SyncField>()
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            fields[name] = readSyncField(reader)
        }
        reader.endObject()
        return fields
    }

    private fun readSyncField(reader: JsonReader): SyncField {
        var value: JsonElement? = null
        var version: SyncVersion? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "value" -> value = readJsonElement(reader)
                "version" -> version = readSyncVersion(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return SyncField(
            value = requireNotNull(value) { "Missing sync field value" },
            version = requireNotNull(version) { "Missing sync field version" }
        )
    }

    private fun readSyncVersion(reader: JsonReader): SyncVersion {
        var clock: Long? = null
        var device: String? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "clock" -> clock = reader.nextLong()
                "device" -> device = reader.nextString()
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return SyncVersion(
            clock = requireNotNull(clock) { "Missing sync version clock" },
            device = requireNotNull(device) { "Missing sync version device" }
        )
    }

    private fun readTrackedDistance(reader: JsonReader): TrackedDistance {
        var baseKm: Double? = null
        var increments: Map<String, Double> = emptyMap()
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "baseKm" -> baseKm = reader.nextDouble()
                "increments" -> {
                    if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                        increments = emptyMap()
                    } else {
                        val map = LinkedHashMap<String, Double>()
                        reader.beginObject()
                        while (reader.hasNext()) {
                            map[reader.nextName()] = reader.nextDouble()
                        }
                        reader.endObject()
                        increments = map
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return TrackedDistance(
            baseKm = requireNotNull(baseKm) { "Missing trackedDistance baseKm" },
            increments = increments
        )
    }

    private fun readJsonElement(reader: JsonReader): JsonElement = when (reader.peek()) {
        JsonToken.NULL -> {
            reader.nextNull()
            JsonNull
        }
        JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
        JsonToken.NUMBER -> {
            val raw = reader.nextString()
            raw.toLongOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(raw.toDouble())
        }
        JsonToken.STRING -> JsonPrimitive(reader.nextString())
        JsonToken.BEGIN_OBJECT -> {
            val map = LinkedHashMap<String, JsonElement>()
            reader.beginObject()
            while (reader.hasNext()) {
                map[reader.nextName()] = readJsonElement(reader)
            }
            reader.endObject()
            JsonObject(map)
        }
        JsonToken.BEGIN_ARRAY -> {
            val list = ArrayList<JsonElement>()
            reader.beginArray()
            while (reader.hasNext()) {
                list.add(readJsonElement(reader))
            }
            reader.endArray()
            JsonArray(list)
        }
        else -> throw IOException("Unexpected JSON token: ${reader.peek()}")
    }

    /**
     * Streams sequential SQLite state chunks directly into [JsonReader] without
     * concatenating them into a single multi-megabyte [String].
     */
    private class ChunkedStringReader(
        private val count: Int,
        private val readChunk: (Int) -> String
    ) : Reader() {
        private var chunkIndex = 0
        private var currentChunk: String? = null
        private var offset = 0
        private var closed = false

        override fun read(cbuf: CharArray, off: Int, len: Int): Int {
            if (closed) throw IOException("Stream closed")
            if (off < 0 || len < 0 || off + len > cbuf.size) {
                throw IndexOutOfBoundsException()
            }
            if (len == 0) return 0

            var totalRead = 0
            while (totalRead < len) {
                var chunk = currentChunk
                if (chunk == null || offset >= chunk.length) {
                    if (chunkIndex >= count) {
                        currentChunk = null
                        break
                    }
                    chunk = readChunk(chunkIndex++)
                    currentChunk = chunk
                    offset = 0
                    if (chunk.isEmpty()) continue
                }
                val available = chunk.length - offset
                val toCopy = minOf(available, len - totalRead)
                chunk.toCharArray(cbuf, off + totalRead, offset, offset + toCopy)
                offset += toCopy
                totalRead += toCopy
                if (offset >= chunk.length) {
                    currentChunk = null
                }
            }
            return if (totalRead == 0) -1 else totalRead
        }

        override fun close() {
            closed = true
            currentChunk = null
        }
    }
}
