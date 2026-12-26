// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab.controls

import org.json.JSONObject

/** 保留原布局的参照边与可移动范围百分比。手动移动或改尺寸后才转为本地锚点。 */
data class ImportedBounds(
    val x: Float, val y: Float, val w: Float, val h: Float,
    val widthRef: String, val heightRef: String,
    val column: Int = 0, val row: Int = 0, val gap: Float = -1f,
    val dynamicX: String? = null, val dynamicY: String? = null
) {
    fun apply(b: ControlButton, width: Float, height: Float, density: Float = 1f) {
        fun dimension(value: Float, ref: String) = when (ref) {
            "w" -> width * value
            "h" -> height * value
            else -> value
        }
        val bw = dimension(w, widthRef).coerceIn(1f, width)
        val bh = dimension(h, heightRef).coerceIn(1f, height)
        if (dynamicX != null && dynamicY != null) {
            fun position(expr: String, available: Float) = try {
                PojavPosition(expr, width, height, bw, bh, density).dp().coerceIn(0f, available)
            } catch (_: IllegalArgumentException) { available / 2 }
            b.w = bw
            b.h = bh
            b.place(position(dynamicX, width - bw) + bw/2, position(dynamicY, height - bh) + bh/2, width, height, 1f)
            return
        }
        val factor = if (gap < 0) 1f else (1f - 2f * gap) / 3f
        b.w = bw * factor
        b.h = bh * factor
        b.place((width - bw) * x + bw / 2 + column * (b.w + bw * gap),
            (height - bh) * y + bh / 2 + row * (b.h + bh * gap), width, height, 1f)
    }

    fun json(): JSONObject = JSONObject().put("x", x.toDouble()).put("y", y.toDouble())
        .put("w", w.toDouble()).put("h", h.toDouble()).put("widthRef", widthRef)
        .put("heightRef", heightRef).put("dynamicX", dynamicX).put("dynamicY", dynamicY)
        .put("column", column).put("row", row).put("gap", gap.toDouble())

    companion object {
        fun parse(o: JSONObject): ImportedBounds {
            fun number(key: String) = o.getDouble(key).toFloat().also { require(it.isFinite()) }
            return ImportedBounds(number("x").coerceIn(0f,1f), number("y").coerceIn(0f,1f),
                number("w"), number("h"), o.getString("widthRef"), o.getString("heightRef"),
                o.optInt("column").coerceIn(-1,1), o.optInt("row").coerceIn(-1,1), number("gap").coerceIn(-1f,.45f),
                o.optString("dynamicX").ifBlank { null }, o.optString("dynamicY").ifBlank { null })
        }
    }
}

/** 宽屏预设在窄屏上可能相互覆盖。只平移同层同行的等大按键，保留靠屏幕边缘的一端。 */
internal fun separateImportedRows(buttons: List<ControlButton>, width: Float) {
    val rows = buttons.filter { b ->
        b.importedBounds?.dynamicX == null && b.importedBounds?.gap == -1f && b.action != ActionType.STICK
    }.groupBy { Triple(it.group, it.importedBounds!!.y, it.w to it.h) }
    for (row in rows.values) {
        if (row.size < 2) continue
        val sorted = row.sortedBy { it.cx(width, 1f) }
        val w = sorted.first().w
        var start = 0
        while (start < sorted.lastIndex) {
            val first = sorted[start].cx(width, 1f)
            var end = start
            while (end < sorted.lastIndex) {
                val a = sorted[end]
                val b = sorted[end + 1]
                val distance = b.cx(width, 1f) - a.cx(width, 1f)
                // 重合按钮、分场景复用的按键不拆开。
                if (distance < w * .5f || distance >= w ||
                    (a.visibility != Visibility.ALWAYS && b.visibility != Visibility.ALWAYS && a.visibility != b.visibility)) break
                end++
            }
            if (end > start) {
                val last = sorted[end].cx(width, 1f)
                val step = w + 1f
                val origin = if (first + last > width) last - step * (end - start) else first
                val left = if (start == 0) w / 2 else sorted[start-1].cx(width,1f) + w
                val right = if (end == sorted.lastIndex) width - w / 2 else sorted[end+1].cx(width,1f) - w
                if (origin >= left && origin + step * (end-start) <= right) {
                    for (i in start..end) {
                        val b = sorted[i]
                        b.ox += origin + step * (i-start) - b.cx(width, 1f)
                    }
                }
            }
            start = end + 1
        }
    }
}
