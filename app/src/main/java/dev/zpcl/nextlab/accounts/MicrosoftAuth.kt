/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 微软账号认证链路：设备码 → 令牌 → Xbox Live → XSTS → Minecraft → 所有权校验 → 玩家资料。
 *
 * 协议与错误码处理对照 ZPCL（GPL-3.0，上游 Zalith Launcher 2）的实现独立重写，
 * 没有复制它的类；每条错误码对应的账号状态都写在注释里，便于以后核对。
 *
 * 两条硬规则：
 *  1. 此处不落盘、不记录令牌；账号凭据由加密存储负责。
 *  2. 界面只显示固定中文原因；日志不记录服务端正文或异常消息。
 */
package dev.zpcl.nextlab

import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.util.UUID
import java.util.concurrent.CancellationException

private const val TAG = "MicrosoftAuth"

/** 仅记录固定诊断信息、HTTP 状态码或异常类型，不记录敏感响应。 */
private fun logFailure(stage: String, detail: String?) {
    if (detail.isNullOrBlank()) Log.w(TAG, "登录失败：$stage")
    else Log.w(TAG, "登录失败：$stage（$detail）")
}

/** 设备码：给用户看的那串码 + 让用户去授权的地址。 */
internal class DeviceCode(
    val userCode: String,
    val deviceCode: String,
    /** 用户要在浏览器里打开并输入 [userCode] 的地址。 */
    val verificationUrl: String,
    val expiresIn: Int,
    val interval: Int,
)

/** 一次登录/刷新拿到的微软令牌。 */
internal class MicrosoftToken(val accessToken: String, val refreshToken: String, val expiresIn: Long)

/** 认证进度，给界面显示「正在做什么」。 */
internal enum class MicrosoftLoginStep(val label: String) {
    DEVICE_CODE("正在获取设备代码"),
    WAIT_AUTHORIZE("等待在浏览器中完成授权"),
    GETTING_TOKEN("正在获取访问令牌"),
    XBL("正在验证 Xbox Live 身份"),
    XSTS("正在获取 XSTS 令牌"),
    MINECRAFT("正在登录 Minecraft 服务"),
    OWNERSHIP("正在校验游戏所有权"),
    PROFILE("正在读取玩家资料"),
    SAVING("正在保存账号"),
}

/**
 * 登录失败的原因。每一种都对应一句用户能看懂的话，
 * 不再把「HTTP 400」「Unable to resolve host ...」这样的原始文本丢给用户。
 */
internal class MicrosoftLoginException(val reason: Reason) : RuntimeException(reason.text) {
    internal enum class Reason(val text: String) {
        // ---- 配置
        NO_CLIENT_ID(
            "构建时没有配置微软应用客户端 ID。\n\n" +
                "请把 Azure 应用注册的客户端 ID 写入工程根目录的 .oauth_client_id.txt" +
                "（或设置环境变量 OAUTH_CLIENT_ID）后重新构建。"
        ),

        // ---- 设备码阶段
        DEVICE_CODE_REJECTED("微软拒绝了设备码申请，通常是客户端 ID 无效或应用未启用公共客户端。"),
        TIMEOUT("授权超时。设备代码已过期，请重新登录。"),
        CANCELLED("已取消登录。"),

        // ---- 账号状态（XSTS 的 XErr 码）
        BANNED("该账号已被 Xbox Live 封禁，无法登录。"),
        RESTRICTED("该账号受到 Xbox Live 限制，无法登录。"),
        UNREGISTERED("该账号还没有创建 Xbox 档案。请先在 xbox.com 登录一次并创建档案，再回来重试。"),
        NOT_ACCEPTED_SERVICE("该账号未同意 Xbox Live 服务条款。请先在 xbox.com 登录并同意条款。"),
        BLOCKED_REGION("该账号所在地区被 Xbox Live 封禁，无法登录。"),
        REQUIRES_PROOF_OF_AGE("该账号需要先完成年龄验证。请在 xbox.com 按提示验证后再登录。"),
        REACHED_PLAYTIME_LIMIT("该账号已达到家长设置的游玩时间上限。"),
        UNDERAGE("该账号是未成年账号，需要一个成人账号加入 Microsoft 家庭后才能登录。"),

        // ---- 游戏
        NOT_PURCHASED("该账号没有购买 Minecraft: Java 版，无法正版登录。"),
        NO_PROFILE("该账号还没有 Minecraft 角色名。请先在官方启动器创建角色，再回来登录。"),
        FREQUENT("请求过于频繁，请稍等一会儿再试。"),
        BLOCKED_IP("当前网络 IP 被 Minecraft 服务拒绝，请换个网络（例如切换 Wi-Fi / 流量）再试。"),

