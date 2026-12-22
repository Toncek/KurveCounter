package com.motogeek.telemetry.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LaunchableAppInfo(
    val packageName: String,
    val label: String,
    val icon: Drawable? = null
)

object InstalledAppsRepository {

    val pinnedRidingPackages: List<String> = listOf(
        "com.google.android.apps.maps",
        "com.thorkracing.dmd2launcher",
        "com.spotify.music",
        "ak.alizandro.smartaudiobookplayer",
        "com.audioteka",
        "com.zqc.camera",
        "com.zqc.videolisttest",
        "com.zqc.tirepressure",
        "com.ovz.carscanner",
        "com.chartcross.gpstestplus"
    )

    suspend fun loadLaunchableApps(context: Context): List<LaunchableAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        resolved
            .asSequence()
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == selfPkg) return@mapNotNull null
                val label = info.loadLabel(pm).toString().takeIf { it.isNotBlank() } ?: pkg
                val icon = runCatching { info.loadIcon(pm) }.getOrNull()
                LaunchableAppInfo(
                    packageName = pkg,
                    label = label,
                    icon = icon
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    fun filterPinnedApps(allApps: List<LaunchableAppInfo>): List<LaunchableAppInfo> {
        val byPkg = allApps.associateBy { it.packageName }
        return pinnedRidingPackages.mapNotNull { byPkg[it] }
    }

    fun launchPackage(context: Context, pkg: String): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (pkg == "com.google.android.apps.maps") {
            FastResumeStateStore.updateAndPersistAsync(context.applicationContext) { snap ->
                snap.copy(
                    savedWallMs = System.currentTimeMillis(),
                    activeUiSurface = ActiveUiSurface.GOOGLE_MAPS
                )
            }
        }
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }
}
