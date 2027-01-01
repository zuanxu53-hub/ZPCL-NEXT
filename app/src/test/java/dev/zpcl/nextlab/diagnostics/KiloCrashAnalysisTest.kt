package dev.zpcl.nextlab

import com.google.gson.JsonParser
import java.io.IOException
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class KiloCrashAnalysisTest {
    private val fast = AiEndpoint(AiSetup.PollinationsUrl, "openai", "Pollinations", extraPrivate = true)

    @Test fun requestBodyAsksForChineseWithRemedies() {
        val body = KiloCrashAnalysis.body("【游戏日志原文】\njava.lang.OutOfMemoryError", fast)
        assertTrue(body.contains("简体中文"))
        assertTrue(body.contains("解决方法"))
    }

    @Test fun manualProvidersKeepTheirOptions() {
        // Pollinations：OpenAI 兼容端点，不带推理过程。
        val fastBody = JsonParser.parseString(KiloCrashAnalysis.body("x", fast)).asJsonObject
        assertEquals("openai", fastBody.get("model").asString)
        assertEquals(true, fastBody.get("private").asBoolean)
        assertFalse(fastBody.has("max_tokens"))
        // Kilo 需要更大的 token 预算（推理会占用）。
        val kilo = AiEndpoint(AiSetup.KiloUrl, "kilo-auto/free", "Kilo", maxTokens = 1600)
        val fallback = JsonParser.parseString(KiloCrashAnalysis.body("x", kilo)).asJsonObject
        assertEquals("kilo-auto/free", fallback.get("model").asString)
        assertEquals(1600, fallback.get("max_tokens").asInt)
    }

    @Test fun rateLimitedResponseIsExplainedInChinese() {
        val error = runCatching {
            KiloCrashAnalysis.readAnswer("""{"status":402,"success":false,"error":{"code":"FREE_LIMIT","message":"Free limit reached"}}""")
        }.exceptionOrNull()
        assertTrue(error is IOException)
    }
    @Test fun fullLogIsSentSoTheModelCanReadStackTraces() {
        val trace = """
            Exception in thread "main" java.lang.NoClassDefFoundError: net/minecraft/client/main/Main
            Caused by: java.lang.ClassNotFoundException: net.minecraft.client.main.Main
                at java.base/java.net.URLClassLoader.findClass(URLClassLoader.java:445)
        """.trimIndent()
        val facts = checkNotNull(KiloCrashAnalysis.diagnosticFacts(GameErrorReport("启动失败", trace)))
        // 关键：堆栈原文必须在，否则模型无从判断。
        assertTrue(facts.contains("NoClassDefFoundError"))
        assertTrue(facts.contains("URLClassLoader.findClass"))
        assertTrue(facts.contains("启动失败"))
    }

    @Test fun logWithoutAnyKnownSignatureIsStillAnalyzable() {
        val facts = KiloCrashAnalysis.diagnosticFacts(GameErrorReport("游戏异常退出", "something odd happened here"))
        assertNotNull(facts)
        assertTrue(facts!!.contains("something odd happened here"))
    }

    @Test fun credentialsAreRemovedBeforeUpload() {
        val facts = checkNotNull(KiloCrashAnalysis.diagnosticFacts(GameErrorReport(
            "--accessToken SECRET-TOKEN-1234 and Bearer abc.def.ghi",
            "java.lang.OutOfMemoryError at --xuid 2535410000000000")))
        assertFalse(facts.contains("SECRET-TOKEN-1234"))
        assertFalse(facts.contains("abc.def.ghi"))
        assertFalse(facts.contains("2535410000000000"))
        assertTrue(facts.contains("OutOfMemoryError"))
    }

    @Test fun onlyEmptyReportIsRefused() {
        assertNull(KiloCrashAnalysis.diagnosticFacts(GameErrorReport("", "")))
    }

    @Test fun onlyCompleteChineseRemediesAreDisplayed() {
        val valid = "可能原因：游戏分配的 Java 堆内存偏小，加载模组时不足以维持运行。" +
            "解决方法：打开设置中的内存分配，把上限调高到设备物理内存的一半左右，然后重新启动游戏。" +
            "如何验证：进入游戏后查看调试信息里的内存数值，确认上限已经变为新的值。"
        assertEquals(valid, KiloCrashAnalysis.readAnswer("""{"choices":[{"message":{"content":"$valid"}}]}"""))
        assertThrows(IOException::class.java) {
            KiloCrashAnalysis.readAnswer("""{"choices":[{"message":{"content":"Use a compatible Java version."}}]}""")
        }
        // 有中文但没有「解决方法」小节时同样拒绝，避免用户看到无从下手的答复。
        assertThrows(IOException::class.java) {
            KiloCrashAnalysis.readAnswer("""{"choices":[{"message":{"content":"可能原因：内存不足。如何验证：再看一次。"}}]}""")
        }
        assertThrows(IOException::class.java) { KiloCrashAnalysis.readAnswer("{}") }
    }

    @Test fun streamAssemblesTextAndIgnoresReasoning() {
        val parts = mutableListOf<String>()
        val first = "可能原因：游戏运行时可用内存过少，加载资源时出现内存不足。"
        val last = "解决方法：请先降低材质包分辨率并减少同时启用的模组。如何验证：重新启动游戏。"
        val input = okio.Buffer().writeUtf8("""
            : ping
            data: {"choices":[{"delta":{"reasoning_content":"hidden"}}]}
            data: {"choices":[{"delta":{"content":"$first"}}]}
            data: {"choices":[{"delta":{"content":"$last"}}]}
            data: [DONE]
        """.trimIndent() + "\n\n")
        assertEquals(first + last, KiloCrashAnalysis.readStream(input, "test") { parts.add(it) })
        assertEquals(listOf(first, first + last), parts)
    }

    @Test fun brokenStreamsAreRetryable() {
        for (line in listOf("data: {", "data: {}", "data: {\"choices\":[{\"delta\":{\"content\":\"片段\"}}]}")) {
            assertThrows(IOException::class.java) {
                KiloCrashAnalysis.readStream(okio.Buffer().writeUtf8(line + "\n"), "test") {}
            }
        }
    }

    @Test fun localAdviceRequiresSpecificEvidence() {
        assertNull(KiloCrashAnalysis.localAdvice("normal exit"))
        assertTrue(KiloCrashAnalysis.localAdvice("java.lang.OutOfMemoryError: Java heap space")!!.contains("堆内存"))
        assertNull(KiloCrashAnalysis.localAdvice("OutOfMemoryError: unable to create native thread"))
    }

    private val completeAnswer = "可能原因：游戏可用内存不足，加载资源时发生错误。解决方法：请降低材质包分辨率并减少同时启用的模组。如何验证：重新进入游戏。"

    // The first provider pauses between SSE events. All requests stay inside this interceptor.
    private fun delayedStream(initial: String, pauseMs: Long) = okhttp3.OkHttpClient.Builder()
        .callTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            val body = if (request.url.host == "api.jarvisclaw.ai") {
                object : okhttp3.ResponseBody() {
                    override fun contentLength() = -1L
                    override fun contentType() = null
                    private val stream = object : okio.Source {
                        var part = 0
                        override fun timeout() = okio.Timeout.NONE
                        override fun close() {}
                        override fun read(sink: okio.Buffer, byteCount: Long): Long {
                            val data = when (part++) {
                                0 -> initial + "\n\n"
                                1 -> {
                                    Thread.sleep(pauseMs)
                                    """data: {"choices":[{"delta":{"content":"$completeAnswer"}}]}""" + "\n\ndata: [DONE]\n\n"
                                }
                                else -> return -1L
                            }
                            val bytes = data.toByteArray()
                            sink.write(bytes)
                            return bytes.size.toLong()
                        }
                    }.buffer()
                    override fun source() = stream
                }
            } else """{"choices":[{"message":{"content":"$completeAnswer"}}]}""".toResponseBody()
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("test").body(body)
                .apply { if (request.url.host == "api.jarvisclaw.ai") header("Content-Type", "text/event-stream") }
                .build()
        }.build()

    @Test fun firstVisibleCharacterStopsTheProviderSwitchTimer() = runBlocking {
        val client = delayedStream("""data: {"choices":[{"delta":{"content":"一"}}]}""", 850)
        val providers = mutableListOf<String>()
        val answer = KiloCrashAnalysis.analyze("synthetic", AiSetup(), client, firstTextTimeoutMs = 500) { label, text ->
            if (text.isEmpty()) providers.add(label)
        }
        assertEquals("一" + completeAnswer, answer)
        assertEquals(listOf("JarvisClaw"), providers)
    }

    @Test fun heartbeatReasoningAndWhitespaceDoNotStopTheTimer() = runBlocking {
        val client = delayedStream("""
            : ping
            data: {"choices":[{"delta":{"reasoning_content":"hidden"}}]}
            data: {"choices":[{"delta":{"content":"  "}}]}
        """.trimIndent(), 850)
        val events = java.util.concurrent.CopyOnWriteArrayList<String>()
        val answer = KiloCrashAnalysis.analyze("synthetic", AiSetup(), client, firstTextTimeoutMs = 500) { label, text ->
            events.add(label + text)
        }
        assertEquals(completeAnswer, answer)
        assertEquals(listOf("JarvisClaw", "OVHcloud"), events)
    }

    @Test fun rateLimitFallsBackWithoutSendingKeys() = kotlinx.coroutines.runBlocking {
        val hosts = mutableListOf<String>()
        val answer = "可能原因：游戏可用内存不足，加载资源时发生错误。解决方法：请降低材质包分辨率并减少同时启用的模组。如何验证：重新进入游戏。"
        val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertNull(request.header("Authorization"))
            hosts.add(request.url.host)
            val limited = hosts.size == 1
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(if (limited) 429 else 200).message("test")
                .body((if (limited) "{}" else """{"choices":[{"message":{"content":"$answer"}}]}""").toResponseBody())
                .build()
        }.build()
        val result = KiloCrashAnalysis.analyze("synthetic", AiSetup(customKey = "test"), client) { _, _ -> }
        assertEquals(answer, result)
        assertEquals(listOf("api.jarvisclaw.ai", "oai.endpoints.kepler.ai.cloud.ovh.net"), hosts)
    }
}
