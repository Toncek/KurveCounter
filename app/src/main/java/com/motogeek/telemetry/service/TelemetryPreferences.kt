package com.motogeek.telemetry.service

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.motogeek.telemetry.BuildConfig
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.PreferredRoadSegment
import com.motogeek.telemetry.domain.sync.DriveSyncScheduler
import com.motogeek.telemetry.domain.sync.SettingsSyncMerge
import com.motogeek.telemetry.ui.theme.MotoThemeType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.abs

private val Context.kurveSettingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "kurve_settings_ds")

@Serializable
data class BluetoothVehicleBinding(
    val deviceAddress: String,
    val deviceName: String,
    val vehicleId: String,
    val autoStartPrompt: Boolean = true
)

data class SettingsSnapshot(
    val distanceUnit: DistanceUnit = DistanceUnit.KM,
    val speedUnit: SpeedUnit = SpeedUnit.KMH,
    val consumptionUnit: ConsumptionUnit = ConsumptionUnit.L_100KM,
    val pressureUnit: PressureUnit = PressureUnit.BAR,
    val altitudeUnit: AltitudeUnit = AltitudeUnit.M,
    val temperatureUnit: TemperatureUnit = TemperatureUnit.C,
    val currencySymbol: String = "€",
    val appLanguageCode: String = "en",
    val hasChosenInitialLanguage: Boolean = false,
    val autoSyncGarageAndRoutes: Boolean = true,
    val syncWifiOnly: Boolean = false,
    val downloadsWifiOnly: Boolean = BuildConfig.IS_DVR_LAUNCHER,
    val autoDownloadOfflineOnWifi: Boolean = true,
    val fullOfflineMode: Boolean = false,
    val autoBackupBeforeImport: Boolean = true,
    val autoStartAbove5Kmh: Boolean = true,
    val startOnBoot: Boolean = BuildConfig.IS_DVR_LAUNCHER,
    val dvrBootSoundsEnabled: Boolean = false,
    val dvrBrightnessPreset: String = "AUTO",
    val dvrMapThemeMode: String = "AUTO",
    val dvrHomeLayoutMode: String = com.motogeek.telemetry.launcher.DvrHomeLayoutMode.ADVENTURE.code,
    val dvrHomeWifiSsid: String = "",
    val dvrTpmsSwapped: Boolean = false,
    val dvrAutoSaveRecordVideos: Boolean = BuildConfig.IS_DVR_LAUNCHER,
    val dvrAutoStitchWindowMin: Int = 120,
    val dvrGoogleMapsTravelMode: String = "l",
    val dvrAutoResumeEnabled: Boolean = true,
    val autoStartOnBluetooth: Boolean = true,
    val autoSwitchCarOnAndroidAuto: Boolean = true,
    val autoPauseSpeedKmh: Double = 1.5,
    val autoPauseDelaySeconds: Int = 10,
    val autoRecordGpxOnNav: Boolean = true,
    val useSdCardForMaps: Boolean = false,
    val defaultRoutingProfile: String = "MOTO_TWISTY",
    val poiDetourThresholdMeters: Int = 500,
    val offTrackAlertMeters: Int = 50,
    val autoRecalculateRoute: Boolean = true,
    val autoZoomBySpeed: Boolean = true,
    val voiceGuidanceMuted: Boolean = false,
    val avoidBorderCrossings: Boolean = false,
    val orientationLock: OrientationLockMode = OrientationLockMode.AUTO,
    val keepScreenOnDuringRide: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.NIGHT,
    val appBikeThemeOverride: String = "AUTO",
    val obd2TransportMode: String = com.motogeek.telemetry.domain.ble.Obd2TransportMode.AUTO.code,
    val simulationModeEnabled: Boolean = false,
    val crashDetectionEnabled: Boolean = false,
    val sosContactNumber: String = "",
    val bluetoothBindings: List<BluetoothVehicleBinding> = emptyList(),
    val googlePlacesApiKey: String = "",
    val openTripMapApiKey: String = "",
    val foursquareApiKey: String = "",
    val selectedMapSourceId: String = "",
    val mapColorPreset: String = "DEFAULT",
    val routeLineColorHex: String = "#00E5FF",
    val mapHueRotateDeg: Float = 0f,
    val mapSaturation: Float = 0f,
    val mapContrast: Float = 0f,
    val mapBrightness: Float = 1f,
    val mapLabelLanguage: String = "",
    val mapTextScale: Float = 1.0f,
    val mapsforgeRenderTheme: String = "AUTO",
    val mapsforgeThemeStyleId: String = "",
    val mapsforgeDisabledOverlaysJson: String = "[]",
    val showMapBuildings: Boolean = true,
    val showMapPois: Boolean = true,
    val showMapContours: Boolean = true,
    val showMapLabels: Boolean = true,
    val autoShowPoiCategoriesJson: String = "[]",
    val autoShowPoiRadiusMeters: Int = 5_000,
    val poiCacheMaxMb: Int = 256,
    val poiOfflineDownloadRadiusKm: Int = 25,
    val selectedMotoTypesJson: String = "[]",
    val preferredRoadsJson: String = "[]",
    val maintenanceNotificationsEnabled: Boolean = true,
    val notificationsOnlyWhenAppOpen: Boolean = false,
    val maintenanceTaskSnoozeUntilJson: String = "{}",
    val lastKnownGpsLat: Double = Double.NaN,
    val lastKnownGpsLon: Double = Double.NaN
)

