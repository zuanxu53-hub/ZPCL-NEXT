/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 第三方登录用的最小 Yggdrasil（authlib-injector）客户端。
 *
 * 端点与字段对照 authlib-injector 规范：
 *   POST {base}/authserver/authenticate   { username, password, clientToken, agent, requestUser }
 *   POST {base}/authserver/refresh        { accessToken, clientToken, selectedProfile? }
 *   POST {base}/authserver/validate       { accessToken, clientToken }
 *
 * 只有 HTTP 200 才算成功；403 表示凭据被服务端拒绝（与本项目其他鉴权路径一致）。
 * 令牌只在内存与加密存储之间流转，不写日志。
 */
package dev.zpcl.nextlab

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID

/** 一次 Yggdrasil 认证/刷新的结果。 */
internal class YggdrasilSession(
    val accessToken: String,
    /** 服务端返回的 clientToken；没返回就沿用请求里的。 */
    val clientToken: String,
    /** 角色名。 */
    val name: String,
    /** 32 位无连字符 UUID。 */
    val uuid: String,
)

/** 认证服务器给出的可读错误。 */
internal class YggdrasilException(message: String, /** 服务端明确拒绝了凭据（403）。 */
    val rejected: Boolean = false) : IOException(message)

/** 账号在服务器上的一个角色。 */
internal data class YggdrasilProfile(val name: String, /** 32 位无连字符 UUID。 */ val uuid: String)

/**
 * 账号有多个角色，需要用户先选一个。
 *
 * 带上这次认证拿到的令牌，选定后可以直接绑定角色，不必再输一次密码。
 */
internal class MultipleProfilesException(
    val profiles: List<YggdrasilProfile>,
    val baseUrl: String,
    val accessToken: String,
    val clientToken: String,
) : IOException("这个账号有 ${profiles.size} 个角色，请先选择要登录的角色。")

internal object YggdrasilAuth {
    /**
     * clientToken 的固定种子。
     *
     * **不要跟着显示名改**：服务端把它当作「哪个客户端持有的令牌」，
     * 改了等于换客户端，已保存的外置账号会全部失效、要求重新输密码。
     */
    private const val CLIENT_TOKEN_SEED = "ZPCL Next Lab"

    /**
     * 规范化用户填入的地址：去空格、去尾斜杠，并要求是 http(s)。
     *
     * 只做形状检查，不猜路径：LittleSkin 的基址是 `https://littleskin.cn/api/yggdrasil`，
     * 认证接口在它下面的 `authserver` 目录里；地址填错时服务端会回 404，界面会如实报出来。
     */
    fun normalize(raw: String): String? {
        val text = raw.trim().trimEnd('/')
        if (text.isEmpty()) return null
        if (!text.startsWith("https://") && !text.startsWith("http://")) return null
        if (text.any { it.isWhitespace() }) return null
        return text
    }

    private fun clientToken(): String =
        UUID.nameUUIDFromBytes(CLIENT_TOKEN_SEED.toByteArray(Charsets.UTF_8)).toString().replace("-", "")

