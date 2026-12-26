package dev.zpcl.nextlab

import android.content.Context
import android.content.res.AssetManager
import android.os.Build
import android.os.Looper
import android.os.Process
import android.system.Os
import android.system.OsConstants
import com.google.gson.JsonObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/**
 * 随 APK 内置的 Android ARM64 Java（AngelAuraMC 构建，见 native/runtime/bundled.lock.json）。
 * [indexSha] 是编译进 APK 的信任根：资产 ZIP 中的每个文件都必须与该索引逐一吻合。
 */
enum class BundledJava(val major: Int, internal val indexSha: String, internal val lib: String, internal val anyPage: Boolean) {
    JAVA_8(8, "318825cd1b9095c5382acfca0e4cecd09e3a5cd17149323c54d50b8987d01fa8", "lib/aarch64", true),
    JAVA_17(17, "ab455cd282c14630b1fed0d561e7f0228f97e0cdbf32a2b7d3b921c9455eb8d3", "lib", false),
    JAVA_21(21, "8048100ad4976e3f43d1439d6156758c0213f974fd859a630990e0a2dbe660a3", "lib", false),
    JAVA_25(25, "45bfc035d5ce4520d01e4ff7a23260be34e24033acac42ba79fbd3fc5627f4da", "lib", false);

    val packageName get() = "jre$major-arm64.zip"
    internal val indexName get() = "jre$major-arm64.index"
    internal val generation get() = "jre$major-arm64-${indexSha.take(12)}"
    internal val critical: List<String> get() = listOf("release", "$lib/server/libjvm.so", "$lib/libjava.so", "$lib/libzip.so") +
        if (major == 8) listOf("$lib/jli/libjli.so", "$lib/jvm.cfg", "lib/rt.jar")
        else listOf("lib/libjli.so", "lib/jvm.cfg", "lib/modules", "lib/libjimage.so", "conf/security/java.security")

    companion object {
        /** 版本 JSON 的 javaVersion.majorVersion；没有该字段的老版本（1.16.5 及以前）按 Java 8。 */
        fun requiredMajor(versionJson: JsonObject): Int =
            versionJson.getAsJsonObject("javaVersion")?.get("majorVersion")?.asInt ?: 8

        /**
         * 优先取主版本完全一致的内置版本：1.21 要 21 就给 21，别给 25 ——
         * 随包的 LWJGL 3.3.3 不认识 Java 25 的 JNI 版本，会在加载原生库时崩。
         * 没有同版本时再退到不小于要求的最小版本（8→8，16/17→17，22/23/24→25）。
         */
        fun forMajor(required: Int): BundledJava = entries.firstOrNull { it.major == required }
            ?: entries.firstOrNull { it.major > required }
            ?: throw IOException("该版本需要 Java $required，内置最高为 Java ${entries.last().major}。")
    }
}

/** 只安装经过编译时锁定的内置 JRE；不联网，也不启动 JVM。 */
object RuntimeProvision {
    /** 自检、安装器子任务默认使用的版本。 */
    @JvmField val DEFAULT = BundledJava.JAVA_17
    @Volatile private var indexCache: Map<BundledJava, Map<String, RuntimeArchive.Member>> = emptyMap()

    @JvmStatic fun home(context: Context): File = home(context, DEFAULT)
    @JvmStatic fun home(context: Context, java: BundledJava): File = File(context.noBackupFilesDir, "runtime/${java.generation}")

    /** 已校验安装的快速状态，不等于 JVM 或 Minecraft 已实际启动。 */
    @JvmStatic fun isReady(context: Context): Boolean = isReady(context, DEFAULT)
    @JvmStatic fun isReady(context: Context, java: BundledJava): Boolean = try {
        val root = home(context, java).toPath()
        incompatibility(java) == null && Files.isDirectory(root.parent, NOFOLLOW_LINKS) && Files.isDirectory(root, NOFOLLOW_LINKS) &&
            RuntimeArchive.ready(root, java.indexSha, index(context, java), java.critical)
    } catch (_: IOException) { false } catch (_: SecurityException) { false }

