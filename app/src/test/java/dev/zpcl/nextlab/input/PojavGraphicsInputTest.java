package dev.zpcl.nextlab;

import android.view.KeyEvent;
import org.junit.Test;
import static org.junit.Assert.*;

public final class PojavGraphicsInputTest {
    @Test public void mapsPhysicalKeysWithoutInterceptingSystemNavigation() {
        assertEquals(87,PojavGraphicsInput.glfwKey(KeyEvent.KEYCODE_W));
        assertEquals(57,PojavGraphicsInput.glfwKey(KeyEvent.KEYCODE_9));
        assertEquals(329,PojavGraphicsInput.glfwKey(KeyEvent.KEYCODE_NUMPAD_9));
        assertEquals(301,PojavGraphicsInput.glfwKey(KeyEvent.KEYCODE_F12));
        assertEquals(259,PojavGraphicsInput.glfwKey(KeyEvent.KEYCODE_DEL));
        assertEquals(261,PojavGraphicsInput.glfwKey(KeyEvent.KEYCODE_FORWARD_DEL));
        assertEquals(345,PojavGraphicsInput.glfwKey(KeyEvent.KEYCODE_CTRL_RIGHT));
        assertEquals(-1,PojavGraphicsInput.glfwKey(KeyEvent.KEYCODE_BACK));
        assertEquals(-1,PojavGraphicsInput.glfwKey(KeyEvent.KEYCODE_HOME));
        assertEquals(-1,PojavGraphicsInput.glfwKey(KeyEvent.KEYCODE_VOLUME_UP));
    }
    @Test public void foldsModifierSidesAndPreservesLockBits() {
        assertEquals(0,PojavGraphicsInput.modifiers(KeyEvent.META_FUNCTION_ON));
        assertEquals(63,PojavGraphicsInput.modifiers(KeyEvent.META_SHIFT_RIGHT_ON | KeyEvent.META_CTRL_LEFT_ON |
                KeyEvent.META_ALT_ON | KeyEvent.META_META_RIGHT_ON | KeyEvent.META_CAPS_LOCK_ON | KeyEvent.META_NUM_LOCK_ON));
    }
    @Test public void onlyPassesPrintableSingleBmpCharactersToV3() {
        assertTrue(PojavGraphicsInput.printableBmp('界'));
        assertTrue(PojavGraphicsInput.printableBmp(' '));
        for (int ch:new int[]{0,9,127,0xd83d,0xdc00,0x10000,-1}) assertFalse(PojavGraphicsInput.printableBmp(ch));
    }
}
