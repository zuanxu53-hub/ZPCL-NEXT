/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 屏幕控件 / 输入法 → 游戏的输入后端。照 ZL：所有版本共用同一套控件与手势，只是最后发给谁不同。
 *  - 26.3 起（LWJGL 3.4 + SDL3）：[SdlGameInput]，直接塞进游戏的 SDL 队列。
 *  - 老版本（Pojav GLFW）：[GlfwGameInput]，走 PojavGraphics 的 GLFW 事件队列；
 *    抓鼠时发相对位移（ZL 的 sendCursorDelta），由原生侧叠加到游戏当前光标。
 *
 * 键码统一用 SDL scancode（控件布局里存的就是它），GLFW 后端负责换算。
 */
package dev.zpcl.nextlab

internal interface GameInput {
    /** 游戏窗口像素尺寸；拿不到返回 false。 */
    fun gameSize(out: IntArray): Boolean
    /** x/y 是窗口像素绝对坐标；dx/dy 是视角用的相对位移。 */
    fun mouseMove(x: Float, y: Float, dx: Float, dy: Float)
    /** button 用 SDL 编号：1 左、2 中、3 右。 */
    fun mouseButton(button: Int, down: Boolean, x: Float, y: Float, glfwMods: Int = 0)
    fun wheel(x: Float, y: Float)
    /** scancode / keycode / mods 均为 SDL 数值。 */
    fun key(scancode: Int, keycode: Int, mods: Int, down: Boolean)
    fun hardwareKey(scan: Int, code: Int, mods: Int, down: Boolean, repeat: Boolean, raw: Int)
    fun text(s: String)
    /** 1 游戏中（鼠标被抓获）、0 菜单、-1 未知。 */
    fun grabbed(): Int
    /** 游戏把指针挪到了某处（进出菜单时居中）；有新位置才返回 true。 */
    fun takeWarp(out: FloatArray): Boolean
    /** 游戏要求的指针形状（SDL_SystemCursor 编号，0 = 箭头）。 */
    fun cursorShape(): Int
    /** 1 游戏的输入框在等文字、0 没有、-1 不知道（不自动弹输入法）。 */
    fun textInputActive(): Int
}

internal object SdlGameInput : GameInput {
    override fun gameSize(out: IntArray) = runCatching { PojavInput.nativeGameSize(out) }.getOrDefault(false)
    override fun mouseMove(x: Float, y: Float, dx: Float, dy: Float) { PojavInput.nativeMouseMove(x, y, dx, dy) }
    override fun mouseButton(button: Int, down: Boolean, x: Float, y: Float, glfwMods: Int) { PojavInput.nativeMouseButton(button, down, x, y) }
    override fun wheel(x: Float, y: Float) { PojavInput.nativeMouseWheel(x, y) }
    override fun key(scancode: Int, keycode: Int, mods: Int, down: Boolean) { PojavInput.nativeKey(scancode, keycode, mods, down, false) }
    override fun hardwareKey(scan: Int, code: Int, mods: Int, down: Boolean, repeat: Boolean, raw: Int) {
        PojavInput.nativeKey(scan, code, mods, down, repeat)
    }
    override fun text(s: String) { PojavInput.nativeText(s) }
    override fun grabbed() = runCatching { PojavInput.nativeMouseGrabbed() }.getOrDefault(-1)
    override fun takeWarp(out: FloatArray) = runCatching { PojavInput.nativeTakeWarp(out) }.getOrDefault(false)
    override fun cursorShape() = runCatching { PojavInput.nativeCursorShape() }.getOrDefault(0)
    override fun textInputActive() = runCatching { PojavInput.nativeTextInputActive() }.getOrDefault(-1)
}

/**
 * 老版本：GLFW 键鼠。[token] 是当前窗口令牌（Surface 重建后会变），[size] 是渲染缓冲尺寸。
 * Minecraft 退出抓鼠（打开物品栏 / 菜单）时会把光标放回窗口中央，这里在状态翻转时报一次 warp。
 */
internal class GlfwGameInput(private val token: () -> Long, private val size: () -> IntArray) : GameInput {
    private var lastGrab = -1
    private var wheelX = 0f
    private var wheelY = 0f

    override fun gameSize(out: IntArray): Boolean {
        val s = size(); if (s[0] <= 0 || s[1] <= 0) return false
        out[0] = s[0]; out[1] = s[1]; return true
    }

