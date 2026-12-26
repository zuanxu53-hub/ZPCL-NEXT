package dev.zpcl.nextlab

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import dev.zpcl.nextlab.pcltheme.pclPalette

/** 游戏窗口启动层的状态；由 GameActivity 在主线程改写。 */
internal class GameSplashState {
    var status by mutableStateOf("正在准备游戏窗口…")
    var detail by mutableStateOf("")
    var failed by mutableStateOf(false)
    var logs by mutableStateOf("")
    var onReveal by mutableStateOf<(() -> Unit)?>(null)
    /** 首帧出现并淡出后置 true：不再组合任何内容，镐子动画随之停止。 */
    var hidden by mutableStateOf(false)
}

/** PCL2 风格的加载卡片：浅蓝底 + 白色圆角卡片，里面是 MyLoading 镐子动画和进度文字。 */
@Composable
internal fun GameSplash(state: GameSplashState, onExit: () -> Unit, rust: Boolean = false) {
    if (state.hidden) return
    val p = pclPalette
    Box(
        Modifier.fillMaxSize().background(p.color6)
            // 启动期间吃掉触摸，不传给下面的游戏画面
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        // 出错时提示交给 PCL 弹窗（PclMsgBox），这里只留底色
        if (state.failed && !rust) return@Box
        Column(
            Modifier.padding(24.dp).widthIn(min = 200.dp, max = 420.dp)
                .shadow(4.dp, RoundedCornerShape(6.dp), ambientColor = p.color3, spotColor = p.color3)
                .clip(RoundedCornerShape(6.dp)).background(Color.White)
                .padding(horizontal = 28.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!state.failed) {
                PclLoadingPickaxe()
                Spacer(Modifier.height(12.dp))
            }
            Text(
                text = state.status,
                fontSize = 16.sp,
                color = if (state.failed) p.redDark else p.gray1,
                textAlign = TextAlign.Center,
            )
            if (state.detail.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = state.detail,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = p.gray3,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!state.failed) state.onReveal?.let { reveal ->
                Spacer(Modifier.height(16.dp))
                PclButton(text = "查看游戏画面", onClick = reveal)
            }
            if (state.failed) {
                Spacer(Modifier.height(16.dp))
                PclButton(text = "返回启动器", colorState = PclColorState.Highlight, onClick = onExit)
            }
        }
    }
}
