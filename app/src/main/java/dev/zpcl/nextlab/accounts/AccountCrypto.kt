/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Android Keystore 里的 AES-256-GCM 加解密，给需要保存凭据的存储共用。
 *
 * 写在两个坑上：
 *  1. **必须用 [KeyGenParameterSpec]**：AndroidKeyStore provider 不接受 `KeyGenerator.init(256)`，
 *     会抛 `Cannot initialize without a android.security.keystore.KeyGenParameterSpec parameter`。
 *  2. 开了 `setRandomizedEncryptionRequired(true)` 之后**不能自己传 IV**，
 *     加密后要从 `Cipher.getIV` 取回系统生成的那个，跟着密文一起存。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class AccountCrypto(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("account_keys_v1", Context.MODE_PRIVATE)

    /**
     * 每个存储用各自的别名，但共用同一把密钥太脆弱（一次 Keystore 重置就全丢），
     * 所以按 [aliasSuffix] 区分别名；默认沿用已有的正版账号别名，避免老数据读不出来。
     */
    private fun secretKey(suffix: String): SecretKey {
        val alias = "$KEY_ALIAS_PREFIX$suffix"
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    /** 密文 = 12 字节 IV || 密文 + 16 字节 GCM tag。 */
    fun encrypt(plain: ByteArray, suffix: String = DEFAULT_SUFFIX): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, secretKey(suffix)) }
        return cipher.iv + cipher.doFinal(plain)
    }

    fun decrypt(data: ByteArray, suffix: String = DEFAULT_SUFFIX): ByteArray {
        require(data.size > IV_BYTES + TAG_BYTES) { "凭据数据长度异常" }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, secretKey(suffix), GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES))
        }
        return cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)
    }

    companion object {
        const val DEFAULT_SUFFIX = "accounts_v1"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS_PREFIX = "zpcl_nextlab_"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BITS = 256
        private const val IV_BYTES = 12
        private const val TAG_BYTES = 16
        private const val TAG_BITS = 128
    }
}
