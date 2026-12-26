/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「设置 → 手柄设置」的跨进程 JSON 配置与默认映射表（参照 ZPCL GamepadMap / GamepadMappingList / GamepadRemapper）。
 *
 * 存成 filesDir/gamepad_setup.json 而不是 SharedPreferences：游戏页在 `:game` 进程，
 * 每次进游戏或恢复前台直接重读文件即可同步最新设置。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.zpcl.nextlab.controls.Keys
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal enum class GamepadInputMode(val label: String, val summary: String) {
    MAPPED(
        label = "映射（虚拟按键）",
        summary = "手柄按键与摇杆作为虚拟键盘和鼠标使用",
    ),
    SDL_DIRECT(
        label = "SDL 直通",
        summary = "手柄输入经 SDL/GLFW gamepad API 原样交给游戏，不经过按键映射",
    ),
}

internal enum class JoystickMode(val label: String, val summary: String) {
    LEFT_MOVEMENT(
        label = "左手向",
        summary = "左摇杆控制角色移动，右摇杆控制视角",
    ),
    RIGHT_MOVEMENT(
        label = "右手向",
        summary = "右摇杆控制角色移动，左摇杆控制视角",
    ),
}

internal enum class DpadDirection {
    UP, DOWN, LEFT, RIGHT
}

/** 手柄绑定目标事件编码（键鼠 + 单次滚轮）。 */
internal object GamepadActionCodes {
    const val MOUSE_LEFT = "MOUSE_LEFT"
    const val MOUSE_RIGHT = "MOUSE_RIGHT"
    const val MOUSE_MIDDLE = "MOUSE_MIDDLE"
    const val MOUSE_SCROLL_UP = "MOUSE_SCROLL_UP"
    const val MOUSE_SCROLL_DOWN = "MOUSE_SCROLL_DOWN"

    fun keyCode(scancode: Int): String = "KEY_$scancode"

    fun scancodeOf(code: String): Int? =
        if (code.startsWith("KEY_")) code.removePrefix("KEY_").toIntOrNull() else null

    val mouseActions: List<Pair<String, String>> = listOf(
        MOUSE_LEFT to "鼠标左键",
        MOUSE_RIGHT to "鼠标右键",
        MOUSE_MIDDLE to "鼠标中键",
        MOUSE_SCROLL_UP to "单次鼠标滚轮上",
        MOUSE_SCROLL_DOWN to "单次鼠标滚轮下",
    )

    fun displayName(code: String): String = when (code) {
        MOUSE_LEFT -> "鼠标左键"
        MOUSE_RIGHT -> "鼠标右键"
        MOUSE_MIDDLE -> "鼠标中键"
        MOUSE_SCROLL_UP -> "单次鼠标滚轮上"
        MOUSE_SCROLL_DOWN -> "单次鼠标滚轮下"
        else -> {
            val scan = scancodeOf(code)
            if (scan != null) {
                when (scan) {
                    44 -> "Space"
                    225 -> "Left Shift"
                    229 -> "Right Shift"
                    224 -> "Left Ctrl"
                    228 -> "Right Ctrl"
                    226 -> "Left Alt"
                    230 -> "Right Alt"
                    else -> Keys.byScancode(scan)?.name ?: code
                }
            } else code
        }
    }
}

