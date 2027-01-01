// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import okhttp3.ResponseBody.Companion.toResponseBody
import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.zpcl.nextlab.pcltheme.PclTheme
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.*
import java.security.*
import java.util.zip.*

private val manifest = """{"id":"test.pick","name":"测试插件","api":1,"version":"1","permissions":["worlds.read","worlds.requestPlay"],"entry":"main.js","commands":[{"id":"pick","title":"推荐存档","position":"version.saves.actions"}]}"""
private fun fixture(json: String = manifest, extra: String? = null, script: String = "export function pick(){}", key: KeyPair? = null, tamper: Boolean = false, entry: String = "main.js"): PluginPackage {
    val raw = ByteArrayOutputStream()
    ZipOutputStream(raw).use { zip ->
        fun put(path: String, data: ByteArray) {
            zip.putNextEntry(ZipEntry(path)); zip.write(data); zip.closeEntry()
        }
        put("plugin.json", json.toByteArray())
        put(entry, script.toByteArray())
        if (extra != null) put(extra, byteArrayOf(1))
        if (key != null) {
            put("public.der", key.public.encoded)
            put("signature.bin", Signature.getInstance("SHA256withRSA").run {
                initSign(key.private)
                update(json.toByteArray()); update(0.toByte())
                update(if (tamper) "another".toByteArray() else script.toByteArray())
                sign()
            })
        }
    }
    return PluginPackages.read(raw.toByteArray().inputStream())
}

class PluginFormatTest {
    @Test fun webEntryAndCapabilities() {
        val json = """{"id":"test.web","api":4,"name":"Map","version":"1","entry":"index.html","commands":[{"id":"go","position":"game.menu","title":"Go"}],"links":["https://example.org/map"]}"""
        fun page(value: String) = fixture(value, script="<canvas></canvas>", entry="index.html")
        assertEquals("https://example.org/map", page(json).links.single())
        for (bad in listOf(json.replace("https:", "http:"), json.replace("example","user@example"),
            json.replace("game.menu","home.cards"),json.replace("\"api\":4","\"api\":3"),
            json.replace("\"api\":4","\"api\":4,\"permissions\":[\"worlds.read\"]"))) {
            assertThrows(IllegalArgumentException::class.java) { page(bad) }
        }
        assertThrows(IllegalArgumentException::class.java) { fixture(json, extra="index.html") }
    }
    @Test fun signedV5RejectsChangedCss() {
        val path = System.getenv("ZPLUG_V5") ?: return
        val output = java.io.ByteArrayOutputStream()
        java.util.zip.ZipInputStream(File(path).inputStream()).use { input ->
            java.util.zip.ZipOutputStream(output).use { zip ->
                while (true) {
                    val name = input.nextEntry?.name ?: break
                    zip.putNextEntry(java.util.zip.ZipEntry(name))
                    zip.write(input.readBytes())
                    if (name == "styles/main.css") zip.write(32)
                    zip.closeEntry()
                }
            }
        }
        assertThrows(IllegalArgumentException::class.java) { PluginPackages.read(output.toByteArray().inputStream()) }
    }
    @Test fun startupLinkRequiresDeclaredIndex() {
        val form = """{"id":"test.web","api":4,"name":"Open","version":"1","entry":"index.html","commands":[{"id":"go","position":"plugins.tools","title":"Open"}],"links":["https://example.org/"],"onGameStart":0}"""
        fun parse(v: String) = fixture(form.dropLast(2)+v+"}", entry="index.html")
        assertEquals("https://example.org/",parse("0").startLink)
        for (bad in listOf("-1","1","0.1","\"0\"")) assertThrows(IllegalArgumentException::class.java) { parse(bad) }
    }
    @Test fun webStorageAndPackaging() {
        assertEquals("{}",PluginWeb.checkedState("{}"))
        assertThrows(IllegalArgumentException::class.java) { PluginWeb.checkedState("测".repeat(6000)) }
        assertTrue(PluginWeb.document("<canvas>").indexOf("default-src 'none'") < PluginWeb.document("<canvas>").indexOf("<canvas>"))
        val path = System.getenv("ZPLUG_V4_TEST_PACKAGE") ?: return
        val pkg = java.io.File(path).inputStream().use { PluginPackages.read(it) }
        assertTrue(pkg.signer != null && pkg.api == 4 && pkg.links.isEmpty())
        assertEquals(setOf(PluginSlot.GAME,PluginSlot.TOOLS),pkg.commands.map { it.slot }.toSet())
    }
    @Test fun flatZipOnly() {
        for (path in listOf("../main.js", "assets/test", "classes.dex", "/unknown"))
            assertThrows(IllegalArgumentException::class.java) { fixture(extra = path) }
        assertThrows(IllegalArgumentException::class.java) { fixture(script = "a".repeat(131073)) }
    }
    @Test fun unsupportedCapabilitiesAndUnsafeIdsAreRejected() {
        for (invalid in listOf(manifest.replace("worlds.read","shell"), manifest.replace("test.pick","../x"),
            manifest.replace("version.saves.actions","home"), manifest.replace("api\":1","api\":4")))
            assertThrows(IllegalArgumentException::class.java) { fixture(invalid) }
    }
    @Test fun oldPackagesCannotAddDynamicSlots() {
        val template = """{"id":"test.web","api":6,"name":"Test","version":"1","entry":"index.html","commands":[{"id":"go","position":"navigation.tabs","title":"Go"}]}"""
        assertEquals(PluginSlot.NAV,fixture(template,entry="index.html").commands.single().slot)
        assertThrows(IllegalArgumentException::class.java) { fixture(template.replace(":6",":5"),entry="index.html") }
        assertThrows(IllegalArgumentException::class.java) { fixture(template.replace("Go","123456789"),entry="index.html") }
    }
    @Test fun v2SlotsAndFormLimits() {
        val v2 = manifest.replace("\"api\":1", "\"api\":2")
        assertThrows(IllegalArgumentException::class.java) { fixture(v2.replace("version.saves.actions", "plugins.tools")) }
        PluginSlot.entries.filter { it != PluginSlot.TOOLS && !it.dynamic }.forEach { slot ->
            val p = fixture(v2.replace("version.saves.actions", slot.wire))
            assertEquals(slot, p.commands.single().slot)
        }
        assertThrows(IllegalArgumentException::class.java) { fixture(v2.replace("worlds.requestPlay", "crash.read")) }
        val toggle = """{"type":"toggle","id":"enabled","label":"已启用"}"""
        fun fields(json: String) = PluginForms.parse(com.google.gson.JsonParser.parseString(json))
        for (bad in listOf("[$toggle,$toggle]", "[" + List(41) { toggle }.joinToString() + "]",
            """[{"type":"html","label":"x","id":"run"}]""", """[{"type":"button","label":"x","id":"../bad"}]""",
            """[{"type":"select","label":"x","id":"value","options":["a","b"],"value":"c"}]"""))
            assertThrows(Exception::class.java) { fields(bad) }
        val defaults = PluginForms.values(fields("[$toggle]"), com.google.gson.JsonParser.parseString("""{"enabled":"false","other":"no"}""").asJsonObject)
        assertEquals("""{"enabled":false}""", defaults.toString())
    }

