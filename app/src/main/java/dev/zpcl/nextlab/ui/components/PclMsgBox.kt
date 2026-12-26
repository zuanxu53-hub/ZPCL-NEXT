/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PCL2 MyMsgText / MyMsgSelect 风格的弹窗（View 实现），用来替换系统 AlertDialog。
 * 视觉规格与 PclDimens 的 msg* 一致：#FBFBFB 圆角 7 卡片、23 号 ColorBrush2 标题、2 高同色分隔线、
 * 15 号 #5C5C5C 正文、右对齐描边按钮（肯定在前、取消在后）。
 */
package dev.zpcl.nextlab

import androidx.compose.ui.graphics.toArgb
import dev.zpcl.nextlab.pcltheme.PclAniEase

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.drawable.StateListDrawable
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** 隐藏状态栏与导航栏（上滑临时呼出）；[edgeToEdge] 时内容同时铺进刘海区。 */
internal fun Window.hideSystemBars(edgeToEdge: Boolean = true) {
    if (edgeToEdge) WindowCompat.setDecorFitsSystemWindows(this, false)
    if (edgeToEdge && Build.VERSION.SDK_INT >= 28) attributes = attributes.also {
        it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
    WindowCompat.getInsetsController(this, decorView).apply {
        hide(WindowInsetsCompat.Type.systemBars())
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
    // Android 10 及以下的部分系统（含国产 ROM）只认旧的全屏标志；enableEdgeToEdge / Compose 也可能把 UI 标志改回去。
    if (Build.VERSION.SDK_INT < 30) {
        addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        @Suppress("DEPRECATION")
        decorView.systemUiVisibility = decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
    }
}

internal class PclMsgBox private constructor(context: Context) : Dialog(context) {
    private companion object {
        /** 跟随「设置 → 个性化 → 主题」。 */
        val COLOR2: Int get() = PclPersonalize.palette.color2.toArgb()
        const val GRAY1 = 0xFF404040.toInt()
        const val BODY = 0xFF5C5C5C.toInt()
        const val RED = 0xFFCE2111.toInt()
        const val PANEL = 0xFFFBFBFB.toInt()
        val DANGER = listOf("删除", "重置", "清空", "强制", "覆盖")
    }

    private val buttons = HashMap<Int, TextView>()

    /** 与 AlertDialog.getButton 相同：show() 之后可以换掉点击行为（例如校验通过才关闭）。 */
    fun getButton(which: Int): TextView = buttons.getValue(which)

    class Builder(private val context: Context) {
        private var title: CharSequence? = null
        private var message: CharSequence? = null
        private var view: View? = null
        private var items: Array<out CharSequence>? = null
        private var itemListener: DialogInterface.OnClickListener? = null
        private val actions = LinkedHashMap<Int, Pair<CharSequence, DialogInterface.OnClickListener?>>()
        private var cancelable = true
        private var danger: Boolean? = null

        fun setTitle(text: CharSequence?) = apply { title = text }
        fun setMessage(text: CharSequence?) = apply { message = text }
        fun setView(content: View?) = apply { view = content }
        fun setItems(list: Array<out CharSequence>, listener: DialogInterface.OnClickListener?) = apply { items = list; itemListener = listener }
        fun setPositiveButton(text: CharSequence, listener: DialogInterface.OnClickListener?) = apply { actions[DialogInterface.BUTTON_POSITIVE] = text to listener }
        fun setNeutralButton(text: CharSequence, listener: DialogInterface.OnClickListener?) = apply { actions[DialogInterface.BUTTON_NEUTRAL] = text to listener }
        fun setNegativeButton(text: CharSequence, listener: DialogInterface.OnClickListener?) = apply { actions[DialogInterface.BUTTON_NEGATIVE] = text to listener }
        fun setCancelable(value: Boolean) = apply { cancelable = value }
        /** 肯定按钮显示为红色；不设置时按文字（删除 / 重置 / 强制…）判断。 */
        fun setDanger(value: Boolean) = apply { danger = value }

        fun create(): PclMsgBox = PclMsgBox(context).also { it.build(this) }
        fun show(): PclMsgBox = create().also { it.show() }

        internal fun parts() = Parts(title, message, view, items, itemListener, actions, cancelable, danger)
    }

    internal class Parts(
        val title: CharSequence?, val message: CharSequence?, val view: View?,
        val items: Array<out CharSequence>?, val itemListener: DialogInterface.OnClickListener?,
        val actions: Map<Int, Pair<CharSequence, DialogInterface.OnClickListener?>>,
        val cancelable: Boolean, val danger: Boolean?,
    )

    private val scale = runCatching { LocalDeskStore(context).uiScale.factor }.getOrDefault(0.75f)
    private fun u(v: Float) = v * context.resources.displayMetrics.density * scale
    private fun u(v: Int) = u(v.toFloat()).toInt()

    private fun TextView.size(v: Int) = setTextSize(TypedValue.COMPLEX_UNIT_PX, u(v.toFloat()))

    /** 卡片最大 460 宽、整屏减去 25 边距高；超出时正文区（weight=1）自己收缩并滚动。 */
    private inner class Panel : LinearLayout(context) {
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val maxW = minOf(u(460), MeasureSpec.getSize(widthSpec))
            val maxH = MeasureSpec.getSize(heightSpec)
            super.onMeasure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
        }
    }

    private fun build(b: Builder) {
        val p = b.parts()
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setCancelable(p.cancelable)
        setCanceledOnTouchOutside(p.cancelable)

        val panel = Panel().apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(PANEL); cornerRadius = u(7f) }
            elevation = u(4f)
            setPadding(u(22), u(22), u(22), u(23))
            isClickable = true // 卡片本身不触发「点外部关闭」
        }
        p.title?.let { t ->
            panel.addView(TextView(context).apply { text = t; size(23); setTextColor(COLOR2) },
                LinearLayout.LayoutParams(-1, -2).apply { setMargins(u(7), 0, u(7), u(9)) })
            panel.addView(View(context).apply { setBackgroundColor(COLOR2) }, LinearLayout.LayoutParams(-1, u(2)))
            panel.addView(View(context), LinearLayout.LayoutParams(-1, u(13)))
        }
        val body: View? = when {
            p.view != null -> p.view
            p.items != null -> ScrollView(context).apply {
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    p.items.forEachIndexed { i, item ->
                        addView(TextView(context).apply {
                            text = item; size(15); setTextColor(GRAY1); gravity = Gravity.CENTER_VERTICAL
                            minHeight = u(36); setPadding(u(8), u(6), u(8), u(6))
                            background = RippleDrawable(ColorStateList.valueOf(0x220B5BCB), null, ColorDrawable(Color.WHITE))
                            setOnClickListener { p.itemListener?.onClick(this@PclMsgBox, i); dismiss() }
                        })
                    }
                })
            }
            p.message != null -> ScrollView(context).apply {
                addView(TextView(context).apply {
                    text = p.message; size(15); setTextColor(BODY); setTextIsSelectable(true)
                    setLineSpacing(u(3f), 1f); setPadding(u(8), u(1), u(16), u(1))
                })
            }
            else -> null
        }
        body?.let { (it.parent as? ViewGroup)?.removeView(it); panel.addView(it, LinearLayout.LayoutParams(-1, 0, 1f)) }

        if (p.actions.isNotEmpty()) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
            val order = listOf(DialogInterface.BUTTON_POSITIVE, DialogInterface.BUTTON_NEUTRAL, DialogInterface.BUTTON_NEGATIVE)
            val multiple = p.actions.size > 1
            for (which in order) {
                val (label, listener) = p.actions[which] ?: continue
                val red = which == DialogInterface.BUTTON_POSITIVE && (p.danger ?: DANGER.any { label.contains(it) })
                // MyMsgText：存在第二个按钮时 Button1 高亮；危险操作用红色
                val color = when { red -> RED; which == DialogInterface.BUTTON_POSITIVE && multiple -> COLOR2; else -> GRAY1 }
                val button = TextView(context).apply {
                    text = label; size(14); setTextColor(color); gravity = Gravity.CENTER
                    minWidth = u(68); setPadding(u(13), 0, u(13), 0)
                    val shape = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = u(3f); setStroke(maxOf(1, u(1)), color) }
                    background = RippleDrawable(ColorStateList.valueOf((color and 0x00FFFFFF) or 0x22000000), shape, null)
                    setOnClickListener { listener?.onClick(this@PclMsgBox, which); dismiss() }
                }
                buttons[which] = button
                row.addView(button, LinearLayout.LayoutParams(-2, u(34)).apply { leftMargin = u(10) })
            }
            panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = u(16); rightMargin = u(8) })
        }

        val root = FrameLayout(context).apply {
            setOnClickListener { if (p.cancelable) cancel() }
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(u(25), u(25), u(25), u(25))
            addView(panel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        setContentView(root)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            // 遮罩自己画（root 背景），才能跟 PCL 一样淡入淡出
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setWindowAnimations(0)
            hideSystemBars()
        }
        this.panel = panel; this.root = root
        panel.alpha = 0f
        setOnShowListener { enter() }
    }

    private var panel: View? = null
    private var root: View? = null
    private var anim: ValueAnimator? = null
    private var closing = false

    private fun mask(f: Float) = root?.setBackgroundColor(((MASK_ALPHA * f).toInt().coerceIn(0, 255) shl 24))

    /** 变换原点在卡片左中（RenderTransformOrigin="0,0.5"），每帧按当前高度取。 */
    private fun pose(v: View, y: Float, angle: Float, a: Float) {
        v.pivotX = 0f; v.pivotY = v.height / 2f
        v.translationY = y; v.rotation = angle; v.alpha = a
    }

    /**
     * 进入（MyMsg*.xaml.vb:40-46）：遮罩 200ms 变深；60ms 后内容 120ms 淡入，
     * Y 40→0 用 OutBack(Weak)、角度 -4°→0° 用 OutFluent(Weak)，各 300ms。
     */
    private fun enter() {
        val v = panel ?: return
        val startY = u(40f)
        pose(v, startY, -4f, 0f)
        anim = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 360; interpolator = null
            addUpdateListener {
                val ms = it.animatedValue as Float
                mask(PclAniEase.outFluent((ms / 200.0)).toFloat())
                val a = ((ms - 60f) / 120f).coerceIn(0f, 1f)
                val t = ((ms - 60f) / 300f).toDouble().coerceIn(0.0, 1.0)
                val y = startY * (1f - PclAniEase.outBack(t, PclAniEase.Power.Weak).toFloat())
                val r = -4f * (1f - PclAniEase.outFluent(t, PclAniEase.Power.Weak).toFloat())
                pose(v, y, r, a)
            }
            start()
        }
    }

    /**
     * 退出（MyMsg*.xaml.vb:58-69）：20ms 后 80ms 淡出；Y 0→20 OutFluent、角度 →6° InFluent(Weak)，各 150ms；
     * 遮罩同步褪掉。播完才真正关窗。
     */
    override fun dismiss() {
        val v = panel
        if (closing) return
        if (v == null || !isShowing || window?.decorView?.isAttachedToWindow != true) { super.dismiss(); return }
        closing = true
        anim?.cancel()
        val y0 = v.translationY; val r0 = v.rotation; val a0 = v.alpha
        val endY = u(20f)
        anim = ValueAnimator.ofFloat(0f, 150f).apply {
            duration = 150; interpolator = null
            addUpdateListener {
                val ms = it.animatedValue as Float
                val t = (ms / 150f).toDouble()
                val a = a0 * (1f - ((ms - 20f) / 80f).coerceIn(0f, 1f))
                val y = y0 + (endY - y0) * PclAniEase.outFluent(t).toFloat()
                val r = r0 + (6f - r0) * PclAniEase.inFluent(t, PclAniEase.Power.Weak).toFloat()
                pose(v, y, r, a)
                mask(1f - t.toFloat())
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { runCatching { superDismiss() } }
            })
            start()
        }
    }

    private fun superDismiss() = super.dismiss()
}

