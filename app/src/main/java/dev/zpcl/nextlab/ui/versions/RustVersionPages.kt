// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.*

@Composable
internal fun RustResourceExport(actions: DeskActions, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(RustInstanceFiles.groups.keys - setOf("saves","screenshots")) }
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            busy = true
            val groups = selected
            scope.launch {
                try {
                    val count = withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri,"wt")?.use {
                            RustInstanceFiles.export(RustGame.home(context),groups,it)
                        } ?: error("无法创建文件")
                    }
                    actions.notice("导出完成", if (count > 0) "已导出 $count 个文件。" else "所选目录没有文件，生成的压缩包为空。")
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { actions.notice("导出失败",e.message.orEmpty()) }
                finally { busy = false }
            }
        }
    }
    PclPageScroll(modifier) {
        PclCard(title = "导出 Rust 资源备份", modifier = Modifier.fillMaxWidth()) {
            PclText("仅打包勾选的资源，保留游戏目录结构。存档和截图可能含有个人信息，分享前请检查。",
                color = pclPalette.gray2, fontSize = 12)
            RustInstanceFiles.groups.forEach { (folder,name) ->
                PclCheckBox(name,folder in selected,Modifier.padding(vertical = 6.dp),enabled = !busy) {
                    selected = if (it) selected + folder else selected - folder
                }
            }
        }
        Box(Modifier.fillMaxWidth(),contentAlignment = Alignment.Center) {
            PclButton(if (busy) "正在导出…" else "开始导出",enabled = !busy && selected.isNotEmpty(),
                colorState = PclColorState.Highlight) { picker.launch("Minecraft-26.3-Rust.zip") }
        }
    }
}
