/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「设置 → 控制设置」：实体鼠标 / 虚拟鼠标指针 / 虚拟鼠标 / 手势 / 陀螺仪。
 * 卡片顺序、文案与行布局对齐 ZPCL 的 PclSetupControlPage。
 */
package dev.zpcl.nextlab

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ExtraLabelWidth = 140.dp

@Composable
private fun ExtraRow(label: String, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        PclText(label, Modifier.width(ExtraLabelWidth).padding(end = 20.dp))
        Box(Modifier.weight(1f)) { control() }
    }
}

@Composable
private fun ExtraSummary(text: String) {
    PclText(text, Modifier.padding(start = ExtraLabelWidth + 20.dp, top = 2.dp, bottom = 6.dp),
        color = pclPalette.gray2, fontSize = 12)
}

@Composable
private fun ExtraCheck(text: String, checked: Boolean, summary: String = "", enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        PclCheckBox(text, checked, enabled = enabled, onCheckedChange = onChange)
        if (summary.isNotEmpty()) PclText(summary, Modifier.padding(top = 2.dp), color = pclPalette.gray2, fontSize = 12)
    }
}

@Composable
private fun ExtraSlider(label: String, value: Int, range: IntRange, suffix: String = "", enabled: Boolean = true, onChange: (Int) -> Unit) {
    val v = value.coerceIn(range)
    ExtraRow(label) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PclSlider(v.toFloat(), range.first.toFloat()..range.last.toFloat(), 1f, label, Modifier.weight(1f), enabled = enabled) {
                onChange(it.toInt().coerceIn(range))
            }
            PclText("$v$suffix", Modifier.width(62.dp).padding(start = 12.dp), color = if (enabled) null else pclPalette.gray2)
        }
    }
}

@Composable
private fun <T> ExtraCombo(label: String, items: List<T>, selected: T, labelOf: (T) -> String, onSelect: (T) -> Unit) {
    ExtraRow(label) { PclDownloadComboBox(selected, items, labelOf, Modifier.fillMaxWidth(), enabled = true, onSelect = onSelect) }
}

@Composable
private fun ControlCard(title: String, content: @Composable () -> Unit) {
    PclCard(title = title, modifier = Modifier.fillMaxWidth()) { Column { content() } }
}

