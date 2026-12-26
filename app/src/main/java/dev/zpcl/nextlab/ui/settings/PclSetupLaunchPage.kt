/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「设置 → 启动」：启动选项、渲染器、内存分配、Java 列表与高级选项。
 * 所有控件直接读写 LaunchSettings / JavaRuntimes，修改后立即保存，下次启动游戏生效。
 */
package dev.zpcl.nextlab

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zpcl.nextlab.pcltheme.PclDimens
import dev.zpcl.nextlab.pcltheme.PclEase
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclHairline
import dev.zpcl.nextlab.pcltheme.pclPalette
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun SetupLaunchPage(actions: DeskActions, activeId: String? = null) {
    val context = LocalContext.current
    var o by remember { mutableStateOf(LaunchSettings.read(context)) }
    var notice by remember { mutableStateOf<String?>(null) }
    fun update(next: LaunchOptions) { o = next; LaunchSettings.write(context, next) }
    val nativeDir = remember { File(context.applicationInfo.nativeLibraryDir) }

    LaunchCard("启动选项") {
        LabeledRow("默认版本隔离") {
            PclDownloadComboBox(o.isolation, listOf(true, false), { if (it) "开启版本隔离" else "关闭版本隔离" },
                Modifier.fillMaxWidth()) { update(o.copy(isolation = it)) }
        }
        LabeledRow("自定义信息") {
            PclInlineField(o.customInfo, "显示在游戏左下角的版本类型", Modifier.fillMaxWidth()) {
                update(o.copy(customInfo = it.take(32)))
            }
        }
        PclCheckBox("不检查游戏完整性（跳过文件校验，启动更快）", o.skipCheck) { update(o.copy(skipCheck = it)) }
        PclCheckBox("游戏页面全屏化", o.fullscreen) { update(o.copy(fullscreen = it)) }
        PclCheckBox("使用 SurfaceView 渲染", true, enabled = false) {}
        PclCheckBox("持续性能模式", o.sustainedPerformance) { update(o.copy(sustainedPerformance = it)) }
        PclText("游戏画面始终由 SurfaceView 绘制，该项固定开启。", color = pclPalette.gray2, fontSize = 12)
    }

    LaunchCard("渲染器") {
        LabeledRow("渲染器") {
            PclDownloadComboBox(o.renderer, Renderer.entries.toList(),
                { r -> if (r.unavailableReason(nativeDir) == null) r.label else "${r.label}（暂不可用）" },
                Modifier.fillMaxWidth()) { r ->
                val reason = r.unavailableReason(nativeDir)
                if (reason != null) notice = reason
                else { notice = null; update(o.copy(renderer = r)) }
            }
        }
        when (o.renderer) {
            Renderer.KOPPER_ZINK -> PclText("使用系统 Vulkan 驱动，需设备支持 Vulkan。", color = pclPalette.gray2, fontSize = 12)
            Renderer.VIRGL -> PclText("通过本地 VirGL 服务渲染，需支持 OpenGL ES 3。", color = pclPalette.gray2, fontSize = 12)
            Renderer.FREEDRENO, Renderer.PANFROST -> PclText("需要对应 GPU 和内核驱动支持，部分设备会限制直接访问。", color = pclPalette.gray2, fontSize = 12)
            else -> Unit
        }
        if (o.renderer == Renderer.MOBILEGLUES) {
            PclCheckBox("MobileGlues 使用 OpenGL 4.0（需要 Minecraft 1.17 或更高版本）", o.mobileGluesGl40) {
                update(o.copy(mobileGluesGl40 = it))
            }
        }
        notice?.let { PclText(it, color = pclPalette.redDark, fontSize = 12) }
        LabeledRow("Vulkan 驱动") {
            if (o.renderer == Renderer.KOPPER_ZINK) PclText("系统驱动")
            else PclDownloadComboBox(o.vulkanDriver, VulkanDriver.entries.toList(), { it.label }, Modifier.fillMaxWidth()) {
                update(o.copy(vulkanDriver = it))
            }
        }
        LabeledRow("图形 API") {
            PclDownloadComboBox(o.graphicsApi, GraphicsApi.entries.toList(), { it.label }, Modifier.fillMaxWidth()) {
                update(o.copy(graphicsApi = it))
            }
        }
        LabeledRow("分辨率规则") {
            PclDownloadComboBox(o.resolutionRule, ResolutionRule.entries.toList(), { it.label }, Modifier.fillMaxWidth()) {
                update(o.copy(resolutionRule = it))
            }
        }
        LabeledRow("分辨率（%）") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PclSlider(o.resolutionPercent.toFloat(), 25f..100f, step = 5f, label = "分辨率百分比",
                    enabled = o.resolutionRule == ResolutionRule.SCREEN_PERCENT, modifier = Modifier.weight(1f)) {
                    update(o.copy(resolutionPercent = it.roundToInt()))
                }
                PclText("${if (o.resolutionRule == ResolutionRule.NATIVE) 100 else o.resolutionPercent}%",
                    Modifier.width(48.dp).padding(start = 10.dp))
            }
        }
        PclCheckBox("着色器日志输出（调试用）", o.shaderLog) { update(o.copy(shaderLog = it)) }
        PclCheckBox("Zink 垂直同步", o.zinkVsync) { update(o.copy(zinkVsync = it)) }
        PclCheckBox("使用系统 Vulkan 驱动（Zink）", o.systemVulkan) { update(o.copy(systemVulkan = it)) }
        LabeledRow("音频缓冲") {
            PclDownloadComboBox(o.audio, AudioBuffer.entries.toList(), { it.label }, Modifier.fillMaxWidth()) {
                update(o.copy(audio = it))
            }
        }
        PclText("Vulkan 驱动与 Zink 相关选项仅对 Zink 类渲染器生效；本版随包的是 GL4ES、Krypton Wrapper、MobileGlues 与 MobileGL。",
            color = pclPalette.gray2, fontSize = 12)
    }

    MemoryCard(o) { update(it) }
    JavaListCard()

    PclCard(title = "高级选项", modifier = Modifier.fillMaxWidth(), collapsible = true, initiallyCollapsed = true) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LabeledRow("JVM 参数") {
                PclInlineField(o.jvmArgs, "例如 -XX:+UseG1GC", Modifier.fillMaxWidth()) { update(o.copy(jvmArgs = it.take(1024))) }
            }
            LabeledRow("游戏参数") {
                PclInlineField(o.gameArgs, "追加在游戏参数末尾", Modifier.fillMaxWidth()) { update(o.copy(gameArgs = it.take(1024))) }
            }
            PclText("空格分隔，含空格的值请加英文双引号。-Xmx / -Xms 与 -Djava.library.path 由启动器管理，会被忽略。",
                color = pclPalette.gray2, fontSize = 12)
        }
    }

    // PageSetupLaunch：MyExtraTextButton「版本独立设置」，有当前版本时直达其设置页，否则去版本选择。
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        PclExtraTextButton("版本独立设置", PclIcons.arrowRight, logoScale = 0.9f) {
            if (activeId != null) actions.openVersionSettings(activeId) else actions.navigate(Tab.INSTANCES)
        }
    }
    PclHintBand("以上设置项均直接读写启动器的真实配置，修改后立即保存并生效。")
}

