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

/** 为原生转换器保留 Surface。与启动器同一任务栈，不占用触控和按键。 */
@Keep
class RustPrepareActivity : RustGameActivity() {
    private val control = Messenger(Handler(Looper.getMainLooper()) { msg ->
        if (msg.what == STOP) finish()
        true
    })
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
            callback.send(Message.obtain(null, READY).apply { replyTo = control })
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

    suspend fun convert(host: Activity, update: (String) -> Unit) {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        var worker: Messenger? = null
        var closing = false
        val callback = Messenger(Handler(Looper.getMainLooper()) { msg ->
            val remote = msg.replyTo
            if (msg.what == READY && remote != null) {
                if (closing) {
                    stop(remote)
                } else {
                    worker = remote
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
            while (true) {
                ensureRunning(stopped, start)
                withContext(Dispatchers.IO) { log.poll() }
                // 引擎在发布资源后才获取触控贴图。此时可由下载任务接手补齐，不能跳过最终校验。
                if (log.controlsFailed && withContext(Dispatchers.IO) {
                    !RustGame.needsGeneration(RustGame.home(host))
                }) break
                log.failure?.let { error(it) }
                if (log.resourcesDone || log.handoff) break
                update("正在转换游戏资源 · 已用时 ${(SystemClock.elapsedRealtime() - start) / 1000} 秒")
                delay(400)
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
