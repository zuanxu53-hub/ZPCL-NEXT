// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Context
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** 与内置 ARM64 引擎的 research-lock.json 同步，避免误装不匹配的 Java 版资源。 */
internal object RustGame {
    private const val MANIFEST = "8696584e8d2da5726487597e6c5777480387ec22"
    private const val CLIENT = "e877b6a07acd633fb3bb475002175cec036e7b87"
    private const val SERVER = "33680f5f2ac32864d6d7cf5e56a705fdb3e05f4c"
    const val VERSION = "zpcl-rust-26.3-starling-0.9.3"
    const val DISPLAY_NAME = "Minecraft 26.3 · Rust"
    private const val ID = "26.3 · Starling 0.9.3"
    val versions = OnlineVersions(ID, "", listOf(OnlineVersion(ID, VersionKind.RELEASE, "2026-12-17T00:45:05Z")))
    private val mutex = Mutex()
    fun home(context: Context) = File(context.applicationContext.filesDir, "rust/26.3-0.9.3")
    // Starling 0.9.3 的 set_aside_stale 同样要求 sunrise_prepare::OUTPUT_VERSION = 9。
    private fun manifest(home: File) = File(home, "resources/sunrise-resources.json")
    fun prepared(home: File): Boolean {
        if (manifest(home).length() == 0L) return false
        val stamp = File(home, "resources/sunrise-prepare.json")
        return runCatching {
            val version = JSONObject(stamp.readText()).opt("output_version")
            version == 9 || version == 9L
        }.getOrDefault(false)
    }

    fun needsGeneration(home: File) = !prepared(home) || !hasSounds(home)

    // 清单存在时引擎可能跳过生成。保留损坏清单以便诊断，原资源由引擎原子替换。
    fun scheduleGeneration(home: File, invalidDigest: Boolean = false) {
        check(needsGeneration(home) || invalidDigest)
        val marker = readyMarker(home)
        check(!marker.exists() || marker.delete()) { "无法清除旧资源标记。" }
        val file = manifest(home)
        check(!file.exists() || file.renameTo(File(file.parentFile, "sunrise-resources.json.stale"))) {
            "无法更新旧资源清单。"
        }
        java.nio.file.Files.deleteIfExists(RustIntegrity.index(home).toPath())
    }
    fun readyMarker(home: File) = File(home, "resources/.next-ready-093")
    fun hasSounds(home: File) = File(home, "resources/assets/minecraft/sounds.json").length() > 0
    fun ready(home: File) = !needsGeneration(home) && readyMarker(home).isFile

    suspend fun verifyControls(context: Context, repair: Boolean, prefetch: Boolean = false, onProgress: suspend (RustControlProgress) -> Unit = {}) = withContext(Dispatchers.IO) {
        val manifest = JSONObject(context.assets.open("rust-controls.json").bufferedReader().use { it.readText() })
        val files = manifest.getJSONArray("files")
        // Keep prefetched textures outside the directory atomically replaced by Sunrise.
        val installed = File(home(context), "resources/assets/minecraft/textures/gui/bedrock")
        val cache = File(context.cacheDir, "rust-controls/26.3-093")
        val dir = if (prefetch) cache else installed
        val alternate = if (prefetch) installed else cache
        val total = files.length()
        val missing = mutableListOf<RustControl>()
        if (repair) onProgress(RustControlProgress("正在检查触控资源", 0, total))
        for (i in 0 until total) {
            ensureActive()
            val entry = RustControl(files.getJSONObject(i))
            if (!entry.valid(File(dir, entry.path))) {
                val other = File(alternate, entry.path)
                val local = if (repair && other.length() == entry.size.toLong()) try {
                    other.inputStream().use { entry.read(it) }
                } catch (_: java.io.IOException) { null } else null
                if (local == null) missing += entry else entry.install(dir, local)
            }
            if (repair && ((i + 1) % 10 == 0 || i + 1 == total)) {
                onProgress(RustControlProgress("已检查 ${i + 1} 个触控文件", i + 1 - missing.size, total))
            }
        }
        if (missing.isEmpty()) return@withContext true
        if (!repair) return@withContext false
        onProgress(RustControlProgress("正在查找本地触控资源", total - missing.size, total))
        val local = RustLocalFiles(context).controls(missing)
        val revision = manifest.getString("revision")
        val sources = RustControlSources()
        sources.repair(dir, missing, local, onProgress, total = total) { it.download(revision, sources) }
        true
    }

