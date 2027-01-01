/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「设置 → 控制设置」的数据：实体鼠标、虚拟鼠标、手势、陀螺仪。
 *
 * 存成 JSON 文件而不是 SharedPreferences：游戏页在 `:game` 进程，
 * SharedPreferences 的进程内缓存不会感知主进程的修改，文件每次启动游戏都重读。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.view.KeyEvent
import org.json.JSONObject
import java.io.File

internal enum class MouseControlMode(val label: String) { SLIDE("滑动控制"), CLICK("点击控制") }

/** 手势触发的鼠标键；button 为 SDL 键号（1 左、3 右）。 */
internal enum class GestureAction(val label: String, val button: Int) { RIGHT("右键操作", 3), LEFT("左键操作", 1) }

/**
 * 虚拟鼠标指针的九种形状。游戏悬停按钮、输入框、拖动条时会切换（SDL_SystemCursor，见 sdl_bridge.c）。
 * hx / hy 是热点在 24×24 图标里的位置；自定义图片按同样的比例取热点。
 */
internal enum class CursorKind(val key: String, val label: String, val desc: String, val icon: Int, val hx: Float, val hy: Float) {
    ARROW("default", "默认", "平时显示的箭头", R.drawable.pcl_pointer_arrow, 2f, 1f),
    HAND("hand", "手形", "悬停在按钮、链接上", R.drawable.pcl_pointer_hand, 9.5f, 1.5f),
    TEXT("text", "输入", "悬停在输入框上", R.drawable.pcl_pointer_text, 12f, 12f),
    CROSSHAIR("crosshair", "十字", "需要精确选取时", R.drawable.pcl_pointer_crosshair, 12f, 12f),
    RESIZE_NS("resize_ns", "上下调整", "拖动可上下调整的位置", R.drawable.pcl_pointer_resize_ns, 12f, 12f),
    RESIZE_EW("resize_ew", "左右调整", "拖动滑块、左右调整", R.drawable.pcl_pointer_resize_ew, 12f, 12f),
    MOVE("move", "移动", "可自由拖动、斜向调整", R.drawable.pcl_pointer_move, 12f, 12f),
    NOT_ALLOWED("not_allowed", "禁止", "当前操作不可用", R.drawable.pcl_pointer_not_allowed, 12f, 12f),
    WAIT("wait", "等待", "游戏正在忙", R.drawable.pcl_pointer_wait, 12f, 12f);

    fun file(ctx: Context) = File(File(ctx.filesDir, "personalize"), "cursor_$key")

    companion object {
        /** SDL_SystemCursor（SDL 3.x 枚举顺序）→ 指针形状。 */
        fun ofSdl(id: Int): CursorKind = when (id) {
            1 -> TEXT
            2, 4 -> WAIT
            3 -> CROSSHAIR
            7, 15, 19 -> RESIZE_EW
            8, 13, 17 -> RESIZE_NS
            5, 6, 9, 12, 14, 16, 18 -> MOVE
            10 -> NOT_ALLOWED
            11 -> HAND
            else -> ARROW
        }
    }
}

