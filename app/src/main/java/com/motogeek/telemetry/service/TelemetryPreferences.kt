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
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.PreferredRoadSegment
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
    val downloadsWifiOnly: Boolean = false,
    val fullOfflineMode: Boolean = false,
    val autoBackupBeforeImport: Boolean = true,
    val autoStartAbove5Kmh: Boolean = true,
    val startOnBoot: Boolean = false,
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
    val avoidBorderCrossings: Boolean = false,
    val orientationLock: OrientationLockMode = OrientationLockMode.AUTO,
    val keepScreenOnDuringRide: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.NIGHT,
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
    val lastKnownGpsLat: Double = Double.NaN,
    val lastKnownGpsLon: Double = Double.NaN
)

class TelemetryPreferences(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences("motogeek_telemetry_prefs", Context.MODE_PRIVATE)

    private fun notifyUpdated() {
        val snap = snapshot()
        mutableSnapshot.value = snap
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
                    ds[booleanPreferencesKey("fullOfflineMode")] = snap.fullOfflineMode
                    ds[booleanPreferencesKey("autoBackupBeforeImport")] = snap.autoBackupBeforeImport
                    ds[booleanPreferencesKey("autoStartAbove5Kmh")] = snap.autoStartAbove5Kmh
                    ds[booleanPreferencesKey("startOnBoot")] = snap.startOnBoot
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
                    ds[booleanPreferencesKey("avoidBorderCrossings")] = snap.avoidBorderCrossings
                    ds[stringPreferencesKey("orientationLock")] = snap.orientationLock.code
                    ds[booleanPreferencesKey("keepScreenOnDuringRide")] = snap.keepScreenOnDuringRide
                    ds[stringPreferencesKey("themeMode")] = snap.themeMode.code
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
                }
            } catch (_: Exception) {
            }
        }
    }

    var autoStartAbove5Kmh: Boolean
        get() = prefs.getBoolean("autoStartAbove5Kmh", true)
        set(value) { prefs.edit().putBoolean("autoStartAbove5Kmh", value).apply(); notifyUpdated() }

    var autoStartAbove20Kmh: Boolean
        get() = autoStartAbove5Kmh
        set(value) { autoStartAbove5Kmh = value }

    var startOnBoot: Boolean
        get() = prefs.getBoolean("startOnBoot", false)
        set(value) { prefs.edit().putBoolean("startOnBoot", value).apply(); notifyUpdated() }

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
        get() = prefs.getBoolean("downloadsWifiOnly", false)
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
        fullOfflineMode = fullOfflineMode,
        autoBackupBeforeImport = autoBackupBeforeImport,
        autoStartAbove5Kmh = autoStartAbove5Kmh,
        startOnBoot = startOnBoot,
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
        avoidBorderCrossings = avoidBorderCrossings,
        orientationLock = orientationLock,
        keepScreenOnDuringRide = keepScreenOnDuringRide,
        themeMode = themeMode,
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
        lastKnownGpsLat = lastKnownGpsLat,
        lastKnownGpsLon = lastKnownGpsLon
    )

    fun refreshFlow() {
        mutableSnapshot.value = snapshot()
    }

    companion object {
        const val DEFAULT_ROUTE_COLOR_HEX = "#00E5FF"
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
    }
}
