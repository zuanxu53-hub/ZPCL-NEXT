/* SPDX-License-Identifier: LGPL-3.0-only
 * ZPCL Next Lab 无界面适配；不实现 JVM，不替代上游 JLI_Launch 调用。
 */
#include <jni.h>
#include <stdint.h>
#include <malloc.h>
#include <sys/prctl.h>

/* Called only before loading the affected embedded JRE in the disposable game
 * process. Preserve hardware MTE and fail closed on unknown kernel state. */
JNIEXPORT jint JNICALL Java_dev_zpcl_nextlab_EmbeddedJvm_applyJava17TagCompat(
        JNIEnv *env, jobject receiver) {
    int flags = prctl(PR_GET_TAGGED_ADDR_CTRL, 0L, 0L, 0L, 0L);
    if (flags < 0) return -1;
    if (flags & PR_MTE_TCF_MASK) return -2;
    if (!(flags & PR_TAGGED_ADDR_ENABLE)) return 0;
    return mallopt(M_BIONIC_SET_HEAP_TAGGING_LEVEL, M_HEAP_TAGGING_LEVEL_NONE) ? 1 : -3;
}

#include <dlfcn.h>
#include <string.h>
#include <sys/stat.h>
#include <stdlib.h>
#include <unistd.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdio.h>
#include <bytehook.h>
#include "utils.h"
#include "log.h"

static void reject(JNIEnv *env, const char *type, const char *message) {
    jclass cls = (*env)->FindClass(env, type);
    if (cls != NULL) (*env)->ThrowNew(env, cls, message);
}

/* JLI 需要以空指针结尾、可写的标准 UTF-8 argv，而不是 JNI Modified UTF-8。 */
static char *encode_arg(JNIEnv *env, jstring value) {
    const jsize length = (*env)->GetStringLength(env, value);
    const jchar *chars = (*env)->GetStringChars(env, value, NULL);
    if (!chars) return NULL;
    /* 三倍 UTF-16 长度足够容纳 UTF-8；空参数也保留结尾 NUL。 */
    char *buf = malloc((size_t)length * 3 + 1);
    if (!buf) {
        (*env)->ReleaseStringChars(env, value, chars);
        reject(env, "java/lang/OutOfMemoryError", "JVM argv");
        return NULL;
    }
    size_t out = 0;
    for (jsize i = 0; i < length; ++i) {
        uint32_t c = chars[i];
        if (c >= 0xd800 && c <= 0xdbff && i + 1 < length &&
            chars[i + 1] >= 0xdc00 && chars[i + 1] <= 0xdfff) {
            c = 0x10000 + ((c - 0xd800) << 10) + chars[++i] - 0xdc00;
        } else if (!c || (c >= 0xd800 && c <= 0xdfff)) {
            free(buf);
            (*env)->ReleaseStringChars(env, value, chars);
            reject(env, "java/lang/IllegalArgumentException", "Invalid UTF-16 or NUL in JVM argv");
            return NULL;
        }
        if (c < 0x80) buf[out++] = (char)c;
        else if (c < 0x800) {
            buf[out++] = (char)(0xc0 | (c >> 6));
            buf[out++] = (char)(0x80 | (c & 63));
        } else if (c < 0x10000) {
            buf[out++] = (char)(0xe0 | (c >> 12));
            buf[out++] = (char)(0x80 | ((c >> 6) & 63));
            buf[out++] = (char)(0x80 | (c & 63));
        } else {
            buf[out++] = (char)(0xf0 | (c >> 18));
            buf[out++] = (char)(0x80 | ((c >> 12) & 63));
            buf[out++] = (char)(0x80 | ((c >> 6) & 63));
            buf[out++] = (char)(0x80 | (c & 63));
        }
    }
    (*env)->ReleaseStringChars(env, value, chars);
    buf[out] = 0;
    return buf;
}

char **convert_to_char_array(JNIEnv *env, jobjectArray values) {
    const jsize n = (*env)->GetArrayLength(env, values);
    char **args = calloc((size_t)n + 1, sizeof(*args));
    if (!args) {
        reject(env, "java/lang/OutOfMemoryError", "JVM argv");
        return NULL;
    }
    for (jsize i = 0; i < n; ++i) {
        jstring s = (*env)->GetObjectArrayElement(env, values, i);
        if (s == NULL) {
            if (!(*env)->ExceptionCheck(env)) reject(env, "java/lang/IllegalArgumentException", "Null JVM argument");
        } else {
            args[i] = encode_arg(env, s);
            (*env)->DeleteLocalRef(env, s);
        }
        if (args[i] == NULL) {
            for (jsize j = 0; j < i; ++j) free(args[j]);
            free(args);
            return NULL;
        }
    }
    return args;
}

