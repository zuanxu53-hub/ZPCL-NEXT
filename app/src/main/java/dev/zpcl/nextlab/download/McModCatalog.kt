/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 独立读取 MC 百科（mcmod.cn）中文索引，不依赖外部启动器模块。
 */
package dev.zpcl.nextlab

import android.content.Context
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Locale

internal data class McModEntry(
    val mcmodId: String,
    val curseForgeSlug: String,
    val modrinthSlug: String,
    val mainName: String,
    val subName: String,
    val abbr: String,
    val modIds: List<String>,
) {
    val displayTitle: String
        get() = buildString {
            if (abbr.isNotBlank()) append('[').append(abbr.trim()).append("] ")
            append(mainName)
            if (subName.isNotBlank()) append(" (").append(subName).append(')')
        }

    fun pageUrl(category: CatalogCategory): String = when (category) {
        CatalogCategory.MODPACK -> "https://www.mcmod.cn/modpack/$mcmodId.html"
        else -> "https://www.mcmod.cn/class/$mcmodId.html"
    }
}

internal class McModIndex internal constructor(
    val entries: List<McModEntry>,
) {
    private val byCfSlug: Map<String, McModEntry> = buildMap {
        for (item in this@McModIndex.entries) {
            if (item.curseForgeSlug.isNotBlank()) putIfAbsent(item.curseForgeSlug.lowercase(Locale.ROOT), item)
        }
    }

    private val byMrSlug: Map<String, McModEntry> = buildMap {
        for (item in this@McModIndex.entries) {
            if (item.modrinthSlug.isNotBlank()) putIfAbsent(item.modrinthSlug.lowercase(Locale.ROOT), item)
        }
    }

    fun findBySlug(slug: String?, source: CatalogSource): McModEntry? {
        val key = slug?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        return if (source == CatalogSource.CURSEFORGE_MIRROR) {
            byCfSlug[key] ?: byMrSlug[key]
        } else {
            byMrSlug[key] ?: byCfSlug[key]
        }
    }

    /** 中文关键词查找匹配的 MC 百科条目，返回用于远端平台检索的英文关键词列表（最多 limit 条）。 */
    fun searchEnglishKeywords(chineseQuery: String, limit: Int = 8): List<String> {
        val needle = chineseQuery.filterNot(Char::isWhitespace).lowercase(Locale.ROOT)
        if (needle.isEmpty()) return emptyList()
        val scored = ArrayList<Pair<Int, McModEntry>>()
        for (entry in entries) {
            val score = matchScore(needle, entry)
            if (score > 0) scored.add(score to entry)
        }
        if (scored.isEmpty()) return emptyList()
        scored.sortWith(compareByDescending<Pair<Int, McModEntry>> { it.first }.thenBy { it.second.mcmodId.toIntOrNull() ?: Int.MAX_VALUE })
        val keywords = LinkedHashSet<String>()
        for ((_, entry) in scored) {
            val candidate = entry.subName.trim().ifBlank { entry.curseForgeSlug.replace('-', ' ') }
                .ifBlank { entry.modrinthSlug.replace('-', ' ') }
            if (candidate.isNotBlank()) {
                keywords.add(candidate)
                if (keywords.size >= limit) break
            }
        }
        return keywords.toList()
    }

    private fun matchScore(needle: String, entry: McModEntry): Int {
        val main = entry.mainName.filterNot(Char::isWhitespace).lowercase(Locale.ROOT)
        val sub = entry.subName.filterNot(Char::isWhitespace).lowercase(Locale.ROOT)
        val abbr = entry.abbr.filterNot(Char::isWhitespace).lowercase(Locale.ROOT)
        return when {
            main == needle || abbr == needle -> 100
            main.startsWith(needle) -> 80
            abbr.isNotEmpty() && abbr.startsWith(needle) -> 70
            main.contains(needle) -> 60
            sub.contains(needle) -> 40
            else -> 0
        }
    }

    companion object {
        val EMPTY = McModIndex(emptyList())

        fun parseCsv(input: InputStream): McModIndex {
            val list = ArrayList<McModEntry>(2048)
            BufferedReader(InputStreamReader(input, UTF_8)).useLines { lines ->
                for (raw in lines) {
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith('#')) continue
                    val parts = splitCsvLine(line)
                    if (parts.size < 6) continue
                    val id = parts[0].trim()
                    if (id.isEmpty() || !id.all(Char::isDigit)) continue
                    val cfSlug = parts[1].trim()
                    val mrSlug = parts[2].trim()
                    val main = parts[3].trim()
                    val sub = parts[4].trim()
                    val abbr = parts[5].trim()
                    val ids = if (parts.size >= 7 && parts[6].isNotBlank()) {
                        parts[6].split(';').map(String::trim).filter(String::isNotEmpty)
                    } else {
                        emptyList()
                    }
                    if (main.isEmpty() && sub.isEmpty()) continue
                    list.add(McModEntry(id, cfSlug, mrSlug, main, sub, abbr, ids))
                }
            }
            return McModIndex(list)
        }

        private fun splitCsvLine(line: String): List<String> {
            val result = ArrayList<String>(7)
            val current = StringBuilder()
            var inQuotes = false
            var i = 0
            while (i < line.length) {
                val ch = line[i]
                when {
                    ch == '"' -> {
                        if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                            current.append('"')
                            i++
                        } else {
                            inQuotes = !inQuotes
                        }
                    }
                    ch == ',' && !inQuotes -> {
                        result.add(current.toString())
                        current.setLength(0)
                    }
                    else -> current.append(ch)
                }
                i++
            }
            result.add(current.toString())
            return result
        }
    }
}

internal object McModCatalog {
    @Volatile private var modIndex: McModIndex? = null
    @Volatile private var modpackIndex: McModIndex? = null
    private val lock = Any()

    fun indexFor(context: Context, category: CatalogCategory): McModIndex = when (category) {
        CatalogCategory.MOD -> modIndex ?: synchronized(lock) {
            modIndex ?: loadAsset(context, "mcmod/mod.csv").also { modIndex = it }
        }
        CatalogCategory.MODPACK -> modpackIndex ?: synchronized(lock) {
            modpackIndex ?: loadAsset(context, "mcmod/modpack.csv").also { modpackIndex = it }
        }
        else -> McModIndex.EMPTY
    }

    fun lookup(context: Context, category: CatalogCategory, project: CatalogProject): McModEntry? {
        if (category != CatalogCategory.MOD && category != CatalogCategory.MODPACK) return null
        val index = indexFor(context, category)
        return index.findBySlug(project.slug, project.source)
    }

    fun containsChinese(text: String): Boolean = text.any { ch ->
        Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.HAN
    }

    private fun loadAsset(context: Context, path: String): McModIndex = try {
        context.applicationContext.assets.open(path).use(McModIndex::parseCsv)
    } catch (_: Exception) {
        McModIndex.EMPTY
    }
}
