/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「设置 → Java」：Java 选择与 Java 运行库两张卡、单选列表、打开所在目录 / 删除、底部提示。
 */
package dev.zpcl.nextlab

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SetupJavaContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableIntStateOf(0) }
    var runtimes by remember { mutableStateOf<List<JavaEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<Pair<String, PclHintTheme>?>(null) }
    var autoPick by remember { mutableStateOf(JavaRuntimes.autoPick(context)) }
    var selected by remember { mutableStateOf(JavaRuntimes.selected(context)) }

    LaunchedEffect(token) {
        loading = true
        runtimes = withContext(Dispatchers.IO) { JavaRuntimes.scan(context) }
        loading = false
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = "正在导入运行库…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    val input = context.contentResolver.openInputStream(uri) ?: error("无法打开所选文件。")
                    input.use { JavaRuntimes.import(context, name, it) }
                }
            }
            busy = null
            result.onSuccess { message = "已导入：$it" to PclHintTheme.Blue; token++ }
                .onFailure { message = "导入失败：${it.message ?: "未知错误"}" to PclHintTheme.Red }
        }
    }

    PclCard(title = "Java 选择", modifier = Modifier.fillMaxWidth()) {
        Column {
            PclCheckBox("自动选择合适的 Java 环境", autoPick) {
                autoPick = it; JavaRuntimes.setAutoPick(context, it)
            }
            PclText(
                "开启后启动游戏时会按游戏所需的 Java 版本自动挑选；关闭后使用下方列表中选中的运行库。",
                color = pclPalette.gray2, fontSize = 12,
            )
            Spacer(Modifier.height(6.dp))
            PclHint(
                if (autoPick) "已开启自动选择，下方运行库列表仅供查看；取消勾选后可手动指定。"
                else "当前选中：" + (runtimes.firstOrNull { it.name == selected }?.name ?: "未指定（按自动选择处理）"),
                theme = PclHintTheme.Blue,
            )
        }
    }
    Spacer(Modifier.height(15.dp))
    PclCard(title = "Java 运行库", modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PclButton("刷新", logo = PclIcons.refresh, enabled = busy == null) { token++ }
                PclButton("导入运行库（.xz）", logo = PclIcons.addBox, enabled = busy == null) {
                    // .xz 的 MIME 各机型不一，限定类型会直接看不到文件。
                    importPicker.launch(arrayOf("*/*"))
                }
            }
            Spacer(Modifier.height(8.dp))
            busy?.let { PclText(it, color = pclPalette.gray2, fontSize = 12) }
            message?.let { (text, theme) -> PclHint(text, theme = theme); Spacer(Modifier.height(6.dp)) }
            when {
                loading -> PclText("正在扫描运行库…", color = pclPalette.gray2, fontSize = 12)
                runtimes.isEmpty() -> Column {
                    PclText("没有找到任何 Java 运行库。点下面的按钮解压内置运行库，也可以自己导入 .xz 格式的运行库。",
                        color = pclPalette.gray2, fontSize = 12)
                    Spacer(Modifier.height(8.dp))
                    PclButton(if (busy != null) "正在解压…" else "解压内置运行库", logo = PclIcons.addBox, enabled = busy == null) {
                        busy = "正在解压内置运行库…"
                        scope.launch {
                            val failed = withContext(Dispatchers.IO) {
                                JavaRuntimes.extractable().mapNotNull { java ->
                                    runCatching { RuntimeProvision.install(context, java) }.exceptionOrNull()?.let { "Java ${java.major}：${it.message}" }
                                }
                            }
                            busy = null
                            message = if (failed.isEmpty()) "内置运行库已解压。" to PclHintTheme.Blue
                            else "解压失败：${failed.first()}" to PclHintTheme.Red
                            JavaRuntimes.markFirstExtractDone(context)
                            token++
                        }
                    }
                }
                else -> runtimes.forEach { runtime ->
                    PclListItem(
                        title = runtime.name,
                        modifier = Modifier.fillMaxWidth(),
                        info = runtime.info,
                        logo = PclIcons.javaCup,
                        logoScale = 0.8f,
                        radio = true,
                        checked = runtime.name == selected,
                        height = 50.dp,
                        enabled = !autoPick && busy == null,
                        buttons = listOf(
                            PclListItemButton(PclIcons.openFolder, "打开所在目录") {
                                PclMsgBox.Builder(context).setTitle(runtime.name)
                                    .setMessage(JavaRuntimes.describeFolder(runtime)).setPositiveButton("确定", null).show()
                            },
                            PclListItemButton(PclIcons.delete, "删除这个运行库") {
                                PclMsgBox.Builder(context).setTitle("删除运行库").setMessage("确定要删除「${runtime.name}」吗？")
                                    .setNegativeButton("取消", null).setPositiveButton("删除") { _, _ ->
                                        scope.launch {
                                            withContext(Dispatchers.IO) { runCatching { JavaRuntimes.delete(context, runtime) } }
                                                .onSuccess { if (selected == runtime.name) selected = null; token++ }
                                                .onFailure { message = "删除失败：${it.message ?: "未知错误"}" to PclHintTheme.Red }
                                        }
                                    }.show()
                            },
                        ),
                    ) { selected = runtime.name; JavaRuntimes.select(context, runtime.name) }
                }
            }
            Spacer(Modifier.height(8.dp))
            PclHint(
                "「启动器自带」的运行库由启动器自动解压，删除后下次启动游戏会重新解压；自己导入的运行库可以放心删除。",
                theme = PclHintTheme.Blue,
            )
        }
    }
}

