package dev.zpcl.nextlab;

/**
 * 屏幕控件 → 游戏输入。Minecraft 26.3 用 SDL 收键鼠，所以这里直接把事件塞进游戏自己那条
 * SDL 队列（native/graphics/port/sdl_input.c），不经过 Pojav 的 GLFW 回调。
 *
 * 键码用 SDL 的 scancode（26.3 的 InputConstants.KEY_W 就是 26），keycode 只在需要文字时有用。
 * 必须与 SDL3 实例同进程：GameActivity 在 `:game` 进程，PojavSdl 已经在那里加载了 libpojavexec。
 */
public final class PojavInput {
    private PojavInput() {}

    static { System.loadLibrary("pojavexec"); }

    /** 返回 false 表示 SDL 还没就绪或没有窗口，事件被丢弃。 */
    static native boolean nativeKey(int scancode, int keycode, int mod, boolean down, boolean repeat);

    /** x/y 是窗口像素坐标；视角只看 xrel/yrel（抓鼠状态）或相邻两次的差。 */
    static native boolean nativeMouseMove(float x, float y, float xrel, float yrel);

    /** button：1 左 2 中 3 右。 */
    static native boolean nativeMouseButton(int button, boolean down, float x, float y);

    static native boolean nativeMouseWheel(float x, float y);

    /** 输入框用；游戏拿到的是一条 SDL_EVENT_TEXT_INPUT。 */
    static native boolean nativeText(String text);

    /** 1 鼠标被捕获（游戏中）、0 已释放（菜单/物品栏）、-1 游戏还没设置过。见 sdl_bridge.c。 */
    static native int nativeMouseGrabbed();

    /** 1 游戏的输入框正在等文字（聊天、告示牌…）、0 没有、-1 游戏还没调用过。 */
    static native int nativeTextInputActive();

    /** 游戏上次 SDL_WarpMouseInWindow 的目标点（窗口像素）；有新的才返回 true，写进 out[0..1]。 */
    static native boolean nativeTakeWarp(float[] out);

    /** 游戏窗口像素尺寸（开了分辨率缩放时小于屏幕）；拿不到返回 false。 */
    static native boolean nativeGameSize(int[] out);

    /** 游戏当前要求的指针形状（SDL_SystemCursor 编号，0 = 箭头）。见 sdl_bridge.c。 */
    static native int nativeCursorShape();

    // 只列控件会用到的键；数值是 SDL_Scancode / SDL_Keycode。
    static final int SCAN_A = 4, SCAN_D = 7, SCAN_E = 8, SCAN_Q = 20, SCAN_S = 22, SCAN_W = 26, SCAN_T = 23;
    static final int SCAN_1 = 30, SCAN_2 = 31, SCAN_3 = 32, SCAN_4 = 33, SCAN_5 = 34;
    static final int SCAN_RETURN = 40, SCAN_ESCAPE = 41, SCAN_TAB = 43, SCAN_SPACE = 44;
    static final int SCAN_F1 = 58, SCAN_F5 = 62, SCAN_F11 = 68;
    static final int SCAN_LCTRL = 224, SCAN_LSHIFT = 225, SCAN_LALT = 226;

    static final int KEY_ESCAPE = 0x1B, KEY_RETURN = 0x0D, KEY_TAB = 0x09, KEY_SPACE = 0x20;
    static final int KEY_LSHIFT = 0x400000E1, KEY_LCTRL = 0x400000E0, KEY_LALT = 0x400000E2;
    static final int KEY_F1 = 0x4000003A, KEY_F5 = 0x4000003E, KEY_F11 = 0x40000044;

    /** SDL_Keymod 位：Shift、Ctrl 左右各算一位，这里只报常见的左键位。 */
    static final int MOD_LSHIFT = 0x01, MOD_LCTRL = 0x40, MOD_LALT = 0x100;

    static boolean key(int scancode, int keycode, boolean down) { return nativeKey(scancode, keycode, 0, down, false); }
}
