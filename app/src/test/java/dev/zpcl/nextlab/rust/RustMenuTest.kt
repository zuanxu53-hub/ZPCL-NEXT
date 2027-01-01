// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.ComponentName
import android.content.Intent
import dev.zpcl.nextlab.terracotta.TerracottaState
import androidx.activity.ComponentActivity
import androidx.core.view.drawToBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp-land")
class RustMenuTest {
    @get:org.junit.Rule val temp = org.junit.rules.TemporaryFolder()

    @get:org.junit.Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun bindRoomService() {
        val service = org.robolectric.Robolectric.buildService(GameLinkService::class.java).create().get()
        val intent = Intent(rule.activity, GameLinkService::class.java)
        org.robolectric.Shadows.shadowOf(rule.activity.application)
            .setComponentNameAndServiceForBindServiceForIntent(intent, ComponentName(rule.activity, GameLinkService::class.java),
                service.onBind(intent))
    }

    @Test fun restartPassesOnlyGameTargetAndProcessLifetime() {
        val lifetime = android.os.Binder()
        val source = Intent().putExtra(RustLaunchActivity.SERVER, "localhost")
            .putExtra(RustPlayer.ONLINE, true).putExtra(RustPlayer.NAME, "old")
        val restart = RustLaunchActivity.restartIntent(rule.activity, lifetime, source)
        assertSame(lifetime, restart.extras!!.getBinder(RustLaunchActivity.PREVIOUS_PROCESS))
        assertEquals("localhost", restart.getStringExtra(RustLaunchActivity.SERVER))
        assertFalse(restart.hasExtra(RustPlayer.ONLINE))
        assertFalse(restart.hasExtra(RustPlayer.NAME))
        source.putExtra(WorldQuickPlay.EXTRA, "My world")
        val world = RustLaunchActivity.restartIntent(rule.activity, lifetime, source)
        assertFalse(world.hasExtra(RustLaunchActivity.SERVER))
        assertEquals("My world", world.getStringExtra(WorldQuickPlay.EXTRA))
    }

    @Test fun hubSwitchesRequireAnEmptySidebarBelowAdvanced() {
        for (scale in listOf(.45f, .6f, .75f, 1f)) {
            val width = 640
            val height = 450
            val pixels = IntArray(width * height)
            val x = 310 - (305 * scale).toInt()
            val y = 11
            fun paint(left: Int, top: Int, right: Int, bottom: Int, color: Int) {
                for (j in y + (top * scale).toInt() until y + (bottom * scale).toInt()) {
                    for (i in x + (left * scale).toInt() until x + (right * scale).toInt()) pixels[j * width + i] = color
                }
            }
            paint(2, 2, 608, 47, 0x13111c)
            paint(14, 9, 44, 39, 0x392f56)
            paint(422, 11, 526, 37, 0x392f56)
            paint(534, 10, 596, 38, 0x1d192b)
            assertNull(StarlingHeader.detect(pixels, width, height))
            for (i in 52..174 step 8) paint(i, 10, i + 4, 20, 0xffffff)
            for (i in 550..577 step 7) paint(i, 19, i + 4, 29, 0xffffff)
            assertNull(StarlingHeader.detect(pixels, width, height))
            paint(2, 48, 148, 420, 0x0f0d16)
            paint(147, 48, 150, 420, 0x353040)
            paint(39, 220, 90, 233, 0xaba2be)
            paint(164, 72, 594, 148, 0x392f56)
            val slot = requireNotNull(StarlingHeader.detect(pixels, width, height)) { "scale=$scale" }
            assertTrue(slot.left > x && slot.right < x + 148 * scale)
            assertTrue(slot.top > y + 244 * scale && slot.bottom < y + 330 * scale)
            paint(40, 260, 90, 273, 0xffffff)
            assertNull(StarlingHeader.detect(pixels, width, height))
            paint(2, 250, 150, 420, 0x13111c)
            assertNull(StarlingHeader.detect(pixels, width, height))
        }
    }

