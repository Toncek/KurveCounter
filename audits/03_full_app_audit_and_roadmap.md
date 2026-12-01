# KurveCounter (MotoGeekTelemetry) — Full Deep Codebase & Live Emulator Audit

**Audit Date**: December 1, 2026  
**Repository**: `/home/toncek/work/projects/KurveCounter` (`com.motogeek.telemetry`, commit `b8e7c88`)  
**SDK Targets**: `minSdk = 29` (Android 10), `compileSdk = 35`, `targetSdk = 35` (Android 15)  
**Test Environment**: JVM (`./gradlew testDebugUnitTest`), Android Lint (`./gradlew lintDebug`), Instrumented & Live Interactive Testing on `emulator-5554` (`Pixel_6_API_31_Android12`, API 31, `1080x2400`, `420dpi`)

---

## 1. Executive Summary & Subsystem Scorecard

KurveCounter has evolved far beyond a lean-angle counter into an ambitious, feature-dense **offline-first motorcycle telemetry, adventure navigation, Android Auto, and AI-assisted garage management platform** (~26.5k lines of Compose UI + deep domain engines across `:app` and `:car_common`). Its core math/DSP, offline BRouter/Mapsforge stack, ApexCarbon TFT visual identity, and CRDT-inspired Drive sync show real engineering craft. However, rapid feature growth has outpaced modularization, lifecycle hardening, Play Store policy compliance, and test/localization hygiene—leaving **critical data-integrity bugs, safety-feature reliability gaps, a broken lint build, failing Room v4 migration instrumented tests, and severe UI monoliths**.

| Subsystem | Score | Rationale |
|---|---:|---|
| **Visual Design & Rider Aesthetics** | **8.0 / 10** | Crisp ApexCarbon TFT dark palette, clean Home/Analytics/Service Hub/Landscape Cockpit, readable telemetry cards. Docked for `APEX-R` speed-over-bike collision, clipped `BikeInfoScreen` 3-col labels, and `<48.dp` touch targets. |
| **Telemetry & DSP Sensor Fusion** | **7.0 / 10** | Strong `BiquadButterworthFilter`, `PocketModeCalibrator`, NaN/Infinity guards, and engaging Demo Simulator (`APEX-R`, `CIRCUIT`, `LAB`). Docked for `TelemetryForegroundService` missing `onDestroy()`, restart `locationCallback`/`sensorThread` reuse bugs, fixed 100 Hz filter assumption, and `Avg Speed = 0` in Simulator. |
| **Crash Detection & Auto-SOS** | **3.0 / 10** | **Critical safety gap**: 30s SOS countdown runs *only* inside `NavigationMapScreen` UI composition (dead when locked/backgrounded/on Cockpit); `SEND_SMS` is never requested at runtime; `CrashDetector` never expires stale impacts `< 10 km/h`. |
| **Offline Maps, Routing & POIs** | **6.5 / 10** | Impressive offline stack (MapLibre + Mapsforge loopback server + BRouter `.rd5` + worthy-POI circular detours + border detector). Docked for 4-mirror Overpass hammering, bulk OSM raster scraping, `MapsforgeTileServer` custom-theme traversal/lock/no shutdown, `VoiceNavigationSpeaker` missing audio focus, and small-loop detour collapse. |
| **Garage, Maintenance & AI Import** | **7.5 / 10** | `+ LOG SERVICE` multi-task checklist, inline `(i)` repair guides, `GuidedImportPlanner`, and `ServiceTaskDeduplicator` are standout features. Docked for `BACKLOG-007` used-bike baseline gap, tutorial failing to auto-suggest `MT-09` template, and non-transactional `REPLACE` deletes. |
| **Room Persistence & Cloud Sync** | **4.5 / 10** | CRDT logical-clock sync design is thoughtful, *but* `insertRideSession` (`REPLACE`) cascade-deletes trackpoints/corners on flush/stop, `cloud_sync_state` stores 1 Hz trackpoints in one SQLite row (`CursorWindow` >2 MB crash risk), strict column-set equality bricks cross-version sync, and `MIGRATION_3_4` breaks instrumented tests. |
| **UI Architecture & Performance** | **4.0 / 10** | `NavigationMapScreen.kt` (8,271 lines) and `MainViewModel.kt` (1,506 lines) are extreme monoliths. Logcat proved ART JIT allocates **5–14 MB** per monolithic composable; `CockpitScreen` recomposes root at 60fps; `MapLibre` hits `Surface` buffer errors on dispose. |
| **Localization (`EN` / `SK` / `TH`)** | **4.5 / 10** | `EN` and `SK` are polished across phone screens (though `values-sk/strings.xml:85` fails `lintDebug`). **Thai (`TH`) is half-finished**: 1,008 `tr(en, sk)` + 314 `isSk` sites fall back to English, `locales_config.xml` & `car_common` omit `th`, and 4 screens show stale `"EN ▸ SK"` / `"SK ▸ EN"` toggles. |
| **Build, Security & Play Policy** | **3.5 / 10** | Strong `network_security_config.xml` (loopback-only cleartext) and AA host allowlist, *but* `release` disables R8 (`isMinifyEnabled = false`), embeds `debugKeystoreBase64` in Gradle, silently signs `release` with debug key, exposes plaintext API keys/SOS in `allowBackup="true"`, and declares unrequested `SEND_SMS`/`ACCESS_BACKGROUND_LOCATION`. |
| **Testing & Documentation** | **5.5 / 10** | 156 passing JVM unit tests covering domain math/parsers/sync/detours, *but* 2/14 instrumented tests fail on v4 migration, 0 Compose UI tests exist, 0 tests cover `MainViewModel`/Services/Workers/Drive/`KurveCarAppService`, and `README.md`/`MASTER_SPEC_AND_PLAN.md` are stale. |

---

## 2. Build, Automated Test, Lint & Live Emulator Verification Matrix

