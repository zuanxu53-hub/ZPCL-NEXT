/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 版本资源页的「导入存档 / 从文件导入」：把用户选中的文件复制（或解压）进当前实例的对应文件夹。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

internal object ResourceImport {
    /** 各资源文件夹接受的扩展名；存档单独走 zip 解压。 */
    fun extensions(folder: String): List<String> = when (folder) {
        "mods" -> listOf(".jar")
        "resourcepacks", "shaderpacks" -> listOf(".zip")
        "schematics" -> listOf(".litematic", ".schem", ".schematic", ".nbt")
        else -> emptyList()
    }

    /** 文件名只保留安全字符，避免路径穿越与非法名。 */
    fun safeName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base.map { if (it.isLetterOrDigit() || it in "._+-() []") it else '_' }.joinToString("")
            .trim('.', ' ').take(120)
        return cleaned.ifEmpty { "imported" }
    }

    /**
     * 压缩包里存档的根目录前缀（level.dat 所在目录，以 / 结尾；在压缩包根上时为空串）。
     * 取最浅的那个 level.dat，找不到返回 null。
     */
    fun worldRoot(entries: List<String>): String? = entries
        .map { it.replace('\\', '/') }
        .filter { it == "level.dat" || it.endsWith("/level.dat") }
        .minByOrNull { it.count { c -> c == '/' } }
        ?.removeSuffix("level.dat")

    private fun displayName(context: Context, uri: Uri): String =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment ?: "imported"

    private fun unique(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val stem = name.substringBeforeLast('.', name)
        val ext = name.substring(stem.length)
        var n = 2
        while (f.exists()) f = File(dir, "$stem ($n)$ext").also { n++ }
        return f
    }

    /** 复制单个文件；返回目标文件名。 */
    fun importFile(context: Context, uri: Uri, folder: String, dir: File): String {
        val name = safeName(displayName(context, uri))
        val allowed = extensions(folder)
        if (allowed.isNotEmpty() && allowed.none { name.endsWith(it, ignoreCase = true) })
            throw IOException("这里只能导入 ${allowed.joinToString(" / ")} 文件，而选中的是「$name」。")
        dir.mkdirs()
        val target = unique(dir, name)
        val part = File(dir, target.name + ".part")
        context.contentResolver.openInputStream(uri)?.use { input -> part.outputStream().use { input.copyTo(it) } }
            ?: throw IOException("无法读取所选文件。")
        if (!part.renameTo(target)) { part.delete(); throw IOException("无法写入 ${target.name}") }
        return target.name
    }

    /** 解压存档 zip 到 saves/<名称>；返回存档文件夹名。 */
    fun importWorld(context: Context, uri: Uri, saves: File): String {
        val zipName = safeName(displayName(context, uri))
        if (!zipName.endsWith(".zip", ignoreCase = true)) throw IOException("请选择存档的 zip 压缩包（选中的是「$zipName」）。")
        val names = context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zip -> generateSequence { zip.nextEntry }.map { it.name }.toList() }
        } ?: throw IOException("无法读取所选文件。")
        val prefix = worldRoot(names) ?: throw IOException("压缩包里没有 level.dat，不像是一个 Minecraft 存档。")
        val folder = safeName(prefix.trimEnd('/').substringAfterLast('/').ifEmpty { zipName.removeSuffix(".zip").removeSuffix(".ZIP") })
        saves.mkdirs()
        val target = unique(saves, folder)
        val temp = File(saves, ".import-${System.nanoTime()}")
        try {
            val base = temp.canonicalFile
            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input).use { zip ->
                    var entry = zip.nextEntry
                    var total = 0L
                    while (entry != null) {
                        val path = entry.name.replace('\\', '/')
                        if (path.startsWith(prefix) && path.length > prefix.length) {
                            val out = File(base, path.removePrefix(prefix)).canonicalFile
                            if (!out.path.startsWith(base.path + File.separator)) throw IOException("压缩包内含非法路径：$path")
                            if (entry.isDirectory) out.mkdirs()
                            else {
                                out.parentFile?.mkdirs()
                                out.outputStream().use { o ->
                                    val buf = ByteArray(64 * 1024)
                                    while (true) {
                                        val n = zip.read(buf); if (n < 0) break
                                        total += n
                                        if (total > 8L shl 30) throw IOException("存档解压后超过 8 GiB，已停止。")
                                        o.write(buf, 0, n)
                                    }
                                }
                            }
                        }
                        entry = zip.nextEntry
                    }
                }
            } ?: throw IOException("无法读取所选文件。")
            if (!File(temp, "level.dat").isFile) throw IOException("解压后没有找到 level.dat。")
            if (!temp.renameTo(target)) throw IOException("无法写入存档文件夹 ${target.name}")
        } finally {
            if (temp.exists()) temp.deleteRecursively()
        }
        return target.name
    }
}
