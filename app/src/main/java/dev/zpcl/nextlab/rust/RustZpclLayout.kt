// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import dev.zpcl.nextlab.controls.*
import org.json.JSONArray
import org.json.JSONObject

/** Rust 版使用启动器控件时的按键检查与原生控件备份范围。 */
internal object RustZpclLayout {
    const val HUB = "show_control_hub"
    const val USE = "next_use_zpcl"
    fun hasBinding(layout: ControlLayout) = layout.buttons.any {
        it.group !in layout.hiddenGroups && (it.action != ActionType.KEY || RustGameInput.keyName(it.scancode) != null) &&
            (layout.inScene(it, Visibility.IN_GAME) || layout.inScene(it, Visibility.IN_MENU))
    }

    // 按键由启动器的 GameTouchControls 绘制，Rust 继续负责空白处的原生触摸。
    fun useOverlay(settings: JSONObject) {
        // GoyControl 在空列表时会自动恢复 PRI、SEC、INV 等默认键。
        settings.put("input_selection", "touch").put("control_style", "mcpe")
            .put("mode", "crosshair").put("split_controls", false)
            .put("preset_id", "default").put("active_profile", "default")
            .put("custom_buttons", JSONArray()).put("dynamic_joystick", false)
            .put("keyboard_button", false)
            .put("virtual_mouse_enabled", false)
            .put("button_visibility", JSONArray(List(14) { 2 }))
    }

    val fields = listOf("keyboard_button", "virtual_mouse_enabled", "control_style", "input_selection", "custom_buttons", "button_visibility",
        "layouts", "dynamic_joystick", "preset_id", "active_profile", "mode", "split_controls")
}
