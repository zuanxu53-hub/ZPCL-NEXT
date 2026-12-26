package dev.zpcl.nextlab

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Process
import android.system.Os
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicReference

/** Private, disposable process: the Android launcher must survive a guest VM exit or crash. */
class GameJvmService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(EXTRA_ID)
        if (intent?.action == ACTION_TASK && ProbeEvidence.validId(id)) return runTask(id!!, startId)
        if (intent?.action != ACTION_PROBE || !ProbeEvidence.validId(id)) {
            if (activeId.get() == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val dir = ProbeEvidence.directory(noBackupFilesDir, id!!)
        if (!activeId.compareAndSet(null, id)) {
            if (activeId.get() != id && ProbeEvidence.read(dir, "state") == "queued") {
                ProbeEvidence.write(dir, "state", "另一个运行会话仍在进行。")
                ProbeEvidence.write(dir, "exit", "-1")
            }
            return START_NOT_STICKY
        }
        Thread({
            var exit = -1
            try {
                check(ProbeEvidence.read(dir, "state") == "queued") { "会话已结束或无效" }
                check(RuntimeProvision.isReady(this)) { "请先安装本应用的运行时" }
                ProbeEvidence.write(dir, "pid", Process.myPid().toString())
                ProbeEvidence.write(dir, "state", "正在通过 APK 内的 Pojav 启动桥运行 Java…")
                val jar = File(dir, "next-probe.jar")
                assets.open("engine/next-probe.jar").use { src -> jar.outputStream().use { out -> src.copyTo(out) } }
                check(jar.setReadOnly()) { "无法锁定内置自检程序" }
                // All paths and tokens are built here; no external component may supply JVM arguments.
                exit = EmbeddedJvm.launch(RuntimeProvision.home(this), ProbeEvidence.guestArguments(dir, id), dir)
                ProbeEvidence.write(dir, "state", if (exit == 0) "JLI 已返回。" else "JLI 返回了错误码 $exit。")
            } catch (e: Exception) {
                ProbeEvidence.write(dir, "state", "引擎启动失败：${e.message ?: e.javaClass.simpleName}")
            } catch (e: LinkageError) {
                ProbeEvidence.write(dir, "state", "当前安装包或设备无法加载原生桥：${e.message ?: e.javaClass.simpleName}")
            } finally {
                runCatching { ProbeEvidence.write(dir, "exit", exit.toString()) }
                stopSelf()
                // A second HotSpot VM cannot be created reliably in the same process.
                Process.killProcess(Process.myPid())
            }
        }, "next-embedded-jvm").start()
        return START_NOT_STICKY
    }
    private fun runTask(id: String, startId: Int): Int {
        val dir = JvmTask.directory(noBackupFilesDir, id)
        fun state(text: String) = runCatching { File(dir, "state").writeText(text.take(1500)) }
        if (!activeId.compareAndSet(null, id)) { state("error:另一个 Java 任务仍在运行"); return START_NOT_STICKY }
        Thread({
            try {
                val java = JvmTask.requestedJava(dir)
                check(RuntimeProvision.isReady(this, java)) { "内置 Java ${java.major} 尚未安装" }
                File(dir, "pid").writeText(Process.myPid().toString())
                val jar = File(dir, "next-probe.jar")
                assets.open("engine/next-probe.jar").use { src -> jar.outputStream().use { out -> src.copyTo(out) } }
                check(jar.setReadOnly()) { "无法锁定内置任务程序" }
                val args = JvmTask.guestArguments(GameLayout.root(this), dir, jar)
                // 处理步骤的输出写进任务目录的 log，失败时主进程取末尾几行显示（本进程结束后自然失效）。
                runCatching {
                    FileOutputStream(File(dir, "log")).use { out ->
                        Os.dup2(out.fd, 1); Os.dup2(out.fd, 2)
                    }
                }
                val exit = EmbeddedJvm.launch(RuntimeProvision.home(this, java), args, dir)
                if (!File(dir, "result").isFile) state(if (exit == 0) "exited" else "error:Java 返回了错误码 $exit")
            } catch (e: Exception) {
                state("error:" + (e.message ?: e.javaClass.simpleName))
            } catch (e: LinkageError) {
                state("error:无法加载原生桥：" + (e.message ?: e.javaClass.simpleName))
            } finally {
                stopSelf()
                Process.killProcess(Process.myPid())
            }
        }, "next-jvm-task").start()
        return START_NOT_STICKY
    }

    companion object {
        const val ACTION_TASK = "dev.zpcl.nextlab.internal.TASK"
        private val activeId = AtomicReference<String?>(null)
        const val ACTION_PROBE = "dev.zpcl.nextlab.internal.PROBE"
        const val EXTRA_ID = "runId"
    }
}