| Check / Flow | Command / Scope | Observed Result |
|---|---|---|
| **JVM Unit Tests** | `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 && ./gradlew testDebugUnitTest` | **PASSED** — `:app` 151 tests (10 files, 7.78s) + `:car_common` 5 tests (1 file, 0.04s) = **156/156 passed, 0 failed/skipped**. |
| **Android Lint** | `./gradlew lintDebug` | **FAILED (exit 1)** — `:app`: **1 Error**, 174 Warnings, 7 Info (182 total); `:car_common`: 0 Errors, 2 Warnings. Blocking error: `StringFormatInvalid` at `values-sk/strings.xml:85` (`100% Cesta`). |
| **Debug APK Build** | `./gradlew assembleDebug` | **PASSED** — `app/build/outputs/apk/debug/app-debug.apk` = **127 MB** (`129,998,924` bytes, 638 files; ~49 MB `libmaplibre.so` across 4 ABIs, ~75 MB `classes*.dex`). |
| **Instrumented Tests** | `ANDROID_SERIAL=emulator-5554 ./gradlew connectedDebugAndroidTest` | **FAILED (exit 1)** — **12/14 passed, 2 failed** (`DeepFunctionalInstrumentedTest.testRoomMigrations1To2And2To3` and `GarageSyncStoreTest.schemaTwoMigrationPreservesGarage` fail with `IllegalStateException: A migration from 1/2 to 4 was required but not found`). |
| **Cold Start & Onboarding** | `pm clear` + `am start -W -n com.motogeek.telemetry/.MainActivity` | **1161 ms** cold start (`TotalTime: 1161`, `WaitTime: 1163`). Location permission dialog, 3-language picker (`EN`/`SK`/`TH`), and 2-step motorcycle setup tested end-to-end. |
| **Live Map & Offline** | Bratislava GPS (`17.1077, 48.1486`), MapLibre, Switcher, Tools, Route Planner, Offline Maps, Nearby Trips | MapLibre tiles & GPS dot rendered cleanly; auto-downloaded `E15_N45.rd5` routing data & prefetched **1,970 POIs** (6 categories). Visual clipping found on Route Planner (`"GPS Sta"`) and Offline Maps (`"Routing .rd!"`). |
| **Live Cockpit Simulator** | `APEX-R`, `CIRCUIT`, `LAB`, Landscape rotation | 60fps needle & G-circle worked smoothly (`50°` lean, `98–136 km/h`, `81/100` score, `15 °/s`), **0 crashes**. Found `APEX-R` speed overlapping bike graphic and `Avg Speed = 0 km/h` in Sim. |
| **Garage, Service & Settings** | Service Hub, `+ LOG SERVICE` checklist, Bike Info, Drawer, Analytics, History, Fuel, Settings, Diagnostics | Clean visuals & hardware sensor detection (`Goldfish` Accel/Gyro/Baro `AVAILABLE`). Caught `BikeInfoScreen` 3-col label wrapping, ellipsized TopAppBar, and stale `EN ▸ SK` buttons. |
| **Runtime SK / TH Switch** | Top-bar language toggle `EN -> SK -> TH -> EN` | Instant switch without crash. `SK` rendered cleanly; `TH` left Home/Service/Map chips mostly English (`SK ▸ EN` button on Service Hub). |
| **Memory & Frame Health** | `dumpsys meminfo` & `dumpsys gfxinfo` | **TOTAL PSS: 204,319 KB** (~200 MB; Native 57.7 MB, Dalvik 27.0 MB, RSS 326.8 MB). **gfxinfo**: 6,321 frames, 2,615 janky (41.37% on SwiftShader), 50th `20ms`, 90th `32ms`, 95th `42ms`, 99th `97ms`. |
| **Logcat Hygiene** | `adb -s emulator-5554 logcat -d` (393 app lines) | **0 FATAL exceptions, 0 ANRs**. Logged `Choreographer: Skipped 72 frames` / `35 frames`, **5–14 MB ART JIT allocations** per monolithic composable, and `Surface: freeAllBuffers` / `getSlotFromBufferLocked` errors on MapLibre dispose. |

---

## 3. The Good

1. **Cohesive Dark Motorsport Aesthetic (`ApexCarbon TFT`)**: Across Home, Cockpit (especially **Landscape Cockpit**), Analytics, Ride History, Fuel, Diagnostics, and Service Hub, the contrast, color coding (amber/cyan/emerald/crimson), and typography are highly legible and purpose-built for motorcycle dashboards.
2. **Rich Domain Engineering & Math Hygiene**:
   - DSP classes (`MotorcycleSensorFusionEngine.kt`, `BiquadButterworthFilter.kt`, `ThreeAxisButterworthFilter.kt`, `PocketModeCalibrator.kt`, `GpxTelemetryCodec.kt`) consistently guard outputs with `.takeIf { it.isFinite() }` and `coerceIn(...)`, disable XXE in XML parsers (`GpxTelemetryCodec.kt:163-165`, `OfflineMapManager.kt:3361`), and correctly compute Butterworth `Q = 1/sqrt(2)` (`BiquadButterworthFilter.kt:34`).
   - `CarNavigationHelpers.kt:17-31, 276-315` cleanly implements `CarFrameThrottlePolicy` and `CarTemplateSignature` distance bucketing so Android Auto templates stay within Google's refresh quota.
3. **Standout Motorcycle Workshop & AI Features**:
   - The `+ LOG SERVICE` multi-task checklist (`MaintenanceServiceScreen.kt`, `ServiceChecklistCatalog.kt`) with inspection-vs-replacement sub-actions, inline `(i)` repair guides & torque specs, `ServiceTaskDeduplicator.kt`, and `GuidedImportPlanner.kt` genuinely solves real rider pain points.
   - `MotorcycleTemplateCatalog.kt` provides rich factory schedules and technical specs across 6 templates.
4. **Offline-First Navigation Capabilities**:
   - Combining MapLibre vector rendering, a loopback-bound `MapsforgeTileServer` (`127.0.0.1` ephemeral port + `ResumableFileDownloader` `If-Range`/416/magic-byte checks), offline BRouter `.rd5` routing (`RouteTerrainClassifier`), `BorderCrossingDetector` polygon checks, and offline POI extraction (`MapsforgePoiExtractor`, `VectorPackPoiExtractor`) delivers true off-grid utility.
5. **Strong Baseline Network & Auto Security Boundaries**:
   - `network_security_config.xml:1-8` blocks global cleartext HTTP while allowing `127.0.0.1`/`localhost` only; `KurveCarAppService.kt:74-83` gates `ALLOW_ALL_HOSTS_VALIDATOR` to `FLAG_DEBUGGABLE` and enforces Gearhead/AAOS SHA-256 allowlists in release; `FileProvider` is non-exported and scoped to private paths; `OsmFreeSearchClient` upgrades `http://` POI URLs to `https://` (`:3739`).
