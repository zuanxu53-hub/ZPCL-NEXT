/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 经典界面基础控件：按钮、胶囊按钮、卡片、单选框等。
 */

/*
 * PCL2 经典界面
 * 经典控件实现：
 * MyButton / MyRadioButton / MyCard，以及正文文本。
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package dev.zpcl.nextlab

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zpcl.nextlab.pcltheme.PclDimens
import dev.zpcl.nextlab.pcltheme.PclEase
import dev.zpcl.nextlab.pcltheme.PclMotion
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclHairline
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** PCL2 MyLoading：60×47 的镐子、两侧碎屑和底部地线。 */
@Composable
internal fun PclLoadingPickaxe(modifier: Modifier = Modifier) {
    val p = pclPalette

    // 镐子角度（度）与碎屑进度
    val angle = remember { Animatable(55f) }
    val fragAlpha = remember { Animatable(0f) }
    val fragShift = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        delay(250) // 首轮延迟（源码 `AaRotateTransform(..., 250, EaseInBack)` 的 delay）
        while (true) {
            // 1) 抬起：55° → -20°
            angle.animateTo(-20f, tween(350, easing = PclEase.inBackWeak))
            // 2) 挥下：-20° → +30°（+50）
            angle.animateTo(30f, tween(900, easing = PclEase.outFluent))
            // 3) 弹性回位（+25 → 55°）与碎屑飞出同时进行
            coroutineScope {
                launch {
                    fragAlpha.snapTo(1f)
                    fragShift.snapTo(0f)
                    delay(50)
                    fragAlpha.animateTo(0f, tween(100))
                }
                launch { fragShift.animateTo(1f, tween(180, easing = PclEase.outFluent)) }
                launch { angle.animateTo(55f, tween(900, easing = PclEase.outElasticWeak)) }
            }
        }
    }

    // Grid 60×47：镐子 + 左右碎屑 + 底部横条
    Box(modifier = modifier.size(60.dp, 47.dp)) {
        // 镐子绕自身的 (30,30) 旋转（相对 35×35 的盒子 = 0.857）
        Icon(
            imageVector = PclIcons.loadingPickaxe,
            contentDescription = null,
            tint = p.color3,
            modifier = Modifier
                .offset(x = 10.dp, y = 6.dp)
                .size(35.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(30f / 35f, 30f / 35f)
                    rotationZ = angle.value
                },
        )
        // 左侧碎屑：Margin(7,41)，RotateTransform -45，飞出 (-5,-6)
        val fragTint = p.color3
        Icon(
            imageVector = PclIcons.loadingFragment,
            contentDescription = null,
            tint = fragTint,
            modifier = Modifier
                .offset(
                    x = 7.dp + (-5).dp * fragShift.value,
                    y = 41.dp + (-6).dp * fragShift.value,
                )
                .size(3.dp, 5.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                    rotationZ = -45f
                    alpha = fragAlpha.value
                },
        )
        // 右侧碎屑：Margin(14,41)，RotateTransform 45，飞出 (+5,-6)
        Icon(
            imageVector = PclIcons.loadingFragment,
            contentDescription = null,
            tint = fragTint,
            modifier = Modifier
                .offset(
                    x = 14.dp + 5.dp * fragShift.value,
                    y = 41.dp + (-6).dp * fragShift.value,
                )
                .size(3.dp, 5.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                    rotationZ = 45f
                    alpha = fragAlpha.value
                },
        )
        // 底部横条 Rectangle 25×2
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .size(25.dp, 2.dp)
                .background(p.color3),
        )
    }
}

@Composable
private fun rememberInteraction(): Pair<MutableInteractionSource, Boolean> {
    val source = remember { MutableInteractionSource() }
    val hovered by source.pclHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    return source to (hovered || pressed)
}

// 颜色过渡按毫秒数复用不可变的 TweenSpec，仅由主线程访问。
private val pclColorSpecs = HashMap<Int, TweenSpec<Color>>(8)

private fun pclColorSpec(durationMillis: Int): TweenSpec<Color> =
    pclColorSpecs.getOrPut(durationMillis) { tween(durationMillis) }

