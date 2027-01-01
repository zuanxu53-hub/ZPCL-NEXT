package dev.zpcl.nextlab

import android.content.Context
import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ModpackRequest(val file: CatalogFile?, var name: String = "", val source: DownloadSource = DownloadSource.Auto, val localArchive: File? = null, val displayName: String? = null)
internal enum class ModpackStep { Package, Parse, Name, Dependencies, Overrides, Game, Finish }
internal sealed interface ModpackStage {
    data class Running(
        val step: ModpackStep, val detail: String, val done: Int = 0, val total: Int = 0,
        val substep: Int = 0, val substeps: Int = 1,
    ) : ModpackStage {
        val remaining: Int get() = when (step) {
            ModpackStep.Package -> 1
            else -> (total - done).coerceAtLeast(0)
        }

        // 按安装阶段计总进度，原版安装阶段再按实际安装计划细分。
        fun overall(): Float {
            val fraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
            val inside = (substep + fraction) / substeps
            return ((step.ordinal + inside) / ModpackStep.Finish.ordinal).coerceIn(0f, 1f)
        }
    }
    data class AwaitingName(val defaultName: String) : ModpackStage
    data class Finished(val versionName: String) : ModpackStage
    data class Failed(val message: String, val cancelled: Boolean = false) : ModpackStage
}

internal data class ParsedModpack(
    val format: Format,
    val gameVersion: String,
    val loader: VanillaLoader?,
    val loaderVersion: String?,
    val files: List<PackFile>,
    val overrides: List<String>,
    val name: String,
) { enum class Format { MODRINTH, CURSEFORGE } }
internal data class PackFile(val path: String, val downloads: List<String>, val sha1: String?, val size: Long?, val sha512: String? = null, val curse: CurseRef? = null)
internal data class CurseRef(val project: Int, val file: Int)

internal object ModpackArchive {
    private const val MAX_ENTRIES = 30_000
    private const val MAX_MANIFEST = 8L * 1024 * 1024
    private const val MAX_OVERRIDE_TOTAL = 2L * 1024 * 1024 * 1024

    private val sha1 = Regex("[0-9a-f]{40}")