    /** 在工作线程执行；已经就绪时幂等。 */
    @JvmStatic @Throws(IOException::class)
    fun install(context: Context): File = install(context, DEFAULT)

    @JvmStatic @Throws(IOException::class)
    fun install(context: Context, java: BundledJava): File = installImpl(context, java) {
        try { context.assets.open("runtime/${java.packageName}", AssetManager.ACCESS_STREAMING) }
        catch (e: FileNotFoundException) { throw IOException("APK 未内置 Java ${java.major}（缺少 ${java.packageName}）。", e) }
    }

    // 与 native/runtime/bundled.lock.json 中 Java 25 的原始压缩包一致。
    // 引擎在准备完成后删除此目录，必须与 Java 版的共享运行时分开。
    internal fun prepareRustJava(context: Context) {
        val java = BundledJava.JAVA_25
        val dest = File(RustGame.home(context), "preparer/jre25")
        installImpl(context, java, dest.toPath()) {
            context.assets.open("runtime/${java.packageName}", AssetManager.ACCESS_STREAMING)
        }
        File(dest, ".starling-runtime").writeText(
            "d3eb7afe2240c26728a1bb440502c5f18ac3883e932d202dd7f0c9bcbbce4c37", Charsets.US_ASCII)
    }

    internal fun incompatibility(): String? = incompatibility(DEFAULT)

    internal fun incompatibility(java: BundledJava): String? {
        if (!Process.is64Bit() || "arm64-v8a" !in Build.SUPPORTED_64_BIT_ABIS) return "内置 Java 需要 64 位 ARM 进程。"
        val page = Os.sysconf(OsConstants._SC_PAGESIZE)
        return if (page == 4096L || java.anyPage) null
        else "内置 Java ${java.major} 按 4 KiB 页对齐；当前设备页面大小为 $page 字节，不能运行此版本。"
    }

    private fun index(context: Context, java: BundledJava): Map<String, RuntimeArchive.Member> = indexCache[java] ?: synchronized(this) {
        indexCache[java] ?: context.assets.open("runtime/${java.indexName}").use { RuntimeArchive.index(it, java.indexSha) }
            .also { indexCache = indexCache + (java to it) }
    }

    // 锁覆盖 UI 及 :game 两个进程；新目录完整验收、写好提交标记后才对读取方可见。
    @Synchronized private fun installImpl(context: Context, java: BundledJava, dest: Path = home(context, java).toPath(), open: () -> InputStream): File {
        if (Looper.myLooper() == Looper.getMainLooper()) throw IOException("请在后台线程安装运行时。")
        incompatibility(java)?.let { throw IOException(it) }
        val parent = Files.createDirectories(dest.parent)
        if (!Files.isDirectory(parent, NOFOLLOW_LINKS) || parent.toRealPath() != parent.parent.toRealPath().resolve(parent.fileName))
            throw IOException("运行时目录不是私有普通目录。")
        val members = index(context, java)
        val generation = java.generation
        val lockPath = parent.resolve(".install.lock")
        if (Files.isSymbolicLink(lockPath)) throw IOException("无效的运行时锁文件。")
        RandomAccessFile(lockPath.toFile(), "rw").use { lockFile ->
            lockFile.channel.lock().use {
                val previous = parent.resolve(".previous-$generation")
                if (!Files.exists(dest, NOFOLLOW_LINKS) && Files.isDirectory(previous, NOFOLLOW_LINKS))
                    Files.move(previous, dest, ATOMIC_MOVE)
                if (RuntimeArchive.ready(dest, java.indexSha, members, java.critical)) return dest.toFile()
                // 仅处理本版本安装器自己留下的中断产物；绝不跟随符号链接。
                Files.newDirectoryStream(parent, ".stage-$generation-*").use { entries -> entries.forEach(::removeTree) }
                if (Files.exists(previous, NOFOLLOW_LINKS)) removeTree(previous)
                val stage = Files.createTempDirectory(parent, ".stage-$generation-")
                try {
                    open().use { source ->
                        RuntimeArchive.extract(stage, source, members) { file ->
                            // 只读数据，通过 JNI/dlopen 加载；不授予从数据目录 execve 的权限。
                            if (!file.toFile().setReadOnly()) throw IOException("无法设为只读：${file.fileName}")
                        }
                    }
                    RuntimeArchive.mark(stage, java.indexSha)
                    if (!RuntimeArchive.ready(stage, java.indexSha, members, java.critical)) throw IOException("Java ${java.major} 安装自检未通过。")
                    if (Files.exists(dest, NOFOLLOW_LINKS)) Files.move(dest, previous, ATOMIC_MOVE)
                    try { Files.move(stage, dest, ATOMIC_MOVE) } catch (e: IOException) {
                        if (!Files.exists(dest, NOFOLLOW_LINKS) && Files.exists(previous, NOFOLLOW_LINKS)) Files.move(previous, dest, ATOMIC_MOVE)
                        throw e
                    }
                    if (Files.exists(previous, NOFOLLOW_LINKS)) removeTree(previous)
                    return dest.toFile()
                } finally { if (Files.exists(stage, NOFOLLOW_LINKS)) removeTree(stage) }
            }
        }
    }