@Composable
private fun animateTo(target: Color, durationMillis: Int = 100): Color =
    animateColorAsState(
        targetValue = target,
        animationSpec = if (durationMillis <= 0) snap() else pclColorSpec(durationMillis),
        label = "pclColor",
    ).value

/**
 * `MyButton`：按下先在 80ms 缩到 0.955，再用 700ms 缩到 0.945；
 * 抬起延迟 10ms 回弹，历时 300ms。缩放只影响绘制，不触发布局。
 */
@Composable
private fun Modifier.pclPressScale(pressed: Boolean): Modifier {
    val scale = remember { Animatable(1f) }
    LaunchedEffect(pressed) {
        if (pressed) {
            scale.animateTo(0.955f, tween(80, easing = PclEase.outFluentExtraStrong))
            scale.animateTo(0.945f, tween(700, easing = PclEase.outFluent))
        } else {
            scale.animateTo(1f, tween(300, delayMillis = 10, easing = PclEase.outFluent))
        }
    }
    return this.graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

/** `MyButton.ColorState` */
internal enum class PclColorState { Normal, Highlight, Red }

/**
 * `MyButton`：默认高 35、圆角 3、发丝描边。
 * 文字颜色始终与边框一致，对应 PCL 的 Foreground 到 BorderBrush 绑定。
 */
@Composable
internal fun PclButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colorState: PclColorState = PclColorState.Normal,
    height: Dp = PclDimens.buttonHeight,
    contentPadding: PaddingValues = PaddingValues(horizontal = 13.dp),
    logo: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    val p = pclPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.pclHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val active = hovered || pressed

    val borderColor = animateTo(
        target = when {
            !enabled -> p.gray4
            active -> if (colorState == PclColorState.Red) p.redLight else p.color3
            colorState == PclColorState.Highlight -> p.color2
            colorState == PclColorState.Red -> p.redDark
            else -> p.color1
        },
        durationMillis = if (active) 100 else 200,
    )
    val backgroundColor = animateTo(
        when {
            !enabled -> p.halfWhite
            active && colorState == PclColorState.Red -> p.redBack
            active -> p.color7
            else -> p.halfWhite
        },
    )
    val buttonShape = RoundedCornerShape(PclDimens.buttonCorner)

    Row(
        modifier = modifier
            .pclPressScale(pressed)
            .heightIn(min = height)
            .clip(buttonShape)
            .background(backgroundColor)
            .border(pclHairline(), borderColor, buttonShape)
            .clickable(enabled = enabled, role = Role.Button, interactionSource = interaction, indication = null, onClick = onClick)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        // MyButton.Logo：图标与文字同色，左侧 13 宽、与文字间距 6。
        if (logo != null) {
            PclFittedIcon(logo, borderColor, maxWidth = 13f)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = PclTextStyle.button(p).copy(color = borderColor),
            overflow = TextOverflow.Visible,
        )
    }
}

/**
 * `MyExtraTextButton`：主题色实心胶囊（外层高 52、上边距 10、胶囊高 42、圆角 20.8），
 * 左侧白色图标 18 + 间距 12 + 16 号白字，宽度随内容。
 * 版式参照 ZPCL（GPL-3.0）的 PclExtraTextButton 重新实现。
 */
@Composable
internal fun PclExtraTextButton(
    text: String,
    logo: ImageVector?,
    modifier: Modifier = Modifier,
    logoScale: Float = 1f,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val p = pclPalette
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.pclHoveredAsState()
    val back = animateTo(
        when {
            !enabled -> p.gray4
            pressed || hovered -> p.color4
            else -> p.color3
        },
    )
    val shape = RoundedCornerShape(20.8.dp)
    Box(modifier.padding(top = 10.dp).height(42.dp)) {
        Row(
            Modifier
                .pclPressScale(pressed)
                .height(42.dp)
                .clip(shape)
                .background(back)
                .clickable(enabled = enabled, role = Role.Button, interactionSource = interaction, indication = null, onClick = onClick)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (logo != null) {
                Box(Modifier.size(18.dp).graphicsLayer(scaleX = logoScale, scaleY = logoScale), contentAlignment = Alignment.Center) {
                    PclFittedIcon(logo, p.color8, maxWidth = 18f)
                }
                Spacer(Modifier.width(12.dp))
            }
            Text(
                text = text,
                style = PclTextStyle.base(p).copy(color = p.color8, fontSize = 16.sp, lineHeight = PclTextStyle.lineHeight(16)),
                maxLines = 1,
            )
        }
    }
}