    fun parse(file: File): ParsedModpack = ZipFile(file).use { zip ->
        require(zip.size() in 1..MAX_ENTRIES) { "整合包文件数量异常。" }
        // 整合包可能由文件管理器重新压缩，保留了外层目录、./ 或 Windows 分隔符。
        val candidates = zip.entries().asSequence().filterNot { it.isDirectory }.filter {
            val path = archivePath(it.name)
            val filename = path.substringAfterLast('/')
            !path.startsWith("__MACOSX/") && (filename.equals("modrinth.index.json", true) ||
                filename.equals("manifest.json", true))
        }.groupBy { archivePath(it.name).count { c -> c == '/' } }
        val manifests = candidates.minByOrNull { it.key }?.value.orEmpty()
        require(manifests.size <= 1) { "压缩包中有多份整合包清单，请单独选择一个整合包。" }
        val manifest = manifests.singleOrNull() ?: throw IOException(
            "未找到 modrinth.index.json 或 manifest.json。请检查是否选择了客户端整合包，或解压外层 ZIP 后选择其中的 .mrpack 文件。"
        )
        val path = safeRelative(archivePath(manifest.name))
        val base = path.removeSuffix(path.substringAfterLast('/'))
        val mr = manifest.takeIf { path.substringAfterLast('/').equals("modrinth.index.json", true) }
        val pack = when {
            mr != null -> {
                require(mr.size in 1..MAX_MANIFEST) { "Modrinth 清单大小异常。" }
                val root = zip.getInputStream(mr).use { JsonParser.parseReader(it.bufferedReader()).asJsonObject }
                require(root.get("game")?.asString == "minecraft") { "此 mrpack 不是 Minecraft 整合包。" }
                val packName = cleanPackName(root.get("name")?.asString, file.nameWithoutExtension)
                val dependencies = root.getAsJsonObject("dependencies") ?: throw IOException("缺少 Modrinth 依赖清单。")
                val game = validGame(dependencies.get("minecraft")?.asString)
                val loaders = listOf("fabric-loader" to "fabric", "forge" to "forge", "neoforge" to "neoforge", "quilt-loader" to "quilt")
                    .mapNotNull { (key, id) -> dependencies.get(key)?.asString?.let { loader(id, it) } }
                require(loaders.size <= 1) { "整合包同时声明了多个主加载器，无法安全安装。" }
                val files = root.getAsJsonArray("files")?.mapNotNull { item ->
                    val row = item.asJsonObject
                    if (row.getAsJsonObject("env")?.get("client")?.asString == "unsupported") return@mapNotNull null
                    val path = safeRelative(row.get("path")?.asString)
                    require(listOf("mods/", "resourcepacks/", "shaderpacks/", "config/", "defaultconfigs/", "schematics/", "datapacks/", "kubejs/", "scripts/").any { path.startsWith(it, true) }) {
                        "Modrinth 清单包含不支持的游戏目录文件：$path"
                    }
                    val hash = row.getAsJsonObject("hashes")?.get("sha1")?.asString?.lowercase()
                    require(hash == null || sha1.matches(hash)) { "文件 SHA-1 格式无效：$path" }
                    val strong = row.getAsJsonObject("hashes")?.get("sha512")?.asString?.lowercase()
                    require(strong == null || Regex("[0-9a-f]{128}").matches(strong)) { "SHA-512 格式无效：$path" }
                    require(hash != null || strong != null) { "文件缺少校验值：$path" }
                    val urls = row.getAsJsonArray("downloads")?.map { DownloadMirror.encodeSpaces(it.asString) }.orEmpty().filter(::trustedPackUrl).distinct()
                    require(urls.isNotEmpty()) { "没有可用的下载地址：$path" }
                    val size = row.get("fileSize")?.asLong
                    require(size == null || size >= 0) { "文件大小无效：$path" }
                    PackFile(path, urls, hash, size, strong)
                } ?: throw IOException("缺少 Modrinth 文件列表。")
                val overrides = listOf("overrides", "client-overrides")
                ParsedModpack(ParsedModpack.Format.MODRINTH, game, loaders.firstOrNull()?.first, loaders.firstOrNull()?.second, files, overrides, packName)
            }
            else -> {
                val cf = manifest
                require(cf.size in 1..MAX_MANIFEST) { "CurseForge 清单大小异常。" }
                val root = zip.getInputStream(cf).use { JsonParser.parseReader(it.bufferedReader()).asJsonObject }
                require(root.get("manifestType")?.asString == "minecraftModpack") { "不支持的 CurseForge 整合包类型。" }
                val packName = cleanPackName(root.get("name")?.asString, file.nameWithoutExtension)
                val game = validGame(root.getAsJsonObject("minecraft")?.get("version")?.asString)
                val loaderRows = root.getAsJsonObject("minecraft")?.getAsJsonArray("modLoaders")?.map { it.asJsonObject.get("id")?.asString.orEmpty() }.orEmpty()
                val loaders = loaderRows.mapNotNull(::parseCfLoader)
                require(loaderRows.size == loaders.size && loaders.size <= 1) { "CurseForge 清单使用了暂不支持的加载器。" }
                val files = root.getAsJsonArray("files")?.map { item ->
                    val row = item.asJsonObject
                    fun number(key: String) = row.get(key)?.asString?.toIntOrNull()?.takeIf { it > 0 }
                        ?: throw IOException("CurseForge 文件编号无效：$key")
                    val ref = CurseRef(number("projectID"), number("fileID"))
                    PackFile("", emptyList(), null, null, curse = ref)
                }?.distinct() ?: throw IOException("缺少 CurseForge 文件列表。")
                val overrides = listOf(safeRelative((root.get("overrides")?.asString ?: "overrides").trimEnd('/')))
                ParsedModpack(ParsedModpack.Format.CURSEFORGE, game, loaders.firstOrNull()?.first, loaders.firstOrNull()?.second, files, overrides, packName)
            }
        }
        require(pack.files.size <= MAX_ENTRIES) { "清单文件数量超出限制。" }
        val located = pack.copy(overrides = pack.overrides.map { base + it })
        overrides(zip, located.overrides)
        located
    }

