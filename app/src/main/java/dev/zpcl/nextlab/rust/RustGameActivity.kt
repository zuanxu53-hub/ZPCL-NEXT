// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.app.NativeActivity
import android.os.Bundle
import android.os.Process
import android.system.Os
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceHolder
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentDialog
import androidx.compose.ui.platform.ComposeView
import dev.zpcl.nextlab.pcltheme.PclTheme
import kotlinx.coroutines.*
import androidx.annotation.Keep
import java.io.File

/** Android NativeActivity 只承载游戏，版本选择、文件准备和进程退出均由 NEXT 管理。 */
@Keep
open class RustGameActivity : NativeActivity() {
    private var joinService: RustJoinService? = null
    private var touch: RustTouchOverlay? = null
    private var live = RustLiveSettings()
    private var useZpcl = false
    private lateinit var cover: ComponentDialog
    private val startup = RustRevealGate()
    private var gameSurface: SurfaceHolder? = null
    private var surfaceGeneration = 0
    private var sampling = false
    private var nextSample = 0L
    private var resumed = false
    @Volatile private var nativeFrameAt = -1L
    private val splash = GameSplashState()
    private lateinit var overlay: RustGameOverlay
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun getFilesDir(): File = File(super.getFilesDir(), "rust/26.3-0.9.3")

