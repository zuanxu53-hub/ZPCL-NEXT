#include <jni.h>
#include <stdlib.h>
#include "nextprobe.h"

JNIEXPORT jstring JNICALL Java_dev_zpcl_nextlab_NativeProbe_inspect(
        JNIEnv *env, jclass type, jbyteArray release) {
    (void)type;
    if (release == NULL) return NULL;
    const jsize len = (*env)->GetArrayLength(env, release);
    if (len <= 0 || len > NEXTPROBE_RELEASE_LIMIT) return NULL;
    /* 即使其他 Java 线程修改原数组，Rust 也只借用此处独占的快照。 */
    jbyte *bytes = malloc((size_t)len);
    if (bytes == NULL) return NULL;
    (*env)->GetByteArrayRegion(env, release, 0, len, bytes);
    if ((*env)->ExceptionCheck(env)) {
        free(bytes);
        return NULL;
    }
    uint8_t result[NEXTPROBE_RESULT_CAPACITY];
    const size_t n = nextprobe_inspect_release((const uint8_t *)bytes, (size_t)len,
                                               result, sizeof(result));
    free(bytes);
    if (n == 0) return NULL;
    /* Rust 只输出 ASCII、换行和结尾 NUL，可直接作为 JNI modified UTF-8。 */
    return (*env)->NewStringUTF(env, (const char *)result);
}