    fun trustedPackUrl(raw: String): Boolean {
        val u = runCatching { URI(raw) }.getOrNull() ?: return false
        return u.scheme == "https" && u.host in setOf("cdn.modrinth.com", "cdn-raw.modrinth.com",
            "edge.forgecdn.net", "mediafilez.forgecdn.net", "mod.mcimirror.top") &&
            u.userInfo == null && (u.port == -1 || u.port == 443) && u.fragment == null && u.path.length > 1
    }

    fun safeRelative(raw: String?): String {
        val value = raw?.replace('\\', '/')?.takeIf { it.isNotBlank() && it.length <= 512 } ?: throw IOException("整合包包含空或过长的文件路径。")
        require(!value.startsWith('/') && !value.startsWith("~") && !Regex("^[A-Za-z]:").containsMatchIn(value)) { "整合包包含绝对路径。" }
        val parts = value.split('/')
        require(parts.all { it.isNotEmpty() && it != "." && it != ".." && it.length <= 255 &&
            !it.endsWith('.') && !it.endsWith(' ') && it.none { c -> c.isISOControl() || c in ":*?\"<>|" } }) { "整合包包含不安全路径：$value" }
        return parts.joinToString("/")
    }

    private fun archivePath(raw: String): String = raw.replace('\\', '/').removePrefix("./")

    fun overrides(zip: ZipFile, prefixes: List<String>): Map<String, java.util.zip.ZipEntry> {
        val result = linkedMapOf<String, java.util.zip.ZipEntry>()
        var total = 0L
        for (prefix in prefixes) {
            val seen = hashSetOf<String>()
            for (entry in zip.entries().asSequence()) {
                val name = archivePath(entry.name)
                if (entry.isDirectory || !name.startsWith("$prefix/", ignoreCase = true)) continue
                val path = safeRelative(name.substring(prefix.length + 1))
                require(seen.add(path.lowercase())) { "重复的覆盖文件：$path" }
                require(entry.size in 0..(MAX_OVERRIDE_TOTAL - total)) { "覆盖文件大小超出限制：$path" }
                total += entry.size
                result[path] = entry // 客户端覆盖优先于通用覆盖
            }
        }
        return result
    }

    private fun cleanPackName(raw: String?, fallback: String): String = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 80 && it.none(Char::isISOControl) } ?: fallback.take(80)
    private fun validGame(raw: String?): String = raw?.takeIf(GameLayout::validName) ?: throw IOException("Minecraft 版本号无效。")
    private fun loader(id: String, version: String): Pair<VanillaLoader, String> {
        require(Regex("[A-Za-z0-9._+-]{1,96}").matches(version)) { "加载器版本格式无效。" }
        return (when (id) { "fabric" -> VanillaLoader.Fabric; "forge" -> VanillaLoader.Forge; "neoforge" -> VanillaLoader.NeoForge; "quilt" -> VanillaLoader.Quilt; else -> throw IOException("不支持的加载器。") }) to version
    }
    private fun parseCfLoader(raw: String): Pair<VanillaLoader, String>? {
        val parts = raw.replaceFirst(Regex("^(fabric|quilt)-loader-", RegexOption.IGNORE_CASE), "$1-").split('-', limit = 2)
        if (parts.size != 2) return null
        return when (parts[0].lowercase()) { "fabric" -> loader("fabric", parts[1]); "forge" -> loader("forge", parts[1]); "neoforge" -> loader("neoforge", parts[1]); "quilt" -> loader("quilt", parts[1]); else -> null }
    }
}

