/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 版本安装失败的独立弹窗：PCL 的错误 MsgBox 版式（标题 + 可滚动正文 + 右下按钮），独立重写。
 */
package dev.zpcl.nextlab

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import dev.zpcl.nextlab.pcltheme.pclPalette

@Composable
internal fun PclInstallFailedDialog(title: String = "安装失败", version: String?, step: String?, message: String,
                                    onViewTasks: () -> Unit, onDismiss: () -> Unit) {
    val p = pclPalette
    val context = LocalContext.current
    val head = listOfNotNull(version?.let { "版本「$it」安装失败" }, step?.let { "出错步骤：$it" }).joinToString("，")
    PclMsgDialog(title = title, onDismiss = onDismiss, buttons = { msg ->
        PclMsgButton("确定", PclColorState.Highlight) { msg.close() }
        PclMsgButton("查看任务") { msg.close(onViewTasks) }
        PclMsgButton("复制错误") {
            val text = listOf(head, message).filter { it.isNotEmpty() }.joinToString("\n")
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("安装失败", text))
            PclToastHost.push("已复制错误信息", PclToastTheme.Blue)
        }
    }) {
        if (head.isNotEmpty()) PclMsgText(head, color = p.gray2, fontSize = 13)
        SelectionContainer { PclMsgText(message) }
        PclMsgText("已下载的文件会保留，重新安装时会跳过。", last = true, color = p.gray2, fontSize = 13)
    }
}
