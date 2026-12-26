// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.view.KeyEvent
import dev.zpcl.nextlab.controls.Keys

/** 在 Android 焦点导航前转发按键。SDL 使用 USB 用法码，GLFW 还保留设备扫描码。 */
internal class HardwareKeyboard {
    private val held = mutableMapOf<Int, Int>()

    fun dispatch(event: KeyEvent, input: GameInput): Boolean {
        val down = when (event.action) {
            KeyEvent.ACTION_DOWN -> true
            KeyEvent.ACTION_UP -> false
            else -> return false
        }
        val scan = scanCodes[PojavGraphicsInput.glfwKey(event.keyCode)] ?: return false
        if (down) held[scan] = event.scanCode else held.remove(scan)
        val mods = modifiers(event.metaState)
        input.hardwareKey(scan, keycode(scan), mods, down, down && event.repeatCount > 0, event.scanCode)
        if (down && !event.isCanceled && mods and 0xfc0 == 0 &&
            (input !== SdlGameInput || input.textInputActive() == 1)) {
            val ch = event.unicodeChar
            if (PojavGraphicsInput.printableBmp(ch)) input.text(ch.toChar().toString())
        }
        return true
    }

    fun release(input: GameInput) {
        held.forEach { (scan, raw) -> input.hardwareKey(scan, keycode(scan), 0, false, false, raw) }
        held.clear()
    }

    companion object {
        private val scanCodes = buildMap {
            for (scan in 4..231) {
                val glfw = GlfwGameInput.glfwKey(scan)
                if (glfw >= 0 && glfw !in this) put(glfw,scan)
            }
        }

        private fun keycode(scan: Int) = Keys.byScancode(scan)?.keycode ?: (0x40000000 or scan)

        private fun modifiers(meta: Int): Int {
            var mods = 0
            fun pair(any: Int, left: Int, right: Int, bit: Int) {
                if (meta and left != 0 || (meta and any != 0 && meta and right == 0)) mods = mods or bit
                if (meta and right != 0) mods = mods or (bit shl 1)
            }
            pair(KeyEvent.META_SHIFT_ON, KeyEvent.META_SHIFT_LEFT_ON, KeyEvent.META_SHIFT_RIGHT_ON, 1)
            pair(KeyEvent.META_CTRL_ON, KeyEvent.META_CTRL_LEFT_ON, KeyEvent.META_CTRL_RIGHT_ON, 64)
            pair(KeyEvent.META_ALT_ON, KeyEvent.META_ALT_LEFT_ON, KeyEvent.META_ALT_RIGHT_ON, 256)
            pair(KeyEvent.META_META_ON, KeyEvent.META_META_LEFT_ON, KeyEvent.META_META_RIGHT_ON, 1024)
            if (meta and KeyEvent.META_NUM_LOCK_ON != 0) mods = mods or 0x1000
            if (meta and KeyEvent.META_CAPS_LOCK_ON != 0) mods = mods or 0x2000
            return mods
        }
    }
}