6. **Clean Bilingual `EN` / `SK` Experience & Extensive Domain Unit Tests**:
   - Live emulator testing in `SK` confirmed natural, polished Slovak translations across Home and core flows, backed by 156 fast passing JVM unit tests (`NavigationAndVehicleFeaturesTest.kt` at 4,033 lines, `GuidedImportTest.kt`, `MaintenanceTaskDeduplicationTest.kt`, etc.).

---

## 4. The Bad

### A. Critical Data Integrity, Sync & Persistence Bugs
1. **`insertRideSession` `OnConflictStrategy.REPLACE` Cascade-Deletes Trackpoints & Corners (`P0`)**:
   - `MotoGeekDao.kt:48-49` marks `insertRideSession` with `OnConflictStrategy.REPLACE`. Both `TelemetryForegroundService.flushBuffersToDatabase()` (`:739`) and `stopRide()` (`:851`) call `insertRideSession(RideSessionEntity(rideId = activeRideId, ...))` *after* inserting `TelemetryTrackPointEntity` and `CornerEventEntity` rows. SQLite `REPLACE` performs `DELETE + INSERT`, triggering `ForeignKey.CASCADE` and silently wiping flushed trackpoints/corners before `stopRide()` queries them (`:881`)!
2. **`GarageSyncStore` `CursorWindow` >2 MB Crash & Strict Column-Set Equality (`P0`)**:
   - `GarageSyncStore.kt:24, 45, 117` serializes all `telemetry_track_points` (recorded at ~1 Hz) inside a single `cloud_sync_state.stateJson` SQLite row; growing ride history past ~2 MB will crash `SELECT stateJson` with `SQLiteBlobTooBigException` (plus heap OOM in `DriveSyncManager.kt:68-73`).
   - `GarageSyncStore.kt:141-144` enforces `row.fields.keys == expected.keys`, permanently bricking sync (`DriveSyncPhase.ERROR`) whenever two devices run different DB schema versions.
3. **Non-Transactional Destructive Restore & Silent Snapshot Failure (`P0`)**:
   - `ImportExportManager.kt:50-75, 635-638` swallows exceptions in `savePreRestoreSnapshot()` and calls `repository.deleteAllMotorcycles()` *before* validating/parsing JSON in `restoreLastSafetySnapshot()` and without Room `@Transaction` in `RestoreMode.REPLACE`, `selectActiveMotorcycle` (`MotoGeekRepository.kt:20-23`), or `deduplicateMaintenanceTasksForBike` (`:112-133`).
   - `executeGuidedImport` (`ImportExportManager.kt:281`) hardcodes `accumulatedTrackedKm = 0.0` for restored bikes, and Format B/C schedule-only AI imports overwrite `technicalSpecsJson` with `"{}"` (`:882-885`).
4. **Sync Edge Bugs (`P1`)**:
   - `GoogleAuthManager.hasDriveAccess()` (`:66-67`) is a stub (`account != null`) without checking `DriveScopes.DRIVE_APPDATA`.
   - `DriveSyncScheduler.kt:41, 50` passes `afterCurrent = true` on every DB invalidation, **bypassing `autoSyncGarageAndRoutes = false`**, and `syncNow()` uses `ExistingWorkPolicy.REPLACE` (`:76`), aborting active uploads.
   - `GoogleDriveBackupManager.kt:110-247` swallows Drive REST failures and falls back to SAF (risking stale local restores after `deleteAllMotorcycles()`).
   - `GarageSyncDocument.kt:108-127` overwrites local pre-link edits on shared natural IDs (`HOME_WAYPOINT_ID`, `STD_*`) and drops offline `accumulatedTrackedKm` on first link.
5. **Broken Room v4 Instrumented Migration Tests (`P0`)**:
   - `DeepFunctionalInstrumentedTest.kt:157-160, 199-202` and `GarageSyncStoreTest.kt:159-160` omit `MIGRATION_3_4`, failing immediately on `emulator-5554` (`A migration from 1/2 to 4 was required`).
6. **`BACKLOG-007` Used-Bike Baseline Still Unresolved (`P1`)**:
   - `MaintenanceEvaluator.kt:116-126` triggers 1,000 km break-in and `0.0` baseline whenever `lastLog == null`, even for used bikes with `baseOdometerKm > 0`. Plus `taskLogs` sorts by `odometerAtServiceKm` before `performedAtIsoDate` (`:104-107`), allowing older mileage logs to shadow newer `0 km` time-only logs, and `MaintenanceCheckWorker.kt:117` uses `bikeName.hashCode()` for notification IDs.

### B. Safety, Background Services, DSP & BLE Bugs
7. **Auto-SOS Countdown Only Exists Inside `NavigationMapScreen` (`P0`)**:
   - `TelemetryForegroundService.kt:584-586` only updates `crashDetectedEpochMs`; the 30s countdown `LaunchedEffect` lives solely in `NavigationMapScreen.kt:2817-2849`. If the screen is locked, backgrounded, or on Cockpit/Garage, **no alarm sounds and no SOS SMS is ever sent**.
   - `SEND_SMS` is never requested at runtime (`MainActivity.kt:436-452`), `MainViewModel.kt:1486` uses deprecated `SmsManager.getDefault()` with no `sentIntent` confirmation, and `ACTION_SENDTO` requires manual tap.
   - `CrashDetector.kt:47-52` never resets stale impacts if speed stays `< 10 km/h` (triggering false SOS 30+ min later when stopping) and freezes if GPS drops out (`lastGpsSpeedMs` never decays in `MotorcycleSensorFusionEngine.kt:153-204`).
8. **`TelemetryForegroundService` Lifecycle, WakeLock & Restart Bugs (`P0/P1`)**:
   - Missing `onDestroy()` override (`TelemetryForegroundService.kt:45-966`) leaks `WakeLock`, `ImuSensorThread`, `SensorEventListener`, and `LocationCallback` if stopped externally or by OS.
   - `locationCallback` (`lateinit`) and async `sensorThread.quitSafely()` cause quick ride restarts on the same Service instance to skip GPS & IMU registration (`:340-341`).
   - `startRide()` (`:262-335`) inserts a ghost `RideSessionEntity` *before* verifying FGS `startForeground()` succeeds.
   - `WakeLock` expires after 4 hours without renewal (`:413`), overwrites prior locks, and calls `release()` without `try/catch`; `TelemetryPreferences(this)` is re-instantiated at 100 Hz (`:524, 576`); `AUTO_START_SPEED_THRESHOLD_KMH = 20.0` contradicts `autoStartAbove5Kmh` (`TelemetryPreferences.kt:170`).
