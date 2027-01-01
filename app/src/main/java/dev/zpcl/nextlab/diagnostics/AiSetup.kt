/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「设置 → 其他 → AI 分析」的数据：选哪条通道、用哪个模型、OpenAI 兼容端点的地址与密钥。
 *
 * 与 [SystemSetup] 一样存成 JSON 文件：密钥不进 SharedPreferences 的明文备份，
 * 也让「恢复默认」只需删一个文件。密钥只在本机保存，不写日志、不进崩溃报告。
 */
package dev.zpcl.nextlab

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.JsonParser
import java.io.File

/** 内置的免费通道；[CUSTOM] 让用户填任意 OpenAI 兼容端点。 */
internal enum class AiProvider(val label: String) {
    AUTO("自动选择（推荐）"),
    JARVISCLAW("JarvisClaw（免密钥）"),
    OVHCLOUD("OVHcloud（免密钥）"),
    POLLINATIONS("Pollinations（免密钥）"),
    KILO("Kilo 免费模型（免密钥，较慢）"),
    CUSTOM("自定义 OpenAI 兼容端点"),
}

internal data class AiSetup(
    val provider: AiProvider = AiProvider.AUTO,
    /** 自定义端点的完整地址，例如 `https://api.example.com/v1/chat/completions`。 */
    val customUrl: String = "",
    /** 自定义模型名；留空时用端点默认模型。 */
    val customModel: String = "",
    /** 自定义密钥，仅存本机文件。 */
    val customKey: String = "",
    /** 勾选后，AI 分析默认弹窗里的「同意并发送」一步。 */
    val enabled: Boolean = true,
) {
    /** 自定义端点是否填完整（缺地址或模型都不算可用）。 */
    val customReady: Boolean get() = customUrl.isNotBlank()

    /**
     * 当前配置实际会尝试的顺序。
     *
     * [AiProvider.AUTO] 依次尝试三个免费端点；显式选择时只走该通道，
     * 这样用户在自定义端点出错时能立刻看到错误，而不是被悄悄换回内置通道。
     */
    fun plan(): List<AiEndpoint> = when (provider) {
        AiProvider.AUTO -> listOf(jarvis, ovh, pollinations)
        AiProvider.JARVISCLAW -> listOf(jarvis)
        AiProvider.OVHCLOUD -> listOf(ovh)
        AiProvider.POLLINATIONS -> listOf(pollinations)
        AiProvider.KILO -> listOf(AiEndpoint(KiloUrl, "kilo-auto/free", "Kilo", maxTokens = 1600))
        AiProvider.CUSTOM -> if (customReady) listOf(
            AiEndpoint(customUrl.trim(), customModel.trim(), "自定义端点", apiKey = customKey.trim()),
        ) else emptyList()
    }

    fun toJson(): String = com.google.gson.JsonObject().apply {
        addProperty("v", 1)
        addProperty("provider", provider.name)
        addProperty("customUrl", customUrl)
        addProperty("customModel", customModel)
        addProperty("customKey", customKey)
        addProperty("enabled", enabled)
    }.toString()

    companion object {
        const val PollinationsUrl = "https://text.pollinations.ai/openai"
        const val KiloUrl = "https://ai-gateway.kilo.ai/api/v1/chat/completions"

        private val jarvis = AiEndpoint("https://api.jarvisclaw.ai/v1/chat/completions",
            "auto/free", "JarvisClaw", stream = true)
        private val ovh = AiEndpoint("https://oai.endpoints.kepler.ai.cloud.ovh.net/v1/chat/completions",
            "gpt-oss-120b", "OVHcloud", stream = true)
        private val pollinations = AiEndpoint(PollinationsUrl, "openai", "Pollinations", extraPrivate = true, stream = true)

        var current by mutableStateOf(AiSetup())
            private set
        @Volatile private var loaded = false

        fun file(ctx: Context) = File(ctx.filesDir, "ai_setup.json")

        fun ensureLoaded(ctx: Context): AiSetup = if (loaded) current else read(ctx)

        fun read(ctx: Context): AiSetup {
            val d = AiSetup()
            val o = runCatching { JsonParser.parseString(file(ctx).readText()).asJsonObject }.getOrNull()
            val parsed = if (o == null) d else AiSetup(
                provider = runCatching { o.get("provider").asString }.getOrNull()
                    ?.let { name -> AiProvider.entries.firstOrNull { it.name == name } } ?: d.provider,
                customUrl = runCatching { o.get("customUrl").asString }.getOrNull() ?: d.customUrl,
                customModel = runCatching { o.get("customModel").asString }.getOrNull() ?: d.customModel,
                customKey = runCatching { o.get("customKey").asString }.getOrNull() ?: d.customKey,
                enabled = runCatching { o.get("enabled").asBoolean }.getOrNull() ?: d.enabled,
            )
            current = parsed
            loaded = true
            return parsed
        }

        fun write(ctx: Context, s: AiSetup) {
            current = s
            loaded = true
            val f = file(ctx)
            val tmp = File(f.parentFile, f.name + ".tmp")
            runCatching {
                tmp.writeText(s.toJson())
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            }
        }
    }
}

/** 一次请求要打的地址与模型名。 */
internal data class AiEndpoint(
    val url: String,
    val model: String,
    val label: String,
    val apiKey: String = "",
    val stream: Boolean = false,
    val maxTokens: Int = 0,
    /** Pollinations 私有模式：不在公共列表里展示这次对话。 */
    val extraPrivate: Boolean = false,
)
