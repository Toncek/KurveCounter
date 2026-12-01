package com.motogeek.telemetry.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build

enum class NetworkCheckResult {
    ALLOWED,
    BLOCKED_FULL_OFFLINE,
    BLOCKED_WIFI_ONLY
}

object NetworkPolicyGuard {

    fun isFullOfflineMode(context: Context): Boolean = TelemetryPreferences(context).fullOfflineMode

    fun isDownloadsWifiOnly(context: Context): Boolean = TelemetryPreferences(context).downloadsWifiOnly

    fun isConnectedToWifi(context: Context): Boolean {
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val active = cm.activeNetwork ?: return false
                val capabilities = cm.getNetworkCapabilities(active) ?: return false
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.let { info ->
                    info.isConnected && info.type == ConnectivityManager.TYPE_WIFI
                } ?: false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun evaluateDownloadPolicy(
        fullOfflineMode: Boolean,
        wifiOnly: Boolean,
        isOnWifi: Boolean
    ): NetworkCheckResult = when {
        fullOfflineMode -> NetworkCheckResult.BLOCKED_FULL_OFFLINE
        wifiOnly && !isOnWifi -> NetworkCheckResult.BLOCKED_WIFI_ONLY
        else -> NetworkCheckResult.ALLOWED
    }

    fun checkDownloadAllowed(context: Context): NetworkCheckResult =
        evaluateDownloadPolicy(
            fullOfflineMode = isFullOfflineMode(context),
            wifiOnly = isDownloadsWifiOnly(context),
            isOnWifi = isConnectedToWifi(context)
        )

    fun checkOnlineAllowed(context: Context): Boolean = !isFullOfflineMode(context)

    fun blockMessage(result: NetworkCheckResult, isSk: Boolean): String = when (result) {
        NetworkCheckResult.ALLOWED -> ""
        NetworkCheckResult.BLOCKED_FULL_OFFLINE -> if (isSk) {
            "Plný offline režim je zapnutý — online prenos dát a sťahovanie sú zablokované."
        } else {
            "Full Offline Mode is enabled — online transfers and downloads are blocked."
        }
        NetworkCheckResult.BLOCKED_WIFI_ONLY -> if (isSk) {
            "Sťahovanie je obmedzené len na Wi-Fi. Pripojte sa k Wi-Fi alebo zmeňte nastavenie."
        } else {
            "Downloads are restricted to Wi-Fi only. Connect to Wi-Fi or change the setting."
        }
    }
}
