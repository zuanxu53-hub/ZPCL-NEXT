package dev.zpcl.nextlab

import android.content.Context
import android.content.Intent
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive

/**
 * 在一次性 :game 进程里运行一个 Java 主类（如安装器的处理步骤）。
 * 主进程写 request.json；服务只接受位于本应用 minecraft/ 目录内的类路径，主类名与参数个数有界。
 */
internal object JvmTask {
    private val className = Regex("[A-Za-z_$][A-Za-z0-9_$.]{0,255}")

    fun directory(privateDir: File, id: String): File {
        require(ProbeEvidence.validId(id)); return File(privateDir, "jvm-tasks/$id")
    }

    data class Request(val mainClass: String, val classpath: List<File>, val args: List<String>, val memoryMiB: Int,
                       val java: BundledJava = RuntimeProvision.DEFAULT)

    fun write(dir: File, r: Request) {
        check(dir.isDirectory || dir.mkdirs())
        val json = JsonObject().apply {
            addProperty("mainClass", r.mainClass); addProperty("memory", r.memoryMiB); addProperty("java", r.java.major)
            add("classpath", JsonArray().also { a -> r.classpath.forEach { a.add(it.absolutePath) } })
            add("args", JsonArray().also { a -> r.args.forEach { a.add(it) } })
        }
        File(dir, "request.json").writeText(json.toString())
    }

    /** 请求指定的内置 Java；未知值一律退回默认版本。 */
    fun requestedJava(dir: File): BundledJava = runCatching {
        val major = JsonParser.parseString(File(dir, "request.json").readText()).asJsonObject.get("java").asInt
        BundledJava.entries.first { it.major == major }
    }.getOrDefault(RuntimeProvision.DEFAULT)

    /** 在 :game 进程内读取并复核请求，返回交给 JLI 的参数（不含 argv[0]）。 */
    fun guestArguments(gameRoot: File, dir: File, probeJar: File): List<String> {
        val json = JsonParser.parseString(File(dir, "request.json").readText()).asJsonObject
        val main = json.get("mainClass").asString
        require(className.matches(main)) { "主类名无效" }
        val mc = gameRoot.canonicalFile
        val cp = json.getAsJsonArray("classpath").map { File(it.asString).canonicalFile }
        require(cp.size in 1..512 && cp.all { it.isFile && it.path.startsWith(mc.path + "/") && ':' !in it.path }) {
            "类路径必须是 minecraft 目录内已存在的文件"
        }
        val args = json.getAsJsonArray("args").map { it.asString }
        require(args.size <= 256) { "参数过多" }
        val memory = json.get("memory").asInt.coerceIn(256, 2048)
        return listOf("-Xms64m", "-Xmx${memory}m", "-Djava.awt.headless=true",
            "-cp", (listOf(probeJar) + cp).joinToString(":") { it.path },
            "dev.zpcl.probe.Processor", File(dir, "result").path, main) + args
    }

    /** 启动服务并等待回执；JVM 退出会结束 :game 进程，所以以回执或进程消失作为结束信号。 */
    /** 日志末尾的非空行（最多 [lines] 行），给报错信息用。 */
    fun tail(text: String, lines: Int = 4): String =
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList().takeLast(lines).joinToString(" / ").take(600)

    /**
     * [log] 非空时，结束前把子进程的 stdout/stderr 复制过去（截取末尾 256 KiB）。
     * 返回 "ok"（主类正常返回）或 "exited"（进程消失且没有回执：崩溃、被系统结束或主类自行退出）。
     */
    suspend fun run(context: Context, r: Request, timeoutMs: Long = 15 * 60_000L, log: File? = null): String {
        val id = ProbeEvidence.newId()
        val dir = directory(context.noBackupFilesDir, id)
        withContext(Dispatchers.IO) { RuntimeProvision.install(context, r.java) }
        write(dir, r)
        context.startService(Intent(context, GameJvmService::class.java)
            .setAction(GameJvmService.ACTION_TASK).putExtra(GameJvmService.EXTRA_ID, id))
        val start = System.currentTimeMillis()
        var sawPid = false
        fun keepLog() {
            if (log == null) return
            runCatching {
                val src = File(dir, "log")
                log.parentFile?.mkdirs()
                if (!src.isFile) { log.writeText(""); return }
                val bytes = src.readBytes()
                log.writeBytes(if (bytes.size > 262144) bytes.copyOfRange(bytes.size - 262144, bytes.size) else bytes)
            }
        }
        while (System.currentTimeMillis() - start < timeoutMs) {
            currentCoroutineContext().ensureActive()
            delay(300)
            File(dir, "result").takeIf { it.isFile }?.readText()?.let { text ->
                keepLog(); dir.deleteRecursively()
                if (text.startsWith("ok")) return "ok"
                throw IOException("安装步骤失败：" + text.removePrefix("fail").trim().take(300))
            }
            File(dir, "state").takeIf { it.isFile }?.readText()?.let { s ->
                if (s.startsWith("error:")) { keepLog(); dir.deleteRecursively(); throw IOException(s.removePrefix("error:")) }
            }
            val pid = File(dir, "pid").takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()
            if (pid != null) {
                sawPid = true
                if (!File("/proc/$pid").exists()) {
                    delay(200)
                    if (File(dir, "result").isFile) continue
                    keepLog(); dir.deleteRecursively()
                    return "exited" // 主类自行 System.exit：由调用方校验产物。
                }
            } else if (!sawPid && System.currentTimeMillis() - start > 30_000) {
                throw IOException("Java 进程未能启动")
            }
        }
        keepLog()
        throw IOException("安装步骤超时")
    }
}
