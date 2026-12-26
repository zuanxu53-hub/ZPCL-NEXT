package dev.zpcl.nextlab.controls

import dev.zpcl.nextlab.controls.ControlButton.Companion.BL
import dev.zpcl.nextlab.controls.ControlButton.Companion.BR
import dev.zpcl.nextlab.controls.ControlButton.Companion.TL
import dev.zpcl.nextlab.controls.ControlButton.Companion.TR

/**
 * 预设布局。坐标按 780×360 dp 的横屏设计，存成「贴靠的屏幕角/边 + dp 偏移」，换屏幕比例不会拉开分组。
 *
 * 「经典」的思路参考 ZL 默认布局：按功能分组拼成方块，半透明黑底白字，
 * 潜行可以锁定；左下角改用 FCL 那样的十字方向键（这里没有摇杆）。
 * 左上角让开 ZPCL 的悬浮按钮（12dp 起、44dp 大）。
 */
object Presets {
    private const val W = 780f
    private const val H = 360f
    private const val DARK = 0x000000
    private const val DARK_OPACITY = 45

    val all: List<Pair<String, () -> ControlLayout>> = listOf(
        "经典（分组方块 + 十字键）" to ::classic,
        "简易（独立方块）" to ::simple,
    )

    private fun key(name: String) = Keys.all.first { it.name == name }

    private fun k(
        label: String, cx: Float, cy: Float, w: Float, h: Float, keyName: String,
        corners: Int = ControlButton.ALL_CORNERS, mode: TriggerMode = TriggerMode.HOLD,
        radius: Int = 0, color: Int = DARK, opacity: Int = DARK_OPACITY,
    ) = key(keyName).let {
        ControlButton(label = label, w = w, h = h, radius = radius, corners = corners, color = color, opacity = opacity,
            action = ActionType.KEY, scancode = it.scancode, keycode = it.keycode, mode = mode).at(cx, cy)
    }

    /** 按设计稿坐标定位，锚点按所在的三分之一自动选；[ax] 可强制（如物品栏两侧锚到中间）。 */
    private fun ControlButton.at(cx: Float, cy: Float, ax: Int? = null) = apply { place(cx, cy, W, H, 1f, ax) }

    private fun diag(k1: String, k2: String, cx: Float, cy: Float, size: Float) = k(k1, cx, cy, size, size, k1, opacity = 30).apply {
        key(k2).let { scancode2 = it.scancode; keycode2 = it.keycode }
        autoShow = true; label = keyName()
    }

    private fun m(
        label: String, cx: Float, cy: Float, w: Float, h: Float, button: Int,
        corners: Int = ControlButton.ALL_CORNERS, mode: TriggerMode = TriggerMode.HOLD,
        radius: Int = 0, color: Int = DARK, opacity: Int = DARK_OPACITY,
    ) = ControlButton(label = label, w = w, h = h, radius = radius, corners = corners, color = color, opacity = opacity,
        action = ActionType.MOUSE, mode = mode, mouseButton = button).at(cx, cy)

