// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.app.Activity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentDialog
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.controls.*
import dev.zpcl.nextlab.pcltheme.PclTheme
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.*
import androidx.compose.material3.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import org.json.JSONObject
import kotlin.math.roundToInt

internal class RustMenuActions(
    val opacity: Int,
    val previewOpacity: (Int) -> Unit,
    val edit: () -> Unit,
    val log: () -> Unit,
    val copy: () -> Unit,
    val restart: () -> Unit,
    val quit: () -> Unit,
    val player: String?,
    val preview: (RustLiveSettings) -> Unit,
    val saved: (useZpcl: Boolean, nativeMenu: Boolean, waiting: Boolean) -> Unit,
    val multiplayer: (RoomAction) -> Unit,
    val refreshInput: () -> Unit = {}
)

internal fun readRustMenu(activity: Activity): Pair<JSONObject, ControlLayout> {
    val app = activity.applicationContext
    return RustControlsStore(RustGame.home(app)).snapshot() to ControlStore.load(app)
}

internal fun showRustControls(activity: Activity, game: RustMenuActions? = null,
    prepared: Deferred<Pair<JSONObject, ControlLayout>>? = null): ComponentDialog {
    val dialog = ComponentDialog(activity, android.R.style.Theme_Material_Light_NoActionBar_Fullscreen)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.window?.apply {
        setBackgroundDrawableResource(android.R.color.transparent)
        // The control server processes commands between game frames. Keep NativeActivity focused.
        if (game != null) addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setWindowAnimations(0)
    }
    val store = RustControlsStore(RustGame.home(activity))
    dialog.setContentView(ComposeView(activity).apply {
        setContent {
            PclTheme {
                val initial by produceState<Pair<JSONObject, ControlLayout>?>(null) {
                    try {
                        value = prepared?.await() ?: withContext(Dispatchers.IO) { readRustMenu(activity) }
                    }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        Toast.makeText(activity, "读取操控设置失败：${e.message}", Toast.LENGTH_LONG).show()
                        dialog.dismiss()
                    }
                }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    initial?.let { RustControlsContent(it.first, it.second, store, dialog, game) } ?: PclLoadingPickaxe()
                }
            }
        }
    })
    dialog.show()
    dialog.window?.setLayout(MATCH_PARENT, MATCH_PARENT)
    return dialog
}

