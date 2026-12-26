package org.libsdl.app;

/** SDL 3.4.14 手柄契约（见 SDLActivity 的说明）。Minecraft 只初始化视频子系统，不枚举手柄。 */
public final class SDLControllerManager {
    private SDLControllerManager() {}

    public static native void nativeSetupJNI();
    public static native boolean onNativePadDown(int deviceId, int keycode, int scancode);
    public static native boolean onNativePadUp(int deviceId, int keycode, int scancode);
    public static native void onNativeJoy(int deviceId, int axis, float value);
    public static native void onNativeHat(int deviceId, int hatId, int x, int y);
    public static native void onNativeJoySensor(int deviceId, int sensorType, long timestamp, float x, float y, float z);
    public static native void nativeAddJoystick(int deviceId, String name, String desc, int vendorId, int productId,
                                                int buttonMask, int nAxes, int axisMask, int nHats,
                                                boolean hasAccelerometer, boolean hasGyroscope, boolean canRumble, boolean hasRgbLed);
    public static native void nativeRemoveJoystick(int deviceId);
    public static native void nativeAddHaptic(int deviceId, String name);
    public static native void nativeRemoveHaptic(int deviceId);

    public static void pollInputDevices() {}
    public static void joystickSetLED(int deviceId, int red, int green, int blue) {}
    public static void joystickSetSensorsEnabled(int deviceId, boolean enabled) {}
    public static void pollHapticDevices() {}
    public static void hapticRun(int deviceId, float intensity, int length) {}
    public static void hapticRumble(int deviceId, float lowIntensity, float highIntensity, int length) {}
    public static void hapticStop(int deviceId) {}
}