void free_char_array(JNIEnv *env, jobjectArray values, const char **args) {
    const jsize n = (*env)->GetArrayLength(env, values);
    for (jsize i = 0; i < n; ++i) free((void *)args[i]);
    free(args);
}

/* A soname lookup is also used by upstream JLI. Do not accept a same-name
 * library from ART or a different runtime: dladdr + inode identifies its owner. */
static bool matches_loaded(JNIEnv *env, jstring path, const char *soname, const char *symbol) {
    if (!path) return false;
    char *expected = encode_arg(env, path);
    if (!expected) return false;
    void *handle = dlopen(soname, RTLD_NOLOAD | RTLD_NOW);
    Dl_info origin = {0};
    struct stat want, got;
    void *code = handle ? dlsym(handle, symbol) : NULL;
    bool ok = code && dladdr(code, &origin) && origin.dli_fname &&
              stat(expected, &want) == 0 && stat(origin.dli_fname, &got) == 0 &&
              S_ISREG(want.st_mode) && want.st_dev == got.st_dev && want.st_ino == got.st_ino;
    if (handle) dlclose(handle);
    free(expected);
    return ok;
}

/* 与上游 JREUtils.dlopen 相同的 RTLD_GLOBAL | RTLD_LAZY，但把 dlerror() 带回调用方：
 * 失败原因（缺依赖、页对齐不符等）直接显示在启动失败页，不必再连 logcat。成功返回 NULL。 */
JNIEXPORT jstring JNICALL Java_dev_zpcl_nextlab_EmbeddedJvm_dlopenGlobal(
        JNIEnv *env, jobject self, jstring path) {
    if (!path) return (*env)->NewStringUTF(env, "null path");
    char *name = encode_arg(env, path);
    if (!name) return (*env)->NewStringUTF(env, "invalid path");
    dlerror();
    void *handle = dlopen(name, RTLD_GLOBAL | RTLD_LAZY);
    jstring result = NULL;
    if (!handle) {
        const char *err = dlerror();
        LOGE("dlopen %s failed: %s", name, err ? err : "unknown");
        result = (*env)->NewStringUTF(env, err ? err : "unknown dlopen error");
    }
    free(name);
    return result;
}

/* 思路参照 FCL utils.c 的 setLdLibraryPath（LGPL-3.0），自行实现。
 * Bionic 只在进程启动时读一次 LD_LIBRARY_PATH；setenv 之后链接器并不知道新路径，
 * 按文件名（而非绝对路径）dlopen 的依赖会找不到。android_update_LD_LIBRARY_PATH 直接
 * 更新默认命名空间的搜索路径。成功返回 NULL，失败返回原因（调用方只记日志，不中断启动）。 */
typedef void (*update_ld_path_t)(const char *);
JNIEXPORT jstring JNICALL Java_dev_zpcl_nextlab_EmbeddedJvm_updateLinkerPath(
        JNIEnv *env, jobject self, jstring path) {
    if (!path) return (*env)->NewStringUTF(env, "null path");
    void *libdl = dlopen("libdl.so", RTLD_NOW | RTLD_NOLOAD);
    if (!libdl) libdl = dlopen("libdl.so", RTLD_NOW);
    if (!libdl) return (*env)->NewStringUTF(env, "libdl.so unavailable");
    dlerror();
    update_ld_path_t update = (update_ld_path_t)dlsym(libdl, "android_update_LD_LIBRARY_PATH");
    if (!update) update = (update_ld_path_t)dlsym(libdl, "__loader_android_update_LD_LIBRARY_PATH");
    if (!update) {
        const char *err = dlerror();
        return (*env)->NewStringUTF(env, err ? err : "android_update_LD_LIBRARY_PATH not found");
    }
    char *value = encode_arg(env, path);
    if (!value) { (*env)->ExceptionClear(env); return (*env)->NewStringUTF(env, "invalid path"); }
    update(value);
    LOGI("android_update_LD_LIBRARY_PATH(%s)", value);
    free(value);
    return NULL;
}