    suspend fun confirmReady(context: Context) = withContext(Dispatchers.IO) {
        val home = home(context)
        check(prepared(home) && hasSounds(home)) {
            "声音资源尚未就绪，请在下载页重新点击 Rust 版本。"
        }
        check(verifyControls(context, repair = false)) { "触控资源校验失败。" }
        if (!RustIntegrity.index(home).exists()) RustIntegrity.record(home)
        readyMarker(home).writeText("26.3")
    }

    internal fun libraries(json: JSONObject, root: File): List<DownloadTask> = buildList {
        val libs = json.getJSONArray("libraries")
        for (i in 0 until libs.length()) {
            val lib = libs.getJSONObject(i)
            val rules = lib.optJSONArray("rules")
            var allowed = rules == null
            if (rules != null) for (j in 0 until rules.length()) {
                val rule = rules.getJSONObject(j)
                val os = rule.optJSONObject("os")?.optString("name").orEmpty()
                if (os.isEmpty() || os == "linux") allowed = rule.optString("action") == "allow"
            }
            if (!allowed) continue
            val file = lib.optJSONObject("downloads")?.optJSONObject("artifact") ?: continue
            val path = file.getString("path")
            require(!path.startsWith("/") && ".." !in path && '\\' !in path)
            add(task(File(root,"libraries/$path"),file))
        }
    }

    private fun task(dest: File, file: JSONObject) = DownloadTask(dest, file.getString("url"),
        file.getString("sha1"), file.getLong("size"))

    suspend fun install(context: Context, progress: DownloadProgress, source: DownloadSource) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val root = File(home(context),"minecraft")
            val local = RustLocalFiles(context)
            suspend fun obtain(task: DownloadTask) {
                if (!local.reuse(task)) GameDownloader.fetch(task, source)
            }
            val dir = File(root,"versions/26.3")
            val manifest = File(dir,"26.3.json")
            obtain(DownloadTask(manifest,
                "https://piston-meta.mojang.com/v1/packages/$MANIFEST/26.3.json", MANIFEST,null))
            val json = JSONObject(manifest.readText())
            val downloads = json.getJSONObject("downloads")
            val client = task(File(dir,"26.3.jar"),downloads.getJSONObject("client"))
            val server = task(File(dir,"26.3-server.jar"),downloads.getJSONObject("server"))
            require(client.sha1 == CLIENT && server.sha1 == SERVER)
            val index = json.getJSONObject("assetIndex")
            val indexFile = File(root,"assets/indexes/${index.getString("id")}.json")
            obtain(task(indexFile,index))
            val assets = JSONObject(indexFile.readText()).getJSONObject("objects")
            val tasks = mutableListOf(client,server)
            tasks += libraries(json,root)
            val digest = Regex("[a-f0-9]{40}")
            for (name in assets.keys()) {
                val asset = assets.getJSONObject(name)
                val hash = asset.getString("hash")
                require(digest.matches(hash))
                val path = hash.take(2) + "/" + hash
                tasks += DownloadTask(File(root,"assets/objects/$path"),
                    "https://resources.download.minecraft.net/$path",hash,asset.getLong("size"))
            }
            val missing = local.collect(tasks.distinctBy { it.target }, progress)
            GameDownloader.fetchAll(missing, source, progress)
            ensureActive()
            val marker = File(root,"starling-files.tmp")
            marker.writeText(JSONObject().put("version","26.3").put("client",client.target.path)
                .put("server",server.target.path).toString())
            check(marker.renameTo(File(root,"starling-files.json"))) { "无法保存安装记录。" }
        }
    }
}
