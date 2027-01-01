/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 设置 → 个性化 → 主页：「读取本地文件」与「联网更新」的网页主页。
 * WebView 不开放文件访问、不注入任何 JS 接口；本地 html 以文本方式载入，链接一律交给系统浏览器。
 */
package dev.zpcl.nextlab

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun PclCustomHome(modifier: Modifier) {
    val context = LocalContext.current
    val type = PclPersonalize.homeType
    val url = PclPersonalize.homeNet.trim()
    var html by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(type, url, PclPersonalize.homeVersion) {
        html = null; problem = null
        if (type == PclHomeType.LOCAL) {
            val file = PclPersonalize.homeFile(context)
            html = withContext(Dispatchers.IO) { runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull() }
            if (html == null) problem = "还没有选择本地主页文件。到「设置 → 个性化 → 主页」点「选择本地主页文件」导入一个 .html。"
        } else if (!(url.startsWith("https://") || url.startsWith("http://"))) {
            problem = "联网主页的下载地址需要以 http:// 或 https:// 开头。到「设置 → 个性化 → 主页」填写。"
        }
    }
    problem?.let { msg ->
        PclPageScroll(modifier) { PclHint(msg, theme = PclHintTheme.Yellow) }
        return
    }
    if (type == PclHomeType.LOCAL && html == null) { Box(modifier); return }
    var allowed by remember(type, url, html, PclPersonalize.homeVersion) { mutableStateOf<Boolean?>(null) }
    if (allowed != true) {
        if (allowed == null) {
            val local = type == PclHomeType.LOCAL
            PclMsgDialog(title = if (local) "是否运行主页文件？" else "是否打开主页链接？",
                onDismiss = { allowed = false }, buttons = {
                    PclMsgButton("取消") { allowed = false }
                    PclMsgButton("打开", PclColorState.Highlight) { allowed = true }
                }) {
                PclMsgText(if (local) "自定义主页将运行 home.html 中的脚本。请确认文件来源可信。"
                    else "自定义主页将加载以下网页并运行其中的脚本。\n\n$url")
            }
        } else {
            PclPageScroll(modifier) {
                PclButton("打开自定义主页") { allowed = null }
            }
        }
        return
    }
    Box(modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize().padding(start = 10.dp, end = 10.dp, top = 6.dp),
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(AndroidColor.TRANSPARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        // 主页里的链接不在启动器里打开，交给系统浏览器
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame || !request.hasGesture()) return false
                            OpenConfirmation.link(ctx, "自定义主页", request.url.toString())
                            return true
                        }
                    }
                }
            },
            update = { web ->
                val key = "$type|$url|${PclPersonalize.homeVersion}|${html?.hashCode()}"
                if (web.tag != key) {
                    web.tag = key
                    if (type == PclHomeType.LOCAL) web.loadDataWithBaseURL(null, html.orEmpty(), "text/html", "utf-8", null)
                    else web.loadUrl(url)
                }
            },
            onRelease = { it.destroy() },
        )
    }
}
