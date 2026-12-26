/* 屏幕控件 → SDL 事件（Minecraft 26.3 用 SDL 收键鼠，Pojav 那套 GLFW 回调在这里没用）。
 *
 * 26.3 的 SDLEventHandler 逐条读 SDL_Event：键盘用 scancode（InputConstants.KEY_W 就是 26）、
 * 视角用 SDL_MouseMotionEvent 的 xrel/yrel、点击用 button、滚轮用 wheel。这里按原样造事件，
 * 用 SDL_PushEvent 排进游戏自己那条队列，游戏完全不区分是不是真的硬件输入。
 *
 * windowID 必须属于游戏建的那个窗口：getWindowHandle 走 SDL_GetWindowFromID，拿不到句柄时
 * 整条事件会被丢掉（onMove / keyPress 都会先比 handle）。
 *
 * LGPL-3.0（与 native/graphics/port 其余文件一致）；SDL3 本体为 zlib。
 */
#include <jni.h>
#include <stdbool.h>
#include <stdint.h>
#include <string.h>
#include <pthread.h>
#include <SDL3/SDL_events.h>
#include <SDL3/SDL_keycode.h>
#include <SDL3/SDL_mouse.h>
#include <SDL3/SDL_scancode.h>
#include "bridge.h"
#include "input_snapshot.h"

/* ---- 0.19.49：照 ZL / FCL 补上 SDL 自己那份输入状态 ----
 * ZL、FCL 用的是 SDL 的 Android 视频驱动，输入走 SDLActivity.onNativeMouse / onNativeKeyDown →
 * SDL_SendMouseMotion / SDL_SendKeyboardKey，SDL 内部的键盘表、鼠标坐标、修饰键都会跟着变。
 * 我们是 dummy 驱动（Android_Window 永远为空，onNative* 全部空转），只能 SDL_PushEvent，
 * 这些状态 SDL 不知道，而 26.3 恰恰会去查：
 *   - 鼠标点击带的修饰键取自 SDL_GetModState（物品栏 Shift 点击）；
 *   - InputConstants.isKeyDown 取自 SDL_GetKeyboardState；
 *   - 换界面时 resyncMousePosition 取 SDL_GetGlobalMouseState / SDL_GetMouseState；
 *   - 进出菜单时 SDL_WarpMouseInWindow 把指针放回窗口中央。
 * 这里自己记一份，sdl_bridge.c 把上述查询代理到下面几个 next_sdl_hook_*，与真状态合并后返回；
 * WarpMouse 记下目标点，Java 侧把虚拟指针挪过去，两边看到的指针位置才一致。 */
static KeyWord key_down[KEY_WORDS(SDL_SCANCODE_COUNT)];
static _Thread_local bool key_merged[SDL_SCANCODE_COUNT];
static volatile float mouse_x, mouse_y;
static volatile uint32_t mouse_buttons;
static volatile int warp_seq;
static volatile float warp_x, warp_y;

static uint16_t mod_from_keys(void) {
    // SDL modifier scancodes occupy consecutive bits 224..231.
    _Static_assert(SDL_SCANCODE_LCTRL == 224 && SDL_SCANCODE_RGUI == 231, "SDL modifier layout");
    uint64_t mods = atomic_load_explicit(&key_down[224 / 64], memory_order_relaxed);
    uint16_t m = 0;
    if (mods & (UINT64_C(1) << (SDL_SCANCODE_LSHIFT % 64))) m |= SDL_KMOD_LSHIFT;
    if (mods & (UINT64_C(1) << (SDL_SCANCODE_RSHIFT % 64))) m |= SDL_KMOD_RSHIFT;
    if (mods & (UINT64_C(1) << (SDL_SCANCODE_LCTRL % 64)))  m |= SDL_KMOD_LCTRL;
    if (mods & (UINT64_C(1) << (SDL_SCANCODE_RCTRL % 64)))  m |= SDL_KMOD_RCTRL;
    if (mods & (UINT64_C(1) << (SDL_SCANCODE_LALT % 64)))   m |= SDL_KMOD_LALT;
    if (mods & (UINT64_C(1) << (SDL_SCANCODE_RALT % 64)))   m |= SDL_KMOD_RALT;
    if (mods & (UINT64_C(1) << (SDL_SCANCODE_LGUI % 64)))   m |= SDL_KMOD_LGUI;
    if (mods & (UINT64_C(1) << (SDL_SCANCODE_RGUI % 64)))   m |= SDL_KMOD_RGUI;
    return m;
}

