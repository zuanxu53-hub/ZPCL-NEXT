// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.*
import android.webkit.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.security.MessageDigest

internal fun PluginPackage.webDigest() = MessageDigest.getInstance("SHA-256")
    .digest(archive).joinToString("") { "%02x".format(it) }

internal object PluginWeb {
    fun document(html: String, bridge: String = ""): String = """
        <!doctype html><meta charset="utf-8">
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'; frame-src 'none'; worker-src 'none'">
        <script>
        window.addEventListener('message',function start(e){
          if(!e.ports.length || e.data!=='zpcl-init')return;
          window.removeEventListener('message',start);
          const port=e.ports[0];
          port.onmessage=event=>{
            const ctx=JSON.parse(event.data);
            $bridge
            window.ZPCL=Object.freeze({...ctx,
              openLink(index){
                if(!Number.isInteger(index)||index<0||index>=ctx.links.length) throw Error('Unknown link');
                port.postMessage('link:'+index);
              },
              resize(width,height){
                if(!Number.isInteger(width)||!Number.isInteger(height)||width<1||height<1) throw Error('Expected positive dp');
                port.postMessage('size:'+width+','+height);
              },
              fullscreen(){port.postMessage('full')},
              close(){port.postMessage('close')},
              save(value){
              const json=JSON.stringify(value);
              if(!value || typeof value!=='object' || Array.isArray(value) || new Blob([json]).size>16384)
                throw Error('Expected object up to 16 KiB');
              port.postMessage(json);
            }});
            window.dispatchEvent(new Event('zpclready'));
          };
        });
        </script>
    """.trimIndent().let { if (bridge.isEmpty()) it else it.replace("script-src ", "script-src 'self' ").replace("style-src ", "style-src 'self' ").replace("img-src data:", "font-src 'self'; img-src 'self' data:") } + html.removePrefix("\uFEFF").replaceFirst(Regex("^\\s*<!doctype html>", RegexOption.IGNORE_CASE), "")

    fun checkedState(data: String): String {
        require(data.length <= 16384)
        val bytes = data.toByteArray()
        require(bytes.size <= 16384)
        return PluginHost.decodeResult(bytes).toString().also { require(it.toByteArray().size <= 16384) }
    }
}

