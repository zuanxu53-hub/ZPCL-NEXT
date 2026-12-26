/* Minecraft 26.3 起用 SDL3（lwjgl-sdl 3.4.3）建窗口。这里把 SDL3 接进已有图形桥：
 *
 *  - 视频用 dummy 驱动：SDL 只负责窗口对象与事件队列，不碰 EGL、也不调 Java 取 Surface。
 *  - 窗口尺寸、GL 上下文、交换缓冲全部转给 pojav* 那一套（同一个 EGL、同一张窗口表面），
 *    所以渲染器（gl4es / MobileGlues / MobileGL）与输入系统不需要第二份实现。
 *  - 显示模式的尺寸用绑定窗口的实际像素覆盖：dummy 驱动固定报 1024x768，游戏会据此算
 *    缩放与全屏分辨率，不动它就会出现画面只占左上角一块。
 *  - ART 先加载 libSDL3（JNI_OnLoad 在启动器进程里把 org.libsdl.app.* 的 native 注册好），
 *    客体 HotSpot 再 dlopen 同一份实例时跳过第二次 JNI_OnLoad，否则 mJavaVM 会被换成客体 VM。
 *
 * 拦截方式参照 FCL native_hooks/sdl_dlopen_hook.c（思路，自行实现）：LWJGL 拿 SDL 函数是
 * dlsym(句柄, 名字) 后直接调指针，HotSpot 找 JNI_OnLoad 也是 dlsym，根本不经过谁的 PLT ——
 * 所以 bytehook 对 libSDL3 各导出函数的 hook_all 永远不会命中。改成钩全进程的 dlsym：
 * 句柄是我们那份 libSDL3、名字在下表里，就把真地址记下、换成代理返回。
 *
 * LGPL-3.0（与 native/graphics/port 其余文件一致）；SDL3 本体为 zlib。
 */
#include <jni.h>
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>
#include <bytehook.h>
#include "bridge.h"
#include "egl_loader.h"

typedef struct SDL_Window SDL_Window;
typedef struct SDL_DisplayModeData SDL_DisplayModeData;
/* 只读字段偏移与 SDL 3.4 的 SDL_video.h 一致；SDL 的 ABI 在 3.x 内不变。 */
typedef struct {
    uint32_t displayID;
    uint32_t format;
    int w, h;
    float pixel_density;
    float refresh_rate;
    int refresh_rate_numerator, refresh_rate_denominator;
    SDL_DisplayModeData *internal;
} SDL_DisplayMode;
typedef struct { int x, y, w, h; } SDL_Rect;

#define SDL_WINDOW_OPENGL 0x0000000000000002ULL
#define SDL_WINDOW_VULKAN 0x0000000010000000ULL
#define SDL_WINDOW_METAL  0x0000000020000000ULL
#define SDL_WINDOW_INPUT_FOCUS 0x0000000000000200ULL
#define SDL_WINDOW_MOUSE_FOCUS 0x0000000000000400ULL

#define GL_MAJOR 17
#define GL_MINOR 18
#define GL_PROFILE_MASK 20

static bool sdl_ready;
static JavaVM *art_vm;
static _Atomic(SDL_Window *) sdl_window;
static int sdl_width, sdl_height;
static int gl_major = 3, gl_minor = 3;
/* 启动器进程 dlopen 出的 libSDL3 句柄；客体 LWJGL 经 ndlopen 钩子拿到的是同一个句柄。 */
static _Atomic(void *) sdl_handle;
static bool logged[12];

static void note(int slot, const char *text) {
    if (logged[slot]) return;
    logged[slot] = true;
    next_log(false, "SDL: %s", text);
}

