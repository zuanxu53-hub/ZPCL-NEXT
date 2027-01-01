// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentLinkedQueue
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal class RustControl(entry: JSONObject) {
    val path = entry.getString("path")
    val size = entry.getInt("size")
    private val sha = entry.getString("sha256")
    private val source = if (path == "LICENSE.md") path else
        "resource_pack/textures/" + entry.getString("source")

    init {
        require(size in 1..1048576 && !path.startsWith("/") && ".." !in path && '\\' !in path)
    }

    private fun matches(bytes: ByteArray) = bytes.size == size && RuntimeArchive.sha(bytes) == sha
    fun read(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream(size)
        RuntimeArchive.boundedCopy(input, out, size.toLong())
        return out.toByteArray().takeIf(::matches)
    }

    fun valid(file: File) = file.isFile && file.length() == size.toLong() &&
        file.inputStream().use { read(it) != null }

    fun install(dir: File, bytes: ByteArray) {
        check(matches(bytes)) { "触控贴图校验失败：$path" }
        val file = File(dir, path)
        file.parentFile!!.mkdirs()
        val part = File(file.parentFile, file.name + ".partial")
        try {
            part.writeBytes(bytes)
            check(part.renameTo(file)) { "无法保存触控贴图：$path" }
        } finally { part.delete() }
    }

    suspend fun download(revision: String, sources: RustControlSources = RustControlSources(),
                         fetch: suspend (URL) -> ByteArray? = ::request): ByteArray = coroutineScope {
        val errors = mutableListOf<String>()
        val raw = "https://raw.githubusercontent.com/Mojang/bedrock-samples/$revision/$source"
        val urls = listOf(
            raw,
            "https://gh-proxy.com/$raw",
            "https://cdn.jsdelivr.net/gh/Mojang/bedrock-samples@$revision/$source",
            "https://fastly.jsdelivr.net/gh/Mojang/bedrock-samples@$revision/$source",
            "https://gcore.jsdelivr.net/gh/Mojang/bedrock-samples@$revision/$source"
        ).map { URL(it) }
        val official = urls.first()
        try {
            val bytes = withTimeoutOrNull(if (sources.preferred == null) 2500L else 600L) { fetch(official) }
            if (bytes != null && matches(bytes)) return@coroutineScope bytes
            errors += "${official.host} 超时或校验不符"
        } catch (e: IOException) {
            errors += "${official.host} ${e.message.orEmpty().take(90)}"
        }
        val addresses = urls.drop(1)
        val preferred = sources.preferred
        // 首选源没有及时响应时再请求备用源；校验通过后取消其它请求。
        val results = Channel<Pair<URL, Result<ByteArray?>>>(addresses.size)
        val jobs = addresses.sortedBy { it.host != preferred }.mapIndexed { index, url ->
            launch {
                if (index > 0) delay(index * 350L)
                val result = try { Result.success(fetch(url)) }
                    catch (e: IOException) { Result.failure(e) }
                results.send(url to result)
            }
        }
        try {
            val data = withTimeoutOrNull(8000L) {
                repeat(addresses.size) {
                    val (url, result) = results.receive()
                    val bytes = result.getOrNull()
                    if (bytes != null && matches(bytes)) {
                        sources.preferred = url.host
                        return@withTimeoutOrNull bytes
                    }
                    val message = result.exceptionOrNull()?.message ?: "校验不符"
                    val detail = if (message.contains("reset", true)) "连接被重置" else message.take(90)
                    errors += "${url.host} $detail"
                }
                null
            }
            if (data == null) {
                if (errors.size < urls.size) errors += "下载源响应超时"
                throw IOException("触控资源 $path 获取失败，已保留游戏资源。\n" + errors.joinToString("\n"))
            }
            data
        } finally {
            jobs.forEach { it.cancel() }
            results.cancel()
        }
    }

    internal suspend fun request(url: URL): ByteArray? = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching {
                    response.use {
                        if (it.isRedirect) {
                            val reason = if (it.header("Location").isNullOrBlank()) "缺少目标地址" else "目标地址无效或协议不安全"
                            throw IOException("HTTP ${it.code} 重定向失败：$reason")
                        }
                        if (it.code != 200) throw IOException("HTTP ${it.code}")
                        it.body?.byteStream()?.let { input -> read(input) }
                    }
                })
            }
        })
    }

    companion object {
        // 同一批小文件共享连接，保留系统证书验证与主机名校验。
        private val client by lazy {
            // Official and mirror URLs are HTTPS. Follow CDN moves, never downgrade to HTTP.
            OkHttpClient.Builder().followRedirects(true).followSslRedirects(false)
                .retryOnConnectionFailure(true)
                .connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
                .callTimeout(12, TimeUnit.SECONDS).build()
        }
    }
}

internal data class RustControlProgress(
    val label: String, val done: Int, val total: Int, val downloaded: Long = 0
) {
    val remaining get() = (total - done).coerceAtLeast(0)
    val percent get() = if (total == 0) 0 else 100 * done / total
}

internal class RustControlSources {
    @Volatile var preferred: String? = null

    suspend fun repair(dir: File, missing: List<RustControl>, local: Map<String, ByteArray>,
                       onProgress: suspend (RustControlProgress) -> Unit, retryDelay: Long = 1000,
                       total: Int = missing.size,
                       download: suspend (RustControl) -> ByteArray) {
        val pending = mutableListOf<RustControl>()
        for (file in missing) {
            currentCoroutineContext().ensureActive()
            val data = local[file.path]
            if (data == null) pending.add(file) else file.install(dir, data)
        }
        var complete = total - pending.size
        var downloaded = 0L
        val lock = Mutex()
        suspend fun report(label: String) = onProgress(RustControlProgress(label, complete, total, downloaded))
        report(if (pending.isEmpty()) "触控资源已就绪" else "正在下载触控资源")
        repeat(2) { round ->
            if (pending.isEmpty()) return
            if (round > 0) {
                report("正在重试触控资源")
                delay(retryDelay)
            }
            val failed = ConcurrentLinkedQueue<Pair<RustControl, IOException>>()
            val before = complete
            val parallel = if (round == 0) 4 else 2
            GameDownloader.runQueue(pending.size, parallel) { i ->
                // 所有来源均不可用时，不让剩余几十个文件逐个耗尽超时时间。
                if (failed.size >= parallel && lock.withLock { complete == before }) return@runQueue
                val entry = pending[i]
                val data = try {
                    download(entry)
                } catch (e: IOException) {
                    failed.add(entry to e)
                    return@runQueue
                }
                currentCoroutineContext().ensureActive()
                entry.install(dir, data)
                lock.withLock {
                    complete++
                    downloaded += data.size
                    report(if (round == 0) "正在下载触控资源" else "正在重试触控资源")
                }
            }
            if (failed.isEmpty()) return
            pending.removeAll { it.valid(File(dir, it.path)) }
            if (pending.isEmpty()) return
            if (round == 1) {
                val cause = failed.first().second
                throw IOException("还缺 ${pending.size} 个触控文件，可点击「补齐资源」继续。\n${cause.message}", cause)
            }
        }
    }
}
