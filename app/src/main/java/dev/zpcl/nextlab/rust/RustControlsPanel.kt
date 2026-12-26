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
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

internal class RustMenuActions(
    val pending: Boolean,
    val opacity: Int,
    val previewOpacity: (Int) -> Unit,
    val edit: () -> Unit,
    val log: () -> Unit,
    val copy: () -> Unit,
    val restart: () -> Unit,
    val quit: () -> Unit,
    val player: String?,
    val saved: () -> Unit
)

internal fun showRustControls(activity: Activity, game: RustMenuActions? = null): ComponentDialog {
    val dialog = ComponentDialog(activity, android.R.style.Theme_Material_Light_NoActionBar_Fullscreen)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.window?.apply {
        setBackgroundDrawableResource(android.R.color.transparent)
        clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setWindowAnimations(0)
    }
    val store = RustControlsStore(RustGame.home(activity))
    dialog.setContentView(ComposeView(activity).apply {
        setContent {
            PclTheme {
                val initial by produceState<Pair<JSONObject, ControlLayout>?>(null) {
                    try {
                        value = withContext(Dispatchers.IO) {
                            val settings = store.snapshot()
                            val file = ControlStore.activeFile(activity.applicationContext)
                            settings to ControlStore.load(activity.applicationContext, file)
                        }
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
    var page by remember { mutableIntStateOf(if (game == null) 0 else 5) }
    var saving by remember { mutableStateOf(false) }
    val titles = listOf("键位与画面", "输入与移动", "视角与瞄准", "按键布局", "振动与屏幕", "游戏概览")
    val icons = listOf(PclIcons.setupUi, PclIcons.setupGamepad, PclIcons.setupControl,
        PclIcons.setupControlManage, PclIcons.navSetup, PclIcons.navHome)
    fun value(field: String) = changes[field] ?: initial.opt(field)

    val usingZpcl = value(RustZpclLayout.USE) == true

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
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            PclText(title, Modifier.weight(1f))
            PclText("$current%", color = p.color2)
        }
        PclSlider(current.toFloat(), min.toFloat()..max.toFloat(), 1f, title,
            Modifier.padding(vertical = 7.dp)) {
            changes[field] = if (scale == 1) it.roundToInt() else it.roundToInt() / 100.0
        }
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
                    val zpcl = value(RustZpclLayout.USE) == true
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PclRadioBox("Rust 原生键位", !zpcl) { changes[RustZpclLayout.USE] = false }
                        PclRadioBox("使用 ZPCL 键位", zpcl) { changes[RustZpclLayout.USE] = true }
                    }
                    PclText(if (zpcl) "跟随启动器的「${layout.name}」布局。"
                        else "使用 Rust 原生触控布局，切换时保留原有按键。",
                        Modifier.padding(top = 8.dp), color = p.gray2, fontSize = 12)
                }
                group("画面") {
                    slider("resolution_scale_percent", "三维渲染分辨率", 50, 100)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (pct in listOf(50,65,75,85,100)) {
                            val selected = ((value("resolution_scale_percent") as? Number)?.toInt() ?: 100) == pct
                            PclButton("$pct%", Modifier.weight(1f),
                                colorState = if (selected) PclColorState.Highlight else PclColorState.Normal,
                                contentPadding = PaddingValues(0.dp)) { changes["resolution_scale_percent"] = pct }
                        }
                    }
                }
                group(if (dialog == null) "虚拟鼠标" else "视角和虚拟鼠标") {
                    if (dialog != null) slider("sensitivity", "触摸视角灵敏度")
                    toggle("virtual_mouse_enabled", "显示虚拟鼠标按钮")
                    toggle("keyboard_button", "显示键盘按钮")
                    slider("virtual_mouse_sensitivity", "虚拟鼠标速度", 25)
                    slider("virtual_mouse_pointer_scale", "鼠标指针大小", 50, 200)
                }
            }
            1 -> {
                if (!usingZpcl) group("输入设备") {
                    listOf("auto" to "自动切换", "touch" to "触摸屏", "keyboard_mouse" to "键盘和鼠标",
                        "controller" to "手柄").forEach { (id, name) ->
                        PclRadioBox(name, (value("input_selection") ?: "auto") == id,
                            Modifier.padding(vertical = 5.dp)) { changes["input_selection"] = id }
                    }
                }
                if (!usingZpcl) group("触控方式") {
                    val mode = value("mode") ?: "crosshair"
                    val split = value("split_controls") == true
                    listOf("摇杆与准星", "摇杆与点击交互", "方向键与点击交互", "方向键与准星")
                        .forEachIndexed { index, name ->
                            val id = listOf("crosshair","tap","dpad","dpad")[index]
                            PclRadioBox(name, mode == id && (index < 2 || split == (index == 3)),
                                Modifier.padding(vertical = 5.dp)) {
                                changes["mode"] = id
                                changes["split_controls"] = index == 3
                            }
                        }
                }
                group("移动") {
                    if (!usingZpcl) toggle("dynamic_joystick", "动态摇杆", true)
                    toggle("sprint_with_joystick", "推动摇杆疾跑")
                    toggle("toggle_sprint", "点击切换疾跑")
                    toggle("auto_jump", "自动跳跃")
                    toggle("left_handed", "左手模式")
                }
            }
            2 -> group("视角和瞄准") {
                slider("sensitivity", "触摸视角灵敏度")
                slider("sensitivity_horizontal", "水平灵敏度")
                slider("sensitivity_vertical", "垂直灵敏度")
                toggle("invert_y", "反转垂直视角")
                toggle("attack_button_look", "按住攻击键时滑动视角", true)
                toggle("gyroscope", "陀螺仪瞄准")
                slider("gyro_sensitivity", "陀螺仪灵敏度")
            }
            3 -> {
                group("按键布局") {
                    slider("button_scale", "按键大小", 50, 200)
                    toggle("swap_jump_sneak", "交换跳跃和潜行")
                    if (dialog != null) toggle("keyboard_button", "显示键盘按钮")
                }
                if (!usingZpcl) group("按键可见性") {
                    val buttons = value("button_visibility") as? JSONArray
                    listOf("移动","疾跑","跳跃","潜行","攻击","使用","聊天","暂停","设置","背包",
                        "调试信息","切换视角","副手","盾牌").forEachIndexed { i, label ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            PclText(label, Modifier.padding(bottom = 4.dp))
                            Row {
                                listOf("自动","显示","隐藏").forEachIndexed { state, name ->
                                    PclRadioBox(name, (buttons?.optInt(i, 0) ?: 0) == state,
                                        Modifier.weight(1f)) {
                                        changes["button_visibility"] = JSONArray(List(14) { n ->
                                            if (n == i) state else buttons?.optInt(n, 0) ?: 0
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
            }
            4 -> {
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
        val canSave by rememberUpdatedState(valid)
        DisposableEffect(store) {
            onDispose {
                if (changes.isNotEmpty()) {
                    runCatching {
                        val patch = changes.toMap()
                        if (canSave) store.save(patch) else {
                            store.save(patch - RustZpclLayout.USE)
                            Toast.makeText(context, "当前布局没有可用按键，已保留原来的键位。", Toast.LENGTH_LONG).show()
                        }
                    }.onFailure { Toast.makeText(context, "保存失败：" + it.message, Toast.LENGTH_LONG).show() }
                }
            }
        }
        PclPageScroll(modifier) {
            login()
            fields(0)
            if (!valid) PclHint("当前布局没有可用按键，请先在键位编辑器中调整。", theme = PclHintTheme.Blue)
            fields(1)
            fields(2)
            if (!usingZpcl) fields(3)
            fields(4)
        }
        return
    }

    val slide = remember { Animatable(0f) }
    LaunchedEffect(Unit) { slide.animateTo(1f, tween(210)) }
    var closing by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun close(action: () -> Unit = {}) {
        if (closing) return
        closing = true
        scope.launch {
            slide.animateTo(0f, tween(140))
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

    val order = listOf(5, 0, 1, 2, 3, 4)
    GameMenu(
        edition = if (usingZpcl) "Rust · ZPCL 键位" else "Rust · 原生键位",
        sections = order.map { SideEntry(titles[it], icons[it]) },
        page = order.indexOf(page), select = { page = order[it] },
        slide = { slide.value }, dismiss = { leave() }, edit = { game?.let { leave(it.edit) } },
        footer = {
            if (changes.isNotEmpty() || discard != null) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .background(p.color2.copy(alpha = 0.05f)).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val pendingExit = discard
                if (pendingExit != null) {
                    PclText("修改未保存", Modifier.weight(1f), fontSize = 12)
                    PclButton("继续编辑") { discard = null }
                    PclButton("放弃") { close(pendingExit) }
                } else {
                    PclText(if (saving) "正在保存…" else "${changes.size} 项未保存", Modifier.weight(1f), color = p.gray2, fontSize = 12)
                    PclButton("撤销", enabled = !saving) { changes.clear() }
                    PclButton("保存", enabled = !saving, colorState = PclColorState.Highlight) {
                        val patch = changes.toMap()
                        saving = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    check(!usingZpcl || RustZpclLayout.hasBinding(layout)) {
                                        "当前布局没有可用按键，请先在键位编辑器中调整。"
                                    }
                                    store.save(patch)
                                }
                                close {
                                    if (game != null) game.saved()
                                    else Toast.makeText(dialog.context, "已保存，下次启动游戏时生效", Toast.LENGTH_SHORT).show()
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) {
                                saving = false
                                Toast.makeText(dialog.context, "保存失败：${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }
        }
    ) {
        if (usingZpcl && (page == 1 || page == 3)) {
            group("当前使用 ZPCL 键位") {
                PclText("输入方式、摇杆和按键可见性由 ZPCL 布局控制。切回 Rust 原生键位后可在这里设置。")
                PclTextAction("切换到 Rust 原生键位", Modifier.padding(top = 8.dp)) {
                    changes[RustZpclLayout.USE] = false
                }
            }
        }
        when (page) {
            5 -> if (game != null) {
                game.player?.let { player ->
                    Row(Modifier.fillMaxWidth()
                        .background(Color.White, RoundedCornerShape(8.dp))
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
                            PclText(player.substringAfter(" · "), color = p.color1, bold = true, fontSize = 15)
                            PclText(player.substringBefore(" · ") + "账号", color = p.gray2, fontSize = 12)
                        }
                    }
                }
                MenuLogs({ leave(game.log) }, game.copy)
                MenuGroup {
                    MenuAction(if (game.pending) "重启并应用设置" else "重新启动游戏",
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
