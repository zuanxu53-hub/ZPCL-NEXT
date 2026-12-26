package dev.zpcl.nextlab;

import android.app.Activity;

import org.libsdl.app.SDLActivity;
import org.libsdl.app.SDLAudioManager;
import org.libsdl.app.SDLControllerManager;

/**
 * SDL3 的启动器侧（ART 进程）。Minecraft 26.3 起用 lwjgl-sdl 建窗口，SDL 用 dummy 视频驱动，
 * 窗口尺寸、GL 上下文与交换缓冲仍由 libpojavexec 的图形桥负责（native/graphics/port/sdl_bridge.c）。
 *
 * 必须在游戏 JVM 起来之前调用 {@link #install}：ART 先加载 libSDL3 并让 JNI_OnLoad 在启动器
 * 进程里把 org.libsdl.app.* 的 native 方法注册好，客体 JVM 之后再加载同一份实例时就不会重复注册。
 */
public final class PojavSdl {
    private PojavSdl() {}

    static { System.loadLibrary("pojavexec"); }

    /** nativeSetupJNI 每个进程只做一次（SDL 会为 Activity 类建全局引用与互斥量）。 */
    private static boolean setupJni;

    /** 0 成功；1 参数无效；2 打不开 libSDL3；3 钩子安装失败；4 注册 native 方法抛异常。 */
    private static native int nativePrepare(String sdlPath);

    /** SDL 窗口对象是否已经建出来（界面上用来判断该收起加载层了）。 */
    public static native boolean nativeWindowReady();

    /**
     * 装好 SDL3。返回 null 表示成功，否则是给用户看的原因。
     * SDLActivity 只用到 Context 与（dummy 驱动下不用的）Surface，这里把 Activity 交过去。
     */
    public static String install(Activity activity, String sdlPath) {
        SDLActivity.attach(activity);
        int code = nativePrepare(sdlPath);
        if (code == 0 && !setupJni) {
            /* 同 SDL 自带 SDL.setupJNI()（FCL 的 SdlBridge.setupJNI 也是调它）：三个 nativeSetupJNI
             * 都跑过之后 SDL_android.c 的 checkJNIReady 才会调 SDL_SetMainReady；少了这一步，
             * 游戏里的 SDL_Init 直接报「Application didn't initialize properly」。
             * 必须在启动器进程（ART）里调：SDL 记下的 JavaVM / 类引用都要属于这一侧。 */
            try {
                SDLActivity.nativeSetupJNI();
                SDLAudioManager.nativeSetupJNI();
                SDLControllerManager.nativeSetupJNI();
                setupJni = true;
            } catch (Throwable e) {
                android.util.Log.e("ZPCL", "SDL nativeSetupJNI 失败", e);
                code = 5;
            }
        }
        return switch (code) {
            case 0 -> null;
            case 5 -> "SDL3 的 JNI 初始化（nativeSetupJNI）失败";
            case 2 -> "找不到 SDL3 运行库（" + sdlPath + "），请重新安装应用";
            case 3 -> "SDL3 入口接管失败，图形桥无法接管窗口";
            case 4 -> "SDL3 的 Java 契约注册失败（org.libsdl.app 签名不一致）";
            default -> "SDL3 初始化失败（错误码 " + code + "）";
        };
    }
}
