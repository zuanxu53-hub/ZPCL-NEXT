package dev.zpcl.nextlab

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

internal object ToolboxFiles {
    private val client = OkHttpClient.Builder().followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    suspend fun echo(): String? = runInterruptible(Dispatchers.IO) {
        val request = Request.Builder().url("https://zpcl.fun/api/random?type=cave").build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                JSONObject(response.peekBody(16384).string()).optString("text").trim().take(1000).ifBlank { null }
            }
        } catch (_: IOException) { null }
        catch (_: org.json.JSONException) { null }
    }

    data class Candidate(val file: File, val bytes: Long, val modified: Long) {
        fun remove(): Boolean = try {
            file.isFile && file.canonicalFile == file && file.length() == bytes &&
                file.lastModified() == modified && file.delete()
        } catch (_: IOException) { false }
    }

    fun scan(root: File, game: Boolean, now: Long = System.currentTimeMillis()): List<Candidate> {
        val base = root.canonicalFile
        val result = mutableListOf<Candidate>()
        fun collect(dir: File, accepts: (String) -> Boolean) {
            if (dir.canonicalFile != dir) return
            for (file in dir.listFiles().orEmpty()) {
                if (!accepts(file.name) || !file.isFile || Files.isSymbolicLink(file.toPath())) continue
                val modified = file.lastModified()
                if (modified > 0 && now - modified >= TimeUnit.DAYS.toMillis(7))
                    result.add(Candidate(file, file.length(), modified))
            }
        }
        if (game) {
            val versions = File(base, "versions").listFiles().orEmpty().filter { it.isDirectory && it.canonicalFile == it }
            for (dir in listOf(base) + versions) {
                collect(dir) { it.startsWith("hs_err_pid") && it.endsWith(".log") }
                collect(File(dir, "logs")) { it.endsWith(".log.gz") }
                collect(File(dir, "crash-reports")) { it.startsWith("crash-") && it.endsWith(".txt") }
            }
        } else {
            for (name in listOf("microsoft-skins", "third_party_heads", "optifine", "world-downloads"))
                collect(File(base, name)) { true }
            collect(base) { it.startsWith("modpack-") && it.endsWith(".zip") }
        }
        return result
    }

    fun start(context: Context, address: String, folder: Uri, name: String, label: String) {
        val url = address.trim().toHttpUrlOrNull()
        require(url != null && url.isHttps && url.username.isEmpty() && url.password.isEmpty()) { "请填写有效的 HTTPS 下载地址。" }
        val filename = name.trim().ifEmpty { url.pathSegments.last() }
        require(FileDownloads.validFileName(filename)) { "请填写有效的文件名。" }
        val resolver = context.applicationContext.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val item = FileJob(DownloadTaskIds.allocate(), filename, label, label)
        FileDownloads.enqueue(item) { progress ->
            withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()
                val request = Request.Builder().url(url).header("Accept-Encoding", "identity").build()
                client.newCall(request).execute().use { response ->
                    if (response.code != 200) throw IOException("服务器返回 HTTP ${response.code}")
                    val body = response.body ?: throw IOException("服务器响应为空")
                    val length = body.contentLength()
                    item.total = length.coerceAtLeast(0)
                    job.ensureActive()
                    val target = DocumentsContract.createDocument(resolver, parent, "application/octet-stream", filename)
                        ?: throw IOException("无法在所选目录创建文件")
                    var complete = false
                    try {
                        val output = resolver.openOutputStream(target) ?: throw IOException("无法写入文件")
                        output.use { sink ->
                            val input = body.byteStream()
                            val buffer = ByteArray(65536)
                            while (true) {
                                job.ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                sink.write(buffer, 0, count)
                                progress.bytes.addAndGet(count.toLong())
                            }
                        }
                        if (length >= 0 && progress.bytes.get() != length) throw IOException("下载文件长度不符")
                        job.ensureActive()
                        complete = true
                        target.toString()
                    } finally {
                        if (!complete) runCatching { DocumentsContract.deleteDocument(resolver, target) }
                    }
                }
            }
        }
    }
}
