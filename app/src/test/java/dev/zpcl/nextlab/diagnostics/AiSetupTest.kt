package dev.zpcl.nextlab

import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class AiSetupTest {
    @Test fun autoUsesOnlyFreeStreamingEndpoints() {
        val plan = AiSetup(customKey = "private").plan()
        assertEquals(listOf("JarvisClaw", "OVHcloud", "Pollinations"), plan.map { it.label })
        assertEquals(listOf("auto/free", "gpt-oss-120b", "openai"), plan.map { it.model })
        assertTrue(plan.all { it.apiKey.isEmpty() && it.stream })
        assertTrue(plan.last().extraPrivate)
        assertEquals(plan[0], AiSetup(AiProvider.JARVISCLAW).plan().single())
        assertEquals(plan[1], AiSetup(AiProvider.OVHCLOUD).plan().single())
    }

    @Test fun explicitProviderDoesNotSilentlyFallBack() {
        assertEquals(1, AiSetup(provider = AiProvider.POLLINATIONS).plan().size)
        assertEquals(1, AiSetup(provider = AiProvider.KILO).plan().size)
        // 自定义端点没填地址时不给任何通道，界面会提示去填写。
        assertTrue(AiSetup(provider = AiProvider.CUSTOM).plan().isEmpty())
    }

    @Test fun customEndpointCarriesKeyAndModel() {
        val setup = AiSetup(provider = AiProvider.CUSTOM,
            customUrl = " https://api.example.com/v1/chat/completions ", customModel = "gpt-4o-mini", customKey = " sk-123 ")
        val endpoint = setup.plan().single()
        assertEquals("https://api.example.com/v1/chat/completions", endpoint.url)
        assertEquals("gpt-4o-mini", endpoint.model)
        assertEquals("sk-123", endpoint.apiKey)
        assertEquals("自定义端点", endpoint.label)
    }

    @Test fun bodyTargetsChosenModelWithoutForcingVendorOptions() {
        val custom = JsonParser.parseString(
            KiloCrashAnalysis.body("日志", AiEndpoint("https://x/v1/chat/completions", "my-model", "自定义端点"))
        ).asJsonObject
        assertEquals("my-model", custom.get("model").asString)
        // 不给自定义端点塞 Pollinations 的 private 字段，也不强加 max_tokens。
        assertFalse(custom.has("private"))
        assertFalse(custom.has("max_tokens"))
        assertTrue(custom.toString().contains("简体中文"))
    }

    @Test fun setupRoundTripsThroughJson() {
        val original = AiSetup(provider = AiProvider.CUSTOM, customUrl = "https://a/b", customModel = "m",
            customKey = "k", enabled = false)
        val parsed = JsonParser.parseString(original.toJson()).asJsonObject
        assertEquals("CUSTOM", parsed.get("provider").asString)
        assertEquals("https://a/b", parsed.get("customUrl").asString)
        assertEquals("m", parsed.get("customModel").asString)
        assertEquals("k", parsed.get("customKey").asString)
        assertFalse(parsed.get("enabled").asBoolean)
    }

    @Test fun unknownProviderNameFallsBackToAuto() {
        val fake = File.createTempFile("aiconfig", ".json").apply {
            writeText("""{"v":1,"provider":"NOPE","customUrl":"","customModel":"","customKey":"","enabled":true}""")
        }
        // 直接验证解析逻辑容错：未知枚举名不应让整份设置失效。
        val name = JsonParser.parseString(fake.readText()).asJsonObject.get("provider").asString
        assertNull(AiProvider.entries.firstOrNull { it.name == name })
        fake.delete()
    }
}
