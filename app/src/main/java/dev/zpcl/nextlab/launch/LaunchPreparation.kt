/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 启动前的准备：刷新账号 → 检查并补全游戏文件 → 交给启动流程。
 *
 * 顺序与 ZPCL（`game/launch/GameLaunchFlow.kt` 的 `buildLaunchPhases`）一致：
 *   1. 账号校验 / 刷新（离线账号跳过）
 *   2. 校验并修复游戏文件（ZPCL 的 `DownloadMode.VERIFY_AND_REPAIR`）
 *   3. 启动游戏
 *
 * 「怎么补」复用 Next 已有的 GameDownloader：逐文件比对大小与 SHA-1，
 * 通过的文件跳过，只补缺失或损坏的。
 */
package dev.zpcl.nextlab

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 启动前的步骤，顺序即执行顺序；`label` 对应 PCL2 的
 * `LabLaunchingStage`（下载支持 / 校验文件 / 启动游戏）。
 */
internal enum class LaunchPhase(val label: String) {
    ACCOUNT("检查账号"),
    MODS("检查模组"),
    FILES("检查游戏文件"),
    LAUNCH("启动游戏"),
}

/**
 * 一次启动准备的进度快照。
 *
 * 字段与 PCL2 `PanLaunching` 的四个信息行一一对应：
 *   [phase] ← 启动阶段，[account] ← 登录方式，[percent] ← 启动进度，[speed] ← 下载速度
 */
