// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.graphics.Rect
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.LinearLayout
import kotlin.math.roundToInt

/** The game owns its input queue. Observe outside taps without intercepting the H button. */
internal class StarlingShortcut(
    private val activity: RustGameActivity,
    private val host: View,
    private val change: (HubMode?, Boolean, (HubMode?, HubMode?) -> Unit) -> Unit
) {
    private val actions = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
    }
    private val header = PopupWindow(actions, 1, 1, false).apply {
        animationStyle = 0
        setOnDismissListener { activity.editingControls(false) }
    }
    private var active: HubMode? = null
    private var busy = false
    private var bounds: Rect? = null

    private fun select(mode: HubMode?, switchMenu: Boolean = false) {
        if (busy || mode != null && mode == active) return
        busy = true
        change(mode, switchMenu) { actual, native ->
            if (native != null) lastNative = native
            busy = false
            if (!closed && !paused && actual != null) {
                active = actual
                bounds?.let { render(it, actual) }
            }
        }
    }

    private var lastNative = HubMode.MCPE

    private fun render(area: Rect, selected: HubMode) {
        if (selected != HubMode.ZPCL) lastNative = selected
        val unit = area.width() / 126f
        actions.removeAllViews()
        fun action(label: String, click: () -> Unit) {
            actions.addView(TextView(activity).apply {
                text = label
                gravity = Gravity.CENTER
                setSingleLine()
                includeFontPadding = false
                setTextColor(0xffddd5f7.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, unit * 10.6f)
                background = GradientDrawable().apply {
                    setColor(0xff211d30.toInt())
                    setStroke(unit.roundToInt().coerceAtLeast(1), 0xff423856.toInt())
                    cornerRadius = unit * 9
                }
                setOnClickListener { click() }
            }, LinearLayout.LayoutParams(-1, 0, 1f).apply {
                if (actions.childCount > 0) topMargin = (unit * 5).roundToInt()
            })
        }
        action("切换至 ZPCL 菜单") { select(null, switchMenu = true) }
        action(if (selected == HubMode.ZPCL) "切换至 ${lastNative.label} 键位" else "切换至 ZPCL 键位") {
            select(if (selected == HubMode.ZPCL) lastNative else HubMode.ZPCL)
        }
        // Some Android windows reposition popups. Check the actual window before
        // making it visible or allowing it to consume any touch events.
        actions.alpha = 0f
        header.isTouchable = false
        if (header.isShowing) header.update(area.left, area.top, area.width(), area.height())
        else {
            header.width = area.width()
            header.height = area.height()
            header.showAtLocation(host, Gravity.TOP or Gravity.LEFT, area.left, area.top)
        }
        androidx.core.view.OneShotPreDrawListener.add(actions) {
            if (closed || paused || !header.isShowing || area != bounds) return@add
            val origin = IntArray(2)
            val position = IntArray(2)
            host.getLocationOnScreen(origin)
            actions.getLocationOnScreen(position)
            val actual = Rect(0, 0, actions.width, actions.height)
            actual.offsetTo(position[0] - origin[0], position[1] - origin[1])
            if (!Rect(area).apply { inset(-2, -2) }.contains(actual)) {
                actions.post { if (area == bounds) header.dismiss() }
            } else {
                activity.editingControls(true)
                actions.alpha = 1f
                header.isTouchable = true
                header.update()
            }
        }
    }

    private var paused = false
    private var closed = false
    private var checking = false
    private var retries = 0
    private val check = Runnable { sample() }
    private val observer = PopupWindow(View(activity), 1, 1, false).apply {
        isOutsideTouchable = true
        animationStyle = 0
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        setTouchInterceptor { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE && !paused && !closed) {
                retries = if (header.isShowing) 3 else 1
                schedule(if (header.isShowing) 80 else 220)
            }
            false
        }
    }

    init {
        host.post {
            if (!closed && host.isAttachedToWindow) {
                observer.showAtLocation(host, Gravity.TOP or Gravity.LEFT, 0, 0)
                resume()
            }
        }
    }

    private fun schedule(delay: Long) {
        host.removeCallbacks(check)
        host.postDelayed(check, delay)
    }

    private fun sample() {
        if (closed || paused || checking || !host.isAttachedToWindow) return
        checking = true
        activity.sampleHubHeader { rect ->
            checking = false
            if (!closed && !paused && host.isAttachedToWindow) {
                if (rect == null) {
                    bounds = null
                    header.dismiss()
                    if (retries > 0) {
                        retries--
                        schedule(350)
                    }
                } else {
                    if (bounds != rect || !header.isShowing) {
                        bounds = rect
                        if (header.isShowing && active != null) render(rect, active!!) else select(null)
                    }
                    retries = 1
                    schedule(240)
                }
            }
        }
    }

    fun pause() {
        paused = true
        host.removeCallbacks(check)
        bounds = null
        header.dismiss()
    }

    fun resume() {
        if (closed) return
        paused = false
        schedule(280)
    }

    fun close() {
        closed = true
        pause()
        observer.dismiss()
    }
}
