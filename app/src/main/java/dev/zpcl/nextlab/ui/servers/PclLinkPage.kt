/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 联机页（PageLinkMain）：陶瓦联机（Terracotta，基于 EasyTier）。
 * 界面与流程移植自 ZPCL Launcher 的 PclLinkRight / PclLinkContent。
 */
package dev.zpcl.nextlab

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.net.VpnService
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.zpcl.nextlab.pcltheme.pclPalette
import dev.zpcl.nextlab.terracotta.ProfileKind
import dev.zpcl.nextlab.terracotta.Terracotta
import dev.zpcl.nextlab.terracotta.TerracottaNodes
import dev.zpcl.nextlab.terracotta.TerracottaProfile
import dev.zpcl.nextlab.terracotta.TerracottaSettings
import dev.zpcl.nextlab.terracotta.TerracottaState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG_LINK = "PclLink"
private const val JOIN_TIMEOUT_MILLIS = 120_000L

private enum class LinkInit { Initializing, Ready, Failed }

/** 进程内记一份开关，让「设置 → 联机」与联机页同步重组。 */
internal object PclLinkSwitch {
    var enabled by mutableStateOf<Boolean?>(null)
    fun read(ctx: android.content.Context): Boolean =
        enabled ?: TerracottaSettings.enabled(ctx).also { enabled = it }
    fun set(ctx: android.content.Context, value: Boolean) {
        TerracottaSettings.setEnabled(ctx, value); enabled = value
    }
}

@Composable
internal fun PclLinkContent(state: DeskState, actions: DeskActions, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val enabled = PclLinkSwitch.read(context)
    var asking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (!PclLinkSwitch.read(context)) asking = true }

    PclPageScroll(modifier) {
        if (enabled) {
            TerracottaPanel(state.displayName)
        } else {
            PclHint("陶瓦联机还没启用。启用之后才连得上大厅；也可以在「设置 → 联机」里打开。",
                Modifier.fillMaxWidth(), PclHintTheme.Yellow)
            PclCard(title = "联机状态（陶瓦 Terracotta）", modifier = Modifier.fillMaxWidth()) {
                Column {
                    PclText("当前状态：未启用", fontSize = 15)
                    Spacer(Modifier.height(8.dp))
                    PclText("陶瓦会在本机建一条虚拟网卡，和好友打洞组网；首次使用时需要授权 VPN。",
                        color = pclPalette.gray2, fontSize = 12)
                    Spacer(Modifier.height(12.dp))
                    PclButton("启用陶瓦联机", colorState = PclColorState.Highlight, onClick = { asking = true })
                }
            }
        }
    }

    if (asking) {
        PclMsgDialog(title = "启用陶瓦联机", onDismiss = { asking = false }, buttons = { msg ->
            PclMsgButton("启用", PclColorState.Highlight) {
                msg.close {
                    PclLinkSwitch.set(context, true)
                    PclToastHost.push("已启用陶瓦联机", PclToastTheme.Green)
                }
            }
            PclMsgButton("取消") { msg.close() }
        }) {
            PclMsgText("联机大厅要用陶瓦（Terracotta）打洞组网，现在还没有启用。\n" +
                "启用后会同时打开「设置 → 联机」里的开关，首次使用还会申请 VPN 权限。", last = true)
        }
    }
}

