package com.motogeek.telemetry.domain.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.motogeek.telemetry.BuildConfig
import com.motogeek.telemetry.service.TelemetryPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class BleTpmsReading(
    val wheelLabel: String, // "FL", "FR", "RL", "RR"
    val pressurePsi: Double,
    val temperatureC: Double,
    val batteryPct: Int = 100,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class BleObd2Reading(
    val coolantTempC: Double? = null,
    val batteryVoltageV: Double? = null,
    val engineRpm: Int? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val throttlePct: Double? = null,
    val engineLoadPct: Double? = null,
    val ecuSpeedKmh: Int? = null,
    val estimatedGear: String? = null,
    val intakeAirTempC: Double? = null,
    val intakeMapKpa: Int? = null,
    val timingAdvanceDeg: Double? = null,
    val stftPct: Double? = null,
    val ltftPct: Double? = null,
    val fuelLevelPct: Double? = null,
    val baroKpa: Int? = null,
    val controlModuleVoltageV: Double? = null,
    val engineRuntimeSec: Int? = null,
    val distanceWithMilKm: Int? = null,
    val distanceSinceClearKm: Int? = null,
    val odometerKm: Double? = null,
    val milOn: Boolean = false,
    val dtcCount: Int = 0,
    val storedDtcs: List<Obd2DtcCode> = emptyList(),
    val pendingDtcs: List<Obd2DtcCode> = emptyList(),
    val vin: String? = null,
    val peakRpm: Int? = null,
    val peakCoolantTempC: Double? = null,
    val peakThrottlePct: Double? = null,
    val minBatteryVoltageV: Double? = null,
    val supportedPids: Set<Int> = emptySet(),
    val protocolName: String? = null,
    val adapterFirmware: String? = null,
    val adapterName: String? = null,
    val transportType: String? = null,
    val batteryHealth: Obd2BatteryHealth = Obd2BatteryHealth.UNKNOWN,
    val fuelSystemStatus: String? = null,
    val o2SensorVoltageV: Double? = null,
    val o2SensorStftPct: Double? = null,
    val thermalState: Obd2EngineThermalState = Obd2EngineThermalState.UNKNOWN,
    val shiftLightLevel: Obd2ShiftLightLevel = Obd2ShiftLightLevel.OFF
)

data class BleTelemetrySnapshot(
    val isScanning: Boolean = false,
    val frontTpms: BleTpmsReading? = null,
    val rearTpms: BleTpmsReading? = null,
    val obd2: BleObd2Reading? = null,
    val warningMessage: String? = null,
    val obdConnectionState: Obd2ConnectionState = Obd2ConnectionState.DISCONNECTED,
    val obdStatusDetail: String? = null,
    val obdPaused: Boolean = false,
    val lastDtcScanAtMs: Long? = null,
    val lastClearDtcResult: String? = null,
    val obdTransportMode: Obd2TransportMode = Obd2TransportMode.AUTO,
    val a2dpAudioConnected: Boolean = false
)

/**
 * Dual-mode BLE-first + Bluetooth Classic SPP (RFCOMM) Telemetry Manager for TPMS beacons
 * and ELM327 / Vgate vLinker OBD-II adapters with A2DP headphone coexistence safeguards.
 */
class BleTelemetryManager(private val context: Context) {
    private val protocolPrefs by lazy {
        context.getSharedPreferences(PROTOCOL_PREFS_NAME, Context.MODE_PRIVATE)
    }

    @Volatile
    private var transportMode: Obd2TransportMode =
        Obd2TransportMode.fromCode(TelemetryPreferences(context).obd2TransportMode)

    private val _snapshot = MutableStateFlow(BleTelemetrySnapshot(obdTransportMode = transportMode))
    val snapshot: StateFlow<BleTelemetrySnapshot> = _snapshot.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gattLock = Any()
    private val sppLock = Any()
    private val autoConnectLock = Any()

    private var scanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    private var scanTimeoutJob: Job? = null

    @Volatile
    private var obdGatt: BluetoothGatt? = null
    @Volatile
    private var activeBleChunks: Channel<String>? = null
    @Volatile
    private var activeBleConnected: CompletableDeferred<Boolean>? = null
    @Volatile
    private var activeBleReady: CompletableDeferred<Boolean>? = null
    @Volatile
    private var activeBleWriteAck: CompletableDeferred<Boolean>? = null

    private enum class ActiveObdMode {
        STANDARD_OBD2,
        SUZUKI_SDS
    }

    private data class ObdNegotiationResult(
        val mode: ActiveObdMode,
        val supportedPids: Set<Int>,
        val protocolName: String?
    )

    @Volatile
    private var sppSocket: BluetoothSocket? = null
    private var obdAutoConnectJob: Job? = null
    private val reconnectSignal = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var obdPausedFlag: Boolean = false
    @Volatile
    private var dtcRescanRequested: Boolean = false
    @Volatile
    private var clearDtcRequested: Boolean = false
    @Volatile
    private var preferredDeviceAddress: String? = null
    @Volatile
    private var lastBleObdAddress: String? = protocolPrefs.getString(KEY_LAST_BLE_OBD_ADDRESS, null)
        ?.takeIf { it.isNotBlank() }
    @Volatile
    private var lastBleObdName: String? = protocolPrefs.getString(KEY_LAST_BLE_OBD_NAME, null)
        ?.takeIf { it.isNotBlank() }
    @Volatile
    private var discoveredBleCandidate: Pair<BluetoothDevice, String>? = null
    private var reconnectFailureCount: Int = 0

    init {
        activeInstance = WeakReference(this)
    }

    fun hasBlePermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasBtConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun getBluetoothAdapter(): BluetoothAdapter? {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice?): String? {
        if (device == null) return null
        return try {
            device.name
        } catch (_: SecurityException) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    fun startScanning() {
        if (!hasBlePermissions()) return
        val adapter = getBluetoothAdapter() ?: return
        if (!adapter.isEnabled) return
        val leScanner = adapter.bluetoothLeScanner ?: return

        // Always stop any active scan first to avoid leaking ScanCallback registrations.
        if (scanCallback != null || scanTimeoutJob != null) {
            stopScanning()
        }
        scanner = leScanner

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                parseScanResult(result)
            }

            override fun onScanFailed(errorCode: Int) {
                scanTimeoutJob?.cancel()
                scanTimeoutJob = null
                if (scanCallback === this) {
                    scanCallback = null
                }
                _snapshot.update { it.copy(isScanning = false) }
            }
        }
        scanCallback = cb
        _snapshot.update { it.copy(isScanning = true) }
        try {
            leScanner.startScan(emptyList<ScanFilter>(), settings, cb)
            scanTimeoutJob?.cancel()
            scanTimeoutJob = scope.launch {
                delay(SCAN_TIMEOUT_MS)
                stopScanning()
            }
        } catch (_: Exception) {
            scanTimeoutJob?.cancel()
            scanTimeoutJob = null
            scanCallback = null
            _snapshot.update { it.copy(isScanning = false) }
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScanning() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        val cb = scanCallback
        scanCallback = null
        if (cb != null) {
            try {
                scanner?.stopScan(cb)
            } catch (_: Exception) {}
        }
        _snapshot.update { it.copy(isScanning = false) }
    }

    fun startObd2AutoConnect() {
        synchronized(autoConnectLock) {
            if (obdAutoConnectJob?.isActive == true) {
                reconnectSignal.trySend(Unit)
                return
            }
            obdAutoConnectJob = scope.launch {
                runObdAutoConnectLoop()
            }
        }
    }

    fun setTransportMode(mode: Obd2TransportMode) {
        TelemetryPreferences(context).obd2TransportMode = mode.code
        transportMode = mode
        reconnectFailureCount = 0
        discoveredBleCandidate = null
        closeSppSocket()
        closeBleGatt()
        _snapshot.update {
            it.copy(
                obdTransportMode = mode,
                obdStatusDetail = "Switching OBD-II to ${mode.label}..."
            )
        }
        if (!obdPausedFlag) {
            startObd2AutoConnect()
        }
        reconnectSignal.trySend(Unit)
    }

    fun pauseObd2() {
        obdPausedFlag = true
        closeSppSocket()
        closeBleGatt()
        _snapshot.update {
            it.copy(
                obdPaused = true,
                obdConnectionState = Obd2ConnectionState.PAUSED,
                obdStatusDetail = "OBD-II paused"
            )
        }
        reconnectSignal.trySend(Unit)
    }

    fun resumeObd2() {
        obdPausedFlag = false
        _snapshot.update {
            it.copy(
                obdPaused = false,
                obdStatusDetail = "Resuming OBD-II..."
            )
        }
        startObd2AutoConnect()
        reconnectSignal.trySend(Unit)
    }

    fun reconnectObd2Now() {
        obdPausedFlag = false
        reconnectFailureCount = 0
        closeSppSocket()
        closeBleGatt()
        _snapshot.update {
            it.copy(
                obdPaused = false,
                obdStatusDetail = "Reconnecting OBD-II..."
            )
        }
        startObd2AutoConnect()
        reconnectSignal.trySend(Unit)
    }

    fun requestDtcRescan() {
        dtcRescanRequested = true
    }

    fun requestClearDtcs() {
        val currentRpm = _snapshot.value.obd2?.engineRpm ?: 0
        if (currentRpm > 0) {
            _snapshot.update {
                it.copy(lastClearDtcResult = "Stop engine (0 RPM) before clearing DTCs")
            }
            return
        }
        if (sppSocket == null && obdGatt == null) {
            _snapshot.update {
                it.copy(lastClearDtcResult = "OBD-II adapter not connected")
            }
            return
        }
        clearDtcRequested = true
        _snapshot.update {
            it.copy(lastClearDtcResult = "Clearing DTCs...")
        }
    }

    fun resetTripPeaks() {
        _snapshot.update { current ->
            val prev = current.obd2 ?: return@update current
            val currentVoltage = prev.batteryVoltageV ?: prev.controlModuleVoltageV
            val reset = prev.copy(
                peakRpm = prev.engineRpm,
                peakCoolantTempC = prev.coolantTempC,
                peakThrottlePct = prev.throttlePct,
                minBatteryVoltageV = currentVoltage?.takeIf { it > 0.1 }
            )
            current.copy(obd2 = reset)
        }
    }

    fun notifyBluetoothDeviceConnected(name: String?, address: String?) {
        if (!Obd2Protocol.isObdAdapterName(name)) return
        if (transportMode == Obd2TransportMode.BLE_ONLY && Obd2Protocol.isClassicHintAdapterName(name)) {
            return
        }
        if (!address.isNullOrBlank()) {
            preferredDeviceAddress = address
        }
        reconnectFailureCount = 0
        if (!obdPausedFlag) {
            startObd2AutoConnect()
            reconnectSignal.trySend(Unit)
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnectObd2() {
        synchronized(autoConnectLock) {
            obdAutoConnectJob?.cancel()
            obdAutoConnectJob = null
        }
        closeSppSocket()
        closeBleGatt()
        reconnectFailureCount = 0
        _snapshot.update {
            it.copy(
                obdConnectionState = Obd2ConnectionState.DISCONNECTED,
                obdStatusDetail = "Disconnected"
            )
        }
    }

    private fun closeSppSocket() {
        synchronized(sppLock) {
            val sock = sppSocket
            sppSocket = null
            try {
                sock?.close()
            } catch (_: Exception) {}
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeBleGatt() {
        val gatt: BluetoothGatt?
        val chunks: Channel<String>?
        val connected: CompletableDeferred<Boolean>?
        val ready: CompletableDeferred<Boolean>?
        val writeAck: CompletableDeferred<Boolean>?
        synchronized(gattLock) {
            gatt = obdGatt
            obdGatt = null
            chunks = activeBleChunks
            activeBleChunks = null
            connected = activeBleConnected
            activeBleConnected = null
            ready = activeBleReady
            activeBleReady = null
            writeAck = activeBleWriteAck
            activeBleWriteAck = null
        }
        connected?.complete(false)
        ready?.complete(false)
        writeAck?.complete(false)
        chunks?.close()
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    private fun isA2dpConnected(): Boolean {
        val audioConnected = try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            } == true
        } catch (_: Exception) {
            false
        }
        if (audioConnected) return true
        if (!hasBtConnectPermission()) return false
        return try {
            getBluetoothAdapter()?.getProfileConnectionState(BluetoothProfile.A2DP) ==
                BluetoothProfile.STATE_CONNECTED
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun isA2dpConnecting(): Boolean {
        if (!hasBtConnectPermission()) return false
        return try {
            getBluetoothAdapter()?.getProfileConnectionState(BluetoothProfile.A2DP) ==
                BluetoothProfile.STATE_CONNECTING
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun updateA2dpConnectedFlag(connected: Boolean) {
        if (_snapshot.value.a2dpAudioConnected != connected) {
            _snapshot.update { it.copy(a2dpAudioConnected = connected) }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun runObdAutoConnectLoop() {
        while (scope.isActive) {
            updateA2dpConnectedFlag(isA2dpConnected())
            if (obdPausedFlag) {
                closeSppSocket()
                closeBleGatt()
                _snapshot.update {
                    it.copy(
                        obdPaused = true,
                        obdConnectionState = Obd2ConnectionState.PAUSED,
                        obdStatusDetail = "OBD-II paused"
                    )
                }
                reconnectSignal.receive()
                continue
            }

            if (!hasBtConnectPermission()) {
                _snapshot.update {
                    it.copy(
                        obdConnectionState = Obd2ConnectionState.DISCONNECTED,
                        obdStatusDetail = "Bluetooth permission required"
                    )
                }
                withTimeoutOrNull(10_000L) { reconnectSignal.receive() }
                continue
            }

            val adapter = getBluetoothAdapter()
            if (adapter == null || !adapter.isEnabled) {
                _snapshot.update {
                    it.copy(
                        obdConnectionState = Obd2ConnectionState.DISCONNECTED,
                        obdStatusDetail = "Bluetooth disabled"
                    )
                }
                withTimeoutOrNull(5_000L) { reconnectSignal.receive() }
                continue
            }

            val mode = transportMode
            var ranSession = false

            // 1. BLE-first phase (music-safe: never touches Classic BR/EDR A2DP link)
            if (mode == Obd2TransportMode.AUTO || mode == Obd2TransportMode.BLE_ONLY) {
                val pendingCandidate = discoveredBleCandidate
                discoveredBleCandidate = null
                if (pendingCandidate != null && !obdPausedFlag && scope.isActive) {
                    ranSession = connectAndRunBleSession(
                        device = pendingCandidate.first,
                        deviceName = pendingCandidate.second,
                        connectTimeoutMs = BLE_SCAN_CONNECT_TIMEOUT_MS
                    )
                }

                if (!ranSession && !obdPausedFlag && scope.isActive) {
                    val savedAddr = lastBleObdAddress
                    if (!savedAddr.isNullOrBlank()) {
                        val savedDev = try {
                            adapter.getRemoteDevice(savedAddr)
                        } catch (_: IllegalArgumentException) {
                            null
                        }
                        if (savedDev != null) {
                            val label = safeDeviceName(savedDev)?.takeIf { it.isNotBlank() }
                                ?: lastBleObdName
                                ?: savedAddr
                            ranSession = connectAndRunBleSession(
                                device = savedDev,
                                deviceName = label,
                                connectTimeoutMs = BLE_DIRECT_CONNECT_TIMEOUT_MS
                            )
                        }
                    }
                }

                if (!ranSession && !obdPausedFlag && scope.isActive && hasBlePermissions()) {
                    _snapshot.update {
                        it.copy(
                            obdConnectionState = Obd2ConnectionState.CONNECTING,
                            obdStatusDetail = "Scanning BLE OBD-II..."
                        )
                    }
                    val scanned = findBleObdDevice(adapter, BLE_SCAN_DURATION_MS)
                    if (scanned != null && !obdPausedFlag && scope.isActive) {
                        ranSession = connectAndRunBleSession(
                            device = scanned.first,
                            deviceName = scanned.second,
                            connectTimeoutMs = BLE_SCAN_CONNECT_TIMEOUT_MS
                        )
                    }
                }

                if (ranSession || mode == Obd2TransportMode.BLE_ONLY ||
                    (BuildConfig.IS_DVR_LAUNCHER && lastBleObdAddress != null)
                ) {
                    if (!obdPausedFlag && scope.isActive) {
                        if (!ranSession) {
                            _snapshot.update {
                                it.copy(
                                    obdConnectionState = Obd2ConnectionState.DISCONNECTED,
                                    obdStatusDetail = if (mode == Obd2TransportMode.BLE_ONLY) {
                                        "Waiting for BLE OBD-II (Key ON)"
                                    } else {
                                        "Waiting for ignition (Key ON)"
                                    }
                                )
                            }
                        }
                        val backoffMs = BACKOFF_SCHEDULE_MS[
                            reconnectFailureCount.coerceIn(0, BACKOFF_SCHEDULE_MS.lastIndex)
                        ]
                        reconnectFailureCount =
                            (reconnectFailureCount + 1).coerceAtMost(BACKOFF_SCHEDULE_MS.lastIndex)
                        withTimeoutOrNull(backoffMs) { reconnectSignal.receive() }
                    }
                    continue
                }
            }

            // 2. Classic SPP fallback / SPP_ONLY phase (with A2DP handshake guard & pacing)
            if (isA2dpConnecting()) {
                _snapshot.update {
                    it.copy(
                        obdConnectionState = Obd2ConnectionState.DISCONNECTED,
                        obdStatusDetail = "Waiting for BT audio handshake..."
                    )
                }
                withTimeoutOrNull(4_000L) { reconnectSignal.receive() }
                continue
            }

            val bonded = try {
                adapter.bondedDevices.orEmpty()
            } catch (_: SecurityException) {
                emptySet()
            }

            val targetDevice = bonded
                .mapNotNull { dev ->
                    val name = safeDeviceName(dev)
                    val isBleOnly = try {
                        dev.type == BluetoothDevice.DEVICE_TYPE_LE
                    } catch (_: SecurityException) {
                        false
                    }
                    val isPreferred = !preferredDeviceAddress.isNullOrBlank() &&
                        dev.address == preferredDeviceAddress
                    val score = Obd2Protocol.selectPreferredSppDeviceScore(
                        name = name,
                        isBleOnlyDeviceType = isBleOnly,
                        isPreferredAddress = isPreferred
                    )
                    if (score != null) dev to score else null
                }
                .maxByOrNull { it.second }
                ?.first

            if (targetDevice == null) {
                _snapshot.update {
                    it.copy(
                        obdConnectionState = Obd2ConnectionState.DISCONNECTED,
                        obdStatusDetail = if (mode == Obd2TransportMode.SPP_ONLY) {
                            "No paired Classic SPP OBD-II"
                        } else {
                            "No OBD-II adapter found"
                        }
                    )
                }
                withTimeoutOrNull(10_000L) { reconnectSignal.receive() }
                continue
            }

            val deviceName = safeDeviceName(targetDevice) ?: targetDevice.address
            _snapshot.update {
                it.copy(
                    obdConnectionState = Obd2ConnectionState.CONNECTING,
                    obdStatusDetail = "Connecting SPP to $deviceName..."
                )
            }

            var socket: BluetoothSocket? = null
            try {
                try {
                    if (adapter.isDiscovering) {
                        adapter.cancelDiscovery()
                    }
                } catch (_: Exception) {}

                socket = connectSppSocket(targetDevice)
                if (obdPausedFlag || !scope.isActive || transportMode == Obd2TransportMode.BLE_ONLY) {
                    try { socket.close() } catch (_: Exception) {}
                    continue
                }

                synchronized(sppLock) {
                    sppSocket = socket
                }
                reconnectFailureCount = 0
                _snapshot.update {
                    it.copy(
                        obdConnectionState = Obd2ConnectionState.INITIALIZING,
                        obdStatusDetail = "Initializing $deviceName (SPP)..."
                    )
                }

                runSppSession(socket, deviceName)

                _snapshot.update {
                    it.copy(
                        obdConnectionState = if (obdPausedFlag) Obd2ConnectionState.PAUSED else Obd2ConnectionState.DISCONNECTED,
                        obdStatusDetail = if (obdPausedFlag) "OBD-II paused" else "Waiting for ignition (Key ON)"
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: SecurityException) {
                _snapshot.update {
                    it.copy(
                        obdConnectionState = Obd2ConnectionState.ERROR,
                        obdStatusDetail = "Bluetooth permission denied"
                    )
                }
            } catch (_: IOException) {
                _snapshot.update {
                    it.copy(
                        obdConnectionState = if (obdPausedFlag) Obd2ConnectionState.PAUSED else Obd2ConnectionState.DISCONNECTED,
                        obdStatusDetail = if (obdPausedFlag) "OBD-II paused" else "Waiting for ignition (Key ON)"
                    )
                }
            } finally {
                synchronized(sppLock) {
                    if (sppSocket === socket) {
                        sppSocket = null
                    }
                }
                try { socket?.close() } catch (_: Exception) {}
            }

            if (!obdPausedFlag && scope.isActive) {
                val backoffMs = BACKOFF_SCHEDULE_MS[
                    reconnectFailureCount.coerceIn(0, BACKOFF_SCHEDULE_MS.lastIndex)
                ]
                reconnectFailureCount =
                    (reconnectFailureCount + 1).coerceAtMost(BACKOFF_SCHEDULE_MS.lastIndex)
                withTimeoutOrNull(backoffMs) { reconnectSignal.receive() }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun findBleObdDevice(
        adapter: BluetoothAdapter,
        scanDurationMs: Long
    ): Pair<BluetoothDevice, String>? {
        if (!hasBlePermissions()) return null
        val leScanner = adapter.bluetoothLeScanner ?: return null
        val matchDeferred = CompletableDeferred<Pair<BluetoothDevice, String>?>()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val record = result.scanRecord
                val name = safeDeviceName(device)?.takeIf { it.isNotBlank() }
                    ?: record?.deviceName.orEmpty()
                val serviceUuids = record?.serviceUuids.orEmpty()
                    .map { it.uuid.toString().lowercase(Locale.US) }
                val score = Obd2Protocol.selectPreferredBleDeviceScore(
                    name = name,
                    serviceUuids = serviceUuids,
                    isPreferredAddress = device.address == lastBleObdAddress
                ) ?: return
                if (score >= 0) {
                    matchDeferred.complete(device to name.ifBlank { device.address })
                }
            }

            override fun onScanFailed(errorCode: Int) {
                matchDeferred.complete(null)
            }
        }
        return try {
            leScanner.startScan(emptyList<ScanFilter>(), settings, cb)
            withTimeoutOrNull(scanDurationMs) { matchDeferred.await() }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        } finally {
            try {
                leScanner.stopScan(cb)
            } catch (_: Exception) {}
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun connectAndRunBleSession(
        device: BluetoothDevice,
        deviceName: String,
        connectTimeoutMs: Long
    ): Boolean {
        if (!hasBtConnectPermission() || obdPausedFlag) return false

        closeBleGatt()
        val connectedDeferred = CompletableDeferred<Boolean>()
        val readyDeferred = CompletableDeferred<Boolean>()
        val bleChunks = Channel<String>(Channel.UNLIMITED)
        val mtuHandled = AtomicBoolean(false)
        val discoveredOnce = AtomicBoolean(false)
        val negotiatedMtu = AtomicInteger(23)
        val rxChar = AtomicReference<BluetoothGattCharacteristic?>(null)
        val txChar = AtomicReference<BluetoothGattCharacteristic?>(null)
        var mtuFallbackJob: Job? = null
        var descriptorFallbackJob: Job? = null
        var gattRef: BluetoothGatt? = null

        _snapshot.update {
            it.copy(
                obdConnectionState = Obd2ConnectionState.CONNECTING,
                obdStatusDetail = "Connecting BLE ($deviceName)..."
            )
        }

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (obdGatt !== gatt) {
                    if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        try { gatt.close() } catch (_: Exception) {}
                    }
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    connectedDeferred.complete(true)
                    _snapshot.update {
                        it.copy(
                            obdConnectionState = Obd2ConnectionState.INITIALIZING,
                            obdStatusDetail = "Negotiating BLE MTU ($deviceName)..."
                        )
                    }
                    val requested = try {
                        gatt.requestMtu(247)
                    } catch (_: Exception) {
                        false
                    }
                    if (!requested) {
                        if (mtuHandled.compareAndSet(false, true)) {
                            try { gatt.discoverServices() } catch (_: SecurityException) {
                                readyDeferred.complete(false)
                            }
                        }
                    } else {
                        mtuFallbackJob?.cancel()
                        mtuFallbackJob = scope.launch {
                            delay(1_200L)
                            if (obdGatt === gatt && mtuHandled.compareAndSet(false, true)) {
                                try { gatt.discoverServices() } catch (_: SecurityException) {
                                    readyDeferred.complete(false)
                                }
                            }
                        }
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    connectedDeferred.complete(false)
                    readyDeferred.complete(false)
                    activeBleWriteAck?.complete(false)
                    bleChunks.close()
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                if (obdGatt !== gatt) return
                mtuFallbackJob?.cancel()
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    negotiatedMtu.set(mtu.coerceIn(23, 512))
                }
                if (mtuHandled.compareAndSet(false, true)) {
                    try {
                        gatt.discoverServices()
                    } catch (_: SecurityException) {
                        readyDeferred.complete(false)
                    }
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (obdGatt !== gatt || !discoveredOnce.compareAndSet(false, true)) return
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    readyDeferred.complete(false)
                    return
                }
                val service = gatt.services.firstOrNull { svc ->
                    Obd2Protocol.isObdBleServiceUuid(svc.uuid.toString())
                }
                if (service == null) {
                    Log.w(TAG, "No supported OBD BLE GATT service on $deviceName")
                    readyDeferred.complete(false)
                    return
                }

                val rxPrefixes = listOf("00002af0", "0000fff1", "0000ffe1")
                val txPrefixes = listOf("00002af1", "0000fff2", "0000ffe1")
                val notifyMask = BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                    BluetoothGattCharacteristic.PROPERTY_INDICATE
                val writeMask = BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                    BluetoothGattCharacteristic.PROPERTY_WRITE

                val notifyCandidates = service.characteristics.filter { (it.properties and notifyMask) != 0 }
                val writeCandidates = service.characteristics.filter { (it.properties and writeMask) != 0 }

                val selectedRx = rxPrefixes.firstNotNullOfOrNull { prefix ->
                    notifyCandidates.firstOrNull { it.uuid.toString().lowercase(Locale.US).startsWith(prefix) }
                } ?: notifyCandidates.firstOrNull()
                val selectedTx = txPrefixes.firstNotNullOfOrNull { prefix ->
                    writeCandidates.firstOrNull { it.uuid.toString().lowercase(Locale.US).startsWith(prefix) }
                } ?: writeCandidates.firstOrNull()

                if (selectedRx == null || selectedTx == null) {
                    Log.w(TAG, "Missing RX/TX GATT characteristics on $deviceName")
                    readyDeferred.complete(false)
                    return
                }

                rxChar.set(selectedRx)
                txChar.set(selectedTx)
                try {
                    gatt.setCharacteristicNotification(selectedRx, true)
                    val cccd = selectedRx.getDescriptor(CCCD_UUID)
                    if (cccd != null) {
                        val value = if ((selectedRx.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        } else {
                            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                        }
                        if (writeCccdDescriptor(gatt, cccd, value)) {
                            descriptorFallbackJob?.cancel()
                            descriptorFallbackJob = scope.launch {
                                delay(DESCRIPTOR_WRITE_TIMEOUT_MS)
                                if (obdGatt === gatt) {
                                    readyDeferred.complete(true)
                                }
                            }
                            return
                        }
                    }
                    readyDeferred.complete(true)
                } catch (_: SecurityException) {
                    readyDeferred.complete(false)
                }
            }

            override fun onDescriptorWrite(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int
            ) {
                if (obdGatt !== gatt || descriptor.uuid != CCCD_UUID) return
                descriptorFallbackJob?.cancel()
                readyDeferred.complete(status == BluetoothGatt.GATT_SUCCESS || rxChar.get() != null)
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                if (obdGatt !== gatt) return
                activeBleWriteAck?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                if (obdGatt !== gatt) return
                bleChunks.trySend(value.toString(Charsets.US_ASCII))
            }

            @Suppress("DEPRECATION")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU || obdGatt !== gatt) return
                val chunk = characteristic.value?.toString(Charsets.US_ASCII).orEmpty()
                if (chunk.isNotEmpty()) {
                    bleChunks.trySend(chunk)
                }
            }
        }

        try {
            val gatt = try {
                device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            } catch (_: SecurityException) {
                return false
            } catch (_: Exception) {
                return false
            } ?: return false

            gattRef = gatt
            synchronized(gattLock) {
                obdGatt = gatt
                activeBleChunks = bleChunks
                activeBleConnected = connectedDeferred
                activeBleReady = readyDeferred
            }

            val isConnected = withTimeoutOrNull(connectTimeoutMs) { connectedDeferred.await() } == true
            if (!isConnected || obdPausedFlag || !scope.isActive) {
                return false
            }

            val isReady = withTimeoutOrNull(BLE_READY_TIMEOUT_MS) { readyDeferred.await() } == true
            val resolvedTxChar = txChar.get()
            if (!isReady || obdPausedFlag || !scope.isActive || resolvedTxChar == null) {
                return false
            }

            val effectiveName = safeDeviceName(device)?.takeIf { it.isNotBlank() } ?: deviceName
            lastBleObdAddress = device.address
            lastBleObdName = effectiveName
            protocolPrefs.edit()
                .putString(KEY_LAST_BLE_OBD_ADDRESS, device.address)
                .putString(KEY_LAST_BLE_OBD_NAME, effectiveName)
                .apply()
            reconnectFailureCount = 0

            _snapshot.update {
                it.copy(
                    obdConnectionState = Obd2ConnectionState.INITIALIZING,
                    obdStatusDetail = "Initializing $effectiveName (BLE)..."
                )
            }

            val writeType = if ((resolvedTxChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            }
            val writeAckTimeoutMs = if (writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) 150L else 450L

            suspend fun bleWrite(cmd: String) {
                val payload = (cmd + "\r").toByteArray(Charsets.US_ASCII)
                val chunkSize = (negotiatedMtu.get() - 3).coerceAtLeast(20)
                var offset = 0
                while (offset < payload.size) {
                    if (obdGatt !== gatt || bleChunks.isClosedForReceive) {
                        throw IOException("BLE GATT closed during write")
                    }
                    val end = (offset + chunkSize).coerceAtMost(payload.size)
                    val chunk = payload.copyOfRange(offset, end)
                    val ack = CompletableDeferred<Boolean>()
                    activeBleWriteAck = ack
                    val dispatched = try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            gatt.writeCharacteristic(resolvedTxChar, chunk, writeType) == BluetoothStatusCodes.SUCCESS
                        } else {
                            @Suppress("DEPRECATION")
                            resolvedTxChar.writeType = writeType
                            @Suppress("DEPRECATION")
                            resolvedTxChar.value = chunk
                            @Suppress("DEPRECATION")
                            gatt.writeCharacteristic(resolvedTxChar)
                        }
                    } catch (_: Exception) {
                        false
                    }
                    if (!dispatched) {
                        activeBleWriteAck = null
                        throw IOException("BLE writeCharacteristic failed")
                    }
                    withTimeoutOrNull(writeAckTimeoutMs) { ack.await() }
                    activeBleWriteAck = null
                    offset = end
                }
            }

            suspend fun bleQuery(cmd: String, timeoutMs: Long): String {
                while (bleChunks.tryReceive().isSuccess) {
                    // Drain stale bytes before issuing next command
                }
                bleWrite(cmd)

                val sb = StringBuilder()
                val deadline = System.currentTimeMillis() + timeoutMs
                while (true) {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0L) break
                    val chunkResult = withTimeoutOrNull(remaining) {
                        bleChunks.receiveCatching()
                    } ?: break
                    if (chunkResult.isClosed) {
                        throw IOException("BLE stream closed")
                    }
                    val chunk = chunkResult.getOrNull() ?: break
                    sb.append(chunk)
                    if (chunk.contains('>')) break
                }
                return sb.toString()
            }

            runObdSession(
                query = ::bleQuery,
                deviceName = effectiveName,
                transportType = "BLE",
                isActiveSession = { obdGatt === gatt && !bleChunks.isClosedForReceive },
                isClassicSpp = false
            )

            _snapshot.update {
                it.copy(
                    obdConnectionState = if (obdPausedFlag) Obd2ConnectionState.PAUSED else Obd2ConnectionState.DISCONNECTED,
                    obdStatusDetail = if (obdPausedFlag) "OBD-II paused" else "Waiting for ignition (Key ON)"
                )
            }
            return true
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: IOException) {
            _snapshot.update {
                it.copy(
                    obdConnectionState = if (obdPausedFlag) Obd2ConnectionState.PAUSED else Obd2ConnectionState.DISCONNECTED,
                    obdStatusDetail = if (obdPausedFlag) "OBD-II paused" else "Waiting for ignition (Key ON)"
                )
            }
            return true
        } finally {
            mtuFallbackJob?.cancel()
            descriptorFallbackJob?.cancel()
            activeBleWriteAck?.complete(false)
            bleChunks.close()
            synchronized(gattLock) {
                if (obdGatt === gattRef) {
                    obdGatt = null
                }
                if (activeBleChunks === bleChunks) {
                    activeBleChunks = null
                }
                if (activeBleConnected === connectedDeferred) {
                    activeBleConnected = null
                }
                if (activeBleReady === readyDeferred) {
                    activeBleReady = null
                }
                activeBleWriteAck = null
            }
            try {
                gattRef?.disconnect()
                gattRef?.close()
            } catch (_: Exception) {}
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCccdDescriptor(
        gatt: BluetoothGatt,
        cccd: BluetoothGattDescriptor,
        value: ByteArray
    ): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(cccd)
            }
        } catch (_: Exception) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectSppSocket(device: BluetoothDevice): BluetoothSocket {
        var insecure: BluetoothSocket? = null
        try {
            insecure = device.createInsecureRfcommSocketToServiceRecord(Obd2Protocol.SPP_UUID)
            insecure.connect()
            return insecure
        } catch (insecureEx: IOException) {
            try { insecure?.close() } catch (_: Exception) {}
            val secure = device.createRfcommSocketToServiceRecord(Obd2Protocol.SPP_UUID)
            try {
                secure.connect()
                return secure
            } catch (secureEx: IOException) {
                try { secure.close() } catch (_: Exception) {}
                throw secureEx
            }
        }
    }

    private suspend fun runSppSession(socket: BluetoothSocket, deviceName: String) {
        val input = socket.inputStream
        val output = socket.outputStream
        val responseChunks = Channel<String>(Channel.UNLIMITED)

        val readerJob = scope.launch {
            val buffer = ByteArray(1024)
            try {
                while (isActive) {
                    val bytesRead = input.read(buffer)
                    if (bytesRead <= 0) break
                    responseChunks.trySend(String(buffer, 0, bytesRead, Charsets.US_ASCII))
                }
            } catch (_: IOException) {
                // Socket closed / ignition off
            } finally {
                responseChunks.close()
            }
        }

        suspend fun query(cmd: String, timeoutMs: Long): String {
            while (responseChunks.tryReceive().isSuccess) {
                // Drain stale bytes before issuing next command
            }
            output.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
            output.flush()

            val sb = StringBuilder()
            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) break
                val chunkResult = withTimeoutOrNull(remaining) {
                    responseChunks.receiveCatching()
                } ?: break

                if (chunkResult.isClosed) {
                    throw IOException("SPP stream closed")
                }
                val chunk = chunkResult.getOrNull() ?: break
                sb.append(chunk)
                if (chunk.contains('>')) break
            }
            return sb.toString()
        }

        try {
            runObdSession(
                query = ::query,
                deviceName = deviceName,
                transportType = "SPP",
                isActiveSession = { sppSocket === socket },
                isClassicSpp = true
            )
        } finally {
            readerJob.cancel()
        }
    }

    private suspend fun runObdSession(
        query: suspend (String, Long) -> String,
        deviceName: String,
        transportType: String,
        isActiveSession: () -> Boolean,
        isClassicSpp: Boolean
    ) {
        Log.i(TAG, "$transportType session started for $deviceName")
        var firmware: String? = null
        for (cmd in Obd2Protocol.INIT_COMMANDS) {
            val timeout = if (cmd == "ATZ") 900L else 500L
            val resp = query(cmd, timeout)
            if (cmd == "ATZ") {
                firmware = Obd2Protocol.normalizeHexPayload(resp)
                    .firstOrNull { !it.equals("ATZ", ignoreCase = true) && !it.equals("OK", ignoreCase = true) }
            }
        }

        val atiResp = query("ATI", 500L)
        val atiLine = Obd2Protocol.normalizeHexPayload(atiResp)
            .firstOrNull { !it.equals("ATI", ignoreCase = true) && !it.equals("OK", ignoreCase = true) }
        if (!atiLine.isNullOrBlank()) {
            firmware = atiLine
        }
        Log.i(TAG, "Adapter ($transportType) ATI/firmware: ${firmware ?: summarizeRaw(atiResp)}")

        val negotiation = negotiateProtocol(query)
        var activeMode = negotiation.mode
        var supportedPids = negotiation.supportedPids

        updateObd2Metadata(
            adapterName = deviceName,
            transportType = transportType,
            adapterFirmware = firmware,
            protocolName = negotiation.protocolName
        )
        if (supportedPids.isNotEmpty()) {
            updateSupportedPids(supportedPids)
        }

        if (activeMode == ActiveObdMode.SUZUKI_SDS || supportedPids.isNotEmpty()) {
            runInitialDiagnosticScan(query, activeMode)
        }

        _snapshot.update {
            it.copy(
                obdConnectionState = Obd2ConnectionState.CONNECTED,
                obdStatusDetail = "Connected ($deviceName • $transportType)"
            )
        }

        var healthIndex = 0
        var lastHealthPollMs = 0L
        var lastWaitAtrvMs = System.currentTimeMillis()
        var lastDiscoveryRetryMs = System.currentTimeMillis()
        var consecutiveBlankResponses = 0

        suspend fun checkedQuery(cmd: String, timeoutMs: Long): String {
            val resp = query(cmd, timeoutMs)
            if (resp.isBlank()) {
                consecutiveBlankResponses++
                if (consecutiveBlankResponses >= MAX_CONSECUTIVE_BLANK_RESPONSES) {
                    throw IOException("$transportType OBD stream stalled")
                }
            } else {
                consecutiveBlankResponses = 0
            }
            return resp
        }

        while (scope.isActive && !obdPausedFlag && isActiveSession()) {
            val a2dpActive = isA2dpConnected()
            updateA2dpConnectedFlag(a2dpActive)
            val (cycleDelayMs, interCmdDelayMs) = Obd2Protocol.resolveObdPollingIntervalsMs(
                isA2dpAudioActive = a2dpActive,
                isClassicSpp = isClassicSpp
            )

            if (clearDtcRequested) {
                clearDtcRequested = false
                handleClearDtcs(::checkedQuery, activeMode)
            }

            if (dtcRescanRequested) {
                dtcRescanRequested = false
                if (activeMode == ActiveObdMode.SUZUKI_SDS || supportedPids.isNotEmpty()) {
                    scanDtcs(::checkedQuery, activeMode)
                }
            }

            val now = System.currentTimeMillis()
            if (activeMode == ActiveObdMode.SUZUKI_SDS) {
                val sdsResp = checkedQuery("2108", 1_000L)
                Obd2Protocol.parseSuzukiSds2108Frame(sdsResp)?.let { reading ->
                    mergeObd2Reading(reading)
                }
                val pollNow = System.currentTimeMillis()
                if (pollNow - lastHealthPollMs >= 3_000L) {
                    lastHealthPollMs = pollNow
                    val rvResp = checkedQuery("ATRV", 500L)
                    Obd2Protocol.parseBatteryVoltage(rvResp)?.let { v ->
                        mergeObd2Reading(BleObd2Reading(batteryVoltageV = v))
                    }
                }
                delay(maxOf(SUZUKI_SDS_POLL_INTERVAL_MS, cycleDelayMs))
                continue
            }

            if (supportedPids.isEmpty()) {
                if (now - lastDiscoveryRetryMs >= 8_000L) {
                    lastDiscoveryRetryMs = now
                    val retry = negotiateProtocol(query)
                    activeMode = retry.mode
                    supportedPids = retry.supportedPids
                    updateObd2Metadata(
                        adapterName = deviceName,
                        transportType = transportType,
                        adapterFirmware = firmware,
                        protocolName = retry.protocolName
                    )
                    if (supportedPids.isNotEmpty()) {
                        updateSupportedPids(supportedPids)
                    }
                    if (activeMode == ActiveObdMode.SUZUKI_SDS || supportedPids.isNotEmpty()) {
                        runInitialDiagnosticScan(query, activeMode)
                    }
                    lastWaitAtrvMs = System.currentTimeMillis()
                } else if (now - lastWaitAtrvMs >= 2_000L) {
                    lastWaitAtrvMs = now
                    val rvResp = checkedQuery("ATRV", 500L)
                    Obd2Protocol.parseBatteryVoltage(rvResp)?.let { v ->
                        mergeObd2Reading(BleObd2Reading(batteryVoltageV = v))
                    }
                }
                delay(maxOf(250L, cycleDelayMs))
                continue
            }

            val fastCommands = FAST_PID_COMMANDS.filter { (pid, _) -> pid in supportedPids }
                .ifEmpty { listOf(0x0C to "010C") }

            for ((_, cmd) in fastCommands) {
                if (obdPausedFlag || !scope.isActive || !isActiveSession()) break
                val resp = checkedQuery(cmd, 650L)
                applyMode01RawResponse(resp)
                if (interCmdDelayMs > 0L) {
                    delay(interCmdDelayMs)
                }
            }

            val pollNow = System.currentTimeMillis()
            if (pollNow - lastHealthPollMs >= HEALTH_POLL_INTERVAL_MS) {
                lastHealthPollMs = pollNow
                val healthCommands = HEALTH_PID_COMMANDS.filter { (pid, _) ->
                    pid == null || pid in supportedPids
                }
                if (healthCommands.isNotEmpty()) {
                    val (_, cmd) = healthCommands[healthIndex % healthCommands.size]
                    healthIndex = (healthIndex + 1) % healthCommands.size
                    val resp = checkedQuery(cmd, 650L)
                    if (cmd == "ATRV") {
                        Obd2Protocol.parseBatteryVoltage(resp)?.let { v ->
                            mergeObd2Reading(BleObd2Reading(batteryVoltageV = v))
                        }
                    } else {
                        applyMode01RawResponse(resp)
                    }
                }
            }

            delay(cycleDelayMs)
        }
    }

    private fun summarizeRaw(raw: String): String =
        raw.replace('\r', ' ').replace('\n', ' ').replace(Regex("\\s+"), " ").trim().take(80)

    private suspend fun negotiateProtocol(query: suspend (String, Long) -> String): ObdNegotiationResult {
        val rvResp = query("ATRV", 500L)
        Obd2Protocol.parseBatteryVoltage(rvResp)?.let { v ->
            mergeObd2Reading(BleObd2Reading(batteryVoltageV = v))
        }

        val standardProbes = listOf(
            "ATSP6" to 3_000L,
            "ATSP7" to 2_500L,
            "ATSP5" to 4_500L
        )
        val cachedProto = protocolPrefs.getString(KEY_LAST_PROTOCOL_CMD, null)
            ?.takeIf { cmd -> standardProbes.any { it.first == cmd } }
        val orderedProbes = if (cachedProto != null) {
            val cachedEntry = standardProbes.first { it.first == cachedProto }
            listOf(cachedEntry) + standardProbes.filter { it.first != cachedProto }
        } else {
            standardProbes
        }

        for ((protoCmd, timeoutMs) in orderedProbes) {
            query(protoCmd, 500L)
            val resp = query("0100", timeoutMs)
            Log.i(TAG, "Probe $protoCmd -> 0100: ${summarizeRaw(resp)}")
            val p00 = Obd2Protocol.parseSupportedPids(resp, 0x00)
            if (p00.isNotEmpty()) {
                protocolPrefs.edit().putString(KEY_LAST_PROTOCOL_CMD, protoCmd).apply()
                val discovered = expandSupportedPids(p00, query)
                val protocolLine = queryProtocolName(query)
                Log.i(TAG, "Locked STANDARD_OBD2 ($protoCmd): ATDP=$protocolLine, supportedPids=${discovered.size}")
                return ObdNegotiationResult(
                    mode = ActiveObdMode.STANDARD_OBD2,
                    supportedPids = discovered,
                    protocolName = protocolLine
                )
            }
        }

        for (cmd in Obd2Protocol.SUZUKI_SDS_INIT_COMMANDS) {
            val timeout = if (cmd == "ATFI") 3_000L else 500L
            val initResp = query(cmd, timeout)
            Log.i(TAG, "Probe Suzuki SDS $cmd: ${summarizeRaw(initResp)}")
        }
        val sdsResp = query("2108", 2_500L)
        Log.i(TAG, "Probe Suzuki SDS 2108: ${summarizeRaw(sdsResp)}")
        val sdsReading = Obd2Protocol.parseSuzukiSds2108Frame(sdsResp)
        if (sdsReading != null) {
            mergeObd2Reading(sdsReading)
            Log.i(TAG, "Locked SUZUKI_SDS (KWP2000)")
            return ObdNegotiationResult(
                mode = ActiveObdMode.SUZUKI_SDS,
                supportedPids = emptySet(),
                protocolName = "SUZUKI SDS (KWP2000)"
            )
        }

        query("ATD", 600L)
        for (cmd in Obd2Protocol.INIT_COMMANDS) {
            val timeout = if (cmd == "ATZ") 900L else 500L
            query(cmd, timeout)
        }
        query("ATSP0", 500L)
        val autoResp = query("0100", 10_000L)
        Log.i(TAG, "Probe ATSP0 (10s) -> 0100: ${summarizeRaw(autoResp)}")
        val autoP00 = Obd2Protocol.parseSupportedPids(autoResp, 0x00)
        val discoveredAuto = if (autoP00.isNotEmpty()) {
            expandSupportedPids(autoP00, query)
        } else {
            emptySet()
        }
        val protocolLine = queryProtocolName(query)
        Log.i(TAG, "Fallback ATSP0: ATDP=$protocolLine, supportedPids=${discoveredAuto.size}")
        return ObdNegotiationResult(
            mode = ActiveObdMode.STANDARD_OBD2,
            supportedPids = discoveredAuto,
            protocolName = protocolLine
        )
    }

    private suspend fun queryProtocolName(query: suspend (String, Long) -> String): String? {
        val atdpResp = query("ATDP", 500L)
        val protocolLine = Obd2Protocol.normalizeHexPayload(atdpResp)
            .firstOrNull { !it.equals("ATDP", ignoreCase = true) && !it.equals("OK", ignoreCase = true) }
        Log.i(TAG, "Locked ATDP: ${protocolLine ?: summarizeRaw(atdpResp)}")
        return protocolLine
    }

    private suspend fun expandSupportedPids(
        p00: Set<Int>,
        query: suspend (String, Long) -> String
    ): Set<Int> {
        val discovered = linkedSetOf<Int>()
        discovered.addAll(p00)
        if (0x20 in p00) {
            val p20 = Obd2Protocol.parseSupportedPids(query("0120", 900L), 0x20)
            discovered.addAll(p20)
            if (0x40 in p20) {
                val p40 = Obd2Protocol.parseSupportedPids(query("0140", 900L), 0x40)
                discovered.addAll(p40)
                if (0x60 in p40) {
                    val p60 = Obd2Protocol.parseSupportedPids(query("0160", 900L), 0x60)
                    discovered.addAll(p60)
                    if (0x80 in p60) {
                        val p80 = Obd2Protocol.parseSupportedPids(query("0180", 900L), 0x80)
                        discovered.addAll(p80)
                        if (0xA0 in p80) {
                            val pA0 = Obd2Protocol.parseSupportedPids(query("01A0", 900L), 0xA0)
                            discovered.addAll(pA0)
                        }
                    }
                }
            }
        }
        return discovered
    }

    private suspend fun runInitialDiagnosticScan(
        query: suspend (String, Long) -> String,
        mode: ActiveObdMode
    ) {
        scanDtcs(query, mode)
        if (mode == ActiveObdMode.STANDARD_OBD2) {
            val vinResp = query("0902", 1_200L)
            Obd2Protocol.parseVinResponse(vinResp)?.let { vin ->
                mergeObd2Reading(BleObd2Reading(vin = vin))
            }
            applyMode01RawResponse(query("01A6", 900L))
            if (_snapshot.value.obd2?.odometerKm != null) {
                updateSupportedPids(setOf(0xA6))
            }
        }
    }

    private suspend fun scanDtcs(
        query: suspend (String, Long) -> String,
        mode: ActiveObdMode
    ) {
        if (mode == ActiveObdMode.SUZUKI_SDS) {
            val sdsDtcResp = query("1800FF00", 1_500L)
            val (milStatus, stored) = Obd2Protocol.parseKwpDtcResponse(sdsDtcResp)
            Log.i(
                TAG,
                "DTC scan (Suzuki SDS): milOn=${milStatus?.milOn}, count=${milStatus?.dtcCount}, " +
                    "stored=${stored.size}, raw=${summarizeRaw(sdsDtcResp)}"
            )
            applyDtcUpdate(milStatus, stored, emptyList())
            return
        }
        val milResp = query("0101", 750L)
        val milStatus = Obd2Protocol.parseMilStatus(milResp)
        val stored = Obd2Protocol.parseDtcResponse(query("03", 1_200L), isPending = false)
        val pending = Obd2Protocol.parseDtcResponse(query("07", 1_200L), isPending = true)
        Log.i(
            TAG,
            "DTC scan (OBD2): milOn=${milStatus?.milOn}, count=${milStatus?.dtcCount}, " +
                "stored=${stored.size}, pending=${pending.size}"
        )
        applyDtcUpdate(milStatus, stored, pending)
    }

    private suspend fun handleClearDtcs(
        query: suspend (String, Long) -> String,
        mode: ActiveObdMode
    ) {
        val currentRpm = _snapshot.value.obd2?.engineRpm ?: 0
        if (currentRpm > 0) {
            _snapshot.update {
                it.copy(lastClearDtcResult = "Stop engine (0 RPM) before clearing DTCs")
            }
            return
        }
        val clearCmd = if (mode == ActiveObdMode.SUZUKI_SDS) "14" else "04"
        val clearResp = query(clearCmd, 1_200L)
        Log.i(TAG, "Clear DTCs ($clearCmd): ${summarizeRaw(clearResp)}")
        scanDtcs(query, mode)
        _snapshot.update {
            it.copy(lastClearDtcResult = "DTCs cleared")
        }
    }

    @SuppressLint("MissingPermission")
    private fun parseScanResult(result: ScanResult) {
        val record = result.scanRecord ?: return
        val resolvedName = safeDeviceName(result.device)?.takeIf { it.isNotBlank() }
            ?: record.deviceName.orEmpty()
        if (!BuildConfig.IS_DVR_LAUNCHER) {
            val mfg = record.manufacturerSpecificData
            if (mfg != null && mfg.size() > 0 && (resolvedName.contains("TPMS", true) || mfg.keyAt(0) == 0x0100)) {
                mfg.valueAt(0)?.let { bytes ->
                    parseTpmsBeaconBytes(bytes, resolvedName)?.let { reading ->
                        _snapshot.update { current ->
                            val updated = if (reading.wheelLabel.startsWith("F", true)) {
                                current.copy(frontTpms = reading)
                            } else {
                                current.copy(rearTpms = reading)
                            }
                            updated.copy(warningMessage = evaluateWarnings(updated))
                        }
                    }
                }
            }
        }
        val serviceUuids = record.serviceUuids.orEmpty().map { it.uuid.toString().lowercase(Locale.US) }
        val looksLikeObd2 = Obd2Protocol.selectPreferredBleDeviceScore(
            name = resolvedName,
            serviceUuids = serviceUuids,
            isPreferredAddress = result.device?.address == lastBleObdAddress
        ) != null
        if (looksLikeObd2 && !obdPausedFlag && transportMode != Obd2TransportMode.SPP_ONLY &&
            sppSocket == null && obdGatt == null && result.device != null
        ) {
            discoveredBleCandidate = result.device to resolvedName.ifBlank { result.device.address }
            if (obdAutoConnectJob?.isActive == true) {
                reconnectSignal.trySend(Unit)
            } else {
                startObd2AutoConnect()
            }
        }
    }

    private fun applyMode01RawResponse(raw: String) {
        val parsed = Obd2Protocol.parseMode01Reading(raw) ?: return
        val milStatus = Obd2Protocol.parseMilStatus(raw)
        mergeObd2Reading(parsed, milStatus)
    }

    private fun updateObd2Metadata(
        adapterName: String?,
        transportType: String?,
        adapterFirmware: String?,
        protocolName: String?
    ) {
        _snapshot.update { current ->
            val prev = current.obd2 ?: BleObd2Reading()
            val merged = prev.copy(
                adapterName = adapterName ?: prev.adapterName,
                transportType = transportType ?: prev.transportType,
                adapterFirmware = adapterFirmware ?: prev.adapterFirmware,
                protocolName = protocolName ?: prev.protocolName,
                updatedAtMs = System.currentTimeMillis()
            )
            current.copy(obd2 = merged)
        }
    }

    private fun updateSupportedPids(newPids: Set<Int>) {
        if (newPids.isEmpty()) return
        _snapshot.update { current ->
            val prev = current.obd2 ?: BleObd2Reading()
            val merged = prev.copy(
                supportedPids = prev.supportedPids + newPids,
                updatedAtMs = System.currentTimeMillis()
            )
            current.copy(obd2 = merged)
        }
    }

    private fun applyDtcUpdate(
        milStatus: Obd2MilStatus?,
        storedDtcs: List<Obd2DtcCode>?,
        pendingDtcs: List<Obd2DtcCode>?
    ) {
        val now = System.currentTimeMillis()
        _snapshot.update { current ->
            val prev = current.obd2 ?: BleObd2Reading()
            val merged = prev.copy(
                milOn = milStatus?.milOn ?: prev.milOn,
                dtcCount = milStatus?.dtcCount ?: prev.dtcCount,
                storedDtcs = storedDtcs ?: prev.storedDtcs,
                pendingDtcs = pendingDtcs ?: prev.pendingDtcs,
                updatedAtMs = now
            )
            val updated = current.copy(
                obd2 = merged,
                lastDtcScanAtMs = now
            )
            updated.copy(warningMessage = evaluateWarnings(updated))
        }
    }

    private fun mergeObd2Reading(
        parsed: BleObd2Reading,
        milStatus: Obd2MilStatus? = null
    ) {
        _snapshot.update { current ->
            val prev = current.obd2 ?: BleObd2Reading()
            val mergedCoolant = parsed.coolantTempC ?: prev.coolantTempC
            val mergedBatteryV = parsed.batteryVoltageV ?: prev.batteryVoltageV
            val mergedControlModuleV = parsed.controlModuleVoltageV ?: prev.controlModuleVoltageV
            val mergedRpm = parsed.engineRpm ?: prev.engineRpm
            val mergedSpeed = parsed.ecuSpeedKmh ?: prev.ecuSpeedKmh
            val mergedThrottle = parsed.throttlePct ?: prev.throttlePct

            val effectiveVoltage = mergedBatteryV ?: mergedControlModuleV
            val estimatedGear = parsed.estimatedGear
                ?: Obd2Protocol.estimateVStrom650Gear(mergedRpm, mergedSpeed)
                ?: prev.estimatedGear.takeIf { parsed.engineRpm == null && parsed.ecuSpeedKmh == null }
            val batteryHealth = Obd2Protocol.classifyBatteryHealth(effectiveVoltage, mergedRpm)
            val thermalState = Obd2Protocol.classifyEngineThermalState(mergedCoolant)
            val shiftLightLevel = Obd2Protocol.classifyShiftLight(mergedRpm)

            val peakRpm = listOfNotNull(prev.peakRpm, mergedRpm).maxOrNull()
            val peakCoolant = listOfNotNull(prev.peakCoolantTempC, mergedCoolant).maxOrNull()
            val peakThrottle = listOfNotNull(prev.peakThrottlePct, mergedThrottle).maxOrNull()
            val minBattery = listOfNotNull(prev.minBatteryVoltageV, effectiveVoltage?.takeIf { it > 0.1 }).minOrNull()

            val mergedMilOn = milStatus?.milOn ?: prev.milOn
            val mergedDtcCount = milStatus?.dtcCount ?: prev.dtcCount
            if ((!prev.milOn && mergedMilOn) || (mergedDtcCount > prev.dtcCount)) {
                dtcRescanRequested = true
            }

            val merged = prev.copy(
                coolantTempC = mergedCoolant,
                batteryVoltageV = mergedBatteryV,
                engineRpm = mergedRpm,
                updatedAtMs = System.currentTimeMillis(),
                throttlePct = mergedThrottle,
                engineLoadPct = parsed.engineLoadPct ?: prev.engineLoadPct,
                ecuSpeedKmh = mergedSpeed,
                estimatedGear = estimatedGear,
                intakeAirTempC = parsed.intakeAirTempC ?: prev.intakeAirTempC,
                intakeMapKpa = parsed.intakeMapKpa ?: prev.intakeMapKpa,
                timingAdvanceDeg = parsed.timingAdvanceDeg ?: prev.timingAdvanceDeg,
                stftPct = parsed.stftPct ?: prev.stftPct,
                ltftPct = parsed.ltftPct ?: prev.ltftPct,
                fuelLevelPct = parsed.fuelLevelPct ?: prev.fuelLevelPct,
                baroKpa = parsed.baroKpa ?: prev.baroKpa,
                controlModuleVoltageV = mergedControlModuleV,
                engineRuntimeSec = parsed.engineRuntimeSec ?: prev.engineRuntimeSec,
                distanceWithMilKm = parsed.distanceWithMilKm ?: prev.distanceWithMilKm,
                distanceSinceClearKm = parsed.distanceSinceClearKm ?: prev.distanceSinceClearKm,
                odometerKm = parsed.odometerKm ?: prev.odometerKm,
                milOn = mergedMilOn,
                dtcCount = mergedDtcCount,
                vin = parsed.vin ?: prev.vin,
                peakRpm = peakRpm,
                peakCoolantTempC = peakCoolant,
                peakThrottlePct = peakThrottle,
                minBatteryVoltageV = minBattery,
                batteryHealth = batteryHealth,
                fuelSystemStatus = parsed.fuelSystemStatus ?: prev.fuelSystemStatus,
                o2SensorVoltageV = parsed.o2SensorVoltageV ?: prev.o2SensorVoltageV,
                o2SensorStftPct = parsed.o2SensorStftPct ?: prev.o2SensorStftPct,
                thermalState = thermalState,
                shiftLightLevel = shiftLightLevel
            )
            val updated = current.copy(obd2 = merged)
            updated.copy(warningMessage = evaluateWarnings(updated))
        }
    }

    fun evaluateWarnings(snap: BleTelemetrySnapshot = _snapshot.value): String? {
        snap.frontTpms?.let {
            if (it.pressurePsi < 24.0 || it.pressurePsi > 46.0) {
                return "Front TPMS ${String.format(Locale.US, "%.1f", it.pressurePsi)} PSI"
            }
        }
        snap.rearTpms?.let {
            if (it.pressurePsi < 24.0 || it.pressurePsi > 50.0) {
                return "Rear TPMS ${String.format(Locale.US, "%.1f", it.pressurePsi)} PSI"
            }
        }
        val obd = snap.obd2 ?: return null
        obd.coolantTempC?.let { temp ->
            if (temp >= 110.0) return "Coolant CRITICAL ${temp.toInt()}°C"
        }
        if (obd.milOn) {
            val count = maxOf(obd.dtcCount, obd.storedDtcs.size)
            return "CHECK ENGINE ($count DTC)"
        }
        obd.coolantTempC?.let { temp ->
            if (temp >= 105.0) return "Coolant ${temp.toInt()}°C"
        }
        val effectiveV = obd.batteryVoltageV ?: obd.controlModuleVoltageV
        val health = if (obd.batteryHealth != Obd2BatteryHealth.UNKNOWN) {
            obd.batteryHealth
        } else {
            Obd2Protocol.classifyBatteryHealth(effectiveV, obd.engineRpm)
        }
        when (health) {
            Obd2BatteryHealth.KEY_ON_CRITICAL -> {
                val vStr = String.format(Locale.US, "%.1f", effectiveV ?: 0.0)
                return "KEY ON — LOW BATT ${vStr}V"
            }
            Obd2BatteryHealth.CHARGING_LOW -> {
                val vStr = String.format(Locale.US, "%.1f", effectiveV ?: 0.0)
                return "CHARGING LOW ${vStr}V"
            }
            Obd2BatteryHealth.OVERCHARGE -> {
                val vStr = String.format(Locale.US, "%.1f", effectiveV ?: 0.0)
                return "OVERCHARGE ${vStr}V"
            }
            else -> {}
        }
        return null
    }

    companion object {
        @Volatile
        private var activeInstance: WeakReference<BleTelemetryManager>? = null

        fun notifyGlobalBluetoothConnected(name: String?, address: String?) {
            activeInstance?.get()?.notifyBluetoothDeviceConnected(name, address)
        }

        fun latestFreshObd2Snapshot(
            maxAgeMs: Long = 3_500L,
            nowMs: Long = System.currentTimeMillis()
        ): BleObd2Reading? {
            val snap = activeInstance?.get()?.snapshot?.value ?: return null
            if (snap.obdConnectionState != Obd2ConnectionState.CONNECTED) return null
            val obd = snap.obd2 ?: return null
            return if (nowMs - obd.updatedAtMs <= maxAgeMs) obd else null
        }

        private const val TAG = "BleTelemetry"
        private const val PROTOCOL_PREFS_NAME = "obd2_protocol_prefs"
        private const val KEY_LAST_PROTOCOL_CMD = "last_protocol_cmd"
        private const val KEY_LAST_BLE_OBD_ADDRESS = "last_ble_obd_address"
        private const val KEY_LAST_BLE_OBD_NAME = "last_ble_obd_name"
        private const val SCAN_TIMEOUT_MS = 30_000L
        private const val BLE_SCAN_DURATION_MS = 5_500L
        private const val BLE_DIRECT_CONNECT_TIMEOUT_MS = 4_500L
        private const val BLE_SCAN_CONNECT_TIMEOUT_MS = 8_000L
        private const val BLE_READY_TIMEOUT_MS = 6_000L
        private const val DESCRIPTOR_WRITE_TIMEOUT_MS = 1_500L
        private const val MAX_CONSECUTIVE_BLANK_RESPONSES = 8
        private const val SUZUKI_SDS_POLL_INTERVAL_MS = 250L
        private const val HEALTH_POLL_INTERVAL_MS = 1_200L
        private val BACKOFF_SCHEDULE_MS = longArrayOf(4_000L, 8_000L, 15_000L, 25_000L)
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        private val FAST_PID_COMMANDS: List<Pair<Int, String>> = listOf(
            0x0C to "010C",
            0x0D to "010D",
            0x11 to "0111",
            0x04 to "0104"
        )

        private val HEALTH_PID_COMMANDS: List<Pair<Int?, String>> = listOf(
            0x01 to "0101",
            0x05 to "0105",
            null to "ATRV",
            0x42 to "0142",
            0x0F to "010F",
            0x0B to "010B",
            0x0E to "010E",
            0x03 to "0103",
            0x14 to "0114",
            0x06 to "0106",
            0x07 to "0107",
            0x2F to "012F",
            0x1F to "011F",
            0x33 to "0133",
            0xA6 to "01A6"
        )

        /**
         * Decodes standard 8-to-18 byte BLE TPMS advertisement payload:
         * byte 0: sensor/wheel index (0/1 = Front, 2/3 = Rear)
         * bytes 1..4 (or 8..11): pressure in 0.1 kPa (little-endian uint32)
         * bytes 5..6 (or 12..13): temperature in 0.01 °C
         */
        fun parseTpmsBeaconBytes(bytes: ByteArray, deviceName: String = ""): BleTpmsReading? {
            if (bytes.size < 7) return null
            val wheelIdx = bytes[0].toInt() and 0xFF
            val wheelLabel = when {
                deviceName.contains("REAR", true) || wheelIdx >= 2 -> "RL"
                else -> "FL"
            }
            val kpaRaw = ((bytes[1].toInt() and 0xFF) or
                ((bytes[2].toInt() and 0xFF) shl 8) or
                ((bytes[3].toInt() and 0xFF) shl 16) or
                ((bytes[4].toInt() and 0xFF) shl 24)).toLong()
            val pressureKpa = (kpaRaw / 1000.0).takeIf { it.isFinite() && it in 20.0..600.0 } ?: return null
            val pressurePsi = (pressureKpa * 0.1450377).takeIf { it.isFinite() } ?: return null
            val tempRaw = ((bytes[5].toInt() and 0xFF) or ((bytes[6].toInt() and 0xFF) shl 8)).toShort().toDouble()
            val tempC = (tempRaw / 100.0).takeIf { it.isFinite() && it in -40.0..140.0 } ?: 20.0
            val battery = if (bytes.size > 7) (bytes[7].toInt() and 0xFF).coerceIn(0, 100) else 100
            return BleTpmsReading(wheelLabel, pressurePsi, tempC, battery)
        }

        fun parseObd2PidResponse(pidHex: String, responseBytes: List<Int>): BleObd2Reading? {
            if (responseBytes.isEmpty()) return null
            return when (pidHex.uppercase(Locale.US)) {
                "ATRV" -> {
                    val volts = responseBytes.firstOrNull()?.toDouble()?.div(10.0)
                    volts?.takeIf { it in 5.0..20.0 }?.let { BleObd2Reading(batteryVoltageV = it) }
                }
                else -> {
                    if (responseBytes.size < 3) return null
                    val hex = responseBytes.joinToString(" ") { b ->
                        String.format(Locale.US, "%02X", b and 0xFF)
                    }
                    Obd2Protocol.parseMode01Reading(hex)
                }
            }
        }

        fun parseObd2AsciiResponse(line: String): BleObd2Reading? {
            Obd2Protocol.parseBatteryVoltage(line)?.let { v ->
                return BleObd2Reading(batteryVoltageV = v)
            }
            return Obd2Protocol.parseMode01Reading(line)
        }
    }
}