@Composable
private fun MemoryCard(o: LaunchOptions, onChange: (LaunchOptions) -> Unit) {
    val context = LocalContext.current
    var memoryInfo by remember(context) { mutableStateOf<LaunchSettings.Ram?>(null) }
    LaunchedEffect(context) {
        while (true) {
            memoryInfo = withContext(Dispatchers.IO) { LaunchSettings.ram(context) }
            kotlinx.coroutines.delay(2000)
        }
    }
    val ram = memoryInfo
    if (ram == null) {
        LaunchCard("内存分配") { PclText("正在读取设备内存…", fontSize = 12) }
        return
    }
    val max = LaunchSettings.maxMemory(ram)
    val game = if (o.autoMemory) LaunchSettings.autoMemory(ram) else o.memoryMiB.coerceIn(LaunchSettings.MIN_MEMORY, max)
    val p = pclPalette
    LaunchCard("内存分配") {
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            PclRadioBox("自动配置", o.autoMemory) { onChange(o.copy(autoMemory = true)) }
            PclRadioBox("自定义", !o.autoMemory) { onChange(o.copy(autoMemory = false, memoryMiB = game)) }
        }
        PclSlider(game.toFloat(), LaunchSettings.MIN_MEMORY.toFloat()..max.toFloat(), step = 128f, label = "游戏内存",
            enabled = !o.autoMemory, modifier = Modifier.fillMaxWidth()) {
            onChange(o.copy(memoryMiB = it.roundToInt()))
        }
        PclRamDisplay(ram, game, auto = o.autoMemory)
        if ((ram.usedMiB + game).toFloat() / ram.totalMiB > 1f) {
            PclText("当前可用内存不足以分配这么多，游戏可能被系统结束。", color = p.redDark, fontSize = 12)
        }
        PclText("版本若在「版本选择 → 设置」里填了独立内存（非 0），则以版本设置为准。", color = p.gray2, fontSize = 12)
    }
}

