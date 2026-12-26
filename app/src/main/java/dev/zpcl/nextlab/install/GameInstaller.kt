package dev.zpcl.nextlab

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.IOException

/** 用户在安装页选中的组合：原版 + 至多一个主加载器（OptiFine 另计）。 */
internal data class InstallRequest(
    val game: OnlineVersion,
    val name: String,
    val loader: VanillaLoader? = null,
    val loaderVersion: String? = null,
    val source: DownloadSource = DownloadSource.Auto,
    /** OptiFine 版本（列表里的 "HD_U I6"）；可单独安装，或与 Forge 同装。 */
    val optifine: String? = null,
    /** 「修改实例 → 开始重置」：原地重装同名实例，只替换版本 JSON / JAR，存档等不动。 */
    val overwrite: Boolean = false,
    /** 非空时在加载器之后从 Modrinth 装 Fabric API 到这个 mods 文件夹。 */
    val fabricApiMods: File? = null,
    /** 指定要安装的 Fabric API 文件；为 null 时自动取该 MC 版本的最新版。 */
    val fabricApiFile: CatalogFile? = null,
)

/** 下载管理页逐行显示的安装步骤，顺序即执行顺序。 */
internal enum class InstallStep {
    Java, Clean, VanillaJson, Libraries, Assets, Client, Loader, FabricApi, OptiFine, Finish;

    fun label(req: InstallRequest): String = when (this) {
        Java -> "检查 Java 运行库"
        Clean -> "清理缓存文件"
        VanillaJson -> "下载原版 Json 文件"
        Libraries -> "下载原版支持库文件"
        Assets -> "下载原版资源文件"
        Client -> "下载 ${req.game.id} 主文件"
        Loader -> when (req.loader) {
            VanillaLoader.Forge, VanillaLoader.NeoForge -> "安装 ${req.loader.label} ${req.loaderVersion.orEmpty()}"
            else -> "下载 ${req.loader?.label.orEmpty()} 支持库文件"
        }
        FabricApi -> "下载 Fabric API"
        OptiFine -> "安装 OptiFine ${req.optifine.orEmpty()}"
        Finish -> "安装游戏"
    }

    companion object {
        fun plan(req: InstallRequest): List<InstallStep> =
            entries.filter { (it != Loader || req.loader != null) && (it != OptiFine || req.optifine != null) &&
                (it != FabricApi || req.fabricApiMods != null) }
    }
}

internal sealed interface InstallStage {
    data class Running(val step: InstallStep, val detail: String, val done: Int, val total: Int, val bytes: Long) : InstallStage
    data class Finished(val versionName: String) : InstallStage
    data class Failed(val message: String, val cancelled: Boolean = false) : InstallStage
}

/** 标准 .minecraft 布局，位于 Android/data/<包名>/files/.minecraft（见 [GameDirs]）；与旧的 ZIP 导入目录 games/ 互不影响。 */
internal object GameLayout {
    fun root(context: Context): File = GameDirs.game(context)
    fun versionJson(root: File, id: String) = File(root, "versions/$id/$id.json")
    private val name = Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}")
    fun validName(id: String) = name.matches(id) && ".." !in id && !id.endsWith('.')
    fun installed(root: File, id: String) = validName(id) && versionJson(root, id).isFile

    fun readJson(file: File): JsonObject = JsonParser.parseString(file.readText()).asJsonObject

    /** 递归读取 inheritsFrom，返回合并后的完整版本描述（最多 4 层，防环）。 */
    fun resolve(root: File, id: String, depth: Int = 0): VersionProfile {
        require(depth < 4 && validName(id)) { "版本继承层级异常：$id" }
        val file = versionJson(root, id)
        if (!file.isFile) throw IOException("缺少版本文件：$id\n应有：${file.path}\n请在「下载」里重新安装这个版本（已校验的文件会跳过）。")
        val json = readJson(file)
        val self = VersionProfile.parse(json)
        val parent = json.get("inheritsFrom")?.asString ?: return self
        return VersionProfile.merge(self, resolve(root, parent, depth + 1), replaceGameArgs = json.has("minecraftArguments"))
    }
}

