package dev.zpcl.nextlab.controls

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 平铺整块键盘的选键窗口：主键区 + 编辑键区 + 方向键，按真实键盘排布。
 * 单选：点一下就选中并关闭；多选：点键切换，按「确定」提交。
 */
object KeyPicker {
    /** 每项 名称 to 宽度（单位 = 一个字母键）；名称为 null 表示空位。 */
    private val MAIN = listOf(
        listOf("Esc" to 1f, null to 1f, "F1" to 1f, "F2" to 1f, "F3" to 1f, "F4" to 1f, null to 0.5f,
            "F5" to 1f, "F6" to 1f, "F7" to 1f, "F8" to 1f, null to 0.5f, "F9" to 1f, "F10" to 1f, "F11" to 1f, "F12" to 1f),
        listOf("`" to 1f) + (1..9).map { "$it" to 1f } + listOf("0" to 1f, "-" to 1f, "=" to 1f, "退格" to 2f),
        listOf("Tab" to 1.5f) + "QWERTYUIOP".map { "$it" to 1f } + listOf("[" to 1f, "]" to 1f, "\\" to 1.5f),
        listOf("Caps" to 1.75f) + "ASDFGHJKL".map { "$it" to 1f } + listOf(";" to 1f, "'" to 1f, "回车" to 2.25f),
        listOf("左 Shift" to 2.25f) + "ZXCVBNM".map { "$it" to 1f } + listOf("," to 1f, "." to 1f, "/" to 1f, "右 Shift" to 2.75f),
        listOf("左 Ctrl" to 1.5f, "左 Alt" to 1.5f, "空格" to 9f, "右 Alt" to 1.5f, "右 Ctrl" to 1.5f),
    )
    private val SIDE = listOf(
        listOf("PrtSc" to 1f, "ScrLk" to 1f, "Pause" to 1f),
        listOf("Ins" to 1f, "Home" to 1f, "PgUp" to 1f),
        listOf("Del" to 1f, "End" to 1f, "PgDn" to 1f),
        listOf(null to 3f),
        listOf(null to 1f, "↑" to 1f, null to 1f),
        listOf("←" to 1f, "↓" to 1f, "→" to 1f),
    )

    /**
     * @param selected 当前选中的 scancode
     * @param multi 多选模式
     * @param extra 额外的中间按钮（如「不设置」「恢复默认」），点了直接关闭
     */
    fun show(
        ctx: Context, title: String, selected: Collection<Int>, multi: Boolean,
        extra: Pair<String, () -> Unit>? = null, onDismiss: () -> Unit = {}, onDone: (List<Int>) -> Unit,
    ) {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        // 主键区 15 格 + 间隔 0.25 格 + 侧区 3 格；扣掉弹窗外边距与卡片内边距后按屏宽分配，最大 44dp
        val avail = ctx.resources.displayMetrics.widthPixels * 0.94f - dp(50f + 44f + 8f + 10f + 4f)
        val unit = minOf(dp(44f), (avail / 18.1f).toInt())
        val keyH = minOf(dp(34f), (unit * 0.86f).toInt())
        val gap = dp(3f)
        val chosen = LinkedHashSet(selected)
        val caps = HashMap<Int, TextView>()
        lateinit var dialog: PclMsgBox

        fun paint(t: TextView, on: Boolean) {
            t.setTextColor(if (on) 0xFFFFFFFF.toInt() else Pcl.COLOR1)
            val shape = GradientDrawable().apply {
                cornerRadius = dp(3f).toFloat()
                setColor(if (on) Pcl.COLOR3 else 0xAAFFFFFF.toInt())
                setStroke(maxOf(1, dp(1f)), if (on) Pcl.COLOR2 else Pcl.GRAY5)
            }
            t.background = RippleDrawable(ColorStateList.valueOf(Pcl.COLOR6), shape, null)
        }

        fun block(rows: List<List<Pair<String?, Float>>>) = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            rows.forEach { row ->
                addView(LinearLayout(ctx).apply {
                    row.forEach { (name, w) ->
                        val width = (unit * w).toInt() - gap
                        val lp = LinearLayout.LayoutParams(width, keyH).apply { marginEnd = gap }
                        val key = name?.let { Keys.byName(it) }
                        if (key == null) { addView(View(ctx), lp); return@forEach }
                        addView(TextView(ctx).apply {
                            text = name.replace(" ", ""); gravity = Gravity.CENTER; setSingleLine()
                            textSize = if (name.length > 3) 11f else 13f
                            paint(this, key.scancode in chosen)
                            caps[key.scancode] = this
                            setOnClickListener {
                                if (!multi) { onDone(listOf(key.scancode)); dialog.dismiss(); return@setOnClickListener }
                                if (!chosen.remove(key.scancode)) chosen += key.scancode
                                paint(this, key.scancode in chosen)
                            }
                        }, lp)
                    }
                }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = gap })
            }
        }

        val board = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4f), 0, dp(4f), 0)
            addView(block(MAIN))
            addView(View(ctx), LinearLayout.LayoutParams(dp(10f), 1))
            addView(block(SIDE))
        }
        // 屏幕不够宽 / 不够高时两个方向都能滚
        val body = ScrollView(ctx).apply {
            addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(board) })
        }
        val b = PclMsgBox.Builder(ctx).setTitle(title).setView(body).setWide(0.94f).setOnDismiss(onDismiss)
        extra?.let { (label, act) -> b.setNeutralButton(label) { act() } }
        if (multi) b.setPositiveButton("确定") { onDone(Keys.all.map { it.scancode }.filter { it in chosen }) }
        b.setNegativeButton("取消")
        dialog = b.show()
    }
}
