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
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.motogeek.telemetry.BuildConfig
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
    val lastClearDtcResult: String? = null
)

/**
 * Dual-mode BLE + Bluetooth Classic SPP (RFCOMM) Telemetry Manager for TPMS beacons
 * and ELM327 / Vgate vLinker OBD-II adapters.
 */
class BleTelemetryManager(private val context: Context) {
    private val _snapshot = MutableStateFlow(BleTelemetrySnapshot())
    val snapshot: StateFlow<BleTelemetrySnapshot> = _snapshot.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gattLock = Any()
    private val sppLock = Any()
    private val obdBufferLock = Any()
    private val autoConnectLock = Any()

    private var scanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    private var scanTimeoutJob: Job? = null

    @Volatile
    private var obdGatt: BluetoothGatt? = null
    @Volatile
    private var obdWriteChar: BluetoothGattCharacteristic? = null
    private var obdPollJob: Job? = null
    private var descriptorFallbackJob: Job? = null
    private var obdConsecutiveFailures: Int = 0
    private var obdNextReconnectAllowedAtMs: Long = 0L
    private val obdBuffer = StringBuilder()

    private enum class ActiveObdMode {
        STANDARD_OBD2,
        SUZUKI_SDS
    }

    private data class SppNegotiationResult(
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
    private var sppFailureCount: Int = 0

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
                runSppAutoConnectLoop()
            }
        }
    }

    fun pauseObd2() {
        obdPausedFlag = true
        closeSppSocket()
        synchronized(gattLock) {
            cleanupObdGattLocked()
        }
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
        sppFailureCount = 0
        synchronized(gattLock) {
            obdConsecutiveFailures = 0
            obdNextReconnectAllowedAtMs = 0L
        }
        closeSppSocket()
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
        if (!address.isNullOrBlank()) {
            preferredDeviceAddress = address
        }
        sppFailureCount = 0
        synchronized(gattLock) {
            obdConsecutiveFailures = 0
            obdNextReconnectAllowedAtMs = 0L
        }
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
        synchronized(gattLock) {
            obdConsecutiveFailures = 0
            obdNextReconnectAllowedAtMs = 0L
            cleanupObdGattLocked()
        }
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
    private suspend fun runSppAutoConnectLoop() {
        while (scope.isActive) {
            if (obdPausedFlag) {
                closeSppSocket()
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

            if (obdGatt != null) {
                delay(2_000L)
                continue
            }

            val bonded = try {
                adapter.bondedDevices.orEmpty()
            } catch (_: SecurityException) {
                emptySet()
            }

            val targetDevice = bonded
                .filter { Obd2Protocol.isObdAdapterName(safeDeviceName(it)) }
                .maxByOrNull { dev ->
                    val name = safeDeviceName(dev)
                    val addrBonus = if (!preferredDeviceAddress.isNullOrBlank() && dev.address == preferredDeviceAddress) 1_000 else 0
                    addrBonus + Obd2Protocol.adapterPriority(name)
                }

            if (targetDevice == null) {
                _snapshot.update {
                    it.copy(
                        obdConnectionState = Obd2ConnectionState.DISCONNECTED,
                        obdStatusDetail = "No paired OBD-II adapter"
                    )
                }
                withTimeoutOrNull(10_000L) { reconnectSignal.receive() }
                continue
            }

            val deviceName = safeDeviceName(targetDevice) ?: targetDevice.address
            _snapshot.update {
                it.copy(
                    obdConnectionState = Obd2ConnectionState.CONNECTING,
                    obdStatusDetail = "Connecting to $deviceName..."
                )
            }

            var socket: BluetoothSocket? = null
            try {
                try {
                    adapter.cancelDiscovery()
                } catch (_: Exception) {}

                socket = connectSppSocket(targetDevice)
                if (obdPausedFlag || !scope.isActive) {
                    try { socket.close() } catch (_: Exception) {}
                    continue
                }

                synchronized(sppLock) {
                    sppSocket = socket
                }
                sppFailureCount = 0
                _snapshot.update {
                    it.copy(
                        obdConnectionState = Obd2ConnectionState.INITIALIZING,
                        obdStatusDetail = "Initializing $deviceName..."
                    )
                }

                runSppSession(socket, deviceName)

                // Session ended cleanly or due to socket disconnect (Key OFF)
                _snapshot.update {
                    it.copy(
                        obdConnectionState = if (obdPausedFlag) Obd2ConnectionState.PAUSED else Obd2ConnectionState.DISCONNECTED,
                        obdStatusDetail = if (obdPausedFlag) "OBD-II paused" else "Waiting for ignition (Key ON)"
                    )
                }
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
                val backoffMs = SPP_BACKOFF_SCHEDULE_MS[sppFailureCount.coerceIn(0, SPP_BACKOFF_SCHEDULE_MS.lastIndex)]
                sppFailureCount = (sppFailureCount + 1).coerceAtMost(SPP_BACKOFF_SCHEDULE_MS.lastIndex)
                withTimeoutOrNull(backoffMs) { reconnectSignal.receive() }
            }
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

        suspend fun query(cmd: String, timeoutMs: Long = 550L): String {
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
            Log.i(TAG, "SPP session started for $deviceName")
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
            Log.i(TAG, "Adapter ATI/firmware: ${firmware ?: summarizeRaw(atiResp)}")

            val negotiation = negotiateProtocolSpp(::query)
            var activeMode = negotiation.mode
            var supportedPids = negotiation.supportedPids

            updateObd2Metadata(
                adapterName = deviceName,
                transportType = "SPP",
                adapterFirmware = firmware,
                protocolName = negotiation.protocolName
            )
            if (supportedPids.isNotEmpty()) {
                updateSupportedPids(supportedPids)
            }

            if (activeMode == ActiveObdMode.SUZUKI_SDS || supportedPids.isNotEmpty()) {
                runInitialDiagnosticScanSpp(::query, activeMode)
            }

            _snapshot.update {
                it.copy(
                    obdConnectionState = Obd2ConnectionState.CONNECTED,
                    obdStatusDetail = "Connected ($deviceName)"
                )
            }

            var healthIndex = 0
            var lastHealthPollMs = 0L
            var lastWaitAtrvMs = System.currentTimeMillis()
            var lastDiscoveryRetryMs = System.currentTimeMillis()

            while (scope.isActive && !obdPausedFlag && sppSocket === socket) {
                if (clearDtcRequested) {
                    clearDtcRequested = false
                    handleClearDtcsSpp(::query, activeMode)
                }

                if (dtcRescanRequested) {
                    dtcRescanRequested = false
                    if (activeMode == ActiveObdMode.SUZUKI_SDS || supportedPids.isNotEmpty()) {
                        scanDtcsSpp(::query, activeMode)
                    }
                }

                val now = System.currentTimeMillis()
                if (activeMode == ActiveObdMode.SUZUKI_SDS) {
                    val sdsResp = query("2108", 1_000L)
                    Obd2Protocol.parseSuzukiSds2108Frame(sdsResp)?.let { reading ->
                        mergeObd2Reading(reading)
                    }
                    val pollNow = System.currentTimeMillis()
                    if (pollNow - lastHealthPollMs >= 3_000L) {
                        lastHealthPollMs = pollNow
                        val rvResp = query("ATRV", 500L)
                        Obd2Protocol.parseBatteryVoltage(rvResp)?.let { v ->
                            mergeObd2Reading(BleObd2Reading(batteryVoltageV = v))
                        }
                    }
                    delay(SUZUKI_SDS_POLL_INTERVAL_MS)
                    continue
                }

                if (supportedPids.isEmpty()) {
                    if (now - lastDiscoveryRetryMs >= 8_000L) {
                        lastDiscoveryRetryMs = now
                        val retry = negotiateProtocolSpp(::query)
                        activeMode = retry.mode
                        supportedPids = retry.supportedPids
                        updateObd2Metadata(
                            adapterName = deviceName,
                            transportType = "SPP",
                            adapterFirmware = firmware,
                            protocolName = retry.protocolName
                        )
                        if (supportedPids.isNotEmpty()) {
                            updateSupportedPids(supportedPids)
                        }
                        if (activeMode == ActiveObdMode.SUZUKI_SDS || supportedPids.isNotEmpty()) {
                            runInitialDiagnosticScanSpp(::query, activeMode)
                        }
                        lastWaitAtrvMs = System.currentTimeMillis()
                    } else if (now - lastWaitAtrvMs >= 2_000L) {
                        lastWaitAtrvMs = now
                        val rvResp = query("ATRV", 500L)
                        Obd2Protocol.parseBatteryVoltage(rvResp)?.let { v ->
                            mergeObd2Reading(BleObd2Reading(batteryVoltageV = v))
                        }
                    }
                    delay(250L)
                    continue
                }

                val fastCommands = FAST_PID_COMMANDS.filter { (pid, _) -> pid in supportedPids }
                    .ifEmpty { listOf(0x0C to "010C") }

                for ((_, cmd) in fastCommands) {
                    if (obdPausedFlag || !scope.isActive) break
                    val resp = query(cmd, 650L)
                    applyMode01RawResponse(resp)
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
                        val resp = query(cmd, 650L)
                        if (cmd == "ATRV") {
                            Obd2Protocol.parseBatteryVoltage(resp)?.let { v ->
                                mergeObd2Reading(BleObd2Reading(batteryVoltageV = v))
                            }
                        } else {
                            applyMode01RawResponse(resp)
                        }
                    }
                }

                delay(FAST_POLL_INTERVAL_MS)
            }
        } finally {
            readerJob.cancel()
        }
    }

    private fun summarizeRaw(raw: String): String =
        raw.replace('\r', ' ').replace('\n', ' ').replace(Regex("\\s+"), " ").trim().take(80)

    private suspend fun negotiateProtocolSpp(query: suspend (String, Long) -> String): SppNegotiationResult {
        val rvResp = query("ATRV", 500L)
        Obd2Protocol.parseBatteryVoltage(rvResp)?.let { v ->
            mergeObd2Reading(BleObd2Reading(batteryVoltageV = v))
        }

        val standardProbes = listOf(
            "ATSP6" to 3_000L,
            "ATSP7" to 2_500L,
            "ATSP5" to 4_500L
        )
        val prefs = context.getSharedPreferences(PROTOCOL_PREFS_NAME, Context.MODE_PRIVATE)
        val cachedProto = prefs.getString(KEY_LAST_PROTOCOL_CMD, null)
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
                prefs.edit().putString(KEY_LAST_PROTOCOL_CMD, protoCmd).apply()
                val discovered = expandSupportedPidsSpp(p00, query)
                val protocolLine = queryProtocolNameSpp(query)
                Log.i(TAG, "Locked STANDARD_OBD2 ($protoCmd): ATDP=$protocolLine, supportedPids=${discovered.size}")
                return SppNegotiationResult(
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
            return SppNegotiationResult(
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
            expandSupportedPidsSpp(autoP00, query)
        } else {
            emptySet()
        }
        val protocolLine = queryProtocolNameSpp(query)
        Log.i(TAG, "Fallback ATSP0: ATDP=$protocolLine, supportedPids=${discoveredAuto.size}")
        return SppNegotiationResult(
            mode = ActiveObdMode.STANDARD_OBD2,
            supportedPids = discoveredAuto,
            protocolName = protocolLine
        )
    }

    private suspend fun queryProtocolNameSpp(query: suspend (String, Long) -> String): String? {
        val atdpResp = query("ATDP", 500L)
        val protocolLine = Obd2Protocol.normalizeHexPayload(atdpResp)
            .firstOrNull { !it.equals("ATDP", ignoreCase = true) && !it.equals("OK", ignoreCase = true) }
        Log.i(TAG, "Locked ATDP: ${protocolLine ?: summarizeRaw(atdpResp)}")
        return protocolLine
    }

    private suspend fun expandSupportedPidsSpp(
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

    private suspend fun runInitialDiagnosticScanSpp(
        query: suspend (String, Long) -> String,
        mode: ActiveObdMode
    ) {
        scanDtcsSpp(query, mode)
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

    private suspend fun scanDtcsSpp(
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

    private suspend fun handleClearDtcsSpp(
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
        scanDtcsSpp(query, mode)
        _snapshot.update {
            it.copy(lastClearDtcResult = "DTCs cleared")
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleGattDisconnected(gatt: BluetoothGatt) {
        synchronized(gattLock) {
            if (obdGatt !== gatt) {
                try {
                    gatt.close()
                } catch (_: Exception) {}
                return
            }
            recordFailureBackoffLocked()
            cleanupObdGattLocked()
        }
        if (sppSocket == null) {
            _snapshot.update {
                it.copy(
                    obdConnectionState = if (obdPausedFlag) Obd2ConnectionState.PAUSED else Obd2ConnectionState.DISCONNECTED,
                    obdStatusDetail = if (obdPausedFlag) "OBD-II paused" else "Waiting for ignition (Key ON)"
                )
            }
        }
    }

    private fun recordFailureBackoffLocked() {
        obdConsecutiveFailures = (obdConsecutiveFailures + 1).coerceAtMost(5)
        val backoffMs = (RECONNECT_BASE_BACKOFF_MS shl (obdConsecutiveFailures - 1).coerceAtMost(4))
            .coerceAtMost(RECONNECT_MAX_BACKOFF_MS)
        obdNextReconnectAllowedAtMs = System.currentTimeMillis() + backoffMs
    }

    @SuppressLint("MissingPermission")
    private fun cleanupObdGattLocked() {
        descriptorFallbackJob?.cancel()
        descriptorFallbackJob = null
        obdPollJob?.cancel()
        obdPollJob = null
        obdWriteChar = null
        val gatt = obdGatt
        obdGatt = null
        synchronized(obdBufferLock) {
            obdBuffer.clear()
        }
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    private fun parseScanResult(result: ScanResult) {
        val name = safeDeviceName(result.device).orEmpty()
        val record = result.scanRecord ?: return
        if (!BuildConfig.IS_DVR_LAUNCHER) {
            val mfg = record.manufacturerSpecificData
            if (mfg != null && mfg.size() > 0 && (name.contains("TPMS", true) || mfg.keyAt(0) == 0x0100)) {
                mfg.valueAt(0)?.let { bytes ->
                    parseTpmsBeaconBytes(bytes, name)?.let { reading ->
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
        val looksLikeObd2 = Obd2Protocol.isObdAdapterName(name) ||
            serviceUuids.any {
                it.startsWith("0000fff0") ||
                    it.startsWith("0000ffe0") ||
                    it.startsWith("000018f0") ||
                    it.startsWith(Obd2Protocol.VLINKER_BLE_SERVICE_PREFIX)
            }
        if (looksLikeObd2 && !obdPausedFlag && sppSocket == null && obdGatt == null && result.device != null &&
            System.currentTimeMillis() >= obdNextReconnectAllowedAtMs
        ) {
            connectObd2Device(result.device)
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectObd2Device(device: BluetoothDevice) {
        if (!hasBlePermissions() || obdPausedFlag || sppSocket != null) return
        val deviceName = safeDeviceName(device) ?: device.address
        synchronized(gattLock) {
            if (obdGatt != null || System.currentTimeMillis() < obdNextReconnectAllowedAtMs) return
            _snapshot.update {
                it.copy(
                    obdConnectionState = Obd2ConnectionState.CONNECTING,
                    obdStatusDetail = "Connecting BLE ($deviceName)..."
                )
            }
            try {
                val gatt = device.connectGatt(context, false, object : BluetoothGattCallback() {
                    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                        if (obdGatt !== gatt) {
                            if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                                try { gatt.close() } catch (_: Exception) {}
                            }
                            return
                        }
                        if (newState == BluetoothProfile.STATE_CONNECTED) {
                            synchronized(gattLock) {
                                obdConsecutiveFailures = 0
                                obdNextReconnectAllowedAtMs = 0L
                            }
                            _snapshot.update {
                                it.copy(
                                    obdConnectionState = Obd2ConnectionState.INITIALIZING,
                                    obdStatusDetail = "Discovering BLE services..."
                                )
                            }
                            try { gatt.discoverServices() } catch (_: SecurityException) {}
                        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                            handleGattDisconnected(gatt)
                        }
                    }

                    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                        if (status != BluetoothGatt.GATT_SUCCESS || obdGatt !== gatt) return
                        val service = gatt.services.firstOrNull { svc ->
                            val id = svc.uuid.toString().lowercase(Locale.US)
                            id.startsWith("0000fff0") ||
                                id.startsWith("0000ffe0") ||
                                id.startsWith("000018f0") ||
                                id.startsWith(Obd2Protocol.VLINKER_BLE_SERVICE_PREFIX)
                        } ?: return
                        val notifyChar = service.characteristics.firstOrNull {
                            (it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                        }
                        val writeChar = service.characteristics.firstOrNull {
                            (it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0
                        }
                        obdWriteChar = writeChar
                        updateObd2Metadata(
                            adapterName = deviceName,
                            transportType = "BLE",
                            adapterFirmware = null,
                            protocolName = null
                        )
                        if (notifyChar != null) {
                            try {
                                gatt.setCharacteristicNotification(notifyChar, true)
                                val cccd = notifyChar.getDescriptor(CCCD_UUID)
                                if (cccd != null && writeCccdDescriptor(gatt, cccd)) {
                                    descriptorFallbackJob?.cancel()
                                    descriptorFallbackJob = scope.launch {
                                        delay(DESCRIPTOR_WRITE_TIMEOUT_MS)
                                        if (obdGatt === gatt && obdPollJob?.isActive != true) {
                                            startObd2Polling(gatt, deviceName)
                                        }
                                    }
                                    return
                                }
                            } catch (_: SecurityException) {}
                        }
                        startObd2Polling(gatt, deviceName)
                    }

                    override fun onDescriptorWrite(
                        gatt: BluetoothGatt,
                        descriptor: BluetoothGattDescriptor,
                        status: Int
                    ) {
                        if (obdGatt !== gatt || descriptor.uuid != CCCD_UUID) return
                        descriptorFallbackJob?.cancel()
                        descriptorFallbackJob = null
                        if (obdPollJob?.isActive != true) {
                            startObd2Polling(gatt, deviceName)
                        }
                    }

                    override fun onCharacteristicChanged(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        value: ByteArray
                    ) {
                        if (obdGatt !== gatt) return
                        handleObd2Chunk(value.toString(Charsets.US_ASCII))
                    }

                    @Suppress("DEPRECATION")
                    override fun onCharacteristicChanged(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic
                    ) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU || obdGatt !== gatt) return
                        val chunk = characteristic.value?.toString(Charsets.US_ASCII).orEmpty()
                        handleObd2Chunk(chunk)
                    }
                })
                if (gatt != null) {
                    obdGatt = gatt
                } else {
                    recordFailureBackoffLocked()
                }
            } catch (_: SecurityException) {}
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCccdDescriptor(gatt: BluetoothGatt, cccd: BluetoothGattDescriptor): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(cccd)
            }
        } catch (_: Exception) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun startObd2Polling(gatt: BluetoothGatt, deviceName: String) {
        if (obdGatt !== gatt) return
        obdPollJob?.cancel()
        obdPollJob = scope.launch {
            for (cmd in Obd2Protocol.INIT_COMMANDS) {
                if (!isActive || obdGatt !== gatt) return@launch
                sendObdCommand(gatt, "$cmd\r")
                delay(if (cmd == "ATZ") 900L else 250L)
            }
            sendObdCommand(gatt, "ATSP0\r")
            delay(250L)
            sendObdCommand(gatt, "0100\r")
            delay(800L)
            sendObdCommand(gatt, "0101\r")
            delay(400L)
            sendObdCommand(gatt, "03\r")
            delay(600L)
            sendObdCommand(gatt, "07\r")
            delay(600L)
            sendObdCommand(gatt, "01A6\r")
            delay(400L)

            _snapshot.update {
                it.copy(
                    obdConnectionState = Obd2ConnectionState.CONNECTED,
                    obdStatusDetail = "Connected BLE ($deviceName)"
                )
            }

            var healthIndex = 0
            var lastHealthPollMs = 0L
            while (isActive && obdGatt === gatt && !obdPausedFlag) {
                if (clearDtcRequested) {
                    clearDtcRequested = false
                    val currentRpm = _snapshot.value.obd2?.engineRpm ?: 0
                    if (currentRpm > 0) {
                        _snapshot.update { it.copy(lastClearDtcResult = "Stop engine (0 RPM) before clearing DTCs") }
                    } else {
                        sendObdCommand(gatt, "04\r")
                        delay(700L)
                        sendObdCommand(gatt, "0101\r")
                        delay(400L)
                        sendObdCommand(gatt, "03\r")
                        delay(500L)
                        sendObdCommand(gatt, "07\r")
                        delay(500L)
                        _snapshot.update { it.copy(lastClearDtcResult = "DTCs cleared") }
                    }
                }
                if (dtcRescanRequested) {
                    dtcRescanRequested = false
                    sendObdCommand(gatt, "0101\r")
                    delay(400L)
                    sendObdCommand(gatt, "03\r")
                    delay(500L)
                    sendObdCommand(gatt, "07\r")
                    delay(500L)
                }

                for ((_, cmd) in FAST_PID_COMMANDS) {
                    if (!isActive || obdGatt !== gatt) break
                    sendObdCommand(gatt, "$cmd\r")
                    delay(180L)
                }

                val now = System.currentTimeMillis()
                if (now - lastHealthPollMs >= HEALTH_POLL_INTERVAL_MS) {
                    lastHealthPollMs = now
                    val (_, cmd) = HEALTH_PID_COMMANDS[healthIndex % HEALTH_PID_COMMANDS.size]
                    healthIndex = (healthIndex + 1) % HEALTH_PID_COMMANDS.size
                    sendObdCommand(gatt, "$cmd\r")
                    delay(250L)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendObdCommand(gatt: BluetoothGatt, cmd: String) {
        val ch = obdWriteChar ?: return
        val bytes = cmd.toByteArray(Charsets.US_ASCII)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val writeType = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                } else {
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                }
                gatt.writeCharacteristic(ch, bytes, writeType)
            } else {
                @Suppress("DEPRECATION")
                ch.value = bytes
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(ch)
            }
        } catch (_: Exception) {}
    }

    private fun handleObd2Chunk(chunk: String) {
        if (chunk.isEmpty()) return
        val completedResponses = mutableListOf<String>()
        synchronized(obdBufferLock) {
            obdBuffer.append(chunk)
            var start = 0
            for (i in 0 until obdBuffer.length) {
                if (obdBuffer[i] == '>') {
                    val frame = obdBuffer.substring(start, i).trim()
                    if (frame.isNotEmpty()) {
                        completedResponses.add(frame)
                    }
                    start = i + 1
                }
            }
            if (start > 0) {
                obdBuffer.delete(0, start)
            }
            // Fallback for single-line adapters that end lines with \r/\n without '>'
            if (start == 0) {
                val text = obdBuffer.toString()
                if ((text.endsWith('\r') || text.endsWith('\n')) &&
                    !text.contains(":") &&
                    !text.contains("43") &&
                    !text.contains("47") &&
                    !text.contains("49")
                ) {
                    val trimmed = text.trim()
                    if (trimmed.isNotEmpty()) {
                        completedResponses.add(trimmed)
                    }
                    obdBuffer.clear()
                }
            }
            if (obdBuffer.length > 2048) {
                obdBuffer.clear()
            }
        }

        completedResponses.forEach { raw ->
            processRawObd2Response(raw)
        }
    }

    private fun processRawObd2Response(raw: String) {
        Obd2Protocol.parseBatteryVoltage(raw)?.let { v ->
            mergeObd2Reading(BleObd2Reading(batteryVoltageV = v))
        }
        applyMode01RawResponse(raw)

        val p00 = Obd2Protocol.parseSupportedPids(raw, 0x00)
        val p20 = Obd2Protocol.parseSupportedPids(raw, 0x20)
        val p40 = Obd2Protocol.parseSupportedPids(raw, 0x40)
        val p60 = Obd2Protocol.parseSupportedPids(raw, 0x60)
        val p80 = Obd2Protocol.parseSupportedPids(raw, 0x80)
        val pA0 = Obd2Protocol.parseSupportedPids(raw, 0xA0)
        val allDiscovered = p00 + p20 + p40 + p60 + p80 + pA0
        if (allDiscovered.isNotEmpty()) {
            updateSupportedPids(allDiscovered)
        }

        val lines = Obd2Protocol.normalizeHexPayload(raw)
        val firstBytes = lines.firstNotNullOfOrNull { Obd2Protocol.extractHexBytes(it).takeIf { b -> b.isNotEmpty() } }
        if (firstBytes != null) {
            when (firstBytes[0]) {
                0x43 -> {
                    val stored = Obd2Protocol.parseDtcResponse(raw, isPending = false)
                    applyDtcUpdate(milStatus = null, storedDtcs = stored, pendingDtcs = null)
                }
                0x47 -> {
                    val pending = Obd2Protocol.parseDtcResponse(raw, isPending = true)
                    applyDtcUpdate(milStatus = null, storedDtcs = null, pendingDtcs = pending)
                }
                0x49 -> {
                    Obd2Protocol.parseVinResponse(raw)?.let { vin ->
                        mergeObd2Reading(BleObd2Reading(vin = vin))
                    }
                }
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
        private const val SCAN_TIMEOUT_MS = 30_000L
        private const val DESCRIPTOR_WRITE_TIMEOUT_MS = 1_500L
        private const val RECONNECT_BASE_BACKOFF_MS = 2_000L
        private const val RECONNECT_MAX_BACKOFF_MS = 30_000L
        private const val FAST_POLL_INTERVAL_MS = 180L
        private const val SUZUKI_SDS_POLL_INTERVAL_MS = 250L
        private const val HEALTH_POLL_INTERVAL_MS = 1_200L
        private val SPP_BACKOFF_SCHEDULE_MS = longArrayOf(4_000L, 8_000L, 15_000L, 25_000L)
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