    private fun removeTree(path: Path) {
        if (Files.isDirectory(path, NOFOLLOW_LINKS)) Files.newDirectoryStream(path).use { it.forEach(::removeTree) }
        Files.deleteIfExists(path)
    }
}

/** APK 内的索引是信任根；SAF 包内没有任何能自我授权的清单或目标路径。 */
internal object RuntimeArchive {
    data class Member(val size: Long, val sha: String)
    const val MAX_ARCHIVE = 96L * 1024 * 1024
    private const val MAX_FILE = 132L * 1024 * 1024
    private const val MAX_TOTAL = 192L * 1024 * 1024
    private const val MARK = ".runtime-installed"
    private val token = Regex("[A-Za-z0-9_+.\\-]{1,100}")
    private val hex = Regex("[0-9a-f]{64}")
    private fun requireIO(ok: Boolean, why: String) { if (!ok) throw IOException(why) }
    private fun safe(name: String) = name.length in 1..230 && name.split('/').let { parts ->
        parts.size <= 12 && parts.all { token.matches(it) && !it.startsWith('.') }
    }

    internal fun sha(data: ByteArray): String = hexOf(MessageDigest.getInstance("SHA-256").digest(data))
    private fun hexOf(bytes: ByteArray): String = buildString(bytes.size * 2) {
        val digits = "0123456789abcdef"
        for (byte in bytes) { val n = byte.toInt() and 255; append(digits[n ushr 4]); append(digits[n and 15]) }
    }

    fun index(input: InputStream, expected: String): Map<String, Member> {
        val bytes = java.io.ByteArrayOutputStream()
        boundedCopy(input, bytes, 96L * 1024)
        val data = bytes.toByteArray()
        requireIO(sha(data) == expected, "APK 内运行时索引摘要不符。")
        val result = LinkedHashMap<String, Member>()
        var total = 0L
        for (line in data.toString(Charsets.US_ASCII).removeSuffix("\n").split('\n')) {
            val fields = line.split('\t')
            requireIO(fields.size == 3 && result.size < 512, "无效的运行时索引。")
            val (hash, raw, path) = fields
            val size = raw.toLongOrNull() ?: throw IOException("无效的成员大小。")
            requireIO(safe(path) && hex.matches(hash) && size in 0..MAX_FILE && !result.containsKey(path), "无效的成员记录。")
            total += size
            requireIO(total <= MAX_TOTAL, "运行时展开容量超限。")
            result[path] = Member(size, hash)
        }
        return result
    }

