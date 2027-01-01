package dev.zpcl.nextlab

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.io.File

/** Maven 坐标 `group:artifact:version[:classifier][@ext]`，按公开 Maven 目录规则换算路径。 */
internal data class MavenCoord(
    val group: String, val artifact: String, val version: String,
    val classifier: String? = null, val ext: String = "jar",
) {
    val path: String get() = buildString {
        append(group.replace('.', '/')).append('/').append(artifact).append('/').append(version).append('/')
        append(artifact).append('-').append(version)
        classifier?.let { append('-').append(it) }
        append('.').append(ext)
    }
    /** 合并依赖时用于去重（不含版本）。 */
    val key: String get() = "$group:$artifact" + (classifier?.let { ":$it" } ?: "")

    companion object {
        private val part = Regex("[A-Za-z0-9_][A-Za-z0-9._+-]{0,127}")
        fun parse(name: String): MavenCoord {
            val (body, ext) = name.split('@', limit = 2).let { it[0] to (it.getOrNull(1) ?: "jar") }
            val f = body.split(':')
            require(f.size in 3..4 && f.all(part::matches) && part.matches(ext)) { "无效的 Maven 坐标：$name" }
            return MavenCoord(f[0], f[1], f[2], f.getOrNull(3), ext)
        }
    }
}

internal data class RemoteFile(val path: String, val url: String?, val sha1: String?, val size: Long?)

internal data class AssetIndexRef(val id: String, val url: String?, val sha1: String?, val size: Long?)

