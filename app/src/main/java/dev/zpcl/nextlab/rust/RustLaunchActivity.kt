// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import dev.zpcl.nextlab.pcltheme.PclTheme
import kotlinx.coroutines.*

/** NativeActivity 在 super.onCreate 时就会开始读取运行时，必须在此之前完成解压。 */
class RustLaunchActivity : ComponentActivity() {
    companion object {
        internal const val PREVIOUS_PROCESS = "dev.zpcl.nextlab.rust.previous"
    }

    private suspend fun awaitExit(previous: android.os.IBinder) {
        if (!previous.isBinderAlive) return
        val ended = CompletableDeferred<Unit>()
        val recipient = android.os.IBinder.DeathRecipient { ended.complete(Unit) }
        try {
            previous.linkToDeath(recipient, 0)
        } catch (_: android.os.RemoteException) {
            return
        }
        try {
            check(withTimeoutOrNull(15000L) { ended.await() } != null) {
                "游戏仍在退出，设置已保留，请稍后从首页重新启动。"
            }
        } finally {
            if (previous.isBinderAlive) runCatching { previous.unlinkToDeath(recipient, 0) }
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val splash = GameSplashState().apply {
            status = "正在准备 Minecraft 26.3"
            detail = "正在检查游戏资源"
            logs = detail
        }
        lifecycleScope.launch {
            var preparingSession = false
            var handedOff = false
            try {
                intent.extras?.getBinder(PREVIOUS_PROCESS)?.let { previous ->
                    splash.status = "正在重新启动游戏"
                    splash.detail = "等待上一局退出并应用设置"
                    setContent { PclTheme { GameSplash(splash, ::finish, rust = true) } }
                    awaitExit(previous)
                    splash.detail = "正在应用操控设置"
                }
                val home = RustGame.home(applicationContext)
                splash.detail = "正在校验游戏资源"
                setContent { PclTheme { GameSplash(splash, ::finish, rust = true) } }
                withContext(Dispatchers.IO) {
                    check(!RustIntegrity.needsRepair(home)) { "游戏资源不完整，请到「版本设置 → 概览」补全文件。" }
                    check(RustGame.verifyControls(applicationContext, repair = false)) {
                        "触控贴图不完整，请到「版本设置 → 概览」补全文件。"
                    }
                    if (!RustGame.readyMarker(home).isFile) RustGame.readyMarker(home).writeText("26.3")
                }
                splash.detail = "正在同步启动器账号和键位"
                preparingSession = true
                var thirdId: String? = null
                val player = runInterruptible(Dispatchers.IO) {
                    RustControlsStore(home).applyBeforeLaunch { settings ->
                        RustZpclLayout.useOverlay(settings)
                    }
                    RustPlayer.prepare(applicationContext, home) { thirdId = it }
                }
                if (isFinishing) return@launch
                startActivity(Intent(this@RustLaunchActivity, RustGameActivity::class.java)
                    .putExtra(RustPlayer.NAME, player)
                    .putExtra(RustPlayer.THIRD_PARTY, thirdId)
                    .putExtra(RustPlayer.ONLINE, RustPlayer.session(this@RustLaunchActivity).isFile))
                handedOff = true
                VersionSettings.countLaunch(this@RustLaunchActivity, RustGame.VERSION)
                finish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                splash.status = "启动准备失败"
                splash.detail = e.message ?: "请检查可用存储空间。"
                splash.logs += "\n" + splash.detail
                splash.failed = true
                setContent { PclTheme { GameSplash(splash, ::finish, rust = true) } }
            } finally {
                if (preparingSession && !handedOff) RustPlayer.session(this@RustLaunchActivity).delete()
            }
        }
    }
}
