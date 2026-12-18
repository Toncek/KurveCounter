package com.motogeek.telemetry.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.motogeek.telemetry.ui.theme.AppLang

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
            val active = cm.activeNetwork ?: return false
            val capabilities = cm.getNetworkCapabilities(active) ?: return false
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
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

    fun blockMessage(result: NetworkCheckResult, lang: AppLang): String = when (result) {
        NetworkCheckResult.ALLOWED -> ""
        NetworkCheckResult.BLOCKED_FULL_OFFLINE -> lang.pick(
            "Full Offline Mode is enabled — online transfers and downloads are blocked.",
            "Plný offline režim je zapnutý — online prenos dát a sťahovanie sú zablokované.",
            "โหมดออฟไลน์เต็มรูปแบบเปิดใช้งานอยู่ — การรับส่งข้อมูลออนไลน์และการดาวน์โหลดถูกบล็อก"
        )
        NetworkCheckResult.BLOCKED_WIFI_ONLY -> lang.pick(
            "Downloads are restricted to Wi-Fi only. Connect to Wi-Fi or change the setting.",
            "Sťahovanie je obmedzené len na Wi-Fi. Pripojte sa k Wi-Fi alebo zmeňte nastavenie.",
            "จำกัดการดาวน์โหลดเฉพาะผ่าน Wi-Fi กรุณาเชื่อมต่อ Wi-Fi หรือเปลี่ยนการตั้งค่า"
        )
    }

    fun blockMessage(result: NetworkCheckResult, langCode: String): String =
        blockMessage(result, AppLang.fromCode(langCode))

    fun blockMessage(result: NetworkCheckResult, isSk: Boolean): String =
        blockMessage(result, if (isSk) AppLang.SK else AppLang.EN)
}
