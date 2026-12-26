/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 控件编辑器的拖动行为测试。
 *
 * 用户要求「实时更改」：拖动过程中按钮就跟着走（每帧重绘），而不是松手才跳过去。
 * 这里直接驱动 EditorView 的触摸事件，验证：
 *  1. 拖动过程中按钮中心立即变化（不是等 ACTION_UP）；
 *  2. 拖动期间不会触发草稿变更回调；松手后回调一次标记为未保存。
 *     该回调只刷新状态，不写文件；持久化由用户点工具栏「保存」完成。
 */
package dev.zpcl.nextlab.controls

import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp-land")
class EditorDragTest {
    private fun view(layout: ControlLayout): EditorView {
        val v = EditorView(ApplicationProvider.getApplicationContext()) { layout }
        // 给一个确定的画布尺寸，坐标换算才有意义。
        v.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(1280, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(720, android.view.View.MeasureSpec.EXACTLY),
        )
        v.layout(0, 0, 1280, 720)
        return v
    }

    private fun touch(v: EditorView, action: Int, x: Float, y: Float) {
        val e = MotionEvent.obtain(0L, 0L, action, x, y, 0)
        v.onTouchEvent(e)
        e.recycle()
    }

    @Test fun draggingMovesButtonBeforeRelease() {
        val layout = ControlLayout(name = "测试", buttons = mutableListOf(ControlButton()))
        val button = layout.buttons.first()
        button.ax = 0; button.ay = 0; button.ox = 300f; button.oy = 300f; button.w = 80f; button.h = 80f
        val v = view(layout)
        val density = v.resources.displayMetrics.density

        val startX = button.cx(v.width.toFloat(), density)
        val startY = button.cy(v.height.toFloat(), density)

        // 按住按钮中心，拖动超过 4dp 启动阈值。
        touch(v, MotionEvent.ACTION_DOWN, startX, startY)
        touch(v, MotionEvent.ACTION_MOVE, startX + 80f, startY)
        touch(v, MotionEvent.ACTION_MOVE, startX + 80f, startY + 60f)

        // 关键：还没松手，位置就已经变了（实时）。
        val midX = button.cx(v.width.toFloat(), density)
        val midY = button.cy(v.height.toFloat(), density)
        assertTrue("拖动过程中按钮应实时移动，x: $startX -> $midX", midX != startX)
        assertTrue("拖动过程中按钮应实时移动，y: $startY -> $midY", midY != startY)

        touch(v, MotionEvent.ACTION_UP, startX + 80f, startY + 60f)
    }

    @Test fun dragMarksDraftDirtyOnlyOnRelease() {
        val layout = ControlLayout(name = "测试", buttons = mutableListOf(ControlButton()))
        val button = layout.buttons.first()
        button.ax = 0; button.ay = 0; button.ox = 300f; button.oy = 300f; button.w = 80f; button.h = 80f
        val v = view(layout)
        var saves = 0
        v.onChanged = { saves++ }
        val density = v.resources.displayMetrics.density
        val startX = button.cx(v.width.toFloat(), density)
        val startY = button.cy(v.height.toFloat(), density)

        touch(v, MotionEvent.ACTION_DOWN, startX, startY)
        repeat(5) { touch(v, MotionEvent.ACTION_MOVE, startX + 10f * (it + 1), startY) }
        // 拖动期间不触发变更回调；触摸抬起后回调一次，让 Activity 标记草稿未保存。
        assertEquals("拖动过程中不应触发提交回调", 0, saves)

        touch(v, MotionEvent.ACTION_UP, startX + 50f, startY)
        assertEquals("拖动结束只标记一次草稿变化", 1, saves)
        // EditorView 不持有 Context / ControlStore；该回调只是通知草稿变化，
        // 是否写文件由 Activity 的显式「保存」按钮决定。
    }
}
