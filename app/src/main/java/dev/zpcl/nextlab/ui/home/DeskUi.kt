/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 主界面外壳、左栏与版本页；经典布局参照 Plain Craft Launcher 2 的界面规格。
 */
package dev.zpcl.nextlab

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zpcl.nextlab.pcltheme.PclDimens
import dev.zpcl.nextlab.pcltheme.PclEase
import dev.zpcl.nextlab.pcltheme.PclMotion
import dev.zpcl.nextlab.pcltheme.PclStaggerIn
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclPalette
import dev.zpcl.nextlab.pcltheme.rememberPclPageEnter

internal data class SideEntry(val title: String, val icon: ImageVector? = null)

private val downloadEntries by lazy {
    listOf(SideEntry("原版游戏", PclIcons.dlGame), SideEntry("Starling", PclIcons.instanceOverview),
        SideEntry("Mod", PclIcons.instanceMod),
        SideEntry("整合包", PclIcons.instanceExport), SideEntry("存档", PclIcons.dlDataPack),
        SideEntry("资源包", PclIcons.dlResourcePack), SideEntry("光影包", PclIcons.dlShader))
}
private val setupEntries by lazy {
    listOf(SideEntry("启动", PclIcons.setupLaunch), SideEntry("联机", PclIcons.setupLink),
        SideEntry("个性化", PclIcons.setupUi), SideEntry("其他", PclIcons.setupSystem),
        SideEntry("控制设置", PclIcons.setupControl), SideEntry("手柄设置", PclIcons.setupGamepad),
        SideEntry("Java 管理", PclIcons.setupJava), SideEntry("控制管理", PclIcons.setupControlManage))
}
private val otherEntries by lazy {
    listOf(SideEntry("帮助", PclIcons.otherHelp), SideEntry("关于与鸣谢", PclIcons.otherAbout),
        SideEntry("百宝箱", PclIcons.otherTools), SideEntry("反馈", PclIcons.otherFeedback),
        SideEntry("社区", PclIcons.otherVote))
}

private val PCL_LEFT_ITEM_FIXED_WIDTH = 79.dp

/** 设置子页面只有前四个（启动 / 联机 / 个性化 / 其他）可隐藏，对应 PCL 的同名开关。 */
private fun setupHidden(index: Int) = index in 0..3 && PclPersonalize.isHidden(PclHiddenKeys.setup(index))
private fun otherHidden(index: Int) = PclPersonalize.isHidden(PclHiddenKeys.other(index))

/** 从别的页面跳到「下载」某个分区（例如资源页的「下载新存档」）；进入下载页时取走一次。 */
internal object PclPendingSection {
    private var download: Int? = null
    // 版本管理沿用 0 原版、1—5 社区资源的逻辑编号，Starling 只占用左栏的第二行。
    private var rustTarget: Int? = null
    fun openDownload(index: Int, rust: Boolean = false) {
        download = if (index > 0) index + 1 else 0
        rustTarget = download.takeIf { rust }
    }
    fun takeRustTarget() = rustTarget.also { rustTarget = null }
    fun takeDownload(): Int? = download.also { download = null }
}

private val downloadLabels by lazy { downloadEntries.map { it.title } }
private val setupLabels = listOf("启动", "联机", "个性化", "其他", "控制设置", "手柄设置", "Java 管理", "控制管理")
private val otherLabels = listOf("帮助", "关于与鸣谢", "百宝箱", "反馈", "社区")

/**
 * 按实测最宽标题，固定列宽 79dp + 实测宽度 + 4dp。
 */
@Composable
internal fun pclLeftPanelWidth(
    labels: List<String>,
    fontSize: Int = PclDimens.leftItemFontSize,
): Dp {
    val p = pclPalette
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = PclTextStyle.listTitle(p).copy(fontSize = fontSize.sp)
    return remember(labels, style, density, measurer) {
        val widest = labels.maxOfOrNull { measurer.measure(it, style).size.width } ?: 0
        with(density) { PCL_LEFT_ITEM_FIXED_WIDTH + (widest + 2).toDp() + 4.dp }
    }
}

