// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract as Doc
import android.webkit.WebResourceResponse
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.google.gson.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.*
import java.lang.ref.WeakReference
import java.nio.file.Files
import java.util.zip.*
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal data class V5Scene(val scene: PluginScene, val actions: WeakReference<DeskActions?>)

internal object V5Access {
    val labels = mapOf("http" to "确认后联网或下载", "files.pick" to "读取选定文本",
        "files.folder" to "本次授权目录读写", "worlds.backup" to "导出存档备份", "game.read" to "游戏状态和运行时间")
    private val types = mapOf("css" to "text/css","js" to "application/javascript","json" to "application/json",
        "png" to "image/png","jpg" to "image/jpeg","webp" to "image/webp","woff2" to "font/woff2")
    fun resource(p: PluginPackage, origin: String, url: String): WebResourceResponse? {
        if (p.api < 5 || !url.startsWith(origin)) return null
        val name = url.removePrefix(origin)
        val data = p.resources[name] ?: return null
        val mime = types[name.substringAfterLast('.')] ?: return null
        return WebResourceResponse(mime,null,data.inputStream())
    }

    fun backup(folder: File, output: OutputStream, check: () -> Unit) {
        require(folder.isDirectory && !Files.isSymbolicLink(folder.toPath()))
        val base = folder.canonicalFile
        ZipOutputStream(output.buffered()).use { zip ->
            val buf = ByteArray(65536)
            base.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }
                .onFail { _, e -> throw e }.forEach { file ->
                    check()
                    if (Files.isSymbolicLink(file.toPath()) || !file.isFile || file.name == "session.lock") return@forEach
                    require(file.canonicalFile == file && '\\' !in file.name)
                    zip.putNextEntry(ZipEntry(file.relativeTo(base).invariantSeparatorsPath))
                    file.inputStream().use { input ->
                        while (true) {
                            check()
                            val n = input.read(buf)
                            if (n < 0) break
                            zip.write(buf,0,n)
                        }
                    }
                    zip.closeEntry()
                }
        }
    }

    fun info(store: PluginStore, plugin: PluginPackage, scene: PluginScene) = JsonObject().apply {
        store.verify(plugin)
        val flags = store.granted(plugin)
        val rust = scene.profile?.version == RustGame.VERSION
        if ("game.read" in flags) add("sessions",Gson().toJsonTree(PluginEvents.sessions()))
        if (INSTANCE_READ in flags) scene.profile?.let {
            add("instance",JsonObject().apply {
                addProperty("name",it.name); addProperty("version",it.version)
                addProperty("edition",if (rust) "rust" else "java"); addProperty("memoryMiB",it.memoryMiB)
            })
        }
        scene.home?.let {
            val home = it
            if (WORLD_READ in flags) add("worlds",JsonArray().apply {
                PluginHost.worlds(home,rust).forEach { save -> add(JsonObject().apply {
                    addProperty("folder",save.folder)
                    addProperty("modified",save.modified)
                }) }
            })
            if (MOD_READ in flags) add("mods",PluginHost.mods(it,rust))
        }
        if (CRASH_READ in flags) scene.crash?.let { addProperty("crash",redactGameDiagnostics(it).take(4096)) }
        add("settings",store.options(plugin))
        PluginExtensions.input(this,store,plugin,scene)
    }
}

