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
    private var inputPath: File? = null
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
        val enabled = !preparing && RustControlsStore(home).usesOverlay()
        inputPath = RustGameInput.configure(home, enabled).takeIf { enabled }
        System.loadLibrary("sunrise_android")
        super.onCreate(state)
        if (log == null) return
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

    private fun revealGame() {
        if (!cover.isShowing || isFinishing || isDestroyed || splash.failed) return
        splash.onReveal = null
        cover.dismiss()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        inputPath?.let { endpoint -> touch = RustTouchOverlay(this, endpoint) { overlay.menu() } }
        overlay.attach(window.decorView)
    }

    // JNI 可能在 super.onCreate 期间从渲染线程回调，首帧也可能只是启动控制台。
    fun firstFrame() {
        if (nativeFrameAt < 0) nativeFrameAt = SystemClock.elapsedRealtime()
    }
    // 旧进程必须完全退出后，新进程才能读取设置并占用游戏目录。
    private val lifetime = android.os.Binder()
    internal fun restartToApply() {
        if (isFinishing || isDestroyed) return
        startActivity(android.content.Intent(this, RustLaunchActivity::class.java)
            .putExtras(Bundle().apply { putBinder(RustLaunchActivity.PREVIOUS_PROCESS, lifetime) }))
        finish()
    }

    fun restart() = runOnUiThread { finish() }
    fun restart(message: String) = restart()
    fun hideKeyboard() = runOnUiThread {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(window.decorView.windowToken,0)
    }
    fun capturePointer(enabled: Boolean) = runOnUiThread {
        val view = window.decorView
        if (enabled) { view.requestFocus(); view.requestPointerCapture() } else view.releasePointerCapture()
    }
    fun keepWorking(reason: String, line: String, on: Boolean) = Unit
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

    override fun onResume() {
        super.onResume()
        resumed = true
        if (::overlay.isInitialized) overlay.onResume()
    }

    internal fun refreshTouch() = touch?.refresh()
    internal fun releaseTouch() = touch?.release()

    override fun onPause() {
        resumed = false
        startup.frame(false)
        releaseTouch()
        super.onPause()
    }

    override fun onDestroy() {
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
