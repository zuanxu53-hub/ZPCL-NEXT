package dev.zpcl.nextlab

import android.content.Context
import android.os.Build
import android.os.Process
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.Collections
import java.util.UUID

/** 仅由已完成正版登录、授权及所有权检查的调用方提供。此类型不认证账号，也不保存或打印令牌。 */
internal class AuthenticatedGameSession(
    val username: String, val uuid: UUID, internal val accessToken: String,
    val clientId: String? = null, val xuid: String? = null
) {
    init {
        require(Regex("[A-Za-z0-9_]{1,16}").matches(username) && uuid != UUID(0, 0)) { "玩家资料无效" }
        require(accessToken.length in 16..16384 && accessToken.first().isLetterOrDigit() &&
            accessToken.all { it.code in 33..126 }) { "需要调用方提供有效游戏会话" }
        require(clientId == null || Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}").matches(clientId)) { "clientId 格式无效" }
        require(xuid == null || Regex("[0-9]{1,20}").matches(xuid)) { "XUID 格式无效" }
    }
}

internal data class VanillaRelease(val id: String, val javaMajor: Int, val indexId: String, val metadataSha256: String) {
    val metadataPath get() = "versions/$id/$id.json"
    val clientPath get() = "versions/$id/$id.jar"

    companion object {
        // 原始 UTF-8 字节来自 piston-meta.mojang.com/mc/game/version_manifest_v2.json 指向的官方版本 JSON。
        // 对应 Mojang SHA-1：b5489b3b37d583dd6d6e6c4b8db4e02784b01efb、dfd8a7b2515a97eeea2c32af7645bc7794911eec。
        fun official(id: String): VanillaRelease = when (id) {
            "1.20.1" -> VanillaRelease(id, 17, "5", "c7d18e131f8d5d450eb712c2b8cbc94b54d46f0973d828c230b4eff0d2f49f22")
            "1.21.1" -> VanillaRelease(id, 21, "17", "bb0a1413744530df54451e4f973bac81b1e27477999e79cfe7e66aaf6d4db6e6")
            else -> throw IllegalArgumentException("仅支持原版 1.20.1 和 1.21.1")
        }
    }
}

private const val MAIN = "net.minecraft.client.main.Main"
internal const val MAX_GAME_FILE = 64L * 1024 * 1024
internal const val MAX_GAME_BYTES = 1280L * 1024 * 1024
internal const val MAX_GAME_ENTRIES = 8192
private val sha1Pattern = Regex("[0-9a-f]{40}")
private val component = Regex("[A-Za-z0-9_][A-Za-z0-9._+-]{0,127}")

internal fun plainGamePath(name: String): Boolean = name.length in 1..320 && name.split('/').let { parts ->
    parts.size <= 20 && parts.all { component.matches(it) && !it.endsWith('.') }
}

/** root 是应用私有的规范绝对路径；不跟随其中任何一级符号链接。 */
internal fun gameChild(root: File, relative: String): File {
    require(plainGamePath(relative)) { "游戏文件路径无效" }
    var path = root.toPath()
    for (part in relative.split('/')) {
        path = path.resolve(part)
        require(!Files.isSymbolicLink(path)) { "游戏目录不能含符号链接" }
    }
    val file = path.toFile()
    require(file.canonicalFile == file.absoluteFile && file.toPath().startsWith(root.toPath())) { "游戏路径不在私有目录内" }
    return file
}

internal fun transferGameBytes(input: InputStream, output: OutputStream?, limit: Long, buffer: ByteArray,
                               digest: MessageDigest? = null): Long {
    require(limit in 0..MAX_GAME_BYTES && buffer.isNotEmpty()) { "读取限额无效" }
    var total = 0L
    while (true) {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("游戏文件操作已中止")
        val count = minOf(buffer.size.toLong(), limit - total + 1).toInt()
        val n = input.read(buffer, 0, count)
        if (n == -1) return total
        require(n in 1..count && total + n <= limit) { "输入停滞或游戏文件超出大小限制" }
        output?.write(buffer, 0, n)
        digest?.update(buffer, 0, n)
        total += n
    }
}

private fun ByteArray.hex(): String = buildString(size * 2) {
    val digits = "0123456789abcdef"
    for (byte in this@hex) { append(digits[(byte.toInt() ushr 4) and 15]); append(digits[byte.toInt() and 15]) }
}

private fun ByteArray.digest(algorithm: String) = MessageDigest.getInstance(algorithm).digest(this).hex()
private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject ?: error("缺少元数据对象：$key")
private fun JsonObject.text(key: String) = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: error("元数据字段无效：$key")
private fun JsonObject.number(key: String) = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toLongOrNull() ?: error("元数据数字无效：$key")

