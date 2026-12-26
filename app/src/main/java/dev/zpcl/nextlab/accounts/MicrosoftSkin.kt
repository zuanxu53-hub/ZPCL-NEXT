/* SPDX-License-Identifier: GPL-3.0-or-later */
package dev.zpcl.nextlab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.IOException

/** 正版头像只使用当前账号的官方皮肤，不读取离线皮肤。 */
internal object MicrosoftSkin {
    private fun file(context: Context, id: String): File {
        require(Regex("[A-Za-z0-9-]{1,64}").matches(id))
        return File(context.cacheDir, "microsoft-skins/$id.png")
    }

    class Import(val bytes: ByteArray, val legacy: Boolean)

    fun readImport(context: Context, uri: android.net.Uri): Import {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= 24 * 1024) { "皮肤文件不能超过 24 KB。" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: throw IOException("无法读取所选图片。")
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(options.outMimeType in setOf("image/png", "image/jpeg", "image/webp")) {
            "请选择有效的 PNG、JPG 或 WebP 皮肤图片。"
        }
        require(options.outWidth == 64 && (options.outHeight == 32 || options.outHeight == 64)) {
            "正版皮肤必须是 64×64 或 64×32 像素。"
        }
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("图片已损坏。")
        try {
            val png = if (options.outMimeType == "image/png") bytes else {
                val output = java.io.ByteArrayOutputStream()
                check(image.compress(Bitmap.CompressFormat.PNG, 100, output)) { "无法转换皮肤图片。" }
                output.toByteArray()
            }
            return Import(png, options.outHeight == 32)
        } finally {
            image.recycle()
        }
    }

    /** 上传成功后才替换头像缓存；401 时完整刷新 Minecraft 会话后重试一次。 */
    fun upload(context: Context, id: String, skin: Import, slim: Boolean) {
        val store = MicrosoftAccountStore(context)
        var all = store.load()
        var account = all.firstOrNull { it.id == id } ?: throw IOException("账号已移除，请重新登录。")
        fun renew() {
            val token = MicrosoftAuth.refresh(account.refreshToken)
            account = MicrosoftAuth.authenticate(token.accessToken, token.refreshToken) {}.copy(id = id)
            all = store.load()
            store.save(all.map { if (it.id == id) account else it }, store.activeId)?.let { throw IOException(it) }
        }
        if (account.needsRefresh()) renew()
        try {
            MicrosoftHttp.uploadSkin(account.accessToken, skin.bytes, slim)
        } catch (e: MicrosoftHttpException) {
            if (e.code != 401) throw e
            renew()
            MicrosoftHttp.uploadSkin(account.accessToken, skin.bytes, slim)
        }
        val target = file(context, id)
        target.parentFile?.mkdirs()
        target.writeBytes(skin.bytes)
        all = store.load()
        store.save(all.map { if (it.id == id) it.copy(skinModel = if (slim) SkinModel.SLIM else SkinModel.WIDE) else it }, store.activeId)
    }

    fun bitmap(context: Context, id: String, refresh: Boolean = false): Bitmap? {
        val target = file(context, id)
        if (!refresh && target.isFile) BitmapFactory.decodeFile(target.path)?.let { return it }
        val account = MicrosoftAccountStore(context).load().firstOrNull { it.id == id }
            ?: throw IOException("找不到此正版账号，请重新登录。")
        val profile = MicrosoftHttp.getJson("${MicrosoftAuth.MINECRAFT_SERVICES_URL}/minecraft/profile", account.accessToken)
        val skins = profile.getAsJsonArray("skins")
        val active = skins?.firstOrNull {
            it.isJsonObject && it.asJsonObject.get("state")?.asString == "ACTIVE"
        }?.asJsonObject
        val url = active?.get("url")?.asString
        if (url != null) {
            val bytes = MicrosoftHttp.skinBytes(url)
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            require(options.outWidth in 64..1024 && options.outHeight in 32..1024) { "官方皮肤图片尺寸无效。" }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw IOException("无法读取官方皮肤图片。")
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
            return bitmap
        }
        return context.assets.open(if (account.skinModel == SkinModel.SLIM) "pcl_skin_alex.png" else "pcl_skin_steve.png")
            .use { BitmapFactory.decodeStream(it) }
    }
}
