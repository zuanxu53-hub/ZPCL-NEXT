/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「设置」与「更多」的各分区页面。经典卡片与行布局参照 Plain Craft Launcher 2 的界面规格手写。
 */
package dev.zpcl.nextlab

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.PclDimens
import dev.zpcl.nextlab.pcltheme.pclHairline
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.launch

/** 设置左栏分区的零基索引。 */
@Composable
internal fun PclSetupContent(
    section: Int,
    state: DeskState,
    actions: DeskActions,
    modifier: Modifier = Modifier,
) {
    key(section) {
        PclPageScroll(modifier = modifier, enterToken = section) {
            when (section) {
                0 -> SetupLaunchPage(actions, state.activeId)
                1 -> SetupLinkContent()
                2 -> SetupPersonalizePage(state, actions)
                3 -> SetupSystemContent(state)
                4 -> SetupControlPage()
                5 -> SetupGamepadPage()
                6 -> SetupJavaContent()
                7 -> SetupControlManagePage()
                else -> PclHintBand("没有此设置分区。")
            }
        }
    }
}

/** 更多左栏分区的零基索引。 */
@Composable
internal fun PclOtherContent(
    section: Int,
    state: DeskState,
    actions: DeskActions,
    modifier: Modifier = Modifier,
) {
    key(section) {
        PclPageScroll(modifier = modifier, enterToken = section) {
            when (section) {
                0 -> OtherHelpContent()
                1 -> OtherAboutContent(actions)
                2 -> {
                    SetupUnavailable("百宝箱", "本版不提供彩蛋、存储清理或游戏垃圾清理。")
                    SetupUnavailable("回声洞", "未接入留言服务。")
                    SetupUnavailable("下载自定义文件", "本版不支持按任意 URL 下载文件。")
                }
                3 -> {
                    PclHintBand("反馈前建议先查看启动前检查或内置引擎的诊断信息。")
                    SettingsPageCard("反馈与资源渠道") {
                        PclText("本构建没有内置反馈提交入口。向发布者反馈时，请附上复现步骤和必要的诊断信息，避免分享私密数据。")
                        DiagnosticActions(actions)
                    }
                }
                4 -> OtherCommunityContent()
                else -> PclHintBand("没有此更多分区。")
            }
        }
    }
}

