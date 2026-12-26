package dev.zpcl.nextlab.controls

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 画布：模拟游戏横屏。编辑模式下点选、拖动移动、拖右下角圆点改大小、双击改属性；
 * 试按模式下按钮只显示按下效果和动作说明，不会移动。
 */
@SuppressLint("ViewConstructor")
class EditorView(context: Context, private val layout: () -> ControlLayout) : View(context) {

    var editLayer: String? = null
    var soloLayer: String? = null

    // 眼睛、独显和全部显示只作用于画布，不写入布局的开局显隐。
    private var previewHidden: MutableSet<String>? = null

    fun layerVisible(name: String): Boolean =
        soloLayer?.let { it == name } ?: (name !in (previewHidden ?: layout().hiddenGroups))

    fun previewLayer(name: String, visible: Boolean) {
        val hidden = previewHidden ?: layout().hiddenGroups.toMutableSet().also { previewHidden = it }
        soloLayer = null
        if (visible) hidden.remove(name) else hidden.add(name)
    }

    fun resetLayerPreview(showAll: Boolean = false) {
        soloLayer = null
        previewHidden = if (showAll) mutableSetOf() else null
    }

    fun visibleInEditor(b: ControlButton): Boolean = layerVisible(b.group)

    fun editable(b: ControlButton): Boolean = visibleInEditor(b) &&
        b.group !in layout().lockedLayers && (editLayer == null || b.group == editLayer)

    var selected: ControlButton? = null
        set(v) { field = v; onSelect(v); invalidate() }
    var preview = false
        set(v) {
            field = v; selected = null; pressed.clear(); sticks.clear(); locked.clear(); previewHeld.clear(); previewOrigin.clear()
            hiddenNow.clear(); hiddenNow += layout().hiddenGroups; allHidden = false; invalidate()
        }
    /** 试按时模拟的场景：游戏中（鼠标被捕获）还是菜单/物品栏里。 */
    var scene = Visibility.IN_GAME
        set(v) { field = v; invalidate() }
    /** 试按时当前隐藏的分组 / 是否隐藏了全部控件。 */
    private val hiddenNow = HashSet<String>()
    private var allHidden = false
    /** 吸附到网格（dp）。0 关闭。仅在自动吸附关闭时用于松手取整。 */
    var snap = 4f
    /** 自动吸附：拖动时贴齐其他按钮的边/中线、屏幕边缘，并对齐同尺寸。 */
    var magnet = true
    /**
     * 游戏内叠加编辑：不画任何底色，透出下方正在运行的游戏画面。
     * 独立编辑器（false）则使用纯白底。
     */
    var gameBackdrop = false
        set(v) { field = v; invalidate() }

    var onSelect: (ControlButton?) -> Unit = {}
    var onEdit: (ControlButton) -> Unit = {}
    var onChanged: () -> Unit = {}
    var onPreviewPress: (ControlButton) -> Unit = {}

