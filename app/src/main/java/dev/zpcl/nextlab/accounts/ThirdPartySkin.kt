/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 第三方（Yggdrasil）账号的皮肤：从认证服务器的 sessionserver 取皮肤贴图，裁出头部做头像。
 *
 * 协议（authlib-injector 规范）：
 *   GET {base}/sessionserver/session/minecraft/profile/{uuid}  → { textures: { SKIN: { url } } }
 *   GET {skinUrl}                                              → 64x64 或 64x32 的 PNG
 *
 * 与正版皮肤的区别：这里没有「上传 / 换披风」，第三方服务器的皮肤由用户在服务器网站上管理，
 * 启动器只负责把当前角色的头显示出来。
 *
 * 失败一律降级为「没有头像」，绝不因为取不到皮肤而挡住登录或启动。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

internal object ThirdPartySkin {
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    /** 头像缓存目录；按「服务器 + UUID」分文件，换皮肤后由 [invalidate] 清掉。 */
    private fun cacheFile(context: Context, server: String, uuid: String): File {
        val safeServer = server.hashCode().toUInt().toString(16)
        return File(context.cacheDir, "third_party_heads").apply { mkdirs() }
            .resolve("${safeServer}_$uuid.png")
    }

    /**
     * 取该角色的头部头像。
     *
     * @param force 为 true 时忽略缓存重新下载（用户点「刷新皮肤」时用）。
     * @return 失败时返回 null——调用方退回默认人像图标。
     */
    fun head(context: Context, server: String, uuid: String, force: Boolean = false): Bitmap? {
        return texture(context, server, uuid, force)?.bitmap?.let { cropHead(it) }
    }

    data class Texture(val bitmap: Bitmap, val slim: Boolean)

    fun texture(context: Context, server: String, uuid: String, force: Boolean = false): Texture? {
        val file = cacheFile(context, server, uuid)
        val model = File(file.path + ".slim")
        if (!force && file.isFile) BitmapFactory.decodeFile(file.path)?.let { return Texture(it, model.isFile) }
        return runCatching {
            val (skin, slim) = downloadSkin(server, uuid)
            val bitmap = BitmapFactory.decodeByteArray(skin, 0, skin.size) ?: return null
            runCatching {
                file.writeBytes(skin)
                if (slim) model.createNewFile() else model.delete()
            }
            Texture(bitmap, slim)
        }.getOrNull()
    }

    /** 清掉缓存，让下一次 [head] 重新下载。 */
    fun invalidate(context: Context, server: String, uuid: String) {
        runCatching { cacheFile(context, server, uuid).delete() }
    }

    /** 皮肤贴图可能是 64x64 或 64x32（旧版）；两种都能裁出头部。 */
    private fun cropHead(skin: Bitmap): Bitmap = cropSkinHead(skin, 128)

    private fun downloadSkin(server: String, uuid: String): Pair<ByteArray, Boolean> {
        val base = YggdrasilAuth.normalize(server)
            ?: throw IOException("认证服务器地址无效。")
        val profileUrl = "$base/sessionserver/session/minecraft/profile/$uuid"
        val profile = client.newCall(Request.Builder().url(profileUrl).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("取角色信息失败（HTTP ${response.code}）")
            response.body?.string() ?: throw IOException("角色信息为空")
        }
        val url = runCatching {
            com.google.gson.JsonParser.parseString(profile).asJsonObject
                .getAsJsonArray("properties").first { it.asJsonObject["name"].asString == "textures" }
                .asJsonObject["value"].asString
        }.getOrNull() ?: throw IOException("角色没有皮肤信息")
        // textures 的值是 base64 编码的 JSON。
        val decoded = String(android.util.Base64.decode(url, android.util.Base64.DEFAULT), Charsets.UTF_8)
        val entry = com.google.gson.JsonParser.parseString(decoded).asJsonObject
            .getAsJsonObject("textures").getAsJsonObject("SKIN")
        val skinUrl = entry.get("url").asString
        val slim = entry.getAsJsonObject("metadata")?.get("model")?.asString == "slim"
        return client.newCall(Request.Builder().url(skinUrl).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("下载皮肤失败（HTTP ${response.code}）")
            response.body?.bytes() ?: throw IOException("皮肤内容为空")
        } to slim
    }
}
