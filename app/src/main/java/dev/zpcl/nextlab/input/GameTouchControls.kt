package dev.zpcl.nextlab

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import dev.zpcl.nextlab.controls.ActionType
import dev.zpcl.nextlab.controls.drawControlFace
import dev.zpcl.nextlab.controls.ButtonGesture
import android.view.ViewConfiguration
import dev.zpcl.nextlab.controls.ControlButton
import dev.zpcl.nextlab.controls.ControlLayout
import dev.zpcl.nextlab.controls.ControlStore
import dev.zpcl.nextlab.controls.Stick
import dev.zpcl.nextlab.controls.LauncherEvent
import dev.zpcl.nextlab.controls.TriggerMode
import dev.zpcl.nextlab.controls.Visibility
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.min

/**
 * 游戏内屏幕控件：按控件布局文件（[ControlStore]，默认「经典」预设）画按钮，
 * 按下后经 [GameInput] 发给游戏：26.3 起走 SDL 队列，老版本走 Pojav 的 GLFW 队列（照 ZL，所有版本同一套控件）。
 *
 * 规则与编辑器的「试按」一致：显示场景（游戏中/菜单中，靠 sdl_bridge 记录的鼠标捕获状态）、
 * 分组、斜向键 autoShow、滑动联动、触摸穿透、长按拖动；动作支持按住/单击/锁定/连点。
 * 空白处拖动＝转视角；游戏中（手势控制）轻点＝右键放置、长按＝按住左键挖掘，菜单里轻点＝左键。
 */
@SuppressLint("ViewConstructor")
class GameTouchControls(context: Context) : View(context) {

    /** 输入后端：26.3 起 SDL，老版本 GLFW（[GlfwGameInput]）；由 GameActivity 在确定版本后设置。 */
    internal var input: GameInput = SdlGameInput
        set(v) { releaseAll(); field = v }
    internal var buttonScale = 1f
        set(value) {
            if (field == value) return
            field = value
            cachedBounds = null
            invalidate()
        }
    /** 视角灵敏度：屏幕上的位移直接当鼠标像素位移，1.0 与桌面手感接近。 */
    var sensitivity = 1f
    /** 「启动器功能」类按钮：输入法 / 菜单 / 鼠标模式由 GameActivity 处理。 */
    var onLauncher: (LauncherEvent) -> Unit = {}

    /** 版本独立控制布局文件名（空串 = 跟随全局）。 */
    var layoutOverride: String = ""

    private var loadedFile: java.io.File = ControlStore.resolveFile(context, layoutOverride)
    private var layout: ControlLayout = ControlStore.load(context, loadedFile)
    private var loadedAt = loadedFile.lastModified()
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    // ---- 运行状态 ----
    private var scene = Visibility.IN_MENU
    private val hiddenGroups = HashSet<String>(layout.hiddenGroups)
    private var allHidden = false
    private val held = HashMap<Int, ControlButton>()          // 手指 → 按着的按钮
    private val origin = HashMap<Int, ControlButton>()        // 手指最近按到的普通按钮（决定斜向键露不露）
    private val locked = HashSet<ControlButton>()
    private val keyCount = HashMap<Int, Int>()                // 同一个键被几个按钮按着（引用计数）
    private val repeaters = HashMap<ControlButton, Runnable>()
    private val passLast = HashMap<Int, FloatArray>()         // 穿透按钮的手指上次位置
    /** 长按拖动：手指 → 正在拖的按钮。 */
    private val dragging = HashMap<Int, ControlButton>()
    private var longPress: Runnable? = null

    private var camId = -1
    private var camX = 0f
    private var camY = 0f
    private var camMoved = false
    private var camDownAt = 0L
    /** 按下点：是否「拖动过」按累计位移算（ZL 的 touchSlop 判定），不能按单帧位移，否则慢慢转视角也会触发长按。 */
    private var camStartX = 0f
    private var camStartY = 0f
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var cursorX = 0f
    private var cursorY = 0f
    /** 鼠标模式：菜单里手指像触控板一样移动光标，轻点在光标处点击。 */
    var mouseMode = false
        set(v) { field = v; invalidate() }

    /** 「设置 → 控制设置」；游戏页回到前台时重读。 */
    internal var setup: ControlSetup = ControlSetup()
        set(v) {
            if (v.hotbar != field.hotbar) { hotbar.reset(); cachedBounds = null }
            val modeChanged = v.mouseMode != field.mouseMode
            if (!v.physicalMouse && mouseBits != 0) mouseButtons(0)
            field = v
            pointerIcon = if (v.physicalMouse) android.view.PointerIcon.getSystemIcon(context, android.view.PointerIcon.TYPE_NULL) else null
            if (modeChanged || !setupApplied) mouseMode = v.mouseMode == MouseControlMode.SLIDE
            setupApplied = true
            pointerImages = HashMap()
            updateCapture()
            invalidate()
        }
    private var setupApplied = false

    /** 抓鼠状态下是否需要系统指针捕获（实体鼠标转视角）。由 GameActivity 实际请求 / 释放。 */
    var onCaptureChange: (Boolean) -> Unit = {}
    private var captureWanted = false
    private var lastCaptureRequest = 0L
    /** 连接过实体鼠标（本次游戏内一直记着，用于抓鼠时请求指针捕获）。 */
    private var mouseConnected = false
    var buttonsVisible = true
        private set
    var captureAllowed = true
        set(value) {
            field = value
            if (!value) { absoluteX = Float.NaN; absoluteY = Float.NaN }
            updateCapture()
        }
    private var absoluteX = Float.NaN
    private var absoluteY = Float.NaN
    private var mouseLast = false
    private var mouseBits = 0

