package dev.zpcl.nextlab

import android.app.Application
import android.os.Build
import android.os.Looper
import android.os.Process
import android.system.Os
import android.util.Log
import com.oracle.dalvik.VMLauncher
import net.kdt.pojavlaunch.utils.JREUtils
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 真实的 Pojav JLI 入口。只能在一次性 :game 进程的工作线程启动已核验的私有运行时。
 * JVM 的退出、致命信号或 System.exit 均可能直接结束该进程；这不是不受信代码的沙箱。
 */
object EmbeddedJvm {
    private val PACKAGE = BuildConfig.APPLICATION_ID
    private const val TAG = "PojavJvm"
    private val used = AtomicBoolean(false)
    private val privatePath = Regex("^((?:/data/(?:data|user(?:_de)?/[0-9]+)|/mnt/expand/[0-9a-fA-F-]+/user(?:_de)?/[0-9]+)/${Regex.escape(PACKAGE)})/.+$")
    private val externalPath = Regex("^/storage/(?:emulated/[0-9]+|[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4})/Android/data/${Regex.escape(PACKAGE)}/files(?:/.*)?$")

    /** 仅保存本进程最近一次真实 -version 的标准输出和标准错误；不会捕获通用启动的参数或输出。 */
    @Volatile var lastVersionOutput: String? = null
        private set

    @JvmStatic fun runVersion(javaHome: File): Int = start(javaHome, listOf("-version"), null, true, Graphics.NONE)

    /**
     * 游戏启动的图形 / 声音准备（顺序参照 FCL 的 setupGraphicAndSoundEngine）：
     * [nativeDir] 追加进链接器搜索路径，[preload] 在 JLI 之前按 RTLD_GLOBAL 加载（如 libopenal、渲染器 GL 库）。
     * 预加载失败只记日志、不中断：LWJGL 之后还会按绝对路径再加载一次，真正缺库时由它报错。
     */
    class Graphics(
        val nativeDir: File?, val preload: List<File>, val log: (String) -> Unit,
        /** 非空时安装 exit 陷阱：游戏 JVM 调 exit 时回调退出码（在调用 exit 的那个线程上），之后该线程停住、不跑 libc 析构。 */
        val onExit: ExitListener? = null,
    ) {
        companion object { val NONE = Graphics(null, emptyList(), {}) }
    }

    /** 原生层按名字回调 onGuestExit(int)；本工程未开启混淆，改名前须同步 support.c。 */
    fun interface ExitListener { fun onGuestExit(code: Int) }

    /** 参数不含 argv[0]，不解析命令行。调用方负责认证、校验 JAR/依赖及组装参数，不能直接转发 Intent 或下载得到的参数。 */
    @JvmStatic @JvmOverloads
    fun launch(javaHome: File, arguments: List<String>, workingDirectory: File? = null, graphics: Graphics = Graphics.NONE): Int =
        start(javaHome, arguments, workingDirectory, false, graphics)

    // 部分 ARM64 设备在 HotSpot 生成批量清零指令时触发 Field too big for insn。
    // 仅随包 JRE 已确认支持此选项，用户导入的 Java 保持原参数。
    internal fun runtimeFlags(home: File): List<String> =
        if (home.parentFile?.name == "runtime" && BundledJava.entries.any { home.name == it.generation })
            listOf("-XX:-UseBlockZeroing")
        else emptyList()

    internal fun needsJava17TagCompat(sdk: Int, model: String, runtime: String, game: Boolean) =
        game && sdk == 36 && model.equals("V2506A", ignoreCase = true) &&
            runtime == "jre17-arm64-ab455cd282c1"

    private external fun applyJava17TagCompat(): Int

