/* PojavLauncher egl_bridge.c 的 GLES 窗口 ABI；LGPL-3.0。仅支持一个游戏进程/会话。 */
#include <android/native_window_jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdarg.h>
#include "input_snapshot.h"
#include <stdio.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include "bridge.h"
#include "egl_loader.h"

static gl_render_window_t *probe;
// Only bind/release take both locks, always render lock first. Input and
// telemetry never dereference a window or wait for the GPU to present.
static pthread_mutex_t session_lock = PTHREAD_MUTEX_INITIALIZER;
static jlong active_session;
static _Atomic(uint64_t) surface_size;
static atomic_bool probe_presented, presented, context_failed;
static _Atomic(jlong) swap_count;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static bool display_ready, requested_gl = true;
static jlong generation;
static JavaVM *host_vm;
typedef struct Entry { gl_render_window_t *b; struct Entry *next; } Entry;
static Entry *contexts;

/* 思路参照 FCL jvm_hooks/lwjgl_dlopen_hook.c（LGPL-3.0），自行实现。
 * Android 10 及更早的链接器不做命名空间嵌套：LWJGL 从 liblwjgl 里 dlopen 本库时可能得到
 * 第二份独立实例（没有窗口、没有登记游戏 JVM），glfwInit 于是失败。把 ndlopen 换成在本库里
 * 调用 dlopen，调用方命名空间就是启动器的 classloader 命名空间，拿到的是同一份实例。 */
static jlong JNICALL next_ndlopen(JNIEnv *env, jclass cls, jlong name, jint mode) {
    (void)env; (void)cls;
    const char *file = (const char *)(intptr_t)name;
    void *handle = dlopen(file, (int)mode);
    if (!handle) { const char *err = dlerror(); next_log(true, "LWJGL: dlopen failed for %s (%s)", file ? file : "(null)", err ? err : "unknown"); }
    return (jlong)(intptr_t)handle;
}

/* LWJGL 每个函数地址都经 SharedLibrary.getFunctionAddress → DynamicLinkLoader.ndlsym 取得
 * （lwjgl-sdl 3.4.3 的 SDLVideo$Functions 等全是这样），所以在这里换 SDL 代理不依赖 bytehook
 * 能否补到 liblwjgl 的 GOT。0.19.27 真机上 bytehook 的 dlsym 钩子一次都没命中。 */
static jlong JNICALL next_ndlsym(JNIEnv *env, jclass cls, jlong handle, jlong name) {
    (void)env; (void)cls;
    void *h = (void *)(intptr_t)handle;
    const char *symbol = (const char *)(intptr_t)name;
    void *result = dlsym(h, symbol);
    // LWJGL's Unix OpenGL loader requests a GLX resolver even on Android.
    if (!result && h && getenv("ZPCL_OSMESA") &&
        (!strcmp(symbol, "glXGetProcAddress") || !strcmp(symbol, "glXGetProcAddressARB")))
        result = dlsym(h, "OSMesaGetProcAddress");
    return (jlong)(intptr_t)next_sdl_filter_symbol(h, symbol, result, "LWJGL ndlsym");
}

static void install_ndlopen_hook(JNIEnv *e) {
    jclass c = (*e)->FindClass(e, "org/lwjgl/system/linux/DynamicLinkLoader");
    if (!c) {
        if ((*e)->ExceptionCheck(e)) (*e)->ExceptionClear(e);
        next_log(true, "JNI_OnLoad: DynamicLinkLoader not found, skipping dlopen hook");
        return;
    }
    JNINativeMethod m[] = {{"ndlopen", "(JI)J", (void *)next_ndlopen},
                           {"ndlsym", "(JJ)J", (void *)next_ndlsym}};
    if ((*e)->RegisterNatives(e, c, m, 2) != 0) {
        if ((*e)->ExceptionCheck(e)) (*e)->ExceptionClear(e);
        next_log(true, "JNI_OnLoad: LWJGL dlopen/dlsym registration failed");
    } else next_log(true, "JNI_OnLoad: LWJGL dlopen/dlsym hooks installed");
    (*e)->DeleteLocalRef(e, c);
}