/** 陶瓦已启用时的正文：进来就初始化原生库，所以只在开关打开后组合。 */
@Composable
private fun TerracottaPanel(displayName: String) {
    val p = pclPalette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    val state by Terracotta.state.collectAsState()

    var player by remember(displayName) { mutableStateOf(displayName) }
    var busy by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf(false) }
    var joinDialog by remember { mutableStateOf(false) }
    var joinCode by remember { mutableStateOf("") }
    var initPhase by remember { mutableStateOf(if (Terracotta.initialized) LinkInit.Ready else LinkInit.Initializing) }
    var initError by remember { mutableStateOf<String?>(null) }
    var initRetry by remember { mutableIntStateOf(0) }

    fun copy(label: String, text: String) {
        runCatching { clipboard?.setPrimaryClip(ClipData.newPlainText(label, text)) }
            .onSuccess { PclToastHost.push(label + "已复制", PclToastTheme.Green) }
    }

    val vpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            runCatching { Terracotta.startVpnService(context) }.onFailure {
                Log.w(TAG_LINK, "Cannot start the VPN service", it)
                Terracotta.rejectPendingVpn()
            }
        } else {
            Terracotta.rejectPendingVpn()
            PclToastHost.push("没有 VPN 权限，陶瓦联机无法建立连接", PclToastTheme.Red)
        }
    }

    // 先订阅 VPN 请求，再初始化：原生层随时可能要隧道
    // Only the visible panel may handle consent. The launcher can remain composed behind a game.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            Terracotta.vpnRequests.collect {
                runCatching {
                    val intent = VpnService.prepare(context)
                    if (intent != null) vpnLauncher.launch(intent) else Terracotta.startVpnService(context)
                }.onFailure {
                    Log.w(TAG_LINK, "Cannot request the VPN service", it)
                    Terracotta.rejectPendingVpn()
                }
            }
        }
    }
    LaunchedEffect(initRetry) {
        val was = Terracotta.initialized
        if (!was) { initPhase = LinkInit.Initializing; initError = null }
        val failure = try {
            withContext(Dispatchers.IO) { Terracotta.initialize(context) }; null
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { t }
        if (failure == null) {
            if (!was) runCatching { Terracotta.setWaiting(true) }
            initPhase = LinkInit.Ready
            launch(Dispatchers.IO) { runCatching { TerracottaNodes.fetch(context) } }
        } else {
            Log.w(TAG_LINK, "Terracotta initialize failed", failure)
            initPhase = LinkInit.Failed
            initError = failure.message ?: failure.javaClass.simpleName
        }
    }

    val statusText = when (initPhase) {
        LinkInit.Initializing -> "正在初始化…"
        LinkInit.Failed -> "初始化失败"
        LinkInit.Ready -> state?.takeIf { it !is TerracottaState.Waiting }?.label ?: "空闲"
    }
    val current = state
    fun joinRoom(raw: String) {
        val code = raw.trim()
        if (code.isEmpty()) { PclToastHost.push("请先填写大厅编号", PclToastTheme.Red); return }
        if (busy) return
        busy = true; joining = true
        scope.launch {
            try {
                val baseIndex = Terracotta.state.value?.index ?: -1
                runCatching { Terracotta.setWaiting(true) }
                withTimeoutOrNull(2_000) { Terracotta.state.first { it is TerracottaState.Waiting && it.index > baseIndex } }
                val nodes = runCatching { TerracottaNodes.fetch(context) }.getOrDefault(emptyList())
                val name = player.trim().ifBlank { "匿名玩家" }
                val accepted = withContext(Dispatchers.Default) { Terracotta.setGuesting(code, name, nodes) }
                if (!accepted) { PclToastHost.push("大厅编号无效，请检查后重试", PclToastTheme.Red); return@launch }
                val startIndex = Terracotta.state.value?.index ?: -1
                val result = withTimeoutOrNull(JOIN_TIMEOUT_MILLIS) {
                    Terracotta.state.first { s ->
                        s != null && s.index > startIndex && (s is TerracottaState.GuestOK || s is TerracottaState.Exception)
                    }
                }
                when (result) {
                    is TerracottaState.GuestOK -> {
                        joinCode = ""; joinDialog = false
                        PclToastHost.push("已加入大厅，进入游戏后在「多人游戏」里就能看到这个房间", PclToastTheme.Green)
                    }
                    is TerracottaState.Exception ->
                        PclToastHost.push("加入大厅失败：${result.reason ?: "连接被拒绝"}", PclToastTheme.Red)
                    else -> PclToastHost.push("连接超时：房主可能还没开好大厅，或者网络不通", PclToastTheme.Red)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                PclToastHost.push("加入大厅失败：${t.message ?: t.javaClass.simpleName}", PclToastTheme.Red)
            } finally {
                joining = false; busy = false
            }
        }
    }

    PclHint("联机由内置的陶瓦（Terracotta，基于 EasyTier）打洞组网，首次使用会申请 VPN 权限。",
        Modifier.fillMaxWidth(), PclHintTheme.Blue)

    PclCard(title = "联机状态（陶瓦 Terracotta）", modifier = Modifier.fillMaxWidth()) {
        Column {
            PclText("当前状态：$statusText", fontSize = 15)
            if (initPhase == LinkInit.Failed) {
                Spacer(Modifier.height(8.dp))
                PclText("陶瓦初始化失败：${initError ?: "未知错误"}", color = p.gray2, fontSize = 12)
                Spacer(Modifier.height(8.dp))
                PclButton("重试初始化", colorState = PclColorState.Highlight, onClick = { initRetry++ })
            }
            if (current == null || current is TerracottaState.Waiting) {
                Spacer(Modifier.height(8.dp))
                PclText("当前没有加入大厅。填好玩家名后，用好友给的大厅编号点「加入房间」。", color = p.gray2, fontSize = 12)
            } else {
                TerracottaRoomDetails(current, inGame = false, copy = ::copy) {
                    scope.launch {
                        try { withContext(Dispatchers.IO) { Terracotta.setWaiting(true) } }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { PclToastHost.push("退出失败：${e.message}", PclToastTheme.Red) }
                    }
                }
            }
        }
    }

    PclCard(title = "房间列表", modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PclText("玩家名", Modifier.width(70.dp))
                PclInlineField(player, "玩家名", Modifier.weight(1f)) { player = it.take(32) }
            }
            Spacer(Modifier.height(6.dp))
            PclText("这是你在大厅里显示的名字，默认取当前账户名。", color = p.gray2, fontSize = 12)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                PclButton("加入房间", enabled = !busy && initPhase == LinkInit.Ready,
                    colorState = PclColorState.Highlight, onClick = { joinCode = ""; joinDialog = true })
            }
            Spacer(Modifier.height(10.dp))
            PclText("联机节点由内置的 EasyTier 提供，可在「设置 → 联机」里配置自定义节点。", color = p.gray2, fontSize = 12)
        }
    }

    if (joinDialog) {
        // MyMsgInput：说明 + 输入框；按钮肯定在前（PCL 的 Button1 高亮），取消在后。
        PclMsgDialog(title = "加入大厅", onDismiss = { joinDialog = false }, cancelable = !joining, buttons = { msg ->
            PclMsgButton(if (joining) "连接中…" else "加入", PclColorState.Highlight, enabled = !joining) { joinRoom(joinCode) }
            PclMsgButton("粘贴", enabled = !joining) {
                val text = runCatching { clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }
                    .getOrNull().orEmpty().trim()
                if (text.isEmpty()) PclToastHost.push("剪贴板里没有内容", PclToastTheme.Blue) else joinCode = text
            }
            PclMsgButton("取消", enabled = !joining) { msg.close() }
        }) {
            PclMsgText(if (joining) "正在连接大厅，请稍候…\n需要扫描房主并建立隧道，通常十几秒到一分钟，连上后会自动提示。"
                else "把好友发来的大厅编号填在下面，点「加入」。\n连上之后再启动游戏，在「多人游戏」里就能看到这个大厅。")
            PclMsgInput(joinCode, "大厅编号", enabled = !joining) { joinCode = it }
        }
    }
}

