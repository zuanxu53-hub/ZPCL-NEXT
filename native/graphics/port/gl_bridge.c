/* PojavLauncher ctxbridges/gl_bridge.c (maks, 2022), LGPL-3.0.
 * 本项目改动（2026-11-28）：配对回收窗口、表面与上下文；区分窗口交换成功和 1x1 pbuffer。
 * 0.15：EGL 经上游 egl_loader 从 POJAVEXEC_EGL（缺省 libEGL.so）动态取得，
 * 以便 MobileGlues 这类自带 EGL 层的渲染器接管上下文；POJAV_RENDERER 以 opengles3
 * 开头时创建 ES 3 上下文。原件保存在 upstream/。 */
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <android/native_window.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "bridge.h"
#include "egl_loader.h"
#include "loader_dlopen.h"

#define EGL_OPENGL_ES3_BIT_KHR_ 0x00000040

static __thread gl_render_window_t *currentBundle;
// A replacement EGLSurface starts with the driver default, even if the game
// previously disabled vsync. Only the main window owns this preference.
static int main_interval;
static bool have_main_interval;
static EGLDisplay display = EGL_NO_DISPLAY;

static bool egl_loaded;
static int es_version = 2;

/* 上游 egl_loader 只用 eglGetProcAddress 取入口。EGL 1.4 规定该函数可以不返回核心函数，部分系统
 * libEGL（多见于较老的 Android）确实返回 NULL，于是整张表有空洞、gl_init 失败、glfwInit 返回 false。
 * ZL 的 GLGetProcAddress 先问 eglGetProcAddress、拿不到再 dlsym；这里在上游加载后补齐空缺。 */
#define EGL_ENTRY(name) { #name, (void **)&name##_p }
static const struct { const char *name; void **slot; } egl_entries[] = {
    EGL_ENTRY(eglGetDisplay), EGL_ENTRY(eglInitialize), EGL_ENTRY(eglChooseConfig), EGL_ENTRY(eglGetConfigAttrib),
    EGL_ENTRY(eglBindAPI), EGL_ENTRY(eglCreateContext), EGL_ENTRY(eglDestroyContext),
    EGL_ENTRY(eglCreateWindowSurface), EGL_ENTRY(eglCreatePbufferSurface), EGL_ENTRY(eglDestroySurface),
    EGL_ENTRY(eglMakeCurrent), EGL_ENTRY(eglSwapBuffers), EGL_ENTRY(eglGetError), EGL_ENTRY(eglQuerySurface),
    EGL_ENTRY(eglSwapInterval), EGL_ENTRY(eglTerminate),
};
enum { EGL_REQUIRED = sizeof(egl_entries) / sizeof(egl_entries[0]) };

static bool load_egl(void) {
    const char *wanted = getenv("POJAVEXEC_EGL");
    if (!dlsym_EGL()) {
        next_log(true, "EGL: cannot open %s (%s)", wanted ? wanted : "libEGL.so", dlerror());
        return false;
    }
    void *handle = loader_dlopen((char *)wanted, "libEGL.so", RTLD_LOCAL | RTLD_LAZY);
    int filled = 0;
    char missing[256] = "";
    for (int i = 0; i < EGL_REQUIRED; i++) {
        if (*egl_entries[i].slot) continue;
        if (handle && (*egl_entries[i].slot = dlsym(handle, egl_entries[i].name))) { filled++; continue; }
        size_t used = strlen(missing);
        snprintf(missing + used, sizeof(missing) - used, "%s%s", used ? " " : "", egl_entries[i].name);
    }
    if (!eglGetCurrentContext_p && handle) eglGetCurrentContext_p = dlsym(handle, "eglGetCurrentContext");
    if (!eglGetCurrentSurface_p && handle) eglGetCurrentSurface_p = dlsym(handle, "eglGetCurrentSurface");
    if (!eglReleaseThread_p && handle) eglReleaseThread_p = dlsym(handle, "eglReleaseThread");
    if (filled) next_log(false, "EGL: resolved %d missing core symbols via dlsym", filled);
    /* 自带 EGL 层的渲染器若漏导出某个入口，宁可启动失败也不要跳到空指针。 */
    if (missing[0]) {
        next_log(true, "EGL: %s missing symbol: %s", wanted ? wanted : "libEGL.so", missing);
        return false;
    }
    return true;
}

