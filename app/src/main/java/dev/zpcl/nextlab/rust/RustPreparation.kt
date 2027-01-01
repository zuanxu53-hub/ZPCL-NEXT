// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.*
import android.view.WindowManager
import androidx.annotation.Keep
import java.io.File
import kotlinx.coroutines.*

private const val CALLBACK = "prepare.callback"
private const val READY = 1
private const val STOP = 2
private const val WORK = 3

internal data class RustConversion(val phase: String, val seconds: Long, val written: Long?)

// The original manifest is moved aside by scheduleGeneration before the worker starts.
// Require published version 9, the sounds index and a stable pair of manifests.
internal class RustPublication {
    private var last: List<Long>? = null
    private var since = 0L
    fun ready(home: File, now: Long): Boolean {
        val mark = if (RustGame.needsGeneration(home)) null else listOf(
            "sunrise-resources.json", "sunrise-prepare.json", "assets/minecraft/sounds.json"
        ).flatMap { name ->
            val file = File(home, "resources/$name")
            listOf(file.lastModified(), file.length())
        }
        if (mark != last) { last = mark; since = now }
        return mark != null && now - since >= 3000L
    }
}

/** 为原生转换器保留 Surface。与启动器同一任务栈，不占用触控和按键。 */
@Keep
class RustPrepareActivity : RustGameActivity() {
    private val control = Messenger(Handler(Looper.getMainLooper()) { msg ->
        if (msg.what == STOP) finish()
        true
    })
    @Volatile private var listener: Messenger? = null
    internal fun reportWork(reason: String, line: String) {
        val phase = RustPreparation.phase("$reason $line") ?: return
        try {
            listener?.send(Message.obtain(null, WORK).apply { data = Bundle().apply { putString("phase", phase) } })
        } catch (_: RemoteException) { /* owner exited */ }
    }
    private var owner: IBinder? = null
    private val death = IBinder.DeathRecipient { runOnUiThread { finish() } }

    @Suppress("DEPRECATION")
    override fun onCreate(state: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { alpha = 0f }
        super.onCreate(state)
        window.setLayout(640, 360)
        val callback = intent.getParcelableExtra<Messenger>(CALLBACK)
        if (callback == null || state != null) {
            finish()
            return
        }
        try {
            callback.binder.linkToDeath(death, 0)
            owner = callback.binder
            listener = callback
            callback.send(Message.obtain(null, READY).apply { replyTo = control; arg1 = android.os.Process.myPid() })
        } catch (_: RemoteException) {
            finish()
        }
    }

    override fun onDestroy() {
        owner?.unlinkToDeath(death, 0)
        super.onDestroy()
    }
}

internal object RustPreparation {
    fun workerIntent(context: Context, callback: Messenger) =
        Intent(context, RustPrepareActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(CALLBACK, callback)

    private fun stop(worker: Messenger) {
        try {
            worker.send(Message.obtain(null, STOP))
        } catch (_: RemoteException) {
            // 转换进程已结束。
        }
    }

    internal fun jobs(cores: Int, availableMiB: Long, lowMemory: Boolean) = when {
        lowMemory || cores < 4 || availableMiB < 3072 -> 1
        cores >= 8 && availableMiB >= 6144 -> 3
        else -> 2
    }

    internal fun phase(text: String): String? {
        val value = text.lowercase()
        return when {
            "control texture" in value || "bedrock" in value -> "正在准备触控贴图"
            "sound" in value -> "正在整理声音文件"
            "exporting" in value || "exporter" in value -> "正在导出游戏数据"
            "java" in value -> "正在初始化 Java"
            "unpack" in value || "extract" in value -> "正在解压游戏文件"
            "panorama" in value -> "正在生成全景图"
            else -> null
        }
    }

    private fun written(pid: Int): Long? = runCatching {
        File("/proc/$pid/io").useLines { lines ->
            lines.firstOrNull { it.startsWith("write_bytes:") }?.substringAfter(':')?.trim()?.toLongOrNull()
        }
    }.getOrNull()

    suspend fun convert(host: Activity, update: (RustConversion) -> Unit) {
        val home = RustGame.home(host)
        val publication = RustPublication()
        var workerPid = 0
        var phase = "正在转换游戏资源"
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        var worker: Messenger? = null
        var closing = false
        val callback = Messenger(Handler(Looper.getMainLooper()) { msg ->
            if (msg.what == WORK) phase = msg.data.getString("phase") ?: phase
            val remote = msg.replyTo
            if (msg.what == READY && remote != null) {
                if (closing) {
                    stop(remote)
                } else {
                    worker = remote
                    workerPid = msg.arg1
                    try {
                        remote.binder.linkToDeath({ stopped.complete(Unit) }, 0)
                        started.complete(Unit)
                    } catch (_: RemoteException) {
                        started.completeExceptionally(IllegalStateException("资源转换进程启动后意外退出。"))
                    }
                }
            }
            true
        })
        val log = RustStartupLog(File(RustGame.home(host), "logs/latest.log"))
        try {
            check(!host.isFinishing && !host.isDestroyed) { "启动器已退出，请返回下载页重试。" }
            host.startActivity(workerIntent(host, callback))
            check(withTimeoutOrNull(30_000L) { started.await() } != null) {
                "资源转换进程未响应，请返回下载页重试。"
            }
            val start = SystemClock.elapsedRealtime()
            val baseline = withContext(Dispatchers.IO) { written(workerPid) }
            while (true) {
                val now = SystemClock.elapsedRealtime()
                val (published, bytes) = withContext(Dispatchers.IO) {
                    log.poll()
                    publication.ready(home, now) to baseline?.let { initial ->
                        written(workerPid)?.let { (it - initial).coerceAtLeast(0) }
                    }
                }
                // 引擎在发布资源后才获取触控贴图。此时可由下载任务接手补齐，不能跳过最终校验。
                if (log.controlsFailed && withContext(Dispatchers.IO) {
                    !RustGame.needsGeneration(RustGame.home(host))
                }) break
                log.failure?.let { error(it) }
                if (published || log.resourcesDone || log.handoff) break
                ensureRunning(stopped, start)
                update(RustConversion(phase, (now - start) / 1000, bytes))
                delay(1000)
            }
        } finally {
            closing = true
            worker?.let { remote ->
                stop(remote)
                withContext(NonCancellable) { withTimeoutOrNull(5000L) { stopped.await() } }
            }
        }
    }

    private fun ensureRunning(stopped: CompletableDeferred<Unit>, start: Long) {
        check(!stopped.isCompleted) { "资源转换进程提前退出，请检查可用内存后重试。" }
        check(SystemClock.elapsedRealtime() - start < 20 * 60_000L) { "资源转换超时，请检查网络和存储空间。" }
    }
}
