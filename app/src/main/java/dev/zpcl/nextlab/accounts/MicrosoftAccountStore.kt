/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 正版账号的落盘存储。
 *
 * 令牌属于凭据：这里用 Android Keystore 里的一把不可导出的 AES-256-GCM 密钥加密后，
 * 只把密文写进 SharedPreferences；明文既不落盘也不打日志。
 * 解析与序列化是纯函数，单测可以在 JVM 上跑（Keystore 只在真机上可用）。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 皮肤手臂模型；与离线皮肤用的是同一组语义，但正版账号的模型由微软返回。 */
internal enum class SkinModel { WIDE, SLIM }

/**
 * 一个已登录的微软账号。
 *
 * [accessToken] / [refreshToken] 只在内存与加密存储之间流转；不要放进 Intent、
 * 不要写日志、不要进 UI 状态（列表只暴露 [name] 与 [uuid]）。
 */
internal data class MicrosoftAccount(
    val id: String,
    val name: String,
    /** 32 位十六进制，无连字符（Minecraft 服务返回的格式）。 */
    val uuid: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val xuid: String?,
    val skinModel: SkinModel,
) {
    /** 距离过期不足 5 分钟就该刷新：够一次启动链路的往返，又不会每启动一次都刷新。 */
    fun needsRefresh(now: Long = System.currentTimeMillis()): Boolean = now > expiresAt - 5 * 60 * 1000

    /** 带连字符的 UUID（游戏参数用无连字符版本，这里给界面和日志用）。 */
    val prettyUuid: String
        get() = if (uuid.length == 32) {
            "${uuid.substring(0, 8)}-${uuid.substring(8, 12)}-${uuid.substring(12, 16)}-" +
                "${uuid.substring(16, 20)}-${uuid.substring(20)}"
        } else uuid
}

/** 只暴露界面需要的字段：列表里绝不能拿到令牌。 */
internal data class MicrosoftAccountSummary(val id: String, val name: String, val expired: Boolean)

internal class MicrosoftAccountStore(context: Context) {
    private val prefs = context.getSharedPreferences("microsoft_accounts_v1", Context.MODE_PRIVATE)
    private val appContext = context.applicationContext

    /** 账号列表（解密失败或损坏时返回空表，并在 [lastError] 里留一句说明）。 */
    var lastError: String? = null
        private set

    fun load(): List<MicrosoftAccount> {
        val raw = prefs.getString(KEY_BLOB, null) ?: return emptyList()
        return runCatching {
            val bytes = decrypt(Base64.decode(raw, Base64.NO_WRAP))
            decodeAccounts(String(bytes, Charsets.UTF_8))
        }.getOrElse {
            // 密钥被系统清理（换机、恢复备份、Keystore 重置）时旧密文无法解开。
            // 不抛异常把界面打死：清掉坏数据，让用户重新登录。
            lastError = "已保存的登录信息无法读取（系统密钥已变更），请重新登录。"
            prefs.edit().remove(KEY_BLOB).remove(KEY_ACTIVE).apply()
            emptyList()
        }
    }

