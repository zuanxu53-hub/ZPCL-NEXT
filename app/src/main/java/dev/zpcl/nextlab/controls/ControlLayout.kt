package dev.zpcl.nextlab.controls

import org.json.JSONArray
import org.json.JSONObject

/**
 * 控件布局文件（.json）。尺寸和位置都按 dp 存；位置 = 锚点 + 偏移。
 * 锚点是屏幕的左/中/右 × 上/下，按钮中心相对锚点偏移 offsetX/offsetY（dp）。
 * 这样换了屏幕大小，贴在同一个角上的一组按钮仍然挨在一起，不会被按比例拉开。
 *
 * {
 *   "format": "zpcl-controls", "version": 3, "name": "我的布局", "hiddenGroups": ["工具"],
 *   "buttons": [{
 *     "label": "W", "anchorX": "left", "anchorY": "bottom", "offsetX": 99, "offsetY": -101, "w": 58, "h": 58,
 *     "radius": 0, "corners": 15, "color": "#000000", "opacity": 45, "textColor": "#FFFFFF",
 *     "fontSize": 13, "bold": true, "pressedColor": "#000000", "pressedOpacity": 80,
 *     "visibility": "always", "group": "", "swipe": true, "passThrough": false, "movable": false, "autoShow": false,
 *     "action": { "type": "key", "scancode": 26, "keycode": 119, "mode": "hold" }
 *   }]
 * }
 *
 * 样式：corners 位掩码 1 左上 2 右上 4 右下 8 左下；pressedColor / pressedOpacity 省略时 = 底色、不透明度 +35。
 *
 * 规则（参考 ZL 的 visibilityType / isSwipple / isPenetrable / 控件层，FCL 的 autoClick / pointerFollow / movable / bindViewGroup）：
 *   visibility  —— always 始终；in_game 只在游戏中（鼠标被捕获、转视角时）；in_menu 只在菜单/物品栏（鼠标释放时）
 *   group       —— 所属分组名；hiddenGroups 里的分组开局隐藏，由 group 类动作切换
 *   swipe       —— 滑动联动：手指从别的按钮滑进来就按下，滑出去就松开
 *   passThrough —— 触摸穿透：按住按钮的同时，这根手指滑动还能转视角
 *   movable     —— 游戏中长按可拖动位置
 *   autoShow    —— 平时隐藏，别的按钮按住了指定键才出现（斜向键）；showWhen 为触发键 scancode 列表，省略 = 用自己的键
 *
 * action.type：
 *   key      —— scancode / keycode 为 SDL 键值；scancode2 / keycode2 可选，同时按第二个键
 *   mouse    —— button：1 左 2 中 3 右
 *   key / mouse 的 mode：hold 按住；tap 松手时点一下；lock 按一下锁定再按松开；repeat 按住连点（repeatMs 间隔）
 *   wheel    —— amount：正数向上；mode：tap 滚一格，repeat 按住连续滚（repeatMs）
 *   text     —— text：要发送的文字；enter：true 时先按 T 打开聊天，输完回车发送（发命令、常用语）
 *   launcher —— event：ime 呼出输入法，menu 打开启动器菜单，mouse_mode 切换鼠标/触屏模式
 *   group    —— op：toggle / show / hide；target：分组名
 *   toggle   —— 显示/隐藏全部控件
 */
enum class TriggerMode(val id: String, val label: String) {
    HOLD("hold", "按住"), TAP("tap", "单击"), LOCK("lock", "锁定"), REPEAT("repeat", "连点");

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: HOLD }
}

enum class ActionType(val id: String, val label: String) {
    KEY("key", "键盘按键"), MOUSE("mouse", "鼠标按键"), WHEEL("wheel", "鼠标滚轮"),
    TEXT("text", "发送文字/命令"), LAUNCHER("launcher", "启动器功能"), GROUP("group", "显示/隐藏图层"),
    TOGGLE("toggle", "显示/隐藏全部控件"), STICK("stick", "虚拟摇杆"), DECORATION("decoration", "装饰（不响应触摸）");

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: KEY }
}

enum class Visibility(val id: String, val label: String, val tag: String) {
    ALWAYS("always", "始终显示", ""), IN_GAME("in_game", "只在游戏中（转视角时）", "游戏中"), IN_MENU("in_menu", "只在菜单/物品栏界面", "菜单中");

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: ALWAYS }
}