    override fun onCreate(state: Bundle?) {
        val preparing = this is RustPrepareActivity
        if (preparing) {
            val memory = android.app.ActivityManager.MemoryInfo()
            getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(memory)
            val jobs = RustPreparation.jobs(Runtime.getRuntime().availableProcessors(),
                memory.availMem / 1048576L, memory.lowMemory)
            if (jobs > 1) Os.setenv("SUNRISE_PREPARE_JOBS", jobs.toString(), true)
        }
        splash.logs = "内置 Java 25 已就绪，正在初始化游戏引擎。"
        val home = filesDir
        home.mkdirs()
        Os.setenv("RUST_MIN_STACK","16777216",true)
        File(home,"launcher-open").delete()
        File(home,"launcher-play").writeText("")
        File(home,"android-launcher.json").writeText("""{"profile":0,"open_directly":true,"onboarding":"complete"}""")
        val log = if (preparing) null else RustStartupLog(File(home, "logs/latest.log"))
        if (!preparing) {
            val name = intent.getStringExtra(RustPlayer.NAME)
            if (name != null) Os.setenv("SUNRISE_PLAYER_NAME", name, true)
            if (intent.getBooleanExtra(RustPlayer.ONLINE, false)) {
                val session = RustPlayer.session(this)
                intent.getStringExtra(RustPlayer.THIRD_PARTY)?.let { id ->
                    val data = org.json.JSONObject(session.readText())
                    val service = RustJoinService.start(applicationContext, id, data)
                    joinService = service
                    Os.setenv("SUNRISE_API_DISCOVERY", service.url, true)
                }
                Os.setenv("SUNRISE_SESSION_FILE", session.path, true)
                scope.launch { delay(120_000); session.delete() }
            }
        }
        useZpcl = !preparing && RustControlsStore(home).usesOverlay()
        // A killed process can leave its AF_UNIX pathname behind. Only the new
        // game process owns this socket, never the resource preparer.
        if (!preparing) RustGameInput.removeStaleSocket(home)
        RustGameInput.configure(home, !preparing, intent.getStringExtra(RustLaunchActivity.SERVER),
            intent.getStringExtra(WorldQuickPlay.EXTRA))
        System.loadLibrary("sunrise_android")
        super.onCreate(state)
        if (log == null) return
        pluginSession = PluginSession.attach(this, "rust", state == null)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // NativeActivity 独占宿主窗口的 Surface，独立的应用内窗口才能盖住原生启动画面。
        cover = ComponentDialog(this, android.R.style.Theme_Material_Light_NoActionBar_Fullscreen).apply {
            setCancelable(false)
            window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            setContentView(ComposeView(this@RustGameActivity).apply {
                setContent { PclTheme { GameSplash(splash, ::finish, rust = true) } }
            })
            show()
            window?.setLayout(-1, -1)
        }
        applyLive(runCatching { RustControlsStore(home).liveSettings() }.getOrDefault(live))
        immersive()
        overlay = RustGameOverlay(this) { splash.logs }
        overlay.attach(cover.window!!.decorView)
        scope.launch {
            while (isActive && !isFinishing) {
                withContext(Dispatchers.IO) { log.poll() }
                if (log.tail.isNotBlank()) splash.logs = log.tail
                delay(if (cover.isShowing) 200L else 800L)
            }
        }
        scope.launch {
            val started = android.os.SystemClock.elapsedRealtime()
            while (isActive && !isFinishing && cover.isShowing) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (log.failure != null || now - started >= 20 * 60_000L) {
                    splash.status = "游戏启动失败"
                    splash.detail = log.failure ?: "准备超时，请检查网络和存储空间后重试。"
                    splash.failed = true
                    break
                }
                if (resumed && gameSurface?.surface?.isValid == true) {
                    if (startup.ready(now, log.handoff, log.renderer, nativeFrameAt)) {
                        revealGame()
                        break
                    }
                    if (now - started >= 1000 && now >= nextSample && !sampling) {
                        nextSample = now + 500
                        sampleGame()
                    }
                }
                if (now - started >= 8000 && splash.onReveal == null) {
                    splash.onReveal = ::revealGame
                }
                splash.status = when {
                    log.renderer -> "正在进入游戏"
                    else -> "正在加载 Minecraft 26.3"
                }
                splash.detail = "Rust  ·  已用时 ${(now - started) / 1000} 秒"
                delay(300)
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        super.surfaceCreated(holder)
        gameSurface = holder
        surfaceGeneration++
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        gameSurface = null
        surfaceGeneration++
        startup.frame(false)
        super.surfaceDestroyed(holder)
    }

    // Sample only NativeActivity's game surface, never the separate launcher dialog.
    private fun sampleGame() {
        val surface = gameSurface?.surface ?: return
        val generation = surfaceGeneration
        val bitmap = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888)
        sampling = true
        try {
            PixelCopy.request(surface, bitmap, { result ->
                sampling = false
                try {
                    if (generation == surfaceGeneration && resumed && !isDestroyed && cover.isShowing) {
                        val pixels = IntArray(bitmap.width * bitmap.height)
                        if (result == PixelCopy.SUCCESS) {
                            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                        }
                        startup.frame(result == PixelCopy.SUCCESS && RustRevealGate.gameImage(pixels))
                    }
                } finally { bitmap.recycle() }
            }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            sampling = false
            bitmap.recycle()
            startup.frame(false)
        }
    }

    internal fun sampleHubHeader(result: (android.graphics.Rect?) -> Unit) {
        val holder = gameSurface
        if (!resumed || cover.isShowing || holder == null || !holder.surface.isValid) {
            result(null)
            return
        }
        val generation = surfaceGeneration
        val bounds = holder.surfaceFrame
        val width = bounds.width()
        val height = bounds.height()
        if (width < 320 || height < 160) {
            result(null)
            return
        }
        val crop = android.graphics.Rect(0, 0, width, height)
        val w = minOf(width, 640)
        val h = maxOf(1, crop.height() * w / width)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(holder.surface, crop, bitmap, { code ->
                try {
                    if (code != PixelCopy.SUCCESS || generation != surfaceGeneration || !resumed || isDestroyed) {
                        result(null)
                    } else {
                        val pixels = IntArray(w * h)
                        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                        val hub = StarlingHeader.detect(pixels, w, h)
                        val host = window.decorView
                        fun map(r: android.graphics.Rect) = android.graphics.Rect(
                            r.left * host.width / w, r.top * host.height / h,
                            r.right * host.width / w, r.bottom * host.height / h)
                        result(hub?.let(::map))
                    }
                } finally { bitmap.recycle() }
            }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            bitmap.recycle()
            result(null)
        }
    }

    private fun revealGame() {
        if (!cover.isShowing || isFinishing || isDestroyed || splash.failed) return
        splash.onReveal = null
        cover.dismiss()
        switchTouch(useZpcl)
        applyLive(live)
        overlay.attach(window.decorView)
    }

    // JNI 可能在 super.onCreate 期间从渲染线程回调，首帧也可能只是启动控制台。
    fun firstFrame() {
        if (nativeFrameAt < 0) nativeFrameAt = SystemClock.elapsedRealtime()
    }
    // 旧进程必须完全退出后，新进程才能读取设置并占用游戏目录。
    private val lifetime = android.os.Binder()
    private var restarting = false

    internal fun switchTouch(enabled: Boolean) {
        useZpcl = enabled
        if (isFinishing || isDestroyed || !::cover.isInitialized || cover.isShowing) return
        if (!enabled) {
            touch?.close()
            touch = null
        } else if (touch == null) {
            touch = RustTouchOverlay(this, RustGameInput.endpoint(filesDir)) { overlay.menu() }
            touch?.applyLive(live)
        }
    }

    internal fun applyLive(settings: RustLiveSettings) {
        if (isFinishing || isDestroyed) return
        live = settings
        if (settings.keepAwake || (::cover.isInitialized && cover.isShowing))
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val orientation = if (settings.lockRotation) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED
            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (requestedOrientation != orientation) requestedOrientation = orientation
        touch?.applyLive(settings)
    }

    internal fun restartToApply(savedAndConfirmed: Boolean = false) {
        if (restarting || isFinishing || isDestroyed) return
        if (this is RustPrepareActivity) {
            finish()
            return
        }
        restarting = true
        releaseTouch()
        try {
            startActivity(RustLaunchActivity.restartIntent(this, lifetime, intent))
        } catch (error: RuntimeException) {
            restarting = false
            android.util.Log.e("RustGame", "Could not hand off restart", error)
            android.widget.Toast.makeText(this, "无法重启游戏，请保存进度后返回首页重试。", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        // NativeActivity can block in a lifecycle callback before onDestroy returns.
        // Only the explicit "saved and restart" action can time out this process.
        if (savedAndConfirmed) {
            kotlin.concurrent.thread(name = "RustRestartExit", isDaemon = true) {
                SystemClock.sleep(12_000L)
                android.util.Log.w("RustGame", "Native shutdown stalled during confirmed restart")
                Process.killProcess(Process.myPid())
            }
        }
        finish()
    }

    // Starling also calls restart(String) when the player explicitly asks for the launcher.
    fun restart() = runOnUiThread {
        if (File(filesDir, "launcher-open").exists()) finish() else restartToApply()
    }
    fun restart(message: String?) = restart()
    fun hideKeyboard() = runOnUiThread {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(window.decorView.windowToken,0)
    }
    fun capturePointer(enabled: Boolean) = runOnUiThread {
        val view = window.decorView
        if (enabled) { view.requestFocus(); view.requestPointerCapture() } else view.releasePointerCapture()
    }
    fun keepWorking(reason: String, line: String, on: Boolean) {
        if (this is RustPrepareActivity && on) reportWork(reason, line)
    }
    fun fileAccessAllowed() = false
    fun sunriseAndroidInstalled() = false
    fun padName(id: Int) = android.view.InputDevice.getDevice(id)?.name.orEmpty()
    fun padVendor(id: Int) = android.view.InputDevice.getDevice(id)?.vendorId ?: 0
    fun setDisplayPreferences(cutout: Int, orientations: Int, rotation: Int, width: Int, height: Int) =
        runOnUiThread { immersive() }

    @Suppress("DEPRECATION")
    private fun immersive() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }

    private val motion = RustGyro(this)

    // Starling's native touch controller calls these on the game thread.
    @Keep fun gyroscope(on: Boolean): Boolean = this !is RustPrepareActivity && motion.enable(on)

    @Suppress("DEPRECATION")
    @Keep fun takeGyro(): FloatArray = motion.turn.take(windowManager.defaultDisplay.rotation)

    override fun onResume() {
        super.onResume()
        resumed = true
        motion.foreground(true)
    }

    @Deprecated("Activity 结果回调")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (::overlay.isInitialized) overlay.editorResult(requestCode, resultCode, data)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (::overlay.isInitialized && overlay.nativeMenu && event.keyCode == android.view.KeyEvent.KEYCODE_BACK) {
            if (event.action == android.view.KeyEvent.ACTION_UP && !event.isCanceled) overlay.backInEditor()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("NativeActivity back")
    override fun onBackPressed() {
        if (!::overlay.isInitialized || !overlay.backInEditor()) super.onBackPressed()
    }

    internal fun editingControls(value: Boolean) { touch?.editing(value) }
    internal fun refreshTouch() = touch?.refresh()
    internal fun releaseTouch() = touch?.release()

    override fun onPause() {
        resumed = false
        motion.foreground(false)
        startup.frame(false)
        releaseTouch()
        super.onPause()
    }

    private var pluginSession: PluginSession? = null

    override fun onDestroy() {
        motion.close()
        pluginSession?.close()
        joinService?.close()
        touch?.close()
        if (intent.getBooleanExtra(RustPlayer.ONLINE, false)) RustPlayer.session(this).delete()
        scope.cancel()
        if (::overlay.isInitialized) overlay.close()
        if (::cover.isInitialized && cover.isShowing) cover.dismiss()
        super.onDestroy()
        Process.killProcess(Process.myPid())
    }
}

/** 只跟踪本次启动写入的日志，在引擎切换到游戏画面时撤下启动层。 */
internal class RustStartupLog(private val file: File) {
    private val previous = file.lastModified() to file.length()
    private var offset = 0L
    private var partial = ""
    @Volatile var controlsFailed = false
        private set
    @Volatile var resourcesDone = false
        private set
    var tail = ""
        private set
    @Volatile var renderer = false
        private set
    @Volatile var handoff = false
        private set
    @Volatile var failure: String? = null
        private set

    fun poll() {
        if (!file.isFile || (file.lastModified() to file.length()) == previous) return
        try {
            java.io.RandomAccessFile(file, "r").use { input ->
                if (input.length() < offset) { offset = 0; partial = "" }
                input.seek(offset)
                val size = minOf(input.length() - offset, 128L * 1024).toInt()
                if (size <= 0) return
                val data = ByteArray(size)
                input.readFully(data)
                offset += size
                val lines = partial + data.toString(Charsets.UTF_8)
                val complete = lines.substringBeforeLast('\n', "")
                if (complete.isNotEmpty()) {
                    val recent = complete.lines().takeLast(80)
                        .filterNot { "arguments " in it || "environment " in it }
                        .joinToString("\n") { redactGameDiagnostics(it).take(500) }
                    tail = (tail + "\n" + recent).takeLast(12000).lines().takeLast(80).joinToString("\n").trim()
                }
                if ("Sunrise: the game files were prepared in " in lines) resourcesDone = true
                if ("Sunrise: world renderer ready after" in lines) renderer = true
                if ("Sunrise: startup handoff " in lines) handoff = true
                val error = lines.substringAfter("Sunrise: the game files were not prepared:", "")
                if (error.isNotEmpty()) {
                    failure = when {
                        "Field too big for insn" in error || "assembler_aarch64.hpp" in error ->
                            "内置 Java 25 在 ARM64 指令生成阶段崩溃。请提供本次 hs_err_pid 日志。"
                        "Java 25" in error || "libstarling_java" in error ->
                            "内置 Java 25 启动失败，请查看资源转换日志。"
                        error.trimStart().startsWith("Control textures:") -> {
                            controlsFailed = true
                            "触控贴图下载失败，请在下载页补齐资源。"
                        }
                        else -> "资源转换失败：" + redactGameDiagnostics(error.trim().lineSequence().first()).take(180)
                    }
                }
                partial = lines.substringAfterLast('\n').takeIf { it.length <= 131072 }.orEmpty()
            }
        } catch (_: java.io.IOException) {
            // 引擎正在轮换日志，下次再读。
        }
    }
}
