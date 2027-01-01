/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 版本选择页：左栏「文件夹列表 / 添加或导入」；右栏搜索 + 按分类折叠的版本卡片。
 *
 * 版式移植自 ZPCL（GPL-3.0）的 PclSelectLeft / PclSelectRight / PclVersionRow / PclEmptyState：
 *   · 分组标题 Margin(13,18,5,4)、Opacity 0.6、12 号；
 *   · 文件夹条目 RadioBox、高 40、右侧齿轮 + 叉；添加项 Clickable、高 34；
 *   · 版本卡片内容 Padding(20,40,18,0)，条目 Clickable、高 42，按钮依次为收藏 / 删除 / 设置；
 *   · 无版本时居中的 PanEmpty 卡：19 号主题色标题、2 高主题色细线、说明、最小宽 140 的高亮按钮。
 * 数据层是本项目自己的（ProfileBook / VersionSettings），不依赖 ZPCL/Zalith 的内核类。
 */
package dev.zpcl.nextlab

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zpcl.nextlab.pcltheme.PclStaggerIn
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclPalette

/** `PageSelectLeft` 的分组标题。 */
@Composable
private fun PclSelectGroupLabel(text: String) {
    PclText(text, Modifier.padding(start = 13.dp, top = 18.dp, end = 5.dp, bottom = 4.dp)
        .graphicsLayer(alpha = 0.6f).semantics { heading() }, fontSize = 12)
}

@Composable
internal fun PclInstanceLeft(state: DeskState, actions: DeskActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).selectableGroup()) {
        PclStaggerIn(0) { PclSelectGroupLabel("文件夹列表") }
        PclStaggerIn(1) {
            PclListItem(
                title = "游戏目录",
                info = state.gameDir,
                radio = true,
                checked = true,
                height = 40.dp,
                buttons = listOf(
                    PclListItemButton(PclIcons.gear, "游戏目录设置") {
                        actions.notice("游戏目录", "${state.gameDir}\n\n版本、存档、Mod、崩溃报告都在这里，日志在同级的 logs 文件夹。可以用文件管理器打开；若系统不让访问 Android/data，可在系统「文件」应用侧栏里选「ZPCL NEXT」。卸载应用时会一并删除，重要存档请先备份。版本隔离等选项在「设置 → 启动」与各版本的版本设置里修改。")
                    },
                    PclListItemButton(PclIcons.close, "移除游戏目录") {
                        actions.notice("无法移除", "这是启动器内置的游戏目录，不能从列表里移除。")
                    },
                ),
                onClick = {},
            )
        }
        Spacer(Modifier.height(10.dp))
        PclStaggerIn(2) { PclSelectGroupLabel("添加或导入") }
        PclStaggerIn(3) {
            PclListItem(title = "添加已有文件夹", logo = PclIcons.selectAddExistFolder, height = 34.dp, onClick = actions::importProfiles)
        }
        PclStaggerIn(4) {
            PclListItem(title = "导入整合包", logo = PclIcons.selectAddModpack, height = 34.dp, onClick = actions::importModpack)
        }
        Spacer(Modifier.height(10.dp))
    }
}

/** `PclVersionCard`：卡片顺序与默认折叠与 ZPCL 一致。 */
private enum class SelectGroup(val title: String, val collapsed: Boolean = false) {
    STAR("收藏夹"), SPECIAL("特殊版本"), MODDED("可安装 Mod"), REGULAR("常规版本"), RARE("不常用版本", true),
    APRIL("愚人节版本", true), ERROR("错误的版本", true), HIDDEN("隐藏的版本", true)
}

private fun groupOf(o: VersionOptions, info: InstalledInfo): SelectGroup = when (o.category) {
    VersionCategory.HIDDEN -> SelectGroup.HIDDEN
    VersionCategory.MODDABLE -> SelectGroup.MODDED
    VersionCategory.REGULAR -> SelectGroup.REGULAR
    VersionCategory.RARE -> SelectGroup.RARE
    VersionCategory.APRIL -> SelectGroup.APRIL
    VersionCategory.AUTO -> when {
        o.favorite -> SelectGroup.STAR
        !info.installed -> SelectGroup.ERROR
        info.moddable -> SelectGroup.MODDED
        else -> SelectGroup.REGULAR
    }
}

