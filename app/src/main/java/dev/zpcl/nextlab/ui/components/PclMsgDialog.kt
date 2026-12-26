/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PCL2 MyMsgText / MyMsgInput 的 Compose 版：与 View 版 [PclMsgBox] 同一套规格（PclDimens.msg*），
 * 给需要在弹窗里放 Compose 内容（输入框、单选、进行中状态）的地方用。
 */
package dev.zpcl.nextlab

import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import dev.zpcl.nextlab.pcltheme.PclAniEase
import dev.zpcl.nextlab.pcltheme.PclDimens
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclHairline
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.launch

private val MSG_PANEL = Color(0xFFFBFBFB)
private val MSG_BODY = Color(0xFF5C5C5C)
private const val MSG_MASK = 0.35f

/** 弹窗内容可用的关闭动作：先播 PCL 的退出动画，再调用 [then] 与 onDismiss。 */
internal class PclMsgScope(private val closer: (() -> Unit) -> Unit) {
    fun close(then: () -> Unit = {}) = closer(then)
}

/**
 * 骨架同 MyMsg*：#FBFBFB 圆角 7 卡片（最大 460 宽、距屏幕 25），23 号主题色标题 + 2 高同色分隔线 + 13 间距，
 * 正文区可滚动，按钮行右对齐（右边距 8、按钮间距 12）。遮罩与进出场动画按 MyMsg*.xaml.vb 实现。
 */
@Composable
internal fun PclMsgDialog(
    title: String,
    onDismiss: () -> Unit,
    cancelable: Boolean = true,
    classicTextLayout: Boolean = false,
    maxWidth: androidx.compose.ui.unit.Dp = if (classicTextLayout) 400.dp else PclDimens.msgMaxWidth,
    buttons: @Composable RowScope.(PclMsgScope) -> Unit,
    content: @Composable ColumnScope.(PclMsgScope) -> Unit,
) {
    val p = pclPalette
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismiss)
    val enter = remember { Animatable(0f) }
    val exit = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    // 退出动画从「当时的姿态」开始（进场没播完就关时不跳变）
    var from by remember { mutableStateOf(Triple(0f, 0f, 1f)) }
    var fromMask by remember { mutableStateOf(1f) }

    fun pose(ms: Float): Triple<Float, Float, Float> {
        val t = ((ms - 60f) / 300f).toDouble().coerceIn(0.0, 1.0)
        val y = 40f * (1f - PclAniEase.outBack(t, PclAniEase.Power.Weak).toFloat())
        val r = -4f * (1f - PclAniEase.outFluent(t, PclAniEase.Power.Weak).toFloat())
        val a = ((ms - 60f) / 120f).coerceIn(0f, 1f)
        return Triple(y, r, a)
    }

    val msg = remember {
        PclMsgScope { then ->
            if (!closing) {
                closing = true
                from = pose(enter.value)
                fromMask = PclAniEase.outFluent(enter.value / 200.0).toFloat()
                scope.launch {
                    enter.stop()
                    exit.animateTo(150f, tween(150, easing = LinearEasing))
                    dismiss(); then()
                }
            }
        }
    }
    LaunchedEffect(Unit) { enter.animateTo(360f, tween(360, easing = LinearEasing)) }

    Dialog(onDismissRequest = { if (cancelable) msg.close() },
        properties = DialogProperties(dismissOnBackPress = cancelable, dismissOnClickOutside = false,
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) {
            window?.apply {
                // 遮罩自己画，才能跟 PCL 一样随动画淡入淡出
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setWindowAnimations(0)
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                hideSystemBars()
            }
            onDispose {}
        }
        CompositionLocalProvider(LocalDensity provides density) {
            val ms = enter.value
            val e = exit.value / 150f
            val enterMask = PclAniEase.outFluent(ms / 200.0).toFloat()
            val mask = if (closing) fromMask * (1f - e) else enterMask
            val (y, r, a) = if (!closing) pose(ms) else {
                val t = e.toDouble()
                Triple(from.first + (20f - from.first) * PclAniEase.outFluent(t).toFloat(),
                    from.second + (6f - from.second) * PclAniEase.inFluent(t, PclAniEase.Power.Weak).toFloat(),
                    from.third * (1f - ((exit.value - 20f) / 80f).coerceIn(0f, 1f)))
            }
            val noRipple = remember { MutableInteractionSource() }
            Box(Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = MSG_MASK * mask.coerceIn(0f, 1f)))
                .clickable(interactionSource = noRipple, indication = null) { if (cancelable) msg.close() }
                .padding(PclDimens.msgMargin),
                contentAlignment = Alignment.Center) {
                val shape = RoundedCornerShape(PclDimens.msgCorner)
                Column(Modifier
                    .widthIn(max = maxWidth).fillMaxWidth()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        translationY = y.dp.toPx(); rotationZ = r; alpha = a
                    }
                    .shadow(4.dp, shape, ambientColor = p.color1, spotColor = p.color1)
                    .background(MSG_PANEL, shape)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .padding(start = PclDimens.msgPaddingStart, top = PclDimens.msgPaddingTop,
                        end = PclDimens.msgPaddingEnd, bottom = PclDimens.msgPaddingBottom)) {
                    PclText(title, Modifier.padding(start = PclDimens.msgTitleStart, end = if (classicTextLayout) PclDimens.msgTitleEnd else PclDimens.msgTitleStart,
                        bottom = PclDimens.msgTitleBottom), color = p.color2, fontSize = PclDimens.msgTitleFontSize)
                    Box(Modifier.fillMaxWidth().height(PclDimens.msgLineHeight).background(p.color2))
                    Spacer(Modifier.height(PclDimens.msgLineGap))
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { content(msg) }
                    Row(Modifier.fillMaxWidth().padding(top = if (classicTextLayout) 9.dp else 10.dp,
                         end = PclDimens.msgButtonEnd),
                        horizontalArrangement = Arrangement.spacedBy(PclDimens.msgButtonGap, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically) { buttons(msg) }
                }
            }
        }
    }
}

