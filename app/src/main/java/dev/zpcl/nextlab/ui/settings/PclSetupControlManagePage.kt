/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 设置 → 控制管理：多控制布局列表、导入（.json）、新建空白布局、切换、编辑、复制与删除。
 * 界面结构对齐 ZPCL Launcher（GPL-3.0）的 PclSetupControlManagePage。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.zpcl.nextlab.controls.ControlEditorActivity
import dev.zpcl.nextlab.controls.ControlStore
import dev.zpcl.nextlab.controls.LayoutImport
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 最近一次导入结果：放在文件级单例里，切走再回来仍然可见。 */
private object PclControlImportLog {
    val text = mutableStateOf<String?>(null)
    fun set(message: String?) { text.value = message }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SetupControlManagePage() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val p = pclPalette

    var refreshToken by remember { mutableIntStateOf(0) }
    var isRefreshing by remember { mutableStateOf(true) }
    var entries by remember { mutableStateOf<List<ControlStore.ControlEntry>>(emptyList()) }
    var selectedName by remember { mutableStateOf(ControlStore.selectedName(context)) }
    var createDialog by remember { mutableStateOf(false) }
    var newLayoutName by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<ControlStore.ControlEntry?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    val lastImportResult by PclControlImportLog.text
    val layoutsPath = remember(context) { ControlStore.layoutsDir(context).absolutePath }

    fun reload(ensureDefault: Boolean = false) {
        scope.launch {
            isRefreshing = true
            val (list, sel) = withContext(Dispatchers.IO) {
                val l = ControlStore.list(context, ensureDefault = ensureDefault)
                val s = ControlStore.selectedName(context)
                l to s
            }
            entries = list
            selectedName = sel
            isRefreshing = false
        }
    }

    LaunchedEffect(refreshToken) {
        isRefreshing = true
        val (list, sel) = withContext(Dispatchers.IO) {
            val l = ControlStore.list(context, ensureDefault = refreshToken == 0)
            val s = ControlStore.selectedName(context)
            l to s
        }
        entries = list
        selectedName = sel
        isRefreshing = false
    }