    internal fun boundedCopy(input: InputStream, output: OutputStream, limit: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var size = 0L
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - size + 1).toInt())
            if (count < 0) return size
            requireIO(count > 0 && size + count <= limit, "输入停滞或超过允许的大小。")
            output.write(buffer, 0, count)
            size += count
        }
    }

    // 在 ZipFile 分配中央目录之前，限定 EOCD 中的条目数及目录大小；本格式不接受多卷、ZIP64 或注释。
    private fun checkDirectory(archive: Path, count: Int) {
        RandomAccessFile(archive.toFile(), "r").use { file ->
            val end = file.length() - 22
            requireIO(end >= 0, "不是完整的运行时 ZIP。")
            file.seek(end)
            val bytes = ByteArray(22).also(file::readFully)
            val b = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val signature = b.int
            val disk = b.short.toInt() or b.short.toInt()
            val local = b.short.toInt() and 65535
            val total = b.short.toInt() and 65535
            val size = b.int.toLong() and 0xffffffffL
            val start = b.int.toLong() and 0xffffffffL
            requireIO(signature == 0x06054b50 && disk == 0 && local == count && total == count &&
                size in (count * 46L)..(256L * 1024) && start + size == end && b.short.toInt() == 0,
                "内置 Java 资产与固定清单不符。")
        }
    }

    fun extract(stage: Path, input: InputStream, index: Map<String, Member>, finish: (Path) -> Unit = {}) {
        requireIO(Files.isDirectory(stage, NOFOLLOW_LINKS), "无效的暂存目录。")
        Files.newDirectoryStream(stage).use { if (it.iterator().hasNext()) throw DirectoryNotEmptyException(stage.toString()) }
        val archive = stage.resolve(".input.zip")
        try {
            Files.newOutputStream(archive, CREATE_NEW, WRITE).use { boundedCopy(input, it, MAX_ARCHIVE) }
            // 读取中央目录与数据记录；拒绝残缺/重复/额外成员，且不使用归档中的链接或权限属性。
            checkDirectory(archive, index.size)
            java.util.zip.ZipFile(archive.toFile()).use { central ->
                requireIO(central.size() == index.size, "ZIP 文件数量与固定清单不符。")
                val names = HashSet<String>()
                for (entry in central.entries()) {
                    val member = index[entry.name] ?: throw IOException("ZIP 含有未授权的路径。")
                    requireIO(safe(entry.name) && names.add(entry.name) && !entry.isDirectory && entry.size == member.size &&
                        entry.method in setOf(ZipEntry.DEFLATED, ZipEntry.STORED), "ZIP 成员与固定清单不符。")
                }
            }
            val seen = HashSet<String>()
            val base = stage.toRealPath()
            ZipInputStream(Files.newInputStream(archive).buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    val member = index[name] ?: throw IOException("ZIP 含有未授权的路径。")
                    requireIO(safe(name) && seen.add(name) && !entry.isDirectory, "ZIP 成员重复或路径不安全。")
                    val file = base.resolve(name).normalize()
                    val parent = Files.createDirectories(file.parent)
                    requireIO(file.startsWith(base) && parent.toRealPath() == parent, "ZIP 路径越出私有暂存区。")
                    val digest = MessageDigest.getInstance("SHA-256")
                    val size = Files.newOutputStream(file, CREATE_NEW, WRITE).use { out ->
                        boundedCopy(java.security.DigestInputStream(zip, digest), out, member.size)
                    }
                    requireIO(size == member.size && hexOf(digest.digest()) == member.sha, "JRE 文件完整性校验失败：$name")
                    zip.closeEntry()
                    finish(file)
                }
            }
            requireIO(seen.size == index.size, "ZIP 数据记录缺少必需文件。")
        } finally { Files.deleteIfExists(archive) }
    }

    fun mark(root: Path, generation: String) { Files.write(root.resolve(MARK), generation.toByteArray(Charsets.US_ASCII), CREATE_NEW, WRITE) }

    fun ready(root: Path, generation: String, members: Map<String, Member>, required: List<String>): Boolean {
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) return false
        val marker = root.resolve(MARK)
        if (!Files.isRegularFile(marker, NOFOLLOW_LINKS) || Files.size(marker) != generation.length.toLong() ||
            !Files.readAllBytes(marker).contentEquals(generation.toByteArray(Charsets.US_ASCII))) return false
        val base = root.toRealPath()
        return required.all { name ->
            val f = base.resolve(name)
            Files.isRegularFile(f, NOFOLLOW_LINKS) && f.toRealPath() == f && Files.size(f) == members[name]?.size
        }
    }
}
