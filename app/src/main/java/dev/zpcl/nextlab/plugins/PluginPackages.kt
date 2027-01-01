// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Context
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.*
import java.security.*
import java.security.spec.X509EncodedKeySpec
import java.util.zip.ZipInputStream

internal const val WORLD_READ = "worlds.read"
internal const val WORLD_PLAY = "worlds.requestPlay"
internal const val MOD_READ = "mods.read"
internal const val INSTANCE_READ = "instance.read"
internal const val CRASH_READ = "crash.read"
internal enum class PluginSlot(val wire: String, val label: String) {
    SAVES("version.saves.actions", "存档"),
    MODS("version.mods.actions", "模组管理"),
    OVERVIEW("version.overview.actions", "实例概览"),
    HOME("home.cards", "默认首页"),
    TOOLS("plugins.tools", "插件管理"),
    GAME("game.menu", "游戏内概览"),
    CRASH("crash.actions", "游戏崩溃页"),
    NAV("navigation.tabs", "顶部导航"),
    SETUP("settings.sidebar", "设置侧栏"),
    WIDGET("home.widgets", "首页组件");

    val dynamic get() = this == NAV || this == SETUP || this == WIDGET
}
internal data class PluginCommand(val id: String, val title: String, val slot: PluginSlot, val subtitle: String? = null, val triggers: Set<String> = emptySet())
internal data class StartupPrompt(val title: String, val left: String, val right: String, val count: Int)
internal data class PluginPackage(
    val id: String, val name: String, val version: String, val commands: List<PluginCommand>,
    val permissions: Set<String>, val signer: String?, val script: ByteArray, val archive: ByteArray,
    val api: Int, val settings: List<PluginItem>, val extension: ExtensionSpec, val links: List<String> = emptyList(),
    val startLink: String? = null,
    val resources: Map<String, ByteArray> = emptyMap(),
    val startupPrompt: StartupPrompt? = null
) {
    val access get() = buildList {
        startupPrompt?.let { add("打开启动器时连续显示 ${it.count} 个弹窗「${it.title}」") }
        commands.flatMap { it.triggers }.distinct().forEach {
            add("${ExtensionSpec.labels[it]}时请求打开插件页面")
        }
        if (startLink != null) add("游戏启动时请求打开网页")
        if (api >= 5) permissions.forEach { V5Access.labels[it]?.let { label -> add(label) } }
        if (api >= 4) add("本地网页与独立存储")
        if (WORLD_READ in permissions) add("存档名和修改时间")
        if (WORLD_PLAY in permissions) add("确认后启动存档")
        if (INSTANCE_READ in permissions) add("实例名称、版本和内存配置")
        if (MOD_READ in permissions) add("模组名称和启用状态")
        addAll(extension.access)
        if (CRASH_READ in permissions) add("崩溃页的脱敏诊断摘要")
    }.joinToString("、").ifEmpty { "仅插件独立存储和界面" }
}

internal object PluginPackages {
    private const val MAX_ZIP = 1024 * 1024
    private val asset = Regex("""(?:background\.js|main\.js|(?:pages|assets|libs|styles)/(?:[a-zA-Z0-9_-]+/)*[a-zA-Z0-9_-]+(?:\.[a-zA-Z0-9_-]+)*\.(?:js|css|html|png|jpg|webp|json|woff2))""")
    private val limits = mapOf("plugin.json" to 8192, "main.js" to 128 * 1024, "index.html" to 128 * 1024, "public.der" to 1024, "signature.bin" to 512)

    private fun readBounded(stream: InputStream, limit: Int): ByteArray {
        val bytes = ByteArray(limit + 1)
        var n = 0
        while (n < bytes.size) {
            val count = stream.read(bytes, n, bytes.size - n)
            if (count < 0) break
            n += count
        }
        require(n in 1..limit) { "插件文件为空或超过大小限制。" }
        return bytes.copyOf(n)
    }

