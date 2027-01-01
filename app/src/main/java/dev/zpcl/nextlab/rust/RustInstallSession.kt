// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

internal data class RustTransfer(val id: Int, val done: Int = 0, val total: Int = 0,
    val bytes: Long = 0, val speed: Long = 0, val stage: String? = null,
    val controls: RustControlProgress? = null, val elapsed: Long = 0,
    val conversion: RustConversion? = null, val prefetched: RustControlProgress? = null) {
    val remaining get() = controls?.remaining ?: if (stage != null) 0 else (total - done).coerceAtLeast(0)
    val fileFraction get() = if (total > 0) (done.toFloat() / total).coerceIn(0f,1f) else 0f
}

/** 生命周期与下载管理一致，离开版本列表不会取消任务。 */
internal object RustInstallSession {
    private const val title = "Minecraft 26.3 · Rust"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val foreground = MutableStateFlow<MainActivity?>(null)
    fun resumed(host: MainActivity) { foreground.value = host }
    fun paused(host: MainActivity) { foreground.compareAndSet(host, null) }
    private var job: Job? = null
    var active by mutableStateOf<RustTransfer?>(null)
        private set

    fun start(context: Context) {
        if (active != null) return
        val app = context.applicationContext
        val id = DownloadTaskIds.allocate()
        active = RustTransfer(id)
        job = scope.launch {
            val progress = DownloadProgress()
            val ticker = launch {
                var previous = 0L
                var time = SystemClock.elapsedRealtime()
                while (isActive) {
                    delay(500)
                    val now = SystemClock.elapsedRealtime()
                    val bytes = progress.bytes.get().coerceAtLeast(0)
                    val speed = (bytes - previous).coerceAtLeast(0) * 1000 / (now - time).coerceAtLeast(1)
                    active = RustTransfer(id, progress.doneFiles.get(), progress.totalFiles.get(), bytes, speed)
                    time = now
                    previous = bytes
                }
            }
            var stage = "检查版本和资源索引"
            val result = try {
                val home = RustGame.home(app)
                val pending = withContext(Dispatchers.IO) { RustIntegrity.needsRepair(home) }
                coroutineScope {
                    val runtime = if (pending) async(Dispatchers.IO) {
                        RuntimeProvision.prepareRustJava(app)
                    } else null
                    if (pending) {
                        RustGame.install(app, progress, DownloadSource.Official)
                    }
                    ticker.cancelAndJoin()
                    fun report(text: String) {
                        active = RustTransfer(id, progress.totalFiles.get(), progress.totalFiles.get(),
                            progress.bytes.get(), stage = text)
                    }
                    stage = "准备内置运行环境"
                    report(stage)
                    runtime?.await()
                    ensureActive()
                    if (pending) {
                        stage = "转换游戏资源"
                        report(stage)
                        withContext(Dispatchers.IO) { RustGame.scheduleGeneration(home, invalidDigest = pending) }
                        if (foreground.value == null) report("等待返回启动器后转换资源")
                        val host = foreground.filterNotNull().first()
                        val textures = launch {
                            try {
                                RustGame.verifyControls(app, repair = true, prefetch = true) { status ->
                                    withContext(Dispatchers.Main.immediate) {
                                        active = active?.copy(prefetched = status)
                                    }
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { /* Final repair retries any unverified files. */ }
                        }
                        try {
                            RustPreparation.convert(host) { status ->
                                active = active?.copy(stage = status.phase, conversion = status)
                            }
                        } finally {
                            textures.cancelAndJoin()
                        }
                    }
                    stage = "补齐触控资源"
                    report(stage)
                    val started = SystemClock.elapsedRealtime()
                    val clock = launch {
                        var previous = 0L
                        var last = started
                        while (isActive) {
                            delay(1000)
                            val now = SystemClock.elapsedRealtime()
                            val state = active ?: break
                            val bytes = state.controls?.downloaded ?: 0L
                            active = state.copy(elapsed = (now - started) / 1000,
                                speed = (bytes - previous).coerceAtLeast(0) * 1000 / (now - last).coerceAtLeast(1))
                            previous = bytes
                            last = now
                        }
                    }
                    try {
                        RustGame.verifyControls(app, repair = true) { status ->
                            withContext(Dispatchers.Main.immediate) {
                                active = active?.copy(stage = status.label, controls = status)
                            }
                        }
                    } finally {
                        clock.cancelAndJoin()
                    }
                    stage = "校验游戏资源"
                    report(stage)
                    RustGame.confirmReady(app)
                }
                DownloadResult(id, title, "「$title」已加入特殊版本，可从首页启动。", PclToastTheme.Green, rustInstalled = true)
            } catch (e: CancellationException) {
                DownloadResult(id, title, "已取消「$title」任务。", PclToastTheme.Blue)
            } catch (e: Exception) {
                val message = e.message ?: "请检查网络和存储空间。"
                DownloadResult(id, title, "「$title」安装失败", PclToastTheme.Red,
                    failure = DownloadFailure(title, if (stage == "检查版本和资源索引" && progress.totalFiles.get() > 0) "校验和下载游戏文件" else stage, message))
            } finally {
                ticker.cancel()
                active = null
            }
            DownloadResults.publish(result)
        }
    }

    fun cancel(id: Int) {
        if (active?.id == id) job?.cancel()
    }
}
