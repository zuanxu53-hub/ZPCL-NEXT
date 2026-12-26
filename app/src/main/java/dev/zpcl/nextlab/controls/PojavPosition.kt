// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab.controls

/** Pojav positions are top-left pixels, recomputed only when the viewport changes. */
internal class PojavPosition(
    private val source: String, private val screenW: Float, private val screenH: Float,
    private val w: Float, private val h: Float, private val density: Float
) {
    private var index = 0

    fun dp(): Float {
        require(source.length <= 512)
        val result = sum(0) / density
        require(result.isFinite() && index == source.length)
        return result
    }

    private fun eat(c: Char): Boolean {
        while (source.getOrNull(index)?.isWhitespace() == true) index++
        if (source.getOrNull(index) != c) return false
        index++
        return true
    }

    private fun sum(depth: Int): Float {
        var value = product(depth)
        while (true) when {
            eat('+') -> value += product(depth)
            eat('-') -> value -= product(depth)
            else -> return value
        }
    }

    private fun product(depth: Int): Float {
        var value = atom(depth)
        while (true) when {
            eat('*') -> value *= atom(depth)
            eat('/') -> value /= atom(depth)
            else -> return value
        }
    }

    private fun atom(depth: Int): Float {
        require(depth <= 24)
        if (eat('-')) return -atom(depth + 1)
        if (eat('+')) return atom(depth + 1)
        if (eat('$')) {
            require(eat('{'))
            val end = source.indexOf('}', index)
            require(end > index)
            val key = source.substring(index, end)
            index = end + 1
            return when (key) {
                "left", "top" -> 0f
                "right" -> (screenW - w) * density
                "bottom" -> (screenH - h) * density
                "width" -> w * density
                "height" -> h * density
                "screen_width" -> screenW * density
                "screen_height" -> screenH * density
                "margin" -> (2f * density).toInt().toFloat()
                "preferred_scale" -> 100f
                else -> throw IllegalArgumentException()
            }
        }
        val start = index
        while (source.getOrNull(index)?.isLetter() == true) index++
        val function = source.substring(start, index)
        if (eat('(')) {
            val value = sum(depth + 1)
            require(eat(')'))
            return when (function) {
                "" -> value
                "px" -> value * density
                "dp" -> value / density
                else -> throw IllegalArgumentException()
            }
        }
        require(function.isEmpty())
        val result = number.matchAt(source, index) ?: throw IllegalArgumentException()
        index += result.value.length
        return result.value.toFloat()
    }

    companion object {
        private val number = Regex("""(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[Ee][+-]?[0-9]+)?""")
    }
}
