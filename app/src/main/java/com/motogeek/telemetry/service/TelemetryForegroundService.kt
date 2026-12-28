package com.motogeek.telemetry.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.*
import com.motogeek.telemetry.BuildConfig
import com.motogeek.telemetry.MainActivity
import com.motogeek.telemetry.R
import com.motogeek.telemetry.data.local.CornerEventEntity
import com.motogeek.telemetry.data.local.MotoGeekDatabase
import com.motogeek.telemetry.data.local.MotoGeekRepository
import com.motogeek.telemetry.data.local.RideSessionEntity
import com.motogeek.telemetry.data.local.TelemetryTrackPointEntity
import com.motogeek.telemetry.domain.ble.BleTelemetryManager
import com.motogeek.telemetry.domain.dsp.CrashDetector
import com.motogeek.telemetry.domain.dsp.LeanAngleFilterPolicy
import com.motogeek.telemetry.domain.dsp.MotorcycleSensorFusionEngine
import com.motogeek.telemetry.domain.dsp.RideQualityFilter
import com.motogeek.telemetry.domain.dsp.SustainedPeakLeanTracker
import com.motogeek.telemetry.domain.sync.DriveSyncScheduler
import com.motogeek.telemetry.domain.telemetry.GpxTelemetryCodec
import com.motogeek.telemetry.domain.telemetry.RaceChronoTelemetryCsvCodec
import com.motogeek.telemetry.launcher.ActiveUiSurface
import com.motogeek.telemetry.launcher.DvrRecordHighlightManager
import com.motogeek.telemetry.launcher.FastResumeStateStore
import com.motogeek.telemetry.launcher.MotoKeyAccessibilityService
import com.motogeek.telemetry.launcher.OemNavBarBridge
import com.motogeek.telemetry.launcher.OemNavBarReceiver
import com.motogeek.telemetry.launcher.PowerLossRecoveryManager
import com.motogeek.telemetry.launcher.RecordHighlightDetector
import com.motogeek.telemetry.launcher.RideRecordingSnapshot
import com.motogeek.telemetry.launcher.ShutdownFlushCoordinator
import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

