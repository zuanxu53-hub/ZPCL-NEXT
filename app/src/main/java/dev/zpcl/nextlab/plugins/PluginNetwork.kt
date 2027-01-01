// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import com.google.gson.JsonObject
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.*
import java.util.concurrent.TimeUnit

/** A literal, disclosed GET target. No script-supplied parameters, headers or redirect hops. */
internal object PluginNetwork {
    fun validate(url: String): String {
        require(url.length <= 240 && url.matches(Regex("https://[a-z0-9.-]+/[a-zA-Z0-9/._~-]*"))) {
            "仅接受固定 HTTPS 地址，不支持查询参数或凭据。"
        }
        val parsed = url.toHttpUrl()
        require(parsed.toString() == url && parsed.host.substringAfterLast('.', "").matches(Regex("[a-z]{2,63}"))) {
            "请使用规范的公网域名。"
        }
        return url
    }

    internal fun publicAddress(ip: InetAddress): Boolean {
        if (ip !is Inet4Address || ip.isSiteLocalAddress || ip.isLoopbackAddress || ip.isLinkLocalAddress) return false
        val (a,b,c) = ip.address.map { it.toInt() and 255 }
        return a in 1..223 && !(a == 100 && b in 64..127) &&
            !(a == 192 && (b == 0 || (b == 88 && c == 99))) &&
            !(a == 198 && (b in 18..19 || (b == 51 && c == 100))) &&
            !(a == 203 && b == 0 && c == 113)
    }

    internal val client by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).proxy(Proxy.NO_PROXY)
            .callTimeout(6, TimeUnit.SECONDS).connectTimeout(3, TimeUnit.SECONDS)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    Dns.SYSTEM.lookup(hostname).filter(::publicAddress).ifEmpty { throw UnknownHostException() }
            }).build()
    }

    fun get(url: String): JsonObject = fetch(client, url)

    internal fun fetch(http: OkHttpClient, url: String) = JsonObject().apply {
        try {
            http.newCall(Request.Builder().url(validate(url)).get().build()).execute().use { response ->
                val body = response.body
                val text = if (!response.isSuccessful || body == null) "" else {
                    val source = body.source()
                    require(!source.request(32769)) { "Response too large" }
                    source.readUtf8()
                }
                addProperty("status", response.code)
                addProperty("text", text)
            }
        } catch (_: Exception) {
            addProperty("status", 0)
            addProperty("text", "")
        }
    }
}