@Composable
internal fun PclSelectRight(state: DeskState, actions: DeskActions, modifier: Modifier) {
    val context = LocalContext.current
    var keyword by rememberSaveable { mutableStateOf("") }
    val shown = remember(state.profiles, keyword) { filterDeskProfiles(state.profiles, keyword) }
    val options = androidx.compose.runtime.produceState<Map<String, VersionOptions>?>(null, context, state.profiles, state.versionToken) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            state.profiles.associate { it.id to runCatching { VersionSettings.read(context, it.version) }.getOrDefault(VersionOptions()) }
        }
    }.value
    val versionOptions = options.orEmpty()
    val groups = remember(shown, versionOptions, state.installed) {
        shown.groupBy {
            val options = versionOptions[it.id] ?: VersionOptions()
            if (it.version == RustGame.VERSION && options.category == VersionCategory.AUTO && !options.favorite)
                SelectGroup.SPECIAL else groupOf(options, state.info(it))
        }.toSortedMap(compareBy { it.ordinal })
    }
    val only = groups.keys.singleOrNull()
    PclPageScroll(modifier) {
        PclClassicSearch(keyword, "搜索版本", onChange = { keyword = it })
        if (options == null && state.profiles.isNotEmpty()) {
            PclText("正在读取版本…")
        } else if (groups.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 20.dp), contentAlignment = Alignment.Center) {
                if (keyword.isBlank()) PclEmptyState("无可用版本", "未找到任何版本的游戏，请先下载任意版本的游戏。", "下载游戏") {
                    actions.navigate(Tab.DOWNLOAD)
                } else PclEmptyState("无可用版本", "没有与「$keyword」匹配的版本。", "清空搜索") { keyword = "" }
            }
        } else groups.forEach { (group, list) ->
            key(group) {
                PclCard(title = "${group.title} (${list.size})", modifier = Modifier.fillMaxWidth(), collapsible = true,
                    initiallyCollapsed = group.collapsed && only != group,
                    contentPadding = PaddingValues(start = 20.dp, top = 40.dp, end = 18.dp, bottom = 6.dp)) {
                    list.forEach { profile -> key(profile.id) {
                        PclVersionRow(profile, state.info(profile), versionOptions[profile.id] ?: VersionOptions(), actions)
                    } }
                }
            }
        }
    }
}

/**
 * `PclEmptyState`（PanEmpty）：卡片宽度取标题 / 说明 / 按钮三者中最宽者，细线随之拉齐。
 * 用文本测量求宽度，不依赖固有测量（卡片嵌在滚动容器里）。
 */
@Composable
internal fun PclEmptyState(title: String, content: String, buttonText: String,
    secondary: List<Pair<String, () -> Unit>> = emptyList(), onClick: () -> Unit) {
    val p = pclPalette
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val titleStyle = PclTextStyle.base(p).copy(fontSize = 19.sp, lineHeight = PclTextStyle.lineHeight(19), color = p.color3,
        textAlign = TextAlign.Center)
    val tipStyle = PclTextStyle.base(p)
    val width = with(density) {
        val t = measurer.measure(title, titleStyle).size.width.toDp()
        val c = measurer.measure(content, tipStyle).size.width.toDp() + 20.dp
        val labels = listOf(buttonText) + secondary.map { it.first }
        val minButton = if (secondary.isEmpty()) 140.dp else 118.dp
        val b = labels.fold(0.dp) { acc, l -> acc + maxOf(minButton, measurer.measure(l, PclTextStyle.button(p)).size.width.toDp() + 26.dp) } +
            14.dp * secondary.size
        maxOf(t, c, b)
    }
    PclCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 17.dp)) {
        Column(Modifier.widthIn(max = width)) {
            Text(title, Modifier.fillMaxWidth().padding(bottom = 9.dp).semantics { heading() }, style = titleStyle)
            Box(Modifier.fillMaxWidth().height(2.dp).background(p.color3))
            Text(content, Modifier.padding(start = 10.dp, top = 15.dp, end = 10.dp, bottom = 5.dp), style = tipStyle)
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
                val minButton = if (secondary.isEmpty()) 140.dp else 118.dp
                PclButton(buttonText, Modifier.widthIn(min = minButton), colorState = PclColorState.Highlight, onClick = onClick)
                for ((label, action) in secondary) PclButton(label, Modifier.widthIn(min = minButton), onClick = action)
            }
        }
    }
}

