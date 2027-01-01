// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock

/** Accumulate device-space radians, consumed once by the native frame loop. */
internal class RustTurn {
    private var last = 0L
    private var x = 0f
    private var y = 0f

    @Synchronized fun reset() {
        last = 0L
        x = 0f
        y = 0f
    }

    @Synchronized fun sample(time: Long, now: Long, vx: Float, vy: Float) {
        if (time <= last) return
        val gap = time - last
        if (last == 0L || gap > 100_000_000L || now - time > 100_000_000L) {
            reset()
        } else {
            val dt = gap * 1e-9f
            x += vx * dt
            y += vy * dt
        }
        last = time
    }

    @Synchronized fun take(rotation: Int): FloatArray {
        val frame = floatArrayOf(x, y, rotation.toFloat())
        x = 0f
        y = 0f
        return frame
    }
}

internal class RustGyro(private val context: Context) {
    val turn = RustTurn()
    private val sensors by lazy { context.getSystemService(SensorManager::class.java) }
    private val sensor by lazy { sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) }
    private var requested = false
    private var resumed = false
    private var closed = false
    private var thread: HandlerThread? = null
    private var active: SensorEventListener? = null

    @Synchronized fun enable(on: Boolean): Boolean {
        if (closed || sensor == null) return false
        requested = on
        return sync()
    }

    @Synchronized fun foreground(value: Boolean) {
        resumed = value
        sync()
    }

    private fun sync(): Boolean {
        if (closed || !requested || !resumed) {
            val old = active
            active = null
            if (old != null) sensors?.unregisterListener(old)
            turn.reset()
            return true
        }
        if (active != null) return true
        val manager = sensors ?: return false
        val gyro = sensor ?: return false
        val worker = thread ?: HandlerThread("Rust gyro", android.os.Process.THREAD_PRIORITY_DISPLAY)
            .also { it.start(); thread = it }
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                synchronized(this@RustGyro) {
                    if (active === this) turn.sample(event.timestamp, SystemClock.elapsedRealtimeNanos(),
                        event.values[0], event.values[1])
                }
            }
        }
        if (!manager.registerListener(listener, gyro, 5000, 0, Handler(worker.looper))) return false
        active = listener
        return true
    }

    @Synchronized fun close() {
        closed = true
        sync()
        thread?.quitSafely()
        thread = null
    }
}