    // 从控件编辑器返回时刷新列表（按钮数、布局名可能已更新）
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) reload(ensureDefault = false)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val importPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) {
            PclControlImportLog.set("没有拿到文件：文件选择器没有返回可读取的地址。")
            return@rememberLauncherForActivityResult
        }
        PclControlImportLog.set("已选中 ${uris.size} 个文件，正在导入…")
        scope.launch {
            var imported = 0
            val reports = mutableListOf<String>()
            val failures = mutableListOf<String>()
            val (list, sel) = withContext(Dispatchers.IO) {
                uris.forEach { uri ->
                    val displayName = queryDisplayName(context, uri) ?: "所选文件"
                    runCatching {
                        val stream = context.contentResolver.openInputStream(uri)
                            ?: error("读不到这个文件，可能是文件管理器没给读取权限。")
                        val text = stream.use(LayoutImport::read)
                        val entry = ControlStore.importJson(context, text, suggestedName = displayName)
                        if (entry.importReport.isNotEmpty()) reports.add("「$displayName」${entry.importReport}")
                        imported++
                    }.onFailure { th ->
                        val reason = th.message ?: th.javaClass.simpleName
                        failures += "「$displayName」$reason"
                    }
                }
                ControlStore.list(context, ensureDefault = false) to ControlStore.selectedName(context)
            }
            entries = list
            selectedName = sel
            val names = list.map { it.file.name }
            val listInfo = if (names.isEmpty()) "列表仍为空" else "列表现有 ${names.size} 份：${names.joinToString("、")}"
            if (imported > 0) {
                PclControlImportLog.set((listOf("已导入 $imported 个布局") + reports + failures + listInfo).joinToString("\n"))
                PclToastHost.push(
                    if (imported == 1) "控制布局已导入。" else "已导入 $imported 个控制布局。",
                    PclToastTheme.Green,
                )
            } else {
                val reason = failures.firstOrNull() ?: "无法读取所选文件。"
                PclControlImportLog.set("$reason —— $listInfo")
                importError = reason
            }
        }
    }

    PclCard(modifier = Modifier.fillMaxWidth(), title = "控制布局") {
        Column {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PclButton(
                    text = "刷新",
                    logo = PclIcons.refresh,
                    onClick = { reload(ensureDefault = false) },
                )
                PclButton(
                    text = "导入布局（ZPCL / FCL / ZL2 / Pojav）",
                    logo = PclIcons.addBox,
                    onClick = {
                        runCatching { importPicker.launch(arrayOf("*/*")) }
                            .onFailure { th ->
                                val why = "打不开文件选择器：${th.message}"
                                PclControlImportLog.set(why)
                                PclToastHost.push(why, PclToastTheme.Red)
                            }
                    },
                )
                PclButton(
                    text = "新建空白布局",
                    logo = PclIcons.selectCreateFolder,
                    onClick = {
                        newLayoutName = ""
                        createDialog = true
                    },
                )
            }
            Spacer(Modifier.height(8.dp))

            when {
                isRefreshing && entries.isEmpty() ->
                    PclText("正在读取控制布局…", color = p.gray2, fontSize = 12)

                entries.isEmpty() ->
                    PclText("没有可用的控制布局。", color = p.gray2, fontSize = 12)

                else -> entries.forEach { entry ->
                    PclControlRow(
                        entry = entry,
                        checked = entry.file.name == selectedName,
                        onSelect = {
                            ControlStore.select(context, entry.file.name)
                            selectedName = entry.file.name
                        },
                        onEdit = {
                            context.startActivity(
                                Intent(context, ControlEditorActivity::class.java)
                                    .putExtra(ControlEditorActivity.EXTRA_FILE_PATH, entry.file.absolutePath),
                            )
                        },
                        onDuplicate = {
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { ControlStore.duplicate(context, entry) }
                                }
                                result.onSuccess {
                                    PclToastHost.push("已复制「${it.displayName}」。", PclToastTheme.Green)
                                    refreshToken++
                                }.onFailure { th ->
                                    PclToastHost.push("复制失败：${th.message ?: "未知错误"}", PclToastTheme.Red)
                                }
                            }
                        },
                        onDelete = { deleteTarget = entry },
                    )
                }
            }

            lastImportResult?.let { message ->
                Spacer(Modifier.height(6.dp))
                PclHint(
                    text = message,
                    theme = if (message.startsWith("已导入")) PclHintTheme.Green else PclHintTheme.Yellow,
                )
            }

            Spacer(Modifier.height(8.dp))
            PclHint(
                text = "布局文件保存在：$layoutsPath\n" +
                    "点一行即可把它设为当前布局；「编辑布局」会打开可视化编辑器，调整按键的位置与大小。",
                theme = PclHintTheme.Blue,
            )
        }
    }

    if (createDialog) {
        PclMsgDialog(
            title = "新建控制布局",
            onDismiss = { createDialog = false },
            buttons = { msg ->
                PclMsgButton("确定", colorState = PclColorState.Highlight) {
                    val targetName = newLayoutName.trim().ifEmpty { "空白布局" }
                    msg.close {
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { ControlStore.createEmpty(context, targetName) }
                            }
                            result.onSuccess {
                                PclToastHost.push("已新建「${it.displayName}」。", PclToastTheme.Green)
                                refreshToken++
                            }.onFailure { th ->
                                PclToastHost.push("新建失败：${th.message ?: "未知错误"}", PclToastTheme.Red)
                            }
                        }
                    }
                }
                PclMsgButton("取消") { msg.close() }
            },
        ) {
            PclMsgText("请输入新布局的名称：")
            PclMsgInput(value = newLayoutName, hint = "布局名称") { newLayoutName = it.take(48) }
        }
    }

    deleteTarget?.let { entry ->
        val title = if (entry.isSupported) entry.displayName else entry.file.name
        PclMsgDialog(
            title = "删除控制布局",
            onDismiss = { deleteTarget = null },
            buttons = { msg ->
                PclMsgButton("删除", colorState = PclColorState.Red) {
                    msg.close {
                        scope.launch {
                            withContext(Dispatchers.IO) { ControlStore.delete(context, entry.file) }
                            refreshToken++
                        }
                    }
                }
                PclMsgButton("取消") { msg.close() }
            },
        ) {
            PclMsgText("确定要删除「$title」吗？", last = true)
        }
    }

    importError?.let { message ->
        PclMsgDialog(
            title = "控制布局导入未完成",
            onDismiss = { importError = null },
            buttons = { msg ->
                PclMsgButton("确定", colorState = PclColorState.Highlight) { msg.close() }
            },
        ) {
            PclMsgText(message, last = true)
        }
    }
}

/** 一行控制布局：名称 / 按钮数与文件名 + 编辑 / 复制 / 删除。 */
@Composable
private fun PclControlRow(
    entry: ControlStore.ControlEntry,
    checked: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val title = if (entry.isSupported) entry.displayName else entry.file.name
    val info = if (!entry.isSupported) {
        "不支持或无法读取，只能删除"
    } else {
        "共 ${entry.buttonCount} 个按钮 · ${entry.file.name}"
    }

    PclListItem(
        title = title,
        modifier = Modifier.fillMaxWidth(),
        info = info,
        logo = PclIcons.setupControlManage,
        logoScale = 0.85f,
        radio = true,
        checked = checked,
        height = 50.dp,
        buttons = buildList {
            if (entry.isSupported) {
                add(PclListItemButton(logo = PclIcons.edit, tooltip = "编辑布局", onClick = onEdit))
                add(PclListItemButton(logo = PclIcons.fileCopy, tooltip = "复制一份", onClick = onDuplicate))
            }
            add(PclListItemButton(logo = PclIcons.delete, tooltip = "删除这份布局", onClick = onDelete))
        },
        onClick = { if (entry.isSupported) onSelect() },
    )
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
    }
}.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
