package com.motogeek.telemetry.launcher

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.provider.Settings
import com.motogeek.telemetry.BuildConfig

data class HomeSettingsIntentSpec(
    val action: String,
    val flags: Int
)

/**
 * Resolves universal Android launcher activation, default-HOME state, OEM DVR camera presence,
 * and system settings navigation across both phone and dvrLauncher product flavors.
 */
object LauncherModeManager {
    const val PACKAGE_OEM_DVR_CAMERA = "com.zqc.camera"

    fun isLauncherUiActive(
        isDvrFlavor: Boolean = BuildConfig.IS_DVR_LAUNCHER,
        isDefaultHome: Boolean = false,
        launchedAsHomeIntent: Boolean = false,
        launcherModeEnabled: Boolean = false
    ): Boolean = isDvrFlavor || isDefaultHome || launchedAsHomeIntent || launcherModeEnabled

    fun isLauncherUiActive(
        context: Context,
        launchIntent: Intent? = null,
        launcherModeEnabled: Boolean = false,
        isDvrFlavor: Boolean = BuildConfig.IS_DVR_LAUNCHER
    ): Boolean {
        if (isDvrFlavor || launcherModeEnabled) return true
        if (isLaunchedAsHomeIntent(launchIntent)) return true
        return isDefaultHomeApp(context)
    }

    fun isDefaultHomeApp(context: Context): Boolean = runCatching {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
        }
        val resolvedPkg = resolveDefaultActivity(context, homeIntent)?.activityInfo?.packageName
        if (!resolvedPkg.isNullOrBlank()) {
            resolvedPkg == context.packageName
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            roleManager?.isRoleAvailable(RoleManager.ROLE_HOME) == true &&
                roleManager.isRoleHeld(RoleManager.ROLE_HOME)
        } else {
            false
        }
    }.getOrDefault(false)

    fun isLaunchedAsHomeIntent(action: String?, categories: Set<String>?): Boolean =
        action == Intent.ACTION_MAIN && categories?.contains(Intent.CATEGORY_HOME) == true

    fun isLaunchedAsHomeIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        return runCatching {
            isLaunchedAsHomeIntent(
                action = intent.action,
                categories = intent.categories
            )
        }.getOrDefault(false)
    }

    fun hasOemDvrCamera(context: Context): Boolean = runCatching {
        val pm = context.packageManager
        val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getApplicationInfo(
                PACKAGE_OEM_DVR_CAMERA,
                PackageManager.ApplicationInfoFlags.of(0L)
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(PACKAGE_OEM_DVR_CAMERA, 0)
        }
        appInfo.enabled
    }.getOrDefault(false)

    fun resolveHomeSettingsIntentSpec(
        hasHomeSettingsActivity: Boolean = true,
        hasDefaultAppsSettingsActivity: Boolean = true,
        addNewTaskFlag: Boolean = true
    ): HomeSettingsIntentSpec {
        val action = when {
            hasHomeSettingsActivity -> Settings.ACTION_HOME_SETTINGS
            hasDefaultAppsSettingsActivity -> Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val flags = if (addNewTaskFlag) Intent.FLAG_ACTIVITY_NEW_TASK else 0
        return HomeSettingsIntentSpec(action = action, flags = flags)
    }

    fun buildHomeSettingsIntent(
        context: Context? = null,
        addNewTaskFlag: Boolean = true
    ): Intent {
        val spec = if (context != null) {
            resolveHomeSettingsIntentSpec(
                hasHomeSettingsActivity = canResolveActivityAction(
                    context,
                    Settings.ACTION_HOME_SETTINGS
                ),
                hasDefaultAppsSettingsActivity = canResolveActivityAction(
                    context,
                    Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS
                ),
                addNewTaskFlag = addNewTaskFlag
            )
        } else {
            resolveHomeSettingsIntentSpec(addNewTaskFlag = addNewTaskFlag)
        }
        return Intent(spec.action).apply {
            if (spec.flags != 0) {
                addFlags(spec.flags)
            }
        }
    }

    fun openHomeAppSelector(context: Context): Boolean {
        val opened = runCatching {
            context.startActivity(buildHomeSettingsIntent(context = context, addNewTaskFlag = true))
            true
        }.getOrDefault(false)
        if (opened) return true
        return openSettingsAction(context, Settings.ACTION_SETTINGS)
    }

    fun openNotificationListenerSettings(context: Context): Boolean =
        openSettingsAction(context, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

    fun openAccessibilitySettings(context: Context): Boolean =
        openSettingsAction(context, Settings.ACTION_ACCESSIBILITY_SETTINGS)

    private fun openSettingsAction(context: Context, action: String): Boolean = runCatching {
        val targetAction = if (canResolveActivityAction(context, action)) {
            action
        } else {
            Settings.ACTION_SETTINGS
        }
        context.startActivity(
            Intent(targetAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.getOrDefault(false)

    private fun canResolveActivityAction(context: Context, action: String): Boolean = runCatching {
        resolveDefaultActivity(context, Intent(action)) != null
    }.getOrDefault(false)

    private fun resolveDefaultActivity(context: Context, intent: Intent): ResolveInfo? {
        val pm = context.packageManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveActivity(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
    }
}