/* SDL_GL_* —— 全部交给图形桥，SDL 自己的 EGL 一行都不走。 */
typedef SDL_Window *(*create_window_t)(const char *, int, int, uint64_t);
typedef void *(*gl_create_t)(SDL_Window *);
typedef bool (*gl_make_current_t)(SDL_Window *, void *);
typedef bool (*gl_destroy_t)(void *);
typedef bool (*gl_swap_t)(SDL_Window *);
typedef bool (*gl_interval_t)(int);
typedef bool (*gl_attr_t)(int, int);
typedef bool (*gl_get_attr_t)(int, int *);
typedef void *(*gl_proc_t)(const char *);
typedef bool (*gl_load_t)(const char *);
typedef void (*gl_unload_t)(void);
/* SDL3 里 Get*DisplayMode 返回 const SDL_DisplayMode *（失败为 NULL），不是 bool + 输出参数。 */
typedef const SDL_DisplayMode *(*get_mode_t)(uint32_t);
typedef bool (*display_bounds_t)(uint32_t, SDL_Rect *);
typedef bool (*window_size_t)(SDL_Window *, int *, int *);
typedef bool (*set_window_size_t)(SDL_Window *, int, int);
typedef uint64_t (*window_flags_t)(SDL_Window *);
typedef SDL_Window *(*create_props_t)(uint32_t);
typedef bool (*set_bool_t)(uint32_t, const char *, bool);
typedef bool (*set_num_t)(uint32_t, const char *, int64_t);
typedef jint (*onload_t)(JavaVM *, void *);
typedef void *(*dlsym_t)(void *, const char *);

/* dlsym 代理记下的真地址（第一次被查到时填上）。 */
static create_window_t real_create_window;
static create_props_t real_create_props;
static get_mode_t real_current_mode, real_desktop_mode;
static display_bounds_t real_display_bounds;
static window_size_t real_window_size, real_window_size_logical;
static set_window_size_t real_set_window_size, real_set_window_pos;
static window_flags_t real_window_flags;
static onload_t real_onload;

static void window_size_for(int *w, int *h) {
    int sw = 0, sh = 0;
    next_surface_size(&sw, &sh);
    if (sw > 0 && sh > 0) {
        if (*w != sw || *h != sh) next_log(false, "SDL: window %dx%d resized to surface %dx%d", *w, *h, sw, sh);
        *w = sw; *h = sh;
    }
}

static void window_created(SDL_Window *win, int w, int h) {
    if (win) {
        sdl_window = win; sdl_width = w; sdl_height = h;
        next_log(true, "SDL: created window %dx%d (%p)", w, h, (void *)win);
    } else next_log(true, "SDL: window creation failed");
}

static SDL_Window *hook_create_window(const char *title, int w, int h, uint64_t flags) {
    window_size_for(&w, &h);
    /* dummy 驱动没有 GL_CreateContext，带 OPENGL 标志会直接建窗失败。 */
    uint64_t dropped = flags & (SDL_WINDOW_OPENGL | SDL_WINDOW_VULKAN | SDL_WINDOW_METAL);
    if (dropped) note(0, "Removed OPENGL/VULKAN window flags");
    SDL_Window *win = real_create_window ? real_create_window(title, w, h, flags & ~dropped) : NULL;
    window_created(win, w, h);
    return win;
}

/* SDL_CreateWindow 内部走的是 _REAL 版本，不会再经过这里；游戏若直接用属性版本建窗，同样改掉
 * 尺寸并去掉 OPENGL/VULKAN/METAL。 */
static SDL_Window *hook_create_props(uint32_t props) {
    static set_bool_t set_bool;
    static set_num_t set_num;
    if (!set_bool) set_bool = (set_bool_t)dlsym(sdl_handle, "SDL_SetBooleanProperty");
    if (!set_num) set_num = (set_num_t)dlsym(sdl_handle, "SDL_SetNumberProperty");
    int w = 0, h = 0;
    window_size_for(&w, &h);
    if (set_bool) {
        set_bool(props, "SDL.window.create.opengl", false);
        set_bool(props, "SDL.window.create.vulkan", false);
        set_bool(props, "SDL.window.create.metal", false);
    }
    if (set_num && w > 0 && h > 0) {
        set_num(props, "SDL.window.create.width", w);
        set_num(props, "SDL.window.create.height", h);
    }
    note(0, "Removed OPENGL/VULKAN window flags");
    SDL_Window *win = real_create_props ? real_create_props(props) : NULL;
    window_created(win, w, h);
    return win;
}

static void *hook_gl_create(SDL_Window *win) {
    (void)win;
    void *ctx = next_sdl_create_context();
    next_log(ctx ? false : true, "SDL：SDL_GL_CreateContext → %p", ctx);
    return ctx;
}

