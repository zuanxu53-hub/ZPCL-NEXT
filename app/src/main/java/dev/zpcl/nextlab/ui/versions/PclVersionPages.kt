/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 版本独立设置页：左栏「概览 / 设置 / 游戏资源」，右栏对应页面。
 * 版式参照 ZPCL 的 PageInstanceLeft / PageInstanceOverall / PageInstanceSetup。
 */
package dev.zpcl.nextlab

import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.PclDimens
import dev.zpcl.nextlab.pcltheme.PclMotion
import dev.zpcl.nextlab.pcltheme.PclStaggerIn
import dev.zpcl.nextlab.pcltheme.pclPalette
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val versionEntries by lazy {
    listOf(SideEntry("概览", PclIcons.instanceOverview), SideEntry("设置", PclIcons.setupLaunch),
        SideEntry("存档", PclIcons.dlDataPack), SideEntry("截图", PclIcons.photo), SideEntry("Mod 管理", PclIcons.instanceMod),
        SideEntry("资源包", PclIcons.dlResourcePack), SideEntry("光影包", PclIcons.dlShader), SideEntry("投影原理图", PclIcons.addBox),
        SideEntry("服务器", PclIcons.server), SideEntry("导出", PclIcons.instanceExport))
}
internal val versionLabels = listOf("概览", "设置", "存档", "截图", "Mod 管理", "资源包", "光影包", "投影原理图", "服务器", "导出")

@Composable
internal fun PclVersionLeft(selected: Int, onSelect: (Int) -> Unit) =
    PclSectionLeft(entries = versionEntries, selected = selected, groupIndex = 2, groupTitle = "游戏资源", onSelect = onSelect)

@Composable
internal fun PclVersionContent(index: Int, state: DeskState, actions: DeskActions, modifier: Modifier) {
    val profile = state.editingProfile
    if (profile == null) {
        PclPageScroll(modifier) { PclHint("这个版本已被删除。", theme = PclHintTheme.Blue) }
        return
    }
    if (profile.version == RustGame.VERSION) {
        when (index) {
            1 -> {
                val (options, write) = rememberVersionOptions(profile, state)
                RustVersionSetup(modifier) {
                    PclCard(title = "服务器", modifier = Modifier.fillMaxWidth(), contentPadding = OVERALL_PADDING) {
                        LoginFields(options, write, actions, rust = true)
                        AutoServerField(profile.version, options, write)
                    }
                }
                return
            }
            9 -> return RustResourceExport(actions, modifier)
        }
    }
    if (index == 1 && PclModifyTarget.id == profile.id) {
        PclInstanceModifyPage(profile, state, actions, modifier)
        return
    }
    when (index) {
        0 -> VersionOverview(profile, state, actions, modifier)
        1 -> VersionSetup(profile, state, actions, modifier)
        8 -> VersionServers(profile, state, actions, modifier)
        9 -> PclModpackExportPage(profile, state, modifier)
        else -> VersionFolder(profile, state, actions, modifier, when (index) {
            2 -> "saves"; 3 -> "screenshots"; 4 -> "mods"; 5 -> "resourcepacks"; 6 -> "shaderpacks"; else -> "schematics"
        }, versionLabels[index])
    }
}

@Composable
private fun rememberVersionOptions(profile: UiProfile, state: DeskState): Pair<VersionOptions, (VersionOptions) -> Unit> {
    val context = LocalContext.current
    var o by remember(profile.version, state.versionToken) {
        mutableStateOf(runCatching { VersionSettings.read(context, profile.version) }.getOrDefault(VersionOptions()))
    }
    return o to { next: VersionOptions -> o = next; runCatching { VersionSettings.write(context, profile.version, next) } }
}

/** ZPCL 版本页卡片的统一内边距：PCL 的 `MyCard` 内容 StackPanel Margin="25,40,25,15"。 */
private val OVERALL_PADDING = PaddingValues(25.dp, 40.dp, 25.dp, 15.dp)

