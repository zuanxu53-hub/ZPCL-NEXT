/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.zpcl.nextlab

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager

/**
 * 陀螺仪转视角：角速度 × 时间 → 转过的角度 → 换算成鼠标像素位移交给 [GameTouchControls.gyroLook]。
 * Minecraft 默认灵敏度下 1 像素 ≈ 0.15°，灵敏度 100% 时转多少度视角就转多少度。
 */
internal class GameGyro(private val context: Context, private val sink: (Float, Float) -> Unit) : SensorEventListener {
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private var setup = ControlSetup()
    private var lastNs = 0L
    private val histX = GyroFilter()
    private val histY = GyroFilter()
    private val window = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var running = false

    fun start(s: ControlSetup) {
        stop()
        setup = s
        if (!s.gyro) return
        val gyro = sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: return
        running = sensors.registerListener(this, gyro, s.gyroSampleRate * 1000, 0)
    }

    fun stop() {
        if (running) sensors?.unregisterListener(this)
        running = false; lastNs = 0L; histX.clear(); histY.clear()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(e: SensorEvent) {
        if (!running || e.timestamp <= lastNs) return
        val prev = lastNs
        lastNs = e.timestamp
        if (prev == 0L || e.timestamp - prev > 100_000_000L ||
            android.os.SystemClock.elapsedRealtimeNanos() - e.timestamp > 100_000_000L) {
            histX.clear()
            histY.clear()
            return
        }
        val dt = (e.timestamp - prev) / 1e9f
        @Suppress("DEPRECATION")
        val rotation = window.defaultDisplay.rotation
        val gx = e.values[0]; val gy = e.values[1]
        // 屏幕坐标下的「绕竖直轴（偏航）」与「绕水平轴（俯仰）」角速度
        val (yaw, pitch) = when (rotation) {
            Surface.ROTATION_90 -> gx to -gy
            Surface.ROTATION_270 -> -gx to gy
            Surface.ROTATION_180 -> -gy to -gx
            else -> gy to gx
        }
        val k = PX_PER_RAD * setup.gyroSensitivity / 100f * dt
        var dx = -yaw * k
        var dy = -pitch * k
        if (setup.gyroInvertX) dx = -dx
        if (setup.gyroInvertY) dy = -dy
        if (setup.gyroSmoothing) {
            dx = histX.add(dx, setup.gyroSmoothingWindow)
            dy = histY.add(dy, setup.gyroSmoothingWindow)
        }
        sink(dx, dy)
    }

    companion object {
        private const val PX_PER_RAD = (180f / Math.PI.toFloat()) / 0.15f

        fun available(context: Context): Boolean =
            (context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null
    }
}

// Normalized geometric FIR. Most of each delta is sent immediately and
// the remainder is conserved over the following samples, including at startup.
internal class GyroFilter {
    private val history = FloatArray(10)
    private var cursor = 0
    fun clear() {
        history.fill(0f)
        cursor = 0
    }
    fun add(value: Float, window: Int): Float {
        history[cursor] = value
        var sum = 0f
        var weights = 0f
        var weight = 1f
        var i = cursor
        repeat(window.coerceIn(2, history.size)) {
            sum += history[i] * weight
            weights += weight
            weight *= 0.4f
            i = if (i == 0) history.lastIndex else i - 1
        }
        cursor = (cursor + 1) % history.size
        return sum / weights
    }
}
