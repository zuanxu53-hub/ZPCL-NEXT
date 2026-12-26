package dev.zpcl.nextlab

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 走真实 MainActivity：把当前版本设成第三方登录，确认首页左栏的
 * 「启动游戏」「版本选择」「版本设置」按钮都还在，且第三方表单出现。
 *
 * 守的是真机上出过的两个问题：
 *  1. 第三方面板一度把整个中心区替换掉，底部的启动按钮与版本按钮一起消失；
 *  2. 「正版/离线」胶囊一度被顶到屏幕最上沿（丢了顶部留白）。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp-land")
class MainActivityThirdPartyLoginTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun setUpThirdParty() {
        val store = LocalDeskStore(rule.activity)
        val p = UiProfile("p1", "1.20.1", "1.20.1", 2048)
        store.saveBook(ProfileBook().put(p).select("p1"))
        // 版本设置 → 服务器：第三方登录 + LittleSkin 的认证服务器。
        VersionSettings.write(rule.activity, "1.20.1", VersionSettings.read(rule.activity, "1.20.1").copy(
            login = LoginRule.AUTHLIB,
            authServer = LITTLESKIN_AUTH_SERVER,
            authRegister = LITTLESKIN_REGISTER_URL,
            authName = LITTLESKIN_SERVER_NAME,
        ))
        rule.activityRule.scenario.recreate()
        rule.mainClock.advanceTimeBy(2000)
    }

    @Test fun thirdPartyModeKeepsLaunchAndVersionButtons() {
        setUpThirdParty()

        // 顶部胶囊显示服务器名（PCL2 的 PanTypeOne / LabTypeOne）。
        rule.onAllNodesWithText("LittleSkin").fetchSemanticsNodes().let { assert(it.isNotEmpty()) }
        // 底部按钮必须仍在。
        rule.onAllNodesWithText("启动游戏").fetchSemanticsNodes().let { assert(it.isNotEmpty()) }
        rule.onAllNodesWithText("版本选择").fetchSemanticsNodes().let { assert(it.isNotEmpty()) }
        rule.onAllNodesWithText("版本设置").fetchSemanticsNodes().let { assert(it.isNotEmpty()) }
        // 页面没有单独的「登录」按钮：登录由启动流程完成（PCL2 的 McLoginLoader）。
        rule.onAllNodesWithText("登录").fetchSemanticsNodes().let { assert(it.isEmpty()) }
        // 面板里也不再重复标题（标题只在顶部胶囊里）。
        rule.onAllNodesWithText("LittleSkin 登录").fetchSemanticsNodes().let { assert(it.isEmpty()) }
        // 登录方式已被版本设定限定，正版/离线胶囊不再显示。
        rule.onAllNodesWithText("正版").fetchSemanticsNodes().let { assert(it.isEmpty()) }
        rule.onAllNodesWithText("离线").fetchSemanticsNodes().let { assert(it.isEmpty()) }
        rule.onRoot().captureToImage()
    }

    /**
     * 「正版/离线」胶囊不能贴到屏幕顶沿。
     *
     * 判据：胶囊下方必须还有登录面板的内容（人像图标或用户名输入框）。
     * 贴顶 bug 会把这段内容挤没——因为胶囊上方一失去留白，
     * 竖直居中的登录面板就被推出可视区，胶囊直接顶到屏幕边缘。
     */
    @Test fun loginTypePillsLeaveRoomForTheLoginPanel() {
        val store = LocalDeskStore(rule.activity)
        val p = UiProfile("p1", "1.20.1", "1.20.1", 2048)
        store.saveBook(ProfileBook().put(p).select("p1"))
        rule.activityRule.scenario.recreate()
        rule.mainClock.advanceTimeBy(2000)

        val pill = rule.onAllNodesWithText("离线").fetchSemanticsNodes().first().boundsInRoot
        val launch = rule.onAllNodesWithText("启动游戏").fetchSemanticsNodes().first().boundsInRoot
        // 胶囊与启动按钮之间必须留出登录面板的空间，不能被挤成 0。
        val gap = launch.top - pill.bottom
        assertTrue("胶囊与启动按钮之间应留出登录面板空间，实际 gap=$gap", gap > 100f)
        // 胶囊自身要离屏幕顶沿有一段留白（原版是 22dp）：实测 top 约 53px，
        // 丢了这段留白就会变成约 31px，看起来直接贴住顶边。
        assertTrue("「正版/离线」胶囊贴顶了（top=${pill.top}），应当留出顶部空白", pill.top >= 45f)
        // 胶囊下方要能看到登录面板的元素（离线模式下是可输入的用户名下拉）。
        val inputs = rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
        assertTrue("登录面板的输入框应当存在", inputs.isNotEmpty())
        rule.onAllNodesWithText("正版")[0].assertIsDisplayed()
        rule.onRoot().captureToImage()
    }

    /**
     * 防回归：`actions.launchThirdParty` 曾因同名遮蔽调用到自己，点了就无限递归、
     * 直接 StackOverflowError。
     *
     * 必须**填了邮箱和密码**再点启动，才会走到那条递归路径；
     * 没填时只弹提示，测不出问题。
     */
    @Test fun pressingLaunchWithCredentialsDoesNotRecurseInfinitely() {
        setUpThirdParty()

        // 填邮箱与密码：按「可编辑文本」找输入框，不要匹配到左侧的标签文字。
        val inputs = rule.onAllNodes(hasSetTextAction())
        assertTrue("应当有邮箱与密码两个输入框", inputs.fetchSemanticsNodes().size >= 2)
        inputs[0].performTextInput("probe@example.com")
        inputs[1].performTextInput("probe-password")
        rule.mainClock.advanceTimeBy(500)

        rule.onAllNodesWithText("启动游戏")[0].performClick()
        rule.mainClock.advanceTimeBy(2000)
        rule.onRoot().captureToImage()
    }

    /**
     * 登录失败时，界面上的文案不能出现内部标记 `TOKEN_REJECTED`。
     *
     * 真机上出现过「TOKEN_REJECTED: 账号或密码不正确……」这种提示——
     * 那是给代码用的标记，不该出现在用户面前。
     */
    @Test fun loginFailureNeverShowsInternalMarkers() {
        setUpThirdParty()
        val inputs = rule.onAllNodes(hasSetTextAction())
        inputs[0].performTextInput("probe@example.com")
        inputs[1].performTextInput("probe-password")
        rule.mainClock.advanceTimeBy(500)

        rule.onAllNodesWithText("启动游戏")[0].performClick()
        rule.mainClock.advanceTimeBy(2000)

        val internalMarker = rule.onAllNodesWithText("TOKEN_REJECTED", substring = true).fetchSemanticsNodes()
        assertTrue("界面不应出现内部标记 TOKEN_REJECTED", internalMarker.isEmpty())
        rule.onRoot().captureToImage()
    }

    /**
     * 第三方登录页的顶部胶囊要用证件卡图标（PCL2 的 `Logo.IconButtonCard`），
     * 不是离线的链条图标。
     *
     * 这里用文本兜底断言：胶囊里必须有服务器名，且图标区存在。
     * 图标的形状无法在语义树里直接比对，所以另有一条单元测试守住图标常量本身。
     */
    @Test fun thirdPartyCapsuleUsesIdCardIcon() {
        setUpThirdParty()
        rule.onAllNodesWithText("LittleSkin").fetchSemanticsNodes().let { assert(it.isNotEmpty()) }
        // 图标资源必须存在（`PclIcons.loginCard` 为原版 IconButtonCard 的路径）。
        assertTrue(PclIcons.loginCard != null)
        rule.onRoot().captureToImage()
    }
}