static bool osmesa;
bool gl_init(void) {
    const char *driver = getenv("ZPCL_OSMESA");
    osmesa = driver != NULL;
    if (osmesa) return next_mesa_init(driver);
    const char *gallium = getenv("GALLIUM_DRIVER");
    if (gallium && !strcmp(gallium, "zink")) {
        if (!next_zink_init()) return false;
        // Never silently substitute system EGL for Mesa.
        const char *egl = getenv("POJAVEXEC_EGL");
        if (!egl || !dlopen(egl, RTLD_NOW | RTLD_LOCAL)) {
            next_log(true, "Zink: Mesa EGL unavailable: %s", dlerror());
            return false;
        }
    }
    if (!egl_loaded) {
        if (!load_egl()) return false;
        egl_loaded = true;
        const char *renderer = getenv("POJAV_RENDERER");
        es_version = renderer && strncmp(renderer, "opengles3", 9) == 0 ? 3 : 2;
    }
    display = eglGetDisplay_p(EGL_DEFAULT_DISPLAY);
    if (display == EGL_NO_DISPLAY) {
        next_log(true, "EGL: eglGetDisplay returned EGL_NO_DISPLAY (0x%04x)", eglGetError_p());
        return false;
    }
    EGLint major = 0, minor = 0;
    if (eglInitialize_p(display, &major, &minor)) {
        next_log(false, "EGL: initialized %d.%d, GLES %d", major, minor, es_version);
        return true;
    }
    next_log(true, "EGL: eglInitialize failed (0x%04x)", eglGetError_p());
    display = EGL_NO_DISPLAY;
    return false;
}

gl_render_window_t *gl_get_current(void) { return currentBundle; }

gl_render_window_t *gl_init_context(gl_render_window_t *share) {
    if (osmesa) return next_mesa_create(share);
    gl_render_window_t *b = calloc(1, sizeof(*b));
    if (!b) return NULL;
    const EGLint renderable = es_version == 3 ? EGL_OPENGL_ES3_BIT_KHR_ : EGL_OPENGL_ES2_BIT;
    /* 先要 8 位模板缓冲，没有再退回不要求模板。 */
    const EGLint configs[2][19] = {
        { EGL_BLUE_SIZE,8, EGL_GREEN_SIZE,8, EGL_RED_SIZE,8, EGL_ALPHA_SIZE,8, EGL_DEPTH_SIZE,24, EGL_STENCIL_SIZE,8,
          EGL_SURFACE_TYPE,EGL_WINDOW_BIT|EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE,renderable, EGL_NONE },
        { EGL_BLUE_SIZE,8, EGL_GREEN_SIZE,8, EGL_RED_SIZE,8, EGL_ALPHA_SIZE,8, EGL_DEPTH_SIZE,24,
          EGL_SURFACE_TYPE,EGL_WINDOW_BIT|EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE,renderable, EGL_NONE },
    };
    const EGLint context[] = { EGL_CONTEXT_CLIENT_VERSION, es_version, EGL_NONE };
    /* num_config 不能要求恰好为 1：MobileGL 的 EGL 层把「全部匹配数」写进 num_config（它有无模板 / 8 位模板
     * 两个配置，于是返回 2），即使 config_size 是 1。之前写的 count == 1 在 MobileGL 下必然失败，
     * 上下文建不出来，游戏在无上下文状态下照跑：有声音、没画面。 */
    EGLint count = 0;
    bool chosen = false;
    for (int i = 0; i < 2 && !chosen; i++)
        chosen = eglChooseConfig_p(display, configs[i], &b->config, 1, &count) && count >= 1 && b->config;
    if (!chosen) {
        next_log(true, "EGL: eglChooseConfig found no RGBA8888 depth24 GLES %d config (0x%04x, count %d)",
                 es_version, eglGetError_p(), count);
    } else if (!eglGetConfigAttrib_p(display, b->config, EGL_NATIVE_VISUAL_ID, &b->format)) {
        next_log(true, "EGL: eglGetConfigAttrib(EGL_NATIVE_VISUAL_ID) failed (0x%04x)", eglGetError_p());
    } else if (!eglBindAPI_p(EGL_OPENGL_ES_API)) {
        next_log(true, "EGL: eglBindAPI(EGL_OPENGL_ES_API) failed (0x%04x)", eglGetError_p());
    } else {
        b->context = eglCreateContext_p(display, b->config, share ? share->context : EGL_NO_CONTEXT, context);
        if (b->context != EGL_NO_CONTEXT) return b;
        next_log(true, "EGL: eglCreateContext failed (0x%04x, GLES %d)", eglGetError_p(), es_version);
    }
    free(b);
    return NULL;
}

static void drop_surface(gl_render_window_t *b) {
    if (b->surface != EGL_NO_SURFACE) eglDestroySurface_p(display, b->surface);
    if (b->nativeSurface) ANativeWindow_release(b->nativeSurface);
    b->surface = EGL_NO_SURFACE;
    b->nativeSurface = NULL;
}

