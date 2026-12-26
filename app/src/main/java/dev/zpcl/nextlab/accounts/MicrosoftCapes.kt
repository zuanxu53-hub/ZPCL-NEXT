/* SPDX-License-Identifier: GPL-3.0-or-later */
package dev.zpcl.nextlab

import android.content.Context
import com.google.gson.JsonObject
import java.io.IOException

internal object MicrosoftCapes {
    data class Cape(val id: String, val name: String, val active: Boolean)

    fun load(context: Context, accountId: String): List<Cape> = authorized(context, accountId) { token ->
        parse(MicrosoftHttp.getJson("${MicrosoftAuth.MINECRAFT_SERVICES_URL}/minecraft/profile", token))
    }

    fun apply(context: Context, accountId: String, capeId: String?) = authorized(context, accountId) { token ->
        MicrosoftHttp.setCape(token, capeId)
    }

    private fun <T> authorized(context: Context, accountId: String, request: (String) -> T): T {
        val store = MicrosoftAccountStore(context)
        val account = store.load().firstOrNull { it.id == accountId }
            ?: throw MicrosoftLoginException(MicrosoftLoginException.Reason.CREDENTIALS_EXPIRED)
        try {
            return request(account.accessToken)
        } catch (error: MicrosoftHttpException) {
            if (error.code != 401) throw error
        }
        val token = MicrosoftAuth.refresh(account.refreshToken)
        val updated = MicrosoftAuth.authenticate(token.accessToken, token.refreshToken) {}.copy(id = accountId)
        check(updated.uuid.equals(account.uuid, ignoreCase = true)) { "账号身份不一致。" }
        val accounts = store.load()
        if (accounts.none { it.id == accountId }) {
            throw MicrosoftLoginException(MicrosoftLoginException.Reason.CREDENTIALS_EXPIRED)
        }
        store.save(accounts.map { if (it.id == accountId) updated else it }, store.activeId)?.let { throw IOException(it) }
        return request(updated.accessToken)
    }

    internal fun parse(profile: JsonObject): List<Cape> {
        val capes = profile.get("capes")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: throw IOException("账号资料缺少披风列表。")
        return capes.mapNotNull { entry ->
            val obj = entry.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            fun text(key: String): String = obj.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString.orEmpty()
            val id = text("id")
            if (id.isBlank()) return@mapNotNull null
            val alias = text("alias")
            Cape(id, names[alias] ?: alias.ifBlank { "未命名披风" }, text("state") == "ACTIVE")
        }.distinctBy { it.id }
    }

    private val names = mapOf(
        "Migrator" to "迁移者披风", "MapMaker" to "Realms 地图制作者披风", "Moderator" to "Mojira 管理员披风",
        "Translator-Chinese" to "Crowdin 中文翻译者披风", "Translator" to "Crowdin 翻译者披风",
        "Cobalt" to "Cobalt 披风", "Vanilla" to "原版披风", "Cherry Blossom" to "樱花披风",
        "15th Anniversary" to "15 周年纪念披风", "Purple Heart" to "紫色心形披风", "Follower's" to "追随者披风",
        "MCC 15th Year" to "MCC 15 周年披风", "Minecraft Experience" to "村民救援披风",
        "Mojang Office" to "Mojang 办公室披风", "Home" to "家园披风", "Menace" to "入侵披风", "Yearn" to "渴望披风",
        "Common" to "普通披风", "Pan" to "薄煎饼披风", "Founder's" to "创始人披风", "Copper" to "铜披风",
        "Zombie Horse" to "僵尸马披风", "Builder" to "建造者披风", "Crafter" to "工匠披风",
    ) + listOf(2011, 2012, 2013, 2015, 2016).associate { "Minecon$it" to "MINECON $it 参与者披风" }
}
