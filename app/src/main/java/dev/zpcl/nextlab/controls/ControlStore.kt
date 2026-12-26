package dev.zpcl.nextlab.controls

import android.content.Context
import java.io.File

/**
 * 多控制布局管理：每份布局是 `files/controls/layouts/` 下的一个 json 文件，
 * 当前选中的文件名存在 `files/controls/selected.txt`。
 * 编辑器（主进程）写，游戏页（`:game` 进程）读，全部通过原子文件操作同步，不依赖跨进程内存单例。
 * 兼容旧版单文件 `files/controls/layout.json`：首次读取时自动迁移进 layouts 目录。
 */
object ControlStore {
    private const val DEFAULT_FILE_NAME = "classic.json"

    data class ControlEntry(
        val file: File,
        val layout: ControlLayout?,
        val error: String? = null,
        val importReport: String = "",
    ) {
        val isSupported: Boolean get() = layout != null
        val displayName: String
            get() = layout?.name?.trim()?.ifEmpty { file.nameWithoutExtension } ?: file.name
        val buttonCount: Int get() = layout?.buttons?.size ?: 0
    }

    fun rootDir(ctx: Context): File = File(ctx.filesDir, "controls")

    fun layoutsDir(ctx: Context): File = File(rootDir(ctx), "layouts")

    private fun legacyFile(ctx: Context): File = File(rootDir(ctx), "layout.json")

    private fun selectedFile(ctx: Context): File = File(rootDir(ctx), "selected.txt")

    fun default(): ControlLayout = Presets.all[0].second()

    /** 确保布局目录存在；若有旧版单文件则迁移，若目录为空则写入默认「经典」布局。 */
    fun ensureInitialized(ctx: Context): File {
        val dir = layoutsDir(ctx)
        if (!dir.exists()) dir.mkdirs()
        val legacy = legacyFile(ctx)
        if (legacy.isFile) {
            val existing = dir.listFiles { f -> f.isFile && f.name.endsWith(".json", ignoreCase = true) }.orEmpty()
            if (existing.isEmpty()) {
                val target = File(dir, DEFAULT_FILE_NAME)
                runCatching { atomicWrite(target, legacy.readText()) }
                select(ctx, target.name)
            }
            legacy.delete()
        }
        val files = jsonFiles(dir)
        if (files.isEmpty()) {
            val target = File(dir, DEFAULT_FILE_NAME)
            val classic = default().apply { if (name.isBlank()) name = "经典" }
            runCatching { atomicWrite(target, classic.toJson()) }
            select(ctx, target.name)
        } else if (selectedName(ctx).isBlank()) {
            select(ctx, files.first().name)
        }
        return dir
    }

