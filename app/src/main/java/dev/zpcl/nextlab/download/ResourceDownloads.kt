/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 社区资源：收藏与文件下载任务（进入右下角圆钮打开的下载管理）。
 */
package dev.zpcl.nextlab

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 资源收藏：存在 SharedPreferences，键为「来源:项目 id」，值为项目信息 JSON（供以后的收藏夹页使用）。 */
internal object ResourceFavorites {
    private const val PREFS = "resource_favorites"
    private val gson = Gson()
    /** 变化计数，界面据此刷新。 */
    var token by mutableStateOf(0); private set

    private fun key(p: CatalogProject) = "${p.source.name}:${p.id}"
    fun contains(context: Context, p: CatalogProject): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(key(p))

    /** 切换收藏状态，返回切换后是否已收藏。 */
    fun toggle(context: Context, p: CatalogProject, category: CatalogCategory): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = !prefs.contains(key(p))
        prefs.edit().apply {
            if (now) putString(key(p), JsonObject().apply {
                add("project", gson.toJsonTree(p)); addProperty("category", category.name)
                addProperty("time", System.currentTimeMillis())
            }.toString()) else remove(key(p))
        }.apply()
        token++
        return now
    }

    fun list(context: Context): List<Pair<CatalogProject, CatalogCategory>> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.values.mapNotNull { v ->
            runCatching {
                val o = JsonParser.parseString(v as String).asJsonObject
                gson.fromJson(o.get("project"), CatalogProject::class.java) to CatalogCategory.valueOf(o.get("category").asString)
            }.getOrNull()
        }
}

/** 三类下载任务共用进程内递增编号，终态结果独立于任务卡保留。 */
internal object DownloadTaskIds {
    private val next = AtomicInteger(1)
    fun allocate(): Int = next.getAndIncrement()
}

internal data class DownloadResult(
    val taskId: Int,
    val title: String,
    val message: String,
    val theme: PclToastTheme,
    val versionName: String? = null,
    val failure: DownloadFailure? = null,
    val rustInstalled: Boolean = false,
)

internal data class DownloadFailure(val version: String?, val step: String?, val message: String)

internal object DownloadResults {
    private val pending = mutableStateListOf<DownloadResult>()
    val next: DownloadResult? get() = pending.firstOrNull()

    fun publish(result: DownloadResult) { pending.add(result) }

    fun consume(result: DownloadResult): Boolean = pending.remove(result)
}

internal sealed interface FileJobState {
    data object Running : FileJobState
    data class Finished(val path: String) : FileJobState
    data class Failed(val message: String, val cancelled: Boolean = false) : FileJobState
}

internal sealed interface ComponentExtractState {
    data object Running : ComponentExtractState
    data object Finished : ComponentExtractState
    data class Failed(val message: String, val cancelled: Boolean = false) : ComponentExtractState
}

internal class ComponentExtractJob(val id: Int, val title: String, val steps: List<String>) {
    var state by mutableStateOf<ComponentExtractState>(ComponentExtractState.Running)
    var currentStep by mutableIntStateOf(0)
    var currentLabel by mutableStateOf("")
    internal var job: Job? = null
}

/** 首启组件展开任务：显示在「下载管理」，不经过网络下载队列。 */
internal object ComponentExtractSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val jobs = mutableStateListOf<ComponentExtractJob>()
    val activeCount get() = jobs.count { it.state == ComponentExtractState.Running }

    fun start(context: Context?, tasks: List<Pair<String, suspend () -> Unit>>, onFinished: () -> Unit = {}) {
        if (activeCount > 0) return
        val app = context?.applicationContext
        val item = ComponentExtractJob(DownloadTaskIds.allocate(), "解压启动组件", tasks.map { it.first })
        jobs.add(item)
        item.job = scope.launch(start = CoroutineStart.ATOMIC) {
            var result: ComponentExtractState = ComponentExtractState.Finished
            try {
                tasks.forEachIndexed { index, task ->
                    withContext(Dispatchers.Main) {
                        item.currentStep = index
                        item.currentLabel = task.first
                    }
                    task.second()
                }
                app?.let {
                    JavaRuntimes.markFirstExtractDone(it)
                    BundledComponents.markFirstRunDone(it)
                }
            } catch (e: CancellationException) {
                result = ComponentExtractState.Failed("已取消解压。", cancelled = true)
            } catch (e: Exception) {
                result = ComponentExtractState.Failed(e.message ?: e.javaClass.simpleName)
            }
            withContext(Dispatchers.Main + NonCancellable) {
                item.state = result
                if (result == ComponentExtractState.Finished) item.currentStep = tasks.size
                if (result == ComponentExtractState.Finished) onFinished()
                DownloadResults.publish(DownloadResult(item.id, "任务 #${item.id} · ${item.title}",
                    when (result) {
                        ComponentExtractState.Finished -> "启动组件解压完成。"
                        is ComponentExtractState.Failed -> if (result.cancelled) "启动组件解压已取消。" else "启动组件解压失败：${result.message}"
                        ComponentExtractState.Running -> ""
                    }, if (result == ComponentExtractState.Finished) PclToastTheme.Green else PclToastTheme.Red))
                // The download manager lists this collection directly; keep only active work there.
                // Terminal results are already delivered via DownloadResults above.
                jobs.remove(item)
            }
        }
    }

    fun cancel(item: ComponentExtractJob) { if (item.state == ComponentExtractState.Running) item.job?.cancel() }
}

internal class FileJob(val id: Int, val title: String, val versionName: String, val folder: String) {
    var state by mutableStateOf<FileJobState>(FileJobState.Running)
    var done by mutableLongStateOf(0L)
    var total by mutableLongStateOf(0L)
    internal var job: Job? = null
}