    private val density = context.applicationContext.resources.displayMetrics.density
    var onCanvasResize: ((Int, Int) -> Unit)? = null
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        onCanvasResize?.invoke(w,h)
    }
    fun resolveImported() = layout().resizeImported(width,height,density)

    private fun dp(v: Float) = v * density

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = dp(2f); color = 0xFFFFB300.toInt()
        pathEffect = DashPathEffect(floatArrayOf(dp(6f), dp(4f)), 0f)
    }
    private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFB300.toInt() }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xF2FFFFFF.toInt(); textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); textSize = dp(13f)
    }
    private val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFE082.toInt(); textSize = dp(8f) }
    private val grid = Paint().apply { color = 0x14FFFFFF; strokeWidth = 1f }
    /** 编辑器画布背景：用户要求纯白，按钮与网格仍绘制在其上。 */
    private val editorBackground = 0xFFFFFFFF.toInt()
    private val rect = RectF()
    private val sticks = mutableMapOf<ControlButton, Stick>()
    private val pressed = HashSet<ControlButton>()
    /** 试按时处于「锁定」的按钮。 */
    private val locked = HashSet<ControlButton>()
    private val path = Path()
    private val radii = FloatArray(8)

    /** 只给 corners 里勾选的角加圆角，其余是直角：拼分组按钮时外圆内直。 */
    private fun shape(r: RectF, radius: Float, corners: Int) {
        fun at(i: Int, bit: Int) { val v = if (corners and bit != 0) radius else 0f; radii[i * 2] = v; radii[i * 2 + 1] = v }
        at(0, ControlButton.TL); at(1, ControlButton.TR); at(2, ControlButton.BR); at(3, ControlButton.BL)
        path.reset(); path.addRoundRect(r, radii, Path.Direction.CW)
    }

    // 拖动状态
    private enum class Drag { NONE, MOVE, RESIZE }
    private var drag = Drag.NONE
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var lastTapAt = 0L
    private var lastTapped: ControlButton? = null
    private val previewHeld = HashMap<Int, ControlButton>()
    /** 每根手指最近按到的普通（非斜向）按钮：斜向键只由它来决定露不露出来。 */
    private val previewOrigin = HashMap<Int, ControlButton>()

    // 自动吸附：手指拖出的「原始」位置/尺寸（像素），显示位置在它基础上贴齐
    private var rawCx = 0f
    private var rawCy = 0f
    private var rawW = 0f
    private var rawH = 0f
    private var guideX = Float.NaN
    private var guideY = Float.NaN
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF4081.toInt(); strokeWidth = dp(1f)
        pathEffect = DashPathEffect(floatArrayOf(dp(5f), dp(3f)), 0f)
    }
    private val threshold get() = dp(8f)
    private val gap get() = dp(8f)
    private val edge get() = dp(16f)

    /**
     * 一维吸附：按钮的三个锚点（起边、中线、末边）分别去找最近的目标线。
     * 返回（修正量, 贴上的那条线）；没有在阈值内的目标时返回 null。
     */
    private fun snap1d(center: Float, half: Float, targets: List<Float>): Pair<Float, Float>? {
        var best: Pair<Float, Float>? = null
        for (anchor in floatArrayOf(center - half, center, center + half)) for (t in targets) {
            val d = t - anchor
            if (abs(d) <= threshold && (best == null || abs(d) < abs(best.first))) best = d to t
        }
        return best
    }

    private fun others(b: ControlButton) = layout().buttons.filter { it !== b && visibleInEditor(it) }.map { bounds(it, RectF()) }

    /** 竖线目标：其他按钮左/中/右边，以及隔一个间距贴靠；屏幕左右留边与正中。 */
    private fun xTargets(b: ControlButton) = buildList {
        add(edge); add(width - edge); add(width / 2f)
        for (r in others(b)) { add(r.left); add(r.centerX()); add(r.right); add(r.left - gap); add(r.right + gap) }
    }

    private fun yTargets(b: ControlButton) = buildList {
        add(edge); add(height - edge); add(height / 2f)
        for (r in others(b)) { add(r.top); add(r.centerY()); add(r.bottom); add(r.top - gap); add(r.bottom + gap) }
    }

    private fun applyMove(b: ControlButton) {
        var cx = rawCx; var cy = rawCy
        guideX = Float.NaN; guideY = Float.NaN
        if (magnet) {
            val hw = dp(b.w) / 2; val hh = dp(b.h) / 2
            snap1d(cx, hw, xTargets(b))?.let { (d, line) -> cx += d; guideX = line }
            snap1d(cy, hh, yTargets(b))?.let { (d, line) -> cy += d; guideY = line }
        }
        b.place(cx.coerceIn(0f, width.toFloat()), cy.coerceIn(0f, height.toFloat()), width.toFloat(), height.toFloat(), density)
    }

    /** 改大小时：贴齐其他按钮的宽/高（做出一样大的按钮），或让右/下边贴到目标线。 */
    private fun applyResize(b: ControlButton) {
        var w = rawW; var h = rawH
        guideX = Float.NaN; guideY = Float.NaN
        if (magnet) {
            val cx = b.cx(width.toFloat(), density); val cy = b.cy(height.toFloat(), density)
            val sizes = layout().buttons.filter { it !== b && visibleInEditor(it) }
            sizes.map { dp(it.w) }.minByOrNull { abs(it - w) }?.takeIf { abs(it - w) <= threshold }?.let { w = it; guideX = cx + w / 2 }
            sizes.map { dp(it.h) }.minByOrNull { abs(it - h) }?.takeIf { abs(it - h) <= threshold }?.let { h = it; guideY = cy + h / 2 }
            if (guideX.isNaN()) xTargets(b).minByOrNull { abs(it - (cx + w / 2)) }
                ?.takeIf { abs(it - (cx + w / 2)) <= threshold }?.let { w = (it - cx) * 2; guideX = it }
            if (guideY.isNaN()) yTargets(b).minByOrNull { abs(it - (cy + h / 2)) }
                ?.takeIf { abs(it - (cy + h / 2)) <= threshold }?.let { h = (it - cy) * 2; guideY = it }
        }
        b.w = (w / density).coerceIn(ControlButton.MIN_SIZE, ControlButton.MAX_SIZE)
        b.h = (h / density).coerceIn(ControlButton.MIN_SIZE, ControlButton.MAX_SIZE)
    }

    private fun bounds(b: ControlButton, out: RectF = rect): RectF {
        val cx = b.cx(width.toFloat(), density); val cy = b.cy(height.toFloat(), density)
        val hw = dp(b.w) / 2; val hh = dp(b.h) / 2
        out.set(cx - hw, cy - hh, cx + hw, cy + hh); return out
    }

    private fun handleCenter(b: ControlButton): Pair<Float, Float> = bounds(b).let { it.right to it.bottom }

    override fun onDraw(c: Canvas) {
        val horizon = height * 0.45f
        if (gameBackdrop) {
            // 游戏内编辑保持透明：清除本 View 画布，不遮挡下面的游戏。
            c.drawColor(android.graphics.Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        } else {
            // 独立编辑器使用用户要求的纯白背景。
            c.drawColor(editorBackground)
        }
        if (!preview && snap > 0) {
            val step = dp(24f)
            var x = 0f; while (x < width) { c.drawLine(x, 0f, x, height.toFloat(), grid); x += step }
            var y = 0f; while (y < height) { c.drawLine(0f, y, width.toFloat(), y, grid); y += step }
        }
        for (b in layout().buttons) {
            if (!(if (preview) shown(b) else visibleInEditor(b))) continue
            val r = bounds(b)
            val radius = min(r.width(), r.height()) / 2f * b.radius / 100f
            val down = b in pressed || b in locked
            val a = (if (down) b.downOpacity() else b.opacity) * 255 / 100
            // 编辑时把「按相关键才显示」画淡一点，便于区分
            val faint = !preview && b.autoShow
            fill.color = ((if (faint) a / 2 else a) shl 24) or ((if (down) b.downColor() else b.color) and 0xFFFFFF)
            if (b.action == ActionType.STICK) Stick.draw(c, r, fill, b, sticks[b])
            else {
                shape(r, radius, b.corners)
                text.typeface = if (b.bold) bold else normal
                b.drawControlFace(c, r, path, fill, text, down, dp(1f))
            }
            if (!preview) b.tags().takeIf { it.isNotEmpty() }?.let { c.drawText(it.joinToString(" "), r.left + dp(3f), r.top + dp(9f), tagPaint) }
            if (b === selected) {
                r.inset(-dp(3f), -dp(3f))
                shape(r, radius + dp(3f), b.corners); c.drawPath(path, selPaint)
                val (hx, hy) = handleCenter(b)
                c.drawCircle(hx, hy, dp(8f), handle)
            }
        }
        if (drag != Drag.NONE) {
            if (!guideX.isNaN()) c.drawLine(guideX, 0f, guideX, height.toFloat(), guidePaint)
            if (!guideY.isNaN()) c.drawLine(0f, guideY, width.toFloat(), guideY, guidePaint)
        }
    }

    private val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    private val normal = Typeface.DEFAULT

    private fun hit(x: Float, y: Float): ControlButton? =
        layout().buttons.lastOrNull { (if (preview) it.action != ActionType.DECORATION && shown(it) else editable(it)) && bounds(it).contains(x, y) }

    /** 试按时 autoShow 按钮是否露出来：自己被按着，或别的按钮按住了它的某个键。 */
    private fun shown(b: ControlButton): Boolean {
        if (allHidden && b.action != ActionType.TOGGLE) return false
        if (!layout().inScene(b, scene)) return false
        if (b.group in hiddenNow) return false
        if (!b.autoShow || b in pressed) return true
        val k = b.triggerKeys()
        // 只看手指起手/最近停留的方向键：按 W 滑到 W+A 时仍只露 W 两侧的 W+A、W+D，不会因为 A 再冒出 S+A
        return (previewOrigin.values + locked).any { !it.autoShow && it.keys().any(k::contains) }
    }

    /** 手指可以在「按住」类按钮之间滑动切换（十字键滑到斜向键）。 */
    private fun slidable(b: ControlButton) = b.swipe && b.action in setOf(ActionType.KEY, ActionType.MOUSE) &&
        b.mode in setOf(TriggerMode.HOLD, TriggerMode.REPEAT)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (preview) return previewTouch(e)
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = x; lastY = y; moved = false
                val sel = selected
                drag = if (sel != null && handleCenter(sel).let { hypot(x - it.first, y - it.second) < dp(22f) }) Drag.RESIZE
                else {
                    val h = hit(x, y)
                    if (h != selected) selected = h
                    if (h != null) Drag.MOVE else Drag.NONE
                }
                selected?.let { rawCx = it.cx(width.toFloat(), density); rawCy = it.cy(height.toFloat(), density); rawW = dp(it.w); rawH = dp(it.h) }
                guideX = Float.NaN; guideY = Float.NaN
            }
            MotionEvent.ACTION_MOVE -> {
                val b = selected ?: return true
                val dx = x - lastX; val dy = y - lastY
                if (!moved && abs(dx) + abs(dy) < dp(4f)) return true
                b.importedBounds = null; moved = true; lastX = x; lastY = y
                when (drag) {
                    Drag.MOVE -> { rawCx += dx; rawCy += dy; applyMove(b) }
                    // 中心不动，拖角点时宽高各变两倍位移
                    Drag.RESIZE -> { rawW += dx * 2; rawH += dy * 2; applyResize(b) }
                    Drag.NONE -> Unit
                }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val b = selected
                if (b != null && moved) { snapIn(b); onChanged(); onSelect(b) }
                if (b != null && !moved && drag == Drag.MOVE) {
                    val now = System.currentTimeMillis()
                    if (lastTapped === b && now - lastTapAt < 320L) { onEdit(b); lastTapped = null } else { lastTapped = b; lastTapAt = now }
                }
                drag = Drag.NONE; guideX = Float.NaN; guideY = Float.NaN; invalidate()
            }
        }
        return true
    }

    /** 松手后吸附网格，并保证按钮完整留在屏幕内。 */
    private fun snapIn(b: ControlButton) {
        var cx = b.cx(width.toFloat(), density); var cy = b.cy(height.toFloat(), density)
        // 自动吸附开着时位置已经贴齐，再按网格取整会把对齐打乱
        if (!magnet && snap > 0) {
            b.w = (b.w / snap).roundToInt() * snap; b.h = (b.h / snap).roundToInt() * snap
            val s = dp(snap); cx = (cx / s).roundToInt() * s; cy = (cy / s).roundToInt() * s
        }
        val hw = dp(b.w) / 2; val hh = dp(b.h) / 2
        cx = cx.coerceIn(min(hw, width / 2f), maxOf(width - hw, width / 2f))
        cy = cy.coerceIn(min(hh, height / 2f), maxOf(height - hh, height / 2f))
        b.place(cx, cy, width.toFloat(), height.toFloat(), density)
    }

    private fun updateStick(b: ControlButton, e: MotionEvent, i: Int) {
        val r = bounds(b)
        val radius = min(r.width(), r.height()) / 2f
        sticks.getOrPut(b) { Stick() }.move(b, (e.getX(i)-r.centerX())/radius, (e.getY(i)-r.centerY())/radius) { _, _ -> }
    }

    private fun previewTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                hit(e.getX(i), e.getY(i))?.let {
                    previewHeld[e.getPointerId(i)] = it; pressed += it
                    if (!it.autoShow) previewOrigin[e.getPointerId(i)] = it
                    val lock = it.mode == TriggerMode.LOCK && it.action in setOf(ActionType.KEY, ActionType.MOUSE)
                    if (lock && !locked.remove(it)) locked += it
                    val actions = it.actions().filter { part ->
                        part.gesture == ButtonGesture.PRESS || part.gesture == ButtonGesture.CLICK
                    }
                    for (part in actions) when (part.action) {
                        ActionType.TOGGLE -> allHidden = !allHidden
                        ActionType.GROUP -> part.changeGroups(hiddenNow)
                        ActionType.STICK -> updateStick(it, e, i)
                        else -> Unit
                    }
                    if (actions.any { part -> part.action == ActionType.GROUP || part.action == ActionType.TOGGLE }) {
                        previewHeld.entries.removeAll { (id, button) ->
                            (!shown(button)).also { gone ->
                                if (gone) { previewOrigin.remove(id); pressed.remove(button); sticks.remove(button) }
                            }
                        }
                        locked.removeAll { button -> !shown(button) }
                    }
                    onPreviewPress(it)
                }
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                val id = e.getPointerId(i)
                val old = previewHeld[id] ?: continue
                if (old.action == ActionType.STICK) { updateStick(old, e, i); continue }
                if (old.let { bounds(it).contains(e.getX(i), e.getY(i)) } || !slidable(old)) continue
                val now = hit(e.getX(i), e.getY(i))?.takeIf { slidable(it) } ?: continue
                pressed -= old; previewHeld[id] = now; pressed += now; onPreviewPress(now)
                if (!now.autoShow) previewOrigin[id] = now
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                e.getPointerId(e.actionIndex).let { id -> previewOrigin.remove(id); previewHeld.remove(id)?.let { pressed -= it; sticks.remove(it) } }
            MotionEvent.ACTION_CANCEL -> { previewHeld.clear(); previewOrigin.clear(); pressed.clear(); sticks.clear() }
        }
        invalidate(); return true
    }
}