typedef const bool *(*kb_state_t)(int *);
typedef uint16_t (*mod_state_t)(void);
typedef uint32_t (*mouse_state_t)(float *, float *);
typedef void (*warp_t)(SDL_Window *, float, float);
typedef SDL_Window *(*win_from_event_t)(const SDL_Event *);
typedef SDL_Window *(*win_from_id_t)(uint32_t);
typedef bool (*win_pos_t)(SDL_Window *, int *, int *);
void *next_real_kb_state, *next_real_mod_state, *next_real_mouse_state, *next_real_global_mouse,
     *next_real_warp, *next_real_win_from_event, *next_real_win_from_id;

const bool *next_sdl_hook_keyboard_state(int *numkeys) {
    int n = 0;
    const bool *real = next_real_kb_state ? ((kb_state_t)next_real_kb_state)(&n) : NULL;
    merge_pressed(key_merged, SDL_SCANCODE_COUNT, real, n, key_down);
    if (numkeys) *numkeys = SDL_SCANCODE_COUNT;
    return key_merged;
}

uint16_t next_sdl_hook_mod_state(void) {
    uint16_t real = next_real_mod_state ? ((mod_state_t)next_real_mod_state)() : 0;
    return real | mod_from_keys();
}

uint32_t next_sdl_hook_mouse_state(float *x, float *y) {
    if (x) *x = mouse_x;
    if (y) *y = mouse_y;
    return mouse_buttons;
}

/* 26.3 拿全局坐标减 SDL_GetWindowPosition；dummy 的窗口位置不一定是 0，这里加回去。 */
uint32_t next_sdl_hook_global_mouse_state(float *x, float *y) {
    int wx = 0, wy = 0;
    static _Thread_local win_pos_t pos;
    if (!pos) pos = (win_pos_t)next_sdl_function("SDL_GetWindowPosition");
    SDL_Window *win = (SDL_Window *)next_sdl_window_handle();
    if (pos && win && !pos(win, &wx, &wy)) { wx = 0; wy = 0; }
    if (x) *x = mouse_x + (float)wx;
    if (y) *y = mouse_y + (float)wy;
    return mouse_buttons;
}

void next_sdl_hook_warp_mouse(SDL_Window *win, float x, float y) {
    mouse_x = x; mouse_y = y;
    warp_x = x; warp_y = y;
    __atomic_add_fetch(&warp_seq, 1, __ATOMIC_SEQ_CST);
    if (next_real_warp) ((warp_t)next_real_warp)(win, x, y);
}

/* 与 ZL sdl_hook.c 相同：按事件 / ID 找不到窗口时回落到游戏那唯一的窗口，事件不至于被丢。 */
SDL_Window *next_sdl_hook_window_from_event(const SDL_Event *e) {
    SDL_Window *w = next_real_win_from_event ? ((win_from_event_t)next_real_win_from_event)(e) : NULL;
    return w ? w : (SDL_Window *)next_sdl_window_handle();
}

SDL_Window *next_sdl_hook_window_from_id(uint32_t id) {
    SDL_Window *w = next_real_win_from_id ? ((win_from_id_t)next_real_win_from_id)(id) : NULL;
    return (w || !id) ? w : (SDL_Window *)next_sdl_window_handle();
}

/* Java 轮询：游戏把指针挪到了哪（进出菜单时居中）。seq 变了才返回 true。 */
JNIEXPORT jboolean JNICALL Java_dev_zpcl_nextlab_PojavInput_nativeTakeWarp(
        JNIEnv *env, jclass cls, jfloatArray out) {
    (void)cls;
    static int seen;
    int now = __atomic_load_n(&warp_seq, __ATOMIC_SEQ_CST);
    if (now == seen || !out || (*env)->GetArrayLength(env, out) < 2) return JNI_FALSE;
    seen = now;
    jfloat v[2] = { warp_x, warp_y };
    (*env)->SetFloatArrayRegion(env, out, 0, 2, v);
    return JNI_TRUE;
}

