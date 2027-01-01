package dev.zpcl.nextlab

import android.content.Intent

import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.*

@Composable
internal fun ToolboxContent(
    state: DeskState, actions: DeskActions,
    loadEcho: suspend () -> String? = ToolboxFiles::echo,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var prank by remember { mutableStateOf(false) }
    val tilt = remember { Animatable(0f) }
    val card = Modifier.fillMaxWidth().graphicsLayer { rotationZ = tilt.value }
    fun clean(game: Boolean) {
        if (scanning) return
        val title = if (game) "清理游戏垃圾" else "清理存储"
        val root = if (game) File(state.gameDir) else context.cacheDir
        if (!root.isAbsolute) return actions.notice(title, "目录暂不可用。")
        scanning = true
        scope.launch {
            try {
                val files = withContext(Dispatchers.IO) { ToolboxFiles.scan(root, game) }
                if (files.isEmpty()) {
                    actions.notice(title, "没有找到超过 7 天的可清理文件。")
                    return@launch
                }
                val size = Formatter.formatFileSize(context, files.sumOf { it.bytes })
                val kind = if (game) "归档日志和崩溃报告" else "皮肤、安装和下载缓存"
                actions.confirm(title, "删除超过 7 天的$kind？共 ${files.size} 个文件，大小 $size。", "清理") {
                    scope.launch {
                        val count = withContext(Dispatchers.IO) { files.count { it.remove() } }
                        actions.notice(title, "已清理 $count 个文件，跳过 ${files.size - count} 个。")
                    }
                }
            } catch (_: java.io.IOException) {
                actions.notice(title, "目录读取失败，请检查存储权限。")
            } finally { scanning = false }
        }
    }

    PclCard(title = "百宝箱", modifier = card) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PclButton("今日人品") {
                val score = kotlin.random.Random(LocalDate.now().toEpochDay()).nextInt(101)
                val line = when {
                    score >= 80 -> "今天适合下矿，记得带上时运镐！"
                    score >= 40 -> "带上面包，出门探险吧。"
                    else -> "今天就留在家里盖房子吧。"
                }
                actions.notice("今日人品", "今日人品：$score\n\n$line")
            }
            PclButton("清理存储", enabled = !scanning) { clean(false) }
            PclButton("清理游戏垃圾", enabled = !scanning) { clean(true) }
            PclButton("千万别点", colorState = PclColorState.Red) { prank = true }
        }
    }
    if (prank) PclMsgDialog("千万别点", onDismiss = { prank = false }, buttons = { msg ->
        repeat(3) { index ->
            PclMsgButton("确定") {
                msg.close {
                    scope.launch {
                        val angle = listOf(-3f, 2f, 4f)[index]
                        for (value in listOf(angle, -angle, angle / 2, 0f)) tilt.animateTo(value, tween(145))
                    }
                }
            }
        }
    }) { PclMsgText("都说了千万别点，你怎么还是点了呢？\n\n下面这三个按钮一模一样，随便挑一个按吧。") }

    var reload by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("正在读取留言……") }
    LaunchedEffect(reload) {
        message = loadEcho() ?: "暂时无法获取留言，点这里重试。"
    }
    PclCard(title = "回声洞", modifier = card) {
        PclText(message, Modifier.fillMaxWidth().clickable { reload++ }.padding(vertical = 4.dp))
    }
    CustomDownloadCard(actions, card)
}

@Composable
private fun CustomDownloadCard(actions: DeskActions, modifier: Modifier) {
    val context = LocalContext.current
    val settings = remember { context.getSharedPreferences("toolbox", 0) }
    var folder by remember { mutableStateOf(settings.getString("tree", null)?.let(Uri::parse)) }
    var address by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var startAfterPick by rememberSaveable { mutableStateOf(false) }
    fun download(tree: Uri) {
        val destination = DocumentsContract.getTreeDocumentId(tree)
        runCatching { ToolboxFiles.start(context, address, tree, name, destination) }
            .onSuccess { PclToastHost.push("已加入下载管理", PclToastTheme.Green) }
            .onFailure { actions.notice("无法下载", it.message ?: "请检查下载地址和保存目录。") }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            folder = uri
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                settings.edit().putString("tree", uri.toString()).apply()
            }
            if (startAfterPick) download(uri)
        }
        startAfterPick = false
    }
    val label = folder?.let { DocumentsContract.getTreeDocumentId(it) }
    PclCard(title = "下载自定义文件", modifier = modifier) {
        Column {
            PclHint("请填写 HTTPS 文件直链。部分网盘需要登录，直接下载时可能返回 403。", theme = PclHintTheme.Blue)
            Spacer(Modifier.height(12.dp))
            ToolField("下载地址") { PclInlineField(address, "https://example.com/file.zip", Modifier.fillMaxWidth()) { address = it } }
            ToolField("保存到") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PclText(label ?: "请选择保存文件夹", Modifier.weight(1f).clickable { picker.launch(folder) }.padding(6.dp))
                    PclButton("选择") { picker.launch(folder) }
                }
            }
            ToolField("文件名") { PclInlineField(name, "留空则按下载地址自动推断", Modifier.fillMaxWidth()) { name = it } }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                PclButton("开始下载", colorState = PclColorState.Highlight) {
                    val tree = folder
                    if (address.isBlank()) actions.notice("无法下载", "请先填写下载地址。")
                    else if (tree == null) {
                        startAfterPick = true
                        picker.launch(null)
                    } else download(tree)
                }
                PclButton("打开文件夹") {
                    val tree = folder
                    if (tree == null || label == null) picker.launch(null)
                    else runCatching {
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, label)
                        OpenConfirmation.file(context, "百宝箱", uri, label, DocumentsContract.Document.MIME_TYPE_DIR) {
                            picker.launch(tree)
                        }
                    }.onFailure { picker.launch(tree) }
                }
            }
        }
    }
}

@Composable
private fun ToolField(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        PclText(label, Modifier.width(72.dp))
        Box(Modifier.weight(1f)) { content() }
    }
}
