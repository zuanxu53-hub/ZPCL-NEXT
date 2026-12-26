/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 离线皮肤用的本机 Yggdrasil 服务：做法与 HMCL 的 YggdrasilServer、ZPCL 的 OfflineYggdrasilServer 相同
 * （本机起一个只监听 127.0.0.1 的服务，游戏经 authlib-injector 向它取皮肤），代码独立编写、不引入 HTTP 框架。
 */
package dev.zpcl.nextlab

import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 实现 authlib-injector 用到的最小 Yggdrasil 接口：
 * `/`（元数据 + 签名公钥）、`/api/profiles/minecraft`、`/sessionserver/session/minecraft/{join,hasJoined,profile/<uuid>}`、
 * `/textures/<sha256>`。角色只有启动器登记过的离线玩家；皮肤属性用本次生成的 RSA 密钥按 SHA1withRSA 签名。
 */
internal class OfflineYggdrasil private constructor(private val server: ServerSocket) : Closeable {
    class Player(val uuid: String, val name: String, val skin: ByteArray, val slim: Boolean) {
        val hash: String = MessageDigest.getInstance("SHA-256").digest(skin).joinToString("") { "%02x".format(it) }
    }

    private val keys: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val players = ConcurrentHashMap<String, Player>()
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "zpcl-yggdrasil").apply { isDaemon = true } }
    @Volatile private var closed = false

    val port: Int get() = server.localPort
    val root: String get() = "http://$HOST:$port"

    fun add(player: Player) { players[player.uuid] = player }

    private fun start() = apply {
        Thread({
            while (!closed) {
                val s = runCatching { server.accept() }.getOrElse { if (!closed) Log.w(TAG, "accept 失败", it); break }
                pool.execute { s.use { runCatching { serve(it) }.onFailure { e -> Log.w(TAG, "请求处理失败", e) } } }
            }
        }, "zpcl-yggdrasil-accept").apply { isDaemon = true }.start()
    }

    override fun close() { closed = true; runCatching { server.close() }; pool.shutdownNow() }

    /** API 根返回的元数据；同时用作 authlibinjector.yggdrasil.prefetched，省掉代理启动时的一次请求。 */
    fun metadata(): String = JSONObject()
        .put("meta", JSONObject()
            .put("serverName", "ZPCL 离线皮肤")
            .put("implementationName", "ZPCL-Next-Lab")
            .put("implementationVersion", "1")
            .put("feature.non_email_login", true))
        .put("skinDomains", JSONArray().put(HOST).put("localhost"))
        .put("signaturePublickey", "-----BEGIN PUBLIC KEY-----\n" +
            Base64.encodeToString(keys.public.encoded, Base64.DEFAULT) + "-----END PUBLIC KEY-----\n")
        .toString()

    // ---------------------------------------------------------------- HTTP

    private class Request(val method: String, val path: String, val query: Map<String, String>, val body: ByteArray)
    private class Response(val code: Int, val type: String = "application/json; charset=utf-8", val body: ByteArray = ByteArray(0))

    private fun serve(socket: Socket) {
        socket.soTimeout = 15_000
        val input = BufferedInputStream(socket.getInputStream())
        val request = read(input) ?: return
        val response = runCatching { route(request) }.getOrElse {
            Log.w(TAG, "${request.method} ${request.path} 失败", it); json(500, JSONObject().put("error", "InternalError").toString())
        }
        val reason = when (response.code) { 200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 404 -> "Not Found"; else -> "Error" }
        val head = buildString {
            append("HTTP/1.1 ${response.code} $reason\r\n")
            if (response.code != 204) append("Content-Type: ${response.type}\r\n")
            append("Content-Length: ${response.body.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        socket.getOutputStream().apply { write(head.toByteArray(Charsets.ISO_8859_1)); write(response.body); flush() }
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else out.toString("ISO-8859-1")
            if (b == '\n'.code) return out.toString("ISO-8859-1").trimEnd('\r')
            if (out.size() > 16 * 1024) return null
            out.write(b)
        }
    }

    private fun read(input: InputStream): Request? {
        val line = readLine(input)?.split(' ') ?: return null
        if (line.size < 2) return null
        var length = 0
        var headers = 0
        while (true) {
            val h = readLine(input) ?: return null
            if (h.isEmpty()) break
            if (++headers > 100) return null
            if (h.startsWith("content-length:", ignoreCase = true)) length = h.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        if (length !in 0..(256 * 1024)) return null
        val body = ByteArray(length)
        var off = 0
        while (off < length) { val n = input.read(body, off, length - off); if (n < 0) break; off += n }
        val target = line[1]
        val query = target.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
        }
        return Request(line[0].uppercase(), target.substringBefore('?'), query, body)
    }

    private fun json(code: Int, text: String) = Response(code, body = text.toByteArray(Charsets.UTF_8))
    private val noContent get() = Response(204)

    private fun route(r: Request): Response {
        val path = r.path.trimEnd('/').ifEmpty { "/" }
        return when {
            path == "/" -> json(200, metadata())
            path == "/status" -> json(200, JSONObject().put("user.count", players.size).put("token.count", 0).put("pendingAuthentication.count", 0).toString())
            path == "/api/profiles/minecraft" && r.method == "POST" -> {
                val names = runCatching { JSONArray(String(r.body, Charsets.UTF_8)) }.getOrNull() ?: JSONArray()
                val wanted = (0 until names.length()).mapNotNull { names.optString(it).takeIf(String::isNotEmpty) }.toSet()
                val out = JSONArray()
                players.values.filter { it.name in wanted }.forEach { out.put(JSONObject().put("id", it.uuid).put("name", it.name)) }
                json(200, out.toString())
            }
            path == "/sessionserver/session/minecraft/join" && r.method == "POST" -> noContent
            path == "/sessionserver/session/minecraft/hasJoined" ->
                players.values.firstOrNull { it.name == r.query["username"] }?.let { json(200, profile(it, signed = true)) } ?: noContent
            path.startsWith("/sessionserver/session/minecraft/profile/") -> {
                val id = path.substringAfterLast('/').replace("-", "").lowercase()
                players[id]?.let { json(200, profile(it, signed = r.query["unsigned"] != "true")) } ?: noContent
            }
            path.startsWith("/textures/") -> {
                val hash = path.substringAfterLast('/')
                players.values.firstOrNull { it.hash == hash }?.let { Response(200, "image/png", it.skin) }
                    ?: json(404, JSONObject().put("error", "NotFound").toString())
            }
            else -> json(404, JSONObject().put("error", "NotFound").put("path", path).toString())
        }
    }

    private fun profile(p: Player, signed: Boolean): String {
        val skin = JSONObject().put("url", "$root/textures/${p.hash}")
        if (p.slim) skin.put("metadata", JSONObject().put("model", "slim"))
        val textures = JSONObject()
            .put("timestamp", System.currentTimeMillis())
            .put("profileId", p.uuid)
            .put("profileName", p.name)
            .put("textures", JSONObject().put("SKIN", skin))
        val value = Base64.encodeToString(textures.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val property = JSONObject().put("name", "textures").put("value", value)
        if (signed) property.put("signature", sign(value))
        return JSONObject().put("id", p.uuid).put("name", p.name).put("properties", JSONArray().put(property)).toString()
    }

    private fun sign(value: String): String = Signature.getInstance("SHA1withRSA").run {
        initSign(keys.private); update(value.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(sign(), Base64.NO_WRAP)
    }

    companion object {
        private const val TAG = "OfflineYggdrasil"
        const val HOST = "127.0.0.1"

        /** 只监听回环地址，端口由系统分配。 */
        fun start(): OfflineYggdrasil = OfflineYggdrasil(ServerSocket(0, 16, InetAddress.getByName(HOST))).start()
    }
}
