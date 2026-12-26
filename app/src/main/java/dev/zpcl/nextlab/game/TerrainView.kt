package dev.zpcl.nextlab

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import kotlin.math.ceil
import kotlin.math.min

/** 原创装饰插图，只使用画布，不加载位图，也不参与无障碍导航。 */
internal class TerrainView(context: Context) : View(context) {
    private val ink = Paint()
    private val distant = intArrayOf(63, 60, 57, 49, 44, 39, 42, 48, 51, 56, 59, 54, 50, 45, 48, 55, 59, 62)
    private val middle = intArrayOf(75, 71, 68, 63, 64, 68, 73, 76, 70, 66, 60, 55, 59, 63, 68, 74)
    private val near = intArrayOf(79, 79, 83, 87, 87, 91, 95, 95, 92, 89, 89, 84, 80, 80, 74, 70, 70, 74)

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        canvas.drawColor(0xff244638.toInt())
        // 按高度等比缩放；宽屏只延展风景，不拉伸方形像素。
        val unit = height / 104f
        val w = width / unit
        val checkpoint = canvas.save()
        canvas.scale(unit, unit)
        ink.color = 0xff345646.toInt()
        var x = 12f
        while (x < w) {
            for (y in 12..56 step 11) canvas.drawRect(x, y.toFloat(), x + 1, y + 1f, ink)
            x += 11f
        }
        val sun = (w * .76f).toInt().toFloat()
        ink.color = 0xffdbeda3.toInt()
        canvas.drawRect(sun - 7, 21f, sun + 7, 35f, ink)
        ridge(canvas, w, distant, 12, 0xff527362.toInt())
        ridge(canvas, w, middle, 10, 0xff79947a.toInt())
        ridge(canvas, w, near, 8, 0xff355846.toInt())
        for (i in 0 until ceil(w / 8).toInt()) {
            val top = near[i % near.size].toFloat()
            x = i * 8f
            ink.color = 0xffadc785.toInt()
            canvas.drawRect(x, top, min(w, x + 8), top + 2f, ink)
            if (i % near.size == 15 || i % near.size == 2) pine(canvas, x + 3, top)
            if (i % 4 == 1) {
                ink.color = 0xff597763.toInt()
                canvas.drawRect(x + 1, top + 6, x + 4, top + 7, ink)
            }
        }
        canvas.restoreToCount(checkpoint)
    }

    private fun ridge(canvas: Canvas, w: Float, heights: IntArray, step: Int, color: Int) {
        ink.color = color
        for (i in 0 until ceil(w / step).toInt()) {
            val x = (i * step).toFloat()
            canvas.drawRect(x, heights[i % heights.size].toFloat(), min(w, x + step), 104f, ink)
        }
    }

    private fun pine(canvas: Canvas, x: Float, base: Float) {
        ink.color = 0xff355846.toInt()
        canvas.drawRect(x - 1, base - 14, x + 1, base, ink)
        canvas.drawRect(x - 3, base - 11, x + 3, base - 7, ink)
        canvas.drawRect(x - 5, base - 7, x + 5, base - 3, ink)
    }
}
