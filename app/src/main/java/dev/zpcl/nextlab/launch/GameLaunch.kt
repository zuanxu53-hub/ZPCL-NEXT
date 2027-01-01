package dev.zpcl.nextlab

import java.io.File
import java.io.IOException
import java.util.TimeZone
import java.util.UUID

/** 启动一次游戏所需的、已校验的输入。 */
internal data class LaunchSpec(
    val versionId: String,
    val memoryMiB: Int,
    /** 离线玩家名；正版登录时由账号的用户名覆盖。 */
    val playerName: String,
    val width: Int,
    val height: Int,
    /**
     * 正版账号在加密存储里的 id。
     *
     * **不能直接传令牌**：Intent 会落到系统 binder 与最近任务快照里。
     * :game 进程拿着 id 自己从 [MicrosoftAccountStore] 取出（已由主进程刷新过的）会话。
     */
    val microsoftAccountId: String? = null,
    /**
     * 第三方（Yggdrasil）账号在加密存储里的 id；同样只传 id，令牌由 :game 进程自己取。
     * 非空时启动器会加 authlib-injector 指向该账号的认证服务器。
     */
    val thirdPartyAccountId: String? = null,
    val world: String? = null,
)

/** 本机路径；均为应用私有目录或 APK 原生库目录。 */
internal data class LaunchDirs(
    val gameRoot: File,
    val nativeDir: File,
    val cacheDir: File,
    val lwjglJar: File,
    /** GLFW 3.4 与 SDL 版本：LWJGL 3.4.3 与 SDL3 所在的私有目录；没有则为 null。 */
    val lwjgl34: File? = null,
    /** 仅含 org.lwjgl.system.Library 补丁的合并 LWJGL 3.4 JAR，同属 org.lwjgl 自动模块。 */
    val patchedLwjglModule: File? = null,
    /** 与该 Minecraft 版本 JNA JAR 配套的 Android native 目录。 */
    val jnaDir: File? = null,
)

/**
 * 启动日志里的参数串：把令牌值替换成占位符。
 * `--accessToken <token>`、`--xuid <xuid>`、`--clientId <uuid>` 的**值**都不该出现在
 * 会被用户贴出去求助的日志里；其余参数原样保留，否则日志就没诊断价值了。
 *
 * 放在文件级（而不是 GameActivity 的实例方法）是为了能在 JVM 单测里直接验证脱敏。
 */
internal fun redactLaunchArguments(args: List<String>): String {
    val secretFlags = setOf("--accessToken", "--xuid", "--clientId")
    val prefetched = "-Dauthlibinjector.yggdrasil.prefetched"
    val out = StringBuilder()
    var hideNext = false
    for (a in args) {
        if (out.isNotEmpty()) out.append(' ')
        when {
            hideNext -> { out.append("<已隐藏>"); hideNext = false }
            a in secretFlags -> { out.append(a); hideNext = true }
            a.startsWith("$prefetched=") -> out.append("$prefetched=<已隐藏>")
            a.length > 300 -> out.append(a.take(300)).append('…')
            else -> out.append(a)
        }
    }
    return out.toString()
}

/**
 * 按 Android 上常见启动器的做法组装 JVM 参数：合并后的版本描述 → Pojav LWJGL 类路径（客户端 JAR 最后）
 * → 展开 `${}` → 固定的安卓侧 -D 参数 → 主类 → 游戏参数。不含 argv[0]，也不含 java.home（由 EmbeddedJvm 注入）。
 */
internal object GameLaunch {
    const val LAUNCHER_NAME = "ZPCL-Next-Lab"
    const val GL_LIBRARY = "libgl4es_114.so"

