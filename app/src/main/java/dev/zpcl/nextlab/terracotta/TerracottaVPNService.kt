/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 陶瓦联机的 VpnService。移植自 ZPCL Launcher 的 TerracottaVPNService.java（其上游修改自 FCL）。
 * 通知文字直接跟随 [Terracotta.state]。
 */
package dev.zpcl.nextlab.terracotta

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import dev.zpcl.nextlab.MainActivity
import dev.zpcl.nextlab.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import net.burningtnt.terracotta.TerracottaAndroidAPI

@SuppressLint("VpnServicePolicy")
class TerracottaVPNService : VpnService() {
    companion object {
        private const val TAG = "TerracottaVPNService"
        private const val CHANNEL_ID = "terracotta_vpn"
        private const val NOTIFICATION_ID = 0x7E44
        const val ACTION_START = "dev.zpcl.nextlab.terracotta.START"
        const val ACTION_STOP = "dev.zpcl.nextlab.terracotta.STOP"

        @Volatile var running = false
            private set
    }

    private var vpnInterface: ParcelFileDescriptor? = null
    private var scope: CoroutineScope? = null
    @Volatile private var stopping = false
    /** 用户主动退出（[ACTION_STOP]）：原生层已经回到空闲，销毁时不要再 setWaiting，免得踩掉紧接着的新连接。 */
    @Volatile private var stoppedByUser = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        running = true
        if (intent?.action == ACTION_STOP) {
            stopping = true
            stoppedByUser = true
            teardown()
            return START_NOT_STICKY
        }
        // 经 startForegroundService 启动后必须马上进前台，否则系统会抛异常杀进程
        try {
            enterForeground()
        } catch (t: Throwable) {
            Log.w(TAG, "Cannot start VPN foreground service", t)
            runCatching { TerracottaAndroidAPI.getPendingVpnServiceRequest().reject() }
            teardown()
            return START_NOT_STICKY
        }
        if (intent == null) {
            // 系统重建服务时不会重新下发请求，没有可建立的隧道
            teardown()
            return START_NOT_STICKY
        }
        stopping = false
        val request = try {
            TerracottaAndroidAPI.getPendingVpnServiceRequest()
        } catch (_: IllegalStateException) {
            // 已无挂起请求：若隧道已建好就保持，否则退出
            if (vpnInterface == null) teardown()
            return if (vpnInterface == null) START_NOT_STICKY else START_STICKY
        }
        val builder = Builder().setSession("Terracotta Connection")
        runCatching { builder.addDisallowedApplication(packageName) }
        try {
            vpnInterface?.let { runCatching { it.close() } }
            vpnInterface = request.startVpnService(builder)
        } catch (t: Throwable) {
            // establish() 失败（授权被撤销、别的 VPN 抢占）不能变成未捕获异常
            Log.e(TAG, "Cannot establish the VPN tunnel", t)
            resetState()
            teardown()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onRevoke() {
        Log.w(TAG, "onRevoke(): preempted by another VPN or revoked by user")
        stopping = true
        resetState()
        teardown()
    }

    override fun onDestroy() {
        stopping = true
        if (!stoppedByUser) resetState()
        closeTunnel()
        scope?.cancel(); scope = null
        running = false
        super.onDestroy()
    }

    private fun resetState() {
        runCatching { Terracotta.setWaiting(false) }.onFailure { Log.w(TAG, "Cannot reset Terracotta state", it) }
    }

    private fun enterForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "陶瓦联机", NotificationManager.IMPORTANCE_LOW).apply {
                description = "陶瓦联机运行中时显示"
                setShowBadge(false)
            })
        }
        val notification = buildNotification(describe())
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        if (scope == null) {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { s ->
                s.launch {
                    Terracotta.state.collect {
                        if (!stopping) runCatching { nm.notify(NOTIFICATION_ID, buildNotification(describe())) }
                    }
                }
            }
        }
    }

    private fun describe(): String {
        val mode = Terracotta.mode ?: return "正在准备联机…"
        val who = if (mode == Terracotta.Mode.Host) "房主" else "房客"
        val state = Terracotta.state.value?.takeIf { it !is TerracottaState.Waiting }?.label ?: "空闲"
        return "身份：$who · $state"
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("陶瓦联机")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun closeTunnel() {
        vpnInterface?.let { runCatching { it.close() } }
        vpnInterface = null
    }

    private fun teardown() {
        closeTunnel()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
        running = false
    }
}
