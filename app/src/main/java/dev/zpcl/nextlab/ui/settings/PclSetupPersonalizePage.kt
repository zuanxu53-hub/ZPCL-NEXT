/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「设置 → 个性化」：卡片顺序、文案与行布局对齐 ZPCL 的 PageSetupUI 移植版。
 */
package dev.zpcl.nextlab

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.PclPalettes
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PersonalLabelWidth = 140.dp
private val HintTop = Modifier.padding(top = 8.dp)

/** ZPCL `SetupRow`：140dp 标签（含 20dp 右距）+ 占满剩余宽度的控件。 */
@Composable
private fun SetupRow(label: String, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        PclText(label, Modifier.width(PersonalLabelWidth).padding(end = 20.dp))
        Box(Modifier.weight(1f)) { control() }
    }
}

/** ZPCL `SettingSliderRow`：滑杆 + 右侧 48dp 灰色数值。 */
@Composable
private fun SettingSliderRow(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    SetupRow(label) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PclSlider(value.toFloat(), range.first.toFloat()..range.last.toFloat(), 1f, label, Modifier.weight(1f)) {
                onChange(it.toInt())
            }
            PclText("$value", Modifier.width(48.dp).padding(start = 12.dp), color = pclPalette.gray2, fontSize = 12)
        }
    }
}

/** ZPCL `ThemeSliderRow`：92dp 标签，数值（主题色）在滑杆左上方。 */
@Composable
private fun ThemeSliderRow(label: String, value: Int, range: IntRange, unit: String, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        PclText(label, Modifier.width(92.dp))
        Column(Modifier.weight(1f)) {
            PclText("$value$unit", Modifier.padding(start = 2.dp), color = pclPalette.color2, fontSize = 12)
            PclSlider(value.toFloat(), range.first.toFloat()..range.last.toFloat(), 1f, label, Modifier.fillMaxWidth()) {
                onChange(it.toInt())
            }
        }
    }
}

@Composable
private fun PersonalCard(title: String, content: @Composable () -> Unit) {
    PclCard(title = title, modifier = Modifier.fillMaxWidth()) { Column { content() } }
}

@Composable
internal fun SetupPersonalizePage(state: DeskState, actions: DeskActions) {
    PersonalThemeCard()
    PersonalBasicCard(state.uiScale, state.homePanelOnRight, actions::setUiScale, actions::setHomePanelOnRight)
    PersonalBackgroundCard()
    PersonalMusicCard(actions)
    PersonalTitleCard()
    PersonalHomeCard()
    PersonalHiddenCard()
}

