/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 下载页的搜索框、下拉框与图标按钮（PCL2 MySearchBox / MyComboBox 的经典样式）。
 */
package dev.zpcl.nextlab

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.EaseOutCirc
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclHairline
import dev.zpcl.nextlab.pcltheme.pclPalette

private val refreshIcon by lazy {
    pclVector("PclRefresh", "M512.0 838.3c-80.2 0-153.4-29.3-210.2-77.4l75.5-75.5c11.5-11.5 25.8-22.0 25.8-37.0a27.2 27.2 0 0 0-27.1-27.1H104.0c-27.1 0-27.1 23.9-27.1 27.1v271.9a27.1 27.1 0 0 0 27.1 27.1c15.0 0 27.8-16.6 42.5-31.2l77.9-77.9c76.6 67.7 177.1 108.9 287.4 108.9 221.7 0 404.5-166.0 431.2-380.6h-109.8c-25.9 154.2-159.7 271.9-321.3 271.9zM919.9 76.6c-15.0 0-27.8 16.6-42.5 31.3L799.5 185.8c-76.5-67.7-177.1-108.9-287.4-108.9-221.8 0-404.5 166.1-431.3 380.6H190.6c25.9-154.2 159.7-271.9 321.4-271.9 80.2 0 153.4 29.3 210.1 77.4l-75.5 75.5c-11.6 11.5-25.8 22.0-25.8 37.1a27.2 27.2 0 0 0 27.1 27.1h271.9c27.1 0 27.1-23.9 27.1-27.1V103.8a27.1 27.1 0 0 0-27.1-27.1z")
}
private val comboArrow by lazy {
    ImageVector.Builder("PclComboArrow", 9.dp, 5.5.dp, 9f, 5.5f).apply {
        addPath(PathParser().parsePathString("M1,1L4.5,4.5L8,1").toNodes(),
            stroke = SolidColor(Color.Black), strokeLineWidth = 1.5f)
    }.build()
}

@Composable
internal fun PclDownloadRefreshIcon(label: String, modifier: Modifier = Modifier, side: Boolean = false, onClick: () -> Unit) {
    DownloadIconButton(refreshIcon, label, modifier, if (side) 25.dp else 28.dp, if (side) 12.75f else 15.3f,
        pclPalette.color3, onClick)
}

@Composable
private fun DownloadIconButton(icon: ImageVector, label: String, modifier: Modifier, size: Dp, logoSize: Float,
    color: Color, action: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.pclHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val p = pclPalette
    Box(modifier.size(size).semantics { contentDescription = label }
        .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center) {
        PclFittedIcon(icon, if (hovered || pressed) p.color2 else color, logoSize)
    }
}

/** MySearchBox: 40dp, 14dp magnifier at x=14, text begins at x=32. */
@Composable
internal fun PclDownloadSearchBox(value: String, modifier: Modifier, hint: String,
    onSearch: (() -> Unit)? = null, onValueChange: (String) -> Unit) {
    val p = pclPalette
    PclCard(modifier = modifier, contentPadding = PaddingValues(0.dp)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.align(Alignment.CenterStart).padding(start = 14.dp)) {
                PclFittedIcon(PclIcons.search, p.color1, 14f)
            }
            if (value.isEmpty()) Text(hint, Modifier.padding(start = 32.dp, end = 40.dp),
                style = PclTextStyle.base(p).copy(color = p.gray4, fontSize = 13.5.sp),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(value = value, onValueChange = onValueChange, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = if (onSearch == null) ImeAction.Done else ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
                textStyle = PclTextStyle.base(p).copy(fontSize = 13.5.sp, lineHeight = PclTextStyle.lineHeight(13)),
                cursorBrush = SolidColor(p.color3), modifier = Modifier.fillMaxWidth()
                    .padding(start = 32.dp, end = 40.dp, top = 5.dp, bottom = 5.dp)
                    .semantics { contentDescription = hint })
            if (value.isNotEmpty()) DownloadIconButton(PclIcons.close, "清空搜索", Modifier.align(Alignment.CenterEnd)
                .padding(end = 10.dp), 24.dp, 10.5f, Color(0xA0000000)) { onValueChange("") }
        }
    }
}