/* 游戏窗口（= 窗口表面缓冲）的像素尺寸；开了分辨率缩放时比屏幕小，触摸坐标要按它换算。 */
JNIEXPORT jboolean JNICALL Java_dev_zpcl_nextlab_PojavInput_nativeGameSize(
        JNIEnv *env, jclass cls, jintArray out) {
    (void)cls;
    int w = 0, h = 0;
    next_surface_size(&w, &h);
    if (w <= 0 || h <= 0 || !out || (*env)->GetArrayLength(env, out) < 2) return JNI_FALSE;
    jint v[2] = { w, h };
    (*env)->SetIntArrayRegion(env, out, 0, 2, v);
    return JNI_TRUE;
}


typedef uint32_t (*window_id_t)(SDL_Window *);
static _Thread_local window_id_t get_window_id;

/* 只解析一次；nativePrepare 之前调用时 sdl_handle 还没建立，返回 false 让上层静默重试。 */
static bool resolve(void) {
    if (!get_window_id) get_window_id = (window_id_t)next_sdl_function("SDL_GetWindowID");
    return get_window_id != NULL;
}

static uint32_t current_window_id(void) {
    SDL_Window *win = (SDL_Window *)next_sdl_window_handle();
    return (win && get_window_id) ? get_window_id(win) : 0;
}

/* ---- 0.19.50：自己的输入队列，经 SDL_PollEvent 代理交给游戏 ----
 * 0.19.49 之前用 SDL_PushEvent 塞进 SDL 那条队列，真机上菜单和人物都收不到。dummy 驱动下这条
 * 路上能丢事件的环节太多（事件开关、过滤器、窗口 ID 查找、pumpEvents 里的 SDL_FlushEvents），
 * 而且无从得知丢在哪。改成：控件线程只往这里排队，游戏每帧 SDL_PollEvent 时（代理在
 * sdl_bridge.c）先从这里取，取空了再走真 SDL。windowID 在交出去的那一刻才填，
 * 窗口没建好之前按下的键也不会因为 ID 为 0 被扔掉。
 * 另外 dummy 窗口不一定发过 FOCUS_GAINED，26.3 的 Window.focused 只认这条事件；第一次取事件时
 * 补发一条，并吞掉 dummy 自己发的 FOCUS_LOST（窗口始终在前台）。 */
#define QUEUE_CAP 1024
static SDL_Event queue_buf[QUEUE_CAP];
static unsigned queue_head, queue_tail;
static atomic_bool queue_has_events;
static pthread_mutex_t queue_lock = PTHREAD_MUTEX_INITIALIZER;
static bool focus_sent;
static atomic_bool poll_started;
void *next_real_poll_event;
typedef bool (*poll_event_t)(SDL_Event *);
typedef uint64_t (*ticks_ns_t)(void);

static const char *kind_name(uint32_t t) {
    switch (t) {
        case SDL_EVENT_KEY_DOWN: return "key down";
        case SDL_EVENT_KEY_UP: return "key up";
        case SDL_EVENT_MOUSE_MOTION: return "mouse motion";
        case SDL_EVENT_MOUSE_BUTTON_DOWN: return "mouse down";
        case SDL_EVENT_MOUSE_BUTTON_UP: return "mouse up";
        case SDL_EVENT_MOUSE_WHEEL: return "scroll";
        case SDL_EVENT_TEXT_INPUT: return "text";
        default: return "other";
    }
}
static int kind_slot(uint32_t t) {
    switch (t) {
        case SDL_EVENT_KEY_DOWN: case SDL_EVENT_KEY_UP: return 0;
        case SDL_EVENT_MOUSE_MOTION: return 1;
        case SDL_EVENT_MOUSE_BUTTON_DOWN: case SDL_EVENT_MOUSE_BUTTON_UP: return 2;
        case SDL_EVENT_MOUSE_WHEEL: return 3;
        default: return 4;
    }
}

/* 只记前几条，够判断链路通不通，不刷屏。 */
static int queued_logged[5], delivered_logged[5];

static void no_window(void) {
    static int n;
    if (n++ < 3) next_log(true, "SDL input: event dropped, no window ID");
}

