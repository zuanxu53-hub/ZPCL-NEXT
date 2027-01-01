// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import org.json.JSONObject

/** Launcher-side controls. Never write these fields into Sunrise's touch profile. */
internal data class RustLiveSettings(
    val keepAwake: Boolean = false,
    val lockRotation: Boolean = false,
    val size: Float = 1f,
    val swap: Boolean = false,
    val gainX: Float = 1f,
    val gainY: Float = 1f
) {
    fun scan(code: Int) = if (!swap) code else when (code) {
        44 -> 225
        225 -> 44
        else -> code
    }

    companion object {
        val keys = setOf("next_awake", "next_rotation_lock", "next_size", "next_swap",
            "next_gain", "next_horizontal", "next_vertical", "next_invert")
        fun from(data: JSONObject, changes: Map<String, Any> = emptyMap()): RustLiveSettings {
            fun value(key: String) = changes[key] ?: data.opt(key)
            fun gain(key: String) = (value(key) as? Number)?.toFloat()?.coerceIn(0.1f, 3f) ?: 1f
            val base = gain("next_gain")
            return RustLiveSettings(value("next_awake") == true, value("next_rotation_lock") == true,
                gain("next_size").coerceIn(0.5f, 2f), value("next_swap") == true,
                base * gain("next_horizontal"),
                base * gain("next_vertical") * if (value("next_invert") == true) -1f else 1f)
        }
    }
}
