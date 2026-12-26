package dev.zpcl.nextlab

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import com.google.gson.JsonParser
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal enum class ModpackExportFormat(val label: String, val extension: String) {
    MODRINTH("Modrinth (.mrpack)", "mrpack"), CURSEFORGE("CurseForge (.zip)", "zip")
}

internal data class ModpackExportOptions(
    val format: ModpackExportFormat,
    val name: String,
    val packVersion: String,
    val includeMods: Boolean = true,
    val includeConfig: Boolean = true,
    val includeResourcePacks: Boolean = false,
    val includeShaders: Boolean = false,
    val includeOtherFolders: Boolean = false,
    val includeSettings: Boolean = false,
    val includeHotbar: Boolean = false,
    val includeSaves: Boolean = false,
)

/** Writes importable Modrinth/CurseForge packs using the importer's supported override layout. */
internal object ModpackExporter {
    private const val MAX_ENTRIES = 30_000
    private const val MAX_BYTES = 2L * 1024 * 1024 * 1024
    private val cleanText = Regex("[A-Za-z0-9][A-Za-z0-9._ +()-]{0,79}")
    private val gson = GsonBuilder().disableHtmlEscaping().create()

    // 个人文件每次手动选择，外部配置不能自动勾选。
    fun encodeConfig(options: ModpackExportOptions): String =
        gson.toJson(options.copy(includeSaves = false, includeHotbar = false))

    fun decodeConfig(text: String): ModpackExportOptions {
        val fields = JsonParser.parseString(text).asJsonObject
        fun string(key: String): String {
            val value = fields.getAsJsonPrimitive(key)
            require(value != null && value.isString) { "缺少配置项：$key" }
            return value.asString
        }
        fun flag(key: String): Boolean {
            val value = fields.getAsJsonPrimitive(key)
            require(value != null && value.isBoolean) { "配置项无效：$key" }
            return value.asBoolean
        }
        return ModpackExportOptions(
            format = ModpackExportFormat.valueOf(string("format")),
            name = string("name").also { validateText(it, "整合包名称") },
            packVersion = string("packVersion").also { validateText(it, "整合包版本") },
            includeMods = flag("includeMods"),
            includeConfig = flag("includeConfig"),
            includeResourcePacks = flag("includeResourcePacks"),
            includeShaders = flag("includeShaders"),
            includeOtherFolders = flag("includeOtherFolders"),
            includeSettings = flag("includeSettings"),
        )
    }

    fun suggestedFileName(name: String, format: ModpackExportFormat): String =
        name.trim().replace(Regex("[^A-Za-z0-9._+-]+"), "-").trim('-', '.', '_', '+').ifBlank { "minecraft-pack" } + ".${format.extension}"