/** 一个已合并（含 inheritsFrom）的版本描述；只描述文件与参数模板，不执行任何内容。 */
internal data class VersionProfile(
    val id: String,
    val type: String,
    val mainClass: String,
    val libraries: List<Pair<MavenCoord, RemoteFile>>,
    val client: RemoteFile?,
    val assetIndex: AssetIndexRef?,
    val javaMajor: Int,
    val gameArgs: List<String>,
    val jvmArgs: List<String>,
) {
    companion object {
        /** Android 设备按 Linux aarch64 评估 rules；所有 features（演示模式、自定义分辨率等）视为未启用。 */
        fun allowed(rules: JsonArray?): Boolean {
            if (rules == null || rules.size() == 0) return true
            var allow = false
            for (r in rules) {
                val rule = r.asJsonObject
                val os = rule.getAsJsonObject("os")
                val osOk = os == null || ((os.str("name")?.let { it == "linux" } ?: true) &&
                    (os.str("arch")?.let { it == "aarch64" || it == "arm64" } ?: true))
                val featOk = rule.getAsJsonObject("features")?.entrySet()?.all { !it.value.asBoolean } ?: true
                if (osOk && featOk) allow = rule.str("action") == "allow"
            }
            return allow
        }

        private fun arguments(src: JsonArray?): List<String> = buildList {
            for (e in src ?: return@buildList) when {
                e.isJsonPrimitive -> add(e.asString)
                e.isJsonObject -> {
                    val o = e.asJsonObject
                    if (!allowed(o.getAsJsonArray("rules"))) continue
                    val v = o.get("value") ?: continue
                    if (v.isJsonArray) v.asJsonArray.forEach { add(it.asString) } else add(v.asString)
                }
            }
        }

        private fun library(lib: JsonObject, defaultRepo: String): Pair<MavenCoord, RemoteFile>? {
            if (!allowed(lib.getAsJsonArray("rules"))) return null
            if (lib.has("natives")) return null // 桌面原生库；Android 端由 APK 自带的 arm64 原生库替代。
            val coord = MavenCoord.parse(lib.str("name") ?: return null)
            if (coord.classifier?.startsWith("natives-") == true) return null
            val art = lib.getAsJsonObject("downloads")?.getAsJsonObject("artifact")
            val path = art?.str("path") ?: coord.path
            val url = art?.str("url") ?: ((lib.str("url") ?: defaultRepo).trimEnd('/') + "/" + coord.path)
            return coord to RemoteFile("libraries/$path", url.ifEmpty { null }, art?.str("sha1"), art?.long("size"))
        }

        /** 读取单个版本 JSON（不做继承）。 */
        fun parse(root: JsonObject): VersionProfile {
            val id = requireNotNull(root.str("id")) { "版本 JSON 缺少 id" }
            val libs = root.getAsJsonArray("libraries")?.mapNotNull {
                library(it.asJsonObject, "https://libraries.minecraft.net/")
            }.orEmpty()
            val client = root.getAsJsonObject("downloads")?.getAsJsonObject("client")?.let {
                RemoteFile("versions/$id/$id.jar", it.str("url"), it.str("sha1"), it.long("size"))
            }
            val asset = root.getAsJsonObject("assetIndex")?.let {
                AssetIndexRef(it.str("id") ?: root.str("assets") ?: "legacy", it.str("url"), it.str("sha1"), it.long("size"))
            }
            val args = root.getAsJsonObject("arguments")
            val game = args?.getAsJsonArray("game")?.let(::arguments)
                ?: root.str("minecraftArguments")?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
            val jvm = args?.getAsJsonArray("jvm")?.let(::arguments) ?: emptyList()
            return VersionProfile(id, root.str("type") ?: "release", root.str("mainClass") ?: "",
                libs, client, asset, root.getAsJsonObject("javaVersion")?.long("majorVersion")?.toInt() ?: 8, game, jvm)
        }

        /**
         * 加载器版本（child）覆盖原版（parent）：主类、资源与 Java 以 child 为准；
         * 依赖按 group:artifact 去重且 child 优先；参数为 parent 在前、child 追加。
         * 旧式 minecraftArguments 为整串替换，由调用方在 child 有该字段时传 replaceGameArgs=true。
         */
        fun merge(child: VersionProfile, parent: VersionProfile, replaceGameArgs: Boolean = false): VersionProfile {
            val seen = HashSet<String>()
            val libs = (child.libraries + parent.libraries).filter { seen.add(it.first.key) }
            return VersionProfile(
                id = child.id, type = parent.type,
                mainClass = child.mainClass.ifEmpty { parent.mainClass },
                libraries = libs,
                client = child.client ?: parent.client,
                assetIndex = child.assetIndex ?: parent.assetIndex,
                javaMajor = maxOf(child.javaMajor.takeIf { child.client != null } ?: 0, parent.javaMajor),
                gameArgs = if (replaceGameArgs) child.gameArgs else parent.gameArgs + child.gameArgs,
                jvmArgs = parent.jvmArgs + child.jvmArgs,
            )
        }
    }

    /**
     * 启动类路径：去掉全部 org.lwjgl / org.lwjgl.lwjgl（LWJGL2）桌面 JAR，换成 APK 自带的 Pojav LWJGL（GLFW 走 libpojavexec），
     * 其余依赖按顺序，最后是客户端 JAR（与安卓端常见启动器的做法一致）。
     */
    fun classpath(gameRoot: File, pojavLwjgl: File, patchedLwjglModule: File? = null): List<File> = buildList {
        // 26.3+ SDL 使用 Mojang LWJGL modules。Library.class 补丁并入 org.lwjgl 模块，避免独立
        // zpcl.lwjgl.boot 自动模块和 org.lwjgl 同时导出 org.lwjgl.system，触发 Forge JPMS split-package。
        if (!usesSdl) add(pojavLwjgl)
        var replacedCore = false
        for ((coord, file) in libraries) {
            val lwjgl = coord.group == "org.lwjgl" || coord.group.startsWith("org.lwjgl.")
            val coreModule = usesSdl && coord.group == "org.lwjgl" && coord.artifact == "lwjgl" &&
                coord.version.startsWith("3.4.")
            if (coreModule) {
                if (patchedLwjglModule != null && !replacedCore) add(patchedLwjglModule)
                replacedCore = true
            } else if (usesSdl || !lwjgl) add(File(gameRoot, file.path))
        }
        client?.let { add(File(gameRoot, it.path)) }
    }.distinct()

    val usesSdl: Boolean get() = libraries.any { it.first.artifact == "lwjgl-sdl" }
    val lwjgl34Core: Pair<MavenCoord, RemoteFile>? get() = libraries.firstOrNull {
        it.first.group == "org.lwjgl" && it.first.artifact == "lwjgl" && it.first.version.startsWith("3.4.")
    }
    val hasLwjgl34Core: Boolean get() = lwjgl34Core != null
    // 26.1 already needs the 3.4 ABI, but still dispatches input via GLFW.
    val usesGlfw34: Boolean get() = !usesSdl && hasLwjgl34Core

    /** 26.4 使用的 JNA 主版本；仅已配套 Android native 的版本由启动器接管。 */
    fun jnaVersion(): String? = libraries.firstOrNull {
        it.first.group == "net.java.dev.jna" && it.first.artifact == "jna"
    }?.first?.version?.takeIf { Regex("[A-Za-z0-9._+-]{1,96}").matches(it) }

    /** 用固定映射展开 `${...}`；未知占位符原样保留并由调用方决定是否丢弃。 */
    fun expand(templates: List<String>, values: Map<String, String>): List<String> =
        templates.map { t -> Regex("\\$\\{([a-zA-Z_]+)\\}").replace(t) { m -> values[m.groupValues[1]] ?: m.value } }
}

private fun JsonObject.str(k: String): String? = get(k)?.takeIf { it.isJsonPrimitive }?.asString
private fun JsonObject.long(k: String): Long? = get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong
@Suppress("unused") private fun JsonElement.objOrNull(): JsonObject? = if (isJsonObject) asJsonObject else null
