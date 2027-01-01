/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 顶部标题栏。
 */
package dev.zpcl.nextlab

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zpcl.nextlab.pcltheme.PclDimens
import dev.zpcl.nextlab.pcltheme.PclEase
import dev.zpcl.nextlab.pcltheme.pclPalette

@Composable
internal fun PclTitleBar(active: Tab, navigate: (Tab) -> Unit, minimize: () -> Unit, close: () -> Unit,
    innerTitle: String? = null, onInnerBack: () -> Unit = {}, backTo: Tab = Tab.HOME) {
    val p = pclPalette
    val titleBrush = remember(p.titleBarGradient) { Brush.horizontalGradient(p.titleBarGradient) }
    // 固定 48dp 高，居中胶囊条 + 左右固定边距 Logo 与窗口按钮。
    Box(
        modifier = Modifier.fillMaxWidth().height(PclDimens.titleBarHeight).background(titleBrush),
    ) {
        if (innerTitle != null || active.inner) {
            val halfGap = PclDimens.titleButtonGap / 2
            Row(
                modifier = Modifier.align(Alignment.CenterStart)
                    .padding(start = PclDimens.titleInnerBackStart - halfGap, end = 88.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TitleAction(PclIcons.back, "返回", logoScale = 0.87f) {
                    if (innerTitle != null) onInnerBack() else navigate(backTo)
                }
                Spacer(Modifier.width(PclDimens.titleInnerTitleStart - PclDimens.titleInnerBackStart - PclDimens.titleButtonSize - halfGap))
                androidx.compose.material3.Text(
                    text = innerTitle ?: active.title,
                    style = dev.zpcl.nextlab.pcltheme.PclTextStyle.base(p).copy(color = p.color8, fontSize = 15.sp),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        } else {
            PclTitleLogo(Modifier.align(Alignment.CenterStart).padding(start = PclDimens.titleLogoStart))
            PclPeekHotspot(Modifier.align(Alignment.CenterStart))
            // PanTitleSelect：居中导航条，左右让出 Logo 与最小化/关闭按钮；窄屏横向滚动。
            val scroll = rememberScrollState()
            val tabs = Tab.titleTabs.filter { t -> PclHiddenKeys.of(t)?.let { !PclPersonalize.isHidden(it) } ?: true }
            LaunchedEffect(active) {
                val index = tabs.indexOf(active).coerceAtLeast(0)
                if (scroll.maxValue > 0 && scroll.maxValue != Int.MAX_VALUE && tabs.size > 1) {
                    scroll.scrollTo(scroll.maxValue * index / tabs.lastIndex)
                }
            }
            Row(
                modifier = Modifier.align(if (PclPersonalize.titleLeft) Alignment.CenterStart else Alignment.Center)
                    .padding(start = if (PclPersonalize.titleLeft || PclPersonalize.titleMode.ordinal >= 2) logoSpace() else 66.dp, end = 78.dp)
                    .horizontalScroll(scroll)
                    .selectableGroup()
                    .padding(horizontal = PclDimens.navBarSideMargin),
                horizontalArrangement = Arrangement.spacedBy(PclDimens.navPillSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { section ->
                    PclPillButton(
                        text = section.title,
                        checked = active == section,
                        logo = sectionSymbols[section],
                        logoScale = 1f,
                        modifier = Modifier.semantics { contentDescription = "主导航：${section.title}" },
                        onClick = { navigate(section) },
                    )
                }
                DynamicPluginSlots(PluginSlot.NAV)
            }
        }
        val halfGap = PclDimens.titleButtonGap / 2
        Row(
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = PclDimens.titleButtonMarginEnd - halfGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TitleAction(PclIcons.minimize, "最小化到后台", 0.72f, minimize)
            TitleAction(PclIcons.close, "关闭启动器", 0.72f, close)
        }
    }
}

@Composable
private fun TitleAction(icon: ImageVector, label: String, logoScale: Float, action: () -> Unit) {
    val p = pclPalette
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.pclHoveredAsState()
    val scale = remember { Animatable(1f) }
    LaunchedEffect(hovered) {
        if (hovered) scale.animateTo(1.05f, tween(250, easing = PclEase.outBackWeak))
        if (scale.value != 1f) scale.animateTo(1f, tween(250, easing = PclEase.outFluentStrong))
    }
    val size = PclDimens.titleButtonSize
    // Actual targets are adjacent and fill the title bar vertically; their 28dp drawings keep the 4dp gap.
    Box(
        Modifier.size(size + PclDimens.titleButtonGap, PclDimens.titleBarHeight)
            .semantics { contentDescription = label }
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(size).graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .background(if (pressed || hovered) Color(0x32FFFFFF) else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center) {
            PclFittedIcon(icon, p.color8, maxWidth = (size - 10.dp).value * logoScale)
        }
    }
}

private val sectionSymbols by lazy {
    mapOf(
        Tab.HOME to PclIcons.navHome,
        Tab.DOWNLOAD to PclIcons.navDownload,
        Tab.SERVERS to PclIcons.navLink,
        Tab.ENGINE to PclIcons.navSetup,
        Tab.MORE to PclIcons.navOther,
    )
}

/** 「设置 → 个性化 → 标题栏」左侧显示的内容。 */
@Composable
private fun PclTitleLogo(modifier: Modifier) {
    val p = pclPalette
    when (PclPersonalize.titleMode) {
        PclTitleMode.NONE -> Unit
        PclTitleMode.DEFAULT -> androidx.compose.material3.Icon(
            imageVector = PclIcons.titleLogo, contentDescription = null, tint = Color.White,
            modifier = modifier.size(width = PclDimens.titleLogoWidth, height = PclDimens.titleLogoHeight),
        )
        PclTitleMode.TEXT -> androidx.compose.material3.Text(
            text = PclPersonalize.titleText.ifBlank { "ZPCL" },
            style = dev.zpcl.nextlab.pcltheme.PclTextStyle.base(p).copy(color = Color.White, fontSize = 16.sp),
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = modifier.widthIn(max = 140.dp),
        )
        PclTitleMode.IMAGE -> {
            val context = androidx.compose.ui.platform.LocalContext.current
            val file = remember(context) { PclPersonalize.titleImageFile(context) }
            val image = rememberPersonalImage(file, PclPersonalize.titleImageVersion, 512)
            if (image != null) androidx.compose.foundation.Image(
                bitmap = image, contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Fit, alignment = Alignment.CenterStart,
                modifier = modifier.height(28.dp).widthIn(max = 140.dp),
            ) else androidx.compose.material3.Icon(
                imageVector = PclIcons.titleLogo, contentDescription = null, tint = Color.White,
                modifier = modifier.size(width = PclDimens.titleLogoWidth, height = PclDimens.titleLogoHeight),
            )
        }
    }
}

/** 导航居左时，给左侧 Logo 让出的宽度。 */
private fun logoSpace() = when (PclPersonalize.titleMode) {
    PclTitleMode.NONE -> 12.dp
    PclTitleMode.DEFAULT -> 66.dp
    PclTitleMode.TEXT, PclTitleMode.IMAGE -> 170.dp
}

/**
 * 「功能隐藏」的临时解锁：左上角 Logo 处连点 [PclHiddenKeys.PEEK_TAP_COUNT] 次，
 * 被隐藏的入口全部重新出现 [PclHiddenKeys.PEEK_DURATION_MS]，趁这段时间去取消勾选。
 */
@Composable
private fun PclPeekHotspot(modifier: Modifier) {
    if (PclPersonalize.hidden.isEmpty() && !PclPersonalize.peeking) return
    val taps = remember { intArrayOf(0) }
    val last = remember { longArrayOf(0L) }
    Box(
        modifier.size(width = 44.dp, height = PclDimens.titleBarHeight)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                val now = System.currentTimeMillis()
                taps[0] = if (now - last[0] > 1_500L) 1 else taps[0] + 1
                last[0] = now
                if (taps[0] < PclHiddenKeys.PEEK_TAP_COUNT) return@clickable
                taps[0] = 0
                if (PclPersonalize.peeking) {
                    PclPersonalize.peekUntil = 0L
                    PclToastHost.push("被隐藏的入口已重新收起", PclToastTheme.Blue)
                } else {
                    PclPersonalize.peekUntil = now + PclHiddenKeys.PEEK_DURATION_MS
                    PclToastHost.push("被隐藏的入口临时显示 ${PclHiddenKeys.PEEK_DURATION_MS / 1000} 秒，" +
                        "可去「设置 → 个性化 → 功能隐藏」取消勾选", PclToastTheme.Green)
                }
            },
    )
    // 到点自动收回：peekUntil 是 Compose state，变化后重组即重新判断
    val until = PclPersonalize.peekUntil
    LaunchedEffect(until) {
        val wait = until - System.currentTimeMillis()
        if (wait > 0) { kotlinx.coroutines.delay(wait); PclPersonalize.peekUntil = 0L }
    }
}