    fun offlineUuid(name: String): UUID = UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray(Charsets.UTF_8))

    /** 版本 JSON 自带、但在安卓上必须由启动器接管的 JVM 参数前缀。 */
    private val overridden = listOf(
        "-Xms", "-Xmx", "-Xss", "-XX:ActiveProcessorCount", "-Djava.library.path=", "-Djna.tmpdir=",
        "-Djna.boot.library.path=", "-Djna.nosys=",
        "-Dorg.lwjgl.system.SharedLibraryExtractPath=", "-Dio.netty.native.workdir=", "-Dos.name=",
        "-Dorg.lwjgl.opengl.libname=", "-Dorg.lwjgl.freetype.libname=", "-Djava.home=", "-Djava.io.tmpdir=",
        "-Duser.home=", "-DmergeModules=", "-XstartOnFirstThread",
    )
    /** EmbeddedJvm 拒绝的参数：参数文件、替代 VM、代理。版本 JSON 里出现时直接丢弃。 */
    private fun forbidden(a: String) = a.startsWith("@") || a.startsWith("-XXaltjvm=") || a.startsWith("-agentlib:") ||
        a.startsWith("-agentpath:") || a.startsWith("-javaagent:") || a.startsWith("-Xrun")

    private val placeholder = Regex("\\$\\{[a-zA-Z_]+\\}")

    /** 检查类路径与资源索引是否齐全；缺文件时给出可读的提示。 */
    fun missingFiles(classpath: List<File>): List<File> = classpath.filterNot { it.isFile }

    /** 自定义游戏路径优先；否则开启版本隔离时，存档、设置与 Mod 放在 versions/<版本>/ 下。 */
    fun gameDirectory(gameRoot: File, versionId: String, options: LaunchOptions): File = when {
        options.gamePath.isNotBlank() && VersionOptions.validGamePath(options.gamePath) ->
            File(gameRoot, options.gamePath.trim().trimEnd('/'))
        options.isolation -> File(gameRoot, "versions/$versionId")
        else -> gameRoot
    }

    fun arguments(
        profile: VersionProfile, dirs: LaunchDirs, spec: LaunchSpec,
        launcherVersion: String, cpus: Int, androidRelease: String,
        options: LaunchOptions = LaunchOptions(),
        /** 启动器自己追加的 JVM 参数（目前只有离线皮肤的 authlib-injector），不经过 [forbidden] 过滤。 */
        launcherJvm: List<String> = emptyList(),
        /**
         * 正版会话。非空时用账号的身份、访问令牌与 msa 类型组织参数；
         * 为空时保持原来的离线行为（离线 UUID + `accessToken=0`）。
         */
        account: MicrosoftAccount? = null,
        /**
         * 第三方（Yggdrasil）会话。非空时用它的令牌与身份，
         * 并把 authlib-injector 指向该账号的认证服务器（由调用方放进 [launcherJvm]）。
         */
        thirdParty: ThirdPartyAccount? = null,
    ): List<String> {
        require(profile.mainClass.isNotBlank()) { "版本 ${profile.id} 缺少主类（mainClass）" }
        // 26.3 起 Mojang 改用 SDL3 建窗口：窗口与 GL 交给 sdl_bridge，库路径指向随包的 LWJGL 3.4.3。
        val modern = profile.usesSdl
        if (modern && dirs.lwjgl34 == null) throw IOException("版本 ${profile.id} 需要 SDL3 运行库，但启动器没有准备好")
        // Forge/ModLauncher 会把 LWJGL 放进 JPMS 模块层；补丁必须并入 org.lwjgl 模块，不能另放 boot module。
        val patchedModule = dirs.patchedLwjglModule
        val glfwJar = if (profile.usesGlfw34) {
            val runtime = dirs.lwjgl34 ?: throw IOException("版本 ${profile.id} 需要 LWJGL 3.4 GLFW 运行库")
            File(runtime, "lwjgl-glfw34.jar")
        } else dirs.lwjglJar
        val classpath = profile.classpath(dirs.gameRoot, glfwJar, patchedModule)
        if (modern && profile.hasLwjgl34Core && patchedModule == null)
            throw IOException("版本 ${profile.id} 需要已合并 Library 补丁的 LWJGL 3.4 模块。请重新准备 LWJGL 组件。")
        val missing = if (options.skipCheck) emptyList() else missingFiles(classpath)
        if (missing.isNotEmpty()) throw IOException("版本文件不完整，缺少 ${missing.size} 个文件（例如 " +
            missing.first().relativeToOrSelf(dirs.gameRoot).path + "），请在「下载」里重新安装该版本。")
        val cp = classpath.joinToString(":") { it.path }
        val assetsRoot = File(dirs.gameRoot, "assets")
        val assetId = profile.assetIndex?.id ?: "legacy"
        // 正版 → 微软会话；第三方 → Yggdrasil 会话；都没有 → 离线 UUID 与占位令牌。
        val uuid = account?.uuid ?: thirdParty?.uuid
            ?: offlineUuid(spec.playerName).toString().replace("-", "")
        val playerName = account?.name ?: thirdParty?.name ?: spec.playerName
        val sessionToken = account?.accessToken ?: thirdParty?.accessToken ?: "0"
        val values = mapOf(
            "auth_player_name" to playerName,
            "version_name" to profile.id,
            "version_type" to options.customInfo.trim().ifEmpty { profile.type },
            "game_directory" to gameDirectory(dirs.gameRoot, profile.id, options).path,
            "assets_root" to assetsRoot.path,
            "game_assets" to (if (assetId == "legacy" || assetId == "pre-1.6") File(assetsRoot, "virtual/$assetId") else assetsRoot).path,
            "assets_index_name" to assetId,
            "auth_uuid" to uuid,
            // 正版会话要的是真令牌 + msa；离线沿用 0 / legacy（与 ZPCL、Pojav 的离线口径一致）。
            // 令牌：正版/第三方用真令牌，离线沿用 "0"（与 ZPCL、Pojav 的离线口径一致）。
            "auth_access_token" to sessionToken,
            "auth_session" to sessionToken,
            "auth_xuid" to (account?.xuid ?: "0"),
            "clientid" to (account?.uuid ?: "0"),
            "user_type" to (if (account != null) "msa" else "legacy"),
            "user_properties" to "{}",
            "natives_directory" to dirs.nativeDir.path,
            "library_directory" to File(dirs.gameRoot, "libraries").path,
            "classpath_separator" to ":",
            "classpath" to cp,
            // FCL configuration maps use primary_jar as the exact version client artifact path.
            "primary_jar" to profile.client?.let { File(dirs.gameRoot, it.path).path }.orEmpty(),
            "primary_jar_name" to profile.client?.path?.substringAfterLast('/').orEmpty(),
            "launcher_name" to LAUNCHER_NAME,
            "launcher_version" to launcherVersion,
            "resolution_width" to spec.width.toString(),
            "resolution_height" to spec.height.toString(),
        )

        val clientJar = profile.client?.let { File(dirs.gameRoot, it.path) }
        val versionJvm = profile.expand(profile.jvmArgs, values).filter { a ->
            !placeholder.containsMatchIn(a) && !forbidden(a) && overridden.none { a.startsWith(it) }
        }.toMutableList()
        if ("-cp" !in versionJvm && "-classpath" !in versionJvm && "--class-path" !in versionJvm) {
            versionJvm += "-cp"; versionJvm += cp
        }

        val mem = spec.memoryMiB
        val cache = dirs.cacheDir.path
        val native = dirs.nativeDir.path
        val jvm = buildList {
            add("-Xms${minOf(mem, 1024)}M"); add("-Xmx${mem}M")
            add("-XX:ActiveProcessorCount=$cpus")
            add("-Djava.library.path=$native")
            // 不使用 APK 的 nativeLibraryDir：其中的 JNA 可能与游戏版本所带 JNA JAR 不匹配。
            // 让 JNA 从 classpath 对应版本的 JAR 提取自身 JNI 库，避免 26.4 的 7.0.4 加载 APK 6.1.6。
            if (dirs.jnaDir != null) add("-Djna.boot.library.path=${dirs.jnaDir.path}")
            add("-Djna.tmpdir=$cache/jna")
            add("-Dorg.lwjgl.system.SharedLibraryExtractPath=$cache/lwjgl")
            add("-Dio.netty.native.workdir=$cache/netty")
            if (dirs.lwjgl34 != null) {
                add("-Dorg.lwjgl.librarypath=${dirs.lwjgl34.path}")
                // 没有随包的 jemalloc/rpmalloc/mimalloc：默认会选中 JEmalloc 且加载失败，
                // 该类的初始化失败会一直挂着，后面 LibSTB 一取内存就 NoClassDefFoundError。
                add("-Dorg.lwjgl.system.allocator=system")
            }
            add("-Dorg.lwjgl.opengl.libname=$native/${options.renderer.library}")
            val freeTypeDir = if (profile.usesGlfw34) checkNotNull(dirs.lwjgl34).path else native
            add("-Dorg.lwjgl.freetype.libname=$freeTypeDir/libfreetype.so")
            // 26.3 一旦探测到 Vulkan 就会先装 vma/shaderc/spvc（随包没有），启动直接崩在
            // 「Loading library vma」。现阶段 26.3 只走 GL（MobileGL 等），故意给一个不存在的路径，
            // 让 VK.create 失败、游戏退回 GL 后端（JEmalloc 那次已证明它会这样退回）。
            add(if (modern) "-Dorg.lwjgl.vulkan.libname=$native/libvulkan-disabled-for-gl.so"
                else "-Dorg.lwjgl.vulkan.libname=libvulkan.so")
            add("-Dos.name=Linux")
            add("-Dos.version=Android-$androidRelease")
            add("-Duser.timezone=${TimeZone.getDefault().id}")
            add("-Dglfwstub.windowWidth=${spec.width}")
            add("-Dglfwstub.windowHeight=${spec.height}")
            add("-Dglfwstub.initEgl=false")
            add("-Dlog4j2.formatMsgNoLookups=true")
            // 诊断：LWJGL 加载原生库时逐个打印库名，失败时能看出是哪一个（只影响日志）
            add("-Dorg.lwjgl.util.DebugLoader=true")
            add("-Dorg.lwjgl.util.Debug=true")
            add("-Dnet.minecraft.clientmodname=$LAUNCHER_NAME")
            add("-Dfml.earlyprogresswindow=false")
            add("-Dloader.disable_forked_guis=true")
            add("-Djdk.lang.Process.launchMechanism=FORK")
            addAll(launcherJvm)
            addAll(versionJvm)
            // 「高级选项」里的附加 JVM 参数；内存、库路径等仍由启动器接管。
            addAll(LaunchSettings.splitArgs(options.jvmArgs).filter { a -> !forbidden(a) && overridden.none { a.startsWith(it) } && a != "-cp" })
            clientJar?.let { client ->
                add("-Dminecraft.client.jar=${client.path}")
                val currentIgnoreList = versionJvm.firstOrNull { it.startsWith("-DignoreList=") }?.substringAfter('=')
                    ?.split(',')?.filter(String::isNotBlank).orEmpty()
                val clientIgnoreNames = listOf(client.name, "${profile.id}.jar")
                add("-DignoreList=${(currentIgnoreList + clientIgnoreNames).distinct().joinToString(",")}")
            }
        }
        val game = profile.expand(profile.gameArgs, values)
        val args = gameArguments(game) + accountGameArguments(account, game) + LaunchSettings.splitArgs(options.gameArgs)
        val world = spec.world
        val launchArgs = if (world == null) args else {
            WorldQuickPlay.checkSave(gameDirectory(dirs.gameRoot, profile.id, options), world)
            WorldQuickPlay.arguments(args, world)
        }
        return jvm + profile.mainClass + launchArgs
    }

    /**
     * 正版会话额外的客户端参数。`--clientId` / `--xuid` 让服务端把本次会话标记成正版账号；
     * 缺了它们仍能进单人游戏，但多人服务器会当成未验证会话。
     *
     * [expanded] 是版本 JSON 展开后的游戏参数：整合包有时自己就带了这两个选项，
     * 那就不要再追加一遍（joptsimple 重复选项取最后一个，但日志会更难看，且没必要）。
     */
    internal fun accountGameArguments(account: MicrosoftAccount?, expanded: List<String> = emptyList()): List<String> {
        if (account == null) return emptyList()
        val out = ArrayList<String>(4)
        if ("--xuid" !in expanded) {
            account.xuid?.takeIf { it.isNotEmpty() }?.let { out += "--xuid"; out += it }
        }
        if ("--clientId" !in expanded) {
            out += "--clientId"; out += account.uuid
        }
        return out
    }

    /** 未展开的占位符（如演示模式、快速游玩）连同其前面的 `--选项` 一起去掉。 */
    internal fun gameArguments(expanded: List<String>): List<String> {
        val out = ArrayList<String>(expanded.size)
        for (a in expanded) {
            if (placeholder.containsMatchIn(a)) {
                if (out.lastOrNull()?.startsWith("--") == true) out.removeAt(out.lastIndex)
                continue
            }
            out += a
        }
        return out
    }
}
