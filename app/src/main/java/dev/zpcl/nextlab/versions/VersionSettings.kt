/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 版本独立设置：按版本 ID 保存，启动时叠加在「设置 → 启动」的全局设置之上。
 */
package dev.zpcl.nextlab

import android.content.Context
import com.google.gson.JsonObject
import java.io.File

internal enum class Tri(val label: String) { FOLLOW("跟随全局设置"), ON("启用"), OFF("禁用") }
internal enum class LoginRule(val label: String) {
    BOTH("正版登录或离线登录"), MICROSOFT_ONLY("仅正版登录"), OFFLINE_ONLY("仅离线登录"),
    UNIFIED_PASSPORT("第三方登录：统一通行证"), AUTHLIB("第三方登录：Authlib Injector 或 LittleSkin");
    val thirdParty: Boolean get() = this == UNIFIED_PASSPORT || this == AUTHLIB
}

/** ZPCL「设置为 LittleSkin」填入的三项（LittleSkin 公开的 Yggdrasil 地址）。 */
internal const val LITTLESKIN_AUTH_SERVER = "https://littleskin.cn/api/yggdrasil"
internal const val LITTLESKIN_REGISTER_URL = "https://littleskin.cn/auth/register"
internal const val LITTLESKIN_SERVER_NAME = "LittleSkin"
/** 概览页「图标」选项，顺序与 ZPCL（GPL-3.0）的 PageInstanceOverall 一致；素材为 PCL 方块图标。 */
internal enum class VersionIcon(val label: String) {
    AUTO("自动"), COBBLESTONE("圆石"), COMMAND("命令方块"), GOLD("金块"), GRASS("草方块"), PATH("土径"),
    ANVIL("铁砧"), REDSTONE("红石块"), LAMP("红石灯（开）"), EGG("鸡蛋"), FABRIC("布料（Fabric）"), NEOFORGE("狐狸（NeoForge）")
}
/** 概览页「分类」选项（ZPCL PageInstanceOverall 同款）。 */
internal enum class VersionCategory(val label: String) {
    AUTO("自动"), HIDDEN("从版本列表中隐藏"), MODDABLE("可安装 Mod 的版本"), REGULAR("常规版本"), RARE("不常用版本"), APRIL("愚人节版本")
}