static bool hook_gl_make_current(SDL_Window *win, void *ctx) {
    (void)win;
    bool ok = next_sdl_make_current(ctx);
    if (!ok) next_log(true, "SDL: SDL_GL_MakeCurrent(%p) failed", ctx);
    return ok;
}

static bool hook_gl_destroy(void *ctx) {
    next_sdl_destroy_context(ctx);
    note(1, "SDL_GL_DestroyContext routed to bridge");
    return true;
}

static bool hook_gl_swap(SDL_Window *win) {
    (void)win;
    bool ok = next_sdl_swap(pojavGetCurrentContext());
    return ok;
}

static bool hook_gl_interval(int interval) {
    pojavSwapInterval(interval);
    note(2, "SDL_GL_SetSwapInterval routed to bridge");
    return true;
}

/* 游戏要 3.3 core + forward-compatible + sRGB；图形桥建的是 GLES 上下文，
 * 版本号由渲染器（gl4es / MobileGlues）用自己的 glGetString 报出来，这里只记下请求。 */
static bool hook_gl_set_attr(int attr, int value) {
    if (attr == GL_MAJOR) gl_major = value;
    else if (attr == GL_MINOR) gl_minor = value;
    note(3, "SDL_GL_SetAttribute handled by bridge");
    return true;
}

static bool hook_gl_get_attr(int attr, int *value) {
    if (!value) return false;
    switch (attr) {
        case GL_MAJOR: *value = gl_major; return true;
        case GL_MINOR: *value = gl_minor; return true;
        case GL_PROFILE_MASK: *value = 1; return true; /* SDL_GL_CONTEXT_PROFILE_CORE */
        default: *value = 0; return true;
    }
}

/* 26.3 在 GlBackend.loadLibrary 里核对 glGetError：LWJGL 拿到的那份地址必须与
 * SDL_GL_GetProcAddress 返回的完全相同，否则判定「glGetError mismatch」并直接拒绝 GL 后端。
 * 所以这里查同一个文件（POJAV_GL_LIBRARY 由启动界面按渲染器设好），dlopen 得到的必然是同一份实例。 */
static void *hook_gl_proc(const char *name) {
    static void *gl;
    static bool tried;
    if (!tried) {
        tried = true;
        const char *path = getenv("POJAV_GL_LIBRARY");
        if (path && *path) {
            gl = dlopen(path, RTLD_LAZY);
            if (!gl) next_log(true, "SDL: cannot open renderer %s (%s), using EGL", path, dlerror());
        }
    }
    void *p = gl ? dlsym(gl, name) : NULL;
    if (gl && getenv("ZPCL_OSMESA")) {
        void *(*lookup)(const char *) = dlsym(gl, "OSMesaGetProcAddress");
        void *entry = lookup ? lookup(name) : NULL;
        return entry ? entry : p;
    }
    if (!p && eglGetProcAddress_p) p = (void *)(uintptr_t)eglGetProcAddress_p(name);
    if (!p) p = dlsym(RTLD_DEFAULT, name);
    note(4, "SDL_GL_GetProcAddress using renderer");
    /* 游戏紧接着拿它和 LWJGL 的 glGetError 比，不一致就判「glGetError mismatch」。 */
    if (name && strcmp(name, "glGetError") == 0)
        next_log(true, "SDL: SDL_GL_GetProcAddress(glGetError) = %p (renderer %s)", p,
                 gl ? getenv("POJAV_GL_LIBRARY") : "not loaded");
    return p;
}

static bool hook_gl_load(const char *path) {
    next_log(true, "SDL: ignoring SDL_GL_LoadLibrary(%s), managed by LWJGL",
             path ? path : "(null)");
    return true;
}

static void hook_gl_unload(void) { note(5, "Ignoring SDL_GL_UnloadLibrary"); }

/* dummy 驱动的显示模式写死在 1024x768，用窗口表面尺寸盖掉。 */
static void fix_mode(SDL_DisplayMode *mode) {
    int w = 0, h = 0;
    next_surface_size(&w, &h);
    if (mode && w > 0 && h > 0) { mode->w = w; mode->h = h; mode->pixel_density = 1.0f; }
}