    @Test fun v3OnlyAcceptsDeclaredCapabilities() {
        val v3 = manifest.replace("\"api\":1", "\"api\":3")
        fun spec(extra: String) = fixture(v3.dropLast(1) + "," + extra + "}")
        assertTrue("game.exited" in spec(""""events":["game.exited"]""").extension.events)
        for (bad in listOf(""""events":["game.tick"]""", """"files":["../accounts"]""",
            """"imports":{"test.fake":"bad"}""", """"endpoint":"https://127.0.0.1/data"""",
            """"endpoint":"https://example.org/path?q=value"""", """"endpoint":"http://example.org/""""))
            assertThrows(IllegalArgumentException::class.java) { spec(bad) }
        assertEquals("https://example.org/a.json", PluginNetwork.validate("https://example.org/a.json"))
        for (ip in listOf("10.0.0.1","192.168.1.1","127.0.0.1","169.254.169.254","100.64.0.1","::1"))
            assertFalse(PluginNetwork.publicAddress(java.net.InetAddress.getByName(ip)))
    }

    @Test fun boundedGetUsesOnlyDeclaredEndpoint() {
        val url = "https://example.org/status"
        fun read(size: Int, code: Int): com.google.gson.JsonObject {
            val mock = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                assertEquals(url, chain.request().url.toString())
                assertEquals("GET", chain.request().method)
                assertNull(chain.request().body)
                okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(code).message("mock").body("x".repeat(size).toResponseBody()).build()
            }.build()
            return PluginNetwork.fetch(mock, url)
        }
        assertEquals(32768, read(32768, 200)["text"].asString.length)
        assertEquals(0, read(32769, 200)["status"].asInt)
        assertEquals("", read(1024, 301)["text"].asString)
    }

    @Test fun signatureCoversScript() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        assertNotNull(fixture(key = key).signer)
        assertThrows(IllegalArgumentException::class.java) { fixture(key = key, tamper = true) }
    }
    @Test fun blocksDeepStorage() {
        val text = "[".repeat(100) + "]".repeat(100)
        assertThrows(IllegalArgumentException::class.java) { PluginHost.decodeResult(text.toByteArray()) }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w860dp-h414dp-land-mdpi")
class PluginUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val store get() = PluginStore(rule.activity)
    @Test fun v7EventPagesFollowPluginState() {
        val file = System.getenv("ZPLUG_V7") ?: return
        val pkg = File(file).inputStream().use(PluginPackages::read)
        assertEquals(7, pkg.api)
        val manager = store
        manager.install(pkg)
        val event = "launcher.started"
        val expected = EventPage(pkg.id + "/quiz", pkg.webDigest(), event)
        assertEquals(listOf(expected), manager.pagesFor(event))
        assertTrue(manager.pagesFor("game.exited").isEmpty())
        manager.toggle(pkg, false)
        assertTrue(manager.pagesFor(event).isEmpty())
        manager.toggle(pkg, true)
        assertEquals(listOf(expected), manager.pagesFor(event))
        manager.remove(pkg)
        assertTrue(manager.pagesFor(event).isEmpty())
    }

    @Test fun v6DynamicSlotsRespectUserOverridesAndRefreshWithoutRestart() {
        val path = requireNotNull(System.getenv("ZPLUG_V6") ?: return)
        val pkg = File(path).inputStream().use(PluginPackages::read)
        assertNotNull(pkg.signer)
        assertEquals(6,pkg.api)
        val manager = store
        val nav = pkg.commands.first { it.slot == PluginSlot.NAV }
        val widget = pkg.commands.first { it.slot == PluginSlot.WIDGET }
        manager.install(pkg)
        rule.setContent {
            PclTheme {
                androidx.compose.foundation.layout.Column {
                    PclTitleBar(Tab.HOME,{},{},{})
                    DynamicPluginSlots(PluginSlot.SETUP)
                    DynamicPluginSlots(PluginSlot.WIDGET)
                }
            }
        }
        fun waitFor(text: String, visible: Boolean = true) {
            rule.waitUntil(8000) {
                Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() == visible
            }
        }
        waitFor(nav.title)
        waitFor("坐标簿设置")
        waitFor(widget.title)
        manager.updateSlot(pkg,"pinned",null,"港口 · X 150")
        waitFor("港口 · X 150")
        manager.updateSlot(pkg,"nav",false,null)
        waitFor(nav.title,false)
        manager.allowSlot(pkg,nav,false)
        manager.updateSlot(pkg,"nav",true,null)
        assertTrue(manager.commands(PluginSlot.NAV).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { manager.updateSlot(pkg,"nav",null,"不能改标题") }
        manager.allowSlot(pkg,nav,true)
        waitFor(nav.title)
        rule.onNodeWithText(nav.title).performClick()
        val launch = Shadows.shadowOf(rule.activity).nextStartedActivity
        assertEquals(pkg.id + "/nav",launch.getStringExtra("key"))
        assertEquals(pkg.webDigest(),launch.getStringExtra("hash"))
        manager.toggle(pkg,false)
        waitFor(nav.title,false)
        waitFor(widget.title,false)
        manager.toggle(pkg,true)
        waitFor("港口 · X 150")
        manager.remove(pkg)
        waitFor("坐标簿设置",false)
        assertEquals(widget.subtitle,manager.summary(pkg,widget))
    }

    @Test fun v5SignedResourcesEventServiceStorageBackup() {
        val path = System.getenv("ZPLUG_V5") ?: return
        val pkg = File(path).inputStream().use(PluginPackages::read)
        assertEquals(5,pkg.api)
        assertNotNull(pkg.signer)
        store.settings(developer=true)
        val reader = fixture("""{"api":5,"entry":"index.html","version":"1","name":"测试","id":"test.reader","imports":{"dev.zpcl.toolkit":"${pkg.signer}"},"commands":[{"id":"go","title":"测试","position":"plugins.tools"}]}""", entry="index.html")
        store.install(reader)
        assertTrue(pkg.resources.keys.containsAll(listOf("index.html","background.js","main.js","styles/main.css")))
        store.install(pkg)
        val service = Robolectric.buildService(PluginSandboxService::class.java).create().get()
        val intent = Intent(rule.activity, PluginSandboxService::class.java)
        Shadows.shadowOf(rule.activity.application).setComponentNameAndServiceForBindServiceForIntent(intent,
            ComponentName(rule.activity, PluginSandboxService::class.java), service.onBind(intent))
        val app = rule.activity.applicationContext
        val done = androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            androidx.compose.runtime.LaunchedEffect(Unit) {
                PluginHost.dispatch(app,"game.started","rust")
                PluginHost.dispatch(app,"version.changed")
                assertNull(PluginStore(app).problem(pkg))
                assertEquals(1,PluginHost.callService(app,pkg,pkg.id,com.google.gson.JsonObject())["total"].asInt)
                assertEquals(1,PluginHost.callService(app,reader,pkg.id,com.google.gson.JsonObject())["total"].asInt)
                PluginStore(app).toggle(pkg,false)
                assertTrue(runCatching { PluginHost.callService(app,reader,pkg.id,com.google.gson.JsonObject()) }.isFailure)
                PluginStore(app).toggle(pkg,true)
                done.value = true
            }
        }
        rule.waitUntil(22000) { Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); done.value }
        assertEquals(1,com.google.gson.JsonParser.parseString(store.exported(pkg)).asJsonObject["version.changed"].asInt)
        store.grant(pkg,"worlds.read",false)
        assertFalse("worlds.read" in store.granted(pkg))
        store.grant(pkg,"worlds.read",true)
        assertTrue("worlds.read" in store.granted(pkg))
        store.database(pkg,"memo",com.google.gson.JsonPrimitive("ok"))
        assertEquals("ok",store.database(pkg,"memo",null).asString)
        val dir = File(app.cacheDir,"exampleWorld").apply { mkdirs() }
        File(dir,"level.dat").writeText("world")
        File(dir,"session.lock").writeText("busy")
        val out = java.io.ByteArrayOutputStream()
        V5Access.backup(dir,out) {}
        java.util.zip.ZipInputStream(out.toByteArray().inputStream()).use {
            assertEquals("level.dat",it.nextEntry.name)
            assertEquals("world",it.readBytes().decodeToString())
            assertNull(it.nextEntry)
        }
        store.toggle(pkg,false)
        assertThrows(IllegalStateException::class.java) { store.database(pkg,"memo",null) }
    }

