// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.app.Service
import android.content.*
import android.os.*
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

private const val LIST_TOOLS = 1
private const val RUN_TOOL = 2

/** Keep package checks, settings and writes in the launcher process, even when a game is open. */
class PluginGameService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val store by lazy { PluginStore(this) }
    private var commands = emptyList<Pair<PluginPackage, PluginCommand>>()
    private val inbox = Messenger(Handler(Looper.getMainLooper()) { msg ->
        val client = msg.replyTo ?: return@Handler true
        val what = msg.what
        val index = msg.arg1
        val data = msg.data
        scope.launch {
            val reply = Message.obtain(null, what)
            try {
                when (what) {
                    LIST_TOOLS -> {
                        val list = withContext(Dispatchers.IO) {
                            store.commands(PluginSlot.GAME)
                        }
                        commands = list
                        reply.data.putStringArray("names", list.map { (p, c) -> p.name + " · " + c.title }.toTypedArray())
                        reply.data.putStringArray("ids", list.map { (p, c) -> p.id + "/" + c.id }.toTypedArray())
                    }
                    RUN_TOOL -> {
                        val (plugin, command) = commands[index]
                        check(data.getString("id") == plugin.id + "/" + command.id)
                        if (plugin.api >= 4) {
                            reply.data.putString("page", withContext(Dispatchers.IO) {
                                store.verify(plugin)
                                plugin.webDigest()
                            })
                        } else {
                            val scene = PluginScene(PluginSlot.GAME, game = data.getString("game"))
                            val event = data.getString("action")?.let {
                                PluginEvent(it, PluginHost.decodeResult(requireNotNull(data.getByteArray("values"))))
                            }
                            val result = try {
                                PluginHost.run(this@PluginGameService, plugin, command, scene, event) { false }
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) {
                                withContext(Dispatchers.IO) { store.failed(plugin, e.message.orEmpty()) }
                                throw e
                            }
                            reply.data.putString("panel", result.panelJson)
                            reply.data.putString("message", result.message)
                        }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { reply.data.putString("error", "插件不可用，请在启动器中检查插件状态。") }
            try { client.send(reply) } catch (_: RemoteException) { }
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
internal fun GamePluginTools(edition: String) {
    val context = LocalContext.current
    val requests = remember(edition) { Channel<Message>(1) }
    var titles by remember { mutableStateOf(emptyArray<String>()) }
    var ids by remember { mutableStateOf(emptyArray<String>()) }
    var selected by remember { mutableIntStateOf(-1) }
    var items by remember { mutableStateOf(emptyList<PluginItem>()) }
    var values by remember { mutableStateOf(com.google.gson.JsonObject()) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(context, edition) {
        // A game may run without any plugins. Avoid waking the launcher in that case.
        if (!withContext(Dispatchers.IO) { java.io.File(context.applicationContext.filesDir, "zplugins").list()?.isNotEmpty() == true })
            return@LaunchedEffect
        val ready = CompletableDeferred<Messenger>()
        val replies = Channel<Bundle>(1)
        val client = Messenger(Handler(Looper.getMainLooper()) { replies.trySend(it.data); true })
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) { ready.complete(Messenger(binder)) }
            override fun onServiceDisconnected(name: ComponentName) { replies.close() }
            override fun onBindingDied(name: ComponentName) { replies.close() }
        }
        val bound = context.bindService(Intent(context, PluginGameService::class.java), connection, Context.BIND_AUTO_CREATE)
        if (!bound) return@LaunchedEffect
        try {
            val host = withTimeoutOrNull(5000) { ready.await() } ?: return@LaunchedEffect
            suspend fun call(msg: Message): Bundle {
                msg.replyTo = client
                host.send(msg)
                return withTimeoutOrNull(15000) { replies.receiveCatching().getOrNull() } ?: error("服务中断")
            }
            val list = call(Message.obtain(null, LIST_TOOLS))
            titles = list.getStringArray("names") ?: emptyArray()
            ids = list.getStringArray("ids") ?: emptyArray()
            for (msg in requests) {
                val index = msg.arg1
                val reply = call(msg)
                val digest = reply.getString("page")
                if (digest != null) {
                    try {
                        PluginWebActivity.open(context, ids[index], digest, edition)
                    } catch (e: Exception) {
                        android.util.Log.w("PluginWeb", "Cannot open plugin activity", e)
                        Toast.makeText(context, "无法打开插件界面。", Toast.LENGTH_SHORT).show()
                    }
                    busy = false
                    continue
                }
                val message = reply.getString("error") ?: reply.getString("message").orEmpty()
                if (message.isNotBlank()) Toast.makeText(context, titles[index] + "  " + message, Toast.LENGTH_SHORT).show()
                items = reply.getString("panel")?.let { PluginForms.parse(JsonParser.parseString(it)) }.orEmpty()
                values = PluginForms.values(items)
                selected = if (items.isEmpty()) -1 else index
                busy = false
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            if (busy) Toast.makeText(context, "插件连接中断，请重新打开游戏菜单。", Toast.LENGTH_SHORT).show()
        } finally {
            titles = emptyArray()
            replies.close()
            context.unbindService(connection)
        }
    }
    fun submit(index: Int, action: String?) {
        if (busy || index !in ids.indices) return
        busy = requests.trySend(Message.obtain(null, RUN_TOOL, index, 0).apply {
            data.putString("game", edition)
            data.putString("id", ids[index])
            if (action != null) {
                data.putString("action", action)
                data.putByteArray("values", values.toString().toByteArray())
            }
        }).isSuccess
    }
    if (titles.isNotEmpty()) MenuGroup(if (selected in titles.indices) titles[selected] else "插件工具") {
        if (selected in titles.indices) {
            PluginFields(items, values, { values = it }, !busy) { submit(selected, it) }
            if (!busy) MenuAction("返回工具列表", PclIcons.close) { selected = -1; items = emptyList() }
        } else if (!busy) {
            titles.forEachIndexed { i, title -> MenuAction(title, PclIcons.setupPlugin) { submit(i, null) } }
        }
        if (busy) PclText("正在运行插件…")
    }
}
