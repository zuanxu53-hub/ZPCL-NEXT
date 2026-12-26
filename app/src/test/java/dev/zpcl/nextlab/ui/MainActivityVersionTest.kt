package dev.zpcl.nextlab

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage

/** 走真实 MainActivity：首页 →「版本设置」，确认不会崩溃。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp-land")
class MainActivityVersionTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun openVersionSettingsFromHome() {
        rule.activity.getSharedPreferences("java_settings", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("first_extract_done", true).commit()
        val context = rule.activity.applicationContext
        val core = BundledComponents.components(context).first { it.id == "minecraft-core" }
        kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                BundledComponents.install(context, core)
            }
        }
        BundledComponents.markFirstRunDone(context)
        val store = LocalDeskStore(rule.activity)
        val p = UiProfile("p1", "1.20.1", "1.20.1", 2048)
        store.saveBook(ProfileBook().put(p).select("p1"))
        rule.activityRule.scenario.recreate()
        rule.mainClock.advanceTimeBy(1500)
        rule.onAllNodesWithText("版本设置")[0].performClick()
        rule.mainClock.advanceTimeBy(2500); rule.onRoot().captureToImage()
        rule.onRoot().captureToImage()
    }
}
