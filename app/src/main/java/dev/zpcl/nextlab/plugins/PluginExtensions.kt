// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.app.Service
import android.content.*
import android.app.Activity
import android.os.*
import com.google.gson.*
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal data class ExtensionSpec(
    val events: Set<String> = emptySet(),
    val provides: Boolean = false,
    val imports: Map<String, String> = emptyMap(),
    val files: Set<String> = emptySet(),
    val endpoint: String? = null
) {
    val access get() = buildList {
        if (events.isNotEmpty()) add("自动响应 " + events.joinToString("、") { labels.getValue(it) })
        if (provides) add("向其他插件公开数据")
        if (imports.isNotEmpty()) add("读取插件服务 " + imports.keys.joinToString())
        if (files.isNotEmpty()) add("列出以下目录的文件名和大小 " + files.joinToString())
        if (endpoint != null) add("网络地址 " + endpoint)
    }

    companion object {
        val labels = mapOf("launcher.started" to "启动器启动", "game.started" to "游戏启动",
            "game.exited" to "游戏退出", "game.crashed" to "崩溃报告", "download.finished" to "下载完成",
            "version.changed" to "版本切换", "timer.minute" to "每分钟（进程存活期间）")
        fun parse(json: JsonObject): ExtensionSpec {
            fun strings(key: String, allowed: Set<String>): Set<String> {
                if (!json.has(key)) return emptySet()
                val items = json.getAsJsonArray(key).map {
                    require(it.isJsonPrimitive && it.asJsonPrimitive.isString)
                    it.asString
                }
                require(items.distinct() == items && allowed.containsAll(items)) { "未知或重复的插件声明 $key" }
                return items.toSet()
            }
            val imports = json.getAsJsonObject("imports")?.entrySet().orEmpty().associate { (id, pin) ->
                require(id != json["id"].asString && id.matches(Regex("[a-z][a-z0-9_-]*([.][a-z][a-z0-9_-]*)+")))
                require(pin.isJsonPrimitive && pin.asJsonPrimitive.isString && pin.asString.matches(Regex("[a-f0-9]{64}")))
                id to pin.asString
            }
            require(imports.size <= 4)
            val endpoint = json["endpoint"]?.let { PluginNetwork.validate(it.asString) }
            val provides = json["provides"]?.let { require(it.asJsonPrimitive.isBoolean); it.asBoolean } ?: false
            return ExtensionSpec(strings("events", labels.keys), provides, imports,
                strings("files", setOf("resourcepacks", "shaderpacks", "screenshots", "schematics")), endpoint)
        }
    }
}

internal data class ExtensionResult(val shared: String, val exported: String?, val trace: String)

internal object PluginExtensions {
    fun input(input: JsonObject, store: PluginStore, p: PluginPackage, scene: PluginScene?) {
        val spec = p.extension
        input.add("shared", JsonParser.parseString(store.shared(p)))
        input.addProperty("provides", spec.provides)
        val services = JsonObject()
        if (spec.imports.isNotEmpty()) {
            for (provider in store.list()) {
                if (provider.signer == null || spec.imports[provider.id] != provider.signer ||
                    !provider.extension.provides || !store.active(provider)) continue
                store.exported(provider)?.let { services.add(provider.id, JsonParser.parseString(it)) }
            }
        }
        input.add("services", services)
        val files = JsonObject()
        if (scene?.home != null) for (folder in spec.files) {
            val dir = File(scene.home, folder)
            val list = JsonArray()
            if (Files.isDirectory(dir.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                dir.listFiles().orEmpty().asSequence().filter {
                    !it.name.startsWith('.') && Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS)
                }.sortedBy { it.name }.take(100).forEach { file ->
                    list.add(JsonObject().apply {
                        addProperty("name", file.name)
                        addProperty("size", file.length())
                    })
                }
            }
            files.add(folder, list)
        }
        input.add("files", files)
    }