private fun jsonObject(bytes: ByteArray): JsonObject = JsonReader(bytes.decodeToString(throwOnInvalidSequence = true).reader()).use { reader ->
    reader.strictness = Strictness.STRICT
    val value = JsonParser.parseReader(reader)
    require(value.isJsonObject && reader.peek() == JsonToken.END_DOCUMENT) { "元数据不是单个 JSON 对象" }
    value.asJsonObject
}

internal data class GameFileSpec(val path: String, val sha1: String, val size: Long) {
    init { require(plainGamePath(path) && sha1Pattern.matches(sha1) && size in 1..MAX_GAME_FILE) { "文件描述无效" } }
}
private fun JsonObject.spec(path: String) = GameFileSpec(path, text("sha1"), number("size"))

private class VanillaLayout(release: VanillaRelease, data: ByteArray) {
    val client: GameFileSpec
    val index: GameFileSpec
    val libraries = ArrayList<GameFileSpec>()
    val ignored = ArrayList<GameFileSpec>()
    private val assetTotal: Long

    init {
        // 先固定信任根再解释路径、哈希和依赖；绝不执行所选 ZIP 的 arguments、URL 或 logging.argument。
        require(data.digest("SHA-256") == release.metadataSha256) { "版本 JSON 与支持的 Mojang 原始文件不一致" }
        val root = jsonObject(data)
        require(root.text("id") == release.id && root.text("type") == "release" && root.text("mainClass") == MAIN &&
            !root.has("inheritsFrom") && !root.has("jar") && !root.has("minecraftArguments") &&
            root.obj("javaVersion").number("majorVersion") == release.javaMajor.toLong()) { "不支持此版本、主类或 Java 要求" }
        client = root.obj("downloads").obj("client").spec(release.clientPath)
        val asset = root.obj("assetIndex")
        require(asset.text("id") == release.indexId && root.text("assets") == release.indexId) { "资源索引 ID 不匹配" }
        index = asset.spec("assets/indexes/${release.indexId}.json")
        assetTotal = asset.number("totalSize")
        require(index.size <= 1024 * 1024 && assetTotal in 1..MAX_GAME_BYTES) { "资源索引超限" }
        val libs = root.getAsJsonArray("libraries")
        require(libs.size() in 1..256) { "依赖数量无效" }
        val paths = HashSet<String>()
        for (entry in libs) {
            val lib = entry.asJsonObject
            val coord = lib.text("name").split(':')
            require(coord.size in 3..4 && coord.all { component.matches(it) }) { "只支持标准 Maven 依赖" }
            val (group, artifact, version) = coord
            val classifier = if (coord.size == 4) "-${coord[3]}" else ""
            val relative = "${group.replace('.', '/')}/$artifact/$version/$artifact-$version$classifier.jar"
            val descriptor = lib.obj("downloads").obj("artifact")
            require(descriptor.text("path") == relative && paths.add(relative)) { "依赖路径或坐标不匹配" }
            val file = descriptor.spec("libraries/$relative")
            // 这两个固定版本的有规则依赖全部是桌面专属项。即使标有 linux-aarch_64 也不能作 Android 原生库。
            if (lib.has("rules") || coord.size == 4) ignored.add(file) else libraries.add(file)
        }
        require(libraries.isNotEmpty()) { "没有可用的跨平台依赖" }
        root.getAsJsonObject("logging")?.let {
            val log = it.obj("client").obj("file")
            require(log.text("id") == "client-1.12.xml") { "未知日志配置" }
            ignored.add(log.spec("assets/log_configs/client-1.12.xml"))
        }
    }

    fun objects(bytes: ByteArray): List<GameFileSpec> {
        require(bytes.size.toLong() == index.size && bytes.digest("SHA-1") == index.sha1) { "资源索引校验失败" }
        val entries = jsonObject(bytes).obj("objects").entrySet()
        require(entries.size in 1..MAX_GAME_ENTRIES) { "资源对象数量超限" }
        val hashes = LinkedHashMap<String, GameFileSpec>()
        var total = 0L
        for ((name, value) in entries) {
            require(plainGamePath(name)) { "逻辑资源名无效" }
            val hash = value.asJsonObject.text("hash")
            require(sha1Pattern.matches(hash)) { "资源对象哈希无效" }
            val file = GameFileSpec("assets/objects/${hash.take(2)}/$hash", hash, value.asJsonObject.number("size"))
            require(hashes.put(hash, file)?.let { it == file } != false) { "同一资源哈希声明了不同大小" }
            total += file.size
            require(total <= MAX_GAME_BYTES) { "资源总量超限" }
        }
        require(total == assetTotal) { "资源索引不完整" }
        return hashes.values.toList()
    }
}

