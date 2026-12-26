package dev.zpcl.nextlab

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** 只向新建私有实例发布已校验的普通文件；已存在的版本目录可能含存档，永不覆盖、修复或清空。 */
internal object GameInstall {
    private const val RESERVE = 16L * 1024 * 1024

    fun gameRoot(context: Context, versionId: String): File =
        gameRoot(context.noBackupFilesDir.canonicalFile, VanillaRelease.official(versionId))

    internal fun gameRoot(privateDir: File, release: VanillaRelease): File = gameChild(privateDir, "games/${release.id}")

    internal fun inspect(privateDir: File, release: VanillaRelease): PreparedGame {
        val root = gameRoot(privateDir, release)
        require(Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)) { "尚无可检查的本地游戏实例" }
        return PreparedGame.verify(root, release, { openGameFile(root, it) })
    }

    @Synchronized internal fun install(privateDir: File, release: VanillaRelease, input: InputStream): PreparedGame {
        val root = gameRoot(privateDir, release)
        val parent = Files.createDirectories(root.toPath().parent)
        val lock = parent.resolve(".import.lock")
        // 文件锁只协调本应用安装器；输入 URI 从未转换成路径，锁和暂存区均在应用私有目录中。
        FileChannel.open(lock, CREATE, WRITE, NOFOLLOW_LINKS).use { channel -> channel.lock().use {
            val work = parent.resolve(".incoming-${release.id}")
            removeScratch(work)
            require(Files.notExists(root.toPath(), NOFOLLOW_LINKS)) { "不能新建该版本的私有目录，未覆盖任何文件；如已导入，请使用“检查已导入的游戏文件”" }
            Files.createDirectory(work)
            try {
                val archive = work.resolve("selected.zip")
                val payload = Files.createDirectory(work.resolve("files"))
                val available = work.toFile().usableSpace
                val limit = if (available > 0) minOf(MAX_GAME_BYTES, (available - RESERVE).coerceAtLeast(0L)) else MAX_GAME_BYTES
                Files.newOutputStream(archive, CREATE_NEW, WRITE).use { out -> transferGameBytes(input, out, limit, ByteArray(64 * 1024)) }
                val count = checkCentralDirectory(archive)
                val verified = ZipFile(archive.toFile()).use { zip ->
                    val source = GameZip(zip, release, count)
                    PreparedGame.verify(root, release, source::open, payload.toFile()) { required, optional ->
                        source.checkInventory(required, optional)
                        val free = work.toFile().usableSpace
                        if (free > 0 && free < required.sumOf { it.size } + 128 * 1024 + RESERVE)
                            throw IOException("应用私有空间不足，无法暂存校验后的游戏文件")
                    }
                }
                Files.delete(archive)
                Files.move(payload, root.toPath(), ATOMIC_MOVE)
                return verified
            } finally {
                removeScratch(work)
            }
        } }
    }

    // 仅删除本安装器一个固定的暂存区，不跟随链接，也不遍历 games/<版本> 或用户选中的源。
    private fun removeScratch(work: Path) {
        if (!Files.exists(work, NOFOLLOW_LINKS)) return
        var visited = 0
        fun remove(path: Path, depth: Int) {
            visited++
            if (visited > MAX_GAME_ENTRIES * 2 + 16 || depth > 24) throw IOException("私有暂存目录结构异常，已停止清理")
            if (Files.isDirectory(path, NOFOLLOW_LINKS)) Files.newDirectoryStream(path).use { entries ->
                for (child in entries) remove(child, depth + 1)
            }
            Files.delete(path)
        }
        remove(work, 0)
    }
}

