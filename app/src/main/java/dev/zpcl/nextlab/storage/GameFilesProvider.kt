/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 把 Android/data/<包名>/files（.minecraft、logs）挂到系统「文件」应用侧栏，
 * 解决 Android 11+ 普通文件管理器进不了 Android/data 的问题（ZL / Pojav 也是这样做的，此处为独立实现）。
 * 只有持有 MANAGE_DOCUMENTS 的系统文档界面能直接调用；每个 documentId 都会核对仍在根目录内。
 */
package dev.zpcl.nextlab

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

class GameFilesProvider : DocumentsProvider() {
    private val rootColumns = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_TITLE,
        Root.COLUMN_SUMMARY, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_AVAILABLE_BYTES)
    private val docColumns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SIZE)

    override fun onCreate(): Boolean = true

    private fun base(): File = (context?.let(GameDirs::externalFiles) ?: throw FileNotFoundException("外部存储不可用")).canonicalFile

    private fun fileOf(id: String): File {
        if (id == ROOT) return base()
        if (!id.startsWith("$ROOT/")) throw FileNotFoundException(id)
        val base = base()
        val f = File(base, id.removePrefix("$ROOT/")).canonicalFile
        if (f == base || !f.toPath().startsWith(base.toPath())) throw FileNotFoundException(id)
        return f
    }

    private fun idOf(file: File): String {
        val base = base()
        val f = file.canonicalFile
        return if (f == base) ROOT else ROOT + "/" + f.relativeTo(base).invariantSeparatorsPath
    }

    // DocumentsUI 通过此路径解析 EXTRA_INITIAL_URI，包含直接定位到根目录的情况。
    override fun findDocumentPath(parentDocumentId: String?, childDocumentId: String): DocumentsContract.Path {
        val parent = fileOf(parentDocumentId ?: ROOT)
        val child = fileOf(childDocumentId)
        if (!parent.isDirectory || !child.exists() || !child.toPath().startsWith(parent.toPath())) {
            throw FileNotFoundException(childDocumentId)
        }
        val path = mutableListOf<String>()
        var current = child
        while (current != parent) {
            path.add(idOf(current))
            current = current.parentFile ?: throw FileNotFoundException(childDocumentId)
        }
        path.add(idOf(parent))
        path.reverse()
        return DocumentsContract.Path(if (parentDocumentId == null) ROOT else null, path)
    }

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(projection ?: rootColumns).apply {
        val base = runCatching { base() }.getOrNull() ?: return@apply
        newRow().add(Root.COLUMN_ROOT_ID, ROOT)
            .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD or Root.FLAG_LOCAL_ONLY)
            .add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
            .add(Root.COLUMN_TITLE, "ZPCL NEXT")
            .add(Root.COLUMN_SUMMARY, "游戏目录 .minecraft 与日志")
            .add(Root.COLUMN_DOCUMENT_ID, ROOT)
            .add(Root.COLUMN_AVAILABLE_BYTES, base.usableSpace)
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: docColumns).also { add(it, fileOf(documentId)) }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        MatrixCursor(projection ?: docColumns).also { c ->
            fileOf(parentDocumentId).listFiles().orEmpty().sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                .forEach { add(c, it) }
        }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val f = fileOf(documentId)
        if (f.isDirectory) throw FileNotFoundException("是文件夹：$documentId")
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode))
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val parent = fileOf(parentDocumentId)
        val name = displayName.replace('/', '_').trim().ifEmpty { "新建" }
        var target = File(parent, name); var n = 1
        while (target.exists()) target = File(parent, "$name ($n)").also { n++ }
        val ok = if (mimeType == Document.MIME_TYPE_DIR) target.mkdirs() else target.createNewFile()
        if (!ok) throw FileNotFoundException("无法创建：$name")
        return idOf(target)
    }

    override fun deleteDocument(documentId: String) {
        if (documentId == ROOT) throw FileNotFoundException("不能删除根目录")
        if (!fileOf(documentId).deleteRecursively()) throw FileNotFoundException("删除失败：$documentId")
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        if (documentId == ROOT) throw FileNotFoundException("不能重命名根目录")
        val f = fileOf(documentId)
        val target = File(f.parentFile, displayName.replace('/', '_'))
        if (target.exists() || !f.renameTo(target)) throw FileNotFoundException("重命名失败：$displayName")
        // 文件管理器把完整实例目录重命名到 versions 下时通知版本列表。
        val id = target.name
        if (target.isDirectory && target.parentFile == File(base(), ".minecraft/versions") &&
            GameLayout.validName(id) && id != RustGame.VERSION && File(target, "$id.json").isFile) {
            context?.getSharedPreferences("external_versions", android.content.Context.MODE_PRIVATE)
                ?.edit()?.putBoolean(id, true)?.apply()
        }
        return idOf(target)
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean =
        runCatching {
            val parent = fileOf(parentDocumentId)
            val child = fileOf(documentId)
            idOf(parent) == parentDocumentId && idOf(child) == documentId &&
                child.toPath().startsWith(parent.toPath())
        }.getOrDefault(false)

    override fun getDocumentType(documentId: String): String = mime(fileOf(documentId))

    private fun mime(f: File): String = when {
        f.isDirectory -> Document.MIME_TYPE_DIR
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase())
            ?: if (f.extension.lowercase() in setOf("log", "txt", "json", "toml", "cfg", "properties")) "text/plain" else "application/octet-stream"
    }

    private fun add(c: MatrixCursor, f: File) {
        val dir = f.isDirectory
        var flags = 0
        if (dir) flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE
        else if (f.canWrite()) flags = flags or Document.FLAG_SUPPORTS_WRITE
        if (idOf(f) != ROOT) flags = flags or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, idOf(f))
            .add(Document.COLUMN_MIME_TYPE, mime(f))
            .add(Document.COLUMN_DISPLAY_NAME, if (idOf(f) == ROOT) "ZPCL NEXT" else f.name)
            .add(Document.COLUMN_LAST_MODIFIED, f.lastModified())
            .add(Document.COLUMN_FLAGS, flags)
            .add(Document.COLUMN_SIZE, if (dir) null else f.length())
    }

    private companion object { const val ROOT = "zpcl" }
}
