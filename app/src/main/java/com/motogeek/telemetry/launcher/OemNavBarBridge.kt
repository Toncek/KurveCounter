package com.motogeek.telemetry.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.motogeek.telemetry.MainActivity
import com.motogeek.telemetry.service.AppForegroundTracker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class OemNavCommand {
    GO_HOME,
    TOGGLE_APP_DRAWER,
    OPEN_APP_DRAWER,
    CLOSE_APP_DRAWER
}

data class OemNavEvent(
    val seq: Long,
    val command: OemNavCommand,
    val forceOpenIfFromSubRoute: Boolean = false
)

/**
 * Bridges OEM left-side nav bar broadcasts/activities (Home & Switch/Apps buttons)
 * into reactive Compose events with 250 ms same-command deduplication.
 */
object OemNavBarBridge {
    const val ACTION_OEM_APP_LIST = "com.zqc.action.launcher.app.list"
    const val ACTION_OEM_OPEN_APPLIST = "com.zqc.action.launche.applist"
    const val ACTION_OEM_CLOSE_APPLIST = "com.zqc.action.close.applist"
    const val ACTION_OEM_RETURN_LAUNCHER = "com.zqc.action.return.launcher"
    const val ACTION_OEM_APPLIST_ACTIVITY = "com.zqc.applist"
    const val ACTION_CLOSE_SYSTEM_DIALOGS = "android.intent.action.CLOSE_SYSTEM_DIALOGS"
    const val EXTRA_OEM_NAV_COMMAND = "extra_oem_nav_command"
    const val EXTRA_CLOSE_DIALOGS_REASON = "reason"
    const val REASON_HOME_KEY = "homekey"
    const val REASON_RECENT_APPS = "recentapps"
    const val DEBOUNCE_MS = 250L

    private val lock = Any()
    private var nextSeq: Long = 0L
    private var lastCommand: OemNavCommand? = null
    private var lastDispatchMs: Long = Long.MIN_VALUE
    private var lastConsumedCockpitSeq: Long = 0L

    private val _events = MutableStateFlow<OemNavEvent?>(null)
    val events: StateFlow<OemNavEvent?> = _events.asStateFlow()

    fun resolveCommand(
        action: String?,
        categories: Set<String>?,
        closeDialogsReason: String?
    ): OemNavCommand? = when (action) {
        ACTION_OEM_APP_LIST,
        ACTION_OEM_APPLIST_ACTIVITY,
        Intent.ACTION_ALL_APPS -> OemNavCommand.TOGGLE_APP_DRAWER

        ACTION_OEM_OPEN_APPLIST -> OemNavCommand.OPEN_APP_DRAWER

        ACTION_OEM_CLOSE_APPLIST -> OemNavCommand.CLOSE_APP_DRAWER

        ACTION_OEM_RETURN_LAUNCHER -> OemNavCommand.GO_HOME

        ACTION_CLOSE_SYSTEM_DIALOGS -> when (closeDialogsReason) {
            REASON_RECENT_APPS -> OemNavCommand.TOGGLE_APP_DRAWER
            REASON_HOME_KEY -> OemNavCommand.GO_HOME
            else -> null
        }

        Intent.ACTION_MAIN -> {
            if (categories?.contains(Intent.CATEGORY_HOME) == true) {
                OemNavCommand.GO_HOME
            } else {
                null
            }
        }

        else -> null
    }

    fun buildDynamicIntentFilter(): IntentFilter = IntentFilter().apply {
        addAction(ACTION_OEM_APP_LIST)
        addAction(ACTION_OEM_OPEN_APPLIST)
        addAction(ACTION_OEM_CLOSE_APPLIST)
        addAction(ACTION_OEM_RETURN_LAUNCHER)
        addAction(ACTION_CLOSE_SYSTEM_DIALOGS)
    }

    fun dispatch(
        command: OemNavCommand,
        nowMs: Long = System.currentTimeMillis(),
        forceOpenIfFromSubRoute: Boolean = false
    ): Boolean {
        synchronized(lock) {
            val elapsedMs = nowMs - lastDispatchMs
            if (lastCommand == command &&
                lastDispatchMs != Long.MIN_VALUE &&
                elapsedMs >= 0L &&
                elapsedMs < DEBOUNCE_MS
            ) {
                return false
            }
            lastCommand = command
            lastDispatchMs = nowMs
            nextSeq += 1L
            _events.value = OemNavEvent(
                seq = nextSeq,
                command = command,
                forceOpenIfFromSubRoute = forceOpenIfFromSubRoute
            )
            return true
        }
    }

    internal fun consumeForCockpit(seq: Long): Boolean = synchronized(lock) {
        if (seq <= lastConsumedCockpitSeq) return false
        lastConsumedCockpitSeq = seq
        true
    }

    internal fun resetForTest() {
        synchronized(lock) {
            nextSeq = 0L
            lastCommand = null
            lastDispatchMs = Long.MIN_VALUE
            lastConsumedCockpitSeq = 0L
            _events.value = null
        }
    }
}

/**
 * Receives OEM left-side nav bar broadcasts and either brings MainActivity to front
 * when in background or dispatches directly to [OemNavBarBridge].
 */
class OemNavBarReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context ?: return
        val command = OemNavBarBridge.resolveCommand(
            action = intent?.action,
            categories = intent?.categories,
            closeDialogsReason = intent?.getStringExtra(OemNavBarBridge.EXTRA_CLOSE_DIALOGS_REASON)
        ) ?: return

        if (!AppForegroundTracker.isAppInForeground &&
            command != OemNavCommand.CLOSE_APP_DRAWER &&
            LauncherModeManager.isLauncherUiActive(ctx)
        ) {
            val launchIntent = Intent(ctx, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
                putExtra(OemNavBarBridge.EXTRA_OEM_NAV_COMMAND, command.name)
            }
            runCatching { ctx.startActivity(launchIntent) }
                .onFailure { OemNavBarBridge.dispatch(command) }
        } else {
            OemNavBarBridge.dispatch(command)
        }
    }
}
