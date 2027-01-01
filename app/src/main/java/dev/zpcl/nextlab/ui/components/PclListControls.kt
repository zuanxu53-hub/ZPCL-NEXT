/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 列表、提示条、复选框与图标按钮（PCL2 MyHint / MyListItem / MyCheckBox / MyIconButton 的几何与配色）。
 */
package dev.zpcl.nextlab

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zpcl.nextlab.pcltheme.PclDimens
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclHairline
import dev.zpcl.nextlab.pcltheme.pclPalette

internal enum class PclHintTheme { Blue, Green, Red, Yellow }

/** `MyHint`：左侧 3dp 色条、圆角 2；文字 12,9 内边距。配色取自 MyHint.xaml.vb 与 ZPCL 绿条。 */
@Composable
internal fun PclHint(text: String, modifier: Modifier = Modifier, theme: PclHintTheme = PclHintTheme.Red) {
    val (back, bar, fore) = when (theme) {
        PclHintTheme.Blue -> Triple(Color(0xFFD9ECFF), Color(0xFF1172D4), Color(0xFF0F64B8))
        PclHintTheme.Green -> Triple(Color(0xFFDFF5E1), Color(0xFF21A63A), Color(0xFF197A2B))
        PclHintTheme.Red -> Triple(Color(0xFFFFDDDF), Color(0xFFD82929), Color(0xFFBF0B0B))
        PclHintTheme.Yellow -> Triple(Color(0xFFFFEBD7), Color(0xFFF57A00), Color(0xFFD86C00))
    }
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(PclDimens.hintCorner)).background(back)
            .drawBehind { drawRect(bar, size = Size(PclDimens.hintBarWidth.toPx(), size.height)) }
            .padding(start = PclDimens.hintBarWidth)
            .padding(horizontal = PclDimens.hintPaddingH, vertical = PclDimens.hintPaddingV),
    ) { PclText(text, color = fore) }
}