/** `MyRadioButton`：标题栏白色胶囊，或登录方式使用的高亮胶囊。 */
@Composable
internal fun PclPillButton(
    text: String,
    checked: Boolean,
    logo: ImageVector? = null,
    modifier: Modifier = Modifier,
    logoScale: Float = 1f,
    highlight: Boolean = false,
    enabled: Boolean = true,
    fontSize: Int = 13,
    textEnd: Dp = PCL_PILL_TEXT_END_NO_LOGO,
    onClick: () -> Unit,
) {
    val p = pclPalette
    val (interaction, active) = rememberInteraction()

    val background = animateTo(
        when {
            !enabled -> Color.Transparent
            highlight -> when {
                checked -> p.color3
                active -> p.color7
                else -> p.semiTransparent
            }
            else -> when {
                checked -> p.white
                active -> Color(0x32EAF2FE)
                else -> p.semiTransparent
            }
        },
    )
    val contentColor = animateTo(
        when {
            !enabled -> p.gray4
            highlight -> if (checked) p.white else p.color3
            else -> if (checked) p.color3 else p.white
        },
    )

    val hasLogo = logo != null
    Row(
        modifier = modifier
            .heightIn(min = PclDimens.navPillHeight)
            .background(background, RoundedCornerShape(PclDimens.navPillCorner))
            .selectable(selected = checked, enabled = enabled, role = Role.RadioButton,
                interactionSource = interaction, indication = null, onClick = onClick)
            .padding(
                start = if (hasLogo) PclDimens.navPillLogoStart else PCL_PILL_TEXT_START_NO_LOGO,
                end = if (hasLogo) PclDimens.navPillTextEnd else textEnd,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (logo != null) {
            Icon(
                imageVector = logo,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier
                    .size(
                        (PclDimens.navPillLogoSize.value * minOf(1f, logo.viewportWidth / logo.viewportHeight)).dp,
                        (PclDimens.navPillLogoSize.value * minOf(1f, logo.viewportHeight / logo.viewportWidth)).dp,
                    )
                    .graphicsLayer(scaleX = logoScale, scaleY = logoScale),
            )
            Spacer(Modifier.width(PclDimens.navPillTextStart))
        }
        Text(
            text = text,
            style = PclTextStyle.base(p).copy(
                color = contentColor,
                fontSize = fontSize.sp,
                lineHeight = PclTextStyle.lineHeight(fontSize),
            ),
            overflow = TextOverflow.Visible,
        )
    }
}

// 无图标时仍保留 ShapeLogo 的 12dp 左边距，再叠加 LabText 的 -2dp 左边距。
private val PCL_PILL_TEXT_START_NO_LOGO = 10.dp
private val PCL_PILL_TEXT_END_NO_LOGO = 8.dp

/**
 * `MyCard`：底色 `#F5FFFFFF`、圆角 5；标题 13 号加粗、位置 (15, 12)。
 * 带标题的卡片折叠高度为 40，展开时内容高度和箭头同步动画。
 */
@Composable
internal fun PclCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    collapsible: Boolean = false,
    initiallyCollapsed: Boolean = false,
    swapLogoRight: Boolean = false,
    hasMouseAnimation: Boolean = true,
    contentPadding: PaddingValues? = null,
    collapsedState: MutableState<Boolean>? = null,
    /** 参数为变化后的折叠状态。 */
    onToggle: ((Boolean) -> Unit)? = null,
    collapsedContent: (@Composable () -> Unit)? = null,
    titleAccessory: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = pclPalette
    val slotShift = with(LocalDensity.current) { 6.dp.roundToPx() }
    val (interaction, active) = rememberInteraction()
    var innerCollapsed by remember { mutableStateOf(initiallyCollapsed) }
    val collapsed = collapsedState?.value ?: innerCollapsed
    val toggle = {
        val next = !collapsed
        if (collapsedState != null) collapsedState.value = next else innerCollapsed = next
        onToggle?.invoke(next)
    }

    // 指向阴影在 90ms 内加深，移开时立即复原。
    val cardHover = active && hasMouseAnimation
    val shadowColor = animateTo(
        if (cardHover) p.color4 else p.color1,
        if (cardHover) 90 else 0,
    )
    val shadowAlpha by animateFloatAsState(
        targetValue = if (cardHover) 0.40f else 0.07f,
        animationSpec = if (cardHover) tween(90) else snap(),
        label = "pclCardShadow",
    )
    val padding = contentPadding ?: if (title != null) {
        PaddingValues(
            start = PclDimens.cardContentStart,
            top = PclDimens.cardContentTop,
            end = PclDimens.cardContentEnd,
            bottom = PclDimens.cardContentBottom,
        )
    } else {
        PaddingValues(
            start = PclDimens.cardContentStartTight,
            top = PclDimens.cardContentBottomTight,
            end = PclDimens.cardContentEndTight,
            bottom = PclDimens.cardContentBottomTight,
        )
    }
    val cardShape = RoundedCornerShape(PclDimens.cardCorner)

    Box(
        modifier = modifier
            .then(if (title != null) Modifier.heightIn(min = PclDimens.cardCollapsedHeight) else Modifier)
            .shadow(
                elevation = 3.dp,
                shape = cardShape,
                ambientColor = shadowColor.copy(alpha = shadowAlpha),
                spotColor = shadowColor.copy(alpha = shadowAlpha),
            )
            .clip(cardShape)
            .background(p.cardBackground)
            .then(
                if (collapsible) {
                    Modifier.clickable(interactionSource = interaction, indication = null) { toggle() }
                } else {
                    Modifier
                },
            ),
    ) {
        // 内容自带边距，标题叠在 MainGrid 上而不额外占一行。
        AnimatedVisibility(
            visible = !collapsed,
            enter = expandVertically(
                animationSpec = tween(PclCardHeightDuration, easing = PclCardHeightEasing),
                expandFrom = Alignment.Top,
            ) + fadeIn(animationSpec = tween(PclCardFadeDuration)),
            exit = shrinkVertically(
                animationSpec = tween(PclCardHeightDuration, easing = PclCardHeightEasing),
                shrinkTowards = Alignment.Top,
            ) + fadeOut(animationSpec = tween(PclCardFadeDuration)),
        ) {
            Column(modifier = Modifier.padding(padding), content = content)
        }

        if (title != null) {
            Text(
                text = title,
                style = PclTextStyle.cardTitle(p).copy(
                    color = animateTo(if (cardHover) p.color2 else p.color1, 90),
                ),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = PclDimens.cardTitleX, top = PclDimens.cardTitleY),
            )
        }
        if (collapsedContent != null) {
            AnimatedVisibility(
                visible = collapsed,
                enter = fadeIn(tween(60)) +
                    slideInVertically(tween(150, easing = PclEase.outFluentWeak)) { slotShift },
                exit = fadeOut(tween(60)) + slideOutVertically(tween(60)) { slotShift },
                modifier = Modifier.align(Alignment.TopStart),
            ) {
                collapsedContent()
            }
        }
        if (titleAccessory != null) {
            Box(modifier = Modifier.align(Alignment.TopEnd)) { titleAccessory() }
        }
        if (collapsible) {
            val target = if (collapsed) (if (swapLogoRight) 270f else 0f) else 180f
            val rotationState = animateFloatAsState(
                target,
                tween(PclMotion.CARD_SWAP_DURATION, easing = PclEase.outFluentExtraStrong),
                label = "pclCardArrow",
            )
            Icon(
                imageVector = PclIcons.cardSwap,
                contentDescription = null,
                tint = animateTo(if (cardHover) p.color2 else p.color1, 90),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 17.dp, end = 16.dp)
                    .size(width = 10.dp, height = 6.dp)
                    .graphicsLayer { rotationZ = rotationState.value },
            )
        }
    }
}

