// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun HotbarFields(s: HotbarSettings, inMenu: Boolean = false, save: (HotbarSettings) -> Unit) {
    val preview = LocalHotbarPreview.current
    val latest by rememberUpdatedState(s)
    fun changeSize(next: HotbarSettings) {
        save(next)
        preview?.show(next)
    }
    @Composable fun slider(label: String, value: Int, range: IntRange, unit: String, change: (Int) -> Unit) {
        val shown = if (unit == "%") (value / 10f).toString().removeSuffix(".0") else value.toString()
        if (inMenu) Text("$label　$shown$unit", style = MaterialTheme.typography.bodyMedium)
        else PclText("$label　$shown$unit", Modifier.padding(top = 6.dp))
        val modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).then(
                if (preview == null || unit != "%") Modifier else Modifier.pointerInput(preview) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.any { it.pressed }
                            if (pressed && !preview.dragging) preview.show(latest)
                            if (!pressed && preview.dragging) preview.show(latest)
                            preview.dragging = pressed
                        }
                    }
                }
            )
        val bounds = range.first.toFloat()..range.last.toFloat()
        if (inMenu) Slider(value.toFloat(), { change(it.roundToInt().coerceIn(range)) },
            modifier.semantics { contentDescription = label }, valueRange = bounds)
        else PclSlider(value.toFloat(), bounds, 1f, label, modifier) { change(it.roundToInt().coerceIn(range)) }
    }
    @Composable fun toggle(title: String, checked: Boolean, change: (Boolean) -> Unit) {
        if (inMenu) MenuToggle(title, checked, change)
        else PclCheckBox(title, checked, Modifier.fillMaxWidth().padding(vertical = 8.dp), onCheckedChange = change)
    }
    toggle("点按或滑动切换物品",s.enabled) { save(s.copy(enabled=it)) }
    if (!s.enabled) return
    if (inMenu) toggle("自定义快捷栏位置", s.custom) { changeSize(s.copy(custom = it)) }
    else {
    PclText("定位方式", Modifier.padding(vertical = 5.dp))
    PclDownloadComboBox(s.custom, listOf(false,true), { if (it) "自定义" else "自动" },
        Modifier.fillMaxWidth(), enabled = true, onSelect = { changeSize(s.copy(custom=it)) })
    }
    if (preview == null) HotbarMiniature(s)
    else {
        TextButton(onClick = { preview.show(s) }) { Text("预览触控范围") }
        DisposableEffect(preview) {
            onDispose { preview.clear() }
        }
    }
    if (s.custom) {
        slider("快捷栏宽度",s.width,0..1000,"%") { changeSize(s.copy(width=it)) }
        slider("快捷栏高度",s.height,0..1000,"%") { changeSize(s.copy(height=it)) }
    }
    toggle("双击与副手交换物品",s.swap) { save(s.copy(swap=it)) }
    toggle("长按丢弃一个物品",s.drop) { save(s.copy(drop=it)) }
    if (s.drop) slider("长按触发延迟",s.delay,100..1000," ms") { save(s.copy(delay=it)) }
}
