// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab.controls

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.zpcl.nextlab.*
import dev.zpcl.nextlab.pcltheme.PclTheme

/** 非模态图层栏，列表上方的图层最后绘制。独显只影响编辑画布。 */
internal class LayerPanel(
    ctx: Context, private val editor: EditorView, private val model: () -> ControlLayout,
    private val changed: () -> Unit, private val dismiss: () -> Unit, private val bars: () -> Unit
) : FrameLayout(ctx) {
    private var active = ""
    private var managing by mutableStateOf(false)
    private var displayed: ControlLayout? = null
    private var revision by mutableIntStateOf(0)

    init {
        visibility = GONE
        isClickable = true
        addView(ComposeView(ctx).apply {
            setContent { PclTheme(PclPersonalize.palette, uiScale = 1f) { Panel() } }
        }, LayoutParams(-1,-2))
    }

    private fun flip() {
        val params = layoutParams as FrameLayout.LayoutParams
        params.gravity = Gravity.CENTER_VERTICAL or
            (if (params.gravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK == Gravity.END) Gravity.START else Gravity.END)
        layoutParams = params
    }

    fun open() {
        val layout = model()
        active = editor.selected?.group ?: layout.layers().firstOrNull {
            it !in layout.hiddenGroups && it !in layout.lockedLayers
        } ?: layout.layers().first()
        visibility = VISIBLE
        render()
    }

    fun close() {
        visibility = GONE
        managing = false
        displayed = null
        editor.editLayer = null
        editor.resetLayerPreview()
        if (editor.selected?.let { !editor.editable(it) } == true) editor.selected = null
        editor.invalidate()
    }

    fun render() {
        if (visibility != VISIBLE) return
        val layout = model()
        val names = layout.layers()
        if (displayed !== layout) {
            editor.resetLayerPreview()
            displayed = layout
        }
        if (active !in names) active = names.first()
        editor.editLayer = active
        if (editor.soloLayer != null) editor.soloLayer = active
        if (editor.selected?.let { !editor.editable(it) } == true) editor.selected = null
        editor.invalidate()
        revision++
    }

    @Composable
    private fun Panel() {
        val layout = model()
        val version = revision
        val names = layout.layers()
        val index = names.indexOf(active)
        val counts = layout.buttons.groupingBy { it.group }.eachCount()
        val list = rememberLazyListState()
        LaunchedEffect(index, active) {
            if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index })
                list.scrollToItem(index)
        }
        fun move(delta: Int) {
            val next = names.toMutableList()
            next.add(index + delta, next.removeAt(index))
            layout.setLayers(next)
            refresh()
        }

        PclCard(if (managing) "图层管理" else "图层预览", Modifier.fillMaxWidth().padding(6.dp).border(1.dp, androidx.compose.ui.graphics.Color(0x22000000), RoundedCornerShape(6.dp)), hasMouseAnimation = false,
            contentPadding = PaddingValues(12.dp,40.dp,12.dp,12.dp),
            titleAccessory = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PclTextAction("换边") { flip() }
                    PclTextAction(if (managing) "预览" else "管理") {
                        managing = !managing
                        editor.resetLayerPreview()
                        render()
                    }
                    if (managing) PclIconButton(PclIcons.addCircle, "新建图层") { nameDialog(false) }
                    PclIconButton(PclIcons.close, "关闭") { dismiss() }
                }
            }) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), state = list) {
                items(names.size, key = { names[it] }) { i ->
                    val name = names[i]
                    val selected = remember(version) { active == name }
                    val visible = editor.layerVisible(name)
                    val scene = layout.layerScenes[name] ?: Visibility.ALWAYS
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PclListItem(layerLabel(name), Modifier.weight(1f),
                            info = "${counts[name] ?: 0} 个控件 · ${scene.tag.ifEmpty { scene.label }}",
                            radio = true, checked = selected, height = 48.dp,
                            logoContent = {
                                key(visible) {
                                    AndroidView(factory = { ctx ->
                                        LayerEye(ctx, visible).apply {
                                            contentDescription = (if (visible) "隐藏" else "显示") + layerLabel(name)
                                            setOnClickListener {
                                                editor.previewLayer(name, !visible)
                                                render()
                                            }
                                        }
                                    }, modifier = Modifier.size(34.dp))
                                }
                            }) { active = name; render() }
                        if (managing) PclCheckBox("锁定", name in layout.lockedLayers) { locked ->
                            if (locked) layout.lockedLayers.add(name) else layout.lockedLayers.remove(name)
                            refresh()
                        }
                    }
                }
            }
            if (managing) Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PclDownloadComboBox(layout.layerScenes[active] ?: Visibility.ALWAYS,
                    Visibility.entries, { it.label }, Modifier.weight(1f)) {
                    layout.layerScenes[active] = it
                    refresh()
                }
                PclIconButton(PclIcons.edit, "重命名图层") { nameDialog(true) }
                PclIconButton(PclIcons.delete, "删除图层", names.size > 1 && active !in layout.lockedLayers) {
                    val name = active
                    PclMsgBox.Builder(context).setTitle("删除图层")
                        .setMessage("删除「${layerLabel(name)}」及其中的 ${counts[name] ?: 0} 个控件？关联的图层按钮也会移除此目标。")
                        .setPositiveButton("删除") {
                            layout.removeLayer(name)
                            editor.resetLayerPreview()
                            refresh()
                        }.setNegativeButton("取消").setOnDismiss(bars).show()
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                val pad = PaddingValues(horizontal = 2.dp)
                if (managing) PclButton("上移", Modifier.weight(1f), enabled = index > 0, contentPadding = pad) { move(-1) }
                if (managing) PclButton("下移", Modifier.weight(1f), enabled = index in 0 until names.lastIndex, contentPadding = pad) { move(1) }
                PclButton(if (editor.soloLayer == null) "独显" else "退出独显", Modifier.weight(1.4f), contentPadding = pad) {
                    editor.soloLayer = if (editor.soloLayer == null) active else null
                    render()
                }
                PclButton("全部显示", Modifier.weight(1.4f), contentPadding = pad) {
                    editor.resetLayerPreview(showAll = true)
                    render()
                }
                if (!managing) PclButton("还原预览", Modifier.weight(1.4f), contentPadding = pad) {
                    editor.resetLayerPreview()
                    render()
                }
            }
        }
    }

    private fun refresh() { render(); changed() }

    private fun nameDialog(rename: Boolean) {
        val layout = model()
        val names = layout.layers()
        val suggested = generateSequence(1) { it + 1 }.map { "图层 $it" }.first { it !in names }
        val field = context.pclField(if (rename) layerLabel(active) else suggested).apply { selectAll() }
        PclMsgBox.Builder(context).setTitle(if (rename) "重命名图层" else "新建图层").setView(field)
            .setPositiveButton("确定") {
                val name = field.text.toString().trim()
                if (rename && name == layerLabel(active)) return@setPositiveButton
                if (name.isBlank() || '|' in name || name in names.map(::layerLabel)) {
                    Toast.makeText(context,"请填写不重复的图层名，不能包含 |",Toast.LENGTH_SHORT).show()
                } else {
                    if (rename) layout.renameLayer(active, name) else layout.setLayers(listOf(name) + names)
                    active = name
                    editor.resetLayerPreview()
                    refresh()
                }
            }.setNegativeButton("取消").setOnDismiss(bars).show()
    }
}

internal class LayerEye(ctx: Context, private val open: Boolean) : View(ctx) {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.7f
        color = if (open) Pcl.COLOR2 else Pcl.GRAY4
    }
    private val eye = Path().apply {
        moveTo(-10f,0f)
        quadTo(0f,-13f,10f,0f)
        quadTo(0f,13f,-10f,0f)
    }
    override fun onDraw(canvas: Canvas) {
        val scale = resources.displayMetrics.density
        canvas.translate(width/2f,height/2f)
        canvas.scale(scale,scale)
        canvas.drawPath(eye,brush)
        if (open) canvas.drawCircle(0f,0f,2.6f,brush) else canvas.drawLine(-8f,-8f,8f,8f,brush)
    }
}
