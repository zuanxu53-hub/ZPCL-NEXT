// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

internal sealed interface PointerResult {
    data class Installed(val count: Int) : PointerResult
    data object NeedsFolder : PointerResult
    data class Choose(val choices: PointerChoices, val reason: String) : PointerResult
}

internal sealed interface PointerSelection {
    data class Config(val path: String) : PointerSelection
    data class Manual(val paths: Map<CursorKind, String>) : PointerSelection
}

/** 包内路径仅作索引。同名素材优先匹配配置所在目录，不跨主题猜测。 */
internal class PointerChoices(paths: Collection<String>) {
    private val sorted = paths.sortedWith(String.CASE_INSENSITIVE_ORDER)
    val configs = sorted.filter { path ->
        val file = path.substringAfterLast('/').lowercase()
        file != "desktop.ini" && (file.endsWith(".ini") || file.endsWith(".inf"))
    }
    val cursors = sorted.filter { it.endsWith(".cur", true) || it.endsWith(".ani", true) }
    val automatic = configs.singleOrNull() ?: configs.singleOrNull {
        val file = it.substringAfterLast('/').lowercase()
        "安装" in file || "install" in file
    }

    fun resolve(config: String?, name: String): String {
        val matches = cursors.filter { it.substringAfterLast('/').equals(name, true) }
        val dir = config?.substringBeforeLast('/', "")
        return matches.singleOrNull { it.substringBeforeLast('/', "") == dir }
            ?: matches.singleOrNull()
            ?: throw IllegalArgumentException("缺少文件或文件重名：$name")
    }
}