    fun read(stream: InputStream): PluginPackage {
        val bytes = readBounded(stream, MAX_ZIP)
        // Nothing is extracted to disk. All accepted paths have exact names and individual limits.
        val parts = mutableMapOf<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(parts.size < 64)
                val limit = limits[entry.name] ?: if (entry.name.length <= 120 && asset.matches(entry.name)) 128 * 1024 else null
                require(limit != null && !entry.isDirectory && entry.name !in parts) { "插件包含不支持或重复的文件。" }
                parts[entry.name] = readBounded(zip, limit)
                require(parts.values.sumOf { it.size } <= MAX_ZIP)
            }
        }
        val manifest = requireNotNull(parts["plugin.json"]) { "缺少 plugin.json。" }
        val json = JsonParser.parseString(manifest.decodeToString(throwOnInvalidSequence = true)).asJsonObject
        val v5 = json["api"]?.asString in setOf("5","6","7")
        if (!v5) require(bytes.size <= 256 * 1024 && limits.keys.containsAll(parts.keys))
        val resources = if (v5) parts.filterKeys { it !in setOf("plugin.json","signature.bin","public.der") } else emptyMap()
        require(if (v5) "index.html" in parts else ("main.js" in parts) xor ("index.html" in parts)) { "插件必须有且只有一个入口文件。" }
        val script = parts.getValue(if ("index.html" in parts) "index.html" else "main.js")
        require(script.none { it == 0.toByte() }) { "插件入口文件无效。" }
        script.decodeToString(throwOnInvalidSequence = true)
        val signer = if ("public.der" in parts || "signature.bin" in parts) {
            val der = requireNotNull(parts["public.der"]) { "缺少签名公钥。" }
            val sig = requireNotNull(parts["signature.bin"]) { "缺少插件签名。" }
            val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(der)) as java.security.interfaces.RSAPublicKey
            require(key.modulus.bitLength() in 2048..4096 && Signature.getInstance("SHA256withRSA").run {
                initVerify(key)
                update(manifest)
                update(0.toByte())
                if (!v5) update(script) else for ((name, data) in resources.toSortedMap()) {
                    update(name.toByteArray())
                    update(0.toByte())
                    update(MessageDigest.getInstance("SHA-256").digest(data))
                }
                verify(sig)
            }) { "插件签名验证失败。" }
            MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }
        } else null
        fun JsonObject.text(key: String, max: Int): String {
            val value = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()
            require(value.isNotBlank() && value.length <= max && value.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }) {
                "插件字段无效 " + key
            }
            return value
        }
        val api = json.get("api")?.asString?.toIntOrNull()
        require(api != null && api in 1..7 && (api >= 5) == v5)
        val entry = if (api >= 4) "index.html" else "main.js"
        require(json.text("entry", 20) == entry && entry in parts) { "入口与插件版本不符。" }
        val links = if (api >= 4 && json.has("links")) json.getAsJsonArray("links").map {
            val link = it.asString
            val uri = java.net.URI(link)
            require(link.length <= 1024 && link.all { c -> c in '!'..'~' } &&
                uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null && uri.port in listOf(-1,443))
            link
        }.also { require(it.size <= 5) } else emptyList()
        val id = json.text("id", 64)
        require(id.matches(Regex("[a-z][a-z0-9_-]*(\\.[a-z][a-z0-9_-]*)+"))) { "插件 ID 格式错误。" }
        val permissions = json.getAsJsonArray("permissions")?.map { it.asString }?.toSet().orEmpty()
        if (api == 4) require(permissions.isEmpty() && json.keySet().all {
            it in setOf("api","entry","id","name","version","commands","permissions","links","onGameStart")
        }) { "网页插件仅支持本地界面和声明的网页链接。" }
        val startLink = if (api >= 4 && json.has("onGameStart")) {
            val index = json.get("onGameStart").asJsonPrimitive
            require(index.isNumber && index.asString.matches(Regex("[0-4]")) && index.asInt in links.indices) {
                "启动时请求打开的网页必须引用 links 中已声明的地址。"
            }
            links[index.asInt]
        } else null
        if (v5) {
            require(json.keySet().all { (api == 6 && it == "startupPrompt") || it in setOf("api","id","name","version","entry","links","onGameStart","permissions",
                "commands","settings","events","imports","provides","files","endpoint") })
            require(permissions.none { it == WORLD_PLAY || it == "worlds.backup" } || WORLD_READ in permissions)
            require(!json.has("events") && !json.has("provides") || "background.js" in resources)
            resources["background.js"]?.decodeToString(throwOnInvalidSequence = true)
            if ("http" in permissions) require(json.has("endpoint"))
        }
        val allowed = if (api == 1) setOf(WORLD_READ, WORLD_PLAY)
            else setOf(WORLD_READ, WORLD_PLAY, INSTANCE_READ, MOD_READ, CRASH_READ) + (if (v5) V5Access.labels.keys else emptySet())
        require(allowed.containsAll(permissions) && (WORLD_PLAY !in permissions || WORLD_READ in permissions)) {
            "请求了不支持的权限，或缺少 worlds.read。"
        }
        val prompt = if (api == 6 && json.has("startupPrompt")) {
            val spec = json.getAsJsonObject("startupPrompt")
            require(spec.keySet() == setOf("title", "left", "right", "count"))
            val count = spec.getAsJsonPrimitive("count")
            require(count.isNumber && count.asString.toIntOrNull() in 1..10)
            StartupPrompt(spec.text("title", 32), spec.text("left", 12), spec.text("right", 12), count.asInt)
        } else null
        val commands = requireNotNull(json.getAsJsonArray("commands")) { "缺少插件命令。" }.map {
            val c = it.asJsonObject
            val position = c.text("position", 48)
            val slot = requireNotNull(PluginSlot.entries.find { it.wire == position && (!it.dynamic || api >= 6) && (if (api == 4) it == PluginSlot.GAME || it == PluginSlot.TOOLS else v5 || api == 3 || (api == 2 && it != PluginSlot.TOOLS) || it == PluginSlot.SAVES) }) {
                "插件入口不受支持。"
            }
            val name = c.text("id", 48)
            require(name.matches(Regex("[a-zA-Z_][a-zA-Z0-9_]*"))) { "命令 ID 无效。" }
            val subtitle = if (v5 && c.has("subtitle")) {
                require(slot in setOf(PluginSlot.HOME, PluginSlot.OVERVIEW, PluginSlot.TOOLS, PluginSlot.WIDGET))
                c.text("subtitle",60)
            } else null
            val title = c.text("title", when (slot) {
                PluginSlot.NAV -> 8
                PluginSlot.SETUP -> 12
                else -> 22
            })
            val triggers = if (api == 7 && c.has("triggers")) {
                require(slot == PluginSlot.TOOLS) { "自动打开的页面需要使用插件工具入口。" }
                val names = c.getAsJsonArray("triggers").map {
                    require(it.isJsonPrimitive && it.asJsonPrimitive.isString)
                    it.asString
                }
                require(names.isNotEmpty() && names.distinct() == names &&
                    names.all { it in ExtensionSpec.labels && it != "timer.minute" }) { "无效的页面触发事件。" }
                names.toSet()
            } else emptySet()
            PluginCommand(name, title, slot, subtitle, triggers)
        }
        val triggers = commands.flatMap { it.triggers }
        require(triggers.distinct().size == triggers.size) { "每个事件只能关联一个页面。" }
        require(commands.filter { it.slot.dynamic }.distinctBy { it.slot }.size == commands.count { it.slot.dynamic }) {
            "每个插件只能提供一个顶栏入口、一个设置入口和一个首页组件。"
        }
        require(commands.size in (if (prompt == null) 1 else 0)..(if (v5) 12 else 5) && commands.distinctBy { it.id }.size == commands.size) { "命令数量超限或 ID 重复。" }
        require(CRASH_READ !in permissions || commands.any { it.slot == PluginSlot.CRASH }) { "读取诊断摘要需要崩溃页入口。" }
        val settings = if (api >= 2 && json.has("settings")) PluginForms.parse(json["settings"], settings = true) else emptyList()
        return PluginPackage(id, json.text("name", 32), json.text("version", 20), commands, permissions, signer, script, bytes, api, settings, if (api == 3 || v5) ExtensionSpec.parse(json) else ExtensionSpec(), links, startLink, resources, prompt)
    }
}