@Composable
internal fun SetupControlPage() {
    val context = LocalContext.current
    var s by remember { mutableStateOf(ControlSetup.read(context)) }
    fun update(f: (ControlSetup) -> ControlSetup) { s = f(s); ControlSetup.write(context, s) }
    val gyroReady = remember { GameGyro.available(context) }

    PclHint("快捷栏支持 Java 版和 Rust 版的 ZPCL 键位。游戏内可在悬浮菜单中即时调整。", theme = PclHintTheme.Blue)

    // ---- 实体鼠标
    ControlCard("实体鼠标") {
        ExtraCheck("实体鼠标控制", s.physicalMouse,
            "将鼠标移动、按键和滚轮直接发送给游戏。转视角时隐藏指针，在游戏菜单中使用自定义指针。") { v -> update { it.copy(physicalMouse = v) } }
        Spacer(Modifier.height(8.dp))
        ImeKeyRow(s.imeKey) { code -> update { it.copy(imeKey = code) } }
        Spacer(Modifier.height(6.dp))
        PclHint(
            "绑定后，游戏内按下该按键即可呼出输入法。若设备把实体鼠标右键识别为“返回”、中键识别为“回到桌面”，" +
                "可进入系统设置 > 开发者选项开启“禁用权限监控”，大概率能解决。",
            theme = PclHintTheme.Blue,
        )
    }

    // ---- 虚拟鼠标指针
    ControlCard("虚拟鼠标指针") {
        ExtraSlider("虚拟鼠标大小（Dp）", s.mouseSize, 5..50) { v -> update { it.copy(mouseSize = v) } }
        Spacer(Modifier.height(4.dp))
        PclHint(
            "单个指针支持 ANI 动画、CUR 和普通图片。整套安装可选 ZIP 或含安装 INI / INF 的文件夹，未指定的指针保持不变。",
            theme = PclHintTheme.Blue,
        )
        Spacer(Modifier.height(8.dp))
        PointerSettings()
    }

    // ---- 虚拟鼠标
    ControlCard("虚拟鼠标") {
        ExtraCheck("隐藏虚拟鼠标", s.hideMouse,
            "一些场景下您可能希望隐藏虚拟鼠标；该设置不会影响实体鼠标控制、滑动控制。") { v -> update { it.copy(hideMouse = v) } }
        ExtraCheck("触控板式操作", s.trackpadClick,
            "点击屏幕视为鼠标左键，长按视为长按左键操作；该设置不会影响实体鼠标控制、点击控制。") { v -> update { it.copy(trackpadClick = v) } }
        Spacer(Modifier.height(6.dp))
        ExtraCombo("虚拟鼠标控制模式", MouseControlMode.entries.toList(), s.mouseMode, { it.label }) { v -> update { it.copy(mouseMode = v) } }
        ExtraSummary("选择虚拟鼠标的操作方式：滑动屏幕移动光标，或点击屏幕指定位置。")
        ExtraSlider("虚拟鼠标灵敏度", s.cursorSensitivity, 25..300, "%") { v -> update { it.copy(cursorSensitivity = v) } }
        ExtraSlider("抓获鼠标滑动灵敏度", s.captureSensitivity, 25..300, "%") { v -> update { it.copy(captureSensitivity = v) } }
        ExtraSlider("虚拟鼠标长按触发的延迟", s.mouseLongPressDelay, 100..1000, " ms") { v -> update { it.copy(mouseLongPressDelay = v) } }
    }

    // ---- 手势
    ControlCard("手势") {
        ExtraCheck("手势控制", s.gesture,
            "支持通过点击、长按以及双指滑动滚动等手势在游戏中进行交互，类似基岩版。") { v -> update { it.copy(gesture = v) } }
        Spacer(Modifier.height(6.dp))
        ExtraCombo("点击触发的操作类型", GestureAction.entries.toList(), s.gestureTap, { it.label }) { v -> update { it.copy(gestureTap = v) } }
        ExtraSummary("选择在轻触屏幕时应触发的鼠标按键操作。")
        ExtraCombo("长按触发的操作类型", GestureAction.entries.toList(), s.gestureLongPress, { it.label }) { v -> update { it.copy(gestureLongPress = v) } }
        ExtraSummary("选择在长按屏幕时应触发的鼠标按键操作。")
        ExtraSlider("手势长按触发的延迟", s.gestureLongPressDelay, 100..1000, " ms") { v -> update { it.copy(gestureLongPressDelay = v) } }
    }

    ControlCard("快捷栏") {
        HotbarFields(s.hotbar) { next -> update { it.copy(hotbar = next) } }
        PclText("自动定位跟随游戏界面比例。若触摸位置有偏差，可改用自定义宽高。", color = pclPalette.gray2, fontSize = 12)
    }

    // ---- 陀螺仪
    ControlCard("陀螺仪") {
        ExtraCheck("陀螺仪控制", s.gyro, "在游戏中通过转动设备来控制视角。", enabled = gyroReady) { v -> update { it.copy(gyro = v) } }
        if (!gyroReady) {
            Spacer(Modifier.height(6.dp))
            PclHint("未在当前设备上检测到陀螺仪，本项设置不会生效。", theme = PclHintTheme.Red)
        }
        val on = gyroReady && s.gyro
        Spacer(Modifier.height(6.dp))
        ExtraSlider("陀螺仪控制灵敏度", s.gyroSensitivity, 25..300, "%", enabled = on) { v -> update { it.copy(gyroSensitivity = v) } }
        ExtraSlider("采样间隔（越小越快）", s.gyroSampleRate, 5..50, " ms", enabled = on) { v -> update { it.copy(gyroSampleRate = v) } }
        ExtraCheck("陀螺仪数值平滑", s.gyroSmoothing, "平滑陀螺仪监测到的数值，减少抖动，但会增加延迟。", enabled = on) { v ->
            update { it.copy(gyroSmoothing = v) }
        }
        ExtraSlider("平滑处理窗口大小", s.gyroSmoothingWindow, 2..10, enabled = on && s.gyroSmoothing) { v ->
            update { it.copy(gyroSmoothingWindow = v) }
        }
        ExtraCheck("反转 X 轴", s.gyroInvertX, "启用后，左右转动设备会反向控制视角。", enabled = on) { v -> update { it.copy(gyroInvertX = v) } }
        ExtraCheck("反转 Y 轴", s.gyroInvertY, "启用后，上下转动设备会反向控制视角。", enabled = on) { v -> update { it.copy(gyroInvertY = v) } }
    }
}

