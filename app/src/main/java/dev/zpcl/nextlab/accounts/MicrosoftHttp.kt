/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 微软正版登录用的最小 HTTP 客户端。
 *
 * 用 OkHttp（项目里本来就有），原因是必须能接管 DNS：
 * `HttpURLConnection` 只能用系统 DNS，一旦系统 DNS 解析不了 login.microsoftonline.com，
 * 登录就只能在第一步失败，用户完全无从下手。这里挂上 [MicrosoftDns]，
 * 系统 DNS 挂掉时自动用 DoH 兜底。
 *
 * 本层只管：表单提交、JSON 提交、带 Bearer 的 GET，
 * 以及把 4xx/5xx 的响应体原样带回 —— 微软的错误码就藏在里面（XErr、error）。
 * JSON 用 Gson：`org.json` 在 Android 有、在 JVM 单测里没有。
 */
package dev.zpcl.nextlab

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 服务器返回了非 2xx；[code] 是 HTTP 状态码，[body] 是原始响应体。 */
internal class MicrosoftHttpException(val code: Int, val body: String) : IOException("HTTP $code") {
    val json: JsonObject? by lazy {
        runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
    }

    /** 取字符串字段；缺字段、`null` 字面量与空串都当作「没有」。 */
    private fun text(key: String): String? =
        json?.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotEmpty() && it != "null" }

    /** 微软 oauth 接口的 `error` 字段，例如 `authorization_pending` / `invalid_grant`。 */
    val error: String? get() = text("error")

    /** XSTS 的 `XErr` 字符串错误码。 */
    val xerr: String? get() = text("XErr")

    val description: String?
        get() = text("error_description") ?: text("Message") ?: body.take(200).takeIf { it.isNotBlank() }
}

internal object MicrosoftHttp {
    private const val CONNECT_TIMEOUT = 15
    private const val READ_TIMEOUT = 25

    /** 微软对没有 UA 的客户端偶发直接拒绝；给一个能识别的标识（不含任何用户信息）。 */
    private const val USER_AGENT = "ZPCL-Next-Lab/0.19"

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /**
     * 登录专用客户端。**不要**复用资源下载那个带 DoH 的客户端：
     * 那个还带 HTTP/1.1 限制与短超时，登录的令牌轮询需要更长的读超时。
     */
    private val client by lazy {
        OkHttpClient.Builder()
            .dns(MicrosoftDns.asOkHttpDns())
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(CONNECT_TIMEOUT.toLong(), TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT.toLong(), TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** `application/x-www-form-urlencoded` 提交。 */
    fun postForm(url: String, form: List<Pair<String, String>>): JsonObject {
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        return execute(Request.Builder().url(url).post(body).build())
    }

    /** `application/json` 提交（XBL / XSTS / Minecraft 用）。 */
    fun postJson(url: String, json: JsonObject): JsonObject {
        val body = json.toString().toRequestBody(jsonMediaType)
        return execute(Request.Builder().url(url).post(body).build())
    }

    /** 带 Bearer 的 GET。 */
    fun getJson(url: String, bearer: String): JsonObject =
        execute(Request.Builder().url(url).header("Authorization", "Bearer $bearer").build())

    /**
     * 通用 JSON POST，供第三方（Yggdrasil）认证使用。
     *
     * 不复用表单/`Bearer` 那些方法：Yggdrasil 既不带 Authorization，也不吃表单编码，
     * 而且它的错误体是 `{error, errorMessage}`，需要原样带回给调用方判断。
     */
    fun postJsonRaw(url: String, json: JsonObject): JsonObject {
        val body = json.toString().toRequestBody(jsonMediaType)
        return execute(Request.Builder().url(url).post(body).build())
    }

    fun uploadSkin(token: String, png: ByteArray, slim: Boolean) {
        val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("variant", if (slim) "slim" else "classic")
            .addFormDataPart("file", "skin.png", png.toRequestBody("image/png".toMediaType()))
            .build()
        execute(Request.Builder().url("${MicrosoftAuth.MINECRAFT_SERVICES_URL}/minecraft/profile/skins")
            .header("Authorization", "Bearer $token").post(body).build())
    }

    /** 仅从 Mojang 官方贴图站下载，无需也不发送账号令牌。 */
    fun skinBytes(url: String): ByteArray {
        val supplied = url.toHttpUrl()
        require(supplied.host == "textures.minecraft.net") { "皮肤地址不是官方贴图站。" }
        val parsed = supplied.newBuilder().scheme("https").build()
        client.newCall(Request.Builder().url(parsed).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("皮肤下载失败（HTTP ${response.code}）")
            val input = response.body?.byteStream() ?: throw IOException("皮肤内容为空。")
            val bytes = input.use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= 2 * 1024 * 1024) { "皮肤文件过大。" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            require(bytes.size <= 2 * 1024 * 1024) { "皮肤文件过大。" }
            return bytes
        }
    }

    fun setCape(token: String, capeId: String?) {
        val request = Request.Builder().url("${MicrosoftAuth.MINECRAFT_SERVICES_URL}/minecraft/profile/capes/active")
            .header("Authorization", "Bearer $token")
        if (capeId == null) request.delete()
        else request.put(JsonObject().apply { addProperty("capeId", capeId) }.toString().toRequestBody(jsonMediaType))
        val result = execute(request.build())
        if (result.has("errorMessage") || result.has("error")) throw IOException("Minecraft 服务未能更换披风。")
    }

    private fun execute(request: Request): JsonObject {
        val built = request.newBuilder().header("User-Agent", USER_AGENT).build()
        client.newCall(built).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw MicrosoftHttpException(response.code, text)
            return if (text.isBlank()) JsonObject() else JsonParser.parseString(text).asJsonObject
        }
    }
}