enum class LauncherEvent(val id: String, val label: String, val short: String) {
    IME("ime", "呼出输入法", "键盘"), MENU("menu", "打开启动器菜单", "菜单"), MOUSE_MODE("mouse_mode", "切换鼠标/触屏模式", "鼠标");

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: IME }
}

enum class GroupOp(val id: String, val label: String) {
    TOGGLE("toggle", "切换"), SHOW("show", "显示"), HIDE("hide", "隐藏");

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: TOGGLE }
}

enum class ButtonGesture(val label: String) {
    PRESS("按下"), CLICK("单击"), LONG_PRESS("长按"), DOUBLE_CLICK("双击")
}

class ControlButton(
    var label: String = "按钮",
    /** 锚点：0 左/上，1 中，2 右/下。 */
    var ax: Int = 1,
    var ay: Int = 1,
    /** 按钮中心相对锚点的偏移（dp）。 */
    var ox: Float = 0f,
    var oy: Float = 0f,
    var w: Float = 56f,
    var h: Float = 56f,
    /** 圆角：0 直角，100 胶囊/圆形（占短边一半的百分比）。 */
    var radius: Int = 0,
    /** 圆角作用在哪几个角：1 左上 2 右上 4 右下 8 左下。 */
    var corners: Int = ALL_CORNERS,
    var color: Int = 0x000000,
    var opacity: Int = 45,
    /** 文字颜色。 */
    var textColor: Int = 0xFFFFFF,
    var action: ActionType = ActionType.KEY,
    var scancode: Int = Keys.SPACE.scancode,
    var keycode: Int = Keys.SPACE.keycode,
    var mode: TriggerMode = TriggerMode.HOLD,
    var mouseButton: Int = 1,
    var wheel: Int = 1,
    /** 同时按的第二个键（0 = 无）。 */
    var scancode2: Int = 0,
    var keycode2: Int = 0,
    /** 平时隐藏，相关键被按住时才显示。 */
    var autoShow: Boolean = false,
    /** autoShow 时：按住这些键（scancode，任意一个）就显示；空 = 用本按钮自己的键。 */
    var showKeys: MutableList<Int> = mutableListOf(),
    // ---- 样式 ----
    var fontSize: Int = 13,
    var bold: Boolean = true,
    /** 按下时的底色 / 不透明度，-1 = 跟随（底色不变、不透明度 +35）。 */
    var pressedColor: Int = -1,
    var pressedOpacity: Int = -1,
    // ---- 规则 ----
    var visibility: Visibility = Visibility.ALWAYS,
    var group: String = "",
    var swipe: Boolean = true,
    var passThrough: Boolean = false,
    var movable: Boolean = false,
    // ---- 动作参数 ----
    var repeatMs: Int = 100,
    var text: String = "",
    var textEnter: Boolean = true,
    var launcher: LauncherEvent = LauncherEvent.IME,
    var groupOp: GroupOp = GroupOp.TOGGLE,
    var target: String = "",
    var importedBounds: ImportedBounds? = null,
    var deadZone: Int = 20,
    var stickLockThreshold: Float? = null,
    var stickLockKeys: List<Int> = emptyList(),
    var stickKeys: List<List<Int>> = Stick.defaults,
    var additionalTargets: List<String> = emptyList(),
    var gesture: ButtonGesture = ButtonGesture.PRESS,
    var zlStyle: ZlAppearance? = null,
    var extraActions: List<ControlButton> = emptyList(),
) {
    // 旧格式 target 为空代表未绑定；基础层使用 additionalTargets 中显式的空字符串。
    fun targets() = (listOfNotNull(target.takeIf { it.isNotBlank() }) + additionalTargets).distinct()

    fun setTargets(names: List<String>) {
        target = names.firstOrNull { it.isNotBlank() }.orEmpty()
        additionalTargets = names.distinct().filter { it.isEmpty() || it != target }
    }

    fun changeGroups(hidden: MutableSet<String>) {
        for (name in targets()) {
            when (groupOp) {
                GroupOp.TOGGLE -> if (!hidden.remove(name)) hidden.add(name)
                GroupOp.SHOW -> hidden.remove(name)
                GroupOp.HIDE -> hidden.add(name)
            }
        }
    }

    fun actions(): List<ControlButton> = if (extraActions.isEmpty()) listOf(this) else listOf(this) + extraActions

    fun copy() = fromJson(toJson())

    /** 这个按钮会按下的键（scancode）。 */
    fun keys(): Set<Int> = if (action != ActionType.KEY) emptySet() else setOfNotNull(scancode, scancode2.takeIf { it != 0 })

    fun triggerKeys(): Set<Int> = if (showKeys.isEmpty()) keys() else showKeys.toSet()

    private fun name(s: Int) = (Keys.byScancode(s)?.name ?: "键 $s").removePrefix("左 ")

    fun downColor() = if (pressedColor >= 0) pressedColor else color
    fun downOpacity() = if (pressedOpacity >= 0) pressedOpacity else (opacity + 35).coerceAtMost(100)

    /** 中心点像素坐标。 */
    fun cx(screenW: Float, density: Float) = ax * screenW / 2 + ox * density
    fun cy(screenH: Float, density: Float) = ay * screenH / 2 + oy * density

    /** 按中心像素坐标重新定位：落在哪个三分之一就锚到哪边，[forceAx]/[forceAy] 可指定。 */
    fun place(cx: Float, cy: Float, screenW: Float, screenH: Float, density: Float, forceAx: Int? = null, forceAy: Int? = null) {
        // 横向分三段（物品栏两侧要锚中间）；纵向只分上下两半，避免十字键上键锚到中间、其余锚到底边而被拉开
        ax = forceAx ?: third(cx, screenW); ay = forceAy ?: (if (cy < screenH / 2) 0 else 2)
        ox = (cx - ax * screenW / 2) / density; oy = (cy - ay * screenH / 2) / density
    }

    fun anchorName(): String = arrayOf("上", "中", "下")[ay] + arrayOf("左", "中", "右")[ax]

    /** 按钮上直接显示的原键名：T 就写 T，鼠标左键就写左键。 */
    fun keyName(): String = when (action) {
        ActionType.KEY -> name(scancode) + (if (scancode2 != 0) "+" + name(scancode2) else "")
        ActionType.MOUSE -> when (mouseButton) { 1 -> "左键"; 2 -> "中键"; else -> "右键" }
        ActionType.WHEEL -> if (wheel > 0) "滚轮上" else "滚轮下"
        ActionType.TEXT -> text.ifBlank { "文字" }.take(10)
        ActionType.LAUNCHER -> launcher.short
        ActionType.GROUP -> targets().firstOrNull()?.let(::layerLabel) ?: "图层"
        ActionType.STICK -> "摇杆"
        ActionType.DECORATION -> "装饰"
        ActionType.TOGGLE -> "隐藏"
    }

    /** 编辑时角标显示的规则。 */
    fun tags(): List<String> = buildList {
        if (group.isNotBlank()) add("[$group]")
        if (visibility != Visibility.ALWAYS) add(visibility.tag)
        if (mode == TriggerMode.REPEAT && action in setOf(ActionType.KEY, ActionType.MOUSE, ActionType.WHEEL)) add("连点")
        if (mode == TriggerMode.LOCK && action in setOf(ActionType.KEY, ActionType.MOUSE)) add("锁定")
        if (passThrough) add("穿透")
        if (movable) add("可拖")
        if (extraActions.isNotEmpty()) add("多动作")
        actions().map { it.gesture }.distinct().filter { it != ButtonGesture.PRESS }.forEach { add(it.label) }
    }

    fun describe(): String =
        if (extraActions.isEmpty() && gesture == ButtonGesture.PRESS) describeSingle()
        else actions().joinToString(" · ") { it.gesture.label + " " + it.describeSingle() }

    private fun describeSingle(): String {
        val m = if (mode == TriggerMode.REPEAT) "连点 ${repeatMs}ms" else mode.label
        val main = when (action) {
            ActionType.KEY -> keyName() + "（$m）" + (if (autoShow) " · 按相关键才显示" else "")
            ActionType.MOUSE -> when (mouseButton) { 1 -> "鼠标左键"; 2 -> "鼠标中键"; else -> "鼠标右键" } + "（$m）"
            ActionType.WHEEL -> (if (wheel > 0) "滚轮向上" else "滚轮向下") + (if (mode == TriggerMode.REPEAT) "（按住连续 ${repeatMs}ms）" else "（一格）")
            ActionType.TEXT -> (if (textEnter) "发送「" else "输入「") + text + "」"
            ActionType.LAUNCHER -> launcher.label
            ActionType.GROUP -> groupOp.label + "图层「" + targets().joinToString("、", transform = ::layerLabel) + "」"
            ActionType.STICK -> "八向摇杆（死区 $deadZone%）" + if (stickLockThreshold != null) " · 前进锁" else ""
            ActionType.DECORATION -> "装饰"
            ActionType.TOGGLE -> "显示/隐藏全部控件"
        }
        val rules = buildList {
            if (visibility != Visibility.ALWAYS) add(visibility.label)
            if (group.isNotBlank()) add("图层 $group")
            if (passThrough) add("穿透")
            if (movable) add("可拖动")
            if (!swipe) add("不滑动联动")
        }
        return if (rules.isEmpty()) main else main + " · " + rules.joinToString(" · ")
    }

    fun toJson(): JSONObject = JSONObject()
        .also { o -> importedBounds?.let { o.put("importedBounds", it.json()) } }
        .also { o -> zlStyle?.let { o.put("zlStyle", it.json()) } }
        .put("label", label).put("anchorX", AX[ax]).put("anchorY", AY[ay])
        .put("offsetX", ox.toDouble()).put("offsetY", oy.toDouble())
        .put("w", w.toDouble()).put("h", h.toDouble()).put("radius", radius).put("corners", corners)
        .put("color", hex(color)).put("opacity", opacity)
        .put("textColor", hex(textColor)).put("fontSize", fontSize).put("bold", bold)
        .also { if (pressedColor >= 0) it.put("pressedColor", hex(pressedColor)) }
        .also { if (pressedOpacity >= 0) it.put("pressedOpacity", pressedOpacity) }
        .put("visibility", visibility.id).put("group", group)
        .put("swipe", swipe).put("passThrough", passThrough).put("movable", movable)
        .also { if (autoShow) it.put("autoShow", true) }
        .also { if (autoShow && showKeys.isNotEmpty()) it.put("showWhen", JSONArray(showKeys)) }
        .also { o ->
            if (gesture != ButtonGesture.PRESS) o.put("gesture", gesture.name)
            if (extraActions.isNotEmpty()) o.put("extraActions", JSONArray().also { list ->
                for (part in extraActions) list.put(JSONObject().put("gesture", part.gesture.name)
                    .put("action", part.toJson().getJSONObject("action")))
            })
        }
        .put("action", JSONObject().put("type", action.id).also {
            when (action) {
                ActionType.KEY -> {
                    it.put("scancode", scancode).put("keycode", keycode).put("mode", mode.id)
                    if (scancode2 != 0) it.put("scancode2", scancode2).put("keycode2", keycode2)
                }
                ActionType.MOUSE -> it.put("button", mouseButton).put("mode", mode.id)
                ActionType.WHEEL -> it.put("amount", wheel).put("mode", if (mode == TriggerMode.REPEAT) "repeat" else "tap")
                ActionType.TEXT -> it.put("text", text).put("enter", textEnter)
                ActionType.LAUNCHER -> it.put("event", launcher.id)
                ActionType.GROUP -> {
                    it.put("op", groupOp.id).put("target", target)
                    if (additionalTargets.isNotEmpty()) it.put("additionalTargets", JSONArray(additionalTargets))
                }
                ActionType.STICK -> {
                    it.put("deadZone", deadZone).put("directions", JSONArray().also { rows ->
                        stickKeys.forEach { keys -> rows.put(JSONArray(keys)) }
                    })
                    if (stickLockThreshold != null) it.put("lockThreshold", stickLockThreshold)
                        .put("lockKeys", JSONArray(stickLockKeys))
                }
                ActionType.DECORATION, ActionType.TOGGLE -> Unit
            }
            if (mode == TriggerMode.REPEAT && action in setOf(ActionType.KEY, ActionType.MOUSE, ActionType.WHEEL)) it.put("repeatMs", repeatMs)
        })

    companion object {
        private fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)
        private fun color(o: JSONObject, k: String, def: Int) =
            if (!o.has(k)) def else runCatching { Integer.parseInt(o.getString(k).removePrefix("#"), 16) }.getOrDefault(def)

        fun fromJson(o: JSONObject): ControlButton {
            val a = o.optJSONObject("action") ?: JSONObject()
            val type = ActionType.of(a.optString("type", "key"))
            fun dimension(key: String): Float {
                val value = o.optDouble(key, 56.0).toFloat()
                return if (o.has("importedBounds")) value.coerceIn(1f,8192f) else value.coerceIn(MIN_SIZE,MAX_SIZE)
            }
            return ControlButton(
                gesture = ButtonGesture.entries.find { it.name == o.optString("gesture") } ?: ButtonGesture.PRESS,
                extraActions = o.optJSONArray("extraActions")?.let { list ->
                    require(list.length() <= 63) { "单个控件的动作过多。" }
                    List(list.length()) { i ->
                        val part = list.getJSONObject(i)
                        require(!part.has("extraActions") && part.has("action"))
                        fromJson(part)
                    }
                }.orEmpty(),
                zlStyle = o.optJSONObject("zlStyle")?.let { ZlAppearance(it) },
                label = o.optString("label", "按钮"),
                w = dimension("w"),
                h = dimension("h"),
                radius = o.optInt("radius", 0).coerceIn(0, 100),
                corners = o.optInt("corners", ALL_CORNERS) and ALL_CORNERS,
                color = color(o, "color", 0x000000),
                opacity = o.optInt("opacity", 45).coerceIn(0, 100),
                textColor = color(o, "textColor", 0xFFFFFF),
                action = type,
                scancode = a.optInt("scancode", Keys.SPACE.scancode),
                keycode = a.optInt("keycode", Keys.SPACE.keycode),
                mode = TriggerMode.of(a.optString("mode", if (type == ActionType.WHEEL) "tap" else "hold")),
                mouseButton = a.optInt("button", 1).coerceIn(1, 3),
                wheel = if (a.optInt("amount", 1) < 0) -1 else 1,
                scancode2 = a.optInt("scancode2", 0),
                keycode2 = a.optInt("keycode2", 0),
                autoShow = o.optBoolean("autoShow", false),
                showKeys = (o.optJSONArray("showWhen") ?: JSONArray()).let { arr -> MutableList(arr.length()) { arr.optInt(it) }.filter { it > 0 }.toMutableList() },
                fontSize = o.optInt("fontSize", 13).coerceIn(8, 30),
                bold = o.optBoolean("bold", true),
                pressedColor = color(o, "pressedColor", -1),
                pressedOpacity = o.optInt("pressedOpacity", -1).let { if (it < 0) -1 else it.coerceIn(0, 100) },
                visibility = Visibility.of(o.optString("visibility", "always")),
                group = o.optString("group", ""),
                swipe = o.optBoolean("swipe", true),
                passThrough = o.optBoolean("passThrough", false),
                movable = o.optBoolean("movable", false),
                repeatMs = a.optInt("repeatMs", 100).coerceIn(30, 1000),
                text = a.optString("text", ""),
                textEnter = a.optBoolean("enter", true),
                launcher = LauncherEvent.of(a.optString("event", "ime")),
                groupOp = GroupOp.of(a.optString("op", "toggle")),
                importedBounds = o.optJSONObject("importedBounds")?.let(ImportedBounds::parse),
                deadZone = a.optInt("deadZone", 20).coerceIn(0,90),
                stickLockThreshold = a.optDouble("lockThreshold").takeIf { it.isFinite() }?.toFloat()?.coerceIn(0f, 3f),
                stickLockKeys = a.optJSONArray("lockKeys")?.let { keys ->
                    List(minOf(16, keys.length())) { keys.optInt(it) }.filter { it in 4..231 }.distinct()
                }.orEmpty(),
                stickKeys = a.optJSONArray("directions")?.let { rows ->
                    List(8) { i ->
                        val keys = rows.optJSONArray(i) ?: return@List Stick.defaults[i]
                        List(minOf(16, keys.length())) { keys.optInt(it) }.filter { it in 4..231 }.distinct()
                    }
                } ?: Stick.defaults,
                target = a.optString("target", ""),
                additionalTargets = a.optJSONArray("additionalTargets")?.let { arr ->
                    List(arr.length()) { arr.getString(it) }
                }.orEmpty(),
            ).apply {
                // 旧版本存的游戏动作名（攻击、跳跃…）一律换成原键名
                if (zlStyle == null && action != ActionType.DECORATION && (label.isBlank() || label in GAME_NAMES)) label = keyName()
                if (o.has("anchorX")) {
                    ax = AX.indexOf(o.optString("anchorX")).coerceAtLeast(0).let { if (it > 2) 1 else it }
                    ay = AY.indexOf(o.optString("anchorY")).coerceAtLeast(0).let { if (it > 2) 1 else it }
                    ox = o.optDouble("offsetX", 0.0).toFloat(); oy = o.optDouble("offsetY", 0.0).toFloat()
                } else {
                    // 第 1 版按屏幕比例存：按 780×360 dp 的横屏换算成锚点
                    val x = o.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f) * 780f
                    val y = o.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f) * 360f
                    place(x, y, 780f, 360f, 1f)
                }
            }
        }
        private val AX = listOf("left", "center", "right")
        private val AY = listOf("top", "center", "bottom")
        private fun third(v: Float, size: Float) = when { v < size / 3 -> 0; v > size * 2 / 3 -> 2; else -> 1 }
        private val GAME_NAMES = setOf("攻击", "使用", "潜行", "跳跃", "跳", "疾跑", "菜单", "聊天", "背包",
            "丢弃", "视角", "命令", "前进", "后退", "左移", "右移", "调试", "玩家列表", "物品栏")
        const val ALL_CORNERS = 15
        const val TL = 1; const val TR = 2; const val BR = 4; const val BL = 8
        const val MIN_SIZE = 24f
        const val MAX_SIZE = 240f
    }
}