    /**
     * 保存账号。
     *
     * 加密本身可能因为设备原因失败（Keystore 异常、厂商 ROM 限制等）。
     * 这种失败**不应该**把一次已经成功的登录整个作废 —— 所以返回结果而不是抛出去，
     * 由调用方决定怎样提示。
     *
     * @return null 表示成功；非 null 是给用户看的中文原因。
     */
    fun save(accounts: List<MicrosoftAccount>, activeId: String?): String? = try {
        val json = encodeAccounts(accounts)
        val encrypted = encrypt(json.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString(KEY_BLOB, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(KEY_ACTIVE, activeId)
            .commit()
            .let { ok -> if (ok) null else "无法写入账号数据（存储空间不足或被拒绝）。" }
    } catch (e: Throwable) {
        // 这里的异常可能是 Keystore 抛的各种 RuntimeException，不能让它冒到界面上变成英文。
        android.util.Log.e("MicrosoftAccountStore", "保存账号失败", e)
        "无法加密保存登录信息（${e.javaClass.simpleName}），请重启启动器后重试。"
    }

    var activeId: String?
        get() = prefs.getString(KEY_ACTIVE, null)
        set(value) { prefs.edit().putString(KEY_ACTIVE, value).apply() }

    // ---------------------------------------------------------------- 加密

    /**
     * 取（或首次生成）Keystore 里的 AES-256 密钥。
     *
     * **必须用 [KeyGenParameterSpec]**：AndroidKeyStore provider 不接受 `KeyGenerator.init(256)`，
     * 会抛 `Cannot initialize without a android.security.keystore.KeyGenParameterSpec parameter`。
     * 生成的密钥由 Keystore 自己保管（不可导出），不需要也不能再 `setEntry`。
     */
    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                // Keystore 默认要求「随机 IV」——这正是我们想要的 GCM 语义。
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    /**
     * 加密：密文 = IV || (密文 + GCM tag)。
     *
     * **不能自己传 IV**：上面开了 `setRandomizedEncryptionRequired(true)`，
     * 由系统生成 IV 才是唯一合法路径，自己塞 IV 会抛 `Caller-provided IV not permitted`。
     * 加密后从 [Cipher.getIV] 取回来，跟着密文一起存。
     */
    private fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, secretKey())
        }
        val body = cipher.doFinal(plain)
        return cipher.iv + body
    }

    /** 解密：前 12 字节是 IV，后面是 GCM 的密文与 16 字节 tag。 */
    private fun decrypt(data: ByteArray): ByteArray {
        require(data.size > IV_BYTES + TAG_BYTES) { "凭据数据长度异常" }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES))
        }
        return cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)
    }

    companion object {
        private const val KEY_BLOB = "accounts"
        private const val KEY_ACTIVE = "active"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "zpcl_nextlab_accounts_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BITS = 256
        private const val IV_BYTES = 12
        private const val TAG_BYTES = 16
        private const val TAG_BITS = 128
        /** 与 ZPCL 一致的上限；正版账号不会有人挂几十个。 */
        const val LIMIT = 16

        /** 纯函数：账号表 → JSON。令牌明文只存在于这个字符串里，调用方会立刻加密它。 */
        internal fun encodeAccounts(accounts: List<MicrosoftAccount>): String {
            val array = JsonArray()
            for (a in accounts.take(LIMIT)) {
                array.add(JsonObject().apply {
                    addProperty("id", a.id)
                    addProperty("name", a.name)
                    addProperty("uuid", a.uuid)
                    addProperty("accessToken", a.accessToken)
                    addProperty("refreshToken", a.refreshToken)
                    addProperty("expiresAt", a.expiresAt)
                    addProperty("xuid", a.xuid.orEmpty())
                    addProperty("skinModel", a.skinModel.name)
                })
            }
            return array.toString()
        }

        /**
         * 纯函数：JSON → 账号表。损坏的条目跳过而不是整表丢弃，
         * 这样一条坏数据不会把用户其他账号一起弄丢。
         */
        internal fun decodeAccounts(text: String): List<MicrosoftAccount> {
            val array = runCatching { JsonParser.parseString(text).asJsonArray }.getOrNull() ?: return emptyList()
            val out = ArrayList<MicrosoftAccount>(array.size())
            for (element in array) {
                val o = element as? JsonObject ?: continue
                fun text(key: String): String =
                    o.get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                fun number(key: String): Long =
                    o.get(key)?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L

                val id = text("id").ifEmpty { UUID.randomUUID().toString() }
                val name = text("name")
                val uuid = text("uuid").replace("-", "")
                val access = text("accessToken")
                val refresh = text("refreshToken")
                // 名称和 UUID 缺一不可：没有它们就没法组织启动参数，留着只会让启动必然失败。
                if (name.isEmpty() || uuid.length != 32 || access.isEmpty() || refresh.isEmpty()) continue
                out += MicrosoftAccount(
                    id = id,
                    name = name,
                    uuid = uuid,
                    accessToken = access,
                    refreshToken = refresh,
                    expiresAt = number("expiresAt"),
                    xuid = text("xuid").takeIf { it.isNotEmpty() },
                    skinModel = if (text("skinModel") == SkinModel.SLIM.name) SkinModel.SLIM else SkinModel.WIDE,
                )
            }
            return out
        }

        /** 从完整账号抽出界面用得上的摘要；令牌不参与。 */
        internal fun summaries(accounts: List<MicrosoftAccount>, now: Long = System.currentTimeMillis()) =
            accounts.map { MicrosoftAccountSummary(it.id, it.name, it.needsRefresh(now)) }
    }
}
