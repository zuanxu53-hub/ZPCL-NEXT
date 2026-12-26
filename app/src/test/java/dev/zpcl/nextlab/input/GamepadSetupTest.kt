package dev.zpcl.nextlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GamepadSetupTest {

    @Test
    fun defaultsMatchZpcl() {
        val s = GamepadSetup()
        assertTrue(s.enabled)
        assertEquals(GamepadInputMode.MAPPED, s.inputMode)
        assertEquals(JoystickMode.LEFT_MOVEMENT, s.joystickMode)
        assertEquals(100, s.deadZoneScale)
        assertEquals(100, s.cursorSensitivity)
        assertEquals(100, s.cameraSensitivity)
        assertEquals("default", s.activeProfile)
        assertEquals(listOf("default"), s.profileNames())
        assertEquals(listOf("KEY_44"), s.targetsFor(GamepadButton.BUTTON_A, inGame = true))
        assertEquals(listOf("MOUSE_LEFT"), s.targetsFor(GamepadButton.BUTTON_A, inGame = false))
        assertEquals(listOf("MOUSE_SCROLL_UP"), s.targetsFor(GamepadButton.BUTTON_LB, inGame = true))
    }

    @Test
    fun jsonRoundTripAndClamping() {
        val created = GamepadSetup()
            .copy(
                enabled = true,
                inputMode = GamepadInputMode.SDL_DIRECT,
                joystickMode = JoystickMode.RIGHT_MOVEMENT,
                deadZoneScale = 999,
                cursorSensitivity = 10,
                cameraSensitivity = 250,
            )
            .createProfile("fps")!!
            .withBinding(GamepadButton.BUTTON_X, inGame = true, codes = listOf("KEY_8", "MOUSE_RIGHT"))
            .withBinding(GamepadButton.BUTTON_X, inGame = false, codes = listOf("KEY_41"))

        val parsed = GamepadSetup.fromJson(created.toJson())
        assertEquals(GamepadInputMode.SDL_DIRECT, parsed.inputMode)
        assertEquals(JoystickMode.RIGHT_MOVEMENT, parsed.joystickMode)
        assertEquals(GamepadSetup.MAX_DEADZONE, parsed.deadZoneScale)
        assertEquals(GamepadSetup.MIN_SENSITIVITY, parsed.cursorSensitivity)
        assertEquals(250, parsed.cameraSensitivity)
        assertEquals("fps", parsed.activeProfile)
        assertEquals(listOf("default", "fps"), parsed.profileNames())
        assertEquals(listOf("KEY_8", "MOUSE_RIGHT"), parsed.targetsFor(GamepadButton.BUTTON_X, inGame = true))
        assertEquals(listOf("KEY_41"), parsed.targetsFor(GamepadButton.BUTTON_X, inGame = false))
        assertFalse(parsed.remapEnabled)
    }

    @Test
    fun profileLifecycleAndResetBinding() {
        val base = GamepadSetup()
        assertNull(base.createProfile("default"))
        assertNull(base.createProfile("   "))
        val withSecond = base.createProfile("custom")
        assertNotNull(withSecond)
        val edited = withSecond!!.withBinding(GamepadButton.BUTTON_Y, inGame = true, codes = listOf("KEY_44"))
        assertEquals(listOf("KEY_44"), edited.targetsFor(GamepadButton.BUTTON_Y, inGame = true))
        val reset = edited.resetBinding(GamepadButton.BUTTON_Y, inGame = true)
        assertEquals(GamepadButton.BUTTON_Y.defaultInGame, reset.targetsFor(GamepadButton.BUTTON_Y, inGame = true))

        val afterDelete = reset.deleteProfile("custom")
        assertEquals(listOf("default"), afterDelete.profileNames())
        assertEquals("default", afterDelete.activeProfile)
    }

    @Test
    fun actionDisplayNames() {
        assertEquals("Space", GamepadActionCodes.displayName("KEY_44"))
        assertEquals("Left Shift", GamepadActionCodes.displayName("KEY_225"))
        assertEquals("鼠标左键", GamepadActionCodes.displayName(GamepadActionCodes.MOUSE_LEFT))
        assertEquals("单次鼠标滚轮上", GamepadActionCodes.displayName(GamepadActionCodes.MOUSE_SCROLL_UP))
    }
}