@Composable
private fun RoomMemberRow(profile: TerracottaProfile) {
    val p = pclPalette
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        PclText(profile.name?.takeIf { it.isNotBlank() } ?: "匿名玩家", color = p.color1, fontSize = 14)
        Spacer(Modifier.width(10.dp))
        PclText(profile.type?.label ?: "", color = if (profile.type == ProfileKind.LOCAL) p.color3 else p.gray2, fontSize = 12)
    }
}

/** 设置 → 联机：陶瓦总开关 + 自定义 EasyTier 节点。 */
@Composable
internal fun SetupLinkContent() {
    val p = pclPalette
    val context = LocalContext.current
    val enabled = PclLinkSwitch.read(context)
    var customOn by remember { mutableStateOf(TerracottaSettings.customEnabled(context)) }
    var node by remember { mutableStateOf(TerracottaSettings.customNode(context)) }
    PclCard(title = "连接选项", modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PclCheckBox("启用陶瓦联机（Terracotta）", enabled) { PclLinkSwitch.set(context, it) }
            PclText("基于 EasyTier 打洞组网，首次加入大厅时会申请 VPN 权限。关闭后联机页不会加载陶瓦。",
                color = p.gray2, fontSize = 12)
            if (Terracotta.initialized) PclText(Terracotta.version(), color = p.gray2, fontSize = 12)
        }
    }
    PclCard(title = "高级设置", modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PclCheckBox("使用自定义 EasyTier 节点", customOn) {
                customOn = it; TerracottaSettings.setCustom(context, it, node)
            }
            PclInlineField(node, "例如：tcp://example.org:11010", Modifier.fillMaxWidth()) {
                node = it.take(300); TerracottaSettings.setCustom(context, customOn, node)
            }
            val invalid = customOn && node.isNotBlank() && TerracottaNodes.sanitize(node) == null
            PclText(if (invalid) "地址无效：需要 tcp / udp / ws / wss / http / https / wg 开头的完整地址，加入时将改用默认节点。"
                else "留空或关闭时使用陶瓦公共节点列表。修改后下次加入大厅生效。",
                color = if (invalid) androidx.compose.ui.graphics.Color(0xFFD82929) else p.gray2, fontSize = 12)
        }
    }
}