internal data class VersionOptions(
    val isolation: Tri = Tri.FOLLOW,
    val customInfo: String = "",
    val java: String = "",
    val skipCheck: Tri = Tri.FOLLOW,
    val login: LoginRule = LoginRule.BOTH,
    val autoServer: String = "",
    val jvmArgs: String = "",
    val gameArgs: String = "",
    val icon: VersionIcon = VersionIcon.AUTO,
    val category: VersionCategory = VersionCategory.AUTO,
    val favorite: Boolean = false,
    val description: String = "",
    val launchCount: Int = 0,
    /** 第三方登录：认证服务器（统一通行证时为服务器 ID）/ 注册链接 / 服务器名称。 */
    val authServer: String = "",
    val authRegister: String = "",
    val authName: String = "",
    /** 渲染器 / 驱动 / 图形 API 的枚举名；空串 = 跟随全局。 */
    val renderer: String = "",
    val vulkanDriver: String = "",
    val graphicsApi: String = "",
    /** 版本独立控制布局文件名；空串 = 跟随全局。 */
    val controlLayout: String = "",
    /** 自定义游戏路径：相对游戏目录的子文件夹；空串 = 跟随全局。 */
    val gamePath: String = "",
) {
    /** 叠加到全局设置：独立项非空/非跟随时覆盖，JVM 与游戏参数追加在全局之后。 */
    fun applyTo(global: LaunchOptions): LaunchOptions = global.copy(
        isolation = when (isolation) { Tri.FOLLOW -> global.isolation; Tri.ON -> true; Tri.OFF -> false },
        customInfo = customInfo.trim().ifEmpty { global.customInfo },
        skipCheck = when (skipCheck) { Tri.FOLLOW -> global.skipCheck; Tri.ON -> true; Tri.OFF -> false },
        jvmArgs = listOf(global.jvmArgs, jvmArgs).filter { it.isNotBlank() }.joinToString(" "),
        gameArgs = (listOf(global.gameArgs, gameArgs) + serverArgs(autoServer)).filter { it.isNotBlank() }.joinToString(" "),
        renderer = Renderer.entries.firstOrNull { it.name == renderer } ?: global.renderer,
        vulkanDriver = VulkanDriver.entries.firstOrNull { it.name == vulkanDriver } ?: global.vulkanDriver,
        graphicsApi = GraphicsApi.entries.firstOrNull { it.name == graphicsApi } ?: global.graphicsApi,
        gamePath = gamePath.trim().takeIf { validGamePath(it) } ?: global.gamePath,
    )

    companion object {
        private val serverPattern = Regex("[A-Za-z0-9.-]{1,253}(:[0-9]{1,5})?")
        private val gamePathPattern = Regex("[A-Za-z0-9._ -]{1,64}(/[A-Za-z0-9._ -]{1,64}){0,7}")

        /** 只接受游戏目录下的相对子路径（应用私有目录外的路径在 Android 上通常不可写）。 */
        fun validGamePath(raw: String): Boolean {
            val s = raw.trim().trimEnd('/')
            return s.isEmpty() || gamePathPattern.matches(s) && s.split('/').none { it.isBlank() || it.trim() == "." || it.trim() == ".." }
        }

        fun validServer(raw: String) = raw.isBlank() || serverPattern.matches(raw.trim()) &&
            (raw.substringAfter(':', "25565").toIntOrNull() ?: 0) in 1..65535

        /**
         * 自动进入服务器：1.20+ 用 --quickPlayMultiplayer，旧版用 --server/--port。
         * 原版启动参数解析允许未知选项，两组同时给不会报错。
         */
        fun serverArgs(raw: String): List<String> {
            val s = raw.trim()
            if (s.isEmpty() || !validServer(s)) return emptyList()
            val host = s.substringBefore(':')
            val port = s.substringAfter(':', "25565")
            return listOf("--quickPlayMultiplayer $host:$port", "--server $host --port $port")
        }
    }
}

internal object VersionSettings {
    private fun prefs(context: Context, id: String) =
        context.getSharedPreferences("version_" + id.replace(Regex("[^A-Za-z0-9._+-]"), "_"), Context.MODE_PRIVATE)

    fun read(context: Context, id: String): VersionOptions {
        val p = prefs(context, id)
        val d = VersionOptions()
        fun <E : Enum<E>> enum(key: String, values: List<E>, fallback: E) =
            values.firstOrNull { it.name == p.getString(key, null) } ?: fallback
        return VersionOptions(
            isolation = enum("isolation", Tri.entries, d.isolation),
            customInfo = p.getString("custom_info", "") ?: "",
            java = p.getString("java", "") ?: "",
            skipCheck = enum("skip_check", Tri.entries, d.skipCheck),
            login = enum("login", LoginRule.entries, d.login),
            autoServer = p.getString("auto_server", "") ?: "",
            jvmArgs = p.getString("jvm_args", "") ?: "",
            gameArgs = p.getString("game_args", "") ?: "",
            icon = enum("icon", VersionIcon.entries, d.icon),
            category = enum("category", VersionCategory.entries, d.category),
            favorite = p.getBoolean("favorite", false),
            description = p.getString("description", "") ?: "",
            launchCount = p.getInt("launch_count", 0),
            authServer = p.getString("auth_server", "") ?: "",
            authRegister = p.getString("auth_register", "") ?: "",
            authName = p.getString("auth_name", "") ?: "",
            renderer = (p.getString("renderer", "") ?: "").let { if (it == Renderer.LEGACY_MG_GL40) Renderer.MOBILEGLUES.name else it },
            vulkanDriver = p.getString("vulkan_driver", "") ?: "",
            graphicsApi = p.getString("graphics_api", "") ?: "",
            controlLayout = p.getString("control_layout", "") ?: "",
            gamePath = p.getString("game_path", "") ?: "",
        )
    }