/** MyMsgText 正文：15 号 #5C5C5C，左 8 右 16。[last] 为 false 时下方留 8（MyMsgInput 下面还有输入框）。 */
@Composable
internal fun PclMsgText(text: String, last: Boolean = false, color: Color = MSG_BODY, fontSize: Int = PclDimens.msgBodyFontSize) {
    PclText(text, Modifier.fillMaxWidth().padding(start = PclDimens.msgBodyStart, end = PclDimens.msgBodyEnd,
        bottom = if (last) PclDimens.msgBodyBottomTight - 10.dp else PclDimens.msgBodyBottomLoose), color = color, fontSize = fontSize)
}

/** 弹窗按钮：MyButton Padding 5 + TextPadding 7；第一个（肯定）按钮传 Highlight，危险操作传 Red。 */
@Composable
internal fun PclMsgButton(text: String, colorState: PclColorState = PclColorState.Normal, enabled: Boolean = true, onClick: () -> Unit) {
    PclButton(text, enabled = enabled, colorState = colorState, height = 34.dp,
        contentPadding = PaddingValues(horizontal = PclDimens.msgButtonPaddingH + PclDimens.msgButtonTextPadding), onClick = onClick)
}

/** MyMsgInput 的 MyTextBox：左右 7、下 12；1 像素边框平时 Bg0、获得焦点 Color3，圆角 3，半透明白底，13 号字。 */
@Composable
internal fun PclMsgInput(value: String, hint: String, enabled: Boolean = true, onChange: (String) -> Unit) {
    val p = pclPalette
    val focus = remember { MutableInteractionSource() }
    val focused by focus.collectIsFocusedAsState()
    val shape = RoundedCornerShape(3.dp)
    Box(Modifier.fillMaxWidth()
        .padding(start = PclDimens.msgInputStart, end = PclDimens.msgInputEnd, bottom = PclDimens.msgInputBottom)
        .heightIn(min = 28.dp).background(p.halfWhite, shape).border(pclHairline(), if (focused) p.color3 else p.bg0, shape)
        .padding(horizontal = 7.dp, vertical = 4.dp), contentAlignment = Alignment.CenterStart) {
        BasicTextField(value = value, onValueChange = onChange, enabled = enabled, singleLine = true, interactionSource = focus,
            textStyle = PclTextStyle.base(p).copy(fontSize = 13.sp, color = p.gray1), cursorBrush = SolidColor(p.color3),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
            decorationBox = { inner -> Box { if (value.isEmpty()) PclText(hint, color = p.gray4, fontSize = 13); inner() } })
    }
}