/**
 * 首次启动组件准备：解压 Java 运行库和 APK 内置的游戏运行组件。
 * 模态遮罩，返回键无效；必需组件全部校验完成后才能关闭。
 */
@Composable
internal fun FirstRunJavaExtract(onStart: (List<Pair<String, suspend () -> Unit>>) -> Unit) {
    val context = LocalContext.current
    val targets = remember { JavaRuntimes.extractable() }
    val bundled = remember { BundledComponents.components(context) }
    val readyStates by produceState<Map<String, Boolean>?>(null, targets, bundled) {
        value = withContext(Dispatchers.IO) {
            buildMap {
                targets.forEach { put("java-${it.major}", RuntimeProvision.isReady(context, it)) }
                bundled.forEach { component -> put(component.id, BundledComponents.isReady(context, component)) }
            }
        }
    }
    BackHandler(enabled = true) {}
    val tasks = buildList<Pair<String, suspend () -> Unit>> {
        targets.filter { readyStates?.get("java-${it.major}") != true }.forEach { java ->
            add("Java ${java.major} 运行库" to {
                withContext(Dispatchers.IO) { RuntimeProvision.install(context, java) }
            })
        }
        bundled.filter { readyStates?.get(it.id) != true }.forEach { component ->
            val title = when (component.id) {
                "minecraft-core" -> "LWJGL 3 / authlib-injector"
                "jna-5.19.1-mojang" -> "JNA 5.19.1 (MC 26.4)"
                "lwjgl34" -> "LWJGL 3.4 / GLFW 与 SDL3"
                else -> component.title
            }
            add(title to {
                withContext(Dispatchers.IO) {
                    when (component.id) {
                        "lwjgl34" -> Lwjgl34.install(context)
                        "jna-5.19.1-mojang" -> JnaRuntime.install(context)
                        else -> BundledComponents.install(context, component)
                    }
                }
            })
        }
    }
    PclMsgDialog(
        title = "需要解压",
        onDismiss = {},
        cancelable = false,
        maxWidth = 460.dp,
        buttons = { msg ->
            PclMsgButton(
                if (tasks.isEmpty() && readyStates != null) "完成" else "开始解压",
                colorState = PclColorState.Highlight,
                enabled = readyStates != null,
            ) { msg.close { onStart(tasks) } }
        },
    ) {
        targets.forEach { java -> PclMsgText("• Java ${java.major}") }
        PclMsgText("• LWJGL 3 / authlib-injector")
        PclMsgText("• JNA 5.19.1 / Minecraft 26.4")
        PclMsgText("• Minecraft 26.3 / SDL3", last = true)
        Spacer(Modifier.height(4.dp))
        PclMsgText("需要预留约 ${targets.size * 130} MB 存储空间。", fontSize = 12)
        when {
            readyStates == null -> PclMsgText("正在检查组件…", last = true, fontSize = 12)
            tasks.isEmpty() -> PclHint("组件已解压。", theme = PclHintTheme.Blue)
            else -> PclMsgText("解压任务会显示在下载管理。", last = true, fontSize = 12)
        }
    }
}
