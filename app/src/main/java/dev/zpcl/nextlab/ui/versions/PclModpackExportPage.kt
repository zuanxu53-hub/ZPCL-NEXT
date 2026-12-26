package dev.zpcl.nextlab

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PclModpackExportPage(profile: UiProfile, state: DeskState, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val info = state.info(profile)
    val gameVersion = info.gameVersion ?: profile.version
    var form by remember(profile.id, state.versionToken) {
        mutableStateOf(ModpackExportOptions(ModpackExportFormat.MODRINTH, profile.name.take(80), "1.0.0"))
    }
    var showGuide by remember { mutableStateOf(false) }
    var showHint by remember { mutableStateOf(true) }
    val valid = form.name.isNotBlank() && form.packVersion.isNotBlank()
    var status by remember(profile.id) { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<ModpackExportOptions?>(null) }
    val loadConfig = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = context.contentResolver.openInputStream(uri) ?: error("无法打开配置文件。")
                    stream.bufferedReader().use { reader ->
                        val chars = CharArray(16385)
                        var n = 0
                        while (n < chars.size) {
                            val read = reader.read(chars, n, chars.size - n)
                            if (read < 0) break
                            n += read
                        }
                        require(n < chars.size) { "配置文件过大。" }
                        ModpackExporter.decodeConfig(String(chars, 0, n))
                    }
                }
            }
            result.onSuccess {
                form = it
                status = null
                PclToastHost.push("已读取导出配置。", PclToastTheme.Green)
            }.onFailure { PclToastHost.push("读取配置失败，请选择本启动器保存的 JSON 配置。", PclToastTheme.Red) }
        }
    }
    val saveConfig = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val data = ModpackExporter.encodeConfig(form)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("无法创建配置文件。")
                    stream.bufferedWriter().use { it.write(data) }
                }
            }
            result.onSuccess { PclToastHost.push("导出配置已保存。", PclToastTheme.Green) }
                .onFailure { PclToastHost.push("保存配置失败：${it.message}", PclToastTheme.Red) }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val options = pending
        pending = null
        if (uri != null && options != null) scope.launch {
            status = "正在打包整合包…"
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val root = GameLaunch.gameDirectory(GameLayout.root(context), profile.version,
                        VersionSettings.read(context, profile.version).applyTo(LaunchSettings.read(context))).canonicalFile
                    val temp = File(context.cacheDir, "export-${java.util.UUID.randomUUID()}.${options.format.extension}")
                    try {
                        ModpackExporter.export(root, gameVersion, info.loader, info.loaderVersion, options, temp.outputStream())
                        val output = context.contentResolver.openOutputStream(uri) ?: error("无法写入所选文件。")
                        output.use { sink -> temp.inputStream().buffered().use { it.copyTo(sink) } }
                    } finally { temp.delete() }
                }
            }
            status = result.fold({ "整合包已导出。" }, { "导出失败：${it.message ?: it.javaClass.simpleName}" })
            if (result.isSuccess) PclToastHost.push("整合包已导出。", PclToastTheme.Green)
            else PclToastHost.push(status.orEmpty(), PclToastTheme.Red)
        }
    }
    Column(modifier.fillMaxSize()) {
        PclPageScroll(Modifier.fillMaxWidth().weight(1f)) {
            PclCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(21.dp, 15.dp)) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                    if (maxWidth >= 575.dp * scale) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            PclText("整合包名称")
                            Spacer(Modifier.width(20.dp))
                            PclInlineField(form.name, "输入名称", Modifier.weight(1f)) { form = form.copy(name = it.take(80)) }
                            Spacer(Modifier.width(30.dp))
                            PclText("整合包版本")
                            Spacer(Modifier.width(20.dp))
                            PclInlineField(form.packVersion, "例如 1.0.0", Modifier.width(190.dp)) {
                                form = form.copy(packVersion = it.take(80))
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            LabeledRow("整合包名称") {
                                PclInlineField(form.name, "输入名称", Modifier.fillMaxWidth()) { form = form.copy(name = it.take(80)) }
                            }
                            LabeledRow("整合包版本") {
                                PclInlineField(form.packVersion, "例如 1.0.0", Modifier.fillMaxWidth()) {
                                    form = form.copy(packVersion = it.take(80))
                                }
                            }
                        }
                    }
                }
            }
            PclCard(title = "导出内容列表", modifier = Modifier.fillMaxWidth()) {
                ExportChoice("游戏本体", true, info.summary, enabled = false)
                ExportChoice("游戏本体设置", form.includeSettings, "键位、音量、视频设置等", nested = true) {
                    form = form.copy(includeSettings = it)
                }
                ExportChoice("游戏本体个人信息", form.includeHotbar, "仅已保存的快捷栏", nested = true) {
                    form = form.copy(includeHotbar = it)
                }
                ExportChoice("Mod", form.includeMods, "模组") { form = form.copy(includeMods = it) }
                ExportChoice("Mod 设置", form.includeConfig, "配置与默认配置", nested = true) {
                    form = form.copy(includeConfig = it)
                }
                ExportChoice("单人游戏存档", form.includeSaves, "世界 / 地图") { form = form.copy(includeSaves = it) }
                ExportChoice("ZPCL 启动器程序", false, "当前格式不包含启动器安装包", enabled = false)
                ExportChoice("ZPCL 个性化内容", false, "主题、主页、背景音乐和图片等", nested = true, enabled = false)
                if (form.includeSaves || form.includeHotbar || form.includeSettings) {
                    PclHint("所选游戏文件可能包含个人信息。分享前请检查整合包内容。", Modifier.padding(top = 8.dp), PclHintTheme.Yellow)
                }
            }
            PclCard(title = "高级选项", modifier = Modifier.fillMaxWidth(), collapsible = true) {
                ExportChoice("打包资源包", form.includeResourcePacks) { form = form.copy(includeResourcePacks = it) }
                ExportChoice("打包光影包", form.includeShaders) { form = form.copy(includeShaders = it) }
                ExportChoice("打包投影原理图与数据包", form.includeOtherFolders) { form = form.copy(includeOtherFolders = it) }
                Spacer(Modifier.height(8.dp))
                LabeledRow("导出格式") {
                    PclDownloadComboBox(form.format, ModpackExportFormat.entries.toList(), { it.label }, Modifier.widthIn(max = 280.dp).fillMaxWidth()) {
                        form = form.copy(format = it)
                    }
                }
                if (showHint) {
                    Box(Modifier.fillMaxWidth().padding(top = 15.dp)) {
                        PclHint("可将当前选项保存为 JSON 配置，之后用「读取配置」恢复。\n存档和快捷栏需要每次手动勾选。", theme = PclHintTheme.Blue)
                        androidx.compose.material3.IconButton({ showHint = false }, Modifier.align(Alignment.CenterEnd).size(36.dp)) {
                            PclFittedIcon(PclIcons.close, pclPalette.color3, 10f)
                        }
                    }
                }
                FlowRow(Modifier.fillMaxWidth().padding(top = 15.dp), horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PclButton("读取配置", Modifier.width(140.dp), colorState = PclColorState.Highlight, height = 35.dp) {
                        loadConfig.launch(arrayOf("application/json", "text/plain"))
                    }
                    PclButton("保存配置", Modifier.width(140.dp), enabled = valid, height = 35.dp) {
                        saveConfig.launch("modpack-export.json")
                    }
                    PclButton("整合包制作指南", Modifier.width(140.dp), height = 35.dp) { showGuide = true }
                }
            }
            status?.let { PclHint(it, theme = if (it.startsWith("导出失败")) PclHintTheme.Red else PclHintTheme.Blue) }
        }
        PclFooterAction(
            label = "开始导出",
            icon = PclIcons.instanceExport,
            enabled = pending == null && status != "正在打包整合包…" && valid,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp, bottom = 22.dp),
        ) {
            pending = form.copy(name = form.name.trim(), packVersion = form.packVersion.trim())
            save.launch(ModpackExporter.suggestedFileName(form.name, form.format))
        }
    }
    if (showGuide) {
        PclMsgDialog("整合包制作指南", onDismiss = { showGuide = false },
            buttons = { msg -> PclMsgButton("知道了", PclColorState.Highlight) { msg.close() } }) {
            PclMsgText("填写名称和整合包版本。游戏版本及加载器由当前实例决定，导入时会按清单安装。")
            PclMsgText("勾选需要分发的文件，在高级选项中选择 Modrinth 或 CurseForge 格式。所选文件会直接写入 overrides 目录。")
            PclMsgText("点击「开始导出」选择保存位置。分享前请确认资源允许分发，并检查配置和存档中的个人信息。", last = true)
        }
    }
}

@Composable
private fun ExportChoice(
    title: String,
    checked: Boolean,
    detail: String = "",
    nested: Boolean = false,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().padding(start = if (nested) 30.dp else 0.dp).heightIn(min = 26.dp),
        verticalAlignment = Alignment.CenterVertically) {
        PclCheckBox(title, checked, enabled = enabled, onCheckedChange = onChange)
        if (detail.isNotEmpty()) PclText(detail, Modifier.padding(start = 12.dp), color = if (enabled) pclPalette.gray3 else pclPalette.gray5)
    }
}