    fun result(p: PluginPackage, out: JsonObject, source: String): ExtensionResult? {
        if (p.api != 3 && p.api < 5) return null
        val shared = out.getAsJsonObject("shared").toString()
        require(shared.toByteArray().size <= 8192) { "插件共享状态超过 8 KiB。" }
        val exported = out["exported"]?.let {
            require(p.extension.provides && it.isJsonObject && it.toString().toByteArray().size <= 4096) {
                "服务需声明 provides 并返回不超过 4 KiB 的对象。"
            }
            it.toString()
        }
        val trace = out["trace"]?.asString.orEmpty().take(240).filterNot { it.isISOControl() }
        return ExtensionResult(shared, exported, "$source · " + redactGameDiagnostics(trace))
    }
}

internal object PluginEvents {
    private val queue = Channel<Pair<String,String?>>(64)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var started = false

    @Synchronized fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch {
            for ((kind, game) in queue) {
                try { PluginHost.dispatch(app, kind, game) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { continue }
            }
        }
        emit("launcher.started")
        scope.launch {
            while (isActive) {
                delay(60_000)
                emit("timer.minute")
            }
        }
    }

    private val activeGames = java.util.concurrent.ConcurrentHashMap<String,Long>()
    fun sessions() = activeGames.mapValues { SystemClock.elapsedRealtime() - it.value }
    val live = kotlinx.coroutines.flow.MutableSharedFlow<Pair<String,String?>>(extraBufferCapacity = 32)
    fun emit(kind: String, game: String? = null) {
        if (game != null && kind == "game.started") activeGames[game] = SystemClock.elapsedRealtime()
        if (game != null && kind == "game.exited") activeGames.remove(game)
        live.tryEmit(kind to game)
        if (started) queue.trySend(kind to game)
    }
}

// Each edition binds with a different Intent action. Android also unbinds on process death.
class PluginSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val host = Messenger(Handler(Looper.getMainLooper()) { request ->
        val client = request.replyTo ?: return@Handler true
        scope.launch {
            val plugin = runCatching { PluginStore(this@PluginSessionService).startupPlugin() }.getOrNull()
            if (plugin != null) runCatching {
                client.send(Message.obtain().apply {
                    data.putString("url", plugin.startLink)
                    data.putString("name", plugin.name)
                })
            }
        }
        true
    })
    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder {
        PluginEvents.start(this)
        PluginEvents.emit("game.started", intent.action)
        return host.binder
    }
    override fun onUnbind(intent: Intent): Boolean {
        PluginEvents.emit("game.exited", intent.action)
        return false
    }
}

internal class PluginSession(private val activity: Activity, private var fresh: Boolean) : ServiceConnection {
    private val handler = Handler(Looper.getMainLooper())
    private val deadline = SystemClock.uptimeMillis() + 10000
    private var closed = false
    private var prompt: PclMsgBox? = null
    private val client = Messenger(Handler(Looper.getMainLooper()) { reply ->
        reply.data.getString("url")?.let { openWhenReady(it,reply.data.getString("name").orEmpty()) }
        true
    })
    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        if (!fresh || closed) return
        fresh = false
        runCatching { Messenger(service).send(Message.obtain().apply { replyTo = client }) }
    }
    private fun openWhenReady(url: String, name: String) {
        if (closed || activity.isFinishing || activity.isDestroyed || SystemClock.uptimeMillis() >= deadline) return
        if (!activity.hasWindowFocus()) {
            handler.postDelayed({ openWhenReady(url, name) }, 100)
            return
        }
        prompt = OpenConfirmation.link(activity, "游戏启动插件 · $name", url)
    }
    override fun onServiceDisconnected(name: ComponentName) = Unit
    fun close() {
        closed = true
        prompt?.dismiss()
        handler.removeCallbacksAndMessages(null)
        runCatching { activity.applicationContext.unbindService(this) }
    }
    companion object {
        fun attach(context: Activity, game: String, fresh: Boolean): PluginSession? {
            val app = context.applicationContext
            if (!File(app.filesDir, "zplugins").isDirectory) return null
            val session = PluginSession(context, fresh)
            return try {
                session.takeIf {
                    app.bindService(Intent(app, PluginSessionService::class.java).setAction(game), it, Context.BIND_AUTO_CREATE)
                }
            } catch (_: RuntimeException) { null }
        }
    }
}