        // ---- 凭据
        CREDENTIALS_EXPIRED("登录凭据已失效，请重新登录。"),
        ACCOUNT_MISMATCH("Minecraft 角色与已保存的账号不一致，请重新登录正确的账号。"),
        ACCOUNT_REMOVED("这个正版账号已从启动器里移除，请重新登录。"),
        ACCOUNT_CHANGED("账号在验证期间已更新，请重新启动游戏。"),
        ACCOUNT_READ_FAILED("无法读取已保存的登录信息，请重新登录后再试。"),
        ACCOUNT_SAVE_FAILED("无法保存刷新后的登录信息，已停止启动。请检查存储空间后重试。"),
        INVALID_RESPONSE("登录服务器返回的数据不完整，请稍后重试。"),

        // ---- 网络与未知
        NETWORK("网络不可用或连接失败。请检查网络后重试。"),
        /** 域名解析失败：系统 DNS 与 DoH 都没解析出来（常见于运营商 DNS 故障、私人 DNS 不可达）。 */
        DNS_FAILED("无法解析微软登录服务器的域名。\n\n请检查网络；如果开了「私人 DNS」，先关掉再试。"),
        UNKNOWN("登录失败，请稍后重试。"),
    }
}

/** Gson 的小工具：缺字段、`null` 字面量、空串统一当「没有」。 */
private fun JsonObject.text(key: String): String =
    get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotEmpty() && it != "null" }.orEmpty()

private fun JsonObject.int(key: String, fallback: Int): Int =
    get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asInt }.getOrNull() } ?: fallback

private fun JsonObject.long(key: String, fallback: Long): Long =
    get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asLong }.getOrNull() } ?: fallback

internal object MicrosoftAuth {
    const val MICROSOFT_AUTH_URL = "https://login.microsoftonline.com"
    const val XBL_AUTH_URL = "https://user.auth.xboxlive.com"
    const val XSTS_AUTH_URL = "https://xsts.auth.xboxlive.com"
    const val MINECRAFT_SERVICES_URL = "https://api.minecraftservices.com"

    private const val TENANT = "/consumers"
    private val SCOPES = listOf("XboxLive.signin", "offline_access", "openid", "profile", "email")
    private val profileIdPattern = Regex("[0-9a-fA-F]{32}")

    /** 轮询时的最大连续网络失败次数：偶发失败不该中断登录，持续失败就要提前放弃。 */
    private const val MAX_CONSECUTIVE_POLL_FAILURES = 5

    /**
     * 客户端 ID。**必须 trim**：记事本 / `echo` 保存的密钥文件常带结尾换行。
     * 设备码接口对多一个换行是宽容的（照样发码），但刷新令牌接口不是 ——
     * 会返回 `invalid_grant`，表现成「登录凭据已被服务器拒绝」，而账号其实一切正常。
     */
    private val clientId: String get() = BuildKeys.OAUTH_CLIENT_ID.trim()

    val isConfigured: Boolean get() = clientId.isNotBlank()

    /** 第一步：申请设备码。 */
    fun fetchDeviceCode(): DeviceCode {
        if (!isConfigured) throw MicrosoftLoginException(MicrosoftLoginException.Reason.NO_CLIENT_ID)
        val json = try {
            MicrosoftHttp.postForm(
                "$MICROSOFT_AUTH_URL$TENANT/oauth2/v2.0/devicecode",
                listOf("client_id" to clientId, "scope" to SCOPES.joinToString(" ")),
            )
        } catch (e: MicrosoftHttpException) {
            logFailure("设备码", "HTTP ${e.code}")
            val reason = classify(e)
            throw MicrosoftLoginException(
                if (reason == MicrosoftLoginException.Reason.UNKNOWN) MicrosoftLoginException.Reason.DEVICE_CODE_REJECTED
                else reason,
            )
        } catch (e: Exception) {
            logFailure("设备码", e.javaClass.simpleName)
            throw MicrosoftLoginException(classify(e))
        }
        val code = DeviceCode(
            userCode = json.text("user_code"),
            deviceCode = json.text("device_code"),
            // 微软给的是 verification_uri；个别应用注册只给 complete 版本，退回通用地址。
            verificationUrl = json.text("verification_uri").ifEmpty { "https://www.microsoft.com/link" },
            expiresIn = json.int("expires_in", 900),
            interval = json.int("interval", 5).coerceAtLeast(1),
        )
        if (code.userCode.isEmpty() || code.deviceCode.isEmpty()) {
            logFailure("设备码", "响应缺少 user_code / device_code")
            throw MicrosoftLoginException(MicrosoftLoginException.Reason.DEVICE_CODE_REJECTED)
        }
        return code
    }

