package com.motogeek.telemetry.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.motogeek.telemetry.BuildConfig
import com.motogeek.telemetry.MainActivity
import com.motogeek.telemetry.R
import com.motogeek.telemetry.domain.ble.BleTelemetryManager
import java.util.concurrent.Executor

data class PairedBtDeviceInfo(
    val address: String,
    val name: String
)

/**
 * Android 12-15 compliant Bluetooth auto-connect & start coordinator.
 * Never attempts silent background FGS launches on Android 12+; instead posts an
 * interactive high-priority notification with one-tap Start Ride, or uses
 * CompanionDeviceManager association where granted.
 */
object BluetoothAutoStartManager {
    private const val CHANNEL_ID = "bt_vehicle_autostart_quiet_v2"
    private const val LEGACY_CHANNEL_ID = "bt_vehicle_autostart"
    private const val NOTIF_ID = 2042
    private const val COOLDOWN_PREFS_NAME = "bt_autostart_cooldown"
    private const val DEVICE_COOLDOWN_MS = 30L * 60_000L

    @SuppressLint("MissingPermission")
    fun listPairedBluetoothDevices(context: Context): List<PairedBtDeviceInfo> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return emptyList()
        }
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return emptyList()
        val adapter: BluetoothAdapter = manager.adapter ?: return emptyList()
        return try {
            adapter.bondedDevices
                ?.map { PairedBtDeviceInfo(it.address.orEmpty(), it.name?.ifBlank { it.address } ?: it.address.orEmpty()) }
                ?.sortedBy { it.name }
                ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    fun requestCompanionAssociation(
        context: Context,
        deviceNameFilter: String? = null,
        onIntentSenderReady: (IntentSender) -> Unit,
        onFailure: (String) -> Unit
    ) {
        val cdm = context.getSystemService(Context.COMPANION_DEVICE_SERVICE) as? CompanionDeviceManager
        if (cdm == null) {
            onFailure("CompanionDeviceManager unavailable")
            return
        }
        val filterBuilder = BluetoothDeviceFilter.Builder()
        if (!deviceNameFilter.isNullOrBlank()) {
            filterBuilder.setNamePattern(java.util.regex.Pattern.compile(".*${java.util.regex.Pattern.quote(deviceNameFilter)}.*", java.util.regex.Pattern.CASE_INSENSITIVE))
        }
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filterBuilder.build())
            .build()
        val executor = Executor { r -> ContextCompat.getMainExecutor(context).execute(r) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            cdm.associate(
                request,
                executor,
                object : CompanionDeviceManager.Callback() {
                    override fun onAssociationPending(intentSender: IntentSender) {
                        onIntentSenderReady(intentSender)
                    }

                    override fun onFailure(error: CharSequence?) {
                        onFailure(error?.toString() ?: "Association failed")
                    }
                }
            )
        } else {
            @Suppress("DEPRECATION")
            cdm.associate(
                request,
                object : CompanionDeviceManager.Callback() {
                    @Deprecated("Deprecated in Java")
                    override fun onDeviceFound(chooserLauncher: IntentSender) {
                        onIntentSenderReady(chooserLauncher)
                    }

                    override fun onFailure(error: CharSequence?) {
                        onFailure(error?.toString() ?: "Association failed")
                    }
                },
                null
            )
        }
    }

    fun handleBluetoothDeviceConnected(context: Context, deviceName: String?, deviceAddress: String?) {
        if (BuildConfig.IS_DVR_LAUNCHER) return
        // Google Play Android Auto quality (DD-1): never show phone popups/notifications during active car session
        if (com.motogeek.telemetry.car.CarNavigationBridge.isCarSessionActive) return
        val prefs = TelemetryPreferences(context)
        if (!prefs.autoStartOnBluetooth) return
        if (prefs.notificationsOnlyWhenAppOpen && !AppForegroundTracker.isAppInForeground) return
        val binding = prefs.findBindingForDevice(deviceAddress, deviceName) ?: return
        if (!binding.autoStartPrompt) return

        val deviceKey = binding.deviceAddress.trim().lowercase()
            .ifBlank { deviceAddress?.trim()?.lowercase().orEmpty() }
            .ifBlank { binding.deviceName.trim().lowercase() }
            .ifBlank { deviceName?.trim()?.lowercase().orEmpty() }
            .ifBlank { binding.vehicleId }

        // On Android 12-15, background FGS start with LOCATION type throws ForegroundServiceStartNotAllowedException.
        // Post a quiet one-tap notification that launches MainActivity/Service safely in the foreground.
        showOneTapRideStartNotification(
            context = context,
            vehicleId = binding.vehicleId,
            deviceLabel = binding.deviceName.ifBlank { deviceName ?: deviceAddress ?: "Bluetooth" },
            cooldownKey = deviceKey
        )
    }

    @JvmOverloads
    fun showOneTapRideStartNotification(
        context: Context,
        vehicleId: String,
        deviceLabel: String,
        cooldownKey: String? = null
    ) {
        if (BuildConfig.IS_DVR_LAUNCHER) return
        if (com.motogeek.telemetry.car.CarNavigationBridge.isCarSessionActive) return
        if (TelemetryPreferences(context).notificationsOnlyWhenAppOpen && !AppForegroundTracker.isAppInForeground) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val cooldownPrefs = context.getSharedPreferences(COOLDOWN_PREFS_NAME, Context.MODE_PRIVATE)
        val normalizedKey = (cooldownKey ?: "$vehicleId::$deviceLabel").trim().lowercase()
        val nowMs = System.currentTimeMillis()
        val lastShownMs = cooldownPrefs.getLong(normalizedKey, 0L)
        if (nowMs - lastShownMs in 0L until DEVICE_COOLDOWN_MS) return

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.bt_start_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
        }
        manager.createNotificationChannel(channel)
        if (manager.getNotificationChannel(LEGACY_CHANNEL_ID) != null) {
            manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        }

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_START_RIDE_VEHICLE_ID, vehicleId)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            vehicleId.hashCode(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.bt_start_notif_title, deviceLabel))
            .setContentText(context.getString(R.string.bt_start_notif_body))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .addAction(
                R.mipmap.ic_launcher,
                context.getString(R.string.bt_start_action),
                contentPendingIntent
            )
            .build()

        manager.notify(NOTIF_ID, notification)
        cooldownPrefs.edit().putLong(normalizedKey, nowMs).apply()
    }
}

class BluetoothConnectionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
        val address = try { device?.address } catch (_: SecurityException) { null }
        val name = try { device?.name } catch (_: SecurityException) { null }
        BleTelemetryManager.notifyGlobalBluetoothConnected(name, address)
        BluetoothAutoStartManager.handleBluetoothDeviceConnected(context, name, address)
    }
}

@RequiresApi(Build.VERSION_CODES.S)
class KurveCompanionService : CompanionDeviceService() {
    @Deprecated("Deprecated in Java")
    override fun onDeviceAppeared(address: String) {
        @Suppress("DEPRECATION")
        super.onDeviceAppeared(address)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Log.i("KurveCompanionService", "Companion device appeared (API 31-32): $address")
            BluetoothAutoStartManager.handleBluetoothDeviceConnected(this, null, address)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        super.onDeviceAppeared(associationInfo)
        val label = associationInfo.displayName?.toString()
        val address = associationInfo.deviceMacAddress?.toString()
        Log.i("KurveCompanionService", "Companion device appeared: $label ($address)")
        BluetoothAutoStartManager.handleBluetoothDeviceConnected(this, label, address)
    }
}
