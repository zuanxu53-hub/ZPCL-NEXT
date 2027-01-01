// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import dev.zpcl.nextlab.controls.EditorSession
import androidx.activity.ComponentDialog
import kotlinx.coroutines.*
import dev.zpcl.nextlab.controls.ControlStore
import dev.zpcl.nextlab.controls.Pcl
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

/** 使用应用内子窗口，避免 NativeActivity 的原生 Surface 遮住菜单。 */
internal class RustGameOverlay(private val activity: Activity, private val logs: () -> String) {
    private val app = activity.applicationContext
    private var setup = SystemSetup.read(app)
    private var panels: Dialog? = null
    private var editorBox: ComponentDialog? = null
    private var editor: EditorSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun preload() = scope.async { readRustMenu(activity) }
    private var prepared = preload()
    private var scaleJob: Job? = null

    init { resumePendingScale() }

    private fun resumePendingScale() {
        if (scaleJob?.isActive == true) return
        scaleJob = scope.launch {
            val home = RustGame.home(app)
            val store = RustControlsStore(home)
            val channel = RustControlChannel.connect(home)
            while (isActive && store.waitingPercent() != null) {
                delay(1200)
                if (!RustGameInput.endpoint(home).exists()) continue
                val ready = withContext(Dispatchers.Main) {
                    panels == null && !activity.isFinishing && activity.hasWindowFocus()
                }
                if (!ready) continue
                val applied = try { store.applyWaitingScale(channel) }
                    catch (e: java.io.IOException) {
                        android.util.Log.w("RustGame", "Could not read pending world scale", e)
                        return@launch
                    }
                if (applied != null) {
                    withContext(Dispatchers.Main) {
                        prepared = preload()
                        Toast.makeText(activity, "三维渲染分辨率已调整至 $applied%", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                delay(if (channel.unavailable) 1200 else 3800)
            }
        }
    }
    private fun dp(n: Int) = (n * activity.resources.displayMetrics.density).roundToInt()
    private val side = dp(44)
    private var x = dp(12)
    private var y = dp(12)
    private var parent: View? = null
    var nativeMenu = RustControlsStore(RustGame.home(app)).nativeMenuEnabled()
        private set
    private var unregisterBack: (() -> Unit)? = null
    private var dialog: PclMsgBox? = null
    private val icon = ImageView(activity).apply {
        setImageResource(R.drawable.zpcl_fab)
        setPadding(dp(4),dp(4),dp(4),dp(4))
        contentDescription = "ZPCL 菜单"
        setOnClickListener { menu() }
        alpha = setup.menuBallOpacity / 100f
        background = gameBallBackground(activity.resources.displayMetrics.density)
    }
    private val ball = PopupWindow(icon, side, side, false).apply {
        isTouchable = true
        animationStyle = 0
        elevation = dp(2).toFloat()
    }

    init {
        val slop = ViewConfiguration.get(activity).scaledTouchSlop
        var startX = 0f
        var startY = 0f
        var left = 0
        var top = 0
        var moved = false
        icon.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = e.rawX
                    startY = e.rawY
                    left = x
                    top = y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - startX).roundToInt()
                    val dy = (e.rawY - startY).roundToInt()
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > slop) moved = true
                    if (moved) {
                        x = left + dx
                        y = top + dy
                        clamp()
                        ball.update(x,y,-1,-1)
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) view.performClick()
            }
            true
        }
    }

    private fun clamp() {
        val host = parent ?: return
        x = x.coerceIn(0,(host.width - ball.width).coerceAtLeast(0))
        y = y.coerceIn(0,(host.height - ball.height).coerceAtLeast(0))
    }

    private var hubShortcut: StarlingShortcut? = null

    fun attach(host: View) {
        hubShortcut?.close()
        hubShortcut = null
        if (nativeMenu && activity is RustGameActivity && host === activity.window.decorView) {
            hubShortcut = StarlingShortcut(activity, host) { mode, switchMenu, done ->
                if (mode != null) activity.releaseTouch()
                scope.launch {
                    val home = RustGame.home(app)
                    val store = RustControlsStore(home)
                    try {
                        if (switchMenu) {
                            store.saveInGame(mapOf(RustZpclLayout.HUB to false), RustControlChannel.connect(home))
                        } else if (mode != null) store.selectMode(mode, RustControlChannel.connect(home))
                        val actual = store.activeMode()
                        val native = if (actual == HubMode.ZPCL) store.nativeMode() else actual
                        withContext(Dispatchers.Main) {
                            if (mode != null) {
                                prepared = preload()
                                activity.switchTouch(actual == HubMode.ZPCL)
                            }
                            if (switchMenu) {
                                nativeMenu = false
                                prepared = preload()
                                hubShortcut?.close()
                                hubShortcut = null
                                scope.launch(Dispatchers.Main) {
                                    while (isActive && !nativeMenu && !activity.isFinishing && !activity.isDestroyed) {
                                        delay(250)
                                        val visible = CompletableDeferred<Boolean>()
                                        activity.sampleHubHeader { visible.complete(it != null) }
                                        if (!visible.await()) break
                                    }
                                    if (!nativeMenu) parent?.let { attach(it) }
                                }
                                Toast.makeText(activity, "已切换到 ZPCL 菜单，请点 Done 关闭原生面板", Toast.LENGTH_SHORT).show()
                            }
                            done(actual, native)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            done(null, null)
                            if (mode != null || switchMenu) Toast.makeText(activity, "切换失败：${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
        ball.dismiss()
        parent = host
        unregisterBack?.invoke()
        unregisterBack = null
        if (nativeMenu && android.os.Build.VERSION.SDK_INT >= 33) {
            val dispatcher = activity.onBackInvokedDispatcher
            val callback = android.window.OnBackInvokedCallback { backInEditor() }
            dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            unregisterBack = { dispatcher.unregisterOnBackInvokedCallback(callback) }
        }
        if (!setup.showMenuBall || nativeMenu) return
        host.post {
            if (nativeMenu || parent !== host || !host.isAttachedToWindow || activity.isFinishing || ball.isShowing) return@post
            clamp()
            ball.showAtLocation(host,Gravity.TOP or Gravity.LEFT,x,y)
        }
    }

    private fun copy() {
        activity.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("游戏日志",logs()))
        Toast.makeText(activity,"已复制当前日志",Toast.LENGTH_SHORT).show()
    }

    internal fun menu() {
        if (editor != null || panels?.isShowing == true || activity.isFinishing) return
        (activity as? RustGameActivity)?.releaseTouch()
        var opacity = setup.menuBallOpacity
        val actions = RustMenuActions(
            refreshInput = { (activity as? RustGameActivity)?.refreshTouch() },
            multiplayer = { GameLinkActivity.open(activity, activity.intent?.getStringExtra(RustPlayer.NAME), it) },
            opacity = opacity,
            previewOpacity = { value ->
                opacity = value
                icon.alpha = value / 100f
            },
            edit = ::editLayout,
            log = ::showLog,
            copy = ::copy,
            restart = ::confirmRestart,
            quit = ::confirmQuit,
            player = activity.intent?.getStringExtra(RustPlayer.NAME)?.let { name ->
                when {
                    activity.intent.getStringExtra(RustPlayer.THIRD_PARTY) != null -> "皮肤站"
                    activity.intent.getBooleanExtra(RustPlayer.ONLINE, false) -> "正版"
                    else -> "离线"
                } + " · " + name
            },
            preview = { (activity as? RustGameActivity)?.applyLive(it) },
            saved = { useZpcl, useNative, waiting ->
                (activity as? RustGameActivity)?.switchTouch(useZpcl)
                if (nativeMenu != useNative) {
                    nativeMenu = useNative
                    parent?.let { attach(it) }
                }
                if (waiting) resumePendingScale()
                Toast.makeText(activity, if (waiting) "比例已保存，进入世界后自动应用" else "设置已生效", Toast.LENGTH_SHORT).show()
            }
        )
        hubShortcut?.pause()
        panels = showRustControls(activity, actions, if (nativeMenu) null else prepared).also { box ->
            box.setOnDismissListener {
                if (panels === box) panels = null
                hubShortcut?.resume()
                if (scope.isActive) prepared = preload()
                if (setup.menuBallOpacity != opacity) {
                    setup = SystemSetup.read(app).copy(menuBallOpacity = opacity)
                    SystemSetup.write(app, setup)
                }
            }
        }
    }

    private fun editLayout() {
        if (editor != null || activity.isFinishing) return
        val layout = ControlStore.activeFile(app)
        val modified = layout.lastModified()
        val box = ComponentDialog(activity, R.style.ControlEditorOverlay)
        // Keep NativeActivity resumed and focused. Only the touch stream belongs to the editor.
        box.window?.apply {
            addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setWindowAnimations(0)
            if (android.os.Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false)
        }
        val session = EditorSession(activity, layout, true) { box.dismiss() }
        box.setContentView(session.createView())
        box.setOnDismissListener {
            editorBox = null
            editor = null
            if (!scope.isActive || activity.isFinishing || activity.isDestroyed) return@setOnDismissListener
            (activity as? RustGameActivity)?.editingControls(false)
            icon.visibility = View.VISIBLE
            prepared = preload()
            layoutEdited(layout, modified)
        }
        box.show()
        box.window?.setLayout(-1, -1)
        editorBox = box
        editor = session
        icon.visibility = View.INVISIBLE
        (activity as? RustGameActivity)?.editingControls(true)
    }

    fun backInEditor(): Boolean {
        (panels as? ComponentDialog)?.takeIf { it.isShowing }?.let {
            it.onBackPressedDispatcher.onBackPressed()
            return true
        }
        if (editor == null && (nativeMenu || !setup.showMenuBall)) {
            menu()
            return true
        }
        val session = editor ?: return false
        session.back()
        return true
    }

    fun editorResult(request: Int, result: Int, data: Intent?) {
        editor?.result(request, result, data)
    }

    private fun confirmQuit() {
        dialog = PclMsgBox.Builder(activity).setTitle("强制退出游戏？")
            .setMessage("未保存的游戏进度可能丢失。建议先在游戏中保存并退出世界。")
            .setNegativeButton("取消", null).setPositiveButton("强制退出") { _, _ -> activity.finish() }.show()
    }

    private fun layoutEdited(layout: java.io.File, modified: Long) {
        if (layout.lastModified() == modified || !layout.isFile) return
        val store = RustControlsStore(RustGame.home(app))
        if (store.usesOverlay()) {
            (activity as? RustGameActivity)?.refreshTouch()
            return
        }
        dialog = PclMsgBox.Builder(activity).setTitle("ZPCL 布局已更新")
            .setMessage("立即使用编辑后的 ZPCL 键位？原有 Rust 键位将保留。")
            .setNegativeButton("保持当前方案", null)
            .setPositiveButton("使用 ZPCL 键位") { _, _ ->
                scope.launch {
                    try {
                        check(RustZpclLayout.hasBinding(ControlStore.load(app, layout))) {
                            "当前布局没有可用按键"
                        }
                        store.saveInGame(mapOf(RustZpclLayout.USE to true),
                            RustControlChannel.connect(RustGame.home(app)))
                        withContext(Dispatchers.Main) {
                            prepared = preload()
                            (activity as? RustGameActivity)?.switchTouch(true)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(activity, "切换失败：${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }.show()
    }

    private fun confirmRestart() {
        dialog = PclMsgBox.Builder(activity).setTitle("重新启动游戏？")
            .setMessage("请先保存世界并返回标题页。若退出超过 12 秒，将强制结束旧游戏进程并重启。")
            .setNegativeButton("取消", null)
            .setPositiveButton("已存档，重启游戏") { _, _ ->
                (activity as RustGameActivity).restartToApply(savedAndConfirmed = true)
            }.show()
    }

    private fun showLog() {
        val text = TextView(activity).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(0xff404040.toInt())
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(activity).apply { addView(text) }
        val box = PclMsgBox.Builder(activity).setTitle("游戏日志").setView(scroll)
            .setPositiveButton("关闭",null).setNeutralButton("复制",null).create()
        dialog = box
        val update = object : Runnable {
            override fun run() {
                if (!box.isShowing) return
                val value = logs()
                if (text.text.toString() != value) {
                    val follow = !scroll.canScrollVertically(1)
                    text.text = value
                    if (follow) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                }
                scroll.postDelayed(this,500)
            }
        }
        box.setOnDismissListener { scroll.removeCallbacks(update) }
        box.show()
        box.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener { copy() }
        update.run()
    }

    fun close() {
        hubShortcut?.close()
        hubShortcut = null
        unregisterBack?.invoke()
        unregisterBack = null
        parent = null
        scope.cancel()
        editorBox?.dismiss()
        ball.dismiss()
        panels?.dismiss()
        dialog?.dismiss()
    }
}