    private fun classic(): ControlLayout {
        val b = mutableListOf<ControlButton>()

        // 左上：功能键 3×2（从悬浮按钮右边开始）
        val fw = 60f; val fh = 34f; val g = 2f
        val fx = 64f + fw / 2; val fy = 8f + fh / 2
        b += k("Esc", fx, fy, fw, fh, "Esc", TL, TriggerMode.TAP)
        b += k("F3", fx + fw + g, fy, fw, fh, "F3", 0, TriggerMode.TAP)
        b += k("F5", fx + (fw + g) * 2, fy, fw, fh, "F5", TR, TriggerMode.TAP)
        b += k("Tab", fx, fy + fh + g, fw, fh, "Tab", BL)
        b += k("T", fx + fw + g, fy + fh + g, fw, fh, "T", 0, TriggerMode.TAP)
        b += k("/", fx + (fw + g) * 2, fy + fh + g, fw, fh, "/", BR, TriggerMode.TAP)

        // 右上：显示/隐藏、背包、丢弃、输入法，一竖列
        val rx = W - 8f - fw / 2
        b += ControlButton(label = "隐藏", w = fw, h = fh, radius = 0, corners = TL or TR, color = DARK, opacity = DARK_OPACITY,
            action = ActionType.TOGGLE).at(rx, fy)
        b += k("E", rx, fy + fh + g, fw, fh, "E", 0, TriggerMode.TAP)
        b += k("Q", rx, fy + (fh + g) * 2, fw, fh, "Q", 0, TriggerMode.TAP)
        b += ControlButton(w = fw, h = fh, corners = BL or BR, color = DARK, opacity = DARK_OPACITY,
            action = ActionType.LAUNCHER, launcher = LauncherEvent.IME).apply { label = keyName() }.at(rx, fy + (fh + g) * 3)

        // 左下：十字键，中间是疾跑（锁定），四角是斜向键
        val c = 54f
        val dx = 16f + c / 2 + c + g; val dy = H - 16f - c / 2 - c - g
        b += k("W", dx, dy - c - g, c, c, "W", TL or TR)
        b += k("A", dx - c - g, dy, c, c, "A", TL or BL)
        b += k("Ctrl", dx, dy, c, c, "左 Ctrl", 0, TriggerMode.LOCK, opacity = 30)
        b += k("D", dx + c + g, dy, c, c, "D", TR or BR)
        b += k("S", dx, dy + c + g, c, c, "S", BL or BR)
        // 四个斜向键：平时隐藏，按住方向键时露出相邻的两个，手指滑过去就同时按两个键
        b += diag("W", "A", dx - c - g, dy - c - g, c)
        b += diag("W", "D", dx + c + g, dy - c - g, c)
        b += diag("S", "A", dx - c - g, dy + c + g, c)
        b += diag("S", "D", dx + c + g, dy + c + g, c)
        // 同 ZL：移动键只在游戏中（转视角时）显示，打开物品栏/菜单后让开
        b.takeLast(9).forEach { it.visibility = Visibility.IN_GAME }

        // 右下：左键/右键/Shift/空格 2×2
        val bw = 72f; val bh = 56f
        val col2 = W - 16f - bw / 2; val col1 = col2 - bw - g
        val row2 = H - 16f - bh / 2; val row1 = row2 - bh - g
        // 同 ZL 的 PRI/SEC：触摸穿透，按住攻击/使用时手指还能转视角
        b += m("左键", col1, row1, bw, bh, 1, TL).apply { passThrough = true }
        b += m("右键", col2, row1, bw, bh, 3, TR).apply { passThrough = true }
        b += k("Shift", col1, row2, bw, bh, "左 Shift", BL, TriggerMode.LOCK)
        b += k("空格", col2, row2, bw, bh, "空格", BR)

        return ControlLayout("经典", b)
    }

    /** 独立方块，半透明黑底，文字一律写按键名。 */
    private fun simple(): ControlLayout {
        fun c(label: String, x: Float, y: Float, name: String, size: Float, mode: TriggerMode = TriggerMode.HOLD) =
            k(label, x * W, y * H, size, size, name, mode = mode, radius = 0)
        return ControlLayout("简易", mutableListOf(
            k("W", 0.13f * W, 0.66f * H, 58f, 58f, "W", radius = 0),
            k("A", 0.06f * W, 0.80f * H, 58f, 58f, "A", radius = 0),
            k("S", 0.13f * W, 0.80f * H, 58f, 58f, "S", radius = 0),
            k("D", 0.20f * W, 0.80f * H, 58f, 58f, "D", radius = 0),
            diag("W", "A", 0.06f * W, 0.66f * H, 58f),
            diag("W", "D", 0.20f * W, 0.66f * H, 58f),
            c("空格", 0.92f, 0.82f, "空格", 72f),
            m("左键", 0.80f * W, 0.82f * H, 60f, 60f, 1, radius = 0).apply { passThrough = true },
            m("右键", 0.70f * W, 0.80f * H, 56f, 56f, 3, radius = 0).apply { passThrough = true },
            c("Shift", 0.92f, 0.62f, "左 Shift", 48f, TriggerMode.LOCK),
            c("Ctrl", 0.84f, 0.62f, "左 Ctrl", 48f, TriggerMode.LOCK),
            c("Esc", 0.95f, 0.10f, "Esc", 46f, TriggerMode.TAP),
            c("T", 0.95f, 0.22f, "T", 46f, TriggerMode.TAP),
            c("E", 0.95f, 0.34f, "E", 46f, TriggerMode.TAP),
            c("Q", 0.88f, 0.10f, "Q", 46f, TriggerMode.TAP),
            c("F5", 0.88f, 0.22f, "F5", 46f, TriggerMode.TAP),
        ).also { list -> list.take(6).forEach { it.visibility = Visibility.IN_GAME } })
    }
}