    /**
     * 邮箱 + 密码登录。
     *
     * 多角色账号：服务端返回 `availableProfiles` 而不带 `selectedProfile`，
     * 这时抛 [MultipleProfilesException] 带上全部角色，由界面让用户选；
     * 选定后再调 [loginWithProfile] 绑定该角色。
     */
    fun login(baseUrl: String, username: String, password: String): YggdrasilSession {
        val base = normalize(baseUrl) ?: throw YggdrasilException("认证服务器地址无效，请在「版本设置 → 服务器」里填写完整地址。")
        if (username.isBlank()) throw YggdrasilException("请填写邮箱或用户名。")
        if (password.isEmpty()) throw YggdrasilException("请填写密码。")
        val token = clientToken()

        val body = JsonObject().apply {
            addProperty("username", username.trim())
            addProperty("password", password)
            addProperty("clientToken", token)
            addProperty("requestUser", true)
            add("agent", JsonObject().apply {
                addProperty("name", "Minecraft")
                addProperty("version", 1)
            })
        }
        val json = request("$base/authserver/authenticate", body, base)

        val access = json.str("accessToken")
            ?: throw YggdrasilException("服务器没有返回访问令牌，请确认这是 Yggdrasil 认证服务器。")
        val client = json.str("clientToken") ?: token
        // 服务端已经指定了角色：直接用它。
        json.obj("selectedProfile")?.let { selected ->
            return YggdrasilSession(access, client,
                selected.str("name") ?: throw YggdrasilException("服务器返回的角色缺少名称。"),
                selected.str("id")?.replace("-", "")?.takeIf { it.length == 32 }
                    ?: throw YggdrasilException("服务器返回的角色 UUID 无效。"))
        }
        // 没有 selectedProfile：可能多角色，也可能没有角色。
        val profiles = json.arr("availableProfiles")?.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val name = o.str("name") ?: return@mapNotNull null
            val id = o.str("id")?.replace("-", "")?.takeIf { it.length == 32 } ?: return@mapNotNull null
            YggdrasilProfile(name, id)
        }.orEmpty()
        when {
            profiles.isEmpty() -> throw YggdrasilException(
                "该账号在这个服务器上没有可用的角色。请先在服务器网站创建角色后再登录。")
            // 只有一个角色：不需要问，直接绑定。
            profiles.size == 1 -> return bindProfile(base, access, client, profiles.single())
            // 多个角色：让用户选。
            else -> throw MultipleProfilesException(profiles, base, access, client)
        }
    }

    /** 绑定指定角色，返回可用会话。 */
    fun loginWithProfile(choice: MultipleProfilesException, profile: YggdrasilProfile): YggdrasilSession =
        bindProfile(choice.baseUrl, choice.accessToken, choice.clientToken, profile)

    private fun bindProfile(base: String, access: String, client: String, profile: YggdrasilProfile): YggdrasilSession {
        // 明确绑定这个角色，避免服务端下次随机选。
        val bound = runCatching { refresh(base, access, client, profile.name to profile.uuid) }.getOrNull()
        return bound ?: YggdrasilSession(access, client, profile.name, profile.uuid)
    }

    /** 用已保存的令牌换新令牌；[bind] 非空时同时绑定该角色。 */
    fun refresh(baseUrl: String, accessToken: String, clientToken: String, bind: Pair<String, String>? = null): YggdrasilSession {
        val base = normalize(baseUrl) ?: throw YggdrasilException("认证服务器地址无效。")
        val body = JsonObject().apply {
            addProperty("accessToken", accessToken)
            addProperty("clientToken", clientToken)
            if (bind != null) {
                add("selectedProfile", JsonObject().apply {
                    addProperty("name", bind.first)
                    addProperty("id", bind.second)
                })
            }
        }
        val json = request("$base/authserver/refresh", body, base)
        val access = json.str("accessToken") ?: throw YggdrasilException("服务器没有返回新的访问令牌。")
        val client = json.str("clientToken") ?: clientToken
        val selected = json.obj("selectedProfile")
        return YggdrasilSession(
            access,
            client,
            selected?.str("name") ?: bind?.first ?: "",
            selected?.str("id")?.replace("-", "") ?: bind?.second ?: "",
        )
    }

    /**
     * 校验令牌是否仍被服务端接受。
     * @return false 仅表示服务端明确拒绝（403）；网络问题会抛异常而不是返回 false。
     */
    fun validate(baseUrl: String, accessToken: String, clientToken: String): Boolean {
        val base = normalize(baseUrl) ?: throw YggdrasilException("认证服务器地址无效。")
        val body = JsonObject().apply {
            addProperty("accessToken", accessToken)
            addProperty("clientToken", clientToken)
        }
        return try {
            request("$base/authserver/validate", body, base)
            true
        } catch (e: YggdrasilException) {
            // 只有「服务端明确拒绝凭据」才算令牌失效；其它错误（网络、404）应当照实抛出。
            if (e.rejected) false else throw e
        }
    }

    private fun request(url: String, body: JsonObject, base: String): JsonObject = try {
        MicrosoftHttp.postJsonRaw(url, body)
    } catch (e: MicrosoftHttpException) {
        throw when {
            e.code == 403 -> YggdrasilException(
                "账号或密码不正确，也可能是令牌已失效。", rejected = true)
            e.code == 404 -> YggdrasilException("这个地址不是 Yggdrasil 认证服务器（缺少 authserver 接口）。")
            e.code == 429 -> YggdrasilException("请求过于频繁，请稍后再试。")
            e.code in 500..599 -> YggdrasilException("认证服务器出错（HTTP ${e.code}），请稍后再试。")
            else -> YggdrasilException("认证失败（HTTP ${e.code}）${e.description?.let { "：$it" }.orEmpty()}")
        }
    } catch (e: UnknownHostException) {
        throw YggdrasilException("找不到认证服务器，请检查地址和网络。")
    } catch (e: ConnectException) {
        throw YggdrasilException("无法连接认证服务器，请检查网络。")
    } catch (e: SocketTimeoutException) {
        throw YggdrasilException("认证服务器响应超时，请稍后再试。")
    } catch (e: javax.net.ssl.SSLException) {
        throw YggdrasilException("认证服务器的证书有问题，请确认地址正确。")
    }

    /** 把任意异常翻成中文，供界面直接显示。 */
    fun explain(e: Throwable): String = when (e) {
        is YggdrasilException -> e.message ?: "认证失败，请稍后重试。"
        is UnknownHostException -> "找不到认证服务器，请检查地址和网络。"
        is ConnectException -> "无法连接认证服务器，请检查网络。"
        is SocketTimeoutException -> "认证服务器响应超时，请稍后再试。"
        is javax.net.ssl.SSLException -> "认证服务器的证书有问题，请确认地址正确。"
        else -> "登录失败，请稍后重试。"
    }

    private fun JsonObject.str(key: String): String? =        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotEmpty() && it != "null" }

    private fun JsonObject.obj(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.arr(key: String): JsonArray? =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonArray.firstObject(): JsonObject? =
        firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
}