/** 主题：一行单选（无色点），选中「自定义」后展开四条滑杆。 */
@Composable
private fun PersonalThemeCard() {
    PersonalCard("主题") {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PclPalettes.builtInThemes.forEachIndexed { i, entry ->
                PclRadioBox(text = entry.name, checked = PclPersonalize.themeIndex == i) { PclPersonalize.setTheme(i) }
            }
            PclRadioBox(text = "自定义", checked = PclPersonalize.themeIndex < 0) {
                PclPersonalize.setCustom(PclPersonalize.customHue, PclPersonalize.customSat,
                    PclPersonalize.customLight, PclPersonalize.customDelta)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (PclPersonalize.themeIndex < 0) {
            val p = PclPersonalize
            ThemeSliderRow("色调", p.customHue, 0..360, "°") { p.setCustom(it, p.customSat, p.customLight, p.customDelta) }
            ThemeSliderRow("饱和度", p.customSat, 0..100, "%") { p.setCustom(p.customHue, it, p.customLight, p.customDelta) }
            ThemeSliderRow("亮度", p.customLight, -20..20, "") { p.setCustom(p.customHue, p.customSat, it, p.customDelta) }
            ThemeSliderRow("色调渐变", p.customDelta, -90..90, "°") { p.setCustom(p.customHue, p.customSat, p.customLight, it) }
            Spacer(Modifier.height(6.dp))
        }
        PclHint("点选即可切换，切换立即生效并会保存。", theme = PclHintTheme.Blue)
    }
}

@Composable
private fun PersonalBasicCard(
    uiScale: PclUiScale,
    homePanelOnRight: Boolean,
    onScaleChange: (PclUiScale) -> Unit,
    onHomePanelChange: (Boolean) -> Unit,
) {
    PersonalCard("基础") {
        SetupRow("界面缩放") {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PclUiScale.entries.forEach { preset ->
                    PclRadioBox(text = preset.label, checked = uiScale == preset) { onScaleChange(preset) }
                }
            }
        }
        PclHint(
            "「界面缩放」是照着 PCL 在 Windows 显示缩放下的行为做的：整个界面（字号、控件、间距）一起等比放大，" +
                "不会像系统「字体大小」那样只放大文字、把固定高的容器撑破。\n" +
                "「自动」= 固定 75%，不再按窗口尺寸算，所以不同机器上界面大小一致；想更紧凑选 50%，嫌字小就往上加。",
            theme = PclHintTheme.Blue,
        )
        SetupRow("启动面板位置") {
            Row(
                Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PclRadioBox(text = "左侧", checked = !homePanelOnRight) { onHomePanelChange(false) }
                PclRadioBox(text = "右侧", checked = homePanelOnRight) { onHomePanelChange(true) }
            }
        }
        PclHint(
            "下面几张卡（背景图片 / 背景音乐 / 标题栏 / 主页 / 功能隐藏）都是真的在生效；" +
                "深色模式、语言、动画这类系统外观设置请到系统设置里改。",
            theme = PclHintTheme.Blue,
        )
    }
}
@Composable
private fun PersonalBackgroundCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val err = withContext(Dispatchers.IO) {
                PclPersonalize.importImage(context, uri, PclPersonalize.bgFile(context))
            }
            busy = false
            if (err == null) {
                PclPersonalize.backgroundChanged()
                PclToastHost.push("背景图片已设置。", PclToastTheme.Green)
            } else {
                PclToastHost.push("背景图片导入失败，换个图片格式试试。", PclToastTheme.Red)
            }
        }
    }
    PersonalCard("背景图片") {
        SetupRow("自适应方式") {
            PclDownloadComboBox(PclPersonalize.bgFill, PclBgFill.entries.toList(), { it.label },
                Modifier.fillMaxWidth()) { PclPersonalize.setFill(it) }
        }
        SettingSliderRow("不透明度", PclPersonalize.bgOpacity.toInt(), 20..100) { PclPersonalize.setOpacity(it.toFloat()) }
        SettingSliderRow("背景模糊", PclPersonalize.bgBlur.toInt(), 0..40) { PclPersonalize.setBlur(it.toFloat()) }
        Spacer(Modifier.height(6.dp))
        PclCheckBox("叠加彩色背景", PclPersonalize.bgTint) { PclPersonalize.setTint(it) }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
            PclButton(if (busy) "正在导入…" else "导入背景", enabled = !busy, colorState = PclColorState.Highlight) {
                picker.launch(arrayOf("image/*"))
            }
            PclButton("清除背景", enabled = !busy, colorState = PclColorState.Red) {
                PclPersonalize.clearBackground(context)
                PclToastHost.push("背景已清除。", PclToastTheme.Green)
            }
        }
        PclHint(
            "PCL 的做法是往 PCL/Background 文件夹里丢图片；Android 上换成「导入背景」，" +
                "图片会被复制进启动器的私有目录，之后按「自适应方式」铺开。\n" +
                "「背景模糊」在 Android 12 及以上用系统实时模糊，更早的系统用缩放近似。\n" +
                "「叠加彩色背景」关闭时改用 PCL 的纯色底。「清除背景」会删除导入的图片，重启后不会再回来。",
            HintTop, PclHintTheme.Blue,
        )
    }
}