/* ART 先加载本库。第二次 JNI_OnLoad 是同一个 Android 进程中客体 HotSpot 的回调。
 * 不通过环境变量传播裸指针；若命名空间使库变成第二个独立实例，客体加载失败。 */
JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    JNIEnv *e = NULL;
    if ((*vm)->GetEnv(vm,(void **)&e,JNI_VERSION_1_6)!=JNI_OK) return JNI_ERR;
    if (!host_vm) {
        jclass host = (*e)->FindClass(e,"dev/zpcl/nextlab/PojavGraphics");
        if (!host) {
            if ((*e)->ExceptionCheck(e)) (*e)->ExceptionClear(e);
            next_log(true, "JNI_OnLoad: library loaded outside launcher process");
            return JNI_ERR;
        }
        (*e)->DeleteLocalRef(e,host);
        host_vm = vm;
        return JNI_VERSION_1_6;
    }
    if (vm==host_vm) return JNI_VERSION_1_6;
    if (next_guest_load(vm,e)) { install_ndlopen_hook(e); return JNI_VERSION_1_6; }
    next_log(true, "JNI_OnLoad: rejecting second game JVM");
    return JNI_ERR;
}

/* 探针不把 EGLContext 留作线程的 current；release 不依赖渲染线程继续跑。 */
static void drop_probe(void) {
    if (probe) { next_destroy_context(probe); probe=NULL; next_terminate_display(); }
    probe_presented=false;
}

#define HOST(name) Java_dev_zpcl_nextlab_PojavGraphics_##name
JNIEXPORT jlong JNICALL HOST(nativeBind)(JNIEnv *e,jclass c,jobject surface) {
    ANativeWindow *w = surface ? ANativeWindow_fromSurface(e,surface) : NULL;
    if (!w) return 0;
    int width=ANativeWindow_getWidth(w), height=ANativeWindow_getHeight(w);
    if (width<=0 || height<=0) { ANativeWindow_release(w); return 0; }
    pthread_mutex_lock(&lock);
    pthread_mutex_lock(&session_lock);
    ANativeWindow *previous=pojav_environ->pojavWindow;
    drop_probe();
    pojav_environ->pojavWindow=w;
    gl_setup_window();
    if (previous) ANativeWindow_release(previous);
    jlong id=++generation; presented=false; swap_count=0;
    next_input_clear(); next_input_size(width,height);
    atomic_store(&surface_size, pack_surface_size(width, height));
    active_session=id;
    pthread_mutex_unlock(&session_lock);
    next_log(true, "Window bound: %dx%d (id %lld)", width, height, (long long)id);
    pthread_mutex_unlock(&lock);
    return id;
}
JNIEXPORT void JNICALL HOST(nativeRelease)(JNIEnv *e,jclass c,jlong id) {
    pthread_mutex_lock(&lock);
    ANativeWindow *w=pojav_environ->pojavWindow;
    if (w && generation==id) {
        pthread_mutex_lock(&session_lock);
        active_session=0;
        atomic_store(&surface_size, 0);
        next_input_clear();
        pthread_mutex_unlock(&session_lock);
        drop_probe();
        pojav_environ->pojavWindow=NULL; presented=false; swap_count=0;
        gl_setup_window(); ANativeWindow_release(w);
        next_log(false, "Surface released, waiting for window");
    }
    pthread_mutex_unlock(&lock);
}
JNIEXPORT jint JNICALL HOST(nativeState)(JNIEnv *e,jclass c,jlong id) {
    pthread_mutex_lock(&session_lock);
    int flags=(id && id==active_session) ?
        1 | (next_guest_active()?2:0) | (next_input_ready()?4:0) | (presented?8:0) |
        (next_grabbed()?16:0) | (probe_presented?32:0) | (context_failed?64:0) : 0;
    pthread_mutex_unlock(&session_lock);
    return flags;
}
JNIEXPORT jlong JNICALL HOST(nativeSwapCount)(JNIEnv *e,jclass c,jlong id) {
    pthread_mutex_lock(&session_lock);
    jlong count=(id && id==active_session) ? swap_count : 0;
    pthread_mutex_unlock(&session_lock);
    return count;
}
JNIEXPORT jboolean JNICALL HOST(nativeEvent)(JNIEnv *e,jclass c,jlong id,jint kind,jint a,jint b,jint f,jint d,jdouble x,jdouble y) {
    pthread_mutex_lock(&session_lock);
    bool ok=false;
    if (id && id==active_session) {
        if (kind==0) {
            if (a>0 && b>0) {
                atomic_store(&surface_size, pack_surface_size(a, b));
                next_input_size(a,b);
                ok=true;
            }
        }
        else if (kind==6) { next_input_clear(); ok=true; }
        else ok=next_input_event(kind,a,b,f,d,x,y);
    }
    pthread_mutex_unlock(&session_lock);
    return ok;
}

