package dev.zpcl.nextlab

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Base64

private fun serverIcon(data: String?) = runCatching {
    if (data == null) return@runCatching null
    val bytes = Base64.getDecoder().decode(data)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth != 64 || bounds.outHeight != 64 || bounds.outMimeType != "image/png") null
    else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}.getOrNull()

@Composable
internal fun PclServerCard(profile: UiProfile, state: DeskState, actions: DeskActions, home: Boolean) {
    val context = LocalContext.current
    val file = remember(profile.id, profile.version, state.versionToken, state.gameDir) {
        File(versionGameDir(context, state, profile), "servers.dat")
    }
    key(file) {
        val scope = rememberCoroutineScope()
        val prefs = remember { context.getSharedPreferences("server_previews", 0) }
        var servers by remember { mutableStateOf<List<DatServer>?>(null) }
        var editing by remember { mutableStateOf<DatServer?>(null) }
        var show by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        var address by remember { mutableStateOf("") }
        val loading = remember { mutableStateMapOf<String, Boolean>() }
        val failed = remember { mutableStateMapOf<String, Boolean>() }
        LaunchedEffect(state.versionToken) {
            servers = withContext(Dispatchers.IO) { ServersDat.read(file) }
        }
        fun refresh(ip: String) {
            val id = ServerStatus.key(ip)
            if (loading[id] == true) return
            loading[id] = true
            failed.remove(id)
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) { ServerStatus.query(ip) }
                    prefs.edit().putString("text/$id", result.motd).putString("icon/$id", result.icon).apply()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed[id] = true
                } finally {
                    loading[id] = false
                }
            }
        }
        PclCard(title = if (home) "快速进入服务器" else "服务器", modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(20.dp, 40.dp, 20.dp, 15.dp),
            titleAccessory = {
                PclTextAction("添加服务器", Modifier.padding(end = 8.dp, top = 2.dp)) {
                    editing = null; name = ""; address = ""; error = ""; show = true
                }
            }) {
            val list = servers
            when {
                list == null -> PclText("正在读取…", color = pclPalette.gray2)
                list.isEmpty() -> PclHint("点击右上角「添加服务器」，即可在启动器和游戏中使用。", theme = PclHintTheme.Blue)
                else -> list.forEach { server ->
                    val id = ServerStatus.key(server.ip)
                    val fetching = loading[id] == true
                    val unavailable = failed[id] == true
                    val motd = prefs.getString("text/$id", null)
                    val icon = prefs.getString("icon/$id", null)
                    val bitmap = remember(icon) { serverIcon(icon) }
                    val enter = { actions.launchToServer(server.ip, profile.id) }
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = enter).padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize())
                            else PclFittedIcon(PclIcons.server, pclPalette.color3, 32f)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            PclText(server.name.ifBlank { server.ip }, fontSize = 14)
                            if (server.name.isNotBlank() && server.name != server.ip)
                                PclText(server.ip, color = pclPalette.gray2, fontSize = 11)
                            if (!motd.isNullOrBlank()) PclText(motd, color = pclPalette.gray2, fontSize = 12)
                            val hint = when {
                                fetching -> "正在获取服务器信息…"
                                unavailable -> "暂时无法获取信息，可稍后刷新"
                                motd == null -> "点击刷新获取封面和简介"
                                motd.isBlank() -> "服务器未提供简介"
                                else -> null
                            }
                            if (hint != null) PclText(hint, color = pclPalette.gray2, fontSize = 12)
                        }
                        PclTextAction("编辑") {
                            editing = server
                            name = server.name.takeUnless { it == server.ip }.orEmpty()
                            address = server.ip
                            error = ""
                            show = true
                        }
                        PclTextAction("刷新") { refresh(server.ip) }
                        PclTextAction("进入", onClick = enter)
                    }
                }
            }
        }
        val previous = editing
        if (show) PclMsgDialog(if (previous == null) "添加服务器" else "编辑服务器", onDismiss = { show = false }, cancelable = !busy,
            buttons = { msg ->
                PclMsgButton(if (previous == null) "添加" else "保存", PclColorState.Highlight, enabled = !busy && address.isNotBlank()) {
                    val ip = address.trim()
                    if (!ServerStatus.valid(ip)) {
                        error = "请填写域名或 IPv4 地址，端口范围为 1–65535。"
                    } else {
                        val server = DatServer(name.trim(), ip)
                        busy = true
                        scope.launch {
                            try {
                                servers = withContext(Dispatchers.IO) {
                                    if (previous == null) ServersDat.add(file, server)
                                    else ServersDat.edit(file, previous, server)
                                    ServersDat.read(file)
                                }
                                if (previous == null || ServerStatus.key(previous.ip) != ServerStatus.key(ip)) refresh(ip)
                                msg.close()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = e.message?.takeIf { it.isNotBlank() } ?: "无法更新服务器列表，原文件已保留。"
                            } finally { busy = false }
                        }
                    }
                }
                PclMsgButton("取消", enabled = !busy) { msg.close() }
            }) {
            PclMsgText("服务器名称")
            PclMsgInput(name, "可选，留空使用服务器地址", !busy) { name = it.take(260); error = "" }
            PclMsgText("服务器地址")
            PclMsgInput(address, "例如 mc.example.com:25565", !busy) { address = it; error = "" }
            PclMsgText(error.ifBlank {
                if (previous == null) "添加后将连接该服务器，自动获取封面和简介。"
                else "修改地址后将重新获取服务器封面和简介。"
            },
                last = true, color = if (error.isBlank()) pclPalette.gray2 else pclPalette.redDark)
        }
    }
}
