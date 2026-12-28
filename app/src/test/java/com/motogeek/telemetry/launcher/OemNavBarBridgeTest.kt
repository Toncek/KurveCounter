package com.motogeek.telemetry.launcher

import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OemNavBarBridgeTest {

    @Before
    fun setUp() {
        OemNavBarBridge.resetForTest()
    }

    @After
    fun tearDown() {
        OemNavBarBridge.resetForTest()
    }

    @Test
    fun resolveCommandMapsAllOemAndStandardActions() {
        assertEquals(
            OemNavCommand.TOGGLE_APP_DRAWER,
            OemNavBarBridge.resolveCommand(
                action = OemNavBarBridge.ACTION_OEM_APP_LIST,
                categories = null,
                closeDialogsReason = null
            )
        )
        assertEquals(
            OemNavCommand.TOGGLE_APP_DRAWER,
            OemNavBarBridge.resolveCommand(
                action = OemNavBarBridge.ACTION_OEM_APPLIST_ACTIVITY,
                categories = setOf(Intent.CATEGORY_DEFAULT),
                closeDialogsReason = null
            )
        )
        assertEquals(
            OemNavCommand.TOGGLE_APP_DRAWER,
            OemNavBarBridge.resolveCommand(
                action = Intent.ACTION_ALL_APPS,
                categories = setOf(Intent.CATEGORY_DEFAULT),
                closeDialogsReason = null
            )
        )
        assertEquals(
            OemNavCommand.TOGGLE_APP_DRAWER,
            OemNavBarBridge.resolveCommand(
                action = OemNavBarBridge.ACTION_CLOSE_SYSTEM_DIALOGS,
                categories = null,
                closeDialogsReason = "recentapps"
            )
        )
        assertEquals(
            OemNavCommand.OPEN_APP_DRAWER,
            OemNavBarBridge.resolveCommand(
                action = OemNavBarBridge.ACTION_OEM_OPEN_APPLIST,
                categories = null,
                closeDialogsReason = null
            )
        )
        assertEquals(
            OemNavCommand.CLOSE_APP_DRAWER,
            OemNavBarBridge.resolveCommand(
                action = OemNavBarBridge.ACTION_OEM_CLOSE_APPLIST,
                categories = null,
                closeDialogsReason = null
            )
        )
        assertEquals(
            OemNavCommand.GO_HOME,
            OemNavBarBridge.resolveCommand(
                action = OemNavBarBridge.ACTION_OEM_RETURN_LAUNCHER,
                categories = null,
                closeDialogsReason = null
            )
        )
        assertEquals(
            OemNavCommand.GO_HOME,
            OemNavBarBridge.resolveCommand(
                action = OemNavBarBridge.ACTION_CLOSE_SYSTEM_DIALOGS,
                categories = null,
                closeDialogsReason = "homekey"
            )
        )
        assertEquals(
            OemNavCommand.GO_HOME,
            OemNavBarBridge.resolveCommand(
                action = Intent.ACTION_MAIN,
                categories = setOf(Intent.CATEGORY_HOME),
                closeDialogsReason = null
            )
        )
        assertEquals(
            OemNavCommand.GO_HOME,
            OemNavBarBridge.resolveCommand(
                action = Intent.ACTION_MAIN,
                categories = setOf(Intent.CATEGORY_HOME, Intent.CATEGORY_DEFAULT),
                closeDialogsReason = null
            )
        )
    }

    @Test
    fun resolveCommandRejectsUnrelatedActionsReasonsAndCategories() {
        assertNull(
            OemNavBarBridge.resolveCommand(
                action = Intent.ACTION_MAIN,
                categories = setOf(Intent.CATEGORY_LAUNCHER),
                closeDialogsReason = null
            )
        )
        assertNull(
            OemNavBarBridge.resolveCommand(
                action = Intent.ACTION_MAIN,
                categories = emptySet(),
                closeDialogsReason = null
            )
        )
        assertNull(
            OemNavBarBridge.resolveCommand(
                action = Intent.ACTION_MAIN,
                categories = null,
                closeDialogsReason = null
            )
        )
        assertNull(
            OemNavBarBridge.resolveCommand(
                action = OemNavBarBridge.ACTION_CLOSE_SYSTEM_DIALOGS,
                categories = null,
                closeDialogsReason = "lock"
            )
        )
        assertNull(
            OemNavBarBridge.resolveCommand(
                action = OemNavBarBridge.ACTION_CLOSE_SYSTEM_DIALOGS,
                categories = null,
                closeDialogsReason = null
            )
        )
        assertNull(
            OemNavBarBridge.resolveCommand(
                action = "com.example.UNKNOWN",
                categories = null,
                closeDialogsReason = null
            )
        )
        assertNull(
            OemNavBarBridge.resolveCommand(
                action = null,
                categories = null,
                closeDialogsReason = null
            )
        )
    }

    @Test
    fun dispatchDebouncesSameCommandWithin250Ms() {
        assertNull(OemNavBarBridge.events.value)

        assertTrue(OemNavBarBridge.dispatch(OemNavCommand.GO_HOME, nowMs = 1_000L))
        assertEquals(1L, OemNavBarBridge.events.value?.seq)
        assertEquals(OemNavCommand.GO_HOME, OemNavBarBridge.events.value?.command)

        assertFalse(OemNavBarBridge.dispatch(OemNavCommand.GO_HOME, nowMs = 1_100L))
        assertFalse(OemNavBarBridge.dispatch(OemNavCommand.GO_HOME, nowMs = 1_249L))
        assertEquals(1L, OemNavBarBridge.events.value?.seq)

        assertTrue(OemNavBarBridge.dispatch(OemNavCommand.GO_HOME, nowMs = 1_250L))
        assertEquals(2L, OemNavBarBridge.events.value?.seq)
        assertEquals(OemNavCommand.GO_HOME, OemNavBarBridge.events.value?.command)
    }

    @Test
    fun dispatchAllowsDifferentCommandsWithoutDebounce() {
        assertTrue(OemNavBarBridge.dispatch(OemNavCommand.GO_HOME, nowMs = 0L))
        assertEquals(1L, OemNavBarBridge.events.value?.seq)
        assertEquals(OemNavCommand.GO_HOME, OemNavBarBridge.events.value?.command)

        assertTrue(OemNavBarBridge.dispatch(OemNavCommand.TOGGLE_APP_DRAWER, nowMs = 10L))
        assertEquals(2L, OemNavBarBridge.events.value?.seq)
        assertEquals(OemNavCommand.TOGGLE_APP_DRAWER, OemNavBarBridge.events.value?.command)
        assertFalse(OemNavBarBridge.events.value?.forceOpenIfFromSubRoute ?: true)

        assertTrue(
            OemNavBarBridge.dispatch(
                command = OemNavCommand.OPEN_APP_DRAWER,
                nowMs = 20L,
                forceOpenIfFromSubRoute = true
            )
        )
        assertEquals(3L, OemNavBarBridge.events.value?.seq)
        assertEquals(OemNavCommand.OPEN_APP_DRAWER, OemNavBarBridge.events.value?.command)
        assertTrue(OemNavBarBridge.events.value?.forceOpenIfFromSubRoute == true)

        assertTrue(OemNavBarBridge.dispatch(OemNavCommand.CLOSE_APP_DRAWER, nowMs = 30L))
        assertEquals(4L, OemNavBarBridge.events.value?.seq)
        assertEquals(OemNavCommand.CLOSE_APP_DRAWER, OemNavBarBridge.events.value?.command)

        assertTrue(OemNavBarBridge.dispatch(OemNavCommand.GO_HOME, nowMs = 40L))
        assertEquals(5L, OemNavBarBridge.events.value?.seq)
        assertEquals(OemNavCommand.GO_HOME, OemNavBarBridge.events.value?.command)
    }
}