/** 资源文件下载会话：与安装会话并列显示在下载管理页。 */
internal object FileDownloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val jobs = mutableStateListOf<FileJob>()

    val activeCount: Int get() = jobs.count { it.state == FileJobState.Running }
    val running: Boolean get() = activeCount > 0

    /** 资源类别对应的游戏目录子文件夹；整合包不在此处理。 */
    fun folderOf(category: CatalogCategory): String? = when (category) {
        CatalogCategory.MOD -> "mods"
        CatalogCategory.RESOURCE_PACK -> "resourcepacks"
        CatalogCategory.SHADER -> "shaderpacks"
        CatalogCategory.WORLD -> "saves"
        CatalogCategory.MODPACK -> null
    }

    private val safeName = Regex("[^/\\\\:*?\"<>|\\x00-\\x1F\\x7F]{1,200}")
    fun validFileName(name: String) = safeName.matches(name) && name != "." && name != ".." && !name.startsWith(".")

    fun start(context: Context, file: CatalogFile, category: CatalogCategory, gameDir: File, versionName: String, rustMod: RustModFile? = null) {
        val url = file.url ?: throw IOException("该文件没有提供下载地址。")
        val folder = if (rustMod != null) (if (rustMod.native) "sunrise-native-mods" else "sunrise-mods") else folderOf(category) ?: throw IOException("整合包安装尚未接入。")
        if (!validFileName(file.name)) throw IOException("文件名不安全：${file.name}")
        val app = context.applicationContext
        val item = FileJob(DownloadTaskIds.allocate(), file.displayName ?: file.name, versionName, folder)
        item.total = file.sizeBytes ?: 0L
        enqueue(item) { progress ->
            val dir = File(gameDir, folder).also { it.mkdirs() }
            val target = if (category == CatalogCategory.WORLD) File(app.cacheDir, "world-downloads/${file.name}") else File(dir, file.name)
            target.parentFile?.mkdirs()
            val assetSource = SystemSetup.ensureLoaded(app).assetPlatformSource.toDownloadSource()
            if (rustMod != null) kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
                RustResources.install(rustMod, target, progress)
            } else GameDownloader.fetch(DownloadTask(target, url, file.sha1, file.sizeBytes), assetSource, progress)
            if (category == CatalogCategory.WORLD) {
                val world = extractWorld(target, dir)
                target.delete()
                world.path
            } else target.path
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun enqueue(item: FileJob, transfer: suspend (DownloadProgress) -> String) {
        jobs.add(item)
        item.job = scope.launch(start = CoroutineStart.ATOMIC) {
            val progress = DownloadProgress()
            val ticker = launch {
                while (isActive) {
                    delay(300)
                    val b = progress.bytes.get()
                    withContext(Dispatchers.Main) { if (jobs.any { it.id == item.id }) item.done = b }
                }
            }
            val result: FileJobState = try {
                FileJobState.Finished(transfer(progress))
            } catch (e: CancellationException) {
                FileJobState.Failed("已取消下载。", cancelled = true)
            } catch (e: Exception) {
                if (!isActive) FileJobState.Failed("已取消下载。", cancelled = true)
                else FileJobState.Failed(e.message ?: e.javaClass.simpleName)
            } finally { ticker.cancel() }
            withContext(Dispatchers.Main + NonCancellable) {
                item.state = result
                val title = "任务 #${item.id} · ${item.title}"
                when (result) {
                    is FileJobState.Finished -> {
                        item.done = maxOf(item.done, item.total)
                        DownloadResults.publish(DownloadResult(item.id, title,
                            "「${item.title}」已下载到 ${item.versionName}", PclToastTheme.Green))
                    }
                    is FileJobState.Failed -> DownloadResults.publish(DownloadResult(item.id, title,
                        if (result.cancelled) "已取消下载「${item.title}」" else "「${item.title}」下载失败：${result.message}",
                        if (result.cancelled) PclToastTheme.Blue else PclToastTheme.Red,
                        failure = if (result.cancelled) null else DownloadFailure(null, "下载到 ${item.folder}", result.message)))
                    FileJobState.Running -> Unit
                }
                jobs.remove(item)
            }
        }
    }

    fun cancel(item: FileJob) { if (item.state == FileJobState.Running) item.job?.cancel() }

    /** 存档压缩包：找到 level.dat 所在目录，解压为 saves/<目录名>，防止路径穿越。 */
    internal fun extractWorld(zip: File, saves: File): File = ZipFile(zip).use { z ->
        val entries = z.entries().toList()
        val levelDat = entries.filter { !it.isDirectory && it.name.substringAfterLast('/') == "level.dat" }
            .minByOrNull { it.name.count { c -> c == '/' } } ?: throw IOException("压缩包里没有找到存档（缺少 level.dat）")
        val prefix = levelDat.name.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        var name = prefix.trimEnd('/').substringAfterLast('/').ifEmpty { zip.nameWithoutExtension }
        if (!validFileName(name)) name = "world"
        var target = File(saves, name)
        var n = 1
        while (target.exists()) target = File(saves, "$name-${n++}")
        val root = target.canonicalFile
        for (e in entries) {
            if (!e.name.startsWith(prefix)) continue
            val rel = e.name.removePrefix(prefix)
            if (rel.isEmpty()) continue
            val out = File(root, rel).canonicalFile
            if (!out.path.startsWith(root.path + File.separator)) throw IOException("压缩包包含非法路径：${e.name}")
            if (e.isDirectory) { out.mkdirs(); continue }
            out.parentFile?.mkdirs()
            z.getInputStream(e).use { input -> out.outputStream().use { input.copyTo(it) } }
        }
        target
    }
}