/** Package replacement and permission checks are serialized with state commits. */
internal class PluginStore(context: Context) {
    private val app = context.applicationContext
    private val dir = File(app.filesDir, "zplugins")
    private val prefs = app.getSharedPreferences("zplugin-settings", 0)
    private fun file(id: String) = File(dir, id + ".zplug")
    private fun read(id: String) = file(id).inputStream().use(PluginPackages::read).also { check(it.id == id) }
    val developer get() = prefs.getBoolean("developer", false)
    val enabled get() = prefs.getBoolean("enabled", true)
    fun active(p: PluginPackage) = enabled && (developer || p.signer != null) && prefs.getBoolean("on/" + p.id, false)
    fun problem(p: PluginPackage) = prefs.getString("error/" + p.id, null)
    fun settings(enabled: Boolean = this.enabled, developer: Boolean = this.developer) = synchronized(lock) {
        prefs.edit().putBoolean("enabled", enabled).putBoolean("developer", developer).apply()
        PluginSlots.refresh()
    }
    fun list(): List<PluginPackage> = synchronized(lock) {
        dir.listFiles().orEmpty().filter { it.name.endsWith(".zplug") }.sortedBy { it.name }.mapNotNull {
            try { read(it.nameWithoutExtension) } catch (_: Exception) { null }
        }
    }
    fun subscribed(kind: String) = synchronized(lock) {
        if (!enabled) return@synchronized emptyList<PluginPackage>()
        prefs.all.entries.asSequence().filter { (k,v) ->
            k.startsWith("events/") && v is Set<*> && kind in v
        }.map { it.key.removePrefix("events/") }.sorted()
            .mapNotNull { id -> runCatching { read(id) }.getOrNull() }
            .filter { kind in it.extension.events && active(it) }.toList()
    }