/** PanRamDisplay：已用（color3→color2 渐变）/ 游戏（color3 @ 0.5）/ 空闲（color6 @ 0.7），4dp 高；下方两组标签。 */
@Composable
internal fun PclRamDisplay(ram: LaunchSettings.Ram, game: Int, auto: Boolean) = Column(Modifier.fillMaxWidth()) {
    val p = pclPalette
        // PanRamDisplay：已用（color3→color2 渐变）/ 游戏（color3 @ 0.5）/ 空闲（color6 @ 0.7），4dp 高。
        val used = (ram.usedMiB.toFloat() / ram.totalMiB).coerceIn(0f, 1f)
        val alloc = (game.toFloat() / ram.totalMiB).coerceIn(0f, 1f - used)
        Spacer(Modifier.height(5.dp))
        Spacer(Modifier.fillMaxWidth().height(4.dp)
            .semantics { contentDescription = "已使用 ${gib(ram.usedMiB)} GB，游戏分配 ${gib(game)} GB" }
            .drawBehind {
                val uw = size.width * used
                drawRect(p.color6.copy(alpha = 0.7f))
                if (uw > 0f) drawRect(Brush.horizontalGradient(listOf(p.color3, p.color2), 0f, uw), size = Size(uw, size.height))
                drawRect(p.color3.copy(alpha = 0.5f), topLeft = Offset(uw, 0f), size = Size(size.width * alloc, size.height))
            })
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                PclText("已使用内存", color = p.color1.copy(alpha = 0.7f), fontSize = 11)
                PclText("${gib(ram.usedMiB)} GB / ${gib(ram.totalMiB)} GB", fontSize = 16)
            }
            Column(horizontalAlignment = Alignment.End) {
                PclText("游戏分配", color = p.color1.copy(alpha = 0.7f), fontSize = 11)
                PclText(if (auto) "自动（约 ${gib(game)} GB）" else "${gib(game)} GB", fontSize = 16)
            }
        }
    }

internal fun gib(mib: Int) = String.format(Locale.ROOT, "%.2f", mib / 1024f).trimEnd('0').trimEnd('.').let {
    if ('.' in it) it else "$it.0"
}

@Composable
private fun JavaListCard() {
    val context = LocalContext.current
    var auto by remember { mutableStateOf(JavaRuntimes.autoPick(context)) }
    var selected by remember { mutableStateOf(JavaRuntimes.selected(context)) }
    var list by remember { mutableStateOf<List<JavaEntry>?>(null) }
    LaunchedEffect(Unit) { list = withContext(Dispatchers.IO) { JavaRuntimes.scan(context) } }
    LaunchCard("Java 列表") {
        PclCheckBox("自动选择合适的 Java 环境", auto) { auto = it; JavaRuntimes.setAutoPick(context, it) }
        val entries = list.orEmpty().filter { it.compatible && it.versionString != null }
        LabeledRow("Java 环境") {
            when {
                list == null -> PclText("正在扫描…", color = pclPalette.gray2)
                entries.isEmpty() -> PclText("没有可用的 Java，请到「设置 → Java」导入或解压。", color = pclPalette.redDark)
                else -> {
                    val current = entries.firstOrNull { it.name == selected } ?: entries.first()
                    PclDownloadComboBox(current, entries, { "${it.name} (Java ${it.versionString}) · ${it.arch ?: "未知架构"}" },
                        Modifier.fillMaxWidth(), enabled = !auto && entries.size > 1) {
                        selected = it.name; JavaRuntimes.select(context, it.name)
                    }
                }
            }
        }
        if (auto) PclText("自动选择时按游戏要求的 Java 大版本挑选。", color = pclPalette.gray2, fontSize = 12)
    }
}

