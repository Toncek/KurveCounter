package com.motogeek.telemetry.domain.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class SettingsSyncDocument(
    val schemaVersion: Int = 1,
    val fields: Map<String, SyncField> = emptyMap()
) {
    fun latestClock(): Long = fields.values.maxOfOrNull { it.version.clock } ?: 0L
    fun values(): Map<String, JsonElement> = fields.mapValues { it.value.value }
}

/** Pure LWW field merge for account-scoped portable app settings. */
object SettingsSyncMerge {
    val SYNCED_SETTINGS_KEYS: Set<String> = setOf(
        "distanceUnit",
        "speedUnit",
        "consumptionUnit",
        "pressureUnit",
        "altitudeUnit",
        "temperatureUnit",
        "currencySymbol",
        "appLanguageCode",
        "autoStartAbove5Kmh",
        "autoStartOnBluetooth",
        "autoSwitchCarOnAndroidAuto",
        "autoPauseSpeedKmh",
        "autoPauseDelaySeconds",
        "autoRecordGpxOnNav",
        "defaultRoutingProfile",
        "poiDetourThresholdMeters",
        "offTrackAlertMeters",
        "autoRecalculateRoute",
        "autoZoomBySpeed",
        "voiceGuidanceMuted",
        "avoidBorderCrossings",
        "keepScreenOnDuringRide",
        "themeMode",
        "crashDetectionEnabled",
        "sosContactNumber",
        "selectedMotoTypesJson",
        "preferredRoadsJson",
        "bluetoothBindingsJson",
        "googlePlacesApiKey",
        "openTripMapApiKey",
        "foursquareApiKey",
        "selectedMapSourceId",
        "mapColorPreset",
        "routeLineColorHex",
        "mapHueRotateDeg",
        "mapSaturation",
        "mapContrast",
        "mapBrightness",
        "mapLabelLanguage",
        "mapTextScale",
        "mapsforgeRenderTheme",
        "mapsforgeThemeStyleId",
        "mapsforgeDisabledOverlaysJson",
        "showMapBuildings",
        "showMapPois",
        "showMapContours",
        "showMapLabels",
        "autoShowPoiCategoriesJson",
        "autoShowPoiRadiusMeters",
        "poiCacheMaxMb",
        "poiOfflineDownloadRadiusKm",
        "maintenanceNotificationsEnabled",
        "notificationsOnlyWhenAppOpen",
        "maintenanceTaskSnoozeUntilJson"
    )

    val DEVICE_LOCAL_SETTINGS_KEYS: Set<String> = setOf(
        "downloadsWifiOnly",
        "syncWifiOnly",
        "autoDownloadOfflineOnWifi",
        "fullOfflineMode",
        "autoSyncGarageAndRoutes",
        "autoBackupBeforeImport",
        "startOnBoot",
        "dvrBootSoundsEnabled",
        "dvrBrightnessPreset",
        "dvrMapThemeMode",
        "dvrHomeLayoutMode",
        "dvrHomeWifiSsid",
        "dvrTpmsSwapped",
        "dvrAutoSaveRecordVideos",
        "dvrAutoStitchWindowMin",
        "dvrGoogleMapsTravelMode",
        "dvrAutoResumeEnabled",
        "useSdCardForMaps",
        "orientationLock",
        "hasChosenInitialLanguage",
        "simulationModeEnabled",
        "lastKnownGpsLat",
        "lastKnownGpsLon",
        "manualLeanOffsetDeg",
        "appBikeThemeOverride",
        "obd2TransportMode"
    )

    fun merge(left: SettingsSyncDocument, right: SettingsSyncDocument): SettingsSyncDocument {
        require(left.schemaVersion == 1 && right.schemaVersion == 1) {
            "Update the app to read this sync format"
        }
        val result = left.fields.toMutableMap()
        right.fields.forEach { (key, field) ->
            val old = result[key]
            result[key] = if (old == null || field.version > old.version) field else old
        }
        return SettingsSyncDocument(fields = result.toSortedMap())
    }

    fun capture(
        baseline: SettingsSyncDocument,
        current: Map<String, JsonElement>,
        remote: SettingsSyncDocument,
        device: String,
        now: Long
    ): SettingsSyncDocument {
        val version = SyncVersion(maxOf(now, baseline.latestClock() + 1, remote.latestClock() + 1), device)
        val isFirstLink = baseline.fields.isEmpty()
        // On first link, cloud settings take precedence over unlinked device defaults.
        // Keys absent from cloud (e.g., added in a newer app version) are still captured locally.
        val fields = (if (isFirstLink) remote.fields else baseline.fields).toMutableMap()
        current.forEach { (key, value) ->
            if (key !in SYNCED_SETTINGS_KEYS) return@forEach
            if (isFirstLink) {
                if (key !in fields) {
                    fields[key] = SyncField(value, version)
                }
            } else if (baseline.fields[key]?.value != value) {
                fields[key] = SyncField(value, version)
            }
        }
        return merge(SettingsSyncDocument(fields = fields), remote)
    }
}