/**
 * `PageInstanceOverall`：实例显示卡 → 实例信息 → 个性化 → 快捷方式 → 高级管理。
 * 版式移植自 ZPCL（GPL-3.0）的 PclInstanceOverallPage。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VersionOverview(profile: UiProfile, state: DeskState, actions: DeskActions, modifier: Modifier) {
    val p = pclPalette
    val context = LocalContext.current
    val info = state.info(profile)
    val (o, write) = rememberVersionOptions(profile, state)
    val update = { next: VersionOptions -> write(next); actions.versionChanged() }
    val rust = profile.version == RustGame.VERSION
    val versionDir = if (rust) RustGame.home(context).path else File(state.gameDir, "versions/${profile.version}").path
    PclPageScroll(modifier) {
        PclCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp, 7.dp, 10.dp, 7.dp)) {
            PclListItem(
                title = profile.name,
                info = o.description.ifBlank { info.summary },
                logoContent = { PclVersionIcon(o.icon, info, Modifier.fillMaxSize()) },
                onClick = { actions.notice("实例文件夹", "$versionDir\n\n应用私有目录，其他文件管理器通常无法直接打开。") },
            )
        }
        PclCard(title = "实例信息", modifier = Modifier.fillMaxWidth(), contentPadding = OVERALL_PADDING) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                InfoItem({ Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) { PclFittedIcon(PclIcons.instanceOverview, p.color1, maxWidth = 30f) } },
                    "启动次数", "已启动 ${o.launchCount} 次")
                InfoItem({ Image(ImageBitmap.imageResource(R.drawable.pcl_block_grass), null, Modifier.size(34.dp), filterQuality = FilterQuality.None) },
                    "Minecraft", if (info.installed) info.gameVersion ?: profile.version else "未安装（${profile.version}）")
                if (info.loader != null) InfoItem({ PclVersionIcon(VersionIcon.AUTO, info, Modifier.size(34.dp)) },
                    info.loader, info.loaderVersion ?: "已安装")
            }
        }
        InstancePluginCard(PluginSlot.OVERVIEW, profile, state, actions)
        PclCard(title = "个性化", modifier = Modifier.fillMaxWidth(), contentPadding = OVERALL_PADDING) {
            SettingRow("图标") {
                PclDownloadComboBox(o.icon, VersionIcon.entries.toList(), { it.label }, Modifier.fillMaxWidth()) { update(o.copy(icon = it)) }
            }
            Spacer(Modifier.height(9.dp))
            SettingRow("分类") {
                PclDownloadComboBox(o.category, VersionCategory.entries.toList(), { it.label }, Modifier.fillMaxWidth()) { update(o.copy(category = it)) }
            }
            Spacer(Modifier.height(15.dp))
            ButtonFlow {
                OverallButton("修改实例名") { actions.renameProfile(profile.id) }
                OverallButton("修改实例描述") { actions.describeProfile(profile.id) }
                OverallButton(if (o.favorite) "从收藏夹中移除" else "加入收藏夹") { update(o.copy(favorite = !o.favorite)) }
            }
        }
        PclCard(title = "快捷方式", modifier = Modifier.fillMaxWidth(), contentPadding = OVERALL_PADDING) {
            ButtonFlow {
                OverallButton("实例文件夹") { actions.notice("实例文件夹", "$versionDir\n\n应用私有目录，其他文件管理器通常无法直接打开。") }
                OverallButton("存档文件夹") {
                    val dir = runCatching { File(versionGameDir(context, state, profile), "saves").path }.getOrDefault(state.gameDir)
                    actions.notice("存档文件夹", dir)
                }
            }
        }
        PclCard(title = "高级管理", modifier = Modifier.fillMaxWidth(), contentPadding = OVERALL_PADDING) {
            if (rust) {
                PclText("启动时仅校验本地资源。如有缺失或损坏，点击「补全文件」修复。", color = p.gray2)
                Spacer(Modifier.height(12.dp))
            }
            ButtonFlow {
                if (!rust) OverallButton("导出启动脚本") { actions.notice("导出启动脚本", "Android 上的游戏由启动器进程内的 JVM 运行，没有可单独执行的启动脚本。") }
                OverallButton("测试游戏", enabled = info.installed) { actions.testGame(profile.id) }
                OverallButton("补全文件") { actions.repairVersion(profile.id) }
                OverallButton(if (rust) "重置版本偏好" else "重置") { actions.resetVersion(profile.id) }
                OverallButton(if (rust) "移出列表" else "删除实例", danger = true) { actions.deleteProfile(profile.id) }
                if (!rust) OverallButton("修补核心") { actions.repairVersion(profile.id) }
            }
            Spacer(Modifier.height(7.dp))
        }
    }
}

@Composable
private fun InfoItem(icon: @Composable () -> Unit, title: String, info: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        icon()
        Spacer(Modifier.width(10.dp))
        Column { PclText(title, fontSize = 14); PclText(info, color = pclPalette.gray2, fontSize = 12) }
    }
}

/** 个性化卡片的一行：标签列 40 + 间距 25（PCL 的 SharedSizeGroup + Margin 0,0,25,0）。 */
@Composable
private fun SettingRow(label: String, control: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.widthIn(min = 40.dp)) { PclText(label) }
        Spacer(Modifier.width(25.dp))
        Box(Modifier.weight(1f)) { control() }
    }
}

/** 概览页按钮行：间距 20；窄屏自动换行（PCL 是固定一行，手机上放不下三枚 140 宽的按钮）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ButtonFlow(content: @Composable FlowRowScope.() -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)

/** `PclOverallButton`：MinWidth 140、Padding 13,0。 */
@Composable
private fun OverallButton(text: String, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) =
    PclButton(text, Modifier.widthIn(min = 140.dp), enabled = enabled,
        colorState = if (danger) PclColorState.Red else PclColorState.Normal, onClick = onClick)

/** 版本设置的一行「标签 + 控件」：标签列 110（ZPCL PclSetupRow）；窄屏改为上下排列。 */
@Composable
private fun SetupRow(label: String, control: @Composable () -> Unit) = LabeledRow(label, control)

/**
 * `PageInstanceSetup`：修改 → 启动选项 → 游戏内存 → 服务器 → 高级启动选项 → 提示与「→ 全局设置」。
 * 版式移植自 ZPCL（GPL-3.0）的 PclInstanceSetupPage；所有磁盘与系统读取都有异常保护。
 */