    fun pagesFor(event: String): List<EventPage> = synchronized(lock) {
        if (!enabled) return@synchronized emptyList()
        prefs.all.filter { (key, value) ->
            key.startsWith("page-events/") && value is Set<*> && event in value
        }.keys.sorted().mapNotNull { key ->
            val id = key.removePrefix("page-events/")
            val plugin = try { read(id) } catch (_: Exception) { return@mapNotNull null }
            if (!active(plugin)) return@mapNotNull null
            val command = plugin.commands.singleOrNull { event in it.triggers } ?: return@mapNotNull null
            EventPage(plugin.id + "/" + command.id, plugin.webDigest(), event)
        }
    }

    fun startupPlugin(): PluginPackage? = synchronized(lock) {
        if (!enabled) return@synchronized null
        list().firstOrNull { it.startLink != null && active(it) }
    }

    fun commands(slot: PluginSlot): List<Pair<PluginPackage, PluginCommand>> =
        if (!enabled) emptyList() else list().filter(::active).flatMap { p ->
            p.commands.filter { it.slot == slot && visible(p,it) }.map { p to it }
        }

    fun allowedSlot(p: PluginPackage, c: PluginCommand) =
        prefs.getBoolean("slot-user/" + c.id + "/" + p.id, true)

    fun visible(p: PluginPackage, c: PluginCommand) = !c.slot.dynamic ||
        (allowedSlot(p,c) && prefs.getBoolean("slot-show/" + c.id + "/" + p.id,true))

    fun allowSlot(p: PluginPackage, c: PluginCommand, value: Boolean) = synchronized(lock) {
        require(c in p.commands && c.slot.dynamic)
        prefs.edit().putBoolean("slot-user/" + c.id + "/" + p.id,value).apply()
        PluginSlots.refresh()
    }

    fun summary(p: PluginPackage, c: PluginCommand) =
        prefs.getString("slot-text/" + c.id + "/" + p.id, c.subtitle).orEmpty()

