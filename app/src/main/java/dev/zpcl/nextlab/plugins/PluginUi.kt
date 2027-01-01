// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.pclPalette
import java.io.File
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.*

@Composable
internal fun PluginManagerCard() {
    val context = LocalContext.current
    val store = remember { PluginStore(context) }
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    val plugins by produceState(emptyList<PluginPackage>(), revision) {
        value = withContext(Dispatchers.IO) { store.list() }
    }
    var developer by remember { mutableStateOf(store.developer) }
    var enabled by remember { mutableStateOf(store.enabled) }
    var pending by remember { mutableStateOf<PluginPackage?>(null) }
    var details by remember { mutableStateOf<PluginPackage?>(null) }
    var configuring by remember { mutableStateOf<PluginPackage?>(null) }
    var removing by remember { mutableStateOf<PluginPackage?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun work(task: () -> PluginPackage?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                pending = withContext(Dispatchers.IO) { task() }
                revision++
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = (e as? IllegalArgumentException)?.message?.take(160)
                    ?: "请检查文件是否为完整的 .zplug 插件，且签名和清单有效。"
            } finally { busy = false }
        }
    }

    var recent by remember { mutableStateOf<android.net.Uri?>(null) }
    fun openPackage(uri: android.net.Uri) = work {
        val p = context.contentResolver.openInputStream(uri)?.use(PluginPackages::read)
            ?: error("无法打开文件")
        require(p.signer != null || store.developer) { "未签名插件需要开启开发者模式。请只导入你信任的脚本。" }
        p
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            recent = uri
            openPackage(uri)
        }
    }
    PclCard(title = "插件管理", modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            PclCheckBox("启用插件", enabled, enabled = !busy) { enabled = it; store.settings(enabled = it) }
            PclCheckBox("开发者模式 · 允许未签名插件", developer, enabled = !busy) {
                developer = it
                store.settings(developer = it)
            }
            PclText(if (developer) "未签名插件无法核实作者。重新导入同 ID 的开发包即可更新，关闭开发者模式会暂停未签名插件。"
                else "导入 .zplug 文件后，在详情中查看插件入口和权限。停用插件可撤销全部权限。",
                color = pclPalette.gray2, fontSize = 12)
            Row(verticalAlignment = Alignment.CenterVertically) {
                PclButton(if (busy) "处理中…" else "导入插件", enabled = !busy,
                    colorState = PclColorState.Highlight, logo = PclIcons.setupPlugin) {
                    picker.launch(arrayOf("*/*"))
                }
                PclText("已安装 " + plugins.size + " 个", Modifier.padding(start = 14.dp), color = pclPalette.gray2)
            }
            if (developer) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                recent?.let { uri -> PclButton("重载上次选择的包", enabled = !busy) { openPackage(uri) } }
                PclButton("刷新运行记录", enabled = !busy) { revision++ }
            }
            plugins.forEach { p ->
                key(p.id, revision, enabled, developer) {
                    val active = store.active(p)
                    val problem = store.problem(p)
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        PclText(p.name + "  ·  " + p.version + "  ·  API " + p.api, bold = true)
                        PclText("入口  " + p.commands.map { it.slot.label }.distinct().joinToString("、"), fontSize = 12, color = pclPalette.color2)
                        PclText((if (p.signer == null) "未签名" else "已签名") +
                            (if (active) "  ·  已启用" else "  ·  已停用") + "  ·  " + p.access,
                            color = pclPalette.gray2, fontSize = 12)
                        if (developer && (p.api == 3 || p.api >= 5)) store.trace(p)?.let { PclText("最近执行  " + it, fontSize = 12) }
                        if (problem != null) PclText("最近错误  " + problem, color = pclPalette.redDark, fontSize = 12)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            PclButton(if (active) "停用" else "启用", enabled = enabled && !busy && (developer || p.signer != null)) {
                                if (active) { store.toggle(p, false); revision++ } else details = p
                            }
                            if (p.settings.isNotEmpty()) PclButton("插件设置", enabled = active && !busy) { configuring = p }
                            PclButton("详情与权限", enabled = !busy) { details = p }
                            PclButton("卸载", enabled = !busy, colorState = PclColorState.Red) { removing = p }
                        }
                    }
                }
            }
        }
    }
    key(revision, enabled, developer) { PluginActions(PluginScene(PluginSlot.TOOLS)) }
    val selected = pending ?: details
    if (selected != null) {
        val importing = pending != null
        val replacing = importing && plugins.any { it.id == selected.id }
        PclMsgDialog(title = when { replacing -> "更新插件"; importing -> "安装插件"; else -> "插件详情" },
            onDismiss = { pending = null; details = null }, buttons = { msg ->
                if (importing) {
                    PclMsgButton(if (replacing) "同意并更新" else "同意并安装", PclColorState.Highlight) {
                        msg.close { work { store.install(selected); null } }
                    }
                } else if (!store.active(selected) && enabled && (developer || selected.signer != null)) {
                    PclMsgButton("同意并启用", PclColorState.Highlight) {
                        msg.close { store.toggle(selected, true); revision++ }
                    }
                }
                PclMsgButton("返回") { msg.close() }
            }) {
            PclMsgText(selected.name + "  " + selected.version + "\n" + selected.id)
            selected.commands.groupBy { it.slot }.forEach { (slot, commands) ->
                PclMsgText(slot.label + "  " + commands.joinToString("、") { it.title })
            }
            PclMsgText("申请权限  " + selected.access)
            if (!importing && selected.api >= 5) {
                if (selected.api >= 6) selected.commands.filter { it.slot.dynamic }.forEach { cmd ->
                    var enabledSlot by remember(selected, cmd) { mutableStateOf(store.allowedSlot(selected,cmd)) }
                    PclCheckBox("允许显示 · " + cmd.slot.label + " · " + cmd.title, enabledSlot) {
                        store.allowSlot(selected,cmd,it)
                        enabledSlot = it
                    }
                }
                var granted by remember(selected) { mutableStateOf(store.granted(selected)) }
                selected.permissions.sorted().forEach { key ->
                    PclCheckBox(V5Access.labels[key] ?: key, key in granted) {
                        store.grant(selected,key,it)
                        granted = store.granted(selected)
                    }
                }
            }
            selected.startLink?.let {
                PclMsgText("每次启动 Java 或 Rust 游戏时，插件会询问是否打开 $it。选择取消即可留在游戏内。")
            }
            if (selected.api >= 4) PclMsgText("此插件可运行自定义网页脚本，请仅安装可信来源的插件。" +
                selected.links.joinToString("") { "\n可打开网页  $it" })
            if (selected.api >= 5 && selected.extension.endpoint != null) PclMsgText("联网前会单独确认请求地址和发送内容。")
            else if (selected.extension.endpoint != null) PclMsgText("每次点击该插件的管理页工具或面板按钮都会请求上述地址，对方可以看到你的网络地址。")
            if (selected.extension.events.isNotEmpty()) PclMsgText("启用后会自动运行已声明的事件。停用后停止接收新事件。")
            PclMsgText(selected.signer?.let { "签名公钥指纹（请与作者核对）\n" + it.chunked(16).joinToString(" ") }
                ?: "未签名开发包，无法验证来源。请仅使用你信任的脚本。")
            if (replacing) PclMsgText("更新将替换现有代码并保留插件数据。")
            if (!enabled) PclMsgText("插件总开关已关闭。")
        }
    }
    configuring?.let { p ->
        var values by remember(p) { mutableStateOf(store.options(p)) }
        PclMsgDialog(title = "插件设置", onDismiss = { configuring = null }, buttons = { msg ->
            PclMsgButton("恢复默认") { values = PluginForms.values(p.settings) }
            PclMsgButton("保存", PclColorState.Highlight) {
                msg.close { work { store.saveOptions(p, values); null } }
            }
            PclMsgButton("取消") { msg.close() }
        }) {
            PclMsgText(p.name + "  ·  所有实例共用")
            PluginFields(p.settings, values, { values = it })
        }
    }
    removing?.let { p ->
        PclMsgDialog(title = "卸载插件", onDismiss = { removing = null }, buttons = { msg ->
            PclMsgButton("卸载", PclColorState.Red) { msg.close { work { store.remove(p); null } } }
            PclMsgButton("取消") { msg.close() }
        }) { PclMsgText("卸载「" + p.name + "」并清除它保存的插件数据？游戏存档会保留。") }
    }
    error?.let { text ->
        PclMsgDialog(title = "插件操作失败", onDismiss = { error = null }, buttons = { msg ->
            PclMsgButton("返回") { msg.close() }
        }) { PclMsgText(text) }
    }
}

