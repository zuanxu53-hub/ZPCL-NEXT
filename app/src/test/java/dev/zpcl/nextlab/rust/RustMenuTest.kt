// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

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

    @Test fun twoScrollableSidesAndDismissToGame() {
        val overlay = rule.runOnUiThread { RustGameOverlay(rule.activity) { "Log" }.also { it.menu() } }
        val menu = ShadowDialog.getLatestDialog()
        rule.waitUntil(5000) { rule.onAllNodesWithText("显示日志").fetchSemanticsNodes().isNotEmpty() }
        val left = rule.onNodeWithText("游戏菜单").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val right = rule.onNodeWithText("显示日志").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(left.right < right.left)
        assertEquals(2, rule.onAllNodes(hasScrollAction()).fetchSemanticsNodes().size)
        rule.onNodeWithText("编辑 ZPCL 键位").assertExists()
        rule.onNodeWithText("键位与画面").performClick()
        rule.onNodeWithText("键位方案").assertIsDisplayed()
        rule.onNodeWithText("使用 ZPCL 键位").performClick()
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
        rule.onNodeWithText("盾牌").performScrollTo().assertIsDisplayed()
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
        var copied = false
        rule.setContent {
            dev.zpcl.nextlab.pcltheme.PclTheme {
                val page = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
                GameMenu("Java 版", javaMenuSections, page.intValue, { page.intValue = it }, { 1f }, {}, {}) {
                    if (page.intValue == 0) JavaOverview(
                        InstalledInfo("26.3-Fabric 0.20.1", true, "26.3", "Fabric", "0.20.1"),
                        VersionIcon.AUTO, 2048, false, {}, { copied = true }, {}, {}
                    )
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
        rule.onNodeWithText("控制与输入").performClick()
        rule.onNodeWithText("显示屏幕控件").assertIsDisplayed()
    }

    @Config(qualifiers = "w320dp-h640dp-port-mdpi")
    @Test fun narrowScreenKeepsIconNavigation() {
        val overlay = rule.runOnUiThread { RustGameOverlay(rule.activity) { "Log" }.also { it.menu() } }
        rule.waitUntil(5000) { rule.onAllNodesWithText("显示日志").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("键位与画面").performClick()
        rule.onNodeWithText("键位方案").assertIsDisplayed()
        rule.onNodeWithContentDescription("返回游戏").assertIsDisplayed()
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
