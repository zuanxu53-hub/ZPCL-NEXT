package dev.zpcl.nextlab.controls

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * PCL2 MyMsgText / MyMsgSelect 风格弹窗，替换系统 AlertDialog：
 * #FBFBFB 圆角 7 卡片、23 号 color2 标题 + 2 高同色分隔线、15 号 #5C5C5C 正文、右对齐描边按钮。
 * [Builder.setSide] 为真时贴右侧、占屏宽 [sideWidth]、整屏高（属性面板用，左边留画布实时预览）。
 */
class PclMsgBox private constructor(context: Context) : Dialog(context) {
    class Builder(private val context: Context) {
        internal var title: CharSequence? = null
        internal var message: CharSequence? = null
        internal var view: View? = null
        internal var items: Array<out CharSequence>? = null
        internal var itemListener: ((Int) -> Unit)? = null
        internal val actions = LinkedHashMap<Int, Pair<CharSequence, (() -> Unit)?>>()
        internal var side = false
        internal var sideWidth = 0.48f
        internal var dim = 0.35f
        internal var wide = 0f
        internal var onDismiss: (() -> Unit)? = null

        fun setTitle(text: CharSequence?) = apply { title = text }
        fun setMessage(text: CharSequence?) = apply { message = text }
        fun setView(content: View?) = apply { view = content }
        fun setItems(list: Array<out CharSequence>, listener: (Int) -> Unit) = apply { items = list; itemListener = listener }
        fun setPositiveButton(text: CharSequence, listener: (() -> Unit)? = null) = apply { actions[DialogInterface.BUTTON_POSITIVE] = text to listener }
        fun setNeutralButton(text: CharSequence, listener: (() -> Unit)? = null) = apply { actions[DialogInterface.BUTTON_NEUTRAL] = text to listener }
        fun setNegativeButton(text: CharSequence, listener: (() -> Unit)? = null) = apply { actions[DialogInterface.BUTTON_NEGATIVE] = text to listener }
        fun setSide(widthFraction: Float = 0.48f) = apply { side = true; sideWidth = widthFraction; dim = 0.1f }
        /** 居中弹窗改为占屏宽 [fraction]（键盘选择器等需要宽面板的场合）。 */
        fun setWide(fraction: Float) = apply { wide = fraction }
        fun setOnDismiss(block: () -> Unit) = apply { onDismiss = block }

        fun show(): PclMsgBox = PclMsgBox(context).also { it.build(this); it.show() }
    }

    private fun u(v: Float) = v * context.resources.displayMetrics.density
    private fun u(v: Int) = u(v.toFloat()).toInt()

    private fun build(b: Builder) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setCanceledOnTouchOutside(true)
        val screen = context.resources.displayMetrics
        val maxW = when {
            b.side -> (screen.widthPixels * b.sideWidth).toInt()
            b.wide > 0f -> (screen.widthPixels * b.wide).toInt()
            else -> u(460)
        }

        val panel = object : LinearLayout(context) {
            override fun onMeasure(w: Int, h: Int) {
                val width = minOf(maxW, MeasureSpec.getSize(w))
                val hMode = if (b.side) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(h), hMode))
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Pcl.PANEL); cornerRadius = u(7f) }
            elevation = u(4f)
            setPadding(u(22), u(18), u(22), u(18))
            isClickable = true
        }
        b.title?.let { t ->
            panel.addView(TextView(context).apply { text = t; textSize = if (b.side) 20f else 23f; setTextColor(Pcl.COLOR2) },
                LinearLayout.LayoutParams(-1, -2).apply { setMargins(u(7), 0, u(7), u(9)) })
            panel.addView(View(context).apply { setBackgroundColor(Pcl.COLOR2) }, LinearLayout.LayoutParams(-1, u(2)))
            panel.addView(View(context), LinearLayout.LayoutParams(-1, u(10)))
        }
        val body: View? = when {
            b.view != null -> b.view
            b.items != null -> ScrollView(context).apply {
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    b.items!!.forEachIndexed { i, item ->
                        addView(TextView(context).apply {
                            text = item; textSize = 15f; setTextColor(Pcl.GRAY1); gravity = Gravity.CENTER_VERTICAL
                            minHeight = u(36); setPadding(u(8), u(6), u(8), u(6))
                            background = RippleDrawable(ColorStateList.valueOf(Pcl.COLOR7), null, ColorDrawable(Color.WHITE))
                            setOnClickListener { b.itemListener?.invoke(i); dismiss() }
                        })
                    }
                })
            }
            b.message != null -> ScrollView(context).apply {
                addView(TextView(context).apply {
                    text = b.message; textSize = 15f; setTextColor(Pcl.BODY)
                    setLineSpacing(u(3f), 1f); setPadding(u(8), u(1), u(16), u(1))
                })
            }
            else -> null
        }
        body?.let { (it.parent as? ViewGroup)?.removeView(it); panel.addView(it, LinearLayout.LayoutParams(-1, 0, 1f)) }

        if (b.actions.isNotEmpty()) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
            val multiple = b.actions.size > 1
            for (which in listOf(DialogInterface.BUTTON_POSITIVE, DialogInterface.BUTTON_NEUTRAL, DialogInterface.BUTTON_NEGATIVE)) {
                val (label, listener) = b.actions[which] ?: continue
                val danger = listOf("删除", "清空").any { label.contains(it) }
                val color = when { danger -> Pcl.RED; which == DialogInterface.BUTTON_POSITIVE && multiple -> Pcl.COLOR2; else -> Pcl.GRAY1 }
                row.addView(TextView(context).apply {
                    text = label; textSize = 14f; setTextColor(color); gravity = Gravity.CENTER
                    minWidth = u(68); setPadding(u(13), 0, u(13), 0)
                    val shape = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = u(3f); setStroke(maxOf(1, u(1)), color) }
                    background = RippleDrawable(ColorStateList.valueOf((color and 0x00FFFFFF) or 0x22000000), shape, null)
                    setOnClickListener { listener?.invoke(); dismiss() }
                }, LinearLayout.LayoutParams(-2, u(34)).apply { leftMargin = u(10) })
            }
            panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = u(14); rightMargin = u(8) })
        }

        val pad = if (b.side) u(10) else u(25)
        val root = FrameLayout(context).apply {
            setOnClickListener { cancel() }
            setPadding(pad, pad, pad, pad)
            addView(panel, FrameLayout.LayoutParams(-2, if (b.side) -1 else -2, if (b.side) Gravity.END else Gravity.CENTER))
        }
        setContentView(root)
        setOnDismissListener { b.onDismiss?.invoke() }
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(b.dim)
            setWindowAnimations(0)
            if (Build.VERSION.SDK_INT >= 30) {
                setDecorFitsSystemWindows(false)
                insetsController?.let {
                    it.hide(WindowInsets.Type.systemBars())
                    it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else @Suppress("DEPRECATION") {
                addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
                decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            }
        }
        setOnShowListener {
            panel.alpha = 0f
            if (b.side) panel.translationX = u(24f) else { panel.scaleX = 0.94f; panel.scaleY = 0.94f }
            panel.animate().alpha(1f).scaleX(1f).scaleY(1f).translationX(0f).setDuration(160).start()
        }
    }
}
