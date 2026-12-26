/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 左下角提示条栈。样式与动画参照 ZPCL Launcher（GPL-3.0）自写的 PclHintToast，
 * 后者又照 PCL2 `ModMain.vb` 的 Hint 实现；此处为独立重写，不依赖 ZPCL/ZL 任何类。
 */
package dev.zpcl.nextlab

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.Text
import dev.zpcl.nextlab.pcltheme.PclEase
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class PclToastTheme { Blue, Green, Red }

internal class PclToastItem(val id: Long, val text: String, val theme: PclToastTheme)

/** 进程级提示条队列；同一文字重复弹出时不叠加，只让已有那条重新计时。 */
internal object PclToastHost {
    private var nextId = 1L
    val items = mutableStateListOf<PclToastItem>()

    fun push(text: String, theme: PclToastTheme = PclToastTheme.Blue) {
        items.removeAll { it.text == text }
        items.add(PclToastItem(nextId++, text, theme))
        while (items.size > 5) items.removeAt(0)
    }

    fun remove(id: Long) { items.removeAll { it.id == id } }
}

/** 时长与 PCL 一致：800 + 文字长度(5..23) × 180 毫秒。 */
internal fun pclToastDurationMs(text: String): Long = 800L + text.length.coerceIn(5, 23) * 180L

/**
 * 提示层自己铺满父级并固定在左下角：调用方不必再算 align / padding，
 * 也不会因为外层 Box 尺寸变化把提示挤到内容区中间。
 */
@Composable
internal fun PclToastStack(modifier: Modifier = Modifier) {
    val items = PclToastHost.items
    if (items.isEmpty()) return
    BoxWithConstraints(modifier.fillMaxSize()) {
        val maxWidth = constraints.maxWidth.toFloat()
        val density = LocalDensity.current.density
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
            Column(Modifier.padding(bottom = 20.dp)) {
                for (item in items.toList()) key(item.id) {
                    PclToastBar(item, maxWidth, density) { PclToastHost.remove(item.id) }
                }
            }
        }
    }
}

@Composable
private fun PclToastBar(item: PclToastItem, parentWidthPx: Float, density: Float, onTimeout: () -> Unit) {
    // PCL 的 MyColor(a,r,g,b) 透明度在前；这里用具名参数避免搬错。
    val (top, bottom) = when (item.theme) {
        PclToastTheme.Green -> Color(red = 33, green = 177, blue = 33, alpha = 215) to Color(red = 29, green = 160, blue = 29, alpha = 215)
        PclToastTheme.Red -> Color(red = 255, green = 53, blue = 11, alpha = 215) to Color(red = 255, green = 43, blue = 0, alpha = 215)
        PclToastTheme.Blue -> Color(red = 37, green = 155, blue = 252, alpha = 215) to Color(red = 10, green = 142, blue = 252, alpha = 215)
    }
    val maxEnterOffsetDp = (parentWidthPx / density - 8f).coerceAtLeast(0f)
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    // 起始位置按容器宽度放到屏幕左侧，结束后贴齐左边缘，避免用固定偏移把提示推到容器外。
    val enterX by animateFloatAsState(
        if (entered) 0f else -maxEnterOffsetDp,
        tween(200, easing = PclEase.outFluent),
        label = "toastX",
    )
    val alpha by animateFloatAsState(if (entered) 1f else 0f, tween(100), label = "toastAlpha")
    val exitSlide = remember { Animatable(0f) }
    val exitFade = remember { Animatable(1f) }
    val collapse = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(pclToastDurationMs(item.text))
        coroutineScope {
            launch { exitSlide.animateTo(1f, tween(200, easing = PclEase.inFluentWeak)) }
            launch { exitFade.animateTo(0f, tween(150)) }
        }
        collapse.animateTo(1f, tween(100, easing = PclEase.outFluent))
        onTimeout()
    }
    Box(
        Modifier
            .offset(x = enterX.dp - (parentWidthPx / density * exitSlide.value).dp)
            .height(26.dp * (1f - collapse.value))
            .widthIn(max = (parentWidthPx / density).coerceAtLeast(0f).dp)
            .graphicsLayer(alpha = alpha * exitFade.value)
            .clip(RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp))
            .background(Brush.verticalGradient(listOf(top, bottom)))
            .semantics { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(item.text, Modifier.padding(start = 33.dp, end = 8.dp),
            style = PclTextStyle.base(pclPalette).copy(color = Color.White, fontSize = 13.sp),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
