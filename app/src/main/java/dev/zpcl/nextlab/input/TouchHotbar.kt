// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.graphics.Rect
import android.view.View
import android.view.ViewConfiguration
import dev.zpcl.nextlab.controls.Keys
import java.io.File
import org.json.JSONObject
import kotlin.math.roundToInt

internal data class HotbarSettings(
    val enabled: Boolean = true, val custom: Boolean = false,
    val width: Int = 500, val height: Int = 100,
    val swap: Boolean = true, val drop: Boolean = true, val delay: Int = 300
) {
    fun json() = JSONObject().put("enabled",enabled).put("custom",custom)
        .put("width",width).put("height",height).put("swap",swap).put("drop",drop).put("delay",delay)
    companion object {
        fun read(o: JSONObject?) = if (o == null) HotbarSettings() else HotbarSettings(
            o.optBoolean("enabled",true),o.optBoolean("custom",false),
            o.optInt("width",500).coerceIn(0,1000),o.optInt("height",100).coerceIn(0,1000),
            o.optBoolean("swap",true),o.optBoolean("drop",true),o.optInt("delay",300).coerceIn(100,1000))
    }

    fun bounds(w: Int, h: Int, frame: IntArray, gui: Int): Rect {
        val rw = frame[0].takeIf { it > 0 } ?: w
        val rh = frame[1].takeIf { it > 0 } ?: h
        if (!enabled || w <= 0 || h <= 0) return Rect()
        val scale = minOf(rw/320, rh/240, if (gui > 0) gui else Int.MAX_VALUE).coerceAtLeast(1)
        val bw = (if (custom) w * width / 1000f else 180f * scale * w / rw).roundToInt().coerceAtMost(w)
        val bh = (if (custom) h * height / 1000f else 20f * scale * h / rh).roundToInt().coerceAtMost(h)
        val left = (w-bw)/2
        return Rect(left,h-bh,left+bw,h)
    }
}

internal class HotbarOptions(val scale: Int = 0, val scans: IntArray = intArrayOf(30,31,32,33,34,35,36,37,38,9,20)) {
    companion object {
        fun read(file: File): HotbarOptions {
            val defaults = HotbarOptions()
            if (!file.isFile || file.length() > 2_000_000) return defaults
            val bindings = (1..9).map { "key_key.hotbar.$it" } + listOf("key_key.swapOffhand","key_key.drop")
            return runCatching {
                val opts = file.useLines { lines -> lines.filter { it.startsWith("guiScale:") || it.startsWith("key_key.") }
                    .associate { it.substringBefore(':') to it.substringAfter(':').substringBefore(':').trim() } }
                val scans = defaults.scans.copyOf()
                bindings.forEachIndexed { i, name ->
                    val key = opts[name] ?: return@forEachIndexed
                    val label = key.removePrefix("key.keyboard.")
                    scans[i] = when {
                        label == "space" -> 44
                        label == "unknown" || key == "0" -> 0
                        key.startsWith("key.keyboard.") -> Keys.byName(label.uppercase())?.scancode ?: 0
                        key.toIntOrNull() in 2..10 -> key.toInt()+28
                        key == "16" -> 20
                        key == "33" -> 9
                        else -> 0
                    }
                }
                HotbarOptions(opts["guiScale"]?.toIntOrNull() ?: 0, scans)
            }.getOrDefault(defaults)
        }
    }
}

internal class TouchHotbar(private val view: View, private val active: () -> Boolean,
                           private val fire: (Int) -> Boolean) {
    private val slop = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
    private var pointer = -1
    private var current = -1
    private var previous = -1
    private var lastUp = 0L
    private var x0 = 0f
    private var y0 = 0f
    private var tap = false
    private var double = false
    private var area = Rect()
    private val discard = Runnable {
        if (pointer >= 0 && tap && active()) {
            tap = false
            previous = -1
            fire(10)
        }
    }

    private fun slot(x: Float,y: Float) =
        if (x >= area.left && x < area.right && y >= area.top && y < area.bottom)
            ((x-area.left)*9/area.width()).toInt().coerceIn(0,8) else -1

    fun down(id: Int,x: Float,y: Float,time: Long,bounds: Rect,options: HotbarSettings): Boolean {
        if (pointer >= 0 || !options.enabled || !active()) return false
        area = bounds
        val index = slot(x,y)
        if (index < 0) { previous = -1; return false }
        pointer = id
        current = index
        x0 = x; y0 = y
        tap = true
        double = options.swap && previous == index && time-lastUp in 0L..ViewConfiguration.getDoubleTapTimeout().toLong()
        previous = -1
        if (!fire(index)) tap = false
        if (tap && options.drop) view.postDelayed(discard,options.delay.toLong())
        return true
    }

    fun move(id: Int,x: Float,y: Float): Boolean {
        if (id != pointer) return false
        val next = slot(x,y)
        if (next != current || (x-x0)*(x-x0)+(y-y0)*(y-y0) > slop*slop) {
            tap = false
            view.removeCallbacks(discard)
        }
        if (next >= 0 && next != current && active()) {
            current = next
            fire(next)
        }
        return true
    }

    fun up(id: Int,x: Float,y: Float,time: Long): Boolean {
        if (!move(id,x,y)) return false
        view.removeCallbacks(discard)
        if (tap && active()) {
            if (double) fire(9) else { previous = current; lastUp = time }
        }
        pointer = -1
        return true
    }

    fun reset() {
        view.removeCallbacks(discard)
        pointer = -1
        previous = -1
    }
}