@Composable
private fun VersionSetup(profile: UiProfile, state: DeskState, actions: DeskActions, modifier: Modifier) {
    val p = pclPalette
    val context = LocalContext.current
    val (o, write) = rememberVersionOptions(profile, state)
    var java by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(Unit) {
        java = withContext(Dispatchers.IO) {
            runCatching { JavaRuntimes.scan(context).filter { it.compatible && it.versionString != null }.map { it.name }.distinct() }
                .getOrDefault(emptyList())
        }
    }
    val fallbackRam = remember { LaunchSettings.Ram(4096, 2048) }
    var ram by remember { mutableStateOf(runCatching { LaunchSettings.ram(context) }.getOrDefault(fallbackRam)) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(2000)
            ram = withContext(Dispatchers.Default) { runCatching { LaunchSettings.ram(context) }.getOrDefault(ram) }
        }
    }

    PclPageScroll(modifier) {
        // 整张卡片就是一个按钮：点击仍由列表项自己处理（铺满卡片、零内边距），
        // 卡片读同一个按压状态整体缩放，列表项自己不再缩——否则只有里面那行缩小，白色卡片纹丝不动。
        val modifySource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val modifyPressed by modifySource.collectIsPressedAsState()
        val modifyScale by androidx.compose.animation.core.animateFloatAsState(
            if (modifyPressed) 0.98f else 1f,
            androidx.compose.animation.core.tween(if (modifyPressed) 108 else 540), label = "modifyCard",
        )
        PclCard(
            modifier = Modifier.fillMaxWidth()
                .graphicsLayer { scaleX = modifyScale; scaleY = modifyScale },
            hasMouseAnimation = false, contentPadding = PaddingValues(0.dp),
        ) {
            PclListItem(
                interactionSource = modifySource,
                scaleOnPress = false,
                title = "修改",
                info = "重新选择这个实例使用的 Minecraft 版本",
                logo = PclIcons.wrench,
                logoScale = 0.9f,
                height = 46.dp,
                buttons = listOf(PclListItemButton(PclIcons.refresh, "修改此实例") { PclModifyTarget.id = profile.id }),
                onClick = { PclModifyTarget.id = profile.id },
            )
        }
        PclCard(title = "启动选项", modifier = Modifier.fillMaxWidth(), contentPadding = OVERALL_PADDING) {
            SetupRow("实例隔离") {
                PclDownloadComboBox(o.isolation, Tri.entries.toList(), { if (it == Tri.FOLLOW) it.label else if (it == Tri.ON) "开启" else "关闭" },
                    Modifier.fillMaxWidth()) { write(o.copy(isolation = it)); actions.versionChanged() }
            }
            Spacer(Modifier.height(9.dp))
            SetupRow("自定义信息") {
                PclInlineField(o.customInfo, "跟随全局设置", Modifier.fillMaxWidth()) { write(o.copy(customInfo = it.take(32))) }
            }
            Spacer(Modifier.height(9.dp))
            SetupRow("游戏 Java") {
                val items = listOf("") + java + listOfNotNull(o.java.takeIf { it.isNotEmpty() && it !in java })
                PclDownloadComboBox(o.java, items, { if (it.isEmpty()) "跟随全局设置" else it },
                    Modifier.fillMaxWidth(), enabled = true) { write(o.copy(java = it)) }
            }
        }
        PclCard(title = "游戏内存", modifier = Modifier.fillMaxWidth(), contentPadding = OVERALL_PADDING) {
            val follow = profile.memoryMiB == 0
            val max = LaunchSettings.maxMemory(ram).coerceAtLeast(LaunchSettings.MIN_MEMORY + 128)
            val global = runCatching { LaunchSettings.memoryFor(context, 0) }.getOrDefault(2048)
            val game = (if (follow) global else profile.memoryMiB).coerceIn(LaunchSettings.MIN_MEMORY, max)
            Column(Modifier.selectableGroup()) {
                PclRadioBox("跟随全局设置", follow) { actions.setProfileMemory(profile.id, 0) }
                PclRadioBox("自定义", !follow) { actions.setProfileMemory(profile.id, game.coerceIn(256, 16384)) }
            }
            PclSlider(game.toFloat(), LaunchSettings.MIN_MEMORY.toFloat()..max.toFloat(), step = 128f, label = "版本内存",
                enabled = !follow, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                actions.setProfileMemory(profile.id, it.roundToInt().coerceIn(256, 16384))
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    PclText("已使用内存", color = p.gray2, fontSize = 12)
                    PclText("${gib1(ram.usedMiB)} GiB / ${gib1(ram.totalMiB)} GiB", fontSize = 15)
                }
                Column(horizontalAlignment = Alignment.End) {
                    PclText("游戏分配", color = p.gray2, fontSize = 12)
                    PclText("${gib1(game)} GiB", fontSize = 15)
                }
            }
        }
        PclCard(title = "服务器", modifier = Modifier.fillMaxWidth(), contentPadding = OVERALL_PADDING) {
            LoginFields(o, write, actions, rust = false)
            AutoServerField(profile.version, o, write)

        }
        PclCard(title = "高级启动选项", modifier = Modifier.fillMaxWidth(), collapsible = true, initiallyCollapsed = true,
            contentPadding = OVERALL_PADDING) {
            val global = remember(state.versionToken) { runCatching { LaunchSettings.read(context) }.getOrDefault(LaunchOptions()) }
            val nativeDir = remember { File(context.applicationInfo.nativeLibraryDir) }
            SetupRow("跳过校验") {
                PclDownloadComboBox(o.skipCheck, Tri.entries.toList(), { if (it == Tri.FOLLOW) "跟随全局" else if (it == Tri.ON) "开启" else "关闭" },
                    Modifier.fillMaxWidth()) { write(o.copy(skipCheck = it)) }
            }
            Spacer(Modifier.height(9.dp))
            SetupRow("渲染器") {
                val usable = Renderer.entries.filter { it.unavailableReason(nativeDir) == null }
                val items = listOf("") + usable.map { it.name } + listOfNotNull(o.renderer.takeIf { it.isNotEmpty() && usable.none { r -> r.name == it } })
                PclDownloadComboBox(o.renderer, items, { n ->
                    if (n.isEmpty()) "跟随全局设置（${global.renderer.label}）"
                    else Renderer.entries.firstOrNull { it.name == n }?.let { r -> if (r in usable) r.label else "${r.label}（暂不可用）" } ?: n
                }, Modifier.fillMaxWidth()) { write(o.copy(renderer = it)) }
            }
            Spacer(Modifier.height(9.dp))
            SetupRow("图形 API") {
                val items = listOf("") + GraphicsApi.entries.map { it.name }
                PclDownloadComboBox(o.graphicsApi, items, { n ->
                    if (n.isEmpty()) "跟随全局设置（${global.graphicsApi.label}）" else GraphicsApi.entries.firstOrNull { it.name == n }?.label ?: n
                }, Modifier.fillMaxWidth()) { write(o.copy(graphicsApi = it)) }
            }
            Spacer(Modifier.height(9.dp))
            var controlEntries by remember { mutableStateOf<List<dev.zpcl.nextlab.controls.ControlStore.ControlEntry>>(emptyList()) }
            LaunchedEffect(Unit) {
                controlEntries = withContext(Dispatchers.IO) {
                    runCatching { dev.zpcl.nextlab.controls.ControlStore.list(context, ensureDefault = true).filter { it.isSupported } }
                        .getOrDefault(emptyList())
                }
            }
            SetupRow("控制布局") {
                val items = listOf("") + controlEntries.map { it.file.name } +
                    listOfNotNull(o.controlLayout.takeIf { it.isNotEmpty() && controlEntries.none { e -> e.file.name == it } })
                val labels = controlEntries.associate { it.file.name to it.displayName }
                PclDownloadComboBox(
                    o.controlLayout,
                    items,
                    { n -> if (n.isEmpty()) "跟随全局设置" else labels[n] ?: n },
                    Modifier.fillMaxWidth(),
                ) { write(o.copy(controlLayout = it)) }
            }
            Spacer(Modifier.height(9.dp))
            SetupRow("驱动") {
                val items = listOf("") + VulkanDriver.entries.map { it.name }
                PclDownloadComboBox(o.vulkanDriver, items, { n ->
                    if (n.isEmpty()) "跟随全局设置（${global.vulkanDriver.label}）" else VulkanDriver.entries.firstOrNull { it.name == n }?.label ?: n
                }, Modifier.fillMaxWidth()) { write(o.copy(vulkanDriver = it)) }
            }
            Spacer(Modifier.height(9.dp))
            var pathText by remember(profile.version) { mutableStateOf(o.gamePath) }
            var pathError by remember { mutableStateOf<String?>(null) }
            SetupRow("自定义游戏路径") {
                PclInlineField(pathText, "跟随全局设置", Modifier.fillMaxWidth()) {
                    pathText = it.take(260)
                    if (VersionOptions.validGamePath(pathText)) { pathError = null; write(o.copy(gamePath = pathText.trim().trimEnd('/'))) }
                    else pathError = "只能填游戏目录下的子文件夹，例如 instances/生存，不能含 .. 或特殊符号。"
                }
            }
            pathError?.let { PclText(it, color = p.redDark, fontSize = 12) }
            Spacer(Modifier.height(9.dp))
            SetupRow("自定义 JVM 参数") { PclInlineField(o.jvmArgs, "留空则使用全局设置", Modifier.fillMaxWidth(), singleLine = false) { write(o.copy(jvmArgs = it.take(1024))) } }
            Spacer(Modifier.height(9.dp))
            SetupRow("自定义游戏参数") { PclInlineField(o.gameArgs, "留空则使用全局设置", Modifier.fillMaxWidth(), singleLine = false) { write(o.copy(gameArgs = it.take(1024))) } }
        }
        Column {
            PclText("跳过校验可以加快启动，但游戏文件缺失时不会自动修复。", Modifier.fillMaxWidth().padding(bottom = 8.dp),
                color = p.gray2, fontSize = 12)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                PclButton("→ 全局设置", colorState = PclColorState.Highlight) { actions.navigate(Tab.ENGINE) }
            }
        }
    }
}