    override fun mouseMove(x: Float, y: Float, dx: Float, dy: Float) {
        val t = token(); if (t == 0L) return
        if (grabbed() == 1) { if (dx != 0f || dy != 0f) PojavGraphics.cursorDelta(t, dx.toDouble(), dy.toDouble()) }
        else PojavGraphics.cursor(t, x.toDouble(), y.toDouble())
    }

    override fun mouseButton(button: Int, down: Boolean, x: Float, y: Float, glfwMods: Int) {
        val t = token(); if (t == 0L) return
        val glfw = when (button) { 1 -> 0; 3 -> 1; 2 -> 2; 4 -> 3; 5 -> 4; else -> return }
        PojavGraphics.button(t, glfw, down, glfwMods)
    }

    override fun wheel(x: Float, y: Float) {
        val t = token(); if (t == 0L) return
        wheelX += x; wheelY += y
        val ix = wheelX.toInt(); val iy = wheelY.toInt()
        if (ix != 0 || iy != 0) { wheelX -= ix; wheelY -= iy; PojavGraphics.scroll(t, ix, iy) }
    }

    override fun key(scancode: Int, keycode: Int, mods: Int, down: Boolean) {
        val t = token(); if (t == 0L) return
        val k = glfwKey(scancode); if (k < 0) return
        PojavGraphics.key(t, k, 0, if (down) 1 else 0, glfwMods(mods))
    }

    override fun hardwareKey(scan: Int, code: Int, mods: Int, down: Boolean, repeat: Boolean, raw: Int) {
        val t = token()
        if (t != 0L) PojavGraphics.key(t, glfwKey(scan), raw, if (repeat) 2 else if (down) 1 else 0, glfwMods(mods))
    }

    override fun text(s: String) {
        val t = token(); if (t == 0L) return
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i); i += Character.charCount(cp)
            if (PojavGraphicsInput.printableBmp(cp)) PojavGraphics.character(t, cp, 0)
        }
    }

    override fun grabbed(): Int {
        val t = token(); if (t == 0L) return -1
        val st = PojavGraphics.nativeState(t)
        if (st and PojavGraphics.INPUT_READY == 0) return -1
        return if (st and PojavGraphics.GRABBED != 0) 1 else 0
    }

    override fun takeWarp(out: FloatArray): Boolean {
        val g = grabbed()
        val released = lastGrab == 1 && g == 0
        lastGrab = g
        if (!released) return false
        val s = size(); if (s[0] <= 0 || s[1] <= 0) return false
        out[0] = s[0] / 2f; out[1] = s[1] / 2f
        return true
    }

    override fun cursorShape() = 0
    override fun textInputActive() = -1

    companion object {
        /** SDL_Keymod → GLFW 修饰位（Shift 1、Ctrl 2、Alt 4、Super 8）。 */
        fun glfwMods(m: Int): Int {
            var r = 0
            if (m and 0x0003 != 0) r = r or 1
            if (m and 0x00C0 != 0) r = r or 2
            if (m and 0x0300 != 0) r = r or 4
            if (m and 0x0C00 != 0) r = r or 8
            if (m and 0x2000 != 0) r = r or 16
            if (m and 0x1000 != 0) r = r or 32
            return r
        }

        /** SDL_Scancode → GLFW_KEY_*；没有对应的返回 -1。 */
        fun glfwKey(s: Int): Int = when (s) {
            in 4..29 -> 65 + s - 4          // A–Z
            in 30..38 -> 49 + s - 30        // 1–9
            39 -> 48                        // 0
            40 -> 257; 41 -> 256; 42 -> 259; 43 -> 258; 44 -> 32
            45 -> 45; 46 -> 61; 47 -> 91; 48 -> 93; 49, 50 -> 92
            51 -> 59; 52 -> 39; 53 -> 96; 54 -> 44; 55 -> 46; 56 -> 47
            57 -> 280
            in 58..69 -> 290 + s - 58       // F1–F12
            70 -> 283; 71 -> 281; 72 -> 284
            73 -> 260; 74 -> 268; 75 -> 266; 76 -> 261; 77 -> 269; 78 -> 267
            79 -> 262; 80 -> 263; 81 -> 264; 82 -> 265
            83 -> 282; 84 -> 331; 85 -> 332; 86 -> 333; 87 -> 334; 88 -> 335
            in 89..97 -> 321 + s - 89       // 小键盘 1–9
            98 -> 320; 99 -> 330
            100 -> 162; 101 -> 348; 103 -> 336
            in 104..115 -> 302 + s - 104    // F13–F24
            224 -> 341; 225 -> 340; 226 -> 342; 227 -> 343
            228 -> 345; 229 -> 344; 230 -> 346; 231 -> 347
            else -> -1
        }
    }
}
