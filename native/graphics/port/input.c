/* PojavLauncher V3 Android/GLFW 输入适配，LGPL-3.0。仅 GLFW 线程调用上游回调。 */
#include <math.h>
#include <pthread.h>
#include <string.h>
#include "bridge.h"
#include "log.h"

static struct pojav_environ_s state;
struct pojav_environ_s *pojav_environ = &state;
static jlong next_key_capacity;
#include "pojav_input.inc"

/* Android UI 线程是生产者；不在该线程调用 HotSpot、LWJGL 或 Java 回调。 */
typedef struct { int kind, a, b, c, d; double x, y; } Event;
enum { MAX_PENDING = 512 };
static Event pending[MAX_PENDING], frame[MAX_PENDING];
static size_t count;
static int pending_width, pending_height;
static bool reset_pending;
// Producers publish while holding lock. Only the consumer clears it under that same lock.
static atomic_bool pending_work;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static atomic_bool guest, ready, grabbed;
static jbyte held_keys[349], held_buttons[8];

bool next_guest_active(void) { return atomic_load(&guest); }
bool next_input_ready(void) { return atomic_load(&ready); }
bool next_grabbed(void) { return atomic_load(&grabbed); }

/* 参照 ZL：JNI_OnLoad 里只登记游戏 JVM，不碰 GLFW 类。
 * GLFW.<clinit> 正是调用 System.loadLibrary("pojavexec") 的地方，此刻在 JNI_OnLoad 里解析
 * GLFW 的成员等于读一个还没初始化完的类；成员解析推迟到渲染线程的 pojavInit。 */
bool next_guest_load(JavaVM *vm, JNIEnv *e) {
    (void)e;
    if (next_guest_active()) return state.runtimeJavaVMPtr == vm;
    state.runtimeJavaVMPtr = vm;
    atomic_store(&guest, true);
    next_log(true, "JNI_OnLoad: game JVM registered");
    return true;
}

static bool bridge_fail(JNIEnv *e, jclass c, const char *what) {
    if ((*e)->ExceptionCheck(e)) (*e)->ExceptionClear(e);
    if (c) (*e)->DeleteLocalRef(e, c);
    next_log(true, "GLFW bridge init failed: %s", what);
    return false;
}

/* 用调用线程自己的 JNIEnv；可重复调用，失败不留半初始化状态，下次再试。 */
bool next_guest_bridge(JNIEnv *e) {
    if (state.vmGlfwClass) return true;
    jclass c = (*e)->FindClass(e, "org/lwjgl/glfw/GLFW");
    if (!c) return bridge_fail(e, NULL, "org.lwjgl.glfw.GLFW not found");
    jmethodID monitor = (*e)->GetStaticMethodID(e, c, "internalChangeMonitorSize", "(II)V");
    if (!monitor) return bridge_fail(e, c, "Missing GLFW.internalChangeMonitorSize(II)V");
    jmethodID size = (*e)->GetStaticMethodID(e, c, "internalWindowSizeChanged", "(J)V");
    if (!size) return bridge_fail(e, c, "Missing GLFW.internalWindowSizeChanged(J)V");
    jfieldID key = (*e)->GetStaticFieldID(e, c, "keyDownBuffer", "Ljava/nio/ByteBuffer;");
    if (!key) return bridge_fail(e, c, "Missing GLFW.keyDownBuffer");
    jfieldID mouse = (*e)->GetStaticFieldID(e, c, "mouseDownBuffer", "Ljava/nio/ByteBuffer;");
    if (!mouse) return bridge_fail(e, c, "Missing GLFW.mouseDownBuffer");
    jobject kb = (*e)->GetStaticObjectField(e,c,key), mb = (*e)->GetStaticObjectField(e,c,mouse);
    if (!kb || !mb) return bridge_fail(e, c, "Null keyDownBuffer or mouseDownBuffer");
    jlong capacity = (*e)->GetDirectBufferCapacity(e,kb);
    if (capacity < 1 || (*e)->GetDirectBufferCapacity(e,mb) < 8) return bridge_fail(e, c, "Invalid input buffer capacity");
    jbyte *keys = (*e)->GetDirectBufferAddress(e,kb), *buttons = (*e)->GetDirectBufferAddress(e,mb);
    (*e)->DeleteLocalRef(e,kb); (*e)->DeleteLocalRef(e,mb);
    if (!keys || !buttons) return bridge_fail(e, c, "Input buffer is not direct");
    jclass global = (*e)->NewGlobalRef(e,c);
    (*e)->DeleteLocalRef(e,c);
    if (!global) return bridge_fail(e, NULL, "NewGlobalRef failed");
    next_key_capacity = capacity;
    state.keyDownBuffer = keys;
    state.mouseDownBuffer = buttons;
    state.method_internalChangeMonitorSize = monitor;
    state.method_internalWindowSizeChanged = size;
    state.isUseStackQueueCall = true;
    state.vmGlfwClass = global;
    return true;
}

