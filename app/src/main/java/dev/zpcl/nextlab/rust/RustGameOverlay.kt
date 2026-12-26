// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import dev.zpcl.nextlab.controls.ControlEditorActivity
import dev.zpcl.nextlab.controls.ControlEditorOverlayActivity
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
    private var editorTarget: Pair<java.io.File, Long>? = null
    private fun dp(n: Int) = (n * activity.resources.displayMetrics.density).roundToInt()
    private val side = dp(44)
    private var x = dp(12)
    private var y = dp(12)
    private var parent: View? = null
    private var dialog: PclMsgBox? = null
    private val icon = ImageView(activity).apply {
        setImageResource(R.drawable.zpcl_fab)
        setPadding(dp(4),dp(4),dp(4),dp(4))
        contentDescription = "ZPCL 菜单"
        alpha = setup.menuBallOpacity / 100f
        background = gameBallBackground(activity.resources.displayMetrics.density)
        setOnClickListener { menu() }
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
        x = x.coerceIn(0,(host.width - side).coerceAtLeast(0))
        y = y.coerceIn(0,(host.height - side).coerceAtLeast(0))
    }

    fun attach(host: View) {
        ball.dismiss()
        parent = host
        if (!setup.showMenuBall) return
        host.post {
            if (parent !== host || !host.isAttachedToWindow || activity.isFinishing) return@post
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
        if (panels?.isShowing == true || activity.isFinishing) return
        (activity as? RustGameActivity)?.releaseTouch()
        val pending = RustControlsStore(RustGame.home(app)).hasPending()
        var opacity = setup.menuBallOpacity
        val actions = RustMenuActions(
            pending = pending,
            opacity = opacity,
            previewOpacity = { value ->
                opacity = value
                icon.alpha = value / 100f
            },
            edit = ::editLayout,
            log = ::showLog,
            copy = ::copy,
            restart = { confirmRestart(pending) },
            quit = ::confirmQuit,
            player = activity.intent?.getStringExtra(RustPlayer.NAME)?.let { name ->
                when {
                    activity.intent.getStringExtra(RustPlayer.THIRD_PARTY) != null -> "皮肤站"
                    activity.intent.getBooleanExtra(RustPlayer.ONLINE, false) -> "正版"
                    else -> "离线"
                } + " · " + name
            },
            saved = { confirmRestart(true) }
        )
        panels = showRustControls(activity, actions).also { box ->
            box.setOnDismissListener {
                if (panels === box) panels = null
                if (setup.menuBallOpacity != opacity) {
                    setup = SystemSetup.read(app).copy(menuBallOpacity = opacity)
                    SystemSetup.write(app, setup)
                }
            }
        }
    }

    private fun editLayout() {
        val layout = ControlStore.activeFile(app)
        editorTarget = layout to layout.lastModified()
        activity.startActivity(Intent(activity, ControlEditorOverlayActivity::class.java)
            .putExtra(ControlEditorActivity.EXTRA_FILE_PATH, layout.absolutePath))
    }

    private fun confirmQuit() {
        dialog = PclMsgBox.Builder(activity).setTitle("强制退出游戏？")
            .setMessage("未保存的游戏进度可能丢失。建议先在游戏中保存并退出世界。")
            .setNegativeButton("取消", null).setPositiveButton("强制退出") { _, _ -> activity.finish() }.show()
    }

    fun onResume() {
        val (layout, modified) = editorTarget ?: return
        editorTarget = null
        if (layout.lastModified() == modified || !layout.isFile) return
        val store = RustControlsStore(RustGame.home(app))
        if (store.usesOverlay()) {
            (activity as? RustGameActivity)?.refreshTouch()
            return
        }
        dialog = PclMsgBox.Builder(activity).setTitle("ZPCL 布局已更新")
            .setMessage("下次启动时使用编辑后的 ZPCL 键位？原有 Rust 键位将保留。")
            .setNegativeButton("保持当前方案", null)
            .setPositiveButton("使用 ZPCL 键位") { _, _ ->
                runCatching { store.save(mapOf(RustZpclLayout.USE to true)) }
                    .onSuccess { confirmRestart(true) }
                    .onFailure { Toast.makeText(activity, "设置保存失败：${it.message}", Toast.LENGTH_LONG).show() }
            }.show()
    }

    private fun confirmRestart(saved: Boolean) {
        dialog = PclMsgBox.Builder(activity).setTitle(if (saved) "设置已保存" else "重新启动游戏？")
            .setMessage("Rust 在启动时读取操控设置。重启会结束当前游戏进程，未保存的进度可能丢失。请先保存世界并返回标题页。")
            .setNegativeButton(if (saved) "稍后应用" else "取消", null)
            .setPositiveButton("已存档，重启游戏") { _, _ ->
                (activity as RustGameActivity).restartToApply()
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
        parent = null
        ball.dismiss()
        panels?.dismiss()
        dialog?.dismiss()
    }
}