@Composable
internal fun TerracottaRoomDetails(
    current: TerracottaState, inGame: Boolean, copy: (String, String) -> Unit, leave: () -> Unit
) {
    val p = pclPalette
    val profiles = when (current) {
        is TerracottaState.HostOK -> current.profiles.orEmpty()
        is TerracottaState.GuestOK -> current.profiles.orEmpty()
        else -> emptyList()
    }
    val lobbyCode = (current as? TerracottaState.HostOK)?.code?.takeIf { it.isNotBlank() }
    val guestUrl = (current as? TerracottaState.GuestOK)?.url?.takeIf { it.isNotBlank() }
    val difficulty = (current as? TerracottaState.GuestStarting)?.difficulty?.text
    val failReason = (current as? TerracottaState.Exception)?.reason

    if (inGame && current is TerracottaState.HostScanning) {
        Spacer(Modifier.height(8.dp))
        PclText("请回到单人世界并开放到局域网。扫描会继续，稍后再打开陶瓦联机即可查看邀请码。", color = p.gray2)
    }
    if (inGame && current is TerracottaState.GuestOK) {
        Spacer(Modifier.height(8.dp))
        PclText("返回游戏，在「多人游戏」中查找房间，或复制下方地址直接连接。", color = p.gray2)
    }
    difficulty?.let { Spacer(Modifier.height(6.dp)); PclText(it, color = p.gray2, fontSize = 12) }
    failReason?.let { Spacer(Modifier.height(6.dp)); PclText(it, color = p.gray2, fontSize = 12) }
    lobbyCode?.let { code ->
        Spacer(Modifier.height(10.dp))
        PclText(if (inGame) "邀请码：$code" else "大厅编号：$code", fontSize = 16)
        Spacer(Modifier.height(8.dp))
        PclButton(if (inGame) "复制邀请码" else "复制编号", colorState = PclColorState.Highlight, onClick = {
            copy("大厅编号", code)
        })
    }
    guestUrl?.let { url ->
        Spacer(Modifier.height(10.dp))
        PclText("服务器地址：$url", fontSize = 16)
        Spacer(Modifier.height(8.dp))
        PclButton("复制地址", colorState = PclColorState.Highlight, onClick = {
            copy("服务器地址", url)
        })
    }
    if (profiles.isNotEmpty()) {
        Spacer(Modifier.height(14.dp))
        PclText("房间成员", fontSize = 15)
        Spacer(Modifier.height(6.dp))
        profiles.forEach { RoomMemberRow(it) }
    }
    Spacer(Modifier.height(12.dp))
    PclButton(if (!inGame) "退出大厅" else when (current) {
        is TerracottaState.Exception -> "返回联机菜单"
        is TerracottaState.HostOK -> "关闭房间"
        is TerracottaState.GuestOK -> "退出房间"
        else -> "取消连接"
    }, colorState = PclColorState.Red, onClick = leave)
}
