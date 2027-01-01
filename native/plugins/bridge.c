// SPDX-License-Identifier: GPL-3.0-or-later
#include <jni.h>
#include <time.h>
#include "quickjs.h"

typedef struct {
    JNIEnv *env;
    jobject host;
    jmethodID confirm;
    int64_t deadline;
    int asked;
} Task;

static int64_t millis(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static int expired(JSRuntime *rt, void *opaque) {
    return millis() >= ((Task *)opaque)->deadline;
}

static JSValue confirm(JSContext *ctx, JSValueConst thiz, int argc, JSValueConst *args) {
    Task *t = JS_GetContextOpaque(ctx);
    if (argc != 1 || !JS_IsNumber(args[0]) || t->asked)
        return JS_ThrowTypeError(ctx, "Only one world request per command");
    int32_t index;
    if (JS_ToInt32(ctx, &index, args[0])) return JS_EXCEPTION;
    t->asked = 1;
    int64_t start = millis();
    jboolean ok = (*t->env)->CallBooleanMethod(t->env, t->host, t->confirm, index);
    t->deadline += millis() - start;
    if ((*t->env)->ExceptionCheck(t->env)) {
        (*t->env)->ExceptionClear(t->env);
        return JS_ThrowInternalError(ctx, "Confirmation failed");
    }
    return JS_NewBool(ctx, ok);
}

// No filesystem, native module loader, std/os bindings or bytecode input.
static JSValue evaluate(JSContext *ctx, JNIEnv *env, jbyteArray data, int mode) {
    jsize n = (*env)->GetArrayLength(env, data);
    char *s = js_malloc(ctx, (size_t)n + 1);
    if (!s) return JS_EXCEPTION;
    (*env)->GetByteArrayRegion(env, data, 0, n, (jbyte *)s);
    s[n] = 0;
    JSValue result = mode < 0 ? JS_ParseJSON(ctx, s, n, "input.json") :
        JS_Eval(ctx, s, n, mode ? "main.js" : "bootstrap.js", mode);
    js_free(ctx, s);
    return result;
}

// Consume a promise, including top-level await. No event loop runs outside this invocation.
static JSValue settle(JSContext *ctx, JSValue promise) {
    if (JS_IsException(promise)) return promise;
    JSRuntime *rt = JS_GetRuntime(ctx);
    JSContext *job;
    while (JS_PromiseState(ctx, promise) == JS_PROMISE_PENDING) {
        if (expired(rt, JS_GetContextOpaque(ctx)) || JS_ExecutePendingJob(rt, &job) <= 0) {
            JS_FreeValue(ctx, promise);
            return JS_ThrowInternalError(ctx, "Unfinished or timed out");
        }
    }
    int rejected = JS_PromiseState(ctx, promise) == JS_PROMISE_REJECTED;
    JSValue value = JS_PromiseResult(ctx, promise);
    JS_FreeValue(ctx, promise);
    return rejected ? JS_Throw(ctx, value) : value;
}

JNIEXPORT jbyteArray JNICALL Java_dev_zpcl_nextlab_PluginNative_execute(
    JNIEnv *env, jobject host, jbyteArray script, jstring command, jbyteArray input, jbyteArray bootstrap) {
    Task task = {env, host, (*env)->GetMethodID(env, (*env)->GetObjectClass(env, host), "confirm", "(I)Z"), millis()+1500, 0};
    if (!task.confirm) return NULL;
    JSRuntime *rt = JS_NewRuntime();
    if (!rt) return NULL;
    JS_SetMemoryLimit(rt, 12 * 1024 * 1024);
    JS_SetMaxStackSize(rt, 256 * 1024);
    JS_SetCanBlock(rt, 0);
    JS_SetInterruptHandler(rt, expired, &task);
    JSContext *ctx = JS_NewContext(rt);
    if (!ctx) { JS_FreeRuntime(rt); return NULL; }
    JS_SetContextOpaque(ctx, &task);
    jbyteArray output = NULL;
    JSValue fn = JS_UNDEFINED, ns = JS_UNDEFINED, result = JS_UNDEFINED;
    JSValue args[3] = {JS_UNDEFINED, JS_UNDEFINED, JS_UNDEFINED};
    JSValue module = evaluate(ctx, env, script, JS_EVAL_TYPE_MODULE | JS_EVAL_FLAG_COMPILE_ONLY);
    if (JS_IsException(module)) goto done;
    JSModuleDef *def = JS_VALUE_GET_PTR(module);
    JSValue init = settle(ctx, JS_EvalFunction(ctx, module));
    if (JS_IsException(init)) goto done;
    JS_FreeValue(ctx, init);
    ns = JS_GetModuleNamespace(ctx, def);
    if (JS_IsException(ns)) goto done;
    const char *name = (*env)->GetStringUTFChars(env, command, NULL);
    if (!name) goto done;
    args[0] = JS_GetPropertyStr(ctx, ns, name);
    (*env)->ReleaseStringUTFChars(env, command, name);
    if (!JS_IsFunction(ctx, args[0])) { JS_ThrowTypeError(ctx, "Missing command export"); goto done; }
    args[1] = evaluate(ctx, env, input, -1);
    if (JS_IsException(args[1])) goto done;
    args[2] = JS_NewCFunction(ctx, confirm, "confirm", 1);
    if (JS_IsException(args[2])) goto done;
    fn = evaluate(ctx, env, bootstrap, JS_EVAL_TYPE_GLOBAL);
    if (JS_IsException(fn)) goto done;
    result = settle(ctx, JS_Call(ctx, fn, JS_UNDEFINED, 3, args));
    if (JS_IsString(result)) {
        size_t n;
        const char *text = JS_ToCStringLen(ctx, &n, result);
        if (text && n <= 32768) {
            output = (*env)->NewByteArray(env, (jsize)n);
            if (output) (*env)->SetByteArrayRegion(env, output, 0, (jsize)n, (const jbyte *)text);
        }
        if (text) JS_FreeCString(ctx, text);
    }
done:
    if (!output && !(*env)->ExceptionCheck(env)) {
        JSValue error = JS_GetException(ctx);
        const char *text = JS_ToCString(ctx, error);
        const char *message = expired(rt, &task) ? "Script timed out" : "Script failed or exceeded limits";
        if (text && strlen(text) < 256 && !strncmp(text, "SyntaxError:", 12)) message = "Syntax error in main.js";
        if (text && !strcmp(text, "TypeError: Missing command export")) message = "Missing command export";
        (*env)->ThrowNew(env, (*env)->FindClass(env, "java/lang/IllegalArgumentException"), message);
        if (text) JS_FreeCString(ctx, text);
        JS_FreeValue(ctx, error);
    }
    JS_FreeValue(ctx, result);
    for (int i = 0; i < 3; i++) JS_FreeValue(ctx, args[i]);
    JS_FreeValue(ctx, ns);
    JS_FreeValue(ctx, fn);
    JS_FreeContext(ctx);
    JS_FreeRuntime(rt);
    return output;
}