/** 「呼出输入法按键」：点一下进入捕获，按下的下一个实体键就是绑定键；15 秒没按自动退出。 */
@Composable
private fun ImeKeyRow(code: Int, onBind: (Int) -> Unit) {
    var capturing by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    if (capturing) {
        LaunchedEffect(Unit) {
            runCatching { focus.requestFocus() }
            delay(15_000)
            capturing = false
        }
    }
    ExtraRow("呼出输入法按键") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PclButton(
                when {
                    capturing -> "请按下要绑定的按键…"
                    code == 0 -> "点击绑定按键"
                    else -> "已绑定按键：${ControlSetup.keyName(code)}"
                },
                colorState = if (capturing) PclColorState.Highlight else PclColorState.Normal,
            ) { capturing = !capturing }
            if (code != 0 && !capturing) {
                Spacer(Modifier.width(8.dp))
                PclButton("清除", colorState = PclColorState.Red) { onBind(0) }
            }
            // 捕获实体按键用的不可见焦点
            Box(
                Modifier.size(1.dp).focusRequester(focus)
                    .onPreviewKeyEvent { ev ->
                        if (!capturing) return@onPreviewKeyEvent false
                        if (ev.type == KeyEventType.KeyDown) {
                            val k = ev.nativeKeyEvent.keyCode
                            capturing = false
                            // 返回键用来取消，不能被绑走
                            if (k != android.view.KeyEvent.KEYCODE_BACK) onBind(k)
                        }
                        true
                    }
                    .focusable(),
            )
        }
    }
}

/** 虚拟指针的整包安装和逐项预览。 */
@Composable
private fun PointerSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var installing by remember { mutableStateOf(false) }
    var ini by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    var pending by remember { mutableStateOf<Pair<PointerSource, PointerResult.Choose>?>(null) }
    var error by remember { mutableStateOf("") }
    fun install(pack: PointerSource, selection: PointerSelection? = null, needsFolder: () -> Unit = {}) {
        installing = true
        error = ""
        scope.launch {
            try {
                when (val result = withContext(Dispatchers.IO) { PointerFiles.open(context, pack, selection) }) {
                    PointerResult.NeedsFolder -> needsFolder()
                    is PointerResult.Choose -> pending = pack to result
                    is PointerResult.Installed -> {
                        pending = null
                        version++
                        PclToastHost.push("已安装 ${result.count} 种指针。", PclToastTheme.Green)
                    }
                }
            } catch (e: Exception) {
                error = e.message ?: "无法安装指针包。"
                if (pending == null) PclToastHost.push(error, PclToastTheme.Red)
            } finally { installing = false }
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val config = ini
        ini = null
        if (tree != null) install(PointerSource(tree, folder = true, ini = config))
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) install(PointerSource(uri)) {
            ini = uri
            folder.launch(uri)
        }
    }
    pending?.let { (pack, prompt) ->
        PointerChoiceDialog(prompt, installing, error, { pending = null }) { install(pack, it) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PclButton(if (installing) "正在安装…" else "安装指针包", enabled = !installing) {
            picker.launch(arrayOf("*/*"))
        }
        PclButton("选择文件夹", enabled = !installing) { ini = null; folder.launch(null) }
    }
    PclText("支持 ZIP、INI、INF。未找到安装配置时，可逐项选择 CUR 或 ANI。", fontSize = 12, color = pclPalette.gray2)
    CursorKind.entries.forEach { PointerRow(it, version, installing) }
}

