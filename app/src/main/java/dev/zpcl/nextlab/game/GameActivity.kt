package dev.zpcl.nextlab

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.launch
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.Process
import android.system.Os
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import dev.zpcl.nextlab.controls.Pcl
import dev.zpcl.nextlab.pcltheme.PclTheme
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * 运行在一次性 `:game` 进程里的游戏窗口：SurfaceView → PojavGraphics 绑定 ANativeWindow，
 * 工作线程里按版本描述组装参数并经 JLI 启动 JVM。JVM 退出（或 System.exit）即结束该进程。
 */
class GameActivity : ComponentActivity(), SurfaceHolder.Callback {
    companion object {
        private const val TAG = "ZpclGame"
        private const val EXTRA_VERSION = "version"
        private const val EXTRA_MEMORY = "memory"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_SERVER = "server"
        /** 正版账号在加密存储里的 id；令牌本身绝不进 Intent。 */
        private const val EXTRA_ACCOUNT = "account"
        /** 第三方账户在加密存储里的 id；令牌同样不进 Intent。 */
        private const val EXTRA_THIRD_PARTY = "thirdParty"
        private const val GLFW_KEY_ESCAPE = 256
        const val LOG_NAME = "zpcl-latest.log"
        private const val MAX_LOG_LINES = 800
        /** 图形桥接上后多久还没提交过帧就收起启动层（毫秒）。 */
        private const val SPLASH_TIMEOUT_MS = 45_000L

        internal fun intent(context: Context, versionId: String, memoryMiB: Int, playerName: String,
                            server: String? = null, accountId: String? = null): Intent =
            Intent(context, GameActivity::class.java)
                .putExtra(EXTRA_VERSION, versionId).putExtra(EXTRA_MEMORY, memoryMiB).putExtra(EXTRA_NAME, playerName)
                .apply {
                    if (!server.isNullOrBlank()) putExtra(EXTRA_SERVER, server)
                    if (!accountId.isNullOrBlank()) putExtra(EXTRA_ACCOUNT, accountId)
                }

        /** 第三方登录：只带账号 id 与版本，凭据由 :game 进程自己读。 */
        internal fun thirdPartyIntent(context: Context, versionId: String, memoryMiB: Int, playerName: String,
                                      server: String?, accountId: String): Intent =
            intent(context, versionId, memoryMiB, playerName, server, null)
                .putExtra(EXTRA_THIRD_PARTY, accountId)

        /** 离线名：去掉空白，超长截断；为空时用 Player。 */
        internal fun playerName(raw: String): String =
            raw.trim().replace(Regex("\\s+"), "_").take(16).ifEmpty { "Player" }
    }

    private val main = Handler(Looper.getMainLooper())
    /** 启动层：镐子动画 + 进度文字；首帧出现后淡出，失败时重新显示。 */
    private val splash = GameSplashState()
    private lateinit var overlay: ComposeView
    private lateinit var fab: LinearLayout
    private lateinit var fabIcon: ImageView
    private lateinit var fabStats: LinearLayout
    private lateinit var fpsText: TextView
    private lateinit var memText: TextView
    private lateinit var menu: FrameLayout
    /** 最近的输出行（启动器提示 + JVM stdout/stderr），给「显示日志」用。 */
    private val logTail = ArrayDeque<String>()
    private var token = 0L
    /** 渲染缓冲尺寸（= 老版本 GLFW 窗口像素），给屏幕控件换算坐标。 */
    private val bufferSize = IntArray(2)
    private var input: PojavGraphicsInput? = null
    private var started = false
    private var launchRecorded = false
    private var shownFrame = false
    /** 首次看到游戏的图形桥登记时刻；用它兜底收起启动层，免得某一个信号失灵就永久盖住游戏。 */
    private var guestSeenAt = 0L
    /** 最近一次看到 JVM 输出的时刻：超时按「静默」算，整合包加载慢时不会误收起启动层。 */
    @Volatile private var lastOutputAt = 0L
    @Volatile private var lastLine = ""
    private var spec: LaunchSpec? = null
    private var options = LaunchOptions()
    private var versionOptions = VersionOptions()
    private val menuVersion by lazy {
        InstalledInfo.read(GameLayout.root(this), intent.getStringExtra(EXTRA_VERSION).orEmpty())
    }
    private lateinit var surface: SurfaceView
    /** 屏幕控件：所有版本都有（26.3 起走 SDL，老版本走 GLFW），盖在画面上、启动层下面。 */
    private lateinit var controls: GameTouchControls
    /** 游戏输入框 → Android 输入法。 */
    private lateinit var ime: ImeBridge
    /** 输入法是按钮手动呼出的：游戏没在等文字时也不自动收起。 */
    private var imeManual = false
    /** 「设置 → 控制设置」。 */
    private var controlSetup = ControlSetup()
    /** 打开控件编辑器前藏起了游戏控件层：回到游戏时要恢复。 */
    private var liveEditor: dev.zpcl.nextlab.controls.EditorSession? = null
    /** 「设置 → 其他 → 游戏内悬浮窗」。 */
    private var systemSetup = SystemSetup()
    private var lastSwapCount = 0L
    private var lastFpsAt = 0L
    private val overlayTick = object : Runnable {
        override fun run() {
            if (isFinishing) return
            updateOverlayStats()
            main.postDelayed(this, 1000L)
        }
    }
    private var gyro: GameGyro? = null
    private val keyboard = HardwareKeyboard()
    private var gamepad: GameGamepad? = null
    private var lastTextInput = -1
    private val imeTick = object : Runnable {
        override fun run() {
            if (isFinishing) return
            val on = controls.input.textInputActive()
            if (on != lastTextInput) {
                if (on == 1 && !ime.shown && resources.configuration.hardKeyboardHidden !=
                    android.content.res.Configuration.HARDKEYBOARDHIDDEN_NO) ime.show()
                if (on == 0 && lastTextInput == 1 && ime.shown && !imeManual) ime.hide()
                if (on == 0) imeManual = false
                lastTextInput = on
            }
            main.postDelayed(this, 250L)
        }
    }
    /** 渲染缓冲 / 视图尺寸；分辨率缩放时把触摸坐标换算到缓冲坐标。 */
    private val touchScale = Matrix()
    /** 悬浮菜单是否展开（带动画，不能只看 visibility）。 */
    private var menuOpen = false

    /** 诊断：启动各阶段到达的时间点（相对进入游戏页），失败弹窗里列出来，看卡在哪一步。 */
    private val t0 = android.os.SystemClock.elapsedRealtime()
    private val launchWallTime = System.currentTimeMillis()
    private val stages = ArrayList<String>()
    @Volatile private var jvmSpoke = false
    @Volatile private var crashDir: File? = null
    @Volatile private var diagnosticSecrets: List<String> = emptyList()
    private val exitState = GameExitState()

