package com.motogeek.telemetry.domain.offroad

import android.content.Context
import android.view.KeyEvent
import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class ControllerContext(val labelEn: String, val labelSk: String, val labelTh: String) {
    GLOBAL_LONG_PRESS("Global (Long Press Only)", "Globálne (Len dlhé stlačenie)", "ทั้งหมด (กดค้างเท่านั้น)"),
    MAP_VIEW("Map View", "Pohľad mapy", "มุมมองแผนที่"),
    ROADBOOK("Roadbook & Tripmaster", "Roadbook a tripmaster", "โร้ดบุ๊กและทริปมาสเตอร์"),
    MENUS_DIALOGS("Menus & Dialogs", "Menu a dialógy", "เมนูและหน้าต่างโต้ตอบ");

    fun label(appLang: AppLang): String = appLang.pick(labelEn, labelSk, labelTh)
}

enum class ControllerAction(val labelEn: String, val labelSk: String, val labelTh: String) {
    ZOOM_IN("Zoom In", "Priblížiť", "ซูมเข้า"),
    ZOOM_OUT("Zoom Out", "Oddialiť", "ซูมออก"),
    PAN_UP("Pan Up", "Posun hore", "เลื่อนขึ้น"),
    PAN_DOWN("Pan Down", "Posun dole", "เลื่อนลง"),
    PAN_LEFT("Pan Left", "Posun vľavo", "เลื่อนซ้าย"),
    PAN_RIGHT("Pan Right", "Posun vpravo", "เลื่อนขวา"),
    RECENTER("Recenter Map", "Vycentrovať mapu", "จัดกึ่งกลางแผนที่"),
    RAIN_LOCK_TOGGLE("Toggle Rain Lock", "Prepnúť zámok dažďa", "สลับล็อกกันฝน"),
    ROADBOOK_NEXT("Roadbook Scroll Down", "Posun roadbooku nadol", "เลื่อนโร้ดบุ๊กลง"),
    ROADBOOK_PREV("Roadbook Scroll Up", "Posun roadbooku nahor", "เลื่อนโร้ดบุ๊กขึ้น"),
    TRIP1_RESET("Reset Trip 1", "Vynulovať Trip 1", "รีเซ็ต Trip 1"),
    TRIP2_PLUS("Trip 2 +0.1 km", "Trip 2 +0.1 km", "Trip 2 +0.1 กม."),
    TRIP2_MINUS("Trip 2 -0.1 km", "Trip 2 -0.1 km", "Trip 2 -0.1 กม."),
    MENU_NEXT("Menu Next / Down", "Ďalšia položka", "เมนูถัดไป / ลง"),
    MENU_PREV("Menu Previous / Up", "Predošlá položka", "เมนูก่อนหน้า / ขึ้น"),
    MENU_CONFIRM("Confirm / OK", "Potvrdiť / OK", "ยืนยัน / ตกลง"),
    MENU_BACK("Back / Cancel", "Späť / Zrušiť", "กลับ / ยกเลิก");

    fun label(appLang: AppLang): String = appLang.pick(labelEn, labelSk, labelTh)
}

@Serializable
data class ControllerKeyBinding(
    val contextName: String,
    val keyCode: Int,
    val actionName: String,
    val triggerOnLongPress: Boolean = false,
    val allowKeyRepeat: Boolean = true
)

data class DispatchedControllerEvent(
    val action: ControllerAction,
    val context: ControllerContext,
    val isLongPress: Boolean,
    val isRepeat: Boolean
)

/**
 * Offroad / Rally BT & HID handlebar remote KeyEvent mapper.
 * Supports independent bindings per ControllerContext, short press, long press, and key repeat
 * (automatically suppressing key repeat if the keyCode has a Global Long Press binding).
 */
class KeyEventMapper {
    private val bindings = mutableListOf<ControllerKeyBinding>()
    private val downTimestamps = mutableMapOf<Int, Long>()
    private val longPressTriggered = mutableSetOf<Int>()