/** 版本图标：手动指定的方块，或按加载器自动选择（PCL McInstance.Logo 的规则）。 */
@DrawableRes
internal fun versionIconRes(icon: VersionIcon, info: InstalledInfo): Int = when (icon) {
    VersionIcon.COBBLESTONE -> R.drawable.pcl_block_cobblestone
    VersionIcon.COMMAND -> R.drawable.pcl_block_command_block
    VersionIcon.GOLD -> R.drawable.pcl_block_gold_block
    VersionIcon.GRASS -> R.drawable.pcl_block_grass
    VersionIcon.PATH -> R.drawable.pcl_block_grass_path
    VersionIcon.ANVIL -> R.drawable.pcl_block_anvil
    VersionIcon.REDSTONE -> R.drawable.pcl_block_redstone
    VersionIcon.LAMP -> R.drawable.pcl_block_redstone_lamp
    VersionIcon.EGG -> R.drawable.pcl_block_egg
    VersionIcon.FABRIC -> R.drawable.pcl_block_fabric
    VersionIcon.NEOFORGE -> R.drawable.pcl_block_neoforge
    VersionIcon.AUTO -> when {
        !info.installed -> R.drawable.pcl_block_redstone_lamp
        info.id == RustGame.VERSION -> R.drawable.pcl_block_command_block
        info.loader == "Fabric" || info.loader == "Quilt" -> R.drawable.pcl_block_fabric
        info.loader == "NeoForge" -> R.drawable.pcl_block_neoforge
        info.loader == "Forge" -> R.drawable.pcl_block_anvil
        info.loader == "OptiFine" -> R.drawable.pcl_block_grass_path
        else -> R.drawable.pcl_block_grass
    }
}

@Composable
internal fun PclVersionIcon(icon: VersionIcon, info: InstalledInfo, modifier: Modifier = Modifier) {
    Image(ImageBitmap.imageResource(versionIconRes(icon, info)), contentDescription = null, modifier = modifier,
        contentScale = ContentScale.Fit, filterQuality = FilterQuality.None)
}

@Composable
private fun PclVersionRow(profile: UiProfile, info: InstalledInfo, o: VersionOptions, actions: DeskActions) {
    val context = LocalContext.current
    PclListItem(
        title = profile.name,
        info = if (profile.version == RustGame.VERSION) o.description.ifBlank { info.summary } else o.description.ifBlank { if (profile.name != profile.version && info.installed) "${profile.version} · ${info.summary}" else info.summary },
        height = 42.dp,
        logoContent = { PclVersionIcon(o.icon, info, Modifier.fillMaxSize()) },
        buttons = listOfNotNull(
            PclListItemButton(if (o.favorite) PclIcons.favoriteFill else PclIcons.favorite, if (o.favorite) "取消收藏" else "收藏") {
                runCatching {
                    VersionSettings.write(context, profile.version, VersionSettings.read(context, profile.version).copy(favorite = !o.favorite))
                }
                actions.versionChanged()
            },
            PclListItemButton(PclIcons.trash, "删除") { actions.deleteProfile(profile.id) },
            PclListItemButton(PclIcons.gear, "设置") { actions.openVersionSettings(profile.id) },
        ),
        onClick = { actions.selectProfile(profile.id) },
    )
}
