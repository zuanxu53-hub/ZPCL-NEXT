/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 游戏内手柄控制运行时（参照 ZPCL GamepadViewModel / GamepadRemapper / GamepadEvents / Joystick）。
 *
 * 两种模式：
 *  - 映射（虚拟按键）：按键 / 扳机 / 十字键按「游戏内 / 菜单内」映射表转成键鼠与滚轮事件；
 *    左/右摇杆分别控制 WASD 移动与视角/虚拟鼠标指针（带圆形动态死区补偿与帧间隔归一化）。
 *  - SDL 直通：在 26.3+ SDL 版本中，将原始手柄按键/轴/方向键转发给 SDLControllerManager。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import dev.zpcl.nextlab.controls.Keys
import org.libsdl.app.SDLControllerManager
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

internal class GameGamepad(
    private val context: Context,
    private val controls: GameTouchControls,
) {
    companion object {
        private const val POLL_INTERVAL_MS = 8L
        private const val IDLE_TIMEOUT_MS = 10_000L
        private const val BASE_TICK_MS = 16.0
        private const val MAX_TIME_SCALE = 4.0
        private const val STICK_EXPONENT = 2.0
        private const val TRIGGER_ACTIVATE = 0.25f
        private const val TRIGGER_RELEASE = 0.15f
        private const val DPAD_THRESHOLD = 0.5f
        private const val CURSOR_BASE_SPEED = 19f
        private const val CAMERA_BASE_SPEED = 18f

        private const val DIR_NONE = -1
        // 0=Right, 1=UpRight, 2=Up, 3=UpLeft, 4=Left, 5=DownLeft, 6=Down, 7=DownRight
        private val DIR_KEYS: Array<IntArray> = arrayOf(
            intArrayOf(PojavInput.SCAN_D),
            intArrayOf(PojavInput.SCAN_W, PojavInput.SCAN_D),
            intArrayOf(PojavInput.SCAN_W),
            intArrayOf(PojavInput.SCAN_W, PojavInput.SCAN_A),
            intArrayOf(PojavInput.SCAN_A),
            intArrayOf(PojavInput.SCAN_S, PojavInput.SCAN_A),
            intArrayOf(PojavInput.SCAN_S),
            intArrayOf(PojavInput.SCAN_S, PojavInput.SCAN_D),
        )
        private val ALL_MOVE_KEYS = intArrayOf(PojavInput.SCAN_W, PojavInput.SCAN_S, PojavInput.SCAN_A, PojavInput.SCAN_D)
    }

    private val main = Handler(Looper.getMainLooper())
    private var setup: GamepadSetup = GamepadSetup.read(context)
    private var polling = false
    private var lastActiveAt = 0L
    private var lastTickNs = 0L

    // 左/右摇杆（已过死区归一化到 [-1, 1]）
    private var lx = 0f
    private var ly = 0f
    private var rx = 0f
    private var ry = 0f

    // 扳机与十字键防抖状态
    private var ltPressed = false
    private var rtPressed = false
    private val dpadState = HashMap<DpadDirection, Boolean>()

    // 已按下的按键目标，松开或切场景时按原集合精确抬起，防止卡键
    private val pressedTargets = HashMap<GamepadButton, List<String>>()
    private var moveDir = DIR_NONE
    private val heldMoveKeys = HashSet<Int>()

    // SDL 直通已登记的手柄设备 ID
    private val sdlDevices = HashSet<Int>()

    fun reload() {
        releaseAll()
        setup = GamepadSetup.read(context)
    }

    fun onKeyEvent(event: KeyEvent): Boolean {
        if (!setup.enabled || !isGamepadKey(event)) return false
        if (event.keyCode == KeyEvent.KEYCODE_UNKNOWN) return false
        if (setup.inputMode == GamepadInputMode.SDL_DIRECT) {
            return forwardSdlKey(event)
        }
        if (event.repeatCount > 0) return true

        val down = when (event.action) {
            KeyEvent.ACTION_DOWN -> true
            KeyEvent.ACTION_UP -> false
            else -> return false
        }
        val remappedCode = remapKeyCode(event)
        when (remappedCode) {
            KeyEvent.KEYCODE_DPAD_UP -> handleDpad(DpadDirection.UP, down)
            KeyEvent.KEYCODE_DPAD_DOWN -> handleDpad(DpadDirection.DOWN, down)
            KeyEvent.KEYCODE_DPAD_LEFT -> handleDpad(DpadDirection.LEFT, down)
            KeyEvent.KEYCODE_DPAD_RIGHT -> handleDpad(DpadDirection.RIGHT, down)
            KeyEvent.KEYCODE_BUTTON_L2 -> handleButton(GamepadButton.BUTTON_LT, down)
            KeyEvent.KEYCODE_BUTTON_R2 -> handleButton(GamepadButton.BUTTON_RT, down)
            else -> {
                val btn = GamepadButton.byKeyCode(remappedCode) ?: return false
                handleButton(btn, down)
            }
        }
        markActive()
        return true
    }

    fun onMotionEvent(event: MotionEvent): Boolean {
        if (!setup.enabled || !isGamepadMotion(event)) return false
        if (event.action != MotionEvent.ACTION_MOVE) return false
        if (setup.inputMode == GamepadInputMode.SDL_DIRECT) {
            return forwardSdlMotion(event)
        }

        val remap = event.device?.descriptor?.let { setup.deviceRemaps[it] }
        val scale = setup.deadZoneScale / 100f

        val (nxL, nyL) = readStick(event, remap, MotionEvent.AXIS_X, MotionEvent.AXIS_Y, scale)
        val (nxR, nyR) = readStick(event, remap, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ, scale)
        lx = nxL; ly = nyL; rx = nxR; ry = nyR

        val hatX = readAxis(event, remap, MotionEvent.AXIS_HAT_X)
        val hatY = readAxis(event, remap, MotionEvent.AXIS_HAT_Y)
        handleDpad(DpadDirection.LEFT, hatX < -DPAD_THRESHOLD)
        handleDpad(DpadDirection.RIGHT, hatX > DPAD_THRESHOLD)
        handleDpad(DpadDirection.UP, hatY < -DPAD_THRESHOLD)
        handleDpad(DpadDirection.DOWN, hatY > DPAD_THRESHOLD)

        val lt = max(readAxis(event, remap, MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
        val rt = max(readAxis(event, remap, MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
        val nextLt = if (ltPressed) lt >= TRIGGER_RELEASE else lt >= TRIGGER_ACTIVATE
        val nextRt = if (rtPressed) rt >= TRIGGER_RELEASE else rt >= TRIGGER_ACTIVATE
        if (nextLt != ltPressed) { ltPressed = nextLt; handleButton(GamepadButton.BUTTON_LT, nextLt) }
        if (nextRt != rtPressed) { rtPressed = nextRt; handleButton(GamepadButton.BUTTON_RT, nextRt) }

        markActive()
        return true
    }

    fun releaseAll() {
        stopPolling()
        lx = 0f; ly = 0f; rx = 0f; ry = 0f
        ltPressed = false; rtPressed = false
        dpadState.clear()
        pressedTargets.values.toList().forEach { targets -> dispatchTargets(targets, false) }
        pressedTargets.clear()
        clearMoveKeys()
    }

    // ---- 映射模式：摇杆轮询与事件分发 ----

    private fun markActive() {
        lastActiveAt = SystemClock.uptimeMillis()
        if (!polling) {
            polling = true
            lastTickNs = 0L
            main.post(pollTick)
        }
    }

    private fun stopPolling() {
        polling = false
        main.removeCallbacks(pollTick)
    }

    private val pollTick = object : Runnable {
        override fun run() {
            if (!polling || !setup.enabled || setup.inputMode != GamepadInputMode.MAPPED) {
                polling = false
                return
            }
            val nowMs = SystemClock.uptimeMillis()
            if (lx == 0f && ly == 0f && rx == 0f && ry == 0f && nowMs - lastActiveAt > IDLE_TIMEOUT_MS) {
                polling = false
                return
            }
            val nowNs = System.nanoTime()
            val deltaMs = if (lastTickNs == 0L) 0.0 else (nowNs - lastTickNs) / 1_000_000.0
            lastTickNs = nowNs

            val inGame = controls.isInGame()
            val (moveX, moveY, camX, camY) = when (setup.joystickMode) {
                JoystickMode.LEFT_MOVEMENT -> Quad(lx, ly, rx, ry)
                JoystickMode.RIGHT_MOVEMENT -> Quad(rx, ry, lx, ly)
            }

            if (inGame) {
                updateMoveDirection(moveX, moveY)
                val (dx, dy) = stickOffset(camX, camY, deltaMs)
                if (dx != 0f || dy != 0f) {
                    val speed = CAMERA_BASE_SPEED * (setup.cameraSensitivity / 100f)
                    controls.gamepadLook(dx * speed, dy * speed)
                }
            } else {
                clearMoveKeys()
                // 菜单中左右摇杆均可操控虚拟指针（对齐 ZPCL GamepadStickCameraListener）
                val (dx1, dy1) = stickOffset(lx, ly, deltaMs)
                val (dx2, dy2) = stickOffset(rx, ry, deltaMs)
                val dx = dx1 + dx2
                val dy = dy1 + dy2
                if (dx != 0f || dy != 0f) {
                    val speed = CURSOR_BASE_SPEED * (setup.cursorSensitivity / 100f)
                    controls.gamepadCursorMove(dx * speed, dy * speed)
                }
            }

            main.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    private fun stickOffset(x: Float, y: Float, deltaMs: Double): Pair<Float, Float> {
        val mag = hypot(abs(x).toDouble(), abs(y).toDouble())
        if (mag <= 0.0 || deltaMs <= 0.0) return 0f to 0f
        val angle = -atan2(y.toDouble(), x.toDouble())
        val accel = mag.pow(STICK_EXPONENT).coerceAtMost(1.0)
        val timeScale = (deltaMs / BASE_TICK_MS).coerceIn(0.0, MAX_TIME_SCALE)
        val dx = (cos(angle) * accel * timeScale).toFloat()
        val dy = -(sin(angle) * accel * timeScale).toFloat()
        return dx to dy
    }

    private fun updateMoveDirection(x: Float, y: Float) {
        val mag = hypot(abs(x).toDouble(), abs(y).toDouble())
        val nextDir = if (mag <= 0.0) DIR_NONE else {
            val angleRad = -atan2(y.toDouble(), x.toDouble())
            val deg = Math.toDegrees(angleRad).let { if (it < 0) it + 360.0 else it }
            (((deg + 22.5) / 45.0).toInt() % 8 + 8) % 8
        }
        if (nextDir == moveDir) return
        moveDir = nextDir
        val want = if (nextDir in DIR_KEYS.indices) DIR_KEYS[nextDir].toSet() else emptySet()
        for (scan in ALL_MOVE_KEYS) {
            val shouldHold = scan in want
            val isHeld = scan in heldMoveKeys
            if (shouldHold && !isHeld) {
                heldMoveKeys += scan
                controls.gamepadKey(scan, Keys.byScancode(scan)?.keycode ?: 0, true)
            } else if (!shouldHold && isHeld) {
                heldMoveKeys -= scan
                controls.gamepadKey(scan, Keys.byScancode(scan)?.keycode ?: 0, false)
            }
        }
    }

    private fun clearMoveKeys() {
        moveDir = DIR_NONE
        if (heldMoveKeys.isEmpty()) return
        for (scan in heldMoveKeys.toList()) {
            controls.gamepadKey(scan, Keys.byScancode(scan)?.keycode ?: 0, false)
        }
        heldMoveKeys.clear()
    }

    private fun handleDpad(dir: DpadDirection, pressed: Boolean) {
        val prev = dpadState[dir] ?: false
        if (prev == pressed) return
        dpadState[dir] = pressed
        val btn = GamepadButton.byDpad(dir) ?: return
        handleButton(btn, pressed)
    }

    private fun handleButton(btn: GamepadButton, pressed: Boolean) {
        if (!pressed) {
            val prev = pressedTargets.remove(btn) ?: return
            dispatchTargets(prev, false)
            return
        }
        if (btn in pressedTargets) return
        val targets = setup.targetsFor(btn, inGame = controls.isInGame())
        if (targets.isEmpty()) return
        pressedTargets[btn] = targets
        dispatchTargets(targets, true)
    }

    private fun dispatchTargets(targets: List<String>, pressed: Boolean) {
        for (code in targets) {
            when (code) {
                GamepadActionCodes.MOUSE_LEFT -> controls.gamepadMouseButton(1, pressed)
                GamepadActionCodes.MOUSE_MIDDLE -> controls.gamepadMouseButton(2, pressed)
                GamepadActionCodes.MOUSE_RIGHT -> controls.gamepadMouseButton(3, pressed)
                GamepadActionCodes.MOUSE_SCROLL_UP -> if (pressed) controls.gamepadWheel(1f)
                GamepadActionCodes.MOUSE_SCROLL_DOWN -> if (pressed) controls.gamepadWheel(-1f)
                else -> {
                    val scan = GamepadActionCodes.scancodeOf(code) ?: continue
                    val kc = Keys.byScancode(scan)?.keycode ?: 0
                    controls.gamepadKey(scan, kc, pressed)
                }
            }
        }
    }

    private fun remapKeyCode(event: KeyEvent): Int {
        val remap = event.device?.descriptor?.let { setup.deviceRemaps[it] } ?: return event.keyCode
        return remap.keyMapping[event.keyCode] ?: event.keyCode
    }

    private fun readAxis(event: MotionEvent, remap: GamepadDeviceRemap?, axis: Int): Float {
        val src = remap?.motionMapping?.entries?.firstOrNull { it.value == axis }?.key ?: axis
        return event.getAxisValue(src)
    }

    private fun readStick(
        event: MotionEvent,
        remap: GamepadDeviceRemap?,
        axisX: Int,
        axisY: Int,
        deadzoneScale: Float,
    ): Pair<Float, Float> {
        val srcX = remap?.motionMapping?.entries?.firstOrNull { it.value == axisX }?.key ?: axisX
        val srcY = remap?.motionMapping?.entries?.firstOrNull { it.value == axisY }?.key ?: axisY
        var x = event.getAxisValue(srcX)
        var y = event.getAxisValue(srcY)
        val mag = hypot(abs(x).toDouble(), abs(y).toDouble())
        val range = event.device?.getMotionRange(srcX, InputDevice.SOURCE_JOYSTICK)
        val dz = max((range?.flat ?: 0f) * deadzoneScale, 0.1f * deadzoneScale).coerceAtMost(0.95f)
        if (mag < dz) {
            x = 0f; y = 0f
        } else {
            val scale = ((mag - dz) / (1.0 - dz)) / mag
            x = (x * scale).toFloat().coerceIn(-1f, 1f)
            y = (y * scale).toFloat().coerceIn(-1f, 1f)
        }
        return x to y
    }

    // ---- SDL 直通模式 ----

    private fun ensureSdlDevice(device: InputDevice?) {
        if (device == null || controls.input !== SdlGameInput) return
        if (!sdlDevices.add(device.id)) return
        runCatching {
            SDLControllerManager.nativeAddJoystick(
                device.id,
                device.name ?: "Gamepad",
                device.descriptor ?: "gamepad",
                device.vendorId,
                device.productId,
                0,
                6,
                0,
                1,
                false,
                false,
                false,
                false,
            )
        }
    }

    private fun forwardSdlKey(event: KeyEvent): Boolean {
        if (controls.input !== SdlGameInput) return true
        ensureSdlDevice(event.device)
        runCatching {
            if (event.action == KeyEvent.ACTION_DOWN) {
                SDLControllerManager.onNativePadDown(event.deviceId, event.keyCode, event.scanCode)
            } else if (event.action == KeyEvent.ACTION_UP) {
                SDLControllerManager.onNativePadUp(event.deviceId, event.keyCode, event.scanCode)
            }
        }
        return true
    }

    private fun forwardSdlMotion(event: MotionEvent): Boolean {
        if (controls.input !== SdlGameInput) return true
        ensureSdlDevice(event.device)
        runCatching {
            val id = event.deviceId
            SDLControllerManager.onNativeJoy(id, 0, event.getAxisValue(MotionEvent.AXIS_X))
            SDLControllerManager.onNativeJoy(id, 1, event.getAxisValue(MotionEvent.AXIS_Y))
            SDLControllerManager.onNativeJoy(id, 2, event.getAxisValue(MotionEvent.AXIS_Z))
            SDLControllerManager.onNativeJoy(id, 3, event.getAxisValue(MotionEvent.AXIS_RZ))
            SDLControllerManager.onNativeJoy(id, 4, event.getAxisValue(MotionEvent.AXIS_LTRIGGER))
            SDLControllerManager.onNativeJoy(id, 5, event.getAxisValue(MotionEvent.AXIS_RTRIGGER))
            val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X).let { if (it > 0.5f) 1 else if (it < -0.5f) -1 else 0 }
            val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y).let { if (it > 0.5f) 1 else if (it < -0.5f) -1 else 0 }
            SDLControllerManager.onNativeHat(id, 0, hx, hy)
        }
        return true
    }

    // ---- 设备识别 ----

    private fun isGamepadMotion(e: MotionEvent): Boolean =
        e.isFromSource(InputDevice.SOURCE_JOYSTICK) ||
            e.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
            e.isFromSource(InputDevice.SOURCE_DPAD) ||
            e.isFromSource(InputDevice.SOURCE_CLASS_JOYSTICK)

    private fun isGamepadKey(e: KeyEvent): Boolean {
        val fromPad = e.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
            (e.device != null && e.device.supportsSource(InputDevice.SOURCE_GAMEPAD))
        val isDpad = e.isFromSource(InputDevice.SOURCE_GAMEPAD) && e.isFromSource(InputDevice.SOURCE_DPAD) &&
            e.device?.keyboardType != InputDevice.KEYBOARD_TYPE_ALPHABETIC
        return fromPad || isDpad
    }

    private data class Quad(val a: Float, val b: Float, val c: Float, val d: Float)
}