static const SDL_DisplayMode *hook_current_mode(uint32_t id) {
    const SDL_DisplayMode *m = real_current_mode ? real_current_mode(id) : NULL;
    fix_mode((SDL_DisplayMode *)m);
    return m;
}

static const SDL_DisplayMode *hook_desktop_mode(uint32_t id) {
    const SDL_DisplayMode *m = real_desktop_mode ? real_desktop_mode(id) : NULL;
    fix_mode((SDL_DisplayMode *)m);
    return m;
}

static bool hook_display_bounds(uint32_t id, SDL_Rect *rect) {
    bool ok = real_display_bounds && real_display_bounds(id, rect);
    if (ok && rect) {
        int w = 0, h = 0;
        next_surface_size(&w, &h);
        if (w > 0 && h > 0) { rect->x = 0; rect->y = 0; rect->w = w; rect->h = h; }
    }
    return ok;
}

/* 窗口尺寸对外只有一个答案：设备表面。SDL 的窗口对象只是个壳，别让它把尺寸说小。 */
static bool override_window_size(bool ok, int *w, int *h) {
    int sw = 0, sh = 0;
    next_surface_size(&sw, &sh);
    if (!(sw > 0 && sh > 0)) { sw = sdl_width; sh = sdl_height; }
    if (ok && sw > 0 && sh > 0 && w && h) {
        if (*w != sw || *h != sh)
            next_log(false, "SDL: window size %dx%d -> %dx%d", *w, *h, sw, sh);
        *w = sw; *h = sh;
    }
    return ok;
}

static bool hook_window_size(SDL_Window *win, int *w, int *h) {
    bool ok = real_window_size && real_window_size(win, w, h);
    return override_window_size(ok, w, h);
}

/* dummy 驱动永远拿不到窗口焦点，而 26.3 的 MouseHandler.grabMouse / onMove 都先看
 * window.isFocused()（SDL_GetWindowFlags & SDL_WINDOW_INPUT_FOCUS）。不补这两个标志，
 * 视角拖动与点击全部被丢掉。窗口本来就在前台、也只有一个，直接报有焦点。 */
static uint64_t hook_window_flags(SDL_Window *win) {
    uint64_t flags = real_window_flags ? real_window_flags(win) : 0;
    return flags | SDL_WINDOW_INPUT_FOCUS | SDL_WINDOW_MOUSE_FOCUS;
}

static bool hook_window_size_logical(SDL_Window *win, int *w, int *h) {
    bool ok = real_window_size_logical && real_window_size_logical(win, w, h);
    return override_window_size(ok, w, h);
}

/* 26.3 的 Window 构造完就按存档里的窗口大小（默认 854x480）调一次 SetWindowSize/SetWindowPosition。
 * dummy 驱动会照做，并发出一条带 854x480 的 PIXEL_SIZE_CHANGED；游戏收下事件里的尺寸就把帧缓冲
 * 改成 854x480，只剩屏幕一角有画面（Android 的 EGL 表面 y 轴朝下，看起来落在左上角）。
 * 窗口只能等于设备表面，这两条直接吞掉，与 FCL 的做法一致。 */
void next_sdl_note_resize(void);

static bool hook_set_window_size(SDL_Window *win, int w, int h) {
    (void)win;
    int sw = 0, sh = 0;
    next_surface_size(&sw, &sh);
    /* 游戏此刻已把 Window.width/height 记成 w x h；补发一次带表面尺寸的 RESIZED 纠正回来（见 sdl_input.c）。 */
    next_sdl_note_resize();
    note(6, "Ignoring SDL_SetWindowSize, using surface size");
    next_log(false, "SDL: ignored SetWindowSize(%dx%d), keeping %dx%d", w, h, sw, sh);
    return true;
}

static bool hook_set_window_pos(SDL_Window *win, int x, int y) {
    (void)win; (void)x; (void)y;
    note(7, "Ignoring SDL_SetWindowPosition in fullscreen");
    return true;
}