JNIEXPORT jint JNICALL HOST(nativeProbeFrame)(JNIEnv *e,jclass c,jlong id,jboolean reverse) {
    pthread_mutex_lock(&lock);
    int result;
    if (!pojav_environ->pojavWindow || generation!=id) result=PROBE_STALE;
    else if (display_ready || contexts || next_guest_active() || (eglGetCurrentContext_p && eglGetCurrentContext_p()!=EGL_NO_CONTEXT))
        result=PROBE_BUSY;
    else {
        if (!probe && gl_init()) {
            probe=gl_init_context(NULL);
            if (!probe) next_terminate_display();
        }
        result=PROBE_EGL;
        if (probe) {
            gl_make_current(probe);
            if (gl_get_current()==probe) result=next_draw_probe(probe,reverse!=0);
            gl_make_current(NULL);
            if (gl_get_current()) result=PROBE_EGL;
        }
        if (result!=PROBE_OK) drop_probe();
        probe_presented=result==PROBE_OK;
    }
    pthread_mutex_unlock(&lock);
    return result;
}

void next_log(bool error, const char *fmt, ...) {
    char text[512];
    va_list args;
    va_start(args, fmt);
    vsnprintf(text, sizeof(text), fmt, args);
    va_end(args);
    __android_log_print(error ? ANDROID_LOG_ERROR : ANDROID_LOG_INFO, "jrelog", "%s", text);
    fprintf(stderr, "[pojavexec] %s\n", text);
    fflush(stderr);
}

/* 顺序参照 ZL 的 pojavInit：取（必要时附着）渲染线程的 JNIEnv → 在该线程解析 GLFW 桥 →
 * 读窗口尺寸、通知显示器大小 → 初始化 EGL。每个失败分支都写明原因：
 * Minecraft 的「Failed to initialize GLFW, errors:」后面是空的，只能靠这里定位。 */