internal class PluginV5(private val host: PluginWebActivity) {
    private val store by lazy { PluginStore(host) }
    private lateinit var plugin: PluginPackage
    private lateinit var origin: V5Scene
    private lateinit var send: (String) -> Unit
    private val scene get() = origin.scene
    private val queue = Channel<String>(8)
    private var tree: Uri? = null
    private var selection: CompletableDeferred<Uri?>? = null
    private val picker = host.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        selection?.complete(if (it.resultCode == android.app.Activity.RESULT_OK) it.data?.data else null)
    }
    private val resolver get() = host.contentResolver
    private val gson = Gson()

    fun attach(p: PluginPackage, source: V5Scene, output: (String) -> Unit) {
        plugin = p
        origin = source
        send = output
        host.lifecycleScope.launch {
            PluginEvents.live.collect { (event,game) ->
                if (event in p.extension.events && store.active(p))
                    emit(event,mapOf("game" to game,"at" to System.currentTimeMillis()))
            }
        }
        host.lifecycleScope.launch {
            for (raw in queue) {
                val reply = JsonObject()
                try {
                    val msg = PluginHost.decodeResult(raw.toByteArray())
                    reply.addProperty("id",msg["id"].asInt)
                    verify()
                    val response = handle(msg["method"].asString,msg.getAsJsonObject("params"))
                    verify()
                    val value = gson.toJsonTree(response)
                    require(value.toString().toByteArray().size <= 512*1024)
                    reply.add("data",value)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { reply.addProperty("error","操作取消、权限不足或参数无效") }
                send(reply.toString())
            }
        }
    }

    fun receive(raw: String, local: Boolean) {
        if (local && queue.trySend(raw).isSuccess) return
        val id = Regex("""^\{"id":(\d{1,10}),""").find(raw)?.groupValues?.get(1) ?: return
        send("""{"id":$id,"error":"页面不可用或请求过多"}""")
    }
    private suspend fun verify() = withContext(Dispatchers.IO) { store.verify(plugin) }
    private fun emit(name: String, data: Any) = send(gson.toJson(mapOf("event" to name,"data" to data)))

    private suspend fun approve(title: String, text: String) {
        require(host.hasWindowFocus())
        val ok = suspendCancellableCoroutine<Boolean> { result ->
            var yes = false
            val dialog = PclMsgBox.Builder(host).setTitle(title).setMessage(plugin.name + "\n\n" + text)
                .setNegativeButton("取消",null).setPositiveButton("允许") { _, _ -> yes = true }.create()
            dialog.setOnDismissListener { if (result.isActive) result.resumeWith(Result.success(yes)) }
            result.invokeOnCancellation { host.runOnUiThread { dialog.dismiss() } }
            dialog.show()
        }
        require(ok)
        verify()
    }
    private suspend fun pick(action: String, title: String? = null): Uri {
        selection = CompletableDeferred()
        val intent = Intent(action)
        if (action != Intent.ACTION_OPEN_DOCUMENT_TREE) intent.addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if (action == Intent.ACTION_OPEN_DOCUMENT) "text/*" else if (title?.endsWith(".zip")==true) "application/zip" else "application/octet-stream")
        if (title != null) intent.putExtra(Intent.EXTRA_TITLE,title)
        picker.launch(intent)
        val uri = requireNotNull(selection?.await())
        require(uri.scheme == "content")
        verify()
        return uri
    }
    private fun read(uri: Uri) = requireNotNull(resolver.openInputStream(uri)).use { input ->
        val bytes = ByteArray(65537)
        var size = 0
        while (size < bytes.size) {
            val n = input.read(bytes,size,bytes.size-size)
            if (n < 0) break
            size += n
        }
        require(size < bytes.size)
        bytes.decodeToString(0,size,throwOnInvalidSequence=true)
    }
    private fun child(name: String, create: Boolean): Uri {
        val root = requireNotNull(tree)
        require(name.matches(Regex("""[\p{L}\p{N}_-][\p{L}\p{N}_. -]{0,100}""")))
        val parent = Doc.getTreeDocumentId(root)
        val children = Doc.buildChildDocumentsUriUsingTree(root,parent)
        val cols = arrayOf(Doc.Document.COLUMN_DOCUMENT_ID,Doc.Document.COLUMN_DISPLAY_NAME,Doc.Document.COLUMN_MIME_TYPE)
        requireNotNull(resolver.query(children,cols,null,null,null)).use { c ->
            while (c.moveToNext()) if (c.getString(1) == name) {
                require(c.getString(2) != Doc.Document.MIME_TYPE_DIR)
                return Doc.buildDocumentUriUsingTree(root,c.getString(0))
            }
        }
        require(create)
        return requireNotNull(Doc.createDocument(resolver,Doc.buildDocumentUriUsingTree(root,parent),"text/plain",name))
    }

    private suspend fun network(op: String, params: JsonObject): Any {
        require("http" in store.granted(plugin))
        val endpoint = requireNotNull(plugin.extension.endpoint)
        val body = if (op == "post") params.get("body").toString() else null
        approve(if (body == null) "允许访问网络？" else "允许发送以下内容？",
            endpoint + if (body == null) "" else "\n\n$body")
        val target = if (op == "download") pick(Intent.ACTION_CREATE_DOCUMENT,"download.bin") else null
        return withContext(Dispatchers.IO) {
            val request = Request.Builder().url(PluginNetwork.validate(endpoint))
            if (body != null) request.post(body.toRequestBody("application/json".toMediaType()))
            val client = if (target == null) PluginNetwork.client else PluginNetwork.client.newBuilder()
                .callTimeout(120,java.util.concurrent.TimeUnit.SECONDS).build()
            client.newCall(request.build()).execute().use { response ->
                val source = requireNotNull(response.body)
                if (target == null) {
                    require(!source.source().request(65537))
                    return@withContext mapOf("status" to response.code,"text" to source.source().readUtf8())
                }
                require(response.isSuccessful)
                var count = 0L
                val total = source.contentLength()
                require(total <= 128L*1024*1024)
                requireNotNull(resolver.openOutputStream(target,"wt")).use { out ->
                    val buffer = ByteArray(65536)
                    val input = source.byteStream()
                    var last = 0L
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        count += n
                        require(count <= 128L*1024*1024 && store.active(plugin))
                        out.write(buffer,0,n)
                        if (count-last >= 262144 || last == 0L) {
                            last = count
                            withContext(Dispatchers.Main) { emit("progress",mapOf("bytes" to count,"total" to total)) }
                        }
                    }
                }
                count
            }
        }
    }

    private suspend fun handle(method: String, a: JsonObject): Any? {
        fun arg(key: String) = a.get(key).asString
        fun allowed(permission: String) = require(permission in store.granted(plugin))
        return when(method) {
            "slotList" -> {
                require(plugin.api >= 6)
                plugin.commands.filter { it.slot.dynamic }.map {
                    mapOf("id" to it.id,"position" to it.slot.wire,"visible" to store.visible(plugin,it),
                        "allowed" to store.allowedSlot(plugin,it),"summary" to store.summary(plugin,it))
                }
            }
            "slotUpdate" -> withContext(Dispatchers.IO) {
                require(plugin.api >= 6)
                store.updateSlot(plugin,arg("id"),a.get("visible")?.let { require(it.asJsonPrimitive.isBoolean); it.asBoolean },
                    a.get("summary")?.asString)
                true
            }
            "permissions" -> mapOf("granted" to store.granted(plugin),"declared" to plugin.permissions,"folder" to (tree != null))
            "request" -> {
                val key = arg("key")
                require(key in plugin.permissions)
                if (key !in store.granted(plugin)) {
                    approve("重新授权？", V5Access.labels[key] ?: key)
                    store.grant(plugin,key,true)
                }
                true
            }
            "revoke" -> {
                tree = null
                a.get("key")?.let { store.grant(plugin,it.asString,false) }
                true
            }
            "sidebar" -> { host.sidebar(arg("side") == "right",a["width"].asInt.coerceIn(200,2000)); true }
            "alert" -> { approve("插件提示",arg("text").take(2000)); true }
            "page" -> {
                val path = arg("name")
                require(path.startsWith("pages/") && path.endsWith(".html"))
                plugin.resources.getValue(path).decodeToString(throwOnInvalidSequence=true)
            }
            "get","set" -> withContext(Dispatchers.IO) {
                store.database(plugin,arg("key"),if (method=="set") requireNotNull(a["value"]) else null)
            }
            "info","read" -> withContext(Dispatchers.IO) {
                val data = V5Access.info(store,plugin,scene)
                if (method == "info") data else data.getAsJsonObject("services")[arg("id")]
            }
            "service" -> PluginHost.callService(host,plugin,arg("id"),a.getAsJsonObject("args"))
            "http","post","download" -> network(method,a)
            "pick" -> {
                allowed("files.pick")
                approve("选择文件？","允许插件读取你接下来选择的文本文件。")
                val uri = pick(Intent.ACTION_OPEN_DOCUMENT)
                withContext(Dispatchers.IO) { read(uri) }
            }
            "folder" -> {
                allowed("files.folder")
                approve("授权目录？","本次页面打开期间允许读取该目录下指定的文本文件，写入时另行确认。")
                tree = pick(Intent.ACTION_OPEN_DOCUMENT_TREE)
                true
            }
            "fileRead","fileWrite","openFile" -> {
                allowed("files.folder")
                val name = arg("name")
                val write = method == "fileWrite"
                if (write) approve("允许写入或覆盖文件？",name + "\n\n" + arg("text"))
                val uri = withContext(Dispatchers.IO) { child(name,write) }
                if (method == "openFile") {
                    OpenConfirmation.file(host,plugin.name,uri,name,"text/plain") {}
                    true
                } else withContext(Dispatchers.IO) {
                    if (write) {
                        requireNotNull(resolver.openOutputStream(uri,"wt")).use { it.write(arg("text").toByteArray()) }
                        true
                    } else read(uri)
                }
            }
            "backup","play" -> {
                allowed(WORLD_READ)
                allowed(if (method == "play") WORLD_PLAY else "worlds.backup")
                val home = requireNotNull(scene.home)
                val profile = requireNotNull(scene.profile)
                val name = arg("name")
                WorldQuickPlay.checkSave(home,name,profile.version == RustGame.VERSION)
                require(File(home,"saves").canonicalFile == File(home.canonicalFile,"saves"))
                if (method == "play") {
                    approve("进入存档？",name)
                    val actions = requireNotNull(origin.actions.get())
                    host.finish()
                    actions.launchWorld(profile.id,name)
                } else {
                    approve("导出 ZIP 备份？","将存档「$name」备份到你选择的位置，请先退出该世界。")
                    val uri = pick(Intent.ACTION_CREATE_DOCUMENT,"$name.zip")
                    withContext(Dispatchers.IO) {
                        val job = currentCoroutineContext()
                        requireNotNull(resolver.openOutputStream(uri,"wt")).use { out ->
                            V5Access.backup(File(home,"saves/$name"),out) { job.ensureActive(); check(store.active(plugin)) }
                        }
                    }
                }
                true
            }
            else -> error("Unknown method")
        }
    }
}
