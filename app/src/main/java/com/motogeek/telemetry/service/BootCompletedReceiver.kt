package com.motogeek.telemetry.service

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.motogeek.telemetry.data.local.MotoGeekDatabase
import com.motogeek.telemetry.domain.navigation.KurveAppCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val appContext = context.applicationContext
                    val prefs = TelemetryPreferences(appContext)
                    val coordinator = KurveAppCoordinator.getInstance(appContext)

                    val hasFine = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    val hasCoarse = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    val hasBackground = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
                    } else {
                        true
                    }

                    // 1. Restore any interrupted active navigation from ActiveNavigationStateEntity
                    val savedNav = MotoGeekDatabase.getDatabase(appContext).motoGeekDao().getActiveNavigationState()
                    if (savedNav != null && savedNav.isNavigating) {
                        coordinator.navigationController.restoreFromDatabaseIfActive()
                        if ((hasFine || hasCoarse) && hasBackground) {
                            try {
                                val navRideIntent = Intent(appContext, TelemetryForegroundService::class.java).apply {
                                    action = TelemetryForegroundService.ACTION_START_RIDE
                                    putExtra(TelemetryForegroundService.EXTRA_MOTORCYCLE_ID, savedNav.vehicleId)
                                }
                                ContextCompat.startForegroundService(appContext, navRideIntent)
                            } catch (e: Exception) {
                                Log.w("BootCompletedReceiver", "FGS blocked on boot; posting one-tap resume notification", e)
                                BluetoothAutoStartManager.showOneTapRideStartNotification(
                                    context = appContext,
                                    vehicleId = savedNav.vehicleId,
                                    deviceLabel = "Active Route"
                                )
                            }
                        } else {
                            BluetoothAutoStartManager.showOneTapRideStartNotification(
                                context = appContext,
                                vehicleId = savedNav.vehicleId,
                                deviceLabel = "Active Route"
                            )
                        }
                    } else if (prefs.startOnBoot && (hasFine || hasCoarse) && hasBackground) {
                        try {
                            val serviceIntent = Intent(appContext, TelemetryForegroundService::class.java).apply {
                                action = TelemetryForegroundService.ACTION_START_MONITORING
                            }
                            ContextCompat.startForegroundService(appContext, serviceIntent)
                        } catch (e: Exception) {
                            Log.w("BootCompletedReceiver", "Cannot start FGS from boot on this Android version", e)
                        }
                    }
                } catch (e: Exception) {
                    Log.w("BootCompletedReceiver", "Boot recovery failed", e)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }
}