@Composable
internal fun RustVersionSetup(modifier: Modifier, login: @Composable () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val store = remember(context) { RustControlsStore(RustGame.home(context)) }
    var error by remember { mutableStateOf<String?>(null) }
    val initial by produceState<Pair<JSONObject, ControlLayout>?>(null, store) {
        try {
            value = withContext(Dispatchers.IO) {
                val file = ControlStore.activeFile(context)
                store.snapshot() to ControlStore.load(context, file)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = "读取操控设置失败：" + e.message }
    }
    initial?.let { RustControlsContent(it.first, it.second, store, null, null, modifier, login) }
        ?: Box(modifier, contentAlignment = Alignment.Center) {
            error?.let { PclText(it) } ?: PclLoadingPickaxe()
        }
}

@Composable
private fun RustControlsContent(initial: JSONObject, layout: ControlLayout, store: RustControlsStore, dialog: ComponentDialog?, game: RustMenuActions?, modifier: Modifier = Modifier, login: @Composable () -> Unit = {}) {
    val p = pclPalette
    val scope = rememberCoroutineScope()
    val changes = remember { mutableStateMapOf<String, Any>() }
    var page by remember { mutableIntStateOf(if (game == null || initial.optBoolean(RustZpclLayout.HUB)) 0 else 5) }
    var saving by remember { mutableStateOf(false) }
    var scaleStatus by remember { mutableStateOf("手动调整会关闭动态分辨率，仅改变三维世界。") }
    val titles = listOf("菜单与键位", "输入与移动", "视角与瞄准", "按键布局", "振动与屏幕", "游戏概览")
    val icons = listOf(PclIcons.setupUi, PclIcons.setupGamepad, PclIcons.setupControl,
        PclIcons.setupControlManage, PclIcons.navSetup, PclIcons.navHome)
    fun value(field: String) = changes[field] ?: initial.opt(field)

    val usingZpcl = value(RustZpclLayout.USE) != false

    @Composable fun choice(label: String, checked: Boolean, modifier: Modifier = Modifier, select: () -> Unit) {
        if (dialog == null) PclRadioBox(label, checked, modifier.padding(vertical = 6.dp)) { select() }
        else Row(modifier.selectable(checked, role = androidx.compose.ui.semantics.Role.RadioButton,
            onClick = select).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(checked, onClick = null)
            Text(label, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }

    @Composable fun toggle(field: String, title: String, default: Boolean = false) {
        val checked = value(field) as? Boolean ?: default
        if (dialog == null) {
            PclCheckBox(title, checked, Modifier.padding(vertical = 6.dp)) { changes[field] = it }
            return
        }
        MenuToggle(title, checked) { changes[field] = it }
    }
    @Composable fun slider(field: String, title: String, min: Int = 10, max: Int = 300) {
        val scale = if (field == "resolution_scale_percent") 1 else 100
        val current = (((value(field) as? Number)?.toFloat() ?: (100f / scale)) * scale)
            .roundToInt().coerceIn(min, max)
        val range = min.toFloat()..max.toFloat()
        val change: (Float) -> Unit = {
            changes[field] = if (scale == 1) it.roundToInt() else it.roundToInt() / 100.0
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            if (dialog == null) {
                PclText(title, Modifier.weight(1f))
                PclText("$current%", color = p.color2)
            } else {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text("$current%", color = MaterialTheme.colorScheme.primary)
            }
        }
        if (dialog == null) PclSlider(current.toFloat(), range, 1f, title, Modifier.padding(vertical = 7.dp)) { change(it) }
        else Slider(current.toFloat(), change, Modifier.semantics { contentDescription = title }, valueRange = range)
    }
    @Composable fun group(title: String, body: @Composable ColumnScope.() -> Unit) {
        if (dialog == null) {
            PclCard(title, Modifier.fillMaxWidth(), contentPadding = PaddingValues(25.dp, 40.dp, 25.dp, 15.dp)) { body() }
            return
        }
        MenuGroup(title, body)
    }

    var opacity by remember { mutableIntStateOf(game?.opacity ?: 100) }
    @Composable fun fields(section: Int) {
        when (section) {
            0 -> {
                group("键位方案") {
                    choice("ZPCL 键位 · ${layout.name}", usingZpcl, Modifier.fillMaxWidth()) {
                        changes[RustZpclLayout.USE] = true
                    }
                    choice("Starling 原生键位", !usingZpcl, Modifier.fillMaxWidth()) {
                        changes[RustZpclLayout.USE] = false
                    }
                }
                group("菜单样式") {
                    val native = value(RustZpclLayout.HUB) == true
                    if (dialog == null) {
                        choice("ZPCL 菜单", !native, Modifier.fillMaxWidth()) { changes[RustZpclLayout.HUB] = false }
                        choice("Starling 原生菜单", native, Modifier.fillMaxWidth()) { changes[RustZpclLayout.HUB] = true }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(!native, { changes[RustZpclLayout.HUB] = false },
                                label = { Text("ZPCL 菜单") }, modifier = Modifier.weight(1f))
                            FilterChip(native, { changes[RustZpclLayout.HUB] = true },
                                label = { Text("Starling 原生菜单") }, modifier = Modifier.weight(1f))
                        }
                    }
                    val hint = if (native)
                        "点 H 打开原生菜单，在 Advanced 下方切换菜单或键位。也可按系统返回键。"
                    else "点悬浮球打开 ZPCL 菜单。"
                    if (dialog == null) PclText(hint, color = p.gray2, fontSize = 12)
                    else Text(hint, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                group("画面") {
                    slider(RustControlChannel.FIELD, "三维渲染分辨率", 50, 100)
                    PclText(
                        if (game == null) "手动设置固定比例后会关闭动态分辨率。" else scaleStatus,
                        color = p.gray2, fontSize = 12)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (pct in listOf(50,65,75,85,100)) {
                            val selected = ((value("resolution_scale_percent") as? Number)?.toInt() ?: 100) == pct
                            if (dialog != null) {
                                FilterChip(selected, { changes[RustControlChannel.FIELD] = pct },
                                    label = { Text("$pct%", style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.weight(1f), contentPadding = PaddingValues(0.dp))
                            } else PclButton("$pct%", Modifier.weight(1f),
                                colorState = if (selected) PclColorState.Highlight else PclColorState.Normal,
                                contentPadding = PaddingValues(0.dp)) { changes["resolution_scale_percent"] = pct }
                        }
                    }
                }
            }
            1 -> {
                if (!usingZpcl) {
                    group("输入设备") {
                        listOf("auto" to "自动切换", "touch" to "触摸屏", "keyboard_mouse" to "键盘和鼠标",
                            "controller" to "手柄").forEach { (id, label) ->
                            choice(label, (value("input_selection") ?: "auto") == id, Modifier.fillMaxWidth()) {
                                changes["input_selection"] = id
                            }
                        }
                    }
                    group("触控方式") {
                        val mode = value("mode") ?: "crosshair"
                        val split = value("split_controls") == true
                        listOf("摇杆与准星", "摇杆与点击交互", "方向键与点击交互", "方向键与准星")
                            .forEachIndexed { i, label ->
                                val id = listOf("crosshair", "tap", "dpad", "dpad")[i]
                                choice(label, mode == id && (i < 2 || split == (i == 3)), Modifier.fillMaxWidth()) {
                                    changes["control_style"] = "mcpe"
                                    changes["mode"] = id
                                    changes["split_controls"] = i == 3
                                }
                            }
                    }
                }
                group("移动") {
                    if (!usingZpcl) {
                        toggle("dynamic_joystick", "动态摇杆", true)
                        toggle("sprint_with_joystick", "推动摇杆疾跑")
                    }
                    toggle("toggle_sprint", "点击切换疾跑")
                    toggle("auto_jump", "自动跳跃")
                    toggle("left_handed", "左手模式")
                }
            }
            2 -> {
                if (usingZpcl) group("ZPCL 按键拖动 · 即时生效") {
                    slider("next_gain", "拖动灵敏度")
                    slider("next_horizontal", "水平灵敏度")
                    slider("next_vertical", "垂直灵敏度")
                    toggle("next_invert", "反转垂直视角")
                }
                group("原生触控与瞄准") {
                    slider("sensitivity", "触摸视角灵敏度")
                    slider("sensitivity_horizontal", "水平灵敏度")
                    slider("sensitivity_vertical", "垂直灵敏度")
                    toggle("invert_y", "反转垂直视角")
                    toggle("attack_button_look", "按住攻击键时滑动视角", true)
                    toggle("gyroscope", "陀螺仪瞄准")
                    slider("gyro_sensitivity", "陀螺仪灵敏度")
                }
            }
            3 -> {
                if (!usingZpcl) {
                    group("Starling 原生键位") {
                        slider("button_scale", "按键大小", 50, 200)
                        toggle("swap_jump_sneak", "交换跳跃和潜行")
                        toggle("keyboard_button", "显示键盘按钮")
                        toggle("virtual_mouse_enabled", "显示虚拟鼠标按钮")
                        slider("virtual_mouse_sensitivity", "虚拟鼠标速度", 25)
                        slider("virtual_mouse_pointer_scale", "鼠标指针大小", 50, 200)
                    }
                    group("按键可见性") {
                        val labels = listOf("移动", "疾跑", "跳跃", "潜行", "攻击", "使用", "聊天", "暂停",
                            "设置", "背包", "调试信息", "切换视角", "副手", "盾牌")
                        val buttons = value("button_visibility") as? org.json.JSONArray
                        labels.forEachIndexed { i, label ->
                            if (dialog == null) PclText(label) else Text(label, style = MaterialTheme.typography.labelLarge)
                            Row(Modifier.fillMaxWidth()) {
                                listOf("自动", "显示", "隐藏").forEachIndexed { state, name ->
                                    choice(name, (buttons?.optInt(i, 0) ?: 0) == state, Modifier.weight(1f)) {
                                        val current = value("button_visibility") as? org.json.JSONArray
                                        changes["button_visibility"] = org.json.JSONArray(List(labels.size) { n ->
                                            if (n == i) state else current?.optInt(n, 0) ?: 0
                                        })
                                    }
                                }
                            }
                        }
                    }
                } else group("ZPCL 按键 · 即时生效") {
                    slider("next_size", "按键大小", 50, 200)
                    toggle("next_swap", "交换空格和左 Shift（跳跃与潜行）")
                }
                if (usingZpcl) group("快捷栏 · 即时生效") {
                    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
                    var current by remember { mutableStateOf(ControlSetup.read(app)) }
                    HotbarFields(current.hotbar, inMenu = dialog != null) {
                        current = current.copy(hotbar = it)
                        ControlSetup.write(app,current)
                        game?.refreshInput?.invoke()
                    }
                }
            }
            4 -> {
                group("屏幕 · 即时生效") {
                    toggle("next_awake", "保持屏幕常亮")
                    toggle("next_rotation_lock", "锁定当前横屏方向")
                }
                group("触感反馈") {
                    toggle("vibrate", "游戏振动", true)
                    toggle("ui_vibrate", "界面振动")
                }
                group("屏幕适配") {
                    toggle("avoid_cutout", "避开屏幕挖孔", true)
                    toggle("fit_cutout", "整体调整布局以避开挖孔")
                }
            }
        }
    }

    if (dialog == null) {
        val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
        val valid = !usingZpcl || RustZpclLayout.hasBinding(layout)
        DisposableEffect(store) {
            onDispose {
                if (changes.isNotEmpty()) runCatching { store.save(changes.toMap()) }
                    .onFailure { Toast.makeText(context, "保存失败：" + it.message, Toast.LENGTH_LONG).show() }
            }
        }
        PclPageScroll(modifier) {
            login()
            fields(0)
            if (!valid) PclHint("当前布局没有可用按键，请先在键位编辑器中调整。", theme = PclHintTheme.Blue)
            fields(1)
            fields(2)
            fields(3)
            fields(4)
        }
        return
    }

    val resolution = remember { RustControlChannel.connect(RustGame.home(dialog.context)) }
    val originalScale = initial.optInt(RustControlChannel.FIELD, 100)
    val scale = changes[RustControlChannel.FIELD] as? Int
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(scale, saving, closing) {
        if (game == null || saving || closing) return@LaunchedEffect
        if (scale != null) {
            scaleStatus = "正在应用 $scale%…"
            delay(200)
        }
        val accepted = withContext(Dispatchers.IO) {
            if (scale == null) resolution.restore(originalScale) else resolution.apply(scale)
        }
        scaleStatus = when {
            !accepted && resolution.unavailable && scale != null -> "连接尚未就绪，保存后将在游戏就绪时应用。"
            !accepted -> resolution.failure + "，请重试。"
            scale == null -> "手动调整会关闭动态分辨率，仅改变三维世界。"
            else -> "预览 $scale%，保存时核对世界渲染比例。"
        }
    }
    val live = RustLiveSettings.from(initial, changes)
    var committed by remember { mutableStateOf(false) }
    LaunchedEffect(live) { game?.preview?.invoke(live) }
    DisposableEffect(game) {
        onDispose { if (!committed) game?.preview?.invoke(RustLiveSettings.from(initial)) }
    }
    val slide = remember { Animatable(0f) }
    LaunchedEffect(Unit) { slide.animateTo(1f, tween(165)) }
    var discard by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun close(action: () -> Unit = {}) {
        if (closing) return
        closing = true
        scope.launch {
            if (!committed && !withContext(Dispatchers.IO) { resolution.restore(originalScale) }) {
                Toast.makeText(dialog.context, "未能恢复分辨率，请在游戏加载完成后重试。", Toast.LENGTH_LONG).show()
            }
            slide.animateTo(0f, tween(120))
            if (dialog.isShowing) {
                dialog.dismiss()
                action()
            }
        }
    }
    fun leave(action: () -> Unit = {}) {
        if (saving || closing) return
        if (changes.isNotEmpty()) discard = action else close(action)
    }
    BackHandler {
        if (discard != null) discard = null else leave()
    }

    val order = listOf(5, 6, 0, 1, 2, 3, 4)
    GameMenu(
        edition = "Rust 版",
        sections = order.map { if (it == 6) gameLinkEntry else SideEntry(titles[it], icons[it]) },
        page = order.indexOf(page), select = { page = order[it] },
        slide = { slide.value }, dismiss = { leave() }, edit = { game?.let { leave(it.edit) } },
        footer = {
            if (changes.isNotEmpty() || discard != null) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val pendingExit = discard
                if (pendingExit != null) {
                    Text("修改未保存", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { discard = null }) { Text("继续编辑") }
                    TextButton(onClick = { close(pendingExit) }) { Text("放弃") }
                } else {
                    val nativeChange = changes.keys.any { it !in RustLiveSettings.keys && it != RustControlChannel.FIELD }
                    Text(if (saving) "正在保存…" else if (nativeChange) "保存后立即应用" else if (scale != null) "保存时校验比例" else "已预览，保存后保留", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { changes.clear() }, enabled = !saving) { Text("撤销") }
                    Button(enabled = !saving && (!usingZpcl || RustZpclLayout.hasBinding(layout)), onClick = {
                        val patch = changes.toMap()
                        saving = true
                        scope.launch {
                            try {
                                val waiting = withContext(Dispatchers.IO) {
                                    if (game != null) {
                                        try {
                                            store.saveInGame(patch, resolution)
                                        } catch (e: IllegalStateException) {
                                            if (scale == null || resolution.failure.isEmpty()) throw e
                                            delay(400)
                                            store.saveInGame(patch, resolution)
                                        }
                                    } else { store.save(patch); false }
                                }
                                committed = true
                                game?.preview?.invoke(RustLiveSettings.from(initial, patch))
                                close {
                                    if (game != null) game.saved(usingZpcl, (patch[RustZpclLayout.HUB] ?: initial.opt(RustZpclLayout.HUB)) == true, waiting)
                                    else Toast.makeText(dialog.context, "已保存，下次启动游戏时生效", Toast.LENGTH_SHORT).show()
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) {
                                saving = false
                                Toast.makeText(dialog.context, "保存失败：${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }) { Text("保存") }
                }
            }
        }
    ) {
        when (page) {
            6 -> if (game != null) GameLinkSidebar(game.multiplayer)
            5 -> if (game != null) {
                game.player?.let { player ->
                    Row(Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest, MaterialTheme.shapes.large)
                        .padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        val face by produceState<android.graphics.Bitmap?>(null, player) {
                            value = withContext(Dispatchers.IO) {
                                val home = RustGame.home(dialog.context)
                                val file = java.io.File(home, "sunrise-player.txt")
                                val name = runCatching { file.readLines().firstOrNull { it.startsWith("skin:") }
                                    ?.substringAfter(':') }.getOrNull()
                                val skin = name?.takeIf { it.matches(Regex("zpcl-(offline|[a-fA-F0-9]{32})[.]png")) }
                                    ?.let { android.graphics.BitmapFactory.decodeFile(java.io.File(home, "skins/$it").path) }
                                skin?.takeIf { it.width == 64 && it.height >= 32 }?.let { cropSkinHead(it, 96) }
                            }
                        }
                        val head = face
                        if (head == null) PclFittedIcon(PclIcons.personFill, p.color2, maxWidth = 22f)
                        else Image(head.asImageBitmap(), "当前皮肤头像", Modifier.size(34.dp).clip(RoundedCornerShape(5.dp)))
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(player.substringAfter(" · "), style = MaterialTheme.typography.titleMedium)
                            Text(player.substringBefore(" · ") + "账号", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                MenuLogs({ leave(game.log) }, game.copy)
                GamePluginTools("rust")
                MenuGroup {
                    MenuAction("重新启动游戏",
                        PclIcons.restartAlt) { leave(game.restart) }
                    MenuAction("强制退出", PclIcons.loginExit, danger = true) { leave(game.quit) }
                }
                MenuGroup {
                    MenuOpacity(opacity) { opacity = it; game.previewOpacity(it) }
                }
            }
            else -> fields(page)
        }
    }
}
