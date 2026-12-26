package dev.zpcl.nextlab.controls

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView

/** PCL2 经典配色（与 ZPCL 启动器同一套）。 */
object Pcl {
    const val COLOR1 = 0xFF343D4A.toInt()
    const val COLOR2 = 0xFF0B5BCB.toInt()
    const val COLOR3 = 0xFF1370F3.toInt()
    const val COLOR6 = 0xFFD5E6FD.toInt()
    const val COLOR7 = 0xFFE0EAFD.toInt()
    const val COLOR8 = 0xFFEAF2FE.toInt()
    const val BG0 = 0xFF96C0F9.toInt()
    const val GRAY1 = 0xFF404040.toInt()
    const val GRAY4 = 0xFFA6A6A6.toInt()
    const val GRAY5 = 0xFFCCCCCC.toInt()
    const val GRAY6 = 0xFFEBEBEB.toInt()
    const val HALF_WHITE = 0x55FFFFFF
    const val PANEL = 0xFFFBFBFB.toInt()
    const val BODY = 0xFF5C5C5C.toInt()
    const val RED = 0xFFCE2111.toInt()
}

private fun Context.px(v: Float) = v * resources.displayMetrics.density

/** MyTextBox：半透明白底、1px #1370F3 描边、圆角 3、最小高 28、内边距 8/4、13 号字。 */
fun Context.pclField(value: String = "", hintText: String = ""): EditText = EditText(this).apply {
    setText(value); hint = hintText; setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT
    textSize = 13f; setTextColor(Pcl.COLOR1); setHintTextColor(Pcl.GRAY4)
    minHeight = px(28f).toInt(); minimumHeight = minHeight
    setPadding(px(8f).toInt(), px(4f).toInt(), px(8f).toInt(), px(4f).toInt())
    fun box(stroke: Int, fill: Int) = GradientDrawable().apply {
        setColor(fill); cornerRadius = px(3f); setStroke(maxOf(1, px(1f).toInt()), stroke)
    }
    background = StateListDrawable().apply {
        addState(intArrayOf(-android.R.attr.state_enabled), box(Pcl.GRAY5, Pcl.GRAY6))
        addState(intArrayOf(android.R.attr.state_focused), box(Pcl.COLOR2, Pcl.HALF_WHITE))
        addState(intArrayOf(), box(Pcl.COLOR3, Pcl.HALF_WHITE))
    }
    if (Build.VERSION.SDK_INT >= 29) textCursorDrawable = GradientDrawable().apply {
        setColor(Pcl.COLOR3); setSize(maxOf(1, px(1.5f).toInt()), px(16f).toInt())
    }
    layoutParams = ViewGroup.MarginLayoutParams(-1, -2).apply { topMargin = px(2f).toInt(); bottomMargin = px(2f).toInt() }
}

/** MyCheckBox（18×18、圆角 3、边框 1.1）/ MyRadioBox（18 圆、中心点 9）的勾选图形。 */
private class PclMarkDrawable(private val ctx: Context, private val radio: Boolean) : Drawable() {
    private val size = ctx.px(18f).toInt()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = ctx.px(1.1f); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private var checked = false
    private var enabled = true
    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        val c = android.R.attr.state_checked in state
        val e = android.R.attr.state_enabled in state
        val diff = c != checked || e != enabled
        checked = c; enabled = e
        return diff
    }
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = size.toFloat()
        val l = b.left + (b.width() - s) / 2f
        val t = b.top + (b.height() - s) / 2f
        val r = RectF(l, t, l + s, t + s)
        val color = when { !enabled -> Pcl.GRAY5; checked -> Pcl.COLOR2; else -> Pcl.COLOR1 }
        val inset = line.strokeWidth / 2f
        r.inset(inset, inset)
        fill.style = Paint.Style.FILL; fill.color = 0xAAFFFFFF.toInt()
        line.color = color
        if (radio) {
            canvas.drawOval(r, fill); canvas.drawOval(r, line)
            if (checked) { fill.color = color; canvas.drawCircle(r.centerX(), r.centerY(), ctx.px(4.5f), fill) }
        } else {
            val cr = ctx.px(3f)
            canvas.drawRoundRect(r, cr, cr, fill); canvas.drawRoundRect(r, cr, cr, line)
            if (checked) {
                val u = s / 18f
                val p = Path().apply { moveTo(l + 4.5f * u, t + 9.2f * u); lineTo(l + 7.6f * u, t + 12.2f * u); lineTo(l + 13.5f * u, t + 6f * u) }
                line.strokeWidth = ctx.px(1.6f); canvas.drawPath(p, line); line.strokeWidth = ctx.px(1.1f)
            }
        }
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Drawable API") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

private fun CompoundButton.pclMark(radio: Boolean, title: String) {
    text = title; textSize = 13f
    setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(Pcl.GRAY5, Pcl.COLOR1)))
    buttonDrawable = PclMarkDrawable(context, radio)
    background = null
    // 文字起点 26dp：图形 18 + 间距 8
    setPadding(context.px(8f).toInt(), context.px(5f).toInt(), context.px(10f).toInt(), context.px(5f).toInt())
}

fun Context.pclCheck(title: String, value: Boolean): CheckBox = CheckBox(this).apply { pclMark(false, title); isChecked = value }
fun Context.pclRadio(title: String): RadioButton = RadioButton(this).apply { pclMark(true, title) }