    /**
     * 第二步：轮询令牌。
     *
     * [checkCancelled] 每次轮询前调用一次，返回 true 表示用户已经不要这次登录了。
     * 连续失败达到上限、或剩余时间不够再轮一次，就提前结束。
     */
    fun pollToken(
        code: DeviceCode,
        checkCancelled: () -> Boolean,
    ): MicrosoftToken {
        var pollingInterval = code.interval * 1000L
        val expireAt = System.currentTimeMillis() + code.expiresIn * 1000L
        var consecutiveFailures = 0
        var cancelled = 0

        while (System.currentTimeMillis() < expireAt) {
            if (checkCancelled()) {
                // 用户可能只是切出去了；连续两次才算真的放弃，避免一次误判就中断。
                if (++cancelled > 1) throw MicrosoftLoginException(MicrosoftLoginException.Reason.CANCELLED)
            } else cancelled = 0

            try {
                val json = MicrosoftHttp.postForm(
                    "$MICROSOFT_AUTH_URL$TENANT/oauth2/v2.0/token",
                    listOf(
                        "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                        "device_code" to code.deviceCode,
                        "client_id" to clientId,
                        "tenant" to TENANT,
                    ),
                )
                consecutiveFailures = 0
                if (json.text("token_type") == "Bearer") {
                    return MicrosoftToken(
                        accessToken = json.text("access_token"),
                        refreshToken = json.text("refresh_token"),
                        expiresIn = json.long("expires_in", 3600),
                    )
                }
            } catch (e: MicrosoftHttpException) {
                when (e.error) {
                    // 用户还没在浏览器里完成授权：正常，继续等。
                    "authorization_pending" -> consecutiveFailures = 0
                    // 轮得太快：微软要求放慢，间隔 +1 秒后继续。
                    "slow_down" -> { consecutiveFailures = 0; pollingInterval += 1000L }
                    else -> { logFailure("轮询令牌", "HTTP ${e.code}"); throw mapTokenError(e) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Exception) {
                // 网络抖动、DNS 失败、5xx、超时都不该中断整个登录：设备码没过期就继续轮。
                consecutiveFailures++
                if (consecutiveFailures >= MAX_CONSECUTIVE_POLL_FAILURES ||
                    System.currentTimeMillis() + pollingInterval >= expireAt
                ) {
                    logFailure("轮询令牌", "连续失败 $consecutiveFailures 次：${e.javaClass.simpleName}")
                    throw MicrosoftLoginException(classify(e))
                }
            }

            Thread.sleep(pollingInterval)
        }
        logFailure("轮询令牌", "设备码过期")
        throw MicrosoftLoginException(MicrosoftLoginException.Reason.TIMEOUT)
    }

    private fun mapTokenError(e: MicrosoftHttpException): MicrosoftLoginException = when (e.error) {
        "expired_token" -> MicrosoftLoginException(MicrosoftLoginException.Reason.TIMEOUT)
        "authorization_declined" -> MicrosoftLoginException(MicrosoftLoginException.Reason.CANCELLED)
        "invalid_grant" -> MicrosoftLoginException(MicrosoftLoginException.Reason.CREDENTIALS_EXPIRED)
        else -> MicrosoftLoginException(MicrosoftLoginException.Reason.UNKNOWN)
    }

    /**
     * 第三步：把微软访问令牌换成 Minecraft 会话。
     *
     * 顺序固定：先 XBL 拿 userhash，再 XSTS 拿授权令牌（账号类问题全在这一步暴露），
     * 然后登录 Minecraft 服务、校验所有权、读玩家资料。
     */
    fun authenticate(
        microsoftAccessToken: String,
        refreshToken: String,
        report: (MicrosoftLoginStep) -> Unit,
    ): MicrosoftAccount {
        report(MicrosoftLoginStep.XBL)
        val (xblToken, uhs) = authenticateXbl(microsoftAccessToken)

        report(MicrosoftLoginStep.XSTS)
        val xstsToken = authenticateXsts(xblToken)

        report(MicrosoftLoginStep.MINECRAFT)
        val issuedAt = System.currentTimeMillis()
        val (minecraftToken, lifetimeSeconds) = authenticateMinecraft(xstsToken, uhs)
        val expiresAt = issuedAt + lifetimeSeconds * 1000L

        report(MicrosoftLoginStep.OWNERSHIP)
        verifyOwnership(minecraftToken)

        report(MicrosoftLoginStep.PROFILE)
        val profile = fetchProfile(minecraftToken)

        return MicrosoftAccount(
            id = UUID.randomUUID().toString(),
            name = profile.name,
            uuid = profile.id,
            accessToken = minecraftToken,
            refreshToken = refreshToken,
            expiresAt = expiresAt,
            xuid = uhs,
            skinModel = profile.skinModel,
        )
    }

    /** 微软令牌只用于换取 Xbox Live 令牌，不能直接用来启动游戏。 */
    fun refresh(refreshToken: String): MicrosoftToken {
        if (!isConfigured) throw MicrosoftLoginException(MicrosoftLoginException.Reason.NO_CLIENT_ID)
        if (refreshToken.isBlank()) throw MicrosoftLoginException(MicrosoftLoginException.Reason.CREDENTIALS_EXPIRED)
        val json = try {
            MicrosoftHttp.postForm(
                "$MICROSOFT_AUTH_URL$TENANT/oauth2/v2.0/token",
                listOf(
                    "client_id" to clientId,
                    "refresh_token" to refreshToken,
                    "grant_type" to "refresh_token",
                    "scope" to SCOPES.joinToString(" "),
                ),
            )
        } catch (e: MicrosoftHttpException) {
            logFailure("刷新令牌", "HTTP ${e.code}")
            if (e.error in setOf("invalid_grant", "interaction_required", "expired_token")) {
                throw MicrosoftLoginException(MicrosoftLoginException.Reason.CREDENTIALS_EXPIRED)
            }
            throw MicrosoftLoginException(classify(e))
        } catch (e: Exception) {
            logFailure("刷新令牌", e.javaClass.simpleName)
            throw MicrosoftLoginException(classify(e))
        }
        val accessToken = json.text("access_token")
        if (accessToken.isBlank()) throw MicrosoftLoginException(MicrosoftLoginException.Reason.INVALID_RESPONSE)
        return MicrosoftToken(
            accessToken = accessToken,
            refreshToken = json.text("refresh_token").ifBlank { refreshToken },
            expiresIn = json.long("expires_in", 3600),
        )
    }

    /** 完整换取新的 Minecraft 会话，并保留同一角色的本地账号 ID。 */
    fun renewAccount(account: MicrosoftAccount, report: (MicrosoftLoginStep) -> Unit): MicrosoftAccount {
        val token = refresh(account.refreshToken)
        val renewed = authenticate(token.accessToken, token.refreshToken, report)
        requireSameProfile(account, renewed.uuid)
        return renewed.copy(id = account.id)
    }

    private fun requireSameProfile(account: MicrosoftAccount, profileId: String) {
        if (!profileId.replace("-", "").equals(account.uuid.replace("-", ""), ignoreCase = true)) {
            throw MicrosoftLoginException(MicrosoftLoginException.Reason.ACCOUNT_MISMATCH)
        }
    }

    private fun authenticateXbl(accessToken: String): Pair<String, String> {
        fun body(rpsTicket: String) = JsonObject().apply {
            add("Properties", JsonObject().apply {
                addProperty("AuthMethod", "RPS")
                addProperty("SiteName", "user.auth.xboxlive.com")
                addProperty("RpsTicket", rpsTicket)
            })
            addProperty("RelyingParty", "http://auth.xboxlive.com")
            addProperty("TokenType", "JWT")
        }
        val json = try {
            try {
                MicrosoftHttp.postJson("$XBL_AUTH_URL/user/authenticate", body("d=$accessToken"))
            } catch (e: MicrosoftHttpException) {
                // 少数账号拒绝带 "d=" 前缀的 RpsTicket，去掉重试一次。
                if (e.code != 400) throw e
                MicrosoftHttp.postJson("$XBL_AUTH_URL/user/authenticate", body(accessToken))
            }
        } catch (e: Exception) {
            logFailure("XBL", if (e is MicrosoftHttpException) "HTTP ${e.code}" else e.javaClass.simpleName)
            throw MicrosoftLoginException(classify(e))
        }
        val uhs = json.get("DisplayClaims")
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?.get("xui")?.takeIf { it.isJsonArray }?.asJsonArray
            ?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?.text("uhs").orEmpty()
        val token = json.text("Token")
        if (uhs.isEmpty() || token.isEmpty()) {
            logFailure("XBL", "响应缺少 uhs / Token")
            throw MicrosoftLoginException(MicrosoftLoginException.Reason.UNKNOWN)
        }
        return token to uhs
    }

    private fun authenticateXsts(xblToken: String): String {
        val body = JsonObject().apply {
            add("Properties", JsonObject().apply {
                addProperty("SandboxId", "RETAIL")
                add("UserTokens", JsonArray().apply { add(xblToken) })
            })
            addProperty("RelyingParty", "rp://api.minecraftservices.com/")
            addProperty("TokenType", "JWT")
        }
        return try {
            MicrosoftHttp.postJson("$XSTS_AUTH_URL/xsts/authorize", body).text("Token").ifBlank {
                throw MicrosoftLoginException(MicrosoftLoginException.Reason.INVALID_RESPONSE)
            }
        } catch (e: MicrosoftHttpException) {
            // XSTS 用 4xx + XErr 表示账号类问题，必须解析响应体才能给出真正的原因。
            logFailure("XSTS", "HTTP ${e.code}")
            when (e.xerr) {
                "2148916227" -> throw MicrosoftLoginException(MicrosoftLoginException.Reason.BANNED)
                "2148916229" -> throw MicrosoftLoginException(MicrosoftLoginException.Reason.RESTRICTED)
                "2148916233" -> throw MicrosoftLoginException(MicrosoftLoginException.Reason.UNREGISTERED)
                "2148916234" -> throw MicrosoftLoginException(MicrosoftLoginException.Reason.NOT_ACCEPTED_SERVICE)
                "2148916235" -> throw MicrosoftLoginException(MicrosoftLoginException.Reason.BLOCKED_REGION)
                "2148916236" -> throw MicrosoftLoginException(MicrosoftLoginException.Reason.REQUIRES_PROOF_OF_AGE)
                "2148916237" -> throw MicrosoftLoginException(MicrosoftLoginException.Reason.REACHED_PLAYTIME_LIMIT)
                "2148916238" -> throw MicrosoftLoginException(MicrosoftLoginException.Reason.UNDERAGE)
                else -> throw MicrosoftLoginException(classify(e))
            }
        } catch (e: MicrosoftLoginException) {
            throw e
        } catch (e: Exception) {
            logFailure("XSTS", e.javaClass.simpleName)
            throw MicrosoftLoginException(classify(e))
        }
    }

    /** @return 访问令牌 to 有效期（秒） */
    private fun authenticateMinecraft(xstsToken: String, uhs: String): Pair<String, Long> {
        val body = JsonObject().apply { addProperty("identityToken", "XBL3.0 x=$uhs;$xstsToken") }
        return try {
            val json = MicrosoftHttp.postJson("$MINECRAFT_SERVICES_URL/authentication/login_with_xbox", body)
            val token = json.text("access_token")
            val lifetime = json.long("expires_in", 0L)
            if (token.isBlank() || lifetime !in 1..((Long.MAX_VALUE - System.currentTimeMillis()) / 1000L)) {
                logFailure("Minecraft", "响应中的 access_token / expires_in 缺失或无效")
                throw MicrosoftLoginException(MicrosoftLoginException.Reason.INVALID_RESPONSE)
            }
            token to lifetime
        } catch (e: MicrosoftHttpException) {
            logFailure("Minecraft", "HTTP ${e.code}")
            when (e.code) {
                403 -> throw MicrosoftLoginException(MicrosoftLoginException.Reason.BLOCKED_IP)
                else -> throw MicrosoftLoginException(classify(e))
            }
        } catch (e: MicrosoftLoginException) {
            throw e
        } catch (e: Exception) {
            logFailure("Minecraft", e.javaClass.simpleName)
            throw MicrosoftLoginException(classify(e))
        }
    }

    /** 能登录 Minecraft 服务 ≠ 买过游戏：`/entitlements/mcstore` 里没有条目就是没买。 */
    private fun verifyOwnership(accessToken: String) {
        val json = try {
            MicrosoftHttp.getJson("$MINECRAFT_SERVICES_URL/entitlements/mcstore", accessToken)
        } catch (e: MicrosoftHttpException) {
            logFailure("所有权", "HTTP ${e.code}")
            throw MicrosoftLoginException(when (e.code) {
                401, 403 -> MicrosoftLoginException.Reason.CREDENTIALS_EXPIRED
                else -> classify(e)
            })
        } catch (e: Exception) {
            logFailure("所有权", e.javaClass.simpleName)
            throw MicrosoftLoginException(classify(e))
        }
        val items = json.get("items")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: throw MicrosoftLoginException(MicrosoftLoginException.Reason.INVALID_RESPONSE)
        if (items.size() == 0) {
            throw MicrosoftLoginException(MicrosoftLoginException.Reason.NOT_PURCHASED)
        }
    }

    private class Profile(val id: String, val name: String, val skinModel: SkinModel)

    private fun fetchProfile(accessToken: String): Profile {
        val json = try {
            MicrosoftHttp.getJson("$MINECRAFT_SERVICES_URL/minecraft/profile", accessToken)
        } catch (e: MicrosoftHttpException) {
            logFailure("玩家资料", "HTTP ${e.code}")
            throw MicrosoftLoginException(when (e.code) {
                401, 403 -> MicrosoftLoginException.Reason.CREDENTIALS_EXPIRED
                404 -> MicrosoftLoginException.Reason.NO_PROFILE
                else -> classify(e)
            })
        } catch (e: Exception) {
            logFailure("玩家资料", e.javaClass.simpleName)
            throw MicrosoftLoginException(classify(e))
        }
        val id = json.text("id").replace("-", "")
        val name = json.text("name")
        if (!profileIdPattern.matches(id) || name.isBlank()) {
            logFailure("玩家资料", "响应中的 id / name 缺失或无效")
            throw MicrosoftLoginException(MicrosoftLoginException.Reason.INVALID_RESPONSE)
        }
        // 皮肤模型（粗/细手臂）在 skins 里标 variant：SLIM = 细手臂。
        var model = SkinModel.WIDE
        val skins = json.get("skins")?.takeIf { it.isJsonArray }?.asJsonArray
        if (skins != null) {
            for (element in skins) {
                val skin = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                if (skin.text("state") != "ACTIVE") continue
                if (skin.text("variant") == "SLIM") model = SkinModel.SLIM
                break
            }
        }
        return Profile(id, name, model)
    }

    /** 只有服务端拒绝凭据才要求刷新；网络和资料错误不转成凭据失效。 */
    fun validateAccessToken(account: MicrosoftAccount): Boolean {
        val profile = try {
            fetchProfile(account.accessToken)
        } catch (e: MicrosoftLoginException) {
            if (e.reason == MicrosoftLoginException.Reason.CREDENTIALS_EXPIRED) return false
            throw e
        }
        requireSameProfile(account, profile.id)
        return true
    }

    /** 把任意异常翻成一句用户能看懂的话；已经是 [MicrosoftLoginException] 就原样返回。 */
    fun explain(e: Throwable): String = when (e) {
        is MicrosoftLoginException -> e.reason.text
        // 顺序要紧：UnknownHostException 是 IOException 的子类，必须排在前面。
        is java.net.UnknownHostException -> MicrosoftLoginException.Reason.DNS_FAILED.text
        is java.net.ConnectException -> MicrosoftLoginException.Reason.NETWORK.text
        is java.net.SocketTimeoutException -> MicrosoftLoginException.Reason.NETWORK.text
        is javax.net.ssl.SSLException -> MicrosoftLoginException.Reason.NETWORK.text
        is java.io.InterruptedIOException -> MicrosoftLoginException.Reason.NETWORK.text
        is OutOfMemoryError -> "内存不足，无法完成登录。"
        // 兜底：绝不把英文异常原文直接丢给用户（「Unable to resolve host ...」对普通用户毫无意义）。
        else -> MicrosoftLoginException.Reason.UNKNOWN.text
    }

    /** 把网络类异常归类，供轮询在连续失败时决定是「网络」还是「域名解析」失败。 */
    internal fun classify(e: Throwable): MicrosoftLoginException.Reason = when (e) {
        is CancellationException, is InterruptedException -> throw e
        is java.net.UnknownHostException -> MicrosoftLoginException.Reason.DNS_FAILED
        is MicrosoftHttpException -> when (e.code) {
            429 -> MicrosoftLoginException.Reason.FREQUENT
            in 500..599 -> MicrosoftLoginException.Reason.NETWORK
            else -> MicrosoftLoginException.Reason.UNKNOWN
        }
        is java.io.IOException -> MicrosoftLoginException.Reason.NETWORK
        is com.google.gson.JsonParseException, is IllegalStateException -> MicrosoftLoginException.Reason.INVALID_RESPONSE
        else -> MicrosoftLoginException.Reason.UNKNOWN
    }
}