private fun gib1(mib: Int) = String.format(java.util.Locale.ROOT, "%.1f", mib / 1024f)

@Composable
private fun VersionServers(profile: UiProfile, state: DeskState, actions: DeskActions, modifier: Modifier) {
    PclPageScroll(modifier) {
        PclServerCard(profile, state, actions, home = false)
    }
}
/** 资源页的文案与入口（移植自 ZPCL（GPL-3.0）PclInstanceResourcePages 的各页配置）。 */
internal data class FolderSpec(val folder: String, val emptyTitle: String, val emptyContent: String,
    val downloadText: String?, val downloadIndex: Int?, val importText: String?)

internal fun folderSpec(folder: String): FolderSpec = when (folder) {
    "saves" -> FolderSpec(folder, "还没有存档", "存档会在游戏里新建世界后出现在这里。\n你也可以把从别处下载的存档解压进这个文件夹。",
        "下载新存档", 3, "导入存档")
    "screenshots" -> FolderSpec(folder, "还没有截图", "在游戏里按 F2 截的图会出现在这里。", null, null, null)
    "mods" -> FolderSpec(folder, "尚未安装 Mod", "你可以下载新的 Mod，或者从已经下载好的文件安装 Mod。", "下载新 Mod", 1, "从文件安装")
    "resourcepacks" -> FolderSpec(folder, "还没有安装资源包", "资源包可以是 zip 文件，也可以是解压后的文件夹。", "下载新资源包", 4, "从文件导入")
    "shaderpacks" -> FolderSpec(folder, "还没有安装光影包", "下载或导入光影包后，在游戏的光影设置中启用。", "下载新光影包", 5, "从文件导入")
    else -> FolderSpec(folder, "还没有投影原理图", "投影原理图一般由 Litematica、WorldEdit 等 Mod 保存到 schematics 文件夹。", null, null, "从文件导入")
}

