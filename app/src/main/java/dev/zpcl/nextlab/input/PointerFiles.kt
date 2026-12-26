// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract as Docs
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

internal data class PointerFrame(val bitmap: Bitmap, val hx: Float, val hy: Float)

internal data class PointerSource(val uri: Uri, val folder: Boolean = false, val ini: Uri? = null)

internal object PointerFiles {
    private const val MAX = 16 * 1024 * 1024

    fun load(file: File, kind: CursorKind, targetPx: Int = 96): CursorTrack<PointerFrame>? {
        if (!file.isFile) return null
        val prefix = ByteArray(12)
        file.inputStream().use { it.read(prefix) }
        if (!WindowsCursor.matches(prefix)) {
            val image = decodeBounded(file, 256) ?: return null
            return CursorTrack(listOf(PointerFrame(image, kind.hx / 24, kind.hy / 24)), intArrayOf(0), longArrayOf(1000))
        }
        require(file.length() <= MAX)
        return WindowsCursor.decode(file.readBytes(), targetPx) { w, h, x, y, pixels, png ->
            val bitmap = if (pixels != null) Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
                else requireNotNull(BitmapFactory.decodeByteArray(png!!, 0, png.size))
            PointerFrame(bitmap, x?.toFloat()?.div(w) ?: kind.hx / 24, y?.toFloat()?.div(h) ?: kind.hy / 24)
        }
    }