internal object ModpackInstaller {
    fun curseFile(ref: CurseRef, response: String): PackFile {
        val data = JsonParser.parseString(response).asJsonObject.getAsJsonObject("data")
            ?: throw IOException("找不到 CurseForge 文件 $ref")
        require(data.get("id")?.asInt == ref.file && data.get("modId")?.asInt == ref.project) { "CurseForge 返回的文件编号不匹配：$ref" }
        val name = ModpackArchive.safeRelative(data.get("fileName")?.asString)
        require('/' !in name) { "CurseForge 文件名无效：$name" }
        val folder = when {
            name.endsWith(".jar", true) -> "mods"
            name.endsWith(".zip", true) -> "resourcepacks"
            else -> throw IOException("无法识别 CurseForge 文件类型：$name")
        }
        val hash = data.getAsJsonArray("hashes")?.firstOrNull { it.asJsonObject.get("algo")?.asInt == 1 }
            ?.asJsonObject?.get("value")?.asString?.lowercase()
        require(hash != null && Regex("[0-9a-f]{40}").matches(hash)) { "缺少有效的 SHA-1：$name" }
        val size = data.get("fileLength")?.asLong
        require(size == null || size > 0) { "文件大小无效：$name" }
        val encoded = java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        val fallback = "https://edge.forgecdn.net/files/${ref.file / 1000}/${ref.file % 1000}/$encoded"
        val remote = data.get("downloadUrl")?.takeUnless { it.isJsonNull }?.asString
        return PackFile("$folder/$name", listOfNotNull(remote, fallback).map(DownloadMirror::encodeSpaces).filter(ModpackArchive::trustedPackUrl).distinct(), hash, size)
    }

    fun checkPaths(paths: List<String>, name: String) {
        val seen = hashSetOf<String>()
        val dirs = hashSetOf<String>()
        for (raw in paths) {
            val path = ModpackArchive.safeRelative(raw).lowercase()
            val top = path.substringBefore('/')
            require(top !in setOf("$name.json".lowercase(), "$name.jar".lowercase(), "versions", "libraries", "natives") &&
                !path.endsWith(".part") && !path.endsWith(".segpart")) { "整合包包含保留路径：$raw" }
            require(seen.add(path) && path !in dirs) { "重复或冲突的文件：$raw" }
            var parent = path.substringBeforeLast('/', "")
            while (parent.isNotEmpty()) {
                require(parent !in seen) { "文件与目录冲突：$raw" }
                dirs.add(parent)
                parent = parent.substringBeforeLast('/', "")
            }
        }
    }

    suspend fun extract(zip: ZipFile, entries: Map<String, java.util.zip.ZipEntry>, dir: File, report: (ModpackStage) -> Unit) {
        val buffer = ByteArray(65536)
        val job = currentCoroutineContext()
        entries.entries.forEachIndexed { index, (path, entry) ->
            job.ensureActive()
            val out = File(dir, ModpackArchive.safeRelative(path))
            require(out.canonicalFile.toPath().startsWith(dir.canonicalFile.toPath())) { "覆盖路径越界：$path" }
            out.parentFile!!.mkdirs()
            val crc = java.util.zip.CRC32()
            var remaining = entry.size
            zip.getInputStream(entry).use { input ->
                java.nio.file.Files.newOutputStream(out.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW).buffered().use { sink ->
                    while (true) {
                        job.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        remaining -= n
                        require(remaining >= 0) { "覆盖文件过大：$path" }
                        crc.update(buffer, 0, n)
                        sink.write(buffer, 0, n)
                    }
                }
            }
            require(remaining == 0L && crc.value == entry.crc) { "覆盖文件损坏：$path" }
            if (index % 64 == 0 || index + 1 == entries.size)
                report(ModpackStage.Running(ModpackStep.Overrides, path, index + 1, entries.size))
        }
    }