internal object GameInstaller {
    private const val ASSET_BASE = "https://resources.download.minecraft.net/"

    suspend fun install(context: Context, req: InstallRequest, progress: DownloadProgress = DownloadProgress(),
                        report: (InstallStage) -> Unit) {
        require(GameLayout.validName(req.name)) { "版本名只能包含字母、数字和 . _ + -（不超过 64 个字符）" }
        val sysSetup = SystemSetup.ensureLoaded(context)
        val root = GameLayout.root(context)
        if (req.overwrite) checkReset(root, req)
        else if (GameLayout.installed(root, req.name) && req.name != req.game.id)
            throw IOException("已存在名为「${req.name}」的版本，请换一个名称。")
        var step = InstallStep.Java
        fun tick(detail: String) = report(InstallStage.Running(step, detail,
            progress.bytes.get().coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            progress.totalBytes.get().coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), progress.bytes.get()))
        fun enter(next: InstallStep, detail: String = "") {
            step = next; progress.doneFiles.set(0); progress.totalFiles.set(0)
            progress.totalBytes.set(0); progress.bytes.set(0); tick(detail)
        }

        // 版本 JSON 里的 javaVersion 决定用哪一套内置 Java，所以先取 JSON（很小），再准备运行库。
        enter(InstallStep.Java, "读取 ${req.game.id} 的 Java 要求")
        val url = req.game.url ?: throw IOException("版本清单缺少 ${req.game.id} 的下载地址，请刷新列表后重试。")
        val jsonFile = GameLayout.versionJson(root, req.game.id)
        GameDownloader.fetch(DownloadTask(jsonFile, url, req.game.sha1, null), req.source)
        val json = GameLayout.readJson(jsonFile)
        val java = BundledJava.forMajor(BundledJava.requiredMajor(json))
        tick("准备内置 Java ${java.major}")
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { RuntimeProvision.install(context, java) }

        enter(InstallStep.Clean)
        cleanParts(File(root, "versions/${req.game.id}"))
        cleanParts(File(root, "versions/${req.name}"))

        enter(InstallStep.VanillaJson)
        val profile = VersionProfile.parse(json)
        require(profile.id == req.game.id) { "版本 JSON 与所选版本不符" }

        enter(InstallStep.Libraries)
        GameDownloader.fetchAll(profile.libraries.mapNotNull { (_, f) ->
            f.url?.let { DownloadTask(File(root, f.path), it, f.sha1, f.size) }
        }, req.source, progress)

        enter(InstallStep.Assets)
        installAssets(root, profile, req.source, progress)

        enter(InstallStep.Client)
        profile.client?.let { c ->
            GameDownloader.fetchAll(listOf(DownloadTask(File(root, c.path), c.url ?: throw IOException("缺少客户端地址"), c.sha1, c.size)),
                req.source, progress)
        }