static bool enqueue(const SDL_Event *ev) {
    bool ok;
    pthread_mutex_lock(&queue_lock);
    unsigned next = (queue_tail + 1) % QUEUE_CAP;
    ok = next != queue_head;
    if (ok) {
        queue_buf[queue_tail] = *ev;
        if (queue_tail == queue_head) atomic_store(&queue_has_events, true);
        queue_tail = next;
    }
    pthread_mutex_unlock(&queue_lock);
    int k = kind_slot(ev->type);
    if (queued_logged[k] < 2) {
        queued_logged[k]++;
        next_log(false, "SDL input: %s (polling %s, window %p)%s", kind_name(ev->type),
                 atomic_load(&poll_started) ? "active" : "inactive", next_sdl_window_handle(), ok ? "" : ", dropped (queue full)");
    }
    return ok;
}

static bool dequeue(SDL_Event *out) {
    if (!atomic_load(&queue_has_events)) return false;
    bool ok = false;
    pthread_mutex_lock(&queue_lock);
    if (queue_head != queue_tail) {
        *out = queue_buf[queue_head];
        queue_head = (queue_head + 1) % QUEUE_CAP;
        if (queue_head == queue_tail) atomic_store(&queue_has_events, false);
        ok = true;
    }
    pthread_mutex_unlock(&queue_lock);
    return ok;
}

static bool queue_empty(void) {
    return !atomic_load(&queue_has_events);
}

static uint64_t now_ns(void) {
    static _Thread_local ticks_ns_t ticks;
    if (!ticks) ticks = (ticks_ns_t)next_sdl_function("SDL_GetTicksNS");
    return ticks ? ticks() : 0;
}

/* 把排队时留空的 windowID 填上；SDL_Event 各输入类型的 windowID 都在同一偏移（common 后第一个字段）。 */
static void stamp(SDL_Event *e, uint32_t id) {
    e->common.timestamp = now_ns();
    switch (e->type) {
        case SDL_EVENT_KEY_DOWN: case SDL_EVENT_KEY_UP: e->key.windowID = id; break;
        case SDL_EVENT_MOUSE_MOTION: e->motion.windowID = id; break;
        case SDL_EVENT_MOUSE_BUTTON_DOWN: case SDL_EVENT_MOUSE_BUTTON_UP: e->button.windowID = id; break;
        case SDL_EVENT_MOUSE_WHEEL: e->wheel.windowID = id; break;
        case SDL_EVENT_TEXT_INPUT: e->text.windowID = id; break;
        default: break;
    }
}

/* ---- 0.19.51：窗口尺寸告诉游戏 ----
 * 26.3 窗口模式下 setWindowSizeAndPosition 先把 Window.width/height 记成存档里的 854x480，
 * 再调 SDL_SetWindowSize；我们吞掉了这次调用（窗口必须等于设备表面），dummy 也就不会发
 * WINDOW_RESIZED，游戏的 width/height 永远停在 854x480。而 MouseHandler 把指针换算成界面坐标
 * 用的正是它：xpos × guiScaledWidth / width。我们发的是表面像素（比如 2400），于是菜单里点哪
 * 都被放大近 3 倍落到屏幕外；进出菜单时指针也被放回 (427,240) 而不是屏幕中央。
 * 这里补发 RESIZED + PIXEL_SIZE_CHANGED（都带表面尺寸），让游戏的窗口尺寸与帧缓冲、与我们发的
 * 坐标三者一致。SetWindowSize 被吞、表面尺寸变化时都会再报一次。 */
static atomic_bool resize_pending = true;
static int reported_w, reported_h;
static SDL_Event pending_window_events[2];
static int pending_window_count;

void next_sdl_note_resize(void) { resize_pending = 1; }

static bool take_window_event(SDL_Event *ev, uint32_t id) {
    if (pending_window_count == 0) {
        int w = 0, h = 0;
        next_surface_size(&w, &h);
        if (w <= 0 || h <= 0) return false;
        if (w == reported_w && h == reported_h && !atomic_load(&resize_pending)) return false;
        atomic_store(&resize_pending, false);
        if (reported_w != w || reported_h != h)
            next_log(false, "SDL input: window size %dx%d", w, h);
        reported_w = w; reported_h = h;
        for (int i = 0; i < 2; i++) {
            SDL_Event *e = &pending_window_events[i];
            memset(e, 0, sizeof(*e));
            e->type = i == 0 ? SDL_EVENT_WINDOW_RESIZED : SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED;
            e->window.data1 = w;
            e->window.data2 = h;
        }
        pending_window_count = 2;
    }
    *ev = pending_window_events[2 - pending_window_count];
    pending_window_count--;
    ev->common.timestamp = now_ns();
    ev->window.windowID = id;
    return true;
}