/* 客体 JVM 加载同一份 libSDL3 时会再调一次 JNI_OnLoad；SDL 会把 mJavaVM 换成客体 VM，
 * 之后所有 Java 回调就落到没有 org.libsdl.app.* 的客体类加载器里。 */
/* 屏幕控件要知道「游戏中 / 菜单中」与「游戏是否在等文字输入」：
 * 26.3 进游戏时 SDL_SetWindowRelativeMouseMode(true)，打开物品栏/菜单时置 false；
 * 输入框获得焦点时 SDL_StartTextInput，失焦时 SDL_StopTextInput。dummy 驱动没有屏幕键盘，
 * 这里只记下状态，由 Java 侧（GameTouchControls 轮询）去弹 Android 输入法。-1 = 游戏还没调用过。 */
typedef bool (*set_relative_t)(SDL_Window *, bool);
typedef bool (*text_input_t)(SDL_Window *);
typedef bool (*text_input_props_t)(SDL_Window *, uint32_t);
static set_relative_t real_set_relative;
static text_input_t real_start_text, real_stop_text;
static text_input_props_t real_start_text_props;
static volatile int mouse_grabbed = -1;
static volatile int text_input_on = -1;

static bool hook_set_relative(SDL_Window *win, bool on) {
    if (mouse_grabbed != (on ? 1 : 0)) next_log(false, "SDL: mouse %s", on ? "captured" : "released");
    mouse_grabbed = on ? 1 : 0;
    /* dummy 驱动不支持相对模式，真函数必返回 false，游戏每次进出菜单都会打一条 warn；
     * 视角靠我们自己发的 xrel，这里照 ZL/FCL（Android 驱动支持相对模式）报成功。 */
    if (real_set_relative) real_set_relative(win, on);
    return true;
}
static bool hook_start_text(SDL_Window *win) {
    if (text_input_on != 1) next_log(false, "SDL: text input started");
    text_input_on = 1;
    return real_start_text ? real_start_text(win) : true;
}
static bool hook_start_text_props(SDL_Window *win, uint32_t props) {
    if (text_input_on != 1) next_log(false, "SDL: text input started with properties");
    text_input_on = 1;
    return real_start_text_props ? real_start_text_props(win, props) : true;
}
static bool hook_stop_text(SDL_Window *win) {
    if (text_input_on != 0) next_log(false, "SDL: text input stopped");
    text_input_on = 0;
    return real_stop_text ? real_stop_text(win) : true;
}

JNIEXPORT jint JNICALL Java_dev_zpcl_nextlab_PojavInput_nativeMouseGrabbed(JNIEnv *env, jclass cls) {
    (void)env; (void)cls; return mouse_grabbed;
}
JNIEXPORT jint JNICALL Java_dev_zpcl_nextlab_PojavInput_nativeTextInputActive(JNIEnv *env, jclass cls) {
    (void)env; (void)cls; return text_input_on;
}

/* 指针形状：26.x 悬停按钮 / 输入框 / 拖动条时会 SDL_CreateSystemCursor + SDL_SetCursor。
 * dummy 驱动没有 CreateSystemCursor，真函数只会返回 NULL，所以这里发自己的占位对象
 * （静态数组里的地址，绝不交给真 SDL），SetCursor 时记下 SDL_SystemCursor 编号，
 * 由 Java 侧（GameTouchControls 轮询）换虚拟指针图标。 */
#define SYS_CURSOR_COUNT 20
typedef void *(*create_sys_cursor_t)(int);
typedef bool (*set_cursor_t)(void *);
typedef void (*destroy_cursor_t)(void *);
static set_cursor_t real_set_cursor;
static destroy_cursor_t real_destroy_cursor;
static create_sys_cursor_t real_create_sys_cursor;
static char fake_cursors[SYS_CURSOR_COUNT];
static volatile int cursor_shape = 0;