/** 16 个标准手柄按键及其默认游戏内 / 菜单内绑定（对齐 ZPCL GamepadMap）。 */
internal enum class GamepadButton(
    val id: String,
    val displayName: String,
    val code: Int,
    val isAxisTrigger: Boolean = false,
    val dpadDirection: DpadDirection? = null,
    val defaultInGame: List<String> = emptyList(),
    val defaultInMenu: List<String> = emptyList(),
) {
    BUTTON_A(
        id = "BUTTON_A",
        displayName = "A 键",
        code = KeyEvent.KEYCODE_BUTTON_A,
        defaultInGame = listOf(GamepadActionCodes.keyCode(44)), // Space
        defaultInMenu = listOf(GamepadActionCodes.MOUSE_LEFT),
    ),
    BUTTON_B(
        id = "BUTTON_B",
        displayName = "B 键",
        code = KeyEvent.KEYCODE_BUTTON_B,
        defaultInGame = listOf(GamepadActionCodes.keyCode(225)), // Left Shift
        defaultInMenu = listOf(GamepadActionCodes.keyCode(41)), // Esc
    ),
    BUTTON_X(
        id = "BUTTON_X",
        displayName = "X 键",
        code = KeyEvent.KEYCODE_BUTTON_X,
        defaultInGame = listOf(GamepadActionCodes.keyCode(58)), // F1
    ),
    BUTTON_Y(
        id = "BUTTON_Y",
        displayName = "Y 键",
        code = KeyEvent.KEYCODE_BUTTON_Y,
        defaultInGame = listOf(GamepadActionCodes.keyCode(8)), // E
    ),
    BUTTON_START(
        id = "BUTTON_START",
        displayName = "Start（菜单）键",
        code = KeyEvent.KEYCODE_BUTTON_START,
        defaultInGame = listOf(GamepadActionCodes.keyCode(41)), // Esc
        defaultInMenu = listOf(GamepadActionCodes.keyCode(41)), // Esc
    ),
    BUTTON_SELECT(
        id = "BUTTON_SELECT",
        displayName = "Select（视图）键",
        code = KeyEvent.KEYCODE_BUTTON_SELECT,
        defaultInGame = listOf(GamepadActionCodes.MOUSE_MIDDLE),
        defaultInMenu = listOf(GamepadActionCodes.keyCode(43)), // Tab
    ),
    BUTTON_LB(
        id = "BUTTON_LB",
        displayName = "LB 左肩键",
        code = KeyEvent.KEYCODE_BUTTON_L1,
        defaultInGame = listOf(GamepadActionCodes.MOUSE_SCROLL_UP),
    ),
    BUTTON_RB(
        id = "BUTTON_RB",
        displayName = "RB 右肩键",
        code = KeyEvent.KEYCODE_BUTTON_R1,
        defaultInGame = listOf(GamepadActionCodes.MOUSE_SCROLL_DOWN),
    ),
    BUTTON_LT(
        id = "BUTTON_LT",
        displayName = "LT 左扳机",
        code = MotionEvent.AXIS_LTRIGGER,
        isAxisTrigger = true,
        defaultInGame = listOf(GamepadActionCodes.MOUSE_RIGHT),
    ),
    BUTTON_RT(
        id = "BUTTON_RT",
        displayName = "RT 右扳机",
        code = MotionEvent.AXIS_RTRIGGER,
        isAxisTrigger = true,
        defaultInGame = listOf(GamepadActionCodes.MOUSE_LEFT),
    ),
    DPAD_UP(
        id = "DPAD_UP",
        displayName = "方向键 上",
        code = -1,
        dpadDirection = DpadDirection.UP,
        defaultInGame = listOf(GamepadActionCodes.keyCode(62)), // F5
    ),
    DPAD_LEFT(
        id = "DPAD_LEFT",
        displayName = "方向键 左",
        code = -1,
        dpadDirection = DpadDirection.LEFT,
        defaultInGame = listOf(GamepadActionCodes.keyCode(9)), // F
    ),
    DPAD_DOWN(
        id = "DPAD_DOWN",
        displayName = "方向键 下",
        code = -1,
        dpadDirection = DpadDirection.DOWN,
        defaultInGame = listOf(GamepadActionCodes.keyCode(20)), // Q
    ),
    DPAD_RIGHT(
        id = "DPAD_RIGHT",
        displayName = "方向键 右",
        code = -1,
        dpadDirection = DpadDirection.RIGHT,
        defaultInGame = listOf(GamepadActionCodes.keyCode(23)), // T
    ),
    STICK_LEFT_CLICK(
        id = "STICK_LEFT_CLICK",
        displayName = "左摇杆 按下",
        code = KeyEvent.KEYCODE_BUTTON_THUMBL,
        defaultInGame = listOf(GamepadActionCodes.keyCode(224)), // Left Ctrl
    ),
    STICK_RIGHT_CLICK(
        id = "STICK_RIGHT_CLICK",
        displayName = "右摇杆 按下",
        code = KeyEvent.KEYCODE_BUTTON_THUMBR,
    );

    companion object {
        fun byKeyCode(keyCode: Int): GamepadButton? =
            entries.firstOrNull { !it.isAxisTrigger && it.dpadDirection == null && it.code == keyCode }

        fun byTriggerAxis(axis: Int): GamepadButton? =
            entries.firstOrNull { it.isAxisTrigger && it.code == axis }

        fun byDpad(direction: DpadDirection): GamepadButton? =
            entries.firstOrNull { it.dpadDirection == direction }
    }
}

internal data class GamepadKeyBinding(
    val inGame: List<String> = emptyList(),
    val inMenu: List<String> = emptyList(),
)

internal data class GamepadProfile(
    val name: String,
    val bindings: Map<String, GamepadKeyBinding> = defaultBindings(),
) {
    fun targets(button: GamepadButton, inGame: Boolean): List<String> {
        val b = bindings[button.id] ?: return if (inGame) button.defaultInGame else button.defaultInMenu
        return if (inGame) b.inGame else b.inMenu
    }

    companion object {
        fun defaultBindings(): Map<String, GamepadKeyBinding> =
            GamepadButton.entries.associate { btn ->
                btn.id to GamepadKeyBinding(btn.defaultInGame, btn.defaultInMenu)
            }
    }
}