/** MySlider 的轨道：1dp 底轨（bg0 30%）+ 2dp 前轨 color2，进度取 level。 */
private class PclTrackDrawable(private val ctx: Context) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onLevelChange(level: Int) = true.also { invalidateSelf() }
    override fun getIntrinsicHeight() = ctx.px(16f).toInt()
    override fun draw(canvas: Canvas) {
        val b = bounds
        val cy = b.exactCenterY()
        paint.color = (Pcl.BG0 and 0x00FFFFFF) or 0x4D000000; paint.strokeWidth = ctx.px(1f)
        canvas.drawLine(b.left.toFloat(), cy, b.right.toFloat(), cy, paint)
        paint.color = Pcl.COLOR2; paint.strokeWidth = ctx.px(2f)
        canvas.drawLine(b.left.toFloat(), cy, b.left + b.width() * level / 10000f, cy, paint)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Drawable API") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

fun SeekBar.pclStyle() {
    progressDrawable = PclTrackDrawable(context)
    val d = context.px(10f).toInt()
    thumb = GradientDrawable().apply {
        shape = GradientDrawable.OVAL; setColor(Pcl.BG0); setSize(d, d); setStroke(maxOf(1, context.px(1.2f).toInt()), Pcl.COLOR2)
    }
    splitTrack = false; background = null
    minimumHeight = context.px(24f).toInt()
    setPadding(context.px(8f).toInt(), 0, context.px(8f).toInt(), 0)
}

/** 下拉箭头：9×5.5 的折线，描边 1.5。 */
private class PclArrowDrawable(private val ctx: Context) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = ctx.px(1.5f); color = Pcl.COLOR3; strokeCap = Paint.Cap.ROUND
    }
    override fun getIntrinsicWidth() = ctx.px(9f).toInt()
    override fun getIntrinsicHeight() = ctx.px(5.5f).toInt()
    override fun draw(canvas: Canvas) {
        val b = bounds; val u = b.width() / 9f
        canvas.drawPath(Path().apply {
            moveTo(b.left + u, b.top + u); lineTo(b.left + 4.5f * u, b.top + 4.5f * u); lineTo(b.left + 8f * u, b.top + u)
        }, paint)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Drawable API") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** MyComboBox：28 高、圆角 3、#1370F3 描边与文字、内容边距 8.5 / 21.5、右侧折线箭头。 */
private fun Context.comboBackground() = LayerDrawable(arrayOf(
    GradientDrawable().apply { setColor(Pcl.HALF_WHITE); cornerRadius = px(3f); setStroke(maxOf(1, px(1f).toInt()), Pcl.COLOR3) },
    PclArrowDrawable(this),
)).apply {
    setLayerGravity(1, Gravity.END or Gravity.CENTER_VERTICAL)
    setLayerInsetEnd(1, px(8.5f).toInt())
    setLayerSize(1, px(9f).toInt(), px(5.5f).toInt())
}

/** 外观同 MyComboBox，但点开的是自定义窗口（如键盘选择器）。 */
fun Context.pclPicker(onClick: () -> Unit): TextView = TextView(this).apply {
    textSize = 13f; setTextColor(Pcl.COLOR3); setSingleLine(); gravity = Gravity.CENTER_VERTICAL
    minHeight = px(28f).toInt()
    setPadding(px(8.5f).toInt(), px(3f).toInt(), px(21.5f).toInt(), px(3f).toInt())
    background = comboBackground()
    setOnClickListener { onClick() }
    layoutParams = ViewGroup.MarginLayoutParams(-1, -2).apply { topMargin = px(2f).toInt(); bottomMargin = px(2f).toInt() }
}

fun Context.pclCombo(items: List<String>): Spinner = Spinner(this, Spinner.MODE_DROPDOWN).apply {
    val stroke = maxOf(1, px(1f).toInt())
    background = comboBackground()
    setPopupBackgroundDrawable(GradientDrawable().apply { setColor(Pcl.PANEL); cornerRadius = px(3f); setStroke(stroke, Pcl.COLOR3) })
    dropDownVerticalOffset = px(26.5f).toInt()
    minimumHeight = px(28f).toInt()
    adapter = object : ArrayAdapter<String>(context, 0, items) {
        private fun row(pos: Int, drop: Boolean) = TextView(context).apply {
            text = items[pos]; textSize = 13f; setTextColor(Pcl.COLOR3); setSingleLine(); gravity = Gravity.CENTER_VERTICAL
            if (drop) {
                setPadding(px(6f).toInt(), px(6f).toInt(), px(6f).toInt(), px(6f).toInt())
                if (pos == selectedItemPosition) setBackgroundColor(Pcl.COLOR6)
            } else {
                minHeight = px(28f).toInt()
                setPadding(px(8.5f).toInt(), px(3f).toInt(), px(21.5f).toInt(), px(3f).toInt())
            }
        }
        override fun getView(pos: Int, v: View?, parent: ViewGroup) = row(pos, false)
        override fun getDropDownView(pos: Int, v: View?, parent: ViewGroup) = row(pos, true)
    }
    layoutParams = ViewGroup.MarginLayoutParams(-1, -2).apply { topMargin = px(2f).toInt(); bottomMargin = px(2f).toInt() }
}