internal data class ControlSetup(
    // 实体鼠标
    val physicalMouse: Boolean = true,
    /** 呼出输入法的实体按键（Android keyCode），0 = 未绑定。 */
    val imeKey: Int = 0,
    // 虚拟鼠标指针
    val mouseSize: Int = 24,
    // 虚拟鼠标
    val hideMouse: Boolean = false,
    val trackpadClick: Boolean = true,
    /** 默认点击控制：点哪里就点哪里（与之前的触屏行为一致）；滑动控制要在设置里手动选。 */
    val mouseMode: MouseControlMode = MouseControlMode.CLICK,
    val cursorSensitivity: Int = 100,
    val captureSensitivity: Int = 100,
    val mouseLongPressDelay: Int = 300,
    // 手势：默认开（单击 = 右键放置、长按 = 按住左键挖掘），与 ZL 打开手势控制后的手感一致
    val hotbar: HotbarSettings = HotbarSettings(),
    val gesture: Boolean = true,
    val gestureTap: GestureAction = GestureAction.RIGHT,
    val gestureLongPress: GestureAction = GestureAction.LEFT,
    val gestureLongPressDelay: Int = 300,
    // 陀螺仪
    val gyro: Boolean = false,
    val gyroSensitivity: Int = 100,
    /** 采样间隔（毫秒）。 */
    val gyroSampleRate: Int = 5,
    val gyroSmoothing: Boolean = true,
    val gyroSmoothingWindow: Int = 4,
    val gyroInvertX: Boolean = false,
    val gyroInvertY: Boolean = false,
) {
    fun toJson(): String = JSONObject().apply {
        put("v", VERSION); put("physicalMouse", physicalMouse); put("imeKey", imeKey); put("mouseSize", mouseSize)
        put("hideMouse", hideMouse); put("trackpadClick", trackpadClick); put("mouseMode", mouseMode.name)
        put("cursorSensitivity", cursorSensitivity); put("captureSensitivity", captureSensitivity)
        put("mouseLongPressDelay", mouseLongPressDelay)
        put("hotbar", hotbar.json())
        put("gesture", gesture); put("gestureTap", gestureTap.name); put("gestureLongPress", gestureLongPress.name)
        put("gestureLongPressDelay", gestureLongPressDelay)
        put("gyro", gyro); put("gyroSensitivity", gyroSensitivity); put("gyroSampleRate", gyroSampleRate)
        put("gyroSmoothing", gyroSmoothing); put("gyroSmoothingWindow", gyroSmoothingWindow)
        put("gyroInvertX", gyroInvertX); put("gyroInvertY", gyroInvertY)
    }.toString()

    companion object {
        /** 2：控制模式默认值从「滑动」改成「点击」，旧文件里的模式作废。
         *  3：手势控制默认改为开启，旧文件里的「关」是旧默认值，不算用户选择。 */
        private const val VERSION = 4
        fun file(ctx: Context) = File(ctx.filesDir, "control_setup.json")

        fun read(ctx: Context): ControlSetup {
            val d = ControlSetup()
            val o = runCatching { JSONObject(file(ctx).readText()) }.getOrNull() ?: return d
            fun i(k: String, def: Int, r: IntRange) = o.optInt(k, def).coerceIn(r)
            return ControlSetup(
                physicalMouse = o.optBoolean("physicalMouse", d.physicalMouse),
                imeKey = o.optInt("imeKey", 0).coerceAtLeast(0),
                mouseSize = i("mouseSize", d.mouseSize, 5..50),
                hideMouse = o.optBoolean("hideMouse", d.hideMouse),
                trackpadClick = o.optBoolean("trackpadClick", d.trackpadClick),
                mouseMode = if (o.optInt("v", 1) < 2) d.mouseMode
                    else runCatching { MouseControlMode.valueOf(o.optString("mouseMode")) }.getOrDefault(d.mouseMode),
                cursorSensitivity = i("cursorSensitivity", 100, 25..300),
                captureSensitivity = i("captureSensitivity", 100, 25..300),
                mouseLongPressDelay = i("mouseLongPressDelay", 300, 100..1000),
                hotbar = HotbarSettings.read(o.optJSONObject("hotbar")),
                gesture = if (o.optInt("v", 1) < 3) d.gesture else o.optBoolean("gesture", d.gesture),
                gestureTap = runCatching { GestureAction.valueOf(o.optString("gestureTap")) }.getOrDefault(d.gestureTap),
                gestureLongPress = runCatching { GestureAction.valueOf(o.optString("gestureLongPress")) }.getOrDefault(d.gestureLongPress),
                gestureLongPressDelay = i("gestureLongPressDelay", 300, 100..1000),
                gyro = o.optBoolean("gyro", d.gyro),
                gyroSensitivity = i("gyroSensitivity", 100, 25..300),
                // Migrate only the old default pair, preserving custom intervals.
                gyroSampleRate = if (o.optInt("v", 1) < 4 && o.optInt("gyroSampleRate") == 16 &&
                    o.optInt("gyroSmoothingWindow", 4) == 4 && o.optBoolean("gyroSmoothing", true))
                    d.gyroSampleRate else i("gyroSampleRate", d.gyroSampleRate, 5..50),
                gyroSmoothing = o.optBoolean("gyroSmoothing", d.gyroSmoothing),
                gyroSmoothingWindow = i("gyroSmoothingWindow", 4, 2..10),
                gyroInvertX = o.optBoolean("gyroInvertX", false),
                gyroInvertY = o.optBoolean("gyroInvertY", false),
            )
        }

        fun write(ctx: Context, s: ControlSetup) {
            val f = file(ctx)
            val tmp = File(f.parentFile, f.name + ".tmp")
            runCatching { tmp.writeText(s.toJson()); if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) } }
        }

        fun keyName(code: Int): String =
            KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").replace('_', ' ')
    }
}