private class PlayRequest(val plugin: String, val folder: String, val answer: CompletableDeferred<Boolean>)

@Composable
internal fun PluginFields(items: List<PluginItem>, values: JsonObject, update: (JsonObject) -> Unit,
                         enabled: Boolean = true, submit: (String) -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (item in items) {
            val current = values.get(item.id)
            fun change(v: JsonPrimitive) {
                if (item.accept(v) != null) update(values.deepCopy().apply { add(item.id, v) })
            }
            when (item.type) {
                "text" -> PclText(item.label, color = pclPalette.gray2)
                "heading" -> PclText(item.label, color = pclPalette.color2, bold = true)
                "button" -> PclButton(item.label, enabled = enabled, colorState = PclColorState.Highlight) { submit(item.id) }
                "input" -> {
                    PclText(item.label)
                    PclMsgInput(current.asString, item.label, enabled) { change(JsonPrimitive(it)) }
                }
                "toggle" -> PclCheckBox(item.label, current.asBoolean, enabled = enabled) { change(JsonPrimitive(it)) }
                "select" -> {
                    PclText(item.label)
                    PclDownloadComboBox(current.asString, item.options, { it }, Modifier.fillMaxWidth(), enabled) {
                        change(JsonPrimitive(it))
                    }
                }
            }
        }
    }
}

private class PluginPanel(val plugin: PluginPackage, val command: PluginCommand, val items: List<PluginItem>)