void next_input_size(int w, int h) {
    if (w <= 0 || h <= 0) return;
    pthread_mutex_lock(&lock);
    pending_width = w; pending_height = h;
    atomic_store(&pending_work, true);
    pthread_mutex_unlock(&lock);
}

void next_input_clear(void) {
    pthread_mutex_lock(&lock);
    count = 0; reset_pending = true;
    atomic_store(&pending_work, true);
    pthread_mutex_unlock(&lock);
}

bool next_input_event(int kind, int a, int b, int c, int d, double x, double y) {
    if (!next_input_ready() || !isfinite(x) || !isfinite(y)) return false;
    switch (kind) {
        case NEXT_CURSOR: if (fabs(x)>1.e8 || fabs(y)>1.e8) return false; break;
        case NEXT_KEY: if (a<32 || a>348 || c<0 || c>2) return false; break;
        case NEXT_BUTTON: if (a<0 || a>7 || b<0 || b>1) return false; break;
        case NEXT_CHAR: if (a<=0 || a>65535 || (a>=0xd800 && a<=0xdfff)) return false; break;
        case NEXT_SCROLL: if (fabs(x)>32767 || fabs(y)>32767) return false; break;
        case NEXT_CURSOR_REL: if (fabs(x)>1.e5 || fabs(y)>1.e5) return false; break;
        default: return false;
    }
    pthread_mutex_lock(&lock);
    if (!next_input_ready()) { pthread_mutex_unlock(&lock); return false; }
    Event event = {kind,a,b,c,d,x,y};
    if (kind == NEXT_CURSOR && count && pending[count-1].kind == NEXT_CURSOR) pending[count-1] = event;
    else if (kind == NEXT_CURSOR_REL && count && pending[count-1].kind == NEXT_CURSOR_REL) {
        pending[count-1].x += x; pending[count-1].y += y;
    }
    else {
        /* 满载不覆盖上游环形缓冲；补发 release 防止移动/点击卡住。 */
        if (count == MAX_PENDING) { count = 0; reset_pending = true; }
        pending[count++] = event;
    }
    atomic_store(&pending_work, true);
    pthread_mutex_unlock(&lock);
    return true;
}

/* 官方 GLFW 以 start -> 对每个窗口 pump -> stop 轮询；只允许其事件线程消费。 */
static _Thread_local bool pumping;
void pojavStartPumping(void) {
    if (!next_guest_active() || pumping) return;
    JNIEnv *e = NULL;
    if ((*state.runtimeJavaVMPtr)->GetEnv(state.runtimeJavaVMPtr,(void **)&e,JNI_VERSION_1_6) != JNI_OK) return;
    if (state.glfwThreadVmEnv != e) return;
    pumping = true;
    // GLFW may still have its own events even when the Android queue is idle.
    if (!atomic_load(&pending_work)) {
        upstream_start_pump();
        return;
    }
    pthread_mutex_lock(&lock);
    atomic_store(&pending_work, false);
    size_t n = count;
    memcpy(frame,pending,n*sizeof(Event)); count=0;
    bool reset=reset_pending; reset_pending=false;
    int w=pending_width, h=pending_height; pending_width=pending_height=0;
    pthread_mutex_unlock(&lock);
    if (reset) {
        for (int i=32;i<=348;i++) if (held_keys[i]) { critical_send_key(i,0,0,0); held_keys[i]=0; }
        for (int i=0;i<8;i++) if (held_buttons[i]) { critical_send_mouse_button(i,0,0); held_buttons[i]=0; }
        state.isCursorEntered=false;
    }
    if (w && h) critical_send_screen_size(w,h);
    for (size_t i=0;i<n;i++) {
        Event *v=&frame[i];
        switch (v->kind) {
            case NEXT_CURSOR: critical_send_cursor_pos((float)v->x,(float)v->y); break;
            case NEXT_CURSOR_REL: critical_send_cursor_pos((float)(state.cursorX+v->x),(float)(state.cursorY+v->y)); break;
            case NEXT_KEY: critical_send_key(v->a,v->b,v->c,v->d); held_keys[v->a]=v->c!=0; break;
            case NEXT_BUTTON: critical_send_mouse_button(v->a,v->b,v->c); held_buttons[v->a]=v->b; break;
            case NEXT_CHAR: critical_send_char_mods((jchar)v->a,v->b); critical_send_char((jchar)v->a); break;
            case NEXT_SCROLL: critical_send_scroll(v->x,v->y); break;
        }
    }
    /* 至多 2*512 + 317 + 8 个事件；小于上游 8000 项的环形队列。 */
    upstream_start_pump();
}
void pojavPumpEvents(void *window) { if (pumping && window) upstream_pump(window); }
void pojavStopPumping(void) {
    if (pumping) { upstream_stop_pump(); pumping=false; }
}

