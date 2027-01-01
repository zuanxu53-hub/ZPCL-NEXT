// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.*
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal object LauncherUpdate {
    const val repo = "zuanxu53-hub/ZPCL-NEXT"
    const val page = "https://github.com/$repo/releases"
    private const val api = "https://api.github.com/repos/$repo/releases/latest"
    private val http by lazy {
        OkHttpClient.Builder().followSslRedirects(false).connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS).build()
    }

    data class Release(val tag: String, val notes: String, val url: String, val size: Long, val hash: String)
    private fun version(name: String): List<Int> {
        val match = Regex("""[vV]?(\d+(?:\.\d+){1,3})(?:-lab|-test)?""").matchEntire(name)
            ?: error("无法识别版本号 $name，请查看发布页。")
        return match.groupValues[1].split('.').map { it.toInt() } + List(3) { 0 }
    }
    internal fun newer(tag: String, current: String): Boolean {
        val a = version(tag)
        val b = version(current)
        for (i in 0..3) if (a[i] != b[i]) return a[i] > b[i]
        return (current.endsWith("-lab") || current.endsWith("-test")) && !tag.contains('-')
    }

    internal fun parse(json: JSONObject, current: String): Release? {
        if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
        val tag = json.getString("tag_name")
        if (!newer(tag, current)) return null
        val assets = json.getJSONArray("assets")
        val prefix = "$page/download/$tag/"
        val candidates = (0 until assets.length()).map { assets.getJSONObject(it) }.filter {
            val name = it.getString("name").lowercase()
            name.endsWith(".apk") && listOf("debug", "androidtest", "unsigned", "x86", "armeabi", "arm32").none(name::contains)
        }
        val asset = candidates.singleOrNull { "arm64" in it.getString("name").lowercase() }
            ?: candidates.singleOrNull() ?: error("未找到唯一的 ARM64 正式安装包，请查看发布页。")
        val url = asset.getString("browser_download_url")
        val hash = asset.optString("digest").removePrefix("sha256:")
        val size = asset.getLong("size")
        check(url.startsWith(prefix) && '/' !in url.removePrefix(prefix) && url.endsWith(".apk", true))
        check(size in 1..2_147_483_648L && hash.matches(Regex("[0-9a-fA-F]{64}"))) {
            "安装包缺少有效的大小或 SHA-256 校验信息。"
        }
        return Release(tag, json.optString("body").take(2400).trim(), url, size, hash)
    }

    @Suppress("DEPRECATION")
    private fun verify(context: Context, file: File, release: Release) {
        val pm = context.packageManager
        val flags = if (android.os.Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        val current = pm.getPackageInfo(context.packageName, flags)
        val next = checkNotNull(pm.getPackageArchiveInfo(file.path, flags)) { "无法读取更新包。" }
        check(next.packageName == current.packageName) { "更新包与当前启动器的包名不一致。" }
        fun android.content.pm.PackageInfo.signers() = if (android.os.Build.VERSION.SDK_INT >= 28)
            signingInfo?.apkContentsSigners?.toSet() else signatures?.toSet()
        val trusted = current.signers()
        check(!trusted.isNullOrEmpty() && next.signers() == trusted) {
            "安装包签名不匹配，无法覆盖安装。请保留现有应用和存档。"
        }
        check(androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(next) >
            androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(current)) { "更新包的版本代码没有增加。" }
        check(next.versionName?.removePrefix("v") == release.tag.removePrefix("v").removePrefix("V")) {
            "安装包版本与发布标签不一致。"
        }
    }

    enum class Stage { Idle, Checking, Available, Downloading, Ready, Message }
    var stage by mutableStateOf(Stage.Idle)
        private set
    var release by mutableStateOf<Release?>(null)
        private set
    var info by mutableStateOf("")
        private set
    var percent by mutableIntStateOf(0)
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var task: Job? = null
    @Volatile private var call: Call? = null
    private var apk: File? = null
    fun prefs(context: Context) = context.getSharedPreferences("launcher_update", Context.MODE_PRIVATE)
    fun cancel() {
        task?.cancel()
        call?.cancel()
        stage = Stage.Idle
    }
    fun dismiss() { stage = Stage.Idle }

    private fun request(url: String): Call = http.newCall(Request.Builder().url(url)
        .header("User-Agent", "ZPCL-NEXT/" + BuildConfig.VERSION_NAME).build()).also { call = it }

    fun checkNow(context: Context, automatic: Boolean) {
        if (stage != Stage.Idle) return
        if (task?.isCompleted == false) {
            if (!automatic && task?.isActive == true) stage = Stage.Checking
            return
        }
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        if (automatic && (!prefs.getBoolean("auto", false) ||
                now - prefs.getLong("last", 0) in 0 until 86_400_000L)) return
        if (!automatic) stage = Stage.Checking
        release = null
        task = scope.launch {
            try {
                val found = withContext(Dispatchers.IO) {
                    request(api).execute().use { response ->
                        if (response.code == 404) {
                            info = "项目暂无可用的正式发布，或发布页暂时不可用。"
                            return@withContext null
                        }
                        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                        val result = parse(JSONObject(response.body!!.string()), BuildConfig.VERSION_NAME)
                        if (result == null) info = "当前没有更高版本的正式更新。"
                        result
                    }
                }
                prefs.edit().putLong("last", now).apply()
                release = found
                stage = if (found != null) Stage.Available else if (automatic && stage == Stage.Idle) Stage.Idle else Stage.Message
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ensureActive()
                info = if (e is IllegalStateException) e.message.orEmpty() else "检查失败，请确认网络可访问 GitHub 后重试。"
                if (!automatic || stage == Stage.Checking) stage = Stage.Message
            } finally { call = null }
        }
    }

    fun download(context: Context) {
        val update = release ?: return
        if (task?.isCompleted == false) return
        percent = 0
        stage = Stage.Downloading
        val app = context.applicationContext
        task = scope.launch {
            try {
                apk = withContext(Dispatchers.IO) {
                    val dir = File(app.cacheDir, "launcher-updates").apply { mkdirs() }
                    val target = File(dir, "ZPCL-Next.apk")
                    val part = File(dir, "download.part.apk")
                    try {
                        target.delete()
                        check(dir.usableSpace > update.size) { "存储空间不足，请清理后重试。" }
                        val digest = MessageDigest.getInstance("SHA-256")
                        var count = 0L
                        request(update.url).execute().use { response ->
                            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                            response.body!!.byteStream().use { input ->
                                part.outputStream().buffered().use { out ->
                                    val buffer = ByteArray(128 * 1024)
                                    while (true) {
                                        ensureActive()
                                        val n = input.read(buffer)
                                        if (n == -1) break
                                        count += n
                                        check(count <= update.size) { "下载大小异常。" }
                                        out.write(buffer, 0, n)
                                        digest.update(buffer, 0, n)
                                        percent = (count * 100 / update.size).toInt()
                                    }
                                }
                            }
                        }
                        val actual = digest.digest().joinToString("") { "%02x".format(it) }
                        check(count == update.size && actual.equals(update.hash, true)) { "更新包完整性校验失败。" }
                        verify(app, part, update)
                        ensureActive()
                        check(part.renameTo(target)) { "无法保存安装包。" }
                        target
                    } finally { part.delete() }
                }
                stage = Stage.Ready
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ensureActive()
                info = if (e is IllegalStateException) e.message.orEmpty() else "下载更新失败，请检查网络和存储空间。"
                stage = Stage.Message
            } finally { call = null }
        }
    }

    fun install(context: Context) {
        try {
            val file = checkNotNull(apk?.takeIf { it.isFile })
            if (!context.packageManager.canRequestPackageInstalls()) {
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + context.packageName)))
                return
            }
            val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", file)
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            dismiss()
        } catch (_: Exception) {
            info = "无法打开安装程序，请检查安装权限或前往发布页。"
            stage = Stage.Message
        }
    }
}
