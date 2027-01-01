package dev.zpcl.nextlab

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import dev.zpcl.nextlab.pcltheme.PclTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w976dp-h381dp-land")
class MicrosoftDeviceDialogTest {
    @get:Rule val rule = createComposeRule()

    @Test fun reopenAndCopyKeepTheSameCodeUntilCancelled() {
        val events = mutableListOf<String>()
        rule.setContent {
            PclTheme(uiScale = 1f) {
                MicrosoftDeviceDialog("DEMO1234", "https://www.microsoft.com/link", true,
                    onOpen = { events.add("open") }, onCopy = { events.add("copy") },
                    onCancel = { events.add("cancel") })
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithText("登录 Minecraft").assertIsDisplayed()
        System.getenv("ZPCL_LOGIN_PREVIEW")?.let { path ->
            val bitmap = rule.onNode(isDialog()).captureToImage().asAndroidBitmap()
            java.io.File(path).outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        rule.onNodeWithText("重新打开网页").performClick()
        rule.onNodeWithText("复制代码").performClick()
        rule.onNodeWithText("DEMO1234", substring = true).assertIsDisplayed()
        rule.onNodeWithText("取消").performClick()
        rule.runOnIdle { check(events == listOf("open", "copy", "cancel")) }
    }
}
