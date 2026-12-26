package dev.zpcl.nextlab;

import android.view.Surface;

/** ART 侧图形桥；令牌只在创建窗口的进程和该次 Surface 生命周期内有效。 */
public final class PojavGraphics {
    private PojavGraphics() {}
    static { System.loadLibrary("pojavexec"); }

    public static final int BOUND=1, GUEST_LOADED=2, INPUT_READY=4, GUEST_SWAP=8, GRABBED=16, PROBE_SWAP=32,
            /** 游戏请求的 GL 上下文没建出来；之后游戏会在无上下文状态下继续跑，画面永远是空白。 */
            CONTEXT_FAILED=64;
    public static final int PROBE_OK=1, STALE=-1, BUSY=-2, EGL_FAILED=-3, NOT_WINDOW=-4,
            GL_FAILED=-5, PIXEL_MISMATCH=-6, SWAP_FAILED=-7;

    /** 传有效 Surface；0 表示未绑定。不得让两个所有者并发绑定同一进程的窗口。 */
    public static native long nativeBind(Surface surface);
    public static native void nativeRelease(long token);
    public static native int nativeState(long token);
    public static native long nativeSwapCount(long token);
    /** 在独占的工作线程调用；只有真实窗口两点回读和 eglSwapBuffers 均成功才返回 PROBE_OK。 */
    public static native int nativeProbeFrame(long token, boolean reverse);
    private static native boolean nativeEvent(long token, int kind, int a, int b, int c, int d, double x, double y);

    public static boolean resize(long token, int width, int height) {
        return nativeEvent(token,0,width,height,0,0,0,0);
    }
    /** 使用窗口像素坐标，而非 dp。输入返回 true 只表示已入队，不代表游戏已处理。 */
    public static boolean cursor(long token, double x, double y) { return nativeEvent(token,1,0,0,0,0,x,y); }
    /** 相对位移：在游戏的 GLFW 线程上叠加到当前光标（抓鼠转视角用，同 ZL 的 sendCursorDelta）。 */
    public static boolean cursorDelta(long token, double dx, double dy) { return nativeEvent(token,7,0,0,0,0,dx,dy); }
    /** 使用 GLFW 键值与修饰位；动作 0=释放，1=按下，2=重复。 */
    public static boolean key(long token, int key, int scanCode, int action, int mods) {
        return nativeEvent(token,2,key,scanCode,action,mods,0,0);
    }
    public static boolean button(long token, int button, boolean down, int mods) {
        return nativeEvent(token,3,button,down?1:0,mods,0,0,0);
    }
    /** 固定版本 Pojav V3 的字符入口只支持非代理项的 BMP 码点。 */
    public static boolean character(long token, int codePoint, int mods) {
        return nativeEvent(token,4,codePoint,mods,0,0,0,0);
    }
    public static boolean scroll(long token, int stepsX, int stepsY) { return nativeEvent(token,5,0,0,0,0,stepsX,stepsY); }
    /** 失焦或触摸取消时清队列，在后续轮询时释放按住的键和鼠标按钮。 */
    public static boolean clearInput(long token) { return nativeEvent(token,6,0,0,0,0,0,0); }
}
