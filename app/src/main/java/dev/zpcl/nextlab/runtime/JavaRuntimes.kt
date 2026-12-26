package dev.zpcl.nextlab

import android.content.Context
import android.os.Looper
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/**
 * 「设置 → Java」列出的一个运行库。[bundled] 为启动器自带（APK 内的压缩包解压而来）；
 * 其余为用户从 .tar.xz 导入的运行库，放在私有目录 runtime/imported/ 下。
 */
internal data class JavaEntry(
    val name: String,
    val home: File,
    val major: Int,
    val versionString: String?,
    val arch: String?,
    val bundled: BundledJava?,
) {
    val compatible: Boolean get() = arch == null || arch == "aarch64" || arch == "arm64"
    val info: String get() = buildString {
        if (versionString == null) append("版本信息损坏，启动时不会使用")
        else {
            append(versionString)
            arch?.let { append(" · ").append(it) }
            if (major != 0) append(" · Java ").append(major)
            if (!compatible) append(" · 与本机架构不匹配")
        }
        if (bundled != null) append(" · 启动器自带")
    }
}

internal object JavaRuntimes {
    private const val PREFS = "java_settings"
    private const val KEY_AUTO = "auto_pick"
    private const val KEY_SELECTED = "selected"
    private const val KEY_FIRST_RUN = "first_extract_done"
    private val safeName = Regex("[A-Za-z0-9._+\\-]{1,64}")

    fun autoPick(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO, true)
    fun setAutoPick(context: Context, value: Boolean) { prefs(context).edit().putBoolean(KEY_AUTO, value).apply() }
    fun selected(context: Context): String? = prefs(context).getString(KEY_SELECTED, null)
    fun select(context: Context, name: String) { prefs(context).edit().putString(KEY_SELECTED, name).apply() }

    /** 首次启动的解压提示只需要出现一次；已全部就绪时也视作完成。 */
    fun firstExtractPending(context: Context): Boolean =
        !prefs(context).getBoolean(KEY_FIRST_RUN, false) && extractable().any { !RuntimeProvision.isReady(context, it) }
    fun markFirstExtractDone(context: Context) { prefs(context).edit().putBoolean(KEY_FIRST_RUN, true).apply() }

    /** 首次打开解压所有随 APK 内置且兼容当前设备的 Java 版本。 */
    fun extractable(): List<BundledJava> = selectFirstRunJava(
        BundledJava.entries.filter { RuntimeProvision.incompatibility(it) == null },
    )

    internal fun selectFirstRunJava(usable: List<BundledJava>): List<BundledJava> = usable.distinct()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun importRoot(context: Context) = File(context.noBackupFilesDir, "runtime/imported")
    fun runtimeRoot(context: Context) = File(context.noBackupFilesDir, "runtime")

    /** 工作线程调用：扫描内置（已解压）与导入的运行库。 */
    fun scan(context: Context): List<JavaEntry> {
        val list = ArrayList<JavaEntry>()
        for (java in BundledJava.entries) {
            if (!RuntimeProvision.isReady(context, java)) continue
            val home = RuntimeProvision.home(context, java)
            val release = readRelease(File(home, "release"))
            list += JavaEntry("Java ${java.major}（内置）", home, java.major, release["JAVA_VERSION"], release["OS_ARCH"], java)
        }
        importRoot(context).listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.sortedBy { it.name }?.forEach { dir ->
            val release = readRelease(File(dir, "release"))
            val version = release["JAVA_VERSION"]
            list += JavaEntry(dir.name, dir, version?.let(::majorOf) ?: 0, version, release["OS_ARCH"], null)
        }
        return list
    }

    /**
     * 为需要 [required] 的游戏挑一个运行库。自动选择或未指定时用内置版本（必要时现场解压）；
     * 手动指定时校验其主版本是否满足要求。返回 java.home。
     */
    /** [override] 为版本独立设置里选的运行库名；空表示跟随全局。 */
    fun forGame(context: Context, required: Int, override: String = ""): File {
        val pick = override.ifBlank { null } ?: selected(context)
        if ((override.isNotBlank() || !autoPick(context)) && pick != null) {
            val entry = scan(context).firstOrNull { it.name == pick }
            if (entry != null) {
                if (entry.versionString == null || !entry.compatible) throw IOException("所选运行库「${entry.name}」不可用，请在「设置 → Java」重新选择。")
                if (entry.major < required) throw IOException("该版本需要 Java $required，所选运行库「${entry.name}」是 Java ${entry.major}。")
                return entry.home
            }
        }
        // 先找主版本完全一致的：1.21 用 Java 21，不能用 Java 25（随包 LWJGL 不认 Java 25 的 JNI 版本）。
        val usable = BundledJava.entries.filter { RuntimeProvision.incompatibility(it) == null }
        val java = usable.firstOrNull { it.major == required } ?: usable.firstOrNull { it.major > required }
            ?: throw IOException("该版本需要 Java $required，本机没有可用的内置运行库，可在「设置 → Java」导入。")
        return RuntimeProvision.install(context, java)
    }