    fun setBindings(newBindings: List<ControllerKeyBinding>) {
        bindings.clear()
        bindings.addAll(newBindings)
    }

    fun getBindings(): List<ControllerKeyBinding> = bindings.toList()

    fun upsertBinding(binding: ControllerKeyBinding) {
        bindings.removeAll {
            it.contextName == binding.contextName &&
                it.keyCode == binding.keyCode &&
                it.triggerOnLongPress == binding.triggerOnLongPress
        }
        bindings.add(binding)
    }

    fun removeBinding(binding: ControllerKeyBinding) {
        bindings.removeAll {
            it.contextName == binding.contextName &&
                it.keyCode == binding.keyCode &&
                it.triggerOnLongPress == binding.triggerOnLongPress
        }
    }

    fun hasGlobalLongPress(keyCode: Int): Boolean = bindings.any {
        it.contextName == ControllerContext.GLOBAL_LONG_PRESS.name && it.keyCode == keyCode
    }

    fun handleKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        eventTimeMs: Long,
        activeContext: ControllerContext,
        longPressThresholdMs: Long = 550L
    ): DispatchedControllerEvent? {
        val globalLong = bindings.firstOrNull {
            it.contextName == ControllerContext.GLOBAL_LONG_PRESS.name && it.keyCode == keyCode
        }
        val contextBindings = bindings.filter {
            it.contextName == activeContext.name && it.keyCode == keyCode
        }
        if (globalLong == null && contextBindings.isEmpty()) return null

        return when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (repeatCount == 0) {
                    downTimestamps[keyCode] = eventTimeMs
                    longPressTriggered.remove(keyCode)
                    null
                } else {
                    val downAt = downTimestamps[keyCode] ?: eventTimeMs
                    if (globalLong != null) {
                        if (eventTimeMs - downAt >= longPressThresholdMs && longPressTriggered.add(keyCode)) {
                            val act = runCatching { ControllerAction.valueOf(globalLong.actionName) }.getOrNull()
                            return act?.let {
                                DispatchedControllerEvent(it, ControllerContext.GLOBAL_LONG_PRESS, isLongPress = true, isRepeat = false)
                            }
                        }
                        // Suppress key repeat when a Global Long Press is attached to this key
                        return null
                    }
                    val longBind = contextBindings.firstOrNull { it.triggerOnLongPress }
                    if (longBind != null && eventTimeMs - downAt >= longPressThresholdMs && longPressTriggered.add(keyCode)) {
                        val act = runCatching { ControllerAction.valueOf(longBind.actionName) }.getOrNull()
                        return act?.let { DispatchedControllerEvent(it, activeContext, isLongPress = true, isRepeat = false) }
                    }
                    val repeatBind = contextBindings.firstOrNull { !it.triggerOnLongPress && it.allowKeyRepeat }
                    if (repeatBind != null && longBind == null) {
                        val act = runCatching { ControllerAction.valueOf(repeatBind.actionName) }.getOrNull()
                        return act?.let { DispatchedControllerEvent(it, activeContext, isLongPress = false, isRepeat = true) }
                    }
                    null
                }
            }
            KeyEvent.ACTION_UP -> {
                val wasLong = longPressTriggered.remove(keyCode)
                val downAt = downTimestamps.remove(keyCode) ?: eventTimeMs
                if (wasLong) return null
                if (eventTimeMs - downAt >= longPressThresholdMs) {
                    val longBind = globalLong ?: contextBindings.firstOrNull { it.triggerOnLongPress }
                    val ctx = if (globalLong != null) ControllerContext.GLOBAL_LONG_PRESS else activeContext
                    val act = longBind?.let { runCatching { ControllerAction.valueOf(it.actionName) }.getOrNull() }
                    return act?.let { DispatchedControllerEvent(it, ctx, isLongPress = true, isRepeat = false) }
                }
                val shortBind = contextBindings.firstOrNull { !it.triggerOnLongPress }
                val act = shortBind?.let { runCatching { ControllerAction.valueOf(it.actionName) }.getOrNull() }
                act?.let { DispatchedControllerEvent(it, activeContext, isLongPress = false, isRepeat = false) }
            }
            else -> null
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun defaultBindings(): List<ControllerKeyBinding> = listOf(
            ControllerKeyBinding(ControllerContext.GLOBAL_LONG_PRESS.name, KeyEvent.KEYCODE_VOLUME_DOWN, ControllerAction.RAIN_LOCK_TOGGLE.name, triggerOnLongPress = true, allowKeyRepeat = false),
            ControllerKeyBinding(ControllerContext.MAP_VIEW.name, KeyEvent.KEYCODE_DPAD_UP, ControllerAction.ZOOM_IN.name, triggerOnLongPress = false, allowKeyRepeat = true),
            ControllerKeyBinding(ControllerContext.MAP_VIEW.name, KeyEvent.KEYCODE_DPAD_DOWN, ControllerAction.ZOOM_OUT.name, triggerOnLongPress = false, allowKeyRepeat = true),
            ControllerKeyBinding(ControllerContext.MAP_VIEW.name, KeyEvent.KEYCODE_DPAD_LEFT, ControllerAction.PAN_LEFT.name, triggerOnLongPress = false, allowKeyRepeat = true),
            ControllerKeyBinding(ControllerContext.MAP_VIEW.name, KeyEvent.KEYCODE_DPAD_RIGHT, ControllerAction.PAN_RIGHT.name, triggerOnLongPress = false, allowKeyRepeat = true),
            ControllerKeyBinding(ControllerContext.MAP_VIEW.name, KeyEvent.KEYCODE_ENTER, ControllerAction.RECENTER.name, triggerOnLongPress = false, allowKeyRepeat = false),
            ControllerKeyBinding(ControllerContext.ROADBOOK.name, KeyEvent.KEYCODE_DPAD_DOWN, ControllerAction.ROADBOOK_NEXT.name, triggerOnLongPress = false, allowKeyRepeat = true),
            ControllerKeyBinding(ControllerContext.ROADBOOK.name, KeyEvent.KEYCODE_DPAD_UP, ControllerAction.ROADBOOK_PREV.name, triggerOnLongPress = false, allowKeyRepeat = true),
            ControllerKeyBinding(ControllerContext.ROADBOOK.name, KeyEvent.KEYCODE_ENTER, ControllerAction.TRIP1_RESET.name, triggerOnLongPress = true, allowKeyRepeat = false),
            ControllerKeyBinding(ControllerContext.MENUS_DIALOGS.name, KeyEvent.KEYCODE_DPAD_DOWN, ControllerAction.MENU_NEXT.name, triggerOnLongPress = false, allowKeyRepeat = true),
            ControllerKeyBinding(ControllerContext.MENUS_DIALOGS.name, KeyEvent.KEYCODE_DPAD_UP, ControllerAction.MENU_PREV.name, triggerOnLongPress = false, allowKeyRepeat = true),
            ControllerKeyBinding(ControllerContext.MENUS_DIALOGS.name, KeyEvent.KEYCODE_ENTER, ControllerAction.MENU_CONFIRM.name, triggerOnLongPress = false, allowKeyRepeat = false)
        )

        fun loadFromPrefs(context: Context): List<ControllerKeyBinding> {
            val prefs = context.getSharedPreferences("motogeek_controller_map", Context.MODE_PRIVATE)
            val raw = prefs.getString("bindingsJson", null) ?: return defaultBindings()
            return try {
                json.decodeFromString<List<ControllerKeyBinding>>(raw).ifEmpty { defaultBindings() }
            } catch (_: Exception) {
                defaultBindings()
            }
        }

        fun saveToPrefs(context: Context, list: List<ControllerKeyBinding>) {
            val prefs = context.getSharedPreferences("motogeek_controller_map", Context.MODE_PRIVATE)
            prefs.edit().putString("bindingsJson", json.encodeToString(list)).apply()
        }
    }
}