@Composable
private fun PersonalMusicCard(actions: DeskActions) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val count = withContext(Dispatchers.IO) { PclMusic.import(context, uris) }
            if (count > 0) {
                if (!PclMusic.playing) PclMusic.play(context)
                PclToastHost.push("已导入 $count 首背景音乐。", PclToastTheme.Green)
            } else {
                PclToastHost.push("音乐导入失败。", PclToastTheme.Red)
            }
        }
    }
    PersonalCard("背景音乐") {
        SettingSliderRow("音量", PclPersonalize.musicVolume, 0..100) { PclPersonalize.applyMusicVolume(it) }
        Spacer(Modifier.height(4.dp))
        PclCheckBox("随机播放", PclPersonalize.musicRandom) { PclPersonalize.applyMusicRandom(it) }
        PclCheckBox("打开启动器自动开始播放", PclPersonalize.musicAuto) { PclPersonalize.applyMusicAuto(it) }
        PclCheckBox("游戏启动后自动开始播放，游戏退出后自动暂停播放", PclPersonalize.musicStart) {
            PclPersonalize.applyMusicStart(it)
        }
        PclCheckBox("游戏启动后自动暂停播放，游戏退出后自动开始播放", PclPersonalize.musicStop) {
            PclPersonalize.applyMusicStop(it)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
            PclButton("导入音乐", colorState = PclColorState.Highlight) { picker.launch("audio/*") }
            PclButton(if (PclMusic.playing) "暂停播放" else "开始播放") {
                if (!PclMusic.toggle(context)) PclToastHost.push("还没有背景音乐，先导入几首吧。", PclToastTheme.Red)
            }
            PclButton("下一首") {
                if (!PclMusic.next(context)) PclToastHost.push("还没有背景音乐，先导入几首吧。", PclToastTheme.Red)
            }
            PclButton("刷新背景音乐") {
                val n = PclMusic.refresh(context)
                PclToastHost.push("共 $n 首背景音乐。", PclToastTheme.Blue)
            }
            PclButton("清空背景音乐", colorState = PclColorState.Red) {
                actions.confirm("清空背景音乐", "确定要删除所有已导入的背景音乐吗？此操作无法撤销。", "清空") {
                    val n = PclMusic.clear(context)
                    PclToastHost.push(if (n > 0) "已删除 $n 首背景音乐。" else "没有可删除的背景音乐。",
                        if (n > 0) PclToastTheme.Green else PclToastTheme.Blue)
                }
            }
        }
        val status = when {
            PclMusic.playing -> "正在播放「${PclMusic.title}」"
            PclMusic.title.isNotBlank() -> "已暂停「${PclMusic.title}」"
            else -> "未在播放"
        }
        PclHint(
            "同背景图片：PCL 的做法是往 PCL/Music 文件夹里丢音乐，Android 上换成「导入音乐」（可多选），" +
                "导入后行为一致 —— 随机播放、音量、自动播放都可用。当前状态：$status",
            HintTop, PclHintTheme.Blue,
        )
    }
}
@Composable
private fun PersonalTitleCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf(PclPersonalize.titleText) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val err = withContext(Dispatchers.IO) {
                PclPersonalize.importImage(context, uri, PclPersonalize.titleImageFile(context))
            }
            if (err == null) {
                PclPersonalize.titleImageChanged()
                PclToastHost.push("标题栏图片已设置。", PclToastTheme.Green)
            } else {
                PclToastHost.push("标题栏图片导入失败。", PclToastTheme.Red)
            }
        }
    }
    PersonalCard("标题栏") {
        SetupRow("主题") {
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                PclTitleMode.entries.forEach { mode ->
                    PclRadioBox(text = mode.label, checked = PclPersonalize.titleMode == mode) {
                        PclPersonalize.applyTitleMode(mode)
                    }
                }
            }
        }
        if (PclPersonalize.titleMode == PclTitleMode.TEXT) {
            SetupRow("标题栏文本") {
                PclInlineField(text, "ZPCL", Modifier.fillMaxWidth()) {
                    val v = it.take(24)
                    text = v
                    PclPersonalize.applyTitleText(v)
                }
            }
        }
        SetupRow("") {
            PclCheckBox("标题栏居左", PclPersonalize.titleLeft) { PclPersonalize.applyTitleLeft(it) }
        }
        if (PclPersonalize.titleMode == PclTitleMode.IMAGE) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                PclButton("更改图片", colorState = PclColorState.Highlight) { picker.launch(arrayOf("image/*")) }
                PclButton("清空图片", colorState = PclColorState.Red) {
                    PclPersonalize.clearTitleImage(context)
                    PclToastHost.push("标题栏图片已清空。", PclToastTheme.Green)
                }
            }
        }
        PclHint(
            "「无 / 默认 / 文本」直接生效；「图片」会用到下面的「更改图片」选进来的那张图" +
                "（没选图时先退回默认 Logo）。「标题栏居左」会把顶部导航条挪到 Logo 右侧。",
            HintTop, PclHintTheme.Blue,
        )
    }
}

