// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.PopupWindow
import android.widget.Toast
import dev.zpcl.nextlab.controls.LauncherEvent
import java.io.File

/** NativeActivity 直接读取自己的输入队列。只拦截按钮区域，让其余触摸仍到达游戏。 */
internal class RustTouchOverlay(
    private val host: RustGameActivity,
    endpoint: File,
    private val menu: () -> Unit
) {
    private val app = host.applicationContext
    private val input = RustGameInput(endpoint) {
        host.runOnUiThread {
            if (!host.isFinishing && !host.isDestroyed)
                Toast.makeText(host, "Rust 输入连接尚未就绪，请检查游戏日志。", Toast.LENGTH_LONG).show()
        }
    }
    private val controls = GameTouchControls(app).apply {
        input = this@RustTouchOverlay.input
        setup = ControlSetup.read(app).copy(hideMouse = true)
        onLauncher = { event ->
            when (event) {
                LauncherEvent.MENU -> post { menu() }
                LauncherEvent.IME -> host.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    .showSoftInput(host.window.decorView, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                LauncherEvent.MOUSE_MODE -> post { menu() }
            }
        }
    }
    private val surface = PopupWindow(controls, -1, -1, false).apply {
        isTouchable = Build.VERSION.SDK_INT >= 33
        isSplitTouchEnabled = true
        animationStyle = 0
    }
    private val legacy = mutableMapOf<Rect, PopupWindow>()
    private var regions: List<Rect>? = null
    private var disposed = false
    private var editing = false

    init {
        refresh()
        controls.viewTreeObserver.addOnPreDrawListener {
            val next = controls.visibleButtonBounds()
            if (next != regions) {
                if (Build.VERSION.SDK_INT >= 33) {
                    val region = Region()
                    next.forEach { region.union(it) }
                    val surfaceControl = controls.rootSurfaceControl ?: return@addOnPreDrawListener true
                    surfaceControl.setTouchableRegion(region)
                } else {
                    controls.post { if (!disposed && !editing) updateLegacy(next) }
                }
                regions = next
            }
            true
        }
        surface.showAtLocation(host.window.decorView, Gravity.TOP or Gravity.LEFT, 0, 0)
    }

    fun editing(value: Boolean) {
        editing = value
        if (value) {
            release()
            if (Build.VERSION.SDK_INT < 33) updateLegacy(emptyList())
        }
        regions = null
        controls.visibility = if (value) View.INVISIBLE else View.VISIBLE
        controls.invalidate()
    }

    fun applyLive(settings: RustLiveSettings) {
        if (settings.swap != input.live.swap) release()
        input.live = settings
        controls.buttonScale = settings.size
    }

    fun refresh() {
        val updated = ControlSetup.read(app).copy(hideMouse = true)
        if (controls.setup != updated) controls.setup = updated
        controls.reloadIfChanged()
    }

    // Android 8–12 没有 setTouchableRegion，透明子窗口分别接收各按键的触摸。
    private fun updateLegacy(next: List<Rect>) {
        (legacy.keys - next.toSet()).forEach { legacy.remove(it)?.dismiss() }
        for (rect in next) legacy.getOrPut(rect) {
            val target = View(host).apply {
                setOnTouchListener { _, event ->
                    val copy = MotionEvent.obtain(event)
                    try {
                        copy.offsetLocation(rect.left.toFloat(), rect.top.toFloat())
                        controls.onTouchEvent(copy)
                    } finally { copy.recycle() }
                }
            }
            PopupWindow(target, rect.width(), rect.height(), false).apply {
                isSplitTouchEnabled = true
                animationStyle = 0
                showAtLocation(host.window.decorView, Gravity.TOP or Gravity.LEFT, rect.left, rect.top)
            }
        }
    }

    fun release() = controls.releaseAll()
    fun close() {
        disposed = true
        release()
        legacy.values.forEach { it.dismiss() }
        legacy.clear()
        surface.dismiss()
        input.close()
    }
}
