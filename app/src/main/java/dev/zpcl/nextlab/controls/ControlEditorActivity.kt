package dev.zpcl.nextlab.controls

import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import android.content.Context
import android.content.res.Configuration
import dev.zpcl.nextlab.LocalDeskStore
import kotlin.math.roundToInt
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.AdapterView
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/** 从设置单独进入时使用独立窗口，游戏内复用同一份编辑器视图。 */
class ControlEditorActivity : ComponentActivity() {
    companion object {
        const val EXTRA_FROM_GAME = "fromGame"
        const val EXTRA_FILE_PATH = "filePath"
    }

    private lateinit var session: EditorSession
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val file = intent.getStringExtra(EXTRA_FILE_PATH)?.takeIf { it.isNotBlank() }?.let { java.io.File(it) }
            ?: ControlStore.activeFile(this)
        session = EditorSession(this, file, intent.getBooleanExtra(EXTRA_FROM_GAME, false), ::finish)
        setContentView(session.createView())
        onBackPressedDispatcher.addCallback(this) { session.back() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::session.isInitialized) session.hideBars()
    }

    @Deprecated("Activity 结果回调")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        session.result(requestCode, resultCode, data)
    }
}

internal class EditorSession(
    private val host: android.app.Activity,
    private val targetFile: java.io.File,
    private val fromGame: Boolean,
    private val finish: () -> Unit
) : android.view.ContextThemeWrapper(host, android.R.style.Theme_Material_Light_NoActionBar_Fullscreen) {
    companion object {
        private const val REQ_EXPORT = 0x4e11
        private const val REQ_IMPORT = 0x4e12
        private const val BLUE = 0xFF0B5BCB.toInt()
        private val COLORS = intArrayOf(0x0B5BCB, 0x1E88E5, 0x00897B, 0x43A047, 0xF9A825, 0xEF6C00, 0xCE2111, 0x8E24AA, 0x404040, 0x000000, 0xFBFBFB, 0xFFFFFF)
    }

    private var current = ControlLayout()
    /** 最近一次手动保存的快照；编辑中的 current 仅作为实时预览草稿。 */
    private var savedSnapshot = ""
    private var closePromptOpen = false
    private lateinit var editor: EditorView
    private lateinit var status: TextView
    private lateinit var layers: LayerPanel
    private lateinit var layerButton: TextView
    private lateinit var previewBtn: TextView
    private lateinit var prefs: android.content.SharedPreferences
    private val window get() = host.window
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    init {
        val scale = LocalDeskStore(host.applicationContext).uiScale.factor
        applyOverrideConfiguration(Configuration().apply {
            densityDpi = (host.resources.displayMetrics.densityDpi.coerceAtLeast(160) * scale).roundToInt()
            fontScale = 1f
        })
    }

    fun back() {
        if (layers.visibility == View.VISIBLE) closeLayers() else requestClose()
    }

    fun createView(): FrameLayout {
        current = ControlStore.load(applicationContext, targetFile)
        savedSnapshot = current.toJson()

        val root = FrameLayout(this)
        editor = EditorView(this) { current }.apply {
            onCanvasResize = { _, _ ->
                val clean = !this@EditorSession.dirty
                resolveImported()
                if (clean) savedSnapshot = current.toJson()
            }
            onSelect = { showStatus(it) }
            onEdit = ::editButton
            onChanged = ::markDirty
            onPreviewPress = { status.text = "「${it.label}」→ ${it.describe()}" }
        }
        root.addView(editor, FrameLayout.LayoutParams(-1, -1))
        if (fromGame) { editor.gameBackdrop = true; root.setBackgroundColor(Color.TRANSPARENT) }
        prefs = getSharedPreferences("editor", MODE_PRIVATE)
        editor.magnet = prefs.getBoolean("magnet", true)

        // PCL 标题栏风格：从屏幕顶边垂下的蓝色渐变条，只留核心操作，其余收进「更多」
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF01A5ED6.toInt(), 0xF02F7FF2.toInt(), 0xF01A5ED6.toInt())).apply {
                val r = dp(8).toFloat(); cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            }
            elevation = dp(4).toFloat()
            addView(tool(if (fromGame) "‹ 返回游戏" else "‹ 完成", bold = true) { requestClose() })
            addView(tool("保存", bold = true) { saveDraft() })
            addView(View(context).apply { setBackgroundColor(0x55FFFFFF) }, LinearLayout.LayoutParams(dp(1), dp(16)).apply { marginStart = dp(4); marginEnd = dp(4) })
            layerButton = tool("图层") { toggleLayers() }
            addView(layerButton)
            addView(tool("＋ 添加") { addButton() })
            addView(tool("属性") { editor.selected?.let(::editButton) ?: hint("先点选一个按钮") })
            addView(tool("删除") { delete() })
            previewBtn = tool("试按") { togglePreview() }
            addView(previewBtn)
            addView(tool("更多 ▾") { showMore() })
        }
        root.addView(bar, FrameLayout.LayoutParams(-2, dp(38), Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        status = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f; setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        root.addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(6) })
        layers = LayerPanel(this, editor, { current }, ::markDirty, ::closeLayers, ::hideBars)
        root.addView(layers, FrameLayout.LayoutParams(dp(340), -2, Gravity.CENTER_VERTICAL or Gravity.END).apply {
            setMargins(dp(10), dp(46), dp(10), dp(32))
        })
        showStatus(null)
        return root
    }

    fun hideBars() {
        if (fromGame) return
        if (android.os.Build.VERSION.SDK_INT >= 30) window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else @Suppress("DEPRECATION") {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    /** 标题栏按钮：白字，按下/激活时半透明白底（同 PCL 标题栏 TitleAction）。 */
    private fun tool(label: String, bold: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        setPadding(dp(11), 0, dp(11), 0)
        fun bg(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(13).toFloat() }
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), bg(0x40FFFFFF))
            addState(intArrayOf(android.R.attr.state_selected), bg(0x30FFFFFF))
            addState(intArrayOf(), bg(Color.TRANSPARENT))
        }
        layoutParams = LinearLayout.LayoutParams(-2, dp(28)).apply { marginStart = dp(1); marginEnd = dp(1) }
        setOnClickListener { onClick() }
    }

    /** 「更多」：不常用的操作收进 PCL 列表弹窗。 */
    private fun closeLayers() {
        layers.close()
        layerButton.isSelected = false
    }

    private fun toggleLayers() {
        if (editor.preview) togglePreview()
        if (layers.visibility == View.VISIBLE) closeLayers() else {
            layerButton.isSelected = true
            layers.open()
        }
    }

    private fun insertButton(b: ControlButton): Boolean {
        val layer = editor.editLayer ?: editor.selected?.group ?: current.layers().firstOrNull {
            editor.layerVisible(it) && it !in current.lockedLayers
        }
        if (layer == null || layer in current.lockedLayers || !editor.layerVisible(layer)) {
            hint("请先在图层面板选中可见且未锁定的图层")
            return false
        }
        current.insert(b, layer)
        editor.selected = b
        layers.render()
        markDirty()
        return true
    }

    private fun showMore() {
        val items = listOf<Pair<String, () -> Unit>>(
            "添加虚拟摇杆" to {
                if (editor.preview) togglePreview()
                val stick = ControlButton(label = "摇杆", action = ActionType.STICK, w = 140f, h = 140f,
                    radius = 100, ax = 0, ay = 2, ox = 108f, oy = -108f, visibility = Visibility.IN_GAME)
                if (insertButton(stick)) editButton(stick)
            },
            "复制选中按钮" to { duplicate() },
            "预设布局" to { pickPreset() },
            "恢复默认布局" to {
                confirm("恢复默认", "换回启动器自带的「经典」布局？当前预览会被替换，点「保存」后才会写入。") {
                    val oldName = current.name
                    current = ControlStore.default().apply { if (oldName.isNotBlank()) name = oldName }
                    refresh()
                }
            },
            "清空全部按钮" to { confirm("清空", "删除全部按钮？游戏里将没有屏幕按键，只剩拖动转视角。") { current.buttons.clear(); refresh() } },
            "导入布局" to { importFile() },
            "导出布局" to { exportFile() },
            (if (editor.magnet) "自动吸附：开（点击关闭）" else "自动吸附：关（点击开启）") to {
                editor.magnet = !editor.magnet
                prefs.edit().putBoolean("magnet", editor.magnet).apply()
                hint(if (editor.magnet) "拖动时会贴齐其他按钮和屏幕边缘" else "已关闭自动吸附，松手时按网格取整")
            },
            "试按场景：${editor.scene.tag}（点击切换）" to {
                editor.scene = if (editor.scene == Visibility.IN_GAME) Visibility.IN_MENU else Visibility.IN_GAME
                hint(if (editor.scene == Visibility.IN_GAME) "模拟在游戏里转视角：「只在菜单」的按钮不显示" else "模拟打开物品栏/菜单：「只在游戏中」的按钮不显示")
            },
        )
        PclMsgBox.Builder(this).setTitle("更多操作")
            .setItems(items.map { it.first }.toTypedArray()) { i -> items[i].second() }
            .setNegativeButton("关闭").setOnDismiss { hideBars() }.show()
    }

    private fun hint(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun showStatus(b: ControlButton?) {
        if (!::status.isInitialized) return
        status.text = when {
            editor.preview -> "试按模式：按下按钮查看它会触发什么"
            b == null -> "共 ${current.buttons.size} 个按钮 · 点选按钮后拖动移动，拖黄点改大小，双击改属性 · " +
                (if (dirty) "有未保存改动 · 点顶部「保存」后生效" else "拖动实时预览 · 点顶部「保存」后生效")
            else -> "「${b.label}」${b.w.toInt()}×${b.h.toInt()} dp · 贴靠${b.anchorName()} · 圆角 ${b.radius}% · ${b.describe()}"
        }
    }

    /** 当前内存草稿是否与磁盘上的上次保存内容不同。 */
    private val dirty: Boolean get() = current.toJson() != savedSnapshot

    /** 编辑操作只更新这个状态；不写布局文件。 */
    private fun markDirty() {
        showStatus(editor.selected)
    }

    private fun refresh() {
        editor.resolveImported()
        layers.render()
        editor.selected = null
        editor.invalidate()
        markDirty()
    }

    /** 唯一写入布局文件的入口：用户点工具栏「保存」或离开时选择「保存」。 */
    private fun saveDraft(): Boolean {
        val result = runCatching { ControlStore.save(applicationContext, current, targetFile) }
        result.onFailure { hint("保存失败：${it.message}") }
        if (result.isFailure) return false
        savedSnapshot = current.toJson()
        hint("布局已保存")
        showStatus(editor.selected)
        return true
    }

    /** 返回/完成：草稿未保存时先给出明确选择。 */
    private fun requestClose() {
        if (closePromptOpen) return
        if (!dirty) {
            finish()
            return
        }
        closePromptOpen = true
        PclMsgBox.Builder(this)
            .setTitle("有未保存的改动")
            .setMessage("按钮布局已实时预览，但还没有写入文件。要保存后离开吗？")
            .setPositiveButton("保存并离开") {
                if (saveDraft()) finish()
            }
            .setNeutralButton("放弃改动") {
                // 草稿从未写入磁盘，直接离开即可；游戏仍会使用上次手动保存的布局。
                finish()
            }
            .setNegativeButton("继续编辑")
            .setOnDismiss { closePromptOpen = false; hideBars() }
            .show()
    }

    private fun confirm(title: String, msg: String, ok: () -> Unit) {
        PclMsgBox.Builder(this).setTitle(title).setMessage(msg)
            .setPositiveButton(if (title == "清空" || title == "恢复默认") title else "确定") { ok() }.setNegativeButton("取消")
            .setOnDismiss { hideBars() }.show()
    }

    private fun addButton() {
        if (editor.preview) togglePreview()
        val b = ControlButton().apply { label = keyName() }
        if (insertButton(b)) editButton(b)
    }

    private fun duplicate() {
        val src = editor.selected ?: return hint("先点选一个按钮")
        val b = src.copy().apply { importedBounds = null; ox += if (ax == 2) -16f else 16f; oy += if (ay == 2) -16f else 16f }
        insertButton(b)
    }

    private fun delete() {
        val b = editor.selected ?: return hint("先点选一个按钮")
        current.buttons.remove(b); editor.selected = null; refresh()
    }

    private fun togglePreview() {
        closeLayers()
        editor.preview = !editor.preview
        previewBtn.text = if (editor.preview) "退出试按" else "试按"
        previewBtn.isSelected = editor.preview
        showStatus(null)
    }

    // ---------- 属性面板 ----------

    private fun editButton(b: ControlButton) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        fun label(s: String) = TextView(this).apply { text = s; textSize = 13f; setTextColor(Pcl.COLOR1); setPadding(0, dp(10), 0, dp(3)) }
        val refreshers = mutableListOf<() -> Unit>()
        fun changed() { editor.invalidate(); markDirty(); refreshers.forEach { it() } }
        fun section(title: String) = box.addView(TextView(this).apply {
            text = title; textSize = 15f; setTextColor(BLUE); setPadding(0, dp(18), 0, dp(2))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        fun check(parent: LinearLayout, title: String, value: Boolean, set: (Boolean) -> Unit) = pclCheck(title, value).apply {
            setOnCheckedChangeListener { _, on -> set(on); changed() }
        }.also { parent.addView(it) }

        section("外观")
        box.addView(label("显示文字"))
        val labelEdit = pclField()
        // 显示文字跟着键位走：没手动改过（等于原键名）时，换键位就自动换成新键名
        fun follow(change: () -> Unit) {
            val auto = b.label == b.keyName()
            change()
            if (auto) labelEdit.setText(b.keyName())
            changed()
        }
        box.addView(labelEdit.apply {
            setText(b.label)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { b.label = s.toString(); changed() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            })
        })

        fun slider(name: String, min: Int, max: Int, value: Int, unit: String, parent: LinearLayout = box, set: (Int) -> Unit) {
            val t = label("$name：$value$unit")
            parent.addView(t)
            parent.addView(SeekBar(this).apply {
                pclStyle()
                this.max = max - min; progress = value - min
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        t.text = "$name：${p + min}$unit"; set(p + min); changed()
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            })
        }
        slider("圆角", 0, 100, b.radius, "%（100 为圆形/胶囊）") { b.radius = it }
        box.addView(LinearLayout(this).apply {
            listOf("左上" to ControlButton.TL, "右上" to ControlButton.TR, "左下" to ControlButton.BL, "右下" to ControlButton.BR).forEach { (name, bit) ->
                addView(pclCheck(name, b.corners and bit != 0).apply {
                    setOnCheckedChangeListener { _, on -> b.corners = if (on) b.corners or bit else b.corners and bit.inv(); changed() }
                })
            }
        })
        slider("宽度", ControlButton.MIN_SIZE.toInt(), ControlButton.MAX_SIZE.toInt(), b.w.toInt(), " dp") { b.importedBounds = null; b.w = it.toFloat() }
        slider("高度", ControlButton.MIN_SIZE.toInt(), ControlButton.MAX_SIZE.toInt(), b.h.toInt(), " dp") { b.importedBounds = null; b.h = it.toFloat() }
        slider("不透明度", 0, 100, b.opacity, "%") { b.opacity = it }

        fun palette(title: String, reset: String? = null, onReset: () -> Unit = {}, pick: (Int) -> Unit) {
            box.addView(label(title))
            val swatches = LinearLayout(this)
            if (reset != null) swatches.addView(TextView(this).apply {
                text = reset; textSize = 12f; setTextColor(0xFF404040.toInt()); gravity = Gravity.CENTER; setPadding(dp(8), 0, dp(8), 0)
                background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setStroke(dp(1), 0xFFBBBBBB.toInt()) }
                setOnClickListener { onReset(); changed() }
            }, LinearLayout.LayoutParams(-2, dp(28)).apply { marginEnd = dp(8) })
            COLORS.forEach { c ->
                swatches.addView(View(this).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF000000.toInt() or c); setStroke(dp(1), 0xFFBBBBBB.toInt()) }
                    setOnClickListener { pick(c); changed() }
                }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(8) })
            }
            box.addView(HorizontalScrollView(this).apply { addView(swatches) })
        }
        palette("底色") { b.color = it }
        palette("文字颜色") { b.textColor = it }
        slider("文字大小", 8, 30, b.fontSize, " sp") { b.fontSize = it }
        check(box, "粗体", b.bold) { b.bold = it }

        section("按下时")
        slider("按下不透明度", 0, 100, b.downOpacity(), "%") { b.pressedOpacity = it }
        palette("按下底色", "同底色", { b.pressedColor = -1 }) { b.pressedColor = it }

        // 触发动作
        section("按下后触发")
        val typeSpin = spinner(ActionType.entries.map { it.label }, b.action.ordinal)
        box.addView(typeSpin)
        fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val stickRow = column()
        slider("摇杆死区", 0, 90, b.deadZone, "%", stickRow) { b.deadZone = it }
        listOf("右", "右下", "下", "左下", "左", "左上", "上", "右上").forEachIndexed { index, direction ->
            fun caption() = direction + "  " + b.stickKeys[index].joinToString(" + ") { Keys.byScancode(it)?.name ?: it.toString() }
            lateinit var button: TextView
            button = pclPicker {
                KeyPicker.show(this, "摇杆向$direction（最多两键）", b.stickKeys[index], multi = true, onDismiss = ::hideBars) { scans ->
                    b.stickKeys = b.stickKeys.toMutableList().apply { this[index] = scans.take(2) }
                    button.text = caption()
                    changed()
                }
            }
            button.text = caption()
            stickRow.addView(button)
        }
        val keyRow = column()
        // 选键：点开弹出整块键盘平铺选择
        fun keyText(s: Int) = if (s == 0) "无" else Keys.byScancode(s)?.name ?: "键 $s"
        lateinit var key1Btn: TextView
        lateinit var key2Btn: TextView
        key1Btn = pclPicker {
            KeyPicker.show(this, "选择按键", listOf(b.scancode), multi = false, onDismiss = ::hideBars) { (s) ->
                follow { Keys.byScancode(s)?.let { b.scancode = it.scancode; b.keycode = it.keycode } }
            }
        }
        keyRow.addView(key1Btn)
        // 第二个键：同时按（斜向键 W+A 这类）
        keyRow.addView(label("同时按第二个键（可选）"))
        key2Btn = pclPicker {
            KeyPicker.show(this, "同时按的第二个键", listOf(b.scancode2), multi = false,
                extra = "不设置" to { follow { b.scancode2 = 0; b.keycode2 = 0 } }, onDismiss = ::hideBars) { (s) ->
                follow { Keys.byScancode(s)?.let { b.scancode2 = it.scancode; b.keycode2 = it.keycode } }
            }
        }
        keyRow.addView(key2Btn)
        refreshers += { key1Btn.text = keyText(b.scancode); key2Btn.text = keyText(b.scancode2) }
        lateinit var showWhenBtn: TextView
        check(keyRow, "平时隐藏，按住指定键时才显示（斜向键）", b.autoShow) { b.autoShow = it; showWhenBtn.visibility = if (it) View.VISIBLE else View.GONE }
        showWhenBtn = TextView(this).apply {
            textSize = 13f; setTextColor(BLUE); setPadding(dp(32), dp(2), 0, dp(8))
            visibility = if (b.autoShow) View.VISIBLE else View.GONE
            setOnClickListener { pickShowKeys(b) { changed() } }
        }
        refreshers += {
            showWhenBtn.text = "按住这些键时显示：" + b.triggerKeys().joinToString("、") { Keys.byScancode(it)?.name ?: "键 $it" }
                .ifEmpty { "（未设置）" } + (if (b.showKeys.isEmpty()) "（默认 = 本按钮的键）" else "") + "　› 修改"
        }
        keyRow.addView(showWhenBtn)

        val mouseRow = spinner(listOf("左键", "中键", "右键"), b.mouseButton - 1) { i -> follow { b.mouseButton = i + 1 } }

        val wheelRow = column()
        wheelRow.addView(spinner(listOf("向上滚", "向下滚"), if (b.wheel > 0) 0 else 1) { i -> follow { b.wheel = if (i == 0) 1 else -1 } })
        lateinit var syncRepeat: () -> Unit
        check(wheelRow, "按住连续滚动（不勾 = 每按一次滚一格）", b.mode == TriggerMode.REPEAT) {
            b.mode = if (it) TriggerMode.REPEAT else TriggerMode.TAP; syncRepeat()
        }

        val textRow = column()
        textRow.addView(pclField(b.text, "要发送的文字，如 /home、gg").apply {
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    val auto = b.label == b.keyName()
                    b.text = s.toString()
                    if (auto) labelEdit.setText(b.keyName())
                    changed()
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            })
        })
        check(textRow, "先按 T 打开聊天，输完自动回车发送（不勾 = 只输入文字）", b.textEnter) { b.textEnter = it }

        val launcherRow = spinner(LauncherEvent.entries.map { it.label }, b.launcher.ordinal) { i -> follow { b.launcher = LauncherEvent.entries[i] } }

        val groupRow = column()
        groupRow.addView(spinner(GroupOp.entries.map { it.label + "图层" }, b.groupOp.ordinal) { i -> b.groupOp = GroupOp.entries[i]; changed() })
        groupRow.addView(label("目标图层（可多选）"))
        current.layers().forEach { layer ->
            check(groupRow, layerLabel(layer), layer in b.targets()) { on ->
                follow { b.setTargets(if (on) b.targets() + layer else b.targets() - layer) }
            }
        }

        val modeRow = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            val tips = mapOf(TriggerMode.HOLD to "按住", TriggerMode.TAP to "单击", TriggerMode.LOCK to "锁定", TriggerMode.REPEAT to "连点")
            TriggerMode.entries.forEach { m ->
                addView(pclRadio(tips[m]!!).apply {
                    id = View.generateViewId(); tag = m
                    if (m == b.mode) isChecked = true
                })
            }
            setOnCheckedChangeListener { g, id -> b.mode = g.findViewById<View>(id).tag as TriggerMode; syncRepeat(); changed() }
        }
        val modeTip = label("按住：按着才算按下　单击：松手时点一下　锁定：按一下保持、再按松开　连点：按住时反复点击")
        val repeatRow = column()
        slider("连点间隔", 30, 1000, b.repeatMs, " ms", repeatRow) { b.repeatMs = it }
        listOf(stickRow, keyRow, mouseRow, wheelRow, textRow, launcherRow, groupRow, modeRow, modeTip, repeatRow).forEach(box::addView)

        syncRepeat = {
            val rep = b.mode == TriggerMode.REPEAT && b.action in setOf(ActionType.KEY, ActionType.MOUSE, ActionType.WHEEL)
            repeatRow.visibility = if (rep) View.VISIBLE else View.GONE
        }
        fun syncRows() {
            fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
            show(stickRow, b.action == ActionType.STICK)
            show(keyRow, b.action == ActionType.KEY)
            show(mouseRow, b.action == ActionType.MOUSE)
            show(wheelRow, b.action == ActionType.WHEEL)
            show(textRow, b.action == ActionType.TEXT)
            show(launcherRow, b.action == ActionType.LAUNCHER)
            show(groupRow, b.action == ActionType.GROUP)
            show(modeRow, b.action == ActionType.KEY || b.action == ActionType.MOUSE)
            show(modeTip, b.action == ActionType.KEY || b.action == ActionType.MOUSE)
            syncRepeat()
        }
        typeSpin.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val t = ActionType.entries[pos]
                if (b.action != t) follow {
                    val old = b.action
                    b.action = t
                    // 滚轮只有「一格 / 连续」两种；从滚轮换回按键时恢复成按住
                    if (t == ActionType.WHEEL && b.mode != TriggerMode.REPEAT) b.mode = TriggerMode.TAP
                    if (old == ActionType.WHEEL) { b.mode = TriggerMode.HOLD; modeRow.check(modeRow.getChildAt(0).id) }
                }
                syncRows()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        syncRows()

        // 控件规则
        section("控件规则")
        box.addView(label("显示场景"))
        box.addView(spinner(Visibility.entries.map { it.label }, b.visibility.ordinal) { i -> b.visibility = Visibility.entries[i]; changed() })
        box.addView(label("所属图层（在顶部「图层」中新增或管理）"))
        val names = current.layers().filterNot { it in current.lockedLayers }
        box.addView(spinner(names.map(::layerLabel), names.indexOf(b.group).coerceAtLeast(0)) { i ->
            val next = names[i]
            if (next != b.group) {
                val order = current.layers()
                b.group = next
                current.setLayers(order)
                changed()
            }
        })
        check(box, "滑动联动：手指从别的按钮滑进来就按下（十字键、斜向键靠它）", b.swipe) { b.swipe = it }
        check(box, "触摸穿透：按住按钮的同时滑动还能转视角", b.passThrough) { b.passThrough = it }
        check(box, "游戏中可长按拖动位置", b.movable) { b.movable = it }

        refreshers.forEach { it() }
        box.setPadding(dp(6), 0, dp(10), dp(8))
        // 面板靠右放、半宽，左边留出画布能实时看到改动
        PclMsgBox.Builder(this).setTitle("按钮属性")
            .setView(ScrollView(this).apply { isVerticalFadingEdgeEnabled = true; addView(box) })
            .setPositiveButton("完成")
            .setNegativeButton("删除此按钮") { current.buttons.remove(b); editor.selected = null; refresh() }
            .setSide(0.48f)
            .setOnDismiss {
                hideBars()
                layers.render()
                if (!editor.editable(b)) editor.selected = null
                editor.invalidate()
                showStatus(editor.selected)
            }
            .show()
    }

    private fun pickShowKeys(b: ControlButton, done: () -> Unit) {
        KeyPicker.show(this, "按住哪些键时显示（可多选，任意一个即可）", b.triggerKeys(), multi = true,
            extra = "恢复默认" to { b.showKeys = mutableListOf(); done() }, onDismiss = ::hideBars) {
            b.showKeys = it.toMutableList(); done()
        }
    }



    private fun spinner(items: List<String>, selection: Int, onPick: ((Int) -> Unit)? = null) = pclCombo(items).apply {
        setSelection(selection.coerceIn(0, items.size - 1), false)
        if (onPick != null) onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = onPick(pos)
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    // ---------- 导入 / 导出 ----------

    private fun exportFile() {
        if (current.buttons.isEmpty()) return hint("还没有按钮")
        val name = pclField(current.name, "我的布局")
        PclMsgBox.Builder(this).setTitle("导出布局")
            .setView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(8), 0, dp(8), 0)
                addView(TextView(context).apply { text = "布局名称"; textSize = 13f; setTextColor(Pcl.COLOR1); setPadding(0, 0, 0, dp(4)) })
                addView(name)
            })
            .setOnDismiss { hideBars() }
            .setPositiveButton("选择保存位置") {
                current.name = name.text.toString().trim().ifEmpty { "我的布局" }; markDirty()
                host.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, "${current.name}.json"), REQ_EXPORT)
            }.setNegativeButton("取消").show()
    }

    private fun importFile() {
        host.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream")), REQ_IMPORT)
    }

    fun result(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQ_IMPORT && requestCode != REQ_EXPORT) return
        val uri = data?.data ?: return
        if (resultCode != android.app.Activity.RESULT_OK) return
        runCatching {
            when (requestCode) {
                REQ_EXPORT -> {
                    contentResolver.openOutputStream(uri, "wt")!!.use { it.write(current.toJson().toByteArray()) }
                    hint("已导出「${current.name}」")
                }
                REQ_IMPORT -> {
                    val text = contentResolver.openInputStream(uri)!!.use(LayoutImport::read)
                    val result = LayoutImport.parse(this, text)
                    current = result.layout
                    refresh()
                    hint(result.report.ifBlank { "已导入「${current.name}」，${current.buttons.size} 个按钮" })
                }
            }
        }.onFailure {
            PclMsgBox.Builder(this).setTitle(if (requestCode == REQ_EXPORT) "导出失败" else "导入失败")
                .setMessage(it.message ?: it.javaClass.simpleName).setPositiveButton("确定").setOnDismiss { hideBars() }.show()
        }
    }

    private fun pickPreset() {
        PclMsgBox.Builder(this).setTitle("预设布局（会替换当前所有按钮）")
            .setItems(Presets.all.map { it.first }.toTypedArray()) { i -> current = Presets.all[i].second(); refresh() }
            .setNegativeButton("取消").setOnDismiss { hideBars() }.show()
    }
}