class TelemetryForegroundService : LifecycleService(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private var locationCallback: LocationCallback? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastWakeLockRenewMs: Long = 0L
    private var sensorThread: HandlerThread? = null
    private var sensorHandler: android.os.Handler? = null

    private lateinit var repository: MotoGeekRepository
    private lateinit var fusionEngine: MotorcycleSensorFusionEngine
    private val crashDetector = CrashDetector()

    private var accelerometer: Sensor? = null
    private var gyroscope: Sensor? = null
    private var barometer: Sensor? = null

    // Tracking
    private var activeRideId: Long = 0L
    private var motorcycleId: String = ""
    private var startTimeMs: Long = 0L
    private var accumulatedDistanceKm: Double = 0.0
    private var lastLocation: Location? = null

    private var maxSpeedKmh: Double = 0.0
    private var maxLeanLeft: Double = 0.0
    private var maxLeanRight: Double = 0.0
    private val peakLeanTracker = SustainedPeakLeanTracker()
    private val recordDetector = RecordHighlightDetector()
    @Volatile
    private var recordDetectorSeeded: Boolean = false
    private var maxBrakingG: Double = 0.0
    private var maxAccelG: Double = 0.0
    private var maxLateralG: Double = 0.0

    private val bufferLock = Any()
    private val trackPointBuffer = mutableListOf<TelemetryTrackPointEntity>()
    private val cornerEventBuffer = mutableListOf<CornerEventEntity>()
    private val sessionCorners = mutableListOf<CornerEventEntity>()

    private var smoothedBaroAltitudeMeters: Double? = null
    private var smoothedGpsAltitudeMeters: Double? = null
    private var lastReferenceAltitudeMeters: Double? = null
    private var accumulatedElevationGainMeters: Double = 0.0
    private var hasBarometerSample: Boolean = false

    private var dbFlushJob: Job? = null
    private var uiUpdateJob: Job? = null
    private var sosCountdownJob: Job? = null
    private val sosLock = Any()
    private val flushMutex = Mutex()
    private var lastActiveGpxSnapshotMs: Long = 0L
    @Volatile
    private var lastTrackPointMs: Long = 0L
    @Volatile
    private var crashLoopClearedForRide: Boolean = false
    private var accStatusObserver: ContentObserver? = null
    private var powerLossReceiver: BroadcastReceiver? = null
    private var powerLossReceiverRegistered: Boolean = false
    private var oemNavBarReceiver: OemNavBarReceiver? = null
    private var oemNavBarReceiverRegistered: Boolean = false
    private var lastAccStatus: Int = 1

    @Volatile
    private var cachedCrashDetectionEnabled: Boolean = false
    @Volatile
    private var cachedAutoStartAbove5Kmh: Boolean = true
    @Volatile
    private var cachedStartOnBoot: Boolean = false
    @Volatile
    private var cachedSosContactNumber: String = ""

    // Caching latest IMU values for passing to FusionEngine
    private var lastAccelX = 0.0
    private var lastAccelY = 0.0
    private var lastAccelZ = 0.0
    private var lastGyroX = 0.0
    private var lastGyroY = 0.0
    private var lastGyroZ = 0.0

    private var isPaused = false
    private var timePausedMs = 0L
    private var pauseStartTimeMs = 0L

    private var isMonitoringStandby = false
    private var manualLeanOffsetDeg = 0.0
    private var lastSpeedAbove5KmhMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        val db = MotoGeekDatabase.getDatabase(this)
        repository = MotoGeekRepository(db.motoGeekDao(), db)

        fusionEngine = MotorcycleSensorFusionEngine { event ->
            synchronized(bufferLock) {
                val coords = if (GpxTelemetryCodec.isValidCoordinate(event.latitude, event.longitude)) {
                    Pair(event.latitude, event.longitude)
                } else {
                    lastLocation?.let {
                        if (GpxTelemetryCodec.isValidCoordinate(it.latitude, it.longitude)) {
                            Pair(it.latitude, it.longitude)
                        } else null
                    } ?: Pair(0.0, 0.0)
                }
                val updatedEvent = event.copy(
                    rideId = activeRideId,
                    latitude = coords.first,
                    longitude = coords.second
                )
                cornerEventBuffer.add(updatedEvent)
                sessionCorners.add(updatedEvent)
            }
        }

        refreshCachedPrefs()
        createNotificationChannel()
        if (BuildConfig.IS_DVR_LAUNCHER) {
            registerPowerLossObservers()
            registerOemNavBarReceiver()
        }
    }

    override fun onDestroy() {
        unregisterPowerLossObservers()
        unregisterOemNavBarReceiver()
        sosCountdownJob?.cancel()
        sosCountdownJob = null
        dbFlushJob?.cancel()
        dbFlushJob = null
        uiUpdateJob?.cancel()
        uiUpdateJob = null
        unregisterSensors()
        removeLocationUpdates()
        releaseWakeLockSafely()
        cancelSosNotification()
        synchronized(bufferLock) {
            activeRideId = 0L
            currentActiveRideId = 0L
        }
        _state.update {
            it.copy(
                isRiding = false,
                isMonitoringStandby = false,
                crashDetectedEpochMs = null,
                crashCountdownSec = null
            )
        }
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START_MONITORING -> startMonitoringStandby()
            ACTION_STOP_MONITORING -> {
                if (!_state.value.isRiding) {
                    stopMonitoringStandby()
                }
            }
            ACTION_START_RIDE -> {
                val bikeId = intent.getStringExtra(EXTRA_MOTORCYCLE_ID) ?: ""
                startRide(bikeId)
            }
            ACTION_STITCH_OR_RESUME_RIDE -> {
                val resumeRideId = intent.getLongExtra(EXTRA_RESUME_RIDE_ID, 0L)
                val bikeId = intent.getStringExtra(EXTRA_MOTORCYCLE_ID).orEmpty()
                val autoStart = intent.getBooleanExtra(EXTRA_AUTO_START_IF_NONE, true)
                if (resumeRideId > 0L && !_state.value.isRiding) {
                    resumeExistingRide(resumeRideId, bikeId, autoStart)
                } else if (!_state.value.isRiding && autoStart) {
                    startMonitoringStandby()
                } else if (!_state.value.isRiding && !isMonitoringStandby) {
                    if (startForegroundServiceWithNotification(isStandby = true)) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                    }
                    stopSelf()
                }
            }
            ACTION_PAUSE_RIDE -> pauseRide()
            ACTION_RESUME_RIDE -> resumeRide()
            ACTION_STOP_RIDE -> stopRide()
            ACTION_RESET_PEAKS -> resetPeaksInternal()
            ACTION_CALIBRATE_ZERO -> calibrateZero()
            ACTION_SYNC_PREFS -> syncPrefs()
            ACTION_DISMISS_CRASH -> dismissCrashAlert()
            ACTION_EMERGENCY_FLUSH -> handleEmergencyFlush()
        }
        return START_NOT_STICKY
    }

    private fun refreshCachedPrefs() {
        val prefs = TelemetryPreferences(this)
        cachedCrashDetectionEnabled = prefs.crashDetectionEnabled
        cachedAutoStartAbove5Kmh = prefs.autoStartAbove5Kmh
        cachedStartOnBoot = prefs.startOnBoot
        cachedSosContactNumber = prefs.sosContactNumber.trim()
        _state.update {
            it.copy(
                autoStartAbove5Kmh = cachedAutoStartAbove5Kmh,
                startOnBoot = cachedStartOnBoot
            )
        }
    }

    private fun syncPrefs() {
        refreshCachedPrefs()
        if (_state.value.crashDetectedEpochMs != null &&
            cachedSosContactNumber.isNotBlank() &&
            sosCountdownJob?.isActive != true
        ) {
            startSosCountdownJob(cachedSosContactNumber)
        }
        if (!cachedAutoStartAbove5Kmh && !_state.value.isRiding && isMonitoringStandby) {
            stopMonitoringStandby()
            return
        }
        if (!_state.value.isRiding && !isMonitoringStandby) {
            stopSelf()
        }
    }

    private fun calibrateZero() {
        fusionEngine.calibrateManualZero()
        manualLeanOffsetDeg = fusionEngine.manualLeanOffsetDeg
        TelemetryPreferences(this).manualLeanOffsetDeg = manualLeanOffsetDeg
        resetPeaksInternal()
        _state.update {
            it.copy(
                calibrationStatus = "MANUAL 0° LOCKED",
                manualLeanOffsetDeg = manualLeanOffsetDeg,
                leanAngleDeg = 0.0
            )
        }
        if (!_state.value.isRiding && !isMonitoringStandby) {
            stopSelf()
        }
    }

    private fun startMonitoringStandby() {
        val autoStartEnabled = TelemetryPreferences(this).autoStartAbove5Kmh
        cachedAutoStartAbove5Kmh = autoStartEnabled
        _state.update { it.copy(autoStartAbove5Kmh = autoStartEnabled) }
        if (!autoStartEnabled) {
            if (isMonitoringStandby && !_state.value.isRiding) {
                stopMonitoringStandby()
            } else if (!_state.value.isRiding) {
                stopSelf()
            }
            return
        }
        if (_state.value.isRiding || isMonitoringStandby) return
        if (!startForegroundServiceWithNotification(isStandby = true)) return
        isMonitoringStandby = true
        refreshCachedPrefs()
        manualLeanOffsetDeg = TelemetryPreferences(this).manualLeanOffsetDeg
        fusionEngine.setManualLeanOffset(manualLeanOffsetDeg)
        _state.update {
            it.copy(
                isMonitoringStandby = true,
                manualLeanOffsetDeg = manualLeanOffsetDeg,
                autoStartAbove5Kmh = cachedAutoStartAbove5Kmh,
                startOnBoot = cachedStartOnBoot
            )
        }

        acquireWakeLock()
        registerSensors()
        requestLocationUpdates()
        startUiUpdateLoop()
    }

    private fun stopMonitoringStandby() {
        if (_state.value.isRiding) return
        refreshCachedPrefs()
        if (isMonitoringStandby) {
            isMonitoringStandby = false
            _state.update { it.copy(isMonitoringStandby = false) }

            unregisterSensors()
            removeLocationUpdates()

            uiUpdateJob?.cancel()
            uiUpdateJob = null
            releaseWakeLockSafely()
        }

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startRide(bikeId: String) {
        if (_state.value.isRiding) return
        if (!startForegroundServiceWithNotification(isStandby = false)) {
            _state.update { it.copy(isRiding = false, isMonitoringStandby = false) }
            return
        }

        motorcycleId = bikeId
        startTimeMs = System.currentTimeMillis()
        lastSpeedAbove5KmhMs = startTimeMs
        activeRideId = 0L
        currentActiveRideId = 0L
        lastActiveGpxSnapshotMs = 0L
        lastTrackPointMs = 0L
        crashLoopClearedForRide = false

        refreshCachedPrefs()
        if (!isMonitoringStandby) {
            manualLeanOffsetDeg = TelemetryPreferences(this).manualLeanOffsetDeg
        }
        val wasStandby = isMonitoringStandby
        isMonitoringStandby = false
        accumulatedDistanceKm = 0.0
        timePausedMs = 0L
        isPaused = false
        lastLocation = null

        fusionEngine.reset(preserveCalibration = wasStandby)
        dismissCrashAlert()
        fusionEngine.setManualLeanOffset(manualLeanOffsetDeg)

        // Reset stats
        maxSpeedKmh = 0.0
        maxLeanLeft = 0.0
        maxLeanRight = 0.0
        peakLeanTracker.reset()
        recordDetectorSeeded = false
        maxBrakingG = 0.0
        maxAccelG = 0.0
        maxLateralG = 0.0
        smoothedBaroAltitudeMeters = null
        smoothedGpsAltitudeMeters = null
        lastReferenceAltitudeMeters = null
        accumulatedElevationGainMeters = 0.0
        hasBarometerSample = false

        synchronized(bufferLock) {
            trackPointBuffer.clear()
            cornerEventBuffer.clear()
            sessionCorners.clear()
        }

        _state.update {
            it.copy(
                isRiding = true,
                isMonitoringStandby = false,
                calibrationStatus = if (manualLeanOffsetDeg != 0.0) "MANUAL 0° LOCKED" else "CALIBRATING POCKET MODE"
            )
        }

        // Persist initial Ride Session only after foreground promotion succeeded
        lifecycleScope.launch(Dispatchers.IO) {
            val validBike = if (motorcycleId.isNotBlank()) repository.getMotorcycleById(motorcycleId) else null
            val resolvedBike = validBike
                ?: repository.getActiveMotorcycle()
                ?: repository.getAllMotorcycles().firstOrNull()?.firstOrNull()
                ?: run {
                    val fallback = com.motogeek.telemetry.data.local.MotorcycleEntity(
                        id = java.util.UUID.randomUUID().toString(),
                        make = "Universal",
                        model = "Motorcycle",
                        year = 2024,
                        engineDisplacementCc = 650,
                        baseOdometerKm = 0.0,
                        accumulatedTrackedKm = 0.0,
                        manualAdjustmentOffsetKm = 0.0,
                        technicalSpecsJson = "{}",
                        isActive = true
                    )
                    repository.insertMotorcycle(fallback)
                    fallback
                }
            val resolvedBikeId = resolvedBike.id
            motorcycleId = resolvedBikeId
            val resolvedProfile = resolvedBike.resolvedProfileType().code
            fusionEngine.setVehicleProfile(resolvedBike.vehicleProfileType, resolvedBike.type)
            _state.update { it.copy(vehicleProfileType = resolvedProfile) }

            val history = runCatching {
                repository.getRideSessionsForMotorcycleList(resolvedBikeId)
            }.getOrDefault(emptyList())
            val careerTopSpeed = history.maxOfOrNull { it.maxSpeedKmh } ?: 0.0
            val careerPeakLeft = LeanAngleFilterPolicy.selectPlausibleHistoricalPeak(
                history.map { it.maxLeanLeftDeg },
                resolvedProfile
            )
            val careerPeakRight = LeanAngleFilterPolicy.selectPlausibleHistoricalPeak(
                history.map { it.maxLeanRightDeg },
                resolvedProfile
            )
            recordDetector.reset(careerTopSpeed, careerPeakLeft, careerPeakRight, resolvedProfile)
            recordDetectorSeeded = true

            val insertedRideId = repository.insertRideSession(
                RideSessionEntity(
                    motorcycleId = resolvedBikeId,
                    startTimeEpochMs = startTimeMs,
                    endTimeEpochMs = 0L,
                    distanceKm = 0.0,
                    avgSpeedKmh = 0.0,
                    maxSpeedKmh = 0.0,
                    maxLeanLeftDeg = 0.0,
                    maxLeanRightDeg = 0.0,
                    maxLateralG = 0.0,
                    maxBrakingG = 0.0,
                    maxAccelG = 0.0,
                    totalCornersCount = 0,
                    leftCornersCount = 0,
                    rightCornersCount = 0,
                    maxTurnInRateDegPerSec = 0.0,
                    trailBrakingScorePct = 0.0,
                    avgCornerScore = 0.0,
                    elevationGainMeters = 0.0,
                    ridingStyleBadge = "UNKNOWN"
                )
            )
            synchronized(bufferLock) {
                activeRideId = insertedRideId
                currentActiveRideId = insertedRideId
                for (i in trackPointBuffer.indices) {
                    if (trackPointBuffer[i].rideId == 0L) {
                        trackPointBuffer[i] = trackPointBuffer[i].copy(rideId = insertedRideId)
                    }
                }
                for (i in cornerEventBuffer.indices) {
                    if (cornerEventBuffer[i].rideId == 0L) {
                        cornerEventBuffer[i] = cornerEventBuffer[i].copy(rideId = insertedRideId)
                    }
                }
                for (i in sessionCorners.indices) {
                    if (sessionCorners[i].rideId == 0L) {
                        sessionCorners[i] = sessionCorners[i].copy(rideId = insertedRideId)
                    }
                }
            }
            persistRollingFastResumeSnapshot()
        }

        acquireWakeLock()
        if (sensorThread?.isAlive != true) registerSensors()
        if (locationCallback == null) requestLocationUpdates()

        dbFlushJob?.cancel()
        startPeriodicFlush()

        if (uiUpdateJob?.isActive != true) startUiUpdateLoop()
    }

    private fun resumeExistingRide(resumeRideId: Long, bikeId: String, autoStart: Boolean = true) {
        if (_state.value.isRiding) return
        if (!startForegroundServiceWithNotification(isStandby = false)) {
            _state.update { it.copy(isRiding = false, isMonitoringStandby = false) }
            return
        }

        refreshCachedPrefs()
        val prefs = TelemetryPreferences(this)
        val windowMs = prefs.dvrAutoStitchWindowMin.coerceIn(5, 720).toLong() * 60_000L
        if (!isMonitoringStandby) {
            manualLeanOffsetDeg = prefs.manualLeanOffsetDeg
        }

        lifecycleScope.launch(Dispatchers.IO) {
            val session = runCatching { repository.getRideSessionById(resumeRideId) }.getOrNull()
            val existingPoints = if (session != null) {
                runCatching { repository.getTelemetryTrackPointsListForRide(resumeRideId) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val lastPointMs = existingPoints.maxOfOrNull { it.timestampMs } ?: 0L
            val lastPointOrStartMs = lastPointMs.takeIf { it > 0L } ?: session?.startTimeEpochMs ?: 0L
            val nowMs = System.currentTimeMillis()

            if (session != null && (nowMs - lastPointOrStartMs) <= windowMs) {
                val resolvedBikeId = session.motorcycleId.ifBlank { bikeId }
                val resolvedBike = if (resolvedBikeId.isNotBlank()) repository.getMotorcycleById(resolvedBikeId) else null
                val resolvedProfile = resolvedBike?.resolvedProfileType()?.code ?: "MOTORCYCLE"
                val fastSnap = FastResumeStateStore.getSnapshotSync(applicationContext)
                val fastRide = fastSnap.rideRecording.takeIf { it.activeRideId == resumeRideId }
                val existingCorners = runCatching {
                    repository.getCornerEventsForRide(resumeRideId).firstOrNull().orEmpty()
                }.getOrDefault(emptyList())

                val history = if (resolvedBikeId.isNotBlank()) {
                    runCatching { repository.getRideSessionsForMotorcycleList(resolvedBikeId) }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
                val careerTopSpeed = history.maxOfOrNull { it.maxSpeedKmh } ?: 0.0
                val careerPeakLeft = LeanAngleFilterPolicy.selectPlausibleHistoricalPeak(
                    history.map { it.maxLeanLeftDeg },
                    resolvedProfile
                )
                val careerPeakRight = LeanAngleFilterPolicy.selectPlausibleHistoricalPeak(
                    history.map { it.maxLeanRightDeg },
                    resolvedProfile
                )

                synchronized(bufferLock) {
                    activeRideId = session.rideId
                    currentActiveRideId = session.rideId
                    motorcycleId = resolvedBikeId
                    startTimeMs = session.startTimeEpochMs
                    accumulatedDistanceKm = session.distanceKm.takeIf { it.isFinite() } ?: 0.0
                    maxSpeedKmh = session.maxSpeedKmh.takeIf { it.isFinite() } ?: 0.0
                    maxLeanLeft = session.maxLeanLeftDeg.takeIf { it.isFinite() } ?: 0.0
                    maxLeanRight = session.maxLeanRightDeg.takeIf { it.isFinite() } ?: 0.0
                    maxLateralG = session.maxLateralG.takeIf { it.isFinite() } ?: 0.0
                    maxBrakingG = session.maxBrakingG.takeIf { it.isFinite() } ?: 0.0
                    maxAccelG = session.maxAccelG.takeIf { it.isFinite() } ?: 0.0
                    accumulatedElevationGainMeters = maxOf(
                        session.elevationGainMeters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
                        fastRide?.elevationGainMeters ?: 0.0
                    )
                    val accOffGapMs = (nowMs - lastPointOrStartMs).coerceAtLeast(0L)
                    timePausedMs = (fastRide?.timePausedMs ?: 0L) + accOffGapMs
                    isPaused = false
                    isMonitoringStandby = false
                    lastLocation = null
                    lastSpeedAbove5KmhMs = nowMs
                    lastTrackPointMs = lastPointMs
                    lastActiveGpxSnapshotMs = 0L
                    crashLoopClearedForRide = false

                    trackPointBuffer.clear()
                    cornerEventBuffer.clear()
                    sessionCorners.clear()
                    sessionCorners.addAll(existingCorners)
                }

                fusionEngine.reset()
                dismissCrashAlert()
                fusionEngine.setManualLeanOffset(manualLeanOffsetDeg)
                if (resolvedBike != null) {
                    fusionEngine.setVehicleProfile(resolvedBike.vehicleProfileType, resolvedBike.type)
                }
                val restoredLeftCorners = existingCorners.count { it.direction.equals("LEFT", ignoreCase = true) }
                val restoredRightCorners = existingCorners.count { it.direction.equals("RIGHT", ignoreCase = true) }
                fusionEngine.seedCornerCounts(
                    total = existingCorners.size,
                    left = restoredLeftCorners,
                    right = restoredRightCorners
                )
                peakLeanTracker.reset()
                recordDetector.reset(careerTopSpeed, careerPeakLeft, careerPeakRight, resolvedProfile)
                recordDetectorSeeded = true

                _state.update {
                    it.copy(
                        isRiding = true,
                        isMonitoringStandby = false,
                        vehicleProfileType = resolvedProfile,
                        peakLeanLeftDeg = maxLeanLeft,
                        peakLeanRightDeg = maxLeanRight,
                        leftCorners = restoredLeftCorners,
                        rightCorners = restoredRightCorners,
                        distanceKm = accumulatedDistanceKm,
                        calibrationStatus = if (manualLeanOffsetDeg != 0.0) "MANUAL 0° LOCKED" else "CALIBRATING POCKET MODE"
                    )
                }
                persistRollingFastResumeSnapshot()

                withContext(Dispatchers.Main) {
                    acquireWakeLock()
                    if (sensorThread?.isAlive != true) registerSensors()
                    if (locationCallback == null) requestLocationUpdates()
                    dbFlushJob?.cancel()
                    startPeriodicFlush()
                    if (uiUpdateJob?.isActive != true) startUiUpdateLoop()
                }
            } else {
                FastResumeStateStore.updateAndPersistAsync(applicationContext) { snap ->
                    snap.copy(
                        savedWallMs = nowMs,
                        rideRecording = RideRecordingSnapshot()
                    )
                }
                withContext(Dispatchers.Main) {
                    if (autoStart) {
                        startMonitoringStandby()
                    } else {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun startForegroundServiceWithNotification(isStandby: Boolean = false): Boolean {
        val hasFine = androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val hasCoarse = androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            stopSelf()
            return false
        }

        createNotificationChannel()
        val notification = buildNotification(isStandby)
        return try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(this, NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIF_ID, notification)
            }
            true
        } catch (_: SecurityException) {
            stopSelf()
            false
        } catch (_: Exception) {
            stopSelf()
            false
        }
    }

    private fun buildNotification(isStandby: Boolean = false): Notification {
        val localizedCtx = AppLang
            .fromCode(TelemetryPreferences(this).appLanguageCode)
            .localizedContext(this)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = localizedCtx.getString(R.string.telemetry_notif_title)
        val body = if (isStandby) {
            localizedCtx.getString(R.string.telemetry_notif_standby)
        } else {
            localizedCtx.getString(R.string.telemetry_notif_recording)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(body)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        val localizedCtx = AppLang
            .fromCode(TelemetryPreferences(this).appLanguageCode)
            .localizedContext(this)
        val channel = NotificationChannel(
            CHANNEL_ID,
            localizedCtx.getString(R.string.telemetry_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        val sosChannel = NotificationChannel(
            SOS_CHANNEL_ID,
            localizedCtx.getString(R.string.telemetry_channel_name) + " SOS",
            NotificationManager.IMPORTANCE_HIGH
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
        manager.createNotificationChannel(sosChannel)
    }

    private fun releaseWakeLockSafely() {
        val lock = wakeLock ?: return
        wakeLock = null
        try {
            if (lock.isHeld) {
                lock.release()
            }
        } catch (_: Exception) {
        }
    }

    private fun acquireWakeLock() {
        releaseWakeLockSafely()
        try {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            val lock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MotoGeek::TelemetryWakeLock")
            lock.setReferenceCounted(false)
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLock = lock
            lastWakeLockRenewMs = System.currentTimeMillis()
        } catch (_: Exception) {
        }
    }

    private fun unregisterSensors() {
        try {
            sensorManager.unregisterListener(this)
        } catch (_: Exception) {
        }
        val oldThread = sensorThread
        sensorThread = null
        sensorHandler = null
        try {
            oldThread?.quitSafely()
        } catch (_: Exception) {
        }
    }

    private fun registerSensors() {
        val current = sensorThread
        if (current != null && current.isAlive) return
        unregisterSensors()
        val thread = HandlerThread("ImuSensorThread").apply { start() }
        val handler = android.os.Handler(thread.looper)
        sensorThread = thread
        sensorHandler = handler

        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        barometer = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)
        fusionEngine.hasHardwareGyroscope = (gyroscope != null)

        val samplingPeriodUs = 10_000 // 100 Hz
        accelerometer?.let { sensorManager.registerListener(this, it, samplingPeriodUs, handler) }
        gyroscope?.let { sensorManager.registerListener(this, it, samplingPeriodUs, handler) }
        barometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI, handler) }
    }

    private fun removeLocationUpdates() {
        val cb = locationCallback ?: return
        locationCallback = null
        try {
            fusedLocationClient.removeLocationUpdates(cb)
        } catch (_: Exception) {
        }
    }

    private fun requestLocationUpdates() {
        if (locationCallback != null) return
        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(200L)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                if (!isPaused) {
                    for (location in result.locations) {
                        processLocationUpdate(location)
                    }
                }
            }
        }
        locationCallback = callback

        try {
            fusedLocationClient.lastLocation.addOnSuccessListener { loc ->
                if (lastLocation == null && loc != null && GpxTelemetryCodec.isValidCoordinate(loc.latitude, loc.longitude)) {
                    lastLocation = loc
                    _state.update { it.copy(latitude = loc.latitude, longitude = loc.longitude) }
                }
            }
            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                callback,
                Looper.getMainLooper()
            )
        } catch (e: SecurityException) {
            locationCallback = null
        }
    }

    private fun isLocationAccurateAndValid(location: Location): Boolean {
        val lat = location.latitude
        val lon = location.longitude
        if (!GpxTelemetryCodec.isValidCoordinate(lat, lon)) return false
        if (location.hasAccuracy()) {
            val acc = location.accuracy
            if (!acc.isFinite() || acc <= 0f || acc > 50f) return false
        }
        return true
    }

    private fun updateElevationClimb(altitudeMeters: Double, deadbandMeters: Double = 1.5) {
        if (!altitudeMeters.isFinite()) return
        val prevRef = lastReferenceAltitudeMeters
        if (prevRef == null || !prevRef.isFinite()) {
            lastReferenceAltitudeMeters = altitudeMeters
            return
        }
        val delta = altitudeMeters - prevRef
        if (delta.isFinite() && delta >= deadbandMeters) {
            accumulatedElevationGainMeters += delta
            lastReferenceAltitudeMeters = altitudeMeters
        } else if (delta.isFinite() && delta <= -deadbandMeters) {
            lastReferenceAltitudeMeters = altitudeMeters
        }
    }

    private fun processLocationUpdate(location: Location) {
        val isValidFix = isLocationAccurateAndValid(location)

        if (_state.value.isRiding && isValidFix) {
            val prev = lastLocation
            if (prev != null) {
                val distMeters = prev.distanceTo(location).toDouble()
                if (distMeters.isFinite() && distMeters >= 0.0 && distMeters < 5000.0) {
                    accumulatedDistanceKm += distMeters / 1000.0
                }
            }
            if (!hasBarometerSample && location.hasAltitude() && location.altitude.isFinite()) {
                val rawAlt = location.altitude
                val currentSmoothed = smoothedGpsAltitudeMeters
                val nextSmoothed = if (currentSmoothed == null) rawAlt else (0.8 * currentSmoothed + 0.2 * rawAlt)
                smoothedGpsAltitudeMeters = nextSmoothed
                updateElevationClimb(nextSmoothed, deadbandMeters = 6.0)
            }
        }

        if (lastLocation == null &&
            GpxTelemetryCodec.isValidCoordinate(location.latitude, location.longitude) &&
            (!location.hasAccuracy() || (location.accuracy.isFinite() && location.accuracy <= 250f))
        ) {
            _state.update { it.copy(latitude = location.latitude, longitude = location.longitude) }
        }

        if (isValidFix) {
            lastLocation = location
        }

        fusionEngine.processLocation(location)

        val speedKmh = if (location.hasSpeed()) (location.speed * 3.6).toDouble() else fusionEngine.currentSpeedKmh
        if (!_state.value.isRiding && cachedAutoStartAbove5Kmh && speedKmh > AUTO_START_SPEED_THRESHOLD_KMH) {
            startRide(motorcycleId)
        }

        if (_state.value.isRiding && !isPaused) {
            val nowMs = System.currentTimeMillis()
            if (speedKmh > AUTO_STOP_SPEED_THRESHOLD_KMH) {
                lastSpeedAbove5KmhMs = nowMs
            } else if (lastSpeedAbove5KmhMs > 0L && (nowMs - lastSpeedAbove5KmhMs) >= AUTO_STOP_TIMEOUT_MS) {
                stopRide(autoStopped = true)
                return
            }
        }

        if (_state.value.isRiding && isValidFix) {
            val resolvedAlt = smoothedBaroAltitudeMeters ?: smoothedGpsAltitudeMeters ?: (if (location.hasAltitude() && location.altitude.isFinite()) location.altitude else 0.0)
            val nowMs = System.currentTimeMillis()
            val obd = BleTelemetryManager.latestFreshObd2Snapshot(nowMs = nowMs)
            val tp = TelemetryTrackPointEntity(
                rideId = activeRideId,
                timestampMs = nowMs,
                latitude = location.latitude,
                longitude = location.longitude,
                speedKmh = fusionEngine.currentSpeedKmh.takeIf { it.isFinite() } ?: 0.0,
                leanAngleDeg = fusionEngine.currentLeanAngleDeg.takeIf { it.isFinite() } ?: 0.0,
                longitudinalG = fusionEngine.currentLongitudinalG.takeIf { it.isFinite() } ?: 0.0,
                lateralG = fusionEngine.currentLateralG.takeIf { it.isFinite() } ?: 0.0,
                altitudeMeters = resolvedAlt.takeIf { it.isFinite() } ?: 0.0,
                engineRpm = obd?.engineRpm,
                throttlePct = obd?.throttlePct?.takeIf { it.isFinite() },
                coolantTempC = obd?.coolantTempC?.takeIf { it.isFinite() },
                estimatedGear = obd?.estimatedGear,
                batteryVoltageV = (obd?.batteryVoltageV ?: obd?.controlModuleVoltageV)?.takeIf { it.isFinite() },
                engineLoadPct = obd?.engineLoadPct?.takeIf { it.isFinite() },
                intakeAirTempC = obd?.intakeAirTempC?.takeIf { it.isFinite() },
                ecuSpeedKmh = obd?.ecuSpeedKmh,
                headingDeg = (if (location.hasBearing()) location.bearing.toDouble() else null)?.takeIf { it.isFinite() }
            )
            synchronized(bufferLock) {
                trackPointBuffer.add(tp)
            }
            lastTrackPointMs = nowMs
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || isPaused) return
        val wallClockMs = System.currentTimeMillis()
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                if (event.values.size < 3) return
                lastAccelX = event.values[0].toDouble()
                lastAccelY = event.values[1].toDouble()
                lastAccelZ = event.values[2].toDouble()

                fusionEngine.processImu(
                    timestampNanos = event.timestamp,
                    accelX = lastAccelX,
                    accelY = lastAccelY,
                    accelZ = lastAccelZ,
                    gyroX = lastGyroX,
                    gyroY = lastGyroY,
                    gyroZ = lastGyroZ,
                    wallClockMs = wallClockMs
                )
                if (_state.value.isRiding && cachedCrashDetectionEnabled) {
                    val triggered = crashDetector.processSample(
                        timestampMs = wallClockMs,
                        accelX = lastAccelX,
                        accelY = lastAccelY,
                        accelZ = lastAccelZ,
                        speedKmh = fusionEngine.currentSpeedKmh
                    )
                    if (triggered && _state.value.crashDetectedEpochMs == null && cachedSosContactNumber.isNotBlank()) {
                        triggerCrashSosCountdown(wallClockMs)
                    }
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                if (event.values.size < 3) return
                lastGyroX = event.values[0].toDouble()
                lastGyroY = event.values[1].toDouble()
                lastGyroZ = event.values[2].toDouble()
            }
            Sensor.TYPE_PRESSURE -> {
                if (event.values.isEmpty()) return
                val pressureHpa = event.values[0]
                if (pressureHpa.isFinite() && pressureHpa > 100f) {
                    val rawAlt = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, pressureHpa).toDouble()
                    if (rawAlt.isFinite()) {
                        hasBarometerSample = true
                        val currentSmoothed = smoothedBaroAltitudeMeters
                        val nextSmoothed = if (currentSmoothed == null) rawAlt else (0.85 * currentSmoothed + 0.15 * rawAlt)
                        smoothedBaroAltitudeMeters = nextSmoothed
                        if (_state.value.isRiding) {
                            updateElevationClimb(nextSmoothed, deadbandMeters = 1.5)
                        }
                    }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun startPeriodicFlush() {
        dbFlushJob = lifecycleScope.launch(Dispatchers.IO) {
            while (true) {
                delay(15_000)
                try {
                    flushBuffersToDatabase()
                    persistRollingFastResumeSnapshot()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.e("TelemetryService", "Periodic DB flush failed", e)
                }
            }
        }
    }

    private fun startUiUpdateLoop() {
        uiUpdateJob = lifecycleScope.launch {
            while (true) {
                delay(500)
                if (!isPaused) {
                    updateState()
                }
            }
        }
    }

    private fun updateState() {
        val nowMs = System.currentTimeMillis()
        if ((_state.value.isRiding || isMonitoringStandby) &&
            lastWakeLockRenewMs > 0L &&
            nowMs - lastWakeLockRenewMs >= WAKE_LOCK_RENEW_INTERVAL_MS
        ) {
            acquireWakeLock()
        }

        if (_state.value.isRiding && !isPaused) {
            if (fusionEngine.currentSpeedKmh > AUTO_STOP_SPEED_THRESHOLD_KMH) {
                lastSpeedAbove5KmhMs = nowMs
            } else if (lastSpeedAbove5KmhMs > 0L && (nowMs - lastSpeedAbove5KmhMs) >= AUTO_STOP_TIMEOUT_MS) {
                stopRide(autoStopped = true)
                return
            }
        }

        val lean = LeanAngleFilterPolicy.clampLiveLeanDeg(
            fusionEngine.currentLeanAngleDeg,
            fusionEngine.profileType.code
        )

        if (_state.value.isRiding && !isPaused) {
            val (peakLeft, peakRight) = peakLeanTracker.recordSample(
                timestampMs = nowMs,
                signedLeanDeg = lean,
                speedKmh = fusionEngine.currentSpeedKmh,
                absLateralG = abs(fusionEngine.currentLateralG),
                profileCode = fusionEngine.profileType.code
            )
            maxLeanLeft = max(maxLeanLeft, peakLeft)
            maxLeanRight = max(maxLeanRight, peakRight)
            if (BuildConfig.IS_DVR_LAUNCHER && recordDetectorSeeded) {
                recordDetector.evaluate(nowMs, fusionEngine.currentSpeedKmh, maxLeanLeft, maxLeanRight)?.let {
                    DvrRecordHighlightManager.onNewRecordAchieved(applicationContext, it)
                }
            }
        }

        maxSpeedKmh = max(maxSpeedKmh, fusionEngine.currentSpeedKmh)
        if (fusionEngine.currentLongitudinalG > 0) maxAccelG = max(maxAccelG, fusionEngine.currentLongitudinalG)
        else maxBrakingG = max(maxBrakingG, abs(fusionEngine.currentLongitudinalG))
        maxLateralG = max(maxLateralG, abs(fusionEngine.currentLateralG))

        val durationSec = ((nowMs - startTimeMs - timePausedMs) / 1000L).coerceAtLeast(0L)
        val avgSpeed = if (durationSec > 0) {
            (accumulatedDistanceKm / (durationSec / 3600.0)).takeIf { it.isFinite() } ?: 0.0
        } else 0.0

        _state.update {
            it.copy(
                vehicleProfileType = fusionEngine.profileType.code,
                leanAngleDeg = lean,
                peakLeanLeftDeg = maxLeanLeft,
                peakLeanRightDeg = maxLeanRight,
                currentSpeedKmh = fusionEngine.currentSpeedKmh,
                averageSpeedKmh = avgSpeed,
                longitudinalG = fusionEngine.currentLongitudinalG,
                lateralG = fusionEngine.currentLateralG,
                leftCorners = fusionEngine.leftCorners,
                rightCorners = fusionEngine.rightCorners,
                currentRollRateDegPerSec = fusionEngine.currentRollRateDegPerSec,
                peakRollRateDegPerSec = fusionEngine.peakRollRateDegPerSec,
                lastCornerScore = fusionEngine.lastCornerScore,
                calibrationStatus = if (manualLeanOffsetDeg != 0.0) "MANUAL 0° LOCKED" else if (fusionEngine.calibrator.isCalibrated) "LOCKED" else "CALIBRATING POCKET MODE",
                distanceKm = accumulatedDistanceKm,
                durationSeconds = durationSec,
                isPaused = isPaused || fusionEngine.isAutoPaused,
                latitude = lastLocation?.latitude?.takeIf { lat -> lat.isFinite() } ?: it.latitude,
                longitude = lastLocation?.longitude?.takeIf { lon -> lon.isFinite() } ?: it.longitude,
                altitudeMeters = (smoothedBaroAltitudeMeters ?: smoothedGpsAltitudeMeters ?: it.altitudeMeters).takeIf { alt -> alt.isFinite() } ?: 0.0,
                bearingDeg = fusionEngine.currentBearingDeg.takeIf { b -> b.isFinite() } ?: 0.0,
                pitchDeg = fusionEngine.currentPitchDeg.takeIf { p -> p.isFinite() } ?: 0.0
            )
        }
    }

    private suspend fun flushBuffersToDatabase(forceGpxSnapshot: Boolean = false) {
        flushMutex.withLock {
            flushBuffersToDatabaseLocked(forceGpxSnapshot)
        }
    }

    private suspend fun drainAndInsertBuffersLocked(): Boolean {
        val pointsToInsert: List<TelemetryTrackPointEntity>
        val eventsToInsert: List<CornerEventEntity>

        synchronized(bufferLock) {
            if (activeRideId == 0L) return false
            pointsToInsert = trackPointBuffer.map {
                if (it.rideId == 0L) it.copy(rideId = activeRideId) else it
            }
            trackPointBuffer.clear()

            eventsToInsert = cornerEventBuffer.map {
                if (it.rideId == 0L) it.copy(rideId = activeRideId) else it
            }
            cornerEventBuffer.clear()
        }

        if (pointsToInsert.isEmpty() && eventsToInsert.isEmpty()) return true
        try {
            if (pointsToInsert.isNotEmpty()) {
                repository.insertTelemetryTrackPoints(pointsToInsert)
            }
            if (eventsToInsert.isNotEmpty()) {
                repository.insertCornerEvents(eventsToInsert)
            }
        } catch (e: android.database.sqlite.SQLiteConstraintException) {
            if (!_state.value.isRiding) throw e
            val oldRideId = synchronized(bufferLock) { activeRideId }
            android.util.Log.w(
                "TelemetryService",
                "Foreign key constraint on rideId=$oldRideId while riding; recreating session",
                e
            )
            val recordedCornersSnapshot = synchronized(bufferLock) { sessionCorners.toList() }
            val recreatedRideId = repository.insertRideSession(
                buildActiveRideSessionEntity(
                    endTimeEpochMs = 0L,
                    nowMs = System.currentTimeMillis(),
                    recordedCorners = recordedCornersSnapshot
                ).copy(rideId = 0L)
            )
            synchronized(bufferLock) {
                activeRideId = recreatedRideId
                currentActiveRideId = recreatedRideId
                for (i in trackPointBuffer.indices) {
                    val pt = trackPointBuffer[i]
                    if (pt.rideId == 0L || pt.rideId == oldRideId) {
                        trackPointBuffer[i] = pt.copy(rideId = recreatedRideId)
                    }
                }
                for (i in cornerEventBuffer.indices) {
                    val ev = cornerEventBuffer[i]
                    if (ev.rideId == 0L || ev.rideId == oldRideId) {
                        cornerEventBuffer[i] = ev.copy(rideId = recreatedRideId)
                    }
                }
                for (i in sessionCorners.indices) {
                    val ev = sessionCorners[i]
                    if (ev.rideId == 0L || ev.rideId == oldRideId) {
                        sessionCorners[i] = ev.copy(rideId = recreatedRideId)
                    }
                }
            }
            if (pointsToInsert.isNotEmpty()) {
                repository.insertTelemetryTrackPoints(pointsToInsert.map { it.copy(rideId = recreatedRideId) })
            }
            if (eventsToInsert.isNotEmpty()) {
                repository.insertCornerEvents(eventsToInsert.map { it.copy(rideId = recreatedRideId) })
            }
        }
        return true
    }

    private fun buildActiveRideSessionEntity(
        endTimeEpochMs: Long,
        nowMs: Long,
        recordedCorners: List<CornerEventEntity>
    ): RideSessionEntity {
        val durationSec = ((nowMs - startTimeMs - timePausedMs) / 1000L).coerceAtLeast(0L)
        val avgSpeed = if (durationSec > 0) {
            (accumulatedDistanceKm / (durationSec / 3600.0)).takeIf { it.isFinite() } ?: 0.0
        } else 0.0

        val maxTurnInRate = recordedCorners.maxOfOrNull { it.maxRollRateDegPerSec }?.takeIf { it.isFinite() } ?: 0.0
        val avgScore = if (recordedCorners.isNotEmpty()) {
            recordedCorners.map { it.cornerScore }.average().takeIf { it.isFinite() } ?: 0.0
        } else 0.0
        val trailBrakingPct = if (recordedCorners.isNotEmpty()) {
            val countWithTrailBrake = recordedCorners.count {
                it.peakBrakingG < MotorcycleSensorFusionEngine.TRAIL_BRAKING_MAX_LONG_G &&
                    it.apexLeanDeg > MotorcycleSensorFusionEngine.TRAIL_BRAKING_MIN_LEAN_DEG
            }
            ((countWithTrailBrake.toDouble() / recordedCorners.size) * 100.0).takeIf { it.isFinite() } ?: 0.0
        } else 0.0
        val finiteElevationGain = accumulatedElevationGainMeters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

        val badge = fusionEngine.classifyRidingStyle(
            avgG = ((maxBrakingG + maxAccelG + maxLateralG) / 3.0).takeIf { it.isFinite() } ?: 0.0,
            maxLean = max(maxLeanLeft, maxLeanRight)
        )

        val reconciledLeftPeak = maxOf(
            maxLeanLeft.takeIf { it.isFinite() } ?: 0.0,
            recordedCorners.filter { it.direction.equals("LEFT", ignoreCase = true) }
                .maxOfOrNull { it.apexLeanDeg.takeIf { v -> v.isFinite() } ?: 0.0 } ?: 0.0
        )
        val reconciledRightPeak = maxOf(
            maxLeanRight.takeIf { it.isFinite() } ?: 0.0,
            recordedCorners.filter { it.direction.equals("RIGHT", ignoreCase = true) }
                .maxOfOrNull { it.apexLeanDeg.takeIf { v -> v.isFinite() } ?: 0.0 } ?: 0.0
        )

        return RideSessionEntity(
            rideId = activeRideId,
            motorcycleId = motorcycleId,
            startTimeEpochMs = startTimeMs,
            endTimeEpochMs = endTimeEpochMs,
            distanceKm = accumulatedDistanceKm.takeIf { it.isFinite() } ?: 0.0,
            avgSpeedKmh = avgSpeed.takeIf { it.isFinite() } ?: 0.0,
            maxSpeedKmh = maxSpeedKmh.takeIf { it.isFinite() } ?: 0.0,
            maxLeanLeftDeg = reconciledLeftPeak,
            maxLeanRightDeg = reconciledRightPeak,
            maxLateralG = maxLateralG.takeIf { it.isFinite() } ?: 0.0,
            maxBrakingG = maxBrakingG.takeIf { it.isFinite() } ?: 0.0,
            maxAccelG = maxAccelG.takeIf { it.isFinite() } ?: 0.0,
            totalCornersCount = fusionEngine.totalCorners,
            leftCornersCount = fusionEngine.leftCorners,
            rightCornersCount = fusionEngine.rightCorners,
            maxTurnInRateDegPerSec = maxTurnInRate,
            trailBrakingScorePct = trailBrakingPct,
            avgCornerScore = avgScore,
            elevationGainMeters = finiteElevationGain,
            ridingStyleBadge = badge
        )
    }

    fun buildCurrentRideRecordingSnapshot(pausedForAcc: Boolean = false): RideRecordingSnapshot {
        val rideId = synchronized(bufferLock) { activeRideId }
        val isRec = _state.value.isRiding && rideId != 0L
        val gpxPath = if (rideId != 0L) {
            java.io.File(java.io.File(filesDir, "gpx"), "ride_${rideId}.gpx").absolutePath
        } else {
            ""
        }
        val effectivePausedMs = if (isPaused && pauseStartTimeMs > 0L) {
            timePausedMs + (System.currentTimeMillis() - pauseStartTimeMs).coerceAtLeast(0L)
        } else {
            timePausedMs
        }
        return RideRecordingSnapshot(
            activeRideId = rideId,
            motorcycleId = motorcycleId,
            activeGpxPath = gpxPath,
            isRecording = isRec,
            pausedForAcc = pausedForAcc && isRec,
            lastTrackPointMs = lastTrackPointMs,
            startTimeMs = startTimeMs,
            distanceKm = accumulatedDistanceKm.takeIf { it.isFinite() } ?: 0.0,
            maxSpeedKmh = maxSpeedKmh.takeIf { it.isFinite() } ?: 0.0,
            maxLeanLeftDeg = maxLeanLeft.takeIf { it.isFinite() } ?: 0.0,
            maxLeanRightDeg = maxLeanRight.takeIf { it.isFinite() } ?: 0.0,
            maxLateralG = maxLateralG.takeIf { it.isFinite() } ?: 0.0,
            maxBrakingG = maxBrakingG.takeIf { it.isFinite() } ?: 0.0,
            maxAccelG = maxAccelG.takeIf { it.isFinite() } ?: 0.0,
            elevationGainMeters = accumulatedElevationGainMeters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            timePausedMs = effectivePausedMs.coerceAtLeast(0L)
        )
    }

    suspend fun flushBuffersForAccShutdown(): RideRecordingSnapshot? {
        return flushMutex.withLock {
            val db = MotoGeekDatabase.getDatabase(applicationContext)
            runCatching {
                db.openHelper.writableDatabase.query("PRAGMA synchronous = FULL").use { it.moveToFirst() }
            }
            if (activeRideId == 0L || !_state.value.isRiding) {
                db.checkpointForPowerLoss()
                return@withLock null
            }
            drainAndInsertBuffersLocked()
            val nowMs = System.currentTimeMillis()
            val recordedCorners = synchronized(bufferLock) { sessionCorners.toList() }
            // Keep endTimeEpochMs = 0L on disk so cold boot can stitch within autoStitchWindowMin.
            repository.updateRideSession(
                buildActiveRideSessionEntity(
                    endTimeEpochMs = 0L,
                    nowMs = nowMs,
                    recordedCorners = recordedCorners
                )
            )
            lastActiveGpxSnapshotMs = nowMs
            runCatching { writeDurableRideGpxSnapshot(activeRideId, recordedCorners) }
            db.checkpointForPowerLoss()
            buildCurrentRideRecordingSnapshot(pausedForAcc = true)
        }
    }

    private fun persistRollingFastResumeSnapshot() {
        if (!_state.value.isRiding || activeRideId == 0L) return
        val nowMs = System.currentTimeMillis()
        if (!crashLoopClearedForRide && startTimeMs > 0L && (nowMs - startTimeMs) > 60_000L) {
            crashLoopClearedForRide = true
            FastResumeStateStore.clearCrashLoopHistory(applicationContext)
        }
        val currentState = _state.value
        val loc = lastLocation
        val lat = loc?.latitude?.takeIf { GpxTelemetryCodec.isValidCoordinate(it, loc.longitude) }
            ?: currentState.latitude.takeIf { GpxTelemetryCodec.isValidCoordinate(it, currentState.longitude) }
        val lon = loc?.longitude?.takeIf { GpxTelemetryCodec.isValidCoordinate(loc.latitude, it) }
            ?: currentState.longitude.takeIf { GpxTelemetryCodec.isValidCoordinate(currentState.latitude, it) }
        val bearing = currentState.bearingDeg.takeIf { it.isFinite() } ?: 0.0
        val rideSnapshot = buildCurrentRideRecordingSnapshot(pausedForAcc = false)
        FastResumeStateStore.updateAndPersistAsync(applicationContext) { snap ->
            snap.copy(
                savedWallMs = nowMs,
                cleanShutdown = false,
                lastLat = lat ?: snap.lastLat,
                lastLon = lon ?: snap.lastLon,
                lastBearing = bearing,
                rideRecording = rideSnapshot
            )
        }
    }

    private suspend fun flushBuffersToDatabaseLocked(forceGpxSnapshot: Boolean = false) {
        if (!drainAndInsertBuffersLocked()) return

        // Periodically persist the active RideSessionEntity summary so forced process kills never leave ghost rides
        if (activeRideId != 0L && _state.value.isRiding) {
            val now = System.currentTimeMillis()
            val recordedCorners = synchronized(bufferLock) { sessionCorners.toList() }
            repository.updateRideSession(
                buildActiveRideSessionEntity(
                    endTimeEpochMs = now,
                    nowMs = now,
                    recordedCorners = recordedCorners
                )
            )

            if ((forceGpxSnapshot || (BuildConfig.IS_DVR_LAUNCHER && (now - lastActiveGpxSnapshotMs) >= 20_000L)) &&
                activeRideId != 0L
            ) {
                lastActiveGpxSnapshotMs = now
                try {
                    writeDurableRideGpxSnapshot(activeRideId, recordedCorners)
                } catch (_: Exception) {
                }
            }
        }
    }

    private suspend fun writeDurableRideGpxSnapshot(
        rideId: Long,
        recordedCorners: List<CornerEventEntity>,
        writeRaceChronoCsv: Boolean = false
    ) {
        val trackPoints = repository.getTelemetryTrackPointsListForRide(rideId)
        val session = repository.getRideSessionById(rideId)
        if (session != null && trackPoints.isNotEmpty()) {
            val bike = repository.getMotorcycleById(motorcycleId)
            val bikeName = bike?.displayName
            runCatching {
                val baseGpxXml = GpxTelemetryCodec.encodeRideToGpx(
                    ride = session,
                    trackPoints = trackPoints,
                    cornerEvents = recordedCorners,
                    bikeName = bikeName
                )
                val gpxXml = appendObd2GpxExtensions(
                    gpxXml = baseGpxXml,
                    validPoints = GpxTelemetryCodec.filterValidTrackPoints(trackPoints)
                )
                val gpxDir = java.io.File(filesDir, "gpx").apply { mkdirs() }
                PowerLossRecoveryManager.writeTextDurably(
                    java.io.File(gpxDir, "ride_${rideId}.gpx"),
                    gpxXml
                )
            }
            if (writeRaceChronoCsv) {
                runCatching {
                    val csvContent = RaceChronoTelemetryCsvCodec.encodeRideToCsv(
                        ride = session,
                        trackPoints = trackPoints,
                        bikeName = bikeName
                    )
                    val telemetryDir = java.io.File(filesDir, "telemetry")
                    RaceChronoTelemetryCsvCodec.writeRideCsvAtomically(
                        dir = telemetryDir,
                        fileName = "ride_${rideId}_telemetry.csv",
                        csvContent = csvContent
                    )
                }
            }
        }
    }

    private fun deleteRideExportFiles(subDirName: String, rideId: Long) {
        val dir = java.io.File(filesDir, subDirName)
        if (!dir.exists() || !dir.isDirectory) return
        val exactBase = "ride_${rideId}."
        val prefix = "ride_${rideId}_"
        dir.listFiles { file ->
            file.isFile && (file.name.startsWith(exactBase) || file.name.startsWith(prefix))
        }?.forEach { file ->
            runCatching { file.delete() }
        }
    }

    private fun appendObd2GpxExtensions(
        gpxXml: String,
        validPoints: List<TelemetryTrackPointEntity>
    ): String {
        val hasAnyObd = validPoints.any {
            it.engineRpm != null ||
                it.throttlePct != null ||
                it.coolantTempC != null ||
                !it.estimatedGear.isNullOrBlank() ||
                it.batteryVoltageV != null
        }
        if (!hasAnyObd || validPoints.isEmpty()) return gpxXml

        val marker = "        </extensions>"
        val sb = StringBuilder(gpxXml.length + validPoints.size * 64)
        var searchFrom = 0
        var ptIndex = 0
        while (ptIndex < validPoints.size) {
            val matchIdx = gpxXml.indexOf(marker, searchFrom)
            if (matchIdx == -1) break
            sb.append(gpxXml, searchFrom, matchIdx)
            val pt = validPoints[ptIndex]
            pt.engineRpm?.let {
                sb.append("          <rpm>").append(it).append("</rpm>\n")
            }
            pt.throttlePct?.takeIf { it.isFinite() }?.let {
                sb.append("          <throttle>").append(String.format(Locale.US, "%.1f", it)).append("</throttle>\n")
            }
            pt.coolantTempC?.takeIf { it.isFinite() }?.let {
                sb.append("          <coolant>").append(String.format(Locale.US, "%.1f", it)).append("</coolant>\n")
            }
            pt.estimatedGear?.takeIf { it.isNotBlank() }?.let {
                sb.append("          <gear>").append(GpxTelemetryCodec.xmlEscape(it)).append("</gear>\n")
            }
            pt.batteryVoltageV?.takeIf { it.isFinite() }?.let {
                sb.append("          <voltage>").append(String.format(Locale.US, "%.2f", it)).append("</voltage>\n")
            }
            sb.append(marker)
            searchFrom = matchIdx + marker.length
            ptIndex++
        }
        sb.append(gpxXml, searchFrom, gpxXml.length)
        return sb.toString()
    }

    private fun registerPowerLossObservers() {
        lastAccStatus = runCatching {
            Settings.Global.getInt(contentResolver, "acc_status", 1)
        }.getOrDefault(1)

        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                val acc = runCatching {
                    Settings.Global.getInt(contentResolver, "acc_status", 1)
                }.getOrDefault(1)
                if (lastAccStatus == 1 && acc == 0) {
                    handleEmergencyFlush()
                }
                lastAccStatus = acc
            }
        }
        accStatusObserver = observer
        runCatching {
            contentResolver.registerContentObserver(
                Settings.Global.getUriFor("acc_status"),
                false,
                observer
            )
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    "com.zqc.action.acc_disconnect",
                    "acc_disconnect",
                    "com.zqc.action.system_sleep",
                    "zqc.action.prepare.shutdown",
                    "zqc.action.prepare.system.sleep",
                    Intent.ACTION_SHUTDOWN -> {
                        handleEmergencyFlush(goAsync())
                    }
                }
            }
        }
        powerLossReceiver = receiver
        val filter = IntentFilter().apply {
            addAction("com.zqc.action.acc_disconnect")
            addAction("acc_disconnect")
            addAction("com.zqc.action.system_sleep")
            addAction("zqc.action.prepare.shutdown")
            addAction("zqc.action.prepare.system.sleep")
            addAction(Intent.ACTION_SHUTDOWN)
        }
        ContextCompat.registerReceiver(
            this,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        powerLossReceiverRegistered = true
    }

    private fun unregisterPowerLossObservers() {
        accStatusObserver?.let { observer ->
            runCatching { contentResolver.unregisterContentObserver(observer) }
        }
        accStatusObserver = null
        if (powerLossReceiverRegistered) {
            powerLossReceiver?.let { receiver ->
                runCatching { unregisterReceiver(receiver) }
            }
            powerLossReceiverRegistered = false
        }
        powerLossReceiver = null
    }

    private fun registerOemNavBarReceiver() {
        if (oemNavBarReceiverRegistered) return
        val receiver = OemNavBarReceiver()
        ContextCompat.registerReceiver(
            this,
            receiver,
            OemNavBarBridge.buildDynamicIntentFilter(),
            ContextCompat.RECEIVER_EXPORTED
        )
        oemNavBarReceiver = receiver
        oemNavBarReceiverRegistered = true
    }

    private fun unregisterOemNavBarReceiver() {
        if (oemNavBarReceiverRegistered) {
            oemNavBarReceiver?.let { receiver ->
                runCatching { unregisterReceiver(receiver) }
            }
            oemNavBarReceiverRegistered = false
        }
        oemNavBarReceiver = null
    }

    private fun handleEmergencyFlush(pendingResult: BroadcastReceiver.PendingResult? = null) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                ShutdownFlushCoordinator.executeUrgentFlush(
                    context = applicationContext,
                    onFlushDatabaseAndGpx = { flushBuffersForAccShutdown() }
                )
            } catch (_: Exception) {
            } finally {
                pendingResult?.finish()
                if (!_state.value.isRiding && !isMonitoringStandby) {
                    stopSelf()
                }
            }
        }
    }

    private fun pauseRide() {
        if (!isPaused) {
            isPaused = true
            pauseStartTimeMs = System.currentTimeMillis()
            _state.update { it.copy(isPaused = true) }
        }
    }

    private fun resumeRide() {
        if (isPaused) {
            isPaused = false
            timePausedMs += System.currentTimeMillis() - pauseStartTimeMs
            lastSpeedAbove5KmhMs = System.currentTimeMillis()
            lastLocation = null // prevent bad distance jump
            _state.update { it.copy(isPaused = false) }
        }
    }

    private fun resetPeaksInternal() {
        maxLeanLeft = 0.0
        maxLeanRight = 0.0
        peakLeanTracker.reset()
        maxSpeedKmh = 0.0
        maxAccelG = 0.0
        maxBrakingG = 0.0
        maxLateralG = 0.0
        _state.update {
            it.copy(
                peakLeanLeftDeg = 0.0,
                peakLeanRightDeg = 0.0,
                peakRollRateDegPerSec = 0.0,
                currentRollRateDegPerSec = 0.0,
                lastCornerScore = 0.0
            )
        }
        if (!_state.value.isRiding && !isMonitoringStandby) {
            stopSelf()
        }
    }

    private fun stopRide(autoStopped: Boolean = false) {
        if (!_state.value.isRiding) return

        if (isPaused) {
             timePausedMs += System.currentTimeMillis() - pauseStartTimeMs
        }

        unregisterSensors()
        removeLocationUpdates()

        dbFlushJob?.cancel()
        dbFlushJob = null
        uiUpdateJob?.cancel()
        uiUpdateJob = null
        dismissCrashAlert()

        lifecycleScope.launch(Dispatchers.IO) {
            flushBuffersToDatabase()
            if (BuildConfig.IS_DVR_LAUNCHER) {
                runCatching { DvrRecordHighlightManager.applyPendingRenames(applicationContext) }
            }

            // Finalize Ride Session
            val durationMs = (System.currentTimeMillis() - startTimeMs - timePausedMs).coerceAtLeast(0L)
            val durationSec = durationMs / 1000L
            val avgSpeed = if (durationSec > 0) {
                (accumulatedDistanceKm / (durationSec / 3600.0)).takeIf { it.isFinite() } ?: 0.0
            } else 0.0

            if (RideQualityFilter.shouldDiscardCompletedRide(avgSpeed, accumulatedDistanceKm, durationMs)) {
                val rideIdToDelete = synchronized(bufferLock) {
                    val id = activeRideId
                    activeRideId = 0L
                    currentActiveRideId = 0L
                    trackPointBuffer.clear()
                    cornerEventBuffer.clear()
                    sessionCorners.clear()
                    id
                }
                if (rideIdToDelete != 0L) {
                    runCatching { repository.deleteRideSession(rideIdToDelete) }
                    deleteRideExportFiles("gpx", rideIdToDelete)
                    deleteRideExportFiles("telemetry", rideIdToDelete)
                }
                accumulatedDistanceKm = 0.0
                timePausedMs = 0L
                isPaused = false
                lastTrackPointMs = 0L
                crashLoopClearedForRide = false
                _state.update { it.copy(isRiding = false) }
                FastResumeStateStore.updateAndPersistAsync(applicationContext) { snap ->
                    snap.copy(
                        savedWallMs = System.currentTimeMillis(),
                        rideRecording = RideRecordingSnapshot()
                    )
                }
                releaseWakeLockSafely()
                if (autoStopped && cachedAutoStartAbove5Kmh) {
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        startMonitoringStandby()
                    }
                } else {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return@launch
            }

            val recordedCorners = synchronized(bufferLock) { sessionCorners.toList() }
            val maxTurnInRate = recordedCorners.maxOfOrNull { it.maxRollRateDegPerSec }?.takeIf { it.isFinite() } ?: 0.0
            val avgScore = if (recordedCorners.isNotEmpty()) {
                recordedCorners.map { it.cornerScore }.average().takeIf { it.isFinite() } ?: 0.0
            } else 0.0
            val trailBrakingPct = if (recordedCorners.isNotEmpty()) {
                val countWithTrailBrake = recordedCorners.count {
                    it.peakBrakingG < MotorcycleSensorFusionEngine.TRAIL_BRAKING_MAX_LONG_G &&
                        it.apexLeanDeg > MotorcycleSensorFusionEngine.TRAIL_BRAKING_MIN_LEAN_DEG
                }
                ((countWithTrailBrake.toDouble() / recordedCorners.size) * 100.0).takeIf { it.isFinite() } ?: 0.0
            } else 0.0
            val finalElevationGain = accumulatedElevationGainMeters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

            val badge = fusionEngine.classifyRidingStyle(
                avgG = (maxBrakingG + maxAccelG + maxLateralG) / 3.0,
                maxLean = max(maxLeanLeft, maxLeanRight)
            )

            repository.updateRideSession(
                RideSessionEntity(
                    rideId = activeRideId,
                    motorcycleId = motorcycleId,
                    startTimeEpochMs = startTimeMs,
                    endTimeEpochMs = System.currentTimeMillis(),
                    distanceKm = accumulatedDistanceKm.takeIf { it.isFinite() } ?: 0.0,
                    avgSpeedKmh = avgSpeed.takeIf { it.isFinite() } ?: 0.0,
                    maxSpeedKmh = maxSpeedKmh.takeIf { it.isFinite() } ?: 0.0,
                    maxLeanLeftDeg = maxLeanLeft.takeIf { it.isFinite() } ?: 0.0,
                    maxLeanRightDeg = maxLeanRight.takeIf { it.isFinite() } ?: 0.0,
                    maxLateralG = maxLateralG.takeIf { it.isFinite() } ?: 0.0,
                    maxBrakingG = maxBrakingG.takeIf { it.isFinite() } ?: 0.0,
                    maxAccelG = maxAccelG.takeIf { it.isFinite() } ?: 0.0,
                    totalCornersCount = fusionEngine.totalCorners,
                    leftCornersCount = fusionEngine.leftCorners,
                    rightCornersCount = fusionEngine.rightCorners,
                    maxTurnInRateDegPerSec = maxTurnInRate,
                    trailBrakingScorePct = trailBrakingPct,
                    avgCornerScore = avgScore,
                    elevationGainMeters = finalElevationGain,
                    ridingStyleBadge = badge
                )
            )

            // Add distance to Motorcycle & trigger maintenance evaluation worker
            if (accumulatedDistanceKm > 0.0) {
                repository.addAccumulatedTrackedKm(motorcycleId, accumulatedDistanceKm)
            }
            runCatching {
                writeDurableRideGpxSnapshot(
                    rideId = activeRideId,
                    recordedCorners = recordedCorners,
                    writeRaceChronoCsv = true
                )
            }
            runCatching {
                androidx.work.WorkManager.getInstance(applicationContext).enqueue(
                    androidx.work.OneTimeWorkRequestBuilder<com.motogeek.telemetry.worker.MaintenanceCheckWorker>().build()
                )
            }
            runCatching {
                DriveSyncScheduler.enqueueWifiFullSync(applicationContext)
                DriveSyncScheduler.quickSync(applicationContext)
            }

            val lang = AppLang.fromCode(TelemetryPreferences(this@TelemetryForegroundService).appLanguageCode)
            val distFormatted = String.format(java.util.Locale.US, "%.1f", accumulatedDistanceKm)
            val rideTitle = if (autoStopped) {
                lang.pick(
                    "Ride Auto-Stopped ($distFormatted km • 5 min ≤ 5 km/h)",
                    "Jazda automaticky ukončená ($distFormatted km • 5 min ≤ 5 km/h)",
                    "หยุดบันทึกทริปอัตโนมัติ ($distFormatted กม. • 5 นาที ≤ 5 กม./ชม.)"
                )
            } else {
                lang.pick(
                    "Ride Recorded ($distFormatted km)",
                    "Jazda zaznamenaná ($distFormatted km)",
                    "บันทึกทริปแล้ว ($distFormatted กม.)"
                )
            }
            repository.logActivity(
                motorcycleId = motorcycleId,
                category = "RIDE",
                title = rideTitle,
                details = lang.pick(
                    "Peak Lean: ${maxLeanLeft.toInt()}°L / ${maxLeanRight.toInt()}°R • ${fusionEngine.totalCorners} corners • Style: $badge",
                    "Max náklon: ${maxLeanLeft.toInt()}°Ľ / ${maxLeanRight.toInt()}°P • ${fusionEngine.totalCorners} zákrut • Štýl: $badge",
                    "เอียงสูงสุด: ${maxLeanLeft.toInt()}°ซ้าย / ${maxLeanRight.toInt()}°ขวา • ${fusionEngine.totalCorners} โค้ง • สไตล์: $badge"
                )
            )

            synchronized(bufferLock) {
                activeRideId = 0L
                currentActiveRideId = 0L
            }
            lastTrackPointMs = 0L
            crashLoopClearedForRide = false
            _state.update { it.copy(isRiding = false) }
            FastResumeStateStore.updateAndPersistAsync(applicationContext) { snap ->
                snap.copy(
                    savedWallMs = System.currentTimeMillis(),
                    rideRecording = RideRecordingSnapshot()
                )
            }

            releaseWakeLockSafely()

            if (autoStopped && cachedAutoStartAbove5Kmh) {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    startMonitoringStandby()
                }
            } else {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun triggerCrashSosCountdown(wallClockMs: Long) {
        synchronized(sosLock) {
            if (_state.value.crashDetectedEpochMs != null) return
            val phone = cachedSosContactNumber
            if (phone.isBlank()) return
            _state.update {
                it.copy(
                    crashDetectedEpochMs = wallClockMs,
                    crashCountdownSec = SOS_COUNTDOWN_SECONDS
                )
            }
            startSosCountdownJob(phone)
        }
    }

    private fun startSosCountdownJob(phone: String) {
        sosCountdownJob?.cancel()
        sosCountdownJob = lifecycleScope.launch {
            for (sec in SOS_COUNTDOWN_SECONDS downTo 1) {
                if (_state.value.crashDetectedEpochMs == null) return@launch
                _state.update { it.copy(crashCountdownSec = sec) }
                postSosCountdownNotification(sec, phone)
                delay(1000L)
            }
            if (_state.value.crashDetectedEpochMs == null) return@launch
            _state.update { it.copy(crashCountdownSec = 0) }
            dispatchCrashSos(phone)
        }
    }

    private fun dismissCrashAlert() {
        sosCountdownJob?.cancel()
        sosCountdownJob = null
        crashDetector.reset()
        _state.update { it.copy(crashDetectedEpochMs = null, crashCountdownSec = null) }
        cancelSosNotification()
    }

    private fun cancelSosNotification() {
        try {
            getSystemService(NotificationManager::class.java)?.cancel(SOS_NOTIF_ID)
        } catch (_: Exception) {
        }
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun postSosCountdownNotification(secondsLeft: Int, phone: String) {
        if (!canPostNotifications()) return
        val localizedCtx = AppLang
            .fromCode(TelemetryPreferences(this).appLanguageCode)
            .localizedContext(this)
        val openAppIntent = PendingIntent.getActivity(
            this,
            SOS_OPEN_REQUEST_CODE,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val dismissIntent = PendingIntent.getService(
            this,
            SOS_DISMISS_REQUEST_CODE,
            Intent(this, TelemetryForegroundService::class.java).apply { action = ACTION_DISMISS_CRASH },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(this, SOS_CHANNEL_ID)
            .setContentTitle(localizedCtx.getString(R.string.nav_sos_countdown, secondsLeft))
            .setContentText("SOS → $phone")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, localizedCtx.getString(R.string.nav_sos_cancel), dismissIntent)
            .build()
        try {
            getSystemService(NotificationManager::class.java)?.notify(SOS_NOTIF_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    private fun dispatchCrashSos(phone: String) {
        val lat = lastLocation?.latitude?.takeIf { it.isFinite() } ?: _state.value.latitude
        val lon = lastLocation?.longitude?.takeIf { it.isFinite() } ?: _state.value.longitude
        val lang = AppLang.fromCode(TelemetryPreferences(this).appLanguageCode)
        val msg = lang.pick(
            "SOS KurveCounter! Crash detected at https://maps.google.com/?q=$lat,$lon",
            "SOS KurveCounter! Detegovaný pád na https://maps.google.com/?q=$lat,$lon",
            "SOS KurveCounter! ตรวจพบอุบัติเหตุที่ https://maps.google.com/?q=$lat,$lon"
        )

        var smsDispatched = false
        val hasSms = ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        if (hasSms) {
            try {
                val smsManager: SmsManager? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
                if (smsManager != null) {
                    smsManager.sendTextMessage(phone, null, msg, null, null)
                    smsDispatched = true
                }
            } catch (_: Exception) {
            }
        }

        val sendToIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).apply {
            putExtra("sms_body", msg)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        if (!smsDispatched) {
            try {
                startActivity(sendToIntent)
            } catch (_: Exception) {
            }
        }

        postSosDispatchedNotification(phone, smsDispatched, sendToIntent)
        crashDetector.reset()
        _state.update { it.copy(crashDetectedEpochMs = null, crashCountdownSec = null) }
    }

    private fun postSosDispatchedNotification(
        phone: String,
        smsDispatched: Boolean,
        sendToIntent: Intent
    ) {
        if (!canPostNotifications()) return
        val contentIntent = if (smsDispatched) {
            PendingIntent.getActivity(
                this,
                SOS_OPEN_REQUEST_CODE,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        } else {
            PendingIntent.getActivity(
                this,
                SOS_SEND_REQUEST_CODE,
                sendToIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }
        val lang = AppLang.fromCode(TelemetryPreferences(this).appLanguageCode)
        val title = if (smsDispatched) {
            lang.pick("SOS SMS sent → $phone", "SOS SMS odoslaná → $phone", "ส่ง SMS SOS แล้ว → $phone")
        } else {
            lang.pick("SOS alert → tap to send SMS ($phone)", "SOS upozornenie → ťuknite pre odoslanie SMS ($phone)", "แจ้งเตือน SOS → แตะเพื่อส่ง SMS ($phone)")
        }
        val notification = NotificationCompat.Builder(this, SOS_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(phone)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setOngoing(false)
            .build()
        try {
            getSystemService(NotificationManager::class.java)?.notify(SOS_NOTIF_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    companion object {
        @Volatile
        var currentActiveRideId: Long = 0L
            internal set

        fun resetPeaks() {
            _state.update { it.copy(peakLeanLeftDeg = 0.0, peakLeanRightDeg = 0.0, peakRollRateDegPerSec = 0.0) }
        }

        fun recordExternalForegroundLaunch(context: Context, packageName: String) {
            val pkg = packageName.trim()
            if (pkg.isEmpty()) return
            val nowMs = System.currentTimeMillis()
            MotoKeyAccessibilityService.lastForegroundPackage = pkg
            MotoKeyAccessibilityService.lastForegroundTimestampMs = nowMs
            if (pkg == "com.google.android.apps.maps") {
                FastResumeStateStore.updateAndPersistAsync(context.applicationContext) { snap ->
                    snap.copy(
                        savedWallMs = nowMs,
                        activeUiSurface = ActiveUiSurface.GOOGLE_MAPS
                    )
                }
            }
        }

        const val ACTION_RESET_PEAKS = "ACTION_RESET_PEAKS"
        const val ACTION_START_MONITORING = "ACTION_START_MONITORING"
        const val ACTION_STOP_MONITORING = "ACTION_STOP_MONITORING"
        const val ACTION_CALIBRATE_ZERO = "ACTION_CALIBRATE_ZERO"
        const val ACTION_SYNC_PREFS = "ACTION_SYNC_PREFS"
        const val ACTION_START_RIDE = "ACTION_START_RIDE"
        const val ACTION_STITCH_OR_RESUME_RIDE = "ACTION_STITCH_OR_RESUME_RIDE"
        const val ACTION_PAUSE_RIDE = "ACTION_PAUSE_RIDE"
        const val ACTION_RESUME_RIDE = "ACTION_RESUME_RIDE"
        const val ACTION_STOP_RIDE = "ACTION_STOP_RIDE"
        const val ACTION_DISMISS_CRASH = "ACTION_DISMISS_CRASH"
        const val ACTION_EMERGENCY_FLUSH = "com.motogeek.telemetry.ACTION_EMERGENCY_FLUSH"
        const val EXTRA_MOTORCYCLE_ID = "EXTRA_MOTORCYCLE_ID"
        const val EXTRA_RESUME_RIDE_ID = "EXTRA_RESUME_RIDE_ID"
        const val EXTRA_AUTO_START_IF_NONE = "EXTRA_AUTO_START_IF_NONE"

        const val AUTO_START_SPEED_THRESHOLD_KMH = 20.0
        const val AUTO_STOP_SPEED_THRESHOLD_KMH = 5.0
        const val AUTO_STOP_TIMEOUT_MS = 5 * 60 * 1000L

        private const val CHANNEL_ID = "telemetry_channel"
        private const val SOS_CHANNEL_ID = "telemetry_sos_channel"
        private const val NOTIF_ID = 1001
        private const val SOS_NOTIF_ID = 1002
        private const val SOS_COUNTDOWN_SECONDS = 30
        private const val SOS_OPEN_REQUEST_CODE = 101
        private const val SOS_DISMISS_REQUEST_CODE = 102
        private const val SOS_SEND_REQUEST_CODE = 103
        private const val WAKE_LOCK_TIMEOUT_MS = 4 * 60 * 60 * 1000L
        private const val WAKE_LOCK_RENEW_INTERVAL_MS = 3 * 60 * 60 * 1000L

        private val _state = MutableStateFlow(LiveTelemetryState())
        val state: StateFlow<LiveTelemetryState> = _state.asStateFlow()
    }
}