internal fun layerLabel(name: String) = name.ifEmpty { "基础层" }

class ControlLayout(
    var name: String = "我的布局",
    val buttons: MutableList<ControlButton> = mutableListOf(),
    /** 开局隐藏的分组。 */
    val hiddenGroups: MutableSet<String> = mutableSetOf(),
    /** 从上到下。旧布局不主动重排，直到用户调整图层。空字符串表示未分组的基础层。 */
    val layerOrder: MutableList<String> = mutableListOf(),
    val lockedLayers: MutableSet<String> = mutableSetOf(),
    val layerScenes: MutableMap<String, Visibility> = mutableMapOf(),
) {
    fun resizeImported(width: Int, height: Int, density: Float) {
        if (width <= 0 || height <= 0) return
        resolveImported(width / density, height / density, density)
    }

    internal fun resolveImported(width: Float, height: Float, density: Float = 1f) {
        buttons.forEach { b -> b.importedBounds?.apply(b, width, height, density) }
        val composite = buttons.filter { it.action == ActionType.DECORATION }.mapTo(hashSetOf()) { it.group }
        separateImportedRows(if (composite.isEmpty()) buttons else buttons.filterNot { it.group in composite }, width)
    }

    fun inScene(b: ControlButton, scene: Visibility): Boolean {
        val layer = layerScenes[b.group] ?: Visibility.ALWAYS
        return (layer == Visibility.ALWAYS || layer == scene) &&
            (b.visibility == Visibility.ALWAYS || b.visibility == scene)
    }

    fun layers(): List<String> = (layerOrder + buttons.asReversed().map { it.group }).distinct().ifEmpty { listOf("") }
    fun groups(): List<String> = layers().filter { it.isNotBlank() }

    fun setLayers(topFirst: List<String>) {
        val order = topFirst.distinct()
        layerOrder.clear()
        layerOrder.addAll(order)
        val rank = order.withIndex().associate { it.value to it.index }
        buttons.sortByDescending { rank[it.group] ?: -1 }
    }

    fun insert(b: ControlButton, layer: String) {
        b.group = layer
        buttons.add(b)
        if (layerOrder.isNotEmpty()) setLayers(layers())
    }

    fun renameLayer(old: String, name: String) {
        val names = layers()
        require(old in names && name.isNotBlank() && name !in names && '|' !in name)
        buttons.forEach { b ->
            if (b.group == old) b.group = name
            for (part in b.actions()) if (old in part.targets()) part.setTargets(part.targets().map { if (it == old) name else it })
        }
        if (hiddenGroups.remove(old)) hiddenGroups.add(name)
        layerScenes.remove(old)?.let { layerScenes[name] = it }
        if (lockedLayers.remove(old)) lockedLayers.add(name)
        setLayers(names.map { if (it == old) name else it })
    }

    fun removeLayer(name: String) {
        val rest = layers() - name
        require(rest.isNotEmpty())
        buttons.removeAll { it.group == name }
        buttons.flatMap { it.actions() }.forEach { b -> if (name in b.targets()) b.setTargets(b.targets() - name) }
        hiddenGroups.remove(name)
        lockedLayers.remove(name)
        layerScenes.remove(name)
        setLayers(rest)
    }

    fun toJson(): String {
        val names = layers().toSet()
        return JSONObject()
            .put("format", FORMAT).put("version", 3).put("name", name)
            .put("layerScenes", JSONObject(layerScenes.mapValues { it.value.id }))
            .put("layerOrder", JSONArray(layerOrder))
            .put("lockedLayers", JSONArray(lockedLayers.filter { it in names }))
            .put("hiddenGroups", JSONArray(hiddenGroups.filter { it in names }))
            .put("buttons", JSONArray().also { a -> buttons.forEach { a.put(it.toJson()) } })
            .toString(2)
    }

    companion object {
        const val FORMAT = "zpcl-controls"

        /** 不是本格式的文件直接抛异常，由调用方提示。 */
        fun parse(text: String): ControlLayout {
            val o = JSONObject(text)
            require(o.optString("format") == FORMAT) { "不是 ZPCL 控件布局文件" }
            val list = o.optJSONArray("buttons") ?: JSONArray()
            fun names(key: String): List<String> {
                val rows = o.optJSONArray(key) ?: return emptyList()
                return List(rows.length()) { rows.optString(it) }.distinct()
            }
            return ControlLayout(o.optString("name", "我的布局"),
                MutableList(list.length()) { ControlButton.fromJson(list.getJSONObject(it)) },
                names("hiddenGroups").toMutableSet(), lockedLayers = names("lockedLayers").toMutableSet()
            ).apply {
                o.optJSONObject("layerScenes")?.let { scenes ->
                    scenes.keys().forEach { layerScenes[it] = Visibility.of(scenes.optString(it)) }
                }
                val order = names("layerOrder")
                if (order.isNotEmpty()) setLayers(order + buttons.map { it.group })
            }
        }
    }
}

