package dev.zpcl.nextlab

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object ModpackSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    var request by mutableStateOf<ModpackRequest?>(null); private set
    var stage by mutableStateOf<ModpackStage?>(null); private set
    var taskId by mutableStateOf<Int?>(null); private set
    var speed by mutableStateOf(0L); private set
    private var progress: DownloadProgress? = null
    private var nameAnswer: kotlinx.coroutines.CompletableDeferred<String>? = null
    var history by mutableStateOf<List<ModpackStage>>(emptyList()); private set
    var failedAt by mutableStateOf<ModpackStep?>(null); private set
    var revision by mutableStateOf(0); private set
    val running: Boolean get() = stage is ModpackStage.Running || stage is ModpackStage.AwaitingName

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun start(context: Context, req: ModpackRequest) {
        if (running) return
        val id = DownloadTaskIds.allocate()
        taskId = id
        request = req
        req.name = ""
        history = emptyList()
        failedAt = null
        stage = ModpackStage.Running(ModpackStep.Package, if (req.localArchive == null) "准备下载整合包" else "读取本地整合包")
        val currentProgress = DownloadProgress().also { progress = it }
        job = scope.launch(start = CoroutineStart.ATOMIC) {
            var current: ModpackStage = stage!!
            val ticker = launch {
                var last = 0L
                while (isActive) {
                    delay(500)
                    val now = currentProgress.bytes.get()
                    withContext(Dispatchers.Main) {
                        if (taskId != id || !running) return@withContext
                        speed = (now - last).coerceAtLeast(0L) * 2
                        val active = stage as? ModpackStage.Running ?: return@withContext
                        val packageBytes = currentProgress.totalBytes.get()
                        if (active.step == ModpackStep.Package && packageBytes > 0) {
                            val percent = (now * 100L / packageBytes).coerceIn(0L, 99L)
                            stage = active.copy(done = percent.toInt(), total = 100)
                        } else if (active.step == ModpackStep.Dependencies && currentProgress.totalFiles.get() > 0) {
                            stage = active.copy(done = currentProgress.doneFiles.get().coerceAtMost(active.total))
                        } else if (active.step == ModpackStep.Game) {
                            stage = active.copy(done = currentProgress.doneFiles.get(), total = currentProgress.totalFiles.get())
                        }
                        revision++
                    }
                    last = now
                }
            }
            val result = try {
                currentCoroutineContext().ensureActive()
                ModpackInstaller.install(context.applicationContext, req, currentProgress, { update ->
                    current = update
                    kotlinx.coroutines.runBlocking(Dispatchers.Main) {
                        if (taskId != id) return@runBlocking
                        when (update) {
                            is ModpackStage.Running -> {
                                val previous = history.lastOrNull()
                                if (previous !is ModpackStage.Running || previous.step != update.step) history = history + update
                                else history = history.dropLast(1) + update
                            }
                            is ModpackStage.AwaitingName -> history = history + update
                            else -> Unit
                        }
                        stage = update; revision++
                    }
                }) { defaultName ->
                    val answer = kotlinx.coroutines.CompletableDeferred<String>()
                    nameAnswer = answer
                    current = ModpackStage.AwaitingName(defaultName)
                    withContext(Dispatchers.Main) { if (taskId == id) { stage = current; revision++ } }
                    try { answer.await() } finally { if (nameAnswer === answer) nameAnswer = null }
                }
                currentCoroutineContext().ensureActive()
                ModpackStage.Finished(req.name)
            } catch (e: CancellationException) {
                ModpackStage.Failed("已取消整合包安装。", cancelled = true)
            } catch (e: Exception) {
                if (!isActive) ModpackStage.Failed("已取消整合包安装。", cancelled = true)
                else ModpackStage.Failed(e.message ?: e.javaClass.simpleName)
            } finally { ticker.cancel() }
            withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                if (taskId == id) stage = result
                if (taskId == id) {
                    when (result) {
                        is ModpackStage.Finished -> {
                            history = history.map { row ->
                                if (row is ModpackStage.Running) row.copy(done = row.total.takeIf { it > 0 } ?: row.done + 1, total = row.total.takeIf { it > 0 } ?: row.done + 1) else row
                            }
                            history = history + ModpackStage.Running(ModpackStep.Finish, "完成")
                        }
                        is ModpackStage.Failed -> if (!result.cancelled) failedAt = (current as? ModpackStage.Running)?.step
                        else -> Unit
                    }
                }
                val title = "任务 #$id · 安装整合包 ${req.displayName ?: req.name}"
                when (result) {
                    is ModpackStage.Finished -> DownloadResults.publish(DownloadResult(id, title,
                        "整合包「${result.versionName}」安装完成", PclToastTheme.Green, versionName = result.versionName))
                    is ModpackStage.Failed -> DownloadResults.publish(DownloadResult(id, title,
                        if (result.cancelled) "已取消整合包安装「${req.displayName ?: req.name}」" else "整合包安装失败",
                        if (result.cancelled) PclToastTheme.Blue else PclToastTheme.Red,
                        failure = if (result.cancelled) null else DownloadFailure(req.name.ifBlank { null }, (current as? ModpackStage.Running)?.let { it.detail.ifBlank { it.step.name } }, result.message)))
                    else -> Unit
                }
                if (taskId == id) {
                    stage = result
                    speed = 0
                    kotlinx.coroutines.yield()
                    dismiss(id)
                }
            }
        }
    }

    fun submitName(name: String) { nameAnswer?.complete(name) }
    fun cancel(id: Int? = taskId) { if (taskId == id && running) { nameAnswer?.cancel(); job?.cancel() } }
    fun dismiss(id: Int? = taskId) {
        if (taskId == id && !running) {
            stage = null; request = null; progress = null; history = emptyList(); failedAt = null; taskId = null; job = null
        }
    }
}