internal data class LaunchProgress(
    val phase: LaunchPhase = LaunchPhase.ACCOUNT,
    /** 步骤内的细节文字，例如「正在补全 abc.jar」。 */
    val detail: String = "",
    val step: Int = 0,
    val totalSteps: Int = LaunchPhase.entries.size,
    val doneFiles: Long = 0,
    val totalFiles: Long = 0,
    val bytes: Long = 0,
    val totalBytes: Long = 0,
    /** 每秒下载量；只在真的有下载时用于显示「下载速度」行。 */
    val speed: Long = 0,
    /** 需要补全的文件数；0 表示文件完整。 */
    val repairFiles: Int = 0,
    val downloading: Boolean = false,
) {
    val stageText: String
        get() = when (phase) {
            LaunchPhase.ACCOUNT -> if (detail == "初始化") "初始化" else "登录"
            LaunchPhase.MODS -> "检查模组"
            LaunchPhase.FILES -> if (downloading) "补全文件" else "检查游戏完整性"
            LaunchPhase.LAUNCH -> "启动游戏"
        }

    /** 文件进度属于当前阶段，不会覆盖已经完成的账号步骤。 */
    val fraction: Float
        get() {
            val withinStage = when {
                totalBytes > 0 -> (bytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                totalFiles > 0 -> (doneFiles.toFloat() / totalFiles).coerceIn(0f, 1f)
                else -> 0f
            }
            return if (totalSteps > 0) ((step + withinStage) / totalSteps).coerceIn(0f, 1f) else withinStage
        }

    /** 与 PCL2 的 `LabLaunchingProgress` 同样保留两位小数。 */
    val percentText: String get() = "%.2f %%".format(fraction * 100)
}

/** 校验启动实际使用的游戏文件；APK 自带的运行时由启动器自己的准备流程负责。 */
internal object LaunchPreparation {
    private val repairLock = Mutex() // 不让相邻的两次启动同时写共享的 .part 文件。
    private val hashPattern = Regex("[0-9a-fA-F]{40}")
    private val pathPart = Regex("[A-Za-z0-9_.+@-]+")
    private val officialMetaHosts = setOf("piston-meta.mojang.com", "launchermeta.mojang.com")

    /** 进度在调用方协程上下文通知；磁盘检查和下载在 IO 上执行。 */
    suspend fun checkAndRepair(context: Context, versionId: String, onProgress: (LaunchProgress) -> Unit) {
        repairLock.withLock {
            val (root, source) = withContext(Dispatchers.IO) {
                GameLayout.root(context) to SystemSetup.ensureLoaded(context).gameDownloadSource.toDownloadSource()
            }
            checkAndRepair(root, versionId, onProgress, officialVersion = { id ->
                OnlineCatalog.versions().versions.firstOrNull { it.id == id }
            }, fetchOne = { task, progress -> GameDownloader.fetch(task, source, progress) },
                fetchAll = { tasks, progress -> GameDownloader.fetchAll(tasks, source, progress) })
        }
    }

    /** 可注入清单和传输，单测不依赖网络或 Android 框架。 */
    internal suspend fun checkAndRepair(
        root: File,
        versionId: String,
        onProgress: (LaunchProgress) -> Unit,
        officialVersion: suspend (String) -> OnlineVersion?,
        fetchOne: suspend (DownloadTask, DownloadProgress) -> Unit,
        fetchAll: suspend (List<DownloadTask>, DownloadProgress) -> Unit,
    ) {
        val base = withContext(Dispatchers.IO) { root.canonicalFile }
        var prerequisiteRepairs = 0
        var metadataFiles = 0L

        suspend fun emit(progress: LaunchProgress) {
            currentCoroutineContext().ensureActive()
            onProgress(progress)
        }
        suspend fun notice(detail: String) = emit(LaunchProgress(phase = LaunchPhase.FILES,
            detail = detail, repairFiles = prerequisiteRepairs))

        // 轮询只存在于下载期间，没有独立 scope，也不在取消/失败的 finally 里发成功快照。
        suspend fun download(tasks: List<DownloadTask>, detail: String, checked: Long = 0,
                             total: Long = 0, single: Boolean = false) = coroutineScope {
            val progress = DownloadProgress()
            val knownBytes = if (total > 0 && tasks.all { it.size != null }) tasks.sumOf { it.size!! } else 0
            val repairCount = prerequisiteRepairs + if (total > 0) tasks.size else 0
            emit(LaunchProgress(phase = LaunchPhase.FILES, detail = detail,
                doneFiles = checked, totalFiles = total, totalBytes = knownBytes, repairFiles = repairCount, downloading = true))
            val watcher = launch {
                var lastTime = System.nanoTime()
                var lastBytes = 0L
                while (true) {
                    delay(200)
                    val now = System.nanoTime()
                    val bytes = progress.bytes.get().coerceAtLeast(0)
                    val speed = ((bytes - lastBytes).coerceAtLeast(0).toDouble() * 1_000_000_000 /
                        (now - lastTime).coerceAtLeast(1)).toLong()
                    emit(LaunchProgress(phase = LaunchPhase.FILES, detail = detail, doneFiles = checked +
                        progress.doneFiles.get(), totalFiles = total, bytes = bytes, totalBytes = knownBytes,
                        speed = speed, repairFiles = repairCount, downloading = true))
                    lastBytes = bytes
                    lastTime = now
                }
            }
            try {
                withContext(Dispatchers.IO) {
                    tasks.forEach { validatePartPaths(it.target) }
                    if (single) fetchOne(tasks.single(), progress) else fetchAll(tasks, progress)
                }
            } finally {
                watcher.cancelAndJoin()
            }
        }

        val ancestors = HashSet<String>()
        suspend fun resolve(id: String, depth: Int): VersionProfile {
            currentCoroutineContext().ensureActive()
            if (!GameLayout.validName(id)) throw IOException("无效的版本 ID：$id")
            if (depth >= 4 || !ancestors.add(id)) throw IOException("版本继承层级异常：$id")
            val relative = "versions/$id/$id.json"
            val file = withContext(Dispatchers.IO) { safeDestination(base, relative) }
            if (withContext(Dispatchers.IO) { Files.notExists(file.toPath()) }) {
                notice("正在查找 $id 的官方版本元数据…")
                val official = officialVersion(id)?.takeIf { it.id == id }
                    ?: throw IOException("缺少版本文件 $id.json，且官方清单没有这个版本。请在「下载」中重新安装实例。")
                val url = official.url?.takeIf(::isOfficialMetadataUrl)
                    ?: throw IOException("官方清单缺少 $id 的可信元数据地址。")
                val hash = official.sha1?.takeIf(hashPattern::matches)
                    ?: throw IOException("官方清单缺少 $id 的有效 SHA-1。")
                val task = DownloadTask(file, url, hash.lowercase(), null)
                prerequisiteRepairs++
                download(listOf(task), "正在补全 $id.json…", single = true)
                withContext(Dispatchers.IO) { requireVerified(task) }
            }
            val json = withContext(Dispatchers.IO) { readRepairJson(file, "版本文件") }
            if (json.repairString("id") != id) throw IOException("版本文件 ID 不匹配：$id.json")
            val child = try { VersionProfile.parse(json) }
                catch (e: RuntimeException) { throw IOException("版本元数据无效：$id.json", e) }
            metadataFiles++
            if (!json.has("inheritsFrom")) return child
            val parent = json.repairString("inheritsFrom") ?: throw IOException("父版本 ID 无效：$id.json")
            return VersionProfile.merge(child, resolve(parent, depth + 1), json.has("minecraftArguments"))
        }

        notice("正在检查 $versionId 的版本文件…")
        val profile = resolve(versionId, 0)
        if (profile.mainClass.isBlank()) throw IOException("版本 ${profile.id} 缺少主类（mainClass）。")
        val candidates = withContext(Dispatchers.IO) { launchFiles(base, profile) }.toMutableList()
        profile.assetIndex?.let { index ->
            if (!GameLayout.validName(index.id)) throw IOException("资源索引 ID 无效：${index.id}")
            val task = withContext(Dispatchers.IO) {
                taskFor(base, RemoteFile("assets/indexes/${index.id}.json", index.url, index.sha1, index.size))
            }
            if (!withContext(Dispatchers.IO) { verified(task) }) {
                requireDownloadUrl(task)
                prerequisiteRepairs++
                download(listOf(task), "正在补全资源索引 ${index.id}…", single = true)
                withContext(Dispatchers.IO) { requireVerified(task) }
            }
            metadataFiles++
            // 阶段一的索引必须先通过大小 / SHA-1 校验，才可用于规划第二批资源对象。
            val assets = withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()
                AssetIndexReader.objects(task.target) { job.ensureActive() }.map { asset ->
                    job.ensureActive()
                    taskFor(base, RemoteFile(asset.path, asset.url, asset.sha1, asset.size))
                }
            }
            candidates.addAll(assets)
        }
        notice("正在核对客户端、启动依赖和资源对象…")
        val tasks = withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()
            candidates.filterNot { task ->
                job.ensureActive()
                verified(task)
            }.onEach(::requireDownloadUrl)
        }
        val total = metadataFiles + candidates.size
        if (tasks.isNotEmpty()) {
            download(tasks, "正在补全 ${tasks.size} 个游戏文件…", total - tasks.size, total)
            emit(LaunchProgress(phase = LaunchPhase.FILES, detail = "正在复核已修复的游戏文件…",
                doneFiles = total - tasks.size, totalFiles = total, repairFiles = prerequisiteRepairs + tasks.size))
            withContext(Dispatchers.IO) { tasks.forEach { requireVerified(it) } }
        }
        emit(LaunchProgress(phase = LaunchPhase.FILES, detail = "文件完整（已核对 $total 项）",
            doneFiles = total, totalFiles = total, repairFiles = prerequisiteRepairs + tasks.size))
    }

    /** 直接使用启动类路径选择逻辑，排除 APK 提供的占位项。 */
    private fun launchFiles(root: File, profile: VersionProfile): List<DownloadTask> {
        val bundledMarker = File(root, "__apk_lwjgl__")
        val remotes = profile.libraries.map { it.second } + listOfNotNull(profile.client)
        val byPath = remotes.groupBy { File(root, it.path) }
        return profile.classpath(root, bundledMarker).filter { it != bundledMarker }.map { file ->
            val entries = byPath.getValue(file).distinct()
            if (entries.size != 1) throw IOException("启动类路径的文件元数据冲突：${file.name}")
            val remote = entries.single()
            // library(...) adds its own prefix, which must not mask an absolute artifact path.
            if (remote.path.startsWith("libraries/") && !safeRelative(remote.path.removePrefix("libraries/")))
                throw IOException("依赖库路径无效：${remote.path}")
            taskFor(root, remote)
        }
    }

    private fun safeRelative(path: String): Boolean = path.split('/').all { part ->
        pathPart.matches(part) && part != "." && part != ".." && !part.endsWith('.')
    }

    private fun safeDestination(root: File, relative: String): File {
        if (!safeRelative(relative)) throw IOException("下载清单含不安全路径：$relative")
        var file = root
        for (part in relative.split('/')) {
            file = File(file, part)
            if (Files.isSymbolicLink(file.toPath())) throw IOException("下载路径不能经过符号链接：$relative")
        }
        if (!file.canonicalFile.toPath().startsWith(root.toPath()))
            throw IOException("下载目标越过游戏目录：$relative")
        return file
    }

    private fun validatePartPaths(target: File) {
        for (suffix in listOf(".part", ".segpart")) {
            if (Files.isSymbolicLink(File(target.parentFile, target.name + suffix).toPath()))
                throw IOException("下载临时文件不能是符号链接：${target.name}$suffix")
        }
    }

    private fun taskFor(root: File, remote: RemoteFile): DownloadTask {
        val target = safeDestination(root, remote.path)
        if (remote.size != null && remote.size < 0) throw IOException("文件大小无效：${remote.path}")
        if (remote.sha1 != null && !hashPattern.matches(remote.sha1)) throw IOException("SHA-1 无效：${remote.path}")
        return DownloadTask(target, remote.url.orEmpty(), remote.sha1?.lowercase(), remote.size)
    }

    private fun requireDownloadUrl(task: DownloadTask) {
        if (!DownloadMirror.allowed(task.url))
            throw IOException("${task.target.name} 缺失或损坏，且没有可用的可信下载地址。请在「下载」中重新安装实例。")
    }

    private fun isOfficialMetadataUrl(url: String): Boolean = DownloadMirror.allowed(url) &&
        URI(url).host in officialMetaHosts

    private suspend fun requireVerified(task: DownloadTask) {
        if (!verified(task)) throw IOException("补全后文件仍未通过校验：${task.target.name}")
    }

    private suspend fun verified(task: DownloadTask): Boolean {
        val job = currentCoroutineContext()
        job.ensureActive()
        val file = task.target
        if (!file.isFile || Files.isSymbolicLink(file.toPath())) return false
        val size = file.length()
        if (task.size != null && size != task.size || size == 0L && task.size != 0L) return false
        val expected = task.sha1 ?: return true // 部分加载器只声明路径，没有可用的摘要。
        val digest = MessageDigest.getInstance("SHA-1")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                job.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == expected
    }
}

