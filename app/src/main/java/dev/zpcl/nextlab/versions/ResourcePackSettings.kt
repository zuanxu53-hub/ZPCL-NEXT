// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import com.google.gson.JsonArray
import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal object ResourcePackSettings {
    private const val selected = "resourcePacks"
    private const val incompatible = "incompatibleResourcePacks"

    private fun entries(line: String): List<String> = try {
        JsonParser.parseString(line.substringAfter(':')).asJsonArray.map {
            require(it.isJsonPrimitive && it.asJsonPrimitive.isString)
            it.asString
        }
    } catch (e: RuntimeException) {
        throw IOException("options.txt 中的资源包列表格式错误，请在游戏内重新保存设置。", e)
    }

    private fun lines(home: File): List<String> {
        val options = File(home, "options.txt")
        return if (options.exists()) options.readLines() else emptyList()
    }

    fun enabled(home: File): Set<String> = lines(home).lastOrNull { it.startsWith("$selected:") }
        ?.let(::entries)?.map { it.removePrefix("file/") }?.toSet().orEmpty()

    @Synchronized
    fun update(home: File, packs: List<File>, enable: Boolean, version: String) {
        if (packs.isEmpty()) return
        val folder = File(home, "resourcepacks")
        require(packs.all { it.parentFile == folder && it.exists() && !Files.isSymbolicLink(it.toPath()) }) {
            "资源包已变更，请刷新。"
        }
        val names = packs.map { it.name }.toSet()
        val original = lines(home)
        val minor = Regex("""^1\.(\d+)""").find(version)?.groupValues?.get(1)?.toIntOrNull()
        val prefix = if (minor != null && minor < 13) "" else "file/"
        fun encode(key: String, values: List<String>): String =
            key + ":" + JsonArray().apply { values.forEach { add(it) } }
        val next = original.map { line ->
            val key = line.substringBefore(':')
            if (key != selected && (key != incompatible || enable)) return@map line
            val values = entries(line)
            val changed = if (enable) {
                val existing = values.map { it.removePrefix("file/") }.toSet()
                values + names.filterNot { it in existing }.map { prefix + it }
            } else values.filterNot { it.removePrefix("file/") in names }
            if (changed == values) line else encode(key, changed)
        }.toMutableList()
        if (enable && original.none { it.startsWith("$selected:") }) {
            next.add(encode(selected, names.map { prefix + it }))
        }
        if (next == original) return
        val tmp = File.createTempFile("options-", ".tmp", home)
        try {
            tmp.writeText(next.joinToString("\n", postfix = "\n"))
            Files.move(tmp.toPath(), File(home, "options.txt").toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }
}
