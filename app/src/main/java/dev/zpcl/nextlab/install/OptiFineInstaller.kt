/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * OptiFine 安装：与桌面端启动器的通行做法一致，安装器由 BMCLAPI 提供。
 */
package dev.zpcl.nextlab

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * 单独安装：下载 OptiFine 安装器 → 新版用 `optifine.Patcher` 对原版主文件打补丁生成库文件（旧版直接用安装器本身）
 * → 取安装器自带的 launchwrapper-of（没有则用 Mojang 的 launchwrapper 1.12）→ 写继承原版的版本 JSON，
 * 主类 launchwrapper，游戏参数追加 `--tweakClass optifine.OptiFineTweaker`。
 * 与 Forge 同装：OptiFine 本身就是 Forge Mod，直接放进该版本的 mods 目录。
 */
internal object OptiFineInstaller {
    private const val MIRROR = "https://bmclapi2.bangbang93.com/optifine"
    private val token = Regex("[A-Za-z0-9_.-]{1,40}")

    /** 列表里显示为 "HD_U I6"，拆成 type 与 patch。 */
    fun split(label: String): Pair<String, String> {
        val parts = label.trim().split(' ')
        require(parts.size == 2 && parts.all(token::matches)) { "OptiFine 版本格式无效：$label" }
        return parts[0] to parts[1]
    }

    private suspend fun download(context: Context, game: String, label: String, source: DownloadSource): File {
        val (type, patch) = split(label)
        val file = File(context.cacheDir, "optifine/OptiFine_${game}_${type}_$patch.jar")
        file.parentFile?.mkdirs()
        if (file.isFile && !validZip(file)) file.delete()
        try {
            GameDownloader.fetch(DownloadTask(file, "$MIRROR/$game/$type/$patch", null, null), source)
        } catch (e: IOException) {
            val status = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<HttpStatusException>().firstOrNull()
            if (status?.code == 404) throw IOException("BMCLAPI 镜像暂未收录 OptiFine $game $label 的安装器，请换一个版本或稍后再试。", e)
            throw e
        }
        if (!validZip(file)) { file.delete(); throw IOException("OptiFine 安装器下载不完整，请重试。") }
        return file
    }

    private fun validZip(f: File) = runCatching { ZipFile(f).use { it.size() > 0 } }.getOrDefault(false)

    /** Forge + OptiFine：放进版本实际使用的 mods 目录。 */
    suspend fun installAsMod(context: Context, root: File, req: InstallRequest, tick: (String) -> Unit) {
        val label = req.optifine ?: return
        tick("下载 OptiFine $label")
        val jar = download(context, req.game.id, label, req.source)
        val options = VersionSettings.read(context, req.name).applyTo(LaunchSettings.read(context))
        val mods = File(GameLaunch.gameDirectory(root, req.name, options), "mods").also { it.mkdirs() }
        val (type, patch) = split(label)
        jar.copyTo(File(mods, "OptiFine_${req.game.id}_${type}_$patch.jar"), overwrite = true)
    }

    /** 单独安装 OptiFine，生成名为 req.name 的版本。 */
    suspend fun installStandalone(context: Context, root: File, req: InstallRequest, tick: (String) -> Unit) {
        val label = req.optifine ?: throw IOException("请选择 OptiFine 版本")
        val game = req.game.id
        if (req.name == game) throw IOException("安装 OptiFine 时版本名不能与原版 $game 相同，请换一个名称。")
        val (type, patch) = split(label)
        tick("下载 OptiFine $label")
        val installer = download(context, game, label, req.source)
        val libVersion = "${game}_${type}_$patch"
        val libPath = "optifine/OptiFine/$libVersion/OptiFine-$libVersion.jar"
        val libFile = File(root, "libraries/$libPath").also { it.parentFile?.mkdirs() }
        val (hasPatcher, wrapperVersion) = ZipFile(installer).use { zip ->
            val wrapper = zip.getEntry("launchwrapper-of.txt")?.let { e -> zip.getInputStream(e).bufferedReader().use { it.readText().trim() } }
            if (wrapper != null) {
                require(token.matches(wrapper)) { "OptiFine 安装器的 launchwrapper 版本无效" }
                val target = File(root, "libraries/optifine/launchwrapper-of/$wrapper/launchwrapper-of-$wrapper.jar")
                val entry = zip.getEntry("launchwrapper-of-$wrapper.jar") ?: throw IOException("OptiFine 安装器缺少 launchwrapper-of-$wrapper.jar")
                target.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
            }
            (zip.getEntry("optifine/Patcher.class") != null) to wrapper
        }
        if (hasPatcher) {
            tick("生成 OptiFine 库文件")
            val client = File(root, "versions/$game/$game.jar")
            if (!client.isFile) throw IOException("缺少 $game 主文件，无法安装 OptiFine")
            val vanilla = GameLayout.readJson(GameLayout.versionJson(root, game))
            val java = BundledJava.forMajor(BundledJava.requiredMajor(vanilla))
            libFile.delete()
            JvmTask.run(context, JvmTask.Request("optifine.Patcher", listOf(installer),
                listOf(client.path, installer.path, libFile.path), 1024, java))
            if (!libFile.isFile || libFile.length() == 0L) throw IOException("OptiFine 补丁步骤没有生成库文件")
        } else {
            installer.copyTo(libFile, overwrite = true)
        }

        val libraries = JsonArray().apply {
            add(localLibrary("optifine:OptiFine:$libVersion", libPath))
            if (wrapperVersion != null) add(localLibrary("optifine:launchwrapper-of:$wrapperVersion",
                "optifine/launchwrapper-of/$wrapperVersion/launchwrapper-of-$wrapperVersion.jar"))
            else add(JsonObject().apply { addProperty("name", "net.minecraft:launchwrapper:1.12") })
        }
        if (wrapperVersion == null) {
            tick("下载 launchwrapper")
            GameDownloader.fetch(DownloadTask(File(root, "libraries/net/minecraft/launchwrapper/1.12/launchwrapper-1.12.jar"),
                "https://libraries.minecraft.net/net/minecraft/launchwrapper/1.12/launchwrapper-1.12.jar", null, null), req.source)
        }
        val vanilla = GameLayout.readJson(GameLayout.versionJson(root, game))
        val json = JsonObject().apply {
            addProperty("id", req.name)
            addProperty("inheritsFrom", game)
            addProperty("type", "release")
            addProperty("mainClass", "net.minecraft.launchwrapper.Launch")
            add("libraries", libraries)
            val legacy = vanilla.get("minecraftArguments")?.takeIf { it.isJsonPrimitive }?.asString
            if (legacy != null) addProperty("minecraftArguments", "$legacy --tweakClass optifine.OptiFineTweaker")
            else add("arguments", JsonObject().apply {
                add("game", JsonArray().apply { add("--tweakClass"); add("optifine.OptiFineTweaker") })
            })
        }
        GameInstaller.writeVersion(root, req.name, json)
    }

    /** 本地生成的库：url 置空，补全时不会去远端下载。 */
    private fun localLibrary(name: String, path: String) = JsonObject().apply {
        addProperty("name", name)
        add("downloads", JsonObject().apply {
            add("artifact", JsonObject().apply { addProperty("path", path); addProperty("url", "") })
        })
    }
}