private fun JsonObject.repairString(key: String): String? = get(key)
    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun readRepairJson(file: File, label: String): JsonObject = try {
    file.bufferedReader(Charsets.UTF_8).use { input ->
        com.google.gson.stream.JsonReader(input).use { reader ->
            reader.strictness = com.google.gson.Strictness.STRICT
            val json = JsonParser.parseReader(reader)
            if (!json.isJsonObject || reader.peek() != com.google.gson.stream.JsonToken.END_DOCUMENT)
                throw IOException("$label 不是有效的 JSON 对象：${file.name}")
            json.asJsonObject
        }
    }
} catch (e: RuntimeException) {
    throw IOException("$label 无法解析：${file.name}", e)
}

/** 资源索引：以内容散列定位和去重，绝不用索引中的资源名称拼接磁盘路径。 */
internal object AssetIndexReader {
    data class Entry(val path: String, val url: String, val sha1: String, val size: Long)
    private const val BASE = "https://resources.download.minecraft.net/"
    private val hashPattern = Regex("[0-9a-f]{40}")

    fun objects(indexFile: File, checkCancelled: () -> Unit = {}): List<Entry> {
        val root = readRepairJson(indexFile, "资源索引")
        val objects = root.get("objects") as? JsonObject ?: throw IOException("资源索引缺少 objects：${indexFile.name}")
        val entries = LinkedHashMap<String, Entry>()
        for ((key, value) in objects.entrySet()) {
            checkCancelled()
            val obj = value as? JsonObject ?: throw IOException("资源对象无效：$key")
            val hash = obj.repairString("hash")?.takeIf(hashPattern::matches)
                ?: throw IOException("资源对象 SHA-1 无效：$key")
            val size = obj.get("size")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asString?.toLongOrNull()?.takeIf { it >= 0 }
                ?: throw IOException("资源对象大小无效：$key")
            val rel = "${hash.take(2)}/$hash"
            val previous = entries.putIfAbsent(hash, Entry("assets/objects/$rel", BASE + rel, hash, size))
            if (previous != null && previous.size != size) throw IOException("资源对象大小冲突：$hash")
        }
        return entries.values.toList()
    }
}