    fun write(context: Context, id: String, o: VersionOptions) {
        prefs(context, id).edit()
            .putString("isolation", o.isolation.name).putString("custom_info", o.customInfo)
            .putString("java", o.java).putString("skip_check", o.skipCheck.name)
            .putString("login", o.login.name).putString("auto_server", o.autoServer.trim())
            .putString("jvm_args", o.jvmArgs).putString("game_args", o.gameArgs)
            .putString("icon", o.icon.name).putString("category", o.category.name)
            .putBoolean("favorite", o.favorite).putString("description", o.description)
            .putInt("launch_count", o.launchCount)
            .putString("auth_server", o.authServer.trim()).putString("auth_register", o.authRegister.trim())
            .putString("auth_name", o.authName.trim()).putString("renderer", o.renderer)
            .putString("vulkan_driver", o.vulkanDriver).putString("graphics_api", o.graphicsApi)
            .putString("control_layout", o.controlLayout)
            .putString("game_path", o.gamePath.trim()).apply()
    }

    fun countLaunch(context: Context, id: String) {
        val p = prefs(context, id)
        p.edit().putInt("launch_count", p.getInt("launch_count", 0) + 1).apply()
    }

    fun reset(context: Context, id: String) { prefs(context, id).edit().clear().apply() }
}

/** 已安装版本的概要：游戏版本与加载器，读自 versions/<id>/<id>.json。 */
internal data class InstalledInfo(val id: String, val installed: Boolean, val gameVersion: String?, val loader: String?, val loaderVersion: String?) {
    val moddable: Boolean get() = loader != null && loader != "OptiFine"
    /** 形如「26.2, Fabric - 0.20.1」。 */
    val summary: String get() = when {
        id == RustGame.VERSION -> if (installed) "特殊版本 · Rust · ARM64" else "Rust · 需要补齐资源"
        !installed -> "未安装"
        loader != null -> "${gameVersion ?: id}, $loader" + (loaderVersion?.let { " - $it" } ?: "")
        else -> gameVersion ?: id
    }

    companion object {
        private val loaders = listOf(
            "com.cleanroommc:cleanroom:" to "Cleanroom", "com.mumfrey:liteloader:" to "LiteLoader",
            "net.legacyfabric:fabric-loader:" to "Fabric", "babric:fabric-loader:" to "Fabric",
            "net.fabricmc:fabric-loader:" to "Fabric", "org.quiltmc:quilt-loader:" to "Quilt",
            "net.neoforged:neoforge:" to "NeoForge", "net.minecraftforge:forge:" to "Forge",
            "net.minecraftforge:fmlloader:" to "Forge", "optifine:OptiFine:" to "OptiFine",
        )

        fun read(root: File, id: String): InstalledInfo {
            if (!GameLayout.installed(root, id)) return InstalledInfo(id, false, null, null, null)
            return runCatching {
                val json = GameLayout.readJson(GameLayout.versionJson(root, id))
                val game = json.get("inheritsFrom")?.asString ?: clientVersion(json) ?: id
                val (loader, version) = detect(json)
                InstalledInfo(id, true, game, loader, version)
            }.getOrElse { InstalledInfo(id, true, null, null, null) }
        }

        private fun clientVersion(json: JsonObject): String? =
            json.getAsJsonObject("patches")?.get("game")?.asString ?: json.get("id")?.asString

        internal fun detect(json: JsonObject): Pair<String?, String?> {
            val libs = json.getAsJsonArray("libraries") ?: return null to null
            var optiFine: String? = null
            for (lib in libs) {
                val name = lib.asJsonObject.get("name")?.asString ?: continue
                for ((prefix, label) in loaders) if (name.startsWith(prefix)) {
                    val v = name.removePrefix(prefix).substringBefore(':')
                    if (label == "OptiFine") {
                        optiFine = v
                        continue
                    }
                    // Forge 的版本号形如 1.20.1-47.2.0，只留加载器部分
                    return label to (if (label == "Forge" && '-' in v) v.substringAfter('-') else v)
                }
            }
            return if (optiFine != null) "OptiFine" to optiFine else null to null
        }
    }
}
