// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import okio.Buffer
import okio.GzipSink
import okio.buffer

/** https://fylog.cn/api-docs?version=logshare — 只保留公开分享页，不记录响应正文或删除密钥。 */
internal object Fylog {
    private val http by lazy {
        OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(45, TimeUnit.SECONDS).build()
    }
    private val sensitive = Regex(
        """(?i)\b(?:password|passwd|client[_-]?token|api[_-]?key|token|secret|cookie)\b["']?\s*[:=]\s*(?:"[^"\r\n]*"|'[^'\r\n]*'|[^\s,;}\]]+)"""
    )
    private val email = Regex("""[\w.+%-]+@[\w.-]+\.[a-zA-Z]{2,}""")

    const val FILE_NAME = "latest.log"

    private fun clean(raw: String): String {
        val text = redactGameDiagnostics(GameLogFormat.plain(raw))
        return email.replace(sensitive.replace(text, "<已隐藏>"), "<邮箱>")
    }

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun request(report: GameErrorReport): Request {
        val request = Request.Builder().url("https://fylog.cn/1/log")
        val full = report.fullOutput
        if (full != null) {
            // LogShare 支持 HTTP gzip。按行分块脱敏，避免同时构造多份完整日志和 JSON。
            val compressed = Buffer()
            var total = 0L
            var hasText = false
            GzipSink(compressed).buffer().use { sink ->
                sink.writeUtf8("{\"files\":[{\"name\":\"$FILE_NAME\",\"content\":").writeByte(34)
                full.readChunks { chunk ->
                    val part = clean(chunk)
                    if (part.isNotBlank()) hasText = true
                    total += part.toByteArray().size
                    if (total > GameLogFormat.SHARE_BYTES) throw IOException("日志超过 20 MiB，请导出错误报告。")
                    val quoted = JSONObject.quote(part)
                    sink.writeUtf8(quoted, 1, quoted.length - 1)
                }
                sink.writeByte(34).writeUtf8("}]}")
            }
            if (!hasText) throw IOException("这份报告中没有可分享的日志内容。请先点「查看输出」确认有游戏输出，或导出错误报告。")
            return request.header("Content-Encoding", "gzip")
                .post(compressed.readByteString().toRequestBody(jsonType)).build()
        }
        val text = clean(report.output)
        if (text.isBlank()) throw IOException("这份报告中没有可分享的日志内容。请先点「查看输出」确认有游戏输出，或导出错误报告。")
        val file = JSONObject().put("name", FILE_NAME).put("content", text)
        val body = JSONObject().put("files", JSONArray().put(file)).toString()
            .toRequestBody(jsonType)
        return request.post(body).build()
    }

    internal class Rejected(message: String) : IOException(message)

    private fun link(response: Response): String {
        if (response.code == 422) {
            val error = runCatching { JSONObject(response.peekBody(8192).string()).optString("error") }
                .getOrNull()?.take(240)?.takeIf { it.isNotBlank() } ?: "这份日志未通过校验。"
            throw Rejected("枫迹日志拒绝了上传（422）\n" + redactGameDiagnostics(error))
        }
        if (response.code != 200) throw IOException(when (response.code) {
            400 -> "枫迹日志未接受上传格式或文件名，请检查日志编码与文件名（400）。"
            413 -> "日志超过枫迹日志的大小限制，请改用「导出错误报告」。"
            429, 503 -> "枫迹日志暂时繁忙，请稍后重试。"
            else -> "上传失败（HTTP ${response.code}），请稍后重试。"
        })
        val json = runCatching { JSONObject(response.peekBody(65536).string()) }.getOrNull()
        val id = json?.optString("id").orEmpty()
        val url = json?.optString("url").orEmpty()
        if (json?.optBoolean("success") != true || !id.matches(Regex("[a-zA-Z0-9_-]{1,128}")) ||
            url != "https://fylog.cn/$id") throw IOException("未收到有效的枫迹日志分享链接。")
        return url
    }

    suspend fun upload(report: GameErrorReport, client: Call.Factory = http): String = withContext(Dispatchers.IO) {
        val call = client.newCall(request(report))
        suspendCancellableCoroutine { result ->
            result.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    result.resumeWith(Result.failure(IOException("无法连接枫迹日志，请检查网络后重试。")))
                }
                override fun onResponse(call: Call, response: Response) {
                    result.resumeWith(runCatching { response.use(::link) })
                }
            })
        }
    }
}
