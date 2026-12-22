package com.motogeek.telemetry.launcher

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherModeManagerTest {

    private class MinimalContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getPackageName(): String = "com.motogeek.telemetry"
    }

    @Test
    fun isLauncherUiActiveReturnsFalseInPhoneModeWhenAllTriggersOff() {
        assertFalse(
            LauncherModeManager.isLauncherUiActive(
                isDvrFlavor = false,
                isDefaultHome = false,
                launchedAsHomeIntent = false,
                launcherModeEnabled = false
            )
        )
    }

    @Test
    fun isLauncherUiActiveReturnsTrueWhenAnyLauncherTriggerIsActive() {
        assertTrue(
            LauncherModeManager.isLauncherUiActive(
                isDvrFlavor = true,
                isDefaultHome = false,
                launchedAsHomeIntent = false,
                launcherModeEnabled = false
            )
        )
        assertTrue(
            LauncherModeManager.isLauncherUiActive(
                isDvrFlavor = false,
                isDefaultHome = true,
                launchedAsHomeIntent = false,
                launcherModeEnabled = false
            )
        )
        assertTrue(
            LauncherModeManager.isLauncherUiActive(
                isDvrFlavor = false,
                isDefaultHome = false,
                launchedAsHomeIntent = true,
                launcherModeEnabled = false
            )
        )
        assertTrue(
            LauncherModeManager.isLauncherUiActive(
                isDvrFlavor = false,
                isDefaultHome = false,
                launchedAsHomeIntent = false,
                launcherModeEnabled = true
            )
        )
        assertTrue(
            LauncherModeManager.isLauncherUiActive(
                isDvrFlavor = true,
                isDefaultHome = true,
                launchedAsHomeIntent = true,
                launcherModeEnabled = true
            )
        )
    }

    @Test
    fun isLauncherUiActiveContextOverloadHandlesFlavorAndPreferenceWithoutPm() {
        val context = MinimalContext()
        assertTrue(
            LauncherModeManager.isLauncherUiActive(
                context = context,
                launchIntent = null,
                launcherModeEnabled = false,
                isDvrFlavor = true
            )
        )
        assertTrue(
            LauncherModeManager.isLauncherUiActive(
                context = context,
                launchIntent = null,
                launcherModeEnabled = true,
                isDvrFlavor = false
            )
        )
        assertFalse(
            LauncherModeManager.isLauncherUiActive(
                context = context,
                launchIntent = null,
                launcherModeEnabled = false,
                isDvrFlavor = false
            )
        )
    }

    @Test
    fun isLaunchedAsHomeIntentMatchesMainActionWithHomeCategory() {
        assertTrue(
            LauncherModeManager.isLaunchedAsHomeIntent(
                action = Intent.ACTION_MAIN,
                categories = setOf(Intent.CATEGORY_HOME)
            )
        )
        assertTrue(
            LauncherModeManager.isLaunchedAsHomeIntent(
                action = Intent.ACTION_MAIN,
                categories = setOf(Intent.CATEGORY_HOME, Intent.CATEGORY_DEFAULT)
            )
        )
    }

    @Test
    fun isLaunchedAsHomeIntentRejectsNonHomeActionsCategoriesAndNulls() {
        assertFalse(
            LauncherModeManager.isLaunchedAsHomeIntent(
                action = Intent.ACTION_MAIN,
                categories = setOf(Intent.CATEGORY_LAUNCHER)
            )
        )
        assertFalse(
            LauncherModeManager.isLaunchedAsHomeIntent(
                action = Intent.ACTION_VIEW,
                categories = setOf(Intent.CATEGORY_HOME)
            )
        )
        assertFalse(
            LauncherModeManager.isLaunchedAsHomeIntent(
                action = null,
                categories = setOf(Intent.CATEGORY_HOME)
            )
        )
        assertFalse(
            LauncherModeManager.isLaunchedAsHomeIntent(
                action = "",
                categories = setOf(Intent.CATEGORY_HOME)
            )
        )
        assertFalse(
            LauncherModeManager.isLaunchedAsHomeIntent(
                action = Intent.ACTION_MAIN,
                categories = null
            )
        )
        assertFalse(
            LauncherModeManager.isLaunchedAsHomeIntent(
                action = Intent.ACTION_MAIN,
                categories = emptySet()
            )
        )
        assertFalse(LauncherModeManager.isLaunchedAsHomeIntent(null))
    }

    @Test
    fun resolveHomeSettingsIntentSpecSelectsPrimaryAndFallbacksWithFlags() {
        val primary = LauncherModeManager.resolveHomeSettingsIntentSpec(
            hasHomeSettingsActivity = true,
            hasDefaultAppsSettingsActivity = true,
            addNewTaskFlag = true
        )
        assertEquals(Settings.ACTION_HOME_SETTINGS, primary.action)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, primary.flags)

        val defaultAppsFallback = LauncherModeManager.resolveHomeSettingsIntentSpec(
            hasHomeSettingsActivity = false,
            hasDefaultAppsSettingsActivity = true,
            addNewTaskFlag = true
        )
        assertEquals(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, defaultAppsFallback.action)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, defaultAppsFallback.flags)

        val settingsFallback = LauncherModeManager.resolveHomeSettingsIntentSpec(
            hasHomeSettingsActivity = false,
            hasDefaultAppsSettingsActivity = false,
            addNewTaskFlag = true
        )
        assertEquals(Settings.ACTION_SETTINGS, settingsFallback.action)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, settingsFallback.flags)

        val inTask = LauncherModeManager.resolveHomeSettingsIntentSpec(
            hasHomeSettingsActivity = true,
            hasDefaultAppsSettingsActivity = true,
            addNewTaskFlag = false
        )
        assertEquals(Settings.ACTION_HOME_SETTINGS, inTask.action)
        assertEquals(0, inTask.flags)
    }

    @Test
    fun buildHomeSettingsIntentConstructsExpectedIntentWhenFrameworkAvailable() {
        try {
            val intent = LauncherModeManager.buildHomeSettingsIntent()
            assertEquals(Settings.ACTION_HOME_SETTINGS, intent.action)
            assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)

            val sameTaskIntent = LauncherModeManager.buildHomeSettingsIntent(addNewTaskFlag = false)
            assertEquals(Settings.ACTION_HOME_SETTINGS, sameTaskIntent.action)
            assertEquals(0, sameTaskIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
        } catch (e: RuntimeException) {
            assertTrue(
                "Unexpected RuntimeException: ${e.message}",
                e.message?.contains("not mocked", ignoreCase = true) == true
            )
        }
    }

    @Test
    fun contextDependentQueriesDegradeGracefullyWhenPackageManagerUnavailable() {
        val context = MinimalContext()
        assertFalse(LauncherModeManager.isDefaultHomeApp(context))
        assertFalse(LauncherModeManager.hasOemDvrCamera(context))
    }
}
