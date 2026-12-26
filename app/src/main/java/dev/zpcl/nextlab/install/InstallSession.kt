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

/**
 * 进程级安装会话：离开安装页（整页重组）后任务继续，回来仍能看到进度。
 * 同一时间只允许一个安装任务。终态写入 DownloadResults，由 MainActivity 独立消费并注册版本。
 */
internal object InstallSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    var request by mutableStateOf<InstallRequest?>(null); private set
    var stage by mutableStateOf<InstallStage?>(null); private set
    /** 速度（字节/秒），每 0.5 秒刷新。 */
    var speed by mutableStateOf(0L); private set
    var taskId by mutableStateOf<Int?>(null); private set
    /** 本次任务的步骤清单（下载管理页逐行显示）。 */
    var steps by mutableStateOf<List<InstallStep>>(emptyList()); private set
    /** 失败或取消时停在的步骤，用于在该行显示红叉。 */
    var failedAt by mutableStateOf<InstallStep?>(null); private set

    val running: Boolean get() = stage is InstallStage.Running

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun start(context: Context, req: InstallRequest) {
        if (running) return
        val id = DownloadTaskIds.allocate()
        taskId = id
        val app = context.applicationContext
        val progress = DownloadProgress()
        request = req
        steps = InstallStep.plan(req)
        stage = InstallStage.Running(InstallStep.Java, "", 0, 0, 0)
        speed = 0
        failedAt = null
        job = scope.launch(start = CoroutineStart.ATOMIC) {
            var step = InstallStep.Java
            var detail = ""
            val ticker = launch {
                var last = 0L
                while (isActive) {
                    delay(500)
                    val now = progress.bytes.get()
                    withContext(Dispatchers.Main) {
                        if (taskId != id || !running) return@withContext
                        speed = (now - last) * 2
                        if (stage is InstallStage.Running) stage = InstallStage.Running(step, detail,
                            progress.bytes.get().coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                            progress.totalBytes.get().coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), now)
                    }
                    last = now
                }
            }
            val result: InstallStage = try {
                currentCoroutineContext().ensureActive()
                GameInstaller.install(app, req, progress) { s ->
                    if (s is InstallStage.Running) { step = s.step; detail = s.detail }
                }
                currentCoroutineContext().ensureActive()
                InstallStage.Finished(req.name)
            } catch (e: CancellationException) {
                InstallStage.Failed("已取消安装。已下载的文件会保留，重试时跳过。", cancelled = true)
            } catch (e: Exception) {
                if (!isActive) InstallStage.Failed("已取消安装。已下载的文件会保留，重试时跳过。", cancelled = true)
                else InstallStage.Failed(e.message ?: e.javaClass.simpleName)
            } finally {
                ticker.cancel()
            }
            withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                if (taskId == id) stage = result
                val title = "任务 #$id · 安装 ${req.name}"
                when (result) {
                    is InstallStage.Finished -> DownloadResults.publish(DownloadResult(id, title,
                        "版本「${result.versionName}」下载完成", PclToastTheme.Green, versionName = result.versionName))
                    is InstallStage.Failed -> DownloadResults.publish(DownloadResult(id, title,
                        if (result.cancelled) "已取消安装「${req.name}」" else "版本「${req.name}」安装失败",
                        if (result.cancelled) PclToastTheme.Blue else PclToastTheme.Red,
                        failure = if (result.cancelled) null else DownloadFailure(req.name, step.label(req), result.message)))
                    else -> Unit
                }
                if (taskId == id) {
                    if (result is InstallStage.Failed && !result.cancelled) failedAt = step
                    stage = result
                    speed = 0
                    kotlinx.coroutines.yield()
                    dismiss(id)
                }
            }
        }
    }

    fun cancel(id: Int? = taskId) { if (taskId == id && running) job?.cancel() }

    /** 结果已入队后只清理对应任务，旧任务不能清掉新会话。 */
    fun dismiss(id: Int? = taskId) {
        if (taskId == id && !running) {
            stage = null; request = null; steps = emptyList(); failedAt = null; taskId = null; job = null
        }
    }

    /** 总进度 0..1：已完成步骤 + 当前步骤内的文件比例。 */
    fun overall(): Float {
        val s = stage
        if (s is InstallStage.Finished) return 1f
        val list = steps.ifEmpty { return 0f }
        val r = s as? InstallStage.Running ?: return 0f
        val i = list.indexOf(r.step).coerceAtLeast(0)
        val inside = if (r.total > 0) r.done.toFloat() / r.total else 0f
        return ((i + inside) / list.size).coerceIn(0f, 1f)
    }

}
