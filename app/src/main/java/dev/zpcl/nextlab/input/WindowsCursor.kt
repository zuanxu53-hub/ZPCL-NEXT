// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class CursorTrack<T>(val frames: List<T>, val sequence: IntArray, val ends: LongArray) {
    fun step(ms: Long): Int {
        val pos = ends.binarySearch(ms % ends.last())
        return if (pos < 0) pos.inv() else pos + 1
    }
    fun remaining(ms: Long) = ends[step(ms)] - ms % ends.last()
}

/** RIFF ACON 时间以 1/60 秒计。每个 icon 都是独立的 CUR / ICO 容器。 */
internal object WindowsCursor {
    fun matches(bytes: ByteArray) = bytes.size >= 4 &&
        (bytes.decodeToString(0, 4) == "RIFF" && bytes.size >= 12 && bytes.decodeToString(8, 12) == "ACON" ||
            bytes[0].toInt() == 0 && bytes[1].toInt() == 0 && bytes[2].toInt() in 1..2 && bytes[3].toInt() == 0)

    private fun ByteBuffer.u(i: Int) = get(i).toInt() and 255
    private fun ByteBuffer.word(i: Int) = getShort(i).toInt() and 65535
    private fun ByteBuffer.sliceAt(i: Int, n: Int): ByteBuffer {
        require(i >= 0 && n in 0..limit() - i)
        return duplicate().apply { position(i); limit(i + n) }.slice().order(ByteOrder.LITTLE_ENDIAN)
    }

    fun <T> decode(bytes: ByteArray, targetPx: Int = 96, frame: (Int, Int, Int?, Int?, IntArray?, ByteArray?) -> T): CursorTrack<T> {
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val icons = mutableListOf<ByteBuffer>()
        var header: ByteBuffer? = null
        var rate: ByteBuffer? = null
        var seq: ByteBuffer? = null
        fun chunks(b: ByteBuffer, frames: Boolean) {
            var i = 0
            while (i < b.limit()) {
                val size = b.getInt(i + 4)
                val part = b.sliceAt(i + 8, size)
                when (b.getInt(i)) {
                    0x5453494c -> if (!frames && part.getInt(0) == 0x6d617266) chunks(part.sliceAt(4, size - 4), true)
                    0x6e6f6369 -> if (frames) {
                        require(icons.size < 512)
                        icons.add(part)
                    }
                    0x68696e61 -> header = part
                    0x65746172 -> rate = part
                    0x20716573 -> seq = part
                }
                i += 8 + size + (size and 1)
            }
        }
        if (data.getInt(0) == 0x46464952) {
            require(data.getInt(8) == 0x4e4f4341)
            // 部分编辑器将整个文件长度写入 RIFF，而非去掉 8 字节头的长度。
            val declared = data.getInt(4)
            val payload = if (declared == bytes.size) declared - 12 else declared - 4
            chunks(data.sliceAt(12, payload), false)
            require(header?.getInt(4) == icons.size && icons.isNotEmpty())
        } else icons.add(data)
        val steps = header?.getInt(8) ?: 1
        require(steps in 1..8192)
        val order = IntArray(steps) { i ->
            (seq?.getInt(i * 4) ?: (i % icons.size)).also { require(it in icons.indices) }
        }
        var ticks = 0L
        val ends = LongArray(steps) { i ->
            ticks += (rate?.getInt(i * 4) ?: header?.getInt(28) ?: 6).coerceIn(1, 36000)
            (ticks * 1000 + 30) / 60
        }
        var pixels = 0
        val decoded = icons.map { icon ->
            val cur = icon.word(2) == 2
            require(icon.word(0) == 0 && icon.word(2) in 1..2)
            val count = icon.word(4)
            require(count in 1..256 && icon.limit() >= 6 + 16 * count)
            fun dim(i: Int) = icon.u(i).let { if (it == 0) 256 else it }
            // 优先原生尺寸，其次取足够大的最小图层，避免放大小图或把大图过度缩小。
            val entry = (0 until count).map { 6 + 16 * it }.minBy {
                val side = maxOf(dim(it), dim(it + 1))
                if (side >= targetPx) side else 512 - side
            }
            val w = dim(entry)
            val h = dim(entry + 1)
            pixels += w * h
            require(pixels <= 1_500_000) { "动画解码后过大，请使用较小的指针。" }
            val x = if (cur) icon.word(entry + 4).coerceAtMost(w - 1) else null
            val y = if (cur) icon.word(entry + 6).coerceAtMost(h - 1) else null
            val b = icon.sliceAt(icon.getInt(entry + 12), icon.getInt(entry + 8))
            if (b.getInt(0) == 0x474e5089) {
                require(Integer.reverseBytes(b.getInt(16)) == w && Integer.reverseBytes(b.getInt(20)) == h)
                frame(w, h, x, y, null, ByteArray(b.limit()).also { b.get(it) })
            } else frame(w, h, x, y, dib(b, w, h), null)
        }
        return CursorTrack(decoded, order, ends)
    }

    private fun dib(b: ByteBuffer, w: Int, h: Int): IntArray {
        val header = b.getInt(0)
        val depth = b.word(14)
        require(header in 40..124 && b.getInt(4) == w && kotlin.math.abs(b.getInt(8)) in listOf(h, h * 2))
        require(depth in listOf(1, 4, 8, 24, 32) && b.getInt(16) == 0) { "暂不支持此指针的位图格式。" }
        val colors = if (depth <= 8) b.getInt(32).let { if (it == 0) 1 shl depth else it } else 0
        require(colors in 0..256)
        val start = header + colors * 4
        val stride = (w * depth + 31) / 32 * 4
        val mask = start + stride * h
        val maskStride = (w + 31) / 32 * 4
        require(mask <= b.limit())
        val bottomUp = b.getInt(8) > 0
        val argb = IntArray(w * h)
        var alpha = false
        for (y in 0 until h) {
            val row = start + (if (bottomUp) h - 1 - y else y) * stride
            for (x in 0 until w) {
                val color = when (depth) {
                    32 -> b.getInt(row + 4 * x).also { if (it ushr 24 != 0) alpha = true }
                    24 -> {
                        val p = row + 3 * x
                        b.u(p) or (b.u(p + 1) shl 8) or (b.u(p + 2) shl 16)
                    }
                    else -> {
                        val bit = x * depth
                        val index = (b.u(row + bit / 8) shr (8 - depth - bit % 8)) and ((1 shl depth) - 1)
                        require(index < colors)
                        b.getInt(header + index * 4)
                    }
                }
                argb[y * w + x] = color
            }
        }
        if (!alpha) for (i in argb.indices) {
            val row = if (bottomUp) h - 1 - i / w else i / w
            val x = i % w
            val transparent = mask + maskStride * h <= b.limit() &&
                (b.u(mask + row * maskStride + x / 8) and (128 shr (x % 8))) != 0
            argb[i] = if (transparent) 0 else argb[i] or -0x1000000
        }
        return argb
    }
}
