package dev.zpcl.nextlab

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import java.util.jar.JarFile
import java.util.zip.ZipFile

/**
 * Forge / NeoForge：按安装器 JAR 内公开的 install_profile.json 格式安装。
 * 新格式：补齐依赖 → 解出安装器自带的 maven/ 文件 → 逐个在 :game JVM 中运行 processors → 校验产物。
 * 旧格式（含 versionInfo）：直接解出 universal JAR 并写入版本 JSON。
 */
internal object ForgeInstaller {
    private val label = Regex("[A-Za-z0-9._+-]{1,96}")

    fun installerUrl(loader: VanillaLoader, game: String, version: String, forgeBranch: String? = null): String {
        require(label.matches(version)) { "加载器版本格式无效" }
        return when (loader) {
            VanillaLoader.Forge -> {
                val base = if (version.startsWith("$game-")) version else "$game-$version"
                // Forge Maven 对部分旧 build 使用 branch classifier（例如 1.9 的 12.16.1.1938-1.9.0）。
                // BMCLAPI 的 forge/minecraft/{game} 元数据提供 branch，这里由安装调用方解析后传入。
                val full = forgeBranch?.takeIf(label::matches)?.let { "$base-$it" } ?: base
                "https://maven.minecraftforge.net/net/minecraftforge/forge/$full/forge-$full-installer.jar"
            }
            VanillaLoader.NeoForge -> {
                val artifact = if (game == "1.20.1") "forge" else "neoforge"
                "https://maven.neoforged.net/releases/net/neoforged/$artifact/$version/$artifact-$version-installer.jar"
            }
            else -> throw IllegalArgumentException("不是 Forge 系加载器")
        }
    }

    /**
     * Forge BMCLAPI metadata row. Older Forge Maven artifacts may carry a branch classifier;
     * the branch and installer SHA-1 are published by `/forge/minecraft/{game}`.
     */
    internal data class ForgeArtifactInfo(val branch: String?, val installerSha1: String?)

    internal fun parseForgeArtifactInfo(json: String, game: String, version: String): ForgeArtifactInfo? {
        val rows = runCatching { JsonParser.parseString(json).asJsonArray }.getOrNull() ?: return null
        val row = rows.firstOrNull { element ->
            val o = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@firstOrNull false
            o.get("mcversion")?.takeIf { it.isJsonPrimitive }?.asString == game &&
                o.get("version")?.takeIf { it.isJsonPrimitive }?.asString == version
        }?.asJsonObject ?: return null
        val branch = row.get("branch")?.takeIf { it.isJsonPrimitive }?.asString
            ?.takeIf { label.matches(it) }
        val files = row.getAsJsonArray("files") ?: return ForgeArtifactInfo(branch, null)
        val installer = files.firstOrNull { file ->
            val o = file.takeIf { it.isJsonObject }?.asJsonObject ?: return@firstOrNull false
            o.get("category")?.takeIf { it.isJsonPrimitive }?.asString == "installer" &&
                o.get("format")?.takeIf { it.isJsonPrimitive }?.asString == "jar"
        }?.asJsonObject
        val sha1 = installer?.get("hash")?.takeIf { it.isJsonPrimitive }?.asString
            ?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{40}")) }
        return ForgeArtifactInfo(branch, sha1)
    }

    private suspend fun forgeArtifactInfo(game: String, version: String): ForgeArtifactInfo? {
        val url = "https://bmclapi2.bangbang93.com/forge/minecraft/$game"
        val json = runCatching { GameDownloader.text(url, DownloadSource.Mirror, limit = 12L * 1024 * 1024) }
            .getOrNull() ?: return null
        return parseForgeArtifactInfo(json, game, version)
    }

