package com.motogeek.telemetry.domain.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class BleTelemetrySnapshot(
    val isScanning: Boolean = false,
    val frontTpms: BleTpmsReading? = null,
    val rearTpms: BleTpmsReading? = null,
    val obd2: BleObd2Reading? = null,
    val warningMessage: String? = null
)

/**
 * BLE Hardware Telemetry Manager for TPMS tire pressure/temperature beacons and BLE OBD2 dongles.
 */
class BleTelemetryManager(private val context: Context) {
    private val _snapshot = MutableStateFlow(BleTelemetrySnapshot())
    val snapshot: StateFlow<BleTelemetrySnapshot> = _snapshot.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gattLock = Any()
    private val obdBufferLock = Any()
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

    fun hasBlePermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    fun startScanning() {
        if (!hasBlePermissions()) return
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
        val adapter = manager.adapter ?: return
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

    @SuppressLint("MissingPermission")
    fun disconnectObd2() {
        synchronized(gattLock) {
            obdConsecutiveFailures = 0
            obdNextReconnectAllowedAtMs = 0L
            cleanupObdGattLocked()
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
        val name = try { result.device?.name.orEmpty() } catch (_: SecurityException) { "" }
        val record = result.scanRecord ?: return
        val mfg = record.manufacturerSpecificData
        if (mfg != null && mfg.size() > 0 && (name.contains("TPMS", true) || mfg.keyAt(0) == 0x0100)) {
            val bytes = mfg.valueAt(0) ?: return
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
        val serviceUuids = record.serviceUuids.orEmpty().map { it.uuid.toString().lowercase() }
        val looksLikeObd2 = name.contains("OBD", true) ||
            name.contains("ELM327", true) ||
            name.contains("VEEPEAK", true) ||
            name.contains("VGATE", true) ||
            serviceUuids.any { it.startsWith("0000fff0") || it.startsWith("0000ffe0") || it.startsWith("000018f0") }
        if (looksLikeObd2 && obdGatt == null && result.device != null &&
            System.currentTimeMillis() >= obdNextReconnectAllowedAtMs
        ) {
            connectObd2Device(result.device)
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectObd2Device(device: BluetoothDevice) {
        if (!hasBlePermissions()) return
        synchronized(gattLock) {
            if (obdGatt != null || System.currentTimeMillis() < obdNextReconnectAllowedAtMs) return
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
                            try { gatt.discoverServices() } catch (_: SecurityException) {}
                        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                            handleGattDisconnected(gatt)
                        }
                    }

                    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                        if (status != BluetoothGatt.GATT_SUCCESS || obdGatt !== gatt) return
                        val service = gatt.services.firstOrNull { svc ->
                            val id = svc.uuid.toString().lowercase()
                            id.startsWith("0000fff0") || id.startsWith("0000ffe0") || id.startsWith("000018f0")
                        } ?: return
                        val notifyChar = service.characteristics.firstOrNull {
                            (it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                        }
                        val writeChar = service.characteristics.firstOrNull {
                            (it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0
                        }
                        obdWriteChar = writeChar
                        if (notifyChar != null) {
                            try {
                                gatt.setCharacteristicNotification(notifyChar, true)
                                val cccd = notifyChar.getDescriptor(CCCD_UUID)
                                if (cccd != null && writeCccdDescriptor(gatt, cccd)) {
                                    descriptorFallbackJob?.cancel()
                                    descriptorFallbackJob = scope.launch {
                                        delay(DESCRIPTOR_WRITE_TIMEOUT_MS)
                                        if (obdGatt === gatt && obdPollJob?.isActive != true) {
                                            startObd2Polling(gatt)
                                        }
                                    }
                                    return
                                }
                            } catch (_: SecurityException) {}
                        }
                        startObd2Polling(gatt)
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
                            startObd2Polling(gatt)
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
    private fun startObd2Polling(gatt: BluetoothGatt) {
        if (obdGatt !== gatt) return
        obdPollJob?.cancel()
        obdPollJob = scope.launch {
            sendObdCommand(gatt, "ATE0\r")
            delay(400L)
            while (isActive && obdGatt === gatt) {
                sendObdCommand(gatt, "ATRV\r")
                delay(1200L)
                sendObdCommand(gatt, "0105\r")
                delay(1200L)
                sendObdCommand(gatt, "010C\r")
                delay(2000L)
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
        val completedFrames = mutableListOf<String>()
        synchronized(obdBufferLock) {
            obdBuffer.append(chunk)
            var start = 0
            for (i in 0 until obdBuffer.length) {
                val c = obdBuffer[i]
                if (c == '\r' || c == '\n' || c == '>') {
                    if (i > start) {
                        val frame = obdBuffer.substring(start, i).trim()
                        if (frame.isNotEmpty()) {
                            completedFrames.add(frame)
                        }
                    }
                    start = i + 1
                }
            }
            if (start > 0) {
                obdBuffer.delete(0, start)
            }
            if (obdBuffer.length > 1024) {
                obdBuffer.clear()
            }
        }
        completedFrames.forEach { line ->
            val parsed = parseObd2AsciiResponse(line) ?: return@forEach
            _snapshot.update { current ->
                val prev = current.obd2 ?: BleObd2Reading()
                val merged = BleObd2Reading(
                    coolantTempC = parsed.coolantTempC ?: prev.coolantTempC,
                    batteryVoltageV = parsed.batteryVoltageV ?: prev.batteryVoltageV,
                    engineRpm = parsed.engineRpm ?: prev.engineRpm,
                    updatedAtMs = System.currentTimeMillis()
                )
                val updated = current.copy(obd2 = merged)
                updated.copy(warningMessage = evaluateWarnings(updated))
            }
        }
    }

    fun evaluateWarnings(snap: BleTelemetrySnapshot = _snapshot.value): String? {
        snap.frontTpms?.let {
            if (it.pressurePsi < 24.0 || it.pressurePsi > 46.0) {
                return "Front TPMS ${String.format(java.util.Locale.US, "%.1f", it.pressurePsi)} PSI"
            }
        }
        snap.rearTpms?.let {
            if (it.pressurePsi < 24.0 || it.pressurePsi > 50.0) {
                return "Rear TPMS ${String.format(java.util.Locale.US, "%.1f", it.pressurePsi)} PSI"
            }
        }
        snap.obd2?.coolantTempC?.let { temp ->
            if (temp >= 108.0) return "Coolant ${temp.toInt()}°C"
        }
        snap.obd2?.batteryVoltageV?.let { v ->
            if (v in 0.1..11.7) return "Battery ${String.format(java.util.Locale.US, "%.1f", v)}V"
        }
        return null
    }

    companion object {
        private const val SCAN_TIMEOUT_MS = 30_000L
        private const val DESCRIPTOR_WRITE_TIMEOUT_MS = 1_500L
        private const val RECONNECT_BASE_BACKOFF_MS = 2_000L
        private const val RECONNECT_MAX_BACKOFF_MS = 30_000L
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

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
            if (responseBytes.size < 3) return null
            return when (pidHex.uppercase()) {
                "0105" -> {
                    val tempC = (responseBytes[2] - 40).toDouble()
                    BleObd2Reading(coolantTempC = tempC)
                }
                "010C" -> {
                    if (responseBytes.size < 4) return null
                    val rpm = ((responseBytes[2] * 256) + responseBytes[3]) / 4
                    BleObd2Reading(engineRpm = rpm)
                }
                "ATRV" -> {
                    val volts = responseBytes.firstOrNull()?.toDouble()?.div(10.0)
                    volts?.takeIf { it in 5.0..20.0 }?.let { BleObd2Reading(batteryVoltageV = it) }
                }
                else -> null
            }
        }

        fun parseObd2AsciiResponse(line: String): BleObd2Reading? {
            val clean = line.trim().uppercase()
            if (clean.endsWith("V")) {
                val volts = clean.removeSuffix("V").trim().replace(',', '.').toDoubleOrNull()
                if (volts != null && volts.isFinite() && volts in 5.0..20.0) {
                    return BleObd2Reading(batteryVoltageV = volts)
                }
            }
            val hexTokens = clean.split(Regex("\\s+")).mapNotNull { it.toIntOrNull(16) }
            if (hexTokens.size >= 3 && hexTokens[0] == 0x41) {
                return when (hexTokens[1]) {
                    0x05 -> parseObd2PidResponse("0105", hexTokens)
                    0x0C -> parseObd2PidResponse("010C", hexTokens)
                    else -> null
                }
            }
            return null
        }
    }
}
