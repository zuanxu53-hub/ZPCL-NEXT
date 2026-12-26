/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * AI 设置卡片的渲染测试：在 JVM 上真正组合界面，确保「选自定义 → 出现输入框」这条路径真的会重绘。
 *
 * 这里守的是真机上出过的 bug：直接读伴生对象快照时，切换通道后不触发重组，
 * 表现是「点了没反应」——下面的端点/模型/密钥输入框根本不出现。
 */
package dev.zpcl.nextlab

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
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
class AiSettingsCardTest {
    @get:Rule val rule = createComposeRule()

    @Test fun selectingCustomRevealsEndpointFields() {
        rule.setContent { PclTheme { AiSettingsCard() } }
        rule.waitForIdle()

        // 初始为自动选择：不该看到自定义端点字段。
        rule.onAllNodesWithText("端点地址").fetchSemanticsNodes().let { assert(it.isEmpty()) }

        // 打开下拉并选中「自定义 OpenAI 兼容端点」。
        rule.onAllNodesWithText("服务通道")[0].assertIsDisplayed()
        rule.onAllNodesWithText("自动选择（推荐）")[0].performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("自定义 OpenAI 兼容端点")[0].performClick()
        rule.waitForIdle()

        // 关键断言：三个输入框必须出现。
        rule.onNodeWithText("端点地址").assertIsDisplayed()
        rule.onNodeWithText("模型名称").assertIsDisplayed()
        rule.onNodeWithText("API 密钥").assertIsDisplayed()
        rule.onNodeWithText("填好端点地址后才能使用自定义通道。").assertIsDisplayed()
    }
}