/** 遮罩最深时的不透明度（与之前的 dimAmount 0.35 一致）。 */
private const val MASK_ALPHA = 0.35f * 255

/**
 * PCL `MyMsgInput` 的正文 + `MyTextBox`（View 版）：给 [PclMsgBox] 的 setView 内容用。
 * 尺寸与弹窗一样乘界面缩放：正文 15、左 8 右 16 下 8；文本框高 28 起、左右各 7、下 12，
 * 1 像素边框（平时 Bg0，获得焦点 Color3）、圆角 3、半透明白底、13 号字、左右内边距 7。
 */
internal object PclMsgForm {
    private fun scale(ctx: Context) = runCatching { LocalDeskStore(ctx).uiScale.factor }.getOrDefault(0.75f)
    private fun u(ctx: Context, v: Float) = v * ctx.resources.displayMetrics.density * scale(ctx)

    fun label(ctx: Context, text: CharSequence): TextView = TextView(ctx).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_PX, u(ctx, 15f)); setTextColor(0xFF5C5C5C.toInt())
        setLineSpacing(u(ctx, 3f), 1f)
    }

    fun labelParams(ctx: Context) = LinearLayout.LayoutParams(-1, -2).apply {
        setMargins(u(ctx, 8f).toInt(), 0, u(ctx, 16f).toInt(), u(ctx, 8f).toInt())
    }

    fun style(input: EditText) {
        val ctx = input.context
        val pal = PclPersonalize.palette
        fun box(border: Int) = GradientDrawable().apply {
            setColor(pal.halfWhite.toArgb()); cornerRadius = u(ctx, 3f); setStroke(maxOf(1, u(ctx, 1f).toInt()), border)
        }
        input.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), box(pal.color3.toArgb()))
            addState(intArrayOf(), box(pal.bg0.toArgb()))
        }
        input.setTextSize(TypedValue.COMPLEX_UNIT_PX, u(ctx, 13f))
        input.setTextColor(pal.gray1.toArgb()); input.setHintTextColor(pal.gray4.toArgb())
        input.highlightColor = (pal.color3.toArgb() and 0x00FFFFFF) or 0x55000000
        input.gravity = Gravity.CENTER_VERTICAL
        val px = u(ctx, 7f).toInt()
        input.setPadding(px, u(ctx, 4f).toInt(), px, u(ctx, 4f).toInt())
        input.minHeight = u(ctx, 28f).toInt(); input.minimumHeight = input.minHeight
        input.includeFontPadding = false
        if (Build.VERSION.SDK_INT >= 29) input.textCursorDrawable = GradientDrawable().apply {
            setColor(pal.color3.toArgb()); setSize(maxOf(2, u(ctx, 1.5f).toInt()), 0)
        }
    }

    fun inputParams(ctx: Context) = LinearLayout.LayoutParams(-1, -2).apply {
        val px = u(ctx, 7f).toInt()
        setMargins(px, 0, px, u(ctx, 12f).toInt())
    }

    /** 校验失败的红字（取代系统 EditText.error 气泡），打字时自动收起。 */
    fun error(input: EditText): TextView = TextView(input.context).apply {
        val ctx = input.context
        setTextSize(TypedValue.COMPLEX_UNIT_PX, u(ctx, 12.5f)); setTextColor(0xFFCE2111.toInt())
        visibility = View.GONE
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { visibility = View.GONE }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    fun errorParams(ctx: Context) = LinearLayout.LayoutParams(-1, -2).apply {
        val px = u(ctx, 7f).toInt()
        setMargins(px, -u(ctx, 6f).toInt(), px, u(ctx, 12f).toInt())
    }
}