bool next_sdl_hook_poll_event(SDL_Event *ev) {
    if (!atomic_load_explicit(&poll_started, memory_order_relaxed)) {
        atomic_store_explicit(&poll_started, true, memory_order_relaxed);
        next_log(false, "SDL input: SDL_PollEvent active");
    }
    resolve();
    uint32_t id = current_window_id();
    if (!ev) return (id && !queue_empty()) || (next_real_poll_event && ((poll_event_t)next_real_poll_event)(NULL));
    if (id && take_window_event(ev, id)) return true;
    if (id && !focus_sent) {
        focus_sent = true;
        memset(ev, 0, sizeof(*ev));
        ev->type = SDL_EVENT_WINDOW_FOCUS_GAINED;
        ev->common.timestamp = now_ns();
        ev->window.windowID = id;
        /* 紧跟一条鼠标进入窗口，放到自己队列最前面不必要，排在后面即可。 */
        SDL_Event enter;
        memset(&enter, 0, sizeof(enter));
        enter.type = SDL_EVENT_WINDOW_MOUSE_ENTER;
        enter.window.windowID = id;
        enqueue(&enter);
        next_log(false, "SDL input: restored focus (window %u)", id);
        return true;
    }
    if (id && dequeue(ev)) {
        if (ev->type == SDL_EVENT_WINDOW_MOUSE_ENTER) { ev->common.timestamp = now_ns(); ev->window.windowID = id; return true; }
        stamp(ev, id);
        int k = kind_slot(ev->type);
        if (delivered_logged[k] < 2) {
            delivered_logged[k]++;
            void *w = next_real_win_from_event
                ? ((SDL_Window *(*)(const SDL_Event *))next_real_win_from_event)(ev) : NULL;
            next_log(false, "SDL input: delivered %s (window %u -> %p, game %p)",
                     kind_name(ev->type), id, w, next_sdl_window_handle());
        }
        return true;
    }
    if (!next_real_poll_event) return false;
    for (;;) {
        bool got = ((poll_event_t)next_real_poll_event)(ev);
        if (!got) return false;
        if (ev->type == SDL_EVENT_WINDOW_FOCUS_LOST) {
            static bool told;
            if (!told) { told = true; next_log(false, "SDL input: ignored dummy focus loss"); }
            continue;
        }
        /* dummy 自己发的尺寸事件也只能是设备表面，否则游戏又记回别的尺寸。 */
        if (ev->type == SDL_EVENT_WINDOW_RESIZED || ev->type == SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED) {
            int w = 0, h = 0;
            next_surface_size(&w, &h);
            if (w > 0 && h > 0 && (ev->window.data1 != w || ev->window.data2 != h)) {
                next_log(false, "SDL input: dummy size %dx%d -> surface %dx%d",
                         (int)ev->window.data1, (int)ev->window.data2, w, h);
                ev->window.data1 = w; ev->window.data2 = h;
            }
        }
        /* 窗口被最小化/隐藏（dummy 偶尔会发）同样不让游戏知道：窗口始终在前台。 */
        if (ev->type == SDL_EVENT_WINDOW_MINIMIZED || ev->type == SDL_EVENT_WINDOW_HIDDEN) continue;
        return true;
    }
}

