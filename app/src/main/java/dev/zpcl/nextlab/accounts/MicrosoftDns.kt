/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 微软登录用的容灾 DNS。
 *
 * 系统 DNS 失败时（运营商 DNS 故障、私人 DNS 不可达、域名被污染等），
 * 回退到公共 DNS-over-HTTPS 再解析一次。登录链路一旦在「解析域名」这一步就断掉，
 * 用户看到的只会是「登录失败」，完全无从下手，所以这里必须能自己救回来。
 *
 * 所有 DoH 提供商都用 IP 字面量访问（其证书含对应 IP 的 SAN），
 * 因此回退链本身不依赖系统 DNS —— 否则就成了解析失败再去解析的死循环。
 */
package dev.zpcl.nextlab

import com.google.gson.JsonParser
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal object MicrosoftDns {
    /** DoH 结果缓存时长：同一个域名的启动器不会反复去问。 */
    private const val CACHE_TTL_MILLIS = 10 * 60 * 1000L

    /** 交给 OkHttp 的解析器：它要的是 `Dns` 接口。 */
    fun asOkHttpDns(): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = resolve(hostname)
    }

    /**
     * 公共 DoH 端点（dns-json 格式），按优先级尝试。
     * 只放 IP 字面量：域名在这里必须先能解析，而解析正是我们要补救的事情。
     */
    private val providers = listOf(
        "https://1.1.1.1/dns-query?name=%s&type=%s" to "application/dns-json",   // Cloudflare
        "https://8.8.8.8/resolve?name=%s&type=%s" to "application/dns-json",      // Google
        "https://223.5.5.5/resolve?name=%s&type=%s" to "application/dns-json",    // AliDNS
    )

    private val cache = ConcurrentHashMap<String, Pair<List<InetAddress>, Long>>()

    /** 只用来问 DoH 的引导客户端，不设 dns(...) —— 请求的目标是 IP 字面量，无需解析。 */
    private val dohClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * 先问系统 DNS；失败再走 DoH。
     * 两边都失败时抛 [UnknownHostException]，调用方会把它翻成「网络不可用」。
     */
    fun resolve(hostname: String): List<InetAddress> {
        // IP 字面量直接返回，别绕一圈（DoH 不该被用来解析 1.1.1.1 本身）。
        if (looksLikeIpLiteral(hostname)) return listOf(InetAddress.getByName(hostname))

        try {
            val system = InetAddress.getAllByName(hostname).toList()
            if (system.isNotEmpty()) return system
        } catch (_: Exception) {
            // 系统 DNS 不可用：继续走下面的 DoH 兜底。
        }

        cache[hostname]?.let { (addresses, at) ->
            if (System.currentTimeMillis() - at < CACHE_TTL_MILLIS) return addresses
            cache.remove(hostname)
        }

        var last: Exception? = null
        // 先 A 再 AAAA：IPv4 通常更快接上，拿不到再试 IPv6。
        for (type in listOf("A", "AAAA")) {
            for ((template, accept) in providers) {
                try {
                    val addresses = query(template.format(encode(hostname), type), accept)
                    if (addresses.isNotEmpty()) {
                        cache[hostname] = addresses to System.currentTimeMillis()
                        return addresses
                    }
                } catch (e: Exception) {
                    last = e
                }
            }
        }
        throw UnknownHostException("无法解析 $hostname（系统 DNS 与 DoH 均失败）").apply {
            last?.let { initCause(it) }
        }
    }

    private fun looksLikeIpLiteral(host: String): Boolean =
        host.isNotEmpty() && (host.all { it.isDigit() || it == '.' } || ':' in host)

    private fun encode(hostname: String): String = URLEncoder.encode(hostname, "UTF-8")

    /** 问一次 DoH，返回其中的 A / AAAA 记录。 */
    private fun query(url: String, accept: String): List<InetAddress> {
        val request = Request.Builder()
            .url(url)
            .header("Accept", accept)
            .build()
        dohClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("DoH HTTP ${response.code}")
            val body = response.body?.string().orEmpty()
            val root = JsonParser.parseString(body).asJsonObject
            // Status 0 = NOERROR；非 0 是 NXDOMAIN / SERVFAIL 之类。
            if (root.get("Status")?.asInt != 0) throw IOException("DoH Status=${root.get("Status")}")
            val answers = root.get("Answer")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
            return answers.mapNotNull { element ->
                val row = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                when (row.get("type")?.asInt) {
                    1, 28 -> row.get("data")?.asString?.let { ip ->
                        // 用 getByName 只是为了把字符串转成 InetAddress：IP 字面量不会再触发解析。
                        runCatching { InetAddress.getByName(ip) }.getOrNull()
                    }
                    else -> null
                }
            }.distinctBy { it.hostAddress }
        }
    }
}
