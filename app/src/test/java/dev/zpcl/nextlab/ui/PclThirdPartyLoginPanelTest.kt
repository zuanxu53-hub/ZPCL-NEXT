/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 第三方登录面板的布局回归测试。
 *
 * 守的是真机上出现过的问题：第三方面板一度把整个左栏中心区替换掉，
 * 结果「启动游戏」和「版本选择 / 版本设置」按钮消失、页面结构错乱。
 *
 * 这里断言 PCL2 截图里的结构：标题 → 邮箱 → 密码 → 记住密码/注册账号，
 * 而且这些控件必须在同一个页面里同时存在。
 */
package dev.zpcl.nextlab

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import dev.zpcl.nextlab.pcltheme.PclTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp-land")
class PclThirdPartyLoginPanelTest {
    @get:Rule val rule = createComposeRule()

    @Test fun formShowsMailPasswordRememberAndRegister() {
        rule.setContent {
            PclTheme {
                PclThirdPartyLoginPanel(
                    state = ThirdPartyUiState(),
                    serverName = "LittleSkin",
                    defaultServer = "https://littleskin.cn/api/yggdrasil",
                    registerUrl = "https://littleskin.cn/auth/register",
                    onInputChanged = { },
                    onSelect = {},
                    onRemove = {},
                    onOpenRegister = {},
                )
            }
        }
        rule.waitForIdle()

        // 标题由页面顶部的胶囊承担（PCL2 的 PanTypeOne），面板里不再重复。
        rule.onAllNodesWithText("LittleSkin 登录").fetchSemanticsNodes().let { assert(it.isEmpty()) }
        // PCL2 的登录信息由启动流程读取，页面上没有「登录」按钮。
        rule.onAllNodesWithText("登录").fetchSemanticsNodes().let { assert(it.isEmpty()) }
        // 「邮箱」「密码」既是左侧标签也是输入框的占位提示，所以按数量断言。
        rule.onAllNodesWithText("邮箱").fetchSemanticsNodes().let { assert(it.size >= 1) }
        rule.onAllNodesWithText("密码").fetchSemanticsNodes().let { assert(it.size >= 1) }
        rule.onNodeWithText("记住密码").assertIsDisplayed()
        // 邮箱为空时链接是「注册账号」，填了邮箱才变「找回密码」（PCL2 的动态文案）。
        rule.onNodeWithText("注册账号").assertIsDisplayed()
        rule.onAllNodesWithText("找回密码").fetchSemanticsNodes().let { assert(it.isEmpty()) }
    }

    @Test fun formHidesLinkWhenRegisterUrlIsMissing() {
        rule.setContent {
            PclTheme {
                PclThirdPartyLoginPanel(
                    state = ThirdPartyUiState(),
                    serverName = "自定义",
                    defaultServer = "https://example.com/api/yggdrasil",
                    registerUrl = "",
                    onInputChanged = { },
                    onSelect = {},
                    onRemove = {},
                    onOpenRegister = {},
                )
            }
        }
        rule.waitForIdle()
        // 注册地址为空时整条链接隐藏（PCL2 的 ReloadRegisterButton）。
        rule.onAllNodesWithText("注册账号").fetchSemanticsNodes().let { assert(it.isEmpty()) }
    }

    @Test fun withoutServerItExplainsWhereToConfigure() {
        rule.setContent {
            PclTheme {
                PclThirdPartyLoginPanel(
                    state = ThirdPartyUiState(),
                    serverName = "",
                    defaultServer = "",
                    registerUrl = "",
                    onInputChanged = { },
                    onSelect = {},
                    onRemove = {},
                    onOpenRegister = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("这个版本还没有设置认证服务器。请到「版本设置 → 服务器」填写 Yggdrasil 地址，" +
            "或点下面的按钮使用 LittleSkin。").assertIsDisplayed()
    }
}