JNIEXPORT jboolean JNICALL Java_dev_zpcl_nextlab_PojavInput_nativeKey(
        JNIEnv *env, jclass cls, jint scancode, jint keycode, jint mod, jboolean down, jboolean repeat) {
    (void)env; (void)cls;
    if (!resolve()) return JNI_FALSE;
    uint32_t id = current_window_id();
    if (!id) { no_window(); return JNI_FALSE; }
    SDL_Event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = down ? SDL_EVENT_KEY_DOWN : SDL_EVENT_KEY_UP;
    ev.key.windowID = id;
    ev.key.which = 0;
    ev.key.scancode = (SDL_Scancode)scancode;
    ev.key.key = (SDL_Keycode)keycode;
    if (scancode > 0 && scancode < SDL_SCANCODE_COUNT) set_pressed(key_down, (unsigned)scancode, down != JNI_FALSE);
    ev.key.mod = (SDL_Keymod)(mod | mod_from_keys());
    ev.key.down = down ? true : false;
    ev.key.repeat = repeat;
    return enqueue(&ev) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_dev_zpcl_nextlab_PojavInput_nativeMouseMove(
        JNIEnv *env, jclass cls, jfloat x, jfloat y, jfloat xrel, jfloat yrel) {
    (void)env; (void)cls;
    if (!resolve()) return JNI_FALSE;
    uint32_t id = current_window_id();
    if (!id) { no_window(); return JNI_FALSE; }
    SDL_Event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = SDL_EVENT_MOUSE_MOTION;
    ev.motion.windowID = id;
    ev.motion.which = 0;
    mouse_x = x; mouse_y = y;
    ev.motion.state = mouse_buttons;
    ev.motion.x = x;
    ev.motion.y = y;
    ev.motion.xrel = xrel;
    ev.motion.yrel = yrel;
    return enqueue(&ev) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_dev_zpcl_nextlab_PojavInput_nativeMouseButton(
        JNIEnv *env, jclass cls, jint button, jboolean down, jfloat x, jfloat y) {
    (void)env; (void)cls;
    if (!resolve()) return JNI_FALSE;
    uint32_t id = current_window_id();
    if (!id) { no_window(); return JNI_FALSE; }
    SDL_Event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = down ? SDL_EVENT_MOUSE_BUTTON_DOWN : SDL_EVENT_MOUSE_BUTTON_UP;
    ev.button.windowID = id;
    ev.button.which = 0;
    ev.button.button = (uint8_t)button; /* 1 左 2 中 3 右，与 SDL 一致 */
    if (button >= 1 && button <= 5) {
        uint32_t bit = SDL_BUTTON_MASK(button);
        mouse_buttons = down ? (mouse_buttons | bit) : (mouse_buttons & ~bit);
    }
    mouse_x = x; mouse_y = y;
    ev.button.down = down ? true : false;
    ev.button.clicks = 1;
    ev.button.x = x;
    ev.button.y = y;
    return enqueue(&ev) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_dev_zpcl_nextlab_PojavInput_nativeMouseWheel(
        JNIEnv *env, jclass cls, jfloat x, jfloat y) {
    (void)env; (void)cls;
    if (!resolve()) return JNI_FALSE;
    uint32_t id = current_window_id();
    if (!id) { no_window(); return JNI_FALSE; }
    SDL_Event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = SDL_EVENT_MOUSE_WHEEL;
    ev.wheel.windowID = id;
    ev.wheel.which = 0;
    ev.wheel.x = x;
    ev.wheel.y = y;
    ev.wheel.direction = SDL_MOUSEWHEEL_NORMAL;
    return enqueue(&ev) ? JNI_TRUE : JNI_FALSE;
}

/* 聊天/告示牌等要逐字符：SDL 的文本事件是额外的 SDL_EVENT_TEXT_INPUT，键盘事件不产生文字。 */
JNIEXPORT jboolean JNICALL Java_dev_zpcl_nextlab_PojavInput_nativeText(
        JNIEnv *env, jclass cls, jstring text) {
    (void)cls;
    if (!resolve() || !text) return JNI_FALSE;
    uint32_t id = current_window_id();
    if (!id) { no_window(); return JNI_FALSE; }
    const char *utf8 = (*env)->GetStringUTFChars(env, text, NULL);
    if (!utf8) return JNI_FALSE;
    /* SDL_TextInputEvent.text 是指针，事件里存的是这份地址，必须活到游戏取走事件为止；
     * 用几个槽轮换，不 free，也不会被下一串覆盖。 */
    static char slots[64][128];
    static unsigned next;
    char *slot = slots[next++ & 63];
    size_t n = strlen(utf8);
    if (n >= 128) n = 127;
    memcpy(slot, utf8, n);
    slot[n] = '\0';
    (*env)->ReleaseStringUTFChars(env, text, utf8);
    SDL_Event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = SDL_EVENT_TEXT_INPUT;
    ev.text.windowID = id;
    ev.text.text = slot;
    return enqueue(&ev) ? JNI_TRUE : JNI_FALSE;
}
