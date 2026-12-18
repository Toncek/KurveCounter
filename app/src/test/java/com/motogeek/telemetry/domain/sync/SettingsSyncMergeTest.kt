package com.motogeek.telemetry.domain.sync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class SettingsSyncMergeTest {
    private val settingsJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    private fun baseValues(
        distanceUnit: String = "KM",
        themeMode: String = "NIGHT",
        voiceGuidanceMuted: Boolean = false
    ): Map<String, JsonElement> = mapOf(
        "distanceUnit" to JsonPrimitive(distanceUnit),
        "themeMode" to JsonPrimitive(themeMode),
        "voiceGuidanceMuted" to JsonPrimitive(voiceGuidanceMuted)
    )

    private fun md5(text: String): String =
        MessageDigest.getInstance("MD5")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    @Test
    fun firstLinkPullAcceptsCloudSettingsAndRetainsMissingLocalKeys() {
        val cloud = SettingsSyncMerge.capture(
            baseline = SettingsSyncDocument(),
            current = mapOf(
                "distanceUnit" to JsonPrimitive("MI"),
                "themeMode" to JsonPrimitive("DAY")
            ),
            remote = SettingsSyncDocument(),
            device = "A",
            now = 1000L
        )
        val local = mapOf(
            "distanceUnit" to JsonPrimitive("KM"),
            "themeMode" to JsonPrimitive("NIGHT"),
            "currencySymbol" to JsonPrimitive("€")
        )

        val linked = SettingsSyncMerge.capture(
            baseline = SettingsSyncDocument(),
            current = local,
            remote = cloud,
            device = "B",
            now = 2000L
        )

        assertEquals(JsonPrimitive("MI"), linked.fields.getValue("distanceUnit").value)
        assertEquals("A", linked.fields.getValue("distanceUnit").version.device)
        assertEquals(JsonPrimitive("DAY"), linked.fields.getValue("themeMode").value)
        assertEquals(JsonPrimitive("€"), linked.fields.getValue("currencySymbol").value)
        assertEquals("B", linked.fields.getValue("currencySymbol").version.device)
    }

    @Test
    fun concurrentDisjointEditsAreBothRetained() {
        val base = SettingsSyncMerge.capture(
            baseline = SettingsSyncDocument(),
            current = baseValues(),
            remote = SettingsSyncDocument(),
            device = "A",
            now = 1000L
        )
        val a = SettingsSyncMerge.capture(
            baseline = base,
            current = baseValues(distanceUnit = "MI"),
            remote = base,
            device = "A",
            now = 2000L
        )
        val b = SettingsSyncMerge.capture(
            baseline = base,
            current = baseValues(themeMode = "DAY"),
            remote = base,
            device = "B",
            now = 2000L
        )

        val mergedAB = SettingsSyncMerge.merge(a, b)
        val mergedBA = SettingsSyncMerge.merge(b, a)
        assertEquals(mergedAB, mergedBA)
        assertEquals(JsonPrimitive("MI"), mergedAB.fields.getValue("distanceUnit").value)
        assertEquals(JsonPrimitive("DAY"), mergedAB.fields.getValue("themeMode").value)
        assertEquals(JsonPrimitive(false), mergedAB.fields.getValue("voiceGuidanceMuted").value)
    }

    @Test
    fun concurrentSameKeyConflictBreaksTiesDeterministically() {
        val base = SettingsSyncMerge.capture(
            baseline = SettingsSyncDocument(),
            current = baseValues(),
            remote = SettingsSyncDocument(),
            device = "A",
            now = 1000L
        )
        val a = SettingsSyncMerge.capture(
            baseline = base,
            current = baseValues(distanceUnit = "MI"),
            remote = base,
            device = "A",
            now = 5000L
        )
        val b = SettingsSyncMerge.capture(
            baseline = base,
            current = baseValues(distanceUnit = "KM_ALT"),
            remote = base,
            device = "B",
            now = 5000L
        )

        val ab = SettingsSyncMerge.merge(a, b)
        val ba = SettingsSyncMerge.merge(b, a)
        assertEquals(ab, ba)
        assertEquals(JsonPrimitive("KM_ALT"), ab.fields.getValue("distanceUnit").value)
        assertEquals("B", ab.fields.getValue("distanceUnit").version.device)
    }

    @Test
    fun deviceLocalSettingsAreDisjointAndExcludedFromCapture() {
        assertEquals(
            emptySet<String>(),
            SettingsSyncMerge.SYNCED_SETTINGS_KEYS.intersect(SettingsSyncMerge.DEVICE_LOCAL_SETTINGS_KEYS)
        )
        assertEquals(51, SettingsSyncMerge.SYNCED_SETTINGS_KEYS.size)
        assertEquals(20, SettingsSyncMerge.DEVICE_LOCAL_SETTINGS_KEYS.size)

        val mixed = buildMap {
            put("distanceUnit", JsonPrimitive("MI"))
            SettingsSyncMerge.DEVICE_LOCAL_SETTINGS_KEYS.forEach { key ->
                put(key, JsonPrimitive(true))
            }
            put("unknownNonSyncedKey", JsonPrimitive("ignored"))
        }

        val captured = SettingsSyncMerge.capture(
            baseline = SettingsSyncDocument(),
            current = mixed,
            remote = SettingsSyncDocument(),
            device = "DVR-1",
            now = 1000L
        )

        assertEquals(setOf("distanceUnit"), captured.fields.keys)
        SettingsSyncMerge.DEVICE_LOCAL_SETTINGS_KEYS.forEach { localKey ->
            assertFalse(localKey in captured.fields)
        }
        assertFalse("unknownNonSyncedKey" in captured.fields)
    }

    @Test
    fun noOpCaptureAndMergeProduceDeterministicJsonAndMd5() {
        val initial = SettingsSyncMerge.capture(
            baseline = SettingsSyncDocument(),
            current = mapOf(
                "voiceGuidanceMuted" to JsonPrimitive(true),
                "distanceUnit" to JsonPrimitive("MI"),
                "themeMode" to JsonPrimitive("DAY")
            ),
            remote = SettingsSyncDocument(),
            device = "A",
            now = 1000L
        )

        val reversedOrderCurrent = linkedMapOf(
            "themeMode" to JsonPrimitive("DAY"),
            "distanceUnit" to JsonPrimitive("MI"),
            "voiceGuidanceMuted" to JsonPrimitive(true)
        )
        val noOpCapture = SettingsSyncMerge.capture(
            baseline = initial,
            current = reversedOrderCurrent,
            remote = initial,
            device = "A",
            now = 9999L
        )

        assertEquals(initial, noOpCapture)
        val encodedInitial = settingsJson.encodeToString(initial)
        val encodedNoOp = settingsJson.encodeToString(noOpCapture)
        assertEquals(encodedInitial, encodedNoOp)
        assertEquals(md5(encodedInitial), md5(encodedNoOp))
        assertEquals(listOf("distanceUnit", "themeMode", "voiceGuidanceMuted"), initial.fields.keys.toList())
        assertEquals(initial, settingsJson.decodeFromString<SettingsSyncDocument>(encodedInitial))
    }

    @Test(expected = IllegalArgumentException::class)
    fun newerSchemaVersionFailsBeforeMerge() {
        SettingsSyncMerge.merge(SettingsSyncDocument(), SettingsSyncDocument(schemaVersion = 2))
    }

    @Test
    fun latestClockReflectsHighestVersionClock() {
        assertEquals(0L, SettingsSyncDocument().latestClock())
        val doc = SettingsSyncMerge.capture(
            baseline = SettingsSyncDocument(),
            current = baseValues(),
            remote = SettingsSyncDocument(),
            device = "A",
            now = 4242L
        )
        assertEquals(4242L, doc.latestClock())
    }
}