@Composable
internal fun LaunchCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    PclCard(title = title, modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
internal fun LabeledRow(label: String, field: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (maxWidth < 290.dp * fontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { PclText(label); field() }
        } else {
            Row(Modifier.heightIn(min = 30.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PclText(label, Modifier.width(110.dp * fontScale))
                Box(Modifier.weight(1f)) { field() }
            }
        }
    }
}

/** MyTextBox 经典样式：半透明白底、1px 描边、圆角 3。 */
@Composable
internal fun PclInlineField(value: String, hint: String, modifier: Modifier = Modifier, singleLine: Boolean = true,
    onChange: (String) -> Unit) {
    val p = pclPalette
    val shape = RoundedCornerShape(3.dp)
    Box(modifier.heightIn(min = 28.dp).clip(shape).background(p.halfWhite).border(pclHairline(), p.color3, shape)
        .padding(horizontal = 8.dp, vertical = 4.dp), contentAlignment = Alignment.CenterStart) {
        BasicTextField(value = value, onValueChange = onChange, singleLine = singleLine, minLines = 1, maxLines = if (singleLine) 1 else 6,
            textStyle = PclTextStyle.base(p).copy(fontSize = 13.sp), cursorBrush = SolidColor(p.color3),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
            decorationBox = { inner -> Box { if (value.isEmpty()) PclText(hint, color = p.gray4, fontSize = 13); inner() } })
    }
}

/*
 * PclSlider 与内存卡的外观移植自 ZPCL Launcher 的 PclControls.kt / PclSetupPages.kt
 * （GPL-3.0-or-later；Copyright (C) 2025 MovTery and contributors，ZPCL 修改部分 (C) 2026 ZPCL 作者）。
 * MySlider：1dp 底轨（bg0 @ 0.3）、2dp 已走过段（主题色 color2）、10dp 圆点（bg0 填充 + 1.2dp 描边）；
 * 按下时圆点 40ms 放大到 1.3，松开 200ms 回弹（MySlider.xaml.vb:87/:103）。按 [step] 吸附。
 */
@Composable
internal fun PclSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onChange: (Float) -> Unit,
) {
    val p = pclPalette
    val span = (range.endInclusive - range.start).coerceAtLeast(0.0001f)
    val fraction = ((value - range.start) / span).coerceIn(0f, 1f)
    val latest by rememberUpdatedState(onChange)
    val current by rememberUpdatedState(value)
    var pressed by remember { mutableStateOf(false) }
    val dotScale = animateFloatAsState(if (pressed) 1.3f else 1f,
        tween(if (pressed) 40 else 200, easing = PclEase.outFluent), label = "pclSliderDot")
    fun snap(x: Float, width: Float): Float {
        val raw = range.start + (x / width).coerceIn(0f, 1f) * span
        return (range.start + ((raw - range.start) / step).roundToInt() * step).coerceIn(range.start, range.endInclusive)
    }
    fun emit(v: Float) { if (v != current) latest(v) }
    val active = if (enabled) p.color2 else p.gray4
    Spacer(modifier.fillMaxWidth().height(16.dp)
        .semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(value, range)
            if (enabled) setProgress { emit(snap((it - range.start) / span, 1f)); true }
        }
        .padding(horizontal = 8.dp)
        .then(if (!enabled) Modifier else Modifier
            .pointerInput(range, step) {
                detectTapGestures(onPress = {
                    pressed = true; emit(snap(it.x, size.width.toFloat()))
                    tryAwaitRelease(); pressed = false
                })
            }
            .pointerInput(range, step) {
                detectHorizontalDragGestures(onDragStart = { pressed = true }, onDragEnd = { pressed = false },
                    onDragCancel = { pressed = false }) { change, _ ->
                    change.consume(); emit(snap(change.position.x, size.width.toFloat()))
                }
            })
        .drawBehind {
            val cy = size.height / 2f
            val x = size.width * fraction
            drawLine(p.bg0.copy(alpha = 0.3f), Offset(0f, cy), Offset(size.width, cy), 1.dp.toPx())
            drawLine(active, Offset(0f, cy), Offset(x, cy), 2.dp.toPx())
            val dot = 5.dp.toPx() * dotScale.value
            drawCircle(p.bg0, dot, Offset(x, cy))
            drawCircle(active, dot, Offset(x, cy), style = Stroke(1.2.dp.toPx()))
        })
}
