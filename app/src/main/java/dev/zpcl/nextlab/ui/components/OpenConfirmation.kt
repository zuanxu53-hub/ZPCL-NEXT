// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.app.Activity
import android.content.*
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast

internal object OpenConfirmation {
    private fun clean(text: String) = text.filterNot { it.isISOControl() ||
        it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }

    fun link(context: Context, source: String, url: String, embedded: (() -> Unit)? = null,
             onFailure: () -> Unit = { Toast.makeText(context, "没有可打开此链接的应用。", Toast.LENGTH_SHORT).show() }): PclMsgBox? {
        val uri = Uri.parse(url).normalizeScheme()
        val scheme = uri.scheme
        val web = scheme == "http" || scheme == "https"
        if (scheme.isNullOrEmpty() || scheme in setOf("javascript","data","file","content","intent","android.resource","about","blob") ||
            clean(url) != url || '\\' in url || (web && (uri.host.isNullOrEmpty() || uri.userInfo != null))) {
            onFailure()
            return null
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        val target = if (web) "网站  " + uri.host + "\n\n$url" else "应用链接  $url"
        return ask(context, if (web) "是否打开链接？" else "是否跳转到其他应用？",
            source, target, intent, embedded, onFailure)
    }

    fun file(context: Context, source: String, uri: Uri, name: String, mime: String,
             onFailure: () -> Unit): PclMsgBox? {
        if (uri.scheme != "content") { onFailure(); return null }
        val folder = mime == DocumentsContract.Document.MIME_TYPE_DIR
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri,mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return ask(context, if (folder) "是否打开文件夹？" else "是否打开文件？", source,
            clean(name) + "\n\n将允许外部应用读取此" + (if (folder) "文件夹。" else "文件。"),
            intent,null,onFailure)
    }

    private fun ask(context: Context, title: String, source: String, target: String,
                    intent: Intent, embedded: (() -> Unit)?, onFailure: () -> Unit): PclMsgBox? {
        var current = context
        while (current is ContextWrapper && current !is Activity) current = current.baseContext
        val host = current as? Activity ?: return null
        if (host.isFinishing || host.isDestroyed) return null
        var answered = false
        fun once(action: () -> Unit) {
            if (answered || host.isFinishing || host.isDestroyed) return
            answered = true
            action()
        }
        val builder = PclMsgBox.Builder(host).setTitle(title)
            .setMessage("来自  " + clean(source) + "\n$target")
            .setNegativeButton("取消") { _, _ -> answered = true }
            .setPositiveButton(if (embedded == null) "打开" else "外部打开") { _, _ ->
                once { try { host.startActivity(intent) } catch (_: RuntimeException) { onFailure() } }
            }
        if (embedded != null) builder.setNeutralButton("内嵌阅读") { _, _ -> once(embedded) }
        return builder.create().apply {
            setOnCancelListener { answered = true }
            show()
        }
    }
}