// 高度与箭头同时收尾，淡入淡出提前 70ms 收尾。
private const val PclCardHeightDuration = PclMotion.CARD_SWAP_DURATION
private const val PclCardFadeDuration = 180
private val PclCardHeightEasing = PclEase.outFluent

/** `MyRadioBox` 的圆点回弹动效（`PclControls.kt`：`rememberPclRadioDotScale`）。 */
@Composable
private fun rememberPclRadioDotScale(checked: Boolean): Pair<State<Float>, State<Float>> {
    val scale = remember { Animatable(if (checked) 1f else 0f) }
    val alpha = remember { Animatable(if (checked) 1f else 0f) }
    LaunchedEffect(checked) {
        if (checked) {
            alpha.snapTo(1f)
            scale.snapTo(0f)
            scale.animateTo(1f, tween(390, easing = PclEase.outBackWeak))
        } else {
            scale.animateTo(0f, tween(150, easing = PclEase.inFluentWeak))
            delay(30)
            alpha.animateTo(0f, tween(75, easing = PclEase.linear))
        }
    }
    return scale.asState() to alpha.asState()
}

/** `MyRadioBox`：18×18 圆、边框 1.1、选中圆点 9×9，带原版回弹动画。 */
@Composable
internal fun PclRadioBox(
    text: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val p = pclPalette
    val (interaction, _) = rememberInteraction()
    val borderColor = animateTo(
        target = when {
            !enabled -> p.gray5
            checked -> p.color2
            else -> p.color1
        },
        durationMillis = 150,
    )
    val (dotScale, dotAlpha) = rememberPclRadioDotScale(checked)
    Row(
        modifier = modifier
            .height(PclDimens.checkBoxSize + 4.dp)
            .selectable(
                selected = checked,
                enabled = enabled,
                role = Role.RadioButton,
                interactionSource = interaction,
                indication = null,
                onClick = { onCheckedChange(true) },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(PclDimens.radioBoxSize)
                .clip(CircleShape)
                .background(p.halfWhite)
                .border(PclDimens.radioBoxBorder, borderColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(PclDimens.radioBoxDot)
                    .graphicsLayer {
                        scaleX = dotScale.value
                        scaleY = dotScale.value
                        alpha = dotAlpha.value
                    }
                    .clip(CircleShape)
                    .background(borderColor),
            )
        }
        if (text.isNotEmpty()) {
            Spacer(Modifier.width(PclDimens.settingTextStart - PclDimens.radioBoxSize))
            Text(
                text = text,
                style = PclTextStyle.base(p).copy(color = if (enabled) p.color1 else p.gray5),
                maxLines = 1,
            )
        }
    }
}