    private fun safeDiagnostic(text: String): String = redactGameDiagnostics(text, diagnosticSecrets)
    /** 离线皮肤的本机 Yggdrasil 服务；游戏进程结束时随之退出。 */
    @Volatile private var skinServer: OfflineYggdrasil? = null
    /** 最近的 [LWJGL] 行（开了 DebugLoader，能看到最后尝试加载的是哪个库）。 */
    private val lwjglLines = ArrayDeque<String>()
    @Volatile private var lwjglLoadFailed = false

    private fun stage(name: String) = synchronized(stages) {
        if (stages.none { it.endsWith(name) })
            stages += "%5.1fs  %s".format((android.os.SystemClock.elapsedRealtime() - t0) / 1000.0, name)
    }
    private fun stageText(): String = synchronized(stages) { stages.joinToString("\n") }

    /** 从 JVM 输出里认出关键阶段。 */
    private fun watch(line: String) {
        if (!jvmSpoke && !line.startsWith("[Launcher]")) { jvmSpoke = true; stage("JVM 已启动（有输出）") }
        if (line.startsWith("[LWJGL]") || line.startsWith("\t")) synchronized(lwjglLines) {
            if (line.startsWith("[LWJGL]")) { lwjglLines.addLast(line); while (lwjglLines.size > 12) lwjglLines.removeFirst() }
        }
        when {
            "Setting user:" in line -> stage("Minecraft 主类已运行")
            "Failed to load a library" in line -> { lwjglLoadFailed = true; stage("LWJGL 原生库加载失败") }
            "---- Minecraft Crash Report ----" in line -> stage("游戏生成了崩溃报告")
        }
    }

    /** 崩溃摘要：优先取输出里的崩溃报告（Description + 异常 + 前几行 at），其次 crash-reports 目录，再次最后一个异常。 */
    private fun crashSummary(gameDir: File?): String? {
        val lines = synchronized(logTail) { logTail.toList() }
        fun fromReport(report: List<String>): String? {
            val d = report.indexOfFirst { it.startsWith("Description:") }
            if (d < 0) return null
            return report.asSequence().drop(d).filter { it.isNotBlank() }.take(16)
                .joinToString("\n") { safeDiagnostic(it).take(500) }
        }
        val i = lines.indexOfFirst { "---- Minecraft Crash Report ----" in it }
        if (i >= 0) fromReport(lines.drop(i + 1))?.let { return it }
        runCatching {
            File(gameDir ?: return@runCatching null, "crash-reports").listFiles()
                ?.filter { it.isFile && it.lastModified() >= launchWallTime }
                ?.maxByOrNull { it.lastModified() }
                ?.let { file -> file.useLines { fromReport(it.take(400).toList()) } }
        }.getOrNull()?.let { return "（来自 crash-reports）\n$it" }
        val ex = Regex("^(Exception in thread .*|([\\w$]+\\.)+[\\w$]*(Exception|Error)(:.*)?)$")
        val e = lines.indexOfLast { ex.matches(it.trim()) }
        if (e >= 0) return lines.drop(e).take(10).joinToString("\n")
        return null
    }

    private fun diagnosis(gameDir: File?): String = buildString {
        crashSummary(gameDir)?.let { append("\n\n【崩溃原因】\n").append(it) }
        if (lwjglLoadFailed) {
            val l = synchronized(lwjglLines) { lwjglLines.toList() }
            if (l.isNotEmpty()) append("\n\n【LWJGL 加载记录】\n").append(l.takeLast(8).joinToString("\n"))
        }
        append("\n\n【启动阶段】\n").append(stageText())
    }

    private var logHeader = ""

