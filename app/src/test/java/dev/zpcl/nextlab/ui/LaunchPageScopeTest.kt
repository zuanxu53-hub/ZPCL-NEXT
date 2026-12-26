/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 启动进度页只属于「启动」标签页。
 *
 * 真机上出现过：启动中切到「下载」页，左栏仍然显示「正在启动游戏 / 当前步骤 / 取消」，
 * 把下载页自己的分类列表挤没了。PCL2 里 PanLaunching 是 PageLaunchLeft 内部的状态面板，
 * 离开启动页就不该出现。
 *
 * 这里直接渲染 PclShellBody 并注入 launching 状态，不依赖真实登录（Robolectric 没有网络）。
 */
package dev.zpcl.nextlab

import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import dev.zpcl.nextlab.pcltheme.PclTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp-land")
class LaunchPageScopeTest {
    @get:Rule val rule = createComposeRule()

    /** 与 VersionPagesRenderTest 同一个做法：空实现的 DeskActions，只关心渲染。 */
    private val actions = java.lang.reflect.Proxy.newProxyInstance(
        DeskActions::class.java.classLoader, arrayOf(DeskActions::class.java)
    ) { proxy, method, args ->
        when (method.name) {
            "equals" -> proxy === args?.firstOrNull()
            "hashCode" -> System.identityHashCode(proxy)
            "toString" -> "ScopeTestActions"
            else -> null
        }
    } as DeskActions

    private val progress = LaunchProgress(phase = LaunchPhase.FILES, detail = "检查游戏完整性",
        step = 1, totalSteps = 3)

    private fun render(tab: Tab) {
        val state = DeskState(
            tab = tab,
            profiles = listOf(UiProfile("p1", "测试版本", "1.20.1", 2048)),
            activeId = "p1",
            uiScale = PclUiScale.Auto,
            homePanelOnRight = false,
            embeddedStatus = "",
            runtimeSummary = null,
            deviceAbi = "arm64-v8a",
            servers = emptyList(),
            localMode = false,
            displayName = "Steve",
            lastProbe = null,
            gameDir = "/tmp/mc",
            installed = mapOf("1.20.1" to InstalledInfo("1.20.1", true, "1.20.1", "Fabric", "0.16.0")),
        )
        rule.setContent {
            PclTheme {
                val holder = rememberSaveableStateHolder()
                PclShellBody(
                    state = state,
                    actions = actions,
                    downloadDetail = null,
                    downloadState = holder,
                    onOpenDownload = {},
                    onCloseVanilla = {},
                    launching = progress,
                    launchingName = "1.20.1",
                    launchingAccount = "LittleSkin",
                    onCancelLaunch = {},
                )
            }
        }
        rule.waitForIdle()
    }

    /** 下载页：进度面板绝不能出现。 */
    @Test fun launchingPanelDoesNotLeakIntoDownloadTab() {
        render(Tab.DOWNLOAD)
        rule.onAllNodesWithText("当前步骤").fetchSemanticsNodes().let {
            assertTrue("下载页左栏不应显示启动进度页的「当前步骤」，实际节点数=${it.size}", it.isEmpty())
        }
        rule.onAllNodesWithText("正在启动游戏").fetchSemanticsNodes().let {
            assertTrue("下载页左栏不应显示「正在启动游戏」，实际节点数=${it.size}", it.isEmpty())
        }
    }
}