    suspend fun install(context: Context, root: File, req: InstallRequest, progress: DownloadProgress, tick: (String) -> Unit) {
        val loader = req.loader!!
        val version = req.loaderVersion ?: throw IOException("请选择加载器版本")
        tick("下载 ${loader.label} 安装器")
        val artifact = if (loader == VanillaLoader.Forge) forgeArtifactInfo(req.game.id, version) else null
        val url = installerUrl(loader, req.game.id, version, artifact?.branch)
        val installer = File(root, ".installers/" + url.substringAfterLast('/'))
        GameDownloader.fetch(DownloadTask(installer, url, artifact?.installerSha1, null), req.source)
        ZipFile(installer).use { zip ->
            val profile = zip.json("install_profile.json")
            if (profile.has("versionInfo")) return legacy(root, req, zip, profile, progress, tick)

            val versionJson = zip.json(profile.get("json")?.asString?.removePrefix("/") ?: "version.json")
            val libs = VersionProfile.parse(profile.withId("installer")).libraries +
                VersionProfile.parse(versionJson.withId(req.name)).libraries
            tick("下载 ${loader.label} 依赖库")
            val remote = ArrayList<DownloadTask>()
            for ((_, f) in libs.distinctBy { it.second.path }) {
                val target = File(root, f.path)
                val bundled = zip.getEntry("maven/" + f.path.removePrefix("libraries/"))
                when {
                    bundled != null -> extract(zip, bundled.name, target)
                    f.url != null -> remote += DownloadTask(target, f.url, f.sha1, f.size)
                }
            }
            GameDownloader.fetchAll(remote, req.source, progress)
            runProcessors(context, root, req, zip, installer, profile, progress, tick)
            versionJson.addProperty("id", req.name)
            GameInstaller.writeVersion(root, req.name, versionJson)
        }
    }

    private suspend fun legacy(root: File, req: InstallRequest, zip: ZipFile, profile: JsonObject,
                               progress: DownloadProgress, tick: (String) -> Unit) {
        val install = profile.getAsJsonObject("install")
        val coord = MavenCoord.parse(install.get("path").asString)
        extract(zip, install.get("filePath").asString, File(root, "libraries/" + coord.path))
        val info = profile.getAsJsonObject("versionInfo")
        info.addProperty("id", req.name)
        info.addProperty("inheritsFrom", req.game.id)
        info.remove("jar")
        tick("下载 Forge 依赖库")
        GameDownloader.fetchAll(VersionProfile.parse(info).libraries.mapNotNull { (_, f) ->
            f.url?.let { DownloadTask(File(root, f.path), it, f.sha1, f.size) }
        }, req.source, progress)
        GameInstaller.writeVersion(root, req.name, info)
    }

    // Some NeoForge profiles omit outputs for this step. The vanilla version
    // metadata remains authoritative even when the processor exits silently.
    internal fun mappingsTask(root: File, vanilla: JsonObject, args: List<String>): DownloadTask? {
        if (args.size != 8) return null
        val flags = args.chunked(2).associate { it[0] to it[1] }
        if (flags["--task"] != "DOWNLOAD_MOJMAPS" || flags["--side"] != "client") return null
        val id = vanilla.get("id")?.asString ?: return null
        if (flags["--version"] != id) return null
        val output = File(flags["--output"] ?: return null).canonicalFile
        val library = File(root, "libraries/net/minecraft/client").canonicalFile
        val dir = output.parentFile ?: return null
        if (dir.parentFile != library || !label.matches(dir.name) ||
            (dir.name != id && !dir.name.startsWith("$id-")) ||
            output.name != "client-${dir.name}-mappings.txt") return null
        val item = vanilla.getAsJsonObject("downloads")?.getAsJsonObject("client_mappings") ?: return null
        val sha = item.get("sha1")?.asString?.takeIf { it.matches(Regex("[a-fA-F0-9]{40}")) } ?: return null
        val size = item.get("size")?.asString?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        val url = item.get("url")?.asString?.takeIf { it.startsWith("https://") } ?: return null
        return DownloadTask(output, url, sha, size)
    }

