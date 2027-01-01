/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 陶瓦联机（Terracotta）进程级单例。
 * 流程移植自 ZPCL Launcher 的 terracotta/Terracotta.kt（其上游参考 FCL 的 Terracotta.java）；
 * 把 EventViewModel 事件通道换成 [vpnRequests]，日志改用 android.util.Log。
 * 原生库 libterracotta.so 与 net.burningtnt.terracotta.TerracottaAndroidAPI 为 AGPL-3.0。
 */
package dev.zpcl.nextlab.terracotta

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.burningtnt.terracotta.TerracottaAndroidAPI
import java.io.File
import java.io.StringWriter

private const val TAG = "Terracotta"

/**
 * 原生层给一个 VPN 请求只等 30 秒，超时会在原生线程里抛异常直接终结进程。
 * 12 秒还没人认领就自己把服务拉起来（已授权时）。
 */
private const val VPN_REQUEST_FALLBACK_DELAY = 12_000L

object Terracotta {
    enum class Mode { Host, Guest }

    @Volatile var initialized = false
        private set

    @Volatile var mode: Mode? = null
        private set

    private var appContext: Context? = null
    private var metadata: TerracottaAndroidAPI.Metadata? = null
    private var vpnFallbackJob: Job? = null

    private val _state = MutableStateFlow<TerracottaState?>(null)
    val state: StateFlow<TerracottaState?> = _state.asStateFlow()

    /**
     * 原生层要建隧道时发一次。联机页收集它去走 VPN 授权 / 拉起服务。
     * 带缓冲：原生回调里只能 `tryEmit`，绝不能挂起或抛异常。
     */
    private val _vpnRequests = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1)
    val vpnRequests: SharedFlow<Unit> = _vpnRequests.asSharedFlow()

    /** 状态轮询放在进程级作用域：界面销毁不影响联机。 */
    private val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun rootDir(context: Context) = File(context.filesDir, "net.burningtnt.terracotta")
    fun logFile(context: Context) = File(context.getExternalFilesDir(null) ?: context.filesDir, "terracotta.log")

    /** 加载原生库并启动状态轮询。重复调用无副作用。会做文件 IO，请在后台线程调。 */
    @Synchronized
    fun initialize(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        appContext = app
        val root = rootDir(app).apply { mkdirs() }
        val log = logFile(app).apply { parentFile?.mkdirs() }

        metadata = TerracottaAndroidAPI.initialize(root.absolutePath, log.absolutePath) {
            // ⚠️ 原生线程。任何异常冒回去都会让进程崩溃，必须全部吞掉。
            handleVpnServiceRequest()
        }

        runtimeScope.launch {
            var lastFailureAt = 0L
            while (true) {
                try {
                    val next = TerracottaState.parse(TerracottaAndroidAPI.getState())
                    val current = _state.value
                    if (current == null || next.index > current.index) _state.value = next
                    delay(50)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    val now = System.currentTimeMillis()
                    if (now - lastFailureAt > 30_000L) {
                        lastFailureAt = now
                        Log.w(TAG, "Cannot poll the Terracotta state", t)
                    }
                    delay(500)
                }
            }
        }
        initialized = true
    }

    /** 回到空闲。[manual] 为 true 时顺带停掉 VPN 服务（用户主动退出大厅）。 */
    fun setWaiting(manual: Boolean) {
        if (!initialized) return
        vpnFallbackJob?.cancel()
        vpnFallbackJob = null
        mode = null
        _vpnRequests.resetReplayCache()
        if (manual && TerracottaVPNService.running) appContext?.let { ctx ->
            runCatching { ctx.startService(Intent(ctx, TerracottaVPNService::class.java).setAction(TerracottaVPNService.ACTION_STOP)) }
        }
        TerracottaAndroidAPI.setWaiting()
    }

    fun setScanning(room: String?, player: String?, extraNodes: List<String>?) {
        check(initialized) { "陶瓦尚未初始化" }
        check(_state.value is TerracottaState.Waiting) { "请先退出当前大厅" }
        mode = Mode.Host
        TerracottaAndroidAPI.setScanning(room, player, extraNodes)
    }

    fun setGuesting(room: String, player: String?, extraNodes: List<String>?): Boolean {
        check(initialized) { "陶瓦尚未初始化" }
        check(_state.value is TerracottaState.Waiting) { "请先退出当前大厅" }
        mode = Mode.Guest
        return TerracottaAndroidAPI.setGuesting(room, player, extraNodes)
    }

    fun version(): String = metadata?.let { "Terracotta ${it.terracottaVersion} / EasyTier ${it.easyTierVersion}" } ?: "未加载"

    fun collectLogs(): String? {
        if (!initialized) return null
        return try {
            TerracottaAndroidAPI.collectLogs().use { reader ->
                val writer = StringWriter()
                reader.copyTo(writer)
                writer.toString()
            }
        } catch (t: Throwable) {
            "Failed to collect logs: ${t.message}"
        }
    }

    /** 授权被拒绝 / 拉不起服务时调用：拒掉原生层挂着的请求并回到空闲。 */
    fun rejectPendingVpn() {
        runCatching { TerracottaAndroidAPI.getPendingVpnServiceRequest().reject() }
        runCatching { setWaiting(true) }
    }

    fun startVpnService(context: Context) {
        _vpnRequests.resetReplayCache()
        context.startForegroundService(
            Intent(context, TerracottaVPNService::class.java).setAction(TerracottaVPNService.ACTION_START),
        )
    }

    /** 原生线程：一不许抛，二保证这条请求最终有人认领。 */
    private fun handleVpnServiceRequest() {
        try {
            Log.i(TAG, "VPN service request received")
            _vpnRequests.tryEmit(Unit)
            scheduleVpnFallback()
        } catch (t: Throwable) {
            Log.w(TAG, "Cannot dispatch the VPN request", t)
        }
    }

    private fun scheduleVpnFallback() {
        vpnFallbackJob?.cancel()
        vpnFallbackJob = runtimeScope.launch {
            // 游戏侧已在建房或加入前完成授权，通常没有前台联机页接收请求。
            val authorizedInGame = _vpnRequests.subscriptionCount.value == 0 &&
                appContext?.let { runCatching { VpnService.prepare(it) == null }.getOrDefault(false) } == true
            if (!authorizedInGame) delay(VPN_REQUEST_FALLBACK_DELAY)
            val pending = try { TerracottaAndroidAPI.getPendingVpnServiceRequest() } catch (_: IllegalStateException) { null }
                ?: return@launch
            val ctx = appContext ?: return@launch
            val consent = runCatching { VpnService.prepare(ctx) }.getOrElse { return@launch }
            if (consent != null) {
                // 还没授权：后台弹不了系统授权框，拒掉免得原生层 30 秒超时崩进程
                Log.w(TAG, "VPN consent missing; rejecting the pending request")
                runCatching { pending.reject() }
                return@launch
            }
            Log.w(TAG, "VPN request still pending; starting the service from the fallback")
            runCatching { startVpnService(ctx) }.onFailure {
                Log.w(TAG, "The VPN fallback service start was rejected", it)
                runCatching { pending.reject() }
            }
        }
    }
}
