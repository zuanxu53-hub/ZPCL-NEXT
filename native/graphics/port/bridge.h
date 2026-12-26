#pragma once
#include <stdbool.h>
#include <stdint.h>
#include <jni.h>
#include "environ/environ.h"
#include "ctxbridges/gl_bridge.h"

/* 由固定提交的客体 GLFW 通过 LWJGL 按名称解析，不属于 ART JNI。 */
JNIEXPORT int pojavInit(void);
JNIEXPORT void *pojavCreateContext(void *share);
JNIEXPORT void *pojavGetCurrentContext(void);
JNIEXPORT void pojavMakeCurrent(void *window);
JNIEXPORT void pojavSetWindowHint(int hint, int value);
JNIEXPORT void pojavSwapInterval(int value);
JNIEXPORT void pojavSwapBuffers(void *window);
JNIEXPORT void pojavTerminate(void);
JNIEXPORT void pojavStartPumping(void);
JNIEXPORT void pojavPumpEvents(void *window);
JNIEXPORT void pojavStopPumping(void);

bool next_zink_init(void);
bool next_mesa_init(const char *driver);
gl_render_window_t *next_mesa_create(gl_render_window_t *share);
bool next_mesa_bind(gl_render_window_t *b);
bool next_mesa_present(gl_render_window_t *b);
void next_mesa_destroy(gl_render_window_t *b);
bool next_swap_window(void);
void next_destroy_context(gl_render_window_t *bundle);
void next_terminate_display(void);

/* SDL 侧入口（sdl_bridge.c）：语义与 GLFW 的 pojav* 一致，多一层登记表校验。 */
void *next_sdl_create_context(void);
bool next_sdl_make_current(void *bundle);
bool next_sdl_swap(void *bundle);
void next_sdl_destroy_context(void *bundle);
/* 符号解析出口：result 是真地址，名字在 SDL 代理表里就换成代理返回。via 只用于日志。 */
void *next_sdl_filter_symbol(void *handle, const char *symbol, void *result, const char *via);
/* 当前绑定窗口的像素尺寸；没有窗口时为 0。 */
void next_surface_size(int *width, int *height);
/* SDL 侧给输入注入（sdl_input.c）用的两个出口：按名字取 SDL 函数、当前 SDL 窗口对象。 */
void *next_sdl_function(const char *name);
void *next_sdl_window_handle(void);
/* sdl_input.c 维护的输入状态；sdl_bridge.c 把游戏对这些 SDL 查询的调用代理过来。
 * next_real_* 由代理表写入真地址。类型用 void* / 基本类型，免得这里引 SDL 头。 */
extern void *next_real_kb_state, *next_real_mod_state, *next_real_mouse_state, *next_real_global_mouse,
            *next_real_warp, *next_real_win_from_event, *next_real_win_from_id, *next_real_poll_event;
const bool *next_sdl_hook_keyboard_state(int *numkeys);
uint16_t next_sdl_hook_mod_state(void);
uint32_t next_sdl_hook_mouse_state(float *x, float *y);
uint32_t next_sdl_hook_global_mouse_state(float *x, float *y);
int next_draw_probe(gl_render_window_t *bundle, bool reversed);
enum { PROBE_OK=1, PROBE_STALE=-1, PROBE_BUSY=-2, PROBE_EGL=-3, PROBE_WINDOW=-4,
       PROBE_GL=-5, PROBE_PIXELS=-6, PROBE_SWAP=-7 };

bool next_guest_load(JavaVM *vm, JNIEnv *env);
bool next_guest_bridge(JNIEnv *env);
/* 同时写 logcat（jrelog）和 stderr；游戏进程的 stderr 已 dup 到启动日志文件。 */
void next_log(bool error, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
bool next_guest_active(void);
bool next_input_ready(void);
bool next_grabbed(void);
void next_input_clear(void);
void next_input_size(int width, int height);
bool next_input_event(int kind, int a, int b, int c, int d, double x, double y);
void updateMonitorSize(int width, int height);
#define NEXT_CURSOR 1
#define NEXT_KEY 2
#define NEXT_BUTTON 3
#define NEXT_CHAR 4
#define NEXT_SCROLL 5
/* 相对位移（抓鼠转视角）：在 GLFW 线程上叠加到当前光标，游戏 glfwSetCursorPos 居中后也不会跳。照 ZL 的 sendCursorDelta。 */
#define NEXT_CURSOR_REL 7