    fun delete(context: Context, entry: JavaEntry) {
        val base = runtimeRoot(context).canonicalFile
        val target = entry.home.canonicalFile
        if (!target.path.startsWith(base.path + "/")) throw IOException("不在启动器的运行库目录内。")
        removeTree(target.toPath())
        if (selected(context) == entry.name) prefs(context).edit().remove(KEY_SELECTED).apply()
    }

    /** 顶层内容摘要，供「打开所在目录」展示。 */
    fun describeFolder(entry: JavaEntry): String {
        val names = entry.home.list()?.sorted().orEmpty()
        return entry.home.path + "\n\n" + if (names.isEmpty()) "（空目录）" else names.joinToString("\n")
    }

    /** 导入 .tar.xz 运行库；在工作线程调用。成功返回运行库名称。 */
    fun import(context: Context, displayName: String?, input: InputStream): String {
        check(Looper.myLooper() != Looper.getMainLooper())
        val base = (displayName ?: "runtime").substringAfterLast('/')
            .removeSuffix(".xz").removeSuffix(".tar").replace(Regex("[^A-Za-z0-9._+\\-]"), "_").trim('.', '_').take(48)
        val root = importRoot(context).apply { mkdirs() }
        var name = base.ifEmpty { "runtime" }
        var n = 2
        while (File(root, name).exists()) name = "${base.take(44)}-${n++}"
        require(safeName.matches(name))
        val stage = Files.createTempDirectory(root.toPath(), ".import-")
        try {
            XZInputStream(BufferedInputStream(input, 65536)).use { Tar.extract(it, stage) }
            // 有的包外面多套一层目录：只要 release 在唯一的子目录里就上提。
            val home = if (Files.isRegularFile(stage.resolve("release"))) stage else
                Files.list(stage).use { s -> s.collect(java.util.stream.Collectors.toList()) }.singleOrNull { Files.isDirectory(it, NOFOLLOW_LINKS) && Files.isRegularFile(it.resolve("release")) }
                    ?: throw IOException("压缩包里没有 Java 的 release 文件，不是运行库。")
            val release = readRelease(home.resolve("release").toFile())
            if (release["JAVA_VERSION"] == null) throw IOException("release 文件缺少 JAVA_VERSION。")
            val arch = release["OS_ARCH"]
            if (arch != null && arch != "aarch64" && arch != "arm64") throw IOException("该运行库架构为 $arch，本机需要 aarch64。")
            val lib = listOf("lib/aarch64", "lib").map(home::resolve).firstOrNull { Files.isRegularFile(it.resolve("libjava.so")) }
                ?: throw IOException("运行库缺少 libjava.so。")
            if (!Files.isRegularFile(lib.resolve("server/libjvm.so"))) throw IOException("运行库缺少 server/libjvm.so。")
            Files.move(home, root.toPath().resolve(name), ATOMIC_MOVE)
            return name
        } finally { if (Files.exists(stage, NOFOLLOW_LINKS)) removeTree(stage) }
    }

    private fun majorOf(version: String): Int {
        val parts = version.split('.', '_', '-', '+')
        val first = parts.firstOrNull()?.toIntOrNull() ?: return 0
        return if (first == 1) parts.getOrNull(1)?.toIntOrNull() ?: 0 else first
    }

    internal fun readRelease(file: File): Map<String, String> = try {
        if (!file.isFile || file.length() > 65536) emptyMap() else file.readLines().mapNotNull { line ->
            val eq = line.indexOf('=')
            if (eq <= 0) null else line.substring(0, eq).trim() to line.substring(eq + 1).trim().removeSurrounding("\"")
        }.toMap()
    } catch (_: IOException) { emptyMap() }

    private fun removeTree(path: Path) {
        if (Files.isDirectory(path, NOFOLLOW_LINKS)) Files.newDirectoryStream(path).use { it.forEach(::removeTree) }
        path.toFile().setWritable(true)
        Files.deleteIfExists(path)
    }
}

/** 最小 ustar/GNU tar 解包：只接受普通文件、目录和包内符号链接（落盘为副本）。 */
internal object Tar {
    private const val MAX_TOTAL = 1L shl 30
    private const val MAX_ENTRIES = 20000