internal data class GamepadDeviceRemap(
    val motionMapping: Map<Int, Int> = emptyMap(),
    val keyMapping: Map<Int, Int> = emptyMap(),
    val version: Int = REMAPPER_VERSION,
) {
    companion object {
        const val REMAPPER_VERSION = 2
    }
}

internal data class GamepadSetup(
    val enabled: Boolean = true,
    val inputMode: GamepadInputMode = GamepadInputMode.MAPPED,
    val joystickMode: JoystickMode = JoystickMode.LEFT_MOVEMENT,
    val deadZoneScale: Int = 100,
    val cursorSensitivity: Int = 100,
    val cameraSensitivity: Int = 100,
    val activeProfile: String = DEFAULT_PROFILE_NAME,
    val profiles: List<GamepadProfile> = listOf(GamepadProfile(DEFAULT_PROFILE_NAME)),
    val deviceRemaps: Map<String, GamepadDeviceRemap> = emptyMap(),
) {
    val remapEnabled: Boolean
        get() = enabled && inputMode == GamepadInputMode.MAPPED

    fun profileNames(): List<String> = profiles.map { it.name }

    fun currentProfile(): GamepadProfile? =
        profiles.firstOrNull { it.name == activeProfile } ?: profiles.firstOrNull()

    fun targetsFor(button: GamepadButton, inGame: Boolean): List<String> =
        currentProfile()?.targets(button, inGame) ?: emptyList()

    fun withBinding(button: GamepadButton, inGame: Boolean, codes: List<String>): GamepadSetup {
        val target = currentProfile() ?: return this
        val dedup = codes.distinct()
        val updated = profiles.map { p ->
            if (p.name != target.name) p else {
                val old = p.bindings[button.id] ?: GamepadKeyBinding(button.defaultInGame, button.defaultInMenu)
                val next = if (inGame) old.copy(inGame = dedup) else old.copy(inMenu = dedup)
                p.copy(bindings = p.bindings + (button.id to next))
            }
        }
        return copy(profiles = updated)
    }

    fun resetBinding(button: GamepadButton, inGame: Boolean): GamepadSetup =
        withBinding(button, inGame, if (inGame) button.defaultInGame else button.defaultInMenu)

    fun createProfile(rawName: String): GamepadSetup? {
        val name = rawName.trim().take(MAX_PROFILE_NAME_LENGTH)
        if (name.isEmpty() || profiles.any { it.name == name }) return null
        return copy(
            activeProfile = name,
            profiles = profiles + GamepadProfile(name),
        )
    }

    fun deleteProfile(name: String): GamepadSetup {
        val remaining = profiles.filterNot { it.name == name }
        val nextActive = when {
            remaining.any { it.name == activeProfile } -> activeProfile
            remaining.isNotEmpty() -> remaining.first().name
            else -> ""
        }
        return copy(activeProfile = nextActive, profiles = remaining)
    }

    fun clearDeviceRemaps(): GamepadSetup = copy(deviceRemaps = emptyMap())

    fun toJson(): String = JSONObject().apply {
        put("v", VERSION)
        put("enabled", enabled)
        put("inputMode", inputMode.name)
        put("joystickMode", joystickMode.name)
        put("deadZoneScale", deadZoneScale.coerceIn(MIN_DEADZONE, MAX_DEADZONE))
        put("cursorSensitivity", cursorSensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY))
        put("cameraSensitivity", cameraSensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY))
        put("activeProfile", activeProfile)
        put("profiles", JSONArray().apply {
            for (p in profiles) {
                put(JSONObject().apply {
                    put("name", p.name)
                    put("bindings", JSONObject().apply {
                        for ((btnId, b) in p.bindings) {
                            put(btnId, JSONObject().apply {
                                put("inGame", JSONArray(b.inGame))
                                put("inMenu", JSONArray(b.inMenu))
                            })
                        }
                    })
                })
            }
        })
        put("deviceRemaps", JSONObject().apply {
            for ((desc, r) in deviceRemaps) {
                put(desc, JSONObject().apply {
                    put("version", r.version)
                    put("motion", JSONObject().apply { r.motionMapping.forEach { (k, v) -> put(k.toString(), v) } })
                    put("key", JSONObject().apply { r.keyMapping.forEach { (k, v) -> put(k.toString(), v) } })
                })
            }
        })
    }.toString()

    companion object {
        private const val VERSION = 1
        const val DEFAULT_PROFILE_NAME = "default"
        const val MAX_PROFILE_NAME_LENGTH = 32
        const val MIN_DEADZONE = 50
        const val MAX_DEADZONE = 200
        const val MIN_SENSITIVITY = 25
        const val MAX_SENSITIVITY = 300

        var current by mutableStateOf(GamepadSetup())
            private set
        @Volatile private var loaded = false

        fun file(ctx: Context) = File(ctx.filesDir, "gamepad_setup.json")

        fun ensureLoaded(ctx: Context): GamepadSetup = if (loaded) current else read(ctx)

        fun fromJson(raw: String): GamepadSetup {
            val d = GamepadSetup()
            val o = runCatching { JSONObject(raw) }.getOrNull() ?: return d
            val profilesArr = o.optJSONArray("profiles")
            val parsedProfiles = if (profilesArr != null) {
                buildList {
                    for (i in 0 until profilesArr.length()) {
                        val po = profilesArr.optJSONObject(i) ?: continue
                        val name = po.optString("name").trim().take(MAX_PROFILE_NAME_LENGTH)
                        if (name.isEmpty() || any { it.name == name }) continue
                        val bo = po.optJSONObject("bindings")
                        val map = GamepadProfile.defaultBindings().toMutableMap()
                        if (bo != null) {
                            for (btn in GamepadButton.entries) {
                                val item = bo.optJSONObject(btn.id) ?: continue
                                map[btn.id] = GamepadKeyBinding(
                                    inGame = item.optJSONArray("inGame").toStringList(),
                                    inMenu = item.optJSONArray("inMenu").toStringList(),
                                )
                            }
                        }
                        add(GamepadProfile(name, map))
                    }
                }
            } else {
                d.profiles
            }
            val active = o.optString("activeProfile", d.activeProfile).let { name ->
                when {
                    parsedProfiles.any { it.name == name } -> name
                    parsedProfiles.isNotEmpty() -> parsedProfiles.first().name
                    else -> ""
                }
            }
            val remapsObj = o.optJSONObject("deviceRemaps")
            val remaps = buildMap {
                if (remapsObj != null) {
                    val keys = remapsObj.keys()
                    while (keys.hasNext()) {
                        val desc = keys.next()
                        val ro = remapsObj.optJSONObject(desc) ?: continue
                        val ver = ro.optInt("version", 0)
                        if (ver < GamepadDeviceRemap.REMAPPER_VERSION) continue
                        put(
                            desc,
                            GamepadDeviceRemap(
                                motionMapping = ro.optJSONObject("motion").toIntMap(),
                                keyMapping = ro.optJSONObject("key").toIntMap(),
                                version = ver,
                            ),
                        )
                    }
                }
            }
            return GamepadSetup(
                enabled = o.optBoolean("enabled", d.enabled),
                inputMode = runCatching { GamepadInputMode.valueOf(o.optString("inputMode")) }.getOrDefault(d.inputMode),
                joystickMode = runCatching { JoystickMode.valueOf(o.optString("joystickMode")) }.getOrDefault(d.joystickMode),
                deadZoneScale = o.optInt("deadZoneScale", d.deadZoneScale).coerceIn(MIN_DEADZONE, MAX_DEADZONE),
                cursorSensitivity = o.optInt("cursorSensitivity", d.cursorSensitivity).coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY),
                cameraSensitivity = o.optInt("cameraSensitivity", d.cameraSensitivity).coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY),
                activeProfile = active,
                profiles = parsedProfiles,
                deviceRemaps = remaps,
            )
        }

        fun read(ctx: Context): GamepadSetup {
            val f = file(ctx)
            val parsed = if (f.isFile) runCatching { fromJson(f.readText()) }.getOrDefault(GamepadSetup()) else GamepadSetup()
            current = parsed
            loaded = true
            return parsed
        }

        fun write(ctx: Context, s: GamepadSetup) {
            val normalized = s.copy(
                deadZoneScale = s.deadZoneScale.coerceIn(MIN_DEADZONE, MAX_DEADZONE),
                cursorSensitivity = s.cursorSensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY),
                cameraSensitivity = s.cameraSensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY),
            )
            current = normalized
            loaded = true
            val f = file(ctx)
            val tmp = File(f.parentFile, f.name + ".tmp")
            runCatching {
                tmp.writeText(normalized.toJson())
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            }
        }

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            return buildList(length()) {
                for (i in 0 until length()) {
                    val v = optString(i)
                    if (v.isNotEmpty()) add(v)
                }
            }
        }

        private fun JSONObject?.toIntMap(): Map<Int, Int> {
            if (this == null) return emptyMap()
            return buildMap {
                val keys = keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val ki = k.toIntOrNull() ?: continue
                    put(ki, optInt(k))
                }
            }
        }
    }
}