data class Key(val name: String, val scancode: Int, val keycode: Int)

/** SDL3 的 scancode / keycode（26.3 起游戏按 scancode 认键）。 */
object Keys {
    private const val EXT = 0x40000000
    val SPACE = Key("空格", 44, 0x20)

    val all: List<Key> = buildList {
        for (i in 0 until 26) add(Key(('A' + i).toString(), 4 + i, 'a'.code + i))
        for (i in 1..9) add(Key(i.toString(), 29 + i, '0'.code + i))
        add(Key("0", 39, '0'.code))
        add(SPACE)
        add(Key("Esc", 41, 0x1B)); add(Key("回车", 40, 0x0D)); add(Key("退格", 42, 0x08)); add(Key("Tab", 43, 0x09))
        add(Key("左 Shift", 225, EXT or 225)); add(Key("左 Ctrl", 224, EXT or 224)); add(Key("左 Alt", 226, EXT or 226))
        add(Key("↑", 82, EXT or 82)); add(Key("↓", 81, EXT or 81)); add(Key("←", 80, EXT or 80)); add(Key("→", 79, EXT or 79))
        for (i in 1..12) add(Key("F$i", 57 + i, EXT or (57 + i)))
        add(Key("/", 56, '/'.code)); add(Key("-", 45, '-'.code)); add(Key("=", 46, '='.code))
        add(Key("[", 47, '['.code)); add(Key("]", 48, ']'.code)); add(Key(";", 51, ';'.code)); add(Key("`", 53, '`'.code))
        add(Key("\\", 49, '\\'.code)); add(Key("'", 52, '\''.code)); add(Key(",", 54, ','.code)); add(Key(".", 55, '.'.code))
        add(Key("Caps", 57, EXT or 57))
        add(Key("右 Shift", 229, EXT or 229)); add(Key("右 Ctrl", 228, EXT or 228)); add(Key("右 Alt", 230, EXT or 230))
        add(Key("PrtSc", 70, EXT or 70)); add(Key("ScrLk", 71, EXT or 71)); add(Key("Pause", 72, EXT or 72))
        add(Key("Ins", 73, EXT or 73)); add(Key("Home", 74, EXT or 74)); add(Key("PgUp", 75, EXT or 75))
        add(Key("Del", 76, 0x7F)); add(Key("End", 77, EXT or 77)); add(Key("PgDn", 78, EXT or 78))
    }

    fun byScancode(s: Int) = all.firstOrNull { it.scancode == s }
    fun byName(n: String) = all.firstOrNull { it.name == n }
}