/** 文件已逐个验证，并不表示 JVM、窗口桥、登录状态或游戏已就绪。 */
internal class PreparedGame private constructor(
    val root: File, private val release: VanillaRelease, val classpath: List<File>, val assetObjectCount: Int
) {
    val versionId get() = release.id
    val javaMajor get() = release.javaMajor
    val assetIndexId get() = release.indexId
    val libraryCount get() = classpath.size - 1

    /** 返回含令牌的 JLI argv（包括 argv[0]）。只可交给可信的进程内桥；禁止落盘、日志和外部 Intent。 */
    fun jliArgv(context: Context, runtime: RuntimeRelease, memoryMiB: Int, session: AuthenticatedGameSession): Array<String> {
        require(release == VanillaRelease.official(versionId) && root == GameInstall.gameRoot(context, versionId)) { "实例不属于本应用" }
        require(Process.is64Bit() && Build.SUPPORTED_64_BIT_ABIS.firstOrNull() == "arm64-v8a") { "仅支持 Android arm64-v8a 进程" }
        return buildArgv(runtime, File(context.applicationInfo.nativeLibraryDir), memoryMiB, session)
    }

    internal fun buildArgv(runtime: RuntimeRelease, nativeDir: File, memoryMiB: Int, session: AuthenticatedGameSession): Array<String> {
        val major = runtime.version.takeWhile { it.isDigit() }
        require(Regex("[0-9]+([.+-][A-Za-z0-9.+_-]+)?").matches(runtime.version) && major == javaMajor.toString() &&
            runtime.arch in setOf("aarch64", "arm64", "arm64-v8a")) { "此实例需要 arm64 Java $javaMajor" }
        require(memoryMiB in 256..16384 && nativeDir.isAbsolute && nativeDir.isDirectory) { "内存或 APK 原生库目录无效" }
        require(classpath.none { File.pathSeparatorChar in it.absolutePath }) { "类路径含非法分隔符" }
        return buildList {
            addAll(listOf("java", "-Xmx${memoryMiB}m", "-Djava.library.path=${nativeDir.absolutePath}",
                "-Dorg.lwjgl.librarypath=${nativeDir.absolutePath}", "-Dminecraft.launcher.brand=zpcl-nextlab",
                "-Dminecraft.launcher.version=1", "-cp", classpath.joinToString(File.pathSeparator) { it.absolutePath }, MAIN,
                "--username", session.username, "--version", versionId, "--gameDir", root.absolutePath,
                "--assetsDir", gameChild(root, "assets").absolutePath, "--assetIndex", assetIndexId,
                "--uuid", session.uuid.toString().replace("-", ""), "--accessToken", session.accessToken))
            session.clientId?.let { add("--clientId"); add(it) }
            session.xuid?.let { add("--xuid"); add(it) }
            addAll(listOf("--userType", "msa", "--versionType", "release"))
        }.toTypedArray()
    }

    companion object {
        /** 同一条校验链用于 ZIP 和磁盘；导入时在写入暂存目录的同时计算哈希，不必重复读取约 1 GiB。 */
        internal fun verify(root: File, release: VanillaRelease, open: (String) -> InputStream,
                            stage: File? = null, checkArchive: (List<GameFileSpec>, List<GameFileSpec>) -> Unit = { _, _ -> }): PreparedGame {
            val buffer = ByteArray(64 * 1024)
            fun readSmall(path: String, limit: Long): ByteArray = ByteArrayOutputStream().use { out ->
                open(path).use { transferGameBytes(it, out, limit, buffer) }; out.toByteArray()
            }
            fun destination(path: String): OutputStream? = stage?.let {
                val target = gameChild(it, path).toPath()
                Files.createDirectories(target.parent)
                Files.newOutputStream(target, CREATE_NEW, WRITE)
            }
            val metadata = readSmall(release.metadataPath, 128 * 1024)
            val layout = VanillaLayout(release, metadata)
            val index = readSmall(layout.index.path, layout.index.size)
            val objects = layout.objects(index)
            val required = layout.libraries + layout.client + objects
            val inventory = required + layout.index
            require(inventory.size + 1 <= MAX_GAME_ENTRIES && inventory.sumOf { it.size } + metadata.size <= MAX_GAME_BYTES) {
                "游戏所需文件数量或总大小超限"
            }
            checkArchive(inventory, layout.ignored)
            destination(release.metadataPath)?.use { it.write(metadata) }
            destination(layout.index.path)?.use { it.write(index) }
            val sha1 = MessageDigest.getInstance("SHA-1")
            for (file in required) {
                open(file.path).use { src ->
                    val length = destination(file.path).use { out -> transferGameBytes(src, out, file.size, buffer, sha1) }
                    require(length == file.size && sha1.digest().hex() == file.sha1) { "游戏文件大小或 SHA-1 不匹配：${file.path}" }
                }
            }
            val cp = (layout.libraries + layout.client).map { gameChild(root, it.path) }
            return PreparedGame(root, release, Collections.unmodifiableList(cp), objects.size)
        }
    }
}

internal fun openGameFile(root: File, relative: String): InputStream {
    val path = gameChild(root, relative).toPath()
    require(Files.isRegularFile(path, NOFOLLOW_LINKS)) { "缺少游戏文件：$relative" }
    return Files.newInputStream(path, NOFOLLOW_LINKS)
}
