package org.libsdl.app;

import android.app.Activity;
import android.view.Surface;

/**
 * libSDL3（zlib）在 Android 上要求的 Java 契约，按 SDL 3.4.14 src/core/android/SDL_android.c 的
 * RegisterNatives 表与 GetStaticMethodID 列表自行编写；不是 SDL 自带的 SDLActivity.java。
 *
 * ZPCL 只用 SDL 的事件、提示、属性等通用部分，视频走 dummy 驱动，窗口与 GL 由图形桥接管
 * （见 native/graphics/port/sdl_bridge.c），所以这里的回调全部是无副作用的默认值。
 * 签名必须与 C 侧逐字一致：调试包开着 CheckJNI，查不到任何一个方法都会让进程 abort。
 */
public final class SDLActivity {
    private SDLActivity() {}

    /** 由游戏页设置；SDL 部分函数（如取内部存储路径）要用 Context。 */
    static volatile Activity context;

    /** 启动器侧入口（dev.zpcl.nextlab.PojavSdl）设置 Context，不直接碰字段。 */
    public static void attach(Activity activity) { context = activity; }

    // ---- C 侧实现，JNI_OnLoad 时 RegisterNatives ----
    public static native String nativeGetVersion();
    public static native void nativeSetupJNI();
    public static native void nativeInitMainThread();
    public static native void nativeCleanupMainThread();
    public static native int nativeRunMain(String library, String function, Object arguments);
    public static native void onNativeDropFile(String filename);
    public static native void nativeSetScreenResolution(int surfaceWidth, int surfaceHeight, int deviceWidth, int deviceHeight, float density, float rate);
    public static native void onNativeResize();
    public static native void onNativeSurfaceCreated();
    public static native void onNativeSurfaceChanged();
    public static native void onNativeSurfaceDestroyed();
    public static native void onNativeScreenKeyboardShown();
    public static native void onNativeScreenKeyboardHidden();
    public static native void onNativeKeyDown(int keycode);
    public static native void onNativeKeyUp(int keycode);
    public static native boolean onNativeSoftReturnKey();
    public static native void onNativeKeyboardFocusLost();
    public static native void onNativeTouch(int touchDevId, int pointerFingerId, int action, float x, float y, float p);
    public static native void onNativePinchStart();
    public static native void onNativePinchUpdate(float scale);
    public static native void onNativePinchEnd();
    public static native void onNativeMouse(int button, int action, float x, float y, boolean relative);
    public static native void onNativePen(int penId, int device, int button, int action, float x, float y, float p);
    public static native void onNativeAccel(float x, float y, float z);
    public static native void onNativeClipboardChanged();
    public static native void nativeLowMemory();
    public static native void onNativeLocaleChanged();
    public static native void onNativeDarkModeChanged(boolean enabled);
    public static native void nativeSendQuit();
    public static native void nativeQuit();
    public static native void nativePause();
    public static native void nativeResume();
    public static native void nativeFocusChanged(boolean hasFocus);
    public static native String nativeGetHint(String name);
    public static native boolean nativeGetHintBoolean(String name, boolean defaultValue);
    public static native void nativeSetenv(String name, String value);
    public static native void nativeSetNaturalOrientation(int orientation);
    public static native void onNativeRotationChanged(int rotation);
    public static native void onNativeInsetsChanged(int left, int right, int top, int bottom);
    public static native void nativeAddTouch(int touchId, String name);
    public static native void nativePermissionResult(int requestCode, boolean result);
    public static native boolean nativeAllowRecreateActivity();
    public static native int nativeCheckSDLThreadCounter();
    public static native void onNativeFileDialog(int requestCode, String[] filelist, int filter);

    // ---- C 侧经 GetStaticMethodID 调用 ----
    public static String clipboardGetText() { return null; }
    public static boolean clipboardHasText() { return false; }
    public static void clipboardSetText(String string) {}
    public static int createCustomCursor(int[] colors, int width, int height, int hotSpotX, int hotSpotY) { return 0; }
    public static void destroyCustomCursor(int cursorID) {}
    public static Activity getContext() { return context; }
    public static boolean getManifestEnvironmentVariables() { return false; }
    public static Surface getNativeSurface() { return null; }
    public static void initTouch() {}
    public static boolean isAndroidTV() { return false; }
    public static boolean isChromebook() { return false; }
    public static boolean isDeXMode() { return false; }
    public static boolean isTablet() { return false; }
    public static void manualBackButton() {}
    public static void minimizeWindow() {}
    public static boolean openURL(String url) { return false; }
    public static void requestPermission(String permission, int requestCode) {}
    public static boolean showToast(String message, int duration, int gravity, int xOffset, int yOffset) { return false; }
    public static boolean sendMessage(int command, int param) { return false; }
    public static boolean setActivityTitle(String title) { return true; }
    public static boolean setCustomCursor(int cursorID) { return false; }
    public static void setOrientation(int w, int h, boolean resizable, String hint) {}
    public static boolean setRelativeMouseEnabled(boolean enabled) { return false; }
    public static boolean setSystemCursor(int cursorID) { return false; }
    public static void setWindowStyle(boolean fullscreen) {}
    /** 切出游戏不最小化：与 Minecraft 设置的 SDL_VIDEO_MINIMIZE_ON_FOCUS_LOSS=0 一致。 */
    public static boolean shouldMinimizeOnFocusLoss() { return false; }
    public static boolean showTextInput(int input_type, int x, int y, int w, int h) { return false; }
    public static boolean supportsRelativeMouse() { return false; }
    public static int openFileDescriptor(String uri, String mode) { return -1; }
    public static boolean showFileDialog(String[] filters, boolean allowMultiple, boolean forWrite, int requestCode) { return false; }
    public static String getPreferredLocales() { return java.util.Locale.getDefault().toLanguageTag(); }
}
