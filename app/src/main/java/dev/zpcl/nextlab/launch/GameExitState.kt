package dev.zpcl.nextlab

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicBoolean

internal data class GameFailure(val title: String, val details: String)

internal enum class GameExitSource(val description: String) {
    JVM_RETURN("JVM 返回"), JVM_EXIT("游戏调用 exit"),
}

/** 退出钩子、JLI 返回、启动失败与用户退出共用一个终止入口。 */
internal class GameExitState {
    private val finished = AtomicBoolean(false)
    val isFinished: Boolean get() = finished.get()

    fun complete(action: () -> Unit) {
        if (finished.compareAndSet(false, true)) action()
    }

    companion object {
        fun failure(source: GameExitSource, code: Int, diagnostics: () -> String): GameFailure? =
            if (code == 0) null
            else GameFailure("游戏异常退出", "${source.description}，退出代码 $code。" + diagnostics())
    }
}

/** 同一个状态文件从运行中直接原子替换为失败记录，防止启动器重复报告原生异常。 */
internal class GameExitStore(private val marker: File) {
    private val lock = File(marker.parentFile, "${marker.name}.lock")

    fun markRunning(pid: Int) = locked { write(pid.toString()) }

    fun finish(pid: Int, failure: GameFailure?) = locked {
        val recordedPid = runningPid(read())
        if (recordedPid == pid || (recordedPid == null && failure != null)) {
            if (failure == null) Files.deleteIfExists(marker.toPath())
            else write("failure\n${failure.title.take(100).replace('\n', ' ')}\n${failure.details.take(MAX_DETAILS)}")
        }
    }

    fun takeFailure(): GameFailure? = locked {
        val value = read() ?: return@locked null
        if (!value.startsWith("failure\n")) return@locked null
        val parts = value.split('\n', limit = 3)
        Files.deleteIfExists(marker.toPath())
        if (parts.size == 3 && parts[1].isNotBlank()) GameFailure(parts[1], parts[2]) else null
    }

    fun takeDeadGame(isAlive: (Int) -> Boolean): Int? = locked {
        val pid = runningPid(read()) ?: return@locked null
        if (isAlive(pid)) return@locked null
        Files.deleteIfExists(marker.toPath())
        pid
    }

    private fun runningPid(value: String?): Int? = value?.trim()?.toIntOrNull()?.takeIf { it > 0 }

    private fun read(): String? = marker.takeIf { it.isFile && it.length() <= MAX_DETAILS * 4L + 500 }?.readText()

    private fun write(value: String) {
        val temp = File(marker.parentFile, "${marker.name}.tmp")
        FileOutputStream(temp).use { output ->
            output.write(value.toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        Files.move(temp.toPath(), marker.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun <T> locked(action: () -> T): T = synchronized(localLock) {
        RandomAccessFile(lock, "rw").use { file -> file.channel.lock().use { action() } }
    }

    companion object {
        const val MAX_DETAILS = 12_000
        // 同一进程内用 JVM 锁避免 OverlappingFileLockException，文件锁协调 :game 和启动器。
        private val localLock = Any()
    }
}

private const val HIDDEN_GAME_VALUE = "<已隐藏>"
private val credentialField = Regex(
    """(?i)(?<![\w-])((?:--)?(?:access[_-]?token|refresh[_-]?token|client[_-]?id|xuid|auth[_-]?session|authorization|authlibinjector\.yggdrasil\.prefetched)\b["']?(?:\s*[:=]\s*|[ \t]+))(?:(?:Bearer|XBL3\.0)[ \t]+)?(?:"[^"\r\n]*"|'[^'\r\n]*'|[^\s,;\]}]+)"""
)
private val bearerCredential = Regex("""(?i)\b(?:Bearer|XBL3\.0)[ \t]+[^\s"',;\]}]+""")

/** 对分享用的游戏诊断同时清理已知会话值与常见凭据格式，必须在截断文本之前执行。 */
internal fun redactGameDiagnostics(text: String, secrets: Collection<String> = emptyList()): String {
    val fieldsHidden = credentialField.replace(text) { "${it.groupValues[1]}$HIDDEN_GAME_VALUE" }
    val headersHidden = bearerCredential.replace(fieldsHidden, "Bearer $HIDDEN_GAME_VALUE")
    return secrets.asSequence().filter { it.isNotBlank() }.distinct().sortedByDescending { it.length }
        .fold(headersHidden) { current, value -> current.replace(value, HIDDEN_GAME_VALUE) }
}