9. **API 35 `dataSync` Timeout & Un-cancellable Downloads (`P1`)**:
   - `BackgroundDownloadService.kt:42-112` lacks `onTimeout(startId, fgsType)` required for API 35's 6-hour `dataSync` quota, and `cancelAll()` cannot abort blocking `OkHttp` reads in `ResumableFileDownloader.kt:109-215`. `NetworkPolicyGuard` is only checked at `enqueue()`, and `ResumableFileDownloader` lacks `callTimeout` and `Content-Range` start-offset verification.
10. **`BootCompletedReceiver` Android 14/15 & CE-Storage Crash (`P1`)**:
    - `BootCompletedReceiver.kt:19-70` accesses CE-encrypted prefs/Room during `ACTION_LOCKED_BOOT_COMPLETED` (`IllegalStateException`) and silently swallows `ForegroundServiceStartNotAllowedException` for `startOnBoot` `location` FGS.
11. **BLE Scanning Leaks & GATT Race (`P1`)**:
    - `BleTelemetryManager.kt:79-238` runs infinite unfiltered BLE scans (`ScanCallback` leaked on repeat starts, never stopped on coordinator teardown), races `writeDescriptor` + `writeCharacteristic` without waiting for `onDescriptorWrite`, loops reconnects on `STATE_DISCONNECTED`, uses unsynchronized `obdBuffer` dropping partial frames, and gives zero feedback when Map Tools invokes `startScanning()` without `BLUETOOTH_SCAN`/`CONNECT`.
12. **DSP Fixed-100Hz Filter & GPX Synthetic Lean (`P1/P2`)**:
    - `BiquadButterworthFilter` hardcodes `100.0 Hz` regardless of actual device sensor cadence (`50–400 Hz`).

### C. Maps, Tile Server, Routing, Voice & Android Auto Bugs
13. **Overpass / Photon / OSM Tile Policy Violations (`P0`)**:
    - `OsmFreeSearchClient.kt:2416-2479` fires **4 parallel POSTs** to Overpass mirrors per query (`downloadAreaPois` bursts up to **60 concurrent Overpass requests** and **45 unthrottled Photon requests**), risking IP bans; `nominatimMutex` is instance-local and uses wall-clock `currentTimeMillis()`.
    - `OfflineMapManager.kt:1497-1510` bulk-downloads `tile.openstreetmap.org` (`maxTilesCap = 1800`, 4 concurrent), violating OSMF Tile Usage Policy.