    private suspend fun runProcessors(context: Context, root: File, req: InstallRequest, zip: ZipFile, installer: File,
                                      profile: JsonObject, progress: DownloadProgress, tick: (String) -> Unit) {
        val work = File(root, ".installers/work-${req.name.hashCode().toUInt()}").apply { deleteRecursively(); mkdirs() }
        fun lib(coord: String) = File(root, "libraries/" + MavenCoord.parse(coord).path)
        val data = HashMap<String, String>()
        data["SIDE"] = "client"
        data["MINECRAFT_JAR"] = File(root, "versions/${req.game.id}/${req.game.id}.jar").path
        data["MINECRAFT_VERSION"] = req.game.id
        data["ROOT"] = root.path
        data["INSTALLER"] = installer.path
        data["LIBRARY_DIR"] = File(root, "libraries").path
        profile.getAsJsonObject("data")?.entrySet()?.forEach { (key, value) ->
            val raw = value.asJsonObject.get("client")?.asString ?: return@forEach
            data[key] = when {
                raw.startsWith("[") && raw.endsWith("]") -> lib(raw.substring(1, raw.length - 1)).path
                raw.startsWith("'") && raw.endsWith("'") -> raw.substring(1, raw.length - 1)
                raw.startsWith("/") -> File(work, raw.removePrefix("/")).also { extract(zip, raw.removePrefix("/"), it) }.path
                else -> raw
            }
        }
        fun expand(arg: String): String = when {
            arg.startsWith("[") && arg.endsWith("]") -> lib(arg.substring(1, arg.length - 1)).path
            else -> Regex("\\{([A-Z_]+)\\}").replace(arg) { m -> data[m.groupValues[1]] ?: throw IOException("安装器缺少变量 ${m.value}") }
                .let { if (it.startsWith("'") && it.endsWith("'")) it.substring(1, it.length - 1) else it }
        }
        val steps = profile.getAsJsonArray("processors")?.map { it.asJsonObject }.orEmpty().filter { p ->
            p.getAsJsonArray("sides")?.any { it.asString == "client" } ?: true
        }
        // 处理步骤（binarypatcher、installertools 等）多为 Java 8 编译：优先用它自己需要的最低内置 Java（不低于 17），
        // 失败再换游戏要求的 Java 重试一次。之前一律随游戏要求，26.x 的 Forge 会在 Java 25 上跑补丁步骤。
        val vanilla = GameLayout.readJson(GameLayout.versionJson(root, req.game.id))
        val gameJava = BundledJava.forMajor(maxOf(17, BundledJava.requiredMajor(vanilla)))
        val logDir = File(root, ".installers/logs")
        try {
            steps.forEachIndexed { i, p ->
                val args = p.getAsJsonArray("args")?.map { expand(it.asString) }.orEmpty()
                val declared = p.getAsJsonObject("outputs")?.entrySet()?.associate { (k, v) -> File(expand(k)) to expand(v.asString) }.orEmpty()
                val mapping = mappingsTask(root, vanilla, args)?.takeIf { task ->
                    declared.all { (file, sha) -> file.canonicalFile == task.target && sha == task.sha1 }
                }
                val outputs = if (mapping != null) mapOf(mapping.target to checkNotNull(mapping.sha1)) else declared
                var transferFailure: IOException? = null
                if (mapping != null) {
                    val title = "下载客户端映射表（${req.game.id}）"
                    if (GameDownloader.satisfied(mapping)) {
                        tick("复用已校验的客户端映射表")
                        return@forEachIndexed
                    }
                    tick(title)
                    try {
                        GameDownloader.fetchAll(listOf(mapping), req.source, progress)
                        if (!GameDownloader.satisfied(mapping)) throw IOException("客户端映射表校验失败")
                        tick("客户端映射表校验完成")
                        return@forEachIndexed
                    } catch (e: IOException) {
                        if (e is java.io.InterruptedIOException && e !is java.net.SocketTimeoutException) throw e
                        transferFailure = e
                        tick("客户端映射表下载失败，改用安装器重试")
                    }
                }
                fun bad() = outputs.filter { (f, sha) -> !f.isFile || GameDownloader.sha1(f) != sha }
                if (outputs.isNotEmpty() && bad().isEmpty()) return@forEachIndexed
                // 上次失败留下的错误产物先删掉，免得处理器跳过或在旧文件上追加。
                bad().keys.forEach { it.delete() }
                val jar = lib(p.get("jar").asString)
                val main = JarFile(jar).use { it.manifest?.mainAttributes?.getValue("Main-Class") }
                    ?: throw IOException("安装步骤缺少主类：${jar.name}")
                val cp = listOf(jar) + p.getAsJsonArray("classpath").map { lib(it.asString) }
                val own = classJavaMajor(jar, main)?.let { BundledJava.forMajor(maxOf(17, it)) } ?: gameJava
                val javas = listOf(own, gameJava).distinct()
                var error: String? = null
                for ((attempt, java) in javas.withIndex()) {
                    tick("运行安装步骤 ${i + 1}/${steps.size}" + if (attempt > 0) "（改用 Java ${java.major} 重试）" else "")
                    val log = File(logDir, "step${i + 1}-java${java.major}.log")
                    val exit = try {
                        JvmTask.run(context, JvmTask.Request(main, cp, args, 1024, java), log = log)
                    } catch (e: IOException) {
                        error = (e.message ?: "安装步骤失败") + logTail(log)
                        bad().keys.forEach { it.delete() }
                        continue
                    }
                    val wrong = bad()
                    if (wrong.isEmpty()) { error = null; break }
                    error = describeOutputs(wrong, exit == "exited") + logTail(log)
                    wrong.keys.forEach { it.delete() }
                }
                error?.let {
                    val detail = transferFailure?.let { cause -> "客户端映射表下载失败：${cause.message}。安装器重试：" }.orEmpty()
                    throw IOException("$detail$it（已尝试 ${javas.joinToString("、") { j -> "Java ${j.major}" }}；完整日志在 minecraft/.installers/logs）")
                }
            }
        } finally { work.deleteRecursively() }
    }

