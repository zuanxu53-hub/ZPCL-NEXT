package dev.zpcl.nextlab

internal fun landscapeBuffer(width: Int, height: Int, scale: Float): Pair<Int, Int> =
    (maxOf(width, height) * scale).toInt().coerceAtLeast(1) to
        (minOf(width, height) * scale).toInt().coerceAtLeast(1)
