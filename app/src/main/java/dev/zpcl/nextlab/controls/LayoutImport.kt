// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab.controls

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream

internal data class ImportedLayout(val layout: ControlLayout, val report: String = "")

internal class LayoutImport(private val width: Float, private val height: Float, private val density: Float = 1f) {
    companion object {
        fun read(input: InputStream): String {
            val bytes = ByteArrayOutputStream()
            val buf = ByteArray(16384)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                require(bytes.size() + n <= 8 * 1024 * 1024) { "布局文件超过 8 MB。" }
                bytes.write(buf, 0, n)
            }
            return bytes.toString("UTF-8").removePrefix("\uFEFF")
        }

        fun parse(ctx: Context, text: String): ImportedLayout {
            val raw = text.removePrefix("\uFEFF")
            val obj = JSONObject(raw)
            if (obj.optString("format") == ControlLayout.FORMAT) return ImportedLayout(ControlLayout.parse(raw))
            val dm = ctx.resources.displayMetrics
            val density = ctx.applicationContext.resources.displayMetrics.density
            return LayoutImport(maxOf(dm.widthPixels, dm.heightPixels) / density,
                minOf(dm.widthPixels, dm.heightPixels) / density, density).convert(obj)
        }
    }

    private val layout = ControlLayout("")
    private val groups = mutableMapOf<String, String>()
    private val notes = linkedSetOf<String>()
    private var skipped = 0

    private fun JSONObject.objects(name: String): List<JSONObject> {
        val a = optJSONArray(name) ?: return emptyList()
        require(a.length() <= 4096) { "布局项目过多。" }
        return List(a.length()) { a.getJSONObject(it) }
    }
    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList()
        else List(length()) { optString(it) }.filter { it.isNotBlank() }
    private fun JSONObject.localized(name: String): String {
        val value = optJSONObject(name) ?: return optString(name)
        val strings = value.objects("matchQueue")
        return (strings.firstOrNull { it.optString("language_tag").equals("zh-CN", true) }
            ?: strings.firstOrNull { it.optString("language_tag") == "zh" })?.optString("value")
            ?.takeIf { it.isNotBlank() } ?: value.optString("default")
    }
    private fun JSONObject.num(name: String, fallback: Int = 0) =
        optDouble(name, fallback.toDouble()).toFloat().also { require(it.isFinite()) { "布局坐标无效。" } }

    private fun visibility(value: String) = when (value.lowercase()) {
        "menu" -> Visibility.IN_MENU
        else -> Visibility.of(value.lowercase())
    }

    fun convert(root: JSONObject): ImportedLayout {
        if (listOf("mControlDataList", "mDrawerDataList", "mJoystickDataList").any { root.optJSONArray(it) != null })
            return pojav(root)
        val zl = when {
            root.optJSONArray("viewGroups") != null -> false
            root.optJSONArray("layers") != null && (root.has("info") || root.has("editorVersion")) -> true
            else -> error("无法识别布局，请选择 ZPCL、FCL、ZL2 或 Pojav 的键位 JSON。")
        }
        val format = if (zl) "ZL2" else "FCL"
        layout.name = if (zl) root.optJSONObject("info")?.localized("name").orEmpty() else root.optString("name")
        val layers = root.objects(if (zl) "layers" else "viewGroups")
        val id = if (zl) "uuid" else "id"
        val names = mutableSetOf<String>()
        val labels = layers.mapIndexed { index, layer ->
            val base = layer.optString("name").ifBlank { "分组 ${index + 1}" }
            var label = base
            var n = 2
            while (!names.add(label)) label = "$base (${n++})"
            layer.optString(id).takeIf { it.isNotBlank() }?.let { groups[it] = label }
            if (layer.optBoolean("hide") || layer.optString("visibility").uppercase() in setOf("HIDDEN","INVISIBLE","GONE"))
                layout.hiddenGroups.add(label)
            val scene = visibility(layer.optString("visibilityType"))
            if (scene != Visibility.ALWAYS) layout.layerScenes[label] = scene
            label
        }
        val styles = root.objects(if (zl) "styles" else "buttonStyles").associateBy { it.optString(if (zl) "uuid" else "name") }
        val pads = root.objects("directionStyles").associateBy { it.optString("name") }
        for ((i, layer) in layers.withIndex()) {
            val data = if (zl) layer else layer.optJSONObject("viewData") ?: continue
            fun base(item: JSONObject, pad: Boolean): ControlButton {
                val b = ControlButton(group = labels[i])
                val info = item.optJSONObject("baseInfo") ?: item
                val pos = item.optJSONObject("position") ?: info
                val size = item.optJSONObject("buttonSize") ?: info
                val unit = if (zl) 10000f else 1000f
                val type = size.optString("type", size.optString("sizeType", "percentage")).lowercase()
                fun dimension(axis: String): Pair<Float, String> {
                    val percent = size.optJSONObject("percentage$axis")
                    val ref = if (zl) size.optString(axis.lowercase() + "Reference") else percent?.optString("reference")
                    if (zl && pad) return if (type == "dp") size.num("sizeDp", 200) to "dp"
                        else size.num("sizePercentage", 2500) / unit to "h"
                    if (type != "percentage") return size.num(if (zl) axis.lowercase() + "Dp" else "absolute$axis", 50) to "dp"
                    val amount = if (zl) size.num(axis.lowercase() + "Percentage", 1400) else percent?.num("size", 140) ?: 140f
                    return amount / unit to if (ref.equals("screen_width", true)) "w" else "h"
                }
                val w = dimension("Width")
                val h = if (pad) w else dimension("Height")
                val x = (pos.num(if (zl) "x" else "xPosition") / unit).coerceIn(0f, 1f)
                val y = (pos.num(if (zl) "y" else "yPosition") / unit).coerceIn(0f, 1f)
                b.importedBounds = ImportedBounds(x,y,w.first,h.first,w.second,h.second)
                b.importedBounds!!.apply(b,width,height)
                b.visibility = visibility(info.optString("visibilityType"))
                return b
            }
            for (item in data.objects(if (zl) "normalButtons" else "buttonList")) {
                val b = base(item, false)
                b.label = item.localized("text")
                val style = styles[item.optString(if (zl) "buttonStyle" else "style")]
                if (style != null) applyStyle(b, style.optJSONObject("lightStyle") ?: style, zl)
                val ok = if (zl) {
                    b.zlStyle = ZlAppearance(style?.optJSONObject("lightStyle") ?: style ?: JSONObject())
                    b.swipe = item.optBoolean("isSwipple")
                    b.passThrough = item.optBoolean("isPenetrable")
                    b.bold = item.optBoolean("textBold")
                    if (item.optBoolean("isToggleable")) b.mode = TriggerMode.LOCK
                    val events = item.objects("clickEvents")
                    if (events.isEmpty()) {
                        b.action = ActionType.DECORATION
                        true
                    } else zlAction(b, events)
                } else item.optJSONObject("event")?.let { fclAction(b, it) } == true
                if (ok) add(b) else skipped++
            }
            for (item in data.objects(if (zl) "joystickButtons" else "directionList")) {
                val style = pads[item.optString("style")]
                val rocker = zl || style?.optString("styleType")?.uppercase() in setOf("ROCKER","JOYSTICK")
                val gap = (style?.optJSONObject("buttonStyle")?.optInt("interval") ?: 0).coerceIn(0,450) / 1000f
                pad(base(item, true), item, zl, rocker, gap)
            }
            if (data.optJSONArray("textBoxes")?.length() ?: 0 > 0) notes.add("未导入装饰文本")
        }
        require(layout.buttons.isNotEmpty()) { "$format 布局中没有可转换的按键。" }
        layout.setLayers(if (zl) labels else labels.reversed())
        layout.resolveImported(width, height)
        if (skipped > 0) notes.add("跳过 $skipped 个不支持的按钮")
        return ImportedLayout(layout, (listOf("$format 转换了 ${layout.buttons.size} 个按钮") + notes).joinToString("，"))
    }

    private fun pojav(root: JSONObject): ImportedLayout {
        val scale = 100f / (root.num("scaledAt", 100).takeIf { it > 0f } ?: 100f)
        layout.name = root.optString("name")
        val main = "Pojav"
        val layers = mutableListOf(main)
        fun base(o: JSONObject, layer: String, parent: ControlButton? = null,
                 direction: String = "FREE", offset: Int = 0, stick: Boolean = false): ControlButton? {
            val game = o.optBoolean("displayInGame", true)
            val menu = o.optBoolean("displayInMenu", true)
            if (!game && !menu) { skipped++; return null }
            val anchor = parent?.importedBounds?.takeUnless { direction == "FREE" }
            val w = anchor?.w ?: (o.num("width", 50) * scale).coerceIn(1f, 8192f)
            val h = if (stick) w else anchor?.h ?: (o.num("height", 50) * scale).coerceIn(1f, 8192f)
            fun axis(horizontal: Boolean): String {
                val key = if (horizontal) "X" else "Y"
                val expr = if (anchor == null) {
                    o.optString("dynamic$key").ifBlank { o.optString(key.lowercase(), "0") }
                } else {
                    val original = if (horizontal) anchor.dynamicX else anchor.dynamicY
                    val delta = when (direction) {
                        "RIGHT" -> if (horizontal) offset else 0
                        "LEFT" -> if (horizontal) -offset else 0
                        "DOWN" -> if (horizontal) 0 else offset
                        "UP" -> if (horizontal) 0 else -offset
                        else -> 0
                    }
                    val size = if (horizontal) "width" else "height"
                    "($original) + $delta * (\${$size} + \${margin})"
                }
                return try {
                    PojavPosition(expr, width, height, w, h, density).dp()
                    expr
                } catch (_: IllegalArgumentException) {
                    notes.add("部分坐标公式不支持，已沿对应方向居中")
                    if (horizontal) "\${right}/2" else "\${bottom}/2"
                }
            }
            val b = ControlButton(label = o.optString("name"), group = layer,
                swipe = o.optBoolean("isSwipeable"), passThrough = o.optBoolean("passThruEnabled"),
                visibility = if (game && menu) Visibility.ALWAYS else if (game) Visibility.IN_GAME else Visibility.IN_MENU,
                mode = if (o.optBoolean("isToggle")) TriggerMode.LOCK else TriggerMode.HOLD,
                importedBounds = ImportedBounds(0f, 0f, w, h, "dp", "dp", dynamicX = axis(true), dynamicY = axis(false)))
            val bg = o.optLong("bgColor", 0x4D000000).toInt()
            b.color = bg and 0xffffff
            b.opacity = (bg ushr 24) * 100 / 255
            b.radius = o.optInt("cornerRadius").coerceIn(0,100)
            b.zlStyle = ZlAppearance(JSONObject().put("alpha", o.num("opacity", 1).coerceIn(0f,1f))
                .put("borderWidth", o.num("strokeWidth")).put("borderColor", o.optLong("strokeColor", -1)))
            return b
        }
        fun button(o: JSONObject, layer: String, parent: ControlButton? = null,
                   direction: String = "FREE", offset: Int = 0) {
            val b = base(o, layer, parent, direction, offset) ?: return
            val raw = o.optJSONArray("keycodes") ?: JSONArray().put(o.optInt("keycode"))
            require(raw.length() <= 64) { "Pojav 单个按键的动作过多。" }
            val codes = List(raw.length()) { raw.optInt(it) }.filter { it != 0 }.distinct()
            val parts = Parts(b)
            val mode = b.mode
            val keys = mutableListOf<String>()
            fun flush() { parts.keys(keys, ButtonGesture.PRESS, mode); keys.clear() }
            for (code in codes) {
                val key = when (code) {
                    -3 -> "GLFW_MOUSE_BUTTON_LEFT"
                    -4 -> "GLFW_MOUSE_BUTTON_RIGHT"
                    -6 -> "GLFW_MOUSE_BUTTON_MIDDLE"
                    -7 -> "launcher.event.scroll_up.single"
                    -8 -> "launcher.event.scroll_down.single"
                    else -> ImportedKeys.glfwName(code)
                }
                if (key != null) { keys.add(key); continue }
                flush()
                if (code !in listOf(-1,-2,-5,-9)) { notes.add("存在未知 Pojav 键码"); continue }
                parts.append(ButtonGesture.PRESS, TriggerMode.HOLD) {
                    it.action = if (code == -2) ActionType.TOGGLE else ActionType.LAUNCHER
                    it.launcher = when (code) {
                        -1 -> LauncherEvent.IME
                        -5 -> LauncherEvent.MOUSE_MODE
                        else -> LauncherEvent.MENU
                    }
                    true
                }
            }
            flush()
            if (!parts.finish()) {
                if (codes.isNotEmpty()) { skipped++; return }
                b.action = ActionType.DECORATION
            }
            add(b)
        }
        for (o in root.objects("mControlDataList")) button(o,main)
        for (o in root.objects("mJoystickDataList")) {
            val b = base(o, main, stick = true) ?: continue
            b.action = ActionType.STICK
            if (o.optBoolean("forwardLock")) b.stickLockThreshold = 0.3f
            add(b)
        }
        for ((index, drawer) in root.objects("mDrawerDataList").withIndex()) {
            val header = base(drawer.getJSONObject("properties"), main) ?: continue
            val layer = "抽屉 ${index+1} · ${header.label}"
            layers.add(layer)
            layout.hiddenGroups.add(layer)
            header.action = ActionType.GROUP
            header.target = layer
            add(header)
            val direction = drawer.optString("orientation","DOWN").uppercase()
            drawer.objects("buttonProperties").forEachIndexed { i, child -> button(child,layer,header,direction,i+1) }
        }
        require(layout.buttons.isNotEmpty()) { "Pojav 布局中没有可转换的控件。" }
        layout.setLayers(layers.reversed())
        layout.resolveImported(width,height,density)
        if (skipped > 0) notes.add("跳过 $skipped 个停用或无法识别的控件")
        return ImportedLayout(layout, (listOf("Pojav 转换了 ${layout.buttons.size} 个控件") + notes).joinToString("，"))
    }

    private fun add(b: ControlButton) {
        require(layout.buttons.size < 2048) { "布局按钮过多。" }
        if (b.zlStyle == null && b.label.isBlank()) b.label = b.keyName()
        layout.buttons.add(b)
    }

    private fun applyStyle(b: ControlButton, s: JSONObject, zl: Boolean) {
        fun color(key: String) = s.optLong(key).toInt()
        val fill = if (zl) "backgroundColor" else "fillColor"
        val pressed = if (zl) "pressedBackgroundColor" else "fillColorPressed"
        val text = if (zl) "contentColor" else "textColor"
        if (s.has(fill)) {
            b.color = color(fill) and 0xffffff
            b.opacity = ((color(fill) ushr 24) * 100 / 255).coerceAtLeast(if (zl) 0 else 5)
        }
        // FCL 常用只有描边的透明按键，当前控件没有描边，改用半透明底色。
        if (!zl && b.opacity == 5 && s.optInt("strokeWidth") > 0) {
            b.color = color("strokeColor") and 0xffffff
            b.opacity = 55
        }
        if (s.has(pressed)) {
            b.pressedColor = color(pressed) and 0xffffff
            b.pressedOpacity = ((color(pressed) ushr 24) * 100 / 255).coerceAtLeast(if (zl) 0 else 5)
        }
        if (s.has(text)) b.textColor = color(text) and 0xffffff
        b.fontSize = s.optInt(if (zl) "fontSize" else "textSize", 13).coerceIn(8,30)
        b.radius = (s.optInt("cornerRadius") / 5).coerceIn(0,100)
        s.optJSONObject("borderRadius")?.let { r ->
            b.corners = 0
            listOf("topStart","topEnd","bottomEnd","bottomStart").forEachIndexed { i, name ->
                val radius = r.optInt(name)
                if (radius > 0) b.corners = b.corners or (1 shl i)
                b.radius = maxOf(b.radius, radius.coerceIn(0,100))
            }
        }
    }

    private fun bind(b: ControlButton, codes: List<String>): Boolean {
        if (codes.isEmpty()) return false
        val first = codes.first()
        when (first) {
            "1000","GLFW_MOUSE_BUTTON_1","GLFW_MOUSE_BUTTON_LEFT" -> b.mouseButton = 1
            "1001","GLFW_MOUSE_BUTTON_3","GLFW_MOUSE_BUTTON_MIDDLE" -> b.mouseButton = 2
            "1002","GLFW_MOUSE_BUTTON_2","GLFW_MOUSE_BUTTON_RIGHT" -> b.mouseButton = 3
            "1003","1004","launcher.event.scroll_up","launcher.event.scroll_down",
            "launcher.event.scroll_up.single","launcher.event.scroll_down.single" -> {
                b.action = ActionType.WHEEL
                b.wheel = if (first == "1004" || "down" in first) -1 else 1
                if (first.endsWith("_up") || first.endsWith("_down")) b.mode = TriggerMode.REPEAT
                return codes.size == 1
            }
            else -> {
                if (codes.size > 2) return false
                val key = ImportedKeys.lookup(first) ?: return false
                b.scancode = key.scancode
                b.keycode = key.keycode
                if (codes.size == 2) {
                    val second = ImportedKeys.lookup(codes.last()) ?: return false
                    b.scancode2 = second.scancode
                    b.keycode2 = second.keycode
                }
                return true
            }
        }
        b.action = ActionType.MOUSE
        return codes.size == 1
    }

    private fun group(b: ControlButton, ids: List<String>, op: GroupOp): Boolean {
        val targets = ids.mapNotNull { groups[it] ?: it.takeIf { name -> name in groups.values } }.distinct()
        if (targets.isEmpty()) return false
        b.action = ActionType.GROUP
        b.groupOp = op
        b.target = targets.first()
        b.additionalTargets = targets.drop(1)
        return true
    }

    private class Parts(val root: ControlButton) {
        val list = mutableListOf<ControlButton>()
        fun append(gesture: ButtonGesture, mode: TriggerMode, map: (ControlButton) -> Boolean): Boolean {
            require(list.size < 64) { "单个控件的动作过多。" }
            val action = ControlButton(mode = mode, gesture = gesture)
            if (!map(action)) return false
            if (list.isEmpty()) {
                root.action = action.action
                root.gesture = action.gesture
                root.mode = action.mode
                root.scancode = action.scancode
                root.keycode = action.keycode
                root.scancode2 = action.scancode2
                root.keycode2 = action.keycode2
                root.mouseButton = action.mouseButton
                root.wheel = action.wheel
                root.launcher = action.launcher
                root.text = action.text
                root.textEnter = action.textEnter
                root.groupOp = action.groupOp
                root.setTargets(action.targets())
                list.add(root)
            } else list.add(action)
            return true
        }
        fun finish(): Boolean {
            root.extraActions = list.drop(1)
            return list.isNotEmpty()
        }
    }

    private fun Parts.keys(codes: List<String>, gesture: ButtonGesture, mode: TriggerMode) {
        var i = 0
        while (i < codes.size) {
            val pair = i + 1 < codes.size && ImportedKeys.lookup(codes[i]) != null &&
                ImportedKeys.lookup(codes[i + 1]) != null
            val end = i + if (pair) 2 else 1
            if (!append(gesture, mode) { bind(it, codes.subList(i, end)) }) notes.add("存在无法识别的键码")
            i = end
        }
    }

    private fun zlAction(b: ControlButton, events: List<JSONObject>): Boolean {
        val parts = Parts(b)
        val mode = b.mode
        var i = 0
        while (i < events.size) {
            val type = events[i].optString("type")
            var end = i + 1
            while (end < events.size && events[end].optString("type") == type) end++
            val batch = events.subList(i, end)
            when (type) {
                "key" -> parts.keys(batch.map { it.optString("key") }, ButtonGesture.PRESS, mode)
                "switch_layer", "show_layer", "hide_layer" -> {
                    if (!parts.append(ButtonGesture.PRESS, mode) { zlSingle(it, batch) }) notes.add("存在未找到的目标图层")
                }
                else -> for (item in batch) {
                    if (!parts.append(ButtonGesture.PRESS, mode) { zlSingle(it, listOf(item)) }) notes.add("存在不支持的 ZL2 事件")
                }
            }
            i = end
        }
        return parts.finish()
    }

    private fun zlSingle(b: ControlButton, events: List<JSONObject>): Boolean {
        val type = events.firstOrNull()?.optString("type") ?: return false
        val codes = events.map { it.optString("key") }
        if (events.any { it.optString("type") != type }) return false
        return when (type) {
            "switch_layer" -> group(b, codes, GroupOp.TOGGLE)
            "show_layer" -> group(b, codes, GroupOp.SHOW)
            "hide_layer" -> group(b, codes, GroupOp.HIDE)
            "send_text" -> {
                b.action = ActionType.TEXT
                b.text = codes.first()
                b.textEnter = false
                codes.size == 1 && b.text.isNotEmpty()
            }
            "launcher_event", "key" -> when (codes.first()) {
                "launcher.event.switch_ime","launcher.event.switch_menu" -> {
                    b.action = ActionType.LAUNCHER
                    b.launcher = if (codes.first().endsWith("ime")) LauncherEvent.IME else LauncherEvent.MENU
                    codes.size == 1
                }
                else -> bind(b, codes)
            }
            else -> false
        }
    }

    private fun fclAction(b: ControlButton, event: JSONObject): Boolean {
        b.swipe = event.optBoolean("pointerFollow")
        b.movable = event.optBoolean("Movable", event.optBoolean("movable"))
        val actions = listOf("pressEvent","clickEvent","longPressEvent","doubleClickEvent").mapNotNull { name ->
            val a = event.optJSONObject(name) ?: return@mapNotNull null
            if (a.optJSONArray("outputKeycodes").strings().isEmpty() && a.optJSONArray("bindViewGroup").strings().isEmpty()
                && !a.optBoolean("openMenu") && !a.optBoolean("switchTouchMode") && !a.optBoolean("input")
                && !a.optBoolean("quickInput")) null else name to a
        }
        val parts = Parts(b)
        for ((name, a) in actions) {
            val gesture = when (name) {
                "clickEvent" -> ButtonGesture.CLICK
                "longPressEvent" -> ButtonGesture.LONG_PRESS
                "doubleClickEvent" -> ButtonGesture.DOUBLE_CLICK
                else -> ButtonGesture.PRESS
            }
            val mode = when {
                a.optBoolean("autoKeep") -> TriggerMode.LOCK
                a.optBoolean("autoClick") -> TriggerMode.REPEAT
                gesture == ButtonGesture.CLICK || gesture == ButtonGesture.DOUBLE_CLICK -> TriggerMode.TAP
                else -> TriggerMode.HOLD
            }
            parts.keys(a.optJSONArray("outputKeycodes").strings(), gesture, mode)
            val ids = a.optJSONArray("bindViewGroup").strings()
            if (ids.isNotEmpty() && !parts.append(gesture, mode) { group(it, ids, GroupOp.TOGGLE) })
                notes.add("存在未找到的目标图层")
            if (a.optBoolean("quickInput")) parts.append(gesture,mode) {
                it.action = ActionType.TEXT
                it.text = a.optString("outputText")
                it.textEnter = false
                it.text.isNotEmpty()
            }
            for ((field, launcher) in listOf("input" to LauncherEvent.IME, "openMenu" to LauncherEvent.MENU,
                "switchTouchMode" to LauncherEvent.MOUSE_MODE)) {
                if (a.optBoolean(field)) parts.append(gesture,mode) {
                    it.action = ActionType.LAUNCHER
                    it.launcher = launcher
                    true
                }
            }
        }
        if (parts.list.any { it.gesture == ButtonGesture.LONG_PRESS }) b.movable = false
        return parts.finish()
    }

    private fun pad(base: ControlButton, item: JSONObject, zl: Boolean, rocker: Boolean, gap: Float) {
        val directionsByIndex = MutableList(8) { emptyList<Int>() }
        val octants = listOf(5,6,7,4,-1,0,3,2,1)
        val fcl = item.optJSONObject("event")
        val directions = item.optJSONObject("directionEvents")
        val names = listOf("north_west","north","north_east","west","none","east","south_west","south","south_east")
        val labels = listOf("↖","↑","↗","←","潜行","→","↙","↓","↘")
        fun axis(n: Int): List<String> {
            val field = listOf("up","left","right","down")[n]
            val codes = fcl?.optJSONArray(field + "Keycode")
            return codes?.strings() ?: listOf(listOf("17","30","32","31")[n])
        }
        for (i in names.indices) {
            val x = i % 3 - 1
            val y = i / 3 - 1
            val b = ControlButton(label = labels[i], group = base.group, visibility = base.visibility,
                ax = base.ax, ay = base.ay, w = base.w / 3, h = base.h / 3, swipe = true)
            if (!rocker) {
                b.importedBounds = base.importedBounds!!.copy(column = x, row = y, gap = gap)
                b.importedBounds!!.apply(b,width,height)
            }
            if (rocker && i == 4) continue
            val ok = when {
                i == 4 -> {
                    if (zl || fcl?.optBoolean("sneak") != true) continue
                    bind(b, listOf(fcl.optInt("sneakKeycode", 42).toString()))
                }
                zl && directions != null -> {
                    val events = directions.objects(names[i])
                    if (events.isEmpty()) continue
                    zlAction(b, events)
                }
                else -> Parts(b).run {
                    keys(buildList {
                        if (y != 0) addAll(axis(if (y < 0) 0 else 3))
                        if (x != 0) addAll(axis(if (x < 0) 1 else 2))
                    }.distinct(), ButtonGesture.PRESS, b.mode)
                    finish()
                }
            }
            if (rocker) {
                if (ok && b.action == ActionType.KEY) directionsByIndex[octants[i]] = b.actions().flatMap { it.keys() }.distinct().take(16)
                else notes.add("部分摇杆方向无法转换")
            } else if (ok) add(b) else skipped++
        }
        if (rocker) {
            if (directionsByIndex.all { it.isEmpty() }) { skipped++; return }
            base.action = ActionType.STICK
            base.label = "摇杆"
            base.radius = 100
            base.deadZone = (item.num("deadZoneRatio", 0) * 100).toInt().coerceIn(0,90)
            if (!item.has("deadZoneRatio")) base.deadZone = if (zl) 50 else 20
            base.stickKeys = directionsByIndex
            if (zl && item.optBoolean("canLock", true)) {
                base.stickLockThreshold = item.optDouble("lockThreshold", 0.3).toFloat().coerceIn(0f, 3f)
                base.stickLockKeys = if (!item.has("lockEvents")) listOf(224) else {
                    item.objects("lockEvents").mapNotNull { event ->
                        val key = ImportedKeys.lookup(event.optString("key"))
                        if (key == null || event.optString("type") != "key") {
                            notes.add("摇杆前进锁仅支持键盘动作")
                            null
                        } else key.scancode
                    }.distinct().take(16)
                }
            }
            add(base)
        }
    }
}