/** Classic branch of MyComboBox: original foreground, padding, arrow and same-width popup. */
@Composable
internal fun <T> PclDownloadComboBox(value: T, options: List<T>, label: (T) -> String,
    modifier: Modifier, enabled: Boolean = options.size > 1, onSelect: (T) -> Unit) {
    val p = pclPalette
    val density = LocalDensity.current
    val shape = RoundedCornerShape(3.dp)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.pclHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    var expanded by remember { mutableStateOf(false) }
    var anchorWidth by remember { mutableIntStateOf(0) }
    val active = enabled && (expanded || hovered || pressed)
    val border by animateColorAsState(if (!enabled) p.gray5 else if (active) p.color2 else p.color3,
        tween(100), label = "pclComboForeground")
    val fill by animateColorAsState(if (!enabled) p.gray6 else if (active) p.color7 else p.halfWhite,
        tween(100), label = "pclComboBackground")
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, tween(200, easing = EaseOutCirc), label = "pclComboArrow")
    val overlap = with(density) { 1.5.dp.roundToPx() }
    val position = remember(overlap) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
                popupContentSize: IntSize): IntOffset {
                val x = anchorBounds.left.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
                val below = anchorBounds.bottom - overlap
                val y = if (below + popupContentSize.height <= windowSize.height) below
                    else anchorBounds.top - popupContentSize.height + overlap
                return IntOffset(x, y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
            }
        }
    }
    Box(modifier) {
        Box(Modifier.fillMaxWidth().heightIn(min = 28.dp).clip(shape).background(fill)
            .border(pclHairline(), border, shape)
            .clickable(enabled = enabled, interactionSource = interaction, indication = null, role = Role.Button) { expanded = !expanded }
            .onSizeChanged { anchorWidth = it.width }) {
            Text(label(value), Modifier.align(Alignment.CenterStart).padding(start = 8.5.dp, end = 21.5.dp, top = 3.dp, bottom = 3.dp),
                style = PclTextStyle.base(p).copy(color = border, fontSize = 13.sp, lineHeight = PclTextStyle.lineHeight(13)),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(comboArrow, contentDescription = null, tint = border, modifier = Modifier.align(Alignment.CenterEnd)
                .padding(end = 8.5.dp).size(9.dp, 5.5.dp).rotate(rotation))
        }
        if (expanded && enabled && anchorWidth > 0) Popup(position, onDismissRequest = { expanded = false },
            properties = PopupProperties(focusable = true)) {
            // Popup 是独立窗口，会丢掉 PclTheme 乘过界面缩放的 density；不重新提供的话，
            // 弹层宽度和字号会被放大 1/uiScale 倍，并被挤到窗口左边。
            CompositionLocalProvider(LocalDensity provides density) {
            Column(Modifier.width(with(density) { anchorWidth.toDp() }).heightIn(max = 320.dp).clip(shape)
                .background(p.cardBackground).border(pclHairline(), border, shape).verticalScroll(rememberScrollState())) {
                options.forEach { item ->
                    val row = remember { MutableInteractionSource() }
                    val over by row.pclHoveredAsState()
                    Text(label(item), Modifier.fillMaxWidth().background(when {
                        item == value -> p.color6
                        over -> p.color8
                        else -> Color.Transparent
                    }).clickable(interactionSource = row, indication = null) { expanded = false; onSelect(item) }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                        style = PclTextStyle.base(p).copy(color = border, fontSize = 13.sp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            }
        }
    }
}

/**
 * 可输入的 MyComboBox（PageLoginLegacy 的 ComboName）：左侧直接输入，右侧箭头弹出历史记录。
 * 失焦或按完成键时调用 [onCommit]。
 */
@Composable
internal fun PclEditableCombo(value: String, hint: String, history: List<String>, modifier: Modifier = Modifier,
    onChange: (String) -> Unit, onCommit: (String) -> Unit) {
    val p = pclPalette
    val density = LocalDensity.current
    val shape = RoundedCornerShape(3.dp)
    var expanded by remember { mutableStateOf(false) }
    var anchorWidth by remember { mutableIntStateOf(0) }
    var hadFocus by remember { mutableStateOf(false) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, tween(200, easing = EaseOutCirc), label = "pclEditComboArrow")
    val overlap = with(density) { 1.5.dp.roundToPx() }
    val position = remember(overlap) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
                popupContentSize: IntSize): IntOffset {
                val x = anchorBounds.left.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
                val below = anchorBounds.bottom - overlap
                val y = if (below + popupContentSize.height <= windowSize.height) below
                    else anchorBounds.top - popupContentSize.height + overlap
                return IntOffset(x, y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
            }
        }
    }
    Box(modifier) {
        Row(Modifier.fillMaxWidth().height(28.dp).clip(shape).background(p.halfWhite)
            .border(pclHairline(), p.color3, shape).onSizeChanged { anchorWidth = it.width }
            .padding(start = 8.5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, style = PclTextStyle.base(p).copy(color = p.gray4, fontSize = 13.sp))
                BasicTextField(value = value, onValueChange = { onChange(it.take(32)) }, singleLine = true,
                    textStyle = PclTextStyle.base(p).copy(fontSize = 13.sp), cursorBrush = SolidColor(p.color3),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onCommit(value); focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint }
                        .onFocusChanged { s -> if (s.isFocused) hadFocus = true else if (hadFocus) { hadFocus = false; onCommit(value) } })
            }
            Box(Modifier.size(width = 26.dp, height = 28.dp).clickable(role = Role.Button) { expanded = !expanded }
                .semantics { contentDescription = "历史$hint" }, contentAlignment = Alignment.Center) {
                Icon(comboArrow, contentDescription = null, tint = p.color3, modifier = Modifier.size(9.dp, 5.5.dp).rotate(rotation))
            }
        }
        if (expanded && anchorWidth > 0) Popup(position, onDismissRequest = { expanded = false },
            properties = PopupProperties(focusable = true)) {
            CompositionLocalProvider(LocalDensity provides density) {
                Column(Modifier.width(with(density) { anchorWidth.toDp() }).heightIn(max = 240.dp).clip(shape)
                    .background(p.cardBackground).border(pclHairline(), p.color3, shape).verticalScroll(rememberScrollState())) {
                    val items = history.ifEmpty { listOf("") }
                    items.forEach { item ->
                        Text(item.ifEmpty { "还没有输入过用户名" }, Modifier.fillMaxWidth()
                            .background(if (item.isNotEmpty() && item == value) p.color6 else Color.Transparent)
                            .clickable(enabled = item.isNotEmpty()) { expanded = false; onChange(item); onCommit(item) }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                            style = PclTextStyle.base(p).copy(color = if (item.isEmpty()) p.gray3 else p.color3, fontSize = 13.sp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