    /** 只从已安装实例的资源目录复用文件。复制后校验，避免共享文件被另一实例改写。 */
    internal fun localFiles(root: File, files: List<PackFile>): Map<String, List<File>> {
        val folders = setOf("mods", "resourcepacks", "shaderpacks")
        val wanted = files.mapTo(hashSetOf()) { it.path }
        val index = mutableMapOf<String, MutableList<File>>()
        val versions = File(root, "versions").listFiles().orEmpty()
        for (instance in listOf(root) + versions) {
            if (!instance.isDirectory || java.nio.file.Files.isSymbolicLink(instance.toPath())) continue
            for (folder in folders) {
                val source = File(instance, folder)
                if (java.nio.file.Files.isSymbolicLink(source.toPath())) continue
                for (file in source.listFiles().orEmpty()) {
                    val path = folder + "/" + file.name.removeSuffix(".disabled")
                    if (path !in wanted || !file.isFile || java.nio.file.Files.isSymbolicLink(file.toPath())) continue
                    index.getOrPut(path) { mutableListOf() }.add(file)
                }
            }
        }
        return index
    }

    internal fun reuse(task: DownloadTask, candidates: List<File>): Boolean {
        if (task.sha1 == null && task.sha512 == null) return false
        for (source in candidates) {
            if (task.size != null && source.length() != task.size) continue
            try {
                source.copyTo(task.target, bufferSize = 64 * 1024)
                if (GameDownloader.satisfied(task)) return true
            } catch (_: IOException) {
                // 本地副本不可用时继续尝试其他实例或下载。
            }
            task.target.delete()
        }
        return false
    }

    private suspend fun prepare(archive: File, pack: ParsedModpack, dir: File, request: ModpackRequest,
                                progress: DownloadProgress, report: (ModpackStage) -> Unit) {
        val sections = if (pack.format == ParsedModpack.Format.MODRINTH) 2 else 3
        val files = if (pack.format == ParsedModpack.Format.MODRINTH) pack.files else {
            val count = pack.files.size
            val resolved = arrayOfNulls<PackFile>(count)
            val done = java.util.concurrent.atomic.AtomicInteger()
            report(ModpackStage.Running(ModpackStep.Dependencies, "解析整合包文件", 0, count, 0, sections))
            GameDownloader.runQueue(count, GameDownloader.defaultParallel.coerceAtMost(8)) { index ->
                val ref = requireNotNull(pack.files[index].curse)
                val url = "https://mod.mcimirror.top/curseforge/v1/mods/${ref.project}/files/${ref.file}"
                resolved[index] = curseFile(ref, GameDownloader.text(url, request.source))
                val completed = done.incrementAndGet()
                if (completed % 8 == 0 || completed == count)
                    report(ModpackStage.Running(ModpackStep.Dependencies, "解析整合包文件", completed, count, 0, sections))
            }
            resolved.requireNoNulls().asList()
        }
        ZipFile(archive).use { zip ->
            val entries = ModpackArchive.overrides(zip, pack.overrides)
            checkPaths(files.map { it.path } + entries.keys, request.name)
            val tasks = files.map {
                DownloadTask(File(dir, it.path), it.downloads.first(), it.sha1, it.size, it.downloads.drop(1), it.sha512)
            }
            val local = localFiles(requireNotNull(dir.parentFile), files)
            val pending = java.util.concurrent.ConcurrentLinkedQueue<DownloadTask>()
            progress.bytes.set(0)
            progress.doneFiles.set(0)
            progress.totalFiles.set(tasks.size)
            report(ModpackStage.Running(ModpackStep.Dependencies, "校验并复用本地模组", 0, tasks.size, sections - 2, sections))
            GameDownloader.runQueue(tasks.size, 4) { index ->
                val task = tasks[index]
                if (!reuse(task, local[files[index].path].orEmpty())) pending.add(task)
                progress.doneFiles.incrementAndGet()
            }
            val reused = tasks.size - pending.size
            progress.doneFiles.set(reused)
            progress.totalFiles.set(reused)
            report(ModpackStage.Running(ModpackStep.Dependencies, "下载整合包文件（已复用 $reused 个）", reused, tasks.size, sections - 1, sections))
            GameDownloader.fetchAll(pending.toList(), request.source, progress, modpack = true)
            report(ModpackStage.Running(ModpackStep.Overrides, "安装整合包配置文件", 0, entries.size))
            extract(zip, entries, dir, report)
        }
    }

