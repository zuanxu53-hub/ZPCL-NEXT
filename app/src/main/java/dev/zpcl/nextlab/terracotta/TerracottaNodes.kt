/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 陶瓦 EasyTier 节点列表与联机设置。
 * 节点逻辑移植自 ZPCL Launcher 的 terracotta/TerracottaNodeList.kt（其上游参考 HMCL 的 TerracottaNodeList.java），
 * ktor 换成 HttpURLConnection + gson。
 */
package dev.zpcl.nextlab.terracotta

import android.content.Context
import android.util.Log
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.TimeZone

private const val TAG = "TerracottaNodes"
private const val NODE_LIST_URL = "https://terracotta.glavo.site/nodes"
private val ALLOWED_SCHEMES = setOf("tcp", "udp", "ws", "wss", "http", "https", "wg")
private val MAINLAND_ZONES = setOf("Asia/Shanghai", "Asia/Chongqing", "Asia/Chungking", "Asia/Urumqi", "Asia/Harbin", "PRC")

/** 「设置 → 联机」里的开关与自定义节点，存在 SharedPreferences。 */
object TerracottaSettings {
    private const val PREFS = "terracotta"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_CUSTOM_ENABLED = "custom_node_enabled"
    private const val KEY_CUSTOM_NODE = "custom_node"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(ctx: Context) = prefs(ctx).getBoolean(KEY_ENABLED, false)
    fun setEnabled(ctx: Context, value: Boolean) = prefs(ctx).edit().putBoolean(KEY_ENABLED, value).apply()

    fun customEnabled(ctx: Context) = prefs(ctx).getBoolean(KEY_CUSTOM_ENABLED, false)
    fun customNode(ctx: Context) = prefs(ctx).getString(KEY_CUSTOM_NODE, "").orEmpty()
    fun setCustom(ctx: Context, enabled: Boolean, node: String) {
        prefs(ctx).edit().putBoolean(KEY_CUSTOM_ENABLED, enabled).putString(KEY_CUSTOM_NODE, node.trim()).apply()
        TerracottaNodes.invalidate()
    }
}

object TerracottaNodes {
    @Volatile private var cache: List<URI>? = null
    private val mutex = Mutex()

    fun invalidate() { cache = null }

    /** 只接受 EasyTier 认得的绝对地址；`U/XXXX-...` 这类相对 URI 会让 EasyTier 的 TOML 解析崩溃。 */
    fun sanitize(raw: String): URI? {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (!uri.isAbsolute || scheme !in ALLOWED_SCHEMES || uri.host.isNullOrBlank()) return null
        return uri
    }

    suspend fun fetch(ctx: Context): List<String> {
        cache?.let { return it.map(URI::toString) }
        return mutex.withLock {
            cache?.let { return@withLock it.map(URI::toString) }
            if (TerracottaSettings.customEnabled(ctx)) {
                val raw = TerracottaSettings.customNode(ctx)
                if (raw.isNotBlank()) {
                    val custom = sanitize(raw)
                    if (custom != null) {
                        cache = listOf(custom)
                        return@withLock listOf(custom.toString())
                    }
                    Log.w(TAG, "Ignoring invalid custom Terracotta node: $raw")
                }
            }
            val remote = withContext(Dispatchers.IO) { fetchRemote() }
            // 拉取失败不缓存空表，下次再试
            if (remote.isNotEmpty()) cache = remote
            remote.map(URI::toString)
        }
    }

    private fun fetchRemote(): List<URI> = runCatching {
        val conn = (URL(NODE_LIST_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000; readTimeout = 8_000
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) return emptyList()
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val mainland = TimeZone.getDefault().id in MAINLAND_ZONES
            JsonParser.parseString(text).asJsonArray.mapNotNull { el ->
                runCatching {
                    val obj = el.asJsonObject
                    val url = obj.get("url")?.takeIf { !it.isJsonNull }?.asString ?: return@runCatching null
                    val region = obj.get("region")?.takeIf { !it.isJsonNull }?.asString
                    // 标了地区的节点只在中国大陆使用
                    if (!region.isNullOrBlank() && !(mainland && region.equals("CN", true))) return@runCatching null
                    sanitize(url)
                }.getOrNull()
            }
        } finally {
            conn.disconnect()
        }
    }.onFailure { Log.w(TAG, "Failed to fetch terracotta node list", it) }.getOrDefault(emptyList())
}