@Composable
private fun ModAction(text: String, logo: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    val tint = if (enabled) pclPalette.color2 else pclPalette.gray4
    Row(Modifier.heightIn(min = 35.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PclFittedIcon(logo, tint, 13f)
        PclText(text, color = tint)
    }
}

private val saveDateFormat = java.time.format.DateTimeFormatter.ofPattern("yyyy/M/d HH:mm", java.util.Locale.ROOT)

private fun saveDescription(world: File): String {
    val modified = File(world, "level.dat").lastModified().takeIf { it > 0 } ?: world.lastModified()
    if (modified <= 0) return "存档"
    val date = java.time.Instant.ofEpochMilli(modified).atZone(java.time.ZoneId.systemDefault())
    return "最后修改时间：" + saveDateFormat.format(date)
}

@Composable
private fun SaveCover(world: File, refresh: Int) {
    val cover by produceState<ImageBitmap?>(null, world, refresh) {
        value = CatalogThumbnails.world(world)
    }
    val image = cover
    if (image != null) {
        Image(image, "存档封面：${world.name}", Modifier.size(30.dp),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop, filterQuality = FilterQuality.Low)
    } else {
        Image(ImageBitmap.imageResource(R.drawable.pcl_block_grass), null,
            Modifier.size(30.dp), filterQuality = FilterQuality.None)
    }
}

private data class FolderEntry(
    val file: File, val size: Long, val mod: RustInstanceFiles.Mod? = null, val saveInfo: String? = null,
    val packActive: Boolean? = null
) {
    val isMod get() = mod != null || (size >= 0 && file.name.removeSuffix(".disabled").endsWith(".jar", true))
    val active get() = packActive ?: mod?.enabled ?: !file.name.endsWith(".disabled")
    fun remove(home: File) {
        check(file.deleteRecursively()) { "无法删除「${file.name}」" }
        if (mod != null && !mod.native && mod.enabled) RustInstanceFiles.enable(home, mod.id, false)
    }
}

/**
 * `PclInstanceFilePage`：空目录整页换成居中的空状态卡；有文件时为 搜索框 → 管理按钮卡 → 列表卡。
 */
@Composable
private fun VersionFolder(profile: UiProfile, state: DeskState, actions: DeskActions, modifier: Modifier, folder: String, title: String) {
    if (folder == "mods" && profile.version != RustGame.VERSION && !state.info(profile).moddable) {
        Box(modifier.fillMaxSize().padding(40.dp), contentAlignment = Alignment.Center) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PclEmptyState(
                    title = "该实例不可使用模组",
                    content = "你需要先安装 Forge、Fabric 等模组加载器才能使用模组，请在下载页面安装这些实例。\n" +
                        "如果你已经安装过了模组加载器，那么你很可能选择了错误的实例，请点击实例选择按钮切换实例。",
                    buttonText = "转到下载页面",
                    secondary = listOf("实例选择" to { actions.navigate(Tab.INSTANCES) }),
                ) {
                    PclPendingSection.openDownload(0)
                    actions.navigate(Tab.DOWNLOAD)
                }
            }
        }
        return
    }
    val p = pclPalette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rust = profile.version == RustGame.VERSION
    val rustMods = rust && folder == "mods"
    val packPage = folder == "resourcepacks"
    val gameVersion = state.info(profile).gameVersion ?: profile.version
    val spec = remember(folder, rust) {
        val normal = folderSpec(folder)
        if (rust && folder == "schematics") normal.copy(emptyContent = "可导入和管理原理图，在游戏内使用需要兼容的 Rust 模组。")
        else if (rustMods) normal.copy(emptyContent = "可下载或导入 Rust 内容模组（.smod）和原生源码包（.hnmod）。")
        else normal
    }
    var refresh by remember { mutableIntStateOf(0) }
    var keyword by remember(folder) { mutableStateOf("") }
    val home = remember(profile.version, state.versionToken, folder) { versionGameDir(context, state, profile) }
    val dir = File(home, if (rustMods) "sunrise-mods" else folder)
    if (!rust && folder == "shaderpacks") {
        val info = state.info(profile)
        val ready by produceState<Boolean?>(null, dir, info, state.versionToken, refresh) {
            value = null
            value = withContext(Dispatchers.IO) {
                ShaderLoader.installed(File(state.gameDir), info, File(dir.parentFile, "mods"))
            }
        }
        var manage by remember(dir, info) { mutableStateOf(false) }
        if (!manage && ready != true) {
            Box(modifier.fillMaxSize().padding(40.dp), contentAlignment = Alignment.Center) {
                if (ready == null) {
                    PclText("正在检测光影加载器…", color = p.gray2)
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        PclEmptyState(
                            title = "该实例未检测到光影加载器",
                            content = if (info.moddable)
                                "请先安装与当前实例兼容的 Iris、Oculus 或 OptiFine。\n如果已经安装，请检查模组是否启用，或切换到正确的实例。"
                            else "请先安装 OptiFine，或安装 Fabric、Forge 等模组加载器后再添加兼容的光影模组。\n如果已经安装，请切换到对应的实例。",
                            buttonText = if (info.moddable) "下载光影模组" else "转到下载页面",
                            secondary = listOf("实例选择" to { actions.navigate(Tab.INSTANCES) },
                                "管理光影包" to { manage = true }),
                        ) {
                            PclPendingSection.openDownload(if (info.moddable) 1 else 0)
                            actions.navigate(Tab.DOWNLOAD)
                        }
                    }
                }
            }
            return
        }
    }
    var files by remember(dir) { mutableStateOf<List<FolderEntry>?>(null) }
    var busy by remember(dir) { mutableStateOf(false) }
    var covers by remember(dir) { mutableStateOf<Map<String, CatalogProject>>(emptyMap()) }
    if (rustMods && !files.isNullOrEmpty()) LaunchedEffect(dir, files?.map { it.mod?.id }) {
        try { covers = RustResources.installedProjects() }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { /* Local management remains available offline. */ }
    }
    val downloads = if (rustMods || packPage) FileDownloads.activeCount else 0
    LaunchedEffect(dir, refresh, downloads) {
        try {
            files = withContext(Dispatchers.IO) {
                val packs = if (packPage) ResourcePackSettings.enabled(home) else emptySet<String>()
                fun entry(f: File, mod: RustInstanceFiles.Mod? = null): FolderEntry {
                    val directory = f.isDirectory
                    return FolderEntry(f, if (directory) -1L else f.length(), mod,
                        saveInfo = if (folder == "saves" && directory) saveDescription(f) else null,
                        packActive = if (packPage && (directory || f.extension.equals("zip", true))) f.name in packs else null)
                }
                if (rustMods) RustInstanceFiles.mods(home).map { entry(it.file, it) }
                else dir.listFiles().orEmpty().filterNot {
                    it.name.startsWith(".") || it.name.endsWith(".part") ||
                        (packPage && java.nio.file.Files.isSymbolicLink(it.toPath()))
                }
                    .sortedByDescending { it.lastModified() }.take(500).map { entry(it) }
            }
        } catch (e: java.io.IOException) {
            if (files == null) files = emptyList()
            actions.notice("读取失败", e.message.orEmpty())
        }
    }
    fun edit(block: () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { withContext(Dispatchers.IO) { block() } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { actions.notice("操作失败", e.message.orEmpty()) }
            finally { busy = false; refresh++ }
        }
    }
    val paths = if (rustMods) "内容模组  $dir\n原生源码  ${File(home, "sunrise-native-mods")}" else dir.path
    val openFolder = { actions.notice("$title 文件夹", "$paths\n\n应用私有目录，其他文件管理器通常无法直接打开；可用「${spec.importText ?: "导入"}」把文件放进来。") }
    val download = spec.downloadIndex?.let { index -> { PclPendingSection.openDownload(index, rust && (folder == "shaderpacks" || folder == "mods")); actions.navigate(Tab.DOWNLOAD) } }
    val importer = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (busy) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    when {
                        rustMods -> context.contentResolver.openInputStream(uri)?.use { RustInstanceFiles.importMod(home, it) }
                            ?: error("无法读取模组文件")
                        folder == "saves" -> ResourceImport.importWorld(context, uri, dir)
                        else -> ResourceImport.importFile(context, uri, folder, dir)
                    }
                }
                PclToastHost.push("已导入「$name」", PclToastTheme.Green)
                refresh++
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { actions.notice("导入失败", e.message ?: "未知错误") }
            finally { busy = false }
        }
    }
    val doImport: (() -> Unit)? = spec.importText?.let { { importer.launch(arrayOf("*/*")) } }
    val list = files
    if (list == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { PclText("正在读取文件列表…", color = p.gray2) }
        return
    }
    // 投影原理图：没装投影 Mod 时这个文件夹不会自己出现东西，空状态改成去下载 Mod。
    var projectionMod by remember(dir) { mutableStateOf<Boolean?>(null) }
    if (!rust && folder == "schematics") LaunchedEffect(dir) {
        projectionMod = withContext(Dispatchers.IO) { hasProjectionMod(File(dir.parentFile, "mods")) }
    }
    if (list.isEmpty() && folder == "schematics" && projectionMod == false) {
        Box(modifier.fillMaxSize().padding(40.dp), contentAlignment = Alignment.Center) {
            PclEmptyState("您尚未安装投影 Mod", "未检测到 Litematica、WorldEdit、Schematica 或 Axiom。\n" +
                "投影原理图由它们保存到 schematics 文件夹，请先安装一个投影 Mod。", "下载 Mod",
                listOf("打开文件夹" to openFolder)) { PclPendingSection.openDownload(1); actions.navigate(Tab.DOWNLOAD) }
        }
        return
    }
    if (list.isEmpty()) {
        Box(modifier.fillMaxSize().padding(40.dp), contentAlignment = Alignment.Center) {
            val secondary = buildList<Pair<String, () -> Unit>> {
                if (spec.importText != null && doImport != null) add(spec.importText to doImport)
                if (download != null) add("打开文件夹" to openFolder)
            }
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                PclEmptyState(spec.emptyTitle, spec.emptyContent, spec.downloadText?.takeIf { download != null } ?: "打开文件夹", secondary) {
                    if (download != null) download() else openFolder()
                }
                if (folder == "saves" || folder == "mods") FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PluginActions(PluginScene(if (folder == "mods") PluginSlot.MODS else PluginSlot.SAVES, profile, home), actions, busy)
                }
            }
        }
        return
    }
    val matches = if (keyword.isBlank()) list else list.filter { it.file.name.contains(keyword.trim(), ignoreCase = true) || covers[it.mod?.id]?.title?.contains(keyword.trim(), true) == true }
    val modPage = folder == "mods"
    var filter by remember(dir) { mutableStateOf<Boolean?>(null) }
    val managed = modPage || packPage
    val itemType = if (packPage) "资源包" else "模组"
    val manageable = matches.filter { if (packPage) it.packActive != null else it.isMod }
    val visible = if (filter == null) matches else manageable.filter { it.active == filter }
    var selected by remember(dir, keyword, filter) { mutableStateOf(emptySet<File>()) }
    val selectable = if (managed) manageable.filter { filter == null || it.active == filter } else emptyList()
    val chosen = selectable.filter { it.file in selected }
    val selecting = chosen.isNotEmpty()
    fun select(file: File) {
        if (!busy) selected = if (file in selected) selected - file else selected + file
    }
    fun batch(active: Boolean?) {
        val targets = chosen.filter { active == null || it.active != active }
        edit {
            if (packPage) {
                ResourcePackSettings.update(home, targets.map { it.file }, active == true, gameVersion)
                if (active != null) return@edit
            }
            val errors = mutableListOf<String>()
            for (entry in targets) {
                try {
                    if (active == null) entry.remove(home)
                    else RustInstanceFiles.setActive(home, entry.file, entry.mod, active)
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { errors += entry.file.name + "  " + e.message.orEmpty() }
            }
            if (errors.isNotEmpty()) error("有 ${errors.size} 个${itemType}操作失败\n" + errors.take(5).joinToString("\n"))
        }
        selected = emptySet()
    }
    androidx.activity.compose.BackHandler(enabled = selecting) { selected = emptySet() }
    Box(modifier.fillMaxSize()) {
        PclPageScroll(Modifier.fillMaxSize()) {
            PclClassicSearch(keyword, if (modPage) "搜索 Mod 名称或文件名" else "搜索$title", onChange = { keyword = it })
            PclCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(15.dp)) {
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PclButton("打开文件夹", Modifier.widthIn(min = 110.dp), colorState = PclColorState.Highlight, height = 35.dp, onClick = openFolder)
                    if (spec.importText != null && doImport != null) PclButton(spec.importText, Modifier.widthIn(min = 110.dp), height = 35.dp, onClick = doImport)
                    if (!managed) PclButton("刷新", Modifier.widthIn(min = 110.dp), height = 35.dp) { refresh++ }
                    if (download != null && spec.downloadText != null) PclButton(spec.downloadText, Modifier.widthIn(min = 110.dp), height = 35.dp, onClick = download)
                    if (folder == "saves") SavePluginActions(profile, home, actions, busy)
                    if (modPage) PluginActions(PluginScene(PluginSlot.MODS, profile, home), actions, busy)
                    if (managed) PclButton("全选", Modifier.widthIn(min = 110.dp), height = 35.dp,
                        enabled = !busy && chosen.size < selectable.size) {
                        selected = selectable.map { it.file }.toSet()
                    }
                }
            }
            PclCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 15.dp, top = 13.dp, end = 18.dp, bottom = 22.dp)) {
                if (managed) {
                    val enabledCount = manageable.count { it.active }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            val all = if (keyword.isBlank()) "全部" else "搜索结果"
                            PclPillButton("$all (${matches.size})", filter == null, highlight = true, textEnd = 10.dp) { filter = null }
                            PclPillButton("已启用 ($enabledCount)", filter == true, highlight = true, textEnd = 10.dp) { filter = true }
                            PclPillButton("已禁用 (${manageable.size - enabledCount})", filter == false, highlight = true, textEnd = 10.dp) { filter = false }
                        }
                        PclIconButton(PclIcons.refresh, "刷新", enabled = !busy, size = 28.dp) { refresh++ }
                    }
                } else if (folder == "saves" && keyword.isBlank()) {
                    PclText("存档列表 (${visible.size})", color = p.color2, bold = true)
                } else PclText(if (keyword.isBlank()) "共 ${visible.size} 个" else "搜索结果 ${visible.size} 个", color = p.gray2, fontSize = 12)
                Spacer(Modifier.height(7.dp))
                if (visible.isEmpty()) PclText("没有符合当前搜索条件的条目。", Modifier.padding(vertical = 6.dp), color = p.gray2)
                else visible.forEach { entry -> key(entry.file) {
                    val (f, size, mod) = entry
                    val details = if (size < 0) "文件夹" else Formatter.formatShortFileSize(context, size)
                    val remove: () -> Unit = {
                        actions.confirm("删除「${f.name}」？", "确定要删除「${f.name}」吗？此操作不可恢复。", "删除") {
                            edit {
                                if (entry.packActive != null) ResourcePackSettings.update(home, listOf(f), false, gameVersion)
                                entry.remove(home)
                            }
                        }
                    }
                    val filename = f.name.removeSuffix(".disabled")
                    if ((modPage && entry.isMod) || entry.packActive != null) {
                        val active = entry.active
                        val project = covers[mod?.id]
                        val status = if (mod?.native == true) {
                            if (active) "源码包可用 · 需编译" else "源码包已禁用 · 需编译"
                        } else if (active) "已启用" else "已禁用"
                        val toggle: () -> Unit = {
                            edit {
                                if (packPage) ResourcePackSettings.update(home, listOf(f), !active, gameVersion)
                                else RustInstanceFiles.setActive(home, f, mod, !active)
                            }
                        }
                        val subtitle = if (project != null) "$filename · $status · $details" else "$status · $details"
                        PclListItem(title = project?.title ?: filename, info = subtitle,
                            height = 44.dp, enabled = !busy, radio = true, checked = f in selected,
                            strikeTitle = !active && modPage, actionSize = 31.dp,
                            onClick = { select(f) }, onLongClick = { if (f !in selected) select(f) },
                            logoContent = {
                                if (packPage) key(refresh, downloads) {
                                    PclResourceIcon(null, PclIcons.dlResourcePack, null, archive = f, side = 34.dp)
                                } else PclResourceIcon(project?.iconUrl, PclIcons.instanceMod, project,
                                    archive = f.takeIf { size >= 0 }, side = 34.dp)
                            },
                            buttons = if (selecting) emptyList() else listOf(
                                PclListItemButton(if (active) PclIcons.modDisable else PclIcons.modEnable,
                                    (if (active) "禁用 " else "启用 ") + filename, toggle),
                                PclListItemButton(PclIcons.delete, "删除 $filename", remove)
                            ))
                    } else if (entry.saveInfo != null) {
                        val enter = { actions.launchWorld(profile.id, f.name) }
                        PclListItem(title = f.name, info = entry.saveInfo, height = 44.dp, enabled = !busy,
                            logoContent = { SaveCover(f, refresh) }, onClick = enter, actionSize = 34.dp,
                            buttons = listOf(
                                PclListItemButton(PclIcons.delete, "删除 ${f.name}", remove),
                                PclListItemButton(PclIcons.navHome, "快捷进入 ${f.name}", enter)
                            ))
                    } else {
                        PclListItem(title = f.name, info = details, height = 44.dp, enabled = !busy,
                            buttons = if (selecting) emptyList() else listOf(PclListItemButton(PclIcons.delete, "删除 ${f.name}", remove)))
                    }
                } }
            }
            if (selecting) Spacer(Modifier.height(82.dp))
        }
        if (selecting) PclCard(
            modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 10.dp),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp),
        ) {
            PclText("已选 ${chosen.size} / ${selectable.size}", Modifier.align(Alignment.CenterHorizontally).padding(vertical = 3.dp), color = p.color2)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                ModAction("启用", logo = PclIcons.modEnable, enabled = chosen.any { !it.active }) { batch(true) }
                ModAction("禁用", logo = PclIcons.modDisable, enabled = chosen.any { it.active }) { batch(false) }
                ModAction("删除", logo = PclIcons.delete) {
                    val names = chosen.joinToString("\n", limit = 6, truncated = "…") { it.file.name }
                    actions.confirm("删除选中的 ${chosen.size} 个${itemType}？", "此操作不可恢复。\n\n$names", "删除") { batch(null) }
                }
                ModAction("取消选择", logo = PclIcons.close) { selected = emptySet() }
            }
        }
    }
}

