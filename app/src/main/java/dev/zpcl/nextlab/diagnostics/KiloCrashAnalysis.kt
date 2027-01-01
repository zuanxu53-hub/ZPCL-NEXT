/* SPDX-License-Identifier: GPL-3.0-or-later */
package dev.zpcl.nextlab

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal object KiloCrashAnalysis {

    private val client by lazy {
        OkHttpClient.Builder().callTimeout(90, TimeUnit.SECONDS)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(80, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build()
    }
    private val signatures = listOf(
        "incompatible mods found" to "模组加载器报告模组不兼容",
        "mod 不兼容" to "模组加载器报告模组不兼容",
        "modresolutionexception: duplicate" to "模组加载器报告存在重复模组",
        "unsupportedclassversionerror" to "UnsupportedClassVersionError：Java 版本不匹配",
        "outofmemoryerror" to "OutOfMemoryError：JVM 内存不足",
        "unsatisfiedlinkerror" to "UnsatisfiedLinkError：原生库加载失败",
        "failed to load a library" to "运行时报告原生库加载失败",
        "mixinapplyerror" to "MixinApplyError：模组注入失败",
        "invalidmixinexception" to "InvalidMixinException：模组注入失败",
        "sigabrt" to "原生进程收到 SIGABRT",
        "sigsegv" to "原生进程收到 SIGSEGV",
        "egl_bad_match" to "EGL_BAD_MATCH：图形配置不匹配",
        "vk_error_device_lost" to "VK_ERROR_DEVICE_LOST：Vulkan 设备丢失",
        "sha-1 不匹配" to "文件 SHA-1 校验不匹配",
    )
    private val components = listOf("fabricloader" to "Fabric Loader", "neoforge" to "NeoForge",
        "forge" to "Forge", "quilt_loader" to "Quilt", "sodium" to "Sodium", "iris" to "Iris", "lwjgl" to "LWJGL")

    /** 单次最多发送的日志字符数：足够覆盖典型崩溃堆栈，又不至于让免费模型超时。 */
    private const val MAX_LOG_CHARS = 24_000

    /**
     * 发给模型的诊断文本：**完整日志正文 + 已归纳的特征**，不是白名单摘要。
     *
     * 之前只发几条固定词汇，导致界面上出现「未识别到可分析的错误特征」——真正的堆栈
     * 全被挡在外面。现在改成把脱敏后的日志本体发出去，由模型自己读堆栈。
     *
     * 脱敏在 [redactGameDiagnostics] 里做（令牌、Bearer、client id、xuid 等一律替换成占位符）；
     * 报告本身来自 [GameActivity] 时已经脱敏过，这里再兜一次底防止重复调用路径漏掉。
     */
    fun diagnosticFacts(report: GameErrorReport): String? {
        // 结论行和日志正文都要脱敏：结论里也可能带着 --accessToken 之类的参数串。
        val header = redactGameDiagnostics(report.detail).trim()
        val log = redactGameDiagnostics(report.output).trim()
        if (header.isEmpty() && log.isEmpty()) return null

        val hints = signatures.filter { (signature, _) ->
            (header + "\n" + log).contains(signature, ignoreCase = true)
        }.map { it.second }.distinct()
        val found = components.filter { (signature, _) ->
            (header + "\n" + log).contains(signature, ignoreCase = true)
        }.map { it.second }

        return buildString {
            appendLine("【启动器给出的结论】")
            appendLine(header.ifEmpty { "（无）" })
            if (hints.isNotEmpty()) {
                appendLine()
                appendLine("【启动器识别到的已知特征】")
                hints.forEach { appendLine("- $it") }
            }
            if (found.isNotEmpty()) {
                appendLine()
                appendLine("【日志中出现的组件，未必是根因】")
                appendLine(found.joinToString("、"))
            }
            appendLine()
            appendLine("【游戏日志原文】")
            if (log.isEmpty()) {
                append("（本次没有捕获到游戏输出）")
            } else {
                // 保留尾部：崩溃现场总是在最后。
                if (log.length > MAX_LOG_CHARS) appendLine("（日志过长，仅保留最后 $MAX_LOG_CHARS 字符）")
                append(log.takeLast(MAX_LOG_CHARS))
            }
        }
    }

    fun localAdvice(facts: String): String? = when {
        facts.contains("OutOfMemoryError: Java heap space", true) ->
            "Java 堆内存不足。检查内存分配，尝试降低材质包分辨率或减少模组。"
        facts.contains("UnsupportedClassVersionError", true) ->
            "Java 版本不匹配。请核对游戏和模组要求的 Java 版本。"
        facts.contains("modresolutionexception: duplicate", true) ->
            "发现重复模组。请检查同一模组的多个版本。"
        facts.contains("incompatible mods found", true) ->
            "发现模组冲突或依赖缺失。请检查加载器列出的依赖版本。"
        facts.contains("VK_ERROR_DEVICE_LOST", true) ->
            "Vulkan 设备丢失。可先关闭光影并降低渲染距离后重试。"
        else -> null
    }

    internal fun body(facts: String, endpoint: AiEndpoint): String = JsonObject().apply {
        addProperty("model", endpoint.model)
        if (endpoint.stream) addProperty("stream", true)
        // Kilo 会先产推理过程，推理同样吃 token；实测 1600 才能拿到完整三段式。
        // 其它端点留空用服务端默认，避免把上限压得太死又截断正文。
        if (endpoint.maxTokens > 0) addProperty("max_tokens", endpoint.maxTokens)
        if (endpoint.extraPrivate) addProperty("private", true)
        addProperty("temperature", 0.2)
        add("messages", JsonArray().apply {
            add(JsonObject().apply {
                addProperty("role", "system")
                addProperty("content", PROMPT)
            })
            add(JsonObject().apply { addProperty("role", "user"); addProperty("content", facts) })
        })
    }.toString()

    private val PROMPT = "你是 ZPCL Next（Android 上的 Minecraft Java 版启动器）的故障排查助手。" +
        "用户会给你启动器结论和游戏日志原文，其中可能包含 Java 异常堆栈、原生崩溃信号、模组加载器输出。" +
        "必须全程使用简体中文作答。只输出三个小节，标题分别为「可能原因」「解决方法」「如何验证」。" +
        "全文不超过 320 个汉字：可能原因最多 2 条，解决方法最多 3 条（每条一行，要写到启动器里的具体位置，" +
        "如「版本设置 → 重新安装该版本」「设置 → 启动 → 内存分配」），如何验证 1 到 2 条。" +
        "只依据给出的日志判断，不编造版本号或文件路径；日志不足以判断时直接说明还需要哪项信息。" +
        "不要开场白和总结，不要索要账号凭据，不要建议删除存档或关闭系统安全功能。"

    /** 按用户在设置里选的通道分析；自动选择会先快后慢，显式选择只走该通道。 */
    suspend fun analyze(
        facts: String, setup: AiSetup, http: OkHttpClient = client,
        firstTextTimeoutMs: Long = 10_000L, progress: (String, String) -> Unit
    ): String {
        val plan = setup.plan()
        if (plan.isEmpty()) throw IOException("所选通道还没配置完整。请到「设置 → 其他 → AI 分析」填写端点地址。")
        var last: IOException? = null
        for (endpoint in plan) {
            try {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                progress(endpoint.label, "")
                return call(http, endpoint, facts, firstTextTimeoutMs) { progress(endpoint.label, it) }
            } catch (_: IllegalArgumentException) {
                throw IOException("请检查 AI 端点地址和密钥格式。")
            } catch (e: IOException) {
                last = e
            }
        }
        throw last ?: IOException("AI 分析暂不可用，请稍后重试。")
    }

    private suspend fun call(
        http: OkHttpClient, endpoint: AiEndpoint, facts: String, firstTextTimeoutMs: Long,
        partial: (String) -> Unit
    ): String {
        val builder = Request.Builder().url(endpoint.url)
        if (endpoint.apiKey.isNotEmpty()) builder.header("Authorization", "Bearer ${endpoint.apiKey}")
        val request = builder.post(body(facts, endpoint).toRequestBody("application/json".toMediaType())).build()
        val call = http.newCall(request)
        // 只限制首段可见正文的等待时间。收到正文后由 OkHttp 的常规超时保护整次请求。
        val started = CompletableDeferred<Unit>()
        val result = CompletableDeferred<String>()
        result.invokeOnCompletion { started.complete(Unit) } // HTTP 错误和非流式回复也要立即唤醒等待方
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                result.completeExceptionally(IOException("无法连接 ${endpoint.label}，请检查网络后重试。", e))
            }
            override fun onResponse(call: Call, response: Response) {
                var hasText = false
                runCatching {
                    response.use {
                        parseResponse(it, endpoint) { text ->
                            if (!hasText && text.isNotBlank()) hasText = started.complete(Unit)
                            if (hasText && result.isActive) partial(text)
                        }
                    }
                }.fold(result::complete, result::completeExceptionally)
            }
        })
        try {
            // 若首字与超时同时到达，只有成功完成 started 的一方能继续。
            if (endpoint.stream && withTimeoutOrNull(firstTextTimeoutMs) { started.await() } == null &&
                started.complete(Unit)) {
                throw IOException("${endpoint.label} 未在规定时间内返回正文，请重试。")
            }
            return result.await()
        } finally {
            if (!result.isCompleted) {
                result.cancel()
                call.cancel()
            }
        }
    }

    private fun parseResponse(response: Response, endpoint: AiEndpoint, partial: (String) -> Unit): String {
        if (response.isSuccessful && response.header("Content-Type").orEmpty().startsWith("text/event-stream", true)) {
            return readStream(response.body?.source() ?: throw IOException("未收到分析结果。"), endpoint.label, partial)
        }
        val raw = response.peekBody(256 * 1024L).string()
        if (!response.isSuccessful) {
            // Pollinations 的免费额度是「每 IP 每 45 秒一次」，用 402 + FREE_LIMIT 表达。
            val limited = raw.contains("FREE_LIMIT") || "Free limit reached" in raw
            throw IOException(when {
                limited -> "${endpoint.label} 免费额度暂时用尽（每 45 秒一次），请稍后重试。"
                response.code == 401 || response.code == 403 -> "${endpoint.label} 拒绝了请求，请到设置里检查密钥。"
                response.code == 429 -> "${endpoint.label} 请求过于频繁，请稍后重试。"
                else -> "${endpoint.label} 暂不可用（HTTP ${response.code}），请稍后重试。"
            })
        }
        return readAnswer(raw, endpoint.label)
    }

    internal fun readStream(source: okio.BufferedSource, label: String, partial: (String) -> Unit): String {
        val text = StringBuilder()
        var remaining = 256 * 1024L
        while (remaining > 0 && !source.exhausted()) {
            val line = source.readUtf8LineStrict(remaining)
            remaining -= line.toByteArray().size + 1
            if (!line.startsWith("data:")) continue
            val data = line.substring(5).trim()
            if (data == "[DONE]") return validate(text.toString().trim(), label)
            if (data.isEmpty()) continue
            try {
                val choices = JsonParser.parseString(data).asJsonObject.getAsJsonArray("choices")
                if (choices.size() == 0) continue
                val choice = choices[0].asJsonObject
                val reason = choice.get("finish_reason")?.takeUnless { it.isJsonNull }?.asString
                if (reason != null && reason != "stop") throw IOException("$label 的回答未完成。")
                val chunk = choice.getAsJsonObject("delta")?.get("content")
                if (chunk != null && !chunk.isJsonNull) {
                    text.append(chunk.asString)
                    if (text.length > 10_000) throw IOException("$label 的回答过长。")
                    partial(text.toString())
                }
                if (reason == "stop") return validate(text.toString().trim(), label)
            } catch (_: RuntimeException) {
                throw IOException("$label 的流式回复格式异常。")
            }
        }
        throw IOException("$label 的连接中断，请重试。")
    }

    internal fun readAnswer(raw: String, providerLabel: String = "AI"): String {
        val answer = runCatching {
            JsonParser.parseString(raw).asJsonObject.getAsJsonArray("choices")[0].asJsonObject
                .getAsJsonObject("message").get("content").asString.trim()
        }.getOrNull()?.takeIf(String::isNotBlank)?.take(10_000)
            ?: throw IOException("$providerLabel 未返回完整的分析，请重试。")
        return validate(answer, providerLabel)
    }

    private fun validate(answer: String, providerLabel: String): String {
        val remedy = answer.substringAfter("解决方法", "").substringBefore("如何验证")
        if (answer.count { it in '\u4e00'..'\u9fff' } < 40 || remedy.count { it in '\u4e00'..'\u9fff' } < 12) {
            throw IOException("$providerLabel 没有返回完整的中文解决方法，请重试。")
        }
        return answer
    }
}