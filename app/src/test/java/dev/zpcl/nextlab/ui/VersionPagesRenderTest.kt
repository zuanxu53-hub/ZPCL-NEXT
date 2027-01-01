package dev.zpcl.nextlab

import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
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

    @get:Rule val temp = org.junit.rules.TemporaryFolder()

    @Test fun toolboxRendersAndRefreshesEcho() {
        var reads = 0
        rule.setContent {
            PclTheme(uiScale = 1f) {
                PclPageScroll { ToolboxContent(state(Tab.VERSION, 0, true), actions) { "测试留言 " + (++reads) } }
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithText("测试留言 1").performClick()
        rule.onNodeWithText("测试留言 2").assertExists()
        rule.onNodeWithText("开始下载").assertExists()
        System.getenv("ZPCL_TOOLS_PREVIEW")?.let { path ->
            java.io.File(path).outputStream().use {
                rule.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    @Test fun cleanupExcludesWorldsAndChangedLogs() {
        val root = temp.newFolder().canonicalFile
        val now = System.currentTimeMillis()
        val files = listOf("versions/demo/logs/old.log.gz", "logs/latest.log", "saves/world/level.dat").map {
            java.io.File(root, it).apply {
                parentFile!!.mkdirs()
                writeText("original")
                setLastModified(now - java.util.concurrent.TimeUnit.DAYS.toMillis(8))
            }
        }
        val found = ToolboxFiles.scan(root, true, now).single()
        check(found.file == files.first())
        found.file.appendText("changed")
        check(!found.remove())
        check(files.all { it.exists() })
    }

    @Test fun javaSaveCoverFollowsIconAndRefresh() = checkSaveCovers(false)
    @Test fun rustSaveCoverFollowsIconAndRefresh() = checkSaveCovers(true)

    private fun checkSaveCovers(rust: Boolean) {
        val base = state(Tab.VERSION, 2048, true).copy(gameDir = temp.newFolder().path)
        val desk = if (rust) base.copy(profiles = listOf(base.profiles.first().copy(version = RustGame.VERSION))) else base
        val home = versionGameDir(org.robolectric.RuntimeEnvironment.getApplication(), desk, desk.profiles.first())
        fun world(name: String) = java.io.File(home, "saves/$name").apply {
            mkdirs()
            resolve("level.dat").writeText("test")
        }
        fun writeCover(file: java.io.File) {
            val image = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
            image.eraseColor(android.graphics.Color.BLUE)
            file.outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
        val icon = world("新世界").resolve("icon.png")
        writeCover(icon)
        val damaged = world("旧世界").resolve("icon.png").apply { writeText("invalid png") }
        world("未生成封面")
        val launches = mutableListOf<Pair<String, String>>()
        val saveActions = object : DeskActions by actions {
            override fun launchWorld(id: String, folder: String) { launches.add(id to folder) }
        }
        rule.setContent { PclTheme { PclVersionContent(2, desk, saveActions, Modifier) } }
        fun shown(name: String) = rule.onAllNodesWithContentDescription("存档封面：$name", useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()
        rule.waitUntil(5000) { shown("新世界") }
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithText("存档列表 (3)").assertExists()
        rule.onNodeWithText("旧世界").assertExists()
        rule.onNodeWithText("未生成封面").assertExists()
        check(!shown("旧世界") && !shown("未生成封面"))
        rule.onNodeWithText("新世界").performClick()
        rule.onNodeWithContentDescription("快捷进入 旧世界").performClick()
        rule.onNodeWithContentDescription("删除 未生成封面").performClick()
        check(launches == listOf("p1" to "新世界", "p1" to "旧世界"))
        if (rust) {
            val intent = RustLaunchActivity.intent(org.robolectric.RuntimeEnvironment.getApplication(), null, "example.org", "Doğa evi")
            check(intent.getStringExtra(WorldQuickPlay.EXTRA) == "Doğa evi")
            check(!intent.hasExtra(RustLaunchActivity.SERVER))
        }
        icon.writeText("invalid")
        writeCover(damaged)
        rule.onNodeWithText("刷新").performClick()
        rule.waitUntil(5000) { !shown("新世界") && shown("旧世界") }
    }

    @Test fun longPressSelectsWithoutDisablingAndBatchAppliesToBothMods() {
        val desk = state(Tab.VERSION, 2048, true).copy(gameDir = temp.newFolder().path)
        val home = versionGameDir(org.robolectric.RuntimeEnvironment.getApplication(), desk, desk.profiles.first())
        val mods = java.io.File(home, "mods").apply { mkdirs() }
        val jars = listOf("alpha.jar", "beta.jar").map { java.io.File(mods, it).apply { createNewFile() } }
        rule.setContent { PclTheme { PclVersionContent(4, desk, actions, Modifier) } }
        rule.waitUntil(5000) { rule.onAllNodesWithText("alpha.jar").fetchSemanticsNodes().isNotEmpty() }
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithText("已启用 (2)").performClick()
        rule.onNodeWithText("alpha.jar").performTouchInput { longClick() }
        rule.onNodeWithText("已选 1 / 2").assertExists()
        rule.onNodeWithText("beta.jar").performClick()
        rule.onNodeWithText("已选 2 / 2").assertExists()
        check(jars.all { it.exists() })
        rule.onNodeWithText("禁用").performClick()
        rule.waitUntil(5000) { jars.all { java.io.File(it.path + ".disabled").exists() } }
        rule.waitUntil(5000) { rule.onAllNodesWithText("已禁用 (2)").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("alpha.jar").assertDoesNotExist()
        rule.onNodeWithText("已禁用 (2)").performClick()
        rule.onNodeWithText("全选").performClick()
        rule.onNodeWithText("已选 2 / 2").assertExists()
        System.getenv("ZPCL_MOD_UI_PREVIEW")?.let { path ->
            rule.mainClock.advanceTimeBy(1000)
            val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
            java.io.File(path).outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        rule.onNodeWithText("取消选择").performClick()
        rule.onNodeWithText("已选 2 / 2").assertDoesNotExist()
    }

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