    private fun start(javaHome: File, arguments: List<String>, workingDirectory: File?, version: Boolean, graphics: Graphics): Int {
        check(gameProcess()) { "JVM 只能在独立的 :game 进程运行" }
        check(Looper.myLooper() !== Looper.getMainLooper()) { "JVM 不可占用 Android 主线程" }
        check(Process.is64Bit() && "arm64-v8a" in Build.SUPPORTED_ABIS) { "此构建仅支持 arm64-v8a" }
        require(arguments.size in 1..1024) { "JVM 参数数量越界" }
        val args = arguments.toList()
        require(args.sumOf { it.length.toLong() } <= 262144 && args.all { it.length <= 65535 && '\u0000' !in it }) { "JVM 参数过长或包含 NUL" }
        require(args.none { it.startsWith("@") || it.startsWith("-XXaltjvm=") || it.startsWith("-J-XXaltjvm=") ||
            it.startsWith("-agentlib:") || it.startsWith("-agentpath:") || it.startsWith("-Xrun") }) { "不接受隐式参数文件、替代 VM 或外部代理" }

        val natives = graphics.nativeDir?.canonicalFile
        require(graphics.preload.all { natives != null && it.canonicalFile.parentFile == natives && it.name.endsWith(".so") }) {
            "预加载只接受 APK 原生库目录里的 .so"
        }
        val home = javaHome.canonicalFile
        val match = requireNotNull(privatePath.matchEntire(home.path)) { "JRE 必须位于本应用的私有目录" }
        val data = File(match.groupValues[1])
        require(home.isDirectory && ':' !in home.path && Os.stat(data.path).st_uid == Process.myUid()) { "JRE 不在当前应用的私有目录" }
        require(args.none { it.startsWith("-Djava.home=") && it != "-Djava.home=${home.path}" }) { "不得覆盖已选择的 java.home" }
        // 唯一允许的代理仍是启动器自带的 authlib-injector；目标二选一：
        //   1. 本机离线皮肤服务（http://127.0.0.1:端口）；
        //   2. 用户在「版本设置 → 服务器」里填的第三方认证服务器（https://…）。
        // 第二种是用户显式配置的外部地址，只校验 URL 形状，不放宽到任意代理。
        val trustedAgent = File(data, "no_backup/${OfflineSkin.AGENT_PATH}").canonicalFile
        require(args.filter { it.startsWith("-javaagent:") }.let { agents ->
            agents.size <= 1 && agents.all { a ->
                val body = a.removePrefix("-javaagent:")
                val option = body.substringAfter('=', "")
                File(body.substringBefore('=')).canonicalFile == trustedAgent &&
                    (OfflineSkin.AGENT_OPTION.matches(option) || OfflineSkin.THIRD_PARTY_OPTION.matches(option))
            }
        }) { "只接受启动器自带的 authlib-injector 代理" }
        val cwd = (workingDirectory ?: home).canonicalFile
        // 游戏目录在 Android/data/<包名>/（ZL / Pojav 同样的位置）；java.home 仍必须在内部私有目录。
        require(cwd.isDirectory && (cwd == data || cwd.path.startsWith(data.path + "/") || externalPath.matches(cwd.path))) {
            "工作目录必须位于本应用的私有目录或 Android/data/$PACKAGE"
        }
        val cache = File(data, "cache").canonicalFile
        require(cache.path == data.path + "/cache" && (cache.isDirectory || cache.mkdir())) { "应用缓存目录不可用" }

        fun inside(relative: String): File = File(home, relative).canonicalFile.also {
            require(it.path.startsWith(home.path + "/")) { "运行时路径越过 java.home: $relative" }
        }
        val lib = listOf("lib/aarch64", "lib/arm64", "lib").firstOrNull { inside("$it/libjava.so").isFile }
            ?: error("运行时缺少 libjava.so")
        val jli = listOf("$lib/jli/libjli.so", "$lib/libjli.so").map(::inside).firstOrNull { it.isFile }
            ?: error("运行时缺少 libjli.so")
        val jvm = listOf("$lib/server/libjvm.so", "$lib/client/libjvm.so").map(::inside).firstOrNull { it.isFile }
            ?: error("运行时缺少 libjvm.so")
        check(inside("$lib/jvm.cfg").isFile && (inside("lib/modules").isFile || inside("lib/rt.jar").isFile)) { "运行时缺少 jvm.cfg 或 Java 类库" }
        val libPath = listOfNotNull(jvm.parent, jli.parent, inside(lib).path, graphics.nativeDir?.path).distinct().joinToString(":")
        val argv = (listOf("java", "-Djava.home=${home.path}", "-Djava.io.tmpdir=${cache.path}", "-Duser.home=${cwd.path}") + runtimeFlags(home) + args).toTypedArray()
        check(used.compareAndSet(false, true)) { "每个 :game 进程只能启动一次 JVM，请先结束旧进程" }
        System.loadLibrary("pojavexec_headless")
        if (needsJava17TagCompat(Build.VERSION.SDK_INT, Build.MODEL, home.name, graphics.onExit != null)) {
            val result = when (applyJava17TagCompat()) {
                1 -> "applied"
                0 -> "tagged addressing inactive"
                -2 -> "hardware MTE active, unchanged"
                -3 -> "allocator rejected change"
                else -> "kernel state unavailable"
            }
            graphics.log("[Launcher] Java 17 heap tag compatibility: $result")
        }
        // JLI 会读取环境；Bionic 不一定重新读 LD_LIBRARY_PATH，所以另按绝对路径全局预加载。
        listOf("_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "JDK_ALTERNATE_VM", "CLASSPATH", "_JAVA_LAUNCHER_DEBUG").forEach(Os::unsetenv)
        Os.setenv("JAVA_HOME", home.path, true)
        Os.setenv("HOME", cwd.path, true)
        Os.setenv("TMPDIR", cache.path, true)
        Os.setenv("LD_LIBRARY_PATH", libPath, true)
        fun load(file: File) {
            val err = dlopenGlobal(file.path) ?: return
            throw UnsatisfiedLinkError("无法加载 ${file.name}：$err")
        }
        // Java 25 的全部原生库依赖 libc++_shared.so（随 APK 提供）；先按应用命名空间全局加载，JLI/HotSpot 才能解析到。
        runCatching { System.loadLibrary("c++_shared") }
        load(jli)
        load(jvm)
        verifyLaunchLibraries(jli.path, jvm.path)
        // JREUtils.initJavaRuntime 的核心顺序；不递归加载目录，也不混入图形、音频或第三方库。
        listOf("libverify.so", "libjava.so", "libzip.so", "libjimage.so", "libnet.so", "libnio.so")
            .map { inside("$lib/$it") }.filter { it.isFile }.forEach(::load)
        // setenv 只影响子进程和 JLI 读环境；链接器本身要另外通知。
        updateLinkerPath(libPath)?.let { graphics.log("[Launcher] Failed to update linker path: $it") }
            ?: graphics.log("[Launcher] Linker path: $libPath")
        for (file in graphics.preload) {
            val err = if (file.isFile) dlopenGlobal(file.path) else "文件不存在"
            graphics.log("[Launcher] Preload ${file.name}: " + (err?.let { "failed ($it)" } ?: "OK"))
        }
        graphics.onExit?.let { listener ->
            installExitTrap(home.path, listener)?.let { graphics.log("[Launcher] Failed to install exit hook: $it") }
                ?: graphics.log("[Launcher] Exit hook installed")
        }
        check(JREUtils.chdir(cwd.path) == 0) { "不能切换到私有工作目录" }
        return if (version) captureVersion(cache) { VMLauncher.launchJVM(argv) } else VMLauncher.launchJVM(argv)
    }

    private external fun verifyLaunchLibraries(jliPath: String, jvmPath: String)
    /** RTLD_GLOBAL 加载；成功返回 null，失败返回 dlerror() 原文。 */
    private external fun dlopenGlobal(path: String): String?
    /** android_update_LD_LIBRARY_PATH；成功返回 null，失败返回原因。 */
    private external fun updateLinkerPath(path: String): String?
    /** 只拦截 [javaHome] 下的库发起的 exit；成功返回 null，失败返回原因。 */
    private external fun installExitTrap(javaHome: String, listener: ExitListener): String?

    private fun gameProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) Application.getProcessName() else {
            File("/proc/self/cmdline").inputStream().use { stream ->
                val buf = ByteArray(256)
                val size = stream.read(buf).coerceAtLeast(0)
                val end = (0 until size).firstOrNull { buf[it] == 0.toByte() } ?: size
                buf.decodeToString(0, end)
            }
        }
        return name == "$PACKAGE:game"
    }

    private fun captureVersion(cache: File, block: () -> Int): Int {
        val temp = File.createTempFile("jli-version-", ".log", cache)
        try {
            FileOutputStream(temp).use { output ->
                val stdout = Os.dup(FileDescriptor.out)
                try {
                    val stderr = Os.dup(FileDescriptor.err)
                    try {
                        Os.dup2(output.fd, 1)
                        try {
                            Os.dup2(output.fd, 2)
                            try { return block() } finally { Os.dup2(stderr, 2) }
                        } finally { Os.dup2(stdout, 1) }
                    } finally { Os.close(stderr) }
                } finally { Os.close(stdout) }
            }
        } finally {
            try {
                val text = temp.inputStream().buffered().use { stream ->
                    val limit = ByteArray(16 * 1024)
                    var count = 0
                    while (count < limit.size) {
                        val n = stream.read(limit, count, limit.size - count)
                        if (n <= 0) break
                        count += n
                    }
                    limit.decodeToString(0, count).trimEnd()
                }
                lastVersionOutput = text
                text.lineSequence().filter { it.isNotBlank() }.forEach { Log.i(TAG, it) }
            } finally { temp.delete() }
        }
    }
}