/* 上一帧建窗口表面失败时记下窗口指针和已等待的帧数；窗口换了立刻重试，否则每秒最多重试一次。 */
static ANativeWindow *retry_window;
static int retry_frames;
static int swap_errors;

static void gl_swap_surface(gl_render_window_t *b) {
    drop_surface(b);
    ANativeWindow *next = b->newNativeSurface;
    b->newNativeSurface = NULL;
    if (next) {
        /* 上游不看 setBuffersGeometry 的返回值，照样建窗口表面；这里同样不拿它当门槛，
         * 只把结果记下来 —— 之前它一旦非 0 就静默退化成 1x1 pbuffer，表现为游戏能跑、有声音、没有画面。 */
        int32_t geometry = ANativeWindow_setBuffersGeometry(next, 0, 0, b->format);
        if (geometry != 0) next_log(true, "Surface: setBuffersGeometry(format %d) returned %d, continuing", b->format, geometry);
        b->surface = eglCreateWindowSurface_p(display, b->config, next, NULL);
        if (b->surface != EGL_NO_SURFACE) {
            ANativeWindow_acquire(next);
            b->nativeSurface = next;
            retry_window = NULL; retry_frames = 0;
            next_log(true, "Surface: created %dx%d (format %d)",
                     ANativeWindow_getWidth(next), ANativeWindow_getHeight(next), b->format);
        } else {
            next_log(true, "EGL: eglCreateWindowSurface failed (0x%04x, format %d), using 1x1 pbuffer",
                     eglGetError_p(), b->format);
        }
    }
    if (b->surface == EGL_NO_SURFACE) {
        const EGLint attrs[] = { EGL_WIDTH,1, EGL_HEIGHT,1, EGL_NONE };
        b->surface = eglCreatePbufferSurface_p(display, b->config, attrs);
        if (!next) next_log(true, "Surface: no ANativeWindow, using offscreen 1x1 pbuffer");
        if (retry_window != next) { retry_window = next; retry_frames = 0; }
    }
    b->state = STATE_RENDERER_ALIVE;
}

void gl_setup_window(void) {
    gl_render_window_t *b = (gl_render_window_t *)pojav_environ->mainWindowBundle;
    if (b) {
        b->newNativeSurface = pojav_environ->pojavWindow;
        b->state = STATE_RENDERER_NEW_WINDOW;
    }
}

void gl_make_current(gl_render_window_t *b) {
    if (osmesa) { if (next_mesa_bind(b)) currentBundle = b; return; }
    if (!b) {
        if (eglMakeCurrent_p(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)) currentBundle = NULL;
        return;
    }
    if (!pojav_environ->mainWindowBundle) {
        pojav_environ->mainWindowBundle = (basic_render_window_t *)b;
        gl_setup_window();
    }
    bool replacing = b->surface == EGL_NO_SURFACE || b->state == STATE_RENDERER_NEW_WINDOW;
    if (replacing) {
        if (currentBundle == b) {
            gl_make_current(NULL);
            if (currentBundle == b) return;
        }
        gl_swap_surface(b);
    }
    if (b->surface != EGL_NO_SURFACE && eglMakeCurrent_p(display, b->surface, b->surface, b->context)) {
        currentBundle = b;
        if (replacing && b->nativeSurface && have_main_interval &&
            (void *)b == (void *)pojav_environ->mainWindowBundle)
            eglSwapInterval_p(display, main_interval);
    }
}

bool next_swap_window(void) {
    if (osmesa) return next_mesa_present(currentBundle);
    gl_render_window_t *b = currentBundle;
    if (!b) return false;
    /* 此帧画在旧窗口上。先绑定新窗口，下一帧才可以计作提交。 */
    if (b->state == STATE_RENDERER_NEW_WINDOW) { gl_make_current(b); return false; }
    if (currentBundle != b || b->surface == EGL_NO_SURFACE) return false;
    if (!b->nativeSurface) {
        /* 当前表面是 1x1 pbuffer（窗口表面没建成）：窗口换了立刻重试，否则每秒最多一次，
         * 免得每帧都拆装一次上下文。 */
        ANativeWindow *w = pojav_environ->pojavWindow;
        if (w && (w != retry_window || ++retry_frames >= 60)) {
            retry_window = w; retry_frames = 0;
            b->state = STATE_RENDERER_NEW_WINDOW;
            b->newNativeSurface = w;
            gl_make_current(b);
        }
        return false;
    }
    if (eglSwapBuffers_p(display, b->surface)) return true;
    EGLint error = eglGetError_p();
    if (++swap_errors <= 3 || swap_errors % 300 == 0)
        next_log(true, "EGL: eglSwapBuffers failed (0x%04x, attempt %d)", error, swap_errors);
    if (error == EGL_BAD_SURFACE || error == EGL_BAD_NATIVE_WINDOW) {
        /* 表面和窗口对不上：拿当前窗口重建，而不是直接退回 pbuffer。 */
        b->state = STATE_RENDERER_NEW_WINDOW;
        b->newNativeSurface = pojav_environ->pojavWindow;
        gl_make_current(b);
    }
    return false;
}