int pojavInit(void) {
    JavaVM *vm=pojav_environ->runtimeJavaVMPtr;
    if (!next_guest_active() || !vm) {
        next_log(true, host_vm ? "pojavInit: game JVM not registered"
                               : "pojavInit: duplicate libpojavexec instance, no host window");
        return 0;
    }
    JNIEnv *e=NULL;
    jint rc=(*vm)->GetEnv(vm,(void **)&e,JNI_VERSION_1_6);
    if (rc==JNI_EDETACHED) rc=(*vm)->AttachCurrentThread(vm,&e,NULL);
    if (rc!=JNI_OK || !e) { next_log(true, "pojavInit: render thread JNIEnv unavailable (%d)", (int)rc); return 0; }
    if (!next_guest_bridge(e)) return 0;

    /* 窗口在启动前已绑定；Surface 若正在重建（切后台、旋转）最多等 10 秒。 */
    ANativeWindow *w=NULL;
    int width=0, height=0;
    for (int i=0;; i++) {
        pthread_mutex_lock(&lock);
        if (probe) drop_probe(); /* 探针只属于检测页，游戏要用窗口时让出 */
        w=pojav_environ->pojavWindow;
        width=w ? ANativeWindow_getWidth(w) : 0; height=w ? ANativeWindow_getHeight(w) : 0;
        if ((w && width>0 && height>0) || i>=100) break; /* 带锁跳出 */
        pthread_mutex_unlock(&lock);
        if (i==0) next_log(false, "pojavInit: waiting for window (%p, %dx%d)", (void *)w, width, height);
        usleep(100000);
    }
    /* 与 ZL / FCL 一致：窗口或 EGL 出问题时 glfwInit 仍返回成功，到 pojavCreateContext 再重试并报错。
     * 否则 Minecraft 只会显示一句内容为空的「Failed to initialize GLFW」。 */
    bool have_window = w && width>0 && height>0;
    if (have_window && !display_ready) display_ready=gl_init();
    bool ok=display_ready;
    pthread_mutex_unlock(&lock);
    if (!have_window) {
        next_log(true, "pojavInit: window timeout after 10s (%p, %dx%d), retry at context creation", (void *)w, width, height);
        width=width>0?width:1280; height=height>0?height:720;
    } else if (!ok) next_log(true, "pojavInit: graphics init failed, retry at context creation");

    /* Java 代码可以重入 GLFW；不要持锁调用 JVM。 */
    pojav_environ->glfwThreadVmEnv=e;
    updateMonitorSize(width,height);
    if ((*e)->ExceptionCheck(e)) {
        next_log(true, "pojavInit: Java exception updating monitor size");
        (*e)->ExceptionDescribe(e); (*e)->ExceptionClear(e);
    }
    next_log(true, "pojavInit: window %dx%d, %s %s", width, height, getenv("ZPCL_OSMESA") ? "OSMesa" : "EGL", ok ? "ready" : "pending");
    return 1;
}
void pojavSetWindowHint(int hint,int value) {
    if (hint!=0x22001) return;
    pthread_mutex_lock(&lock);
    requested_gl=(value==0x30001 || value==0x30002);
    pthread_mutex_unlock(&lock);
}
static bool is_context(void *ptr) {
    for (Entry *n=contexts; n; n=n->next) if (n->b==ptr) return true;
    return false;
}
void *pojavCreateContext(void *share) {
    pthread_mutex_lock(&lock);
    if (probe) drop_probe();
    const char *why=NULL;
    if (!display_ready) {
        ANativeWindow *w=pojav_environ->pojavWindow;
        if (!w || ANativeWindow_getWidth(w)<=0 || ANativeWindow_getHeight(w)<=0) why="no game window";
        else if (!(display_ready=gl_init())) why="graphics init failed";
    }
    if (!why && !requested_gl) why="non-OpenGL GLFW_CLIENT_API";
    if (!why && share && !is_context(share)) why="unknown shared context";
    Entry *n = why ? NULL : malloc(sizeof(*n));
    if (n && !(n->b=gl_init_context(share))) { free(n); n=NULL; why="context or surface creation failed"; }
    if (n) { n->next=contexts; contexts=n; }
    void *result=n?n->b:NULL;
    context_failed=!result;
    pthread_mutex_unlock(&lock);
    if (!result) next_log(true, "pojavCreateContext failed: %s", why ? why : "out of memory");
    return result;
}
void *pojavGetCurrentContext(void) { return gl_get_current(); }
void pojavMakeCurrent(void *b) {
    pthread_mutex_lock(&lock);
    if (display_ready && (!b || is_context(b))) gl_make_current(b);
    pthread_mutex_unlock(&lock);
}
void pojavSwapInterval(int v) {
    pthread_mutex_lock(&lock);
    if (display_ready && gl_get_current()) gl_swap_interval(v);
    pthread_mutex_unlock(&lock);
}
void pojavSwapBuffers(void *window) {
    pthread_mutex_lock(&lock);
    gl_render_window_t *b=gl_get_current();
    if (display_ready && b && b==window) {
        bool swapped=next_swap_window();
        if ((void*)b==(void*)pojav_environ->mainWindowBundle) {
            bool before=presented;
            presented=swapped && b->nativeSurface && b->nativeSurface==pojav_environ->pojavWindow;
            if (presented) swap_count++;
            if (!before && presented) next_log(true, "First frame presented");
        }
    }
    pthread_mutex_unlock(&lock);
}
void pojavTerminate(void) {
    /* GLFW 约定：终止前，其他渲染线程必须先分离其上下文。 */
    pthread_mutex_lock(&lock);
    while (contexts) { Entry *n=contexts; contexts=n->next; next_destroy_context(n->b); free(n); }
    if (display_ready) next_terminate_display();
    display_ready=presented=context_failed=false; requested_gl=true; swap_count=0;
    pthread_mutex_unlock(&lock);
}