        if (req.loader != null) enter(InstallStep.Loader)
        when (req.loader) {
            null -> Unit
            VanillaLoader.Fabric, VanillaLoader.Quilt -> installFabricLike(root, req, progress, ::tick)
            VanillaLoader.Forge, VanillaLoader.NeoForge ->
                ForgeInstaller.install(context, root, req, progress, ::tick)
            else -> throw IOException("${req.loader.label} 的自动安装尚未接入。")
        }
        req.fabricApiMods?.let { mods ->
            enter(InstallStep.FabricApi, req.fabricApiFile?.let { it.displayName ?: it.name } ?: "查询适用于 ${req.game.id} 的 Fabric API")
            installFabricApi(req.game.id, mods, req.fabricApiFile, sysSetup.assetPlatformSource.toDownloadSource(), progress, ::tick)
        }
        if (req.optifine != null) {
            enter(InstallStep.OptiFine)
            when (req.loader) {
                null -> OptiFineInstaller.installStandalone(context, root, req, ::tick)
                VanillaLoader.Forge -> OptiFineInstaller.installAsMod(context, root, req, ::tick)
                else -> throw IOException("OptiFine 与 ${req.loader.label} 不兼容。")
            }
        }
        enter(InstallStep.Finish, "校验版本")
        if (req.loader == null && req.optifine == null && req.name != req.game.id) writeAlias(root, req.name, req.game.id)
        // 重置成功后，旧实例自带的游戏本体已不再被引用（新 JSON 继承自 ${'$'}{req.game.id}）。
        if (req.overwrite && req.name != req.game.id) File(root, "versions/${req.name}/${req.name}.jar").delete()
        GameLayout.resolve(root, req.name)
        report(InstallStage.Finished(req.name))
    }

    /** Modrinth 上 Fabric API 的项目编号。 */
    private const val FABRIC_API_ID = "P7dR8mSH"

    /** 从 Modrinth（失败回退 MCIM 镜像）查询适用于 [mcId] 的 Fabric API 可下载文件列表。 */
    internal suspend fun fabricApiFiles(mcId: String): List<CatalogFile> {
        val project = CatalogProject(FABRIC_API_ID, "Fabric API", "", 0, "https://modrinth.com/mod/fabric-api", CatalogSource.MODRINTH)
        val query = CatalogQuery(CatalogCategory.MOD, CatalogSource.MODRINTH, gameVersion = mcId, loader = CatalogLoader.FABRIC)
        val files = try { OnlineCatalog.files(project, query) }
            catch (e: OnlineCatalogException) { throw IOException("查询 Fabric API 失败：${e.message}", e) }
        return files.filter { f ->
            val n = f.name.lowercase()
            f.url != null && n.endsWith(".jar") && n.startsWith("fabric-api") && "sources" !in n
        }
    }

    /**
     * 从 Modrinth（失败回退 MCIM 镜像）下载指定或最新的 Fabric API 进 [mods]。
     * 下载成功后才删除旧的 fabric-api*.jar，避免两份同时加载。
     */
    private suspend fun installFabricApi(mcId: String, mods: File, chosen: CatalogFile?, source: DownloadSource,
                                         progress: DownloadProgress, tick: (String) -> Unit) {
        val file = chosen?.takeIf { it.url != null } ?: fabricApiFiles(mcId).firstOrNull()
            ?: throw IOException("Modrinth 上没有适用于 Minecraft $mcId 的 Fabric API。可以取消选择 Fabric API 后再试，或之后在「下载 → Mod」里手动安装。")
        if (!mods.isDirectory && !mods.mkdirs()) throw IOException("无法创建 mods 文件夹：${mods.path}")
        require(file.name.none { it == '/' || it == '\\' } && ".." !in file.name) { "文件名无效" }
        val target = File(mods, file.name)
        tick(file.displayName ?: file.name)
        GameDownloader.fetchAll(listOf(DownloadTask(target, file.url!!, file.sha1, file.sizeBytes)), source, progress)
        mods.listFiles().orEmpty().filter {
            it.isFile && it != target && it.name.lowercase().startsWith("fabric-api") && it.name.lowercase().endsWith(".jar")
        }.forEach { it.delete() }
    }

    /** 原地重置前的检查：不能把原版本体改成加载器实例，也不能破坏继承它的其他实例。 */
    internal fun checkReset(root: File, req: InstallRequest) {
        if (!GameLayout.installed(root, req.name)) throw IOException("找不到实例「${req.name}」，无法重置。")
        if (req.name == req.game.id && (req.loader != null || req.optifine != null))
            throw IOException("实例名「${req.name}」与 Minecraft 版本号相同，它同时是其他实例的原版本体，不能在原地加装加载器。请在「下载」里新建一个带加载器的实例。")
        val children = dependents(root, req.name)
        if (children.isNotEmpty() && req.name != req.game.id)
            throw IOException("实例「${children.first()}」等 ${children.size} 个版本继承自「${req.name}」，重置会让它们无法启动。")
    }

    /** versions/ 下 inheritsFrom 指向 [id] 的其他版本。 */
    internal fun dependents(root: File, id: String): List<String> =
        File(root, "versions").listFiles().orEmpty().filter { it.isDirectory && it.name != id }.mapNotNull { dir ->
            runCatching {
                val json = GameLayout.readJson(File(dir, "${dir.name}.json"))
                dir.name.takeIf { json.get("inheritsFrom")?.asString == id }
            }.getOrNull()
        }.sorted()

    /** 只删除本安装器自己留下的 .part 半成品。 */
    private fun cleanParts(dir: File) {
        dir.listFiles()?.filter { it.isFile && it.name.endsWith(".part") }?.forEach { it.delete() }
    }

    private suspend fun installAssets(root: File, profile: VersionProfile, source: DownloadSource, progress: DownloadProgress) {
        val index = profile.assetIndex ?: return
        val indexFile = File(root, "assets/indexes/${index.id}.json")
        GameDownloader.fetch(DownloadTask(indexFile, index.url ?: throw IOException("缺少资源索引地址"), index.sha1, index.size), source)
        val objects = GameLayout.readJson(indexFile).getAsJsonObject("objects")
        val assets = objects.entrySet().map { it.value.asJsonObject }.distinctBy { it.get("hash").asString }.map { o ->
            val hash = o.get("hash").asString
            require(Regex("[0-9a-f]{40}").matches(hash)) { "资源哈希无效" }
            val rel = "${hash.take(2)}/$hash"
            DownloadTask(File(root, "assets/objects/$rel"), ASSET_BASE + rel, hash, o.get("size").asLong)
        }
        GameDownloader.fetchAll(assets, source, progress)
    }

    /** 无加载器但自定义了名称：写一个只继承原版的版本 JSON，不复制游戏本体。 */
    private fun writeAlias(root: File, name: String, parent: String) {
        val json = JsonObject().apply {
            addProperty("id", name); addProperty("inheritsFrom", parent); addProperty("type", "release")
        }
        writeVersion(root, name, json)
    }

    internal fun writeVersion(root: File, name: String, json: JsonObject) {
        val file = GameLayout.versionJson(root, name)
        file.parentFile!!.mkdirs()
        val part = File(file.parentFile, "$name.json.part")
        part.writeText(json.toString())
        if (file.exists()) file.delete()
        if (!part.renameTo(file)) throw IOException("无法写入版本文件")
    }

    /** Fabric / Quilt 的 Meta 接口直接给出可继承原版的 profile JSON，只需补齐其中的 Maven 依赖。 */
    private suspend fun installFabricLike(root: File, req: InstallRequest, progress: DownloadProgress, tick: (String) -> Unit) {
        val loader = req.loaderVersion ?: throw IOException("请选择加载器版本")
        require(Regex("[A-Za-z0-9._+-]{1,64}").matches(loader)) { "加载器版本格式无效" }
        val url = if (req.loader == VanillaLoader.Fabric)
            "https://meta.fabricmc.net/v2/versions/loader/${req.game.id}/$loader/profile/json"
        else "https://meta.quiltmc.org/v3/versions/loader/${req.game.id}/$loader/profile/json"
        val json = JsonParser.parseString(GameDownloader.text(url, req.source)).asJsonObject
        require(json.get("inheritsFrom")?.asString == req.game.id) { "加载器配置与游戏版本不符" }
        json.addProperty("id", req.name)
        val profile = VersionProfile.parse(json)
        tick("下载 ${req.loader!!.label} ${loader}")
        GameDownloader.fetchAll(profile.libraries.mapNotNull { (_, f) ->
            f.url?.let { DownloadTask(File(root, f.path), it, f.sha1, f.size) }
        }, req.source, progress)
        writeVersion(root, req.name, json)
    }
}
