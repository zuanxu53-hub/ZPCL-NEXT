package dev.zpcl.nextlab

import org.junit.Assert.*
import org.junit.Test

class GyroFilterTest {
    @Test fun nativeActivityMatchesStarlingSensorContract() {
        val type = RustGameActivity::class.java
        assertEquals(Boolean::class.javaPrimitiveType, type.getMethod("gyroscope", Boolean::class.javaPrimitiveType).returnType)
        assertEquals(FloatArray::class.java, type.getMethod("takeGyro").returnType)
    }

    @Test fun rustConsumesEverySampleOnceAndDropsPausedMotion() {
        val turn = RustTurn()
        for (t in 1..4) turn.sample(t * 5000000L, t * 5000000L, 1f, -2f)
        assertArrayEquals(floatArrayOf(.015f, -.030f, 3f), turn.take(3), .000001f)
        assertArrayEquals(floatArrayOf(0f, 0f, 1f), turn.take(1), 0f)
        turn.sample(25000000L, 25000000L, 5f, 4f)
        turn.reset()
        turn.sample(30000000L, 30000000L, 5f, 4f)
        turn.sample(35000000L, 200000000L, 5f, 4f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), turn.take(0), 0f)
    }

    @Test fun stepChangeTracksNewDirectionImmediately() {
        val f = GyroFilter()
        repeat(15) { f.add(1f, 4) }
        assertTrue(f.add(-1f, 4) < 0f)
        f.clear()
        assertEquals(0f, f.add(0f, 4), 0f)
    }

    @Test fun preservesRotationAndBoundsDelay() {
        for (window in 2..10) {
            val f = GyroFilter()
            val impulse = List(window) { f.add(if (it == 0) 1f else 0f, window) }
            assertTrue(impulse.first() >= 0.6f)
            assertEquals(1f, impulse.sum(), 0.00001f)
            val delay = impulse.mapIndexed { i, v -> i * v * ControlSetup().gyroSampleRate }.sum()
            assertTrue(delay < 3.4f)
            assertEquals(0f, f.add(0f, window), 0f)
        }
    }
}