@Composable
private fun PersonalHomeCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var net by rememberSaveable { mutableStateOf(PclPersonalize.homeNet) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val target = PclPersonalize.homeFile(context)
                    target.parentFile?.mkdirs()
                    context.contentResolver.openInputStream(uri)!!.use { input ->
                        val bytes = input.readBytes()
                        require(bytes.size <= 2 * 1024 * 1024) { "文件过大" }
                        target.writeBytes(bytes)
                    }
                }.isSuccess
            }
            if (ok) {
                PclPersonalize.homeChanged()
                PclToastHost.push("本地主页已导入。", PclToastTheme.Green)
            } else {
                PclToastHost.push("本地主页导入失败。", PclToastTheme.Red)
            }
        }
    }
    PersonalCard("主页") {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PclHomeType.entries.forEach { t ->
                PclRadioBox(text = t.label, checked = PclPersonalize.homeType == t) { PclPersonalize.applyHomeType(t) }
            }
        }
        when (PclPersonalize.homeType) {
            PclHomeType.ONLINE -> {
                Spacer(Modifier.height(10.dp))
                SetupRow("下载地址") {
                    PclInlineField(net, "https://", Modifier.fillMaxWidth()) {
                        net = it
                        PclPersonalize.applyHomeNet(it.trim())
                    }
                }
            }
            PclHomeType.LOCAL -> {
                Spacer(Modifier.height(10.dp))
                PclButton("选择本地主页文件", colorState = PclColorState.Highlight) {
                    picker.launch(arrayOf("text/html", "text/plain", "*/*"))
                }
            }
            else -> Unit
        }
        if (PclPersonalize.homeType == PclHomeType.LOCAL || PclPersonalize.homeType == PclHomeType.ONLINE) {
            PclHint("在使用陌生人提供的主页前请务必谨慎，恶意的主页可能会造成损害！", HintTop, PclHintTheme.Yellow)
        }
        PclHint(
            "设定后，「主页」版块的右侧会换成这个自定义主页（左边的账户与版本面板不变）。" +
                "「默认」显示原来的内容；「空白」则右侧整块留空；「预设」显示「你知道吗？」。" +
                "本地与联网主页使用网页（HTML）格式，链接会交给浏览器打开。",
            HintTop, PclHintTheme.Blue,
        )
    }
}

@Composable
private fun HiddenCheck(key: String, label: String) {
    PclCheckBox(label, key in PclPersonalize.hidden) { checked ->
        PclPersonalize.setHidden(key, checked)
        if (checked) {
            PclToastHost.push(
                "「$label」已隐藏。连点左上角 ${PclHiddenKeys.PEEK_TAP_COUNT} 次可临时显示被隐藏的入口，" +
                    "去「设置 → 个性化 → 功能隐藏」取消勾选即可恢复。",
                PclToastTheme.Blue,
            )
        } else {
            PclToastHost.push("「$label」已恢复显示。", PclToastTheme.Green)
        }
    }
}

@Composable
private fun PersonalHiddenCard() {
    PersonalCard("功能隐藏") {
        HiddenCheck(PclHiddenKeys.DOWNLOAD, "下载")
        HiddenCheck(PclHiddenKeys.LINK, "联机")
        HiddenCheck(PclHiddenKeys.SETUP, "设置")
        HiddenCheck(PclHiddenKeys.OTHER, "更多")
        Spacer(Modifier.height(6.dp))
        PclText("设置 子页面", Modifier.padding(vertical = 4.dp), color = pclPalette.gray2)
        listOf("启动", "联机", "个性化", "其他").forEachIndexed { i, label -> HiddenCheck(PclHiddenKeys.setup(i), label) }
        Spacer(Modifier.height(6.dp))
        PclText("更多 子页面", Modifier.padding(vertical = 4.dp), color = pclPalette.gray2)
        listOf("帮助", "关于与鸣谢", "百宝箱", "反馈", "社区").forEachIndexed { i, label ->
            HiddenCheck(PclHiddenKeys.other(i), label)
        }
        PclHint(
            "勾上就把对应入口藏起来（顶部导航的那一排、以及设置/更多的子页面）。「主页面」不允许隐藏，否则就没地方可去了。",
            HintTop, PclHintTheme.Blue,
        )
        PclHint(
            "勾掉之后入口就从界面上消失了。想临时找回来：在左上角 Logo 处连点 ${PclHiddenKeys.PEEK_TAP_COUNT} 次，" +
                "被隐藏的入口会全部重新出现 ${PclHiddenKeys.PEEK_DURATION_MS / 1000} 秒，趁这段时间回来取消勾选即可；" +
                "勾选状态不会因为这次临时显示被改动。",
            HintTop, PclHintTheme.Yellow,
        )
    }
}