/** `MyScrollBar` —— 8dp 宽，底色 #01eaf2fe，指示块为主题色、圆角 3、内缩 2。 */
@Composable
internal fun PclScrollBar(
    state: ScrollState,
    modifier: Modifier = Modifier,
) {
    val p = pclPalette
    Canvas(modifier = modifier.width(PclDimens.scrollBarWidth)) {
        val scrollMax = state.maxValue
        if (scrollMax <= 0) return@Canvas
        val scrollValue = state.value
        val viewport = size.height
        val content = viewport + scrollMax
        if (content <= 0f) return@Canvas
        val thumbHeight = (viewport * viewport / content).coerceAtLeast(24.dp.toPx())
        val maxOffset = (viewport - thumbHeight).coerceAtLeast(0f)
        val offset = maxOffset * (scrollValue.toFloat() / scrollMax)
        drawRect(color = p.semiTransparent, size = size)
        drawRoundRect(
            color = p.color4,
            topLeft = Offset(2.dp.toPx(), offset + 2.dp.toPx()),
            size = Size(
                (size.width - 4.dp.toPx()).coerceAtLeast(1f),
                (thumbHeight - 4.dp.toPx()).coerceAtLeast(1f),
            ),
            cornerRadius = CornerRadius(3.dp.toPx()),
        )
    }
}

/** PCL 正文说明文本（默认 13 号，可换行）。 */
@Composable
internal fun PclText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color? = null,
    fontSize: Int = 13,
    bold: Boolean = false,
    textAlign: TextAlign? = null,
) {
    val p = pclPalette
    Text(
        text = text,
        style = PclTextStyle.base(p).copy(
            color = color ?: p.color1,
            fontSize = fontSize.sp,
            lineHeight = PclTextStyle.lineHeight(fontSize),
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            textAlign = textAlign ?: TextAlign.Unspecified,
        ),
        overflow = TextOverflow.Visible,
        modifier = modifier,
    )
}
