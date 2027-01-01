// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.graphics.Color
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.roundToInt

/** Starling 0.9.3 draws the hub into the game surface, without an Android view hierarchy. */
internal object StarlingHeader {
    // Accept only the empty strip under Advanced in the native navigation rail.
    fun detect(pixels: IntArray, width: Int, height: Int): Rect? {
        fun distance(a: Int, b: Int) = maxOf(abs(Color.red(a) - Color.red(b)),
            abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b)))
        val center = width / 2
        for (y in 1 until height) {
            val row = y * width
            val bg = pixels[row + center]
            if (distance(bg, pixels[row + center - width / 7]) > 4 ||
                distance(bg, pixels[row + center + width / 7]) > 4) continue
            var left = center
            var right = center
            while (left > 0 && distance(bg, pixels[row + left - 1]) <= 4) left--
            while (right < width - 1 && distance(bg, pixels[row + right + 1]) <= 4) right++
            if (left < 1 || right == width - 1 || right - left < width / 3) continue
            val scale = (right - left + 1) / 605f
            val top = y - 43 * scale
            if (top < 0 || top + 326 * scale >= height) continue
            fun pixel(x: Int, dy: Int): Int {
                val i = left + (x * scale).roundToInt()
                val j = (top + dy * scale).roundToInt()
                return pixels[j * width + i]
            }
            if (listOf(310, 330, 395, 525).any { distance(bg, pixel(it, 5)) > 6 }) continue
            // Both the app icon and active control system use the selected surface.
            val tile = pixel(16, 23)
            if (distance(bg, tile) < 9 || distance(tile, pixel(426, 17)) > 14) continue
            if (distance(bg, pixel(540, 17)) < 4) continue
            fun hasText(x: IntRange, ys: IntRange): Boolean {
                var hits = 0
                for (j in ys step 2) for (i in x step 2) {
                    if (distance(bg, pixel(i, j)) > 55 && ++hits >= 5) return true
                }
                return false
            }
            if (!hasText(51..180, 9..30) || !hasText(546..587, 16..32)) continue
            if (!hasText(37..110, 216..238)) continue
            val rail = pixel(25, 262)
            if (distance(rail, bg) > 16) continue
            // Reject reduced-height panels and other tabs/widgets occupying the slot.
            if ((252..324 step 2).any { dy ->
                    (10..136 step 2).any { x -> distance(rail, pixel(x, dy)) > 6 }
                }) continue
            if ((252..324 step 8).count { dy ->
                    (142..152).any { x -> Color.blue(pixel(x, dy)) > Color.blue(rail) + 6 }
                } < 6) continue
            return Rect(left + (10 * scale).roundToInt(), (top + 253 * scale).roundToInt(),
                left + (136 * scale).roundToInt(), (top + 323 * scale).roundToInt())
        }
        return null
    }
}