    private fun InputStream.limited(limit: Int): ByteArray = use {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16384)
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            require(out.size() + n <= limit) { "指针文件过大。" }
            out.write(buffer, 0, n)
        }
        out.toByteArray()
    }

    private fun source(ctx: Context, uri: Uri) = requireNotNull(ctx.contentResolver.openInputStream(uri)) { "无法读取所选文件。" }

    fun single(ctx: Context, uri: Uri, kind: CursorKind) =
        install(ctx, mapOf(kind to "指针")) { source(ctx, uri).limited(MAX) }

    private fun config(name: String) = name.endsWith(".ini") || name.endsWith(".inf")
    private fun relevant(name: String) = config(name) || name.endsWith(".ani") || name.endsWith(".cur")

    // ZIP 内的路径永远不会用作本地写入路径。
    fun open(ctx: Context, pack: PointerSource, selection: PointerSelection? = null): PointerResult {
        if (pack.folder) return folder(ctx, pack.uri, pack.ini, selection)
        val uri = pack.uri
        val tmp = File.createTempFile("pointer", ".zip", ctx.cacheDir)
        try {
            source(ctx, uri).buffered().use { input ->
                input.mark(4)
                val zip = input.read() == 80 && input.read() == 75
                input.reset()
                if (!zip) {
                    input.limited(262144)
                    return PointerResult.NeedsFolder // 单文档授权无法读取同目录素材，需要选择其文件夹。
                }
                tmp.outputStream().use { out ->
                    val buf = ByteArray(32768)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        require(total <= 67108864) { "指针包超过 64 MB。" }
                        out.write(buf, 0, n)
                    }
                }
            }
            val zip = runCatching { ZipFile(tmp) }.getOrElse { ZipFile(tmp, charset("GB18030")) }
            zip.use {
                require(zip.size() <= 4096) { "指针包文件过多。" }
                val files = zip.entries().asSequence().filterNot { it.isDirectory || it.name.startsWith("__MACOSX/") }
                    .groupBy { it.name.replace('\\','/') }
                return fromFiles(ctx, files.keys, null, selection) { name, limit ->
                    val entry = requireNotNull(files[name]?.singleOrNull()) { "缺少文件或文件重名：$name" }
                    zip.getInputStream(entry).limited(limit)
                }
            }
        } finally { tmp.delete() }
    }

    private fun folder(ctx: Context, tree: Uri, ini: Uri?, selection: PointerSelection?): PointerResult {
        val files = mutableMapOf<String, MutableList<Uri>>()
        val columns = arrayOf(Docs.Document.COLUMN_DOCUMENT_ID, Docs.Document.COLUMN_DISPLAY_NAME, Docs.Document.COLUMN_MIME_TYPE)
        var count = 0
        fun scan(id: String, depth: Int, prefix: String) {
            val children = Docs.buildChildDocumentsUriUsingTree(tree, id)
            ctx.contentResolver.query(children, columns, null, null, null)?.use { rows ->
                while (rows.moveToNext()) {
                    require(++count <= 1024) { "请仅选择指针包所在的文件夹。" }
                    val child = rows.getString(0)
                    val name = rows.getString(1) ?: continue
                    if (rows.getString(2) == Docs.Document.MIME_TYPE_DIR) {
                        if (depth < 3) scan(child, depth + 1, "$prefix$name/")
                    } else if (relevant(name.lowercase())) {
                        files.getOrPut(prefix + name) { mutableListOf() }.add(Docs.buildDocumentUriUsingTree(tree, child))
                    }
                }
            }
        }
        scan(Docs.getTreeDocumentId(tree), 0, "")
        return fromFiles(ctx, files.keys, ini?.takeIf { selection == null }?.let { source(ctx, it).limited(262144) }, selection) { name, limit ->
            val doc = requireNotNull(files[name]?.singleOrNull()) { "缺少文件或文件重名：$name" }
            source(ctx, doc).limited(limit)
        }
    }

    private fun fromFiles(
        ctx: Context, names: Set<String>, ini: ByteArray?, selection: PointerSelection?,
        read: (String, Int) -> ByteArray
    ): PointerResult {
        val choices = PointerChoices(names)
        require(choices.cursors.isNotEmpty()) { "没有找到 CUR 或 ANI，请选择包含指针素材的文件夹或 ZIP。" }
        if (selection is PointerSelection.Manual) {
            require(selection.paths.isNotEmpty() && selection.paths.values.all { it in choices.cursors }) {
                "请重新选择包内的指针文件。"
            }
            return PointerResult.Installed(install(ctx, selection.paths) { read(it, MAX) })
        }
        val config = (selection as? PointerSelection.Config)?.path ?: choices.automatic.takeIf { ini == null }
        if (config == null && ini == null) {
            val reason = if (choices.configs.isEmpty()) "未找到安装配置，请为需要更换的指针选择文件。"
                else "找到多个安装配置，请指定要使用的 INI 或 INF，也可以手动分配指针。"
            return PointerResult.Choose(choices, reason)
        }
        return try {
            val bytes = ini ?: read(requireNotNull(config), 262144)
            val mapping = CursorScheme.parse(bytes).mapValues { choices.resolve(config, it.value) }
            PointerResult.Installed(install(ctx, mapping) { read(it, MAX) })
        } catch (e: IllegalArgumentException) {
            if (selection != null) throw e
            PointerResult.Choose(choices, e.message ?: "无法识别配置，请手动选择指针。")
        }
    }

    @Synchronized
    private fun install(ctx: Context, mapping: Map<CursorKind, String>, read: (String) -> ByteArray): Int {
        val dir = CursorKind.ARROW.file(ctx).parentFile!!
        dir.mkdirs()
        val staged = mutableMapOf<File, File>()
        val backups = mutableMapOf<File, File?>()
        var total = 0
        try {
            for ((kind, name) in mapping) {
                val temp = File.createTempFile("pointer", ".tmp", dir)
                staged[kind.file(ctx)] = temp
                val data = read(name)
                total += data.size
                require(total <= 67108864) { "指针包展开后超过 64 MB。" }
                temp.writeBytes(data)
                require(runCatching { load(temp, kind) }.getOrNull() != null) { "$name 无法解码，请检查指针格式和大小。" }
            }
            for ((dest, temp) in staged) {
                val backup = if (dest.exists()) File.createTempFile("pointer", ".bak", dir).also {
                    check(dest.renameTo(it)) { "无法备份原指针。" }
                } else null
                backups[dest] = backup
                check(temp.renameTo(dest)) { "无法保存指针。" }
            }
            backups.values.forEach { it?.delete() }
            return staged.size
        } catch (e: Exception) {
            backups.forEach { (dest, backup) -> if (backup == null) dest.delete() else backup.renameTo(dest) }
            throw e
        } finally { staged.values.forEach { it.delete() } }
    }
}