static int fake_cursor_id(void *c) {
    char *p = (char *)c;
    return (p >= fake_cursors && p < fake_cursors + SYS_CURSOR_COUNT) ? (int)(p - fake_cursors) : -1;
}
__attribute__((unused)) static void *hook_create_sys_cursor(int id) {
    if (id < 0 || id >= SYS_CURSOR_COUNT) return real_create_sys_cursor ? real_create_sys_cursor(id) : NULL;
    note(8, "SDL_CreateSystemCursor using virtual cursor");
    return &fake_cursors[id];
}
__attribute__((unused)) static bool hook_set_cursor(void *c) {
    int id = fake_cursor_id(c);
    if (id >= 0) { cursor_shape = id; return true; }
    if (c) cursor_shape = 0; /* 游戏自建的彩色指针：按箭头处理 */
    return real_set_cursor ? real_set_cursor(c) : true;
}
__attribute__((unused)) static void hook_destroy_cursor(void *c) {
    if (fake_cursor_id(c) >= 0) return;
    if (real_destroy_cursor) real_destroy_cursor(c);
}

JNIEXPORT jint JNICALL Java_dev_zpcl_nextlab_PojavInput_nativeCursorShape(JNIEnv *env, jclass cls) {
    (void)env; (void)cls; return cursor_shape;
}

static jint hook_onload(JavaVM *vm, void *reserved) {
    if (sdl_ready && vm != art_vm) {
        /* 客体 JVM 加载 libSDL3 的那一刻正是登记游戏 JVM 的时机：之后 nativeBind 送来的输入
         * 才能找到该送去的类，pojavInit 那套判断也才有意义。 */
        JNIEnv *e = NULL;
        if ((*vm)->GetEnv(vm, (void **)&e, JNI_VERSION_1_6) == JNI_OK) next_guest_load(vm, e);
        next_log(true, "SDL: skipped guest JNI_OnLoad");
        return JNI_VERSION_1_4;
    }
    return real_onload ? real_onload(vm, reserved) : JNI_VERSION_1_4;
}

/* sdl_input.c 里的三个代理（参数带 SDL 类型，这里只取地址）。 */
void next_sdl_hook_warp_mouse(SDL_Window *win, float x, float y);
SDL_Window *next_sdl_hook_window_from_event(const void *e);
SDL_Window *next_sdl_hook_window_from_id(uint32_t id);
bool next_sdl_hook_poll_event(void *ev);

