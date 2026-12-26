package org.libsdl.app;

/** SDL 3.4.14 音频契约（见 SDLActivity 的说明）。游戏声音走 OpenAL，SDL 音频子系统不初始化。 */
public final class SDLAudioManager {
    private SDLAudioManager() {}

    public static native void nativeSetupJNI();
    public static native void nativeAddAudioDevice(boolean recording, String name, int deviceId);
    public static native void nativeRemoveAudioDevice(boolean recording, int deviceId);

    public static void registerAudioDeviceCallback() {}
    public static void unregisterAudioDeviceCallback() {}
    public static void audioSetThreadPriority(boolean recording, int deviceId) {}
}
