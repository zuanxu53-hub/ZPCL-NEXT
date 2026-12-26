package dev.zpcl.nextlab

import android.app.ActivityManager
import android.content.ContentResolver
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import dev.zpcl.nextlab.pcltheme.PclTheme
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** The control panel stays in ART's main process, never in the process hosting HotSpot. */
class EngineActivity : ComponentActivity() {
    private lateinit var body: LinearLayout
    private lateinit var engineContent: ScrollView
    private lateinit var feedbackView: ComposeView
    private var preview = false
    private var dismissedRun: String? = null
    private data class Feedback(val preview: Boolean, val stage: String, val verifiedReceipt: Boolean)
    private val feedback = mutableStateOf<Feedback?>(null)
    private val backToEngine = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = closeFeedback()
    }
    private var viewPage = PAGE_ENGINE
    private var busy = false
    private var activeRun: String? = null
    private var elapsedStart = 0L
    private val worker = Executors.newSingleThreadExecutor()
    private val timer = Handler(Looper.getMainLooper())
    private var status: TextView? = null
    private var probeButton: Button? = null
    private val version get() = intent.getStringExtra("versionId")?.takeIf { it.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._+\\-]{0,79}")) && ".." !in it }
    private val refreshRun = object : Runnable { override fun run() { updateRun() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PclPersonalize.load(this)
        viewPage = (savedInstanceState?.getString("page") ?: intent.getStringExtra("page")).let { if (it == PAGE_RUNTIME || it == PAGE_LICENSES) it else PAGE_ENGINE }
        val latest = getSharedPreferences("engine_screen", MODE_PRIVATE)
        activeRun = (savedInstanceState?.getString("run") ?: latest.getString("run", null))?.takeIf(ProbeEvidence::validId)
        elapsedStart = savedInstanceState?.getLong("started") ?: latest.getLong("started", 0)
        preview = savedInstanceState?.getBoolean("pickaxePreview") == true
        dismissedRun = savedInstanceState?.getString("dismissedRun")
        onBackPressedDispatcher.addCallback(this, backToEngine)
        render()
        window.hideSystemBars(edgeToEdge = false)
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.hideSystemBars(edgeToEdge = false)
    }
    override fun onResume() { super.onResume(); updateRun() }
    override fun onPause() { timer.removeCallbacks(refreshRun); super.onPause() }
    override fun onDestroy() { timer.removeCallbacks(refreshRun); worker.shutdown(); super.onDestroy() }
    override fun onSaveInstanceState(out: Bundle) {
        out.putString("run", activeRun); out.putString("page", viewPage); out.putLong("started", elapsedStart)
        out.putBoolean("pickaxePreview", preview); out.putString("dismissedRun", dismissedRun)
        super.onSaveInstanceState(out)
    }
    private fun dp(i: Int) = (resources.displayMetrics.density * i).roundToInt()
    private fun label(t: String, size: Int = 15, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size.toFloat(); setTextColor(0xff263b4c.toInt()); if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(0, dp(6), 0, dp(6)); if (bold && android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }
    private fun button(t: String, cb: () -> Unit): Button = Button(this).apply {
        text = t; isAllCaps = false; minHeight = dp(48); setOnClickListener { cb() }; body.addView(this)
    }
    private fun render() {
        timer.removeCallbacks(refreshRun); status = null; probeButton = null
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xfff2f6fa.toInt()); fitsSystemWindows = true }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(0xff1274d5.toInt()); setPadding(dp(7),0,dp(12),0) }
        bar.addView(Button(this).apply { text = "返回"; contentDescription = "返回"; setTextColor(Color.WHITE); setBackgroundColor(Color.TRANSPARENT); minimumWidth = dp(56); minHeight=dp(48); setOnClickListener { onBackPressedDispatcher.onBackPressed() } })
        bar.addView(label(when(viewPage) { PAGE_LICENSES -> "开源组件"; PAGE_RUNTIME -> "运行时管理"; else -> "内置引擎" }, 20, true).apply { setTextColor(Color.WHITE) }); root.addView(bar)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20),dp(12),dp(20),dp(22)) }
        engineContent = ScrollView(this).apply { addView(body) }
        feedbackView = ComposeView(this).apply {
            visibility = View.GONE
            setContent {
                feedback.value?.let { screen ->
                    val scale = LocalDeskStore(this@EngineActivity).uiScale.factor
                    PclTheme(palette = PclPersonalize.palette, uiScale = scale) { PclLaunchFeedback(screen.preview, screen.stage, screen.verifiedReceipt, ::closeFeedback) }
                }
            }
        }
        root.addView(FrameLayout(this).apply {
            addView(engineContent, FrameLayout.LayoutParams(-1, -1))
            addView(feedbackView, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        showFeedback(null)
        if (viewPage == PAGE_LICENSES) { showLicenses(); return }
        val incompatible = RuntimeProvision.incompatibility()
        val ready = incompatible == null && RuntimeProvision.isReady(this)
        body.addView(label(when { incompatible != null -> "运行时不兼容"; ready -> "运行时已安装"; else -> "准备 Java 运行时" }, 20, true))
        body.addView(label(incompatible ?: if (ready) "Java 17 已安装在本应用的私有目录，不读写其他启动器的数据。" else "随包提供 Android ARM64 Java 8 / 17 / 21 / 25，自检使用 Java 17（展开约 130 MiB）；安装游戏时按版本要求自动准备对应 Java。"))
        if (!ready && incompatible == null) button(if (busy) "正在准备…" else "准备运行时") { prepareRuntime() }.isEnabled = !busy
        if (viewPage == PAGE_RUNTIME && ready) button("打开引擎自检") { viewPage = PAGE_ENGINE; render() }
        if (viewPage == PAGE_ENGINE) {
            body.addView(label("Java 启动自检", 20, true))
            body.addView(label("由独立的 :game 进程启动随包的 Java 小程序。只有该程序返回本次校验信息，才会显示通过；它不是 Minecraft。"))
            probeButton = button("运行 Java 自检") { startProbe() }.apply { isEnabled = ready && !busy }
            button("预览镐子动画") {
                preview = true
                showFeedback(Feedback(preview = true, stage = "", verifiedReceipt = false))
            }.isEnabled = !busy
            status = label("尚无运行记录。").apply { setTextIsSelectable(true); body.addView(this) }
            body.addView(label("游戏窗口自检", 20, true))
            body.addView(label("不依赖 Java。通过真实 Android 窗口绘制两种颜色并回读像素，再提交缓冲区；这不是 Minecraft 首帧。"))
            button("测试图形窗口") { startActivity(Intent(this, PojavGraphicsProbeActivity::class.java)) }.isEnabled = !busy
            body.addView(label("本地游戏文件", 20, true))
            val selected = version
            val canImport = selected == "1.20.1" || selected == "1.21.1"
            body.addView(label(when {
                selected == null -> "先到版本选择页选一份配置。可校验原版 1.20.1 和 1.21.1 的本地文件。"
                !canImport -> "当前配置：$selected。此实验包仅识别原版 1.20.1 和 1.21.1 的游戏文件。"
                selected == "1.21.1" -> "可校验原版 1.21.1 文件。该版本需要 Java 21，安装时会自动准备内置 Java 21。"
                else -> "当前版本：$selected。导入与校验不会自动登录或启动游戏。"
            }))
            if (canImport) {
                button("导入本地游戏 ZIP") { pickGame() }.isEnabled = !busy
                button("检查已导入的游戏文件") { checkGame() }.isEnabled = !busy
            }
            if (preview) showFeedback(Feedback(preview = true, stage = "", verifiedReceipt = false))
            updateRun()
        }
        button("查看引擎来源与许可证") { viewPage = PAGE_LICENSES; render() }
    }
    private fun showFeedback(screen: Feedback?) {
        feedback.value = screen
        val showing = screen != null
        backToEngine.isEnabled = showing
        engineContent.visibility = if (showing) View.GONE else View.VISIBLE
        feedbackView.visibility = if (showing) View.VISIBLE else View.GONE
    }
    private fun closeFeedback() {
        if (preview) preview = false else dismissedRun = activeRun
        showFeedback(null)
        updateRun()
    }
    private fun prepareRuntime() {
        if (busy) return
        background("运行时准备结果", { RuntimeProvision.install(this); "已安装运行时，可以运行 Java 自检。" })
    }
    private fun background(title: String, work: () -> String) {
        if (busy) return; busy = true; render()
        worker.execute {
            val result = try { work() } catch (e: Exception) { "操作未完成：${e.message ?: e.javaClass.simpleName}" }
            runOnUiThread { if (!isFinishing && !isDestroyed) { busy = false; render(); dialog(title, result) } }
        }
    }
    private fun startProbe() {
        if (probeButton?.isEnabled != true) return
        if (!RuntimeProvision.isReady(this)) { dialog("运行时未安装", "请先准备运行时。"); return }
        val shared = getSharedPreferences("engine_screen", MODE_PRIVATE)
        val id = ProbeEvidence.newId(); val d = ProbeEvidence.directory(noBackupFilesDir, id)
        // Retain recent local receipts only; never touch imported game or user-selected files.
        d.parentFile?.listFiles()?.filter { it.isDirectory && ProbeEvidence.validId(it.name) }?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.deleteRecursively() }
        ProbeEvidence.write(d, "state", "queued"); activeRun = id; elapsedStart = System.currentTimeMillis()
        shared.edit().putString("run", id).putLong("started", elapsedStart).apply()
        try { startService(Intent(this, GameJvmService::class.java).setAction(GameJvmService.ACTION_PROBE).putExtra(GameJvmService.EXTRA_ID, id)) }
        catch (e: RuntimeException) { ProbeEvidence.write(d, "state", "系统未允许启动进程：${e.javaClass.simpleName}"); ProbeEvidence.write(d, "exit", "-1") }
        updateRun()
    }
    private fun updateRun() {
        timer.removeCallbacks(refreshRun)
        val text = status ?: return
        val id = activeRun ?: return
        val dir = ProbeEvidence.directory(noBackupFilesDir, id)
        val evidence = ProbeEvidence.read(dir, "java-result")?.let { ProbeEvidence.validResult(id, it) }
        val exit = ProbeEvidence.read(dir, "exit")
        val state = ProbeEvidence.read(dir, "state"); val pid = ProbeEvidence.read(dir, "pid")?.toIntOrNull()
        val age = (System.currentTimeMillis() - elapsedStart).coerceAtLeast(0)
        val alive = pid != null && getSystemService(ActivityManager::class.java).runningAppProcesses?.any { it.pid == pid && it.uid == applicationInfo.uid && it.processName == "$packageName:game" } == true
        val pending = exit == null && state != null && ((age < 8000 && pid == null) || (pid != null && (age < 3000 || alive) && age < 120_000))
        val stage = when {
            evidence != null -> "已收到 Java 回执，等待 JLI 返回…"
            state == "queued" -> "正在等待 :game 进程…"
            else -> state.orEmpty()
        }
        text.text = when {
            evidence != null && exit == "0" -> "Java 自检通过\n$evidence\nJLI 已正常返回。"
            exit != null -> "自检未通过（$exit）\n${state.orEmpty()}" + if (evidence == null) "\n未收到对应 Java 程序的回执。" else "\n已收到 Java 回执，但 JLI 未正常返回。"
            pending && evidence != null -> "$stage\n$evidence"
            pending -> stage
            evidence != null -> "已收到 Java 回执，但未确认 JLI 正常返回。"
            else -> "未收到 Java 回执。进程可能已退出或超时，不能判为通过。"
        }
        probeButton?.isEnabled = !pending && !alive && !busy && RuntimeProvision.isReady(this)
        if (!preview) {
            showFeedback(if (pending && id != dismissedRun) Feedback(false, stage, evidence != null) else null)
        }
        if ((pending || alive) && !isFinishing && !isDestroyed) timer.postDelayed(refreshRun, 650L)
    }
    private fun dialog(title: String, text: String) { PclMsgBox.Builder(this).setTitle(title).setMessage(text).setPositiveButton("关闭", null).show() }
    private fun showLicenses() {
        body.addView(label("PojavLauncher", 21, true))
        body.addView(label("上游：PojavLauncherTeam/PojavLauncher\n固定提交：b12ad048157b3aa255d078c235dd4571e1900309\n界面与 Android 进程管理为独立实现。"))
        val paths = mutableListOf<String>()
        fun collect(dir: String, depth: Int) { if(depth < 0) return; for (item in assets.list(dir).orEmpty()) { val path="$dir/$item"; if (item.endsWith(".txt",true) || item.endsWith(".json",true) || item == "LICENSE" || item == "NOTICE") paths += path else if ('.' !in item) collect(path, depth-1) } }
        for (root in listOf("licenses", "graphics-notices", "runtime")) collect(root, 2)
        for (p in paths.sorted()) button(p.substringAfterLast('/')) { runCatching { assets.open(p).bufferedReader().use { reader -> reader.readText() } }.onSuccess { dialog(p.substringAfterLast('/'), it) } }
    }
    @Suppress("DEPRECATION") private fun pickGame() { try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 91) } catch (_:android.content.ActivityNotFoundException) { dialog("无法导入", "系统没有可用的文件选择器。") } }
    @Deprecated("Platform picker result") override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 91 || resultCode != RESULT_OK) return
        val uri = data?.data?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT } ?: return; val v = version ?: return
        background("游戏文件导入", {
            val checked = contentResolver.openInputStream(uri)?.use { LocalGameAccess.install(this, it, v) } ?: error("无法打开所选文件")
            LocalGameAccess.describe(checked)
        })
    }
    private fun checkGame() { val v = version ?: return; background("游戏文件检查", { LocalGameAccess.status(this, v) }) }
    companion object { const val PAGE_ENGINE = "engine"; const val PAGE_RUNTIME = "runtime"; const val PAGE_LICENSES = "licenses" }
}
