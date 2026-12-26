package dev.zpcl.nextlab

import org.junit.Assert.assertEquals
import org.junit.Test

class LandscapeBufferTest {
    @Test fun portraitStartupAndLandscapeResizeAgree() {
        assertEquals(1920 to 1080, landscapeBuffer(1080, 1920, 1f))
        assertEquals(960 to 540, landscapeBuffer(1920, 1080, 0.5f))
        assertEquals(960 to 540, landscapeBuffer(1080, 1920, 0.5f))
    }
}