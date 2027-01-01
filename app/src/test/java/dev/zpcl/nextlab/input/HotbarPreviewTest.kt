package dev.zpcl.nextlab

import androidx.activity.ComponentActivity
import androidx.core.view.drawToBitmap
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import dev.zpcl.nextlab.pcltheme.PclTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w860dp-h414dp-land-mdpi")
class HotbarPreviewTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @Test fun previewUsesGameCoordinatesAndFollowsSlider() {
        rule.setContent {
            PclTheme {
                var s by remember { mutableStateOf(HotbarSettings(custom=true)) }
                GameMenu("Java 版",javaMenuSections,2,{}, {1f},{},{},
                    hotbarBounds={ settings,w,h -> settings.bounds(w,h,intArrayOf(w,h),1) }) {
                    MenuGroup("快捷栏") { HotbarFields(s) { s = it } }
                }
            }
        }
        val overlay = rule.onNodeWithContentDescription("快捷栏触控范围")
        overlay.assertDoesNotExist()
        rule.onNodeWithText("预览触控范围").performScrollTo().performClick()
        overlay.assertIsDisplayed()
        rule.onNodeWithText("430 × 41 px",substring=true).assertIsDisplayed()
        rule.onNodeWithContentDescription("快捷栏宽度").performSemanticsAction(SemanticsActions.SetProgress) { it(720f) }
        rule.onNodeWithText("619 × 41 px",substring=true).assertIsDisplayed()
        val image = rule.runOnUiThread { rule.activity.window.decorView.drawToBitmap() }
        val pixel = image.getPixel(image.width/2,image.height-12)
        org.junit.Assert.assertTrue(android.graphics.Color.blue(pixel) > android.graphics.Color.red(pixel)+30)
        // The former slot dividers must blend into the surrounding fill.
        for (i in 1..8) {
            val x = (image.width - 619) / 2 + 619 * i / 9
            val y = image.height - 12
            for (dx in -1..1) {
                val color = image.getPixel(x+dx,y)
                val adjacent = image.getPixel(x+5,y)
                org.junit.Assert.assertTrue(kotlin.math.abs(android.graphics.Color.red(color) -
                    android.graphics.Color.red(adjacent)) < 30)
            }
        }
        System.getenv("HOTBAR_PREVIEW")?.let { path ->
            java.io.File(path).outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        }
        rule.mainClock.advanceTimeBy(2000)
        overlay.assertDoesNotExist()
        rule.onNodeWithContentDescription("快捷栏宽度").performScrollTo().performTouchInput {
            swipeLeft()
        }
        overlay.assertIsDisplayed()
        rule.onRoot().performTouchInput { click(center) }
        overlay.assertDoesNotExist()
    }

    @Test fun setupShowsScaledRangeAndEmptyWarning() {
        rule.setContent {
            PclTheme {
                var s by remember { mutableStateOf(HotbarSettings(custom=true)) }
                androidx.compose.foundation.layout.Column { HotbarFields(s) { s = it } }
            }
        }
        rule.onNodeWithContentDescription("快捷栏触控范围").assertIsDisplayed()
        rule.onNodeWithContentDescription("快捷栏高度").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        rule.onNodeWithText("触控范围为空，请增大宽度或高度").assertExists()
    }
}
