// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.app.Service
import android.content.*
import android.os.*
import androidx.annotation.Keep
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val RUN = 1
private const val ASK = 2
private const val REPLY = 3
private const val FINISH = 4
private const val FAILURE = 5

@Keep
internal class PluginNative(private val request: (Int) -> Boolean) {
    fun confirm(index: Int) = request(index)
    external fun execute(script: ByteArray, command: String, input: ByteArray, bootstrap: ByteArray): ByteArray
}

/** A fresh runtime per click. Only unprivileged JSON and an index cross the process boundary. */
class PluginSandboxService : Service() {
    private val answers = ArrayBlockingQueue<Boolean>(1)
    private var running = false
    @Volatile private var waiting = false
    private val handler = Handler(Looper.getMainLooper())
    private val watchdog = Runnable { android.os.Process.killProcess(android.os.Process.myPid()) }
    private val inbox = Messenger(Handler(Looper.getMainLooper()) { msg ->
        when (msg.what) {
            REPLY -> if (waiting) answers.offer(msg.arg1 == 1)
            RUN -> if (!running) {
                running = true
                val host = msg.replyTo
                val data = msg.data
                handler.postDelayed(watchdog, 5000)
                thread(name = "ZPCL plugin") {
                    val reply = try {
                        System.loadLibrary("zplugin")
                        val runtime = PluginNative { index ->
                            waiting = true
                            handler.removeCallbacks(watchdog)
                            try {
                                host.send(Message.obtain(null, ASK, index, 0))
                                answers.poll(90, TimeUnit.SECONDS) == true
                            } finally {
                                waiting = false
                                handler.postDelayed(watchdog, 5000)
                            }
                        }
                        val bytes = runtime.execute(requireNotNull(data.getByteArray("script")),
                            requireNotNull(data.getString("command")), requireNotNull(data.getByteArray("input")),
                            assets.open("plugins/bootstrap.js").use { it.readBytes() })
                        Message.obtain(null, FINISH).apply { this.data.putByteArray("output", bytes) }
                    } catch (t: Throwable) {
                        val reason = when (t.message) {
                            "Script timed out" -> "脚本运行超时"
                            "Syntax error in main.js" -> "main.js 存在语法错误"
                            "Missing command export" -> "main.js 未导出指定命令"
                            else -> "脚本执行失败或超出资源限制"
                        }
                        Message.obtain(null, FAILURE).apply { this.data.putString("error", reason) }
                    }
                    handler.removeCallbacks(watchdog)
                    handler.post {
                        running = false
                        answers.clear()
                        runCatching { host.send(reply) }
                    }
                }
            }
        }
        true
    })
    override fun onBind(intent: Intent): IBinder = inbox.binder
    override fun onUnbind(intent: Intent): Boolean {
        if (running) answers.offer(false)
        return false
    }
}

internal data class PluginOutcome(val world: String?, val message: String, val panel: List<PluginItem>?, val panelJson: String?)
internal data class PluginEvent(val action: String, val values: JsonObject)
internal data class PluginScene(val slot: PluginSlot, val profile: UiProfile? = null, val home: File? = null, val crash: String? = null,
                               val game: String? = null) {
    init {
        when (slot) {
            PluginSlot.NAV, PluginSlot.SETUP, PluginSlot.WIDGET, PluginSlot.TOOLS -> require(profile == null && home == null && game == null && crash == null)
            PluginSlot.CRASH -> require(profile == null && home == null && game == null)
            PluginSlot.GAME -> require(profile == null && home == null && crash == null && (game == "java" || game == "rust"))
            else -> require(profile != null && home != null && crash == null && game == null)
        }
    }
}

internal object PluginHost {
    internal data class Save(val folder: String, val modified: Long)
    internal fun worlds(home: File, rust: Boolean): List<Save> =
        File(home, "saves").listFiles().orEmpty().asSequence()
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull { folder ->
                try {
                    WorldQuickPlay.checkSave(home, folder.name, rust)
                    Save(folder.name, File(folder, "level.dat").lastModified())
                } catch (_: Exception) { null }
            }.sortedByDescending { it.modified }.take(500).toList()

    private val gate = Mutex()

    suspend fun callService(context: Context, caller: PluginPackage, id: String, args: JsonObject) =
        withContext(Dispatchers.IO) {
            val store = PluginStore(context)
            gate.withLock {
                store.verify(caller)
                val provider = if (id == caller.id) caller else store.list().first {
                    it.id == id && it.signer != null && it.signer == caller.extension.imports[id] &&
                        it.extension.provides && store.active(it)
                }
                require(provider.api >= 5)
                store.verify(provider)
                val input = JsonObject().apply {
                    addProperty("api",3)
                    addProperty("position","service")
                    addProperty("command","service")
                    add("event",JsonObject().apply {
                        addProperty("action",caller.id)
                        add("values",args)
                    })
                    add("settings",store.options(provider))
                    add("storage",JsonObject())
                    PluginExtensions.input(this,store,provider,null)
                }
                val result = decodeResult(invoke(context.applicationContext,provider.resources.getValue("background.js"),
                    "activate",input.toString().toByteArray()) { false })
                require(!result.has("panel"))
                store.verify(caller)
                val data = result.getAsJsonObject("storage")
                require(data.toString().toByteArray().size <= 16384)
                store.commit(provider,"@service","{}",PluginExtensions.result(provider,result,"service"))
                data
            }
        }