/* 名字 → 代理；真地址写回 *slot（只有可选的才有 slot）。 */
typedef struct { const char *name; void *proxy; void **slot; } Proxy;
static const Proxy proxies[] = {
    {"SDL_CreateWindow",               (void *)hook_create_window,   (void **)&real_create_window},
    {"SDL_CreateWindowWithProperties", (void *)hook_create_props,    (void **)&real_create_props},
    {"SDL_GL_CreateContext",           (void *)hook_gl_create,       NULL},
    {"SDL_GL_MakeCurrent",             (void *)hook_gl_make_current, NULL},
    {"SDL_GL_DestroyContext",          (void *)hook_gl_destroy,      NULL},
    {"SDL_GL_SwapWindow",              (void *)hook_gl_swap,         NULL},
    {"SDL_GL_SetSwapInterval",         (void *)hook_gl_interval,     NULL},
    {"SDL_GL_SetAttribute",            (void *)hook_gl_set_attr,     NULL},
    {"SDL_GL_GetAttribute",            (void *)hook_gl_get_attr,     NULL},
    {"SDL_GL_GetProcAddress",          (void *)hook_gl_proc,         NULL},
    {"SDL_GL_LoadLibrary",             (void *)hook_gl_load,         NULL},
    {"SDL_GL_UnloadLibrary",           (void *)hook_gl_unload,       NULL},
    {"SDL_GetCurrentDisplayMode",      (void *)hook_current_mode,    (void **)&real_current_mode},
    {"SDL_GetDesktopDisplayMode",      (void *)hook_desktop_mode,    (void **)&real_desktop_mode},
    {"SDL_GetDisplayBounds",           (void *)hook_display_bounds,  (void **)&real_display_bounds},
    {"SDL_GetWindowSizeInPixels",      (void *)hook_window_size,     (void **)&real_window_size},
    {"SDL_GetWindowSize",              (void *)hook_window_size_logical, (void **)&real_window_size_logical},
    {"SDL_SetWindowSize",              (void *)hook_set_window_size, (void **)&real_set_window_size},
    {"SDL_SetWindowPosition",          (void *)hook_set_window_pos,  (void **)&real_set_window_pos},
    {"SDL_GetWindowFlags",             (void *)hook_window_flags,    (void **)&real_window_flags},
    {"SDL_SetWindowRelativeMouseMode", (void *)hook_set_relative,    (void **)&real_set_relative},
    {"SDL_StartTextInput",             (void *)hook_start_text,      (void **)&real_start_text},
    {"SDL_StartTextInputWithProperties", (void *)hook_start_text_props, (void **)&real_start_text_props},
    {"SDL_StopTextInput",              (void *)hook_stop_text,       (void **)&real_stop_text},
    /* 0.19.48：SDL_CreateSystemCursor / SetCursor / DestroyCursor 不再代理（0.19.45 起进游戏后
     * 控件无反应、转不了视角，先撤回这组钩子），指针形状恒为箭头。 */
    /* 0.19.49：SDL 自己那份键鼠状态（见 sdl_input.c 开头），以及 ZL 式窗口查找回落。 */
    {"SDL_GetKeyboardState",           (void *)next_sdl_hook_keyboard_state,     &next_real_kb_state},
    {"SDL_GetModState",                (void *)next_sdl_hook_mod_state,          &next_real_mod_state},
    {"SDL_GetMouseState",              (void *)next_sdl_hook_mouse_state,        &next_real_mouse_state},
    {"SDL_GetGlobalMouseState",        (void *)next_sdl_hook_global_mouse_state, &next_real_global_mouse},
    {"SDL_WarpMouseInWindow",          (void *)next_sdl_hook_warp_mouse,         &next_real_warp},
    {"SDL_GetWindowFromEvent",         (void *)next_sdl_hook_window_from_event,  &next_real_win_from_event},
    {"SDL_GetWindowFromID",            (void *)next_sdl_hook_window_from_id,     &next_real_win_from_id},
    /* 0.19.50：屏幕控件的输入走自己的队列，在游戏取事件时先交出去（见 sdl_input.c）。 */
    {"SDL_PollEvent",                  (void *)next_sdl_hook_poll_event,         &next_real_poll_event},
    {"JNI_OnLoad",                     (void *)hook_onload,          (void **)&real_onload},
};

#define PROXY_COUNT (sizeof(proxies) / sizeof(proxies[0]))
static bool proxied[PROXY_COUNT];

/* 与 FCL sdl_dlopen_hook.c 的 customDlsym 同一规则：SDL_* 只按名字换，不比句柄
 * （0.19.27 真机上代理一次都没命中，句柄比较是可疑点之一）；JNI_OnLoad 是所有 JNI 库都有的
 * 名字，仍要求句柄是我们那份 libSDL3。
 * 两条路径都会走到这里：bytehook 钩住的 dlsym，以及 window.c 里替换掉的 LWJGL ndlsym。
 * 同一次查询可能先后经过两条路径，result 已经是代理时原样返回，不能把代理记成真地址。 */
void *next_sdl_filter_symbol(void *handle, const char *symbol, void *result, const char *via) {
    if (!result || !symbol) return result;
    if (symbol[0] != 'S' && symbol[0] != 'J') return result;
    if (!sdl_ready) {
        /* 游戏 JVM 若加载的是另一份 libpojavexec（不同链接器命名空间），这份里没跑过
         * nativePrepare，代理会静默失效；只记一次，用来区分这种情况。 */
        static bool warned;
        if (!warned && strncmp(symbol, "SDL_", 4) == 0) {
            warned = true;
            next_log(true, "SDL: bridge not ready for %s via %s (%p)",
                     symbol, via, handle);
        }
        return result;
    }
    for (size_t i = 0; i < PROXY_COUNT; i++) {
        if (strcmp(symbol, proxies[i].name) != 0) continue;
        if (result == proxies[i].proxy) return result;
        if (proxies[i].slot == (void **)&real_onload && handle != sdl_handle) return result;
        if (proxies[i].slot && !*proxies[i].slot) *proxies[i].slot = result;
        if (!proxied[i]) {
            proxied[i] = true;
            next_log(true, "SDL: routed %s via %s (%p, SDL %p)",
                     symbol, via, handle, sdl_handle);
        }
        return proxies[i].proxy;
    }
    return result;
}

