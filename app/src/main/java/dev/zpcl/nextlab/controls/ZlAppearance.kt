// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab.controls

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import org.json.JSONObject

/** Keep visual overrides separate from the editable base colours and geometry. */
class ZlAppearance(source: JSONObject) {
    private val values = JSONObject()
    init {
        for (key in listOf("alpha", "pressedAlpha", "contentColor", "pressedContentColor",
            "borderColor", "pressedBorderColor", "borderWidth", "pressedBorderWidth", "pressedFontSize")) {
            (source.opt(key) as? Number)?.let { values.put(key, it) }
        }
    }
    fun json() = values
    val alpha = values.optDouble("alpha", 1.0).coerceIn(0.0, 1.0).toFloat()
    val pressedAlpha = values.optDouble("pressedAlpha", alpha.toDouble()).coerceIn(0.0, 1.0).toFloat()
    val textAlpha = values.optLong("contentColor", -1).toInt() ushr 24
    val pressedText = if (values.has("pressedContentColor")) values.optLong("pressedContentColor").toInt() else null
    val pressedSize = values.optInt("pressedFontSize").coerceIn(0, 64)
    val border = values.optLong("borderColor", 0).toInt()
    val pressedBorder = values.optLong("pressedBorderColor", border.toLong()).toInt()
    val width = values.optDouble("borderWidth", 0.0).coerceIn(0.0, 32.0).toFloat()
    val pressedWidth = values.optDouble("pressedBorderWidth", width.toDouble()).coerceIn(0.0, 32.0).toFloat()
}

internal fun ControlButton.drawControlFace(canvas: Canvas, r: RectF, shape: Path, fill: Paint,
                                          textPaint: Paint, down: Boolean, dp: Float) {
    val style = zlStyle
    val alpha = (if (down) style?.pressedAlpha else style?.alpha) ?: 1f
    fill.alpha = (fill.alpha * alpha).toInt()
    canvas.drawPath(shape, fill)
    if (style != null) {
        val width = (if (down) style.pressedWidth else style.width) * dp
        if (width > 0f) {
            canvas.save()
            canvas.clipPath(shape)
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = 2 * width
            fill.color = if (down) style.pressedBorder else style.border
            fill.alpha = (fill.alpha * alpha).toInt()
            canvas.drawPath(shape, fill)
            fill.style = Paint.Style.FILL
            canvas.restore()
        }
    }
    if (label.isEmpty()) return
    val pressed = style?.takeIf { down }
    textPaint.color = pressed?.pressedText ?: (((style?.textAlpha ?: 242) shl 24) or (textColor and 0xffffff))
    textPaint.alpha = (textPaint.alpha * alpha).toInt()
    if (textPaint.alpha == 0) return
    textPaint.textSize = (pressed?.pressedSize?.takeIf { it > 0 } ?: fontSize) * dp
    val center = r.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
    if ('\n' !in label && style == null) {
        canvas.drawText(label, r.centerX(), center, textPaint)
        return
    }
    canvas.save()
    canvas.clipRect(r)
    val step = textPaint.fontSpacing
    var baseline = center - label.count { it == '\n' } * step / 2
    var start = 0
    while (start < label.length) {
        val end = label.indexOf('\n', start).let { if (it < 0) label.length else it }
        canvas.drawText(label, start, end, r.centerX(), baseline, textPaint)
        baseline += step
        start = end + 1
    }
    canvas.restore()
}