    suspend fun dispatch(context: Context, kind: String, edition: String? = null) = withContext(Dispatchers.IO) {
        val store = PluginStore(context)
        if (!store.enabled) return@withContext
        val now = System.currentTimeMillis()
        for (plugin in store.subscribed(kind)) {
            try {
                gate.withLock {
                    store.verify(plugin)
                    val input = JsonObject().apply {
                        addProperty("api", 3)
                        addProperty("position", "lifecycle")
                        addProperty("trigger", kind)
                        addProperty("at", now)
                        edition?.let { addProperty("game", it) }
                        add("storage", JsonObject())
                        add("settings", store.options(plugin))
                        PluginExtensions.input(this, store, plugin, null)
                    }
                    val raw = invoke(context, plugin.resources["background.js"] ?: plugin.script, "activate", input.toString().toByteArray()) {
                        error("自动事件不能启动游戏。")
                    }
                    val output = decodeResult(raw)
                    require(!output.has("panel")) { "自动事件不允许打开界面。" }
                    store.commit(plugin, "@events", "{}", PluginExtensions.result(plugin, output, kind))
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { store.failed(plugin, "事件 $kind 运行失败 · " + (if (e is IllegalStateException || e is IllegalArgumentException) e.message.orEmpty().take(100) else e.javaClass.simpleName)) }
        }
    }

    internal fun mods(home: File, rust: Boolean) = com.google.gson.JsonArray().apply {
        fun entry(name: String, enabled: Boolean, kind: String) {
            add(JsonObject().apply {
                addProperty("name", name)
                addProperty("enabled", enabled)
                addProperty("kind", kind)
            })
        }
        if (rust) {
            RustInstanceFiles.mods(home).take(500).forEach { mod ->
                entry(mod.id, mod.enabled, if (mod.native) "native" else "content")
            }
        } else {
            File(home, "mods").listFiles().orEmpty().asSequence()
                .filter { !it.name.startsWith('.') && it.name.removeSuffix(".disabled").endsWith(".jar", true) &&
                    java.nio.file.Files.isRegularFile(it.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) }
                .sortedBy { it.name }.take(500).forEach {
                    entry(it.name.removeSuffix(".disabled"), !it.name.endsWith(".disabled"), "java")
                }
        }
    }

    suspend fun run(
        context: Context, plugin: PluginPackage, command: PluginCommand, scene: PluginScene,
        event: PluginEvent?, ask: suspend (String) -> Boolean
    ): PluginOutcome {
        val store = PluginStore(context)
        val response = if (scene.slot == PluginSlot.TOOLS && plugin.extension.endpoint != null) {
            withContext(Dispatchers.IO) {
                store.verify(plugin)
                require(command in plugin.commands && command.slot == scene.slot)
                PluginNetwork.get(plugin.extension.endpoint)
            }
        } else null
        return gate.withLock { execute(context, store, plugin, command, scene, event, response, ask) }
    }

    private suspend fun execute(
        context: Context, store: PluginStore, plugin: PluginPackage, command: PluginCommand, scene: PluginScene,
        event: PluginEvent?, response: JsonObject?, ask: suspend (String) -> Boolean
    ): PluginOutcome {
        val (slot, profile, home, crash) = scene
        val scope = profile?.id ?: scene.game?.let { "@game-$it" } ?: "@" + slot.name.lowercase()
        val rust = profile?.version == RustGame.VERSION
        val allowed = home != null && WORLD_PLAY in plugin.permissions
        val (saves, input) = withContext(Dispatchers.IO) {
            store.verify(plugin)
            require(command in plugin.commands && command.slot == slot)
            val readable = home != null && WORLD_READ in plugin.permissions
            val list = if (readable) worlds(requireNotNull(home), rust) else emptyList()
            val input = JsonObject().apply {
                addProperty("canPlay", allowed)
                add("storage", JsonParser.parseString(store.state(plugin, scope)))
                if (plugin.api >= 2) {
                    addProperty("api", plugin.api)
                    if (plugin.api == 3) PluginExtensions.input(this, store, plugin, scene)
                    if (response != null) add("response", response)
                    addProperty("command", command.id)
                    addProperty("position", slot.wire)
                    scene.game?.let { addProperty("game", it) }
                    add("settings", store.options(plugin))
                    add("event", event?.let {
                        JsonObject().apply { addProperty("action", it.action); add("values", it.values) }
                    } ?: com.google.gson.JsonNull.INSTANCE)
                    if (profile != null && INSTANCE_READ in plugin.permissions) add("instance", JsonObject().apply {
                        addProperty("name", profile.name)
                        addProperty("version", profile.version)
                        addProperty("memoryMiB", profile.memoryMiB)
                        addProperty("edition", if (rust) "rust" else "java")
                    })
                    if (home != null && MOD_READ in plugin.permissions) add("mods", mods(home, rust))
                    if (slot == PluginSlot.CRASH && CRASH_READ in plugin.permissions)
                        addProperty("crash", redactGameDiagnostics(crash.orEmpty()).take(4096))
                }
                if (readable) add("worlds", com.google.gson.JsonArray().apply {
                    list.forEach { save ->
                        add(JsonObject().apply {
                            addProperty("id", save.folder)
                            addProperty("name", save.folder)
                            addProperty("modified", save.modified)
                        })
                    }
                })
            }.toString().toByteArray()
            require(input.size <= 320 * 1024) { "插件输入超过 320 KiB。" }
            list to input
        }
        var target: String? = null
        val bytes = invoke(context.applicationContext, plugin.script, if (plugin.api >= 2) "activate" else command.id, input) { index ->
            check(allowed && index in saves.indices) { "插件没有启动该存档的权限。" }
            val folder = saves[index].folder
            withContext(Dispatchers.IO) { store.verify(plugin); WorldQuickPlay.checkSave(requireNotNull(home), folder, rust) }
            ask(folder).also { if (it) target = folder }
        }
        return withContext(Dispatchers.IO) {
            val output = decodeResult(bytes)
            val message = output.get("message").asString.filterNot { it.isISOControl() }.take(160)
            val panel = output.get("panel")?.let {
                require(plugin.api >= 2) { "界面组件需要插件 API 2。" }
                PluginForms.parse(it)
            }
            target?.let { WorldQuickPlay.checkSave(requireNotNull(home), it, rust) }
            store.commit(plugin, scope, output.getAsJsonObject("storage").toString(),
                PluginExtensions.result(plugin, output, command.id))
            PluginOutcome(target, message, panel.takeIf { target == null },
                if (slot == PluginSlot.GAME) output["panel"]?.toString() else null)
        }
    }

    internal fun decodeResult(bytes: ByteArray): JsonObject {
        require(bytes.size <= 32768)
        val text = bytes.decodeToString(throwOnInvalidSequence = true)
        // Limit nesting before reserializing untrusted plugin storage.
        val reader = com.google.gson.stream.JsonReader(text.reader())
        var depth = 0
        while (true) {
            when (reader.peek()) {
                com.google.gson.stream.JsonToken.BEGIN_OBJECT -> { reader.beginObject(); depth++ }
                com.google.gson.stream.JsonToken.BEGIN_ARRAY -> { reader.beginArray(); depth++ }
                com.google.gson.stream.JsonToken.END_OBJECT -> { reader.endObject(); depth-- }
                com.google.gson.stream.JsonToken.END_ARRAY -> { reader.endArray(); depth-- }
                com.google.gson.stream.JsonToken.NAME -> reader.nextName()
                com.google.gson.stream.JsonToken.END_DOCUMENT -> break
                else -> reader.skipValue()
            }
            require(depth <= 24) { "插件存储嵌套过深。" }
        }
        return JsonParser.parseString(text).asJsonObject
    }

    private suspend fun invoke(
        app: Context, script: ByteArray, command: String, input: ByteArray, confirm: suspend (Int) -> Boolean
    ): ByteArray {
        val messages = Channel<Message>(4)
        val receiver = Messenger(Handler(Looper.getMainLooper()) { msg ->
            messages.trySend(Message.obtain(msg))
            true
        })
        val ready = CompletableDeferred<Messenger>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { ready.complete(Messenger(service)) }
            override fun onServiceDisconnected(name: ComponentName) { messages.close() }
            override fun onBindingDied(name: ComponentName) { messages.close() }
        }
        check(app.bindService(Intent(app, PluginSandboxService::class.java), connection, Context.BIND_AUTO_CREATE)) {
            "无法启动插件隔离进程。"
        }
        try {
            val service = withTimeoutOrNull(6000) { ready.await() } ?: error("插件进程启动超时。")
            service.send(Message.obtain(null, RUN).apply {
                replyTo = receiver
                data.putByteArray("script", script)
                data.putString("command", command)
                data.putByteArray("input", input)
            })
            var requested = false
            while (true) {
                val msg = withTimeoutOrNull(6500) { messages.receiveCatching().getOrNull() }
                    ?: error("插件运行超时或进程中断。")
                when (msg.what) {
                    ASK -> {
                        check(!requested) { "插件重复请求启动。" }
                        requested = true
                        val approved = withTimeoutOrNull(80_000) { confirm(msg.arg1) } == true
                        service.send(Message.obtain(null, REPLY, if (approved) 1 else 0, 0))
                    }
                    FINISH -> return requireNotNull(msg.data.getByteArray("output"))
                    FAILURE -> error(msg.data.getString("error") ?: "插件运行失败。")
                    else -> error("插件返回了未知消息。")
                }
            }
        } finally {
            messages.close()
            app.unbindService(connection)
        }
    }
}