@Composable
private fun SetupSystemContent(state: DeskState) {
    val context = LocalContext.current
    val s = SystemSetup.ensureLoaded(context)
    fun update(f: (SystemSetup) -> SystemSetup) = SystemSetup.write(context, f(s))

    // ---- 下载
    SettingsPageCard("下载") {
        SystemCombo("游戏内容下载源", MirrorSource.entries.toList(), s.gameDownloadSource, { it.label }) { v ->
            update { it.copy(gameDownloadSource = v) }
        }
        SystemCombo("资源平台下载源", MirrorSource.entries.toList(), s.assetPlatformSource, { it.label }) { v ->
            update { it.copy(assetPlatformSource = v) }
        }
        SystemSlider("最大线程数", s.downloadThreads, SystemSetup.MIN_THREADS..SystemSetup.MAX_THREADS) { v ->
            update { it.copy(downloadThreads = v) }
        }
    }

    // ---- Mod 与整合包
    SettingsPageCard("Mod 与整合包") {
        SystemCombo("搜索 Mod 的平台", ResourcePlatform.entries.toList(), s.searchModPlatform, { it.label }) { v ->
            update { it.copy(searchModPlatform = v) }
        }
        SystemCombo("搜索整合包的平台", ResourcePlatform.entries.toList(), s.searchModpackPlatform, { it.label }) { v ->
            update { it.copy(searchModpackPlatform = v) }
        }
        SystemCombo("搜索资源包的平台", ResourcePlatform.entries.toList(), s.searchResourcePackPlatform, { it.label }) { v ->
            update { it.copy(searchResourcePackPlatform = v) }
        }
        SystemCombo("搜索光影的平台", ResourcePlatform.entries.toList(), s.searchShadersPlatform, { it.label }) { v ->
            update { it.copy(searchShadersPlatform = v) }
        }
    }

    // ---- 游戏内悬浮窗
    SettingsPageCard("游戏内悬浮窗") {
        PclCheckBox("Java 版优先使用高刷新率（可能增加耗电）", s.javaHighRefresh) { v -> update { it.copy(javaHighRefresh = v) } }
        PclCheckBox("显示实时帧率（FPS）", s.showFps) { v -> update { it.copy(showFps = v) } }
        PclCheckBox("显示内存占用", s.showMemory) { v -> update { it.copy(showMemory = v) } }
        PclCheckBox("显示菜单悬浮球", s.showMenuBall) { v -> update { it.copy(showMenuBall = v) } }
        SystemSlider("悬浮球不透明度（%）", s.menuBallOpacity, SystemSetup.MIN_BALL_OPACITY..SystemSetup.MAX_BALL_OPACITY, "%") { v ->
            update { it.copy(menuBallOpacity = v) }
        }
    }

    // ---- AI 分析
    AiSettingsCard()
    // ---- 启动器信息
    val ram = androidx.compose.runtime.produceState<LaunchSettings.Ram?>(null, context) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { LaunchSettings.ram(context) }
    }.value
    val installedCount = state.installed.values.count { it.installed }
    val accountCount = maxOf(1, state.offlineNames.size)
    val p = pclPalette
    SettingsPageCard("启动器信息") {
        SystemInfoRow("已安装版本", "$installedCount 个", p.color1)
        SystemInfoRow("已登录账户", "$accountCount 个", p.color1)
        SystemInfoRow("当前版本", state.activeProfile?.name ?: "未选择", p.color1)
        SystemInfoRow("设备内存", ram?.let { "%.1f GB / %.1f GB".format(it.usedMiB / 1024f, it.totalMiB / 1024f) } ?: "读取中…", p.color1)
        SystemInfoRow("设备架构", System.getProperty("os.arch") ?: state.deviceAbi, p.color1)
        Spacer(Modifier.height(6.dp))
        PclHint("以上信息读取自当前设备与已安装的游戏版本。", theme = PclHintTheme.Blue)
    }

    // ---- 调试选项（默认折叠）
    SettingsPageCard("调试选项", collapsible = true, initiallyCollapsed = true) {
        SystemCombo("主界面操作菜单位置", ActionMenuSide.entries.toList(), s.actionMenuSide, { it.label }) { v ->
            update { it.copy(actionMenuSide = v) }
        }
        PclCheckBox("打开启动器时自动展开任务菜单", s.autoExpandTaskMenu) { v ->
            update { it.copy(autoExpandTaskMenu = v) }
        }
    }
}

@Composable
private fun SystemRow(label: String, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        PclText(label, Modifier.width(140.dp).padding(end = 16.dp))
        Box(Modifier.weight(1f)) { control() }
    }
}

@Composable
private fun <T> SystemCombo(label: String, items: List<T>, selected: T, labelOf: (T) -> String, onSelect: (T) -> Unit) {
    SystemRow(label) { PclDownloadComboBox(selected, items, labelOf, Modifier.fillMaxWidth(), enabled = true, onSelect = onSelect) }
}

@Composable
private fun SystemSlider(label: String, value: Int, range: IntRange, suffix: String = "", onChange: (Int) -> Unit) {
    val v = value.coerceIn(range)
    SystemRow(label) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PclSlider(v.toFloat(), range.first.toFloat()..range.last.toFloat(), 1f, label, Modifier.weight(1f)) {
                onChange(it.toInt().coerceIn(range))
            }
            PclText("$v$suffix", Modifier.width(52.dp).padding(start = 12.dp))
        }
    }
}

@Composable
private fun SystemInfoRow(label: String, value: String, valueColor: androidx.compose.ui.graphics.Color) {
    SystemRow(label) { PclText(value, color = valueColor) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiagnosticActions(actions: DeskActions) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PclButton("查看检查项", colorState = PclColorState.Highlight, height = 48.dp, onClick = actions::showPreflight)
        PclButton("内置引擎", height = 48.dp, onClick = actions::launchEmbedded)
    }
}

