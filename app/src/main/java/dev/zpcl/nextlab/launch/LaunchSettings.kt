package dev.zpcl.nextlab

import android.app.ActivityManager
import android.content.Context
import java.io.File

/**
 * 「设置 → 启动」里的渲染器。[library] 是交给 LWJGL 的 GL 实现（`-Dorg.lwjgl.opengl.libname`），
 * [egl] 非空时 gl_bridge 改从该库取 EGL（MobileGlues 自带 EGL 层）。只有随包且图形桥支持的才可选。
 */
internal enum class Renderer(
    val label: String,
    val library: String,
    val es3: Boolean,
    val egl: Boolean = false,
) {
    KRYPTON("Krypton Wrapper", "libng_gl4es.so", es3 = true),
    GL4ES("GL4ES", GameLaunch.GL_LIBRARY, es3 = false),
    KOPPER_ZINK("Kopper Zink", "libglxshim.so", es3 = true),
    MOBILEGLUES("MobileGlues", "libmobileglues.so", es3 = true, egl = true),
    MOBILEGL("MobileGL", "libMobileGL.so", es3 = true, egl = true),
    VIRGL("VirGLRenderer", "libOSMesa_2121.so", es3 = false),
    FREEDRENO("Freedreno (Adreno)", "libOSMesa_8.so", es3 = false),
    PANFROST("Panfrost (Mali)", "libOSMesa_2300d.so", es3 = false);

    val libraries: List<String> get() = when (this) {
        KOPPER_ZINK -> listOf("libglapi.so", "libcutils.so", "libEGL_mesa.so", "libzink_dri.so", library)
        VIRGL -> listOf(library, "libvirgl_test_server.so")
        else -> listOf(library)
    }

    fun bundled(nativeDir: File): Boolean = unavailableReason(nativeDir) == null

    fun unavailableReason(nativeDir: File): String? =
        libraries.firstOrNull { !File(nativeDir, it).isFile || File(nativeDir, it).length() == 0L }
            ?.let { "$label 的原生库（$it）没有随包或已损坏，请重新安装启动器。" }

    fun mesaEnvironment(nativeDir: File, cache: File): Map<String, String> {
        val driver = when (this) {
            KOPPER_ZINK -> "zink"
            FREEDRENO -> "freedreno"
            PANFROST -> "panfrost"
            VIRGL -> "virpipe"
            else -> return emptyMap()
        }
        val env = mutableMapOf("GALLIUM_DRIVER" to driver, "MESA_SHADER_CACHE_DIR" to cache.path)
        if (this == KOPPER_ZINK) {
            val eglPath = File(nativeDir, "libEGL_mesa.so").path
            env["POJAVEXEC_EGL"] = eglPath
            env["LIBEGL_NAME"] = eglPath
            env["SDL_EGL_LIBRARY"] = eglPath
            env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
            env["LIBGL_DRIVERS_PATH"] = nativeDir.path
            env["MESA_ANDROID_NO_KMS_SWRAST"] = "1"
        } else {
            env["ZPCL_OSMESA"] = driver
            when (this) {
                FREEDRENO -> env["MESA_LOADER_DRIVER_OVERRIDE"] = "kgsl"
                PANFROST -> env["MESA_DISK_CACHE_SINGLE_FILE"] = "1"
                VIRGL -> {
                    env["VTEST_SOCKET_NAME"] = File(cache, ".zpcl-virgl").path
                    env["OSMESA_NO_FLUSH_FRONTBUFFER"] = "1"
                    env["MESA_GL_VERSION_OVERRIDE"] = "4.3"
                    env["MESA_GLSL_VERSION_OVERRIDE"] = "430"
                }
                else -> Unit
            }
        }
        return env
    }

    companion object {
        val DEFAULT = GL4ES
        /** 0.18 及以前的「MobileGlues (OpenGL 4.0)」是单独一项，现在并入 MobileGlues + [LaunchOptions.mobileGluesGl40]。 */
        const val LEGACY_MG_GL40 = "MOBILEGLUES_GL40"
        fun byName(name: String?): Renderer =
            if (name == LEGACY_MG_GL40) MOBILEGLUES else entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

internal enum class ResolutionRule(val label: String) { SCREEN_PERCENT("按屏幕百分比缩放"), NATIVE("始终使用屏幕原生分辨率") }
internal enum class AudioBuffer(val label: String, val period: Int, val periods: Int) {
    LOW("低延迟", 512, 2), BALANCED("均衡", 1024, 3), STABLE("稳定（防爆音）", 2048, 4)
}
internal enum class VulkanDriver(val label: String) { TURNIP("Turnip"), SYSTEM("系统驱动") }
internal enum class GraphicsApi(val label: String) { FOLLOW("跟随游戏设定"), OPENGL("OpenGL") }

/** 启动设置的一份快照；[LaunchSettings] 负责读写。 */
internal data class LaunchOptions(
    val isolation: Boolean = true,
    val customInfo: String = DEFAULT_INFO,
    val skipCheck: Boolean = false,
    val fullscreen: Boolean = true,
    val sustainedPerformance: Boolean = false,
    val renderer: Renderer = Renderer.DEFAULT,
    val vulkanDriver: VulkanDriver = VulkanDriver.TURNIP,
    val graphicsApi: GraphicsApi = GraphicsApi.FOLLOW,
    val resolutionRule: ResolutionRule = ResolutionRule.SCREEN_PERCENT,
    val resolutionPercent: Int = 100,
    val shaderLog: Boolean = false,
    val zinkVsync: Boolean = false,
    val systemVulkan: Boolean = false,
    val audio: AudioBuffer = AudioBuffer.BALANCED,
    val autoMemory: Boolean = true,
    val memoryMiB: Int = 2048,
    val jvmArgs: String = "",
    val gameArgs: String = "",
    /** 版本级「自定义游戏路径」：相对游戏目录；空串表示按隔离规则。全局设置不写它。 */
    val gamePath: String = "",
    /** MobileGlues 把 OpenGL 版本报成 4.0（customGLVersion = 40），需要 Minecraft 1.17+。 */
    val mobileGluesGl40: Boolean = false,
) {
    /** 实际用于渲染的缩放比例（0.25–1）。 */
    val scale: Float get() = if (resolutionRule == ResolutionRule.NATIVE) 1f else resolutionPercent.coerceIn(25, 100) / 100f

    companion object {
        const val DEFAULT_INFO = "ZPCL Next"
    }
}

internal object LaunchSettings {
    private const val PREFS = "launch_settings"

    fun read(context: Context): LaunchOptions {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val d = LaunchOptions()
        fun <E : Enum<E>> enum(key: String, values: Array<E>, fallback: E) =
            values.firstOrNull { it.name == p.getString(key, null) } ?: fallback
        return LaunchOptions(
            isolation = p.getBoolean("isolation", d.isolation),
            customInfo = p.getString("custom_info", d.customInfo) ?: d.customInfo,
            skipCheck = p.getBoolean("skip_check", d.skipCheck),
            fullscreen = p.getBoolean("fullscreen", d.fullscreen),
            sustainedPerformance = p.getBoolean("sustained", d.sustainedPerformance),
            renderer = Renderer.byName(p.getString("renderer", null)),
            vulkanDriver = enum("vulkan_driver", VulkanDriver.entries.toTypedArray(), d.vulkanDriver),
            graphicsApi = enum("graphics_api", GraphicsApi.entries.toTypedArray(), d.graphicsApi),
            resolutionRule = enum("resolution_rule", ResolutionRule.entries.toTypedArray(), d.resolutionRule),
            resolutionPercent = p.getInt("resolution_percent", d.resolutionPercent).coerceIn(25, 100),
            shaderLog = p.getBoolean("shader_log", d.shaderLog),
            zinkVsync = p.getBoolean("zink_vsync", d.zinkVsync),
            systemVulkan = p.getBoolean("system_vulkan", d.systemVulkan),
            audio = enum("audio", AudioBuffer.entries.toTypedArray(), d.audio),
            autoMemory = p.getBoolean("auto_memory", d.autoMemory),
            memoryMiB = p.getInt("memory", d.memoryMiB).coerceIn(MIN_MEMORY, 16384),
            jvmArgs = p.getString("jvm_args", "") ?: "",
            gameArgs = p.getString("game_args", "") ?: "",
            mobileGluesGl40 = p.getBoolean("mg_gl40", p.getString("renderer", null) == Renderer.LEGACY_MG_GL40),
        )
    }

    fun write(context: Context, o: LaunchOptions) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("isolation", o.isolation)
            .putString("custom_info", o.customInfo)
            .putBoolean("skip_check", o.skipCheck)
            .putBoolean("fullscreen", o.fullscreen)
            .putBoolean("sustained", o.sustainedPerformance)
            .putString("renderer", o.renderer.name)
            .putBoolean("mg_gl40", o.mobileGluesGl40)
            .putString("vulkan_driver", o.vulkanDriver.name)
            .putString("graphics_api", o.graphicsApi.name)
            .putString("resolution_rule", o.resolutionRule.name)
            .putInt("resolution_percent", o.resolutionPercent.coerceIn(25, 100))
            .putBoolean("shader_log", o.shaderLog)
            .putBoolean("zink_vsync", o.zinkVsync)
            .putBoolean("system_vulkan", o.systemVulkan)
            .putString("audio", o.audio.name)
            .putBoolean("auto_memory", o.autoMemory)
            .putInt("memory", o.memoryMiB.coerceIn(MIN_MEMORY, 16384))
            .putString("jvm_args", o.jvmArgs)
            .putString("game_args", o.gameArgs)
            .apply()
    }

    const val MIN_MEMORY = 512

    data class Ram(val totalMiB: Int, val usedMiB: Int)

    fun ram(context: Context): Ram {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
        val total = (info.totalMem shr 20).toInt().coerceAtLeast(1024)
        return Ram(total, (total - (info.availMem shr 20).toInt()).coerceIn(0, total))
    }

    /** 可分配上限：给系统和启动器自身至少留 1 GiB。 */
    fun maxMemory(ram: Ram): Int = (ram.totalMiB - 1024).coerceIn(1024, 16384) / 128 * 128

    /** 自动配置：可用内存的 60%，夹在 1–4 GiB，按 128 MiB 取整。 */
    fun autoMemory(ram: Ram): Int {
        val free = ram.totalMiB - ram.usedMiB
        return (free * 6 / 10).coerceIn(1024, minOf(4096, maxMemory(ram))) / 128 * 128
    }

    /** 本次启动实际使用的内存：版本独立设置（非 0）优先，否则用全局设置。 */
    fun memoryFor(context: Context, profileMiB: Int): Int {
        if (profileMiB != 0) return profileMiB
        val o = read(context)
        val ram = ram(context)
        return if (o.autoMemory) autoMemory(ram) else o.memoryMiB.coerceIn(MIN_MEMORY, maxMemory(ram))
    }

    /** 以空白分隔、支持双引号的附加参数。 */
    fun splitArgs(text: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        var any = false
        for (c in text) {
            when {
                c == '"' -> { quoted = !quoted; any = true }
                c.isWhitespace() && !quoted -> { if (any) { out += cur.toString(); cur.clear(); any = false } }
                else -> { cur.append(c); any = true }
            }
        }
        if (any) out += cur.toString()
        return out
    }
}
