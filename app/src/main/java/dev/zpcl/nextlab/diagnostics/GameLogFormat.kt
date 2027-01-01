// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object GameLogFormat {
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
    private val ansi = Regex("""\u001B\[[0-?]*[ -/]*[@-~]""")
    private val controls = Regex("""[\x00-\x08\x0B\x0C\x0E-\x1F\x7F]""")

    // 只列出诊断所需的字段。启动参数、玩家名、登录凭据和服务器地址均不属于配置摘要。
    fun configuration(
        device: String, os: String, hardware: String, ram: LaunchSettings.Ram?,
        version: String, heapMiB: Int, options: LaunchOptions?
    ): List<String> = buildList {
        add("Device: $device | $os")
        add("Hardware: $hardware")
        ram?.let { add("RAM: ${it.totalMiB} MiB total, ${it.totalMiB - it.usedMiB} MiB available") }
        add("Game memory: $heapMiB MiB (-Xmx${heapMiB}M)")
        options?.let {
            add("Renderer: ${it.renderer.label} (${it.renderer.library})")
            add("Render scale: ${Math.round(it.scale * 100)}% | Fullscreen: ${it.fullscreen} | Sustained performance: ${it.sustainedPerformance}")
        }
        add("ZPCL NEXT: Preparing Minecraft Java Edition, version $version")
    }

    fun displayOutput(text: String): String {
        val limit = 28_000
        if (text.length <= limit) return text
        val head = text.take(2048).substringBeforeLast('\n', "")
        if ("[ZPCL Launcher/INFO]: Device:" !in head) return text.takeLast(limit)
        val gap = "\n…（中间日志已省略）…\n"
        return head + gap + text.takeLast(limit - head.length - gap.length).substringAfter('\n')
    }

    // 仅给启动器实际产生的事件加时间和级别。Minecraft、加载器和堆栈沿用原格式。
    fun event(message: String, level: String = "INFO", time: LocalTime = LocalTime.now()): String =
        "[${time.format(clock)}] [ZPCL Launcher/$level]: " + message.removePrefix("[Launcher] ")

    // UI 保留完整提示。日志只记异常类型与首行原因，避免附带整段中文操作说明。
    fun failure(operation: String, error: Throwable, secrets: Collection<String> = emptyList()): String {
        val reason = redactGameDiagnostics(error.message.orEmpty().lineSequence().first(), secrets).substringBefore('。').trim()
        val limit = if (reason.any { it in '\u3400'..'\u9fff' }) 64 else 240
        val detail = if (reason.length > limit) reason.take(limit) + "…" else reason
        return "$operation failed (${error.javaClass.simpleName})" + if (detail.isEmpty()) "" else ": $detail"
    }

    fun plain(text: String): String =
        controls.replace(ansi.replace(text.removePrefix("\uFEFF"), ""), "")

    const val LOCAL_BYTES = 2 * 1024 * 1024
    const val SHARE_BYTES = 20 * 1024 * 1024

    // 本地诊断限制内存，优先保留启动环境和末尾的崩溃堆栈，截断处按整行切分。
    fun preview(file: File, limit: Int = LOCAL_BYTES): String = RandomAccessFile(file, "r").use { input ->
        fun read(size: Int) = ByteArray(size).also(input::readFully).toString(Charsets.UTF_8)
        val length = input.length()
        if (length <= limit) return@use read(length.toInt())
        val head = limit / 8
        val prefix = read(head).substringBeforeLast('\n', "")
        input.seek(length - (limit - head))
        val suffix = read(limit - head).substringAfter('\n', "")
        "$prefix\n…（本地预览省略部分日志）…\n$suffix"
    }
}

/** 较大的日志仅在用户选择分享后读全文，游戏重新启动后不可误传新一轮日志。 */
internal class FullGameOutput(private val file: File, private val nativeOutput: String) {
    private val size = file.length()
    private val modified = file.lastModified()

    val sharePreview = size + nativeOutput.toByteArray().size > GameLogFormat.SHARE_BYTES

    fun readChunks(consume: (String) -> Unit) {
        fun verify() {
            if (file.length() != size || file.lastModified() != modified)
                throw IOException("游戏日志已经更新，无法分享上一次的输出。")
        }
        verify()
        if (sharePreview) {
            consume(GameLogFormat.preview(file))
            verify()
            if (nativeOutput.isNotBlank()) consume(nativeOutput)
            return
        }
        file.inputStream().bufferedReader().use { input ->
            val chunk = StringBuilder()
            while (true) {
                val line = input.readLine() ?: break
                chunk.appendLine(line)
                if (chunk.length >= 32 * 1024) {
                    consume(chunk.toString())
                    chunk.clear()
                }
            }
            if (chunk.isNotEmpty()) consume(chunk.toString())
        }
        verify()
        if (nativeOutput.isNotBlank()) consume(nativeOutput)
    }
}
