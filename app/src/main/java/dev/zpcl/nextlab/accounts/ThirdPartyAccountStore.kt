/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 第三方（Yggdrasil）账号的落盘存储。
 *
 * 与正版账号一样，令牌与密码用 Keystore 里的 AES-256-GCM 加密后写 SharedPreferences。
 *
 * 这里**确实要存密码**：Yggdrasil 的 refresh 令牌在多角色账号上会失效，
 * 服务端拒绝时只能退回邮箱 + 密码重新登录（ZPCL 的 `passwordLogin` 同口径）。
 * 密码同样只在本机加密保存，不进日志、不进崩溃报告。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.UUID

/** 一个第三方账号。 */
internal data class ThirdPartyAccount(
    val id: String,
    /** 认证服务器地址（已规范化）。 */
    val server: String,
    /** 登录页显示的名字（服务器名称）。 */
    val serverName: String,
    val email: String,
    val password: String,
    val accessToken: String,
    val clientToken: String,
    val name: String,
    /** 32 位无连字符 UUID。 */
    val uuid: String,
) {
    val prettyUuid: String
        get() = if (uuid.length == 32) {
            "${uuid.substring(0, 8)}-${uuid.substring(8, 12)}-${uuid.substring(12, 16)}-" +
                "${uuid.substring(16, 20)}-${uuid.substring(20)}"
        } else uuid
}

/**
 * 界面上的摘要：令牌一律不出现。密码只在「记住密码」开启时才带上，用于切换账号时回填。
 *
 * [toString] 被重写为隐去密码：这类对象一旦被 logcat 或异常信息带出去，
 * 密码就等于公开了（令牌同理，所以根本不放进来）。
 */
internal data class ThirdPartySummary(
    val id: String,
    val email: String,
    val name: String,
    val serverName: String,
    /** 仅本机内存，用于把密码回填到输入框；未勾「记住密码」时为空。 */
    val password: String = "",
    /** 认证服务器地址，取头像时要用。 */
    val server: String = "",
    /** 32 位无连字符 UUID，取头像时要用。 */
    val uuid: String = "",
) {
    override fun toString(): String =
        "ThirdPartySummary(id=$id, email=$email, name=$name, serverName=$serverName)"
}

internal class ThirdPartyAccountStore(context: Context) {
    private val prefs = context.getSharedPreferences("third_party_accounts_v1", Context.MODE_PRIVATE)
    private val crypto = AccountCrypto(context)
    private val keySuffix = "third_party_v1"

    var lastError: String? = null
        private set

    fun load(): List<ThirdPartyAccount> {
        val raw = prefs.getString(KEY_BLOB, null) ?: return emptyList()
        return runCatching {
            decodeAccounts(String(crypto.decrypt(Base64.decode(raw, Base64.NO_WRAP), keySuffix), Charsets.UTF_8))
        }.getOrElse {
            lastError = "已保存的第三方账号无法读取（系统密钥已变更），请重新登录。"
            prefs.edit().remove(KEY_BLOB).remove(KEY_ACTIVE).apply()
            emptyList()
        }
    }

    /** @return null 表示成功；非 null 是给用户看的中文原因。 */
    fun save(accounts: List<ThirdPartyAccount>, activeId: String?): String? = try {
        val blob = crypto.encrypt(encodeAccounts(accounts).toByteArray(Charsets.UTF_8), keySuffix)
        prefs.edit()
            .putString(KEY_BLOB, Base64.encodeToString(blob, Base64.NO_WRAP))
            .putString(KEY_ACTIVE, activeId)
            .commit()
            .let { if (it) null else "无法写入账号数据（存储空间不足或被拒绝）。" }
    } catch (e: Throwable) {
        android.util.Log.e("ThirdPartyStore", "保存第三方账号失败", e)
        "无法加密保存登录信息（${e.javaClass.simpleName}），请重启启动器后重试。"
    }

    var activeId: String?
        get() = prefs.getString(KEY_ACTIVE, null)
        set(value) { prefs.edit().putString(KEY_ACTIVE, value).apply() }

    companion object {
        private const val KEY_BLOB = "accounts"
        private const val KEY_ACTIVE = "active"
        const val LIMIT = 16

        internal fun encodeAccounts(accounts: List<ThirdPartyAccount>): String {
            val array = JsonArray()
            for (a in accounts.take(LIMIT)) {
                array.add(JsonObject().apply {
                    addProperty("id", a.id)
                    addProperty("server", a.server)
                    addProperty("serverName", a.serverName)
                    addProperty("email", a.email)
                    addProperty("password", a.password)
                    addProperty("accessToken", a.accessToken)
                    addProperty("clientToken", a.clientToken)
                    addProperty("name", a.name)
                    addProperty("uuid", a.uuid)
                })
            }
            return array.toString()
        }

        /** 坏条目跳过，不整表丢弃。 */
        internal fun decodeAccounts(text: String): List<ThirdPartyAccount> {
            val array = runCatching { JsonParser.parseString(text).asJsonArray }.getOrNull() ?: return emptyList()
            val out = ArrayList<ThirdPartyAccount>(array.size())
            for (element in array) {
                val o = element as? JsonObject ?: continue
                fun text(key: String): String = o.get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                val server = YggdrasilAuth.normalize(text("server")) ?: continue
                val name = text("name")
                val uuid = text("uuid").replace("-", "")
                if (name.isEmpty() || uuid.length != 32 || text("accessToken").isEmpty()) continue
                out += ThirdPartyAccount(
                    id = text("id").ifEmpty { UUID.randomUUID().toString() },
                    server = server,
                    serverName = text("serverName").ifEmpty { server },
                    email = text("email"),
                    password = text("password"),
                    accessToken = text("accessToken"),
                    clientToken = text("clientToken"),
                    name = name,
                    uuid = uuid,
                )
            }
            return out
        }

        internal fun summaries(accounts: List<ThirdPartyAccount>) =
            accounts.map { ThirdPartySummary(it.id, it.email, it.name, it.serverName, it.password, it.server, it.uuid) }
    }
}
