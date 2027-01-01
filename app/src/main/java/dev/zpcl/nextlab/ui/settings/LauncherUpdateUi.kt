// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.LauncherUpdate.Stage
import kotlinx.coroutines.delay

@Composable
internal fun LauncherUpdateSettings() {
    val context = LocalContext.current
    val prefs = remember { LauncherUpdate.prefs(context) }
    var auto by remember { mutableStateOf(prefs.getBoolean("auto", false)) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        PclText("当前版本  ${BuildConfig.VERSION_NAME}  ·  ARM64", Modifier.weight(1f))
        PclButton("检查更新", colorState = PclColorState.Highlight) {
            LauncherUpdate.checkNow(context, false)
        }
    }
    PclCheckBox("启动时自动检查更新（每天一次）", auto, Modifier.padding(top = 6.dp)) {
        auto = it
        prefs.edit().putBoolean("auto", it).apply()
    }
    PclTextAction("查看 GitHub 发布页") {
        OpenConfirmation.link(context, "启动器更新", LauncherUpdate.page)
    }
}

@Composable
internal fun LauncherUpdateHost() {
    val context = LocalContext.current
    val updater = LauncherUpdate
    LaunchedEffect(Unit) {
        delay(3500)
        updater.checkNow(context, true)
    }
    val stage = updater.stage
    if (stage == Stage.Idle) return
    val update = updater.release
    val busy = stage == Stage.Checking || stage == Stage.Downloading
    PclMsgDialog(
        title = when (stage) {
            Stage.Available -> "发现新版本 ${update?.tag}"
            Stage.Downloading -> "下载启动器更新"
            Stage.Ready -> "更新包已就绪"
            else -> "启动器更新"
        },
        onDismiss = { if (busy) updater.cancel() else updater.dismiss() },
        buttons = { msg ->
            PclMsgButton(if (busy) "取消" else if (stage == Stage.Message) "关闭" else "稍后") { msg.close() }
            when (stage) {
                Stage.Available -> PclMsgButton("下载更新", PclColorState.Highlight) { updater.download(context) }
                Stage.Ready -> PclMsgButton("继续安装", PclColorState.Highlight) { updater.install(context) }
                Stage.Message -> PclMsgButton("查看发布页") {
                    msg.close { OpenConfirmation.link(context, "启动器更新", updater.page) }
                }
                else -> Unit
            }
        }
    ) {
        when (stage) {
            Stage.Checking -> PclMsgText("正在检查 GitHub 正式发布…")
            Stage.Available -> if (update != null) {
                PclMsgText("${BuildConfig.VERSION_NAME} → ${update.tag}　·　${update.size / 1048576} MiB")
                PclMsgText(update.notes.ifBlank { "此版本未填写更新说明。" }, last = true)
            }
            Stage.Downloading -> PclMsgText(if (updater.percent == 100) "正在校验文件与签名…"
                else "正在下载 ${update?.tag}　${updater.percent}%")
            Stage.Ready -> PclMsgText("已校验 ${update?.tag} 的完整性与签名。点击「继续安装」打开系统安装程序。若提示授权，请允许安装后返回，再点一次「继续安装」。")
            Stage.Message -> PclMsgText(updater.info)
        }
    }
}
