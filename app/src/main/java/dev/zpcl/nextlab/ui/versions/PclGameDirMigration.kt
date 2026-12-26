/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 一次性搬迁：旧版内部 no_backup/minecraft → Android/data/<包名>/files/.minecraft。
 * 与首次解压 Java 同一套 PCL 卡片 + 模态遮罩；打开即开始，失败可重试或下次再搬。
 */
package dev.zpcl.nextlab

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun GameDirMigration(target: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val p = pclPalette
    var run by remember { mutableIntStateOf(0) }
    var progress by remember { mutableStateOf(GameDirs.Progress(0, 0, "")) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<Map<String, String>?>(null) }
    BackHandler(enabled = true) {}
    LaunchedEffect(run) {
        error = null
        val outcome = withContext(Dispatchers.IO) {
            runCatching { GameDirs.migrate(context) { progress = it } }
        }
        outcome.onSuccess { if (it.isEmpty()) onDone() else result = it }
            .onFailure { error = it.message ?: it.javaClass.simpleName }
    }
    Box(
        Modifier.fillMaxSize().background(Color(0x66000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        PclCard(title = "迁移游戏目录", modifier = Modifier.fillMaxWidth(0.86f)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PclText("游戏文件改放到 $target，可以用文件管理器直接查看版本、存档、Mod 和日志。" +
                    "旧版本放在应用内部的文件正在搬过去，请不要关闭启动器。")
                val broken = result
                when {
                    broken != null -> {
                        PclHint("搬迁完成，但下面 ${broken.size} 个版本的文件不完整，启动前需要在「下载」里重新安装（已下载的文件会跳过）：",
                            theme = PclHintTheme.Yellow)
                        broken.entries.take(8).forEach { (id, why) -> PclText("· $id：$why", color = p.gray2, fontSize = 12) }
                        if (broken.size > 8) PclText("……另有 ${broken.size - 8} 个", color = p.gray2, fontSize = 12)
                        PclButton("知道了", colorState = PclColorState.Highlight) { onDone() }
                    }
                    error != null -> {
                        PclHint("搬迁中断：$error\n已搬过去的文件不会丢，重试会从中断处继续。", theme = PclHintTheme.Red)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PclButton("重试", colorState = PclColorState.Highlight) { run++ }
                            PclButton("下次再说") { onDone() }
                        }
                    }
                    else -> {
                        PclText(if (progress.total == 0) "正在统计文件…" else "正在搬迁（${progress.done}/${progress.total}）", color = p.color2)
                        if (progress.current.isNotEmpty()) PclText(progress.current.takeLast(80), color = p.gray2, fontSize = 12)
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { if (progress.total == 0) 0f else (progress.done.toFloat() / progress.total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(4.dp), color = p.color3, trackColor = p.color7,
                        )
                    }
                }
            }
        }
    }
}
