// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

/** Main-thread state for the game cover only. Resource preparation still requires its own marker. */
internal class RustRevealGate {
    private var images = 0
    private var rendererAt = -1L

    fun frame(game: Boolean) {
        images = if (game) minOf(2, images + 1) else 0
    }

    fun ready(now: Long, handoff: Boolean, renderer: Boolean, firstFrameAt: Long): Boolean {
        if (handoff || images >= 2) return true
        if (renderer && rendererAt < 0) rendererAt = now
        // Allow the engine to replace its console. PixelCopy can fail on some Vulkan drivers.
        return (rendererAt >= 0 && now - rendererAt >= 3000) ||
            (firstFrameAt >= 0 && now - firstFrameAt >= 20_000)
    }

    companion object {
        // Black console, sparse white log lines or a flat clear colour are not game artwork.
        fun gameImage(pixels: IntArray): Boolean {
            if (pixels.isEmpty()) return false
            var lit = 0
            var low = 255
            var high = 0
            for (pixel in pixels) {
                val brightness = maxOf(pixel ushr 16 and 255, pixel ushr 8 and 255, pixel and 255)
                if (brightness >= 40) lit++
                low = minOf(low, brightness)
                high = maxOf(high, brightness)
            }
            return lit * 3 >= pixels.size && high - low >= 30
        }
    }
}