    fun updateSlot(p: PluginPackage, id: String, shown: Boolean?, text: String?) = synchronized(lock) {
        verify(p)
        val c = p.commands.single { it.id == id && it.slot.dynamic }
        require(shown != null || text != null)
        val edit = prefs.edit()
        if (shown != null) edit.putBoolean("slot-show/" + id + "/" + p.id,shown)
        if (text != null) {
            require(c.slot == PluginSlot.WIDGET && text.length <= 160 &&
                text.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' })
            edit.putString("slot-text/" + id + "/" + p.id,text)
        }
        edit.apply()
        PluginSlots.refresh()
    }

    fun install(p: PluginPackage) = synchronized(lock) {
        require(developer || p.signer != null) { "未签名插件只能在开发者模式中导入。" }
        val target = file(p.id)
        if (target.exists()) {
            require(read(p.id).signer == p.signer) { "同名插件签名不同，已保留原插件。" }
        } else require(list().size < 24) { "最多安装 24 个插件。" }
        dir.mkdirs()
        val temp = File.createTempFile("install-", ".part", dir)
        try {
            temp.outputStream().use { output -> output.write(p.archive); output.fd.sync() }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
        prefs.edit().remove("error/" + p.id).remove("export/" + p.id).remove("trace/" + p.id).apply()
        prefs.edit().putStringSet("events/" + p.id, p.extension.events)
            .putStringSet("page-events/" + p.id, p.commands.flatMap { it.triggers }.toSet()).apply()
        toggle(p, true)
    }
    fun toggle(p: PluginPackage, value: Boolean) = synchronized(lock) {
        require(!value || p.signer != null || developer) { "请先开启开发者模式。" }
        prefs.edit().putBoolean("on/" + p.id, value).remove("fail/" + p.id).apply()
        PluginSlots.refresh()
    }
    fun remove(p: PluginPackage) = synchronized(lock) {
        Files.deleteIfExists(file(p.id).toPath())
        val edit = prefs.edit()
        prefs.all.keys.filter { it.endsWith("/" + p.id) }.forEach { edit.remove(it) }
        edit.apply()
        PluginSlots.refresh()
    }
    fun verify(p: PluginPackage) = synchronized(lock) {
        check(active(p) && read(p.id).archive.contentEquals(p.archive)) { "插件已变更或停用，请重新打开。" }
    }
    private fun stateKey(p: PluginPackage, profile: String) = "state/" + profile + "/" + p.id
    fun state(p: PluginPackage, profile: String) = prefs.getString(stateKey(p, profile), "{}") ?: "{}"
    fun options(p: PluginPackage): JsonObject {
        val saved = JsonParser.parseString(prefs.getString("options/" + p.id, "{}")).asJsonObject
        return PluginForms.values(p.settings, saved)
    }
    fun saveOptions(p: PluginPackage, values: JsonObject) = synchronized(lock) {
        verify(p)
        prefs.edit().putString("options/" + p.id, PluginForms.values(p.settings, values).toString()).apply()
    }
    fun granted(p: PluginPackage) = p.permissions - prefs.getStringSet("blocked/" + p.id, emptySet()).orEmpty()
    fun grant(p: PluginPackage, key: String, enabled: Boolean) = synchronized(lock) {
        require(p.api >= 5 && key in p.permissions)
        val name = "blocked/" + p.id
        val old = prefs.getStringSet(name,emptySet()).orEmpty()
        prefs.edit().putStringSet(name,if (enabled) old - key else old + key).apply()
    }

    fun database(p: PluginPackage, key: String, value: com.google.gson.JsonElement?): com.google.gson.JsonElement = synchronized(lock) {
        verify(p)
        require(key.matches(Regex("[a-zA-Z0-9_.-]{1,64}")))
        val name = "database/" + p.id
        val db = JsonParser.parseString(prefs.getString(name,"{}")).asJsonObject
        if (value != null) {
            if (value.isJsonNull) db.remove(key) else db.add(key,value)
            val text = db.toString()
            require(text.toByteArray().size <= 256 * 1024 && db.size() <= 512)
            prefs.edit().putString(name,text).apply()
        }
        db[key] ?: com.google.gson.JsonNull.INSTANCE
    }

    fun shared(p: PluginPackage) = prefs.getString("shared/" + p.id, "{}") ?: "{}"
    fun exported(p: PluginPackage) = prefs.getString("export/" + p.id, null)
    fun trace(p: PluginPackage) = prefs.getString("trace/" + p.id, null)
    fun commit(p: PluginPackage, profile: String, json: String, extra: ExtensionResult? = null) = synchronized(lock) {
        verify(p)
        require(json.toByteArray().size <= 16384) { "插件数据超过 16 KiB。" }
        prefs.edit().putString(stateKey(p, profile), json).apply {
            if (extra != null) {
                putString("shared/" + p.id, extra.shared)
                extra.exported?.let { putString("export/" + p.id, it) }
                if (developer) putString("trace/" + p.id, extra.trace)
            }
        }.remove("fail/" + p.id).remove("error/" + p.id).apply()
    }
    fun failed(p: PluginPackage, reason: String) = synchronized(lock) {
        if (!active(p) || !runCatching { read(p.id).archive.contentEquals(p.archive) }.getOrDefault(false)) return@synchronized
        val count = prefs.getInt("fail/" + p.id, 0) + 1
        val edit = prefs.edit().putString("error/" + p.id, reason.take(180)).putInt("fail/" + p.id, count)
        if (count >= 3) edit.putBoolean("on/" + p.id, false)
        edit.apply()
        if (count >= 3) PluginSlots.refresh()
    }
    private companion object { val lock = Any() }
}

