// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal class HotbarPreviewState {
    var settings by mutableStateOf<HotbarSettings?>(null)
    var dragging by mutableStateOf(false)
    var revision by mutableIntStateOf(0)
    fun show(s: HotbarSettings) { settings = s; revision++ }
    fun clear() { settings = null; dragging = false }
}

internal val LocalHotbarPreview = staticCompositionLocalOf<HotbarPreviewState?> { null }

@Composable
internal fun HotbarPreviewHost(page: Int, bounds: ((HotbarSettings, Int, Int) -> Rect)?,
                               content: @Composable () -> Unit) {
    val preview = remember(page) { HotbarPreviewState() }
    val s = preview.settings
    LaunchedEffect(preview,preview.revision,preview.dragging) {
        if (s != null && !preview.dragging) {
            delay(1800)
            preview.clear()
        }
    }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalHotbarPreview provides preview) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = if (preview.settings == null) 1f else if (preview.dragging) .33f else .08f
            }) { content() }
        }
        if (s != null) BoxWithConstraints(Modifier.matchParentSize()) {
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            val rect = bounds?.invoke(s,w,h) ?: s.bounds(w,h,intArrayOf(w,h),0)
            HotbarRange(rect,w,h,Modifier.matchParentSize())
            // The faded menu must not receive taps meant to dismiss the preview.
            if (!preview.dragging) Box(Modifier.matchParentSize().clickable(
                interactionSource = null, indication = null, onClickLabel = "结束预览"
            ) { preview.clear() })
            val label = if (rect.isEmpty) "触控范围为空，请增大宽度或高度" else
                "快捷栏  " + rect.width() + " × " + rect.height() + " px"
            PclText(label, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top=10.dp)
                .background(Color(0xE617293C),RoundedCornerShape(6.dp)).padding(horizontal=14.dp,vertical=7.dp),
                color=Color.White,fontSize=13)
        }
    }
}

@Composable
internal fun HotbarMiniature(s: HotbarSettings) {
    val root = LocalView.current.rootView
    val w = root.width.takeIf { it > 0 } ?: root.resources.displayMetrics.widthPixels.coerceAtLeast(1)
    val h = root.height.takeIf { it > 0 } ?: root.resources.displayMetrics.heightPixels.coerceAtLeast(1)
    val rect = s.bounds(w,h,intArrayOf(w,h),0)
    Column(Modifier.fillMaxWidth().padding(vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        HotbarRange(rect,w,h,Modifier.widthIn(max=300.dp).fillMaxWidth().aspectRatio(w.toFloat()/h)
            .background(Color(0xFF243B54)))
        val label = when {
            rect.isEmpty -> "触控范围为空，请增大宽度或高度"
            s.custom -> "触控范围  " + rect.width() + " × " + rect.height() + " px"
            else -> "自动定位示意 · 实际大小以游戏内预览为准"
        }
        PclText(label,Modifier.padding(top=5.dp),fontSize=12)
    }
}

@Composable
private fun HotbarRange(rect: Rect, w: Int, h: Int, modifier: Modifier) {
    Canvas(modifier.semantics { contentDescription = "快捷栏触控范围" }) {
        if (rect.isEmpty || w <= 0 || h <= 0) return@Canvas
        val left = rect.left * size.width / w
        val top = rect.top * size.height / h
        val width = rect.width() * size.width / w
        val height = rect.height() * size.height / h
        val line = minOf(1.5.dp.toPx(),width/2,height/2)
        val origin = Offset(left+line/2,top+line/2)
        val box = Size(width-line,height-line)
        drawRect(Color(0x5000ABFF),Offset(left,top),Size(width,height))
        drawRect(Color(0xB0002844),origin,box,style=Stroke(line*2))
        drawRect(Color(0xFF57E8FF),origin,box,style=Stroke(line))
    }
}