    fun extract(input: InputStream, dest: Path) {
        val base = dest.toRealPath()
        val header = ByteArray(512)
        var longName: String? = null
        var total = 0L
        var entries = 0
        val links = ArrayList<Pair<Path, String>>()
        while (true) {
            if (!readFully(input, header)) break
            if (header.all { it == 0.toByte() }) break
            if (++entries > MAX_ENTRIES) throw IOException("压缩包条目过多。")
            val type = header[156].toInt().toChar()
            val size = octal(header, 124, 12)
            if (size < 0 || size > MAX_TOTAL) throw IOException("压缩包条目大小异常。")
            var name = longName ?: run {
                val prefix = text(header, 345, 155)
                val n = text(header, 0, 100)
                if (prefix.isNotEmpty() && String(header, 257, 5, Charsets.US_ASCII) == "ustar") "$prefix/$n" else n
            }
            longName = null
            if (type == 'L') { longName = String(readBytes(input, size), Charsets.UTF_8).trimEnd('\u0000'); skipPad(input, size); continue }
            if (type == 'x' || type == 'g') { skip(input, size); skipPad(input, size); continue }
            name = name.removePrefix("./").trimEnd('/')
            if (name.isEmpty()) { skip(input, size); skipPad(input, size); continue }
            if (name.startsWith("/") || name.split('/').any { it == ".." }) throw IOException("压缩包含不安全的路径：$name")
            val target = base.resolve(name).normalize()
            if (!target.startsWith(base)) throw IOException("压缩包路径越界：$name")
            when (type) {
                '5' -> Files.createDirectories(target)
                '0', '\u0000', '7' -> {
                    total += size
                    if (total > MAX_TOTAL) throw IOException("运行库展开后超过 1 GiB。")
                    Files.createDirectories(target.parent)
                    Files.newOutputStream(target).use { out ->
                        val buf = ByteArray(65536); var left = size
                        while (left > 0) {
                            val r = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (r < 0) throw IOException("压缩包不完整。")
                            out.write(buf, 0, r); left -= r
                        }
                    }
                    skipPad(input, size)
                }
                '2' -> { links += target to text(header, 157, 100); skip(input, size); skipPad(input, size) }
                else -> { skip(input, size); skipPad(input, size) } // 硬链接/设备文件等：忽略
            }
        }
        // 符号链接按包内目标复制一份；指向包外或不存在的直接跳过。
        repeat(4) {
            val iterator = links.iterator()
            while (iterator.hasNext()) {
                val (link, to) = iterator.next()
                val source = link.parent.resolve(to).normalize()
                if (!source.startsWith(base)) { iterator.remove(); continue }
                if (Files.isRegularFile(source, NOFOLLOW_LINKS)) {
                    Files.createDirectories(link.parent)
                    if (!Files.exists(link, NOFOLLOW_LINKS)) Files.copy(source, link)
                    iterator.remove()
                }
            }
        }
    }

    private fun text(b: ByteArray, off: Int, len: Int): String {
        var end = off
        while (end < off + len && b[end] != 0.toByte()) end++
        return String(b, off, end - off, Charsets.UTF_8)
    }
    private fun octal(b: ByteArray, off: Int, len: Int): Long {
        if (b[off].toInt() and 0x80 != 0) { // GNU base-256
            var v = 0L
            for (i in off + 1 until off + len) v = (v shl 8) or (b[i].toLong() and 0xff)
            return v
        }
        val s = text(b, off, len).trim()
        return if (s.isEmpty()) 0 else s.toLongOrNull(8) ?: -1
    }
    private fun readFully(input: InputStream, b: ByteArray): Boolean {
        var n = 0
        while (n < b.size) { val r = input.read(b, n, b.size - n); if (r < 0) { if (n == 0) return false; throw IOException("压缩包不完整。") }; n += r }
        return true
    }
    private fun readBytes(input: InputStream, size: Long): ByteArray {
        if (size > 65536) throw IOException("长文件名过长。")
        return ByteArray(size.toInt()).also { if (!readFully(input, it)) throw IOException("压缩包不完整。") }
    }
    private fun skip(input: InputStream, size: Long) {
        var left = size
        val buf = ByteArray(8192)
        while (left > 0) { val r = input.read(buf, 0, minOf(8192L, left).toInt()); if (r < 0) throw IOException("压缩包不完整。"); left -= r }
    }
    private fun skipPad(input: InputStream, size: Long) { val pad = (512 - size % 512) % 512; skip(input, pad) }
}