/* 只测试默认窗口帧缓冲：必须两点回读吻合且真实 EGLWindowSurface 的交换成功。 */
int next_draw_probe(gl_render_window_t *b, bool reversed) {
    if (currentBundle != b || !b->nativeSurface || b->nativeSurface != pojav_environ->pojavWindow)
        return PROBE_WINDOW;
    EGLint w=0, h=0;
    if (!eglQuerySurface_p(display,b->surface,EGL_WIDTH,&w) ||
        !eglQuerySurface_p(display,b->surface,EGL_HEIGHT,&h) || w<2 || h<1) return PROBE_WINDOW;
    const GLubyte blue[3]={32,96,224}, amber[3]={240,160,32};
    const GLubyte *colors[2]={reversed?amber:blue,reversed?blue:amber};
    glViewport(0,0,w,h);
    glDisable(GL_DITHER);
    glEnable(GL_SCISSOR_TEST);
    for (int i=0; i<2; i++) {
        int start=i?w/2:0, end=i?w:w/2;
        glScissor(start,0,end-start,h);
        glClearColor(colors[i][0]/255.f,colors[i][1]/255.f,colors[i][2]/255.f,1.f);
        glClear(GL_COLOR_BUFFER_BIT);
    }
    glDisable(GL_SCISSOR_TEST);
    for (int i=0; i<2; i++) {
        GLubyte pixel[4]={0};
        glReadPixels(i?w-1-w/4:w/4,h/2,1,1,GL_RGBA,GL_UNSIGNED_BYTE,pixel);
        if (glGetError()!=GL_NO_ERROR) return PROBE_GL;
        for (int k=0; k<3; k++) if (abs((int)pixel[k]-(int)colors[i][k])>4) return PROBE_PIXELS;
    }
    return next_swap_window() ? PROBE_OK : PROBE_SWAP;
}

void gl_swap_interval(int value) {
    if (osmesa) return;
    if (eglSwapInterval_p(display, value) && currentBundle &&
        (void *)currentBundle == (void *)pojav_environ->mainWindowBundle) {
        main_interval = value;
        have_main_interval = true;
    }
}

void next_destroy_context(gl_render_window_t *b) {
    if (b == currentBundle) gl_make_current(NULL);
    if ((void *)b == (void *)pojav_environ->mainWindowBundle) {
        pojav_environ->mainWindowBundle = NULL;
        have_main_interval = false;
    }
    if (osmesa) { next_mesa_destroy(b); return; }
    drop_surface(b);
    eglDestroyContext_p(display, b->context);
    free(b);
}

void next_terminate_display(void) {
    if (display != EGL_NO_DISPLAY) eglTerminate_p(display);
    /* Surface 回收可能发生在 ART 线程；不要释放其余 EGL 客户的线程状态。 */
    currentBundle = NULL;
    display = EGL_NO_DISPLAY;
}

static void gl4esi_get_display_dimensions(int *width, int *height) {
    gl_render_window_t *b = currentBundle;
    if (osmesa) { next_surface_size(width, height); return; }
    if (!b || !eglQuerySurface_p(display, b->surface, EGL_WIDTH, width) ||
               !eglQuerySurface_p(display, b->surface, EGL_HEIGHT, height)) *width = *height = 0;
}

JNIEXPORT void JNICALL Java_org_lwjgl_opengl_PojavRendererInit_nativeInitGl4esInternals(
        JNIEnv *env, jclass clazz, jobject provider) {
    (void)clazz;
    if (!provider) return;
    jclass type = (*env)->GetObjectClass(env, provider);
    if (!type) return;
    jmethodID lookup = (*env)->GetMethodID(env, type, "getFunctionAddress", "(Ljava/lang/CharSequence;)J");
    if (!lookup) return;
    jstring name = (*env)->NewStringUTF(env, "set_getmainfbsize");
    if (!name) return;
    jlong address = (*env)->CallLongMethod(env, provider, lookup, name);
    if (address && !(*env)->ExceptionCheck(env)) {
        void (*install)(void (*)(int *, int *)) = (void *)(uintptr_t)address;
        install(gl4esi_get_display_dimensions);
    }
}
