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
    private val histX = ArrayDeque<Float>()
    private val histY = ArrayDeque<Float>()
    private var running = false

    fun start(s: ControlSetup) {
        stop()
        setup = s
        if (!s.gyro) return
        val gyro = sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: return
        running = sensors.registerListener(this, gyro, s.gyroSampleRate * 1000)
    }

    fun stop() {
        if (running) sensors?.unregisterListener(this)
        running = false; lastNs = 0L; histX.clear(); histY.clear()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(e: SensorEvent) {
        val prev = lastNs
        lastNs = e.timestamp
        if (prev == 0L) return
        val dt = ((e.timestamp - prev) / 1e9f).coerceIn(0f, 0.1f)
        @Suppress("DEPRECATION")
        val rotation = (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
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
            dx = smooth(histX, dx); dy = smooth(histY, dy)
        }
        sink(dx, dy)
    }

    private fun smooth(h: ArrayDeque<Float>, v: Float): Float {
        h.addLast(v)
        while (h.size > setup.gyroSmoothingWindow) h.removeFirst()
        return h.sum() / h.size
    }

    companion object {
        private const val PX_PER_RAD = (180f / Math.PI.toFloat()) / 0.15f

        fun available(context: Context): Boolean =
            (context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null
    }
}