static void *hook_dlsym(void *handle, const char *symbol) {
    void *result = BYTEHOOK_CALL_PREV(hook_dlsym, dlsym_t, handle, symbol);
    BYTEHOOK_POP_STACK();
    return next_sdl_filter_symbol(handle, symbol, result, "dlsym hook");
}

static bool install_hooks(void) {
    int status = bytehook_init(BYTEHOOK_MODE_AUTOMATIC, false);
    if (status != BYTEHOOK_STATUS_CODE_OK) {
        next_log(true, "SDL: bytehook_init failed (%d)", status);
        return false;
    }
    /* 调用方不限（NULL）：liblwjgl 的 ndlsym、libjvm 找 JNI_OnLoad 都要经过；之后才加载的库
     * bytehook 会自动补上。 */
    if (!bytehook_hook_all(NULL, "dlsym", (void *)hook_dlsym, NULL, NULL)) {
        next_log(true, "SDL: dlsym hook failed");
        return false;
    }
    return true;
}

/* 输入注入（sdl_input.c）用：SDL 函数按名字取，窗口对象直接给出。
 * 走 libc 的 dlsym，绕开上面那个 dlsym 钩子，拿到的是真地址。 */
void *next_sdl_function(const char *name) {
    return (sdl_handle && name) ? dlsym(sdl_handle, name) : NULL;
}

void *next_sdl_window_handle(void) { return sdl_window; }

/* 启动器进程（ART）在游戏 JVM 起来之前调用：加载 SDL、装钩子、选定 dummy 驱动。
 * 返回 0 表示成功，其余为可直接显示的原因编号（细节在 jrelog / 启动日志里）。 */
JNIEXPORT jint JNICALL Java_dev_zpcl_nextlab_PojavSdl_nativePrepare(JNIEnv *env, jclass cls, jstring path) {
    (void)cls;
    if (sdl_ready) return 0;
    if (!path) return 1;
    const char *file = (*env)->GetStringUTFChars(env, path, NULL);
    if (!file) return 1;
    /* RTLD_GLOBAL：SDL 内部的 dynapi 与 LWJGL 都按符号名互查。 */
    void *handle = dlopen(file, RTLD_NOW | RTLD_GLOBAL);
    (*env)->ReleaseStringUTFChars(env, path, file);
    if (!handle) {
        next_log(true, "SDL: cannot open libSDL3 (%s)", dlerror());
        return 2;
    }
    /* dummy 视频驱动：不建 EGL、不碰 Surface，窗口尺寸与交换全由图形桥负责。
     * 必须在 SDL_Init 之前设进环境，游戏里再改就晚了。 */
    setenv("SDL_VIDEO_DRIVER", "dummy", 1);
    sdl_handle = handle;
    if (!install_hooks()) return 3;

    /* ART 这一侧先把 native 方法注册到 org.libsdl.app.*（JNI_OnLoad 自己调一遍，
     * 之后再装隔离钩子，客体加载时就不会重复注册）。 */
    jint (*onload)(JavaVM *, void *) = (jint (*)(JavaVM *, void *))dlsym(handle, "JNI_OnLoad");
    JavaVM *vm = NULL;
    (*env)->GetJavaVM(env, &vm);
    art_vm = vm;
    if (onload) {
        jint version = onload(vm, NULL);
        next_log(false, "SDL: host JNI_OnLoad complete (JNI %#x)", (unsigned)version);
        if ((*env)->ExceptionCheck(env)) {
            next_log(true, "SDL: native method registration failed");
            (*env)->ExceptionDescribe(env);
            (*env)->ExceptionClear(env);
            return 4;
        }
    }
    sdl_ready = true;
    next_log(false, "SDL: dummy video driver, GL bridge active");
    return 0;
}

/* 供调试：当前 SDL 窗口是否已经建出来（启动界面用它决定是否收起加载层）。 */
JNIEXPORT jboolean JNICALL Java_dev_zpcl_nextlab_PojavSdl_nativeWindowReady(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    return sdl_window ? JNI_TRUE : JNI_FALSE;
}
