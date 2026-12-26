// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Sunrise 0.9.3 读取 discovery.session.endpoints.join.uri。
 * 游戏还会直接请求微软个人资料，因此会话文件只含随机占位值，真实令牌仅用于指定站点的 join。
 */
internal class RustJoinService(
    private val profile: String,
    private val session: String,
    private val join: (String) -> Int
) : Closeable {
    private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val discovery = "/" + UUID.randomUUID()
    private val route = "/" + UUID.randomUUID()
    private val base = "http://127.0.0.1:" + listener.localPort
    val url = base + discovery

    init {
        kotlin.concurrent.thread(isDaemon = true, name = "rust-session-join") {
            while (!listener.isClosed) {
                val client = try { listener.accept() } catch (_: java.io.IOException) { break }
                runCatching { client.use { serve(it) } }
            }
        }
    }

    override fun close() = listener.close()

    private fun serve(socket: Socket) {
        socket.soTimeout = 2500
        val input = socket.getInputStream().buffered()
        var remaining = 8192
        fun line(): String = buildString {
            while (remaining-- > 0) {
                val b = input.read()
                if (b == 10) return@buildString
                require(b >= 0)
                if (b != 13) append(b.toChar())
            }
            error("Header too long")
        }
        fun reply(code: Int, body: String = "") {
            val data = body.toByteArray()
            val reason = when (code) { 200 -> "OK"; 204 -> "No Content"; else -> "Error" }
            val header = "HTTP/1.1 $code $reason\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: ${data.size}\r\n\r\n"
            socket.getOutputStream().apply { write(header.toByteArray()); write(data); flush() }
        }
        val request = line().substringBeforeLast(" ")
        var length = -1
        while (true) {
            val header = line()
            if (header.isEmpty()) break
            when (header.substringBefore(':').lowercase()) {
                "content-length" -> length = header.substringAfter(':').trim().toInt()
                "transfer-encoding" -> return reply(400)
            }
        }
        if (request == "GET $discovery") {
            return reply(200, """{"discovery":{"session":{"endpoints":{"join":{"uri":"$base$route"}}}}}""")
        }
        if (request != "POST $route") return reply(404)
        if (length !in 1..4096) return reply(400)
        val body = ByteArray(length)
        java.io.DataInputStream(input).readFully(body)
        val json = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull() ?: return reply(400)
        val hash = json.optString("serverId")
        if (json.optString("selectedProfile") != profile || json.optString("accessToken") != session ||
            !hash.matches(Regex("-?[0-9a-f]{1,40}"))) return reply(403)
        reply(runCatching { join(hash) }.getOrDefault(503))
    }

    companion object {
        private val client by lazy {
            OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
                .callTimeout(11, TimeUnit.SECONDS).build()
        }

        fun start(context: Context, id: String, data: JSONObject): RustJoinService {
            val profile = data.getString("uuid")
            return RustJoinService(profile, data.getString("access_token")) { hash ->
                val store = ThirdPartyAccountStore(context)
                val options = VersionSettings.read(context, RustGame.VERSION)
                val server = YggdrasilAuth.normalize(options.authServer)
                val selected = store.load().firstOrNull {
                    it.id == id && it.server == server && it.uuid.equals(profile, true)
                }
                if (!options.login.thirdParty || selected == null || !selected.server.startsWith("https://")) 403
                else submit(selected, hash)
            }
        }

        internal fun submit(account: ThirdPartyAccount, hash: String): Int {
            val payload = JSONObject().put("accessToken", account.accessToken)
                .put("selectedProfile", account.uuid.lowercase()).put("serverId", hash)
            val request = Request.Builder().url(account.server.trimEnd('/') + "/sessionserver/session/minecraft/join")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
            return client.newCall(request).execute().use {
                when (it.code) {
                    200, 204 -> 204
                    in 400..499 -> it.code
                    else -> 503
                }
            }
        }
    }
}
