// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import dev.zpcl.nextlab.terracotta.Terracotta
import dev.zpcl.nextlab.terracotta.TerracottaState
import kotlinx.coroutines.*

private const val WATCH = 1
private const val UNWATCH = 2
private const val LEAVE = 3
private const val STATE = 4
private const val ERROR = 5

/** The two game processes observe the launcher's existing room. Unbinding never leaves it. */
class GameLinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val watches = mutableMapOf<Messenger, Job>()
    private val inbox = Messenger(Handler(Looper.getMainLooper()) { msg ->
        val client = msg.replyTo ?: return@Handler true
        when (msg.what) {
            WATCH -> {
                watches.remove(client)?.cancel()
                watches[client] = scope.launch {
                    try {
                        Terracotta.state.collect { room ->
                            client.send(Message.obtain(null, STATE).apply {
                                if (room != null) data.putString("room", TerracottaState.gson.toJson(room))
                            })
                        }
                    } catch (_: RemoteException) { watches.remove(client) }
                }
            }
            UNWATCH -> watches.remove(client)?.cancel()
            LEAVE -> if (client in watches && Terracotta.state.value?.index == msg.arg1) {
                scope.launch {
                    try { withContext(Dispatchers.IO) { Terracotta.setWaiting(true) } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { runCatching { client.send(Message.obtain(null, ERROR)) } }
                }
            }
        }
        true
    })

    override fun onBind(intent: Intent): IBinder = inbox.binder
    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

@Composable
internal fun GameLinkSidebar(select: (RoomAction) -> Unit) {
    val context = LocalContext.current
    var room by remember { mutableStateOf<TerracottaState?>(null) }
    fun notify(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    val client = remember {
        Messenger(Handler(Looper.getMainLooper()) { msg ->
            when (msg.what) {
                STATE -> room = msg.data.getString("room")?.let(TerracottaState::parse)
                ERROR -> notify("退出房间失败，请重试。")
            }
            true
        })
    }
    var service by remember { mutableStateOf<Messenger?>(null) }
    fun send(command: Int, index: Int = 0) {
        try {
            service?.send(Message.obtain(null, command, index, 0).apply { replyTo = client })
        } catch (_: RemoteException) {
            if (command != UNWATCH) notify("联机服务连接中断，请重新打开联机栏目。")
        }
    }
    DisposableEffect(context) {
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                service = Messenger(binder)
                send(WATCH)
            }
            override fun onServiceDisconnected(name: ComponentName) {
                service = null
                room = null
            }
        }
        val bound = context.bindService(Intent(context, GameLinkService::class.java), connection, Context.BIND_AUTO_CREATE)
        onDispose {
            send(UNWATCH)
            if (bound) context.unbindService(connection)
        }
    }
    val current = room
    if (current == null || current is TerracottaState.Waiting) {
        GameRoomChoices(select)
    } else {
        MenuGroup(current.label) {
            TerracottaRoomDetails(current, inGame = true, copy = { label, text ->
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
                notify(label + "已复制")
            }, leave = { send(LEAVE, current.index) })
        }
    }
}