/* 游戏 JVM 的 exit() 陷阱。思路参照 FCL native_hooks/exit_hook.c 与 fcl_loader.c 的
 * nominal_exit（LGPL-3.0），自行实现，钩子库为 bytehook（MIT）。
 * HotSpot 的 System.exit 最终走 libc exit()：它会跑 atexit 与静态析构，把别的线程仍在用的
 * 互斥量销毁掉，于是出现「FORTIFY: pthread_mutex_lock called on a destroyed mutex」二次崩溃，
 * 盖住真正的退出原因。这里只拦截 java.home 下的库发起的 exit：记下退出码、落盘日志，交给启动器
 * 界面提示，然后让该线程停住，不执行 libc 的退出清理；:game 进程之后由启动器用 killProcess 结束。 */
static JavaVM *trap_vm;
static jobject trap_listener;
static jmethodID trap_method;
static char *trap_prefix;
static atomic_bool trap_tripped;

static bool trap_filter(const char *caller, void *arg) {
    (void)arg;
    return caller && trap_prefix && strncmp(caller, trap_prefix, strlen(trap_prefix)) == 0;
}

_Noreturn static void trap_park(void) { for (;;) pause(); }

static void trap_exit(int code) {
    if (atomic_exchange(&trap_tripped, true)) trap_park(); /* 只处理第一次，其余调用者原地停住 */
    fflush(stdout); fflush(stderr); fsync(1); fsync(2);
    LOGI("Intercepted JVM exit(%d)", code);
    JNIEnv *env = NULL;
    jint rc = trap_vm ? (*trap_vm)->GetEnv(trap_vm, (void **)&env, JNI_VERSION_1_6) : JNI_ERR;
    if (rc == JNI_EDETACHED) rc = (*trap_vm)->AttachCurrentThread(trap_vm, &env, NULL);
    if (rc != JNI_OK || !env || !trap_listener) _exit(code); /* 交不回界面就直接结束，同样不跑析构 */
    (*env)->CallVoidMethod(env, trap_listener, trap_method, (jint)code);
    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); _exit(code); }
    trap_park();
}

/* listener 须有 void onGuestExit(int)。成功返回 NULL，失败返回原因（不中断启动，只是没有陷阱）。 */
JNIEXPORT jstring JNICALL Java_dev_zpcl_nextlab_EmbeddedJvm_installExitTrap(
        JNIEnv *env, jobject self, jstring javaHome, jobject listener) {
    if (trap_listener) return (*env)->NewStringUTF(env, "already installed");
    if (!javaHome || !listener) return (*env)->NewStringUTF(env, "null argument");
    jclass cls = (*env)->GetObjectClass(env, listener);
    jmethodID method = cls ? (*env)->GetMethodID(env, cls, "onGuestExit", "(I)V") : NULL;
    if (!method) { (*env)->ExceptionClear(env); return (*env)->NewStringUTF(env, "Missing listener.onGuestExit(int)"); }
    char *home = encode_arg(env, javaHome);
    if (!home) { (*env)->ExceptionClear(env); return (*env)->NewStringUTF(env, "invalid path"); }
    size_t n = strlen(home);
    char *prefix = malloc(n + 2);
    if (!prefix) { free(home); return (*env)->NewStringUTF(env, "out of memory"); }
    memcpy(prefix, home, n); prefix[n] = '/'; prefix[n + 1] = 0;
    free(home);
    int status = bytehook_init(BYTEHOOK_MODE_AUTOMATIC, false);
    if (status != BYTEHOOK_STATUS_CODE_OK) {
        free(prefix);
        char text[64]; snprintf(text, sizeof(text), "bytehook_init failed (%d)", status);
        return (*env)->NewStringUTF(env, text);
    }
    (*env)->GetJavaVM(env, &trap_vm);
    trap_method = method;
    trap_prefix = prefix;
    trap_listener = (*env)->NewGlobalRef(env, listener);
    if (!bytehook_hook_partial(trap_filter, NULL, NULL, "exit", (void *)trap_exit, NULL, NULL)) {
        (*env)->DeleteGlobalRef(env, trap_listener); trap_listener = NULL;
        return (*env)->NewStringUTF(env, "bytehook_hook_partial(exit) failed");
    }
    return NULL;
}

JNIEXPORT void JNICALL Java_dev_zpcl_nextlab_EmbeddedJvm_verifyLaunchLibraries(
        JNIEnv *env, jobject self, jstring jli, jstring jvm) {
    if (!matches_loaded(env, jli, "libjli.so", "JLI_Launch") ||
        !matches_loaded(env, jvm, "libjvm.so", "JNI_CreateJavaVM")) {
        if (!(*env)->ExceptionCheck(env)) reject(env, "java/lang/UnsatisfiedLinkError",
                "JLI or HotSpot symbol does not belong to the selected private runtime");
    }
}