/** `MyCheckBox`：18×18、圆角 3、边框 1.1；未选 color1 / 选中 color2 / 禁用 gray5；文字起始 26。 */
@Composable
internal fun PclCheckBox(
    text: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val p = pclPalette
    val interaction = remember { MutableInteractionSource() }
    val border by animateColorAsState(
        when { !enabled -> p.gray5; checked -> p.color2; else -> p.color1 }, tween(150), label = "pclCheck",
    )
    val scale by animateFloatAsState(if (checked) 1f else 0f, tween(if (checked) 250 else 120, easing = backOut), label = "pclCheckScale")
    Row(
        modifier.padding(vertical = 2.dp).clickable(enabled = enabled, role = Role.Checkbox, interactionSource = interaction, indication = null) {
            onCheckedChange(!checked)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(PclDimens.checkBoxSize).clip(RoundedCornerShape(PclDimens.checkBoxCorner)).background(p.halfWhite)
                .border(PclDimens.checkBoxBorder, border, RoundedCornerShape(PclDimens.checkBoxCorner)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(PclIcons.check, null, tint = border, modifier = Modifier.size(PclDimens.checkBoxLogo).graphicsLayer { scaleX = scale; scaleY = scale })
        }
        if (text.isNotEmpty()) {
            Spacer(Modifier.width(PclDimens.settingTextStart - PclDimens.checkBoxSize))
            Text(text, style = PclTextStyle.base(p).copy(color = if (enabled) p.color1 else p.gray5), overflow = TextOverflow.Visible)
        }
    }
}

internal data class PclListItemButton(val logo: ImageVector, val tooltip: String, val onClick: () -> Unit)

/** `MyIconButton`：25×25，图形 15×15；Color 主题 color4，指向 color2，禁用 gray5。 */
@Composable
internal fun PclIconButton(logo: ImageVector, description: String, enabled: Boolean = true, size: Dp = 25.dp, onClick: () -> Unit) {
    val p = pclPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.pclHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val tint by animateColorAsState(
        when { !enabled -> p.gray5; hovered || pressed -> p.color2; else -> p.color4 }, tween(120), label = "pclIconBtn",
    )
    Box(
        Modifier.size(size).semantics { contentDescription = description }
            .clickable(enabled = enabled, role = Role.Button, interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { PclFittedIcon(logo, tint, maxWidth = (size - 10.dp).value) }
}

/**
 * `MyListItem` 的 RadioBox 形态：左 6dp 勾选列（选中竖条 5 宽、高 height-12，先 200ms 冲 40% 再回弹），
 * 图标列 34(+4)，标题 14 号 + 12 号说明；指向时 color7 α190 底与 color6 描边；行内按钮 25dp。
 */
@Composable
internal fun PclListItem(
    title: String,
    modifier: Modifier = Modifier,
    info: String? = null,
    logo: ImageVector? = null,
    logoScale: Float = 1f,
    radio: Boolean = false,
    checked: Boolean = false,
    height: Dp = PclDimens.listItemHeight,
    enabled: Boolean = true,
    buttons: List<PclListItemButton> = emptyList(),
    /** 位图图标（如版本方块图标），占用与 [logo] 相同的 34 宽图标列。 */
    logoContent: (@Composable () -> Unit)? = null,
    /** 外层容器接管点击时传入同一个 source：本项只跟着显示按下底色。 */
    interactionSource: MutableInteractionSource? = null,
    /** false 时本项按下不自己缩放（外层整体缩放时用）。 */
    scaleOnPress: Boolean = true,
    strikeTitle: Boolean = false,
    actionSize: Dp = 25.dp,
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val p = pclPalette
    val interaction = interactionSource ?: remember { MutableInteractionSource() }
    val hovered by interaction.pclHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val active = enabled && (hovered || pressed)
    val isChecked = radio && checked
    val content by animateColorAsState(
        when { !enabled -> p.gray2; isChecked -> p.color2; else -> p.color1 }, tween(200), label = "pclItemFg",
    )
    val back by animateColorAsState(if (active) p.color7.copy(alpha = 190f / 255f) else Color.Transparent, tween(if (active) 60 else 0), label = "pclItemBg")
    val edge by animateColorAsState(if (active) p.color6 else Color.Transparent, tween(if (active) 60 else 0), label = "pclItemEdge")
    val scale by animateFloatAsState(if (pressed && scaleOnPress) 0.98f else 1f, tween(if (pressed) 108 else 540), label = "pclItemScale")
    val shape = RoundedCornerShape(6.dp)
    val reserve = maxOf(4, 5 + buttons.size * actionSize.value.toInt()).dp

    Box(
        modifier.heightIn(min = height).graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape).background(back).border(pclHairline(), edge, shape)
            .then(if (onLongClick != null) Modifier.semantics { selected = checked }.combinedClickable(
                enabled = enabled, role = Role.Checkbox, interactionSource = interaction, indication = null,
                onLongClick = onLongClick, onClick = { onClick?.invoke() }
            ) else Modifier.clickable(enabled = enabled && onClick != null, role = if (radio) Role.RadioButton else Role.Button,
                interactionSource = interaction, indication = null) { onClick?.invoke() }),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = height), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(if (radio) 6.dp else 2.dp).height(height), contentAlignment = Alignment.CenterStart) {
                if (radio) {
                    val bar = remember { Animatable(0f) }
                    LaunchedEffect(checked) {
                        val full = (height - 12.dp).value
                        if (checked) {
                            bar.animateTo(bar.value + (full - bar.value) * 0.4f, tween(200, easing = fluentOut))
                            bar.animateTo(full, tween(300, easing = backOut))
                        } else bar.animateTo(0f, tween(120))
                    }
                    if (bar.value > 0f) Box(Modifier.width(5.dp).height(bar.value.dp).clip(RoundedCornerShape(2.dp))
                        .background(if (enabled) p.color3 else p.gray5))
                }
            }
            if (logoContent != null) {
                Box(Modifier.width(38.dp).height(height).padding(horizontal = if (onLongClick != null) 2.dp else 4.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center) { logoContent() }
            } else if (logo != null) {
                Box(Modifier.width(38.dp).height(height).padding(start = 8.dp, top = 8.dp, end = 6.dp, bottom = 8.dp),
                    contentAlignment = Alignment.Center) {
                    val box = minOf(24f, (height - 16.dp).value) * logoScale
                    PclFittedIcon(logo, content, maxWidth = box)
                }
            }
            Column(Modifier.weight(1f).padding(start = 4.dp, end = reserve, bottom = 2.dp), verticalArrangement = Arrangement.Center) {
                Text(title, textDecoration = if (strikeTitle) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
                    style = PclTextStyle.base(p).copy(color = if (strikeTitle && !isChecked) p.gray2 else content, fontSize = PclDimens.listItemFontSize.sp,
                    fontWeight = FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!info.isNullOrEmpty()) Text(info, style = PclTextStyle.base(p).copy(
                    color = if (enabled) p.gray2 else p.gray5, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (buttons.isNotEmpty()) Row(Modifier.align(Alignment.CenterEnd).padding(end = 5.dp)) {
            buttons.forEach { PclIconButton(it.logo, it.tooltip, enabled = enabled, size = actionSize, onClick = it.onClick) }
        }
    }
}

private val fluentOut = CubicBezierEasing(0.1f, 0.9f, 0.2f, 1f)
private val backOut = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
