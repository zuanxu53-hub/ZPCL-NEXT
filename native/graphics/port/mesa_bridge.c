// SPDX-License-Identifier: GPL-3.0-or-later
// GLFW and SDL share the render lock and the same per-context OSMesa storage.
#include <android/native_window.h>
#include <GLES2/gl2.h>
#include <dlfcn.h>
#include <inttypes.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>
#include "bridge.h"

typedef struct {
    gl_render_window_t base;
    uint32_t *pixels;
    int width, height;
} MesaWindow;

static void *(*create_context)(GLenum, GLint, GLint, GLint, void *);
static GLboolean (*make_current)(void *, void *, GLenum, GLsizei, GLsizei);
static void (*pixel_store)(GLint, GLint);
static void (*destroy_context)(void *);
static void (*finish_frame)(void);
static int (*server_main)(int, const char **);
static void (*server_swap)(void);
static ANativeWindow *server_window;
static atomic_bool server_stopped;
static bool server_started;

bool next_zink_init(void) {
    static void *vulkan;
    if (!vulkan) vulkan = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (!vulkan) {
        next_log(true, "Zink: Vulkan loader unavailable: %s", dlerror());
        return false;
    }
    char ptr[2 * sizeof(uintptr_t) + 1];
    snprintf(ptr, sizeof(ptr), "%" PRIxPTR, (uintptr_t)vulkan);
    return setenv("VULKAN_PTR", ptr, 1) == 0;
}

// vtest owns its ES context and presents on its own thread. Do not bind it on the game thread.
static void *run_server(void *arg) {
    ANativeWindow *window = arg;
    EGLDisplay d = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    EGLConfig cfg;
    EGLint count;
    EGLSurface surface = EGL_NO_SURFACE;
    EGLContext context = EGL_NO_CONTEXT;
    const EGLint attrs[] = { EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE, 0x40,
        EGL_RED_SIZE,8, EGL_GREEN_SIZE,8, EGL_BLUE_SIZE,8, EGL_ALPHA_SIZE,8, EGL_NONE };
    const EGLint es3[] = { EGL_CONTEXT_CLIENT_VERSION,3, EGL_NONE };
    if (d != EGL_NO_DISPLAY && eglInitialize(d, NULL, NULL) &&
        eglChooseConfig(d, attrs, &cfg, 1, &count) && count > 0) {
        surface = eglCreateWindowSurface(d, cfg, window, NULL);
        context = eglCreateContext(d, cfg, EGL_NO_CONTEXT, es3);
    }
    if (context && surface && eglMakeCurrent(d, surface, surface, context)) {
        const char *args[] = {"vtest", "--no-loop-or-fork", "--use-gles", NULL};
        next_log(false, "VirGL: starting local GLES service");
        server_main(3, args);
        eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    } else next_log(true, "VirGL: EGL setup failed (0x%04x)", eglGetError());
    atomic_store(&server_stopped, true);
    if (context) eglDestroyContext(d, context);
    if (surface) eglDestroySurface(d, surface);
    ANativeWindow_release(window);
    return NULL;
}

static bool start_server(void) {
    if (atomic_load(&server_stopped)) return false;
    const char *socket = getenv("VTEST_SOCKET_NAME");
    if (!socket || !pojav_environ->pojavWindow) return false;
    if (server_started) {
        struct stat info;
        return !stat(socket, &info) && S_ISSOCK(info.st_mode);
    }
    void *server = dlopen("libvirgl_test_server.so", RTLD_NOW | RTLD_LOCAL);
    if (!server || !(server_main = dlsym(server, "vtest_main")) ||
        !(server_swap = dlsym(server, "vtest_swap_buffers"))) {
        next_log(true, "VirGL: cannot load service: %s", dlerror());
        return false;
    }
    unlink(socket);
    pthread_t thread;
    server_window = pojav_environ->pojavWindow;
    ANativeWindow_acquire(server_window);
    if (pthread_create(&thread, NULL, run_server, server_window) != 0) {
        ANativeWindow_release(server_window);
        return false;
    }
    pthread_detach(thread);
    server_started = true;
    for (int i = 0; i < 200 && !atomic_load(&server_stopped); ++i) {
        struct stat info;
        if (!stat(socket, &info) && S_ISSOCK(info.st_mode)) return true;
        usleep(10000);
    }
    next_log(true, "VirGL: local socket not ready");
    return false;
}

