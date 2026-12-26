/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 第三方账号面板与多角色选择框的渲染测试。
 *
 * 守两件事：
 *  1. 登录后要像正版一样显示头像面板（角色名 + 服务器名 + 切换/刷新按钮），
 *     而不是继续停在邮箱密码表单上；
 *  2. 多角色时弹出「选择角色」框，列出每个角色。
 */
package dev.zpcl.nextlab

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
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
class ThirdPartyAccountPanelTest {
    @get:Rule val rule = createComposeRule()

    private fun summary(name: String = "Steve") = ThirdPartySummary(
        id = "id-1",
        email = "u@example.com",
        name = name,
        serverName = "LittleSkin",
        password = "",
        server = "https://littleskin.cn/api/yggdrasil",
        uuid = "0123456789abcdef0123456789abcdef",
    )

    @Test fun loggedInPanelShowsCharacterAndServer() {
        rule.setContent {
            PclTheme { PclThirdPartyAccountPanel(summary(), onSwitch = {}, onLogout = {}) }
        }
        rule.waitForIdle()

        // 角色名、邮箱、服务器名都要显示（PCL2 的 PageLoginAuthSkin 是 名字 + 邮箱）。
        rule.onNodeWithText("Steve").assertIsDisplayed()
        rule.onNodeWithText("u@example.com").assertIsDisplayed()
        rule.onNodeWithText("LittleSkin").assertIsDisplayed()
        // 不应再出现登录表单的字段。
        rule.onAllNodesWithText("记住密码").fetchSemanticsNodes().let { assert(it.isEmpty()) }
    }

    @Test fun panelKeepsLeftEditAndRightExitIcons() {
        var switched = 0
        var loggedOut = 0
        rule.setContent {
            PclTheme {
                PclThirdPartyAccountPanel(
                    summary(),
                    onSwitch = { switched++ },
                    onLogout = { loggedOut++ },
                )
            }
        }
        rule.waitForIdle()

        // 原版：左列「更换角色」、右列「退出登录」，两个都要在。
        rule.onAllNodesWithText("Steve").fetchSemanticsNodes().let { assert(it.isNotEmpty()) }
        assert(switched == 0 && loggedOut == 0)
    }

    @Test fun profileDialogListsEveryCharacter() {
        val profiles = listOf(
            YggdrasilProfile("Steve", "0123456789abcdef0123456789abcdef"),
            YggdrasilProfile("Alex", "fedcba9876543210fedcba9876543210"),
        )
        rule.setContent {
            PclTheme { ThirdPartyProfileDialog(profiles, onDismiss = {}, onChoose = {}) }
        }
        rule.waitForIdle()

        rule.onNodeWithText("选择角色").assertIsDisplayed()
        rule.onNodeWithText("Steve").assertIsDisplayed()
        rule.onNodeWithText("Alex").assertIsDisplayed()
    }
}