    // ---- 空白处手指的长按 / 双指滚动 ----
    private var camHold: Runnable? = null
    private var camHeldButton = 0
    private var scrollId = -1
    private var scrollY = 0f
    private var scrollAcc = 0f

    // ---- 虚拟鼠标指针图片 ----
    /** 每种形状的自定义图片（null = 没有，用自带图标）；第一次画到时才读文件。 */
    private var pointerImages = HashMap<CursorKind, CursorTrack<PointerFrame>?>()
    private val animatePointer = Runnable { invalidate() }
    private var pointerStart = 0L
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pointerDrawables = HashMap<CursorKind, android.graphics.drawable.Drawable?>()
    /** 游戏当前要求的指针形状（悬停按钮 = 手形、输入框 = 输入…）。 */
    private var cursorKind = CursorKind.ARROW

    // ---- 绘制 ----
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = dp(2f) }
    private val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    private val rect = RectF()
    private val path = Path()
    private val radii = FloatArray(8)

    init {
        isClickable = true
        isFocusable = false
        setBackgroundColor(Color.TRANSPARENT)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        hotbar.reset()
        cachedBounds = null
        layout.resizeImported(w,h,density)
        cursorX = w / 2f; cursorY = h / 2f
    }

    // ---- 坐标换算（照 ZL 的 mapToGame / FCL 的 sdlCursorX 收边） ----
    // 控件与指针按 View 像素画；游戏窗口 = 窗口表面缓冲，开了分辨率缩放就比 View 小。
    // 发给游戏的绝对坐标必须换成窗口像素并收在 [0, 尺寸-1]，否则菜单里点哪都偏。
    // 视角增量（xrel/yrel）与 ZL 一样按屏幕像素直接发，不缩放。
    private val gameSize = IntArray(2)
    private val warpAt = FloatArray(2)

    private fun refreshGameSize() { input.gameSize(gameSize) }
    private fun toGameX(x: Float): Float {
        val gw = gameSize[0]; if (gw <= 0 || width <= 0) return x
        return (x * gw / width).coerceIn(0f, gw - 1f)
    }
    private fun toGameY(y: Float): Float {
        val gh = gameSize[1]; if (gh <= 0 || height <= 0) return y
        return (y * gh / height).coerceIn(0f, gh - 1f)
    }
    private fun sendMove(x: Float, y: Float, dx: Float, dy: Float) =
        input.mouseMove(toGameX(x), toGameY(y), dx, dy)
    private fun sendButton(button: Int, down: Boolean) =
        input.mouseButton(button, down, toGameX(cursorX), toGameY(cursorY), GlfwGameInput.glfwMods(modMask()))

    /** 游戏进出菜单时会把指针放回窗口中央（SDL_WarpMouseInWindow），虚拟指针跟过去。 */
    private fun followWarp() {
        if (!input.takeWarp(warpAt)) return
        val gw = gameSize[0]; val gh = gameSize[1]
        cursorX = if (gw > 0) warpAt[0] * width / gw else warpAt[0]
        cursorY = if (gh > 0) warpAt[1] * height / gh else warpAt[1]
        cursorX = cursorX.coerceIn(0f, width.toFloat()); cursorY = cursorY.coerceIn(0f, height.toFloat())
        invalidate()
    }

    /** 当前正在使用的布局文件，供游戏内「编辑控件布局」直接打开同一份文件。 */
    fun activeLayoutFile(): java.io.File = ControlStore.resolveFile(context, layoutOverride)

    /** 编辑器改过布局文件或切换了选中布局就重新读（游戏页回到前台时调用）。 */
    fun reloadIfChanged() {
        val f = ControlStore.resolveFile(context, layoutOverride)
        val t = if (f.isFile) f.lastModified() else 0L
        if (f.absolutePath == loadedFile.absolutePath && t == loadedAt) return
        releaseAll()
        layout = ControlStore.load(context, f); loadedFile = f; loadedAt = t
        layout.resizeImported(width,height,density)
        hiddenGroups.clear(); hiddenGroups += layout.hiddenGroups; allHidden = false
        resetVisible()
        invalidate()
    }

    private val sceneTick = object : Runnable {
        override fun run() {
            refreshGameSize()
            followWarp()
            syncGrab()
            val menuPointer = (mouseMode || mouseLast) && scene == Visibility.IN_MENU
            if (menuPointer) {
                val k = CursorKind.ofSdl(input.cursorShape())
                if (k != cursorKind) { cursorKind = k; pointerStart = android.os.SystemClock.uptimeMillis(); invalidate() }
            }
            postDelayed(this, if (mouseConnected) 32L else if (menuPointer) 60L else 200L)
        }
    }

    private var titleScreen = false

    private fun syncGrab() {
        val title = (input as? RustGameInput)?.titleScreen == true
        if (title != titleScreen) {
            resetVisible()
            titleScreen = title
            if (title) releaseAll()
            invalidate()
        }
        val s = if (input.grabbed() == 1) Visibility.IN_GAME else Visibility.IN_MENU
        if (s == scene) return
        hotbar.reset()
        cachedBounds = null
        scene = s
        if (s == Visibility.IN_GAME) onEnterWorld()
        absoluteX = Float.NaN
        updateCapture()
        cancelHidden()
        invalidate()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(sceneTick) }
    override fun onDetachedFromWindow() { releaseAll(); removeCallbacks(sceneTick); removeCallbacks(animatePointer); super.onDetachedFromWindow() }

    private fun bounds(b: ControlButton, out: RectF = rect): RectF {
        val cx = b.cx(width.toFloat(), density); val cy = b.cy(height.toFloat(), density)
        val hw = dp(b.w) * buttonScale / 2; val hh = dp(b.h) * buttonScale / 2
        out.set(cx - hw, cy - hh, cx + hw, cy + hh); return out
    }

    private fun shape(r: RectF, radius: Float, corners: Int) {
        fun at(i: Int, bit: Int) { val v = if (corners and bit != 0) radius else 0f; radii[i * 2] = v; radii[i * 2 + 1] = v }
        at(0, ControlButton.TL); at(1, ControlButton.TR); at(2, ControlButton.BR); at(3, ControlButton.BL)
        path.reset(); path.addRoundRect(r, radii, Path.Direction.CW)
    }

    /** 与编辑器试按相同的显示规则。 */
    internal fun hiddenLayers(): Set<String> = hiddenGroups.toSet()

    internal fun setHiddenLayers(names: Set<String>) {
        hiddenGroups.clear()
        hiddenGroups.addAll(names)
        allHidden = false
        cancelHidden()
        invalidate()
    }

    // Cached between layer/scene changes. Auto-show controls still depend on live key state.
    private var candidates: List<ControlButton>? = null
    private var cachedBounds: List<android.graphics.Rect>? = null

    private fun resetVisible() {
        candidates = null
        cachedBounds = null
    }

    private fun inVisibleLayer(b: ControlButton) =
        !titleScreen && (!allHidden || b.action == ActionType.TOGGLE) &&
            layout.inScene(b, scene) && b.group !in hiddenGroups

    private fun visibleCandidates(): List<ControlButton> =
        candidates ?: layout.buttons.filter(::inVisibleLayer).also { candidates = it }

    internal fun visibleButtonBounds(): List<android.graphics.Rect> {
        if (!buttonsVisible) return emptyList()
        cachedBounds?.let { return it }
        val visible = visibleCandidates()
        val result = visible.mapNotNullTo(ArrayList<android.graphics.Rect>()) { b ->
            if (b.action == ActionType.DECORATION || !autoVisible(b)) return@mapNotNullTo null
            android.graphics.Rect().also { bounds(b).roundOut(it) }.takeIf { it.intersect(0, 0, width, height) }
        }
        if (scene == Visibility.IN_GAME && setup.hotbar.enabled && !titleScreen) {
            val bar = hotbarBounds()
            if (!bar.isEmpty) result.add(bar)
        }
        if (visible.none { it.autoShow }) cachedBounds = result
        return result
    }

    private fun shown(b: ControlButton) = inVisibleLayer(b) && autoVisible(b)

    private fun autoVisible(b: ControlButton): Boolean {
        if (!b.autoShow || b in held.values) return true
        val k = b.triggerKeys()
        return (origin.values + locked).any { !it.autoShow && it.keys().any(k::contains) }
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if (buttonsVisible) for (b in visibleCandidates()) {
            if (!autoVisible(b)) continue
            val r = bounds(b)
            val radius = min(r.width(), r.height()) / 2f * b.radius / 100f
            val down = b in held.values || b in locked
            val a = (if (down) b.downOpacity() else b.opacity) * 255 / 100
            fill.color = (a shl 24) or ((if (down) b.downColor() else b.color) and 0xFFFFFF)
            if (b.action == ActionType.STICK) {
                Stick.draw(c, r, fill, b, sticks[b])
                continue
            }
            shape(r, radius, b.corners)
            text.typeface = if (b.bold) bold else Typeface.DEFAULT
            b.drawControlFace(c, r, path, fill, text, down, dp(buttonScale))
        }
        // 菜单里始终画虚拟指针：滑动控制下是触控板光标，点击控制下停在最后一次点的位置
        if (scene == Visibility.IN_MENU && (!setup.hideMouse || mouseLast)) drawPointer(c)
    }

    private fun drawPointer(c: Canvas) {
        val kind = cursorKind
        val size = dp(setup.mouseSize.toFloat()).roundToInt().coerceAtLeast(1)
        val cache = pointerImages
        if (!cache.containsKey(kind)) {
            cache[kind] = null
            val file = kind.file(context)
            if (file.isFile) kotlinx.coroutines.Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext) {
                val result = runCatching { PointerFiles.load(file, kind, size) }.getOrNull()
                post {
                    if (cache === pointerImages) {
                        cache[kind] = result
                        if (kind == cursorKind) {
                            pointerStart = android.os.SystemClock.uptimeMillis()
                            invalidate()
                        }
                    }
                }
            }
        }
        val track = cache[kind]
        if (track != null) {
            val elapsed = android.os.SystemClock.uptimeMillis() - pointerStart
            val frame = track.frames[track.sequence[track.step(elapsed)]]
            if (track.sequence.size > 1) {
                removeCallbacks(animatePointer)
                postDelayed(animatePointer, track.remaining(elapsed))
            }
            val img = frame.bitmap
            val side = maxOf(img.width, img.height)
            val scale = size.toFloat() / side
            val w = (img.width * scale).roundToInt().coerceAtLeast(1)
            val h = (img.height * scale).roundToInt().coerceAtLeast(1)
            val left = (cursorX - w * frame.hx).roundToInt().toFloat()
            val top = (cursorY - h * frame.hy).roundToInt().toFloat()
            bitmapPaint.isFilterBitmap = size < side
            rect.set(left, top, left + w, top + h)
            c.drawBitmap(img, null, rect, bitmapPaint)
            return
        }
        val d = pointerDrawables.getOrPut(kind) { androidx.core.content.ContextCompat.getDrawable(context, kind.icon) }
            ?: run { c.drawCircle(cursorX, cursorY, dp(6f), cursorPaint); return }
        val left = (cursorX - size * kind.hx / 24f).toInt(); val top = (cursorY - size * kind.hy / 24f).toInt()
        d.setBounds(left, top, left + size.toInt(), top + size.toInt())
        d.draw(c)
    }

    // ---- 实体鼠标 ----

    private fun updateCapture() {
        // setVisibility 可能在父类构造期间被调到，那时本类字段还没初始化
        if (!setupApplied) return
        val want = captureAllowed && setup.physicalMouse && mouseConnected && scene == Visibility.IN_GAME && visibility == VISIBLE
        if (want != captureWanted) {
            captureWanted = want
            if (want) lastCaptureRequest = android.os.SystemClock.uptimeMillis()
            onCaptureChange(want)
        }
    }

    private val mouseMapping = intArrayOf(MotionEvent.BUTTON_PRIMARY, 1, MotionEvent.BUTTON_SECONDARY, 3, MotionEvent.BUTTON_TERTIARY, 2,
            MotionEvent.BUTTON_BACK, 4, MotionEvent.BUTTON_FORWARD, 5)

    private fun mouseButtons(now: Int, mods: Int = 0) {
        if (now == mouseBits) return
        for (i in mouseMapping.indices step 2) {
            val bit = mouseMapping[i]
            if ((now xor mouseBits) and bit != 0) input.mouseButton(mouseMapping[i+1], now and bit != 0,
                toGameX(cursorX), toGameY(cursorY), mods)
        }
        mouseBits = now
    }

    /** 只认真正的实体鼠标：来源是鼠标、不是触摸屏、工具类型是鼠标。部分机型的触摸 / 悬停事件
     *  带着指针类来源位，宽松判断会把手指当鼠标，吞掉触摸并误请求指针捕获。 */
    private fun isRealMouse(e: MotionEvent): Boolean {
        if (!e.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) return false
        if (e.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)) return false
        if (e.pointerCount == 0 || e.getToolType(e.actionIndex.coerceIn(0, e.pointerCount - 1)) != MotionEvent.TOOL_TYPE_MOUSE) return false
        return true
    }

    private fun mouseSeen() {
        mouseLast = true
        mouseConnected = true
        syncGrab()
        updateCapture()
    }

    private fun mouseActions(e: MotionEvent) {
        if (e.actionMasked == MotionEvent.ACTION_SCROLL) {
            input.wheel(e.getAxisValue(MotionEvent.AXIS_HSCROLL), e.getAxisValue(MotionEvent.AXIS_VSCROLL))
        }
        mouseButtons(if (e.actionMasked == MotionEvent.ACTION_CANCEL) 0 else e.buttonState, PojavGraphicsInput.modifiers(e.metaState))
    }

    private fun physicalMouse(e: MotionEvent): Boolean {
        if (!setup.physicalMouse || !captureAllowed) return false
        if (captureWanted && !hasPointerCapture() && e.actionMasked == MotionEvent.ACTION_HOVER_MOVE &&
            e.eventTime - lastCaptureRequest > 500L) {
            // 部分设备按 Esc 会提前释放捕获，下一次移动时恢复。
            captureWanted = false
        }
        mouseSeen()
        if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) {
            absoluteX = Float.NaN
            return true
        }
        if (scene != Visibility.IN_GAME) {
            cursorX = e.x.coerceIn(0f, width.toFloat())
            cursorY = e.y.coerceIn(0f, height.toFloat())
            sendMove(cursorX, cursorY, 0f, 0f)
            invalidate()
        } else if (e.actionMasked == MotionEvent.ACTION_MOVE || e.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
            movePhysicalMouse(e, captured = false)
        }
        mouseActions(e)
        return true
    }

    // 同一批次的两轴必须来自同一套坐标。单轴为零表示该方向没动，不能拿绝对坐标补齐。
    private fun movePhysicalMouse(e: MotionEvent, captured: Boolean) {
        var dx = 0.0
        var dy = 0.0
        var relative = false
        val last = e.historySize
        for (i in 0..last) {
            val x = if (i == last) e.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
                else e.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_X, i)
            val y = if (i == last) e.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
                else e.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_Y, i)
            if (x != 0f || y != 0f) relative = true
            dx += x
            dy += y
        }
        if (!relative && captured) {
            // 部分系统捕获后只在 X/Y 中报告相对位移。
            dx = e.x.toDouble()
            dy = e.y.toDouble()
            for (i in 0 until last) {
                dx += e.getHistoricalX(i)
                dy += e.getHistoricalY(i)
            }
        } else if (!relative) {
            // 捕获前或系统拒绝捕获时，只对绝对位置做差，首个样本作为基准。
            val previousX = if (absoluteX.isFinite()) absoluteX else if (last > 0) e.getHistoricalX(0) else e.x
            val previousY = if (absoluteX.isFinite() && absoluteY.isFinite()) absoluteY else if (last > 0) e.getHistoricalY(0) else e.y
            dx = e.x.toDouble() - previousX
            dy = e.y.toDouble() - previousY
        }
        absoluteX = if (captured) Float.NaN else e.x
        absoluteY = if (captured) Float.NaN else e.y
        if (!dx.isFinite() || !dy.isFinite()) return
        val gain = if (scene == Visibility.IN_GAME) sensitivity * setup.captureSensitivity / 100.0 else 1.0
        look((dx * gain).toFloat(), (dy * gain).toFloat())
    }

    /** 滚轮与按键事件不能再次累加位移。 */
    fun capturedMouse(e: MotionEvent): Boolean {
        if (!setup.physicalMouse || !captureAllowed || visibility != VISIBLE) return false
        mouseSeen()
        absoluteX = Float.NaN
        if (e.actionMasked == MotionEvent.ACTION_MOVE || e.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
            movePhysicalMouse(e, captured = true)
            if (scene != Visibility.IN_GAME) invalidate()
        }
        mouseActions(e)
        return true
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (isRealMouse(e) && physicalMouse(e)) return true
        return super.onGenericMotionEvent(e)
    }

    /** 陀螺仪转视角：只在游戏中（抓鼠）生效。 */
    fun gyroLook(dx: Float, dy: Float) {
        if (scene == Visibility.IN_GAME && visibility == VISIBLE) look(dx, dy)
    }

    /** 当前是否处于游戏中（鼠标已被游戏捕获）。 */
    fun isInGame(): Boolean = scene == Visibility.IN_GAME

    /** 手柄摇杆转视角（游戏中）。 */
    fun gamepadLook(dx: Float, dy: Float) {
        if (scene == Visibility.IN_GAME) look(dx, dy)
    }

    /** 手柄摇杆移动虚拟鼠标指针（菜单中）。 */
    fun gamepadCursorMove(dx: Float, dy: Float) {
        if (scene == Visibility.IN_GAME) return
        if (mouseLast) mouseLast = false
        cursorX = (cursorX + dx).coerceIn(0f, width.toFloat())
        cursorY = (cursorY + dy).coerceIn(0f, height.toFloat())
        sendMove(cursorX, cursorY, 0f, 0f)
        invalidate()
    }

    /** 手柄映射触发键盘按键。 */
    fun gamepadKey(scancode: Int, keycode: Int, pressed: Boolean) {
        if (pressed) down(scancode, keycode) else up(scancode, keycode)
    }

    /** 手柄映射触发鼠标按键（1 左、2 中、3 右）。 */
    fun gamepadMouseButton(button: Int, pressed: Boolean) {
        if (pressed) down(-button, 0) else up(-button, 0)
    }

    /** 手柄映射触发鼠标滚轮。 */
    fun gamepadWheel(deltaY: Float) {
        input.wheel(0f, deltaY)
    }

    private fun hit(x: Float, y: Float): ControlButton? =
        visibleCandidates().lastOrNull { it.action != ActionType.DECORATION && autoVisible(it) && bounds(it).contains(x, y) }

    private fun slidable(b: ControlButton) = b.swipe && (b.action == ActionType.KEY || b.action == ActionType.MOUSE) &&
        (b.mode == TriggerMode.HOLD || b.mode == TriggerMode.REPEAT)

    // ---- 动作 ----

    /** 修饰键位：按引用计数里还按着的 Shift / Ctrl / Alt。 */
    private fun modMask(): Int {
        var m = 0
        if ((keyCount[PojavInput.SCAN_LSHIFT] ?: 0) > 0 || (keyCount[229] ?: 0) > 0) m = m or PojavInput.MOD_LSHIFT
        if ((keyCount[PojavInput.SCAN_LCTRL] ?: 0) > 0 || (keyCount[228] ?: 0) > 0) m = m or PojavInput.MOD_LCTRL
        if ((keyCount[PojavInput.SCAN_LALT] ?: 0) > 0 || (keyCount[230] ?: 0) > 0) m = m or PojavInput.MOD_LALT
        if (keyCount.containsKey(227) || keyCount.containsKey(231)) m = m or 0x0400
        return m
    }

    /** 键 id：正数 = scancode；负数 = 鼠标键。 */
    private fun down(id: Int, keycode: Int) {
        val n = keyCount[id] ?: 0
        keyCount[id] = n + 1
        if (n > 0) return
        if (id < 0) sendButton(-id, true)
        else input.key(id, keycode, modMask(), true)
    }

    private fun up(id: Int, keycode: Int) {
        val n = keyCount[id] ?: return
        if (n > 1) { keyCount[id] = n - 1; return }
        keyCount.remove(id)
        if (id < 0) sendButton(-id, false)
        else input.key(id, keycode, modMask(), false)
    }

    private fun hold(b: ControlButton) {
        if (b.action == ActionType.MOUSE) return down(-b.mouseButton, 0)
        down(b.scancode, b.keycode)
        if (b.scancode2 != 0) down(b.scancode2, b.keycode2)
    }

    private fun letGo(b: ControlButton) {
        if (b.action == ActionType.MOUSE) return up(-b.mouseButton, 0)
        if (b.scancode2 != 0) up(b.scancode2, b.keycode2)
        up(b.scancode, b.keycode)
    }

    private fun tap(b: ControlButton) { hold(b); letGo(b) }
    private fun tapKey(scan: Int, key: Int) { input.key(scan, key, 0, true); input.key(scan, key, 0, false) }

    private fun wheel(b: ControlButton) = input.wheel(0f, b.wheel.toFloat())

    private fun startRepeat(b: ControlButton, step: () -> Unit) {
        stopRepeat(b)
        step()
        val r = object : Runnable { override fun run() { step(); postDelayed(this, b.repeatMs.toLong()) } }
        repeaters[b] = r
        postDelayed(r, b.repeatMs.toLong())
    }

    private fun stopRepeat(b: ControlButton) { repeaters.remove(b)?.let(::removeCallbacks) }

    /** 发送文字：需要时先按 T 打开聊天，等聊天框出来再输入，最后回车。 */
    private fun sendText(b: ControlButton) {
        if (b.text.isEmpty()) return
        if (!b.textEnter) { input.text(b.text); return }
        tapKey(PojavInput.SCAN_T, 't'.code)
        postDelayed({ input.text(b.text) }, 150L)
        postDelayed({ tapKey(PojavInput.SCAN_RETURN, PojavInput.KEY_RETURN) }, 300L)
    }

    private val longTasks = mutableMapOf<Int, Runnable>()
    private val longActive = mutableSetOf<Int>()
    private val singleTasks = mutableMapOf<ControlButton, Runnable>()

    private fun startGesture(id: Int, b: ControlButton) {
        if (b.actions().any { it.gesture == ButtonGesture.LONG_PRESS }) {
            val job = Runnable {
                longTasks.remove(id)
                if (held[id] === b && shown(b)) {
                    longActive.add(id)
                    singleTasks.remove(b)?.let(::removeCallbacks)
                    fire(b, ButtonGesture.LONG_PRESS)
                    invalidate()
                }
            }
            longTasks[id] = job
            postDelayed(job, ViewConfiguration.getLongPressTimeout().toLong())
        }
        fire(b, ButtonGesture.PRESS)
    }

    private fun fire(b: ControlButton, gesture: ButtonGesture, instant: Boolean = false) {
        val parts = b.actions().filter { it.gesture == gesture }
        fun tapKey(part: ControlButton) = instant && part.mode == TriggerMode.TAP &&
            (part.action == ActionType.KEY || part.action == ActionType.MOUSE)
        for (part in parts) if (tapKey(part)) hold(part) else pressPart(part)
        if (instant) for (part in parts.asReversed()) {
            if (tapKey(part)) letGo(part) else release(part)
        }
        if (parts.any { it.action == ActionType.GROUP || it.action == ActionType.TOGGLE }) cancelHidden()
    }

    private fun finishGesture(id: Int, b: ControlButton, cancelled: Boolean = false) {
        longTasks.remove(id)?.let(::removeCallbacks)
        if (!cancelled && b.action == ActionType.STICK && sticks[b]?.forwardLocked == true) return
        val wasLong = longActive.remove(id)
        val parts = b.actions()
        for (part in parts.asReversed()) {
            if (part.gesture == ButtonGesture.PRESS || (wasLong && part.gesture == ButtonGesture.LONG_PRESS)) {
                if (!cancelled || part.mode != TriggerMode.TAP || part.action == ActionType.STICK) release(part)
            }
        }
        if (wasLong || cancelled) return
        if (parts.any { it.gesture == ButtonGesture.DOUBLE_CLICK }) {
            val pending = singleTasks.remove(b)
            if (pending != null) {
                removeCallbacks(pending)
                fire(b, ButtonGesture.DOUBLE_CLICK, true)
            } else {
                val job = Runnable {
                    singleTasks.remove(b)
                    if (shown(b)) fire(b, ButtonGesture.CLICK, true)
                    invalidate()
                }
                singleTasks[b] = job
                postDelayed(job, ViewConfiguration.getDoubleTapTimeout().toLong())
            }
        } else if (parts.any { it.gesture == ButtonGesture.CLICK }) fire(b, ButtonGesture.CLICK, true)
    }

    private fun pressPart(b: ControlButton) {
        when (b.action) {
            ActionType.KEY, ActionType.MOUSE -> when (b.mode) {
                TriggerMode.HOLD -> hold(b)
                TriggerMode.TAP -> Unit
                TriggerMode.LOCK -> if (locked.remove(b)) letGo(b) else { locked += b; hold(b) }
                TriggerMode.REPEAT -> startRepeat(b) { tap(b) }
            }
            ActionType.WHEEL -> if (b.mode == TriggerMode.REPEAT) startRepeat(b) { wheel(b) } else wheel(b)
            ActionType.TEXT -> sendText(b)
            ActionType.LAUNCHER -> onLauncher(b.launcher)
            ActionType.STICK, ActionType.DECORATION -> Unit
            ActionType.GROUP -> b.changeGroups(hiddenGroups)
            ActionType.TOGGLE -> allHidden = !allHidden
        }
    }

    private val sticks = mutableMapOf<ControlButton, Stick>()

    private fun stickKey(scan: Int, pressed: Boolean) {
        val code = dev.zpcl.nextlab.controls.Keys.byScancode(scan)?.keycode ?: (0x40000000 or scan)
        if (pressed) down(scan, code) else up(scan, code)
    }

    private fun moveStick(b: ControlButton, x: Float, y: Float) {
        val r = bounds(b)
        val radius = min(r.width(), r.height()) / 2f
        sticks.getOrPut(b) { Stick() }.move(b, (x-r.centerX())/radius, (y-r.centerY())/radius, ::stickKey)
    }

    private fun cancelHidden() {
        resetVisible()
        for ((id, b) in held.toMap()) if (!shown(b)) {
            held.remove(id)
            origin.remove(id)
            passLast.remove(id)
            finishGesture(id, b, cancelled = true)
        }
        for (b in sticks.keys.toList()) if (!shown(b)) release(b)
        for (b in singleTasks.keys.toList()) if (!shown(b)) singleTasks.remove(b)?.let(::removeCallbacks)
        for (part in locked.toList()) {
            val owner = layout.buttons.firstOrNull { it === part || part in it.extraActions }
            if (owner == null || !shown(owner)) { locked.remove(part); letGo(part) }
        }
    }

    private fun release(b: ControlButton) {
        if (b.action == ActionType.STICK) {
            sticks.remove(b)?.move(b, 0f, 0f, ::stickKey)
            return
        }
        when (b.action) {
            ActionType.KEY, ActionType.MOUSE -> when (b.mode) {
                TriggerMode.HOLD -> letGo(b)
                TriggerMode.TAP -> tap(b)
                TriggerMode.LOCK -> Unit
                TriggerMode.REPEAT -> stopRepeat(b)
            }
            ActionType.WHEEL -> stopRepeat(b)
            else -> Unit
        }
    }

    // ---- 触摸 ----

    internal var onEnterWorld: () -> Unit = {}
    internal var hotbarOptions = HotbarOptions()
    internal fun previewHotbar(settings: HotbarSettings, w: Int, h: Int) =
        settings.bounds(w,h,gameSize,hotbarOptions.scale)
    private fun hotbarBounds() = previewHotbar(setup.hotbar,width,height)
    private val hotbar = TouchHotbar(this, {
        buttonsVisible && !titleScreen && input.grabbed() == 1
    }) { index ->
        val rust = input as? RustGameInput
        if (rust != null && index < 9) {
            rust.selectSlot(index+1)
            true
        } else {
            // Never turn a long press into Ctrl+Q (discard stack).
            if (index == 10 && modMask() and PojavInput.MOD_LCTRL != 0) return@TouchHotbar false
            val key = dev.zpcl.nextlab.controls.Keys.byScancode(hotbarOptions.scans[index]) ?: return@TouchHotbar false
            if (keyCount.containsKey(key.scancode)) return@TouchHotbar false
            down(key.scancode, key.keycode)
            up(key.scancode, key.keycode)
            true
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (isRealMouse(e) && physicalMouse(e)) return true
        if (mouseLast) { mouseLast = false; invalidate() }
        if (!buttonsVisible) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                fingerDown(e.getX(i), e.getY(i), e.getPointerId(i), e.eventTime)
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) fingerMove(e.getX(i), e.getY(i), e.getPointerId(i))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex
                fingerUp(e.getX(i), e.getY(i), e.getPointerId(i), e.eventTime)
            }
            MotionEvent.ACTION_CANCEL -> releaseAll()
        }
        // Camera deltas go straight to the game. Only redraw when the overlay itself moves.
        if (e.actionMasked != MotionEvent.ACTION_MOVE || scene == Visibility.IN_MENU ||
            dragging.isNotEmpty() || held.values.any { it.action == ActionType.STICK }) {
            invalidate()
        }
        return true
    }

    private fun fingerDown(x: Float, y: Float, id: Int, time: Long) {
        syncGrab()
        val b = hit(x, y)
        if (b == null && scene == Visibility.IN_GAME && setup.hotbar.enabled) {
            refreshGameSize()
            if (hotbar.down(id,x,y,time,hotbarBounds(),setup.hotbar)) return
        }
        if (b != null) {
            if (b.action == ActionType.STICK) {
                if (b !in held.values) {
                    held[id] = b
                    moveStick(b, x, y)
                }
                return
            }
            held[id] = b
            if (!b.autoShow) origin[id] = b
            if (b.passThrough) passLast[id] = floatArrayOf(x, y)
            startGesture(id, b)
            if (b.movable) {
                longPress?.let(::removeCallbacks)
                longPress = Runnable {
                    // 长按：取消这次按键，改为拖动位置
                    if (held[id] === b) { finishGesture(id, b, cancelled = true); held.remove(id); origin.remove(id); dragging[id] = b; invalidate() }
                }.also { postDelayed(it, 450L) }
            }
            return
        }
        if (camId >= 0) {
            // 第二根空白处手指：开了手势控制就当滚轮
            if (setup.gesture && scrollId < 0) { scrollId = id; scrollY = y; scrollAcc = 0f; cancelCamHold() }
            return
        }
        camId = id
        camX = x; camY = y
        camStartX = x; camStartY = y
        camMoved = false
        camDownAt = System.currentTimeMillis()
        // 菜单里（非鼠标模式）靠绝对坐标定位；鼠标模式下光标不跟手指跳；游戏中鼠标被抓获，只发相对位移
        if (scene == Visibility.IN_MENU && !mouseMode) {
            cursorX = x; cursorY = y
            sendMove(x, y, 0f, 0f)
        }
        scheduleCamHold()
    }

    /** 空白处长按：游戏中按手势设置，菜单里 = 按住左键（拖物品）。 */
    private fun scheduleCamHold() {
        cancelCamHold()
        val (button, delay) = when {
            scene == Visibility.IN_GAME -> if (setup.gesture) setup.gestureLongPress.button to setup.gestureLongPressDelay else return
            mouseMode && !setup.trackpadClick -> return
            else -> 1 to setup.mouseLongPressDelay
        }
        camHold = Runnable {
            camHold = null
            if (camId >= 0 && !camMoved && scrollId < 0) { camHeldButton = button; down(-button, 0) }
        }.also { postDelayed(it, delay.toLong()) }
    }

    private fun cancelCamHold() { camHold?.let(::removeCallbacks); camHold = null }

    private fun clickButton(button: Int) {
        sendButton(button, true)
        sendButton(button, false)
    }

    private fun look(dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        cursorX = (cursorX + dx).coerceIn(0f, width.toFloat()); cursorY = (cursorY + dy).coerceIn(0f, height.toFloat())
        sendMove(cursorX, cursorY, dx, dy)
    }

    private fun fingerMove(x: Float, y: Float, id: Int) {
        if (hotbar.move(id,x,y)) return
        dragging[id]?.let { b -> cachedBounds = null; b.importedBounds = null; b.place(x, y, width.toFloat(), height.toFloat(), density); return }
        val old = held[id]
        if (old != null) {
            if (old.action == ActionType.STICK) { moveStick(old, x, y); return }
            passLast[id]?.let { p ->
                val k = sensitivity * setup.captureSensitivity / 100f
                val dx = (x - p[0]) * k; val dy = (y - p[1]) * k
                p[0] = x; p[1] = y
                if (scene == Visibility.IN_GAME) look(dx, dy)
            }
            if (!slidable(old) || bounds(old).contains(x, y)) return
            val now = hit(x, y)?.takeIf { slidable(it) && it !== old } ?: return
            longPress?.let(::removeCallbacks)
            finishGesture(id, old, cancelled = true); held[id] = now; startGesture(id, now); invalidate()
            if (!now.autoShow) origin[id] = now
            return
        }
        if (id == scrollId) {
            scrollAcc += y - scrollY; scrollY = y
            val step = dp(36f)
            while (abs(scrollAcc) >= step) {
                val dir = if (scrollAcc > 0) 1f else -1f
                input.wheel(0f, dir)
                scrollAcc -= dir * step
            }
            return
        }
        if (id != camId) return
        if (scrollId >= 0) { camX = x; camY = y; return }
        val slop = if (scene == Visibility.IN_GAME) touchSlop else dp(6f)
        if (!camMoved && (x - camStartX) * (x - camStartX) + (y - camStartY) * (y - camStartY) > slop * slop) {
            camMoved = true
            // 菜单里已经按住左键时继续拖（物品栏拖放），否则移动就取消长按
            cancelCamHold()
        }
        val pct = when {
            scene == Visibility.IN_GAME -> setup.captureSensitivity
            mouseMode -> setup.cursorSensitivity
            else -> 100 // 点击控制：光标跟手指走
        }
        val k = sensitivity * pct / 100f
        val dx = (x - camX) * k; val dy = (y - camY) * k
        camX = x; camY = y
        look(dx, dy)
    }

    private fun fingerUp(x: Float, y: Float, id: Int, time: Long) {
        if (hotbar.up(id,x,y,time)) return
        longPress?.let(::removeCallbacks); longPress = null
        dragging.remove(id)?.let {
            runCatching { ControlStore.save(context, layout, loadedFile) }
            loadedAt = loadedFile.lastModified()
            return
        }
        passLast.remove(id)
        origin.remove(id)
        held.remove(id)?.let { finishGesture(id, it); return }
        if (id == scrollId) { scrollId = -1; return }
        if (id != camId) return
        camId = -1
        cancelCamHold()
        if (camHeldButton != 0) { up(-camHeldButton, 0); camHeldButton = 0; return }
        if (camMoved || scrollId >= 0) return
        // 游戏中照 ZL 的 TouchpadLayout：没拖动、也没触发长按就算单击，不限时长（长按到点前抬起都算）；
        // 只有开了手势控制才发键，单击默认右键（放置 / 使用）。
        if (scene == Visibility.IN_GAME) {
            if (setup.gesture) clickButton(setup.gestureTap.button)
            return
        }
        // 菜单里轻点 = 左键（滑动控制下受「触控板式操作」控制）
        if (System.currentTimeMillis() - camDownAt < 250L) {
            val button = if (mouseMode) (if (setup.trackpadClick) 1 else 0) else 1
            if (button == 0) return
            if (!mouseMode) {
                cursorX = x; cursorY = y
                sendMove(x, y, 0f, 0f)
            }
            clickButton(button)
        }
    }

    /** 隐藏、失焦、退出前必须松开：否则游戏会以为某个键一直按着。锁定的键也一并解锁。 */
    fun releaseAll() {
        hotbar.reset()
        longPress?.let(::removeCallbacks); longPress = null
        for ((id, b) in held) finishGesture(id, b, cancelled = true)
        for (b in sticks.keys.toList()) release(b)
        singleTasks.values.forEach { removeCallbacks(it) }
        singleTasks.clear()
        for (b in repeaters.keys.toList()) stopRepeat(b)
        held.clear(); origin.clear(); passLast.clear(); locked.clear()
        dragging.clear()
        for ((id, _) in keyCount.toMap()) {
            if (id < 0) sendButton(-id, false) else input.key(id, 0, 0, false)
        }
        keyCount.clear()
        camId = -1
        cancelCamHold(); camHeldButton = 0; scrollId = -1
        if (mouseBits != 0) mouseButtons(0)
        invalidate()
    }

    fun toggleVisible() {
        buttonsVisible = !buttonsVisible
        if (!buttonsVisible) releaseAll()
        invalidate()
    }

    override fun setVisibility(v: Int) {
        super.setVisibility(v)
        updateCapture()
    }
}