    @Test fun disableRevokesAccessAndUninstallClearsOnlyOwnData() {
        val p = fixture()
        assertThrows(IllegalArgumentException::class.java) { store.install(p) }
        store.settings(developer = true)
        store.install(p)
        store.commit(p, "a", """{"previous":"世界"}""")
        assertEquals("{}", store.state(p, "b"))
        store.settings(developer = false)
        assertFalse(store.active(p))
        store.settings(developer = true)
        store.toggle(p, false)
        assertThrows(IllegalStateException::class.java) { store.verify(p) }
        store.toggle(p, true)
        repeat(3) { store.failed(p, "test") }
        assertFalse(store.active(p))
        store.remove(p)
        assertTrue(store.list().isEmpty())
        assertEquals("{}", store.state(p, "a"))
    }

    @Test fun updatesRequireSameSignerAndOldCommandCannotCommit() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val p = fixture(key = key)
        store.install(p)
        store.settings(developer = true)
        assertThrows(IllegalArgumentException::class.java) { store.install(fixture()) }
        store.verify(p)
        store.install(fixture(json = manifest.replace("推荐存档", "下一局"), key = key))
        assertEquals("下一局", store.list().single().commands.single().title)
        assertThrows(IllegalStateException::class.java) { store.commit(p, "profile", "{}") }
    }

    @Test fun filePickerRequiresConsentAndSupportsUninstall() {
        val p = fixture(key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair())
        val uri = android.net.Uri.parse("content://plugin.test/pick.zplug")
        Shadows.shadowOf(rule.activity.contentResolver).registerInputStreamSupplier(uri) { p.archive.inputStream() }
        rule.setContent { PclTheme(uiScale = 1f) { PclPageScroll { PluginManagerCard() } } }
        fun pick() {
            rule.onNodeWithText("导入插件").performScrollTo().performClick()
            rule.runOnUiThread {
                val activity = Shadows.shadowOf(rule.activity)
                val picker = activity.nextStartedActivityForResult
                activity.receiveResult(picker.intent, android.app.Activity.RESULT_OK, Intent().setData(uri))
            }
            rule.waitUntil(5000) { rule.onAllNodesWithText("同意并安装").fetchSemanticsNodes().isNotEmpty() }
        }
        pick()
        rule.onNodeWithText("返回").performClick()
        rule.waitForIdle()
        assertTrue(store.list().isEmpty())
        pick()
        rule.onNodeWithText("同意并安装").performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("停用").fetchSemanticsNodes().isNotEmpty() }
        store.verify(p)
        rule.onNodeWithText("卸载").performScrollTo().performClick()
        rule.onAllNodesWithText("卸载").filterToOne(hasAnyAncestor(isDialog())).performClick()
        rule.waitUntil(5000) { store.list().isEmpty() }
    }

    @Test fun managerShowsPermissionsAndCanRevoke() {
        val p = fixture()
        store.settings(developer = true)
        store.install(p)
        rule.setContent { PclTheme(uiScale = 1f) { PclPageScroll { PluginManagerCard() } } }
        rule.waitUntil(5000) { rule.onAllNodesWithText("停用").fetchSemanticsNodes().isNotEmpty() }
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithText("停用").performScrollTo().performClick()
        rule.waitForIdle()
        assertFalse(store.active(p))
        rule.onNodeWithText("启用").performClick()
        rule.onNodeWithText("申请权限", substring = true).assertExists()
        rule.onNodeWithText("同意并启用").performClick()
        rule.waitForIdle()
        assertTrue(store.active(p))
        rule.onNodeWithText("卸载").performClick()
        rule.onNodeWithText("卸载插件").assertExists()
        rule.onNodeWithText("取消").performClick()
        rule.waitForIdle()
        assertTrue(store.active(p))
    }

    @Test fun filesOnlyIncludeDeclaredTopLevelMetadata() {
        val p = fixture().copy(api = 3, extension = ExtensionSpec(files = setOf("screenshots")))
        val dir = File(rule.activity.cacheDir, "meta")
        val shots = File(dir, "screenshots").apply { mkdirs() }
        File(shots, "a.png").writeText("private-content")
        File(shots, ".hidden").writeText("hidden")
        File(shots, "sub").mkdir()
        File(dir, "options.txt").writeText("private")
        val input = com.google.gson.JsonObject()
        PluginExtensions.input(input, store, p, PluginScene(PluginSlot.HOME, UiProfile("p","test","26.3",1024), dir))
        assertEquals("""{"screenshots":[{"name":"a.png","size":15}]}""", input["files"].toString())
        assertFalse(input.toString().contains("private"))
    }

    @Test fun journalEventsAndServiceRevocation() {
        val sample = System.getenv("ZPLUG_V3_TEST_PACKAGE")
        Assume.assumeTrue(sample != null)
        val p = File(requireNotNull(sample)).inputStream().use(PluginPackages::read)
        store.install(p)
        assertTrue(store.subscribed("launcher.started").isEmpty())
        assertEquals(p.id, store.subscribed("game.started").single().id)
        val service = Robolectric.buildService(PluginSandboxService::class.java).create().get()
        val intent = Intent(rule.activity, PluginSandboxService::class.java)
        Shadows.shadowOf(rule.activity.application).setComponentNameAndServiceForBindServiceForIntent(intent,
            ComponentName(rule.activity, PluginSandboxService::class.java), service.onBind(intent))
        val app = rule.activity.applicationContext
        val completed = androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            androidx.compose.runtime.LaunchedEffect(Unit) {
                PluginHost.dispatch(app, "game.started", "rust")
                PluginHost.dispatch(app, "game.exited", "rust")
                PluginHost.dispatch(app, "download.finished")
                completed.value = true
            }
            if (completed.value) PclTheme { PclPageScroll { PluginActions(PluginScene(PluginSlot.TOOLS)) } }
        }
        rule.waitUntil(22000) { completed.value || store.problem(p) != null }
        assertNull(store.problem(p))
        assertEquals("""{"sessions":1}""", store.exported(p))
        assertTrue(store.shared(p).contains("downloads"))
        rule.waitUntil(6000) { rule.onAllNodesWithText("游玩手账").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("游玩手账").performClick()
        rule.waitUntil(8000) { rule.onAllNodesWithText("Java 0 次 · Rust 1 次").fetchSemanticsNodes().isNotEmpty() }
        val consumer = fixture().copy(api = 3, extension = ExtensionSpec(imports = mapOf(p.id to p.signer!!)))
        fun readService(c: PluginPackage): Boolean {
            val input = com.google.gson.JsonObject()
            PluginExtensions.input(input, store, c, null)
            return input.getAsJsonObject("services").has(p.id)
        }
        assertTrue(readService(consumer))
        assertFalse(readService(consumer.copy(extension = ExtensionSpec(imports = mapOf(p.id to "0".repeat(64))))))
        store.toggle(p,false)
        assertFalse(readService(consumer))
        assertTrue(store.subscribed("game.started").isEmpty())
        store.remove(p)
        assertEquals("{}", store.shared(p))
        assertNull(store.exported(p))
    }

    @Test fun crashCommandOnlyReceivesRedactedSummary() {
        Assume.assumeTrue(System.getenv("ZPLUG_V2_TEST_PACKAGE") != null)
        val json = manifest.replace("\"api\":1", "\"api\":2")
            .replace("version.saves.actions", "crash.actions")
            .replace("worlds.read", "crash.read").replace("worlds.requestPlay", "instance.read")
        val p = fixture(json = json, script = """
            export function activate(api) {
              api.registerCommand("pick", async ctx => {
                let rejected = 0
                for (const fn of [ctx.instance.get, ctx.mods.list, ctx.worlds.list]) {
                  try { await fn() } catch { rejected++ }
                }
                const s = await ctx.crash.summary()
                if (rejected !== 3 || s.includes("example-secret") || !s.includes("OutOfMemoryError")) throw Error()
                ctx.ui.render([{type:"text", label:"已检查摘要"}])
              })
            }
        """.trimIndent())
        store.settings(developer = true)
        store.install(p)
        val service = Robolectric.buildService(PluginSandboxService::class.java).create().get()
        val intent = Intent(rule.activity, PluginSandboxService::class.java)
        Shadows.shadowOf(rule.activity.application).setComponentNameAndServiceForBindServiceForIntent(intent,
            ComponentName(rule.activity, PluginSandboxService::class.java), service.onBind(intent))
        rule.setContent { PclTheme {
            PluginActions(PluginScene(PluginSlot.CRASH, crash = "OutOfMemoryError --accessToken example-secret"))
        } }
        rule.waitUntil(5000) { rule.onAllNodesWithText("推荐存档").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("推荐存档").performClick()
        rule.waitUntil(10000) { rule.onAllNodesWithText("已检查摘要").fetchSemanticsNodes().isNotEmpty() || store.problem(p) != null }
        assertNull(store.problem(p))
    }

    @Test fun externalActionsNeedConsent() {
        val act = rule.activity
        val shadow = Shadows.shadowOf(act)
        rule.runOnIdle {
            val file = requireNotNull(OpenConfirmation.file(act,"测试",android.net.Uri.parse("content://test/a"),"demo.txt","text/plain") { fail() })
            assertNull(shadow.peekNextStartedActivity())
            file.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
            assertNull(shadow.peekNextStartedActivity())
            val link = requireNotNull(OpenConfirmation.link(act,"测试","bilibili://home"))
            assertNull(shadow.peekNextStartedActivity())
            repeat(2) { link.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick() }
            assertEquals("bilibili://home",shadow.nextStartedActivity.dataString)
            assertNull(shadow.peekNextStartedActivity())
            OpenConfirmation.link(act,"测试","https://example.org/")!!.cancel()
            assertNull(shadow.peekNextStartedActivity())
            var denied = false
            assertNull(OpenConfirmation.link(act,"测试","javascript:alert(1)") { denied = true })
            assertTrue(denied)
        }
    }
    @Test fun startupLinkRunsOnceForEachGameAndRespectsDisable() {
        val path = System.getenv("ZPLUG_BILI")
        Assume.assumeTrue(path != null)
        val pkg = File(requireNotNull(path)).inputStream().use(PluginPackages::read)
        assertNotNull(pkg.signer)
        store.install(pkg)
        val url = "https://www.bilibili.com/"
        assertEquals(url,store.startupPlugin()?.startLink)
        val act = rule.activity
        val shadow = Shadows.shadowOf(act)
        val controller = Robolectric.buildService(PluginSessionService::class.java).create()
        val service = controller.get()
        for (game in listOf("java","rust")) {
            val request = Intent(act, service.javaClass).setAction(game)
            val name = ComponentName(act,service.javaClass)
            val binder = service.onBind(request)
            Shadows.shadowOf(act.application).setComponentNameAndServiceForBindServiceForIntent(request,name,binder)
            val previous = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            val session = requireNotNull(PluginSession.attach(act,game,true))
            rule.waitUntil(5000) {
                Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                org.robolectric.shadows.ShadowDialog.getLatestDialog() !== previous
            }
            val prompt = org.robolectric.shadows.ShadowDialog.getLatestDialog() as PclMsgBox
            assertNull(shadow.peekNextStartedActivity())
            rule.runOnIdle { prompt.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick() }
            val target = shadow.nextStartedActivity
            assertEquals(Intent.ACTION_VIEW,target.action)
            assertEquals(url,target.dataString)
            session.onServiceConnected(name,binder)
            session.close()
            val restored = requireNotNull(PluginSession.attach(act,game,false))
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            restored.close()
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertNull(shadow.peekNextStartedActivity())
        }
        controller.destroy()
        store.settings(enabled=false)
        assertNull(store.startupPlugin()?.startLink)
        store.settings(enabled=true)
        store.toggle(pkg,false)
        assertNull(store.startupPlugin()?.startLink)
    }

    @Test fun webMenuOpensOnlyVerifiedPageForBothEditions() {
        val sample = System.getenv("ZPLUG_V4_TEST_PACKAGE")
        Assume.assumeTrue(sample != null)
        val pkg = File(requireNotNull(sample)).inputStream().use(PluginPackages::read)
        store.install(pkg)
        val service = Robolectric.buildService(PluginGameService::class.java).create().get()
        val intent = Intent(rule.activity, service.javaClass)
        val app = Shadows.shadowOf(rule.activity.application)
        app.setComponentNameAndServiceForBindServiceForIntent(intent,
            ComponentName(rule.activity, service.javaClass), service.onBind(intent))
        val edition = androidx.compose.runtime.mutableStateOf("java")
        rule.setContent { PclTheme { androidx.compose.runtime.key(edition.value) {
            PclPageScroll { GamePluginTools(edition.value) }
        } } }
        for (game in listOf("java", "rust")) {
            rule.runOnIdle { edition.value = game }
            val label = "种子地图 · 查看地图"
            rule.waitUntil(10000) { rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText(label).performScrollTo().performClick()
            val activity = Shadows.shadowOf(rule.activity)
            rule.waitUntil(5000) {
                Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                check(org.robolectric.shadows.ShadowToast.getTextOfLatestToast() == null) {
                    org.robolectric.shadows.ShadowToast.getTextOfLatestToast().toString()
                }
                activity.peekNextStartedActivity() != null
            }
            val launch = activity.nextStartedActivity
            assertEquals(PluginWebActivity::class.java.name, launch.component?.className)
            assertEquals(game, launch.getStringExtra("game"))
            assertEquals(pkg.webDigest(), launch.getStringExtra("hash"))
        }
        store.toggle(pkg, false)
        assertTrue(store.commands(PluginSlot.GAME).isEmpty())
    }

    @Test fun gameMenuUsesLauncherServiceAndSeparateEditionStorage() {
        val sample = System.getenv("ZPLUG_V2_TEST_PACKAGE")
        Assume.assumeTrue("Requires desktop JNI and demo package", sample != null)
        val p = File(requireNotNull(sample)).inputStream().use(PluginPackages::read)
        store.install(p)
        fun bind(service: android.app.Service) {
            val intent = Intent(rule.activity, service.javaClass)
            Shadows.shadowOf(rule.activity.application).setComponentNameAndServiceForBindServiceForIntent(intent,
                ComponentName(rule.activity, service.javaClass), service.onBind(intent)!!)
        }
        bind(Robolectric.buildService(PluginSandboxService::class.java).create().get())
        bind(Robolectric.buildService(PluginGameService::class.java).create().get())
        val edition = androidx.compose.runtime.mutableStateOf("java")
        rule.setContent { PclTheme { androidx.compose.runtime.key(edition.value) {
            PclPageScroll { GamePluginTools(edition.value) }
        } } }
        fun waitFor(label: String) {
            rule.waitUntil(10000) { rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() || store.problem(p) != null }
            assertNull(store.problem(p))
        }
        fun click(label: String) {
            waitFor(label)
            rule.onNodeWithText(label).performScrollTo().performClick()
        }
        click("实例助手 · 随手计数")
        waitFor("Java · 当前计数 0")
        click("加一")
        waitFor("Java · 当前计数 1")
        rule.runOnIdle { edition.value = "rust" }
        click("实例助手 · 随手计数")
        waitFor("Rust · 当前计数 0")
        assertEquals("""{"count":1}""", store.state(p, "@game-java"))
        assertEquals("""{"count":0}""", store.state(p, "@game-rust"))
    }

    @Test fun v2SettingsAndPanelWithQuickJs() {
        val sample = System.getenv("ZPLUG_V2_TEST_PACKAGE")
        Assume.assumeTrue("Requires desktop JNI test library and demo package", sample != null)
        val p = File(requireNotNull(sample)).inputStream().use(PluginPackages::read)
        store.install(p)
        val service = Robolectric.buildService(PluginSandboxService::class.java).create().get()
        val intent = Intent(rule.activity, PluginSandboxService::class.java)
        Shadows.shadowOf(rule.activity.application).setComponentNameAndServiceForBindServiceForIntent(intent,
            ComponentName(rule.activity, PluginSandboxService::class.java), service.onBind(intent))
        val home = File(rule.activity.cacheDir, "game2")
        val mods = File(home, "mods").apply { mkdirs() }
        listOf("iris.jar", "jade.jar.disabled", "readme.txt").forEach { File(mods, it).writeText("demo") }
        val scene = PluginScene(PluginSlot.MODS, UiProfile("p", "测试实例", "26.3", 1024), home)
        val manager = androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { PclTheme(uiScale = 1f) {
            if (manager.value) PclPageScroll { PluginManagerCard() } else PluginActions(scene)
        } }
        fun waitFor(label: String) {
            rule.waitUntil(10000) { rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() || store.problem(p) != null }
            assertNull(store.problem(p))
        }
        fun click(label: String) {
            waitFor(label)
            rule.onNodeWithText(label).performScrollTo().performClick()
        }
        click("插件设置")
        click("只显示已启用的模组")
        click("保存")
        rule.waitUntil(5000) { store.options(p)["enabledOnly"].asBoolean }
        rule.runOnIdle { manager.value = false }
        waitFor("筛选模组")
        rule.onNodeWithText("实例助手").assertDoesNotExist()
        rule.onNodeWithText("筛选模组").performClick()
        waitFor("匹配 1 / 2")
        click("只看已启用")
        click("应用筛选")
        waitFor("匹配 2 / 2")
        rule.onNodeWithText("已停用 · jade.jar").assertExists()
        assertTrue(store.options(p)["enabledOnly"].asBoolean)
        store.remove(p)
        assertFalse(store.options(p)["enabledOnly"].asBoolean)
    }

    @Test fun demoWithHostQuickJs() {
        val sample = System.getenv("ZPLUG_TEST_PACKAGE")
        Assume.assumeTrue("Requires desktop JNI test library and demo package", sample != null)
        val p = File(requireNotNull(sample)).inputStream().use(PluginPackages::read)
        store.install(p)
        val service = Robolectric.buildService(PluginSandboxService::class.java).create().get()
        val intent = Intent(rule.activity, PluginSandboxService::class.java)
        Shadows.shadowOf(rule.activity.application).setComponentNameAndServiceForBindServiceForIntent(intent,
            ComponentName(rule.activity, PluginSandboxService::class.java), service.onBind(intent))
        val home = File(rule.activity.cacheDir, "game")
        val world = File(home, "saves/Doğa evi/level.dat").apply { parentFile!!.mkdirs(); writeText("world") }
        val calls = mutableListOf<Pair<String,String>>()
        val actions = java.lang.reflect.Proxy.newProxyInstance(DeskActions::class.java.classLoader, arrayOf(DeskActions::class.java)) { proxy, method, args ->
            when (method.name) {
                "hashCode" -> 1
                "equals" -> proxy === args?.get(0)
                "launchWorld" -> { calls.add(args!![0].toString() to args[1].toString()); null }
                else -> null
            }
        } as DeskActions
        rule.setContent { PclTheme { SavePluginActions(UiProfile("profile", "测试", "26.3", 1024), home, actions, false) } }
        fun click(label: String) {
            rule.waitUntil(10000) { rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() || store.problem(p) != null }
            assertNull(store.problem(p))
            rule.onNodeWithText(label).performClick()
        }
        click("随机选存档")
        click("取消")
        assertTrue(calls.isEmpty())
        click("随机选存档")
        click("启动游戏")
        rule.waitUntil(5000) { calls.isNotEmpty() || store.problem(p) != null }
        assertEquals(listOf("profile" to "Doğa evi"), calls)
        assertTrue(store.state(p, "profile").contains(world.parentFile!!.name))
    }
}