class TelemetryPreferences(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences("motogeek_telemetry_prefs", Context.MODE_PRIVATE)

    private fun notifyUpdated() {
        val snap = snapshot()
        mutableSnapshot.value = snap
        val current = exportSyncedSettings()
        val previous = synchronized(syncStateLock) {
            val prev = lastSyncedSettings
            lastSyncedSettings = current
            prev
        }
        if (!isApplyingRemoteSync && previous != null && previous != current) {
            DriveSyncScheduler.notifySettingsChanged(appContext)
        }
        syncDataStore(snap)
    }

    private fun syncDataStore(snap: SettingsSnapshot) {
        dsScope.launch {
            try {
                appContext.kurveSettingsDataStore.edit { ds ->
                    ds[stringPreferencesKey("distanceUnit")] = snap.distanceUnit.code
                    ds[stringPreferencesKey("speedUnit")] = snap.speedUnit.code
                    ds[stringPreferencesKey("consumptionUnit")] = snap.consumptionUnit.code
                    ds[stringPreferencesKey("pressureUnit")] = snap.pressureUnit.code
                    ds[stringPreferencesKey("altitudeUnit")] = snap.altitudeUnit.code
                    ds[stringPreferencesKey("temperatureUnit")] = snap.temperatureUnit.code
                    ds[stringPreferencesKey("currencySymbol")] = snap.currencySymbol
                    ds[stringPreferencesKey("appLanguageCode")] = snap.appLanguageCode
                    ds[booleanPreferencesKey("hasChosenInitialLanguage")] = snap.hasChosenInitialLanguage
                    ds[booleanPreferencesKey("autoSyncGarageAndRoutes")] = snap.autoSyncGarageAndRoutes
                    ds[booleanPreferencesKey("syncWifiOnly")] = snap.syncWifiOnly
                    ds[booleanPreferencesKey("downloadsWifiOnly")] = snap.downloadsWifiOnly
                    ds[booleanPreferencesKey("autoDownloadOfflineOnWifi")] = snap.autoDownloadOfflineOnWifi
                    ds[booleanPreferencesKey("fullOfflineMode")] = snap.fullOfflineMode
                    ds[booleanPreferencesKey("autoBackupBeforeImport")] = snap.autoBackupBeforeImport
                    ds[booleanPreferencesKey("autoStartAbove5Kmh")] = snap.autoStartAbove5Kmh
                    ds[booleanPreferencesKey("startOnBoot")] = snap.startOnBoot
                    ds[booleanPreferencesKey("dvrBootSoundsEnabled")] = snap.dvrBootSoundsEnabled
                    ds[stringPreferencesKey("dvrBrightnessPreset")] = snap.dvrBrightnessPreset
                    ds[stringPreferencesKey("dvrMapThemeMode")] = snap.dvrMapThemeMode
                    ds[stringPreferencesKey("dvrHomeLayoutMode")] = snap.dvrHomeLayoutMode
                    ds[stringPreferencesKey("dvrHomeWifiSsid")] = snap.dvrHomeWifiSsid
                    ds[booleanPreferencesKey("dvrTpmsSwapped")] = snap.dvrTpmsSwapped
                    ds[booleanPreferencesKey("dvrAutoSaveRecordVideos")] = snap.dvrAutoSaveRecordVideos
                    ds[intPreferencesKey("dvrAutoStitchWindowMin")] = snap.dvrAutoStitchWindowMin
                    ds[stringPreferencesKey("dvrGoogleMapsTravelMode")] = snap.dvrGoogleMapsTravelMode
                    ds[booleanPreferencesKey("dvrAutoResumeEnabled")] = snap.dvrAutoResumeEnabled
                    ds[booleanPreferencesKey("autoStartOnBluetooth")] = snap.autoStartOnBluetooth
                    ds[booleanPreferencesKey("autoSwitchCarOnAndroidAuto")] = snap.autoSwitchCarOnAndroidAuto
                    ds[doublePreferencesKey("autoPauseSpeedKmh")] = snap.autoPauseSpeedKmh
                    ds[intPreferencesKey("autoPauseDelaySeconds")] = snap.autoPauseDelaySeconds
                    ds[booleanPreferencesKey("autoRecordGpxOnNav")] = snap.autoRecordGpxOnNav
                    ds[booleanPreferencesKey("useSdCardForMaps")] = snap.useSdCardForMaps
                    ds[stringPreferencesKey("defaultRoutingProfile")] = snap.defaultRoutingProfile
                    ds[intPreferencesKey("poiDetourThresholdMeters")] = snap.poiDetourThresholdMeters
                    ds[intPreferencesKey("offTrackAlertMeters")] = snap.offTrackAlertMeters
                    ds[booleanPreferencesKey("autoRecalculateRoute")] = snap.autoRecalculateRoute
                    ds[booleanPreferencesKey("autoZoomBySpeed")] = snap.autoZoomBySpeed
                    ds[booleanPreferencesKey("voiceGuidanceMuted")] = snap.voiceGuidanceMuted
                    ds[booleanPreferencesKey("avoidBorderCrossings")] = snap.avoidBorderCrossings
                    ds[stringPreferencesKey("orientationLock")] = snap.orientationLock.code
                    ds[booleanPreferencesKey("keepScreenOnDuringRide")] = snap.keepScreenOnDuringRide
                    ds[stringPreferencesKey("themeMode")] = snap.themeMode.code
                    ds[stringPreferencesKey("appBikeThemeOverride")] = snap.appBikeThemeOverride
                    ds[stringPreferencesKey("obd2TransportMode")] = snap.obd2TransportMode
                    ds[booleanPreferencesKey("simulationModeEnabled")] = snap.simulationModeEnabled
                    ds[booleanPreferencesKey("crashDetectionEnabled")] = snap.crashDetectionEnabled
                    ds[stringPreferencesKey("sosContactNumber")] = snap.sosContactNumber
                    ds[stringPreferencesKey("selectedMapSourceId")] = snap.selectedMapSourceId
                    ds[stringPreferencesKey("mapColorPreset")] = snap.mapColorPreset
                    ds[stringPreferencesKey("routeLineColorHex")] = snap.routeLineColorHex
                    ds[floatPreferencesKey("mapHueRotateDeg")] = snap.mapHueRotateDeg
                    ds[floatPreferencesKey("mapSaturation")] = snap.mapSaturation
                    ds[floatPreferencesKey("mapContrast")] = snap.mapContrast
                    ds[floatPreferencesKey("mapBrightness")] = snap.mapBrightness
                    ds[stringPreferencesKey("mapLabelLanguage")] = snap.mapLabelLanguage
                    ds[floatPreferencesKey("mapTextScale")] = snap.mapTextScale
                    ds[stringPreferencesKey("mapsforgeRenderTheme")] = snap.mapsforgeRenderTheme
                    ds[stringPreferencesKey("mapsforgeThemeStyleId")] = snap.mapsforgeThemeStyleId
                    ds[stringPreferencesKey("mapsforgeDisabledOverlaysJson")] = snap.mapsforgeDisabledOverlaysJson
                    ds[booleanPreferencesKey("showMapBuildings")] = snap.showMapBuildings
                    ds[booleanPreferencesKey("showMapPois")] = snap.showMapPois
                    ds[booleanPreferencesKey("showMapContours")] = snap.showMapContours
                    ds[booleanPreferencesKey("showMapLabels")] = snap.showMapLabels
                    ds[stringPreferencesKey("autoShowPoiCategoriesJson")] = snap.autoShowPoiCategoriesJson
                    ds[intPreferencesKey("autoShowPoiRadiusMeters")] = snap.autoShowPoiRadiusMeters
                    ds[intPreferencesKey("poiCacheMaxMb")] = snap.poiCacheMaxMb
                    ds[intPreferencesKey("poiOfflineDownloadRadiusKm")] = snap.poiOfflineDownloadRadiusKm
                    ds[stringPreferencesKey("selectedMotoTypesJson")] = snap.selectedMotoTypesJson
                    ds[stringPreferencesKey("preferredRoadsJson")] = snap.preferredRoadsJson
                    ds[booleanPreferencesKey("maintenanceNotificationsEnabled")] = snap.maintenanceNotificationsEnabled
                    ds[booleanPreferencesKey("notificationsOnlyWhenAppOpen")] = snap.notificationsOnlyWhenAppOpen
                    ds[stringPreferencesKey("maintenanceTaskSnoozeUntilJson")] = snap.maintenanceTaskSnoozeUntilJson
                }
            } catch (_: Exception) {
            }
        }
    }

    var autoStartAbove5Kmh: Boolean
        get() = prefs.getBoolean("autoStartAbove5Kmh", true)
        set(value) { prefs.edit().putBoolean("autoStartAbove5Kmh", value).apply(); notifyUpdated() }

    var voiceGuidanceMuted: Boolean
        get() = prefs.getBoolean("voiceGuidanceMuted", false)
        set(value) { prefs.edit().putBoolean("voiceGuidanceMuted", value).apply(); notifyUpdated() }

    var autoDownloadOfflineOnWifi: Boolean
        get() = prefs.getBoolean("autoDownloadOfflineOnWifi", true)
        set(value) { prefs.edit().putBoolean("autoDownloadOfflineOnWifi", value).apply(); notifyUpdated() }

    var autoStartAbove20Kmh: Boolean
        get() = autoStartAbove5Kmh
        set(value) { autoStartAbove5Kmh = value }

    var startOnBoot: Boolean
        get() = prefs.getBoolean("startOnBoot", BuildConfig.IS_DVR_LAUNCHER)
        set(value) { prefs.edit().putBoolean("startOnBoot", value).apply(); notifyUpdated() }

    var dvrBootSoundsEnabled: Boolean
        get() = prefs.getBoolean("dvrBootSoundsEnabled", false)
        set(value) { prefs.edit().putBoolean("dvrBootSoundsEnabled", value).apply(); notifyUpdated() }

    var dvrBrightnessPreset: String
        get() = com.motogeek.telemetry.launcher.DvrBrightnessPolicy.fromCode(
            prefs.getString("dvrBrightnessPreset", "AUTO")
        ).code
        set(value) {
            val normalized = com.motogeek.telemetry.launcher.DvrBrightnessPolicy.fromCode(value).code
            prefs.edit().putString("dvrBrightnessPreset", normalized).apply()
            notifyUpdated()
        }

    var dvrMapThemeMode: String
        get() = com.motogeek.telemetry.launcher.DvrMapThemeMode.fromStorage(
            prefs.getString("dvrMapThemeMode", "AUTO")
        ).storageValue
        set(value) {
            val normalized = com.motogeek.telemetry.launcher.DvrMapThemeMode.fromStorage(value).storageValue
            prefs.edit().putString("dvrMapThemeMode", normalized).apply()
            notifyUpdated()
        }

    var dvrHomeLayoutMode: String
        get() = com.motogeek.telemetry.launcher.DvrHomeLayoutPolicy.fromCode(
            prefs.getString(
                "dvrHomeLayoutMode",
                com.motogeek.telemetry.launcher.DvrHomeLayoutMode.ADVENTURE.code
            )
        ).code
        set(value) {
            val normalized = com.motogeek.telemetry.launcher.DvrHomeLayoutPolicy.fromCode(value).code
            prefs.edit().putString("dvrHomeLayoutMode", normalized).apply()
            notifyUpdated()
        }

    var dvrHomeWifiSsid: String
        get() = prefs.getString("dvrHomeWifiSsid", "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString("dvrHomeWifiSsid", value.trim()).apply()
            notifyUpdated()
        }

    var dvrTpmsSwapped: Boolean
        get() = prefs.getBoolean("dvrTpmsSwapped", false)
        set(value) {
            prefs.edit().putBoolean("dvrTpmsSwapped", value).apply()
            notifyUpdated()
        }

    var dvrAutoSaveRecordVideos: Boolean
        get() = prefs.getBoolean("dvrAutoSaveRecordVideos", BuildConfig.IS_DVR_LAUNCHER)
        set(value) {
            prefs.edit().putBoolean("dvrAutoSaveRecordVideos", value).apply()
            notifyUpdated()
        }

    var dvrAutoStitchWindowMin: Int
        get() = prefs.getInt("dvrAutoStitchWindowMin", DEFAULT_DVR_AUTO_STITCH_WINDOW_MIN)
            .coerceIn(MIN_DVR_AUTO_STITCH_WINDOW_MIN, MAX_DVR_AUTO_STITCH_WINDOW_MIN)
        set(value) {
            prefs.edit().putInt(
                "dvrAutoStitchWindowMin",
                value.coerceIn(MIN_DVR_AUTO_STITCH_WINDOW_MIN, MAX_DVR_AUTO_STITCH_WINDOW_MIN)
            ).apply()
            notifyUpdated()
        }

    var dvrGoogleMapsTravelMode: String
        get() = sanitizeDvrGoogleMapsTravelMode(prefs.getString("dvrGoogleMapsTravelMode", "l"))
        set(value) {
            prefs.edit().putString("dvrGoogleMapsTravelMode", sanitizeDvrGoogleMapsTravelMode(value)).apply()
            notifyUpdated()
        }

    var dvrAutoResumeEnabled: Boolean
        get() = prefs.getBoolean("dvrAutoResumeEnabled", true)
        set(value) {
            prefs.edit().putBoolean("dvrAutoResumeEnabled", value).apply()
            notifyUpdated()
        }

    var manualLeanOffsetDeg: Double
        get() = Double.fromBits(prefs.getLong("manualLeanOffsetDeg", java.lang.Double.doubleToRawLongBits(0.0)))
        set(value) {
            val safe = value.takeIf { it.isFinite() } ?: 0.0
            prefs.edit().putLong("manualLeanOffsetDeg", java.lang.Double.doubleToRawLongBits(safe)).apply()
        }

    var appLanguageCode: String
        get() = prefs.getString("appLanguageCode", "en") ?: "en"
        set(value) { prefs.edit().putString("appLanguageCode", value).apply(); notifyUpdated() }

    var hasChosenInitialLanguage: Boolean
        get() = prefs.getBoolean("hasChosenInitialLanguage", false)
        set(value) { prefs.edit().putBoolean("hasChosenInitialLanguage", value).apply(); notifyUpdated() }

    var distanceUnit: DistanceUnit
        get() = DistanceUnit.fromCode(prefs.getString("distanceUnit", DistanceUnit.KM.code))
        set(value) { prefs.edit().putString("distanceUnit", value.code).apply(); notifyUpdated() }

    var speedUnit: SpeedUnit
        get() = SpeedUnit.fromCode(prefs.getString("speedUnit", SpeedUnit.KMH.code))
        set(value) { prefs.edit().putString("speedUnit", value.code).apply(); notifyUpdated() }

    var consumptionUnit: ConsumptionUnit
        get() = ConsumptionUnit.fromCode(prefs.getString("consumptionUnit", ConsumptionUnit.L_100KM.code))
        set(value) { prefs.edit().putString("consumptionUnit", value.code).apply(); notifyUpdated() }

    var pressureUnit: PressureUnit
        get() = PressureUnit.fromCode(prefs.getString("pressureUnit", PressureUnit.BAR.code))
        set(value) { prefs.edit().putString("pressureUnit", value.code).apply(); notifyUpdated() }

    var altitudeUnit: AltitudeUnit
        get() = AltitudeUnit.fromCode(prefs.getString("altitudeUnit", AltitudeUnit.M.code))
        set(value) { prefs.edit().putString("altitudeUnit", value.code).apply(); notifyUpdated() }

    var temperatureUnit: TemperatureUnit
        get() = TemperatureUnit.fromCode(prefs.getString("temperatureUnit", TemperatureUnit.C.code))
        set(value) { prefs.edit().putString("temperatureUnit", value.code).apply(); notifyUpdated() }

    var currencySymbol: String
        get() = prefs.getString("currencySymbol", "€") ?: "€"
        set(value) { prefs.edit().putString("currencySymbol", value.ifBlank { "€" }).apply(); notifyUpdated() }

    var autoSyncGarageAndRoutes: Boolean
        get() = prefs.getBoolean("autoSyncGarageAndRoutes", true)
        set(value) { prefs.edit().putBoolean("autoSyncGarageAndRoutes", value).apply(); notifyUpdated() }

    var syncWifiOnly: Boolean
        get() = prefs.getBoolean("syncWifiOnly", false)
        set(value) { prefs.edit().putBoolean("syncWifiOnly", value).apply(); notifyUpdated() }

    var downloadsWifiOnly: Boolean
        get() = prefs.getBoolean("downloadsWifiOnly", BuildConfig.IS_DVR_LAUNCHER)
        set(value) { prefs.edit().putBoolean("downloadsWifiOnly", value).apply(); notifyUpdated() }

    var fullOfflineMode: Boolean
        get() = prefs.getBoolean("fullOfflineMode", false)
        set(value) { prefs.edit().putBoolean("fullOfflineMode", value).apply(); notifyUpdated() }

    var autoBackupBeforeImport: Boolean
        get() = prefs.getBoolean("autoBackupBeforeImport", true)
        set(value) { prefs.edit().putBoolean("autoBackupBeforeImport", value).apply(); notifyUpdated() }

    var autoStartOnBluetooth: Boolean
        get() = prefs.getBoolean("autoStartOnBluetooth", true)
        set(value) { prefs.edit().putBoolean("autoStartOnBluetooth", value).apply(); notifyUpdated() }

    var autoSwitchCarOnAndroidAuto: Boolean
        get() = prefs.getBoolean("autoSwitchCarOnAndroidAuto", true)
        set(value) { prefs.edit().putBoolean("autoSwitchCarOnAndroidAuto", value).apply(); notifyUpdated() }

    var autoPauseSpeedKmh: Double
        get() = Double.fromBits(prefs.getLong("autoPauseSpeedKmh", java.lang.Double.doubleToRawLongBits(1.5)))
            .takeIf { it.isFinite() } ?: 1.5
        set(value) {
            val safe = value.takeIf { it.isFinite() && it >= 0.0 } ?: 1.5
            prefs.edit().putLong("autoPauseSpeedKmh", java.lang.Double.doubleToRawLongBits(safe)).apply()
            notifyUpdated()
        }

    var autoPauseDelaySeconds: Int
        get() = prefs.getInt("autoPauseDelaySeconds", 10).coerceIn(2, 120)
        set(value) { prefs.edit().putInt("autoPauseDelaySeconds", value.coerceIn(2, 120)).apply(); notifyUpdated() }

    var autoRecordGpxOnNav: Boolean
        get() = prefs.getBoolean("autoRecordGpxOnNav", true)
        set(value) { prefs.edit().putBoolean("autoRecordGpxOnNav", value).apply(); notifyUpdated() }

    var useSdCardForMaps: Boolean
        get() = prefs.getBoolean("useSdCardForMaps", false)
        set(value) { prefs.edit().putBoolean("useSdCardForMaps", value).apply(); notifyUpdated() }

    var defaultRoutingProfile: String
        get() = prefs.getString("defaultRoutingProfile", "MOTO_TWISTY") ?: "MOTO_TWISTY"
        set(value) { prefs.edit().putString("defaultRoutingProfile", value).apply(); notifyUpdated() }

    var poiDetourThresholdMeters: Int
        get() = prefs.getInt("poiDetourThresholdMeters", 500).coerceIn(100, 10_000)
        set(value) { prefs.edit().putInt("poiDetourThresholdMeters", value.coerceIn(100, 10_000)).apply(); notifyUpdated() }

    var offTrackAlertMeters: Int
        get() = prefs.getInt("offTrackAlertMeters", 50).coerceIn(15, 1000)
        set(value) { prefs.edit().putInt("offTrackAlertMeters", value.coerceIn(15, 1000)).apply(); notifyUpdated() }

    var autoRecalculateRoute: Boolean
        get() = prefs.getBoolean("autoRecalculateRoute", true)
        set(value) { prefs.edit().putBoolean("autoRecalculateRoute", value).apply(); notifyUpdated() }

    var autoZoomBySpeed: Boolean
        get() = prefs.getBoolean("autoZoomBySpeed", true)
        set(value) { prefs.edit().putBoolean("autoZoomBySpeed", value).apply(); notifyUpdated() }

    var avoidBorderCrossings: Boolean
        get() = prefs.getBoolean("avoidBorderCrossings", false)
        set(value) { prefs.edit().putBoolean("avoidBorderCrossings", value).apply(); notifyUpdated() }

    var orientationLock: OrientationLockMode
        get() = OrientationLockMode.fromCode(prefs.getString("orientationLock", OrientationLockMode.AUTO.code))
        set(value) { prefs.edit().putString("orientationLock", value.code).apply(); notifyUpdated() }

    var keepScreenOnDuringRide: Boolean
        get() = prefs.getBoolean("keepScreenOnDuringRide", true)
        set(value) { prefs.edit().putBoolean("keepScreenOnDuringRide", value).apply(); notifyUpdated() }

    var themeMode: ThemeMode
        get() = ThemeMode.fromCode(prefs.getString("themeMode", ThemeMode.NIGHT.code))
        set(value) { prefs.edit().putString("themeMode", value.code).apply(); notifyUpdated() }

    var appBikeThemeOverride: String
        get() = sanitizeBikeThemeOverride(prefs.getString("appBikeThemeOverride", "AUTO"))
        set(value) {
            prefs.edit().putString("appBikeThemeOverride", sanitizeBikeThemeOverride(value)).apply()
            notifyUpdated()
        }

    var obd2TransportMode: String
        get() = com.motogeek.telemetry.domain.ble.Obd2TransportMode.fromCode(
            prefs.getString("obd2TransportMode", com.motogeek.telemetry.domain.ble.Obd2TransportMode.AUTO.code)
        ).code
        set(value) {
            val normalized = com.motogeek.telemetry.domain.ble.Obd2TransportMode.fromCode(value).code
            prefs.edit().putString("obd2TransportMode", normalized).apply()
            notifyUpdated()
        }

    var simulationModeEnabled: Boolean
        get() = prefs.getBoolean("simulationModeEnabled", false)
        set(value) { prefs.edit().putBoolean("simulationModeEnabled", value).apply(); notifyUpdated() }

    var crashDetectionEnabled: Boolean
        get() = prefs.getBoolean("crashDetectionEnabled", false)
        set(value) { prefs.edit().putBoolean("crashDetectionEnabled", value).apply(); notifyUpdated() }

    var sosContactNumber: String
        get() = prefs.getString("sosContactNumber", "") ?: ""
        set(value) { prefs.edit().putString("sosContactNumber", value.trim()).apply(); notifyUpdated() }

    var googlePlacesApiKey: String
        get() = prefs.getString("googlePlacesApiKey", "") ?: ""
        set(value) { prefs.edit().putString("googlePlacesApiKey", value.trim()).apply(); notifyUpdated() }

    var openTripMapApiKey: String
        get() = prefs.getString("openTripMapApiKey", "") ?: ""
        set(value) { prefs.edit().putString("openTripMapApiKey", value.trim()).apply(); notifyUpdated() }

    var foursquareApiKey: String
        get() = prefs.getString("foursquareApiKey", "") ?: ""
        set(value) { prefs.edit().putString("foursquareApiKey", value.trim()).apply(); notifyUpdated() }

    var selectedMapSourceId: String
        get() = prefs.getString("selectedMapSourceId", "")?.trim().orEmpty()
        set(value) { prefs.edit().putString("selectedMapSourceId", value.trim()).apply(); notifyUpdated() }

    var mapColorPreset: String
        get() = sanitizeMapColorPreset(prefs.getString("mapColorPreset", "DEFAULT"))
        set(value) { prefs.edit().putString("mapColorPreset", sanitizeMapColorPreset(value)).apply(); notifyUpdated() }

    var routeLineColorHex: String
        get() = sanitizeRouteColorHex(prefs.getString("routeLineColorHex", DEFAULT_ROUTE_COLOR_HEX))
        set(value) { prefs.edit().putString("routeLineColorHex", sanitizeRouteColorHex(value)).apply(); notifyUpdated() }

    var mapHueRotateDeg: Float
        get() = sanitizeMapHueRotateDeg(prefs.getFloat("mapHueRotateDeg", 0f))
        set(value) { prefs.edit().putFloat("mapHueRotateDeg", sanitizeMapHueRotateDeg(value)).apply(); notifyUpdated() }

    var mapSaturation: Float
        get() = sanitizeMapSaturation(prefs.getFloat("mapSaturation", 0f))
        set(value) { prefs.edit().putFloat("mapSaturation", sanitizeMapSaturation(value)).apply(); notifyUpdated() }

    var mapContrast: Float
        get() = sanitizeMapContrast(prefs.getFloat("mapContrast", 0f))
        set(value) { prefs.edit().putFloat("mapContrast", sanitizeMapContrast(value)).apply(); notifyUpdated() }

    var mapBrightness: Float
        get() = sanitizeMapBrightness(prefs.getFloat("mapBrightness", 1f))
        set(value) { prefs.edit().putFloat("mapBrightness", sanitizeMapBrightness(value)).apply(); notifyUpdated() }

    var mapLabelLanguage: String
        get() = sanitizeMapLabelLanguage(prefs.getString("mapLabelLanguage", ""))
        set(value) { prefs.edit().putString("mapLabelLanguage", sanitizeMapLabelLanguage(value)).apply(); notifyUpdated() }

    var mapTextScale: Float
        get() = sanitizeMapTextScale(prefs.getFloat("mapTextScale", 1.0f))
        set(value) { prefs.edit().putFloat("mapTextScale", sanitizeMapTextScale(value)).apply(); notifyUpdated() }

    var mapsforgeRenderTheme: String
        get() = sanitizeMapsforgeRenderTheme(prefs.getString("mapsforgeRenderTheme", "AUTO"))
        set(value) { prefs.edit().putString("mapsforgeRenderTheme", sanitizeMapsforgeRenderTheme(value)).apply(); notifyUpdated() }

    var mapsforgeThemeStyleId: String
        get() = prefs.getString("mapsforgeThemeStyleId", "")?.trim().orEmpty()
        set(value) { prefs.edit().putString("mapsforgeThemeStyleId", value.trim()).apply(); notifyUpdated() }

    var mapsforgeDisabledOverlaysJson: String
        get() = prefs.getString("mapsforgeDisabledOverlaysJson", "[]")?.ifBlank { "[]" } ?: "[]"
        set(value) { prefs.edit().putString("mapsforgeDisabledOverlaysJson", value.ifBlank { "[]" }).apply(); notifyUpdated() }

    var showMapBuildings: Boolean
        get() = prefs.getBoolean("showMapBuildings", true)
        set(value) { prefs.edit().putBoolean("showMapBuildings", value).apply(); notifyUpdated() }

    var showMapPois: Boolean
        get() = prefs.getBoolean("showMapPois", true)
        set(value) { prefs.edit().putBoolean("showMapPois", value).apply(); notifyUpdated() }

    var showMapContours: Boolean
        get() = prefs.getBoolean("showMapContours", true)
        set(value) { prefs.edit().putBoolean("showMapContours", value).apply(); notifyUpdated() }

    var showMapLabels: Boolean
        get() = prefs.getBoolean("showMapLabels", true)
        set(value) { prefs.edit().putBoolean("showMapLabels", value).apply(); notifyUpdated() }

    var autoShowPoiCategoriesJson: String
        get() = prefs.getString("autoShowPoiCategoriesJson", "[]")?.ifBlank { "[]" } ?: "[]"
        set(value) { prefs.edit().putString("autoShowPoiCategoriesJson", value.ifBlank { "[]" }).apply(); notifyUpdated() }

    var autoShowPoiRadiusMeters: Int
        get() = sanitizeAutoShowPoiRadiusMeters(prefs.getInt("autoShowPoiRadiusMeters", 5_000))
        set(value) { prefs.edit().putInt("autoShowPoiRadiusMeters", sanitizeAutoShowPoiRadiusMeters(value)).apply(); notifyUpdated() }

    var poiCacheMaxMb: Int
        get() = sanitizePoiCacheMaxMb(prefs.getInt("poiCacheMaxMb", 256))
        set(value) { prefs.edit().putInt("poiCacheMaxMb", sanitizePoiCacheMaxMb(value)).apply(); notifyUpdated() }

    var poiOfflineDownloadRadiusKm: Int
        get() = sanitizePoiOfflineDownloadRadiusKm(prefs.getInt("poiOfflineDownloadRadiusKm", 25))
        set(value) { prefs.edit().putInt("poiOfflineDownloadRadiusKm", sanitizePoiOfflineDownloadRadiusKm(value)).apply(); notifyUpdated() }

    var selectedMotoTypesJson: String
        get() = prefs.getString("selectedMotoTypesJson", "[]")?.ifBlank { "[]" } ?: "[]"
        set(value) { prefs.edit().putString("selectedMotoTypesJson", value.ifBlank { "[]" }).apply(); notifyUpdated() }

    var preferredRoadsJson: String
        get() = prefs.getString("preferredRoadsJson", "[]")?.ifBlank { "[]" } ?: "[]"
        set(value) { prefs.edit().putString("preferredRoadsJson", value.ifBlank { "[]" }).apply(); notifyUpdated() }

    var maintenanceNotificationsEnabled: Boolean
        get() = prefs.getBoolean("maintenanceNotificationsEnabled", true)
        set(value) { prefs.edit().putBoolean("maintenanceNotificationsEnabled", value).apply(); notifyUpdated() }

    var notificationsOnlyWhenAppOpen: Boolean
        get() = prefs.getBoolean("notificationsOnlyWhenAppOpen", false)
        set(value) { prefs.edit().putBoolean("notificationsOnlyWhenAppOpen", value).apply(); notifyUpdated() }

    var maintenanceTaskSnoozeUntilJson: String
        get() = prefs.getString("maintenanceTaskSnoozeUntilJson", "{}")?.ifBlank { "{}" } ?: "{}"
        set(value) { prefs.edit().putString("maintenanceTaskSnoozeUntilJson", value.ifBlank { "{}" }).apply(); notifyUpdated() }

    val lastKnownGpsLat: Double
        get() {
            val bits = prefs.getLong("lastKnownGpsLat", Long.MIN_VALUE)
            if (bits == Long.MIN_VALUE) return Double.NaN
            return Double.fromBits(bits).takeIf { it.isFinite() && it in -90.0..90.0 } ?: Double.NaN
        }

    val lastKnownGpsLon: Double
        get() {
            val bits = prefs.getLong("lastKnownGpsLon", Long.MIN_VALUE)
            if (bits == Long.MIN_VALUE) return Double.NaN
            return Double.fromBits(bits).takeIf { it.isFinite() && it in -180.0..180.0 } ?: Double.NaN
        }

    fun saveLastKnownGps(lat: Double, lon: Double) {
        if (!lat.isFinite() || !lon.isFinite()) return
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return
        if (abs(lat) < 0.0001 && abs(lon) < 0.0001) return
        val prevLat = lastKnownGpsLat
        val prevLon = lastKnownGpsLon
        if (prevLat.isFinite() && prevLon.isFinite() &&
            GeoUtils.distanceMeters(prevLat, prevLon, lat, lon) <= 200.0
        ) {
            return
        }
        prefs.edit()
            .putLong("lastKnownGpsLat", lat.toRawBits())
            .putLong("lastKnownGpsLon", lon.toRawBits())
            .apply()
        mutableSnapshot.value = mutableSnapshot.value.copy(
            lastKnownGpsLat = lat,
            lastKnownGpsLon = lon
        )
    }

    fun autoShowPoiCategories(): Set<String> = parseAutoShowPoiCategories(autoShowPoiCategoriesJson)

    fun setAutoShowPoiCategories(codes: Set<String>) {
        val normalized = codes.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct().sorted()
        autoShowPoiCategoriesJson = json.encodeToString(normalized)
    }

    fun selectedMotoTypes(): Set<String> = parseSelectedMotoTypes(selectedMotoTypesJson)

    fun setSelectedMotoTypes(codes: Set<String>) {
        val normalized = codes.map { it.trim().uppercase() }.filter { it in VALID_MOTO_TYPES }.distinct().sorted()
        selectedMotoTypesJson = json.encodeToString(normalized)
    }

    fun preferredRoads(): List<PreferredRoadSegment> = parsePreferredRoads(preferredRoadsJson)

    fun setPreferredRoads(roads: List<PreferredRoadSegment>) {
        preferredRoadsJson = json.encodeToString(roads)
    }

    fun getDisabledMapsforgeOverlays(): Set<String> {
        return try {
            json.decodeFromString<List<String>>(mapsforgeDisabledOverlaysJson).toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun setDisabledMapsforgeOverlays(ids: Set<String>) {
        mapsforgeDisabledOverlaysJson = json.encodeToString(ids.sorted())
    }

    fun resetMapColors() {
        prefs.edit()
            .putString("mapColorPreset", "DEFAULT")
            .putString("routeLineColorHex", DEFAULT_ROUTE_COLOR_HEX)
            .putFloat("mapHueRotateDeg", 0f)
            .putFloat("mapSaturation", 0f)
            .putFloat("mapContrast", 0f)
            .putFloat("mapBrightness", 1f)
            .apply()
        notifyUpdated()
    }

    var bluetoothBindings: List<BluetoothVehicleBinding>
        get() {
            val raw = prefs.getString("bluetoothBindingsJson", "[]") ?: "[]"
            return try {
                json.decodeFromString<List<BluetoothVehicleBinding>>(raw)
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            prefs.edit().putString("bluetoothBindingsJson", json.encodeToString(value)).apply()
            notifyUpdated()
        }

    fun bindBluetoothDevice(binding: BluetoothVehicleBinding) {
        val updated = bluetoothBindings.filterNot { it.deviceAddress.equals(binding.deviceAddress, ignoreCase = true) } + binding
        bluetoothBindings = updated
    }

    fun removeBluetoothBinding(deviceAddress: String) {
        bluetoothBindings = bluetoothBindings.filterNot { it.deviceAddress.equals(deviceAddress, ignoreCase = true) }
    }

    fun findBindingForDevice(address: String?, name: String?): BluetoothVehicleBinding? {
        return bluetoothBindings.firstOrNull { binding ->
            (!address.isNullOrBlank() && binding.deviceAddress.equals(address, ignoreCase = true)) ||
                (!name.isNullOrBlank() && binding.deviceName.equals(name, ignoreCase = true))
        }
    }

    fun snapshot(): SettingsSnapshot = SettingsSnapshot(
        distanceUnit = distanceUnit,
        speedUnit = speedUnit,
        consumptionUnit = consumptionUnit,
        pressureUnit = pressureUnit,
        altitudeUnit = altitudeUnit,
        temperatureUnit = temperatureUnit,
        currencySymbol = currencySymbol,
        appLanguageCode = appLanguageCode,
        hasChosenInitialLanguage = hasChosenInitialLanguage,
        autoSyncGarageAndRoutes = autoSyncGarageAndRoutes,
        syncWifiOnly = syncWifiOnly,
        downloadsWifiOnly = downloadsWifiOnly,
        autoDownloadOfflineOnWifi = autoDownloadOfflineOnWifi,
        fullOfflineMode = fullOfflineMode,
        autoBackupBeforeImport = autoBackupBeforeImport,
        autoStartAbove5Kmh = autoStartAbove5Kmh,
        startOnBoot = startOnBoot,
        dvrBootSoundsEnabled = dvrBootSoundsEnabled,
        dvrBrightnessPreset = dvrBrightnessPreset,
        dvrMapThemeMode = dvrMapThemeMode,
        dvrHomeLayoutMode = dvrHomeLayoutMode,
        dvrHomeWifiSsid = dvrHomeWifiSsid,
        dvrTpmsSwapped = dvrTpmsSwapped,
        dvrAutoSaveRecordVideos = dvrAutoSaveRecordVideos,
        dvrAutoStitchWindowMin = dvrAutoStitchWindowMin,
        dvrGoogleMapsTravelMode = dvrGoogleMapsTravelMode,
        dvrAutoResumeEnabled = dvrAutoResumeEnabled,
        autoStartOnBluetooth = autoStartOnBluetooth,
        autoSwitchCarOnAndroidAuto = autoSwitchCarOnAndroidAuto,
        autoPauseSpeedKmh = autoPauseSpeedKmh,
        autoPauseDelaySeconds = autoPauseDelaySeconds,
        autoRecordGpxOnNav = autoRecordGpxOnNav,
        useSdCardForMaps = useSdCardForMaps,
        defaultRoutingProfile = defaultRoutingProfile,
        poiDetourThresholdMeters = poiDetourThresholdMeters,
        offTrackAlertMeters = offTrackAlertMeters,
        autoRecalculateRoute = autoRecalculateRoute,
        autoZoomBySpeed = autoZoomBySpeed,
        voiceGuidanceMuted = voiceGuidanceMuted,
        avoidBorderCrossings = avoidBorderCrossings,
        orientationLock = orientationLock,
        keepScreenOnDuringRide = keepScreenOnDuringRide,
        themeMode = themeMode,
        appBikeThemeOverride = appBikeThemeOverride,
        obd2TransportMode = obd2TransportMode,
        simulationModeEnabled = simulationModeEnabled,
        crashDetectionEnabled = crashDetectionEnabled,
        sosContactNumber = sosContactNumber,
        bluetoothBindings = bluetoothBindings,
        googlePlacesApiKey = googlePlacesApiKey,
        openTripMapApiKey = openTripMapApiKey,
        foursquareApiKey = foursquareApiKey,
        selectedMapSourceId = selectedMapSourceId,
        mapColorPreset = mapColorPreset,
        routeLineColorHex = routeLineColorHex,
        mapHueRotateDeg = mapHueRotateDeg,
        mapSaturation = mapSaturation,
        mapContrast = mapContrast,
        mapBrightness = mapBrightness,
        mapLabelLanguage = mapLabelLanguage,
        mapTextScale = mapTextScale,
        mapsforgeRenderTheme = mapsforgeRenderTheme,
        mapsforgeThemeStyleId = mapsforgeThemeStyleId,
        mapsforgeDisabledOverlaysJson = mapsforgeDisabledOverlaysJson,
        showMapBuildings = showMapBuildings,
        showMapPois = showMapPois,
        showMapContours = showMapContours,
        showMapLabels = showMapLabels,
        autoShowPoiCategoriesJson = autoShowPoiCategoriesJson,
        autoShowPoiRadiusMeters = autoShowPoiRadiusMeters,
        poiCacheMaxMb = poiCacheMaxMb,
        poiOfflineDownloadRadiusKm = poiOfflineDownloadRadiusKm,
        selectedMotoTypesJson = selectedMotoTypesJson,
        preferredRoadsJson = preferredRoadsJson,
        maintenanceNotificationsEnabled = maintenanceNotificationsEnabled,
        notificationsOnlyWhenAppOpen = notificationsOnlyWhenAppOpen,
        maintenanceTaskSnoozeUntilJson = maintenanceTaskSnoozeUntilJson,
        lastKnownGpsLat = lastKnownGpsLat,
        lastKnownGpsLon = lastKnownGpsLon
    )

    fun refreshFlow() {
        val snap = snapshot()
        mutableSnapshot.value = snap
        val exported = exportSyncedSettings()
        synchronized(syncStateLock) {
            lastSyncedSettings = exported
        }
    }

    fun exportSyncedSettings(): Map<String, JsonElement> = linkedMapOf<String, JsonElement>(
        "distanceUnit" to JsonPrimitive(distanceUnit.code),
        "speedUnit" to JsonPrimitive(speedUnit.code),
        "consumptionUnit" to JsonPrimitive(consumptionUnit.code),
        "pressureUnit" to JsonPrimitive(pressureUnit.code),
        "altitudeUnit" to JsonPrimitive(altitudeUnit.code),
        "temperatureUnit" to JsonPrimitive(temperatureUnit.code),
        "currencySymbol" to JsonPrimitive(currencySymbol.ifBlank { "€" }),
        "appLanguageCode" to JsonPrimitive(appLanguageCode.ifBlank { "en" }),
        "autoStartAbove5Kmh" to JsonPrimitive(autoStartAbove5Kmh),
        "autoStartOnBluetooth" to JsonPrimitive(autoStartOnBluetooth),
        "autoSwitchCarOnAndroidAuto" to JsonPrimitive(autoSwitchCarOnAndroidAuto),
        "autoPauseSpeedKmh" to JsonPrimitive(autoPauseSpeedKmh),
        "autoPauseDelaySeconds" to JsonPrimitive(autoPauseDelaySeconds),
        "autoRecordGpxOnNav" to JsonPrimitive(autoRecordGpxOnNav),
        "defaultRoutingProfile" to JsonPrimitive(defaultRoutingProfile),
        "poiDetourThresholdMeters" to JsonPrimitive(poiDetourThresholdMeters),
        "offTrackAlertMeters" to JsonPrimitive(offTrackAlertMeters),
        "autoRecalculateRoute" to JsonPrimitive(autoRecalculateRoute),
        "autoZoomBySpeed" to JsonPrimitive(autoZoomBySpeed),
        "voiceGuidanceMuted" to JsonPrimitive(voiceGuidanceMuted),
        "avoidBorderCrossings" to JsonPrimitive(avoidBorderCrossings),
        "keepScreenOnDuringRide" to JsonPrimitive(keepScreenOnDuringRide),
        "themeMode" to JsonPrimitive(themeMode.code),
        "crashDetectionEnabled" to JsonPrimitive(crashDetectionEnabled),
        "sosContactNumber" to JsonPrimitive(sosContactNumber),
        "selectedMotoTypesJson" to JsonPrimitive(selectedMotoTypesJson),
        "preferredRoadsJson" to JsonPrimitive(preferredRoadsJson),
        "bluetoothBindingsJson" to JsonPrimitive(json.encodeToString(bluetoothBindings)),
        "googlePlacesApiKey" to JsonPrimitive(googlePlacesApiKey),
        "openTripMapApiKey" to JsonPrimitive(openTripMapApiKey),
        "foursquareApiKey" to JsonPrimitive(foursquareApiKey),
        "selectedMapSourceId" to JsonPrimitive(selectedMapSourceId),
        "mapColorPreset" to JsonPrimitive(mapColorPreset),
        "routeLineColorHex" to JsonPrimitive(routeLineColorHex),
        "mapHueRotateDeg" to JsonPrimitive(mapHueRotateDeg),
        "mapSaturation" to JsonPrimitive(mapSaturation),
        "mapContrast" to JsonPrimitive(mapContrast),
        "mapBrightness" to JsonPrimitive(mapBrightness),
        "mapLabelLanguage" to JsonPrimitive(mapLabelLanguage),
        "mapTextScale" to JsonPrimitive(mapTextScale),
        "mapsforgeRenderTheme" to JsonPrimitive(mapsforgeRenderTheme),
        "mapsforgeThemeStyleId" to JsonPrimitive(mapsforgeThemeStyleId),
        "mapsforgeDisabledOverlaysJson" to JsonPrimitive(mapsforgeDisabledOverlaysJson),
        "showMapBuildings" to JsonPrimitive(showMapBuildings),
        "showMapPois" to JsonPrimitive(showMapPois),
        "showMapContours" to JsonPrimitive(showMapContours),
        "showMapLabels" to JsonPrimitive(showMapLabels),
        "autoShowPoiCategoriesJson" to JsonPrimitive(autoShowPoiCategoriesJson),
        "autoShowPoiRadiusMeters" to JsonPrimitive(autoShowPoiRadiusMeters),
        "poiCacheMaxMb" to JsonPrimitive(poiCacheMaxMb),
        "poiOfflineDownloadRadiusKm" to JsonPrimitive(poiOfflineDownloadRadiusKm),
        "maintenanceNotificationsEnabled" to JsonPrimitive(maintenanceNotificationsEnabled),
        "notificationsOnlyWhenAppOpen" to JsonPrimitive(notificationsOnlyWhenAppOpen),
        "maintenanceTaskSnoozeUntilJson" to JsonPrimitive(maintenanceTaskSnoozeUntilJson)
    ).filterKeys { it in SettingsSyncMerge.SYNCED_SETTINGS_KEYS }

    fun applySyncedSettings(values: Map<String, JsonElement>) {
        isApplyingRemoteSync = true
        try {
            val editor = prefs.edit()
            values.forEach { (key, element) ->
                if (key !in SettingsSyncMerge.SYNCED_SETTINGS_KEYS) return@forEach
                val primitive = element as? JsonPrimitive ?: return@forEach
                val str = primitive.takeIf { it.isString }?.contentOrNull
                val boolVal = if (!primitive.isString) primitive.booleanOrNull else null
                val intVal = if (!primitive.isString) primitive.intOrNull else null
                val floatVal = if (!primitive.isString) primitive.floatOrNull else null
                val doubleVal = if (!primitive.isString) primitive.doubleOrNull else null
                when (key) {
                    "distanceUnit" -> str?.let { editor.putString(key, DistanceUnit.fromCode(it).code) }
                    "speedUnit" -> str?.let { editor.putString(key, SpeedUnit.fromCode(it).code) }
                    "consumptionUnit" -> str?.let { editor.putString(key, ConsumptionUnit.fromCode(it).code) }
                    "pressureUnit" -> str?.let { editor.putString(key, PressureUnit.fromCode(it).code) }
                    "altitudeUnit" -> str?.let { editor.putString(key, AltitudeUnit.fromCode(it).code) }
                    "temperatureUnit" -> str?.let { editor.putString(key, TemperatureUnit.fromCode(it).code) }
                    "currencySymbol" -> str?.let { editor.putString(key, it.ifBlank { "€" }) }
                    "appLanguageCode" -> str?.let { editor.putString(key, it.trim().ifBlank { "en" }) }
                    "autoStartAbove5Kmh",
                    "autoStartOnBluetooth",
                    "autoSwitchCarOnAndroidAuto",
                    "autoRecordGpxOnNav",
                    "autoRecalculateRoute",
                    "autoZoomBySpeed",
                    "voiceGuidanceMuted",
                    "avoidBorderCrossings",
                    "keepScreenOnDuringRide",
                    "crashDetectionEnabled",
                    "showMapBuildings",
                    "showMapPois",
                    "showMapContours",
                    "showMapLabels",
                    "maintenanceNotificationsEnabled",
                    "notificationsOnlyWhenAppOpen" -> boolVal?.let { editor.putBoolean(key, it) }
                    "autoPauseSpeedKmh" -> doubleVal?.let { v ->
                        val safe = v.takeIf { it.isFinite() && it >= 0.0 } ?: 1.5
                        editor.putLong(key, java.lang.Double.doubleToRawLongBits(safe))
                    }
                    "autoPauseDelaySeconds" -> intVal?.let { editor.putInt(key, it.coerceIn(2, 120)) }
                    "defaultRoutingProfile" -> str?.let { editor.putString(key, it.ifBlank { "MOTO_TWISTY" }) }
                    "poiDetourThresholdMeters" -> intVal?.let { editor.putInt(key, it.coerceIn(100, 10_000)) }
                    "offTrackAlertMeters" -> intVal?.let { editor.putInt(key, it.coerceIn(15, 1000)) }
                    "themeMode" -> str?.let { editor.putString(key, ThemeMode.fromCode(it).code) }
                    "sosContactNumber",
                    "googlePlacesApiKey",
                    "openTripMapApiKey",
                    "foursquareApiKey",
                    "selectedMapSourceId",
                    "mapsforgeThemeStyleId" -> str?.let { editor.putString(key, it.trim()) }
                    "selectedMotoTypesJson",
                    "preferredRoadsJson",
                    "mapsforgeDisabledOverlaysJson",
                    "autoShowPoiCategoriesJson" -> str?.let { editor.putString(key, it.ifBlank { "[]" }) }
                    "maintenanceTaskSnoozeUntilJson" -> str?.let { editor.putString(key, it.ifBlank { "{}" }) }
                    "bluetoothBindingsJson" -> str?.let { raw ->
                        val safe = if (raw.isBlank()) {
                            "[]"
                        } else {
                            runCatching {
                                json.encodeToString(json.decodeFromString<List<BluetoothVehicleBinding>>(raw))
                            }.getOrNull()
                        }
                        if (safe != null) editor.putString(key, safe)
                    }
                    "mapColorPreset" -> str?.let { editor.putString(key, sanitizeMapColorPreset(it)) }
                    "routeLineColorHex" -> str?.let { editor.putString(key, sanitizeRouteColorHex(it)) }
                    "mapHueRotateDeg" -> floatVal?.let { editor.putFloat(key, sanitizeMapHueRotateDeg(it)) }
                    "mapSaturation" -> floatVal?.let { editor.putFloat(key, sanitizeMapSaturation(it)) }
                    "mapContrast" -> floatVal?.let { editor.putFloat(key, sanitizeMapContrast(it)) }
                    "mapBrightness" -> floatVal?.let { editor.putFloat(key, sanitizeMapBrightness(it)) }
                    "mapLabelLanguage" -> str?.let { editor.putString(key, sanitizeMapLabelLanguage(it)) }
                    "mapTextScale" -> floatVal?.let { editor.putFloat(key, sanitizeMapTextScale(it)) }
                    "mapsforgeRenderTheme" -> str?.let { editor.putString(key, sanitizeMapsforgeRenderTheme(it)) }
                    "autoShowPoiRadiusMeters" -> intVal?.let { editor.putInt(key, sanitizeAutoShowPoiRadiusMeters(it)) }
                    "poiCacheMaxMb" -> intVal?.let { editor.putInt(key, sanitizePoiCacheMaxMb(it)) }
                    "poiOfflineDownloadRadiusKm" -> intVal?.let { editor.putInt(key, sanitizePoiOfflineDownloadRadiusKm(it)) }
                }
            }
            editor.commit()
            refreshFlow()
            syncDataStore(mutableSnapshot.value)
        } finally {
            isApplyingRemoteSync = false
        }
    }

    companion object {
        const val DEFAULT_ROUTE_COLOR_HEX = "#00E5FF"
        const val DEFAULT_DVR_AUTO_STITCH_WINDOW_MIN = 120
        const val MIN_DVR_AUTO_STITCH_WINDOW_MIN = 5
        const val MAX_DVR_AUTO_STITCH_WINDOW_MIN = 720

        fun sanitizeDvrGoogleMapsTravelMode(raw: String?): String =
            if (raw?.trim()?.lowercase() == "d") "d" else "l"

        fun sanitizeBikeThemeOverride(raw: String?): String {
            val upper = raw?.trim()?.uppercase().orEmpty()
            if (upper.isEmpty() || upper == "AUTO") return "AUTO"
            return MotoThemeType.fromCode(upper)?.code ?: "AUTO"
        }
        val VALID_MAP_COLOR_PRESETS = setOf(
            "DEFAULT", "DARK_NIGHT", "HIGH_CONTRAST", "TOPO_WARM", "MOTO_AMBER", "CUSTOM"
        )
        val VALID_BUILTIN_MAPSFORGE_THEMES = setOf(
            "AUTO", "DEFAULT", "MOTORIDER", "MOTORIDER_DARK", "OSMARENDER"
        )
        val VALID_MOTO_TYPES = setOf(
            "ROAD_SPORT", "TOURING", "ADVENTURE", "ENDURO", "SCOOTER_URBAN"
        )
        private val HEX_COLOR_REGEX = Regex("^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")
        private val LANG_CODE_REGEX = Regex("^[a-zA-Z]{2,8}([-_][a-zA-Z0-9]{2,8})?$")

        fun sanitizeMapColorPreset(raw: String?): String {
            val upper = raw?.trim()?.uppercase().orEmpty()
            return if (upper in VALID_MAP_COLOR_PRESETS) upper else "DEFAULT"
        }

        fun sanitizeRouteColorHex(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            return if (HEX_COLOR_REGEX.matches(trimmed)) trimmed.uppercase() else DEFAULT_ROUTE_COLOR_HEX
        }

        fun sanitizeMapHueRotateDeg(value: Float): Float =
            if (value.isFinite()) value.coerceIn(-180f, 180f) else 0f

        fun sanitizeMapSaturation(value: Float): Float =
            if (value.isFinite()) value.coerceIn(-1f, 1f) else 0f

        fun sanitizeMapContrast(value: Float): Float =
            if (value.isFinite()) value.coerceIn(-0.5f, 0.8f) else 0f

        fun sanitizeMapBrightness(value: Float): Float =
            if (value.isFinite()) value.coerceIn(0.3f, 1.3f) else 1f

        fun sanitizeMapLabelLanguage(raw: String?): String {
            val trimmed = raw?.trim()?.lowercase().orEmpty()
            if (trimmed.isEmpty() || trimmed == "local" || trimmed == "native" || trimmed == "default") return ""
            return if (LANG_CODE_REGEX.matches(trimmed)) trimmed else ""
        }

        fun sanitizeMapTextScale(value: Float): Float =
            if (value.isFinite()) value.coerceIn(0.75f, 1.75f) else 1.0f

        fun sanitizeMapsforgeRenderTheme(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.startsWith("CUSTOM:", ignoreCase = true)) {
                val filename = trimmed.substringAfter(":").trim()
                return if (filename.isNotEmpty()) "CUSTOM:$filename" else "AUTO"
            }
            val upper = trimmed.uppercase()
            return if (upper in VALID_BUILTIN_MAPSFORGE_THEMES) upper else "AUTO"
        }

        fun parseAutoShowPoiCategories(raw: String?): Set<String> {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed == "[]") return emptySet()
            return try {
                json.decodeFromString<List<String>>(trimmed)
                    .map { it.trim().uppercase() }
                    .filter { it.isNotEmpty() }
                    .toSet()
            } catch (_: Exception) {
                emptySet()
            }
        }

        fun parseSelectedMotoTypes(raw: String?): Set<String> {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed == "[]") return emptySet()
            return try {
                json.decodeFromString<List<String>>(trimmed)
                    .map { it.trim().uppercase() }
                    .filter { it in VALID_MOTO_TYPES }
                    .toSet()
            } catch (_: Exception) {
                emptySet()
            }
        }

        fun parsePreferredRoads(rawJson: String): List<PreferredRoadSegment> {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty() || trimmed == "[]") return emptyList()
            return runCatching {
                json.decodeFromString<List<PreferredRoadSegment>>(trimmed)
            }.getOrDefault(emptyList())
        }

        fun sanitizeAutoShowPoiRadiusMeters(value: Int): Int = value.coerceIn(1_000, 25_000)

        const val MIN_POI_CACHE_MB = 16
        const val MAX_POI_CACHE_MB = 4096

        fun sanitizePoiCacheMaxMb(mb: Int): Int = mb.coerceIn(MIN_POI_CACHE_MB, MAX_POI_CACHE_MB)

        const val MIN_POI_OFFLINE_RADIUS_KM = 5
        const val MAX_POI_OFFLINE_RADIUS_KM = 250

        fun sanitizePoiOfflineDownloadRadiusKm(km: Int): Int =
            km.coerceIn(MIN_POI_OFFLINE_RADIUS_KM, MAX_POI_OFFLINE_RADIUS_KM)

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val mutableSnapshot = MutableStateFlow(SettingsSnapshot())
        val settingsFlow: StateFlow<SettingsSnapshot> = mutableSnapshot.asStateFlow()
        @Volatile var isApplyingRemoteSync = false
        private val syncStateLock = Any()
        @Volatile private var lastSyncedSettings: Map<String, JsonElement>? = null
    }
}
