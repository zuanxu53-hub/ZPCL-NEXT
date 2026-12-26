// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 只读 Java 实例，复制到 Rust 私有目录。原生引擎会清理自己的下载目录，不能共用文件。 */
internal class RustLocalFiles(private val root: File, private val games: List<File>) {
    constructor(context: Context) : this(File(RustGame.home(context), "minecraft"),
        listOf(GameDirs.game(context), GameDirs.legacy(context)).distinct().filter { it.isDirectory })

    private val versions = listOf("25.3", "26.3")
    private val instances by lazy { versions.flatMap { version ->
        games.map { File(it, "versions/$version") }.filter { it.isDirectory }
    } }
    private val shared by lazy { (games + instances).distinct() }

    private fun candidates(relative: String): Sequence<File> {
        if (!relative.startsWith("versions/26.3/")) return shared.asSequence().map { File(it, relative) }
        val suffix = relative.removePrefix("versions/26.3/26.3")
        return instances.asSequence().map { File(it, it.name + suffix) }
    }

    suspend fun reuse(task: DownloadTask): Boolean {
        if (GameDownloader.satisfied(task)) return true
        if (task.sha1 == null) return false
        val target = task.target
        val relative = target.relativeTo(root).invariantSeparatorsPath
        require(!relative.startsWith("../"))
        for (source in candidates(relative)) {
            currentCoroutineContext().ensureActive()
            if (!source.isFile || source.length() == 0L) continue
            val limit = task.size ?: 8L * 1024 * 1024
            if (source.length() > limit || (task.size != null && source.length() != limit)) continue
            val part = File(target.parentFile, target.name + ".reuse")
            try {
                target.parentFile!!.mkdirs()
                source.inputStream().use { input ->
                    part.outputStream().use { RuntimeArchive.boundedCopy(input, it, limit) }
                }
                if (GameDownloader.satisfied(task.copy(target = part)) && part.renameTo(target)) return true
            } catch (_: IOException) {
                // 本地实例可能正在移动，继续检查其他来源。
            } finally { part.delete() }
        }
        return false
    }

    suspend fun collect(tasks: List<DownloadTask>, progress: DownloadProgress): List<DownloadTask> {
        val missing = BooleanArray(tasks.size)
        progress.totalFiles.set(tasks.size)
        GameDownloader.runQueue(tasks.size, 4) { i ->
            missing[i] = !reuse(tasks[i])
            if (!missing[i]) progress.doneFiles.incrementAndGet()
        }
        // fetchAll 会将缺失的文件数加回总数。
        progress.totalFiles.set(progress.doneFiles.get())
        return tasks.filterIndexed { i, _ -> missing[i] }
    }

    /** 检查解包资源和客户端 jar。只读取清单指定的条目，不向 Java 实例写入。 */
    fun controls(entries: List<RustControl>): Map<String, ByteArray> {
        val found = mutableMapOf<String, ByteArray>()
        val prefix = "assets/minecraft/textures/gui/bedrock/"
        for (base in shared) {
            for (entry in entries) {
                if (entry.path in found) continue
                val file = File(base, prefix + entry.path)
                if (file.isFile && file.length() == entry.size.toLong()) {
                    try { file.inputStream().use { entry.read(it) }?.let { found[entry.path] = it } }
                    catch (_: IOException) { }
                }
            }
        }
        for (dir in instances) {
            if (found.size == entries.size) break
            val jar = File(dir, dir.name + ".jar")
            if (!jar.isFile) continue
            try {
                ZipFile(jar).use { zip ->
                    for (entry in entries) {
                        if (entry.path in found) continue
                        val item = zip.getEntry(prefix + entry.path) ?: continue
                        if (item.size != entry.size.toLong()) continue
                        zip.getInputStream(item).use { entry.read(it) }?.let { found[entry.path] = it }
                    }
                }
            } catch (_: IOException) { }
        }
        return found
    }
}