// 在 ZipFile 分配索引前检查实际中央目录长度、记录数和各记录的边界。不接受多卷、ZIP64、加密或归档注释。
private fun checkCentralDirectory(archive: Path): Int = RandomAccessFile(archive.toFile(), "r").use { f ->
    val end = f.length() - 22
    require(end >= 0) { "所选文件不是完整的普通 ZIP" }
    val bytes = ByteArray(46)
    val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    fun u16(at: Int) = b.getShort(at).toInt() and 0xffff
    fun u32(at: Int) = b.getInt(at).toLong() and 0xffffffffL
    f.seek(end); f.readFully(bytes, 0, 22)
    val count = u16(10)
    val size = u32(12)
    val start = u32(16)
    require(b.getInt(0) == 0x06054b50 && u16(4) == 0 && u16(6) == 0 && u16(8) == count && u16(20) == 0 &&
        count in 1..MAX_GAME_ENTRIES && size in (46L * count)..(2L * 1024 * 1024) && start + size == end) {
        "仅支持有界的单卷普通 ZIP（不含 ZIP64 或归档注释）"
    }
    f.seek(start)
    repeat(count) {
        require(f.filePointer + 46 <= end) { "ZIP 中央目录被截断" }
        f.readFully(bytes)
        val name = u16(28)
        val next = f.filePointer + name + u16(30) + u16(32)
        val kind = (b.getInt(38) ushr 16) and 0xf000
        require(b.getInt(0) == 0x02014b50 && name in 1..332 && next <= end && u16(34) == 0 && u32(42) < start &&
            (u16(8) and 0x080e.inv()) == 0 && (kind == 0 || kind == 0x4000 || kind == 0x8000)) {
            "ZIP 含无效目录记录、加密、链接或特殊文件"
        }
        f.seek(next)
    }
    require(f.filePointer == end) { "ZIP 中央目录记录数量不符" }
    count
}

private class GameZip(private val zip: ZipFile, private val release: VanillaRelease, count: Int) {
    private val files = HashMap<String, ZipEntry>()
    private val dirs = HashSet<String>()

    init {
        require(zip.size() == count) { "ZIP 条目数量不符" }
        val bare = zip.getEntry(release.metadataPath)?.isDirectory == false
        val wrapped = zip.getEntry(".minecraft/${release.metadataPath}")?.isDirectory == false
        require(bare != wrapped) { "ZIP 根目录或 .minecraft/ 中必须恰有一份 ${release.metadataPath}" }
        val prefix = if (wrapped) ".minecraft/" else ""
        var total = 0L
        for (entry in zip.entries()) {
            val raw = entry.name
            require(raw.startsWith(prefix)) { "ZIP 混用了不同的游戏根目录" }
            val path = raw.removePrefix(prefix).removeSuffix("/")
            val wrapper = wrapped && raw == prefix
            require((wrapper || plainGamePath(path)) && (entry.method == ZipEntry.STORED || entry.method == ZipEntry.DEFLATED) &&
                entry.size in 0..MAX_GAME_FILE && entry.compressedSize in 0..(MAX_GAME_FILE + 1024 * 1024)) { "ZIP 含不受支持的路径、压缩方式或文件大小" }
            total += entry.size
            require(total <= MAX_GAME_BYTES) { "ZIP 展开总量超限" }
            if (entry.isDirectory) {
                require(entry.size == 0L && path !in files && dirs.add(path)) { "ZIP 目录记录重复或非空" }
            } else {
                require(path !in dirs && files.put(path, entry) == null) { "ZIP 文件路径重复或与目录冲突" }
            }
        }
    }

    fun open(path: String): InputStream = zip.getInputStream(files[path] ?: error("ZIP 缺少游戏文件：$path"))

    fun checkInventory(required: List<GameFileSpec>, optional: List<GameFileSpec>) {
        val allowedFiles = HashMap<String, Long>()
        allowedFiles[release.metadataPath] = files.getValue(release.metadataPath).size
        for (spec in required + optional) allowedFiles[spec.path] = spec.size
        require(required.all { files.containsKey(it.path) }) { "ZIP 缺少所选版本的客户端、依赖或资源对象" }
        require(files.all { (path, entry) -> allowedFiles[path] == entry.size }) {
            "ZIP 含清单外文件或文件大小不匹配；不要选择整个启动器备份、存档、模组或账号文件"
        }
        val allowedDirs = hashSetOf("")
        for (path in allowedFiles.keys) {
            var i = path.indexOf('/')
            while (i >= 0) { allowedDirs.add(path.substring(0, i)); i = path.indexOf('/', i + 1) }
        }
        require(allowedDirs.containsAll(dirs)) { "ZIP 含不属于该游戏版本的目录" }
        // 官方桌面专属依赖和日志配置允许出现在归档中，但不打开、不复制，也不用于 Android 的 classpath。
    }
}
