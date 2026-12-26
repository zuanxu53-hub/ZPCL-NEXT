// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

/** 仅读取角色和文件名，不解析执行安装命令。 */
internal object CursorScheme {
    private val roles = mapOf(
        CursorKind.ARROW to listOf("arrow","normal","pointer","default","normal select","正常选择","默认","箭头"),
        CursorKind.HAND to listOf("hand","link","linkselect","链接选择","手形","手型"),
        CursorKind.TEXT to listOf("ibeam","text","beam","文本选择","文本","输入"),
        CursorKind.CROSSHAIR to listOf("crosshair","cross","precision","精确选择","十字"),
        CursorKind.RESIZE_NS to listOf("sizens","ns","vert","vertical","垂直调整","上下调整"),
        CursorKind.RESIZE_EW to listOf("sizewe","sizeew","ew","horz","horizontal","水平调整","左右调整"),
        CursorKind.MOVE to listOf("sizeall","move","all","移动"),
        CursorKind.NOT_ALLOWED to listOf("no","unavailable","unavail","forbidden","notallowed","禁止","不可用"),
        CursorKind.WAIT to listOf("wait","busy","working","appstarting","忙","等待","后台运行")
    )
    private val slots = mapOf(0 to CursorKind.ARROW, 3 to CursorKind.WAIT, 4 to CursorKind.CROSSHAIR,
        5 to CursorKind.TEXT, 7 to CursorKind.NOT_ALLOWED, 8 to CursorKind.RESIZE_NS,
        9 to CursorKind.RESIZE_EW, 12 to CursorKind.MOVE, 14 to CursorKind.HAND)

    fun parse(bytes: ByteArray): Map<CursorKind, String> {
        require(bytes.size <= 262144)
        val raw = when {
            bytes.size >= 2 && bytes[0] == (-1).toByte() && bytes[1] == (-2).toByte() -> bytes.toString(Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == (-2).toByte() && bytes[1] == (-1).toByte() -> bytes.toString(Charsets.UTF_16BE)
            else -> runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }
                .getOrElse { bytes.toString(charset("GB18030")) }
        }
        val lines = raw.removePrefix("\uFEFF").replace(Regex("""\\\r?\n\s*"""), "")
            .lineSequence().map { it.substringBefore(';').trim() }.filter { it.isNotBlank() }.toList()
        fun norm(s: String) = s.trim(' ', '"', '%').lowercase().filter { it.isLetterOrDigit() }
        val values = lines.filter { '=' in it }.associate {
            norm(it.substringBefore('=')) to it.substringAfter('=').trim().trim('"')
        }
        val variable = Regex("%([^%]{1,128})%")
        fun filename(value: String): String? {
            val resolved = variable.replace(value) { values[norm(it.groupValues[1])] ?: it.value }
            return resolved.trim().trim('"').replace('\\', '/').substringAfterLast('/').lowercase()
                .takeIf { it.endsWith(".ani") || it.endsWith(".cur") }
        }
        val result = mutableMapOf<CursorKind, String>()
        for ((role, names) in roles) {
            names.firstNotNullOfOrNull { values[norm(it)]?.let(::filename) }?.let { result[role] = it }
        }
        for (line in lines) {
            if (line.count { it == ',' } < 12) continue
            val list = when {
                line.startsWith("HK", true) -> line.split(',', limit = 5).getOrNull(4) ?: continue
                else -> line.substringAfter('=')
            }.trim().trim('"').split(',')
            if (list.size !in 13..20) continue
            for ((pos, kind) in slots) list.getOrNull(pos)?.let(::filename)?.let { result[kind] = it }
        }
        require(result.isNotEmpty()) { "配置中没有找到支持的 ANI 或 CUR 指针映射。" }
        return result
    }
}