class PluginWebActivity : ComponentActivity() {
    companion object {
        private val pending = android.util.LruCache<String, V5Scene>(8)
        internal fun open(context: Context, key: String, hash: String, game: String?, scene: PluginScene? = null, actions: DeskActions? = null) {
            val ticket = java.util.UUID.randomUUID().toString()
            if (scene != null) pending.put(ticket,V5Scene(scene,java.lang.ref.WeakReference(actions)))
            context.startActivity(Intent(context, PluginWebActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION)
                .putExtra("ticket",ticket).putExtra("key", key).putExtra("hash", hash).putExtra("game", game))
        }
    }
    private val v5 = PluginV5(this)
    private val store by lazy { PluginStore(this) }
    private var port: WebMessagePort? = null
    private val writes = Channel<String>(Channel.CONFLATED)
    private lateinit var root: LinearLayout
    private lateinit var title: TextView
    private var local: WebView? = null
    private var remote: WebView? = null
    private var floating = false
    private var desiredWidth = 0
    private var desiredHeight = 0
    private lateinit var sizeButton: TextView
    private var asking = false
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun notice(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object: OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = back()
        })
        val game = intent.getStringExtra("game")
        val originScene = pending.remove(intent.getStringExtra("ticket").orEmpty()) ?:
            V5Scene(if (game == null) PluginScene(PluginSlot.TOOLS) else PluginScene(PluginSlot.GAME,game=game), java.lang.ref.WeakReference(null))
        val slot = originScene.scene.slot
        lifecycleScope.launch {
            try {
                val (p, cmd) = withContext(Dispatchers.IO) {
                    store.commands(slot).first { (p, c) ->
                        p.api >= 4 && p.id + "/" + c.id == intent.getStringExtra("key") &&
                            p.webDigest() == intent.getStringExtra("hash")
                    }
                }
                intent.getStringExtra("trigger")?.let { require(it in cmd.triggers) }
                if (!confirmPage(p)) { finish(); return@launch }
                withContext(Dispatchers.IO) { store.verify(p) }
                if (p.api >= 5) v5.attach(p, originScene) { data -> port?.postMessage(WebMessage(data)) }
                display(p, cmd, game)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notice("无法打开插件，请检查启用状态和系统 WebView。"); finish() }
        }
    }

    private suspend fun confirmPage(p: PluginPackage): Boolean = suspendCancellableCoroutine { result ->
        var approved = false
        val dialog = PclMsgBox.Builder(this).setTitle("是否运行插件文件？")
            .setMessage("插件  " + p.name + "\n" + p.id + "\n\n将打开 index.html 并运行其中的脚本。")
            .setNegativeButton("取消", null)
            .setPositiveButton("打开") { _, _ -> approved = true }.create()
        dialog.setOnDismissListener {
            if (result.isActive) result.resumeWith(Result.success(approved))
        }
        result.invokeOnCancellation { runOnUiThread { if (dialog.isShowing) dialog.dismiss() } }
        dialog.show()
    }

    private fun display(p: PluginPackage, cmd: PluginCommand, game: String?) {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
        setContentView(root)
        val bar = LinearLayout(this).apply { setBackgroundColor(Color.rgb(14,111,202)) }
        root.addView(bar, -1, dp(44))
        fun button(label: String, weight: Float = 0f, action: (TextView) -> Unit): TextView {
            val item = TextView(this).apply {
                text = label; setTextColor(Color.WHITE); textSize = 15f; maxLines = 1
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14),0,dp(14),0)
                setOnClickListener { action(this) }
            }
            bar.addView(item, LinearLayout.LayoutParams(if (weight > 0) 0 else -2,-1,weight))
            return item
        }
        originalTitle = p.name
        title = button(p.name, 1f) {}
        var dx = 0f
        var dy = 0f
        title.setOnTouchListener { _, e ->
            if (floating) when(e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX - window.attributes.x; dy = e.rawY - window.attributes.y }
                MotionEvent.ACTION_MOVE -> resize((e.rawX-dx).toInt(), (e.rawY-dy).toInt())
            }
            floating
        }
        if (p.links.isNotEmpty()) button("网页") {
            PclMsgBox.Builder(this).setTitle("打开网页").setItems(p.links.toTypedArray()) { _, i ->
                askLink(p, i)
            }.show()
        }
        sizeButton = button("小窗") {
            floating = !floating
            it.text = if (floating) "全屏" else "小窗"
            resize()
        }
        button("关闭") { back() }
        val profile = "@web"
        val origin = "https://p-" + p.webDigest().take(40) + ".invalid/"
        val page = createView()
        local = page
        page.settings.blockNetworkLoads = true
        page.settings.javaScriptEnabled = true
        page.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                V5Access.resource(p, origin, request.url.toString()) ?: WebResourceResponse("text/plain","UTF-8",null)
            override fun onPageFinished(view: WebView, url: String) {
                if (port != null || isDestroyed || url != origin) return
                val pair = view.createWebMessageChannel()
                port = pair[0]
                pair[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                    override fun onMessage(port: WebMessagePort, msg: WebMessage) {
                        val value = msg.data ?: return
                        if (isDestroyed || isFinishing || value.length > 16384) return
                        if (p.api >= 5 && value.startsWith("rpc:")) {
                            v5.receive(value.drop(4), remote == null && !asking)
                            return
                        }
                        if (value.startsWith("{")) {
                            writes.trySend(value)
                            return
                        }
                        if (!hasWindowFocus() || remote != null || asking) return
                        when {
                            value.startsWith("link:") -> value.drop(5).toIntOrNull()?.let { askLink(p,it) }
                            value == "close" -> finish()
                            value == "full" -> setSize(0,0)
                            value.startsWith("size:") && value.length <= 26 -> {
                                val sizes = value.drop(5).split(",").map { it.toIntOrNull() }
                                if (sizes.size == 2 && sizes.all { it != null && it > 0 })
                                    setSize(sizes[0]!!, sizes[1]!!)
                            }
                        }
                    }
                })
                view.postWebMessage(WebMessage("zpcl-init", arrayOf(pair[1])), Uri.parse(origin))
                val ctx = com.google.gson.JsonObject().apply {
                    addProperty("game", game)
                    if (p.api >= 7) addProperty("trigger", intent.getStringExtra("trigger"))
                    addProperty("command", cmd.id)
                    addProperty("position", cmd.slot.wire)
                    addProperty("id", p.id)
                    addProperty("api", p.api)
                    add("links", com.google.gson.Gson().toJsonTree(p.links))
                    add("state", com.google.gson.JsonParser.parseString(store.state(p,profile)))
                }
                pair[0].postMessage(WebMessage(ctx.toString()))
            }
        }
        lifecycleScope.launch(Dispatchers.IO) {
            for (value in writes) {
                try { store.commit(p, profile, PluginWeb.checkedState(value)) }
                catch (_: Exception) {
                    withContext(Dispatchers.Main) { notice("插件数据保存失败，请检查插件状态和数据大小。") }
                    break
                }
                delay(250)
            }
        }
        page.loadDataWithBaseURL(origin, PluginWeb.document(p.script.decodeToString(), if (p.api >= 5) assets.open("plugins/web-v5.js").bufferedReader().use { it.readText() } else ""), "text/html","UTF-8",null)
    }

    private fun createView() = WebView(this).apply {
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.setSupportMultipleWindows(false)
        setDownloadListener { _,_,_,_,_ -> }
        root.addView(this, LinearLayout.LayoutParams(-1,0,1f))
    }

    private fun askLink(p: PluginPackage, index: Int) {
        val url = p.links.getOrNull(index) ?: return
        if (asking) return
        asking = true
        val dialog = OpenConfirmation.link(this, "插件 · " + p.name, url, embedded = { showLink(url) })
        if (dialog == null) asking = false else dialog.setOnDismissListener { asking = false }
    }
    internal fun sidebar(right: Boolean, width: Int) {
        setSize(width, Int.MAX_VALUE)
        resize(if (right) Int.MAX_VALUE else Int.MIN_VALUE, 0)
    }
    private fun setSize(w: Int, h: Int) {
        floating = w > 0
        desiredWidth = w
        desiredHeight = h
        sizeButton.text = if (floating) "全屏" else "小窗"
        resize()
    }
    private fun showLink(url: String) {
        remote?.dispose()
        local?.visibility = View.GONE
        val host = Uri.parse(url).host
        title.text = host
        remote = createView().apply {
            webViewClient = object : WebViewClient() {
                private fun allowed(uri: Uri) = uri.scheme == "https" && uri.host == host &&
                    uri.userInfo == null && uri.port in listOf(-1,443)
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = !allowed(request.url)
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                    if (allowed(request.url)) null else WebResourceResponse("text/plain","UTF-8",null)
            }
            loadUrl(url)
        }
    }
    private fun back() {
        if (remote == null) return finish()
        remote?.dispose()
        remote = null
        title.text = originalTitle
        local?.visibility = View.VISIBLE
    }
    private var originalTitle = ""
    private fun resize(x: Int = 0, y: Int = 0) {
        val m = resources.displayMetrics
        fun fitted(size: Int, limit: Int, min: Int, ratio: Double) =
            (if (size == 0) (limit * ratio).toInt() else dp(size)).coerceAtLeast(dp(min)).coerceAtMost(limit)
        val w = if (floating) fitted(desiredWidth,m.widthPixels,320,.82) else -1
        val h = if (floating) fitted(desiredHeight,m.heightPixels,180,.78) else -1
        window.attributes = window.attributes.apply {
            gravity = Gravity.CENTER
            width = w; height = h
            val mx = (m.widthPixels-w)/2
            val my = (m.heightPixels-h)/2
            this.x = x.coerceIn(-mx,mx); this.y = y.coerceIn(-my,my)
        }
    }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (floating) resize()
    }
    private fun WebView.dispose() { root.removeView(this); stopLoading(); destroy() }
    override fun onDestroy() {
        writes.close()
        port?.close()
        local?.dispose()
        remote?.dispose()
        super.onDestroy()
    }
}