14. **`MapsforgeTileServer` Path Traversal, Global Lock & Leak (`P0/P1`)**:
    - `MapsforgeTileServer.kt:200-204` constructs `File(dir, requested.removePrefix("CUSTOM:"))` without `..`/`/` sanitization (path traversal); wraps `executeJob` + PNG compression in a single global `renderLock` (`:516-545`) stalling 7 of 8 workers; never drains HTTP headers (causing TCP RST); caches `404`/empty tiles for 24h (`:554`); and `shutdown()` is never called anywhere (and doesn't shut down `workerPool`).
15. **`VoiceNavigationSpeaker` Missing Audio Focus & Leak (`P0`)**:
    - `VoiceNavigationSpeaker.kt:10-61` never requests `AudioFocusRequest` (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`), drops cold-start prompts when `isReady == false`, re-reads `TelemetryPreferences` on every `speak()`, and `shutdown()` is never called.
16. **BRouter Concurrency, Chord Chunking & Circular Detour Flaws (`P1`)**:
    - `BrouterRoutingEngine.kt:1446, 1626-1669` allows `Semaphore(2)` concurrent engines (60–150 MB each -> OOM risk), never calls `engine.terminate()` on coroutine cancellation, places blind 120 km chord chunk points (`:1675-1705`), and ignores `lookups.dat` download failures (`:1268`).
    - `RoundtripPlannerEngine.kt:2171-2391` orders circular detour POIs by global nearest polyline index (causing figure-8 criss-crosses near start/finish), drops shaping points within `3.0 km` (collapsing 20–30 km loops!), skips post-detour `LoopOverlapAnalyzer` check, and falsely rejects scenic POIs containing substrings like `"atm"` (*Atmosphere*) or `"hospital"` (*Hospitality*).
    - `ActiveNavigationController.kt:342-370` scans the entire polyline on circular routes (risking premature jump to finish) and stalls if a shifted waypoint stays `> 45 m` off-route.
    - `OfflineMapManager.kt:527` checks `"MAPSFORGE"` instead of `"MAPSFORGE_MAP"` (`:874`), breaking offline auto-fallback, and `awaitNativePackDownload()` (`:2576`) treats user pause as success.
17. **Android Auto (`car_common`) Compatibility & Performance (`P1`)**:
    - `minCarApiLevel = 7` excludes all API 1–6 head units; `hosts_allowlist.xml` includes AOSP debug key in release and omits `R.array.hosts_allowlist_sample`; `CarMapRenderer.kt:105, 563` copies `TextureView.getBitmap()` on `Main` and tries `TYPE_APPLICATION_OVERLAY` blindly.

### D. Live Visual, UX, Navigation & Lint Bugs
18. **Android Lint Failing on `main` (`P0`)**:
    - `app/src/main/res/values-sk/strings.xml:85`: `<string name="nav_strict_road_badge">100% Cesta</string>` triggers `[StringFormatInvalid]` Error (breaking `./gradlew lintDebug`). Plus 34 `UnusedResources` (e.g., `nav_fuel`), 26 `DefaultLocale` `String.format` bugs, and 8 `ObsoleteSdkInt` warnings.
19. **Verified Emulator Visual & UX Defects**:
    - **Cockpit `APEX-R`**: Digital speed readout (`0` / `98 km/h`) draws **directly on top of the leaning bike icon** (`16_cockpit_idle.png`, `17_cockpit_sim_apex.png`), and `Avg Speed` stays `0 km/h` during Demo Simulator (`17_cockpit_sim_apex.png`, `20_cockpit_landscape.png`).
    - **Onboarding Dialog & Tutorial**: Welcome modal still says **"Welcome to MotoGeek Telemetry"** and tells users to **"Go to the Garage tab"** (tab is named `Vehicle`) (`03_welcome_dialog.png`); Step 2 clips clipboard/parse buttons behind the sticky footer (`05_setup_step2.png`); entering `Yamaha MT-09` leaves `No scheduled maintenance tasks yet` instead of auto-suggesting the built-in `MT-09` template (`06_setup_review.png`); Home card renders `"0 • 0 CC • YAMAHA"` when year/CC are blank (`07_home.png`).
    - **`BikeInfoScreen` (`23_vehicle_bike_info.png`)**: Title ellipsizes (`"Bike Profile & Tor..."`) and 3-column text fields wrap mid-word (`"Displace\nment (cc)"`, `"Currenc\ny"`) at staggered box heights.
    - **`RoutePlannerScreen` (`12_route_planner.png`) & `OfflineMapManagerScreen` (`13_offline_maps.png`)**: `"GPS Start"` clips to `"GPS Sta"`; `"Routing .rd5: 0 KB"` clips to `"Routing .rd!"`; `.take(40)` silently hides countries beyond index 39 (`OfflineMapManagerScreen.kt:1136`); `NavigationMapScreen` lacks `BackHandler` for open sheets.
    - **`MaintenanceServiceScreen` (`21_service_hub.png`) & `MotoGeekDrawerSheet` (`24_drawer.png`)**: Title wraps to 2 lines; `Drawer` subtitle clips `"NAV"`; drawer selection fails to highlight `"history?rideId=..."` and `"garage"`/`"cloud_backup"` aliases; Cockpit Back button (`MainActivity.kt:281`) drops saved tab state.
    - **`UnitFormatter` Bypass & Currency Leaks**: Only 3 of 15+ screens honor `UnitFormatter` (12+ hardcode `km/h`, `L/100`, `°C`, `PSI`); `GuidedImportDialog.kt:749, 909` hardcodes `" €"`.
    - **Glove-Unfriendly Touch Targets & Accessibility**: 30+ controls are `<48.dp` (`22.dp` Peak Reset in Cockpit; `24–38.dp` close/clear/search buttons in Map); **166** icons pass `contentDescription = null` (including actionable close/delete `IconButton`s).

---

## 5. The Ugly

1. **Extreme UI & ViewModel Monoliths (Causing 5–14 MB ART JIT Spikes & Recomposition Storms)**:
   - `NavigationMapScreen.kt` is **8,271 lines** (root composable = **2,865 lines**, **18 `collectAsState`**, **70+ `remember` states**, `MapTopOverlays` = **877 lines with 45+ parameters**). Logcat captured ART JIT allocating **9.9 MB + 9.3 MB + 9.8 MB** to compile `MapTopOverlays` alone, **14 MB + 13 MB** for `CockpitScreen` (which runs 4 `animateFloatAsState` + `liveTelemetryState` at root, recomposing at 60fps), and **11 MB** for `RoutePlannerScreen$4`.
   - `MainViewModel.kt` (1,506 lines) acts as a zero-DI God class exposing `repository`, `googleDriveBackupManager`, and `importExportManager` directly to UI screens while embedding pure domain calculators (`RiderAnalyticsCalculator`).
   - `KurveMapLibreView.kt` (1,947 lines) double-destroys `MapView`, leaks 5 listeners, ignores `onLowMemory()`, and triggers `Surface: freeAllBuffers: 1 buffers were freed while being dequeued!` in logcat on every map exit.
2. **Half-Baked Thai (`TH`) Localization**:
   - The app advertises **🇹🇭 ไทย (Thai)** in the very first onboarding screen (`02_onboarding.png`), yet **1,008 `tr(en, sk)`** calls, **121 `.pick(en, sk)`** calls, **314 `isSk`** binary checks, `MaintenanceCheckWorker`, and `car_common` silently fall back to **English** (only `1` `tr(en, sk, th)` and `1` `.pick(en, sk, th)` exist!).
   - `res/xml/locales_config.xml` omits `th`, and 4 screens (`DashboardScreen`, `MaintenanceServiceScreen`, `OfflineBackupScreen`, `TelemetryHistoryScreen`) still show **`"EN ▸ SK"` / `"SK ▸ EN"`** buttons (rendering `"SK ▸ EN"` when Thai is active, as seen in `34_service_th.png`).
3. **Play Store & Security Rejection Landmines**:
   - `app/build.gradle.kts` sets **`isMinifyEnabled = false`** in `release`, embeds **`debugKeystoreBase64`** in VCS, writes `debug.keystore` during Gradle configuration, and **silently signs `release` builds with the public debug keystore** when env vars are missing! Meanwhile `proguard-rules.pro` lacks keep rules for `btools`, `org.mapsforge`, and `.car`.
   - `AndroidManifest.xml` declares **`SEND_SMS`** and **`ACCESS_BACKGROUND_LOCATION`** without runtime request flows or Play-mandated prominent disclosures, sets **`allowBackup="true"`** backing up plaintext API keys & SOS phone numbers, and enables **`largeHeap="true"`** while `OfflineMapManagerScreen` / `LogsScreen` run disk scans and formatter allocations on the Main thread.
4. **Room Governance Debt**:
   - `exportSchema = false` (`MotoGeekDatabase.kt:29`), empty `catch (_: Exception)` around `ALTER TABLE` migrations, `.fallbackToDestructiveMigrationOnDowngrade()` (wipes entire garage on downgrade!), and 127 MB bloated debug APK (4 MapLibre ABIs uncompressed + unshrunk deps).

---

## 6. How It Can Be Better — Feature & UX Tips

### Quick Wins (High Impact, Low Effort)
1. **Fix `APEX-R` Speedometer Placement**: Move the digital speed readout (`98 km/h`) above the arc or into a dedicated bottom pill so it never obscures the leaning motorcycle graphic, and compute `Avg Speed` in `RideSimulatorEngine` (`16–20`).
2. **Smart Template Matching in Onboarding**: When the user types `"Yamaha"` + `"MT-09"` in Step 1 (`AddMotorcycleTutorialDialog`), auto-suggest applying the built-in `MT-09` factory template (specs, torques, and maintenance schedule) instead of starting with 0 tasks! Also hide `"0 • 0 CC"` when year/cc are `0`, update `"MotoGeek Telemetry"` / `"Garage tab"` strings to `KurveCounter` / `Vehicle`, and fix `BikeInfoScreen` 3-column labels.
3. **Clean Up TopAppBars & Touch Targets**: Replace 4 screens' stale `"EN ▸ SK"` buttons with the unified flag+code chip or move language toggle solely to Settings/Drawer so screen titles (`Bike Profile & Torques`, `Maintenance Service Hub`) never wrap or ellipsize. Bump Cockpit/Map controls to `>= 48.dp`.

### Rider-First UX & Glove Mode
4. **Dedicated "Glove / Riding Lock" Mode**: While moving (`> 10 km/h`), auto-simplify Cockpit & Map overlays into oversized `56.dp+` high-contrast tiles (Next Turn, Speed, Lean, One-Tap Hazard/Gas/Coffee) and lock non-essential settings/drawer clutter.
5. **Quick Fuel & Tire Pressure Widget / Shortcut**: A 2-tap "+ Quick Fuel" sheet (liters, total cost, full-tank toggle, auto-prefilled odometer) and pre-ride cold tire pressure badge (`F 2.5 / R 2.9 bar`) right on Home & Cockpit.
6. **Cornering & Lean Feedback**: Add numeric G rings (`0.5G`, `1.0G`, `1.5G`) to `CIRCUIT` G-circle, live peak/current numeric badges + Y-axis scale to `LAB` sparklines, and optional subtle audio/TTS corner-score chime or lean-limit alert (configurable threshold, e.g., `45°`) for track/canyon riders.

### Navigation & Adventure Upgrades
7. **Worthy-POI & Roadbook Polish**: Replace geometric chord chunking with BRouter road-snapped checkpoints; add "Skip Next Waypoint" / "Recalculate" hardware-button action (`KeyEventMapper`) for handlebar controllers; add **Elevation & Twistiness Preview** bar before starting any generated `Nearby Trips` loop.
8. **Offline Pack UX**: Show clear region/country size + disk space check *before* downloading `.map` / vector / `.rd5` packs, and allow queuing & cancelling individual regions cleanly with mid-flight Wi-Fi/offline policy enforcement.

### Safety, Telemetry & Garage Intelligence
9. **Fail-Safe Crash/SOS Architecture**: Run the 30s SOS countdown in `TelemetryForegroundService` with full-screen high-priority alarm, loud audio + vibration, **live GPS link + What3Words/PlusCode**, and either verified runtime `SEND_SMS` disclosure or an explicit **Emergency Call / Share Intent + Webhook** option (making Play Store compliance much smoother).
10. **Service Interval & AI Manual Enhancements**: Add **Cost Forecasting** ("Next 5,000 km estimated maintenance: ~€280 — Oil + Chain due soon"), **Tire Wear Tracker** (front/rear tire life km & installation odometer), and **One-Click AI Prompt + Schema Validator** that shows a live diff preview of torques/intervals before applying.

---

## 7. Prioritized Repair & Improvement Backlog (`BACKLOG-023` – `BACKLOG-044`)

### `[P0 — Release, Safety, Policy & Data Integrity Blockers]`
- **`BACKLOG-023` Fix `lintDebug` Error & Unused/Locale Lint Hygiene** — Fix unescaped `%` in `app/src/main/res/values-sk/strings.xml:85` (`100%% Cesta` or `formatted="false"`), pass `Locale.US` to `String.format` calls (`DefaultLocale` x26), remove/wire 34 `UnusedResources`, and clean `ObsoleteSdkInt` x8.
- **`BACKLOG-024` Fix `insertRideSession` `REPLACE` Cascade Wipe & Add Room `@Transaction` Wrappers** — Add `@Update updateRideSession` (stop using `REPLACE` in `TelemetryForegroundService.flushBuffersToDatabase`/`stopRide`); remove `REPLACE` cascade hazard from `insertMotorcycle`; wrap `RestoreMode.REPLACE`, `restoreLastSafetySnapshot` (validate JSON *before* `deleteAllMotorcycles`), `selectActiveMotorcycle`, `deduplicateMaintenanceTasksForBike`, and `ImportExportManager` imports in `@Transaction`/`withTransaction`.
- **`BACKLOG-025` Fix `MIGRATION_3_4` Instrumented Tests & Enable Room `exportSchema = true`** — Update `DeepFunctionalInstrumentedTest` and `GarageSyncStoreTest` to add `MIGRATION_3_4`, test `1->2->3->4` migrations with `MigrationTestHelper`, set `exportSchema = true` + `room.schemaLocation`, remove swallowed migration `try/catch` and `.fallbackToDestructiveMigrationOnDowngrade()`, and add indices/FKs for `NavigationEntities` & log tables.
- **`BACKLOG-026` Harden `GarageSyncStore` (`CursorWindow` Limit & Cross-Version Compatibility)** — Stop storing 1 Hz `telemetry_track_points` inside single-row `cloud_sync_state.stateJson` (move immutable ride telemetry blobs to per-ride chunked Drive files); replace strict `row.fields.keys == expected.keys` equality with forward/backward-compatible column projection; preserve local `accumulatedTrackedKm` and pre-link edits on first link.
- **`BACKLOG-027` Move Auto-SOS Countdown to Service & Fix `CrashDetector` Hazards** — Move 30s countdown + loud alarm/full-screen notification into `TelemetryForegroundService`; unconditionally expire `impactDetectedAtMs` after 60s regardless of speed; filter sustained impact energy/post-impact tilt; decay stale `lastGpsSpeedMs` to `0` after >10s GPS loss; guard blank `sosContactNumber`.
- **`BACKLOG-028` Fix `TelemetryForegroundService` Lifecycle Leaks & Ride-Restart Bugs** — Override `onDestroy()` to unregister sensors, quit `ImuSensorThread`, remove `LocationCallback`, cancel jobs, and release `WakeLock`; fix `locationCallback`/`sensorThread` reuse bug on quick ride restart; insert `RideSessionEntity` only *after* `startForeground()` succeeds; renew/safe-release 4h `WakeLock`; cache `TelemetryPreferences` outside 100 Hz callbacks.
- **`BACKLOG-029` Fix Overpass/Photon/OSM-Tile Policy Violations & `VoiceNavigationSpeaker` Audio Focus** — Replace 4-mirror parallel `executeOverpassParallelRace` with sequential failover + `Semaphore(1)` throttling; make `nominatimMutex` companion-level with `elapsedRealtime()`; rate-limit Photon; remove bulk `tile.openstreetmap.org` scraping; add `AudioFocusRequest` + cold-start queue + `shutdown()` to `VoiceNavigationSpeaker`.
- **`BACKLOG-030` Harden Release Signing, Enable R8/ProGuard & Resolve Play Restricted Permissions** — Remove inline `debugKeystoreBase64` and silent `release` debug-signing fallback from `app/build.gradle.kts`; enable `isMinifyEnabled = true` + `isShrinkResources = true` with complete `proguard-rules.pro` (`btools.**`, `org.mapsforge.**`, `com.motogeek.telemetry.car.**`); resolve `SEND_SMS` and `ACCESS_BACKGROUND_LOCATION` (remove unused/undisclosed permissions or add compliant runtime flows + prominent disclosures).

### `[P1 — High-Priority Stability, Performance, Localization & Architecture]`
- **`BACKLOG-031` Fix `MapsforgeTileServer` Security, Global Lock & Lifecycle** — Sanitize `CUSTOM:` theme filenames against `..`/`/`; drain HTTP headers; return `400` on invalid coords and `no-store` on errors; remove global `renderLock` bottleneck; shut down `workerPool` and `themeFutures` in `shutdown()` and wire into app/manager teardown.
- **`BACKLOG-032` Fix `BackgroundDownloadService` API 35 `onTimeout()`, Cancel & `BootCompletedReceiver`** — Override `onTimeout(startId, fgsType)` for API 35 `dataSync`; wire `invokeOnCancellation { call.cancel() }` + `callTimeout` + `Content-Range` offset validation in `ResumableFileDownloader`; monitor `NetworkCallback` mid-flight; guard `LOCKED_BOOT_COMPLETED` CE-storage crash and replace boot FGS start with notification.
- **`BACKLOG-033` Harden `BleTelemetryManager` Scanning, GATT Queue & Permissions** — Add `ScanFilter`/`ScanSettings` + scan timeout; prevent `ScanCallback` leaks; decouple `stopScanning()` from `disconnectObd2()`; serialize GATT descriptor/characteristic writes; synchronize `obdBuffer`; prompt for `BLUETOOTH_SCAN`/`CONNECT` from Map Tools.
- **`BACKLOG-034` Fix BRouter Concurrency/Cancellation, Circular Detours & `OfflineMapManager` Bugs** — Reduce BRouter concurrency to `Semaphore(1)` and call `engine.terminate()` on cancel; fix `RoundtripPlannerEngine` circular index ambiguity, small-loop `3.0 km` shaping-point collapse, post-detour overlap check, and `"atm"` substring false positives; fix `"MAPSFORGE"` -> `"MAPSFORGE_MAP"` (`OfflineMapManager.kt:527`) and `awaitNativePackDownload()` pause handling.
- **`BACKLOG-035` Fix `KurveMapLibreView` Surface/Listener Leaks & Offload GeoJSON** — Prevent double `onDestroy()`, remove all 5 map listeners on dispose, guard `getMapAsync`, wire `onLowMemory()`, and build GeoJSON on `Dispatchers.Default` (eliminating `Surface: freeAllBuffers` logcat errors).
- **`BACKLOG-036` Complete `BACKLOG-007` Used-Bike Baseline, Sync Scheduler & Backup Security** — Anchor `lastLog == null` to `baseOdometerKm` for used bikes in `MaintenanceEvaluator` and fix `timeProgress`/`0 km` log sorting + `bike.id.hashCode()` notifications; honor `autoSyncGarageAndRoutes = false` in `DriveSyncScheduler`, implement real `hasDriveAccess()`, preserve `accumulatedTrackedKm`/`technicalSpecsJson` on import, surface Drive errors instead of silent SAF fallback, and exclude sensitive prefs/sync state from `allowBackup`/`data_extraction_rules.xml`.
- **`BACKLOG-037` Complete Thai (`th`) Localization Parity & Unify Language Toggles** — Add `<locale android:name="th" />` to `locales_config.xml`; add `car_common/values-th/strings.xml` + `"th"` support in `KurveCarAppService` & `MaintenanceCheckWorker`; migrate 1,008 `tr(en,sk)`, 121 `.pick(en,sk)`, and 314 `isSk` sites to `strings.xml`/3-arg `tr`; fix 4 screens' stale `"EN ▸ SK"`/`"SK ▸ EN"` buttons; upgrade `locales_config` + `ControllerContext`.
- **`BACKLOG-038` Decompose UI/VM Monoliths & Fix Cockpit / Map Recomposition Storms** — Split `NavigationMapScreen.kt` (8,271 lines) into focused screen/overlay/sheet modules (collapsing `MapTopOverlays`'s 45+ params into state objects so ART JIT stops allocating 5–14 MB); defer `CockpitScreen` 60fps `State` reads to leaf `Canvas`/Text lambdas; extract `RiderAnalyticsCalculator` & repository facade out of `MainViewModel.kt`; cache `Canvas` `Path`/`Paint`/`Brush` objects.

### `[P2 — UX Polish, Visual Defects, Units & Android Auto]`
- **`BACKLOG-039` Fix Verified Visual, Onboarding & Navigation Bugs** — Fix `APEX-R` speed overlapping bike graphic and `Avg Speed = 0` in Simulator; fix `"MotoGeek Telemetry"` / `"Garage tab"` onboarding text, Step 2 button clipping, auto-suggesting matching factory template (`MT-09`) on Step 1 Make/Model, and `"0 • 0 CC"` home display; fix `BikeInfoScreen` 3-col label wrapping/ellipsized title, `RoutePlannerScreen` `"GPS Sta"` clipping, `OfflineMapManagerScreen` `"Routing .rd5"` clipping + `.take(40)`, `ServiceHub` 2-line title wrap, `Drawer` subtitle clipping & selection matching (`history?rideId=`, `garage`, `cloud_backup`), Cockpit back-state preservation, and `NavigationMapScreen` `BackHandler`.
- **`BACKLOG-040` Enforce `UnitFormatter`, Unified Currency & `>= 48.dp` Glove Touch Targets** — Apply `UnitFormatter` across all remaining 12+ screens; unify fallback to `settings.currencySymbol` (fix `GuidedImportDialog` hardcoded `" €"`); enlarge `<48.dp` Cockpit/Map/Service buttons to `>= 48.dp`; add localized `contentDescription` to 166 `null` icons; move `OfflineMapManagerScreen`/`LogsScreen` disk I/O & `DateTimeFormatter` out of composition.
- **`BACKLOG-041` Improve Android Auto Compatibility & Rendering** — Evaluate lowering `minCarApiLevel` (`< 7`) with a `NavigationTemplate` fallback; merge `androidx.car.app.R.array.hosts_allowlist_sample` (drop debug hash from release); fix `CarMapRenderer` main-thread `getBitmap()` and blind `TYPE_APPLICATION_OVERLAY` check.

### `[P3 — Tooling, CI, Tests & Documentation]`
- **`BACKLOG-042` Upgrade Gradle/Kotlin/AGP/Auth Toolchain & Harden CI** — Upgrade AGP (`8.4.1` -> `8.7+`), Kotlin `2.x` + Compose plugin, Gradle Java Toolchain, and migrate deprecated `GoogleSignIn` to Credential Manager + `AuthorizationClient`; add `compileDebugAndroidTestKotlin` to `ci.yml`, `bundleRelease` (`.aab`) support to `build-apk.yml`, validate `retention_days`, and pin GitHub Actions to SHAs.
- **`BACKLOG-043` Expand Automated Test Suite** — Add Compose UI smoke tests, `MainViewModel` / `ActiveNavigationController` / `TelemetryForegroundService` / `MaintenanceCheckWorker` / `MapsforgeTileServer` / `DriveSyncManager` tests, and `androidx.car.app:app-testing` tests for `KurveCarAppService`.
- **`BACKLOG-044` Sync Project Documentation & Clean Root Artifacts** — Update `README.md`, `docs/MASTER_SPEC_AND_PLAN.md`, and `docs/GOOGLE_ACCOUNT_SYNC.md` for Room schema v4 (14 entities), EN/SK/TH, Adventure Navigation, and Android Auto; remove stale `build_output.log` and duplicate `:app` Car manifest entries.

---

## 8. Post-Fix Verification Summary (Commits `bfc6adc` .. `e8ab4bc`)

Following the baseline audit at `b8e7c88` (documented in `e38f35b`), remediation waves addressed the `P0`/`P1`/`P2`/`P3` findings across persistence/Room migrations, cloud sync schema projection & chunking, service-side Auto-SOS & FGS lifecycle safety, downloader `onTimeout` & boot/BLE hardening, OSM/Overpass/Photon throttling, `MapsforgeTileServer` & `KurveMapLibreView` hardening, `CockpitScreen` / `MapTopOverlays` performance & overlap fixes, onboarding smart templates, Thai (`th`) parity, Android Auto hardening, and CI/manifest cleanup.

### Before vs. After Metrics (Verified After Final Code Edit `e8ab4bc`)

| Check | Baseline (`b8e7c88`) | Post-Fix (`e8ab4bc`) | Status |
|---|---|---|---|
| `./gradlew testDebugUnitTest` | `156/156` pass (`:app` 151, `:car_common` 5) | `171/171` pass (`:app` 166, `:car_common` 5, 0 fail, 0 skip) | **PASS (+15 tests)** |
| `./gradlew lintDebug` | **FAIL** — `1` Error (`values-sk/strings.xml:85`), `176` Warnings/Info (`:app` 174 W + 7 I, `:car_common` 2 W) | **PASS** — `0` Errors, `142` total (`:app` 133 W + 7 I, `:car_common` 2 W) | **PASS (-1 Error, -39 W)** |
| `./gradlew assembleDebug` | Pass (`129,998,924` bytes) | Pass (`132,464,984` bytes) | **PASS** |
| `./gradlew assembleRelease` | Not built cleanly under CI keystore rules | Pass (`109,392,099` bytes `app-release.apk`) | **PASS** |
| `./gradlew connectedDebugAndroidTest` (`emulator-5554`) | `12/14` pass (`2` v4 migration failures) | **`14/14` pass** (0 fail, 0 skip, including `MIGRATION_3_4` & `GarageSyncStoreTest`) | **PASS (14/14)** |
| Cold Start (`am start -W`, `Pixel_6_API_31_Android12`) | `1161 ms` | `1434 ms` | Observed |
| Memory (`dumpsys meminfo`) | `TOTAL PSS: 204,319 KB` | `TOTAL PSS: 166,829 KB` (`-18.3%`) | **Improved** |
| Rendering (`dumpsys gfxinfo`, SwiftShader AVD) | `6,321` frames, `41.37%` janky | `626` frames, `23.80%` janky (`50th gpu = 11ms`) | **Improved** |
| Logcat runtime errors | `Surface: freeAllBuffers` x5, `MapTopOverlays` (`9.9 MB`) & `CockpitScreen` (`14 MB`) JIT warnings | `0` `FATAL`, `0` `ANR`, `0` `Surface: freeAllBuffers`, `0` `MapTopOverlays`/`CockpitScreen` JIT warnings | **Clean** |

### Live Emulator Visual Re-Verification (`emulator-5554`)
Inspected post-fix screenshots confirming UI/UX repairs:
- **Onboarding & Smart Template**: `Welcome to KurveCounter` + `Vehicle` copy, unclipped Step 2 footer, `Yamaha MT-09 / Tracer 9` 1-tap built-in template suggestion banner, `New Motorcycle Schedule Baseline` banner matching `NEW • 0 km` pill.
- **Home (`EN` & `TH`)**: `890 CC • YAMAHA` omits `0 • 0 CC` when year is unset; Thai mode translates card labels, health status, quick actions, and bottom navigation cleanly.
- **Cockpit (`APEX-R` Demo Simulator)**: Digital speed readout (`122 km/h`) sits cleanly below the lean gauge without obscuring the bike graphic; `Avg Speed` updates live (`139 km/h`).
- **Vehicle, Service Hub, Planner, Offline Maps & Diagnostics**: Concise `Bike Profile`, `Service Hub`, and `Offline OSM Maps` titles, unified flag language chips (EN/SK/TH), `Routing .rd5: 124.8 MB` & `GPS Start` chips unclipped via `FlowRow`, and `0.00 G` (no `-0.00 G`) on `Sensor Diagnostics & About`.

### Remaining / Deferred Items (Explicitly Left Open)
- **`BACKLOG-030` (partial)**: Release R8 (`isMinifyEnabled = true`) & Play Console prominent disclosure dialogs for `ACCESS_BACKGROUND_LOCATION`.
- **`BACKLOG-037` / `BACKLOG-038` / `BACKLOG-040` (partial)**: Remaining secondary-screen `tr(en,sk)` / `UnitFormatter` sweeps and full decomposition of `NavigationMapScreen.kt` / `MainViewModel.kt`.
- **`BACKLOG-042` / `BACKLOG-043` / `BACKLOG-044` (partial)**: AGP/Kotlin `2.x`/Credential Manager major toolchain upgrade, Compose UI / `KurveCarAppService` car-testing / `MapsforgeTileServer` unit tests, and `docs/MASTER_SPEC_AND_PLAN.md` sync.