    fun list(ctx: Context, ensureDefault: Boolean = false): List<ControlEntry> {
        val dir = if (ensureDefault) ensureInitialized(ctx) else layoutsDir(ctx).also { if (!it.exists()) it.mkdirs() }
        return jsonFiles(dir).map { f ->
            val parsed = runCatching { ControlLayout.parse(f.readText()) }
            ControlEntry(
                file = f,
                layout = parsed.getOrNull(),
                error = parsed.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName },
            )
        }
    }

    fun selectedName(ctx: Context): String =
        runCatching { selectedFile(ctx).takeIf { it.isFile }?.readText()?.trim().orEmpty() }.getOrDefault("")

    fun select(ctx: Context, fileName: String) {
        val f = selectedFile(ctx)
        f.parentFile?.mkdirs()
        atomicWrite(f, fileName.trim())
    }

    /** 当前全局生效的布局文件；若尚未初始化则自动创建默认布局。 */
    fun activeFile(ctx: Context): File {
        val dir = ensureInitialized(ctx)
        val sel = selectedName(ctx)
        if (sel.isNotBlank()) {
            val candidate = File(dir, sel)
            if (candidate.isFile) return candidate
        }
        val entries = list(ctx, ensureDefault = false)
        val fallback = entries.firstOrNull { it.isSupported }?.file
            ?: entries.firstOrNull()?.file
            ?: File(dir, DEFAULT_FILE_NAME)
        if (fallback.isFile && fallback.name != sel) select(ctx, fallback.name)
        return fallback
    }

    /** 按版本覆盖文件名解析实际布局文件（空串或文件不存在时回退到全局布局）。 */
    fun resolveFile(ctx: Context, overrideFileName: String? = null): File {
        val dir = ensureInitialized(ctx)
        val name = overrideFileName?.trim().orEmpty()
        if (name.isNotEmpty()) {
            val candidate = File(dir, name)
            if (candidate.isFile) return candidate
        }
        return activeFile(ctx)
    }

    /** 兼容旧调用点：返回当前生效布局文件。 */
    fun file(ctx: Context): File = activeFile(ctx)

    fun hasCustom(ctx: Context): Boolean = activeFile(ctx).isFile

    fun load(ctx: Context, target: File? = null): ControlLayout {
        val f = target ?: activeFile(ctx)
        return runCatching { ControlLayout.parse(f.readText()) }.getOrNull() ?: default()
    }

    fun save(ctx: Context, layout: ControlLayout, target: File? = null) {
        val f = target ?: activeFile(ctx)
        f.parentFile?.mkdirs()
        atomicWrite(f, layout.toJson())
    }

    fun reset(ctx: Context, target: File? = null) {
        val f = target ?: activeFile(ctx)
        val oldName = runCatching { ControlLayout.parse(f.readText()).name }.getOrNull()?.takeIf { it.isNotBlank() }
        val fresh = default().apply { if (oldName != null) name = oldName }
        save(ctx, fresh, f)
    }

    fun createEmpty(ctx: Context, rawName: String): ControlEntry {
        val dir = layoutsDir(ctx).also { if (!it.exists()) it.mkdirs() }
        val cleanName = rawName.trim().ifEmpty { "空白布局" }
        val file = uniqueJsonFile(dir, cleanName)
        val layout = ControlLayout(name = cleanName)
        atomicWrite(file, layout.toJson())
        if (selectedName(ctx).isBlank() || !File(dir, selectedName(ctx)).isFile) {
            select(ctx, file.name)
        }
        return ControlEntry(file = file, layout = layout)
    }

    fun duplicate(ctx: Context, source: ControlEntry): ControlEntry {
        val dir = layoutsDir(ctx).also { if (!it.exists()) it.mkdirs() }
        val parsed = source.layout ?: ControlLayout.parse(source.file.readText())
        val copyName = "${parsed.name.ifBlank { source.file.nameWithoutExtension }} - 副本"
        val cloned = ControlLayout.parse(parsed.toJson()).apply { name = copyName }
        val file = uniqueJsonFile(dir, copyName)
        atomicWrite(file, cloned.toJson())
        return ControlEntry(file = file, layout = cloned)
    }

    /**
     * 导入一段布局 JSON 文本：先校验格式，通过后写入布局目录并确保文件名唯一。
     * 若 JSON 损坏或不是支持的控件格式，直接抛异常由调用方提示。
     */
    fun importJson(ctx: Context, text: String, suggestedName: String? = null): ControlEntry {
        val (layout, report) = LayoutImport.parse(ctx, text)
        val baseName = layout.name.trim()
            .ifEmpty { suggestedName?.substringBeforeLast('.')?.trim().orEmpty() }
            .ifEmpty { "导入的布局" }
        if (layout.name.isBlank()) layout.name = baseName
        val dir = layoutsDir(ctx).also { if (!it.exists()) it.mkdirs() }
        val file = uniqueJsonFile(dir, baseName)
        atomicWrite(file, layout.toJson())
        if (selectedName(ctx).isBlank() || !File(dir, selectedName(ctx)).isFile) {
            select(ctx, file.name)
        }
        return ControlEntry(file = file, layout = layout, importReport = report)
    }

    fun delete(ctx: Context, file: File): Boolean {
        val deleted = file.delete()
        if (deleted && selectedName(ctx) == file.name) {
            val next = list(ctx, ensureDefault = false).firstOrNull { it.isSupported }?.file
                ?: list(ctx, ensureDefault = false).firstOrNull()?.file
            select(ctx, next?.name.orEmpty())
        }
        return deleted
    }

    private fun jsonFiles(dir: File): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json", ignoreCase = true) }
            .orEmpty()
            .sortedWith(compareBy<File>({ it.name != DEFAULT_FILE_NAME }, { it.name.lowercase() }))

    /** 文件名里不允许出现的字符（Windows 规则）+ 全部控制字符。 */
    private val ILLEGAL_NAME_CHARS = "\\/:*?\"<>|".toSet()

    private fun uniqueJsonFile(dir: File, rawBase: String): File {
        val safe = rawBase.map { ch -> if (ch in ILLEGAL_NAME_CHARS || ch.code < 32) '_' else ch }
            .joinToString("").trim().trim('.').ifEmpty { "layout" }.take(48)
        var candidate = File(dir, "$safe.json")
        var index = 2
        while (candidate.exists()) {
            candidate = File(dir, "${safe}_$index.json")
            index++
        }
        return candidate
    }

    private fun atomicWrite(target: File, text: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }
}
