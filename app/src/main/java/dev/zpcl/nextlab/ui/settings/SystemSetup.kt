/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「设置 → 其他」的数据：下载源、最大线程数、社区资源默认搜索平台、游戏内悬浮窗与调试选项。
 *
 * 存成 JSON 文件而不是 SharedPreferences：游戏页在 `:game` 进程，
 * SharedPreferences 的进程内缓存不会感知主进程的修改，文件每次进游戏或恢复前台都会重读。
 */
package dev.zpcl.nextlab

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File

internal enum class MirrorSource(val label: String) {
    AUTO("自动"),
    OFFICIAL("尽量使用官方源"),
    MIRROR("尽量使用镜像源");

    fun toDownloadSource(): DownloadSource = when (this) {
        AUTO -> DownloadSource.Auto
        OFFICIAL -> DownloadSource.Official
        MIRROR -> DownloadSource.Mirror
    }

    fun toVanillaLoaderSource(): VanillaLoaderSource = when (this) {
        AUTO -> VanillaLoaderSource.Auto
        OFFICIAL -> VanillaLoaderSource.Official
        MIRROR -> VanillaLoaderSource.Mirror
    }

    fun toResourceMirror(): ResourceMirror = when (this) {
        AUTO -> ResourceMirror.AUTO
        OFFICIAL -> ResourceMirror.OFFICIAL
        MIRROR -> ResourceMirror.MCIM
    }
}

internal enum class ActionMenuSide(val label: String) {
    START("阅读方向起始侧"),
    END("阅读方向末尾侧"),
}

internal data class SystemSetup(
    val gameDownloadSource: MirrorSource = MirrorSource.AUTO,
    val assetPlatformSource: MirrorSource = MirrorSource.OFFICIAL,
    val downloadThreads: Int = 32,
    val searchModPlatform: ResourcePlatform = ResourcePlatform.MODRINTH,
    val searchModpackPlatform: ResourcePlatform = ResourcePlatform.MODRINTH,
    val searchResourcePackPlatform: ResourcePlatform = ResourcePlatform.CURSEFORGE,
    val searchShadersPlatform: ResourcePlatform = ResourcePlatform.CURSEFORGE,
    val javaHighRefresh: Boolean = false,
    val showFps: Boolean = true,
    val showMemory: Boolean = false,
    val showMenuBall: Boolean = true,
    val menuBallOpacity: Int = 100,
    val actionMenuSide: ActionMenuSide = ActionMenuSide.END,
    val autoExpandTaskMenu: Boolean = true,
) {
    fun searchPlatformFor(category: CatalogCategory): ResourcePlatform = when (category) {
        CatalogCategory.MOD -> searchModPlatform
        CatalogCategory.MODPACK -> searchModpackPlatform
        CatalogCategory.RESOURCE_PACK -> searchResourcePackPlatform
        CatalogCategory.SHADER -> searchShadersPlatform
        CatalogCategory.WORLD -> ResourcePlatform.CURSEFORGE
    }

    fun toJson(): String = JSONObject().apply {
        put("v", VERSION)
        put("gameDownloadSource", gameDownloadSource.name)
        put("assetPlatformSource", assetPlatformSource.name)
        put("downloadThreads", downloadThreads.coerceIn(MIN_THREADS, MAX_THREADS))
        put("searchModPlatform", searchModPlatform.name)
        put("searchModpackPlatform", searchModpackPlatform.name)
        put("searchResourcePackPlatform", searchResourcePackPlatform.name)
        put("searchShadersPlatform", searchShadersPlatform.name)
        put("javaHighRefresh", javaHighRefresh)
        put("showFps", showFps)
        put("showMemory", showMemory)
        put("showMenuBall", showMenuBall)
        put("menuBallOpacity", menuBallOpacity.coerceIn(MIN_BALL_OPACITY, MAX_BALL_OPACITY))
        put("actionMenuSide", actionMenuSide.name)
        put("autoExpandTaskMenu", autoExpandTaskMenu)
    }.toString()

    companion object {
        private const val VERSION = 1
        const val MIN_THREADS = 1
        const val MAX_THREADS = 128
        const val MIN_BALL_OPACITY = 20
        const val MAX_BALL_OPACITY = 100

        /** 主进程内响应式快照，供 Compose 界面即时读取。 */
        var current by mutableStateOf(SystemSetup())
            private set
        @Volatile private var loaded = false

        fun file(ctx: Context) = File(ctx.filesDir, "system_setup.json")

        fun ensureLoaded(ctx: Context): SystemSetup = if (loaded) current else read(ctx)

        fun read(ctx: Context): SystemSetup {
            val d = SystemSetup()
            val o = runCatching { JSONObject(file(ctx).readText()) }.getOrNull()
            val parsed = if (o == null) d else SystemSetup(
                gameDownloadSource = runCatching { MirrorSource.valueOf(o.optString("gameDownloadSource")) }.getOrDefault(d.gameDownloadSource),
                assetPlatformSource = runCatching { MirrorSource.valueOf(o.optString("assetPlatformSource")) }.getOrDefault(d.assetPlatformSource),
                downloadThreads = o.optInt("downloadThreads", d.downloadThreads).coerceIn(MIN_THREADS, MAX_THREADS),
                searchModPlatform = runCatching { ResourcePlatform.valueOf(o.optString("searchModPlatform")) }.getOrDefault(d.searchModPlatform),
                searchModpackPlatform = runCatching { ResourcePlatform.valueOf(o.optString("searchModpackPlatform")) }.getOrDefault(d.searchModpackPlatform),
                searchResourcePackPlatform = runCatching { ResourcePlatform.valueOf(o.optString("searchResourcePackPlatform")) }.getOrDefault(d.searchResourcePackPlatform),
                searchShadersPlatform = runCatching { ResourcePlatform.valueOf(o.optString("searchShadersPlatform")) }.getOrDefault(d.searchShadersPlatform),
                javaHighRefresh = o.optBoolean("javaHighRefresh", d.javaHighRefresh),
                showFps = o.optBoolean("showFps", d.showFps),
                showMemory = o.optBoolean("showMemory", d.showMemory),
                showMenuBall = o.optBoolean("showMenuBall", d.showMenuBall),
                menuBallOpacity = o.optInt("menuBallOpacity", d.menuBallOpacity).coerceIn(MIN_BALL_OPACITY, MAX_BALL_OPACITY),
                actionMenuSide = runCatching { ActionMenuSide.valueOf(o.optString("actionMenuSide")) }.getOrDefault(d.actionMenuSide),
                autoExpandTaskMenu = o.optBoolean("autoExpandTaskMenu", d.autoExpandTaskMenu),
            )
            current = parsed
            loaded = true
            GameDownloader.defaultParallel = parsed.downloadThreads
            return parsed
        }

        fun write(ctx: Context, s: SystemSetup) {
            val normalized = s.copy(
                downloadThreads = s.downloadThreads.coerceIn(MIN_THREADS, MAX_THREADS),
                menuBallOpacity = s.menuBallOpacity.coerceIn(MIN_BALL_OPACITY, MAX_BALL_OPACITY),
            )
            current = normalized
            loaded = true
            GameDownloader.defaultParallel = normalized.downloadThreads
            val f = file(ctx)
            val tmp = File(f.parentFile, f.name + ".tmp")
            runCatching {
                tmp.writeText(normalized.toJson())
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            }
        }
    }
}
