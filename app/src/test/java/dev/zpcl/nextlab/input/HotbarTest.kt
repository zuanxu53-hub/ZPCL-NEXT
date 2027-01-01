package dev.zpcl.nextlab

import android.app.Activity
import android.graphics.Rect
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-mdpi")
class HotbarTest {
    @Test fun scaleAndSettings() {
        val auto = HotbarSettings()
        assertEquals(Rect(600,1000,1320,1080),auto.bounds(1920,1080,intArrayOf(960,540),0))
        assertEquals(Rect(780,1040,1140,1080),auto.bounds(1920,1080,intArrayOf(960,540),1))
        val custom = auto.copy(custom=true,swap=false,delay=550)
        assertEquals(Rect(480,972,1440,1080),custom.bounds(1920,1080,intArrayOf(0,0),4))
        assertEquals(custom,HotbarSettings.read(custom.json()))
        assertEquals(1000,HotbarSettings.read(custom.json().put("delay",2000)).delay)
        val f = File.createTempFile("hotbar","txt")
        try {
            f.writeText("guiScale:2\nkey_key.hotbar.1:key.keyboard.g\nkey_key.swapOffhand:key.keyboard.h\nkey_key.drop:key.keyboard.unknown")
            val opts = HotbarOptions.read(f)
            assertEquals(2,opts.scale)
            assertEquals(10,opts.scans[0])
            assertEquals(11,opts.scans[9])
            assertEquals(0,opts.scans[10])
        } finally { f.delete() }
    }

    @Test fun tapDragDoubleAndHold() {
        val host = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val v = View(host.get())
            host.get().setContentView(v)
            val loop = shadowOf(Looper.getMainLooper())
            loop.idle()
            val actions = mutableListOf<Int>()
            val bar = TouchHotbar(v,{true}) { actions.add(it) }
            val r = Rect(0,0,900,100)
            fun press(x: Float,time: Long) = bar.down(1,x,50f,time,r,HotbarSettings())
            assertFalse(press(900f,0))
            assertTrue(press(0f,1))
            assertFalse(bar.move(3,222f,10f))
            bar.move(1,450f,50f)
            bar.up(1,899f,50f,30)
            assertEquals(listOf(0,4,8),actions)
            press(350f,100); bar.up(1,350f,50f,110)
            press(350f,150); bar.up(1,350f,50f,160)
            assertEquals(listOf(3,3,9),actions.takeLast(3))
            press(550f,300)
            loop.idleFor(Duration.ofMillis(299))
            assertEquals(5,actions.last())
            loop.idleFor(Duration.ofMillis(10))
            bar.up(1,550f,50f,610)
            assertEquals(10,actions.last())
            press(120f,700)
            bar.reset()
            loop.idleFor(Duration.ofMillis(500))
            assertEquals(1,actions.last())
        } finally { host.pause().stop().destroy() }
    }

    @Test fun realTouchRoutesOnlyInWorld() {
        val host = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val v = GameTouchControls(host.get())
            val keys = mutableListOf<Int>()
            var grab = 1
            v.input = object: GameInput by SdlGameInput {
                override fun grabbed() = grab
                override fun gameSize(out: IntArray) = false
                override fun takeWarp(out: FloatArray) = false
                override fun cursorShape() = 0
                override fun key(scancode: Int,keycode: Int,mods: Int,down: Boolean) { keys.add(if (down) scancode else -scancode) }
                override fun mouseMove(x: Float,y: Float,dx: Float,dy: Float) {}
                override fun mouseButton(button: Int,down: Boolean,x: Float,y: Float,glfwMods: Int) {}
            }
            host.get().setContentView(v)
            shadowOf(Looper.getMainLooper()).idle()
            fun tap(x: Float = v.width/2f) {
                for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val e = MotionEvent.obtain(0,1,a,x,v.height-5f,0)
                    try { v.onTouchEvent(e) } finally { e.recycle() }
                }
            }
            val rect = HotbarSettings().bounds(v.width,v.height,intArrayOf(0,0),0)
            for (i in 0..8) tap(rect.left + rect.width()*(i+0.5f)/9)
            assertEquals((30..38).flatMap { listOf(it,-it) },keys)
            keys.clear()
            v.hotbarOptions = HotbarOptions().apply { scans[4] = 0 }
            val hold = MotionEvent.obtain(0,2,MotionEvent.ACTION_DOWN,v.width/2f,v.height-5f,0)
            try { v.onTouchEvent(hold) } finally { hold.recycle() }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
            v.releaseAll()
            assertTrue(keys.isEmpty())
            v.hotbarOptions = HotbarOptions()
            tap()
            assertEquals(listOf(34,-34),keys)
            grab = 0
            tap()
            grab = 1
            v.setup = ControlSetup(hotbar=HotbarSettings(enabled=false))
            tap()
            assertEquals(listOf(34,-34),keys)
        } finally { host.pause().stop().destroy() }
    }
}