@Composable
internal fun SavePluginActions(profile: UiProfile, home: File, actions: DeskActions, busy: Boolean) =
    PluginActions(PluginScene(PluginSlot.SAVES, profile, home), actions, busy)

@Composable
internal fun InstancePluginCard(slot: PluginSlot, profile: UiProfile, state: DeskState, actions: DeskActions) {
    val context = LocalContext.current
    val home = remember(profile.version, state.gameDir, state.versionToken) { versionGameDir(context, state, profile) }
    PluginActions(PluginScene(slot, profile, home), actions, state.loggingIn)
}

@Composable
internal fun PluginActions(scene: PluginScene, actions: DeskActions? = null, busy: Boolean = false) {
    val context = LocalContext.current
    val store = remember { PluginStore(context) }
    val generation by PluginSlots.revision.collectAsState()
    if (!store.enabled) return
    key(scene) {
        val scope = rememberCoroutineScope()
        var revision by remember { mutableIntStateOf(0) }
        val entries by produceState(emptyList<Pair<PluginPackage, PluginCommand>>(), revision, generation) {
            value = withContext(Dispatchers.IO) { store.commands(scene.slot) }
        }
        var running by remember { mutableStateOf<String?>(null) }
        var request by remember { mutableStateOf<PlayRequest?>(null) }
        var panel by remember { mutableStateOf<PluginPanel?>(null) }
        fun run(p: PluginPackage, cmd: PluginCommand, event: PluginEvent?) {
            if (running != null || busy) return
            if (p.api >= 4) {
                PluginWebActivity.open(context, p.id + "/" + cmd.id, p.webDigest(), null, scene, actions)
                return
            }
            running = p.id + "/" + cmd.id
            scope.launch {
                try {
                    val result = PluginHost.run(context, p, cmd, scene, event) { folder ->
                        check(actions != null && scene.profile != null)
                        val choice = CompletableDeferred<Boolean>()
                        request = PlayRequest(p.name, folder, choice)
                        try { choice.await() } finally { request = null }
                    }
                    panel = result.panel?.let { PluginPanel(p, cmd, it) }
                    if (result.message.isNotBlank()) PclToastHost.push("插件「" + p.name + "」 " + result.message, PclToastTheme.Blue)
                    result.world?.let { actions?.launchWorld(requireNotNull(scene.profile).id, it) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    panel = null
                    val reason = if (e is IllegalStateException || e is IllegalArgumentException)
                        e.message.orEmpty().take(120) else "未能完成操作"
                    withContext(Dispatchers.IO) { store.failed(p, reason) }
                    val stopped = if (store.active(p)) "" else "。插件已停用"
                    PclToastHost.push("插件「" + p.name + "」 " + reason + stopped, PclToastTheme.Red)
                    revision++
                } finally { running = null }
            }
        }
        val buttons: @Composable () -> Unit = {
            for ((p, cmd) in entries) {
                val id = p.id + "/" + cmd.id
                if (cmd.subtitle != null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            PclText(cmd.title, bold = true)
                            PclText(cmd.subtitle, fontSize = 12, color = pclPalette.gray2)
                        }
                        PclButton("打开", enabled = !busy && running == null) { run(p,cmd,null) }
                    }
                    continue
                }
                PclButton(if (running == id) "运行中…" else cmd.title, height = 35.dp,
                    enabled = !busy && running == null, logo = PclIcons.setupPlugin) { run(p, cmd, null) }
            }
        }
        if (entries.isNotEmpty()) when (scene.slot) {
            PluginSlot.HOME, PluginSlot.OVERVIEW, PluginSlot.TOOLS -> PclCard(title = "插件工具", modifier = Modifier.fillMaxWidth()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
            }
            PluginSlot.CRASH -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(8.dp)) { buttons() }
            else -> buttons()
        }
        panel?.let { view ->
            var values by remember(view) { mutableStateOf(PluginForms.values(view.items)) }
            if (request == null) PclMsgDialog(title = "插件 · " + view.plugin.name, onDismiss = { panel = null },
                cancelable = running == null, buttons = { msg ->
                    PclMsgButton(if (running == null) "关闭" else "运行中…", enabled = running == null) { msg.close() }
                }) {
                PclMsgText(view.command.title + "  ·  " + view.plugin.id, fontSize = 12, color = pclPalette.gray2)
                PluginFields(view.items, values, { values = it }, running == null && !busy) { id ->
                    run(view.plugin, view.command, PluginEvent(id, values))
                }
            }
        }
        request?.let { r ->
            val profile = requireNotNull(scene.profile)
            PclMsgDialog(title = "启动存档", onDismiss = { r.answer.complete(false) }, buttons = { msg ->
                PclMsgButton("启动游戏", PclColorState.Highlight) { r.answer.complete(true) }
                PclMsgButton("取消") { msg.close() }
            }) {
                PclMsgText("插件「" + r.plugin + "」请求启动以下存档。")
                PclMsgText("实例  " + profile.name + "（" + profile.version + "）\n存档  " + r.folder)
            }
        }
    }
}