    @Test fun nativeMenuHasReturnPathToZpcl() {
        val overlay = rule.runOnUiThread {
            val store = RustControlsStore(RustGame.home(rule.activity))
            store.save(mapOf(RustZpclLayout.HUB to true))
            store.prepareGameControls()
            RustGameOverlay(rule.activity) { "Log" }.also {
                it.attach(rule.activity.window.decorView)
                assertTrue(it.nativeMenu)
                assertTrue(it.backInEditor())
            }
        }
        rule.waitUntil(5000) { rule.onAllNodesWithText("键位方案").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Starling 原生键位").assertIsDisplayed()
        rule.onNodeWithText("Starling 原生菜单").performScrollTo().assertIsSelected()
        rule.onNodeWithText("ZPCL 菜单").performClick().assertIsSelected()
        rule.onNodeWithText("Starling 原生菜单").assertIsNotSelected()
        rule.onNodeWithText("ZPCL 键位 ·", substring = true).performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithText("ZPCL 菜单").assertIsSelected()
        rule.runOnUiThread { overlay.close() }
    }

    @Test fun roomSnapshotPreservesInvitationAndMembers() {
        val original = TerracottaState.parse("""{"index":5,"state":"host-ok","room":"ABC","profiles":[{"name":"Alex","kind":"HOST"}]}""")
        val snapshot = TerracottaState.parse(TerracottaState.gson.toJson(original))
        var copied = ""
        var left = false
        rule.setContent {
            dev.zpcl.nextlab.pcltheme.PclTheme {
                MenuGroup(snapshot.label) {
                    TerracottaRoomDetails(snapshot, true, { _, value -> copied = value }) { left = true }
                }
            }
        }
        rule.onNodeWithText("Alex").assertIsDisplayed()
        rule.onNodeWithText("房主").assertIsDisplayed()
        rule.onNodeWithText("复制邀请码").performClick()
        assertEquals("ABC", copied)
        rule.onNodeWithText("关闭房间").performClick()
        assertTrue(left)
    }

    @Config(qualifiers = "w860dp-h414dp-land-mdpi")
    @Test fun roomPromptRequestsConsentBeforeEnabling() {
        var returned = false
        PclLinkSwitch.set(rule.activity, false)
        rule.setContent {
            dev.zpcl.nextlab.pcltheme.PclTheme {
                GameLinkPrompt(RoomAction.HOST, "Alex") { returned = true }
            }
        }
        rule.onNodeWithText("启用陶瓦联机").assertIsDisplayed()
        rule.onNodeWithText("取消").performClick()
        rule.waitForIdle()
        assertFalse(PclLinkSwitch.read(rule.activity))
        assertTrue(returned)
    }

    @Test fun rustShowsRoomChoicesInlineAndPassesPlayerOnCreate() {
        bindRoomService()
        val overlay = rule.runOnUiThread {
            rule.activity.intent.putExtra(RustPlayer.NAME, "Alex")
            RustGameOverlay(rule.activity) { "Log" }.also { it.menu() }
        }
        rule.waitUntil(5000) { rule.onAllNodesWithText("陶瓦联机").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("陶瓦联机").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertNull(org.robolectric.Shadows.shadowOf(rule.activity).nextStartedActivity)
        rule.onNodeWithText("加入房间").assertIsDisplayed()
        rule.onNodeWithText("游戏概览").performClick()
        rule.onNodeWithText("显示日志").assertIsDisplayed()
        rule.onNodeWithText("创建房间").assertDoesNotExist()
        rule.onNodeWithText("陶瓦联机").performClick()
        rule.onNodeWithText("创建房间").assertIsDisplayed().performClick()
        rule.waitForIdle()
        val next = org.robolectric.Shadows.shadowOf(rule.activity).nextStartedActivity
        assertEquals("HOST", next.getStringExtra("action"))
        assertEquals(GameLinkActivity::class.java.name, next.component?.className)
        assertEquals("Alex", next.getStringExtra("player"))
        rule.runOnUiThread { overlay.close() }
    }

    @Test fun editKeepsGameResumedAndUsesTransparentCanvas() {
        val overlay = rule.runOnUiThread { RustGameOverlay(rule.activity) { "Log" }.also { it.menu() } }
        val menu = ShadowDialog.getLatestDialog()
        rule.waitUntil(5000) { rule.onAllNodesWithText("编辑 ZPCL 键位").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("编辑 ZPCL 键位").performClick()
        rule.waitForIdle()
        val editor = ShadowDialog.getLatestDialog()
        assertNotSame(menu, editor)
        rule.runOnUiThread {
            assertEquals(androidx.lifecycle.Lifecycle.State.RESUMED, rule.activity.lifecycle.currentState)
            val window = checkNotNull(editor.window)
            assertTrue(window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
            val content = window.findViewById<android.view.ViewGroup>(android.R.id.content)
            val canvas = (content.getChildAt(0) as android.view.ViewGroup).getChildAt(0)
            assertTrue((canvas as dev.zpcl.nextlab.controls.EditorView).gameBackdrop)
            assertTrue(overlay.backInEditor())
        }
        rule.waitForIdle()
        assertFalse(editor.isShowing)
        rule.runOnUiThread { overlay.close() }
    }

    @Test fun twoScrollableSidesAndDismissToGame() {
        val overlay = rule.runOnUiThread { RustGameOverlay(rule.activity) { "Log" }.also { it.menu() } }
        val menu = ShadowDialog.getLatestDialog()
        rule.waitUntil(5000) { rule.onAllNodesWithText("显示日志").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread {
            assertTrue(menu.window!!.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        }
        val left = rule.onNodeWithText("游戏菜单").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val right = rule.onNodeWithText("显示日志").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(left.right < right.left)
        assertEquals(2, rule.onAllNodes(hasScrollAction()).fetchSemanticsNodes().size)
        rule.onNodeWithText("编辑 ZPCL 键位").assertExists()
        rule.onNodeWithText("菜单与键位").performClick()
        rule.onNodeWithText("键位方案").assertIsDisplayed()
        rule.onNodeWithText("Starling 原生键位").assertIsNotSelected().performClick().assertIsSelected()
        rule.onNodeWithText("显示键盘按钮").assertDoesNotExist()
        rule.onNodeWithText("Starling 原生菜单").performScrollTo().performClick()
        rule.onNodeWithText("点 H 打开原生菜单", substring = true).assertExists()
        rule.onNodeWithText("ZPCL 图层").assertDoesNotExist()
        rule.onNodeWithText("全部显示").assertDoesNotExist()
        assertSame(menu, ShadowDialog.getLatestDialog())
        rule.onNodeWithText("返回游戏").performClick()
        rule.onNodeWithText("继续编辑").performClick()
        rule.onNodeWithText("撤销").performClick()
        rule.onNodeWithText("返回游戏").performClick()
        rule.waitForIdle()
        assertFalse(menu.isShowing)
        rule.runOnUiThread { overlay.close() }
    }

    @Config(qualifiers = "w640dp-h320dp-land")
    @Test fun smallScreenKeepsNavigationAndScrollableSettingsSeparate() {
        val overlay = rule.runOnUiThread { RustGameOverlay(rule.activity) { "Log" }.also { it.menu() } }
        rule.waitUntil(5000) { rule.onAllNodesWithText("显示日志").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("按键布局").performScrollTo().performClick()
        rule.onNodeWithText("盾牌").assertDoesNotExist()
        rule.onNodeWithText("菜单与键位").performScrollTo().performClick()
        rule.onNodeWithText("Starling 原生键位").performScrollTo().performClick()
        rule.onNodeWithText("Starling 原生菜单").assertIsNotSelected()
        rule.onNodeWithText("按键布局").performScrollTo().performClick()
        rule.onNodeWithText("盾牌").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("按键大小").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("返回游戏").assertIsDisplayed()
        rule.onNodeWithText("游戏菜单").assertIsDisplayed()
        rule.runOnUiThread { overlay.close() }
    }

    @Config(qualifiers = "w860dp-h414dp-land-mdpi")
    @Test fun landscapeActionsFitOnPhone() {
        rule.runOnUiThread {
            rule.activity.intent.putExtra(RustPlayer.NAME, "Alex")
            val home = RustGame.home(rule.activity)
            val skin = java.io.File(home, "skins/zpcl-offline.png")
            skin.parentFile!!.mkdirs()
            rule.activity.assets.open("pcl_skin_alex.png").use { input -> skin.outputStream().use { input.copyTo(it) } }
            java.io.File(home, "sunrise-player.txt").writeText("skin:zpcl-offline.png")
        }
        val overlay = rule.runOnUiThread { RustGameOverlay(rule.activity) { "Log" }.also { it.menu() } }
        rule.waitUntil(5000) { rule.onAllNodesWithText("显示日志").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Alex").assertIsDisplayed()
        rule.onNodeWithText("强制退出").assertIsDisplayed()
        rule.onNodeWithText("返回游戏").assertIsDisplayed()
        rule.onNodeWithText("保存").assertDoesNotExist()
        rule.waitUntil(5000) { rule.onAllNodesWithContentDescription("当前皮肤头像").fetchSemanticsNodes().isNotEmpty() }
        System.getenv("ZPCL_MENU_PREVIEW")?.let { path ->
            val image = rule.runOnUiThread { ShadowDialog.getLatestDialog().window!!.decorView.drawToBitmap() }
            java.io.File(path).outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        }
        rule.runOnUiThread { overlay.close() }
    }

    @Config(qualifiers = "w860dp-h414dp-land-mdpi")
    @Test fun javaOverviewAndControls() {
        bindRoomService()
        var copied = false
        var opened: RoomAction? = null
        rule.setContent {
            dev.zpcl.nextlab.pcltheme.PclTheme {
                val page = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
                GameMenu("Java 版", javaMenuSections, page.intValue, { page.intValue = it }, { 1f }, {}, {}) {
                    if (page.intValue == 0) JavaOverview(
                        InstalledInfo("26.3-Fabric 0.20.1", true, "26.3", "Fabric", "0.20.1"),
                        VersionIcon.AUTO, 2048, false, {}, { copied = true }, {}, {}
                    )
                    else if (page.intValue == 1) GameLinkSidebar { opened = it }
                    else MenuGroup { MenuToggle("显示屏幕控件", true) {} }
                }
            }
        }
        rule.onNodeWithText("强制退出").assertIsDisplayed()
        rule.onNodeWithText("复制日志").performClick()
        assertTrue(copied)
        rule.waitForIdle()
        System.getenv("ZPCL_JAVA_PREVIEW")?.let { path ->
            val image = rule.runOnUiThread { rule.activity.window.decorView.drawToBitmap() }
            java.io.File(path).outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        }
        rule.onNodeWithText("陶瓦联机").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertNull(opened)
        rule.onNodeWithText("创建房间").assertIsDisplayed()
        rule.onNodeWithText("返回游戏").assertIsDisplayed()
        System.getenv("ZPCL_LINK_PREVIEW")?.let { path ->
            val image = rule.runOnUiThread { rule.activity.window.decorView.drawToBitmap() }
            java.io.File(path).outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        }
        rule.onNodeWithText("加入房间").assertIsDisplayed().performClick()
        assertEquals(RoomAction.JOIN, opened)
        rule.onNodeWithText("控制与输入").performClick()
        rule.onNodeWithText("显示屏幕控件").assertIsDisplayed()
    }

    @Config(qualifiers = "w320dp-h640dp-port-mdpi")
    @Test fun narrowScreenKeepsIconNavigation() {
        val overlay = rule.runOnUiThread { RustGameOverlay(rule.activity) { "Log" }.also { it.menu() } }
        rule.waitUntil(5000) { rule.onAllNodesWithText("显示日志").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("菜单与键位").performClick()
        rule.onNodeWithText("键位方案").assertIsDisplayed()
        rule.onNodeWithContentDescription("返回游戏").assertIsDisplayed()
        rule.runOnUiThread { overlay.close() }
    }

    @Test fun savingScreenSettingDismissesWithoutRestartPrompt() {
        bindRoomService()
        val overlay = rule.runOnUiThread { RustGameOverlay(rule.activity) { "Log" }.also { it.menu() } }
        val menu = ShadowDialog.getLatestDialog()
        rule.waitUntil(5000) { rule.onAllNodesWithText("显示日志").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("振动与屏幕").performClick()
        rule.onNodeWithText("保持屏幕常亮").performClick()
        rule.onNodeWithText("已预览，保存后保留").assertExists()
        rule.onNodeWithText("陶瓦联机").performClick()
        rule.onNodeWithText("创建房间").assertIsDisplayed()
        rule.onNodeWithText("修改未保存").assertDoesNotExist()
        rule.onNodeWithText("振动与屏幕").performClick()
        rule.onNodeWithText("已预览，保存后保留").assertExists()
        rule.onNodeWithText("撤销").performClick()
        rule.onNodeWithText("保存").assertDoesNotExist()
        rule.onNodeWithText("保持屏幕常亮").performClick()
        rule.onNodeWithText("保存").performClick()
        rule.waitUntil(5000) {
            rule.waitForIdle()
            !menu.isShowing
        }
        val store = RustControlsStore(RustGame.home(rule.activity))
        assertTrue(store.liveSettings().keepAwake)
        assertFalse(store.hasPending())
        assertSame(menu, ShadowDialog.getLatestDialog())
        rule.runOnUiThread { overlay.close() }
    }

    @Test fun changesArePendingUntilAppliedByNextLaunch() {
        val dir = temp.newFolder()
        val store = RustControlsStore(dir)
        assertFalse(store.hasPending())
        store.save(mapOf("sensitivity" to 1.45))
        assertTrue(store.hasPending())
        assertEquals(1.45, store.snapshot().getDouble("sensitivity"), 0.001)
        store.applyBeforeLaunch()
        assertFalse(store.hasPending())
        assertEquals(1.45, store.snapshot().getDouble("sensitivity"), 0.001)
    }
}