/* ---- SDL 侧入口 ----
 * SDL 用 dummy 视频驱动建窗口，GL 全部转到这里；上下文仍然走同一个 EGL 与同一张窗口表面，
 * 所以 SDL 版和 GLFW 版共用渲染器、输入与「第一帧提交」的判定。 */

void next_surface_size(int *width, int *height) {
    // SurfaceHolder.surfaceChanged reports the actual buffer, including render scaling.
    unpack_surface_size(atomic_load(&surface_size), width, height);
}

void *next_sdl_create_context(void) { return pojavCreateContext(NULL); }

/* 游戏最后一次 SDL_GL_MakeCurrent 的上下文。26.3 只在启动时 MakeCurrent 一次，之后每帧只 Swap；
 * 窗口重建途中 gl_make_current 可能短暂把「当前」清空，交换时要靠它找回来。 */
static void *sdl_bundle;

bool next_sdl_make_current(void *bundle) {
    pthread_mutex_lock(&lock);
    bool ok = false;
    if (display_ready && (!bundle || is_context(bundle))) {
        gl_make_current(bundle);
        ok = gl_get_current() == bundle;
        sdl_bundle = bundle;
    }
    pthread_mutex_unlock(&lock);
    return ok;
}

/* 0.19.52：以前这里要求 b->nativeSurface 非空才交换。可游戏页一离开前台（进控件编辑器、切后台），
 * Surface 被销毁，表面就退成 1x1 pbuffer、nativeSurface 置空；回来时新窗口虽然已经登记
 * （state = NEW_WINDOW），但真正换上新窗口的动作在 next_swap_window 里，而它再也不会被调用——
 * 游戏照跑、有声音，屏幕一直黑。GLFW 版的 pojavSwapBuffers 没有这个条件，所以只有 26.3 出事。
 * 现在一律交给 next_swap_window：它自己处理换窗口、pbuffer 重试与交换失败后的重建。 */
bool next_sdl_swap(void *bundle) {
    pthread_mutex_lock(&lock);
    if (!bundle) bundle = sdl_bundle;
    gl_render_window_t *b = gl_get_current();
    if (display_ready && bundle && b != bundle && is_context(bundle)) {
        gl_make_current(bundle);
        b = gl_get_current();
    }
    bool ok = false;
    if (display_ready && b && (void *)b == bundle) {
        ok = next_swap_window();
        if ((void *)b == (void *)pojav_environ->mainWindowBundle) {
            bool before = presented;
            presented = ok && b->nativeSurface == pojav_environ->pojavWindow;
            if (presented) swap_count++;
            if (!before && presented) next_log(true, "First frame presented");
        }
    }
    pthread_mutex_unlock(&lock);
    return ok;
}

void next_sdl_destroy_context(void *bundle) {
    pthread_mutex_lock(&lock);
    for (Entry **p = &contexts; *p; p = &(*p)->next) {
        if ((void *)(*p)->b != bundle) continue;
        Entry *n = *p;
        *p = n->next;
        next_destroy_context(n->b);
        free(n);
        break;
    }
    pthread_mutex_unlock(&lock);
}