@Composable
private fun SettingValue(label: String, value: String) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 245.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Column {
                PclText(label, bold = true)
                PclText(value)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PclText(label, Modifier.width(128.dp))
                PclText(value, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SetupUnavailable(
    title: String,
    text: String,
    collapsible: Boolean = false,
    initiallyCollapsed: Boolean = false,
) {
    SettingsPageCard(title, collapsible, initiallyCollapsed) {
        PclText(text, color = pclPalette.gray2)
    }
}

@Composable
private fun SettingsPageCard(
    title: String,
    collapsible: Boolean = false,
    initiallyCollapsed: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    PclCard(
        title = title,
        modifier = Modifier.fillMaxWidth(),
        collapsible = collapsible,
        initiallyCollapsed = initiallyCollapsed,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }
}

private val nextLabHelp = listOf(
    "如何安装 Minecraft？" to "在「下载」选择游戏版本，进入安装页后可直接在标题处修改版本名称，按「开始下载」安装。",
    "如何安装 Forge / Fabric？" to "在安装页点选 Forge、NeoForge、Fabric 或 Quilt 的版本，四者只能选一个；OptiFine 可以单独安装，也可以与 Forge 一起安装。",
    "如何修改游戏内存？" to "在「设置 → 启动 → 内存分配」选择自动配置或自定义；某个版本需要单独设置时，在「版本选择 → 设置」填写独立内存（0 表示跟随全局）。",
    "如何更换渲染器？" to "在「设置 → 启动 → 渲染器」选择。Kopper Zink 使用系统 Vulkan，Freedreno 和 Panfrost 分别面向 Adreno 和 Mali。若设备驱动不兼容，请切回 GL4ES 或 MobileGlues。",
    "如何安装 Mod？" to "在「下载 → Mod」可以搜索和查看项目文件；应用内下载、安装和管理暂未接入。",
    "联机功能怎么用？" to "在「联机」添加或复制服务器地址。本版不建立连接，也不提供房间或邀请码。",
    "启动失败怎么办？" to "先到「设置 → 启动」查看检查项，再打开内置引擎看自检结果。Java 自检成功不代表 Minecraft 已运行。",
)

@Composable
private fun OtherHelpContent() {
    var keyword by rememberSaveable { mutableStateOf("") }
    val palette = pclPalette
    PclClassicSearch(keyword, "搜索帮助", onChange = { keyword = it })
    Box(
        Modifier.fillMaxWidth()
            .background(palette.redBack, RoundedCornerShape(PclDimens.hintCorner))
            .drawBehind { drawRect(palette.redDark, size = Size(PclDimens.hintBarWidth.toPx(), size.height)) }
            .padding(horizontal = PclDimens.hintPaddingH, vertical = PclDimens.hintPaddingV),
    ) {
        PclText("该帮助文档仅支持简体中文", color = palette.redDark)
    }
    val query = keyword.trim()
    val entries = nextLabHelp.filter { (title, body) ->
        title.contains(query, ignoreCase = true) || body.contains(query, ignoreCase = true)
    }
    entries.forEach { (title, body) -> SettingsPageCard(title) { PclText(body) } }
    if (entries.isEmpty()) SettingsPageCard("没有找到匹配的帮助") { PclText("试试其他关键词。") }
}

private data class OtherCredit(
    @DrawableRes val iconRes: Int,
    val title: String,
    val info: String,
    val button: String,
    val url: String,
    val highlighted: Boolean = false,
)

private val pclCredit = OtherCredit(
    R.drawable.img_launcher_pcl2, "Plain Craft Launcher 2", "经典界面设计与图标来源。本启动器并非 PCL 官方产品。",
    "查看原项目", "https://github.com/Meloong-Git/PCL", highlighted = true,
)

private val specialThanks = listOf(
    OtherCredit(R.drawable.img_avatar_ltcat, "龙腾猫跃", "Plain Craft Launcher 2 的作者", "打开主页", "https://github.com/LTCatt"),
    OtherCredit(R.drawable.img_launcher_pojav, "PojavLauncher", "JVM 启动桥、窗口与输入适配的上游（LGPL-3.0）", "GitHub 页面", "https://github.com/PojavLauncherTeam/PojavLauncher"),
    OtherCredit(R.drawable.img_project_mobileglues, "MobileGlues · MobileGL-Dev", "随包的 MobileGlues 渲染器（LGPL-2.1）", "GitHub 页面", "https://github.com/MobileGL-Dev/MobileGlues"),
    OtherCredit(R.drawable.img_avatar_bangbang93, "bangbang93", "BMCLAPI 镜像源（版本清单、加载器回退与测速）", "赞助镜像源", "https://meloong.com/afd/a/bangbang93"),
    OtherCredit(R.drawable.img_platform_mcmod, "MC 百科", "Mod 与整合包中文索引及详情百科直达", "打开百科", "https://www.mcmod.cn/"),
    OtherCredit(R.drawable.img_avatar_mcim, "z0z0r4", "MCIM 社区资源镜像源与图标回退", "MCIM 主页", "https://github.com/mcmod-info-mirror"),
    OtherCredit(R.drawable.img_project_starling, "Starling", "Rust 版的 Android 运行组件与资源包", "GitHub 页面", "https://github.com/starling-client/starling"),
    OtherCredit(R.drawable.img_project_zalith, "ZalithLauncher 2", "Kopper Zink、Mesa 和 VirGLRenderer 图形组件来源", "GitHub 页面", "https://github.com/ZalithLauncher/ZalithLauncher2"),
    OtherCredit(R.drawable.img_project_terracotta, "Terracotta 陶瓦联机", "联机大厅、节点列表与 Android 接口", "GitHub 页面", "https://github.com/burningtnt/Terracotta"),
)

@Composable
private fun OtherAboutContent(actions: DeskActions) {
    SettingsPageCard("关于") {
        OtherAboutRow(R.drawable.ic_launcher_logo, "ZPCL Next Lab", "独立编写的 Android Minecraft 启动器，遵循 GNU GPL-3.0 或更高版本。", "内置引擎", onClick = actions::launchEmbedded)
        OtherAboutRow(R.drawable.ic_launcher_logo, "源代码与许可", "随包组件适用各自的许可证，详见组件来源清单。", "组件来源与许可证", onClick = actions::showEngineLicense)
        OtherCreditRow(pclCredit)
    }
    SettingsPageCard("特别鸣谢") {
        specialThanks.forEach { OtherCreditRow(it) }
    }
    SettingsPageCard("许可与版权声明", collapsible = true, initiallyCollapsed = true) {
        PclText("本启动器遵循 GNU GPL-3.0 或更高版本。PojavLauncher 组件遵循 LGPL-3.0，MobileGlues 遵循 LGPL-2.1，其余随包组件适用各自的许可证。")
        PclTextAction("组件来源与许可证", onClick = actions::showEngineLicense)
    }
}

@Composable
private fun OtherCommunityContent() {
    SetupUnavailable("社区", "本版没有内置投票或社区服务。")
}

@Composable
private fun OtherCreditRow(credit: OtherCredit) {
    val uriHandler = LocalUriHandler.current
    var failed by rememberSaveable(credit.url) { mutableStateOf(false) }
    OtherAboutRow(credit.iconRes, credit.title, credit.info, credit.button, highlighted = credit.highlighted) {
        failed = try {
            uriHandler.openUri(credit.url)
            false
        } catch (_: IllegalArgumentException) {
            true
        }
    }
    if (failed) PclText("无法打开链接，请确认设备有可用的浏览器。", color = pclPalette.redDark)
}

@Composable
private fun OtherAboutRow(
    @DrawableRes iconRes: Int,
    title: String,
    info: String,
    button: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = pclPalette
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stackAction = maxWidth < 320.dp * fontScale
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 45.dp).padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) {
                // Starling 的自适应图标由前景和独立底色组成。
                val icon = Modifier.size(34.dp)
                val style = when (iconRes) {
                    R.drawable.img_project_starling ->
                        icon.clip(CircleShape).background(Color(0xFF0B1020)).scale(1.45f)
                    R.drawable.ic_launcher_logo, R.drawable.img_avatar_ltcat,
                    R.drawable.img_avatar_mcim, R.drawable.img_avatar_bangbang93 -> icon.clip(CircleShape)
                    else -> icon
                }
                Image(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = style,
                )
            }
            Column(Modifier.weight(1f).padding(end = 15.dp)) {
                PclText(title, fontSize = 13)
                PclText(info, color = palette.gray2, fontSize = 12)
                if (stackAction) PclTextAction(button, onClick = onClick)
            }
            if (!stackAction) {
                PclButton(
                    text = button,
                    colorState = if (highlighted) PclColorState.Highlight else PclColorState.Normal,
                    onClick = onClick,
                )
            }
        }
    }
}