JNIEXPORT jboolean JNICALL Java_org_lwjgl_glfw_CallbackBridge_nativeSetInputReady(JNIEnv *e,jclass cls,jboolean enabled) {
    state.isInputReady = enabled;
    atomic_store(&ready,enabled != 0);
    if (!enabled) {
        /* 轮询可能不再执行；不要让 direct buffer 留下上一会话的按下状态。 */
        size_t bytes = next_key_capacity < 318 ? (size_t)next_key_capacity : 318;
        if (state.keyDownBuffer) memset(state.keyDownBuffer,0,bytes);
        if (state.mouseDownBuffer) memset(state.mouseDownBuffer,0,8);
        memset(held_keys,0,sizeof(held_keys)); memset(held_buttons,0,sizeof(held_buttons));
        next_input_clear();
    }
    return JNI_TRUE;
}
JNIEXPORT void JNICALL Java_org_lwjgl_glfw_CallbackBridge_nativeSetGrabbing(JNIEnv *e,jclass cls,jboolean flag) {
    state.isGrabbing = flag;
    atomic_store(&grabbed,flag != 0);
}
JNIEXPORT void JNICALL Java_org_lwjgl_glfw_GLFW_nglfwSetShowingWindow(JNIEnv *e,jclass cls,jlong ptr) { state.showingWindow=ptr; }
JNIEXPORT jstring JNICALL Java_org_lwjgl_glfw_CallbackBridge_nativeClipboard(JNIEnv *e,jclass c,jint action,jbyteArray bytes) {
    /* 不跨进程/VM读取系统剪贴板。 */
    return action==2001 ? (*e)->NewStringUTF(e,"") : NULL;
}
JNIEXPORT jboolean JNICALL Java_org_lwjgl_glfw_CallbackBridge_nativeEnableGamepadDirectInput(JNIEnv *e,jclass c) { return JNI_FALSE; }
JNIEXPORT void JNICALL Java_org_lwjgl_glfw_GLFW_glfwSetCursorPos(JNIEnv *e,jclass c,jlong w,jdouble x,jdouble y) {
    state.cLastX=state.cursorX=x; state.cLastY=state.cursorY=y;
}
JNIEXPORT void JNICALL Java_org_lwjgl_glfw_GLFW_nglfwGetCursorPos(JNIEnv *e,jclass c,jlong w,jobject x,jobject y) {
    if (x && (*e)->GetDirectBufferCapacity(e,x)>=1) { double *p=(*e)->GetDirectBufferAddress(e,x); if (p) *p=state.cursorX; }
    if (y && (*e)->GetDirectBufferCapacity(e,y)>=1) { double *p=(*e)->GetDirectBufferAddress(e,y); if (p) *p=state.cursorY; }
}
JNIEXPORT void JNICALL Java_org_lwjgl_glfw_GLFW_nglfwGetCursorPosA(JNIEnv *e,jclass c,jlong w,jdoubleArray x,jdoubleArray y) {
    if (x && (*e)->GetArrayLength(e,x)) (*e)->SetDoubleArrayRegion(e,x,0,1,&state.cursorX);
    if (y && (*e)->GetArrayLength(e,y)) (*e)->SetDoubleArrayRegion(e,y,0,1,&state.cursorY);
}

/* 手柄三项（internalGetGamepadDataPointer、nativeCreateGamepad*Buffer）已由 extract_input.py 从上游原样抽取。 */
/* 上游用于把客体侧事件回送到启动器 UI；本构建没有跨 VM 回传通道，丢弃即可。 */
JNIEXPORT void JNICALL Java_org_lwjgl_glfw_CallbackBridge_nativeSendData(JNIEnv *e,jclass c,jboolean ui,jint type,jstring data) {
    (void)e; (void)c; (void)ui; (void)type; (void)data;
}
