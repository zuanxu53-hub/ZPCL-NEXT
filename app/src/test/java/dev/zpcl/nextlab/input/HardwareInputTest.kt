package dev.zpcl.nextlab

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HardwareInputTest {
    private val events = mutableListOf<String>()
    private var grab = 1
    private val input = object : GameInput by SdlGameInput {
        override fun hardwareKey(scan: Int, code: Int, mods: Int, down: Boolean, repeat: Boolean, raw: Int) {
            events += "$scan $code $mods $down $repeat $raw"
        }
        override fun text(s: String) { events += s }
        override fun grabbed() = grab
        override fun mouseButton(button: Int, down: Boolean, x: Float, y: Float, glfwMods: Int) { events += "button $button $down" }
        override fun mouseMove(x: Float, y: Float, dx: Float, dy: Float) { events += "motion $dx $dy" }
        override fun wheel(x: Float, y: Float) { events += "wheel $x $y" }
    }

    @Test fun keyboardPassesRepeatAndRightControlAndReleasesOnBlur() {
        val keyboard = HardwareKeyboard()
        fun w(repeat: Int) = KeyEvent(0,0,KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W,repeat,
            KeyEvent.META_CTRL_RIGHT_ON, 1,17)
        assertTrue(keyboard.dispatch(w(0),input))
        assertTrue(keyboard.dispatch(w(1),input))
        keyboard.release(input)
        keyboard.release(input)
        assertEquals(listOf("26 119 128 true false 17", "26 119 128 true true 17", "26 119 0 false false 17"), events)
        assertFalse(keyboard.dispatch(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_VOLUME_UP),input))
        assertEquals(87,GlfwGameInput.glfwKey(26))
    }

    private fun mouse(action: Int, bits: Int = 0) = MotionEvent.obtain(0,1,action,1,
        arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }),
        arrayOf(MotionEvent.PointerCoords().apply { x = 12f; y = -7f; setAxisValue(MotionEvent.AXIS_VSCROLL,1f) }),
        0,bits,1f,1f,2,0,InputDevice.SOURCE_MOUSE,0)

    private fun sample(x: Float, y: Float, rx: Float = 0f, ry: Float = 0f) =
        MotionEvent.PointerCoords().also {
            it.x = x; it.y = y
            it.setAxisValue(MotionEvent.AXIS_RELATIVE_X, rx)
            it.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, ry)
        }

    private fun movement(coords: MotionEvent.PointerCoords) = MotionEvent.obtain(0, 1,
        MotionEvent.ACTION_MOVE, 1, arrayOf(MotionEvent.PointerProperties().apply {
            id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE
        }), arrayOf(coords), 0, 0, 1f, 1f, 2, 0, InputDevice.SOURCE_MOUSE, 0)

    private fun mouseView() = GameTouchControls(ApplicationProvider.getApplicationContext()).also {
        it.input = input
        it.setup = ControlSetup(physicalMouse = true, captureSensitivity = 50)
        it.layout(0, 0, 1920, 800)
    }

    @Test fun capturedMouseUsesOneGainForAllDirectionsAndKeepsZeroAxis() {
        val view = mouseView()
        for ((x,y) in listOf(0.5f to 0f, -0.5f to 0f, 0f to 0.5f, 0f to -0.5f)) {
            view.capturedMouse(movement(sample(960f, 400f, x, y)))
        }
        assertEquals(listOf("motion 0.25 0.0", "motion -0.25 0.0", "motion 0.0 0.25", "motion 0.0 -0.25"), events)
    }

    @Test fun historicalMouseDeltasAccumulateOnceAcrossBothAxes() {
        val view = mouseView()
        val batch = movement(sample(960f, 400f, 3f, 0f))
        batch.addBatch(2L, arrayOf(sample(960f, 400f, 0f, -3f)), 0)
        view.capturedMouse(batch)
        view.capturedMouse(movement(sample(-3f, 3f)))
        assertEquals(listOf("motion 1.5 -1.5", "motion -1.5 1.5"), events)
    }

    @Test fun delayedCaptureUsesAbsoluteDifferencesAndResetsAfterFocusLoss() {
        val view = mouseView()
        for (x in listOf(100f, 105f, 100f)) view.onGenericMotionEvent(movement(sample(x, 20f)))
        view.captureAllowed = false
        view.captureAllowed = true
        view.onGenericMotionEvent(movement(sample(800f, 400f)))
        assertEquals(listOf("motion 2.5 0.0", "motion -2.5 0.0"), events)
    }

    @Test fun hiddenControlsStillRouteMouseAndCustomPointer() {
        val view = GameTouchControls(ApplicationProvider.getApplicationContext())
        view.input = input
        view.setup = ControlSetup(physicalMouse = true)
        view.layout(0,0,800,450)
        view.toggleVisible()
        val captures = mutableListOf<Boolean>()
        view.onCaptureChange = { captures += it }
        assertEquals(PointerIcon.getSystemIcon(view.context,PointerIcon.TYPE_NULL),view.pointerIcon)
        assertTrue(view.capturedMouse(mouse(MotionEvent.ACTION_MOVE)))
        assertTrue(view.capturedMouse(mouse(MotionEvent.ACTION_BUTTON_PRESS,MotionEvent.BUTTON_FORWARD)))
        assertTrue(view.capturedMouse(mouse(MotionEvent.ACTION_BUTTON_RELEASE)))
        assertTrue(view.capturedMouse(mouse(MotionEvent.ACTION_SCROLL)))
        assertEquals(listOf("motion 12.0 -7.0","button 5 true","button 5 false","wheel 0.0 1.0"),events)
        view.captureAllowed = false
        assertFalse(view.capturedMouse(mouse(MotionEvent.ACTION_MOVE)))
        view.captureAllowed = true
        grab = 0
        assertTrue(view.onGenericMotionEvent(mouse(MotionEvent.ACTION_HOVER_MOVE)))
        assertEquals(listOf(true,false,true,false),captures)
        assertEquals("motion 0.0 0.0",events.last())
    }
}
