// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab.controls

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.*

internal class Stick {
    var x = 0f
    var y = 0f
    var active = emptyList<Int>()
    var forwardLocked = false
        private set

    fun move(b: ControlButton, dx: Float, dy: Float, send: (Int, Boolean) -> Unit) {
        val length = hypot(dx, dy)
        x = dx / maxOf(1f, length)
        y = dy / maxOf(1f, length)
        val direction = if (length <= b.deadZone / 100f) -1 else
            ((atan2(dy, dx) * 4 / PI).roundToInt() + 8) % 8
        val keys = b.stickKeys.getOrNull(direction).orEmpty()
        val threshold = b.stickLockThreshold
        forwardLocked = direction == 6 && keys.isNotEmpty() && threshold != null && dy < -1f - threshold
        val next = if (forwardLocked) (keys + b.stickLockKeys).distinct() else keys
        if (next == active) return
        for (scan in active.asReversed()) if (scan !in next) send(scan, false)
        for (scan in next) if (scan !in active) send(scan, true)
        active = next
    }

    companion object {
        // 从右方开始，按顺时针方向保存八个方向。
        val defaults = listOf(listOf(7),listOf(22,7),listOf(22),listOf(22,4),listOf(4),listOf(26,4),listOf(26),listOf(26,7))

        // 用固定尺寸绘制，画笔和方向标只在首次显示时创建。
        private val skin by lazy { StickSkin() }

        fun draw(c: Canvas, r: RectF, paint: Paint, b: ControlButton, stick: Stick?) {
            skin.draw(c, r, paint, b, stick)
        }
    }
}

private class StickSkin {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val arrow = Path().apply {
        moveTo(-8f,-71f)
        lineTo(0f,-79f)
        lineTo(8f,-71f)
    }

    fun draw(c: Canvas, r: RectF, fill: Paint, b: ControlButton, stick: Stick?) {
        val scale = min(r.width(), r.height()) / 200f
        if (scale <= 0f) return
        val dx = stick?.x ?: 0f
        val dy = stick?.y ?: 0f
        val active = stick != null && stick.active.isNotEmpty()
        val baseAlpha = (fill.alpha * 0.62f).roundToInt()
        val ink = b.textColor and 0xffffff
        val accent = 0xff2988fa.toInt()
        val save = c.save()
        c.translate(r.centerX(), r.centerY())
        c.scale(scale, scale)
        with(brush) {
            style = Paint.Style.FILL
            color = (fill.color and 0xffffff) or (baseAlpha shl 24)
            c.drawCircle(0f, 0f, 98f, this)
            style = Paint.Style.STROKE
            strokeWidth = 4.5f
            repeat(4) {
                color = ink or 0xc5000000.toInt()
                c.drawPath(arrow, this)
                c.rotate(90f)
            }
            if (active) {
                val angle = atan2(dy, dx) * 180f / PI.toFloat()
                strokeWidth = 5f
                color = accent
                c.drawArc(-94f,-94f,94f,94f,angle-21f,42f,false,this)
            }

            style = Paint.Style.FILL
            color = ink or 0xff000000.toInt()
            c.drawCircle(dx * 51f, dy * 51f, 35f, this)
        }
        c.restoreToCount(save)
    }
}
