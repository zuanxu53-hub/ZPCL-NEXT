/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 游戏目录布局，按 ZL / Pojav 的约定：
 *   Android/data/<包名>/files/.minecraft   版本、依赖库、资源、存档、Mod、崩溃报告（文件管理器可见）
 *   Android/data/<包名>/files/logs         启动器写的游戏日志
 *   内部 no_backup/runtime                 Java 运行库（外部存储挂载为 noexec，.so 不能放外面）
 * 外部存储不可用时退回内部目录（与 ZL 的 data_files 兜底同理）。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.os.Environment
import java.io.File
import java.io.IOException

internal fun hasNativeFatalSignal(logcat: String): Boolean =
    logcat.lineSequence().any { "Fatal signal" in it || "Abort message" in it }

internal object GameDirs {
    /** 应用的外部文件目录 Android/data/<包名>/files；拿不到时为 null。 */
    fun externalFiles(context: Context): File? {
        context.getExternalFilesDir(null)?.let { return it }
        // 部分系统首次调用返回 null，按路径手动建一次（FCL / ZL 同样的兜底）。
        val manual = File(Environment.getExternalStorageDirectory(), "Android/data/${context.packageName}/files")
        return manual.takeIf { it.isDirectory || it.mkdirs() }
    }

    /** 旧版（0.19.13 及以前）放在内部私有目录的游戏目录。 */
    fun legacy(context: Context): File = File(context.noBackupFilesDir, "minecraft")

    fun game(context: Context): File =
        (externalFiles(context)?.let { File(it, ".minecraft") } ?: legacy(context)).also { it.mkdirs() }

    fun logs(context: Context): File =
        (externalFiles(context)?.let { File(it, "logs") } ?: File(context.noBackupFilesDir, "logs")).also { it.mkdirs() }

    fun launchLog(context: Context): File = File(logs(context), GameActivity.LOG_NAME)

    private fun exitStore(context: Context) = GameExitStore(File(context.noBackupFilesDir, "game.pid"))

    fun markRunning(context: Context) = runCatching {
        exitStore(context).markRunning(android.os.Process.myPid())
    }

    fun finishGame(context: Context, failure: GameFailure?) = runCatching {
        exitStore(context).finish(android.os.Process.myPid(), failure)
    }

    /** 主进程回到前台时一次性取出游戏进程已写入的错误。 */
    fun takeGameFailure(context: Context): GameFailure? = runCatching { exitStore(context).takeFailure() }.getOrNull()

    /** 无可用退出状态且进程已消失时，仅清理孤儿 PID；不据此推断崩溃（划掉最近任务也会如此）。 */
    fun takeDeadGame(context: Context): Int? = runCatching {
        exitStore(context).takeDeadGame { pid -> File("/proc/$pid").exists() }
    }.getOrNull()

    /** 本应用（同 uid）的 logcat 无需权限即可读；取那个进程最后的日志，abort 原因在 libc / DEBUG 行。 */
    fun logcatOf(pid: Int, lines: Int = 120): String = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-v", "time", "--pid=$pid", "-t", "$lines").redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor(); redactGameDiagnostics(text)
    }.getOrElse { "（读取 logcat 失败：${it.message}）" }

    /** 旧目录里还有东西、且新目录在别处 → 需要搬迁。 */
    fun migrationPending(context: Context): Boolean {
        val old = legacy(context)
        if (!old.isDirectory) return false
        if (old.canonicalPath == game(context).canonicalPath) return false
        return old.list()?.isNotEmpty() == true
    }

    data class Progress(val done: Int, val total: Int, val current: String)

    /**
     * 逐个文件「复制到新位置 → 校验大小 → 删除旧文件」，中途被打断可以重来，已搬过的不会重复占空间。
     * 新位置已有同名同大小的文件就直接删旧的；同名但大小不同时保留新位置的（不覆盖用户在外部改过的文件）。
     * 返回搬完后读不出版本描述的版本（名称 → 原因）。
     */
    fun migrate(context: Context, report: (Progress) -> Unit): Map<String, String> {
        val from = legacy(context).canonicalFile
        val to = game(context).canonicalFile
        val files = from.walkTopDown().filter { it.isFile }.toList()
        // 外部与内部通常是同一块存储；逐个搬、搬完即删，只要放得下最大的一个文件。
        val free = to.usableSpace
        val biggest = files.maxOfOrNull { it.length() } ?: 0L
        if (free in 1 until biggest + 16L * 1024 * 1024) throw IOException("存储空间不足，无法搬迁游戏文件。")
        val buffer = ByteArray(256 * 1024)
        files.forEachIndexed { i, src ->
            val rel = src.relativeTo(from).path
            report(Progress(i, files.size, rel))
            val dst = File(to, rel)
            if (dst.isFile) {
                if (dst.length() == src.length()) src.delete()
                return@forEachIndexed
            }
            dst.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("无法创建目录：${it.path}") }
            val part = File(dst.path + ".moving")
            src.inputStream().use { input -> part.outputStream().use { out ->
                while (true) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
                out.fd.sync()
            } }
            if (part.length() != src.length()) { part.delete(); throw IOException("复制校验失败：$rel") }
            if (!part.renameTo(dst)) { part.delete(); throw IOException("无法写入：${dst.path}") }
            dst.setLastModified(src.lastModified())
            src.delete()
        }
        report(Progress(files.size, files.size, ""))
        // 只清空目录骨架；仍留着的文件（新位置已有不同版本）不动。
        from.walkBottomUp().filter { it.isDirectory }.forEach { if (it.list()?.isEmpty() == true) it.delete() }
        return incomplete(to)
    }

    /** versions/ 下每个目录用启动时同一套解析检查一遍。 */
    fun incomplete(root: File): Map<String, String> =
        File(root, "versions").listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }.mapNotNull { dir ->
            runCatching { GameLayout.resolve(root, dir.name) }.exceptionOrNull()?.let { e ->
                dir.name to (e.message?.lineSequence()?.firstOrNull() ?: e.javaClass.simpleName)
            }
        }.toMap()
}