    suspend fun install(context: Context, request: ModpackRequest, progress: DownloadProgress,
                        report: (ModpackStage) -> Unit, awaitName: suspend (String) -> String) = withContext(Dispatchers.IO) {
        val archive = request.localArchive ?: File(context.cacheDir, "modpack-${java.util.UUID.randomUUID()}.zip")
        try {
            if (request.localArchive == null) {
                val file = request.file ?: throw IOException("整合包文件信息缺失。")
                val url = file.url ?: throw IOException("平台没有提供整合包下载地址。")
                report(ModpackStage.Running(ModpackStep.Package, "下载整合包"))
                val source = if (request.source == DownloadSource.Auto) DownloadSource.Official else request.source
                progress.totalBytes.set(file.sizeBytes ?: 0L)
                GameDownloader.fetch(DownloadTask(archive, url, file.sha1, file.sizeBytes), source, progress)
            }
            report(ModpackStage.Running(ModpackStep.Parse, "解析整合包清单"))
            val parsed = ModpackArchive.parse(archive)
            val versions = OnlineCatalog.versions().versions
            val version = versions.firstOrNull { it.id == parsed.gameVersion }
                ?: throw IOException("找不到 Minecraft ${parsed.gameVersion}。")
            val root = GameLayout.root(context).canonicalFile
            val reserved = versions.mapTo(hashSetOf()) { it.id.lowercase() }
            val name = awaitName(suggestName(root, parsed.name, reserved)).trim()
            require(GameLayout.validName(name)) { "实例名只能包含英文字母、数字和 . _ + -（最多 64 个字符）。" }
            require(name.lowercase() !in reserved) { "实例名与原版游戏版本号相同，请换一个名称。" }
            request.name = name
            val target = GameLayout.versionJson(root, name).parentFile!!
            target.parentFile!!.mkdirs()
            require(target.canonicalFile == target && !target.exists()) { "版本目录已存在或无效，请换一个名称。" }
            val staging = java.nio.file.Files.createTempDirectory(root.toPath(), ".pack-").toFile()
            try {
                prepare(archive, parsed, staging, request, progress, report)
                ensureActive()
                if (!target.mkdir()) throw IOException("无法创建独立实例目录：$name")
                try {
                    val installReq = InstallRequest(version, name, parsed.loader, parsed.loaderVersion, request.source)
                    val plan = InstallStep.plan(installReq)
                    report(ModpackStage.Running(ModpackStep.Game, "安装 Minecraft ${parsed.gameVersion}"))
                    GameInstaller.install(context, installReq, progress) { stage ->
                        if (stage is InstallStage.Running) report(ModpackStage.Running(ModpackStep.Game,
                            stage.step.label(installReq) + stage.detail.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
                            progress.doneFiles.get(), progress.totalFiles.get(),
                            plan.indexOf(stage.step).coerceAtLeast(0), plan.size))
                    }
                    GameLayout.resolve(root, name)
                    ensureActive()
                    val children = staging.listFiles() ?: throw IOException("无法读取整合包临时目录。")
                    for (child in children) {
                        val out = File(target, child.name)
                        if (out.exists() || !child.renameTo(out)) throw IOException("无法安装文件：${child.name}")
                    }
                    VersionSettings.write(context, name, VersionSettings.read(context, name).copy(isolation = Tri.ON, gamePath = ""))
                } catch (failure: Throwable) {
                    target.deleteRecursively()
                    throw failure
                }
            } finally {
                staging.deleteRecursively()
            }
        } finally {
            // 本地导入使用文件选择器创建的缓存副本。
            if (archive.parentFile == context.cacheDir && archive.name.startsWith("modpack-")) archive.delete()
        }
        Unit
    }

    fun suggestName(root: File, packName: String, reserved: Set<String>): String {
        val base = packName.lowercase().replace(Regex("[^a-z0-9_+-]+"), "-")
            .trim('-', '_', '+').take(64).ifBlank { "modpack" }
        var suggested = base
        var number = 2
        while (suggested in reserved || GameLayout.versionJson(root, suggested).parentFile!!.exists()) {
            val suffix = "-${number++}"
            suggested = base.take(64 - suffix.length) + suffix
        }
        return suggested
    }
}
