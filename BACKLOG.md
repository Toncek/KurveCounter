# KurveCounter (MotoGeekTelemetry) — Prioritized Engineering & Localization Backlog

**Last Updated**: December 17, 2026  
**Audit Sources**:
- [01 — Missing Features, Bugs, Architecture & Test Gaps](audits/01_missing_features_and_bugs_audit.md)
- [02 — Slovak (`sk`) Translation & Localization Gaps](audits/02_slovak_localization_audit.md)
- [03 — Full Deep Codebase & Live Emulator Audit](audits/03_full_app_audit_and_roadmap.md)
- [V-Strom 650 DVR Post-Implementation Audit V2](file:///home/toncek/work/projects/moto-dvr/docs/AUDIT_V2.md) (`CHG-001`–`CHG-034`, `192.168.1.106:5555`)

---

## Recently Completed

- [x] **TASK-MAINT-HUB-01 — Interactive `+ LOG SERVICE` Checklist, Sub-Actions, Task Notes Column, `(i)` Repair Guide & Overdue Auto-Clear**
  - **Implemented**: Overhauled `MaintenanceServiceScreen.kt`, added `ServiceChecklistCatalog.kt`, extended `ServiceChecklistItem` in `ServiceLogEntity.kt`, updated `MaintenanceEvaluator.kt` to match checklist task completions, fixed `"Vytite"` typo and added extended EN/SK Repair Guides in `MotorcycleTemplateCatalog.kt`, and localized `MaintenanceServiceScreen.kt` 100% EN/SK.
  - **Verified**: `./gradlew testDebugUnitTest` including `ServiceChecklistAndMaintenanceTest.kt`.
- [x] **TASK-GUIDED-IMPORT-01 — Non-Destructive Guided JSON Import (`mybikes-export-*.json`, KurveCounter Backups & AI Schedules)**
  - **Implemented**: Added `GuidedImportPlanner.kt` and `GuidedImportDialog.kt`; implemented `analyzeJsonString`, `analyzeJsonFile`, and non-destructive `executeGuidedImport` in `ImportExportManager.kt`; fixed `RestoreMode.MERGE` and Formats B/C `insertMotorcycle` (`REPLACE`) cascade deletion risk (now uses `updateMotorcycle`) and added `serviceLogs` / global `logId` collision deduplication; wired SAF file picker + Guided Import modal in `OfflineBackupScreen.kt` (localized EN/SK + Replace/Snapshot confirmation dialogs) and `BikeInfoScreen.kt`.
  - **Verified**: `./gradlew testDebugUnitTest` including `GuidedImportTest.kt` against real `mybikes-export-2026-11-16T12-15-04.json`.
- [x] **TASK-RIDE-HISTORY-GPX-01 — GPX 1.1 Export/Import, CSV Export Fix, Trajectory Heatmap Zoom/Sync, Telemetry History UX & Rider Analytics**
  - **Implemented**: Implemented GPX 1.1 standard export and import (`exportRideAsGpx`, `importRideFromGpxFile`) with `<trkpt>` extensions (lean, speed, g-force, altitude) and `<wpt>` corner apex pins (`sym=Flag, Blue/Red`); fixed `exportRideAsCsv` infinite Flow hang using direct list queries; enhanced `TelemetryForegroundService` with periodic uncommitted buffer flushes, lifecycle stop flush, and GPS accuracy/bearing filtering; upgraded `RideTrajectoryHeatmapCanvas` with pan/zoom gestures, corner pin overlays, lean-colored path segments, and bidirectional telemetry slider sync; streamlined `TelemetryHistoryScreen` with a single top bar, `BackHandler`, and localized empty state; integrated `RiderAnalyticsCalculator` and `DashboardScreen` analytical cards for lean angle distributions, cornering stats, and ride metrics.
  - **Verified**: `./gradlew testDebugUnitTest` including `RideHistoryGpxAndAnalyticsTest.kt`.
- [x] **TASK-SERVICE-DEDUP-01 — Maintenance Task Deduplication, Canonical Normalization & Service Log Remapping**
  - **Implemented**: Added `ServiceTaskDeduplicator.kt` with fuzzy & accent-insensitive title matching against `ServiceChecklistCatalog.kt` across EN and SK locales; added `MotoGeekRepository.deduplicateMaintenanceTasksForBike` to merge duplicate maintenance task entities into primary canonical tasks and remap all associated `serviceLogs`; integrated automated deduplication into Guided JSON Import, `MainViewModel`, and `MaintenanceServiceScreen` (`ServiceHub`).
  - **Verified**: `./gradlew testDebugUnitTest` including `MaintenanceTaskDeduplicationTest.kt`.

---

## `[P0 - Release Blockers & Data Integrity]`

### `BACKLOG-001` Fix `exportRideAsCsv` Infinite Flow Hang *(Completed in `TASK-RIDE-HISTORY-GPX-01`)*
- **Audit Ref**: `01 §1.1`
- **Files to Modify**: `app/src/main/java/com/motogeek/telemetry/domain/maintenance/ImportExportManager.kt`
- **Acceptance Criteria**:
  - [x] Replace `.collect { ... }` on `repository.getTelemetryTrackPointsForRide(rideId)` with `repository.getTelemetryTrackPointsListForRide(rideId)` in `exportRideAsCsv` (#L605).
  - [x] Unit test verifies `exportRideAsCsv` terminates cleanly, closes output stream, and writes all expected trackpoint CSV rows.

### `BACKLOG-002` Complete Room `@Transaction` Wrappers & Format A Single-Bike Target Override *(Partially Completed in `TASK-GUIDED-IMPORT-01` & Release Pass)*
- **Audit Ref**: `01 §1.2`
- **Files to Modify**:
  - `app/src/main/java/com/motogeek/telemetry/data/local/MotoGeekDao.kt`
  - `app/src/main/java/com/motogeek/telemetry/data/local/MotoGeekRepository.kt`
  - `app/src/main/java/com/motogeek/telemetry/domain/maintenance/ImportExportManager.kt`
- **Acceptance Criteria**:
  - [x] In `MERGE` restore and AI manual import onto an existing motorcycle, use `updateMotorcycle` instead of `OnConflictStrategy.REPLACE` `insertMotorcycle`.
  - [x] Add service-log duplicate detection during `MERGE` (verified in `GuidedImportTest`).
  - [x] Honor `targetMotorcycleId` when calling `importFromJsonString` non-guided on Format A single-bike payloads.
  - [ ] Wrap full replace/merge database mutations in Room `@Transaction`.

### `BACKLOG-003` Fix `MIGRATION_1_2` Missing `app_logs` Table (v1 -> v2 Upgrade Crash) *(Partially Completed)*
- **Audit Ref**: `01 §1.3`
- **Files to Modify**: `app/src/main/java/com/motogeek/telemetry/data/local/MotoGeekDatabase.kt`
- **Acceptance Criteria**:
  - [x] Add `CREATE TABLE IF NOT EXISTS app_logs (...)` and `CREATE INDEX IF NOT EXISTS index_app_logs_motorcycleId` inside `MIGRATION_1_2`.
  - [ ] Enable `exportSchema = true` (configuring Room schema output directory) and verify v1->v2 migration integrity with a test.

### `BACKLOG-004` Fix Dead `"CALIBRATE"` Odometer Button in `BikeInfoScreen` *(Completed)*
- **Audit Ref**: `01 §1.4`
- **Files to Modify**: `app/src/main/java/com/motogeek/telemetry/ui/BikeInfoScreen.kt`
- **Acceptance Criteria**:
  - [x] Clicking `"CALIBRATE"` opens an odometer calibration dialog prompting the rider for a new dashboard reading instead of calling `viewModel.updateActiveBikeOdometer(it.totalOdometerKm)`.
  - [x] Entered reading calls `viewModel.updateActiveBikeOdometer(parsedKm)` and updates the displayed total odometer and offset immediately.

---

## `[P1 - High-Priority Functionality, Stability & Logic]`

### `BACKLOG-005` Fix Android 10–15 Boot Auto-Start & Foreground Service Crash Guards *(Completed)*
- **Audit Ref**: `01 §2.1`
- **Files to Modify**:
  - `app/src/main/AndroidManifest.xml`
  - `app/src/main/java/com/motogeek/telemetry/service/BootCompletedReceiver.kt`
  - `app/src/main/java/com/motogeek/telemetry/MainActivity.kt`
  - `app/src/main/java/com/motogeek/telemetry/ui/CockpitScreen.kt`
- **Acceptance Criteria**:
  - [x] Declare `ACCESS_BACKGROUND_LOCATION` in `AndroidManifest.xml` (or update boot flow to respect OS FGS background-launch exemptions cleanly with user rationale prompt in Settings/Cockpit).
  - [x] Wrap all `startForegroundService` / `startService` calls in `MainActivity` and `CockpitScreen` (`startRideService`, `stopRideService`, `ACTION_CALIBRATE_ZERO`) with `ForegroundServiceStartNotAllowedException` / `IllegalStateException` guards.

### `BACKLOG-006` Fix `TelemetryHistoryScreen` Double TopAppBar, System Back & Empty State *(Completed in `TASK-RIDE-HISTORY-GPX-01`)*
- **Audit Ref**: `01 §2.2`
- **Files to Modify**: `app/src/main/java/com/motogeek/telemetry/ui/TelemetryHistoryScreen.kt`, `app/src/main/java/com/motogeek/telemetry/MainActivity.kt`
- **Acceptance Criteria**:
  - [x] Remove double `TopAppBar` stacking when `selectedRide != null` (either suppress `MainActivity` bar for ride details or remove nested bar cleanly).
  - [x] Add `BackHandler(enabled = selectedRide != null) { selectedRide = null }`.
  - [x] Display localized empty-state card when no rides are recorded.

### `BACKLOG-007` Fix `MaintenanceEvaluator` Break-In Progress, Used-Bike Baseline & Date Formats *(Partially Completed)*
- **Audit Ref**: `01 §2.3`
- **Files to Modify**: `app/src/main/java/com/motogeek/telemetry/domain/maintenance/MaintenanceEvaluator.kt`, `app/src/test/java/com/motogeek/telemetry/DomainLogicTest.kt`
- **Acceptance Criteria**:
  - [x] Evaluate `firstBreakInAtKm != null && lastLog == null` branch before `intervalKm` when computing `kmProgress`.
  - [ ] Anchor first due mileage to `motorcycle.baseOdometerKm` when `lastLog == null` for used motorcycles registered above 0 km (and skip 1,000 km break-in warning if `baseOdometerKm` already passed break-in).
  - [x] Support `yyyy.MM.dd` and `yyyy/MM/dd` in `SUPPORTED_FORMATTERS`.

### `BACKLOG-008` Fix `MainViewModel` Quick Service, New-Bike Tasks, Full-Tank Fuel & TCO Ownership Distance *(Completed)*
- **Audit Ref**: `01 §2.4`
- **Files to Modify**: `app/src/main/java/com/motogeek/telemetry/ui/MainViewModel.kt`, `app/src/main/java/com/motogeek/telemetry/domain/maintenance/MotorcycleTemplateCatalog.kt`
- **Acceptance Criteria**:
  - [x] `addNewMotorcycle` seeds default factory tasks localized to `_appLanguage.value.code`.
  - [x] `applyTemplate` regenerates maintenance tasks using `MotorcycleTemplateCatalog.buildStandardMaintenanceTasks(specs, _appLanguage.value.code)`.
  - [x] `logQuickServiceByCategory` maps standard categories deterministically (never orphan random UUID for standard items).
  - [x] `fuelEconomyStats` accumulates partial fill-ups into full-tank segments (`FuelLogEntity.isFullTank`).
  - [x] `tcoStats` calculates `costPerKm` using owner-ridden distance (`(totalOdometerKm - baseOdometerKm).coerceAtLeast(accumulatedTrackedKm)`), not prior owners' odometer.

### `BACKLOG-009` Complete `MotorcycleTemplateCatalog` Full Technical Specs Across All 6 Templates *(Completed)*
- **Audit Ref**: `01 §2.5`
- **Files to Modify**: `app/src/main/java/com/motogeek/telemetry/domain/maintenance/MotorcycleTemplateCatalog.kt`
- **Acceptance Criteria**:
  - [x] Pass `mt09`'s complete `technicalSpecs` into `buildStandardMaintenanceTasks(...)` instead of the partial 7-field DTO.
  - [x] Populate full torques, fluid capacities, spark plug, valve clearance, and tire sizes across `cb650r`, `r1250gs`, `ktm890`, `z900`, and `universal`.

### `BACKLOG-010` Fix DSP Butterworth Cutoff Math, GPS Yaw Rate Link & Barometer-Less Altitude Filter *(Completed)*
- **Audit Ref**: `01 §2.6`
- **Files to Modify**:
  - `app/src/main/java/com/motogeek/telemetry/domain/dsp/BiquadButterworthFilter.kt`
  - `app/src/main/java/com/motogeek/telemetry/domain/dsp/MotorcycleSensorFusionEngine.kt`
  - `app/src/main/java/com/motogeek/telemetry/service/TelemetryForegroundService.kt`
- **Acceptance Criteria**:
  - [x] Fix `omega = 2.0 * PI * (cutoffHz / sampleRateHz)` in `BiquadButterworthFilter` and add frequency-response unit test.
  - [x] Compute real GPS heading yaw rate (`deg/sec`) from consecutive GPS bearings for `PocketModeCalibrator`.
  - [x] Increase GPS-only altitude deadband/smoothing ($\ge 5\text{--}8\text{ m}$ + EMA) when barometer sensor is absent.

### `BACKLOG-011` Add Delete Confirmations & Snapshot Restore Alert Guards Across Garage Screens *(Completed)*
- **Audit Ref**: `01 §2.7`
- **Files to Modify**: `FuelScreen.kt`, `PartsScreen.kt`, `RemindersScreen.kt`, `LogsScreen.kt`, `OfflineBackupScreen.kt`
- **Acceptance Criteria**:
  - [x] Add confirmation dialogs (or Undo snackbar) before deleting fuel logs, part logs, reminders, or clearing activity logs.
  - [x] Require confirmation dialog before `"Undo Last Replace (Restore Safety Snapshot)"` overwrites local data.

### `BACKLOG-012` Wire Live Cockpit Metrics, No-Bike Warning Banner & Landscape Mode Selector *(Completed)*
- **Audit Ref**: `01 §2.8`
- **Files to Modify**: `app/src/main/java/com/motogeek/telemetry/ui/CockpitScreen.kt`, `app/src/main/java/com/motogeek/telemetry/service/LiveTelemetryState.kt`
- **Acceptance Criteria**:
  - [x] Replace hardcoded `"N/A"` stubs in `CircuitLayout` (#L621–L622) with real live/latest corner score and roll-rate values from telemetry state.
  - [x] Display localized banner prompting bike selection when `activeBike == null`.
  - [x] Expose layout switcher (`APEX-R`, `CIRCUIT`, `LAB`) and auto-start/boot toggles in landscape orientation cleanly.

---

## `[P1 - Complete Slovak (sk) Localization]`

### `BACKLOG-013` Localize Priority Telemetry & Analytics Screens (`CockpitScreen`, `DashboardScreen`, `TelemetryHistoryScreen`) *(Completed)*
- **Audit Ref**: `02 §2.1, §2.2, §2.3`
- **Files to Modify**: `CockpitScreen.kt`, `DashboardScreen.kt`, `TelemetryHistoryScreen.kt`
- **Acceptance Criteria**:
  - [x] Zero remaining hardcoded English user-facing strings across all 3 screens (100% wrapped in `tr(en, sk)`).
  - [x] Translate status tokens (`LOCKED`, `CALIBRATING`, `UNLOCKED`), style badges (`TOURER`, `TECHNICIAN`, `RACER`), metrics, dialogs, and accessibility labels cleanly into natural Slovak.

### `BACKLOG-014` Localize Bike Profile & Backup Screens (`BikeInfoScreen`, `OfflineBackupScreen`) *(Completed)*
- **Audit Ref**: `02 §2.4, §2.8`
- **Files to Modify**: `BikeInfoScreen.kt`, `OfflineBackupScreen.kt`, `MaintenanceDtos.kt`
- **Acceptance Criteria**:
  - [x] Wrap all >50 strings in `BikeInfoScreen` (profile form, specs, torque search, AI extractor text/buttons, template cards, 3+ dialogs, snackbars) in `tr(en, sk)`.
  - [x] Add localized torque label mapper for the 11 standard torque keys (`toConsolidatedTorqueMap(langCode)` / UI mapper while preserving zero-arg EN compatibility).
  - [x] Wrap all 30+ body, Drive card, auth/error snackbars, and restore dialog strings in `OfflineBackupScreen` in `tr(en, sk)`.

### `BACKLOG-015` Localize Garage Ledger & Utility Screens (`FuelScreen`, `PartsScreen`, `RemindersScreen`, `BikeDataExportScreen`, `LogsScreen`, `AboutAndDiagnosticsScreen`) *(Completed)*
- **Audit Ref**: `02 §2.5, §2.6, §2.7, §2.9, §2.10, §2.11`
- **Files to Modify**: `FuelScreen.kt`, `PartsScreen.kt`, `RemindersScreen.kt`, `BikeDataExportScreen.kt`, `LogsScreen.kt`, `AboutAndDiagnosticsScreen.kt`
- **Acceptance Criteria**:
  - [x] Replace every hardcoded English title, label, placeholder, filter chip, snackbar, empty state, and dialog in all 6 screens with `tr(en, sk)`.

### `BACKLOG-016` Localize Home Remaining Strings, Reusable Components & Social Card Export *(Completed)*
- **Audit Ref**: `02 §2.12`
- **Files to Modify**: `HomeScreen.kt`, `MainActivity.kt`, `MotoGeekDrawerSheet.kt`, `ActiveBikeDropdownCard.kt`, `RideTrajectoryHeatmapCanvas.kt`, `SynchronizedTelemetryChart.kt`, `RideSocialCardGenerator.kt`
- **Acceptance Criteria**:
  - [x] Translate remaining `HomeScreen` mini-KPIs/units/LIVE badge/icons, `ActiveBikeDropdownCard` & Sync dialog, heatmap/chart overlays, `MainActivity` `"Back"`/`"Menu"`, and drawer jargon (`Maintenance & Service`).
  - [x] Pass `AppLang` into `RideSocialCardGenerator.generateAndSaveCard(...)` to render Slovak labels (`VZDIALENOSŤ`, `MAX NÁKLON (Ľ|P)`, `ZÁKRUTY`, `ŠTÝL`, `PRIEM. SKÓRE`, etc.).

### `BACKLOG-017` Localize Background Services, Notifications, Domain Exports, Activity Logs & Android Resources *(Completed)*
- **Audit Ref**: `02 §1, §3`
- **Files to Modify**:
  - `service/TelemetryForegroundService.kt`, `worker/MaintenanceCheckWorker.kt`
  - `domain/maintenance/ImportExportManager.kt`, `domain/backup/GoogleDriveBackupManager.kt`
  - `ui/MainViewModel.kt`, `data/local/MotorcycleEntity.kt` / `ServiceLogEntity.kt`
  - `res/values/strings.xml`, new `res/values-sk/strings.xml`, new `res/xml/locales_config.xml`, `AndroidManifest.xml`
- **Acceptance Criteria**:
  - [x] Services and `MaintenanceCheckWorker` read `TelemetryPreferences(context).appLanguageCode` to render localized notification channels, titles, and bodies in EN or SK.
  - [x] HTML Digital Service Book, CSV headers/fuel details, and Share intent choosers support both EN and SK based on active `AppLang`.
  - [x] Map Google Drive errors to localized EN/SK user-facing messages; localize activity log generation and add proper Slovak pluralization helper (1 / 2–4 / 5+ forms).
  - [x] Add `res/values-sk/strings.xml` and Android 13+ `locales_config.xml`, and align `app_name` to `KurveCounter`.

---

## `[P2 - Feature Completeness, UX Polish & Component Fixes]`

### `BACKLOG-018` Fix Canvas State Mutation, Chart Gesture Conflict, Social Card Bugs & Euro Currency Hardcoding *(Completed)*
- **Audit Ref**: `01 §3.5, §3.6`
- **Files to Modify**: `RideTrajectoryHeatmapCanvas.kt`, `SynchronizedTelemetryChart.kt`, `RideSocialCardGenerator.kt`, `LogsScreen.kt`, `HomeScreen.kt`
- **Acceptance Criteria**:
  - [x] Precompute `cornerPinOffsets` outside `Canvas` draw scope in `RideTrajectoryHeatmapCanvas`; unify tap & horizontal drag gestures into a single `pointerInput` in `SynchronizedTelemetryChart`.
  - [x] Fix `RideSocialCardGenerator` blank-bike UUID fallback and preserve ride date alongside custom ride name.
  - [x] Use `activeBike.currencySymbol` instead of `"€"` in `LogsScreen`; remove unused `tasks` collection in `HomeScreen.kt:32`.

### `BACKLOG-019` Complete `RemindersScreen` Edit/DatePicker/Direct-Task Link, `Fuel`/`Parts`/`BikeInfo`/`Dashboard`/`About` Polish *(Partially Completed)*
- **Audit Ref**: `01 §3.1, §3.2, §3.3, §3.4, §3.7, §3.9`
- **Files to Modify**: `RemindersScreen.kt`, `PartsScreen.kt`, `FuelScreen.kt`, `BikeInfoScreen.kt`, `DashboardScreen.kt`, `AboutAndDiagnosticsScreen.kt`, `OfflineBackupScreen.kt`
- **Acceptance Criteria**:
  - [x] `DashboardScreen` displays `fuelStats.avgLitersPer100Km` (`avgTrailBrakingScore` card remains pending).
  - [x] `RemindersScreen` supports editing custom reminders and AutoAlert `"Service"` navigates to Maintenance Hub (Material3 DatePicker and direct due-task focus remain pending).
  - [x] `FuelScreen` validates positive liters; `BikeInfoScreen` supports Bar input in `EditTechnicalSpecsDialog` and permits deleting/resetting single bike cleanly; `AboutAndDiagnosticsScreen` distinguishes `"UNAVAILABLE"` vs `"SIMULATED"`, uses live app version, and offers `0°` calibration; `OfflineBackupScreen` shows local export/import spinner and friendly Drive errors (`PartsScreen` category selector remains pending).

### `BACKLOG-020` Sync Documentation (`MASTER_SPEC_AND_PLAN.md` & New Root `README.md`) *(Partially Completed)*
- **Audit Ref**: `01 §3.10`
- **Files to Modify**: `docs/MASTER_SPEC_AND_PLAN.md`, new `README.md`
- **Acceptance Criteria**:
  - [ ] Update `MASTER_SPEC_AND_PLAN.md` to reflect `BikeInfoScreen` owning templates & AI extractor (commit `07068e1`) and new `+ LOG SERVICE` multi-task checklist.
  - [x] Create root `README.md` with build prerequisites (JDK 17/21), architecture overview, features, and localization guide.

---

## `[P3 - Test Coverage & Build Hygiene]`

### `BACKLOG-021` Expand JVM Unit Tests & Add `androidTest` Suite *(Partially Completed)*
- **Audit Ref**: `01 §4.1`
- **Files to Modify**: New tests under `app/src/test/java/com/motogeek/telemetry/` and `app/src/androidTest/java/com/motogeek/telemetry/`
- **Acceptance Criteria**:
  - [x] Add unit tests for `ImportExportManager` (CSV/GPX/GoPro/HTML/MERGE), `BiquadButterworthFilter` cutoff response, `MotorcycleTemplateCatalog` specs, `MotorcycleSensorFusionEngine` roll/yaw metrics, and `MaintenanceEvaluator` edge cases (`BACKLOG-007`).
  - [ ] Add instrumented/Room migration test covering `MIGRATION_1_2` (`BACKLOG-003`) and basic Compose UI smoke tests.

### `BACKLOG-022` Clean Up `app/build.gradle.kts`, Deprecated Icons, Warnings & CI Config *(Completed)*
- **Audit Ref**: `01 §4.2, §4.3`
- **Files to Modify**: `app/build.gradle.kts`, `gradle/libs.versions.toml`, Compose UI icons across screens, `.github/workflows/`
- **Acceptance Criteria**:
  - [x] Remove duplicate `google-http-client-gson` and duplicate outer `dependencies` block in `app/build.gradle.kts`; centralize versions in `libs.versions.toml`; document JDK 17/21 requirement or configure Gradle Java toolchain.
  - [x] Migrate deprecated `Icons.Default.ArrowBack` to `Icons.AutoMirrored.Filled.ArrowBack` and clean up unused locals.
  - [x] Audit `.github/workflows/ci.yml` (add `lintDebug`) and verify `.github/workflows/cleanup-artifacts.yml` aligns with workspace CI policy in root `AGENTS.md`.

---

## December 1, 2026 Full Deep Audit (`BACKLOG-023` – `BACKLOG-044`)

> **Source**: [03 — Full Deep Codebase & Live Emulator Audit](audits/03_full_app_audit_and_roadmap.md)

### `[P0 - Release, Safety, Policy & Data Integrity Blockers]`

- [x] **`BACKLOG-023` Fix `lintDebug` Error & Unused/Locale Lint Hygiene**
  - **Files**: `app/src/main/res/values-sk/strings.xml`, `app/src/main/res/values/strings.xml`, `app/src/main/java/com/motogeek/telemetry/ui/*.kt`, `service/*.kt`
  - **Acceptance Criteria**: Escape `%` in `values-sk/strings.xml:85` (`nav_strict_road_badge`) so `./gradlew lintDebug` passes with 0 errors; pass `Locale.US` to `String.format` calls (`DefaultLocale`); prune or wire unused string resources (`UnusedResources`) and redundant SDK checks (`ObsoleteSdkInt`).

- [x] **`BACKLOG-024` Fix `insertRideSession` `REPLACE` Cascade Wipe & Add Room `@Transaction` Wrappers**
  - **Files**: `data/local/MotoGeekDao.kt`, `data/local/MotoGeekRepository.kt`, `service/TelemetryForegroundService.kt`, `domain/maintenance/ImportExportManager.kt`
  - **Acceptance Criteria**: Replace `OnConflictStrategy.REPLACE` calls in `TelemetryForegroundService.flushBuffersToDatabase`/`stopRide` with `@Update updateRideSession` so trackpoints/corners are never cascade-wiped; remove `REPLACE` cascade risk on `insertMotorcycle`; validate backup/snapshot JSON *before* `deleteAllMotorcycles()` and wrap multi-table mutations (`REPLACE` restore, `restoreLastSafetySnapshot`, `selectActiveMotorcycle`, `deduplicateMaintenanceTasksForBike`, GPX import) in Room `@Transaction` / `withTransaction`.

- [x] **`BACKLOG-025` Fix `MIGRATION_3_4` Instrumented Tests & Enable Room `exportSchema = true`**
  - **Files**: `data/local/MotoGeekDatabase.kt`, `data/local/NavigationEntities.kt`, `app/build.gradle.kts`, `app/src/androidTest/java/com/motogeek/telemetry/DeepFunctionalInstrumentedTest.kt`, `app/src/androidTest/java/com/motogeek/telemetry/domain/sync/GarageSyncStoreTest.kt`
  - **Acceptance Criteria**: Update instrumented migration tests to include `MIGRATION_3_4` and add a dedicated `v1->v2->v3->v4` `MigrationTestHelper` suite (`connectedDebugAndroidTest` 100% green); set `exportSchema = true` with KSP `room.schemaLocation`; remove empty `try/catch` blocks around `ALTER TABLE` and `.fallbackToDestructiveMigrationOnDowngrade()`; add FKs/composite indices on `NavigationEntities` and log tables.

- [x] **`BACKLOG-026` Harden `GarageSyncStore` (`CursorWindow` Limit & Cross-Version Compatibility)** *(Core done: multi-row chunked `cloud_sync_state` codec, `CURRENT_SYNC_SCHEMA_VERSION` column projection & strict mismatch rollback, `accumulatedTrackedKm` first-link preservation; optional per-ride Drive blob split left future)*
  - **Files**: `domain/sync/GarageSyncStore.kt`, `domain/sync/GarageSyncDocument.kt`, `domain/sync/DriveSyncManager.kt`
  - **Acceptance Criteria**: Stop storing 1 Hz `telemetry_track_points` inside single-row `cloud_sync_state.stateJson` (chunked across `cloud_sync_state` rows to prevent `SQLiteBlobTooBigException`); relax strict key equality for forward-compatible schema projection while rejecting invalid current-version columns; preserve `accumulatedTrackedKm` and pre-link local edits on first Drive link.

- [x] **`BACKLOG-027` Move Auto-SOS Countdown to Service & Fix `CrashDetector` Hazards**
  - **Files**: `service/TelemetryForegroundService.kt`, `domain/dsp/CrashDetector.kt`, `domain/dsp/MotorcycleSensorFusionEngine.kt`, `ui/NavigationMapScreen.kt`, `ui/MainViewModel.kt`, `MainActivity.kt`
  - **Acceptance Criteria**: Run the 30s SOS countdown + notification inside `TelemetryForegroundService` (works when screen is locked, backgrounded, or on Cockpit); unconditionally expire `impactDetectedAtMs` after 60s regardless of speed; decay stale `lastGpsSpeedMs` to `0` after >10s GPS loss; guard blank `sosContactNumber`; upgrade `SmsManager` usage.

- [x] **`BACKLOG-028` Fix `TelemetryForegroundService` Lifecycle Leaks & Ride-Restart Bugs**
  - **Files**: `service/TelemetryForegroundService.kt`, `service/TelemetryPreferences.kt`
  - **Acceptance Criteria**: Override `onDestroy()` to unregister `SensorEventListener`, quit `ImuSensorThread`, remove `LocationCallback`, cancel coroutines, and release `WakeLock` safely (`try/catch`); make `locationCallback` nullable and ensure `sensorThread` restarts cleanly on back-to-back rides; insert `RideSessionEntity` only *after* `startForeground()` succeeds; cache preferences outside 100 Hz callbacks.

- [x] **`BACKLOG-029` Fix Overpass/Photon/OSM-Tile Policy Violations & `VoiceNavigationSpeaker` Audio Focus**
  - **Files**: `domain/poi/OsmFreeSearchClient.kt`, `domain/maps/OfflineMapManager.kt`, `domain/navigation/VoiceNavigationSpeaker.kt`, `domain/navigation/ActiveNavigationController.kt`
  - **Acceptance Criteria**: Replace 4-mirror parallel `executeOverpassParallelRace` with sequential failover + `Semaphore(1)` throttling; make `nominatimMutex` process-wide with `SystemClock.elapsedRealtime()`; throttle Photon; remove bulk `tile.openstreetmap.org` scraping; add `AudioFocusRequest` (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`), cold-start utterance queue, and `shutdown()` cleanup in `VoiceNavigationSpeaker`.

- [ ] **`BACKLOG-030` Harden Release Signing, Enable R8/ProGuard & Resolve Play Restricted Permissions** *(Partial: added `btools`/`mapsforge`/`car` ProGuard keeps, removed `SEND_SMS`, hardened `build-apk.yml` release keystore check; R8 `isMinifyEnabled = true` and Play `ACCESS_BACKGROUND_LOCATION` disclosure UI remain open)*
  - **Files**: `app/build.gradle.kts`, `app/proguard-rules.pro`, `app/src/main/AndroidManifest.xml`, `MainActivity.kt`, `ui/SettingsScreen.kt`
  - **Acceptance Criteria**: Remove inline `debugKeystoreBase64` and silent `release` debug-signing fallback; enable `isMinifyEnabled = true` and `isShrinkResources = true` in `release` with verified keep rules (`btools.**`, `org.mapsforge.**`, `com.motogeek.telemetry.car.**`) and tightened Google client rules; remove or add Play-compliant runtime requests + prominent disclosures for `SEND_SMS` and `ACCESS_BACKGROUND_LOCATION`.

### `[P1 - High-Priority Stability, Performance, Localization & Architecture]`

- [x] **`BACKLOG-031` Fix `MapsforgeTileServer` Security, Global Lock & Lifecycle**
  - **Files**: `domain/maps/MapsforgeTileServer.kt`, `domain/maps/OfflineMapManager.kt`
  - **Acceptance Criteria**: Sanitize `CUSTOM:` theme filenames against `..`/`/`; drain HTTP request headers before closing socket; return HTTP `400` on invalid tile coords and `no-store` on error/404 responses; compress PNG outside `renderLock`; terminate `workerPool` and clear `themeFutures` in `shutdown()`, and invoke `shutdown()` on lifecycle teardown.

- [x] **`BACKLOG-032` Fix `BackgroundDownloadService` API 35 `onTimeout()`, Cancel & `BootCompletedReceiver`**
  - **Files**: `service/BackgroundDownloadService.kt`, `domain/maps/ResumableFileDownloader.kt`, `service/NetworkPolicyGuard.kt`, `service/BootCompletedReceiver.kt`
  - **Acceptance Criteria**: Implement `onTimeout(startId, fgsType)` for API 35 `dataSync` 6h quota; abort `enqueue()` if FGS start fails; wire `invokeOnCancellation { call.cancel() }`, `callTimeout`, and `Content-Range` start-offset checks in `ResumableFileDownloader`; guard `LOCKED_BOOT_COMPLETED` CE-storage access and use notification instead of background `location` FGS start on boot.

- [x] **`BACKLOG-033` Harden `BleTelemetryManager` Scanning, GATT Queue & Permissions**
  - **Files**: `domain/ble/BleTelemetryManager.kt`, `domain/navigation/KurveAppCoordinator.kt`, `ui/NavigationMapScreen.kt`
  - **Acceptance Criteria**: Add `ScanFilter`, `ScanSettings`, and scan timeout; guard duplicate `startScanning()`; decouple `stopScanning()` from `disconnectObd2()`; serialize GATT descriptor/characteristic writes via `onDescriptorWrite`; synchronize `obdBuffer` without dropping partial trailing frames; prompt for `BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT` when toggled from Map Tools.

- [x] **`BACKLOG-034` Fix BRouter Concurrency/Cancellation, Circular Detours & `OfflineMapManager` Bugs**
  - **Files**: `domain/routing/BrouterRoutingEngine.kt`, `domain/routing/RoundtripPlannerEngine.kt`, `domain/navigation/ActiveNavigationController.kt`, `domain/navigation/SmartRidingFeatures.kt`, `domain/maps/OfflineMapManager.kt`
  - **Acceptance Criteria**: Cap BRouter concurrency to `Semaphore(1)` and call `engine.terminate()` on cancel; handle `lookups.dat` failures; fix circular detour index ordering, scale the `3.0 km` shaping-drop radius for small loops, re-check `LoopOverlapAnalyzer` post-detour, replace substring `"atm"` checks with word boundaries, and guard `StopInsertionPlanner` against post-destination insertion; make `ActiveNavigationController` nearest-point scan forward-monotonic; fix `"MAPSFORGE"` -> `"MAPSFORGE_MAP"` and `awaitNativePackDownload()` pause handling.

- [x] **`BACKLOG-035` Fix `KurveMapLibreView` Surface/Listener Leaks & Offload GeoJSON**
  - **Files**: `ui/components/KurveMapLibreView.kt`
  - **Acceptance Criteria**: Prevent double `mapView.onDestroy()`, remove all 5 map listeners on dispose, guard `getMapAsync` against disposed views, wire `onLowMemory()`, offload GeoJSON string construction to `Dispatchers.Default`, and eliminate `Surface: freeAllBuffers` / `getSlotFromBufferLocked` logcat errors when leaving the map.

- [x] **`BACKLOG-036` Complete `BACKLOG-007` Used-Bike Baseline, Sync Scheduler & Backup Security**
  - **Files**: `domain/maintenance/MaintenanceEvaluator.kt`, `worker/MaintenanceCheckWorker.kt`, `domain/sync/DriveSyncScheduler.kt`, `domain/backup/GoogleAuthManager.kt`, `domain/backup/GoogleDriveBackupManager.kt`, `domain/maintenance/ImportExportManager.kt`, `app/src/main/res/xml/backup_rules.xml`, `app/src/main/res/xml/data_extraction_rules.xml`
  - **Acceptance Criteria**: Skip break-in when `baseOdometerKm >= firstBreakInAtKm` (Option A preserving `ServiceChecklistAndMaintenanceTest` invariants), fix `0 km` log sorting (`performedAtIsoDate`-first) and `bike.id.hashCode()` notifications; respect `autoSyncGarageAndRoutes = false` in `DriveSyncScheduler` and avoid `ExistingWorkPolicy.REPLACE` cancelling active uploads; implement real `hasDriveAccess()`; preserve `accumulatedTrackedKm`/`technicalSpecsJson` on import; surface Drive errors instead of silent SAF fallback; exclude sensitive prefs/sync state from cloud auto-backup.

- [ ] **`BACKLOG-037` Complete Thai (`th`) Localization Parity & Unify Language Toggles** *(Partial: added `locales_config.xml` `th`, `car_common/values-th/strings.xml`, Auto & Worker Thai, unified EN/SK/TH chips on 4 primary screens; sweeping all remaining legacy 2-arg `tr(en,sk)` / `isSk` sites remains incremental)*
  - **Files**: `app/src/main/res/xml/locales_config.xml`, `car_common/src/main/res/values-th/strings.xml`, `car_common/src/main/java/com/motogeek/telemetry/car/KurveCarAppService.kt`, `worker/MaintenanceCheckWorker.kt`, `ui/ControllerMappingScreen.kt`, `ui/*.kt`
  - **Acceptance Criteria**: Add `<locale android:name="th" />` to `locales_config.xml`; add `car_common/values-th/strings.xml` and Thai support in `KurveCarAppService` & `MaintenanceCheckWorker`; migrate 1,008 `tr(en,sk)`, 121 `.pick(en,sk)`, and 314 `isSk` sites to `strings.xml` / 3-arg `tr`; replace stale `"EN ▸ SK"`/`"SK ▸ EN"` buttons in `DashboardScreen`, `MaintenanceServiceScreen`, `OfflineBackupScreen`, and `TelemetryHistoryScreen`.

- [ ] **`BACKLOG-038` Decompose UI/VM Monoliths & Fix Cockpit / Map Recomposition Storms** *(Partial: extracted `ui/map/MapTopOverlays.kt`, deferred `CockpitScreen` lambdas + `drawWithCache`, cached chart `Canvas` resources, eliminating `MapTopOverlays`/`CockpitScreen` JIT spikes in logcat; full `NavigationMapScreen.kt` & `MainViewModel.kt` split remains)*
  - **Files**: `ui/NavigationMapScreen.kt`, `ui/CockpitScreen.kt`, `ui/MainViewModel.kt`, `ui/HomeScreen.kt`, `ui/components/SynchronizedTelemetryChart.kt`, `ui/components/RideTrajectoryHeatmapCanvas.kt`
  - **Acceptance Criteria**: Split `NavigationMapScreen.kt` (8,271 lines) into focused modules and group `MapTopOverlays`'s 45+ params into immutable state objects (eliminating 5–14 MB ART JIT spikes); defer `CockpitScreen` 60fps `State` reads to leaf lambdas; extract `RiderAnalyticsCalculator` & repository facade out of `MainViewModel.kt`; cache `Canvas` `Path`/`Paint`/`Brush` allocations outside draw scopes.

### `[P2 - UX Polish, Visual Defects, Units & Android Auto]`

- [x] **`BACKLOG-039` Fix Verified Visual, Onboarding & Navigation Bugs**
  - **Files**: `ui/CockpitScreen.kt`, `service/RideSimulatorEngine.kt`, `MainActivity.kt`, `ui/components/AddMotorcycleTutorialDialog.kt`, `ui/components/ActiveBikeDropdownCard.kt`, `ui/BikeInfoScreen.kt`, `ui/RoutePlannerScreen.kt`, `ui/OfflineMapManagerScreen.kt`, `ui/MaintenanceServiceScreen.kt`, `ui/components/MotoGeekDrawerSheet.kt`, `ui/NavigationMapScreen.kt`
  - **Acceptance Criteria**: Move `APEX-R` speed readout so it never overlaps the leaning bike graphic and populate `Avg Speed` in Simulator; update onboarding modal from `"MotoGeek Telemetry"` / `"Garage tab"` to `KurveCounter` / `Vehicle`, fix Step 2 button clipping behind footer, auto-suggest matching factory template (`MT-09`) on Step 1 Make/Model, and omit `"0 • 0 CC"` when unset; fix `BikeInfoScreen` 3-col wrapping & ellipsized title, `RoutePlannerScreen` `"GPS Start"` clipping, `OfflineMapManagerScreen` `"Routing .rd5"` clipping & `.take(40)` truncation, `ServiceHub` 2-line title wrap, `Drawer` subtitle clipping & selection matching (`history?rideId=`, `garage`, `cloud_backup`), Cockpit back-state save, and `NavigationMapScreen` `BackHandler`.

- [ ] **`BACKLOG-040` Enforce `UnitFormatter`, Unified Currency & `>= 48.dp` Glove Touch Targets** *(Partial: applied `UnitFormatter`, fixed `GuidedImportDialog` currency, enlarged Cockpit/Map targets, added icon `contentDescription` on updated screens, moved `OfflineMapManagerScreen`/`LogsScreen` disk I/O & `DateTimeFormatter` out of composition; remaining secondary screens tracked alongside `BACKLOG-037`)*
  - **Files**: `ui/*.kt`, `ui/components/GuidedImportDialog.kt`, `ui/OfflineMapManagerScreen.kt`, `ui/LogsScreen.kt`, `ui/SettingsScreen.kt`
  - **Acceptance Criteria**: Apply `UnitFormatter` across all 12+ remaining screens; fall back missing bike `currencySymbol` to `settings.currencySymbol` (fix `GuidedImportDialog` hardcoded `" €"`); enlarge `<48.dp` Cockpit/Map/Service buttons to `>= 48.dp`; add localized `contentDescription` to actionable icons; move `OfflineMapManagerScreen`/`LogsScreen` disk I/O & `DateTimeFormatter` out of composition.

- [x] **`BACKLOG-041` Improve Android Auto Compatibility & Rendering**
  - **Files**: `car_common/src/main/AndroidManifest.xml`, `car_common/src/main/res/values/hosts_allowlist.xml`, `car_common/src/main/java/com/motogeek/telemetry/car/KurveCarAppService.kt`, `CarMapRenderer.kt`
  - **Acceptance Criteria**: Include `androidx.car.app.R.array.hosts_allowlist_sample` (drop AOSP testkey from release); add Thai locale + channel reuse in `KurveCarAppService`; guard `TYPE_APPLICATION_OVERLAY` with `Settings.canDrawOverlays` in `CarMapRenderer`.

### `[P3 - Tooling, CI, Tests & Documentation]`

- [ ] **`BACKLOG-042` Upgrade Gradle/Kotlin/AGP/Auth Toolchain & Harden CI** *(Partial: added `compileDebugAndroidTestKotlin` in `.github/workflows/ci.yml` and keystore/retention checks in `build-apk.yml`; AGP/Kotlin 2.x/CredentialManager major toolchain upgrade remains open)*
  - **Files**: `gradle/libs.versions.toml`, `gradle.properties`, `app/build.gradle.kts`, `car_common/build.gradle.kts`, `domain/backup/GoogleAuthManager.kt`, `.github/workflows/*.yml`
  - **Acceptance Criteria**: Upgrade AGP (`8.4.1` -> `8.7+`), Kotlin `2.x` + Compose Compiler plugin, configure Gradle Java Toolchain, and migrate deprecated `GoogleSignIn` to Credential Manager + `AuthorizationClient`; add `compileDebugAndroidTestKotlin` to `ci.yml`, `bundleRelease` (`.aab`) option to `build-apk.yml`, validate `retention_days`, and pin GitHub Actions to commit SHAs.

- [ ] **`BACKLOG-043` Expand Automated Test Suite** *(Partial: added +15 unit tests in `GarageSyncMergeTest`, `DomainLogicTest`, `NavigationAndVehicleFeaturesTest` [171 total]; Compose UI smoke tests, `KurveCarAppService` car-testing, and `MapsforgeTileServer` unit tests remain open)*
  - **Files**: `app/src/test/`, `app/src/androidTest/`, `car_common/src/test/`
  - **Acceptance Criteria**: Add Compose UI smoke tests, `MainViewModel` / `ActiveNavigationController` / `TelemetryForegroundService` / `MaintenanceCheckWorker` / `MapsforgeTileServer` / `DriveSyncManager` unit/integration tests, and `androidx.car.app:app-testing` tests for `KurveCarAppService`.

- [ ] **`BACKLOG-044` Sync Project Documentation & Clean Root Artifacts** *(Partial: deleted root `build_output.log`, removed duplicate `:app` Car manifest entries, updated `README.md`, `docs/GOOGLE_ACCOUNT_SYNC.md`, `audits/03_full_app_audit_and_roadmap.md`, and `BACKLOG.md`; `docs/MASTER_SPEC_AND_PLAN.md` sync remains open)*
  - **Files**: `README.md`, `docs/MASTER_SPEC_AND_PLAN.md`, `docs/GOOGLE_ACCOUNT_SYNC.md`, `app/src/main/AndroidManifest.xml`, root `build_output.log`
  - **Acceptance Criteria**: Update docs to reflect Room schema v4 (14 entities), EN/SK/TH, Adventure Navigation, and Android Auto; remove stale root `build_output.log` and duplicate `:app` Car manifest entries.

- [ ] **`BACKLOG-045` `MOTO50_610EYT4GSL` (`"V-Strom 650"`) `dvrLauncher` Integration & Post-Audit Backlog (`AUDIT_V2.md`)** *(Deployed & Verified Live on `192.168.1.106:5555` & S22 — see [AUDIT_V2.md](file:///home/toncek/work/projects/moto-dvr/docs/AUDIT_V2.md))*
  - **Files**: `app/build.gradle.kts`, `app/src/dvrLauncher/`, `app/src/main/java/com/motogeek/telemetry/MainActivity.kt`, `app/src/main/java/com/motogeek/telemetry/MotoGeekApplication.kt`, `app/src/main/java/com/motogeek/telemetry/launcher/`, `app/src/main/java/com/motogeek/telemetry/domain/dsp/`, `app/src/main/java/com/motogeek/telemetry/data/local/MotoGeekDatabase.kt`, `app/src/main/java/com/motogeek/telemetry/ui/components/KurveMapLibreView.kt`, `app/src/main/java/com/motogeek/telemetry/domain/maps/MapsforgeTileServer.kt`, `app/src/main/java/com/motogeek/telemetry/domain/navigation/VoiceNavigationSpeaker.kt`, `app/src/main/java/com/motogeek/telemetry/domain/routing/RoutePlannerEngine.kt`, `app/src/main/java/com/motogeek/telemetry/domain/sync/DriveSyncManager.kt`, `app/src/main/java/com/motogeek/telemetry/domain/sync/SettingsSyncDocument.kt`, `app/src/main/java/com/motogeek/telemetry/domain/sync/DriveSyncScheduler.kt`, `app/src/main/java/com/motogeek/telemetry/service/TelemetryPreferences.kt`
  - **Verified Live (`CHG-001`–`CHG-034`):** `app-dvrLauncher-debug.apk` promoted to default Android `HOME`, whole-OS V-Strom 650 theme (`#FFD100`, Dark Mode, real `WallpaperManager` wallpaper, `"V-Strom 650"` device/BT name, TARDIS chimes, `Screen: AUTO/SUN/NIGHT`, `/product/media/bootanimation.zip` RO without root), `MemAvailable` `957 MB -> 1.14–1.46 GB` (`Kurve` `324 MB` PSS, Mapsforge 4-thread cap + `trimAllMemoryCaches`, 95s soak `PASS` at `70.0°C` peak, `0` crashes), `cam_id=0` 1080p25 `rec=1` at `6:6:6:6`, lossless `173M` `.ts -> .mp4` remux verified, `5.41 MB -> 141 KB` Drive sync (`51` synced / `16` local settings) + Thailand `178M` vector maps / `8` BRouter `.rd5` (`189M`), `MotoKeyAccessibilityService` (`capabilities=8`) + `persist.sys.line.control.type=-1`, `dmd2launcher` notification listener disallowed + optional `--disable-google-app` + `clean_sd_debian_leftovers.sh` staged (`1:1` rollback via `restore_device_defaults.sh`).
  - **Aligned Post-Audit Remaining Backlog (`AUDIT_V2.md §8`):**
    - **`[P0]` User Hardware & Storage Actions:** Run `clean_sd_debian_leftovers.sh --apply` (`823 MB` Debian ISO leftovers) and `wifi_pitstop_sync.sh --apply --prune-synced` (`17 GB` `LockVideo` archive/prune); physically inspect front camera `isVideo1Plugin=false` harness; press physical `F1`/`F2`/`F3` on `/dev/input/event0` and cut ACC ignition to verify key-off TARDIS chime + `ACTION_EMERGENCY_FLUSH`.
    - **`[P1]` Optional Optimizations:** Optional `--disable-google-app` (`~233 MB` RSS), 2-hour bench thermal soak (`bench_soak_monitor.sh --duration-sec 7200`), offline Spotify/Audioteka/Maps UI packs, and optional NetGuard local egress firewall.
    - **`[P2]` Future Enhancements:** High-endurance 128/256 GB microSD upgrade, optional 5–10 Hz BT GNSS / BLE 6-axis IMU, and remaining `KurveCounter` modularization/test debt (`BACKLOG-030`, `BACKLOG-038`, `BACKLOG-040`, `BACKLOG-042`, `BACKLOG-043`).
