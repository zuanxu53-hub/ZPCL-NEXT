// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.zpcl.nextlab.pcltheme.PclTheme
import dev.zpcl.nextlab.pcltheme.pclPalette
import dev.zpcl.nextlab.terracotta.Terracotta
import dev.zpcl.nextlab.terracotta.TerracottaNodes
import dev.zpcl.nextlab.terracotta.TerracottaState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** Lives beside TerracottaVPNService. Neither game process needs a second native client. */
class GameLinkActivity : ComponentActivity() {
    companion object {
        internal fun open(game: Activity, player: String?, action: RoomAction) {
            game.startActivity(Intent(game, GameLinkActivity::class.java)
                .putExtra("player", player?.take(32)).putExtra("action", action.name))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = RoomAction.entries.firstOrNull { it.name == intent.getStringExtra("action") }
            ?: return finish()
        PclPersonalize.load(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        val name = intent.getStringExtra("player").orEmpty().ifBlank { "玩家" }
        setContent {
            PclTheme(palette = PclPersonalize.palette) {
                GameLinkPrompt(action, name, ::finish)
            }
        }
    }
}

internal enum class RoomAction(val title: String, val description: String) {
    HOST("创建房间", "邀请朋友加入你的单人游戏。"),
    JOIN("加入房间", "输入你收到的邀请码，加入朋友的房间。")
}

@Composable
internal fun GameLinkPrompt(action: RoomAction, name: String, close: () -> Unit) {
    val context = LocalContext.current
    if (PclLinkSwitch.read(context)) {
        GameRoomDialog(action, name, close)
    } else {
        PclMsgDialog(title = "启用陶瓦联机", onDismiss = close, buttons = { msg ->
            PclMsgButton("启用", PclColorState.Highlight) { PclLinkSwitch.set(context, true) }
            PclMsgButton("取消") { msg.close() }
        }) {
            PclMsgText("陶瓦使用 VPN 建立联机网络。启用后会同步打开「设置 → 联机」中的开关，首次连接需要系统授权。")
        }
    }
}

@Composable
internal fun GameRoomChoices(select: (RoomAction) -> Unit) {
    val colors = androidx.compose.material3.MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RoomAction.entries.forEach { action ->
            androidx.compose.material3.Surface(onClick = { select(action) },
                shape = androidx.compose.material3.MaterialTheme.shapes.large, color = colors.surfaceContainerLowest) {
                Row(Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 15.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val blue = colors.primary
                    Canvas(Modifier.size(24.dp)) {
                        val unit = size.width / 30f
                        val stroke = Stroke(1.8f * unit)
                        fun frame(x: Int, y: Int, width: Int, height: Int) =
                            drawRoundRect(blue, Offset(x * unit, y * unit), Size(width * unit, height * unit),
                                CornerRadius(1.8f * unit), style = stroke)
                        if (action == RoomAction.HOST) {
                            frame(2, 10, 18, 18)
                            frame(10, 2, 18, 18)
                        } else {
                            frame(7, 3, 20, 24)
                            drawRect(colors.surfaceContainerLowest, Offset(5 * unit, 9 * unit), Size(4 * unit, 12 * unit))
                            val tip = Offset(19 * unit, 15 * unit)
                            for (point in listOf(Offset(1f, 15f), Offset(12f, 8f), Offset(12f, 22f)))
                                drawLine(blue, point * unit, tip, stroke.width)
                        }
                    }
                    Column(Modifier.padding(start = 12.dp)) {
                        androidx.compose.material3.Text(action.title, color = blue, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                        androidx.compose.material3.Text(action.description, Modifier.padding(top = 5.dp), colors.onSurfaceVariant, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun GameRoomDialog(action: RoomAction, name: String, dismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val host = action == RoomAction.HOST
    var code by rememberSaveable { mutableStateOf("") }
    var player by rememberSaveable { mutableStateOf(name) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun start() {
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (!Terracotta.initialized) {
                        Terracotta.initialize(ctx)
                        if (Terracotta.state.value == null) Terracotta.setWaiting(true)
                    }
                }
                val current = withTimeoutOrNull(5000) { Terracotta.state.first { it != null } }
                checkNotNull(current) { "联机初始化超时，请重试。" }
                check(current is TerracottaState.Waiting) { "已有联机任务，请返回侧栏查看。" }
                val nodes = TerracottaNodes.fetch(ctx)
                val username = player.trim().ifBlank { name }
                withContext(Dispatchers.IO) {
                    if (host) Terracotta.setScanning(null, username, nodes)
                    else check(Terracotta.setGuesting(code.trim(), username, nodes)) { "邀请码无效，请检查后重试。" }
                }
                dismiss()
            } catch (e: CancellationException) { throw e }
            catch (e: Throwable) { error = e.message ?: "联机失败，请重试。" }
            finally { busy = false }
        }
    }
    // Get consent before host scanning so players can return to the world to open it to LAN.
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) start()
        else { busy = false; error = "未获得 VPN 授权，无法建立联机网络。" }
    }
    PclMsgDialog(title = action.title, onDismiss = dismiss, cancelable = !busy, buttons = { msg ->
        PclMsgButton(if (busy) "准备中…" else if (host) "开始扫描" else "加入", PclColorState.Highlight,
            enabled = !busy && (host || code.isNotBlank())) {
            error = null
            try {
                val request = VpnService.prepare(ctx)
                if (request == null) start() else { busy = true; consent.launch(request) }
            } catch (e: Exception) { busy = false; error = "无法申请 VPN 权限，请检查系统设置。" }
        }
        if (!host) PclMsgButton("粘贴", enabled = !busy) {
            val text = ctx.getSystemService(ClipboardManager::class.java)?.primaryClip
                ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
            if (text.isBlank()) error = "剪贴板中没有邀请码。" else code = text.take(256)
        }
        PclMsgButton("取消", enabled = !busy) { msg.close() }
    }) {
        PclMsgText(if (host) "请先将单人世界开放到局域网。扫描到世界后，将生成可分享的邀请码。"
            else "输入好友发来的邀请码，连接后在「多人游戏」中查找房间。")
        PclMsgInput(player, "玩家名", enabled = !busy) { player = it.take(32) }
        if (!host) PclMsgInput(code, "邀请码", enabled = !busy) { code = it.take(256) }
        error?.let { PclMsgText(it) }
    }
}