private val projectionMods = listOf("litematica", "worldedit", "schematica", "axiom")

/** mods 文件夹里有没有投影类 Mod（按文件名判断，不解包）。 */
internal fun hasProjectionMod(mods: File): Boolean = mods.listFiles().orEmpty().any { f ->
    val n = f.name.lowercase()
    (n.endsWith(".jar") || n.endsWith(".jar.disabled")) && projectionMods.any { it in n }
}

@Composable
private fun LoginFields(o: VersionOptions, write: (VersionOptions) -> Unit, actions: DeskActions, rust: Boolean) {
    val p = pclPalette
    SetupRow("登录方式") {
        PclDownloadComboBox(o.login, if (rust) RustPlayer.loginRules else LoginRule.entries.toList(), { it.label }, Modifier.fillMaxWidth()) { write(o.copy(login = it)); actions.versionChanged() }
    }
    if (o.login.thirdParty) {
        val passport = o.login == LoginRule.UNIFIED_PASSPORT
        Spacer(Modifier.height(9.dp))
        SetupRow(if (passport) "服务器 ID" else "认证服务器") {
            PclInlineField(o.authServer, if (passport) "服主后台 → 集成说明 中提供的服务器 ID" else "Yggdrasil API 认证服务器的完整地址",
                Modifier.fillMaxWidth()) { write(o.copy(authServer = it.take(260))) }
        }
        if (!passport) {
            Spacer(Modifier.height(9.dp))
            SetupRow("注册链接") {
                PclInlineField(o.authRegister, "注册账号的网页地址，如 https://xxxxx.xxx/auth/register",
                    Modifier.fillMaxWidth()) { write(o.copy(authRegister = it.take(260))) }
            }
            Spacer(Modifier.height(9.dp))
            SetupRow("服务器名称") {
                PclInlineField(o.authName, "显示在登录页面的服务器名称", Modifier.fillMaxWidth()) { write(o.copy(authName = it.take(64))) }
            }
        }
    }
    if (o.login == LoginRule.AUTHLIB) {
        Spacer(Modifier.height(12.dp))
        PclButton("设置为 LittleSkin", Modifier.widthIn(min = 150.dp), colorState = PclColorState.Highlight, height = 35.dp) {
            write(o.copy(authServer = LITTLESKIN_AUTH_SERVER, authRegister = LITTLESKIN_REGISTER_URL, authName = LITTLESKIN_SERVER_NAME))
            PclToastHost.push("已填入 LittleSkin 的认证服务器。", PclToastTheme.Green)
        }
    }
    if (o.login.thirdParty) {
        val configured = o.authServer.isNotBlank()
        PclText(
            if (configured) "已配置：${o.authServer}。回到首页即可用邮箱和密码登录这个服务器上的账号。"
            else "请填写认证服务器地址，然后回到首页用邮箱和密码登录。",
            Modifier.padding(top = 8.dp), color = if (configured) p.gray2 else p.redDark, fontSize = 12)
    }
    if (rust && o.login.thirdParty) {
        PclText("请填写 HTTPS 认证地址。Rust 版将使用皮肤站角色和皮肤，联机时请加入使用同一认证服务的服务器。",
            Modifier.padding(top = 8.dp), color = p.gray2, fontSize = 12)
    }
}

@Composable
private fun AutoServerField(version: String, options: VersionOptions, write: (VersionOptions) -> Unit) {
    var serverError by remember { mutableStateOf<String?>(null) }
    var serverText by remember(version) { mutableStateOf(options.autoServer) }
    Spacer(Modifier.height(9.dp))
    SetupRow("自动进入服务器") {
        PclInlineField(serverText, "例如 mc.example.com:25565，留空则直接进主界面", Modifier.fillMaxWidth()) {
            serverText = it.take(260)
            if (VersionOptions.validServer(serverText)) { serverError = null; write(options.copy(autoServer = serverText.trim())) }
            else serverError = "地址格式不对：只能是域名或 IP，可带 :端口。"
        }
    }
    serverError?.let { PclText(it, color = pclPalette.redDark, fontSize = 12) }
}
