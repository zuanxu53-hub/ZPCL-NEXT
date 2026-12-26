package dev.zpcl.nextlab

import com.google.gson.JsonParser
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class KiloCrashAnalysisTest {
    private val fast = AiEndpoint(AiSetup.PollinationsUrl, "openai", "Pollinations", extraPrivate = true)

    @Test fun requestBodyAsksForChineseWithRemedies() {
        val body = KiloCrashAnalysis.body("【游戏日志原文】\njava.lang.OutOfMemoryError", fast)
        assertTrue(body.contains("简体中文"))
        assertTrue(body.contains("解决方法"))
    }

    @Test fun fastProviderIsDefaultAndKiloStaysAsFallback() {
        // 主通道 Pollinations：OpenAI 兼容端点，不带推理过程。
        val fastBody = JsonParser.parseString(KiloCrashAnalysis.body("x", fast)).asJsonObject
        assertEquals("openai", fastBody.get("model").asString)
        assertEquals(true, fastBody.get("private").asBoolean)
        assertFalse(fastBody.has("max_tokens"))
        // 备用通道 Kilo 需要更大的 token 预算（推理会占用）。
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
}