/**
 * 主体区域：
 * - 白色侧栏背景与 4dp 阴影通过 180ms `outFluentExtraStrong` 缓动到新宽度（仅在 draw 阶段读，不重排内容）；
 * - 侧栏内容列宽即时切换并限制在窗口宽的 42% 以内；
 * - 切页时侧栏逐项滑入，右栏按 PCL 的曲线淡入和回弹。
 */
@Composable
internal fun PclShellBody(
    state: DeskState,
    actions: DeskActions,
    downloadDetail: DownloadDetail?,
    downloadState: SaveableStateHolder,
    onOpenDownload: (DownloadDetail) -> Unit,
    onCloseVanilla: () -> Unit,
    modifier: Modifier = Modifier,
    /** 非空时左栏切换成 PCL2 的 `PanLaunching`（启动中），右侧页面保持原样。 */
    launching: LaunchProgress? = null,
    launchingName: String = "",
    launchingAccount: String = "离线登录",
    launchingHint: String = "",
    onCancelLaunch: () -> Unit = {},
) {
    val p = pclPalette
    var selected by rememberSaveable(state.tab.name, state.editingId) {
        mutableIntStateOf(if (state.tab == Tab.DOWNLOAD) PclPendingSection.takeDownload() ?: 0 else 0)
    }
    val rustTarget = rememberSaveable(state.tab.name) {
        if (state.tab == Tab.DOWNLOAD) PclPendingSection.takeRustTarget() ?: -1 else -1
    }
    var downloadRefresh by remember { mutableIntStateOf(0) }
    val catalogState = rememberSaveableStateHolder()
    val pageState = rememberSaveableStateHolder()
    val isResourceDetail = state.tab == Tab.DOWNLOAD && downloadDetail is DownloadDetail.Resource
    val vanillaDetail = (downloadDetail as? DownloadDetail.Vanilla)?.version
    val homePanelOnRight = state.tab == Tab.HOME && state.homePanelOnRight

    // 功能隐藏：当前一级页被藏起来就回启动页；当前子页面被藏起来就跳到第一个还显示的子页面
    val tabHidden = PclHiddenKeys.of(state.tab)?.let(PclPersonalize::isHidden) == true
    LaunchedEffect(tabHidden) { if (tabHidden) actions.navigate(Tab.HOME) }
    val sectionHidden: ((Int) -> Boolean)? = when (state.tab) {
        Tab.ENGINE -> ::setupHidden
        Tab.MORE -> ::otherHidden
        else -> null
    }
    if (sectionHidden != null && (sectionHidden(selected) || (state.tab == Tab.ENGINE && selected !in setupEntries.indices))) {
        val count = if (state.tab == Tab.ENGINE) setupLabels.size else otherLabels.size
        (0 until count).firstOrNull { !sectionHidden(it) }?.let { first -> SideEffect { selected = first } }
    }

    val rawWidth: Dp = when {
        // 启动进度只在「启动」页占左栏；其它页面沿用各自的宽度。
        launching != null && state.tab == Tab.HOME -> PclDimens.leftPanelWidth
        isResourceDetail -> 0.dp
        state.tab == Tab.HOME -> PclDimens.leftPanelWidth
        state.tab == Tab.SERVERS -> 0.dp
        state.tab == Tab.INSTANCES -> PclDimens.leftPanelWidth
        state.tab == Tab.VERSION -> pclLeftPanelWidth(versionLabels)
        state.tab == Tab.DOWNLOAD -> pclLeftPanelWidth(downloadLabels)
        state.tab == Tab.ENGINE -> pclLeftPanelWidth(setupLabels)
        state.tab == Tab.MORE -> pclLeftPanelWidth(otherLabels)
        else -> PclDimens.leftPanelNarrowWidth
    }

    BoxWithConstraints(modifier.fillMaxSize().pclBodyWash()) {
        val maxLeft = maxWidth * 0.42f
        val leftWidth = if (rawWidth > maxLeft) maxLeft else rawWidth
        val leftBgWidth = animateDpAsState(
            targetValue = leftWidth,
            animationSpec = tween(180, easing = PclEase.outFluentExtraStrong),
            label = "pclLeftBgWidth",
        )
        val leftBarShadow = remember {
            Brush.horizontalGradient(listOf(Color(0x0A000000), Color.Transparent))
        }
        val leftBarShadowRight = remember {
            Brush.horizontalGradient(listOf(Color.Transparent, Color(0x0A000000)))
        }
        val leftBarShadowWidth = with(LocalDensity.current) { PclDimens.leftShadowWidth.toPx() }
        val viewportHeight = maxHeight

        val leftContent: @Composable () -> Unit = {
            // 启动进度页只属于「启动」标签的左栏：PCL2 的 PanLaunching 是 PageLaunchLeft
            // 内部的一个状态面板，切到「下载 / 设置」等页面时左栏应当显示那些页面自己的内容。
            if (launching != null && state.tab == Tab.HOME) {
                // 启动中：左栏整块换成 PanLaunching（PCL2 的 PageChangeToLaunching 就是换 PanInput → PanLaunching）。
                PclLaunchingPage(
                    progress = launching,
                    versionName = launchingName,
                    accountLabel = launchingAccount,
                    hint = launchingHint,
                    onCancel = onCancelLaunch,
                    modifier = Modifier.fillMaxSize(),
                )
            } else key(state.tab, isResourceDetail) {
                when {
                    isResourceDetail || state.tab == Tab.SERVERS -> Unit
                    state.tab == Tab.HOME -> PclLaunchLeftColumn(state, actions, Modifier.fillMaxSize(), viewportHeight)
                    state.tab == Tab.INSTANCES -> PclInstanceLeft(state, actions)
                    state.tab == Tab.VERSION -> PclVersionLeft(selected) { selected = it }
                    state.tab == Tab.DOWNLOAD -> PclSectionLeft(
                        entries = downloadEntries,
                        selected = selected,
                        groupIndex = 2,
                        groupTitle = "社区资源",
                        withRefresh = true,
                        // 原版安装页盖在分类页上面：点左栏任何一项都先关掉它，否则右侧一直停在安装页
                        onSelect = { index ->
                            if (vanillaDetail != null) onCloseVanilla()
                            selected = index
                        },
                        onRefresh = { index ->
                            if (vanillaDetail != null) onCloseVanilla()
                            selected = index
                            downloadRefresh++
                        },
                    )
                    state.tab == Tab.ENGINE -> PclSectionLeft(
                        pluginSettings = true,
                        entries = setupEntries,
                        selected = selected,
                        hidden = ::setupHidden,
                        onSelect = { selected = it },
                    )
                    state.tab == Tab.MORE -> PclSectionLeft(
                        entries = otherEntries,
                        selected = selected,
                        hidden = ::otherHidden,
                        onSelect = { selected = it },
                    )
                }
            }
        }

        val rightContent: @Composable (Modifier) -> Unit = { area ->
            if (state.tab == Tab.DOWNLOAD && downloadDetail is DownloadDetail.Resource) {
                Box(area) { PclResourceDetailPage(downloadDetail.project, downloadDetail.query, state) }
            } else if (state.tab == Tab.DOWNLOAD) {
                downloadState.SaveableStateProvider("download") {
                    if (vanillaDetail != null) {
                        Box(area) { PclVanillaInstallPage(vanillaDetail, onCloseVanilla) }
                    } else {
                        key(selected) {
                            catalogState.SaveableStateProvider(if (rustTarget == selected) "rust-$selected" else selected) {
                                PclDownloadContent(selected, state, downloadRefresh, area, onOpenDownload, rustTarget == selected)
                            }
                        }
                    }
                }
            } else {
                val editingVersion = state.tab == Tab.VERSION
                val pageKey = "${state.tab.name}:$selected"
                pageState.SaveableStateProvider(pageKey) {
                    key(if (editingVersion) state.editingId else null) {
                        when (state.tab) {
                            Tab.HOME -> PclLaunchRightColumn(state, actions, area)
                            Tab.SERVERS -> PclLinkContent(state, actions, area)
                            Tab.ENGINE -> PclSetupContent(selected, state, actions, area)
                            Tab.MORE -> PclOtherContent(selected, state, actions, area)
                            Tab.INSTANCES -> PclSelectRight(state, actions, area)
                            Tab.VERSION -> PclVersionContent(selected, state, actions, area)
                            Tab.DOWNLOAD -> Unit
                        }
                    }
                }
            }
        }

        PclBackgroundImage(Modifier.matchParentSize())
        Box(Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val w = leftBgWidth.value.toPx()
                        if (w <= 0f) return@drawBehind
                        if (homePanelOnRight) {
                            val x = size.width - w
                            drawRect(color = p.sidebarBackground, topLeft = Offset(x, 0f), size = Size(w, size.height))
                            drawRect(
                                brush = leftBarShadowRight,
                                topLeft = Offset(x - leftBarShadowWidth, 0f),
                                size = Size(leftBarShadowWidth, size.height),
                            )
                        } else {
                            drawRect(color = p.sidebarBackground, size = Size(w, size.height))
                            drawRect(
                                brush = leftBarShadow,
                                topLeft = Offset(w, 0f),
                                size = Size(leftBarShadowWidth, size.height),
                            )
                        }
                    },
            )
            Row(Modifier.fillMaxSize()) {
                if (homePanelOnRight) {
                    rightContent(Modifier.weight(1f).fillMaxHeight())
                    Box(Modifier.width(leftWidth).fillMaxHeight()) { leftContent() }
                } else {
                    if (leftWidth > 0.dp) {
                        Box(Modifier.width(leftWidth).fillMaxHeight()) { leftContent() }
                    }
                    rightContent(Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}

@Composable
internal fun PclSectionLeft(
    entries: List<SideEntry>,
    selected: Int,
    pluginSettings: Boolean = false,
    groupIndex: Int = -1,
    groupTitle: String? = null,
    withRefresh: Boolean = false,
    hidden: (Int) -> Boolean = { false },
    onSelect: (Int) -> Unit,
    onRefresh: ((Int) -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .selectableGroup()
            .padding(top = PclDimens.sideListTop, bottom = 12.dp),
    ) {
        // MyPageLeft.TriggerShowAnimation 会按 GetAllAnimControls 的顺序逐个入场，
        // 分组标题（TextBlock）也占一个序号，所以这里用一个连标题一起递增的下标。
        var animIndex = 0
        entries.forEachIndexed { index, entry ->
            if (hidden(index)) return@forEachIndexed
            if (index == groupIndex && groupTitle != null) {
                PclStaggerIn(animIndex++, labelAlpha = PclMotion.LEFT_ENTER_LABEL_ALPHA) { PclSideGroup(groupTitle) }
            }
            val rowAnim = animIndex++
            key(index) {
                PclStaggerIn(rowAnim) {
                    if (withRefresh && onRefresh != null) {
                        Box(Modifier.fillMaxWidth()) {
                            PclSideRow(entry, selected = selected == index, trailingSpace = 35.dp) { onSelect(index) }
                            PclDownloadRefreshIcon("刷新${entry.title}", Modifier.align(Alignment.CenterEnd).padding(end = 5.dp), side = true) {
                                onRefresh(index)
                            }
                        }
                    } else {
                        PclSideRow(entry, selected = selected == index, trailingSpace = 35.dp) { onSelect(index) }
                    }
                }
            }
        }
        if (pluginSettings) DynamicPluginSlots(PluginSlot.SETUP)
    }
}

@Composable
internal fun PclSideGroup(text: String) {
    val p = pclPalette
    PclText(text, Modifier.padding(start = 13.dp, top = 20.dp, end = 5.dp, bottom = 4.dp)
        .semantics { heading() }, color = p.color1, fontSize = 12)
}

@Composable
internal fun PclSideRow(entry: SideEntry, selected: Boolean? = null, trailingSpace: androidx.compose.ui.unit.Dp = 8.dp,
    onClick: (() -> Unit)? = null) {
    val p = pclPalette
    val source = remember { MutableInteractionSource() }
    val hovered by source.pclHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val color by animateColorAsState(if (selected == true || hovered || pressed) p.color3 else p.color1,
        tween(100), label = "leftItem")
    val fill by animateColorAsState(when {
        pressed -> p.color7
        hovered -> p.color8
        selected == true -> p.white
        // 不能用 Color.Transparent（透明黑）：白→透明黑的插值中途是半透明灰，取消选中时会闪一下
        else -> p.white.copy(alpha = 0f)
    }, tween(100), label = "leftItemBackground")
    val action = when {
        onClick == null -> Modifier
        selected != null -> Modifier.selectable(selected, interactionSource = source, indication = null, role = Role.RadioButton, onClick = onClick)
        else -> Modifier.clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
    }
    Row(Modifier.fillMaxWidth().heightIn(min = PclDimens.sideItemHeight).background(fill).then(action)
        .drawBehind {
            if (selected == true) drawRoundRect(p.color3, topLeft = androidx.compose.ui.geometry.Offset(0f, 6.dp.toPx()),
                size = Size(5.dp.toPx(), (size.height - 12.dp.toPx()).coerceAtLeast(0f)),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
        }.padding(start = 14.dp, end = trailingSpace, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp, 20.dp), contentAlignment = Alignment.Center) {
            entry.icon?.let { icon ->
                PclFittedIcon(icon, color, maxWidth = 24f, maxHeight = 18f)
            }
        }
        Spacer(Modifier.width(4.dp))
        PclText(entry.title, color = color, fontSize = PclDimens.leftItemFontSize)
    }
}

@Composable
internal fun PclPageScroll(modifier: Modifier = Modifier,
    topInset: Dp = PclDimens.contentTop,
    gap: Dp = PclDimens.cardGap,
    enterToken: Any? = Unit,
    content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    val enter = rememberPclPageEnter(enterToken)
    Box(modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = enter.fade.value
                    translationY = PclMotion.pageEnterOffsetY.toPx() * (1f - enter.move.value)
                }
                .verticalScroll(scroll)
                .padding(
                    start = PclDimens.contentSide,
                    end = PclDimens.contentSide,
                    top = topInset,
                    bottom = PclDimens.contentBottom,
                ),
            verticalArrangement = Arrangement.spacedBy(gap),
            content = content,
        )
        PclScrollBar(
            state = scroll,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .padding(1.dp)
                .graphicsLayer {
                    translationX = PclMotion.scrollBarEnterOffsetX.toPx() * (1f - enter.bar.value)
                },
        )
    }
}

@Composable
internal fun PclHintBand(text: String, modifier: Modifier = Modifier) {
    val p = pclPalette
    Box(modifier.fillMaxWidth().background(p.color7, RoundedCornerShape(PclDimens.hintCorner))
        .drawBehind { drawRect(p.color3, size = Size(PclDimens.hintBarWidth.toPx(), size.height)) }
        .padding(horizontal = PclDimens.hintPaddingH, vertical = PclDimens.hintPaddingV)) {
        PclText(text, color = p.color2)
    }
}

@Composable
internal fun PclTextAction(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = pclPalette
    Box(modifier.heightIn(min = 36.dp).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 7.dp, vertical = 4.dp), contentAlignment = Alignment.CenterStart) {
        PclText(text, color = p.color3)
    }
}

@Composable
internal fun PclFittedIcon(icon: ImageVector, tint: Color, maxWidth: Float, maxHeight: Float = maxWidth) {
    val (width, height) = pclIconFit(icon.viewportWidth, icon.viewportHeight, maxWidth, maxHeight)
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(width.dp, height.dp))
}

@Composable
internal fun PclClassicSearch(value: String, hint: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    val p = pclPalette
    PclCard(modifier = modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            PclFittedIcon(PclIcons.search, p.color1, maxWidth = 14f)
            Spacer(Modifier.width(8.dp))
            BasicTextField(value = value, onValueChange = { onChange(it.take(80)) }, singleLine = true,
                textStyle = PclTextStyle.base(p).copy(fontSize = 13.5.sp), cursorBrush = SolidColor(p.color3),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.weight(1f).semantics { contentDescription = hint }.padding(vertical = 6.dp),
                decorationBox = { inner -> Box { if (value.isEmpty()) PclText(hint, color = p.gray3); inner() } })
            if (value.isNotEmpty()) PclTextAction("清空", onClick = { onChange("") })
        }
    }
}