@Composable
private fun PointerChoiceDialog(
    prompt: PointerResult.Choose, busy: Boolean, error: String,
    dismiss: () -> Unit, apply: (PointerSelection) -> Unit
) {
    val choices = prompt.choices
    var config by remember(choices) { mutableStateOf("") }
    val selected = remember(choices) { androidx.compose.runtime.mutableStateMapOf<CursorKind, String>() }
    val files = remember(choices) { listOf("") + choices.cursors }
    PclMsgDialog("选择指针", onDismiss = dismiss, cancelable = !busy, maxWidth = 490.dp,
        buttons = { msg ->
            val count = selected.size
            val label = when {
                busy -> "正在安装…"
                config.isNotEmpty() || count == 0 -> "安装"
                else -> "安装 $count 项"
            }
            PclMsgButton(label, PclColorState.Highlight, enabled = !busy && (config.isNotEmpty() || count > 0)) {
                apply(if (config.isEmpty()) PointerSelection.Manual(selected.toMap()) else PointerSelection.Config(config))
            }
            PclMsgButton("取消", enabled = !busy) { msg.close() }
        }) {
        PclMsgText(prompt.reason)
        if (error.isNotBlank()) PclMsgText(error, color = pclPalette.redDark)
        if (choices.configs.isNotEmpty()) {
            ExtraRow("安装配置") {
                PclDownloadComboBox(config, listOf("") + choices.configs, { it.ifEmpty { "手动分配" } },
                    Modifier.fillMaxWidth(), enabled = !busy) { config = it }
            }
        }
        if (config.isEmpty()) {
            CursorKind.entries.forEach { kind ->
                ExtraRow(kind.label) {
                    PclDownloadComboBox(selected[kind].orEmpty(), files, { it.ifEmpty { "保持原样" } },
                        Modifier.fillMaxWidth(), enabled = !busy) { path ->
                        if (path.isEmpty()) selected.remove(kind) else selected[kind] = path
                    }
                }
            }
        }
    }
}

@Composable
private fun PointerRow(kind: CursorKind, packVersion: Int, installing: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val file = remember(kind) { kind.file(context) }
    var version by remember { mutableIntStateOf(0) }
    val targetPx = with(LocalDensity.current) { 28.dp.roundToPx() }
    val track by androidx.compose.runtime.produceState<CursorTrack<PointerFrame>?>(null, file, version, packVersion, targetPx) {
        value = withContext(Dispatchers.IO) { runCatching { PointerFiles.load(file, kind, targetPx) }.getOrNull() }
    }
    val custom = track
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                withContext(Dispatchers.IO) { PointerFiles.single(context, uri, kind) }
                version++
                PclToastHost.push("「${kind.label}」指针已更换。", PclToastTheme.Green)
            } catch (e: Exception) {
                PclToastHost.push(e.message ?: "指针导入失败。", PclToastTheme.Red)
            }
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) {
            if (custom != null) {
                var step by remember(custom) { mutableIntStateOf(0) }
                LaunchedEffect(custom) {
                    val start = android.os.SystemClock.uptimeMillis()
                    while (custom.sequence.size > 1) {
                        val elapsed = android.os.SystemClock.uptimeMillis() - start
                        step = custom.step(elapsed)
                        delay(custom.remaining(elapsed))
                    }
                }
                val frame = custom.frames[custom.sequence[step]].bitmap
                Image(frame.asImageBitmap(), null, Modifier.size(28.dp), contentScale = ContentScale.Fit,
                    filterQuality = if (targetPx < maxOf(frame.width, frame.height)) FilterQuality.Medium else FilterQuality.None)
            }
            else Image(painterResource(kind.icon), null, Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            PclText("虚拟鼠标指针（${kind.label}）", fontSize = 13)
            PclText(kind.desc + (if (custom != null && custom.sequence.size > 1) " · 动态指针" else if (custom != null) " · 自定义指针" else " · 启动器自带图标"), color = pclPalette.gray2, fontSize = 12)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PclButton("更换指针", enabled = !installing) { picker.launch(arrayOf("*/*")) }
            if (custom != null) PclButton("重置", enabled = !installing, colorState = PclColorState.Red) {
                file.delete(); version++
                PclToastHost.push("「${kind.label}」已恢复自带图标。", PclToastTheme.Blue)
            }
        }
    }
}