    private fun logTail(log: File): String =
        runCatching { JvmTask.tail(log.readText()) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { "。日志末尾：$it" }.orEmpty()

    /** 产物不对时说清楚是没生成、还是内容不符（附期望 / 实际 SHA-1 前 8 位）。 */
    internal fun describeOutputs(wrong: Map<File, String>, exited: Boolean): String {
        val parts = wrong.map { (f, sha) ->
            if (!f.isFile) "未生成 ${f.name}"
            else "${f.name} 内容不符（期望 ${sha.take(8)}，实际 ${GameDownloader.sha1(f).take(8)}）"
        }
        val head = if (exited) "安装步骤的 Java 进程意外结束（可能内存不足或运行时崩溃）：" else "安装步骤产物校验失败："
        return head + parts.joinToString("；")
    }

    /** 主类 class 文件对应的 Java 大版本（52 → 8）；读不到返回 null。 */
    internal fun classJavaMajor(jar: File, main: String): Int? = runCatching {
        JarFile(jar).use { z ->
            val e = z.getJarEntry(main.replace('.', '/') + ".class") ?: return@use null
            z.getInputStream(e).use { s -> classFileJavaMajor(s.readNBytesCompat(8)) }
        }
    }.getOrNull()

    internal fun classFileJavaMajor(header: ByteArray): Int? {
        if (header.size < 8) return null
        val magic = header.take(4).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xff) }
        if (magic != 0xCAFEBABEL) return null
        val major = ((header[6].toInt() and 0xff) shl 8) or (header[7].toInt() and 0xff)
        return (major - 44).takeIf { it in 1..99 }
    }

    private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray {
        val buf = ByteArray(n); var off = 0
        while (off < n) { val r = read(buf, off, n - off); if (r < 0) break; off += r }
        return buf.copyOf(off)
    }

    private fun ZipFile.json(name: String): JsonObject {
        val e = getEntry(name) ?: throw IOException("安装器缺少 $name")
        require(e.size in 0..(8L * 1024 * 1024)) { "$name 过大" }
        return getInputStream(e).bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
    }

    private fun JsonObject.withId(id: String): JsonObject = deepCopy().also { it.addProperty("id", id) }

    private fun extract(zip: ZipFile, name: String, target: File) {
        val e = zip.getEntry(name) ?: throw IOException("安装器缺少 $name")
        require(!e.isDirectory && e.size in 0..(256L * 1024 * 1024)) { "安装器条目无效：$name" }
        target.parentFile!!.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        zip.getInputStream(e).use { input -> part.outputStream().use { input.copyTo(it) } }
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) throw IOException("无法写入 ${target.name}")
    }
}
