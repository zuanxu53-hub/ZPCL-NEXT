package dev.zpcl.nextlab

import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.zpcl.nextlab.pcltheme.PclTheme
import java.lang.reflect.Proxy
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage

/** 在 JVM 上真正组合版本选择 / 版本设置各页，任何组合期异常都会让测试失败。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp-land")
class VersionPagesRenderTest {
    @get:Rule val rule = createComposeRule()

    private val actions = Proxy.newProxyInstance(DeskActions::class.java.classLoader, arrayOf(DeskActions::class.java)) { proxy, method, args ->
        when (method.name) {
            "equals" -> proxy === args?.firstOrNull()
            "hashCode" -> System.identityHashCode(proxy)
            "toString" -> "TestDeskActions"
            else -> null
        }
    } as DeskActions

    private fun state(tab: Tab, memory: Int, installed: Boolean) = DeskState(
        tab = tab, profiles = listOf(UiProfile("p1", "测试版本", "1.20.1", memory)), activeId = "p1",
        uiScale = PclUiScale.Auto, homePanelOnRight = false, embeddedStatus = "", runtimeSummary = null, deviceAbi = "arm64-v8a",
        servers = emptyList(), localMode = true, displayName = "Steve", lastProbe = null, gameDir = "/tmp/mc",
        installed = if (installed) mapOf("1.20.1" to InstalledInfo("1.20.1", true, "1.20.1", "Fabric", "0.16.0")) else emptyMap(),
        editingId = "p1",
    )

    private fun walk(memory: Int, installed: Boolean) {
        rule.setContent {
            PclTheme {
                val holder = rememberSaveableStateHolder()
                PclShellBody(state(Tab.VERSION, memory, installed), actions, null, holder, {}, {}, Modifier)
            }
        }
        rule.mainClock.advanceTimeBy(1500)
        for (label in versionLabels) {
            rule.onAllNodesWithText(label)[0].performClick()
            rule.mainClock.advanceTimeBy(2500); rule.onRoot().captureToImage()
            if (label == "设置") rule.onAllNodesWithText("游戏内存")[0].assertExists()
            if (label == "概览") rule.onAllNodesWithText("个性化")[0].assertExists()
        }
    }

    @Test fun aboutShowsContributorsAndProjectsTogether() {
        rule.setContent { PclTheme { PclOtherContent(1, state(Tab.VERSION, 0, true), actions) } }
        rule.mainClock.advanceTimeBy(1500)
        for (old in listOf("引用项目", "OpenJDK")) {
            check(rule.onAllNodesWithText(old).fetchSemanticsNodes().isEmpty())
        }
        for (name in listOf("Plain Craft Launcher 2", "特别鸣谢", "龙腾猫跃", "PojavLauncher",
            "MobileGlues · MobileGL-Dev", "bangbang93", "赞助镜像源", "MC 百科", "z0z0r4",
            "Starling", "ZalithLauncher 2", "Terracotta 陶瓦联机")) {
            rule.onAllNodesWithText(name)[0].performScrollTo().assertExists()
        }
    }

    @Test fun versionPagesFollowMemory() = walk(0, true)
    @Test fun versionPagesCustomMemory() = walk(2048, true)
    @Test fun versionPagesNotInstalled() = walk(2048, false)
    @Config(qualifiers = "w780dp-h360dp-land-xxhdpi") @Test fun phoneLandscape() = walk(0, true)
    @Config(qualifiers = "w640dp-h300dp-land-xxhdpi") @Test fun smallPhone() = walk(2048, true)
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi") @Test fun phonePortrait() = walk(2048, true)
}
