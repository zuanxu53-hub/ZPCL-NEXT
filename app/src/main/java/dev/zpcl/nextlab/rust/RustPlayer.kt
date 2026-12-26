// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.nio.file.attribute.PosixFilePermissions

/** 使用引擎的启动器会话接口。刷新凭据只归启动器管理。 */
internal object RustPlayer {
    val loginRules = listOf(LoginRule.BOTH, LoginRule.MICROSOFT_ONLY, LoginRule.OFFLINE_ONLY, LoginRule.AUTHLIB)
    fun useMicrosoft(rule: LoginRule, local: Boolean) =
        rule == LoginRule.MICROSOFT_ONLY || (rule == LoginRule.BOTH && !local)

    const val NAME = "rust.player"
    const val THIRD_PARTY = "rust.third_party"
    const val ONLINE = "rust.online"
    fun session(context: Context) = File(context.cacheDir, "rust-launch-session.json")

    fun prepare(context: Context, home: File, onThird: (String) -> Unit = {}): String {
        val desk = LocalDeskStore(context)
        val session = session(context)
        Files.deleteIfExists(session.toPath())
        val options = VersionSettings.read(context, RustGame.VERSION)
        val third = if (options.login.thirdParty) {
            val store = ThirdPartyAccountStore(context)
            val server = YggdrasilAuth.normalize(options.authServer)
            val active = store.activeId
            checkNotNull(store.load().firstOrNull { it.id == active && it.server == server }) {
                "请回到首页登录当前皮肤站账号。"
            }
        } else null
        val account = if (!useMicrosoft(options.login, desk.localMode)) null else {
            val store = MicrosoftAccountStore(context)
            val list = store.load()
            val id = store.activeId?.takeIf { key -> list.any { it.id == key } } ?: list.firstOrNull()?.id
            checkNotNull(id) { "请先在首页登录微软账号或选择离线模式。" }
            GameSession.ensure(context, id).account
        }
        val name = account?.name ?: third?.name ?: GameActivity.playerName(desk.displayName)
        require(name.isNotBlank() && name.none { it.isISOControl() }) { "角色名无效。" }
        val thirdSession = third?.let(::thirdSessionData)
        val profiles = File(home, "accounts/accounts.json")
        val data = if (profiles.isFile) JSONObject(profiles.readText()) else JSONObject()
        if (!data.has("accounts")) data.put("accounts", JSONArray())
        // 联机账号由启动器提供一次性会话，不能让引擎同时恢复上次的独立登录。
        data.remove("selected")
        data.remove("offline_selected")
        if (account == null && third == null) {
            val offline = data.optJSONArray("offline") ?: JSONArray()
            if ((0 until offline.length()).none { offline.optString(it) == name }) offline.put(name)
            data.put("offline", offline).put("offline_selected", name)
        }
        val texture = third?.let { ThirdPartySkin.texture(context, it.server, it.uuid) }
        val slim = if (account != null) account.skinModel == SkinModel.SLIM
            else if (third != null) texture?.slim == true
            else if (OfflineSkin.hasCustom(context)) OfflineSkin.model(context) == OfflineSkin.Model.Slim
            else OfflineSkin.defaultSlim(name)
        val image = if (third != null) texture?.bitmap
        else if (account == null) OfflineSkin.bitmap(context, name) else try {
            MicrosoftSkin.bitmap(context, account.id)
        } catch (e: java.util.concurrent.CancellationException) { throw e }
        catch (_: java.io.IOException) { null }
        val key = if (third != null) "msa-" + third.uuid.lowercase() else if (account == null) "offline:$name" else ""
        val file = "zpcl-${account?.uuid ?: third?.uuid ?: "offline"}.png"
        val skin = image?.let {
            try { writeSkin(home, file, it) } finally { it.recycle() }
        }
        syncAppearance(home, name, key, skin, slim)
        replace(profiles, data.toString())
        if (account != null) writeSession(session, sessionData(account))
        if (third != null && thirdSession != null) {
            writeSession(session, thirdSession)
            onThird(third.id)
        }
        return name
    }

    private fun replace(file: File, text: String) {
        file.parentFile!!.mkdirs()
        val tmp = File(file.parentFile, file.name + ".next")
        tmp.writeText(text)
        Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    private fun writeSkin(home: File, name: String, bitmap: Bitmap): String {
        require(name.matches(Regex("zpcl-(offline|[a-fA-F0-9]{32})[.]png")))
        val dir = File(home, "skins").apply { mkdirs() }
        val tmp = File(dir, "$name.next")
        val skin = Bitmap.createScaledBitmap(bitmap, 64, if (bitmap.width == bitmap.height) 64 else 32, false)
        try {
            tmp.outputStream().use { check(skin.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            Files.move(tmp.toPath(), File(dir, name).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            if (skin !== bitmap) skin.recycle()
            tmp.delete()
        }
        return name
    }

    // 标题画面从玩家配置读取名称，Android 衣柜优先于全局皮肤。
    internal fun syncAppearance(home: File, name: String, key: String, skin: String?, slim: Boolean) {
        val model = if (slim) "slim" else "classic"
        val player = File(home, "sunrise-player.txt")
        val old = if (player.isFile) player.readLines() else emptyList()
        val lines = old.filterNot { it.substringBefore(':') in setOf("name", "chosen", "skin", "model") }
        replace(player, (lines + listOfNotNull("name:$name", "chosen:true", "model:$model",
            skin?.let { "skin:$it" })).joinToString("\n", postfix = "\n"))
        val file = File(home, "sunrise-skins.json")
        val all = if (file.isFile) JSONObject(file.readText()) else JSONObject()
        val profile = all.optJSONObject(key) ?: JSONObject()
        profile.put("wardrobe", JSONObject().put("skin", skin ?: JSONObject.NULL).put("model", model))
        replace(file, all.put(key, profile).toString())
    }

    internal fun sessionData(account: MicrosoftAccount): JSONObject =
        JSONObject().put("name", account.name).put("uuid", account.uuid)
            .put("user_type", "msa").put("xuid", account.xuid).put("access_token", account.accessToken)

    internal fun thirdSessionData(account: ThirdPartyAccount): JSONObject {
        require(account.name.codePointCount(0, account.name.length) in 1..16 &&
            account.uuid.matches(Regex("[0-9a-fA-F]{32}"))) { "皮肤站角色名称或 UUID 不符合游戏要求。" }
        return JSONObject().put("name", account.name).put("uuid", account.uuid.lowercase())
            .put("access_token", java.util.UUID.randomUUID().toString())
    }

    private fun writeSession(file: File, data: JSONObject) {
        val mode = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
        val temp = Files.createTempFile(file.parentFile!!.toPath(), "rust-session", ".tmp", mode)
        try {
            Files.write(temp, data.toString().toByteArray())
            Files.move(temp, file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally { Files.deleteIfExists(temp) }
    }
}