    private fun writeConfiguration(version: String, memory: Int, settings: LaunchOptions?) {
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        logHeader = GameLogFormat.configuration(
            "${Build.MANUFACTURER} ${Build.MODEL}",
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "${Build.HARDWARE} | $abi | ${Runtime.getRuntime().availableProcessors()} CPUs",
            runCatching { LaunchSettings.ram(this) }.getOrNull(), version, memory, settings
        ).joinToString("\n") { GameLogFormat.event(safeDiagnostic(it), "INFO") }
        // 整段一次落盘，图形桥或 JVM 初始化失败时也能看到配置。
        writeLogLine(logHeader, sync = true)
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        pluginSession = PluginSession.attach(this, "java", state == null)
        val version = intent.getStringExtra(EXTRA_VERSION).orEmpty()
        val memory = intent.getIntExtra(EXTRA_MEMORY, 0)
        val name = playerName(intent.getStringExtra(EXTRA_NAME).orEmpty())
        runCatching {
            logSink = FileOutputStream(GameDirs.launchLog(this), false)
        }
        if (!GameLayout.validName(version) || memory !in 256..16384) {
            writeConfiguration(version.takeIf(GameLayout::validName) ?: "<invalid>", memory, null)
            fail("启动失败", "游戏版本或内存配置无效。", "Invalid game version or memory setting")
            return
        }
        val world = intent.getStringExtra(WorldQuickPlay.EXTRA)
        spec = LaunchSpec(version, memory, name, 0, 0, intent.getStringExtra(EXTRA_ACCOUNT),
            intent.getStringExtra(EXTRA_THIRD_PARTY), world)
        versionOptions = VersionSettings.read(this, version)
        // 首页「快速进入服务器」点进来的地址优先于版本里设置的自动进入服务器
        val server = intent.getStringExtra(EXTRA_SERVER)?.takeIf { VersionOptions.validServer(it) && it.isNotBlank() }
        options = versionOptions.copy(autoServer = if (world != null) "" else server ?: versionOptions.autoServer)
            .applyTo(LaunchSettings.read(this))
        writeConfiguration(version, memory, options)
        if (state == null) VersionSettings.countLaunch(this, version)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (options.fullscreen && Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.also {
            it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (options.sustainedPerformance && getSystemService(PowerManager::class.java)?.isSustainedPerformanceModeSupported == true)
            window.setSustainedPerformanceMode(true)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        systemSetup = SystemSetup.read(this)
        surface = SurfaceView(this).apply {
            // VirGL 服务线程持有 EGL 窗口，切到后台时尽量保留同一个 Surface。
            if (Build.VERSION.SDK_INT >= 34 && options.renderer == Renderer.VIRGL)
                setSurfaceLifecycle(SurfaceView.SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT)
            holder.addCallback(this@GameActivity)
            isFocusable = true; isFocusableInTouchMode = true
            setOnTouchListener { _, e -> motion(e) }
            setOnGenericMotionListener { _, e -> motion(e) }
            // 分辨率缩放：渲染缓冲按比例缩小，由系统合成器拉伸到全屏。
            addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
                val w = r - l; val h = b - t
                if (w > 0 && h > 0) {
                    val (bw, bh) = landscapeBuffer(w, h, options.scale)
                    (v as SurfaceView).holder.setFixedSize(bw, bh)
                }
            }
        }
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))
        // 顺序＝层次：画面 < 控件 < 启动层 < 悬浮按钮。SDL 版本确定后才会显示。
        controls = GameTouchControls(this).apply {
            visibility = View.GONE
            layoutOverride = versionOptions.controlLayout
            reloadIfChanged()
        }
        controlSetup = ControlSetup.read(this)
        controls.setup = controlSetup
        // 实体鼠标：游戏抓鼠时请求系统指针捕获，相对位移转视角；回到菜单就释放
        surface.setOnCapturedPointerListener { _, e -> controls.capturedMouse(e) }
        controls.onCaptureChange = { want ->
            if (want) { surface.requestFocus(); surface.requestPointerCapture() } else surface.releasePointerCapture()
        }
        gyro = GameGyro(this) { dx, dy -> controls.gyroLook(dx, dy) }
        gamepad = GameGamepad(this, controls)
        root.addView(controls, FrameLayout.LayoutParams(-1, -1))
        ime = ImeBridge(this)
        root.addView(ime, FrameLayout.LayoutParams(1, 1))
        controls.onLauncher = { ev ->
            when (ev) {
                dev.zpcl.nextlab.controls.LauncherEvent.IME -> { imeManual = !ime.shown; ime.toggle() }
                dev.zpcl.nextlab.controls.LauncherEvent.MENU -> toggleMenu()
                dev.zpcl.nextlab.controls.LauncherEvent.MOUSE_MODE -> {
                    controls.mouseMode = !controls.mouseMode
                    Toast.makeText(this, if (controls.mouseMode) "鼠标模式：菜单里拖动移动光标，轻点点击" else "触屏模式：点哪里就点哪里", Toast.LENGTH_SHORT).show()
                }
            }
        }
        buildSplash(root)
        buildFloating(root)
        setContentView(root)
        // Let the splash draw first, then compose and measure once while the game loads.
        menu.postDelayed({ prepareMenu() }, 400L)
        hideSystemBars()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = onBack()
        })
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** 启动层：PCL2 的加载卡片（浅蓝底、白卡片、MyLoading 镐子），复用启动器里移植的 Compose 控件。 */
    private fun buildSplash(root: FrameLayout) {
        overlay = ComposeView(this).apply {
            setContent { PclTheme { GameSplash(splash, onExit = ::quit) } }
            // 点一下就能收起，便于在信号失灵时直接看游戏画面。
            setOnClickListener { hideSplash() }
        }
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
    }

    private fun buildFloating(root: FrameLayout) {
        fabIcon = ImageView(this).apply {
            setImageResource(R.drawable.zpcl_fab); scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "ZPCL 菜单"
        }
        fpsText = TextView(this).apply {
            text = "FPS: 0"; textSize = 11f; setTextColor(Pcl.COLOR1); typeface = Typeface.DEFAULT_BOLD
        }
        memText = TextView(this).apply {
            text = "0MB/0MB"; textSize = 10f; setTextColor(0xFF525A66.toInt())
        }
        fabStats = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(8), 0)
            addView(fpsText); addView(memText)
        }
        fab = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            contentDescription = "ZPCL 菜单"
            outlineProvider = ViewOutlineProvider.BACKGROUND
            elevation = dp(2).toFloat()
            val iconSize = dp(36)
            addView(fabIcon, LinearLayout.LayoutParams(iconSize, iconSize))
            addView(fabStats, LinearLayout.LayoutParams(-2, -2))
        }
        root.addView(fab, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12); topMargin = dp(12) })
        applyOverlaySetup()
        var downX = 0f; var downY = 0f; var startX = 0f; var startY = 0f; var dragged = false
        fab.setOnClickListener { toggleMenu() }
        fab.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            view.x = view.x.coerceIn(0f, (root.width - view.width).coerceAtLeast(0).toFloat())
            view.y = view.y.coerceIn(0f, (root.height - view.height).coerceAtLeast(0).toFloat())
        }
        fab.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = v.x; startY = v.y; dragged = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!dragged && dx * dx + dy * dy > dp(6) * dp(6)) dragged = true
                    if (dragged) {
                        v.x = (startX + dx).coerceIn(0f, (root.width - v.width).coerceAtLeast(0).toFloat())
                        v.y = (startY + dy).coerceIn(0f, (root.height - v.height).coerceAtLeast(0).toFloat())
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragged) v.performClick()
            }
            true // 悬浮按钮上的触摸一律不传给游戏
        }

        menu = FrameLayout(this).apply {
            visibility = View.INVISIBLE
            isClickable = true
        }
        root.addView(menu, FrameLayout.LayoutParams(-1, -1))
    }

    private fun editGameLayout() {
        if (liveEditor != null || isFinishing) return
        val root = menu.parent as FrameLayout
        val previous = controls.visibility
        lateinit var canvas: View
        val editor = dev.zpcl.nextlab.controls.EditorSession(this, controls.activeLayoutFile(), true) {
            root.removeView(canvas)
            liveEditor = null
            controls.reloadIfChanged()
            controls.visibility = previous
            detachMenu()
            applyOverlaySetup()
        }
        canvas = editor.createView()
        liveEditor = editor
        menuOpen = true
        gyro?.stop()
        controls.captureAllowed = false
        controls.releaseAll()
        controls.visibility = View.GONE
        fab.visibility = View.GONE
        root.addView(canvas, FrameLayout.LayoutParams(-1, -1))
    }

    @Deprecated("Activity 结果回调")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        liveEditor?.result(requestCode, resultCode, data)
    }

    private var menuSession by mutableIntStateOf(0)
    private fun prepareMenu() {
        if (menu.childCount != 0 || isFinishing || isDestroyed) return
        menu.addView(ComposeView(this).apply {
            setContent { PclTheme { JavaMenu() } }
        }, FrameLayout.LayoutParams(-1, -1))
    }

    private fun toggleMenu() {
        liveEditor?.let { it.back(); return }
        if (menuOpen) { closeMenu(); return }
        menuOpen = true
        gyro?.stop()
        input?.clear()
        controls.captureAllowed = false
        keyboard.release(controls.input)
        gamepad?.releaseAll()
        controls.releaseAll()
        prepareMenu()
        menuSession++
        menu.visibility = View.VISIBLE
    }

    private var dismissMenu: (() -> Unit)? = null

    private fun closeMenu() {
        dismissMenu?.invoke() ?: detachMenu()
    }

    private fun detachMenu() {
        menuOpen = false
        if (gameResumed) gyro?.start(controlSetup)
        menu.visibility = View.INVISIBLE
        controls.captureAllowed = hasWindowFocus()
    }

    @Composable
    private fun JavaMenu() {
        val version by produceState(InstalledInfo(intent.getStringExtra(EXTRA_VERSION).orEmpty(), true, null, null, null)) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { menuVersion }
        }
        val slide = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()
        var page by remember { mutableIntStateOf(0) }
        var closing by remember { mutableStateOf(false) }
        var display by remember { mutableStateOf(systemSetup) }
        var inputOptions by remember { mutableStateOf(controlSetup) }
        var buttons by remember { mutableStateOf(controls.buttonsVisible) }
        var mouse by remember { mutableStateOf(controls.mouseMode) }
        var pad by remember { mutableStateOf(GamepadSetup.read(this).enabled) }
        var opacity by remember { mutableIntStateOf(systemSetup.menuBallOpacity) }
        fun leave(after: () -> Unit = {}) {
            if (closing) return
            closing = true
            scope.launch {
                slide.animateTo(0f, tween(120))
                if (systemSetup.menuBallOpacity != opacity) {
                    systemSetup = systemSetup.copy(menuBallOpacity = opacity)
                    SystemSetup.write(this@GameActivity, systemSetup)
                }
                detachMenu()
                page = 0
                after()
            }
        }
        LaunchedEffect(menuSession) {
            if (!menuOpen || liveEditor != null) return@LaunchedEffect
            closing = false
            page = 0
            display = systemSetup
            inputOptions = controlSetup
            buttons = controls.buttonsVisible
            mouse = controls.mouseMode
            opacity = systemSetup.menuBallOpacity
            slide.snapTo(0f)
            slide.animateTo(1f, tween(165))
        }
        DisposableEffect(Unit) {
            dismissMenu = { leave() }
            onDispose { dismissMenu = null }
        }
        fun updateDisplay(next: SystemSetup) {
            display = next.copy(menuBallOpacity = opacity)
            systemSetup = display
            SystemSetup.write(this, display)
            applyOverlaySetup()
        }
        fun updateInput(next: ControlSetup) {
            inputOptions = next
            controlSetup = next
            ControlSetup.write(this, next)
            controls.setup = next
        }
        GameMenu(
            edition = "Java 版",
            sections = javaMenuSections, hotbarBounds = controls::previewHotbar,
            page = page, select = { page = it }, slide = { slide.value },
            dismiss = { leave() }, edit = { leave(::editGameLayout) },
        ) {
            when (page) {
                0 -> {
                    JavaOverview(
                        version, versionOptions.icon, intent.getIntExtra(EXTRA_MEMORY, 0),
                        ime.shown, { leave { showLog() } }, ::copyLog,
                        { leave { imeManual = !ime.shown; ime.toggle() } }, { leave(::confirmForceQuit) }
                    )
                    GamePluginTools("java")
                }
                1 -> GameLinkSidebar { GameLinkActivity.open(this@GameActivity, spec?.playerName, it) }
                2 -> {
                    MenuGroup("屏幕控件") {
                        MenuToggle("显示屏幕控件", buttons) {
                            controls.toggleVisible()
                            buttons = controls.buttonsVisible
                        }
                        MenuToggle("鼠标模式", mouse) { mouse = it; controls.mouseMode = it }
                        MenuToggle("手势控制", inputOptions.gesture) { updateInput(inputOptions.copy(gesture = it)) }
                        MenuToggle("陀螺仪控制", inputOptions.gyro) { updateInput(inputOptions.copy(gyro = it)) }
                    }
                    MenuGroup("快捷栏") {
                        HotbarFields(inputOptions.hotbar, inMenu = true) { updateInput(inputOptions.copy(hotbar = it)) }
                    }
                    MenuGroup("外接设备") {
                        MenuToggle("手柄输入", pad) {
                            pad = it
                            GamepadSetup.write(this@GameActivity, GamepadSetup.read(this@GameActivity).copy(enabled = it))
                            gamepad?.reload()
                        }
                    }
                }
                3 -> {
                    MenuGroup("游戏画面") {
                        MenuToggle("优先使用高刷新率", display.javaHighRefresh) {
                            updateDisplay(display.copy(javaHighRefresh = it))
                            applyGameRefreshRate()
                        }
                    }
                    MenuGroup("悬浮球") {
                        MenuToggle("显示悬浮球", display.showMenuBall) { updateDisplay(display.copy(showMenuBall = it)) }
                        if (display.showMenuBall) {
                            MenuToggle("显示帧率", display.showFps) { updateDisplay(display.copy(showFps = it)) }
                            MenuToggle("显示内存", display.showMemory) { updateDisplay(display.copy(showMemory = it)) }
                            MenuOpacity(opacity) { opacity = it; fab.alpha = it / 100f }
                        } else PclText("按系统返回键可重新打开游戏菜单。", color = pclPalette.gray2, fontSize = 12)
                    }
                }
            }
        }
    }

    private fun logSnapshot(): String = synchronized(logTail) {
        listOf(logHeader, logTail.joinToString("\n")).filter { it.isNotEmpty() }.joinToString("\n")
    }.ifEmpty { "（暂无输出）" }

    /** 「显示日志」：PCL 弹窗，等宽字体、可选中、自动滚到末尾；「复制」不关闭弹窗。 */
    private fun showLog(then: (() -> Unit)? = null) {
        val text = TextView(this).apply {
            this.text = logSnapshot(); textSize = 11f; typeface = Typeface.MONOSPACE
            setTextColor(0xFF404040.toInt()); setTextIsSelectable(true); setPadding(dp(6), 0, dp(6), 0)
        }
        val scroll = ScrollView(this).apply { addView(text) }
        val box = PclMsgBox.Builder(this).setTitle("游戏日志").setView(scroll)
            .setPositiveButton("关闭", null).setNeutralButton("复制", null).setNegativeButton("刷新", null).create()
        then?.let { box.setOnDismissListener { it() } }
        box.show()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        box.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener { copyLog() }
        box.getButton(DialogInterface.BUTTON_NEGATIVE).setOnClickListener {
            text.text = logSnapshot(); scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun copyLog() {
        val log = GameDirs.launchLog(this)
        val text = logSnapshot() + "\n\n日志文件：" + log.path
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("ZPCL 游戏日志", text))
        Toast.makeText(this, "已复制最近 ${synchronized(logTail) { logTail.size }} 行", Toast.LENGTH_SHORT).show()
    }

    private fun remember(line: String) = synchronized(logTail) {
        logTail.addLast(line)
        while (logTail.size > MAX_LOG_LINES) logTail.removeFirst()
    }

    private fun confirmForceQuit() {
        PclMsgBox.Builder(this).setTitle("强制退出")
            .setMessage("将立即结束游戏进程，不会等待游戏保存。\n尚未保存的存档进度可能丢失，确定要强制退出吗？")
            .setPositiveButton("强制退出") { _, _ -> forceQuit() }
            .setNegativeButton("取消", null).show()
    }

    /** 强制退出：不等游戏保存，直接结束 `:game` 进程。 */
    private fun forceQuit() {
        Log.w(TAG, "Force quit requested")
        quit()
    }

    private fun motion(e: MotionEvent): Boolean {
        if (menuOpen) return true
        val target = input ?: return false
        if (touchScale.isIdentity) return target.onMotion(e)
        val scaled = MotionEvent.obtain(e)
        scaled.transform(touchScale)
        return try { target.onMotion(scaled) } finally { scaled.recycle() }
    }

    private fun hideSystemBars() {
        if (!options.fullscreen) return
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        }
    }

    private fun applyOverlaySetup() {
        if (!this::fab.isInitialized) return
        val show = systemSetup.showMenuBall
        fab.visibility = if (show && liveEditor == null) View.VISIBLE else View.GONE
        fab.alpha = systemSetup.menuBallOpacity.coerceIn(SystemSetup.MIN_BALL_OPACITY, SystemSetup.MAX_BALL_OPACITY) / 100f
        val hasStats = systemSetup.showFps || systemSetup.showMemory
        fpsText.visibility = if (systemSetup.showFps) View.VISIBLE else View.GONE
        memText.visibility = if (systemSetup.showMemory) View.VISIBLE else View.GONE
        fabStats.visibility = if (hasStats) View.VISIBLE else View.GONE
        val pad = dp(4)
        fab.setPadding(pad, pad, if (hasStats) dp(2) else pad, pad)
        fab.background = gameBallBackground(resources.displayMetrics.density)
        main.removeCallbacks(overlayTick)
        if (show && hasStats) {
            lastSwapCount = if (token != 0L) PojavGraphics.nativeSwapCount(token) else 0L
            lastFpsAt = SystemClock.elapsedRealtime()
            updateOverlayStats()
            main.postDelayed(overlayTick, 1000L)
        }
    }

    private fun updateOverlayStats() {
        if (systemSetup.showFps) {
            val now = SystemClock.elapsedRealtime()
            val t = token
            val swaps = if (t != 0L) PojavGraphics.nativeSwapCount(t) else 0L
            val dt = now - lastFpsAt
            if (dt > 0 && swaps >= lastSwapCount) {
                val fps = ((swaps - lastSwapCount) * 1000L / dt).toInt().coerceAtLeast(0)
                fpsText.text = "FPS: $fps"
            } else if (t == 0L) {
                fpsText.text = "FPS: 0"
            }
            lastSwapCount = swaps
            lastFpsAt = now
        }
        if (systemSetup.showMemory) {
            val ram = LaunchSettings.ram(this)
            memText.text = "${ram.usedMiB}MB/${ram.totalMiB}MB"
        }
    }

    private var gameResumed = false
    private var requestedHz = 0f

    private fun applyGameRefreshRate() {
        if (!this::surface.isInitialized) return
        val target = surface.holder.surface
        val display = surface.display
        val hz = if (gameResumed && systemSetup.javaHighRefresh && display != null && target.isValid) {
            val current = display.mode
            display.supportedModes.filter {
                it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
            }.maxOfOrNull { it.refreshRate }?.takeIf { it > 60.5f } ?: 0f
        } else 0f
        if (window.attributes.preferredRefreshRate != hz) {
            window.attributes = window.attributes.also { it.preferredRefreshRate = hz }
        }
        if (Build.VERSION.SDK_INT >= 30 && target.isValid && requestedHz != hz) {
            try {
                target.setFrameRate(hz, android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
                requestedHz = hz
            } catch (e: RuntimeException) {
                Log.w(TAG, "Failed to set surface refresh rate, using system default", e)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 从控件编辑器回来：按新布局生效
        if (this::controls.isInitialized) {
            controls.captureAllowed = hasWindowFocus() && !menuOpen
            if (liveEditor == null) controls.reloadIfChanged()
            controlSetup = ControlSetup.read(this)
            controls.setup = controlSetup
        }
        systemSetup = SystemSetup.read(this)
        gameResumed = true
        applyGameRefreshRate()
        applyOverlaySetup()
        if (!menuOpen) gyro?.start(controlSetup)
        gamepad?.reload()
    }

    override fun onPause() {
        gameResumed = false
        applyGameRefreshRate()
        main.removeCallbacks(overlayTick)
        gyro?.stop()
        gamepad?.releaseAll()
        if (this::controls.isInitialized) {
            controls.captureAllowed = false
            keyboard.release(controls.input)
            controls.releaseAll()
        }
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (this::controls.isInitialized) {
            controls.captureAllowed = hasFocus && !menuOpen
            if (!hasFocus) keyboard.release(controls.input)
        }
        // 输入法弹出时游戏窗口会失焦，这时不能松开按键/打断输入
        if (hasFocus) hideSystemBars() else if (!(this::ime.isInitialized && ime.shown)) {
            input?.clear()
            gamepad?.releaseAll()
            if (this::controls.isInitialized) controls.releaseAll()
        }
    }

    /** 返回键 = Esc（打开游戏菜单）；隐藏悬浮球时按返回键打开启动器菜单；游戏未运行时才真正返回。 */
    private fun onBack() {
        liveEditor?.let { it.back(); return }
        if (menuOpen) { closeMenu(); return }
        if (!systemSetup.showMenuBall && started && !splash.failed) { toggleMenu(); return }
        val t = token
        if (started && t != 0L && !splash.failed) {
            // SDL 版本（有屏幕控件）走 SDL 队列，GLFW 版本仍走 Pojav 回调。
            if (this::controls.isInitialized && controls.visibility == View.VISIBLE) {
                controls.input.key(PojavInput.SCAN_ESCAPE, PojavInput.KEY_ESCAPE, 0, true)
                controls.input.key(PojavInput.SCAN_ESCAPE, PojavInput.KEY_ESCAPE, 0, false)
            } else {
                PojavGraphics.key(t, GLFW_KEY_ESCAPE, 0, 1, 0); PojavGraphics.key(t, GLFW_KEY_ESCAPE, 0, 0, 0)
            }
        } else quit()
    }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!menuOpen && gamepad?.onKeyEvent(event) == true) return true
        if (!menuOpen && this::controls.isInitialized && controls.visibility == View.VISIBLE &&
            event.keyCode != controlSetup.imeKey && event.flags and KeyEvent.FLAG_SOFT_KEYBOARD == 0 &&
            event.isFromSource(android.view.InputDevice.SOURCE_KEYBOARD) &&
            keyboard.dispatch(event, controls.input)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (!menuOpen && gamepad?.onMotionEvent(ev) == true) return true
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (menuOpen) return super.onKeyDown(keyCode, event)
        // 「控制设置 → 呼出输入法按键」
        if (controlSetup.imeKey != 0 && keyCode == controlSetup.imeKey && this::ime.isInitialized) {
            if (event.repeatCount == 0) { imeManual = !ime.shown; ime.toggle() }
            return true
        }
        return input?.onKey(event) == true || super.onKeyDown(keyCode, event)
    }
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (menuOpen) return super.onKeyUp(keyCode, event)
        if (controlSetup.imeKey != 0 && keyCode == controlSetup.imeKey) return true
        return input?.onKey(event) == true || super.onKeyUp(keyCode, event)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        requestedHz = 0f
        applyGameRefreshRate()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (width <= 0 || height <= 0 || exitState.isFinished) return
        // SDL 在 JVM 启动时读取原生窗口尺寸，不能先绑定旋转过渡帧。
        if (height > width) {
            val (bw, bh) = landscapeBuffer(surface.width.takeIf { it > 0 } ?: width,
                surface.height.takeIf { it > 0 } ?: height, if (surface.width > 0) options.scale else 1f)
            holder.setFixedSize(bw, bh)
            return
        }
        applyGameRefreshRate()
        if (!launchRecorded) {
            launchRecorded = true
            GameDirs.markRunning(this).onFailure { Log.w(TAG, "Failed to record game process state") }
        }
        try {
            if (token == 0L) {
                token = PojavGraphics.nativeBind(holder.surface)
                if (token == 0L) { fail("启动失败", "无法绑定游戏窗口（ANativeWindow）。", "Failed to bind ANativeWindow"); return }
                input = PojavGraphicsInput(token)
            }
            PojavGraphics.resize(token, width, height)
            bufferSize[0] = width; bufferSize[1] = height
            touchScale.reset()
            if (surface.width > 0 && surface.height > 0 && (surface.width != width || surface.height != height))
                touchScale.setScale(width.toFloat() / surface.width, height.toFloat() / surface.height)
        } catch (e: LinkageError) {
            fail("启动失败", "图形库不可用：${e.javaClass.simpleName}：${e.message}", GameLogFormat.failure("Graphics library load", e, diagnosticSecrets)); return
        }
        // 开了分辨率缩放时，等缩小后的缓冲尺寸到达再启动，避免游戏先按全分辨率建窗口。
        val waitingScale = surface.width > 0 && surface.height > 0 &&
            landscapeBuffer(surface.width, surface.height, options.scale) != (width to height)
        if (!started && !waitingScale) {
            started = true
            val s = spec!!.copy(width = width, height = height)
            // JLI 在新线程里跑 Java main，这里只需够深的栈给启动前的准备代码。
            Thread(null, { runGame(s) }, "zpcl-jvm", 16L shl 20).start()
            main.postDelayed(::poll, 500)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        input?.clear(); input = null
        val old = token; token = 0L
        if (old != 0L) PojavGraphics.nativeRelease(old)
    }

    /** 游戏交换出第一帧后收起提示层。 */
    private fun poll() {
        if (isFinishing || splash.failed) return
        val t = token
        val st = if (t != 0L) PojavGraphics.nativeState(t) else 0
        if ((st and PojavGraphics.GUEST_LOADED) != 0) {
            stage("游戏已接上图形桥（GLFW 窗口）")
            if (guestSeenAt == 0L) guestSeenAt = SystemClock.elapsedRealtime()
        }
        if ((st and PojavGraphics.CONTEXT_FAILED) != 0 && (st and PojavGraphics.GUEST_SWAP) == 0) {
            fail("无法创建图形上下文", "渲染器 ${options.renderer.label} 没能建立 OpenGL 上下文，请检查设备驱动兼容性。\n" +
                "请在「设置 → 启动 → 渲染器」换一个渲染器再试；具体原因见图形初始化日志。\n\n日志：${GameDirs.launchLog(this).path}",
                "OpenGL context creation failed: ${options.renderer.library}")
            return
        }
        if ((st and PojavGraphics.GUEST_SWAP) != 0) {
            stage("游戏画出第一帧")
            hideSplash()
        } else if (guestSeenAt != 0L &&
            SystemClock.elapsedRealtime() - maxOf(guestSeenAt, lastOutputAt) > SPLASH_TIMEOUT_MS) {
            /* 图形桥接上了却一直没收到「已向窗口提交帧」：可能是表面建在离屏缓冲上，或者窗口被重建。
             * 不能再把游戏整块盖住，收起后至少能看到实际画面（或空白）并导出日志。 */
            hideSplash()
            logLine("[Launcher] No frame or output after ${SPLASH_TIMEOUT_MS / 1000}s, hiding splash", "WARN")
            Toast.makeText(this, "没有收到游戏画面，已收起启动层；若仍空白请导出日志", Toast.LENGTH_LONG).show()
        }
        if (!shownFrame && lastLine.isNotEmpty()) {
            splash.status = "正在启动 Minecraft…"
            splash.detail = lastLine.take(160)
        }
        if (!shownFrame) main.postDelayed(::poll, 500)
    }

    private fun hideSplash() {
        if (shownFrame) return
        shownFrame = true
        overlay.animate().alpha(0f).setDuration(350).withEndAction {
            overlay.visibility = View.GONE; splash.hidden = true
        }.start()
    }

    private fun say(text: String) {
        remember("[Launcher] $text")
        stage(text)
        main.post { if (!splash.failed) splash.status = text }
    }

    private fun fail(title: String, text: String, diagnostic: String) = finishGame {
        logLine(diagnostic, "ERROR")
        GameFailure(title, text)
    }

    private fun runGame(spec: LaunchSpec) {
        var log: File? = null
        try {
            val gameRoot = GameLayout.root(this)
            val launchLog = GameDirs.launchLog(this)
            log = launchLog
            if (logSink == null) {
                logSink = FileOutputStream(launchLog, false)
                writeLogLine(logHeader, sync = true)
            }
            logLine("Render resolution: ${spec.width}x${spec.height}")
            say("正在读取版本 ${spec.versionId}…")
            val profile = GameLayout.resolve(gameRoot, spec.versionId)
            logLine("Minecraft main class: ${profile.mainClass}")
            logLine("Required Java version: ${profile.javaMajor}")
            val nativeDir = File(applicationInfo.nativeLibraryDir)
            options.renderer.unavailableReason(nativeDir)?.let { throw IOException("$it 请在「设置 → 启动 → 渲染器」换一个。") }
            say("正在准备 Java ${profile.javaMajor} 运行库（首次可能需要解压）…")
            val javaHome = JavaRuntimes.forGame(this, profile.javaMajor, versionOptions.java)
            val cache = File(noBackupFilesDir.parentFile, "cache").also { it.mkdirs() }
            // 26.1 的 GLFW 与 26.3 的 SDL 共用 3.4 原生库，输入桥接仍按窗口后端选择。
            val lwjgl34 = if (profile.usesSdl || profile.usesGlfw34) Lwjgl34.install(this) else null
            val patchedLwjgl = if (profile.usesSdl && profile.hasLwjgl34Core) {
                LwjglModulePatch.install(this, gameRoot, profile, checkNotNull(profile.lwjgl34Core).second)
            } else null
            val jnaDir = if (JnaRuntime.supports(profile.jnaVersion())) {
                logLine("[Launcher] JNA ${profile.jnaVersion()} · Android arm64 native 7.0.4")
                JnaRuntime.install(this)
            } else null
            val dirs = LaunchDirs(gameRoot, nativeDir, cache, lwjglJar(), lwjgl34, patchedLwjgl, jnaDir)
            val launcherVersion = packageManager.getPackageInfo(packageName, 0).versionName ?: "lab"
            val gameDir = GameLaunch.gameDirectory(gameRoot, profile.id, options).also { it.mkdirs() }
            crashDir = gameDir
            val optionsFile = File(gameDir, "options.txt")
            val hotbarOptions = HotbarOptions.read(optionsFile)
            main.post {
                controls.hotbarOptions = hotbarOptions
                controls.onEnterWorld = {
                    java.util.concurrent.ForkJoinPool.commonPool().execute {
                        val updated = HotbarOptions.read(optionsFile)
                        main.post { controls.hotbarOptions = updated }
                    }
                }
            }
            // 正版会话：主进程已经刷新过令牌，这里只按 id 取出（不联网）；
            // 取不到就明确报错——拿离线身份进正版存档会丢东西，比直接失败更糟。
            val account = spec.microsoftAccountId?.let { id ->
                GameSession.find(this, id) ?: throw IOException(
                    "找不到这个正版账号的登录信息（可能已被移除）。请回到首页重新登录，或切到离线模式启动。"
                )
            }
            // 第三方会话：同样只按 id 从加密存储取出，令牌与密码都不进 Intent。
            val thirdParty = spec.thirdPartyAccountId?.let { id ->
                ThirdPartyAccountStore(this).load().firstOrNull { it.id == id } ?: throw IOException(
                    "找不到这个第三方账号的登录信息（可能已被移除）。请回到首页重新登录，或切到离线模式启动。"
                )
            }
            diagnosticSecrets = listOfNotNull(
                account?.accessToken, account?.refreshToken, account?.xuid,
                thirdParty?.accessToken, thirdParty?.clientToken, thirdParty?.password,
            )
            // 皮肤/认证注入三选一：正版只用微软会话；第三方把 authlib-injector 指向它的认证服务器；
            // 离线才起本机 Yggdrasil（会连身份一起改掉，不能和上面两种混用）。
            val skin = when {
                account != null -> OfflineSkin.Prepared(emptyList(), null, null)
                thirdParty != null -> OfflineSkin.thirdPartyAgent(this@GameActivity, thirdParty.server)
                else -> OfflineSkin.prepare(this@GameActivity, spec.playerName, gameDir)
            }
            skinServer = skin.server
            val args = GameLaunch.arguments(profile, dirs, spec, launcherVersion,
                Runtime.getRuntime().availableProcessors(), Build.VERSION.RELEASE ?: "", options, skin.jvmArgs, account, thirdParty)
            setGraphicsEnvironment(dirs, spec)
            if (profile.usesSdl) {
                checkNotNull(lwjgl34)
                // SDL 用 dummy 视频驱动，窗口与 GL 仍走 libpojavexec；必须在客体 JVM 之前接管。
                say("正在准备 SDL3 运行库…")
                PojavSdl.install(this, File(lwjgl34, Lwjgl34.SDL).path)?.let { throw IOException("$it。请把启动日志反馈给我们。") }
                // 26.3 的键鼠走 SDL 队列，屏幕控件才有东西可发；老版本继续用 SurfaceView 的触摸。
                main.post { if (!isFinishing) { controls.visibility = View.VISIBLE; main.post(imeTick) } }
            } else {
                // 老版本照 ZL：同一套屏幕控件与手势，事件改走 Pojav 的 GLFW 队列；抓鼠时发相对位移转视角。
                main.post {
                    if (isFinishing) return@post
                    val glfw = GlfwGameInput({ token }, { bufferSize })
                    controls.input = glfw; ime.input = glfw
                    controls.visibility = View.VISIBLE
                }
            }
            say("正在启动 Java ${profile.javaMajor}…")
            if (exitState.isFinished) return
            val code = withLog {
                logLine("[Launcher] ${spec.versionId} · Java ${profile.javaMajor} · ${javaHome.path}")
                logLine("Game directory: ${gameDir.path}")
                logLine("Account type: " + when {
                    thirdParty != null -> "Third-party"
                    account != null -> "Microsoft"
                    else -> "Offline"
                })
                skin.note?.let { logLine("[Launcher] Authlib: $it") }
                // 正版令牌绝不能进日志：参数串里含 --accessToken，按「只记录结构、不记录值」的方式打。
                logLine("[Launcher] Launch arguments: " + redactArgs(args))
                // 与 FCL 相同：JLI 之前先全局加载声音和渲染器的 GL 库，LWJGL 之后拿到的是同一份。
                val preload = listOf("libopenal.so", options.renderer.library).distinct().map { File(dirs.nativeDir, it) }
                // System.exit 不会回到这里：exit 陷阱在调用 exit 的线程上回调，之后那个线程停住。
                val trap = EmbeddedJvm.ExitListener { exitCode -> gameExited(GameExitSource.JVM_EXIT, exitCode, gameDir, launchLog) }
                EmbeddedJvm.launch(javaHome, args, gameDir, EmbeddedJvm.Graphics(dirs.nativeDir, preload, ::logLine, trap))
            }
            gameExited(GameExitSource.JVM_RETURN, code, gameDir, launchLog)
        } catch (t: Throwable) {
            finishGame {
                logLine(GameLogFormat.failure("Game launch", t, diagnosticSecrets), "ERROR")
                stage("启动器抛出异常：${t.javaClass.simpleName}")
                GameFailure("启动失败", safeDiagnostic(t.message ?: t.javaClass.simpleName).take(1000) + failureDetails(crashDir, log))
            }
        }
    }

    private fun failureDetails(gameDir: File?, log: File?): String =
        runCatching { diagnosis(gameDir) }.getOrDefault("") +
            if (log?.isFile == true) "\n\n日志：${log.path}" else ""

    private fun gameExited(source: GameExitSource, code: Int, gameDir: File, log: File) = finishGame {
        val status = "${source.description}，退出代码 $code"
        val event = if (source == GameExitSource.JVM_EXIT) "JVM exit" else "JVM return"
        logLine("$event code: $code", if (code == 0) "INFO" else "ERROR")
        stage(status)
        GameExitState.failure(source, code) {
            // 非零退出时给日志线程一次最后的跟读机会。
            SystemClock.sleep(200)
            failureDetails(gameDir, log)
        }
    }

    /** 先落盘再退出 Activity，启动器一恢复便能读到结果。 */
    private fun finishGame(result: () -> GameFailure?) = exitState.complete {
        val failure = runCatching {
            result()?.let { GameFailure(safeDiagnostic(it.title), safeDiagnostic(it.details)) }
        }.getOrElse {
            logLine(GameLogFormat.failure("Exit diagnostics", it, diagnosticSecrets), "ERROR")
            GameFailure("游戏异常退出", "准备退出诊断失败（${it.javaClass.simpleName}）。")
        }
        GameDirs.finishGame(this, failure).onFailure { Log.w(TAG, "Failed to save game exit state") }
        main.post {
            runCatching { skinServer?.close() }
            finish()
            // 即使 Activity 没有走到 onDestroy，也必须结束被 exit 钩子挂起的 JVM。
            Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, 250)
        }
    }

    /**
     * 启动日志里的参数串：把令牌值替换成占位符。
     * `--accessToken <token>` 与 `--xuid <xuid>` 的**值**都不该出现在能被用户分享的日志里。
     */
    internal fun redactArgs(args: List<String>): String = redactLaunchArguments(args)

    /** 首启组件流程已校验并解压 LWJGL 3.3 glue JAR；启动时只复用，损坏时显示明确错误。 */
    private fun lwjglJar(): File {
        val file = File(noBackupFilesDir, "lwjgl3/lwjgl-glfw-classes.jar")
        if (!file.isFile || BundledComponents.sha256(file) !=
            BundledComponents.LEGACY_LWJGL_SHA256) {
            throw IOException("LWJGL 游戏类库缺失或校验失败。请重新打开启动器完成首次组件准备。")
        }
        return file
    }

    /**
     * gl_bridge 和渲染器共用 LIBGL_ES。不要额外设置 POJAV_RENDERER，Sodium 会据此误判启动器。
     * 从 POJAVEXEC_EGL（缺省系统 libEGL）取 EGL；
     * GL4ES 与 Pojav 的 opengles2 渲染器一致，MobileGlues 需要 ES 3.2 并自带 EGL 层。
     */
    private fun setGraphicsEnvironment(dirs: LaunchDirs, spec: LaunchSpec) {
        val r = options.renderer
        val env = linkedMapOf(
            "POJAV_NATIVEDIR" to dirs.nativeDir.path,
            // 26.3 核对 glGetError 的地址：SDL_GL_GetProcAddress 要查 LWJGL 加载的同一份渲染器库。
            "POJAV_GL_LIBRARY" to File(dirs.nativeDir, r.library).path,
            "LIBGL_ES" to if (r.es3) "3" else "2",
            "FORCE_VSYNC" to "false",
            "MESA_GLSL_CACHE_DIR" to dirs.cacheDir.path,
            "AWTSTUB_WIDTH" to spec.width.toString(),
            "AWTSTUB_HEIGHT" to spec.height.toString(),
            "ALSOFT_CONF" to audioConfig().path,
        )
        if (r == Renderer.GL4ES || r == Renderer.KRYPTON) {
            env["LIBGL_MIPMAP"] = "3"; env["LIBGL_NOERROR"] = "1"
            env["LIBGL_NOINTOVLHACK"] = "1"; env["LIBGL_NORMALIZE"] = "1"
            if (options.shaderLog) env["LIBGL_LOGSHADERERROR"] = "1"
        }
        env.putAll(r.mesaEnvironment(dirs.nativeDir, dirs.cacheDir))
        if (r.egl) env["POJAVEXEC_EGL"] = File(dirs.nativeDir, r.library).path
        if (r == Renderer.MOBILEGLUES) env["MG_DIR_PATH"] = mobileGluesDir(options.mobileGluesGl40).path
        // MobileGL 单进程构建：后端默认 DirectGLES；计时查询在多数移动驱动上不稳，默认关
        if (r == Renderer.MOBILEGL) env["MOBILEGL_DISABLE_TIMERQUERY"] = "1"
        env.forEach { (k, v) -> Os.setenv(k, v, true) }
    }

    /** MobileGlues 读 MG_DIR_PATH/config.json；OpenGL 4.0 版本只是把 customGLVersion 设为 40。 */
    private fun mobileGluesDir(gl40: Boolean): File {
        val dir = File(filesDir, "MG").also { it.mkdirs() }
        File(dir, "config.json").writeText(if (gl40) "{\"customGLVersion\": 40}\n" else "{}\n")
        return dir
    }

    /** OpenAL Soft 的缓冲：period_size × periods 越大越不容易爆音，但延迟越高。 */
    private fun audioConfig(): File = File(filesDir, "alsoft.conf").apply {
        writeText("[general]\nperiod_size = ${options.audio.period}\nperiods = ${options.audio.periods}\n")
    }

    /** 日志文件的输出流；必须一直持有，否则被回收时会关掉已 dup 到 1/2 的描述符。 */
    private var logSink: FileOutputStream? = null

    /** 启动器自己的行不经过 JVM 输出管道。 */
    private fun logLine(text: String) = logLine(text, "INFO")
    private fun logLine(text: String, level: String) =
        writeLogLine(GameLogFormat.event(safeDiagnostic(text), level), sync = true)

    private fun writeLogLine(line: String, sync: Boolean = false) {
        val sink = logSink ?: return
        runCatching {
            synchronized(sink) {
                sink.write((line + "\n").toByteArray(Charsets.UTF_8))
                if (sync) sink.fd.sync()
            }
        }
    }

    private fun <T> withLog(block: () -> T): T {
        val (readPipe, writePipe) = Os.pipe()
        try {
            Os.dup2(writePipe, 1)
            Os.dup2(writePipe, 2)
        } catch (error: Exception) {
            Os.close(readPipe)
            throw error
        } finally {
            Os.close(writePipe)
        }
        System.setOut(java.io.PrintStream(FileOutputStream(FileDescriptor.out), true))
        System.setErr(java.io.PrintStream(FileOutputStream(FileDescriptor.err), true))
        // 第三方 Mod 可能原样输出启动参数。先脱敏再写磁盘、logcat 或界面。
        Thread({
            try {
                FileInputStream(readPipe).bufferedReader().useLines { lines ->
                    lines.forEach { raw ->
                        val full = safeDiagnostic(raw)
                        writeLogLine(full)
                        val line = full.take(4_000)
                        Log.i("jrelog", line)
                        remember(line)
                        watch(line)
                        if (line.isNotBlank()) { lastLine = line; lastOutputAt = SystemClock.elapsedRealtime() }
                    }
                }
            } finally {
                // FileInputStream(FileDescriptor) 不持有该描述符的所有权。
                runCatching { Os.close(readPipe) }
            }
        }, "zpcl-log").apply { isDaemon = true }.start()
        return block()
    }

    private fun quit() = finishGame { null }

    private var pluginSession: PluginSession? = null

    override fun onDestroy() {
        pluginSession?.close()
        gyro?.stop()
        gamepad?.releaseAll()
        if (this::controls.isInitialized) controls.releaseAll()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
        if (isFinishing && exitState.isFinished) Process.killProcess(Process.myPid())
    }
}
