// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import java.io.File
import dev.zpcl.nextlab.controls.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@org.robolectric.annotation.Config(sdk = [35])
@RunWith(RobolectricTestRunner::class)
class RustControlsStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun hidesNativeHubOnFreshInstall() {
        val dir = temp.newFolder()
        RustControlsStore(dir).applyBeforeLaunch()
        val touch = JSONObject(File(dir,"sunrise-touch.json").readText())
        assertFalse(touch.getBoolean("show_control_hub"))
        assertFalse(File(dir,"sunrise-graphics.txt").exists())
    }

    @Test fun mergeAfterGameExitPreservesLayoutAndOtherGraphics() {
        val dir = temp.newFolder()
        val touch = File(dir,"sunrise-touch.json")
        val graphics = File(dir,"sunrise-graphics.txt")
        val store = RustControlsStore(dir)
        graphics.writeText("graphicsApi:vulkan\nresolutionScale:100\n")
        store.save(mapOf("resolution_scale_percent" to 75, "sensitivity" to 1.25))
        store.save(mapOf("button_visibility" to JSONArray(List(14) { if (it == 5) 2 else 0 })))
        assertEquals(75,store.snapshot().getInt("resolution_scale_percent"))
        touch.writeText("""{"show_control_hub":true,"custom_buttons":[{"key":"jump"}],"sensitivity":1.0}""")
        store.applyBeforeLaunch()
        val result = JSONObject(touch.readText())
        assertFalse(result.getBoolean("show_control_hub"))
        assertEquals(1.25, result.getDouble("sensitivity"), 0.001)
        assertEquals("jump", result.getJSONArray("custom_buttons").getJSONObject(0).getString("key"))
        assertEquals(2, result.getJSONArray("button_visibility").getInt(5))
        assertEquals("graphicsApi:vulkan\nresolutionScale:75\n", graphics.readText())
        assertFalse(File(dir,"next-controls-pending.json").exists())
    }

    @Test fun bootConsoleAndRendererAreNotGameHandoff() {
        val file = temp.newFile()
        val log = RustStartupLog(file)
        file.writeText("Sunrise: loading screen shown after 1078 ms\nSunrise: world renderer ready after 2000 ms\n")
        log.poll()
        assertTrue(log.renderer)
        assertFalse(log.handoff)
        file.appendText("Sunrise: startup handoff 850 ms (renderer 800 ms, start_game 50 ms)\n")
        log.poll()
        assertTrue(log.handoff)
    }

    @Test fun switchToZpclAndBackPreservesNativeLayoutAndUserEdits() {
        val home = temp.newFolder()
        val store = RustControlsStore(home)
        val file = File(home, "sunrise-touch.json")
        file.writeText("""{"control_style":"mcpe","mode":"tap","custom_buttons":[{"key":"native"}],"preset_id":"my-profile"}""")
        store.save(mapOf(RustZpclLayout.USE to true))
        repeat(2) {
            store.applyBeforeLaunch(RustZpclLayout::useOverlay)
            val converted = JSONObject(file.readText())
            assertEquals("mcpe", converted.getString("control_style"))
            assertFalse(converted.has(RustZpclLayout.USE))
            assertTrue(store.usesOverlay())
            assertEquals(0, converted.getJSONArray("custom_buttons").length())
            assertTrue((0..13).all { converted.getJSONArray("button_visibility").getInt(it) == 2 })
            assertTrue(store.snapshot().getBoolean(RustZpclLayout.USE))
        }
        store.save(mapOf(RustZpclLayout.USE to false, "sensitivity" to 1.35))
        store.applyBeforeLaunch()
        val restored = JSONObject(file.readText())
        assertEquals("mcpe",restored.getString("control_style"))
        assertEquals("tap",restored.getString("mode"))
        assertEquals("my-profile",restored.getString("preset_id"))
        assertEquals("native",restored.getJSONArray("custom_buttons").getJSONObject(0).getString("key"))
        assertEquals(1.35,restored.getDouble("sensitivity"),0.001)
        assertFalse(restored.has("input_selection"))
    }

    @Test fun runtimeGroupButtonChangesTouchableAreaAndKeepsChineseLabel() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val layout = ControlLayout("图层")
        layout.hiddenGroups.add("战斗")
        layout.buttons.add(ControlButton(label="切换", action=ActionType.GROUP, target="战斗"))
        layout.buttons.add(ControlButton(label="战斗主键", action=ActionType.MOUSE, mouseButton=1, group="战斗", ox=90f))
        ControlStore.importJson(ctx, layout.toJson())
        val view = GameTouchControls(ctx)
        view.layout(0,0,1200,800)
        assertEquals(1, view.visibleButtonBounds().size)
        repeat(2) { index ->
            for (action in listOf(0,1)) {
                val e = android.view.MotionEvent.obtain(0L,1L,action,600f,400f,0)
                try { view.onTouchEvent(e) } finally { e.recycle() }
            }
            assertEquals(2-index, view.visibleButtonBounds().size)
        }
        assertEquals("战斗主键",ControlStore.load(ctx).buttons.last().label)
    }

    @Test fun offlineUsesSamePlayerNameAndClearsStaleSelection() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val home = temp.newFolder()
        val profile = File(home, "accounts/accounts.json")
        profile.parentFile!!.mkdirs()
        profile.writeText("""{"selected":"old","offline_selected":"Old","offline":["Old"],"accounts":[]}""")
        LocalDeskStore(ctx).apply { localMode = true; displayName = "Test Player" }
        RustPlayer.session(ctx).writeText("obsolete")
        assertEquals(GameActivity.playerName("Test Player"), RustPlayer.prepare(ctx,home))
        assertFalse(RustPlayer.session(ctx).exists())
        val saved = JSONObject(profile.readText())
        assertFalse(saved.has("selected"))
        assertEquals("Test_Player",saved.getString("offline_selected"))
        assertTrue(File(home,"sunrise-player.txt").readLines().contains("name:Test_Player"))
        assertEquals("Old",saved.getJSONArray("offline").getString(0))
    }

    @Test fun titleAndWardrobeFollowLauncherAndPreserveOtherProfiles() {
        val home = temp.newFolder()
        val player = File(home,"sunrise-player.txt")
        player.writeText("name:Player49345\nchosen:false\nskin:old.png\ncustom:keep\n")
        val skins = File(home,"sunrise-skins.json")
        skins.writeText("""{"other":{"skin":"other.png"},"":{"cape":"hidden"}}""")
        RustPlayer.syncAppearance(home,"Alex","","zpcl-test.png",true)
        val lines = player.readLines()
        assertEquals(listOf("name:Alex"),lines.filter { it.startsWith("name:") })
        assertTrue(lines.containsAll(listOf("custom:keep","chosen:true","skin:zpcl-test.png","model:slim")))
        RustPlayer.syncAppearance(home,"小明","offline:小明","zpcl-offline.png",false)
        val saved = JSONObject(skins.readText())
        assertEquals("hidden",saved.getJSONObject("").getString("cape"))
        assertEquals("slim",saved.getJSONObject("").getJSONObject("wardrobe").getString("model"))
        assertEquals("other.png",saved.getJSONObject("other").getString("skin"))
        assertEquals("zpcl-offline.png",saved.getJSONObject("offline:小明").getJSONObject("wardrobe").getString("skin"))
    }

    @Test fun minecraftSessionHasNoRefreshCredential() {
        val data = RustPlayer.sessionData(MicrosoftAccount("id","Alex","a".repeat(32),"test-access",
            "test-refresh",Long.MAX_VALUE,"123",SkinModel.WIDE))
        assertEquals("Alex", data.getString("name"))
        assertEquals("msa", data.getString("user_type"))
        assertEquals("a".repeat(32),data.getString("uuid"))
        assertEquals("test-access",data.getString("access_token"))
        assertFalse(data.toString().contains("test-refresh"))
    }

    @Test fun nativeInputIsEnabledOnlyForZpclAndRespectsOtherFlags() {
        val home = temp.newFolder()
        val args = File(home, "sunrise-args.txt")
        args.writeText("--fullscreen")
        repeat(2) { RustGameInput.configure(home,true) }
        assertEquals(1,args.readLines().count { it == "--control-socket" })
        RustGameInput.configure(home,false)
        assertEquals("--fullscreen", args.readText().trim())
        assertEquals("w", RustGameInput.keyName(26))
        assertEquals("shift", RustGameInput.keyName(225))
    }

    @Test fun rustProfileIsDiscoveredOnceAndSelectedOnlyOnRequest() {
        val java = UiProfile("java",RustGame.DISPLAY_NAME,"26.3",2048)
        val found = ProfileBook().put(java).withRust(false).withRust(false)
        assertEquals(2,found.profiles.size)
        assertEquals(java,found.active)
        val installed = found.withRust(true)
        assertEquals(RustGame.VERSION,installed.active!!.version)
        assertNotEquals(java.name,installed.active!!.name)
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = LocalDeskStore(context)
        store.saveBook(installed)
        assertEquals(installed,store.loadBook())
    }

    @Test fun bmclSelectedForAllVanillaInputsWithOfficialFallback() {
        for (url in listOf("https://piston-meta.mojang.com/v1/packages/x/26.3.json",
            "https://piston-data.mojang.com/v1/objects/x/client.jar",
            "https://piston-data.mojang.com/v1/objects/x/server.jar",
            "https://libraries.minecraft.net/com/example/a.jar",
            "https://resources.download.minecraft.net/ab/abc")) {
            val candidates = DownloadMirror.candidates(url,DownloadSource.Mirror)
            assertTrue(candidates.first().startsWith("https://bmclapi2.bangbang93.com/"))
            assertEquals(url,candidates.last())
            assertEquals(url,DownloadMirror.candidates(url, DownloadSource.Official).first())
        }
    }

    @Test fun obsoleteLayerOverridesAreIgnoredEvenWhenPending() {
        val dir = temp.newFolder()
        val store = RustControlsStore(dir)
        val key = "next_zpcl_layers"
        val overrides = JSONObject().put("a", JSONObject().put("",false).put("战斗",true))
        File(dir,"next-zpcl-layers.json").writeText(overrides.toString())
        store.save(mapOf(RustZpclLayout.USE to true, key to overrides))
        repeat(2) {
            assertFalse(store.snapshot().has(key))
            store.applyBeforeLaunch {
                assertFalse(it.has(key))
                RustZpclLayout.useOverlay(it)
            }
            assertFalse(JSONObject(File(dir,"sunrise-touch.json").readText()).has(key))
        }
        assertFalse(store.hasPending())
        val layout = ControlLayout()
        layout.buttons.add(ControlButton(label="跳跃", scancode=44))
        assertTrue(RustZpclLayout.hasBinding(layout))
        layout.hiddenGroups.add("")
        assertFalse(RustZpclLayout.hasBinding(layout))
    }

    @Test fun repeatedRustLaunchIgnoresRuntimeFilesButRequiresCurrentOutputVersion() = kotlinx.coroutines.runBlocking {
        val home = temp.newFolder()
        val root = File(home, "resources")
        fun put(path: String, data: String) = File(root, path).apply { parentFile!!.mkdirs(); writeText(data) }
        val stamp = put("sunrise-prepare.json", """{"output_version":9}""")
        put("sunrise-resources.json", "{}")
        put("assets/minecraft/sounds.json", "{}")
        RustIntegrity.record(home)
        val index = RustIntegrity.index(home).readBytes()
        repeat(3) {
            stamp.writeText("""{"output_version":9,"time":$it}""")
            put("assets/generated/cache-$it", "cached")
            assertFalse(RustIntegrity.needsRepair(home))
            assertTrue(index.contentEquals(RustIntegrity.index(home).readBytes()))
        }
        stamp.writeText("""{"output_version":8}""")
        assertTrue(RustIntegrity.needsRepair(home))
    }

    @Test fun legacyRustDigestMigratesOnlyAfterVerification() = kotlinx.coroutines.runBlocking {
        val home = temp.newFolder()
        val root = File(home, "resources")
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        for ((path, data) in listOf("assets/minecraft/sounds.json" to "{}",
            "sunrise-prepare.json" to """{"output_version":9}""", "sunrise-resources.json" to "{}")) {
            File(root, path).apply { parentFile!!.mkdirs(); writeText(data) }
            digest.update(path.toByteArray())
            digest.update(0.toByte())
            digest.update(data.length.toString().toByteArray())
            digest.update(0.toByte())
            digest.update(data.toByteArray())
        }
        val index = RustIntegrity.index(home)
        index.writeBytes(ByteArray(32))
        assertTrue(RustIntegrity.needsRepair(home))
        index.writeBytes(digest.digest())
        assertFalse(RustIntegrity.needsRepair(home))
        assertTrue(index.length() > 32)
        index.writeBytes(index.readBytes().dropLast(1).toByteArray())
        assertTrue(RustIntegrity.needsRepair(home))
    }

    @Test fun generatedResourcesDetectDeletionAndSameSizeCorruption() = kotlinx.coroutines.runBlocking {
        val home = temp.newFolder()
        val root = File(home,"resources")
        fun put(path: String, data: String) = File(root,path).apply { parentFile!!.mkdirs(); writeText(data) }
        assertTrue(RustIntegrity.needsRepair(home))
        put("sunrise-prepare.json","""{"output_version":9}""")
        put("sunrise-resources.json","{}")
        put("assets/minecraft/sounds.json","{}")
        val art = put("assets/test.png","abcd")
        assertFalse(RustIntegrity.needsRepair(home))
        RustGame.readyMarker(home).writeText("26.3")
        put("assets/minecraft/textures/gui/bedrock/test.png","separate")
        assertFalse(RustIntegrity.needsRepair(home))
        art.writeText("efgh")
        assertTrue(RustIntegrity.needsRepair(home))
        art.delete()
        assertTrue(RustIntegrity.needsRepair(home))
        RustGame.scheduleGeneration(home, invalidDigest = true)
        assertFalse(RustIntegrity.index(home).exists())
        assertFalse(RustGame.ready(home))
    }
}