bool next_mesa_init(const char *driver) {
    const char *path = getenv("POJAV_GL_LIBRARY");
    if (!path) return false;
    void *lib = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!lib || !(create_context = dlsym(lib, "OSMesaCreateContextExt")) ||
        !(make_current = dlsym(lib, "OSMesaMakeCurrent")) ||
        !(pixel_store = dlsym(lib, "OSMesaPixelStore")) ||
        !(destroy_context = dlsym(lib, "OSMesaDestroyContext")) ||
        !(finish_frame = dlsym(lib, "glFinish"))) {
        next_log(true, "OSMesa: cannot load %s: %s", path, dlerror());
        return false;
    }
    next_log(false, "OSMesa: driver %s", driver);
    return strcmp(driver, "virpipe") != 0 || start_server();
}

gl_render_window_t *next_mesa_create(gl_render_window_t *share) {
    MesaWindow *m = calloc(1, sizeof(*m));
    if (!m) return NULL;
    m->base.context = create_context(GL_RGBA, 24, 8, 0, share ? share->context : NULL);
    if (!m->base.context) {
        next_log(true, "OSMesa: context creation failed for %s", getenv("ZPCL_OSMESA"));
        free(m);
        return NULL;
    }
    return &m->base;
}

bool next_mesa_bind(gl_render_window_t *b) {
    if (!b) {
        make_current(NULL, NULL, 0, 0, 0);
        return true;
    }
    MesaWindow *m = (MesaWindow *)b;
    bool main = !pojav_environ->mainWindowBundle || (void *)pojav_environ->mainWindowBundle == b;
    ANativeWindow *w = main ? pojav_environ->pojavWindow : NULL;
    int width = w ? ANativeWindow_getWidth(w) : 1;
    int height = w ? ANativeWindow_getHeight(w) : 1;
    if (width < 1 || height < 1 || width > 16384 || height > 16384) return false;
    bool resize = width != m->width || height != m->height;
    uint32_t *pixels = resize ? calloc((size_t)width * height, sizeof(*pixels)) : m->pixels;
    if (!pixels || !make_current(b->context, pixels, GL_UNSIGNED_BYTE, width, height)) {
        if (resize) free(pixels);
        next_log(true, "OSMesa: cannot bind %dx%d buffer", width, height);
        return false;
    }
    if (resize) free(m->pixels);
    m->pixels = pixels;
    m->width = width;
    m->height = height;
    pixel_store(0x11, 0); // OSMESA_Y_UP: first row at top
    if (main) pojav_environ->mainWindowBundle = (basic_render_window_t *)b;
    if (w != b->nativeSurface) {
        if (w) {
            ANativeWindow_acquire(w);
            if (!server_started) ANativeWindow_setBuffersGeometry(w, 0, 0, WINDOW_FORMAT_RGBA_8888);
        }
        if (b->nativeSurface) ANativeWindow_release(b->nativeSurface);
        b->nativeSurface = w;
    }
    b->state = STATE_RENDERER_ALIVE;
    return true;
}

bool next_mesa_present(gl_render_window_t *b) {
    if (!b || (void *)pojav_environ->mainWindowBundle != b) return false;
    MesaWindow *m = (MesaWindow *)b;
    ANativeWindow *w = pojav_environ->pojavWindow;
    if (!w) return false;
    if (b->state == STATE_RENDERER_NEW_WINDOW || w != b->nativeSurface ||
        m->width != ANativeWindow_getWidth(w) || m->height != ANativeWindow_getHeight(w)) {
        next_mesa_bind(b);
        return false;
    }
    finish_frame();
    if (server_started) {
        if (w != server_window || atomic_load(&server_stopped)) {
            static bool warned;
            if (!warned) next_log(true, "VirGL: service stopped or window replaced, restart required");
            warned = true;
            return false;
        }
        server_swap();
        return true;
    }
    // Android buffers may have padding. Keep Mesa bound to stable storage between posts.
    ANativeWindow_Buffer frame;
    if (ANativeWindow_lock(w, &frame, NULL) != 0) return false;
    bool valid = frame.bits && frame.width == m->width && frame.height == m->height &&
        frame.stride >= frame.width && (frame.format == WINDOW_FORMAT_RGBA_8888 || frame.format == WINDOW_FORMAT_RGBX_8888);
    if (valid) {
        if (frame.stride == m->width) memcpy(frame.bits, m->pixels, (size_t)m->width * m->height * 4);
        else for (int y = 0; y < m->height; ++y)
            memcpy((uint32_t *)frame.bits + (size_t)y * frame.stride, m->pixels + (size_t)y * m->width, (size_t)m->width * 4);
    }
    return ANativeWindow_unlockAndPost(w) == 0 && valid;
}

void next_mesa_destroy(gl_render_window_t *b) {
    destroy_context(b->context);
    if (b->nativeSurface) ANativeWindow_release(b->nativeSurface);
    free(((MesaWindow *)b)->pixels);
    free(b);
}