    fun export(
        gameDirectory: File,
        gameVersion: String,
        loader: String?,
        loaderVersion: String?,
        options: ModpackExportOptions,
        output: OutputStream,
    ) {
        validateText(options.name, "整合包名称")
        validateText(options.packVersion, "整合包版本")
        if (!GameLayout.validName(gameVersion)) throw IOException("Minecraft 版本号无效：$gameVersion")
        val loaderDependency = loader?.let { packLoader(it, loaderVersion ?: throw IOException("缺少加载器版本。")) }
        val folders = buildList {
            if (options.includeSaves) add("saves")
            if (options.includeMods) add("mods")
            if (options.includeConfig) { add("config"); add("defaultconfigs") }
            if (options.includeResourcePacks) add("resourcepacks")
            if (options.includeShaders) add("shaderpacks")
            if (options.includeOtherFolders) addAll(listOf("schematics", "datapacks"))
        }
        val files = buildList {
            for (folder in folders) addAll(collect(gameDirectory, folder))
            fun addLocal(name: String) {
                val file = File(gameDirectory, name)
                require(!Files.isSymbolicLink(file.toPath())) { "不支持导出符号链接：$name" }
                if (file.isFile) add(file)
            }
            if (options.includeSettings) addLocal("options.txt")
            if (options.includeHotbar) addLocal("hotbar.nbt")
        }
        if (files.size >= MAX_ENTRIES) throw IOException("选中的文件超过 $MAX_ENTRIES 个，无法导出。")
        val total = files.sumOf { it.length() }
        if (total > MAX_BYTES) throw IOException("选中的文件总量超过 2 GiB，无法导出。")

        ZipOutputStream(output.buffered()).use { zip ->
            val manifest = when (options.format) {
                ModpackExportFormat.MODRINTH -> modrinthManifest(options, gameVersion, loaderDependency)
                ModpackExportFormat.CURSEFORGE -> curseForgeManifest(options, gameVersion, loaderDependency)
            }
            val name = if (options.format == ModpackExportFormat.MODRINTH) "modrinth.index.json" else "manifest.json"
            zip.putNextEntry(ZipEntry(name))
            zip.write(gson.toJson(manifest).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            for (file in files) {
                val relative = file.relativeTo(gameDirectory).invariantSeparatorsPath
                val safe = try { ModpackArchive.safeRelative(relative) } catch (e: Exception) {
                    throw IOException("文件名无法放入兼容整合包：$relative", e)
                }
                zip.putNextEntry(ZipEntry("overrides/$safe").apply { time = 0L })
                file.inputStream().buffered().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    internal fun modrinthManifestForTest(options: ModpackExportOptions, gameVersion: String, loader: String?, loaderVersion: String?) =
        modrinthManifest(options, gameVersion, loader?.let { packLoader(it, loaderVersion ?: "") })

    internal fun curseForgeManifestForTest(options: ModpackExportOptions, gameVersion: String, loader: String?, loaderVersion: String?) =
        curseForgeManifest(options, gameVersion, loader?.let { packLoader(it, loaderVersion ?: "") })

    private fun collect(root: File, folder: String): List<File> {
        val base = File(root, folder)
        if (!base.exists()) return emptyList()
        if (Files.isSymbolicLink(base.toPath()) || !base.isDirectory) throw IOException("导出目录无效：$folder")
        val canonicalRoot = root.canonicalFile.toPath()
        val result = ArrayList<File>()
        val pending = ArrayDeque<File>().apply { add(base) }
        while (pending.isNotEmpty()) {
            val dir = pending.removeLast()
            val children = dir.listFiles() ?: throw IOException("无法读取目录：${dir.path}")
            for (child in children) {
                if (Files.isSymbolicLink(child.toPath())) throw IOException("不支持导出符号链接：${child.name}")
                if (!child.canonicalFile.toPath().startsWith(canonicalRoot)) throw IOException("导出路径越界：${child.name}")
                if (child.isDirectory) pending.add(child) else if (child.isFile) {
                    val relative = child.relativeTo(root).invariantSeparatorsPath
                    try { ModpackArchive.safeRelative(relative) } catch (e: Exception) {
                        throw IOException("文件名无法放入兼容整合包：$relative", e)
                    }
                    result += child
                    if (result.size > MAX_ENTRIES) throw IOException("选中的文件超过 $MAX_ENTRIES 个，无法导出。")
                }
            }
        }
        return result
    }

    private fun modrinthManifest(options: ModpackExportOptions, game: String, loader: Pair<String, String>?): JsonObject = JsonObject().apply {
        addProperty("formatVersion", 1)
        addProperty("game", "minecraft")
        addProperty("name", options.name.trim())
        addProperty("versionId", options.packVersion.trim())
        addProperty("summary", "Exported from ZPCL Next")
        add("files", JsonArray()) // Installed files are included under overrides to preserve their exact local state.
        add("dependencies", JsonObject().apply {
            addProperty("minecraft", game)
            loader?.let { addProperty(it.first, it.second) }
        })
    }

    private fun curseForgeManifest(options: ModpackExportOptions, game: String, loader: Pair<String, String>?): JsonObject = JsonObject().apply {
        addProperty("manifestType", "minecraftModpack")
        addProperty("manifestVersion", 1)
        addProperty("name", options.name.trim())
        addProperty("version", options.packVersion.trim())
        addProperty("author", "ZPCL Next")
        add("files", JsonArray())
        add("minecraft", JsonObject().apply {
            addProperty("version", game)
            add("modLoaders", JsonArray().apply { loader?.let { add(JsonObject().apply { addProperty("id", "${it.first.removeSuffix("-loader")}-${it.second}"); addProperty("primary", true) }) } })
        })
        addProperty("overrides", "overrides")
    }

    private fun packLoader(loader: String, version: String): Pair<String, String> {
        if (!cleanText.matches(version)) throw IOException("加载器版本格式无效：$version")
        val key = when (loader.lowercase()) {
            "fabric" -> "fabric-loader"
            "forge" -> "forge"
            "neoforge" -> "neoforge"
            "quilt" -> "quilt-loader"
            else -> throw IOException("暂不支持导出加载器：$loader")
        }
        return key to version
    }

    private fun validateText(value: String, label: String) {
        if (value.isBlank() || value.length > 80 || value.any(Char::isISOControl)) throw IOException("${label}需填写 1 至 80 个可见字符。")
    }
}
