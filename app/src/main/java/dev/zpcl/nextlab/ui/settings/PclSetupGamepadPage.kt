/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「设置 → 手柄设置」：手柄控制 / 输入模式 / 摇杆 / 按键映射 / 按键绑定。
 * 卡片结构、文案与交互对齐 ZPCL 的 PclSetupGamepadPage。
 */
package dev.zpcl.nextlab

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.controls.Keys
import dev.zpcl.nextlab.pcltheme.pclHairline
import dev.zpcl.nextlab.pcltheme.pclPalette

private val GamepadLabelWidth = 140.dp

@Composable
internal fun SetupGamepadPage() {
    val context = LocalContext.current
    val s = GamepadSetup.ensureLoaded(context)
    fun update(f: (GamepadSetup) -> GamepadSetup) = GamepadSetup.write(context, f(s))

    var editKeyInGame by remember { mutableStateOf(true) }
    var newConfigDialog by remember { mutableStateOf(false) }
    var deleteConfigTarget by remember { mutableStateOf<String?>(null) }
    var confirmResetRemap by remember { mutableStateOf(false) }
    var bindingTarget by remember { mutableStateOf<GamepadButton?>(null) }

    val configs = s.profileNames()
    val currentProfileName = s.activeProfile
    val remapEnabled = s.remapEnabled

    // ---- 手柄控制
    GamepadCard("手柄控制") {
        Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            PclCheckBox("启用手柄控制", s.enabled) { v -> update { it.copy(enabled = v) } }
            PclText(
                "若您的其他外设被误识别为手柄，请关闭此选项。",
                Modifier.padding(top = 2.dp),
                color = pclPalette.gray2,
                fontSize = 12,
            )
        }
    }

    // ---- 输入模式
    GamepadCard("输入模式") {
        GamepadCombo(
            label = "手柄输入模式",
            items = GamepadInputMode.entries.toList(),
            selected = s.inputMode,
            labelOf = { it.label },
            enabled = s.enabled,
            onSelect = { v -> update { it.copy(inputMode = v) } },
        )
        GamepadSummary(s.inputMode.summary)
        PclHint(
            text = "切换输入模式后需要重新启动游戏才会生效。" +
                "映射模式适用于不支持手柄的游戏；SDL 直通把原始手柄输入直接交给游戏" +
                "（Minecraft 26.3+ 原生手柄），此时按键映射不再生效。",
            theme = PclHintTheme.Blue,
        )
    }

    // ---- 摇杆
    GamepadCard("摇杆") {
        GamepadCombo(
            label = "摇杆操作模式",
            items = JoystickMode.entries.toList(),
            selected = s.joystickMode,
            labelOf = { it.label },
            enabled = remapEnabled,
            onSelect = { v -> update { it.copy(joystickMode = v) } },
        )
        GamepadSummary(s.joystickMode.summary)
        GamepadSlider(
            label = "手柄死区缩放",
            value = s.deadZoneScale,
            range = GamepadSetup.MIN_DEADZONE..GamepadSetup.MAX_DEADZONE,
            suffix = "%",
            enabled = remapEnabled,
            onChange = { v -> update { it.copy(deadZoneScale = v) } },
        )
        GamepadSlider(
            label = "摇杆指针灵敏度",
            value = s.cursorSensitivity,
            range = GamepadSetup.MIN_SENSITIVITY..GamepadSetup.MAX_SENSITIVITY,
            suffix = "%",
            enabled = remapEnabled,
            onChange = { v -> update { it.copy(cursorSensitivity = v) } },
        )
        GamepadSlider(
            label = "摇杆视角灵敏度",
            value = s.cameraSensitivity,
            range = GamepadSetup.MIN_SENSITIVITY..GamepadSetup.MAX_SENSITIVITY,
            suffix = "%",
            enabled = remapEnabled,
            onChange = { v -> update { it.copy(cameraSensitivity = v) } },
        )
    }

    // ---- 按键映射
    GamepadCard("按键映射") {
        GamepadCombo(
            label = "手柄映射配置",
            items = configs,
            selected = currentProfileName.takeIf { it in configs } ?: configs.firstOrNull().orEmpty(),
            labelOf = { it.ifEmpty { "未创建配置" } },
            enabled = remapEnabled && configs.isNotEmpty(),
            onSelect = { name -> update { it.copy(activeProfile = name) } },
        )
        if (configs.isEmpty()) {
            GamepadSummary("还没有创建任何映射配置，请先新建一份。")
        }
        GamepadRow("管理配置") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PclButton(
                    text = "新建配置",
                    enabled = remapEnabled,
                    onClick = { newConfigDialog = true },
                )
                PclButton(
                    text = "删除当前配置",
                    enabled = remapEnabled && currentProfileName in configs,
                    colorState = PclColorState.Red,
                    onClick = { deleteConfigTarget = currentProfileName },
                )
            }
        }
        GamepadRow("按键映射") {
            PclButton(
                text = "重置手柄按键映射",
                enabled = remapEnabled,
                colorState = PclColorState.Red,
                onClick = { confirmResetRemap = true },
            )
        }
        Spacer(Modifier.height(6.dp))
        PclHint(
            text = "按键映射可帮助更好地适配您的手柄：启动器会请您依次按下手柄的关键按键，" +
                "把不同品牌手柄的键值对齐成同一套。若先前设置不正确，" +
                "可重置后重新启动游戏再绑定一次。",
            theme = PclHintTheme.Blue,
        )
    }

    // ---- 按键绑定
    GamepadCard("按键绑定") {
        GamepadRow("作用范围") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PclPillButton(
                    text = "游戏内",
                    checked = editKeyInGame,
                    highlight = true,
                    enabled = remapEnabled,
                    onClick = { editKeyInGame = true },
                )
                PclPillButton(
                    text = "菜单内",
                    checked = !editKeyInGame,
                    highlight = true,
                    enabled = remapEnabled,
                    onClick = { editKeyInGame = false },
                )
            }
        }
        GamepadSummary(
            "点一行即可指定这个手柄按键要触发哪些键盘 / 鼠标操作；" +
                "行尾的重置按钮把这一项恢复成默认按键。",
        )
        Spacer(Modifier.height(4.dp))

        GamepadButton.entries.forEach { item ->
            val codes = s.targetsFor(item, inGame = editKeyInGame)
            val boundText = if (codes.isEmpty()) "未绑定任何键值" else {
                "已绑定：" + codes.joinToString("、") { GamepadActionCodes.displayName(it) }
            }
            val itemEnabled = remapEnabled && configs.isNotEmpty()
            PclListItem(
                title = item.displayName,
                info = boundText,
                logoContent = {
                    GamepadButtonIcon(
                        button = item,
                        enabled = itemEnabled,
                    )
                },
                height = 42.dp,
                enabled = itemEnabled,
                buttons = listOf(
                    PclListItemButton(
                        logo = PclIcons.refresh,
                        tooltip = "重置",
                        onClick = { update { it.resetBinding(item, editKeyInGame) } },
                    ),
                ),
                onClick = if (itemEnabled) ({ bindingTarget = item }) else null,
            )
        }
    }

    if (newConfigDialog) {
        var name by remember { mutableStateOf("") }
        PclMsgDialog(
            title = "创建手柄映射配置",
            onDismiss = { newConfigDialog = false },
            buttons = { msg ->
                PclMsgButton("确定", PclColorState.Highlight, enabled = name.trim().isNotEmpty()) {
                    val next = s.createProfile(name)
                    if (next == null) {
                        PclToastHost.push("已有同名称的配置。", PclToastTheme.Red)
                    } else {
                        GamepadSetup.write(context, next)
                        msg.close()
                    }
                }
                PclMsgButton("取消") { msg.close() }
            },
        ) {
            PclMsgText("请输入新的映射配置名称（最多 ${GamepadSetup.MAX_PROFILE_NAME_LENGTH} 个字符）：")
            PclMsgInput(value = name, hint = "配置名称") { name = it.take(GamepadSetup.MAX_PROFILE_NAME_LENGTH) }
        }
    }

    deleteConfigTarget?.let { name ->
        PclMsgDialog(
            title = "删除配置",
            onDismiss = { deleteConfigTarget = null },
            buttons = { msg ->
                PclMsgButton("删除", PclColorState.Red) {
                    update { it.deleteProfile(name) }
                    PclToastHost.push("已删除配置「$name」。", PclToastTheme.Blue)
                    msg.close()
                }
                PclMsgButton("取消") { msg.close() }
            },
        ) {
            PclMsgText("您确定要删除配置「$name」吗？", last = true)
        }
    }

    if (confirmResetRemap) {
        PclMsgDialog(
            title = "重置手柄按键映射",
            onDismiss = { confirmResetRemap = false },
            buttons = { msg ->
                PclMsgButton("重置", PclColorState.Red) {
                    update { it.clearDeviceRemaps() }
                    PclToastHost.push("已重置所有手柄按键映射。", PclToastTheme.Blue)
                    msg.close()
                }
                PclMsgButton("取消") { msg.close() }
            },
        ) {
            PclMsgText(
                "已绑定的手柄按键映射会被全部清除，之后重新进入游戏时启动器会恢复标准键值映射。是否继续？",
                last = true,
            )
        }
    }

    bindingTarget?.let { item ->
        GamepadBindingDialog(
            button = item,
            inGame = editKeyInGame,
            selected = s.targetsFor(item, inGame = editKeyInGame),
            onToggle = { code ->
                val cur = s.targetsFor(item, inGame = editKeyInGame)
                val next = if (code in cur) cur - code else cur + code
                update { it.withBinding(item, editKeyInGame, next) }
            },
            onReset = { update { it.resetBinding(item, editKeyInGame) } },
            onClear = { update { it.withBinding(item, editKeyInGame, emptyList()) } },
            onDismiss = { bindingTarget = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GamepadBindingDialog(
    button: GamepadButton,
    inGame: Boolean,
    selected: List<String>,
    onToggle: (String) -> Unit,
    onReset: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scopeLabel = if (inGame) "游戏内" else "菜单内"
    val summary = if (selected.isEmpty()) "当前未绑定任何键值" else {
        "当前已绑定：" + selected.joinToString("、") { GamepadActionCodes.displayName(it) }
    }
    PclMsgDialog(
        title = "${button.displayName}（$scopeLabel）",
        onDismiss = onDismiss,
        buttons = { msg ->
            PclMsgButton("恢复默认") { onReset() }
            PclMsgButton("清空", PclColorState.Red, enabled = selected.isNotEmpty()) { onClear() }
            PclMsgButton("完成", PclColorState.Highlight) { msg.close() }
        },
    ) {
        PclMsgText(summary)
        PclText("鼠标与滚轮", Modifier.padding(top = 4.dp, bottom = 6.dp), bold = true, fontSize = 13)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GamepadActionCodes.mouseActions.forEach { (code, label) ->
                BindingKeyChip(label = label, checked = code in selected) { onToggle(code) }
            }
        }
        PclText("键盘按键", Modifier.padding(top = 12.dp, bottom = 6.dp), bold = true, fontSize = 13)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Keys.all.forEach { k ->
                val code = GamepadActionCodes.keyCode(k.scancode)
                BindingKeyChip(label = GamepadActionCodes.displayName(code), checked = code in selected) {
                    onToggle(code)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun BindingKeyChip(label: String, checked: Boolean, onClick: () -> Unit) {
    val p = pclPalette
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (checked) p.color3 else p.halfWhite)
            .border(pclHairline(), if (checked) p.color2 else p.gray5, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        PclText(label, color = if (checked) p.white else p.color1, fontSize = 12)
    }
}

@Composable
private fun GamepadCard(title: String, content: @Composable () -> Unit) {
    PclCard(title = title, modifier = Modifier.fillMaxWidth()) { Column { content() } }
}

@Composable
private fun GamepadRow(label: String, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        PclText(label, Modifier.width(GamepadLabelWidth).padding(end = 20.dp))
        Box(Modifier.weight(1f)) { control() }
    }
}

@Composable
private fun GamepadSummary(text: String) {
    PclText(
        text,
        Modifier.padding(start = GamepadLabelWidth + 20.dp, top = 2.dp, bottom = 6.dp),
        color = pclPalette.gray2,
        fontSize = 12,
    )
}

@Composable
private fun <T> GamepadCombo(
    label: String,
    items: List<T>,
    selected: T,
    labelOf: (T) -> String,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    GamepadRow(label) {
        PclDownloadComboBox(selected, items, labelOf, Modifier.fillMaxWidth(), enabled = enabled, onSelect = onSelect)
    }
}

@Composable
private fun GamepadSlider(
    label: String,
    value: Int,
    range: IntRange,
    suffix: String = "",
    enabled: Boolean = true,
    onChange: (Int) -> Unit,
) {
    val v = value.coerceIn(range)
    GamepadRow(label) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PclSlider(v.toFloat(), range.first.toFloat()..range.last.toFloat(), 1f, label, Modifier.weight(1f), enabled = enabled) {
                onChange(it.toInt().coerceIn(range))
            }
            PclText("$v$suffix", Modifier.width(62.dp).padding(start = 12.dp), color = if (enabled) null else pclPalette.gray2)
        }
    }
}
